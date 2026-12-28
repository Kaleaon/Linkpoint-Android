package app.linkpoint.core

/**
 * State-holder aliases for [ViewerSession], extracted verbatim from the
 * class body as extension properties (same pattern as the aliases in
 * ViewerSessionWorldState.kt / ViewerSessionSocialState.kt) so the class
 * file stays within its shrinking file-size ratchet budget. Each getter
 * returns the identical holder-owned object the former member val held.
 */

internal val ViewerSession._agentExperiences get() = worldState._agentExperiences
internal val ViewerSession._agentPaused get() = worldState._agentPaused
internal val ViewerSession._capabilities get() = worldState._capabilities
internal val ViewerSession._estateAccess get() = worldState._estateAccess
internal val ViewerSession._estateCovenant get() = worldState._estateCovenant
internal val ViewerSession._estateSettings get() = worldState._estateSettings
internal val ViewerSession._isSeated get() = worldState._isSeated
internal val ViewerSession._nearby get() = worldState._nearby
internal val ViewerSession._objectProperties get() = worldState._objectProperties
internal val ViewerSession._parcel get() = worldState._parcel
internal val ViewerSession._parcelExperiences get() = worldState._parcelExperiences
internal val ViewerSession._parcelObjectOwners get() = worldState._parcelObjectOwners
internal val ViewerSession._parcelOverlay get() = worldState._parcelOverlay
internal val ViewerSession._parcelPropertiesRevision get() = worldState._parcelPropertiesRevision
internal val ViewerSession._pathfindingState get() = worldState._pathfindingState
internal val ViewerSession._reconnectSnapshotActive get() = worldState._reconnectSnapshotActive
internal val ViewerSession._region get() = worldState._region
internal val ViewerSession._regionExperiences get() = worldState._regionExperiences
internal val ViewerSession._state get() = worldState._state
internal val ViewerSession._telehubState get() = worldState._telehubState
internal val ViewerSession.objectPropertiesBacking get() = worldState.objectPropertiesBacking
internal val ViewerSession.requestedObjectProps get() = worldState.requestedObjectProps

internal val ViewerSession._activeGestures get() = inventoryState._activeGestures
internal val ViewerSession._activeOutfitOperationFolderId get() = inventoryState._activeOutfitOperationFolderId
internal val ViewerSession._allLandmarks get() = inventoryState._allLandmarks
internal val ViewerSession._favoriteLandmarks get() = inventoryState._favoriteLandmarks
internal val ViewerSession._inventory get() = inventoryState._inventory
internal val ViewerSession._inventoryCrawlProgress get() = inventoryState._inventoryCrawlProgress
internal val ViewerSession._marketplaceListings get() = inventoryState._marketplaceListings
internal val ViewerSession._offers get() = inventoryState._offers
internal val ViewerSession._resolvedLandmarks get() = inventoryState._resolvedLandmarks
internal val ViewerSession._rlvaRestrictions get() = inventoryState._rlvaRestrictions
internal val ViewerSession._taskInventories get() = inventoryState._taskInventories
internal val ViewerSession._taskInventoryStates get() = inventoryState._taskInventoryStates
internal val ViewerSession.inventoryLock get() = inventoryState.inventoryLock
internal val ViewerSession.itemParentIndex get() = inventoryState.itemParentIndex
internal val ViewerSession.knownInventoryIds get() = inventoryState.knownInventoryIds

internal val ViewerSession._appearanceSyncState get() = appearanceState._appearanceSyncState
internal val ViewerSession._avatarGroups get() = appearanceState._avatarGroups
internal val ViewerSession._avatarNames get() = appearanceState._avatarNames
internal val ViewerSession._isOutfitMutationBusy get() = appearanceState._isOutfitMutationBusy
internal val ViewerSession._localTypingPeers get() = appearanceState._localTypingPeers
internal val ViewerSession.lastBakeCacheHashes get() = appearanceState.lastBakeCacheHashes
internal val ViewerSession.lastBakedTextures get() = appearanceState.lastBakedTextures
internal val ViewerSession.outfitMutationMutex get() = appearanceState.outfitMutationMutex
internal val ViewerSession.wornWearablesStore get() = appearanceState.wornWearablesStore

internal val ViewerSession._activeGroupId get() = socialState._activeGroupId
internal val ViewerSession._activeGroupSessions get() = socialState._activeGroupSessions
internal val ViewerSession._balance get() = socialState._balance
internal val ViewerSession._chat get() = socialState._chat
internal val ViewerSession._chatUnreadState get() = socialState._chatUnreadState
internal val ViewerSession._conferenceChat get() = socialState._conferenceChat
internal val ViewerSession._conferenceSessions get() = socialState._conferenceSessions
internal val ViewerSession._dialogHistory get() = socialState._dialogHistory
internal val ViewerSession._dialogs get() = socialState._dialogs
internal val ViewerSession._friendLocations get() = socialState._friendLocations
internal val ViewerSession._friends get() = socialState._friends
internal val ViewerSession._gridCapabilityProfile get() = socialState._gridCapabilityProfile
internal val ViewerSession._gridSearch get() = socialState._gridSearch
internal val ViewerSession._groupChat get() = socialState._groupChat
internal val ViewerSession._groupMembers get() = socialState._groupMembers
internal val ViewerSession._groupNoticeDigestRefresh get() = socialState._groupNoticeDigestRefresh
internal val ViewerSession._groupNoticeSummaries get() = socialState._groupNoticeSummaries
internal val ViewerSession._groupNotices get() = socialState._groupNotices
internal val ViewerSession._groupProfiles get() = socialState._groupProfiles
internal val ViewerSession._groupRoles get() = socialState._groupRoles
internal val ViewerSession._groupSessionRosters get() = socialState._groupSessionRosters
internal val ViewerSession._groupTitles get() = socialState._groupTitles
internal val ViewerSession._groups get() = socialState._groups
internal val ViewerSession._knownNames get() = socialState._knownNames
internal val ViewerSession._liveNotifications get() = socialState._liveNotifications
internal val ViewerSession._mapBlocks get() = socialState._mapBlocks
internal val ViewerSession._meanCollisions get() = socialState._meanCollisions
internal val ViewerSession._muteList get() = socialState._muteList
internal val ViewerSession._mutedIds get() = socialState._mutedIds
internal val ViewerSession._notices get() = socialState._notices
internal val ViewerSession._notifications get() = socialState._notifications
internal val ViewerSession._outgoingFriendRequests get() = socialState._outgoingFriendRequests
internal val ViewerSession._paymentNotices get() = socialState._paymentNotices
internal val ViewerSession._presenceConfig get() = socialState._presenceConfig
internal val ViewerSession._scriptDialogRecording get() = socialState._scriptDialogRecording
internal val ViewerSession._simTelemetry get() = socialState._simTelemetry
internal val ViewerSession._trackedFriendLocation get() = socialState._trackedFriendLocation
internal val ViewerSession._unreadGroupNoticeCounts get() = socialState._unreadGroupNoticeCounts
internal val ViewerSession._unreadNoticeCount get() = socialState._unreadNoticeCount
internal val ViewerSession._viewerTime get() = socialState._viewerTime
internal val ViewerSession._waterPrims get() = socialState._waterPrims

internal val ViewerSession._agentPosition get() = teleportState._agentPosition
internal val ViewerSession._resolvedLures get() = teleportState._resolvedLures
internal val ViewerSession._sitCamera get() = teleportState._sitCamera
internal val ViewerSession._teleportHistory get() = teleportState._teleportHistory

internal val ViewerSession._mediaPlayback get() = mediaState._mediaPlayback
internal val ViewerSession._parcelMedia get() = mediaState._parcelMedia
internal val ViewerSession.mediaFetchJobs get() = mediaState.mediaFetchJobs
