package app.linkpoint.core

import app.linkpoint.core.image.LocalTextureRegistry
import app.linkpoint.core.model.ConferenceChatEntry
import app.linkpoint.core.model.GroupChatEntry
import app.linkpoint.core.model.GroupSessionParticipant
import app.linkpoint.core.scene.ObjectMediaPlayback.MediaFrameEvent
import app.linkpoint.core.tools.ResolvedLandmark
import java.util.UUID

/**
 * Reconfigure live session tier defaults, inventory caps, chat caps, and bounded LRU caches
 * in place when runtime GPU probing reclassifies the device tier.
 */
internal fun ViewerSession.applyDeviceTierImpl(newTier: DeviceTier, syncLocalMeshBudget: Boolean = true) {
    val defaults = DeviceTierDefaults.forTier(newTier)
    deviceTier = newTier
    tierDefaults = defaults
    inventoryMaxLoadedItems = defaults.inventoryMaxLoadedItems
    inventoryMaxLoadedFolders = defaults.inventoryMaxLoadedFolders
    maxKnownInventoryIds = defaults.inventoryMaxKnownIds

    var evictedFolders = 0
    updateInventoryState(folderIndexMaintained = true) { st, index ->
        if (index.size > inventoryMaxLoadedItems || st.loaded.size > inventoryMaxLoadedFolders) {
            val (evictedState, evicted) = evictColdFoldersLocked(
                st = st,
                index = index,
                targetMaxItems = inventoryMaxLoadedItems,
                targetMaxFolders = inventoryMaxLoadedFolders,
                extraProtectedIds = emptySet(),
            )
            evictedFolders = evicted
            evictedState
        } else {
            st
        }
    }
    if (evictedFolders > 0) {
        val snap = _inventory.value
        val prevProgress = _inventoryCrawlProgress.value
        _inventoryCrawlProgress.value = prevProgress.copy(
            loadedFolders = snap.loadedPersonalFolderCount(),
            totalFolders = snap.personalFolderCount(),
            indexedItems = currentIndexedItemCount(snap),
        )
    }

    var chatTrimmed = false
    synchronized(chatBudgetLock) {
        effectiveMaxChatEntries = defaults.maxChatEntries.coerceAtLeast(1)
        effectiveMaxGroupChatPerSession = defaults.maxGroupChatEntriesPerSession.coerceAtLeast(1)
        effectiveMaxRetainedGroupChatSessions = defaults.maxRetainedGroupChatSessions.coerceAtLeast(1)
        effectiveMaxRetainedConferenceChatSessions = defaults.maxRetainedConferenceChatSessions.coerceAtLeast(1)
        effectiveMaxTotalGroupAndConferenceChatEntries = defaults.maxTotalGroupAndConferenceChatEntries.coerceAtLeast(1)

        val prevChat = _chat.value
        if (prevChat.size > effectiveMaxChatEntries) {
            _chat.value = prevChat.takeLast(effectiveMaxChatEntries)
            chatTrimmed = true
        }

        val currentGroups = _groupChat.value
        if (currentGroups.isNotEmpty()) {
            val nextGroups = LinkedHashMap<UUID, List<GroupChatEntry>>(currentGroups.size)
            var groupsChanged = false
            for ((groupId, entries) in currentGroups) {
                if (entries.size > effectiveMaxGroupChatPerSession) {
                    nextGroups[groupId] = entries.takeLast(effectiveMaxGroupChatPerSession)
                    groupsChanged = true
                } else {
                    nextGroups[groupId] = entries
                }
            }
            val sizeBeforePrune = nextGroups.size
            pruneSessionMapLru(
                map = nextGroups,
                maxSessions = effectiveMaxRetainedGroupChatSessions,
                protectedId = null,
                activeIds = startedGroupSessions.keys.toSet(),
            )
            if (groupsChanged || nextGroups.size != sizeBeforePrune) {
                _groupChat.value = nextGroups
                chatTrimmed = true
            }
        }

        val currentConferences = _conferenceChat.value
        if (currentConferences.isNotEmpty()) {
            val nextConferences = LinkedHashMap<UUID, List<ConferenceChatEntry>>(currentConferences.size)
            var conferencesChanged = false
            for ((sessionId, entries) in currentConferences) {
                if (entries.size > effectiveMaxGroupChatPerSession) {
                    nextConferences[sessionId] = entries.takeLast(effectiveMaxGroupChatPerSession)
                    conferencesChanged = true
                } else {
                    nextConferences[sessionId] = entries
                }
            }
            val sizeBeforePrune = nextConferences.size
            pruneSessionMapLru(
                map = nextConferences,
                maxSessions = effectiveMaxRetainedConferenceChatSessions,
                protectedId = null,
                activeIds = _conferenceSessions.value.keys,
            )
            if (conferencesChanged || nextConferences.size != sizeBeforePrune) {
                _conferenceChat.value = nextConferences
                chatTrimmed = true
            }
        }

        if (enforceGlobalGroupAndConferenceChatBudget() != null) {
            chatTrimmed = true
        }
    }
    if (chatTrimmed) {
        recomputeChatUnreadState()
    }

    val localTextureBudget = LocalTextureRegistry.budgetForTier(newTier)
    val _ = localTextures.updateBudget(
        maxDimension = localTextureBudget.maxDimension,
        maxEntries = localTextureBudget.maxEntries,
        maxTotalBytes = localTextureBudget.maxTotalBytes,
    )
    val _ = studioLocalAssets?.updateBudget(
        maxDimension = localTextureBudget.maxDimension,
        maxEntries = localTextureBudget.maxEntries,
        maxTotalBytes = localTextureBudget.maxTotalBytes,
        maxDiskEntries = localTextureBudget.maxDiskEntries,
        maxDiskBytes = localTextureBudget.maxDiskBytes,
    )
    if (syncLocalMeshBudget) syncLocalMeshBudgetForTier(newTier)

    taskInventoriesBacking.updateMaxEntries(defaults.taskInventoryCacheCap)
    _taskInventories.value = taskInventoriesBacking.toMap()
    taskInventoryStatesBacking.updateMaxEntries(defaults.taskInventoryCacheCap)
    _taskInventoryStates.value = taskInventoryStatesBacking.toMap()
    mapBlocksBacking.updateMaxEntries(defaults.mapBlocksCacheCap)
    mapBlocksDirty.set(false)
    _mapBlocks.value = mapBlocksBacking.toMap()
    mapItemsBacking.updateMaxEntries(defaults.mapItemsCacheCap)
    mapItemsDirty.set(false)
    _mapItems.value = mapItemsBacking.toMap()
    cancelMapStateFlushIfIdle()

    synchronized(groupSessionRosterLock) {
        groupSessionRostersBacking.updateMaxEntries(defaults.groupSessionRosterGroupsCap)
        val maxParticipants = defaults.groupSessionRosterMaxParticipantsPerGroup.coerceAtLeast(1)
        val selfIdSnapshot = agentIdBacking
        for ((groupId, participants) in groupSessionRostersBacking.toMap()) {
            if (participants.size > maxParticipants) {
                val trimmed = LinkedHashMap<UUID, GroupSessionParticipant>(participants)
                trimParticipantsMapToCap(trimmed, maxParticipants, selfIdSnapshot)
                groupSessionRostersBacking[groupId] = trimmed.toMap()
            }
        }
        _groupSessionRosters.value = groupSessionRostersBacking.toMap()
    }
    synchronized(avatarGroupsLock) {
        avatarGroupsBacking.updateMaxEntries(defaults.avatarGroupsCacheCap)
        _avatarGroups.value = avatarGroupsBacking.toMap()
    }
    experienceSummaryCache.updateMaxEntries(defaults.experienceSummaryCacheCap)
    publishExperienceSummariesSnapshot()
    synchronized(groupProfilesLock) {
        groupProfilesBacking.updateMaxEntries(defaults.groupProfilesCacheCap)
        _groupProfiles.value = groupProfilesBacking.toMap()
    }
    synchronized(groupTitlesLock) {
        groupTitlesBacking.updateMaxEntries(defaults.groupTitlesCacheCap)
        _groupTitles.value = groupTitlesBacking.toMap()
    }
    synchronized(groupNoticeSummariesLock) {
        groupNoticeSummariesBacking.updateMaxEntries(defaults.groupNoticeSummariesCacheCap)
        _groupNoticeSummaries.value = groupNoticeSummariesBacking.toMap()
    }
    synchronized(scriptRunningStatesLock) {
        scriptRunningStatesBacking.updateMaxEntries(defaults.scriptRunningStatesCacheCap)
        _scriptRunningStates.value = scriptRunningStatesBacking.toMap()
    }
    synchronized(memberRosterPublishLock) {
        groupMembersBacking.updateMaxEntries(defaults.groupRosterCacheGroupsCap)
        _groupMembers.value = groupMembersBacking.toMap()
    }
    synchronized(roleRosterPublishLock) {
        groupRolesBacking.updateMaxEntries(defaults.groupRosterCacheGroupsCap)
        _groupRoles.value = groupRolesBacking.toMap()
    }
    groupAdmin.updateLimits(
        maxCachedGroups = defaults.groupRosterCacheGroupsCap,
        maxMembersPerGroup = defaults.groupRosterMaxMembersPerGroup,
    )
    groupLandAccounting.updateMaxCachedGroups(defaults.groupLandAccountingCacheGroupsCap)

    val objectPropertiesBefore = objectPropertiesBacking.size
    objectPropertiesBacking.updateMaxEntries(defaults.objectPropertiesCacheCap)
    if (objectPropertiesBacking.size != objectPropertiesBefore || objectPropertiesDirty.getAndSet(false)) {
        objectPropertiesDirty.set(false)
        _objectProperties.value = objectPropertiesBacking.toMap()
    }

    val objectOwnersBefore = objectOwnersBacking.size
    objectOwnersBacking.updateMaxEntries(defaults.objectOwnersCacheCap)
    if (objectOwnersBacking.size != objectOwnersBefore || objectOwnersDirty.getAndSet(false)) {
        objectOwnersDirty.set(false)
        _objectOwners.value = objectOwnersBacking.toMap()
    }

    val groupOwnedBefore = groupOwnedObjectsBacking.size
    groupOwnedObjectsBacking.updateMaxEntries(defaults.groupOwnedObjectsCacheCap)
    if (groupOwnedObjectsBacking.size != groupOwnedBefore || groupOwnedObjectsDirty.getAndSet(false)) {
        groupOwnedObjectsDirty.set(false)
        _groupOwnedObjects.value = groupOwnedObjectsBacking.toSet()
    }

    requestedObjectProps.updateMaxEntries(defaults.requestedObjectPropsCacheCap)
    landmarkAssetCache.updateMaxEntries(defaults.landmarkAssetCacheCap)

    val namesBefore = names.size
    names.updateMaxEntries(defaults.knownNamesCacheCap)
    if (names.size != namesBefore || knownNamesDirty.getAndSet(false)) {
        knownNamesDirty.set(false)
        _knownNames.value = names.toMap()
    }
    requestedNames.updateMaxEntries(defaults.requestedNamesCacheCap)

    val groupNamesBefore = groupNames.size
    groupNames.updateMaxEntries(defaults.groupNamesCacheCap)
    if (groupNames.size != groupNamesBefore) {
        _knownGroupNames.value = groupNames.toMap()
    }
    requestedGroupNames.updateMaxEntries(defaults.requestedGroupNamesCacheCap)

    val protectedResidentIds = collectProtectedResidentIds()
    val displayNamesEvicted = displayNameCache.updateMaxEntries(
        newMaxEntries = defaults.displayNameCacheCap,
        protectedIds = protectedResidentIds,
    )
    if (displayNamesEvicted || avatarNamesDirty.getAndSet(false)) {
        avatarNamesDirty.set(false)
        _avatarNames.value = displayNameCache.snapshot()
    }

    synchronized(payPricesLock) {
        val payPricesBefore = payPricesBacking.size
        payPricesBacking.updateMaxEntries(defaults.payPricesCacheCap)
        if (payPricesBacking.size != payPricesBefore) {
            _payPrices.value = payPricesBacking.toMap()
        }
    }

    effectiveResolvedLandmarksCap = defaults.resolvedLandmarksCacheCap.coerceAtLeast(1)
    synchronized(resolvedLandmarksLock) {
        val current = _resolvedLandmarks.value
        if (current.size > effectiveResolvedLandmarksCap) {
            if (current !== indexedResolvedLandmarksSnapshot) {
                rebuildResolvedLandmarkEnrichmentIndexesLocked(current)
            }
            val next = LinkedHashMap<UUID, ResolvedLandmark>(current)
            publishResolvedLandmarksLocked(next)
        }
    }

    seenOfflineImKeys.updateMaxEntries(defaults.seenOfflineImKeysCap)
    confirmedMissingInventoryItemIdsBacking.updateMaxEntries(defaults.confirmedMissingInventoryItemIdsCap)
    avatarAgeDaysCache.updateMaxEntries(defaults.avatarAgeDaysCacheCap)
    synchronized(avatarAgeRequestLock) {
        avatarAgeRequestedIds.updateMaxEntries(defaults.avatarAgeRequestedIdsCap)
        val maxPending = defaults.avatarAgeRequestedIdsCap.coerceAtLeast(1)
        while (avatarAgePendingQueue.size > maxPending) {
            val dropped = avatarAgePendingQueue.removeFirst()
            val _ = avatarAgeRequestedIds.remove(dropped)
        }
    }
    meanCollisionCooldowns.updateMaxEntries(defaults.meanCollisionCooldownsCap)
    lastFetchedMediaVersion.updateMaxEntries(defaults.lastFetchedMediaVersionCap)
    mediaFetchCooldownUntil.updateMaxEntries(defaults.mediaFetchCooldownUntilCap)

    var droppedTierFrames: MutableList<MediaFrameEvent>? = null
    synchronized(mediaFrameQueueLock) {
        effectiveMaxMediaFrameQueueBytes = defaults.mediaFrameQueueMaxBytes.coerceAtLeast(1L)
        while (mediaFrameQueue.isNotEmpty() && mediaFrameQueueBytes > effectiveMaxMediaFrameQueueBytes) {
            val dropped = mediaFrameQueue.removeFirst()
            mediaFrameQueueBytes = (mediaFrameQueueBytes - dropped.frame.rgba.size.toLong()).coerceAtLeast(0L)
            val _ = (droppedTierFrames ?: ArrayList<MediaFrameEvent>().also { droppedTierFrames = it }).add(dropped)
        }
    }
    droppedTierFrames?.forEach { it.frame.release() }

    trimServerDmHistoryToCaps(defaults)
    worldRegions.updateBudget(defaults.resolveNeighborStorageBudget(batterySaverEnabled = batterySaverEnabled))
    val _ = rebalanceNeighborStorage(
        hysteresisMeters = 0f,
        sendUpdates = true,
        resetTrimCap = true,
    )
}

internal fun ViewerSession.setBatterySaverEnabledImpl(enabled: Boolean) {
    if (batterySaverEnabled == enabled) return
    batterySaverEnabled = enabled
    worldRegions.updateBudget(tierDefaults.resolveNeighborStorageBudget(batterySaverEnabled = enabled))
    val _ = rebalanceNeighborStorage(
        hysteresisMeters = 0f,
        sendUpdates = true,
        resetTrimCap = true,
    )
}
