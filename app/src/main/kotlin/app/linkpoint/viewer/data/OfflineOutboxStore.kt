package app.linkpoint.viewer.data

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import app.linkpoint.core.inventory.NotecardParser
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.security.KeyStore
import java.util.Locale
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

enum class OfflineOutboxItemStatus {
    PENDING,
    SYNCING,
    FAILED,
}

sealed interface OfflineOutboxPayload {
    data class QueuedImReply(
        val peerId: String,
        val peerDisplayName: String,
        val messageBody: String,
    ) : OfflineOutboxPayload {
        fun peerUuidOrNull(): UUID? = runCatching { UUID.fromString(peerId.trim()) }.getOrNull()
    }

    data class OfflineNotecardDraft(
        val title: String,
        val description: String = "",
        val bodyText: String,
    ) : OfflineOutboxPayload

    data class DeferredOutfitEquip(
        val folderId: String,
        val outfitTitle: String,
        val replace: Boolean = true,
    ) : OfflineOutboxPayload {
        fun folderUuidOrNull(): UUID? = runCatching { UUID.fromString(folderId.trim()) }.getOrNull()
    }
}

data class OfflineOutboxItem(
    val id: String,
    val accountScope: String,
    val createdAtMs: Long,
    val updatedAtMs: Long,
    val status: OfflineOutboxItemStatus = OfflineOutboxItemStatus.PENDING,
    val lastError: String? = null,
    val lastErrorCode: OfflineOutboxSyncFailureCode? = null,
    val payload: OfflineOutboxPayload,
) {
    fun isStale(nowMs: Long = System.currentTimeMillis()): Boolean = nowMs - createdAtMs >= OfflineOutboxStore.STALE_ITEM_AGE_MS
}

data class CachedImPeer(
    val channelKey: String,
    val peerId: String,
    val displayName: String,
    val updatedAtMs: Long,
) {
    fun peerUuidOrNull(): UUID? = runCatching { UUID.fromString(peerId.trim()) }.getOrNull()
}

enum class OfflineOutboxError {
    ENCRYPTION_UNAVAILABLE,
    QUEUE_FULL,
    EMPTY_CONTENT,
    NOTECARD_TOO_LARGE,
    INVALID_TARGET,
    ITEM_NOT_FOUND,
}

sealed interface OfflineOutboxResult<out T> {
    data class Ok<T>(val value: T) : OfflineOutboxResult<T>
    data class Error(val code: OfflineOutboxError, val detail: String? = null) : OfflineOutboxResult<Nothing>
}

sealed interface OfflineOutboxLoadResult {
    data class Ok(val items: List<OfflineOutboxItem>) : OfflineOutboxLoadResult
    data object EncryptionUnavailable : OfflineOutboxLoadResult
}

/**
 * Encrypted per-account offline outbox under app-private storage (`filesDir/offline_outbox/`),
 * strictly isolated by [Prefs.canonicalAccountScope].
 *
 * All payloads (IM replies, notecard drafts, deferred outfit equips, and cached IM peer metadata)
 * are encrypted at rest with an Android Keystore AES-256-GCM key following [SecretStore].
 * There is no plaintext fallback: if Keystore encryption fails, operations fail closed and write
 * nothing to disk.
 */
class OfflineOutboxStore internal constructor(
    private val rootDir: File,
    private val alias: String = DEFAULT_KEY_ALIAS,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val keyProvider: (String) -> SecretKey = ::loadOrCreateAndroidKeyStoreKey,
) {
    constructor(
        rootDir: File,
        alias: String = DEFAULT_KEY_ALIAS,
    ) : this(
        rootDir = rootDir,
        alias = alias,
        clockMs = { System.currentTimeMillis() },
        keyProvider = ::loadOrCreateAndroidKeyStoreKey,
    )

    private val lock = Any()
    private val keyLock = Any()

    @Volatile
    private var cachedKey: SecretKey? = null

    private val _revision = MutableStateFlow(0L)
    val revision: StateFlow<Long> = _revision.asStateFlow()

    fun loadItemsResult(accountScope: String): OfflineOutboxLoadResult {
        val scope = sanitizeScope(accountScope)
        if (scope.isEmpty()) return OfflineOutboxLoadResult.Ok(emptyList())
        return synchronized(lock) {
            readOutboxEnvelopeLocked(scope)
        }
    }

    fun loadItems(accountScope: String): List<OfflineOutboxItem> = when (val result = loadItemsResult(accountScope)) {
        is OfflineOutboxLoadResult.Ok -> result.items
        OfflineOutboxLoadResult.EncryptionUnavailable -> emptyList()
    }

    fun pendingCount(accountScope: String): Int = loadItems(accountScope).size

    fun hasPendingItems(accountScope: String): Boolean {
        val scope = sanitizeScope(accountScope)
        if (scope.isEmpty()) return false
        return synchronized(lock) {
            val file = outboxFileLocked(scope)
            if (!file.isFile || file.length() <= IV_LENGTH_BYTES) {
                false
            } else {
                when (val loaded = readOutboxEnvelopeLocked(scope)) {
                    is OfflineOutboxLoadResult.Ok -> loaded.items.isNotEmpty()
                    OfflineOutboxLoadResult.EncryptionUnavailable -> false
                }
            }
        }
    }

    fun enqueueImReply(
        accountScope: String,
        peerId: UUID,
        peerDisplayName: String,
        messageBody: String,
    ): OfflineOutboxResult<OfflineOutboxItem> {
        val scope = sanitizeScope(accountScope)
        val cleanBody = messageBody.trim()
        if (scope.isEmpty()) return OfflineOutboxResult.Error(OfflineOutboxError.INVALID_TARGET)
        if (cleanBody.isEmpty()) return OfflineOutboxResult.Error(OfflineOutboxError.EMPTY_CONTENT)
        val cleanPeerName = peerDisplayName.trim().ifBlank { peerId.toString() }
        val payload = OfflineOutboxPayload.QueuedImReply(
            peerId = peerId.toString(),
            peerDisplayName = cleanPeerName,
            messageBody = cleanBody,
        )
        return enqueueItem(scope, payload, replaceExistingReplaceOutfit = false)
    }

    fun enqueueNotecardDraft(
        accountScope: String,
        title: String,
        description: String = "",
        bodyText: String,
    ): OfflineOutboxResult<OfflineOutboxItem> {
        val scope = sanitizeScope(accountScope)
        if (scope.isEmpty()) return OfflineOutboxResult.Error(OfflineOutboxError.INVALID_TARGET)
        val cleanTitle = title.trim().take(MAX_NOTECARD_TITLE_CHARS)
        val cleanDesc = description.trim().take(MAX_NOTECARD_DESC_CHARS)
        if (cleanTitle.isEmpty()) return OfflineOutboxResult.Error(OfflineOutboxError.EMPTY_CONTENT)
        val bodyBytes = NotecardParser.utf8ByteCount(bodyText)
        if (bodyBytes > NotecardParser.MAX_NOTECARD_BODY_BYTES) {
            return OfflineOutboxResult.Error(
                OfflineOutboxError.NOTECARD_TOO_LARGE,
                "Notecard body is $bodyBytes bytes (limit ${NotecardParser.MAX_NOTECARD_BODY_BYTES} UTF-8 bytes).",
            )
        }
        val payload = OfflineOutboxPayload.OfflineNotecardDraft(
            title = cleanTitle,
            description = cleanDesc,
            bodyText = bodyText,
        )
        return enqueueItem(scope, payload, replaceExistingReplaceOutfit = false)
    }

    /**
     * Queues a deferred outfit equip. When [replace] is true, any prior queued replace-outfit
     * item for [accountScope] is replaced so only the latest selection remains queued.
     */
    fun enqueueOutfitEquip(
        accountScope: String,
        folderId: UUID,
        outfitTitle: String,
        replace: Boolean = true,
    ): OfflineOutboxResult<OfflineOutboxItem> {
        val scope = sanitizeScope(accountScope)
        if (scope.isEmpty()) return OfflineOutboxResult.Error(OfflineOutboxError.INVALID_TARGET)
        val cleanTitle = outfitTitle.trim().ifBlank { "Saved Outfit" }
        val payload = OfflineOutboxPayload.DeferredOutfitEquip(
            folderId = folderId.toString(),
            outfitTitle = cleanTitle,
            replace = replace,
        )
        return enqueueItem(scope, payload, replaceExistingReplaceOutfit = replace)
    }

    fun updateImReply(
        accountScope: String,
        itemId: String,
        newBody: String,
    ): OfflineOutboxResult<OfflineOutboxItem> {
        val cleanBody = newBody.trim()
        if (cleanBody.isEmpty()) return OfflineOutboxResult.Error(OfflineOutboxError.EMPTY_CONTENT)
        return updateItemPayload(accountScope, itemId) { existing ->
            val current = existing.payload as? OfflineOutboxPayload.QueuedImReply
                ?: return@updateItemPayload OfflineOutboxResult.Error(OfflineOutboxError.INVALID_TARGET)
            OfflineOutboxResult.Ok(current.copy(messageBody = cleanBody))
        }
    }

    fun updateNotecardDraft(
        accountScope: String,
        itemId: String,
        title: String,
        description: String,
        bodyText: String,
    ): OfflineOutboxResult<OfflineOutboxItem> {
        val cleanTitle = title.trim().take(MAX_NOTECARD_TITLE_CHARS)
        val cleanDesc = description.trim().take(MAX_NOTECARD_DESC_CHARS)
        if (cleanTitle.isEmpty()) return OfflineOutboxResult.Error(OfflineOutboxError.EMPTY_CONTENT)
        val bodyBytes = NotecardParser.utf8ByteCount(bodyText)
        if (bodyBytes > NotecardParser.MAX_NOTECARD_BODY_BYTES) {
            return OfflineOutboxResult.Error(
                OfflineOutboxError.NOTECARD_TOO_LARGE,
                "Notecard body is $bodyBytes bytes (limit ${NotecardParser.MAX_NOTECARD_BODY_BYTES} UTF-8 bytes).",
            )
        }
        return updateItemPayload(accountScope, itemId) { existing ->
            val current = existing.payload as? OfflineOutboxPayload.OfflineNotecardDraft
                ?: return@updateItemPayload OfflineOutboxResult.Error(OfflineOutboxError.INVALID_TARGET)
            OfflineOutboxResult.Ok(
                current.copy(
                    title = cleanTitle,
                    description = cleanDesc,
                    bodyText = bodyText,
                ),
            )
        }
    }

    fun updateOutfitEquipMode(
        accountScope: String,
        itemId: String,
        replace: Boolean,
    ): OfflineOutboxResult<OfflineOutboxItem> {
        val scope = sanitizeScope(accountScope)
        if (scope.isEmpty()) return OfflineOutboxResult.Error(OfflineOutboxError.INVALID_TARGET)
        return synchronized(lock) {
            val loaded = when (val res = readOutboxEnvelopeLocked(scope)) {
                is OfflineOutboxLoadResult.Ok -> res.items

                OfflineOutboxLoadResult.EncryptionUnavailable ->
                    return@synchronized OfflineOutboxResult.Error(OfflineOutboxError.ENCRYPTION_UNAVAILABLE)
            }
            val target = loaded.firstOrNull { it.id == itemId }
                ?: return@synchronized OfflineOutboxResult.Error(OfflineOutboxError.ITEM_NOT_FOUND)
            val currentPayload = target.payload as? OfflineOutboxPayload.DeferredOutfitEquip
                ?: return@synchronized OfflineOutboxResult.Error(OfflineOutboxError.INVALID_TARGET)
            val now = clockMs()
            val updatedItem = target.copy(
                updatedAtMs = now,
                status = OfflineOutboxItemStatus.PENDING,
                lastError = null,
                lastErrorCode = null,
                payload = currentPayload.copy(replace = replace),
            )
            val updatedList = loaded.mapNotNull { item ->
                when {
                    item.id == itemId -> updatedItem

                    replace &&
                        item.payload is OfflineOutboxPayload.DeferredOutfitEquip &&
                        item.payload.replace -> null

                    else -> item
                }
            }
            if (!writeOutboxEnvelopeLocked(scope, updatedList)) {
                return@synchronized OfflineOutboxResult.Error(OfflineOutboxError.ENCRYPTION_UNAVAILABLE)
            }
            bumpRevision()
            OfflineOutboxResult.Ok(updatedItem)
        }
    }

    fun markStatus(
        accountScope: String,
        itemId: String,
        status: OfflineOutboxItemStatus,
        lastError: String? = null,
        lastErrorCode: OfflineOutboxSyncFailureCode? = null,
    ): OfflineOutboxResult<OfflineOutboxItem> {
        val scope = sanitizeScope(accountScope)
        if (scope.isEmpty()) return OfflineOutboxResult.Error(OfflineOutboxError.INVALID_TARGET)
        return synchronized(lock) {
            val loaded = when (val res = readOutboxEnvelopeLocked(scope)) {
                is OfflineOutboxLoadResult.Ok -> res.items

                OfflineOutboxLoadResult.EncryptionUnavailable ->
                    return@synchronized OfflineOutboxResult.Error(OfflineOutboxError.ENCRYPTION_UNAVAILABLE)
            }
            val idx = loaded.indexOfFirst { it.id == itemId }
            if (idx < 0) return@synchronized OfflineOutboxResult.Error(OfflineOutboxError.ITEM_NOT_FOUND)
            val now = clockMs()
            val updatedItem = loaded[idx].copy(
                updatedAtMs = now,
                status = status,
                lastError = lastError?.trim()?.takeIf { it.isNotEmpty() },
                lastErrorCode = lastErrorCode,
            )
            val updatedList = loaded.toMutableList().apply { this[idx] = updatedItem }
            if (!writeOutboxEnvelopeLocked(scope, updatedList)) {
                return@synchronized OfflineOutboxResult.Error(OfflineOutboxError.ENCRYPTION_UNAVAILABLE)
            }
            bumpRevision()
            OfflineOutboxResult.Ok(updatedItem)
        }
    }

    /**
     * Resets any items left in [OfflineOutboxItemStatus.SYNCING] after an unexpected app exit
     * back to [OfflineOutboxItemStatus.PENDING] so they can be reviewed explicitly on next login.
     */
    fun recoverInterruptedSyncingItems(accountScope: String): OfflineOutboxLoadResult {
        val scope = sanitizeScope(accountScope)
        if (scope.isEmpty()) return OfflineOutboxLoadResult.Ok(emptyList())
        return synchronized(lock) {
            val loaded = when (val res = readOutboxEnvelopeLocked(scope)) {
                is OfflineOutboxLoadResult.Ok -> res.items
                OfflineOutboxLoadResult.EncryptionUnavailable -> return@synchronized res
            }
            if (loaded.none { it.status == OfflineOutboxItemStatus.SYNCING }) {
                return@synchronized OfflineOutboxLoadResult.Ok(loaded)
            }
            val now = clockMs()
            val recovered = loaded.map { item ->
                if (item.status == OfflineOutboxItemStatus.SYNCING) {
                    item.copy(status = OfflineOutboxItemStatus.PENDING, updatedAtMs = now)
                } else {
                    item
                }
            }
            if (!writeOutboxEnvelopeLocked(scope, recovered)) {
                return@synchronized OfflineOutboxLoadResult.EncryptionUnavailable
            }
            bumpRevision()
            OfflineOutboxLoadResult.Ok(recovered)
        }
    }

    fun removeItem(accountScope: String, itemId: String): Boolean {
        val scope = sanitizeScope(accountScope)
        if (scope.isEmpty()) return false
        return synchronized(lock) {
            val loaded = when (val res = readOutboxEnvelopeLocked(scope)) {
                is OfflineOutboxLoadResult.Ok -> res.items
                OfflineOutboxLoadResult.EncryptionUnavailable -> return@synchronized false
            }
            val remaining = loaded.filterNot { it.id == itemId }
            if (remaining.size == loaded.size) return@synchronized false
            if (remaining.isEmpty()) {
                val _ = outboxFileLocked(scope).delete()
                pruneEmptyAccountDirLocked(accountDirLocked(scope))
            } else {
                if (!writeOutboxEnvelopeLocked(scope, remaining)) {
                    return@synchronized false
                }
            }
            bumpRevision()
            true
        }
    }

    /**
     * Restores a previously discarded [OfflineOutboxItem] with its original ID, timestamps,
     * status, error metadata, and payload. Preserves fail-closed AES-256-GCM encryption and
     * enforces [MAX_ITEMS_PER_ACCOUNT].
     */
    fun restoreItem(
        accountScope: String,
        item: OfflineOutboxItem,
    ): OfflineOutboxResult<OfflineOutboxItem> {
        val scope = sanitizeScope(accountScope)
        val itemId = item.id.trim()
        if (scope.isEmpty() || itemId.isEmpty() || sanitizeScope(item.accountScope) != scope) {
            return OfflineOutboxResult.Error(OfflineOutboxError.INVALID_TARGET)
        }
        return synchronized(lock) {
            val loaded = when (val res = readOutboxEnvelopeLocked(scope)) {
                is OfflineOutboxLoadResult.Ok -> res.items

                OfflineOutboxLoadResult.EncryptionUnavailable ->
                    return@synchronized OfflineOutboxResult.Error(OfflineOutboxError.ENCRYPTION_UNAVAILABLE)
            }
            loaded.firstOrNull { it.id == itemId }?.let { existing ->
                return@synchronized OfflineOutboxResult.Ok(existing)
            }
            if (loaded.size >= MAX_ITEMS_PER_ACCOUNT) {
                return@synchronized OfflineOutboxResult.Error(
                    OfflineOutboxError.QUEUE_FULL,
                    "Outbox limit of $MAX_ITEMS_PER_ACCOUNT items reached for this account.",
                )
            }
            val restored = item.copy(id = itemId, accountScope = scope)
            val insertIdx = loaded.indexOfFirst { it.createdAtMs > restored.createdAtMs }
            val updated = ArrayList<OfflineOutboxItem>(loaded.size + 1).apply {
                addAll(loaded)
                if (insertIdx >= 0) {
                    add(insertIdx, restored)
                } else {
                    add(restored)
                }
            }
            if (!writeOutboxEnvelopeLocked(scope, updated)) {
                return@synchronized OfflineOutboxResult.Error(OfflineOutboxError.ENCRYPTION_UNAVAILABLE)
            }
            bumpRevision()
            OfflineOutboxResult.Ok(restored)
        }
    }

    /**
     * Records a 1:1 IM peer UUID observed during a live session into the account's encrypted
     * peer directory so offline chat logs can resolve the target UUID for queued replies.
     */
    fun recordImPeer(
        accountScope: String,
        channelKey: String,
        peerId: UUID,
        displayName: String,
    ): Boolean {
        val scope = sanitizeScope(accountScope)
        val cleanChannel = channelKey.trim()
        val cleanName = displayName.trim().ifBlank { peerId.toString() }
        if (scope.isEmpty() || cleanChannel.isEmpty()) return false
        return synchronized(lock) {
            val existing = readPeerEnvelopeLocked(scope) ?: return@synchronized false
            val now = clockMs()
            val entry = CachedImPeer(
                channelKey = cleanChannel,
                peerId = peerId.toString(),
                displayName = cleanName,
                updatedAtMs = now,
            )
            val updated = ArrayList<CachedImPeer>(existing.size + 1)
            updated.add(entry)
            for (peer in existing) {
                if (peer.channelKey != cleanChannel) {
                    updated.add(peer)
                }
                if (updated.size >= MAX_CACHED_PEERS_PER_ACCOUNT) break
            }
            writePeerEnvelopeLocked(scope, updated)
        }
    }

    fun loadImPeers(accountScope: String): List<CachedImPeer> {
        val scope = sanitizeScope(accountScope)
        if (scope.isEmpty()) return emptyList()
        return synchronized(lock) {
            readPeerEnvelopeLocked(scope).orEmpty()
        }
    }

    /** Deletes all encrypted outbox files and cached IM peers for [accountScope]. */
    fun clearAccount(accountScope: String): Boolean {
        val scope = sanitizeScope(accountScope)
        if (scope.isEmpty()) return false
        return synchronized(lock) {
            val dir = accountDirLocked(scope)
            val deleted = if (dir.exists()) dir.deleteRecursively() else false
            if (deleted) {
                bumpRevision()
            }
            deleted
        }
    }

    /**
     * Deletes all encrypted outbox directories belonging to accounts on [gridScope]
     * (matching either `<safeGridScope>` or `<safeGridScope>_<accountHash>`).
     */
    fun clearGrid(gridScope: String): Int {
        val safeGrid = sanitizeScope(gridScope)
        if (safeGrid.isEmpty() || !rootDir.isDirectory) return 0
        val prefix = "${safeGrid}_"
        return synchronized(lock) {
            var deleted = 0
            rootDir.listFiles()?.forEach { child ->
                if (child.isDirectory && (child.name == safeGrid || child.name.startsWith(prefix))) {
                    if (child.deleteRecursively()) {
                        deleted++
                    }
                }
            }
            if (deleted > 0) {
                bumpRevision()
            }
            deleted
        }
    }

    private fun enqueueItem(
        scope: String,
        payload: OfflineOutboxPayload,
        replaceExistingReplaceOutfit: Boolean,
    ): OfflineOutboxResult<OfflineOutboxItem> = synchronized(lock) {
        val loaded = when (val res = readOutboxEnvelopeLocked(scope)) {
            is OfflineOutboxLoadResult.Ok -> res.items

            OfflineOutboxLoadResult.EncryptionUnavailable ->
                return@synchronized OfflineOutboxResult.Error(OfflineOutboxError.ENCRYPTION_UNAVAILABLE)
        }
        val baseList = if (replaceExistingReplaceOutfit) {
            loaded.filterNot { item ->
                item.payload is OfflineOutboxPayload.DeferredOutfitEquip && item.payload.replace
            }
        } else {
            loaded
        }
        if (baseList.size >= MAX_ITEMS_PER_ACCOUNT) {
            return@synchronized OfflineOutboxResult.Error(
                OfflineOutboxError.QUEUE_FULL,
                "Outbox limit of $MAX_ITEMS_PER_ACCOUNT items reached for this account.",
            )
        }
        val now = clockMs()
        val newItem = OfflineOutboxItem(
            id = UUID.randomUUID().toString(),
            accountScope = scope,
            createdAtMs = now,
            updatedAtMs = now,
            status = OfflineOutboxItemStatus.PENDING,
            lastError = null,
            payload = payload,
        )
        val updated = baseList + newItem
        if (!writeOutboxEnvelopeLocked(scope, updated)) {
            return@synchronized OfflineOutboxResult.Error(OfflineOutboxError.ENCRYPTION_UNAVAILABLE)
        }
        bumpRevision()
        OfflineOutboxResult.Ok(newItem)
    }

    private fun updateItemPayload(
        accountScope: String,
        itemId: String,
        transform: (OfflineOutboxItem) -> OfflineOutboxResult<OfflineOutboxPayload>,
    ): OfflineOutboxResult<OfflineOutboxItem> {
        val scope = sanitizeScope(accountScope)
        if (scope.isEmpty()) return OfflineOutboxResult.Error(OfflineOutboxError.INVALID_TARGET)
        return synchronized(lock) {
            val loaded = when (val res = readOutboxEnvelopeLocked(scope)) {
                is OfflineOutboxLoadResult.Ok -> res.items

                OfflineOutboxLoadResult.EncryptionUnavailable ->
                    return@synchronized OfflineOutboxResult.Error(OfflineOutboxError.ENCRYPTION_UNAVAILABLE)
            }
            val idx = loaded.indexOfFirst { it.id == itemId }
            if (idx < 0) return@synchronized OfflineOutboxResult.Error(OfflineOutboxError.ITEM_NOT_FOUND)
            val existing = loaded[idx]
            val nextPayload = when (val res = transform(existing)) {
                is OfflineOutboxResult.Ok -> res.value
                is OfflineOutboxResult.Error -> return@synchronized res
            }
            val updatedItem = existing.copy(
                updatedAtMs = clockMs(),
                status = OfflineOutboxItemStatus.PENDING,
                lastError = null,
                lastErrorCode = null,
                payload = nextPayload,
            )
            val updatedList = loaded.toMutableList().apply { this[idx] = updatedItem }
            if (!writeOutboxEnvelopeLocked(scope, updatedList)) {
                return@synchronized OfflineOutboxResult.Error(OfflineOutboxError.ENCRYPTION_UNAVAILABLE)
            }
            bumpRevision()
            OfflineOutboxResult.Ok(updatedItem)
        }
    }

    private fun readOutboxEnvelopeLocked(scope: String): OfflineOutboxLoadResult {
        val file = outboxFileLocked(scope)
        if (!file.isFile) return OfflineOutboxLoadResult.Ok(emptyList())
        val ciphertext = runCatching { file.readBytes() }.getOrNull() ?: return OfflineOutboxLoadResult.EncryptionUnavailable
        if (ciphertext.isEmpty()) return OfflineOutboxLoadResult.Ok(emptyList())
        val plaintext = decryptBytes(ciphertext) ?: return OfflineOutboxLoadResult.EncryptionUnavailable
        val decoded = runCatching {
            decodeOutboxItems(String(plaintext, Charsets.UTF_8))
        }.getOrNull() ?: return OfflineOutboxLoadResult.EncryptionUnavailable
        return OfflineOutboxLoadResult.Ok(decoded)
    }

    private fun writeOutboxEnvelopeLocked(scope: String, items: List<OfflineOutboxItem>): Boolean {
        val serialized = encodeOutboxItems(items).toByteArray(Charsets.UTF_8)
        val encrypted = encryptBytes(serialized) ?: return false
        return writeEncryptedAtomicallyLocked(outboxFileLocked(scope), encrypted)
    }

    private fun readPeerEnvelopeLocked(scope: String): List<CachedImPeer>? {
        val file = peerFileLocked(scope)
        if (!file.isFile) return emptyList()
        val ciphertext = runCatching { file.readBytes() }.getOrNull() ?: return null
        if (ciphertext.isEmpty()) return emptyList()
        val plaintext = decryptBytes(ciphertext) ?: return null
        return runCatching {
            decodePeers(String(plaintext, Charsets.UTF_8))
        }.getOrNull()
    }

    private fun writePeerEnvelopeLocked(scope: String, peers: List<CachedImPeer>): Boolean {
        val serialized = encodePeers(peers).toByteArray(Charsets.UTF_8)
        val encrypted = encryptBytes(serialized) ?: return false
        return writeEncryptedAtomicallyLocked(peerFileLocked(scope), encrypted)
    }

    private fun writeEncryptedAtomicallyLocked(target: File, encryptedBytes: ByteArray): Boolean {
        val parent = target.parentFile ?: return false
        if (!parent.exists() && !parent.mkdirs()) return false
        val temp = File(parent, "${target.name}.tmp")
        return try {
            FileOutputStream(temp).use { out ->
                out.write(encryptedBytes)
                out.fd.sync()
            }
            if (target.exists() && !temp.renameTo(target)) {
                val _ = target.delete()
                if (!temp.renameTo(target)) {
                    val _ = temp.delete()
                    return false
                }
            } else if (!target.exists() && !temp.renameTo(target)) {
                val _ = temp.delete()
                return false
            }
            true
        } catch (_: Exception) {
            val _ = temp.delete()
            false
        }
    }

    private fun encryptBytes(plaintext: ByteArray): ByteArray? = try {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val iv = cipher.iv
        if (iv == null || iv.size != IV_LENGTH_BYTES) {
            invalidateCachedKey()
            null
        } else {
            val encrypted = cipher.doFinal(plaintext)
            ByteArray(IV_LENGTH_BYTES + encrypted.size).apply {
                System.arraycopy(iv, 0, this, 0, IV_LENGTH_BYTES)
                System.arraycopy(encrypted, 0, this, IV_LENGTH_BYTES, encrypted.size)
            }
        }
    } catch (_: Exception) {
        invalidateCachedKey()
        null
    }

    private fun decryptBytes(blob: ByteArray): ByteArray? {
        if (blob.size <= IV_LENGTH_BYTES) return null
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(
                Cipher.DECRYPT_MODE,
                secretKey(),
                GCMParameterSpec(GCM_TAG_BITS, blob, 0, IV_LENGTH_BYTES),
            )
            cipher.doFinal(blob, IV_LENGTH_BYTES, blob.size - IV_LENGTH_BYTES)
        } catch (_: Exception) {
            invalidateCachedKey()
            null
        }
    }

    private fun secretKey(): SecretKey {
        cachedKey?.let { return it }
        return synchronized(keyLock) {
            cachedKey?.let { return@synchronized it }
            keyProvider(alias).also { cachedKey = it }
        }
    }

    private fun invalidateCachedKey() {
        synchronized(keyLock) {
            cachedKey = null
        }
    }

    private fun accountDirLocked(scope: String): File = File(rootDir, scope)

    private fun outboxFileLocked(scope: String): File = File(accountDirLocked(scope), OUTBOX_FILE_NAME)

    private fun peerFileLocked(scope: String): File = File(accountDirLocked(scope), PEERS_FILE_NAME)

    private fun pruneEmptyAccountDirLocked(dir: File?) {
        if (dir == null || dir == rootDir || !dir.isDirectory) return
        val children = dir.listFiles()
        if (children != null && children.isEmpty()) {
            val _ = dir.delete()
        }
    }

    private fun bumpRevision() {
        _revision.update { it + 1L }
    }

    companion object {
        const val DEFAULT_KEY_ALIAS = "linkpoint_offline_outbox"
        const val MAX_ITEMS_PER_ACCOUNT = 50
        const val MAX_CACHED_PEERS_PER_ACCOUNT = 200
        const val STALE_ITEM_AGE_MS = 24L * 60L * 60L * 1000L
        const val MAX_NOTECARD_TITLE_CHARS = 63
        const val MAX_NOTECARD_DESC_CHARS = 127

        private const val OUTBOX_FILE_NAME = "outbox.enc"
        private const val PEERS_FILE_NAME = "peers.enc"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val IV_LENGTH_BYTES = 12
        private const val GCM_TAG_BITS = 128

        private fun encodeOutboxItems(items: List<OfflineOutboxItem>): String {
            val array = JSONArray()
            for (item in items) {
                val obj = JSONObject()
                val _ = obj.put("id", item.id)
                val _ = obj.put("accountScope", item.accountScope)
                val _ = obj.put("createdAtMs", item.createdAtMs)
                val _ = obj.put("updatedAtMs", item.updatedAtMs)
                val _ = obj.put("status", item.status.name)
                if (item.lastError != null) {
                    val _ = obj.put("lastError", item.lastError)
                }
                if (item.lastErrorCode != null) {
                    val _ = obj.put("lastErrorCode", item.lastErrorCode.name)
                }
                when (val payload = item.payload) {
                    is OfflineOutboxPayload.QueuedImReply -> {
                        val _ = obj.put("kind", "im_reply")
                        val _ = obj.put("peerId", payload.peerId)
                        val _ = obj.put("peerDisplayName", payload.peerDisplayName)
                        val _ = obj.put("messageBody", payload.messageBody)
                    }

                    is OfflineOutboxPayload.OfflineNotecardDraft -> {
                        val _ = obj.put("kind", "notecard_draft")
                        val _ = obj.put("title", payload.title)
                        val _ = obj.put("description", payload.description)
                        val _ = obj.put("bodyText", payload.bodyText)
                    }

                    is OfflineOutboxPayload.DeferredOutfitEquip -> {
                        val _ = obj.put("kind", "outfit_equip")
                        val _ = obj.put("folderId", payload.folderId)
                        val _ = obj.put("outfitTitle", payload.outfitTitle)
                        val _ = obj.put("replace", payload.replace)
                    }
                }
                val _ = array.put(obj)
            }
            return JSONObject().put("version", 1).put("items", array).toString()
        }

        private fun decodeOutboxItems(raw: String): List<OfflineOutboxItem> {
            val root = JSONObject(raw)
            val array = root.optJSONArray("items") ?: return emptyList()
            val out = ArrayList<OfflineOutboxItem>(array.length())
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val id = obj.optString("id", "").trim()
                val scope = obj.optString("accountScope", "").trim()
                if (id.isEmpty() || scope.isEmpty()) continue
                val createdAtMs = obj.optLong("createdAtMs", 0L)
                val updatedAtMs = obj.optLong("updatedAtMs", createdAtMs)
                val status = runCatching {
                    OfflineOutboxItemStatus.valueOf(obj.optString("status", OfflineOutboxItemStatus.PENDING.name))
                }.getOrDefault(OfflineOutboxItemStatus.PENDING)
                val lastError = if (obj.has("lastError") && !obj.isNull("lastError")) {
                    obj.optString("lastError", "").takeIf { it.isNotBlank() }
                } else {
                    null
                }
                val lastErrorCode = if (obj.has("lastErrorCode") && !obj.isNull("lastErrorCode")) {
                    runCatching {
                        OfflineOutboxSyncFailureCode.valueOf(obj.optString("lastErrorCode", ""))
                    }.getOrNull()
                } else {
                    null
                }
                val payload: OfflineOutboxPayload = when (obj.optString("kind", "")) {
                    "im_reply" -> OfflineOutboxPayload.QueuedImReply(
                        peerId = obj.optString("peerId", ""),
                        peerDisplayName = obj.optString("peerDisplayName", ""),
                        messageBody = obj.optString("messageBody", ""),
                    )

                    "notecard_draft" -> OfflineOutboxPayload.OfflineNotecardDraft(
                        title = obj.optString("title", ""),
                        description = obj.optString("description", ""),
                        bodyText = obj.optString("bodyText", ""),
                    )

                    "outfit_equip" -> OfflineOutboxPayload.DeferredOutfitEquip(
                        folderId = obj.optString("folderId", ""),
                        outfitTitle = obj.optString("outfitTitle", ""),
                        replace = obj.optBoolean("replace", true),
                    )

                    else -> continue
                }
                out += OfflineOutboxItem(
                    id = id,
                    accountScope = scope,
                    createdAtMs = createdAtMs,
                    updatedAtMs = updatedAtMs,
                    status = status,
                    lastError = lastError,
                    lastErrorCode = lastErrorCode,
                    payload = payload,
                )
            }
            return out
        }

        private fun encodePeers(peers: List<CachedImPeer>): String {
            val array = JSONArray()
            for (peer in peers) {
                val obj = JSONObject()
                val _ = obj.put("channelKey", peer.channelKey)
                val _ = obj.put("peerId", peer.peerId)
                val _ = obj.put("displayName", peer.displayName)
                val _ = obj.put("updatedAtMs", peer.updatedAtMs)
                val _ = array.put(obj)
            }
            return JSONObject().put("version", 1).put("peers", array).toString()
        }

        private fun decodePeers(raw: String): List<CachedImPeer> {
            val root = JSONObject(raw)
            val array = root.optJSONArray("peers") ?: return emptyList()
            val out = ArrayList<CachedImPeer>(array.length())
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val channelKey = obj.optString("channelKey", "").trim()
                val peerId = obj.optString("peerId", "").trim()
                val displayName = obj.optString("displayName", "").trim()
                val updatedAtMs = obj.optLong("updatedAtMs", 0L)
                if (channelKey.isEmpty() || peerId.isEmpty()) continue
                out += CachedImPeer(
                    channelKey = channelKey,
                    peerId = peerId,
                    displayName = displayName,
                    updatedAtMs = updatedAtMs,
                )
            }
            return out
        }

        fun sanitizeScope(accountScope: String): String = ChatLogStore.sanitizeKey(accountScope.trim())

        fun normalizePeerName(name: String): String = name.trim().lowercase(Locale.ROOT)

        fun loadOrCreateAndroidKeyStoreKey(alias: String): SecretKey {
            val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            (ks.getKey(alias, null) as? SecretKey)?.let { return it }
            val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            gen.init(
                KeyGenParameterSpec.Builder(
                    alias,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build(),
            )
            return gen.generateKey()
        }
    }
}
