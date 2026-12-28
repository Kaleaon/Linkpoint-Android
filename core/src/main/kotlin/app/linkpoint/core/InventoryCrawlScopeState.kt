package app.linkpoint.core

import app.linkpoint.core.model.InventoryCrawlProgress
import app.linkpoint.core.model.InventoryState
import kotlinx.coroutines.Job

/**
 * Snapshot of the live crawl scope resolved from [InventoryCrawlScopeState].
 */
internal data class InventoryCrawlScopeSnapshot(
    val essentialOnly: Boolean,
    val includeLibrary: Boolean,
)

/**
 * Synchronized state for an active background inventory crawl.
 *
 * Coordinates monotonic in-place scope escalation (`essentialOnly` widening from `true` to
 * `null`/`false` and `includeLibrary` widening from `false` to `true`) with job launch,
 * empty-wave exit, `finally` cleanup, and [ViewerSessionInventoryFetchHandler.stopInventoryCrawl]
 * so escalations arriving mid-crawl or at the exit boundary are never dropped.
 */
internal class InventoryCrawlScopeState {
    private val lock = Any()
    private var activeEssentialOnly: Boolean? = null
    private var activeIncludeLibrary: Boolean = false

    fun mergeEssentialOnly(current: Boolean?, incoming: Boolean?): Boolean? = when {
        current == false || incoming == false -> false
        current == null || incoming == null -> null
        else -> true
    }

    /**
     * Either escalates an already active/pending crawl in place (returning `null`) or resets live
     * scope fields and launches a new crawl job via [createJob] under the crawl state lock.
     */
    fun escalateOrLaunch(
        session: ViewerSession,
        essentialOnly: Boolean?,
        includeLibrary: Boolean,
        createJob: () -> Job,
    ): Job? = synchronized(lock) {
        val existing = session.inventoryCrawlJob
        if (existing != null && !existing.isCompleted && !existing.isCancelled) {
            activeEssentialOnly = mergeEssentialOnly(activeEssentialOnly, essentialOnly)
            activeIncludeLibrary = activeIncludeLibrary || includeLibrary
            null
        } else {
            activeEssentialOnly = essentialOnly
            activeIncludeLibrary = includeLibrary
            val newJob = createJob()
            session.inventoryCrawlJob = newJob
            newJob
        }
    }

    fun currentScope(session: ViewerSession): InventoryCrawlScopeSnapshot = synchronized(lock) {
        InventoryCrawlScopeSnapshot(
            essentialOnly = activeEssentialOnly ?: !session.tierDefaults.inventoryAutoCrawlAllFolders,
            includeLibrary = activeIncludeLibrary,
        )
    }

    fun currentIncludeLibrary(): Boolean = synchronized(lock) { activeIncludeLibrary }

    /**
     * Atomically checks whether the crawl loop may exit on an empty wave. If the skeleton version
     * or live scope changed since the wave was built, returns `false` so the loop continues.
     * Otherwise clears [ViewerSession.inventoryCrawlJob] (if still owned by [currentJob]) and
     * invokes [onExit] under the lock before returning `true`.
     */
    fun tryExitOnEmptyWave(
        session: ViewerSession,
        currentJob: Job?,
        observedSkeletonVersion: Long,
        observedEssentialOnly: Boolean?,
        observedIncludeLibrary: Boolean?,
        onExit: (includeLibrary: Boolean) -> Unit,
    ): Boolean = synchronized(lock) {
        val currentEssentialOnly = activeEssentialOnly ?: !session.tierDefaults.inventoryAutoCrawlAllFolders
        val currentIncludeLibrary = activeIncludeLibrary
        if (session.folderSkeletonVersion != observedSkeletonVersion ||
            currentEssentialOnly != observedEssentialOnly ||
            currentIncludeLibrary != observedIncludeLibrary
        ) {
            false
        } else {
            if (currentJob != null && session.inventoryCrawlJob === currentJob) {
                session.inventoryCrawlJob = null
                activeEssentialOnly = null
                onExit(currentIncludeLibrary)
            }
            true
        }
    }

    /**
     * Cleans up [ViewerSession.inventoryCrawlJob] in the crawl coroutine's `finally` block only if
     * [currentJob] still owns the active crawl slot, preventing a finishing job from overwriting a
     * newer crawl job's state or progress.
     */
    fun completeJobIfOwner(
        session: ViewerSession,
        currentJob: Job?,
        onComplete: (includeLibrary: Boolean) -> Unit,
    ) {
        synchronized(lock) {
            if (currentJob != null && session.inventoryCrawlJob === currentJob) {
                session.inventoryCrawlJob = null
                activeEssentialOnly = null
                onComplete(activeIncludeLibrary)
            }
        }
    }

    /**
     * Detaches the active crawl job, resets the `essentialOnly` override, emits stopped progress
     * under the lock, and returns the detached [Job] so the caller can cancel it outside the lock.
     */
    fun detachForStop(
        session: ViewerSession,
        onStopped: (includeLibrary: Boolean) -> Unit,
    ): Job? = synchronized(lock) {
        val job = session.inventoryCrawlJob
        session.inventoryCrawlJob = null
        activeEssentialOnly = null
        onStopped(activeIncludeLibrary)
        job
    }
}

internal fun ViewerSession.emitInventoryCrawlProgress(
    snapshot: InventoryState,
    isCrawling: Boolean,
    includeLibrary: Boolean,
) {
    _inventoryCrawlProgress.value = buildInventoryCrawlProgress(
        snapshot = snapshot,
        isCrawling = isCrawling,
        includeLibrary = includeLibrary,
        indexedItems = currentIndexedItemCount(snapshot),
    )
}

internal fun buildInventoryCrawlProgress(
    snapshot: InventoryState,
    isCrawling: Boolean,
    includeLibrary: Boolean,
    indexedItems: Int,
): InventoryCrawlProgress = if (includeLibrary) {
    val total = snapshot.folders.size
    val loaded = (total - snapshot.unloadedFolderCount - snapshot.unloadedLibraryFolderCount).coerceIn(0, total)
    InventoryCrawlProgress(
        isCrawling = isCrawling,
        loadedFolders = loaded,
        totalFolders = total,
        indexedItems = indexedItems,
    )
} else {
    InventoryCrawlProgress(
        isCrawling = isCrawling,
        loadedFolders = snapshot.loadedPersonalFolderCount(),
        totalFolders = snapshot.personalFolderCount(),
        indexedItems = indexedItems,
    )
}
