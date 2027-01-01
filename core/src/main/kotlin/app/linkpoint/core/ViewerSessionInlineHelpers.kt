package app.linkpoint.core

import app.linkpoint.core.appearance.AppearanceBakeCoordinator
import app.linkpoint.core.chat.ChatOutboundOptions
import app.linkpoint.core.env.SettingsAssetFetcher
import app.linkpoint.core.image.LocalTextureRegistry
import app.linkpoint.core.model.AutoPilotState
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.GridSearchTab
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.NotificationStatus
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornItemBlockedAction
import app.linkpoint.core.net.ChatType
import app.linkpoint.core.net.MapBlockInfo
import app.linkpoint.core.net.Messages
import app.linkpoint.core.tools.LovenseConfig
import app.linkpoint.core.tools.LovenseEffect
import app.linkpoint.core.tools.LovenseEngine
import app.linkpoint.core.tools.LovenseStandardApiClient
import app.linkpoint.core.tools.LslBridgeConfig
import app.linkpoint.core.tools.LslClientBridgeController
import app.linkpoint.core.tools.RlvaOwnerVerificationMode
import app.linkpoint.core.tools.RlvaTrustPolicy
import app.linkpoint.core.voice.VoiceController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalForInheritanceCoroutinesApi
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.util.UUID

// ---- Session initialization & collaborator factories -----------------------------------------

internal fun ViewerSession.startDerivedInventoryObserver() {
    val _ = scope.launch(Dispatchers.Unconfined) {
        _inventory.collect {
            // Updates originating from updateInventoryState() publish derived landmarks
            // and outfits snapshots immediately after releasing inventoryLock so lock hold
            // time never includes extraction or downstream StateFlow emission.
            if (!Thread.holdsLock(inventoryLock)) {
                publishDerivedReceivedItemsCount()
                publishDerivedInventoryCreatorNamesRevision()
                publishDerivedLandmarks()
                publishDerivedOutfitsSnapshot()
                publishDerivedFavoriteWearables()
            }
        }
    }
    val _ = scope.launch(Dispatchers.Unconfined) {
        _knownNames.collect {
            if (!Thread.holdsLock(inventoryLock)) {
                publishDerivedInventoryCreatorNamesRevision()
            }
        }
    }
}

internal fun ViewerSession.startFavoriteLandmarksResolver() {
    val _ = scope.launch(Dispatchers.IO) {
        combine(
            _favoriteLandmarks,
            _inventory.map { inv ->
                val favId = favoritesFolderId(inv)
                favId != null && favId in inv.loaded
            }.distinctUntilChanged(),
            _capabilities.map { it["ViewerAsset"].orEmpty() }.distinctUntilChanged(),
        ) { landmarks, favoritesLoaded, viewerAssetCap ->
            Triple(landmarks, favoritesLoaded, viewerAssetCap)
        }.collect { (landmarks, favoritesLoaded, viewerAssetCap) ->
            scheduleFavoriteLandmarksResolution(landmarks, favoritesLoaded, viewerAssetCap)
        }
    }
}

internal fun ViewerSession.createAppearanceBakeCoordinator(): AppearanceBakeCoordinator = AppearanceBakeCoordinator(
    http = http,
    scope = scope,
    cofVersionProvider = { currentOutfitFolderId()?.let { _inventory.value.folders[it]?.version } },
    refreshCof = {
        val cofId = currentOutfitFolderId() ?: return@AppearanceBakeCoordinator null
        fetchInventoryFolder(cofId, force = true)
        _inventory.value.folders[cofId]?.version
    },
    sendLegacyAppearance = { isRebake -> scheduleLegacyBake(isRebake, emptySet()) },
    isConnected = { _state.value == ConnectionState.CONNECTED && circuit != null },
    debounceMs = appearanceBakeDebounceMs,
    retryBaseDelayMs = appearanceBakeRetryBaseDelayMs,
    onBakeEvent = { msg -> errorRecoveryManager?.logTelemetry("appearance", "SSA_BAKE", msg) },
    fallbackSsaCapUrl = {
        val centralBakeVersion = (_gridCapabilityProfile.value.simulatorFeatures["CentralBakeVersion"] as? Number)?.toInt()
        if (centralBakeVersion == 0) null else _capabilities.value["UpdateAvatarAppearance"]
    },
    onLegacyAppearanceWithIndices = { isRebake, forcedRebakeIndices ->
        scheduleLegacyBake(isRebake, forcedRebakeIndices)
    },
    onBakeState = { state ->
        if (!hasActiveAppearanceSaveOrLegacyBake()) {
            _appearanceSyncState.value = state
        }
    },
    awaitCofBeforeLegacySync = { !_capabilities.value["InventoryAPIv3"].isNullOrBlank() },
    onCancelLegacyBake = {
        val previous = legacyBakeTracker.clearAndTakeJob()
        val wasActive = previous?.isActive == true
        previous?.cancel()
        wasActive
    },
    onInvalidateLegacyBakeCache = { regionGeneration ->
        invalidateLegacyBakeCache(regionGeneration = regionGeneration, cancelPendingWaits = true)
    },
)

internal fun ViewerSession.createAvatarHealthCoordinator(): AvatarHealthCoordinator = AvatarHealthCoordinator(
    scene = scene,
    isConnected = { _state.value == ConnectionState.CONNECTED && circuit != null },
    agentIdProvider = { agentId },
    sessionIdProvider = { sessionId },
    scriptControlsProvider = { _scriptControls.value },
    sendPacket = { packet -> circuit?.send(packet) },
    sendAnimations = ::sendAnimations,
    releaseScriptControls = ::releaseScriptControls,
    rebakeAvatarTextures = ::rebakeAvatarTextures,
    syncWornAttachments = attachmentStateReconciler::syncWornAttachmentIds,
    logSystem = { msg -> systemRaw(msg) },
    logTypedSystem = ::system,
    followCamObjectIdsProvider = ::activeFollowCamObjectIds,
    clearFollowCam = ::clearFollowCamState,
    inventoryStateProvider = { _inventory.value },
    fetchInventoryFolders = ::fetchInventoryFolders,
    saveCurrentOutfit = ::saveCurrentOutfitResult,
    wearOutfitFolder = { folderId, replace, includeGestures ->
        wearOutfitFolderResult(folderId = folderId, replace = replace, includeGestures = includeGestures)
    },
)

@OptIn(ExperimentalForInheritanceCoroutinesApi::class)
internal fun ViewerSession.createUnreadNotificationCountFlow(): StateFlow<Int> = object : StateFlow<Int> {
    override val value: Int
        get() = _notifications.value.count { it.status == NotificationStatus.UNREAD }

    override val replayCache: List<Int>
        get() = listOf(value)

    override suspend fun collect(collector: FlowCollector<Int>): Nothing {
        var initialized = false
        var last = 0
        _notifications.collect { list ->
            val count = list.count { it.status == NotificationStatus.UNREAD }
            if (!initialized || count != last) {
                initialized = true
                last = count
                collector.emit(count)
            }
        }
    }
}

internal fun ViewerSession.createLovenseEngine(): LovenseEngine = LovenseEngine(
    client = LovenseStandardApiClient(http),
    scope = scope,
    clock = clock,
    onEffect = { effect ->
        if (effect is LovenseEffect.ReplyOnChannel) {
            circuit?.send(Messages.chatFromViewer(agentId, sessionId, effect.message, 1, effect.channel))
        }
    },
)

internal fun ViewerSession.createLslBridgeController(): LslClientBridgeController = LslClientBridgeController(
    scope = scope,
    clock = clock,
    initialConfig = LslBridgeConfig(enabled = false),
    onSendCommand = { channel, message ->
        if (channel < 0 && _state.value == ConnectionState.CONNECTED) {
            val id = snapshotSessionIdentity() ?: return@LslClientBridgeController
            circuit?.send(Messages.chatFromViewer(id.agentId, id.sessionId, message, ChatType.NORMAL, channel))
        }
    },
)

internal fun ViewerSession.createSettingsAssetFetcher(
    maxCachedBytes: Long? = null,
): SettingsAssetFetcher = SettingsAssetFetcher(
    http = http,
    scope = scope,
    capability = { _capabilities.value["ViewerAsset"]?.takeIf { it.isNotBlank() } },
    diskCache = assetDiskCache,
    maxCachedBytes = maxCachedBytes ?: SettingsAssetFetcher.DEFAULT_MAX_SETTINGS_CACHE_BYTES,
)

internal fun ViewerSession.createVoiceController(): VoiceController = VoiceController(
    http = http,
    scope = scope,
    capabilities = { _capabilities.value },
    isOnline = { networkMonitor?.isOnline?.value ?: errorRecoveryManager?.isOnline?.value ?: true },
    powerProfile = powerProfile,
)

internal fun ViewerSession.createLocalTextureRegistry(): LocalTextureRegistry = LocalTextureRegistry.forDeviceTier(
    deviceTier = deviceTier,
    onEvictedFaces = ::restoreLocalTextureFaces,
    externalTextureExists = { id -> studioLocalAssets?.contains(id) == true },
    onEvictedPbrFaces = ::restoreLocalPbrFaces,
    onClearedBomSlots = { scene.notifyAppearanceRevision() },
)

// ---- Extracted inline helper implementations -------------------------------------------------

internal fun ViewerSession.updateChatOutboundOptionsImpl(options: ChatOutboundOptions) {
    chatOutboundOptionsBacking = options
}

internal fun ViewerSession.clearRecentPeopleImpl() {
    _recentPeople.value = recentPeopleTracker.clear()
}

internal fun ViewerSession.clearLandmarkAssetCacheImpl() {
    landmarkAssetCache.clear()
}

internal fun ViewerSession.markScriptDebugReadImpl(objectId: UUID?) {
    _scriptDebugState.value = scriptDebugStore.markRead(objectId)
}

internal fun ViewerSession.clearScriptDebugObjectImpl(objectId: UUID) {
    _scriptDebugState.value = scriptDebugStore.clearObject(objectId)
}

internal fun ViewerSession.clearAllScriptDebugImpl() {
    _scriptDebugState.value = scriptDebugStore.clearAll()
}

fun ViewerSession.sendScriptConsoleCommand(
    channel: Int,
    text: String,
    chatType: Int = ChatType.NORMAL,
): Boolean {
    val trimmed = text.trim()
    if (trimmed.isEmpty() || circuit == null) return false
    val sent = sendChatWithResultImpl(trimmed, chatType = chatType, channel = channel)
    if (sent) {
        _scriptDebugState.value = scriptDebugStore.recordCommand(
            id = nextId(),
            channel = channel,
            message = trimmed,
            chatType = chatType,
            timestampMs = clock(),
        )
    }
    return sent
}

internal fun ViewerSession.clearRegionDebugConsoleImpl() {
    _regionDebugConsoleState.value = regionDebugConsoleStore.clearTranscript()
}

internal fun ViewerSession.setVipFriendIdsImpl(ids: Set<UUID>) {
    _vipFriendIds.value = ids.toSet()
}

internal fun ViewerSession.configureLovenseImpl(config: LovenseConfig) {
    lovense.updateConfig(config)
}

internal fun ViewerSession.configureLslBridgeImpl(config: LslBridgeConfig) {
    lslBridge.updateConfig(config)
}

internal fun ViewerSession.setLslBridgeFlightAssistImpl(enabled: Boolean) {
    lslBridge.setFlightAssistEnabled(enabled)
}

internal fun ViewerSession.setLslBridgeMoveLockImpl(enabled: Boolean) {
    lslBridge.setMoveLockEnabled(enabled)
}

internal fun ViewerSession.setLslBridgeMoveLockAutoReleaseImpl(enabled: Boolean) {
    lslBridge.setMoveLockAutoRelease(enabled)
}

/**
 * Read the current session locomotion snapshot and synchronize both Flight Assist and MoveLock
 * with [lslBridge] in a single authoritative pass.
 */
internal fun ViewerSession.syncLslBridgeLocomotionState(
    isMovingIntentionally: Boolean? = null,
    rlvaCanFly: Boolean = this@syncLslBridgeLocomotionState.rlva.canFly(),
    altitudeMeters: Float? = this@syncLslBridgeLocomotionState._agentPosition.value?.z,
) {
    val moving = isMovingIntentionally ?: run {
        if (_autoPilot.value !is AutoPilotState.Idle) {
            false
        } else {
            val loco = _locomotion.value
            loco.forward != 0 || loco.strafe != 0 || loco.up != 0
        }
    }
    val seated = _isSeated.value || pendingSitTarget == PendingSitTarget.OBJECT
    lslBridge.syncLocomotionState(
        isFlying = _isFlying.value,
        isSeated = seated,
        isMovingIntentionally = moving,
        rlvaCanFly = rlvaCanFly,
        altitudeMeters = altitudeMeters,
    )
}

internal fun ViewerSession.setRlvaOwnerVerificationModeImpl(mode: RlvaOwnerVerificationMode) {
    rlva.ownerVerificationMode = mode
}

internal fun ViewerSession.setRlvaTrustedOwnersImpl(owners: Set<UUID>) {
    rlva.setTrustedOwners(owners)
}

internal fun ViewerSession.setRlvaTrustPolicyImpl(policy: RlvaTrustPolicy) {
    rlva.trustPolicy = policy
}

internal fun ViewerSession.clearRlvaAuditLogImpl() {
    rlva.clearAuditLog()
    _rlvaAuditLog.value = emptyList()
}

internal suspend fun ViewerSession.probeOrReconnectAfterHandoverImpl() {
    requestTransportRecovery(TransportRecoveryTrigger.HANDOVER)
}

internal suspend fun ViewerSession.requestTransportRecoveryImpl(trigger: TransportRecoveryTrigger) {
    submitTransportRecovery(trigger = trigger, targetCircuit = null)
}

internal fun ViewerSession.clearTrackedFriendLocationImpl() {
    _trackedFriendLocation.value = null
}

internal fun ViewerSession.searchPeopleImpl(query: String) {
    searchDirectory(GridSearchTab.PEOPLE, query)
}

internal suspend fun ViewerSession.moveInventoryFolderAsyncImpl(folderId: UUID, newParentId: UUID) {
    val _ = moveInventoryFolderInternal(folderId, newParentId, allowTrash = false)
}

internal suspend fun ViewerSession.removeInventoryFolderAsyncImpl(folderId: UUID) {
    val _ = removeInventoryFolderInternal(folderId, reconcileCofLinks = true)
}

internal suspend fun ViewerSession.moveInventoryItemAsyncImpl(itemId: UUID, newFolderId: UUID, newName: String) {
    moveInventoryItemInternal(itemId, newFolderId, newName, allowTrash = false)
}

internal fun ViewerSession.giveInventoryItemImpl(item: InventoryItem, toAgentId: UUID) {
    shareInventoryItem(item.id, toAgentId).let {}
}

internal suspend fun ViewerSession.purgeInventoryFolderAsyncImpl(folderId: UUID) {
    purgeInventoryFolderInternal(folderId, WornItemBlockedAction.EMPTY)
}

internal fun ViewerSession.setDirtyAppearanceSlotsImpl(slots: Set<WearableType>) {
    setDirtyAppearanceLayers(slots.mapTo(LinkedHashSet()) { it to null })
}

internal fun ViewerSession.flushPendingMapStateImpl() {
    flushPendingMapState(fromScheduledJob = false)
}

internal fun ViewerSession.kickEstateUserImpl(targetId: UUID) {
    sendEstateOwnerMessage("kickuser", listOf(targetId.toString()))
}

internal fun ViewerSession.teleportHomeUserImpl(targetId: UUID) {
    sendEstateOwnerMessage("teleporthomeuser", listOf(agentId.toString(), targetId.toString()))
}

internal fun ViewerSession.teleportHomeAllUsersImpl() {
    sendEstateOwnerMessage("teleporthomeallusers", listOf(agentId.toString()))
}

internal fun ViewerSession.sendEstateMessageImpl(senderName: String, message: String) {
    sendEstateOwnerMessage("instantmessage", listOf(senderName, message))
}

internal fun ViewerSession.refreshChatUnreadStateImpl() {
    recomputeChatUnreadState()
}

internal fun ViewerSession.requestAvatarNamesImpl(ids: Collection<UUID>) {
    ensureNamesRequested(ids.toList())
}

internal fun ViewerSession.requestGroupNamesForUiImpl(ids: Collection<UUID>) {
    requestGroupNames(ids.toList())
}

internal fun ViewerSession.flushPendingObjectMetadataImpl() {
    flushPendingObjectMetadata(fromScheduledJob = false)
}

internal fun ViewerSession.setMaxBandwidthKbpsImpl(kbps: Int) {
    val clamped = kbps.coerceIn(Messages.MIN_MAX_BANDWIDTH_KBPS, Messages.MAX_MAX_BANDWIDTH_KBPS)
    if (_maxBandwidthKbps.value == clamped) return
    _maxBandwidthKbps.value = clamped
    if (!tearingDown && _state.value == ConnectionState.CONNECTED && _powerProfile.value == BackgroundPowerProfile.FOREGROUND) {
        sendActiveThrottleToAllCircuits()
    }
}

// ---- Extracted companion helper implementations ----------------------------------------------

internal fun chunkObjectDetachIdsImpl(
    localIds: List<Long>,
    maxPerPacket: Int,
): List<List<Long>> {
    require(maxPerPacket in 1..ViewerSession.MAX_OBJECT_DETACH_BATCH) {
        "maxPerPacket must be in 1..${ViewerSession.MAX_OBJECT_DETACH_BATCH}"
    }
    if (localIds.isEmpty()) return emptyList()
    return localIds.chunked(maxPerPacket)
}

internal fun sortRegionSearchResultsImpl(blocks: Collection<MapBlockInfo>, query: String): List<MapBlockInfo> {
    val q = query.trim()
    return blocks.sortedWith(
        compareBy<MapBlockInfo>(
            { !it.name.equals(q, ignoreCase = true) },
            { !it.name.startsWith(q, ignoreCase = true) },
            { it.name.lowercase() },
            { it.x },
            { it.y },
        ),
    )
}
