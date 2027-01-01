package app.linkpoint.viewer

import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.data.OfflineInventorySnapshotStore
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.util.UUID

internal fun ViewerHostRenderDomainImpl.scheduleOutfitAppearanceSnapshotCaptureImpl(
    folderId: UUID,
    accountScope: String,
    canonicalGridKey: String,
    delayMs: Long,
): Job {
    with(runtime.host) {
        val targetScope = accountScope.trim()
        val targetGridKey = canonicalGridKey.trim()
        return trackLookbookWriteJob(targetScope) { epoch ->
            if (delayMs > 0L) {
                delay(delayMs)
            }
            if (!currentCoroutineContext().isActive) return@trackLookbookWriteJob
            if (runtime.session.state.value != ConnectionState.CONNECTED) return@trackLookbookWriteJob
            val currentScope = resolveActiveLookbookScopeOrNull()
            if (currentScope != null && (currentScope.first != targetScope || currentScope.second != targetGridKey)) {
                return@trackLookbookWriteJob
            }
            val _ = captureOutfitAppearanceSnapshot(
                folderId = folderId,
                accountScope = targetScope,
                canonicalGridKey = targetGridKey,
                expectedEpoch = epoch,
            )
        }
    }
}

internal fun ViewerHostRenderDomainImpl.cancelPendingInventorySnapshotWritesForAccountImpl(
    accountScope: String,
) {
    val normalizedScope = accountScope.trim()
    if (normalizedScope.isEmpty()) return
    val jobsToCancel = synchronized(runtime.inventorySnapshotJobsLock) {
        runtime.pendingInventorySnapshotJobsByAccount.remove(normalizedScope)?.map { it.job }.orEmpty()
    }
    for (job in jobsToCancel) {
        job.cancel()
    }
}

internal fun ViewerHostRenderDomainImpl.cancelPendingInventorySnapshotWritesForGridImpl(
    gridCacheKey: String,
    includeClosingSnapshots: Boolean = true,
) {
    val safeGrid = GridCacheKey.sanitize(gridCacheKey)
    val jobsToCancel = synchronized(runtime.inventorySnapshotJobsLock) {
        val matchingScopes = runtime.pendingInventorySnapshotJobsByAccount.keys.filter { scopeKey ->
            OfflineInventorySnapshotStore.matchesGrid(scopeKey, safeGrid)
        }
        val collected = ArrayList<Job>()
        for (scopeKey in matchingScopes) {
            val entries = runtime.pendingInventorySnapshotJobsByAccount[scopeKey] ?: continue
            if (includeClosingSnapshots) {
                val _ = runtime.pendingInventorySnapshotJobsByAccount.remove(scopeKey)
                for (entry in entries) {
                    val _ = collected.add(entry.job)
                }
            } else {
                val iterator = entries.iterator()
                while (iterator.hasNext()) {
                    val entry = iterator.next()
                    if (!entry.isClosingSnapshot) {
                        iterator.remove()
                        val _ = collected.add(entry.job)
                    }
                }
                if (entries.isEmpty()) {
                    val _ = runtime.pendingInventorySnapshotJobsByAccount.remove(scopeKey)
                }
            }
        }
        collected
    }
    for (job in jobsToCancel) {
        job.cancel()
    }
}

internal fun ViewerHostRenderDomainImpl.cancelAllPendingInventorySnapshotWritesImpl() {
    val jobsToCancel = synchronized(runtime.inventorySnapshotJobsLock) {
        val collected = ArrayList<Job>()
        for (jobs in runtime.pendingInventorySnapshotJobsByAccount.values) {
            for (entry in jobs) {
                val _ = collected.add(entry.job)
            }
        }
        runtime.pendingInventorySnapshotJobsByAccount.clear()
        collected
    }
    for (job in jobsToCancel) {
        job.cancel()
    }
}
