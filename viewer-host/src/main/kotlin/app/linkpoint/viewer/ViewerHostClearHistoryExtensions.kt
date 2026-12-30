package app.linkpoint.viewer

import android.util.Log
import app.linkpoint.core.cache.GridCacheKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val CLEAR_HISTORY_LOG_TAG = "ClearHistory"

/** Target grid scope for a unified Clear History operation. */
enum class ClearHistoryScope {
    ACTIVE_GRID,
    ALL_GRIDS,
}

/** Selective personal-history categories supported by [ViewerHost.clearSelectedHistory]. */
enum class ClearHistoryCategory {
    TELEPORT_HISTORY,
    SYSTEM_SEARCH_INDEX,
    CHAT_IM_LOGS,
    LINDEN_TRANSACTIONS,
    WEB_MEDIA_COOKIES,
    SAVED_PASSWORDS,
}

/** User-confirmed selective Clear History request executed by [ViewerHost.clearSelectedHistory]. */
data class ClearHistoryRequest(
    val scope: ClearHistoryScope = ClearHistoryScope.ACTIVE_GRID,
    val categories: Set<ClearHistoryCategory> = emptySet(),
)

/** Live item counts and WebView byte sizes for all six Clear History categories. */
data class ClearHistoryCountsSnapshot(
    val scope: ClearHistoryScope = ClearHistoryScope.ACTIVE_GRID,
    val activeGridLabel: String = "",
    val teleportHistoryCount: Int = 0,
    val systemSearchIndexCount: Int = 0,
    val chatLogMessageCount: Int = 0,
    val lindenTransactionCount: Int = 0,
    val webViewBytes: Long = 0L,
    val savedPasswordCount: Int = 0,
) {
    fun amountFor(category: ClearHistoryCategory): Long = when (category) {
        ClearHistoryCategory.TELEPORT_HISTORY -> teleportHistoryCount.toLong()
        ClearHistoryCategory.SYSTEM_SEARCH_INDEX -> systemSearchIndexCount.toLong()
        ClearHistoryCategory.CHAT_IM_LOGS -> chatLogMessageCount.toLong()
        ClearHistoryCategory.LINDEN_TRANSACTIONS -> lindenTransactionCount.toLong()
        ClearHistoryCategory.WEB_MEDIA_COOKIES -> webViewBytes
        ClearHistoryCategory.SAVED_PASSWORDS -> savedPasswordCount.toLong()
    }

    fun hasData(category: ClearHistoryCategory): Boolean = amountFor(category) > 0L
}

/** Completion summary returned by [ViewerHost.clearSelectedHistory]. */
data class ClearHistoryResult(
    val scope: ClearHistoryScope,
    val clearedCategories: Set<ClearHistoryCategory>,
    val activeGridLabel: String,
    val failedCategories: Set<ClearHistoryCategory> = emptySet(),
)

/**
 * Clears WebView cookies, DOM storage, and HTTP cache for the active grid ONLY without touching
 * 3D asset caches (`AssetCacheManager`), outfit lookbooks, or offline inventory snapshots.
 */
suspend fun ViewerHost.clearActiveGridWebViewStorage() = withContext(Dispatchers.IO) {
    withGridCacheLock {
        val activeKey = GridCacheKey.sanitize(activeGridCacheKey.value)
        try {
            withContext(Dispatchers.Main) {
                webViewStorage.clearGridStorage(activeKey)
            }
        } finally {
            val _ = runCatching { val _ = webViewStorage.refreshStorageSnapshot() }
            val _ = runCatching { publishCacheOverview(caches.overview()) }
        }
    }
}

/**
 * Clears WebView cookies, DOM storage, and HTTP cache across ALL grids without touching 3D asset
 * caches (`AssetCacheManager`), outfit lookbooks, or offline inventory snapshots.
 */
suspend fun ViewerHost.clearAllGridsWebViewStorage() = withContext(Dispatchers.IO) {
    withGridCacheLock {
        try {
            withContext(Dispatchers.Main) {
                webViewStorage.clearAllGridsStorage()
            }
        } finally {
            val _ = runCatching { val _ = webViewStorage.refreshStorageSnapshot() }
            val _ = runCatching { publishCacheOverview(caches.overview()) }
        }
    }
}

/**
 * Captures live counts and formatted-size inputs for all six Clear History categories under
 * [scope]. Refreshes [ViewerHost.webViewStorage] snapshot so Web & Media Cookies reflects current
 * disk usage.
 */
suspend fun ViewerHost.loadClearHistorySnapshot(
    scope: ClearHistoryScope,
): ClearHistoryCountsSnapshot = withContext(Dispatchers.IO) {
    val activeKey = GridCacheKey.sanitize(activeGridCacheKey.value)
    val gridLabel = activeGridDisplayLabel.value

    val teleportCount = when (scope) {
        ClearHistoryScope.ACTIVE_GRID -> recentTeleportLocations.value.size
        ClearHistoryScope.ALL_GRIDS -> prefs.countAllRecentTeleportLocations()
    }

    val searchIndexCount = when (scope) {
        ClearHistoryScope.ACTIVE_GRID -> appSearchIndexManager.indexedDocumentCount(activeKey)
        ClearHistoryScope.ALL_GRIDS -> appSearchIndexManager.indexedDocumentCount(gridCacheKey = null)
    }

    val chatMessageCount = runCatching {
        loadChatLogWindow(limit = 1).totalStoredCount
    }.getOrDefault(0)

    val lindenCount = maxOf(
        lindenLedger.ledgerEntries.value.size,
        runCatching { lindenLedgerStore.loadAll(activeAccountKey()).size }.getOrDefault(0),
    )

    val _ = runCatching { val _ = webViewStorage.refreshStorageSnapshot() }
    val webViewSnapshot = webViewStorage.cachedStorageSnapshot()
    val webViewBytes = when (scope) {
        ClearHistoryScope.ACTIVE_GRID -> {
            if (webViewSnapshot.perGridBytes.containsKey(activeKey)) {
                webViewSnapshot.perGridBytes[activeKey] ?: 0L
            } else if (webViewSnapshot.perGridBytes.isEmpty()) {
                webViewSnapshot.totalBytes
            } else {
                0L
            }
        }

        ClearHistoryScope.ALL_GRIDS -> webViewSnapshot.totalBytes
    }.coerceAtLeast(0L)

    val passwordsCount = savedPasswordCount.value

    ClearHistoryCountsSnapshot(
        scope = scope,
        activeGridLabel = gridLabel,
        teleportHistoryCount = teleportCount,
        systemSearchIndexCount = searchIndexCount,
        chatLogMessageCount = chatMessageCount,
        lindenTransactionCount = lindenCount,
        webViewBytes = webViewBytes,
        savedPasswordCount = passwordsCount,
    )
}

/**
 * Clears ONLY the personal-history categories checked in [request] in deterministic sequence,
 * refreshes live UI state flows, and returns a [ClearHistoryResult] without wiping 3D texture,
 * mesh, outfit lookbook, or offline inventory caches.
 */
suspend fun ViewerHost.clearSelectedHistory(
    request: ClearHistoryRequest,
): ClearHistoryResult = withContext(Dispatchers.IO) {
    val gridLabel = activeGridDisplayLabel.value
    if (request.categories.isEmpty()) {
        return@withContext ClearHistoryResult(
            scope = request.scope,
            clearedCategories = emptySet(),
            activeGridLabel = gridLabel,
        )
    }

    val activeKey = GridCacheKey.sanitize(activeGridCacheKey.value)
    val cleared = LinkedHashSet<ClearHistoryCategory>()
    val failed = LinkedHashSet<ClearHistoryCategory>()

    if (ClearHistoryCategory.TELEPORT_HISTORY in request.categories) {
        runClearCategory(ClearHistoryCategory.TELEPORT_HISTORY, cleared, failed) {
            when (request.scope) {
                ClearHistoryScope.ACTIVE_GRID -> clearRecentTeleportLocations()

                ClearHistoryScope.ALL_GRIDS -> {
                    prefs.clearAllRecentTeleportLocations()
                    recentTeleportLocations.value = emptyList()
                }
            }
            true
        }
    }

    if (ClearHistoryCategory.SYSTEM_SEARCH_INDEX in request.categories) {
        runClearCategory(ClearHistoryCategory.SYSTEM_SEARCH_INDEX, cleared, failed) {
            val ok = when (request.scope) {
                ClearHistoryScope.ACTIVE_GRID -> {
                    cancelPendingAppSearchSyncsForGrid(activeKey)
                    appSearchIndexManager.clearGrid(activeKey)
                }

                ClearHistoryScope.ALL_GRIDS -> {
                    cancelAllPendingAppSearchSyncsAndJoin()
                    appSearchIndexManager.clearAll()
                }
            }
            if (!ok) {
                val _ = runCatching {
                    val _ = Log.w(
                        CLEAR_HISTORY_LOG_TAG,
                        "AppSearch clear returned false for scope=${request.scope}",
                    )
                }
            }
            ok
        }
    }

    if (ClearHistoryCategory.CHAT_IM_LOGS in request.categories) {
        runClearCategory(ClearHistoryCategory.CHAT_IM_LOGS, cleared, failed) {
            clearChatLogs()
            true
        }
    }

    if (ClearHistoryCategory.LINDEN_TRANSACTIONS in request.categories) {
        runClearCategory(ClearHistoryCategory.LINDEN_TRANSACTIONS, cleared, failed) {
            clearLindenLedger()
            true
        }
    }

    if (ClearHistoryCategory.WEB_MEDIA_COOKIES in request.categories) {
        runClearCategory(ClearHistoryCategory.WEB_MEDIA_COOKIES, cleared, failed) {
            when (request.scope) {
                ClearHistoryScope.ACTIVE_GRID -> clearActiveGridWebViewStorage()
                ClearHistoryScope.ALL_GRIDS -> clearAllGridsWebViewStorage()
            }
            true
        }
    }

    if (ClearHistoryCategory.SAVED_PASSWORDS in request.categories) {
        runClearCategory(ClearHistoryCategory.SAVED_PASSWORDS, cleared, failed) {
            clearAllSavedPasswords()
            true
        }
    }

    ClearHistoryResult(
        scope = request.scope,
        clearedCategories = cleared.toSet(),
        activeGridLabel = gridLabel,
        failedCategories = failed.toSet(),
    )
}

private suspend inline fun runClearCategory(
    category: ClearHistoryCategory,
    cleared: MutableSet<ClearHistoryCategory>,
    failed: MutableSet<ClearHistoryCategory>,
    block: () -> Boolean,
) {
    val succeeded = try {
        block()
    } catch (ce: CancellationException) {
        throw ce
    } catch (t: Throwable) {
        val _ = runCatching {
            val _ = Log.w(CLEAR_HISTORY_LOG_TAG, "Failed to clear $category", t)
        }
        false
    }
    if (succeeded) {
        val _ = cleared.add(category)
    } else {
        val _ = failed.add(category)
    }
}
