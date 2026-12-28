package app.linkpoint.viewer.search

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import androidx.appsearch.app.AppSearchSession
import androidx.appsearch.app.GenericDocument
import androidx.appsearch.app.PutDocumentsRequest
import androidx.appsearch.app.RemoveByDocumentIdRequest
import androidx.appsearch.app.SearchSpec
import androidx.appsearch.app.SetSchemaRequest
import androidx.appsearch.platformstorage.PlatformStorage
import androidx.core.content.edit
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.cache.PurgeResult
import app.linkpoint.viewer.LauncherShortcutActions
import app.linkpoint.viewer.data.CachedOutfitMetadataCodec
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Pure-Kotlin input descriptor for indexing a landmark or recent teleport destination. */
data class LandmarkIndexEntry(
    val id: String,
    val name: String,
    val regionName: String,
    val x: Int,
    val y: Int,
    val z: Int,
    val assetId: UUID? = null,
    val startLocationUri: String = "",
    val isFavorite: Boolean = true,
)

/** Pure-Kotlin input descriptor for indexing a friend (never includes chat bodies or secrets). */
data class FriendIndexEntry(
    val agentId: UUID,
    val displayName: String,
    val online: Boolean,
    val hasAlias: Boolean = false,
)

/** Pure-Kotlin input descriptor for indexing a cached outfit folder. */
data class OutfitIndexEntry(
    val folderId: UUID,
    val name: String,
    val itemCount: Int? = null,
    val pinned: Boolean = false,
    val tags: List<String> = emptyList(),
)

/** Active AppSearch storage backend chosen for the current Android runtime. */
enum class AppSearchStorageKind {
    PLATFORM,
    LOCAL,
    UNAVAILABLE,
}

/** Account-scoped namespace derivation and deterministic document IDs for AppSearch. */
object AppSearchNamespaces {
    const val DATABASE_NAME: String = "linkpoint_appsearch_v1"
    const val SCHEMA_LANDMARK: String = "LinkpointLandmark"
    const val SCHEMA_FRIEND: String = "LinkpointFriend"
    const val SCHEMA_OUTFIT: String = "LinkpointOutfit"

    private const val PREFIX_LANDMARK = "landmark_"
    private const val PREFIX_FRIEND = "friend_"
    private const val PREFIX_OUTFIT = "outfit_"
    private const val CANONICAL_ACCOUNT_HASH_LENGTH = 64
    private val NON_SAFE_CHARS = Regex("[^a-zA-Z0-9._-]")

    fun sanitizeScope(accountScope: String): String {
        val cleaned = accountScope.trim().replace(NON_SAFE_CHARS, "_")
        return cleaned.ifEmpty { "default" }
    }

    fun extractAccountScopeFromNamespace(namespace: String): String? = when {
        namespace.startsWith(PREFIX_LANDMARK) -> namespace.removePrefix(PREFIX_LANDMARK).takeIf { it.isNotEmpty() }
        namespace.startsWith(PREFIX_FRIEND) -> namespace.removePrefix(PREFIX_FRIEND).takeIf { it.isNotEmpty() }
        namespace.startsWith(PREFIX_OUTFIT) -> namespace.removePrefix(PREFIX_OUTFIT).takeIf { it.isNotEmpty() }
        else -> null
    }

    /**
     * Returns `true` when [accountScope] is a canonical `<gridCacheKey>_<64-hex-sha256>` scope
     * whose grid prefix matches [gridCacheKey]. Splits at the last underscore before the fixed
     * 64-character `AccountKey` hash so `GridCacheKey` values containing underscores (for example
     * `host_8002-<16-char-sha256>`) match without colliding with shorter prefixes.
     */
    fun matchesGridCacheKey(accountScope: String, gridCacheKey: String): Boolean {
        if (accountScope.isBlank() || gridCacheKey.isBlank()) return false
        val trimmed = accountScope.trim().lowercase(Locale.ROOT)
        val sepIdx = trimmed.lastIndexOf('_')
        if (sepIdx <= 0 || sepIdx >= trimmed.length - 1) return false
        val hashPart = trimmed.substring(sepIdx + 1)
        if (hashPart.length != CANONICAL_ACCOUNT_HASH_LENGTH) return false
        for (ch in hashPart) {
            val isHex = (ch in '0'..'9') || (ch in 'a'..'f')
            if (!isHex) return false
        }
        val gridPart = trimmed.substring(0, sepIdx)
        return GridCacheKey.sanitize(gridPart) == GridCacheKey.sanitize(gridCacheKey)
    }

    fun landmarkNamespace(accountScope: String): String = "$PREFIX_LANDMARK${sanitizeScope(accountScope)}"

    fun friendNamespace(accountScope: String): String = "$PREFIX_FRIEND${sanitizeScope(accountScope)}"

    fun outfitNamespace(accountScope: String): String = "$PREFIX_OUTFIT${sanitizeScope(accountScope)}"

    fun allNamespacesForAccount(accountScope: String): List<String> = listOf(
        landmarkNamespace(accountScope),
        friendNamespace(accountScope),
        outfitNamespace(accountScope),
    )

    fun landmarkDeepLinkUri(entry: LandmarkIndexEntry): String = if (entry.assetId != null) {
        "linkpoint://shortcut/${LauncherShortcutActions.ACTION_TELEPORT_LANDMARK}?assetId=${entry.assetId}"
    } else {
        "linkpoint://shortcut/${LauncherShortcutActions.ACTION_TELEPORT_LANDMARK}" +
            "?region=${entry.regionName}&x=${entry.x}&y=${entry.y}&z=${entry.z}"
    }

    fun friendDeepLinkUri(agentId: UUID): String = "linkpoint://shortcut/${LauncherShortcutActions.ACTION_OPEN_FRIEND_IM}?agentId=$agentId"

    fun outfitDeepLinkUri(folderId: UUID): String = "linkpoint://shortcut/${LauncherShortcutActions.ACTION_EQUIP_OUTFIT}?folderId=$folderId"
}

/**
 * Minimal session abstraction over [AppSearchSession] so production uses real AndroidX
 * [PlatformStorage] (API 31+), while unit tests can also exercise incremental sync,
 * namespace isolation, and privacy purge without native `libicing`.
 */
interface AppSearchSessionBackend {
    val storageKind: AppSearchStorageKind

    suspend fun putDocuments(documents: List<Any>)

    suspend fun removeByIds(namespace: String, ids: Set<String>)

    suspend fun removeByNamespaces(namespaces: List<String>)

    suspend fun removeAll()

    suspend fun queryDocumentIds(namespace: String): Set<String>

    suspend fun search(query: String, namespaces: List<String>, limit: Int): List<GenericDocument>

    fun close()
}

/** Builds the canonical [SetSchemaRequest] registering all Linkpoint AppSearch document classes. */
object AppSearchSchemaConfig {
    fun buildSetSchemaRequest(displayBySystem: Boolean): SetSchemaRequest {
        val builder = SetSchemaRequest.Builder()
            .addDocumentClasses(
                LandmarkAppSearchDocument::class.java,
                FriendAppSearchDocument::class.java,
                OutfitAppSearchDocument::class.java,
            )
            .setForceOverride(true)
        if (displayBySystem) {
            val _ = builder
                .setDocumentClassDisplayedBySystem(LandmarkAppSearchDocument::class.java, true)
                .setDocumentClassDisplayedBySystem(FriendAppSearchDocument::class.java, true)
                .setDocumentClassDisplayedBySystem(OutfitAppSearchDocument::class.java, true)
        }
        return builder.build()
    }
}

private suspend fun <T> ListenableFuture<T>.awaitOn(executor: Executor): T = suspendCancellableCoroutine { cont ->
    cont.invokeOnCancellation {
        val _ = cancel(false)
    }
    addListener(
        {
            if (isCancelled) {
                val _ = cont.cancel()
                return@addListener
            }
            try {
                cont.resume(get())
            } catch (e: ExecutionException) {
                cont.resumeWithException(e.cause ?: e)
            } catch (t: Throwable) {
                cont.resumeWithException(t)
            }
        },
        executor,
    )
}

private class AndroidAppSearchSessionBackend(
    private val session: AppSearchSession,
    override val storageKind: AppSearchStorageKind,
    private val executor: Executor,
) : AppSearchSessionBackend {
    override suspend fun putDocuments(documents: List<Any>) {
        if (documents.isEmpty()) return
        val request = PutDocumentsRequest.Builder()
            .addDocuments(documents)
            .build()
        val _ = session.putAsync(request).awaitOn(executor)
    }

    override suspend fun removeByIds(namespace: String, ids: Set<String>) {
        if (ids.isEmpty()) return
        val request = RemoveByDocumentIdRequest.Builder(namespace)
            .addIds(ids)
            .build()
        val _ = session.removeAsync(request).awaitOn(executor)
    }

    override suspend fun removeByNamespaces(namespaces: List<String>) {
        if (namespaces.isEmpty()) return
        val spec = SearchSpec.Builder()
            .addFilterNamespaces(namespaces)
            .build()
        session.removeAsync("", spec).awaitOn(executor)
    }

    override suspend fun removeAll() {
        val spec = SearchSpec.Builder()
            .addFilterSchemas(
                AppSearchNamespaces.SCHEMA_LANDMARK,
                AppSearchNamespaces.SCHEMA_FRIEND,
                AppSearchNamespaces.SCHEMA_OUTFIT,
            )
            .build()
        session.removeAsync("", spec).awaitOn(executor)
    }

    override suspend fun queryDocumentIds(namespace: String): Set<String> {
        val ids = LinkedHashSet<String>()
        val spec = SearchSpec.Builder()
            .addFilterNamespaces(namespace)
            .setResultCountPerPage(128)
            .build()
        val results = session.search("", spec)
        try {
            while (true) {
                val page = results.nextPageAsync.awaitOn(executor)
                if (page.isEmpty()) break
                for (result in page) {
                    ids += result.genericDocument.id
                }
            }
        } finally {
            results.close()
        }
        return ids
    }

    override suspend fun search(query: String, namespaces: List<String>, limit: Int): List<GenericDocument> {
        val out = ArrayList<GenericDocument>()
        val specBuilder = SearchSpec.Builder()
            .setResultCountPerPage(limit.coerceIn(1, 128))
        if (namespaces.isNotEmpty()) {
            val _ = specBuilder.addFilterNamespaces(namespaces)
        }
        val results = session.search(query, specBuilder.build())
        try {
            while (out.size < limit) {
                val page = results.nextPageAsync.awaitOn(executor)
                if (page.isEmpty()) break
                for (result in page) {
                    out += result.genericDocument
                    if (out.size >= limit) break
                }
            }
        } finally {
            results.close()
        }
        return out
    }

    override fun close() {
        session.close()
    }
}

/**
 * Coordinates asynchronous, account-scoped Android AppSearch indexing for Linkpoint's landmarks,
 * friends, and outfits.
 *
 * - Uses [PlatformStorage] on Android 12+ (API 31+) with `setDocumentClassDisplayedBySystem(true)`
 *   so Android system search can surface Linkpoint items.
 * - Returns [AppSearchStorageKind.UNAVAILABLE] on API < 31 or when [PlatformStorage] is unavailable
 *   (never opens in-process `LocalStorage`).
 * - All writes, diffs, and purges execute on [ioDispatcher] using per-namespace write locks and
 *   a short-lived state lock so independent namespaces and concurrent [search] calls make
 *   progress without blocking login or UI rendering.
 * - Enforces tier-supplied landmark and friend caps alongside `MAX_INDEXED_OUTFITS = 128` for
 *   outfits, and never indexes private chat message bodies or account credentials.
 */
class AppSearchIndexManager constructor(
    private val context: Context?,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val sdkIntProvider: () -> Int = { Build.VERSION.SDK_INT },
    private val backendFactory: (suspend () -> AppSearchSessionBackend?)? = null,
    initialMaxLandmarks: Int = DeviceTierDefaults.STANDARD_APPSEARCH_MAX_LANDMARKS,
    initialMaxFriends: Int = DeviceTierDefaults.STANDARD_APPSEARCH_MAX_FRIENDS,
) {
    constructor(
        context: Context,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
        initialMaxLandmarks: Int = DeviceTierDefaults.STANDARD_APPSEARCH_MAX_LANDMARKS,
        initialMaxFriends: Int = DeviceTierDefaults.STANDARD_APPSEARCH_MAX_FRIENDS,
    ) : this(
        context = context.applicationContext,
        ioDispatcher = ioDispatcher,
        sdkIntProvider = { Build.VERSION.SDK_INT },
        backendFactory = null,
        initialMaxLandmarks = initialMaxLandmarks,
        initialMaxFriends = initialMaxFriends,
    )

    private sealed interface DocumentFingerprint {
        data class Landmark(
            val namespace: String,
            val id: String,
            val name: String,
            val regionName: String,
            val x: Long,
            val y: Long,
            val z: Long,
            val assetId: String,
            val startLocationUri: String,
            val favorite: Boolean,
            val deepLinkUri: String,
        ) : DocumentFingerprint

        data class Friend(
            val namespace: String,
            val id: String,
            val displayName: String,
            val agentId: String,
            val online: Boolean,
            val deepLinkUri: String,
        ) : DocumentFingerprint

        data class Outfit(
            val namespace: String,
            val id: String,
            val name: String,
            val folderId: String,
            val itemCount: Long,
            val pinned: Boolean,
            val deepLinkUri: String,
            val tags: List<String>,
        ) : DocumentFingerprint
    }

    private class ManagedSession(
        val generation: Long,
        val backend: AppSearchSessionBackend,
    ) {
        var inFlightOps: Int = 0
        var closing: Boolean = false
        var closeOnDrain: Boolean = false
        var backendClosed: Boolean = false
        val drained: CompletableDeferred<Unit> = CompletableDeferred()
    }

    private class PendingInit(
        val generation: Long,
        val done: CompletableDeferred<Unit> = CompletableDeferred(),
    )

    // Short-lived non-suspending lock guarding session state, scope registry, per-namespace
    // lock table, and in-memory document snapshots. Never held across suspended Binder I/O.
    private val stateLock = Any()
    private val initMutex = Mutex()
    private val namespaceLocks = HashMap<String, Mutex>()
    private val namespaceSnapshots = HashMap<String, Map<String, DocumentFingerprint>>()
    private val namespaceInvalidationVersions = HashMap<String, Long>()
    private var globalInvalidationVersion: Long = 0L

    private val executor: Executor = ioDispatcher.asExecutor()
    private var activeSession: ManagedSession? = null
    private var initializedGeneration: Long = -1L
    private var activeInit: PendingInit? = null
    private val registeredScopes = LinkedHashSet<String>()
    private var scopeRegistryLoaded: Boolean = false
    private var legacyNamespaceScanCompleted: Boolean = false

    // Bumped by close(). Operations capture it when scheduled/started; one
    // scheduled before close() (e.g. a background sync queued ahead of an
    // aggressive trimMemory) must not reopen the session close() just tore
    // down. Operations scheduled after close() capture the new generation
    // and reopen lazily as before.
    private val closeGeneration = AtomicLong(0L)

    val currentCloseGeneration: Long get() = closeGeneration.get()

    @Volatile
    var maxLandmarks: Int = initialMaxLandmarks.coerceAtLeast(0)
        private set

    @Volatile
    var maxFriends: Int = initialMaxFriends.coerceAtLeast(0)
        private set

    @Volatile
    var activeStorageKind: AppSearchStorageKind = AppSearchStorageKind.UNAVAILABLE
        private set

    /** Updates tier-governed document caps at runtime (for example after GPU tier reclassification). */
    fun updateLimits(
        maxLandmarks: Int,
        maxFriends: Int,
    ) {
        this.maxLandmarks = maxLandmarks.coerceAtLeast(0)
        this.maxFriends = maxFriends.coerceAtLeast(0)
    }

    /**
     * Initializes the AppSearch session (idempotent). Returns the active [AppSearchStorageKind],
     * never throwing on unsupported runtimes or API levels below 31.
     */
    suspend fun initialize(): AppSearchStorageKind {
        val generation = closeGeneration.get()
        return withContext(ioDispatcher) {
            withActiveSession(generation, AppSearchStorageKind.UNAVAILABLE) { active ->
                active.storageKind
            }
        }
    }

    suspend fun syncLandmarks(
        accountScope: String,
        landmarks: List<LandmarkIndexEntry>,
        expectedGeneration: Long = closeGeneration.get(),
    ): Boolean = withContext(ioDispatcher) {
        if (accountScope.isBlank() || expectedGeneration != closeGeneration.get()) return@withContext false
        val namespace = AppSearchNamespaces.landmarkNamespace(accountScope)
        withNamespaceLock(namespace) {
            withActiveSession(expectedGeneration, false) { active ->
                val docs = buildLandmarkDocuments(namespace, landmarks, maxLandmarks)
                if (syncNamespace(active, expectedGeneration, namespace, docs, { it.id }, ::fingerprintLandmark)) {
                    recordIndexedScope(accountScope)
                }
                true
            }
        }
    }

    suspend fun syncFriends(
        accountScope: String,
        friends: List<FriendIndexEntry>,
        expectedGeneration: Long = closeGeneration.get(),
    ): Boolean = withContext(ioDispatcher) {
        if (accountScope.isBlank() || expectedGeneration != closeGeneration.get()) return@withContext false
        val namespace = AppSearchNamespaces.friendNamespace(accountScope)
        withNamespaceLock(namespace) {
            withActiveSession(expectedGeneration, false) { active ->
                val docs = buildFriendDocuments(namespace, friends, maxFriends)
                if (syncNamespace(active, expectedGeneration, namespace, docs, { it.id }, ::fingerprintFriend)) {
                    recordIndexedScope(accountScope)
                }
                true
            }
        }
    }

    suspend fun syncOutfits(
        accountScope: String,
        outfits: List<OutfitIndexEntry>,
        expectedGeneration: Long = closeGeneration.get(),
    ): Boolean = withContext(ioDispatcher) {
        if (accountScope.isBlank() || expectedGeneration != closeGeneration.get()) return@withContext false
        val namespace = AppSearchNamespaces.outfitNamespace(accountScope)
        withNamespaceLock(namespace) {
            withActiveSession(expectedGeneration, false) { active ->
                val docs = buildOutfitDocuments(namespace, outfits)
                if (syncNamespace(active, expectedGeneration, namespace, docs, { it.id }, ::fingerprintOutfit)) {
                    recordIndexedScope(accountScope)
                }
                true
            }
        }
    }

    /** Purges all indexed landmarks, friends, and outfits for a signed-out or removed account. */
    suspend fun clearAccount(
        accountScope: String,
        expectedGeneration: Long = closeGeneration.get(),
    ): Boolean = withContext(ioDispatcher) {
        if (accountScope.isBlank() || expectedGeneration != closeGeneration.get()) return@withContext false
        val namespaces = AppSearchNamespaces.allNamespacesForAccount(accountScope)
        withNamespaceLocks(namespaces) {
            withActiveSession(expectedGeneration, false) { active ->
                invalidateNamespaces(namespaces)
                val removed = runCatchingNonCancel {
                    active.removeByNamespaces(namespaces)
                }
                invalidateNamespaces(namespaces)
                if (removed) {
                    removeIndexedScopes(setOf(AppSearchNamespaces.sanitizeScope(accountScope)))
                }
                removed
            }
        }
    }

    /**
     * Purges all indexed landmarks, friends, and outfits for every account belonging to
     * [gridCacheKey], leaving other grids intact. On the first call before the persisted scope
     * registry is populated, also scans existing [GenericDocument] namespaces so legacy
     * pre-upgrade entries for [gridCacheKey] are removed.
     */
    suspend fun clearGrid(
        gridCacheKey: String,
        expectedGeneration: Long = closeGeneration.get(),
    ): Boolean = withContext(ioDispatcher) {
        if (gridCacheKey.isBlank()) return@withContext false
        withActiveSession(expectedGeneration, false) { active ->
            val normalizedGrid = GridCacheKey.sanitize(gridCacheKey)
            val matchedScopes = LinkedHashSet<String>()
            val namespacesToRemove = LinkedHashSet<String>()
            val needsLegacyScan: Boolean
            synchronized(stateLock) {
                ensureScopeRegistryLoadedLocked()
                for (scope in registeredScopes) {
                    if (AppSearchNamespaces.matchesGridCacheKey(scope, normalizedGrid)) {
                        val _ = matchedScopes.add(scope)
                        val _ = namespacesToRemove.addAll(AppSearchNamespaces.allNamespacesForAccount(scope))
                    }
                }
                needsLegacyScan = !legacyNamespaceScanCompleted
            }

            var scannedLegacy = false
            val discoveredOtherScopes = LinkedHashSet<String>()
            if (needsLegacyScan) {
                val scannedDocs = try {
                    val docs = active.search("", emptyList(), LEGACY_NAMESPACE_SCAN_LIMIT)
                    scannedLegacy = true
                    docs
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Throwable) {
                    emptyList()
                }
                for (doc in scannedDocs) {
                    val scope = AppSearchNamespaces.extractAccountScopeFromNamespace(doc.namespace) ?: continue
                    val sanitized = AppSearchNamespaces.sanitizeScope(scope)
                    if (AppSearchNamespaces.matchesGridCacheKey(sanitized, normalizedGrid)) {
                        val _ = matchedScopes.add(sanitized)
                        val _ = namespacesToRemove.add(doc.namespace)
                        val _ = namespacesToRemove.addAll(AppSearchNamespaces.allNamespacesForAccount(sanitized))
                    } else {
                        val _ = discoveredOtherScopes.add(sanitized)
                    }
                }
            }

            val removed = if (namespacesToRemove.isEmpty()) {
                true
            } else {
                withNamespaceLocks(namespacesToRemove) {
                    invalidateNamespaces(namespacesToRemove)
                    val ok = runCatchingNonCancel {
                        active.removeByNamespaces(namespacesToRemove.toList())
                    }
                    invalidateNamespaces(namespacesToRemove)
                    ok
                }
            }

            if (scannedLegacy || (removed && matchedScopes.isNotEmpty())) {
                synchronized(stateLock) {
                    ensureScopeRegistryLoadedLocked()
                    var registryDirty = false
                    if (discoveredOtherScopes.isNotEmpty() && registeredScopes.addAll(discoveredOtherScopes)) {
                        registryDirty = true
                    }
                    if (removed && matchedScopes.isNotEmpty() && registeredScopes.removeAll(matchedScopes)) {
                        registryDirty = true
                    }
                    if (scannedLegacy && !legacyNamespaceScanCompleted) {
                        legacyNamespaceScanCompleted = true
                        registryDirty = true
                    }
                    if (registryDirty) {
                        persistScopeRegistryLocked()
                    }
                }
            }
            removed
        }
    }

    /** Immediately clears all indexed documents across all accounts (privacy setting off). */
    suspend fun clearAll(
        expectedGeneration: Long = closeGeneration.get(),
    ): Boolean = withContext(ioDispatcher) {
        withActiveSession(expectedGeneration, false) { active ->
            invalidateAllNamespaces()
            val removed = runCatchingNonCancel {
                active.removeAll()
            }
            invalidateAllNamespaces()
            if (removed) {
                synchronized(stateLock) {
                    ensureScopeRegistryLoadedLocked()
                    registeredScopes.clear()
                    legacyNamespaceScanCompleted = true
                    persistScopeRegistryLocked()
                }
            }
            removed
        }
    }

    /**
     * Returns the count of indexed system-search documents either for [gridCacheKey] (when
     * non-null) or across all grids (when `null`).
     */
    suspend fun indexedDocumentCount(
        gridCacheKey: String? = null,
        expectedGeneration: Long = closeGeneration.get(),
    ): Int = withContext(ioDispatcher) {
        if (gridCacheKey != null && gridCacheKey.isBlank()) return@withContext 0
        withActiveSession(expectedGeneration, 0) { active ->
            val normalizedGrid = gridCacheKey?.let(GridCacheKey::sanitize)
            val namespacesToCount = LinkedHashSet<String>()
            val needsLegacyScan: Boolean
            synchronized(stateLock) {
                ensureScopeRegistryLoadedLocked()
                for (scope in registeredScopes) {
                    if (normalizedGrid == null || AppSearchNamespaces.matchesGridCacheKey(scope, normalizedGrid)) {
                        val _ = namespacesToCount.addAll(AppSearchNamespaces.allNamespacesForAccount(scope))
                    }
                }
                needsLegacyScan = !legacyNamespaceScanCompleted
            }

            var scannedLegacy = false
            val discoveredScopes = LinkedHashSet<String>()
            if (needsLegacyScan) {
                val scannedDocs = try {
                    val docs = active.search("", emptyList(), LEGACY_NAMESPACE_SCAN_LIMIT)
                    scannedLegacy = true
                    docs
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Throwable) {
                    emptyList()
                }
                for (doc in scannedDocs) {
                    val scope = AppSearchNamespaces.extractAccountScopeFromNamespace(doc.namespace) ?: continue
                    val sanitized = AppSearchNamespaces.sanitizeScope(scope)
                    val _ = discoveredScopes.add(sanitized)
                    if (normalizedGrid == null || AppSearchNamespaces.matchesGridCacheKey(sanitized, normalizedGrid)) {
                        val _ = namespacesToCount.add(doc.namespace)
                        val _ = namespacesToCount.addAll(AppSearchNamespaces.allNamespacesForAccount(sanitized))
                    }
                }
            }

            if (scannedLegacy) {
                synchronized(stateLock) {
                    ensureScopeRegistryLoadedLocked()
                    var registryDirty = false
                    if (discoveredScopes.isNotEmpty() && registeredScopes.addAll(discoveredScopes)) {
                        registryDirty = true
                    }
                    if (!legacyNamespaceScanCompleted) {
                        legacyNamespaceScanCompleted = true
                        registryDirty = true
                    }
                    if (registryDirty) {
                        persistScopeRegistryLocked()
                    }
                }
            }

            var total = 0
            for (namespace in namespacesToCount) {
                val cachedCount = synchronized(stateLock) { namespaceSnapshots[namespace]?.size }
                if (cachedCount != null) {
                    total += cachedCount
                } else {
                    total += try {
                        active.queryDocumentIds(namespace).size
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (_: Throwable) {
                        0
                    }
                }
            }
            total
        }
    }

    /** Queries indexed documents, optionally filtered to a single account scope. */
    suspend fun search(
        query: String,
        accountScope: String? = null,
        limit: Int = 50,
    ): List<GenericDocument> {
        val generation = closeGeneration.get()
        return withContext(ioDispatcher) {
            withActiveSession(generation, emptyList()) { active ->
                val namespaces = accountScope
                    ?.takeIf { it.isNotBlank() }
                    ?.let { AppSearchNamespaces.allNamespacesForAccount(it) }
                    .orEmpty()
                try {
                    active.search(query, namespaces, limit)
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Throwable) {
                    emptyList()
                }
            }
        }
    }

    suspend fun close() {
        withContext(ioDispatcher) {
            val sessionToClose: ManagedSession?
            val drainDeferred: CompletableDeferred<Unit>?
            val initToAwait: CompletableDeferred<Unit>?
            synchronized(stateLock) {
                val nextGeneration = closeGeneration.incrementAndGet()
                sessionToClose = activeSession
                activeSession = null
                initializedGeneration = -1L
                activeStorageKind = AppSearchStorageKind.UNAVAILABLE
                invalidateAllNamespacesLocked()
                initToAwait = activeInit?.takeIf { it.generation < nextGeneration }?.done
                if (sessionToClose != null) {
                    sessionToClose.closing = true
                    drainDeferred = if (sessionToClose.inFlightOps > 0) sessionToClose.drained else null
                } else {
                    drainDeferred = null
                }
            }

            if (sessionToClose != null) {
                try {
                    drainDeferred?.await()
                } catch (ce: CancellationException) {
                    val closeNow = synchronized(stateLock) {
                        if (sessionToClose.inFlightOps == 0 && !sessionToClose.backendClosed) {
                            sessionToClose.backendClosed = true
                            true
                        } else {
                            sessionToClose.closeOnDrain = true
                            false
                        }
                    }
                    if (closeNow) {
                        val _ = runCatching { sessionToClose.backend.close() }
                    }
                    throw ce
                }
                val closeNow = synchronized(stateLock) {
                    if (!sessionToClose.backendClosed) {
                        sessionToClose.backendClosed = true
                        true
                    } else {
                        false
                    }
                }
                if (closeNow) {
                    val _ = runCatching { sessionToClose.backend.close() }
                }
            }
            if (initToAwait != null) {
                initToAwait.await()
            }
        }
    }

    private suspend fun <T : Any> syncNamespace(
        active: AppSearchSessionBackend,
        generation: Long,
        namespace: String,
        desiredDocs: List<T>,
        idOf: (T) -> String,
        fingerprintOf: (T) -> DocumentFingerprint,
    ): Boolean {
        val desiredFingerprints = LinkedHashMap<String, DocumentFingerprint>(desiredDocs.size)
        for (doc in desiredDocs) {
            desiredFingerprints[idOf(doc)] = fingerprintOf(doc)
        }

        val startVersion: Long
        val cachedSnapshot: Map<String, DocumentFingerprint>?
        synchronized(stateLock) {
            startVersion = currentSnapshotVersionLocked(namespace)
            cachedSnapshot = namespaceSnapshots[namespace]
        }

        try {
            if (cachedSnapshot == null) {
                var querySucceeded = false
                val existingIds = try {
                    val ids = active.queryDocumentIds(namespace)
                    querySucceeded = true
                    ids
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Throwable) {
                    emptySet()
                }
                val staleIds = existingIds - desiredFingerprints.keys
                val removeSucceeded = if (staleIds.isNotEmpty()) {
                    runCatchingNonCancel { active.removeByIds(namespace, staleIds) }
                } else {
                    true
                }
                val putSucceeded = if (desiredDocs.isNotEmpty()) {
                    runCatchingNonCancel { active.putDocuments(desiredDocs) }
                } else {
                    true
                }
                if (querySucceeded && removeSucceeded && putSucceeded) {
                    synchronized(stateLock) {
                        if (currentSnapshotVersionLocked(namespace) == startVersion &&
                            generation == closeGeneration.get()
                        ) {
                            namespaceSnapshots[namespace] = desiredFingerprints
                        }
                    }
                } else {
                    invalidateNamespaces(listOf(namespace))
                }
                return desiredDocs.isNotEmpty() && putSucceeded
            } else {
                val staleIds = cachedSnapshot.keys - desiredFingerprints.keys
                val changedDocs = ArrayList<T>()
                for (doc in desiredDocs) {
                    val id = idOf(doc)
                    if (cachedSnapshot[id] != desiredFingerprints[id]) {
                        val _ = changedDocs.add(doc)
                    }
                }
                val removeSucceeded = if (staleIds.isNotEmpty()) {
                    runCatchingNonCancel { active.removeByIds(namespace, staleIds) }
                } else {
                    true
                }
                val putSucceeded = if (changedDocs.isNotEmpty()) {
                    runCatchingNonCancel { active.putDocuments(changedDocs) }
                } else {
                    true
                }
                if (removeSucceeded && putSucceeded) {
                    synchronized(stateLock) {
                        if (currentSnapshotVersionLocked(namespace) == startVersion &&
                            generation == closeGeneration.get()
                        ) {
                            namespaceSnapshots[namespace] = desiredFingerprints
                        }
                    }
                } else {
                    invalidateNamespaces(listOf(namespace))
                }
                return desiredDocs.isNotEmpty() && putSucceeded
            }
        } catch (ce: CancellationException) {
            invalidateNamespaces(listOf(namespace))
            throw ce
        }
    }

    private fun currentSnapshotVersionLocked(namespace: String): Long {
        val nsVersion = namespaceInvalidationVersions[namespace] ?: 0L
        return if (nsVersion > globalInvalidationVersion) nsVersion else globalInvalidationVersion
    }

    private fun invalidateNamespaces(namespaces: Collection<String>) {
        if (namespaces.isEmpty()) return
        synchronized(stateLock) {
            for (namespace in namespaces) {
                val _ = namespaceSnapshots.remove(namespace)
                val next = currentSnapshotVersionLocked(namespace) + 1L
                namespaceInvalidationVersions[namespace] = next
            }
        }
    }

    private fun invalidateAllNamespaces() {
        synchronized(stateLock) {
            invalidateAllNamespacesLocked()
        }
    }

    private fun invalidateAllNamespacesLocked() {
        globalInvalidationVersion++
        namespaceSnapshots.clear()
        namespaceInvalidationVersions.clear()
    }

    private suspend fun <R> withNamespaceLock(
        namespace: String,
        block: suspend () -> R,
    ): R {
        val lock = synchronized(stateLock) {
            namespaceLocks.getOrPut(namespace) { Mutex() }
        }
        return lock.withLock { block() }
    }

    private suspend fun <R> withNamespaceLocks(
        namespaces: Collection<String>,
        block: suspend () -> R,
    ): R {
        val sorted = namespaces.distinct().sorted()
        if (sorted.isEmpty()) return block()
        val locks = synchronized(stateLock) {
            sorted.map { ns -> namespaceLocks.getOrPut(ns) { Mutex() } }
        }
        return lockSequentially(locks, 0, block)
    }

    private suspend fun <R> lockSequentially(
        locks: List<Mutex>,
        index: Int,
        block: suspend () -> R,
    ): R {
        if (index >= locks.size) return block()
        return locks[index].withLock {
            lockSequentially(locks, index + 1, block)
        }
    }

    private suspend fun <R> withActiveSession(
        expectedGeneration: Long,
        defaultValue: R,
        block: suspend (AppSearchSessionBackend) -> R,
    ): R {
        val session = acquireSession(expectedGeneration) ?: return defaultValue
        return try {
            block(session.backend)
        } finally {
            releaseSession(session)
        }
    }

    private suspend fun acquireSession(generation: Long): ManagedSession? {
        tryAcquireExistingSession(generation)?.let { return it }
        return initMutex.withLock {
            tryAcquireExistingSession(generation)?.let { return@withLock it }
            val pending = synchronized(stateLock) {
                if (generation != closeGeneration.get()) return@withLock null
                if (initializedGeneration == generation) return@withLock null
                PendingInit(generation).also { activeInit = it }
            }
            var created: AppSearchSessionBackend? = null
            var discardCreated = false
            try {
                created = if (backendFactory != null) {
                    try {
                        backendFactory.invoke()
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (_: Throwable) {
                        null
                    }
                } else {
                    createDefaultBackend()
                }
                val acquired = synchronized(stateLock) {
                    if (generation != closeGeneration.get()) {
                        discardCreated = created != null
                        null
                    } else {
                        initializedGeneration = generation
                        if (created != null) {
                            val managed = ManagedSession(generation, created)
                            managed.inFlightOps = 1
                            activeSession = managed
                            activeStorageKind = created.storageKind
                            managed
                        } else {
                            activeSession = null
                            activeStorageKind = AppSearchStorageKind.UNAVAILABLE
                            null
                        }
                    }
                }
                if (discardCreated && created != null) {
                    val _ = runCatching { created.close() }
                }
                acquired
            } finally {
                synchronized(stateLock) {
                    if (activeInit === pending) {
                        activeInit = null
                    }
                }
                val _ = pending.done.complete(Unit)
            }
        }
    }

    private fun tryAcquireExistingSession(generation: Long): ManagedSession? = synchronized(stateLock) {
        if (generation != closeGeneration.get()) return null
        if (initializedGeneration != generation) return null
        val session = activeSession ?: return null
        if (session.closing) return null
        session.inFlightOps++
        session
    }

    private fun releaseSession(session: ManagedSession) {
        var shouldCompleteDrained = false
        var shouldCloseBackend = false
        synchronized(stateLock) {
            session.inFlightOps--
            if (session.closing && session.inFlightOps == 0) {
                shouldCompleteDrained = true
                if (session.closeOnDrain && !session.backendClosed) {
                    session.backendClosed = true
                    shouldCloseBackend = true
                }
            }
        }
        if (shouldCloseBackend) {
            val _ = runCatching { session.backend.close() }
        }
        if (shouldCompleteDrained) {
            val _ = session.drained.complete(Unit)
        }
    }

    private fun fingerprintLandmark(doc: LandmarkAppSearchDocument): DocumentFingerprint.Landmark = DocumentFingerprint.Landmark(
        namespace = doc.namespace,
        id = doc.id,
        name = doc.name,
        regionName = doc.regionName,
        x = doc.x,
        y = doc.y,
        z = doc.z,
        assetId = doc.assetId,
        startLocationUri = doc.startLocationUri,
        favorite = doc.isFavorite,
        deepLinkUri = doc.deepLinkUri,
    )

    private fun fingerprintFriend(doc: FriendAppSearchDocument): DocumentFingerprint.Friend = DocumentFingerprint.Friend(
        namespace = doc.namespace,
        id = doc.id,
        displayName = doc.displayName,
        agentId = doc.agentId,
        online = doc.isOnline,
        deepLinkUri = doc.deepLinkUri,
    )

    private fun fingerprintOutfit(doc: OutfitAppSearchDocument): DocumentFingerprint.Outfit = DocumentFingerprint.Outfit(
        namespace = doc.namespace,
        id = doc.id,
        name = doc.name,
        folderId = doc.folderId,
        itemCount = doc.itemCount,
        pinned = doc.isPinned,
        deepLinkUri = doc.deepLinkUri,
        tags = doc.tags,
    )

    private fun scopeRegistryPrefs(): SharedPreferences? = context?.getSharedPreferences(SCOPE_REGISTRY_PREFS_NAME, Context.MODE_PRIVATE)

    private fun ensureScopeRegistryLoadedLocked() {
        if (scopeRegistryLoaded) return
        scopeRegistryLoaded = true
        val sp = scopeRegistryPrefs() ?: return
        val stored = sp.getStringSet(KEY_INDEXED_ACCOUNT_SCOPES, null)
        if (!stored.isNullOrEmpty()) {
            for (scope in stored) {
                if (scope.isNotBlank()) {
                    val _ = registeredScopes.add(AppSearchNamespaces.sanitizeScope(scope))
                }
            }
        }
        legacyNamespaceScanCompleted = sp.getBoolean(KEY_LEGACY_NAMESPACE_SCAN_COMPLETED, false)
    }

    private fun recordIndexedScope(accountScope: String) {
        synchronized(stateLock) {
            ensureScopeRegistryLoadedLocked()
            val sanitized = AppSearchNamespaces.sanitizeScope(accountScope)
            if (registeredScopes.add(sanitized)) {
                persistScopeRegistryLocked()
            }
        }
    }

    private fun removeIndexedScopes(scopes: Set<String>) {
        if (scopes.isEmpty()) return
        synchronized(stateLock) {
            ensureScopeRegistryLoadedLocked()
            if (registeredScopes.removeAll(scopes)) {
                persistScopeRegistryLocked()
            }
        }
    }

    private fun persistScopeRegistryLocked() {
        val sp = scopeRegistryPrefs() ?: return
        val snapshot = HashSet(registeredScopes)
        sp.edit {
            putStringSet(KEY_INDEXED_ACCOUNT_SCOPES, snapshot)
            putBoolean(KEY_LEGACY_NAMESPACE_SCAN_COMPLETED, legacyNamespaceScanCompleted)
        }
    }

    private suspend fun createDefaultBackend(): AppSearchSessionBackend? {
        val appContext = context ?: return null
        val sdkInt = sdkIntProvider()
        if (sdkInt < Build.VERSION_CODES.S) return null
        return openPlatformSession(appContext)
    }

    private suspend fun openPlatformSession(appContext: Context): AppSearchSessionBackend? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
        return try {
            val searchContext = PlatformStorage.SearchContext.Builder(
                appContext,
                AppSearchNamespaces.DATABASE_NAME,
            ).build()
            val session = PlatformStorage.createSearchSessionAsync(searchContext).awaitOn(executor)
            val schemaRequest = AppSearchSchemaConfig.buildSetSchemaRequest(displayBySystem = true)
            val _ = session.setSchemaAsync(schemaRequest).awaitOn(executor)
            AndroidAppSearchSessionBackend(
                session = session,
                storageKind = AppSearchStorageKind.PLATFORM,
                executor = executor,
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            null
        }
    }

    private inline fun runCatchingNonCancel(block: () -> Unit): Boolean = try {
        block()
        true
    } catch (ce: CancellationException) {
        throw ce
    } catch (_: Throwable) {
        false
    }

    companion object {
        const val MAX_INDEXED_OUTFITS: Int = CachedOutfitMetadataCodec.MAX_CACHED_OUTFITS
        const val LEGACY_LOCAL_STORAGE_DIR_NAME: String = "appsearch"
        const val SCOPE_REGISTRY_PREFS_NAME: String = "linkpoint_appsearch_scope_registry"
        private const val KEY_INDEXED_ACCOUNT_SCOPES: String = "indexed_account_scopes"
        private const val KEY_LEGACY_NAMESPACE_SCAN_COMPLETED: String = "legacy_namespace_scan_completed"
        private const val LEGACY_NAMESPACE_SCAN_LIMIT: Int = Int.MAX_VALUE

        fun legacyLocalStorageDirectory(context: Context): File = File(context.filesDir, LEGACY_LOCAL_STORAGE_DIR_NAME)

        fun legacyLocalStorageBytes(context: Context): Long = legacyLocalStorageBytes(legacyLocalStorageDirectory(context))

        fun legacyLocalStorageBytes(dir: File): Long {
            if (!dir.exists()) return 0L
            return dir.walkTopDown()
                .filter { it.isFile }
                .sumOf { it.length().coerceAtLeast(0L) }
        }

        /**
         * Reclaims leftover local Icing AppSearch files under `filesDir/appsearch` from earlier
         * app versions that opened `LocalStorage`.
         */
        fun reclaimLegacyLocalStorageBytes(
            context: Context,
            bytesToFree: Long,
        ): PurgeResult = reclaimLegacyLocalStorageBytes(legacyLocalStorageDirectory(context), bytesToFree)

        fun reclaimLegacyLocalStorageBytes(
            dir: File,
            bytesToFree: Long,
        ): PurgeResult {
            if (bytesToFree <= 0L || !dir.exists()) return PurgeResult()
            var filesRemoved = 0
            var bytesFreed = 0L
            for (file in dir.walkBottomUp()) {
                if (file.isFile) {
                    val size = file.length().coerceAtLeast(0L)
                    if (runCatching { file.delete() }.getOrDefault(false)) {
                        filesRemoved++
                        bytesFreed += size
                    }
                } else if (file.isDirectory) {
                    val _ = runCatching { file.delete() }
                }
            }
            return PurgeResult(filesRemoved = filesRemoved, bytesFreed = bytesFreed)
        }

        fun buildLandmarkDocuments(
            namespace: String,
            entries: List<LandmarkIndexEntry>,
            maxDocuments: Int = DeviceTierDefaults.STANDARD_APPSEARCH_MAX_LANDMARKS,
        ): List<LandmarkAppSearchDocument> {
            val limit = maxDocuments.coerceAtLeast(0)
            if (limit == 0 || entries.isEmpty()) return emptyList()
            val prioritized = entries.sortedByDescending { it.isFavorite }
            val seen = HashSet<String>()
            val out = ArrayList<LandmarkAppSearchDocument>(prioritized.size.coerceAtMost(limit))
            for (entry in prioritized) {
                if (out.size >= limit) break
                val cleanName = entry.name.trim()
                val cleanRegion = entry.regionName.trim()
                val cleanId = entry.id.trim()
                if (cleanId.isEmpty() || (cleanName.isEmpty() && cleanRegion.isEmpty())) continue
                if (!seen.add(cleanId)) continue
                out += LandmarkAppSearchDocument(
                    namespace,
                    cleanId,
                    cleanName.ifEmpty { cleanRegion },
                    cleanRegion,
                    entry.x.toLong(),
                    entry.y.toLong(),
                    entry.z.toLong(),
                    entry.assetId?.toString().orEmpty(),
                    entry.startLocationUri.trim(),
                    entry.isFavorite,
                    AppSearchNamespaces.landmarkDeepLinkUri(entry),
                )
            }
            return out
        }

        /**
         * Selects up to [maxDocuments] deduplicated friend entries, prioritizing online or aliased
         * friends ahead of plain offline friends.
         */
        fun selectFriendEntries(
            entries: List<FriendIndexEntry>,
            maxDocuments: Int = DeviceTierDefaults.STANDARD_APPSEARCH_MAX_FRIENDS,
        ): List<FriendIndexEntry> {
            val limit = maxDocuments.coerceAtLeast(0)
            if (limit == 0 || entries.isEmpty()) return emptyList()
            val prioritized = entries.sortedWith(
                compareByDescending<FriendIndexEntry> { it.online }
                    .thenByDescending { it.hasAlias },
            )
            val seen = HashSet<UUID>()
            val out = ArrayList<FriendIndexEntry>(prioritized.size.coerceAtMost(limit))
            for (entry in prioritized) {
                if (out.size >= limit) break
                val cleanName = entry.displayName.trim()
                if (cleanName.isEmpty()) continue
                if (!seen.add(entry.agentId)) continue
                out += if (cleanName == entry.displayName) entry else entry.copy(displayName = cleanName)
            }
            return out
        }

        fun buildFriendDocuments(
            namespace: String,
            entries: List<FriendIndexEntry>,
            maxDocuments: Int = DeviceTierDefaults.STANDARD_APPSEARCH_MAX_FRIENDS,
        ): List<FriendAppSearchDocument> {
            val selected = selectFriendEntries(entries, maxDocuments)
            val out = ArrayList<FriendAppSearchDocument>(selected.size)
            for (entry in selected) {
                val agentIdStr = entry.agentId.toString()
                out += FriendAppSearchDocument(
                    namespace,
                    agentIdStr,
                    entry.displayName,
                    agentIdStr,
                    entry.online,
                    AppSearchNamespaces.friendDeepLinkUri(entry.agentId),
                )
            }
            return out
        }

        fun buildOutfitDocuments(
            namespace: String,
            entries: List<OutfitIndexEntry>,
        ): List<OutfitAppSearchDocument> {
            val seen = HashSet<UUID>()
            val out = ArrayList<OutfitAppSearchDocument>(entries.size.coerceAtMost(MAX_INDEXED_OUTFITS))
            for (entry in entries) {
                if (out.size >= MAX_INDEXED_OUTFITS) break
                val cleanName = entry.name.trim()
                if (cleanName.isEmpty()) continue
                if (!seen.add(entry.folderId)) continue
                val folderIdStr = entry.folderId.toString()
                val normalizedTags = sanitizeOutfitIndexTags(entry.tags)
                out += OutfitAppSearchDocument(
                    namespace,
                    folderIdStr,
                    cleanName,
                    folderIdStr,
                    entry.itemCount?.coerceAtLeast(0)?.toLong() ?: -1L,
                    entry.pinned,
                    AppSearchNamespaces.outfitDeepLinkUri(entry.folderId),
                    normalizedTags,
                )
            }
            return out
        }

        private fun sanitizeOutfitIndexTags(tags: List<String>): List<String> {
            if (tags.isEmpty()) return emptyList()
            val out = ArrayList<String>(tags.size.coerceAtMost(app.linkpoint.viewer.data.OutfitTag.MAX_TAGS_PER_OUTFIT))
            val seen = HashSet<String>()
            for (raw in tags) {
                if (out.size >= app.linkpoint.viewer.data.OutfitTag.MAX_TAGS_PER_OUTFIT) break
                val clean = raw
                    .replace('\r', ' ')
                    .replace('\n', ' ')
                    .trim()
                    .take(app.linkpoint.viewer.data.OutfitTag.MAX_TAG_LENGTH)
                    .trim()
                if (clean.isEmpty()) continue
                if (seen.add(clean.lowercase(Locale.ROOT))) {
                    out += clean
                }
            }
            return out
        }

        fun deterministicLandmarkId(
            assetId: UUID?,
            name: String,
            regionName: String,
            x: Int,
            y: Int,
            z: Int,
        ): String {
            if (assetId != null) return "lm_asset_$assetId"
            val normRegion = regionName.trim().lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]+"), "_")
            val normName = name.trim().lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]+"), "_")
            return "lm_loc_${normRegion}_${x}_${y}_${z}_$normName"
        }
    }
}
