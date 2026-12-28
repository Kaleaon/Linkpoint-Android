package app.linkpoint.core

import app.linkpoint.core.ViewerSession.Companion.AT_LINK
import app.linkpoint.core.ViewerSession.Companion.INVENTORY_FETCH_BATCH_SIZE
import app.linkpoint.core.ViewerSession.Companion.MAX_SUBTREE_PREFETCH_ITERATIONS
import app.linkpoint.core.inventory.AisClient
import app.linkpoint.core.inventory.AisHttpException
import app.linkpoint.core.inventory.HttpAisTransport
import app.linkpoint.core.inventory.InventoryFetchException
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.LlsdDate
import app.linkpoint.core.llsd.asLlsdList
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.model.InventoryDeliveryEvent
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.HttpStatusException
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import java.time.Instant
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
                if (folder.id != Messages.NULL_UUID) {
                    pending.folders[folder.id] = folder
                }
            }
            for (item in m.items) {
                if (item.id != Messages.NULL_UUID) {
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

private fun ViewerSession.folderOwnerId(folderId: UUID, inv: InventoryState = this@folderOwnerId._inventory.value): UUID = run {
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

private fun ViewerSession.isRetryableInventoryHttpStatus(status: Int): Boolean = status == 408 || status == 429 || status in 500..599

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
 */
internal suspend fun ViewerSession.fetchInventoryFoldersBatchImpl(
    folderIds: List<UUID>,
    requireAllRequested: Boolean = false,
): ViewerSession.InventoryBatchFetchResult {
    return run {
        val uniqueIds = folderIds.distinct()
        if (uniqueIds.isEmpty()) return ViewerSession.InventoryBatchFetchResult()
        requireConnected()

        val ownedDeferreds = LinkedHashMap<UUID, CompletableDeferred<Unit>>()
        val awaitedExisting = LinkedHashMap<UUID, CompletableDeferred<Unit>>()
        for (folderId in uniqueIds) {
            val deferred = CompletableDeferred<Unit>()
            val existing = inFlightFolderFetches.putIfAbsent(folderId, deferred)
            if (existing != null) {
                awaitedExisting[folderId] = existing
            } else {
                ownedDeferreds[folderId] = deferred
            }
        }

        val loadedIds = LinkedHashSet<UUID>()
        val badFolderIds = LinkedHashSet<UUID>()
        val toFetch = ownedDeferreds.keys.toList()
        if (toFetch.isNotEmpty()) {
            try {
                if (requireAllRequested) {
                    fetchInventoryFolders(toFetch)
                    loadedIds.addAll(toFetch)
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

internal data class ParsedFolderBatch(
    val folderUpdates: List<InventoryFolder>,
    val newItems: Map<UUID, List<InventoryItem>>,
    val fetchedFolderVersions: Map<UUID, Int> = emptyMap(),
    val childCategoriesWithVersion: Set<UUID> = emptySet(),
    val childCategoriesWithThumbnail: Set<UUID> = emptySet(),
    val fetchedFolderMeta: Map<UUID, FetchedFolderMeta> = emptyMap(),
    val skippedRecords: Int = 0,
    val refreshedParents: Set<UUID> = newItems.keys,
    val preserveOmittedItemMetadata: Boolean = false,
)

internal data class ApplyFolderBatchResult(
    val addedFolders: List<InventoryFolder>,
    val skeletonStructureChanged: Boolean,
    val evictedFolderCount: Int = 0,
    val preApplySkeletonVersion: Long = 0L,
    val postApplySkeletonVersion: Long = 0L,
)

private val itemNameCaseInsensitiveComparator: Comparator<InventoryItem> =
    Comparator { a, b -> String.CASE_INSENSITIVE_ORDER.compare(a.name, b.name) }

internal suspend fun ViewerSession.fetchAndParseInventoryFolderBatch(
    cap: String,
    requestedIds: List<UUID>,
    throwOnSingleBadFolder: Boolean = false,
    isLibrary: Boolean = false,
    allowCapRefreshRetry: Boolean = true,
): Pair<ViewerSession.InventoryBatchFetchResult, ParsedFolderBatch?> {
    return run {
        val inv = _inventory.value
        val folderRequests = requestedIds.map { folderId ->
            mapOf(
                "folder_id" to folderId,
                "owner_id" to folderOwnerId(folderId, inv),
                "fetch_folders" to true,
                "fetch_items" to true,
                "sort_order" to 1,
            )
        }
        val request = Llsd.toXml(mapOf("folders" to folderRequests))
        val fallbackPersonalCap = if (isLibrary) {
            _capabilities.value["FetchInventoryDescendents2"]?.takeIf { it.isNotBlank() && it != cap }
        } else {
            null
        }
        val maxAttempts = inventoryHttpFetchMaxAttempts.coerceAtLeast(1)
        val baseDelayMs = inventoryHttpFetchRetryBaseDelayMs.coerceAtLeast(0L)
        var lastHttpResponse: HttpResponse? = null
        var lastIoError: java.io.IOException? = null
        var lastRetryable = true

        for (attempt in 1..maxAttempts) {
            lastHttpResponse = null
            lastIoError = null
            val responseAttempt = try {
                http.post(cap, request.toByteArray(), "application/llsd+xml", mapOf("Accept" to "application/llsd+xml"), 60_000)
            } catch (e: java.io.IOException) {
                lastIoError = e
                lastRetryable = if (e is HttpStatusException) !e.isPermanentClientError else true
                if (attempt < maxAttempts && lastRetryable) {
                    if (baseDelayMs > 0L) {
                        val backoffMs = (baseDelayMs * (1L shl (attempt - 1).coerceAtMost(3))).coerceAtMost(1_000L)
                        delay(backoffMs)
                    }
                    continue
                }
                break
            }
            lastHttpResponse = responseAttempt
            if (responseAttempt.ok) {
                break
            }
            lastRetryable = isRetryableInventoryHttpStatus(responseAttempt.status)
            if (attempt < maxAttempts && lastRetryable) {
                if (baseDelayMs > 0L) {
                    val backoffMs = (baseDelayMs * (1L shl (attempt - 1).coerceAtMost(3))).coerceAtMost(1_000L)
                    delay(backoffMs)
                }
                continue
            }
            break
        }

        val r = lastHttpResponse
        if (r == null || !r.ok) {
            if (fallbackPersonalCap != null) {
                return fetchAndParseInventoryFolderBatch(
                    cap = fallbackPersonalCap,
                    requestedIds = requestedIds,
                    throwOnSingleBadFolder = throwOnSingleBadFolder,
                    isLibrary = false,
                    allowCapRefreshRetry = allowCapRefreshRetry,
                )
            }
            if (allowCapRefreshRetry) {
                awaitCapabilitiesIfPending()
                val refreshedCap = folderFetchCap(isLibrary)
                if (refreshedCap != null && refreshedCap != cap) {
                    return fetchAndParseInventoryFolderBatch(
                        cap = refreshedCap,
                        requestedIds = requestedIds,
                        throwOnSingleBadFolder = throwOnSingleBadFolder,
                        isLibrary = isLibrary,
                        allowCapRefreshRetry = false,
                    )
                }
            }
            if (_gridCapabilityProfile.value.supportsUdpInventoryFolderFetch) {
                for (folderId in requestedIds) {
                    fetchInventoryFolderViaUdp(folderId)
                }
                return ViewerSession.InventoryBatchFetchResult(loadedIds = requestedIds.toSet()) to null
            }
            val capName = if (isLibrary) "FetchLibDescendents2" else "FetchInventoryDescendents2"
            if (lastIoError != null) {
                val statusCode = (lastIoError as? HttpStatusException)?.status
                val detail = lastIoError.message?.takeIf { it.isNotBlank() } ?: lastIoError::class.java.simpleName
                val message = if (statusCode != null) {
                    "$capName failed with HTTP $statusCode: $detail"
                } else {
                    "$capName network error: $detail"
                }
                throw InventoryFetchException(
                    message = message,
                    statusCode = statusCode,
                    retryable = lastRetryable,
                    cause = lastIoError,
                )
            }
            val statusCode = r?.status
            throw InventoryFetchException(
                message = if (statusCode != null) {
                    "$capName failed with HTTP $statusCode"
                } else {
                    "$capName failed"
                },
                statusCode = statusCode,
                retryable = lastRetryable,
            )
        }
        val response = try {
            Llsd.parseXml(r.body).asLlsdMap()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw java.io.IOException("Inventory service returned an invalid response.", e)
        } ?: throw java.io.IOException("Inventory service returned an invalid response.")
        val badFolderErrors = LinkedHashMap<UUID, String>()
        val badFoldersRaw = response["bad_folders"].asLlsdList().orEmpty()
        for (entry in badFoldersRaw) {
            val bm = entry.asLlsdMap()
            val badId = if (bm != null) parseLlsdUuid(bm["folder_id"]) else parseLlsdUuid(entry)
            if (badId != null) {
                badFolderErrors[badId] = bm?.get("error")?.toString()?.takeIf { it.isNotBlank() } ?: "bad folder"
            }
        }
        if (badFoldersRaw.isNotEmpty()) {
            errorRecoveryManager?.logTelemetry(
                "inventory",
                "INVENTORY_BAD_FOLDERS",
                "FetchInventoryDescendents2 reported ${badFoldersRaw.size} bad folder(s): ${badFolderErrors.entries.joinToString { "${it.key}=${it.value}" }}",
            )
        }
        val folderRecords = response["folders"].asLlsdList()
            ?: run {
                val badReason = requestedIds.firstNotNullOfOrNull { badFolderErrors[it] }
                if (badReason != null) {
                    throw java.io.IOException("Inventory service reported bad folder: $badReason")
                } else {
                    throw java.io.IOException("Inventory service returned no folder list.")
                }
            }
        val folderUpdates = ArrayList<InventoryFolder>()
        val folderVersions = HashMap<UUID, Int>()
        val childCategoriesWithVersion = HashSet<UUID>()
        val childCategoriesWithThumbnail = HashSet<UUID>()
        val newItems = HashMap<UUID, List<InventoryItem>>()
        val fetchedFolderMeta = HashMap<UUID, FetchedFolderMeta>()
        // One malformed record must not kill the whole fetch (2.0.36 fatal, fingerprint
        // 5f65089e…: a single item without an ID threw out of the folder load). Classify every
        // non-standard record as benign, repaired, or dropped so known-benign shapes (self-echo,
        // root records, empty nil placeholders) do not trigger false-alarm skips, real records
        // with nil/stale parents are repaired into the inventory model, and genuine drops emit
        // a privacy-safe breakdown by reason/record type.
        val dispositionCounts = java.util.EnumMap<RecordDisposition, Int>(RecordDisposition::class.java)
        fun recordDisposition(disposition: RecordDisposition) {
            dispositionCounts[disposition] = (dispositionCounts[disposition] ?: 0) + 1
        }
        val batchFolderIds = HashSet<UUID>(folderRecords.size)
        for (record in folderRecords) {
            val candidateId = record.asLlsdMap()?.let { firstNonNilLlsdUuid(it, "folder_id", "category_id", "id") }
            if (candidateId != null && candidateId !in badFolderErrors) {
                val _ = batchFolderIds.add(candidateId)
            }
        }
        val rootFolderIds = setOfNotNull(inv.rootId, inv.libraryRootId)
        for (record in folderRecords) {
            val fm = record.asLlsdMap()
            if (fm == null) {
                recordDisposition(RecordDisposition.DROPPED_FOLDER_NOT_MAP)
                continue
            }
            val fid = firstNonNilLlsdUuid(fm, "folder_id", "category_id", "id")
            if (fid == null) {
                val rawId = firstPresentLlsdUuid(fm, "folder_id", "category_id", "id")
                val hasChildRecords = fm["categories"].asLlsdList().orEmpty().isNotEmpty() ||
                    fm["items"].asLlsdList().orEmpty().isNotEmpty()
                when {
                    rawId == Llsd.NIL_UUID && !hasChildRecords ->
                        recordDisposition(RecordDisposition.BENIGN_FOLDER_NIL_PLACEHOLDER)

                    rawId == Llsd.NIL_UUID ->
                        recordDisposition(RecordDisposition.DROPPED_FOLDER_NIL_ID)

                    else ->
                        recordDisposition(RecordDisposition.DROPPED_FOLDER_MISSING_ID)
                }
                continue
            }
            if (fid in badFolderErrors) continue
            (fm["version"] as? Number)?.toInt()?.let { ver ->
                folderVersions[fid] = ver
            }
            val categories = fm["categories"].asLlsdList().orEmpty()
            val items = fm["items"].asLlsdList().orEmpty()
            var validCategoriesForFid = 0
            for (category in categories) {
                val cm = category.asLlsdMap()
                if (cm == null) {
                    recordDisposition(RecordDisposition.DROPPED_CATEGORY_NOT_MAP)
                    continue
                }
                val categoryId = firstNonNilLlsdUuid(cm, "category_id", "folder_id", "id")
                if (categoryId == null) {
                    val rawId = firstPresentLlsdUuid(cm, "category_id", "folder_id", "id")
                    val hasName = cm["name"]?.toString()?.isNotBlank() == true
                    when {
                        rawId == Llsd.NIL_UUID && !hasName ->
                            recordDisposition(RecordDisposition.BENIGN_CATEGORY_NIL_PLACEHOLDER)

                        rawId == Llsd.NIL_UUID ->
                            recordDisposition(RecordDisposition.DROPPED_CATEGORY_NIL_ID)

                        else ->
                            recordDisposition(RecordDisposition.DROPPED_CATEGORY_MISSING_ID)
                    }
                    continue
                }
                if (categoryId == fid) {
                    recordDisposition(RecordDisposition.BENIGN_CATEGORY_SELF_ECHO)
                    continue
                }
                val rawParentId = parseLlsdUuid(cm["parent_id"])
                if (categoryId in rootFolderIds && (rawParentId == null || rawParentId == Llsd.NIL_UUID)) {
                    recordDisposition(RecordDisposition.BENIGN_CATEGORY_ROOT_RECORD)
                    continue
                }
                val categoryParentId: UUID = when {
                    rawParentId == null -> fid

                    rawParentId == Llsd.NIL_UUID -> {
                        recordDisposition(RecordDisposition.REPAIRED_CATEGORY_NIL_PARENT)
                        fid
                    }

                    rawParentId == fid -> fid

                    rawParentId == categoryId -> {
                        recordDisposition(RecordDisposition.REPAIRED_CATEGORY_SELF_PARENT)
                        fid
                    }

                    rawParentId in inv.folders || rawParentId in batchFolderIds -> {
                        recordDisposition(RecordDisposition.REPAIRED_CATEGORY_KNOWN_PARENT)
                        rawParentId
                    }

                    else -> {
                        recordDisposition(RecordDisposition.REPAIRED_CATEGORY_UNKNOWN_PARENT)
                        fid
                    }
                }
                val typeValue = if ("type_default" in cm) cm["type_default"] else cm["preferred_type"]
                val childVersion = (cm["version"] as? Number)?.toInt()
                if (childVersion != null) {
                    childCategoriesWithVersion += categoryId
                }
                if ("thumbnail" in cm) {
                    childCategoriesWithThumbnail += categoryId
                }
                folderUpdates += InventoryFolder(
                    id = categoryId,
                    parentId = categoryParentId,
                    name = cm["name"]?.toString() ?: "",
                    typeDefault = parseInventoryType(typeValue, ::inventoryAssetType),
                    version = childVersion ?: 0,
                    descendents = (cm["descendents"] as? Number)?.toInt() ?: -1,
                    thumbnailId = app.linkpoint.core.inventory.parseLlsdThumbnailId(cm["thumbnail"]),
                )
                if (categoryParentId == fid) {
                    validCategoriesForFid++
                }
            }
            val parsedItems = items.mapNotNull { item ->
                val im = item.asLlsdMap()
                if (im == null) {
                    recordDisposition(RecordDisposition.DROPPED_ITEM_NOT_MAP)
                    return@mapNotNull null
                }
                val itemId = firstNonNilLlsdUuid(im, "item_id", "id")
                if (itemId == null) {
                    val rawId = firstPresentLlsdUuid(im, "item_id", "id")
                    val hasName = im["name"]?.toString()?.isNotBlank() == true
                    val hasAsset = inventoryAssetId(im) != null
                    when {
                        rawId == Llsd.NIL_UUID && !hasName && !hasAsset ->
                            recordDisposition(RecordDisposition.BENIGN_ITEM_NIL_PLACEHOLDER)

                        rawId == Llsd.NIL_UUID ->
                            recordDisposition(RecordDisposition.DROPPED_ITEM_NIL_ID)

                        else ->
                            recordDisposition(RecordDisposition.DROPPED_ITEM_MISSING_ID)
                    }
                    return@mapNotNull null
                }
                val rawParentId = parseLlsdUuid(im["parent_id"])
                val parsed = parseLlsdInventoryItem(im, requiredParentId = fid)
                if (parsed == null) {
                    if (rawParentId != null && (rawParentId in inv.folders || rawParentId in batchFolderIds)) {
                        recordDisposition(RecordDisposition.BENIGN_ITEM_OTHER_KNOWN_PARENT)
                    } else {
                        recordDisposition(RecordDisposition.DROPPED_ITEM_PARENT_MISMATCH)
                    }
                    return@mapNotNull null
                }
                if (rawParentId == Llsd.NIL_UUID) {
                    recordDisposition(RecordDisposition.REPAIRED_ITEM_NIL_PARENT)
                }
                parsed
            }.sortedWith(itemNameCaseInsensitiveComparator)
            newItems[fid] = parsedItems
            fetchedFolderMeta[fid] = FetchedFolderMeta(
                version = (fm["version"] as? Number)?.toInt(),
                descendents = (fm["descendents"] as? Number)?.toInt(),
                returnedCount = validCategoriesForFid + parsedItems.size,
                hasThumbnail = "thumbnail" in fm,
                thumbnailId = app.linkpoint.core.inventory.parseLlsdThumbnailId(fm["thumbnail"]),
            )
        }
        val droppedTotal = dispositionCounts.entries
            .filter { it.key.severity == DispositionSeverity.DROPPED }
            .sumOf { it.value }
        val repairedTotal = dispositionCounts.entries
            .filter { it.key.severity == DispositionSeverity.REPAIRED }
            .sumOf { it.value }
        val benignTotal = dispositionCounts.entries
            .filter { it.key.severity == DispositionSeverity.BENIGN }
            .sumOf { it.value }
        fun formatBreakdown(severity: DispositionSeverity): String = dispositionCounts.entries
            .filter { it.key.severity == severity && it.value > 0 }
            .sortedBy { it.key.ordinal }
            .joinToString(", ") { "${it.key.key}=${it.value}" }
        fun buildDispositionDetails(): Map<String, Any?> = buildMap {
            put("dropped_total", droppedTotal)
            put("repaired_total", repairedTotal)
            put("benign_total", benignTotal)
            for ((disposition, count) in dispositionCounts.entries.sortedBy { it.key.ordinal }) {
                if (count > 0) {
                    put("${disposition.severity.name.lowercase()}.${disposition.key}", count)
                }
            }
        }
        if (droppedTotal > 0) {
            val parts = buildList {
                add("dropped: ${formatBreakdown(DispositionSeverity.DROPPED)}")
                if (repairedTotal > 0) add("repaired: $repairedTotal (${formatBreakdown(DispositionSeverity.REPAIRED)})")
                if (benignTotal > 0) add("benign: $benignTotal (${formatBreakdown(DispositionSeverity.BENIGN)})")
            }
            errorRecoveryManager?.logTelemetry(
                "inventory",
                "INVENTORY_RECORD_SKIPPED",
                "Skipped $droppedTotal malformed inventory record(s) [${parts.joinToString("; ")}]",
                details = buildDispositionDetails(),
            )
        } else if (repairedTotal > 0) {
            val parts = buildList {
                add("repaired: ${formatBreakdown(DispositionSeverity.REPAIRED)}")
                if (benignTotal > 0) add("benign: $benignTotal (${formatBreakdown(DispositionSeverity.BENIGN)})")
            }
            errorRecoveryManager?.logTelemetry(
                "inventory",
                "INVENTORY_RECORD_REPAIRED",
                "Repaired $repairedTotal inventory record(s) [${parts.joinToString("; ")}]",
                details = buildDispositionDetails(),
            )
        }
        val skippedRecords = droppedTotal
        val returnedIds = newItems.keys.toSet()
        val badFolderIds = badFolderErrors.keys.toSet()
        if (requestedIds.none { it in returnedIds }) {
            if (throwOnSingleBadFolder && requestedIds.size == 1) {
                val badReason = badFolderErrors[requestedIds[0]]
                if (badReason != null) {
                    throw java.io.IOException("Inventory service reported bad folder: $badReason")
                }
            }
            return ViewerSession.InventoryBatchFetchResult(loadedIds = emptySet(), badFolderIds = badFolderIds) to null
        }
        val parsedBatch = ParsedFolderBatch(
            folderUpdates = folderUpdates,
            newItems = newItems,
            fetchedFolderVersions = folderVersions,
            childCategoriesWithVersion = childCategoriesWithVersion,
            childCategoriesWithThumbnail = childCategoriesWithThumbnail,
            fetchedFolderMeta = fetchedFolderMeta,
            skippedRecords = skippedRecords,
            refreshedParents = returnedIds,
        )
        return ViewerSession.InventoryBatchFetchResult(loadedIds = returnedIds, badFolderIds = badFolderIds) to parsedBatch
    }
}

private suspend fun ViewerSession.fetchInventoryFolderViaUdp(folderId: UUID) {
    val activeCircuit = circuit ?: throw java.io.IOException("Not connected to simulator")
    val pending = PendingUdpFolderFetch()
    val existing = inventoryState.pendingUdpFolderFetches.putIfAbsent(folderId, pending)
    val activeFetch = existing ?: pending
    try {
        if (existing == null) {
            activeCircuit.send(
                Messages.fetchInventoryDescendents(
                    agentId = agentId,
                    sessionId = sessionId,
                    folderId = folderId,
                    ownerId = folderOwnerId(folderId),
                    sortOrder = 1,
                    fetchFolders = true,
                    fetchItems = true,
                ),
            )
        }
        val udpResult = withTimeoutOrNull(udpFolderFetchTimeoutMs) { activeFetch.deferred.await() }
            ?: throw java.io.IOException("Timed out waiting for UDP InventoryDescendents for folder $folderId")
        val validFolders = udpResult.folders.filter { it.parentId == folderId }
        val validItems = udpResult.items.filter { it.parentId == folderId }.sortedBy { it.name.lowercase() }
        val fetchedVersions = udpResult.version?.let { mapOf(folderId to it) } ?: emptyMap()
        val fetchedMeta = mapOf(
            folderId to FetchedFolderMeta(
                version = udpResult.version,
                descendents = udpResult.descendents,
                returnedCount = validFolders.size + validItems.size,
            ),
        )
        applyFetchedInventoryFolders(
            folderUpdates = validFolders,
            newItems = mapOf(folderId to validItems),
            fetchedFolderVersions = fetchedVersions,
            fetchedFolderMeta = fetchedMeta,
            refreshedParents = setOf(folderId),
            preserveOmittedItemMetadata = true,
        )
    } finally {
        if (existing == null) {
            inventoryState.pendingUdpFolderFetches.remove(folderId, pending)
        }
    }
}
