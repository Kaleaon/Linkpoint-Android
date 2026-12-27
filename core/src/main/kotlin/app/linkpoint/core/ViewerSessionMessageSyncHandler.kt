package app.linkpoint.core

import app.linkpoint.core.ViewerSession.BudgetEviction
import app.linkpoint.core.ViewerSession.ChatSessionRequestResult
import app.linkpoint.core.ViewerSession.Companion.DEFAULT_BACKGROUND_HEARTBEAT_TIMEOUT_MS
import app.linkpoint.core.ViewerSession.Companion.HOVER_CONFIRM_EPSILON
import app.linkpoint.core.ViewerSession.Companion.HOVER_OVERRIDE_GRACE_MS
import app.linkpoint.core.ViewerSession.Companion.MAX_HOVER_HEIGHT
import app.linkpoint.core.ViewerSession.Companion.MIN_HOVER_HEIGHT
import app.linkpoint.core.ViewerSession.Companion.SCRIPT_DIALOG_SUPERSEDED_SUMMARY
import app.linkpoint.core.ViewerSession.Companion.sortRegionSearchResults
import app.linkpoint.core.ViewerSession.TeleportProtocolStage
import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import app.linkpoint.core.scene.METHOD_GLTF_MATERIAL_OVERRIDE
import app.linkpoint.core.scene.ObjectDecoder
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.parseOverridePayload
import app.linkpoint.core.terrain.TerrainDecoder
import app.linkpoint.core.tools.MapTiles
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.serialization.json.put
import java.util.UUID

internal class ViewerSessionMessageSyncHandler(
    private val session: ViewerSession,
) {
    private val coarseTrackingNameHandler = ViewerSessionCoarseTrackingNameHandler(session)
    private val serverDmSyncHandler = ViewerSessionServerDmSyncHandler(session, coarseTrackingNameHandler)
    private val powerWatchdogHandler = ViewerSessionPowerWatchdogHandler(session)
    private val abuseChatHydrationHandler = ViewerSessionAbuseChatHydrationHandler(session, serverDmSyncHandler)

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
                            inventoryRlvaHandler.enforceRlvaPendingSitRestrictions()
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
                        coarseTrackingNameHandler.pruneFriendLocations(m.ids)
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
                        coarseTrackingNameHandler.updateFriendLocationFromReply(tracked, allowCache = allowCache)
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
                    coarseTrackingNameHandler.applyCoarse(m, detectTransitions = true)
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
                    coarseTrackingNameHandler.pruneFriendLocations(listOf(exId))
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
                        coarseTrackingNameHandler.pruneFriendLocations(revokedMapIds)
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

    suspend fun fetchOfflineMsgs(caps: Map<String, String>) = serverDmSyncHandler.fetchOfflineMsgs(caps)
    fun requestOfflineMsgsUdpFallback() = serverDmSyncHandler.requestOfflineMsgsUdpFallback()
    fun setServerDmSyncEnabled(enabled: Boolean) = serverDmSyncHandler.setServerDmSyncEnabled(enabled)
    fun configureConnectedForServerDmTest(
        agentId: UUID,
        mutedIds: Set<UUID> = emptySet(),
        capabilities: Map<String, String> = emptyMap(),
    ) = serverDmSyncHandler.configureConnectedForServerDmTest(agentId, mutedIds, capabilities)
    fun launchServerDmHistoryHydration(caps: Map<String, String>) = serverDmSyncHandler.launchServerDmHistoryHydration(caps)
    suspend fun fetchInitialServerDmHistory(
        conversationsUrl: String,
        historyUrl: String,
        me: UUID,
    ) = serverDmSyncHandler.fetchInitialServerDmHistory(conversationsUrl, historyUrl, me)
    fun ensureServerDmThreadLoaded(residentId: UUID) = serverDmSyncHandler.ensureServerDmThreadLoaded(residentId)
    fun requestOlderServerDmPage(residentId: UUID) = serverDmSyncHandler.requestOlderServerDmPage(residentId)
    fun trimServerDmHistoryToCaps(defaults: DeviceTierDefaults) = serverDmSyncHandler.trimServerDmHistoryToCaps(defaults)
    fun trimServerDmCaches(tier: MemoryTrimTier) = serverDmSyncHandler.trimServerDmCaches(tier)
    fun applyServerDmHistoryPages(me: UUID, pages: List<ServerDmHistoryPage>) = serverDmSyncHandler.applyServerDmHistoryPages(me, pages)
    fun cancelAndClearServerDmHistory() = serverDmSyncHandler.cancelAndClearServerDmHistory()
    fun sendFriendRequest(toId: UUID, message: String = "Would you like to be my friend?") = serverDmSyncHandler.sendFriendRequest(toId, message)
    fun offerTeleport(toId: UUID, message: String = "Join me") = serverDmSyncHandler.offerTeleport(toId, message)
    fun requestTeleport(toId: UUID, message: String = "Could you send me a teleport?") = serverDmSyncHandler.requestTeleport(toId, message)
    fun removeFriend(friendId: UUID) = serverDmSyncHandler.removeFriend(friendId)
    fun grantFriendRights(friendId: UUID, rightsMask: Int) = serverDmSyncHandler.grantFriendRights(friendId, rightsMask)
    fun findFriendOnMap(friendId: UUID) = serverDmSyncHandler.findFriendOnMap(friendId)
    fun requestFriendLocations(candidateIds: Collection<UUID>): Int = coarseTrackingNameHandler.requestFriendLocations(candidateIds)
    fun clearFriendLocations() = coarseTrackingNameHandler.clearFriendLocations()
    fun setHomeHere(): Boolean = coarseTrackingNameHandler.setHomeHere()
    fun createLandmarkHere(
        customName: String? = null,
        customDescription: String? = null,
        addToFavorites: Boolean = false,
        targetFolderId: UUID? = null,
    ): UUID? = coarseTrackingNameHandler.createLandmarkHere(customName, customDescription, addToFavorites, targetFolderId)
    fun setDisplayNameFormat(format: DisplayNameFormat) = coarseTrackingNameHandler.setDisplayNameFormat(format)
    fun applyAvatarNameUpdates(updated: Map<UUID, AvatarName>) = coarseTrackingNameHandler.applyAvatarNameUpdates(updated)
    fun sendLegacyUuidNameRequest(wanted: List<UUID>) = coarseTrackingNameHandler.sendLegacyUuidNameRequest(wanted)
    fun requestNames(wanted: List<UUID>) = coarseTrackingNameHandler.requestNames(wanted)
    suspend fun setDisplayName(newDisplayName: String): SetDisplayNameResult = coarseTrackingNameHandler.setDisplayName(newDisplayName)
    fun requestGroupNames(wanted: List<UUID>) = coarseTrackingNameHandler.requestGroupNames(wanted)
    fun applyAgentGroupList(list: List<GroupInfo>) = coarseTrackingNameHandler.applyAgentGroupList(list)
    fun applyGroupNames(updates: Map<UUID, String>) = coarseTrackingNameHandler.applyGroupNames(updates)
    fun activeCircuitPingSilenceMs(profile: BackgroundPowerProfile = session._powerProfile.value): Long? = powerWatchdogHandler.activeCircuitPingSilenceMs(profile)
    fun updateAgentPaused(paused: Boolean) = powerWatchdogHandler.updateAgentPaused(paused)
    fun setPocketModeEnabled(enabled: Boolean) = powerWatchdogHandler.setPocketModeEnabled(enabled)
    fun onBackgroundHeartbeat() = powerWatchdogHandler.onBackgroundHeartbeat()
    suspend fun onBackgroundHeartbeatAndFlush(
        timeoutMs: Long = DEFAULT_BACKGROUND_HEARTBEAT_TIMEOUT_MS,
    ) = powerWatchdogHandler.onBackgroundHeartbeatAndFlush(timeoutMs)
    fun sendActiveThrottleToAllCircuits() = powerWatchdogHandler.sendActiveThrottleToAllCircuits()
    fun setForeground(inForeground: Boolean) = powerWatchdogHandler.setForeground(inForeground)
    fun launchBackgroundPauseTimer(): Job = powerWatchdogHandler.launchBackgroundPauseTimer()
    fun completePendingBackgroundPause() = powerWatchdogHandler.completePendingBackgroundPause()
    fun resetAgentPauseState(rescheduleIfBackgrounded: Boolean = false): Job? = powerWatchdogHandler.resetAgentPauseState(rescheduleIfBackgrounded)
    fun syncAgentPauseOnConnected() = powerWatchdogHandler.syncAgentPauseOnConnected()
    fun syncAgentPauseOnConnected(
        immediateBackgroundPause: Boolean,
        syncPresence: Boolean = true,
    ) = powerWatchdogHandler.syncAgentPauseOnConnected(immediateBackgroundPause, syncPresence)
    fun idleAgentUpdateIntervalMs(): Long = powerWatchdogHandler.idleAgentUpdateIntervalMs()
    fun activeWatchdogIntervalMs(): Long = powerWatchdogHandler.activeWatchdogIntervalMs()
    fun hasActiveAgentUpdateInput(
        flags: Long = session.controlFlags,
        autoPilotState: AutoPilotState = session._autoPilot.value,
    ): Boolean = powerWatchdogHandler.hasActiveAgentUpdateInput(flags, autoPilotState)
    fun wakeAgentUpdateOnIdleToActive(
        wasActive: Boolean,
        isActive: Boolean = session.hasActiveAgentUpdateInput(),
    ) = powerWatchdogHandler.wakeAgentUpdateOnIdleToActive(wasActive, isActive)
    fun agentUpdateDelayMs(): Long = powerWatchdogHandler.agentUpdateDelayMs()
    suspend fun agentUpdateLoop() = powerWatchdogHandler.agentUpdateLoop()
    suspend fun watchdog() = powerWatchdogHandler.watchdog()
    fun evictIdleHttpConnections() = powerWatchdogHandler.evictIdleHttpConnections()
    fun appendGroupChatEntry(
        groupId: UUID,
        fromId: UUID?,
        fromName: String,
        text: String,
        outgoing: Boolean,
        fromLocalSend: Boolean = false,
    ) = abuseChatHydrationHandler.appendGroupChatEntry(groupId, fromId, fromName, text, outgoing, fromLocalSend)
    fun handleIncomingConferenceInvitation(
        confSessionId: UUID,
        senderId: UUID?,
        senderName: String,
        sessionName: String?,
        messageText: String,
    ) = abuseChatHydrationHandler.handleIncomingConferenceInvitation(confSessionId, senderId, senderName, sessionName, messageText)
    fun trimParticipantsMapToCap(
        participants: LinkedHashMap<UUID, GroupSessionParticipant>,
        maxParticipants: Int,
        protectedSelfId: UUID?,
    ) = abuseChatHydrationHandler.trimParticipantsMapToCap(participants, maxParticipants, protectedSelfId)
    fun appendConferenceChatEntry(
        confSessionId: UUID,
        fromId: UUID?,
        fromName: String,
        text: String,
        outgoing: Boolean,
        fromLocalSend: Boolean = false,
    ) = abuseChatHydrationHandler.appendConferenceChatEntry(confSessionId, fromId, fromName, text, outgoing, fromLocalSend)
    suspend fun postChatSessionRequest(
        capUrl: String,
        method: String,
        groupSessionId: UUID,
        params: Any? = null,
    ): ChatSessionRequestResult = abuseChatHydrationHandler.postChatSessionRequest(capUrl, method, groupSessionId, params)
    suspend fun setGroupParticipantMute(
        groupId: UUID,
        targetAgentId: UUID,
        muteText: Boolean,
        muteVoice: Boolean,
    ): GroupModerationResult = abuseChatHydrationHandler.setGroupParticipantMute(groupId, targetAgentId, muteText, muteVoice)
    suspend fun acceptIncomingVoiceCall(callId: String? = null): Boolean = abuseChatHydrationHandler.acceptIncomingVoiceCall(callId)
    fun rejectIncomingVoiceCall(callId: String? = null): Boolean = abuseChatHydrationHandler.rejectIncomingVoiceCall(callId)
    fun sendChat(text: String, chatType: Int = 1, channel: Int = 0) = abuseChatHydrationHandler.sendChat(text, chatType, channel)
    fun setLocalChatTyping(typing: Boolean) = abuseChatHydrationHandler.setLocalChatTyping(typing)
    suspend fun submitAbuseReport(request: AbuseReportRequest): AbuseReportResult = abuseChatHydrationHandler.submitAbuseReport(request)
    fun hydrateChatHistory(entries: List<ChatEntry>) = abuseChatHydrationHandler.hydrateChatHistory(entries)
    fun hydrateGroupChatHistory(byGroup: Map<UUID, List<GroupChatEntry>>) = abuseChatHydrationHandler.hydrateGroupChatHistory(byGroup)
    fun clearHistoricalChat() = abuseChatHydrationHandler.clearHistoricalChat()
    fun clearRetainedChat() = abuseChatHydrationHandler.clearRetainedChat()
    fun appendSystemMessage(text: String) = abuseChatHydrationHandler.appendSystemMessage(text)
    fun <T> pruneSessionMapLru(
        map: LinkedHashMap<UUID, List<T>>,
        maxSessions: Int,
        protectedId: UUID?,
        activeIds: Set<UUID>,
        evictedSessionsOut: MutableList<UUID>? = null,
    ) = abuseChatHydrationHandler.pruneSessionMapLru(map, maxSessions, protectedId, activeIds, evictedSessionsOut)
    fun enforceGlobalGroupAndConferenceChatBudget(
        protectedGroupId: UUID? = null,
        protectedConferenceId: UUID? = null,
    ): BudgetEviction? = abuseChatHydrationHandler.enforceGlobalGroupAndConferenceChatBudget(protectedGroupId, protectedConferenceId)
    fun addChat(e: ChatEntry, trackUnread: Boolean = true) = abuseChatHydrationHandler.addChat(e, trackUnread)
    fun appendLiveChat(trackUnread: Boolean = true, create: (Long) -> ChatEntry): Long = abuseChatHydrationHandler.appendLiveChat(trackUnread, create)
}
