package app.linkpoint.viewer.data

import java.io.File
import java.security.MessageDigest
import java.util.UUID
import kotlin.io.encoding.Base64

/** Identifies the notecard target a persisted draft belongs to. */
sealed interface NotecardDraftKey {
    /** Stable, filesystem-safe storage stem identifying this target. */
    val storageKey: String

    data class Edit(val itemId: UUID) : NotecardDraftKey {
        override val storageKey: String = "edit-$itemId"
    }

    data class Create(val folderId: UUID) : NotecardDraftKey {
        override val storageKey: String = "create-$folderId"
    }
}

/**
 * Serializable unsaved notecard draft persisted per account.
 *
 * Intentionally carries title and body text only: raw embedded-item blocks
 * stay in memory for the active edit session and are never written to disk.
 */
data class NotecardDraft(
    val targetKey: String,
    val title: String,
    val bodyText: String,
    val updatedAtMs: Long,
) {
    constructor(
        key: NotecardDraftKey,
        title: String,
        bodyText: String,
        updatedAtMs: Long,
    ) : this(key.storageKey, title, bodyText, updatedAtMs)

    /** True when the draft contains user edits beyond the initial editor state. */
    fun hasMeaningfulChanges(
        isCreate: Boolean,
        defaultTitle: String,
        initialBody: String,
    ): Boolean {
        if (isCreate) {
            return bodyText.isNotBlank() || title != defaultTitle
        }
        return bodyText != initialBody
    }
}

/**
 * Account-scoped atomic disk store for unsaved notecard drafts.
 *
 * Drafts live under `<rootDir>/<accountHash>/<storageKey>.draft`, where the
 * account directory is a truncated SHA-256 of the caller's account key, so
 * one account's drafts are never visible to (or overwritten by) another and
 * no account name reaches the filesystem. Writes go to a sibling temp file
 * and are renamed into place, so a crash mid-save leaves either the previous
 * draft or none, never a torn file. Loads fail closed: absent, unreadable,
 * corrupt, or target-mismatched content returns null instead of throwing.
 */
class NotecardDraftStore(
    private val rootDir: File,
) {
    private val lock = Any()

    /** True when a draft file currently exists on disk for this key and account. */
    fun exists(
        accountKey: String,
        key: NotecardDraftKey,
    ): Boolean = fileFor(accountKey, key)?.isFile == true

    /**
     * Load a persisted draft for ([accountKey], [key]).
     * Returns null when absent, unreadable, corrupt, or mismatched against
     * [NotecardDraftKey.storageKey] (fail-closed, never throws).
     */
    fun load(
        accountKey: String,
        key: NotecardDraftKey,
    ): NotecardDraft? {
        val file = fileFor(accountKey, key) ?: return null
        return synchronized(lock) {
            val lines = runCatching { file.readLines(Charsets.UTF_8) }.getOrNull() ?: return null
            if (lines.size != FIELD_COUNT || lines[0] != MAGIC || lines[1] != key.storageKey) {
                return null
            }
            val updatedAtMs = lines[2].toLongOrNull() ?: return null
            val title = decodeField(lines[3]) ?: return null
            val body = decodeField(lines[4]) ?: return null
            if (body.length > MAX_BODY_CHARS) return null
            NotecardDraft(key.storageKey, title, body, updatedAtMs)
        }
    }

    /**
     * Atomically persist [draft] for ([accountKey], [key]).
     * Returns false for a blank account key, an over-cap body, or any IO
     * failure; a failed save never destroys a previously stored draft.
     */
    fun save(
        accountKey: String,
        key: NotecardDraftKey,
        draft: NotecardDraft,
    ): Boolean {
        if (draft.bodyText.length > MAX_BODY_CHARS) return false
        val file = fileFor(accountKey, key) ?: return false
        return synchronized(lock) {
            runCatching {
                val dir = file.parentFile ?: return false
                if (!dir.isDirectory && !dir.mkdirs()) return false
                val tmp = File(dir, file.name + TMP_SUFFIX)
                val content = listOf(
                    MAGIC,
                    key.storageKey,
                    draft.updatedAtMs.toString(),
                    encodeField(draft.title),
                    encodeField(draft.bodyText),
                ).joinToString(separator = "\n", postfix = "\n")
                tmp.writeText(content, Charsets.UTF_8)
                if (!tmp.renameTo(file)) {
                    file.delete()
                    if (!tmp.renameTo(file)) {
                        tmp.delete()
                        return false
                    }
                }
                true
            }.getOrDefault(false)
        }
    }

    /** Delete any persisted draft for ([accountKey], [key]); missing succeeds. */
    fun clear(
        accountKey: String,
        key: NotecardDraftKey,
    ): Boolean {
        val file = fileFor(accountKey, key) ?: return false
        return synchronized(lock) {
            runCatching { !file.exists() || file.delete() }.getOrDefault(false)
        }
    }

    private fun fileFor(
        accountKey: String,
        key: NotecardDraftKey,
    ): File? {
        val normalized = accountKey.trim()
        if (normalized.isEmpty()) return null
        return File(File(rootDir, accountDirName(normalized)), key.storageKey + FILE_SUFFIX)
    }

    private fun encodeField(value: String): String = Base64.Default.encode(value.toByteArray(Charsets.UTF_8))

    private fun decodeField(value: String): String? = runCatching {
        String(Base64.Default.withPadding(Base64.PaddingOption.PRESENT_OPTIONAL).decode(value), Charsets.UTF_8)
    }.getOrNull()

    companion object {
        const val FILE_SUFFIX: String = ".draft"

        /** Matches the editor's saveable-text cap; longer bodies are rejected, never truncated. */
        const val MAX_BODY_CHARS: Int = 131_072

        private const val MAGIC: String = "linkpoint-notecard-draft-v1"
        private const val FIELD_COUNT: Int = 5
        private const val TMP_SUFFIX: String = ".tmp"

        /** Truncated SHA-256 hex of the account key; no account name reaches disk. */
        internal fun accountDirName(accountKey: String): String {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(accountKey.toByteArray(Charsets.UTF_8))
            return digest.joinToString(separator = "") { byte -> "%02x".format(byte) }.take(32)
        }
    }
}
