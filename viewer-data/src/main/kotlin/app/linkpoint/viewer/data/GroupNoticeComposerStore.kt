package app.linkpoint.viewer.data

import app.linkpoint.core.cache.PurgeResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.security.MessageDigest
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
 * Scoped by hashed [accountScope] under `<rootDir>/<sha256-prefix>/composer.json` so raw
 * account names never appear on disk. Writes go to a sibling `.tmp` file before atomic rename.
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
        if (!rootDir.exists()) return@synchronized emptyList()
        val results = ArrayList<ScheduledGroupNotice>()
        val children = rootDir.listFiles().orEmpty()
        for (dir in children) {
            if (!dir.isDirectory) continue
            val file = File(dir, FILE_NAME)
            val snap = readFileLocked(file) ?: continue
            val _ = results.addAll(snap.scheduledNotices)
        }
        results.sortedBy { it.scheduledAtMs }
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
            reclaimBytesLocked(
                bytesToFree = bytesToFree,
                protectedDir = activeAccountScope?.takeIf { it.isNotBlank() }?.let { snapshotFileFor(it).parentFile },
                allowProtectedFallback = true,
            )
        }
    }

    private fun readSnapshotLocked(accountScope: String): GroupNoticeComposerSnapshot {
        val file = snapshotFileFor(accountScope)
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
        val target = snapshotFileFor(accountScope)
        val parent = target.parentFile
        if (snapshot.isEmpty()) {
            if (target.exists()) {
                val _ = target.delete()
                AccountGridStorageHelper.pruneEmptyParents(rootDir, parent)
            }
            _revision.update { it + 1L }
            return
        }
        if (parent != null && !parent.exists()) {
            val _ = parent.mkdirs()
        }
        writeFileLocked(target, snapshot)
        if (effectiveMaxTotalBytes > 0L) {
            val excess = totalBytesOnDiskLocked() - effectiveMaxTotalBytes
            if (excess > 0L) {
                val _ = reclaimBytesLocked(
                    bytesToFree = excess,
                    protectedDir = parent,
                    allowProtectedFallback = false,
                )
            }
        }
        _revision.update { it + 1L }
    }

    private fun writeFileLocked(target: File, snapshot: GroupNoticeComposerSnapshot) {
        val parent = target.parentFile
        val tmp = File(parent, "$FILE_NAME.tmp")
        val encoded = json.encodeToString(GroupNoticeComposerSnapshot.serializer(), snapshot)
        tmp.writeText(encoded, Charsets.UTF_8)
        if (!tmp.renameTo(target)) {
            target.writeText(encoded, Charsets.UTF_8)
            val _ = tmp.delete()
        }
    }

    private fun GroupNoticeComposerSnapshot.isEmpty(): Boolean = drafts.isEmpty() && templates.isEmpty() && scheduledNotices.isEmpty()

    private fun totalBytesOnDiskLocked(): Long {
        if (!rootDir.isDirectory) return 0L
        var total = 0L
        for (dir in rootDir.listFiles().orEmpty()) {
            if (!dir.isDirectory) continue
            val file = File(dir, FILE_NAME)
            if (file.isFile) {
                total += file.length().coerceAtLeast(0L)
            }
        }
        return total
    }

    private fun reclaimBytesLocked(
        bytesToFree: Long,
        protectedDir: File?,
        allowProtectedFallback: Boolean,
    ): PurgeResult {
        if (bytesToFree <= 0L || !rootDir.isDirectory) return PurgeResult()
        val protectedCanonical = protectedDir?.let { runCatching { it.canonicalFile }.getOrElse { _ -> it.absoluteFile } }
        val dirs = rootDir.listFiles().orEmpty()
            .filter { it.isDirectory && File(it, FILE_NAME).isFile }
            .sortedWith(compareBy<File> { File(it, FILE_NAME).lastModified() }.thenBy { it.name })
        if (dirs.isEmpty()) return PurgeResult()

        val inactiveDirs = ArrayList<File>()
        val activeDirs = ArrayList<File>()
        for (dir in dirs) {
            val canonical = runCatching { dir.canonicalFile }.getOrElse { dir.absoluteFile }
            if (protectedCanonical != null && canonical == protectedCanonical) {
                val _ = activeDirs.add(dir)
            } else {
                val _ = inactiveDirs.add(dir)
            }
        }

        var filesRemoved = 0
        var bytesFreed = 0L
        var mutated = false

        fun rewriteOrDelete(dir: File, updated: GroupNoticeComposerSnapshot) {
            val file = File(dir, FILE_NAME)
            val before = file.length().coerceAtLeast(0L)
            if (updated.isEmpty()) {
                if (runCatching { dir.deleteRecursively() }.getOrDefault(false)) {
                    filesRemoved += 1
                    bytesFreed += before
                    mutated = true
                }
            } else {
                writeFileLocked(file, updated)
                val after = file.length().coerceAtLeast(0L)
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
            val bytes = AccountGridStorageHelper.directoryBytes(dir)
            if (runCatching { dir.deleteRecursively() }.getOrDefault(false)) {
                filesRemoved += 1
                bytesFreed += bytes
                mutated = true
            }
        }

        // Pass 3: active account fallback (only when allowed, i.e. Tier 4 LOW_DISK_SPACE).
        if (allowProtectedFallback && bytesFreed < bytesToFree) {
            for (dir in activeDirs) {
                if (bytesFreed >= bytesToFree) break
                val file = File(dir, FILE_NAME)
                if (!file.isFile) continue
                var snap = readFileLocked(file)
                if (snap == null) {
                    val bytes = AccountGridStorageHelper.directoryBytes(dir)
                    if (runCatching { dir.deleteRecursively() }.getOrDefault(false)) {
                        filesRemoved += 1
                        bytesFreed += bytes
                        mutated = true
                    }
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

    private fun snapshotFileFor(accountScope: String): File {
        val hash = sha256Hex(accountScope.ifBlank { DEFAULT_ACCOUNT_SCOPE }).take(32)
        return File(File(rootDir, hash), FILE_NAME)
    }

    private fun sha256Hex(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) {
            val v = b.toInt() and 0xFF
            val _ = sb.append(HEX_CHARS[v ushr 4]).append(HEX_CHARS[v and 0x0F])
        }
        return sb.toString()
    }

    companion object {
        const val SCHEMA_VERSION: Int = 1
        const val DIRECTORY_NAME: String = "group_notice_composer"
        const val DEFAULT_ACCOUNT_SCOPE: String = "default"
        const val DEFAULT_MAX_TOTAL_BYTES: Long = 2L * 1024L * 1024L
        private const val FILE_NAME: String = "composer.json"
        private const val MAX_TEMPLATES_PER_GROUP: Int = 25
        private const val MAX_SCHEDULED_PER_ACCOUNT: Int = 100
        private const val HEX_CHARS: String = "0123456789abcdef"
    }
}
