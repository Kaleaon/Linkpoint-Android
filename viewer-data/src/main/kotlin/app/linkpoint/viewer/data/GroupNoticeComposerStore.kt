package app.linkpoint.viewer.data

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
        if (parent != null && !parent.exists()) {
            val _ = parent.mkdirs()
        }
        val tmp = File(parent, "$FILE_NAME.tmp")
        val encoded = json.encodeToString(GroupNoticeComposerSnapshot.serializer(), snapshot)
        tmp.writeText(encoded, Charsets.UTF_8)
        if (!tmp.renameTo(target)) {
            target.writeText(encoded, Charsets.UTF_8)
            val _ = tmp.delete()
        }
        _revision.update { it + 1L }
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
        private const val FILE_NAME: String = "composer.json"
        private const val MAX_TEMPLATES_PER_GROUP: Int = 25
        private const val MAX_SCHEDULED_PER_ACCOUNT: Int = 100
        private const val HEX_CHARS: String = "0123456789abcdef"
    }
}
