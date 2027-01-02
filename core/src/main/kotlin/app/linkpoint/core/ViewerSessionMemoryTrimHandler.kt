package app.linkpoint.core

import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.TaskInventoryLoadState
import app.linkpoint.core.net.Messages
import app.linkpoint.core.tools.ResolvedLandmark
import kotlinx.coroutines.Job
import java.util.UUID

/**
 * Evict cached World Map items, non-current map blocks, and stale task inventories
 * in response to Android `onTrimMemory` / `onLowMemory` signals while preserving the
 * active current region block so World Map tap resolution remains accurate.
 */
internal fun ViewerSession.trimNavigationCachesImpl(tier: MemoryTrimTier) {
    val activeGridKey = currentRegionGridKey()
    val activeRegionHandle = _region.value?.handle?.takeIf { it != 0L }
    val activeTaskIds = activeTaskInvXfers.values.mapTo(HashSet()) { it.taskId }

    when (tier) {
        MemoryTrimTier.MODERATE -> {
            val itemsChanged = mapItemsBacking.removeWhere { handle, _ ->
                activeRegionHandle == null || handle != activeRegionHandle
            }
            if (itemsChanged || mapItemsDirty.getAndSet(false)) {
                mapItemsDirty.set(false)
                _mapItems.value = mapItemsBacking.toMap()
                if (itemsChanged) {
                    val _ = mapItemLastRequestedMs.keys.removeIf { (handle, _) ->
                        activeRegionHandle == null || handle != activeRegionHandle
                    }
                }
            }
            val halfBlocks = (mapBlocksBacking.capacity / 2).coerceAtLeast(1)
            val blocksTrimmed = mapBlocksBacking.trimToSize(halfBlocks) { key, _ -> key == activeGridKey }
            if (blocksTrimmed || mapBlocksDirty.getAndSet(false)) {
                mapBlocksDirty.set(false)
                _mapBlocks.value = mapBlocksBacking.toMap()
            }
            cancelMapStateFlushIfIdle()
            val halfTasks = (taskInventoriesBacking.capacity / 2).coerceAtLeast(1)
            if (taskInventoriesBacking.trimToSize(halfTasks) { id, _ -> id in activeTaskIds }) {
                _taskInventories.value = taskInventoriesBacking.toMap()
            }
            if (
                taskInventoryStatesBacking.trimToSize(halfTasks) { id, state ->
                    id in activeTaskIds || state is TaskInventoryLoadState.Loading
                }
            ) {
                _taskInventoryStates.value = taskInventoryStatesBacking.toMap()
            }
        }

        MemoryTrimTier.NORMAL, MemoryTrimTier.AGGRESSIVE -> {
            if (mapItemsBacking.size > 0 || mapItemsDirty.getAndSet(false)) {
                mapItemsBacking.clear()
                mapItemsDirty.set(false)
                _mapItems.value = emptyMap()
            }
            mapItemLastRequestedMs.clear()
            val blocksTrimmed = mapBlocksBacking.removeWhere { key, _ -> activeGridKey == null || key != activeGridKey }
            if (blocksTrimmed || mapBlocksDirty.getAndSet(false)) {
                mapBlocksDirty.set(false)
                _mapBlocks.value = mapBlocksBacking.toMap()
            }
            cancelMapStateFlushIfIdle()
            val clearTasks = taskInventoriesBacking.removeWhere { id, _ -> id !in activeTaskIds }
            if (clearTasks) {
                _taskInventories.value = taskInventoriesBacking.toMap()
            }
            val clearStates = taskInventoryStatesBacking.removeWhere { id, state ->
                if (tier == MemoryTrimTier.AGGRESSIVE) {
                    id !in activeTaskIds
                } else {
                    id !in activeTaskIds && state !is TaskInventoryLoadState.Loading
                }
            }
            if (clearStates) {
                _taskInventoryStates.value = taskInventoryStatesBacking.toMap()
            }
        }
    }

    val activeGroup = _activeGroupId.value
    val activeGroupSessionsSet = _activeGroupSessions.value
    val protectedGroupIds = buildSet<UUID> {
        if (activeGroup != null) {
            val _ = add(activeGroup)
        }
        val _ = addAll(activeGroupSessionsSet)
    }
    trimGroupRosterCaches(tier, protectedGroupIds)
    groupAdmin.trimCaches(tier, protectedGroupIds)
    groupLandAccounting.trimCaches(tier, protectedGroupIds)
    trimLiveGroupSessionRosters(tier, protectedGroupIds)
    trimAuxiliarySessionCaches(tier, protectedGroupIds, activeTaskIds)
    trimMetadataAndNameCaches(tier, protectedGroupIds, activeTaskIds)
    trimServerDmCaches(tier)
    val (refX, refY) = currentNeighborReferencePosition()
    val trimmedNeighborHandles = worldRegions.trimMemory(
        tier = tier,
        rootHandle = activeRegionHandle ?: 0L,
        refX = refX,
        refY = refY,
    )
    if (trimmedNeighborHandles.isNotEmpty()) {
        sendMutedChildAgentUpdates(
            handles = trimmedNeighborHandles,
            rootHandle = activeRegionHandle ?: 0L,
        )
    }
}

internal fun ViewerSession.collectProtectedResidentIds(): Set<UUID> = run {
    buildSet {
        val selfId = agentIdBacking
        if (selfId != null) {
            val _ = add(selfId)
        }
        for (avatar in _nearby.value) {
            val _ = add(avatar.id)
        }
        for (avatar in scene.avatars()) {
            val avatarFullId = avatar.fullId
            if (avatarFullId != null && avatarFullId != Messages.NULL_UUID) {
                val _ = add(avatarFullId)
            }
        }
        for (peerId in _serverDmHistory.value.keys) {
            val _ = add(peerId)
        }
        for (sessionId in _unreadImCounts.value.keys) {
            val _ = add(sessionId)
            if (selfId != null) {
                val decodedPeer = UUID(
                    selfId.mostSignificantBits xor sessionId.mostSignificantBits,
                    selfId.leastSignificantBits xor sessionId.leastSignificantBits,
                )
                if (decodedPeer != Messages.NULL_UUID) {
                    val _ = add(decodedPeer)
                }
            }
        }
        for (entry in _chat.value) {
            if (entry.kind == ChatKind.IM) {
                entry.fromId?.takeIf { it != Messages.NULL_UUID }?.let { val _ = add(it) }
                entry.sessionId?.takeIf { it != Messages.NULL_UUID }?.let { imSessionId ->
                    val _ = add(imSessionId)
                    if (selfId != null) {
                        val decodedPeer = UUID(
                            selfId.mostSignificantBits xor imSessionId.mostSignificantBits,
                            selfId.leastSignificantBits xor imSessionId.leastSignificantBits,
                        )
                        if (decodedPeer != Messages.NULL_UUID) {
                            val _ = add(decodedPeer)
                        }
                    }
                }
            }
        }
        for (profileId in profileWaits.keys) {
            val _ = add(profileId)
        }
    }
}

private fun ViewerSession.trimMetadataAndNameCaches(
    tier: MemoryTrimTier,
    protectedGroupIds: Set<UUID>,
    activeTaskIds: Set<UUID>,
) {
    val activeSceneObjectIds = HashSet<UUID>(activeTaskIds)
    if (tier != MemoryTrimTier.AGGRESSIVE) {
        scene.forEachObject { obj ->
            val objFullId = obj.fullId
            if (objFullId != null && objFullId != Messages.NULL_UUID) {
                val _ = activeSceneObjectIds.add(objFullId)
            }
        }
    }
    val protectedResidentIds = collectProtectedResidentIds()
    val protectedNameGroupIds = if (tier == MemoryTrimTier.AGGRESSIVE) {
        protectedGroupIds
    } else {
        buildSet {
            val _ = addAll(protectedGroupIds)
            for (group in _groups.value) {
                val _ = add(group.id)
            }
        }
    }
    val favoriteLandmarkAssetIds = _favoriteLandmarks.value.mapTo(HashSet()) { it.assetId }

    val objPropsEvicted = when (tier) {
        MemoryTrimTier.MODERATE -> {
            val half = (objectPropertiesBacking.capacity / 2).coerceAtLeast(1)
            objectPropertiesBacking.trimToSize(half) { id, _ -> id in activeSceneObjectIds }
        }

        MemoryTrimTier.NORMAL, MemoryTrimTier.AGGRESSIVE -> {
            objectPropertiesBacking.removeWhere { id, _ -> id !in activeSceneObjectIds }
        }
    }
    if (objPropsEvicted) {
        objectPropertiesDirty.set(false)
        _objectProperties.value = objectPropertiesBacking.toMap()
    }

    val objOwnersEvicted = when (tier) {
        MemoryTrimTier.MODERATE -> {
            val half = (objectOwnersBacking.capacity / 2).coerceAtLeast(1)
            objectOwnersBacking.trimToSize(half) { id, _ -> id in activeSceneObjectIds }
        }

        MemoryTrimTier.NORMAL, MemoryTrimTier.AGGRESSIVE -> {
            objectOwnersBacking.removeWhere { id, _ -> id !in activeSceneObjectIds }
        }
    }
    if (objOwnersEvicted) {
        objectOwnersDirty.set(false)
        _objectOwners.value = objectOwnersBacking.toMap()
    }

    val groupOwnedEvicted = when (tier) {
        MemoryTrimTier.MODERATE -> {
            val half = (groupOwnedObjectsBacking.capacity / 2).coerceAtLeast(1)
            groupOwnedObjectsBacking.trimToSize(half) { id -> id in activeSceneObjectIds }
        }

        MemoryTrimTier.NORMAL, MemoryTrimTier.AGGRESSIVE -> {
            groupOwnedObjectsBacking.removeWhere { id -> id !in activeSceneObjectIds }
        }
    }
    if (groupOwnedEvicted) {
        groupOwnedObjectsDirty.set(false)
        _groupOwnedObjects.value = groupOwnedObjectsBacking.toSet()
    }

    when (tier) {
        MemoryTrimTier.MODERATE -> {
            val half = (requestedObjectProps.capacity / 2).coerceAtLeast(1)
            val _ = requestedObjectProps.trimToSize(half)
        }

        MemoryTrimTier.NORMAL, MemoryTrimTier.AGGRESSIVE -> {
            requestedObjectProps.clear()
        }
    }

    synchronized(payPricesLock) {
        val payPricesEvicted = when (tier) {
            MemoryTrimTier.MODERATE -> {
                val half = (payPricesBacking.capacity / 2).coerceAtLeast(1)
                payPricesBacking.trimToSize(half) { id, _ -> id in activeSceneObjectIds }
            }

            MemoryTrimTier.NORMAL, MemoryTrimTier.AGGRESSIVE -> {
                payPricesBacking.removeWhere { id, _ -> id !in activeSceneObjectIds }
            }
        }
        if (payPricesEvicted) {
            _payPrices.value = payPricesBacking.toMap()
        }
    }

    when (tier) {
        MemoryTrimTier.MODERATE -> {
            val half = (landmarkAssetCache.capacity / 2).coerceAtLeast(1)
            val _ = landmarkAssetCache.trimToSize(half) { assetId, _ -> assetId in favoriteLandmarkAssetIds }
        }

        MemoryTrimTier.NORMAL -> {
            val _ = landmarkAssetCache.removeWhere { assetId, _ -> assetId !in favoriteLandmarkAssetIds }
        }

        MemoryTrimTier.AGGRESSIVE -> {
            landmarkAssetCache.clear()
        }
    }

    synchronized(resolvedLandmarksLock) {
        val current = _resolvedLandmarks.value
        if (current.isNotEmpty()) {
            val next = LinkedHashMap<UUID, ResolvedLandmark>(current)
            var evicted = false
            when (tier) {
                MemoryTrimTier.MODERATE -> {
                    val half = (effectiveResolvedLandmarksCap / 2).coerceAtLeast(1)
                    if (next.size > half) {
                        val it = next.entries.iterator()
                        while (next.size > half && it.hasNext()) {
                            val entry = it.next()
                            if (!entry.value.isFavorite) {
                                it.remove()
                                removeLandmarkFromEnrichmentIndexesLocked(entry.key, entry.value)
                                evicted = true
                            }
                        }
                    }
                }

                MemoryTrimTier.NORMAL, MemoryTrimTier.AGGRESSIVE -> {
                    val it = next.entries.iterator()
                    while (it.hasNext()) {
                        val entry = it.next()
                        if (!entry.value.isFavorite) {
                            it.remove()
                            removeLandmarkFromEnrichmentIndexesLocked(entry.key, entry.value)
                            evicted = true
                        }
                    }
                }
            }
            if (evicted) {
                publishResolvedLandmarksLocked(next)
            }
        }
    }

    val namesEvicted = when (tier) {
        MemoryTrimTier.MODERATE -> {
            val half = (names.capacity / 2).coerceAtLeast(1)
            names.trimToSize(half) { id, _ -> id in protectedResidentIds || id in activeSceneObjectIds }
        }

        MemoryTrimTier.NORMAL -> {
            names.removeWhere { id, _ -> id !in protectedResidentIds && id !in activeSceneObjectIds }
        }

        MemoryTrimTier.AGGRESSIVE -> {
            names.removeWhere { id, _ -> id !in protectedResidentIds }
        }
    }
    if (namesEvicted) {
        knownNamesDirty.set(false)
        _knownNames.value = names.toMap()
    }

    when (tier) {
        MemoryTrimTier.MODERATE -> {
            val half = (requestedNames.capacity / 2).coerceAtLeast(1)
            val _ = requestedNames.trimToSize(half) { id -> id in protectedResidentIds }
        }

        MemoryTrimTier.NORMAL, MemoryTrimTier.AGGRESSIVE -> {
            val _ = requestedNames.removeWhere { id -> id !in protectedResidentIds }
        }
    }

    val groupNamesEvicted = when (tier) {
        MemoryTrimTier.MODERATE -> {
            val half = (groupNames.capacity / 2).coerceAtLeast(1)
            groupNames.trimToSize(half) { gid, _ -> gid in protectedNameGroupIds }
        }

        MemoryTrimTier.NORMAL, MemoryTrimTier.AGGRESSIVE -> {
            groupNames.removeWhere { gid, _ -> gid !in protectedNameGroupIds }
        }
    }
    if (groupNamesEvicted) {
        _knownGroupNames.value = groupNames.toMap()
    }

    when (tier) {
        MemoryTrimTier.MODERATE -> {
            val half = (requestedGroupNames.capacity / 2).coerceAtLeast(1)
            val _ = requestedGroupNames.trimToSize(half) { gid -> gid in protectedNameGroupIds }
        }

        MemoryTrimTier.NORMAL, MemoryTrimTier.AGGRESSIVE -> {
            val _ = requestedGroupNames.removeWhere { gid -> gid !in protectedNameGroupIds }
        }
    }

    val displayNamesEvicted = displayNameCache.trimMemory(
        tier = tier,
        protectedIds = protectedResidentIds,
    )
    if (displayNamesEvicted) {
        avatarNamesDirty.set(false)
        _avatarNames.value = displayNameCache.snapshot()
    }

    when (tier) {
        MemoryTrimTier.MODERATE -> {
            val half = (avatarAgeDaysCache.capacity / 2).coerceAtLeast(1)
            val _ = avatarAgeDaysCache.trimToSize(half) { id, _ -> id in protectedResidentIds }
        }

        MemoryTrimTier.NORMAL -> {
            val _ = avatarAgeDaysCache.removeWhere { id, _ -> id !in protectedResidentIds }
        }

        MemoryTrimTier.AGGRESSIVE -> {
            avatarAgeDaysCache.clear()
        }
    }

    val radarAgeJobToCancel: Job? = synchronized(avatarAgeRequestLock) {
        when (tier) {
            MemoryTrimTier.MODERATE -> {
                val half = (avatarAgeRequestedIds.capacity / 2).coerceAtLeast(1)
                if (avatarAgePendingQueue.isNotEmpty()) {
                    val retained = ArrayList<UUID>(avatarAgePendingQueue.size)
                    while (avatarAgePendingQueue.isNotEmpty()) {
                        val id = avatarAgePendingQueue.removeFirst()
                        if (id in protectedResidentIds) {
                            val _ = retained.add(id)
                        } else {
                            val _ = avatarAgeRequestedIds.remove(id)
                        }
                    }
                    for (id in retained) {
                        avatarAgePendingQueue.addLast(id)
                    }
                    while (avatarAgePendingQueue.size > half) {
                        val dropped = avatarAgePendingQueue.removeFirst()
                        val _ = avatarAgeRequestedIds.remove(dropped)
                    }
                }
                val _ = avatarAgeRequestedIds.trimToSize(half) { id -> id in protectedResidentIds }
                if (avatarAgePendingQueue.isEmpty()) {
                    avatarAgeRequestJob.also { avatarAgeRequestJob = null }
                } else {
                    null
                }
            }

            MemoryTrimTier.NORMAL -> {
                if (avatarAgePendingQueue.isNotEmpty()) {
                    val retained = ArrayList<UUID>(avatarAgePendingQueue.size)
                    while (avatarAgePendingQueue.isNotEmpty()) {
                        val id = avatarAgePendingQueue.removeFirst()
                        if (id in protectedResidentIds) {
                            val _ = retained.add(id)
                        }
                    }
                    for (id in retained) {
                        avatarAgePendingQueue.addLast(id)
                    }
                }
                val _ = avatarAgeRequestedIds.removeWhere { id -> id !in protectedResidentIds }
                if (avatarAgePendingQueue.isEmpty()) {
                    avatarAgeRequestJob.also { avatarAgeRequestJob = null }
                } else {
                    null
                }
            }

            MemoryTrimTier.AGGRESSIVE -> {
                avatarAgePendingQueue.clear()
                avatarAgeRequestedIds.clear()
                avatarAgeRequestJob.also { avatarAgeRequestJob = null }
            }
        }
    }
    radarAgeJobToCancel?.cancel()

    when (tier) {
        MemoryTrimTier.MODERATE -> {
            val nowMs = clock()
            val _ = meanCollisionCooldowns.removeWhere { _, lastAlertAt ->
                nowMs - lastAlertAt >= meanCollisionCooldownMs
            }
            val half = (meanCollisionCooldowns.capacity / 2).coerceAtLeast(1)
            val _ = meanCollisionCooldowns.trimToSize(half) { (perpetratorId, _), _ ->
                perpetratorId in protectedResidentIds || perpetratorId in activeSceneObjectIds
            }
        }

        MemoryTrimTier.NORMAL -> {
            val nowMs = clock()
            val _ = meanCollisionCooldowns.removeWhere { (perpetratorId, _), lastAlertAt ->
                nowMs - lastAlertAt >= meanCollisionCooldownMs ||
                    (perpetratorId !in protectedResidentIds && perpetratorId !in activeSceneObjectIds)
            }
        }

        MemoryTrimTier.AGGRESSIVE -> {
            meanCollisionCooldowns.clear()
        }
    }

    when (tier) {
        MemoryTrimTier.MODERATE -> {
            val half = (lastFetchedMediaVersion.capacity / 2).coerceAtLeast(1)
            val _ = lastFetchedMediaVersion.trimToSize(half) { id, _ -> id in activeSceneObjectIds }
        }

        MemoryTrimTier.NORMAL -> {
            val _ = lastFetchedMediaVersion.removeWhere { id, _ -> id !in activeSceneObjectIds }
        }

        MemoryTrimTier.AGGRESSIVE -> {
            lastFetchedMediaVersion.clear()
        }
    }

    when (tier) {
        MemoryTrimTier.MODERATE -> {
            val monoNowMs = monotonicClock()
            val _ = mediaFetchCooldownUntil.removeWhere { _, untilMs -> monoNowMs >= untilMs }
            val half = (mediaFetchCooldownUntil.capacity / 2).coerceAtLeast(1)
            val _ = mediaFetchCooldownUntil.trimToSize(half) { id, _ -> id in activeSceneObjectIds }
        }

        MemoryTrimTier.NORMAL -> {
            val monoNowMs = monotonicClock()
            val _ = mediaFetchCooldownUntil.removeWhere { id, untilMs ->
                monoNowMs >= untilMs || id !in activeSceneObjectIds
            }
        }

        MemoryTrimTier.AGGRESSIVE -> {
            mediaFetchCooldownUntil.clear()
        }
    }
}

private fun ViewerSession.trimLiveGroupSessionRosters(tier: MemoryTrimTier, protectedGroupIds: Set<UUID>) {
    synchronized(groupSessionRosterLock) {
        val changed = when (tier) {
            MemoryTrimTier.MODERATE -> {
                val half = (groupSessionRostersBacking.capacity / 2).coerceAtLeast(1)
                groupSessionRostersBacking.trimToSize(half) { gid, _ -> gid in protectedGroupIds }
            }

            MemoryTrimTier.NORMAL -> groupSessionRostersBacking.removeWhere { gid, _ ->
                gid !in protectedGroupIds
            }

            MemoryTrimTier.AGGRESSIVE -> {
                val hadEntries = groupSessionRostersBacking.size > 0
                if (hadEntries) groupSessionRostersBacking.clear()
                hadEntries
            }
        }
        if (changed) {
            _groupSessionRosters.value = groupSessionRostersBacking.toMap()
        }
    }
}

private fun ViewerSession.trimAuxiliarySessionCaches(
    tier: MemoryTrimTier,
    protectedGroupIds: Set<UUID>,
    activeTaskIds: Set<UUID>,
) {
    val inFlightProfiles = profileWaits.keys.toSet()
    val selfAvatarId = agentIdBacking
    synchronized(avatarGroupsLock) {
        val changed = when (tier) {
            MemoryTrimTier.MODERATE -> {
                val half = (avatarGroupsBacking.capacity / 2).coerceAtLeast(1)
                avatarGroupsBacking.trimToSize(half) { aid, _ ->
                    aid in inFlightProfiles || aid == selfAvatarId
                }
            }

            MemoryTrimTier.NORMAL -> avatarGroupsBacking.removeWhere { aid, _ ->
                aid !in inFlightProfiles && aid != selfAvatarId
            }

            MemoryTrimTier.AGGRESSIVE -> avatarGroupsBacking.removeWhere { aid, _ ->
                aid !in inFlightProfiles
            }
        }
        if (changed) {
            _avatarGroups.value = avatarGroupsBacking.toMap()
        }
    }

    val inFlightExperiences = experienceFetchInFlight.toSet()
    val pendingPromptExperiences = _experiencePermissions.value.mapTo(HashSet()) { it.experienceId }
    val experiencesChanged = when (tier) {
        MemoryTrimTier.MODERATE -> {
            val half = (experienceSummaryCache.capacity / 2).coerceAtLeast(1)
            experienceSummaryCache.trimToSize(half) { expId, _ ->
                expId in inFlightExperiences || expId in pendingPromptExperiences
            }
        }

        MemoryTrimTier.NORMAL -> experienceSummaryCache.removeWhere { expId, _ ->
            expId !in inFlightExperiences && expId !in pendingPromptExperiences
        }

        MemoryTrimTier.AGGRESSIVE -> experienceSummaryCache.removeWhere { expId, _ ->
            expId !in inFlightExperiences
        }
    }
    if (experiencesChanged) {
        publishExperienceSummariesSnapshot()
    }

    synchronized(groupProfilesLock) {
        val changed = when (tier) {
            MemoryTrimTier.MODERATE -> {
                val half = (groupProfilesBacking.capacity / 2).coerceAtLeast(1)
                groupProfilesBacking.trimToSize(half) { gid, _ ->
                    gid in protectedGroupIds || groupProfileWaits.containsKey(gid)
                }
            }

            MemoryTrimTier.NORMAL -> groupProfilesBacking.removeWhere { gid, _ ->
                gid !in protectedGroupIds && !groupProfileWaits.containsKey(gid)
            }

            MemoryTrimTier.AGGRESSIVE -> groupProfilesBacking.removeWhere { gid, _ ->
                !groupProfileWaits.containsKey(gid)
            }
        }
        if (changed) {
            _groupProfiles.value = groupProfilesBacking.toMap()
        }
    }

    synchronized(groupTitlesLock) {
        val changed = when (tier) {
            MemoryTrimTier.MODERATE -> {
                val half = (groupTitlesBacking.capacity / 2).coerceAtLeast(1)
                groupTitlesBacking.trimToSize(half) { gid, _ ->
                    gid in protectedGroupIds || activeTitleRequests.containsKey(gid)
                }
            }

            MemoryTrimTier.NORMAL -> groupTitlesBacking.removeWhere { gid, _ ->
                gid !in protectedGroupIds && !activeTitleRequests.containsKey(gid)
            }

            MemoryTrimTier.AGGRESSIVE -> groupTitlesBacking.removeWhere { gid, _ ->
                !activeTitleRequests.containsKey(gid)
            }
        }
        if (changed) {
            _groupTitles.value = groupTitlesBacking.toMap()
        }
    }

    synchronized(groupNoticeSummariesLock) {
        val changed = when (tier) {
            MemoryTrimTier.MODERATE -> {
                val half = (groupNoticeSummariesBacking.capacity / 2).coerceAtLeast(1)
                groupNoticeSummariesBacking.trimToSize(half) { gid, _ -> gid in protectedGroupIds }
            }

            MemoryTrimTier.NORMAL -> groupNoticeSummariesBacking.removeWhere { gid, _ ->
                gid !in protectedGroupIds
            }

            MemoryTrimTier.AGGRESSIVE -> {
                val hadEntries = groupNoticeSummariesBacking.size > 0
                if (hadEntries) groupNoticeSummariesBacking.clear()
                hadEntries
            }
        }
        if (changed) {
            _groupNoticeSummaries.value = groupNoticeSummariesBacking.toMap()
        }
    }

    synchronized(scriptRunningStatesLock) {
        val changed = when (tier) {
            MemoryTrimTier.MODERATE -> {
                val half = (scriptRunningStatesBacking.capacity / 2).coerceAtLeast(1)
                scriptRunningStatesBacking.trimToSize(half) { (objId, _), _ -> objId in activeTaskIds }
            }

            MemoryTrimTier.NORMAL, MemoryTrimTier.AGGRESSIVE -> scriptRunningStatesBacking.removeWhere { (objId, _), _ ->
                objId !in activeTaskIds
            }
        }
        if (changed) {
            _scriptRunningStates.value = scriptRunningStatesBacking.toMap()
        }
    }
}

private fun ViewerSession.trimGroupRosterCaches(tier: MemoryTrimTier, protectedGroupIds: Set<UUID>) {
    synchronized(memberRosterPublishLock) {
        val bufferIterator = memberBuffers.entries.iterator()
        while (bufferIterator.hasNext()) {
            val (reqId, buf) = bufferIterator.next()
            val expected = activeMemberRequests[buf.groupId]
            if (expected != null && expected != reqId) {
                bufferIterator.remove()
                val _ = dirtyMemberGroups.remove(buf.groupId, reqId)
            }
        }
        val inFlightMemberGroups = memberBuffers.values.mapTo(HashSet()) { it.groupId }
        val changed = when (tier) {
            MemoryTrimTier.MODERATE -> {
                val half = (groupMembersBacking.capacity / 2).coerceAtLeast(1)
                groupMembersBacking.trimToSize(half) { gid, state ->
                    gid in inFlightMemberGroups || state.loading || gid in protectedGroupIds
                }
            }

            MemoryTrimTier.NORMAL -> groupMembersBacking.removeWhere { gid, state ->
                gid !in inFlightMemberGroups && !state.loading && gid !in protectedGroupIds
            }

            MemoryTrimTier.AGGRESSIVE -> groupMembersBacking.removeWhere { gid, _ ->
                gid !in inFlightMemberGroups
            }
        }
        if (changed) {
            _groupMembers.value = groupMembersBacking.toMap()
        }
        val activeIterator = activeMemberRequests.entries.iterator()
        while (activeIterator.hasNext()) {
            val (gid, reqId) = activeIterator.next()
            if (!memberBuffers.containsKey(reqId) && !groupMembersBacking.containsKey(gid)) {
                activeIterator.remove()
            }
        }
    }
    cancelGroupMembersFlushIfIdle()

    synchronized(roleRosterPublishLock) {
        val bufferIterator = roleBuffers.entries.iterator()
        while (bufferIterator.hasNext()) {
            val (reqId, buf) = bufferIterator.next()
            val expected = activeRoleRequests[buf.groupId]
            if (expected != null && expected != reqId) {
                bufferIterator.remove()
                val _ = dirtyRoleGroups.remove(buf.groupId, reqId)
            }
        }
        val inFlightRoleGroups = roleBuffers.values.mapTo(HashSet()) { it.groupId }
        val changed = when (tier) {
            MemoryTrimTier.MODERATE -> {
                val half = (groupRolesBacking.capacity / 2).coerceAtLeast(1)
                groupRolesBacking.trimToSize(half) { gid, _ ->
                    gid in inFlightRoleGroups || gid in protectedGroupIds
                }
            }

            MemoryTrimTier.NORMAL -> groupRolesBacking.removeWhere { gid, _ ->
                gid !in inFlightRoleGroups && gid !in protectedGroupIds
            }

            MemoryTrimTier.AGGRESSIVE -> groupRolesBacking.removeWhere { gid, _ ->
                gid !in inFlightRoleGroups
            }
        }
        if (changed) {
            _groupRoles.value = groupRolesBacking.toMap()
        }
        val activeIterator = activeRoleRequests.entries.iterator()
        while (activeIterator.hasNext()) {
            val (gid, reqId) = activeIterator.next()
            if (!roleBuffers.containsKey(reqId) && !groupRolesBacking.containsKey(gid)) {
                activeIterator.remove()
            }
        }
    }
    cancelGroupRolesFlushIfIdle()
}
