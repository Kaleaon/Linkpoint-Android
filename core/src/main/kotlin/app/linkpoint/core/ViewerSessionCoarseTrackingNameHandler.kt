package app.linkpoint.core

import app.linkpoint.core.ViewerSession.Companion.AUTO_FIND_AGENT_MAX_BATCH_SIZE
import app.linkpoint.core.ViewerSession.Companion.AUTO_FIND_AGENT_MIN_BATCH_INTERVAL_MS
import app.linkpoint.core.ViewerSession.Companion.FRIEND_LOCATION_STALE_TTL_MS
import app.linkpoint.core.ViewerSession.Companion.FT_LANDMARK
import app.linkpoint.core.ViewerSession.PendingInventoryCreation
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.ResolvedLandmark
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.serialization.json.put
import java.util.UUID
import kotlin.math.pow
import kotlin.math.sqrt

internal class ViewerSessionCoarseTrackingNameHandler(
    private val session: ViewerSession,
) {
    /**
     * Send throttled `FindAgent` (Low 256) queries for visible online friends in [candidateIds] who
     * have granted [FriendRights.MAP]. Enforces a bounded batch size, a minimum batch interval, and
     * a per-friend staleness TTL so large friend lists do not flood the simulator UDP circuit.
     *
     * @return the number of `FindAgent` packets actually sent in this call.
     */
    fun requestFriendLocations(candidateIds: Collection<UUID>): Int {
        with(session) {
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
    }

    fun updateFriendLocationFromReply(tracked: TrackedFriendLocation, allowCache: Boolean) {
        with(session) {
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
    }

    fun pruneFriendLocations(friendIds: Collection<UUID>) {
        with(session) {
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
    }

    fun clearFriendLocations() {
        with(session) {
            synchronized(friendLocationsLock) {
                friendLocationsBacking.clear()
                friendLocationLastQueriedMs.clear()
                lastAutoFindAgentBatchMs = 0L
            }
            _friendLocations.value = emptyMap()
        }
    }

    /** Set the resident's Home location to the current region & position (`SetStartLocationRequest`, Low 324). */
    fun setHomeHere(): Boolean {
        with(session) {
            requireConnected()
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
            system("Home location set to $simName (${px.toInt()}, ${py.toInt()}, ${pz.toInt()})")
            return true
        }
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
    fun createLandmarkHere(
        customName: String? = null,
        customDescription: String? = null,
        addToFavorites: Boolean = false,
        targetFolderId: UUID? = null,
    ): UUID? {
        with(session) {
            requireConnected()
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
            val folderId = if (targetFolderId != null) {
                requireNotLibraryFolder(
                    targetFolderId,
                    "Cannot save landmarks inside the Library.",
                    SessionNoticeReason.CannotCreateInLibrary(InventoryCreationKind.LANDMARK),
                )
                requireNotTrashFolder(
                    targetFolderId,
                    "Cannot save landmarks inside Trash.",
                    SessionNoticeReason.CannotCreateInTrash(InventoryCreationKind.LANDMARK),
                )
                requireNotCurrentOutfitFolder(targetFolderId, "Cannot save landmarks inside Current Outfit.")
                targetFolderId
            } else {
                defaultFolderForAssetType(FT_LANDMARK)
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
            val favFolderId = if (addToFavorites) favoritesFolderId()?.takeIf { it != folderId } else null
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
            system(if (favItem != null) "Created landmark \"$lmName\" and pinned to Favorites" else "Created landmark \"$lmName\"")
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
    }

    fun applyCoarse(c: Incoming.CoarseLocations, detectTransitions: Boolean = false) {
        with(session) {
            val me = c.locations.getOrNull(c.youIndex)
            val missing = ArrayList<UUID>()
            val out = ArrayList<NearbyAvatar>()
            // AgentData is parallel to Location and includes our own slot (verified against a live OpenSim 0.9.3; the
            // official viewer also reads the two lists by the same index). A location without an id is skipped.
            for ((i, loc) in c.locations.withIndex()) {
                if (i == c.youIndex) continue
                val id = c.ids.getOrNull(i) ?: continue
                if (id == agentId) continue
                val z = loc[2] * 4
                val dist = me?.let { sqrt((loc[0] - it[0]).toDouble().pow(2.0) + (loc[1] - it[1]).toDouble().pow(2.0) + (z - it[2] * 4).toDouble().pow(2.0)) }
                out += NearbyAvatar(id, names[id], loc[0], loc[1], z, dist)
                if (!names.containsKey(id)) missing += id
            }
            val sorted = out.sortedBy { it.distance ?: Double.MAX_VALUE }
            _nearby.value = sorted
            val nowMs = clock()
            var recentSnapshot = recentPeopleTracker.recordNearby(
                nearby = sorted,
                timestampMs = nowMs,
                selfId = agentIdBacking,
                knownNameLookup = { id -> names[id] },
            )
            if (detectTransitions) {
                val transitions = radarPresenceTracker.update(
                    nearby = sorted,
                    drawDistanceMeters = configuredDrawDistanceMeters.toDouble(),
                    timestampMs = nowMs,
                )
                for (event in transitions) {
                    val _ = _radarPresenceEvents.tryEmit(event)
                }
                recentPeopleTracker.recordRadarPresenceEvents(
                    events = transitions,
                    selfId = agentIdBacking,
                    knownNameLookup = { id -> names[id] },
                )?.let { recentSnapshot = it }
            } else {
                radarPresenceTracker.updateKnownNames { id -> names[id] }
            }
            recentSnapshot?.let { _recentPeople.value = it }
            requestNames(missing)
        }
    }

    /** Update the active display name format preference and immediately recompute [knownNames]. */
    fun setDisplayNameFormat(format: DisplayNameFormat) {
        with(session) {
            if (_displayNameFormat.value == format) return
            _displayNameFormat.value = format
            rebuildFormattedKnownNames()
        }
    }

    /**
     * Fill blank [ChatEntry.peerName] on outgoing IMs from the changed [updatedNames] delta.
     * Entries recorded with an explicit peer name keep it. Skips list allocation when no
     * outgoing IM matches a key in [updatedNames].
     */
    private fun backfillOutgoingImPeerNames(updatedNames: Map<UUID, String>) {
        with(session) {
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
    }

    private fun applyNearbyNameUpdates(formattedUpdates: Map<UUID, String>) {
        with(session) {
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
    }

    fun applyAvatarNameUpdates(updated: Map<UUID, AvatarName>) {
        with(session) {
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
    }

    private fun rebuildFormattedKnownNames() {
        with(session) {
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
    }

    private fun applyExperienceOwnerNameUpdates(formattedUpdates: Map<UUID, String>) {
        with(session) {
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
    }

    fun sendLegacyUuidNameRequest(wanted: List<UUID>) {
        with(session) {
            val fresh = wanted.filter { !names.containsKey(it) && requestedNames.add(it) }
            for (chunk in fresh.chunked(50)) circuit?.send(Messages.uuidNameRequest(chunk))
        }
    }

    /** Request display/legacy names for [wanted] agent UUIDs via `GetDisplayNames` or `UUIDNameRequest`. */
    fun requestNames(wanted: List<UUID>) {
        with(session) {
            if (wanted.isEmpty()) return
            if (_capabilities.value.containsKey("GetDisplayNames")) {
                displayNameCache.request(wanted, scope)
            } else {
                sendLegacyUuidNameRequest(wanted)
            }
        }
    }

    /**
     * Submit an own display name change via the `SetDisplayName` capability and await
     * `SetDisplayNameReply` on the Event Queue.
     */
    suspend fun setDisplayName(newDisplayName: String): SetDisplayNameResult {
        with(session) {
            requireConnected()
            val capUrl = _capabilities.value["SetDisplayName"]?.takeIf { it.isNotBlank() }
                ?: return SetDisplayNameResult.CapabilityUnavailable
            val normalized = when (val validation = DisplayNameValidator.validate(newDisplayName)) {
                is DisplayNameValidationResult.Valid -> validation.normalized

                is DisplayNameValidationResult.Invalid -> return SetDisplayNameResult.Rejected(
                    when (validation.reason) {
                        DisplayNameValidationResult.Reason.EMPTY -> "Display name cannot be empty."
                        DisplayNameValidationResult.Reason.TOO_LONG -> "Display name must be ${DisplayNameValidator.MAX_LENGTH_CODE_POINTS} characters or fewer."
                        DisplayNameValidationResult.Reason.INVALID_CHARACTERS -> "Display name contains invalid control characters."
                    },
                )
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
    }

    fun requestGroupNames(wanted: List<UUID>) {
        with(session) {
            val fresh = wanted.filter { it != UUID(0, 0) && !groupNames.containsKey(it) && requestedGroupNames.add(it) }
            for (chunk in fresh.chunked(50)) circuit?.send(Messages.uuidGroupNameRequest(chunk))
        }
    }

    fun applyAgentGroupList(list: List<GroupInfo>) {
        with(session) {
            val nameUpdates = list.filter { it.name.isNotBlank() }.associate { it.id to it.name }
            if (nameUpdates.isNotEmpty()) groupNames.putAll(nameUpdates)
            val merged = list.map { g ->
                val resolved = g.name.ifBlank { groupNames[g.id] ?: "—" }
                g.copy(name = resolved)
            }.distinctBy { it.id }.sortedBy { it.name.lowercase() }
            _groups.value = merged
            landHoldingsController.onGroupsUpdated(merged)
            if (nameUpdates.isNotEmpty()) applyGroupNames(nameUpdates)
        }
    }

    fun applyGroupNames(updates: Map<UUID, String>) {
        with(session) {
            groupNames.putAll(updates)
            _knownGroupNames.value = groupNames.toMap()
            _groups.update { list ->
                list.map { g -> updates[g.id]?.let { g.copy(name = it) } ?: g }.sortedBy { it.name.lowercase() }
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
    }
}
