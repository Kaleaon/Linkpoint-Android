package app.linkpoint.viewer.data

import app.linkpoint.core.cache.GridCacheKey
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
) {
    private val lock = Any()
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
            var deleted = false
            val primaryDir = target.primaryFile.parentFile
            if (primaryDir != null &&
                AccountGridStorageHelper.clearAccountDir(
                    rootDir = rootDir,
                    accountDir = primaryDir,
                    pruneEmptyParents = target.legacyFile != null,
                )
            ) {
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
            val deleted = AccountGridStorageHelper.clearCanonicalGridDir(
                rootDir = rootDir,
                gridCacheKey = gridCacheKey,
                rejectBlank = true,
            )
            if (deleted) {
                _revision.update { it + 1L }
            }
            deleted
        }
    }

    /** Delete all persisted composer files across every canonical grid and legacy directory. */
    fun clearAllGrids(): Boolean = synchronized(lock) {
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

    private data class ResolvedSnapshotFiles(
        val primaryFile: File,
        val legacyFile: File?,
    )

    private fun readSnapshotLocked(accountScope: String): GroupNoticeComposerSnapshot {
        val target = resolveFiles(accountScope)
        val legacy = target.legacyFile
        if (!target.primaryFile.isFile && legacy != null && legacy.isFile) {
            migrateLegacyFileLocked(legacy, target.primaryFile)
        }
        val file = when {
            target.primaryFile.isFile -> target.primaryFile
            legacy != null && legacy.isFile -> legacy
            else -> return GroupNoticeComposerSnapshot()
        }
        return readFileLocked(file) ?: GroupNoticeComposerSnapshot()
    }

    private fun readFileLocked(file: File): GroupNoticeComposerSnapshot? {
        if (!file.isFile) return null
        return runCatching {
            val raw = file.readText(Charsets.UTF_8)
            val parsed = json.decodeFromString(GroupNoticeComposerSnapshot.serializer(), raw)
            if (parsed.version != SCHEMA_VERSION) null else parsed
        }.getOrNull()
    }

    private fun writeSnapshotLocked(accountScope: String, snapshot: GroupNoticeComposerSnapshot) {
        val target = resolveFiles(accountScope)
        val encoded = json.encodeToString(GroupNoticeComposerSnapshot.serializer(), snapshot)
        val saved = AccountGridStorageHelper.writeAtomically(
            target = target.primaryFile,
            bytes = encoded.toByteArray(Charsets.UTF_8),
            fallbackToDirectWrite = true,
        )
        if (saved) {
            val legacy = target.legacyFile
            if (legacy != null && legacy.exists()) {
                val _ = runCatching { legacy.delete() }
                AccountGridStorageHelper.pruneEmptyParents(rootDir, legacy.parentFile)
            }
        }
        _revision.update { it + 1L }
    }

    private fun resolveFiles(accountScope: String): ResolvedSnapshotFiles {
        val normalized = accountScope.trim().ifEmpty { DEFAULT_ACCOUNT_SCOPE }
        val resolved = AccountGridStorageHelper.resolveAccountKey(rootDir, normalized)
            ?: error("Normalized accountScope must be non-empty")
        return if (resolved.gridKey != null) {
            val legacyDir = File(rootDir, AccountGridStorageHelper.fallbackAccountDirName(normalized))
            ResolvedSnapshotFiles(
                primaryFile = File(resolved.dir, FILE_NAME),
                legacyFile = File(legacyDir, FILE_NAME),
            )
        } else {
            ResolvedSnapshotFiles(
                primaryFile = File(resolved.dir, FILE_NAME),
                legacyFile = null,
            )
        }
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
        }
    }

    companion object {
        const val SCHEMA_VERSION: Int = 1
        const val DIRECTORY_NAME: String = "group_notice_composer"
        const val DEFAULT_ACCOUNT_SCOPE: String = "default"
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
