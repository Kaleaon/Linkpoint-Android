package app.linkpoint.core

import app.linkpoint.core.ViewerSession.Companion.AUTO_FIND_AGENT_MAX_BATCH_SIZE
import app.linkpoint.core.ViewerSession.Companion.AUTO_FIND_AGENT_MIN_BATCH_INTERVAL_MS
import app.linkpoint.core.ViewerSession.Companion.FRIEND_LOCATION_STALE_TTL_MS
import app.linkpoint.core.ViewerSession.Companion.FT_LANDMARK
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import app.linkpoint.core.scene.AvatarAnimations
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.ResolvedLandmark
import app.linkpoint.core.util.LocaleCollation
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.serialization.json.put
import java.util.UUID
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Send throttled `FindAgent` (Low 256) queries for visible online friends in [candidateIds] who
 * have granted [FriendRights.MAP]. Enforces a bounded batch size, a minimum batch interval, and
 * a per-friend staleness TTL so large friend lists do not flood the simulator UDP circuit.
 *
 * @return the number of `FindAgent` packets actually sent in this call.
 */
internal fun ViewerSession.requestFriendLocationsImpl(candidateIds: Collection<UUID>): Int {
    if (_state.value != ConnectionState.CONNECTED) return 0
    val activeCircuit = circuit ?: return 0
    val self = agentIdBacking ?: return 0
    if (candidateIds.isEmpty()) return 0

    val nowMs = monotonicClock()
    val friendsById = _friends.value.associateBy { it.id }
    val toSend = ArrayList<UUID>(AUTO_FIND_AGENT_MAX_BATCH_SIZE)

    synchronized(friendLocationsLock) {
        if (lastAutoFindAgentBatchMs != 0L && nowMs - lastAutoFindAgentBatchMs < AUTO_FIND_AGENT_MIN_BATCH_INTERVAL_MS) {
            return 0
        }
        val seen = HashSet<UUID>(candidateIds.size)
        for (friendId in candidateIds) {
            if (toSend.size >= AUTO_FIND_AGENT_MAX_BATCH_SIZE) break
            if (!seen.add(friendId)) continue
            if (friendId == self) continue
            val friend = friendsById[friendId] ?: continue
            if (friend.online != true || (friend.rightsHas and FriendRights.MAP) == 0) continue
            val lastQueried = friendLocationLastQueriedMs[friendId]
            if (lastQueried != null && nowMs - lastQueried < FRIEND_LOCATION_STALE_TTL_MS) continue
            val _ = friendLocationLastQueriedMs.put(friendId, nowMs)
            val _ = toSend.add(friendId)
        }
        if (toSend.isNotEmpty()) {
            lastAutoFindAgentBatchMs = nowMs
            val maxTrackedTimestamps = (maxFriendLocationCacheEntries * 2).coerceAtLeast(16)
            while (friendLocationLastQueriedMs.size > maxTrackedTimestamps) {
                val eldestKey = friendLocationLastQueriedMs.entries.iterator().next().key
                val _ = friendLocationLastQueriedMs.remove(eldestKey)
            }
        }
    }

    for (friendId in toSend) {
        activeCircuit.send(Messages.findAgent(self, friendId))
    }
    return toSend.size
}

internal fun ViewerSession.updateFriendLocationFromReply(tracked: TrackedFriendLocation, allowCache: Boolean) {
    val snapshot = synchronized(friendLocationsLock) {
        if (tracked.status == TrackedFriendLocation.Status.LOCATED && allowCache) {
            val _ = friendLocationsBacking.put(tracked.friendId, tracked)
            val cap = maxFriendLocationCacheEntries.coerceAtLeast(1)
            while (friendLocationsBacking.size > cap) {
                val eldestKey = friendLocationsBacking.entries.iterator().next().key
                val _ = friendLocationsBacking.remove(eldestKey)
            }
            LinkedHashMap(friendLocationsBacking)
        } else {
            val removed = friendLocationsBacking.remove(tracked.friendId)
            if (removed != null) LinkedHashMap(friendLocationsBacking) else null
        }
    }
    if (snapshot != null) {
        _friendLocations.value = snapshot
    }
}

internal fun ViewerSession.pruneFriendLocations(friendIds: Collection<UUID>) {
    if (friendIds.isEmpty()) return
    val snapshot = synchronized(friendLocationsLock) {
        var changed = false
        for (friendId in friendIds) {
            val _ = friendLocationLastQueriedMs.remove(friendId)
            if (friendLocationsBacking.remove(friendId) != null) {
                changed = true
            }
        }
        if (changed) LinkedHashMap(friendLocationsBacking) else null
    }
    if (snapshot != null) {
        _friendLocations.value = snapshot
    }
}

internal fun ViewerSession.clearFriendLocations() {
    synchronized(friendLocationsLock) {
        friendLocationsBacking.clear()
        friendLocationLastQueriedMs.clear()
        lastAutoFindAgentBatchMs = 0L
    }
    _friendLocations.value = emptyMap()
}

/** Set the resident's Home location to the current region & position (`SetStartLocationRequest`, Low 324). */
internal fun ViewerSession.setHomeHereImpl(): Boolean {
    requireConnected()
    if (!RlvaLocationGate.checkShowLocationOrNotice(this)) return false
    val cur = _region.value ?: return false
    val simName = cur.name?.takeIf { it.isNotBlank() } ?: return false
    val pos = _agentPosition.value
    val px = pos?.x ?: 128f
    val py = pos?.y ?: 128f
    val pz = pos?.z ?: 30f
    val lookAt = Vec3(kotlin.math.cos(bodyYaw), kotlin.math.sin(bodyYaw), 0f)
    circuit!!.send(
        Messages.setStartLocationRequest(
            agentId = agentId,
            sessionId = sessionId,
            simName = simName,
            position = Vec3(px, py, pz),
            lookAt = lookAt,
        ),
    )
    system(SystemChatReason.HomeLocationSet(simName, px.toInt(), py.toInt(), pz.toInt()))
    return true
}

/**
 * Create a Landmark inventory item at the resident's current region and coordinates
 * (`CreateInventoryItem`, Low 305, `assetType = 3`, `invType = 3`).
 * When [targetFolderId] is provided, saves the landmark directly into that personal folder
 * (rejecting Library, Trash, and Current Outfit folders); otherwise defaults to `Landmarks`
 * (`typeDefault == 3`).
 * When [addToFavorites] is true and a `Favorites` system folder (`typeDefault == 23`) exists,
 * also saves a pinned copy in `Favorites`.
 */
internal fun ViewerSession.createLandmarkHereImpl(
    customName: String? = null,
    customDescription: String? = null,
    addToFavorites: Boolean = false,
    targetFolderId: UUID? = null,
): UUID? {
    requireConnected()
    if (!RlvaLocationGate.checkShowLocationOrNotice(this)) return null
    val cur = _region.value ?: return null
    val simName = cur.name?.takeIf { it.isNotBlank() } ?: "Region"
    val pos = _agentPosition.value
    val px = (pos?.x ?: 128f).toInt()
    val py = (pos?.y ?: 128f).toInt()
    val pz = (pos?.z ?: 30f).toInt()
    val parcelName = _parcel.value?.name?.takeIf { it.isNotBlank() }
    val defaultName = if (parcelName != null) "$parcelName, $simName ($px, $py, $pz)" else "$simName ($px, $py, $pz)"
    val lmName = customName?.trim()?.takeIf { it.isNotEmpty() } ?: defaultName
    val lmDesc = customDescription?.trim()?.takeIf { it.isNotEmpty() } ?: "$simName ($px, $py, $pz)"
    val folderId = targetFolderId ?: defaultFolderForAssetType(FT_LANDMARK)
    val favFolderId = if (addToFavorites) favoritesFolderId()?.takeIf { it != folderId } else null
    requireCreationDestinationAllowed(
        folderId = folderId,
        kind = InventoryCreationKind.LANDMARK,
        libraryMessage = "Cannot save landmarks inside the Library.",
        trashMessage = "Cannot save landmarks inside Trash.",
        currentOutfitMessage = "Cannot save landmarks inside Current Outfit.",
    )
    if (favFolderId != null) {
        requireCreationDestinationAllowed(
            folderId = favFolderId,
            kind = InventoryCreationKind.LANDMARK,
            libraryMessage = "Cannot save landmarks inside the Library.",
            trashMessage = "Cannot save landmarks inside Trash.",
            currentOutfitMessage = "Cannot save landmarks inside Current Outfit.",
        )
    }
    val callbackId = nextInventoryCallbackId()
    val txId = UUID.randomUUID()
    recordLocalInventoryTransaction(txId)
    recordLocalInventoryIds(txId)
    val syntheticItem = InventoryItem(
        id = txId,
        parentId = folderId,
        name = lmName,
        assetType = 3,
        invType = 3,
        description = lmDesc,
        assetId = txId,
    )
    registerPendingCreation(
        PendingInventoryCreation(
            callbackId = callbackId,
            transactionId = txId,
            syntheticItemId = txId,
            folderId = folderId,
        ),
    )
    var favTxId: UUID? = null
    var favCallbackId = 0L
    val favItem = if (favFolderId != null) {
        val id = UUID.randomUUID()
        val cbId = nextInventoryCallbackId()
        favTxId = id
        favCallbackId = cbId
        recordLocalInventoryTransaction(id)
        recordLocalInventoryIds(id)
        registerPendingCreation(
            PendingInventoryCreation(
                callbackId = cbId,
                transactionId = id,
                syntheticItemId = id,
                folderId = favFolderId,
            ),
        )
        InventoryItem(
            id = id,
            parentId = favFolderId,
            name = lmName,
            assetType = 3,
            invType = 3,
            description = lmDesc,
            assetId = id,
        )
    } else {
        null
    }
    updateInventoryState { st, index ->
        val updatedFolderItems = st.items[folderId].orEmpty() + syntheticItem
        index[syntheticItem.id] = folderId
        val updatedFolders = LinkedHashMap<UUID, List<InventoryItem>>(2)
        updatedFolders[folderId] = updatedFolderItems
        var nextItems = st.items + (folderId to updatedFolderItems)
        if (favFolderId != null && favItem != null) {
            val updatedFavItems = nextItems[favFolderId].orEmpty() + favItem
            index[favItem.id] = favFolderId
            updatedFolders[favFolderId] = updatedFavItems
            nextItems = nextItems + (favFolderId to updatedFavItems)
        }
        st.copyWithFolderItemsDelta(
            items = nextItems,
            updatedFolders = updatedFolders,
        )
    }
    circuit!!.send(
        Messages.createInventoryItem(
            agentId = agentId,
            sessionId = sessionId,
            folderId = folderId,
            transactionId = txId,
            callbackId = callbackId,
            assetType = 3,
            invType = 3,
            wearableType = 0,
            name = lmName,
            description = lmDesc,
        ),
    )
    if (favFolderId != null && favTxId != null) {
        circuit!!.send(
            Messages.createInventoryItem(
                agentId = agentId,
                sessionId = sessionId,
                folderId = favFolderId,
                transactionId = favTxId,
                callbackId = favCallbackId,
                assetType = 3,
                invType = 3,
                wearableType = 0,
                name = lmName,
                description = lmDesc,
            ),
        )
    }
    system(SystemChatReason.CreatedLandmark(lmName, pinnedToFavorites = favItem != null))
    val resolvedEntry = ResolvedLandmark(
        itemId = txId,
        assetId = txId,
        name = lmName,
        description = lmDesc,
        isFavorite = favItem != null,
        regionHandle = cur.handle,
        regionName = simName,
        gridX = cur.gridX,
        gridY = cur.gridY,
        localX = px.toFloat(),
        localY = py.toFloat(),
        localZ = pz.toFloat(),
        status = ResolvedLandmark.Status.RESOLVED,
        regionId = cur.regionId,
    )
    synchronized(resolvedLandmarksLock) {
        val current = _resolvedLandmarks.value
        if (current !== indexedResolvedLandmarksSnapshot) {
            rebuildResolvedLandmarkEnrichmentIndexesLocked(current)
        }
        val next = LinkedHashMap(current)
        val prevPrimary = next.put(txId, resolvedEntry)
        indexLandmarkForEnrichmentLocked(txId, prevPrimary, resolvedEntry)
        if (favItem != null) {
            val favEntry = resolvedEntry.copy(itemId = favItem.id, assetId = favItem.assetId, isFavorite = true)
            val prevFav = next.put(favItem.id, favEntry)
            indexLandmarkForEnrichmentLocked(favItem.id, prevFav, favEntry)
        }
        publishResolvedLandmarksLocked(next)
    }
    return txId
}

internal fun ViewerSession.applyCoarse(c: Incoming.CoarseLocations, detectTransitions: Boolean = false) {
    coarse = c
    rebuildAggregatedNearby(detectTransitions = detectTransitions)
}

internal fun ViewerSession.rebuildAggregatedNearby(detectTransitions: Boolean = false) {
    val rootCoarse = coarse
    val rootHandle = currentRootRegionHandle()
    val self = agentIdBacking
    val meFromCoarse = rootCoarse?.let { it.locations.getOrNull(it.youIndex) }
    val mePos = _agentPosition.value
    val meX: Double? = meFromCoarse?.get(0)?.toDouble() ?: mePos?.x?.toDouble()
    val meY: Double? = meFromCoarse?.get(1)?.toDouble() ?: mePos?.y?.toDouble()
    val meZ: Double? = meFromCoarse?.let { (it[2] * 4).toDouble() } ?: mePos?.z?.toDouble()
    val typingSet = _typingPeers.value
    val parcelFootprint = _parcel.value?.budgetFootprint
    val overlayGrid = _parcelOverlay.value
    val prevFirstSeen = _nearby.value.associate { it.id to it.firstSeenMs }

    val missing = ArrayList<UUID>()
    val missingAge = ArrayList<UUID>()
    val out = ArrayList<NearbyAvatar>()
    val seenIds = HashSet<UUID>()

    // 1. Active root region coarse locations.
    if (rootCoarse != null) {
        // AgentData is parallel to Location and includes our own slot (verified against a live OpenSim 0.9.3; the
        // official viewer also reads the two lists by the same index). A location without an id is skipped.
        for ((i, loc) in rootCoarse.locations.withIndex()) {
            if (i == rootCoarse.youIndex) continue
            val id = rootCoarse.ids.getOrNull(i) ?: continue
            if (self != null && id == self) continue
            if (!seenIds.add(id)) continue
            val z = loc[2] * 4
            val dist = if (meX != null && meY != null && meZ != null) {
                sqrt((loc[0] - meX).pow(2.0) + (loc[1] - meY).pow(2.0) + (z - meZ).pow(2.0))
            } else {
                null
            }
            val anims = scene.avatarAppearance(id)?.animations.orEmpty()
            val seatedOnPrim = (scene.findByFullId(id)?.parentId ?: 0L) != 0L
            val isSitting = seatedOnPrim || AvatarAnimations.isSitting(anims)
            val isTyping = id in typingSet || AvatarAnimations.TYPE_ANIM_ID in anims
            val isOnSameParcel = isOnSameParcelAsSelf(
                targetX = loc[0],
                targetY = loc[1],
                targetZ = z,
                meX = meX,
                meY = meY,
                parcelFootprint = parcelFootprint,
                overlayGrid = overlayGrid,
            )
            val cachedAge = avatarAgeDaysCache[id]
            val _ = out.add(
                NearbyAvatar(
                    id = id,
                    name = names[id],
                    x = loc[0],
                    y = loc[1],
                    z = z,
                    distance = dist,
                    regionHandle = rootHandle,
                    firstSeenMs = radarPresenceTracker.firstSeenMs(id) ?: prevFirstSeen[id],
                    ageDays = cachedAge,
                    isSitting = isSitting,
                    isTyping = isTyping,
                    isOnSameParcel = isOnSameParcel,
                ),
            )
            if (!names.containsKey(id)) {
                val _ = missing.add(id)
            }
            if (cachedAge == null) {
                val _ = missingAge.add(id)
            }
        }
    }

    // 2. Neighbor region coarse locations translated by each neighbor's XY meter offset relative to root.
    if (rootHandle != 0L) {
        for (entry in worldRegions.neighborEntries(excludeHandle = rootHandle)) {
            val nc = entry.coarseLocations ?: continue
            val offset = RegionWorldStore.computeOffsetMeters(rootHandle, entry.handle)
            val offX = offset.dx.toInt()
            val offY = offset.dy.toInt()
            for ((i, loc) in nc.locations.withIndex()) {
                val id = nc.ids.getOrNull(i) ?: continue
                if (self != null && id == self) continue
                if (!seenIds.add(id)) continue
                val rx = loc[0] + offX
                val ry = loc[1] + offY
                val rz = loc[2] * 4
                val dist = if (meX != null && meY != null && meZ != null) {
                    sqrt((rx - meX).pow(2.0) + (ry - meY).pow(2.0) + (rz - meZ).pow(2.0))
                } else {
                    null
                }
                val anims = scene.avatarAppearance(id)?.animations.orEmpty()
                val seatedOnPrim = (scene.findByFullId(id)?.parentId ?: 0L) != 0L
                val isSitting = seatedOnPrim || AvatarAnimations.isSitting(anims)
                val isTyping = id in typingSet || AvatarAnimations.TYPE_ANIM_ID in anims
                val cachedAge = avatarAgeDaysCache[id]
                val _ = out.add(
                    NearbyAvatar(
                        id = id,
                        name = names[id],
                        x = rx,
                        y = ry,
                        z = rz,
                        distance = dist,
                        regionHandle = entry.handle,
                        firstSeenMs = radarPresenceTracker.firstSeenMs(id) ?: prevFirstSeen[id],
                        ageDays = cachedAge,
                        isSitting = isSitting,
                        isTyping = isTyping,
                        isOnSameParcel = false,
                    ),
                )
                if (!names.containsKey(id)) {
                    val _ = missing.add(id)
                }
                if (cachedAge == null) {
                    val _ = missingAge.add(id)
                }
            }
        }
    }

    val nowMs = clock()
    var sorted = out.sortedBy { it.distance ?: Double.MAX_VALUE }
    var recentSnapshot = recentPeopleTracker.recordNearby(
        nearby = sorted,
        timestampMs = nowMs,
        selfId = self,
        knownNameLookup = { id -> names[id] },
    )
    if (detectTransitions) {
        val transitions = radarPresenceTracker.update(
            nearby = sorted,
            drawDistanceMeters = configuredDrawDistanceMeters.toDouble(),
            timestampMs = nowMs,
        )
        val firstSeenMap = radarPresenceTracker.firstSeenSnapshot()
        if (firstSeenMap.isNotEmpty()) {
            sorted = sorted.map { av ->
                val trackedFirstSeen = firstSeenMap[av.id]
                if (trackedFirstSeen != null && av.firstSeenMs != trackedFirstSeen) {
                    av.copy(firstSeenMs = trackedFirstSeen)
                } else {
                    av
                }
            }
        }
        for (event in transitions) {
            val _ = _radarPresenceEvents.tryEmit(event)
        }
        if (youngAvatarAlertEnabled) {
            val maxDays = youngAvatarAlertMaxDays
            for (av in sorted) {
                val age = av.ageDays ?: continue
                val alert = radarPresenceTracker.evaluateYoungAvatarAlert(
                    avatarId = av.id,
                    ageDays = age,
                    maxDays = maxDays,
                    enabled = true,
                    timestampMs = nowMs,
                    displayName = av.name ?: names[av.id],
                )
                if (alert != null) {
                    val _ = _radarPresenceEvents.tryEmit(alert)
                }
            }
        }
        recentPeopleTracker.recordRadarPresenceEvents(
            events = transitions,
            selfId = self,
            knownNameLookup = { id -> names[id] },
        )?.let { recentSnapshot = it }
    } else {
        radarPresenceTracker.updateKnownNames { id -> names[id] }
    }
    _nearby.value = sorted
    recentSnapshot?.let { _recentPeople.value = it }
    requestNames(missing)
    enqueueRadarAvatarAgeLookups(missingAge)
}

private const val RADAR_AGE_LOOKUP_INTERVAL_MS = 250L

internal fun ViewerSession.setYoungAvatarAlertConfigImpl(enabled: Boolean, maxDays: Int) {
    youngAvatarAlertEnabled = enabled
    youngAvatarAlertMaxDays = maxDays.coerceAtLeast(0)
}

internal fun ViewerSession.onAvatarPropertiesReceived(m: Incoming.AvatarProperties) {
    val nowMs = clock()
    val ageDays = RadarAvatarAgeParser.parseAgeDays(m.bornOn, nowMs) ?: return
    avatarAgeDaysCache[m.avatarId] = ageDays
    _nearby.updateIfChanged { av ->
        if (av.id == m.avatarId && av.ageDays != ageDays) av.copy(ageDays = ageDays) else av
    }
    if (youngAvatarAlertEnabled) {
        val alert = radarPresenceTracker.evaluateYoungAvatarAlert(
            avatarId = m.avatarId,
            ageDays = ageDays,
            maxDays = youngAvatarAlertMaxDays,
            enabled = true,
            timestampMs = nowMs,
            displayName = names[m.avatarId],
        )
        if (alert != null) {
            val _ = _radarPresenceEvents.tryEmit(alert)
        }
    }
}

internal fun ViewerSession.enqueueRadarAvatarAgeLookups(avatarIds: List<UUID>) {
    if (avatarIds.isEmpty()) return
    if (_state.value != ConnectionState.CONNECTED) return
    if (circuit == null || agentIdBacking == null || sessionIdBacking == null) return
    val maxPending = tierDefaults.avatarAgeRequestedIdsCap.coerceAtLeast(1)
    synchronized(avatarAgeRequestLock) {
        for (id in avatarIds) {
            if (avatarAgeDaysCache.containsKey(id)) continue
            if (avatarAgeRequestedIds.add(id)) {
                while (avatarAgePendingQueue.size >= maxPending) {
                    val dropped = avatarAgePendingQueue.removeFirst()
                    val _ = avatarAgeRequestedIds.remove(dropped)
                }
                avatarAgePendingQueue.addLast(id)
            }
        }
        if (avatarAgePendingQueue.isNotEmpty() && avatarAgeRequestJob?.isActive != true) {
            avatarAgeRequestJob = scope.launch {
                drainRadarAvatarAgeLookupQueue()
            }
        }
    }
}

private suspend fun ViewerSession.drainRadarAvatarAgeLookupQueue() {
    while (true) {
        val nearbyIds = _nearby.value.mapTo(HashSet()) { it.id }
        val nextId = synchronized(avatarAgeRequestLock) {
            var candidate: UUID? = null
            while (avatarAgePendingQueue.isNotEmpty()) {
                val popped = avatarAgePendingQueue.removeFirst()
                if (avatarAgeDaysCache.containsKey(popped)) continue
                if (popped !in nearbyIds) {
                    val _ = avatarAgeRequestedIds.remove(popped)
                    continue
                }
                candidate = popped
                break
            }
            if (candidate == null) {
                avatarAgeRequestJob = null
            }
            candidate
        } ?: return

        if (_state.value != ConnectionState.CONNECTED) {
            synchronized(avatarAgeRequestLock) {
                val _ = avatarAgeRequestedIds.remove(nextId)
                while (avatarAgePendingQueue.isNotEmpty()) {
                    val _ = avatarAgeRequestedIds.remove(avatarAgePendingQueue.removeFirst())
                }
                avatarAgeRequestJob = null
            }
            return
        }
        val activeCircuit = circuit
        val aid = agentIdBacking
        val sid = sessionIdBacking
        if (activeCircuit == null || aid == null || sid == null) {
            synchronized(avatarAgeRequestLock) {
                avatarAgeRequestJob = null
            }
            return
        }
        try {
            activeCircuit.send(Messages.avatarPropertiesRequest(aid, sid, nextId))
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            // Best-effort background age lookup; never disrupt simulator circuit.
        }
        delay(RADAR_AGE_LOOKUP_INTERVAL_MS)
    }
}

internal fun ViewerSession.pruneRadarAvatarAgeLookupsForCurrentNearby(cancelActiveJob: Boolean) {
    val currentNearbyIds = _nearby.value.mapTo(HashSet()) { it.id }
    val jobToCancel: Job?
    synchronized(avatarAgeRequestLock) {
        if (currentNearbyIds.isEmpty()) {
            avatarAgePendingQueue.clear()
            avatarAgeRequestedIds.clear()
        } else {
            if (avatarAgePendingQueue.isNotEmpty()) {
                val retained = ArrayList<UUID>(avatarAgePendingQueue.size)
                while (avatarAgePendingQueue.isNotEmpty()) {
                    val id = avatarAgePendingQueue.removeFirst()
                    if (id in currentNearbyIds) {
                        val _ = retained.add(id)
                    }
                }
                for (id in retained) {
                    avatarAgePendingQueue.addLast(id)
                }
            }
            val _ = avatarAgeRequestedIds.removeWhere { id -> id !in currentNearbyIds }
        }
        if (cancelActiveJob || avatarAgePendingQueue.isEmpty()) {
            jobToCancel = avatarAgeRequestJob
            avatarAgeRequestJob = null
        } else {
            jobToCancel = null
        }
    }
    jobToCancel?.cancel()
}

internal fun ViewerSession.cancelAndClearRadarAvatarAgeState() {
    val jobToCancel: Job?
    synchronized(avatarAgeRequestLock) {
        jobToCancel = avatarAgeRequestJob
        avatarAgeRequestJob = null
        avatarAgePendingQueue.clear()
    }
    jobToCancel?.cancel()
    avatarAgeRequestedIds.clear()
    avatarAgeDaysCache.clear()
}

private fun isOnSameParcelAsSelf(
    targetX: Int,
    targetY: Int,
    targetZ: Int,
    meX: Double?,
    meY: Double?,
    parcelFootprint: ParcelBudgetFootprint?,
    overlayGrid: ParcelOverlayGrid,
): Boolean {
    if (parcelFootprint != null) {
        return parcelFootprint.contains(Vec3(targetX.toFloat(), targetY.toFloat(), targetZ.toFloat()))
    }
    if (!overlayGrid.hasAnyData || meX == null || meY == null) return false
    val selfGx = (meX / 4.0).toInt()
    val selfGy = (meY / 4.0).toInt()
    val targetGx = targetX / 4
    val targetGy = targetY / 4
    if (selfGx !in 0 until ParcelOverlayGrid.GRID_SIZE || selfGy !in 0 until ParcelOverlayGrid.GRID_SIZE) return false
    if (targetGx !in 0 until ParcelOverlayGrid.GRID_SIZE || targetGy !in 0 until ParcelOverlayGrid.GRID_SIZE) return false
    if (selfGx == targetGx && selfGy == targetGy) return true
    return areParcelOverlayCellsConnected(overlayGrid, selfGx, selfGy, targetGx, targetGy)
}

private fun areParcelOverlayCellsConnected(
    grid: ParcelOverlayGrid,
    startX: Int,
    startY: Int,
    targetX: Int,
    targetY: Int,
): Boolean {
    val size = ParcelOverlayGrid.GRID_SIZE
    val visited = BooleanArray(ParcelOverlayGrid.TOTAL_CELLS)
    val queue = IntArray(ParcelOverlayGrid.TOTAL_CELLS)
    var head = 0
    var tail = 0
    val startIdx = startY * size + startX
    val targetIdx = targetY * size + targetX
    visited[startIdx] = true
    queue[tail++] = startIdx
    while (head < tail) {
        val idx = queue[head++]
        val x = idx % size
        val y = idx / size
        // Move West: allowed if current cell has no west border.
        if (x > 0 && !grid.hasWestBorder(x, y)) {
            val next = idx - 1
            if (next == targetIdx) return true
            if (!visited[next]) {
                visited[next] = true
                queue[tail++] = next
            }
        }
        // Move East: allowed if eastern neighbor has no west border.
        if (x + 1 < size && !grid.hasWestBorder(x + 1, y)) {
            val next = idx + 1
            if (next == targetIdx) return true
            if (!visited[next]) {
                visited[next] = true
                queue[tail++] = next
            }
        }
        // Move South: allowed if current cell has no south border.
        if (y > 0 && !grid.hasSouthBorder(x, y)) {
            val next = idx - size
            if (next == targetIdx) return true
            if (!visited[next]) {
                visited[next] = true
                queue[tail++] = next
            }
        }
        // Move North: allowed if northern neighbor has no south border.
        if (y + 1 < size && !grid.hasSouthBorder(x, y + 1)) {
            val next = idx + size
            if (next == targetIdx) return true
            if (!visited[next]) {
                visited[next] = true
                queue[tail++] = next
            }
        }
    }
    return false
}

/** Update the active display name format preference and immediately recompute [knownNames]. */
internal fun ViewerSession.setDisplayNameFormatImpl(format: DisplayNameFormat) {
    if (_displayNameFormat.value == format) return
    _displayNameFormat.value = format
    rebuildFormattedKnownNames()
}

/**
 * Fill blank [ChatEntry.peerName] on outgoing IMs from the changed [updatedNames] delta.
 * Entries recorded with an explicit peer name keep it. Skips list allocation when no
 * outgoing IM matches a key in [updatedNames].
 */
private fun ViewerSession.backfillOutgoingImPeerNames(updatedNames: Map<UUID, String>) {
    if (updatedNames.isEmpty()) return
    _chat.updateIfChanged { e ->
        if (e.kind == ChatKind.IM && e.outgoing && e.peerName.isNullOrBlank()) {
            val resolved = e.fromId?.let { updatedNames[it] }
            if (!resolved.isNullOrBlank()) e.copy(peerName = resolved) else e
        } else {
            e
        }
    }
}

private fun ViewerSession.applyNearbyNameUpdates(formattedUpdates: Map<UUID, String>) {
    var nearbyMatched = false
    _nearby.updateIfChanged { av ->
        val resolved = formattedUpdates[av.id]
        if (resolved != null) {
            nearbyMatched = true
            if (av.name != resolved) av.copy(name = resolved) else av
        } else {
            av
        }
    }
    if (nearbyMatched || radarPresenceTracker.hasAnyTracked(formattedUpdates.keys)) {
        radarPresenceTracker.updateKnownNames { id -> formattedUpdates[id] }
    }
}

internal fun ViewerSession.applyAvatarNameUpdates(updated: Map<UUID, AvatarName>) {
    if (updated.isEmpty()) return
    val format = _displayNameFormat.value
    val formattedUpdates: Map<UUID, String> = if (updated.size == 1) {
        val (id, avatarName) = updated.entries.first()
        java.util.Collections.singletonMap(id, avatarName.format(format))
    } else {
        HashMap<UUID, String>(updated.size).also { map ->
            for ((id, avatarName) in updated) {
                map[id] = avatarName.format(format)
            }
        }
    }
    if (names.putAllIfChanged(formattedUpdates)) {
        knownNamesDirty.set(true)
    }
    avatarNamesDirty.set(true)
    scheduleObjectMetadataFlush()
    _friends.updateIfChanged { f ->
        val resolved = formattedUpdates[f.id]
        if (resolved != null && f.name != resolved) f.copy(name = resolved) else f
    }
    backfillOutgoingImPeerNames(formattedUpdates)
    _parcelAllowedList.updateIfChanged { e ->
        val resolved = formattedUpdates[e.agentId]
        if (resolved != null && e.name != resolved) e.copy(name = resolved) else e
    }
    _parcelBannedList.updateIfChanged { e ->
        val resolved = formattedUpdates[e.agentId]
        if (resolved != null && e.name != resolved) e.copy(name = resolved) else e
    }
    _parcelObjectOwners.updateIfChanged { o ->
        if (!o.isGroupOwned) {
            val resolved = formattedUpdates[o.ownerId]
            if (resolved != null && o.name != resolved) o.copy(name = resolved) else o
        } else {
            o
        }
    }
    _muteList.updateIfChanged { e ->
        if (e.name.isBlank()) {
            val resolved = formattedUpdates[e.id]
            if (resolved != null && e.name != resolved) e.copy(name = resolved) else e
        } else {
            e
        }
    }
    _meanCollisions.updateIfChanged { ev ->
        if (ev.perpetratorName == null) {
            val resolved = formattedUpdates[ev.perpetratorId]
            if (resolved != null) ev.copy(perpetratorName = resolved) else ev
        } else {
            ev
        }
    }
    applyExperienceOwnerNameUpdates(formattedUpdates)
    applyNearbyNameUpdates(formattedUpdates)
    recentPeopleTracker.updateKnownNames(formattedUpdates)?.let { _recentPeople.value = it }
}

private fun ViewerSession.rebuildFormattedKnownNames() {
    val format = _displayNameFormat.value
    val snapshot = displayNameCache.snapshot()
    if (snapshot.isEmpty()) return
    val formattedUpdates = HashMap<UUID, String>(snapshot.size)
    for ((id, avatarName) in snapshot) {
        formattedUpdates[id] = avatarName.format(format)
    }
    val _ = names.putAllIfChanged(formattedUpdates)
    knownNamesDirty.set(false)
    _knownNames.value = names.toMap()
    avatarNamesDirty.set(false)
    _avatarNames.value = snapshot
    _friends.updateIfChanged { f ->
        val resolved = formattedUpdates[f.id]
        if (resolved != null && f.name != resolved) f.copy(name = resolved) else f
    }
    _parcelAllowedList.updateIfChanged { e ->
        val resolved = formattedUpdates[e.agentId]
        if (resolved != null && e.name != resolved) e.copy(name = resolved) else e
    }
    _parcelBannedList.updateIfChanged { e ->
        val resolved = formattedUpdates[e.agentId]
        if (resolved != null && e.name != resolved) e.copy(name = resolved) else e
    }
    _parcelObjectOwners.updateIfChanged { o ->
        if (!o.isGroupOwned) {
            val resolved = formattedUpdates[o.ownerId]
            if (resolved != null && o.name != resolved) o.copy(name = resolved) else o
        } else {
            o
        }
    }
    _muteList.updateIfChanged { e ->
        if (e.name.isBlank()) {
            val resolved = formattedUpdates[e.id]
            if (resolved != null && e.name != resolved) e.copy(name = resolved) else e
        } else {
            e
        }
    }
    applyExperienceOwnerNameUpdates(formattedUpdates)
    applyNearbyNameUpdates(formattedUpdates)
    recentPeopleTracker.updateKnownNames(formattedUpdates)?.let { _recentPeople.value = it }
}

private fun ViewerSession.applyExperienceOwnerNameUpdates(formattedUpdates: Map<UUID, String>) {
    if (formattedUpdates.isEmpty()) return
    var cacheChanged = false
    for ((expId, summary) in experienceSummaryCache.toMap()) {
        val ownerId = summary.ownerId ?: continue
        val resolved = formattedUpdates[ownerId] ?: continue
        if (summary.ownerName != resolved) {
            experienceSummaryCache[expId] = summary.copy(ownerName = resolved)
            cacheChanged = true
        }
    }
    if (cacheChanged) {
        publishExperienceSummariesSnapshot()
    }
    val updatedExperiencePrompts = ArrayList<ExperiencePermissionPrompt>()
    _experiencePermissions.update { queue ->
        updatedExperiencePrompts.clear()
        var changed = false
        val next = queue.map { prompt ->
            val resolvedPromptOwner = prompt.ownerId?.let { formattedUpdates[it] }
            val updatedSummary = prompt.summary?.let { summary ->
                val summaryOwnerId = summary.ownerId ?: prompt.ownerId
                val resolvedSummaryOwner = summaryOwnerId?.let { formattedUpdates[it] }
                if (resolvedSummaryOwner != null && summary.ownerName != resolvedSummaryOwner) {
                    summary.copy(ownerName = resolvedSummaryOwner)
                } else {
                    summary
                }
            }
            val nextOwnerName = resolvedPromptOwner
                ?: updatedSummary?.ownerName?.takeIf { it.isNotBlank() }
                ?: prompt.ownerName
            if (nextOwnerName != prompt.ownerName || updatedSummary != prompt.summary) {
                changed = true
                val updatedPrompt = prompt.copy(
                    ownerName = nextOwnerName,
                    summary = updatedSummary,
                )
                updatedExperiencePrompts += updatedPrompt
                updatedPrompt
            } else {
                prompt
            }
        }
        if (changed) next else queue
    }
    for (prompt in updatedExperiencePrompts) {
        updateExperiencePermissionNotification(prompt)
    }
}

internal fun ViewerSession.sendLegacyUuidNameRequest(wanted: List<UUID>) {
    val fresh = wanted.filter { !names.containsKey(it) && requestedNames.add(it) }
    for (chunk in fresh.chunked(50)) circuit?.send(Messages.uuidNameRequest(chunk))
}

/** Request display/legacy names for [wanted] agent UUIDs via `GetDisplayNames` or `UUIDNameRequest`. */
internal fun ViewerSession.requestNamesImpl(wanted: List<UUID>) {
    if (wanted.isEmpty()) return
    if (_capabilities.value.containsKey("GetDisplayNames")) {
        displayNameCache.request(wanted, scope)
    } else {
        sendLegacyUuidNameRequest(wanted)
    }
}

/**
 * Submit an own display name change via the `SetDisplayName` capability and await
 * `SetDisplayNameReply` on the Event Queue. An exact empty string (`""`) resets the
 * resident's display name back to their default username.
 */
internal suspend fun ViewerSession.setDisplayNameImpl(newDisplayName: String): SetDisplayNameResult {
    requireConnected()
    val capUrl = _capabilities.value["SetDisplayName"]?.takeIf { it.isNotBlank() }
        ?: return SetDisplayNameResult.CapabilityUnavailable
    val normalized = if (newDisplayName.isEmpty()) {
        ""
    } else {
        when (val validation = DisplayNameValidator.validate(newDisplayName)) {
            is DisplayNameValidationResult.Valid -> validation.normalized

            is DisplayNameValidationResult.Invalid -> return SetDisplayNameResult.Rejected(
                when (validation.reason) {
                    DisplayNameValidationResult.Reason.EMPTY -> "Display name cannot be empty."
                    DisplayNameValidationResult.Reason.TOO_LONG -> "Display name must be ${DisplayNameValidator.MAX_LENGTH_CODE_POINTS} characters or fewer."
                    DisplayNameValidationResult.Reason.INVALID_CHARACTERS -> "Display name contains invalid control characters."
                },
            )
        }
    }
    val currentEntry = displayNameCache.getEvenIfExpired(agentId)
    val oldName = currentEntry?.displayName?.ifBlank { currentEntry.legacyFullName }
        ?: names[agentId].orEmpty()
    val wait = CompletableDeferred<SetDisplayNameResult>()
    setDisplayNameWait?.cancel()
    setDisplayNameWait = wait
    val payload = Llsd.toXml(mapOf("display_name" to listOf(oldName, normalized))).toByteArray()
    val resp = try {
        http.post(
            url = capUrl,
            body = payload,
            contentType = "application/llsd+xml",
            headers = mapOf("Accept" to "application/llsd+xml"),
            timeoutMs = 15_000,
            maxResponseBytes = Caps.MAX_CAPABILITY_RESPONSE_BYTES,
        )
    } catch (e: kotlinx.coroutines.CancellationException) {
        setDisplayNameWait = null
        throw e
    } catch (e: Exception) {
        setDisplayNameWait = null
        return SetDisplayNameResult.Rejected(e.message ?: "Could not reach SetDisplayName capability.")
    }
    if (!resp.ok) {
        setDisplayNameWait = null
        if (resp.status == 403 || resp.status == 429) {
            return SetDisplayNameResult.Cooldown(
                nextUpdateMs = currentEntry?.nextUpdateMs ?: 0L,
                reason = "Display name can only be changed once every ${DisplayNameValidator.COOLDOWN_DAYS} days.",
            )
        }
        return SetDisplayNameResult.Rejected("Simulator rejected display name (HTTP ${resp.status}).")
    }
    return try {
        withTimeoutOrNull(15_000) { wait.await() }
            ?: SetDisplayNameResult.Rejected("Timed out waiting for simulator display name confirmation.")
    } finally {
        if (setDisplayNameWait === wait) setDisplayNameWait = null
    }
}

internal fun ViewerSession.requestGroupNamesImpl(wanted: List<UUID>) {
    val fresh = wanted.filter { it != UUID(0, 0) && !groupNames.containsKey(it) && requestedGroupNames.add(it) }
    for (chunk in fresh.chunked(50)) circuit?.send(Messages.uuidGroupNameRequest(chunk))
}

internal fun ViewerSession.applyAgentGroupList(list: List<GroupInfo>) {
    val nameUpdates = list.filter { it.name.isNotBlank() }.associate { it.id to it.name }
    if (nameUpdates.isNotEmpty()) groupNames.putAll(nameUpdates)
    val merged = list.map { g ->
        val resolved = g.name.ifBlank { groupNames[g.id] ?: "—" }
        g.copy(name = resolved)
    }.distinctBy { it.id }.sortedWith(compareBy(LocaleCollation.stringComparator()) { it.name })
    _groups.value = merged
    landHoldingsController.onGroupsUpdated(merged)
    if (nameUpdates.isNotEmpty()) applyGroupNames(nameUpdates)
}

internal fun ViewerSession.applyGroupNames(updates: Map<UUID, String>) {
    groupNames.putAll(updates)
    _knownGroupNames.value = groupNames.toMap()
    _groups.update { list ->
        list.map { g -> updates[g.id]?.let { g.copy(name = it) } ?: g }
            .sortedWith(compareBy(LocaleCollation.stringComparator()) { it.name })
    }
    landHoldingsController.onGroupsUpdated(_groups.value)
    _offers.update { list ->
        list.map { o ->
            if (o is PendingOffer.GroupInvitation && updates.containsKey(o.groupId)) {
                o.copy(groupName = updates.getValue(o.groupId))
            } else {
                o
            }
        }
    }
    _groupNotices.update { list ->
        list.map { n ->
            if (updates.containsKey(n.groupId)) n.copy(groupName = updates.getValue(n.groupId)) else n
        }
    }
    val groupUpdatesById = updates.mapKeys { it.key.toString() }
    if (_notifications.value.any { it.kind == NotificationKind.GROUP_NOTICE && it.groupId in groupUpdatesById }) {
        mutateNotifications { list ->
            list.map { item ->
                val resolvedName = item.groupId?.let { groupUpdatesById[it] }
                if (item.kind == NotificationKind.GROUP_NOTICE && resolvedName != null) {
                    item.copy(subtitle = formatGroupNoticeSubtitle(resolvedName, item.senderName.orEmpty()))
                } else {
                    item
                }
            }
        }
    }
    _parcelObjectOwners.update { list ->
        list.map { o -> if (o.isGroupOwned) updates[o.ownerId]?.let { o.copy(name = it) } ?: o else o }
    }
}
