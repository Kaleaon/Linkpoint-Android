package app.linkpoint.viewer.data

import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.cache.PurgeResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

/** Persisted in-progress group notice draft keyed by group UUID. */
@Serializable
data class GroupNoticeDraft(
    val groupId: String,
    val subject: String = "",
    val body: String = "",
    val attachmentItemId: String? = null,
    val attachmentName: String? = null,
    val updatedAtMs: Long = 0L,
) {
    fun isBlank(): Boolean = subject.isBlank() && body.isBlank() && attachmentItemId.isNullOrBlank()
}

/** Reusable per-group notice template stored locally. */
@Serializable
data class GroupNoticeTemplate(
    val id: String,
    val groupId: String,
    val name: String,
    val subject: String,
    val body: String,
    val attachmentItemId: String? = null,
    val attachmentName: String? = null,
    val createdAtMs: Long = 0L,
)

/** Lifecycle status of a locally scheduled group notice. */
@Serializable
enum class ScheduledNoticeStatus {
    PENDING,
    DUE_OFFLINE,
    SENT,
    FAILED,
    CANCELLED,
}

/** Persisted, locale-independent failure reason for a failed scheduled group notice. */
@Serializable
enum class ScheduledNoticeFailureCode {
    INVALID_GROUP_ID,
    RLVA_RESTRICTED,
    INVALID_ATTACHMENT_ID,
    ATTACHMENT_NOT_FOUND,
    ATTACHMENT_LIBRARY_ITEM,
    ATTACHMENT_CURRENT_OUTFIT_ITEM,
    ATTACHMENT_TRASH_ITEM,
    ATTACHMENT_LINK_ITEM,
    ATTACHMENT_MISSING_COPY_OR_TRANSFER,
    SEND_FAILED,
}

/** Locally persisted scheduled group notice entry (never stores account credentials). */
@Serializable
data class ScheduledGroupNotice(
    val id: String,
    val accountScope: String,
    val groupId: String,
    val groupName: String,
    val subject: String,
    val body: String,
    val attachmentItemId: String? = null,
    val attachmentName: String? = null,
    val scheduledAtMs: Long,
    val status: ScheduledNoticeStatus = ScheduledNoticeStatus.PENDING,
    val lastError: String? = null,
    val lastErrorCode: ScheduledNoticeFailureCode? = null,
    val createdAtMs: Long = 0L,
    val sentAtMs: Long? = null,
)

/** Root persisted document for per-account notice drafts, templates, and scheduled queue. */
@Serializable
data class GroupNoticeComposerSnapshot(
    val version: Int = GroupNoticeComposerStore.SCHEMA_VERSION,
    val drafts: Map<String, GroupNoticeDraft> = emptyMap(),
    val templates: Map<String, List<GroupNoticeTemplate>> = emptyMap(),
    val scheduledNotices: List<ScheduledGroupNotice> = emptyList(),
)

/**
 * Atomic local JSON store (`kotlinx-serialization-json`) for per-group notice drafts,
 * reusable templates, and scheduled group notices.
 *
 * Canonical account scopes (`<gridCacheKey>_<64-hex-sha256>`) are partitioned under
 * `<rootDir>/<gridCacheKey>/<accountHash>/composer.json` via [AccountGridStorageHelper].
 * Non-canonical scopes fall back to `<rootDir>/<sha256-32>/composer.json` so raw account
 * names never appear on disk. Legacy flat files for canonical accounts are lazily migrated
 * into the canonical directory on first read or write and empty legacy folders are pruned.
 * Writes go to a sibling `.tmp` file before atomic rename.
 */
class GroupNoticeComposerStore(
    private val rootDir: File,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    maxTotalBytes: Long = DEFAULT_MAX_TOTAL_BYTES,
) {
    @Volatile
    private var effectiveMaxTotalBytes: Long = maxTotalBytes.coerceAtLeast(0L)

    val maxTotalBytes: Long get() = effectiveMaxTotalBytes

    private val lock = Any()
    private val snapshotCache = LinkedHashMap<String, GroupNoticeComposerSnapshot>(16, 0.75f, true)
    private var dirBytesInitialized: Boolean = false
    private val dirBytesByPath = HashMap<String, Long>()
    private var trackedTotalBytes: Long = 0L
    internal var diskReadCountForTest: Int = 0
        private set
    internal var directoryScanCountForTest: Int = 0
        private set
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val _revision = MutableStateFlow(0L)

    /** Monotonic revision incremented on every write so Compose UI can observe updates cleanly. */
    val revision: StateFlow<Long> = _revision.asStateFlow()

    fun loadSnapshot(accountScope: String): GroupNoticeComposerSnapshot = synchronized(lock) {
        readSnapshotLocked(accountScope)
    }

    fun loadDraft(accountScope: String, groupId: UUID): GroupNoticeDraft? = synchronized(lock) {
        readSnapshotLocked(accountScope).drafts[groupId.toString()]?.takeUnless { it.isBlank() }
    }

    fun saveDraft(
        accountScope: String,
        groupId: UUID,
        subject: String,
        body: String,
        attachmentItemId: String?,
        attachmentName: String?,
    ): GroupNoticeDraft? = synchronized(lock) {
        val key = groupId.toString()
        val current = readSnapshotLocked(accountScope)
        val candidate = GroupNoticeDraft(
            groupId = key,
            subject = subject,
            body = body,
            attachmentItemId = attachmentItemId?.takeIf { it.isNotBlank() },
            attachmentName = attachmentName?.takeIf { it.isNotBlank() },
            updatedAtMs = clockMs(),
        )
        val updatedDrafts = if (candidate.isBlank()) {
            current.drafts - key
        } else {
            current.drafts + (key to candidate)
        }
        writeSnapshotLocked(accountScope, current.copy(drafts = updatedDrafts))
        candidate.takeUnless { it.isBlank() }
    }

    fun clearDraft(accountScope: String, groupId: UUID) {
        synchronized(lock) {
            val key = groupId.toString()
            val current = readSnapshotLocked(accountScope)
            if (key in current.drafts) {
                writeSnapshotLocked(accountScope, current.copy(drafts = current.drafts - key))
            }
        }
    }

    fun loadTemplates(accountScope: String, groupId: UUID): List<GroupNoticeTemplate> = synchronized(lock) {
        readSnapshotLocked(accountScope).templates[groupId.toString()].orEmpty()
    }

    fun saveTemplate(
        accountScope: String,
        groupId: UUID,
        name: String,
        subject: String,
        body: String,
        attachmentItemId: String?,
        attachmentName: String?,
        templateId: String = UUID.randomUUID().toString(),
    ): GroupNoticeTemplate = synchronized(lock) {
        val key = groupId.toString()
        val cleanName = name.trim().ifEmpty { subject.trim().ifEmpty { "Template" } }
        val template = GroupNoticeTemplate(
            id = templateId,
            groupId = key,
            name = cleanName,
            subject = subject,
            body = body,
            attachmentItemId = attachmentItemId?.takeIf { it.isNotBlank() },
            attachmentName = attachmentName?.takeIf { it.isNotBlank() },
            createdAtMs = clockMs(),
        )
        val current = readSnapshotLocked(accountScope)
        val existing = current.templates[key].orEmpty().filterNot { it.id == templateId }
        val updatedList = (listOf(template) + existing).take(MAX_TEMPLATES_PER_GROUP)
        writeSnapshotLocked(accountScope, current.copy(templates = current.templates + (key to updatedList)))
        template
    }

    fun deleteTemplate(accountScope: String, groupId: UUID, templateId: String): Boolean = synchronized(lock) {
        val key = groupId.toString()
        val current = readSnapshotLocked(accountScope)
        val existing = current.templates[key].orEmpty()
        val remaining = existing.filterNot { it.id == templateId }
        if (remaining.size == existing.size) return@synchronized false
        val updatedMap = if (remaining.isEmpty()) {
            current.templates - key
        } else {
            current.templates + (key to remaining)
        }
        writeSnapshotLocked(accountScope, current.copy(templates = updatedMap))
        true
    }

    fun loadScheduledNotices(accountScope: String, groupId: UUID? = null): List<ScheduledGroupNotice> = synchronized(lock) {
        val all = readSnapshotLocked(accountScope).scheduledNotices
        val filtered = if (groupId == null) {
            all
        } else {
            val key = groupId.toString()
            all.filter { it.groupId == key }
        }
        filtered.sortedBy { it.scheduledAtMs }
    }

    fun loadAllScheduledNotices(): List<ScheduledGroupNotice> = synchronized(lock) {
        if (!rootDir.isDirectory) return@synchronized emptyList()
        val results = ArrayList<ScheduledGroupNotice>()
        val seenIds = HashSet<String>()
        val children = rootDir.listFiles().orEmpty()
        // Scan canonical <rootDir>/<gridCacheKey>/<accountHash>/composer.json first so migrated
        // records take precedence over any unpruned legacy flat files.
        for (dir in children) {
            if (!dir.isDirectory) continue
            for (accountDir in dir.listFiles().orEmpty()) {
                if (!accountDir.isDirectory) continue
                val snap = readFileLocked(File(accountDir, FILE_NAME)) ?: continue
                for (notice in snap.scheduledNotices) {
                    if (seenIds.add(notice.id)) {
                        val _ = results.add(notice)
                    }
                }
            }
        }
        // Then scan legacy flat <rootDir>/<sha256-32>/composer.json directories.
        for (dir in children) {
            if (!dir.isDirectory) continue
            val snap = readFileLocked(File(dir, FILE_NAME)) ?: continue
            for (notice in snap.scheduledNotices) {
                if (seenIds.add(notice.id)) {
                    val _ = results.add(notice)
                }
            }
        }
        results.sortedBy { it.scheduledAtMs }
    }

    /** Returns all scheduled notice IDs stored for [accountScope] across canonical and legacy files. */
    fun scheduledNoticeIdsForAccount(accountScope: String): Set<String> {
        val normalized = accountScope.trim()
        if (normalized.isEmpty()) return emptySet()
        return synchronized(lock) {
            val target = resolveFiles(normalized)
            val ids = LinkedHashSet<String>()
            readFileLocked(target.primaryFile)?.scheduledNotices?.forEach { val _ = ids.add(it.id) }
            target.legacyFile?.let { legacy ->
                readFileLocked(legacy)?.scheduledNotices?.forEach { val _ = ids.add(it.id) }
            }
            ids
        }
    }

    /**
     * Returns all scheduled notice IDs stored under [gridCacheKey] (canonical grid directory plus
     * any unmigrated flat legacy files whose notice scope belongs to [gridCacheKey]).
     * Rejects blank grid keys.
     */
    fun scheduledNoticeIdsForGrid(gridCacheKey: String): Set<String> {
        if (gridCacheKey.isBlank()) return emptySet()
        return synchronized(lock) {
            if (!rootDir.isDirectory) return@synchronized emptySet()
            val safeGrid = GridCacheKey.sanitize(gridCacheKey)
            val ids = LinkedHashSet<String>()
            val gridDir = File(rootDir, safeGrid)
            if (gridDir.isDirectory && gridDir.parentFile == rootDir) {
                for (accountDir in gridDir.listFiles().orEmpty()) {
                    if (!accountDir.isDirectory) continue
                    readFileLocked(File(accountDir, FILE_NAME))?.scheduledNotices?.forEach {
                        val _ = ids.add(it.id)
                    }
                }
            }
            for (child in rootDir.listFiles().orEmpty()) {
                if (!child.isDirectory) continue
                val snap = readFileLocked(File(child, FILE_NAME)) ?: continue
                for (notice in snap.scheduledNotices) {
                    if (matchesGrid(notice.accountScope, gridCacheKey)) {
                        val _ = ids.add(notice.id)
                    }
                }
            }
            ids
        }
    }

    /** Delete all canonical and legacy composer files for [accountScope] and prune empty parents. */
    fun clearAccount(accountScope: String): Boolean {
        val normalized = accountScope.trim()
        if (normalized.isEmpty()) return false
        return synchronized(lock) {
            val target = resolveFiles(normalized)
            val _ = snapshotCache.remove(target.accountKey)
            var deleted = false
            val primaryDir = target.primaryFile.parentFile
            if (primaryDir != null &&
                AccountGridStorageHelper.clearAccountDir(
                    rootDir = rootDir,
                    accountDir = primaryDir,
                    pruneEmptyParents = target.legacyFile != null,
                )
            ) {
                updateTrackedDirBytesLocked(primaryDir, 0L)
                deleted = true
            }
            val legacyDir = target.legacyFile?.parentFile
            if (legacyDir != null &&
                AccountGridStorageHelper.clearAccountDir(
                    rootDir = rootDir,
                    accountDir = legacyDir,
                    pruneEmptyParents = false,
                )
            ) {
                updateTrackedDirBytesLocked(legacyDir, 0L)
                deleted = true
            }
            if (deleted) {
                _revision.update { it + 1L }
            }
            deleted
        }
    }

    /**
     * Delete all composer files stored under `<rootDir>/<safeGrid>/`.
     * Rejects blank grid keys so [GridCacheKey.DEFAULT] is never accidentally purged.
     */
    fun clearGrid(gridCacheKey: String): Boolean {
        if (gridCacheKey.isBlank()) return false
        return synchronized(lock) {
            val safeGridPrefix = "${GridCacheKey.sanitize(gridCacheKey)}/"
            val _ = snapshotCache.keys.removeAll { it.startsWith(safeGridPrefix) }
            val deleted = AccountGridStorageHelper.clearCanonicalGridDir(
                rootDir = rootDir,
                gridCacheKey = gridCacheKey,
                rejectBlank = true,
            )
            if (deleted) {
                invalidateDirBytesLocked()
                _revision.update { it + 1L }
            }
            deleted
        }
    }

    /** Delete all persisted composer files across every canonical grid and legacy directory. */
    fun clearAllGrids(): Boolean = synchronized(lock) {
        snapshotCache.clear()
        invalidateDirBytesLocked()
        if (!rootDir.isDirectory) return@synchronized false
        val children = rootDir.listFiles() ?: return@synchronized false
        var deleted = false
        for (child in children) {
            if (runCatching { child.deleteRecursively() }.getOrDefault(false)) {
                deleted = true
            }
        }
        if (deleted) {
            _revision.update { it + 1L }
        }
        deleted
    }

    /** Per-grid bytes across canonical `<rootDir>/<gridCacheKey>/<accountHash>/composer.json` dirs. */
    fun perGridBytesOnDisk(): Map<String, Long> = synchronized(lock) {
        AccountGridStorageHelper.perCanonicalGridBytesOnDisk(
            rootDir = rootDir,
            targetFileName = FILE_NAME,
        )
    }

    /**
     * Total bytes stored under unmigrated flat `<rootDir>/<hash>/composer.json` directories
     * that cannot be attributed to a canonical `<gridCacheKey>` parent directory.
     */
    fun sharedLegacyBytesOnDisk(): Long = synchronized(lock) {
        if (!rootDir.isDirectory) return@synchronized 0L
        var total = 0L
        for (child in rootDir.listFiles().orEmpty()) {
            if (!child.isDirectory) continue
            val file = File(child, FILE_NAME)
            if (file.isFile) {
                total += file.length().coerceAtLeast(0L)
            }
        }
        total
    }

    fun scheduleNotice(notice: ScheduledGroupNotice): ScheduledGroupNotice = synchronized(lock) {
        val current = readSnapshotLocked(notice.accountScope)
        val existing = current.scheduledNotices.filterNot { it.id == notice.id }
        val updated = (existing + notice).sortedBy { it.scheduledAtMs }.takeLast(MAX_SCHEDULED_PER_ACCOUNT)
        writeSnapshotLocked(notice.accountScope, current.copy(scheduledNotices = updated))
        notice
    }

    fun updateScheduledNotice(
        accountScope: String,
        noticeId: String,
        transform: (ScheduledGroupNotice) -> ScheduledGroupNotice,
    ): ScheduledGroupNotice? = synchronized(lock) {
        val current = readSnapshotLocked(accountScope)
        var updatedNotice: ScheduledGroupNotice? = null
        val updatedList = current.scheduledNotices.map { item ->
            if (item.id == noticeId) {
                val next = transform(item)
                updatedNotice = next
                next
            } else {
                item
            }
        }
        if (updatedNotice != null) {
            writeSnapshotLocked(accountScope, current.copy(scheduledNotices = updatedList))
        }
        updatedNotice
    }

    fun deleteScheduledNotice(accountScope: String, noticeId: String): Boolean = synchronized(lock) {
        val current = readSnapshotLocked(accountScope)
        val remaining = current.scheduledNotices.filterNot { it.id == noticeId }
        if (remaining.size == current.scheduledNotices.size) return@synchronized false
        writeSnapshotLocked(accountScope, current.copy(scheduledNotices = remaining))
        true
    }

    /** Total bytes currently occupied by persisted group notice composer files across all accounts. */
    fun totalBytesOnDisk(): Long = synchronized(lock) {
        totalBytesOnDiskLocked()
    }

    /**
     * Tier 4 emergency reclamation freeing at least [bytesToFree] bytes.
     *
     * Priority order:
     * 1. Terminal scheduled notices (`SENT`, `FAILED`, `CANCELLED`) — inactive accounts first, then active.
     * 2. Oldest inactive account directories.
     * 3. Active account fallback (`PENDING`/`DUE_OFFLINE` notices, then templates, then drafts).
     */
    fun reclaimBytes(
        bytesToFree: Long,
        activeAccountScope: String? = null,
    ): PurgeResult {
        if (bytesToFree <= 0L) return PurgeResult()
        return synchronized(lock) {
            val protectedDirs = activeAccountScope?.takeIf { it.isNotBlank() }?.let { scope ->
                val resolved = resolveFiles(scope)
                listOfNotNull(resolved.primaryFile.parentFile, resolved.legacyFile?.parentFile)
            }.orEmpty()
            reclaimBytesLocked(
                bytesToFree = bytesToFree,
                protectedDirs = protectedDirs,
                allowProtectedFallback = true,
            )
        }
    }

    private data class ResolvedSnapshotFiles(
        val accountKey: String,
        val primaryFile: File,
        val legacyFile: File?,
    )

    private fun readSnapshotLocked(accountScope: String): GroupNoticeComposerSnapshot {
        val target = resolveFiles(accountScope)
        snapshotCache[target.accountKey]?.let { return it }
        val legacy = target.legacyFile
        if (!target.primaryFile.isFile && legacy != null && legacy.isFile) {
            migrateLegacyFileLocked(legacy, target.primaryFile)
        }
        val file = when {
            target.primaryFile.isFile -> target.primaryFile

            legacy != null && legacy.isFile -> legacy

            else -> {
                val empty = GroupNoticeComposerSnapshot()
                putCachedLocked(target.accountKey, empty)
                return empty
            }
        }
        val snapshot = readFileLocked(file) ?: GroupNoticeComposerSnapshot()
        putCachedLocked(target.accountKey, snapshot)
        return snapshot
    }

    private fun readFileLocked(file: File): GroupNoticeComposerSnapshot? {
        if (!file.isFile) return null
        diskReadCountForTest += 1
        return runCatching {
            val raw = file.readText(Charsets.UTF_8)
            val parsed = json.decodeFromString(GroupNoticeComposerSnapshot.serializer(), raw)
            if (parsed.version != SCHEMA_VERSION) null else parsed
        }.getOrNull()
    }

    private fun writeSnapshotLocked(accountScope: String, snapshot: GroupNoticeComposerSnapshot) {
        val target = resolveFiles(accountScope)
        if (snapshot.isEmpty()) {
            if (target.primaryFile.exists()) {
                val _ = runCatching { target.primaryFile.delete() }
                AccountGridStorageHelper.pruneEmptyParents(rootDir, target.primaryFile.parentFile)
                target.primaryFile.parentFile?.let { updateTrackedDirBytesLocked(it, 0L) }
            }
            val legacy = target.legacyFile
            if (legacy != null && legacy.exists()) {
                val _ = runCatching { legacy.delete() }
                AccountGridStorageHelper.pruneEmptyParents(rootDir, legacy.parentFile)
                legacy.parentFile?.let { updateTrackedDirBytesLocked(it, 0L) }
            }
            putCachedLocked(target.accountKey, snapshot)
            _revision.update { it + 1L }
            return
        }
        val encoded = json.encodeToString(GroupNoticeComposerSnapshot.serializer(), snapshot)
        val encodedBytes = encoded.toByteArray(Charsets.UTF_8)
        val saved = AccountGridStorageHelper.writeAtomically(
            target = target.primaryFile,
            bytes = encodedBytes,
            fallbackToDirectWrite = true,
        )
        if (saved) {
            putCachedLocked(target.accountKey, snapshot)
            target.primaryFile.parentFile?.let { updateTrackedDirBytesLocked(it, encodedBytes.size.toLong()) }
            val legacy = target.legacyFile
            if (legacy != null && legacy.exists()) {
                val _ = runCatching { legacy.delete() }
                AccountGridStorageHelper.pruneEmptyParents(rootDir, legacy.parentFile)
                legacy.parentFile?.let { updateTrackedDirBytesLocked(it, 0L) }
            }
        } else {
            val _ = snapshotCache.remove(target.accountKey)
        }
        if (effectiveMaxTotalBytes > 0L) {
            ensureDirBytesInitializedLocked()
            val excess = trackedTotalBytes - effectiveMaxTotalBytes
            if (excess > 0L) {
                val _ = reclaimBytesLocked(
                    bytesToFree = excess,
                    protectedDirs = listOfNotNull(target.primaryFile.parentFile, target.legacyFile?.parentFile),
                    allowProtectedFallback = false,
                )
            }
        }
        _revision.update { it + 1L }
    }

    private fun GroupNoticeComposerSnapshot.isEmpty(): Boolean = drafts.isEmpty() && templates.isEmpty() && scheduledNotices.isEmpty()

    private fun listComposerDirsLocked(): List<File> {
        directoryScanCountForTest += 1
        if (!rootDir.isDirectory) return emptyList()
        val dirs = ArrayList<File>()
        for (child in rootDir.listFiles().orEmpty()) {
            if (!child.isDirectory) continue
            if (File(child, FILE_NAME).isFile) {
                val _ = dirs.add(child)
            }
            for (accountDir in child.listFiles().orEmpty()) {
                if (accountDir.isDirectory && File(accountDir, FILE_NAME).isFile) {
                    val _ = dirs.add(accountDir)
                }
            }
        }
        dirs.sortWith(compareBy<File> { File(it, FILE_NAME).lastModified() }.thenBy { it.absolutePath })
        return dirs
    }

    private fun totalBytesOnDiskLocked(): Long {
        var total = 0L
        for (dir in listComposerDirsLocked()) {
            total += File(dir, FILE_NAME).length().coerceAtLeast(0L)
        }
        return total
    }

    private fun reclaimBytesLocked(
        bytesToFree: Long,
        protectedDirs: List<File>,
        allowProtectedFallback: Boolean,
    ): PurgeResult {
        if (bytesToFree <= 0L || !rootDir.isDirectory) return PurgeResult()
        val protectedCanonicals = protectedDirs.mapTo(HashSet()) { dir ->
            runCatching { dir.canonicalFile }.getOrElse { dir.absoluteFile }
        }
        val dirs = listComposerDirsLocked()
        if (dirs.isEmpty()) return PurgeResult()

        val inactiveDirs = ArrayList<File>()
        val activeDirs = ArrayList<File>()
        for (dir in dirs) {
            val canonical = runCatching { dir.canonicalFile }.getOrElse { dir.absoluteFile }
            if (canonical in protectedCanonicals) {
                val _ = activeDirs.add(dir)
            } else {
                val _ = inactiveDirs.add(dir)
            }
        }

        var filesRemoved = 0
        var bytesFreed = 0L
        var mutated = false

        fun deleteAccountDir(dir: File, bytes: Long) {
            cacheKeyForDir(dir)?.let { val _ = snapshotCache.remove(it) }
            if (runCatching { dir.deleteRecursively() }.getOrDefault(false)) {
                AccountGridStorageHelper.pruneEmptyParents(rootDir, dir.parentFile)
                updateTrackedDirBytesLocked(dir, 0L)
                filesRemoved += 1
                bytesFreed += bytes
                mutated = true
            }
        }

        fun rewriteOrDelete(dir: File, updated: GroupNoticeComposerSnapshot) {
            val file = File(dir, FILE_NAME)
            val before = file.length().coerceAtLeast(0L)
            if (updated.isEmpty()) {
                deleteAccountDir(dir, before)
            } else {
                val encoded = json.encodeToString(GroupNoticeComposerSnapshot.serializer(), updated)
                val encodedBytes = encoded.toByteArray(Charsets.UTF_8)
                val saved = AccountGridStorageHelper.writeAtomically(
                    target = file,
                    bytes = encodedBytes,
                    fallbackToDirectWrite = true,
                )
                val after = file.length().coerceAtLeast(0L)
                cacheKeyForDir(dir)?.let { key ->
                    if (saved && snapshotCache.containsKey(key)) {
                        putCachedLocked(key, updated)
                    } else {
                        val _ = snapshotCache.remove(key)
                    }
                }
                updateTrackedDirBytesLocked(dir, after)
                val delta = (before - after).coerceAtLeast(0L)
                bytesFreed += delta
                mutated = true
            }
        }

        // Pass 1: reclaim terminal scheduled notices (SENT / FAILED / CANCELLED) — inactive first, then active.
        val terminalStatuses = setOf(
            ScheduledNoticeStatus.SENT,
            ScheduledNoticeStatus.FAILED,
            ScheduledNoticeStatus.CANCELLED,
        )
        for (dir in inactiveDirs + activeDirs) {
            if (bytesFreed >= bytesToFree) break
            val file = File(dir, FILE_NAME)
            val snap = readFileLocked(file) ?: continue
            val remaining = snap.scheduledNotices.filterNot { it.status in terminalStatuses }
            if (remaining.size < snap.scheduledNotices.size) {
                rewriteOrDelete(dir, snap.copy(scheduledNotices = remaining))
            }
        }

        // Pass 2: evict oldest inactive account directories.
        for (dir in inactiveDirs) {
            if (bytesFreed >= bytesToFree) break
            if (!dir.exists()) continue
            deleteAccountDir(dir, AccountGridStorageHelper.directoryBytes(dir))
        }

        // Pass 3: active account fallback (only when allowed, i.e. Tier 4 LOW_DISK_SPACE).
        if (allowProtectedFallback && bytesFreed < bytesToFree) {
            for (dir in activeDirs) {
                if (bytesFreed >= bytesToFree) break
                val file = File(dir, FILE_NAME)
                if (!file.isFile) continue
                var snap = readFileLocked(file)
                if (snap == null) {
                    deleteAccountDir(dir, AccountGridStorageHelper.directoryBytes(dir))
                    continue
                }
                if (snap.scheduledNotices.isNotEmpty() && bytesFreed < bytesToFree) {
                    snap = snap.copy(scheduledNotices = emptyList())
                    rewriteOrDelete(dir, snap)
                }
                if (snap.templates.isNotEmpty() && bytesFreed < bytesToFree && file.isFile) {
                    snap = snap.copy(templates = emptyMap())
                    rewriteOrDelete(dir, snap)
                }
                if (snap.drafts.isNotEmpty() && bytesFreed < bytesToFree && file.isFile) {
                    snap = snap.copy(drafts = emptyMap())
                    rewriteOrDelete(dir, snap)
                }
            }
        }

        if (mutated) {
            _revision.update { it + 1L }
        }
        return PurgeResult(filesRemoved = filesRemoved, bytesFreed = bytesFreed)
    }

    private fun resolveFiles(accountScope: String): ResolvedSnapshotFiles {
        val normalized = accountScope.trim().ifEmpty { DEFAULT_ACCOUNT_SCOPE }
        val resolved = AccountGridStorageHelper.resolveAccountKey(rootDir, normalized)
            ?: error("Normalized accountScope must be non-empty")
        return if (resolved.gridKey != null) {
            val legacyDir = File(rootDir, AccountGridStorageHelper.fallbackAccountDirName(normalized))
            ResolvedSnapshotFiles(
                accountKey = resolved.accountKey,
                primaryFile = File(resolved.dir, FILE_NAME),
                legacyFile = File(legacyDir, FILE_NAME),
            )
        } else {
            ResolvedSnapshotFiles(
                accountKey = resolved.accountKey,
                primaryFile = File(resolved.dir, FILE_NAME),
                legacyFile = null,
            )
        }
    }

    private fun putCachedLocked(accountKey: String, snapshot: GroupNoticeComposerSnapshot) {
        snapshotCache[accountKey] = snapshot
        while (snapshotCache.size > DEFAULT_MAX_CACHED_ACCOUNTS) {
            val eldest = snapshotCache.entries.iterator().next().key
            val _ = snapshotCache.remove(eldest)
        }
    }

    private fun cacheKeyForDir(dir: File): String? {
        val rootCanonical = runCatching { rootDir.canonicalFile }.getOrElse { rootDir.absoluteFile }
        val dirCanonical = runCatching { dir.canonicalFile }.getOrElse { dir.absoluteFile }
        val parent = dirCanonical.parentFile ?: return null
        return when {
            parent == rootCanonical -> dirCanonical.name
            parent.parentFile == rootCanonical -> "${parent.name}/${dirCanonical.name}"
            else -> null
        }
    }

    private fun canonicalPathKey(dir: File): String = runCatching { dir.canonicalPath }.getOrElse { dir.absolutePath }

    private fun ensureDirBytesInitializedLocked() {
        if (dirBytesInitialized) return
        dirBytesByPath.clear()
        var total = 0L
        for (dir in listComposerDirsLocked()) {
            val bytes = File(dir, FILE_NAME).length().coerceAtLeast(0L)
            if (bytes > 0L) {
                dirBytesByPath[canonicalPathKey(dir)] = bytes
                total += bytes
            }
        }
        trackedTotalBytes = total
        dirBytesInitialized = true
    }

    private fun updateTrackedDirBytesLocked(dir: File, newBytes: Long) {
        if (!dirBytesInitialized) return
        val key = canonicalPathKey(dir)
        val clamped = newBytes.coerceAtLeast(0L)
        val previous = dirBytesByPath[key] ?: 0L
        if (clamped == 0L) {
            val _ = dirBytesByPath.remove(key)
        } else {
            dirBytesByPath[key] = clamped
        }
        trackedTotalBytes = (trackedTotalBytes - previous + clamped).coerceAtLeast(0L)
    }

    private fun invalidateDirBytesLocked() {
        dirBytesInitialized = false
        dirBytesByPath.clear()
        trackedTotalBytes = 0L
    }

    private fun migrateLegacyFileLocked(
        legacyFile: File,
        canonicalFile: File,
    ) {
        val canonicalDir = canonicalFile.parentFile ?: return
        if (!canonicalDir.isDirectory && !canonicalDir.mkdirs()) return
        var moved = runCatching { legacyFile.renameTo(canonicalFile) }.getOrDefault(false)
        if (!moved) {
            val tmp = File(canonicalDir, "$FILE_NAME.tmp")
            moved = runCatching {
                val _ = legacyFile.copyTo(tmp, overwrite = true)
                if (tmp.renameTo(canonicalFile)) {
                    val _ = legacyFile.delete()
                    true
                } else {
                    val _ = tmp.delete()
                    false
                }
            }.getOrElse {
                val _ = tmp.delete()
                false
            }
        }
        if (moved) {
            AccountGridStorageHelper.pruneEmptyParents(rootDir, legacyFile.parentFile)
            legacyFile.parentFile?.let { updateTrackedDirBytesLocked(it, 0L) }
            updateTrackedDirBytesLocked(canonicalDir, canonicalFile.length().coerceAtLeast(0L))
        }
    }

    companion object {
        const val SCHEMA_VERSION: Int = 1
        const val DIRECTORY_NAME: String = "group_notice_composer"
        const val DEFAULT_ACCOUNT_SCOPE: String = "default"
        const val DEFAULT_MAX_TOTAL_BYTES: Long = 2L * 1024L * 1024L
        const val DEFAULT_MAX_CACHED_ACCOUNTS: Int = 16
        private const val FILE_NAME: String = "composer.json"
        private const val MAX_TEMPLATES_PER_GROUP: Int = 25
        private const val MAX_SCHEDULED_PER_ACCOUNT: Int = 100

        /** True when [accountScope] canonically belongs to [gridCacheKey]. */
        fun matchesGrid(accountScope: String, gridCacheKey: String): Boolean {
            if (gridCacheKey.isBlank()) return false
            val canonical = ChatLogStore.parseCanonicalAccountScope(accountScope.trim()) ?: return false
            return canonical.first == GridCacheKey.sanitize(gridCacheKey)
        }
    }
}
