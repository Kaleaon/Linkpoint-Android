package app.linkpoint.core

import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.serialization.json.put
import java.util.UUID

internal fun ViewerSession.nextInventoryCallbackId(): Long {
    val next = inventoryCallbackSeq.getAndIncrement() and 0xFFFFFFFFL
    return if (next == 0L) (inventoryCallbackSeq.getAndIncrement() and 0xFFFFFFFFL).coerceAtLeast(1L) else next
}

internal fun ViewerSession.registerPendingCreation(entry: PendingInventoryCreation) {
    pendingCreations += entry
    while (pendingCreations.size > 64) {
        pendingCreations.removeAt(0)
    }
}

internal fun ViewerSession.registerPendingInventoryUpdate(entry: PendingInventoryUpdate) {
    pendingInventoryUpdates += entry
    while (pendingInventoryUpdates.size > 64) {
        pendingInventoryUpdates.removeAt(0)
    }
}

internal fun ViewerSession.resolveLiveInventoryDelivery(
    folders: List<InventoryFolder>,
    items: List<InventoryItem>,
    callbackIds: List<Long>,
    transactionId: UUID,
) {
    val replaceIds = LinkedHashSet<UUID>()
    val matchedCompletions = ArrayList<Pair<CompletableDeferred<InventoryItem>, InventoryItem>>()
    for ((index, item) in items.withIndex()) {
        val cbId = callbackIds.getOrNull(index) ?: 0L
        val matchedCreation = matchPendingInventoryCreation(pendingCreations, item, cbId, transactionId)
        if (matchedCreation != null) {
            pendingCreations.remove(matchedCreation)
            if (matchedCreation.syntheticItemId != Messages.NULL_UUID && matchedCreation.syntheticItemId != item.id) {
                replaceIds += matchedCreation.syntheticItemId
            }
            matchedCreation.deferred?.let { matchedCompletions += it to item }
        }
        val matchedUpdate = pendingInventoryUpdates.firstOrNull { pending ->
            // A callback/transaction alone is not proof that this particular item's
            // asset binding persisted. Ignore other rows and metadata-only deliveries;
            // the pending update can still complete from an exact later row or refresh.
            item.id == pending.itemId &&
                item.assetId != null && item.assetId != Messages.NULL_UUID &&
                (
                    (cbId != 0L && pending.callbackId == cbId) ||
                        (transactionId != Messages.NULL_UUID && pending.transactionId == transactionId) ||
                        item.assetId == pending.expectedAssetId
                    )
        }
        if (matchedUpdate != null) {
            pendingInventoryUpdates.remove(matchedUpdate)
            matchedCompletions += matchedUpdate.deferred to item
        }
    }
    mergeLiveInventoryUpdate(
        folders = folders,
        items = items,
        replaceItemIds = replaceIds,
    )
    for ((deferred, item) in matchedCompletions) {
        val _ = deferred.complete(item)
    }
}

internal fun ViewerSession.markInventoryFolderStale(vararg folderIds: UUID?) {
    val toInvalidate = folderIds.filterNotNull().filter { it != Messages.NULL_UUID }.toSet()
    if (toInvalidate.isEmpty()) return
    updateInventoryState { st, _ ->
        if (toInvalidate.none { it in st.loaded }) st else st.copy(loaded = st.loaded - toInvalidate)
    }
}

internal fun ViewerSession.clearPendingNoCopyRezzes() {
    val entries = pendingNoCopyRezzes.values.toList()
    pendingNoCopyRezzes.clear()
    for (entry in entries) {
        entry.reconcileJob.cancel()
    }
}

internal fun ViewerSession.clearPendingNoCopyRezzesForFolders(folderIds: Collection<UUID>, callerJob: Job? = null) {
    if (folderIds.isEmpty() || pendingNoCopyRezzes.isEmpty()) return
    val refreshed = folderIds.toSet()
    for ((itemId, entry) in pendingNoCopyRezzes.entries) {
        if (entry.parentId in refreshed && pendingNoCopyRezzes.remove(itemId, entry)) {
            if (!entry.inReconcileFetch && entry.reconcileJob !== callerJob) {
                entry.reconcileJob.cancel()
            }
        }
    }
}

internal fun ViewerSession.scheduleNoCopyRezReconcile(resolved: InventoryItem) {
    val itemId = resolved.id
    val parentId = resolved.parentId
    markInventoryFolderStale(parentId)
    lateinit var entry: PendingNoCopyRez
    val job = scope.launch(start = CoroutineStart.LAZY) {
        try {
            val delayMs = noCopyRezReconcileDelayMs
            if (delayMs > 0L) {
                delay(delayMs)
            }
            if (state.value == ConnectionState.CONNECTED && parentId != Messages.NULL_UUID) {
                entry.inReconcileFetch = true
                fetchInventoryFolder(parentId, force = true)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            // Best-effort reconciliation; parent folder remains marked stale for UI/manual retry.
        } finally {
            val _ = pendingNoCopyRezzes.remove(itemId, entry)
        }
    }
    entry = PendingNoCopyRez(
        itemId = itemId,
        parentId = parentId,
        reconcileJob = job,
    )
    pendingNoCopyRezzes.put(itemId, entry)?.reconcileJob?.cancel()
    val _ = job.start()
}
