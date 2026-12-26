package app.linkpoint.core

import app.linkpoint.core.ViewerSession.MediaNavigateResult
import app.linkpoint.core.env.EnvironmentSelection
import app.linkpoint.core.env.ParcelEnvironment
import app.linkpoint.core.env.RegionEnvironment
import app.linkpoint.core.env.Sky
import app.linkpoint.core.env.Water
import app.linkpoint.core.image.LocalTextureRegistry
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import app.linkpoint.core.parcel.ParcelOverlaySnapshot
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.MediaEntry
import app.linkpoint.core.scene.ObjectMedia
import app.linkpoint.core.scene.ObjectMediaPlayback
import app.linkpoint.core.scene.ObjectMediaPlayback.MediaFrame
import app.linkpoint.core.scene.ObjectMediaPlayback.MediaFrameEvent
import app.linkpoint.core.scene.ObjectMediaPlayback.MediaImplState
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.WaterPrim
import app.linkpoint.core.scene.WaterPrimTracker
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.core.tools.ResolvedLandmark
import app.linkpoint.core.tools.RlvaVisionSphereState
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.selects.select
import kotlinx.serialization.json.put
import java.net.InetSocketAddress
import java.util.UUID

internal class ViewerSessionMediaVoiceHandler(
    private val session: ViewerSession,
) {
    fun resetRegionStateForTeleportTest() {
        with(session) {
            resetObjectMetadataState(clearKnownNames = false)
            requestedObjectProps.clear()
        }
    }

    fun putResolvedLandmarkForTest(id: UUID, landmark: ResolvedLandmark) {
        with(session) {
            synchronized(resolvedLandmarksLock) {
                val current = _resolvedLandmarks.value
                if (current !== indexedResolvedLandmarksSnapshot) {
                    rebuildResolvedLandmarkEnrichmentIndexesLocked(current)
                }
                val next = LinkedHashMap<UUID, ResolvedLandmark>(current.size + 1)
                next.putAll(current)
                val prev = next.put(id, landmark)
                indexLandmarkForEnrichmentLocked(id, prev, landmark)
                publishResolvedLandmarksLocked(next)
            }
        }
    }

    /**
     * Reconfigure live session tier defaults, inventory caps, chat caps, and bounded LRU caches
     * in place when runtime GPU probing reclassifies the device tier.
     */
    fun applyDeviceTier(newTier: DeviceTier) {
        with(session) {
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

            val localTextureBudget = app.linkpoint.core.image.LocalTextureRegistry.budgetForTier(newTier)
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

            synchronized(mediaFrameQueueLock) {
                effectiveMaxMediaFrameQueueBytes = defaults.mediaFrameQueueMaxBytes.coerceAtLeast(1L)
                while (mediaFrameQueue.isNotEmpty() && mediaFrameQueueBytes > effectiveMaxMediaFrameQueueBytes) {
                    val dropped = mediaFrameQueue.removeFirst()
                    mediaFrameQueueBytes = (mediaFrameQueueBytes - dropped.frame.rgba.size.toLong()).coerceAtLeast(0L)
                }
            }

            trimServerDmHistoryToCaps(defaults)
        }
    }

    fun createCircuit(circuitScope: CoroutineScope, host: String, port: Int): Circuit = with(session) {
        (
            circuitFactory?.invoke(circuitScope, host, port) ?: Circuit(
                scope = circuitScope,
                remote = InetSocketAddress(endpointPolicy.resolveAndValidate(host).first(), port),
                monotonicClock = monotonicClock,
                pingIntervalMs = pingIntervalMs,
                pingTimeoutMs = pingTimeoutMs,
                maxMissedPings = maxMissedPings,
                endpointPolicy = endpointPolicy,
            )
            ).also { created ->
            activeCircuitPingSilenceMs()?.let(created::setPingSilenceMs)
        }
    }

    /** Hydrates the session's recent-people list from per-account local storage. */
    fun hydrateRecentPeople(entries: List<RecentPerson>) {
        with(session) {
            _recentPeople.value = recentPeopleTracker.hydrate(
                persistedEntries = entries,
                selfId = agentIdBacking,
                knownNameLookup = { id -> names[id] },
            )
        }
    }

    fun resetAutoPilotTrackingLocked() {
        with(session) {
            autoPilotBestProgressDist = Float.POSITIVE_INFINITY
            autoPilotLastProgressAtMs = 0L
            autoPilotBestVerticalDist = Float.POSITIVE_INFINITY
            autoPilotLastVerticalProgressAtMs = 0L
            autoPilotFlightSuppressed = false
            autoPilotTrackedTargetX = Float.NaN
            autoPilotTrackedTargetY = Float.NaN
            autoPilotTrackedTargetZ = Float.NaN
        }
    }

    fun activeRegionBounds(): Pair<Float, Float> {
        with(session) {
            val reg = _region.value
            val sx = RegionInfo.sanitizeSizeMeters(reg?.regionSizeX) ?: activeRegionSizeX
            val sy = RegionInfo.sanitizeSizeMeters(reg?.regionSizeY) ?: activeRegionSizeY
            return sx to sy
        }
    }

    /**
     * Emits a user-facing error notice onto [notices] so root UI snackbar collectors present it.
     */
    fun postErrorNotice(
        message: String,
        typedReason: SessionNoticeReason = SessionNoticeReason.Generic(message),
        expectedUserError: Boolean = true,
        reasonCode: String? = null,
    ) {
        with(session) {
            if (message.isBlank()) return
            val _ = _notices.tryEmit(
                ViewerNotice.Error(
                    text = message,
                    typedReason = typedReason,
                    expectedUserError = expectedUserError,
                    reasonCode = reasonCode,
                ),
            )
        }
    }

    fun clearParcelOverlayState() {
        with(session) {
            val nextVersion = parcelOverlayState.clear()
            _parcelOverlayVersion.value = nextVersion
            _parcelOverlaySnapshot.value = ParcelOverlaySnapshot.EMPTY
        }
    }

    /**
     * Active (non-expired) local chat utterances buffered per speaking avatar (and optionally per
     * speaking in-world object when [includeObjects] is true) for 3D overhead chat bubbles.
     */
    fun activeOverheadChatUtterances(
        nowMs: Long = session.clock(),
        maxAgeMs: Long = OverheadChatBuffer.DEFAULT_FADE_DURATION_MS,
        includeObjects: Boolean = false,
    ): Map<UUID, List<OverheadChatUtterance>> = with(session) {
        overheadChatBuffer.snapshotActive(
            nowMs = nowMs,
            maxAgeMs = maxAgeMs,
            includeObjects = includeObjects,
        )
    }

    /**
     * Records an inbound 1-to-1 IM typing signal. A start (or a repeated
     * start, which some clients send while typing continues) refreshes
     * the peer's expiry deadline; a stop or a delivered message clears
     * it. Peers whose stop never arrives — peer crash, lost packet,
     * offline queue replay — expire instead of showing as typing for
     * the rest of the session.
     */
    fun noteTypingPeer(from: UUID, typing: Boolean) {
        with(session) {
            if (from == Messages.NULL_UUID || from == agentIdBacking) return
            if (!typing) {
                typingPeerTracker.noteStop(from)
                _typingPeers.update { it - from }
                return
            }
            val deadline = typingPeerTracker.noteStart(from, clock())
            _typingPeers.update { it + from }
            scope.launch {
                delay((deadline - clock()).coerceAtLeast(1L))
                val expired = typingPeerTracker.expireDue(clock())
                if (expired.isNotEmpty()) {
                    _typingPeers.update { it - expired }
                }
            }
        }
    }

    /**
     * Records an inbound local-chat typing signal (`ChatType.START_TYPING` / `STOP_TYPING`) for a
     * nearby avatar. Refreshes the 20-second TTL deadline on start and clears immediately on stop,
     * delivered local chat, mute purge, or session disconnect/region clear.
     */
    fun noteLocalTypingPeer(from: UUID, fromName: String, typing: Boolean) {
        with(session) {
            if (from == Messages.NULL_UUID || from == agentIdBacking) return
            if (!typing) {
                localTypingPeerTracker.noteStop(from)
                _localTypingPeers.update { current -> if (from in current) current - from else current }
                return
            }
            val resolvedName = fromName.trim().ifEmpty { names[from]?.trim().orEmpty() }
            val deadline = localTypingPeerTracker.noteStart(from, clock())
            _localTypingPeers.update { it + (from to resolvedName) }
            scope.launch {
                delay((deadline - clock()).coerceAtLeast(1L))
                val expired = localTypingPeerTracker.expireDue(clock())
                if (expired.isNotEmpty()) {
                    _localTypingPeers.update { it - expired }
                }
            }
        }
    }

    fun clearTypingPeers() {
        with(session) {
            typingPeerTracker.clear()
            _typingPeers.value = emptySet()
            localTypingPeerTracker.clear()
            _localTypingPeers.value = emptyMap()
        }
    }

    /**
     * Updates outgoing typing animation and indicator preferences. Disabling any option while
     * typing is currently active immediately sends the matching stop packet (`AgentAnimation`,
     * `ChatType.STOP_TYPING`, or `ImDialog.TYPING_STOP`) and clears lock-guarded state.
     */
    fun updateTypingSettings(
        playTypingAnimation: Boolean = session.typingSettingsBacking.playTypingAnimation,
        sendLocalTypingIndicators: Boolean = session.typingSettingsBacking.sendLocalTypingIndicators,
        sendImTypingIndicators: Boolean = session.typingSettingsBacking.sendImTypingIndicators,
    ) {
        with(session) {
            updateTypingSettings(
                OutgoingTypingSettings(
                    playTypingAnimation = playTypingAnimation,
                    sendLocalTypingIndicators = sendLocalTypingIndicators,
                    sendImTypingIndicators = sendImTypingIndicators,
                ),
            )
        }
    }

    /**
     * Updates outgoing typing animation and indicator preferences using [settings]. Disabling any
     * option while typing is currently active immediately sends the matching stop packet and clears
     * lock-guarded state.
     */
    fun updateTypingSettings(settings: OutgoingTypingSettings) {
        with(session) {
            var sendStopLocalChat = false
            var animToStop: Pair<UUID, Boolean>? = null
            var imPeersToStop: List<UUID> = emptyList()
            synchronized(outgoingTypingLock) {
                typingSettingsBacking = settings
                if (!settings.sendLocalTypingIndicators && localTypingIndicatorSent) {
                    localTypingIndicatorSent = false
                    sendStopLocalChat = true
                }
                if (!settings.playTypingAnimation) {
                    activeTypingAnimationId?.let { prevAnim ->
                        activeTypingAnimationId = null
                        animToStop = prevAnim to false
                    }
                }
                if (!settings.sendImTypingIndicators && outgoingImTypingPeers.isNotEmpty()) {
                    imPeersToStop = outgoingImTypingPeers.toList()
                    outgoingImTypingPeers.clear()
                }
            }
            val c = circuit ?: return
            if (sendStopLocalChat && rlva.canSendChat(0)) {
                c.send(Messages.chatFromViewer(agentId, sessionId, "", ChatType.STOP_TYPING, 0))
            }
            animToStop?.let { anim ->
                c.send(Messages.agentAnimations(agentId, sessionId, listOf(anim)))
            }
            if (imPeersToStop.isNotEmpty()) {
                val fromName = login?.fullName
                if (fromName != null) {
                    for (peerId in imPeersToStop) {
                        c.send(Messages.instantMessage(agentId, sessionId, fromName, peerId, "", dialog = ImDialog.TYPING_STOP))
                    }
                }
            }
        }
    }

    fun resetOutgoingTypingState() {
        with(session) {
            synchronized(outgoingTypingLock) {
                localTypingIndicatorSent = false
                activeTypingAnimationId = null
                outgoingImTypingPeers.clear()
            }
            _selfAnimationSources.value = emptyList()
            _selfActiveAnimations.value = emptySet()
            localOneShotAnimationCoordinator.reset()
            advanceSimulatorAnimationEpoch()
        }
    }

    suspend fun <T> withOutfitMutationLock(
        folderId: UUID? = null,
        block: suspend () -> T,
    ): T {
        with(session) {
            outfitMutationMutex.lock()
            val generation = synchronized(outfitMutationStateLock) {
                outfitMutationGeneration += 1
                _isOutfitMutationBusy.value = true
                _activeOutfitOperationFolderId.value = folderId
                outfitMutationGeneration
            }
            try {
                return block()
            } finally {
                // Clear the busy flag only after unlocking: clearing it first let
                // observers see "idle" while the mutex was still held, so the next
                // outfit action failed fast with the busy error even though the
                // previous (often background prefetch-completion) operation was
                // already finished. The generation check keeps a finishing holder
                // from clearing the flag of a successor that already took the lock.
                outfitMutationMutex.unlock()
                synchronized(outfitMutationStateLock) {
                    if (outfitMutationGeneration == generation) {
                        _activeOutfitOperationFolderId.value = null
                        _isOutfitMutationBusy.value = false
                    }
                }
            }
        }
    }

    fun emitOutfitMutationBusyError(): OutfitActionResult.Failed {
        with(session) {
            val msg = "Another outfit operation is in progress; please wait."
            val _ = _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.OutfitOperationInProgress))
            return OutfitActionResult.Failed(msg)
        }
    }

    fun outfitMutationBusyResult(): OutfitActionResult.Failed? {
        with(session) {
            if (!outfitMutationMutex.isLocked) return null
            return emitOutfitMutationBusyError()
        }
    }

    fun clearMuteXfers() {
        with(session) {
            val entries = activeMuteXfers.values.toList()
            activeMuteXfers.clear()
            for (xfer in entries) {
                xfer.timeoutJob?.cancel()
            }
        }
    }

    fun setRlvaEnabled(enabled: Boolean) {
        with(session) {
            rlva.enabled = enabled
            if (!enabled) rlva.clearAll()
            _rlvaRestrictions.value = rlva.activeRestrictions()
            _rlvaVisionSphere.value = rlva.visionSphereState()
        }
    }

    fun clearRlvaRestrictions() {
        with(session) {
            rlva.clearAll()
            _rlvaRestrictions.value = emptyList()
            _rlvaVisionSphere.value = RlvaVisionSphereState.INACTIVE
        }
    }

    /** Snapshot of currently worn wearable and attachment inventory item IDs (including COF links). */
    fun wornItemIdsSnapshot(): Set<UUID> {
        with(session) {
            val out = HashSet<UUID>()
            for (layers in wornWearables.value.values) {
                for (w in layers) {
                    out += w.itemId
                }
            }
            out += attachmentStateReconciler.snapshotAttachedItemIds()
            val inv = _inventory.value
            val cofId = currentOutfitFolderId()
            if (cofId != null) {
                for (item in inv.items[cofId].orEmpty()) {
                    out += item.id
                    out += inv.linkTargetId(item)
                }
            }
            return out
        }
    }

    fun clearTerrainXfers(reason: String = "Connection closed during terrain RAW transfer.") {
        with(session) {
            val error = java.io.IOException(reason)
            val downloadXfers = activeTerrainDownloadXfers.values.toList()
            activeTerrainDownloadXfers.clear()
            val downloads = pendingTerrainDownloads.values.toList()
            pendingTerrainDownloads.clear()
            for (d in downloads) {
                val _ = d.completion.completeExceptionally(error)
            }
            for (x in downloadXfers) {
                val _ = x.download.completion.completeExceptionally(error)
            }
            val uploadXfers = activeTerrainUploadXfers.values.toList()
            activeTerrainUploadXfers.clear()
            for (x in uploadXfers) {
                synchronized(x) {
                    x.retryJob?.cancel()
                    x.retryJob = null
                }
                val _ = x.upload.completion.completeExceptionally(error)
            }
            val uploads = pendingTerrainUploads.values.toList()
            pendingTerrainUploads.clear()
            for (u in uploads) {
                val _ = u.completion.completeExceptionally(error)
            }
        }
    }

    fun setRegionForTest(region: RegionInfo) {
        with(session) {
            activeRegionSizeX = RegionInfo.sanitizeSizeMeters(region.regionSizeX) ?: RegionInfo.DEFAULT_SIZE_METERS
            activeRegionSizeY = RegionInfo.sanitizeSizeMeters(region.regionSizeY) ?: RegionInfo.DEFAULT_SIZE_METERS
            _region.value = region
            seedCurrentRegionMapBlock()
        }
    }

    private fun cancelScriptRunningQueryJobs() {
        with(session) {
            val jobs = scriptRunningQueryJobs.values.toList()
            scriptRunningQueryJobs.clear()
            for (job in jobs) {
                job.cancel()
            }
        }
    }

    private fun cancelTaskInventoryRefreshJobs() {
        with(session) {
            val jobs = taskInventoryRefreshJobs.values.toList()
            taskInventoryRefreshJobs.clear()
            for (job in jobs) {
                job.cancel()
            }
        }
    }

    private fun cancelTaskDropFolderRefreshJobs() {
        with(session) {
            val jobs = taskDropFolderRefreshJobs.values.toList()
            taskDropFolderRefreshJobs.clear()
            for (job in jobs) {
                job.cancel()
            }
        }
    }

    fun clearTaskInventoryXfers() {
        with(session) {
            val entries = activeTaskInvXfers.values.toList()
            activeTaskInvXfers.clear()
            for (xfer in entries) {
                xfer.timeoutJob?.cancel()
            }
            cancelScriptRunningQueryJobs()
            cancelTaskInventoryRefreshJobs()
            cancelTaskDropFolderRefreshJobs()
        }
    }

    /**
     * Automatically queries running status for loaded LSL scripts in bounded, paced batches
     * so large multi-script objects do not flood the simulator UDP circuit.
     */
    fun scheduleScriptRunningQueries(objectId: UUID, items: List<TaskInventoryItem>) {
        with(session) {
            val previous = scriptRunningQueryJobs.remove(objectId)
            previous?.cancel()
            val limit = maxAutoScriptRunningQueries.coerceAtLeast(0)
            if (limit == 0 || _state.value != ConnectionState.CONNECTED) return
            val scriptIds = items.asSequence()
                .filter { it.isScript }
                .map { it.itemId }
                .distinct()
                .take(limit)
                .toList()
            if (scriptIds.isEmpty()) return
            val batchSize = scriptRunningQueryBatchSize.coerceAtLeast(1)
            val batchDelayMs = scriptRunningQueryBatchDelayMs.coerceAtLeast(0L)
            val queryJob = scope.launch(start = CoroutineStart.LAZY) {
                val chunks = scriptIds.chunked(batchSize)
                for ((index, chunk) in chunks.withIndex()) {
                    if (_state.value != ConnectionState.CONNECTED) break
                    val activeCircuit = circuit ?: break
                    for (itemId in chunk) {
                        if (_state.value != ConnectionState.CONNECTED) break
                        activeCircuit.send(Messages.getScriptRunning(agentId, sessionId, objectId, itemId))
                    }
                    if (index < chunks.lastIndex && batchDelayMs > 0L) {
                        delay(batchDelayMs)
                    }
                }
            }
            scriptRunningQueryJobs.put(objectId, queryJob)?.cancel()
            val _ = queryJob.invokeOnCompletion {
                val _ = scriptRunningQueryJobs.remove(objectId, queryJob)
            }
            val _ = queryJob.start()
        }
    }

    fun putTaskInventory(taskId: UUID, items: List<TaskInventoryItem>) {
        with(session) {
            taskInventoriesBacking[taskId] = items
            _taskInventories.value = taskInventoriesBacking.toMap()
        }
    }

    fun putTaskInventoryState(taskId: UUID, state: TaskInventoryLoadState) {
        with(session) {
            taskInventoryStatesBacking[taskId] = state
            _taskInventoryStates.value = taskInventoryStatesBacking.toMap()
        }
    }

    fun clearTaskInventoryCaches() {
        with(session) {
            clearTaskInventoryXfers()
            taskInventoriesBacking.clear()
            taskInventoryStatesBacking.clear()
            _taskInventories.value = emptyMap()
            _taskInventoryStates.value = emptyMap()
        }
    }

    /**
     * Evict cached World Map items, non-current map blocks, and stale task inventories
     * in response to Android `onTrimMemory` / `onLowMemory` signals while preserving the
     * active current region block so World Map tap resolution remains accurate.
     */
    fun trimNavigationCaches(tier: MemoryTrimTier) {
        with(session) {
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
        }
    }

    private fun collectProtectedResidentIds(): Set<UUID> = with(session) {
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

    private fun trimMetadataAndNameCaches(
        tier: MemoryTrimTier,
        protectedGroupIds: Set<UUID>,
        activeTaskIds: Set<UUID>,
    ) {
        with(session) {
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
        }
    }

    private fun trimLiveGroupSessionRosters(tier: MemoryTrimTier, protectedGroupIds: Set<UUID>) {
        with(session) {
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
    }

    private fun trimAuxiliarySessionCaches(
        tier: MemoryTrimTier,
        protectedGroupIds: Set<UUID>,
        activeTaskIds: Set<UUID>,
    ) {
        with(session) {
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
    }

    private fun trimGroupRosterCaches(tier: MemoryTrimTier, protectedGroupIds: Set<UUID>) {
        with(session) {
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
    }

    /**
     * Install a fixed sky/water pair as the viewer-local environment (W-5: the viewer's
     * `setEnvironment(ENV_LOCAL, fixed)` + `setSelectedEnvironment(ENV_LOCAL)`). The fixed sky
     * sticks across region changes and teleports; region/parcel fetches no longer reach the
     * effective environment until [clearFixedEnvironment] is called. [sourceAssetId] is the
     * settings asset the pair came from, if any (a known sky, or an edited pair saved to
     * inventory — null for the latter).
     */
    fun setFixedEnvironment(sky: Sky, water: Water, sourceAssetId: UUID? = null) {
        with(session) {
            if (!rlva.canSetEnvironment()) {
                _notices.tryEmit(
                    ViewerNotice.Error(
                        text = "Environment changes are restricted by RLVa",
                        typedReason = SessionNoticeReason.RlvaEnvironmentRestricted,
                    ),
                )
                return
            }
            val fixed = RegionEnvironment.fixed(sky, water, sourceAssetId)
            localEnvironment = fixed
            _environmentSelection.value = EnvironmentSelection.LOCAL
            _fixedSkyAssetId.value = sourceAssetId
            _environment.value = fixed
        }
    }

    /** Drop the viewer-local fixed environment and return to the region/parcel environment (the viewer's `clearEnvironment(ENV_LOCAL)` + re-select). */
    fun clearFixedEnvironment() {
        with(session) {
            if (!rlva.canSetEnvironment()) {
                _notices.tryEmit(
                    ViewerNotice.Error(
                        text = "Environment changes are restricted by RLVa",
                        typedReason = SessionNoticeReason.RlvaEnvironmentRestricted,
                    ),
                )
                return
            }
            localEnvironment = null
            _environmentSelection.value = EnvironmentSelection.REGION
            _fixedSkyAssetId.value = null
            _environment.value = regionEnvironment
        }
    }

    fun resetEnvironmentState() {
        with(session) {
            regionEnvironmentJob?.cancel()
            regionEnvironmentJob = null
            environmentJob?.cancel()
            environmentJob = null
            environmentTracker.reset()
            environmentGeneration++
            environmentBaseUrl = null
            localEnvironment = null
            regionEnvironment = RegionEnvironment.FALLBACK
            _environmentSelection.value = EnvironmentSelection.REGION
            _fixedSkyAssetId.value = null
            _environment.value = RegionEnvironment.FALLBACK
        }
    }

    fun cancelProfileWaits() {
        with(session) {
            profileWaits.values.forEach { it.cancel() }
            profileWaits.clear()
        }
    }

    fun resetPresenceState() {
        with(session) {
            synchronized(presenceInactivityLock) {
                presenceInactivityJob?.cancel()
                presenceInactivityJob = null
                drainPresenceInactivityWake()
                presenceInactivityTracker.reset(monotonicClock(), inForeground = _inForeground.value)
                _autoAwayActive.value = false
            }
            _presenceConfig.update { it.copy(status = PresenceStatus.ONLINE) }
            presenceAutoReplyPolicy.clearHistory()
            syncEffectiveDoNotDisturb()
        }
    }

    fun resetSessionState() {
        with(session) {
            resetEnvironmentState()
            _viewerTime.value = null
            cancelProfileWaits()
            setDisplayNameWait?.cancel()
            setDisplayNameWait = null
            login = null
            agentIdBacking = null
            sessionIdBacking = null
            secureSessionId = Messages.NULL_UUID
            voice.localAgentId = null
            materialWriter.clear()
            materialEditInFlight = false
            legacyMaterialEditInFlight = false
            inFlightLibraryItemCopies.clear()
            inFlightLibraryFolderCopies.clear()
            inFlightLinkTargetFetches.clear()
            _activeOutfitOperationFolderId.value = null
            _isOutfitMutationBusy.value = false
            resetPresenceState()
            val snapshotBeforeReset = _inventory.value
            if (snapshotBeforeReset.folders.isNotEmpty() || snapshotBeforeReset.items.isNotEmpty()) {
                onBeforeInventoryReset?.invoke(snapshotBeforeReset)
            }
            updateInventoryState { _, index ->
                index.clear()
                folderChildrenIndex.clear()
                folderParentIndex.clear()
                folderAccessOrder.clear()
                activeInventoryPath.clear()
                activeSubtreePrefetchPinCounts.clear()
                lastOpenedFolderId = null
                folderIndexDirty = true
                InventoryState()
            }
            _friends.value = emptyList()
            _outgoingFriendRequests.value = emptySet()
            _groups.value = emptyList()
            names.clear()
            requestedNames.clear()
            knownNamesDirty.set(false)
            avatarNamesDirty.set(false)
            _knownNames.value = emptyMap()
            _avatarNames.value = emptyMap()
            synchronized(avatarGroupsLock) {
                avatarGroupsBacking.clear()
                _avatarGroups.value = emptyMap()
            }
            displayNameCache.clear()
            clearRecentPeople()
            _chat.value = emptyList()
            resetUnreadCounts()
            applyMuteEntries(emptyList(), persistToCache = false)
            _region.value = null
            _regionRestartState.value = null
            _balance.value = null
            _parcel.value = null
            _parcelOverlay.value = ParcelOverlayGrid.EMPTY
            _estateCovenant.value = null
            _estateAccess.value = EstateAccessState()
            _estateSettings.value = EstateSettingsState()
            _telehubState.value = TelehubState()
            _knownGroupNames.value = emptyMap()
            clearLandStatState()
            _offers.value = emptyList()
            _resolvedLures.value = emptyList()
            _dialogs.value = emptyList()
            _scriptDebugState.value = scriptDebugStore.clearAll()
            overheadChatBuffer.clear()
            scene.clear()
            heightmap.clear()
            _terrainVersion.value = 0
            clearParcelOverlayState()
            resetMediaWaterAndCollisionState()
        }
    }

    private fun resetMediaWaterAndCollisionState() {
        with(session) {
            val jobsToCancel = mediaFetchJobs.values.toList()
            mediaFetchJobs.clear()
            jobsToCancel.forEach { it.cancel() }
            lastFetchedMediaVersion.clear()
            mediaFetchCooldownUntil.clear()
            _parcelMedia.value = null
            _mediaPlayback.value = MediaPlayback()
            mediaImpls.clear()
            clearMediaFrameQueue()
            waterPrimTracker.clear()
            _waterPrims.value = emptyMap()
            _meanCollisions.value = emptyList()
            meanCollisionCooldowns.clear()
        }
    }

    fun validateUploaderUrl(uploaderUrl: String) {
        with(session) {
            val _ = endpointPolicy.requireHttpsOrLoopbackOrGridOptIn(uploaderUrl)
            val _ = endpointPolicy.validateUrl(uploaderUrl, allowUnresolvedHost = true)
        }
    }

    private fun isCurrentEnvironmentRequest(generation: Int, parcelRequest: Long?): Boolean = generation == session.environmentGeneration && (parcelRequest == null || parcelRequest == session.environmentParcelRequest)

    suspend fun fetchEnvironmentOnce(
        base: String,
        parcelLocalId: Int?,
        generation: Int,
        parcelRequest: Long? = null,
        retry: Boolean = false,
    ) {
        with(session) {
            val _ = endpointPolicy.requireHttpsOrLoopbackOrGridOptIn(base)
            val r = http.get(ParcelEnvironment.environmentUrl(base, parcelLocalId), mapOf("Accept" to "application/llsd+xml"), 30_000)
            if (r.status == 404 || r.status == 410) throw CapabilityGoneException(r.status, "ExtEnvironment")
            if (!r.ok) throw HttpStatusException(r.status, "ExtEnvironment answered HTTP ${r.status}")
            if (isCurrentEnvironmentRequest(generation, parcelRequest) &&
                (!retry || parcelLocalId != null || regionEnvironment === RegionEnvironment.FALLBACK)
            ) {
                RegionEnvironment.fromLlsd(Llsd.parseXml(r.body).asLlsdMap())?.let {
                    regionEnvironment = it
                    // A fixed sky sticks: region/parcel fetches update the REGION slot
                    // but do not reach the effective environment while one is installed.
                    if (localEnvironment == null) _environment.value = it
                }
            }
        }
    }

    /** Fetch the region (parcelLocalId null) or parcel environment and apply it when it carries a day cycle. */
    fun requestEnvironment(parcelLocalId: Int?, envVersion: Int? = null) {
        with(session) {
            val base = environmentBaseUrl ?: return
            if (!environmentTracker.shouldFetch(parcelLocalId, envVersion)) return
            if (parcelLocalId == null) regionEnvironmentJob?.cancel() else environmentJob?.cancel()
            val generation = environmentGeneration
            val parcelRequest = if (parcelLocalId != null) ++environmentParcelRequest else null
            val regionBootstrap = if (parcelLocalId != null) regionEnvironmentJob else null
            val job = scope.launch {
                // Preserve region initialization even if ParcelProperties arrives before
                // the region GET starts. A parcel may only return an is_default stub.
                regionBootstrap?.join()
                if (!isCurrentEnvironmentRequest(generation, parcelRequest)) return@launch
                try {
                    fetchEnvironmentOnce(base, parcelLocalId, generation, parcelRequest)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: CapabilityGoneException) {
                    // The ExtEnvironment cap no longer exists server-side; retrying the
                    // dead URL only files noise. Forget it (a later caps refresh installs
                    // a fresh one) and keep the fallback/fixed environment. Environment
                    // is optional — never disconnect over it alone.
                    if (isCurrentEnvironmentRequest(generation, parcelRequest) && environmentBaseUrl == base) environmentBaseUrl = null
                    errorRecoveryManager?.logTelemetry(
                        "environment",
                        "ENV_FETCH_GONE",
                        "ExtEnvironment capability is gone; keeping the current environment",
                    )
                } catch (e: HttpStatusException) {
                    if (e.isPermanentClientError) {
                        if (isCurrentEnvironmentRequest(generation, parcelRequest) && environmentBaseUrl == base) environmentBaseUrl = null
                        errorRecoveryManager?.logTelemetry(
                            "environment",
                            "ENV_FETCH_GONE",
                            "ExtEnvironment unavailable (HTTP ${e.status}); keeping the current environment",
                        )
                    } else {
                        enqueueEnvironmentRetry(base, parcelLocalId, generation, parcelRequest)
                    }
                } catch (e: IllegalArgumentException) {
                    if (isCurrentEnvironmentRequest(generation, parcelRequest) && environmentBaseUrl == base) environmentBaseUrl = null
                    errorRecoveryManager?.logTelemetry(
                        "environment",
                        "ENV_FETCH_BLOCKED",
                        "ExtEnvironment blocked by transport policy: ${e.message}",
                    )
                } catch (e: EndpointBlockedException) {
                    if (isCurrentEnvironmentRequest(generation, parcelRequest) && environmentBaseUrl == base) environmentBaseUrl = null
                    errorRecoveryManager?.logTelemetry(
                        "environment",
                        "ENV_FETCH_BLOCKED",
                        "ExtEnvironment blocked by endpoint policy: ${e.message}",
                    )
                } catch (_: Exception) {
                    enqueueEnvironmentRetry(base, parcelLocalId, generation, parcelRequest)
                }
            }
            if (parcelLocalId == null) regionEnvironmentJob = job else environmentJob = job
        }
    }

    private fun enqueueEnvironmentRetry(base: String, parcelLocalId: Int?, generation: Int, parcelRequest: Long?) {
        with(session) {
            errorRecoveryManager?.enqueueRetryAsync(
                category = "environment",
                code = "ENV_FETCH",
                description = "Refresh region environment",
                reportErrorOnFailure = false,
            ) {
                if (isCurrentEnvironmentRequest(generation, parcelRequest) && _state.value != ConnectionState.DISCONNECTED &&
                    (parcelLocalId != null || regionEnvironment === RegionEnvironment.FALLBACK)
                ) {
                    try {
                        fetchEnvironmentOnce(base, parcelLocalId, generation, parcelRequest, retry = true)
                    } catch (e: CapabilityGoneException) {
                        if (isCurrentEnvironmentRequest(generation, parcelRequest) && environmentBaseUrl == base &&
                            (parcelLocalId != null || regionEnvironment === RegionEnvironment.FALLBACK)
                        ) {
                            environmentBaseUrl = null
                        }
                        throw e
                    } catch (e: HttpStatusException) {
                        if (e.isPermanentClientError && isCurrentEnvironmentRequest(generation, parcelRequest) && environmentBaseUrl == base &&
                            (parcelLocalId != null || regionEnvironment === RegionEnvironment.FALLBACK)
                        ) {
                            environmentBaseUrl = null
                        }
                        throw e
                    }
                }
            }
        }
    }

    /**
     * Per-face media (MoaP), producer side (design §6, Phase 5): after an
     * object batch lands, fetch the ObjectMedia cap for every object whose
     * media version is newer than the last one fetched. The viewer pulls the
     * cap — the simulator never pushes media data — and the version string in
     * the ObjectUpdate is the only trigger. Bounded per batch so a region
     * full of media prims cannot spike the cap; the next batch picks up the
     * rest. A failed fetch cools down for [MEDIA_FETCH_COOLDOWN_MS].
     */
    fun checkObjectMedia(killed: Set<UUID> = emptySet()) {
        with(session) {
            if (killed.isNotEmpty()) {
                pruneKilledMediaImpls(killed)
            }
            val cap = _capabilities.value["ObjectMedia"] ?: return
            val dirty = scene.drainDirtyMediaObjects()
            if (dirty.isEmpty()) return
            var launched = 0
            for (obj in dirty) {
                if (launched >= MAX_MEDIA_FETCHES_PER_SYNC) {
                    scene.requeueDirtyMedia(obj.localId)
                    continue
                }
                val fullId = obj.fullId ?: continue
                val version = ObjectMedia.parseMediaVersion(obj.mediaVersion) ?: continue
                if (!ObjectMedia.isNewerVersion(version, lastFetchedMediaVersion[fullId])) continue
                if (monotonicClock() < (mediaFetchCooldownUntil[fullId] ?: 0L)) {
                    scene.requeueDirtyMedia(obj.localId)
                    continue
                }
                var insertedJob: Job? = null
                mediaFetchJobs.compute(fullId) { _, existing ->
                    if (existing != null && !existing.isCompleted) {
                        existing
                    } else {
                        scope.launch(start = CoroutineStart.LAZY) { fetchObjectMedia(cap, obj) }.also { insertedJob = it }
                    }
                }
                val job = insertedJob
                if (job == null) {
                    scene.requeueDirtyMedia(obj.localId)
                    continue
                }
                launched++
                val _ = job.start()
            }
        }
    }

    /** One ObjectMedia cap fetch: POST `{object_id, media_version}`, apply the per-face entries. */
    private suspend fun fetchObjectMedia(capUrl: String, obj: SimObject) {
        with(session) {
            val versionRaw = obj.mediaVersion ?: return
            val fullId = obj.fullId ?: return
            val currentJob = currentCoroutineContext()[Job]
            try {
                val r = http.post(
                    capUrl,
                    Llsd.toXml(ObjectMedia.requestPayload(fullId, versionRaw)).toByteArray(),
                    "application/llsd+xml",
                    mapOf("Accept" to "application/llsd+xml"),
                    30_000,
                )
                if (!r.ok) throw java.io.IOException("ObjectMedia cap answered HTTP ${r.status}")
                val root = Llsd.parseXml(r.body).asLlsdMap() ?: return
                val (entries, version) = ObjectMedia.parseResponse(root)
                val fetched = version ?: ObjectMedia.parseMediaVersion(versionRaw) ?: return
                var accepted = false
                lastFetchedMediaVersion.compute(fullId) { _, last ->
                    if (ObjectMedia.isNewerVersion(fetched, last)) {
                        accepted = true
                        fetched
                    } else {
                        last
                    }
                }
                if (!accepted) return
                scene.applyObjectMedia(fullId, entries, versionRaw)
                startObjectMedia(fullId, entries)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                mediaFetchCooldownUntil[fullId] = monotonicClock() + MEDIA_FETCH_COOLDOWN_MS
            } finally {
                if (currentJob != null) {
                    mediaFetchJobs.remove(fullId, currentJob)
                }
            }
        }
    }

    /**
     * Killer Frost water prims (studio-plan/water-prims-format.md, Phase 5
     * track): after an object batch lands, any in-world prim whose hover text
     * is exactly one U+2800 marker gets its description fetched via
     * `RequestObjectPropertiesFamily`; the description is parsed when the reply
     * arrives (see the `ObjectPropertiesFamily` branch). Viewers only re-read
     * when the marker (re)appears, so the tracker fires once per appearance;
     * clearing the marker drops the settings. Bounded per batch like the media
     * fetches; the next batch picks up the rest. Attachments are ignored.
     */
    fun checkWaterPrimMarkers(killed: Set<UUID> = emptySet()) {
        with(session) {
            if (killed.isNotEmpty()) {
                if (_waterPrims.value.isNotEmpty() && _waterPrims.value.keys.any { it in killed }) {
                    _waterPrims.update { it - killed }
                }
                waterPrimTracker.removeAll(killed)
            }
            val dirty = scene.drainDirtyWaterObjects()
            if (dirty.isEmpty()) return
            val c = circuit
            val selfId = agentIdBacking
            val sid = sessionIdBacking
            var launched = 0
            for (obj in dirty) {
                val id = obj.fullId ?: continue
                val isMarker = WaterPrim.isWaterMarker(obj.text)
                if (!isMarker && !waterPrimTracker.isMarked(id)) continue
                val attached = obj.attachmentPoint != 0 || scene.attachmentRoot(obj) != null
                when (waterPrimTracker.note(id, isMarker, !attached && !obj.isAvatar)) {
                    is WaterPrimTracker.Event.Fetch -> {
                        if (c == null || selfId == null || sid == null || launched >= MAX_WATER_PRIM_FETCHES_PER_SYNC) {
                            scene.requeueDirtyWater(obj.localId)
                            continue
                        }
                        launched++
                        waterPrimTracker.markFetched(id)
                        c.send(Messages.requestObjectPropertiesFamily(selfId, sid, id))
                    }

                    is WaterPrimTracker.Event.Clear -> _waterPrims.update { it - id }

                    WaterPrimTracker.Event.None -> Unit
                }
            }
        }
    }

    fun onSimStats(stats: Map<Int, Float>, nowMs: Long = session.clock()): Boolean {
        with(session) {
            val last = lastSimTelemetryEmitAtMs
            if (last > 0L && (nowMs - last) in 0L until SimStatId.MIN_TELEMETRY_INTERVAL_MS) {
                return false
            }
            lastSimTelemetryEmitAtMs = nowMs
            val c = circuit
            val rtt = c?.lastPingRttMs?.takeIf { it >= 0L }
            val loss = c?.telemetrySnapshot()?.windowPacketLossRatio ?: 0f
            val prev = _simTelemetry.value
            _simTelemetry.value = SimTelemetry(
                simFps = stats[SimStatId.SIM_FPS] ?: prev.simFps,
                timeDilation = stats[SimStatId.TIME_DILATION]?.coerceIn(0f, 1f) ?: prev.timeDilation,
                physicsFps = stats[SimStatId.PHYSICS_FPS] ?: prev.physicsFps,
                pingRttMs = rtt ?: prev.pingRttMs,
                packetLossRatio = loss,
                activeAgents = stats[SimStatId.AGENTS]?.toInt() ?: prev.activeAgents,
                activeScripts = stats[SimStatId.ACTIVE_SCRIPTS]?.toInt() ?: prev.activeScripts,
                updatedAtMs = nowMs,
                frameTimeMs = stats[SimStatId.FRAME_MS] ?: prev.frameTimeMs,
                netTimeMs = stats[SimStatId.NET_TIME] ?: prev.netTimeMs,
                physicsTimeMs = stats[SimStatId.PHYSICS_TIME] ?: prev.physicsTimeMs,
                scriptsTimeMs = stats[SimStatId.SCRIPTS_TIME] ?: prev.scriptsTimeMs,
                agentTimeMs = stats[SimStatId.AGENT_TIME] ?: prev.agentTimeMs,
                imageTimeMs = stats[SimStatId.IMAGE_TIME] ?: prev.imageTimeMs,
                simObjects = stats[SimStatId.SIM_OBJECTS]?.toInt() ?: prev.simObjects,
                activeObjects = stats[SimStatId.SIM_ACTIVE_OBJECTS]?.toInt() ?: prev.activeObjects,
                spareTimeMs = stats[SimStatId.SIM_SPARE_MS] ?: prev.spareTimeMs,
                sleepTimeMs = stats[SimStatId.SIM_SLEEP_MS] ?: prev.sleepTimeMs,
                scriptIps = stats[SimStatId.SIM_SCRIPT_IPS] ?: prev.scriptIps,
                inPps = stats[SimStatId.SIM_IN_PPS] ?: prev.inPps,
                outPps = stats[SimStatId.SIM_OUT_PPS] ?: prev.outPps,
            )
            return true
        }
    }

    /**
     * Switch the session's active grid capability namespace to [grid], clearing any stale
     * capability URLs, seed URLs, `SimulatorFeatures`, and voice grid state from a prior grid.
     */
    fun setActiveGrid(grid: Grid) {
        with(session) {
            val previousGridKey = currentGridKey.trim().lowercase()
                .ifEmpty { capabilitySeparator.activeGridKey().trim().lowercase() }
            val targetGridKey = grid.key.trim().lowercase()
            cancelActiveCapsJob()
            cancelVoiceRegionEntryJob()
            cancelGestureFetchJobs()
            currentSeedCapability = ""
            seedCapabilityConsumed = false
            if (_state.value == ConnectionState.DISCONNECTED) {
                resetSessionState()
            } else {
                resetEnvironmentState()
                _viewerTime.value = null
                cancelProfileWaits()
                if (previousGridKey != targetGridKey) {
                    clearRecentPeople()
                }
            }
            val profile = capabilitySeparator.switchGrid(grid, resetTargetSessionCaps = true)
            _capabilities.value = emptyMap()
            _gridCapabilityProfile.value = profile
            resetVoiceForGrid(grid.key)
        }
    }

    fun resetVoiceForGrid(newGridKey: String) {
        with(session) {
            val previousGridKey = voice.gridKey?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
            val targetGridKey = newGridKey.trim().lowercase().takeIf { it.isNotEmpty() }
            voice.resetForGridSwitch(newGridKey)
            if (previousGridKey != null && previousGridKey != targetGridKey) {
                pendingOutgoingVoiceCall = null
                _activeVoiceChannelLabel.value = null
                _activeMultiagentCall.value = null
            }
        }
    }

    /** Replaces the voice-processing settings (per-account preference; the shell persists them). */
    fun updateVoiceProcessingSettings(settings: app.linkpoint.core.voice.VoiceProcessingSettings) {
        with(session) {
            _voiceProcessingSettings.value = settings
            voice.applyVoiceProcessing(settings)
        }
    }

    /**
     * Initiate a multiagent voice call for a group or direct IM session by posting `"call"` to
     * `ChatSessionRequest`, returning a typed [app.linkpoint.core.voice.VoiceActionResult].
     */
    suspend fun startVoiceCallResult(
        sessionId: UUID,
        label: String,
        isGroupCall: Boolean = true,
        targetAgentId: UUID? = null,
    ): app.linkpoint.core.voice.VoiceActionResult {
        with(session) {
            val capUrl = _capabilities.value["ChatSessionRequest"]
                ?: return app.linkpoint.core.voice.VoiceActionResult.Failure(
                    app.linkpoint.core.voice.VoiceFailure.MissingCapability("ChatSessionRequest"),
                )
            val cleanLabel = label.trim().ifEmpty { "Voice Call" }
            pendingOutgoingVoiceCall = PendingOutgoingVoiceCall(sessionId, cleanLabel, isGroupCall)
            val params = if (!isGroupCall && targetAgentId != null) listOf(targetAgentId) else null
            val res = postChatSessionRequest(capUrl, "call", sessionId, params)
            if (!res.ok) {
                if (pendingOutgoingVoiceCall?.sessionId == sessionId) pendingOutgoingVoiceCall = null
                return app.linkpoint.core.voice.VoiceActionResult.Failure(res.toSignalingFailure())
            }
            val channelInfo = res.voiceChannelInfo
            if (channelInfo != null) {
                pendingOutgoingVoiceCall = null
                return joinMultiagentCallResult(
                    app.linkpoint.core.voice.ActiveVoiceCall(
                        sessionId = sessionId,
                        label = cleanLabel,
                        channelInfo = channelInfo,
                        isGroupCall = isGroupCall,
                    ),
                )
            }
            return app.linkpoint.core.voice.VoiceActionResult.Success
        }
    }

    /**
     * Initiate a multiagent voice call for a group or direct IM session by posting `"call"` to
     * `ChatSessionRequest`. Joins immediately if `voice_channel_info` is returned synchronously;
     * otherwise awaits `ChatterBoxSessionStartReply` carrying `voice_channel_info`.
     */
    suspend fun startVoiceCall(
        sessionId: UUID,
        label: String,
        isGroupCall: Boolean = true,
        targetAgentId: UUID? = null,
    ): Boolean = with(session) {
        startVoiceCallResult(sessionId, label, isGroupCall, targetAgentId).isSuccess
    }

    /** Accept a pending incoming voice call invitation with typed failure reporting. */
    suspend fun acceptVoiceCallResult(
        call: app.linkpoint.core.voice.IncomingVoiceCall? = session.voice.incomingCall.value,
    ): app.linkpoint.core.voice.VoiceActionResult {
        with(session) {
            val target = call ?: return app.linkpoint.core.voice.VoiceActionResult.Failure(
                app.linkpoint.core.voice.VoiceFailure.NoActiveSession("No incoming voice call to accept"),
            )
            if (voice.incomingCall.value?.sessionId == target.sessionId) {
                voice.clearIncomingCall()
            }
            var channelInfo = target.channelInfo
            val capUrl = _capabilities.value["ChatSessionRequest"]
            var signalingFailure: app.linkpoint.core.voice.VoiceFailure.SignalingError? = null
            if (capUrl != null) {
                val res = postChatSessionRequest(capUrl, "accept invitation", target.sessionId)
                if (!res.ok) {
                    signalingFailure = res.toSignalingFailure()
                }
                res.voiceChannelInfo?.let { channelInfo = it }
                if (channelInfo == null && res.body != null) {
                    val creds = res.body["voice_credentials"].asLlsdMap() ?: res.body["voice_info"].asLlsdMap()
                    val uri = (creds?.get("channel_uri") ?: res.body["channel_uri"])?.toString().orEmpty().trim()
                    val cred = (creds?.get("channel_credentials") ?: res.body["channel_credentials"])?.toString().orEmpty()
                    if (uri.isNotEmpty() && cred.isNotEmpty()) {
                        channelInfo = app.linkpoint.core.voice.VoiceChannelInfo(channel = uri, credentials = cred)
                    }
                }
            }
            val resolvedChannel = channelInfo ?: return app.linkpoint.core.voice.VoiceActionResult.Failure(
                when {
                    signalingFailure != null -> signalingFailure

                    capUrl == null -> app.linkpoint.core.voice.VoiceFailure.MissingCapability("ChatSessionRequest")

                    else -> app.linkpoint.core.voice.VoiceFailure.SignalingError(
                        detail = "Voice call invitation did not include channel credentials",
                    )
                },
            )
            return joinMultiagentCallResult(
                app.linkpoint.core.voice.ActiveVoiceCall(
                    sessionId = target.sessionId,
                    label = target.label,
                    channelInfo = resolvedChannel,
                    isGroupCall = target.isGroupCall,
                ),
            )
        }
    }

    /** Decline a pending incoming voice call invitation with typed failure reporting. */
    suspend fun declineVoiceCallResult(
        call: app.linkpoint.core.voice.IncomingVoiceCall? = session.voice.incomingCall.value,
    ): app.linkpoint.core.voice.VoiceActionResult {
        with(session) {
            val target = call ?: return app.linkpoint.core.voice.VoiceActionResult.Failure(
                app.linkpoint.core.voice.VoiceFailure.NoActiveSession("No incoming voice call to decline"),
            )
            if (voice.incomingCall.value?.sessionId == target.sessionId) {
                voice.rejectIncomingCall(target.callId)
            }
            val capUrl = _capabilities.value["ChatSessionRequest"]
                ?: return app.linkpoint.core.voice.VoiceActionResult.Failure(
                    app.linkpoint.core.voice.VoiceFailure.MissingCapability("ChatSessionRequest"),
                )
            val res = postChatSessionRequest(capUrl, "decline invitation", target.sessionId)
            return if (res.ok) {
                app.linkpoint.core.voice.VoiceActionResult.Success
            } else {
                app.linkpoint.core.voice.VoiceActionResult.Failure(res.toSignalingFailure())
            }
        }
    }

    /** Switch to Nearby Spatial voice with typed failure reporting. */
    suspend fun switchToSpatialVoiceResult(): app.linkpoint.core.voice.VoiceActionResult {
        with(session) {
            _activeVoiceChannelLabel.value = null
            return try {
                voice.joinLocal()
                app.linkpoint.core.voice.VoiceActionResult.Success
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val failure = when (e) {
                    is app.linkpoint.core.voice.VoiceException ->
                        e.failure
                            ?: app.linkpoint.core.voice.VoiceFailure.SignalingError(
                                httpCode = e.httpStatus,
                                detail = e.message?.takeIf { it.isNotBlank() },
                            )

                    else -> app.linkpoint.core.voice.VoiceFailure.SignalingError(
                        detail = e.message?.takeIf { it.isNotBlank() },
                    )
                }
                if (voice.failure.value.isNullOrBlank()) {
                    voice.reportFailure(failure.toStatusMessage())
                }
                app.linkpoint.core.voice.VoiceActionResult.Failure(failure)
            }
        }
    }

    /** Switch back to the active/recent multiagent call with typed failure reporting. */
    suspend fun switchToActiveCallResult(): app.linkpoint.core.voice.VoiceActionResult {
        with(session) {
            val call = _activeMultiagentCall.value ?: run {
                val failure = app.linkpoint.core.voice.VoiceFailure.NoActiveSession("No active voice call to switch to")
                voice.reportFailure(failure.toStatusMessage())
                return app.linkpoint.core.voice.VoiceActionResult.Failure(failure)
            }
            return joinMultiagentCallResult(call)
        }
    }

    /** Leave the current voice channel and clear active multiagent call state. */
    suspend fun leaveVoice() {
        with(session) {
            pendingOutgoingVoiceCall = null
            _activeVoiceChannelLabel.value = null
            _activeMultiagentCall.value = null
            voice.leave()
        }
    }

    /** Leave the current voice channel with typed failure reporting. */
    suspend fun leaveVoiceResult(): app.linkpoint.core.voice.VoiceActionResult = with(session) {
        try {
            leaveVoice()
            app.linkpoint.core.voice.VoiceActionResult.Success
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val failure = app.linkpoint.core.voice.VoiceFailure.SignalingError(
                detail = e.message?.takeIf { it.isNotBlank() },
            )
            if (voice.failure.value.isNullOrBlank()) {
                voice.reportFailure(failure.toStatusMessage())
            }
            app.linkpoint.core.voice.VoiceActionResult.Failure(failure)
        }
    }

    suspend fun joinMultiagentCallResult(
        call: app.linkpoint.core.voice.ActiveVoiceCall,
    ): app.linkpoint.core.voice.VoiceActionResult {
        with(session) {
            _activeMultiagentCall.value = call
            _activeVoiceChannelLabel.value = call.label
            return try {
                voice.joinMultiagent(call.channelInfo.channel, call.channelInfo.credentials)
                app.linkpoint.core.voice.VoiceActionResult.Success
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _activeVoiceChannelLabel.value = null
                val failure = when (e) {
                    is app.linkpoint.core.voice.VoiceException ->
                        e.failure
                            ?: app.linkpoint.core.voice.VoiceFailure.SignalingError(
                                httpCode = e.httpStatus,
                                detail = e.message?.takeIf { it.isNotBlank() },
                            )

                    else -> app.linkpoint.core.voice.VoiceFailure.SignalingError(
                        detail = e.message?.takeIf { it.isNotBlank() },
                    )
                }
                if (voice.failure.value.isNullOrBlank()) {
                    voice.reportFailure(failure.toStatusMessage())
                }
                app.linkpoint.core.voice.VoiceActionResult.Failure(failure)
            }
        }
    }

    /** Build the spatial voice moderation eligibility context from current parcel, region, and group powers. */
    fun voiceModerationContext(): app.linkpoint.core.voice.VoiceModeration.Context? {
        with(session) {
            val me = selfId ?: return null
            val p = _parcel.value
            val parcelView = p?.let {
                app.linkpoint.core.voice.VoiceModeration.ParcelView.fromFlags(
                    localId = it.localId,
                    parcelFlags = it.parcelFlags.toInt(),
                    ownerId = it.ownerId,
                    groupId = it.groupId,
                    isGroupOwned = it.isGroupOwned,
                )
            }
            val reg = _region.value
            return app.linkpoint.core.voice.VoiceModeration.Context(
                regionWebRtcEnabled = voice.availability.value is app.linkpoint.core.voice.VoiceAvailability.WebRtc,
                isSpatialChannel = voice.isSpatialChannel.value,
                voiceConnected = voice.state.value == app.linkpoint.core.voice.VoiceSessionState.CONNECTED,
                parcel = parcelView,
                isGodlike = false,
                isEstateManager = reg?.isEstateManager == true,
                regionOwnerId = reg?.simOwner,
                localAgentId = me,
                hasGroupPower = { groupId, power ->
                    _groups.value.any { it.id == groupId && (it.powers and power) != 0L }
                },
            )
        }
    }

    fun clearMediaFrameQueue() {
        with(session) {
            synchronized(mediaFrameQueueLock) {
                mediaFrameQueue.clear()
                mediaFrameQueueBytes = 0L
            }
        }
    }

    /**
     * Hand a decoded frame to the render thread (design §6, Phase 5): the
     * decoder calls this on any thread; the world drains the queue once per
     * frame and uploads the dirty rect into the media texture. Returns false
     * (frame dropped) when there is no impl for the face, the frame is
     * invalid, the frame alone exceeds the tier RGBA byte budget, or the impl
     * is not loading or playing.
     */
    fun submitMediaFrame(objectId: UUID, faceIndex: Int, frame: MediaFrame): Boolean {
        with(session) {
            if (!frame.isValid) return false
            val frameBytes = frame.rgba.size.toLong()
            if (frameBytes > effectiveMaxMediaFrameQueueBytes) return false
            val key = objectId to faceIndex
            var accepted = false
            val _ = mediaImpls.computeIfPresent(key) { _, impl ->
                if (impl.state == ObjectMediaPlayback.MediaPlaybackState.LOADING ||
                    impl.state == ObjectMediaPlayback.MediaPlaybackState.PLAYING
                ) {
                    accepted = true
                    ObjectMediaPlayback.onFrameArrived(impl)
                } else {
                    impl
                }
            }
            if (!accepted) return false
            synchronized(mediaFrameQueueLock) {
                val currentBudget = effectiveMaxMediaFrameQueueBytes
                if (frameBytes > currentBudget) return false
                while (mediaFrameQueue.size >= MAX_MEDIA_FRAMES_QUEUED ||
                    (mediaFrameQueue.isNotEmpty() && mediaFrameQueueBytes + frameBytes > currentBudget)
                ) {
                    val dropped = mediaFrameQueue.removeFirst()
                    mediaFrameQueueBytes = (mediaFrameQueueBytes - dropped.frame.rgba.size.toLong()).coerceAtLeast(0L)
                }
                mediaFrameQueue.addLast(MediaFrameEvent(objectId, faceIndex, frame))
                mediaFrameQueueBytes += frameBytes
            }
            return true
        }
    }

    /** Drain the queued media frames (render thread, once per frame). */
    fun drainMediaFrames(): List<MediaFrameEvent> = with(session) {
        synchronized(mediaFrameQueueLock) {
            if (mediaFrameQueue.isEmpty()) return emptyList()
            val out = ArrayList<MediaFrameEvent>(mediaFrameQueue.size)
            while (mediaFrameQueue.isNotEmpty()) {
                val _ = out.add(mediaFrameQueue.removeFirst())
            }
            mediaFrameQueueBytes = 0L
            out
        }
    }

    /** The world reports a media texture (re)created, so the impl stops asking for one. */
    fun markMediaTextureCreated(objectId: UUID, faceIndex: Int) {
        with(session) {
            val key = objectId to faceIndex
            mediaImpls.computeIfPresent(key) { _, impl -> ObjectMediaPlayback.onTextureCreated(impl) }
        }
    }

    fun seekObjectMedia(objectId: UUID, faceIndex: Int, time: Float) {
        with(session) {
            val key = objectId to faceIndex
            val _ = mediaImpls.computeIfPresent(key) { _, impl -> ObjectMediaPlayback.seek(impl, time) }
        }
    }

    /**
     * Focus a single object media face (`(objectId, faceIndex)`), clearing focus on any other
     * previously focused impl in [mediaImpls]. If a [MediaEntry] exists on the object without a
     * [MediaImplState] yet, creates and focuses the impl. When the focused impl is `IDLE` or
     * `STOPPED` and has a non-blank effective URL, starts loading it locally without posting to
     * `ObjectMediaNavigate`.
     */
    fun focusObjectMedia(objectId: UUID, faceIndex: Int) {
        with(session) {
            val targetKey = objectId to faceIndex
            for (key in mediaImpls.keys) {
                if (key != targetKey) {
                    val _ = mediaImpls.computeIfPresent(key) { _, impl ->
                        if (impl.focused) ObjectMediaPlayback.unfocus(impl) else impl
                    }
                }
            }
            val _ = mediaImpls.compute(targetKey) { _, previous ->
                val obj = scene.findByFullId(objectId)
                val entry = obj?.mediaEntries?.getOrNull(faceIndex)
                if (previous != null) {
                    ObjectMediaPlayback.focusAndLoad(previous, entry)
                } else {
                    if (obj == null || entry == null) return@compute null
                    val mediaTextureId = obj.mediaTextureIds.getOrNull(faceIndex)
                        ?.takeIf { it != FaceAppearance.NULL_ID }
                        ?: UUID.randomUUID()
                    val maxMediaDim = RenderTierPolicy.forTier(deviceTier).maxMediaTextureDimension
                    ObjectMediaPlayback.focusAndLoad(
                        ObjectMediaPlayback.newImpl(
                            objectId = objectId,
                            faceIndex = faceIndex,
                            mediaTextureId = mediaTextureId,
                            entry = entry,
                            maxTextureDimension = maxMediaDim,
                        ),
                        entry,
                    )
                }
            }
        }
    }

    /**
     * Resolve `(isOwner, isGroupMember)` for [obj] relative to the local resident.
     *
     * When [assumeWornHudOwner] is true (worn HUD attachments), treats the local wearer as owner
     * unless cached [ObjectPropertiesInfo] or [SimObject.ownerId] explicitly reports another owner.
     */
    fun mediaActorRelationFor(
        obj: SimObject,
        fullId: UUID? = obj.fullId,
        assumeWornHudOwner: Boolean = false,
    ): Pair<Boolean, Boolean> {
        with(session) {
            val props = objectPropertiesFor(obj.localId, fullId)
            val selfId = this.selfId
            val ownerId = (props?.ownerId ?: obj.ownerId)?.takeIf { it != ObjectMedia.NULL_ID }
            val isOwner = when {
                ownerId != null -> selfId != null && selfId == ownerId
                assumeWornHudOwner -> true
                else -> false
            }
            val groupId = props?.groupId?.takeIf { it != ObjectMedia.NULL_ID }
            val isGroupMember = groupId != null && _groups.value.any { it.id == groupId }
            return isOwner to isGroupMember
        }
    }

    /** Clear first-click focus on all active object media impls. */
    fun clearObjectMediaFocus() {
        with(session) {
            for (key in mediaImpls.keys) {
                val _ = mediaImpls.computeIfPresent(key) { _, impl ->
                    if (impl.focused) ObjectMediaPlayback.unfocus(impl) else impl
                }
            }
        }
    }

    fun updateMediaImpl(objectId: UUID, faceIndex: Int, f: (MediaImplState) -> MediaImplState) {
        with(session) {
            val key = objectId to faceIndex
            val _ = mediaImpls.computeIfPresent(key) { _, impl -> f(impl) }
        }
    }

    /**
     * Navigate one media face to [url] (design §6, Phase 5): the impl loads
     * the URL; the plugin is resolved from [contentType] when the HEAD probe
     * has already run (null while undiscovered). The ObjectMediaNavigate cap
     * is NOT posted here — it is posted when the plugin reports a location
     * change ([onMediaLocationChanged]), which is when the viewer posts it.
     */
    fun navigateObjectMedia(objectId: UUID, faceIndex: Int, url: String, contentType: String? = null) {
        with(session) {
            val key = objectId to faceIndex
            val plugin = ObjectMediaPlayback.resolvePlugin(url, contentType)
            mediaImpls.computeIfPresent(key) { _, impl -> ObjectMediaPlayback.navigateTo(impl, url, plugin) }
        }
    }

    /**
     * The plugin reports the media navigated to [newUrl] (design §6, Phase 5;
     * the viewer's `mediaNavigated`, llvovolume.cpp:2835): a blocked navigation
     * (whitelist or perms) bounces back — the result carries the URL to
     * navigate back to, or Failed when there is nothing to bounce to. An
     * allowed navigation posts to the ObjectMediaNavigate cap; the server is
     * expected to reply with the (possibly changed) entry, applied via the
     * normal ObjectMedia path. [isOwner]/[isGroupMember] describe the viewer
     * user's relation to the object; the picking UI supplies them (SimObject
     * carries no owner id yet).
     */
    fun onMediaLocationChanged(objectId: UUID, faceIndex: Int, newUrl: String, isOwner: Boolean, isGroupMember: Boolean): MediaNavigateResult {
        with(session) {
            val key = objectId to faceIndex
            val entry = scene.findByFullId(objectId)?.mediaEntries?.getOrNull(faceIndex) ?: return MediaNavigateResult.Failed
            val allowed = ObjectMediaPlayback.isNavigationAllowed(entry, newUrl, isOwner, isGroupMember)
            var result: MediaNavigateResult = MediaNavigateResult.Failed
            mediaImpls.computeIfPresent(key) { _, impl ->
                if (!allowed) {
                    val (next, back) = ObjectMediaPlayback.bounceBack(impl)
                    result = if (back == null) MediaNavigateResult.Failed else MediaNavigateResult.BounceBack(back)
                    next
                } else {
                    result = MediaNavigateResult.Allowed
                    impl.copy(currentUrl = newUrl)
                }
            }
            if (result == MediaNavigateResult.Allowed) {
                val cap = _capabilities.value["ObjectMediaNavigate"]
                if (cap != null) scope.launch { postMediaNavigate(cap, objectId, faceIndex, newUrl) }
            }
            return result
        }
    }

    /** One ObjectMediaNavigate cap POST, applying the returned entry like a fetch. */
    private suspend fun postMediaNavigate(capUrl: String, objectId: UUID, faceIndex: Int, newUrl: String) {
        with(session) {
            try {
                val r = http.post(
                    capUrl,
                    Llsd.toXml(ObjectMediaPlayback.navigatePayload(objectId, faceIndex, newUrl)).toByteArray(),
                    "application/llsd+xml",
                    mapOf("Accept" to "application/llsd+xml"),
                    30_000,
                )
                if (!r.ok) return
                val root = Llsd.parseXml(r.body).asLlsdMap() ?: return
                val (entries, version) = ObjectMedia.parseResponse(root)
                val obj = scene.findByFullId(objectId) ?: return
                val versionRaw = obj.mediaVersion ?: return
                val fetched = version ?: ObjectMedia.parseMediaVersion(versionRaw) ?: return
                var accepted = false
                lastFetchedMediaVersion.compute(objectId) { _, last ->
                    if (ObjectMedia.isNewerVersion(fetched, last)) {
                        accepted = true
                        fetched
                    } else {
                        last
                    }
                }
                if (!accepted) return
                scene.applyObjectMedia(objectId, entries, versionRaw)
                startObjectMedia(objectId, entries)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) { /* a failed navigate keeps the current entry */ }
        }
    }

    /**
     * Start the impls for one object's freshly applied entries (design §6,
     * Phase 5; the viewer's `updateMediaImpl` sync): faces with media get or
     * keep an impl and navigate when the arrival rule says so; faces whose
     * entry went empty lose their impl. Impls for objects that left the
     * region are pruned.
     */
    fun startObjectMedia(fullId: UUID, entries: List<MediaEntry?>) {
        with(session) {
            val obj = scene.findByFullId(fullId) ?: return
            val autoPlay = parcelMediaAutoPlayEnabled()
            val tentative = tentativeAutoPlay()
            val maxMediaDim = RenderTierPolicy.forTier(deviceTier).maxMediaTextureDimension
            entries.forEachIndexed { faceIndex, entry ->
                val key = fullId to faceIndex
                if (entry == null) {
                    mediaImpls.remove(key)
                    return@forEachIndexed
                }
                val mediaTextureId = obj.mediaTextureIds.getOrNull(faceIndex) ?: return@forEachIndexed
                val _ = mediaImpls.compute(key) { _, previous ->
                    val base = previous ?: ObjectMediaPlayback.newImpl(
                        objectId = fullId,
                        faceIndex = faceIndex,
                        mediaTextureId = mediaTextureId,
                        entry = entry,
                        maxTextureDimension = maxMediaDim,
                    )
                    ObjectMediaPlayback.onEntryArrived(
                        state = base,
                        entry = entry,
                        wasLoaded = previous != null,
                        updateFromSelf = false,
                        parcelMediaAutoPlayEnabled = autoPlay,
                        tentativeAutoPlay = tentative,
                        maxTextureDimension = maxMediaDim,
                    )
                }
            }
            pruneMediaImpls()
        }
    }

    /**
     * Author or remove Shared Media (MoaP) on [faceIndices] of [localId] via the
     * `ObjectMedia` `UPDATE` capability.
     *
     * Preserves untouched faces on the same object, updates `FaceAppearance.hasMedia`
     * (`TEM_MEDIA_MASK`) via [updateObjectTextureEntry] (rolling back on HTTP failure),
     * POSTs `{verb: "UPDATE", object_id, object_media_data}` as LLSD XML, and applies the
     * simulator response to [SceneStore.applyObjectMedia] and [startObjectMedia].
     */
    suspend fun updateObjectMedia(
        localId: Long,
        faceIndices: List<Int>,
        entry: MediaEntry?,
    ): Result<List<MediaEntry?>> {
        with(session) {
            if (_state.value != ConnectionState.CONNECTED || circuit == null) {
                return Result.failure(IllegalStateException("Not connected"))
            }
            val capUrl = _capabilities.value["ObjectMedia"]?.takeIf { it.isNotBlank() }
                ?: return Result.failure(IllegalStateException("ObjectMedia capability unavailable"))
            val obj = scene.get(localId)
                ?: return Result.failure(IllegalArgumentException("Object $localId not found in scene"))
            val fullId = obj.fullId
                ?: return Result.failure(IllegalStateException("Object UUID unavailable"))
            if (faceIndices.isEmpty() || faceIndices.any { it < 0 }) {
                return Result.failure(IllegalArgumentException("Invalid target face indices"))
            }
            if (entry != null && !ObjectMediaPlayback.isValidEntrySize(entry.widthPx, entry.heightPx)) {
                return Result.failure(
                    IllegalArgumentException(
                        "Media size ${entry.widthPx}x${entry.heightPx} exceeds 0..${ObjectMediaPlayback.MAX_TEXTURE_SIZE}",
                    ),
                )
            }

            val resolvedFaces = obj.resolvedFaceCount().coerceAtLeast(1)
            val totalFaces = maxOf(resolvedFaces, obj.mediaEntries.size, faceIndices.max() + 1)
            val targetSet = faceIndices.toSet()
            val updatedEntries = List(totalFaces) { idx ->
                if (idx in targetSet) entry else obj.mediaEntries.getOrNull(idx)
            }

            val previousTe = obj.textures ?: TextureEntry(
                FaceAppearance(Llsd.NIL_UUID, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                emptyMap(),
            )
            val hasMediaFlag = entry != null
            val targetingAllFaces = targetSet.size >= resolvedFaces && (0 until resolvedFaces).all { it in targetSet }
            var updatedTe = if (targetingAllFaces) {
                previousTe.copyWithDefault(previousTe.default.copy(hasMedia = hasMediaFlag))
            } else {
                previousTe
            }
            for (idx in targetSet) {
                val currentFace = updatedTe.face(idx)
                updatedTe = updatedTe.withFace(idx, currentFace.copy(hasMedia = hasMediaFlag))
            }

            try {
                updateObjectTextureEntry(localId, updatedTe)
                val response = http.post(
                    capUrl,
                    Llsd.toXml(ObjectMedia.updatePayload(fullId, updatedEntries)).toByteArray(),
                    "application/llsd+xml",
                    mapOf("Accept" to "application/llsd+xml"),
                    30_000,
                )
                if (!response.ok) {
                    throw java.io.IOException("ObjectMedia UPDATE answered HTTP ${response.status}")
                }
                val parsedBody = runCatching { Llsd.parseXml(response.body) }.getOrNull()
                val responseMap = parsedBody.asLlsdMap()
                val finalEntries: List<MediaEntry?>
                val finalVersionRaw: String
                val parsedVersion: app.linkpoint.core.scene.MediaVersion?
                if (responseMap != null) {
                    val (respEntries, respVersion) = ObjectMedia.parseResponse(responseMap)
                    finalEntries = if (respEntries.isNotEmpty()) respEntries else updatedEntries
                    finalVersionRaw = (responseMap["media_version"] as? String) ?: obj.mediaVersion.orEmpty()
                    parsedVersion = respVersion ?: ObjectMedia.parseMediaVersion(finalVersionRaw)
                } else if (parsedBody is String) {
                    finalEntries = updatedEntries
                    finalVersionRaw = parsedBody
                    parsedVersion = ObjectMedia.parseMediaVersion(parsedBody)
                } else {
                    finalEntries = updatedEntries
                    finalVersionRaw = obj.mediaVersion.orEmpty()
                    parsedVersion = ObjectMedia.parseMediaVersion(finalVersionRaw)
                }
                if (parsedVersion != null) {
                    val _ = lastFetchedMediaVersion.compute(fullId) { _, last ->
                        if (ObjectMedia.isNewerVersion(parsedVersion, last)) parsedVersion else last
                    }
                }
                scene.applyObjectMedia(fullId, finalEntries, finalVersionRaw)
                startObjectMedia(fullId, finalEntries)
                return Result.success(finalEntries)
            } catch (e: CancellationException) {
                if (_state.value == ConnectionState.CONNECTED && circuit != null) {
                    val _ = runCatching { updateObjectTextureEntry(localId, previousTe) }
                }
                throw e
            } catch (e: Exception) {
                if (_state.value == ConnectionState.CONNECTED && circuit != null) {
                    val _ = runCatching { updateObjectTextureEntry(localId, previousTe) }
                }
                return Result.failure(e)
            }
        }
    }

    /** Drop impls for objects that left the region (the viewer's cleanUpMediaImpls). */
    private fun pruneMediaImpls() {
        with(session) {
            if (mediaImpls.isEmpty()) return
            mediaImpls.keys.removeAll { (id, _) -> scene.findByFullId(id) == null }
        }
    }

    /** Drop impls for specific killed objects in O(k) without scanning the scene. */
    private fun pruneKilledMediaImpls(killed: Set<UUID>) {
        with(session) {
            if (mediaImpls.isEmpty() || killed.isEmpty()) return
            mediaImpls.keys.removeAll { (id, _) -> id in killed }
        }
    }
}
