package app.linkpoint.viewer.data

import android.content.SharedPreferences
import androidx.core.content.edit
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.cache.PurgeResult
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.util.Locale

/**
 * Heavy per-account and per-grid blob families moved out of `linkpoint` [SharedPreferences]
 * into lazy, atomic per-scope files.
 */
enum class PrefsBlobNamespace(
    val fileName: String,
    val legacyPrefix: String,
    val backupCategory: SettingsCategory?,
    val isAccountScoped: Boolean,
    val isMuteList: Boolean = false,
) {
    MUTE_LIST(
        fileName = "mute_list.json",
        legacyPrefix = "mute_raw_",
        backupCategory = null,
        isAccountScoped = false,
        isMuteList = true,
    ),
    ASSET_BLACKLIST(
        fileName = "asset_blacklist_v1.json",
        legacyPrefix = "asset_blacklist_v1_",
        backupCategory = SettingsCategory.SOCIAL_AO,
        isAccountScoped = true,
    ),
    SAFETY_WATCHLIST(
        fileName = "safety_watchlist_v1.json",
        legacyPrefix = "safety_watchlist_v1_",
        backupCategory = SettingsCategory.SOCIAL_AO,
        isAccountScoped = true,
    ),
    CONTACT_SETS(
        fileName = "contact_sets_v1.json",
        legacyPrefix = Prefs.KEY_CONTACT_SETS_V1_PREFIX,
        backupCategory = SettingsCategory.SOCIAL_AO,
        isAccountScoped = true,
    ),
    CONTACTS(
        fileName = "contacts_v2.json",
        legacyPrefix = Prefs.KEY_CONTACTS_V2_PREFIX,
        backupCategory = SettingsCategory.SOCIAL_AO,
        isAccountScoped = false,
    ),
    PARCEL_VENUE_PROFILES(
        fileName = "parcel_venue_profiles_v1.json",
        legacyPrefix = Prefs.KEY_PARCEL_VENUE_PROFILES_V1_PREFIX,
        backupCategory = SettingsCategory.GRIDS_NAVIGATION,
        isAccountScoped = false,
    ),
    CHAT_AUTO_REPLACE_LISTS(
        fileName = "chat_auto_replace_lists_v1.xml",
        legacyPrefix = Prefs.KEY_CHAT_AUTO_REPLACE_LISTS_XML_V1_PREFIX,
        backupCategory = SettingsCategory.CONTROLS_AUDIO,
        isAccountScoped = true,
    ),
    ;

    companion object {
        val BACKUP_ALLOWLISTED: List<PrefsBlobNamespace> = entries.filter { it.backupCategory != null }

        fun fromBackupKey(key: String): Pair<PrefsBlobNamespace, String>? {
            for (namespace in BACKUP_ALLOWLISTED) {
                if (key.startsWith(namespace.legacyPrefix) && key.length > namespace.legacyPrefix.length) {
                    return namespace to key.substring(namespace.legacyPrefix.length)
                }
            }
            return null
        }

        fun forBackupCategories(categories: Set<SettingsCategory>): Set<PrefsBlobNamespace> = BACKUP_ALLOWLISTED
            .filter { it.backupCategory in categories }
            .toSet()
    }
}

@Serializable
internal data class CachedMuteListPayload(
    val raw: String,
    val crc: Long,
) {
    companion object {
        private val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

        fun encode(raw: String, crc: Long): String = json.encodeToString(
            serializer(),
            CachedMuteListPayload(raw = raw, crc = crc and 0xFFFFFFFFL),
        )

        fun decode(payload: String): CachedMuteListPayload? = runCatching {
            val decoded = json.decodeFromString(serializer(), payload)
            decoded.copy(crc = decoded.crc and 0xFFFFFFFFL)
        }.getOrNull()
    }
}

/**
 * Pluggable scoped blob storage backend used by [Prefs] to keep large account and grid payloads
 * out of `linkpoint.xml` while preserving pure-JVM [SharedPreferences]-only testability.
 */
interface PrefsBlobStore {
    /** True when payloads are persisted in dedicated files rather than `linkpoint` [SharedPreferences]. */
    val isFileBacked: Boolean

    fun read(namespace: PrefsBlobNamespace, scopeKey: String): String?

    fun hasEntry(namespace: PrefsBlobNamespace, scopeKey: String): Boolean

    fun write(
        namespace: PrefsBlobNamespace,
        scopeKey: String,
        payload: String,
        populateCache: Boolean = true,
    ): Boolean

    fun delete(namespace: PrefsBlobNamespace, scopeKey: String): Boolean

    fun listEntries(namespace: PrefsBlobNamespace): Map<String, String>

    fun deleteByGridScopes(
        gridScopes: Set<String>,
        namespaces: Set<PrefsBlobNamespace> = PrefsBlobNamespace.entries.toSet(),
    ): Int

    fun deleteAll(namespaces: Set<PrefsBlobNamespace>): Int

    fun evictMemoryCache()

    fun cachedEntryCount(): Int

    /** Per-grid bytes on disk for ephemeral [PrefsBlobNamespace.MUTE_LIST] caches. */
    fun perGridMuteListBytesOnDisk(): Map<String, Long>

    /** Per-grid bytes on disk for preserved user-authored blob families (`grids/` and canonical `accounts/`). */
    fun perGridUserBlobBytesOnDisk(): Map<String, Long>

    /** Shared legacy bytes on disk under `legacy_accounts/` for non-canonical account scopes. */
    fun sharedLegacyUserBlobBytesOnDisk(): Long

    /**
     * Reclaims oldest-modified [PrefsBlobNamespace.MUTE_LIST] files up to [bytesToFree],
     * pruning empty parent directories up to the store root while leaving user-authored blobs untouched.
     */
    fun reclaimMuteListBytes(bytesToFree: Long): PurgeResult

    /**
     * Tier 4 emergency reclamation freeing at least [bytesToFree] bytes of user-authored blobs
     * (`accounts/`, `legacy_accounts/`, `grids/`) while never touching `mutes/`. Evicts inactive
     * scopes first, protects [activeAccountScope] and [activeGridKey] until inactive scopes are
     * exhausted, and invalidates deleted entries from the in-memory cache.
     */
    fun reclaimUserBlobBytes(
        bytesToFree: Long,
        activeAccountScope: String? = null,
        activeGridKey: String? = null,
    ): PurgeResult
}

/**
 * Atomic file-backed [PrefsBlobStore] built on [AccountGridStorageHelper] with a small, bounded,
 * evictable in-memory LRU cache.
 *
 * On-disk layout under [rootDir]:
 * - `mutes/<gridScope>/<agentId>.json`
 * - `grids/<gridScope>/<family>.json`
 * - `accounts/<gridScope>/<accountHash>/<family>.json` (canonical account scopes)
 * - `legacy_accounts/<safeScope>/<family>.json` (non-canonical legacy account scopes)
 */
class FileBackedPrefsBlobStore(
    val rootDir: File,
    private val maxCacheEntries: Int = DEFAULT_MAX_CACHE_ENTRIES,
    maxUserBlobBytes: Long = DEFAULT_MAX_USER_BLOB_BYTES,
) : PrefsBlobStore {

    override val isFileBacked: Boolean = true

    @Volatile
    private var effectiveMaxUserBlobBytes: Long = maxUserBlobBytes.coerceAtLeast(0L)

    val maxUserBlobBytes: Long get() = effectiveMaxUserBlobBytes

    private data class CacheKey(
        val namespace: PrefsBlobNamespace,
        val scopeKey: String,
    )

    private val lock = Any()
    private val cache = object : LinkedHashMap<CacheKey, String>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<CacheKey, String>?): Boolean = size > maxCacheEntries.coerceAtLeast(1)
    }

    private val mutesRoot: File get() = File(rootDir, DIR_MUTES)
    private val gridsRoot: File get() = File(rootDir, DIR_GRIDS)
    private val accountsRoot: File get() = File(rootDir, DIR_ACCOUNTS)
    private val legacyAccountsRoot: File get() = File(rootDir, DIR_LEGACY_ACCOUNTS)

    override fun read(namespace: PrefsBlobNamespace, scopeKey: String): String? {
        val normalizedScope = normalizeScope(namespace, scopeKey) ?: return null
        val key = CacheKey(namespace, normalizedScope)
        synchronized(lock) {
            cache[key]?.let { return it }
            val file = resolveFile(namespace, normalizedScope) ?: return null
            if (!file.isFile) return null
            val payload = runCatching { file.readText(Charsets.UTF_8) }.getOrNull() ?: return null
            cache[key] = payload
            return payload
        }
    }

    override fun hasEntry(namespace: PrefsBlobNamespace, scopeKey: String): Boolean {
        val normalizedScope = normalizeScope(namespace, scopeKey) ?: return false
        synchronized(lock) {
            if (cache.containsKey(CacheKey(namespace, normalizedScope))) return true
            val file = resolveFile(namespace, normalizedScope) ?: return false
            return file.isFile
        }
    }

    override fun write(
        namespace: PrefsBlobNamespace,
        scopeKey: String,
        payload: String,
        populateCache: Boolean,
    ): Boolean {
        val normalizedScope = normalizeScope(namespace, scopeKey) ?: return false
        val target = resolveFile(namespace, normalizedScope) ?: return false
        synchronized(lock) {
            val wrote = AccountGridStorageHelper.writeAtomically(
                target = target,
                bytes = payload.toByteArray(Charsets.UTF_8),
                fallbackToDirectWrite = false,
            )
            if (!wrote) return false
            val key = CacheKey(namespace, normalizedScope)
            if (populateCache) {
                cache[key] = payload
            } else {
                val _ = cache.remove(key)
            }
            if (!namespace.isMuteList && effectiveMaxUserBlobBytes > 0L) {
                enforceUserBlobByteCapLocked(protectedFile = target)
            }
            return true
        }
    }

    override fun delete(namespace: PrefsBlobNamespace, scopeKey: String): Boolean {
        val normalizedScope = normalizeScope(namespace, scopeKey) ?: return false
        synchronized(lock) {
            val _ = cache.remove(CacheKey(namespace, normalizedScope))
            val target = resolveFile(namespace, normalizedScope) ?: return false
            if (!target.exists()) return false
            val deleted = runCatching { target.delete() }.getOrDefault(false)
            if (deleted) {
                AccountGridStorageHelper.pruneEmptyParents(rootDir, target.parentFile)
            }
            return deleted
        }
    }

    override fun listEntries(namespace: PrefsBlobNamespace): Map<String, String> = synchronized(lock) {
        val result = LinkedHashMap<String, String>()
        when {
            namespace.isMuteList -> {
                if (mutesRoot.isDirectory) {
                    for (gridDir in mutesRoot.listFiles().orEmpty()) {
                        if (!gridDir.isDirectory) continue
                        for (file in gridDir.listFiles().orEmpty()) {
                            if (!file.isFile || !file.name.endsWith(".json")) continue
                            val agentId = file.name.removeSuffix(".json")
                            if (agentId.isEmpty()) continue
                            val text = runCatching { file.readText(Charsets.UTF_8) }.getOrNull() ?: continue
                            result["${gridDir.name}_$agentId"] = text
                        }
                    }
                }
            }

            namespace.isAccountScoped -> {
                if (accountsRoot.isDirectory) {
                    for (gridDir in accountsRoot.listFiles().orEmpty()) {
                        if (!gridDir.isDirectory) continue
                        for (accountDir in gridDir.listFiles().orEmpty()) {
                            if (!accountDir.isDirectory) continue
                            val file = File(accountDir, namespace.fileName)
                            if (!file.isFile) continue
                            val text = runCatching { file.readText(Charsets.UTF_8) }.getOrNull() ?: continue
                            result["${gridDir.name}_${accountDir.name}"] = text
                        }
                    }
                }
                if (legacyAccountsRoot.isDirectory) {
                    for (legacyDir in legacyAccountsRoot.listFiles().orEmpty()) {
                        if (!legacyDir.isDirectory) continue
                        val file = File(legacyDir, namespace.fileName)
                        if (!file.isFile) continue
                        val text = runCatching { file.readText(Charsets.UTF_8) }.getOrNull() ?: continue
                        result[legacyDir.name] = text
                    }
                }
            }

            else -> {
                if (gridsRoot.isDirectory) {
                    for (gridDir in gridsRoot.listFiles().orEmpty()) {
                        if (!gridDir.isDirectory) continue
                        val file = File(gridDir, namespace.fileName)
                        if (!file.isFile) continue
                        val text = runCatching { file.readText(Charsets.UTF_8) }.getOrNull() ?: continue
                        result[gridDir.name] = text
                    }
                }
            }
        }
        result
    }

    override fun deleteByGridScopes(
        gridScopes: Set<String>,
        namespaces: Set<PrefsBlobNamespace>,
    ): Int {
        val cleanScopes = gridScopes.mapNotNull { it.trim().takeIf { s -> s.isNotEmpty() } }.toSet()
        if (cleanScopes.isEmpty() || namespaces.isEmpty()) return 0
        val sanitizedScopes = buildSet {
            for (scope in cleanScopes) {
                add(scope)
                add(GridCacheKey.sanitize(scope))
                add(ChatLogStore.sanitizeKey(scope))
            }
        }
        return synchronized(lock) {
            var deletedCount = 0
            // Evict any cached entries belonging to the targeted namespaces & scopes.
            val cacheIter = cache.entries.iterator()
            while (cacheIter.hasNext()) {
                val entry = cacheIter.next()
                if (entry.key.namespace in namespaces && scopeMatchesGridScopes(entry.key.namespace, entry.key.scopeKey, sanitizedScopes)) {
                    cacheIter.remove()
                }
            }
            if (PrefsBlobNamespace.MUTE_LIST in namespaces && mutesRoot.isDirectory) {
                for (scope in sanitizedScopes) {
                    if (AccountGridStorageHelper.clearCanonicalGridDir(mutesRoot, scope, rejectBlank = true)) {
                        deletedCount++
                    }
                }
                AccountGridStorageHelper.pruneEmptyParents(rootDir, mutesRoot)
            }
            val gridNamespaces = namespaces.filter { !it.isAccountScoped && !it.isMuteList }
            if (gridNamespaces.isNotEmpty() && gridsRoot.isDirectory) {
                for (scope in sanitizedScopes) {
                    val safeGrid = GridCacheKey.sanitize(scope)
                    val gridDir = File(gridsRoot, safeGrid)
                    if (!gridDir.isDirectory || gridDir.parentFile != gridsRoot) continue
                    for (ns in gridNamespaces) {
                        val file = File(gridDir, ns.fileName)
                        if (file.isFile && runCatching { file.delete() }.getOrDefault(false)) {
                            deletedCount++
                        }
                    }
                    AccountGridStorageHelper.pruneEmptyParents(rootDir, gridDir)
                }
            }
            val accountNamespaces = namespaces.filter { it.isAccountScoped }
            if (accountNamespaces.isNotEmpty()) {
                if (accountsRoot.isDirectory) {
                    for (scope in sanitizedScopes) {
                        val safeGrid = GridCacheKey.sanitize(scope)
                        val gridDir = File(accountsRoot, safeGrid)
                        if (!gridDir.isDirectory || gridDir.parentFile != accountsRoot) continue
                        for (accountDir in gridDir.listFiles().orEmpty()) {
                            if (!accountDir.isDirectory) continue
                            for (ns in accountNamespaces) {
                                val file = File(accountDir, ns.fileName)
                                if (file.isFile && runCatching { file.delete() }.getOrDefault(false)) {
                                    deletedCount++
                                }
                            }
                            AccountGridStorageHelper.pruneEmptyParents(rootDir, accountDir)
                        }
                        AccountGridStorageHelper.pruneEmptyParents(rootDir, gridDir)
                    }
                }
                if (legacyAccountsRoot.isDirectory) {
                    for (legacyDir in legacyAccountsRoot.listFiles().orEmpty()) {
                        if (!legacyDir.isDirectory) continue
                        val matches = sanitizedScopes.any { scope ->
                            legacyDir.name == scope || legacyDir.name.startsWith("${scope}_")
                        }
                        if (!matches) continue
                        for (ns in accountNamespaces) {
                            val file = File(legacyDir, ns.fileName)
                            if (file.isFile && runCatching { file.delete() }.getOrDefault(false)) {
                                deletedCount++
                            }
                        }
                        AccountGridStorageHelper.pruneEmptyParents(rootDir, legacyDir)
                    }
                }
            }
            deletedCount
        }
    }

    override fun deleteAll(namespaces: Set<PrefsBlobNamespace>): Int {
        if (namespaces.isEmpty()) return 0
        return synchronized(lock) {
            var deletedCount = 0
            val cacheIter = cache.entries.iterator()
            while (cacheIter.hasNext()) {
                if (cacheIter.next().key.namespace in namespaces) {
                    cacheIter.remove()
                }
            }
            if (PrefsBlobNamespace.MUTE_LIST in namespaces && mutesRoot.isDirectory) {
                for (child in mutesRoot.listFiles().orEmpty()) {
                    if (runCatching { child.deleteRecursively() }.getOrDefault(false)) {
                        deletedCount++
                    }
                }
                AccountGridStorageHelper.pruneEmptyParents(rootDir, mutesRoot)
            }
            val gridNamespaces = namespaces.filter { !it.isAccountScoped && !it.isMuteList }
            if (gridNamespaces.isNotEmpty() && gridsRoot.isDirectory) {
                for (gridDir in gridsRoot.listFiles().orEmpty()) {
                    if (!gridDir.isDirectory) continue
                    for (ns in gridNamespaces) {
                        val file = File(gridDir, ns.fileName)
                        if (file.isFile && runCatching { file.delete() }.getOrDefault(false)) {
                            deletedCount++
                        }
                    }
                    AccountGridStorageHelper.pruneEmptyParents(rootDir, gridDir)
                }
            }
            val accountNamespaces = namespaces.filter { it.isAccountScoped }
            if (accountNamespaces.isNotEmpty()) {
                if (accountsRoot.isDirectory) {
                    for (gridDir in accountsRoot.listFiles().orEmpty()) {
                        if (!gridDir.isDirectory) continue
                        for (accountDir in gridDir.listFiles().orEmpty()) {
                            if (!accountDir.isDirectory) continue
                            for (ns in accountNamespaces) {
                                val file = File(accountDir, ns.fileName)
                                if (file.isFile && runCatching { file.delete() }.getOrDefault(false)) {
                                    deletedCount++
                                }
                            }
                            AccountGridStorageHelper.pruneEmptyParents(rootDir, accountDir)
                        }
                        AccountGridStorageHelper.pruneEmptyParents(rootDir, gridDir)
                    }
                }
                if (legacyAccountsRoot.isDirectory) {
                    for (legacyDir in legacyAccountsRoot.listFiles().orEmpty()) {
                        if (!legacyDir.isDirectory) continue
                        for (ns in accountNamespaces) {
                            val file = File(legacyDir, ns.fileName)
                            if (file.isFile && runCatching { file.delete() }.getOrDefault(false)) {
                                deletedCount++
                            }
                        }
                        AccountGridStorageHelper.pruneEmptyParents(rootDir, legacyDir)
                    }
                }
            }
            deletedCount
        }
    }

    override fun evictMemoryCache() {
        synchronized(lock) {
            cache.clear()
        }
    }

    override fun cachedEntryCount(): Int = synchronized(lock) { cache.size }

    override fun perGridMuteListBytesOnDisk(): Map<String, Long> = synchronized(lock) {
        if (!mutesRoot.isDirectory) return emptyMap()
        val byGrid = LinkedHashMap<String, Long>()
        for (gridDir in mutesRoot.listFiles().orEmpty()) {
            if (!gridDir.isDirectory) continue
            val bytes = AccountGridStorageHelper.directoryBytes(gridDir)
            if (bytes > 0L) {
                val gridKey = GridCacheKey.sanitize(gridDir.name)
                byGrid[gridKey] = (byGrid[gridKey] ?: 0L) + bytes
            }
        }
        byGrid
    }

    override fun perGridUserBlobBytesOnDisk(): Map<String, Long> = synchronized(lock) {
        val byGrid = LinkedHashMap<String, Long>()
        if (gridsRoot.isDirectory) {
            for (gridDir in gridsRoot.listFiles().orEmpty()) {
                if (!gridDir.isDirectory) continue
                val bytes = AccountGridStorageHelper.directoryBytes(gridDir)
                if (bytes > 0L) {
                    val gridKey = GridCacheKey.sanitize(gridDir.name)
                    byGrid[gridKey] = (byGrid[gridKey] ?: 0L) + bytes
                }
            }
        }
        if (accountsRoot.isDirectory) {
            for (gridDir in accountsRoot.listFiles().orEmpty()) {
                if (!gridDir.isDirectory) continue
                val bytes = AccountGridStorageHelper.directoryBytes(gridDir)
                if (bytes > 0L) {
                    val gridKey = GridCacheKey.sanitize(gridDir.name)
                    byGrid[gridKey] = (byGrid[gridKey] ?: 0L) + bytes
                }
            }
        }
        byGrid
    }

    override fun sharedLegacyUserBlobBytesOnDisk(): Long = synchronized(lock) {
        if (!legacyAccountsRoot.isDirectory) return 0L
        AccountGridStorageHelper.directoryBytes(legacyAccountsRoot)
    }

    override fun reclaimMuteListBytes(bytesToFree: Long): PurgeResult {
        if (bytesToFree <= 0L) return PurgeResult()
        data class MuteVictim(
            val file: File,
            val gridName: String,
            val bytes: Long,
            val lastModifiedMs: Long,
        )
        return synchronized(lock) {
            if (!mutesRoot.isDirectory) return PurgeResult()
            val victims = ArrayList<MuteVictim>()
            for (gridDir in mutesRoot.listFiles().orEmpty()) {
                if (!gridDir.isDirectory) continue
                for (file in gridDir.listFiles().orEmpty()) {
                    if (!file.isFile) continue
                    victims += MuteVictim(
                        file = file,
                        gridName = gridDir.name,
                        bytes = file.length().coerceAtLeast(0L),
                        lastModifiedMs = file.lastModified(),
                    )
                }
            }
            if (victims.isEmpty()) return PurgeResult()
            victims.sortWith(compareBy<MuteVictim> { it.lastModifiedMs }.thenBy { it.file.absolutePath })
            var freedBytes = 0L
            var filesRemoved = 0
            for (victim in victims) {
                if (freedBytes >= bytesToFree) break
                val deleted = runCatching { victim.file.delete() }.getOrDefault(false)
                if (deleted) {
                    if (victim.file.name.endsWith(".json")) {
                        val agentId = victim.file.name.removeSuffix(".json")
                        if (agentId.isNotEmpty()) {
                            val _ = cache.remove(CacheKey(PrefsBlobNamespace.MUTE_LIST, "${victim.gridName}_$agentId"))
                        }
                    }
                    freedBytes += victim.bytes
                    filesRemoved += 1
                    AccountGridStorageHelper.pruneEmptyParents(rootDir, victim.file.parentFile)
                }
            }
            PurgeResult(filesRemoved = filesRemoved, bytesFreed = freedBytes)
        }
    }

    override fun reclaimUserBlobBytes(
        bytesToFree: Long,
        activeAccountScope: String?,
        activeGridKey: String?,
    ): PurgeResult {
        if (bytesToFree <= 0L) return PurgeResult()
        return synchronized(lock) {
            reclaimUserBlobFilesLocked(
                bytesToFree = bytesToFree,
                activeAccountScope = activeAccountScope,
                activeGridKey = activeGridKey,
                protectedFile = null,
                allowProtectedFallback = true,
            )
        }
    }

    private data class UserBlobVictim(
        val file: File,
        val cacheKey: CacheKey?,
        val bytes: Long,
        val lastModifiedMs: Long,
        val isProtected: Boolean,
    )

    private fun enforceUserBlobByteCapLocked(protectedFile: File) {
        val total = totalUserBlobBytesLocked()
        val excess = total - effectiveMaxUserBlobBytes
        if (excess <= 0L) return
        val _ = reclaimUserBlobFilesLocked(
            bytesToFree = excess,
            activeAccountScope = null,
            activeGridKey = null,
            protectedFile = protectedFile,
            allowProtectedFallback = false,
        )
    }

    private fun totalUserBlobBytesLocked(): Long {
        var total = 0L
        if (gridsRoot.isDirectory) total += AccountGridStorageHelper.directoryBytes(gridsRoot)
        if (accountsRoot.isDirectory) total += AccountGridStorageHelper.directoryBytes(accountsRoot)
        if (legacyAccountsRoot.isDirectory) total += AccountGridStorageHelper.directoryBytes(legacyAccountsRoot)
        return total
    }

    private fun reclaimUserBlobFilesLocked(
        bytesToFree: Long,
        activeAccountScope: String?,
        activeGridKey: String?,
        protectedFile: File?,
        allowProtectedFallback: Boolean,
    ): PurgeResult {
        if (bytesToFree <= 0L) return PurgeResult()
        val namespaceByFileName = PrefsBlobNamespace.entries
            .filter { !it.isMuteList }
            .associateBy { it.fileName }
        val protectedCanonicalFile = protectedFile?.let { runCatching { it.canonicalFile }.getOrElse { _ -> it.absoluteFile } }
        val normalizedActiveAccount = activeAccountScope?.trim()?.takeIf { it.isNotEmpty() }
            ?.let { ChatLogStore.sanitizeKey(it) }
            ?.let(::sanitizePathSegment)
        val activeAccountDirCanonical = normalizedActiveAccount?.let { scope ->
            val canonical = ChatLogStore.parseCanonicalAccountScope(scope)
            val dir = if (canonical != null) {
                AccountGridStorageHelper.resolveAccountKey(accountsRoot, scope)?.dir
            } else {
                File(legacyAccountsRoot, scope)
            }
            dir?.let { runCatching { it.canonicalFile }.getOrElse { _ -> it.absoluteFile } }
        }
        val activeGridSafe = activeGridKey?.trim()?.takeIf { it.isNotEmpty() }?.let(GridCacheKey::sanitize)

        val victims = ArrayList<UserBlobVictim>()
        if (legacyAccountsRoot.isDirectory) {
            for (legacyDir in legacyAccountsRoot.listFiles().orEmpty()) {
                if (!legacyDir.isDirectory) continue
                val dirCanonical = runCatching { legacyDir.canonicalFile }.getOrElse { legacyDir.absoluteFile }
                val dirProtected = activeAccountDirCanonical != null && dirCanonical == activeAccountDirCanonical
                for (file in legacyDir.listFiles().orEmpty()) {
                    if (!file.isFile) continue
                    val fileCanonical = runCatching { file.canonicalFile }.getOrElse { file.absoluteFile }
                    val ns = namespaceByFileName[file.name]
                    victims += UserBlobVictim(
                        file = file,
                        cacheKey = ns?.let { CacheKey(it, legacyDir.name) },
                        bytes = file.length().coerceAtLeast(0L),
                        lastModifiedMs = file.lastModified(),
                        isProtected = dirProtected || (protectedCanonicalFile != null && fileCanonical == protectedCanonicalFile),
                    )
                }
            }
        }
        if (accountsRoot.isDirectory) {
            for (gridDir in accountsRoot.listFiles().orEmpty()) {
                if (!gridDir.isDirectory) continue
                for (accountDir in gridDir.listFiles().orEmpty()) {
                    if (!accountDir.isDirectory) continue
                    val dirCanonical = runCatching { accountDir.canonicalFile }.getOrElse { accountDir.absoluteFile }
                    val dirProtected = activeAccountDirCanonical != null && dirCanonical == activeAccountDirCanonical
                    val scopeKey = "${gridDir.name}_${accountDir.name}"
                    for (file in accountDir.listFiles().orEmpty()) {
                        if (!file.isFile) continue
                        val fileCanonical = runCatching { file.canonicalFile }.getOrElse { file.absoluteFile }
                        val ns = namespaceByFileName[file.name]
                        victims += UserBlobVictim(
                            file = file,
                            cacheKey = ns?.let { CacheKey(it, scopeKey) },
                            bytes = file.length().coerceAtLeast(0L),
                            lastModifiedMs = file.lastModified(),
                            isProtected = dirProtected || (protectedCanonicalFile != null && fileCanonical == protectedCanonicalFile),
                        )
                    }
                }
            }
        }
        if (gridsRoot.isDirectory) {
            for (gridDir in gridsRoot.listFiles().orEmpty()) {
                if (!gridDir.isDirectory) continue
                val gridProtected = activeGridSafe != null && GridCacheKey.sanitize(gridDir.name) == activeGridSafe
                for (file in gridDir.listFiles().orEmpty()) {
                    if (!file.isFile) continue
                    val fileCanonical = runCatching { file.canonicalFile }.getOrElse { file.absoluteFile }
                    val ns = namespaceByFileName[file.name]
                    victims += UserBlobVictim(
                        file = file,
                        cacheKey = ns?.let { CacheKey(it, gridDir.name) },
                        bytes = file.length().coerceAtLeast(0L),
                        lastModifiedMs = file.lastModified(),
                        isProtected = gridProtected || (protectedCanonicalFile != null && fileCanonical == protectedCanonicalFile),
                    )
                }
            }
        }
        if (victims.isEmpty()) return PurgeResult()

        val inactive = victims.filterNot { it.isProtected }
            .sortedWith(compareBy<UserBlobVictim> { it.lastModifiedMs }.thenBy { it.file.absolutePath })
        val protected = if (allowProtectedFallback) {
            victims.filter { it.isProtected }
                .sortedWith(compareBy<UserBlobVictim> { it.lastModifiedMs }.thenBy { it.file.absolutePath })
        } else {
            emptyList()
        }

        var freedBytes = 0L
        var filesRemoved = 0
        for (victim in inactive + protected) {
            if (freedBytes >= bytesToFree) break
            if (runCatching { victim.file.delete() }.getOrDefault(false)) {
                victim.cacheKey?.let { val _ = cache.remove(it) }
                freedBytes += victim.bytes
                filesRemoved += 1
                AccountGridStorageHelper.pruneEmptyParents(rootDir, victim.file.parentFile)
            }
        }
        return PurgeResult(filesRemoved = filesRemoved, bytesFreed = freedBytes)
    }

    private fun scopeMatchesGridScopes(
        namespace: PrefsBlobNamespace,
        scopeKey: String,
        sanitizedScopes: Set<String>,
    ): Boolean = when {
        namespace.isMuteList -> {
            val sep = scopeKey.lastIndexOf('_')
            sep > 0 && scopeKey.substring(0, sep) in sanitizedScopes
        }

        namespace.isAccountScoped -> {
            val canonical = ChatLogStore.parseCanonicalAccountScope(scopeKey)
            if (canonical != null) {
                canonical.first in sanitizedScopes
            } else {
                sanitizedScopes.any { scope -> scopeKey == scope || scopeKey.startsWith("${scope}_") }
            }
        }

        else -> scopeKey in sanitizedScopes
    }

    private fun normalizeScope(namespace: PrefsBlobNamespace, rawScope: String): String? {
        val trimmed = rawScope.trim()
        if (trimmed.isEmpty()) return null
        return when {
            namespace.isMuteList -> {
                val sep = trimmed.lastIndexOf('_')
                if (sep <= 0 || sep >= trimmed.lastIndex) return null
                val grid = GridCacheKey.sanitize(trimmed.substring(0, sep))
                val agent = sanitizePathSegment(trimmed.substring(sep + 1)) ?: return null
                "${grid}_$agent"
            }

            namespace.isAccountScoped -> {
                val safe = ChatLogStore.sanitizeKey(trimmed)
                sanitizePathSegment(safe)
            }

            else -> {
                val safe = GridCacheKey.sanitize(trimmed)
                sanitizePathSegment(safe)
            }
        }
    }

    private fun resolveFile(namespace: PrefsBlobNamespace, normalizedScope: String): File? = when {
        namespace.isMuteList -> {
            val sep = normalizedScope.lastIndexOf('_')
            if (sep <= 0 || sep >= normalizedScope.lastIndex) {
                null
            } else {
                val grid = normalizedScope.substring(0, sep)
                val agent = normalizedScope.substring(sep + 1)
                File(File(mutesRoot, grid), "$agent.json")
            }
        }

        namespace.isAccountScoped -> {
            val canonical = ChatLogStore.parseCanonicalAccountScope(normalizedScope)
            if (canonical != null) {
                val accountKey = AccountGridStorageHelper.resolveAccountKey(accountsRoot, normalizedScope)
                accountKey?.let { File(it.dir, namespace.fileName) }
            } else {
                File(File(legacyAccountsRoot, normalizedScope), namespace.fileName)
            }
        }

        else -> File(File(gridsRoot, normalizedScope), namespace.fileName)
    }

    private fun sanitizePathSegment(segment: String): String? {
        val cleaned = segment.trim().lowercase(Locale.US)
        if (cleaned.isEmpty() || cleaned == "." || cleaned == "..") return null
        if ('/' in cleaned || '\\' in cleaned || ".." in cleaned) return null
        return cleaned
    }

    companion object {
        const val DEFAULT_MAX_CACHE_ENTRIES: Int = 16
        const val DEFAULT_MAX_USER_BLOB_BYTES: Long = 32L * 1024L * 1024L
        private const val DIR_MUTES = "mutes"
        private const val DIR_GRIDS = "grids"
        private const val DIR_ACCOUNTS = "accounts"
        private const val DIR_LEGACY_ACCOUNTS = "legacy_accounts"
    }
}

/**
 * Pure-JVM / Robolectric [SharedPreferences]-backed fallback used when [Prefs] is instantiated
 * directly over a [SharedPreferences] instance without an Android [android.content.Context] or
 * explicit [FileBackedPrefsBlobStore].
 */
class SharedPreferencesPrefsBlobStore(
    private val sp: SharedPreferences,
) : PrefsBlobStore {
    override val isFileBacked: Boolean = false

    override fun read(namespace: PrefsBlobNamespace, scopeKey: String): String? {
        val trimmed = scopeKey.trim()
        if (trimmed.isEmpty()) return null
        return sp.getString("${namespace.legacyPrefix}$trimmed", null)
    }

    override fun hasEntry(namespace: PrefsBlobNamespace, scopeKey: String): Boolean {
        val trimmed = scopeKey.trim()
        if (trimmed.isEmpty()) return false
        return sp.contains("${namespace.legacyPrefix}$trimmed")
    }

    override fun write(
        namespace: PrefsBlobNamespace,
        scopeKey: String,
        payload: String,
        populateCache: Boolean,
    ): Boolean {
        val trimmed = scopeKey.trim()
        if (trimmed.isEmpty()) return false
        sp.edit { putString("${namespace.legacyPrefix}$trimmed", payload) }
        return true
    }

    override fun delete(namespace: PrefsBlobNamespace, scopeKey: String): Boolean {
        val trimmed = scopeKey.trim()
        if (trimmed.isEmpty()) return false
        val key = "${namespace.legacyPrefix}$trimmed"
        if (!sp.contains(key)) return false
        sp.edit { remove(key) }
        return true
    }

    override fun listEntries(namespace: PrefsBlobNamespace): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for ((key, value) in sp.all) {
            if (value is String && key.startsWith(namespace.legacyPrefix) && key.length > namespace.legacyPrefix.length) {
                out[key.substring(namespace.legacyPrefix.length)] = value
            }
        }
        return out
    }

    override fun deleteByGridScopes(
        gridScopes: Set<String>,
        namespaces: Set<PrefsBlobNamespace>,
    ): Int = 0

    override fun deleteAll(namespaces: Set<PrefsBlobNamespace>): Int = 0

    override fun evictMemoryCache() = Unit

    override fun cachedEntryCount(): Int = 0

    override fun perGridMuteListBytesOnDisk(): Map<String, Long> = emptyMap()

    override fun perGridUserBlobBytesOnDisk(): Map<String, Long> = emptyMap()

    override fun sharedLegacyUserBlobBytesOnDisk(): Long = 0L

    override fun reclaimMuteListBytes(bytesToFree: Long): PurgeResult = PurgeResult()

    override fun reclaimUserBlobBytes(
        bytesToFree: Long,
        activeAccountScope: String?,
        activeGridKey: String?,
    ): PurgeResult = PurgeResult()
}
