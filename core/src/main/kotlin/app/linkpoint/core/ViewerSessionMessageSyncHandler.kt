package app.linkpoint.core

import app.linkpoint.core.ViewerSession.BudgetEviction
import app.linkpoint.core.ViewerSession.ChatSessionRequestResult
import app.linkpoint.core.ViewerSession.Companion.AGENT_UPDATE_ACTIVE_MS
import app.linkpoint.core.ViewerSession.Companion.AUTO_FIND_AGENT_MAX_BATCH_SIZE
import app.linkpoint.core.ViewerSession.Companion.AUTO_FIND_AGENT_MIN_BATCH_INTERVAL_MS
import app.linkpoint.core.ViewerSession.Companion.DEFAULT_BACKGROUND_HEARTBEAT_TIMEOUT_MS
import app.linkpoint.core.ViewerSession.Companion.DEFAULT_PING_INTERVAL_MS
import app.linkpoint.core.ViewerSession.Companion.FRIEND_LOCATION_STALE_TTL_MS
import app.linkpoint.core.ViewerSession.Companion.FT_LANDMARK
import app.linkpoint.core.ViewerSession.Companion.HOVER_CONFIRM_EPSILON
import app.linkpoint.core.ViewerSession.Companion.HOVER_OVERRIDE_GRACE_MS
import app.linkpoint.core.ViewerSession.Companion.MAX_HOVER_HEIGHT
import app.linkpoint.core.ViewerSession.Companion.MIN_HOVER_HEIGHT
import app.linkpoint.core.ViewerSession.Companion.SCRIPT_DIALOG_SUPERSEDED_SUMMARY
import app.linkpoint.core.ViewerSession.Companion.SERVER_DM_FETCH_CONCURRENCY
import app.linkpoint.core.ViewerSession.Companion.SERVER_DM_NORMAL_TRIM_PEER_FLOOR
import app.linkpoint.core.ViewerSession.Companion.effectiveEventQueueWatchdogRecoveries
import app.linkpoint.core.ViewerSession.Companion.sortRegionSearchResults
import app.linkpoint.core.ViewerSession.PendingInventoryCreation
import app.linkpoint.core.ViewerSession.TeleportProtocolStage
import app.linkpoint.core.chat.ChatHistoryDeduplicator
import app.linkpoint.core.chat.ChatOutboundPipeline
import app.linkpoint.core.chat.LocalChatCommandParser
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import app.linkpoint.core.scene.AvatarAnimations
import app.linkpoint.core.scene.METHOD_GLTF_MATERIAL_OVERRIDE
import app.linkpoint.core.scene.ObjectDecoder
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.parseOverridePayload
import app.linkpoint.core.terrain.TerrainDecoder
import app.linkpoint.core.tools.GestureEngine
import app.linkpoint.core.tools.MapTiles
import app.linkpoint.core.tools.PresenceTransitionReason
import app.linkpoint.core.tools.ResolvedLandmark
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.put
import java.util.UUID
import kotlin.math.pow
import kotlin.math.sqrt

internal class ViewerSessionMessageSyncHandler(
    private val session: ViewerSession,
) {
    fun onMessage(rx: Received, allowMovementRetry: Boolean = true) {
        with(session) {
            _raw.tryEmit(rx)
            if (rx.id in ObjectDecoder.MESSAGE_IDS) {
                // Objects announced by id only (we keep no cache) must be requested in full.
                val missing = scene.process(rx)
                val selfId = agentIdBacking
                val sid = sessionIdBacking
                val activeCircuit = circuit
                if (missing.isNotEmpty() && selfId != null && sid != null && activeCircuit != null) {
                    for (chunk in missing.chunked(255)) {
                        activeCircuit.send(Messages.requestMultipleObjects(selfId, sid, chunk))
                    }
                }
                followOwnAvatar()
                onSceneObjectsUpdatedForPostRezPermissions()
                val killed = scene.drainKilledObjects()
                if (killed.nonAttachedFullIds.isNotEmpty()) {
                    for (fullId in killed.nonAttachedFullIds) rlva.releaseObject(fullId)
                    _rlvaRestrictions.value = rlva.activeRestrictions()
                    _rlvaVisionSphere.value = rlva.visionSphereState()
                }
                clearFollowCamObjects(killed.allFullIds)
                reconcileAttachmentLifecycle()
                clearFollowCamObjects(killed.allFullIds)
                checkObjectMedia(killed.allFullIds)
                checkWaterPrimMarkers(killed.allFullIds)
                return
            }
            when (val m = Messages.parse(rx.id, rx.body)) {
                is Incoming.ChatFromSimulator -> {
                    if (m.sourceType == 1 && (m.chatType == ChatType.START_TYPING || m.chatType == ChatType.STOP_TYPING)) {
                        if (m.chatType == ChatType.STOP_TYPING) {
                            noteLocalTypingPeer(m.sourceId, m.fromName, typing = false)
                        } else {
                            val exemptLinden = MuteListCodec.isLinden(m.fromName)
                            val senderMuted = !exemptLinden && isMuted(m.sourceId, m.fromName, MuteFlags.TEXT_CHAT)
                            if (!senderMuted && rlva.canReceiveChat()) {
                                noteLocalTypingPeer(m.sourceId, m.fromName, typing = true)
                            }
                        }
                        return
                    }
                    if (m.message.isBlank()) return
                    // Never filter simulator system alerts (ChatSourceType == 0, CHAT_SOURCE_SYSTEM).
                    if (m.sourceType != 0) {
                        val exemptLinden = m.sourceType != 2 && MuteListCodec.isLinden(m.fromName)
                        val senderMuted = !exemptLinden && isMuted(m.sourceId, m.fromName, MuteFlags.TEXT_CHAT)
                        val ownerMuted = m.sourceType == 2 && isMuted(m.ownerId, "", MuteFlags.TEXT_CHAT)
                        if (senderMuted || ownerMuted) return
                    }
                    // RLVa owner-say interception (sourceType 2 = object, chatType 8 = owner say).
                    val selfId = agentIdBacking
                    if (m.sourceType == 2 && m.chatType == 8 && rlva.enabled &&
                        rlva.isRlvaCommand(m.message) && selfId != null
                    ) {
                        val ownerAuthorized = rlva.isAuthorizedOwner(m.ownerId, selfId)
                        if (ownerAuthorized || rlva.trustPolicy.allowNonOwnerSafeCategories) {
                            val effects = rlva.processCommand(
                                objectId = m.sourceId,
                                objectName = m.fromName,
                                rawMessage = m.message,
                                ownerId = m.ownerId,
                                timestampMs = clock(),
                                ownerAuthorized = ownerAuthorized,
                            )
                            var needsAgentUpdate = false
                            if (!rlva.canFly() && (_isFlying.value || (controlFlags and AgentControl.FLY) != 0L || _locomotion.value.isFlying)) {
                                clearFlightState(clearPending = true)
                                needsAgentUpdate = true
                            }
                            var runStateCleared = false
                            if (!rlva.canAlwaysRun() && _alwaysRun.value) {
                                _alwaysRun.value = false
                                runStateCleared = true
                            }
                            if (!rlva.canTempRun() && transientRunActive) {
                                transientRunActive = false
                                runStateCleared = true
                            }
                            val effectiveRunAllowed = (_alwaysRun.value && rlva.canAlwaysRun()) || (transientRunActive && rlva.canTempRun())
                            if (!effectiveRunAllowed) {
                                val fastMask = AgentControl.FAST_AT or AgentControl.FAST_LEFT or AgentControl.FAST_UP
                                synchronized(autoPilotLock) {
                                    if ((controlFlags and fastMask) != 0L) {
                                        controlFlags = controlFlags and fastMask.inv()
                                        needsAgentUpdate = true
                                    }
                                    if (_locomotion.value.isRunning) {
                                        _locomotion.update { it.copy(isRunning = false) }
                                    }
                                }
                            }
                            _rlvaRestrictions.value = rlva.activeRestrictions()
                            _rlvaVisionSphere.value = rlva.visionSphereState()
                            _rlvaAuditLog.value = rlva.auditLog()
                            if (!rlva.canReceiveChat()) {
                                clearLocalTypingPeers()
                            }
                            if (runStateCleared || !effectiveRunAllowed) {
                                syncSimulatorAlwaysRun()
                            }
                            if (needsAgentUpdate && _state.value == ConnectionState.CONNECTED) {
                                sendAgentUpdate()
                            }
                            dispatchRlvaEffects(effects)
                            return
                        }
                        recordRlvaRejectedOwnerCommand(
                            objectId = m.sourceId,
                            objectName = m.fromName,
                            ownerId = m.ownerId,
                            rawMessage = m.message,
                            timestampMs = clock(),
                        )
                    }
                    // Lovense OwnerSay interception (opt-in, disabled by default): a recognized
                    // command from a trusted/approved object is handled by the bridge and kept
                    // out of chat; anything else falls through as ordinary object chat.
                    if (m.sourceType == 2 && m.chatType == 8 &&
                        lovense.handleOwnerSay(m.sourceId, m.fromName, m.ownerId, "", m.message)
                    ) {
                        return
                    }
                    // Firestorm/Linkpoint LSL Client Bridge OwnerSay interception: owner-verified
                    // bridge protocol frames update bridge state and are filtered out of local chat.
                    if (m.sourceType == 2 && m.chatType == 8 &&
                        lslBridge.handleOwnerSay(m.sourceId, m.fromName, m.ownerId, m.message)
                    ) {
                        return
                    }
                    if (m.chatType == ChatType.DEBUG_MSG) {
                        val nowMs = clock()
                        val pos = Vec3(
                            m.position.getOrElse(0) { 0f },
                            m.position.getOrElse(1) { 0f },
                            m.position.getOrElse(2) { 0f },
                        )
                        val resolvedName = m.fromName.trim().ifEmpty {
                            names[m.sourceId]?.trim()?.ifEmpty { null } ?: "Object"
                        }
                        val ownerUuid = m.ownerId.takeIf { it != MuteListCodec.NULL_UUID }
                        _scriptDebugState.value = scriptDebugStore.record(
                            ScriptDebugEntry(
                                id = nextId(),
                                objectId = m.sourceId,
                                objectName = resolvedName,
                                ownerId = ownerUuid,
                                position = pos,
                                message = m.message,
                                timestampMs = nowMs,
                            ),
                        )
                        if (mirrorScriptDebugToLocalChat()) {
                            val _ = appendLiveChat { id ->
                                ChatEntry(
                                    id,
                                    if (m.sourceType == 0) ChatKind.SYSTEM else ChatKind.OBJECT_IM,
                                    m.sourceId.takeIf { m.sourceType != 0 },
                                    resolvedName,
                                    m.message,
                                    m.chatType,
                                    null,
                                    false,
                                    nowMs,
                                    ownerId = ownerUuid.takeIf { m.sourceType != 0 },
                                )
                            }
                        }
                        return
                    }
                    if (m.sourceType != 2 && m.sourceType != 0 && !rlva.canReceiveChat()) return
                    if (m.sourceType == 1) {
                        noteLocalTypingPeer(m.sourceId, m.fromName, typing = false)
                    }
                    val _ = appendLiveChat { chatEntryId ->
                        val chatTimestampMs = clock()
                        if (m.sourceType != 0 &&
                            m.chatType != ChatType.START_TYPING &&
                            m.chatType != ChatType.STOP_TYPING
                        ) {
                            overheadChatBuffer.record(
                                OverheadChatUtterance(
                                    id = chatEntryId,
                                    speakerId = m.sourceId,
                                    speakerName = m.fromName,
                                    ownerId = m.ownerId.takeIf { m.sourceType == 2 && it != MuteListCodec.NULL_UUID },
                                    isObject = m.sourceType == 2,
                                    text = m.message,
                                    chatType = m.chatType,
                                    timestampMs = chatTimestampMs,
                                ),
                            )
                        }
                        ChatEntry(
                            chatEntryId,
                            when (m.sourceType) {
                                0 -> ChatKind.SYSTEM
                                2 -> ChatKind.OBJECT_IM
                                else -> ChatKind.LOCAL
                            },
                            m.sourceId.takeIf { m.sourceType != 0 },
                            if (m.sourceType == 0 && m.fromName.isBlank()) "System" else m.fromName,
                            m.message,
                            m.chatType,
                            null,
                            false,
                            chatTimestampMs,
                            ownerId = m.ownerId.takeIf { m.sourceType != 0 && it != MuteListCodec.NULL_UUID },
                        )
                    }
                }

                is Incoming.InstantMessage -> {
                    val propFlag = if (
                        m.dialog == ImDialog.MESSAGE_FROM_AGENT ||
                        m.dialog == ImDialog.SESSION_INVITE ||
                        m.dialog == ImDialog.SESSION_SEND ||
                        m.dialog == ImDialog.MESSAGE_FROM_OBJECT
                    ) {
                        MuteFlags.TEXT_CHAT
                    } else {
                        0L
                    }
                    val exemptLinden = m.dialog != ImDialog.MESSAGE_FROM_OBJECT && MuteListCodec.isLinden(m.fromName)
                    if (m.offline != 0 && !seenOfflineImKeys.add(offlineImKey(m))) return
                    if (!exemptLinden && isMuted(m.fromAgentId, m.fromName, propFlag)) {
                        if (m.dialog == ImDialog.INVENTORY_OFFERED || m.dialog == ImDialog.TASK_INVENTORY_OFFERED) {
                            autoDeclineInventoryOffer(m)
                        } else if (m.dialog == ImDialog.MESSAGE_FROM_AGENT && !m.fromGroup && m.offline == 0) {
                            maybeSendPresenceAutoReply(m, isMuted = true, addLocalEcho = false)
                        }
                        return
                    }
                    onInstantMessage(m)
                }

                is Incoming.ScriptQuestion -> {
                    if (isMuted(m.taskId, m.objectName) || isMuted(null, m.objectOwner)) return
                    val experienceId = m.experienceId?.takeIf { it != Messages.NULL_UUID }
                    if (experienceId != null) {
                        onExperiencePermissionRequest(
                            ExperiencePermissionPrompt(
                                experienceId = experienceId,
                                objectId = m.taskId,
                                objectName = m.objectName,
                                ownerName = m.objectOwner,
                                receivedAt = clock(),
                                taskId = m.taskId,
                                itemId = m.itemId,
                                questions = m.questions,
                            ),
                        )
                        return
                    }
                    val prompt = ScriptPermissionPrompt(
                        taskId = m.taskId,
                        itemId = m.itemId,
                        objectName = m.objectName,
                        objectOwner = m.objectOwner,
                        questions = m.questions,
                        receivedAt = clock(),
                    )
                    _scriptPermissions.update { queue ->
                        (queue.filterNot { it.taskId == prompt.taskId && it.itemId == prompt.itemId } + prompt)
                            .takeLast(MAX_PENDING_DIALOGS)
                    }
                    recordScriptPermissionNotification(prompt)
                }

                is Incoming.ScriptControlChange -> {
                    synchronized(scriptControlsLock) {
                        for (entry in m.entries) {
                            scriptControlTracker.apply(
                                takeControls = entry.takeControls,
                                controls = entry.controls,
                                passToAgent = entry.passToAgent,
                            )
                        }
                        _scriptControls.value = scriptControlTracker.toState()
                    }
                }

                is Incoming.ScriptDialog -> {
                    val ownerName = listOf(m.ownerFirstName, m.ownerLastName).filter { it.isNotBlank() }.joinToString(" ")
                    if (isMuted(m.objectId, m.objectName) || isMuted(m.ownerId, ownerName)) return
                    val now = clock()
                    val replacedDialogs = ArrayList<ScriptDialog>()
                    var queuedDialog = ScriptDialog(
                        objectId = m.objectId,
                        objectName = m.objectName,
                        ownerName = ownerName,
                        message = m.message,
                        channel = m.channel,
                        imageId = m.imageId,
                        buttons = m.buttons.ifEmpty { listOf(ScriptDialog.DEFAULT_OK_BUTTON) },
                        ownerId = m.ownerId,
                        receivedAt = now,
                        isFromWornHud = isWornHudObject(m.objectId),
                    )
                    _dialogs.update { queue ->
                        replacedDialogs.clear()
                        val existingIndex = queue.indexOfFirst { it.objectId == m.objectId }
                        if (existingIndex >= 0) {
                            var maxExistingReceivedAt = Long.MIN_VALUE
                            for (existing in queue) {
                                if (existing.objectId == m.objectId) {
                                    replacedDialogs += existing
                                    if (existing.receivedAt > maxExistingReceivedAt) {
                                        maxExistingReceivedAt = existing.receivedAt
                                    }
                                }
                            }
                            val nextReceivedAt = if (now <= maxExistingReceivedAt) {
                                maxExistingReceivedAt + 1L
                            } else {
                                now
                            }
                            queuedDialog = queuedDialog.copy(receivedAt = nextReceivedAt)
                            val updated = ArrayList<ScriptDialog>(queue.size)
                            queue.forEachIndexed { index, existing ->
                                if (index == existingIndex) {
                                    updated += queuedDialog
                                } else if (existing.objectId != m.objectId) {
                                    updated += existing
                                }
                            }
                            updated
                        } else {
                            queuedDialog = queuedDialog.copy(receivedAt = now)
                            (queue + queuedDialog).takeLast(MAX_PENDING_DIALOGS)
                        }
                    }
                    for (replaced in replacedDialogs) {
                        recordDialogHistory(replaced, ScriptDialogHistoryOutcome.SUPERSEDED)
                        resolveNotificationsByReference(
                            referenceId = scriptDialogRefId(replaced),
                            status = NotificationStatus.EXPIRED,
                            resolutionSummary = SCRIPT_DIALOG_SUPERSEDED_SUMMARY,
                        )
                    }
                    recordScriptDialogNotification(queuedDialog)
                    handleScriptDialogMacroIncoming(queuedDialog)
                }

                is Incoming.AlertMessage -> {
                    if (m.message.isNotBlank() || m.extraParams.isNotEmpty()) {
                        onAlertMessage(message = m.message, modal = false, extraParams = m.extraParams)
                    }
                }

                is Incoming.ParcelOverlay -> {
                    _parcelOverlay.update { it.withQuadrant(m.sequenceId, m.data) }
                    val nextVersion = parcelOverlayState.applyChunk(m.sequenceId, m.data)
                    if (nextVersion != _parcelOverlayVersion.value) {
                        _parcelOverlayVersion.value = nextVersion
                        _parcelOverlaySnapshot.value = parcelOverlayState.snapshot()
                    }
                }

                is Incoming.AgentAlertMessage -> {
                    if (m.message.isNotBlank()) onAlertMessage(message = m.message, modal = m.modal)
                }

                is Incoming.MeanCollisionAlert -> onMeanCollisionAlert(m.collisions)

                is Incoming.LoadURL -> {
                    onLoadUrl(m.objectName, m.objectId, m.ownerId, m.ownerIsGroup, m.message, m.url)
                }

                is Incoming.ScriptTeleportRequest -> {
                    onScriptTeleportRequest(m.objectName, m.simName, m.simPosition, m.lookAt)
                }

                is Incoming.RegionHandshake -> {
                    lastRegionHandshakeAt = monotonicClock()
                    val previousRegion = _region.value
                    val selfId = agentIdBacking
                    val sid = sessionIdBacking
                    val activeCircuit = circuit
                    val code = currentCircuitCode.takeIf { it != 0 } ?: login?.circuitCode
                    if (activeCircuit != null && selfId != null && sid != null) {
                        activeCircuit.send(Messages.regionHandshakeReply(selfId, sid))
                        if (code != null) {
                            activeCircuit.send(Messages.agentThrottle(selfId, sid, code, activeThrottleBps()))
                            val pendingMovement = movementDone
                            if (allowMovementRetry && pendingMovement != null && !pendingMovement.isCompleted) {
                                activeCircuit.send(Messages.completeAgentMovement(selfId, sid, code))
                            }
                        }
                    }
                    _region.update {
                        val t = if (m.terrainStartHeights != null && m.terrainHeightRanges != null && m.terrainDetail.size == 4) {
                            val materialIds = List(4) { idx ->
                                m.terrainMaterialIds.getOrNull(idx)?.takeIf { id -> id != Messages.NULL_UUID }
                            }
                            val materialTransforms = List(4) { idx ->
                                m.terrainMaterialTransforms.getOrNull(idx) ?: TextureTransform()
                            }
                            TerrainInfo(
                                detailTextureIds = m.terrainDetail,
                                startHeights = m.terrainStartHeights,
                                heightRanges = m.terrainHeightRanges,
                                materialIds = materialIds,
                                materialTransforms = materialTransforms,
                            )
                        } else {
                            null
                        }
                        RegionInfo(
                            name = m.regionName,
                            access = m.simAccess,
                            handle = it?.handle ?: 0,
                            waterHeight = m.waterHeight,
                            terrain = t,
                            simOwner = m.simOwner,
                            isEstateManager = m.isEstateManager,
                            regionId = m.regionId ?: it?.regionId,
                            regionFlags = m.regionFlags,
                            regionFlagsExtended = m.regionFlagsExtended,
                            estateId = it?.estateId ?: 0L,
                            maxAgents = it?.maxAgents ?: 0,
                            objectBonusFactor = it?.objectBonusFactor ?: 1f,
                            parentEstateId = it?.parentEstateId ?: 0L,
                            billableFactor = it?.billableFactor ?: 1f,
                            terrainRaiseLimit = it?.terrainRaiseLimit ?: 4f,
                            terrainLowerLimit = it?.terrainLowerLimit ?: -4f,
                            pricePerMeter = it?.pricePerMeter ?: 0,
                            useEstateSun = it?.useEstateSun ?: true,
                            sunHour = it?.sunHour ?: 0f,
                            productSku = it?.productSku.orEmpty(),
                            productName = it?.productName.orEmpty(),
                            hardMaxAgents = it?.hardMaxAgents ?: 0,
                            hardMaxObjects = it?.hardMaxObjects ?: 0,
                            regionSizeX = activeRegionSizeX,
                            regionSizeY = activeRegionSizeY,
                        )
                    }
                    maybeClearRegionRestartOnHandshake(
                        previousRegion = previousRegion,
                        newRegionName = m.regionName,
                        newRegionId = m.regionId,
                    )
                    onRegionDebugConsoleRegionChangedInternal(m.regionName)
                    refreshSwimmingState()
                    if (activeCircuit != null && selfId != null && sid != null) {
                        activeCircuit.send(Messages.requestRegionInfo(selfId, sid))
                        activeCircuit.send(Messages.estateOwnerMessage(selfId, sid, "getinfo"))
                    }
                    seedCurrentRegionMapBlock()
                }

                is Incoming.AgentMovementComplete -> {
                    _region.update {
                        it?.copy(handle = m.regionHandle, regionSizeX = activeRegionSizeX, regionSizeY = activeRegionSizeY)
                            ?: RegionInfo(
                                name = null,
                                access = null,
                                handle = m.regionHandle,
                                regionSizeX = activeRegionSizeX,
                                regionSizeY = activeRegionSizeY,
                            )
                    }
                    if (m.position.size >= 3) {
                        _agentPosition.value = Vec3(m.position[0], m.position[1], m.position[2])
                    }
                    refreshSwimmingState()
                    AgentUpdateCoordinator.lookAtToYaw(m.lookAt)?.let(::applySessionBodyYaw)
                    agentUpdateCoordinator.clearCameraPose()
                    seedCurrentRegionMapBlock()
                    sendAgentUpdate()
                    val selfId = agentIdBacking
                    val sid = sessionIdBacking
                    if (
                        _state.value == ConnectionState.CONNECTED &&
                        !wornWearablesStore.isSyncedFromServer &&
                        selfId != null &&
                        sid != null &&
                        wearablesRequestSent.compareAndSet(false, true)
                    ) {
                        circuit?.send(Messages.agentWearablesRequest(selfId, sid))
                    }
                    completeTeleportSession(_region.value?.name)
                    movementDone?.complete(Unit)
                }

                is Incoming.SimulatorViewerTime -> _viewerTime.value = ViewerTime(
                    m.usecSinceStart,
                    m.secPerDay,
                    m.secPerYear,
                    m.sunDirection,
                    m.sunPhase,
                    m.sunAngVelocity,
                    clock(),
                )

                is Incoming.SimStats -> {
                    val _ = onSimStats(m.stats)
                }

                is Incoming.OnlineStatus -> {
                    _friends.update { list ->
                        list.map { f -> if (f.id in m.ids) f.copy(online = m.online) else f }
                    }
                    if (!m.online) {
                        pruneFriendLocations(m.ids)
                        _trackedFriendLocation.update { tracked ->
                            if (tracked != null && tracked.friendId in m.ids) {
                                tracked.copy(
                                    status = TrackedFriendLocation.Status.UNAVAILABLE,
                                    globalX = 0.0,
                                    globalY = 0.0,
                                    gridX = 0,
                                    gridY = 0,
                                    regionHandle = 0L,
                                    updatedAtMs = System.currentTimeMillis(),
                                )
                            } else {
                                tracked
                            }
                        }
                    }
                }

                is Incoming.FindAgent -> {
                    val self = agentIdBacking
                    if (self == null || m.hunterId == Messages.NULL_UUID || m.hunterId == self) {
                        val friendEntry = _friends.value.firstOrNull { it.id == m.preyId }
                        val friendName = names[m.preyId]
                            ?: friendEntry?.name
                            ?: _trackedFriendLocation.value?.takeIf { it.friendId == m.preyId }?.friendName
                        val tracked = TrackedFriendLocation.fromFindAgentReply(
                            friendId = m.preyId,
                            friendName = friendName,
                            globalX = m.globalX,
                            globalY = m.globalY,
                            updatedAtMs = System.currentTimeMillis(),
                        )
                        val allowCache = friendEntry == null ||
                            (friendEntry.online != false && (friendEntry.rightsHas and FriendRights.MAP) != 0)
                        updateFriendLocationFromReply(tracked, allowCache = allowCache)
                        if (_trackedFriendLocation.value?.friendId == m.preyId) {
                            _trackedFriendLocation.value = tracked
                        }
                        if (tracked.status == TrackedFriendLocation.Status.LOCATED && _state.value == ConnectionState.CONNECTED) {
                            val hasBlock = mapBlocksBacking[tracked.gridX to tracked.gridY]?.name?.isNotBlank() == true
                            if (!hasBlock) {
                                requestMapBlocks(tracked.gridX, tracked.gridX, tracked.gridY, tracked.gridY)
                            }
                        }
                    }
                }

                is Incoming.UuidNames -> {
                    handleUuidNames(m)
                }

                is Incoming.ObjectProperties -> handleObjectProperties(m)

                is Incoming.UuidGroupNames -> {
                    val updates = m.names.filter { it.first != UUID(0, 0) && it.second.isNotBlank() }.toMap()
                    if (updates.isNotEmpty()) applyGroupNames(updates)
                }

                is Incoming.AgentGroupData -> {
                    if (m.groups.isNotEmpty()) applyAgentGroupList(m.groups)
                }

                is Incoming.CoarseLocations -> {
                    coarse = m
                    applyCoarse(m, detectTransitions = true)
                }

                is Incoming.MoneyBalance -> onMoneyBalance(m)

                is Incoming.PayPriceReply -> {
                    val info = ObjectPayPrice(m.objectId, m.defaultPayPrice, m.buttons)
                    synchronized(payPricesLock) {
                        payPricesBacking[m.objectId] = info
                        _payPrices.value = payPricesBacking.toMap()
                    }
                    payPriceWaits.remove(m.objectId)?.complete(info)
                }

                is Incoming.ObjectPropertiesFamily -> handleObjectPropertiesFamily(m)

                is Incoming.TeleportStart -> {
                    awaitingRetryStart = false
                    teleportProtocolStage = TeleportProtocolStage.AWAITING_TELEPORT_FINISH
                    if (!teleportCancelled || _teleportSession.value != null) {
                        updateTeleportProgress(TeleportPhase.CONTACTING, 40, "Contacting destination region...", requireActive = true)
                        _notices.tryEmit(ViewerNotice.Teleport("Teleport started"))
                    }
                }

                is Incoming.TeleportProgress -> {
                    teleportProtocolStage = TeleportProtocolStage.AWAITING_TELEPORT_FINISH
                    lastTeleportProgressMessage = m.message
                    if (!teleportCancelled || _teleportSession.value != null) {
                        val currentPct = _teleportSession.value?.stepPercent ?: 40
                        val nextPct = if (currentPct < 65) 65 else currentPct
                        val formatted = TeleportMessages.formatProgress(m.message)
                        val msg = formatted.ifBlank { "Preparing avatar transfer..." }
                        updateTeleportProgress(TeleportPhase.PREPARING, nextPct, msg, requireActive = true)
                        _notices.tryEmit(ViewerNotice.Teleport(formatted.ifBlank { "Teleporting…" }))
                    }
                }

                is Incoming.TeleportFinish -> {
                    handleTeleportFinish(
                        m.ip,
                        m.port,
                        m.seedCap,
                        login?.circuitCode ?: currentCircuitCode,
                        RegionHandoffTransport.UDP,
                    )
                }

                is Incoming.TeleportFailed -> onTeleportFailed(m.reason)

                is Incoming.TeleportLocal -> {
                    // Same region, new spot: our position (which is also the camera we report) must follow.
                    teleportDeadlineJob?.cancel()
                    cancelFullRegionAutoRetryState(clearPreservedRequest = true)
                    teleportCancelled = false
                    teleportAskedAt = 0
                    lastTeleportRequest = null
                    teleportProtocolStage = TeleportProtocolStage.IDLE
                    lastTeleportProgressMessage = ""
                    AgentUpdateCoordinator.lookAtToYaw(m.lookAt)?.let(::applySessionBodyYaw)
                    agentUpdateCoordinator.clearCameraPose()
                    resetNavigationAndSitState(clearFlight = true, clearSeatedState = true)
                    advanceSimulatorAnimationEpoch()
                    val newPos = if (m.position.size >= 3) Vec3(m.position[0], m.position[1], m.position[2]) else null
                    refreshSwimmingState(agentZ = newPos?.z ?: _agentPosition.value?.z)
                    if (newPos != null) {
                        _agentPosition.value = newPos
                    }
                    syncSimulatorAlwaysRun()
                    sendAgentUpdate()
                    if (_teleportSession.value != null) {
                        completeTeleportSession()
                    }
                    _notices.tryEmit(ViewerNotice.Teleport("Teleported within the region"))
                    processPendingChildren()
                }

                is Incoming.CrossedRegion -> {
                    handleCrossedRegion(
                        ip = m.ip,
                        port = m.port,
                        seedCapability = m.seedCap,
                        initialPosition = m.position,
                        initialLookAt = m.lookAt,
                        transport = RegionHandoffTransport.UDP,
                    )
                }

                is Incoming.MapBlocks -> {
                    _mapBlocksLoading.value = false
                    if (m.blocks.isNotEmpty()) {
                        val activeKey = currentRegionGridKey()
                        val preservedActive = activeKey?.let { mapBlocksBacking[it] }
                        var updatedAny = false
                        for (b in m.blocks) {
                            if (b.x > 0 || b.y > 0) {
                                mapBlocksBacking[b.x to b.y] = b
                                updatedAny = true
                            }
                        }
                        if (updatedAny) {
                            if (activeKey != null) {
                                if (mapBlocksBacking.containsKey(activeKey)) {
                                    // Touch active region entry so it stays most-recently-used.
                                    val _ = mapBlocksBacking[activeKey]
                                } else if (preservedActive != null) {
                                    mapBlocksBacking[activeKey] = preservedActive
                                }
                            }
                            _mapBlocksFetchedAtMs.value = clock()
                            mapBlocksDirty.set(true)
                            scheduleMapStateFlush()
                        }
                        enrichResolvedLandmarksFromBlocks(m.blocks)
                    }
                    val canonicalSentinel = m.blocks.any { it.x == 0 && it.y == 0 && it.name.isBlank() }
                    val emptyReplyWithoutMapBlocks = m.blocks.isEmpty() && monotonicClock() >= mapBlockRequestActiveUntilMs
                    val searchActive = synchronized(mapSearchLock) {
                        val search = activeRegionSearch
                        if (search != null) {
                            for (b in m.blocks) {
                                if (b.x == 0 && b.y == 0 && b.name.isBlank()) continue
                                if (MapTiles.isBlockOnline(b) && b.name.contains(search.query, ignoreCase = true)) {
                                    search.results[b.x to b.y] = b
                                }
                            }
                            if (canonicalSentinel) {
                                val snapshot = sortRegionSearchResults(search.results.values, search.query)
                                activeRegionSearch = null
                                search.done.complete(snapshot)
                            }
                            true
                        } else {
                            false
                        }
                    }
                    val target = pendingMapNameTarget
                    val waiter = mapReply
                    if (waiter != null) {
                        val matched = target != null && m.blocks.any { it.name.equals(target, ignoreCase = true) }
                        val sentinelForTeleport = !searchActive && (canonicalSentinel || emptyReplyWithoutMapBlocks)
                        if (target == null || matched || sentinelForTeleport) {
                            waiter.complete(m.blocks)
                        }
                    }
                }

                is Incoming.MapItems -> {
                    val validItems = m.items.filter { it.globalX > 0L || it.globalY > 0L }
                    if (validItems.isNotEmpty()) {
                        val grouped = validItems.groupBy { it.regionHandle }
                        for ((handle, itemsForRegion) in grouped) {
                            val _ = mapItemsBacking.compute(handle) { _, existing ->
                                val nextByType = existing.orEmpty().toMutableMap()
                                nextByType[m.itemType] = itemsForRegion
                                nextByType
                            }
                        }
                        mapItemsDirty.set(true)
                        scheduleMapStateFlush()
                    }
                }

                is Incoming.KickUser -> {
                    lastDisconnectWasKickBacking = true
                    clearReconnectSnapshot()
                    val reason = m.reason.ifBlank { "You were disconnected by the simulator" }
                    _notices.tryEmit(
                        ViewerNotice.Disconnected(
                            reason = reason,
                            kicked = true,
                            typedReason = DisconnectReason.KickedByGrid(reason),
                        ),
                    )
                    scope.launch {
                        teardown(preserveVoiceIntent = false, preserveReconnectState = false)
                    }
                }

                Incoming.LogoutReply -> logoutDone?.complete(Unit)

                is Incoming.TerrainLayer -> try {
                    val patches = TerrainDecoder.decode(m.data).patches
                    if (patches.isNotEmpty()) {
                        patches.forEach(heightmap::put)
                        _terrainVersion.value = heightmap.version
                    }
                } catch (_: IllegalArgumentException) { /* a damaged layer packet: keep what we have */ }

                is Incoming.AvatarProperties -> profileWaits.remove(m.avatarId)?.complete(m)

                is Incoming.AvatarGroupsReply -> {
                    if (m.groups.isNotEmpty()) {
                        val groupNameUpdates = m.groups
                            .filter { it.groupName.isNotBlank() }
                            .associate { it.groupId to it.groupName }
                        if (groupNameUpdates.isNotEmpty()) {
                            groupNames.putAll(groupNameUpdates)
                            _knownGroupNames.value = groupNames.toMap()
                        }
                    }
                    synchronized(avatarGroupsLock) {
                        val existing = avatarGroupsBacking[m.avatarId].orEmpty()
                        val mergedById = LinkedHashMap<UUID, AvatarGroupEntry>(existing.size + m.groups.size)
                        for (entry in existing) mergedById[entry.groupId] = entry
                        for (entry in m.groups) mergedById[entry.groupId] = entry
                        avatarGroupsBacking[m.avatarId] = mergedById.values.toList()
                        _avatarGroups.value = avatarGroupsBacking.toMap()
                    }
                }

                is Incoming.AvatarAppearance -> {
                    val isSelf = m.avatarId == selfId
                    if (isSelf && m.cofVersion < lastAppliedSelfCofVersion.get()) {
                        // Drop stale out-of-order AvatarAppearance packet so local textures never roll back.
                    } else {
                        val effectiveHover = if (!m.hasHoverHeight) {
                            null
                        } else if (isSelf) {
                            synchronized(hoverOverrideLock) {
                                val pendingOverride = localHoverHeightOverride
                                if (pendingOverride != null) {
                                    val confirmed = kotlin.math.abs(m.hoverHeight.z - pendingOverride) <= HOVER_CONFIRM_EPSILON
                                    val expired = (hoverClockMs() - localHoverHeightOverrideSetAtMs) >= HOVER_OVERRIDE_GRACE_MS
                                    if (confirmed || expired) {
                                        localHoverHeightOverride = null
                                        localHoverHeightOverrideSetAtMs = 0L
                                        m.hoverHeight
                                    } else {
                                        app.linkpoint.core.scene.Vec3(m.hoverHeight.x, m.hoverHeight.y, pendingOverride)
                                    }
                                } else {
                                    m.hoverHeight
                                }
                            }
                        } else {
                            m.hoverHeight
                        }
                        val effectiveVisualParams = if (isSelf) {
                            resolveSelfPreviewVisualParams(avatarId = m.avatarId, incoming = m.visualParams)
                        } else {
                            m.visualParams
                        }
                        val applied = scene.applyAvatarAppearance(
                            avatarId = m.avatarId,
                            textureEntryBytes = m.textureEntry,
                            visualParams = effectiveVisualParams,
                            appearanceVersion = m.appearanceVersion,
                            cofVersion = m.cofVersion,
                            hoverHeight = effectiveHover,
                            enforceMonotonicCofVersion = isSelf,
                            attachments = if (m.hasAttachmentBlock) m.attachments else null,
                            persistedVisualParams = m.visualParams,
                        )
                        if (isSelf && applied) {
                            lastAppliedSelfCofVersion.updateAndGet { prev ->
                                if (m.cofVersion > prev) m.cofVersion else prev
                            }
                            if (m.hasHoverHeight && effectiveHover != null && localHoverHeightOverride == null) {
                                val serverHoverZ = effectiveHover.z
                                    .takeIf { it.isFinite() }
                                    ?.coerceIn(MIN_HOVER_HEIGHT, MAX_HOVER_HEIGHT)
                                    ?: 0f
                                _authoritativeSelfHoverHeight.value = authoritativeHoverSeq.incrementAndGet() to serverHoverZ
                            }
                            if (m.hasAttachmentBlock) {
                                val transitionOutcome = attachmentStateReconciler.onAvatarAppearanceAttachments(
                                    attachments = m.attachments,
                                    scene = scene,
                                    selfId = selfId,
                                    expandIds = ::expandAttachmentItemIds,
                                )
                                applyTransitionReconcileOutcome(transitionOutcome)
                            }
                        }
                    }
                }

                is Incoming.AvatarAnimation -> {
                    val isSelf = m.avatarId == agentIdBacking
                    scene.applyAvatarAnimation(
                        avatarId = m.avatarId,
                        animations = m.animations,
                        animationSources = m.animationSources,
                        animationSequences = m.animationSequences,
                        recordHistory = isSelf,
                    )
                    if (isSelf) {
                        val cleanSources = m.animationSources.filter { it != Messages.NULL_UUID }.distinct()
                        if (_selfAnimationSources.value != cleanSources) {
                            _selfAnimationSources.value = cleanSources
                        }
                        val activeAnims = m.animations.filterTo(LinkedHashSet()) { it != Messages.NULL_UUID }
                        if (_selfActiveAnimations.value != activeAnims) {
                            _selfActiveAnimations.value = activeAnims
                        }
                        val sequencedAnims = if (m.animationSequences.isNotEmpty() || m.animations.isEmpty()) {
                            m.animationSequences
                        } else {
                            m.animations.map { it to 0 }
                        }
                        localOneShotAnimationCoordinator.onLocalAnimationsUpdated(sequencedAnims)
                        reconcileOwnAvatarAnimations(m.animations)
                        followOwnAvatar()
                    }
                }

                is Incoming.ObjectAnimation -> {
                    scene.applyObjectAnimation(m.objectId, m.animations, m.animationSequences)
                }

                is Incoming.AvatarSitResponse -> onAvatarSitResponse(m)

                is Incoming.AgentWearablesUpdate -> {
                    if (m.agentId == agentIdBacking || m.agentId == Messages.NULL_UUID) {
                        val triggerLegacySync = wornWearablesStore.applyServerUpdate(
                            serialNum = m.serialNum,
                            isCircuitConnected = circuit != null && _state.value == ConnectionState.CONNECTED,
                        ) { existing ->
                            val inv = _inventory.value
                            val updated = LinkedHashMap<WearableType, MutableList<WornWearable>>()
                            for (entry in m.wearables) {
                                if (entry.itemId == Messages.NULL_UUID) continue
                                val slot = entry.wearableType
                                val resolvedName = entry.name.ifBlank {
                                    inv.findItem(entry.itemId)?.name
                                        ?: existing[slot]?.firstOrNull { it.itemId == entry.itemId }?.name
                                        ?: slot.label
                                }
                                val worn = entry.copy(name = resolvedName)
                                val bucket = updated.getOrPut(slot) { mutableListOf() }
                                if (!slot.allowsMultipleLayers) {
                                    bucket.clear()
                                    bucket.add(worn)
                                } else {
                                    val existingIdx = bucket.indexOfFirst { it.itemId == entry.itemId }
                                    if (existingIdx >= 0) {
                                        bucket[existingIdx] = worn
                                    } else {
                                        bucket.add(worn)
                                    }
                                }
                            }
                            val rawWearables = updated.mapValues { (_, list) -> list.toList() }
                            reconcileWornWearablesWithCofMap(rawWearables, inv)
                        }
                        if (triggerLegacySync) {
                            appearanceBakeCoordinator.requestLegacySyncIfNotSsa()
                        }
                    }
                }

                is Incoming.AgentCachedTextureResponse -> {
                    if (m.agentId != agentIdBacking && m.agentId != Messages.NULL_UUID) return
                    val waiter = cachedTextureWaits.remove(m.serialNum) ?: return
                    val _ = waiter.complete(m)
                }

                is Incoming.RebakeAvatarTextures -> {
                    if (m.textureId != Messages.NULL_UUID) {
                        handleRebakeAvatarTextures(m.textureId)
                    }
                }

                is Incoming.SoundTrigger -> {
                    if (isMuted(m.objectId, propertyFlag = MuteFlags.OBJECT_SOUNDS) ||
                        (m.parentId != MuteListCodec.NULL_UUID && isMuted(m.parentId, propertyFlag = MuteFlags.OBJECT_SOUNDS)) ||
                        isMuted(m.ownerId, propertyFlag = MuteFlags.OBJECT_SOUNDS)
                    ) {
                        return
                    }
                    _soundEvents.tryEmit(app.linkpoint.core.audio.SoundEvent.Trigger(m.soundId, m.objectId, m.ownerId, app.linkpoint.core.scene.Vec3(m.position[0], m.position[1], m.position[2]), m.gain.coerceIn(0f, 1f)))
                }

                is Incoming.AttachedSound -> {
                    if (isMuted(m.objectId, propertyFlag = MuteFlags.OBJECT_SOUNDS) || isMuted(m.ownerId, propertyFlag = MuteFlags.OBJECT_SOUNDS)) return
                    _soundEvents.tryEmit(app.linkpoint.core.audio.SoundEvent.Attached(m.soundId, m.objectId, m.gain.coerceIn(0f, 1f), m.flags))
                }

                is Incoming.AttachedSoundGainChange -> {
                    if (isMuted(m.objectId, propertyFlag = MuteFlags.OBJECT_SOUNDS)) return
                    _soundEvents.tryEmit(app.linkpoint.core.audio.SoundEvent.GainChange(m.objectId, m.gain.coerceIn(0f, 1f)))
                }

                is Incoming.PreloadSound -> {
                    val allowed = m.entries.filterNot { (objId, ownerId, _) ->
                        isMuted(objId, propertyFlag = MuteFlags.OBJECT_SOUNDS) || isMuted(ownerId, propertyFlag = MuteFlags.OBJECT_SOUNDS)
                    }
                    if (allowed.isNotEmpty()) {
                        _soundEvents.tryEmit(app.linkpoint.core.audio.SoundEvent.Preload(allowed.map { it.third }.distinct()))
                    }
                }

                is Incoming.ViewerEffect -> onViewerEffect(m)

                is Incoming.ParcelMediaUpdate -> {
                    val id = m.mediaId.takeIf { it.mostSignificantBits != 0L || it.leastSignificantBits != 0L }
                    _parcelMedia.value = if (m.url.isBlank() && id == null) null else ParcelMedia(m.url, id, m.autoScale, mediaType(m.type), m.description, m.width, m.height, m.loop)
                }

                is Incoming.ParcelMediaCommand -> applyMediaCommand(m)

                is Incoming.GenericStreaming -> onGenericStreaming(m)

                is Incoming.DirPlacesReply,
                is Incoming.DirLandReply,
                is Incoming.DirPeopleReply,
                is Incoming.DirEventsReply,
                is Incoming.DirGroupsReply,
                is Incoming.DirClassifiedReply,
                -> applyDirReply(m)

                is Incoming.ParcelAccessListReply -> {
                    val isAllowExperience = (m.flags and ParcelAccessFlags.ALLOW_EXPERIENCE) != 0L
                    val isBlockExperience = (m.flags and ParcelAccessFlags.BLOCK_EXPERIENCE) != 0L
                    val isBan = (m.flags and ParcelAccessFlags.BAN) != 0L
                    val isAccess = (m.flags and ParcelAccessFlags.ACCESS) != 0L

                    if (isAllowExperience || isBlockExperience) {
                        val expIds = m.entries
                            .map { it.agentId }
                            .filter { it != Messages.NULL_UUID }
                            .distinct()
                        synchronized(experienceSummariesLock) {
                            _parcelExperiences.update { cur ->
                                val base = if (cur.parcelLocalId != m.localId) {
                                    cur.copy(
                                        parcelLocalId = m.localId,
                                        allowedIds = emptyList(),
                                        blockedIds = emptyList(),
                                    )
                                } else {
                                    cur
                                }
                                base.copy(
                                    parcelLocalId = m.localId,
                                    allowedIds = if (isAllowExperience) expIds else base.allowedIds,
                                    blockedIds = if (isBlockExperience) expIds else base.blockedIds,
                                    summaries = experienceSummaryCache.toMap(),
                                    loading = false,
                                    loaded = true,
                                    error = null,
                                )
                            }
                        }
                        if (expIds.isNotEmpty() && !_capabilities.value["GetExperienceInfo"].isNullOrBlank()) {
                            val _ = scope.launch(Dispatchers.IO) {
                                fetchUncachedExperienceSummaries(expIds)
                            }
                        }
                    }

                    if (isBan || isAccess) {
                        val resolved = m.entries.map { e -> e.copy(name = names[e.agentId] ?: e.name) }
                        if (isBan) {
                            _parcelBannedList.value = resolved
                        }
                        if (isAccess) {
                            _parcelAllowedList.value = resolved
                        }
                        requestNames(resolved.map { it.agentId })
                    }
                }

                is Incoming.ParcelObjectOwnersReply -> {
                    val resolved = m.owners
                        .map { o ->
                            val cachedName = if (o.isGroupOwned) resolveGroupNameOrNull(o.ownerId) else names[o.ownerId]
                            if (!cachedName.isNullOrBlank()) o.copy(name = cachedName) else o
                        }
                        .sortedByDescending { it.count }
                    _parcelObjectOwners.value = resolved
                    val residentIds = resolved.filter { !it.isGroupOwned && it.name.isBlank() }.map { it.ownerId }
                    val groupIds = resolved.filter { it.isGroupOwned && it.name.isBlank() }.map { it.ownerId }
                    if (residentIds.isNotEmpty()) requestNames(residentIds)
                    if (groupIds.isNotEmpty()) requestGroupNames(groupIds)
                }

                is Incoming.MuteListUpdate -> onMuteListUpdate(m)

                is Incoming.UseCachedMuteList -> onUseCachedMuteList(m)

                is Incoming.GenericMessage -> onGenericMessage(m)

                is Incoming.RequestXfer -> {
                    if (!terrainRawXferManager.onRequestXfer(m)) {
                        if (!udpAssetUploader.onRequestXfer(m)) {
                            val _ = onTerrainUploadRequestXfer(m)
                        }
                    }
                }

                is Incoming.ConfirmXferPacket -> {
                    if (!terrainRawXferManager.onConfirmXferPacket(m)) {
                        if (!udpAssetUploader.onConfirmXferPacket(m)) {
                            val _ = onTerrainUploadConfirmXferPacket(m)
                        }
                    }
                }

                is Incoming.SendXferPacket -> {
                    if (!terrainRawXferManager.onSendXferPacket(m)) {
                        onSendXferPacket(m)
                    }
                }

                is Incoming.InitiateDownload -> {
                    if (!terrainRawXferManager.onInitiateDownload(m)) {
                        onInitiateDownload(m)
                    }
                }

                is Incoming.TransferInfo -> onTransferInfo(m)

                is Incoming.TransferPacket -> onTransferPacket(m)

                is Incoming.TransferAbort -> onTransferAbort(m)

                is Incoming.ImageData -> onImageData(m)

                is Incoming.ImagePacket -> onImagePacket(m)

                is Incoming.ImageNotInDatabase -> onImageNotInDatabase(m)

                is Incoming.AbortXfer -> {
                    val _ = terrainRawXferManager.onAbortXfer(m)
                    val _ = udpAssetUploader.onAbortXfer(m)
                    onTerrainAbortXfer(m)
                    activeMuteXfers.remove(m.xferId)?.timeoutJob?.cancel()
                    val abortedTask = activeTaskInvXfers.remove(m.xferId)
                    if (abortedTask != null) {
                        abortedTask.timeoutJob?.cancel()
                        putTaskInventoryState(
                            abortedTask.taskId,
                            TaskInventoryLoadState.Failed("Simulator aborted task inventory transfer (code ${m.result})."),
                        )
                    }
                }

                is Incoming.ReplyTaskInventory -> onReplyTaskInventory(m)

                is Incoming.ScriptRunningReply -> {
                    synchronized(scriptRunningStatesLock) {
                        val key = m.objectId to m.itemId
                        val prev = scriptRunningStatesBacking[key]
                        val resolvedTarget = when {
                            m.mono -> ScriptTarget.MONO
                            prev?.target == ScriptTarget.SLUA -> ScriptTarget.SLUA
                            else -> ScriptTarget.LSL2
                        }
                        val status = ScriptRunStatus(
                            objectId = m.objectId,
                            itemId = m.itemId,
                            running = m.running,
                            mono = m.mono,
                            target = resolvedTarget,
                        )
                        scriptRunningStatesBacking[key] = status
                        _scriptRunningStates.value = scriptRunningStatesBacking.toMap()
                    }
                }

                is Incoming.AvatarNotesReply -> notesWaits.remove(m.targetId)?.complete(m.notes)

                is Incoming.AvatarPicksReply -> picksWaits.remove(m.targetId)?.complete(m.picks)

                is Incoming.PickInfoReply -> pickDetailWaits.remove(m.detail.pickId)?.complete(m.detail)

                is Incoming.AvatarClassifiedReply -> classifiedsWaits.remove(m.targetId)?.complete(m.classifieds)

                is Incoming.ClassifiedInfoReply -> classifiedDetailWaits.remove(m.detail.classifiedId)?.complete(m.detail)

                is Incoming.RegionInfo -> {
                    _region.update { existing ->
                        RegionInfo(
                            name = m.simName.ifBlank { existing?.name },
                            access = m.simAccess,
                            handle = existing?.handle ?: 0L,
                            waterHeight = m.waterHeight,
                            terrain = existing?.terrain,
                            simOwner = existing?.simOwner,
                            isEstateManager = existing?.isEstateManager ?: false,
                            regionId = existing?.regionId,
                            regionFlags = m.regionFlags,
                            regionFlagsExtended = if (m.regionFlagsExtended != 0L) m.regionFlagsExtended else existing?.regionFlagsExtended ?: 0L,
                            estateId = m.estateId,
                            maxAgents = m.effectiveMaxAgents,
                            objectBonusFactor = m.objectBonusFactor,
                            parentEstateId = m.parentEstateId,
                            billableFactor = m.billableFactor,
                            terrainRaiseLimit = m.terrainRaiseLimit,
                            terrainLowerLimit = m.terrainLowerLimit,
                            pricePerMeter = m.pricePerMeter,
                            useEstateSun = m.useEstateSun,
                            sunHour = m.sunHour,
                            productSku = m.productSku,
                            productName = m.productName,
                            hardMaxAgents = m.hardMaxAgents,
                            hardMaxObjects = m.hardMaxObjects,
                            regionSizeX = existing?.regionSizeX ?: activeRegionSizeX,
                            regionSizeY = existing?.regionSizeY ?: activeRegionSizeY,
                        )
                    }
                }

                is Incoming.EstateOwnerMessage -> handleEstateOwnerReply(m.reply)

                is Incoming.EstateCovenantReply -> {
                    _estateCovenant.value = m.info
                    if (m.info.estateOwnerId != UUID(0, 0)) requestNames(listOf(m.info.estateOwnerId))
                }

                is Incoming.TelehubInfo -> handleTelehubInfoInternal(m)

                is Incoming.LandStatReply -> {
                    synchronized(landStatLock) {
                        val current = _landStatReport.value
                        if (m.reportType != current.reportType) {
                            if (current.isLoading) {
                                return
                            }
                            landStatEntriesByKey.clear()
                        }
                        for (entry in m.entries) {
                            val key = if (entry.taskId != Messages.NULL_UUID) {
                                "u:${entry.taskId}"
                            } else {
                                "l:${entry.taskLocalId}:${entry.taskName}"
                            }
                            landStatEntriesByKey[key] = entry
                        }
                        val accumulated = landStatEntriesByKey.values.toList()
                        val done = m.totalObjectCount == 0 || m.entries.isEmpty() || accumulated.size >= m.totalObjectCount
                        _landStatReport.value = LandStatReportState(
                            reportType = m.reportType,
                            requestFlags = m.requestFlags,
                            entries = accumulated,
                            totalObjectCount = maxOf(m.totalObjectCount, accumulated.size),
                            isLoading = !done,
                            hasReceivedReply = true,
                        )
                    }
                }

                is Incoming.GroupProfileReply -> {
                    synchronized(groupProfilesLock) {
                        groupProfilesBacking[m.profile.groupId] = m.profile
                        _groupProfiles.value = groupProfilesBacking.toMap()
                    }
                    if (m.profile.groupId != UUID(0, 0) && m.profile.name.isNotBlank()) {
                        applyGroupNames(mapOf(m.profile.groupId to m.profile.name))
                    }
                    if (m.profile.powersMask != 0L) {
                        _groups.update { list ->
                            list.map { g ->
                                if (g.id == m.profile.groupId && g.powers == 0L) {
                                    g.copy(powers = m.profile.powersMask)
                                } else {
                                    g
                                }
                            }
                        }
                    }
                    groupProfileWaits.remove(m.profile.groupId)?.complete(m.profile)
                }

                is Incoming.GroupTitlesReply -> {
                    val expectedReq = activeTitleRequests[m.groupId]
                    if (expectedReq == null || expectedReq == m.requestId) {
                        synchronized(groupTitlesLock) {
                            groupTitlesBacking[m.groupId] = m.titles
                            _groupTitles.value = groupTitlesBacking.toMap()
                        }
                        val selectedTitle = m.titles.firstOrNull { it.selected }?.title
                        if (!selectedTitle.isNullOrBlank()) {
                            synchronized(groupProfilesLock) {
                                val existing = groupProfilesBacking[m.groupId]
                                if (existing != null) {
                                    groupProfilesBacking[m.groupId] = existing.copy(memberTitle = selectedTitle)
                                    _groupProfiles.value = groupProfilesBacking.toMap()
                                }
                            }
                        }
                    }
                }

                is Incoming.GroupMembersReply -> handleGroupMembersReply(m)

                is Incoming.GroupRoleDataReply -> handleGroupRoleDataReply(m)

                is Incoming.GroupRoleMembersReply -> groupAdmin.onGroupRoleMembersReply(m)

                is Incoming.CreateGroupReply -> groupAdmin.onCreateGroupReply(m)

                is Incoming.PlacesReply -> {
                    if (!landHoldingsController.onPlacesReply(m)) {
                        groupLandAccounting.onPlacesReply(m)
                    }
                }

                is Incoming.GroupAccountSummaryReply -> groupLandAccounting.onGroupAccountSummaryReply(m)

                is Incoming.GroupAccountDetailsReply -> groupLandAccounting.onGroupAccountDetailsReply(m)

                is Incoming.GroupAccountTransactionsReply -> groupLandAccounting.onGroupAccountTransactionsReply(m)

                is Incoming.EjectGroupMemberReply -> {
                    ejectGroupWaits.remove(m.groupId)?.complete(m.success)
                    if (!m.success) {
                        _notices.tryEmit(ViewerNotice.Error("Could not eject member from group", typedReason = SessionNoticeReason.GroupEjectFailed))
                    }
                }

                is Incoming.GroupNoticesListReply -> {
                    val sorted = m.notices.sortedByDescending { n -> n.timestamp }
                    synchronized(groupNoticeSummariesLock) {
                        groupNoticeSummariesBacking[m.groupId] = sorted
                        _groupNoticeSummaries.value = groupNoticeSummariesBacking.toMap()
                    }
                }

                is Incoming.JoinGroupReply -> {
                    joinGroupWaits.remove(m.groupId)?.complete(m.success)
                    if (m.success) {
                        val selfId = agentIdBacking
                        val sid = sessionIdBacking
                        if (_state.value == ConnectionState.CONNECTED && selfId != null && sid != null) {
                            circuit?.send(Messages.agentDataUpdateRequest(selfId, sid))
                        }
                        val label = groupNames[m.groupId] ?: _groupProfiles.value[m.groupId]?.name ?: "group"
                        system("Joined $label")
                    } else {
                        _notices.tryEmit(ViewerNotice.Error("Could not join group", typedReason = SessionNoticeReason.GroupJoinFailed))
                    }
                }

                is Incoming.ParcelInfoReply -> {
                    parcelInfoWaits.remove(m.info.parcelId)?.complete(m.info)
                }

                is Incoming.EventInfoReply -> {
                    eventInfoWaits.remove(m.info.eventId)?.complete(m.info)
                }

                is Incoming.LeaveGroupReply -> {
                    if (m.success) {
                        if (_state.value == ConnectionState.CONNECTED) leaveGroupSession(m.groupId)
                        synchronized(groupProfilesLock) {
                            if (groupProfilesBacking.remove(m.groupId) != null) {
                                _groupProfiles.value = groupProfilesBacking.toMap()
                            }
                        }
                        synchronized(groupNoticeSummariesLock) {
                            if (groupNoticeSummariesBacking.remove(m.groupId) != null) {
                                _groupNoticeSummaries.value = groupNoticeSummariesBacking.toMap()
                            }
                        }
                        synchronized(groupTitlesLock) {
                            if (groupTitlesBacking.remove(m.groupId) != null) {
                                _groupTitles.value = groupTitlesBacking.toMap()
                            }
                        }
                        activeTitleRequests.remove(m.groupId)
                        synchronized(memberRosterPublishLock) {
                            val _ = dirtyMemberGroups.remove(m.groupId)
                            activeMemberRequests.remove(m.groupId)?.let { val _ = memberBuffers.remove(it) }
                            val _ = groupMembersBacking.remove(m.groupId)
                            _groupMembers.value = groupMembersBacking.toMap()
                        }
                        cancelGroupMembersFlushIfIdle()
                        synchronized(roleRosterPublishLock) {
                            val _ = dirtyRoleGroups.remove(m.groupId)
                            activeRoleRequests.remove(m.groupId)?.let { val _ = roleBuffers.remove(it) }
                            val _ = groupRolesBacking.remove(m.groupId)
                            _groupRoles.value = groupRolesBacking.toMap()
                        }
                        cancelGroupRolesFlushIfIdle()
                        groupAdmin.clearGroup(m.groupId)
                        groupLandAccounting.clearGroup(m.groupId)
                        if (_activeGroupId.value == m.groupId) _activeGroupId.value = null
                        // Publish group removal last so observers awaiting _groups never see stale dependent caches.
                        _groups.update { list -> list.filterNot { it.id == m.groupId } }
                        system("Left group")
                    } else {
                        _notices.tryEmit(ViewerNotice.Error("Could not leave group", typedReason = SessionNoticeReason.GroupLeaveFailed))
                    }
                }

                is Incoming.TerminateFriendship -> {
                    val exId = m.exFriendId
                    val exName = names[exId] ?: _friends.value.firstOrNull { it.id == exId }?.name ?: "Resident"
                    // Clear dependent tracking state before publishing friend removal.
                    pruneFriendLocations(listOf(exId))
                    _trackedFriendLocation.update { tracked -> if (tracked?.friendId == exId) null else tracked }
                    _friends.update { list -> list.filterNot { it.id == exId } }
                    system("Friendship with $exName ended")
                }

                is Incoming.ChangeUserRights -> {
                    val revokedMapIds = ArrayList<UUID>()
                    _friends.update { list ->
                        list.map { f ->
                            var given = f.rightsGiven
                            var has = f.rightsHas
                            val self = agentIdBacking
                            for ((relatedId, mask) in m.rights) {
                                if (self != null && m.agentId == self && relatedId == f.id) {
                                    given = mask
                                } else if (self != null && m.agentId == f.id && relatedId == self) {
                                    has = mask
                                } else if (relatedId == f.id) {
                                    given = mask
                                }
                            }
                            if ((f.rightsHas and FriendRights.MAP) != 0 && (has and FriendRights.MAP) == 0) {
                                val _ = revokedMapIds.add(f.id)
                            }
                            if (given != f.rightsGiven || has != f.rightsHas) f.copy(rightsGiven = given, rightsHas = has) else f
                        }
                    }
                    if (revokedMapIds.isNotEmpty()) {
                        pruneFriendLocations(revokedMapIds)
                        _trackedFriendLocation.update { tracked ->
                            if (tracked != null && tracked.friendId in revokedMapIds) {
                                tracked.copy(
                                    status = TrackedFriendLocation.Status.UNAVAILABLE,
                                    globalX = 0.0,
                                    globalY = 0.0,
                                    gridX = 0,
                                    gridY = 0,
                                    regionHandle = 0L,
                                    updatedAtMs = System.currentTimeMillis(),
                                )
                            } else {
                                tracked
                            }
                        }
                    }
                }

                is Incoming.UpdateCreateInventoryItem -> {
                    if (m.simApproved) {
                        if (m.items.isNotEmpty()) {
                            val newlyDeliveredIds = if (m.agentId == agentIdBacking) {
                                recordIncomingOfferDelivery(
                                    folders = emptyList(),
                                    items = m.items,
                                    transactionId = m.transactionId,
                                )
                            } else {
                                emptyList()
                            }
                            resolveLiveInventoryDelivery(
                                folders = emptyList(),
                                items = m.items,
                                callbackIds = m.callbackIds,
                                transactionId = m.transactionId,
                            )
                            trashPendingDeclinedOffers(newlyDeliveredIds, fromFetchedInventory = false)
                        }
                    } else {
                        rejectLiveInventoryDelivery(
                            items = m.items,
                            callbackIds = m.callbackIds,
                            transactionId = m.transactionId,
                        )
                    }
                    resolvePendingLinkRequests(m)
                }

                is Incoming.BulkUpdateInventory -> {
                    if (m.folders.isNotEmpty() || m.items.isNotEmpty()) {
                        val newlyDeliveredIds = if (m.agentId == agentIdBacking) {
                            recordIncomingOfferDelivery(
                                folders = m.folders,
                                items = m.items,
                                transactionId = m.transactionId,
                            )
                        } else {
                            emptyList()
                        }
                        resolveLiveInventoryDelivery(
                            folders = m.folders,
                            items = m.items,
                            callbackIds = m.callbackIds,
                            transactionId = m.transactionId,
                        )
                        trashPendingDeclinedOffers(newlyDeliveredIds, fromFetchedInventory = false)
                    }
                }

                is Incoming.RemoveInventoryItem -> {
                    if (m.agentId == agentIdBacking && m.itemIds.isNotEmpty()) {
                        val removedSet = m.itemIds.toSet()
                        for (itemId in removedSet) {
                            pendingNoCopyRezzes.remove(itemId)?.reconcileJob?.cancel()
                        }
                        updateInventoryState { st, index ->
                            var changed = false
                            for (itemId in removedSet) {
                                if (index.remove(itemId) != null) changed = true
                            }
                            val updatedItems = st.items.mapValues { (_, list) ->
                                if (list.any { it.id in removedSet }) {
                                    changed = true
                                    list.filterNot { it.id in removedSet }
                                } else {
                                    list
                                }
                            }
                            if (changed) st.copy(items = updatedItems) else st
                        }
                    }
                }

                is Incoming.AssetUploadComplete -> {
                    udpAssetUploader.onAssetUploadComplete(m)
                }

                is Incoming.DeRezAck -> {
                    val pending = pendingDeRezFolders.remove(m.transactionId)
                    if (!m.success) {
                        val actionLabel = when (pending?.destFolderType) {
                            14 -> "move object to Trash"
                            16 -> "return object"
                            6 -> "take object"
                            else -> "derez object"
                        }
                        system("Could not $actionLabel: simulator rejected the request.")
                    } else if (pending?.refreshLocalFolder != false) {
                        val folderType = pending?.destFolderType ?: 6
                        val target = pending?.destFolderId
                            ?: _inventory.value.personalSystemFolderId(folderType)
                            ?: _inventory.value.rootId
                        if (target != null && target != Messages.NULL_UUID) {
                            markInventoryFolderStale(target)
                            scope.launch {
                                try {
                                    fetchInventoryFolder(target, force = true)
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (_: Throwable) {
                                    // Best-effort refresh; folder remains marked stale for next open.
                                }
                            }
                        }
                    }
                }

                is Incoming.InventoryDescendents -> onInventoryDescendents(m)

                is Incoming.SetFollowCamProperties -> {
                    synchronized(followCamLock) {
                        _followCam.value = followCamStack.applyProperties(m.objectId, m.properties)
                    }
                }

                is Incoming.ClearFollowCamProperties -> {
                    synchronized(followCamLock) {
                        _followCam.value = followCamStack.clearObject(m.objectId)
                    }
                }

                is Incoming.CameraConstraint -> {
                    val plane = m.plane
                    val normalLen = plane.normalLength()
                    _cameraConstraintPlane.value = if (normalLen.isFinite() && normalLen > 1e-6f) plane else null
                }

                is Incoming.Unhandled -> Unit
            }
        }
    }

    private fun onGenericStreaming(m: Incoming.GenericStreaming) {
        with(session) {
            if (m.method != METHOD_GLTF_MATERIAL_OVERRIDE) {
                unknownStreamingMethods += m.method
                return
            }
            try {
                scene.applyOverride(parseOverridePayload(m.data))
            } catch (_: IllegalArgumentException) {
                // Malformed override payload: drop it, apply nothing.
            }
        }
    }

    /** Fetch offline IMs once per login via ReadOfflineMsgs; UDP fallback on any failure. */
    suspend fun fetchOfflineMsgs(caps: Map<String, String>) {
        with(session) {
            if (!offlineMsgsFetched.compareAndSet(false, true)) return
            val url = caps["ReadOfflineMsgs"]
            if (url.isNullOrBlank()) {
                circuit?.send(Messages.retrieveInstantMessages(agentId, sessionId))
                return
            }
            val resp = runCatching {
                http.get(url, headers = mapOf("Accept" to "application/llsd+xml"))
            }.getOrNull()
            if (resp == null || resp.status !in 200..299) {
                circuit?.send(Messages.retrieveInstantMessages(agentId, sessionId))
                return
            }
            val msgs = runCatching { OfflineImParser.parseXml(resp.body) }.getOrDefault(emptyList())
            for (m in msgs) {
                val propFlag = if (
                    m.dialog == ImDialog.MESSAGE_FROM_AGENT ||
                    m.dialog == ImDialog.SESSION_INVITE ||
                    m.dialog == ImDialog.SESSION_SEND ||
                    m.dialog == ImDialog.MESSAGE_FROM_OBJECT
                ) {
                    MuteFlags.TEXT_CHAT
                } else {
                    0L
                }
                val exemptLinden = m.dialog != ImDialog.MESSAGE_FROM_OBJECT && MuteListCodec.isLinden(m.fromName)
                if (!seenOfflineImKeys.add(offlineImKey(m))) continue
                if (!exemptLinden && isMuted(m.fromAgentId, m.fromName, propFlag)) {
                    if (m.dialog == ImDialog.INVENTORY_OFFERED || m.dialog == ImDialog.TASK_INVENTORY_OFFERED) {
                        autoDeclineInventoryOffer(m)
                    }
                    continue
                }
                onInstantMessage(m)
            }
        }
    }

    fun requestOfflineMsgsUdpFallback() {
        with(session) {
            if (!offlineMsgsFetched.compareAndSet(false, true)) return
            circuit?.send(Messages.retrieveInstantMessages(agentId, sessionId))
        }
    }

    /**
     * Enables or disables Second Life 26.5 server-side one-to-one direct message history sync
     * independently of local `ChatLogStore` logging.
     */
    fun setServerDmSyncEnabled(enabled: Boolean) {
        with(session) {
            var shouldLaunchHydration = false
            synchronized(serverDmCacheLock) {
                val previous = _serverDmSyncEnabled.value
                _serverDmSyncEnabled.value = enabled
                if (!enabled) {
                    serverDmFetched.set(false)
                    cancelAndClearServerDmHistoryLocked()
                    _chat.update { current ->
                        current.filterNot { it.isHistorical && it.serverMessageId != null }
                    }
                } else if (!previous && _state.value == ConnectionState.CONNECTED) {
                    shouldLaunchHydration = true
                }
            }
            if (shouldLaunchHydration) {
                val caps = gridCapabilityProfile.value.capabilities
                if (caps.isNotEmpty()) {
                    launchServerDmHistoryHydration(caps)
                }
            }
        }
    }

    fun configureConnectedForServerDmTest(
        agentId: UUID,
        mutedIds: Set<UUID> = emptySet(),
        capabilities: Map<String, String> = emptyMap(),
    ) {
        with(session) {
            agentIdBacking = agentId
            _state.value = ConnectionState.CONNECTED
            _mutedIds.value = mutedIds
            if (capabilities.isNotEmpty()) {
                _capabilities.value = capabilities
                _gridCapabilityProfile.value = _gridCapabilityProfile.value.copy(capabilities = capabilities)
            }
        }
    }

    fun launchServerDmHistoryHydration(caps: Map<String, String>) {
        with(session) {
            if (!_serverDmSyncEnabled.value) return
            val conversationsUrl = caps[Caps.CAP_PERSISTENT_CHAT_CONVERSATIONS]?.takeIf { it.isNotBlank() } ?: return
            val historyUrl = caps[Caps.CAP_PERSISTENT_CHAT_HISTORY]?.takeIf { it.isNotBlank() } ?: return
            if (!serverDmFetched.compareAndSet(false, true)) return
            val me = agentIdBacking ?: return
            if (me == Messages.NULL_UUID) return

            val job = scope.launch(Dispatchers.IO) {
                fetchInitialServerDmHistory(
                    conversationsUrl = conversationsUrl,
                    historyUrl = historyUrl,
                    me = me,
                )
            }
            synchronized(serverDmJobLock) {
                serverDmHistoryJob?.cancel()
                serverDmHistoryJob = job
            }
        }
    }

    suspend fun fetchInitialServerDmHistory(
        conversationsUrl: String,
        historyUrl: String,
        me: UUID,
    ) {
        with(session) {
            val summaries = ServerDmHistoryClient.fetchConversationSummaries(
                http = http,
                conversationsUrl = conversationsUrl,
                agentId = me,
                endpointPolicy = endpointPolicy,
                maxResponseBytes = Caps.MAX_CAPABILITY_RESPONSE_BYTES,
            ) ?: return
            if (!_serverDmSyncEnabled.value || _state.value != ConnectionState.CONNECTED || agentIdBacking != me) return

            val defaults = tierDefaults
            val maxInitialThreads = defaults.serverDmInitialPrefetchThreads.coerceAtLeast(1)
            val pageLimit = defaults.serverDmPageLimit.coerceIn(1, ServerDmHistoryClient.DEFAULT_PAGE_LIMIT)

            val ordered = summaries
                .asSequence()
                .filterNot { isMuted(it.residentId, "", MuteFlags.TEXT_CHAT) }
                .sortedByDescending { it.lastMsgKey }
                .take(maxInitialThreads)
                .toList()
            if (ordered.isEmpty()) return

            val semaphore = Semaphore(SERVER_DM_FETCH_CONCURRENCY)
            val fetchedPages = coroutineScope {
                ordered.map { summary ->
                    async {
                        semaphore.withPermit {
                            if (!_serverDmSyncEnabled.value || _state.value != ConnectionState.CONNECTED || agentIdBacking != me) {
                                return@withPermit null
                            }
                            try {
                                ServerDmHistoryClient.fetchHistoryPage(
                                    http = http,
                                    historyUrl = historyUrl,
                                    agentId = me,
                                    residentId = summary.residentId,
                                    beforeMsgId = null,
                                    limit = pageLimit,
                                    endpointPolicy = endpointPolicy,
                                    maxResponseBytes = Caps.MAX_CAPABILITY_RESPONSE_BYTES,
                                )
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Throwable) {
                                null
                            }
                        }
                    }
                }.awaitAll().filterNotNull()
            }
            if (!_serverDmSyncEnabled.value || _state.value != ConnectionState.CONNECTED || agentIdBacking != me) return
            if (fetchedPages.isNotEmpty()) {
                // Apply oldest-to-newest so the most recent conversation lands at the MRU end.
                applyServerDmHistoryPages(me, fetchedPages.asReversed())
            }
        }
    }

    /**
     * Ensures at least the initial server DM history page has been fetched for [residentId] when
     * the resident opens a direct message thread.
     */
    fun ensureServerDmThreadLoaded(residentId: UUID) {
        with(session) {
            if (!_serverDmSyncEnabled.value) return
            if (_state.value != ConnectionState.CONNECTED) return
            val alreadyLoaded = synchronized(serverDmCacheLock) {
                val existing = serverDmHistoryBacking.remove(residentId)
                if (existing != null) {
                    serverDmHistoryBacking[residentId] = existing
                    true
                } else {
                    residentId in serverDmTerminalPeers
                }
            }
            if (alreadyLoaded) return
            requestServerDmPage(residentId = residentId, beforeMsgId = null)
        }
    }

    /**
     * Fetches the next older page of server DM history for [residentId] using the stored cursor.
     * No-ops cleanly if server sync is disabled, capability is unavailable, or history is exhausted.
     */
    fun requestOlderServerDmPage(residentId: UUID) {
        with(session) {
            if (!_serverDmSyncEnabled.value) return
            if (_state.value != ConnectionState.CONNECTED) return
            val cursor = synchronized(serverDmCacheLock) {
                if (residentId in serverDmTerminalPeers) return
                val existing = serverDmHistoryBacking.remove(residentId)
                if (existing != null) {
                    serverDmHistoryBacking[residentId] = existing
                }
                serverDmCursors[residentId]
            }
            requestServerDmPage(residentId = residentId, beforeMsgId = cursor)
        }
    }

    private fun requestServerDmPage(residentId: UUID, beforeMsgId: String?) {
        with(session) {
            val me = agentId
            if (me == Messages.NULL_UUID || residentId == Messages.NULL_UUID || residentId == me) return
            if (isMuted(residentId, "", MuteFlags.TEXT_CHAT)) return
            val historyUrl = gridCapabilityProfile.value.capability(Caps.CAP_PERSISTENT_CHAT_HISTORY) ?: return
            if (serverDmPageJobs[residentId]?.isActive == true) return

            val pageLimit = tierDefaults.serverDmPageLimit.coerceIn(1, ServerDmHistoryClient.DEFAULT_PAGE_LIMIT)
            _serverDmLoadingPeers.update { it + residentId }
            val job = scope.launch(Dispatchers.IO) {
                try {
                    val page = ServerDmHistoryClient.fetchHistoryPage(
                        http = http,
                        historyUrl = historyUrl,
                        agentId = me,
                        residentId = residentId,
                        beforeMsgId = beforeMsgId,
                        limit = pageLimit,
                        endpointPolicy = endpointPolicy,
                        maxResponseBytes = Caps.MAX_CAPABILITY_RESPONSE_BYTES,
                    )
                    if (page != null && _serverDmSyncEnabled.value && _state.value == ConnectionState.CONNECTED && agentId == me) {
                        applyServerDmHistoryPage(me, page)
                    }
                } finally {
                    _serverDmLoadingPeers.update { it - residentId }
                    val _ = serverDmPageJobs.remove(residentId)
                }
            }
            serverDmPageJobs[residentId] = job
        }
    }

    private fun activeInFlightServerDmPeers(): Set<UUID> {
        with(session) {
            if (serverDmPageJobs.isEmpty()) return emptySet()
            val active = HashSet<UUID>()
            for ((peerId, job) in serverDmPageJobs) {
                if (job.isActive) {
                    val _ = active.add(peerId)
                }
            }
            return active
        }
    }

    private fun enforceServerDmHistoryCapsLocked(
        maxPeers: Int,
        maxMessagesPerPeer: Int,
        maxTotalMessages: Int,
        protectedPeers: Set<UUID>,
        evictedPeersOut: MutableSet<UUID>,
    ): Boolean {
        with(session) {
            var modified = false

            // 1. Enforce per-peer message cap (keep newest messages).
            val iterator = serverDmHistoryBacking.entries.iterator()
            while (iterator.hasNext()) {
                val entry = iterator.next()
                val msgs = entry.value
                if (msgs.size > maxMessagesPerPeer) {
                    val _ = entry.setValue(msgs.takeLast(maxMessagesPerPeer))
                    modified = true
                }
            }

            // 2. Enforce peer count LRU cap (prefer evicting non-in-flight peers first).
            while (serverDmHistoryBacking.size > maxPeers) {
                val victim = serverDmHistoryBacking.keys.firstOrNull { it !in protectedPeers }
                    ?: serverDmHistoryBacking.keys.firstOrNull()
                    ?: break
                val _ = serverDmHistoryBacking.remove(victim)
                val _ = evictedPeersOut.add(victim)
                modified = true
            }

            // 3. Enforce total message cap across all retained peers.
            var totalMessages = serverDmHistoryBacking.values.sumOf { it.size }
            while (totalMessages > maxTotalMessages && serverDmHistoryBacking.isNotEmpty()) {
                val nonEmptyCount = serverDmHistoryBacking.values.count { it.isNotEmpty() }
                if (nonEmptyCount <= 1) {
                    val onlyPeer = serverDmHistoryBacking.entries.firstOrNull { it.value.isNotEmpty() } ?: break
                    val trimmed = onlyPeer.value.takeLast(maxTotalMessages)
                    totalMessages -= (onlyPeer.value.size - trimmed.size)
                    val _ = onlyPeer.setValue(trimmed)
                    modified = true
                    break
                }
                val victim = serverDmHistoryBacking.entries
                    .firstOrNull { (peerId, msgs) -> msgs.isNotEmpty() && peerId !in protectedPeers }
                    ?.key
                    ?: serverDmHistoryBacking.entries.firstOrNull { (_, msgs) -> msgs.isNotEmpty() }?.key
                    ?: break
                val removed = serverDmHistoryBacking.remove(victim) ?: break
                totalMessages -= removed.size
                val _ = evictedPeersOut.add(victim)
                modified = true
            }

            return modified
        }
    }

    private fun removeEvictedServerDmCompanionMetadataLocked(evictedPeers: Set<UUID>) {
        with(session) {
            if (evictedPeers.isEmpty()) return
            for (peerId in evictedPeers) {
                val _ = serverDmCursors.remove(peerId)
                val _ = serverDmTerminalPeers.remove(peerId)
            }
        }
    }

    fun trimServerDmHistoryToCaps(defaults: DeviceTierDefaults) {
        with(session) {
            val maxPeers = defaults.serverDmMaxRetainedPeers.coerceAtLeast(1)
            val maxMessagesPerPeer = defaults.serverDmMaxMessagesPerPeer.coerceAtLeast(1)
            val maxTotalMessages = defaults.serverDmMaxTotalMessages.coerceAtLeast(1)
            val protectedPeers = activeInFlightServerDmPeers()
            synchronized(serverDmCacheLock) {
                if (serverDmHistoryBacking.isEmpty()) return
                val evictedPeers = HashSet<UUID>()
                val changed = enforceServerDmHistoryCapsLocked(
                    maxPeers = maxPeers,
                    maxMessagesPerPeer = maxMessagesPerPeer,
                    maxTotalMessages = maxTotalMessages,
                    protectedPeers = protectedPeers,
                    evictedPeersOut = evictedPeers,
                )
                if (evictedPeers.isNotEmpty()) {
                    removeEvictedServerDmCompanionMetadataLocked(evictedPeers)
                    _serverDmHasMore.update { it - evictedPeers }
                }
                if (changed) {
                    _serverDmHistory.value = LinkedHashMap(serverDmHistoryBacking)
                }
            }
        }
    }

    fun trimServerDmCaches(tier: MemoryTrimTier) {
        with(session) {
            val protectedPeers = activeInFlightServerDmPeers()
            synchronized(serverDmCacheLock) {
                when (tier) {
                    MemoryTrimTier.MODERATE -> {
                        if (serverDmHistoryBacking.isEmpty()) return
                        val targetPeers = (serverDmHistoryBacking.size / 2).coerceAtLeast(1)
                        val evictedPeers = HashSet<UUID>()
                        while (serverDmHistoryBacking.size > targetPeers) {
                            val victim = serverDmHistoryBacking.keys.firstOrNull { it !in protectedPeers } ?: break
                            val _ = serverDmHistoryBacking.remove(victim)
                            val _ = evictedPeers.add(victim)
                        }
                        if (evictedPeers.isNotEmpty()) {
                            removeEvictedServerDmCompanionMetadataLocked(evictedPeers)
                            _serverDmHasMore.update { it - evictedPeers }
                            _serverDmHistory.value = LinkedHashMap(serverDmHistoryBacking)
                        }
                    }

                    MemoryTrimTier.NORMAL -> {
                        if (serverDmHistoryBacking.isEmpty()) return
                        val targetPeers = SERVER_DM_NORMAL_TRIM_PEER_FLOOR
                        val evictedPeers = HashSet<UUID>()
                        while (serverDmHistoryBacking.size > targetPeers) {
                            val victim = serverDmHistoryBacking.keys.firstOrNull { it !in protectedPeers } ?: break
                            val _ = serverDmHistoryBacking.remove(victim)
                            val _ = evictedPeers.add(victim)
                        }
                        if (evictedPeers.isNotEmpty()) {
                            removeEvictedServerDmCompanionMetadataLocked(evictedPeers)
                            _serverDmHasMore.update { it - evictedPeers }
                            _serverDmHistory.value = LinkedHashMap(serverDmHistoryBacking)
                        }
                    }

                    MemoryTrimTier.AGGRESSIVE -> {
                        val hadAny = serverDmHistoryBacking.isNotEmpty() ||
                            serverDmCursors.isNotEmpty() ||
                            serverDmTerminalPeers.isNotEmpty() ||
                            _serverDmHasMore.value.isNotEmpty()
                        if (!hadAny) return
                        serverDmHistoryBacking.clear()
                        serverDmCursors.clear()
                        serverDmTerminalPeers.clear()
                        _serverDmHistory.value = emptyMap()
                        _serverDmHasMore.value = emptyMap()
                    }
                }
            }
        }
    }

    fun applyServerDmHistoryPages(me: UUID, pages: List<ServerDmHistoryPage>) {
        with(session) {
            if (pages.isEmpty() || !_serverDmSyncEnabled.value) return

            val filteredPages = ArrayList<Pair<ServerDmHistoryPage, List<ServerDmMessage>>>(pages.size)
            for (page in pages) {
                val peerRows = ArrayList<ServerDmMessage>(page.messages.size)
                for (row in page.messages) {
                    if (row.fromId == me || !isMuted(row.fromId, row.fromName, MuteFlags.TEXT_CHAT)) {
                        val _ = peerRows.add(row)
                    }
                }
                val _ = filteredPages.add(page to peerRows)
            }
            val defaults = tierDefaults
            val maxPeers = defaults.serverDmMaxRetainedPeers.coerceAtLeast(1)
            val maxMessagesPerPeer = defaults.serverDmMaxMessagesPerPeer.coerceAtLeast(1)
            val maxTotalMessages = defaults.serverDmMaxTotalMessages.coerceAtLeast(1)
            val protectedPeers = activeInFlightServerDmPeers()
            val friendsSnapshot = _friends.value

            synchronized(serverDmCacheLock) {
                if (!_serverDmSyncEnabled.value) return
                val hasMoreUpdates = LinkedHashMap<UUID, Boolean>(filteredPages.size)
                val batchMerged = LinkedHashMap<UUID, List<ServerDmMessage>>(filteredPages.size)
                for ((page, filteredRows) in filteredPages) {
                    val peerId = page.residentId
                    if (page.terminal || page.nextCursor == null) {
                        val _ = serverDmCursors.remove(peerId)
                        val _ = serverDmTerminalPeers.add(peerId)
                        hasMoreUpdates[peerId] = false
                    } else {
                        serverDmCursors[peerId] = page.nextCursor
                        val _ = serverDmTerminalPeers.remove(peerId)
                        hasMoreUpdates[peerId] = true
                    }
                    val existing = serverDmHistoryBacking.remove(peerId).orEmpty()
                    val byMsgId = LinkedHashMap<String, ServerDmMessage>(existing.size + filteredRows.size)
                    for (m in existing) byMsgId[m.msgId] = m
                    for (m in filteredRows) byMsgId[m.msgId] = m
                    val sorted = byMsgId.values.sortedWith(compareBy<ServerDmMessage> { it.timestampMs }.thenBy { it.key })
                    val peerMerged = if (sorted.size > maxMessagesPerPeer) sorted.takeLast(maxMessagesPerPeer) else sorted
                    serverDmHistoryBacking[peerId] = peerMerged
                    batchMerged[peerId] = peerMerged
                }

                val evictedPeers = HashSet<UUID>()
                val _ = enforceServerDmHistoryCapsLocked(
                    maxPeers = maxPeers,
                    maxMessagesPerPeer = maxMessagesPerPeer,
                    maxTotalMessages = maxTotalMessages,
                    protectedPeers = protectedPeers,
                    evictedPeersOut = evictedPeers,
                )
                if (evictedPeers.isNotEmpty()) {
                    removeEvictedServerDmCompanionMetadataLocked(evictedPeers)
                    for (evicted in evictedPeers) {
                        val _ = hasMoreUpdates.remove(evicted)
                        val _ = batchMerged.remove(evicted)
                    }
                }
                for ((peerId, retained) in serverDmHistoryBacking) {
                    if (peerId in batchMerged) {
                        batchMerged[peerId] = retained
                    }
                }
                _serverDmHasMore.update { current ->
                    val base = if (evictedPeers.isEmpty()) current else current - evictedPeers
                    base + hasMoreUpdates
                }
                _serverDmHistory.value = LinkedHashMap(serverDmHistoryBacking)

                // Incrementally merge only the affected peer(s)' incoming page rows into `_chat` so
                // unrelated IM sessions and local chat never enter pairwise deduplication scans, and
                // empty/terminal pages do not emit redundant `_chat` updates. Held inside
                // `serverDmCacheLock` so `setServerDmSyncEnabled(false)` cannot observe an empty
                // pre-commit `_chat` and allow a stale CAS commit after disable returns.
                val incomingBySession = LinkedHashMap<UUID, MutableList<ChatEntry>>(filteredPages.size)
                for ((page, filteredRows) in filteredPages) {
                    if (filteredRows.isEmpty()) continue
                    val peerId = page.residentId
                    val imSession = Messages.imSessionId(me, peerId)
                    if (imSession == Messages.NULL_UUID) continue
                    val peerMerged = batchMerged[peerId].orEmpty()
                    val peerName = names[peerId]?.takeIf { it.isNotBlank() }
                        ?: friendsSnapshot.firstOrNull { it.id == peerId }?.name?.takeIf { it.isNotBlank() }
                        ?: peerMerged.lastOrNull { it.fromId != me }?.fromName?.takeIf { it.isNotBlank() }
                        ?: filteredRows.lastOrNull { it.fromId != me }?.fromName?.takeIf { it.isNotBlank() }
                    val sessionEntries = incomingBySession.getOrPut(imSession) { ArrayList(filteredRows.size) }
                    for (msg in filteredRows) {
                        val outgoing = msg.fromId == me
                        val _ = sessionEntries.add(
                            ChatEntry(
                                id = serverDmDeterministicId(msg.msgId),
                                kind = ChatKind.IM,
                                fromId = peerId,
                                fromName = msg.fromName.ifBlank { peerName ?: "Resident" },
                                text = msg.message,
                                chatType = 1,
                                sessionId = imSession,
                                outgoing = outgoing,
                                timestampMs = msg.timestampMs,
                                peerName = peerName,
                                isHistorical = true,
                                serverMessageId = msg.msgId,
                            ),
                        )
                    }
                }
                if (incomingBySession.isNotEmpty()) {
                    _chat.update { current ->
                        val affectedHistoricalBySession = LinkedHashMap<UUID, MutableList<ChatEntry>>(incomingBySession.size)
                        val otherHistorical = ArrayList<ChatEntry>(current.size)
                        val live = ArrayList<ChatEntry>()
                        val affectedLiveBySession = LinkedHashMap<UUID, MutableList<ChatEntry>>()
                        for (entry in current) {
                            val sid = entry.sessionId
                            if (entry.isHistorical) {
                                if (entry.kind == ChatKind.IM && sid != null && sid in incomingBySession) {
                                    val _ = affectedHistoricalBySession.getOrPut(sid) { ArrayList() }.add(entry)
                                } else {
                                    val _ = otherHistorical.add(entry)
                                }
                            } else {
                                val _ = live.add(entry)
                                if (entry.kind == ChatKind.IM && sid != null && sid in incomingBySession) {
                                    val _ = affectedLiveBySession.getOrPut(sid) { ArrayList() }.add(entry)
                                }
                            }
                        }
                        val allHistorical = ArrayList<ChatEntry>(current.size + incomingBySession.values.sumOf { it.size })
                        val _ = allHistorical.addAll(otherHistorical)
                        for ((imSession, incomingEntries) in incomingBySession) {
                            val mergedPeerHistorical = ChatHistoryDeduplicator.mergeImSources(
                                primary = incomingEntries,
                                secondary = affectedHistoricalBySession[imSession].orEmpty(),
                            )
                            val dedupedPeerHistorical = ChatHistoryDeduplicator.filterHistoricalDuplicatesAgainstLive(
                                historical = mergedPeerHistorical,
                                live = affectedLiveBySession[imSession].orEmpty(),
                            )
                            val _ = allHistorical.addAll(dedupedPeerHistorical)
                        }
                        allHistorical.sortWith(compareBy<ChatEntry> { it.timestampMs }.thenBy { it.id })
                        (allHistorical + live).takeLast(effectiveMaxChatEntries)
                    }
                }
            }
        }
    }

    private fun serverDmDeterministicId(msgId: String): Long {
        with(session) {
            var hash = -3750763034362895579L
            val key = "server_dm|$msgId"
            for (ch in key) {
                hash = hash xor ch.code.toLong()
                hash *= 1099511628211L
            }
            val positive = (hash and Long.MAX_VALUE).let { if (it == 0L) 1L else it }
            return -positive
        }
    }

    fun cancelAndClearServerDmHistory() {
        with(session) {
            synchronized(serverDmCacheLock) {
                cancelAndClearServerDmHistoryLocked()
            }
        }
    }

    /** Caller must hold [serverDmCacheLock]. */
    private fun cancelAndClearServerDmHistoryLocked() {
        with(session) {
            synchronized(serverDmJobLock) {
                serverDmHistoryJob?.cancel()
                serverDmHistoryJob = null
            }
            serverDmPageJobs.values.forEach { it.cancel() }
            serverDmPageJobs.clear()
            serverDmHistoryBacking.clear()
            serverDmCursors.clear()
            serverDmTerminalPeers.clear()
            _serverDmHistory.value = emptyMap()
            _serverDmHasMore.value = emptyMap()
            _serverDmLoadingPeers.value = emptySet()
        }
    }

    fun sendFriendRequest(toId: UUID, message: String = "Would you like to be my friend?") {
        with(session) {
            requireConnected()
            require(toId != agentId) { "You cannot befriend yourself" }
            // The transaction id of a friendship offer is carried in the IM session id field.
            circuit!!.send(Messages.instantMessage(agentId, sessionId, login!!.fullName, toId, message.trim(), dialog = 38, sessionIdForIm = UUID.randomUUID()))
            _outgoingFriendRequests.update { it + toId }
            system("Friend request sent")
        }
    }

    /** Offer [toId] a teleport to where we are. */
    fun offerTeleport(toId: UUID, message: String = "Join me") {
        with(session) {
            requireConnected()
            require(toId != agentId) { "You cannot offer a teleport to yourself" }
            circuit!!.send(Messages.startLure(agentId, sessionId, toId, message.trim()))
            system("Teleport offer sent")
        }
    }

    /** Ask [toId] to offer us a teleport (`IM_TELEPORT_REQUEST`, dialog = 26). */
    fun requestTeleport(toId: UUID, message: String = "Could you send me a teleport?") {
        with(session) {
            requireConnected()
            require(toId != agentId) { "You cannot request a teleport from yourself" }
            circuit!!.send(
                Messages.instantMessage(
                    agentId = agentId,
                    sessionId = sessionId,
                    fromName = login!!.fullName,
                    toId = toId,
                    text = message.trim(),
                    dialog = ImDialog.TELEPORT_REQUEST,
                    sessionIdForIm = UUID.randomUUID(),
                ),
            )
            system("Teleport request sent")
        }
    }

    /** Terminate friendship with [friendId] (`TerminateFriendship`, Low 300). */
    fun removeFriend(friendId: UUID) {
        with(session) {
            requireConnected()
            val friendName = names[friendId] ?: _friends.value.firstOrNull { it.id == friendId }?.name ?: "friend"
            circuit!!.send(Messages.terminateFriendship(agentId, sessionId, friendId))
            pruneFriendLocations(listOf(friendId))
            _trackedFriendLocation.update { tracked -> if (tracked?.friendId == friendId) null else tracked }
            _friends.update { list -> list.filterNot { it.id == friendId } }
            system("Removed $friendName from Friends")
        }
    }

    /** Update granted online/map/modify rights for [friendId] (`GrantUserRights`, Low 320). */
    fun grantFriendRights(friendId: UUID, rightsMask: Int) {
        with(session) {
            requireConnected()
            val clamped = rightsMask and (FriendRights.ONLINE or FriendRights.MAP or FriendRights.MODIFY)
            circuit!!.send(Messages.grantUserRights(agentId, sessionId, friendId, clamped))
            _friends.update { list ->
                list.map { f -> if (f.id == friendId) f.copy(rightsGiven = clamped) else f }
            }
        }
    }

    /**
     * Query a friend's live global map position via `FindAgent` (Low 256).
     * Updates [trackedFriendLocation] immediately to [TrackedFriendLocation.Status.SEARCHING],
     * then transitions to [TrackedFriendLocation.Status.LOCATED] or [TrackedFriendLocation.Status.UNAVAILABLE]
     * when the simulator replies.
     */
    fun findFriendOnMap(friendId: UUID) {
        with(session) {
            requireConnected()
            val friendName = names[friendId] ?: _friends.value.firstOrNull { it.id == friendId }?.name
            _trackedFriendLocation.value = TrackedFriendLocation(
                friendId = friendId,
                friendName = friendName,
                status = TrackedFriendLocation.Status.SEARCHING,
                updatedAtMs = System.currentTimeMillis(),
            )
            circuit!!.send(Messages.findAgent(agentId, friendId))
        }
    }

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

    private fun updateFriendLocationFromReply(tracked: TrackedFriendLocation, allowCache: Boolean) {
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

    private fun pruneFriendLocations(friendIds: Collection<UUID>) {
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

    private fun applyCoarse(c: Incoming.CoarseLocations, detectTransitions: Boolean = false) {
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

    fun appendGroupChatEntry(
        groupId: UUID,
        fromId: UUID?,
        fromName: String,
        text: String,
        outgoing: Boolean,
        fromLocalSend: Boolean = false,
    ) = with(session) {
        chatHandler.appendGroupChatEntry(groupId, fromId, fromName, text, outgoing, fromLocalSend)
    }

    fun handleIncomingConferenceInvitation(
        confSessionId: UUID,
        senderId: UUID?,
        senderName: String,
        sessionName: String?,
        messageText: String,
    ) = with(session) {
        chatHandler.handleIncomingConferenceInvitation(confSessionId, senderId, senderName, sessionName, messageText)
    }

    fun trimParticipantsMapToCap(
        participants: LinkedHashMap<UUID, GroupSessionParticipant>,
        maxParticipants: Int,
        protectedSelfId: UUID?,
    ) {
        with(session) {
            val safeCap = maxParticipants.coerceAtLeast(1)
            if (participants.size <= safeCap) return
            val iterator = participants.entries.iterator()
            while (participants.size > safeCap && iterator.hasNext()) {
                val entry = iterator.next()
                if (protectedSelfId != null && entry.key == protectedSelfId) continue
                iterator.remove()
            }
            if (participants.size > safeCap) {
                val fallback = participants.entries.iterator()
                while (participants.size > safeCap && fallback.hasNext()) {
                    val _ = fallback.next()
                    fallback.remove()
                }
            }
        }
    }

    fun appendConferenceChatEntry(
        confSessionId: UUID,
        fromId: UUID?,
        fromName: String,
        text: String,
        outgoing: Boolean,
        fromLocalSend: Boolean = false,
    ) = with(session) {
        chatHandler.appendConferenceChatEntry(confSessionId, fromId, fromName, text, outgoing, fromLocalSend)
    }

    suspend fun postChatSessionRequest(
        capUrl: String,
        method: String,
        groupSessionId: UUID,
        params: Any? = null,
    ): ChatSessionRequestResult = with(session) {
        chatHandler.postChatSessionRequest(capUrl, method, groupSessionId, params)
    }

    suspend fun setGroupParticipantMute(
        groupId: UUID,
        targetAgentId: UUID,
        muteText: Boolean,
        muteVoice: Boolean,
    ): GroupModerationResult = with(session) {
        chatHandler.setGroupParticipantMute(groupId, targetAgentId, muteText, muteVoice)
    }

    suspend fun acceptIncomingVoiceCall(callId: String? = null): Boolean {
        with(session) {
            val pending = voice.incomingCall.value ?: return false
            if (callId != null && pending.callId != callId) return false
            val capUrl = _capabilities.value["ChatSessionRequest"]
            if (pending.channelUri.isNotBlank() && capUrl != null) {
                scope.launch { postChatSessionRequest(capUrl, "accept invitation", pending.sessionId) }
            }
            var resolvedChannelInfo: app.linkpoint.core.voice.VoiceChannelInfo? = pending.channelInfo
            val accepted = voice.acceptIncomingCall(callId) { call ->
                val url = _capabilities.value["ChatSessionRequest"] ?: return@acceptIncomingCall null
                val res = postChatSessionRequest(url, "accept invitation", call.sessionId)
                if (!res.ok) return@acceptIncomingCall null
                res.voiceChannelInfo?.let { info ->
                    resolvedChannelInfo = info
                    return@acceptIncomingCall info.channel to info.credentials
                }
                val reply = res.body ?: return@acceptIncomingCall null
                val creds = reply["voice_credentials"].asLlsdMap() ?: reply["voice_info"].asLlsdMap()
                val uri = (creds?.get("channel_uri") ?: reply["channel_uri"])?.toString().orEmpty().trim()
                val cred = (creds?.get("channel_credentials") ?: reply["channel_credentials"])?.toString().orEmpty()
                if (uri.isNotEmpty()) {
                    resolvedChannelInfo = app.linkpoint.core.voice.VoiceChannelInfo(channel = uri, credentials = cred)
                    uri to cred
                } else {
                    null
                }
            }
            if (accepted) {
                _activeVoiceChannelLabel.value = pending.label
                resolvedChannelInfo?.let { info ->
                    _activeMultiagentCall.value = app.linkpoint.core.voice.ActiveVoiceCall(
                        sessionId = pending.sessionId,
                        label = pending.label,
                        channelInfo = info,
                        isGroupCall = pending.isGroupCall,
                    )
                }
            }
            return accepted
        }
    }

    /**
     * Reject a pending incoming WebRTC voice call/session invite and notify the simulator via
     * `ChatSessionRequest` (`"decline invitation"`) when advertised.
     */
    fun rejectIncomingVoiceCall(callId: String? = null): Boolean = with(session) {
        voice.rejectIncomingCall(callId) { call ->
            _capabilities.value["ChatSessionRequest"]?.let { capUrl ->
                scope.launch { postChatSessionRequest(capUrl, "decline invitation", call.sessionId) }
            }
        }
    }

    fun sendChat(text: String, chatType: Int = 1, channel: Int = 0) {
        with(session) {
            requireConnected()
            val t = text.trim()
            if (t.isEmpty()) return
            recordUserActivity()
            if (channel == 0 && !rlva.canSendChat(0)) {
                _notices.tryEmit(ViewerNotice.Error("Public chat is restricted by RLVa", typedReason = SessionNoticeReason.RlvaPublicChatRestricted))
                return
            }
            val outboundOptions = chatOutboundOptionsBacking
            val transformed = ChatOutboundPipeline.transformText(t, channel = channel, options = outboundOptions)
            if (channel == 0) {
                setLocalChatTyping(false)
                val matched = if (gesturesEnabled()) {
                    GestureEngine.matchChatTriggers(transformed, _activeGestures.value)
                } else {
                    null
                }
                if (matched != null) {
                    for (gesture in matched.gestures) {
                        scope.launch { executeGestureSteps(gesture) }
                    }
                    if (matched.revisedText.isNotBlank()) {
                        val parsed = LocalChatCommandParser.parse(matched.revisedText, defaultChatType = chatType)
                        if (parsed != null && rlva.canSendChat(parsed.channel)) {
                            for (chunk in ChatOutboundPipeline.splitForTransmission(parsed.message, outboundOptions, parsed.channel)) {
                                circuit!!.send(Messages.chatFromViewer(agentId, sessionId, chunk, parsed.chatType, parsed.channel))
                            }
                        }
                    }
                    return
                }
            }
            for (chunk in ChatOutboundPipeline.splitForTransmission(transformed, outboundOptions, channel)) {
                circuit!!.send(Messages.chatFromViewer(agentId, sessionId, chunk, chatType, channel))
            }
        }
    }

    /**
     * Broadcasts local chat typing status (`ChatType.START_TYPING` / `ChatType.STOP_TYPING`) on
     * channel `0` and starts/stops the matching typing animation (`ANIM_AGENT_TYPE` or the active
     * client AO `TYPING` slot override). Deduplicated so repeated calls with the same state do
     * not flood the simulator, and safely no-ops when disconnected or when RLVa blocks channel `0`.
     */
    fun setLocalChatTyping(typing: Boolean) {
        with(session) {
            val c = circuit ?: run {
                if (!typing) {
                    synchronized(outgoingTypingLock) {
                        localTypingIndicatorSent = false
                        updateTypingAgentStateLocked(false)
                        activeTypingAnimationId = null
                    }
                }
                return
            }
            if (!rlva.canSendChat(0)) {
                var clearedTyping = false
                synchronized(outgoingTypingLock) {
                    if (localTypingIndicatorSent) {
                        localTypingIndicatorSent = false
                        updateTypingAgentStateLocked(false)
                        clearedTyping = true
                    }
                    if (!typing) {
                        activeTypingAnimationId = null
                    }
                }
                if (clearedTyping) {
                    sendAgentUpdate()
                }
                return
            }
            var chatTypeToSend: Int? = null
            var animToSend: Pair<UUID, Boolean>? = null
            var typingStateChanged = false
            synchronized(outgoingTypingLock) {
                if (typing) {
                    val settings = typingSettingsBacking
                    if (settings.sendLocalTypingIndicators && !localTypingIndicatorSent) {
                        localTypingIndicatorSent = true
                        updateTypingAgentStateLocked(true)
                        chatTypeToSend = ChatType.START_TYPING
                        typingStateChanged = true
                    }
                    if (settings.playTypingAnimation && activeTypingAnimationId == null) {
                        val targetAnim = typingAnimationOverrideProvider?.invoke() ?: AvatarAnimations.TYPE_ANIM_ID
                        activeTypingAnimationId = targetAnim
                        animToSend = targetAnim to true
                    }
                } else {
                    if (localTypingIndicatorSent) {
                        localTypingIndicatorSent = false
                        updateTypingAgentStateLocked(false)
                        chatTypeToSend = ChatType.STOP_TYPING
                        typingStateChanged = true
                    }
                    activeTypingAnimationId?.let { prevAnim ->
                        activeTypingAnimationId = null
                        animToSend = prevAnim to false
                    }
                }
            }
            chatTypeToSend?.let { chatType ->
                c.send(Messages.chatFromViewer(agentId, sessionId, "", chatType, 0))
            }
            animToSend?.let { anim ->
                c.send(Messages.agentAnimations(agentId, sessionId, listOf(anim)))
            }
            if (typingStateChanged) {
                sendAgentUpdate()
            }
        }
    }

    fun activeCircuitPingSilenceMs(profile: BackgroundPowerProfile = session._powerProfile.value): Long? = with(session) {
        if (profile.isBackgroundPaused && pingIntervalMs == DEFAULT_PING_INTERVAL_MS) {
            profile.circuitPingSilenceMs
        } else {
            null
        }
    }

    private fun applyCircuitPingSilenceToAllCircuits(profile: BackgroundPowerProfile) {
        with(session) {
            val silenceMs = activeCircuitPingSilenceMs(profile)
            circuit?.setPingSilenceMs(silenceMs)
            for (child in children.values) {
                child.circuit.setPingSilenceMs(silenceMs)
            }
        }
    }

    private fun rejectLiveInventoryDelivery(
        items: List<InventoryItem>,
        callbackIds: List<Long>,
        transactionId: UUID,
    ) {
        with(session) {
            val syntheticIdsToRemove = LinkedHashSet<UUID>()
            val failedDeferreds = ArrayList<CompletableDeferred<InventoryItem>>()
            val hasTxId = transactionId != Messages.NULL_UUID
            if (items.isEmpty()) {
                if (hasTxId) {
                    for (pending in pendingCreations.toList()) {
                        if (pending.transactionId == transactionId && pendingCreations.remove(pending)) {
                            if (pending.syntheticItemId != Messages.NULL_UUID) {
                                syntheticIdsToRemove += pending.syntheticItemId
                            }
                            pending.deferred?.let { failedDeferreds += it }
                        }
                    }
                    for (pending in pendingInventoryUpdates.toList()) {
                        if (pending.transactionId == transactionId && pendingInventoryUpdates.remove(pending)) {
                            failedDeferreds += pending.deferred
                        }
                    }
                }
            } else {
                for ((index, item) in items.withIndex()) {
                    val cbId = callbackIds.getOrNull(index) ?: 0L
                    val matchedCreation = pendingCreations.firstOrNull { pending ->
                        (cbId != 0L && pending.callbackId == cbId) ||
                            (hasTxId && pending.transactionId == transactionId)
                    }
                    if (matchedCreation != null && pendingCreations.remove(matchedCreation)) {
                        if (matchedCreation.syntheticItemId != Messages.NULL_UUID) {
                            syntheticIdsToRemove += matchedCreation.syntheticItemId
                        }
                        matchedCreation.deferred?.let { failedDeferreds += it }
                    }
                    val matchedUpdate = pendingInventoryUpdates.firstOrNull { pending ->
                        (cbId != 0L && pending.callbackId == cbId) ||
                            (hasTxId && pending.transactionId == transactionId) ||
                            (item.id == pending.itemId && item.assetId == pending.expectedAssetId)
                    }
                    if (matchedUpdate != null && pendingInventoryUpdates.remove(matchedUpdate)) {
                        failedDeferreds += matchedUpdate.deferred
                    }
                }
            }
            if (syntheticIdsToRemove.isNotEmpty()) {
                updateInventoryState { st, index ->
                    var changed = false
                    for (itemId in syntheticIdsToRemove) {
                        if (index.remove(itemId) != null) changed = true
                    }
                    val updatedItems = st.items.mapValues { (_, list) ->
                        if (list.any { it.id in syntheticIdsToRemove }) {
                            changed = true
                            list.filterNot { it.id in syntheticIdsToRemove }
                        } else {
                            list
                        }
                    }
                    if (changed) st.copy(items = updatedItems) else st
                }
            }
            if (failedDeferreds.isNotEmpty()) {
                val error = java.io.IOException("Simulator rejected inventory update")
                for (deferred in failedDeferreds) {
                    val _ = deferred.completeExceptionally(error)
                }
            }
        }
    }

    fun updateAgentPaused(paused: Boolean) {
        with(session) {
            val wasPaused = _agentPaused.value
            val profile = BackgroundPowerProfile.forState(
                agentPaused = paused,
                pocketModeEnabled = _pocketModeEnabled.value,
            )
            applyCircuitPingSilenceToAllCircuits(profile)
            _powerProfile.value = profile
            _agentPaused.value = paused
            if (wasPaused && !paused) {
                val _ = agentUpdateWake.trySend(Unit)
                val _ = watchdogWake.trySend(Unit)
            }
        }
    }

    /**
     * Toggles Pocket 3D-Off mode independently of OS background state. When enabled, clears the
     * renderer camera snapshot so [AgentUpdateCoordinator] runs headlessly with a `null` camera
     * pose, switches [_powerProfile] to [BackgroundPowerProfile.POCKET_MODE] (lowered
     * `AgentThrottle` and clamped `AgentUpdate.Far`), and pushes the updated throttle and
     * `AgentUpdate` immediately when connected. Disabling while foregrounded restores full
     * foreground `AgentThrottle` and `AgentUpdate.Far` without relogging.
     */
    fun setPocketModeEnabled(enabled: Boolean) {
        with(session) {
            val changed = synchronized(pauseLock) {
                if (_pocketModeEnabled.value == enabled) {
                    false
                } else {
                    _pocketModeEnabled.value = enabled
                    if (enabled) {
                        agentUpdateCoordinator.clearCameraPose()
                    }
                    val profile = BackgroundPowerProfile.forState(
                        agentPaused = _agentPaused.value,
                        pocketModeEnabled = enabled,
                    )
                    applyCircuitPingSilenceToAllCircuits(profile)
                    _powerProfile.value = profile
                    if (!enabled && !_agentPaused.value) {
                        val _ = agentUpdateWake.trySend(Unit)
                    }
                    true
                }
            }
            if (changed && !tearingDown && _state.value == ConnectionState.CONNECTED) {
                sendActiveThrottleToAllCircuits()
                sendAgentUpdate()
            }
        }
    }

    /**
     * Wakes suspended background keepalive and liveness loops after an OS wakeup (such as Android
     * `AlarmManager` `ELAPSED_REALTIME_WAKEUP`) so coroutine timers that paused during CPU sleep
     * immediately flush due `AgentUpdate`s, `StartPingCheck` probes, watchdog checks, and
     * backed-off `EventQueue` retries.
     */
    fun onBackgroundHeartbeat() {
        with(session) {
            val st = _state.value
            if (tearingDown || (st != ConnectionState.CONNECTED && st != ConnectionState.RECONNECTING)) {
                return
            }
            immediateAgentUpdateWake.set(true)
            val _ = agentUpdateWake.trySend(Unit)
            val _ = watchdogWake.trySend(Unit)
            circuit?.wakeMaintenance()
            for (child in children.values) {
                child.circuit.wakeMaintenance()
            }
            activeEventQueue?.wakeBackoff()
        }
    }

    /**
     * Suspending counterpart to [onBackgroundHeartbeat] for wake-lock-guarded alarms: signals
     * `agentUpdateLoop()`, `watchdog()`, root and child `Circuit.maintenanceLoop()`, and any
     * backed-off `EventQueue`, awaits one completed post-wake iteration across active loops, and
     * drains queued UDP datagrams through `Circuit.sendLoop()` within [timeoutMs].
     *
     * Exits early if the session disconnects, tears down, closes its circuits, or the caller is
     * cancelled. Does not wait for remote simulator replies or long-poll HTTP responses.
     */
    suspend fun onBackgroundHeartbeatAndFlush(
        timeoutMs: Long = DEFAULT_BACKGROUND_HEARTBEAT_TIMEOUT_MS,
    ) {
        with(session) {
            val st = _state.value
            if (tearingDown || (st != ConnectionState.CONNECTED && st != ConnectionState.RECONNECTING)) {
                return
            }
            if (timeoutMs <= 0L) {
                onBackgroundHeartbeat()
                return
            }
            val agentWakeProgress = _agentUpdateCycleProgress.updateAndGet { current ->
                if (current.active) {
                    current.copy(requestedWakeGen = current.requestedWakeGen + 1L)
                } else {
                    current
                }
            }
            val watchdogWakeProgress = _watchdogCycleProgress.updateAndGet { current ->
                if (current.active) {
                    current.copy(requestedWakeGen = current.requestedWakeGen + 1L)
                } else {
                    current
                }
            }
            val root = circuit
            val initialCircuits = buildList {
                if (root != null) add(root)
                for (child in children.values) {
                    add(child.circuit)
                }
            }
            val eventQueue = activeEventQueue
            val _ = withTimeoutOrNull(timeoutMs) {
                coroutineScope {
                    val _ = launch {
                        immediateAgentUpdateWake.set(true)
                        val _ = agentUpdateWake.trySend(Unit)
                        if (agentWakeProgress.active) {
                            val wakeGen = agentWakeProgress.requestedWakeGen
                            val _ = combine(_agentUpdateCycleProgress, _state) { progress, connState ->
                                progress.completedWakeGen >= wakeGen ||
                                    !progress.active ||
                                    tearingDown ||
                                    (connState != ConnectionState.CONNECTED && connState != ConnectionState.RECONNECTING)
                            }.first { it }
                        }
                    }
                    val _ = launch {
                        val _ = watchdogWake.trySend(Unit)
                        if (watchdogWakeProgress.active) {
                            val wakeGen = watchdogWakeProgress.requestedWakeGen
                            val _ = combine(_watchdogCycleProgress, _state) { progress, connState ->
                                progress.completedWakeGen >= wakeGen ||
                                    !progress.active ||
                                    tearingDown ||
                                    (connState != ConnectionState.CONNECTED && connState != ConnectionState.RECONNECTING)
                            }.first { it }
                        }
                    }
                    for (c in initialCircuits) {
                        val _ = launch {
                            val _ = c.wakeMaintenanceAndAwait(timeoutMs)
                        }
                    }
                    if (eventQueue != null) {
                        val _ = launch {
                            val _ = eventQueue.wakeBackoffAndAwaitRetryStart(timeoutMs)
                        }
                    }
                }
                val postWakeState = _state.value
                if (tearingDown || (postWakeState != ConnectionState.CONNECTED && postWakeState != ConnectionState.RECONNECTING)) {
                    return@withTimeoutOrNull
                }
                coroutineScope {
                    val circuitsToDrain = buildSet {
                        addAll(initialCircuits)
                        circuit?.let { add(it) }
                        for (child in children.values) {
                            add(child.circuit)
                        }
                    }
                    for (c in circuitsToDrain) {
                        if (!c.isClosed) {
                            val _ = launch {
                                val _ = c.awaitSendQueueDrain(timeoutMs)
                            }
                        }
                    }
                }
            }
        }
    }

    fun sendActiveThrottleToAllCircuits() {
        with(session) {
            if (tearingDown) return
            val identity = snapshotSessionIdentity() ?: return
            val root = circuit ?: return
            val bps = activeThrottleBps()
            val rootCode = currentCircuitCode.takeIf { it != 0 } ?: login?.circuitCode ?: 0
            root.send(Messages.agentThrottle(identity.agentId, identity.sessionId, rootCode, bps))
            for (child in children.values) {
                child.circuit.send(Messages.agentThrottle(identity.agentId, identity.sessionId, child.circuitCode, bps))
            }
        }
    }

    /**
     * Notifies the session whether the app UI is currently in the foreground.
     * After [backgroundPauseDelayMs] in the background while connected, sends reliable `AgentPause`
     * once, lowers `AgentThrottle`, clamps `AgentUpdate.Far`, and slows idle `AgentUpdate` cadence
     * to [agentUpdatePausedIntervalMs]. Returning to foreground cancels any pending pause timer,
     * sends reliable `AgentResume`, restores foreground `AgentThrottle` + `AgentUpdate`, and
     * restores [agentUpdateIdleIntervalMs].
     */
    fun setForeground(inForeground: Boolean) {
        with(session) {
            val shouldResume: Boolean
            synchronized(pauseLock) {
                _inForeground.value = inForeground
                if (inForeground) {
                    pauseTimerJob?.cancel()
                    pauseTimerJob = null
                    if (!tearingDown && _state.value == ConnectionState.CONNECTED) {
                        shouldResume = _agentPaused.value
                        updateAgentPaused(false)
                    } else {
                        shouldResume = false
                    }
                } else {
                    shouldResume = false
                    if (!tearingDown && !_agentPaused.value && pauseTimerJob?.isActive != true && _state.value == ConnectionState.CONNECTED) {
                        pauseTimerJob = launchBackgroundPauseTimer()
                    }
                }
            }
            if (shouldResume && !tearingDown && _state.value == ConnectionState.CONNECTED) {
                val identity = snapshotSessionIdentity()
                val root = circuit
                if (identity != null && root != null) {
                    val serial = pauseSerial.incrementAndGet()
                    root.send(Messages.agentResume(identity.agentId, identity.sessionId, serial))
                    sendActiveThrottleToAllCircuits()
                    sendAgentUpdate()
                }
            }
            if (inForeground) {
                val restoredStatus = synchronized(presenceInactivityLock) {
                    val status = presenceInactivityTracker.onForegrounded(
                        nowMs = monotonicClock(),
                        currentStatus = _presenceConfig.value.status,
                    )
                    _autoAwayActive.value = presenceInactivityTracker.autoAwayActive
                    status
                }
                if (restoredStatus != null) {
                    applyPresenceStatusTransition(
                        status = restoredStatus,
                        reason = PresenceTransitionReason.AUTO_RESTORE_ONLINE,
                    )
                    syncPresenceInactivityMonitor()
                }
            } else {
                val bgAway = synchronized(presenceInactivityLock) {
                    val triggered = if (!tearingDown && _state.value == ConnectionState.CONNECTED) {
                        presenceInactivityTracker.onBackgrounded(
                            config = _presenceConfig.value,
                            currentStatus = _presenceConfig.value.status,
                            nowMs = monotonicClock(),
                        )
                    } else {
                        presenceInactivityTracker.setForeground(false)
                        null
                    }
                    _autoAwayActive.value = presenceInactivityTracker.autoAwayActive
                    triggered
                }
                if (bgAway != null) {
                    applyPresenceStatusTransition(
                        status = bgAway,
                        reason = PresenceTransitionReason.AUTO_AWAY_BACKGROUND,
                    )
                }
                if (!tearingDown && _state.value == ConnectionState.CONNECTED) {
                    syncPresenceInactivityMonitor()
                }
            }
        }
    }

    fun launchBackgroundPauseTimer(): Job = with(session) {
        scope.launch {
            if (backgroundPauseDelayMs > 0L) {
                backgroundPauseDelay(backgroundPauseDelayMs)
            }
            val shouldSendPause = synchronized(pauseLock) {
                if (!isActive || tearingDown || _inForeground.value || _agentPaused.value || _state.value != ConnectionState.CONNECTED) {
                    false
                } else {
                    updateAgentPaused(true)
                    pauseTimerJob = null
                    true
                }
            }
            if (shouldSendPause && !tearingDown && _state.value == ConnectionState.CONNECTED) {
                sendAgentPauseToActiveCircuit()
            }
        }
    }

    /**
     * Completes a pending background pause immediately when woken by an external
     * `AlarmManager` fallback after CPU sleep may have stalled [launchBackgroundPauseTimer].
     * Cancels any active [pauseTimerJob], marks [_agentPaused] as `true`, and sends
     * `AgentPause` once when still backgrounded, connected, and unpaused. No-op otherwise.
     */
    fun completePendingBackgroundPause() {
        with(session) {
            val shouldSendPause = synchronized(pauseLock) {
                if (tearingDown || _inForeground.value || _agentPaused.value || _state.value != ConnectionState.CONNECTED) {
                    false
                } else {
                    pauseTimerJob?.cancel()
                    pauseTimerJob = null
                    updateAgentPaused(true)
                    true
                }
            }
            if (shouldSendPause && !tearingDown && _state.value == ConnectionState.CONNECTED) {
                sendAgentPauseToActiveCircuit()
            }
        }
    }

    private fun sendAgentPauseToActiveCircuit() {
        with(session) {
            val identity = snapshotSessionIdentity() ?: return
            val root = circuit ?: return
            val serial = pauseSerial.incrementAndGet()
            root.send(Messages.agentPause(identity.agentId, identity.sessionId, serial))
            sendActiveThrottleToAllCircuits()
            sendAgentUpdate(includeChildrenWhenPaused = true)
        }
    }

    fun resetAgentPauseState(rescheduleIfBackgrounded: Boolean = false): Job? {
        with(session) {
            val cancelledJob = synchronized(pauseLock) {
                val previous = pauseTimerJob
                previous?.cancel()
                pauseTimerJob = null
                updateAgentPaused(false)
                if (rescheduleIfBackgrounded && !tearingDown && !_inForeground.value && _state.value == ConnectionState.CONNECTED) {
                    pauseTimerJob = launchBackgroundPauseTimer()
                }
                previous
            }
            if (!rescheduleIfBackgrounded) {
                synchronized(presenceInactivityLock) {
                    presenceInactivityJob?.cancel()
                    presenceInactivityJob = null
                    drainPresenceInactivityWake()
                }
            } else if (!tearingDown && _state.value == ConnectionState.CONNECTED) {
                syncPresenceInactivityMonitor()
            }
            return cancelledJob
        }
    }

    fun syncAgentPauseOnConnected() = with(session) {
        syncAgentPauseOnConnected(
            immediateBackgroundPause = _reconnectSnapshotActive.value,
            syncPresence = true,
        )
    }

    fun syncAgentPauseOnConnected(
        immediateBackgroundPause: Boolean,
        syncPresence: Boolean = true,
    ) {
        with(session) {
            var shouldResume = false
            var shouldPauseNow = false
            synchronized(pauseLock) {
                if (!tearingDown && _state.value == ConnectionState.CONNECTED) {
                    if (_inForeground.value) {
                        pauseTimerJob?.cancel()
                        pauseTimerJob = null
                        shouldResume = _agentPaused.value
                        updateAgentPaused(false)
                    } else if (immediateBackgroundPause) {
                        pauseTimerJob?.cancel()
                        pauseTimerJob = null
                        if (!_agentPaused.value) {
                            updateAgentPaused(true)
                            shouldPauseNow = true
                        }
                    } else if (!_agentPaused.value && pauseTimerJob?.isActive != true) {
                        pauseTimerJob = launchBackgroundPauseTimer()
                    }
                }
            }
            if (shouldResume && !tearingDown && _state.value == ConnectionState.CONNECTED) {
                val identity = snapshotSessionIdentity()
                val root = circuit
                if (identity != null && root != null) {
                    val serial = pauseSerial.incrementAndGet()
                    root.send(Messages.agentResume(identity.agentId, identity.sessionId, serial))
                    sendActiveThrottleToAllCircuits()
                    sendAgentUpdate()
                }
            } else if (shouldPauseNow && !tearingDown && _state.value == ConnectionState.CONNECTED) {
                sendAgentPauseToActiveCircuit()
            }
            if (syncPresence && !tearingDown && _state.value == ConnectionState.CONNECTED) {
                evaluateBackgroundAutoAwayIfConnected()
                syncPresenceInactivityMonitor(resetActivityClock = true)
            }
        }
    }

    fun idleAgentUpdateIntervalMs(): Long {
        with(session) {
            val profile = _powerProfile.value
            return if (profile.isBackgroundPaused) {
                if (agentUpdatePausedIntervalMs != BackgroundPowerProfile.BACKGROUND_IDLE_AGENT_UPDATE_INTERVAL_MS) {
                    agentUpdatePausedIntervalMs
                } else {
                    profile.idleAgentUpdateIntervalMs
                }
            } else {
                if (agentUpdateIdleIntervalMs != BackgroundPowerProfile.FOREGROUND_IDLE_AGENT_UPDATE_INTERVAL_MS) {
                    agentUpdateIdleIntervalMs
                } else {
                    profile.idleAgentUpdateIntervalMs
                }
            }
        }
    }

    fun activeWatchdogIntervalMs(): Long {
        with(session) {
            val profile = _powerProfile.value
            return if (watchdogIntervalMs != BackgroundPowerProfile.FOREGROUND_WATCHDOG_INTERVAL_MS) {
                watchdogIntervalMs
            } else {
                profile.watchdogIntervalMs
            }
        }
    }

    fun hasActiveAgentUpdateInput(
        flags: Long = session.controlFlags,
        autoPilotState: AutoPilotState = session._autoPilot.value,
    ): Boolean = with(session) {
        hasActiveControlFlags(flags) || autoPilotState !is AutoPilotState.Idle
    }

    fun wakeAgentUpdateOnIdleToActive(
        wasActive: Boolean,
        isActive: Boolean = session.hasActiveAgentUpdateInput(),
    ) {
        with(session) {
            if (!wasActive && isActive && _state.value == ConnectionState.CONNECTED && !_agentPaused.value) {
                val _ = agentUpdateWake.trySend(Unit)
            }
        }
    }

    fun agentUpdateDelayMs(): Long {
        with(session) {
            val now = monotonicClock()
            val standUpUntil = standUpLatchUntilMs
            val sitOnGroundUntil = sitOnGroundLatchUntilMs
            val hasActiveInput = hasActiveAgentUpdateInput()
            return if (
                (!_agentPaused.value && hasActiveInput) ||
                agentUpdateCoordinator.hasPendingCameraPose() ||
                (standUpUntil != 0L && now < standUpUntil) ||
                (sitOnGroundUntil != 0L && now < sitOnGroundUntil)
            ) {
                AGENT_UPDATE_ACTIVE_MS
            } else {
                idleAgentUpdateIntervalMs()
            }
        }
    }

    suspend fun agentUpdateLoop() {
        with(session) {
            try {
                while (currentCoroutineContext().isActive) {
                    val cycleWakeGen = _agentUpdateCycleProgress.value.requestedWakeGen
                    followOwnAvatar()
                    stepAutoPilot()
                    if (_state.value == ConnectionState.CONNECTED) {
                        sendAgentUpdate()
                    }
                    _agentUpdateCycleProgress.update {
                        it.copy(
                            completed = it.completed + 1L,
                            completedWakeGen = maxOf(it.completedWakeGen, cycleWakeGen),
                        )
                    }
                    if (_agentUpdateCycleProgress.value.requestedWakeGen > cycleWakeGen) {
                        val _ = agentUpdateWake.tryReceive()
                        val _ = immediateAgentUpdateWake.getAndSet(false)
                        _agentUpdateLoopWakeCount.update { it + 1L }
                        continue
                    }
                    val woken = withTimeoutOrNull(agentUpdateDelayMs()) { agentUpdateWake.receive() } != null
                    val immediate = immediateAgentUpdateWake.getAndSet(false)
                    _agentUpdateLoopWakeCount.update { it + 1L }
                    if (woken && !immediate) {
                        delay(AGENT_UPDATE_ACTIVE_MS)
                    }
                }
            } finally {
                _agentUpdateCycleProgress.update { it.copy(active = false) }
            }
        }
    }

    suspend fun watchdog() {
        with(session) {
            try {
                while (currentCoroutineContext().isActive) {
                    val watchdogProgress = _watchdogCycleProgress.value
                    val timedOutCircuit = if (watchdogProgress.requestedWakeGen > watchdogProgress.completedWakeGen) {
                        val _ = watchdogWake.tryReceive()
                        null
                    } else {
                        withTimeoutOrNull(activeWatchdogIntervalMs()) {
                            select<Circuit?> {
                                circuitTimeoutSignal.onReceive { it }
                                watchdogWake.onReceive { null }
                            }
                        }
                    }
                    val cycleWakeGen = _watchdogCycleProgress.value.requestedWakeGen
                    _watchdogWakeCount.update { it + 1L }
                    try {
                        if (_state.value == ConnectionState.RECONNECTING && !isTransportRecoveryRunning()) {
                            val _ = errorRecoveryManager?.logTelemetry(
                                "session",
                                "ORPHANED_RECONNECTING_ESCALATED",
                                "Session stuck in RECONNECTING without an active recovery worker; escalating to disconnect",
                            )
                            teardown(preserveVoiceIntent = true)
                            _notices.tryEmit(ViewerNotice.Disconnected("The simulator stopped responding"))
                            return
                        }
                        val c = circuit ?: continue
                        val handshakeInProgress = movementDone?.isCompleted == false
                        val pingTimedOut = (timedOutCircuit === c) || c.isTimedOut
                        val silenceExceeded = monotonicClock() - c.lastReceivedAt > silenceTimeoutMs
                        if (!handshakeInProgress && _state.value == ConnectionState.CONNECTED && (pingTimedOut || silenceExceeded)) {
                            recoverFromUnresponsiveCircuit(c)
                            if (_state.value == ConnectionState.DISCONNECTED || _state.value == ConnectionState.LOGGING_OUT) {
                                return
                            }
                            continue
                        }
                        if (_state.value == ConnectionState.CONNECTED) {
                            checkEventQueueLiveness()
                            if (_state.value == ConnectionState.DISCONNECTED || _state.value == ConnectionState.LOGGING_OUT) {
                                return
                            }
                        }
                    } finally {
                        _watchdogCycleProgress.update {
                            it.copy(
                                completed = it.completed + 1L,
                                completedWakeGen = maxOf(it.completedWakeGen, cycleWakeGen),
                            )
                        }
                    }
                }
            } finally {
                _watchdogCycleProgress.update { it.copy(active = false) }
            }
        }
    }

    private suspend fun checkEventQueueLiveness() {
        with(session) {
            if (_state.value != ConnectionState.CONNECTED) return
            if (transportRecoveryCoordinator.isActive || eventQueueRecoveryPending.get()) return
            if (networkMonitor?.isOnline?.value == false) return

            val seed = currentSeedCapability
            val existingCaps = _capabilities.value
            val hasEventQueueCap = existingCaps.containsKey("EventQueueGet")
            val needsInitialSeed = seed.isNotBlank() && !seedCapabilityConsumed
            if (!hasEventQueueCap && !needsInitialSeed) return

            val capsActive = capsJob?.isActive == true
            val now = monotonicClock()
            val eqRefAt = maxOf(lastEventQueueOkAt, eventQueueStartedAt)
            val eqStalled = hasEventQueueCap && eqRefAt > 0L && (now - eqRefAt) > eventQueueStaleTimeoutMs
            if (capsActive && !eqStalled) return

            val reason = if (!capsActive) "inactive" else "stalled (${now - eqRefAt}ms > ${eventQueueStaleTimeoutMs}ms)"
            val attempts = ++eventQueueRecoveryAttempts
            val recoveryLimit = effectiveEventQueueWatchdogRecoveries(
                maxEventQueueWatchdogRecoveries,
                seedCapabilityConsumed,
                hasEventQueueCap,
            )
            val giveUp = attempts > recoveryLimit
            errorRecoveryManager?.logTelemetry(
                "caps",
                "EVENT_QUEUE_WATCHDOG_RECOVERY",
                "reason=$reason action=${if (giveUp) "give-up" else "restart"} " +
                    "recoveries=$attempts limit=$recoveryLimit seedConsumed=$seedCapabilityConsumed " +
                    "eqOkAgeMs=${if (lastEventQueueOkAt == 0L) -1 else now - lastEventQueueOkAt}",
            )
            if (giveUp) {
                _capabilities.value = emptyMap()
                environmentBaseUrl = null
                teardown(preserveVoiceIntent = true)
                _notices.tryEmit(
                    ViewerNotice.Disconnected(
                        reason = "The region's event queue stopped responding and could not be restored",
                        typedReason = DisconnectReason.EventQueueUnresponsive,
                    ),
                )
                return
            }

            // Preserve single-use seed semantics and lastEventQueueAck across restarts without
            // refreshing lastEventQueueOkAt or resetting eventQueueRecoveryAttempts.
            eventQueueStartedAt = now
            evictIdleHttpConnections()
            if (hasEventQueueCap) {
                startCaps(seed, preserveEnvironment = true, reuseExistingCaps = true)
            } else if (needsInitialSeed) {
                startCaps(seed, preserveEnvironment = true, reuseExistingCaps = false)
            }
        }
    }

    fun evictIdleHttpConnections() {
        with(session) {
            http.evictIdleConnections()
            if (eventQueueHttp !== http) {
                eventQueueHttp.evictIdleConnections()
            }
        }
    }

    private suspend fun recoverFromUnresponsiveCircuit(c: Circuit) {
        with(session) {
            if (_state.value != ConnectionState.CONNECTED || circuit !== c) return
            submitTransportRecovery(
                trigger = TransportRecoveryTrigger.WATCHDOG,
                targetCircuit = c,
            )
        }
    }

    /**
     * Submit an in-world abuse report explicitly confirmed by the resident.
     *
     * When [AbuseReportRequest.screenshotJ2kBytes] is non-empty and the simulator advertises
     * `SendUserReportWithScreenshot`, posts the LLSD metadata payload to the capability and uploads
     * the encoded JPEG2000 codestream to the returned one-time `uploader` URL (matching Official
     * Viewer `llfloaterreporter.cpp`). When the capability is absent or no screenshot is attached,
     * falls back cleanly to reliable zerocoded UDP `UserReport` (Low 133).
     */
    suspend fun submitAbuseReport(request: AbuseReportRequest): AbuseReportResult {
        with(session) {
            requireConnected()
            val cleanSummary = request.summary.trim()
            require(cleanSummary.isNotEmpty()) { "Abuse report summary must not be blank" }
            val cleanDetails = request.details.trim()
            val resolvedPosition = request.position ?: _agentPosition.value ?: Vec3.ZERO
            val resolvedRegionName = request.regionName?.takeIf { it.isNotBlank() }
                ?: _region.value?.name.orEmpty()
            val resolvedRegionId = request.regionId ?: _region.value?.regionId ?: Messages.NULL_UUID
            val resolvedVersion = request.versionString?.takeIf { it.isNotBlank() } ?: ViewerIdentity.IDENTITY

            val screenshotBytes = request.screenshotJ2kBytes?.takeIf { it.isNotEmpty() }
            val capUrl = _capabilities.value["SendUserReportWithScreenshot"]?.takeIf { it.isNotBlank() }

            if (screenshotBytes != null && capUrl != null) {
                val _ = endpointPolicy.requireHttpsOrLoopbackOrGridOptIn(capUrl)
                val _ = endpointPolicy.validateUrl(capUrl, allowUnresolvedHost = true)
                val screenshotId = request.screenshotId?.takeUnless { it == Messages.NULL_UUID } ?: UUID.randomUUID()
                val payloadMap = AbuseReportCodec.toLlsdMap(
                    request = request.copy(summary = cleanSummary, details = cleanDetails),
                    resolvedPosition = resolvedPosition,
                    resolvedRegionName = resolvedRegionName,
                    resolvedRegionId = resolvedRegionId,
                    resolvedScreenshotId = screenshotId,
                    resolvedVersionString = resolvedVersion,
                )
                val step1 = http.post(
                    capUrl,
                    Llsd.toXml(payloadMap).toByteArray(Charsets.UTF_8),
                    "application/llsd+xml",
                    mapOf("Accept" to "application/llsd+xml"),
                    30_000,
                    maxResponseBytes = Caps.MAX_CAPABILITY_RESPONSE_BYTES,
                )
                if (!step1.ok) {
                    throw java.io.IOException("Abuse report submission failed (HTTP ${step1.status}).")
                }
                val m1 = Llsd.parseXml(step1.body).asLlsdMap().orEmpty()
                val uploader = m1["uploader"]?.toString()?.takeIf { it.isNotBlank() }
                if (uploader != null) {
                    validateUploaderUrl(uploader)
                    val step2 = http.post(
                        uploader,
                        screenshotBytes,
                        "application/octet-stream",
                        mapOf("Accept" to "application/llsd+xml"),
                        45_000,
                        maxResponseBytes = Caps.MAX_CAPABILITY_RESPONSE_BYTES,
                    )
                    if (!step2.ok) {
                        throw java.io.IOException("Abuse report screenshot upload failed (HTTP ${step2.status}).")
                    }
                    val m2 = Llsd.parseXml(step2.body).asLlsdMap().orEmpty()
                    val state = m2["state"]?.toString()
                    if (state != null && state != "complete") {
                        val err = m2["error"].asLlsdMap()?.get("message")?.toString()
                            ?: "Abuse report screenshot upload failed ($state)."
                        throw java.io.IOException(err)
                    }
                    return AbuseReportResult(
                        transport = AbuseReportTransport.CAPABILITY_WITH_SCREENSHOT,
                        screenshotUploaded = true,
                        screenshotId = screenshotId,
                        message = "Abuse report submitted with screenshot.",
                    )
                }
                val state = m1["state"]?.toString()
                if (state == "complete") {
                    return AbuseReportResult(
                        transport = AbuseReportTransport.CAPABILITY_WITH_SCREENSHOT,
                        screenshotUploaded = false,
                        screenshotId = screenshotId,
                        message = "Abuse report submitted.",
                    )
                }
                val err = m1["error"].asLlsdMap()?.get("message")?.toString()
                    ?: "Simulator did not return a screenshot uploader URL."
                throw java.io.IOException(err)
            }

            val c = circuit ?: throw java.io.IOException("No active simulator circuit.")
            c.send(
                Messages.userReport(
                    agentId = agentId,
                    sessionId = sessionId,
                    reportType = request.reportType,
                    category = request.category.id,
                    position = resolvedPosition,
                    checkFlags = request.checkFlags,
                    screenshotId = Messages.NULL_UUID,
                    objectId = request.objectId ?: Messages.NULL_UUID,
                    abuserId = request.abuserId ?: Messages.NULL_UUID,
                    abuseRegionName = resolvedRegionName,
                    abuseRegionId = resolvedRegionId,
                    summary = cleanSummary,
                    details = cleanDetails,
                    versionString = resolvedVersion,
                ),
            )
            val confirmation = if (screenshotBytes != null) {
                "Abuse report submitted via simulator (screenshot upload unavailable in this region)."
            } else {
                "Abuse report submitted."
            }
            return AbuseReportResult(
                transport = AbuseReportTransport.UDP_FALLBACK,
                screenshotUploaded = false,
                screenshotId = null,
                message = confirmation,
            )
        }
    }

    /**
     * Prepends hydrated historical local/IM entries before any live session entries without
     * advancing live IDs, incrementing unread counts, or emitting live notifications.
     * Repeated calls replace previously hydrated local entries idempotently, atomically preserve
     * any historical server DM entries (`serverMessageId != null`) that arrived concurrently
     * while server DM sync is enabled, and deduplicate historical IMs against any live or
     * `ReadOfflineMsgs` entries already present.
     */
    fun hydrateChatHistory(entries: List<ChatEntry>) {
        with(session) {
            val historical = entries.filter { it.isHistorical && it.id < 0L }
            _chat.update { current ->
                val preserveServerDms = _serverDmSyncEnabled.value
                val live = ArrayList<ChatEntry>()
                val existingServerDms = ArrayList<ChatEntry>()
                for (entry in current) {
                    if (!entry.isHistorical) {
                        live.add(entry)
                    } else if (preserveServerDms && entry.serverMessageId != null) {
                        existingServerDms.add(entry)
                    }
                }
                val mergedHistorical = if (existingServerDms.isEmpty()) {
                    historical
                } else {
                    val nonImHistorical = ArrayList<ChatEntry>()
                    val incomingImsBySession = LinkedHashMap<UUID, MutableList<ChatEntry>>()
                    for (entry in historical) {
                        val sid = entry.sessionId
                        if (entry.kind == ChatKind.IM && sid != null) {
                            incomingImsBySession.getOrPut(sid) { ArrayList() }.add(entry)
                        } else {
                            nonImHistorical.add(entry)
                        }
                    }
                    val serverDmsBySession = LinkedHashMap<UUID, MutableList<ChatEntry>>()
                    for (entry in existingServerDms) {
                        val sid = entry.sessionId
                        if (entry.kind == ChatKind.IM && sid != null) {
                            serverDmsBySession.getOrPut(sid) { ArrayList() }.add(entry)
                        } else {
                            nonImHistorical.add(entry)
                        }
                    }
                    val allSessionIds = LinkedHashSet<UUID>(serverDmsBySession.size + incomingImsBySession.size)
                    allSessionIds.addAll(serverDmsBySession.keys)
                    allSessionIds.addAll(incomingImsBySession.keys)

                    val combined = ArrayList<ChatEntry>(nonImHistorical.size + existingServerDms.size + historical.size)
                    combined.addAll(nonImHistorical)
                    for (sid in allSessionIds) {
                        val serverList = serverDmsBySession[sid]
                        val incomingList = incomingImsBySession[sid]
                        when {
                            serverList.isNullOrEmpty() && !incomingList.isNullOrEmpty() -> combined.addAll(incomingList)

                            !serverList.isNullOrEmpty() && incomingList.isNullOrEmpty() -> combined.addAll(serverList)

                            !serverList.isNullOrEmpty() && !incomingList.isNullOrEmpty() -> {
                                combined.addAll(
                                    ChatHistoryDeduplicator.mergeImSources(
                                        primary = serverList,
                                        secondary = incomingList,
                                    ),
                                )
                            }
                        }
                    }
                    combined.sortWith(compareBy<ChatEntry> { it.timestampMs }.thenBy { it.id })
                    combined
                }
                val dedupedHistorical = ChatHistoryDeduplicator.filterHistoricalDuplicatesAgainstLive(
                    historical = mergedHistorical,
                    live = live,
                )
                (dedupedHistorical + live).takeLast(effectiveMaxChatEntries)
            }
            _chatHistoryHydrationInvocations.update { it + 1 }
        }
    }

    /**
     * Prepends hydrated historical group chat entries per group before any live session entries
     * without starting group sessions, incrementing unread counts, or emitting notifications.
     * Repeated calls replace previously hydrated entries idempotently.
     */
    fun hydrateGroupChatHistory(byGroup: Map<UUID, List<GroupChatEntry>>) {
        with(session) {
            var evictedByLru = false
            _groupChat.update { current ->
                val next = LinkedHashMap<UUID, List<GroupChatEntry>>()
                for ((groupId, existing) in current) {
                    val live = existing.filterNot { it.isHistorical }
                    if (live.isNotEmpty()) {
                        next[groupId] = live.takeLast(effectiveMaxGroupChatPerSession)
                    }
                }
                for ((groupId, entries) in byGroup) {
                    val historical = entries.filter { it.isHistorical && it.id < 0L }
                    if (historical.isEmpty()) continue
                    val live = next.remove(groupId).orEmpty()
                    next[groupId] = (historical + live).takeLast(effectiveMaxGroupChatPerSession)
                }
                val evictedSessions = if (next.size > effectiveMaxRetainedGroupChatSessions) ArrayList<UUID>(2) else null
                pruneSessionMapLru(
                    map = next,
                    maxSessions = effectiveMaxRetainedGroupChatSessions,
                    protectedId = null,
                    activeIds = startedGroupSessions.keys,
                    evictedSessionsOut = evictedSessions,
                )
                evictedByLru = !evictedSessions.isNullOrEmpty()
                next
            }
            val budgetEviction = enforceGlobalGroupAndConferenceChatBudget()
            if (evictedByLru || budgetEviction != null) {
                recomputeChatUnreadState()
            }
            _groupChatHistoryHydrationInvocations.update { it + 1 }
        }
    }

    /** Removes all hydrated historical chat, server DM history, and group chat entries while preserving live messages. */
    fun clearHistoricalChat() {
        with(session) {
            synchronized(serverDmCacheLock) {
                cancelAndClearServerDmHistoryLocked()
                _chat.update { current -> current.filterNot { it.isHistorical } }
            }
            _groupChat.update { current ->
                val next = LinkedHashMap<UUID, List<GroupChatEntry>>()
                for ((groupId, entries) in current) {
                    val live = entries.filterNot { it.isHistorical }
                    if (live.isNotEmpty()) {
                        next[groupId] = live
                    }
                }
                next
            }
        }
    }

    /** Clears all retained in-memory local, IM, group, and conference transcripts and unread cursors. */
    fun clearRetainedChat() {
        with(session) {
            _chat.value = emptyList()
            _groupChat.value = emptyMap()
            _conferenceChat.value = emptyMap()
            resetUnreadCounts()
        }
    }

    /** Append a user-visible local system message to the chat transcript (e.g. slash command errors). */
    fun appendSystemMessage(text: String) {
        with(session) {
            val clean = text.trim()
            if (clean.isNotEmpty()) system(clean)
        }
    }

    fun <T> pruneSessionMapLru(
        map: LinkedHashMap<UUID, List<T>>,
        maxSessions: Int,
        protectedId: UUID?,
        activeIds: Set<UUID>,
        evictedSessionsOut: MutableList<UUID>? = null,
    ) {
        with(session) {
            while (map.size > maxSessions) {
                val victim =
                    map.keys.firstOrNull { it != protectedId && it !in activeIds }
                        ?: map.keys.firstOrNull { it != protectedId }
                        ?: break
                val _ = map.remove(victim)
                if (evictedSessionsOut != null) {
                    val _ = evictedSessionsOut.add(victim)
                }
            }
        }
    }

    fun enforceGlobalGroupAndConferenceChatBudget(
        protectedGroupId: UUID? = null,
        protectedConferenceId: UUID? = null,
    ): BudgetEviction? {
        with(session) {
            synchronized(chatBudgetLock) {
                val currentGroups = _groupChat.value
                val currentConferences = _conferenceChat.value
                var total = currentGroups.values.sumOf { it.size } + currentConferences.values.sumOf { it.size }
                if (total <= effectiveMaxTotalGroupAndConferenceChatEntries) return null

                val groups = LinkedHashMap<UUID, List<GroupChatEntry>>(currentGroups)
                val conferences = LinkedHashMap<UUID, List<ConferenceChatEntry>>(currentConferences)
                val activeGroups = startedGroupSessions.keys.toSet()
                val activeConferences = _conferenceSessions.value.keys
                val eviction = BudgetEviction()
                var groupsModified = false
                var conferencesModified = false

                fun <T> shedFromMap(
                    map: LinkedHashMap<UUID, List<T>>,
                    protectedId: UUID?,
                    onlyInactive: Boolean,
                    activeIds: Set<UUID>,
                    onRemoveSession: (UUID) -> Unit,
                    onTrimEntries: (UUID, List<T>) -> Unit,
                ): Boolean {
                    if (total <= effectiveMaxTotalGroupAndConferenceChatEntries) return false
                    var modified = false
                    val candidates = map.keys.filter { id ->
                        id != protectedId && (!onlyInactive || id !in activeIds)
                    }
                    for (id in candidates) {
                        if (total <= effectiveMaxTotalGroupAndConferenceChatEntries) break
                        val list = map[id] ?: continue
                        val excess = total - effectiveMaxTotalGroupAndConferenceChatEntries
                        if (list.size <= excess) {
                            val _ = map.remove(id)
                            total -= list.size
                            onRemoveSession(id)
                            modified = true
                        } else {
                            val shed = list.subList(0, excess)
                            val remaining = ArrayList<T>(list.size - excess)
                            val _ = remaining.addAll(list.subList(excess, list.size))
                            map[id] = remaining
                            total -= excess
                            onTrimEntries(id, shed)
                            modified = true
                        }
                    }
                    return modified
                }

                // Pass 1: shed oldest inactive group and conference maps first.
                if (shedFromMap(groups, protectedGroupId, onlyInactive = true, activeIds = activeGroups, eviction::addRemovedGroupSession, eviction::addTrimmedGroupEntries)) {
                    groupsModified = true
                }
                if (shedFromMap(conferences, protectedConferenceId, onlyInactive = true, activeIds = activeConferences, eviction::addRemovedConferenceSession, eviction::addTrimmedConferenceEntries)) {
                    conferencesModified = true
                }

                // Pass 2: if still over budget, shed oldest non-protected maps regardless of active state.
                if (shedFromMap(groups, protectedGroupId, onlyInactive = false, activeIds = activeGroups, eviction::addRemovedGroupSession, eviction::addTrimmedGroupEntries)) {
                    groupsModified = true
                }
                if (shedFromMap(conferences, protectedConferenceId, onlyInactive = false, activeIds = activeConferences, eviction::addRemovedConferenceSession, eviction::addTrimmedConferenceEntries)) {
                    conferencesModified = true
                }

                // Pass 3: if even the single protected session exceeds the global cap, trim its oldest entries.
                if (total > effectiveMaxTotalGroupAndConferenceChatEntries && protectedGroupId != null) {
                    groups[protectedGroupId]?.let { list ->
                        val excess = total - effectiveMaxTotalGroupAndConferenceChatEntries
                        val keep = (list.size - excess).coerceAtLeast(1)
                        val dropCount = list.size - keep
                        if (dropCount > 0) {
                            val shed = list.subList(0, dropCount)
                            val remaining = ArrayList<GroupChatEntry>(keep)
                            val _ = remaining.addAll(list.subList(dropCount, list.size))
                            groups[protectedGroupId] = remaining
                            total -= dropCount
                            eviction.addTrimmedGroupEntries(protectedGroupId, shed)
                            groupsModified = true
                        }
                    }
                }
                if (total > effectiveMaxTotalGroupAndConferenceChatEntries && protectedConferenceId != null) {
                    conferences[protectedConferenceId]?.let { list ->
                        val excess = total - effectiveMaxTotalGroupAndConferenceChatEntries
                        val keep = (list.size - excess).coerceAtLeast(1)
                        val dropCount = list.size - keep
                        if (dropCount > 0) {
                            val shed = list.subList(0, dropCount)
                            val remaining = ArrayList<ConferenceChatEntry>(keep)
                            val _ = remaining.addAll(list.subList(dropCount, list.size))
                            conferences[protectedConferenceId] = remaining
                            total -= dropCount
                            eviction.addTrimmedConferenceEntries(protectedConferenceId, shed)
                            conferencesModified = true
                        }
                    }
                }

                if (groupsModified) _groupChat.value = groups
                if (conferencesModified) _conferenceChat.value = conferences
                return if (groupsModified || conferencesModified) eviction else null
            }
        }
    }

    fun addChat(e: ChatEntry, trackUnread: Boolean = true) {
        val _ = appendChatEntry(trackUnread) { e }
    }

    /** Allocate the live ID and append the entry under the same budget lock. */
    fun appendLiveChat(trackUnread: Boolean = true, create: (Long) -> ChatEntry): Long = appendChatEntry(trackUnread) { create(session.nextId()) }.id

    private fun appendChatEntry(trackUnread: Boolean, create: () -> ChatEntry): ChatEntry = with(session) {
        val e = synchronized(chatBudgetLock) {
            val e = create()
            synchronized(unreadCursorLock) {
                if (!trackUnread && e.kind != ChatKind.IM) {
                    val _ = nonUnreadLocalIds.add(e.id)
                }
                var evictedSingle: ChatEntry? = null
                var evictedMany: List<ChatEntry>? = null
                _chat.update { cur ->
                    val dupIdx = if (!e.isHistorical && e.kind == ChatKind.IM) {
                        cur.indexOfFirst { existing ->
                            existing.isHistorical && ChatHistoryDeduplicator.isDuplicateIm(existing, e)
                        }
                    } else {
                        -1
                    }
                    val base = if (dupIdx >= 0) {
                        ArrayList<ChatEntry>(cur.size - 1).apply {
                            val _ = addAll(cur.subList(0, dupIdx))
                            val _ = addAll(cur.subList(dupIdx + 1, cur.size))
                        }
                    } else {
                        cur
                    }
                    val maxEntries = effectiveMaxChatEntries
                    if (base.size >= maxEntries) {
                        val dropCount = (base.size + 1) - maxEntries
                        if (dropCount == 1) {
                            evictedSingle = base[0]
                            evictedMany = null
                        } else {
                            evictedSingle = null
                            evictedMany = base.subList(0, dropCount)
                        }
                        val next = ArrayList<ChatEntry>(maxEntries)
                        val _ = next.addAll(base.subList(dropCount, base.size))
                        val _ = next.add(e)
                        next
                    } else {
                        evictedSingle = null
                        evictedMany = null
                        val next = ArrayList<ChatEntry>(base.size + 1)
                        val _ = next.addAll(base)
                        val _ = next.add(e)
                        next
                    }
                }

                val muted = _mutedIds.value
                val self = agentIdBacking
                val prevLocalCount = unreadLocalCount
                val appendedImSid = if (e.kind == ChatKind.IM) e.sessionId else null
                val prevAppendedImCount = if (appendedImSid != null) (unreadImCountsBacking[appendedImSid] ?: 0) else 0
                var otherImChanged = false

                if (isChatEntryUnread(e, self, muted)) {
                    if (e.kind == ChatKind.IM) {
                        if (appendedImSid != null) {
                            incrementUnreadMapCounter(unreadImCountsBacking, appendedImSid)
                        }
                    } else {
                        unreadLocalCount++
                    }
                }

                fun handleEvictedChatEntry(evicted: ChatEntry) {
                    if (isChatEntryUnread(evicted, self, muted)) {
                        if (evicted.kind == ChatKind.IM) {
                            val sid = evicted.sessionId
                            if (sid != null && decrementUnreadMapCounter(unreadImCountsBacking, sid) && sid != appendedImSid) {
                                otherImChanged = true
                            }
                        } else if (unreadLocalCount > 0) {
                            unreadLocalCount--
                        }
                    }
                    if (evicted.kind != ChatKind.IM) {
                        val _ = nonUnreadLocalIds.remove(evicted.id)
                    }
                }

                evictedSingle?.let(::handleEvictedChatEntry)
                evictedMany?.let { evictedList ->
                    for (evicted in evictedList) {
                        handleEvictedChatEntry(evicted)
                    }
                }

                val localChanged = unreadLocalCount != prevLocalCount
                val imChanged = otherImChanged ||
                    (appendedImSid != null && (unreadImCountsBacking[appendedImSid] ?: 0) != prevAppendedImCount)
                publishChatUnreadChanges(
                    localChanged = localChanged,
                    imChanged = imChanged,
                )
            }
            e
        }
        recentPeopleTracker.recordChatEntry(
            entry = e,
            selfId = agentIdBacking,
            knownNameLookup = { id -> names[id] },
        )?.let { _recentPeople.value = it }
        e
    }
}
