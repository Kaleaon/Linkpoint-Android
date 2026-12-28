package app.linkpoint.viewer

import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.Friend
import app.linkpoint.core.tools.ContactSets
import app.linkpoint.viewer.data.loadCachedFavoriteLandmarks
import app.linkpoint.viewer.search.AppSearchIndexManager
import app.linkpoint.viewer.search.AppSearchNamespaces
import app.linkpoint.viewer.search.FriendIndexEntry
import app.linkpoint.viewer.search.LandmarkIndexEntry
import app.linkpoint.viewer.search.OutfitIndexEntry
import app.linkpoint.viewer.ui.OfflineCompanionHubLogic
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Cohesive controller managing debounced AppSearch indexing schedules,
 * last-synced snapshot coalescing, and scoped sync cancellation, delegated from [ViewerHost].
 */
class ViewerHostAppSearchSyncController(
    private val host: ViewerHost,
) {
    private val syncLock = Any()
    private var friendsSyncJob: Job? = null
    private var friendsSyncScope: String? = null
    private var landmarksSyncJob: Job? = null
    private var landmarksSyncScope: String? = null
    private var outfitsSyncJob: Job? = null
    private var outfitsSyncScope: String? = null
    private var lastSyncedFriends: Pair<String, List<FriendIndexEntry>>? = null
    private var lastSyncedLandmarks: Pair<String, List<LandmarkIndexEntry>>? = null
    private var lastSyncedOutfits: Pair<String, List<OutfitIndexEntry>>? = null

    var friendsSyncDebounceMs: Long = ViewerHost.DEFAULT_APPSEARCH_FRIENDS_SYNC_DEBOUNCE_MS
    var landmarksSyncDebounceMs: Long = ViewerHost.DEFAULT_APPSEARCH_LANDMARKS_SYNC_DEBOUNCE_MS
    var outfitsSyncDebounceMs: Long = ViewerHost.DEFAULT_APPSEARCH_OUTFITS_SYNC_DEBOUNCE_MS

    fun resetCachedSnapshots() {
        synchronized(syncLock) {
            lastSyncedFriends = null
            lastSyncedLandmarks = null
            lastSyncedOutfits = null
        }
    }

    fun scheduleFullAccountSync() {
        val connectedScope = host.connectedPersistenceScope()
        if (connectedScope != null &&
            host.session.state.value == ConnectionState.CONNECTED &&
            !host.session.isTearingDown &&
            host.isPersistenceScopeActive(connectedScope)
        ) {
            scheduleLandmarksSync(
                accountScope = connectedScope.accountKey,
                gridKey = connectedScope.gridKey,
                residentName = connectedScope.residentName,
                persistenceScope = connectedScope,
            )
            scheduleOutfitsSync(connectedScope.accountKey)
            scheduleFriendsSync(
                accountScope = connectedScope.accountKey,
                friends = host.session.friends.value,
                persistenceScope = connectedScope,
            )
        } else {
            val (gridKey, residentName) = host.activeGridAndResident()
            val accountScope = host.prefs.canonicalAccountScope(gridKey, residentName)
            scheduleLandmarksSync(
                accountScope = accountScope,
                gridKey = gridKey,
                residentName = residentName,
                persistenceScope = null,
            )
            scheduleOutfitsSync(accountScope)
        }
    }

    private fun resolveMatchingLivePersistenceScope(
        accountScope: String,
        gridKey: String,
        requestedScope: SessionPersistenceScope?,
    ): SessionPersistenceScope? {
        if (host.session.state.value != ConnectionState.CONNECTED || host.session.isTearingDown) {
            return null
        }
        val activeScope = host.connectedPersistenceScope() ?: return null
        if (requestedScope != null &&
            (!host.isPersistenceScopeActive(requestedScope) || requestedScope.epoch != activeScope.epoch)
        ) {
            return null
        }
        val accountMatches =
            AppSearchNamespaces.sanitizeScope(activeScope.accountKey) == AppSearchNamespaces.sanitizeScope(accountScope)
        val gridMatches =
            host.prefs.canonicalGridCacheKey(activeScope.gridKey) == host.prefs.canonicalGridCacheKey(gridKey)
        return if (accountMatches && gridMatches) activeScope else null
    }

    fun scheduleLandmarksSync(
        accountScope: String = host.activeAccountKey(),
        gridKey: String = host.activeGridAndResident().first,
        residentName: String = host.activeGridAndResident().second,
        persistenceScope: SessionPersistenceScope? = null,
    ) {
        if (!host.systemSearchIndexingEnabled.value) return
        if (accountScope.isBlank() || gridKey.isBlank() || residentName.isBlank()) return
        if (persistenceScope != null && !host.isPersistenceScopeActive(persistenceScope)) return
        val capturedScope = resolveMatchingLivePersistenceScope(
            accountScope = accountScope,
            gridKey = gridKey,
            requestedScope = persistenceScope,
        )
        val favoriteItems = if (capturedScope != null) {
            host.session.favoriteLandmarks.value
        } else {
            emptyList()
        }
        val maxLandmarks = host.appSearchIndexManager.maxLandmarks
        val generation = host.appSearchIndexManager.currentCloseGeneration
        val debounceMs = landmarksSyncDebounceMs.coerceAtLeast(0L)
        synchronized(syncLock) {
            landmarksSyncJob?.cancel()
            landmarksSyncScope = accountScope
            landmarksSyncJob = host.scope.launch(Dispatchers.IO) {
                if (debounceMs > 0L) {
                    delay(debounceMs)
                }
                if (!host.systemSearchIndexingEnabled.value) return@launch
                if (capturedScope != null && !host.isPersistenceScopeActive(capturedScope)) return@launch
                val cachedFavorites = host.prefs.loadCachedFavoriteLandmarks(gridKey, residentName)
                val recentTeleports = host.prefs.loadRecentTeleportLocations(gridKey)
                val entries = OfflineCompanionHubLogic.buildIndexableLandmarks(
                    favoriteItems = favoriteItems,
                    cachedFavorites = cachedFavorites,
                    recentTeleports = recentTeleports,
                    maxEntries = maxLandmarks,
                )
                val snapshotKey = accountScope to entries
                val alreadySynced = synchronized(syncLock) {
                    lastSyncedLandmarks == snapshotKey
                }
                if (alreadySynced) return@launch
                if (capturedScope != null && !host.isPersistenceScopeActive(capturedScope)) return@launch
                val synced = host.appSearchIndexManager.syncLandmarks(accountScope, entries, generation)
                if (synced) {
                    synchronized(syncLock) {
                        lastSyncedLandmarks = snapshotKey
                    }
                }
            }
        }
    }

    fun scheduleOutfitsSync(accountScope: String = host.activeAccountKey()) {
        if (!host.systemSearchIndexingEnabled.value) return
        if (accountScope.isBlank()) return
        val generation = host.appSearchIndexManager.currentCloseGeneration
        val debounceMs = outfitsSyncDebounceMs.coerceAtLeast(0L)
        synchronized(syncLock) {
            outfitsSyncJob?.cancel()
            outfitsSyncScope = accountScope
            outfitsSyncJob = host.scope.launch(Dispatchers.IO) {
                if (debounceMs > 0L) {
                    delay(debounceMs)
                }
                if (!host.systemSearchIndexingEnabled.value) return@launch
                val cached = host.outfitLookbookStore.loadOutfitMetadata(accountScope)
                val pinned = host.outfitLookbookStore.loadPinnedIds(accountScope)
                val entries = cached.take(AppSearchIndexManager.MAX_INDEXED_OUTFITS).map { meta ->
                    OutfitIndexEntry(
                        folderId = meta.folderId,
                        name = meta.name,
                        itemCount = meta.itemCount,
                        pinned = meta.folderId in pinned,
                        tags = meta.tags.map { it.value },
                    )
                }
                val snapshotKey = accountScope to entries
                val alreadySynced = synchronized(syncLock) {
                    lastSyncedOutfits == snapshotKey
                }
                if (alreadySynced) return@launch
                val synced = host.appSearchIndexManager.syncOutfits(accountScope, entries, generation)
                if (synced) {
                    synchronized(syncLock) {
                        lastSyncedOutfits = snapshotKey
                    }
                }
            }
        }
    }

    fun scheduleFriendsSync(
        accountScope: String = host.activeAccountKey(),
        friends: List<Friend> = host.session.friends.value,
        persistenceScope: SessionPersistenceScope? = null,
    ) {
        if (!host.systemSearchIndexingEnabled.value) return
        if (accountScope.isBlank()) return
        val capturedScope = if (persistenceScope != null) {
            if (host.session.state.value != ConnectionState.CONNECTED || host.session.isTearingDown) return
            if (!host.isPersistenceScopeActive(persistenceScope)) return
            val accountMatches =
                AppSearchNamespaces.sanitizeScope(persistenceScope.accountKey) ==
                    AppSearchNamespaces.sanitizeScope(accountScope)
            if (!accountMatches) return
            persistenceScope
        } else if (host.session.state.value == ConnectionState.CONNECTED) {
            if (host.session.isTearingDown) return
            host.connectedPersistenceScope()?.takeIf { active ->
                AppSearchNamespaces.sanitizeScope(active.accountKey) ==
                    AppSearchNamespaces.sanitizeScope(accountScope)
            }
        } else {
            null
        }
        val activeContactSets = host.contactSetState.value
        val entries = friends.mapNotNull { friend ->
            val alias = ContactSets.aliasFor(activeContactSets, friend.id)
            val displayName = alias
                ?: friend.name?.trim()?.takeIf { it.isNotEmpty() }
                ?: host.session.knownName(friend.id)?.trim()?.takeIf { it.isNotEmpty() }
                ?: return@mapNotNull null
            FriendIndexEntry(
                agentId = friend.id,
                displayName = displayName,
                online = friend.online == true,
                hasAlias = alias != null,
            )
        }
        val projected = AppSearchIndexManager.selectFriendEntries(
            entries = entries,
            maxDocuments = host.appSearchIndexManager.maxFriends,
        )
        val snapshotKey = accountScope to projected
        val generation = host.appSearchIndexManager.currentCloseGeneration
        val debounceMs = friendsSyncDebounceMs.coerceAtLeast(0L)
        synchronized(syncLock) {
            friendsSyncJob?.cancel()
            friendsSyncJob = null
            friendsSyncScope = null
            if (lastSyncedFriends == snapshotKey) return
            friendsSyncScope = accountScope
            friendsSyncJob = host.scope.launch(Dispatchers.IO) {
                if (debounceMs > 0L) {
                    delay(debounceMs)
                }
                if (!host.systemSearchIndexingEnabled.value) return@launch
                if (capturedScope != null && !host.isPersistenceScopeActive(capturedScope)) return@launch
                val alreadySynced = synchronized(syncLock) {
                    lastSyncedFriends == snapshotKey
                }
                if (alreadySynced) return@launch
                val synced = host.appSearchIndexManager.syncFriends(accountScope, projected, generation)
                if (synced) {
                    synchronized(syncLock) {
                        lastSyncedFriends = snapshotKey
                    }
                }
            }
        }
    }

    fun cancelAll(resetCache: Boolean) {
        synchronized(syncLock) {
            friendsSyncJob?.cancel()
            friendsSyncJob = null
            friendsSyncScope = null
            landmarksSyncJob?.cancel()
            landmarksSyncJob = null
            landmarksSyncScope = null
            outfitsSyncJob?.cancel()
            outfitsSyncJob = null
            outfitsSyncScope = null
            if (resetCache) {
                lastSyncedFriends = null
                lastSyncedLandmarks = null
                lastSyncedOutfits = null
            }
        }
    }

    suspend fun cancelAllAndJoin() {
        val jobs = ArrayList<Job>(3)
        synchronized(syncLock) {
            friendsSyncJob?.let {
                it.cancel()
                val _ = jobs.add(it)
            }
            friendsSyncJob = null
            friendsSyncScope = null
            landmarksSyncJob?.let {
                it.cancel()
                val _ = jobs.add(it)
            }
            landmarksSyncJob = null
            landmarksSyncScope = null
            outfitsSyncJob?.let {
                it.cancel()
                val _ = jobs.add(it)
            }
            outfitsSyncJob = null
            outfitsSyncScope = null
            lastSyncedFriends = null
            lastSyncedLandmarks = null
            lastSyncedOutfits = null
        }
        for (job in jobs) {
            job.join()
        }
    }

    suspend fun cancelForGrid(gridCacheKey: String) {
        if (gridCacheKey.isBlank()) return
        val jobs = ArrayList<Job>(3)
        synchronized(syncLock) {
            if (friendsSyncScope?.let { AppSearchNamespaces.matchesGridCacheKey(it, gridCacheKey) } == true) {
                friendsSyncJob?.let {
                    it.cancel()
                    val _ = jobs.add(it)
                }
                friendsSyncJob = null
                friendsSyncScope = null
            }
            if (landmarksSyncScope?.let { AppSearchNamespaces.matchesGridCacheKey(it, gridCacheKey) } == true) {
                landmarksSyncJob?.let {
                    it.cancel()
                    val _ = jobs.add(it)
                }
                landmarksSyncJob = null
                landmarksSyncScope = null
            }
            if (outfitsSyncScope?.let { AppSearchNamespaces.matchesGridCacheKey(it, gridCacheKey) } == true) {
                outfitsSyncJob?.let {
                    it.cancel()
                    val _ = jobs.add(it)
                }
                outfitsSyncJob = null
                outfitsSyncScope = null
            }
            if (lastSyncedFriends?.first?.let { AppSearchNamespaces.matchesGridCacheKey(it, gridCacheKey) } == true) {
                lastSyncedFriends = null
            }
            if (lastSyncedLandmarks?.first?.let { AppSearchNamespaces.matchesGridCacheKey(it, gridCacheKey) } == true) {
                lastSyncedLandmarks = null
            }
            if (lastSyncedOutfits?.first?.let { AppSearchNamespaces.matchesGridCacheKey(it, gridCacheKey) } == true) {
                lastSyncedOutfits = null
            }
        }
        for (job in jobs) {
            job.join()
        }
    }

    suspend fun cancelForAccount(accountScope: String) {
        if (accountScope.isBlank()) return
        val targetScope = AppSearchNamespaces.sanitizeScope(accountScope)
        val jobs = ArrayList<Job>(3)
        synchronized(syncLock) {
            if (friendsSyncScope?.let { AppSearchNamespaces.sanitizeScope(it) == targetScope } == true) {
                friendsSyncJob?.let {
                    it.cancel()
                    val _ = jobs.add(it)
                }
                friendsSyncJob = null
                friendsSyncScope = null
            }
            if (landmarksSyncScope?.let { AppSearchNamespaces.sanitizeScope(it) == targetScope } == true) {
                landmarksSyncJob?.let {
                    it.cancel()
                    val _ = jobs.add(it)
                }
                landmarksSyncJob = null
                landmarksSyncScope = null
            }
            if (outfitsSyncScope?.let { AppSearchNamespaces.sanitizeScope(it) == targetScope } == true) {
                outfitsSyncJob?.let {
                    it.cancel()
                    val _ = jobs.add(it)
                }
                outfitsSyncJob = null
                outfitsSyncScope = null
            }
            if (lastSyncedFriends?.first?.let { AppSearchNamespaces.sanitizeScope(it) == targetScope } == true) {
                lastSyncedFriends = null
            }
            if (lastSyncedLandmarks?.first?.let { AppSearchNamespaces.sanitizeScope(it) == targetScope } == true) {
                lastSyncedLandmarks = null
            }
            if (lastSyncedOutfits?.first?.let { AppSearchNamespaces.sanitizeScope(it) == targetScope } == true) {
                lastSyncedOutfits = null
            }
        }
        for (job in jobs) {
            job.join()
        }
    }

    fun scheduleClearAccount(accountScope: String) {
        if (accountScope.isBlank()) return
        cancelAll(resetCache = true)
        val generation = host.appSearchIndexManager.currentCloseGeneration
        host.scope.launch(Dispatchers.IO) {
            val _ = host.appSearchIndexManager.clearAccount(accountScope, generation)
        }
    }
}
