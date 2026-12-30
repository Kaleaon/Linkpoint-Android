package app.linkpoint.viewer

import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.RegionTrackerLookupResult
import app.linkpoint.viewer.data.RegionTrackerReducer
import app.linkpoint.viewer.data.RegionTrackerSnapshot
import app.linkpoint.viewer.data.RegionTrackerStore
import app.linkpoint.viewer.ui.RegionTrackerSortMode
import app.linkpoint.viewer.ui.TrackRegionResult
import app.linkpoint.viewer.ui.TrackedRegionEntry
import app.linkpoint.viewer.ui.TrackedRegionItem
import app.linkpoint.viewer.ui.TrackedRegionLiveState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Immutable UI state exposed by [RegionTrackerController] to the Places Region Tracker tab and World Map. */
data class RegionTrackerUiState(
    val items: List<TrackedRegionItem> = emptyList(),
    val sortMode: RegionTrackerSortMode = RegionTrackerSortMode.AGENTS,
    val isRefreshing: Boolean = false,
    val lastRefreshedAtMs: Long? = null,
    val autoRefreshIntervalSec: Int = RegionTrackerController.AUTO_REFRESH_INTERVAL_SEC,
    val maxTrackedRegions: Int = RegionTrackerReducer.MAX_TRACKED_REGIONS,
) {
    fun entryForRegion(regionName: String): TrackedRegionEntry? {
        val key = RegionTrackerReducer.regionKey(regionName)
        if (key.isEmpty()) return null
        return items.firstOrNull { RegionTrackerReducer.regionKey(it.entry.regionName) == key }?.entry
    }
}

/**
 * Coordinates per-account/per-grid tracked regions, serialized `MapNameRequest` refresh passes
 * that yield to active World Map searches and teleports, and 60-second foreground polling while
 * the Region Tracker tab is visible and connected.
 */
class RegionTrackerController(
    private val store: RegionTrackerStore,
    private val isConnectedProvider: () -> Boolean,
    private val queryRegionByNameIfIdle: suspend (String) -> RegionTrackerLookupResult,
    private val clock: () -> Long = System::currentTimeMillis,
    private val scope: CoroutineScope? = null,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val pollIntervalMs: Long = AUTO_REFRESH_INTERVAL_MS,
    private val interRequestDelayMs: Long = DEFAULT_INTER_REQUEST_DELAY_MS,
    private val yieldRetryDelayMs: Long = DEFAULT_YIELD_RETRY_DELAY_MS,
) {
    private var openPanelCount: Int = 0
    private var persistedEntries: List<TrackedRegionEntry> = emptyList()
    private var currentSortMode: RegionTrackerSortMode = RegionTrackerSortMode.AGENTS
    private val liveByKey = LinkedHashMap<String, TrackedRegionLiveState>()
    private var isRefreshingFlag: Boolean = false
    private var lastRefreshedAtMsValue: Long? = null
    private var trackerVisible: Boolean = false

    private val refreshMutex = Mutex()
    private var pollingJob: Job? = null
    private var manualRefreshJob: Job? = null

    private val _state = MutableStateFlow(RegionTrackerUiState())
    val state: StateFlow<RegionTrackerUiState> = _state.asStateFlow()

    private val snapshotStore = AsyncAccountSnapshotStore(
        loadFromDisk = store::load,
        saveToDisk = store::save,
        clearAccountOnDisk = store::clearAccount,
        clearGridOnDisk = store::clearGrid,
        matchesGrid = RegionTrackerStore::matchesGrid,
        currentSnapshot = {
            RegionTrackerSnapshot(
                entries = persistedEntries,
                sortMode = currentSortMode,
            )
        },
        publishSnapshot = { snapshot, _ ->
            persistedEntries = snapshot.entries
            currentSortMode = snapshot.sortMode
            val validKeys = snapshot.entries.map { RegionTrackerReducer.regionKey(it.regionName) }.toHashSet()
            liveByKey.keys.retainAll(validKeys)
            publishUiStateLocked()
        },
        onAccountCleared = {
            stopPollingLocked()
            persistedEntries = emptyList()
            currentSortMode = RegionTrackerSortMode.AGENTS
            liveByKey.clear()
            isRefreshingFlag = false
            lastRefreshedAtMsValue = null
            publishUiStateLocked()
        },
        onDehydrated = {
            stopPollingLocked()
            persistedEntries = emptyList()
            currentSortMode = RegionTrackerSortMode.AGENTS
            liveByKey.clear()
            isRefreshingFlag = false
            lastRefreshedAtMsValue = null
            publishUiStateLocked()
        },
        scope = scope,
        ioDispatcher = ioDispatcher,
    )

    val isAccountBound: Boolean
        get() = snapshotStore.isAccountBound

    fun bindAccount(accountScope: String) {
        synchronized(snapshotStore.lock) {
            stopPollingLocked()
            liveByKey.clear()
            lastRefreshedAtMsValue = null
            isRefreshingFlag = false
            snapshotStore.bindAccount(accountScope)
            if (trackerVisible && isConnectedProvider()) {
                snapshotStore.ensureHydrated()
                startPollingLocked()
            }
        }
    }

    fun ensureHydrated() {
        snapshotStore.ensureHydrated()
    }

    fun onPanelOpened() {
        synchronized(snapshotStore.lock) {
            openPanelCount += 1
            snapshotStore.ensureHydrated()
        }
    }

    fun onPanelClosed() {
        synchronized(snapshotStore.lock) {
            openPanelCount = (openPanelCount - 1).coerceAtLeast(0)
        }
    }

    /**
     * Updates whether the Region Tracker tab is actively visible in the foreground while connected.
     * Immediately starts a 60-second foreground polling loop when `visible && isConnected`, and
     * immediately cancels polling when hidden, backgrounded, or disconnected.
     */
    fun onTrackerVisibilityChanged(visible: Boolean, isConnected: Boolean) {
        synchronized(snapshotStore.lock) {
            trackerVisible = visible
            if (visible) {
                snapshotStore.ensureHydrated()
            }
            if (visible && isConnected) {
                if (pollingJob?.isActive != true) {
                    startPollingLocked()
                }
            } else {
                stopPollingLocked()
            }
        }
    }

    /** Triggers an immediate manual serialized refresh if connected. */
    fun refreshNow() {
        val activeScope = scope ?: return
        synchronized(snapshotStore.lock) {
            snapshotStore.ensureHydrated()
            if (!isConnectedProvider()) return
            manualRefreshJob?.cancel()
            manualRefreshJob = activeScope.launch(ioDispatcher) {
                refreshAllSerialized()
            }
        }
    }

    /** Adds a new tracked region or updates its label/coordinates if already tracked. */
    fun trackRegion(
        regionName: String,
        customLabel: String = "",
        gridX: Int? = null,
        gridY: Int? = null,
    ): TrackRegionResult {
        var outcome = TrackRegionResult.INVALID_NAME
        synchronized(snapshotStore.lock) {
            val current = RegionTrackerSnapshot(entries = persistedEntries, sortMode = currentSortMode)
            val (_, immediateResult) = RegionTrackerReducer.addOrUpdate(
                snapshot = current,
                regionName = regionName,
                customLabel = customLabel,
                gridX = gridX,
                gridY = gridY,
                nowMs = clock(),
            )
            outcome = immediateResult
            if (immediateResult == TrackRegionResult.ADDED || immediateResult == TrackRegionResult.UPDATED) {
                snapshotStore.mutate { snap ->
                    val (next, result) = RegionTrackerReducer.addOrUpdate(
                        snapshot = snap,
                        regionName = regionName,
                        customLabel = customLabel,
                        gridX = gridX,
                        gridY = gridY,
                        nowMs = clock(),
                    )
                    outcome = result
                    next
                }
            }
        }
        if ((outcome == TrackRegionResult.ADDED || outcome == TrackRegionResult.UPDATED) &&
            trackerVisible &&
            isConnectedProvider()
        ) {
            refreshNow()
        }
        return outcome
    }

    /** Updates the optional custom label for an already tracked region. */
    fun updateLabel(regionName: String, customLabel: String) {
        synchronized(snapshotStore.lock) {
            snapshotStore.mutate { snap ->
                RegionTrackerReducer.updateLabel(snap, regionName, customLabel)
            }
        }
    }

    /** Removes a region from the watchlist. */
    fun removeRegion(regionName: String) {
        synchronized(snapshotStore.lock) {
            val key = RegionTrackerReducer.regionKey(regionName)
            liveByKey.remove(key)
            snapshotStore.mutate { snap ->
                RegionTrackerReducer.remove(snap, regionName)
            }
        }
    }

    /** Changes and persists the active watchlist sort mode. */
    fun setSortMode(sortMode: RegionTrackerSortMode) {
        synchronized(snapshotStore.lock) {
            snapshotStore.mutate { snap ->
                RegionTrackerReducer.setSortMode(snap, sortMode)
            }
        }
    }

    fun isRegionTracked(regionName: String): Boolean {
        val key = RegionTrackerReducer.regionKey(regionName)
        if (key.isEmpty()) return false
        synchronized(snapshotStore.lock) {
            return persistedEntries.any { RegionTrackerReducer.regionKey(it.regionName) == key }
        }
    }

    /**
     * Executes one serialized sequential refresh pass across all currently tracked regions.
     * Yields without corrupting or falsely marking regions Offline when World Map search or
     * teleport lookups are busy.
     */
    suspend fun refreshAllSerialized() {
        refreshMutex.withLock {
            if (!isConnectedProvider()) return
            val targets = synchronized(snapshotStore.lock) {
                if (persistedEntries.isEmpty()) {
                    emptyList()
                } else {
                    isRefreshingFlag = true
                    publishUiStateLocked()
                    persistedEntries.toList()
                }
            }
            if (targets.isEmpty()) return
            var completedAny = false
            try {
                for ((idx, entry) in targets.withIndex()) {
                    if (!isConnectedProvider()) break
                    if (idx > 0 && interRequestDelayMs > 0L) {
                        delay(interRequestDelayMs)
                    }
                    val result = queryWithYieldBackoff(entry.regionName)
                    if (!isConnectedProvider()) break
                    when (result) {
                        is RegionTrackerLookupResult.Found -> {
                            val now = clock()
                            val live = RegionTrackerReducer.mapBlockToLiveState(result.block, now)
                            applyLiveResult(entry.regionName, live)
                            completedAny = true
                        }

                        RegionTrackerLookupResult.NotFound -> {
                            val now = clock()
                            val live = RegionTrackerReducer.mapBlockToLiveState(null, now)
                            applyLiveResult(entry.regionName, live)
                            completedAny = true
                        }

                        RegionTrackerLookupResult.Yielded -> {
                            // Preserve prior live state rather than writing a false Offline verdict.
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } finally {
                synchronized(snapshotStore.lock) {
                    isRefreshingFlag = false
                    if (completedAny) {
                        lastRefreshedAtMsValue = clock()
                    }
                    publishUiStateLocked()
                }
            }
        }
    }

    private suspend fun queryWithYieldBackoff(regionName: String): RegionTrackerLookupResult {
        var attempt = 0
        while (attempt <= MAX_YIELD_RETRIES) {
            if (!isConnectedProvider()) return RegionTrackerLookupResult.Yielded
            val result = queryRegionByNameIfIdle(regionName)
            if (result != RegionTrackerLookupResult.Yielded) return result
            if (attempt == MAX_YIELD_RETRIES) return RegionTrackerLookupResult.Yielded
            if (yieldRetryDelayMs > 0L) {
                delay(yieldRetryDelayMs)
            }
            attempt += 1
        }
        return RegionTrackerLookupResult.Yielded
    }

    private fun applyLiveResult(regionName: String, live: TrackedRegionLiveState) {
        synchronized(snapshotStore.lock) {
            val key = RegionTrackerReducer.regionKey(regionName)
            if (persistedEntries.none { RegionTrackerReducer.regionKey(it.regionName) == key }) return
            liveByKey[key] = live
            val gx = live.gridX
            val gy = live.gridY
            if (gx != null && gy != null) {
                val existing = persistedEntries.firstOrNull { RegionTrackerReducer.regionKey(it.regionName) == key }
                if (existing != null && (existing.lastGridX != gx || existing.lastGridY != gy)) {
                    snapshotStore.mutate { snap ->
                        RegionTrackerReducer.updateCoordinates(snap, regionName, gx, gy)
                    }
                    return
                }
            }
            publishUiStateLocked()
        }
    }

    private fun startPollingLocked() {
        val activeScope = scope ?: return
        pollingJob?.cancel()
        pollingJob = activeScope.launch(ioDispatcher) {
            while (isActive && trackerVisible && isConnectedProvider()) {
                refreshAllSerialized()
                if (!isActive || !trackerVisible || !isConnectedProvider()) break
                delay(pollIntervalMs)
            }
        }
    }

    private fun stopPollingLocked() {
        pollingJob?.cancel()
        pollingJob = null
        manualRefreshJob?.cancel()
        manualRefreshJob = null
    }

    private fun publishUiStateLocked() {
        val combined = persistedEntries.map { entry ->
            val key = RegionTrackerReducer.regionKey(entry.regionName)
            TrackedRegionItem(
                entry = entry,
                live = liveByKey[key] ?: TrackedRegionLiveState(),
            )
        }
        val sorted = RegionTrackerReducer.sortItems(combined, currentSortMode)
        _state.value = RegionTrackerUiState(
            items = sorted,
            sortMode = currentSortMode,
            isRefreshing = isRefreshingFlag,
            lastRefreshedAtMs = lastRefreshedAtMsValue,
            autoRefreshIntervalSec = (pollIntervalMs / 1_000L).toInt().coerceAtLeast(1),
            maxTrackedRegions = RegionTrackerReducer.MAX_TRACKED_REGIONS,
        )
    }

    fun evictAccountInMemory(accountScope: String) {
        synchronized(snapshotStore.lock) {
            stopPollingLocked()
            snapshotStore.evictAccountInMemory(accountScope)
        }
    }

    suspend fun clearAccountAndAwait(accountScope: String) {
        snapshotStore.clearAccountAndAwait(accountScope)
    }

    suspend fun clearGridAndAwait(gridCacheKey: String) {
        snapshotStore.clearGridAndAwait(gridCacheKey)
    }

    fun reset() {
        synchronized(snapshotStore.lock) {
            stopPollingLocked()
            snapshotStore.reset()
        }
    }

    fun trimMemory(tier: MemoryTrimTier) {
        synchronized(snapshotStore.lock) {
            if (tier == MemoryTrimTier.MODERATE || openPanelCount > 0 || trackerVisible) return
            snapshotStore.dehydrate()
        }
    }

    companion object {
        const val AUTO_REFRESH_INTERVAL_SEC: Int = 60
        const val AUTO_REFRESH_INTERVAL_MS: Long = 60_000L
        const val DEFAULT_INTER_REQUEST_DELAY_MS: Long = 250L
        const val DEFAULT_YIELD_RETRY_DELAY_MS: Long = 500L
        private const val MAX_YIELD_RETRIES: Int = 2
    }
}
