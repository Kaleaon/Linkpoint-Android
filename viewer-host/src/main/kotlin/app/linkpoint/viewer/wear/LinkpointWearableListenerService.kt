package app.linkpoint.viewer.wear

import android.content.Context
import android.util.Log
import app.linkpoint.core.acceptOfferResult
import app.linkpoint.core.mcp.QuickRoutine
import app.linkpoint.core.mcp.QuickRoutineStatus
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.OutfitsInventorySnapshot
import app.linkpoint.core.model.PendingOffer
import app.linkpoint.core.model.SessionActionResult
import app.linkpoint.core.net.Messages
import app.linkpoint.core.offerTeleportResult
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.sendInstantMessageResult
import app.linkpoint.core.teleportHomeResult
import app.linkpoint.core.tools.ActiveGesture
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.core.wear.WearCameraCaptureState
import app.linkpoint.core.wear.WearCameraStatusSnapshot
import app.linkpoint.core.wear.WearCommand
import app.linkpoint.core.wear.WearLocalChatType
import app.linkpoint.core.wear.WearOpaquePeerToken
import app.linkpoint.core.wear.WearOutfitSwitchState
import app.linkpoint.viewer.LocalizedContextProvider
import app.linkpoint.viewer.SessionPresenceSnapshot
import app.linkpoint.viewer.SessionPresenceStore
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.ViewerService
import app.linkpoint.viewer.audio.UiSoundEffect
import app.linkpoint.viewer.formatOutfitActionOutcome
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.tiles.handleAwayTileClick
import app.linkpoint.viewer.tiles.handleVoiceMuteTileClick
import app.linkpoint.viewer.wearOutfitFolderAndHandleOutcome
import app.linkpoint.viewer.world.SnapshotCapture
import com.google.android.gms.wearable.CapabilityInfo
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.WearableListenerService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.UUID

/**
 * Result of executing a [WearCommand] on the phone viewer.
 */
data class WearCommandResult(
    val executed: Boolean,
    val publishedSnapshot: SessionPresenceSnapshot,
)

/**
 * Returns `true` when a Wear OS watch IM reply is permitted under the current Privacy Shield and
 * RLVa `@sendim` enforcement policy.
 */
fun canSendWearImReply(
    privacyShieldActive: Boolean,
    rlvaEnabled: Boolean,
    canSendIm: Boolean,
): Boolean = !privacyShieldActive && (!rlvaEnabled || canSendIm)

/**
 * Returns `true` when a Wear OS watch local chat message is permitted under the current Privacy
 * Shield and RLVa `@sendchat` enforcement policy.
 */
fun canSendWearLocalChat(
    privacyShieldActive: Boolean,
    rlvaEnabled: Boolean,
    canSendChat: Boolean,
): Boolean = !privacyShieldActive && (!rlvaEnabled || canSendChat)

/**
 * Returns `true` when triggering a synced gesture from Wear OS is permitted under the current
 * Privacy Shield, RLVa `@showinv`, and RLVa `@sendgesture` enforcement policy.
 */
fun canTriggerWearGesture(
    privacyShieldActive: Boolean,
    hideInventory: Boolean,
    rlvaEnabled: Boolean,
    canSendGesture: Boolean,
): Boolean = !privacyShieldActive && !hideInventory && (!rlvaEnabled || canSendGesture)

fun handleWearSendLocalChat(
    host: ViewerHost,
    message: String,
    chatType: WearLocalChatType,
    sendChat: ((String, Int, Int) -> Unit)? = null,
): Boolean {
    val trimmed = message.trim()
    if (trimmed.isEmpty()) return false
    if (host.session.state.value != ConnectionState.CONNECTED) return false
    if (!canSendWearLocalChat(
            privacyShieldActive = host.privacyShieldState.value.isActive,
            rlvaEnabled = host.rlvaEnabled.value,
            canSendChat = host.session.rlva.canSendChat(0),
        )
    ) {
        return false
    }
    return if (sendChat != null) {
        runCatching {
            sendChat(trimmed, chatType.wireChatType, 0)
        }.isSuccess
    } else {
        runCatching {
            host.session.sendChat(text = trimmed, chatType = chatType.wireChatType, channel = 0)
        }.isSuccess
    }
}

fun handleWearTriggerGesture(
    context: Context,
    host: ViewerHost,
    itemId: String,
    playGesture: ((ActiveGesture) -> Unit)? = null,
): Boolean {
    val state = host.session.state.value
    val privacyPolicy = host.currentWearCompanionPrivacyPolicy()
    val permitted = state == ConnectionState.CONNECTED && canTriggerWearGesture(
        privacyShieldActive = privacyPolicy.privacyShieldActive,
        hideInventory = privacyPolicy.hideInventory,
        rlvaEnabled = host.rlvaEnabled.value,
        canSendGesture = host.session.rlva.canSendGesture(),
    )
    if (!permitted) {
        val _ = WearCompanionPublisher.publishActiveGestures(
            context = context,
            snapshot = WearCompanionSnapshotMapper.mapActiveGestures(
                connectionState = state,
                activeGestures = emptyList(),
                privacyPolicy = privacyPolicy,
            ),
            forceImmediate = true,
            alreadyNormalized = true,
        )
        return false
    }
    val targetUuid = runCatching { UUID.fromString(itemId) }.getOrNull() ?: return false
    val gesture = host.session.activeGestures.value
        .firstOrNull { it.itemId == targetUuid && it.loaded }
        ?: return false
    return if (playGesture != null) {
        runCatching {
            playGesture(gesture)
        }.isSuccess
    } else {
        runCatching {
            host.session.playGesture(gesture)
        }.isSuccess
    }
}

fun handleWearImReply(
    host: ViewerHost,
    peerId: String,
    message: String,
    peerName: String?,
    sendIm: ((UUID, String, String?) -> Unit)? = null,
): Boolean {
    if (host.session.state.value != ConnectionState.CONNECTED) return false
    val privacyPolicy = host.currentWearCompanionPrivacyPolicy()
    val isOpaqueToken = WearOpaquePeerToken.isValidToken(peerId)
    val targetUuid = if (isOpaqueToken) {
        if (privacyPolicy.privacyShieldActive || !privacyPolicy.hideNames) return false
        WearOpaqueImTokenStore.resolvePeerUuid(peerId) ?: return false
    } else {
        runCatching { UUID.fromString(peerId) }.getOrNull() ?: return false
    }
    val effectivePeerName = if (isOpaqueToken) {
        host.session.knownName(targetUuid)?.trim()?.takeIf { it.isNotEmpty() } ?: peerName
    } else {
        peerName
    }
    if (!canSendWearImReply(
            privacyShieldActive = privacyPolicy.privacyShieldActive,
            rlvaEnabled = host.rlvaEnabled.value,
            canSendIm = host.canSendImTo(targetUuid, effectivePeerName),
        )
    ) {
        return false
    }
    return if (sendIm != null) {
        runCatching {
            sendIm(targetUuid, message, effectivePeerName)
        }.isSuccess
    } else {
        runCatching {
            host.session.sendInstantMessageResult(
                toId = targetUuid,
                text = message,
                peerName = effectivePeerName,
            ).isExecuted
        }.getOrDefault(false)
    }
}

fun handleWearTeleportHome(host: ViewerHost): SessionActionResult = host.session.teleportHomeResult()

internal val WEAR_CAMERA_PRESET_CYCLE: List<String> = listOf(
    "behind",
    "shoulder",
    "front",
    "left",
    "right",
    "overhead",
)

/**
 * Returns `true` when offering a teleport from Wear OS Radar is permitted under the current
 * Privacy Shield, RLVa `@shownames`, and RLVa `@shownearby` policy.
 */
fun canOfferWearTeleport(
    privacyShieldActive: Boolean,
    hideNames: Boolean,
    hideNearby: Boolean,
): Boolean = !privacyShieldActive && !hideNames && !hideNearby

fun handleWearOfferTeleport(
    host: ViewerHost,
    peerId: String,
    peerName: String? = null,
    offerTeleport: ((UUID, String, String?) -> Boolean)? = null,
): Boolean {
    if (host.session.state.value != ConnectionState.CONNECTED) return false
    val privacyPolicy = host.currentWearCompanionPrivacyPolicy()
    val rlvaOn = host.rlvaEnabled.value
    val hideNames = privacyPolicy.hideNames || (rlvaOn && !host.session.rlva.canShowNames())
    val hideNearby = privacyPolicy.hideNearby || (rlvaOn && !host.session.rlva.canShowNearby())
    if (!canOfferWearTeleport(
            privacyShieldActive = privacyPolicy.privacyShieldActive,
            hideNames = hideNames,
            hideNearby = hideNearby,
        )
    ) {
        return false
    }
    val targetUuid = runCatching { UUID.fromString(peerId) }.getOrNull() ?: return false
    if (targetUuid == host.session.selfId) return false
    val effectivePeerName = host.session.knownName(targetUuid)?.trim()?.takeIf { it.isNotEmpty() } ?: peerName
    return if (offerTeleport != null) {
        runCatching {
            offerTeleport(targetUuid, "Join me", effectivePeerName)
        }.getOrDefault(false)
    } else {
        runCatching {
            host.session.offerTeleportResult(
                toId = targetUuid,
                message = "Join me",
                peerName = effectivePeerName,
            ).isExecuted
        }.getOrDefault(false)
    }
}

fun handleWearCycleCameraPreset(
    context: Context,
    host: ViewerHost,
    requestPreset: ((String) -> Unit)? = null,
): Boolean {
    if (host.session.state.value != ConnectionState.CONNECTED) return false
    val mouselookForced = host.rlvaEnabled.value &&
        host.session.rlva.maxCameraDistanceMeters()?.let {
            it <= CameraRig.MOUSELOOK_LOCK_MAX_DISTANCE
        } == true
    if (mouselookForced) return false
    val currentStatus = WearCompanionPublisher.currentCameraStatus()
    val currentIndex = currentStatus.activePreset?.let { currentKey ->
        WEAR_CAMERA_PRESET_CYCLE.indexOfFirst { it.equals(currentKey, ignoreCase = true) }
    } ?: -1
    val nextPreset = WEAR_CAMERA_PRESET_CYCLE[(currentIndex + 1) % WEAR_CAMERA_PRESET_CYCLE.size]
    val dispatched = if (requestPreset != null) {
        runCatching { requestPreset(nextPreset) }.isSuccess
    } else {
        runCatching { host.requestCameraPreset(nextPreset) }.isSuccess
    }
    if (!dispatched) return false
    val _ = WearCompanionPublisher.publishCameraStatus(
        context = context,
        snapshot = currentStatus.copy(activePreset = nextPreset),
        forceImmediate = true,
    )
    return true
}

fun handleWearMarkThreadRead(
    context: Context,
    host: ViewerHost,
    peerId: String,
    markImRead: ((UUID) -> Unit)? = null,
): Boolean {
    val session = host.session
    val state = session.state.value
    if (state != ConnectionState.CONNECTED) return false
    val privacyPolicy = host.currentWearCompanionPrivacyPolicy()
    if (privacyPolicy.privacyShieldActive) return false
    val isOpaqueToken = WearOpaquePeerToken.isValidToken(peerId)
    val targetUuid = if (isOpaqueToken) {
        if (!privacyPolicy.hideNames) return false
        WearOpaqueImTokenStore.resolvePeerUuid(peerId) ?: return false
    } else {
        runCatching { UUID.fromString(peerId) }.getOrNull() ?: return false
    }
    val sessionIds = LinkedHashSet<UUID>()
    session.selfId?.let { selfId ->
        sessionIds += Messages.imSessionId(selfId, targetUuid)
    }
    for (entry in session.chat.value) {
        if (entry.kind == ChatKind.IM && !entry.outgoing && entry.fromId == targetUuid) {
            entry.sessionId?.let { sessionIds += it }
        }
    }
    if (sessionIds.isEmpty()) {
        sessionIds += targetUuid
    }
    val succeeded = if (markImRead != null) {
        runCatching {
            for (sid in sessionIds) {
                markImRead(sid)
            }
        }.isSuccess
    } else {
        runCatching {
            for (sid in sessionIds) {
                session.markImSessionRead(sid)
            }
        }.isSuccess
    }
    if (succeeded) {
        val updatedIms = WearCompanionSnapshotMapper.mapUnreadIms(
            connectionState = session.state.value,
            chatEntries = session.chat.value,
            unreadImCounts = session.unreadImCounts.value,
            knownNameLookup = session::knownName,
            privacyPolicy = host.currentWearCompanionPrivacyPolicy(),
            regionName = session.region.value?.name?.takeIf { it.isNotBlank() } ?: host.lastKnownRegionName,
            parcelName = session.parcel.value?.name?.takeIf { it.isNotBlank() },
        )
        val _ = WearCompanionPublisher.publishUnreadIms(
            context = context,
            snapshot = updatedIms,
            forceImmediate = true,
            alreadyNormalized = true,
        )
    }
    return succeeded
}

fun handleWearRespondToOffer(
    context: Context,
    host: ViewerHost,
    offerId: String,
    accept: Boolean,
    respondAction: ((PendingOffer, Boolean) -> Unit)? = null,
): Boolean {
    val session = host.session
    val state = session.state.value
    val privacyPolicy = host.currentWearCompanionPrivacyPolicy()
    if (state != ConnectionState.CONNECTED || privacyPolicy.privacyShieldActive) {
        val _ = WearCompanionPublisher.publishPendingOffers(
            context = context,
            snapshot = WearCompanionSnapshotMapper.mapPendingOffers(
                connectionState = state,
                offers = emptyList(),
                privacyPolicy = privacyPolicy,
            ),
            forceImmediate = true,
            alreadyNormalized = true,
        )
        return false
    }
    val targetUuid = runCatching { UUID.fromString(offerId) }.getOrNull() ?: return false
    val offer = session.offers.value.firstOrNull { it.id == targetUuid } ?: return false
    val succeeded = if (respondAction != null) {
        runCatching {
            respondAction(offer, accept)
        }.isSuccess
    } else {
        runCatching {
            if (accept) {
                host.session.acceptOfferResult(offer).isExecuted
            } else {
                host.session.declineOffer(offer)
                true
            }
        }.getOrDefault(false)
    }
    if (succeeded) {
        val updatedOffers = WearCompanionSnapshotMapper.mapPendingOffers(
            connectionState = session.state.value,
            offers = session.offers.value,
            privacyPolicy = host.currentWearCompanionPrivacyPolicy(),
        )
        val _ = WearCompanionPublisher.publishPendingOffers(
            context = context,
            snapshot = updatedOffers,
            forceImmediate = true,
            alreadyNormalized = true,
        )
    }
    return succeeded
}

private val INVENTORY_TOUCHING_ROUTINE_TOOLS = setOf(
    "wear_or_detach_inventory",
    "get_inventory_summary",
)

fun handleWearRunQuickRoutine(
    context: Context,
    host: ViewerHost,
    routineId: String,
    startRoutine: (QuickRoutine) -> Boolean = { routine ->
        host.startQuickRoutine(routine) is app.linkpoint.viewer.QuickRoutineStartResult.Started
    },
): Boolean {
    val state = host.session.state.value
    val privacyPolicy = host.currentWearCompanionPrivacyPolicy()
    if (state != ConnectionState.CONNECTED || privacyPolicy.privacyShieldActive) {
        val _ = WearCompanionPublisher.publishRoutinesState(
            context = context,
            snapshot = WearCompanionSnapshotMapper.mapRoutines(
                connectionState = state,
                routines = emptyList(),
                status = QuickRoutineStatus.Idle,
                privacyPolicy = privacyPolicy,
            ),
            forceImmediate = true,
            alreadyNormalized = true,
        )
        return false
    }
    val routine = host.allRoutines.value.firstOrNull { it.id == routineId } ?: return false
    if (privacyPolicy.hideInventory &&
        routine.steps.any { it.toolName.trim().lowercase(Locale.ROOT) in INVENTORY_TOUCHING_ROUTINE_TOOLS }
    ) {
        return false
    }
    if (host.quickRoutineRunner.status.value is QuickRoutineStatus.Running) {
        return false
    }
    return startRoutine(routine)
}

fun handleWearSavedOutfit(
    context: Context,
    host: ViewerHost,
    folderId: String,
    replace: Boolean,
    onTriggerWearOutfit: (UUID, Boolean) -> Unit,
): Boolean {
    val state = host.session.state.value
    val privacyPolicy = host.currentWearCompanionPrivacyPolicy()
    if (state != ConnectionState.CONNECTED || privacyPolicy.privacyShieldActive || privacyPolicy.hideInventory) {
        WearOutfitSwitchStatusStore.clear()
        val _ = WearCompanionPublisher.publishSavedOutfits(
            context = context,
            snapshot = WearCompanionSnapshotMapper.mapSavedOutfits(
                connectionState = state,
                snapshot = OutfitsInventorySnapshot(),
                privacyPolicy = privacyPolicy,
            ),
            forceImmediate = true,
            alreadyNormalized = true,
        )
        return false
    }
    if (host.session.isOutfitMutationBusy.value) {
        return false
    }
    val targetUuid = runCatching { UUID.fromString(folderId) }.getOrNull() ?: return false
    onTriggerWearOutfit(targetUuid, replace)
    return true
}

/**
 * Pure, JVM-testable coordinator that routes watch [WearCommand]s to [ViewerService] /
 * [ViewerHost] using the exact same guard and state-update paths as
 * `LinkpointQuickSettingsTiles`.
 */
object WearCommandCoordinator {
    fun execute(
        context: Context,
        command: WearCommand,
        isServiceRunning: Boolean = ViewerService.isRunning,
        hostAvailable: Boolean,
        isSessionConnected: Boolean,
        onToggleVoiceMute: () -> Unit,
        readMutedAfterToggle: () -> Boolean,
        onSetPresenceStatus: (PresenceStatus) -> Unit,
        onTeleportHome: () -> SessionActionResult,
        onSendImReply: (peerId: String, message: String, peerName: String?) -> Boolean = { _, _, _ -> false },
        onRunQuickRoutine: (routineId: String) -> Boolean = { false },
        onStopQuickRoutine: () -> Boolean = { false },
        onCaptureSnapshot: (countdownSeconds: Int) -> Boolean = { false },
        onTriggerHudMacro: (macroId: String) -> Boolean = { false },
        onRespondToOffer: (offerId: String, accept: Boolean) -> Boolean = { _, _ -> false },
        onWearSavedOutfit: (folderId: String, replace: Boolean) -> Boolean = { _, _ -> false },
        onSendLocalChat: (message: String, chatType: WearLocalChatType) -> Boolean = { _, _ -> false },
        onTriggerGesture: (itemId: String) -> Boolean = { false },
        onOfferTeleport: (peerId: String, peerName: String?) -> Boolean = { _, _ -> false },
        onCycleCameraPreset: () -> Boolean = { false },
        onMarkThreadRead: (peerId: String) -> Boolean = { false },
        onForceWearSync: (Context, SessionPresenceSnapshot) -> Unit = { ctx, snap ->
            val _ = WearPresencePublisher.publish(ctx, snap, forceImmediate = true)
        },
        onForceCompanionSync: (Context) -> Unit = { ctx ->
            WearCompanionPublisher.publishAllLatest(ctx, forceImmediate = true)
        },
    ): WearCommandResult {
        WearPresencePublisher.markWatchConnected()
        val current = SessionPresenceStore.readEffective(context, isServiceRunning)

        if (command is WearCommand.RequestSync) {
            val effective = if (hostAvailable && isSessionConnected) current else SessionPresenceSnapshot.OFFLINE
            if (!effective.connected && current.connected) {
                val _ = SessionPresenceStore.publish(context, SessionPresenceSnapshot.OFFLINE, forceImmediate = true)
            }
            onForceWearSync(context, effective)
            onForceCompanionSync(context)
            return WearCommandResult(executed = true, publishedSnapshot = effective)
        }

        if (!hostAvailable || !isSessionConnected || !current.connected) {
            if (current.connected) {
                val _ = SessionPresenceStore.publish(context, SessionPresenceSnapshot.OFFLINE, forceImmediate = true)
            }
            onForceWearSync(context, SessionPresenceSnapshot.OFFLINE)
            return WearCommandResult(executed = false, publishedSnapshot = SessionPresenceSnapshot.OFFLINE)
        }

        return when (command) {
            WearCommand.ToggleVoiceMute -> {
                val toggled = handleVoiceMuteTileClick(
                    snapshot = current,
                    hostAvailable = true,
                    onToggleVoiceMute = onToggleVoiceMute,
                )
                if (toggled) {
                    val updated = current.copy(voiceMuted = readMutedAfterToggle()).normalized()
                    val _ = SessionPresenceStore.publish(context, updated, forceImmediate = true)
                    WearCommandResult(executed = true, publishedSnapshot = updated)
                } else {
                    onForceWearSync(context, current)
                    WearCommandResult(executed = false, publishedSnapshot = current)
                }
            }

            WearCommand.ToggleAway -> {
                val nextStatus = handleAwayTileClick(
                    snapshot = current,
                    hostAvailable = true,
                    isSessionConnected = true,
                    onSetPresenceStatus = onSetPresenceStatus,
                )
                if (nextStatus != null) {
                    val updated = current.copy(presenceStatus = nextStatus).normalized()
                    val _ = SessionPresenceStore.publish(context, updated, forceImmediate = true)
                    WearCommandResult(executed = true, publishedSnapshot = updated)
                } else {
                    onForceWearSync(context, current)
                    WearCommandResult(executed = false, publishedSnapshot = current)
                }
            }

            is WearCommand.SetPresence -> {
                onSetPresenceStatus(command.status)
                val updated = current.copy(presenceStatus = command.status).normalized()
                val _ = SessionPresenceStore.publish(context, updated, forceImmediate = true)
                WearCommandResult(executed = true, publishedSnapshot = updated)
            }

            WearCommand.TeleportHome -> {
                val outcomeResult = runCatching { onTeleportHome() }
                if (outcomeResult.isFailure) {
                    val _ = SessionPresenceStore.publish(context, SessionPresenceSnapshot.OFFLINE, forceImmediate = true)
                    onForceWearSync(context, SessionPresenceSnapshot.OFFLINE)
                    WearCommandResult(executed = false, publishedSnapshot = SessionPresenceSnapshot.OFFLINE)
                } else {
                    val executed = when (outcomeResult.getOrThrow()) {
                        SessionActionResult.Executed -> true

                        is SessionActionResult.BlockedByRlva,
                        is SessionActionResult.Skipped,
                        -> false
                    }
                    onForceWearSync(context, current)
                    WearCommandResult(executed = executed, publishedSnapshot = current)
                }
            }

            is WearCommand.SendImReply -> {
                val succeeded = runCatching {
                    onSendImReply(command.peerId, command.message, command.peerName)
                }.getOrDefault(false)
                onForceWearSync(context, current)
                WearCommandResult(executed = succeeded, publishedSnapshot = current)
            }

            is WearCommand.RunQuickRoutine -> {
                val succeeded = runCatching {
                    onRunQuickRoutine(command.routineId)
                }.getOrDefault(false)
                WearCommandResult(executed = succeeded, publishedSnapshot = current)
            }

            WearCommand.StopQuickRoutine -> {
                val succeeded = runCatching { onStopQuickRoutine() }.getOrDefault(false)
                WearCommandResult(executed = succeeded, publishedSnapshot = current)
            }

            is WearCommand.CaptureSnapshot -> {
                val succeeded = runCatching {
                    onCaptureSnapshot(command.countdownSeconds)
                }.getOrDefault(false)
                WearCommandResult(executed = succeeded, publishedSnapshot = current)
            }

            is WearCommand.TriggerHudMacro -> {
                val succeeded = runCatching {
                    onTriggerHudMacro(command.macroId)
                }.getOrDefault(false)
                WearCommandResult(executed = succeeded, publishedSnapshot = current)
            }

            is WearCommand.RespondToOffer -> {
                val succeeded = runCatching {
                    onRespondToOffer(command.offerId, command.accept)
                }.getOrDefault(false)
                if (succeeded) {
                    onForceCompanionSync(context)
                }
                WearCommandResult(executed = succeeded, publishedSnapshot = current)
            }

            is WearCommand.WearSavedOutfit -> {
                val succeeded = runCatching {
                    onWearSavedOutfit(command.folderId, command.replace)
                }.getOrDefault(false)
                WearCommandResult(executed = succeeded, publishedSnapshot = current)
            }

            is WearCommand.SendLocalChat -> {
                val succeeded = runCatching {
                    onSendLocalChat(command.message, command.chatType)
                }.getOrDefault(false)
                WearCommandResult(executed = succeeded, publishedSnapshot = current)
            }

            is WearCommand.TriggerGesture -> {
                val succeeded = runCatching {
                    onTriggerGesture(command.itemId)
                }.getOrDefault(false)
                WearCommandResult(executed = succeeded, publishedSnapshot = current)
            }

            is WearCommand.OfferTeleport -> {
                val succeeded = runCatching {
                    onOfferTeleport(command.peerId, command.peerName)
                }.getOrDefault(false)
                WearCommandResult(executed = succeeded, publishedSnapshot = current)
            }

            WearCommand.CycleCameraPreset -> {
                val succeeded = runCatching {
                    onCycleCameraPreset()
                }.getOrDefault(false)
                WearCommandResult(executed = succeeded, publishedSnapshot = current)
            }

            is WearCommand.MarkThreadRead -> {
                val succeeded = runCatching {
                    onMarkThreadRead(command.peerId)
                }.getOrDefault(false)
                if (succeeded) {
                    onForceWearSync(context, current)
                    onForceCompanionSync(context)
                }
                WearCommandResult(executed = succeeded, publishedSnapshot = current)
            }
        }
    }

    fun onCompanionCapabilityChanged(
        context: Context,
        capabilityName: String,
        hasConnectedWatch: Boolean,
    ) {
        if (capabilityName != WearPresencePublisher.WEAR_COMPANION_CAPABILITY) return
        if (hasConnectedWatch) {
            WearPresencePublisher.markWatchConnected(context = context, forceSync = true)
        } else {
            WearPresencePublisher.markWatchDisconnected()
        }
    }
}

/**
 * Phone-side [WearableListenerService] receiving quick-control messages from the paired Wear OS
 * watch and forwarding them to the active [ViewerService] / [ViewerHost].
 */
class LinkpointWearableListenerService : WearableListenerService() {
    override fun onCapabilityChanged(capabilityInfo: CapabilityInfo) {
        super.onCapabilityChanged(capabilityInfo)
        WearCommandCoordinator.onCompanionCapabilityChanged(
            context = this,
            capabilityName = capabilityInfo.name,
            hasConnectedWatch = capabilityInfo.nodes.isNotEmpty(),
        )
    }

    override fun onMessageReceived(messageEvent: MessageEvent) {
        super.onMessageReceived(messageEvent)
        WearPresencePublisher.markWatchConnected()
        val command = WearCommand.fromPathAndPayload(messageEvent.path, messageEvent.data) ?: return
        val host = resolveViewerHost()
        val liveConnected = host?.session?.state?.value == ConnectionState.CONNECTED
        val _ = WearCommandCoordinator.execute(
            context = this,
            command = command,
            isServiceRunning = ViewerService.isRunning,
            hostAvailable = host != null,
            isSessionConnected = liveConnected,
            onToggleVoiceMute = { host?.toggleVoiceMute() },
            readMutedAfterToggle = { host?.session?.voice?.microphoneMuted?.value ?: false },
            onSetPresenceStatus = { status -> host?.setPresenceStatus(status) },
            onTeleportHome = {
                val activeHost = host
                    ?: throw IllegalStateException("ViewerHost unavailable")
                if (activeHost.session.state.value != ConnectionState.CONNECTED) {
                    throw IllegalStateException("Session disconnected")
                }
                val result = handleWearTeleportHome(activeHost)
                if (result is SessionActionResult.Skipped &&
                    activeHost.session.state.value != ConnectionState.CONNECTED
                ) {
                    throw IllegalStateException(result.reason)
                }
                result
            },
            onSendImReply = { peerId, message, peerName ->
                val activeHost = host ?: return@execute false
                handleWearImReply(
                    host = activeHost,
                    peerId = peerId,
                    message = message,
                    peerName = peerName,
                )
            },
            onRunQuickRoutine = { routineId ->
                val activeHost = host ?: return@execute false
                handleWearRunQuickRoutine(
                    context = applicationContext ?: this,
                    host = activeHost,
                    routineId = routineId,
                )
            },
            onStopQuickRoutine = {
                val activeHost = host ?: return@execute false
                activeHost.stopQuickRoutine()
                true
            },
            onCaptureSnapshot = { countdownSeconds ->
                val activeHost = host ?: return@execute false
                triggerRemoteSnapshotCapture(activeHost, countdownSeconds)
                true
            },
            onTriggerHudMacro = { macroId ->
                val activeHost = host ?: return@execute false
                activeHost.triggerHudTapMacroById(macroId).succeeded
            },
            onRespondToOffer = { offerId, accept ->
                val activeHost = host ?: return@execute false
                handleWearRespondToOffer(
                    context = applicationContext ?: this,
                    host = activeHost,
                    offerId = offerId,
                    accept = accept,
                )
            },
            onWearSavedOutfit = { folderId, replace ->
                val activeHost = host ?: return@execute false
                handleWearSavedOutfit(
                    context = applicationContext ?: this,
                    host = activeHost,
                    folderId = folderId,
                    replace = replace,
                    onTriggerWearOutfit = { targetUuid, shouldReplace ->
                        triggerRemoteWearOutfit(activeHost, targetUuid, shouldReplace)
                    },
                )
            },
            onSendLocalChat = { message, chatType ->
                val activeHost = host ?: return@execute false
                handleWearSendLocalChat(
                    host = activeHost,
                    message = message,
                    chatType = chatType,
                )
            },
            onTriggerGesture = { itemId ->
                val activeHost = host ?: return@execute false
                handleWearTriggerGesture(
                    context = applicationContext ?: this,
                    host = activeHost,
                    itemId = itemId,
                )
            },
            onOfferTeleport = { peerId, peerName ->
                val activeHost = host ?: return@execute false
                handleWearOfferTeleport(
                    host = activeHost,
                    peerId = peerId,
                    peerName = peerName,
                )
            },
            onCycleCameraPreset = {
                val activeHost = host ?: return@execute false
                handleWearCycleCameraPreset(
                    context = applicationContext ?: this,
                    host = activeHost,
                )
            },
            onMarkThreadRead = { peerId ->
                val activeHost = host ?: return@execute false
                handleWearMarkThreadRead(
                    context = applicationContext ?: this,
                    host = activeHost,
                    peerId = peerId,
                )
            },
        )
    }

    private fun triggerRemoteWearOutfit(host: ViewerHost, folderId: UUID, replace: Boolean) {
        val appContext = applicationContext ?: this
        val _ = host.scope.launch {
            val _ = executeRemoteWearOutfit(
                context = appContext,
                host = host,
                folderId = folderId,
                replace = replace,
            )
        }
    }

    private fun triggerRemoteSnapshotCapture(host: ViewerHost, countdownSeconds: Int) {
        val appContext = applicationContext ?: this
        val localizedContext = LocalizedContextProvider.wrap(appContext)
        val viewportInactiveError =
            localizedContext.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_WEAR_SNAPSHOT_VIEWPORT_INACTIVE))
        val snapshotSaveFailedError =
            localizedContext.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_WEAR_SNAPSHOT_SAVE_FAILED))
        val currentPreset = WearCompanionPublisher.currentCameraStatus().activePreset
        val _ = host.scope.launch {
            executeRemoteSnapshotCapture(
                countdownSeconds = countdownSeconds,
                viewportInactiveError = viewportInactiveError,
                snapshotSaveFailedError = snapshotSaveFailedError,
                hasActiveWorldViewport = host::hasActiveWorldViewport,
                captureJpegBytes = {
                    val bundle = host.captureFullSceneForBugReport(
                        includeScene = false,
                        includeSnapshot = true,
                        resolveMissingNames = false,
                    )
                    bundle.snapshot?.jpegBytes
                },
                onPlayUiSound = { effect, respectDoNotDisturb ->
                    host.playUiSound(effect, respectDoNotDisturb = respectDoNotDisturb)
                },
                saveJpegBytes = { jpegBytes ->
                    SnapshotCapture.saveJpegBytesToPictures(
                        context = appContext,
                        jpegBytes = jpegBytes,
                    )
                },
                publishCameraStatus = { status ->
                    val _ = WearCompanionPublisher.publishCameraStatus(
                        context = appContext,
                        snapshot = status,
                        forceImmediate = true,
                    )
                },
                activePreset = currentPreset,
            )
        }
    }

    private fun resolveViewerHost(): ViewerHost? = ViewerHostBridge.hostOrNull(application)
}

internal suspend fun executeRemoteWearOutfit(
    context: Context,
    host: ViewerHost,
    folderId: UUID,
    replace: Boolean,
    wearOutfit: suspend (UUID, Boolean) -> OutfitActionResult = { id, shouldReplace ->
        host.session.wearOutfitFolderResult(folderId = id, replace = shouldReplace)
    },
): Boolean {
    val folderIdString = folderId.toString()
    var finalStatus = WearOutfitSwitchStatus.IDLE
    try {
        val connectionState = host.session.state.value
        val privacyPolicy = host.currentWearCompanionPrivacyPolicy()
        if (connectionState != ConnectionState.CONNECTED ||
            privacyPolicy.privacyShieldActive ||
            privacyPolicy.hideInventory
        ) {
            return false
        }
        val switchingStatus = WearOutfitSwitchStatus(
            switchState = WearOutfitSwitchState.SWITCHING,
            pendingOutfitId = folderIdString,
            statusMessage = null,
        )
        WearOutfitSwitchStatusStore.update(switchingStatus)
        val switchingOutfits = WearCompanionSnapshotMapper.mapSavedOutfits(
            connectionState = connectionState,
            snapshot = host.session.outfitsInventorySnapshot.value,
            privacyPolicy = privacyPolicy,
            isOutfitMutationBusy = true,
            activeOutfitOperationFolderId = folderId,
            switchStatus = switchingStatus,
        )
        val _ = WearCompanionPublisher.publishSavedOutfits(
            context = context,
            snapshot = switchingOutfits,
            forceImmediate = true,
            alreadyNormalized = true,
        )
        val result = host.wearOutfitFolderAndHandleOutcome(
            folderId = folderId,
            replace = replace,
            context = context,
            wearOutfit = wearOutfit,
        )
        val outcome = host.formatOutfitActionOutcome(result = result, context = context)
        finalStatus = if (result.isSuccess) {
            WearOutfitSwitchStatus(
                switchState = WearOutfitSwitchState.APPLIED,
                pendingOutfitId = folderIdString,
                statusMessage = outcome.message.takeIf { it.isNotBlank() },
            )
        } else {
            WearOutfitSwitchStatus(
                switchState = WearOutfitSwitchState.FAILED,
                pendingOutfitId = folderIdString,
                statusMessage = outcome.message.takeIf { it.isNotBlank() },
            )
        }
        return result.isSuccess
    } catch (cancelled: CancellationException) {
        finalStatus = WearOutfitSwitchStatus.IDLE
        throw cancelled
    } catch (_: Throwable) {
        val localizedContext = LocalizedContextProvider.wrap(context)
        val fallbackError = ViewerHostBridge.getString(
            localizedContext,
            ViewerHostStringKey.OUTFITS_ACTION_FAILED,
        )
        finalStatus = WearOutfitSwitchStatus(
            switchState = WearOutfitSwitchState.FAILED,
            pendingOutfitId = folderIdString,
            statusMessage = fallbackError.takeIf { it.isNotBlank() },
        )
        return false
    } finally {
        val currentState = host.session.state.value
        val currentPrivacy = host.currentWearCompanionPrivacyPolicy()
        if (currentState != ConnectionState.CONNECTED ||
            currentPrivacy.privacyShieldActive ||
            currentPrivacy.hideInventory
        ) {
            WearOutfitSwitchStatusStore.clear()
        } else {
            WearOutfitSwitchStatusStore.update(finalStatus)
        }
        val updatedOutfits = WearCompanionSnapshotMapper.mapSavedOutfits(
            connectionState = currentState,
            snapshot = host.session.outfitsInventorySnapshot.value,
            privacyPolicy = currentPrivacy,
            isOutfitMutationBusy = host.session.isOutfitMutationBusy.value,
            activeOutfitOperationFolderId = host.session.activeOutfitOperationFolderId.value,
            switchStatus = WearOutfitSwitchStatusStore.current(),
        )
        val _ = WearCompanionPublisher.publishSavedOutfits(
            context = context,
            snapshot = updatedOutfits,
            forceImmediate = true,
            alreadyNormalized = true,
        )
    }
}

internal suspend fun executeRemoteSnapshotCapture(
    countdownSeconds: Int,
    viewportInactiveError: String,
    snapshotSaveFailedError: String,
    hasActiveWorldViewport: () -> Boolean,
    captureJpegBytes: suspend () -> ByteArray?,
    onPlayUiSound: (effect: UiSoundEffect, respectDoNotDisturb: Boolean) -> Unit,
    saveJpegBytes: suspend (ByteArray) -> String?,
    publishCameraStatus: (WearCameraStatusSnapshot) -> Unit,
    activePreset: String? = null,
) {
    if (!hasActiveWorldViewport()) {
        publishCameraStatus(
            WearCameraStatusSnapshot(
                state = WearCameraCaptureState.ERROR,
                errorMessage = viewportInactiveError,
                activePreset = activePreset,
            ),
        )
        return
    }
    publishCameraStatus(
        WearCameraStatusSnapshot(
            state = WearCameraCaptureState.CAPTURING,
            activePreset = activePreset,
        ),
    )
    try {
        if (countdownSeconds > 0) {
            delay(countdownSeconds * 1_000L)
        }
        if (!hasActiveWorldViewport()) {
            publishCameraStatus(
                WearCameraStatusSnapshot(
                    state = WearCameraCaptureState.ERROR,
                    errorMessage = viewportInactiveError,
                    activePreset = activePreset,
                ),
            )
            return
        }
        val jpegBytes = captureJpegBytes()
        if (jpegBytes == null || jpegBytes.isEmpty()) {
            publishCameraStatus(
                WearCameraStatusSnapshot(
                    state = WearCameraCaptureState.ERROR,
                    errorMessage = viewportInactiveError,
                    activePreset = activePreset,
                ),
            )
            return
        }
        onPlayUiSound(UiSoundEffect.SNAPSHOT_SHUTTER, false)
        val savedName = saveJpegBytes(jpegBytes)
        if (savedName != null) {
            publishCameraStatus(
                WearCameraStatusSnapshot(
                    state = WearCameraCaptureState.SAVED,
                    fileName = savedName,
                    activePreset = activePreset,
                ),
            )
        } else {
            publishCameraStatus(
                WearCameraStatusSnapshot(
                    state = WearCameraCaptureState.ERROR,
                    errorMessage = snapshotSaveFailedError,
                    activePreset = activePreset,
                ),
            )
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Throwable) {
        val _ = runCatching {
            Log.w("LinkpointWearable", "Remote camera snapshot failed (${error::class.java.simpleName}): ${error.message}", error)
        }
        publishCameraStatus(
            WearCameraStatusSnapshot(
                state = WearCameraCaptureState.ERROR,
                errorMessage = snapshotSaveFailedError,
                activePreset = activePreset,
            ),
        )
    }
}
