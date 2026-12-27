package app.linkpoint.core

import app.linkpoint.core.appearance.AppearanceBakeCoordinator
import app.linkpoint.core.appearance.BakedTextureLayer
import app.linkpoint.core.cache.DiskByteCache
import app.linkpoint.core.chat.ChatOutboundOptions
import app.linkpoint.core.chat.TypingPeerTracker
import app.linkpoint.core.diagnostics.NetworkTelemetry
import app.linkpoint.core.env.EnvironmentSelection
import app.linkpoint.core.env.ParcelEnvironmentTracker
import app.linkpoint.core.env.ParsedEnvironmentSettings
import app.linkpoint.core.env.RegionEnvironment
import app.linkpoint.core.env.SettingsAssetFetcher
import app.linkpoint.core.env.Sky
import app.linkpoint.core.env.Water
import app.linkpoint.core.group.GroupAdminController
import app.linkpoint.core.group.GroupLandAccountingController
import app.linkpoint.core.image.LocalTextureRegistry
import app.linkpoint.core.image.PromotionDispatchStatus
import app.linkpoint.core.inventory.DirectDeliverySessionDelegate
import app.linkpoint.core.inventory.DirectDeliveryTransport
import app.linkpoint.core.inventory.InventoryLinkScanner
import app.linkpoint.core.inventory.InventoryRepository
import app.linkpoint.core.inventory.LinkBulkOperationResult
import app.linkpoint.core.inventory.LinkBulkProgress
import app.linkpoint.core.inventory.MarketplaceListing
import app.linkpoint.core.inventory.MarketplaceListingsState
import app.linkpoint.core.inventory.NotecardEmbeddedItem
import app.linkpoint.core.inventory.NotecardParser
import app.linkpoint.core.inventory.ParsedNotecard
import app.linkpoint.core.inventory.UdpInventoryDataSource
import app.linkpoint.core.land.LandHoldingsController
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.login.WebProfileCredentials
import app.linkpoint.core.lsl.LslPreprocessorConfig
import app.linkpoint.core.lsl.LslPreprocessorResult
import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import app.linkpoint.core.parcel.*
import app.linkpoint.core.scene.AnimFetcher
import app.linkpoint.core.scene.FlexibleParams
import app.linkpoint.core.scene.FollowCamParams
import app.linkpoint.core.scene.FollowCamSourceStack
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.LLWearable
import app.linkpoint.core.scene.LightImageParams
import app.linkpoint.core.scene.LightParams
import app.linkpoint.core.scene.MaterialWriter
import app.linkpoint.core.scene.MediaEntry
import app.linkpoint.core.scene.ObjectCostData
import app.linkpoint.core.scene.ObjectMedia
import app.linkpoint.core.scene.ObjectMediaPlayback
import app.linkpoint.core.scene.ObjectMediaPlayback.MediaFrame
import app.linkpoint.core.scene.ObjectMediaPlayback.MediaFrameEvent
import app.linkpoint.core.scene.ObjectMediaPlayback.MediaImplState
import app.linkpoint.core.scene.ObjectPhysicsData
import app.linkpoint.core.scene.PhysicsLocomotionResolver
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.ReflectionProbeParams
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.Vec4
import app.linkpoint.core.scene.WaterPrimSettings
import app.linkpoint.core.scene.WaterPrimTracker
import app.linkpoint.core.terrain.Heightmap
import app.linkpoint.core.tools.ActiveGesture
import app.linkpoint.core.tools.AoLocomotionState
import app.linkpoint.core.tools.GestureAsset
import app.linkpoint.core.tools.LovenseConfig
import app.linkpoint.core.tools.LovenseEffect
import app.linkpoint.core.tools.LovenseEngine
import app.linkpoint.core.tools.LovenseStandardApiClient
import app.linkpoint.core.tools.LovenseStatusSnapshot
import app.linkpoint.core.tools.LslBridgeConfig
import app.linkpoint.core.tools.LslBridgeStatusSnapshot
import app.linkpoint.core.tools.LslClientBridgeController
import app.linkpoint.core.tools.LureReplyEvent
import app.linkpoint.core.tools.MapBlockChunkScheduler
import app.linkpoint.core.tools.ParsedLandmarkAsset
import app.linkpoint.core.tools.PresenceAutoReplyPolicy
import app.linkpoint.core.tools.PresenceConfig
import app.linkpoint.core.tools.PresenceInactivityTracker
import app.linkpoint.core.tools.PresenceNoticeFormatter
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.core.tools.PresenceTransitionReason
import app.linkpoint.core.tools.ResolvedFavoritesSnapshot
import app.linkpoint.core.tools.ResolvedLandmark
import app.linkpoint.core.tools.RlvaAuditEntry
import app.linkpoint.core.tools.RlvaEffect
import app.linkpoint.core.tools.RlvaEngine
import app.linkpoint.core.tools.RlvaOwnerVerificationMode
import app.linkpoint.core.tools.RlvaRestriction
import app.linkpoint.core.tools.RlvaTrustPolicy
import app.linkpoint.core.tools.RlvaVisionSphereState
import app.linkpoint.core.tools.SlurlDestination
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Semaphore
import java.util.PriorityQueue
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import app.linkpoint.core.parcel.ParcelOverlayGrid as ParcelOverlayRenderGrid

class ViewerSession(
    internal val http: Http,
    internal val scope: CoroutineScope,
    internal val circuitFactory: ((CoroutineScope, String, Int) -> Circuit)? = null,
    internal val socks5ProxyProvider: () -> app.linkpoint.core.net.Socks5ProxyEndpoint? = { null },
    internal val clock: () -> Long = System::currentTimeMillis,
    internal val handshakeTimeoutMs: Long = 30_000,
    internal val silenceTimeoutMs: Long = 60_000,
    internal val watchdogIntervalMs: Long = BackgroundPowerProfile.FOREGROUND_WATCHDOG_INTERVAL_MS,
    /**
     * Object-media auto-play settings (design §6, Phase 5): the viewer's
     * ParcelMediaAutoPlayEnable / MediaTentativeAutoPlay, both default 1 in
     * settings.xml. Wired from Prefs by ViewerHost; the defaults keep the
     * session usable standalone.
     */
    internal val parcelMediaAutoPlayEnabled: () -> Boolean = { true },
    internal val tentativeAutoPlay: () -> Boolean = { true },
    internal val mirrorScriptDebugToLocalChat: () -> Boolean = { false },
    internal val gesturesEnabled: () -> Boolean = { true },
    internal val defaultCreationPermissions: () -> DefaultCreationPermissions = { DefaultCreationPermissions.DEFAULT },
    internal val muteCacheStore: MuteCacheStore = InMemoryMuteCacheStore(),
    internal val notificationStore: NotificationStore = InMemoryNotificationStore(),
    internal val assetDiskCache: DiskByteCache? = null,
    internal val textureDiskCache: DiskByteCache? = null,
    internal val networkMonitor: NetworkMonitor? = null,
    internal val errorRecoveryManager: ErrorRecoveryManager? = null,
    internal val teleportTimeoutMs: Long = 45_000L,
    internal val reconnectProbeMs: Long = 3_000L,
    internal val eventQueueBaseBackoffMs: Long = 1_000L,
    internal val monotonicClock: () -> Long = { System.nanoTime() / 1_000_000L },
    internal val pingIntervalMs: Long = DEFAULT_PING_INTERVAL_MS,
    internal val pingTimeoutMs: Long = 5_000L,
    internal val maxMissedPings: Int = 3,
    internal val backgroundPauseDelayMs: Long = 10_000L,
    internal val foregroundIdleUpdateIntervalMs: Long = AGENT_UPDATE_IDLE_MS,
    internal val backgroundIdleUpdateIntervalMs: Long = BackgroundPowerProfile.BACKGROUND_IDLE_AGENT_UPDATE_INTERVAL_MS,
    internal val agentUpdateIdleIntervalMs: Long = foregroundIdleUpdateIntervalMs,
    internal val agentUpdatePausedIntervalMs: Long = backgroundIdleUpdateIntervalMs,
    internal val appearanceBakeDebounceMs: Long = AppearanceBakeCoordinator.DEFAULT_DEBOUNCE_MS,
    internal val appearanceBakeRetryBaseDelayMs: Long = AppearanceBakeCoordinator.DEFAULT_RETRY_BASE_DELAY_MS,
    internal val isGroupMuted: (UUID) -> Boolean = { false },
    internal val meanCollisionCooldownMs: Long = DEFAULT_MEAN_COLLISION_COOLDOWN_MS,
    internal val endpointPolicy: EndpointPolicy = EndpointPolicy.PUBLIC_ONLY,
    initialDisplayNameFormat: DisplayNameFormat = DisplayNameFormat.DEFAULT,
    internal val objectMetadataFlushWindowMs: Long = OBJECT_METADATA_FLUSH_WINDOW_MS,
    internal val groupRosterFlushWindowMs: Long = OBJECT_METADATA_FLUSH_WINDOW_MS,
    internal val mapStateFlushWindowMs: Long = MAP_STATE_FLUSH_WINDOW_MS,
    internal val settleDelay: suspend (Long) -> Unit = { delay(it) },
    internal val backgroundPauseDelay: suspend (Long) -> Unit = { delay(it) },
    internal val oneShotAnimationDelay: suspend (Long) -> Unit = { delay(it) },
    internal val udpUploadTimeoutMs: Long = UdpAssetUploader.DEFAULT_UPLOAD_TIMEOUT_MS,
    internal val udpXferRetryIntervalMs: Long = UdpAssetUploader.DEFAULT_XFER_RETRY_INTERVAL_MS,
    internal val udpXferMaxRetries: Int = UdpAssetUploader.DEFAULT_XFER_MAX_RETRIES,
    internal val udpTransferTimeoutMs: Long = DEFAULT_UDP_TRANSFER_TIMEOUT_MS,
    internal val udpImageTimeoutMs: Long = DEFAULT_UDP_IMAGE_TIMEOUT_MS,
    internal val eventQueueMinHeldPollMs: Long = EventQueue.DEFAULT_MIN_HELD_POLL_MS,
    internal val eventQueueStaleTimeoutMs: Long = DEFAULT_EVENT_QUEUE_STALE_TIMEOUT_MS,
    internal val maxEventQueueWatchdogRecoveries: Int = DEFAULT_MAX_EVENT_QUEUE_WATCHDOG_RECOVERIES,
    internal val arrivalGraceMs: Long = ARRIVAL_GRACE_MS,
    internal val teleportRetryDelayMs: Long = TELEPORT_RETRY_DELAY_MS,
    internal val sitTransitionGraceMs: Long = SIT_TRANSITION_GRACE_MS,
    internal val inventoryUpdateConfirmTimeoutMs: Long = DEFAULT_INVENTORY_UPDATE_CONFIRM_TIMEOUT_MS,
    internal val movementRetryIntervalMs: Long = DEFAULT_MOVEMENT_RETRY_INTERVAL_MS,
    deviceTier: DeviceTier = DeviceTier.STANDARD,
    inventoryMaxLoadedItems: Int = DeviceTierDefaults.forTier(deviceTier).inventoryMaxLoadedItems,
    inventoryMaxLoadedFolders: Int = DeviceTierDefaults.forTier(deviceTier).inventoryMaxLoadedFolders,
    maxKnownInventoryIds: Int = DeviceTierDefaults.forTier(deviceTier).inventoryMaxKnownIds,
    maxChatEntries: Int = DeviceTierDefaults.forTier(deviceTier).maxChatEntries,
    maxGroupChatPerSession: Int = DeviceTierDefaults.forTier(deviceTier).maxGroupChatEntriesPerSession,
    maxRetainedGroupChatSessions: Int = DeviceTierDefaults.forTier(deviceTier).maxRetainedGroupChatSessions,
    maxRetainedConferenceChatSessions: Int = DeviceTierDefaults.forTier(deviceTier).maxRetainedConferenceChatSessions,
    maxTotalGroupAndConferenceChatEntries: Int = DeviceTierDefaults.forTier(deviceTier).maxTotalGroupAndConferenceChatEntries,
    maxMediaFrameQueueBytes: Long = DeviceTierDefaults.forTier(deviceTier).mediaFrameQueueMaxBytes,
    logoutTimeoutMs: Long = 5_000L,
    internal val presenceNoticeFormatter: PresenceNoticeFormatter = PresenceNoticeFormatter.Default,
    internal val eventQueueHttp: Http = http,
    initialChatOutboundOptions: ChatOutboundOptions = ChatOutboundOptions.DEFAULT,
    initialTypingSettings: OutgoingTypingSettings = OutgoingTypingSettings.DEFAULT,
    val studioLocalAssets: app.linkpoint.core.image.StudioLocalAssetStore? = null,
    internal val onBeforeInventoryReset: ((InventoryState) -> Unit)? = null,
    internal val onNotecardCached: ((assetId: UUID) -> Unit)? = null,
) {
    private val autopilotMovementHandler = ViewerSessionAutopilotMovementHandler(this)
    private val buildStudioHandler = ViewerSessionBuildStudioHandler(this)
    internal val groupNotecardHandler = ViewerSessionGroupNotecardHandler(this)
    private val inventoryMutationHandler = ViewerSessionInventoryMutationHandler(this)
    private val inventoryRlvaHandler = ViewerSessionInventoryRlvaHandler(this)
    internal val mapLandmarkHandler = ViewerSessionMapLandmarkHandler(this)
    private val mediaVoiceHandler = ViewerSessionMediaVoiceHandler(this)
    private val messageSyncHandler = ViewerSessionMessageSyncHandler(this)
    private val notificationMuteHandler = ViewerSessionNotificationMuteHandler(this)
    internal val outfitAppearanceHandler = ViewerSessionOutfitAppearanceHandler(this)
    private val profileLandMapHandler = ViewerSessionProfileLandMapHandler(this)
    private val shapeAppearanceHandler = ViewerSessionShapeAppearanceHandler(this)
    private val teleportHandler = ViewerSessionTeleportHandler(this)
    internal val pathfindingHandler = ViewerSessionPathfindingHandler(this)

    @Volatile
    internal var chatOutboundOptionsBacking: ChatOutboundOptions = initialChatOutboundOptions

    /** Current Firestorm-compatible outbound chat pipeline toggles (MU* poses, OOC auto-close, 1,023-byte splitting). */
    val chatOutboundOptions: ChatOutboundOptions
        get() = chatOutboundOptionsBacking

    /** Updates the live outbound chat pipeline toggles used by [sendChat], [sendInstantMessage], [sendGroupChat], and [sendConferenceChat]. */
    fun updateChatOutboundOptions(options: ChatOutboundOptions) {
        chatOutboundOptionsBacking = options
    }

    @Volatile
    var deviceTier: DeviceTier = deviceTier
        internal set

    @Volatile
    internal var tierDefaults: DeviceTierDefaults = DeviceTierDefaults.forTier(deviceTier)

    @Volatile
    internal var effectiveMaxMediaFrameQueueBytes: Long = maxMediaFrameQueueBytes.coerceAtLeast(1L)

    @Volatile
    internal var inventoryMaxLoadedItems: Int = inventoryMaxLoadedItems

    @Volatile
    internal var inventoryMaxLoadedFolders: Int = inventoryMaxLoadedFolders

    @Volatile
    internal var maxKnownInventoryIds: Int = maxKnownInventoryIds

    @Volatile
    internal var effectiveMaxChatEntries: Int = maxChatEntries.coerceAtLeast(1)

    @Volatile
    internal var effectiveMaxGroupChatPerSession: Int = maxGroupChatPerSession.coerceAtLeast(1)

    @Volatile
    internal var effectiveMaxRetainedGroupChatSessions: Int = maxRetainedGroupChatSessions.coerceAtLeast(1)

    @Volatile
    internal var effectiveMaxRetainedConferenceChatSessions: Int = maxRetainedConferenceChatSessions.coerceAtLeast(1)

    @Volatile
    internal var effectiveMaxTotalGroupAndConferenceChatEntries: Int = maxTotalGroupAndConferenceChatEntries.coerceAtLeast(1)
    internal val chatBudgetLock = Any()

    internal val currentInventoryMaxLoadedItems: Int get() = inventoryMaxLoadedItems
    internal val currentInventoryMaxLoadedFolders: Int get() = inventoryMaxLoadedFolders
    internal val currentMaxKnownInventoryIds: Int get() = maxKnownInventoryIds
    internal val currentMaxChatEntries: Int get() = effectiveMaxChatEntries
    internal val currentMaxGroupChatPerSession: Int get() = effectiveMaxGroupChatPerSession
    internal val currentMaxRetainedGroupChatSessions: Int get() = effectiveMaxRetainedGroupChatSessions
    internal val currentMaxRetainedConferenceChatSessions: Int get() = effectiveMaxRetainedConferenceChatSessions
    internal val currentMaxTotalGroupAndConferenceChatEntries: Int get() = effectiveMaxTotalGroupAndConferenceChatEntries
    internal val currentServerDmInitialPrefetchThreads: Int get() = tierDefaults.serverDmInitialPrefetchThreads
    internal val currentServerDmPageLimit: Int get() = tierDefaults.serverDmPageLimit
    internal val currentServerDmMaxRetainedPeers: Int get() = tierDefaults.serverDmMaxRetainedPeers
    internal val currentServerDmMaxMessagesPerPeer: Int get() = tierDefaults.serverDmMaxMessagesPerPeer
    internal val currentServerDmMaxTotalMessages: Int get() = tierDefaults.serverDmMaxTotalMessages
    internal val currentTaskInventoryCacheCap: Int get() = taskInventoriesBacking.capacity
    internal val currentMapBlocksCacheCap: Int get() = mapBlocksBacking.capacity
    internal val currentMapItemsCacheCap: Int get() = mapItemsBacking.capacity
    internal val currentGroupSessionRosterGroupsCap: Int get() = groupSessionRostersBacking.capacity
    internal val currentGroupSessionRosterMaxParticipantsPerGroup: Int get() = tierDefaults.groupSessionRosterMaxParticipantsPerGroup
    internal val currentGroupLandAccountingCacheCap: Int get() = groupLandAccounting.currentMaxCachedGroups
    internal val currentGroupRosterCacheCap: Int get() = groupMembersBacking.capacity
    internal val currentGroupRolesCacheCap: Int get() = groupRolesBacking.capacity
    internal val currentGroupAdminCacheCap: Int get() = groupAdmin.currentMaxCachedGroups
    internal val currentAvatarGroupsCacheCap: Int get() = avatarGroupsBacking.capacity
    internal val currentExperienceSummaryCacheCap: Int get() = experienceSummaryCache.capacity
    internal val currentGroupProfilesCacheCap: Int get() = groupProfilesBacking.capacity
    internal val currentGroupTitlesCacheCap: Int get() = groupTitlesBacking.capacity
    internal val currentGroupNoticeSummariesCacheCap: Int get() = groupNoticeSummariesBacking.capacity
    internal val currentScriptRunningStatesCacheCap: Int get() = scriptRunningStatesBacking.capacity
    internal val currentObjectPropertiesCacheCap: Int get() = objectPropertiesBacking.capacity
    internal val currentObjectOwnersCacheCap: Int get() = objectOwnersBacking.capacity
    internal val currentGroupOwnedObjectsCacheCap: Int get() = groupOwnedObjectsBacking.capacity
    internal val currentRequestedObjectPropsCacheCap: Int get() = requestedObjectProps.capacity
    internal val currentLandmarkAssetCacheCap: Int get() = landmarkAssetCache.capacity
    internal val currentResolvedLandmarksCacheCap: Int get() = effectiveResolvedLandmarksCap
    internal val currentKnownNamesCacheCap: Int get() = names.capacity
    internal val currentRequestedNamesCacheCap: Int get() = requestedNames.capacity
    internal val currentGroupNamesCacheCap: Int get() = groupNames.capacity
    internal val currentRequestedGroupNamesCacheCap: Int get() = requestedGroupNames.capacity
    internal val currentDisplayNameCacheCap: Int get() = displayNameCache.capacity
    internal val currentPayPricesCacheCap: Int get() = payPricesBacking.capacity
    internal val currentSeenOfflineImKeysCap: Int get() = seenOfflineImKeys.capacity
    internal val currentConfirmedMissingInventoryItemIdsCap: Int get() = confirmedMissingInventoryItemIdsBacking.capacity

    internal fun seenOfflineImKeysSizeForTest(): Int = seenOfflineImKeys.size

    internal fun recordOfflineImKeyForTest(key: String): Boolean = seenOfflineImKeys.add(key)

    internal fun landmarkAssetCacheSizeForTest(): Int = landmarkAssetCache.size

    internal fun putLandmarkAssetForTest(assetId: UUID, parsed: ParsedLandmarkAsset) {
        landmarkAssetCache[assetId] = parsed
    }

    internal fun seedDisplayNameForTest(avatarName: AvatarName) {
        displayNameCache.putConfirmed(avatarName)
    }

    internal fun displayNameCacheSizeForTest(): Int = displayNameCache.size

    internal fun setActiveGroupIdForTest(groupId: UUID?) {
        _activeGroupId.value = groupId
    }

    internal fun resetRegionStateForTeleportTest() = mediaVoiceHandler.resetRegionStateForTeleportTest()
    internal fun putResolvedLandmarkForTest(id: UUID, landmark: ResolvedLandmark) = mediaVoiceHandler.putResolvedLandmarkForTest(id, landmark)
    fun applyDeviceTier(newTier: DeviceTier) = mediaVoiceHandler.applyDeviceTier(newTier)
    internal fun createCircuit(circuitScope: CoroutineScope, host: String, port: Int): Circuit = mediaVoiceHandler.createCircuit(circuitScope, host, port)
    internal val ids = AtomicLong(1)
    internal val pingSeq = java.util.concurrent.atomic.AtomicInteger(0)
    internal val pauseSerial = java.util.concurrent.atomic.AtomicInteger(0)
    internal val pauseLock = Any()
    internal var pauseTimerJob: Job? = null
    internal val _inForeground = MutableStateFlow(true)
    val inForeground: StateFlow<Boolean> = _inForeground
    internal val _agentPaused = MutableStateFlow(false)

    /** True while `AgentPause` is active because the app has been backgrounded past the debounce window. */
    val agentPaused: StateFlow<Boolean> = _agentPaused

    /** Alias of [agentPaused] for callers observing background pause state. */
    val isAgentPaused: StateFlow<Boolean> get() = _agentPaused
    internal val _pocketModeEnabled = MutableStateFlow(false)

    /** True while Pocket 3D-Off mode is active, decoupling 3D throttle clamping from OS background state. */
    val pocketModeEnabled: StateFlow<Boolean> = _pocketModeEnabled
    internal val _powerProfile = MutableStateFlow(BackgroundPowerProfile.FOREGROUND)

    /** Reactive power profile derived from [agentPaused] for coordinating background throttling and loops. */
    val powerProfile: StateFlow<BackgroundPowerProfile> = _powerProfile
    internal val _maxBandwidthKbps = MutableStateFlow(Messages.DEFAULT_MAX_BANDWIDTH_KBPS)

    /** User-selected foreground simulator UDP bandwidth cap in kbps (`500..10000`). */
    val maxBandwidthKbps: StateFlow<Int> = _maxBandwidthKbps

    internal val circuitTimeoutSignal = kotlinx.coroutines.channels.Channel<Circuit>(kotlinx.coroutines.channels.Channel.CONFLATED)
    internal val watchdogWake = Channel<Unit>(Channel.CONFLATED)
    internal val _watchdogWakeCount = MutableStateFlow(0L)
    internal val watchdogWakeCount: StateFlow<Long> = _watchdogWakeCount
    internal val _watchdogCycleProgress = MutableStateFlow(HeartbeatLoopProgress())
    internal val _agentUpdateLoopWakeCount = MutableStateFlow(0L)
    internal val agentUpdateLoopWakeCount: StateFlow<Long> = _agentUpdateLoopWakeCount
    internal val _agentUpdateCycleProgress = MutableStateFlow(HeartbeatLoopProgress())

    @Volatile internal var currentSeedCapability: String = ""

    @Volatile internal var seedCapabilityConsumed: Boolean = false

    internal val capsJobLock = Any()
    internal val capsGeneration = java.util.concurrent.atomic.AtomicLong(0L)
    internal val voiceRegionEntryGeneration = java.util.concurrent.atomic.AtomicLong(0L)

    /** Offline IMs are fetched once per login (not per region/teleport). */
    internal val offlineMsgsFetched = java.util.concurrent.atomic.AtomicBoolean(false)

    /** Dedupe keys for offline IMs seen via HTTP and/or UDP RetrieveInstantMessages. */
    internal val seenOfflineImKeys = SynchronizedLruSet<String>(tierDefaults.seenOfflineImKeysCap)

    /** Server-side 1-to-1 DM history (SL 26.5) is fetched once per login when enabled. */
    internal val serverDmFetched = java.util.concurrent.atomic.AtomicBoolean(false)
    internal val _serverDmSyncEnabled = MutableStateFlow(true)
    val serverDmSyncEnabled: StateFlow<Boolean> = _serverDmSyncEnabled.asStateFlow()

    // Lock ordering invariant: always acquire `serverDmCacheLock` before `serverDmJobLock`
    // (never acquire `serverDmCacheLock` while holding `serverDmJobLock`).
    internal val serverDmCacheLock = Any()
    internal val serverDmHistoryBacking = LinkedHashMap<UUID, List<ServerDmMessage>>()
    internal val _serverDmHistory = MutableStateFlow<Map<UUID, List<ServerDmMessage>>>(emptyMap())
    val serverDmHistory: StateFlow<Map<UUID, List<ServerDmMessage>>> = _serverDmHistory.asStateFlow()

    internal val serverDmCursors = java.util.concurrent.ConcurrentHashMap<UUID, String>()
    internal val serverDmTerminalPeers = java.util.Collections.synchronizedSet(HashSet<UUID>())
    internal val _serverDmHasMore = MutableStateFlow<Map<UUID, Boolean>>(emptyMap())
    val serverDmHasMore: StateFlow<Map<UUID, Boolean>> = _serverDmHasMore.asStateFlow()

    internal val _serverDmLoadingPeers = MutableStateFlow<Set<UUID>>(emptySet())
    val serverDmLoadingPeers: StateFlow<Set<UUID>> = _serverDmLoadingPeers.asStateFlow()

    internal val serverDmJobLock = Any()
    internal var serverDmHistoryJob: Job? = null
    internal val serverDmPageJobs = java.util.concurrent.ConcurrentHashMap<UUID, Job>()

    internal val serverDmCursorCount: Int get() = serverDmCursors.size
    internal val serverDmTerminalPeerCount: Int get() = serverDmTerminalPeers.size
    internal fun hasServerDmCursor(peerId: UUID): Boolean = serverDmCursors.containsKey(peerId)
    internal fun isServerDmTerminalPeer(peerId: UUID): Boolean = peerId in serverDmTerminalPeers

    /** Protocol-level stage of the active teleport, for diagnosing exactly where a timeout stalled. */
    internal enum class TeleportProtocolStage {
        IDLE,
        AWAITING_TELEPORT_START,
        AWAITING_TELEPORT_FINISH,
        AWAITING_DESTINATION_HANDSHAKE,
    }

    /** Last successful EventQueueGet poll (clock ms); TeleportFinish arrives only via the event queue. */
    @Volatile internal var lastEventQueueOkAt: Long = 0L

    /** Monotonic timestamp when the current EventQueueGet polling loop started (or was last restarted). */
    @Volatile internal var eventQueueStartedAt: Long = 0L

    /** Consecutive MAX_FAILURES or watchdog event-queue recovery attempts with no successful poll between them. */
    @Volatile internal var eventQueueRecoveryAttempts: Int = 0

    /** True while an async EventQueue MAX_FAILURES restart is scheduled and waiting to call startCaps. */
    internal val eventQueueRecoveryPending = AtomicBoolean(false)

    /** Last acknowledged EventQueueGet event id for the current [lastEventQueueUrl], preserved across handover restarts. */
    @Volatile internal var lastEventQueueAck: Int? = null

    @Volatile internal var lastEventQueueUrl: String = ""

    @Volatile internal var lastEventQueueStatus: Int = 0

    @Volatile internal var lastEventQueueError: String = ""
    internal val eventQueuePollCount = AtomicLong(0)
    internal val eventQueueTelemetry = EventQueueTelemetryTracker()

    /**
     * Compute an immutable [NetworkTelemetry] snapshot combining the active UDP [Circuit]
     * counters (bandwidth, lifetime + sliding-window loss, resends, ping RTT) with EventQueue
     * poll latency counters. Returns `null` only when neither a circuit nor any poll sample exists.
     */
    fun networkTelemetrySnapshot(): NetworkTelemetry? = eventQueueTelemetry.overlayOnto(circuit?.telemetrySnapshot())

    /** Latest measured EventQueueGet poll latency in milliseconds, or `null` when unmeasured. */
    val eventQueueLatencyMs: Long? get() = eventQueueTelemetry.lastLatencyMs

    internal fun recordEventQueueLatencyForTest(latencyMs: Long) {
        eventQueueTelemetry.setLatencyForTest(latencyMs)
    }

    @Volatile internal var currentCircuitCode: Int = 0

    @Volatile internal var lastRebindStartedAt: Long = 0L
    internal val transportRecoveryCoordinator = TransportRecoveryCoordinator()
    internal val regionHandoffCoordinator = RegionHandoffCoordinator()
    internal val transportRecoveryJobLock = Any()
    internal var transportRecoveryJob: Job? = null
    internal var teleportDeadlineJob: Job? = null
    internal var fullRegionRetryJob: Job? = null

    /**
     * Bounded increasing backoff schedule for `CODE_REGION_FULL` and `CODE_PARCEL_FULL`
     * auto-retries (default: 15s, 30s, 45s, 60s, 60s; 5 attempts max).
     */
    internal var fullRegionAutoRetryDelaysMs: List<Long> = listOf(15_000L, 30_000L, 45_000L, 60_000L, 60_000L)

    /** Countdown tick granularity for full-region auto-retry banners (overridable in unit tests). */
    internal var fullRegionAutoRetryTickMs: Long = 1_000L

    /** Maximum time to wait for a departed child circuit send queue to drain during simulator entry finalization. */
    internal var childCircuitFlushTimeoutMs: Long = DEFAULT_CHILD_CIRCUIT_FLUSH_TIMEOUT_MS

    @Volatile internal var fullRegionRetryAttempt: Int = 0

    @Volatile internal var preservedFailedTeleportRequest: Outgoing? = null

    @Volatile internal var preservedFailedTeleportDestination: String? = null

    @Volatile internal var preservedFailedTeleportIsLandmark: Boolean = false

    @Volatile internal var teleportCancelled: Boolean = false

    @Volatile internal var teleportProtocolStage: TeleportProtocolStage = TeleportProtocolStage.IDLE
    internal val currentTeleportProtocolStage: TeleportProtocolStage
        get() = teleportProtocolStage

    @Volatile internal var lastTeleportProgressMessage: String = ""

    /** Monotonic teleport-attempt epoch (session 236): every TeleportSessionState is stamped with the id its attempt started under, so a stale attempt's async failure can be told apart from the current attempt's (see failTeleportSession). */
    internal val teleportAttemptIds = AtomicLong(0)
    internal fun nextTeleportAttemptId() = teleportAttemptIds.incrementAndGet()
    internal val _state = MutableStateFlow(ConnectionState.DISCONNECTED)
    val state: StateFlow<ConnectionState> = _state
    internal val _chat = MutableStateFlow<List<ChatEntry>>(emptyList())
    val chat: StateFlow<List<ChatEntry>> = _chat
    internal val unreadCursorLock = Any()
    internal var localChatReadCursorId: Long = 0L
    internal val imReadCursorIds = HashMap<UUID, Long>()
    internal val groupChatReadCursorIds = HashMap<UUID, Long>()
    internal val conferenceReadCursorIds = HashMap<UUID, Long>()
    internal val nonUnreadLocalIds = HashSet<Long>()
    internal var unreadLocalCount: Int = 0
    internal val unreadImCountsBacking = LinkedHashMap<UUID, Int>()
    internal val unreadGroupCountsBacking = LinkedHashMap<UUID, Int>()
    internal val unreadConferenceCountsBacking = LinkedHashMap<UUID, Int>()
    internal val nonUnreadLocalIdCount: Int
        get() = synchronized(unreadCursorLock) { nonUnreadLocalIds.size }
    internal fun syncChatBudgetForTest() {
        synchronized(chatBudgetLock) {}
    }
    internal val _chatUnreadState = MutableStateFlow(ChatUnreadState())

    /** Session-scoped unread chat counts derived from per-channel message ID read cursors. */
    val chatUnreadState: StateFlow<ChatUnreadState> = _chatUnreadState
    internal val _unreadLocalChat = MutableStateFlow(0)

    /** Unread incoming local chat / object IM / system lines since the resident last viewed Local chat. */
    val unreadLocalChat: StateFlow<Int> = _unreadLocalChat
    internal val _unreadImCounts = MutableStateFlow<Map<UUID, Int>>(emptyMap())

    /** Per-session unread incoming 1-to-1 IM counts keyed by IM session UUID. */
    val unreadImCounts: StateFlow<Map<UUID, Int>> = _unreadImCounts
    internal val _unreadGroupCounts = MutableStateFlow<Map<UUID, Int>>(emptyMap())

    /** Per-group unread incoming group chat counts keyed by group UUID. */
    val unreadGroupCounts: StateFlow<Map<UUID, Int>> = _unreadGroupCounts
    internal val _unreadConferenceCounts = MutableStateFlow<Map<UUID, Int>>(emptyMap())

    /** Per-conference unread incoming chat counts keyed by conference session UUID. */
    val unreadConferenceCounts: StateFlow<Map<UUID, Int>> = _unreadConferenceCounts
    internal val _unreadNoticeCount = MutableStateFlow(0)

    /** Total unread incoming group notices across all groups. */
    val unreadNoticeCount: StateFlow<Int> = _unreadNoticeCount
    internal val _unreadGroupNoticeCounts = MutableStateFlow<Map<UUID, Int>>(emptyMap())

    /** Per-group unread incoming group notice counts keyed by group UUID. */
    val unreadGroupNoticeCounts: StateFlow<Map<UUID, Int>> = _unreadGroupNoticeCounts
    internal val _friends = MutableStateFlow<List<Friend>>(emptyList())
    val friends: StateFlow<List<Friend>> = _friends
    internal val _outgoingFriendRequests = MutableStateFlow<Set<UUID>>(emptySet())
    val outgoingFriendRequests: StateFlow<Set<UUID>> = _outgoingFriendRequests
    internal val _nearby = MutableStateFlow<List<NearbyAvatar>>(emptyList())
    val nearby: StateFlow<List<NearbyAvatar>> = _nearby
    internal val radarPresenceTracker = RadarPresenceTracker()
    internal val _radarPresenceEvents = MutableSharedFlow<RadarPresenceEvent>(extraBufferCapacity = 64)

    /** Live enter/leave transitions for nearby avatars across chat range, draw distance, and region. */
    val radarPresenceEvents: SharedFlow<RadarPresenceEvent> = _radarPresenceEvents.asSharedFlow()
    internal val _lureReplyEvents = MutableSharedFlow<LureReplyEvent>(extraBufferCapacity = 64)

    /** Incoming `ACCEPT_LURE` and `DENY_LURE` responses to outgoing teleport offers. */
    val lureReplyEvents: SharedFlow<LureReplyEvent> = _lureReplyEvents.asSharedFlow()
    internal val recentPeopleTracker = RecentPeopleTracker { _region.value?.name to _parcel.value?.name }
    internal val _recentPeople = MutableStateFlow<List<RecentPerson>>(emptyList())

    /** Bounded, newest-first list of residents recently encountered via chat, IM, or radar presence. */
    val recentPeople: StateFlow<List<RecentPerson>> = _recentPeople.asStateFlow()

    fun hydrateRecentPeople(entries: List<RecentPerson>) = mediaVoiceHandler.hydrateRecentPeople(entries)

    /** Clears all tracked recent residents from in-memory session state. */
    fun clearRecentPeople() {
        _recentPeople.value = recentPeopleTracker.clear()
    }
    internal val _region = MutableStateFlow<RegionInfo?>(null)
    val region: StateFlow<RegionInfo?> = _region
    internal val _regionRestartState = MutableStateFlow<RegionRestartState?>(null)

    /** Active region restart countdown state derived from simulator `AlertMessage` notifications. */
    val regionRestartState: StateFlow<RegionRestartState?> = _regionRestartState
    internal val _agentPosition = MutableStateFlow<Vec3?>(null)
    val agentPosition: StateFlow<Vec3?> = _agentPosition
    internal val _balance = MutableStateFlow<Int?>(null)
    val balance: StateFlow<Int?> = _balance
    internal val _balanceReplySequence = MutableStateFlow(0L)

    /** Monotonically incremented each time a successful `MoneyBalanceReply` arrives, even if [balance] is unchanged. */
    val balanceReplySequence: StateFlow<Long> = _balanceReplySequence.asStateFlow()
    internal val payPricesLock = Any()
    internal val payPricesBacking = SynchronizedLruMap<UUID, ObjectPayPrice>(tierDefaults.payPricesCacheCap)
    internal val _payPrices = MutableStateFlow<Map<UUID, ObjectPayPrice>>(emptyMap())

    /** Configured `PayPriceReply` states received from the simulator, keyed by object UUID. */
    val payPrices: StateFlow<Map<UUID, ObjectPayPrice>> = _payPrices
    internal val _paymentNotices = MutableStateFlow<List<PaymentNotice>>(emptyList())

    /** Session-scoped history of confirmed outgoing L$ payments and simulator `MoneyBalanceReply` notices, newest first. */
    val paymentNotices: StateFlow<List<PaymentNotice>> = _paymentNotices
    internal val _knownNames = MutableStateFlow<Map<UUID, String>>(emptyMap())

    /** Reactive snapshot of learned resident and object names (`GetDisplayNames` / `UUIDNameReply` / `ObjectPropertiesFamily`). */
    val knownNames: StateFlow<Map<UUID, String>> = _knownNames
    internal val _knownGroupNames = MutableStateFlow<Map<UUID, String>>(emptyMap())

    /** Reactive snapshot of learned group names (`UUIDGroupNameReply` / `GroupProfileReply` / `AgentGroupDataUpdate`). */
    val knownGroupNames: StateFlow<Map<UUID, String>> = _knownGroupNames.asStateFlow()
    internal val _displayNameFormat = MutableStateFlow(initialDisplayNameFormat)

    /** Active resident name formatting preference reflected in [knownNames]. */
    val displayNameFormat: StateFlow<DisplayNameFormat> = _displayNameFormat
    internal val _accountMaturity = MutableStateFlow(AccountMaturityState())

    /** Server-synced account maturity state initialized from login and updated via capabilities. */
    val accountMaturity: StateFlow<AccountMaturityState> = _accountMaturity
    internal val maturityUpdateMutex = kotlinx.coroutines.sync.Mutex()
    internal val _avatarNames = MutableStateFlow<Map<UUID, AvatarName>>(emptyMap())

    /** Full structured [AvatarName] entries from `GetDisplayNames`, `DisplayNameUpdate`, or legacy UDP fallback. */
    val avatarNames: StateFlow<Map<UUID, AvatarName>> = _avatarNames
    internal val avatarGroupsLock = Any()
    internal val avatarGroupsBacking = SynchronizedLruMap<UUID, List<AvatarGroupEntry>>(tierDefaults.avatarGroupsCacheCap)
    internal val _avatarGroups = MutableStateFlow<Map<UUID, List<AvatarGroupEntry>>>(emptyMap())

    /** Public groups per resident received via `AvatarGroupsReply` (Low 173). */
    val avatarGroups: StateFlow<Map<UUID, List<AvatarGroupEntry>>> = _avatarGroups

    /** True when the current region advertises the `SetDisplayName` capability. */
    val canSetDisplayName: Boolean get() = _capabilities.value.containsKey("SetDisplayName")

    /** True when the current region advertises the `GetDisplayNames` capability. */
    val hasDisplayNamesCap: Boolean get() = _capabilities.value.containsKey("GetDisplayNames")

    @Volatile internal var setDisplayNameWait: CompletableDeferred<SetDisplayNameResult>? = null
    internal val displayNameCache = DisplayNameCache(
        http = http,
        capabilityUrl = { _capabilities.value["GetDisplayNames"] },
        onFallbackUdp = { sendLegacyUuidNameRequest(it) },
        onUpdated = { applyAvatarNameUpdates(it) },
        clock = clock,
        maxEntries = tierDefaults.displayNameCacheCap,
    )
    internal val _objectOwners = MutableStateFlow<Map<UUID, UUID>>(emptyMap())

    /** Learned object -> owner (or group, when group-owned) UUIDs from `ObjectPropertiesFamily` / scene updates. */
    val objectOwners: StateFlow<Map<UUID, UUID>> = _objectOwners
    internal val _groupOwnedObjects = MutableStateFlow<Set<UUID>>(emptySet())
    val groupOwnedObjects: StateFlow<Set<UUID>> = _groupOwnedObjects
    internal val _teleportSession = MutableStateFlow<TeleportSessionState?>(null)
    val teleportSession: StateFlow<TeleportSessionState?> = _teleportSession
    internal val _teleportHistory = MutableStateFlow(TeleportHistoryState())

    /** Session-scoped Teleport Back / Forward navigation stack. */
    val teleportHistory: StateFlow<TeleportHistoryState> = _teleportHistory

    // Lock order: sitStateLock -> autoPilotLock. Never call stepAutoPilot() while holding autoPilotLock.
    internal val autoPilotLock = Any()
    internal val _autoPilot = MutableStateFlow<AutoPilotState>(AutoPilotState.Idle)

    /** Session-level Auto-Pilot walk-to or Follow-Avatar state. */
    val autoPilot: StateFlow<AutoPilotState> = _autoPilot

    @Volatile internal var autoPilotStopDistance: Float = 2.5f

    @Volatile internal var activeRegionSizeX: Float = RegionInfo.DEFAULT_SIZE_METERS

    @Volatile internal var activeRegionSizeY: Float = RegionInfo.DEFAULT_SIZE_METERS
    internal var autoPilotBestProgressDist: Float = Float.POSITIVE_INFINITY
    internal var autoPilotLastProgressAtMs: Long = 0L
    internal var autoPilotBestVerticalDist: Float = Float.POSITIVE_INFINITY
    internal var autoPilotLastVerticalProgressAtMs: Long = 0L
    internal var autoPilotFlightSuppression: AutoPilotFlightSuppression? = null
    internal var autoPilotLastParcelAllowsFly: Boolean? = null
    internal var autoPilotTrackedTargetX: Float = Float.NaN
    internal var autoPilotTrackedTargetY: Float = Float.NaN
    internal var autoPilotTrackedTargetZ: Float = Float.NaN

    internal fun resetAutoPilotTrackingLocked() = mediaVoiceHandler.resetAutoPilotTrackingLocked()
    internal fun activeRegionBounds(): Pair<Float, Float> = mediaVoiceHandler.activeRegionBounds()
    internal val _notices = MutableSharedFlow<ViewerNotice>(extraBufferCapacity = 32)
    val notices: SharedFlow<ViewerNotice> = _notices

    fun postErrorNotice(
        message: String,
        typedReason: SessionNoticeReason = SessionNoticeReason.Generic(message),
        expectedUserError: Boolean = true,
        reasonCode: String? = null,
    ) = mediaVoiceHandler.postErrorNotice(message, typedReason, expectedUserError, reasonCode)
    internal val _scriptTeleportRequests = MutableSharedFlow<ScriptTeleportRequestEvent>(
        extraBufferCapacity = 16,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    /** Decoded `ScriptTeleportRequest` (`Low 195` / `llMapDestination`) map requests after mute filtering. */
    val scriptTeleportRequests: SharedFlow<ScriptTeleportRequestEvent> = _scriptTeleportRequests.asSharedFlow()
    internal val _forcedYawEvents = MutableSharedFlow<Float>(
        extraBufferCapacity = 16,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    /**
     * Emits wrapped Second Life yaw radians (East-zero CCW) whenever session-driven avatar heading
     * changes occur (login/teleport/region-crossing `LookAt`, RLVa `@setrot`, or AutoPilot
     * steering and completion).
     */
    val forcedYawEvents: SharedFlow<Float> = _forcedYawEvents.asSharedFlow()
    internal val _inventoryCrawlProgress = MutableStateFlow(InventoryCrawlProgress())

    /** Live progress of the throttled background inventory folder crawler. */
    val inventoryCrawlProgress: StateFlow<InventoryCrawlProgress> = _inventoryCrawlProgress
    internal var inventoryCrawlJob: Job? = null

    /** Raw simulator messages the 3D layer subscribes to (object updates etc.). */
    internal val _raw = MutableSharedFlow<Received>(extraBufferCapacity = 2048, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val rawMessages: SharedFlow<Received> = _raw
    internal val _inventory = MutableStateFlow(InventoryState())
    val inventory: StateFlow<InventoryState> = _inventory
    internal val _marketplaceListings = MutableStateFlow(MarketplaceListingsState())

    /** Reactive Second Life Marketplace Direct Delivery merchant status and listings snapshot. */
    val marketplaceListings: StateFlow<MarketplaceListingsState> = _marketplaceListings
    internal var directDeliveryTransportOverride: DirectDeliveryTransport? = null
    internal var directDeliveryFolderFetcherOverride: (suspend (UUID, Boolean) -> Unit)? = null
    internal val inventoryLock = Any()
    internal val itemParentIndex = HashMap<UUID, UUID>()
    internal val folderChildrenIndex = HashMap<UUID, LinkedHashSet<UUID>>()
    internal val folderParentIndex = HashMap<UUID, UUID>()
    internal val folderAccessOrder = LinkedHashSet<UUID>()
    internal val activeInventoryPath = LinkedHashSet<UUID>()
    internal val activeSubtreePrefetchPinCounts = HashMap<UUID, Int>()
    internal var lastOpenedFolderId: UUID? = null
    internal var folderIndexDirty = true

    @Volatile internal var folderSkeletonVersion = 0L
    internal val _favoriteLandmarks = MutableStateFlow<List<InventoryItem>>(emptyList())

    /** Reactive list of landmark items inside the resident's `Favorites` system folder (`typeDefault == 23`). */
    val favoriteLandmarks: StateFlow<List<InventoryItem>> = _favoriteLandmarks
    internal val _resolvedFavoriteLandmarks = MutableStateFlow(ResolvedFavoritesSnapshot())

    /**
     * Background-resolved favorite landmarks with region names and local coordinates,
     * refreshed automatically when `Favorites` inventory or `ViewerAsset` capability updates.
     */
    val resolvedFavoriteLandmarks: StateFlow<ResolvedFavoritesSnapshot> = _resolvedFavoriteLandmarks
    internal val landmarkAssetCache = SynchronizedLruMap<UUID, ParsedLandmarkAsset>(tierDefaults.landmarkAssetCacheCap)

    /** Clears the in-memory parsed landmark asset cache. */
    fun clearLandmarkAssetCache() {
        landmarkAssetCache.clear()
    }
    internal val landmarkHttpSemaphore = Semaphore(LANDMARK_FETCH_CONCURRENCY)
    internal val inFlightLandmarkFetches = ConcurrentHashMap<UUID, CompletableDeferred<ByteArray>>()
    internal var favoriteResolutionJob: Job? = null
    internal val _allLandmarks = MutableStateFlow<List<InventoryItem>>(emptyList())

    /** Reactive list of non-Trash landmark items across loaded inventory folders (preferring `Landmarks`, `typeDefault == 3`). */
    val allLandmarks: StateFlow<List<InventoryItem>> = _allLandmarks
    internal val _resolvedLandmarks = MutableStateFlow<Map<UUID, ResolvedLandmark>>(emptyMap())

    /** User landmarks (from Inventory `Landmarks` & `Favorites`) resolved to World Map coordinates. */
    val resolvedLandmarks: StateFlow<Map<UUID, ResolvedLandmark>> = _resolvedLandmarks
    internal val resolvedLandmarksLock = Any()

    @Volatile
    internal var effectiveResolvedLandmarksCap: Int = tierDefaults.resolvedLandmarksCacheCap.coerceAtLeast(1)
    internal val landmarksNeedingRegionNameByGrid = HashMap<Pair<Int, Int>, MutableSet<UUID>>()
    internal val unresolvedLandmarksByRegionName = HashMap<String, MutableSet<UUID>>()
    internal var indexedResolvedLandmarksSnapshot: Map<UUID, ResolvedLandmark> = emptyMap()

    internal fun indexLandmarkForEnrichmentLocked(
        id: UUID,
        previous: ResolvedLandmark?,
        next: ResolvedLandmark?,
    ) = inventoryMutationHandler.indexLandmarkForEnrichmentLocked(id, previous, next)
    internal fun removeLandmarkFromEnrichmentIndexesLocked(id: UUID, landmark: ResolvedLandmark) = inventoryMutationHandler.removeLandmarkFromEnrichmentIndexesLocked(id, landmark)
    internal fun rebuildResolvedLandmarkEnrichmentIndexesLocked(snapshot: Map<UUID, ResolvedLandmark>) = inventoryMutationHandler.rebuildResolvedLandmarkEnrichmentIndexesLocked(snapshot)
    internal fun clearResolvedLandmarksLocked() = inventoryMutationHandler.clearResolvedLandmarksLocked()
    internal fun publishResolvedLandmarksLocked(next: LinkedHashMap<UUID, ResolvedLandmark>) = inventoryMutationHandler.publishResolvedLandmarksLocked(next)
    internal fun setResolvedLandmarksForTest(landmarks: Map<UUID, ResolvedLandmark>) = inventoryMutationHandler.setResolvedLandmarksForTest(landmarks)
    internal val _outfitsInventorySnapshot = MutableStateFlow(OutfitsInventorySnapshot())

    /**
     * Scoped inventory projection for the Outfits screen, updated only when COF, My Outfits,
     * active base outfit link, or saved outfit folders/contents change.
     */
    val outfitsInventorySnapshot: StateFlow<OutfitsInventorySnapshot> = _outfitsInventorySnapshot.asStateFlow()

    internal val outfitsPublishLock = Any()
    internal var lastOutfitsInventoryState: InventoryState? = null
    internal var lastOutfitsFoldersRef: Map<UUID, InventoryFolder>? = null
    internal var lastOutfitsItemsRef: Map<UUID, List<InventoryItem>>? = null
    internal var lastOutfitsLibraryRootId: UUID? = null
    internal data class TrackedOutfitsLinkTarget(
        val item: InventoryItem?,
        val inTrash: Boolean,
    )

    internal var lastOutfitsLinkTargetMap: Map<UUID, TrackedOutfitsLinkTarget> = emptyMap()

    internal val landmarkPublishLock = Any()
    internal var favoriteLandmarkOrder: List<UUID> = emptyList()
    internal var lastPublishedFavoriteOrder: List<UUID> = emptyList()
    internal var lastPublishedLandmarkState: InventoryState? = null
    internal var lastPublishedLandmarkIndex: InventoryLandmarkIndex? = null
    internal var lastPublishedFoldersRef: Map<UUID, InventoryFolder>? = null
    internal var lastPublishedLibraryRootId: UUID? = null
    internal var lastPublishedLibraryOwnerId: UUID? = null
    internal var lastPublishedFavoritesFolderId: UUID? = null
    internal var lastPublishedTrashFolderId: UUID? = null

    fun setFavoriteLandmarkOrder(order: List<UUID>) = inventoryMutationHandler.setFavoriteLandmarkOrder(order)
    init {
        scope.launch(Dispatchers.Unconfined) {
            _inventory.collect {
                // Updates originating from updateInventoryState() publish derived landmarks
                // and outfits snapshots immediately after releasing inventoryLock so lock hold
                // time never includes extraction or downstream StateFlow emission.
                if (!Thread.holdsLock(inventoryLock)) {
                    publishDerivedLandmarks()
                    publishDerivedOutfitsSnapshot()
                }
            }
        }
    }

    internal fun publishDerivedLandmarks() = inventoryMutationHandler.publishDerivedLandmarks()
    internal fun publishDerivedOutfitsSnapshot() = inventoryMutationHandler.publishDerivedOutfitsSnapshot()
    internal val _inventoryDeliveries = MutableSharedFlow<InventoryDeliveryEvent>(extraBufferCapacity = 64, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** Live inventory deliveries received via `UpdateCreateInventoryItem` (Low 267) and `BulkUpdateInventory` (Low 281). */
    val inventoryDeliveries: SharedFlow<InventoryDeliveryEvent> = _inventoryDeliveries

    internal val offerProvenanceLock = Any()
    internal val knownInventoryIds = LinkedHashSet<UUID>()
    internal val incomingOfferObjectIds = LinkedHashSet<UUID>()
    internal val pendingDeclinedOfferObjectIds = LinkedHashMap<UUID, PendingDeclinedOffer>()
    internal val activeOfflineDeclinedOfferLookups = HashSet<UUID>()
    internal val offlineDeclinedOfferResolveJobs = java.util.concurrent.ConcurrentHashMap<UUID, Job>()
    internal val offlineDeclinedOfferResolveSemaphore = Semaphore(INVENTORY_FETCH_CONCURRENCY)
    internal val localInventoryTransactions = LinkedHashSet<UUID>()

    internal fun touchFolderAccessLocked(folderId: UUID) = inventoryMutationHandler.touchFolderAccessLocked(folderId)
    internal fun isEssentialPinnedFolder(folder: InventoryFolder?): Boolean = inventoryMutationHandler.isEssentialPinnedFolder(folder)
    internal val directDeliveryDelegate by lazy {
        DirectDeliverySessionDelegate(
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
    }

    /**
     * Queries SLM `/merchant` and `/listings` via the `DirectDelivery` capability on Second Life grids.
     * No-op on `GridPlatform.LOCAL` and `GridPlatform.OPENSIM` so non-Second Life grids never receive SLM calls.
     */
    suspend fun refreshMarketplaceListings(force: Boolean = false) = directDeliveryDelegate.refreshMarketplaceListings(force)

    suspend fun setMarketplaceListingActive(
        listingId: Int,
        active: Boolean,
        listingFolderId: UUID? = null,
        versionFolderId: UUID? = null,
    ): MarketplaceListing = inventoryMutationHandler.setMarketplaceListingActive(listingId, active, listingFolderId, versionFolderId)
    suspend fun syncMarketplaceListingStock(
        listingId: Int,
        listingFolderId: UUID? = null,
        versionFolderId: UUID? = null,
    ): MarketplaceListing = inventoryMutationHandler.syncMarketplaceListingStock(listingId, listingFolderId, versionFolderId)
    suspend fun associateMarketplaceListing(
        listingId: Int,
        listingFolderId: UUID,
        versionFolderId: UUID? = null,
    ): MarketplaceListing = inventoryMutationHandler.associateMarketplaceListing(listingId, listingFolderId, versionFolderId)
    fun setActiveInventoryPath(folderIds: Collection<UUID>) = inventoryMutationHandler.setActiveInventoryPath(folderIds)
    fun trimInventoryMemory(aggressive: Boolean = false): Int = inventoryMutationHandler.trimInventoryMemory(aggressive)
    internal fun activeSubtreePrefetchPinCountForTest(): Int = synchronized(inventoryLock) {
        activeSubtreePrefetchPinCounts.size
    }

    internal fun inventoryCrawlQueueRebuildCountForTest(): Int = inventoryFetchHandler.inventoryCrawlQueueRebuildCountForTest()

    internal fun pinSubtreeFoldersForPrefetchLocked(
        scopePins: MutableSet<UUID>,
        folderIds: Iterable<UUID>,
    ) = inventoryMutationHandler.pinSubtreeFoldersForPrefetchLocked(scopePins, folderIds)
    internal fun releaseSubtreePrefetchPinsAndEvict(scopePins: MutableSet<UUID>) = inventoryMutationHandler.releaseSubtreePrefetchPinsAndEvict(scopePins)
    internal fun evictColdFoldersLocked(
        st: InventoryState,
        index: HashMap<UUID, UUID>,
        targetMaxItems: Int,
        targetMaxFolders: Int,
        extraProtectedIds: Set<UUID>,
    ): Pair<InventoryState, Int> = inventoryMutationHandler.evictColdFoldersLocked(st, index, targetMaxItems, targetMaxFolders, extraProtectedIds)
    internal fun updateInventoryState(
        folderIndexMaintained: Boolean = false,
        transform: (InventoryState, HashMap<UUID, UUID>) -> InventoryState,
    ) = inventoryMutationHandler.updateInventoryState(folderIndexMaintained, transform)
    internal fun ensureFolderChildrenIndexLocked(folders: Map<UUID, InventoryFolder>) = inventoryMutationHandler.ensureFolderChildrenIndexLocked(folders)
    internal fun collectSubtreeFolderIdsLocked(
        rootId: UUID,
        out: MutableSet<UUID>,
        protectedIds: Set<UUID> = emptySet(),
    ) = inventoryMutationHandler.collectSubtreeFolderIdsLocked(rootId, out, protectedIds)
    internal fun currentIndexedItemCount(snapshot: InventoryState): Int = inventoryMutationHandler.currentIndexedItemCount(snapshot)
    internal val wornWearablesStore = WornWearablesStore()

    /** Currently active wearable slots (ordered per-slot lists of body parts & clothing/BoM layers) from `AgentWearablesUpdate` and local wear actions. */
    val wornWearables: StateFlow<Map<WearableType, List<WornWearable>>> = wornWearablesStore.wornWearables
    internal val _appearanceSyncState = MutableStateFlow<AppearanceSyncState>(AppearanceSyncState.Idle)

    /** Observable status for Shape wearable uploads and Server-Side / legacy appearance bakes. */
    val appearanceSyncState: StateFlow<AppearanceSyncState> = _appearanceSyncState
    internal val _appearanceSaveActive = MutableStateFlow(false)

    /** True while a session-scoped appearance save (shape, in-place wearable, or copy) is actively running. */
    val appearanceSaveActive: StateFlow<Boolean> = _appearanceSaveActive.asStateFlow()
    internal val wearablesSynced: StateFlow<Boolean> = wornWearablesStore.wearablesSynced
    internal val wearablesRequestSent = AtomicBoolean(false)
    internal val pendingLayerOrderMutations: MutableSet<Any> = ConcurrentHashMap.newKeySet()
    internal val confirmedMissingInventoryItemIdsBacking =
        BoundedSynchronizedLruSet<UUID>(tierDefaults.confirmedMissingInventoryItemIdsCap)
    internal val confirmedMissingInventoryItemIds: MutableSet<UUID> = confirmedMissingInventoryItemIdsBacking
    internal val lastAppliedSelfCofVersion = java.util.concurrent.atomic.AtomicInteger(Int.MIN_VALUE)
    internal val wornAttachmentTracker = WornAttachmentTracker()
    internal val attachmentStateReconciler = AttachmentStateReconciler(
        tracker = wornAttachmentTracker,
        clock = { monotonicClock() },
        optimisticCofDedupWindowMs = OPTIMISTIC_COF_DEDUP_WINDOW_MS,
        worldAttachMatchWindowMs = WORLD_ATTACH_MATCH_WINDOW_MS,
        onBeforePublishTransitionPrune = { rlvaReleaseIds ->
            for (id in rlvaReleaseIds) {
                rlva.releaseObject(id)
            }
            if (rlva.enabled) {
                _rlvaRestrictions.value = rlva.activeRestrictions()
                _rlvaVisionSphere.value = rlva.visionSphereState()
            }
        },
    )
    internal var regionTransitionAttachmentGraceMs: Long = AttachmentStateReconciler.DEFAULT_REGION_TRANSITION_GRACE_MS
    internal val regionTransitionReconcileJob = java.util.concurrent.atomic.AtomicReference<Job?>(null)
    internal val attachmentRlvaGate by lazy { AttachmentRlvaGate(rlva, wornAttachmentTracker, scene, { selfId }, { _inventory.value }, { attachmentStateReconciler.snapshotAttachedItemIds() }, { _objectProperties.value[it]?.name }, ::expandAttachmentItemIds) }
    internal val worldInteractionRlvaGate by lazy { WorldInteractionRlvaGate(rlva, scene, ::resolveSelfAvatarAndPosition) { val _ = _notices.tryEmit(it) } }
    internal val outfitFolderResolver = OutfitFolderResolver(
        inventoryProvider = { _inventory.value },
        fetchFoldersBatch = { folderIds ->
            val _ = fetchInventoryFoldersBatch(folderIds, requireAllRequested = false)
        },
        ensureLinkTargetsLoaded = { items -> ensureLinkTargetsLoaded(items) },
        resolveWearableSlot = { item, state -> resolveWearableSlot(item, state) },
    )
    internal val cofCoordinator = CofSyncCoordinator(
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
    internal val legacyBakeTracker = LegacyBakeTracker()
    internal val legacyBakeMutex = kotlinx.coroutines.sync.Mutex()
    internal val appearanceSaveJob = java.util.concurrent.atomic.AtomicReference<Job?>(null)
    internal val uiAppearanceSaveJob = java.util.concurrent.atomic.AtomicReference<Job?>(null)
    internal val appearanceSaveMutex = kotlinx.coroutines.sync.Mutex()

    internal fun updateAppearanceSaveActive() {
        _appearanceSaveActive.value = uiAppearanceSaveJob.get() != null || appearanceSaveJob.get() != null
    }
    internal val cachedTextureSerial = AtomicInteger(1)

    internal val activeUdpTransfers = ConcurrentHashMap<UUID, PendingUdpTransfer>()
    internal val activeUdpImages = ConcurrentHashMap<UUID, PendingUdpImage>()
    internal val cachedTextureWaits = ConcurrentHashMap<Int, CompletableDeferred<Incoming.AgentCachedTextureResponse>>()
    internal val lastBakedTextures = ConcurrentHashMap<Int, UUID>()
    internal val lastBakeCacheHashes = ConcurrentHashMap<Int, UUID>()
    val appearanceBakeCoordinator: AppearanceBakeCoordinator = AppearanceBakeCoordinator(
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
        onCancelLegacyBake = { legacyBakeTracker.clearAndTakeJob()?.cancel() },
    )

    @Volatile internal var rlvaSharedEffectsChannel: Channel<RlvaEffect>? = null
    internal val _groups = MutableStateFlow<List<GroupInfo>>(emptyList())
    val groups: StateFlow<List<GroupInfo>> = _groups
    internal val _groupChat = MutableStateFlow<Map<UUID, List<GroupChatEntry>>>(emptyMap())

    /** Per-group chat session history keyed by group UUID, isolated from 1-to-1 resident IMs in [chat]. */
    val groupChat: StateFlow<Map<UUID, List<GroupChatEntry>>> = _groupChat
    internal val _activeGroupSessions = MutableStateFlow<Set<UUID>>(emptySet())

    /** Lazily started group chat sessions currently active (bounded by [MAX_ACTIVE_GROUP_SESSIONS]). */
    val activeGroupSessions: StateFlow<Set<UUID>> = _activeGroupSessions
    internal val groupSessionRosterLock = Any()
    internal val groupSessionRostersBacking =
        SynchronizedLruMap<UUID, Map<UUID, GroupSessionParticipant>>(tierDefaults.groupSessionRosterGroupsCap)
    internal val _groupSessionRosters = MutableStateFlow<Map<UUID, Map<UUID, GroupSessionParticipant>>>(emptyMap())

    /** Live group chat session participants keyed by group UUID, populated from `ChatterBoxSessionAgentListUpdates`. */
    val groupSessionRosters: StateFlow<Map<UUID, Map<UUID, GroupSessionParticipant>>> = _groupSessionRosters
    internal val _conferenceSessions = MutableStateFlow<Map<UUID, ConferenceSession>>(emptyMap())

    /** Active ad-hoc conference sessions keyed by conference session UUID, isolated from formal [groups]. */
    val conferenceSessions: StateFlow<Map<UUID, ConferenceSession>> = _conferenceSessions
    internal val _conferenceChat = MutableStateFlow<Map<UUID, List<ConferenceChatEntry>>>(emptyMap())

    /** Per-conference chat history keyed by conference session UUID. */
    val conferenceChat: StateFlow<Map<UUID, List<ConferenceChatEntry>>> = _conferenceChat
    internal val _groupNotices = MutableStateFlow<List<GroupNotice>>(emptyList())

    /** Received group notices (`IM_GROUP_NOTICE`, dialog = 32), newest first. */
    val groupNotices: StateFlow<List<GroupNotice>> = _groupNotices
    internal val _parcel = MutableStateFlow<ParcelInfo?>(null)
    val parcel: StateFlow<ParcelInfo?> = _parcel
    internal val _parcelPropertiesRevision = MutableStateFlow(0L)

    /** Monotonically incremented each time an authoritative `ParcelProperties` event arrives from the simulator. */
    val parcelPropertiesRevision: StateFlow<Long> = _parcelPropertiesRevision
    internal val _parcelOverlay = MutableStateFlow(ParcelOverlayGrid.EMPTY)

    /** Assembled 64x64 (4m cell) region parcel overlay from inbound `ParcelOverlay` (Low 196) packets. */
    val parcelOverlay: StateFlow<ParcelOverlayGrid> = _parcelOverlay
    internal val parcelPropertiesState = ParcelPropertiesSessionState()
    val inspectedParcel: StateFlow<ParcelInfo?> get() = parcelPropertiesState.inspectedParcel
    val inspectedParcelPropertiesRevision: StateFlow<Long> get() = parcelPropertiesState.inspectedParcelPropertiesRevision

    /** 64x64 region parcel boundary, ownership, and restricted-parcel overlay grid (4m x 4m cells) for 3D and minimap rendering. */
    val parcelOverlayState = ParcelOverlayRenderGrid()
    internal val _parcelOverlayVersion = MutableStateFlow(0)
    val parcelOverlayVersion: StateFlow<Int> = _parcelOverlayVersion
    internal val _parcelOverlaySnapshot = MutableStateFlow(ParcelOverlaySnapshot.EMPTY)
    val parcelOverlaySnapshot: StateFlow<ParcelOverlaySnapshot> = _parcelOverlaySnapshot

    internal fun clearParcelOverlayState() = mediaVoiceHandler.clearParcelOverlayState()
    internal val _offers = MutableStateFlow<List<PendingOffer>>(emptyList())
    val offers: StateFlow<List<PendingOffer>> = _offers
    internal val _resolvedLures = MutableStateFlow<List<ResolvedLure>>(emptyList())

    /** Bounded session-scoped history of accepted and declined teleport lures for IM transcripts. */
    val resolvedLures: StateFlow<List<ResolvedLure>> = _resolvedLures

    internal fun recordResolvedLure(lure: PendingOffer.Lure, status: LureResponseStatus) {
        val entry = ResolvedLure(
            lure = lure,
            status = status,
            resolvedAtMs = clock(),
        )
        _resolvedLures.update { existing ->
            val updated = existing.filterNot { it.id == lure.id } + entry
            if (updated.size > MAX_RESOLVED_LURES) {
                updated.takeLast(MAX_RESOLVED_LURES)
            } else {
                updated
            }
        }
    }
    internal val _dialogs = MutableStateFlow<List<ScriptDialog>>(emptyList())

    /** Script dialogs (llDialog / llTextBox) waiting for an answer, oldest first; the UI shows the first. Unanswered ones past the cap drop off the front, as in React-Linkpoint's queue. */
    val dialogs: StateFlow<List<ScriptDialog>> = _dialogs

    internal val dialogHistoryBuffer = ScriptDialogHistoryBuffer()
    internal val _dialogHistory = MutableStateFlow<List<ScriptDialogHistoryEntry>>(emptyList())

    /** Bounded per-session history of answered, replied, dismissed, and superseded script dialogs, newest first. */
    val dialogHistory: StateFlow<List<ScriptDialogHistoryEntry>> = _dialogHistory

    internal val scriptDialogMacroEngine = ScriptDialogMacroEngine(clock = { clock() })
    internal val _scriptDialogRecording = MutableStateFlow<ScriptDialogRecordingState>(ScriptDialogRecordingState.Idle)

    /** Live state of the script dialog macro recorder. */
    val scriptDialogRecording: StateFlow<ScriptDialogRecordingState> = _scriptDialogRecording

    internal val _scriptDialogMacroReplay = MutableStateFlow<ScriptDialogMacroReplayState>(ScriptDialogMacroReplayState.Idle)

    /** Live state of the sequential script dialog macro replay controller. */
    val scriptDialogMacroReplay: StateFlow<ScriptDialogMacroReplayState> = _scriptDialogMacroReplay

    internal val scriptDialogMacroTimeoutLock = Any()
    internal var scriptDialogMacroTimeoutJob: Job? = null

    internal fun recordDialogHistory(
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

    internal fun cancelScriptDialogMacroTimeout() {
        synchronized(scriptDialogMacroTimeoutLock) {
            scriptDialogMacroTimeoutJob?.cancel()
            scriptDialogMacroTimeoutJob = null
        }
    }

    internal fun clearDialogHistoryAndMacros(fromDisconnect: Boolean = false) {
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

    internal fun handleScriptDialogMacroIncoming(dialog: ScriptDialog) {
        val isConnected = _state.value == ConnectionState.CONNECTED && circuit != null
        val muted = isMuted(dialog.objectId, dialog.objectName) || isMuted(dialog.ownerId, dialog.ownerName)
        val dispatch = scriptDialogMacroEngine.onIncomingDialog(
            dialog = dialog,
            isConnected = isConnected,
            isMuted = muted,
        )
        executeScriptDialogMacroDispatch(dispatch)
    }

    internal fun executeScriptDialogMacroDispatch(dispatch: ScriptDialogMacroEngine.ReplayDispatch) {
        when (dispatch) {
            ScriptDialogMacroEngine.ReplayDispatch.None -> Unit

            is ScriptDialogMacroEngine.ReplayDispatch.Halted -> {
                cancelScriptDialogMacroTimeout()
                _scriptDialogMacroReplay.value = dispatch.state
            }

            is ScriptDialogMacroEngine.ReplayDispatch.SendButton -> {
                cancelScriptDialogMacroTimeout()
                val sent = runCatching {
                    mapLandmarkHandler.answerDialog(dispatch.dialog, dispatch.wireIndex, recordInMacro = false)
                }.getOrDefault(false)
                val next = scriptDialogMacroEngine.onStepDispatched(dispatch.stepIndex, sent)
                _scriptDialogMacroReplay.value = next
                scheduleScriptDialogMacroTimeoutIfWaiting(next)
            }

            is ScriptDialogMacroEngine.ReplayDispatch.SendText -> {
                cancelScriptDialogMacroTimeout()
                val sent = runCatching {
                    mapLandmarkHandler.answerDialogText(dispatch.dialog, dispatch.text, recordInMacro = false)
                }.getOrDefault(false)
                val next = scriptDialogMacroEngine.onStepDispatched(dispatch.stepIndex, sent)
                _scriptDialogMacroReplay.value = next
                scheduleScriptDialogMacroTimeoutIfWaiting(next)
            }
        }
    }

    private fun scheduleScriptDialogMacroTimeoutIfWaiting(state: ScriptDialogMacroReplayState) {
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
    internal val _scriptPermissions = MutableStateFlow<List<ScriptPermissionPrompt>>(emptyList())

    /** Pending LSL llRequestPermissions prompts (ScriptQuestion Low 188). */
    val scriptPermissions: StateFlow<List<ScriptPermissionPrompt>> = _scriptPermissions
    internal val scriptDebugStore = ScriptDebugStore()
    internal val _scriptDebugState = MutableStateFlow(ScriptDebugState())

    /** Bounded session-scoped LSL runtime errors and `DEBUG_CHANNEL` (`chatType == 6`) messages. */
    val scriptDebugState: StateFlow<ScriptDebugState> = _scriptDebugState

    internal val overheadChatBuffer = OverheadChatBuffer()

    fun activeOverheadChatUtterances(
        nowMs: Long = clock(),
        maxAgeMs: Long = OverheadChatBuffer.DEFAULT_FADE_DURATION_MS,
        includeObjects: Boolean = false,
    ): Map<UUID, List<OverheadChatUtterance>> = mediaVoiceHandler.activeOverheadChatUtterances(nowMs, maxAgeMs, includeObjects)

    /** Marks all script debug entries (or entries for [objectId]) as read. */
    fun markScriptDebugRead(objectId: UUID? = null) {
        _scriptDebugState.value = scriptDebugStore.markRead(objectId)
    }

    /** Clears all script debug entries for [objectId]. */
    fun clearScriptDebugObject(objectId: UUID) {
        _scriptDebugState.value = scriptDebugStore.clearObject(objectId)
    }

    /** Clears all script debug entries across the current session. */
    fun clearAllScriptDebug() {
        _scriptDebugState.value = scriptDebugStore.clearAll()
    }

    internal val regionDebugConsoleStore = RegionDebugConsoleStore()
    internal val _regionDebugConsoleState = MutableStateFlow(RegionDebugConsoleState())

    /** Bounded, region-scoped transcript and command history for the Region Debug Console (`SimConsoleAsync` / `SimConsole`). */
    val regionDebugConsoleState: StateFlow<RegionDebugConsoleState> = _regionDebugConsoleState

    /** Returns the active simulator console capability advertised by the current region. */
    fun activeSimConsoleCapability(): RegionDebugConsoleCapability = activeSimConsoleCapabilityInternal()

    /** True when the current region advertises `SimConsoleAsync` or legacy `SimConsole`. */
    fun hasSimConsoleCapability(): Boolean = activeSimConsoleCapability() != RegionDebugConsoleCapability.NONE

    /** Sends a simulator console command via `SimConsoleAsync` (falling back to synchronous `SimConsole`). */
    suspend fun sendRegionDebugConsoleCommand(command: String): Boolean = sendRegionDebugConsoleCommandInternal(command)

    /** Clears the Region Debug Console transcript while preserving command history and region context. */
    fun clearRegionDebugConsole() {
        _regionDebugConsoleState.value = regionDebugConsoleStore.clearTranscript()
    }
    internal val _experiencePermissions = MutableStateFlow<List<ExperiencePermissionPrompt>>(emptyList())

    /** Pending Second Life Experience permission requests (UDP `ScriptQuestion` with `Experience.ExperienceID`). */
    val experiencePermissions: StateFlow<List<ExperiencePermissionPrompt>> = _experiencePermissions
    internal val _agentExperiences = MutableStateFlow(AgentExperiencesState())

    /**
     * Resident's allowed and blocked Second Life Experiences, synced lazily via `AgentExperiences`
     * and enriched through the shared session-scoped `GetExperienceInfo` metadata cache.
     */
    val agentExperiences: StateFlow<AgentExperiencesState> = _agentExperiences
    internal val _parcelExperiences = MutableStateFlow(ParcelExperiencesState())

    /**
     * Parcel-level Allowed and Blocked Second Life Experiences, synced via
     * `ParcelAccessListRequest`/`Reply` (`AL_ALLOW_EXPERIENCE` / `AL_BLOCK_EXPERIENCE`) and
     * enriched through the shared session-scoped `GetExperienceInfo` metadata cache.
     */
    val parcelExperiences: StateFlow<ParcelExperiencesState> = _parcelExperiences
    internal val _regionExperiences = MutableStateFlow(RegionExperiencesState())

    /**
     * Region/estate-level Key (`trusted`), Allowed, and Blocked Second Life Experiences,
     * synced via the `RegionExperiences` capability and enriched through the shared
     * session-scoped `GetExperienceInfo` metadata cache.
     */
    val regionExperiences: StateFlow<RegionExperiencesState> = _regionExperiences
    internal val experienceSummariesLock = Any()
    internal val experienceSummaryCache = SynchronizedLruMap<UUID, ExperienceSummary>(tierDefaults.experienceSummaryCacheCap)
    internal val experienceFetchInFlight = java.util.concurrent.ConcurrentHashMap.newKeySet<UUID>()
    internal val agentExperiencesMutex = kotlinx.coroutines.sync.Mutex()
    internal val regionExperiencesMutex = kotlinx.coroutines.sync.Mutex()
    internal val scriptControlsLock = Any()
    internal val scriptControlTracker = ScriptControlTracker()
    internal val _scriptControls = MutableStateFlow(ScriptControlState.NONE)

    /** Active script-captured avatar controls from simulator `ScriptControlChange` (Low 189). */
    val scriptControls: StateFlow<ScriptControlState> = _scriptControls

    /** Coordinates Avatar Health recovery actions (stop animations, revoke permissions, refresh attachments, rebake). */
    val avatarHealthCoordinator: AvatarHealthCoordinator by lazy {
        AvatarHealthCoordinator(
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
            logSystem = ::system,
            followCamObjectIdsProvider = ::activeFollowCamObjectIds,
            clearFollowCam = ::clearFollowCamState,
        )
    }
    internal val _meanCollisions = MutableStateFlow<List<MeanCollisionEvent>>(emptyList())

    /** Recent simulator `MeanCollisionAlert` (Low 136) bump/push/object collision events, bounded by [MAX_MEAN_COLLISIONS]. */
    val meanCollisions: StateFlow<List<MeanCollisionEvent>> = _meanCollisions
    internal val meanCollisionCooldowns = java.util.concurrent.ConcurrentHashMap<Pair<UUID, Int>, Long>()

    internal val notificationsLock = Any()

    @Volatile
    internal var notificationsAgentId: UUID? = null
    internal val _notifications = MutableStateFlow<List<NotificationRecord>>(emptyList())

    /** Unified persistent Notification Center feed (alerts, links, offers, dialogs, script permissions), newest first. */
    val notifications: StateFlow<List<NotificationRecord>> = _notifications
    internal val _liveNotifications = MutableSharedFlow<NotificationRecord>(extraBufferCapacity = 64)

    /** Live event stream of newly arrived simulator alerts and scripted web links (never replayed from stored history). */
    val liveNotifications: SharedFlow<NotificationRecord> = _liveNotifications.asSharedFlow()

    /** Count of unread notifications in [notifications], always atomically consistent with [notifications]. */
    @OptIn(ExperimentalForInheritanceCoroutinesApi::class)
    val unreadNotificationCount: StateFlow<Int> = object : StateFlow<Int> {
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

    @Volatile
    internal var manualDoNotDisturb: Boolean = false
    internal val _doNotDisturb = MutableStateFlow(false)

    /** Aurora-style Do Not Disturb mode: suppresses non-caution popup banners while still queuing into the Notification Center. */
    val doNotDisturb: StateFlow<Boolean> = _doNotDisturb

    internal fun syncEffectiveDoNotDisturb() {
        _doNotDisturb.value = manualDoNotDisturb || _presenceConfig.value.status == PresenceStatus.BUSY
    }
    internal val _typingPeers = MutableStateFlow<Set<UUID>>(emptySet())

    /** Resident UUIDs currently typing in 1-to-1 IM (`ImDialog.TYPING_START` / `TYPING_STOP`). */
    val typingPeers: StateFlow<Set<UUID>> = _typingPeers
    internal val typingPeerTracker = TypingPeerTracker()

    internal val _localTypingPeers = MutableStateFlow<Map<UUID, String>>(emptyMap())

    /**
     * Nearby residents currently typing in local chat (`ChatType.START_TYPING` / `STOP_TYPING`),
     * keyed by resident UUID with their display name.
     */
    val localTypingPeers: StateFlow<Map<UUID, String>> = _localTypingPeers
    internal val localTypingPeerTracker = TypingPeerTracker()
    internal val localTypingLock = Any()

    internal fun noteTypingPeer(from: UUID, typing: Boolean) = mediaVoiceHandler.noteTypingPeer(from, typing)
    internal fun noteLocalTypingPeer(from: UUID, fromName: String, typing: Boolean) = mediaVoiceHandler.noteLocalTypingPeer(from, fromName, typing)
    internal fun clearLocalTypingPeers() = mediaVoiceHandler.clearLocalTypingPeers()
    internal fun clearTypingPeers() = mediaVoiceHandler.clearTypingPeers()
    internal val outgoingTypingLock = Any()
    internal var localTypingIndicatorSent = false

    @Volatile
    internal var agentStateFlags: Int = 0
    internal var activeTypingAnimationId: UUID? = null
    internal val outgoingImTypingPeers = mutableSetOf<UUID>()

    internal fun updateTypingAgentStateLocked(typing: Boolean) {
        agentStateFlags = if (typing) {
            agentStateFlags or AgentState.TYPING
        } else {
            agentStateFlags and AgentState.TYPING.inv()
        }
    }

    @Volatile
    internal var typingSettingsBacking: OutgoingTypingSettings = initialTypingSettings

    /** Current outgoing typing animation and indicator preferences (all enabled by default). */
    val typingSettings: OutgoingTypingSettings
        get() = typingSettingsBacking

    fun updateTypingSettings(
        playTypingAnimation: Boolean = typingSettingsBacking.playTypingAnimation,
        sendLocalTypingIndicators: Boolean = typingSettingsBacking.sendLocalTypingIndicators,
        sendImTypingIndicators: Boolean = typingSettingsBacking.sendImTypingIndicators,
    ) = mediaVoiceHandler.updateTypingSettings(playTypingAnimation, sendLocalTypingIndicators, sendImTypingIndicators)
    fun updateTypingSettings(settings: OutgoingTypingSettings) = mediaVoiceHandler.updateTypingSettings(settings)

    /**
     * Optional override provider returning a custom client AO typing animation UUID when the
     * client AO is enabled and has a `TYPING` slot configured; returns `null` to use the
     * built-in `ANIM_AGENT_TYPE` animation.
     */
    @Volatile var typingAnimationOverrideProvider: (() -> UUID?)? = null

    /**
     * Shared [AnimFetcher] provided by the host (e.g. `ViewerHost.animations`) so the session's
     * one-shot animation lifecycle coordinator resolves clip durations without extra downloads.
     */
    @Volatile var animFetcher: AnimFetcher? = null

    internal val localOneShotAnimationCoordinator = LocalOneShotAnimationCoordinator(
        scope = scope,
        resolveAnim = { animId ->
            val fetcher = animFetcher
            fetcher?.peek(animId) ?: fetcher?.request(animId)?.await()?.getOrNull()
        },
        onStopAnimation = { animId -> sendAnimations(listOf(animId to false)) },
        delayFn = oneShotAnimationDelay,
    )

    internal val _selfAnimationSources = MutableStateFlow<List<UUID>>(emptyList())

    /** Non-null object UUIDs currently reported in `AvatarAnimation.animationSources` for self. */
    val selfAnimationSources: StateFlow<List<UUID>> = _selfAnimationSources

    internal val _selfActiveAnimations = MutableStateFlow<Set<UUID>>(emptySet())

    /** Non-null animation UUIDs currently reported in `AvatarAnimation` for self. */
    val selfActiveAnimations: StateFlow<Set<UUID>> = _selfActiveAnimations

    internal val _simulatorAnimationEpoch = MutableStateFlow(0L)

    /**
     * Monotonically increasing epoch incremented whenever simulator-side avatar animation state
     * may have been reset (same-region teleports, region transitions, or session animation resets).
     */
    val simulatorAnimationEpoch: StateFlow<Long> = _simulatorAnimationEpoch

    internal fun advanceSimulatorAnimationEpoch() {
        _simulatorAnimationEpoch.update { it + 1L }
    }

    internal fun resetOutgoingTypingState() = mediaVoiceHandler.resetOutgoingTypingState()
    internal val _muteList = MutableStateFlow<List<MuteEntry>>(emptyList())

    /** Full grid-synchronised mute / block list entries (residents, objects, groups, legacy by-name). */
    val muteList: StateFlow<List<MuteEntry>> = _muteList
    internal val _mutedIds = MutableStateFlow<Set<UUID>>(emptySet())

    /** Blocked / muted resident and object UUIDs. */
    val mutedIds: StateFlow<Set<UUID>> = _mutedIds

    internal var muteXferTimeoutMs: Long = MUTE_XFER_TIMEOUT_MS
    internal var maxTaskInventoryXferBytes: Int = MAX_TASK_INVENTORY_XFER_BYTES
    internal var maxMuteListXferBytes: Int = MAX_MUTE_LIST_XFER_BYTES

    internal val activeMuteXfers = java.util.concurrent.ConcurrentHashMap<Long, PendingMuteXfer>()
    internal val inFlightLibraryItemCopies = java.util.concurrent.ConcurrentHashMap.newKeySet<UUID>()
    internal val inFlightLibraryFolderCopies = java.util.concurrent.ConcurrentHashMap.newKeySet<UUID>()
    internal val inFlightLinkTargetFetches = java.util.concurrent.ConcurrentHashMap.newKeySet<UUID>()
    internal val wearingLinkResolver = WearingLinkResolver(
        confirmedMissingItemIds = { confirmedMissingInventoryItemIds },
    )
    internal val outfitMutationMutex = kotlinx.coroutines.sync.Mutex()
    internal val outfitMutationStateLock = Any()
    internal var outfitMutationGeneration = 0L
    internal val _activeOutfitOperationFolderId = MutableStateFlow<UUID?>(null)
    internal val _isOutfitMutationBusy = MutableStateFlow(false)

    /** Folder ID of the currently executing outfit wear/remove operation, or `null` when idle. */
    val activeOutfitOperationFolderId: StateFlow<UUID?> = _activeOutfitOperationFolderId

    /**
     * `true` while any serialized outfit mutation (outfit wear/remove, save, update-in-place,
     * RLVa shared folder attach/detach, or bulk wear/detach) holds [outfitMutationMutex].
     */
    val isOutfitMutationBusy: StateFlow<Boolean> = _isOutfitMutationBusy

    internal suspend fun <T> withOutfitMutationLock(
        folderId: UUID? = null,
        block: suspend () -> T,
    ): T = mediaVoiceHandler.withOutfitMutationLock(folderId, block)

    /**
     * True when wearing [item] only needs its unloaded link target prefetched:
     * the fetch runs in the background and the actual mutation already
     * serializes behind [outfitMutationMutex] on completion, so such a wear
     * can queue quietly behind an in-progress outfit operation instead of
     * failing with the busy error. Resolved items mutate immediately and
     * keep failing fast while the guard is held.
     */
    internal fun canQueueWearLinkTargetPrefetch(item: InventoryItem): Boolean = hasItemFetchCapability() && needsLinkTargetFetch(item)

    /** Attach counterpart of [canQueueWearLinkTargetPrefetch]. */
    internal fun canQueueAttachLinkTargetPrefetch(item: InventoryItem): Boolean = hasItemFetchCapability() &&
        wearingLinkResolver.resolve(item, _inventory.value) is WearingLinkResolution.NeedsFetch

    internal fun outfitMutationBusyResult(): OutfitActionResult.Failed? = mediaVoiceHandler.outfitMutationBusyResult()
    internal val nextXferId = AtomicLong(0x4D555445_00000001L)

    internal fun activeMuteXferCount(): Int = activeMuteXfers.size

    internal fun clearMuteXfers() = mediaVoiceHandler.clearMuteXfers()

    @Volatile internal var muteListSyncedFromServer = false
    internal val _alwaysRun = MutableStateFlow(false)
    val alwaysRun: StateFlow<Boolean> = _alwaysRun

    @Volatile internal var transientRunActive = false

    @Volatile internal var lastSentAlwaysRun = false
    internal val _isSeated = MutableStateFlow(false)
    val isSeated: StateFlow<Boolean> = _isSeated
    internal val _isGroundSitting = MutableStateFlow(false)

    /** True when the avatar is sitting on the ground (unparented with a ground-sit animation or pending ground sit). */
    val isGroundSitting: StateFlow<Boolean> = _isGroundSitting
    internal val _sitCamera = MutableStateFlow<SitCameraConfig?>(null)

    /** Active sit camera offsets and mouselook flag from the latest approved `AvatarSitResponse`, or null when standing. */
    val sitCamera: StateFlow<SitCameraConfig?> = _sitCamera
    internal val followCamLock = Any()
    internal val followCamStack = FollowCamSourceStack()
    internal val _followCam = MutableStateFlow<FollowCamParams?>(null)

    /** Active scripted follow-camera parameter snapshot from `SetFollowCamProperties`, or null when inactive. */
    val followCam: StateFlow<FollowCamParams?> = _followCam
    internal val _cameraConstraintPlane = MutableStateFlow<Vec4?>(null)

    /** Active simulator camera collide plane `(nx, ny, nz, d)` from `CameraConstraint`, or null when unconstrained. */
    val cameraConstraintPlane: StateFlow<Vec4?> = _cameraConstraintPlane
    internal val _isFlying = MutableStateFlow(false)

    /** Authoritative avatar flight state reconciled with simulator `AvatarAnimation` packets. */
    val isFlying: StateFlow<Boolean> = _isFlying
    internal val _parcelAllowsFly = MutableStateFlow(true)

    /** Advisory flag from the current parcel's `ParcelFlags.ALLOW_FLY` bit (`true` when unknown or allowed). */
    val parcelAllowsFly: StateFlow<Boolean> = _parcelAllowsFly
    internal val _locomotion = MutableStateFlow(AoLocomotionState())

    /** Live avatar locomotion snapshot (Walk/Run/Fly/Hover/Sit/Crouch/Turn) used by the client-side AO. */
    val locomotion: StateFlow<AoLocomotionState> = _locomotion
    internal val _presenceConfig = MutableStateFlow(PresenceConfig())

    /** Resident presence state (`ONLINE` / `AWAY` / `BUSY`) and customizable auto-response settings. */
    val presenceConfig: StateFlow<PresenceConfig> = _presenceConfig
    internal val presenceAutoReplyPolicy = PresenceAutoReplyPolicy()
    internal val presenceInactivityLock = Any()
    internal val presenceInactivityTracker = PresenceInactivityTracker(initialActivityMs = monotonicClock())
    internal var presenceInactivityJob: Job? = null
    internal val presenceInactivityWake = Channel<Unit>(Channel.CONFLATED)
    internal val _presenceInactivityMonitorWakeCount = MutableStateFlow(0L)
    internal val presenceInactivityMonitorWakeCount: StateFlow<Long> = _presenceInactivityMonitorWakeCount
    internal val _autoAwayActive = MutableStateFlow(false)

    /** True when the current [PresenceStatus.AWAY] state was entered automatically due to inactivity. */
    val autoAwayActive: StateFlow<Boolean> = _autoAwayActive.asStateFlow()
    internal val _vipFriendIds = MutableStateFlow<Set<UUID>>(emptySet())

    /** Starred/VIP friend UUIDs allowed to break through Do Not Disturb alerts and optionally skip Busy auto-replies. */
    val vipFriendIds: StateFlow<Set<UUID>> = _vipFriendIds.asStateFlow()

    /** Updates the active set of starred/VIP friend UUIDs for presence auto-reply exemptions. */
    fun setVipFriendIds(ids: Set<UUID>) {
        _vipFriendIds.value = ids.toSet()
    }
    internal val _objectProperties = MutableStateFlow<Map<UUID, ObjectPropertiesInfo>>(emptyMap())

    /** Simulator-reported object metadata (`ObjectProperties` / `ObjectPropertiesFamily`), keyed by full UUID. */
    val objectProperties: StateFlow<Map<UUID, ObjectPropertiesInfo>> = _objectProperties
    internal val objectPropertiesBacking = SynchronizedLruMap<UUID, ObjectPropertiesInfo>(tierDefaults.objectPropertiesCacheCap)
    internal val objectOwnersBacking = SynchronizedLruMap<UUID, UUID>(tierDefaults.objectOwnersCacheCap)
    internal val groupOwnedObjectsBacking = SynchronizedLruSet<UUID>(tierDefaults.groupOwnedObjectsCacheCap)
    internal val pendingOwnerNameRequests = java.util.concurrent.ConcurrentHashMap.newKeySet<UUID>()
    internal val pendingGroupNameRequests = java.util.concurrent.ConcurrentHashMap.newKeySet<UUID>()
    internal val objectPropertiesDirty = java.util.concurrent.atomic.AtomicBoolean(false)
    internal val knownNamesDirty = java.util.concurrent.atomic.AtomicBoolean(false)
    internal val avatarNamesDirty = java.util.concurrent.atomic.AtomicBoolean(false)
    internal val objectOwnersDirty = java.util.concurrent.atomic.AtomicBoolean(false)
    internal val groupOwnedObjectsDirty = java.util.concurrent.atomic.AtomicBoolean(false)
    internal val objectMetadataFlushScheduled = java.util.concurrent.atomic.AtomicBoolean(false)
    internal val objectMetadataFlushLock = Any()
    internal var objectMetadataFlushJob: Job? = null
    internal val requestedObjectProps = SynchronizedLruSet<Long>(tierDefaults.requestedObjectPropsCacheCap)

    /** Opt-in RLVa (RestrainedLove Viewer API) engine — disabled by default in Settings. */
    val rlva: RlvaEngine = RlvaEngine(enabled = false)
    internal val _rlvaRestrictions = MutableStateFlow<List<RlvaRestriction>>(emptyList())
    val rlvaRestrictions: StateFlow<List<RlvaRestriction>> = _rlvaRestrictions
    internal val _rlvaVisionSphere = MutableStateFlow(RlvaVisionSphereState.INACTIVE)
    val rlvaVisionSphere: StateFlow<RlvaVisionSphereState> = _rlvaVisionSphere
    internal val _rlvaAuditLog = MutableStateFlow<List<RlvaAuditEntry>>(emptyList())
    val rlvaAuditLog: StateFlow<List<RlvaAuditEntry>> = _rlvaAuditLog

    /** Reactive set of inventory item IDs attached during this session. */
    val wornAttachmentIds: StateFlow<Set<UUID>> = attachmentStateReconciler.wornAttachmentIds

    /**
     * Opt-in Lovense Standard API bridge — disabled by default; when disabled, OwnerSay
     * payloads are ordinary object chat and no local network traffic occurs.
     */
    val lovense: LovenseEngine = LovenseEngine(
        client = LovenseStandardApiClient(http),
        scope = scope,
        clock = clock,
        onEffect = { effect ->
            if (effect is LovenseEffect.ReplyOnChannel) {
                circuit?.send(Messages.chatFromViewer(agentId, sessionId, effect.message, 1, effect.channel))
            }
        },
    )

    /** Reactive Lovense bridge status for Settings/HUD. */
    val lovenseStatus: StateFlow<LovenseStatusSnapshot> = lovense.status

    fun configureLovense(config: LovenseConfig) {
        lovense.updateConfig(config)
    }

    /**
     * Firestorm-compatible LSL Client Bridge controller for Flight Assist (up to 4096m) and
     * anti-push MoveLock over the deterministic negative bridge channel (never channel 0).
     */
    val lslBridge: LslClientBridgeController = LslClientBridgeController(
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

    /** Reactive LSL Client Bridge status for World HUD and Settings. */
    val lslBridgeStatus: StateFlow<LslBridgeStatusSnapshot> = lslBridge.status

    fun configureLslBridge(config: LslBridgeConfig) {
        lslBridge.updateConfig(config)
    }

    fun setLslBridgeFlightAssist(enabled: Boolean) {
        lslBridge.setFlightAssistEnabled(enabled)
    }

    fun setLslBridgeMoveLock(enabled: Boolean) {
        lslBridge.setMoveLockEnabled(enabled)
    }

    fun setLslBridgeMoveLockAutoRelease(enabled: Boolean) {
        lslBridge.setMoveLockAutoRelease(enabled)
    }

    fun reconnectLslBridge(): Boolean = lslBridge.probeBridge()

    fun setRlvaEnabled(enabled: Boolean) = mediaVoiceHandler.setRlvaEnabled(enabled)
    fun setRlvaOwnerVerificationMode(mode: RlvaOwnerVerificationMode) {
        rlva.ownerVerificationMode = mode
    }

    fun setRlvaTrustedOwners(owners: Set<UUID>) {
        rlva.setTrustedOwners(owners)
    }

    fun setRlvaTrustPolicy(policy: RlvaTrustPolicy) {
        rlva.trustPolicy = policy
    }

    fun releaseRlvaObject(objectId: UUID) = mediaVoiceHandler.releaseRlvaObject(objectId)

    fun clearRlvaAuditLog() {
        rlva.clearAuditLog()
        _rlvaAuditLog.value = emptyList()
    }

    fun recordRlvaRejectedOwnerCommand(
        objectId: UUID,
        objectName: String,
        ownerId: UUID,
        rawMessage: String,
        timestampMs: Long = clock(),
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

    fun clearRlvaRestrictions() = mediaVoiceHandler.clearRlvaRestrictions()
    internal fun wornItemIdsSnapshot(): Set<UUID> = mediaVoiceHandler.wornItemIdsSnapshot()
    internal val _activeGestures = MutableStateFlow<List<ActiveGesture>>(emptyList())

    /** Currently active gestures loaded from login or ActivateGestures. */
    val activeGestures: StateFlow<List<ActiveGesture>> = _activeGestures
    internal val _gridSearch = MutableStateFlow(GridSearchState())

    /** Live Second Life / OpenSim Grid Directory search state and results. */
    val gridSearch: StateFlow<GridSearchState> = _gridSearch
    internal val _parcelAllowedList = MutableStateFlow<List<ParcelAccessEntry>>(emptyList())
    val parcelAllowedList: StateFlow<List<ParcelAccessEntry>> = _parcelAllowedList
    internal val _parcelBannedList = MutableStateFlow<List<ParcelAccessEntry>>(emptyList())
    val parcelBannedList: StateFlow<List<ParcelAccessEntry>> = _parcelBannedList
    internal val _parcelObjectOwners = MutableStateFlow<List<ParcelObjectOwner>>(emptyList())
    val parcelObjectOwners: StateFlow<List<ParcelObjectOwner>> = _parcelObjectOwners
    internal val _activeGroupId = MutableStateFlow<UUID?>(null)
    val activeGroupId: StateFlow<UUID?> = _activeGroupId
    internal val groupProfilesLock = Any()
    internal val groupProfilesBacking = SynchronizedLruMap<UUID, GroupProfile>(tierDefaults.groupProfilesCacheCap)
    internal val _groupProfiles = MutableStateFlow<Map<UUID, GroupProfile>>(emptyMap())
    val groupProfiles: StateFlow<Map<UUID, GroupProfile>> = _groupProfiles
    internal val groupTitlesLock = Any()
    internal val groupTitlesBacking = SynchronizedLruMap<UUID, List<GroupTitle>>(tierDefaults.groupTitlesCacheCap)
    internal val _groupTitles = MutableStateFlow<Map<UUID, List<GroupTitle>>>(emptyMap())

    /** Per-group role titles available to the resident (`GroupTitlesReply`, Low 376). */
    val groupTitles: StateFlow<Map<UUID, List<GroupTitle>>> = _groupTitles
    internal val groupRolesBacking = SynchronizedLruMap<UUID, List<GroupRoleData>>(tierDefaults.groupRosterCacheGroupsCap)
    internal val _groupRoles = MutableStateFlow<Map<UUID, List<GroupRoleData>>>(emptyMap())

    /** Per-group role definitions (`GroupRoleDataReply`, Low 372). */
    val groupRoles: StateFlow<Map<UUID, List<GroupRoleData>>> = _groupRoles
    internal val groupMembersBacking = SynchronizedLruMap<UUID, GroupMembersState>(tierDefaults.groupRosterCacheGroupsCap)
    internal val _groupMembers = MutableStateFlow<Map<UUID, GroupMembersState>>(emptyMap())

    /** Per-group incrementally assembled member roster (`GroupMembersReply`, Low 367). */
    val groupMembers: StateFlow<Map<UUID, GroupMembersState>> = _groupMembers

    internal val groupAdmin: GroupAdminController = groupNotecardHandler.createGroupAdmin()

    /** Per-group ban list state fetched from the `GroupBanList` capability. */
    val groupBanLists: StateFlow<Map<UUID, GroupBanListState>> get() = groupAdmin.groupBanLists

    /** Per-group role assignments keyed as `groupId -> (memberId -> setOf(roleId))`. */
    val groupRoleMembers: StateFlow<Map<UUID, Map<UUID, Set<UUID>>>> get() = groupAdmin.groupRoleMembers

    internal val groupLandAccounting: GroupLandAccountingController = GroupLandAccountingController(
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
        onSystemMessage = { msg -> system(msg) },
        onTypedErrorNotice = { reason, msg -> val _ = _notices.tryEmit(ViewerNotice.Error(msg, typedReason = reason)) },
        scope = scope,
        maxCachedGroups = tierDefaults.groupLandAccountingCacheGroupsCap,
    )

    /** Per-group owned parcel list and total land-in-use state (`PlacesReply`, Low 30). */
    val groupParcels: StateFlow<Map<UUID, GroupParcelsState>> get() = groupLandAccounting.groupParcels

    /** Per-group L$ accounting state (planning summary, details, and sales transactions). */
    val groupAccounting: StateFlow<Map<UUID, GroupAccountingState>> get() = groupLandAccounting.groupAccounting

    internal val landHoldingsController: LandHoldingsController = LandHoldingsController(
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

    /** Reactive My Land overview state (personal parcels, tier allowance, and active group contributions). */
    val landHoldings: StateFlow<LandHoldingsState> get() = landHoldingsController.state

    /** Resident land tier allowance totals parsed from `MoneyBalanceReply` (`SquareMetersCredit` / `SquareMetersCommitted`). */
    val landTier: StateFlow<LandTierSummary> get() = landHoldingsController.tier
    internal val groupNoticeSummariesLock = Any()
    internal val groupNoticeSummariesBacking =
        SynchronizedLruMap<UUID, List<GroupNoticeSummary>>(tierDefaults.groupNoticeSummariesCacheCap)
    internal val _groupNoticeSummaries = MutableStateFlow<Map<UUID, List<GroupNoticeSummary>>>(emptyMap())

    /** Per-group archived notice summaries returned by `GroupNoticesListReply` (Low 59). */
    val groupNoticeSummaries: StateFlow<Map<UUID, List<GroupNoticeSummary>>> = _groupNoticeSummaries
    internal val groupNoticeDigestJob = java.util.concurrent.atomic.AtomicReference<Job?>(null)
    internal val _groupNoticeDigestRefresh = MutableStateFlow(GroupNoticeDigestRefreshState())

    /** Progress and completion timestamp for cross-group notice digest refresh. */
    val groupNoticeDigestRefresh: StateFlow<GroupNoticeDigestRefreshState> = _groupNoticeDigestRefresh.asStateFlow()
    internal val _receivedGroupNotices = MutableStateFlow<List<GroupNoticeMessage>>(emptyList())
    val receivedGroupNotices: StateFlow<List<GroupNoticeMessage>> = _receivedGroupNotices
    internal val taskInventoriesBacking = SynchronizedLruMap<UUID, List<TaskInventoryItem>>(tierDefaults.taskInventoryCacheCap)
    internal val _taskInventories = MutableStateFlow<Map<UUID, List<TaskInventoryItem>>>(emptyMap())

    /** Contents of in-world objects (Task Inventory) fetched via `RequestTaskInventory` -> `ReplyTaskInventory` Xfer. */
    val taskInventories: StateFlow<Map<UUID, List<TaskInventoryItem>>> = _taskInventories
    internal val taskInventoryStatesBacking = SynchronizedLruMap<UUID, TaskInventoryLoadState>(tierDefaults.taskInventoryCacheCap)
    internal val _taskInventoryStates = MutableStateFlow<Map<UUID, TaskInventoryLoadState>>(emptyMap())

    /** Typed load state (`Loading`, `Loaded`, `Failed`) for in-world object task inventory transfers, keyed by object UUID. */
    val taskInventoryStates: StateFlow<Map<UUID, TaskInventoryLoadState>> = _taskInventoryStates
    internal val scriptRunningStatesLock = Any()
    internal val scriptRunningStatesBacking =
        SynchronizedLruMap<Pair<UUID, UUID>, ScriptRunStatus>(tierDefaults.scriptRunningStatesCacheCap)
    internal val _scriptRunningStates = MutableStateFlow<Map<Pair<UUID, UUID>, ScriptRunStatus>>(emptyMap())

    /** Runtime state (`ScriptRunningReply`, Low 244) keyed by `(objectId, itemId)`. */
    val scriptRunningStates: StateFlow<Map<Pair<UUID, UUID>, ScriptRunStatus>> = _scriptRunningStates
    internal val _estateCovenant = MutableStateFlow<EstateCovenantInfo?>(null)
    val estateCovenant: StateFlow<EstateCovenantInfo?> = _estateCovenant
    internal val _estateAccess = MutableStateFlow(EstateAccessState())

    /** Reactive estate access lists (`setaccess`, `setmanagers`, `setallowedgroups`, `setbanned`). */
    val estateAccess: StateFlow<EstateAccessState> = _estateAccess.asStateFlow()
    internal val _estateSettings = MutableStateFlow(EstateSettingsState())

    /** Reactive estate-level settings from incoming `estateupdateinfo` replies. */
    val estateSettings: StateFlow<EstateSettingsState> = _estateSettings.asStateFlow()
    internal val _telehubState = MutableStateFlow(TelehubState())

    /** Reactive region Telehub state from incoming `TelehubInfo` (`Low 10`) replies. */
    val telehubState: StateFlow<TelehubState> = _telehubState.asStateFlow()
    internal val _pathfindingState = MutableStateFlow(PathfindingState())

    /** Reactive Pathfinding capability availability, navmesh status, linksets, terrain walkability, and characters. */
    val pathfindingState: StateFlow<PathfindingState> = _pathfindingState.asStateFlow()
    internal val landStatLock = Any()
    internal val landStatEntriesByKey = LinkedHashMap<String, LandStatEntry>()
    internal val _landStatReport = MutableStateFlow(LandStatReportState())

    /** Accumulated estate Top Scripts / Top Colliders report from `LandStatReply` (`Low 422`). */
    val landStatReport: StateFlow<LandStatReportState> = _landStatReport.asStateFlow()
    internal val _mapServerUrl = MutableStateFlow<String?>(null)

    /** Grid-advertised HTTP map tile server base URL from login (`map-server-url`), or null when none. */
    val mapServerUrl: StateFlow<String?> = _mapServerUrl

    @Volatile internal var webProfileCredentials: WebProfileCredentials? = null

    @Volatile internal var webProfileCookie: String? = null
    internal val _hasProfileFeedSupport = MutableStateFlow(false)

    /** True when the active session holds valid HTTPS OpenID web profile credentials for Profile Feed uploads. */
    val hasProfileFeedSupport: StateFlow<Boolean> = _hasProfileFeedSupport.asStateFlow()
    internal val mapBlocksBacking = SynchronizedLruMap<Pair<Int, Int>, MapBlockInfo>(tierDefaults.mapBlocksCacheCap)
    internal val _mapBlocks = MutableStateFlow<Map<Pair<Int, Int>, MapBlockInfo>>(emptyMap())

    /** World map simulator metadata keyed by `(gridX, gridY)` from `MapBlockReply` and current region handshakes. */
    val mapBlocks: StateFlow<Map<Pair<Int, Int>, MapBlockInfo>> = _mapBlocks
    internal val _mapBlocksFetchedAtMs = MutableStateFlow(0L)

    /**
     * Wall-clock time the held [mapBlocks] were last refreshed by a
     * `MapBlockReply`, or 0 when nothing has been fetched this
     * session. Destination health verdicts must decay to unknown
     * once this is stale; never fabricate freshness.
     */
    val mapBlocksFetchedAtMs: StateFlow<Long> = _mapBlocksFetchedAtMs
    internal val _mapBlocksLoading = MutableStateFlow(false)

    /** True while a chunked `MapBlockRequest` batch is awaiting simulator replies. */
    val mapBlocksLoading: StateFlow<Boolean> = _mapBlocksLoading
    internal val mapItemsBacking = SynchronizedLruMap<Long, Map<Int, List<MapItemInfo>>>(tierDefaults.mapItemsCacheCap)
    internal val _mapItems = MutableStateFlow<Map<Long, Map<Int, List<MapItemInfo>>>>(emptyMap())

    /**
     * World map region items from `MapItemReply` (Low 411), keyed by `regionHandle` -> `MapItemType` -> items.
     * Includes agent locations, telehubs, infohubs, events, popular places, and classifieds.
     */
    val mapItems: StateFlow<Map<Long, Map<Int, List<MapItemInfo>>>> = _mapItems
    internal val mapBlocksDirty = java.util.concurrent.atomic.AtomicBoolean(false)
    internal val mapItemsDirty = java.util.concurrent.atomic.AtomicBoolean(false)
    internal val mapStateFlushScheduled = java.util.concurrent.atomic.AtomicBoolean(false)
    internal val mapStateFlushLock = Any()
    internal var mapStateFlushJob: Job? = null
    internal val mapBlockScheduler = MapBlockChunkScheduler(clockMs = { monotonicClock() })
    internal val mapItemLastRequestedMs = ConcurrentHashMap<Pair<Long, Int>, Long>()
    internal val landmarkResolutionInFlight = ConcurrentHashMap.newKeySet<UUID>()
    internal val gestureFetchInFlight = ConcurrentHashMap.newKeySet<UUID>()
    internal val mapLandmarkResolutionJobs = ConcurrentHashMap.newKeySet<Job>()
    internal val gestureFetchJobs = ConcurrentHashMap.newKeySet<Job>()
    internal val _trackedFriendLocation = MutableStateFlow<TrackedFriendLocation?>(null)

    /** Live friend map tracking state from `FindAgent` (Low 256), or null when no friend is tracked. */
    val trackedFriendLocation: StateFlow<TrackedFriendLocation?> = _trackedFriendLocation
    internal val friendLocationsLock = Any()
    internal val friendLocationsBacking = LinkedHashMap<UUID, TrackedFriendLocation>(64, 0.75f, true)
    internal val friendLocationLastQueriedMs = LinkedHashMap<UUID, Long>(64, 0.75f, true)
    internal var lastAutoFindAgentBatchMs: Long = 0L
    internal val _friendLocations = MutableStateFlow<Map<UUID, TrackedFriendLocation>>(emptyMap())

    /** Bounded per-friend live location cache populated by `FindAgent` (Low 256) replies. */
    val friendLocations: StateFlow<Map<UUID, TrackedFriendLocation>> = _friendLocations.asStateFlow()
    internal var maxFriendLocationCacheEntries: Int = MAX_FRIEND_LOCATION_CACHE_ENTRIES
    internal val _terrainVersion = MutableStateFlow(0)

    /** Monotonic terrain version updated whenever `LayerData` heightmap patches arrive or reset. */
    val terrainVersion: StateFlow<Int> = _terrainVersion

    internal var taskInventoryXferTimeoutMs: Long = TASK_INVENTORY_XFER_TIMEOUT_MS
    internal var maxAutoScriptRunningQueries: Int = MAX_AUTO_SCRIPT_RUNNING_QUERIES
    internal var scriptRunningQueryBatchSize: Int = SCRIPT_RUNNING_QUERY_BATCH_SIZE
    internal var scriptRunningQueryBatchDelayMs: Long = SCRIPT_RUNNING_QUERY_BATCH_DELAY_MS

    internal val activeTaskInvXfers = java.util.concurrent.ConcurrentHashMap<Long, PendingTaskInvXfer>()
    internal val scriptRunningQueryJobs = ConcurrentHashMap<UUID, Job>()
    internal val taskInventoryRefreshJobs = ConcurrentHashMap<Long, Job>()
    internal val taskDropFolderRefreshJobs = ConcurrentHashMap<UUID, Job>()

    internal val pendingTerrainDownloads = ConcurrentHashMap<String, PendingTerrainDownload>()
    internal val activeTerrainDownloadXfers = ConcurrentHashMap<Long, ActiveTerrainDownloadXfer>()
    internal val pendingTerrainUploads = ConcurrentHashMap<String, PendingTerrainUpload>()
    internal val activeTerrainUploadXfers = ConcurrentHashMap<Long, ActiveTerrainUploadXfer>()
    internal var terrainRawXferTimeoutMs: Long = DEFAULT_TERRAIN_RAW_XFER_TIMEOUT_MS
    internal var terrainRawRetryIntervalMs: Long = UdpAssetUploader.DEFAULT_XFER_RETRY_INTERVAL_MS
    internal var terrainRawMaxRetries: Int = UdpAssetUploader.DEFAULT_XFER_MAX_RETRIES

    internal fun clearTerrainXfers(reason: String = "Connection closed during terrain RAW transfer.") = mediaVoiceHandler.clearTerrainXfers(reason)
    internal fun activeTaskInventoryXferCount(): Int = activeTaskInvXfers.size

    internal fun activeScriptRunningQueryCountForTest(): Int = scriptRunningQueryJobs.size

    internal fun hasRequestedObjectPropsForTest(localId: Long): Boolean = requestedObjectProps.contains(localId)

    internal fun setRegionForTest(region: RegionInfo) = mediaVoiceHandler.setRegionForTest(region)
    internal fun clearTaskInventoryXfers() = mediaVoiceHandler.clearTaskInventoryXfers()

    @JvmName("scheduleScriptRunningQueries")
    internal fun scheduleScriptRunningQueries(objectId: UUID, items: List<TaskInventoryItem>) = mediaVoiceHandler.scheduleScriptRunningQueries(objectId, items)
    internal fun currentRegionGridKey(): Pair<Int, Int>? = _region.value?.takeIf { it.handle != 0L }?.let { it.gridX to it.gridY }

    internal fun putTaskInventory(taskId: UUID, items: List<TaskInventoryItem>) = mediaVoiceHandler.putTaskInventory(taskId, items)
    internal fun putTaskInventoryState(taskId: UUID, state: TaskInventoryLoadState) = mediaVoiceHandler.putTaskInventoryState(taskId, state)
    internal fun clearTaskInventoryCaches() = mediaVoiceHandler.clearTaskInventoryCaches()
    fun trimNavigationCaches(tier: MemoryTrimTier) = mediaVoiceHandler.trimNavigationCaches(tier)

    @Volatile internal var activeSearchQueryId: UUID? = null
    internal val appearanceSerial = AtomicLong(1L)

    internal val profileWaits = java.util.concurrent.ConcurrentHashMap<UUID, CompletableDeferred<Incoming.AvatarProperties>>()
    internal val payPriceWaits = java.util.concurrent.ConcurrentHashMap<UUID, CompletableDeferred<ObjectPayPrice>>()
    internal val picksWaits = java.util.concurrent.ConcurrentHashMap<UUID, CompletableDeferred<List<AvatarPickSummary>>>()
    internal val pickDetailWaits = java.util.concurrent.ConcurrentHashMap<UUID, CompletableDeferred<AvatarPickDetail>>()
    internal val classifiedsWaits = java.util.concurrent.ConcurrentHashMap<UUID, CompletableDeferred<List<AvatarClassifiedSummary>>>()
    internal val classifiedDetailWaits = java.util.concurrent.ConcurrentHashMap<UUID, CompletableDeferred<AvatarClassifiedDetail>>()
    internal val notesWaits = java.util.concurrent.ConcurrentHashMap<UUID, CompletableDeferred<String>>()
    internal val parcelInfoWaits = java.util.concurrent.ConcurrentHashMap<UUID, CompletableDeferred<ParcelDirectoryInfo>>()
    internal val eventInfoWaits = java.util.concurrent.ConcurrentHashMap<Long, CompletableDeferred<EventDirectoryInfo>>()
    internal val joinGroupWaits = java.util.concurrent.ConcurrentHashMap<UUID, CompletableDeferred<Boolean>>()
    internal val groupProfileWaits = java.util.concurrent.ConcurrentHashMap<UUID, CompletableDeferred<GroupProfile>>()
    internal val ejectGroupWaits = java.util.concurrent.ConcurrentHashMap<UUID, CompletableDeferred<Boolean>>()

    internal val activeTitleRequests = java.util.concurrent.ConcurrentHashMap<UUID, UUID>()
    internal val activeMemberRequests = java.util.concurrent.ConcurrentHashMap<UUID, UUID>()
    internal val memberBuffers = java.util.concurrent.ConcurrentHashMap<UUID, MemberRosterBuffer>()
    internal val dirtyMemberGroups = java.util.concurrent.ConcurrentHashMap<UUID, UUID>()
    internal val memberRosterFlushScheduled = java.util.concurrent.atomic.AtomicBoolean(false)
    internal val memberRosterFlushLock = Any()
    internal val memberRosterPublishLock = Any()
    internal var memberRosterFlushJob: Job? = null
    internal val activeRoleRequests = java.util.concurrent.ConcurrentHashMap<UUID, UUID>()
    internal val roleBuffers = java.util.concurrent.ConcurrentHashMap<UUID, RoleRosterBuffer>()
    internal val dirtyRoleGroups = java.util.concurrent.ConcurrentHashMap<UUID, UUID>()
    internal val roleRosterFlushScheduled = java.util.concurrent.atomic.AtomicBoolean(false)
    internal val roleRosterFlushLock = Any()
    internal val roleRosterPublishLock = Any()
    internal var roleRosterFlushJob: Job? = null

    internal val pendingLinkRequests = java.util.concurrent.ConcurrentHashMap<Long, PendingLinkRequest>()
    internal var udpLinkReplyTimeoutMs: Long = 3_000L
    internal var udpFolderFetchTimeoutMs: Long = 15_000L
    internal var folderFetchCapWaitTimeoutMs: Long = 5_000L
    internal var inventoryHttpFetchMaxAttempts: Int = 3
    internal var inventoryHttpFetchRetryBaseDelayMs: Long = 250L
    internal var rlvaCofSyncTimeoutMs: Long = 1_000L
    internal var rlvaLinkFetchTimeoutMs: Long = 5_000L
    internal var rlvaWearablesSyncTimeoutMs: Long = 3_000L
    internal var udpInventoryCreateTimeoutMs: Long = 1_500L
    internal var udpInventoryUpdateTimeoutMs: Long = 1_500L
    internal var udpInventoryFallbackPollAttempts: Int = 6
    internal var udpInventoryFallbackPollDelayMs: Long = 400L
    internal var udpInventoryFallbackPollMaxDelayMs: Long = 2_400L
    internal var udpInventoryCreateMaxRetries: Int = 1
    internal var inventoryOfferDeliveryTimeoutMs: Long = 3_500L
    internal var logoutTimeoutMs: Long = logoutTimeoutMs
    internal val _environment = MutableStateFlow(RegionEnvironment.FALLBACK)

    /** The region's sky/water settings, or the built-in default until the region answers (W-6). */
    val environment: StateFlow<RegionEnvironment> = _environment

    /** The region/parcel environment from the ExtEnvironment cap (the REGION slot); the effective environment is this unless a fixed one is installed. */
    internal var regionEnvironment: RegionEnvironment = RegionEnvironment.FALLBACK

    /** The viewer-local fixed environment (the LOCAL slot), or null when none is installed. */
    internal var localEnvironment: RegionEnvironment? = null
    internal val _environmentSelection = MutableStateFlow(EnvironmentSelection.REGION)

    /** The selected environment slot (REGION by default; LOCAL while a fixed sky is installed). */
    val environmentSelection: StateFlow<EnvironmentSelection> = _environmentSelection
    internal val _fixedSkyAssetId = MutableStateFlow<UUID?>(null)

    /** The settings asset the installed fixed sky came from, if any — the shell compares it against the known skies for the menu check-marks. */
    val fixedSkyAssetId: StateFlow<UUID?> = _fixedSkyAssetId

    /** Cached EEP Settings asset (`AssetType = 56`) fetcher backed by `ViewerAsset` (`?settings_id=<uuid>`). */
    val settingsAssets: SettingsAssetFetcher = SettingsAssetFetcher(
        http = http,
        scope = scope,
        capability = { _capabilities.value["ViewerAsset"]?.takeIf { it.isNotBlank() } },
        diskCache = assetDiskCache,
    )

    fun setFixedEnvironment(sky: Sky, water: Water, sourceAssetId: UUID? = null) = mediaVoiceHandler.setFixedEnvironment(sky, water, sourceAssetId)
    fun clearFixedEnvironment() = mediaVoiceHandler.clearFixedEnvironment()

    /** The ExtEnvironment cap URL of the current region, or null before caps arrive. */
    internal var environmentBaseUrl: String? = null

    /** One ExtEnvironment fetch per parcel id (plus one region fetch); reset on region change. */
    internal val environmentTracker = ParcelEnvironmentTracker()

    /** In-flight ExtEnvironment fetch; cancelled when a newer request supersedes it. */
    internal var environmentJob: Job? = null

    /** Region generation for ExtEnvironment fetches; a fetch applies only to the region it was requested from. */
    internal var environmentGeneration = 0

    internal fun resetEnvironmentState() = mediaVoiceHandler.resetEnvironmentState()
    internal fun cancelProfileWaits() = mediaVoiceHandler.cancelProfileWaits()
    internal fun drainPresenceInactivityWake() {
        while (presenceInactivityWake.tryReceive().isSuccess) { /* drain stale wakes */ }
    }

    internal fun resetPresenceState() = mediaVoiceHandler.resetPresenceState()

    @JvmName("resetSessionState")
    internal fun resetSessionState() = mediaVoiceHandler.resetSessionState()
    internal fun validateUploaderUrl(uploaderUrl: String) = mediaVoiceHandler.validateUploaderUrl(uploaderUrl)
    internal fun requestEnvironment(parcelLocalId: Int?, envVersion: Int? = null) = mediaVoiceHandler.requestEnvironment(parcelLocalId, envVersion)
    internal fun checkObjectMedia(killed: Set<UUID> = emptySet()) = mediaVoiceHandler.checkObjectMedia(killed)
    internal fun checkWaterPrimMarkers(killed: Set<UUID> = emptySet()) = mediaVoiceHandler.checkWaterPrimMarkers(killed)
    internal val _viewerTime = MutableStateFlow<ViewerTime?>(null)

    /** The simulator's time from the last SimulatorViewerTimeMessage, or null before the first one. */
    val viewerTime: StateFlow<ViewerTime?> = _viewerTime

    internal val _simTelemetry = MutableStateFlow(SimTelemetry())

    /** Live simulator and UDP circuit telemetry, throttled to at most 1 Hz to protect 3D frame pacing. */
    val simTelemetry: StateFlow<SimTelemetry> = _simTelemetry

    @Volatile internal var lastSimTelemetryEmitAtMs: Long = 0L

    internal fun onSimStats(stats: Map<Int, Float>, nowMs: Long = clock()): Boolean = mediaVoiceHandler.onSimStats(stats, nowMs)

    internal val _soundEvents = MutableSharedFlow<app.linkpoint.core.audio.SoundEvent>(extraBufferCapacity = 256, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** Sounds the simulator asks us to play; object sounds that arrive inside object updates are in [scene] instead. */
    val soundEvents: SharedFlow<app.linkpoint.core.audio.SoundEvent> = _soundEvents
    internal val _parcelMedia = MutableStateFlow<ParcelMedia?>(null)

    /** The media (stream, video or page) of the parcel we are on, or null when it has none. */
    val parcelMedia: StateFlow<ParcelMedia?> = _parcelMedia
    internal val _mediaPlayback = MutableStateFlow(MediaPlayback())

    /** Play / pause / seek commands the simulator has sent for that media. */
    val mediaPlayback: StateFlow<MediaPlayback> = _mediaPlayback
    internal val capabilitySeparator = GridCapabilitySeparator()
    internal val _capabilities = MutableStateFlow<Map<String, String>>(emptyMap())
    val capabilities: StateFlow<Map<String, String>> = _capabilities
    internal val _capabilitiesSettled = MutableStateFlow(false)

    /**
     * `true` once the current region's capabilities have settled (either resolved and published
     * with pending group rejoins replayed, reused from existing caps, or skipped for a blank seed).
     * Resets to `false` on [connect], simulator transitions, and [teardown].
     */
    val capabilitiesSettled: StateFlow<Boolean> = _capabilitiesSettled

    internal val _readyGroupSessions = MutableStateFlow<Set<UUID>>(emptySet())

    /**
     * Group session IDs whose startup has completed on the current connection/region (via
     * `ChatSessionRequest` success, `ChatterBoxSessionStartReply` / `ChatterBoxSessionEventReply`,
     * or UDP `SESSION_GROUP_START` fallback). Cleared on disconnect, logout, and region teardown.
     */
    val readyGroupSessions: StateFlow<Set<UUID>> = _readyGroupSessions

    /** Returns `true` if [groupId] has completed session startup on the current circuit. */
    fun isGroupSessionReady(groupId: UUID): Boolean = groupId in _readyGroupSessions.value

    internal val _groupSessionStartSettledCount = MutableStateFlow(0L)

    /**
     * Monotonic count of group-session start attempts whose completion has been fully
     * processed: `ChatSessionRequest` success, failure with UDP fallback, stale-epoch /
     * disconnected discard, or synchronous UDP `SESSION_GROUP_START` fallback. Lets an
     * observer barrier on "the in-flight start attempt finished being handled" before
     * asserting on [readyGroupSessions], instead of racing the completion coroutine.
     */
    val groupSessionStartSettledCount: StateFlow<Long> = _groupSessionStartSettledCount

    init {
        scope.launch(Dispatchers.IO) {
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
    internal val _gridCapabilityProfile = MutableStateFlow(capabilitySeparator.activeProfile())

    /** Per-grid capability URLs, SimulatorFeatures, server limits, and platform-separated feature flags. */
    val gridCapabilityProfile: StateFlow<GridCapabilityProfile> = _gridCapabilityProfile

    fun setActiveGrid(grid: Grid) = mediaVoiceHandler.setActiveGrid(grid)
    internal fun resetVoiceForGrid(newGridKey: String) = mediaVoiceHandler.resetVoiceForGrid(newGridKey)

    /**
     * WebRTC voice (U-10): the gate, the active channel and its participants.
     * The app installs a platform engine on it (`voice.engine`) and calls
     * `voice.joinLocal()` / `voice.leave()`; until an engine is installed,
     * joins fail cleanly. No WebRTC native code lives in this core (U-32).
     */
    val voice: app.linkpoint.core.voice.VoiceController =
        app.linkpoint.core.voice.VoiceController(
            http = http,
            scope = scope,
            capabilities = { _capabilities.value },
            isOnline = { networkMonitor?.isOnline?.value ?: errorRecoveryManager?.isOnline?.value ?: true },
            powerProfile = powerProfile,
        )

    internal val _activeVoiceChannelLabel = MutableStateFlow<String?>(null)

    /** Display label of the active multiagent voice call, or null when on spatial voice or idle. */
    val activeVoiceChannelLabel: StateFlow<String?> = _activeVoiceChannelLabel

    internal val _activeMultiagentCall = MutableStateFlow<app.linkpoint.core.voice.ActiveVoiceCall?>(null)

    /** Active or recently joined multiagent call so the voice sheet can switch between call and Nearby Spatial. */
    val activeMultiagentCall: StateFlow<app.linkpoint.core.voice.ActiveVoiceCall?> = _activeMultiagentCall

    /** Pending incoming group or direct voice call invitation from `ChatterBoxInvitation`. */
    val incomingVoiceCall: StateFlow<app.linkpoint.core.voice.IncomingVoiceCall?>
        get() = voice.incomingCall

    @Volatile
    internal var pendingOutgoingVoiceCall: PendingOutgoingVoiceCall? = null

    data class ChatSessionRequestResult(
        val ok: Boolean,
        val body: Map<String, Any?>? = null,
        val voiceChannelInfo: app.linkpoint.core.voice.VoiceChannelInfo? = null,
        val httpCode: Int? = null,
        val errorDetail: String? = null,
    ) {
        fun toSignalingFailure(): app.linkpoint.core.voice.VoiceFailure.SignalingError = app.linkpoint.core.voice.VoiceFailure.SignalingError(
            httpCode = httpCode,
            detail = errorDetail,
        )
    }

    internal val _voiceProcessingSettings = MutableStateFlow(app.linkpoint.core.voice.VoiceProcessingSettings.DEFAULT)

    /** The voice-processing settings (U-62): echo / AGC / noise-suppression level the engine applies. */
    val voiceProcessingSettings: StateFlow<app.linkpoint.core.voice.VoiceProcessingSettings> get() = _voiceProcessingSettings

    fun updateVoiceProcessingSettings(settings: app.linkpoint.core.voice.VoiceProcessingSettings) = mediaVoiceHandler.updateVoiceProcessingSettings(settings)
    suspend fun startVoiceCallResult(
        sessionId: UUID,
        label: String,
        isGroupCall: Boolean = true,
        targetAgentId: UUID? = null,
    ): app.linkpoint.core.voice.VoiceActionResult = mediaVoiceHandler.startVoiceCallResult(sessionId, label, isGroupCall, targetAgentId)
    suspend fun startVoiceCall(
        sessionId: UUID,
        label: String,
        isGroupCall: Boolean = true,
        targetAgentId: UUID? = null,
    ): Boolean = mediaVoiceHandler.startVoiceCall(sessionId, label, isGroupCall, targetAgentId)
    suspend fun acceptVoiceCallResult(
        call: app.linkpoint.core.voice.IncomingVoiceCall? = voice.incomingCall.value,
    ): app.linkpoint.core.voice.VoiceActionResult = mediaVoiceHandler.acceptVoiceCallResult(call)

    /** Accept a pending incoming voice call invitation and join its multiagent WebRTC channel. */
    suspend fun acceptVoiceCall(
        call: app.linkpoint.core.voice.IncomingVoiceCall? = voice.incomingCall.value,
    ): Boolean = acceptVoiceCallResult(call).isSuccess

    suspend fun declineVoiceCallResult(
        call: app.linkpoint.core.voice.IncomingVoiceCall? = voice.incomingCall.value,
    ): app.linkpoint.core.voice.VoiceActionResult = mediaVoiceHandler.declineVoiceCallResult(call)

    suspend fun switchToSpatialVoiceResult(): app.linkpoint.core.voice.VoiceActionResult = mediaVoiceHandler.switchToSpatialVoiceResult()

    /** Switch to Nearby Spatial voice while keeping any active multiagent call available to switch back to. */
    suspend fun switchToSpatialVoice(): Boolean = switchToSpatialVoiceResult().isSuccess

    suspend fun switchToActiveCallResult(): app.linkpoint.core.voice.VoiceActionResult = mediaVoiceHandler.switchToActiveCallResult()

    /** Switch back to the active/recent multiagent call if one exists. */
    suspend fun switchToActiveCall(): Boolean = switchToActiveCallResult().isSuccess

    suspend fun leaveVoice() = mediaVoiceHandler.leaveVoice()
    suspend fun leaveVoiceResult(): app.linkpoint.core.voice.VoiceActionResult = mediaVoiceHandler.leaveVoiceResult()
    internal suspend fun joinMultiagentCallResult(
        call: app.linkpoint.core.voice.ActiveVoiceCall,
    ): app.linkpoint.core.voice.VoiceActionResult = mediaVoiceHandler.joinMultiagentCallResult(call)
    fun voiceModerationContext(): app.linkpoint.core.voice.VoiceModeration.Context? = mediaVoiceHandler.voiceModerationContext()

    /** Whether the local resident is eligible to moderate nearby spatial voice right now. */
    fun isSpatialVoiceModerator(): Boolean = voiceModerationContext()?.let(app.linkpoint.core.voice.VoiceModeration::isNearbyChatModerator) == true

    /** Last ObjectMedia version fetched per object (full id); the viewer applies a response only when its version is strictly newer. */
    internal val lastFetchedMediaVersion = ConcurrentHashMap<UUID, app.linkpoint.core.scene.MediaVersion>()

    /** In-flight ObjectMedia fetches, by full id, so one object is never fetched twice at once. */
    internal val mediaFetchJobs = ConcurrentHashMap<UUID, Job>()

    /** Failed-fetch cooldown per object, so a dead cap does not retry on every object batch. */
    internal val mediaFetchCooldownUntil = ConcurrentHashMap<UUID, Long>()

    /**
     * Killer Frost water prims (studio-plan/water-prims-format.md): parsed
     * description settings per marked object full id. The renderer reads the
     * face 0 colour/alpha live from the [SimObject] itself, so only the
     * settings are stored here.
     */
    internal val waterPrimTracker = WaterPrimTracker()
    internal val _waterPrims = MutableStateFlow<Map<UUID, WaterPrimSettings>>(emptyMap())
    val waterPrims: StateFlow<Map<UUID, WaterPrimSettings>> = _waterPrims

    /** Playback impls, one per (object full id, face index) with media (design §6, Phase 5 playback). */
    internal val mediaImpls = ConcurrentHashMap<Pair<UUID, Int>, MediaImplState>()

    /** Decoded media frames waiting for the render thread to upload (bounded by count and RGBA byte budget, drop-oldest). */
    internal val mediaFrameQueueLock = Any()
    internal val mediaFrameQueue = ArrayDeque<MediaFrameEvent>()
    internal var mediaFrameQueueBytes: Long = 0L

    internal val mediaFrameQueueBytesUsed: Long
        get() = synchronized(mediaFrameQueueLock) { mediaFrameQueueBytes }

    internal val mediaFrameQueueByteBudget: Long
        get() = effectiveMaxMediaFrameQueueBytes

    internal fun clearMediaFrameQueue() = mediaVoiceHandler.clearMediaFrameQueue()

    /** The playback impl for one media face, or null when that face has no media. */
    fun mediaImplFor(objectId: UUID, faceIndex: Int): MediaImplState? = mediaImpls[objectId to faceIndex]

    /** Snapshot of the playback impls, for the future decoder to poll. */
    fun mediaImplsSnapshot(): List<MediaImplState> = mediaImpls.values.toList()

    fun submitMediaFrame(objectId: UUID, faceIndex: Int, frame: MediaFrame): Boolean = mediaVoiceHandler.submitMediaFrame(objectId, faceIndex, frame)
    fun drainMediaFrames(): List<MediaFrameEvent> = mediaVoiceHandler.drainMediaFrames()
    fun markMediaTextureCreated(objectId: UUID, faceIndex: Int) = mediaVoiceHandler.markMediaTextureCreated(objectId, faceIndex)

    /** Play / pause / stop / seek on one media face (the LLViewerMediaImpl controls, design §6). */
    fun playObjectMedia(objectId: UUID, faceIndex: Int) = updateMediaImpl(objectId, faceIndex, ObjectMediaPlayback::play)
    fun pauseObjectMedia(objectId: UUID, faceIndex: Int) = updateMediaImpl(objectId, faceIndex, ObjectMediaPlayback::pause)
    fun stopObjectMedia(objectId: UUID, faceIndex: Int) = updateMediaImpl(objectId, faceIndex, ObjectMediaPlayback::stop)
    fun seekObjectMedia(objectId: UUID, faceIndex: Int, time: Float) = mediaVoiceHandler.seekObjectMedia(objectId, faceIndex, time)
    fun focusObjectMedia(objectId: UUID, faceIndex: Int) = mediaVoiceHandler.focusObjectMedia(objectId, faceIndex)
    fun mediaActorRelationFor(
        obj: SimObject,
        fullId: UUID? = obj.fullId,
        assumeWornHudOwner: Boolean = false,
    ): Pair<Boolean, Boolean> = mediaVoiceHandler.mediaActorRelationFor(obj, fullId, assumeWornHudOwner)
    fun clearObjectMediaFocus() = mediaVoiceHandler.clearObjectMediaFocus()
    internal fun updateMediaImpl(objectId: UUID, faceIndex: Int, f: (MediaImplState) -> MediaImplState) = mediaVoiceHandler.updateMediaImpl(objectId, faceIndex, f)
    fun navigateObjectMedia(objectId: UUID, faceIndex: Int, url: String, contentType: String? = null) = mediaVoiceHandler.navigateObjectMedia(objectId, faceIndex, url, contentType)
    fun onMediaLocationChanged(objectId: UUID, faceIndex: Int, newUrl: String, isOwner: Boolean, isGroupMember: Boolean): MediaNavigateResult = mediaVoiceHandler.onMediaLocationChanged(objectId, faceIndex, newUrl, isOwner, isGroupMember)

    /** The outcome of a plugin-reported navigation (design §6, Phase 5). */
    sealed interface MediaNavigateResult {
        data object Allowed : MediaNavigateResult
        data class BounceBack(val url: String) : MediaNavigateResult
        data object Failed : MediaNavigateResult
    }

    internal fun startObjectMedia(fullId: UUID, entries: List<MediaEntry?>) = mediaVoiceHandler.startObjectMedia(fullId, entries)
    suspend fun updateObjectMedia(
        localId: Long,
        faceIndices: List<Int>,
        entry: MediaEntry?,
    ): Result<List<MediaEntry?>> = mediaVoiceHandler.updateObjectMedia(localId, faceIndices, entry)

    /** Outbound PBR material writes (design §6, step 7): queued here, flushed to the region's ModifyMaterialParams cap by [flushMaterialUpdates]. */
    internal val materialWriter = MaterialWriter(http, { _capabilities.value["ModifyMaterialParams"] })

    /**
     * Live material-edit in-flight guard (design §6, Phase 4 shell; the
     * viewer's `mOverrideInProgress`, llmaterialeditor.cpp:3354-3406): while a
     * commit is in flight the editor drops selection updates, and a second
     * commit is refused rather than interleaved.
     */
    @Volatile internal var materialEditInFlight = false

    @Volatile internal var legacyMaterialEditInFlight = false

    /** Queued material updates not yet flushed. */
    val materialUpdatesPending: Int get() = materialWriter.pendingCount

    /** True once 255 updates are pending (the official viewer's MAX_TASK_UPDATES trigger) — the shell should flush. */
    val materialFlushNeeded: Boolean get() = materialWriter.flushNeeded

    /** Objects of the current region, kept up to date from the simulator's object messages. */
    val scene = SceneStore(selfIdProvider = { agentIdBacking })

    /** Session-scoped client-only Local Textures & PBR Materials (Firestorm parity) for zero-L$ prim preview. */
    val localTextures = app.linkpoint.core.image.LocalTextureRegistry.forDeviceTier(
        deviceTier = deviceTier,
        onEvictedFaces = ::restoreLocalTextureFaces,
        externalTextureExists = { id -> studioLocalAssets?.contains(id) == true },
        onEvictedPbrFaces = ::restoreLocalPbrFaces,
        onClearedBomSlots = { scene.notifyAppearanceRevision() },
    )

    val localMeshes = app.linkpoint.core.scene.LocalMeshRegistry.forDeviceTier(deviceTier) { restoreLocalMeshObjects(it) }

    /** Terrain heights of the current region, filled in as LayerData arrives. */
    val heightmap = Heightmap()

    @Volatile internal var login: LoginResult? = null

    @Volatile internal var agentIdBacking: UUID? = null

    @Volatile internal var sessionIdBacking: UUID? = null

    @Volatile internal var secureSessionId: UUID = Messages.NULL_UUID

    internal val teardownDepth = AtomicInteger(0)
    internal val tearingDown: Boolean get() = teardownDepth.get() > 0

    /** True while [teardown] is actively resetting session state before transitioning to [ConnectionState.DISCONNECTED]. */
    val isTearingDown: Boolean get() = teardownDepth.get() > 0

    internal val agentId: UUID get() = checkNotNull(agentIdBacking) { "agentId accessed while disconnected" }
    internal val sessionId: UUID get() = checkNotNull(sessionIdBacking) { "sessionId accessed while disconnected" }
    val currentSessionId: UUID? get() = sessionIdBacking

    internal fun snapshotSessionIdentity(): SessionIdentity? {
        val agent = agentIdBacking ?: return null
        val session = sessionIdBacking ?: return null
        return SessionIdentity(agent, session)
    }

    @Volatile internal var circuit: Circuit? = null

    internal val gestureHandler = ViewerSessionGestureHandler(this)
    internal val materialHandler = ViewerSessionMaterialHandler(this)
    internal val directorySearchHandler = ViewerSessionDirectorySearchHandler(this)
    internal val inventoryFetchHandler = ViewerSessionInventoryFetchHandler(this)
    internal val chatHandler = ViewerSessionChatHandler(this)
    internal val jobsLock = Any()
    internal val jobs = mutableListOf<Job>()
    internal val circuitJobs = mutableListOf<Job>()

    internal fun addSessionJob(job: Job) = inventoryMutationHandler.addSessionJob(job)
    internal fun hasInventoryObjectInCache(objectId: UUID): Boolean = inventoryMutationHandler.hasInventoryObjectInCache(objectId)
    internal fun sendAcceptAndAwaitInventoryDelivery(
        targetFolders: List<UUID>,
        expectedObjectId: UUID? = null,
        sendAccept: () -> Unit,
    ) = inventoryMutationHandler.sendAcceptAndAwaitInventoryDelivery(targetFolders, expectedObjectId, sendAccept)
    internal fun drainSessionJobs(): List<Job> = synchronized(jobsLock) {
        jobs.toList().also { jobs.clear() }
    }

    internal fun addCircuitJob(job: Job) = inventoryMutationHandler.addCircuitJob(job)
    internal fun drainCircuitJobs(): List<Job> = synchronized(jobsLock) {
        circuitJobs.toList().also { circuitJobs.clear() }
    }

    internal fun replaceCircuitJobs(newJobs: List<Job>): List<Job> = inventoryMutationHandler.replaceCircuitJobs(newJobs)
    internal val names = SynchronizedLruMap<UUID, String>(tierDefaults.knownNamesCacheCap)
    internal val requestedNames = SynchronizedLruSet<UUID>(tierDefaults.requestedNamesCacheCap)
    internal val groupNames = SynchronizedLruMap<UUID, String>(tierDefaults.groupNamesCacheCap)
    internal val requestedGroupNames = SynchronizedLruSet<UUID>(tierDefaults.requestedGroupNamesCacheCap)
    internal enum class GroupSessionTransport {
        UDP_FALLBACK,
        CHAT_SESSION_REQUEST_STARTING,
        CHAT_SESSION_REQUEST_READY,
        UDP_FALLBACK_AFTER_CAP_FAILURE,
    }

    internal val startedGroupSessions = java.util.concurrent.ConcurrentHashMap<UUID, GroupSessionTransport>()
    internal val groupSessionEpoch = AtomicLong(0L)
    internal val groupSessionOrder = LinkedHashSet<UUID>()

    internal fun markGroupSessionReady(groupId: UUID) {
        _readyGroupSessions.update { cur -> if (groupId in cur) cur else cur + groupId }
    }

    internal fun unmarkGroupSessionReady(groupId: UUID) {
        _readyGroupSessions.update { cur -> if (groupId in cur) cur - groupId else cur }
    }

    internal fun clearGroupSessionReadiness() = inventoryMutationHandler.clearGroupSessionReadiness()
    internal val reconnectSnapshotLock = Any()

    @Volatile internal var currentGridKey: String = ""

    @Volatile internal var reconnectSnapshot: ReconnectSessionSnapshot? = null

    internal val _reconnectSnapshotActive = MutableStateFlow(false)

    /**
     * True while an involuntary teardown has preserved reconnect continuity state for full
     * auto-reconnect and the replacement session has not yet finished consuming or clearing it.
     */
    val reconnectSnapshotActive: StateFlow<Boolean> = _reconnectSnapshotActive

    @Volatile internal var pendingGroupRejoinIds: List<UUID> = emptyList()

    internal val _reconnectRestoreWatermark = MutableStateFlow(ReconnectRestoreWatermark.EMPTY)

    /**
     * High-water marks and restored notice IDs published right before [connect] emits restored
     * reconnect snapshot flows, cleared on explicit logout, non-matching login, or teardown reset.
     */
    val reconnectRestoreWatermark: StateFlow<ReconnectRestoreWatermark> = _reconnectRestoreWatermark

    internal fun normalizeGridKey(grid: Grid?): String = grid?.key?.trim()?.lowercase()?.ifEmpty { null }
        ?: capabilitySeparator.activeGridKey().trim().lowercase()

    fun clearReconnectSnapshot() = inventoryMutationHandler.clearReconnectSnapshot()
    fun clearVoiceContinuity() = inventoryMutationHandler.clearVoiceContinuity()

    /**
     * Agent ID retained from the last established session while auto-reconnect continuity state
     * is active, or `null` once cleared on logout, kick, or reconnect exhaustion.
     */
    val retainedReconnectAgentId: UUID?
        get() = synchronized(reconnectSnapshotLock) { reconnectSnapshot?.agentId }

    internal fun currentReconnectSnapshotForTesting(): ReconnectSessionSnapshot? = synchronized(reconnectSnapshotLock) { reconnectSnapshot }

    internal suspend fun triggerTransientDisconnectForTesting() {
        teardown(preserveVoiceIntent = true, preserveReconnectState = true)
    }

    @Volatile internal var movementDone: CompletableDeferred<Unit>? = null
    internal var logoutDone: CompletableDeferred<Unit>? = null

    internal val mapSearchLock = Any()

    @Volatile internal var activeRegionSearch: RegionNameSearchWait? = null
    internal var mapReply: CompletableDeferred<List<MapBlockInfo>>? = null

    @Volatile internal var pendingMapNameTarget: String? = null

    @Volatile internal var mapBlockRequestActiveUntilMs: Long = 0L
    internal var coarse: Incoming.CoarseLocations? = null

    @Volatile internal var loginTimestampSecBacking: Long? = null

    @Volatile internal var lastDisconnectWasKickBacking: Boolean = false

    val selfId: UUID? get() = agentIdBacking
    val selfName: String? get() = login?.fullName
    val currentCircuit: Circuit? get() = circuit

    /** Epoch second when the current session logged in, or null when disconnected. */
    val loginTimestampSec: Long? get() = loginTimestampSecBacking

    /** True when the most recent session disconnect was triggered by a simulator `KickUser` packet. */
    val lastDisconnectWasKick: Boolean get() = lastDisconnectWasKickBacking

    suspend fun connect(result: LoginResult, grid: Grid? = null, isAutoReconnect: Boolean = false) = teleportHandler.connect(result, grid, isAutoReconnect)
    internal val switchLock = kotlinx.coroutines.sync.Mutex()

    internal val children = java.util.concurrent.ConcurrentHashMap<String, Child>()
    internal val pendingChildren = java.util.concurrent.ConcurrentHashMap<String, PendingChild>()
    internal val childCircuitCount: Int get() = children.size
    internal val pendingChildCount: Int get() = pendingChildren.size
    internal fun hasChildCircuit(ip: String, port: Int): Boolean = children.containsKey("$ip:$port")

    internal data class PendingInventoryCreation(
        val callbackId: Long,
        val transactionId: UUID,
        val syntheticItemId: UUID,
        val folderId: UUID,
        val deferred: CompletableDeferred<InventoryItem>? = null,
    )
    internal val inventoryCallbackSeq = AtomicLong(1L)
    internal val pendingCreations = java.util.concurrent.CopyOnWriteArrayList<PendingInventoryCreation>()
    internal val pendingInventoryUpdates = java.util.concurrent.CopyOnWriteArrayList<PendingInventoryUpdate>()
    internal val pendingDeRezFolders = java.util.concurrent.ConcurrentHashMap<UUID, PendingDeRez>()
    internal val pendingNoCopyRezzes = java.util.concurrent.ConcurrentHashMap<UUID, PendingNoCopyRez>()

    @Volatile internal var noCopyRezReconcileDelayMs: Long = 2_500L
    internal val inFlightFolderFetches = java.util.concurrent.ConcurrentHashMap<UUID, CompletableDeferred<Unit>>()

    internal fun nextInventoryCallbackId(): Long = teleportHandler.nextInventoryCallbackId()
    internal fun registerPendingCreation(entry: PendingInventoryCreation) = teleportHandler.registerPendingCreation(entry)
    internal fun registerPendingInventoryUpdate(entry: PendingInventoryUpdate) = teleportHandler.registerPendingInventoryUpdate(entry)
    internal fun resolveLiveInventoryDelivery(
        folders: List<InventoryFolder>,
        items: List<InventoryItem>,
        callbackIds: List<Long>,
        transactionId: UUID,
    ) = teleportHandler.resolveLiveInventoryDelivery(folders, items, callbackIds, transactionId)
    internal fun markInventoryFolderStale(vararg folderIds: UUID?) = teleportHandler.markInventoryFolderStale(*folderIds)
    internal fun clearPendingNoCopyRezzes() = teleportHandler.clearPendingNoCopyRezzes()
    internal fun clearPendingNoCopyRezzesForFolders(folderIds: Collection<UUID>, callerJob: Job? = null) = teleportHandler.clearPendingNoCopyRezzesForFolders(folderIds, callerJob)
    internal fun scheduleNoCopyRezReconcile(resolved: InventoryItem) = teleportHandler.scheduleNoCopyRezReconcile(resolved)

    @Volatile internal var arrivedAt = 0L

    /** When the current root region last sent RegionHandshake (destination entered, movement may still settle). */
    @Volatile internal var lastRegionHandshakeAt = 0L

    /**
     * The teleport request we last sent (by name or home), kept for one automatic retry. OpenSim can accept the teleport
     * (TeleportFinish) and then drop our connection into a region that still holds a stale presence of ours; its
     * arrival authorisation is spent, so reconnecting cannot help, but asking for the teleport again works at once.
     */
    @Volatile internal var lastTeleportRequest: Outgoing? = null

    @Volatile internal var teleportRetriesLeft = 0

    @Volatile internal var retriedAt = -STALE_FAILURE_WINDOW_MS

    /** After a re-request: true until OpenSim announces the new attempt (TeleportStart); a failure before that is the old one. */
    @Volatile internal var awaitingRetryStart = false
    internal fun sendTeleportRequest(msg: Outgoing) = teleportHandler.sendTeleportRequest(msg)
    fun startTeleportSession(
        destination: String,
        presentationMode: TeleportPresentationMode = TeleportPresentationMode.BANNER_REMOTE,
    ): TeleportSessionState = teleportHandler.startTeleportSession(destination, presentationMode)
    fun updateTeleportProgress(
        phase: TeleportPhase,
        stepPercent: Int,
        statusText: String,
        regionName: String? = null,
        requireActive: Boolean = false,
    ) = teleportHandler.updateTeleportProgress(phase, stepPercent, statusText, regionName, requireActive)
    fun failTeleportSession(
        reason: String,
        attemptId: Long? = null,
        reasonCode: String? = null,
    ) = teleportHandler.failTeleportSession(reason, attemptId, reasonCode)
    fun completeTeleportSession(regionName: String? = null) = teleportHandler.completeTeleportSession(regionName)
    fun cancelTeleportAutoRetry() = teleportHandler.cancelTeleportAutoRetry()
    internal fun cancelFullRegionAutoRetryState(clearPreservedRequest: Boolean) = teleportHandler.cancelFullRegionAutoRetryState(clearPreservedRequest)
    fun cancelTeleportSession() = teleportHandler.cancelTeleportSession()
    fun retryTeleport() = teleportHandler.retryTeleport()

    /** Set when we have asked for a teleport and not yet arrived or heard that it failed. */
    @Volatile internal var teleportAskedAt = 0L
    internal val teleportInFlight get() = teleportAskedAt != 0L && monotonicClock() - teleportAskedAt < 60_000

    internal fun enableChild(
        ip: String,
        port: Int,
        circuitCode: Int = login!!.circuitCode,
        handle: Long? = null,
        regionSizeX: Float? = null,
        regionSizeY: Float? = null,
    ) = teleportHandler.enableChild(ip, port, circuitCode, handle, regionSizeX, regionSizeY)
    internal fun disableChild(ip: String, port: Int) = teleportHandler.disableChild(ip, port)
    internal fun disableChildByHandle(handle: Long) = teleportHandler.disableChildByHandle(handle)
    internal fun processPendingChildren() = teleportHandler.processPendingChildren()
    internal suspend fun settleChildren(maxWaitMs: Long = 3_000) = teleportHandler.settleChildren(maxWaitMs)
    internal fun closeChildren(skipCloseCircuitFor: Set<Circuit> = emptySet()) = teleportHandler.closeChildren(skipCloseCircuitFor)
    internal suspend fun enterSimulator(
        ip: String,
        port: Int,
        seedCapability: String,
        timeoutMs: Long = handshakeTimeoutMs,
        initialPosition: FloatArray? = null,
        initialLookAt: FloatArray? = null,
        circuitCode: Int = login!!.circuitCode,
        clearFlight: Boolean = true,
        isRegionCrossing: Boolean = !clearFlight,
        startCapabilities: Boolean = true,
        restorePreviousOnCancel: Boolean = false,
        regionSizeX: Float? = null,
        regionSizeY: Float? = null,
    ) = teleportHandler.enterSimulator(ip, port, seedCapability, timeoutMs, initialPosition, initialLookAt, circuitCode, clearFlight, isRegionCrossing, startCapabilities, restorePreviousOnCancel, regionSizeX, regionSizeY)

    /**
     * Rebinds the active root and child UDP [Circuit] sockets in place after a mobile network
     * handover (e.g. Wi-Fi <-> cellular) or transient signal drop without wiping [scene],
     * [heightmap], or [chat]. Re-sends `UseCircuitCode`, `AgentUpdate`, and `StartPingCheck`
     * across active circuits and restarts supervised region capabilities.
     */
    suspend fun rebindActiveTransport(): Boolean = rebindActiveTransportCircuit() != null

    internal suspend fun rebindActiveTransportCircuit(expectedCircuit: Circuit? = null): Circuit? = teleportHandler.rebindActiveTransportCircuit(expectedCircuit)

    /**
     * Handles a mobile network handover (e.g. Wi-Fi <-> cellular or connectivity restore):
     * rebinds UDP sockets in place without re-POSTing a consumed seed capability, probes the
     * simulator briefly, and escalates cleanly to disconnect (so full login auto-reconnect
     * acquires a fresh circuit and seed capability) if the simulator dropped our circuit.
     */
    suspend fun probeOrReconnectAfterHandover() {
        requestTransportRecovery(TransportRecoveryTrigger.HANDOVER)
    }

    /**
     * Submits a transport recovery request to the single-owner [TransportRecoveryCoordinator].
     * Concurrent handover, watchdog, and manual triggers are serialized and coalesced onto a
     * session-owned coroutine worker so cancelling a caller (e.g. a debounced network handover
     * or Doze-exit probe) never strands the session in [ConnectionState.RECONNECTING].
     */
    suspend fun requestTransportRecovery(trigger: TransportRecoveryTrigger) {
        submitTransportRecovery(trigger = trigger, targetCircuit = null)
    }

    internal suspend fun submitTransportRecovery(
        trigger: TransportRecoveryTrigger,
        targetCircuit: Circuit?,
    ) = teleportHandler.submitTransportRecovery(trigger, targetCircuit)
    internal fun isTransportRecoveryRunning(): Boolean = teleportHandler.isTransportRecoveryRunning()
    internal fun forceOrphanedReconnectingForTesting() = teleportHandler.forceOrphanedReconnectingForTesting()

    @Volatile internal var capsJob: Job? = null

    @Volatile internal var voiceRegionEntryJob: Job? = null

    internal fun cancelActiveCapsJob() = teleportHandler.cancelActiveCapsJob()
    internal fun cancelVoiceRegionEntryJob() = teleportHandler.cancelVoiceRegionEntryJob()
    internal fun cancelCapsJobForTesting() {
        cancelActiveCapsJob()
    }

    internal suspend fun cancelRegionCrossingForTesting() {
        regionHandoffCoordinator.cancelInFlightAndJoin()
    }

    @JvmName("startCaps")
    internal fun startCaps(seed: String, preserveEnvironment: Boolean = false, reuseExistingCaps: Boolean = false) = teleportHandler.startCaps(seed, preserveEnvironment, reuseExistingCaps)
    internal fun handleTeleportFailedForTest(reason: String) = onTeleportFailed(reason)

    internal fun onTeleportFailed(reason: String) = teleportHandler.onTeleportFailed(reason)
    internal fun logSuppressedRegionHandoff(
        kind: RegionHandoffKind,
        transport: RegionHandoffTransport,
        reason: RegionHandoffSuppressionReason,
        ip: String,
        port: Int,
    ) = teleportHandler.logSuppressedRegionHandoff(kind, transport, reason, ip, port)
    internal fun handleTeleportFinish(
        ip: String,
        port: Int,
        seed: String,
        code: Int,
        transport: RegionHandoffTransport,
        regionSizeX: Float? = null,
        regionSizeY: Float? = null,
    ) = teleportHandler.handleTeleportFinish(ip, port, seed, code, transport, regionSizeX, regionSizeY)
    internal suspend fun onEvent(e: SimEvent) = teleportHandler.onEvent(e)

    /** Grids send "none/none" for "no type given"; that is the absence of a type, not a type. */
    internal fun mediaType(raw: String) = raw.takeUnless { it.equals("none/none", ignoreCase = true) }.orEmpty()

    internal fun applyMediaCommand(c: Incoming.ParcelMediaCommand) = teleportHandler.applyMediaCommand(c)
    internal fun dispatchMessageForTest(rx: Received) = onMessage(rx, allowMovementRetry = false)

    @JvmName("onMessage")
    internal fun onMessage(rx: Received, allowMovementRetry: Boolean = true) = messageSyncHandler.onMessage(rx, allowMovementRetry)

    /**
     * GenericStreamingMessage dispatch (design §6, step 3a; llviewergenericmessage.cpp
     * L97–111): only method 0x4175 is handled — its LLSD Notation payload applies
     * per-face material overrides into the scene store. Any other method gets a
     * once-only warning, recorded in [unknownStreamingMethods] (core has no log sink,
     * so the set is the record). A malformed 0x4175 payload is dropped and nothing
     * is applied, matching the viewer's malformed handling.
     */
    internal val unknownStreamingMethods = mutableSetOf<Int>()

    /** Unknown GenericStreamingMessage methods seen so far, each recorded once. */
    val unknownStreamingMethodsSeen: Set<Int> get() = unknownStreamingMethods.toSet()

    internal fun offlineImKey(m: Incoming.InstantMessage): String = "${m.fromAgentId}|${m.sessionId}|${m.dialog}|${m.timestamp}|${m.message}"

    internal suspend fun fetchOfflineMsgs(caps: Map<String, String>) = messageSyncHandler.fetchOfflineMsgs(caps)
    internal fun requestOfflineMsgsUdpFallback() = messageSyncHandler.requestOfflineMsgsUdpFallback()
    fun setServerDmSyncEnabled(enabled: Boolean) = messageSyncHandler.setServerDmSyncEnabled(enabled)
    internal fun configureConnectedForServerDmTest(
        agentId: UUID,
        mutedIds: Set<UUID> = emptySet(),
        capabilities: Map<String, String> = emptyMap(),
    ) = messageSyncHandler.configureConnectedForServerDmTest(agentId, mutedIds, capabilities)
    internal fun launchServerDmHistoryHydration(caps: Map<String, String>) = messageSyncHandler.launchServerDmHistoryHydration(caps)
    internal suspend fun fetchInitialServerDmHistory(
        conversationsUrl: String,
        historyUrl: String,
        me: UUID,
    ) = messageSyncHandler.fetchInitialServerDmHistory(conversationsUrl, historyUrl, me)
    fun ensureServerDmThreadLoaded(residentId: UUID) = messageSyncHandler.ensureServerDmThreadLoaded(residentId)
    fun requestOlderServerDmPage(residentId: UUID) = messageSyncHandler.requestOlderServerDmPage(residentId)
    internal fun applyServerDmHistoryPage(me: UUID, page: ServerDmHistoryPage) {
        applyServerDmHistoryPages(me, listOf(page))
    }

    internal fun trimServerDmHistoryToCaps(defaults: DeviceTierDefaults) = messageSyncHandler.trimServerDmHistoryToCaps(defaults)
    internal fun trimServerDmCaches(tier: MemoryTrimTier) = messageSyncHandler.trimServerDmCaches(tier)
    internal fun applyServerDmHistoryPages(me: UUID, pages: List<ServerDmHistoryPage>) = messageSyncHandler.applyServerDmHistoryPages(me, pages)
    internal fun cancelAndClearServerDmHistory() = messageSyncHandler.cancelAndClearServerDmHistory()
    internal fun onInstantMessage(m: Incoming.InstantMessage) = chatHandler.onInstantMessage(m)

    fun sendFriendRequest(toId: UUID, message: String = "Would you like to be my friend?") = messageSyncHandler.sendFriendRequest(toId, message)
    fun offerTeleport(toId: UUID, message: String = "Join me") = messageSyncHandler.offerTeleport(toId, message)
    fun requestTeleport(toId: UUID, message: String = "Could you send me a teleport?") = messageSyncHandler.requestTeleport(toId, message)
    fun removeFriend(friendId: UUID) = messageSyncHandler.removeFriend(friendId)
    fun grantFriendRights(friendId: UUID, rightsMask: Int) = messageSyncHandler.grantFriendRights(friendId, rightsMask)
    fun findFriendOnMap(friendId: UUID) = messageSyncHandler.findFriendOnMap(friendId)

    /** Clear any active friend beacon / tracking state on the world map. */
    fun clearTrackedFriendLocation() {
        _trackedFriendLocation.value = null
    }

    fun requestFriendLocations(candidateIds: Collection<UUID>): Int = messageSyncHandler.requestFriendLocations(candidateIds)
    internal fun clearFriendLocations() = messageSyncHandler.clearFriendLocations()

    fun setHomeHere(): Boolean = messageSyncHandler.setHomeHere()
    fun createLandmarkHere(
        customName: String? = null,
        customDescription: String? = null,
        addToFavorites: Boolean = false,
        targetFolderId: UUID? = null,
    ): UUID? = messageSyncHandler.createLandmarkHere(customName, customDescription, addToFavorites, targetFolderId)
    fun setDisplayNameFormat(format: DisplayNameFormat) = messageSyncHandler.setDisplayNameFormat(format)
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

    internal fun handleUuidNames(m: Incoming.UuidNames) {
        val _ = displayNameCache.seedFromLegacyNames(m.names)
    }

    internal fun applyAvatarNameUpdates(updated: Map<UUID, AvatarName>) = messageSyncHandler.applyAvatarNameUpdates(updated)
    internal fun sendLegacyUuidNameRequest(wanted: List<UUID>) = messageSyncHandler.sendLegacyUuidNameRequest(wanted)
    fun requestNames(wanted: List<UUID>) = messageSyncHandler.requestNames(wanted)
    suspend fun setDisplayName(newDisplayName: String): SetDisplayNameResult = messageSyncHandler.setDisplayName(newDisplayName)
    internal fun requestGroupNames(wanted: List<UUID>) = messageSyncHandler.requestGroupNames(wanted)
    internal fun resolveGroupNameOrNull(groupId: UUID): String? = groupNames[groupId]?.takeIf { it.isNotBlank() && it != "—" }
        ?: _groups.value.firstOrNull { it.id == groupId }?.name?.takeIf { it.isNotBlank() && it != "—" }

    internal fun applyAgentGroupList(list: List<GroupInfo>) = messageSyncHandler.applyAgentGroupList(list)
    internal fun applyGroupNames(updates: Map<UUID, String>) = messageSyncHandler.applyGroupNames(updates)
    internal fun appendGroupChatEntry(
        groupId: UUID,
        fromId: UUID?,
        fromName: String,
        text: String,
        outgoing: Boolean,
        fromLocalSend: Boolean = false,
    ) = messageSyncHandler.appendGroupChatEntry(groupId, fromId, fromName, text, outgoing, fromLocalSend)
    internal fun resolveConferenceParticipantName(residentId: UUID): String = chatHandler.resolveConferenceParticipantName(residentId)

    internal fun handleIncomingConferenceInvitation(
        confSessionId: UUID,
        senderId: UUID?,
        senderName: String,
        sessionName: String?,
        messageText: String,
    ) = messageSyncHandler.handleIncomingConferenceInvitation(confSessionId, senderId, senderName, sessionName, messageText)
    internal fun handleChatterBoxAgentListUpdates(body: Map<String, Any?>) = chatHandler.handleChatterBoxAgentListUpdates(body)

    internal fun trimParticipantsMapToCap(
        participants: LinkedHashMap<UUID, GroupSessionParticipant>,
        maxParticipants: Int,
        protectedSelfId: UUID?,
    ) = messageSyncHandler.trimParticipantsMapToCap(participants, maxParticipants, protectedSelfId)
    internal fun handleChatterBoxForceClose(body: Map<String, Any?>) = chatHandler.handleChatterBoxForceClose(body)

    internal fun appendConferenceChatEntry(
        confSessionId: UUID,
        fromId: UUID?,
        fromName: String,
        text: String,
        outgoing: Boolean,
        fromLocalSend: Boolean = false,
    ) = messageSyncHandler.appendConferenceChatEntry(confSessionId, fromId, fromName, text, outgoing, fromLocalSend)
    internal fun parseChatSessionResponse(bodyBytes: ByteArray): Pair<Map<String, Any?>?, app.linkpoint.core.voice.VoiceChannelInfo?> = chatHandler.parseChatSessionResponse(bodyBytes)

    internal fun parseGroupPowers(raw: Any?): Long = chatHandler.parseGroupPowers(raw)

    internal suspend fun postChatSessionRequest(
        capUrl: String,
        method: String,
        groupSessionId: UUID,
        params: Any? = null,
    ): ChatSessionRequestResult = messageSyncHandler.postChatSessionRequest(capUrl, method, groupSessionId, params)
    fun isLocalGroupModerator(groupId: UUID): Boolean = chatHandler.isLocalGroupModerator(groupId)

    suspend fun setGroupParticipantMute(
        groupId: UUID,
        targetAgentId: UUID,
        muteText: Boolean,
        muteVoice: Boolean,
    ): GroupModerationResult = messageSyncHandler.setGroupParticipantMute(groupId, targetAgentId, muteText, muteVoice)
    suspend fun acceptIncomingVoiceCall(callId: String? = null): Boolean = messageSyncHandler.acceptIncomingVoiceCall(callId)
    fun rejectIncomingVoiceCall(callId: String? = null): Boolean = messageSyncHandler.rejectIncomingVoiceCall(callId)
    // ---- actions ---------------------------------------------------------------------------------

    fun sendChat(text: String, chatType: Int = 1, channel: Int = 0) = messageSyncHandler.sendChat(text, chatType, channel)
    fun setLocalChatTyping(typing: Boolean) = messageSyncHandler.setLocalChatTyping(typing)
    // ---- Gestures (Fetch, Activate, Deactivate, Execute) ---------------------------------------

    internal suspend fun fetchPendingGestureAssets() = gestureHandler.fetchPendingGestureAssets()

    /**
     * Fetch and decode a gesture asset (`AT_GESTURE = 21`) by [assetId] from [assetDiskCache] or
     * the `ViewerAsset` capability (`?gesture_id=<uuid>`). Returns `null` if unavailable or invalid.
     */
    suspend fun fetchGestureAsset(assetId: UUID): GestureAsset? = gestureHandler.fetchGestureAsset(assetId)

    /**
     * Upload a serialized `LLMultiGesture` v2 payload for an agent inventory gesture (`AT_GESTURE = 21`)
     * using Second Life's two-step `UpdateGestureAgentInventory` capability.
     */
    suspend fun saveGestureAsset(
        item: InventoryItem,
        asset: GestureAsset,
    ): UUID? = gestureHandler.saveGestureAsset(item, asset)

    /**
     * Create a new gesture in [folderId] via `CreateInventoryItem` (`assetType = 21`, `invType = 20`),
     * await the server-assigned item, upload [asset] via `UpdateGestureAgentInventory`, and optionally
     * activate it immediately.
     */
    suspend fun createGestureAsync(
        folderId: UUID,
        name: String,
        asset: GestureAsset = GestureAsset(),
        description: String = "",
        activate: Boolean = false,
    ): InventoryItem = gestureHandler.createGestureAsync(folderId, name, asset, description, activate)

    /**
     * Upload a binary LLSD glTF 2.0 PBR material payload for an agent inventory material
     * (`AT_MATERIAL = 57`) using Second Life's two-step `UpdateMaterialAgentInventory` capability,
     * updating [inventory] with the server-returned `new_asset` UUID and invalidating [materialFetcher].
     */
    suspend fun saveMaterialAsset(
        item: InventoryItem,
        material: app.linkpoint.core.scene.GltfMaterial,
        materialFetcher: app.linkpoint.core.scene.MaterialFetcher? = null,
    ): UUID? = materialHandler.saveMaterialAsset(item, material, materialFetcher)

    /**
     * Create a new PBR material in [folderId] via `CreateInventoryItem` (`assetType = 57`,
     * `invType = 26`), await the server-assigned item, and upload [material] via
     * `UpdateMaterialAgentInventory`.
     */
    suspend fun createMaterialAsync(
        folderId: UUID,
        name: String,
        material: app.linkpoint.core.scene.GltfMaterial = app.linkpoint.core.scene.GltfMaterial(),
        description: String = "",
        materialFetcher: app.linkpoint.core.scene.MaterialFetcher? = null,
    ): InventoryItem = materialHandler.createMaterialAsync(folderId, name, material, description, materialFetcher)

    fun activateGesture(item: InventoryItem) = gestureHandler.activateGesture(item)

    /**
     * Activate multiple gestures in batched `ActivateGestures` packets (chunked at 255 entries),
     * skipping trashed or unresolved targets, updating [_activeGestures], loading their assets
     * asynchronously, and optionally syncing non-library items to the Current Outfit Folder when
     * [syncCof] is `true`. Returns the subset of [items] that were activated.
     */
    fun activateGesturesBatch(
        items: Collection<InventoryItem>,
        syncCof: Boolean = true,
    ): List<InventoryItem> = gestureHandler.activateGesturesBatch(items, syncCof = syncCof)

    internal fun cancelGestureFetchJobs() = gestureHandler.cancelGestureFetchJobs()

    fun deactivateGesture(itemId: UUID) = gestureHandler.deactivateGesture(itemId)

    /**
     * Deactivate multiple gestures in batched `DeactivateGestures` packets (chunked at 255 entries),
     * resolving inventory link targets, removing them from [_activeGestures], and optionally
     * removing matching Current Outfit Folder links when [syncCof] is `true`.
     */
    fun deactivateGesturesBatch(
        itemIds: Collection<UUID>,
        syncCof: Boolean = true,
    ) = gestureHandler.deactivateGesturesBatch(itemIds, syncCof = syncCof)

    fun playGesture(gesture: ActiveGesture) = gestureHandler.playGesture(gesture)

    fun playGestureItem(item: InventoryItem) = gestureHandler.playGestureItem(item)

    internal var gestureAnimStartAckTimeoutMs: Long = 1_500L
    internal var gestureAnimWaitTimeoutMs: Long = 15_000L

    internal fun areGesturesEnabled(): Boolean = gesturesEnabled()

    internal fun setActiveGesturesForTest(gestures: List<ActiveGesture>) {
        _activeGestures.value = gestures
    }

    suspend fun executeGestureSteps(
        gesture: ActiveGesture,
        localOnly: Boolean = false,
        onLocalChat: ((String) -> Unit)? = null,
        onLocalSound: ((UUID) -> Unit)? = null,
        onStopLocalPreview: (() -> Unit)? = null,
    ) = gestureHandler.executeGestureSteps(
        gesture = gesture,
        localOnly = localOnly,
        onLocalChat = onLocalChat,
        onLocalSound = onLocalSound,
        onStopLocalPreview = onStopLocalPreview,
    )

    // ---- Grid Directory Search -----------------------------------------------------------------

    internal var gridSearchTimeoutMs: Long = 8_000L

    fun searchDirectory(
        tab: GridSearchTab,
        query: String,
        includeGeneral: Boolean = true,
        includeModerate: Boolean = true,
        includeAdult: Boolean = false,
        placeCategory: Int = GridSearchDirectory.PLACE_CATEGORY_ANY,
        classifiedCategory: Long = GridSearchDirectory.CLASSIFIED_CATEGORY_ANY,
        regionFilter: String = "",
        queryStart: Int = 0,
    ) = directorySearchHandler.searchDirectory(
        tab = tab,
        query = query,
        includeGeneral = includeGeneral,
        includeModerate = includeModerate,
        includeAdult = includeAdult,
        placeCategory = placeCategory,
        classifiedCategory = classifiedCategory,
        regionFilter = regionFilter,
        queryStart = queryStart,
    )

    fun searchDirectory(
        tab: GridSearchTab,
        query: String,
        filter: GridSearchFilter,
        queryStart: Int = filter.queryStart,
        regionFilter: String = "",
    ) = directorySearchHandler.searchDirectory(
        tab = tab,
        query = query,
        filter = filter,
        queryStart = queryStart,
        regionFilter = regionFilter,
    )

    /** Directory people search (resident picker). */
    fun searchPeople(query: String) {
        searchDirectory(GridSearchTab.PEOPLE, query)
    }

    fun clearGridSearch() = directorySearchHandler.clearGridSearch()

    internal fun applyDirReply(m: Incoming) = directorySearchHandler.applyDirReply(m)

    // ---- Land / Parcel Management & Terraform --------------------------------------------------

    fun canManageParcel(parcel: ParcelInfo? = _parcel.value): Boolean = mapLandmarkHandler.canManageParcel(parcel)

    /**
     * Returns true when the current agent is allowed to terraform [parcel] in [region].
     * Blocks edits when [RegionInfo.blockTerraform] is true and permits edits when
     * [canManageParcel] or [ParcelFlags.ALLOW_TERRAFORM] is true.
     */
    fun canTerraformCurrentParcel(
        parcel: ParcelInfo? = _parcel.value,
        region: RegionInfo? = _region.value,
    ): Boolean = mapLandmarkHandler.canTerraformCurrentParcel(parcel, region)

    /**
     * Returns true when the current agent is an estate manager or region owner in [region],
     * matching `VoiceModeration.canManageEstate`.
     */
    fun canManageEstate(region: RegionInfo? = _region.value): Boolean = region?.isEstateManager == true ||
        (region?.simOwner != null && region.simOwner == selfId)

    /**
     * Returns true when the current agent is authorized to freeze, unfreeze, eject, or
     * eject-and-ban residents on [parcel] (parcel owner, estate owner, estate manager,
     * or owning-group member with `GP_LAND_ADMIN`).
     */
    fun canModerateParcelAvatars(
        parcel: ParcelInfo? = _parcel.value,
        region: RegionInfo? = _region.value,
    ): Boolean = profileLandMapHandler.canModerateParcelAvatars(parcel, region)

    fun canSetParcelSale(parcel: ParcelInfo? = _parcel.value): Boolean = mapLandmarkHandler.canSetParcelSale(parcel)
    fun canReleaseParcel(parcel: ParcelInfo? = _parcel.value): Boolean = mapLandmarkHandler.canReleaseParcel(parcel)
    fun canDivideOrJoinParcel(parcel: ParcelInfo? = _parcel.value): Boolean = mapLandmarkHandler.canDivideOrJoinParcel(parcel)
    fun updateParcelProperties(
        name: String,
        description: String,
        musicUrl: String,
        mediaUrl: String,
        parcelFlags: Long,
        salePrice: Int = _parcel.value?.salePrice ?: 0,
        passPrice: Int = _parcel.value?.passPrice ?: 0,
        passHours: Float = _parcel.value?.passHours ?: 0f,
        updateFlags: Long = ParcelUpdateFlags.GENERAL or ParcelUpdateFlags.OPTIONS_FLAGS,
        userLocation: Vec3 = _parcel.value?.userLocation ?: Vec3.ZERO,
        userLookAt: Vec3 = _parcel.value?.userLookAt ?: Vec3(1f, 0f, 0f),
        landingType: Int = _parcel.value?.landingType ?: 0,
        authBuyerId: UUID = _parcel.value?.authBuyerId ?: Messages.NULL_UUID,
        obscureMusic: Boolean = _parcel.value?.obscureMusic ?: false,
        obscureMedia: Boolean = _parcel.value?.obscureMedia ?: false,
        mediaId: UUID = _parcel.value?.media?.mediaId ?: Messages.NULL_UUID,
        mediaAutoScale: Boolean = _parcel.value?.media?.autoScale ?: true,
        mediaType: String = _parcel.value?.media?.type ?: "",
        mediaDescription: String = _parcel.value?.media?.description ?: "",
        mediaWidth: Int = _parcel.value?.media?.width ?: 0,
        mediaHeight: Int = _parcel.value?.media?.height ?: 0,
        mediaLoop: Boolean = _parcel.value?.media?.loop ?: false,
        category: Int = _parcel.value?.category ?: 0,
        snapshotId: UUID = _parcel.value?.snapshotId ?: Messages.NULL_UUID,
        seeAvatars: Boolean = _parcel.value?.seeAvatars ?: true,
    ): Boolean {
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

    fun setParcelForSale(
        forSale: Boolean,
        salePrice: Int,
        authBuyerId: UUID? = null,
    ): Boolean = mapLandmarkHandler.setParcelForSale(forSale, salePrice, authBuyerId)
    fun requestParcelAccessLists() = mapLandmarkHandler.requestParcelAccessLists()
    fun updateParcelAccessList(isBanList: Boolean, entries: List<ParcelAccessEntry>): Boolean = mapLandmarkHandler.updateParcelAccessList(isBanList, entries)
    fun requestParcelExperienceLists() = mapLandmarkHandler.requestParcelExperienceLists()
    fun updateParcelExperienceList(blocked: Boolean, experienceIds: List<UUID>): Boolean = mapLandmarkHandler.updateParcelExperienceList(blocked, experienceIds)
    fun returnParcelObjects(returnType: Long, ownerIds: List<UUID> = emptyList()): Boolean = mapLandmarkHandler.returnParcelObjects(returnType, ownerIds)
    fun requestParcelObjectOwners() = mapLandmarkHandler.requestParcelObjectOwners()
    fun setParcelAutoReturn(minutes: Int): Boolean = mapLandmarkHandler.setParcelAutoReturn(minutes)

    /** Unit forward look direction derived from the avatar's current body yaw. */
    fun currentAvatarLookAt(): Vec3 = Vec3(kotlin.math.cos(bodyYaw), kotlin.math.sin(bodyYaw), 0f)

    fun terraformLand(
        action: TerraformAction,
        brushSize: Int = 1,
        seconds: Float = 0.25f,
        radiusMeters: Float = 4f,
        target: Vec3? = null,
        height: Float? = null,
    ): Boolean = mapLandmarkHandler.terraformLand(
        action = action,
        brushSize = brushSize,
        seconds = seconds,
        radiusMeters = radiusMeters,
        target = target,
        height = height,
    )

    /** Request the simulator to undo the agent's last terrain brush stroke (`UndoLand`, Low 77). */
    fun undoTerraform() = mapLandmarkHandler.undoTerraform()
    // ---- Inventory Folder & Item Management ----------------------------------------------------

    internal val udpInventoryPacketSender = inventoryMutationHandler.createUdpInventoryPacketSender()

    internal fun resolvePendingLinkRequests(m: Incoming.UpdateCreateInventoryItem) = inventoryMutationHandler.resolvePendingLinkRequests(m)
    internal fun applyInventoryFolderVersions(versions: Map<String, Int>) = inventoryMutationHandler.applyInventoryFolderVersions(versions)
    internal val inventoryRepoLock = Any()

    @Volatile internal var cachedInventoryRepo: InventoryRepository? = null

    @Volatile internal var cachedInventoryAisUrl: String? = null

    @Volatile internal var inventoryRepoOverrideForTest: InventoryRepository? = null
    internal val udpInventoryDataSource by lazy {
        UdpInventoryDataSource(packetSender = udpInventoryPacketSender)
    }

    internal fun setInventoryRepositoryForTest(repo: InventoryRepository?) = inventoryMutationHandler.setInventoryRepositoryForTest(repo)
    internal fun inventoryRepository(): InventoryRepository = inventoryMutationHandler.inventoryRepository()
    internal fun resetInventoryRepository() = inventoryMutationHandler.resetInventoryRepository()
    fun setUserProtectedFolderIds(ids: Set<UUID>) = inventoryMutationHandler.setUserProtectedFolderIds(ids)
    internal fun requireNotLibraryFolder(
        folderId: UUID,
        message: String,
        typedReason: SessionNoticeReason = SessionNoticeReason.Generic(message),
    ) = inventoryMutationHandler.requireNotLibraryFolder(folderId, message, typedReason)
    internal fun requireNotTrashFolder(
        folderId: UUID,
        message: String,
        typedReason: SessionNoticeReason = SessionNoticeReason.Generic(message),
    ) = inventoryMutationHandler.requireNotTrashFolder(folderId, message, typedReason)
    internal fun requireNotLibraryItem(item: InventoryItem, message: String, typedReason: SessionNoticeReason) = inventoryMutationHandler.requireNotLibraryItem(item, message, typedReason)
    internal fun requireEditableInventoryItem(
        item: InventoryItem,
        itemLabel: String,
    ): InventoryItem = inventoryMutationHandler.requireEditableInventoryItem(item, itemLabel)
    internal fun requireNotCurrentOutfitFolder(
        folderId: UUID,
        message: String,
        typedReason: SessionNoticeReason = SessionNoticeReason.CannotCreateInCurrentOutfit,
    ) = inventoryMutationHandler.requireNotCurrentOutfitFolder(folderId, message, typedReason)
    fun activeWornItemIds(inv: InventoryState = _inventory.value): Set<UUID> = inventoryMutationHandler.activeWornItemIds(inv)
    fun trashFolderId(): UUID? = _inventory.value.trashFolderId()

    /** Resolve the `Favorites` system folder (`typeDefault == 23`), if present in inventory. */
    fun favoritesFolderId(inv: InventoryState = _inventory.value): UUID? = inv.personalSystemFolderId(FT_FAVORITES)

    /** Resolve the `Landmarks` system folder (`typeDefault == 3`), if present in inventory. */
    fun landmarksFolderId(inv: InventoryState = _inventory.value): UUID? = inv.personalSystemFolderId(FT_LANDMARK)

    /** Resolve the effective landmark asset UUID for [item], following `AT_LINK` targets when loaded. */
    fun resolveLandmarkAssetId(item: InventoryItem): UUID? = _inventory.value.resolveLandmarkItem(item).assetId ?: item.assetId

    suspend fun ensurePlacesFoldersLoaded() = inventoryMutationHandler.ensurePlacesFoldersLoaded()
    fun loadPlacesFolders() = inventoryMutationHandler.loadPlacesFolders()
    suspend fun ensureLandmarkSubfolderLoaded(folderId: UUID): Boolean = inventoryMutationHandler.ensureLandmarkSubfolderLoaded(folderId)
    fun loadLandmarkSubfolder(folderId: UUID) = inventoryMutationHandler.loadLandmarkSubfolder(folderId)
    suspend fun pinLandmarkToFavoritesAsync(itemId: UUID): UUID? = inventoryMutationHandler.pinLandmarkToFavoritesAsync(itemId)
    fun pinLandmarkToFavorites(itemId: UUID) = inventoryMutationHandler.pinLandmarkToFavorites(itemId)
    suspend fun unpinLandmarkFromFavoritesAsync(itemId: UUID): Boolean = inventoryMutationHandler.unpinLandmarkFromFavoritesAsync(itemId)
    fun unpinLandmarkFromFavorites(itemId: UUID) = inventoryMutationHandler.unpinLandmarkFromFavorites(itemId)
    fun defaultFolderForAssetType(assetType: Int): UUID = inventoryMutationHandler.defaultFolderForAssetType(assetType)
    internal fun isProtectedSystemFolder(id: UUID, inv: InventoryState = _inventory.value): Boolean = id == UUID(0, 0) || inv.isSystemProtectedFolder(id)

    suspend fun createInventoryFolderAsync(parentId: UUID, name: String, folderType: Int = -1): UUID = inventoryMutationHandler.createInventoryFolderAsync(parentId, name, folderType)
    fun createInventoryFolder(parentId: UUID, name: String): UUID = inventoryMutationHandler.createInventoryFolder(parentId, name)
    suspend fun renameInventoryFolderAsync(folderId: UUID, newName: String) = inventoryMutationHandler.renameInventoryFolderAsync(folderId, newName)
    fun renameInventoryFolder(folderId: UUID, newName: String) = inventoryMutationHandler.renameInventoryFolder(folderId, newName)

    /** True when the current grid exposes AISv3 (`InventoryAPIv3`) and category thumbnail PATCHes are enabled. */
    val isAisThumbnailSupported: Boolean
        get() {
            val aisUrl = _capabilities.value["InventoryAPIv3"]?.takeIf { it.isNotBlank() }
            return aisUrl != null && inventoryRepository().isCategoryThumbnailSupported
        }

    suspend fun updateInventoryFolderThumbnailAsync(
        folderId: UUID,
        thumbnailId: UUID?,
    ): Boolean = inventoryMutationHandler.updateInventoryFolderThumbnailAsync(folderId, thumbnailId)
    suspend fun updateInventoryItemThumbnailAsync(
        itemId: UUID,
        thumbnailId: UUID?,
    ): Boolean = inventoryMutationHandler.updateInventoryItemThumbnailAsync(itemId, thumbnailId)
    internal fun requireValidInventoryDestination(
        destinationFolderId: UUID,
        movingFolderId: UUID? = null,
        allowTrash: Boolean = false,
    ) = inventoryMutationHandler.requireValidInventoryDestination(destinationFolderId, movingFolderId, allowTrash)
    suspend fun moveInventoryFolderAsync(folderId: UUID, newParentId: UUID) {
        val _ = moveInventoryFolderInternal(folderId, newParentId, allowTrash = false)
    }

    internal suspend fun moveInventoryFolderInternal(
        folderId: UUID,
        newParentId: UUID,
        allowTrash: Boolean,
        reconcileCofLinks: Boolean = true,
    ): Set<UUID> = inventoryMutationHandler.moveInventoryFolderInternal(folderId, newParentId, allowTrash, reconcileCofLinks)
    fun moveInventoryFolder(folderId: UUID, newParentId: UUID) = inventoryMutationHandler.moveInventoryFolder(folderId, newParentId)
    suspend fun trashInventoryFolderAsync(folderId: UUID) = inventoryMutationHandler.trashInventoryFolderAsync(folderId)
    suspend fun removeInventoryFolderAsync(folderId: UUID) {
        val _ = removeInventoryFolderInternal(folderId, reconcileCofLinks = true)
    }

    internal suspend fun removeInventoryFolderInternal(
        folderId: UUID,
        reconcileCofLinks: Boolean,
    ): Set<UUID> = inventoryMutationHandler.removeInventoryFolderInternal(folderId, reconcileCofLinks)
    fun removeInventoryFolder(folderId: UUID) = inventoryMutationHandler.removeInventoryFolder(folderId)
    suspend fun renameInventoryItemAsync(itemId: UUID, newName: String) = inventoryMutationHandler.renameInventoryItemAsync(itemId, newName)
    fun renameInventoryItem(itemId: UUID, newName: String) = inventoryMutationHandler.renameInventoryItem(itemId, newName)
    suspend fun updateInventoryItemPropertiesAsync(
        itemId: UUID,
        update: InventoryItemPropertiesUpdate,
    ): InventoryItem = inventoryMutationHandler.updateInventoryItemPropertiesAsync(itemId, update)
    internal fun requireRlvaCanShare(recipientId: UUID? = null) = inventoryMutationHandler.requireRlvaCanShare(recipientId)
    fun shareInventoryItem(itemId: UUID, recipientId: UUID, recipientName: String = ""): UUID = inventoryMutationHandler.shareInventoryItem(itemId, recipientId, recipientName)
    fun shareInventoryFolder(folderId: UUID, recipientId: UUID, recipientName: String = ""): UUID = inventoryMutationHandler.shareInventoryFolder(folderId, recipientId, recipientName)
    suspend fun shareInventoryFolderAsync(
        folderId: UUID,
        recipientId: UUID,
        recipientName: String = "",
    ): UUID = inventoryMutationHandler.shareInventoryFolderAsync(folderId, recipientId, recipientName)
    suspend fun moveInventoryItemAsync(itemId: UUID, newFolderId: UUID, newName: String = "") {
        moveInventoryItemInternal(itemId, newFolderId, newName, allowTrash = false)
    }

    internal suspend fun moveInventoryItemInternal(
        itemId: UUID,
        newFolderId: UUID,
        newName: String = "",
        allowTrash: Boolean,
    ) = inventoryMutationHandler.moveInventoryItemInternal(itemId, newFolderId, newName, allowTrash)
    fun moveInventoryItem(itemId: UUID, newFolderId: UUID, newName: String = "") = inventoryMutationHandler.moveInventoryItem(itemId, newFolderId, newName)
    suspend fun copyInventoryItemAsync(itemId: UUID, targetFolderId: UUID, newName: String = ""): UUID = inventoryMutationHandler.copyInventoryItemAsync(itemId, targetFolderId, newName)
    fun copyInventoryItem(itemId: UUID, targetFolderId: UUID, newName: String = "") = inventoryMutationHandler.copyInventoryItem(itemId, targetFolderId, newName)

    @JvmName("copyInventoryItemIdsBatchAsync")
    suspend fun copyInventoryItemsBatchAsync(
        itemIds: List<UUID>,
        targetFolderId: UUID,
    ): InventoryCopyBatchResult = inventoryMutationHandler.copyInventoryItemsBatchAsync(itemIds, targetFolderId)
    suspend fun copyInventoryItemsBatchAsync(
        requests: List<InventoryCopyBatchRequest>,
        targetFolderId: UUID,
    ): InventoryCopyBatchResult = inventoryMutationHandler.copyInventoryItemsBatchAsync(requests, targetFolderId)
    suspend fun prefetchUnresolvedCurrentOutfitLinksAsync(): Int = shapeAppearanceHandler.prefetchUnresolvedCurrentOutfitLinksAsync()
    suspend fun remediateCurrentOutfitForHypergridAsync(
        targetGridHost: String,
    ): HypergridSuitcaseRemediationResult = shapeAppearanceHandler.remediateCurrentOutfitForHypergridAsync(targetGridHost)
    suspend fun trashInventoryItemAsync(itemId: UUID) = inventoryMutationHandler.trashInventoryItemAsync(itemId)
    suspend fun replaceInventoryLinksAsync(
        links: List<InventoryItem>,
        replacementTarget: InventoryItem,
        onProgress: (LinkBulkProgress) -> Unit = {},
    ): LinkBulkOperationResult = inventoryMutationHandler.replaceInventoryLinksAsync(links, replacementTarget, onProgress)
    suspend fun deleteInventoryLinksAsync(
        links: List<InventoryItem>,
        onProgress: (LinkBulkProgress) -> Unit = {},
    ): LinkBulkOperationResult = inventoryMutationHandler.deleteInventoryLinksAsync(links, onProgress)
    suspend fun createInventoryLinkAsync(
        itemId: UUID,
        targetFolderId: UUID,
        name: String = "",
    ): UUID = inventoryMutationHandler.createInventoryLinkAsync(itemId, targetFolderId, name)
    suspend fun createInventoryLinkWithMetadataAsync(
        targetId: UUID,
        targetFolderId: UUID,
        invType: Int,
        name: String,
        description: String = "",
        assetType: Int = InventoryLinkScanner.ASSET_LINK,
    ): UUID = inventoryMutationHandler.createInventoryLinkWithMetadataAsync(targetId, targetFolderId, invType, name, description, assetType)
    suspend fun createInventoryLinksBatchAsync(
        requests: List<InventoryLinkBatchRequest>,
        targetFolderId: UUID,
    ): InventoryLinkBatchResult = inventoryMutationHandler.createInventoryLinksBatchAsync(requests, targetFolderId)
    suspend fun restoreFromTrashAsync(itemId: UUID): UUID = inventoryMutationHandler.restoreFromTrashAsync(itemId)
    suspend fun restoreFolderFromTrashAsync(folderId: UUID): UUID = inventoryMutationHandler.restoreFolderFromTrashAsync(folderId)
    suspend fun removeInventoryItemAsync(itemId: UUID) = inventoryMutationHandler.removeInventoryItemAsync(itemId)
    fun removeInventoryItem(itemId: UUID) = inventoryMutationHandler.removeInventoryItem(itemId)
    suspend fun moveInventoryTargetsBulkAsync(
        folderIds: List<UUID>,
        itemIds: List<UUID>,
        destinationFolderId: UUID,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): BulkInventoryResult = inventoryMutationHandler.moveInventoryTargetsBulkAsync(folderIds, itemIds, destinationFolderId, onProgress)
    suspend fun trashInventoryTargetsBulkAsync(
        folderIds: List<UUID>,
        itemIds: List<UUID>,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): BulkInventoryResult = inventoryMutationHandler.trashInventoryTargetsBulkAsync(folderIds, itemIds, onProgress)
    suspend fun wearOrAddItemsBulkAsync(
        items: List<InventoryItem>,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): BulkInventoryResult = inventoryMutationHandler.wearOrAddItemsBulkAsync(items, onProgress)
    suspend fun detachItemsBulkAsync(
        items: List<InventoryItem>,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): BulkInventoryResult = inventoryMutationHandler.detachItemsBulkAsync(items, onProgress)
    suspend fun shareInventoryTargetsBulkAsync(
        folderIds: List<UUID>,
        itemIds: List<UUID>,
        recipientId: UUID,
        recipientName: String = "",
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): BulkInventoryResult = inventoryMutationHandler.shareInventoryTargetsBulkAsync(folderIds, itemIds, recipientId, recipientName, onProgress)
    suspend fun restoreInventoryTargetsBulkAsync(
        folderIds: List<UUID>,
        itemIds: List<UUID>,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): BulkInventoryResult = inventoryMutationHandler.restoreInventoryTargetsBulkAsync(folderIds, itemIds, onProgress)
    suspend fun deleteInventoryTargetsPermanentlyBulkAsync(
        folderIds: List<UUID>,
        itemIds: List<UUID>,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): BulkInventoryResult = inventoryMutationHandler.deleteInventoryTargetsPermanentlyBulkAsync(folderIds, itemIds, onProgress)
    suspend fun updateInventoryPermissionsBulkAsync(
        itemIds: List<UUID>,
        nextOwnerMask: Long? = null,
        groupMask: Long? = null,
        everyoneMask: Long? = null,
        groupEditableBits: Long = InventoryPermissions.PERM_CMT,
        everyoneEditableBits: Long = InventoryPermissions.PERM_CMT,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
        onItemUpdated: (UUID) -> Unit = {},
    ): BulkInventoryResult = inventoryMutationHandler.updateInventoryPermissionsBulkAsync(itemIds, nextOwnerMask, groupMask, everyoneMask, groupEditableBits, everyoneEditableBits, onProgress, onItemUpdated)
    internal fun clampBulkPermissionsUpdateForItem(
        item: InventoryItem,
        nextOwnerMask: Long?,
        groupMask: Long?,
        everyoneMask: Long?,
        groupEditableBits: Long = InventoryPermissions.PERM_CMT,
        everyoneEditableBits: Long = InventoryPermissions.PERM_CMT,
    ): InventoryItemPropertiesUpdate = inventoryMutationHandler.clampBulkPermissionsUpdateForItem(item, nextOwnerMask, groupMask, everyoneMask, groupEditableBits, everyoneEditableBits)

    /**
     * Offer [item] from local inventory to [toAgentId] using `ImprovedInstantMessage`
     * with `ImDialog.INVENTORY_OFFERED` and the `[assetType][itemId]` binary bucket.
     *
     * Rejects links, trashed items, no-transfer items, and invalid/self recipients.
     * If [item] is no-copy (`!item.canCopy`), removes it from local [inventory] state immediately.
     */
    fun giveInventoryItem(item: InventoryItem, toAgentId: UUID) {
        shareInventoryItem(item.id, toAgentId).let {}
    }

    suspend fun purgeInventoryFolderAsync(folderId: UUID) {
        purgeInventoryFolderInternal(folderId, WornItemBlockedAction.EMPTY)
    }

    internal suspend fun purgeInventoryFolderInternal(
        folderId: UUID,
        wornAction: WornItemBlockedAction,
    ) = inventoryMutationHandler.purgeInventoryFolderInternal(folderId, wornAction)
    fun purgeInventoryFolder(folderId: UUID) = inventoryMutationHandler.purgeInventoryFolder(folderId)
    internal suspend fun fetchNotecardBytesByAssetId(assetId: UUID): ByteArray = inventoryMutationHandler.fetchNotecardBytesByAssetId(assetId)

    /**
     * Fetches and parses a notecard asset (`AT_NOTECARD = 7`) by raw [assetId] through the region's
     * `ViewerAsset` capability (`?notecard_id=<assetId>`), caching the raw asset bytes in
     * [assetDiskCache] and preserving any `LLEmbeddedItems` block via [NotecardParser.parse].
     */
    suspend fun fetchNotecardByAssetId(assetId: UUID): ParsedNotecard = NotecardParser.parse(fetchNotecardBytesByAssetId(assetId))

    /**
     * Fetches a notecard asset (`AT_NOTECARD = 7`) by raw [assetId] through the region's
     * `ViewerAsset` capability (`?notecard_id=<assetId>`), caching the raw asset bytes in
     * [assetDiskCache] and extracting UTF-8 body text via [NotecardParser]. Used for both
     * inventory notecards and estate covenants.
     */
    suspend fun fetchNotecardTextByAssetId(assetId: UUID): String = fetchNotecardByAssetId(assetId).bodyText

    suspend fun fetchNotecard(item: InventoryItem): ParsedNotecard = inventoryMutationHandler.fetchNotecard(item)

    /**
     * Fetches a notecard asset (`AT_NOTECARD = 7`) through the region's `ViewerAsset` capability
     * (`?notecard_id=<assetId>`) and extracts its UTF-8 body text via [NotecardParser].
     */
    suspend fun fetchNotecardText(item: InventoryItem): String = fetchNotecard(item).bodyText

    suspend fun copyInventoryFromNotecardAsync(
        notecardItemId: UUID,
        embeddedItem: NotecardEmbeddedItem,
        targetFolderId: UUID? = null,
        objectId: UUID = Messages.NULL_UUID,
        deliveryTimeoutMs: Long = 3_500L,
    ): UUID = inventoryRlvaHandler.copyInventoryFromNotecardAsync(notecardItemId, embeddedItem, targetFolderId, objectId, deliveryTimeoutMs)
    suspend fun saveNotecardText(
        item: InventoryItem,
        plainText: String,
        embeddedItemsBlock: ByteArray? = null,
        preserveExistingEmbeddedItems: Boolean = true,
        embeddedItems: List<InventoryItem>? = null,
    ): UUID? = inventoryRlvaHandler.saveNotecardText(item, plainText, embeddedItemsBlock, preserveExistingEmbeddedItems, embeddedItems)
    internal suspend fun createInventoryItemViaUdp(
        circuit: Circuit,
        folderId: UUID,
        assetType: Int,
        invType: Int,
        wearableType: Int = 0,
        name: String,
        description: String,
        nextOwnerMask: Long? = null,
        groupMask: Long? = null,
        everyoneMask: Long? = null,
        recordSyntheticItemId: Boolean,
        rejectNullItemId: Boolean,
    ): InventoryItem? = inventoryRlvaHandler.createInventoryItemViaUdp(circuit, folderId, assetType, invType, wearableType, name, description, nextOwnerMask, groupMask, everyoneMask, recordSyntheticItemId, rejectNullItemId)
    internal suspend fun createInventoryItemViaUdpWithDiagnostics(
        circuit: Circuit,
        folderId: UUID,
        assetType: Int,
        invType: Int,
        wearableType: Int = 0,
        name: String,
        description: String,
        nextOwnerMask: Long? = null,
        groupMask: Long? = null,
        everyoneMask: Long? = null,
        recordSyntheticItemId: Boolean,
        rejectNullItemId: Boolean,
    ): ViewerSessionInventoryRlvaHandler.UdpInventoryCreationOutcome = inventoryRlvaHandler.createInventoryItemViaUdpWithDiagnostics(circuit, folderId, assetType, invType, wearableType, name, description, nextOwnerMask, groupMask, everyoneMask, recordSyntheticItemId, rejectNullItemId)
    internal fun matchCreatedInventoryCandidate(
        items: List<InventoryItem>,
        beforeIds: Set<UUID>,
        assetType: Int,
        invType: Int,
        wearableType: Int,
        name: String,
        rejectNullItemId: Boolean,
    ): InventoryItem? = inventoryRlvaHandler.matchCreatedInventoryCandidate(items, beforeIds, assetType, invType, wearableType, name, rejectNullItemId)
    suspend fun createNotecardAsync(
        folderId: UUID,
        name: String,
        bodyText: String = "",
        description: String = "",
        embeddedItemsBlock: ByteArray? = null,
        embeddedItems: List<InventoryItem>? = null,
    ): InventoryItem = inventoryRlvaHandler.createNotecardAsync(folderId, name, bodyText, description, embeddedItemsBlock, embeddedItems)
    suspend fun createScriptAsync(
        folderId: UUID,
        name: String = "New Script",
        description: String = "",
    ): InventoryItem = inventoryRlvaHandler.createScriptAsync(folderId, name, description)
    suspend fun createWearableAsync(
        wearableType: WearableType,
        folderId: UUID? = null,
        name: String = "New ${wearableType.label}",
        description: String = "",
    ): InventoryItem = inventoryRlvaHandler.createWearableAsync(wearableType, folderId, name, description)
    fun teleportToLandmark(assetId: UUID, name: String = "Landmark") = inventoryRlvaHandler.teleportToLandmark(assetId, name)
    internal fun dispatchRlvaEffects(effects: List<RlvaEffect>) = inventoryRlvaHandler.dispatchRlvaEffects(effects)
    internal suspend fun processRlvaSharedEffectsLoop(channel: Channel<RlvaEffect>) = inventoryRlvaHandler.processRlvaSharedEffectsLoop(channel)
    internal suspend fun ensureInventoryFolderLoaded(folderId: UUID): Boolean = ensureInventoryFoldersLoaded(listOf(folderId))

    internal suspend fun ensureInventoryFoldersLoaded(folderIds: Collection<UUID>): Boolean = inventoryRlvaHandler.ensureInventoryFoldersLoaded(folderIds)
    suspend fun awaitWearablesSynced(timeoutMs: Long = DEFAULT_WEARABLES_SYNC_TIMEOUT_MS): Boolean = inventoryRlvaHandler.awaitWearablesSynced(timeoutMs)
    internal data class PreparedRlvaSharedFolder(
        val inventory: InventoryState,
        val allowedEntries: List<Pair<String, InventoryItem>>,
        val wearablesReady: Boolean,
    )

    internal suspend fun prepareRlvaSharedFolderLocked(
        subPath: String,
        recursive: Boolean,
        isFolderAllowed: (String) -> Boolean,
    ): PreparedRlvaSharedFolder? = inventoryRlvaHandler.prepareRlvaSharedFolderLocked(subPath, recursive, isFolderAllowed)
    internal fun buildSingleAttachmentRezPacket(
        itemId: UUID,
        resolved: InventoryItem,
        attachmentPt: Int,
    ): Outgoing = inventoryRlvaHandler.buildSingleAttachmentRezPacket(itemId, resolved, attachmentPt)
    internal fun cancelPendingSit(stopWalkToSitAutoPilot: Boolean = false) = inventoryRlvaHandler.cancelPendingSit(stopWalkToSitAutoPilot)
    internal fun requestSitInternal(
        targetId: UUID,
        offset: Vec3,
        rlvaForced: Boolean = false,
        reRequestCount: Int = 0,
    ) = inventoryRlvaHandler.requestSitInternal(targetId, offset, rlvaForced, reRequestCount)
    internal fun resolveSitTargetWorldPosition(targetId: UUID, sitPosition: Vec3): Vec3? = scene.findByFullId(targetId)
        ?.let { scene.worldTransform(it) }
        ?.let { (worldPos, worldRot) -> worldPos + worldRot.rotate(sitPosition) }

    internal fun onAvatarSitResponse(m: Incoming.AvatarSitResponse) = inventoryRlvaHandler.onAvatarSitResponse(m)
    internal fun recordPreSitOriginLocked(self: SimObject?) = inventoryRlvaHandler.recordPreSitOriginLocked(self)
    internal fun confirmSit(response: Incoming.AvatarSitResponse) = inventoryRlvaHandler.confirmSit(response)

    /** Side-effect-free result of evaluating RLVa touch eligibility and reachability. */
    data class RlvaTouchReach(
        val allowed: Boolean,
        val maxDistanceMeters: Float? = null,
        val avatarDistanceMeters: Float? = null,
        val exemptAsHudOrSelfAttachment: Boolean = false,
        val blockReason: RlvaTouchBlockReason = if (allowed) {
            RlvaTouchBlockReason.NONE
        } else if (maxDistanceMeters != null) {
            RlvaTouchBlockReason.DISTANCE_EXCEEDED
        } else {
            RlvaTouchBlockReason.TOUCH_RESTRICTED
        },
    ) {
        val blockedByRlva: Boolean get() = !allowed
    }

    /** Side-effect-free check for whether RLVa permits editing the target object. */
    fun canEditObjectByRlva(localId: Long? = null, objectId: UUID? = null, rlvaEnabled: Boolean = rlva.enabled): Boolean = worldInteractionRlvaGate.canEditObject(localId = localId, objectId = objectId, rlvaEnabled = rlvaEnabled).isAllowed

    /** Side-effect-free result of evaluating RLVa sit eligibility and reachability (`@sit=n`, `@sittp`, `@unsit=n`). */
    data class RlvaSitReach(
        val allowed: Boolean,
        val blockedBySitRestriction: Boolean = false,
        val blockedByDistance: Boolean = false,
        val blockedByUnsitRestriction: Boolean = false,
        val maxDistanceMeters: Float? = null,
        val avatarDistanceMeters: Float? = null,
    ) {
        val blockedByRlva: Boolean get() = !allowed
    }

    internal fun resolveSelfAvatarAndPosition(): Pair<SimObject?, Vec3?> = inventoryRlvaHandler.resolveSelfAvatarAndPosition()
    fun queryRlvaSitReach(
        targetId: UUID?,
        rlvaEnabled: Boolean = rlva.enabled,
    ): RlvaSitReach = inventoryRlvaHandler.queryRlvaSitReach(targetId, rlvaEnabled)
    fun sitOn(targetId: UUID, offset: Vec3 = Vec3.ZERO): Boolean = inventoryRlvaHandler.sitOn(targetId, offset)
    internal fun beginGroundSitLatch(queuedForArrival: Boolean = false) = inventoryRlvaHandler.beginGroundSitLatch(queuedForArrival)
    internal fun isAirborneForGroundSit(): Boolean = inventoryRlvaHandler.isAirborneForGroundSit()

    /** Request to sit on the ground. Respects RLVa `@sit=n`, `@sitground=n`, and `@unsit=n` while seated. */
    fun sitOnGround(): Boolean = sitOnGroundInternal(rlvaForced = false)

    internal fun sitOnGroundInternal(rlvaForced: Boolean): Boolean = inventoryRlvaHandler.sitOnGroundInternal(rlvaForced)
    fun standUp(): Boolean = inventoryRlvaHandler.standUp()
    internal fun onMoneyBalance(m: Incoming.MoneyBalance) = inventoryRlvaHandler.onMoneyBalance(m)
    suspend fun requestObjectPayPrice(
        objectId: UUID,
        knownOwnerId: UUID? = null,
        timeoutMs: Long = 4_000,
    ): ObjectPayPrice? = inventoryRlvaHandler.requestObjectPayPrice(objectId, knownOwnerId, timeoutMs)
    fun ensureNamesRequested(ids: List<UUID>) = inventoryRlvaHandler.ensureNamesRequested(ids)
    fun knownObjectOwnerName(objectId: UUID, fallbackOwnerId: UUID? = null): String? = inventoryRlvaHandler.knownObjectOwnerName(objectId, fallbackOwnerId)
    fun submitConfirmedPayment(
        targetId: UUID,
        targetName: String,
        amount: Int,
        isResident: Boolean,
        ownerName: String? = null,
        description: String = "",
        usingCustomInput: Boolean = false,
    ): PaymentSubmissionResult = inventoryRlvaHandler.submitConfirmedPayment(targetId, targetName, amount, isResident, ownerName, description, usingCustomInput)
    fun payObject(targetId: UUID, amount: Int, isResident: Boolean = false, description: String = "") = inventoryRlvaHandler.payObject(targetId, amount, isResident, description)
    internal fun resolveWorldObjectTarget(localId: Long, actionLabel: String): ResolvedWorldObjectTarget? = inventoryRlvaHandler.resolveWorldObjectTarget(localId, actionLabel)
    fun deleteObject(localId: Long) = inventoryRlvaHandler.deleteObject(localId)
    fun takeObject(localId: Long) = inventoryRlvaHandler.takeObject(localId)

    /** Requests a non-destructive take only for the exact in-world box still bound to this session/region. */
    fun takeObjectIfCurrent(
        localId: Long,
        expectedFullId: UUID,
        expectedAgentId: UUID,
        expectedSessionId: UUID,
        expectedRegionHandle: Long,
    ): Boolean = inventoryRlvaHandler.takeObjectIfCurrent(localId, expectedFullId, expectedAgentId, expectedSessionId, expectedRegionHandle)
    fun takeCopyObject(localId: Long) = inventoryRlvaHandler.takeCopyObject(localId)
    fun returnObject(localId: Long) = inventoryRlvaHandler.returnObject(localId)
    fun trashObject(localId: Long) = inventoryRlvaHandler.trashObject(localId)
    fun editObjectTransform(localId: Long, position: Vec3? = null, rotationXyz: Vec3? = null, scale: Vec3? = null) = inventoryRlvaHandler.editObjectTransform(localId, position, rotationXyz, scale)
    fun editObjectTransformsBatch(updates: List<Messages.ObjectTransformUpdate>) = inventoryRlvaHandler.editObjectTransformsBatch(updates)
    fun inspectObject(localId: Long) = inventoryRlvaHandler.inspectObject(localId)
    fun deselectObject(localId: Long) = inventoryRlvaHandler.deselectObject(localId)
    fun receivedItemsOrObjectsFolderId(): UUID = inventoryRlvaHandler.receivedItemsOrObjectsFolderId()
    suspend fun buyObjectAsync(
        localId: Long,
        saleType: Int,
        salePrice: Int,
        objectName: String = "",
        objectId: UUID? = null,
    ): BuyObjectResult = inventoryRlvaHandler.buyObjectAsync(localId, saleType, salePrice, objectName, objectId)
    fun renameObject(localId: Long, name: String, description: String) = inventoryRlvaHandler.renameObject(localId, name, description)
    // ---- Outfits (COF), Shape Sync, Notecards, & Groups ---------------------------------------

    /** Standard SL Current Outfit Folder (`FT_CURRENT_OUTFIT = 46`). */
    fun currentOutfitFolderId(): UUID? = _inventory.value.personalSystemFolderId(FT_CURRENT_OUTFIT)

    /** OpenSim Hypergrid My Suitcase folder (`FT_SUITCASE = 100`). */
    fun suitcaseFolderId(): UUID? = _inventory.value.personalSystemFolderId(FT_SUITCASE)

    /** Standard SL My Outfits folder (`typeDefault == 48`). */
    fun myOutfitsFolderId(): UUID? = _inventory.value.personalSystemFolderId(48)

    /**
     * Resolve the active base outfit folder UUID from Current Outfit Folder `AT_LINK_FOLDER`
     * entries via [InventoryState.activeBaseOutfitFolderId], excluding folders inside Trash,
     * or `null` when no non-trashed linked base outfit folder is present.
     */
    fun activeBaseOutfitFolderId(): UUID? = _inventory.value.activeBaseOutfitFolderId()

    /** Standard SL Body Parts folder (`typeDefault == 13`). */
    fun bodyPartsFolderId(): UUID? = _inventory.value.personalSystemFolderId(13)

    internal fun isConnectedForOutfitAction(): Boolean = _state.value == ConnectionState.CONNECTED && circuit != null

    suspend fun renameInventoryFolderResult(folderId: UUID, newName: String): OutfitActionResult = outfitAppearanceHandler.renameInventoryFolderResult(folderId, newName)
    suspend fun deleteInventoryFolderResult(folderId: UUID): OutfitActionResult = outfitAppearanceHandler.deleteInventoryFolderResult(folderId)
    suspend fun removeOutfitItemLinkResult(
        itemId: UUID,
        folderId: UUID? = null,
    ): OutfitActionResult = outfitAppearanceHandler.removeOutfitItemLinkResult(itemId, folderId)
    internal fun resolveLinkedItem(item: InventoryItem, inv: InventoryState = _inventory.value): InventoryItem = outfitAppearanceHandler.resolveLinkedItem(item, inv)
    internal fun allWornWearables(
        map: Map<WearableType, List<WornWearable>> = wornWearables.value,
    ): Sequence<WornWearable> = map.values.asSequence().flatten()

    /**
     * Resolve the [WearableType] slot (`flags & 0xFF`) for a clothing (`assetType == 5`),
     * body-part (`assetType == 13`), or `AT_LINK` wearable item. Returns null for objects/meshes
     * or other non-wearables.
     * Guards against uninitialized `flags == 0` on clothing items so clothing never overwrites `SHAPE`.
     */
    fun resolveWearableType(item: InventoryItem): WearableType? = resolveWearableSlot(item, _inventory.value)

    fun resolveWearableSlot(item: InventoryItem, state: InventoryState = _inventory.value): WearableType? = outfitAppearanceHandler.resolveWearableSlot(item, state)
    fun isWearableItem(item: InventoryItem, state: InventoryState = _inventory.value): Boolean = outfitAppearanceHandler.isWearableItem(item, state)
    fun isBodyPartItem(item: InventoryItem, state: InventoryState = _inventory.value): Boolean = outfitAppearanceHandler.isBodyPartItem(item, state)
    fun requestAgentWearables() = outfitAppearanceHandler.requestAgentWearables()

    @JvmName("sendAgentSetAppearance")
    internal fun sendAgentSetAppearance(visualParams: ByteArray? = null) = outfitAppearanceHandler.sendAgentSetAppearance(visualParams)
    fun clearAppearanceSyncStatus() = outfitAppearanceHandler.clearAppearanceSyncStatus()
    internal fun hasActiveAppearanceSaveOrLegacyBake(): Boolean = uiAppearanceSaveJob.get() != null ||
        appearanceSaveJob.get() != null ||
        legacyBakeTracker.currentJob() != null

    fun launchAppearanceSave(
        context: kotlin.coroutines.CoroutineContext = kotlin.coroutines.EmptyCoroutineContext,
        block: suspend () -> Unit,
    ): Job = outfitAppearanceHandler.launchAppearanceSave(context, block)
    internal suspend fun <T> runSessionAppearanceSave(
        block: suspend (markTerminalState: () -> Unit) -> T,
    ): T = outfitAppearanceHandler.runSessionAppearanceSave(block)
    internal fun publishActiveCapabilities(
        profile: GridCapabilityProfile,
        inlineFeatures: Map<String, Any?>?,
    ) = outfitAppearanceHandler.publishActiveCapabilities(profile, inlineFeatures)
    internal suspend fun awaitSettledCapabilities(required: List<String>): Map<String, String> = outfitAppearanceHandler.awaitSettledCapabilities(required)
    fun syncAppearanceToGrid(forcedRebakeIndices: Set<Int> = emptySet()) = outfitAppearanceHandler.syncAppearanceToGrid(forcedRebakeIndices)
    internal fun launchTrackedLegacyBake(
        forcedRebakeIndices: Set<Int>,
        visualParamsOverride: ByteArray? = null,
        parsedWearablesSeed: Map<UUID, LLWearable> = emptyMap(),
        bakingStage: AppearanceBakeStage = AppearanceBakeStage.REQUESTING_GRID_BAKE,
        successOutcome: AppearanceSyncSuccessReason = AppearanceSyncSuccessReason.SyncedToGrid,
        persistedAfterUpload: Boolean = false,
    ): Job = outfitAppearanceHandler.launchTrackedLegacyBake(forcedRebakeIndices, visualParamsOverride, parsedWearablesSeed, bakingStage, successOutcome, persistedAfterUpload)
    internal fun scheduleLegacyBake(isRebake: Boolean, forcedRebakeIndices: Set<Int>) = outfitAppearanceHandler.scheduleLegacyBake(isRebake, forcedRebakeIndices)

    @Volatile
    internal var legacyBakeCompositeHookForTest: (suspend (BakedTextureLayer) -> Unit)? = null

    internal val legacyBakeRetainedTextureCountBacking = java.util.concurrent.atomic.AtomicInteger(0)

    internal val legacyBakeRetainedTextureCountForTest: Int
        get() = legacyBakeRetainedTextureCountBacking.get()

    internal suspend fun fetchWearableAssetInternal(
        assetId: UUID,
        wearableType: WearableType,
        viewerAssetCap: String?,
        httpTimeoutMs: Int,
        fetchSemaphore: Semaphore? = null,
        cacheWriteScope: CoroutineScope? = null,
    ): WearableAssetFetchOutcome = outfitAppearanceHandler.fetchWearableAssetInternal(assetId, wearableType, viewerAssetCap, httpTimeoutMs, fetchSemaphore, cacheWriteScope)
    internal suspend fun fetchWearableAsset(
        worn: WornWearable,
        viewerAssetCap: String?,
        fetchSemaphore: Semaphore,
        cacheWriteScope: CoroutineScope,
    ): LLWearable? = outfitAppearanceHandler.fetchWearableAsset(worn, viewerAssetCap, fetchSemaphore, cacheWriteScope)
    internal fun textureAssetCacheKey(textureId: UUID): String = "tex_$textureId"

    internal suspend fun fetchAssetBytesViaUdp(assetId: UUID, assetType: Int): ByteArray? = outfitAppearanceHandler.fetchAssetBytesViaUdp(assetId, assetType)
    internal suspend fun fetchRawTextureBytesViaUdp(textureId: UUID): ByteArray? = outfitAppearanceHandler.fetchRawTextureBytesViaUdp(textureId)
    internal fun onTransferInfo(m: Incoming.TransferInfo) = outfitAppearanceHandler.onTransferInfo(m)
    internal fun onTransferPacket(m: Incoming.TransferPacket) = outfitAppearanceHandler.onTransferPacket(m)
    internal fun onTransferAbort(m: Incoming.TransferAbort) = outfitAppearanceHandler.onTransferAbort(m)
    internal fun onImageData(m: Incoming.ImageData) = outfitAppearanceHandler.onImageData(m)
    internal fun onImagePacket(m: Incoming.ImagePacket) = outfitAppearanceHandler.onImagePacket(m)
    internal fun onImageNotInDatabase(m: Incoming.ImageNotInDatabase) = outfitAppearanceHandler.onImageNotInDatabase(m)
    internal fun cancelAllUdpDownloads() = outfitAppearanceHandler.cancelAllUdpDownloads()
    internal fun parseReadableTextAssetId(raw: Any?): UUID? = outfitAppearanceHandler.parseReadableTextAssetId(raw)
    internal fun parseNonNilLlsdUuid(raw: Any?): UUID? = outfitAppearanceHandler.parseNonNilLlsdUuid(raw)
    internal fun handleRebakeAvatarTextures(requestedTextureId: UUID) = outfitAppearanceHandler.handleRebakeAvatarTextures(requestedTextureId)
    internal fun flattenWornWearables(wearablesMap: Map<WearableType, List<WornWearable>>): List<WornWearable> = wearablesMap.entries
        .sortedBy { it.key.code }
        .flatMap { it.value }

    internal fun sendWornWearablesLocked(wearablesMap: Map<WearableType, List<WornWearable>>): Boolean = outfitAppearanceHandler.sendWornWearablesLocked(wearablesMap)

    /**
     * Request a Server-Side Appearance bake via `UpdateAvatarAppearance` with the current COF version,
     * serialized through [appearanceBakeCoordinator]. Retries after refreshing COF via
     * `FetchInventoryDescendents2` if the simulator rejects a stale `cof_version` or returns 5xx.
     */
    internal suspend fun requestServerSideBake(): Boolean = appearanceBakeCoordinator.requestBakeAndAwait(emitBakeState = false)

    internal fun InventoryItem.isDeletableCofLink(): Boolean = isLink && id != assetId

    /**
     * Resolve the canonical lowercase RLVa attachment point name (e.g. `"neck"`, `"chest"`,
     * `"right hand"`, `"hud center"`) for an attached inventory [itemId] (or COF link), using
     * live simulator `SimObject` state with fallback to points recorded by [attachInventoryItem].
     */
    fun resolveAttachmentPointName(itemId: UUID): String? = resolveAttachmentPointId(itemId)?.let(WornAttachmentTracker::canonicalNameForPointId)

    fun resolveAttachmentPointId(itemId: UUID): Int? = outfitAppearanceHandler.resolveAttachmentPointId(itemId)

    /**
     * Read-only RLVa check for whether detaching (or moving off its current point) an attachment
     * identified by [itemId] / [targetId] is blocked, returning the typed [SessionNoticeReason]
     * or `null` if permitted. Performs no network round-trips.
     */
    fun queryRlvaDetachBlockReason(
        itemId: UUID,
        targetId: UUID = itemId,
        rawPointName: String = "",
    ): SessionNoticeReason? = (
        attachmentRlvaGate.canDetachInventoryItem(
            itemId = itemId,
            targetId = targetId,
            rawPointName = rawPointName,
        ) as? AttachmentRlvaGate.Decision.Blocked
        )?.typedReason

    /**
     * Read-only RLVa check for whether detaching (or moving off its current point) an inventory
     * attachment [item] is blocked, returning the typed [SessionNoticeReason] or `null` if
     * permitted. Performs no network round-trips.
     */
    fun queryRlvaDetachBlockReason(
        item: InventoryItem,
        rawPointName: String = "",
    ): SessionNoticeReason? {
        val targetId = _inventory.value.linkTargetId(item)
        return queryRlvaDetachBlockReason(
            itemId = item.id,
            targetId = targetId,
            rawPointName = rawPointName,
        )
    }

    /**
     * Read-only RLVa check for whether attaching (or replacing when [add] is `false`) inventory
     * [item] at [attachmentPt] is blocked, returning the typed [SessionNoticeReason] or `null`
     * if permitted. Performs no network round-trips.
     */
    fun queryRlvaAttachInventoryItemBlockReason(
        item: InventoryItem,
        attachmentPt: Int = 0,
        add: Boolean = true,
    ): SessionNoticeReason? {
        val targetId = _inventory.value.linkTargetId(item)
        return (
            attachmentRlvaGate.canAttachInventoryItem(
                itemId = item.id,
                targetId = targetId,
                attachmentPt = attachmentPt,
                add = add,
            ) as? AttachmentRlvaGate.Decision.Blocked
            )?.typedReason
    }
    internal fun parseCategoryVersionUuids(raw: Map<String, Int>): Map<UUID, Int> = outfitAppearanceHandler.parseCategoryVersionUuids(raw)
    internal fun applyCategoryVersions(versions: Map<UUID, Int>) = outfitAppearanceHandler.applyCategoryVersions(versions)
    internal fun hasItemFetchCapability(): Boolean = !_capabilities.value["FetchInventory2"].isNullOrBlank() ||
        !_capabilities.value["FetchLib2"].isNullOrBlank() ||
        !_capabilities.value["InventoryAPIv3"].isNullOrBlank()

    internal fun needsLinkTargetFetch(item: InventoryItem, inv: InventoryState = _inventory.value): Boolean = outfitAppearanceHandler.needsLinkTargetFetch(item, inv)
    fun wearItemResult(item: InventoryItem, replace: Boolean = false): OutfitActionResult = outfitAppearanceHandler.wearItemResult(item, replace)
    internal fun wearItemResultInternal(item: InventoryItem, replace: Boolean = false): OutfitActionResult = outfitAppearanceHandler.wearItemResultInternal(item, replace)
    internal fun copyLibraryItemToPersonalInventoryAndThen(
        resolved: InventoryItem,
        inv: InventoryState,
        actionVerb: String,
        onCopied: (InventoryItem) -> OutfitActionResult,
    ): OutfitActionResult = outfitAppearanceHandler.copyLibraryItemToPersonalInventoryAndThen(resolved, inv, actionVerb, onCopied)

    /**
     * Equip a clothing (`assetType == 5`) or body-part (`assetType == 13`) wearable via
     * `AgentWearablesUpdate` + `AgentIsNowWearing`, sync its Current Outfit Folder link, and push
     * `AgentSetAppearance`. Objects/meshes (`assetType == 6 || 49`) are routed to [attachInventoryItem].
     *
     * Single-layer slots (`isBodyPart` or `PHYSICS`) are always replaced. Stackable clothing and
     * Bakes on Mesh slots append when [replace] is `false` and replace the slot when [replace] is `true`.
     */
    fun wearItem(item: InventoryItem, replace: Boolean = false): Boolean = wearItemResult(item, replace).isSuccess

    fun takeOffWearableResult(wearableType: WearableType): OutfitActionResult = outfitAppearanceHandler.takeOffWearableResult(wearableType)

    /**
     * Remove all worn clothing wearables from [wearableType], updating `AgentWearablesUpdate`,
     * `AgentIsNowWearing`, COF links, and `AgentSetAppearance`.
     * Refuses to remove mandatory base body parts (`SHAPE`, `SKIN`, `HAIR`, `EYES`) or RLVa-locked layers.
     */
    fun takeOffWearable(wearableType: WearableType): Boolean = takeOffWearableResult(wearableType).isSuccess

    fun takeOffWearableItemResult(itemId: UUID): OutfitActionResult = outfitAppearanceHandler.takeOffWearableItemResult(itemId)
    internal fun takeOffWearableItemResultInternal(itemId: UUID): OutfitActionResult = outfitAppearanceHandler.takeOffWearableItemResultInternal(itemId)

    fun moveWearableLayerResult(itemId: UUID, delta: Int): OutfitActionResult = outfitAppearanceHandler.moveWearableLayerResult(itemId, delta)
    internal fun buildStackableOrderBySlot(
        wearables: Map<WearableType, List<WornWearable>>,
        slots: Set<WearableType>? = null,
    ): Map<WearableType, List<UUID>> = outfitAppearanceHandler.buildStackableOrderBySlot(wearables, slots)
    internal suspend fun syncStackableLayerOrders(
        stackableOrderBySlot: Map<WearableType, List<UUID>>,
    ): Boolean = cofCoordinator.syncWearableLayerOrders(stackableOrderBySlot)

    internal fun enqueueGuardedWearableLayerOrderMutation(
        stackableOrderBySlot: Map<WearableType, List<UUID>> = emptyMap(),
        guardLayerOrder: Boolean = stackableOrderBySlot.isNotEmpty(),
        triggerSync: Boolean = true,
        mutateLocalState: () -> Unit = {},
        shouldEnqueueCofSync: () -> Boolean = { true },
        cofMutation: suspend () -> Boolean,
        resolveStackableOrderAfterMutation: (() -> Map<WearableType, List<UUID>>)? = null,
        onFinally: () -> Unit = {},
    ) = outfitAppearanceHandler.enqueueGuardedWearableLayerOrderMutation(stackableOrderBySlot, guardLayerOrder, triggerSync, mutateLocalState, shouldEnqueueCofSync, cofMutation, resolveStackableOrderAfterMutation, onFinally)
    internal suspend fun runGuardedWearableLayerOrderMutation(
        stackableOrderBySlot: Map<WearableType, List<UUID>> = emptyMap(),
        guardLayerOrder: Boolean = stackableOrderBySlot.isNotEmpty(),
        triggerSync: Boolean = true,
        timeoutMs: Long? = null,
        swallowCofErrors: Boolean = false,
        mutateLocalState: suspend () -> Unit = {},
        shouldRunCofSync: () -> Boolean = { true },
        onSkippedCofSync: () -> Unit = {},
        cofMutation: suspend () -> Boolean,
        resolveStackableOrderAfterMutation: (() -> Map<WearableType, List<UUID>>)? = null,
    ): Boolean = outfitAppearanceHandler.runGuardedWearableLayerOrderMutation(stackableOrderBySlot, guardLayerOrder, triggerSync, timeoutMs, swallowCofErrors, mutateLocalState, shouldRunCofSync, onSkippedCofSync, cofMutation, resolveStackableOrderAfterMutation)
    internal fun reconcileWornWearablesWithCofMap(
        wearables: Map<WearableType, List<WornWearable>>,
        inv: InventoryState,
    ): Map<WearableType, List<WornWearable>> = outfitAppearanceHandler.reconcileWornWearablesWithCofMap(wearables, inv)
    internal fun reconcileWornWearablesWithCof() = outfitAppearanceHandler.reconcileWornWearablesWithCof()
    internal fun releaseWearableLayerOrderMutation(token: Any) = outfitAppearanceHandler.releaseWearableLayerOrderMutation(token)

    /**
     * Reorder a stacked wearable layer identified by [itemId] within its [WearableType] slot by [delta]
     * (negative moves toward skin/base, positive moves toward outer/top).
     */
    fun moveWearableLayer(itemId: UUID, delta: Int): Boolean = moveWearableLayerResult(itemId, delta).isSuccess

    fun takeOffOrDetachItemResult(item: InventoryItem): OutfitActionResult = outfitAppearanceHandler.takeOffOrDetachItemResult(item)
    internal fun takeOffOrDetachItemResultInternal(item: InventoryItem): OutfitActionResult = outfitAppearanceHandler.takeOffOrDetachItemResultInternal(item)
    suspend fun takeOffWearableItemAsync(itemId: UUID): Boolean = outfitAppearanceHandler.takeOffWearableItemAsync(itemId)

    /**
     * Take off a wearable (`AgentWearablesUpdate` + `AgentIsNowWearing`) or detach an object/mesh
     * attachment (`DetachAttachmentIntoInv`) for [item], unwrapping `AT_LINK` items cleanly.
     * Refuses to remove mandatory base body parts without a replacement.
     */
    fun takeOffOrDetachItem(item: InventoryItem): Boolean = takeOffOrDetachItemResult(item).isSuccess

    fun removeAllClothesResult(): OutfitActionResult = outfitAppearanceHandler.removeAllClothesResult()
    suspend fun wearOutfitFolderResult(
        folderId: UUID,
        replace: Boolean = true,
        includeGestures: Boolean = true,
    ): OutfitActionResult = outfitAppearanceHandler.wearOutfitFolderResult(folderId, replace, includeGestures)
    internal suspend fun ensureOutfitAndCofLoaded(
        folderId: UUID,
        cofId: UUID?,
        invBefore: InventoryState,
    ): OutfitActionResult.Failed? = outfitAppearanceHandler.ensureOutfitAndCofLoaded(folderId, cofId, invBefore)
    internal fun containsLibraryItems(
        inv: InventoryState,
        wearableEntries: List<Pair<WearableType, InventoryItem>>,
        attachmentItems: List<InventoryItem>,
        gestureItems: List<InventoryItem> = emptyList(),
    ): Boolean = outfitAppearanceHandler.containsLibraryItems(inv, wearableEntries, attachmentItems, gestureItems)
    internal fun hasResolvedLibraryOutfitItems(folderId: UUID, inv: InventoryState): Boolean = outfitAppearanceHandler.hasResolvedLibraryOutfitItems(folderId, inv)
    internal suspend fun materializeLibraryOutfitItems(
        sourceName: String,
        fixedDestinationFolderId: UUID?,
        wearableEntries: List<Pair<WearableType, InventoryItem>>,
        attachmentItems: List<InventoryItem>,
        gestureItems: List<InventoryItem> = emptyList(),
        keepNonLibraryItem: (InventoryItem) -> InventoryItem = { it },
    ): MaterializedLibraryOutfit = outfitAppearanceHandler.materializeLibraryOutfitItems(sourceName, fixedDestinationFolderId, wearableEntries, attachmentItems, gestureItems, keepNonLibraryItem)
    internal fun planWearOutfitItems(
        inv: InventoryState,
        wearableItems: List<Pair<WearableType, InventoryItem>>,
        attachmentItems: List<InventoryItem>,
        gestureItems: List<InventoryItem>,
        replace: Boolean,
        sortWearablesByDescription: Boolean = true,
    ): WearOutfitPlan = outfitAppearanceHandler.planWearOutfitItems(inv, wearableItems, attachmentItems, gestureItems, replace, sortWearablesByDescription)

    /**
     * Wear an outfit folder (fetching contents if needed): equips clothing & body parts via
     * `AgentWearablesUpdate` + `AgentIsNowWearing`, rezzes object/mesh attachments via
     * `RezSingleAttachmentFromInv`, syncs `FT_CURRENT_OUTFIT` links, and pushes `AgentSetAppearance`.
     */
    suspend fun wearOutfitFolder(folderId: UUID, replace: Boolean = true): Boolean = wearOutfitFolderResult(folderId, replace).isSuccess

    fun captureTryOnSnapshot(
        complexityReport: app.linkpoint.core.scene.AvatarComplexityReport? = null,
    ): TryOnOutfitSnapshot = shapeAppearanceHandler.captureTryOnSnapshot(complexityReport)
    fun computeTryOnDiff(
        baseline: TryOnOutfitSnapshot,
        complexityReport: app.linkpoint.core.scene.AvatarComplexityReport? = null,
    ): TryOnOutfitDiff = shapeAppearanceHandler.computeTryOnDiff(baseline, complexityReport)
    suspend fun validateTryOnAttachmentRestoreResult(
        itemId: UUID,
        pointId: Int = 0,
    ): OutfitActionResult = shapeAppearanceHandler.validateTryOnAttachmentRestoreResult(itemId, pointId)
    suspend fun restoreTryOnAttachmentItemResult(
        itemId: UUID,
        pointId: Int = 0,
    ): OutfitActionResult = shapeAppearanceHandler.restoreTryOnAttachmentItemResult(itemId, pointId)
    suspend fun restoreTryOnWearableItemResult(
        itemId: UUID,
        slot: WearableType,
    ): OutfitActionResult = shapeAppearanceHandler.restoreTryOnWearableItemResult(itemId, slot)
    suspend fun restoreTryOnWearableSlotOrderResult(
        snapshot: TryOnOutfitSnapshot,
        slot: WearableType,
    ): OutfitActionResult = shapeAppearanceHandler.restoreTryOnWearableSlotOrderResult(snapshot, slot)
    fun checkCrowdDietDetachRlva(
        itemId: UUID?,
        localId: Long? = null,
        pointId: Int = 0,
    ): String? = shapeAppearanceHandler.checkCrowdDietDetachRlva(itemId, localId, pointId)
    suspend fun shedAttachmentsForCrowdDietResult(
        targets: List<CrowdDietDetachTarget>,
    ): CrowdDietDetachBatchResult = shapeAppearanceHandler.shedAttachmentsForCrowdDietResult(targets)
    suspend fun revertToTryOnSnapshotResult(
        snapshot: TryOnOutfitSnapshot,
        onlyRestoreAttachmentIds: Set<UUID>? = null,
    ): TryOnRevertResult = shapeAppearanceHandler.revertToTryOnSnapshotResult(snapshot, onlyRestoreAttachmentIds)
    suspend fun removeOutfitFolderResult(folderId: UUID): OutfitActionResult = shapeAppearanceHandler.removeOutfitFolderResult(folderId)

    /**
     * Convenience wrapper for [removeOutfitFolderResult] returning `true` when at least one item
     * from [folderId] was removed.
     */
    suspend fun removeOutfitFolder(folderId: UUID): Boolean = removeOutfitFolderResult(folderId).isSuccess

    internal val hoverOverrideLock = Any()

    @Volatile internal var localHoverHeightOverride: Float? = null

    @Volatile internal var localHoverHeightOverrideSetAtMs: Long = 0L
    internal var hoverClockMs: () -> Long = System::currentTimeMillis
    internal val authoritativeHoverSeq = AtomicLong(0L)
    internal val _authoritativeSelfHoverHeight = MutableStateFlow<Pair<Long, Float>?>(null)

    /**
     * Emits `(sequence, hoverZ)` whenever an authoritative self `AvatarAppearance` updates
     * `SceneStore.hoverHeight.z` without an active pending local override.
     */
    val authoritativeSelfHoverHeight: StateFlow<Pair<Long, Float>?> = _authoritativeSelfHoverHeight.asStateFlow()

    /** True while a local hover-height adjustment is awaiting simulator confirmation or grace expiry. */
    val hasPendingHoverHeightOverride: Boolean
        get() = synchronized(hoverOverrideLock) { localHoverHeightOverride != null }

    internal val hoverHeightSync = ViewerSessionHoverHeightSync(this)
    val hoverSyncRegionGeneration: StateFlow<Long> get() = hoverHeightSync.regionGeneration
    internal fun clearLocalHoverHeightOverride() = shapeAppearanceHandler.clearLocalHoverHeightOverride()
    internal fun activeAvatarHoverZ(appearance: app.linkpoint.core.scene.AvatarAppearanceState? = scene.avatarAppearance(selfId)): Float = shapeAppearanceHandler.activeAvatarHoverZ(appearance)
    internal val udpAssetUploader = UdpAssetUploader(
        scope = scope,
        sendPacket = { packet -> circuit?.send(packet) },
        uploadTimeoutMs = udpUploadTimeoutMs,
        xferRetryIntervalMs = udpXferRetryIntervalMs,
        xferMaxRetries = udpXferMaxRetries,
    )

    internal val terrainRawXferManager = TerrainRawXferManager(
        scope = scope,
        sendPacket = { packet -> circuit?.send(packet) },
        xferRetryIntervalMs = udpXferRetryIntervalMs,
        xferMaxRetries = udpXferMaxRetries,
    )

    @Volatile internal var hoverPreferencesJob: Job? = null

    internal val agentLanguageCoordinator = ViewerSessionAgentLanguageCoordinator(this)
    internal val agentLanguageJob: Job? get() = agentLanguageCoordinator.activeJob

    @JvmName("selfAvatarBoundingSize")
    internal fun selfAvatarBoundingSize(visualParams: ByteArray? = null): app.linkpoint.core.scene.Vec3 = shapeAppearanceHandler.selfAvatarBoundingSize(visualParams)
    internal val appearanceDirtyLock = Any()
    internal var appearanceDirtyState = AppearanceDirtyState()

    internal val _dirtyAppearanceLayers = MutableStateFlow<Set<Pair<WearableType, UUID?>>>(emptySet())

    /** Wearable layers (`(WearableType, itemId?)`) currently holding unsaved local edits in the Appearance Editor. */
    val dirtyAppearanceLayers: StateFlow<Set<Pair<WearableType, UUID?>>> = _dirtyAppearanceLayers.asStateFlow()

    internal val _dirtyAppearanceSlots = MutableStateFlow<Set<WearableType>>(emptySet())

    /** Wearable slots currently holding unsaved local edits in the Appearance Editor. */
    val dirtyAppearanceSlots: StateFlow<Set<WearableType>> = _dirtyAppearanceSlots.asStateFlow()

    internal val _appearanceEditingDirty = MutableStateFlow(false)

    /** True while the Appearance Editor holds unsaved local edits that must not be overwritten by incoming `AvatarAppearance` packets. */
    val isAppearanceEditingDirty: StateFlow<Boolean> = _appearanceEditingDirty.asStateFlow()

    /**
     * Slot-scoped appearance draft invalidation event emitted when individual wearable slots are
     * worn, taken off, or partially updated without a full outfit replacement or session reset.
     */
    data class AppearanceSlotInvalidation(
        val slots: Set<WearableType>,
        val itemIds: Set<UUID> = emptySet(),
    )

    internal val _appearanceDraftResetRevision = MutableStateFlow(0L)

    /**
     * Monotonically incremented whenever a full outfit replacement or session lifecycle reset
     * invalidates all local unsaved appearance drafts.
     */
    val appearanceDraftResetRevision: StateFlow<Long> = _appearanceDraftResetRevision

    internal val _appearanceDraftSlotInvalidations = MutableSharedFlow<AppearanceSlotInvalidation>(
        extraBufferCapacity = 64,
    )

    /**
     * Emits affected wearable slots (and removed item IDs for partially-modified stackable slots)
     * whenever a slot-scoped wear, take-off, or partial outfit change invalidates those slots.
     */
    val appearanceDraftSlotInvalidations: SharedFlow<AppearanceSlotInvalidation> =
        _appearanceDraftSlotInvalidations.asSharedFlow()

    internal fun currentAppearanceDirtyState(): AppearanceDirtyState = synchronized(appearanceDirtyLock) {
        appearanceDirtyState
    }

    fun setDirtyAppearanceLayers(layers: Set<Pair<WearableType, UUID?>>) = shapeAppearanceHandler.setDirtyAppearanceLayers(layers)

    /** Synchronize the active dirty wearable slots from the Appearance Editor draft controller. */
    fun setDirtyAppearanceSlots(slots: Set<WearableType>) {
        setDirtyAppearanceLayers(slots.mapTo(LinkedHashSet()) { it to null })
    }

    fun setAppearanceEditingDirty(dirty: Boolean) = shapeAppearanceHandler.setAppearanceEditingDirty(dirty)
    internal fun clearDirtyAppearanceSlots(
        slots: Set<WearableType>,
        itemIds: Set<UUID> = emptySet(),
    ) = shapeAppearanceHandler.clearDirtyAppearanceSlots(slots, itemIds)
    internal fun resetAppearanceEditingDirty() = shapeAppearanceHandler.resetAppearanceEditingDirty()
    internal fun <T> commitWearableMutation(
        invalidationPolicy: WornWearablesStore.DirtyAppearanceInvalidationPolicy,
        transform: (
            current: Map<WearableType, List<WornWearable>>,
            syncedFromServer: Boolean,
        ) -> WornWearablesStore.MutationDecision<T>,
    ): T = shapeAppearanceHandler.commitWearableMutation(invalidationPolicy, transform)
    internal fun commitWearableUpdateAndTransmit(
        invalidationPolicy: WornWearablesStore.DirtyAppearanceInvalidationPolicy,
        transform: (current: Map<WearableType, List<WornWearable>>) -> Map<WearableType, List<WornWearable>>,
    ): Map<WearableType, List<WornWearable>> = shapeAppearanceHandler.commitWearableUpdateAndTransmit(invalidationPolicy, transform)
    internal fun resolveSelfPreviewVisualParams(
        avatarId: UUID,
        incoming: ByteArray,
    ): ByteArray = shapeAppearanceHandler.resolveSelfPreviewVisualParams(avatarId, incoming)
    internal fun findLoadedWornItem(
        wearableType: WearableType,
        itemId: UUID? = null,
        state: InventoryState = _inventory.value,
    ): InventoryItem? = shapeAppearanceHandler.findLoadedWornItem(wearableType, itemId, state)
    fun wornShapeInventoryItem(state: InventoryState = _inventory.value): InventoryItem? = shapeAppearanceHandler.wornShapeInventoryItem(state)
    fun canModifyWornShape(state: InventoryState = _inventory.value): Boolean = shapeAppearanceHandler.canModifyWornShape(state)

    @JvmName("resolveWearableTargetFolderId")
    internal fun resolveWearableTargetFolderId(
        isBodyPart: Boolean,
        targetFolderId: UUID? = null,
    ): UUID = shapeAppearanceHandler.resolveWearableTargetFolderId(isBodyPart, targetFolderId)
    internal suspend fun cacheWearableAssetBytes(
        wearableType: WearableType?,
        assetId: UUID,
        payload: ByteArray,
        expectedDirGeneration: Long? = null,
    ) = shapeAppearanceHandler.cacheWearableAssetBytes(wearableType, assetId, payload, expectedDirGeneration)
    internal suspend fun persistWearableCopyViaUdp(
        wearableType: WearableType?,
        wearableTypeCode: Int,
        isBodyPart: Boolean,
        wearable: LLWearable,
        name: String,
        description: String,
        targetFolderId: UUID? = null,
        nextOwnerMask: Long? = null,
        groupMask: Long? = null,
        everyoneMask: Long? = null,
    ): Triple<InventoryItem, UUID, LLWearable> = shapeAppearanceHandler.persistWearableCopyViaUdp(wearableType, wearableTypeCode, isBodyPart, wearable, name, description, targetFolderId, nextOwnerMask, groupMask, everyoneMask)
    suspend fun saveAndSyncShape(
        visualParams: ByteArray,
        saveAsNew: Boolean = false,
        newShapeName: String? = null,
    ): Boolean = shapeAppearanceHandler.saveAndSyncShape(visualParams, saveAsNew, newShapeName)
    fun syncAvatarAppearance(visualParams: ByteArray) = shapeAppearanceHandler.syncAvatarAppearance(visualParams)

    /** Currently worn `WearableType.SHAPE` inventory item, or null if no shape is worn or loaded. */
    fun wornShapeItem(): InventoryItem? = findLoadedWornItem(WearableType.SHAPE)

    fun canModifyWornShape(): Boolean = shapeAppearanceHandler.canModifyWornShape()
    suspend fun fetchWornShapeAsset(): LLWearable? = shapeAppearanceHandler.fetchWornShapeAsset()
    internal suspend fun uploadWearableAsset(
        item: InventoryItem,
        payload: ByteArray,
    ): Pair<UUID, Boolean> = shapeAppearanceHandler.uploadWearableAsset(item, payload)
    suspend fun saveWornShapeAs(
        name: String,
        visualParams: ByteArray,
        description: String = "",
    ): ShapeSaveResult = shapeAppearanceHandler.saveWornShapeAs(name, visualParams, description)
    internal fun wearableAssetCacheKey(wearableType: WearableType, assetId: UUID): String = "wearable_${if (wearableType.isBodyPart) "bodypart" else "clothing"}_$assetId"

    suspend fun fetchWearableAsset(assetId: UUID, wearableType: WearableType): LLWearable = shapeAppearanceHandler.fetchWearableAsset(assetId, wearableType)
    suspend fun fetchWornWearable(wearableType: WearableType, itemId: UUID? = null): LLWearable? = shapeAppearanceHandler.fetchWornWearable(wearableType, itemId)
    fun canModifyWearable(wearableType: WearableType, itemId: UUID? = null): Boolean = shapeAppearanceHandler.canModifyWearable(wearableType, itemId)
    fun canSaveWearableInPlace(wearableType: WearableType, itemId: UUID? = null): Boolean = shapeAppearanceHandler.canSaveWearableInPlace(wearableType, itemId)
    suspend fun saveWearableInPlace(
        wearableType: WearableType,
        wearable: LLWearable,
        visualParams: ByteArray? = null,
        itemId: UUID? = null,
    ): UUID = shapeAppearanceHandler.saveWearableInPlace(wearableType, wearable, visualParams, itemId)
    suspend fun saveWearableAsCopy(
        wearableType: WearableType,
        wearable: LLWearable,
        newName: String,
        visualParams: ByteArray? = null,
        targetFolderId: UUID? = null,
        nextOwnerMask: Int = 581632,
        itemId: UUID? = null,
    ): WornWearable = shapeAppearanceHandler.saveWearableAsCopy(wearableType, wearable, newName, visualParams, targetFolderId, nextOwnerMask, itemId)
    fun setLocalHoverHeight(zMeters: Float, syncToGrid: Boolean = true) = shapeAppearanceHandler.setLocalHoverHeight(zMeters, syncToGrid)
    fun updateAgentLanguage(language: String, isPublic: Boolean) = shapeAppearanceHandler.updateAgentLanguage(language, isPublic)
    suspend fun updateAccountMaturity(target: MaturityRating): Result<MaturityRating> = shapeAppearanceHandler.updateAccountMaturity(target)
    suspend fun readNotecard(assetId: UUID): Pair<String, List<SlurlDestination>> = groupNotecardHandler.readNotecard(assetId)
    fun activateGroup(groupId: UUID?) = groupNotecardHandler.activateGroup(groupId)
    fun requestGroupProfile(groupId: UUID) = groupNotecardHandler.requestGroupProfile(groupId)
    suspend fun requestGroupProfileAsync(groupId: UUID): GroupProfile? = groupNotecardHandler.requestGroupProfileAsync(groupId)

    suspend fun joinGroup(groupId: UUID): Boolean = groupNotecardHandler.joinGroup(groupId)
    fun requestGroupNotices(groupId: UUID) = groupNotecardHandler.requestGroupNotices(groupId)
    fun refreshGroupNoticeDigest(throttleMs: Long = UDP_BULK_THROTTLE_MS): Boolean = groupNotecardHandler.refreshGroupNoticeDigest(throttleMs)
    fun cancelGroupNoticeDigestRefresh() = groupNotecardHandler.cancelGroupNoticeDigestRefresh()
    fun requestGroupNoticeBody(noticeId: UUID) = groupNotecardHandler.requestGroupNoticeBody(noticeId)
    fun leaveGroup(groupId: UUID) = groupNotecardHandler.leaveGroup(groupId)
    fun setGroupAcceptNotices(groupId: UUID, acceptNotices: Boolean, listInProfile: Boolean) = groupNotecardHandler.setGroupAcceptNotices(groupId, acceptNotices, listInProfile)
    fun requestGroupTitles(groupId: UUID) = groupNotecardHandler.requestGroupTitles(groupId)
    fun updateGroupTitle(groupId: UUID, roleId: UUID) = groupNotecardHandler.updateGroupTitle(groupId, roleId)
    fun sendGroupNotice(
        groupId: UUID,
        subject: String,
        body: String,
        attachment: InventoryItem? = null,
    ) = groupNotecardHandler.sendGroupNotice(groupId, subject, body, attachment)
    fun requestGroupMembers(groupId: UUID) = groupNotecardHandler.requestGroupMembers(groupId)
    fun requestGroupRoles(groupId: UUID) = groupNotecardHandler.requestGroupRoles(groupId)
    fun inviteGroupMember(groupId: UUID, inviteeId: UUID, roleId: UUID = Messages.NULL_UUID) = groupNotecardHandler.inviteGroupMember(groupId, inviteeId, roleId)
    suspend fun ejectGroupMember(groupId: UUID, ejecteeId: UUID): Boolean = groupNotecardHandler.ejectGroupMember(groupId, ejecteeId)

    /** Returns `true` when the current region advertises the `GroupBanList` capability. */
    fun hasGroupBanListCap(): Boolean = groupAdmin.hasGroupBanListCap()

    /** Fetch the ban list for [groupId] via the `GroupBanList` capability. */
    suspend fun fetchGroupBanList(groupId: UUID): GroupBanListState = groupAdmin.fetchGroupBanList(groupId)

    suspend fun banGroupMembers(
        groupId: UUID,
        agentIds: List<UUID>,
        protectedOwnerIds: Set<UUID> = emptySet(),
    ): Boolean = groupNotecardHandler.banGroupMembers(groupId, agentIds, protectedOwnerIds)

    /** Unban one or more residents from [groupId] via `GroupBanList`. */
    suspend fun unbanGroupMembers(groupId: UUID, agentIds: List<UUID>): Boolean = groupAdmin.unbanGroupMembers(groupId, agentIds)

    /** Request role-to-member mappings for [groupId] (`GroupRoleMembersRequest`, Low 373). */
    fun requestGroupRoleMembers(groupId: UUID) = groupAdmin.requestGroupRoleMembers(groupId)

    fun updateMemberRoles(
        groupId: UUID,
        memberId: UUID,
        addRoleIds: Set<UUID>,
        removeRoleIds: Set<UUID>,
        ownerRoleId: UUID = Messages.NULL_UUID,
        targetIsOwner: Boolean = false,
    ): Boolean = groupNotecardHandler.updateMemberRoles(groupId, memberId, addRoleIds, removeRoleIds, ownerRoleId, targetIsOwner)
    fun createGroupRole(
        groupId: UUID,
        name: String,
        title: String,
        description: String,
        powers: Long,
    ): UUID = groupNotecardHandler.createGroupRole(groupId, name, title, description, powers)
    fun updateGroupRole(
        groupId: UUID,
        roleId: UUID,
        name: String,
        title: String,
        description: String,
        powers: Long,
        updateType: GroupRoleUpdateType = GroupRoleUpdateType.UPDATE_ALL,
    ) = groupNotecardHandler.updateGroupRole(groupId, roleId, name, title, description, powers, updateType)
    fun deleteGroupRole(
        groupId: UUID,
        roleId: UUID,
        ownerRoleId: UUID = Messages.NULL_UUID,
    ): Boolean = groupNotecardHandler.deleteGroupRole(groupId, roleId, ownerRoleId)

    /** Update group charter, insignia, fee, and enrollment flags (`UpdateGroupInfo`, Low 341). */
    fun updateGroupInfo(update: GroupInfoUpdate) = groupAdmin.updateGroupInfo(update)

    suspend fun createGroup(
        name: String,
        charter: String = "",
        showInList: Boolean = true,
        insigniaId: UUID = Messages.NULL_UUID,
        membershipFee: Int = 0,
        openEnrollment: Boolean = false,
        allowPublish: Boolean = true,
        maturePublish: Boolean = false,
    ): CreateGroupResult = groupNotecardHandler.createGroup(name, charter, showInList, insigniaId, membershipFee, openEnrollment, allowPublish, maturePublish)

    /** Request personal owned parcels (`PlacesQuery`, Low 29 with `DFQ_AGENT_OWNED = 0x08`) and refresh `MoneyBalanceRequest`. */
    fun requestMyLand(): UUID = landHoldingsController.requestMyLand()

    /** Record an offline or UI-layer dispatch error on the personal holdings state. */
    fun recordMyLandError(message: String) = landHoldingsController.recordError(message)

    /** Request group-owned parcels via `PlacesQuery` (Low 29, `DFQ_GROUP_OWNED = 0x10`). */
    fun requestGroupParcels(groupId: UUID): UUID = groupLandAccounting.requestGroupParcels(groupId)

    fun recordGroupParcelsError(
        groupId: UUID,
        message: String,
    ) = groupNotecardHandler.recordGroupParcelsError(groupId, message)
    fun setGroupContribution(
        groupId: UUID,
        contribution: Int,
    ): GroupContributionResult = groupNotecardHandler.setGroupContribution(groupId, contribution)
    fun recordGroupAccountingError(
        groupId: UUID,
        subView: GroupAccountingSubView,
        message: String,
        intervalDays: Int = GroupLandAccountingController.DEFAULT_INTERVAL_DAYS,
        currentInterval: Int? = null,
    ) = groupNotecardHandler.recordGroupAccountingError(groupId, subView, message, intervalDays, currentInterval)
    fun requestGroupAccountSummary(
        groupId: UUID,
        intervalDays: Int = GroupLandAccountingController.DEFAULT_INTERVAL_DAYS,
        currentInterval: Int = 0,
    ): UUID? = groupNotecardHandler.requestGroupAccountSummary(groupId, intervalDays, currentInterval)
    fun requestGroupAccountDetails(
        groupId: UUID,
        intervalDays: Int = GroupLandAccountingController.DEFAULT_INTERVAL_DAYS,
        currentInterval: Int = 0,
    ): UUID? = groupNotecardHandler.requestGroupAccountDetails(groupId, intervalDays, currentInterval)
    fun requestGroupAccountTransactions(
        groupId: UUID,
        intervalDays: Int = GroupLandAccountingController.DEFAULT_INTERVAL_DAYS,
        currentInterval: Int = 0,
    ): UUID? = groupNotecardHandler.requestGroupAccountTransactions(groupId, intervalDays, currentInterval)
    fun attachInventoryItemResult(
        item: InventoryItem,
        attachmentPt: Int = Messages.ATTACHMENT_ADD_FLAG,
        add: Boolean = (attachmentPt and Messages.ATTACHMENT_ADD_FLAG) != 0,
    ): OutfitActionResult = groupNotecardHandler.attachInventoryItemResult(item, attachmentPt, add)
    internal fun attachInventoryItemResultInternal(
        item: InventoryItem,
        attachmentPt: Int = Messages.ATTACHMENT_ADD_FLAG,
        add: Boolean = (attachmentPt and Messages.ATTACHMENT_ADD_FLAG) != 0,
        sourceItemId: UUID = item.id,
    ): OutfitActionResult = groupNotecardHandler.attachInventoryItemResultInternal(item, attachmentPt, add, sourceItemId)
    fun attachInventoryItem(
        item: InventoryItem,
        attachmentPt: Int = 0,
        add: Boolean = true,
    ): Boolean = groupNotecardHandler.attachInventoryItem(item, attachmentPt, add)
    fun detachInventoryItemResult(itemId: UUID, attachmentPointName: String = ""): OutfitActionResult = groupNotecardHandler.detachInventoryItemResult(itemId, attachmentPointName)
    internal fun detachInventoryItemInternal(
        itemId: UUID,
        attachmentPointName: String,
        syncCof: Boolean,
        recordOptimisticCofRemoval: Boolean = syncCof,
    ): OutfitActionResult = groupNotecardHandler.detachInventoryItemInternal(itemId, attachmentPointName, syncCof, recordOptimisticCofRemoval)

    /** Detach an attachment back into inventory (or remove a clothing wearable). Respects RLVa `@detach=n` / `@remoutfit=n`. */
    fun detachInventoryItem(itemId: UUID, attachmentPointName: String = ""): Boolean = detachInventoryItemResult(itemId, attachmentPointName).isSuccess

    /**
     * Detach all currently worn attachments (optionally including HUDs when [includeHuds] is true).
     *
     * Scene-resolved attachment roots are batched via [Messages.objectDetach] in chunks of up to
     * [MAX_OBJECT_DETACH_BATCH] (255) local IDs per packet. Unresolved COF attachment links and
     * reconciler-tracked attachments fall back to [Messages.detachAttachmentIntoInv]. Respects RLVa
     * `@detach=n` restrictions and performs a single [CofSyncCoordinator] sync.
     */
    fun detachAllAttachmentsResult(includeHuds: Boolean = false): OutfitActionResult = detachAttachmentsBatchResult(includeBody = true, includeHuds = includeHuds)

    /**
     * Detach all currently worn HUD attachments while keeping body attachments worn.
     *
     * Scene-resolved HUD roots are batched via [Messages.objectDetach] in chunks of up to
     * [MAX_OBJECT_DETACH_BATCH] (255) local IDs per packet. Unresolved COF HUD links and
     * reconciler-tracked HUDs fall back to [Messages.detachAttachmentIntoInv]. Respects RLVa
     * `@detach=n` restrictions and performs a single [CofSyncCoordinator] sync.
     */
    fun detachAllHudsResult(): OutfitActionResult = detachAttachmentsBatchResult(includeBody = false, includeHuds = true)

    internal fun detachAttachmentsBatchResult(
        includeBody: Boolean,
        includeHuds: Boolean,
    ): OutfitActionResult = groupNotecardHandler.detachAttachmentsBatchResult(includeBody, includeHuds)
    fun attachWorldObject(
        localId: Long,
        attachmentPt: Int = 0,
        add: Boolean = true,
        rotation: Quat = Quat.IDENTITY,
    ): Boolean = groupNotecardHandler.attachWorldObject(localId, attachmentPt, add, rotation)
    fun detachSceneObject(localId: Long): Boolean = groupNotecardHandler.detachSceneObject(localId)
    fun detachWornObjectResult(localId: Long, attachmentPointName: String = ""): OutfitActionResult = groupNotecardHandler.detachWornObjectResult(localId, attachmentPointName)
    fun detachWornObject(localId: Long, attachmentPointName: String = ""): Boolean = groupNotecardHandler.detachWornObject(localId, attachmentPointName)
    fun dropSceneObject(localId: Long): Boolean = groupNotecardHandler.dropSceneObject(localId)
    fun dropWornObjectResult(localId: Long, attachmentPointName: String = ""): OutfitActionResult = groupNotecardHandler.dropWornObjectResult(localId, attachmentPointName)
    fun dropInventoryItemResult(itemId: UUID, attachmentPointName: String = ""): OutfitActionResult = groupNotecardHandler.dropInventoryItemResult(itemId, attachmentPointName)
    internal fun expandAttachmentItemIds(itemIds: Set<UUID>): Set<UUID> = groupNotecardHandler.expandAttachmentItemIds(itemIds)
    internal fun findDisplacedAttachmentItemIds(pointId: Int, excludeIds: Set<UUID>): Set<UUID> = groupNotecardHandler.findDisplacedAttachmentItemIds(pointId, excludeIds)
    internal fun isItemLinkedInCof(cofId: UUID, itemId: UUID): Boolean = _inventory.value.items[cofId].orEmpty().any { entry ->
        entry.id == itemId || (entry.assetType == AT_LINK && entry.assetId == itemId)
    }

    internal fun scheduleRegionTransitionAttachmentReconcile(epoch: Long) = groupNotecardHandler.scheduleRegionTransitionAttachmentReconcile(epoch)
    internal fun applyTransitionReconcileOutcome(outcome: AttachmentStateReconciler.TransitionReconcileResult) = groupNotecardHandler.applyTransitionReconcileOutcome(outcome)
    internal fun flushDeferredCofRemovals(additionalItemIds: Set<UUID> = emptySet()) = groupNotecardHandler.flushDeferredCofRemovals(additionalItemIds)

    @JvmName("reconcileAttachmentLifecycle")
    internal fun reconcileAttachmentLifecycle() = groupNotecardHandler.reconcileAttachmentLifecycle()
    fun rezInventoryItemResult(
        item: InventoryItem,
        targetPosition: Vec3? = null,
        rayStart: Vec3? = null,
        rayTargetId: UUID? = null,
        rayEndIsIntersection: Boolean = false,
    ): OutfitActionResult = groupNotecardHandler.rezInventoryItemResult(item, targetPosition, rayStart, rayTargetId, rayEndIsIntersection)
    fun rezInventoryItem(
        item: InventoryItem,
        targetPosition: Vec3? = null,
        rayStart: Vec3? = null,
        rayTargetId: UUID? = null,
        rayEndIsIntersection: Boolean = false,
    ): Vec3 = groupNotecardHandler.rezInventoryItem(item, targetPosition, rayStart, rayTargetId, rayEndIsIntersection)

    @Volatile var allowNoCopyRezRestoreToWorld: Boolean = false
    fun isNoCopyRestoreToWorldBlocked(resolved: InventoryItem, allowNoCopyOverride: Boolean = allowNoCopyRezRestoreToWorld): Boolean = groupNotecardHandler.isNoCopyRestoreToWorldBlocked(resolved, allowNoCopyOverride)
    fun restoreInventoryItemToWorldResult(item: InventoryItem, allowNoCopyOverride: Boolean = allowNoCopyRezRestoreToWorld): OutfitActionResult = groupNotecardHandler.restoreInventoryItemToWorldResult(item, allowNoCopyOverride)
    suspend fun restoreInventoryItemsToWorldResult(items: List<InventoryItem>, allowNoCopyOverride: Boolean = allowNoCopyRezRestoreToWorld, onProgress: (done: Int, total: Int) -> Unit = { _, _ -> }): BulkInventoryResult = groupNotecardHandler.restoreInventoryItemsToWorldResult(items, allowNoCopyOverride, onProgress)
    suspend fun wearFolderOutfitItemsResult(folderId: UUID): OutfitActionResult = groupNotecardHandler.wearFolderOutfitItemsResult(folderId)
    internal fun transmitBatchAttachments(
        attachmentItems: List<InventoryItem>,
        inv: InventoryState,
        recordOptimisticCofAdds: Boolean = false,
        attachmentPointByItemId: Map<UUID, Int> = emptyMap(),
    ): Set<UUID> = groupNotecardHandler.transmitBatchAttachments(
        attachmentItems = attachmentItems,
        inv = inv,
        recordOptimisticCofAdds = recordOptimisticCofAdds,
        attachmentPointByItemId = attachmentPointByItemId,
    )
    fun copyTaskInventoryToFolder(localId: Long, folderId: UUID, itemId: UUID) = groupNotecardHandler.copyTaskInventoryToFolder(localId, folderId, itemId)
    fun sendAnimations(updates: List<Pair<UUID, Boolean>>) = shapeAppearanceHandler.sendAnimations(updates)
    fun playSoundInWorld(soundId: UUID, gain: Float = 1.0f): Boolean = shapeAppearanceHandler.playSoundInWorld(soundId, gain)
    fun setPresence(status: PresenceStatus) = shapeAppearanceHandler.setPresence(status)
    fun setPresenceFromOsDnd(status: PresenceStatus) = shapeAppearanceHandler.setPresenceFromOsDnd(status)
    fun updatePresenceConfig(config: PresenceConfig) = shapeAppearanceHandler.updatePresenceConfig(config)
    internal fun evaluateBackgroundAutoAwayIfConnected() = shapeAppearanceHandler.evaluateBackgroundAutoAwayIfConnected()
    fun recordUserActivity() = shapeAppearanceHandler.recordUserActivity()
    internal fun checkPresenceInactivityNow(): Boolean = shapeAppearanceHandler.checkPresenceInactivityNow()
    internal fun applyPresenceStatusTransition(
        status: PresenceStatus,
        reason: PresenceTransitionReason = PresenceTransitionReason.MANUAL,
    ) = shapeAppearanceHandler.applyPresenceStatusTransition(status, reason)
    internal fun syncPresenceInactivityMonitor(resetActivityClock: Boolean = false) = shapeAppearanceHandler.syncPresenceInactivityMonitor(resetActivityClock)
    internal fun maybeSendPresenceAutoReply(
        m: Incoming.InstantMessage,
        isMuted: Boolean,
        addLocalEcho: Boolean,
    ) = shapeAppearanceHandler.maybeSendPresenceAutoReply(m, isMuted, addLocalEcho)
    internal fun replayPresenceAnimationsIfNeeded() = shapeAppearanceHandler.replayPresenceAnimationsIfNeeded()
    fun answerScriptPermission(prompt: ScriptPermissionPrompt, grant: Boolean) = shapeAppearanceHandler.answerScriptPermission(prompt, grant)
    fun ignoreScriptPermission(prompt: ScriptPermissionPrompt) = shapeAppearanceHandler.ignoreScriptPermission(prompt)
    suspend fun answerExperiencePermission(
        prompt: ExperiencePermissionPrompt,
        decision: ExperiencePermissionDecision,
    ): Result<Unit> = shapeAppearanceHandler.answerExperiencePermission(prompt, decision)
    suspend fun refreshAgentExperiences(force: Boolean = false): Result<Unit> = shapeAppearanceHandler.refreshAgentExperiences(force)
    suspend fun updateAgentExperience(
        experienceId: UUID,
        action: AgentExperienceAction,
    ): Result<Unit> = shapeAppearanceHandler.updateAgentExperience(experienceId, action)
    internal fun onExperiencePermissionRequest(rawPrompt: ExperiencePermissionPrompt) = shapeAppearanceHandler.onExperiencePermissionRequest(rawPrompt)
    suspend fun requestExperienceSummary(experienceId: UUID): ExperienceSummary? = shapeAppearanceHandler.requestExperienceSummary(experienceId)
    internal suspend fun fetchUncachedExperienceSummaries(experienceIds: Collection<UUID>) = shapeAppearanceHandler.fetchUncachedExperienceSummaries(experienceIds)
    internal fun publishExperienceSummariesSnapshot() = shapeAppearanceHandler.publishExperienceSummariesSnapshot()
    suspend fun refreshRegionExperiences(force: Boolean = false): Result<Unit> = shapeAppearanceHandler.refreshRegionExperiences(force)
    suspend fun updateRegionExperiences(
        keyIds: List<UUID>,
        allowedIds: List<UUID>,
        blockedIds: List<UUID>,
    ): Result<Unit> = shapeAppearanceHandler.updateRegionExperiences(keyIds, allowedIds, blockedIds)
    suspend fun findExperiencesByName(
        query: String,
        page: Int = 1,
        pageSize: Int = 20,
    ): Result<List<ExperienceSummary>> = shapeAppearanceHandler.findExperiencesByName(query, page, pageSize)
    fun releaseScriptControls() = shapeAppearanceHandler.releaseScriptControls()
    internal fun clearScriptControlState() = shapeAppearanceHandler.clearScriptControlState()
    internal fun clearFollowCamState() = shapeAppearanceHandler.clearFollowCamState()
    internal fun retainFollowCamObjects(keepIds: Set<UUID>) = shapeAppearanceHandler.retainFollowCamObjects(keepIds)
    internal fun clearFollowCamObjects(killedIds: Set<UUID>) = shapeAppearanceHandler.clearFollowCamObjects(killedIds)
    internal fun collectSurvivingRegionObjectIds(includeSeatedLinkset: Boolean): Set<UUID> = shapeAppearanceHandler.collectSurvivingRegionObjectIds(includeSeatedLinkset)
    internal fun pruneDepartedRegionScriptPrompts(survivingObjectIds: Set<UUID>) = shapeAppearanceHandler.pruneDepartedRegionScriptPrompts(survivingObjectIds)
    internal fun activeFollowCamObjectIds(): Set<UUID> = synchronized(followCamLock) {
        followCamStack.objectIds()
    }

    // ---- Avatar Health Recovery ----------------------------------------------------------------

    /** Live diagnostic counts for the self avatar (active animations, animating objects, captured controls). */
    fun avatarHealthSnapshot(): AvatarHealthSnapshot = avatarHealthCoordinator.snapshot()

    /** Stop all active animations on the self avatar via `AgentAnimation`. */
    fun stopAvatarAnimations(): AvatarHealthActionResult = avatarHealthCoordinator.stopAvatarAnimations()

    /** Stop all active animations, revoke runtime script permissions from animating and granted objects, and release controls. */
    fun stopAnimationsAndRevokePermissions(
        permissionsMask: Int = ScriptPermissionPrompt.ALL_REVOCABLE_PERMISSIONS,
    ): AvatarHealthActionResult = avatarHealthCoordinator.stopAnimationsAndRevokePermissions(permissionsMask)

    /** Stop a single active animation on the self avatar via `AgentAnimation` without touching unrelated animations. */
    fun stopSingleAnimation(animationId: UUID): AvatarHealthActionResult = avatarHealthCoordinator.stopSingleAnimation(animationId)

    fun stopAndRevokeAnimationSource(
        animationId: UUID,
        sourceObjectId: UUID?,
        permissionsMask: Int = ScriptPermissionPrompt.ALL_REVOCABLE_PERMISSIONS,
    ): AvatarHealthActionResult = notificationMuteHandler.stopAndRevokeAnimationSource(animationId, sourceObjectId, permissionsMask)
    fun recentSelfAnimations(): List<SceneStore.RecentAnimationEntry> = notificationMuteHandler.recentSelfAnimations()
    fun requestAnimationSourceMetadata(sourceIds: Collection<UUID>) = notificationMuteHandler.requestAnimationSourceMetadata(sourceIds)

    /** Request fresh object updates for all worn attachments on the self avatar. */
    fun refreshWornAttachments(): AvatarHealthActionResult = avatarHealthCoordinator.refreshAttachments()

    /** Trigger a full Bakes on Mesh and classic wearable appearance rebake. */
    fun forceAvatarAppearanceUpdate(): AvatarHealthActionResult = avatarHealthCoordinator.forceAppearanceUpdate()

    /** Run full one-tap avatar recovery: stop animations, revoke permissions, reset skeleton, refresh attachments, and rebake. */
    fun fullAvatarReset(onResetSkeleton: () -> Unit = {}): AvatarHealthActionResult = avatarHealthCoordinator.fullAvatarReset(onResetSkeleton)

    // ---- Persistent Notification Center & LoadURL ---------------------------------------------

    fun setDoNotDisturb(enabled: Boolean) = notificationMuteHandler.setDoNotDisturb(enabled)
    fun markNotificationRead(id: String) = notificationMuteHandler.markNotificationRead(id)
    fun markAllNotificationsRead() = notificationMuteHandler.markAllNotificationsRead()
    fun dismissNotification(id: String) = notificationMuteHandler.dismissNotification(id)
    fun markWebLinkOpened(id: String) = notificationMuteHandler.markWebLinkOpened(id)
    fun clearReadNotifications() = notificationMuteHandler.clearReadNotifications()
    fun clearReadNotificationsWithSnapshot(): List<NotificationRecord> = notificationMuteHandler.clearReadNotificationsWithSnapshot()
    fun restoreClearedNotifications(removed: List<NotificationRecord>) = notificationMuteHandler.restoreClearedNotifications(removed)
    fun scriptPermissionRefId(prompt: ScriptPermissionPrompt): String = "perm:${prompt.taskId}:${prompt.itemId}:${prompt.questions}"

    fun experiencePermissionRefId(prompt: ExperiencePermissionPrompt): String = "exp_perm:${prompt.experienceId}"

    fun scriptDialogRefId(dialog: ScriptDialog): String = "dlg:${dialog.objectId}:${dialog.channel}:${dialog.receivedAt}"

    internal fun onAlertMessage(
        message: String,
        modal: Boolean,
        senderName: String = "",
        senderId: UUID? = null,
        senderIsObject: Boolean = false,
        extraParams: List<Pair<String, String>> = emptyList(),
    ) = notificationMuteHandler.onAlertMessage(message, modal, senderName, senderId, senderIsObject, extraParams)
    internal fun maybeClearRegionRestartOnHandshake(
        previousRegion: RegionInfo?,
        newRegionName: String,
        newRegionId: UUID?,
    ) = notificationMuteHandler.maybeClearRegionRestartOnHandshake(previousRegion, newRegionName, newRegionId)
    internal fun clearRegionRestartState(resolutionSummary: String) = notificationMuteHandler.clearRegionRestartState(resolutionSummary)
    internal fun onMeanCollisionAlert(collisions: List<MeanCollisionEntry>) = notificationMuteHandler.onMeanCollisionAlert(collisions)
    internal fun isWornHudObject(objectId: UUID): Boolean = notificationMuteHandler.isWornHudObject(objectId)
    internal fun onScriptTeleportRequest(
        objectName: String,
        simName: String,
        simPosition: FloatArray,
        lookAt: FloatArray,
    ) = notificationMuteHandler.onScriptTeleportRequest(objectName, simName, simPosition, lookAt)
    internal fun onLoadUrl(
        objectName: String,
        objectId: UUID,
        ownerId: UUID,
        ownerIsGroup: Boolean,
        message: String,
        url: String,
    ) = notificationMuteHandler.onLoadUrl(objectName, objectId, ownerId, ownerIsGroup, message, url)
    internal fun recordScriptPermissionNotification(prompt: ScriptPermissionPrompt) = notificationMuteHandler.recordScriptPermissionNotification(prompt)
    internal fun recordExperiencePermissionNotification(prompt: ExperiencePermissionPrompt) = notificationMuteHandler.recordExperiencePermissionNotification(prompt)
    internal fun updateExperiencePermissionNotification(prompt: ExperiencePermissionPrompt) = notificationMuteHandler.updateExperiencePermissionNotification(prompt)
    internal fun recordScriptDialogNotification(dialog: ScriptDialog) = notificationMuteHandler.recordScriptDialogNotification(dialog)
    internal fun recordOfferNotification(offer: PendingOffer) = notificationMuteHandler.recordOfferNotification(offer)
    fun recordMissedVoiceCall(call: app.linkpoint.core.voice.IncomingVoiceCall): NotificationRecord = notificationMuteHandler.recordMissedVoiceCall(call)
    internal fun formatGroupNoticeSubtitle(groupName: String, senderName: String): String = notificationMuteHandler.formatGroupNoticeSubtitle(groupName, senderName)
    internal fun recordGroupNoticeNotification(notice: GroupNotice) = notificationMuteHandler.recordGroupNoticeNotification(notice)
    internal fun resolveNotificationsByReference(
        referenceId: String,
        status: NotificationStatus,
        resolutionSummary: String,
    ) = notificationMuteHandler.resolveNotificationsByReference(referenceId, status, resolutionSummary)
    internal fun mutateNotifications(transform: (List<NotificationRecord>) -> List<NotificationRecord>) = notificationMuteHandler.mutateNotifications(transform)
    internal fun restoreNotificationsForAgent(id: UUID) = notificationMuteHandler.restoreNotificationsForAgent(id)
    internal fun expireSessionBoundNotifications() = notificationMuteHandler.expireSessionBoundNotifications()
    // ---- Grid Mute / Block List Sync & Enforcement --------------------------------------------

    internal fun requestMuteListFromServer() = notificationMuteHandler.requestMuteListFromServer()
    internal fun onMuteListUpdate(m: Incoming.MuteListUpdate) = notificationMuteHandler.onMuteListUpdate(m)
    internal fun onUseCachedMuteList(m: Incoming.UseCachedMuteList) = notificationMuteHandler.onUseCachedMuteList(m)
    internal fun onGenericMessage(m: Incoming.GenericMessage) = notificationMuteHandler.onGenericMessage(m)
    internal fun onReplyTaskInventory(m: Incoming.ReplyTaskInventory) = notificationMuteHandler.onReplyTaskInventory(m)
    internal fun onSendXferPacket(m: Incoming.SendXferPacket) = notificationMuteHandler.onSendXferPacket(m)
    fun isMuted(id: UUID?, name: String = "", propertyFlag: Long = 0L): Boolean = notificationMuteHandler.isMuted(id, name, propertyFlag)

    @JvmName("applyMuteEntries")
    internal fun applyMuteEntries(entries: List<MuteEntry>, persistToCache: Boolean) = notificationMuteHandler.applyMuteEntries(entries, persistToCache)
    fun muteEntity(
        id: UUID,
        name: String,
        isObject: Boolean = false,
        flags: Long = MuteFlags.DEFAULT,
        muteType: MuteType? = null,
    ) = notificationMuteHandler.muteEntity(id, name, isObject, flags, muteType)
    fun muteByName(name: String) = notificationMuteHandler.muteByName(name)
    fun unmuteEntity(id: UUID, name: String = "") = notificationMuteHandler.unmuteEntity(id, name)

    /** Unblock a [MuteEntry] directly from the Blocked list manager. */
    fun unmuteEntry(entry: MuteEntry) = unmuteEntity(entry.id, entry.name)

    fun setAlwaysRun(enabled: Boolean) = notificationMuteHandler.setAlwaysRun(enabled)
    internal fun syncSimulatorAlwaysRun() = notificationMuteHandler.syncSimulatorAlwaysRun()

    /** True when the current region advertises the `NewFileAgentInventory` asset upload capability. */
    fun hasUploadCapability(): Boolean = _state.value == ConnectionState.CONNECTED && !_capabilities.value["NewFileAgentInventory"].isNullOrBlank()

    /** True when the current region advertises the `SendPostcard` email postcard capability. */
    fun hasSendPostcardCapability(): Boolean = _state.value == ConnectionState.CONNECTED && !_capabilities.value["SendPostcard"].isNullOrBlank()

    /** True when the active session has valid OpenID web profile credentials for Profile Feed uploads. */
    fun hasProfileFeedSupport(): Boolean = _state.value == ConnectionState.CONNECTED && webProfileCredentials != null

    suspend fun uploadSnapshotToProfileFeed(
        pngBytes: ByteArray,
        caption: String = "",
        includeLocation: Boolean = true,
    ): ProfileFeedUploadResult = notificationMuteHandler.uploadSnapshotToProfileFeed(pngBytes, caption, includeLocation)
    suspend fun sendSnapshotPostcard(
        jpegBytes: ByteArray,
        recipientEmail: String,
        senderName: String = selfName.orEmpty(),
        subject: String = "",
        message: String = "",
        globalPosition: Triple<Double, Double, Double>? = null,
    ) = notificationMuteHandler.sendSnapshotPostcard(jpegBytes, recipientEmail, senderName, subject, message, globalPosition)
    suspend fun requestAssetUploadQuote(
        assetType: String,
        inventoryType: String,
        assetTypeCode: Int,
        invTypeCode: Int,
        typeDefaultFolder: Int,
        name: String,
        description: String = "Uploaded from Linkpoint",
        expectedCost: Int? = null,
        targetFolderId: UUID? = null,
        nextOwnerMask: Int? = null,
        assetResources: Map<String, Any?>? = null,
        groupMask: Int? = null,
        everyoneMask: Int? = null,
    ): AssetUploadQuote = notificationMuteHandler.requestAssetUploadQuote(assetType, inventoryType, assetTypeCode, invTypeCode, typeDefaultFolder, name, description, expectedCost, targetFolderId, nextOwnerMask, assetResources, groupMask, everyoneMask)
    suspend fun uploadWearableAsset(
        name: String,
        wearable: LLWearable,
        description: String = wearable.description.ifBlank { "Uploaded from Linkpoint" },
        targetFolderId: UUID? = null,
        nextOwnerMask: Int? = null,
    ): UUID = notificationMuteHandler.uploadWearableAsset(name, wearable, description, targetFolderId, nextOwnerMask)

    /** Whether a one-time quote still belongs to this connected session/circuit. */
    fun isAssetUploadQuoteCurrent(quote: AssetUploadQuote): Boolean = notificationMuteHandler.isAssetUploadQuoteCurrent(quote)

    suspend fun confirmAssetUpload(
        quote: AssetUploadQuote,
        payload: ByteArray,
        syncFolder: Boolean = true,
        refreshBalanceAfter: Boolean = true,
    ): AssetUploadResult = notificationMuteHandler.confirmAssetUpload(quote, payload, syncFolder, refreshBalanceAfter)
    suspend fun completeAssetUpload(
        quote: AssetUploadQuote,
        payload: ByteArray,
    ): UUID = notificationMuteHandler.completeAssetUpload(quote, payload)
    suspend fun requestTextureUploadQuote(
        name: String,
        description: String = "Uploaded from Linkpoint",
        targetFolderId: UUID? = null,
        nextOwnerMask: Int? = null,
    ): AssetUploadQuote = notificationMuteHandler.requestTextureUploadQuote(name, description, targetFolderId, nextOwnerMask)
    suspend fun requestSnapshotUploadQuote(
        name: String,
        description: String = "Snapshot from Linkpoint",
        targetFolderId: UUID? = null,
        nextOwnerMask: Int? = null,
    ): AssetUploadQuote = notificationMuteHandler.requestSnapshotUploadQuote(name, description, targetFolderId, nextOwnerMask)
    suspend fun requestMeshUploadQuote(
        name: String,
        assetResources: Map<String, Any?>,
        description: String = "Uploaded from Linkpoint",
        targetFolderId: UUID? = null,
        nextOwnerMask: Int? = null,
    ): AssetUploadQuote = notificationMuteHandler.requestMeshUploadQuote(name, assetResources, description, targetFolderId, nextOwnerMask)
    suspend fun requestMeshUploadQuote(
        name: String,
        llMeshBytes: ByteArray,
        description: String = "Uploaded from Linkpoint",
        targetFolderId: UUID? = null,
        nextOwnerMask: Int? = null,
    ): AssetUploadQuote = notificationMuteHandler.requestMeshUploadQuote(name, llMeshBytes, description, targetFolderId, nextOwnerMask)
    suspend fun requestSoundUploadQuote(
        name: String,
        description: String = "Uploaded from Linkpoint",
        targetFolderId: UUID? = null,
        nextOwnerMask: Int? = null,
    ): AssetUploadQuote = notificationMuteHandler.requestSoundUploadQuote(name, description, targetFolderId, nextOwnerMask)
    suspend fun requestAnimationUploadQuote(
        name: String,
        description: String = "Uploaded from Linkpoint",
        targetFolderId: UUID? = null,
        nextOwnerMask: Int? = null,
    ): AssetUploadQuote = notificationMuteHandler.requestAnimationUploadQuote(name, description, targetFolderId, nextOwnerMask)
    suspend fun requestMaterialUploadQuote(
        name: String,
        description: String = "Uploaded from Linkpoint",
        targetFolderId: UUID? = null,
        nextOwnerMask: Int? = null,
    ): AssetUploadQuote = notificationMuteHandler.requestMaterialUploadQuote(name, description, targetFolderId, nextOwnerMask)
    suspend fun requestNotecardUploadQuote(
        name: String,
        description: String = "Uploaded from Linkpoint",
        targetFolderId: UUID? = null,
        nextOwnerMask: Int? = null,
    ): AssetUploadQuote = notificationMuteHandler.requestNotecardUploadQuote(name, description, targetFolderId, nextOwnerMask)
    suspend fun requestScriptUploadQuote(
        name: String,
        description: String = "Uploaded from Linkpoint",
        targetFolderId: UUID? = null,
        nextOwnerMask: Int? = null,
    ): AssetUploadQuote = notificationMuteHandler.requestScriptUploadQuote(name, description, targetFolderId, nextOwnerMask)
    suspend fun uploadTexture(
        name: String,
        imageBytes: ByteArray,
        description: String = "Uploaded from Linkpoint",
        targetFolderId: UUID? = null,
        nextOwnerMask: Int? = null,
        quote: AssetUploadQuote? = null,
    ): UploadedAssetResult = notificationMuteHandler.uploadTexture(name, imageBytes, description, targetFolderId, nextOwnerMask, quote)
    suspend fun uploadMeshModel(
        name: String,
        llMeshBytes: ByteArray,
        description: String = "Uploaded from Linkpoint",
        targetFolderId: UUID? = null,
        nextOwnerMask: Int? = null,
        quote: AssetUploadQuote? = null,
        assetResources: Map<String, Any?>? = null,
    ): UploadedAssetResult = notificationMuteHandler.uploadMeshModel(name, llMeshBytes, description, targetFolderId, nextOwnerMask, quote, assetResources)
    suspend fun uploadSoundAsset(
        name: String,
        wavBytes: ByteArray,
        description: String = "Uploaded from Linkpoint",
        targetFolderId: UUID? = null,
        nextOwnerMask: Int? = null,
        quote: AssetUploadQuote? = null,
    ): UploadedAssetResult = notificationMuteHandler.uploadSoundAsset(name, wavBytes, description, targetFolderId, nextOwnerMask, quote)
    suspend fun uploadAnimationAsset(
        name: String,
        animBytes: ByteArray,
        description: String = "Uploaded from Linkpoint",
        targetFolderId: UUID? = null,
        nextOwnerMask: Int? = null,
        quote: AssetUploadQuote? = null,
    ): UploadedAssetResult = notificationMuteHandler.uploadAnimationAsset(name, animBytes, description, targetFolderId, nextOwnerMask, quote)
    suspend fun uploadMaterialAsset(
        name: String,
        gltfMaterialBytes: ByteArray,
        description: String = "Uploaded from Linkpoint",
        targetFolderId: UUID? = null,
        nextOwnerMask: Int? = null,
        quote: AssetUploadQuote? = null,
    ): UploadedAssetResult = notificationMuteHandler.uploadMaterialAsset(name, gltfMaterialBytes, description, targetFolderId, nextOwnerMask, quote)
    suspend fun uploadNotecardAsset(
        name: String,
        notecardBytes: ByteArray,
        description: String = "Uploaded from Linkpoint",
        targetFolderId: UUID? = null,
        nextOwnerMask: Int? = null,
        quote: AssetUploadQuote? = null,
    ): UploadedAssetResult = notificationMuteHandler.uploadNotecardAsset(name, notecardBytes, description, targetFolderId, nextOwnerMask, quote)
    suspend fun uploadScriptAsset(
        name: String,
        scriptBytes: ByteArray,
        description: String = "Uploaded from Linkpoint",
        targetFolderId: UUID? = null,
        nextOwnerMask: Int? = null,
        quote: AssetUploadQuote? = null,
    ): UploadedAssetResult = notificationMuteHandler.uploadScriptAsset(name, scriptBytes, description, targetFolderId, nextOwnerMask, quote)
    suspend fun saveSettingsAsset(
        name: String,
        settingsXml: String,
        targetFolderId: UUID? = null,
    ): UploadedAssetResult = notificationMuteHandler.saveSettingsAsset(name, settingsXml, targetFolderId)
    fun setPreviewDayCycle(dayCycle: Map<String, Any?>, dayLength: Double = 14400.0, scrubFraction: Double = 0.5) = notificationMuteHandler.setPreviewDayCycle(dayCycle, dayLength, scrubFraction)
    suspend fun applyEnvironmentToGrid(
        sky: Sky,
        water: Water,
        parcelLocalId: Int? = null,
        dayLength: Double = 14400.0,
        dayCycleOverride: Map<String, Any?>? = null,
        dayOffset: Double = 0.0,
    ) = notificationMuteHandler.applyEnvironmentToGrid(sky, water, parcelLocalId, dayLength, dayCycleOverride, dayOffset)

    suspend fun applySettingsAssetLocally(assetId: UUID): ParsedEnvironmentSettings? = notificationMuteHandler.applySettingsAssetLocally(assetId)
    suspend fun applySettingsAssetToGrid(
        assetId: UUID,
        parcelLocalId: Int? = null,
    ): ParsedEnvironmentSettings = notificationMuteHandler.applySettingsAssetToGrid(assetId, parcelLocalId)
    // ---- Build Studio, Prim Shape, TextureEntry, Task Inventory, & LSL Script Editor -----------

    internal fun onSceneObjectsUpdatedForPostRezPermissions() = buildStudioHandler.onSceneObjectsUpdated()
    internal fun clearPendingPostRezPermissions() = buildStudioHandler.clearPendingPostRezPermissions()

    /**
     * Rez a new primitive 2 meters ahead of the avatar using [preset]'s curve parameters.
     *
     * Respects RLVa `@rez=n` restrictions; emits [SessionNoticeReason.RlvaRezRestricted] and
     * returns `false` without transmitting a packet when restricted.
     */
    fun rezPrim(preset: PrimPreset): Boolean = rezPrim(preset = preset, addFlags = 0L) != null

    fun rezPrim(preset: PrimPreset, addFlags: Long): Vec3? = buildStudioHandler.rezPrim(preset, addFlags)
    fun duplicateObject(localId: Long, offset: Vec3 = Vec3(0.5f, 0f, 0f)): Boolean = buildStudioHandler.duplicateObject(localId, offset)
    fun linkObjects(localIds: List<Long>) = buildStudioHandler.linkObjects(localIds)
    fun delinkObjects(localIds: List<Long>) = buildStudioHandler.delinkObjects(localIds)
    fun updateObjectPermissions(
        localId: Long,
        field: Int,
        set: Boolean,
        mask: Long,
        override: Boolean = false,
    ) = buildStudioHandler.updateObjectPermissions(localId, field, set, mask, override)
    fun updateObjectClickAction(localId: Long, clickAction: Int) = buildStudioHandler.updateObjectClickAction(localId, clickAction)
    fun updateObjectMaterial(localId: Long, material: Int) = buildStudioHandler.updateObjectMaterial(localId, material)
    fun setObjectGroup(localId: Long, groupId: UUID) = buildStudioHandler.setObjectGroup(localId, groupId)
    fun deedObjectToGroup(localId: Long, groupId: UUID) = buildStudioHandler.deedObjectToGroup(localId, groupId)
    fun setObjectPermissionMask(
        localId: Long,
        field: Int,
        newMask: Long,
        previousMask: Long,
    ) = buildStudioHandler.setObjectPermissionMask(localId, field, newMask, previousMask)
    fun updateObjectFlags(
        localId: Long,
        usePhysics: Boolean,
        isTemporary: Boolean,
        isPhantom: Boolean,
        castShadows: Boolean,
    ) = buildStudioHandler.updateObjectFlags(localId, usePhysics, isTemporary, isPhantom, castShadows)
    fun updateObjectSale(localId: Long, saleType: Int, salePrice: Int) = buildStudioHandler.updateObjectSale(localId, saleType, salePrice)
    fun updateObjectShape(localId: Long, params: PrimParams) = buildStudioHandler.updateObjectShape(localId, params)
    fun updateObjectTextureEntry(localId: Long, textureEntry: TextureEntry) = buildStudioHandler.updateObjectTextureEntry(localId, textureEntry)
    fun applyLocalTextureOverride(
        localId: Long,
        faceIdx: Int,
        localTextureId: UUID,
    ): Boolean = buildStudioHandler.applyLocalTextureOverride(localId, faceIdx, localTextureId)
    fun clearLocalTextureOverride(localId: Long, faceIdx: Int) = buildStudioHandler.clearLocalTextureOverride(localId, faceIdx)
    fun applyLocalBomOverride(
        bakedSlot: Int,
        localTextureId: UUID,
    ): Boolean = buildStudioHandler.applyLocalBomOverride(bakedSlot, localTextureId)
    fun clearLocalBomOverride(bakedSlot: Int): Boolean = buildStudioHandler.clearLocalBomOverride(bakedSlot)
    fun removeLocalTexture(localTextureId: UUID) = buildStudioHandler.removeLocalTexture(localTextureId)
    fun handleStudioLocalTexturesEvicted(evictedIds: Collection<UUID>) = buildStudioHandler.handleStudioLocalTexturesEvicted(evictedIds)
    fun trimLocalTextures(aggressive: Boolean): List<UUID> = buildStudioHandler.trimLocalTextures(aggressive)
    fun applyLocalPbrMaterialOverride(
        localId: Long,
        faceIdx: Int,
        localMaterialId: UUID,
    ): Boolean = buildStudioHandler.applyLocalPbrMaterialOverride(localId, faceIdx, localMaterialId)
    fun clearLocalPbrMaterialOverride(localId: Long, faceIdx: Int) = buildStudioHandler.clearLocalPbrMaterialOverride(localId, faceIdx)
    fun removeLocalPbrMaterial(localMaterialId: UUID): List<UUID> = buildStudioHandler.removeLocalPbrMaterial(localMaterialId)
    fun promoteLocalPbrMaterialToServerAsset(
        localMaterialId: UUID,
        serverMaterialAssetId: UUID,
    ): Pair<List<UUID>, List<app.linkpoint.core.image.LocalPbrFacePromotion>> = buildStudioHandler.promoteLocalPbrMaterialToServerAsset(localMaterialId, serverMaterialAssetId)
    internal fun restoreLocalPbrFaces(restores: List<app.linkpoint.core.image.LocalPbrFaceRestore>) = buildStudioHandler.restoreLocalPbrFaces(restores)
    internal fun restoreLocalTextureFaces(restores: List<app.linkpoint.core.image.LocalTextureFaceRestore>) = buildStudioHandler.restoreLocalTextureFaces(restores)
    fun promoteLocalTextureToServerAsset(
        localTextureId: UUID,
        serverAssetId: UUID,
    ): PromotionDispatchStatus = buildStudioHandler.promoteLocalTextureToServerAsset(localTextureId, serverAssetId)

    /** Clear transient online prim-face and BoM local texture bindings without deleting [studioLocalAssets]. */
    fun clearLocalTextureBindings(): Set<UUID> = localTextures.clearFaceBindings()

    /** Clear all session-scoped local textures and return their synthetic UUIDs for GPU eviction. */
    fun clearLocalTextures(): Set<UUID> = localTextures.clear()

    fun updateObjectLight(localId: Long, params: LightParams?) = buildStudioHandler.updateObjectLight(localId, params)
    fun updateObjectLightImage(localId: Long, params: LightImageParams?) = buildStudioHandler.updateObjectLightImage(localId, params)
    fun updateObjectSculpt(localId: Long, sculpt: SculptInfo?) = buildStudioHandler.updateObjectSculpt(localId, sculpt)
    fun updateObjectFlexible(localId: Long, params: FlexibleParams?) = buildStudioHandler.updateObjectFlexible(localId, params)
    fun updateObjectReflectionProbe(localId: Long, params: ReflectionProbeParams?) = buildStudioHandler.updateObjectReflectionProbe(localId, params)
    fun updateObjectAnimesh(localId: Long, enabled: Boolean) = buildStudioHandler.updateObjectAnimesh(localId, enabled)
    suspend fun requestObjectPhysicsData(objectId: UUID): ObjectPhysicsData? = buildStudioHandler.requestObjectPhysicsData(objectId)

    suspend fun requestObjectPhysicsDataBatch(objectIds: List<UUID>): Map<UUID, ObjectPhysicsData> = buildStudioHandler.requestObjectPhysicsDataBatch(objectIds)
    suspend fun requestObjectCostResult(objectId: UUID): CapabilityResourceResult<ObjectCostData> = buildStudioHandler.requestObjectCostResult(objectId)

    suspend fun requestObjectCostsBatch(
        objectIds: Collection<UUID>,
        chunkSize: Int = ViewerSessionBuildStudioHandler.DEFAULT_OBJECT_COST_BATCH_CHUNK_SIZE,
        maxConcurrency: Int = ViewerSessionBuildStudioHandler.DEFAULT_OBJECT_COST_BATCH_CONCURRENCY,
        interChunkDelayMs: Long = ViewerSessionBuildStudioHandler.DEFAULT_OBJECT_COST_BATCH_DELAY_MS,
        forceRefresh: Boolean = false,
        onProgress: (app.linkpoint.core.scene.BatchObjectCostProgress) -> Unit = {},
    ): CapabilityResourceResult<Map<UUID, ObjectCostData>> = buildStudioHandler.requestObjectCostsBatch(
        objectIds = objectIds,
        chunkSize = chunkSize,
        maxConcurrency = maxConcurrency,
        interChunkDelayMs = interChunkDelayMs,
        forceRefresh = forceRefresh,
        onProgress = onProgress,
    )

    suspend fun requestAttachmentResources(): CapabilityResourceResult<AttachmentResourcesReport> = buildStudioHandler.requestAttachmentResources()
    suspend fun resolveParcelIdForLandResources(parcel: ParcelInfo? = _parcel.value): UUID? = buildStudioHandler.resolveParcelIdForLandResources(parcel)
    suspend fun requestLandResources(parcelId: UUID): CapabilityResourceResult<LandResourcesReport> = buildStudioHandler.requestLandResources(parcelId)
    suspend fun requestCurrentParcelLandResources(): CapabilityResourceResult<LandResourcesReport> = buildStudioHandler.requestCurrentParcelLandResources()
    fun updateObjectPhysics(localId: Long, physics: ObjectPhysicsData) = buildStudioHandler.updateObjectPhysics(localId, physics)
    fun requestTaskInventory(localId: Long) = buildStudioHandler.requestTaskInventory(localId)
    internal fun scriptAssetCacheKey(assetId: UUID): String = "$LSL_SCRIPT_CACHE_KEY_PREFIX$assetId"

    internal fun scheduleTaskInventoryRefresh(
        localId: Long,
        expectedCircuit: Circuit,
        reqAgentId: UUID = agentId,
        reqSessionId: UUID = sessionId,
        delayMs: Long = TASK_INVENTORY_REFRESH_DELAY_MS,
    ) = buildStudioHandler.scheduleTaskInventoryRefresh(localId, expectedCircuit, reqAgentId, reqSessionId, delayMs)
    fun createTaskScript(
        localId: Long,
        name: String = "New Script",
        enabled: Boolean = true,
    ) = buildStudioHandler.createTaskScript(localId, name, enabled)
    fun copyInventoryToTask(localId: Long, item: InventoryItem) = buildStudioHandler.copyInventoryToTask(localId, item)
    fun updateTaskInventoryItemPermissions(
        localId: Long,
        objectId: UUID,
        item: TaskInventoryItem,
        desiredNextOwnerMask: Long,
    ) = buildStudioHandler.updateTaskInventoryItemPermissions(localId, objectId, item, desiredNextOwnerMask)
    fun removeTaskInventoryItem(localId: Long, objectId: UUID, itemId: UUID) = buildStudioHandler.removeTaskInventoryItem(localId, objectId, itemId)
    fun queryScriptRunning(objectId: UUID, itemId: UUID) = buildStudioHandler.queryScriptRunning(objectId, itemId)
    fun setScriptRunning(objectId: UUID, itemId: UUID, running: Boolean) = buildStudioHandler.setScriptRunning(objectId, itemId, running)
    fun resetScript(objectId: UUID, itemId: UUID) = buildStudioHandler.resetScript(objectId, itemId)
    suspend fun fetchAssetText(assetId: UUID, assetType: Int): String = buildStudioHandler.fetchAssetText(assetId, assetType)
    suspend fun fetchRawTextureBytesForExport(textureId: UUID): ByteArray? = buildStudioHandler.fetchRawTextureBytesForExport(textureId)
    suspend fun fetchRawAssetBytesForExport(assetId: UUID, assetType: Int): ByteArray? = buildStudioHandler.fetchRawAssetBytesForExport(assetId, assetType)
    suspend fun fetchTaskAssetBytes(
        taskId: UUID,
        itemId: UUID,
        assetType: Int = 10,
        ownerId: UUID? = null,
        assetId: UUID? = null,
    ): ByteArray = buildStudioHandler.fetchTaskAssetBytes(taskId, itemId, assetType, ownerId, assetId)
    suspend fun fetchTaskAssetText(
        taskId: UUID,
        itemId: UUID,
        assetType: Int = 10,
        ownerId: UUID? = null,
        assetId: UUID? = null,
    ): String = buildStudioHandler.fetchTaskAssetText(taskId, itemId, assetType, ownerId, assetId)
    suspend fun fetchTaskNotecard(
        taskId: UUID,
        itemId: UUID,
        ownerId: UUID? = null,
        assetId: UUID? = null,
    ): ParsedNotecard = buildStudioHandler.fetchTaskNotecard(taskId, itemId, ownerId, assetId)
    internal suspend fun fetchLandmarkAssetBytes(assetId: UUID, timeoutMs: Int): ByteArray = buildStudioHandler.fetchLandmarkAssetBytes(assetId, timeoutMs)
    internal fun cancelMapLandmarkResolutionJobs() = buildStudioHandler.cancelMapLandmarkResolutionJobs()
    internal fun cancelInFlightLandmarkFetches() = buildStudioHandler.cancelInFlightLandmarkFetches()

    /**
     * Provider for the active Firestorm-compatible LSL preprocessor configuration.
     * Defaults to disabled until wired by the viewer host.
     */
    @Volatile
    var lslPreprocessorConfigProvider: () -> LslPreprocessorConfig = { LslPreprocessorConfig() }

    /**
     * Optional platform reader (e.g. Android SAF document tree) for local `#include` files
     * when a local include folder is configured.
     */
    @Volatile
    var lslLocalIncludeReader: (suspend (folderUri: String, includeName: String) -> String?)? = null

    suspend fun preprocessLslScript(
        source: String,
        scriptName: String,
        assetId: UUID? = null,
        config: LslPreprocessorConfig = lslPreprocessorConfigProvider(),
    ): LslPreprocessorResult = buildStudioHandler.preprocessLslScript(source, scriptName, assetId, config)
    suspend fun saveTaskScript(
        taskId: UUID,
        itemId: UUID,
        source: String,
        target: ScriptTarget = ScriptTarget.MONO,
        running: Boolean = true,
        scriptName: String? = null,
        preprocess: Boolean = true,
        preprocessorConfig: LslPreprocessorConfig? = null,
    ): ScriptCompileResult = buildStudioHandler.saveTaskScript(taskId, itemId, source, target, running, scriptName, preprocess, preprocessorConfig)
    suspend fun recompileTaskScripts(
        taskId: UUID,
        scripts: List<TaskInventoryItem>,
        target: ScriptTarget,
        onProgress: (BulkScriptRecompileProgress) -> Unit = {},
    ): BulkScriptRecompileProgress = buildStudioHandler.recompileTaskScripts(taskId, scripts, target, onProgress)
    suspend fun saveTaskScript(
        taskId: UUID,
        itemId: UUID,
        source: String,
        isMono: Boolean,
        running: Boolean = true,
    ): ScriptCompileResult = buildStudioHandler.saveTaskScript(taskId, itemId, source, isMono, running)
    suspend fun saveAgentScript(
        itemId: UUID,
        source: String,
        target: ScriptTarget = ScriptTarget.MONO,
        scriptName: String? = null,
        preprocess: Boolean = true,
        preprocessorConfig: LslPreprocessorConfig? = null,
    ): ScriptCompileResult = buildStudioHandler.saveAgentScript(itemId, source, target, scriptName, preprocess, preprocessorConfig)
    suspend fun saveAgentScript(
        itemId: UUID,
        source: String,
        isMono: Boolean,
    ): ScriptCompileResult = buildStudioHandler.saveAgentScript(itemId, source, isMono)
    // ---- Outfits & Bakes on Mesh (Rebake & Save Outfit) ----------------------------------------

    fun rebakeAvatarTextures() = outfitAppearanceHandler.rebakeAvatarTextures()
    suspend fun saveCurrentOutfitResult(outfitName: String): SaveOutfitResult = outfitAppearanceHandler.saveCurrentOutfitResult(outfitName)
    suspend fun saveCurrentOutfitAs(outfitName: String): UUID? = outfitAppearanceHandler.saveCurrentOutfitAs(outfitName)
    suspend fun updateCurrentOutfitInPlace(targetFolderId: UUID): OutfitActionResult = outfitAppearanceHandler.updateCurrentOutfitInPlace(targetFolderId)
    // ---- Profile Updates, Picks, Classifieds, Private Notes, Estate & Parcel Actions -----------

    fun updateOwnProfile(
        about: String,
        profileUrl: String,
        imageId: UUID?,
        flAbout: String = "",
        flImageId: UUID? = null,
        allowPublish: Boolean = true,
        maturePublish: Boolean = false,
    ) = profileLandMapHandler.updateOwnProfile(about, profileUrl, imageId, flAbout, flImageId, allowPublish, maturePublish)
    suspend fun requestAvatarPicks(avatarId: UUID): List<AvatarPickSummary> = profileLandMapHandler.requestAvatarPicks(avatarId)
    suspend fun requestPickDetail(avatarId: UUID, pickId: UUID): AvatarPickDetail? = profileLandMapHandler.requestPickDetail(avatarId, pickId)
    fun savePick(
        name: String,
        description: String,
        pickId: UUID = UUID.randomUUID(),
        posGlobal: Triple<Double, Double, Double>? = null,
        parcelId: UUID? = null,
        snapshotId: UUID? = null,
    ): UUID = profileLandMapHandler.savePick(name, description, pickId, posGlobal, parcelId, snapshotId)
    fun deletePick(pickId: UUID) = profileLandMapHandler.deletePick(pickId)
    suspend fun requestAvatarClassifieds(avatarId: UUID): List<AvatarClassifiedSummary> = profileLandMapHandler.requestAvatarClassifieds(avatarId)
    suspend fun requestClassifiedDetail(classifiedId: UUID): AvatarClassifiedDetail? = profileLandMapHandler.requestClassifiedDetail(classifiedId)
    suspend fun requestParcelInfo(parcelId: UUID): ParcelDirectoryInfo? = profileLandMapHandler.requestParcelInfo(parcelId)
    suspend fun teleportToParcel(parcelId: UUID): Boolean = profileLandMapHandler.teleportToParcel(parcelId)
    suspend fun teleportToParcel(parcel: GroupParcelInfo): Boolean = profileLandMapHandler.teleportToParcel(parcel)
    suspend fun requestEventInfo(eventId: Long): EventDirectoryInfo? = profileLandMapHandler.requestEventInfo(eventId)
    fun requestMapBlocks(minX: Int, maxX: Int, minY: Int, maxY: Int) = profileLandMapHandler.requestMapBlocks(minX, maxX, minY, maxY)
    suspend fun resolveRegionNameByGridCoords(gridX: Int, gridY: Int, timeoutMs: Long = 3_000L): String? = profileLandMapHandler.resolveRegionNameByGridCoords(gridX, gridY, timeoutMs)
    internal fun scheduleFavoriteLandmarksResolution(
        landmarks: List<InventoryItem>,
        favoritesLoaded: Boolean,
        viewerAssetCap: String,
    ) = profileLandMapHandler.scheduleFavoriteLandmarksResolution(landmarks, favoritesLoaded, viewerAssetCap)
    fun requestMapBlocksForViewport(
        minX: Int,
        maxX: Int,
        minY: Int,
        maxY: Int,
        centerX: Float = (minX + maxX) / 2f,
        centerY: Float = (minY + maxY) / 2f,
        forceRefresh: Boolean = false,
    ): Int = profileLandMapHandler.requestMapBlocksForViewport(minX, maxX, minY, maxY, centerX, centerY, forceRefresh)
    fun requestRegionMapItems(
        regionHandle: Long,
        itemTypes: List<Int> = MapItemType.DEFAULT_SIM_INFO_TYPES,
        forceRefresh: Boolean = false,
    ): Int = profileLandMapHandler.requestRegionMapItems(regionHandle, itemTypes, forceRefresh)
    suspend fun fetchLandmarkAsset(assetId: UUID): app.linkpoint.core.tools.LandmarkAssetData? = profileLandMapHandler.fetchLandmarkAsset(assetId)
    fun resolveLandmarksForMap(forceRefresh: Boolean = false) = profileLandMapHandler.resolveLandmarksForMap(forceRefresh)
    internal fun enrichResolvedLandmarksFromBlocks(blocks: List<MapBlockInfo>) = profileLandMapHandler.enrichResolvedLandmarksFromBlocks(blocks)
    suspend fun searchRegionsByName(query: String, timeoutMs: Long = 8_000L): List<MapBlockInfo> = profileLandMapHandler.searchRegionsByName(query, timeoutMs)
    internal fun seedCurrentRegionMapBlock() = profileLandMapHandler.seedCurrentRegionMapBlock()
    internal fun scheduleMapStateFlush() = profileLandMapHandler.scheduleMapStateFlush()

    /**
     * Immediately publish any coalesced World Map state (`mapBlocks`, `mapItems`).
     * Invoked automatically on the coalescing window; also callable from deterministic unit tests.
     */
    fun flushPendingMapState() {
        flushPendingMapState(fromScheduledJob = false)
    }

    internal fun flushPendingMapState(fromScheduledJob: Boolean) = profileLandMapHandler.flushPendingMapState(fromScheduledJob)
    internal fun cancelMapStateFlushIfIdle() = profileLandMapHandler.cancelMapStateFlushIfIdle()
    internal fun resetMapStateCoalescing() = profileLandMapHandler.resetMapStateCoalescing()
    fun saveClassified(
        name: String,
        description: String,
        classifiedId: UUID = UUID.randomUUID(),
        priceForListing: Int = 50,
        category: Long = 1L,
        classifiedFlags: Int = 0,
        posGlobal: Triple<Double, Double, Double>? = null,
        parcelId: UUID? = null,
        snapshotId: UUID? = null,
    ): UUID = profileLandMapHandler.saveClassified(name, description, classifiedId, priceForListing, category, classifiedFlags, posGlobal, parcelId, snapshotId)
    fun deleteClassified(classifiedId: UUID) = profileLandMapHandler.deleteClassified(classifiedId)
    suspend fun requestAvatarNotes(avatarId: UUID): String? = profileLandMapHandler.requestAvatarNotes(avatarId)
    fun updateAvatarNotes(avatarId: UUID, notes: String) = profileLandMapHandler.updateAvatarNotes(avatarId, notes)
    fun requestEstateCovenant() = profileLandMapHandler.requestEstateCovenant()
    fun requestLandStat(
        reportType: LandStatReportType,
        requestFlags: Long = LandStatRequestFlags.NONE,
        filter: String = "",
        parcelLocalId: Int = 0,
    ) = profileLandMapHandler.requestLandStat(reportType, requestFlags, filter, parcelLocalId)
    fun returnLandStatTask(
        taskId: UUID,
        taskLocalId: Long = 0L,
        parcelLocalId: Int = _parcel.value?.localId ?: 0,
    ): Boolean = profileLandMapHandler.returnLandStatTask(taskId, taskLocalId, parcelLocalId)
    internal fun clearLandStatState() = profileLandMapHandler.clearLandStatState()
    fun sendEstateOwnerMessage(method: String, params: List<String> = emptyList()) = profileLandMapHandler.sendEstateOwnerMessage(method, params)
    fun freezeParcelUser(targetId: UUID, unfreeze: Boolean = false): Boolean = profileLandMapHandler.freezeParcelUser(targetId, unfreeze)
    fun ejectParcelUser(targetId: UUID, banFromParcel: Boolean = false): Boolean = profileLandMapHandler.ejectParcelUser(targetId, banFromParcel)
    fun requestRegionInfo() = profileLandMapHandler.requestRegionInfo()
    fun requestEstateInfo() = profileLandMapHandler.requestEstateInfo()

    /** Request live `TelehubInfo` (`Low 10`) status via `EstateOwnerMessage("telehub", ["info ui"])`. */
    fun requestTelehubInfo() = requestTelehubInfoInternal()

    /** Connect an in-world object as the region's Telehub via `EstateOwnerMessage("telehub", ["connect", objectId])`. */
    fun connectTelehub(objectId: UUID) = connectTelehubInternal(objectId)

    /** Disconnect the region's active Telehub via `EstateOwnerMessage("telehub", ["delete"])`. */
    fun disconnectTelehub() = disconnectTelehubInternal()

    /** Add a Telehub spawnpoint from an in-world object via `EstateOwnerMessage("telehub", ["spawnpoint add", objectId])`. */
    fun addTelehubSpawnPoint(objectId: UUID) = addTelehubSpawnPointInternal(objectId)

    /** Remove a Telehub spawnpoint by 0-based index via `EstateOwnerMessage("telehub", ["spawnpoint remove", index])`. */
    fun removeTelehubSpawnPoint(index: Int) = removeTelehubSpawnPointInternal(index)

    fun updateEstateAccess(flags: Int, targetId: UUID) = profileLandMapHandler.updateEstateAccess(flags, targetId)
    fun setRegionInfo(
        blockTerraform: Boolean,
        blockFly: Boolean,
        allowDamage: Boolean,
        allowLandResell: Boolean,
        agentLimit: Int,
        objectBonus: Float,
        simAccess: Int,
        restrictPushObject: Boolean,
        allowParcelChanges: Boolean,
    ) = profileLandMapHandler.setRegionInfo(blockTerraform, blockFly, allowDamage, allowLandResell, agentLimit, objectBonus, simAccess, restrictPushObject, allowParcelChanges)
    fun setRegionDebug(
        disableScripts: Boolean,
        disableCollisions: Boolean,
        disablePhysics: Boolean,
    ) = profileLandMapHandler.setRegionDebug(disableScripts, disableCollisions, disablePhysics)

    /** True when the connected simulator advertised the `ModifyRegion` capability for PBR terrain materials. */
    val hasModifyRegionCapability: Boolean
        get() = !_capabilities.value["ModifyRegion"].isNullOrBlank()

    fun setTerrainDetailTextures(textureIds: List<UUID>) = profileLandMapHandler.setTerrainDetailTextures(textureIds)
    fun setTerrainElevationRanges(
        startHeights: FloatArray,
        heightRanges: FloatArray,
    ) = profileLandMapHandler.setTerrainElevationRanges(startHeights, heightRanges)
    fun commitTerrainTextures() = profileLandMapHandler.commitTerrainTextures()
    fun bakeTerrain() = profileLandMapHandler.bakeTerrain()
    suspend fun downloadTerrainRaw(
        filename: String = defaultTerrainRawFilename(),
        onProgress: (receivedBytes: Int, totalBytes: Int?) -> Unit = { _, _ -> },
    ): ByteArray = profileLandMapHandler.downloadTerrainRaw(filename, onProgress)
    suspend fun uploadTerrainRaw(
        payload: ByteArray,
        filename: String = defaultTerrainRawFilename(),
        onProgress: (sentBytes: Int, totalBytes: Int) -> Unit = { _, _ -> },
    ) = profileLandMapHandler.uploadTerrainRaw(payload, filename, onProgress)
    internal fun defaultTerrainRawFilename(): String = "terrain_${UUID.randomUUID().toString().take(8)}.raw"

    internal fun onInitiateDownload(m: Incoming.InitiateDownload) = profileLandMapHandler.onInitiateDownload(m)
    internal fun onTerrainDownloadSendXferPacket(
        xfer: ActiveTerrainDownloadXfer,
        m: Incoming.SendXferPacket,
    ) = profileLandMapHandler.onTerrainDownloadSendXferPacket(xfer, m)
    internal fun onTerrainUploadRequestXfer(m: Incoming.RequestXfer): Boolean = profileLandMapHandler.onTerrainUploadRequestXfer(m)
    internal fun onTerrainUploadConfirmXferPacket(m: Incoming.ConfirmXferPacket): Boolean = profileLandMapHandler.onTerrainUploadConfirmXferPacket(m)
    internal fun onTerrainAbortXfer(m: Incoming.AbortXfer) = profileLandMapHandler.onTerrainAbortXfer(m)
    fun hasModifyRegionCapability(): Boolean = !_capabilities.value["ModifyRegion"].isNullOrBlank()

    fun setRegionTerrainTextures(textureIds: List<UUID>) = setRegionTerrainTexturesInternal(textureIds)

    fun setRegionTerrainHeights(startHeights: FloatArray, heightRanges: FloatArray) = setRegionTerrainHeightsInternal(startHeights, heightRanges)

    fun commitRegionTerrainTextures() = sendEstateOwnerMessage(method = "texturecommit", params = emptyList())

    fun applyRegionTerrainTexturesAndHeights(
        textureIds: List<UUID>,
        startHeights: FloatArray,
        heightRanges: FloatArray,
    ) = profileLandMapHandler.applyRegionTerrainTexturesAndHeights(textureIds, startHeights, heightRanges)
    fun setRegionTerrain(waterHeight: Float, terrainRaiseLimit: Float, terrainLowerLimit: Float) = setRegionTerrainInternal(waterHeight, terrainRaiseLimit, terrainLowerLimit)

    suspend fun setRegionTerrainMaterials(materialIds: List<UUID?>, transforms: List<TextureTransform>): Boolean = setRegionTerrainMaterialsInternal(materialIds, transforms)

    fun bakeRegionTerrain() = sendEstateOwnerMessage(method = "terrain", params = listOf("bake"))

    suspend fun downloadRawTerrain(filename: String, onProgress: (Float) -> Unit = {}): Result<ByteArray> = downloadRawTerrainInternal(filename, onProgress)

    suspend fun uploadRawTerrain(
        filename: String,
        payload: ByteArray,
        onProgress: (Float) -> Unit = {},
    ): Result<Unit> = profileLandMapHandler.uploadRawTerrain(filename, payload, onProgress)
    fun returnEstateObjects(
        targetId: UUID,
        scriptedOnly: Boolean = false,
        othersLandOnly: Boolean = false,
        allEstateRegions: Boolean = false,
    ) = profileLandMapHandler.returnEstateObjects(targetId, scriptedOnly, othersLandOnly, allEstateRegions)

    /** Kick a resident from the estate via `kickuser`. */
    fun kickEstateUser(targetId: UUID) {
        sendEstateOwnerMessage("kickuser", listOf(targetId.toString()))
    }

    /** Teleport a single resident home via `teleporthomeuser`. */
    fun teleportHomeUser(targetId: UUID) {
        sendEstateOwnerMessage("teleporthomeuser", listOf(agentId.toString(), targetId.toString()))
    }

    /** Teleport all residents in the estate home via `teleporthomeallusers`. */
    fun teleportHomeAllUsers() {
        sendEstateOwnerMessage("teleporthomeallusers", listOf(agentId.toString()))
    }

    fun changeEstateCovenant(assetId: UUID) = profileLandMapHandler.changeEstateCovenant(assetId)

    /** Send an estate-wide instant message to residents across all regions in the estate. */
    fun sendEstateMessage(senderName: String, message: String) {
        sendEstateOwnerMessage("instantmessage", listOf(senderName, message))
    }

    suspend fun updateEstateInfo(
        estateName: String,
        estateFlags: Long,
        sunHour: Float = _estateSettings.value.sunHour,
        invoice: UUID = UUID.randomUUID(),
    ): Boolean = profileLandMapHandler.updateEstateInfo(estateName, estateFlags, sunHour, invoice)
    internal fun handleEstateOwnerReply(reply: EstateOwnerReply) = profileLandMapHandler.handleEstateOwnerReply(reply)
    internal fun setCapabilitiesForTest(caps: Map<String, String>) {
        _capabilities.value = caps
        pathfindingHandler.syncCapabilityAvailability(caps)
    }

    /** Refreshes Pathfinding agent state, navmesh status, region linksets, terrain walkability, and characters. */
    suspend fun refreshPathfinding(): Result<PathfindingState> = pathfindingHandler.refreshRegionPathfinding()

    /** Queries `AgentState` to update `can_modify_navmesh` permission. */
    suspend fun fetchPathfindingAgentState(): Boolean = pathfindingHandler.fetchAgentState()

    /** Queries `NavMeshGenerationStatus` for the current region. */
    suspend fun fetchPathfindingNavMeshStatus(): NavMeshStatus? = pathfindingHandler.fetchNavMeshStatus()

    /** Requests a region navmesh rebuild (`POST NavMeshGenerationStatus` with `command: "rebuild"`). */
    suspend fun requestRebakeNavMesh(): Result<NavMeshStatus> = pathfindingHandler.requestRebakeNavMesh()

    /** Fetches `ObjectNavMeshProperties` for a single object UUID. */
    suspend fun fetchObjectPathfindingProperties(objectId: UUID): PathfindingLinkset? = pathfindingHandler.fetchObjectNavMeshProperties(objectId)

    /** Updates a linkset's Pathfinding type and optional walkability percentages via `PUT ObjectNavMeshProperties`. */
    suspend fun updatePathfindingLinkset(
        objectId: UUID,
        useType: PathfindingLinksetUseType,
        walkability: PathfindingWalkability? = null,
    ): Result<Unit> = pathfindingHandler.updateLinksetProperties(objectId, useType, walkability)

    /** Updates region terrain walkability percentages via `PUT TerrainNavMeshProperties`. */
    suspend fun updateTerrainWalkability(walkability: PathfindingWalkability): Result<Unit> = pathfindingHandler.updateTerrainWalkability(walkability)

    /** Clears cached Pathfinding state (invoked on region change or disconnect). */
    fun resetPathfindingState() = pathfindingHandler.reset()

    fun buyCurrentParcel(
        buyForGroup: Boolean = false,
        groupId: UUID? = null,
        covenantLoaded: Boolean = false,
        covenantAccepted: Boolean = false,
    ): ParcelPurchaseSubmissionResult = profileLandMapHandler.buyCurrentParcel(buyForGroup, groupId, covenantLoaded, covenantAccepted)
    fun buyParcelPass(): ParcelPurchaseSubmissionResult = profileLandMapHandler.buyParcelPass()
    fun reclaimCurrentParcel() = profileLandMapHandler.reclaimCurrentParcel()
    fun abandonCurrentParcel(): Boolean = profileLandMapHandler.abandonCurrentParcel()
    fun deedCurrentParcelToGroup(groupId: UUID) = profileLandMapHandler.deedCurrentParcelToGroup(groupId)
    fun requestParcelProperties(
        west: Float,
        south: Float,
        east: Float,
        north: Float,
        snapSelection: Boolean = false,
        intent: ParcelPropertiesRequestIntent = ParcelPropertiesRequestIntent.INSPECTED_PARCEL_QUERY,
    ): Boolean = profileLandMapHandler.requestParcelProperties(west, south, east, north, snapSelection, intent)
    fun divideParcel(
        west: Float,
        south: Float,
        east: Float,
        north: Float,
    ): ParcelBoundaryOpResult = profileLandMapHandler.divideParcel(west, south, east, north)
    fun joinParcel(
        west: Float,
        south: Float,
        east: Float,
        north: Float,
    ): ParcelBoundaryOpResult = profileLandMapHandler.joinParcel(west, south, east, north)
    fun queueFaceMaterialModify(objectId: UUID, side: Int, material: GltfMaterial): Boolean = profileLandMapHandler.queueFaceMaterialModify(objectId, side, material)
    fun queueFaceMaterialApply(objectId: UUID, side: Int, assetId: UUID): Boolean = profileLandMapHandler.queueFaceMaterialApply(objectId, side, assetId)
    suspend fun flushMaterialUpdates(): Boolean = profileLandMapHandler.flushMaterialUpdates()

    /**
     * Commit one live material edit: queue the face's merged override document
     * and flush it immediately (design §6, Phase 4 shell; the viewer's live
     * apply — every control commit calls applyToSelection, which queues the
     * modify and flushes at llmaterialeditor.cpp:3380; there is no Apply/OK in
     * live mode). Returns false while another commit is in flight (the
     * `mOverrideInProgress` guard), when the update is invalid, or when the
     * flush fails; the queue is cleared on flush either way, exactly as
     * [flushMaterialUpdates] does. Callers pass the document from
     * [app.linkpoint.core.scene.buildOverrideDocument] — null there means
     * nothing changed, so no commit is attempted.
     */
    suspend fun commitFaceMaterialEdit(objectId: UUID, side: Int, material: GltfMaterial): Boolean = commitFacesMaterialEdit(objectId, listOf(side), material)

    suspend fun commitFacesMaterialEdit(objectId: UUID, sides: Collection<Int>, material: GltfMaterial): Boolean = profileLandMapHandler.commitFacesMaterialEdit(objectId, sides, material)

    suspend fun commitLegacyFaceMaterials(localId: Long, faceIndices: Collection<Int>, material: app.linkpoint.core.scene.LegacyMaterial?, legacyMaterialFetcher: app.linkpoint.core.scene.LegacyMaterialFetcher? = null): Boolean = profileLandMapHandler.commitLegacyFaceMaterials(localId, faceIndices, material, legacyMaterialFetcher)
    suspend fun commitLegacyFaceMaterialsBatch(entries: List<app.linkpoint.core.scene.LegacyMaterialPutEntry>, legacyMaterialFetcher: app.linkpoint.core.scene.LegacyMaterialFetcher? = null): Boolean = profileLandMapHandler.commitLegacyFaceMaterialsBatch(entries, legacyMaterialFetcher)
    fun sendInstantMessage(toId: UUID, text: String, peerName: String? = null) = profileLandMapHandler.sendInstantMessage(toId, text, peerName)
    fun setImTyping(toId: UUID, typing: Boolean) = profileLandMapHandler.setImTyping(toId, typing)
    fun markLocalChatRead() = profileLandMapHandler.markLocalChatRead()
    fun markImSessionRead(sessionId: UUID) = profileLandMapHandler.markImSessionRead(sessionId)
    fun markAllImsRead() = profileLandMapHandler.markAllImsRead()
    fun markGroupChatRead(groupId: UUID) = profileLandMapHandler.markGroupChatRead(groupId)
    fun markAllGroupChatsRead() = profileLandMapHandler.markAllGroupChatsRead()
    fun markConferenceRead(conferenceSessionId: UUID) = profileLandMapHandler.markConferenceRead(conferenceSessionId)
    fun markGroupNoticesRead(groupId: UUID? = null) = profileLandMapHandler.markGroupNoticesRead(groupId)
    internal fun incrementUnreadNotice(groupId: UUID) = profileLandMapHandler.incrementUnreadNotice(groupId)

    /** Recomputes reactive unread chat counters (e.g. after per-group mute rules change). */
    fun refreshChatUnreadState() {
        recomputeChatUnreadState()
    }

    internal fun isChatEntryUnread(
        entry: ChatEntry,
        self: UUID?,
        muted: Set<UUID>,
    ): Boolean = profileLandMapHandler.isChatEntryUnread(entry, self, muted)
    internal fun isGroupChatEntryUnread(
        groupId: UUID,
        entry: GroupChatEntry,
        self: UUID?,
        muted: Set<UUID>,
        checkGroupMuted: Boolean = true,
    ): Boolean = profileLandMapHandler.isGroupChatEntryUnread(groupId, entry, self, muted, checkGroupMuted)
    internal fun isConferenceChatEntryUnread(
        confId: UUID,
        entry: ConferenceChatEntry,
        activeConferences: Set<UUID>,
        self: UUID?,
        muted: Set<UUID>,
        checkActive: Boolean = true,
    ): Boolean = profileLandMapHandler.isConferenceChatEntryUnread(confId, entry, activeConferences, self, muted, checkActive)
    internal fun incrementUnreadMapCounter(map: LinkedHashMap<UUID, Int>, key: UUID) {
        map[key] = (map[key] ?: 0) + 1
    }

    internal fun decrementUnreadMapCounter(map: LinkedHashMap<UUID, Int>, key: UUID): Boolean = profileLandMapHandler.decrementUnreadMapCounter(map, key)
    internal fun publishChatUnreadChanges(
        localChanged: Boolean = false,
        imChanged: Boolean = false,
        groupChanged: Boolean = false,
        conferenceChanged: Boolean = false,
    ) = profileLandMapHandler.publishChatUnreadChanges(localChanged, imChanged, groupChanged, conferenceChanged)
    internal fun applyBudgetEvictionLocked(
        eviction: BudgetEviction,
        self: UUID?,
        muted: Set<UUID>,
    ): Pair<Boolean, Boolean> = profileLandMapHandler.applyBudgetEvictionLocked(eviction, self, muted)
    internal fun recomputeChatUnreadState() = profileLandMapHandler.recomputeChatUnreadState()
    internal fun resetUnreadCounts() = profileLandMapHandler.resetUnreadCounts()
    fun startGroupSession(groupId: UUID) = profileLandMapHandler.startGroupSession(groupId)
    internal fun replayPendingGroupSessions() = mapLandmarkHandler.replayPendingGroupSessions()
    fun sendGroupChat(groupId: UUID, text: String) = mapLandmarkHandler.sendGroupChat(groupId, text)
    fun leaveGroupSession(groupId: UUID) = mapLandmarkHandler.leaveGroupSession(groupId)
    fun startConferenceSession(
        participantIds: Collection<UUID>,
        title: String? = null,
        initialMessage: String = "",
    ): UUID? = mapLandmarkHandler.startConferenceSession(participantIds, title, initialMessage)
    fun sendConferenceChat(conferenceSessionId: UUID, text: String) = mapLandmarkHandler.sendConferenceChat(conferenceSessionId, text)
    fun acceptConferenceInvitation(invitation: PendingOffer.ConferenceInvitation) = mapLandmarkHandler.acceptConferenceInvitation(invitation)
    fun declineConferenceInvitation(invitation: PendingOffer.ConferenceInvitation) = mapLandmarkHandler.declineConferenceInvitation(invitation)
    fun leaveConferenceSession(conferenceSessionId: UUID) = mapLandmarkHandler.leaveConferenceSession(conferenceSessionId)
    suspend fun inviteToConferenceSession(
        conferenceSessionId: UUID,
        participantIds: Collection<UUID>,
    ): ChatSessionRequestResult = mapLandmarkHandler.inviteToConferenceSession(conferenceSessionId, participantIds)
    fun acceptGroupNoticeAttachment(notice: GroupNotice) = mapLandmarkHandler.acceptGroupNoticeAttachment(notice)
    fun declineGroupNoticeAttachment(notice: GroupNotice) = mapLandmarkHandler.declineGroupNoticeAttachment(notice)
    internal fun inventoryType(value: String): Int = inventoryFetchHandler.inventoryType(value)

    internal fun inventoryAssetId(item: Map<String, Any?>): UUID? = inventoryFetchHandler.inventoryAssetId(item)

    internal fun parseLlsdInventoryItem(
        im: Map<String, Any?>,
        requiredParentId: UUID? = null,
        fallbackItemId: UUID? = null,
    ): InventoryItem? = mapLandmarkHandler.parseLlsdInventoryItem(im, requiredParentId, fallbackItemId)
    suspend fun fetchInventoryItems(
        itemIds: Collection<UUID>,
        forceRefresh: Boolean = false,
    ): List<InventoryItem> = mapLandmarkHandler.fetchInventoryItems(itemIds, forceRefresh)
    internal suspend fun ensureLinkTargetsLoaded(items: Collection<InventoryItem>) = inventoryFetchHandler.ensureLinkTargetsLoaded(items)

    /** Summary of folders loaded and explicitly rejected in a `FetchInventoryDescendents2` batch fetch. */
    data class InventoryBatchFetchResult(
        val loadedIds: Set<UUID> = emptySet(),
        val badFolderIds: Set<UUID> = emptySet(),
    )

    internal fun onInventoryDescendents(m: Incoming.InventoryDescendents) = inventoryFetchHandler.onInventoryDescendents(m)

    suspend fun fetchInventoryFolder(folderId: UUID, force: Boolean = false) = inventoryFetchHandler.fetchInventoryFolder(folderId, force)

    internal suspend fun awaitCapabilitiesIfPending(timeoutMs: Long = folderFetchCapWaitTimeoutMs) = inventoryFetchHandler.awaitCapabilitiesIfPending(timeoutMs)

    suspend fun fetchInventoryFolders(folderIds: Collection<UUID>) = inventoryFetchHandler.fetchInventoryFolders(folderIds)

    suspend fun fetchInventoryFoldersBatch(
        folderIds: List<UUID>,
        requireAllRequested: Boolean = false,
    ): InventoryBatchFetchResult = mapLandmarkHandler.fetchInventoryFoldersBatch(folderIds, requireAllRequested)
    suspend fun fetchInventorySubtreesAsync(folderIds: Collection<UUID>) = inventoryFetchHandler.fetchInventorySubtreesAsync(folderIds)

    suspend fun fetchAndPinInventorySubtreesAsync(folderIds: Collection<UUID>): AutoCloseable = inventoryFetchHandler.fetchAndPinInventorySubtreesAsync(folderIds)

    internal suspend fun fetchInventorySubtreesInternal(
        roots: List<UUID>,
        scopePins: MutableSet<UUID>,
    ) = mapLandmarkHandler.fetchInventorySubtreesInternal(roots, scopePins)
    suspend fun fetchInventorySubtreeAsync(folderId: UUID) = inventoryFetchHandler.fetchInventorySubtreeAsync(folderId)

    internal fun applyFetchedInventoryBatchForTest(
        folderUpdates: List<InventoryFolder>,
        newItems: Map<UUID, List<InventoryItem>>,
        refreshedParents: Set<UUID> = newItems.keys,
    ) = mapLandmarkHandler.applyFetchedInventoryBatchForTest(folderUpdates, newItems, refreshedParents)
    internal fun clearOfferProvenance() = mapLandmarkHandler.clearOfferProvenance()
    internal fun recordKnownInventoryIds(ids: Iterable<UUID>) = mapLandmarkHandler.recordKnownInventoryIds(ids)
    internal fun recordLocalInventoryIds(vararg ids: UUID) = mapLandmarkHandler.recordLocalInventoryIds(*ids)
    internal fun recordLocalInventoryTransaction(txId: UUID) = mapLandmarkHandler.recordLocalInventoryTransaction(txId)
    internal fun recordIncomingOfferDelivery(
        folders: List<InventoryFolder>,
        items: List<InventoryItem>,
        transactionId: UUID,
    ): List<UUID> = mapLandmarkHandler.recordIncomingOfferDelivery(folders, items, transactionId)
    internal fun trashPendingDeclinedOffers(
        candidateIds: List<UUID>,
        fromFetchedInventory: Boolean,
    ) = mapLandmarkHandler.trashPendingDeclinedOffers(candidateIds, fromFetchedInventory)
    fun startInventoryCrawl(
        batchSize: Int = 8,
        maxConcurrentBatches: Int = 2,
        batchDelayMs: Long = 50L,
        essentialOnly: Boolean? = null,
        includeLibrary: Boolean = false,
    ) = mapLandmarkHandler.startInventoryCrawl(batchSize, maxConcurrentBatches, batchDelayMs, essentialOnly, includeLibrary)
    fun stopInventoryCrawl() = inventoryFetchHandler.stopInventoryCrawl()

    internal fun mergeLiveInventoryUpdate(
        folders: List<InventoryFolder>,
        items: List<InventoryItem>,
        replaceItemIds: Set<UUID> = emptySet(),
    ) = mapLandmarkHandler.mergeLiveInventoryUpdate(folders, items, replaceItemIds)
    suspend fun requestProfile(avatarId: UUID): AvatarProfile? = mapLandmarkHandler.requestProfile(avatarId)
    fun acceptOffer(offer: PendingOffer) = mapLandmarkHandler.acceptOffer(offer)
    fun declineOffer(offer: PendingOffer) = mapLandmarkHandler.declineOffer(offer)
    internal fun autoDeclineInventoryOffer(m: Incoming.InstantMessage, replyText: String = "") = mapLandmarkHandler.autoDeclineInventoryOffer(m, replyText)
    internal fun isPendingDeclinedOffer(oid: UUID): Boolean = synchronized(offerProvenanceLock) {
        oid in pendingDeclinedOfferObjectIds
    }

    fun answerDialog(dialog: ScriptDialog, buttonIndex: Int): Boolean = mapLandmarkHandler.answerDialog(dialog, buttonIndex)
    fun answerDialogText(dialog: ScriptDialog, text: String): Boolean = mapLandmarkHandler.answerDialogText(dialog, text)
    fun dismissDialog(dialog: ScriptDialog) = mapLandmarkHandler.dismissDialog(dialog)

    /**
     * Reopens a previously archived [ScriptDialogHistoryEntry] at the front of the active dialog
     * queue so the resident can inspect its original prompt and resend a choice on the captured
     * channel. Returns false if the object or owner is muted.
     */
    fun reopenDialogFromHistory(entry: ScriptDialogHistoryEntry): Boolean {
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

    /**
     * Sends a button reply directly for a [ScriptDialogHistoryEntry] without requiring it to be
     * queued in [dialogs]. Never sends when disconnected or while the object/owner is muted.
     */
    fun answerHistoryDialog(entry: ScriptDialogHistoryEntry, buttonIndex: Int): Boolean = mapLandmarkHandler.answerDialog(entry.toScriptDialog(reopenedFromHistory = true), buttonIndex, recordInMacro = false)

    /**
     * Sends a text-box reply directly for a [ScriptDialogHistoryEntry] without requiring it to be
     * queued in [dialogs]. Never sends when disconnected or while the object/owner is muted.
     */
    fun answerHistoryDialogText(entry: ScriptDialogHistoryEntry, text: String): Boolean = mapLandmarkHandler.answerDialogText(entry.toScriptDialog(reopenedFromHistory = true), text, recordInMacro = false)

    fun startScriptDialogMacroRecording(dialog: ScriptDialog) {
        cancelScriptDialogMacroTimeout()
        _scriptDialogRecording.value = scriptDialogMacroEngine.startRecording(dialog)
        _scriptDialogMacroReplay.value = scriptDialogMacroEngine.currentReplay()
    }

    fun cancelScriptDialogMacroRecording() {
        _scriptDialogRecording.value = scriptDialogMacroEngine.cancelRecording()
    }

    fun finishScriptDialogMacroRecording(name: String): ScriptDialogMacroEngine.RecordedMacroDraft? {
        val (draft, nextState) = scriptDialogMacroEngine.finishRecording(name)
        _scriptDialogRecording.value = nextState
        return draft
    }

    fun startScriptDialogMacroReplay(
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

    fun cancelScriptDialogMacroReplay() {
        cancelScriptDialogMacroTimeout()
        _scriptDialogMacroReplay.value = scriptDialogMacroEngine.cancelReplay()
    }

    fun clearScriptDialogMacroReplayStatus() {
        _scriptDialogMacroReplay.value = scriptDialogMacroEngine.clearReplayStatus()
    }
    internal val touchGrabLock = Any()
    internal var activeTouchGrab: ActiveTouchGrab? = null

    fun isTouchGrabActive(localId: Long): Boolean = synchronized(touchGrabLock) {
        activeTouchGrab?.localId == localId
    }

    internal fun releaseActiveTouchGrab() = mapLandmarkHandler.releaseActiveTouchGrab()

    fun queryRlvaTouchReach(
        localId: Long,
        position: Vec3 = Vec3.ZERO,
        rlvaEnabled: Boolean = rlva.enabled,
    ): RlvaTouchReach = mapLandmarkHandler.queryRlvaTouchReach(localId, position, rlvaEnabled)
    fun beginTouchObject(
        localId: Long,
        faceIndex: Int,
        position: Vec3,
        uv: Vec3,
        st: Vec3,
        normal: Vec3 = Vec3.ZERO,
        binormal: Vec3 = Vec3.ZERO,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean = mapLandmarkHandler.beginTouchObject(localId, faceIndex, position, uv, st, normal, binormal, nowMs)
    fun updateTouchObject(
        localId: Long,
        faceIndex: Int,
        position: Vec3,
        uv: Vec3,
        st: Vec3,
        normal: Vec3 = Vec3.ZERO,
        binormal: Vec3 = Vec3.ZERO,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean = mapLandmarkHandler.updateTouchObject(localId, faceIndex, position, uv, st, normal, binormal, nowMs)
    fun endTouchObject(
        localId: Long,
        faceIndex: Int,
        position: Vec3,
        uv: Vec3,
        st: Vec3,
        normal: Vec3 = Vec3.ZERO,
        binormal: Vec3 = Vec3.ZERO,
    ): Boolean = mapLandmarkHandler.endTouchObject(localId, faceIndex, position, uv, st, normal, binormal)
    fun touchObject(
        localId: Long,
        faceIndex: Int,
        position: Vec3,
        uv: Vec3,
        st: Vec3,
        normal: Vec3 = Vec3.ZERO,
        binormal: Vec3 = Vec3.ZERO,
    ): Boolean = mapLandmarkHandler.touchObject(localId, faceIndex, position, uv, st, normal, binormal)

    /** The simulator's name for an object or agent id, if one has been learned this session (object names arrive via properties). */
    fun knownName(id: UUID): String? = names[id]

    /** The simulator's name for a group UUID, if one has been learned this session. */
    fun knownGroupName(id: UUID): String? = resolveGroupNameOrNull(id)
        ?: _groupProfiles.value[id]?.name?.takeIf { it.isNotBlank() && it != "—" }

    fun requestGroupNames(ids: Collection<UUID>) = mapLandmarkHandler.requestGroupNames(ids)

    /** Request display/legacy names for a batch of avatar UUIDs (nil UUIDs skipped). */
    fun requestAvatarNames(ids: Collection<UUID>) {
        ensureNamesRequested(ids.toList())
    }

    /** Request group names for a batch of group UUIDs via `UUIDGroupNameRequest` without blocking. */
    fun requestGroupNamesForUi(ids: Collection<UUID>) {
        requestGroupNames(ids.toList())
    }

    /**
     * Paced Area Search name prefetch: send `RequestObjectPropertiesFamily` for the nearest
     * unnamed root prims (up to [maxRequests]) in batches of [batchSize], waiting [batchDelayMs]
     * between batches. Scans live scene objects via [SceneStore.forEachObject] without allocating
     * a full scene snapshot. Each selected `localId` is queried at most once per session, so
     * reopening Area Search does not resend duplicates while un-selected distant objects remain
     * eligible as the avatar moves closer. [onProgress] receives the remaining count (starting at
     * the selected total, ending at 0). Returns how many requests were sent.
     */
    suspend fun prefetchMissingObjectNames(
        batchSize: Int = 8,
        batchDelayMs: Long = 50L,
        maxRequests: Int = tierDefaults.areaSearchPrefetchMaxRequests,
        onProgress: ((Int) -> Unit)? = null,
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

    fun requestAgentName(id: UUID) = mapLandmarkHandler.requestAgentName(id)
    fun requestObjectProperties(localId: Long, fullId: UUID? = null, force: Boolean = false) = mapLandmarkHandler.requestObjectProperties(localId, fullId, force)
    fun objectPropertiesFor(localId: Long, fullId: UUID? = null): ObjectPropertiesInfo? = mapLandmarkHandler.objectPropertiesFor(localId, fullId)
    internal fun handleObjectProperties(m: Incoming.ObjectProperties) = mapLandmarkHandler.handleObjectProperties(m)
    internal fun handleObjectPropertiesFamily(m: Incoming.ObjectPropertiesFamily) = mapLandmarkHandler.handleObjectPropertiesFamily(m)
    internal fun scheduleObjectMetadataFlush() = mapLandmarkHandler.scheduleObjectMetadataFlush()

    /**
     * Immediately publish any coalesced object metadata (`objectProperties`, `knownNames`,
     * `avatarNames`, `objectOwners`, `groupOwnedObjects`) and dispatch batched owner/group
     * name lookups. Invoked automatically on the coalescing window and on session logout;
     * also callable from deterministic unit tests.
     */
    fun flushPendingObjectMetadata() {
        flushPendingObjectMetadata(fromScheduledJob = false)
    }

    internal fun flushPendingObjectMetadata(fromScheduledJob: Boolean) = mapLandmarkHandler.flushPendingObjectMetadata(fromScheduledJob)
    internal fun resetObjectMetadataState(clearKnownNames: Boolean = true) = mapLandmarkHandler.resetObjectMetadataState(clearKnownNames)
    internal fun handleGroupMembersReply(m: Incoming.GroupMembersReply) = mapLandmarkHandler.handleGroupMembersReply(m)
    internal fun handleGroupRoleDataReply(m: Incoming.GroupRoleDataReply) = mapLandmarkHandler.handleGroupRoleDataReply(m)
    internal fun cancelGroupMembersFlushIfIdle() = mapLandmarkHandler.cancelGroupMembersFlushIfIdle()
    internal fun cancelGroupRolesFlushIfIdle() = mapLandmarkHandler.cancelGroupRolesFlushIfIdle()
    fun flushPendingGroupRosters() = mapLandmarkHandler.flushPendingGroupRosters()
    internal fun resetGroupRosterCoalescingState() = mapLandmarkHandler.resetGroupRosterCoalescingState()
    fun refreshBalance() = mapLandmarkHandler.refreshBalance()
    fun isSameRegionDestination(regionName: String): Boolean = mapLandmarkHandler.isSameRegionDestination(regionName)
    internal fun recordDepartureForHistory() = mapLandmarkHandler.recordDepartureForHistory()
    internal fun checkManualTeleportAllowedWhileSeated(): Boolean = mapLandmarkHandler.checkManualTeleportAllowedWhileSeated()
    fun teleportLocal(x: Float, y: Float, z: Float, recordHistory: Boolean = true): Boolean = mapLandmarkHandler.teleportLocal(x, y, z, recordHistory)
    fun teleportByRegionHandle(
        regionHandle: Long,
        x: Float,
        y: Float,
        z: Float,
        destinationLabel: String = "Map Destination",
        recordHistory: Boolean = true,
    ): Boolean = mapLandmarkHandler.teleportByRegionHandle(regionHandle, x, y, z, destinationLabel, recordHistory)
    internal fun forceTeleportByRegionHandle(
        regionHandle: Long,
        localX: Float,
        localY: Float,
        localZ: Float,
        destinationLabel: String = "RLVa Forced Teleport",
    ): Boolean = mapLandmarkHandler.forceTeleportByRegionHandle(regionHandle, localX, localY, localZ, destinationLabel)
    fun teleportToAvatar(targetId: UUID): Boolean = mapLandmarkHandler.teleportToAvatar(targetId)
    fun teleportBack(): Boolean = mapLandmarkHandler.teleportBack()
    fun teleportForward(): Boolean = mapLandmarkHandler.teleportForward()
    fun teleportToHistoryEntry(entry: TeleportHistoryEntry): Boolean = mapLandmarkHandler.teleportToHistoryEntry(entry)
    suspend fun teleport(regionName: String, x: Float = 128f, y: Float = 128f, z: Float = 30f) = mapLandmarkHandler.teleport(regionName, x, y, z)
    fun teleportHome() = mapLandmarkHandler.teleportHome()
    // ---- Auto-Pilot Walk-To & Follow Avatar (Lumiya parity) ------------------------------------

    fun startFollowAvatar(targetId: UUID, targetName: String? = null, stopDistanceMeters: Float = 2.5f): Boolean = autopilotMovementHandler.startFollowAvatar(targetId, targetName, stopDistanceMeters)
    fun startAutoPilotTo(
        x: Float,
        y: Float,
        z: Float? = null,
        label: String? = null,
        stopDistanceMeters: Float = 2.0f,
        announce: Boolean = true,
    ): Boolean = autopilotMovementHandler.startAutoPilotTo(x, y, z, label, stopDistanceMeters, announce)
    fun stopAutoPilot(reason: String? = null) = autopilotMovementHandler.stopAutoPilot(reason)
    internal fun resolveAvatarWorldPosition(targetId: UUID): Vec3? = autopilotMovementHandler.resolveAvatarWorldPosition(targetId)
    internal fun computeDistanceToAvatar(targetId: UUID): Float? = autopilotMovementHandler.computeDistanceToAvatar(targetId)
    internal fun setAgentPositionForTest(pos: Vec3) {
        _agentPosition.value = pos
    }

    internal fun setSeatedForTest(seated: Boolean) {
        _isSeated.value = seated
    }

    internal fun stepAutoPilot(
        initialState: AutoPilotState? = null,
        initialStopDistance: Float? = null,
    ) = autopilotMovementHandler.stepAutoPilot(initialState, initialStopDistance)
    suspend fun cancelConnection(preserveReconnectState: Boolean = false) = autopilotMovementHandler.cancelConnection(preserveReconnectState)
    suspend fun logout() = autopilotMovementHandler.logout()
    internal suspend fun teardown(
        preserveVoiceIntent: Boolean = false,
        preserveReconnectState: Boolean = preserveVoiceIntent,
    ) = autopilotMovementHandler.teardown(preserveVoiceIntent, preserveReconnectState)
    internal fun resetEventQueueAndTeleportState() = autopilotMovementHandler.resetEventQueueAndTeleportState()
    internal fun resetSharedSessionState(uploadCancelReason: String? = null) = autopilotMovementHandler.resetSharedSessionState(uploadCancelReason)
    internal val agentUpdateCoordinator = AgentUpdateCoordinator(clock = clock)

    internal val _lookAtPrivacyPolicy = MutableStateFlow(LookAtPrivacyPolicy())

    /** Active outgoing LookAt privacy policy (`dontSendLookAtToOthers`, `dontSendAnyLookAt`). */
    val lookAtPrivacyPolicy: StateFlow<LookAtPrivacyPolicy> = _lookAtPrivacyPolicy.asStateFlow()

    internal val lookAtEffectId: UUID = UUID.randomUUID()
    internal val lookAtTargetsLock = Any()
    internal val lookAtTargetsBySource = LinkedHashMap<UUID, LookAtTargetState>()
    internal val _lookAtTargets = MutableStateFlow<List<LookAtTargetState>>(emptyList())

    /** Bounded, expiration-pruned list of active incoming `EffectLookAt` targets per source avatar. */
    val lookAtTargets: StateFlow<List<LookAtTargetState>> = _lookAtTargets.asStateFlow()

    fun setLookAtPrivacyPolicy(policy: LookAtPrivacyPolicy) = autopilotMovementHandler.setLookAtPrivacyPolicy(policy)
    internal fun onViewerEffect(m: Incoming.ViewerEffect) = autopilotMovementHandler.onViewerEffect(m)
    fun pruneExpiredLookAtTargets(nowMs: Long = clock()) = autopilotMovementHandler.pruneExpiredLookAtTargets(nowMs)
    internal fun clearLookAtTargets() = autopilotMovementHandler.clearLookAtTargets()

    @Volatile internal var controlFlags = 0L

    @Volatile internal var bodyYaw = 0f

    internal val headingTracker = ThrottledHeadingTracker(
        initialYawRadians = bodyYaw,
        monotonicClock = monotonicClock,
    )

    @Volatile internal var lastAutoPilotEmittedYaw = Float.NaN

    internal fun applySessionBodyYaw(yawRadians: Float) = autopilotMovementHandler.applySessionBodyYaw(yawRadians)

    // Lock order: sitStateLock -> autoPilotLock. Never call stepAutoPilot() while holding autoPilotLock.
    internal val sitStateLock = Any()

    @Volatile internal var pendingSitTarget: PendingSitTarget? = null

    @Volatile internal var pendingSitUntilMs = 0L

    @Volatile internal var pendingObjectSit: PendingObjectSitTransition? = null

    internal fun resolveLinksetRootLocalIdLocked(targetId: UUID): Long? = autopilotMovementHandler.resolveLinksetRootLocalIdLocked(targetId)
    internal fun resolveParentLinksetRootLocalIdLocked(parentLocalId: Long): Long = autopilotMovementHandler.resolveParentLinksetRootLocalIdLocked(parentLocalId)

    @JvmField @Volatile
    internal var standUpLatchUntilMs = 0L
    internal val _standUpLatchActive = MutableStateFlow(false)
    internal val standUpLatchActive: StateFlow<Boolean> = _standUpLatchActive

    internal fun setStandUpLatchUntilMs(deadlineMs: Long) = autopilotMovementHandler.setStandUpLatchUntilMs(deadlineMs)

    @Volatile internal var sitOnGroundLatchUntilMs = 0L
        internal set

    @Volatile internal var pendingGroundSitAfterStand = false

    @Volatile internal var pendingGroundSitAfterStandRlvaForced = false

    /**
     * True only while the still-unconfirmed pending ground sit was requested after a
     * teleport/handoff was already in flight. Arrival resets queue the destination
     * re-sit only for that case: a sit requested before the teleport (including one
     * the simulator has not confirmed yet) does not carry across it, and arrivals
     * that bypass sendTeleportRequest (TeleportLocal, scripted teleports) must not
     * resurrect it at the destination.
     */
    @Volatile internal var groundSitRequestedDuringTeleport = false

    internal fun teleportOrHandoffInFlight(): Boolean = teleportProtocolStage != TeleportProtocolStage.IDLE ||
        _teleportSession.value != null ||
        regionHandoffCoordinator.inFlightDestination() != null

    internal var wasObjectSeated = false
    internal var lastUnparentedRegionHandle = 0L
    internal var lastUnparentedPosition: Vec3? = null

    internal val primaryFireState = PrimaryFireControlState()

    @Volatile internal var pendingSitRequest: PendingSitRequest? = null

    internal fun hasPendingSitRequestForTest(): Boolean = synchronized(sitStateLock) {
        pendingSitRequest != null
    }

    internal fun hasPendingGroundSitAfterStandForTest(): Boolean = synchronized(sitStateLock) {
        pendingGroundSitAfterStand
    }

    internal fun onAvatarSitResponseForTest(response: Incoming.AvatarSitResponse) {
        onAvatarSitResponse(response)
    }
    internal val agentUpdateWake = Channel<Unit>(Channel.CONFLATED)
    internal val immediateAgentUpdateWake = AtomicBoolean(false)

    @Volatile internal var activeEventQueue: EventQueue? = null

    @Volatile internal var pendingFlyState: Boolean? = null

    @Volatile internal var pendingFlyUntilMs = 0L

    internal val localLocomotionHysteresis = PhysicsLocomotionResolver.LocalLocomotionHysteresis()

    /** The way the avatar faces, in radians (0 faces east); the audio listener faces the same way. */
    val bodyYawRadians: Float get() = bodyYaw

    /**
     * Throttled north-up integer compass heading (`0..359`, `0` = North, `90` = East), updated
     * only when the rounded degree changes and at most once per 100 ms.
     */
    val headingDegrees: StateFlow<Int?> get() = headingTracker.headingDegrees

    fun updateCameraPose(eye: Vec3, center: Vec3, up: Vec3 = Vec3(0f, 0f, 1f)) = autopilotMovementHandler.updateCameraPose(eye, center, up)

    /** Current configured foreground draw distance in meters (unclamped by background pause). */
    val configuredDrawDistanceMeters: Float get() = agentUpdateCoordinator.drawDistanceMeters

    fun updateDrawDistance(meters: Float) = autopilotMovementHandler.updateDrawDistance(meters)
    fun setFlying(enabled: Boolean) = autopilotMovementHandler.setFlying(enabled)
    fun haltMovement() = autopilotMovementHandler.haltMovement()
    internal fun handleCrossedRegion(
        ip: String,
        port: Int,
        seedCapability: String,
        initialPosition: FloatArray?,
        initialLookAt: FloatArray?,
        transport: RegionHandoffTransport,
        regionSizeX: Float? = null,
        regionSizeY: Float? = null,
    ) = autopilotMovementHandler.handleCrossedRegion(ip, port, seedCapability, initialPosition, initialLookAt, transport, regionSizeX, regionSizeY)
    internal fun resetNavigationAndSitState(
        clearFlight: Boolean,
        clearSeatedState: Boolean,
    ) = autopilotMovementHandler.resetNavigationAndSitState(clearFlight, clearSeatedState)
    internal fun clearReconciledPosture() = autopilotMovementHandler.clearReconciledPosture()
    internal fun clearMovementAndSprintState() = autopilotMovementHandler.clearMovementAndSprintState()
    internal fun clearFlightState(clearPending: Boolean = true) = autopilotMovementHandler.clearFlightState(clearPending)
    internal fun computeIsSwimming(
        agentZ: Float?,
        waterHeight: Float?,
        seated: Boolean,
        groundSitting: Boolean,
    ): Boolean = autopilotMovementHandler.computeIsSwimming(agentZ, waterHeight, seated, groundSitting)
    internal fun refreshSwimmingState(agentZ: Float? = _agentPosition.value?.z) = autopilotMovementHandler.refreshSwimmingState(agentZ)
    internal fun flightStateSnapshotForTest(): Triple<Boolean, Boolean, Boolean> = synchronized(autoPilotLock) {
        Triple(_isFlying.value, _locomotion.value.isFlying, (controlFlags and AgentControl.FLY) != 0L)
    }

    internal fun reconcileFlightState(simFlying: Boolean, onlyIfPendingExpired: Boolean) = autopilotMovementHandler.reconcileFlightState(simFlying, onlyIfPendingExpired)
    internal fun reconcileOwnAvatarAnimations(animations: List<UUID>) = autopilotMovementHandler.reconcileOwnAvatarAnimations(animations)
    fun setMovement(
        forward: Int,
        strafe: Int,
        up: Int = 0,
        yaw: Float = bodyYaw,
        fly: Boolean = false,
        fast: Boolean = false,
        turn: Int = 0,
        mouselook: Boolean = false,
        fromAutoPilot: Boolean = false,
        primaryFire: Boolean = false,
        cameraHeadingOnly: Boolean = false,
    ) = autopilotMovementHandler.setMovement(forward, strafe, up, yaw, fly, fast, turn, mouselook, fromAutoPilot, primaryFire, cameraHeadingOnly)
    internal fun effectiveControlFlags(): Long = autopilotMovementHandler.effectiveControlFlags()
    internal fun currentAgentCameraSnapshot(): AgentCameraSnapshot = autopilotMovementHandler.currentAgentCameraSnapshot()
    internal fun buildOutgoingLookAtPacket(
        agentId: UUID,
        sessionId: UUID,
    ): Outgoing? = autopilotMovementHandler.buildOutgoingLookAtPacket(agentId, sessionId)
    internal fun buildAgentUpdate(
        identity: SessionIdentity,
        snapshot: AgentCameraSnapshot,
        flags: Long,
        state: Int = agentStateFlags,
    ): Outgoing = autopilotMovementHandler.buildAgentUpdate(identity, snapshot, flags, state)
    internal fun parseLlsdVec3(raw: Any?): FloatArray? = autopilotMovementHandler.parseLlsdVec3(raw)
    internal fun currentRootRegionHandle(): Long = _region.value?.handle ?: 0L

    internal fun buildChildAgentUpdate(
        identity: SessionIdentity,
        snapshot: AgentCameraSnapshot,
        child: Child,
        rootRegionHandle: Long = currentRootRegionHandle(),
    ): Outgoing = autopilotMovementHandler.buildChildAgentUpdate(identity, snapshot, child, rootRegionHandle)

    // Leaf lock (order: sitStateLock -> autoPilotLock -> agentUpdateSendLock -> Circuit.sendLock)
    // serializing AgentUpdate snapshot/flag reads with root/child circuit transmission so an
    // earlier agentUpdateLoop() snapshot cannot overtake a newer state transition on the wire.
    internal val agentUpdateSendLock = Any()

    @JvmName("sendAgentUpdate")
    internal fun sendAgentUpdate(includeChildrenWhenPaused: Boolean = false) = autopilotMovementHandler.sendAgentUpdate(includeChildrenWhenPaused)
    internal fun followOwnAvatar() = autopilotMovementHandler.followOwnAvatar()
    private suspend fun fetchEnvironmentOnce(base: String, parcelLocalId: Int?, generation: Int) = mediaVoiceHandler.fetchEnvironmentOnce(base, parcelLocalId, generation)
    private fun sendActiveThrottleToAllCircuits() = messageSyncHandler.sendActiveThrottleToAllCircuits()
    private suspend fun uploadLegacyBakedTexture(j2kBytes: ByteArray, uploadSemaphore: kotlinx.coroutines.sync.Semaphore): UUID? = outfitAppearanceHandler.uploadLegacyBakedTexture(j2kBytes, uploadSemaphore)
    private fun applyLocalVisualParams(visualParams: ByteArray) = shapeAppearanceHandler.applyLocalVisualParams(visualParams)

    companion object {
        const val FT_LANDMARK = 3
        const val FT_FAVORITES = 23
        const val FT_CURRENT_OUTFIT = 46
        const val FT_INBOX = 50
        const val FT_OUTBOX = 51
        const val FT_MARKETPLACE_LISTINGS = 53
        const val FT_MARKETPLACE_STOCK = 54
        const val FT_MARKETPLACE_VERSION = 55
        const val FT_SUITCASE = 100
        const val AT_GESTURE = 21
        const val AT_LINK = 24
        const val AT_LINK_FOLDER = 25
        const val AT_MATERIAL = 57
        const val IT_MATERIAL = 26

        /** Delay (ms) before issuing `RequestTaskInventory` after a task inventory mutation. */
        internal const val TASK_INVENTORY_REFRESH_DELAY_MS = 250L

        /** Default upper bound (ms) when awaiting initial server `AgentWearablesUpdate` sync. */
        const val DEFAULT_WEARABLES_SYNC_TIMEOUT_MS = 8_000L

        /** Default upper bound (ms) for awaiting post-wake keepalive loops and UDP send-queue drain. */
        const val DEFAULT_BACKGROUND_HEARTBEAT_TIMEOUT_MS = 3_500L

        /** Shared disk cache key prefix for LSL script text assets (`lsltext_id_<uuid>`). */
        internal const val LSL_SCRIPT_CACHE_KEY_PREFIX = "lsltext_id_"

        /**
         * Build a `ViewerAsset` URL for [paramName]=[assetId], replacing any stale
         * same-name query parameter already present in the capability URL instead of
         * appending a duplicate the simulator might resolve to the stale value.
         * Other query parameters and any fragment are preserved.
         */
        internal fun viewerAssetUrl(
            cap: String,
            paramName: String,
            assetId: UUID,
        ): String {
            val fragment = cap.substringAfter('#', "")
            val base = cap.substringBefore('#')
            val path = base.substringBefore('?')
            val kept = base.substringAfter('?', "")
                .split('&')
                .filter { it.isNotEmpty() && it.substringBefore('=') != paramName }
            val query = (kept + "$paramName=$assetId").joinToString("&")
            return if (fragment.isEmpty()) "$path?$query" else "$path?$query#$fragment"
        }

        /** Resolution summary recorded when a script prompt expires upon leaving a region. */
        internal const val REGION_DEPARTURE_EXPIRY_SUMMARY = "Expired (left region)"

        /** Resolution summary recorded when a script dialog is replaced by a newer prompt from the same object. */
        internal const val SCRIPT_DIALOG_SUPERSEDED_SUMMARY = "Expired (replaced by newer dialog)"

        /** Maximum entries per `ActivateGestures` / `DeactivateGestures` UDP packet. */
        internal const val GESTURE_BATCH_SIZE = 255

        /** Maximum tracked incoming `EffectLookAt` targets retained simultaneously (LRU-evicted). */
        const val MAX_TRACKED_LOOKAT_TARGETS = 64

        /** Staleness window (ms) after which unrefreshed incoming LookAt targets expire. */
        const val LOOKAT_TARGET_EXPIRY_MS = 15_000L

        /** Maximum concurrent landmark resolution / `ViewerAsset` landmark HTTP fetches. */
        internal const val LANDMARK_FETCH_CONCURRENCY = 6

        /** Standard Second Life 256×256 13-channel RAW terrain file dimensions and exact byte length. */
        const val TERRAIN_RAW_WIDTH: Int = 256
        const val TERRAIN_RAW_HEIGHT: Int = 256
        const val TERRAIN_RAW_CHANNELS: Int = 13
        const val TERRAIN_RAW_SIZE_BYTES: Int = TERRAIN_RAW_WIDTH * TERRAIN_RAW_HEIGHT * TERRAIN_RAW_CHANNELS

        /** Maximum inbound RAW terrain Xfer size accepted (16 MiB, accommodates varregions safely). */
        const val MAX_TERRAIN_RAW_DOWNLOAD_BYTES: Int = 16 * 1024 * 1024

        /** Simulator bounds for region water height and terraform raise/lower limits (metres). */
        const val TERRAIN_WATER_HEIGHT_MIN: Float = 0f
        const val TERRAIN_WATER_HEIGHT_MAX: Float = 100f
        const val TERRAIN_LIMIT_MIN: Float = -100f
        const val TERRAIN_LIMIT_MAX: Float = 100f

        /** Default timeout for RAW terrain Xfer download/upload operations. */
        internal const val DEFAULT_TERRAIN_RAW_XFER_TIMEOUT_MS: Long = 60_000L

        /** Maximum recent one-to-one DM threads hydrated automatically on connect on STANDARD/HIGH_END tiers. */
        internal const val MAX_INITIAL_SERVER_DM_THREADS = DeviceTierDefaults.STANDARD_SERVER_DM_INITIAL_PREFETCH_THREADS

        /** Minimal retained peer floor kept during [MemoryTrimTier.NORMAL] server DM trimming. */
        internal const val SERVER_DM_NORMAL_TRIM_PEER_FLOOR = 1

        /** Maximum concurrent `PersistentChatHistoryRequest` HTTP POSTs during initial server DM hydration. */
        internal const val SERVER_DM_FETCH_CONCURRENCY = 4

        /** Maximum concurrent `ViewerAsset` gesture HTTP fetches during batch activation / login refresh. */
        internal const val GESTURE_FETCH_CONCURRENCY = 6

        /** Maximum number of folder IDs batched into a single `FetchInventoryDescendents2` POST. */
        const val INVENTORY_FETCH_BATCH_SIZE = 12

        /** Maximum concurrent HTTP requests for multi-folder (`FetchInventoryDescendents2` / `FetchLibDescendents2`) and multi-item (`FetchInventory2` / `FetchLib2` / AISv3) fetches. */
        internal const val INVENTORY_FETCH_CONCURRENCY = 4

        /** Maximum concurrent UDP `CopyInventoryItem` requests when materializing a starter/library outfit into My Inventory. */
        internal const val LIBRARY_OUTFIT_COPY_CONCURRENCY = 6

        /** Maximum per-folder crawl attempts before giving up on a persistently omitted/failing folder. */
        const val MAX_INVENTORY_CRAWL_ATTEMPTS = 3

        /** Maximum loop iterations permitted during a single [fetchInventorySubtreesAsync] traversal. */
        const val MAX_SUBTREE_PREFETCH_ITERATIONS = 64

        /** Floating-point tolerance (meters) applied to RLVa `@sittp` and `@fartouch` reach checks. */
        const val RLVA_REACH_TOLERANCE_METERS = 1e-3f

        /** Inter-packet pacing delay (ms) for sequential bulk UDP inventory operations. */
        const val UDP_BULK_THROTTLE_MS = 50L

        /** Maximum concurrent AISv3 HTTP mutations during bulk inventory operations. */
        const val AIS_BULK_CONCURRENCY = 6

        /** Second Life limit on total simultaneously worn wearables per avatar. */
        const val MAX_WORN_WEARABLES = 60

        /** Full Second Life / OpenSimulator avatar hover-height range in meters. */
        const val MIN_HOVER_HEIGHT = -2.0f
        const val MAX_HOVER_HEIGHT = 2.0f

        /** Tolerance (meters) for treating incoming `AvatarAppearance.hoverHeight.z` as confirming a pending override. */
        internal const val HOVER_CONFIRM_EPSILON = 0.01f

        /** Grace window (ms) after which an unconfirmed local hover override expires so server updates apply. */
        internal const val HOVER_OVERRIDE_GRACE_MS = 5_000L

        /** Window (ms) for deduplicating optimistic outgoing COF link removals against simulator KillObject confirmations. */
        internal const val OPTIMISTIC_COF_DEDUP_WINDOW_MS = 15_000L

        /** Window (ms) for matching an outgoing attachWorldObject request to its confirmed simulator ObjectUpdate. */
        internal const val WORLD_ATTACH_MATCH_WINDOW_MS = 30_000L

        /** Maximum local object IDs per `ObjectDetach` UDP packet (`u8` count field). */
        const val MAX_OBJECT_DETACH_BATCH = 255

        /** Split [localIds] into non-empty chunks of at most [maxPerPacket] IDs for `Messages.objectDetach`. */
        fun chunkObjectDetachIds(
            localIds: List<Long>,
            maxPerPacket: Int = MAX_OBJECT_DETACH_BATCH,
        ): List<List<Long>> {
            require(maxPerPacket in 1..MAX_OBJECT_DETACH_BATCH) {
                "maxPerPacket must be in 1..$MAX_OBJECT_DETACH_BATCH"
            }
            if (localIds.isEmpty()) return emptyList()
            return localIds.chunked(maxPerPacket)
        }

        /**
         * Extract landmark items from the `Favorites` system folder (`typeDefault == 23`),
         * preserving `AT_LINK` landmarks and applying [customOrder] before sorting unlisted items
         * alphabetically.
         */
        fun extractFavoriteLandmarks(
            inv: InventoryState,
            customOrder: List<UUID> = emptyList(),
        ): List<InventoryItem> = inv.extractFavoriteLandmarks(customOrder)

        /**
         * Extract all non-Trash landmarks across loaded inventory folders, preferring entries
         * outside `Favorites` (`typeDefault == 23`) to avoid duplicating pinned copies while
         * still including landmarks that only live inside `Favorites`.
         */
        fun extractAllLandmarks(inv: InventoryState): List<InventoryItem> = inv.extractAllLandmarks()

        /** Sort region search matches: exact match first, prefix match second, then alphabetical. */
        fun sortRegionSearchResults(blocks: Collection<MapBlockInfo>, query: String): List<MapBlockInfo> {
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
        internal const val SIT_TRANSITION_GRACE_MS = 3_000L
        internal const val SIT_REQUEST_TIMEOUT_MS = 5_000L
        internal const val SIT_AUTOPILOT_TIMEOUT_MS = 15_000L
        internal const val MAX_SIT_AUTOPILOT_RE_REQUESTS = 2
        internal const val FLY_TRANSITION_GRACE_MS = 3_000L
        internal const val STAND_UP_LATCH_MS = 600L
        internal const val SIT_ON_GROUND_LATCH_MS = 600L
        internal const val AGENT_UPDATE_ACTIVE_MS = 100L
        internal const val AGENT_UPDATE_IDLE_MS = BackgroundPowerProfile.FOREGROUND_IDLE_AGENT_UPDATE_INTERVAL_MS
        internal const val DEFAULT_PING_INTERVAL_MS = 5_000L
        internal const val PASSIVE_CONTROL_FLAGS_MASK =
            AgentControl.FLY or AgentControl.MOUSELOOK or AgentControl.AWAY
        internal const val FLIGHT_EXIT_CONTROL_FLAGS_MASK =
            AgentControl.FLY or AgentControl.FAST_UP or AgentControl.UP_POS or AgentControl.UP_NEG
        internal const val AUTOPILOT_DIRECTIONAL_CONTROL_FLAGS_MASK =
            AgentControl.AT_POS or
                AgentControl.AT_NEG or
                AgentControl.LEFT_POS or
                AgentControl.LEFT_NEG or
                AgentControl.TURN_LEFT or
                AgentControl.TURN_RIGHT or
                AgentControl.YAW_POS or
                AgentControl.YAW_NEG or
                AgentControl.FAST_AT or
                AgentControl.FAST_LEFT
        internal const val MAX_CAP_REFRESHES = 4

        /** Seed-gone re-probes (1+2+4+8s backoff, ~15s total) before disconnecting for re-login. */
        internal const val MAX_SEED_GONE_PROBES = 4
        internal const val MAX_SEED_TRANSIENT_RETRIES = 15
        internal const val SEED_FETCH_MAX_BACKOFF_MS = 30_000L
        internal const val DEFAULT_EVENT_QUEUE_STALE_TIMEOUT_MS = 90_000L
        internal const val DEFAULT_MAX_EVENT_QUEUE_WATCHDOG_RECOVERIES = 2

        /**
         * Watchdog restart budget before disconnecting for fresh-seed auto-relogin
         * (issue #32, Joe's call Dec 20, 2026). Once the single-use seed is consumed
         * and an EventQueueGet cap exists, a restart only re-polls the same URL with
         * the preserved ack — if that first restart does not restore polling, a
         * second same-URL restart has nothing new to recover with, so escalate after
         * one failed restart instead of sitting deaf-but-connected for another stall
         * window. Seed-not-consumed paths keep the full budget: they can still mint
         * fresh caps in-session. A successful poll resets the attempt count, so a
         * healthy queue never approaches either limit.
         */
        internal fun effectiveEventQueueWatchdogRecoveries(
            maxRecoveries: Int,
            seedConsumed: Boolean,
            hasEventQueueCap: Boolean,
        ): Int = if (seedConsumed && hasEventQueueCap) minOf(maxRecoveries, 1) else maxRecoveries
        internal const val DEFAULT_INVENTORY_UPDATE_CONFIRM_TIMEOUT_MS = 5_000L
        internal const val MAX_BUFFERED_TASK_XFER_PACKETS = 64
        const val MAX_RESOLVED_LURES = 64
        internal const val TASK_INVENTORY_XFER_TIMEOUT_MS = 10_000L
        internal const val MAX_AUTO_SCRIPT_RUNNING_QUERIES = 32
        internal const val SCRIPT_RUNNING_QUERY_BATCH_SIZE = 8
        internal const val SCRIPT_RUNNING_QUERY_BATCH_DELAY_MS = 50L
        const val MAX_FRIEND_LOCATION_CACHE_ENTRIES = 256
        const val FRIEND_LOCATION_STALE_TTL_MS = 30_000L
        const val AUTO_FIND_AGENT_MAX_BATCH_SIZE = 4
        const val AUTO_FIND_AGENT_MIN_BATCH_INTERVAL_MS = 2_000L
        internal const val MUTE_XFER_TIMEOUT_MS = 10_000L
        internal const val MAX_ACTIVE_MUTE_XFERS = 8
        internal const val MAX_TASK_INVENTORY_XFER_BYTES = 4 * 1024 * 1024
        internal const val MAX_MUTE_LIST_XFER_BYTES = 1 * 1024 * 1024

        /** Minimum interval between ObjectGrabUpdate packets (50ms = max 20 updates/sec). */
        const val TOUCH_GRAB_UPDATE_MIN_INTERVAL_MS = 50L
        internal const val AUTOPILOT_ARRIVAL_Z_TOLERANCE = 3.5f
        internal const val AUTOPILOT_VERTICAL_THRUST_Z = 1.5f
        internal const val AUTOPILOT_YAW_EMIT_THRESHOLD_RAD = 0.01f
        internal const val AUTOPILOT_STALL_TIMEOUT_MS = 5_000L
        internal const val AUTOPILOT_VERTICAL_STALL_TIMEOUT_MS = 2_500L
        internal const val AUTOPILOT_FLIGHT_SUPPRESSION_COOLDOWN_MS = 500L
        internal const val AUTOPILOT_STALL_MIN_PROGRESS_METERS = 0.25f

        /** Maximum time to wait for `AgentCachedTextureResponse` during legacy baking before falling back to local compositing. */
        internal const val LEGACY_CACHE_WAIT_MS = 1_200L
        internal const val DEFAULT_UDP_TRANSFER_TIMEOUT_MS = 10_000L
        internal const val DEFAULT_UDP_IMAGE_TIMEOUT_MS = 12_000L
        internal const val MAX_UDP_ASSET_BYTES = 1 * 1024 * 1024
        internal const val MAX_UDP_ASSET_PACKETS = 2_048
        internal const val MAX_UDP_IMAGE_BYTES = 4 * 1024 * 1024
        internal const val MAX_UDP_IMAGE_PACKETS = 8_192
        internal val ZERO_ALPHA_MASK_IMAGE = app.linkpoint.core.image.J2kImage(
            width = 1,
            height = 1,
            components = 1,
            data = byteArrayOf(0),
        )
        internal const val MAX_INCOMING_OFFER_IDS = 512
        internal const val MAX_PENDING_DECLINED_OFFER_IDS = 512
        internal const val PENDING_DECLINED_OFFER_TTL_MS = 60_000L
        internal const val MAX_LOCAL_INVENTORY_TX_IDS = 128
        internal const val MAP_ITEM_REFRESH_COOLDOWN_MS = 15_000L
    }

    internal fun activeCircuitPingSilenceMs(profile: BackgroundPowerProfile = _powerProfile.value): Long? = messageSyncHandler.activeCircuitPingSilenceMs(profile)
    internal fun updateAgentPaused(paused: Boolean) = messageSyncHandler.updateAgentPaused(paused)
    fun setPocketModeEnabled(enabled: Boolean) = messageSyncHandler.setPocketModeEnabled(enabled)
    fun onBackgroundHeartbeat() = messageSyncHandler.onBackgroundHeartbeat()
    suspend fun onBackgroundHeartbeatAndFlush(
        timeoutMs: Long = DEFAULT_BACKGROUND_HEARTBEAT_TIMEOUT_MS,
    ) = messageSyncHandler.onBackgroundHeartbeatAndFlush(timeoutMs)

    /**
     * Updates the foreground simulator UDP bandwidth cap in kbps (clamped to
     * [Messages.MIN_MAX_BANDWIDTH_KBPS]..[Messages.MAX_MAX_BANDWIDTH_KBPS]). When connected in
     * [BackgroundPowerProfile.FOREGROUND], immediately transmits the scaled `AgentThrottle` to
     * the root and child circuits; background-paused and Pocket Mode profiles remain pinned to
     * [Messages.BACKGROUND_THROTTLE].
     */
    fun setMaxBandwidthKbps(kbps: Int) {
        val clamped = kbps.coerceIn(Messages.MIN_MAX_BANDWIDTH_KBPS, Messages.MAX_MAX_BANDWIDTH_KBPS)
        if (_maxBandwidthKbps.value == clamped) return
        _maxBandwidthKbps.value = clamped
        if (!tearingDown && _state.value == ConnectionState.CONNECTED && _powerProfile.value == BackgroundPowerProfile.FOREGROUND) {
            messageSyncHandler.sendActiveThrottleToAllCircuits()
        }
    }

    internal fun activeThrottleBps(): List<Float> {
        val profile = _powerProfile.value
        return if (profile == BackgroundPowerProfile.FOREGROUND) {
            Messages.throttleForMaxBandwidthKbps(_maxBandwidthKbps.value)
        } else {
            profile.throttleBps
        }
    }

    fun setForeground(inForeground: Boolean) = messageSyncHandler.setForeground(inForeground)

    /** Alias of [setForeground] for foreground visibility trackers. */
    fun setAppForeground(inForeground: Boolean) = setForeground(inForeground)

    internal fun launchBackgroundPauseTimer(): Job = messageSyncHandler.launchBackgroundPauseTimer()
    fun completePendingBackgroundPause() = messageSyncHandler.completePendingBackgroundPause()
    internal fun resetAgentPauseState(rescheduleIfBackgrounded: Boolean = false): Job? = messageSyncHandler.resetAgentPauseState(rescheduleIfBackgrounded)

    @JvmName("syncAgentPauseOnConnected")
    internal fun syncAgentPauseOnConnected() = messageSyncHandler.syncAgentPauseOnConnected()

    @JvmName("syncAgentPauseOnConnected")
    internal fun syncAgentPauseOnConnected(
        immediateBackgroundPause: Boolean,
        syncPresence: Boolean = true,
    ) = messageSyncHandler.syncAgentPauseOnConnected(immediateBackgroundPause, syncPresence)
    internal fun idleAgentUpdateIntervalMs(): Long = messageSyncHandler.idleAgentUpdateIntervalMs()
    internal fun activeWatchdogIntervalMs(): Long = messageSyncHandler.activeWatchdogIntervalMs()
    internal fun hasActiveControlFlags(flags: Long = controlFlags): Boolean = (flags and PASSIVE_CONTROL_FLAGS_MASK.inv()) != 0L

    internal fun hasActiveAgentUpdateInput(
        flags: Long = controlFlags,
        autoPilotState: AutoPilotState = _autoPilot.value,
    ): Boolean = messageSyncHandler.hasActiveAgentUpdateInput(flags, autoPilotState)
    internal fun wakeAgentUpdateOnIdleToActive(
        wasActive: Boolean,
        isActive: Boolean = hasActiveAgentUpdateInput(),
    ) = messageSyncHandler.wakeAgentUpdateOnIdleToActive(wasActive, isActive)
    internal fun agentUpdateDelayMs(): Long = messageSyncHandler.agentUpdateDelayMs()
    internal suspend fun agentUpdateLoop() = messageSyncHandler.agentUpdateLoop()
    internal suspend fun watchdog() = messageSyncHandler.watchdog()
    internal fun evictIdleHttpConnections() = messageSyncHandler.evictIdleHttpConnections()

    /** True when the current region advertises `SendUserReportWithScreenshot` for screenshot-backed abuse reports. */
    fun hasAbuseReportScreenshotCapability(): Boolean = _state.value == ConnectionState.CONNECTED &&
        !_capabilities.value["SendUserReportWithScreenshot"].isNullOrBlank()

    suspend fun submitAbuseReport(request: AbuseReportRequest): AbuseReportResult = messageSyncHandler.submitAbuseReport(request)
    internal val _chatHistoryHydrationInvocations = MutableStateFlow(0)
    internal val _groupChatHistoryHydrationInvocations = MutableStateFlow(0)

    /** Observable count of [hydrateChatHistory] invocations on this session instance. */
    val chatHistoryHydrationInvocationsFlow: StateFlow<Int> = _chatHistoryHydrationInvocations.asStateFlow()

    /** Observable count of [hydrateGroupChatHistory] invocations on this session instance. */
    val groupChatHistoryHydrationInvocationsFlow: StateFlow<Int> = _groupChatHistoryHydrationInvocations.asStateFlow()

    /** Number of [hydrateChatHistory] invocations observed on this session instance. */
    val chatHistoryHydrationInvocations: Int
        get() = _chatHistoryHydrationInvocations.value

    /** Number of [hydrateGroupChatHistory] invocations observed on this session instance. */
    val groupChatHistoryHydrationInvocations: Int
        get() = _groupChatHistoryHydrationInvocations.value

    fun hydrateChatHistory(entries: List<ChatEntry>) = messageSyncHandler.hydrateChatHistory(entries)
    fun hydrateGroupChatHistory(byGroup: Map<UUID, List<GroupChatEntry>>) = messageSyncHandler.hydrateGroupChatHistory(byGroup)
    fun clearHistoricalChat() = messageSyncHandler.clearHistoricalChat()
    fun clearRetainedChat() = messageSyncHandler.clearRetainedChat()
    fun appendSystemMessage(text: String) = messageSyncHandler.appendSystemMessage(text)
    internal fun requireConnected() = check(_state.value == ConnectionState.CONNECTED) { "Not connected to Second Life" }
    internal fun nextId() = ids.getAndIncrement()
    internal fun system(text: String) {
        val _ = appendLiveChat(trackUnread = false) { id ->
            ChatEntry(id, ChatKind.SYSTEM, null, "System", text, 1, null, false, clock())
        }
    }
    internal class BudgetEviction {
        var removedGroupSessions: MutableList<UUID>? = null
        var removedConferenceSessions: MutableList<UUID>? = null
        var trimmedGroupEntries: MutableList<Pair<UUID, List<GroupChatEntry>>>? = null
        var trimmedConferenceEntries: MutableList<Pair<UUID, List<ConferenceChatEntry>>>? = null

        fun addRemovedGroupSession(groupId: UUID) {
            val list = removedGroupSessions ?: ArrayList<UUID>(2).also { removedGroupSessions = it }
            val _ = list.add(groupId)
        }

        fun addRemovedConferenceSession(confId: UUID) {
            val list = removedConferenceSessions ?: ArrayList<UUID>(2).also { removedConferenceSessions = it }
            val _ = list.add(confId)
        }

        fun addTrimmedGroupEntries(groupId: UUID, entries: List<GroupChatEntry>) {
            if (entries.isEmpty()) return
            val list = trimmedGroupEntries ?: ArrayList<Pair<UUID, List<GroupChatEntry>>>(2).also { trimmedGroupEntries = it }
            val _ = list.add(groupId to entries)
        }

        fun addTrimmedConferenceEntries(confId: UUID, entries: List<ConferenceChatEntry>) {
            if (entries.isEmpty()) return
            val list = trimmedConferenceEntries ?: ArrayList<Pair<UUID, List<ConferenceChatEntry>>>(2).also { trimmedConferenceEntries = it }
            val _ = list.add(confId to entries)
        }
    }

    internal fun <T> pruneSessionMapLru(
        map: LinkedHashMap<UUID, List<T>>,
        maxSessions: Int,
        protectedId: UUID?,
        activeIds: Set<UUID>,
        evictedSessionsOut: MutableList<UUID>? = null,
    ) = messageSyncHandler.pruneSessionMapLru(map, maxSessions, protectedId, activeIds, evictedSessionsOut)
    internal fun enforceGlobalGroupAndConferenceChatBudget(
        protectedGroupId: UUID? = null,
        protectedConferenceId: UUID? = null,
    ): BudgetEviction? = messageSyncHandler.enforceGlobalGroupAndConferenceChatBudget(protectedGroupId, protectedConferenceId)
    internal fun addChat(e: ChatEntry, trackUnread: Boolean = true) = messageSyncHandler.addChat(e, trackUnread)

    internal fun appendLiveChat(trackUnread: Boolean = true, create: (Long) -> ChatEntry): Long = messageSyncHandler.appendLiveChat(trackUnread, create)
}
