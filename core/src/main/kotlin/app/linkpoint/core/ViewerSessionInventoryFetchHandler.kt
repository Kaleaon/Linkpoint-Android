package app.linkpoint.core

import app.linkpoint.core.ViewerSession.Companion.INVENTORY_FETCH_BATCH_SIZE
import app.linkpoint.core.ViewerSession.Companion.MAX_SUBTREE_PREFETCH_ITERATIONS
import app.linkpoint.core.inventory.InventoryFetchException
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.net.Incoming
import app.linkpoint.core.net.Messages
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

internal fun ViewerSession.inventoryCrawlQueueRebuildCountForTest(): Int = inventoryState.inventoryCrawlQueueRebuildCount.get()

internal fun ViewerSession.cancelPendingUdpFolderFetches() {
    inventoryState.pendingUdpFolderFetches.values.forEach { it.deferred.cancel() }
    inventoryState.pendingUdpFolderFetches.clear()
}

internal fun ViewerSession.onInventoryDescendents(m: Incoming.InventoryDescendents) {
    val pending = inventoryState.pendingUdpFolderFetches[m.folderId]
    if (pending != null) {
        val completed = synchronized(pending) {
            for (folder in m.folders) {
                if (folder.id != Messages.NULL_UUID && folder.id != m.folderId && folder.parentId == m.folderId) {
                    pending.folders[folder.id] = folder
                }
            }
            for (item in m.items) {
                if (item.id != Messages.NULL_UUID && item.parentId == m.folderId) {
                    pending.items[item.id] = item
                }
            }
            pending.version = m.version
            pending.descendents = m.descendents
            val totalUnique = pending.folders.size + pending.items.size
            if (m.descendents <= 0 || totalUnique >= m.descendents) {
                UdpFolderFetchResult(
                    folders = pending.folders.values.toList(),
                    items = pending.items.values.toList(),
                    version = pending.version,
                    descendents = pending.descendents,
                )
            } else {
                null
            }
        }
        if (completed != null) {
            pending.deferred.complete(completed)
        }
    } else if (m.folders.isNotEmpty() || m.items.isNotEmpty()) {
        mergeLiveInventoryUpdate(folders = m.folders, items = m.items)
        if (m.ownerId == agentId || m.ownerId == Messages.NULL_UUID) {
            val deliveredIds = buildList(m.folders.size + m.items.size) {
                for (folder in m.folders) {
                    if (folder.id != Messages.NULL_UUID) add(folder.id)
                }
                for (item in m.items) {
                    if (item.id != Messages.NULL_UUID) add(item.id)
                }
            }
            trashPendingDeclinedOffers(deliveredIds, fromFetchedInventory = false)
        }
    }
}

/** Fetch the contents of one inventory folder through `FetchInventoryDescendents2`, falling back to UDP `FetchInventoryDescendents`. */
internal suspend fun ViewerSession.fetchInventoryFolderImpl(folderId: UUID, force: Boolean = false) {
    requireConnected()
    synchronized(inventoryLock) {
        lastOpenedFolderId = folderId
        touchFolderAccessLocked(folderId)
    }
    while (true) {
        val deferred = CompletableDeferred<Unit>()
        val existing = inFlightFolderFetches.putIfAbsent(folderId, deferred)
        if (existing != null) {
            if (!force) {
                existing.await()
                if (folderId in _inventory.value.loaded) return
                continue
            }
            // A forced refresh waits for any in-flight fetch to settle before starting a fresh one.
            try {
                existing.await()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                // Ignore failure from the prior fetch; we are starting a fresh one.
            }
            continue
        }
        try {
            fetchInventoryFolders(listOf(folderId))
            clearPendingNoCopyRezzesForFolders(listOf(folderId), currentCoroutineContext()[Job])
            deferred.complete(Unit)
        } catch (t: Throwable) {
            deferred.completeExceptionally(t)
            throw t
        } finally {
            inFlightFolderFetches.remove(folderId, deferred)
        }
        return
    }
}

internal fun ViewerSession.folderOwnerId(folderId: UUID, inv: InventoryState = this@folderOwnerId._inventory.value): UUID = run {
    if (inv.isLibraryFolder(folderId)) {
        inv.libraryOwnerId ?: agentId
    } else {
        agentId
    }
}

internal fun ViewerSession.folderFetchCap(isLibrary: Boolean): String? = run {
    if (isLibrary) {
        _capabilities.value["FetchLibDescendents2"]?.takeIf { it.isNotBlank() }
            ?: _capabilities.value["FetchInventoryDescendents2"]?.takeIf { it.isNotBlank() }
    } else {
        _capabilities.value["FetchInventoryDescendents2"]?.takeIf { it.isNotBlank() }
    }
}

private fun ViewerSession.missingInventoryFetchCapMessage(isLibrary: Boolean): String = if (isLibrary) {
    "FetchLibDescendents2/FetchInventoryDescendents2 capability unavailable"
} else {
    "FetchInventoryDescendents2 capability unavailable"
}

internal fun ViewerSession.isRetryableInventoryHttpStatus(status: Int): Boolean = status == 408 || status == 429 || status in 500..599

/**
 * Wait briefly for an in-flight region capability fetch (`startCaps`) when [_capabilities] is
 * empty (for example immediately after login/reconnect or a region teleport) so folder fetches
 * use `FetchInventoryDescendents2` instead of prematurely falling back to UDP.
 */
internal suspend fun ViewerSession.awaitCapabilitiesIfPending(timeoutMs: Long = this@awaitCapabilitiesIfPending.folderFetchCapWaitTimeoutMs) {
    if (timeoutMs <= 0L || _capabilities.value.isNotEmpty()) return
    val _ = withTimeoutOrNull(timeoutMs) {
        while (_capabilities.value.isEmpty()) {
            val activeCapsJob = synchronized(capsJobLock) { capsJob } ?: break
            if (!activeCapsJob.isActive) break
            val ready = CompletableDeferred<Unit>()
            val completionHandle = activeCapsJob.invokeOnCompletion {
                val _ = ready.complete(Unit)
            }
            val collectorJob = scope.launch(Dispatchers.Unconfined) {
                val _ = _capabilities.first { it.isNotEmpty() }
                val _ = ready.complete(Unit)
            }
            try {
                ready.await()
            } finally {
                completionHandle.dispose()
                collectorJob.cancel()
            }
            val currentCapsJob = synchronized(capsJobLock) { capsJob }
            if (currentCapsJob === activeCapsJob) break
        }
    }
}

/**
 * Fetch the contents of one or more inventory folders through the region's
 * `FetchInventoryDescendents2` (or `FetchLibDescendents2` for Library folders) capability,
 * batching up to [INVENTORY_FETCH_BATCH_SIZE] deduplicated folders per POST request.
 * If a simulator returns only a subset of requested folders in a batch response, omitted
 * folders are automatically retried individually before throwing an error.
 */
internal suspend fun ViewerSession.fetchInventoryFoldersImpl(folderIds: Collection<UUID>) {
    val uniqueIds = folderIds.distinct()
    if (uniqueIds.isEmpty()) return
    requireConnected()
    val inv = _inventory.value
    val (libraryIds, personalIds) = uniqueIds.partition { inv.isLibraryFolder(it) }
    val groups = listOf(false to personalIds, true to libraryIds)
    val parsedBatches = ArrayList<ParsedFolderBatch>()
    try {
        val semaphore = Semaphore(INVENTORY_FETCH_CONCURRENCY)
        for ((isLibrary, groupIds) in groups) {
            if (groupIds.isEmpty()) continue
            if (folderFetchCap(isLibrary) == null) {
                awaitCapabilitiesIfPending()
            }
            val cap = folderFetchCap(isLibrary)
            if (cap == null) {
                if (!_gridCapabilityProfile.value.supportsUdpInventoryFolderFetch) {
                    throw InventoryFetchException(
                        message = missingInventoryFetchCapMessage(isLibrary),
                        statusCode = null,
                        retryable = false,
                    )
                }
                for (folderId in groupIds) {
                    fetchInventoryFolderViaUdp(folderId)
                }
                continue
            }
            val chunks = groupIds.chunked(INVENTORY_FETCH_BATCH_SIZE)
            val initialResults = coroutineScope {
                chunks.map { chunk ->
                    async {
                        semaphore.withPermit {
                            val chunkCap = folderFetchCap(isLibrary) ?: cap
                            chunk to fetchAndParseInventoryFolderBatch(
                                cap = chunkCap,
                                requestedIds = chunk,
                                throwOnSingleBadFolder = chunk.size == 1,
                                isLibrary = isLibrary,
                            )
                        }
                    }
                }.awaitAll()
            }
            val retryIds = ArrayList<UUID>()
            var missingSingleFolder = false
            for ((chunk, resultPair) in initialResults) {
                val (batchResult, parsedBatch) = resultPair
                if (parsedBatch != null) {
                    parsedBatches += parsedBatch
                }
                val missingIds = chunk.filter { it !in batchResult.loadedIds }
                if (missingIds.isNotEmpty()) {
                    if (chunk.size == 1) {
                        missingSingleFolder = true
                    } else {
                        retryIds.addAll(missingIds)
                    }
                }
            }
            if (missingSingleFolder) {
                throw java.io.IOException("Inventory service did not return the requested folder.")
            }
            if (retryIds.isNotEmpty()) {
                val retryResults = coroutineScope {
                    retryIds.map { missingId ->
                        async {
                            semaphore.withPermit {
                                val retryCap = folderFetchCap(isLibrary) ?: cap
                                missingId to fetchAndParseInventoryFolderBatch(
                                    cap = retryCap,
                                    requestedIds = listOf(missingId),
                                    throwOnSingleBadFolder = true,
                                    isLibrary = isLibrary,
                                )
                            }
                        }
                    }.awaitAll()
                }
                var anyStillMissing = false
                for ((missingId, resultPair) in retryResults) {
                    val (retryResult, parsedBatch) = resultPair
                    if (parsedBatch != null) {
                        parsedBatches += parsedBatch
                    }
                    if (missingId !in retryResult.loadedIds) {
                        anyStillMissing = true
                    }
                }
                if (anyStillMissing) {
                    throw java.io.IOException("Inventory service did not return the requested folder.")
                }
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (t: Throwable) {
        if (parsedBatches.isNotEmpty()) {
            val _ = applyFetchedInventoryFolderBatches(parsedBatches)
        }
        throw t
    }
    if (parsedBatches.isNotEmpty()) {
        val _ = applyFetchedInventoryFolderBatches(parsedBatches)
    }
}

/**
 * Fetch one or more inventory folders through `FetchInventoryDescendents2` in bounded batches,
 * coordinating with [inFlightFolderFetches] so concurrent manual folder opens and background
 * crawl batches do not duplicate network requests for the same folder.
 * When [requireAllRequested] is true, retries omitted folders individually and throws if any
 * requested folder is still missing; when false, performs a best-effort batch fetch without
 * failing on omitted folders and returns the loaded and reported bad folder IDs.
 * When [force] is true, waits for any active [inFlightFolderFetches] for the target folders to
 * settle before issuing a fresh batch fetch, and clears pending no-copy rezzes on completion.
 */
internal suspend fun ViewerSession.fetchInventoryFoldersBatchImpl(
    folderIds: List<UUID>,
    requireAllRequested: Boolean = false,
    force: Boolean = false,
): ViewerSession.InventoryBatchFetchResult {
    return run {
        val uniqueIds = folderIds.distinct()
        if (uniqueIds.isEmpty()) return ViewerSession.InventoryBatchFetchResult()
        requireConnected()

        val ownedDeferreds = LinkedHashMap<UUID, CompletableDeferred<Unit>>()
        val awaitedExisting = LinkedHashMap<UUID, CompletableDeferred<Unit>>()
        if (force) {
            // Acquire in-flight slots in deterministic UUID order so concurrent forced batches
            // cannot deadlock while waiting for pre-existing fetches to settle before starting
            // a fresh request.
            try {
                for (folderId in uniqueIds.sorted()) {
                    while (true) {
                        val deferred = CompletableDeferred<Unit>()
                        val existing = inFlightFolderFetches.putIfAbsent(folderId, deferred)
                        if (existing == null) {
                            ownedDeferreds[folderId] = deferred
                            break
                        }
                        try {
                            existing.await()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Throwable) {
                            // Ignore failure from the prior fetch; we are starting a fresh one.
                        }
                    }
                }
            } catch (t: Throwable) {
                for (deferred in ownedDeferreds.values) {
                    deferred.completeExceptionally(t)
                }
                for ((folderId, deferred) in ownedDeferreds) {
                    inFlightFolderFetches.remove(folderId, deferred)
                }
                throw t
            }
        } else {
            for (folderId in uniqueIds) {
                val deferred = CompletableDeferred<Unit>()
                val existing = inFlightFolderFetches.putIfAbsent(folderId, deferred)
                if (existing != null) {
                    awaitedExisting[folderId] = existing
                } else {
                    ownedDeferreds[folderId] = deferred
                }
            }
        }

        val loadedIds = LinkedHashSet<UUID>()
        val badFolderIds = LinkedHashSet<UUID>()
        val toFetch = if (force) uniqueIds else ownedDeferreds.keys.toList()
        if (toFetch.isNotEmpty()) {
            try {
                if (requireAllRequested) {
                    fetchInventoryFolders(toFetch)
                    loadedIds.addAll(toFetch)
                    if (force) {
                        clearPendingNoCopyRezzesForFolders(toFetch, currentCoroutineContext()[Job])
                    }
                } else {
                    val inv = _inventory.value
                    val (libraryIds, personalIds) = toFetch.partition { inv.isLibraryFolder(it) }
                    val parsedBatches = ArrayList<ParsedFolderBatch>()
                    try {
                        val semaphore = Semaphore(INVENTORY_FETCH_CONCURRENCY)
                        for ((isLibrary, groupIds) in listOf(false to personalIds, true to libraryIds)) {
                            if (groupIds.isEmpty()) continue
                            if (folderFetchCap(isLibrary) == null) {
                                awaitCapabilitiesIfPending()
                            }
                            val cap = folderFetchCap(isLibrary)
                            if (cap == null) {
                                if (!_gridCapabilityProfile.value.supportsUdpInventoryFolderFetch) {
                                    throw InventoryFetchException(
                                        message = missingInventoryFetchCapMessage(isLibrary),
                                        statusCode = null,
                                        retryable = false,
                                    )
                                }
                                for (folderId in groupIds) {
                                    fetchInventoryFolderViaUdp(folderId)
                                    loadedIds += folderId
                                }
                            } else {
                                val chunks = groupIds.chunked(INVENTORY_FETCH_BATCH_SIZE)
                                val chunkResults = coroutineScope {
                                    chunks.map { chunk ->
                                        async {
                                            semaphore.withPermit {
                                                val chunkCap = folderFetchCap(isLibrary) ?: cap
                                                fetchAndParseInventoryFolderBatch(
                                                    cap = chunkCap,
                                                    requestedIds = chunk,
                                                    throwOnSingleBadFolder = false,
                                                    isLibrary = isLibrary,
                                                )
                                            }
                                        }
                                    }.awaitAll()
                                }
                                for ((chunkResult, parsedBatch) in chunkResults) {
                                    loadedIds.addAll(chunkResult.loadedIds)
                                    badFolderIds.addAll(chunkResult.badFolderIds)
                                    if (parsedBatch != null) {
                                        parsedBatches += parsedBatch
                                    }
                                }
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (t: Throwable) {
                        if (parsedBatches.isNotEmpty()) {
                            val _ = applyFetchedInventoryFolderBatches(parsedBatches)
                        }
                        throw t
                    }
                    if (parsedBatches.isNotEmpty()) {
                        val _ = applyFetchedInventoryFolderBatches(parsedBatches)
                    }
                    if (force && loadedIds.isNotEmpty()) {
                        clearPendingNoCopyRezzesForFolders(loadedIds, currentCoroutineContext()[Job])
                    }
                }
                for (deferred in ownedDeferreds.values) {
                    deferred.complete(Unit)
                }
            } catch (t: Throwable) {
                for (deferred in ownedDeferreds.values) {
                    deferred.completeExceptionally(t)
                }
                throw t
            } finally {
                for ((folderId, deferred) in ownedDeferreds) {
                    inFlightFolderFetches.remove(folderId, deferred)
                }
            }
        }

        for ((folderId, existing) in awaitedExisting) {
            try {
                existing.await()
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                if (requireAllRequested) throw t
            }
            if (folderId in _inventory.value.loaded) {
                loadedIds += folderId
            } else if (requireAllRequested) {
                fetchInventoryFolder(folderId)
                loadedIds += folderId
            }
        }

        return ViewerSession.InventoryBatchFetchResult(
            loadedIds = loadedIds,
            badFolderIds = badFolderIds,
        )
    }
}

/**
 * Iteratively fetch every unloaded folder in the subtrees rooted at [folderIds] using
 * deduplicated [fetchInventoryFoldersBatch] calls until no known descendant folder remains
 * unloaded. Temporarily pins all discovered subtree folders against LRU eviction for the
 * duration of the prefetch, tracks visited folder IDs to avoid re-fetching, enforces a
 * deterministic upper bound of [MAX_SUBTREE_PREFETCH_ITERATIONS] iterations, and releases
 * temporary pins with a cleanup eviction pass on exit.
 */
internal suspend fun ViewerSession.fetchInventorySubtreesAsyncImpl(folderIds: Collection<UUID>) {
    val roots = folderIds.distinct()
    if (roots.isEmpty()) return
    requireConnected()
    val scopePins = LinkedHashSet<UUID>()
    try {
        fetchInventorySubtreesInternal(roots, scopePins)
    } finally {
        releaseSubtreePrefetchPinsAndEvict(scopePins)
    }
}

/**
 * Iteratively fetch every unloaded folder in the subtrees rooted at [folderIds] while keeping
 * all discovered subtree folders pinned against LRU eviction until the returned
 * [AutoCloseable] handle is closed.
 *
 * If fetching fails or is cancelled, any temporary pins acquired during the traversal are
 * released immediately before rethrowing. Closing the returned handle is idempotent and
 * restores LRU cache bounds once.
 */
internal suspend fun ViewerSession.fetchAndPinInventorySubtreesAsyncImpl(folderIds: Collection<UUID>): AutoCloseable {
    val roots = folderIds.distinct()
    if (roots.isEmpty()) return AutoCloseable {}
    requireConnected()
    val scopePins = LinkedHashSet<UUID>()
    try {
        fetchInventorySubtreesInternal(roots, scopePins)
    } catch (t: Throwable) {
        releaseSubtreePrefetchPinsAndEvict(scopePins)
        throw t
    }
    val closed = AtomicBoolean(false)
    return AutoCloseable {
        if (closed.compareAndSet(false, true)) {
            releaseSubtreePrefetchPinsAndEvict(scopePins)
        }
    }
}

internal suspend fun ViewerSession.fetchInventorySubtreesInternal(
    roots: List<UUID>,
    scopePins: MutableSet<UUID>,
) {
    val visited = LinkedHashSet<UUID>()
    var iterations = 0
    while (true) {
        val (unloaded, previouslyVisitedStillUnloaded) = synchronized(inventoryLock) {
            val state = _inventory.value
            val discovered = LinkedHashSet<UUID>()
            val toFetch = LinkedHashSet<UUID>()
            val stalled = LinkedHashSet<UUID>()
            for (rootId in roots) {
                if (rootId !in state.folders) continue
                for (fid in state.subtreeFolderIds(rootId)) {
                    val _ = discovered.add(fid)
                    if (fid !in state.loaded) {
                        if (fid in visited) {
                            val _ = stalled.add(fid)
                        } else {
                            val _ = toFetch.add(fid)
                        }
                    }
                }
            }
            pinSubtreeFoldersForPrefetchLocked(scopePins, discovered)
            toFetch to stalled
        }
        if (previouslyVisitedStillUnloaded.isNotEmpty()) {
            throw java.io.IOException(
                "Subtree prefetch stalled: ${previouslyVisitedStillUnloaded.size} previously fetched folder(s) were evicted or left unloaded.",
            )
        }
        if (unloaded.isEmpty()) return
        if (iterations >= MAX_SUBTREE_PREFETCH_ITERATIONS) {
            throw java.io.IOException(
                "Subtree prefetch exceeded maximum of $MAX_SUBTREE_PREFETCH_ITERATIONS iterations with ${unloaded.size} folder(s) still unloaded.",
            )
        }
        iterations++
        val batch = unloaded.toList()
        val _ = visited.addAll(batch)
        val _ = fetchInventoryFoldersBatch(batch, requireAllRequested = true)
        val afterState = _inventory.value
        val stillUnloaded = batch.filter { it !in afterState.loaded }
        if (stillUnloaded.isNotEmpty()) {
            throw java.io.IOException(
                "Could not load all subfolders (${stillUnloaded.size} remaining).",
            )
        }
    }
}

/** Convenience overload of [fetchInventorySubtreesAsync] for a single folder subtree. */
internal suspend fun ViewerSession.fetchInventorySubtreeAsyncImpl(folderId: UUID) {
    fetchInventorySubtreesAsync(listOf(folderId))
}
