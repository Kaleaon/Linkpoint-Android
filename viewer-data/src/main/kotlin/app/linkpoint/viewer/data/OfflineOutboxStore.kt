package app.linkpoint.viewer.data

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import app.linkpoint.core.cache.ExternalStorageSnapshot
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.cache.PurgeResult
import app.linkpoint.core.inventory.NotecardParser
import app.linkpoint.core.scene.StudioBuildConflictResolution
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import java.io.File
import java.io.FileOutputStream
import java.security.KeyStore
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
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

    /**
     * Lightweight deferred studio build sync reference encrypted inside `outbox.enc`.
     * Stores only the `.pfs` file reference, target region metadata, and explicit user
     * approval state — never duplicating `.pfs` binary blobs inside the outbox store.
     */
    data class DeferredStudioBuildSync(
        val projectId: String,
        val projectName: String,
        val pfsFilePath: String,
        val targetRegionName: String? = null,
        val targetRegionHandle: Long? = null,
        val targetParcelName: String? = null,
        val uploadBundledAssets: Boolean = true,
        val approvedUploadFeeLinden: Int? = null,
        val conflictResolution: StudioBuildConflictResolution = StudioBuildConflictResolution.PAUSE_ON_CONFLICT,
    ) : OfflineOutboxPayload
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
class OfflineOutboxStore constructor(
    private val rootDir: File,
    private val alias: String = DEFAULT_KEY_ALIAS,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val keyProvider: (String) -> SecretKey = ::loadOrCreateAndroidKeyStoreKey,
    private val peerFlushDelayMs: Long = DEFAULT_PEER_FLUSH_DELAY_MS,
    private val peerFlushScheduler: (delayMs: Long, task: () -> Unit) -> Unit = ::scheduleDefaultPeerFlush,
    private val peerFileWriter: (File, ByteArray) -> Boolean = ::writeEncryptedAtomically,
    maxCachedPeersPerAccount: Int = MAX_CACHED_PEERS_PER_ACCOUNT,
    maxTotalBytes: Long = DEFAULT_MAX_TOTAL_BYTES,
    private val stagedBuildsDir: File = File(rootDir.parentFile ?: rootDir, STAGED_BUILDS_DIR_NAME),
) {
    constructor(
        rootDir: File,
        alias: String = DEFAULT_KEY_ALIAS,
        maxCachedPeersPerAccount: Int = MAX_CACHED_PEERS_PER_ACCOUNT,
        maxTotalBytes: Long = DEFAULT_MAX_TOTAL_BYTES,
        stagedBuildsDir: File = File(rootDir.parentFile ?: rootDir, STAGED_BUILDS_DIR_NAME),
    ) : this(
        rootDir = rootDir,
        alias = alias,
        clockMs = { System.currentTimeMillis() },
        keyProvider = ::loadOrCreateAndroidKeyStoreKey,
        peerFlushDelayMs = DEFAULT_PEER_FLUSH_DELAY_MS,
        peerFlushScheduler = ::scheduleDefaultPeerFlush,
        peerFileWriter = ::writeEncryptedAtomically,
        maxCachedPeersPerAccount = maxCachedPeersPerAccount,
        maxTotalBytes = maxTotalBytes,
        stagedBuildsDir = stagedBuildsDir,
    )

    // Strict lock ordering: peerIoLock -> lock -> peerLock.
    // Outbox item operations acquire `lock` only; peer hot paths acquire `peerLock` only;
    // peer cold loads and coalesced flushes acquire `peerIoLock` -> `peerLock` (never `lock`,
    // and never holding `peerLock` across encryption or disk I/O); clearAccount/clearGrid
    // acquire `peerIoLock` -> `lock` -> `peerLock`.
    private val lock = Any()
    private val peerLock = Any()
    private val peerIoLock = Any()
    private val keyLock = Any()

    private val peerCache = HashMap<String, List<CachedImPeer>>()
    private val dirtyPeerScopes = LinkedHashSet<String>()
    private val peerScopeGenerations = HashMap<String, Long>()
    private var peerFlushScheduled = false

    @Volatile
    private var cachedKey: SecretKey? = null

    @Volatile
    private var effectiveMaxCachedPeersPerAccount: Int = maxCachedPeersPerAccount.coerceAtLeast(1)

    @Volatile
    private var effectiveMaxTotalBytes: Long = maxTotalBytes.coerceAtLeast(0L)

    val maxCachedPeersPerAccount: Int get() = effectiveMaxCachedPeersPerAccount
    val maxTotalBytes: Long get() = effectiveMaxTotalBytes

    private val _revision = MutableStateFlow(0L)
    val revision: StateFlow<Long> = _revision.asStateFlow()

    /**
     * Updates the per-account cached IM peer cap and global encrypted byte ceiling in place,
     * immediately trimming oversized peer caches and reclaiming excess storage in priority order
     * (`peers.enc` -> stale outbox items -> oldest remaining outbox items).
     */
    fun updateLimits(
        maxCachedPeersPerAccount: Int,
        maxTotalBytes: Long,
    ) {
        val clampedPeers = maxCachedPeersPerAccount.coerceAtLeast(1)
        val clampedBytes = maxTotalBytes.coerceAtLeast(0L)
        synchronized(peerIoLock) {
            synchronized(lock) {
                effectiveMaxCachedPeersPerAccount = clampedPeers
                effectiveMaxTotalBytes = clampedBytes
                val trimmedInMemory = ArrayList<Pair<String, List<CachedImPeer>>>()
                synchronized(peerLock) {
                    for ((scope, peers) in peerCache.entries) {
                        if (peers.size > clampedPeers) {
                            val trimmed = peers.take(clampedPeers)
                            peerCache[scope] = trimmed
                            peerScopeGenerations[scope] = (peerScopeGenerations[scope] ?: 0L) + 1L
                            val _ = trimmedInMemory.add(scope to trimmed)
                        }
                    }
                }
                val rewrittenScopes = HashSet<String>(trimmedInMemory.size)
                for ((scope, peers) in trimmedInMemory) {
                    if (writePeerEnvelope(scope, peers)) {
                        val _ = rewrittenScopes.add(scope)
                    }
                }
                if (rootDir.isDirectory) {
                    rootDir.listFiles()?.filter { it.isDirectory }?.forEach { dir ->
                        val scope = dir.name
                        if (scope in rewrittenScopes) return@forEach
                        val peerFile = File(dir, PEERS_FILE_NAME)
                        if (!peerFile.isFile) return@forEach
                        val loadedPeers = readPeerEnvelope(scope) ?: return@forEach
                        if (loadedPeers.size > clampedPeers) {
                            val trimmed = loadedPeers.take(clampedPeers)
                            if (writePeerEnvelope(scope, trimmed)) {
                                synchronized(peerLock) {
                                    if (peerCache.containsKey(scope)) {
                                        peerCache[scope] = trimmed
                                        peerScopeGenerations[scope] = (peerScopeGenerations[scope] ?: 0L) + 1L
                                    }
                                }
                            }
                        }
                    }
                }
                enforceGlobalByteCapLocked(protectedScope = null)
            }
        }
    }

    /** Total bytes currently occupied by encrypted `outbox.enc` and `peers.enc` files across all accounts. */
    fun totalBytesOnDisk(): Long = synchronized(peerIoLock) {
        synchronized(lock) {
            totalBytesOnDiskLocked()
        }
    }

    /** Per-grid bytes currently occupied by encrypted outbox and peer files grouped by canonical grid key. */
    fun perGridBytesOnDisk(): Map<String, Long> = synchronized(peerIoLock) {
        synchronized(lock) {
            if (!rootDir.isDirectory) return@synchronized emptyMap()
            val byGrid = LinkedHashMap<String, Long>()
            rootDir.listFiles()?.filter { it.isDirectory }?.forEach { dir ->
                val bytes = accountDirBytesLocked(dir)
                if (bytes > 0L) {
                    val gridKey = ChatLogStore.parseCanonicalAccountScope(dir.name)?.first
                        ?: GridCacheKey.sanitize(dir.name)
                    byGrid[gridKey] = (byGrid[gridKey] ?: 0L) + bytes
                }
            }
            byGrid
        }
    }

    /**
     * Reclaims up to [bytesToFree] bytes under storage pressure, prioritizing:
     * 0. Unreferenced orphaned `.pfs` and `.tmp` files under [stagedBuildsDir],
     * 1. Cached IM peer directories (`peers.enc`, oldest modified first),
     * 2. Expired stale outbox items (`>= STALE_ITEM_AGE_MS`, oldest first),
     * 3. Only if still needed, oldest remaining pending outbox items.
     */
    fun reclaimBytes(bytesToFree: Long): PurgeResult {
        if (bytesToFree <= 0L) return PurgeResult()
        return synchronized(peerIoLock) {
            synchronized(lock) {
                reclaimBytesLocked(bytesToFree = bytesToFree, nowMs = clockMs(), protectedScope = null)
            }
        }
    }

    /** Total bytes currently occupied by staged `.pfs` and `.tmp` files under [stagedBuildsDir]. */
    fun stagedBuildsTotalBytesOnDisk(): Long = synchronized(lock) {
        val snapshot = stagedBuildsStorageSnapshotLocked()
        snapshot.sharedBytes + snapshot.perGridBytes.values.sum()
    }

    /** Per-grid bytes occupied by live staged `.pfs` builds grouped by canonical grid key. */
    fun stagedBuildsPerGridBytesOnDisk(): Map<String, Long> = synchronized(lock) {
        stagedBuildsStorageSnapshotLocked().perGridBytes
    }

    /** Atomic snapshot of shared (unattributed/orphaned) and per-grid staged `.pfs` build bytes. */
    fun stagedBuildsStorageSnapshot(): ExternalStorageSnapshot = synchronized(lock) {
        stagedBuildsStorageSnapshotLocked()
    }

    /**
     * Sweeps unreferenced `.pfs` archives and `.tmp` files under [stagedBuildsDir], pruning empty
     * account subdirectories. Fail-closed: if an account's `outbox.enc` cannot be decrypted, `.pfs`
     * files in that account's hashed staged directory are preserved.
     */
    fun sweepOrphanedStagedBuilds(protectedPaths: Set<String> = emptySet()): PurgeResult = synchronized(lock) {
        sweepOrphanedStagedBuildsLocked(protectedPaths)
    }

    /**
     * Reclaims staged `.pfs` build storage under pressure: sweeps unreferenced `.pfs`/`.tmp`
     * orphans first, then evicts expired stale (`>= STALE_ITEM_AGE_MS`) deferred studio builds.
     * Active non-stale queued builds are preserved.
     */
    fun reclaimStagedBuildBytes(bytesToFree: Long): PurgeResult {
        if (bytesToFree <= 0L) return PurgeResult()
        return synchronized(peerIoLock) {
            synchronized(lock) {
                val orphanResult = sweepOrphanedStagedBuildsLocked(emptySet())
                var filesRemoved = orphanResult.filesRemoved
                var bytesFreed = orphanResult.bytesFreed
                if (bytesFreed < bytesToFree) {
                    val staleResult = reclaimOutboxItemsLocked(
                        bytesNeeded = bytesToFree - bytesFreed,
                        onlyStale = true,
                        nowMs = clockMs(),
                        protectedScope = null,
                        onlyStudioBuilds = true,
                    )
                    filesRemoved += staleResult.filesRemoved
                    bytesFreed += staleResult.bytesFreed
                }
                PurgeResult(filesRemoved = filesRemoved, bytesFreed = bytesFreed)
            }
        }
    }

    /**
     * Deletes the managed staged `.pfs` file associated with [item] if and only if it resides
     * under [stagedBuildsDir] and is no longer referenced by any live outbox entry for its account.
     * Used to finalize deletion after an Undo snackbar dismisses without restore.
     */
    fun deleteStagedBuildIfUnreferenced(item: OfflineOutboxItem): Boolean {
        val buildPayload = item.payload as? OfflineOutboxPayload.DeferredStudioBuildSync ?: return false
        val scope = sanitizeScope(item.accountScope)
        if (scope.isEmpty()) return false
        return synchronized(lock) {
            val loaded = when (val res = readOutboxEnvelopeLocked(scope)) {
                is OfflineOutboxLoadResult.Ok -> res.items
                OfflineOutboxLoadResult.EncryptionUnavailable -> return@synchronized false
            }
            val liveReferenced = collectReferencedStagedBuildPaths(loaded)
            deleteManagedStagedBuildLocked(buildPayload.pfsFilePath, liveReferenced) > 0L
        }
    }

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

    /**
     * Queues a lightweight deferred `.pfs` studio build sync reference.
     * Replaces any existing queued entry for the same [projectId] within [accountScope].
     */
    fun enqueueStudioBuildSync(
        accountScope: String,
        projectId: String,
        projectName: String,
        pfsFilePath: String,
        targetRegionName: String? = null,
        targetRegionHandle: Long? = null,
        targetParcelName: String? = null,
        uploadBundledAssets: Boolean = true,
        approvedUploadFeeLinden: Int? = null,
        conflictResolution: StudioBuildConflictResolution = StudioBuildConflictResolution.PAUSE_ON_CONFLICT,
    ): OfflineOutboxResult<OfflineOutboxItem> {
        val scope = sanitizeScope(accountScope)
        val cleanProjectId = projectId.trim()
        val cleanPath = pfsFilePath.trim()
        if (scope.isEmpty() || cleanProjectId.isEmpty() || cleanPath.isEmpty()) {
            return OfflineOutboxResult.Error(OfflineOutboxError.INVALID_TARGET)
        }
        val cleanName = projectName.trim().ifBlank { cleanProjectId }
        val payload = OfflineOutboxPayload.DeferredStudioBuildSync(
            projectId = cleanProjectId,
            projectName = cleanName,
            pfsFilePath = cleanPath,
            targetRegionName = targetRegionName?.trim()?.takeIf { it.isNotEmpty() },
            targetRegionHandle = targetRegionHandle?.takeIf { it != 0L },
            targetParcelName = targetParcelName?.trim()?.takeIf { it.isNotEmpty() },
            uploadBundledAssets = uploadBundledAssets,
            approvedUploadFeeLinden = approvedUploadFeeLinden?.coerceAtLeast(0),
            conflictResolution = conflictResolution,
        )
        return enqueueItem(
            scope = scope,
            payload = payload,
            replaceExistingReplaceOutfit = false,
            replaceExistingProjectId = cleanProjectId,
        )
    }

    fun updateStudioBuildSync(
        accountScope: String,
        itemId: String,
        uploadBundledAssets: Boolean,
        approvedUploadFeeLinden: Int?,
        conflictResolution: StudioBuildConflictResolution,
    ): OfflineOutboxResult<OfflineOutboxItem> = updateItemPayload(accountScope, itemId) { existing ->
        val current = existing.payload as? OfflineOutboxPayload.DeferredStudioBuildSync
            ?: return@updateItemPayload OfflineOutboxResult.Error(OfflineOutboxError.INVALID_TARGET)
        OfflineOutboxResult.Ok(
            current.copy(
                uploadBundledAssets = uploadBundledAssets,
                approvedUploadFeeLinden = approvedUploadFeeLinden?.coerceAtLeast(0),
                conflictResolution = conflictResolution,
            ),
        )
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

    fun removeItem(
        accountScope: String,
        itemId: String,
        deleteStagedFile: Boolean = true,
    ): Boolean {
        val scope = sanitizeScope(accountScope)
        if (scope.isEmpty()) return false
        return synchronized(lock) {
            val loaded = when (val res = readOutboxEnvelopeLocked(scope)) {
                is OfflineOutboxLoadResult.Ok -> res.items
                OfflineOutboxLoadResult.EncryptionUnavailable -> return@synchronized false
            }
            val removedItem = loaded.firstOrNull { it.id == itemId } ?: return@synchronized false
            val remaining = loaded.filterNot { it.id == itemId }
            if (remaining.isEmpty()) {
                val _ = outboxFileLocked(scope).delete()
                pruneEmptyAccountDirLocked(scope, accountDirLocked(scope))
            } else {
                if (!writeOutboxEnvelopeLocked(scope, remaining)) {
                    return@synchronized false
                }
            }
            if (deleteStagedFile) {
                val buildPayload = removedItem.payload as? OfflineOutboxPayload.DeferredStudioBuildSync
                if (buildPayload != null) {
                    val liveReferenced = collectReferencedStagedBuildPaths(remaining)
                    val _ = deleteManagedStagedBuildLocked(buildPayload.pfsFilePath, liveReferenced)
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
        }.also { result ->
            if (result is OfflineOutboxResult.Ok) {
                enforceGlobalByteCap(protectedScope = scope)
            }
        }
    }

    /**
     * Records a 1:1 IM peer UUID observed during a live session into the account's encrypted
     * peer directory so offline chat logs can resolve the target UUID for queued replies.
     *
     * Peers are cached in memory per account scope. Repeated calls with unchanged
     * `(channelKey, peerId, displayName)` metadata are a fast in-memory no-op, and actual
     * metadata changes are persisted via coalesced background flushes off the critical path
     * without holding the shared outbox lock across `fd.sync()`.
     */
    fun recordImPeer(
        accountScope: String,
        channelKey: String,
        peerId: UUID,
        displayName: String,
    ): Boolean {
        val scope = sanitizeScope(accountScope)
        val cleanChannel = channelKey.trim()
        val peerIdStr = peerId.toString()
        val cleanName = displayName.trim().ifBlank { peerIdStr }
        if (scope.isEmpty() || cleanChannel.isEmpty()) return false

        if (!ensurePeersLoaded(scope)) return false

        var shouldScheduleFlush = false
        synchronized(peerLock) {
            val existing = peerCache[scope].orEmpty()
            val current = existing.firstOrNull { it.channelKey == cleanChannel }
            if (current != null && current.peerId == peerIdStr && current.displayName == cleanName) {
                return true
            }
            val entry = CachedImPeer(
                channelKey = cleanChannel,
                peerId = peerIdStr,
                displayName = cleanName,
                updatedAtMs = clockMs(),
            )
            val peerCap = effectiveMaxCachedPeersPerAccount
            val updated = ArrayList<CachedImPeer>(minOf(existing.size + 1, peerCap))
            updated.add(entry)
            for (peer in existing) {
                if (peer.channelKey != cleanChannel) {
                    updated.add(peer)
                }
                if (updated.size >= peerCap) break
            }
            peerCache[scope] = updated
            peerScopeGenerations[scope] = (peerScopeGenerations[scope] ?: 0L) + 1L
            val _ = dirtyPeerScopes.add(scope)
            if (!peerFlushScheduled) {
                peerFlushScheduled = true
                shouldScheduleFlush = true
            }
        }
        if (shouldScheduleFlush) {
            peerFlushScheduler(peerFlushDelayMs) {
                val _ = flushPendingPeers()
            }
        }
        return true
    }

    fun loadImPeers(accountScope: String): List<CachedImPeer> {
        val scope = sanitizeScope(accountScope)
        if (scope.isEmpty()) return emptyList()
        synchronized(peerLock) {
            peerCache[scope]?.let { return it }
        }
        if (!ensurePeersLoaded(scope)) return emptyList()
        return synchronized(peerLock) {
            peerCache[scope].orEmpty()
        }
    }

    /**
     * Flushes any pending dirty IM peer caches to encrypted disk storage immediately.
     * Runs without acquiring the shared outbox lock and without holding the in-memory peer lock
     * across encryption or `fd.sync()`.
     *
     * Returns `true` if all pending dirty scopes were written cleanly (or none were pending),
     * or `false` if any scope failed to encrypt/write (fail-closed; nothing plaintext is written).
     */
    fun flushPendingPeers(): Boolean = synchronized(peerIoLock) {
        val pending: List<Pair<String, List<CachedImPeer>>> = synchronized(peerLock) {
            peerFlushScheduled = false
            if (dirtyPeerScopes.isEmpty()) {
                emptyList()
            } else {
                val snapshot = ArrayList<Pair<String, List<CachedImPeer>>>(dirtyPeerScopes.size)
                for (scope in dirtyPeerScopes) {
                    val peers = peerCache[scope] ?: continue
                    snapshot.add(scope to peers)
                }
                dirtyPeerScopes.clear()
                snapshot
            }
        }
        if (pending.isEmpty()) return@synchronized true
        var allSucceeded = true
        for ((scope, peers) in pending) {
            if (!writePeerEnvelope(scope, peers)) {
                allSucceeded = false
            }
        }
        if (effectiveMaxTotalBytes > 0L) {
            synchronized(lock) {
                enforceGlobalByteCapLocked(protectedScope = null)
            }
        }
        allSucceeded
    }

    /** Deletes all encrypted outbox files, cached IM peers, and staged studio builds for [accountScope]. */
    fun clearAccount(accountScope: String): Boolean {
        val rawTrimmed = accountScope.trim()
        val scope = sanitizeScope(accountScope)
        if (scope.isEmpty()) return false
        return synchronized(peerIoLock) {
            synchronized(lock) {
                val hadInMemoryPeers = synchronized(peerLock) {
                    val removed = peerCache.remove(scope)
                    val wasDirty = dirtyPeerScopes.remove(scope)
                    peerScopeGenerations[scope] = (peerScopeGenerations[scope] ?: 0L) + 1L
                    !removed.isNullOrEmpty() || wasDirty
                }
                val stagedPathsToDelete = when (val res = readOutboxEnvelopeLocked(scope)) {
                    is OfflineOutboxLoadResult.Ok -> res.items.mapNotNull {
                        (it.payload as? OfflineOutboxPayload.DeferredStudioBuildSync)?.pfsFilePath
                    }

                    OfflineOutboxLoadResult.EncryptionUnavailable -> emptyList()
                }
                val dir = accountDirLocked(scope)
                val deletedOutboxDir = if (dir.exists()) dir.deleteRecursively() else false
                var deletedStaged = false
                for (path in stagedPathsToDelete) {
                    if (deleteManagedStagedBuildLocked(path) > 0L) {
                        deletedStaged = true
                    }
                }
                if (deleteManagedStagedBuildAccountDirLocked(scope)) {
                    deletedStaged = true
                }
                if (rawTrimmed.isNotEmpty() && rawTrimmed != scope && deleteManagedStagedBuildAccountDirLocked(rawTrimmed)) {
                    deletedStaged = true
                }
                val deleted = deletedOutboxDir || deletedStaged || hadInMemoryPeers
                if (deleted) {
                    bumpRevision()
                }
                deleted
            }
        }
    }

    /**
     * Deletes all encrypted outbox directories and staged studio builds belonging to accounts on
     * [gridScope] (matching either `<safeGridScope>` or `<safeGridScope>_<accountHash>`).
     */
    fun clearGrid(gridScope: String): Int {
        if (gridScope.isBlank()) return 0
        val safeGrid = sanitizeScope(gridScope)
        val canonicalGrid = GridCacheKey.sanitize(gridScope)
        val prefix = "${safeGrid}_"
        return synchronized(peerIoLock) {
            synchronized(lock) {
                val clearedInMemoryScopes = LinkedHashSet<String>()
                synchronized(peerLock) {
                    val matchingScopes = (peerCache.keys + dirtyPeerScopes)
                        .filter { matchesGridScope(it, safeGrid, prefix, canonicalGrid) }
                    for (scope in matchingScopes) {
                        val removed = peerCache.remove(scope)
                        val wasDirty = dirtyPeerScopes.remove(scope)
                        peerScopeGenerations[scope] = (peerScopeGenerations[scope] ?: 0L) + 1L
                        if (!removed.isNullOrEmpty() || wasDirty) {
                            val _ = clearedInMemoryScopes.add(scope)
                        }
                    }
                }
                val clearedDiskScopes = LinkedHashSet<String>()
                if (rootDir.isDirectory) {
                    rootDir.listFiles()?.forEach { child ->
                        if (child.isDirectory && matchesGridScope(child.name, safeGrid, prefix, canonicalGrid)) {
                            val stagedPaths = when (val res = readOutboxEnvelopeLocked(child.name)) {
                                is OfflineOutboxLoadResult.Ok -> res.items.mapNotNull {
                                    (it.payload as? OfflineOutboxPayload.DeferredStudioBuildSync)?.pfsFilePath
                                }

                                OfflineOutboxLoadResult.EncryptionUnavailable -> emptyList()
                            }
                            val deletedOutboxDir = child.deleteRecursively()
                            var deletedStaged = false
                            for (path in stagedPaths) {
                                if (deleteManagedStagedBuildLocked(path) > 0L) {
                                    deletedStaged = true
                                }
                            }
                            if (deleteManagedStagedBuildAccountDirLocked(child.name)) {
                                deletedStaged = true
                            }
                            if (deletedOutboxDir || deletedStaged) {
                                val _ = clearedDiskScopes.add(child.name)
                            }
                        }
                    }
                }
                for (scope in clearedInMemoryScopes) {
                    val _ = deleteManagedStagedBuildAccountDirLocked(scope)
                }
                val deleted = (clearedDiskScopes + clearedInMemoryScopes).size
                if (deleted > 0) {
                    bumpRevision()
                }
                deleted
            }
        }
    }

    private fun matchesGridScope(
        scope: String,
        safeGrid: String,
        prefix: String,
        canonicalGrid: String,
    ): Boolean {
        val parsedCanonical = ChatLogStore.parseCanonicalAccountScope(scope)
        return if (parsedCanonical != null) {
            parsedCanonical.first == canonicalGrid
        } else {
            scope == safeGrid || scope.startsWith(prefix) || GridCacheKey.sanitize(scope) == canonicalGrid
        }
    }

    private fun ensurePeersLoaded(scope: String): Boolean {
        synchronized(peerLock) {
            if (peerCache.containsKey(scope)) return true
        }
        return synchronized(peerIoLock) {
            val expectedGen = synchronized(peerLock) {
                if (peerCache.containsKey(scope)) return@synchronized null
                peerScopeGenerations[scope] ?: 0L
            } ?: return@synchronized true
            val loaded = readPeerEnvelope(scope) ?: return@synchronized false
            synchronized(peerLock) {
                if (!peerCache.containsKey(scope) && (peerScopeGenerations[scope] ?: 0L) == expectedGen) {
                    peerCache[scope] = loaded
                }
            }
            true
        }
    }

    private fun enqueueItem(
        scope: String,
        payload: OfflineOutboxPayload,
        replaceExistingReplaceOutfit: Boolean,
        replaceExistingProjectId: String? = null,
    ): OfflineOutboxResult<OfflineOutboxItem> = synchronized(lock) {
        val loaded = when (val res = readOutboxEnvelopeLocked(scope)) {
            is OfflineOutboxLoadResult.Ok -> res.items

            OfflineOutboxLoadResult.EncryptionUnavailable ->
                return@synchronized OfflineOutboxResult.Error(OfflineOutboxError.ENCRYPTION_UNAVAILABLE)
        }
        val replacedStagedPaths = ArrayList<String>()
        val baseList = loaded.filterNot { item ->
            val shouldReplace =
                (replaceExistingReplaceOutfit && item.payload is OfflineOutboxPayload.DeferredOutfitEquip && item.payload.replace) ||
                    (
                        replaceExistingProjectId != null &&
                            item.payload is OfflineOutboxPayload.DeferredStudioBuildSync &&
                            item.payload.projectId == replaceExistingProjectId
                        )
            if (shouldReplace && item.payload is OfflineOutboxPayload.DeferredStudioBuildSync) {
                val _ = replacedStagedPaths.add(item.payload.pfsFilePath)
            }
            shouldReplace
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
        if (replacedStagedPaths.isNotEmpty()) {
            val liveReferenced = collectReferencedStagedBuildPaths(updated)
            for (oldPath in replacedStagedPaths) {
                val _ = deleteManagedStagedBuildLocked(oldPath, liveReferenced)
            }
        }
        bumpRevision()
        OfflineOutboxResult.Ok(newItem)
    }.also { result ->
        if (result is OfflineOutboxResult.Ok) {
            enforceGlobalByteCap(protectedScope = scope)
        }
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
        return writeEncryptedAtomically(outboxFileLocked(scope), encrypted)
    }

    private fun readPeerEnvelope(scope: String): List<CachedImPeer>? {
        val file = peerFileLocked(scope)
        if (!file.isFile) return emptyList()
        val ciphertext = runCatching { file.readBytes() }.getOrNull() ?: return null
        if (ciphertext.isEmpty()) return emptyList()
        val plaintext = decryptBytes(ciphertext) ?: return null
        return runCatching {
            decodePeers(String(plaintext, Charsets.UTF_8))
        }.getOrNull()
    }

    private fun writePeerEnvelope(scope: String, peers: List<CachedImPeer>): Boolean {
        val serialized = encodePeers(peers).toByteArray(Charsets.UTF_8)
        val encrypted = encryptBytes(serialized) ?: return false
        return peerFileWriter(peerFileLocked(scope), encrypted)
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

    private fun accountDirBytesLocked(dir: File): Long {
        if (!dir.isDirectory) return 0L
        var total = 0L
        val outboxFile = File(dir, OUTBOX_FILE_NAME)
        if (outboxFile.isFile) {
            total += outboxFile.length().coerceAtLeast(0L)
        }
        val peersFile = File(dir, PEERS_FILE_NAME)
        if (peersFile.isFile) {
            total += peersFile.length().coerceAtLeast(0L)
        }
        return total
    }

    private fun totalBytesOnDiskLocked(): Long {
        if (!rootDir.isDirectory) return 0L
        return rootDir.listFiles()?.filter { it.isDirectory }?.sumOf(::accountDirBytesLocked) ?: 0L
    }

    private fun enforceGlobalByteCap(protectedScope: String?) {
        if (effectiveMaxTotalBytes <= 0L) return
        synchronized(peerIoLock) {
            synchronized(lock) {
                enforceGlobalByteCapLocked(protectedScope)
            }
        }
    }

    private fun enforceGlobalByteCapLocked(protectedScope: String?) {
        val budget = effectiveMaxTotalBytes
        if (budget <= 0L) return
        val overflow = totalBytesOnDiskLocked() - budget
        if (overflow <= 0L) return
        val _ = reclaimBytesLocked(bytesToFree = overflow, nowMs = clockMs(), protectedScope = protectedScope)
    }

    private fun reclaimBytesLocked(
        bytesToFree: Long,
        nowMs: Long,
        protectedScope: String?,
    ): PurgeResult {
        if (bytesToFree <= 0L) return PurgeResult()
        var filesRemoved = 0
        var bytesFreed = 0L

        // Phase 0: Sweep orphaned .pfs and .tmp files under stagedBuildsDir first.
        val orphanResult = sweepOrphanedStagedBuildsLocked(emptySet())
        filesRemoved += orphanResult.filesRemoved
        bytesFreed += orphanResult.bytesFreed
        if (bytesFreed >= bytesToFree || !rootDir.isDirectory) {
            return PurgeResult(filesRemoved = filesRemoved, bytesFreed = bytesFreed)
        }

        // Phase 1: Reclaim cached IM peer directories (peers.enc), oldest modified first.
        val peerFiles = ArrayList<Pair<String, File>>()
        rootDir.listFiles()?.filter { it.isDirectory }?.forEach { dir ->
            val peersFile = File(dir, PEERS_FILE_NAME)
            if (peersFile.isFile) {
                val _ = peerFiles.add(dir.name to peersFile)
            }
        }
        peerFiles.sortWith(compareBy<Pair<String, File>> { it.second.lastModified() }.thenBy { it.second.absolutePath })
        for ((scope, file) in peerFiles) {
            if (bytesFreed >= bytesToFree) break
            val size = file.length().coerceAtLeast(0L)
            if (runCatching { file.delete() }.getOrDefault(false)) {
                synchronized(peerLock) {
                    val _ = peerCache.remove(scope)
                    val _ = dirtyPeerScopes.remove(scope)
                    peerScopeGenerations[scope] = (peerScopeGenerations[scope] ?: 0L) + 1L
                }
                pruneEmptyAccountDirLocked(scope, file.parentFile)
                filesRemoved++
                bytesFreed += size
            }
        }

        if (bytesFreed >= bytesToFree) {
            return PurgeResult(filesRemoved = filesRemoved, bytesFreed = bytesFreed)
        }

        // Phase 2: Reclaim expired stale outbox items (>= STALE_ITEM_AGE_MS), oldest createdAtMs first.
        val staleResult = reclaimOutboxItemsLocked(
            bytesNeeded = bytesToFree - bytesFreed,
            onlyStale = true,
            nowMs = nowMs,
            protectedScope = null,
        )
        filesRemoved += staleResult.filesRemoved
        bytesFreed += staleResult.bytesFreed

        if (bytesFreed >= bytesToFree) {
            return PurgeResult(filesRemoved = filesRemoved, bytesFreed = bytesFreed)
        }

        // Phase 3: Last resort — only if peers.enc and stale entries did not satisfy the target,
        // evict oldest remaining pending outbox items.
        val freshResult = reclaimOutboxItemsLocked(
            bytesNeeded = bytesToFree - bytesFreed,
            onlyStale = false,
            nowMs = nowMs,
            protectedScope = protectedScope,
        )
        filesRemoved += freshResult.filesRemoved
        bytesFreed += freshResult.bytesFreed
        return PurgeResult(filesRemoved = filesRemoved, bytesFreed = bytesFreed)
    }

    private fun reclaimOutboxItemsLocked(
        bytesNeeded: Long,
        onlyStale: Boolean,
        nowMs: Long,
        protectedScope: String?,
        onlyStudioBuilds: Boolean = false,
    ): PurgeResult {
        if (bytesNeeded <= 0L || !rootDir.isDirectory) return PurgeResult()
        val scopeItems = LinkedHashMap<String, MutableList<OfflineOutboxItem>>()
        val candidates = ArrayList<Pair<String, OfflineOutboxItem>>()
        rootDir.listFiles()?.filter { it.isDirectory }?.forEach { dir ->
            val scope = dir.name
            if (protectedScope != null && scope == protectedScope) return@forEach
            val file = File(dir, OUTBOX_FILE_NAME)
            if (!file.isFile) return@forEach
            val loaded = when (val res = readOutboxEnvelopeLocked(scope)) {
                is OfflineOutboxLoadResult.Ok -> res.items
                OfflineOutboxLoadResult.EncryptionUnavailable -> return@forEach
            }
            if (loaded.isEmpty()) return@forEach
            val mutable = loaded.toMutableList()
            scopeItems[scope] = mutable
            for (item in loaded) {
                if (onlyStudioBuilds && item.payload !is OfflineOutboxPayload.DeferredStudioBuildSync) continue
                if (!onlyStale || item.isStale(nowMs)) {
                    val _ = candidates.add(scope to item)
                }
            }
        }
        if (candidates.isEmpty()) return PurgeResult()

        candidates.sortWith(
            compareBy<Pair<String, OfflineOutboxItem>> { it.second.createdAtMs }
                .thenBy { it.second.id }
                .thenBy { it.first },
        )

        var filesRemoved = 0
        var bytesFreed = 0L
        var anyMutated = false
        for ((scope, item) in candidates) {
            if (bytesFreed >= bytesNeeded) break
            val list = scopeItems[scope] ?: continue
            val idx = list.indexOfFirst { it.id == item.id }
            if (idx < 0) continue
            val outboxFile = outboxFileLocked(scope)
            val beforeBytes = if (outboxFile.isFile) outboxFile.length().coerceAtLeast(0L) else 0L
            val _ = list.removeAt(idx)
            val persisted = if (list.isEmpty()) {
                val deleted = runCatching { outboxFile.delete() }.getOrDefault(false)
                if (deleted) {
                    pruneEmptyAccountDirLocked(scope, outboxFile.parentFile)
                }
                deleted
            } else {
                writeOutboxEnvelopeLocked(scope, list)
            }
            if (!persisted) {
                list.add(idx, item)
                continue
            }
            anyMutated = true
            val afterBytes = if (outboxFile.isFile) outboxFile.length().coerceAtLeast(0L) else 0L
            val outboxFreed = (beforeBytes - afterBytes).coerceAtLeast(0L)
            val stagedFreed = if (item.payload is OfflineOutboxPayload.DeferredStudioBuildSync) {
                val liveReferenced = collectReferencedStagedBuildPaths(list)
                deleteManagedStagedBuildLocked(item.payload.pfsFilePath, liveReferenced)
            } else {
                0L
            }
            if (outboxFreed > 0L) {
                bytesFreed += outboxFreed
                filesRemoved++
            }
            if (stagedFreed > 0L) {
                bytesFreed += stagedFreed
                filesRemoved++
            }
        }
        if (anyMutated) {
            bumpRevision()
        }
        return PurgeResult(filesRemoved = filesRemoved, bytesFreed = bytesFreed)
    }

    private fun canonicalStagedBuildsRoot(): File? = runCatching { stagedBuildsDir.canonicalFile }.getOrNull()

    private fun resolveManagedStagedBuildFile(pfsFilePath: String?): File? {
        if (pfsFilePath.isNullOrBlank()) return null
        val canonicalRoot = canonicalStagedBuildsRoot() ?: return null
        val canonicalCandidate = runCatching { File(pfsFilePath).canonicalFile }.getOrNull() ?: return null
        if (canonicalCandidate == canonicalRoot) return null
        if (!canonicalCandidate.toPath().startsWith(canonicalRoot.toPath())) return null
        if (!canonicalCandidate.isFile) return null
        return canonicalCandidate
    }

    private fun collectReferencedStagedBuildPaths(items: List<OfflineOutboxItem>): Set<String> {
        if (items.isEmpty()) return emptySet()
        val out = HashSet<String>()
        for (item in items) {
            val payload = item.payload as? OfflineOutboxPayload.DeferredStudioBuildSync ?: continue
            val canonical = runCatching { File(payload.pfsFilePath).canonicalPath }.getOrNull() ?: continue
            val _ = out.add(canonical)
        }
        return out
    }

    private fun deleteManagedStagedBuildLocked(
        pfsFilePath: String?,
        protectedCanonicalPaths: Set<String> = emptySet(),
    ): Long {
        val canonicalRoot = canonicalStagedBuildsRoot() ?: return 0L
        val canonicalTarget = resolveManagedStagedBuildFile(pfsFilePath) ?: return 0L
        if (canonicalTarget.path in protectedCanonicalPaths) return 0L
        val size = canonicalTarget.length().coerceAtLeast(0L)
        if (!runCatching { canonicalTarget.delete() }.getOrDefault(false)) return 0L
        pruneEmptyStagedDirsLocked(canonicalTarget.parentFile, canonicalRoot)
        return size
    }

    private fun deleteManagedStagedBuildAccountDirLocked(accountKey: String): Boolean {
        val canonicalRoot = canonicalStagedBuildsRoot() ?: return false
        val dirName = stagedBuildAccountDirName(accountKey)
        val candidate = File(canonicalRoot, dirName)
        val canonicalCandidate = runCatching { candidate.canonicalFile }.getOrNull() ?: return false
        if (canonicalCandidate == canonicalRoot) return false
        if (!canonicalCandidate.toPath().startsWith(canonicalRoot.toPath())) return false
        if (!canonicalCandidate.exists()) return false
        return runCatching { canonicalCandidate.deleteRecursively() }.getOrDefault(false)
    }

    private fun pruneEmptyStagedDirsLocked(startDir: File?, canonicalRoot: File) {
        var current = startDir?.let { runCatching { it.canonicalFile }.getOrNull() }
        while (
            current != null &&
            current != canonicalRoot &&
            current.toPath().startsWith(canonicalRoot.toPath()) &&
            current.isDirectory
        ) {
            val children = current.listFiles()
            if (children != null && children.isEmpty()) {
                val parent = current.parentFile
                val _ = runCatching { current.delete() }
                current = parent?.let { runCatching { it.canonicalFile }.getOrNull() }
            } else {
                break
            }
        }
    }

    private fun sweepOrphanedStagedBuildsLocked(protectedPaths: Set<String>): PurgeResult {
        if (!stagedBuildsDir.isDirectory) return PurgeResult()
        val canonicalRoot = canonicalStagedBuildsRoot() ?: return PurgeResult()
        val liveReferenced = HashSet<String>()
        val protectedAccountDirs = HashSet<String>()
        for (rawProtected in protectedPaths) {
            runCatching { File(rawProtected).canonicalPath }.getOrNull()?.let {
                val _ = liveReferenced.add(it)
            }
        }
        if (rootDir.isDirectory) {
            rootDir.listFiles()?.filter { it.isDirectory }?.forEach { dir ->
                val scope = dir.name
                val outboxFile = File(dir, OUTBOX_FILE_NAME)
                if (!outboxFile.isFile) return@forEach
                when (val res = readOutboxEnvelopeLocked(scope)) {
                    is OfflineOutboxLoadResult.Ok -> {
                        for (item in res.items) {
                            val payload = item.payload as? OfflineOutboxPayload.DeferredStudioBuildSync ?: continue
                            runCatching { File(payload.pfsFilePath).canonicalPath }.getOrNull()?.let {
                                val _ = liveReferenced.add(it)
                            }
                        }
                    }

                    OfflineOutboxLoadResult.EncryptionUnavailable -> {
                        val _ = protectedAccountDirs.add(stagedBuildAccountDirName(scope))
                    }
                }
            }
        }

        var filesRemoved = 0
        var bytesFreed = 0L
        val dirsToPrune = ArrayList<File>()
        val stack = ArrayDeque<File>()
        stack.addLast(canonicalRoot)
        while (stack.isNotEmpty()) {
            val dir = stack.removeLast()
            val children = dir.listFiles() ?: continue
            for (child in children) {
                val canonicalChild = runCatching { child.canonicalFile }.getOrNull() ?: continue
                if (!canonicalChild.toPath().startsWith(canonicalRoot.toPath())) continue
                if (canonicalChild.isDirectory) {
                    stack.addLast(canonicalChild)
                    val _ = dirsToPrune.add(canonicalChild)
                } else if (canonicalChild.isFile) {
                    val isTmp = canonicalChild.name.endsWith(".tmp")
                    val isPfs = canonicalChild.name.endsWith(".pfs")
                    if (!isTmp && !isPfs) continue
                    if (canonicalChild.path in liveReferenced) continue
                    if (isPfs && canonicalChild.parentFile?.name in protectedAccountDirs) continue
                    val size = canonicalChild.length().coerceAtLeast(0L)
                    if (runCatching { canonicalChild.delete() }.getOrDefault(false)) {
                        filesRemoved++
                        bytesFreed += size
                    }
                }
            }
        }
        for (dir in dirsToPrune.sortedByDescending { it.path.length }) {
            pruneEmptyStagedDirsLocked(dir, canonicalRoot)
        }
        return PurgeResult(filesRemoved = filesRemoved, bytesFreed = bytesFreed)
    }

    private fun stagedBuildsStorageSnapshotLocked(): ExternalStorageSnapshot {
        if (!stagedBuildsDir.isDirectory) return ExternalStorageSnapshot()
        val canonicalRoot = canonicalStagedBuildsRoot() ?: return ExternalStorageSnapshot()
        val pathToGridKey = HashMap<String, String>()
        if (rootDir.isDirectory) {
            rootDir.listFiles()?.filter { it.isDirectory }?.forEach { dir ->
                val scope = dir.name
                val outboxFile = File(dir, OUTBOX_FILE_NAME)
                if (!outboxFile.isFile) return@forEach
                val gridKey = ChatLogStore.parseCanonicalAccountScope(scope)?.first
                    ?: GridCacheKey.sanitize(scope)
                val loaded = when (val res = readOutboxEnvelopeLocked(scope)) {
                    is OfflineOutboxLoadResult.Ok -> res.items
                    OfflineOutboxLoadResult.EncryptionUnavailable -> emptyList()
                }
                for (item in loaded) {
                    val payload = item.payload as? OfflineOutboxPayload.DeferredStudioBuildSync ?: continue
                    val canonicalPath = runCatching { File(payload.pfsFilePath).canonicalPath }.getOrNull() ?: continue
                    pathToGridKey[canonicalPath] = gridKey
                }
            }
        }

        var sharedBytes = 0L
        val perGrid = LinkedHashMap<String, Long>()
        val stack = ArrayDeque<File>()
        stack.addLast(canonicalRoot)
        while (stack.isNotEmpty()) {
            val dir = stack.removeLast()
            val children = dir.listFiles() ?: continue
            for (child in children) {
                val canonicalChild = runCatching { child.canonicalFile }.getOrNull() ?: continue
                if (!canonicalChild.toPath().startsWith(canonicalRoot.toPath())) continue
                if (canonicalChild.isDirectory) {
                    stack.addLast(canonicalChild)
                } else if (canonicalChild.isFile) {
                    val size = canonicalChild.length().coerceAtLeast(0L)
                    if (size <= 0L) continue
                    val gridKey = pathToGridKey[canonicalChild.path]
                    if (gridKey != null) {
                        perGrid[gridKey] = (perGrid[gridKey] ?: 0L) + size
                    } else {
                        sharedBytes += size
                    }
                }
            }
        }
        return ExternalStorageSnapshot(
            sharedBytes = sharedBytes,
            perGridBytes = perGrid,
        )
    }

    private fun accountDirLocked(scope: String): File = File(rootDir, scope)

    private fun outboxFileLocked(scope: String): File = File(accountDirLocked(scope), OUTBOX_FILE_NAME)

    private fun peerFileLocked(scope: String): File = File(accountDirLocked(scope), PEERS_FILE_NAME)

    private fun pruneEmptyAccountDirLocked(scope: String, dir: File?) {
        if (dir == null || dir == rootDir || !dir.isDirectory) return
        val hasPendingPeers = synchronized(peerLock) { scope in dirtyPeerScopes }
        if (hasPendingPeers) return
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
        const val DEFAULT_MAX_TOTAL_BYTES: Long = 16L * 1024L * 1024L
        const val STALE_ITEM_AGE_MS = 24L * 60L * 60L * 1000L
        const val MAX_NOTECARD_TITLE_CHARS = 63
        const val MAX_NOTECARD_DESC_CHARS = 127
        const val DEFAULT_PEER_FLUSH_DELAY_MS = 1_000L
        const val STAGED_BUILDS_DIR_NAME = "offline_outbox_builds"

        private const val OUTBOX_FILE_NAME = "outbox.enc"
        private const val PEERS_FILE_NAME = "peers.enc"

        fun stagedBuildAccountDirName(accountScope: String): String {
            val accountKey = accountScope.trim().ifEmpty { "default" }
            return MessageDigest.getInstance("SHA-256")
                .digest(accountKey.toByteArray(Charsets.UTF_8))
                .toHexString()
        }
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val IV_LENGTH_BYTES = 12
        private const val GCM_TAG_BITS = 128

        private val defaultPeerFlushExecutor: ScheduledExecutorService by lazy {
            Executors.newSingleThreadScheduledExecutor { runnable ->
                Thread(runnable, "linkpoint-outbox-peer-flush").apply {
                    isDaemon = true
                }
            }
        }

        private fun scheduleDefaultPeerFlush(delayMs: Long, task: () -> Unit) {
            val safeDelay = delayMs.coerceAtLeast(0L)
            val _ = defaultPeerFlushExecutor.schedule(
                {
                    try {
                        task()
                    } catch (_: Throwable) {
                        // Fail-closed: never terminate the shared flush thread.
                    }
                },
                safeDelay,
                TimeUnit.MILLISECONDS,
            )
        }

        internal fun writeEncryptedAtomically(target: File, encryptedBytes: ByteArray): Boolean {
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

        private val outboxJson = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
            explicitNulls = false
        }

        @Serializable
        private data class OutboxItemDto(
            val id: String = "",
            val accountScope: String = "",
            val createdAtMs: Long = 0L,
            val updatedAtMs: Long? = null,
            val status: String = OfflineOutboxItemStatus.PENDING.name,
            val lastError: String? = null,
            val lastErrorCode: String? = null,
            val kind: String = "",
            val peerId: String? = null,
            val peerDisplayName: String? = null,
            val messageBody: String? = null,
            val title: String? = null,
            val description: String? = null,
            val bodyText: String? = null,
            val folderId: String? = null,
            val outfitTitle: String? = null,
            val replace: Boolean? = null,
            val projectId: String? = null,
            val projectName: String? = null,
            val pfsFilePath: String? = null,
            val targetRegionName: String? = null,
            val targetRegionHandle: Long? = null,
            val targetParcelName: String? = null,
            val uploadBundledAssets: Boolean? = null,
            val approvedUploadFeeLinden: Int? = null,
            val conflictResolution: String? = null,
        )

        @Serializable
        private data class OutboxEnvelopeDto(
            val version: Int = 1,
            val items: List<OutboxItemDto>,
        )

        @Serializable
        private data class CachedImPeerDto(
            val channelKey: String = "",
            val peerId: String = "",
            val displayName: String = "",
            val updatedAtMs: Long = 0L,
        )

        @Serializable
        private data class PeersEnvelopeDto(
            val version: Int = 1,
            val peers: List<CachedImPeerDto>,
        )

        private fun encodeOutboxItems(items: List<OfflineOutboxItem>): String {
            val dtos = items.map { item ->
                when (val payload = item.payload) {
                    is OfflineOutboxPayload.QueuedImReply -> OutboxItemDto(
                        id = item.id,
                        accountScope = item.accountScope,
                        createdAtMs = item.createdAtMs,
                        updatedAtMs = item.updatedAtMs,
                        status = item.status.name,
                        lastError = item.lastError,
                        lastErrorCode = item.lastErrorCode?.name,
                        kind = "im_reply",
                        peerId = payload.peerId,
                        peerDisplayName = payload.peerDisplayName,
                        messageBody = payload.messageBody,
                    )

                    is OfflineOutboxPayload.OfflineNotecardDraft -> OutboxItemDto(
                        id = item.id,
                        accountScope = item.accountScope,
                        createdAtMs = item.createdAtMs,
                        updatedAtMs = item.updatedAtMs,
                        status = item.status.name,
                        lastError = item.lastError,
                        lastErrorCode = item.lastErrorCode?.name,
                        kind = "notecard_draft",
                        title = payload.title,
                        description = payload.description,
                        bodyText = payload.bodyText,
                    )

                    is OfflineOutboxPayload.DeferredOutfitEquip -> OutboxItemDto(
                        id = item.id,
                        accountScope = item.accountScope,
                        createdAtMs = item.createdAtMs,
                        updatedAtMs = item.updatedAtMs,
                        status = item.status.name,
                        lastError = item.lastError,
                        lastErrorCode = item.lastErrorCode?.name,
                        kind = "outfit_equip",
                        folderId = payload.folderId,
                        outfitTitle = payload.outfitTitle,
                        replace = payload.replace,
                    )

                    is OfflineOutboxPayload.DeferredStudioBuildSync -> OutboxItemDto(
                        id = item.id,
                        accountScope = item.accountScope,
                        createdAtMs = item.createdAtMs,
                        updatedAtMs = item.updatedAtMs,
                        status = item.status.name,
                        lastError = item.lastError,
                        lastErrorCode = item.lastErrorCode?.name,
                        kind = "studio_build_sync",
                        projectId = payload.projectId,
                        projectName = payload.projectName,
                        pfsFilePath = payload.pfsFilePath,
                        targetRegionName = payload.targetRegionName,
                        targetRegionHandle = payload.targetRegionHandle,
                        targetParcelName = payload.targetParcelName,
                        uploadBundledAssets = payload.uploadBundledAssets,
                        approvedUploadFeeLinden = payload.approvedUploadFeeLinden,
                        conflictResolution = payload.conflictResolution.name,
                    )
                }
            }
            return outboxJson.encodeToString(
                OutboxEnvelopeDto.serializer(),
                OutboxEnvelopeDto(version = 1, items = dtos),
            )
        }

        private fun decodeOutboxItems(raw: String): List<OfflineOutboxItem> {
            val root = outboxJson.parseToJsonElement(raw) as? JsonObject ?: return emptyList()
            val array = root["items"] as? JsonArray ?: return emptyList()
            val out = ArrayList<OfflineOutboxItem>(array.size)
            for (elem in array) {
                if (elem !is JsonObject) continue
                val dto = runCatching {
                    outboxJson.decodeFromJsonElement(OutboxItemDto.serializer(), elem)
                }.getOrNull() ?: continue
                val id = dto.id.trim()
                val scope = dto.accountScope.trim()
                if (id.isEmpty() || scope.isEmpty()) continue
                val createdAtMs = dto.createdAtMs
                val updatedAtMs = dto.updatedAtMs ?: createdAtMs
                val status = runCatching {
                    OfflineOutboxItemStatus.valueOf(dto.status)
                }.getOrDefault(OfflineOutboxItemStatus.PENDING)
                val lastError = dto.lastError?.takeIf { it.isNotBlank() }
                val lastErrorCode = dto.lastErrorCode?.let { rawCode ->
                    runCatching { OfflineOutboxSyncFailureCode.valueOf(rawCode) }.getOrNull()
                }
                val payload: OfflineOutboxPayload = when (dto.kind) {
                    "im_reply" -> OfflineOutboxPayload.QueuedImReply(
                        peerId = dto.peerId.orEmpty(),
                        peerDisplayName = dto.peerDisplayName.orEmpty(),
                        messageBody = dto.messageBody.orEmpty(),
                    )

                    "notecard_draft" -> OfflineOutboxPayload.OfflineNotecardDraft(
                        title = dto.title.orEmpty(),
                        description = dto.description.orEmpty(),
                        bodyText = dto.bodyText.orEmpty(),
                    )

                    "outfit_equip" -> OfflineOutboxPayload.DeferredOutfitEquip(
                        folderId = dto.folderId.orEmpty(),
                        outfitTitle = dto.outfitTitle.orEmpty(),
                        replace = dto.replace ?: true,
                    )

                    "studio_build_sync" -> {
                        val projectId = dto.projectId?.trim().orEmpty()
                        val pfsFilePath = dto.pfsFilePath?.trim().orEmpty()
                        if (projectId.isEmpty() || pfsFilePath.isEmpty()) continue
                        val resolution = dto.conflictResolution?.let { rawRes ->
                            runCatching { StudioBuildConflictResolution.valueOf(rawRes) }.getOrNull()
                        } ?: StudioBuildConflictResolution.PAUSE_ON_CONFLICT
                        OfflineOutboxPayload.DeferredStudioBuildSync(
                            projectId = projectId,
                            projectName = dto.projectName?.trim()?.ifBlank { projectId } ?: projectId,
                            pfsFilePath = pfsFilePath,
                            targetRegionName = dto.targetRegionName?.trim()?.takeIf { it.isNotEmpty() },
                            targetRegionHandle = dto.targetRegionHandle?.takeIf { it != 0L },
                            targetParcelName = dto.targetParcelName?.trim()?.takeIf { it.isNotEmpty() },
                            uploadBundledAssets = dto.uploadBundledAssets ?: true,
                            approvedUploadFeeLinden = dto.approvedUploadFeeLinden?.coerceAtLeast(0),
                            conflictResolution = resolution,
                        )
                    }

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
            val dtos = peers.map { peer ->
                CachedImPeerDto(
                    channelKey = peer.channelKey,
                    peerId = peer.peerId,
                    displayName = peer.displayName,
                    updatedAtMs = peer.updatedAtMs,
                )
            }
            return outboxJson.encodeToString(
                PeersEnvelopeDto.serializer(),
                PeersEnvelopeDto(version = 1, peers = dtos),
            )
        }

        private fun decodePeers(raw: String): List<CachedImPeer> {
            val root = outboxJson.parseToJsonElement(raw) as? JsonObject ?: return emptyList()
            val array = root["peers"] as? JsonArray ?: return emptyList()
            val out = ArrayList<CachedImPeer>(array.size)
            for (elem in array) {
                if (elem !is JsonObject) continue
                val dto = runCatching {
                    outboxJson.decodeFromJsonElement(CachedImPeerDto.serializer(), elem)
                }.getOrNull() ?: continue
                val channelKey = dto.channelKey.trim()
                val peerId = dto.peerId.trim()
                val displayName = dto.displayName.trim()
                val updatedAtMs = dto.updatedAtMs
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
