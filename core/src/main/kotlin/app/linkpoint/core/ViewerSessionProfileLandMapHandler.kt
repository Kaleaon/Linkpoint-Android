package app.linkpoint.core

import app.linkpoint.core.ViewerSession.Companion.FT_LANDMARK
import app.linkpoint.core.ViewerSession.Companion.MAX_TERRAIN_RAW_DOWNLOAD_BYTES
import app.linkpoint.core.ViewerSession.Companion.TERRAIN_RAW_SIZE_BYTES
import app.linkpoint.core.ViewerSession.Companion.sortRegionSearchResults
import app.linkpoint.core.chat.ChatOutboundPipeline
import app.linkpoint.core.image.LocalTextureRegistry
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import app.linkpoint.core.parcel.ParcelPropertiesRequestIntent
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.MaterialUpdate
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.applyMaterialIdUpdates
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

private fun ViewerSession.currentGlobalPosition(): Triple<Double, Double, Double> {
    val reg = _region.value
    val handle = reg?.handle ?: 0L
    val regOriginX = ((handle ushr 32) and 0xFFFFFFFFL).toDouble()
    val regOriginY = (handle and 0xFFFFFFFFL).toDouble()
    val pos = _agentPosition.value
    val lx = (pos?.x ?: 128f).toDouble()
    val ly = (pos?.y ?: 128f).toDouble()
    val lz = (pos?.z ?: 25f).toDouble()
    return Triple(regOriginX + lx, regOriginY + ly, lz)
}

internal fun ViewerSession.updateOwnProfileImpl(
    about: String,
    profileUrl: String,
    imageId: UUID?,
    flAbout: String = "",
    flImageId: UUID? = null,
    allowPublish: Boolean = true,
    maturePublish: Boolean = false,
) {
    requireConnected()
    circuit!!.send(
        Messages.avatarPropertiesUpdate(
            agentId = agentId,
            sessionId = sessionId,
            imageId = imageId ?: Messages.NULL_UUID,
            flImageId = flImageId ?: Messages.NULL_UUID,
            aboutText = about,
            flAboutText = flAbout,
            allowPublish = allowPublish,
            maturePublish = maturePublish,
            profileUrl = profileUrl,
        ),
    )
    system("Updated resident profile")
}

internal suspend fun ViewerSession.requestAvatarPicksImpl(avatarId: UUID): List<AvatarPickSummary> {
    requireConnected()
    val wait = CompletableDeferred<List<AvatarPickSummary>>()
    picksWaits.put(avatarId, wait)?.cancel()
    circuit!!.send(Messages.genericMessage(agentId, sessionId, "avatarpicksrequest", listOf(avatarId.toString())))
    return try {
        withTimeoutOrNull(8_000) { wait.await() } ?: emptyList()
    } finally {
        picksWaits.remove(avatarId, wait)
    }
}

internal suspend fun ViewerSession.requestPickDetailImpl(avatarId: UUID, pickId: UUID): AvatarPickDetail? {
    requireConnected()
    val wait = CompletableDeferred<AvatarPickDetail>()
    pickDetailWaits.put(pickId, wait)?.cancel()
    circuit!!.send(Messages.genericMessage(agentId, sessionId, "pickinforequest", listOf(avatarId.toString(), pickId.toString())))
    return try {
        withTimeoutOrNull(8_000) { wait.await() }
    } finally {
        pickDetailWaits.remove(pickId, wait)
    }
}

internal fun ViewerSession.savePickImpl(
    name: String,
    description: String,
    pickId: UUID = UUID.randomUUID(),
    posGlobal: Triple<Double, Double, Double>? = null,
    parcelId: UUID? = null,
    snapshotId: UUID? = null,
): UUID {
    requireConnected()
    val (gx, gy, gz) = posGlobal ?: currentGlobalPosition()
    val effectiveParcelId = parcelId ?: Messages.NULL_UUID
    circuit!!.send(
        Messages.pickInfoUpdate(
            agentId = agentId,
            sessionId = sessionId,
            pickId = pickId,
            creatorId = agentId,
            parcelId = effectiveParcelId,
            name = name.trim().ifBlank { "My Pick" },
            desc = description.trim(),
            snapshotId = snapshotId ?: Messages.NULL_UUID,
            posGlobalX = gx,
            posGlobalY = gy,
            posGlobalZ = gz,
        ),
    )
    system("Saved pick \"${name.trim().ifBlank { "My Pick" }}\"")
    return pickId
}

internal fun ViewerSession.deletePickImpl(pickId: UUID) {
    requireConnected()
    circuit!!.send(Messages.pickDelete(agentId, sessionId, pickId))
    system("Deleted pick")
}

internal suspend fun ViewerSession.requestAvatarClassifiedsImpl(avatarId: UUID): List<AvatarClassifiedSummary> {
    requireConnected()
    val wait = CompletableDeferred<List<AvatarClassifiedSummary>>()
    classifiedsWaits.put(avatarId, wait)?.cancel()
    circuit!!.send(Messages.genericMessage(agentId, sessionId, "avatarclassifiedsrequest", listOf(avatarId.toString())))
    return try {
        withTimeoutOrNull(8_000) { wait.await() } ?: emptyList()
    } finally {
        classifiedsWaits.remove(avatarId, wait)
    }
}

internal suspend fun ViewerSession.requestClassifiedDetailImpl(classifiedId: UUID): AvatarClassifiedDetail? {
    requireConnected()
    val wait = CompletableDeferred<AvatarClassifiedDetail>()
    classifiedDetailWaits.put(classifiedId, wait)?.cancel()
    circuit!!.send(Messages.classifiedInfoRequest(agentId, sessionId, classifiedId))
    return try {
        withTimeoutOrNull(8_000) { wait.await() }
    } finally {
        classifiedDetailWaits.remove(classifiedId, wait)
    }
}

/** Resolve a directory parcel UUID to its simulator name and global coordinates (`ParcelInfoRequest` -> `ParcelInfoReply`). */
internal suspend fun ViewerSession.requestParcelInfoImpl(parcelId: UUID): ParcelDirectoryInfo? {
    requireConnected()
    val wait = CompletableDeferred<ParcelDirectoryInfo>()
    parcelInfoWaits.put(parcelId, wait)?.cancel()
    circuit!!.send(Messages.parcelInfoRequest(agentId, sessionId, parcelId))
    return try {
        withTimeoutOrNull(8_000) { wait.await() }
    } finally {
        parcelInfoWaits.remove(parcelId, wait)
    }
}

/**
 * Resolve a directory parcel UUID via `ParcelInfoRequest` and teleport to its global
 * coordinates (or simulator name fallback). Respects RLVa location teleport restrictions.
 */
internal suspend fun ViewerSession.teleportToParcelImpl(parcelId: UUID): Boolean {
    requireConnected()
    if (!checkManualTeleportAllowedWhileSeated()) return false
    if (!rlva.canTeleportLocation()) {
        _notices.tryEmit(ViewerNotice.Error("Teleporting by location is restricted by RLVa", typedReason = SessionNoticeReason.RlvaTeleportLocationRestricted))
        return false
    }
    val info = requestParcelInfo(parcelId) ?: run {
        _notices.tryEmit(ViewerNotice.Error("Parcel details unavailable for teleport", typedReason = SessionNoticeReason.ParcelDetailsUnavailableForTeleport))
        return false
    }
    val label = "${info.name.ifBlank { info.simName }} (${info.localX.toInt()}, ${info.localY.toInt()}, ${info.localZ.toInt()})"
    return when {
        info.regionHandle != 0L -> teleportByRegionHandle(
            regionHandle = info.regionHandle,
            x = info.localX,
            y = info.localY,
            z = info.localZ,
            destinationLabel = label,
        )

        info.simName.isNotBlank() -> {
            teleport(info.simName, info.localX, info.localY, info.localZ)
            true
        }

        else -> {
            _notices.tryEmit(ViewerNotice.Error("Destination coordinates unavailable for ${info.name}", typedReason = SessionNoticeReason.DestinationCoordinatesUnavailable(info.name)))
            false
        }
    }
}

/**
 * Teleport directly to a group-owned parcel returned by `PlacesReply` (Low 30).
 * Uses [parcel.parcelId] when populated, otherwise teleports via the parcel's global
 * coordinates (`regionHandle` + local offset) or simulator name fallback.
 * Respects RLVa location teleport restrictions.
 */
internal suspend fun ViewerSession.teleportToParcelImpl(parcel: GroupParcelInfo): Boolean {
    if (parcel.parcelId != Messages.NULL_UUID) {
        return teleportToParcel(parcel.parcelId)
    }
    requireConnected()
    if (!checkManualTeleportAllowedWhileSeated()) return false
    if (!rlva.canTeleportLocation()) {
        _notices.tryEmit(ViewerNotice.Error("Teleporting by location is restricted by RLVa", typedReason = SessionNoticeReason.RlvaTeleportLocationRestricted))
        return false
    }
    val label = "${parcel.name.ifBlank { parcel.simName }} (${parcel.localX.toInt()}, ${parcel.localY.toInt()}, ${parcel.localZ.toInt()})"
    return when {
        parcel.regionHandle != 0L -> teleportByRegionHandle(
            regionHandle = parcel.regionHandle,
            x = parcel.localX,
            y = parcel.localY,
            z = parcel.localZ,
            destinationLabel = label,
        )

        parcel.simName.isNotBlank() -> {
            teleport(parcel.simName, parcel.localX, parcel.localY, parcel.localZ)
            true
        }

        else -> {
            _notices.tryEmit(ViewerNotice.Error("Destination coordinates unavailable for ${parcel.name}", typedReason = SessionNoticeReason.DestinationCoordinatesUnavailable(parcel.name)))
            false
        }
    }
}

/** Resolve a directory event ID to its simulator name, description, and global coordinates (`EventInfoRequest` -> `EventInfoReply`). */
internal suspend fun ViewerSession.requestEventInfoImpl(eventId: Long): EventDirectoryInfo? {
    requireConnected()
    val wait = CompletableDeferred<EventDirectoryInfo>()
    eventInfoWaits.put(eventId, wait)?.cancel()
    circuit!!.send(Messages.eventInfoRequest(agentId, sessionId, eventId))
    return try {
        withTimeoutOrNull(8_000) { wait.await() }
    } finally {
        eventInfoWaits.remove(eventId, wait)
    }
}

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
        val authoritative = favoritesLoaded && (landmarks.isEmpty() || resolved.isNotEmpty() || viewerAssetCap.isNotBlank())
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
            val snapshot = sortRegionSearchResults(previous.results.values, previous.query)
            previous.done.complete(snapshot)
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

internal fun ViewerSession.saveClassifiedImpl(
    name: String,
    description: String,
    classifiedId: UUID = UUID.randomUUID(),
    priceForListing: Int = 50,
    category: Long = 1L,
    classifiedFlags: Int = 0,
    posGlobal: Triple<Double, Double, Double>? = null,
    parcelId: UUID? = null,
    snapshotId: UUID? = null,
): UUID {
    requireConnected()
    val (gx, gy, gz) = posGlobal ?: currentGlobalPosition()
    val effectiveParcelId = parcelId ?: Messages.NULL_UUID
    val safePrice = priceForListing.coerceAtLeast(0)
    circuit!!.send(
        Messages.classifiedInfoUpdate(
            agentId = agentId,
            sessionId = sessionId,
            classifiedId = classifiedId,
            category = category.coerceAtLeast(0L),
            name = name.trim().ifBlank { "Classified Ad" },
            desc = description.trim(),
            parcelId = effectiveParcelId,
            snapshotId = snapshotId ?: Messages.NULL_UUID,
            posGlobalX = gx,
            posGlobalY = gy,
            posGlobalZ = gz,
            classifiedFlags = classifiedFlags,
            priceForListing = safePrice,
        ),
    )
    system("Published classified \"${name.trim().ifBlank { "Classified Ad" }}\"")
    return classifiedId
}

internal fun ViewerSession.deleteClassifiedImpl(classifiedId: UUID) {
    requireConnected()
    circuit!!.send(Messages.classifiedDelete(agentId, sessionId, classifiedId))
    system("Deleted classified")
}

internal suspend fun ViewerSession.requestAvatarNotesImpl(avatarId: UUID): String? {
    requireConnected()
    val wait = CompletableDeferred<String>()
    notesWaits.put(avatarId, wait)?.cancel()
    circuit!!.send(Messages.genericMessage(agentId, sessionId, "avatarnotesrequest", listOf(avatarId.toString())))
    return try {
        withTimeoutOrNull(8_000) { wait.await() }
    } finally {
        notesWaits.remove(avatarId, wait)
    }
}

internal fun ViewerSession.updateAvatarNotesImpl(avatarId: UUID, notes: String) {
    requireConnected()
    circuit!!.send(Messages.avatarNotesUpdate(agentId, sessionId, avatarId, notes))
    system("Saved private resident notes")
}

internal fun ViewerSession.requestEstateCovenantImpl() {
    requireConnected()
    circuit!!.send(Messages.estateCovenantRequest(agentId, sessionId))
}

/** Request an estate Top Scripts or Top Colliders report (`LandStatRequest`, Low 421). */
internal fun ViewerSession.requestLandStatImpl(
    reportType: LandStatReportType,
    requestFlags: Long = LandStatRequestFlags.NONE,
    filter: String = "",
    parcelLocalId: Int = 0,
) {
    requireConnected()
    synchronized(landStatLock) {
        landStatEntriesByKey.clear()
        _landStatReport.value = LandStatReportState(
            reportType = reportType,
            requestFlags = requestFlags,
            entries = emptyList(),
            totalObjectCount = 0,
            isLoading = true,
            hasReceivedReply = false,
        )
    }
    circuit!!.send(
        Messages.landStatRequest(
            agentId = agentId,
            sessionId = sessionId,
            reportType = reportType,
            requestFlags = requestFlags,
            filter = filter,
            parcelLocalId = parcelLocalId,
        ),
    )
}

/**
 * Return a selected object from `LandStatReply` by task UUID (`ParcelReturnObjects` `TaskIDs`)
 * or by local ID (`DeRezObject` `DEST_RETURN_TO_OWNER`) without requiring the object to be in
 * the avatar's local [SceneStore].
 */
internal fun ViewerSession.returnLandStatTaskImpl(
    taskId: UUID,
    taskLocalId: Long = 0L,
    parcelLocalId: Int = this@returnLandStatTaskImpl._parcel.value?.localId ?: 0,
): Boolean {
    val activeCircuit = circuit
    if (_state.value != ConnectionState.CONNECTED || activeCircuit == null) return false
    return when {
        taskId != Messages.NULL_UUID -> {
            activeCircuit.send(
                Messages.parcelReturnObjects(
                    agentId = agentId,
                    sessionId = sessionId,
                    localId = parcelLocalId.coerceAtLeast(0),
                    returnType = 16L,
                    taskIds = listOf(taskId),
                ),
            )
            system("Requested return of estate object $taskId")
            true
        }

        taskLocalId > 0L -> {
            activeCircuit.send(
                Messages.deRezObject(
                    agentId = agentId,
                    sessionId = sessionId,
                    localIds = listOf(taskLocalId),
                    destination = Messages.DEST_RETURN_TO_OWNER,
                    destFolderId = Messages.NULL_UUID,
                    groupId = _activeGroupId.value ?: Messages.NULL_UUID,
                ),
            )
            system("Requested return of estate object #$taskLocalId")
            true
        }

        else -> false
    }
}

internal fun ViewerSession.clearLandStatState() {
    synchronized(landStatLock) {
        landStatEntriesByKey.clear()
        _landStatReport.value = LandStatReportState()
    }
}

internal fun ViewerSession.sendEstateOwnerMessageImpl(method: String, params: List<String> = emptyList()) {
    requireConnected()
    circuit!!.send(Messages.estateOwnerMessage(agentId, sessionId, method, params))
    system("Sent estate command: $method")
}

/**
 * Returns true when the current agent is authorized to freeze, unfreeze, eject, or
 * eject-and-ban residents on [parcel] (parcel owner, estate owner, estate manager,
 * or owning-group member with `GP_LAND_ADMIN`).
 */
internal fun ViewerSession.canModerateParcelAvatarsImpl(
    parcel: ParcelInfo? = this@canModerateParcelAvatarsImpl._parcel.value,
    region: RegionInfo? = this@canModerateParcelAvatarsImpl._region.value,
): Boolean = run {
    app.linkpoint.core.model.canModerateParcelAvatars(
        parcel = parcel,
        selfId = selfId,
        groups = _groups.value,
        estateOwnerId = _estateCovenant.value?.estateOwnerId,
        isEstateManager = canManageEstate(region),
    )
}

/**
 * Sends a reliable `FreezeUser` (Low 168) UDP packet to freeze (`unfreeze = false`, `Flags = 0`)
 * or unfreeze (`unfreeze = true`, `Flags = 1`) [targetId] on the current parcel.
 * Returns `false` if [targetId] is self/nil or the current agent lacks parcel moderation rights.
 */
internal fun ViewerSession.freezeParcelUserImpl(targetId: UUID, unfreeze: Boolean = false): Boolean = run {
    if (targetId == selfId || (targetId.mostSignificantBits == 0L && targetId.leastSignificantBits == 0L)) return false
    if (!canModerateParcelAvatars()) return false
    requireConnected()
    circuit!!.send(Messages.freezeUser(agentId, sessionId, targetId, unfreeze = unfreeze))
    system(if (unfreeze) "Sent parcel unfreeze for $targetId" else "Sent parcel freeze for $targetId")
    true
}

/**
 * Sends a reliable `EjectUser` (Low 167) UDP packet to eject (`banFromParcel = false`, `Flags = 0`)
 * or eject and ban (`banFromParcel = true`, `Flags = 1`) [targetId] from the current parcel.
 * Returns `false` if [targetId] is self/nil or the current agent lacks parcel moderation rights.
 */
internal fun ViewerSession.ejectParcelUserImpl(targetId: UUID, banFromParcel: Boolean = false): Boolean = run {
    if (targetId == selfId || (targetId.mostSignificantBits == 0L && targetId.leastSignificantBits == 0L)) return false
    if (!canModerateParcelAvatars()) return false
    requireConnected()
    circuit!!.send(Messages.ejectUser(agentId, sessionId, targetId, banFromParcel = banFromParcel))
    system(if (banFromParcel) "Sent parcel eject and ban for $targetId" else "Sent parcel eject for $targetId")
    true
}

/** Request live `RegionInfo` (Low 142) metadata from the current simulator. */
internal fun ViewerSession.requestRegionInfoImpl() {
    requireConnected()
    circuit!!.send(Messages.requestRegionInfo(agentId, sessionId))
}

/** Request both `RegionInfo` and estate settings/access lists (`getinfo`). */
internal fun ViewerSession.requestEstateInfoImpl() {
    requireConnected()
    circuit!!.send(Messages.requestRegionInfo(agentId, sessionId))
    circuit!!.send(Messages.estateOwnerMessage(agentId, sessionId, "getinfo"))
}

/**
 * Add or remove an avatar or group from an estate access list using `estateaccessdelta`.
 * [flags] should be a combination of [EstateAccessDeltaFlags].
 */
internal fun ViewerSession.updateEstateAccessImpl(flags: Int, targetId: UUID) {
    sendEstateOwnerMessage(
        method = "estateaccessdelta",
        params = listOf(agentId.toString(), flags.toString(), targetId.toString()),
    )
}

/** Update region-level flags, agent limit, object bonus, and maturity via `setregioninfo`. */
internal fun ViewerSession.setRegionInfoImpl(
    blockTerraform: Boolean,
    blockFly: Boolean,
    allowDamage: Boolean,
    allowLandResell: Boolean,
    agentLimit: Int,
    objectBonus: Float,
    simAccess: Int,
    restrictPushObject: Boolean,
    allowParcelChanges: Boolean,
) {
    fun yn(v: Boolean): String = if (v) "Y" else "N"
    sendEstateOwnerMessage(
        method = "setregioninfo",
        params = listOf(
            yn(blockTerraform),
            yn(blockFly),
            yn(allowDamage),
            yn(allowLandResell),
            agentLimit.coerceAtLeast(1).toString(),
            String.format(java.util.Locale.US, "%.2f", objectBonus.coerceAtLeast(0f)),
            simAccess.toString(),
            yn(restrictPushObject),
            yn(allowParcelChanges),
        ),
    )
}

/** Toggle region debug switches (`Disable Scripts`, `Disable Collisions`, `Disable Physics`). */
internal fun ViewerSession.setRegionDebugImpl(
    disableScripts: Boolean,
    disableCollisions: Boolean,
    disablePhysics: Boolean,
) {
    fun yn(v: Boolean): String = if (v) "Y" else "N"
    sendEstateOwnerMessage(
        method = "setregiondebug",
        params = listOf(yn(disableScripts), yn(disableCollisions), yn(disablePhysics)),
    )
}

/**
 * Update the 4 region ground diffuse detail textures via `EstateOwnerMessage("texturedetail", ...)`.
 * Follow with [commitTerrainTextures] to publish the change to the region.
 */
internal fun ViewerSession.setTerrainDetailTexturesImpl(textureIds: List<UUID>) {
    val normalized = List(4) { idx -> textureIds.getOrNull(idx) ?: Messages.NULL_UUID }
    sendEstateOwnerMessage(
        method = "texturedetail",
        params = normalized.mapIndexed { idx, id -> "$idx $id" },
    )
}

/**
 * Update the 4 corner terrain elevation start heights and height ranges (SW, NW, SE, NE)
 * via `EstateOwnerMessage("textureheights", ...)`, clamping negative values to `0f`.
 * Follow with [commitTerrainTextures] to publish the change to the region.
 */
internal fun ViewerSession.setTerrainElevationRangesImpl(
    startHeights: FloatArray,
    heightRanges: FloatArray,
) {
    val params = List(4) { idx ->
        val rawStart = startHeights.getOrNull(idx) ?: 10f
        val rawRange = heightRanges.getOrNull(idx) ?: 40f
        val start = (if (rawStart.isFinite()) rawStart else 10f).coerceAtLeast(0f)
        val range = (if (rawRange.isFinite()) rawRange else 40f).coerceAtLeast(0f)
        String.format(java.util.Locale.US, "%d %.4f %.4f", idx, start, range)
    }
    sendEstateOwnerMessage(
        method = "textureheights",
        params = params,
    )
}

/** Commit pending `texturedetail` and `textureheights` updates via `EstateOwnerMessage("texturecommit")`. */
internal fun ViewerSession.commitTerrainTexturesImpl() {
    sendEstateOwnerMessage(
        method = "texturecommit",
        params = emptyList(),
    )
}

/** Bake the region's current terrain heightmap as the revert baseline via `EstateOwnerMessage("terrain", ["bake"])`. */
internal fun ViewerSession.bakeTerrainImpl() {
    sendEstateOwnerMessage(
        method = "terrain",
        params = listOf("bake"),
    )
}

/**
 * Request and download the region's `.raw` terrain file via `EstateOwnerMessage("terrain", ["download filename", filename])`
 * followed by `InitiateDownload` -> `RequestXfer` -> `SendXferPacket` / `ConfirmXferPacket`.
 */
internal suspend fun ViewerSession.downloadTerrainRawImpl(
    filename: String = this@downloadTerrainRawImpl.defaultTerrainRawFilename(),
    onProgress: (receivedBytes: Int, totalBytes: Int?) -> Unit = { _, _ -> },
): ByteArray {
    requireConnected()
    val cleanName = filename.substringAfterLast('/').substringAfterLast('\\').trim()
        .ifBlank { defaultTerrainRawFilename() }
    val pending = PendingTerrainDownload(filename = cleanName, onProgress = onProgress)
    pendingTerrainDownloads[cleanName] = pending
    try {
        sendEstateOwnerMessage(
            method = "terrain",
            params = listOf("download filename", cleanName),
        )
        return withTimeoutOrNull(terrainRawXferTimeoutMs) { pending.completion.await() }
            ?: throw java.io.IOException("Timed out waiting for terrain RAW download.")
    } finally {
        pendingTerrainDownloads.remove(cleanName, pending)
        pending.activeXferId?.let { activeTerrainDownloadXfers.remove(it) }
    }
}

/**
 * Validate and upload a 256×256 `.raw` terrain file (`851,968` bytes) via
 * `EstateOwnerMessage("terrain", ["upload filename", filename])` and outbound Xfer
 * (`RequestXfer` -> `SendXferPacket` / `ConfirmXferPacket`).
 */
internal suspend fun ViewerSession.uploadTerrainRawImpl(
    payload: ByteArray,
    filename: String = this@uploadTerrainRawImpl.defaultTerrainRawFilename(),
    onProgress: (sentBytes: Int, totalBytes: Int) -> Unit = { _, _ -> },
) {
    require(payload.size == TERRAIN_RAW_SIZE_BYTES) {
        "Terrain RAW file must be exactly $TERRAIN_RAW_SIZE_BYTES bytes (256x256x13), got ${payload.size} bytes."
    }
    requireConnected()
    val cleanName = filename.substringAfterLast('/').substringAfterLast('\\').trim()
        .ifBlank { defaultTerrainRawFilename() }
    val pending = PendingTerrainUpload(
        filename = cleanName,
        payload = payload,
        onProgress = onProgress,
    )
    pendingTerrainUploads[cleanName] = pending
    try {
        sendEstateOwnerMessage(
            method = "terrain",
            params = listOf("upload filename", cleanName),
        )
        withTimeoutOrNull(terrainRawXferTimeoutMs) { pending.completion.await() }
            ?: throw java.io.IOException("Timed out waiting for terrain RAW upload.")
    } finally {
        pendingTerrainUploads.remove(cleanName, pending)
        pending.activeXferId?.let { xferId ->
            activeTerrainUploadXfers.remove(xferId)?.let { active ->
                synchronized(active) {
                    active.retryJob?.cancel()
                    active.retryJob = null
                }
            }
        }
    }
}

internal fun ViewerSession.onInitiateDownload(m: Incoming.InitiateDownload) {
    val viewerClean = m.viewerFilename.substringAfterLast('/').substringAfterLast('\\').trim()
    val simClean = m.simFilename.substringAfterLast('/').substringAfterLast('\\').trim()
    val pending = pendingTerrainDownloads[m.viewerFilename]
        ?: pendingTerrainDownloads[viewerClean]
        ?: pendingTerrainDownloads[m.simFilename]
        ?: pendingTerrainDownloads[simClean]
        ?: pendingTerrainDownloads.values.singleOrNull()
        ?: return
    if (pending.activeXferId != null) return
    val xferId = nextXferId.getAndIncrement()
    val active = ActiveTerrainDownloadXfer(xferId = xferId, download = pending)
    pending.activeXferId = xferId
    activeTerrainDownloadXfers[xferId] = active
    circuit?.send(
        Messages.requestXfer(
            xferId = xferId,
            filename = m.simFilename.ifBlank { pending.filename },
            filePath = Messages.XFER_FILE_PATH_NONE,
            deleteOnCompletion = true,
            useBigPackets = false,
        ),
    )
}

internal fun ViewerSession.onTerrainDownloadSendXferPacket(
    xfer: ActiveTerrainDownloadXfer,
    m: Incoming.SendXferPacket,
) {
    synchronized(xfer) {
        if (activeTerrainDownloadXfers[m.xferId] !== xfer) return
        val pktNum = m.packetNum
        if (pktNum < xfer.expectedPacket) {
            circuit?.send(Messages.confirmXferPacket(m.xferId, pktNum.toLong()))
            return
        }
        if (pktNum > xfer.expectedPacket) {
            val distance = pktNum - xfer.expectedPacket
            if (distance <= MAX_BUFFERED_TASK_XFER_PACKETS &&
                xfer.futurePackets.size < MAX_BUFFERED_TASK_XFER_PACKETS
            ) {
                xfer.futurePackets.putIfAbsent(pktNum, m)
            }
            return
        }
        var current: Incoming.SendXferPacket? = m
        while (current != null) {
            if (current.packetNum == 0) {
                if (current.data.size < 4) {
                    activeTerrainDownloadXfers.remove(m.xferId, xfer)
                    val _ = xfer.download.completion.completeExceptionally(
                        java.io.IOException("Terrain RAW download packet 0 was truncated."),
                    )
                    return
                }
                val declaredSize = WireReader(current.data).s32()
                val payloadLen = current.data.size - 4
                if (declaredSize < 0 || declaredSize > MAX_TERRAIN_RAW_DOWNLOAD_BYTES || payloadLen > MAX_TERRAIN_RAW_DOWNLOAD_BYTES) {
                    activeTerrainDownloadXfers.remove(m.xferId, xfer)
                    val _ = xfer.download.completion.completeExceptionally(
                        java.io.IOException("Terrain RAW download exceeded maximum allowed size."),
                    )
                    return
                }
                xfer.declaredSize = declaredSize
                xfer.buffer.write(current.data, 4, payloadLen)
            } else {
                if (current.data.size > MAX_TERRAIN_RAW_DOWNLOAD_BYTES - xfer.buffer.size()) {
                    activeTerrainDownloadXfers.remove(m.xferId, xfer)
                    val _ = xfer.download.completion.completeExceptionally(
                        java.io.IOException("Terrain RAW download exceeded maximum allowed size."),
                    )
                    return
                }
                xfer.buffer.write(current.data)
            }
            xfer.expectedPacket++
            circuit?.send(Messages.confirmXferPacket(m.xferId, current.packetNum.toLong()))
            val totalHint = xfer.declaredSize.takeIf { it > 0 }
            xfer.download.onProgress(xfer.buffer.size(), totalHint)
            if (current.isLastPacket) {
                activeTerrainDownloadXfers.remove(m.xferId, xfer)
                val assembled = xfer.buffer.toByteArray().let { bytes ->
                    if (xfer.declaredSize in 0 until bytes.size) bytes.copyOf(xfer.declaredSize) else bytes
                }
                val _ = xfer.download.completion.complete(assembled)
                return
            }
            current = xfer.futurePackets.remove(xfer.expectedPacket)
        }
    }
}

internal fun ViewerSession.onTerrainUploadRequestXfer(m: Incoming.RequestXfer): Boolean {
    val cleanName = m.filename.substringAfterLast('/').substringAfterLast('\\').trim()
    val pending = pendingTerrainUploads[m.filename]
        ?: pendingTerrainUploads[cleanName]
        ?: return false
    if (pending.activeXferId == m.xferId && activeTerrainUploadXfers.containsKey(m.xferId)) {
        return true
    }
    val chunkSize = if (m.useBigPackets) {
        UdpAssetUploader.BIG_XFER_CHUNK_BYTES
    } else {
        UdpAssetUploader.DEFAULT_XFER_CHUNK_BYTES
    }
    val totalPackets = maxOf(1, (pending.payload.size + chunkSize - 1) / chunkSize)
    val active = ActiveTerrainUploadXfer(
        xferId = m.xferId,
        upload = pending,
        chunkSize = chunkSize,
        totalPackets = totalPackets,
    )
    pending.activeXferId = m.xferId
    activeTerrainUploadXfers[m.xferId] = active
    synchronized(active) {
        if (activeTerrainUploadXfers[m.xferId] === active) {
            sendTerrainUploadPacketLocked(active)
        }
    }
    return true
}

internal fun ViewerSession.onTerrainUploadConfirmXferPacket(m: Incoming.ConfirmXferPacket): Boolean {
    val active = activeTerrainUploadXfers[m.xferId] ?: return false
    synchronized(active) {
        if (activeTerrainUploadXfers[m.xferId] !== active) return false
        if (m.packetNum != active.currentPacket) return true
        active.retryJob?.cancel()
        active.retryJob = null
        val confirmedBytes = minOf((active.currentPacket + 1) * active.chunkSize, active.upload.payload.size)
        active.upload.onProgress(confirmedBytes, active.upload.payload.size)
        if (active.currentPacket + 1 >= active.totalPackets) {
            activeTerrainUploadXfers.remove(m.xferId, active)
            val _ = active.upload.completion.complete(Unit)
        } else {
            active.currentPacket++
            sendTerrainUploadPacketLocked(active)
        }
    }
    return true
}

private fun ViewerSession.sendTerrainUploadPacketLocked(active: ActiveTerrainUploadXfer) {
    val pktNum = active.currentPacket
    val payload = active.upload.payload
    val offset = pktNum * active.chunkSize
    val end = minOf(offset + active.chunkSize, payload.size)
    val chunk = if (offset < end) payload.copyOfRange(offset, end) else ByteArray(0)
    val isLast = pktNum == active.totalPackets - 1
    val totalSizePrefix = if (pktNum == 0) payload.size else null
    val outgoing = Messages.sendXferPacket(
        xferId = active.xferId,
        packetNum = pktNum,
        payload = chunk,
        isLast = isLast,
        totalSizePrefix = totalSizePrefix,
    )
    circuit?.send(outgoing)
    active.retryJob?.cancel()
    val retryInterval = terrainRawRetryIntervalMs
    val maxRetries = terrainRawMaxRetries
    active.retryJob = scope.launch {
        repeat(maxRetries) {
            delay(retryInterval)
            val shouldResend = synchronized(active) {
                activeTerrainUploadXfers[active.xferId] === active && active.currentPacket == pktNum
            }
            if (!shouldResend) return@launch
            circuit?.send(outgoing)
        }
        delay(retryInterval)
        val exhausted = synchronized(active) {
            if (activeTerrainUploadXfers[active.xferId] === active && active.currentPacket == pktNum) {
                activeTerrainUploadXfers.remove(active.xferId, active)
                active.retryJob = null
                true
            } else {
                false
            }
        }
        if (exhausted) {
            try {
                circuit?.send(Messages.abortXfer(active.xferId, -1))
            } catch (_: Exception) {
                // Best-effort abort notification.
            }
            val _ = active.upload.completion.completeExceptionally(
                java.io.IOException("Timed out waiting for simulator to confirm terrain RAW packet $pktNum."),
            )
        }
    }
}

internal fun ViewerSession.onTerrainAbortXfer(m: Incoming.AbortXfer) {
    val dl = activeTerrainDownloadXfers.remove(m.xferId)
    if (dl != null) {
        val _ = dl.download.completion.completeExceptionally(
            java.io.IOException("Simulator aborted terrain RAW download (code ${m.result})."),
        )
    }
    val ul = activeTerrainUploadXfers.remove(m.xferId)
    if (ul != null) {
        synchronized(ul) {
            ul.retryJob?.cancel()
            ul.retryJob = null
        }
        val _ = ul.upload.completion.completeExceptionally(
            java.io.IOException("Simulator aborted terrain RAW upload (code ${m.result})."),
        )
    }
}

internal fun ViewerSession.applyRegionTerrainTexturesAndHeightsImpl(
    textureIds: List<UUID>,
    startHeights: FloatArray,
    heightRanges: FloatArray,
) {
    setRegionTerrainTextures(textureIds)
    setRegionTerrainHeights(startHeights, heightRanges)
    commitRegionTerrainTextures()
}

/**
 * Assign a new estate covenant notecard by asset UUID (or pass [Messages.NULL_UUID] to reset
 * the covenant) via `EstateOwnerMessage("estatechangecovenantid", ...)`, then request a
 * refreshed covenant reply.
 */
internal fun ViewerSession.changeEstateCovenantImpl(assetId: UUID) {
    sendEstateOwnerMessage("estatechangecovenantid", listOf(assetId.toString()))
    requestEstateCovenant()
}

internal fun ViewerSession.handleEstateOwnerReply(reply: EstateOwnerReply) {
    when (reply) {
        is EstateOwnerReply.EstateUpdateInfo -> {
            _estateSettings.value = EstateSettingsState(
                estateId = reply.estateId,
                parentEstateId = reply.parentEstateId,
                estateName = reply.estateName,
                estateOwnerId = reply.estateOwnerId,
                estateFlags = reply.estateFlags,
                sunHour = reply.sunHour,
                covenantId = reply.covenantId,
                covenantTimestamp = reply.covenantTimestamp,
                abuseEmail = reply.abuseEmail,
                loaded = true,
            )
            reply.estateOwnerId?.let { requestNames(listOf(it)) }
        }

        is EstateOwnerReply.SetAccess -> {
            _estateAccess.update { cur ->
                cur.copy(
                    estateId = if (reply.estateId != 0L) reply.estateId else cur.estateId,
                    allowedAgents = reply.allowedAgents ?: cur.allowedAgents,
                    allowedGroups = reply.allowedGroups ?: cur.allowedGroups,
                    bannedAgents = reply.bannedAgents ?: cur.bannedAgents,
                    managers = reply.managers ?: cur.managers,
                    loaded = true,
                )
            }
            val avatarIds = buildList {
                reply.allowedAgents?.let(::addAll)
                reply.bannedAgents?.let(::addAll)
                reply.managers?.let(::addAll)
            }
            if (avatarIds.isNotEmpty()) requestNames(avatarIds)
            reply.allowedGroups?.takeIf { it.isNotEmpty() }?.let { requestGroupNames(it) }
        }

        is EstateOwnerReply.SetManagers -> {
            _estateAccess.update { cur ->
                cur.copy(
                    estateId = reply.estateId ?: cur.estateId,
                    managers = reply.managers,
                    loaded = true,
                )
            }
            if (reply.managers.isNotEmpty()) requestNames(reply.managers)
        }

        is EstateOwnerReply.SetAllowedGroups -> {
            _estateAccess.update { cur ->
                cur.copy(
                    estateId = reply.estateId ?: cur.estateId,
                    allowedGroups = reply.allowedGroups,
                    loaded = true,
                )
            }
            if (reply.allowedGroups.isNotEmpty()) requestGroupNames(reply.allowedGroups)
        }

        is EstateOwnerReply.SetBanned -> {
            _estateAccess.update { cur ->
                cur.copy(
                    estateId = reply.estateId ?: cur.estateId,
                    bannedAgents = reply.bannedAgents,
                    loaded = true,
                )
            }
            if (reply.bannedAgents.isNotEmpty()) requestNames(reply.bannedAgents)
        }

        is EstateOwnerReply.Unknown -> Unit
    }
}

/**
 * Validate and transmit a confirmed land purchase (`ParcelBuy`, Low 213) for personal or group
 * ownership, immediately log a [PaymentNotice], and request a live balance refresh. Rejects
 * invalid, unauthorized, over-balance, or unaccepted-covenant purchases locally without
 * transmitting any packet.
 */
internal fun ViewerSession.buyCurrentParcelImpl(
    buyForGroup: Boolean = false,
    groupId: UUID? = null,
    covenantLoaded: Boolean = false,
    covenantAccepted: Boolean = false,
): ParcelPurchaseSubmissionResult {
    if (_state.value != ConnectionState.CONNECTED || circuit == null) {
        return ParcelPurchaseSubmissionResult.Disconnected
    }
    val cur = _parcel.value
    val selectedGroup = if (buyForGroup) {
        val targetGid = groupId ?: _activeGroupId.value
        targetGid?.let { gid -> _groups.value.firstOrNull { it.id == gid } }
    } else {
        null
    }
    val validation = ParcelPurchaseValidator.validatePurchase(
        parcel = cur,
        selfId = selfId,
        currentBalance = _balance.value,
        buyForGroup = buyForGroup,
        selectedGroup = selectedGroup,
        covenantId = _estateCovenant.value?.covenantId,
        covenantLoaded = covenantLoaded,
        covenantAccepted = covenantAccepted,
    )
    if (validation !is ParcelPurchaseValidationResult.Valid) {
        return ParcelPurchaseSubmissionResult.Rejected(validation)
    }
    val parcel = cur!!
    val effectiveGroupId = if (buyForGroup) selectedGroup!!.id else Messages.NULL_UUID
    val parcelLabel = parcel.name.ifBlank { "Parcel" }
    val desc = if (buyForGroup) {
        "Land purchase for group ${selectedGroup!!.name} (${parcel.areaSqm} m²)"
    } else {
        "Land purchase (${parcel.areaSqm} m²)"
    }
    val notice = PaymentNotice(
        id = nextId(),
        direction = PaymentDirection.OUTGOING,
        status = PaymentStatus.SENT,
        targetId = parcel.ownerId,
        targetName = parcelLabel,
        isResident = false,
        ownerName = parcel.ownerId?.let { if (parcel.ownerIsGroup) resolveGroupNameOrNull(it) else names[it] },
        amount = validation.price,
        description = desc,
        timestampMs = clock(),
    )
    _paymentNotices.update { (listOf(notice) + it).take(MAX_PAYMENT_NOTICES) }
    circuit!!.send(
        Messages.parcelBuy(
            agentId = agentId,
            sessionId = sessionId,
            localId = parcel.localId,
            price = validation.price,
            area = parcel.areaSqm.coerceAtLeast(0),
            groupId = effectiveGroupId,
            finalBuy = true,
            isGroupOwned = buyForGroup,
            removeContribution = false,
        ),
    )
    circuit!!.send(Messages.moneyBalanceRequest(agentId, sessionId))
    system("Sent parcel purchase request for \"$parcelLabel\" (L$ ${validation.price})")
    return ParcelPurchaseSubmissionResult.Sent(notice)
}

/**
 * Validate and transmit a confirmed parcel access pass purchase (`ParcelBuyPass`, Low 206),
 * log a [PaymentNotice], and request a live balance refresh.
 */
internal fun ViewerSession.buyParcelPassImpl(): ParcelPurchaseSubmissionResult {
    if (_state.value != ConnectionState.CONNECTED || circuit == null) {
        return ParcelPurchaseSubmissionResult.Disconnected
    }
    val cur = _parcel.value
    val validation = ParcelPurchaseValidator.validatePassPurchase(
        parcel = cur,
        currentBalance = _balance.value,
    )
    if (validation !is ParcelPurchaseValidationResult.Valid) {
        return ParcelPurchaseSubmissionResult.Rejected(validation)
    }
    val parcel = cur!!
    val parcelLabel = parcel.name.ifBlank { "Parcel" }
    val durationLabel = if (parcel.passHours > 0f) {
        val formatted = if (parcel.passHours % 1f == 0f) "${parcel.passHours.toInt()}h" else "${parcel.passHours}h"
        "Parcel access pass ($formatted)"
    } else {
        "Parcel access pass"
    }
    val notice = PaymentNotice(
        id = nextId(),
        direction = PaymentDirection.OUTGOING,
        status = PaymentStatus.SENT,
        targetId = parcel.ownerId,
        targetName = parcelLabel,
        isResident = false,
        ownerName = parcel.ownerId?.let { if (parcel.ownerIsGroup) resolveGroupNameOrNull(it) else names[it] },
        amount = validation.price,
        description = durationLabel,
        timestampMs = clock(),
    )
    _paymentNotices.update { (listOf(notice) + it).take(MAX_PAYMENT_NOTICES) }
    circuit!!.send(Messages.parcelBuyPass(agentId, sessionId, parcel.localId))
    circuit!!.send(Messages.moneyBalanceRequest(agentId, sessionId))
    system("Bought parcel access pass for \"$parcelLabel\" (L$ ${validation.price})")
    return ParcelPurchaseSubmissionResult.Sent(notice)
}

internal fun ViewerSession.reclaimCurrentParcelImpl() {
    requireConnected()
    val cur = _parcel.value ?: return
    if (cur.localId < 0) return
    circuit!!.send(Messages.parcelReclaim(agentId, sessionId, cur.localId))
    system("Sent parcel reclaim request")
}

/** Permanently abandon/release the current owned parcel via `ParcelRelease` (Low 212). */
internal fun ViewerSession.abandonCurrentParcelImpl(): Boolean {
    if (_state.value != ConnectionState.CONNECTED || circuit == null) return false
    val cur = _parcel.value ?: return false
    if (cur.localId < 0 || !canReleaseParcel(cur)) return false
    circuit!!.send(Messages.parcelRelease(agentId, sessionId, cur.localId))
    system("Sent parcel release request for \"${cur.name.ifBlank { "Parcel" }}\"")
    return true
}

internal fun ViewerSession.deedCurrentParcelToGroupImpl(groupId: UUID) {
    requireConnected()
    val cur = _parcel.value ?: return
    if (cur.localId < 0) return
    circuit!!.send(Messages.parcelDeedToGroup(agentId, sessionId, groupId, cur.localId))
    system("Deeded parcel to group")
}

/** Request parcel properties for a 4m-aligned region rectangle (`ParcelPropertiesRequest`, Medium 11). */
internal fun ViewerSession.requestParcelPropertiesImpl(
    west: Float,
    south: Float,
    east: Float,
    north: Float,
    snapSelection: Boolean = false,
    intent: ParcelPropertiesRequestIntent = ParcelPropertiesRequestIntent.INSPECTED_PARCEL_QUERY,
): Boolean {
    val activeCircuit = circuit
    if (_state.value != ConnectionState.CONNECTED || activeCircuit == null) return false
    val bounds = ParcelSelectionBounds.normalizeOrNull(west, south, east, north) ?: return false
    activeCircuit.send(
        Messages.parcelPropertiesRequest(
            agentId = agentId,
            sessionId = sessionId,
            sequenceId = parcelPropertiesState.allocateSequenceId(intent),
            west = bounds.west,
            south = bounds.south,
            east = bounds.east,
            north = bounds.north,
            snapSelection = snapSelection,
        ),
    )
    return true
}

/**
 * Validate and transmit a `ParcelDivide` (Low 211) request for a 4m-aligned region rectangle,
 * followed by a `ParcelPropertiesRequest` to refresh parcel metadata.
 * Rejects disconnected sessions, invalid/out-of-range/inverted bounds, and unauthorized callers
 * locally before transmitting any packet.
 */
internal fun ViewerSession.divideParcelImpl(
    west: Float,
    south: Float,
    east: Float,
    north: Float,
): ParcelBoundaryOpResult {
    val activeCircuit = circuit
    if (_state.value != ConnectionState.CONNECTED || activeCircuit == null) {
        return ParcelBoundaryOpResult.Disconnected
    }
    val bounds = ParcelSelectionBounds.normalizeOrNull(west, south, east, north)
        ?: return ParcelBoundaryOpResult.InvalidBounds
    if (!canDivideOrJoinParcel(_parcel.value)) {
        return ParcelBoundaryOpResult.NotAuthorized
    }
    activeCircuit.send(
        Messages.parcelDivide(
            agentId = agentId,
            sessionId = sessionId,
            west = bounds.west,
            south = bounds.south,
            east = bounds.east,
            north = bounds.north,
        ),
    )
    activeCircuit.send(
        Messages.parcelPropertiesRequest(
            agentId = agentId,
            sessionId = sessionId,
            sequenceId = parcelPropertiesState.allocateSequenceId(ParcelPropertiesRequestIntent.INSPECTED_PARCEL_QUERY),
            west = bounds.west,
            south = bounds.south,
            east = bounds.east,
            north = bounds.north,
            snapSelection = false,
        ),
    )
    system(
        "Sent parcel subdivide request (${bounds.west.toInt()}..${bounds.east.toInt()}m, " +
            "${bounds.south.toInt()}..${bounds.north.toInt()}m, ${bounds.areaSqm} m²)",
    )
    return ParcelBoundaryOpResult.Sent(bounds)
}

/**
 * Validate and transmit a `ParcelJoin` (Low 210) request for a 4m-aligned region rectangle,
 * followed by a `ParcelPropertiesRequest` to refresh parcel metadata.
 * Rejects disconnected sessions, invalid/out-of-range/inverted bounds, and unauthorized callers
 * locally before transmitting any packet.
 */
internal fun ViewerSession.joinParcelImpl(
    west: Float,
    south: Float,
    east: Float,
    north: Float,
): ParcelBoundaryOpResult {
    val activeCircuit = circuit
    if (_state.value != ConnectionState.CONNECTED || activeCircuit == null) {
        return ParcelBoundaryOpResult.Disconnected
    }
    val bounds = ParcelSelectionBounds.normalizeOrNull(west, south, east, north)
        ?: return ParcelBoundaryOpResult.InvalidBounds
    if (!canDivideOrJoinParcel(_parcel.value)) {
        return ParcelBoundaryOpResult.NotAuthorized
    }
    activeCircuit.send(
        Messages.parcelJoin(
            agentId = agentId,
            sessionId = sessionId,
            west = bounds.west,
            south = bounds.south,
            east = bounds.east,
            north = bounds.north,
        ),
    )
    activeCircuit.send(
        Messages.parcelPropertiesRequest(
            agentId = agentId,
            sessionId = sessionId,
            sequenceId = parcelPropertiesState.allocateSequenceId(ParcelPropertiesRequestIntent.INSPECTED_PARCEL_QUERY),
            west = bounds.west,
            south = bounds.south,
            east = bounds.east,
            north = bounds.north,
            snapSelection = false,
        ),
    )
    system(
        "Sent parcel join request (${bounds.west.toInt()}..${bounds.east.toInt()}m, " +
            "${bounds.south.toInt()}..${bounds.north.toInt()}m, ${bounds.areaSqm} m²)",
    )
    return ParcelBoundaryOpResult.Sent(bounds)
}

/**
 * Queue a PBR material modification for one face (the `gltf_json` form —
 * the official viewer's queueModify). False when the update is invalid
 * (null object id, negative side, empty JSON) — nothing is queued. The
 * server echoes the change back through the inbound 0x4175 / 0x80 paths.
 */
internal fun ViewerSession.queueFaceMaterialModifyImpl(objectId: UUID, side: Int, material: GltfMaterial): Boolean {
    if (app.linkpoint.core.image.LocalTextureRegistry.containsSyntheticUuid(material)) {
        return false
    }
    requireConnected()
    return materialWriter.queueModify(objectId, side, material.toGltfJson())
}

/**
 * Queue applying a base material asset to one face (the `asset_id` form —
 * the official viewer's queueApply). A null UUID blanks the override (the
 * viewer's blank form). False when the update is invalid — nothing is queued.
 */
internal fun ViewerSession.queueFaceMaterialApplyImpl(objectId: UUID, side: Int, assetId: UUID): Boolean {
    if (app.linkpoint.core.image.LocalTextureRegistry.isLocalTextureId(assetId)) {
        return false
    }
    requireConnected()
    return materialWriter.queueApply(objectId, side, assetId)
}

/**
 * Flush queued material updates to the region's ModifyMaterialParams cap
 * (explicit flush — the core has no per-frame idle hook; the shell calls
 * this, and [materialFlushNeeded] marks the 255-update trigger). False
 * when the cap is absent, the transport fails, or the reply's `success`
 * is not true; the queue is cleared either way — no retry, no re-queue
 * (the official viewer's rule).
 */
internal suspend fun ViewerSession.flushMaterialUpdatesImpl(): Boolean {
    requireConnected()
    val applied = materialWriter.flushAndReturnApplied() ?: return false
    applyOptimisticMaterialIds(applied)
    return true
}

private fun ViewerSession.applyOptimisticMaterialIds(updates: List<MaterialUpdate>) {
    if (updates.isEmpty()) return
    val byObject = LinkedHashMap<UUID, ArrayList<Pair<Int, UUID>>>()
    for (update in updates) {
        if (update is MaterialUpdate.Apply) {
            byObject.getOrPut(update.objectId) { ArrayList() } += update.side to update.assetId
        }
    }
    for ((objectId, faceUpdates) in byObject) {
        val liveObj = scene.findByFullId(objectId) ?: continue
        scene.updateObjectLocal(liveObj.localId) { obj ->
            obj.copy(materialIds = applyMaterialIdUpdates(obj.materialIds, faceUpdates))
        }
    }
}

/**
 * Commit one live material edit across multiple [sides] in a single batched
 * `ModifyMaterialParams` HTTP POST: filters to distinct non-negative face indices,
 * queues all valid face updates into [materialWriter], and executes one
 * [flushMaterialUpdates] call. Returns false while another commit is in flight,
 * when no valid sides are provided, or when the flush fails.
 */
internal suspend fun ViewerSession.commitFacesMaterialEditImpl(objectId: UUID, sides: Collection<Int>, material: GltfMaterial): Boolean {
    if (app.linkpoint.core.image.LocalTextureRegistry.containsSyntheticUuid(material)) {
        return false
    }
    requireConnected()
    if (materialEditInFlight) return false
    val validSides = sides.asSequence().filter { it >= 0 }.distinct().toList()
    if (validSides.isEmpty()) return false
    materialEditInFlight = true
    try {
        val gltfJson = material.toGltfJson()
        var queuedAny = false
        for (side in validSides) {
            if (materialWriter.queueModify(objectId, side, gltfJson)) {
                queuedAny = true
            }
        }
        if (!queuedAny) return false
        return flushMaterialUpdates()
    } finally {
        materialEditInFlight = false
    }
}

/**
 * Commit a legacy Blinn-Phong material update for [faceIndices] on [localId] via HTTP `PUT`
 * to the region's `RenderMaterials` capability URL (preserved verbatim with its original
 * `http://` or `https://` scheme).
 *
 * Delegates to [commitLegacyFaceMaterialsBatch] so single-prim and cross-prim callers share
 * synthetic-UUID rejection, verbatim capability URL handling, [ViewerSession.legacyMaterialEditInFlight]
 * single-flight guarding, and [legacyMaterialFetcher] cache updates.
 */
internal suspend fun ViewerSession.commitLegacyFaceMaterialsImpl(
    localId: Long,
    faceIndices: Collection<Int>,
    material: app.linkpoint.core.scene.LegacyMaterial?,
    legacyMaterialFetcher: app.linkpoint.core.scene.LegacyMaterialFetcher? = null,
): Boolean = commitLegacyFaceMaterialsBatch(
    entries = faceIndices.map { face ->
        app.linkpoint.core.scene.LegacyMaterialPutEntry(
            localId = localId,
            face = face,
            material = material,
        )
    },
    legacyMaterialFetcher = legacyMaterialFetcher,
)

/**
 * Commit a batch of legacy Blinn-Phong material updates across one or more prims via a single
 * HTTP `PUT` (`FullMaterialsPerFace`) to the region's `RenderMaterials` capability URL
 * (preserved verbatim with its original `http://` or `https://` scheme).
 *
 * Rejects any batch containing synthetic local-only texture UUIDs via
 * [app.linkpoint.core.image.LocalTextureRegistry.containsSyntheticUuid], prevents concurrent
 * overlapping commits via [ViewerSession.legacyMaterialEditInFlight], and updates or invalidates
 * [legacyMaterialFetcher] cache entries on success.
 */
internal suspend fun ViewerSession.commitLegacyFaceMaterialsBatchImpl(
    entries: List<app.linkpoint.core.scene.LegacyMaterialPutEntry>,
    legacyMaterialFetcher: app.linkpoint.core.scene.LegacyMaterialFetcher? = null,
): Boolean {
    if (
        entries.any { entry ->
            val mat = entry.material
            mat != null && app.linkpoint.core.image.LocalTextureRegistry.containsSyntheticUuid(mat)
        }
    ) {
        return false
    }
    requireConnected()
    val capUrl = _capabilities.value["RenderMaterials"]?.takeIf { it.isNotBlank() } ?: return false
    val validEntries = entries.asSequence()
        .filter { it.face >= 0 }
        .distinctBy { it.localId to it.face }
        .toList()
    if (validEntries.isEmpty()) return false
    if (legacyMaterialEditInFlight) return false
    legacyMaterialEditInFlight = true
    return try {
        val previousMaterialIds = if (legacyMaterialFetcher != null) {
            validEntries.asSequence()
                .mapNotNull { entry ->
                    scene.get(entry.localId)?.textures?.face(entry.face)?.materialId
                }
                .filter { it != app.linkpoint.core.scene.FaceAppearance.NULL_ID }
                .distinct()
                .toList()
        } else {
            emptyList()
        }
        val body = app.linkpoint.core.scene.LegacyMaterialCodec.encodePutRequest(validEntries)
        val resp = http.put(
            capUrl,
            body,
            "application/llsd+xml",
            mapOf("Accept" to "application/llsd+xml"),
            30_000,
            maxResponseBytes = Caps.MAX_CAPABILITY_RESPONSE_BYTES,
        )
        if (!resp.ok) return false
        if (legacyMaterialFetcher != null) {
            for (prevId in previousMaterialIds) {
                legacyMaterialFetcher.invalidate(prevId)
            }
            val decoded = runCatching {
                app.linkpoint.core.scene.LegacyMaterialCodec.decodeResponse(resp.body)
            }.getOrDefault(emptyMap())
            for ((id, mat) in decoded) {
                legacyMaterialFetcher.put(id, mat)
            }
        }
        true
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) {
        false
    } finally {
        legacyMaterialEditInFlight = false
    }
}

internal fun ViewerSession.sendInstantMessageImpl(toId: UUID, text: String, peerName: String? = null) {
    requireConnected()
    val t = text.trim()
    if (t.isEmpty()) return
    recordUserActivity()
    val resolvedPeer = peerName?.takeIf { it.isNotBlank() }
        ?: names[toId]?.takeIf { it.isNotBlank() }
        ?: _friends.value.firstOrNull { it.id == toId }?.name?.takeIf { it.isNotBlank() }
    if (!RlvaImGate.checkSendImOrNotice(this, toId, resolvedPeer)) return
    setImTyping(toId, false)
    val sid = Messages.imSessionId(agentId, toId)
    val chunks = ChatOutboundPipeline.prepareOutbound(t, channel = 0, options = chatOutboundOptionsBacking.copy(wrapOutgoingOoc = false))
    if (chunks.isEmpty()) return
    val emittedEntryIds = HashSet<Long>(chunks.size)
    val selfFullName = login!!.fullName
    for (chunk in chunks) {
        circuit!!.send(Messages.instantMessage(agentId, sessionId, selfFullName, toId, chunk))
        val entryId = appendLiveChat { id ->
            ChatEntry(
                id = id,
                kind = ChatKind.IM,
                fromId = toId,
                fromName = selfFullName,
                text = chunk,
                chatType = 1,
                sessionId = sid,
                outgoing = true,
                timestampMs = clock(),
                peerName = resolvedPeer,
            )
        }
        val _ = emittedEntryIds.add(entryId)
    }
    if (resolvedPeer == null && toId != Messages.NULL_UUID) {
        // Request only after the entry exists: a reply processed before
        // addChat would backfill nothing and leave peerName blank for good
        // (requestedNames also suppresses any re-request). The re-check
        // covers a reply to an earlier in-flight request landing between
        // the resolvedPeer lookup and addChat; a reply landing after the
        // re-check finds the entry already in _chat and backfills it.
        val learned = names[toId]?.takeIf { it.isNotBlank() }
        if (learned != null) {
            _chat.update { list ->
                list.map { e ->
                    if (e.id in emittedEntryIds && e.peerName.isNullOrBlank()) e.copy(peerName = learned) else e
                }
            }
        } else {
            requestNames(listOf(toId))
        }
    }
}

/**
 * Sends a 1-to-1 IM typing indicator (`ImDialog.TYPING_START` / `ImDialog.TYPING_STOP`) to
 * [toId]. Deduplicated per peer and safely no-ops when disconnected or targeting self/null.
 */
internal fun ViewerSession.setImTypingImpl(toId: UUID, typing: Boolean) {
    if (toId == Messages.NULL_UUID) return
    val c = circuit ?: run {
        if (!typing) synchronized(outgoingTypingLock) { outgoingImTypingPeers.remove(toId) }
        return
    }
    val fromName = login?.fullName ?: return
    if (toId == agentId) return
    val shouldSend = synchronized(outgoingTypingLock) {
        if (typing) {
            if (!typingSettingsBacking.sendImTypingIndicators || !RlvaImGate.canSendIm(rlva, toId, names[toId])) {
                false
            } else {
                outgoingImTypingPeers.add(toId)
            }
        } else {
            outgoingImTypingPeers.remove(toId)
        }
    }
    if (!shouldSend) return
    val dialog = if (typing) ImDialog.TYPING_START else ImDialog.TYPING_STOP
    c.send(Messages.instantMessage(agentId, sessionId, fromName, toId, "", dialog = dialog))
}

/** Clears unread count for Local Chat / Object IMs by advancing the local read cursor. */
internal fun ViewerSession.markLocalChatReadImpl() {
    synchronized(unreadCursorLock) {
        val latestLocalId = _chat.value
            .asSequence()
            .filter { it.kind != ChatKind.IM }
            .maxOfOrNull { it.id } ?: 0L
        if (latestLocalId > localChatReadCursorId) {
            localChatReadCursorId = latestLocalId
        }
    }
    recomputeChatUnreadState()
}

/** Clears unread count for a specific 1-to-1 IM session by advancing its read cursor. */
internal fun ViewerSession.markImSessionReadImpl(sessionId: UUID) {
    synchronized(unreadCursorLock) {
        val latestImId = _chat.value
            .asSequence()
            .filter { it.kind == ChatKind.IM && it.sessionId == sessionId }
            .maxOfOrNull { it.id } ?: 0L
        val current = imReadCursorIds[sessionId] ?: 0L
        if (latestImId > current) {
            imReadCursorIds[sessionId] = latestImId
        }
    }
    recomputeChatUnreadState()
}

/** Clears unread counts for all 1-to-1 IM sessions by advancing all IM read cursors. */
internal fun ViewerSession.markAllImsReadImpl() {
    synchronized(unreadCursorLock) {
        for (entry in _chat.value) {
            val sid = entry.sessionId ?: continue
            if (entry.kind != ChatKind.IM) continue
            val current = imReadCursorIds[sid] ?: 0L
            if (entry.id > current) {
                imReadCursorIds[sid] = entry.id
            }
        }
    }
    recomputeChatUnreadState()
}

/** Clears unread count for a specific group chat session by advancing its read cursor. */
internal fun ViewerSession.markGroupChatReadImpl(groupId: UUID) {
    synchronized(unreadCursorLock) {
        val latestGroupId = _groupChat.value[groupId].orEmpty().maxOfOrNull { it.id } ?: 0L
        val current = groupChatReadCursorIds[groupId] ?: 0L
        if (latestGroupId > current) {
            groupChatReadCursorIds[groupId] = latestGroupId
        }
    }
    recomputeChatUnreadState()
}

/** Clears unread counts for all group chat sessions by advancing all group read cursors. */
internal fun ViewerSession.markAllGroupChatsReadImpl() {
    synchronized(unreadCursorLock) {
        for ((groupId, entries) in _groupChat.value) {
            val latest = entries.maxOfOrNull { it.id } ?: continue
            val current = groupChatReadCursorIds[groupId] ?: 0L
            if (latest > current) {
                groupChatReadCursorIds[groupId] = latest
            }
        }
    }
    recomputeChatUnreadState()
}

/** Clears unread count for a specific ad-hoc conference session by advancing its read cursor. */
internal fun ViewerSession.markConferenceReadImpl(conferenceSessionId: UUID) {
    synchronized(unreadCursorLock) {
        val latestConfId = _conferenceChat.value[conferenceSessionId].orEmpty().maxOfOrNull { it.id } ?: 0L
        val current = conferenceReadCursorIds[conferenceSessionId] ?: 0L
        if (latestConfId > current) {
            conferenceReadCursorIds[conferenceSessionId] = latestConfId
        }
    }
    recomputeChatUnreadState()
}

/** Clears unread group notice counts globally (when [groupId] is null) or for one group. */
internal fun ViewerSession.markGroupNoticesReadImpl(groupId: UUID? = null) {
    if (groupId == null) {
        _unreadNoticeCount.value = 0
        _unreadGroupNoticeCounts.value = emptyMap()
        return
    }
    var removed = 0
    _unreadGroupNoticeCounts.update { cur ->
        removed = cur[groupId] ?: 0
        if (removed > 0) cur - groupId else cur
    }
    if (removed > 0) {
        _unreadNoticeCount.update { (it - removed).coerceAtLeast(0) }
    }
}

internal fun ViewerSession.incrementUnreadNotice(groupId: UUID) {
    _unreadNoticeCount.update { it + 1 }
    if (groupId != Messages.NULL_UUID) {
        _unreadGroupNoticeCounts.update { cur -> cur + (groupId to ((cur[groupId] ?: 0) + 1)) }
    }
}

internal fun ViewerSession.isChatEntryUnread(
    entry: ChatEntry,
    self: UUID?,
    muted: Set<UUID>,
): Boolean {
    if (entry.isHistorical) return false
    if (entry.outgoing) return false
    val senderId = entry.fromId
    if (self != null && senderId == self) return false
    if (senderId != null && senderId != Messages.NULL_UUID && senderId in muted) return false
    return if (entry.kind == ChatKind.IM) {
        val sid = entry.sessionId ?: return false
        entry.id > (imReadCursorIds[sid] ?: 0L)
    } else {
        entry.id !in nonUnreadLocalIds && entry.id > localChatReadCursorId
    }
}

internal fun ViewerSession.isGroupChatEntryUnread(
    groupId: UUID,
    entry: GroupChatEntry,
    self: UUID?,
    muted: Set<UUID>,
    checkGroupMuted: Boolean = true,
): Boolean {
    if (checkGroupMuted && isGroupMuted(groupId)) return false
    if (entry.isHistorical) return false
    if (entry.outgoing) return false
    val senderId = entry.fromId
    if (self != null && senderId == self) return false
    if (senderId != null && senderId != Messages.NULL_UUID && senderId in muted) return false
    val cursor = groupChatReadCursorIds[groupId] ?: 0L
    return entry.id > cursor
}

internal fun ViewerSession.isConferenceChatEntryUnread(
    confId: UUID,
    entry: ConferenceChatEntry,
    activeConferences: Set<UUID>,
    self: UUID?,
    muted: Set<UUID>,
    checkActive: Boolean = true,
): Boolean {
    if (checkActive && confId !in activeConferences) return false
    if (entry.outgoing) return false
    val senderId = entry.fromId
    if (self != null && senderId == self) return false
    if (senderId != null && senderId != Messages.NULL_UUID && senderId in muted) return false
    val cursor = conferenceReadCursorIds[confId] ?: 0L
    return entry.id > cursor
}

internal fun ViewerSession.decrementUnreadMapCounter(map: LinkedHashMap<UUID, Int>, key: UUID): Boolean {
    val current = map[key] ?: return false
    if (current <= 1) {
        val _ = map.remove(key)
    } else {
        map[key] = current - 1
    }
    return true
}

internal fun ViewerSession.publishChatUnreadChanges(
    localChanged: Boolean = false,
    imChanged: Boolean = false,
    groupChanged: Boolean = false,
    conferenceChanged: Boolean = false,
) {
    if (!localChanged && !imChanged && !groupChanged && !conferenceChanged) return
    val prev = _chatUnreadState.value
    val nextLocal = if (localChanged) unreadLocalCount else prev.localCount
    val nextIm = if (imChanged) {
        if (unreadImCountsBacking.isEmpty()) emptyMap() else LinkedHashMap(unreadImCountsBacking)
    } else {
        prev.imCounts
    }
    val nextGroup = if (groupChanged) {
        if (unreadGroupCountsBacking.isEmpty()) emptyMap() else LinkedHashMap(unreadGroupCountsBacking)
    } else {
        prev.groupCounts
    }
    val nextConference = if (conferenceChanged) {
        if (unreadConferenceCountsBacking.isEmpty()) emptyMap() else LinkedHashMap(unreadConferenceCountsBacking)
    } else {
        prev.conferenceCounts
    }
    _chatUnreadState.value = ChatUnreadState(
        localCount = nextLocal,
        imCounts = nextIm,
        groupCounts = nextGroup,
        conferenceCounts = nextConference,
    )
    if (localChanged) _unreadLocalChat.value = nextLocal
    if (imChanged) _unreadImCounts.value = nextIm
    if (groupChanged) _unreadGroupCounts.value = nextGroup
    if (conferenceChanged) _unreadConferenceCounts.value = nextConference
}

internal fun ViewerSession.applyBudgetEvictionLocked(
    eviction: BudgetEviction,
    self: UUID?,
    muted: Set<UUID>,
): Pair<Boolean, Boolean> {
    var groupChanged = false
    var conferenceChanged = false
    eviction.removedGroupSessions?.let { sessions ->
        for (gid in sessions) {
            if (unreadGroupCountsBacking.remove(gid) != null) {
                groupChanged = true
            }
        }
    }
    eviction.removedConferenceSessions?.let { sessions ->
        for (cid in sessions) {
            if (unreadConferenceCountsBacking.remove(cid) != null) {
                conferenceChanged = true
            }
        }
    }
    eviction.trimmedGroupEntries?.let { trimmed ->
        for ((gid, entries) in trimmed) {
            if (isGroupMuted(gid)) continue
            for (entry in entries) {
                if (isGroupChatEntryUnread(gid, entry, self, muted, checkGroupMuted = false)) {
                    if (decrementUnreadMapCounter(unreadGroupCountsBacking, gid)) {
                        groupChanged = true
                    }
                }
            }
        }
    }
    eviction.trimmedConferenceEntries?.let { trimmed ->
        val activeConferences = _conferenceSessions.value.keys
        for ((cid, entries) in trimmed) {
            if (cid !in activeConferences) continue
            for (entry in entries) {
                if (isConferenceChatEntryUnread(cid, entry, activeConferences, self, muted, checkActive = false)) {
                    if (decrementUnreadMapCounter(unreadConferenceCountsBacking, cid)) {
                        conferenceChanged = true
                    }
                }
            }
        }
    }
    return groupChanged to conferenceChanged
}

internal fun ViewerSession.recomputeChatUnreadState() {
    synchronized(chatBudgetLock) {
        synchronized(unreadCursorLock) {
            val chatSnapshot = _chat.value
            val groupSnapshot = _groupChat.value
            val conferenceSnapshot = _conferenceChat.value
            val activeConferences = _conferenceSessions.value.keys
            val muted = _mutedIds.value
            val self = agentIdBacking

            if (nonUnreadLocalIds.isNotEmpty()) {
                val activeIds = chatSnapshot.mapTo(HashSet(chatSnapshot.size)) { it.id }
                val _ = nonUnreadLocalIds.retainAll(activeIds)
            }

            var localCount = 0
            val imCounts = LinkedHashMap<UUID, Int>()

            for (entry in chatSnapshot) {
                if (!isChatEntryUnread(entry, self, muted)) continue
                if (entry.kind == ChatKind.IM) {
                    val sid = entry.sessionId ?: continue
                    imCounts[sid] = (imCounts[sid] ?: 0) + 1
                } else {
                    localCount++
                }
            }

            val groupCounts = LinkedHashMap<UUID, Int>()
            for ((groupId, entries) in groupSnapshot) {
                if (isGroupMuted(groupId)) continue
                var count = 0
                for (entry in entries) {
                    if (isGroupChatEntryUnread(groupId, entry, self, muted, checkGroupMuted = false)) {
                        count++
                    }
                }
                if (count > 0) {
                    groupCounts[groupId] = count
                }
            }

            val conferenceCounts = LinkedHashMap<UUID, Int>()
            for ((confId, entries) in conferenceSnapshot) {
                if (confId !in activeConferences) continue
                var count = 0
                for (entry in entries) {
                    if (isConferenceChatEntryUnread(confId, entry, activeConferences, self, muted, checkActive = false)) {
                        count++
                    }
                }
                if (count > 0) {
                    conferenceCounts[confId] = count
                }
            }

            unreadLocalCount = localCount
            unreadImCountsBacking.clear()
            unreadImCountsBacking.putAll(imCounts)
            unreadGroupCountsBacking.clear()
            unreadGroupCountsBacking.putAll(groupCounts)
            unreadConferenceCountsBacking.clear()
            unreadConferenceCountsBacking.putAll(conferenceCounts)

            val computed = ChatUnreadState(
                localCount = localCount,
                imCounts = imCounts,
                groupCounts = groupCounts,
                conferenceCounts = conferenceCounts,
            )

            _chatUnreadState.value = computed
            _unreadLocalChat.value = computed.localCount
            _unreadImCounts.value = computed.imCounts
            _unreadGroupCounts.value = computed.groupCounts
            _unreadConferenceCounts.value = computed.conferenceCounts
        }
    }
}

internal fun ViewerSession.resetUnreadCounts() {
    synchronized(unreadCursorLock) {
        localChatReadCursorId = 0L
        imReadCursorIds.clear()
        groupChatReadCursorIds.clear()
        conferenceReadCursorIds.clear()
        nonUnreadLocalIds.clear()
        unreadLocalCount = 0
        unreadImCountsBacking.clear()
        unreadGroupCountsBacking.clear()
        unreadConferenceCountsBacking.clear()
        _chatUnreadState.value = ChatUnreadState()
        _unreadLocalChat.value = 0
        _unreadImCounts.value = emptyMap()
        _unreadGroupCounts.value = emptyMap()
        _unreadConferenceCounts.value = emptyMap()
    }
    _unreadNoticeCount.value = 0
    _unreadGroupNoticeCounts.value = emptyMap()
}

/**
 * Lazily start a group chat session on demand (bounded by [MAX_ACTIVE_GROUP_SESSIONS]).
 * Uses the region's `ChatSessionRequest` capability when advertised, falling back to UDP
 * `IM_SESSION_GROUP_START` (`dialog = 15`).
 */
internal fun ViewerSession.startGroupSessionImpl(groupId: UUID) {
    requireConnected()
    if (groupId == UUID(0, 0)) return
    var evicted: UUID? = null
    synchronized(groupSessionOrder) {
        groupSessionOrder.remove(groupId)
        groupSessionOrder.add(groupId)
        if (groupSessionOrder.size > MAX_ACTIVE_GROUP_SESSIONS) {
            val oldest = groupSessionOrder.iterator().next()
            groupSessionOrder.remove(oldest)
            evicted = oldest
        }
        _activeGroupSessions.value = groupSessionOrder.toSet()
    }
    evicted?.let { oldId ->
        val _ = startedGroupSessions.remove(oldId)
        unmarkGroupSessionReady(oldId)
        _groupChat.update { cur -> if (oldId in cur) cur - oldId else cur }
        synchronized(groupSessionRosterLock) {
            if (groupSessionRostersBacking.remove(oldId) != null) {
                _groupSessionRosters.value = groupSessionRostersBacking.toMap()
            }
        }
        recomputeChatUnreadState()
        circuit?.takeIf { login != null }?.send(
            Messages.instantMessage(
                agentId = agentId,
                sessionId = sessionId,
                fromName = login?.fullName.orEmpty(),
                toId = oldId,
                text = "",
                dialog = ImDialog.SESSION_LEAVE,
                sessionIdForIm = oldId,
            ),
        )
    }
    val capUrl = _capabilities.value["ChatSessionRequest"]?.takeIf { it.isNotBlank() }
    val myEpoch = groupSessionEpoch.get()
    var isUpgrade = false
    val shouldStart = if (capUrl != null) {
        val previous = startedGroupSessions.putIfAbsent(groupId, GroupSessionTransport.CHAT_SESSION_REQUEST_STARTING)
        when (previous) {
            null -> true

            GroupSessionTransport.UDP_FALLBACK -> {
                val upgraded = startedGroupSessions.replace(
                    groupId,
                    GroupSessionTransport.UDP_FALLBACK,
                    GroupSessionTransport.CHAT_SESSION_REQUEST_STARTING,
                )
                if (upgraded) {
                    unmarkGroupSessionReady(groupId)
                }
                isUpgrade = upgraded
                upgraded
            }

            GroupSessionTransport.CHAT_SESSION_REQUEST_STARTING,
            GroupSessionTransport.CHAT_SESSION_REQUEST_READY,
            GroupSessionTransport.UDP_FALLBACK_AFTER_CAP_FAILURE,
            -> false
        }
    } else {
        startedGroupSessions.putIfAbsent(groupId, GroupSessionTransport.UDP_FALLBACK) == null
    }
    if (!shouldStart) return
    if (capUrl != null) {
        scope.launch {
            try {
                val ok = postChatSessionRequest(capUrl, "start session", groupId).ok
                if (groupSessionEpoch.get() != myEpoch || _state.value != ConnectionState.CONNECTED) {
                    return@launch
                }
                if (ok) {
                    if (
                        startedGroupSessions.replace(
                            groupId,
                            GroupSessionTransport.CHAT_SESSION_REQUEST_STARTING,
                            GroupSessionTransport.CHAT_SESSION_REQUEST_READY,
                        )
                    ) {
                        markGroupSessionReady(groupId)
                    }
                } else {
                    if (
                        startedGroupSessions.replace(
                            groupId,
                            GroupSessionTransport.CHAT_SESSION_REQUEST_STARTING,
                            GroupSessionTransport.UDP_FALLBACK_AFTER_CAP_FAILURE,
                        )
                    ) {
                        if (!isUpgrade) {
                            val activeLogin = login
                            if (activeLogin != null) {
                                circuit?.send(
                                    Messages.instantMessage(
                                        agentId = agentId,
                                        sessionId = sessionId,
                                        fromName = activeLogin.fullName,
                                        toId = groupId,
                                        text = "",
                                        dialog = ImDialog.SESSION_GROUP_START,
                                        sessionIdForIm = groupId,
                                    ),
                                )
                            }
                        }
                        markGroupSessionReady(groupId)
                    }
                }
            } finally {
                _groupSessionStartSettledCount.update { it + 1L }
            }
        }
    } else {
        val activeLogin = login
        if (activeLogin != null) {
            circuit?.send(
                Messages.instantMessage(
                    agentId = agentId,
                    sessionId = sessionId,
                    fromName = activeLogin.fullName,
                    toId = groupId,
                    text = "",
                    dialog = ImDialog.SESSION_GROUP_START,
                    sessionIdForIm = groupId,
                ),
            )
        }
        if (groupSessionEpoch.get() == myEpoch && _state.value == ConnectionState.CONNECTED) {
            markGroupSessionReady(groupId)
        }
        _groupSessionStartSettledCount.update { it + 1L }
    }
}
