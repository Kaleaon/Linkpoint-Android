package app.linkpoint.core

import app.linkpoint.core.ViewerSession.Companion.FT_CURRENT_OUTFIT
import app.linkpoint.core.ViewerSession.Companion.FT_INBOX
import app.linkpoint.core.ViewerSession.Companion.MAX_INVENTORY_CRAWL_ATTEMPTS
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.util.LocaleCollation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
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
import java.util.PriorityQueue
import java.util.UUID

private data class CrawlQueueEntry(
    val id: UUID,
    val priority: Int,
    val name: String,
)

private val crawlQueueComparator: Comparator<CrawlQueueEntry> =
    Comparator { a, b ->
        val byPriority = a.priority.compareTo(b.priority)
        if (byPriority != 0) byPriority else LocaleCollation.compare(a.name, b.name)
    }

internal fun ViewerSession.startInventoryCrawlImpl(
    batchSize: Int = 8,
    maxConcurrentBatches: Int = 2,
    batchDelayMs: Long = 50L,
    essentialOnly: Boolean? = null,
    includeLibrary: Boolean = false,
) {
    if (_state.value != ConnectionState.CONNECTED) return
    val hasPersonalCap = folderFetchCap(isLibrary = false) != null
    val hasLibraryCap = includeLibrary && folderFetchCap(isLibrary = true) != null
    if (!hasPersonalCap && !hasLibraryCap) return
    val effectiveBatchSize = batchSize.coerceIn(1, 8)
    val effectiveConcurrency = maxConcurrentBatches.coerceIn(1, 2)
    val waveLimit = effectiveBatchSize * effectiveConcurrency
    val newJob = inventoryState.crawlScopeState.escalateOrLaunch(
        session = this,
        essentialOnly = essentialOnly,
        includeLibrary = includeLibrary,
    ) {
        inventoryState.inventoryCrawlQueueRebuildCount.set(0)
        scope.launch(start = CoroutineStart.LAZY) {
            val currentJob = currentCoroutineContext()[Job]
            val attemptCounts = HashMap<UUID, Int>()
            val badFolders = HashSet<UUID>()
            val queued = HashSet<UUID>()
            val queue = PriorityQueue<CrawlQueueEntry>(64, crawlQueueComparator)
            var observedSkeletonVersion = Long.MIN_VALUE
            var observedEssentialOnly: Boolean? = null
            var observedIncludeLibrary: Boolean? = null

            fun hasReachedCrawlCeiling(snapshot: InventoryState): Boolean = currentIndexedItemCount(snapshot) >= inventoryMaxLoadedItems ||
                snapshot.loaded.size >= inventoryMaxLoadedFolders

            fun isEligibleForCrawl(
                snapshot: InventoryState,
                folderId: UUID,
                currentEssentialOnly: Boolean,
                currentIncludeLibrary: Boolean,
            ): Boolean {
                val isLibrary = snapshot.isLibraryFolder(folderId)
                if (isLibrary && !currentIncludeLibrary) return false
                if (folderFetchCap(isLibrary) == null) return false
                if (folderId in snapshot.loaded || folderId in badFolders) return false
                if ((attemptCounts[folderId] ?: 0) >= MAX_INVENTORY_CRAWL_ATTEMPTS) return false
                val folder = snapshot.folders[folderId] ?: return false
                if (currentEssentialOnly && (isLibrary || !isEssentialPinnedFolder(folder))) return false
                return true
            }

            fun crawlPriority(snapshot: InventoryState, folder: InventoryFolder): Int = when {
                snapshot.isLibraryFolder(folder.id) -> 4
                folder.typeDefault == FT_INBOX -> 0
                folder.typeDefault == FT_CURRENT_OUTFIT -> 1
                snapshot.isFolderInTrash(folder.id) || folder.typeDefault == 14 -> 3
                else -> 2
            }

            fun rebuildQueueFromSnapshot(
                snapshot: InventoryState,
                currentEssentialOnly: Boolean,
                currentIncludeLibrary: Boolean,
            ) {
                val _ = inventoryState.inventoryCrawlQueueRebuildCount.incrementAndGet()
                queue.clear()
                queued.clear()
                for (folder in snapshot.folders.values) {
                    if (isEligibleForCrawl(snapshot, folder.id, currentEssentialOnly, currentIncludeLibrary)) {
                        val _ = queued.add(folder.id)
                        val _ = queue.add(CrawlQueueEntry(folder.id, crawlPriority(snapshot, folder), folder.name))
                    }
                }
            }

            try {
                while (isActive && _state.value == ConnectionState.CONNECTED) {
                    val (snapshot, currentVersion) = synchronized(inventoryLock) {
                        _inventory.value to folderSkeletonVersion
                    }
                    if (hasReachedCrawlCeiling(snapshot)) break
                    val (currentEssentialOnly, currentIncludeLibrary) = inventoryState.crawlScopeState.currentScope(this@startInventoryCrawlImpl)
                    if (currentVersion != observedSkeletonVersion ||
                        currentEssentialOnly != observedEssentialOnly ||
                        currentIncludeLibrary != observedIncludeLibrary
                    ) {
                        rebuildQueueFromSnapshot(snapshot, currentEssentialOnly, currentIncludeLibrary)
                        observedSkeletonVersion = currentVersion
                        observedEssentialOnly = currentEssentialOnly
                        observedIncludeLibrary = currentIncludeLibrary
                    }

                    val waveFolderIds = ArrayList<UUID>(waveLimit)
                    while (waveFolderIds.size < waveLimit && queue.isNotEmpty()) {
                        val next = queue.poll() ?: break
                        val _ = queued.remove(next.id)
                        if (!isEligibleForCrawl(snapshot, next.id, currentEssentialOnly, currentIncludeLibrary) ||
                            next.id !in snapshot.folders
                        ) {
                            continue
                        }
                        val _ = waveFolderIds.add(next.id)
                    }

                    if (waveFolderIds.isEmpty()) {
                        val exited = inventoryState.crawlScopeState.tryExitOnEmptyWave(
                            session = this@startInventoryCrawlImpl,
                            currentJob = currentJob,
                            observedSkeletonVersion = observedSkeletonVersion,
                            observedEssentialOnly = observedEssentialOnly,
                            observedIncludeLibrary = observedIncludeLibrary,
                        ) { exitIncludeLibrary ->
                            emitInventoryCrawlProgress(snapshot, isCrawling = false, includeLibrary = exitIncludeLibrary)
                        }
                        if (!exited) continue
                        break
                    }

                    emitInventoryCrawlProgress(snapshot, isCrawling = true, includeLibrary = currentIncludeLibrary)

                    val personalCap = folderFetchCap(isLibrary = false)
                    val libraryCap = if (currentIncludeLibrary) folderFetchCap(isLibrary = true) else null
                    if (personalCap == null && libraryCap == null) break
                    val ownedDeferreds = LinkedHashMap<UUID, CompletableDeferred<Unit>>()
                    val awaitedExisting = LinkedHashMap<UUID, CompletableDeferred<Unit>>()
                    for (folderId in waveFolderIds) {
                        val deferred = CompletableDeferred<Unit>()
                        val existing = inFlightFolderFetches.putIfAbsent(folderId, deferred)
                        if (existing != null) {
                            awaitedExisting[folderId] = existing
                        } else {
                            ownedDeferreds[folderId] = deferred
                        }
                    }

                    val toFetch = ownedDeferreds.keys.toList()
                    val (libraryToFetch, personalToFetch) = toFetch.partition { snapshot.isLibraryFolder(it) }
                    val waveBatchSpecs = buildList<Triple<String, Boolean, List<UUID>>> {
                        if (personalToFetch.isNotEmpty() && personalCap != null) {
                            for (chunk in personalToFetch.chunked(effectiveBatchSize)) {
                                this += Triple(personalCap, false, chunk)
                            }
                        }
                        if (libraryToFetch.isNotEmpty() && libraryCap != null) {
                            for (chunk in libraryToFetch.chunked(effectiveBatchSize)) {
                                this += Triple(libraryCap, true, chunk)
                            }
                        }
                    }
                    var waveResults: List<Pair<List<UUID>, Pair<ViewerSession.InventoryBatchFetchResult, ParsedFolderBatch?>?>> = emptyList()
                    var waveTriggeredEviction = false
                    try {
                        waveResults = if (waveBatchSpecs.isEmpty()) {
                            emptyList()
                        } else {
                            val waveSemaphore = Semaphore(effectiveConcurrency)
                            coroutineScope {
                                waveBatchSpecs.map { (batchCap, isLibraryBatch, batch) ->
                                    async {
                                        waveSemaphore.withPermit {
                                            val fetched = try {
                                                fetchAndParseInventoryFolderBatch(
                                                    cap = batchCap,
                                                    requestedIds = batch,
                                                    throwOnSingleBadFolder = false,
                                                    isLibrary = isLibraryBatch,
                                                )
                                            } catch (e: CancellationException) {
                                                throw e
                                            } catch (_: Exception) {
                                                // Best-effort background crawl: record failed attempt and continue.
                                                null
                                            }
                                            batch to fetched
                                        }
                                    }
                                }.awaitAll()
                            }
                        }

                        val parsedBatches = waveResults.mapNotNull { it.second?.second }
                        if (parsedBatches.isNotEmpty()) {
                            val applyResult = applyFetchedInventoryFolderBatches(parsedBatches)
                            waveTriggeredEviction = applyResult.evictedFolderCount > 0
                            val afterCommit = _inventory.value
                            if (!applyResult.skeletonStructureChanged && applyResult.preApplySkeletonVersion == observedSkeletonVersion) {
                                // Only pure additions (or no skeleton changes) occurred during our own commit
                                // with no concurrent external skeleton mutation: advance the cursor to our
                                // post-commit version and enqueue newly discovered subfolders incrementally
                                // in O(k log F) without rescanning the full tree.
                                observedSkeletonVersion = applyResult.postApplySkeletonVersion
                                for (added in applyResult.addedFolders) {
                                    if (isEligibleForCrawl(afterCommit, added.id, currentEssentialOnly, currentIncludeLibrary) && queued.add(added.id)) {
                                        queue.add(CrawlQueueEntry(added.id, crawlPriority(afterCommit, added), added.name))
                                    }
                                }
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

                    for ((_, existing) in awaitedExisting) {
                        try {
                            existing.await()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Throwable) {
                            // Best-effort background crawl: retry on next wave if still unloaded.
                        }
                    }

                    val updated = _inventory.value
                    if (waveTriggeredEviction || hasReachedCrawlCeiling(updated)) {
                        break
                    }
                    for ((batch, fetched) in waveResults) {
                        val batchResult = fetched?.first
                        if (batchResult != null) {
                            badFolders.addAll(batchResult.badFolderIds)
                        }
                        for (folderId in batch) {
                            if (folderId in badFolders) continue
                            val loaded = folderId in updated.loaded || (batchResult != null && folderId in batchResult.loadedIds)
                            if (loaded) {
                                attemptCounts.remove(folderId)
                            } else {
                                val nextAttempts = (attemptCounts[folderId] ?: 0) + 1
                                attemptCounts[folderId] = nextAttempts
                                if (nextAttempts < MAX_INVENTORY_CRAWL_ATTEMPTS) {
                                    val folder = updated.folders[folderId]
                                    if (folder != null && queued.add(folderId)) {
                                        queue.add(CrawlQueueEntry(folderId, crawlPriority(updated, folder), folder.name))
                                    }
                                }
                            }
                        }
                    }
                    for (folderId in awaitedExisting.keys) {
                        if (folderId in badFolders) continue
                        if (folderId in updated.loaded) {
                            attemptCounts.remove(folderId)
                        } else {
                            val nextAttempts = (attemptCounts[folderId] ?: 0) + 1
                            attemptCounts[folderId] = nextAttempts
                            if (nextAttempts < MAX_INVENTORY_CRAWL_ATTEMPTS) {
                                val folder = updated.folders[folderId]
                                if (folder != null && queued.add(folderId)) {
                                    queue.add(CrawlQueueEntry(folderId, crawlPriority(updated, folder), folder.name))
                                }
                            }
                        }
                    }
                    emitInventoryCrawlProgress(updated, isCrawling = true, includeLibrary = inventoryState.crawlScopeState.currentIncludeLibrary())
                    if (batchDelayMs > 0L) delay(batchDelayMs)
                }
            } finally {
                inventoryState.crawlScopeState.completeJobIfOwner(this@startInventoryCrawlImpl, currentJob) { finalIncludeLibrary ->
                    emitInventoryCrawlProgress(_inventory.value, isCrawling = false, includeLibrary = finalIncludeLibrary)
                }
            }
        }
    }
    if (newJob != null) {
        val _ = newJob.start()
    }
}

/** Pause/cancel any active background inventory folder crawl. */
internal fun ViewerSession.stopInventoryCrawlImpl() {
    val jobToCancel = inventoryState.crawlScopeState.detachForStop(this) { includeLibrary ->
        emitInventoryCrawlProgress(_inventory.value, isCrawling = false, includeLibrary = includeLibrary)
    }
    jobToCancel?.cancel()
}
