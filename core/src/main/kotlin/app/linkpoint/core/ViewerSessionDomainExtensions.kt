package app.linkpoint.core

import app.linkpoint.core.group.GroupLandAccountingController
import app.linkpoint.core.inventory.DirectDeliverySessionDelegate
import app.linkpoint.core.land.LandHoldingsController
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.*
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.LureResponseStatus
import app.linkpoint.core.model.ParcelUpdateFlags
import app.linkpoint.core.model.PendingOffer
import app.linkpoint.core.model.ResolvedLure
import app.linkpoint.core.model.ScriptDialog
import app.linkpoint.core.model.ScriptDialogHistoryEntry
import app.linkpoint.core.model.ScriptDialogHistoryOutcome
import app.linkpoint.core.model.ScriptDialogMacroReplayState
import app.linkpoint.core.model.ScriptDialogMacroStep
import app.linkpoint.core.model.ScriptDialogRecordingState
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.net.*
import app.linkpoint.core.net.AgentState
import app.linkpoint.core.net.Messages
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.ActiveGesture
import app.linkpoint.core.tools.ParsedLandmarkAsset
import app.linkpoint.core.tools.PresenceStatus
import kotlinx.coroutines.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.PriorityQueue
import java.util.UUID

internal fun ViewerSession.recordResolvedLure(lure: PendingOffer.Lure, status: LureResponseStatus) {
    val entry = ResolvedLure(
        lure = lure,
        status = status,
        resolvedAtMs = clock(),
    )
    _resolvedLures.update { existing ->
        val updated = existing.filterNot { it.id == lure.id } + entry
        if (updated.size > ViewerSession.MAX_RESOLVED_LURES) {
            updated.takeLast(ViewerSession.MAX_RESOLVED_LURES)
        } else {
            updated
        }
    }
}

internal fun ViewerSession.recordDialogHistory(
    dialog: ScriptDialog,
    outcome: ScriptDialogHistoryOutcome,
    selectedResponse: String? = null,
) {
    _dialogHistory.value = dialogHistoryBuffer.record(
        referenceId = scriptDialogRefId(dialog),
        dialog = dialog,
        outcome = outcome,
        archivedAtMs = clock(),
        selectedResponse = selectedResponse,
    )
}

internal fun ViewerSession.cancelScriptDialogMacroTimeout() {
    synchronized(scriptDialogMacroTimeoutLock) {
        scriptDialogMacroTimeoutJob?.cancel()
        scriptDialogMacroTimeoutJob = null
    }
}

internal fun ViewerSession.clearDialogHistoryAndMacros(fromDisconnect: Boolean = false) {
    cancelScriptDialogMacroTimeout()
    _dialogHistory.value = dialogHistoryBuffer.clear()
    if (fromDisconnect) {
        _scriptDialogMacroReplay.value = scriptDialogMacroEngine.onDisconnected()
        _scriptDialogRecording.value = scriptDialogMacroEngine.currentRecording()
    } else {
        scriptDialogMacroEngine.resetAll()
        _scriptDialogRecording.value = ScriptDialogRecordingState.Idle
        _scriptDialogMacroReplay.value = ScriptDialogMacroReplayState.Idle
    }
}

internal fun ViewerSession.handleScriptDialogMacroIncoming(dialog: ScriptDialog) {
    val isConnected = _state.value == ConnectionState.CONNECTED && circuit != null
    val muted = isMuted(dialog.objectId, dialog.objectName) || isMuted(dialog.ownerId, dialog.ownerName)
    val dispatch = scriptDialogMacroEngine.onIncomingDialog(
        dialog = dialog,
        isConnected = isConnected,
        isMuted = muted,
    )
    executeScriptDialogMacroDispatch(dispatch)
}

internal fun ViewerSession.executeScriptDialogMacroDispatch(dispatch: ScriptDialogMacroEngine.ReplayDispatch) {
    when (dispatch) {
        ScriptDialogMacroEngine.ReplayDispatch.None -> Unit

        is ScriptDialogMacroEngine.ReplayDispatch.Halted -> {
            cancelScriptDialogMacroTimeout()
            _scriptDialogMacroReplay.value = dispatch.state
        }

        is ScriptDialogMacroEngine.ReplayDispatch.SendButton -> {
            cancelScriptDialogMacroTimeout()
            val sent = runCatching {
                answerDialogImpl(dispatch.dialog, dispatch.wireIndex, recordInMacro = false)
            }.getOrDefault(false)
            val next = scriptDialogMacroEngine.onStepDispatched(dispatch.stepIndex, sent)
            _scriptDialogMacroReplay.value = next
            scheduleScriptDialogMacroTimeoutIfWaiting(next)
        }

        is ScriptDialogMacroEngine.ReplayDispatch.SendText -> {
            cancelScriptDialogMacroTimeout()
            val sent = runCatching {
                answerDialogTextImpl(dispatch.dialog, dispatch.text, recordInMacro = false)
            }.getOrDefault(false)
            val next = scriptDialogMacroEngine.onStepDispatched(dispatch.stepIndex, sent)
            _scriptDialogMacroReplay.value = next
            scheduleScriptDialogMacroTimeoutIfWaiting(next)
        }
    }
}

private fun ViewerSession.scheduleScriptDialogMacroTimeoutIfWaiting(state: ScriptDialogMacroReplayState) {
    val running = state as? ScriptDialogMacroReplayState.Running
    if (running == null || !running.waitingForNextDialog) {
        cancelScriptDialogMacroTimeout()
        return
    }
    val expectedStep = running.currentStepIndex
    synchronized(scriptDialogMacroTimeoutLock) {
        scriptDialogMacroTimeoutJob?.cancel()
        scriptDialogMacroTimeoutJob = scope.launch {
            delay(ScriptDialogMacroEngine.STEP_TIMEOUT_MS)
            val timedOut = scriptDialogMacroEngine.onStepTimeout(expectedStep)
            _scriptDialogMacroReplay.value = timedOut
        }
    }
}

internal fun ViewerSession.reopenDialogFromHistoryInternal(entry: ScriptDialogHistoryEntry): Boolean {
    if (isMuted(entry.objectId, entry.objectName) || isMuted(entry.ownerId, entry.ownerName)) {
        return false
    }
    val reopened = entry.toScriptDialog(reopenedFromHistory = true)
    val refId = entry.referenceId
    _dialogs.update { queue ->
        val withoutDuplicate = queue.filterNot { scriptDialogRefId(it) == refId }
        listOf(reopened) + withoutDuplicate
    }
    return true
}

internal fun ViewerSession.startScriptDialogMacroRecordingInternal(dialog: ScriptDialog) {
    cancelScriptDialogMacroTimeout()
    _scriptDialogRecording.value = scriptDialogMacroEngine.startRecording(dialog)
    _scriptDialogMacroReplay.value = scriptDialogMacroEngine.currentReplay()
}

internal fun ViewerSession.cancelScriptDialogMacroRecordingInternal() {
    _scriptDialogRecording.value = scriptDialogMacroEngine.cancelRecording()
}

internal fun ViewerSession.finishScriptDialogMacroRecordingInternal(name: String): ScriptDialogMacroEngine.RecordedMacroDraft? {
    val (draft, nextState) = scriptDialogMacroEngine.finishRecording(name)
    _scriptDialogRecording.value = nextState
    return draft
}

internal fun ViewerSession.startScriptDialogMacroReplayInternal(
    macroName: String,
    steps: List<ScriptDialogMacroStep>,
    activeDialog: ScriptDialog,
) {
    val isConnected = _state.value == ConnectionState.CONNECTED && circuit != null
    val muted = isMuted(activeDialog.objectId, activeDialog.objectName) ||
        isMuted(activeDialog.ownerId, activeDialog.ownerName)
    val dispatch = scriptDialogMacroEngine.startReplay(
        macroName = macroName,
        steps = steps,
        activeDialog = activeDialog,
        isConnected = isConnected,
        isMuted = muted,
    )
    _scriptDialogRecording.value = scriptDialogMacroEngine.currentRecording()
    executeScriptDialogMacroDispatch(dispatch)
}

internal fun ViewerSession.cancelScriptDialogMacroReplayInternal() {
    cancelScriptDialogMacroTimeout()
    _scriptDialogMacroReplay.value = scriptDialogMacroEngine.cancelReplay()
}

internal fun ViewerSession.clearScriptDialogMacroReplayStatusInternal() {
    _scriptDialogMacroReplay.value = scriptDialogMacroEngine.clearReplayStatus()
}

internal fun ViewerSession.updateTypingAgentStateLocked(typing: Boolean) {
    agentStateFlags = if (typing) {
        agentStateFlags or AgentState.TYPING
    } else {
        agentStateFlags and AgentState.TYPING.inv()
    }
}

/**
 * Tears down outgoing local chat typing state under [outgoingTypingLock], then performs
 * animation tracking and network I/O outside the lock.
 *
 * `ChatType.STOP_TYPING` is transmitted only when [rlva.canSendChat] allows channel `0`;
 * any cleared typing animation is always stopped via [localAnimationTracker] and
 * [Messages.agentAnimations] so the avatar cannot remain stuck in a typing pose under RLVa.
 */
internal fun ViewerSession.stopOutgoingLocalTyping(
    stopIndicator: Boolean = true,
    stopAnimation: Boolean = true,
) {
    var sendStopLocalChat = false
    var typingStateChanged = false
    var animToStop: Pair<UUID, Boolean>? = null
    synchronized(outgoingTypingLock) {
        if (stopIndicator) {
            if (localTypingIndicatorSent) {
                localTypingIndicatorSent = false
                sendStopLocalChat = true
                typingStateChanged = true
            }
            if (typingStateChanged || (agentStateFlags and AgentState.TYPING) != 0) {
                updateTypingAgentStateLocked(false)
                typingStateChanged = true
            }
        }
        if (stopAnimation) {
            activeTypingAnimationId?.let { prevAnim ->
                activeTypingAnimationId = null
                animToStop = prevAnim to false
            }
        }
    }
    animToStop?.let { anim ->
        localAnimationTracker.recordUpdate(anim.first, anim.second)
    }
    val c = circuit ?: return
    if (sendStopLocalChat && rlva.canSendChat(0)) {
        c.send(Messages.chatFromViewer(agentId, sessionId, "", ChatType.STOP_TYPING, 0))
    }
    animToStop?.let { anim ->
        c.send(Messages.agentAnimations(agentId, sessionId, listOf(anim)))
    }
    if (typingStateChanged) {
        sendAgentUpdate()
    }
}

internal fun ViewerSession.recordRlvaRejectedOwnerCommandInternal(
    objectId: UUID,
    objectName: String,
    ownerId: UUID,
    rawMessage: String,
    timestampMs: Long,
) {
    rlva.recordRejectedOwnerCommand(
        objectId = objectId,
        objectName = objectName,
        ownerId = ownerId,
        rawMessage = rawMessage,
        timestampMs = timestampMs,
    )
    _rlvaAuditLog.value = rlva.auditLog()
}

internal fun ViewerSession.queryRlvaDetachBlockReasonInternal(
    itemId: UUID,
    targetId: UUID,
    rawPointName: String,
): SessionNoticeReason? = (
    attachmentRlvaGate.canDetachInventoryItem(
        itemId = itemId,
        targetId = targetId,
        rawPointName = rawPointName,
    ) as? AttachmentRlvaGate.Decision.Blocked
    )?.typedReason

internal fun ViewerSession.queryRlvaDetachBlockReasonInternal(
    item: InventoryItem,
    rawPointName: String,
): SessionNoticeReason? {
    val targetId = _inventory.value.linkTargetId(item)
    return queryRlvaDetachBlockReasonInternal(
        itemId = item.id,
        targetId = targetId,
        rawPointName = rawPointName,
    )
}

internal fun ViewerSession.queryRlvaDetachObjectBlockReasonInternal(
    localId: Long,
    rawPointName: String,
): SessionNoticeReason? = (
    attachmentRlvaGate.canDetachSceneObject(
        localId = localId,
        rawPointName = rawPointName,
    ) as? AttachmentRlvaGate.Decision.Blocked
    )?.typedReason

internal fun ViewerSession.queryRlvaAttachInventoryItemBlockReasonInternal(
    item: InventoryItem,
    attachmentPt: Int,
    add: Boolean,
): SessionNoticeReason? {
    val targetId = _inventory.value.linkTargetId(item)
    return (
        attachmentRlvaGate.canAttachInventoryItem(
            itemId = item.id,
            targetId = targetId,
            intent = AttachmentRlvaGate.AttachIntent.from(
                attachmentPt = attachmentPt,
                add = add,
            ),
        ) as? AttachmentRlvaGate.Decision.Blocked
        )?.typedReason
}

internal fun ViewerSession.updateParcelPropertiesInternal(
    name: String,
    description: String,
    musicUrl: String,
    mediaUrl: String,
    parcelFlags: Long,
    salePrice: Int,
    passPrice: Int,
    passHours: Float,
    updateFlags: Long = ParcelUpdateFlags.GENERAL or ParcelUpdateFlags.OPTIONS_FLAGS,
    userLocation: Vec3,
    userLookAt: Vec3,
    landingType: Int,
    authBuyerId: UUID,
    obscureMusic: Boolean,
    obscureMedia: Boolean,
    mediaId: UUID,
    mediaAutoScale: Boolean,
    mediaType: String,
    mediaDescription: String,
    mediaWidth: Int,
    mediaHeight: Int,
    mediaLoop: Boolean,
    category: Int,
    snapshotId: UUID,
    seeAvatars: Boolean,
    anyAvSounds: Boolean,
    groupAvSounds: Boolean,
): Boolean {
    if (!worldInteractionRlvaGate.requireRlvaLandEditAllowed().isAllowed) return false
    val cur = _parcel.value ?: return false
    if (cur.localId < 0 || !canManageParcel(cur)) return false
    requireConnected()
    val trimmedName = name.trim()
    val trimmedDescription = description.trim()
    val trimmedMusicUrl = musicUrl.trim()
    val trimmedMediaUrl = mediaUrl.trim()
    val normalizedMediaType = mediaType.trim().ifBlank { "none/none" }.take(254)
    val normalizedMediaDescription = mediaDescription.trim().take(254)
    val normalizedMediaWidth = mediaWidth.coerceIn(0, 2048)
    val normalizedMediaHeight = mediaHeight.coerceIn(0, 2048)
    val normalizedCategory = category.coerceIn(0, 255)
    val groupId = cur.groupId ?: Messages.NULL_UUID
    val unsignedParcelFlags = parcelFlags and 0xFFFFFFFFL
    val unsignedUpdateFlags = updateFlags and 0xFFFFFFFFL
    val activeCircuit = circuit!!
    val udpMessage = Messages.parcelPropertiesUpdate(
        agentId = agentId,
        sessionId = sessionId,
        localId = cur.localId,
        updateFlags = unsignedUpdateFlags,
        parcelFlags = unsignedParcelFlags,
        salePrice = salePrice,
        name = trimmedName,
        description = trimmedDescription,
        musicUrl = trimmedMusicUrl,
        mediaUrl = trimmedMediaUrl,
        mediaId = mediaId,
        mediaAutoScale = mediaAutoScale,
        groupId = groupId,
        passPrice = passPrice,
        passHours = passHours,
        landingType = landingType,
        userLocation = userLocation,
        userLookAt = userLookAt,
        authBuyerId = authBuyerId,
        category = normalizedCategory,
        snapshotId = snapshotId,
    )
    val capUrl = _capabilities.value["ParcelPropertiesUpdate"]?.takeIf { it.isNotBlank() }
    if (capUrl != null) {
        fun llsdU32(value: Long): ByteArray = byteArrayOf(
            ((value ushr 24) and 0xFFL).toByte(),
            ((value ushr 16) and 0xFFL).toByte(),
            ((value ushr 8) and 0xFFL).toByte(),
            (value and 0xFFL).toByte(),
        )
        val payload = linkedMapOf<String, Any>(
            "local_id" to cur.localId,
            "flags" to llsdU32(unsignedUpdateFlags),
            "parcel_flags" to llsdU32(unsignedParcelFlags),
            "sale_price" to salePrice,
            "name" to trimmedName.take(63),
            "desc" to trimmedDescription.take(254),
            "music_url" to trimmedMusicUrl.take(254),
            "media_url" to trimmedMediaUrl.take(254),
            "media_id" to mediaId,
            "auto_scale" to mediaAutoScale,
            "group_id" to groupId,
            "pass_price" to passPrice,
            "pass_hours" to passHours.toDouble(),
            "category" to normalizedCategory,
            "auth_buyer_id" to authBuyerId,
            "snapshot_id" to snapshotId,
            "user_location" to listOf(userLocation.x.toDouble(), userLocation.y.toDouble(), userLocation.z.toDouble()),
            "user_look_at" to listOf(userLookAt.x.toDouble(), userLookAt.y.toDouble(), userLookAt.z.toDouble()),
            "landing_type" to landingType,
            "media_desc" to normalizedMediaDescription,
            "media_type" to normalizedMediaType,
            "media_width" to normalizedMediaWidth,
            "media_height" to normalizedMediaHeight,
            "media_loop" to mediaLoop,
            "obscure_media" to obscureMedia,
            "obscure_music" to obscureMusic,
            "see_avs" to seeAvatars,
            "any_av_sounds" to anyAvSounds,
            "group_av_sounds" to groupAvSounds,
        )
        val bodyBytes = Llsd.toXml(payload).toByteArray(Charsets.UTF_8)
        val _ = scope.launch(Dispatchers.IO) {
            var sentOverCap = false
            try {
                val resp = http.post(
                    url = capUrl,
                    body = bodyBytes,
                    contentType = "application/llsd+xml",
                    headers = mapOf("Accept" to "application/llsd+xml"),
                    timeoutMs = 15_000,
                )
                sentOverCap = resp.ok
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                sentOverCap = false
            }
            if (!sentOverCap) {
                activeCircuit.send(udpMessage)
            }
        }
        return true
    }
    activeCircuit.send(udpMessage)
    return true
}

internal suspend fun ViewerSession.prefetchMissingObjectNamesInternal(
    batchSize: Int,
    batchDelayMs: Long,
    maxRequests: Int,
    onProgress: ((Int) -> Unit)?,
): Int {
    if (_state.value != ConnectionState.CONNECTED) return 0
    val c = circuit ?: return 0
    val cap = maxRequests.coerceAtLeast(0)
    if (cap == 0) {
        onProgress?.invoke(0)
        return 0
    }
    val nilId = UUID(0, 0)
    val refPos = _agentPosition.value
        ?: agentIdBacking?.let { scene.findByFullId(it)?.position }
        ?: Vec3(128f, 128f, 30f)

    class PrefetchCandidate(
        val localId: Long,
        val fullId: UUID,
        val distSq: Float,
    )

    // Max-heap by distance squared so memory stays O(cap) even in 5,000+ object regions.
    val nearestHeap = java.util.PriorityQueue<PrefetchCandidate>(
        minOf(cap, 64).coerceAtLeast(1),
        Comparator { a, b ->
            val cmp = b.distSq.compareTo(a.distSq)
            if (cmp != 0) cmp else b.localId.compareTo(a.localId)
        },
    )
    scene.forEachObject { obj ->
        val fullId = obj.fullId
        if (
            obj.parentId != 0L || obj.isAvatar || obj.attachmentPoint != 0 ||
            fullId == null || fullId == nilId ||
            knownName(fullId) != null ||
            requestedObjectProps.contains(obj.localId)
        ) {
            return@forEachObject
        }
        val dx = obj.position.x - refPos.x
        val dy = obj.position.y - refPos.y
        val dz = obj.position.z - refPos.z
        val distSq = dx * dx + dy * dy + dz * dz
        if (nearestHeap.size < cap) {
            val _ = nearestHeap.add(PrefetchCandidate(obj.localId, fullId, distSq))
        } else {
            val farthest = nearestHeap.peek()
            if (farthest != null && (distSq < farthest.distSq || (distSq == farthest.distSq && obj.localId < farthest.localId))) {
                val _ = nearestHeap.poll()
                val _ = nearestHeap.add(PrefetchCandidate(obj.localId, fullId, distSq))
            }
        }
    }
    if (nearestHeap.isEmpty()) {
        onProgress?.invoke(0)
        return 0
    }
    val ordered = ArrayList<PrefetchCandidate>(nearestHeap.size)
    while (nearestHeap.isNotEmpty()) {
        ordered += nearestHeap.poll()
    }
    ordered.reverse()
    val candidates = ArrayList<PrefetchCandidate>(ordered.size)
    for (candidate in ordered) {
        if (requestedObjectProps.add(candidate.localId)) {
            candidates += candidate
        }
    }
    if (candidates.isEmpty()) {
        onProgress?.invoke(0)
        return 0
    }
    onProgress?.invoke(candidates.size)
    var sent = 0
    val batches = candidates.chunked(batchSize.coerceAtLeast(1))
    for ((index, batch) in batches.withIndex()) {
        for (candidate in batch) {
            c.send(Messages.requestObjectPropertiesFamily(agentId, sessionId, candidate.fullId))
            sent++
        }
        onProgress?.invoke(candidates.size - sent)
        if (index < batches.lastIndex && batchDelayMs > 0) delay(batchDelayMs)
    }
    return sent
}

internal fun ViewerSession.activeThrottleBps(): List<Float> {
    val profile = _powerProfile.value
    return if (profile == BackgroundPowerProfile.FOREGROUND) {
        Messages.throttleForMaxBandwidthKbps(_maxBandwidthKbps.value)
    } else {
        profile.throttleBps
    }
}

internal fun ViewerSession.system(
    reason: SystemChatReason,
    diagnosticText: String = reason.toDiagnosticEnglish(),
) {
    val _ = appendLiveChat(trackUnread = false) { id ->
        ChatEntry(
            id = id,
            kind = ChatKind.SYSTEM,
            fromId = null,
            fromName = "System",
            text = diagnosticText,
            chatType = 1,
            sessionId = null,
            outgoing = false,
            timestampMs = clock(),
            systemReason = reason,
        )
    }
}

internal fun ViewerSession.systemRaw(text: String) {
    system(SystemChatReason.RawServerNotice(text), diagnosticText = text)
}

internal val ViewerSession.currentInventoryMaxLoadedItems: Int get() = inventoryMaxLoadedItems

internal val ViewerSession.currentInventoryMaxLoadedFolders: Int get() = inventoryMaxLoadedFolders

internal val ViewerSession.currentMaxKnownInventoryIds: Int get() = maxKnownInventoryIds

internal val ViewerSession.currentMaxChatEntries: Int get() = effectiveMaxChatEntries

internal val ViewerSession.currentMaxGroupChatPerSession: Int get() = effectiveMaxGroupChatPerSession

internal val ViewerSession.currentMaxRetainedGroupChatSessions: Int get() = effectiveMaxRetainedGroupChatSessions

internal val ViewerSession.currentMaxRetainedConferenceChatSessions: Int get() = effectiveMaxRetainedConferenceChatSessions

internal val ViewerSession.currentMaxTotalGroupAndConferenceChatEntries: Int get() = effectiveMaxTotalGroupAndConferenceChatEntries

internal val ViewerSession.currentServerDmInitialPrefetchThreads: Int get() = tierDefaults.serverDmInitialPrefetchThreads

internal val ViewerSession.currentServerDmPageLimit: Int get() = tierDefaults.serverDmPageLimit

internal val ViewerSession.currentServerDmMaxRetainedPeers: Int get() = tierDefaults.serverDmMaxRetainedPeers

internal val ViewerSession.currentServerDmMaxMessagesPerPeer: Int get() = tierDefaults.serverDmMaxMessagesPerPeer

internal val ViewerSession.currentServerDmMaxTotalMessages: Int get() = tierDefaults.serverDmMaxTotalMessages

internal val ViewerSession.currentTaskInventoryCacheCap: Int get() = taskInventoriesBacking.capacity

internal val ViewerSession.currentMapBlocksCacheCap: Int get() = mapBlocksBacking.capacity

internal val ViewerSession.currentMapItemsCacheCap: Int get() = mapItemsBacking.capacity

internal val ViewerSession.currentGroupSessionRosterGroupsCap: Int get() = groupSessionRostersBacking.capacity

internal val ViewerSession.currentGroupSessionRosterMaxParticipantsPerGroup: Int get() = tierDefaults.groupSessionRosterMaxParticipantsPerGroup

internal val ViewerSession.currentGroupLandAccountingCacheCap: Int get() = groupLandAccounting.currentMaxCachedGroups

internal val ViewerSession.currentGroupRosterCacheCap: Int get() = groupMembersBacking.capacity

internal val ViewerSession.currentGroupRolesCacheCap: Int get() = groupRolesBacking.capacity

internal val ViewerSession.currentGroupAdminCacheCap: Int get() = groupAdmin.currentMaxCachedGroups

internal val ViewerSession.currentAvatarGroupsCacheCap: Int get() = avatarGroupsBacking.capacity

internal val ViewerSession.currentExperienceSummaryCacheCap: Int get() = experienceSummaryCache.capacity

internal val ViewerSession.currentGroupProfilesCacheCap: Int get() = groupProfilesBacking.capacity

internal val ViewerSession.currentGroupTitlesCacheCap: Int get() = groupTitlesBacking.capacity

internal val ViewerSession.currentGroupNoticeSummariesCacheCap: Int get() = groupNoticeSummariesBacking.capacity

internal val ViewerSession.currentScriptRunningStatesCacheCap: Int get() = scriptRunningStatesBacking.capacity

internal val ViewerSession.currentObjectPropertiesCacheCap: Int get() = objectPropertiesBacking.capacity

internal val ViewerSession.currentObjectOwnersCacheCap: Int get() = objectOwnersBacking.capacity

internal val ViewerSession.currentGroupOwnedObjectsCacheCap: Int get() = groupOwnedObjectsBacking.capacity

internal val ViewerSession.currentRequestedObjectPropsCacheCap: Int get() = requestedObjectProps.capacity

internal val ViewerSession.currentLandmarkAssetCacheCap: Int get() = landmarkAssetCache.capacity

internal val ViewerSession.currentResolvedLandmarksCacheCap: Int get() = effectiveResolvedLandmarksCap

internal val ViewerSession.currentKnownNamesCacheCap: Int get() = names.capacity

internal val ViewerSession.currentRequestedNamesCacheCap: Int get() = requestedNames.capacity

internal val ViewerSession.currentGroupNamesCacheCap: Int get() = groupNames.capacity

internal val ViewerSession.currentRequestedGroupNamesCacheCap: Int get() = requestedGroupNames.capacity

internal val ViewerSession.currentDisplayNameCacheCap: Int get() = displayNameCache.capacity

internal val ViewerSession.currentPayPricesCacheCap: Int get() = payPricesBacking.capacity

internal val ViewerSession.currentSeenOfflineImKeysCap: Int get() = seenOfflineImKeys.capacity

internal val ViewerSession.currentConfirmedMissingInventoryItemIdsCap: Int get() = confirmedMissingInventoryItemIdsBacking.capacity

internal val ViewerSession.currentAvatarAgeDaysCacheCap: Int get() = avatarAgeDaysCache.capacity

internal val ViewerSession.currentAvatarAgeRequestedIdsCap: Int get() = avatarAgeRequestedIds.capacity

internal val ViewerSession.currentMeanCollisionCooldownsCap: Int get() = meanCollisionCooldowns.capacity

internal val ViewerSession.currentLastFetchedMediaVersionCap: Int get() = lastFetchedMediaVersion.capacity

internal val ViewerSession.currentMediaFetchCooldownUntilCap: Int get() = mediaFetchCooldownUntil.capacity

internal val ViewerSession.serverDmCursorCount: Int get() = serverDmCursors.size

internal val ViewerSession.serverDmTerminalPeerCount: Int get() = serverDmTerminalPeers.size

internal val ViewerSession.currentTeleportProtocolStage: TeleportProtocolStage
    get() = teleportProtocolStage

internal val ViewerSession.nonUnreadLocalIdCount: Int
    get() = synchronized(unreadCursorLock) { nonUnreadLocalIds.size }

internal val ViewerSession.mediaFrameQueueBytesUsed: Long
    get() = synchronized(mediaFrameQueueLock) { mediaFrameQueueBytes }

internal val ViewerSession.mediaFrameQueueByteBudget: Long
    get() = effectiveMaxMediaFrameQueueBytes

internal val ViewerSession.tearingDown: Boolean get() = teardownDepth.get() > 0

internal val ViewerSession.agentId: UUID get() = checkNotNull(agentIdBacking) { "agentId accessed while disconnected" }

internal val ViewerSession.childCircuitCount: Int get() = children.size

internal val ViewerSession.teleportInFlight get() = teleportAskedAt != 0L && monotonicClock() - teleportAskedAt < 60_000

internal val ViewerSession.legacyBakeRetainedTextureCountForTest: Int
    get() = legacyBakeRetainedTextureCountBacking.get()

internal fun ViewerSession.seenOfflineImKeysSizeForTest(): Int = seenOfflineImKeys.size

internal fun ViewerSession.recordOfflineImKeyForTest(key: String): Boolean = seenOfflineImKeys.add(key)

internal fun ViewerSession.landmarkAssetCacheSizeForTest(): Int = landmarkAssetCache.size

internal fun ViewerSession.putLandmarkAssetForTest(assetId: UUID, parsed: ParsedLandmarkAsset) {
    landmarkAssetCache[assetId] = parsed
}

internal fun ViewerSession.seedDisplayNameForTest(avatarName: AvatarName) {
    displayNameCache.putConfirmed(avatarName)
}

internal fun ViewerSession.displayNameCacheSizeForTest(): Int = displayNameCache.size

internal fun ViewerSession.setActiveGroupIdForTest(groupId: UUID?) {
    _activeGroupId.value = groupId
}

internal fun ViewerSession.hasServerDmCursor(peerId: UUID): Boolean = serverDmCursors.containsKey(peerId)

internal fun ViewerSession.isServerDmTerminalPeer(peerId: UUID): Boolean = peerId in serverDmTerminalPeers

internal fun ViewerSession.recordEventQueueLatencyForTest(latencyMs: Long) {
    eventQueueTelemetry.setLatencyForTest(latencyMs)
}

internal fun ViewerSession.nextTeleportAttemptId() = teleportAttemptIds.incrementAndGet()

internal fun ViewerSession.syncChatBudgetForTest() {
    synchronized(chatBudgetLock) {}
}

internal fun ViewerSession.activeSubtreePrefetchPinCountForTest(): Int = synchronized(inventoryLock) {
    activeSubtreePrefetchPinCounts.size
}

internal fun ViewerSession.updateAppearanceSaveActive() {
    _appearanceSaveActive.value = uiAppearanceSaveJob.get() != null || appearanceSaveJob.get() != null
}

internal fun ViewerSession.syncEffectiveDoNotDisturb() {
    _doNotDisturb.value = manualDoNotDisturb || _presenceConfig.value.status == PresenceStatus.BUSY
}

internal fun ViewerSession.advanceSimulatorAnimationEpoch() {
    // Epoch transition is linearized with one-shot dispatch, including the
    // AgentMovementComplete path that doesn't explicitly reset the coordinator.
    localOneShotAnimationCoordinator.reset {
        _simulatorAnimationEpoch.update { it + 1L }
        scene.advanceAnimationEpoch()
    }
}

/**
 * True when wearing [item] only needs its unloaded link target prefetched:
 * the fetch runs in the background and the actual mutation already
 * serializes behind [outfitMutationMutex] on completion, so such a wear
 * can queue quietly behind an in-progress outfit operation instead of
 * failing with the busy error. Resolved items mutate immediately and
 * keep failing fast while the guard is held.
 */
internal fun ViewerSession.canQueueWearLinkTargetPrefetch(item: InventoryItem): Boolean = hasItemFetchCapability() && needsLinkTargetFetch(item)

/** Attach counterpart of [canQueueWearLinkTargetPrefetch]. */
internal fun ViewerSession.canQueueAttachLinkTargetPrefetch(item: InventoryItem): Boolean = hasItemFetchCapability() &&
    wearingLinkResolver.resolve(item, _inventory.value) is WearingLinkResolution.NeedsFetch

internal fun ViewerSession.activeMuteXferCount(): Int = activeMuteXfers.size

internal fun ViewerSession.activeTaskInventoryXferCount(): Int = activeTaskInvXfers.size

internal fun ViewerSession.activeScriptRunningQueryCountForTest(): Int = scriptRunningQueryJobs.size

internal fun ViewerSession.hasRequestedObjectPropsForTest(localId: Long): Boolean = requestedObjectProps.contains(localId)

internal fun ViewerSession.currentRegionGridKey(): Pair<Int, Int>? = _region.value?.takeIf { it.handle != 0L }?.let { it.gridX to it.gridY }

internal fun ViewerSession.drainPresenceInactivityWake() {
    while (presenceInactivityWake.tryReceive().isSuccess) { /* drain stale wakes */ }
}

internal fun ViewerSession.snapshotSessionIdentity(): SessionIdentity? {
    val agent = agentIdBacking ?: return null
    val session = sessionIdBacking ?: return null
    return SessionIdentity(agent, session)
}

internal fun ViewerSession.drainSessionJobs(): List<Job> = synchronized(jobsLock) {
    jobs.toList().also { jobs.clear() }
}

internal fun ViewerSession.drainCircuitJobs(): List<Job> = synchronized(jobsLock) {
    circuitJobs.toList().also { circuitJobs.clear() }
}

internal fun ViewerSession.markGroupSessionReady(groupId: UUID) {
    _readyGroupSessions.update { cur -> if (groupId in cur) cur else cur + groupId }
}

internal fun ViewerSession.unmarkGroupSessionReady(groupId: UUID) {
    _readyGroupSessions.update { cur -> if (groupId in cur) cur - groupId else cur }
}

internal fun ViewerSession.normalizeGridKey(grid: Grid?): String = grid?.key?.trim()?.lowercase()?.ifEmpty { null }
    ?: capabilitySeparator.activeGridKey().trim().lowercase()

internal fun ViewerSession.currentReconnectSnapshotForTesting(): ReconnectSessionSnapshot? = synchronized(reconnectSnapshotLock) { reconnectSnapshot }

internal suspend fun ViewerSession.triggerTransientDisconnectForTesting() {
    teardown(preserveVoiceIntent = true, preserveReconnectState = true)
}

internal fun ViewerSession.hasChildCircuit(ip: String, port: Int): Boolean = children.containsKey("$ip:$port")

internal fun ViewerSession.cancelCapsJobForTesting() {
    cancelActiveCapsJob()
}

internal suspend fun ViewerSession.cancelRegionCrossingForTesting() {
    regionHandoffCoordinator.cancelInFlightAndJoin()
}

internal fun ViewerSession.handleTeleportFailedForTest(reason: String) = onTeleportFailed(reason)

/** Grids send "none/none" for "no type given"; that is the absence of a type, not a type. */
internal fun ViewerSession.mediaType(raw: String) = raw.takeUnless { it.equals("none/none", ignoreCase = true) }.orEmpty()

internal fun ViewerSession.dispatchMessageForTest(rx: Received) = onMessage(rx, allowMovementRetry = false)

internal fun ViewerSession.offlineImKey(m: Incoming.InstantMessage): String = "${m.fromAgentId}|${m.sessionId}|${m.dialog}|${m.timestamp}|${m.message}"

internal fun ViewerSession.applyServerDmHistoryPage(me: UUID, page: ServerDmHistoryPage) {
    applyServerDmHistoryPages(me, listOf(page))
}

internal fun ViewerSession.handleUuidNames(m: Incoming.UuidNames) {
    val _ = displayNameCache.seedFromLegacyNames(m.names)
}

internal fun ViewerSession.resolveGroupNameOrNull(groupId: UUID): String? = groupNames[groupId]?.takeIf { it.isNotBlank() && it != "—" }
    ?: _groups.value.firstOrNull { it.id == groupId }?.name?.takeIf { it.isNotBlank() && it != "—" }

internal suspend fun ViewerSession.fetchPendingGestureAssets() = gestureHandler.fetchPendingGestureAssets()

internal fun ViewerSession.cancelGestureFetchJobs() = gestureHandler.cancelGestureFetchJobs()

fun ViewerSession.cancelAllGesturePlayback() = gestureHandler.cancelAllGesturePlayback()

internal fun ViewerSession.cancelGestureFetchAndPlaybackJobs() {
    gestureHandler.cancelGestureFetchJobs()
    gestureHandler.cancelAllGesturePlayback()
}

internal fun ViewerSession.areGesturesEnabled(): Boolean = gesturesEnabled()

internal fun ViewerSession.setActiveGesturesForTest(gestures: List<ActiveGesture>) {
    _activeGestures.value = gestures
}

internal fun ViewerSession.applyDirReply(m: Incoming) = directorySearchHandler.applyDirReply(m)

internal fun ViewerSession.isProtectedSystemFolder(id: UUID, inv: InventoryState = _inventory.value): Boolean = id == UUID(0, 0) || inv.isSystemProtectedFolder(id)

internal suspend fun ViewerSession.ensureInventoryFolderLoaded(folderId: UUID): Boolean = ensureInventoryFoldersLoaded(listOf(folderId))

internal fun ViewerSession.resolveSitTargetWorldPosition(targetId: UUID, sitPosition: Vec3): Vec3? = scene.findByFullId(targetId)
    ?.let { scene.worldTransform(it) }
    ?.let { (worldPos, worldRot) -> worldPos + worldRot.rotate(sitPosition) }

internal fun ViewerSession.isConnectedForOutfitAction(): Boolean = _state.value == ConnectionState.CONNECTED && circuit != null

internal fun ViewerSession.allWornWearables(
    map: Map<WearableType, List<WornWearable>> = wornWearables.value,
): Sequence<WornWearable> = map.values.asSequence().flatten()

internal fun ViewerSession.hasActiveAppearanceSaveOrLegacyBake(): Boolean = uiAppearanceSaveJob.get() != null ||
    appearanceSaveJob.get() != null ||
    legacyBakeTracker.currentJob() != null

internal fun ViewerSession.textureAssetCacheKey(textureId: UUID): String = "tex_$textureId"

internal fun ViewerSession.flattenWornWearables(wearablesMap: Map<WearableType, List<WornWearable>>): List<WornWearable> = wearablesMap.entries
    .sortedBy { it.key.code }
    .flatMap { it.value }

/**
 * Request a Server-Side Appearance bake via `UpdateAvatarAppearance` with the current COF version,
 * serialized through [appearanceBakeCoordinator]. Retries after refreshing COF via
 * `FetchInventoryDescendents2` if the simulator rejects a stale `cof_version` or returns 5xx.
 */
internal suspend fun ViewerSession.requestServerSideBake(): Boolean = appearanceBakeCoordinator.requestBakeAndAwait(emitBakeState = false)

internal fun InventoryItem.isDeletableCofLink(): Boolean = isLink && id != assetId

internal fun ViewerSession.hasItemFetchCapability(): Boolean = !_capabilities.value["FetchInventory2"].isNullOrBlank() ||
    !_capabilities.value["FetchLib2"].isNullOrBlank() ||
    !_capabilities.value["InventoryAPIv3"].isNullOrBlank()

internal suspend fun ViewerSession.syncStackableLayerOrders(
    stackableOrderBySlot: Map<WearableType, List<UUID>>,
): CofMutationOutcome = cofCoordinator.syncWearableLayerOrders(stackableOrderBySlot)

internal fun ViewerSession.currentAppearanceDirtyState(): AppearanceDirtyState = synchronized(appearanceDirtyLock) {
    appearanceDirtyState
}

internal fun ViewerSession.wearableAssetCacheKey(wearableType: WearableType, assetId: UUID): String = "wearable_${if (wearableType.isBodyPart) "bodypart" else "clothing"}_$assetId"

internal fun ViewerSession.isItemLinkedInCof(cofId: UUID, itemId: UUID): Boolean = _inventory.value.items[cofId].orEmpty().any { entry ->
    entry.id == itemId || (entry.assetType == ViewerSession.AT_LINK && entry.assetId == itemId)
}

internal fun ViewerSession.activeFollowCamObjectIds(): Set<UUID> = synchronized(followCamLock) {
    followCamStack.objectIds()
}

internal fun ViewerSession.onSceneObjectsUpdatedForPostRezPermissions() = onSceneObjectsUpdated()

internal fun ViewerSession.scriptAssetCacheKey(assetId: UUID): String = "$LSL_SCRIPT_CACHE_KEY_PREFIX$assetId"

internal fun ViewerSession.defaultTerrainRawFilename(): String = "terrain_${UUID.randomUUID().toString().take(8)}.raw"

internal fun ViewerSession.setCapabilitiesForTest(caps: Map<String, String>) {
    _capabilities.value = caps
    pathfindingHandler.syncCapabilityAvailability(caps)
}

internal fun ViewerSession.incrementUnreadMapCounter(map: LinkedHashMap<UUID, Int>, key: UUID) {
    map[key] = (map[key] ?: 0) + 1
}

internal fun ViewerSession.isPendingDeclinedOffer(oid: UUID): Boolean = synchronized(offerProvenanceLock) {
    oid in pendingDeclinedOfferObjectIds
}

internal fun ViewerSession.updateRegionBorderMonitor(pos: Vec3) {
    val activeRegion = _region.value
    val neighborSlots = if (activeRegion != null && activeRegion.handle != 0L) {
        RegionBorderMonitor.resolveKnownNeighborSlots(activeRegion, worldRegions)
    } else {
        null
    }
    val _ = regionBorderMonitor.update(
        position = pos,
        region = activeRegion,
        knownNeighborSlots = neighborSlots,
    )
}

internal fun ViewerSession.setAgentPositionForTest(pos: Vec3) {
    _agentPosition.value = pos
    updateRegionBorderMonitor(pos)
}

internal fun ViewerSession.setSeatedForTest(seated: Boolean) {
    _isSeated.value = seated
}

internal fun ViewerSession.teleportOrHandoffInFlight(): Boolean = teleportProtocolStage != TeleportProtocolStage.IDLE ||
    _teleportSession.value != null ||
    regionHandoffCoordinator.inFlightDestination() != null

internal fun ViewerSession.hasPendingSitRequestForTest(): Boolean = synchronized(sitStateLock) {
    pendingSitRequest != null
}

internal fun ViewerSession.hasPendingGroundSitAfterStandForTest(): Boolean = synchronized(sitStateLock) {
    pendingGroundSitAfterStand
}

internal fun ViewerSession.onAvatarSitResponseForTest(response: Incoming.AvatarSitResponse) {
    onAvatarSitResponse(response)
}

internal fun ViewerSession.flightStateSnapshotForTest(): Triple<Boolean, Boolean, Boolean> = synchronized(autoPilotLock) {
    Triple(_isFlying.value, _locomotion.value.isFlying, (controlFlags and AgentControl.FLY) != 0L)
}

internal fun ViewerSession.currentRootRegionHandle(): Long = _region.value?.handle ?: 0L

internal fun ViewerSession.hasActiveControlFlags(flags: Long = controlFlags): Boolean = (flags and PASSIVE_CONTROL_FLAGS_MASK.inv()) != 0L

internal fun ViewerSession.requireConnected() = check(_state.value == ConnectionState.CONNECTED) { "Not connected to Second Life" }

internal fun ViewerSession.nextId() = ids.getAndIncrement()

internal inline fun <T> MutableStateFlow<List<T>>.updateIfChanged(
    transform: (T) -> T,
) {
    while (true) {
        val list = value
        if (list.isEmpty()) return
        var updated: ArrayList<T>? = null
        for (i in list.indices) {
            val item = list[i]
            val next = transform(item)
            if (next !== item) {
                if (updated == null) {
                    updated = ArrayList<T>(list.size)
                    for (j in 0 until i) {
                        updated += list[j]
                    }
                }
                updated += next
            } else if (updated != null) {
                updated += item
            }
        }
        if (updated == null) return
        if (compareAndSet(list, updated)) return
    }
}

internal fun ViewerSession.createDisplayNameCache(): DisplayNameCache = DisplayNameCache(
    http = http,
    capabilityUrl = { _capabilities.value["GetDisplayNames"] },
    onFallbackUdp = { sendLegacyUuidNameRequest(it) },
    onUpdated = { applyAvatarNameUpdates(it) },
    clock = clock,
    maxEntries = tierDefaults.displayNameCacheCap,
)

internal fun ViewerSession.createDirectDeliveryDelegate(): DirectDeliverySessionDelegate = DirectDeliverySessionDelegate(
    http = http,
    endpointPolicy = endpointPolicy,
    gridCapabilityProfile = { gridCapabilityProfile.value },
    transportOverride = { directDeliveryTransportOverride },
    state = _marketplaceListings,
    inventoryState = { _inventory.value },
    fetchInventoryFolder = { folderId, force ->
        directDeliveryFolderFetcherOverride?.invoke(folderId, force)
            ?: fetchInventoryFolder(folderId, force)
    },
)

internal fun ViewerSession.createAttachmentStateReconciler(): AttachmentStateReconciler = AttachmentStateReconciler(
    tracker = wornAttachmentTracker,
    clock = { monotonicClock() },
    optimisticCofDedupWindowMs = OPTIMISTIC_COF_DEDUP_WINDOW_MS,
    worldAttachMatchWindowMs = WORLD_ATTACH_MATCH_WINDOW_MS,
    onBeforePublishTransitionPrune = { rlvaReleaseIds ->
        releaseRlvaObjectsAndDispatch(rlvaReleaseIds, publishOnlyWhenEnabled = true)
    },
)

internal fun ViewerSession.createAttachmentRlvaGate(): AttachmentRlvaGate = AttachmentRlvaGate(
    rlva = rlva,
    wornAttachmentTracker = wornAttachmentTracker,
    scene = scene,
    selfIdProvider = { selfId },
    inventoryProvider = { _inventory.value },
    attachedItemIdsProvider = { attachmentStateReconciler.snapshotAttachedItemIds() },
    objectNameProvider = { fullId -> _objectProperties.value[fullId]?.name },
    expandAttachmentItemIds = ::expandAttachmentItemIds,
    itemIdsAtPointProvider = attachmentStateReconciler::itemIdsAtPoint,
    isRecentlyDetachedSceneObject = attachmentStateReconciler::isRecentlyDetachedSceneObject,
)

internal fun ViewerSession.createCofCoordinator(): CofSyncCoordinator = CofSyncCoordinator(
    currentCofId = ::currentOutfitFolderId,
    inventoryFlow = _inventory,
    fetchFolder = ::fetchInventoryFolder,
    refreshFolder = { folderId -> fetchInventoryFolder(folderId, force = true) },
    repositoryProvider = { inventoryRepository() },
    onSyncFailureReason = { reason, message, cause ->
        val detail = cause?.message?.takeIf { it.isNotBlank() }?.let { "$message: $it" } ?: message
        errorRecoveryManager?.logTelemetry("cof", "COF_SYNC_FAILED", detail)
        _notices.tryEmit(ViewerNotice.Error(message, typedReason = reason))
    },
    onUpdatedCategoryVersions = ::applyInventoryFolderVersions,
    canFetchCof = {
        _state.value == ConnectionState.CONNECTED &&
            (
                !_capabilities.value["FetchInventoryDescendents2"].isNullOrBlank() ||
                    (_gridCapabilityProfile.value.supportsUdpInventoryFolderFetch && circuit != null)
                )
    },
    onLocalInventoryIdsCreated = { ids -> recordLocalInventoryIds(*ids.toTypedArray()) },
    updateInventory = { transform -> updateInventoryState { st, _ -> transform(st) } },
    onItemsAddedToFolder = { folderId, itemIds ->
        for (id in itemIds) {
            itemParentIndex[id] = folderId
        }
    },
    onItemsRemovedFromFolder = { folderId, itemIds ->
        for (id in itemIds) {
            if (itemParentIndex[id] == folderId) itemParentIndex.remove(id)
        }
    },
    onCofVersionStale = { appearanceBakeCoordinator.markCofVersionStale() },
)

internal fun ViewerSession.createLocalOneShotAnimationCoordinator(): LocalOneShotAnimationCoordinator = LocalOneShotAnimationCoordinator(
    scope = scope,
    resolveAnim = { animId ->
        val fetcher = animFetcher
        fetcher?.peek(animId) ?: fetcher?.request(animId)?.await()?.getOrNull()
    },
    delayFn = oneShotAnimationDelay,
)

internal fun ViewerSession.createGroupLandAccounting(): GroupLandAccountingController = GroupLandAccountingController(
    requireConnected = { requireConnected() },
    agentId = { agentId },
    sessionId = { sessionId },
    hasGroupPower = { gid, power ->
        val groupMask = _groups.value.firstOrNull { it.id == gid }?.powers ?: 0L
        val profileMask = _groupProfiles.value[gid]?.powersMask ?: 0L
        GroupPowers.hasPower(groupMask or profileMask, power)
    },
    sendPacket = { packet -> circuit!!.send(packet) },
    requestAgentDataUpdate = {
        if (_state.value == ConnectionState.CONNECTED) {
            circuit?.send(Messages.agentDataUpdateRequest(agentId, sessionId))
        }
    },
    requestGroupProfile = { gid -> requestGroupProfile(gid) },
    onSystemMessage = { msg -> systemRaw(msg) },
    onTypedSystemMessage = ::system,
    onTypedErrorNotice = { reason, msg -> val _ = _notices.tryEmit(ViewerNotice.Error(msg, typedReason = reason)) },
    scope = scope,
    maxCachedGroups = tierDefaults.groupLandAccountingCacheGroupsCap,
)

internal fun ViewerSession.createLandHoldingsController(): LandHoldingsController = LandHoldingsController(
    requireConnected = { requireConnected() },
    agentId = { agentId },
    sessionId = { sessionId },
    sendPacket = { packet -> circuit!!.send(packet) },
    requestMoneyBalance = {
        if (_state.value == ConnectionState.CONNECTED) {
            circuit?.send(Messages.moneyBalanceRequest(agentId, sessionId))
        }
    },
    scope = scope,
)

internal fun ViewerSession.sitResponseTargetsPendingRequestLocked(
    responseTargetId: UUID,
    pendingRequest: PendingSitRequest,
): Boolean {
    if (responseTargetId == pendingRequest.targetId) return true
    val responseRoot = resolveLinksetRootLocalIdLocked(responseTargetId)
    val pendingRoot = resolveLinksetRootLocalIdLocked(pendingRequest.targetId)
    if (responseRoot != null && pendingRoot != null) {
        return responseRoot == pendingRoot
    }
    return pendingRequest.rlvaForced && pendingRoot == null
}

internal fun ViewerSession.activePendingSitRequestForResponseLocked(
    responseTargetId: UUID,
    now: Long,
): PendingSitRequest? {
    val req = pendingSitRequest ?: return null
    if (req.awaitingAutoPilotArrival) return null
    if (now >= req.deadlineMs) {
        pendingSitRequest = null
        return null
    }
    if (responseTargetId == Messages.NULL_UUID) {
        return req
    }
    return req.takeIf { sitResponseTargetsPendingRequestLocked(responseTargetId, it) }
}

internal fun ViewerSession.clearPendingSitForFailureLocked() {
    pendingSitRequest = null
    val parented = agentIdBacking?.let { scene.findByFullId(it) }?.let { it.parentId != 0L } == true
    val stillSeatedOnObject = parented || (_isSeated.value && !_isGroundSitting.value)
    if (!stillSeatedOnObject) {
        if (pendingSitTarget == PendingSitTarget.OBJECT) {
            pendingSitTarget = null
            pendingSitUntilMs = 0L
            pendingObjectSit = null
        }
        _sitCamera.value = null
    }
}
