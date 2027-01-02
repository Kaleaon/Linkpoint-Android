package app.linkpoint.core

import app.linkpoint.core.ViewerSession.Companion.FT_LANDMARK
import app.linkpoint.core.ViewerSession.Companion.sortRegionSearchResults
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import app.linkpoint.core.tools.LandmarkAssetParser
import app.linkpoint.core.tools.LandmarkParser
import app.linkpoint.core.tools.MapTiles
import app.linkpoint.core.tools.ResolvedFavoriteLandmark
import app.linkpoint.core.tools.ResolvedFavoritesSnapshot
import app.linkpoint.core.tools.ResolvedLandmark
import kotlinx.coroutines.*
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.put
import java.util.UUID

/** Query simulator map blocks in the grid rectangle `minX..maxX` by `minY..maxY` (`MapBlockRequest` -> `MapBlockReply`). */
internal fun ViewerSession.requestMapBlocksImpl(minX: Int, maxX: Int, minY: Int, maxY: Int) {
    if (_state.value != ConnectionState.CONNECTED) return
    if (pendingMapNameTarget != null || activeRegionSearch != null) return
    mapBlockRequestActiveUntilMs = monotonicClock() + 3_000L
    val loX = minOf(minX, maxX).coerceIn(0, 65535)
    val hiX = maxOf(minX, maxX).coerceIn(0, 65535)
    val loY = minOf(minY, maxY).coerceIn(0, 65535)
    val hiY = maxOf(minY, maxY).coerceIn(0, 65535)
    circuit?.send(Messages.mapBlockRequest(agentId, sessionId, loX, hiX, loY, hiY))
}

/**
 * Resolve a simulator's region name from grid coordinates `(gridX, gridY)`, checking the
 * current region and cached [mapBlocks] before issuing a `MapBlockRequest`.
 * Returns `null` gracefully if the region is offline or the lookup times out.
 */
internal suspend fun ViewerSession.resolveRegionNameByGridCoordsImpl(gridX: Int, gridY: Int, timeoutMs: Long = 3_000L): String? {
    if (gridX <= 0 && gridY <= 0) return null
    val cur = _region.value
    if (cur != null && cur.gridX == gridX && cur.gridY == gridY) {
        cur.name?.takeIf { it.isNotBlank() }?.let { return it }
    }
    mapBlocksBacking[gridX to gridY]?.name?.takeIf { it.isNotBlank() }?.let { return it }
    if (_state.value != ConnectionState.CONNECTED) return null
    if (pendingMapNameTarget != null || activeRegionSearch != null) return null
    requestMapBlocks(gridX, gridX, gridY, gridY)
    return withTimeoutOrNull(timeoutMs) {
        _mapBlocks
            .mapNotNull { blocks -> blocks[gridX to gridY]?.name?.takeIf { it.isNotBlank() } }
            .first()
    }
}

internal fun ViewerSession.scheduleFavoriteLandmarksResolution(
    landmarks: List<InventoryItem>,
    favoritesLoaded: Boolean,
    viewerAssetCap: String,
) {
    favoriteResolutionJob?.cancel()
    if (_state.value != ConnectionState.CONNECTED) return
    if (!favoritesLoaded && landmarks.isEmpty()) return
    favoriteResolutionJob = scope.launch(Dispatchers.IO) {
        val resolved = resolveFavoriteLandmarksList(landmarks)
        // The combine() inputs are derived asynchronously from the same
        // inventory, so favoritesLoaded can be stale by publish time;
        // re-derive it from the current inventory before publishing.
        val inv = _inventory.value
        val favId = favoritesFolderId(inv)
        val currentlyLoaded = favId != null && favId in inv.loaded
        val authoritative = (favoritesLoaded || currentlyLoaded) && (landmarks.isEmpty() || resolved.isNotEmpty() || viewerAssetCap.isNotBlank())
        _resolvedFavoriteLandmarks.value = ResolvedFavoritesSnapshot(
            loaded = authoritative,
            items = resolved,
        )
    }
}

private suspend fun ViewerSession.resolveFavoriteLandmarksList(
    landmarks: List<InventoryItem>,
): List<ResolvedFavoriteLandmark> {
    if (landmarks.isEmpty()) return emptyList()
    val semaphore = Semaphore(LANDMARK_FETCH_CONCURRENCY)
    return coroutineScope {
        landmarks.map { item ->
            async {
                semaphore.withPermit {
                    resolveSingleFavoriteLandmark(item)
                }
            }
        }.awaitAll().filterNotNull()
    }
}

private suspend fun ViewerSession.resolveSingleFavoriteLandmark(
    item: InventoryItem,
): ResolvedFavoriteLandmark? {
    currentCoroutineContext().ensureActive()
    val cleanName = item.name.trim()
    if (cleanName.isEmpty()) return null
    val assetId = resolveLandmarkAssetId(item) ?: return null
    if (assetId == Messages.NULL_UUID) return null
    val parsed = landmarkAssetCache[assetId] ?: try {
        val raw = fetchAssetText(assetId, FT_LANDMARK)
        LandmarkParser.parse(raw)?.also { landmarkAssetCache[assetId] = it }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) {
        null
    } ?: return null
    val regionName = try {
        resolveRegionNameByGridCoords(parsed.gridX, parsed.gridY)?.trim()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) {
        null
    } ?: return null
    if (regionName.isEmpty()) return null
    val candidate = ResolvedFavoriteLandmark(
        itemId = item.id,
        assetId = assetId,
        name = cleanName,
        regionName = regionName,
        x = parsed.localX,
        y = parsed.localY,
        z = parsed.localZ,
    )
    // Guard against region names that fail LoginClient.normalizeStart validation.
    if (runCatching { LoginClient.normalizeStart(candidate.toStartLocationUri()) }.isFailure) {
        return null
    }
    return candidate
}

/**
 * Grid-wide chunked, deduplicated `MapBlockRequest` loader for the World Map viewport.
 * Splits large rectangles into aligned 8x8 chunks ordered nearest-to-center first, skips
 * chunks queried within the cache TTL unless [forceRefresh] is true, and returns the number
 * of chunk requests transmitted.
 */
internal fun ViewerSession.requestMapBlocksForViewportImpl(
    minX: Int,
    maxX: Int,
    minY: Int,
    maxY: Int,
    centerX: Float = (minX + maxX) / 2f,
    centerY: Float = (minY + maxY) / 2f,
    forceRefresh: Boolean = false,
): Int {
    if (_state.value != ConnectionState.CONNECTED) return 0
    if (pendingMapNameTarget != null || activeRegionSearch != null) return 0
    val chunks = mapBlockScheduler.planChunks(
        minX = minX,
        maxX = maxX,
        minY = minY,
        maxY = maxY,
        centerX = centerX,
        centerY = centerY,
        forceRefresh = forceRefresh,
    )
    if (chunks.isEmpty()) return 0
    mapBlockRequestActiveUntilMs = monotonicClock() + 3_000L
    _mapBlocksLoading.value = true
    val activeCircuit = circuit ?: return 0
    for (chunk in chunks) {
        activeCircuit.send(
            Messages.mapBlockRequest(
                agentId = agentId,
                sessionId = sessionId,
                minX = chunk.minX,
                maxX = chunk.maxX,
                minY = chunk.minY,
                maxY = chunk.maxY,
            ),
        )
    }
    return chunks.size
}

/**
 * Request detailed map items (agent dots, telehubs, infohubs, land for sale, events, popular
 * places, classifieds) for a simulator identified by [regionHandle] via `MapItemRequest`
 * (Low 410). Deduplicated per `(regionHandle, itemType)` pair with a 15-second cooldown unless
 * [forceRefresh] is true, so toggling on a new layer fetches only the newly enabled item types
 * immediately.
 */
internal fun ViewerSession.requestRegionMapItemsImpl(
    regionHandle: Long,
    itemTypes: List<Int> = MapItemType.DEFAULT_SIM_INFO_TYPES,
    forceRefresh: Boolean = false,
): Int {
    if (_state.value != ConnectionState.CONNECTED || regionHandle <= 0L || itemTypes.isEmpty()) return 0
    val activeCircuit = circuit ?: return 0
    val now = monotonicClock()
    var sent = 0
    for (itemType in itemTypes.distinct()) {
        val key = regionHandle to itemType
        val last = mapItemLastRequestedMs[key]
        if (!forceRefresh && last != null && (now - last) < MAP_ITEM_REFRESH_COOLDOWN_MS) {
            continue
        }
        mapItemLastRequestedMs[key] = now
        activeCircuit.send(
            Messages.mapItemRequest(
                agentId = agentId,
                sessionId = sessionId,
                itemType = itemType,
                regionHandle = regionHandle,
            ),
        )
        sent++
    }
    return sent
}

/**
 * Fetch and parse the Landmark asset (`assetType = 3`) via `ViewerAsset` (`?landmark_id=<uuid>`)
 * with disk cache support. Returns null if the asset cannot be downloaded or parsed.
 */
internal suspend fun ViewerSession.fetchLandmarkAssetImpl(assetId: UUID): app.linkpoint.core.tools.LandmarkAssetData? {
    val bytes = try {
        fetchLandmarkAssetBytes(assetId, timeoutMs = 15_000)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) {
        return null
    }
    return LandmarkAssetParser.parse(String(bytes, Charsets.UTF_8))
}

/**
 * Resolve loaded `Favorites` and `Landmarks` inventory items onto World Map grid coordinates
 * so they can be displayed as interactive map pins and inspected in the World Map Landmarks tab.
 */
internal fun ViewerSession.resolveLandmarksForMapImpl(forceRefresh: Boolean = false) {
    if (_state.value != ConnectionState.CONNECTED) return
    publishDerivedLandmarks()
    val favs = _favoriteLandmarks.value
    val all = _allLandmarks.value
    val favIds = favs.map { it.id }.toHashSet()
    val combined = LinkedHashMap<UUID, InventoryItem>()
    for (item in favs) combined[item.id] = item
    for (item in all) combined.putIfAbsent(item.id, item)
    if (combined.isEmpty()) return

    val currentResolved = _resolvedLandmarks.value
    val toResolve = ArrayList<Pair<InventoryItem, Boolean>>()
    val favoriteFlagUpdates = HashMap<UUID, ResolvedLandmark>()
    for ((id, item) in combined) {
        val existing = currentResolved[id]
        val isFav = id in favIds
        if (!forceRefresh && existing != null && existing.status == ResolvedLandmark.Status.RESOLVED) {
            if (existing.isFavorite != isFav) {
                favoriteFlagUpdates[id] = existing.copy(isFavorite = isFav)
            }
            continue
        }
        if (landmarkResolutionInFlight.add(id)) {
            toResolve += item to isFav
        }
    }
    if (favoriteFlagUpdates.isNotEmpty()) {
        synchronized(resolvedLandmarksLock) {
            val current = _resolvedLandmarks.value
            if (current !== indexedResolvedLandmarksSnapshot) {
                rebuildResolvedLandmarkEnrichmentIndexesLocked(current)
            }
            val next = LinkedHashMap<UUID, ResolvedLandmark>(current.size + favoriteFlagUpdates.size)
            next.putAll(current)
            for ((id, updated) in favoriteFlagUpdates) {
                val prev = next.put(id, updated)
                indexLandmarkForEnrichmentLocked(id, prev, updated)
            }
            publishResolvedLandmarksLocked(next)
        }
    }
    if (toResolve.isEmpty()) return

    // Seed pending entries so the UI reflects loaded landmarks immediately.
    synchronized(resolvedLandmarksLock) {
        val current = _resolvedLandmarks.value
        if (current !== indexedResolvedLandmarksSnapshot) {
            rebuildResolvedLandmarkEnrichmentIndexesLocked(current)
        }
        var next: LinkedHashMap<UUID, ResolvedLandmark>? = null
        for ((item, isFav) in toResolve) {
            val existing = (next ?: current)[item.id]
            if (existing == null) {
                val assetId = resolveLandmarkAssetId(item)
                val pending = ResolvedLandmark(
                    itemId = item.id,
                    assetId = assetId,
                    name = item.name,
                    description = item.description,
                    isFavorite = isFav,
                    status = ResolvedLandmark.Status.PENDING,
                )
                val target = next ?: LinkedHashMap(current).also { next = it }
                val prev = target.put(item.id, pending)
                indexLandmarkForEnrichmentLocked(item.id, prev, pending)
            }
        }
        val published = next
        if (published != null) {
            publishResolvedLandmarksLocked(published)
        }
    }

    val job = scope.launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
        try {
            val resolved = coroutineScope {
                val semaphore = Semaphore(LANDMARK_FETCH_CONCURRENCY)
                toResolve.map { (item, isFav) ->
                    async {
                        semaphore.withPermit {
                            try {
                                item.id to resolveSingleLandmark(item, isFav)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Throwable) {
                                null
                            }
                        }
                    }
                }.awaitAll().filterNotNull()
            }
            if (resolved.isNotEmpty()) {
                synchronized(resolvedLandmarksLock) {
                    val current = _resolvedLandmarks.value
                    if (current !== indexedResolvedLandmarksSnapshot) {
                        rebuildResolvedLandmarkEnrichmentIndexesLocked(current)
                    }
                    val next = LinkedHashMap<UUID, ResolvedLandmark>(current.size + resolved.size)
                    next.putAll(current)
                    for ((id, entry) in resolved) {
                        val prev = next.put(id, entry)
                        indexLandmarkForEnrichmentLocked(id, prev, entry)
                    }
                    publishResolvedLandmarksLocked(next)
                }
                val requestedCoords = HashSet<Pair<Int, Int>>()
                for ((_, entry) in resolved) {
                    val gx = entry.gridX ?: continue
                    val gy = entry.gridY ?: continue
                    val key = gx to gy
                    if (!mapBlocksBacking.containsKey(key) && requestedCoords.add(key)) {
                        val _ = requestMapBlocksForViewport(
                            minX = gx,
                            maxX = gx,
                            minY = gy,
                            maxY = gy,
                            centerX = gx + 0.5f,
                            centerY = gy + 0.5f,
                        )
                    }
                }
            }
        } finally {
            for ((item, _) in toResolve) {
                val _ = landmarkResolutionInFlight.remove(item.id)
            }
        }
    }
    val _ = mapLandmarkResolutionJobs.add(job)
    val _ = job.invokeOnCompletion {
        val _ = mapLandmarkResolutionJobs.remove(job)
    }
    val _ = job.start()
}

private suspend fun ViewerSession.resolveSingleLandmark(item: InventoryItem, isFavorite: Boolean): ResolvedLandmark {
    val assetId = resolveLandmarkAssetId(item)
    val hint = LandmarkAssetParser.parseLocationHint(item.name, item.description)

    // 1. Primary path: fetch Landmark asset via ViewerAsset capability.
    val assetData = if (assetId != null && assetId != Messages.NULL_UUID) {
        fetchLandmarkAsset(assetId)
    } else {
        null
    }
    if (assetData != null && assetData.gridX != null && assetData.gridY != null && assetData.regionHandle != null) {
        val block = mapBlocksBacking[assetData.gridX to assetData.gridY]
        val currentRegion = _region.value?.takeIf { it.handle == assetData.regionHandle }
        val regionName = block?.name?.takeIf { it.isNotBlank() }
            ?: currentRegion?.name?.takeIf { it.isNotBlank() }
            ?: hint?.regionName
        return ResolvedLandmark(
            itemId = item.id,
            assetId = assetId,
            name = item.name,
            description = item.description,
            isFavorite = isFavorite,
            regionHandle = assetData.regionHandle,
            regionName = regionName,
            gridX = assetData.gridX,
            gridY = assetData.gridY,
            localX = assetData.localX,
            localY = assetData.localY,
            localZ = assetData.localZ,
            status = ResolvedLandmark.Status.RESOLVED,
            regionId = assetData.regionId,
        )
    }

    // 2. Fallback path: match region-name hint against already-loaded map blocks or current region.
    if (hint != null) {
        val matchedBlock = mapBlocksBacking.firstValueOrNull {
            MapTiles.isBlockOnline(it) && it.name.equals(hint.regionName, ignoreCase = true)
        }
        if (matchedBlock != null) {
            return ResolvedLandmark(
                itemId = item.id,
                assetId = assetId,
                name = item.name,
                description = item.description,
                isFavorite = isFavorite,
                regionHandle = MapTiles.regionHandle(matchedBlock.x, matchedBlock.y),
                regionName = matchedBlock.name,
                gridX = matchedBlock.x,
                gridY = matchedBlock.y,
                localX = hint.localX,
                localY = hint.localY,
                localZ = hint.localZ,
                status = ResolvedLandmark.Status.RESOLVED,
            )
        }
        val cur = _region.value
        if (cur != null && cur.handle != 0L && cur.name.equals(hint.regionName, ignoreCase = true)) {
            return ResolvedLandmark(
                itemId = item.id,
                assetId = assetId,
                name = item.name,
                description = item.description,
                isFavorite = isFavorite,
                regionHandle = cur.handle,
                regionName = cur.name,
                gridX = cur.gridX,
                gridY = cur.gridY,
                localX = hint.localX,
                localY = hint.localY,
                localZ = hint.localZ,
                status = ResolvedLandmark.Status.RESOLVED,
                regionId = cur.regionId,
            )
        }
        return ResolvedLandmark(
            itemId = item.id,
            assetId = assetId,
            name = item.name,
            description = item.description,
            isFavorite = isFavorite,
            regionName = hint.regionName,
            localX = hint.localX,
            localY = hint.localY,
            localZ = hint.localZ,
            status = ResolvedLandmark.Status.UNRESOLVED,
        )
    }

    return ResolvedLandmark(
        itemId = item.id,
        assetId = assetId,
        name = item.name,
        description = item.description,
        isFavorite = isFavorite,
        status = ResolvedLandmark.Status.UNRESOLVED,
    )
}

internal fun ViewerSession.enrichResolvedLandmarksFromBlocks(blocks: List<MapBlockInfo>) {
    if (blocks.isEmpty()) return
    synchronized(resolvedLandmarksLock) {
        val current = _resolvedLandmarks.value
        if (current.isEmpty()) return
        if (current !== indexedResolvedLandmarksSnapshot) {
            rebuildResolvedLandmarkEnrichmentIndexesLocked(current)
        }
        if (landmarksNeedingRegionNameByGrid.isEmpty() && unresolvedLandmarksByRegionName.isEmpty()) {
            return
        }
        var updates: HashMap<UUID, ResolvedLandmark>? = null
        for (blk in blocks) {
            if (landmarksNeedingRegionNameByGrid.isNotEmpty() && blk.name.isNotBlank()) {
                val gridMatches = landmarksNeedingRegionNameByGrid[blk.x to blk.y]
                if (gridMatches != null) {
                    for (id in gridMatches) {
                        val lm = current[id] ?: continue
                        if (lm.gridX == blk.x && lm.gridY == blk.y && lm.regionName.isNullOrBlank()) {
                            val target = updates ?: HashMap<UUID, ResolvedLandmark>().also { updates = it }
                            target[id] = lm.copy(regionName = blk.name)
                        }
                    }
                }
            }
            if (unresolvedLandmarksByRegionName.isNotEmpty() && MapTiles.isBlockOnline(blk)) {
                val nameMatches = unresolvedLandmarksByRegionName[blk.name.lowercase()]
                if (nameMatches != null) {
                    for (id in nameMatches) {
                        val lm = current[id] ?: continue
                        if (lm.status != ResolvedLandmark.Status.RESOLVED && !lm.regionName.isNullOrBlank()) {
                            val target = updates ?: HashMap<UUID, ResolvedLandmark>().also { updates = it }
                            target[id] = lm.copy(
                                regionHandle = MapTiles.regionHandle(blk.x, blk.y),
                                regionName = blk.name,
                                gridX = blk.x,
                                gridY = blk.y,
                                status = ResolvedLandmark.Status.RESOLVED,
                            )
                        }
                    }
                }
            }
        }
        val affected = updates ?: return
        val next = LinkedHashMap(current)
        for ((id, updated) in affected) {
            val previous = next.put(id, updated)
            indexLandmarkForEnrichmentLocked(id, previous, updated)
        }
        publishResolvedLandmarksLocked(next)
    }
}

/** Result of a non-preempting background Region Tracker `MapNameRequest` lookup. */
sealed interface RegionTrackerLookupResult {
    /** Simulator returned a matching [MapBlockInfo] (which may be online or access=254 offline). */
    data class Found(val block: MapBlockInfo) : RegionTrackerLookupResult

    /** Simulator finished replying with no matching block for the tracked region name. */
    data object NotFound : RegionTrackerLookupResult

    /** Yielded because a World Map search or teleport lookup was busy, preempted, or session disconnected. */
    data object Yielded : RegionTrackerLookupResult
}

/**
 * Live partial-name World Map region search (`MapNameRequest` -> accumulated `MapBlockReply`).
 * Accumulates all online matching [MapBlockInfo] entries until the `(0, 0, "")` sentinel
 * arrives or [timeoutMs] elapses, isolated from active [teleport] lookups and viewport
 * [requestMapBlocks] tile fetches.
 */
internal suspend fun ViewerSession.searchRegionsByNameImpl(query: String, timeoutMs: Long = 8_000L): List<MapBlockInfo> {
    requireConnected()
    val trimmed = query.trim()
    if (trimmed.isEmpty()) return emptyList()
    val search = RegionNameSearchWait(query = trimmed)
    synchronized(mapSearchLock) {
        activeRegionSearch?.let { previous ->
            previous.preempted = true
            val snapshot = sortRegionSearchResults(previous.results.values, previous.query)
            val _ = previous.done.complete(snapshot)
        }
        activeRegionSearch = search
    }
    circuit!!.send(Messages.mapNameRequest(agentId, sessionId, trimmed))
    return try {
        withTimeoutOrNull(timeoutMs) { search.done.await() }
            ?: synchronized(mapSearchLock) {
                sortRegionSearchResults(search.results.values, search.query)
            }
    } finally {
        synchronized(mapSearchLock) {
            if (activeRegionSearch === search) {
                activeRegionSearch = null
            }
        }
    }
}

/**
 * Background Region Tracker lookup over `MapNameRequest` -> `MapBlockReply` that yields whenever
 * an active World Map search ([activeRegionSearch]) or teleport lookup ([pendingMapNameTarget])
 * is in flight so user-initiated map actions are never cancelled or corrupted.
 */
internal suspend fun ViewerSession.queryTrackedRegionByNameIfIdleImpl(
    regionName: String,
    timeoutMs: Long = 5_000L,
): RegionTrackerLookupResult {
    if (_state.value != ConnectionState.CONNECTED) return RegionTrackerLookupResult.Yielded
    val activeCircuit = circuit ?: return RegionTrackerLookupResult.Yielded
    val trimmed = regionName.trim()
    if (trimmed.isEmpty()) return RegionTrackerLookupResult.NotFound
    val search = RegionNameSearchWait(query = trimmed, includeOffline = true)
    val installed = synchronized(mapSearchLock) {
        if (pendingMapNameTarget != null || activeRegionSearch != null) {
            false
        } else {
            activeRegionSearch = search
            true
        }
    }
    if (!installed) return RegionTrackerLookupResult.Yielded
    return try {
        activeCircuit.send(Messages.mapNameRequest(agentId, sessionId, trimmed))
        val blocks = withTimeoutOrNull(timeoutMs) { search.done.await() }
            ?: synchronized(mapSearchLock) {
                sortRegionSearchResults(search.results.values, search.query)
            }
        if (search.preempted || pendingMapNameTarget != null || _state.value != ConnectionState.CONNECTED) {
            RegionTrackerLookupResult.Yielded
        } else {
            val exact = blocks.firstOrNull { it.name.equals(trimmed, ignoreCase = true) }
            if (exact != null) {
                RegionTrackerLookupResult.Found(exact)
            } else {
                RegionTrackerLookupResult.NotFound
            }
        }
    } finally {
        synchronized(mapSearchLock) {
            if (activeRegionSearch === search) {
                activeRegionSearch = null
            }
        }
    }
}

internal fun ViewerSession.seedCurrentRegionMapBlock() {
    val r = _region.value ?: return
    if (r.handle == 0L) return
    val name = r.name?.takeIf { it.isNotBlank() } ?: return
    val key = r.gridX to r.gridY
    val existing = mapBlocksBacking[key]
    if (existing != null && existing.name == name) return
    mapBlocksBacking[key] = MapBlockInfo(
        x = r.gridX,
        y = r.gridY,
        name = name,
        access = r.access ?: 13,
        regionFlags = 0L,
        waterHeight = (r.waterHeight ?: 20f).toInt().coerceIn(0, 255),
        agents = (_nearby.value.size + 1).coerceAtMost(255),
        mapImageId = Messages.NULL_UUID,
    )
    mapBlocksDirty.set(false)
    _mapBlocks.value = mapBlocksBacking.toMap()
    cancelMapStateFlushIfIdle()
}

internal fun ViewerSession.scheduleMapStateFlush() {
    if (!mapStateFlushScheduled.compareAndSet(false, true)) return
    synchronized(mapStateFlushLock) {
        if (!mapStateFlushScheduled.get()) return
        mapStateFlushJob?.cancel()
        mapStateFlushJob = scope.launch {
            delay(mapStateFlushWindowMs)
            flushPendingMapState(fromScheduledJob = true)
        }
    }
}

internal fun ViewerSession.flushPendingMapState(fromScheduledJob: Boolean) {
    synchronized(mapStateFlushLock) {
        if (fromScheduledJob && !mapStateFlushScheduled.get()) return
        mapStateFlushScheduled.set(false)
        if (!fromScheduledJob) {
            mapStateFlushJob?.cancel()
        }
        mapStateFlushJob = null
    }
    if (mapBlocksDirty.getAndSet(false)) {
        _mapBlocks.value = mapBlocksBacking.toMap()
    }
    if (mapItemsDirty.getAndSet(false)) {
        _mapItems.value = mapItemsBacking.toMap()
    }
}

internal fun ViewerSession.cancelMapStateFlushIfIdle() {
    if (mapBlocksDirty.get() || mapItemsDirty.get()) return
    synchronized(mapStateFlushLock) {
        if (!mapBlocksDirty.get() && !mapItemsDirty.get()) {
            mapStateFlushScheduled.set(false)
            mapStateFlushJob?.cancel()
            mapStateFlushJob = null
        }
    }
}

internal fun ViewerSession.resetMapStateCoalescing() {
    synchronized(mapStateFlushLock) {
        mapStateFlushScheduled.set(false)
        mapStateFlushJob?.cancel()
        mapStateFlushJob = null
    }
    mapBlocksDirty.set(false)
    mapItemsDirty.set(false)
}
