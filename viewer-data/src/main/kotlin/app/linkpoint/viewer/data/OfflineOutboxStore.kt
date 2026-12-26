package app.linkpoint.viewer.data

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
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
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
        val manifestProvenanceToken: String? = null,
        val allowInPlaceUpdates: Boolean = false,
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
    val lastQuotedUploadFeeLinden: Int? = null,
    val payload: OfflineOutboxPayload,
) {
    fun isStale(nowMs: Long = System.currentTimeMillis()): Boolean = nowMs - createdAtMs >= OfflineOutboxStore.STALE_ITEM_AGE_MS
}

/** Process-local identity for a durably claimed outbox record. */
internal class OfflineOutboxSyncClaim(val item: OfflineOutboxItem)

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
    private val keyManager: AndroidKeyStoreKeyManager,
    private val clockMs: () -> Long,
    private val peerFlushDelayMs: Long,
    private val peerFlushScheduler: (delayMs: Long, task: () -> Unit) -> Unit,
    private val peerFileWriter: (File, ByteArray) -> Boolean,
    maxCachedPeersPerAccount: Int,
    maxTotalBytes: Long,
    maxStagedBuildBytes: Long,
    private val legacyBuildsDir: File?,
) {
    internal constructor(
        rootDir: File,
        alias: String = DEFAULT_KEY_ALIAS,
        keyBackend: KeyStoreKeyBackend,
        clockMs: () -> Long = { System.currentTimeMillis() },
        peerFlushDelayMs: Long = DEFAULT_PEER_FLUSH_DELAY_MS,
        peerFlushScheduler: (delayMs: Long, task: () -> Unit) -> Unit = ::scheduleDefaultPeerFlush,
        peerFileWriter: (File, ByteArray) -> Boolean = ::writeEncryptedAtomically,
        maxCachedPeersPerAccount: Int = MAX_CACHED_PEERS_PER_ACCOUNT,
        maxTotalBytes: Long = DEFAULT_MAX_TOTAL_BYTES,
        maxStagedBuildBytes: Long = DEFAULT_MAX_STAGED_BUILD_BYTES,
        legacyBuildsDir: File? = rootDir.parentFile?.let { File(it, LEGACY_BUILDS_DIR_NAME) },
    ) : this(
        rootDir = rootDir,
        keyManager = AndroidKeyStoreKeyManager(alias = alias, backend = keyBackend),
        clockMs = clockMs,
        peerFlushDelayMs = peerFlushDelayMs,
        peerFlushScheduler = peerFlushScheduler,
        peerFileWriter = peerFileWriter,
        maxCachedPeersPerAccount = maxCachedPeersPerAccount,
        maxTotalBytes = maxTotalBytes,
        maxStagedBuildBytes = maxStagedBuildBytes,
        legacyBuildsDir = legacyBuildsDir,
    )

    constructor(
        rootDir: File,
        alias: String = DEFAULT_KEY_ALIAS,
        clockMs: () -> Long = { System.currentTimeMillis() },
        keyProvider: (String) -> SecretKey = DEFAULT_KEY_PROVIDER,
        peerFlushDelayMs: Long = DEFAULT_PEER_FLUSH_DELAY_MS,
        peerFlushScheduler: (delayMs: Long, task: () -> Unit) -> Unit = ::scheduleDefaultPeerFlush,
        peerFileWriter: (File, ByteArray) -> Boolean = ::writeEncryptedAtomically,
        maxCachedPeersPerAccount: Int = MAX_CACHED_PEERS_PER_ACCOUNT,
        maxTotalBytes: Long = DEFAULT_MAX_TOTAL_BYTES,
        maxStagedBuildBytes: Long = DEFAULT_MAX_STAGED_BUILD_BYTES,
        legacyBuildsDir: File? = rootDir.parentFile?.let { File(it, LEGACY_BUILDS_DIR_NAME) },
    ) : this(
        rootDir = rootDir,
        keyManager = if (keyProvider === DEFAULT_KEY_PROVIDER) {
            AndroidKeyStoreKeyManager(alias = alias)
        } else {
            AndroidKeyStoreKeyManager.fromKeyProvider(alias = alias, keyProvider = keyProvider)
        },
        clockMs = clockMs,
        peerFlushDelayMs = peerFlushDelayMs,
        peerFlushScheduler = peerFlushScheduler,
        peerFileWriter = peerFileWriter,
        maxCachedPeersPerAccount = maxCachedPeersPerAccount,
        maxTotalBytes = maxTotalBytes,
        maxStagedBuildBytes = maxStagedBuildBytes,
        legacyBuildsDir = legacyBuildsDir,
    )

    constructor(
        rootDir: File,
        alias: String = DEFAULT_KEY_ALIAS,
        maxCachedPeersPerAccount: Int = MAX_CACHED_PEERS_PER_ACCOUNT,
        maxTotalBytes: Long = DEFAULT_MAX_TOTAL_BYTES,
        maxStagedBuildBytes: Long = DEFAULT_MAX_STAGED_BUILD_BYTES,
    ) : this(
        rootDir = rootDir,
        keyManager = AndroidKeyStoreKeyManager(alias = alias),
        clockMs = { System.currentTimeMillis() },
        peerFlushDelayMs = DEFAULT_PEER_FLUSH_DELAY_MS,
        peerFlushScheduler = ::scheduleDefaultPeerFlush,
        peerFileWriter = ::writeEncryptedAtomically,
        maxCachedPeersPerAccount = maxCachedPeersPerAccount,
        maxTotalBytes = maxTotalBytes,
        maxStagedBuildBytes = maxStagedBuildBytes,
        legacyBuildsDir = rootDir.parentFile?.let { File(it, LEGACY_BUILDS_DIR_NAME) },
    )

    // Strict lock ordering: peerIoLock -> lock -> peerLock (with keyManager's keyLock strictly leaf-level).
    // Outbox item operations acquire `lock` only; peer hot paths acquire `peerLock` only;
    // peer cold loads and coalesced flushes acquire `peerIoLock` -> `peerLock` (never holding
    // `peerLock` across encryption or disk I/O); clearAccount/clearGrid acquire
    // `peerIoLock` -> `lock` -> `peerLock`.
    private val lock = Any()

    // Guarded by lock. A live claim must not be recovered, edited, discarded, or evicted.
    private val activeSyncClaims = HashMap<String, OfflineOutboxSyncClaim>()
    private val peerLock = Any()
    private val peerIoLock = Any()

    private val peerCache = HashMap<String, List<CachedImPeer>>()
    private val dirtyPeerScopes = LinkedHashSet<String>()
    private val peerScopeGenerations = HashMap<String, Long>()
    private var peerFlushScheduled = false

    @Volatile
    private var effectiveMaxCachedPeersPerAccount: Int = maxCachedPeersPerAccount.coerceAtLeast(1)

    @Volatile
    private var effectiveMaxTotalBytes: Long = maxTotalBytes.coerceAtLeast(0L)

    @Volatile
    private var effectiveMaxStagedBuildBytes: Long = maxStagedBuildBytes.coerceAtLeast(0L)

    val maxCachedPeersPerAccount: Int get() = effectiveMaxCachedPeersPerAccount
    val maxTotalBytes: Long get() = effectiveMaxTotalBytes
    val maxStagedBuildBytes: Long get() = effectiveMaxStagedBuildBytes

    private val _revision = MutableStateFlow(0L)
    val revision: StateFlow<Long> = _revision.asStateFlow()

    /**
     * Resolves the per-account staged studio builds directory (`rootDir/<sanitizedScope>/builds/`).
     */
    fun stagedBuildsDir(accountScope: String): File = buildsDirLocked(sanitizeScope(accountScope))

    /**
     * Atomically writes a staged `.pfs` studio build archive under
     * `rootDir/<sanitizedAccountScope>/builds/<safeProjectId>_<safeEnqueueId>.pfs` using a
     * temporary file, `fd.sync()`, and atomic rename.
     */
    fun stageStudioBuild(
        accountScope: String,
        projectId: String,
        enqueueId: String = UUID.randomUUID().toString(),
        writeArchive: (FileOutputStream) -> Unit,
    ): File = stageStudioBuildInRoot(
        rootDir = rootDir,
        accountScope = accountScope,
        projectId = projectId,
        enqueueId = enqueueId,
        writeArchive = writeArchive,
    )

    /**
     * Updates the per-account cached IM peer cap, global encrypted envelope byte ceiling, and
     * separate staged-build byte ceiling in place, immediately trimming oversized peer caches
     * and reclaiming excess storage.
     */
    fun updateLimits(
        maxCachedPeersPerAccount: Int,
        maxTotalBytes: Long,
        maxStagedBuildBytes: Long = effectiveMaxStagedBuildBytes,
    ) {
        val clampedPeers = maxCachedPeersPerAccount.coerceAtLeast(1)
        val clampedBytes = maxTotalBytes.coerceAtLeast(0L)
        val clampedBuildBytes = maxStagedBuildBytes.coerceAtLeast(0L)
        synchronized(peerIoLock) {
            synchronized(lock) {
                effectiveMaxCachedPeersPerAccount = clampedPeers
                effectiveMaxTotalBytes = clampedBytes
                effectiveMaxStagedBuildBytes = clampedBuildBytes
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
                enforceGlobalByteCapLocked(protectedScope = null, protectedItemId = null)
            }
        }
    }

    /**
     * Total bytes currently occupied by encrypted `outbox.enc`, `peers.enc`, and staged
     * `.pfs` files inside `builds/` across all accounts.
     */
    fun totalBytesOnDisk(): Long = synchronized(peerIoLock) {
        synchronized(lock) {
            totalBytesOnDiskLocked()
        }
    }

    /** Total bytes currently occupied by staged `builds/` files across all accounts. */
    fun totalStagedBuildBytesOnDisk(): Long = synchronized(peerIoLock) {
        synchronized(lock) {
            totalStagedBuildBytesOnDiskLocked()
        }
    }

    /**
     * Per-grid bytes currently occupied by encrypted outbox, peer, and staged build files
     * grouped by canonical grid key.
     */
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
     * Deletes unreferenced orphan staged `.pfs` / `.tmp` files under managed `builds/`
     * directories and the legacy `offline_outbox_builds/` directory.
     */
    fun sweepOrphanedStagedBuilds(): PurgeResult = synchronized(peerIoLock) {
        synchronized(lock) {
            sweepOrphanedStagedBuildsLocked(bytesToFree = Long.MAX_VALUE)
        }
    }

    /**
     * Reclaims up to [bytesToFree] bytes under storage pressure, prioritizing:
     * 0. Unreferenced orphan `.pfs` / `.tmp` files in `builds/` and legacy `offline_outbox_builds/`,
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
     * Existing queued entries are preserved unless the caller supplies an explicit
     * verified [replaceExistingItemId].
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
        manifestProvenanceToken: String? = null,
        allowInPlaceUpdates: Boolean = false,
        replaceExistingItemId: String? = null,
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
            manifestProvenanceToken = manifestProvenanceToken?.trim()?.takeIf { it.isNotEmpty() },
            allowInPlaceUpdates = allowInPlaceUpdates,
        )
        return enqueueItem(
            scope = scope,
            payload = payload,
            replaceExistingReplaceOutfit = false,
            replaceExistingItemId = replaceExistingItemId?.trim()?.takeIf { it.isNotEmpty() },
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

    fun updateStudioBuildSync(
        accountScope: String,
        itemId: String,
        uploadBundledAssets: Boolean,
        approvedUploadFeeLinden: Int?,
        conflictResolution: StudioBuildConflictResolution,
        targetRegionName: String?,
    ): OfflineOutboxResult<OfflineOutboxItem> = updateItemPayload(accountScope, itemId) { existing ->
        val current = existing.payload as? OfflineOutboxPayload.DeferredStudioBuildSync
            ?: return@updateItemPayload OfflineOutboxResult.Error(OfflineOutboxError.INVALID_TARGET)
        val cleanRegionName = targetRegionName?.trim()?.takeIf { it.isNotEmpty() }
        val storedRegionName = current.targetRegionName?.trim()?.takeIf { it.isNotEmpty() }
        val regionChanged = !cleanRegionName.equals(storedRegionName, ignoreCase = true)
        OfflineOutboxResult.Ok(
            current.copy(
                targetRegionName = cleanRegionName,
                targetRegionHandle = if (regionChanged) null else current.targetRegionHandle,
                targetParcelName = if (regionChanged) null else current.targetParcelName,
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
            val wouldReplaceBusyOutfit = replace && loaded.any { other ->
                other.id != itemId && isBusyForSync(other) &&
                    (other.payload as? OfflineOutboxPayload.DeferredOutfitEquip)?.replace == true
            }
            if (isBusyForSync(target) || wouldReplaceBusyOutfit) {
                return@synchronized OfflineOutboxResult.Error(OfflineOutboxError.INVALID_TARGET)
            }
            val currentPayload = target.payload as? OfflineOutboxPayload.DeferredOutfitEquip
                ?: return@synchronized OfflineOutboxResult.Error(OfflineOutboxError.INVALID_TARGET)
            val now = clockMs()
            val updatedItem = target.copy(
                updatedAtMs = now,
                status = OfflineOutboxItemStatus.PENDING,
                lastError = null,
                lastErrorCode = null,
                lastQuotedUploadFeeLinden = null,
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

    private fun isBusyForSync(item: OfflineOutboxItem): Boolean = item.status == OfflineOutboxItemStatus.SYNCING || item.id in activeSyncClaims

    /** Claim the exact batch snapshot before any live gateway call. Null means re-review. */
    internal fun claimForSync(accountScope: String, expected: OfflineOutboxItem): OfflineOutboxSyncClaim? {
        val scope = sanitizeScope(accountScope)
        if (scope.isEmpty() || sanitizeScope(expected.accountScope) != scope) return null
        return synchronized(lock) {
            val loaded = (readOutboxEnvelopeLocked(scope) as? OfflineOutboxLoadResult.Ok)?.items
                ?: return@synchronized null
            val idx = loaded.indexOfFirst { it.id == expected.id }
            if (idx < 0 || loaded[idx] != expected || isBusyForSync(loaded[idx])) return@synchronized null
            val claimed = expected.copy(
                updatedAtMs = clockMs(),
                status = OfflineOutboxItemStatus.SYNCING,
                lastError = null,
                lastErrorCode = null,
                lastQuotedUploadFeeLinden = null,
            )
            val updated = loaded.toMutableList().apply { this[idx] = claimed }
            if (!writeOutboxEnvelopeLocked(scope, updated)) return@synchronized null
            val claim = OfflineOutboxSyncClaim(claimed)
            activeSyncClaims[claimed.id] = claim
            bumpRevision()
            claim
        }
    }

    internal fun isCurrentSyncClaim(claim: OfflineOutboxSyncClaim): Boolean = synchronized(lock) {
        if (activeSyncClaims[claim.item.id] !== claim) return@synchronized false
        val loaded = (readOutboxEnvelopeLocked(claim.item.accountScope) as? OfflineOutboxLoadResult.Ok)?.items
            ?: return@synchronized false
        loaded.any { it == claim.item }
    }

    internal fun releaseSyncClaim(claim: OfflineOutboxSyncClaim) {
        synchronized(lock) {
            if (activeSyncClaims[claim.item.id] === claim) {
                val _ = activeSyncClaims.remove(claim.item.id)
            }
        }
    }

    internal fun finishSyncClaim(
        claim: OfflineOutboxSyncClaim,
        status: OfflineOutboxItemStatus,
        lastErrorCode: OfflineOutboxSyncFailureCode? = null,
        lastQuotedUploadFeeLinden: Int? = null,
    ): OfflineOutboxResult<OfflineOutboxItem> = markStatusInternal(
        accountScope = claim.item.accountScope,
        itemId = claim.item.id,
        status = status,
        lastError = null,
        lastErrorCode = lastErrorCode,
        lastQuotedUploadFeeLinden = lastQuotedUploadFeeLinden,
        claim = claim,
    )

    fun markStatus(
        accountScope: String,
        itemId: String,
        status: OfflineOutboxItemStatus,
        lastError: String? = null,
        lastErrorCode: OfflineOutboxSyncFailureCode? = null,
        lastQuotedUploadFeeLinden: Int? = null,
    ): OfflineOutboxResult<OfflineOutboxItem> = markStatusInternal(
        accountScope,
        itemId,
        status,
        lastError,
        lastErrorCode,
        lastQuotedUploadFeeLinden,
        claim = null,
    )

    private fun markStatusInternal(
        accountScope: String,
        itemId: String,
        status: OfflineOutboxItemStatus,
        lastError: String?,
        lastErrorCode: OfflineOutboxSyncFailureCode?,
        lastQuotedUploadFeeLinden: Int?,
        claim: OfflineOutboxSyncClaim?,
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
            val active = activeSyncClaims[itemId]
            if (active !== claim || (claim != null && loaded[idx] != claim.item)) {
                return@synchronized OfflineOutboxResult.Error(OfflineOutboxError.INVALID_TARGET)
            }
            val now = clockMs()
            val updatedItem = loaded[idx].copy(
                updatedAtMs = now,
                status = status,
                lastError = lastError?.trim()?.takeIf { it.isNotEmpty() },
                lastErrorCode = lastErrorCode,
                lastQuotedUploadFeeLinden = lastQuotedUploadFeeLinden?.takeIf { it > 0 },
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
            if (loaded.none { it.status == OfflineOutboxItemStatus.SYNCING && it.id !in activeSyncClaims }) {
                return@synchronized OfflineOutboxLoadResult.Ok(loaded)
            }
            val now = clockMs()
            val recovered = loaded.map { item ->
                if (item.status == OfflineOutboxItemStatus.SYNCING && item.id !in activeSyncClaims) {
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
        deleteStagedFiles: Boolean = true,
    ): Boolean = removeItemInternal(accountScope, itemId, deleteStagedFiles, claim = null)

    internal fun removeSyncClaim(claim: OfflineOutboxSyncClaim): Boolean = removeItemInternal(claim.item.accountScope, claim.item.id, deleteStagedFiles = true, claim = claim)

    private fun removeItemInternal(
        accountScope: String,
        itemId: String,
        deleteStagedFiles: Boolean,
        claim: OfflineOutboxSyncClaim?,
    ): Boolean {
        val scope = sanitizeScope(accountScope)
        if (scope.isEmpty()) return false
        return synchronized(lock) {
            val loaded = when (val res = readOutboxEnvelopeLocked(scope)) {
                is OfflineOutboxLoadResult.Ok -> res.items
                OfflineOutboxLoadResult.EncryptionUnavailable -> return@synchronized false
            }
            val removedItems = loaded.filter { it.id == itemId }
            if (removedItems.isEmpty()) return@synchronized false
            if (claim == null) {
                if (removedItems.any(::isBusyForSync)) return@synchronized false
            } else if (activeSyncClaims[itemId] !== claim || removedItems.singleOrNull() != claim.item) {
                return@synchronized false
            }
            val remaining = loaded.filterNot { it.id == itemId }
            if (remaining.isEmpty()) {
                val _ = outboxFileLocked(scope).delete()
            } else {
                if (!writeOutboxEnvelopeLocked(scope, remaining)) {
                    return@synchronized false
                }
            }
            if (deleteStagedFiles) {
                for (removed in removedItems) {
                    val build = removed.payload as? OfflineOutboxPayload.DeferredStudioBuildSync ?: continue
                    val _ = deleteManagedBuildFileIfUnreferencedLocked(scope, build.pfsFilePath, remaining)
                }
            }
            if (remaining.isEmpty()) {
                pruneEmptyAccountDirLocked(scope, accountDirLocked(scope))
            }
            bumpRevision()
            true
        }
    }

    /**
     * Deletes a managed staged `.pfs` build file for [accountScope] if no currently queued outbox
     * item in [accountScope] still references it. Fails closed if `outbox.enc` cannot be decrypted.
     */
    fun deleteStagedBuildFileIfUnreferenced(
        accountScope: String,
        pfsFilePath: String,
    ): Boolean {
        val scope = sanitizeScope(accountScope)
        if (scope.isEmpty() || pfsFilePath.isBlank()) return false
        return synchronized(lock) {
            val loaded = when (val res = readOutboxEnvelopeLocked(scope)) {
                is OfflineOutboxLoadResult.Ok -> res.items
                OfflineOutboxLoadResult.EncryptionUnavailable -> return@synchronized false
            }
            val freed = deleteManagedBuildFileIfUnreferencedLocked(scope, pfsFilePath, loaded)
            if (freed > 0L) {
                pruneEmptyAccountDirLocked(scope, accountDirLocked(scope))
                true
            } else {
                false
            }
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
            if (itemId in activeSyncClaims) return@synchronized OfflineOutboxResult.Error(OfflineOutboxError.INVALID_TARGET)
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
                enforceGlobalByteCap(protectedScope = scope, protectedItemId = result.value.id)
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
        if (effectiveMaxTotalBytes > 0L || effectiveMaxStagedBuildBytes > 0L) {
            synchronized(lock) {
                enforceGlobalByteCapLocked(protectedScope = null, protectedItemId = null)
            }
        }
        allSucceeded
    }

    /** Deletes all encrypted outbox files, staged builds, legacy builds, and cached IM peers for [accountScope]. */
    fun clearAccount(accountScope: String): Boolean {
        val rawKey = accountScope.trim().ifEmpty { "default" }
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
                val dir = accountDirLocked(scope)
                val deletedLegacyRefs = deleteLegacyFilesReferencedByScopeLocked(scope)
                val deletedFromDisk = if (dir.exists()) dir.deleteRecursively() else false
                val deletedLegacyRaw = deleteLegacyAccountDirLocked(rawKey)
                val deletedLegacySanitized = if (scope != rawKey) deleteLegacyAccountDirLocked(scope) else false
                val deleted = deletedFromDisk || deletedLegacyRefs || deletedLegacyRaw || deletedLegacySanitized || hadInMemoryPeers
                if (deleted) {
                    bumpRevision()
                }
                deleted
            }
        }
    }

    /**
     * Deletes all encrypted outbox directories and staged build archives belonging to accounts on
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
                            val _ = deleteLegacyFilesReferencedByScopeLocked(child.name)
                            val _ = deleteLegacyAccountDirLocked(child.name)
                            if (child.deleteRecursively()) {
                                val _ = clearedDiskScopes.add(child.name)
                            }
                        }
                    }
                }
                for (scope in clearedInMemoryScopes) {
                    val _ = deleteLegacyAccountDirLocked(scope)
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
        replaceExistingItemId: String? = null,
    ): OfflineOutboxResult<OfflineOutboxItem> = synchronized(lock) {
        val loaded = when (val res = readOutboxEnvelopeLocked(scope)) {
            is OfflineOutboxLoadResult.Ok -> res.items

            OfflineOutboxLoadResult.EncryptionUnavailable ->
                return@synchronized OfflineOutboxResult.Error(OfflineOutboxError.ENCRYPTION_UNAVAILABLE)
        }
        val wouldReplaceBusyItem = loaded.any { item ->
            val replacesOutfit = replaceExistingReplaceOutfit && (item.payload as? OfflineOutboxPayload.DeferredOutfitEquip)?.replace == true
            val replacesBuild = replaceExistingItemId != null &&
                item.id == replaceExistingItemId &&
                item.payload is OfflineOutboxPayload.DeferredStudioBuildSync
            isBusyForSync(item) && (replacesOutfit || replacesBuild)
        }
        if (wouldReplaceBusyItem) return@synchronized OfflineOutboxResult.Error(OfflineOutboxError.INVALID_TARGET)
        val replacedBuildItems = ArrayList<OfflineOutboxPayload.DeferredStudioBuildSync>()
        val baseList = loaded.filterNot { item ->
            val payloadItem = item.payload
            val dropOutfit = replaceExistingReplaceOutfit &&
                payloadItem is OfflineOutboxPayload.DeferredOutfitEquip &&
                payloadItem.replace
            val dropBuild = replaceExistingItemId != null &&
                item.id == replaceExistingItemId &&
                payloadItem is OfflineOutboxPayload.DeferredStudioBuildSync
            if (dropBuild) {
                val _ = replacedBuildItems.add(payloadItem)
            }
            dropOutfit || dropBuild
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
        for (replaced in replacedBuildItems) {
            val _ = deleteManagedBuildFileIfUnreferencedLocked(scope, replaced.pfsFilePath, updated)
        }
        bumpRevision()
        OfflineOutboxResult.Ok(newItem)
    }.also { result ->
        if (result is OfflineOutboxResult.Ok) {
            enforceGlobalByteCap(protectedScope = scope, protectedItemId = result.value.id)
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
            if (isBusyForSync(existing)) return@synchronized OfflineOutboxResult.Error(OfflineOutboxError.INVALID_TARGET)
            val nextPayload = when (val res = transform(existing)) {
                is OfflineOutboxResult.Ok -> res.value
                is OfflineOutboxResult.Error -> return@synchronized res
            }
            val updatedItem = existing.copy(
                updatedAtMs = clockMs(),
                status = OfflineOutboxItemStatus.PENDING,
                lastError = null,
                lastErrorCode = null,
                lastQuotedUploadFeeLinden = null,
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

    private sealed interface EncryptResult {
        data class Ok(
            val ciphertext: ByteArray,
            val aliasWasReset: Boolean,
            val activeKey: SecretKey,
        ) : EncryptResult

        data object Failed : EncryptResult
    }

    private sealed interface DecryptResult {
        data class Ok(val plaintext: ByteArray) : DecryptResult

        data class AliasReset(val activeKey: SecretKey) : DecryptResult

        data object Failed : DecryptResult
    }

    private fun readOutboxEnvelopeLocked(scope: String): OfflineOutboxLoadResult {
        val file = outboxFileLocked(scope)
        if (!file.isFile) return OfflineOutboxLoadResult.Ok(emptyList())
        val ciphertext = runCatching { file.readBytes() }.getOrNull() ?: return OfflineOutboxLoadResult.EncryptionUnavailable
        if (ciphertext.isEmpty()) return OfflineOutboxLoadResult.Ok(emptyList())
        val plaintext = when (val res = decryptBytesWithRecovery(ciphertext)) {
            is DecryptResult.Ok -> res.plaintext

            is DecryptResult.AliasReset -> {
                clearUnreadableEnvelopesAfterAliasReset(res.activeKey, holdsLock = true)
                return OfflineOutboxLoadResult.Ok(emptyList())
            }

            DecryptResult.Failed -> return OfflineOutboxLoadResult.EncryptionUnavailable
        }
        val decoded = runCatching {
            decodeOutboxItems(String(plaintext, Charsets.UTF_8))
        }.getOrNull() ?: return OfflineOutboxLoadResult.EncryptionUnavailable
        return OfflineOutboxLoadResult.Ok(decoded)
    }

    private fun writeOutboxEnvelopeLocked(scope: String, items: List<OfflineOutboxItem>): Boolean {
        val serialized = encodeOutboxItems(items).toByteArray(Charsets.UTF_8)
        val encrypted = when (val res = encryptBytesWithRecovery(serialized)) {
            is EncryptResult.Ok -> {
                if (res.aliasWasReset) {
                    clearUnreadableEnvelopesAfterAliasReset(res.activeKey, holdsLock = true)
                }
                res.ciphertext
            }

            EncryptResult.Failed -> return false
        }
        return writeEncryptedAtomically(outboxFileLocked(scope), encrypted)
    }

    private fun readPeerEnvelope(scope: String): List<CachedImPeer>? {
        val file = peerFileLocked(scope)
        if (!file.isFile) return emptyList()
        val ciphertext = runCatching { file.readBytes() }.getOrNull() ?: return null
        if (ciphertext.isEmpty()) return emptyList()
        val plaintext = when (val res = decryptBytesWithRecovery(ciphertext)) {
            is DecryptResult.Ok -> res.plaintext

            is DecryptResult.AliasReset -> {
                clearUnreadableEnvelopesAfterAliasReset(res.activeKey, holdsLock = false)
                return emptyList()
            }

            DecryptResult.Failed -> return null
        }
        return runCatching {
            decodePeers(String(plaintext, Charsets.UTF_8))
        }.getOrNull()
    }

    private fun writePeerEnvelope(scope: String, peers: List<CachedImPeer>): Boolean {
        val serialized = encodePeers(peers).toByteArray(Charsets.UTF_8)
        val encrypted = when (val res = encryptBytesWithRecovery(serialized)) {
            is EncryptResult.Ok -> {
                if (res.aliasWasReset) {
                    clearUnreadableEnvelopesAfterAliasReset(res.activeKey, holdsLock = false)
                }
                res.ciphertext
            }

            EncryptResult.Failed -> return false
        }
        return peerFileWriter(peerFileLocked(scope), encrypted)
    }

    private fun encryptBytesWithRecovery(plaintext: ByteArray): EncryptResult {
        val loadResult = try {
            keyManager.getOrCreateKey()
        } catch (_: Exception) {
            keyManager.evictCachedKey()
            return EncryptResult.Failed
        }
        var activeKey = loadResult.key
        var aliasWasReset = loadResult.aliasWasReset
        var canRetryAfterReset = !aliasWasReset && keyManager.supportsAliasReset
        repeat(2) {
            try {
                val cipher = Cipher.getInstance(TRANSFORMATION)
                cipher.init(Cipher.ENCRYPT_MODE, activeKey)
                val iv = cipher.iv
                if (iv == null || iv.size != IV_LENGTH_BYTES) {
                    keyManager.evictCachedKey()
                    return EncryptResult.Failed
                }
                val encrypted = cipher.doFinal(plaintext)
                val combined = ByteArray(IV_LENGTH_BYTES + encrypted.size).apply {
                    System.arraycopy(iv, 0, this, 0, IV_LENGTH_BYTES)
                    System.arraycopy(encrypted, 0, this, IV_LENGTH_BYTES, encrypted.size)
                }
                return EncryptResult.Ok(
                    ciphertext = combined,
                    aliasWasReset = aliasWasReset,
                    activeKey = activeKey,
                )
            } catch (e: Exception) {
                if (canRetryAfterReset &&
                    AndroidKeyStoreKeyManager.isPermanentKeyFailure(e, isKeyInitialization = true)
                ) {
                    canRetryAfterReset = false
                    val regenerated = keyManager.resetAndRegenerateKey(activeKey)
                    if (regenerated != null) {
                        activeKey = regenerated
                        aliasWasReset = true
                        return@repeat
                    }
                }
                keyManager.evictCachedKey()
                return EncryptResult.Failed
            }
        }
        return EncryptResult.Failed
    }

    private fun decryptBytesWithRecovery(blob: ByteArray): DecryptResult {
        if (blob.size <= IV_LENGTH_BYTES) return DecryptResult.Failed
        val loadResult = try {
            keyManager.getOrCreateKey()
        } catch (_: Exception) {
            keyManager.evictCachedKey()
            return DecryptResult.Failed
        }
        if (loadResult.aliasWasReset) {
            return DecryptResult.AliasReset(loadResult.key)
        }
        val cipher = try {
            Cipher.getInstance(TRANSFORMATION).apply {
                init(
                    Cipher.DECRYPT_MODE,
                    loadResult.key,
                    GCMParameterSpec(GCM_TAG_BITS, blob, 0, IV_LENGTH_BYTES),
                )
            }
        } catch (e: Exception) {
            if (AndroidKeyStoreKeyManager.isPermanentKeyFailure(e, isKeyInitialization = true)) {
                val regenerated = keyManager.resetAndRegenerateKey(loadResult.key)
                if (regenerated != null) {
                    return DecryptResult.AliasReset(regenerated)
                }
            }
            keyManager.evictCachedKey()
            return DecryptResult.Failed
        }
        return try {
            DecryptResult.Ok(cipher.doFinal(blob, IV_LENGTH_BYTES, blob.size - IV_LENGTH_BYTES))
        } catch (e: Exception) {
            if (AndroidKeyStoreKeyManager.isPermanentKeyFailure(e, isKeyInitialization = false)) {
                val regenerated = keyManager.resetAndRegenerateKey(loadResult.key)
                if (regenerated != null) {
                    return DecryptResult.AliasReset(regenerated)
                }
            }
            keyManager.evictCachedKey()
            DecryptResult.Failed
        }
    }

    private fun clearUnreadableEnvelopesAfterAliasReset(
        activeKey: SecretKey,
        holdsLock: Boolean,
    ) {
        val clearAction = {
            var deletedAnyOutbox = false
            if (rootDir.isDirectory) {
                rootDir.listFiles()?.forEach { dir ->
                    if (!dir.isDirectory) return@forEach
                    val outboxFile = File(dir, OUTBOX_FILE_NAME)
                    if (outboxFile.isFile && !canDecryptEnvelopeWithKey(activeKey, outboxFile)) {
                        if (outboxFile.delete()) {
                            deletedAnyOutbox = true
                        }
                    }
                    val peersFile = File(dir, PEERS_FILE_NAME)
                    if (peersFile.isFile && !canDecryptEnvelopeWithKey(activeKey, peersFile)) {
                        val _ = peersFile.delete()
                    }
                }
            }
            if (deletedAnyOutbox) {
                bumpRevision()
            }
        }
        if (holdsLock) {
            clearAction()
        } else {
            synchronized(lock) {
                clearAction()
            }
        }
    }

    private fun canDecryptEnvelopeWithKey(key: SecretKey, file: File): Boolean {
        val blob = runCatching { file.readBytes() }.getOrNull() ?: return false
        if (blob.isEmpty()) return true
        if (blob.size <= IV_LENGTH_BYTES) return false
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(
                Cipher.DECRYPT_MODE,
                key,
                GCMParameterSpec(GCM_TAG_BITS, blob, 0, IV_LENGTH_BYTES),
            )
            val _ = cipher.doFinal(blob, IV_LENGTH_BYTES, blob.size - IV_LENGTH_BYTES)
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun accountEnvelopeBytesLocked(dir: File): Long {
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

    private fun accountStagedBuildBytesLocked(dir: File): Long {
        val buildsDir = File(dir, BUILDS_DIR_NAME)
        if (!buildsDir.isDirectory) return 0L
        var total = 0L
        buildsDir.listFiles()?.forEach { file ->
            if (file.isFile) {
                total += file.length().coerceAtLeast(0L)
            }
        }
        return total
    }

    private fun accountDirBytesLocked(dir: File): Long = accountEnvelopeBytesLocked(dir) + accountStagedBuildBytesLocked(dir)

    private fun totalEnvelopeBytesOnDiskLocked(): Long {
        if (!rootDir.isDirectory) return 0L
        return rootDir.listFiles()?.filter { it.isDirectory }?.sumOf(::accountEnvelopeBytesLocked) ?: 0L
    }

    private fun totalStagedBuildBytesOnDiskLocked(): Long {
        if (!rootDir.isDirectory) return 0L
        return rootDir.listFiles()?.filter { it.isDirectory }?.sumOf(::accountStagedBuildBytesLocked) ?: 0L
    }

    private fun totalBytesOnDiskLocked(): Long {
        if (!rootDir.isDirectory) return 0L
        return rootDir.listFiles()?.filter { it.isDirectory }?.sumOf(::accountDirBytesLocked) ?: 0L
    }

    private fun enforceGlobalByteCap(protectedScope: String?, protectedItemId: String? = null) {
        if (effectiveMaxTotalBytes <= 0L && effectiveMaxStagedBuildBytes <= 0L) return
        synchronized(peerIoLock) {
            synchronized(lock) {
                enforceGlobalByteCapLocked(protectedScope = protectedScope, protectedItemId = protectedItemId)
            }
        }
    }

    private fun enforceGlobalByteCapLocked(protectedScope: String?, protectedItemId: String? = null) {
        val nowMs = clockMs()
        val envelopeBudget = effectiveMaxTotalBytes
        if (envelopeBudget > 0L) {
            val envelopeOverflow = totalEnvelopeBytesOnDiskLocked() - envelopeBudget
            if (envelopeOverflow > 0L) {
                val _ = reclaimEnvelopeBytesLocked(
                    bytesToFree = envelopeOverflow,
                    nowMs = nowMs,
                    protectedScope = protectedScope,
                )
            }
        }
        val stagedBuildBudget = effectiveMaxStagedBuildBytes
        if (stagedBuildBudget > 0L) {
            val stagedOverflow = totalStagedBuildBytesOnDiskLocked() - stagedBuildBudget
            if (stagedOverflow > 0L) {
                val _ = reclaimStagedBuildBytesLocked(
                    bytesToFree = stagedOverflow,
                    nowMs = nowMs,
                    protectedItemId = protectedItemId,
                )
            }
        }
    }

    private fun reclaimBytesLocked(
        bytesToFree: Long,
        nowMs: Long,
        protectedScope: String?,
    ): PurgeResult {
        if (bytesToFree <= 0L) return PurgeResult()
        var filesRemoved = 0
        var bytesFreed = 0L

        // Phase 0: Sweep unreferenced orphan staged .pfs / .tmp files first.
        val orphanResult = sweepOrphanedStagedBuildsLocked(bytesToFree = bytesToFree)
        filesRemoved += orphanResult.filesRemoved
        bytesFreed += orphanResult.bytesFreed
        if (bytesFreed >= bytesToFree) {
            return PurgeResult(filesRemoved = filesRemoved, bytesFreed = bytesFreed)
        }

        val envelopeResult = reclaimEnvelopeBytesLocked(
            bytesToFree = bytesToFree - bytesFreed,
            nowMs = nowMs,
            protectedScope = protectedScope,
        )
        filesRemoved += envelopeResult.filesRemoved
        bytesFreed += envelopeResult.bytesFreed
        return PurgeResult(filesRemoved = filesRemoved, bytesFreed = bytesFreed)
    }

    private fun reclaimEnvelopeBytesLocked(
        bytesToFree: Long,
        nowMs: Long,
        protectedScope: String?,
    ): PurgeResult {
        if (bytesToFree <= 0L || !rootDir.isDirectory) return PurgeResult()
        var filesRemoved = 0
        var bytesFreed = 0L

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
            onlyStudioBuilds = false,
            nowMs = nowMs,
            protectedScope = null,
            protectedItemId = null,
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
            onlyStudioBuilds = false,
            nowMs = nowMs,
            protectedScope = protectedScope,
            protectedItemId = null,
        )
        filesRemoved += freshResult.filesRemoved
        bytesFreed += freshResult.bytesFreed
        return PurgeResult(filesRemoved = filesRemoved, bytesFreed = bytesFreed)
    }

    private fun reclaimStagedBuildBytesLocked(
        bytesToFree: Long,
        nowMs: Long,
        protectedItemId: String?,
    ): PurgeResult {
        if (bytesToFree <= 0L) return PurgeResult()
        var filesRemoved = 0
        var bytesFreed = 0L

        val orphanResult = sweepOrphanedStagedBuildsLocked(bytesToFree = bytesToFree)
        filesRemoved += orphanResult.filesRemoved
        bytesFreed += orphanResult.bytesFreed
        if (bytesFreed >= bytesToFree) {
            return PurgeResult(filesRemoved = filesRemoved, bytesFreed = bytesFreed)
        }

        val staleBuilds = reclaimOutboxItemsLocked(
            bytesNeeded = bytesToFree - bytesFreed,
            onlyStale = true,
            onlyStudioBuilds = true,
            nowMs = nowMs,
            protectedScope = null,
            protectedItemId = null,
        )
        filesRemoved += staleBuilds.filesRemoved
        bytesFreed += staleBuilds.bytesFreed
        if (bytesFreed >= bytesToFree) {
            return PurgeResult(filesRemoved = filesRemoved, bytesFreed = bytesFreed)
        }

        val freshBuilds = reclaimOutboxItemsLocked(
            bytesNeeded = bytesToFree - bytesFreed,
            onlyStale = false,
            onlyStudioBuilds = true,
            nowMs = nowMs,
            protectedScope = null,
            protectedItemId = protectedItemId,
        )
        filesRemoved += freshBuilds.filesRemoved
        bytesFreed += freshBuilds.bytesFreed
        return PurgeResult(filesRemoved = filesRemoved, bytesFreed = bytesFreed)
    }

    private fun sweepOrphanedStagedBuildsLocked(bytesToFree: Long): PurgeResult {
        if (bytesToFree <= 0L) return PurgeResult()
        val referencedCanonicalPaths = HashSet<String>()
        val unreadableScopes = HashSet<String>()
        if (rootDir.isDirectory) {
            rootDir.listFiles()?.filter { it.isDirectory }?.forEach { dir ->
                val scope = dir.name
                when (val res = readOutboxEnvelopeLocked(scope)) {
                    is OfflineOutboxLoadResult.Ok -> {
                        for (item in res.items) {
                            val build = item.payload as? OfflineOutboxPayload.DeferredStudioBuildSync ?: continue
                            canonicalPathOrNull(build.pfsFilePath)?.let { path ->
                                val _ = referencedCanonicalPaths.add(path)
                            }
                        }
                    }

                    OfflineOutboxLoadResult.EncryptionUnavailable -> {
                        val _ = unreadableScopes.add(scope)
                    }
                }
            }
        }

        val orphanCandidates = ArrayList<Pair<String?, File>>()
        if (rootDir.isDirectory) {
            rootDir.listFiles()?.filter { it.isDirectory }?.forEach { dir ->
                val scope = dir.name
                if (scope in unreadableScopes) return@forEach
                val buildsDir = File(dir, BUILDS_DIR_NAME)
                if (!buildsDir.isDirectory) return@forEach
                buildsDir.listFiles()?.forEach { file ->
                    if (!file.isFile) return@forEach
                    val canonical = runCatching { file.canonicalPath }.getOrNull() ?: return@forEach
                    if (canonical !in referencedCanonicalPaths) {
                        val _ = orphanCandidates.add(scope to file)
                    }
                }
            }
        }

        // Only sweep legacy offline_outbox_builds/ when every account envelope was readable so
        // an unreadable outbox.enc never loses a referenced legacy build archive.
        val legacyDir = legacyBuildsDir
        if (unreadableScopes.isEmpty() && legacyDir != null && legacyDir.isDirectory) {
            legacyDir.listFiles()?.forEach { child ->
                if (child.isDirectory) {
                    child.listFiles()?.forEach { file ->
                        if (!file.isFile) return@forEach
                        val canonical = runCatching { file.canonicalPath }.getOrNull() ?: return@forEach
                        if (canonical !in referencedCanonicalPaths) {
                            val _ = orphanCandidates.add(null to file)
                        }
                    }
                } else if (child.isFile) {
                    val canonical = runCatching { child.canonicalPath }.getOrNull() ?: return@forEach
                    if (canonical !in referencedCanonicalPaths) {
                        val _ = orphanCandidates.add(null to child)
                    }
                }
            }
        }

        orphanCandidates.sortWith(
            compareBy<Pair<String?, File>> { it.second.lastModified() }.thenBy { it.second.absolutePath },
        )

        var filesRemoved = 0
        var bytesFreed = 0L
        for ((scope, file) in orphanCandidates) {
            if (bytesFreed >= bytesToFree) break
            val size = file.length().coerceAtLeast(0L)
            if (runCatching { file.delete() }.getOrDefault(false)) {
                filesRemoved++
                bytesFreed += size
                if (scope != null) {
                    pruneEmptyBuildsAndAccountDirLocked(scope)
                } else {
                    pruneEmptyLegacyDirLocked(file.parentFile)
                }
            }
        }
        return PurgeResult(filesRemoved = filesRemoved, bytesFreed = bytesFreed)
    }

    private fun reclaimOutboxItemsLocked(
        bytesNeeded: Long,
        onlyStale: Boolean,
        onlyStudioBuilds: Boolean,
        nowMs: Long,
        protectedScope: String?,
        protectedItemId: String?,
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
                if (isBusyForSync(item)) continue
                if (protectedItemId != null && item.id == protectedItemId) continue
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
                runCatching { outboxFile.delete() }.getOrDefault(false)
            } else {
                writeOutboxEnvelopeLocked(scope, list)
            }
            if (!persisted) {
                list.add(idx, item)
                continue
            }
            anyMutated = true
            val buildPayload = item.payload as? OfflineOutboxPayload.DeferredStudioBuildSync
            val buildBytesFreed = if (buildPayload != null) {
                deleteManagedBuildFileIfUnreferencedLocked(scope, buildPayload.pfsFilePath, list)
            } else {
                0L
            }
            if (list.isEmpty()) {
                pruneEmptyAccountDirLocked(scope, outboxFile.parentFile)
            }
            val afterBytes = if (outboxFile.isFile) outboxFile.length().coerceAtLeast(0L) else 0L
            val envelopeFreed = (beforeBytes - afterBytes).coerceAtLeast(0L)
            if (onlyStudioBuilds) {
                if (buildBytesFreed > 0L) {
                    bytesFreed += buildBytesFreed
                    filesRemoved++
                }
            } else {
                val totalFreed = envelopeFreed + buildBytesFreed
                if (totalFreed > 0L) {
                    bytesFreed += totalFreed
                    if (envelopeFreed > 0L) filesRemoved++
                    if (buildBytesFreed > 0L) filesRemoved++
                }
            }
        }
        if (anyMutated) {
            bumpRevision()
        }
        return PurgeResult(filesRemoved = filesRemoved, bytesFreed = bytesFreed)
    }

    private fun accountDirLocked(scope: String): File = File(rootDir, scope)

    private fun buildsDirLocked(scope: String): File = File(accountDirLocked(scope), BUILDS_DIR_NAME)

    private fun outboxFileLocked(scope: String): File = File(accountDirLocked(scope), OUTBOX_FILE_NAME)

    private fun peerFileLocked(scope: String): File = File(accountDirLocked(scope), PEERS_FILE_NAME)

    private fun deleteManagedBuildFileIfUnreferencedLocked(
        scope: String,
        pfsFilePath: String,
        remainingItemsInScope: List<OfflineOutboxItem>,
    ): Long {
        val trimmed = pfsFilePath.trim()
        if (trimmed.isEmpty()) return 0L
        val candidate = File(trimmed)
        if (!candidate.isFile) return 0L
        val candidateCanonical = runCatching { candidate.canonicalFile }.getOrNull() ?: return 0L
        val inManagedBuilds = isPathInsideDir(candidateCanonical, buildsDirLocked(scope))
        val inLegacyBuilds = legacyBuildsDir?.let { isPathInsideDir(candidateCanonical, it) } == true
        if (!inManagedBuilds && !inLegacyBuilds) return 0L

        val targetPath = candidateCanonical.path
        val stillReferenced = remainingItemsInScope.any { item ->
            val payload = item.payload as? OfflineOutboxPayload.DeferredStudioBuildSync ?: return@any false
            canonicalPathOrNull(payload.pfsFilePath) == targetPath
        }
        if (stillReferenced) return 0L

        val size = candidateCanonical.length().coerceAtLeast(0L)
        if (!runCatching { candidateCanonical.delete() }.getOrDefault(false)) return 0L
        if (inManagedBuilds) {
            pruneEmptyBuildsAndAccountDirLocked(scope)
        } else if (inLegacyBuilds) {
            pruneEmptyLegacyDirLocked(candidateCanonical.parentFile)
        }
        return size
    }

    private fun deleteLegacyFilesReferencedByScopeLocked(scope: String): Boolean {
        val legacyDir = legacyBuildsDir ?: return false
        if (!legacyDir.isDirectory) return false
        val loaded = when (val res = readOutboxEnvelopeLocked(scope)) {
            is OfflineOutboxLoadResult.Ok -> res.items
            OfflineOutboxLoadResult.EncryptionUnavailable -> return false
        }
        var deletedAny = false
        for (item in loaded) {
            val build = item.payload as? OfflineOutboxPayload.DeferredStudioBuildSync ?: continue
            val candidate = File(build.pfsFilePath.trim())
            if (!candidate.isFile) continue
            val candidateCanonical = runCatching { candidate.canonicalFile }.getOrNull() ?: continue
            if (isPathInsideDir(candidateCanonical, legacyDir)) {
                if (runCatching { candidateCanonical.delete() }.getOrDefault(false)) {
                    deletedAny = true
                    pruneEmptyLegacyDirLocked(candidateCanonical.parentFile)
                }
            }
        }
        return deletedAny
    }

    private fun deleteLegacyAccountDirLocked(accountKey: String): Boolean {
        val legacyDir = legacyBuildsDir ?: return false
        if (!legacyDir.isDirectory) return false
        val hashDir = File(legacyDir, legacyAccountDirName(accountKey))
        if (!hashDir.exists()) return false
        val deleted = hashDir.deleteRecursively()
        if (deleted) {
            pruneEmptyLegacyDirLocked(legacyDir)
        }
        return deleted
    }

    private fun pruneEmptyBuildsAndAccountDirLocked(scope: String) {
        val buildsDir = buildsDirLocked(scope)
        if (buildsDir.isDirectory) {
            val children = buildsDir.listFiles()
            if (children != null && children.isEmpty()) {
                val _ = buildsDir.delete()
            }
        }
        pruneEmptyAccountDirLocked(scope, accountDirLocked(scope))
    }

    private fun pruneEmptyLegacyDirLocked(dir: File?) {
        val legacyDir = legacyBuildsDir ?: return
        if (dir == null || !dir.isDirectory) return
        val legacyCanonical = runCatching { legacyDir.canonicalFile }.getOrNull() ?: return
        val dirCanonical = runCatching { dir.canonicalFile }.getOrNull() ?: return
        if (dirCanonical != legacyCanonical && isPathInsideDir(dirCanonical, legacyCanonical)) {
            val children = dirCanonical.listFiles()
            if (children != null && children.isEmpty()) {
                val _ = dirCanonical.delete()
            }
        }
        val rootChildren = legacyCanonical.listFiles()
        if (rootChildren != null && rootChildren.isEmpty()) {
            val _ = legacyCanonical.delete()
        }
    }

    private fun pruneEmptyAccountDirLocked(scope: String, dir: File?) {
        if (dir == null || dir == rootDir || !dir.isDirectory) return
        val buildsDir = File(dir, BUILDS_DIR_NAME)
        if (buildsDir.isDirectory) {
            val buildChildren = buildsDir.listFiles()
            if (buildChildren != null && buildChildren.isEmpty()) {
                val _ = buildsDir.delete()
            }
        }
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
        const val DEFAULT_MAX_STAGED_BUILD_BYTES: Long = 128L * 1024L * 1024L
        const val STALE_ITEM_AGE_MS = 24L * 60L * 60L * 1000L
        const val MAX_NOTECARD_TITLE_CHARS = 63
        const val MAX_NOTECARD_DESC_CHARS = 127
        const val DEFAULT_PEER_FLUSH_DELAY_MS = 1_000L

        const val BUILDS_DIR_NAME = "builds"
        const val LEGACY_BUILDS_DIR_NAME = "offline_outbox_builds"

        private const val OUTBOX_FILE_NAME = "outbox.enc"
        private const val PEERS_FILE_NAME = "peers.enc"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val IV_LENGTH_BYTES = 12
        private const val GCM_TAG_BITS = 128
        private val SAFE_BUILD_SEGMENT_REGEX = Regex("[^A-Za-z0-9._-]")

        fun stageStudioBuildInRoot(
            rootDir: File,
            accountScope: String,
            projectId: String,
            enqueueId: String = UUID.randomUUID().toString(),
            writeArchive: (FileOutputStream) -> Unit,
        ): File {
            val scope = sanitizeScope(accountScope)
            val buildsDir = File(File(rootDir, scope), BUILDS_DIR_NAME)
            if (!buildsDir.exists() && !buildsDir.mkdirs() && !buildsDir.isDirectory) {
                throw IllegalStateException("Unable to create offline outbox builds directory '${buildsDir.absolutePath}'")
            }
            val safeProjectId = projectId
                .trim()
                .replace(SAFE_BUILD_SEGMENT_REGEX, "_")
                .take(48)
                .ifBlank { "studio_build" }
            val safeEnqueueId = enqueueId
                .trim()
                .replace(SAFE_BUILD_SEGMENT_REGEX, "_")
                .take(64)
                .ifBlank { UUID.randomUUID().toString() }
            val target = File(buildsDir, "${safeProjectId}_$safeEnqueueId.pfs")
            val temp = File(buildsDir, "${target.name}.tmp")
            try {
                FileOutputStream(temp).use { out ->
                    writeArchive(out)
                    out.flush()
                    out.fd.sync()
                }
                try {
                    val _ = Files.move(
                        temp.toPath(),
                        target.toPath(),
                        StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE,
                    )
                } catch (_: AtomicMoveNotSupportedException) {
                    val _ = Files.move(
                        temp.toPath(),
                        target.toPath(),
                        StandardCopyOption.REPLACE_EXISTING,
                    )
                }
            } catch (e: Exception) {
                val _ = runCatching { temp.delete() }
                throw e
            }
            return target
        }

        internal fun legacyAccountDirName(accountScope: String): String {
            val accountKey = accountScope.trim().ifEmpty { "default" }
            return MessageDigest.getInstance("SHA-256")
                .digest(accountKey.toByteArray(Charsets.UTF_8))
                .joinToString(separator = "") { byte -> "%02x".format(Locale.ROOT, byte) }
        }

        private fun canonicalPathOrNull(path: String): String? {
            val trimmed = path.trim()
            if (trimmed.isEmpty()) return null
            return runCatching { File(trimmed).canonicalPath }.getOrNull()
        }

        private fun isPathInsideDir(candidateCanonical: File, container: File): Boolean {
            val containerCanonical = runCatching { container.canonicalFile }.getOrNull() ?: return false
            val containerPath = containerCanonical.toPath()
            val candidatePath = candidateCanonical.toPath()
            return candidatePath != containerPath && candidatePath.startsWith(containerPath)
        }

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
            val lastQuotedUploadFeeLinden: Int? = null,
            val conflictResolution: String? = null,
            val manifestProvenanceToken: String? = null,
            val allowInPlaceUpdates: Boolean? = null,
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
                        lastQuotedUploadFeeLinden = item.lastQuotedUploadFeeLinden?.takeIf { it > 0 },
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
                        manifestProvenanceToken = payload.manifestProvenanceToken,
                        allowInPlaceUpdates = payload.allowInPlaceUpdates,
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
                            manifestProvenanceToken = dto.manifestProvenanceToken?.trim()?.takeIf { it.isNotEmpty() },
                            allowInPlaceUpdates = dto.allowInPlaceUpdates ?: false,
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
                    lastQuotedUploadFeeLinden = dto.lastQuotedUploadFeeLinden?.takeIf { it > 0 },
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

        private val DEFAULT_KEY_PROVIDER: (String) -> SecretKey = ::loadOrCreateAndroidKeyStoreKey

        fun loadOrCreateAndroidKeyStoreKey(alias: String): SecretKey = AndroidKeyStoreKeyManager.loadOrCreateDefaultKey(alias)
    }
}
