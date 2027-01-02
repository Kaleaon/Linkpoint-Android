package app.linkpoint.viewer

import app.linkpoint.core.model.HypergridPassportEntry
import app.linkpoint.core.model.HypergridPassportReducer
import app.linkpoint.core.model.HypergridPassportSnapshot
import app.linkpoint.core.tools.SlurlParser
import app.linkpoint.viewer.data.HypergridPassportStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Coordinates per-account OpenSim Hypergrid Passport state, asynchronous disk hydration,
 * automatic recording of completed cross-grid arrivals, favorite pinning, and local clearing.
 */
class HypergridPassportController(
    private val store: HypergridPassportStore,
    private val clock: () -> Long = System::currentTimeMillis,
    private val scope: CoroutineScope? = null,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val _state = MutableStateFlow(HypergridPassportSnapshot())
    val state: StateFlow<HypergridPassportSnapshot> = _state.asStateFlow()

    private val snapshotStore = AsyncAccountSnapshotStore(
        loadFromDisk = store::load,
        saveToDisk = store::save,
        clearAccountOnDisk = store::clearAccount,
        clearGridOnDisk = store::clearGrid,
        matchesGrid = HypergridPassportStore::matchesGrid,
        currentSnapshot = { _state.value },
        publishSnapshot = { snapshot, _ -> _state.value = snapshot },
        onAccountCleared = { _state.value = HypergridPassportSnapshot() },
        onDehydrated = { _state.value = HypergridPassportSnapshot() },
        scope = scope,
        ioDispatcher = ioDispatcher,
    )

    val isAccountBound: Boolean
        get() = snapshotStore.isAccountBound

    fun bindAccount(accountScope: String) {
        snapshotStore.bindAccount(accountScope)
    }

    fun ensureHydrated() {
        snapshotStore.ensureHydrated()
    }

    /** Records a completed cross-grid Hypergrid arrival into the bound account's passport. */
    fun recordCrossGridArrival(
        gridHost: String,
        regionName: String,
        x: Int = SlurlParser.DEFAULT_X,
        y: Int = SlurlParser.DEFAULT_Y,
        z: Int = SlurlParser.DEFAULT_Z,
    ) {
        val cleanHost = gridHost.trim()
        val cleanRegion = regionName.trim()
        if (cleanHost.isEmpty() || cleanRegion.isEmpty()) return
        val now = clock()
        val _ = snapshotStore.mutate { snap ->
            HypergridPassportReducer.recordArrival(
                snapshot = snap,
                gridHost = cleanHost,
                regionName = cleanRegion,
                x = x,
                y = y,
                z = z,
                nowMs = now,
            )
        }
    }

    fun togglePin(entryId: String) {
        val _ = snapshotStore.mutate { snap ->
            HypergridPassportReducer.togglePin(snap, entryId)
        }
    }

    fun removeEntry(entryId: String) {
        val _ = snapshotStore.mutate { snap ->
            HypergridPassportReducer.removeEntry(snap, entryId)
        }
    }

    fun restoreEntry(entry: HypergridPassportEntry) {
        val _ = snapshotStore.mutate { snap ->
            HypergridPassportReducer.restoreEntry(snap, entry)
        }
    }

    fun clearAll() {
        val _ = snapshotStore.mutate { HypergridPassportReducer.clearAll() }
    }

    fun reset() {
        snapshotStore.reset()
    }

    internal fun evictAccountInMemory(accountScope: String) {
        snapshotStore.evictAccountInMemory(accountScope)
    }

    fun clearAccount(accountScope: String) {
        snapshotStore.clearAccount(accountScope)
    }

    suspend fun clearAccountAndAwait(accountScope: String) {
        snapshotStore.clearAccountAndAwait(accountScope)
    }

    fun clearGrid(gridCacheKey: String) {
        snapshotStore.clearGrid(gridCacheKey)
    }

    suspend fun clearGridAndAwait(gridCacheKey: String) {
        snapshotStore.clearGridAndAwait(gridCacheKey)
    }
}
