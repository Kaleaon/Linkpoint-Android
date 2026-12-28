package app.linkpoint.core

import app.linkpoint.core.appearance.AppearanceBakeCoordinator
import app.linkpoint.core.cache.DiskByteCache
import app.linkpoint.core.chat.ChatOutboundOptions
import app.linkpoint.core.diagnostics.NetworkTelemetry
import app.linkpoint.core.env.EnvironmentSelection
import app.linkpoint.core.env.ParsedEnvironmentSettings
import app.linkpoint.core.env.RegionEnvironment
import app.linkpoint.core.env.SettingsAssetFetcher
import app.linkpoint.core.env.Sky
import app.linkpoint.core.env.Water
import app.linkpoint.core.group.GroupLandAccountingController
import app.linkpoint.core.image.LocalTextureRegistry
import app.linkpoint.core.image.PromotionDispatchStatus
import app.linkpoint.core.inventory.InventoryLinkScanner
import app.linkpoint.core.inventory.InventoryRepository
import app.linkpoint.core.inventory.LinkBulkOperationResult
import app.linkpoint.core.inventory.LinkBulkProgress
import app.linkpoint.core.inventory.MarketplaceListing
import app.linkpoint.core.inventory.MarketplaceListingsState
import app.linkpoint.core.inventory.NotecardEmbeddedItem
import app.linkpoint.core.inventory.NotecardParser
import app.linkpoint.core.inventory.ParsedNotecard
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.lsl.LslPreprocessorConfig
import app.linkpoint.core.lsl.LslPreprocessorResult
import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import app.linkpoint.core.parcel.*
import app.linkpoint.core.scene.AnimFetcher
import app.linkpoint.core.scene.FlexibleParams
import app.linkpoint.core.scene.FollowCamParams
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.LLWearable
import app.linkpoint.core.scene.LightImageParams
import app.linkpoint.core.scene.LightParams
import app.linkpoint.core.scene.MediaEntry
import app.linkpoint.core.scene.ObjectCostData
import app.linkpoint.core.scene.ObjectMedia
import app.linkpoint.core.scene.ObjectMediaPlayback
import app.linkpoint.core.scene.ObjectMediaPlayback.MediaFrame
import app.linkpoint.core.scene.ObjectMediaPlayback.MediaFrameEvent
import app.linkpoint.core.scene.ObjectMediaPlayback.MediaImplState
import app.linkpoint.core.scene.ObjectPhysicsData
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
import app.linkpoint.core.tools.PresenceConfig
import app.linkpoint.core.tools.PresenceNoticeFormatter
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.core.tools.ResolvedFavoritesSnapshot
import app.linkpoint.core.tools.ResolvedLandmark
import app.linkpoint.core.tools.RlvaAuditEntry
import app.linkpoint.core.tools.RlvaEngine
import app.linkpoint.core.tools.RlvaOwnerVerificationMode
import app.linkpoint.core.tools.RlvaRestriction
import app.linkpoint.core.tools.RlvaTrustPolicy
import app.linkpoint.core.tools.RlvaVisionSphereState
import app.linkpoint.core.tools.SlurlDestination
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.util.UUID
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
    initialLocalMeshMaxTotalBytes: Long? = null,
) {
    @Volatile
    var deviceTier: DeviceTier = deviceTier
        internal set

    @Volatile
    internal var tierDefaults: DeviceTierDefaults = DeviceTierDefaults.forTier(deviceTier)

    internal val teleportState = ViewerSessionTeleportState()
    internal val mediaState = ViewerSessionMediaState()
    internal val worldState = ViewerSessionWorldState(this)
    internal val inventoryState = ViewerSessionInventoryState(this, tierDefaults.confirmedMissingInventoryItemIdsCap)
    internal val appearanceState = ViewerSessionAppearanceState(this)
    internal val attachmentStateReconciler = appearanceState.attachmentStateReconciler
    internal val socialState = ViewerSessionSocialState(this, initialDisplayNameFormat, initialTypingSettings)
    internal val pathfindingHandler = ViewerSessionPathfindingHandler(this)
    internal val _agentExperiences = worldState._agentExperiences
    internal val _agentPaused = worldState._agentPaused
    internal val _capabilities = worldState._capabilities
    internal val _estateAccess = worldState._estateAccess
    internal val _estateCovenant = worldState._estateCovenant
    internal val _estateSettings = worldState._estateSettings
    internal val _isSeated = worldState._isSeated
    internal val _nearby = worldState._nearby
    internal val _objectProperties = worldState._objectProperties
    internal val _parcel = worldState._parcel
    internal val _parcelExperiences = worldState._parcelExperiences
    internal val _parcelObjectOwners = worldState._parcelObjectOwners
    internal val _parcelOverlay = worldState._parcelOverlay
    internal val _parcelPropertiesRevision = worldState._parcelPropertiesRevision
    internal val _pathfindingState = worldState._pathfindingState
    internal val _reconnectSnapshotActive = worldState._reconnectSnapshotActive
    internal val _region = worldState._region
    internal val _regionExperiences = worldState._regionExperiences
    internal val _state = worldState._state
    internal val _telehubState = worldState._telehubState
    internal val objectPropertiesBacking = worldState.objectPropertiesBacking
    internal val requestedObjectProps = worldState.requestedObjectProps
    internal val _activeGestures = inventoryState._activeGestures
    internal val _activeOutfitOperationFolderId = inventoryState._activeOutfitOperationFolderId
    internal val _allLandmarks = inventoryState._allLandmarks
    internal val _favoriteLandmarks = inventoryState._favoriteLandmarks
    internal val _inventory = inventoryState._inventory
    internal val _inventoryCrawlProgress = inventoryState._inventoryCrawlProgress
    internal val _marketplaceListings = inventoryState._marketplaceListings
    internal val _offers = inventoryState._offers
    internal val _resolvedLandmarks = inventoryState._resolvedLandmarks
    internal val _rlvaRestrictions = inventoryState._rlvaRestrictions
    internal val _taskInventories = inventoryState._taskInventories
    internal val _taskInventoryStates = inventoryState._taskInventoryStates
    internal val inventoryLock = inventoryState.inventoryLock
    internal val itemParentIndex = inventoryState.itemParentIndex
    internal val knownInventoryIds = inventoryState.knownInventoryIds
    internal val _appearanceSyncState = appearanceState._appearanceSyncState
    internal val _avatarGroups = appearanceState._avatarGroups
    internal val _avatarNames = appearanceState._avatarNames
    internal val _isOutfitMutationBusy = appearanceState._isOutfitMutationBusy
    internal val _localTypingPeers = appearanceState._localTypingPeers
    internal val lastBakeCacheHashes = appearanceState.lastBakeCacheHashes
    internal val lastBakedTextures = appearanceState.lastBakedTextures
    internal val outfitMutationMutex = appearanceState.outfitMutationMutex
    internal val wornWearablesStore = appearanceState.wornWearablesStore
    internal val _activeGroupId = socialState._activeGroupId
    internal val _activeGroupSessions = socialState._activeGroupSessions
    internal val _balance = socialState._balance
    internal val _chat = socialState._chat
    internal val _chatUnreadState = socialState._chatUnreadState
    internal val _conferenceChat = socialState._conferenceChat
    internal val _conferenceSessions = socialState._conferenceSessions
    internal val _dialogHistory = socialState._dialogHistory
    internal val _dialogs = socialState._dialogs
    internal val _friendLocations = socialState._friendLocations
    internal val _friends = socialState._friends
    internal val _gridCapabilityProfile = socialState._gridCapabilityProfile
    internal val _gridSearch = socialState._gridSearch
    internal val _groupChat = socialState._groupChat
    internal val _groupMembers = socialState._groupMembers
    internal val _groupNoticeDigestRefresh = socialState._groupNoticeDigestRefresh
    internal val _groupNoticeSummaries = socialState._groupNoticeSummaries
    internal val _groupNotices = socialState._groupNotices
    internal val _groupProfiles = socialState._groupProfiles
    internal val _groupRoles = socialState._groupRoles
    internal val _groupSessionRosters = socialState._groupSessionRosters
    internal val _groupTitles = socialState._groupTitles
    internal val _groups = socialState._groups
    internal val _knownNames = socialState._knownNames
    internal val _liveNotifications = socialState._liveNotifications
    internal val _mapBlocks = socialState._mapBlocks
    internal val _meanCollisions = socialState._meanCollisions
    internal val _muteList = socialState._muteList
    internal val _mutedIds = socialState._mutedIds
    internal val _notices = socialState._notices
    internal val _notifications = socialState._notifications
    internal val _outgoingFriendRequests = socialState._outgoingFriendRequests
    internal val _paymentNotices = socialState._paymentNotices
    internal val _presenceConfig = socialState._presenceConfig
    internal val _scriptDialogRecording = socialState._scriptDialogRecording
    internal val _simTelemetry = socialState._simTelemetry
    internal val _trackedFriendLocation = socialState._trackedFriendLocation
    internal val _unreadGroupNoticeCounts = socialState._unreadGroupNoticeCounts
    internal val _unreadNoticeCount = socialState._unreadNoticeCount
    internal val _viewerTime = socialState._viewerTime
    internal val _waterPrims = socialState._waterPrims
    internal val _agentPosition = teleportState._agentPosition
    internal val _resolvedLures = teleportState._resolvedLures
    internal val _sitCamera = teleportState._sitCamera
    internal val _teleportHistory = teleportState._teleportHistory
    internal val _mediaPlayback = mediaState._mediaPlayback
    internal val _parcelMedia = mediaState._parcelMedia
    internal val mediaFetchJobs = mediaState.mediaFetchJobs

    @Volatile internal var agentIdBacking: UUID? = null

    @Volatile internal var circuit: Circuit? = null

    @Volatile internal var lastDisconnectWasKickBacking: Boolean = false

    @Volatile internal var login: LoginResult? = null

    @Volatile internal var seedCapabilityConsumed: Boolean = false

    @Volatile internal var sessionIdBacking: UUID? = null

    @Volatile internal var cachedInventoryAisUrl: String? = null

    @Volatile internal var cachedInventoryRepo: InventoryRepository? = null

    @Volatile internal var inventoryRepoOverrideForTest: InventoryRepository? = null

    @Volatile internal var localHoverHeightOverride: Float? = null

    @Volatile internal var teleportProtocolStage: TeleportProtocolStage = TeleportProtocolStage.IDLE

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

    fun applyDeviceTier(newTier: DeviceTier, syncLocalMeshBudget: Boolean = true) = applyDeviceTierImpl(newTier, syncLocalMeshBudget)
    val inForeground: StateFlow<Boolean> = _inForeground

    /** True while `AgentPause` is active because the app has been backgrounded past the debounce window. */
    val agentPaused: StateFlow<Boolean> = _agentPaused

    /** Alias of [agentPaused] for callers observing background pause state. */
    val isAgentPaused: StateFlow<Boolean> get() = _agentPaused

    /** True while Pocket 3D-Off mode is active, decoupling 3D throttle clamping from OS background state. */
    val pocketModeEnabled: StateFlow<Boolean> = _pocketModeEnabled

    /** Reactive power profile derived from [agentPaused] for coordinating background throttling and loops. */
    val powerProfile: StateFlow<BackgroundPowerProfile> = _powerProfile

    /** User-selected foreground simulator UDP bandwidth cap in kbps (`500..10000`). */
    val maxBandwidthKbps: StateFlow<Int> = _maxBandwidthKbps

    /** Dedupe keys for offline IMs seen via HTTP and/or UDP RetrieveInstantMessages. */

    val serverDmSyncEnabled: StateFlow<Boolean> = _serverDmSyncEnabled.asStateFlow()

    // Lock ordering invariant: always acquire `serverDmCacheLock` before `serverDmJobLock`
    // (never acquire `serverDmCacheLock` while holding `serverDmJobLock`).
    val serverDmHistory: StateFlow<Map<UUID, List<ServerDmMessage>>> = _serverDmHistory.asStateFlow()

    val serverDmHasMore: StateFlow<Map<UUID, Boolean>> = _serverDmHasMore.asStateFlow()

    val serverDmLoadingPeers: StateFlow<Set<UUID>> = _serverDmLoadingPeers.asStateFlow()

    /**
     * Compute an immutable [NetworkTelemetry] snapshot combining the active UDP [Circuit]
     * counters (bandwidth, lifetime + sliding-window loss, resends, ping RTT) with EventQueue
     * poll latency counters. Returns `null` only when neither a circuit nor any poll sample exists.
     */
    fun networkTelemetrySnapshot(): NetworkTelemetry? = eventQueueTelemetry.overlayOnto(circuit?.telemetrySnapshot())

    /** Latest measured EventQueueGet poll latency in milliseconds, or `null` when unmeasured. */
    val eventQueueLatencyMs: Long? get() = eventQueueTelemetry.lastLatencyMs

    val state: StateFlow<ConnectionState> = _state
    val chat: StateFlow<List<ChatEntry>> = _chat

    /** Session-scoped unread chat counts derived from per-channel message ID read cursors. */
    val chatUnreadState: StateFlow<ChatUnreadState> = _chatUnreadState

    /** Unread incoming local chat / object IM / system lines since the resident last viewed Local chat. */
    val unreadLocalChat: StateFlow<Int> = _unreadLocalChat

    /** Per-session unread incoming 1-to-1 IM counts keyed by IM session UUID. */
    val unreadImCounts: StateFlow<Map<UUID, Int>> = _unreadImCounts

    /** Per-group unread incoming group chat counts keyed by group UUID. */
    val unreadGroupCounts: StateFlow<Map<UUID, Int>> = _unreadGroupCounts

    /** Per-conference unread incoming chat counts keyed by conference session UUID. */
    val unreadConferenceCounts: StateFlow<Map<UUID, Int>> = _unreadConferenceCounts

    /** Total unread incoming group notices across all groups. */
    val unreadNoticeCount: StateFlow<Int> = _unreadNoticeCount

    /** Per-group unread incoming group notice counts keyed by group UUID. */
    val unreadGroupNoticeCounts: StateFlow<Map<UUID, Int>> = _unreadGroupNoticeCounts
    val friends: StateFlow<List<Friend>> = _friends
    val outgoingFriendRequests: StateFlow<Set<UUID>> = _outgoingFriendRequests
    val nearby: StateFlow<List<NearbyAvatar>> = _nearby

    /** Live enter/leave transitions for nearby avatars across chat range, draw distance, and region. */
    val radarPresenceEvents: SharedFlow<RadarPresenceEvent> = _radarPresenceEvents.asSharedFlow()

    /** Incoming `ACCEPT_LURE` and `DENY_LURE` responses to outgoing teleport offers. */
    val lureReplyEvents: SharedFlow<LureReplyEvent> = _lureReplyEvents.asSharedFlow()

    /** Bounded, newest-first list of residents recently encountered via chat, IM, or radar presence. */
    val recentPeople: StateFlow<List<RecentPerson>> = _recentPeople.asStateFlow()

    fun hydrateRecentPeople(entries: List<RecentPerson>) = hydrateRecentPeopleImpl(entries)

    /** Clears all tracked recent residents from in-memory session state. */
    fun clearRecentPeople() {
        _recentPeople.value = recentPeopleTracker.clear()
    }
    val region: StateFlow<RegionInfo?> = _region

    /** Active region restart countdown state derived from simulator `AlertMessage` notifications. */
    val regionRestartState: StateFlow<RegionRestartState?> = _regionRestartState
    val agentPosition: StateFlow<Vec3?> = _agentPosition
    val balance: StateFlow<Int?> = _balance

    /** Monotonically incremented each time a successful `MoneyBalanceReply` arrives, even if [balance] is unchanged. */
    val balanceReplySequence: StateFlow<Long> = _balanceReplySequence.asStateFlow()

    /** Configured `PayPriceReply` states received from the simulator, keyed by object UUID. */
    val payPrices: StateFlow<Map<UUID, ObjectPayPrice>> = _payPrices

    /** Session-scoped history of confirmed outgoing L$ payments and simulator `MoneyBalanceReply` notices, newest first. */
    val paymentNotices: StateFlow<List<PaymentNotice>> = _paymentNotices

    /** Reactive snapshot of learned resident and object names (`GetDisplayNames` / `UUIDNameReply` / `ObjectPropertiesFamily`). */
    val knownNames: StateFlow<Map<UUID, String>> = _knownNames

    /** Reactive snapshot of learned group names (`UUIDGroupNameReply` / `GroupProfileReply` / `AgentGroupDataUpdate`). */
    val knownGroupNames: StateFlow<Map<UUID, String>> = _knownGroupNames.asStateFlow()

    /** Active resident name formatting preference reflected in [knownNames]. */
    val displayNameFormat: StateFlow<DisplayNameFormat> = _displayNameFormat

    /** Server-synced account maturity state initialized from login and updated via capabilities. */
    val accountMaturity: StateFlow<AccountMaturityState> = _accountMaturity

    /** Full structured [AvatarName] entries from `GetDisplayNames`, `DisplayNameUpdate`, or legacy UDP fallback. */
    val avatarNames: StateFlow<Map<UUID, AvatarName>> = _avatarNames

    /** Public groups per resident received via `AvatarGroupsReply` (Low 173). */
    val avatarGroups: StateFlow<Map<UUID, List<AvatarGroupEntry>>> = _avatarGroups

    /** True when the current region advertises the `SetDisplayName` capability. */
    val canSetDisplayName: Boolean get() = _capabilities.value.containsKey("SetDisplayName")

    /** True when the current region advertises the `GetDisplayNames` capability. */
    val hasDisplayNamesCap: Boolean get() = _capabilities.value.containsKey("GetDisplayNames")

    /** Learned object -> owner (or group, when group-owned) UUIDs from `ObjectPropertiesFamily` / scene updates. */
    val objectOwners: StateFlow<Map<UUID, UUID>> = _objectOwners
    val groupOwnedObjects: StateFlow<Set<UUID>> = _groupOwnedObjects
    val teleportSession: StateFlow<TeleportSessionState?> = _teleportSession

    /** Session-scoped Teleport Back / Forward navigation stack. */
    val teleportHistory: StateFlow<TeleportHistoryState> = _teleportHistory

    // Lock order: sitStateLock -> autoPilotLock. Never call stepAutoPilot() while holding autoPilotLock.

    /** Session-level Auto-Pilot walk-to or Follow-Avatar state. */
    val autoPilot: StateFlow<AutoPilotState> = _autoPilot

    val notices: SharedFlow<ViewerNotice> = _notices

    fun postErrorNotice(
        message: String,
        typedReason: SessionNoticeReason = SessionNoticeReason.Generic(message),
        expectedUserError: Boolean = true,
        reasonCode: String? = null,
    ) = postErrorNoticeImpl(message, typedReason, expectedUserError, reasonCode)

    /** Decoded `ScriptTeleportRequest` (`Low 195` / `llMapDestination`) map requests after mute filtering. */
    val scriptTeleportRequests: SharedFlow<ScriptTeleportRequestEvent> = _scriptTeleportRequests.asSharedFlow()

    /**
     * Emits wrapped Second Life yaw radians (East-zero CCW) whenever session-driven avatar heading
     * changes occur (login/teleport/region-crossing `LookAt`, RLVa `@setrot`, or AutoPilot
     * steering and completion).
     */
    val forcedYawEvents: SharedFlow<Float> = _forcedYawEvents.asSharedFlow()

    /** Live progress of the throttled background inventory folder crawler. */
    val inventoryCrawlProgress: StateFlow<InventoryCrawlProgress> = _inventoryCrawlProgress

    val rawMessages: SharedFlow<Received> = _raw
    val inventory: StateFlow<InventoryState> = _inventory

    /** Reactive Second Life Marketplace Direct Delivery merchant status and listings snapshot. */
    val marketplaceListings: StateFlow<MarketplaceListingsState> = _marketplaceListings

    /** Reactive list of landmark items inside the resident's `Favorites` system folder (`typeDefault == 23`). */
    val favoriteLandmarks: StateFlow<List<InventoryItem>> = _favoriteLandmarks

    /**
     * Background-resolved favorite landmarks with region names and local coordinates,
     * refreshed automatically when `Favorites` inventory or `ViewerAsset` capability updates.
     */
    val resolvedFavoriteLandmarks: StateFlow<ResolvedFavoritesSnapshot> = _resolvedFavoriteLandmarks

    /** Clears the in-memory parsed landmark asset cache. */
    fun clearLandmarkAssetCache() {
        landmarkAssetCache.clear()
    }

    /** Reactive list of non-Trash landmark items across loaded inventory folders (preferring `Landmarks`, `typeDefault == 3`). */
    val allLandmarks: StateFlow<List<InventoryItem>> = _allLandmarks

    /** User landmarks (from Inventory `Landmarks` & `Favorites`) resolved to World Map coordinates. */
    val resolvedLandmarks: StateFlow<Map<UUID, ResolvedLandmark>> = _resolvedLandmarks

    /** Scoped inventory projection for the Outfits screen, updated only when outfit-relevant inventory changes. */
    val outfitsInventorySnapshot: StateFlow<OutfitsInventorySnapshot> = _outfitsInventorySnapshot.asStateFlow()
    val favoriteWearables: StateFlow<List<FavoriteWearableEntry>> = _favoriteWearables.asStateFlow()
    val favoriteWearableSubfolders: StateFlow<List<InventoryFolder>> = _favoriteWearableSubfolders.asStateFlow()
    val favoriteWearablesSnapshot: StateFlow<FavoriteWearablesSnapshot> = _favoriteWearablesSnapshot.asStateFlow()

    /** Scoped inventory projection for Places and Teleport UI, updated only when landmark-relevant inventory changes. */
    val placesInventorySnapshot: StateFlow<PlacesInventorySnapshot> = _placesInventorySnapshot.asStateFlow()

    fun setFavoriteLandmarkOrder(order: List<UUID>) = setFavoriteLandmarkOrderImpl(order)
    init {
        scope.launch(Dispatchers.Unconfined) {
            _inventory.collect {
                // Updates originating from updateInventoryState() publish derived landmarks
                // and outfits snapshots immediately after releasing inventoryLock so lock hold
                // time never includes extraction or downstream StateFlow emission.
                if (!Thread.holdsLock(inventoryLock)) {
                    publishDerivedLandmarks()
                    publishDerivedOutfitsSnapshot()
                    publishDerivedFavoriteWearables()
                }
            }
        }
    }

    /** Live inventory deliveries received via `UpdateCreateInventoryItem` (Low 267) and `BulkUpdateInventory` (Low 281). */
    val inventoryDeliveries: SharedFlow<InventoryDeliveryEvent> = _inventoryDeliveries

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
    ): MarketplaceListing = setMarketplaceListingActiveImpl(listingId, active, listingFolderId, versionFolderId)
    suspend fun syncMarketplaceListingStock(listingId: Int, listingFolderId: UUID? = null, versionFolderId: UUID? = null): MarketplaceListing = syncMarketplaceListingStockImpl(listingId, listingFolderId, versionFolderId)
    suspend fun associateMarketplaceListing(
        listingId: Int,
        listingFolderId: UUID,
        versionFolderId: UUID? = null,
    ): MarketplaceListing = associateMarketplaceListingImpl(listingId, listingFolderId, versionFolderId)
    fun setActiveInventoryPath(folderIds: Collection<UUID>) = setActiveInventoryPathImpl(folderIds)
    fun setActiveInventoryPath(paneId: String, folderIds: Collection<UUID>) = setActiveInventoryPathImpl(paneId, folderIds)
    fun clearActiveInventoryPath(paneId: String) = clearActiveInventoryPathImpl(paneId)
    fun trimInventoryMemory(aggressive: Boolean = false): Int = trimInventoryMemoryImpl(aggressive)

    /** Currently active wearable slots (ordered per-slot lists of body parts & clothing/BoM layers) from `AgentWearablesUpdate` and local wear actions. */
    val wornWearables: StateFlow<Map<WearableType, List<WornWearable>>> = wornWearablesStore.wornWearables

    /** Observable status for Shape wearable uploads and Server-Side / legacy appearance bakes. */
    val appearanceSyncState: StateFlow<AppearanceSyncState> = _appearanceSyncState

    /** True while a session-scoped appearance save (shape, in-place wearable, or copy) is actively running. */
    val appearanceSaveActive: StateFlow<Boolean> = _appearanceSaveActive.asStateFlow()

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

    val groups: StateFlow<List<GroupInfo>> = _groups

    /** Per-group chat session history keyed by group UUID, isolated from 1-to-1 resident IMs in [chat]. */
    val groupChat: StateFlow<Map<UUID, List<GroupChatEntry>>> = _groupChat

    /** Lazily started group chat sessions currently active (bounded by [MAX_ACTIVE_GROUP_SESSIONS]). */
    val activeGroupSessions: StateFlow<Set<UUID>> = _activeGroupSessions

    /** Live group chat session participants keyed by group UUID, populated from `ChatterBoxSessionAgentListUpdates`. */
    val groupSessionRosters: StateFlow<Map<UUID, Map<UUID, GroupSessionParticipant>>> = _groupSessionRosters

    /** Active ad-hoc conference sessions keyed by conference session UUID, isolated from formal [groups]. */
    val conferenceSessions: StateFlow<Map<UUID, ConferenceSession>> = _conferenceSessions

    /** Per-conference chat history keyed by conference session UUID. */
    val conferenceChat: StateFlow<Map<UUID, List<ConferenceChatEntry>>> = _conferenceChat

    /** Received group notices (`IM_GROUP_NOTICE`, dialog = 32), newest first. */
    val groupNotices: StateFlow<List<GroupNotice>> = _groupNotices
    val parcel: StateFlow<ParcelInfo?> = _parcel

    /** Monotonically incremented each time an authoritative `ParcelProperties` event arrives from the simulator. */
    val parcelPropertiesRevision: StateFlow<Long> = _parcelPropertiesRevision

    /** Assembled 64x64 (4m cell) region parcel overlay from inbound `ParcelOverlay` (Low 196) packets. */
    val parcelOverlay: StateFlow<ParcelOverlayGrid> = _parcelOverlay
    val inspectedParcel: StateFlow<ParcelInfo?> get() = parcelPropertiesState.inspectedParcel
    val inspectedParcelPropertiesRevision: StateFlow<Long> get() = parcelPropertiesState.inspectedParcelPropertiesRevision

    /** 64x64 region parcel boundary, ownership, and restricted-parcel overlay grid (4m x 4m cells) for 3D and minimap rendering. */
    val parcelOverlayState = ParcelOverlayRenderGrid()
    val parcelOverlayVersion: StateFlow<Int> = _parcelOverlayVersion
    val parcelOverlaySnapshot: StateFlow<ParcelOverlaySnapshot> = _parcelOverlaySnapshot

    val offers: StateFlow<List<PendingOffer>> = _offers

    /** Bounded session-scoped history of accepted and declined teleport lures for IM transcripts. */
    val resolvedLures: StateFlow<List<ResolvedLure>> = _resolvedLures

    /** Script dialogs (llDialog / llTextBox) waiting for an answer, oldest first; the UI shows the first. Unanswered ones past the cap drop off the front, as in React-Linkpoint's queue. */
    val dialogs: StateFlow<List<ScriptDialog>> = _dialogs

    /** Bounded per-session history of answered, replied, dismissed, and superseded script dialogs, newest first. */
    val dialogHistory: StateFlow<List<ScriptDialogHistoryEntry>> = _dialogHistory

    /** Live state of the script dialog macro recorder. */
    val scriptDialogRecording: StateFlow<ScriptDialogRecordingState> = _scriptDialogRecording

    /** Live state of the sequential script dialog macro replay controller. */
    val scriptDialogMacroReplay: StateFlow<ScriptDialogMacroReplayState> = _scriptDialogMacroReplay

    /** Pending LSL llRequestPermissions prompts (ScriptQuestion Low 188). */
    val scriptPermissions: StateFlow<List<ScriptPermissionPrompt>> = _scriptPermissions

    /** Bounded session-scoped LSL runtime errors and `DEBUG_CHANNEL` (`chatType == 6`) messages. */
    val scriptDebugState: StateFlow<ScriptDebugState> = _scriptDebugState

    fun activeOverheadChatUtterances(
        nowMs: Long = clock(),
        maxAgeMs: Long = OverheadChatBuffer.DEFAULT_FADE_DURATION_MS,
        includeObjects: Boolean = false,
    ): Map<UUID, List<OverheadChatUtterance>> = activeOverheadChatUtterancesImpl(nowMs, maxAgeMs, includeObjects)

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

    /** Pending Second Life Experience permission requests (UDP `ScriptQuestion` with `Experience.ExperienceID`). */
    val experiencePermissions: StateFlow<List<ExperiencePermissionPrompt>> = _experiencePermissions

    /**
     * Resident's allowed and blocked Second Life Experiences, synced lazily via `AgentExperiences`
     * and enriched through the shared session-scoped `GetExperienceInfo` metadata cache.
     */
    val agentExperiences: StateFlow<AgentExperiencesState> = _agentExperiences

    /**
     * Parcel-level Allowed and Blocked Second Life Experiences, synced via
     * `ParcelAccessListRequest`/`Reply` (`AL_ALLOW_EXPERIENCE` / `AL_BLOCK_EXPERIENCE`) and
     * enriched through the shared session-scoped `GetExperienceInfo` metadata cache.
     */
    val parcelExperiences: StateFlow<ParcelExperiencesState> = _parcelExperiences

    /**
     * Region/estate-level Key (`trusted`), Allowed, and Blocked Second Life Experiences,
     * synced via the `RegionExperiences` capability and enriched through the shared
     * session-scoped `GetExperienceInfo` metadata cache.
     */
    val regionExperiences: StateFlow<RegionExperiencesState> = _regionExperiences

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

    /** Recent simulator `MeanCollisionAlert` (Low 136) bump/push/object collision events, bounded by [MAX_MEAN_COLLISIONS]. */
    val meanCollisions: StateFlow<List<MeanCollisionEvent>> = _meanCollisions

    /** Unified persistent Notification Center feed (alerts, links, offers, dialogs, script permissions), newest first. */
    val notifications: StateFlow<List<NotificationRecord>> = _notifications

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

    /** Aurora-style Do Not Disturb mode: suppresses non-caution popup banners while still queuing into the Notification Center. */
    val doNotDisturb: StateFlow<Boolean> = _doNotDisturb

    /** Resident UUIDs currently typing in 1-to-1 IM (`ImDialog.TYPING_START` / `TYPING_STOP`). */
    val typingPeers: StateFlow<Set<UUID>> = _typingPeers

    /**
     * Nearby residents currently typing in local chat (`ChatType.START_TYPING` / `STOP_TYPING`),
     * keyed by resident UUID with their display name.
     */
    val localTypingPeers: StateFlow<Map<UUID, String>> = _localTypingPeers

    /** Current outgoing typing animation and indicator preferences (all enabled by default). */
    val typingSettings: OutgoingTypingSettings
        get() = typingSettingsBacking

    fun updateTypingSettings(
        playTypingAnimation: Boolean = typingSettingsBacking.playTypingAnimation,
        sendLocalTypingIndicators: Boolean = typingSettingsBacking.sendLocalTypingIndicators,
        sendImTypingIndicators: Boolean = typingSettingsBacking.sendImTypingIndicators,
    ) = updateTypingSettingsImpl(playTypingAnimation, sendLocalTypingIndicators, sendImTypingIndicators)
    fun updateTypingSettings(settings: OutgoingTypingSettings) = updateTypingSettingsImpl(settings)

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

    /** Non-null object UUIDs currently reported in `AvatarAnimation.animationSources` for self. */
    val selfAnimationSources: StateFlow<List<UUID>> = _selfAnimationSources

    /** Non-null animation UUIDs currently reported in `AvatarAnimation` for self. */
    val selfActiveAnimations: StateFlow<Set<UUID>> = _selfActiveAnimations

    /**
     * Monotonically increasing epoch incremented whenever simulator-side avatar animation state
     * may have been reset (same-region teleports, region transitions, or session animation resets).
     */
    val simulatorAnimationEpoch: StateFlow<Long> = _simulatorAnimationEpoch

    /** Full grid-synchronised mute / block list entries (residents, objects, groups, legacy by-name). */
    val muteList: StateFlow<List<MuteEntry>> = _muteList

    /** Blocked / muted resident and object UUIDs. */
    val mutedIds: StateFlow<Set<UUID>> = _mutedIds

    /** Folder ID of the currently executing outfit wear/remove operation, or `null` when idle. */
    val activeOutfitOperationFolderId: StateFlow<UUID?> = _activeOutfitOperationFolderId

    /**
     * `true` while any serialized outfit mutation (outfit wear/remove, save, update-in-place,
     * RLVa shared folder attach/detach, or bulk wear/detach) holds [outfitMutationMutex].
     */
    val isOutfitMutationBusy: StateFlow<Boolean> = _isOutfitMutationBusy

    val alwaysRun: StateFlow<Boolean> = _alwaysRun

    val isSeated: StateFlow<Boolean> = _isSeated

    /** True when the avatar is sitting on the ground (unparented with a ground-sit animation or pending ground sit). */
    val isGroundSitting: StateFlow<Boolean> = _isGroundSitting

    /** Active sit camera offsets and mouselook flag from the latest approved `AvatarSitResponse`, or null when standing. */
    val sitCamera: StateFlow<SitCameraConfig?> = _sitCamera

    /** Active scripted follow-camera parameter snapshot from `SetFollowCamProperties`, or null when inactive. */
    val followCam: StateFlow<FollowCamParams?> = _followCam

    /** Active simulator camera collide plane `(nx, ny, nz, d)` from `CameraConstraint`, or null when unconstrained. */
    val cameraConstraintPlane: StateFlow<Vec4?> = _cameraConstraintPlane

    /** Authoritative avatar flight state reconciled with simulator `AvatarAnimation` packets. */
    val isFlying: StateFlow<Boolean> = _isFlying

    /** Advisory flag from the current parcel's `ParcelFlags.ALLOW_FLY` bit (`true` when unknown or allowed). */
    val parcelAllowsFly: StateFlow<Boolean> = _parcelAllowsFly
    val avatarHealth: StateFlow<Float> = _avatarHealth
    val parcelAllowsDamage: StateFlow<Boolean> = _parcelAllowsDamage
    val combatLog: StateFlow<List<CombatLogEntry>> = _combatLog
    val healthDrops: SharedFlow<HealthDropEvent> = _healthDrops.asSharedFlow()
    val regionCombatSettings: StateFlow<RegionCombatSettings> = _regionCombatSettings

    /** Live avatar locomotion snapshot (Walk/Run/Fly/Hover/Sit/Crouch/Turn) used by the client-side AO. */
    val locomotion: StateFlow<AoLocomotionState> = _locomotion

    /** Resident presence state (`ONLINE` / `AWAY` / `BUSY`) and customizable auto-response settings. */
    val presenceConfig: StateFlow<PresenceConfig> = _presenceConfig

    /** True when the current [PresenceStatus.AWAY] state was entered automatically due to inactivity. */
    val autoAwayActive: StateFlow<Boolean> = _autoAwayActive.asStateFlow()

    /** Starred/VIP friend UUIDs allowed to break through Do Not Disturb alerts and optionally skip Busy auto-replies. */
    val vipFriendIds: StateFlow<Set<UUID>> = _vipFriendIds.asStateFlow()

    /** Updates the active set of starred/VIP friend UUIDs for presence auto-reply exemptions. */
    fun setVipFriendIds(ids: Set<UUID>) {
        _vipFriendIds.value = ids.toSet()
    }

    /** Simulator-reported object metadata (`ObjectProperties` / `ObjectPropertiesFamily`), keyed by full UUID. */
    val objectProperties: StateFlow<Map<UUID, ObjectPropertiesInfo>> = _objectProperties

    /** Opt-in RLVa (RestrainedLove Viewer API) engine — disabled by default in Settings. */
    val rlva: RlvaEngine = RlvaEngine(enabled = false)
    val rlvaRestrictions: StateFlow<List<RlvaRestriction>> = _rlvaRestrictions
    val rlvaVisionSphere: StateFlow<RlvaVisionSphereState> = _rlvaVisionSphere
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

    fun setRlvaEnabled(enabled: Boolean) = setRlvaEnabledImpl(enabled)
    fun setRlvaOwnerVerificationMode(mode: RlvaOwnerVerificationMode) {
        rlva.ownerVerificationMode = mode
    }

    fun setRlvaTrustedOwners(owners: Set<UUID>) {
        rlva.setTrustedOwners(owners)
    }

    fun setRlvaTrustPolicy(policy: RlvaTrustPolicy) {
        rlva.trustPolicy = policy
    }

    fun releaseRlvaObject(objectId: UUID) = releaseRlvaObjectImpl(objectId)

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
    ) = recordRlvaRejectedOwnerCommandInternal(objectId, objectName, ownerId, rawMessage, timestampMs)

    fun clearRlvaRestrictions() = clearRlvaRestrictionsImpl()

    /** Currently active gestures loaded from login or ActivateGestures. */
    val activeGestures: StateFlow<List<ActiveGesture>> = _activeGestures

    /** Live Second Life / OpenSim Grid Directory search state and results. */
    val gridSearch: StateFlow<GridSearchState> = _gridSearch
    val parcelAllowedList: StateFlow<List<ParcelAccessEntry>> = _parcelAllowedList
    val parcelBannedList: StateFlow<List<ParcelAccessEntry>> = _parcelBannedList
    val parcelObjectOwners: StateFlow<List<ParcelObjectOwner>> = _parcelObjectOwners
    val activeGroupId: StateFlow<UUID?> = _activeGroupId
    val groupProfiles: StateFlow<Map<UUID, GroupProfile>> = _groupProfiles

    /** Per-group role titles available to the resident (`GroupTitlesReply`, Low 376). */
    val groupTitles: StateFlow<Map<UUID, List<GroupTitle>>> = _groupTitles

    /** Per-group role definitions (`GroupRoleDataReply`, Low 372). */
    val groupRoles: StateFlow<Map<UUID, List<GroupRoleData>>> = _groupRoles

    /** Per-group incrementally assembled member roster (`GroupMembersReply`, Low 367). */
    val groupMembers: StateFlow<Map<UUID, GroupMembersState>> = _groupMembers

    /** Per-group ban list state fetched from the `GroupBanList` capability. */
    val groupBanLists: StateFlow<Map<UUID, GroupBanListState>> get() = groupAdmin.groupBanLists

    /** Per-group role assignments keyed as `groupId -> (memberId -> setOf(roleId))`. */
    val groupRoleMembers: StateFlow<Map<UUID, Map<UUID, Set<UUID>>>> get() = groupAdmin.groupRoleMembers

    /** Per-group owned parcel list and total land-in-use state (`PlacesReply`, Low 30). */
    val groupParcels: StateFlow<Map<UUID, GroupParcelsState>> get() = groupLandAccounting.groupParcels

    /** Per-group L$ accounting state (planning summary, details, and sales transactions). */
    val groupAccounting: StateFlow<Map<UUID, GroupAccountingState>> get() = groupLandAccounting.groupAccounting

    /** Reactive My Land overview state (personal parcels, tier allowance, and active group contributions). */
    val landHoldings: StateFlow<LandHoldingsState> get() = landHoldingsController.state

    /** Resident land tier allowance totals parsed from `MoneyBalanceReply` (`SquareMetersCredit` / `SquareMetersCommitted`). */
    val landTier: StateFlow<LandTierSummary> get() = landHoldingsController.tier

    /** Per-group archived notice summaries returned by `GroupNoticesListReply` (Low 59). */
    val groupNoticeSummaries: StateFlow<Map<UUID, List<GroupNoticeSummary>>> = _groupNoticeSummaries

    /** Progress and completion timestamp for cross-group notice digest refresh. */
    val groupNoticeDigestRefresh: StateFlow<GroupNoticeDigestRefreshState> = _groupNoticeDigestRefresh.asStateFlow()
    val receivedGroupNotices: StateFlow<List<GroupNoticeMessage>> = _receivedGroupNotices

    /** Contents of in-world objects (Task Inventory) fetched via `RequestTaskInventory` -> `ReplyTaskInventory` Xfer. */
    val taskInventories: StateFlow<Map<UUID, List<TaskInventoryItem>>> = _taskInventories

    /** Typed load state (`Loading`, `Loaded`, `Failed`) for in-world object task inventory transfers, keyed by object UUID. */
    val taskInventoryStates: StateFlow<Map<UUID, TaskInventoryLoadState>> = _taskInventoryStates

    /** Runtime state (`ScriptRunningReply`, Low 244) keyed by `(objectId, itemId)`. */
    val scriptRunningStates: StateFlow<Map<Pair<UUID, UUID>, ScriptRunStatus>> = _scriptRunningStates
    val estateCovenant: StateFlow<EstateCovenantInfo?> = _estateCovenant

    /** Reactive estate access lists (`setaccess`, `setmanagers`, `setallowedgroups`, `setbanned`). */
    val estateAccess: StateFlow<EstateAccessState> = _estateAccess.asStateFlow()

    /** Reactive estate-level settings from incoming `estateupdateinfo` replies. */
    val estateSettings: StateFlow<EstateSettingsState> = _estateSettings.asStateFlow()

    /** Reactive region Telehub state from incoming `TelehubInfo` (`Low 10`) replies. */
    val telehubState: StateFlow<TelehubState> = _telehubState.asStateFlow()

    /** Reactive Pathfinding capability availability, navmesh status, linksets, terrain walkability, and characters. */
    val pathfindingState: StateFlow<PathfindingState> = _pathfindingState.asStateFlow()

    /** Accumulated estate Top Scripts / Top Colliders report from `LandStatReply` (`Low 422`). */
    val landStatReport: StateFlow<LandStatReportState> = _landStatReport.asStateFlow()

    /** Grid-advertised HTTP map tile server base URL from login (`map-server-url`), or null when none. */
    val mapServerUrl: StateFlow<String?> = _mapServerUrl

    /** True when the active session holds valid HTTPS OpenID web profile credentials for Profile Feed uploads. */
    val hasProfileFeedSupport: StateFlow<Boolean> = _hasProfileFeedSupport.asStateFlow()

    /** World map simulator metadata keyed by `(gridX, gridY)` from `MapBlockReply` and current region handshakes. */
    val mapBlocks: StateFlow<Map<Pair<Int, Int>, MapBlockInfo>> = _mapBlocks

    /**
     * Wall-clock time the held [mapBlocks] were last refreshed by a
     * `MapBlockReply`, or 0 when nothing has been fetched this
     * session. Destination health verdicts must decay to unknown
     * once this is stale; never fabricate freshness.
     */
    val mapBlocksFetchedAtMs: StateFlow<Long> = _mapBlocksFetchedAtMs

    /** True while a chunked `MapBlockRequest` batch is awaiting simulator replies. */
    val mapBlocksLoading: StateFlow<Boolean> = _mapBlocksLoading

    /**
     * World map region items from `MapItemReply` (Low 411), keyed by `regionHandle` -> `MapItemType` -> items.
     * Includes agent locations, telehubs, infohubs, events, popular places, and classifieds.
     */
    val mapItems: StateFlow<Map<Long, Map<Int, List<MapItemInfo>>>> = _mapItems

    /** Live friend map tracking state from `FindAgent` (Low 256), or null when no friend is tracked. */
    val trackedFriendLocation: StateFlow<TrackedFriendLocation?> = _trackedFriendLocation

    /** Bounded per-friend live location cache populated by `FindAgent` (Low 256) replies. */
    val friendLocations: StateFlow<Map<UUID, TrackedFriendLocation>> = _friendLocations.asStateFlow()

    /** Monotonic terrain version updated whenever `LayerData` heightmap patches arrive or reset. */
    val terrainVersion: StateFlow<Int> = _terrainVersion

    fun trimNavigationCaches(tier: MemoryTrimTier) = trimNavigationCachesImpl(tier)

    internal var logoutTimeoutMs: Long = logoutTimeoutMs

    /** The region's sky/water settings, or the built-in default until the region answers (W-6). */
    val environment: StateFlow<RegionEnvironment> = _environment

    /** The selected environment slot (REGION by default; LOCAL while a fixed sky is installed). */
    val environmentSelection: StateFlow<EnvironmentSelection> = _environmentSelection

    /** The settings asset the installed fixed sky came from, if any — the shell compares it against the known skies for the menu check-marks. */
    val fixedSkyAssetId: StateFlow<UUID?> = _fixedSkyAssetId

    /** Cached EEP Settings asset (`AssetType = 56`) fetcher backed by `ViewerAsset` (`?settings_id=<uuid>`). */
    val settingsAssets: SettingsAssetFetcher = SettingsAssetFetcher(
        http = http,
        scope = scope,
        capability = { _capabilities.value["ViewerAsset"]?.takeIf { it.isNotBlank() } },
        diskCache = assetDiskCache,
    )

    fun setFixedEnvironment(sky: Sky, water: Water, sourceAssetId: UUID? = null) = setFixedEnvironmentImpl(sky, water, sourceAssetId)
    fun clearFixedEnvironment() = clearFixedEnvironmentImpl()

    /** The simulator's time from the last SimulatorViewerTimeMessage, or null before the first one. */
    val viewerTime: StateFlow<ViewerTime?> = _viewerTime

    /** Live simulator and UDP circuit telemetry, throttled to at most 1 Hz to protect 3D frame pacing. */
    val simTelemetry: StateFlow<SimTelemetry> = _simTelemetry

    /** Sounds the simulator asks us to play; object sounds that arrive inside object updates are in [scene] instead. */
    val soundEvents: SharedFlow<app.linkpoint.core.audio.SoundEvent> = _soundEvents

    /** The media (stream, video or page) of the parcel we are on, or null when it has none. */
    val parcelMedia: StateFlow<ParcelMedia?> = _parcelMedia

    /** Play / pause / seek commands the simulator has sent for that media. */
    val mediaPlayback: StateFlow<MediaPlayback> = _mediaPlayback
    val capabilities: StateFlow<Map<String, String>> = _capabilities

    /**
     * `true` once the current region's capabilities have settled (either resolved and published
     * with pending group rejoins replayed, reused from existing caps, or skipped for a blank seed).
     * Resets to `false` on [connect], simulator transitions, and [teardown].
     */
    val capabilitiesSettled: StateFlow<Boolean> = _capabilitiesSettled

    /**
     * Group session IDs whose startup has completed on the current connection/region (via
     * `ChatSessionRequest` success, `ChatterBoxSessionStartReply` / `ChatterBoxSessionEventReply`,
     * or UDP `SESSION_GROUP_START` fallback). Cleared on disconnect, logout, and region teardown.
     */
    val readyGroupSessions: StateFlow<Set<UUID>> = _readyGroupSessions

    /** Returns `true` if [groupId] has completed session startup on the current circuit. */
    fun isGroupSessionReady(groupId: UUID): Boolean = groupId in _readyGroupSessions.value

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

    /** Per-grid capability URLs, SimulatorFeatures, server limits, and platform-separated feature flags. */
    val gridCapabilityProfile: StateFlow<GridCapabilityProfile> = _gridCapabilityProfile

    fun setActiveGrid(grid: Grid) = setActiveGridImpl(grid)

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

    /** Display label of the active multiagent voice call, or null when on spatial voice or idle. */
    val activeVoiceChannelLabel: StateFlow<String?> = _activeVoiceChannelLabel

    /** Active or recently joined multiagent call so the voice sheet can switch between call and Nearby Spatial. */
    val activeMultiagentCall: StateFlow<app.linkpoint.core.voice.ActiveVoiceCall?> = _activeMultiagentCall

    /** Pending incoming group or direct voice call invitation from `ChatterBoxInvitation`. */
    val incomingVoiceCall: StateFlow<app.linkpoint.core.voice.IncomingVoiceCall?>
        get() = voice.incomingCall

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

    /** The voice-processing settings (U-62): echo / AGC / noise-suppression level the engine applies. */
    val voiceProcessingSettings: StateFlow<app.linkpoint.core.voice.VoiceProcessingSettings> get() = _voiceProcessingSettings

    fun updateVoiceProcessingSettings(settings: app.linkpoint.core.voice.VoiceProcessingSettings) = updateVoiceProcessingSettingsImpl(settings)
    suspend fun startVoiceCallResult(
        sessionId: UUID,
        label: String,
        isGroupCall: Boolean = true,
        targetAgentId: UUID? = null,
    ): app.linkpoint.core.voice.VoiceActionResult = startVoiceCallResultImpl(sessionId, label, isGroupCall, targetAgentId)
    suspend fun startVoiceCall(
        sessionId: UUID,
        label: String,
        isGroupCall: Boolean = true,
        targetAgentId: UUID? = null,
    ): Boolean = startVoiceCallImpl(sessionId, label, isGroupCall, targetAgentId)
    suspend fun acceptVoiceCallResult(
        call: app.linkpoint.core.voice.IncomingVoiceCall? = voice.incomingCall.value,
    ): app.linkpoint.core.voice.VoiceActionResult = acceptVoiceCallResultImpl(call)

    /** Accept a pending incoming voice call invitation and join its multiagent WebRTC channel. */
    suspend fun acceptVoiceCall(
        call: app.linkpoint.core.voice.IncomingVoiceCall? = voice.incomingCall.value,
    ): Boolean = acceptVoiceCallResult(call).isSuccess

    suspend fun declineVoiceCallResult(
        call: app.linkpoint.core.voice.IncomingVoiceCall? = voice.incomingCall.value,
    ): app.linkpoint.core.voice.VoiceActionResult = declineVoiceCallResultImpl(call)

    suspend fun switchToSpatialVoiceResult(): app.linkpoint.core.voice.VoiceActionResult = switchToSpatialVoiceResultImpl()

    /** Switch to Nearby Spatial voice while keeping any active multiagent call available to switch back to. */
    suspend fun switchToSpatialVoice(): Boolean = switchToSpatialVoiceResult().isSuccess

    suspend fun switchToActiveCallResult(): app.linkpoint.core.voice.VoiceActionResult = switchToActiveCallResultImpl()

    /** Switch back to the active/recent multiagent call if one exists. */
    suspend fun switchToActiveCall(): Boolean = switchToActiveCallResult().isSuccess

    suspend fun leaveVoice() = leaveVoiceImpl()
    suspend fun leaveVoiceResult(): app.linkpoint.core.voice.VoiceActionResult = leaveVoiceResultImpl()
    fun voiceModerationContext(): app.linkpoint.core.voice.VoiceModeration.Context? = voiceModerationContextImpl()

    /** Whether the local resident is eligible to moderate nearby spatial voice right now. */
    fun isSpatialVoiceModerator(): Boolean = voiceModerationContext()?.let(app.linkpoint.core.voice.VoiceModeration::isNearbyChatModerator) == true

    /** Last ObjectMedia version fetched per object (full id); the viewer applies a response only when its version is strictly newer. */

    val waterPrims: StateFlow<Map<UUID, WaterPrimSettings>> = _waterPrims

    /** The playback impl for one media face, or null when that face has no media. */
    fun mediaImplFor(objectId: UUID, faceIndex: Int): MediaImplState? = mediaImpls[objectId to faceIndex]

    /** Snapshot of the playback impls, for the future decoder to poll. */
    fun mediaImplsSnapshot(): List<MediaImplState> = mediaImpls.values.toList()

    fun submitMediaFrame(objectId: UUID, faceIndex: Int, frame: MediaFrame): Boolean = submitMediaFrameImpl(objectId, faceIndex, frame)
    fun drainMediaFrames(): List<MediaFrameEvent> = drainMediaFramesImpl()
    fun markMediaTextureCreated(objectId: UUID, faceIndex: Int) = markMediaTextureCreatedImpl(objectId, faceIndex)

    /** Play / pause / stop / seek on one media face (the LLViewerMediaImpl controls, design §6). */
    fun playObjectMedia(objectId: UUID, faceIndex: Int) = updateMediaImpl(objectId, faceIndex, ObjectMediaPlayback::play)
    fun pauseObjectMedia(objectId: UUID, faceIndex: Int) = updateMediaImpl(objectId, faceIndex, ObjectMediaPlayback::pause)
    fun stopObjectMedia(objectId: UUID, faceIndex: Int) = updateMediaImpl(objectId, faceIndex, ObjectMediaPlayback::stop)
    fun seekObjectMedia(objectId: UUID, faceIndex: Int, time: Float) = seekObjectMediaImpl(objectId, faceIndex, time)
    fun focusObjectMedia(objectId: UUID, faceIndex: Int) = focusObjectMediaImpl(objectId, faceIndex)
    fun mediaActorRelationFor(
        obj: SimObject,
        fullId: UUID? = obj.fullId,
        assumeWornHudOwner: Boolean = false,
    ): Pair<Boolean, Boolean> = mediaActorRelationForImpl(obj, fullId, assumeWornHudOwner)
    fun clearObjectMediaFocus() = clearObjectMediaFocusImpl()
    fun navigateObjectMedia(objectId: UUID, faceIndex: Int, url: String, contentType: String? = null) = navigateObjectMediaImpl(objectId, faceIndex, url, contentType)
    fun onMediaLocationChanged(objectId: UUID, faceIndex: Int, newUrl: String, isOwner: Boolean, isGroupMember: Boolean): MediaNavigateResult = onMediaLocationChangedImpl(objectId, faceIndex, newUrl, isOwner, isGroupMember)

    /** The outcome of a plugin-reported navigation (design §6, Phase 5). */
    sealed interface MediaNavigateResult {
        data object Allowed : MediaNavigateResult
        data class BounceBack(val url: String) : MediaNavigateResult
        data object Failed : MediaNavigateResult
    }

    suspend fun updateObjectMedia(
        localId: Long,
        faceIndices: List<Int>,
        entry: MediaEntry?,
    ): Result<List<MediaEntry?>> = updateObjectMediaImpl(localId, faceIndices, entry)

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

    val localMeshes = app.linkpoint.core.scene.LocalMeshRegistry.forDeviceTier(
        deviceTier = deviceTier,
        maxTotalBytesCap = initialLocalMeshMaxTotalBytes,
    ) { restoreLocalMeshObjects(it) }

    /** Terrain heights of the current region, filled in as LayerData arrives. */
    val heightmap = Heightmap()

    /** True while [teardown] is actively resetting session state before transitioning to [ConnectionState.DISCONNECTED]. */
    val isTearingDown: Boolean get() = teardownDepth.get() > 0
    val sessionId: UUID get() = checkNotNull(sessionIdBacking) { "sessionId accessed while disconnected" }
    val currentSessionId: UUID? get() = sessionIdBacking

    internal val gestureHandler = ViewerSessionGestureHandler(this)
    internal val materialHandler = ViewerSessionMaterialHandler(this)
    internal val directorySearchHandler = ViewerSessionDirectorySearchHandler(this)

    /**
     * True while an involuntary teardown has preserved reconnect continuity state for full
     * auto-reconnect and the replacement session has not yet finished consuming or clearing it.
     */
    val reconnectSnapshotActive: StateFlow<Boolean> = _reconnectSnapshotActive

    /**
     * High-water marks and restored notice IDs published right before [connect] emits restored
     * reconnect snapshot flows, cleared on explicit logout, non-matching login, or teardown reset.
     */
    val reconnectRestoreWatermark: StateFlow<ReconnectRestoreWatermark> = _reconnectRestoreWatermark

    fun clearReconnectSnapshot() = clearReconnectSnapshotImpl()
    fun clearVoiceContinuity() = clearVoiceContinuityImpl()

    /**
     * Agent ID retained from the last established session while auto-reconnect continuity state
     * is active, or `null` once cleared on logout, kick, or reconnect exhaustion.
     */
    val retainedReconnectAgentId: UUID?
        get() = synchronized(reconnectSnapshotLock) { reconnectSnapshot?.agentId }

    val selfId: UUID? get() = agentIdBacking
    val selfName: String? get() = login?.fullName
    val currentCircuit: Circuit? get() = circuit

    /** Epoch second when the current session logged in, or null when disconnected. */
    val loginTimestampSec: Long? get() = loginTimestampSecBacking

    /** True when the most recent session disconnect was triggered by a simulator `KickUser` packet. */
    val lastDisconnectWasKick: Boolean get() = lastDisconnectWasKickBacking

    suspend fun connect(result: LoginResult, grid: Grid? = null, isAutoReconnect: Boolean = false) = connectImpl(result, grid, isAutoReconnect)

    fun startTeleportSession(
        destination: String,
        presentationMode: TeleportPresentationMode = TeleportPresentationMode.BANNER_REMOTE,
    ): TeleportSessionState = startTeleportSessionImpl(destination, presentationMode)
    fun updateTeleportProgress(
        phase: TeleportPhase,
        stepPercent: Int,
        statusText: String,
        regionName: String? = null,
        requireActive: Boolean = false,
    ) = updateTeleportProgressImpl(phase, stepPercent, statusText, regionName, requireActive)
    fun failTeleportSession(
        reason: String,
        attemptId: Long? = null,
        reasonCode: String? = null,
    ) = failTeleportSessionImpl(reason, attemptId, reasonCode)
    fun completeTeleportSession(regionName: String? = null) = completeTeleportSessionImpl(regionName)
    fun cancelTeleportAutoRetry() = cancelTeleportAutoRetryImpl()
    fun cancelTeleportSession() = cancelTeleportSessionImpl()
    fun retryTeleport() = retryTeleportImpl()

    /**
     * Rebinds the active root and child UDP [Circuit] sockets in place after a mobile network
     * handover (e.g. Wi-Fi <-> cellular) or transient signal drop without wiping [scene],
     * [heightmap], or [chat]. Re-sends `UseCircuitCode`, `AgentUpdate`, and `StartPingCheck`
     * across active circuits and restarts supervised region capabilities.
     */
    suspend fun rebindActiveTransport(): Boolean = rebindActiveTransportCircuit() != null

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

    /** Unknown GenericStreamingMessage methods seen so far, each recorded once. */
    val unknownStreamingMethodsSeen: Set<Int> get() = unknownStreamingMethods.toSet()

    fun setServerDmSyncEnabled(enabled: Boolean) = setServerDmSyncEnabledImpl(enabled)
    fun ensureServerDmThreadLoaded(residentId: UUID) = ensureServerDmThreadLoadedImpl(residentId)
    fun requestOlderServerDmPage(residentId: UUID) = requestOlderServerDmPageImpl(residentId)

    fun sendFriendRequest(toId: UUID, message: String = "Would you like to be my friend?") = sendFriendRequestImpl(toId, message)
    fun offerTeleport(toId: UUID, message: String = "Join me") = offerTeleportImpl(toId, message)
    fun requestTeleport(toId: UUID, message: String = "Could you send me a teleport?") = requestTeleportImpl(toId, message)
    fun removeFriend(friendId: UUID) = removeFriendImpl(friendId)
    fun grantFriendRights(friendId: UUID, rightsMask: Int) = grantFriendRightsImpl(friendId, rightsMask)
    fun findFriendOnMap(friendId: UUID) = findFriendOnMapImpl(friendId)

    /** Clear any active friend beacon / tracking state on the world map. */
    fun clearTrackedFriendLocation() {
        _trackedFriendLocation.value = null
    }

    fun requestFriendLocations(candidateIds: Collection<UUID>): Int = requestFriendLocationsImpl(candidateIds)

    fun setHomeHere(): Boolean = setHomeHereImpl()
    fun createLandmarkHere(
        customName: String? = null,
        customDescription: String? = null,
        addToFavorites: Boolean = false,
        targetFolderId: UUID? = null,
    ): UUID? = createLandmarkHereImpl(customName, customDescription, addToFavorites, targetFolderId)
    fun setDisplayNameFormat(format: DisplayNameFormat) = setDisplayNameFormatImpl(format)

    fun requestNames(wanted: List<UUID>) = requestNamesImpl(wanted)
    suspend fun setDisplayName(newDisplayName: String): SetDisplayNameResult = setDisplayNameImpl(newDisplayName)

    fun isLocalGroupModerator(groupId: UUID): Boolean = isLocalGroupModeratorImpl(groupId)

    suspend fun setGroupParticipantMute(
        groupId: UUID,
        targetAgentId: UUID,
        muteText: Boolean,
        muteVoice: Boolean,
    ): GroupModerationResult = setGroupParticipantMuteImpl(groupId, targetAgentId, muteText, muteVoice)
    suspend fun acceptIncomingVoiceCall(callId: String? = null): Boolean = acceptIncomingVoiceCallImpl(callId)
    fun rejectIncomingVoiceCall(callId: String? = null): Boolean = rejectIncomingVoiceCallImpl(callId)
    // ---- actions ---------------------------------------------------------------------------------

    fun sendChat(text: String, chatType: Int = 1, channel: Int = 0) = sendChatImpl(text, chatType, channel)
    fun setLocalChatTyping(typing: Boolean) = setLocalChatTypingImpl(typing)
    // ---- Gestures (Fetch, Activate, Deactivate, Execute) ---------------------------------------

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

    // ---- Land / Parcel Management & Terraform --------------------------------------------------

    fun canManageParcel(parcel: ParcelInfo? = _parcel.value): Boolean = canManageParcelImpl(parcel)

    /**
     * Returns true when the current agent is allowed to terraform [parcel] in [region].
     * Blocks edits when [RegionInfo.blockTerraform] is true and permits edits when
     * [canManageParcel] or [ParcelFlags.ALLOW_TERRAFORM] is true.
     */
    fun canTerraformCurrentParcel(
        parcel: ParcelInfo? = _parcel.value,
        region: RegionInfo? = _region.value,
    ): Boolean = canTerraformCurrentParcelImpl(parcel, region)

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
    ): Boolean = canModerateParcelAvatarsImpl(parcel, region)

    fun canSetParcelSale(parcel: ParcelInfo? = _parcel.value): Boolean = canSetParcelSaleImpl(parcel)
    fun canReleaseParcel(parcel: ParcelInfo? = _parcel.value): Boolean = canReleaseParcelImpl(parcel)
    fun canDivideOrJoinParcel(parcel: ParcelInfo? = _parcel.value): Boolean = canDivideOrJoinParcelImpl(parcel)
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
    ): Boolean = updateParcelPropertiesInternal(
        name = name,
        description = description,
        musicUrl = musicUrl,
        mediaUrl = mediaUrl,
        parcelFlags = parcelFlags,
        salePrice = salePrice,
        passPrice = passPrice,
        passHours = passHours,
        updateFlags = updateFlags,
        userLocation = userLocation,
        userLookAt = userLookAt,
        landingType = landingType,
        authBuyerId = authBuyerId,
        obscureMusic = obscureMusic,
        obscureMedia = obscureMedia,
        mediaId = mediaId,
        mediaAutoScale = mediaAutoScale,
        mediaType = mediaType,
        mediaDescription = mediaDescription,
        mediaWidth = mediaWidth,
        mediaHeight = mediaHeight,
        mediaLoop = mediaLoop,
        category = category,
        snapshotId = snapshotId,
        seeAvatars = seeAvatars,
    )

    fun setParcelForSale(forSale: Boolean, salePrice: Int, authBuyerId: UUID? = null): Boolean = setParcelForSaleImpl(forSale, salePrice, authBuyerId)
    fun requestParcelAccessLists() = requestParcelAccessListsImpl()
    fun updateParcelAccessList(isBanList: Boolean, entries: List<ParcelAccessEntry>): Boolean = updateParcelAccessListImpl(isBanList, entries)
    fun requestParcelExperienceLists() = requestParcelExperienceListsImpl()
    fun updateParcelExperienceList(blocked: Boolean, experienceIds: List<UUID>): Boolean = updateParcelExperienceListImpl(blocked, experienceIds)
    fun returnParcelObjects(returnType: Long, ownerIds: List<UUID> = emptyList()): Boolean = returnParcelObjectsImpl(returnType, ownerIds)
    fun requestParcelObjectOwners() = requestParcelObjectOwnersImpl()
    fun requestParcelDwell() = requestParcelDwellImpl()
    fun setParcelAutoReturn(minutes: Int): Boolean = setParcelAutoReturnImpl(minutes)

    /** Unit forward look direction derived from the avatar's current body yaw. */
    fun currentAvatarLookAt(): Vec3 = Vec3(kotlin.math.cos(bodyYaw), kotlin.math.sin(bodyYaw), 0f)

    fun terraformLand(
        action: TerraformAction,
        brushSize: Int = 1,
        seconds: Float = 0.25f,
        radiusMeters: Float = 4f,
        target: Vec3? = null,
        height: Float? = null,
    ): Boolean = terraformLandImpl(
        action = action,
        brushSize = brushSize,
        seconds = seconds,
        radiusMeters = radiusMeters,
        target = target,
        height = height,
    )

    /** Request the simulator to undo the agent's last terrain brush stroke (`UndoLand`, Low 77). */
    fun undoTerraform() = undoTerraformImpl()
    // ---- Inventory Folder & Item Management ----------------------------------------------------

    fun setUserProtectedFolderIds(ids: Set<UUID>) = setUserProtectedFolderIdsImpl(ids)
    fun activeWornItemIds(inv: InventoryState = _inventory.value): Set<UUID> = activeWornItemIdsImpl(inv)
    fun trashFolderId(): UUID? = _inventory.value.trashFolderId()

    /** Resolve the `Favorites` system folder (`typeDefault == 23`), if present in inventory. */
    fun favoritesFolderId(inv: InventoryState = _inventory.value): UUID? = inv.personalSystemFolderId(FT_FAVORITES)

    /** Resolve the `Landmarks` system folder (`typeDefault == 3`), if present in inventory. */
    fun landmarksFolderId(inv: InventoryState = _inventory.value): UUID? = inv.personalSystemFolderId(FT_LANDMARK)

    /** Resolve the effective landmark asset UUID for [item], following `AT_LINK` targets when loaded. */
    fun resolveLandmarkAssetId(item: InventoryItem): UUID? = _inventory.value.resolveLandmarkItem(item).assetId ?: item.assetId

    suspend fun ensurePlacesFoldersLoaded() = ensurePlacesFoldersLoadedImpl()
    fun loadPlacesFolders() = loadPlacesFoldersImpl()
    suspend fun ensureLandmarkSubfolderLoaded(folderId: UUID): Boolean = ensureLandmarkSubfolderLoadedImpl(folderId)
    fun loadLandmarkSubfolder(folderId: UUID) = loadLandmarkSubfolderImpl(folderId)
    suspend fun pinLandmarkToFavoritesAsync(itemId: UUID): UUID? = pinLandmarkToFavoritesAsyncImpl(itemId)
    fun pinLandmarkToFavorites(itemId: UUID) = pinLandmarkToFavoritesImpl(itemId)
    suspend fun unpinLandmarkFromFavoritesAsync(itemId: UUID): Boolean = unpinLandmarkFromFavoritesAsyncImpl(itemId)
    fun unpinLandmarkFromFavorites(itemId: UUID) = unpinLandmarkFromFavoritesImpl(itemId)
    suspend fun ensureFavoriteWearablesLoadedAsync(): UUID? = ensureFavoriteWearablesLoadedAsyncImpl()
    suspend fun addFavoriteWearableAsync(itemId: UUID, subfolderId: UUID? = null): UUID = addFavoriteWearableAsyncImpl(itemId, subfolderId)
    suspend fun removeFavoriteWearableAsync(itemIdOrLinkId: UUID): Boolean = removeFavoriteWearableAsyncImpl(itemIdOrLinkId)
    suspend fun createFavoriteWearablesSubfolderAsync(name: String): UUID = createFavoriteWearablesSubfolderAsyncImpl(name)
    fun defaultFolderForAssetType(assetType: Int): UUID = defaultFolderForAssetTypeImpl(assetType)

    suspend fun createInventoryFolderAsync(parentId: UUID, name: String, folderType: Int = -1): UUID = createInventoryFolderAsyncImpl(parentId, name, folderType)
    fun createInventoryFolder(parentId: UUID, name: String): UUID = createInventoryFolderImpl(parentId, name)
    suspend fun renameInventoryFolderAsync(folderId: UUID, newName: String) = renameInventoryFolderAsyncImpl(folderId, newName)
    fun renameInventoryFolder(folderId: UUID, newName: String) = renameInventoryFolderImpl(folderId, newName)

    /** True when the current grid exposes AISv3 (`InventoryAPIv3`) and category thumbnail PATCHes are enabled. */
    val isAisThumbnailSupported: Boolean
        get() {
            val aisUrl = _capabilities.value["InventoryAPIv3"]?.takeIf { it.isNotBlank() }
            return aisUrl != null && inventoryRepository().isCategoryThumbnailSupported
        }

    suspend fun updateInventoryFolderThumbnailAsync(
        folderId: UUID,
        thumbnailId: UUID?,
    ): Boolean = updateInventoryFolderThumbnailAsyncImpl(folderId, thumbnailId)
    suspend fun updateInventoryItemThumbnailAsync(
        itemId: UUID,
        thumbnailId: UUID?,
    ): Boolean = updateInventoryItemThumbnailAsyncImpl(itemId, thumbnailId)
    suspend fun moveInventoryFolderAsync(folderId: UUID, newParentId: UUID) {
        val _ = moveInventoryFolderInternal(folderId, newParentId, allowTrash = false)
    }

    fun moveInventoryFolder(folderId: UUID, newParentId: UUID) = moveInventoryFolderImpl(folderId, newParentId)
    suspend fun trashInventoryFolderAsync(folderId: UUID) = trashInventoryFolderAsyncImpl(folderId)
    suspend fun removeInventoryFolderAsync(folderId: UUID) {
        val _ = removeInventoryFolderInternal(folderId, reconcileCofLinks = true)
    }

    fun removeInventoryFolder(folderId: UUID) = removeInventoryFolderImpl(folderId)
    suspend fun renameInventoryItemAsync(itemId: UUID, newName: String) = renameInventoryItemAsyncImpl(itemId, newName)
    fun renameInventoryItem(itemId: UUID, newName: String) = renameInventoryItemImpl(itemId, newName)
    suspend fun updateInventoryItemPropertiesAsync(
        itemId: UUID,
        update: InventoryItemPropertiesUpdate,
    ): InventoryItem = updateInventoryItemPropertiesAsyncImpl(itemId, update)
    fun shareInventoryItem(itemId: UUID, recipientId: UUID, recipientName: String = ""): UUID = shareInventoryItemImpl(itemId, recipientId, recipientName)
    fun shareInventoryFolder(folderId: UUID, recipientId: UUID, recipientName: String = ""): UUID = shareInventoryFolderImpl(folderId, recipientId, recipientName)
    suspend fun shareInventoryFolderAsync(
        folderId: UUID,
        recipientId: UUID,
        recipientName: String = "",
    ): UUID = shareInventoryFolderAsyncImpl(folderId, recipientId, recipientName)
    suspend fun moveInventoryItemAsync(itemId: UUID, newFolderId: UUID, newName: String = "") {
        moveInventoryItemInternal(itemId, newFolderId, newName, allowTrash = false)
    }

    fun moveInventoryItem(itemId: UUID, newFolderId: UUID, newName: String = "") = moveInventoryItemImpl(itemId, newFolderId, newName)
    suspend fun copyInventoryItemAsync(itemId: UUID, targetFolderId: UUID, newName: String = ""): UUID = copyInventoryItemAsyncImpl(itemId, targetFolderId, newName)
    fun copyInventoryItem(itemId: UUID, targetFolderId: UUID, newName: String = "") = copyInventoryItemImpl(itemId, targetFolderId, newName)

    @JvmName("copyInventoryItemIdsBatchAsync")
    suspend fun copyInventoryItemsBatchAsync(
        itemIds: List<UUID>,
        targetFolderId: UUID,
    ): InventoryCopyBatchResult = copyInventoryItemsBatchAsyncImpl(itemIds, targetFolderId)
    suspend fun copyInventoryItemsBatchAsync(
        requests: List<InventoryCopyBatchRequest>,
        targetFolderId: UUID,
    ): InventoryCopyBatchResult = copyInventoryItemsBatchAsyncImpl(requests, targetFolderId)
    suspend fun prefetchUnresolvedCurrentOutfitLinksAsync(): Int = prefetchUnresolvedCurrentOutfitLinksAsyncImpl()
    suspend fun remediateCurrentOutfitForHypergridAsync(
        targetGridHost: String,
    ): HypergridSuitcaseRemediationResult = remediateCurrentOutfitForHypergridAsyncImpl(targetGridHost)
    suspend fun trashInventoryItemAsync(itemId: UUID) = trashInventoryItemAsyncImpl(itemId)
    suspend fun replaceInventoryLinksAsync(
        links: List<InventoryItem>,
        replacementTarget: InventoryItem,
        onProgress: (LinkBulkProgress) -> Unit = {},
    ): LinkBulkOperationResult = replaceInventoryLinksAsyncImpl(links, replacementTarget, onProgress)
    suspend fun deleteInventoryLinksAsync(
        links: List<InventoryItem>,
        onProgress: (LinkBulkProgress) -> Unit = {},
    ): LinkBulkOperationResult = deleteInventoryLinksAsyncImpl(links, onProgress)
    suspend fun createInventoryLinkAsync(
        itemId: UUID,
        targetFolderId: UUID,
        name: String = "",
    ): UUID = createInventoryLinkAsyncImpl(itemId, targetFolderId, name)
    suspend fun createInventoryLinkWithMetadataAsync(
        targetId: UUID,
        targetFolderId: UUID,
        invType: Int,
        name: String,
        description: String = "",
        assetType: Int = InventoryLinkScanner.ASSET_LINK,
    ): UUID = createInventoryLinkWithMetadataAsyncImpl(targetId, targetFolderId, invType, name, description, assetType)
    suspend fun createInventoryLinksBatchAsync(
        requests: List<InventoryLinkBatchRequest>,
        targetFolderId: UUID,
    ): InventoryLinkBatchResult = createInventoryLinksBatchAsyncImpl(requests, targetFolderId)
    suspend fun restoreFromTrashAsync(itemId: UUID): UUID = restoreFromTrashAsyncImpl(itemId)
    suspend fun restoreFolderFromTrashAsync(folderId: UUID): UUID = restoreFolderFromTrashAsyncImpl(folderId)
    suspend fun removeInventoryItemAsync(itemId: UUID) = removeInventoryItemAsyncImpl(itemId)
    fun removeInventoryItem(itemId: UUID) = removeInventoryItemImpl(itemId)
    suspend fun moveInventoryTargetsBulkAsync(
        folderIds: List<UUID>,
        itemIds: List<UUID>,
        destinationFolderId: UUID,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): BulkInventoryResult = moveInventoryTargetsBulkAsyncImpl(folderIds, itemIds, destinationFolderId, onProgress)
    suspend fun trashInventoryTargetsBulkAsync(
        folderIds: List<UUID>,
        itemIds: List<UUID>,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): BulkInventoryResult = trashInventoryTargetsBulkAsyncImpl(folderIds, itemIds, onProgress)
    suspend fun wearOrAddItemsBulkAsync(
        items: List<InventoryItem>,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): BulkInventoryResult = wearOrAddItemsBulkAsyncImpl(items, onProgress)
    suspend fun detachItemsBulkAsync(
        items: List<InventoryItem>,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): BulkInventoryResult = detachItemsBulkAsyncImpl(items, onProgress)
    suspend fun shareInventoryTargetsBulkAsync(
        folderIds: List<UUID>,
        itemIds: List<UUID>,
        recipientId: UUID,
        recipientName: String = "",
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): BulkInventoryResult = shareInventoryTargetsBulkAsyncImpl(folderIds, itemIds, recipientId, recipientName, onProgress)
    suspend fun restoreInventoryTargetsBulkAsync(
        folderIds: List<UUID>,
        itemIds: List<UUID>,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): BulkInventoryResult = restoreInventoryTargetsBulkAsyncImpl(folderIds, itemIds, onProgress)
    suspend fun deleteInventoryTargetsPermanentlyBulkAsync(
        folderIds: List<UUID>,
        itemIds: List<UUID>,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): BulkInventoryResult = deleteInventoryTargetsPermanentlyBulkAsyncImpl(folderIds, itemIds, onProgress)
    suspend fun updateInventoryPermissionsBulkAsync(
        itemIds: List<UUID>,
        nextOwnerMask: Long? = null,
        groupMask: Long? = null,
        everyoneMask: Long? = null,
        groupEditableBits: Long = InventoryPermissions.PERM_CMT,
        everyoneEditableBits: Long = InventoryPermissions.PERM_CMT,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
        onItemUpdated: (UUID) -> Unit = {},
    ): BulkInventoryResult = updateInventoryPermissionsBulkAsyncImpl(itemIds, nextOwnerMask, groupMask, everyoneMask, groupEditableBits, everyoneEditableBits, onProgress, onItemUpdated)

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

    fun purgeInventoryFolder(folderId: UUID) = purgeInventoryFolderImpl(folderId)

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

    suspend fun fetchNotecard(item: InventoryItem): ParsedNotecard = fetchNotecardImpl(item)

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
    ): UUID = copyInventoryFromNotecardAsyncImpl(notecardItemId, embeddedItem, targetFolderId, objectId, deliveryTimeoutMs)
    suspend fun saveNotecardText(
        item: InventoryItem,
        plainText: String,
        embeddedItemsBlock: ByteArray? = null,
        preserveExistingEmbeddedItems: Boolean = true,
        embeddedItems: List<InventoryItem>? = null,
    ): UUID? = saveNotecardTextImpl(item, plainText, embeddedItemsBlock, preserveExistingEmbeddedItems, embeddedItems)
    suspend fun createNotecardAsync(
        folderId: UUID,
        name: String,
        bodyText: String = "",
        description: String = "",
        embeddedItemsBlock: ByteArray? = null,
        embeddedItems: List<InventoryItem>? = null,
    ): InventoryItem = createNotecardAsyncImpl(folderId, name, bodyText, description, embeddedItemsBlock, embeddedItems)
    suspend fun createScriptAsync(
        folderId: UUID,
        name: String = "New Script",
        description: String = "",
    ): InventoryItem = createScriptAsyncImpl(folderId, name, description)
    suspend fun createWearableAsync(
        wearableType: WearableType,
        folderId: UUID? = null,
        name: String = "New ${wearableType.label}",
        description: String = "",
    ): InventoryItem = createWearableAsyncImpl(wearableType, folderId, name, description)
    fun teleportToLandmark(assetId: UUID, name: String = "Landmark") = teleportToLandmarkImpl(assetId, name)

    suspend fun awaitWearablesSynced(timeoutMs: Long = DEFAULT_WEARABLES_SYNC_TIMEOUT_MS): Boolean = awaitWearablesSyncedImpl(timeoutMs)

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

    fun queryRlvaSitReach(
        targetId: UUID?,
        rlvaEnabled: Boolean = rlva.enabled,
    ): RlvaSitReach = queryRlvaSitReachImpl(targetId, rlvaEnabled)
    fun sitOn(targetId: UUID, offset: Vec3 = Vec3.ZERO): Boolean = sitOnImpl(targetId, offset)

    /** Request to sit on the ground. Respects RLVa `@sit=n`, `@sitground=n`, and `@unsit=n` while seated. */
    fun sitOnGround(): Boolean = sitOnGroundInternal(rlvaForced = false)

    fun standUp(): Boolean = standUpImpl()
    suspend fun requestObjectPayPrice(
        objectId: UUID,
        knownOwnerId: UUID? = null,
        timeoutMs: Long = 4_000,
    ): ObjectPayPrice? = requestObjectPayPriceImpl(objectId, knownOwnerId, timeoutMs)
    fun ensureNamesRequested(ids: List<UUID>) = ensureNamesRequestedImpl(ids)
    fun knownObjectOwnerName(objectId: UUID, fallbackOwnerId: UUID? = null): String? = knownObjectOwnerNameImpl(objectId, fallbackOwnerId)
    fun submitConfirmedPayment(
        targetId: UUID,
        targetName: String,
        amount: Int,
        isResident: Boolean,
        ownerName: String? = null,
        description: String = "",
        usingCustomInput: Boolean = false,
    ): PaymentSubmissionResult = submitConfirmedPaymentImpl(targetId, targetName, amount, isResident, ownerName, description, usingCustomInput)
    fun payObject(targetId: UUID, amount: Int, isResident: Boolean = false, description: String = "") = payObjectImpl(targetId, amount, isResident, description)
    fun deleteObject(localId: Long) = deleteObjectImpl(localId)
    fun takeObject(localId: Long) = takeObjectImpl(localId)

    /** Requests a non-destructive take only for the exact in-world box still bound to this session/region. */
    fun takeObjectIfCurrent(
        localId: Long,
        expectedFullId: UUID,
        expectedAgentId: UUID,
        expectedSessionId: UUID,
        expectedRegionHandle: Long,
    ): Boolean = takeObjectIfCurrentImpl(localId, expectedFullId, expectedAgentId, expectedSessionId, expectedRegionHandle)
    fun takeCopyObject(localId: Long) = takeCopyObjectImpl(localId)
    fun returnObject(localId: Long) = returnObjectImpl(localId)
    fun trashObject(localId: Long) = trashObjectImpl(localId)
    fun editObjectTransform(localId: Long, position: Vec3? = null, rotationXyz: Vec3? = null, scale: Vec3? = null) = editObjectTransformImpl(localId, position, rotationXyz, scale)
    fun editObjectTransformsBatch(updates: List<Messages.ObjectTransformUpdate>) = editObjectTransformsBatchImpl(updates)
    fun inspectObject(localId: Long) = inspectObjectImpl(localId)
    fun deselectObject(localId: Long) = deselectObjectImpl(localId)
    fun receivedItemsOrObjectsFolderId(): UUID = receivedItemsOrObjectsFolderIdImpl()
    suspend fun buyObjectAsync(
        localId: Long,
        saleType: Int,
        salePrice: Int,
        objectName: String = "",
        objectId: UUID? = null,
    ): BuyObjectResult = buyObjectAsyncImpl(localId, saleType, salePrice, objectName, objectId)
    fun renameObject(localId: Long, name: String, description: String) = renameObjectImpl(localId, name, description)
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

    suspend fun renameInventoryFolderResult(folderId: UUID, newName: String): OutfitActionResult = renameInventoryFolderResultImpl(folderId, newName)
    suspend fun deleteInventoryFolderResult(folderId: UUID): OutfitActionResult = deleteInventoryFolderResultImpl(folderId)
    suspend fun removeOutfitItemLinkResult(
        itemId: UUID,
        folderId: UUID? = null,
    ): OutfitActionResult = removeOutfitItemLinkResultImpl(itemId, folderId)

    /**
     * Resolve the [WearableType] slot (`flags & 0xFF`) for a clothing (`assetType == 5`),
     * body-part (`assetType == 13`), or `AT_LINK` wearable item. Returns null for objects/meshes
     * or other non-wearables.
     * Guards against uninitialized `flags == 0` on clothing items so clothing never overwrites `SHAPE`.
     */
    fun resolveWearableType(item: InventoryItem): WearableType? = resolveWearableSlot(item, _inventory.value)

    fun resolveWearableSlot(item: InventoryItem, state: InventoryState = _inventory.value): WearableType? = resolveWearableSlotImpl(item, state)
    fun isWearableItem(item: InventoryItem, state: InventoryState = _inventory.value): Boolean = isWearableItemImpl(item, state)
    fun isBodyPartItem(item: InventoryItem, state: InventoryState = _inventory.value): Boolean = isBodyPartItemImpl(item, state)
    fun requestAgentWearables() = requestAgentWearablesImpl()

    fun clearAppearanceSyncStatus() = clearAppearanceSyncStatusImpl()

    fun launchAppearanceSave(
        context: kotlin.coroutines.CoroutineContext = kotlin.coroutines.EmptyCoroutineContext,
        block: suspend () -> Unit,
    ): Job = launchAppearanceSaveImpl(context, block)
    fun syncAppearanceToGrid(forcedRebakeIndices: Set<Int> = emptySet()) = syncAppearanceToGridImpl(forcedRebakeIndices)

    /**
     * Resolve the canonical lowercase RLVa attachment point name (e.g. `"neck"`, `"chest"`,
     * `"right hand"`, `"hud center"`) for an attached inventory [itemId] (or COF link), using
     * live simulator `SimObject` state with fallback to points recorded by [attachInventoryItem].
     */
    fun resolveAttachmentPointName(itemId: UUID): String? = resolveAttachmentPointId(itemId)?.let(WornAttachmentTracker::canonicalNameForPointId)

    fun resolveAttachmentPointId(itemId: UUID): Int? = resolveAttachmentPointIdImpl(itemId)

    /**
     * Read-only RLVa check for whether detaching (or moving off its current point) an attachment
     * identified by [itemId] / [targetId] is blocked, returning the typed [SessionNoticeReason]
     * or `null` if permitted. Performs no network round-trips.
     */
    fun queryRlvaDetachBlockReason(
        itemId: UUID,
        targetId: UUID = itemId,
        rawPointName: String = "",
    ): SessionNoticeReason? = queryRlvaDetachBlockReasonInternal(itemId, targetId, rawPointName)

    /**
     * Read-only RLVa check for whether detaching (or moving off its current point) an inventory
     * attachment [item] is blocked, returning the typed [SessionNoticeReason] or `null` if
     * permitted. Performs no network round-trips.
     */
    fun queryRlvaDetachBlockReason(
        item: InventoryItem,
        rawPointName: String = "",
    ): SessionNoticeReason? = queryRlvaDetachBlockReasonInternal(item, rawPointName)

    /**
     * Read-only RLVa check for whether attaching (or replacing when [add] is `false`) inventory
     * [item] at [attachmentPt] is blocked, returning the typed [SessionNoticeReason] or `null`
     * if permitted. Performs no network round-trips.
     */
    fun queryRlvaAttachInventoryItemBlockReason(
        item: InventoryItem,
        attachmentPt: Int = 0,
        add: Boolean = true,
    ): SessionNoticeReason? = queryRlvaAttachInventoryItemBlockReasonInternal(item, attachmentPt, add)

    fun wearItemResult(item: InventoryItem, replace: Boolean = false): OutfitActionResult = wearItemResultImpl(item, replace)

    /**
     * Equip a clothing (`assetType == 5`) or body-part (`assetType == 13`) wearable via
     * `AgentWearablesUpdate` + `AgentIsNowWearing`, sync its Current Outfit Folder link, and push
     * `AgentSetAppearance`. Objects/meshes (`assetType == 6 || 49`) are routed to [attachInventoryItem].
     *
     * Single-layer slots (`isBodyPart` or `PHYSICS`) are always replaced. Stackable clothing and
     * Bakes on Mesh slots append when [replace] is `false` and replace the slot when [replace] is `true`.
     */
    fun wearItem(item: InventoryItem, replace: Boolean = false): Boolean = wearItemResult(item, replace).isSuccess

    fun takeOffWearableResult(wearableType: WearableType): OutfitActionResult = takeOffWearableResultImpl(wearableType)

    /**
     * Remove all worn clothing wearables from [wearableType], updating `AgentWearablesUpdate`,
     * `AgentIsNowWearing`, COF links, and `AgentSetAppearance`.
     * Refuses to remove mandatory base body parts (`SHAPE`, `SKIN`, `HAIR`, `EYES`) or RLVa-locked layers.
     */
    fun takeOffWearable(wearableType: WearableType): Boolean = takeOffWearableResult(wearableType).isSuccess

    fun takeOffWearableItemResult(itemId: UUID): OutfitActionResult = takeOffWearableItemResultImpl(itemId)

    fun moveWearableLayerResult(itemId: UUID, delta: Int): OutfitActionResult = moveWearableLayerResultImpl(itemId, delta)

    /**
     * Reorder a stacked wearable layer identified by [itemId] within its [WearableType] slot by [delta]
     * (negative moves toward skin/base, positive moves toward outer/top).
     */
    fun moveWearableLayer(itemId: UUID, delta: Int): Boolean = moveWearableLayerResult(itemId, delta).isSuccess

    fun takeOffOrDetachItemResult(item: InventoryItem): OutfitActionResult = takeOffOrDetachItemResultImpl(item)
    suspend fun takeOffWearableItemAsync(itemId: UUID): Boolean = takeOffWearableItemAsyncImpl(itemId)

    /**
     * Take off a wearable (`AgentWearablesUpdate` + `AgentIsNowWearing`) or detach an object/mesh
     * attachment (`DetachAttachmentIntoInv`) for [item], unwrapping `AT_LINK` items cleanly.
     * Refuses to remove mandatory base body parts without a replacement.
     */
    fun takeOffOrDetachItem(item: InventoryItem): Boolean = takeOffOrDetachItemResult(item).isSuccess

    fun removeAllClothesResult(): OutfitActionResult = removeAllClothesResultImpl()
    suspend fun wearOutfitFolderResult(
        folderId: UUID,
        replace: Boolean = true,
        includeGestures: Boolean = true,
    ): OutfitActionResult = wearOutfitFolderResultImpl(folderId, replace, includeGestures)

    /**
     * Wear an outfit folder (fetching contents if needed): equips clothing & body parts via
     * `AgentWearablesUpdate` + `AgentIsNowWearing`, rezzes object/mesh attachments via
     * `RezSingleAttachmentFromInv`, syncs `FT_CURRENT_OUTFIT` links, and pushes `AgentSetAppearance`.
     */
    suspend fun wearOutfitFolder(folderId: UUID, replace: Boolean = true): Boolean = wearOutfitFolderResult(folderId, replace).isSuccess

    fun captureTryOnSnapshot(
        complexityReport: app.linkpoint.core.scene.AvatarComplexityReport? = null,
    ): TryOnOutfitSnapshot = captureTryOnSnapshotImpl(complexityReport)
    fun computeTryOnDiff(
        baseline: TryOnOutfitSnapshot,
        complexityReport: app.linkpoint.core.scene.AvatarComplexityReport? = null,
    ): TryOnOutfitDiff = computeTryOnDiffImpl(baseline, complexityReport)
    suspend fun validateTryOnAttachmentRestoreResult(
        itemId: UUID,
        pointId: Int = 0,
    ): OutfitActionResult = validateTryOnAttachmentRestoreResultImpl(itemId, pointId)
    suspend fun restoreTryOnAttachmentItemResult(
        itemId: UUID,
        pointId: Int = 0,
    ): OutfitActionResult = restoreTryOnAttachmentItemResultImpl(itemId, pointId)
    suspend fun restoreTryOnWearableItemResult(
        itemId: UUID,
        slot: WearableType,
    ): OutfitActionResult = restoreTryOnWearableItemResultImpl(itemId, slot)
    suspend fun restoreTryOnWearableSlotOrderResult(
        snapshot: TryOnOutfitSnapshot,
        slot: WearableType,
    ): OutfitActionResult = restoreTryOnWearableSlotOrderResultImpl(snapshot, slot)
    fun checkCrowdDietDetachRlva(
        itemId: UUID?,
        localId: Long? = null,
        pointId: Int = 0,
    ): String? = checkCrowdDietDetachRlvaImpl(itemId, localId, pointId)
    suspend fun shedAttachmentsForCrowdDietResult(
        targets: List<CrowdDietDetachTarget>,
    ): CrowdDietDetachBatchResult = shedAttachmentsForCrowdDietResultImpl(targets)
    suspend fun revertToTryOnSnapshotResult(
        snapshot: TryOnOutfitSnapshot,
        onlyRestoreAttachmentIds: Set<UUID>? = null,
    ): TryOnRevertResult = revertToTryOnSnapshotResultImpl(snapshot, onlyRestoreAttachmentIds)
    suspend fun removeOutfitFolderResult(folderId: UUID): OutfitActionResult = removeOutfitFolderResultImpl(folderId)

    /**
     * Convenience wrapper for [removeOutfitFolderResult] returning `true` when at least one item
     * from [folderId] was removed.
     */
    suspend fun removeOutfitFolder(folderId: UUID): Boolean = removeOutfitFolderResult(folderId).isSuccess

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
    internal val agentLanguageCoordinator = ViewerSessionAgentLanguageCoordinator(this)
    internal val agentLanguageJob: Job? get() = agentLanguageCoordinator.activeJob
    internal val uploadScopeTracker = ViewerSessionAssetUploadScope(this)

    /** Wearable layers (`(WearableType, itemId?)`) currently holding unsaved local edits in the Appearance Editor. */
    val dirtyAppearanceLayers: StateFlow<Set<Pair<WearableType, UUID?>>> = _dirtyAppearanceLayers.asStateFlow()

    /** Wearable slots currently holding unsaved local edits in the Appearance Editor. */
    val dirtyAppearanceSlots: StateFlow<Set<WearableType>> = _dirtyAppearanceSlots.asStateFlow()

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

    /**
     * Monotonically incremented whenever a full outfit replacement or session lifecycle reset
     * invalidates all local unsaved appearance drafts.
     */
    val appearanceDraftResetRevision: StateFlow<Long> = _appearanceDraftResetRevision

    /**
     * Emits affected wearable slots (and removed item IDs for partially-modified stackable slots)
     * whenever a slot-scoped wear, take-off, or partial outfit change invalidates those slots.
     */
    val appearanceDraftSlotInvalidations: SharedFlow<AppearanceSlotInvalidation> =
        _appearanceDraftSlotInvalidations.asSharedFlow()

    fun setDirtyAppearanceLayers(layers: Set<Pair<WearableType, UUID?>>) = setDirtyAppearanceLayersImpl(layers)

    /** Synchronize the active dirty wearable slots from the Appearance Editor draft controller. */
    fun setDirtyAppearanceSlots(slots: Set<WearableType>) {
        setDirtyAppearanceLayers(slots.mapTo(LinkedHashSet()) { it to null })
    }

    fun setAppearanceEditingDirty(dirty: Boolean) = setAppearanceEditingDirtyImpl(dirty)
    fun wornShapeInventoryItem(state: InventoryState = _inventory.value): InventoryItem? = wornShapeInventoryItemImpl(state)
    fun canModifyWornShape(state: InventoryState = _inventory.value): Boolean = canModifyWornShapeImpl(state)

    suspend fun saveAndSyncShape(
        visualParams: ByteArray,
        saveAsNew: Boolean = false,
        newShapeName: String? = null,
    ): Boolean = saveAndSyncShapeImpl(visualParams, saveAsNew, newShapeName)
    fun syncAvatarAppearance(visualParams: ByteArray) = syncAvatarAppearanceImpl(visualParams)

    /** Currently worn `WearableType.SHAPE` inventory item, or null if no shape is worn or loaded. */
    fun wornShapeItem(): InventoryItem? = findLoadedWornItem(WearableType.SHAPE)

    fun canModifyWornShape(): Boolean = canModifyWornShapeImpl()
    suspend fun fetchWornShapeAsset(): LLWearable? = fetchWornShapeAssetImpl()
    suspend fun saveWornShapeAs(
        name: String,
        visualParams: ByteArray,
        description: String = "",
    ): ShapeSaveResult = saveWornShapeAsImpl(name, visualParams, description)

    suspend fun fetchWearableAsset(assetId: UUID, wearableType: WearableType): LLWearable = fetchWearableAssetImpl(assetId, wearableType)
    suspend fun fetchWornWearable(wearableType: WearableType, itemId: UUID? = null): LLWearable? = fetchWornWearableImpl(wearableType, itemId)
    fun canModifyWearable(wearableType: WearableType, itemId: UUID? = null): Boolean = canModifyWearableImpl(wearableType, itemId)
    fun canSaveWearableInPlace(wearableType: WearableType, itemId: UUID? = null): Boolean = canSaveWearableInPlaceImpl(wearableType, itemId)
    suspend fun saveWearableInPlace(
        wearableType: WearableType,
        wearable: LLWearable,
        visualParams: ByteArray? = null,
        itemId: UUID? = null,
    ): UUID = saveWearableInPlaceImpl(wearableType, wearable, visualParams, itemId)
    suspend fun saveWearableAsCopy(
        wearableType: WearableType,
        wearable: LLWearable,
        newName: String,
        visualParams: ByteArray? = null,
        targetFolderId: UUID? = null,
        nextOwnerMask: Int = 581632,
        itemId: UUID? = null,
    ): WornWearable = saveWearableAsCopyImpl(wearableType, wearable, newName, visualParams, targetFolderId, nextOwnerMask, itemId)
    fun setLocalHoverHeight(zMeters: Float, syncToGrid: Boolean = true) = setLocalHoverHeightImpl(zMeters, syncToGrid)
    fun updateAgentLanguage(language: String, isPublic: Boolean) = updateAgentLanguageImpl(language, isPublic)
    suspend fun updateAccountMaturity(target: MaturityRating): Result<MaturityRating> = updateAccountMaturityImpl(target)
    suspend fun readNotecard(assetId: UUID): Pair<String, List<SlurlDestination>> = readNotecardImpl(assetId)
    fun activateGroup(groupId: UUID?) = activateGroupImpl(groupId)
    fun requestGroupProfile(groupId: UUID) = requestGroupProfileImpl(groupId)
    suspend fun requestGroupProfileAsync(groupId: UUID): GroupProfile? = requestGroupProfileAsyncImpl(groupId)

    suspend fun joinGroup(groupId: UUID): Boolean = joinGroupImpl(groupId)
    fun requestGroupNotices(groupId: UUID) = requestGroupNoticesImpl(groupId)
    fun refreshGroupNoticeDigest(throttleMs: Long = UDP_BULK_THROTTLE_MS): Boolean = refreshGroupNoticeDigestImpl(throttleMs)
    fun cancelGroupNoticeDigestRefresh() = cancelGroupNoticeDigestRefreshImpl()
    fun requestGroupNoticeBody(noticeId: UUID) = requestGroupNoticeBodyImpl(noticeId)
    fun leaveGroup(groupId: UUID) = leaveGroupImpl(groupId)
    fun setGroupAcceptNotices(groupId: UUID, acceptNotices: Boolean, listInProfile: Boolean) = setGroupAcceptNoticesImpl(groupId, acceptNotices, listInProfile)
    fun requestGroupTitles(groupId: UUID) = requestGroupTitlesImpl(groupId)
    fun updateGroupTitle(groupId: UUID, roleId: UUID) = updateGroupTitleImpl(groupId, roleId)
    fun sendGroupNotice(
        groupId: UUID,
        subject: String,
        body: String,
        attachment: InventoryItem? = null,
    ) = sendGroupNoticeImpl(groupId, subject, body, attachment)
    fun requestGroupMembers(groupId: UUID) = requestGroupMembersImpl(groupId)
    fun requestGroupRoles(groupId: UUID) = requestGroupRolesImpl(groupId)
    fun inviteGroupMember(groupId: UUID, inviteeId: UUID, roleId: UUID = Messages.NULL_UUID) = inviteGroupMemberImpl(groupId, inviteeId, roleId)
    suspend fun ejectGroupMember(groupId: UUID, ejecteeId: UUID): Boolean = ejectGroupMemberImpl(groupId, ejecteeId)

    /** Returns `true` when the current region advertises the `GroupBanList` capability. */
    fun hasGroupBanListCap(): Boolean = groupAdmin.hasGroupBanListCap()

    /** Fetch the ban list for [groupId] via the `GroupBanList` capability. */
    suspend fun fetchGroupBanList(groupId: UUID): GroupBanListState = groupAdmin.fetchGroupBanList(groupId)

    suspend fun banGroupMembers(
        groupId: UUID,
        agentIds: List<UUID>,
        protectedOwnerIds: Set<UUID> = emptySet(),
    ): Boolean = banGroupMembersImpl(groupId, agentIds, protectedOwnerIds)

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
    ): Boolean = updateMemberRolesImpl(groupId, memberId, addRoleIds, removeRoleIds, ownerRoleId, targetIsOwner)
    fun createGroupRole(
        groupId: UUID,
        name: String,
        title: String,
        description: String,
        powers: Long,
    ): UUID = createGroupRoleImpl(groupId, name, title, description, powers)
    fun updateGroupRole(
        groupId: UUID,
        roleId: UUID,
        name: String,
        title: String,
        description: String,
        powers: Long,
        updateType: GroupRoleUpdateType = GroupRoleUpdateType.UPDATE_ALL,
    ) = updateGroupRoleImpl(groupId, roleId, name, title, description, powers, updateType)
    fun deleteGroupRole(
        groupId: UUID,
        roleId: UUID,
        ownerRoleId: UUID = Messages.NULL_UUID,
    ): Boolean = deleteGroupRoleImpl(groupId, roleId, ownerRoleId)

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
    ): CreateGroupResult = createGroupImpl(name, charter, showInList, insigniaId, membershipFee, openEnrollment, allowPublish, maturePublish)

    /** Request personal owned parcels (`PlacesQuery`, Low 29 with `DFQ_AGENT_OWNED = 0x08`) and refresh `MoneyBalanceRequest`. */
    fun requestMyLand(): UUID = landHoldingsController.requestMyLand()

    /** Record an offline or UI-layer dispatch error on the personal holdings state. */
    fun recordMyLandError(message: String) = landHoldingsController.recordError(message)

    /** Request group-owned parcels via `PlacesQuery` (Low 29, `DFQ_GROUP_OWNED = 0x10`). */
    fun requestGroupParcels(groupId: UUID): UUID = groupLandAccounting.requestGroupParcels(groupId)

    fun recordGroupParcelsError(
        groupId: UUID,
        message: String,
    ) = recordGroupParcelsErrorImpl(groupId, message)
    fun setGroupContribution(
        groupId: UUID,
        contribution: Int,
    ): GroupContributionResult = setGroupContributionImpl(groupId, contribution)
    fun recordGroupAccountingError(
        groupId: UUID,
        subView: GroupAccountingSubView,
        message: String,
        intervalDays: Int = GroupLandAccountingController.DEFAULT_INTERVAL_DAYS,
        currentInterval: Int? = null,
    ) = recordGroupAccountingErrorImpl(groupId, subView, message, intervalDays, currentInterval)
    fun requestGroupAccountSummary(
        groupId: UUID,
        intervalDays: Int = GroupLandAccountingController.DEFAULT_INTERVAL_DAYS,
        currentInterval: Int = 0,
    ): UUID? = requestGroupAccountSummaryImpl(groupId, intervalDays, currentInterval)
    fun requestGroupAccountDetails(
        groupId: UUID,
        intervalDays: Int = GroupLandAccountingController.DEFAULT_INTERVAL_DAYS,
        currentInterval: Int = 0,
    ): UUID? = requestGroupAccountDetailsImpl(groupId, intervalDays, currentInterval)
    fun requestGroupAccountTransactions(
        groupId: UUID,
        intervalDays: Int = GroupLandAccountingController.DEFAULT_INTERVAL_DAYS,
        currentInterval: Int = 0,
    ): UUID? = requestGroupAccountTransactionsImpl(groupId, intervalDays, currentInterval)
    fun attachInventoryItemResult(
        item: InventoryItem,
        attachmentPt: Int = Messages.ATTACHMENT_ADD_FLAG,
        add: Boolean = (attachmentPt and Messages.ATTACHMENT_ADD_FLAG) != 0,
    ): OutfitActionResult = attachInventoryItemResultImpl(item, attachmentPt, add)
    fun attachInventoryItem(
        item: InventoryItem,
        attachmentPt: Int = 0,
        add: Boolean = true,
    ): Boolean = attachInventoryItemImpl(item, attachmentPt, add)
    fun detachInventoryItemResult(itemId: UUID, attachmentPointName: String = ""): OutfitActionResult = detachInventoryItemResultImpl(itemId, attachmentPointName)

    /** Detach an attachment back into inventory (or remove a clothing wearable). Respects RLVa `@detach=n` / `@remoutfit=n`. */
    fun detachInventoryItem(itemId: UUID, attachmentPointName: String = ""): Boolean = detachInventoryItemResult(itemId, attachmentPointName).isSuccess

    /** Detach all currently worn attachments (optionally including HUDs when [includeHuds] is true), respecting RLVa `@detach=n`. */
    fun detachAllAttachmentsResult(includeHuds: Boolean = false): OutfitActionResult = detachAttachmentsBatchResult(includeBody = true, includeHuds = includeHuds)

    /** Detach all currently worn HUD attachments while keeping body attachments worn, respecting RLVa `@detach=n`. */
    fun detachAllHudsResult(): OutfitActionResult = detachAttachmentsBatchResult(includeBody = false, includeHuds = true)

    fun attachWorldObject(
        localId: Long,
        attachmentPt: Int = 0,
        add: Boolean = true,
        rotation: Quat = Quat.IDENTITY,
    ): Boolean = attachWorldObjectImpl(localId, attachmentPt, add, rotation)
    fun detachSceneObject(localId: Long): Boolean = detachSceneObjectImpl(localId)
    fun detachWornObjectResult(localId: Long, attachmentPointName: String = ""): OutfitActionResult = detachWornObjectResultImpl(localId, attachmentPointName)
    fun detachWornObject(localId: Long, attachmentPointName: String = ""): Boolean = detachWornObjectImpl(localId, attachmentPointName)
    fun dropSceneObject(localId: Long): Boolean = dropSceneObjectImpl(localId)
    fun dropWornObjectResult(localId: Long, attachmentPointName: String = ""): OutfitActionResult = dropWornObjectResultImpl(localId, attachmentPointName)
    fun dropInventoryItemResult(itemId: UUID, attachmentPointName: String = ""): OutfitActionResult = dropInventoryItemResultImpl(itemId, attachmentPointName)

    fun rezInventoryItemResult(
        item: InventoryItem,
        targetPosition: Vec3? = null,
        rayStart: Vec3? = null,
        rayTargetId: UUID? = null,
        rayEndIsIntersection: Boolean = false,
    ): OutfitActionResult = rezInventoryItemResultImpl(item, targetPosition, rayStart, rayTargetId, rayEndIsIntersection)
    fun rezInventoryItem(
        item: InventoryItem,
        targetPosition: Vec3? = null,
        rayStart: Vec3? = null,
        rayTargetId: UUID? = null,
        rayEndIsIntersection: Boolean = false,
    ): Vec3 = rezInventoryItemImpl(item, targetPosition, rayStart, rayTargetId, rayEndIsIntersection)

    @Volatile var allowNoCopyRezRestoreToWorld: Boolean = false
    fun isNoCopyRestoreToWorldBlocked(resolved: InventoryItem, allowNoCopyOverride: Boolean = allowNoCopyRezRestoreToWorld): Boolean = isNoCopyRestoreToWorldBlockedImpl(resolved, allowNoCopyOverride)
    fun restoreInventoryItemToWorldResult(item: InventoryItem, allowNoCopyOverride: Boolean = allowNoCopyRezRestoreToWorld): OutfitActionResult = restoreInventoryItemToWorldResultImpl(item, allowNoCopyOverride)
    suspend fun restoreInventoryItemsToWorldResult(items: List<InventoryItem>, allowNoCopyOverride: Boolean = allowNoCopyRezRestoreToWorld, onProgress: (done: Int, total: Int) -> Unit = { _, _ -> }): BulkInventoryResult = restoreInventoryItemsToWorldResultImpl(items, allowNoCopyOverride, onProgress)
    suspend fun wearFolderOutfitItemsResult(folderId: UUID): OutfitActionResult = wearFolderOutfitItemsResultImpl(folderId)
    fun copyTaskInventoryToFolder(localId: Long, folderId: UUID, itemId: UUID) = copyTaskInventoryToFolderImpl(localId, folderId, itemId)
    fun sendAnimations(updates: List<Pair<UUID, Boolean>>) = sendAnimationsImpl(updates)
    fun playSoundInWorld(soundId: UUID, gain: Float = 1.0f): Boolean = playSoundInWorldImpl(soundId, gain)
    fun setPresence(status: PresenceStatus) = setPresenceImpl(status)
    fun setPresenceFromOsDnd(status: PresenceStatus) = setPresenceFromOsDndImpl(status)
    fun updatePresenceConfig(config: PresenceConfig) = updatePresenceConfigImpl(config)
    fun recordUserActivity() = recordUserActivityImpl()
    fun answerScriptPermission(prompt: ScriptPermissionPrompt, grant: Boolean) = answerScriptPermissionImpl(prompt, grant)
    fun ignoreScriptPermission(prompt: ScriptPermissionPrompt) = ignoreScriptPermissionImpl(prompt)
    suspend fun answerExperiencePermission(
        prompt: ExperiencePermissionPrompt,
        decision: ExperiencePermissionDecision,
    ): Result<Unit> = answerExperiencePermissionImpl(prompt, decision)
    suspend fun refreshAgentExperiences(force: Boolean = false): Result<Unit> = refreshAgentExperiencesImpl(force)
    suspend fun updateAgentExperience(
        experienceId: UUID,
        action: AgentExperienceAction,
    ): Result<Unit> = updateAgentExperienceImpl(experienceId, action)
    suspend fun requestExperienceSummary(experienceId: UUID): ExperienceSummary? = requestExperienceSummaryImpl(experienceId)
    suspend fun refreshRegionExperiences(force: Boolean = false): Result<Unit> = refreshRegionExperiencesImpl(force)
    suspend fun updateRegionExperiences(
        keyIds: List<UUID>,
        allowedIds: List<UUID>,
        blockedIds: List<UUID>,
    ): Result<Unit> = updateRegionExperiencesImpl(keyIds, allowedIds, blockedIds)
    suspend fun findExperiencesByName(
        query: String,
        page: Int = 1,
        pageSize: Int = 20,
    ): Result<List<ExperienceSummary>> = findExperiencesByNameImpl(query, page, pageSize)
    suspend fun fetchCreatorExperiences(): Result<List<ExperienceSummary>> = fetchCreatorExperiencesImpl()
    suspend fun fetchTaskScriptExperience(taskId: UUID, itemId: UUID): Result<UUID?> = fetchTaskScriptExperienceImpl(taskId, itemId)
    fun releaseScriptControls() = releaseScriptControlsImpl()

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
    ): AvatarHealthActionResult = stopAndRevokeAnimationSourceImpl(animationId, sourceObjectId, permissionsMask)
    fun recentSelfAnimations(): List<SceneStore.RecentAnimationEntry> = recentSelfAnimationsImpl()
    fun requestAnimationSourceMetadata(sourceIds: Collection<UUID>) = requestAnimationSourceMetadataImpl(sourceIds)

    /** Request fresh object updates for all worn attachments on the self avatar. */
    fun refreshWornAttachments(): AvatarHealthActionResult = avatarHealthCoordinator.refreshAttachments()

    /** Trigger a full Bakes on Mesh and classic wearable appearance rebake. */
    fun forceAvatarAppearanceUpdate(): AvatarHealthActionResult = avatarHealthCoordinator.forceAppearanceUpdate()

    /** Run full one-tap avatar recovery: stop animations, revoke permissions, reset skeleton, refresh attachments, and rebake. */
    fun fullAvatarReset(onResetSkeleton: () -> Unit = {}): AvatarHealthActionResult = avatarHealthCoordinator.fullAvatarReset(onResetSkeleton)

    // ---- Persistent Notification Center & LoadURL ---------------------------------------------

    fun setDoNotDisturb(enabled: Boolean) = setDoNotDisturbImpl(enabled)
    fun markNotificationRead(id: String) = markNotificationReadImpl(id)
    fun markAllNotificationsRead() = markAllNotificationsReadImpl()
    fun dismissNotification(id: String) = dismissNotificationImpl(id)
    fun markWebLinkOpened(id: String) = markWebLinkOpenedImpl(id)
    fun clearReadNotifications() = clearReadNotificationsImpl()
    fun clearReadNotificationsWithSnapshot(): List<NotificationRecord> = clearReadNotificationsWithSnapshotImpl()
    fun restoreClearedNotifications(removed: List<NotificationRecord>) = restoreClearedNotificationsImpl(removed)
    fun scriptPermissionRefId(prompt: ScriptPermissionPrompt): String = "perm:${prompt.taskId}:${prompt.itemId}:${prompt.questions}"

    fun experiencePermissionRefId(prompt: ExperiencePermissionPrompt): String = "exp_perm:${prompt.experienceId}"

    fun scriptDialogRefId(dialog: ScriptDialog): String = "dlg:${dialog.objectId}:${dialog.channel}:${dialog.receivedAt}"

    fun recordMissedVoiceCall(call: app.linkpoint.core.voice.IncomingVoiceCall): NotificationRecord = recordMissedVoiceCallImpl(call)
    // ---- Grid Mute / Block List Sync & Enforcement --------------------------------------------

    fun isMuted(id: UUID?, name: String = "", propertyFlag: Long = 0L): Boolean = isMutedImpl(id, name, propertyFlag)

    fun muteEntity(
        id: UUID,
        name: String,
        isObject: Boolean = false,
        flags: Long = MuteFlags.DEFAULT,
        muteType: MuteType? = null,
    ) = muteEntityImpl(id, name, isObject, flags, muteType)
    fun muteByName(name: String) = muteByNameImpl(name)
    fun unmuteEntity(id: UUID, name: String = "") = unmuteEntityImpl(id, name)

    /** Unblock a [MuteEntry] directly from the Blocked list manager. */
    fun unmuteEntry(entry: MuteEntry) = unmuteEntity(entry.id, entry.name)

    fun setAlwaysRun(enabled: Boolean) = setAlwaysRunImpl(enabled)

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
    ): ProfileFeedUploadResult = uploadSnapshotToProfileFeedImpl(pngBytes, caption, includeLocation)
    suspend fun sendSnapshotPostcard(
        jpegBytes: ByteArray,
        recipientEmail: String,
        senderName: String = selfName.orEmpty(),
        subject: String = "",
        message: String = "",
        globalPosition: Triple<Double, Double, Double>? = null,
    ) = sendSnapshotPostcardImpl(jpegBytes, recipientEmail, senderName, subject, message, globalPosition)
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
    ): AssetUploadQuote = requestAssetUploadQuoteImpl(assetType, inventoryType, assetTypeCode, invTypeCode, typeDefaultFolder, name, description, expectedCost, targetFolderId, nextOwnerMask, assetResources, groupMask, everyoneMask)
    suspend fun uploadWearableAsset(
        name: String,
        wearable: LLWearable,
        description: String = wearable.description.ifBlank { "Uploaded from Linkpoint" },
        targetFolderId: UUID? = null,
        nextOwnerMask: Int? = null,
    ): UUID = uploadWearableAssetImpl(name, wearable, description, targetFolderId, nextOwnerMask)

    /** Whether a one-time quote still belongs to this connected session/circuit. */
    fun isAssetUploadQuoteCurrent(quote: AssetUploadQuote): Boolean = isAssetUploadQuoteCurrentImpl(quote)

    suspend fun confirmAssetUpload(
        quote: AssetUploadQuote,
        payload: ByteArray,
        syncFolder: Boolean = true,
        refreshBalanceAfter: Boolean = true,
    ): AssetUploadResult = confirmAssetUploadImpl(
        quote = quote,
        payload = payload,
        syncFolder = syncFolder,
        refreshBalanceAfter = refreshBalanceAfter,
    )
    suspend fun completeAssetUpload(
        quote: AssetUploadQuote,
        payload: ByteArray,
    ): UUID = completeAssetUploadImpl(quote, payload)
    suspend fun requestTextureUploadQuote(
        name: String,
        description: String = "Uploaded from Linkpoint",
        targetFolderId: UUID? = null,
        nextOwnerMask: Int? = null,
    ): AssetUploadQuote = requestTextureUploadQuoteImpl(name, description, targetFolderId, nextOwnerMask)
    suspend fun requestSnapshotUploadQuote(
        name: String,
        description: String = "Snapshot from Linkpoint",
        targetFolderId: UUID? = null,
        nextOwnerMask: Int? = null,
    ): AssetUploadQuote = requestSnapshotUploadQuoteImpl(name, description, targetFolderId, nextOwnerMask)
    suspend fun requestMeshUploadQuote(
        name: String,
        assetResources: Map<String, Any?>,
        description: String = "Uploaded from Linkpoint",
        targetFolderId: UUID? = null,
        nextOwnerMask: Int? = null,
    ): AssetUploadQuote = requestMeshUploadQuoteImpl(name, assetResources, description, targetFolderId, nextOwnerMask)
    suspend fun requestMeshUploadQuote(
        name: String,
        llMeshBytes: ByteArray,
        description: String = "Uploaded from Linkpoint",
        targetFolderId: UUID? = null,
        nextOwnerMask: Int? = null,
    ): AssetUploadQuote = requestMeshUploadQuoteImpl(name, llMeshBytes, description, targetFolderId, nextOwnerMask)
    suspend fun requestSoundUploadQuote(
        name: String,
        description: String = "Uploaded from Linkpoint",
        targetFolderId: UUID? = null,
        nextOwnerMask: Int? = null,
    ): AssetUploadQuote = requestSoundUploadQuoteImpl(name, description, targetFolderId, nextOwnerMask)
    suspend fun requestAnimationUploadQuote(
        name: String,
        description: String = "Uploaded from Linkpoint",
        targetFolderId: UUID? = null,
        nextOwnerMask: Int? = null,
    ): AssetUploadQuote = requestAnimationUploadQuoteImpl(name, description, targetFolderId, nextOwnerMask)
    suspend fun requestMaterialUploadQuote(
        name: String,
        description: String = "Uploaded from Linkpoint",
        targetFolderId: UUID? = null,
        nextOwnerMask: Int? = null,
    ): AssetUploadQuote = requestMaterialUploadQuoteImpl(name, description, targetFolderId, nextOwnerMask)
    suspend fun requestNotecardUploadQuote(
        name: String,
        description: String = "Uploaded from Linkpoint",
        targetFolderId: UUID? = null,
        nextOwnerMask: Int? = null,
    ): AssetUploadQuote = requestNotecardUploadQuoteImpl(name, description, targetFolderId, nextOwnerMask)
    suspend fun requestScriptUploadQuote(
        name: String,
        description: String = "Uploaded from Linkpoint",
        targetFolderId: UUID? = null,
        nextOwnerMask: Int? = null,
    ): AssetUploadQuote = requestScriptUploadQuoteImpl(name, description, targetFolderId, nextOwnerMask)
    suspend fun uploadTexture(
        name: String,
        imageBytes: ByteArray,
        description: String = "Uploaded from Linkpoint",
        targetFolderId: UUID? = null,
        nextOwnerMask: Int? = null,
        quote: AssetUploadQuote? = null,
    ): UploadedAssetResult = uploadTextureImpl(name, imageBytes, description, targetFolderId, nextOwnerMask, quote)
    suspend fun uploadMeshModel(
        name: String,
        llMeshBytes: ByteArray,
        description: String = "Uploaded from Linkpoint",
        targetFolderId: UUID? = null,
        nextOwnerMask: Int? = null,
        quote: AssetUploadQuote? = null,
        assetResources: Map<String, Any?>? = null,
    ): UploadedAssetResult = uploadMeshModelImpl(name, llMeshBytes, description, targetFolderId, nextOwnerMask, quote, assetResources)
    suspend fun uploadSoundAsset(
        name: String,
        wavBytes: ByteArray,
        description: String = "Uploaded from Linkpoint",
        targetFolderId: UUID? = null,
        nextOwnerMask: Int? = null,
        quote: AssetUploadQuote? = null,
    ): UploadedAssetResult = uploadSoundAssetImpl(name, wavBytes, description, targetFolderId, nextOwnerMask, quote)
    suspend fun uploadAnimationAsset(
        name: String,
        animBytes: ByteArray,
        description: String = "Uploaded from Linkpoint",
        targetFolderId: UUID? = null,
        nextOwnerMask: Int? = null,
        quote: AssetUploadQuote? = null,
    ): UploadedAssetResult = uploadAnimationAssetImpl(name, animBytes, description, targetFolderId, nextOwnerMask, quote)
    suspend fun uploadMaterialAsset(
        name: String,
        gltfMaterialBytes: ByteArray,
        description: String = "Uploaded from Linkpoint",
        targetFolderId: UUID? = null,
        nextOwnerMask: Int? = null,
        quote: AssetUploadQuote? = null,
    ): UploadedAssetResult = uploadMaterialAssetImpl(name, gltfMaterialBytes, description, targetFolderId, nextOwnerMask, quote)
    suspend fun uploadNotecardAsset(
        name: String,
        notecardBytes: ByteArray,
        description: String = "Uploaded from Linkpoint",
        targetFolderId: UUID? = null,
        nextOwnerMask: Int? = null,
        quote: AssetUploadQuote? = null,
    ): UploadedAssetResult = uploadNotecardAssetImpl(name, notecardBytes, description, targetFolderId, nextOwnerMask, quote)
    suspend fun uploadScriptAsset(
        name: String,
        scriptBytes: ByteArray,
        description: String = "Uploaded from Linkpoint",
        targetFolderId: UUID? = null,
        nextOwnerMask: Int? = null,
        quote: AssetUploadQuote? = null,
    ): UploadedAssetResult = uploadScriptAssetImpl(name, scriptBytes, description, targetFolderId, nextOwnerMask, quote)
    suspend fun saveSettingsAsset(
        name: String,
        settingsXml: String,
        targetFolderId: UUID? = null,
    ): UploadedAssetResult = saveSettingsAssetImpl(name, settingsXml, targetFolderId)
    fun setPreviewDayCycle(dayCycle: Map<String, Any?>, dayLength: Double = 14400.0, scrubFraction: Double = 0.5) = setPreviewDayCycleImpl(dayCycle, dayLength, scrubFraction)
    suspend fun applyEnvironmentToGrid(
        sky: Sky,
        water: Water,
        parcelLocalId: Int? = null,
        dayLength: Double = 14400.0,
        dayCycleOverride: Map<String, Any?>? = null,
        dayOffset: Double = 0.0,
    ) = applyEnvironmentToGridImpl(sky, water, parcelLocalId, dayLength, dayCycleOverride, dayOffset)

    suspend fun applySettingsAssetLocally(assetId: UUID): ParsedEnvironmentSettings? = applySettingsAssetLocallyImpl(assetId)
    suspend fun applySettingsAssetToGrid(
        assetId: UUID,
        parcelLocalId: Int? = null,
    ): ParsedEnvironmentSettings = applySettingsAssetToGridImpl(assetId, parcelLocalId)
    // ---- Build Studio, Prim Shape, TextureEntry, Task Inventory, & LSL Script Editor -----------

    /**
     * Rez a new primitive 2 meters ahead of the avatar using [preset]'s curve parameters.
     *
     * Respects RLVa `@rez=n` restrictions; emits [SessionNoticeReason.RlvaRezRestricted] and
     * returns `false` without transmitting a packet when restricted.
     */
    fun rezPrim(preset: PrimPreset): Boolean = rezPrim(preset = preset, addFlags = 0L) != null

    fun rezPrim(preset: PrimPreset, addFlags: Long): Vec3? = rezPrimImpl(preset, addFlags)
    fun duplicateObject(localId: Long, offset: Vec3 = Vec3(0.5f, 0f, 0f)): Boolean = duplicateObjectImpl(localId, offset)
    fun linkObjects(localIds: List<Long>) = linkObjectsImpl(localIds)
    fun delinkObjects(localIds: List<Long>) = delinkObjectsImpl(localIds)
    fun updateObjectPermissions(
        localId: Long,
        field: Int,
        set: Boolean,
        mask: Long,
        override: Boolean = false,
    ) = updateObjectPermissionsImpl(localId, field, set, mask, override)
    fun updateObjectClickAction(localId: Long, clickAction: Int) = updateObjectClickActionImpl(localId, clickAction)
    fun updateObjectMaterial(localId: Long, material: Int) = updateObjectMaterialImpl(localId, material)
    fun setObjectGroup(localId: Long, groupId: UUID) = setObjectGroupImpl(localId, groupId)
    fun deedObjectToGroup(localId: Long, groupId: UUID) = deedObjectToGroupImpl(localId, groupId)
    fun setObjectPermissionMask(
        localId: Long,
        field: Int,
        newMask: Long,
        previousMask: Long,
    ) = setObjectPermissionMaskImpl(localId, field, newMask, previousMask)
    fun updateObjectFlags(
        localId: Long,
        usePhysics: Boolean,
        isTemporary: Boolean,
        isPhantom: Boolean,
        castShadows: Boolean,
    ) = updateObjectFlagsImpl(localId, usePhysics, isTemporary, isPhantom, castShadows)
    fun updateObjectSale(localId: Long, saleType: Int, salePrice: Int) = updateObjectSaleImpl(localId, saleType, salePrice)
    fun updateObjectShape(localId: Long, params: PrimParams) = updateObjectShapeImpl(localId, params)
    fun updateObjectTextureEntry(localId: Long, textureEntry: TextureEntry) = updateObjectTextureEntryImpl(localId, textureEntry)
    fun applyLocalTextureOverride(
        localId: Long,
        faceIdx: Int,
        localTextureId: UUID,
    ): Boolean = applyLocalTextureOverrideImpl(localId, faceIdx, localTextureId)
    fun clearLocalTextureOverride(localId: Long, faceIdx: Int) = clearLocalTextureOverrideImpl(localId, faceIdx)
    fun applyLocalBomOverride(
        bakedSlot: Int,
        localTextureId: UUID,
    ): Boolean = applyLocalBomOverrideImpl(bakedSlot, localTextureId)
    fun clearLocalBomOverride(bakedSlot: Int): Boolean = clearLocalBomOverrideImpl(bakedSlot)
    fun removeLocalTexture(localTextureId: UUID) = removeLocalTextureImpl(localTextureId)
    fun handleStudioLocalTexturesEvicted(evictedIds: Collection<UUID>) = handleStudioLocalTexturesEvictedImpl(evictedIds)
    fun trimLocalTextures(aggressive: Boolean): List<UUID> = trimLocalTexturesImpl(aggressive)
    fun applyLocalPbrMaterialOverride(
        localId: Long,
        faceIdx: Int,
        localMaterialId: UUID,
    ): Boolean = applyLocalPbrMaterialOverrideImpl(localId, faceIdx, localMaterialId)
    fun clearLocalPbrMaterialOverride(localId: Long, faceIdx: Int) = clearLocalPbrMaterialOverrideImpl(localId, faceIdx)
    fun removeLocalPbrMaterial(localMaterialId: UUID): List<UUID> = removeLocalPbrMaterialImpl(localMaterialId)
    fun promoteLocalPbrMaterialToServerAsset(
        localMaterialId: UUID,
        serverMaterialAssetId: UUID,
    ): Pair<List<UUID>, List<app.linkpoint.core.image.LocalPbrFacePromotion>> = promoteLocalPbrMaterialToServerAssetImpl(localMaterialId, serverMaterialAssetId)
    fun promoteLocalTextureToServerAsset(
        localTextureId: UUID,
        serverAssetId: UUID,
    ): PromotionDispatchStatus = promoteLocalTextureToServerAssetImpl(localTextureId, serverAssetId)

    /** Clear transient online prim-face and BoM local texture bindings without deleting [studioLocalAssets]. */
    fun clearLocalTextureBindings(): Set<UUID> = localTextures.clearFaceBindings()

    /** Clear all session-scoped local textures and return their synthetic UUIDs for GPU eviction. */
    fun clearLocalTextures(): Set<UUID> = localTextures.clear()

    fun updateObjectLight(localId: Long, params: LightParams?) = updateObjectLightImpl(localId, params)
    fun updateObjectLightImage(localId: Long, params: LightImageParams?) = updateObjectLightImageImpl(localId, params)
    fun updateObjectSculpt(localId: Long, sculpt: SculptInfo?) = updateObjectSculptImpl(localId, sculpt)
    fun updateObjectFlexible(localId: Long, params: FlexibleParams?) = updateObjectFlexibleImpl(localId, params)
    fun updateObjectReflectionProbe(localId: Long, params: ReflectionProbeParams?) = updateObjectReflectionProbeImpl(localId, params)
    fun updateObjectAnimesh(localId: Long, enabled: Boolean) = updateObjectAnimeshImpl(localId, enabled)
    suspend fun requestObjectPhysicsData(objectId: UUID): ObjectPhysicsData? = requestObjectPhysicsDataImpl(objectId)

    suspend fun requestObjectPhysicsDataBatch(objectIds: List<UUID>): Map<UUID, ObjectPhysicsData> = requestObjectPhysicsDataBatchImpl(objectIds)
    suspend fun requestObjectCostResult(objectId: UUID): CapabilityResourceResult<ObjectCostData> = requestObjectCostResultImpl(objectId)

    suspend fun requestObjectCostsBatch(
        objectIds: Collection<UUID>,
        chunkSize: Int = ViewerSessionBuildStudioHandler.DEFAULT_OBJECT_COST_BATCH_CHUNK_SIZE,
        maxConcurrency: Int = ViewerSessionBuildStudioHandler.DEFAULT_OBJECT_COST_BATCH_CONCURRENCY,
        interChunkDelayMs: Long = ViewerSessionBuildStudioHandler.DEFAULT_OBJECT_COST_BATCH_DELAY_MS,
        forceRefresh: Boolean = false,
        onProgress: (app.linkpoint.core.scene.BatchObjectCostProgress) -> Unit = {},
    ): CapabilityResourceResult<Map<UUID, ObjectCostData>> = requestObjectCostsBatchImpl(
        objectIds = objectIds,
        chunkSize = chunkSize,
        maxConcurrency = maxConcurrency,
        interChunkDelayMs = interChunkDelayMs,
        forceRefresh = forceRefresh,
        onProgress = onProgress,
    )

    suspend fun requestAttachmentResources(): CapabilityResourceResult<AttachmentResourcesReport> = requestAttachmentResourcesImpl()
    suspend fun resolveParcelIdForLandResources(parcel: ParcelInfo? = _parcel.value): UUID? = resolveParcelIdForLandResourcesImpl(parcel)
    suspend fun requestLandResources(parcelId: UUID): CapabilityResourceResult<LandResourcesReport> = requestLandResourcesImpl(parcelId)
    suspend fun requestCurrentParcelLandResources(): CapabilityResourceResult<LandResourcesReport> = requestCurrentParcelLandResourcesImpl()
    fun updateObjectPhysics(localId: Long, physics: ObjectPhysicsData) = updateObjectPhysicsImpl(localId, physics)
    fun requestTaskInventory(localId: Long) = requestTaskInventoryImpl(localId)

    fun createTaskScript(localId: Long, name: String = "New Script", enabled: Boolean = true) = createTaskScriptImpl(localId, name, enabled)
    fun copyInventoryToTask(localId: Long, item: InventoryItem) = copyInventoryToTaskImpl(localId, item)
    fun updateTaskInventoryItemPermissions(localId: Long, objectId: UUID, item: TaskInventoryItem, desiredNextOwnerMask: Long, desiredGroupMask: Long? = null, desiredEveryoneMask: Long? = null) = updateTaskInventoryItemPermissionsImpl(localId, objectId, item, desiredNextOwnerMask, desiredGroupMask, desiredEveryoneMask)
    suspend fun bulkUpdateTaskInventoryPermissions(selectedLocalId: Long, includeLinkset: Boolean, assetTypes: Set<Int>, desiredNextOwnerMask: Long, shareWithGroup: Boolean, allowEveryoneCopy: Boolean, packetDelayMs: Long = BULK_TASK_INVENTORY_PACKET_DELAY_MS, inventoryFetchTimeoutMs: Long = BULK_TASK_INVENTORY_FETCH_TIMEOUT_MS, onProgress: (BulkContentPermissionsProgress) -> Unit = {}): BulkContentPermissionsResult = bulkUpdateTaskInventoryPermissionsImpl(selectedLocalId, includeLinkset, assetTypes, desiredNextOwnerMask, shareWithGroup, allowEveryoneCopy, packetDelayMs, inventoryFetchTimeoutMs, onProgress)
    fun removeTaskInventoryItem(localId: Long, objectId: UUID, itemId: UUID) = removeTaskInventoryItemImpl(localId, objectId, itemId)
    fun queryScriptRunning(objectId: UUID, itemId: UUID) = queryScriptRunningImpl(objectId, itemId)
    fun setScriptRunning(objectId: UUID, itemId: UUID, running: Boolean) = setScriptRunningImpl(objectId, itemId, running)
    fun resetScript(objectId: UUID, itemId: UUID) = resetScriptImpl(objectId, itemId)
    suspend fun fetchAssetText(assetId: UUID, assetType: Int): String = fetchAssetTextImpl(assetId, assetType)
    suspend fun fetchRawTextureBytesForExport(textureId: UUID): ByteArray? = fetchRawTextureBytesForExportImpl(textureId)
    suspend fun fetchRawAssetBytesForExport(assetId: UUID, assetType: Int): ByteArray? = fetchRawAssetBytesForExportImpl(assetId, assetType)
    suspend fun fetchTaskAssetBytes(
        taskId: UUID,
        itemId: UUID,
        assetType: Int = 10,
        ownerId: UUID? = null,
        assetId: UUID? = null,
    ): ByteArray = fetchTaskAssetBytesImpl(taskId, itemId, assetType, ownerId, assetId)
    suspend fun fetchTaskAssetText(
        taskId: UUID,
        itemId: UUID,
        assetType: Int = 10,
        ownerId: UUID? = null,
        assetId: UUID? = null,
    ): String = fetchTaskAssetTextImpl(taskId, itemId, assetType, ownerId, assetId)
    suspend fun fetchTaskNotecard(
        taskId: UUID,
        itemId: UUID,
        ownerId: UUID? = null,
        assetId: UUID? = null,
    ): ParsedNotecard = fetchTaskNotecardImpl(taskId, itemId, ownerId, assetId)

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
    ): LslPreprocessorResult = preprocessLslScriptImpl(source, scriptName, assetId, config)
    suspend fun saveTaskScript(
        taskId: UUID,
        itemId: UUID,
        source: String,
        target: ScriptTarget = ScriptTarget.MONO,
        running: Boolean = true,
        scriptName: String? = null,
        preprocess: Boolean = true,
        preprocessorConfig: LslPreprocessorConfig? = null,
        experienceId: UUID? = null,
    ): ScriptCompileResult = saveTaskScriptImpl(taskId, itemId, source, target, running, scriptName, preprocess, preprocessorConfig, experienceId)
    suspend fun recompileTaskScripts(
        taskId: UUID,
        scripts: List<TaskInventoryItem>,
        target: ScriptTarget,
        onProgress: (BulkScriptRecompileProgress) -> Unit = {},
    ): BulkScriptRecompileProgress = recompileTaskScriptsImpl(taskId, scripts, target, onProgress)
    suspend fun saveTaskScript(taskId: UUID, itemId: UUID, source: String, isMono: Boolean, running: Boolean = true): ScriptCompileResult = saveTaskScriptImpl(taskId, itemId, source, isMono, running)
    suspend fun saveAgentScript(
        itemId: UUID,
        source: String,
        target: ScriptTarget = ScriptTarget.MONO,
        scriptName: String? = null,
        preprocess: Boolean = true,
        preprocessorConfig: LslPreprocessorConfig? = null,
    ): ScriptCompileResult = saveAgentScriptImpl(itemId, source, target, scriptName, preprocess, preprocessorConfig)
    suspend fun saveAgentScript(itemId: UUID, source: String, isMono: Boolean): ScriptCompileResult = saveAgentScriptImpl(itemId, source, isMono)
    // ---- Outfits & Bakes on Mesh (Rebake & Save Outfit) ----------------------------------------

    fun rebakeAvatarTextures() = rebakeAvatarTexturesImpl()
    suspend fun saveCurrentOutfitResult(outfitName: String): SaveOutfitResult = saveCurrentOutfitResultImpl(outfitName)
    suspend fun saveCurrentOutfitAs(outfitName: String): UUID? = saveCurrentOutfitAsImpl(outfitName)
    suspend fun updateCurrentOutfitInPlace(targetFolderId: UUID): OutfitActionResult = updateCurrentOutfitInPlaceImpl(targetFolderId)
    // ---- Profile Updates, Picks, Classifieds, Private Notes, Estate & Parcel Actions -----------

    fun updateOwnProfile(
        about: String,
        profileUrl: String,
        imageId: UUID?,
        flAbout: String = "",
        flImageId: UUID? = null,
        allowPublish: Boolean = true,
        maturePublish: Boolean = false,
    ) = updateOwnProfileImpl(about, profileUrl, imageId, flAbout, flImageId, allowPublish, maturePublish)
    suspend fun requestAvatarPicks(avatarId: UUID): List<AvatarPickSummary> = requestAvatarPicksImpl(avatarId)
    suspend fun requestPickDetail(avatarId: UUID, pickId: UUID): AvatarPickDetail? = requestPickDetailImpl(avatarId, pickId)
    fun savePick(
        name: String,
        description: String,
        pickId: UUID = UUID.randomUUID(),
        posGlobal: Triple<Double, Double, Double>? = null,
        parcelId: UUID? = null,
        snapshotId: UUID? = null,
    ): UUID = savePickImpl(name, description, pickId, posGlobal, parcelId, snapshotId)
    fun deletePick(pickId: UUID) = deletePickImpl(pickId)
    suspend fun requestAvatarClassifieds(avatarId: UUID): List<AvatarClassifiedSummary> = requestAvatarClassifiedsImpl(avatarId)
    suspend fun requestClassifiedDetail(classifiedId: UUID): AvatarClassifiedDetail? = requestClassifiedDetailImpl(classifiedId)
    suspend fun requestParcelInfo(parcelId: UUID): ParcelDirectoryInfo? = requestParcelInfoImpl(parcelId)
    suspend fun teleportToParcel(parcelId: UUID): Boolean = teleportToParcelImpl(parcelId)
    suspend fun teleportToParcel(parcel: GroupParcelInfo): Boolean = teleportToParcelImpl(parcel)
    suspend fun requestEventInfo(eventId: Long): EventDirectoryInfo? = requestEventInfoImpl(eventId)
    fun requestMapBlocks(minX: Int, maxX: Int, minY: Int, maxY: Int) = requestMapBlocksImpl(minX, maxX, minY, maxY)
    suspend fun resolveRegionNameByGridCoords(gridX: Int, gridY: Int, timeoutMs: Long = 3_000L): String? = resolveRegionNameByGridCoordsImpl(gridX, gridY, timeoutMs)
    fun requestMapBlocksForViewport(
        minX: Int,
        maxX: Int,
        minY: Int,
        maxY: Int,
        centerX: Float = (minX + maxX) / 2f,
        centerY: Float = (minY + maxY) / 2f,
        forceRefresh: Boolean = false,
    ): Int = requestMapBlocksForViewportImpl(minX, maxX, minY, maxY, centerX, centerY, forceRefresh)
    fun requestRegionMapItems(
        regionHandle: Long,
        itemTypes: List<Int> = MapItemType.DEFAULT_SIM_INFO_TYPES,
        forceRefresh: Boolean = false,
    ): Int = requestRegionMapItemsImpl(regionHandle, itemTypes, forceRefresh)
    suspend fun fetchLandmarkAsset(assetId: UUID): app.linkpoint.core.tools.LandmarkAssetData? = fetchLandmarkAssetImpl(assetId)
    fun resolveLandmarksForMap(forceRefresh: Boolean = false) = resolveLandmarksForMapImpl(forceRefresh)
    suspend fun searchRegionsByName(query: String, timeoutMs: Long = 8_000L): List<MapBlockInfo> = searchRegionsByNameImpl(query, timeoutMs)

    /**
     * Immediately publish any coalesced World Map state (`mapBlocks`, `mapItems`).
     * Invoked automatically on the coalescing window; also callable from deterministic unit tests.
     */
    fun flushPendingMapState() {
        flushPendingMapState(fromScheduledJob = false)
    }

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
    ): UUID = saveClassifiedImpl(name, description, classifiedId, priceForListing, category, classifiedFlags, posGlobal, parcelId, snapshotId)
    fun deleteClassified(classifiedId: UUID) = deleteClassifiedImpl(classifiedId)
    suspend fun requestAvatarNotes(avatarId: UUID): String? = requestAvatarNotesImpl(avatarId)
    fun updateAvatarNotes(avatarId: UUID, notes: String) = updateAvatarNotesImpl(avatarId, notes)
    fun requestEstateCovenant() = requestEstateCovenantImpl()
    fun requestLandStat(
        reportType: LandStatReportType,
        requestFlags: Long = LandStatRequestFlags.NONE,
        filter: String = "",
        parcelLocalId: Int = 0,
    ) = requestLandStatImpl(reportType, requestFlags, filter, parcelLocalId)
    fun returnLandStatTask(
        taskId: UUID,
        taskLocalId: Long = 0L,
        parcelLocalId: Int = _parcel.value?.localId ?: 0,
    ): Boolean = returnLandStatTaskImpl(taskId, taskLocalId, parcelLocalId)
    fun sendEstateOwnerMessage(method: String, params: List<String> = emptyList()) = sendEstateOwnerMessageImpl(method, params)
    fun freezeParcelUser(targetId: UUID, unfreeze: Boolean = false): Boolean = freezeParcelUserImpl(targetId, unfreeze)
    fun ejectParcelUser(targetId: UUID, banFromParcel: Boolean = false): Boolean = ejectParcelUserImpl(targetId, banFromParcel)
    fun requestRegionInfo() = requestRegionInfoImpl()
    fun requestEstateInfo() = requestEstateInfoImpl()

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

    fun updateEstateAccess(flags: Int, targetId: UUID) = updateEstateAccessImpl(flags, targetId)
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
    ) = setRegionInfoImpl(blockTerraform, blockFly, allowDamage, allowLandResell, agentLimit, objectBonus, simAccess, restrictPushObject, allowParcelChanges)
    fun setRegionDebug(
        disableScripts: Boolean,
        disableCollisions: Boolean,
        disablePhysics: Boolean,
    ) = setRegionDebugImpl(disableScripts, disableCollisions, disablePhysics)
    suspend fun requestRegionCombatSettings() = requestRegionCombatSettingsInternal()
    suspend fun updateRegionCombatSettings(settings: RegionCombatSettings): Boolean = updateRegionCombatSettingsInternal(settings)

    /** True when the connected simulator advertised the `ModifyRegion` capability for PBR terrain materials. */
    val hasModifyRegionCapability: Boolean
        get() = !_capabilities.value["ModifyRegion"].isNullOrBlank()

    fun setTerrainDetailTextures(textureIds: List<UUID>) = setTerrainDetailTexturesImpl(textureIds)
    fun setTerrainElevationRanges(
        startHeights: FloatArray,
        heightRanges: FloatArray,
    ) = setTerrainElevationRangesImpl(startHeights, heightRanges)
    fun commitTerrainTextures() = commitTerrainTexturesImpl()
    fun bakeTerrain() = bakeTerrainImpl()
    suspend fun downloadTerrainRaw(
        filename: String = defaultTerrainRawFilename(),
        onProgress: (receivedBytes: Int, totalBytes: Int?) -> Unit = { _, _ -> },
    ): ByteArray = downloadTerrainRawImpl(filename, onProgress)
    suspend fun uploadTerrainRaw(
        payload: ByteArray,
        filename: String = defaultTerrainRawFilename(),
        onProgress: (sentBytes: Int, totalBytes: Int) -> Unit = { _, _ -> },
    ) = uploadTerrainRawImpl(payload, filename, onProgress)

    fun hasModifyRegionCapability(): Boolean = !_capabilities.value["ModifyRegion"].isNullOrBlank()

    fun setRegionTerrainTextures(textureIds: List<UUID>) = setRegionTerrainTexturesInternal(textureIds)

    fun setRegionTerrainHeights(startHeights: FloatArray, heightRanges: FloatArray) = setRegionTerrainHeightsInternal(startHeights, heightRanges)

    fun commitRegionTerrainTextures() = sendEstateOwnerMessage(method = "texturecommit", params = emptyList())

    fun applyRegionTerrainTexturesAndHeights(
        textureIds: List<UUID>,
        startHeights: FloatArray,
        heightRanges: FloatArray,
    ) = applyRegionTerrainTexturesAndHeightsImpl(textureIds, startHeights, heightRanges)
    fun setRegionTerrain(waterHeight: Float, terrainRaiseLimit: Float, terrainLowerLimit: Float) = setRegionTerrainInternal(waterHeight, terrainRaiseLimit, terrainLowerLimit)

    suspend fun setRegionTerrainMaterials(materialIds: List<UUID?>, transforms: List<TextureTransform>): Boolean = setRegionTerrainMaterialsInternal(materialIds, transforms)

    fun bakeRegionTerrain() = sendEstateOwnerMessage(method = "terrain", params = listOf("bake"))

    suspend fun downloadRawTerrain(filename: String, onProgress: (Float) -> Unit = {}): Result<ByteArray> = downloadRawTerrainInternal(filename, onProgress)

    suspend fun uploadRawTerrain(
        filename: String,
        payload: ByteArray,
        onProgress: (Float) -> Unit = {},
    ): Result<Unit> = uploadRawTerrainInternal(filename, payload, onProgress)
    fun returnEstateObjects(
        targetId: UUID,
        scriptedOnly: Boolean = false,
        othersLandOnly: Boolean = false,
        allEstateRegions: Boolean = false,
    ) = returnEstateObjectsInternal(targetId, scriptedOnly, othersLandOnly, allEstateRegions)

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

    fun changeEstateCovenant(assetId: UUID) = changeEstateCovenantImpl(assetId)

    /** Send an estate-wide instant message to residents across all regions in the estate. */
    fun sendEstateMessage(senderName: String, message: String) {
        sendEstateOwnerMessage("instantmessage", listOf(senderName, message))
    }

    suspend fun updateEstateInfo(
        estateName: String,
        estateFlags: Long,
        sunHour: Float = _estateSettings.value.sunHour,
        invoice: UUID = UUID.randomUUID(),
    ): Boolean = updateEstateInfoInternal(estateName, estateFlags, sunHour, invoice)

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
    ): ParcelPurchaseSubmissionResult = buyCurrentParcelImpl(buyForGroup, groupId, covenantLoaded, covenantAccepted)
    fun buyParcelPass(): ParcelPurchaseSubmissionResult = buyParcelPassImpl()
    fun reclaimCurrentParcel() = reclaimCurrentParcelImpl()
    fun abandonCurrentParcel(): Boolean = abandonCurrentParcelImpl()
    fun deedCurrentParcelToGroup(groupId: UUID) = deedCurrentParcelToGroupImpl(groupId)
    fun requestParcelProperties(
        west: Float,
        south: Float,
        east: Float,
        north: Float,
        snapSelection: Boolean = false,
        intent: ParcelPropertiesRequestIntent = ParcelPropertiesRequestIntent.INSPECTED_PARCEL_QUERY,
    ): Boolean = requestParcelPropertiesImpl(west, south, east, north, snapSelection, intent)
    fun divideParcel(
        west: Float,
        south: Float,
        east: Float,
        north: Float,
    ): ParcelBoundaryOpResult = divideParcelImpl(west, south, east, north)
    fun joinParcel(
        west: Float,
        south: Float,
        east: Float,
        north: Float,
    ): ParcelBoundaryOpResult = joinParcelImpl(west, south, east, north)
    fun queueFaceMaterialModify(objectId: UUID, side: Int, material: GltfMaterial): Boolean = queueFaceMaterialModifyImpl(objectId, side, material)
    fun queueFaceMaterialApply(objectId: UUID, side: Int, assetId: UUID): Boolean = queueFaceMaterialApplyImpl(objectId, side, assetId)
    suspend fun flushMaterialUpdates(): Boolean = flushMaterialUpdatesImpl()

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

    suspend fun commitFacesMaterialEdit(objectId: UUID, sides: Collection<Int>, material: GltfMaterial): Boolean = commitFacesMaterialEditImpl(objectId, sides, material)

    suspend fun commitLegacyFaceMaterials(localId: Long, faceIndices: Collection<Int>, material: app.linkpoint.core.scene.LegacyMaterial?, legacyMaterialFetcher: app.linkpoint.core.scene.LegacyMaterialFetcher? = null): Boolean = commitLegacyFaceMaterialsImpl(localId, faceIndices, material, legacyMaterialFetcher)
    suspend fun commitLegacyFaceMaterialsBatch(entries: List<app.linkpoint.core.scene.LegacyMaterialPutEntry>, legacyMaterialFetcher: app.linkpoint.core.scene.LegacyMaterialFetcher? = null): Boolean = commitLegacyFaceMaterialsBatchImpl(entries, legacyMaterialFetcher)
    fun sendInstantMessage(toId: UUID, text: String, peerName: String? = null) = sendInstantMessageImpl(toId, text, peerName)
    fun setImTyping(toId: UUID, typing: Boolean) = setImTypingImpl(toId, typing)
    fun markLocalChatRead() = markLocalChatReadImpl()
    fun markImSessionRead(sessionId: UUID) = markImSessionReadImpl(sessionId)
    fun markAllImsRead() = markAllImsReadImpl()
    fun markGroupChatRead(groupId: UUID) = markGroupChatReadImpl(groupId)
    fun markAllGroupChatsRead() = markAllGroupChatsReadImpl()
    fun markConferenceRead(conferenceSessionId: UUID) = markConferenceReadImpl(conferenceSessionId)
    fun markGroupNoticesRead(groupId: UUID? = null) = markGroupNoticesReadImpl(groupId)

    /** Recomputes reactive unread chat counters (e.g. after per-group mute rules change). */
    fun refreshChatUnreadState() {
        recomputeChatUnreadState()
    }

    fun startGroupSession(groupId: UUID) = startGroupSessionImpl(groupId)
    fun sendGroupChat(groupId: UUID, text: String) = sendGroupChatImpl(groupId, text)
    fun leaveGroupSession(groupId: UUID) = leaveGroupSessionImpl(groupId)
    fun startConferenceSession(
        participantIds: Collection<UUID>,
        title: String? = null,
        initialMessage: String = "",
    ): UUID? = startConferenceSessionImpl(participantIds, title, initialMessage)
    fun sendConferenceChat(conferenceSessionId: UUID, text: String) = sendConferenceChatImpl(conferenceSessionId, text)
    fun acceptConferenceInvitation(invitation: PendingOffer.ConferenceInvitation) = acceptConferenceInvitationImpl(invitation)
    fun declineConferenceInvitation(invitation: PendingOffer.ConferenceInvitation) = declineConferenceInvitationImpl(invitation)
    fun leaveConferenceSession(conferenceSessionId: UUID) = leaveConferenceSessionImpl(conferenceSessionId)
    suspend fun inviteToConferenceSession(
        conferenceSessionId: UUID,
        participantIds: Collection<UUID>,
    ): ChatSessionRequestResult = inviteToConferenceSessionImpl(conferenceSessionId, participantIds)
    fun acceptGroupNoticeAttachment(notice: GroupNotice) = acceptGroupNoticeAttachmentImpl(notice)
    fun declineGroupNoticeAttachment(notice: GroupNotice) = declineGroupNoticeAttachmentImpl(notice)

    suspend fun fetchInventoryItems(
        itemIds: Collection<UUID>,
        forceRefresh: Boolean = false,
    ): List<InventoryItem> = fetchInventoryItemsImpl(itemIds, forceRefresh)

    /** Summary of folders loaded and explicitly rejected in a `FetchInventoryDescendents2` batch fetch. */
    data class InventoryBatchFetchResult(
        val loadedIds: Set<UUID> = emptySet(),
        val badFolderIds: Set<UUID> = emptySet(),
    )

    suspend fun fetchInventoryFolder(folderId: UUID, force: Boolean = false) = fetchInventoryFolderImpl(folderId, force)

    suspend fun fetchInventoryFolders(folderIds: Collection<UUID>) = fetchInventoryFoldersImpl(folderIds)

    suspend fun fetchInventoryFoldersBatch(
        folderIds: List<UUID>,
        requireAllRequested: Boolean = false,
    ): InventoryBatchFetchResult = fetchInventoryFoldersBatchImpl(folderIds, requireAllRequested)
    suspend fun fetchInventorySubtreesAsync(folderIds: Collection<UUID>) = fetchInventorySubtreesAsyncImpl(folderIds)

    suspend fun fetchAndPinInventorySubtreesAsync(folderIds: Collection<UUID>): AutoCloseable = fetchAndPinInventorySubtreesAsyncImpl(folderIds)

    suspend fun fetchInventorySubtreeAsync(folderId: UUID) = fetchInventorySubtreeAsyncImpl(folderId)

    fun startInventoryCrawl(
        batchSize: Int = 8,
        maxConcurrentBatches: Int = 2,
        batchDelayMs: Long = 50L,
        essentialOnly: Boolean? = null,
        includeLibrary: Boolean = false,
    ) = startInventoryCrawlImpl(batchSize, maxConcurrentBatches, batchDelayMs, essentialOnly, includeLibrary)
    fun stopInventoryCrawl() = stopInventoryCrawlImpl()

    suspend fun requestProfile(avatarId: UUID): AvatarProfile? = requestProfileImpl(avatarId)
    fun acceptOffer(offer: PendingOffer) = acceptOfferImpl(offer)
    fun declineOffer(offer: PendingOffer) = declineOfferImpl(offer)

    fun answerDialog(dialog: ScriptDialog, buttonIndex: Int): Boolean = answerDialogImpl(dialog, buttonIndex)
    fun answerDialogText(dialog: ScriptDialog, text: String): Boolean = answerDialogTextImpl(dialog, text)
    fun dismissDialog(dialog: ScriptDialog) = dismissDialogImpl(dialog)

    /**
     * Reopens a previously archived [ScriptDialogHistoryEntry] at the front of the active dialog
     * queue so the resident can inspect its original prompt and resend a choice on the captured
     * channel. Returns false if the object or owner is muted.
     */
    fun reopenDialogFromHistory(entry: ScriptDialogHistoryEntry): Boolean = reopenDialogFromHistoryInternal(entry)

    /**
     * Sends a button reply directly for a [ScriptDialogHistoryEntry] without requiring it to be
     * queued in [dialogs]. Never sends when disconnected or while the object/owner is muted.
     */
    fun answerHistoryDialog(entry: ScriptDialogHistoryEntry, buttonIndex: Int): Boolean = answerDialogImpl(entry.toScriptDialog(reopenedFromHistory = true), buttonIndex, recordInMacro = false)

    /**
     * Sends a text-box reply directly for a [ScriptDialogHistoryEntry] without requiring it to be
     * queued in [dialogs]. Never sends when disconnected or while the object/owner is muted.
     */
    fun answerHistoryDialogText(entry: ScriptDialogHistoryEntry, text: String): Boolean = answerDialogTextImpl(entry.toScriptDialog(reopenedFromHistory = true), text, recordInMacro = false)

    fun startScriptDialogMacroRecording(dialog: ScriptDialog) = startScriptDialogMacroRecordingInternal(dialog)

    fun cancelScriptDialogMacroRecording() = cancelScriptDialogMacroRecordingInternal()

    fun finishScriptDialogMacroRecording(name: String): ScriptDialogMacroEngine.RecordedMacroDraft? = finishScriptDialogMacroRecordingInternal(name)

    fun startScriptDialogMacroReplay(
        macroName: String,
        steps: List<ScriptDialogMacroStep>,
        activeDialog: ScriptDialog,
    ) = startScriptDialogMacroReplayInternal(macroName, steps, activeDialog)

    fun cancelScriptDialogMacroReplay() = cancelScriptDialogMacroReplayInternal()

    fun clearScriptDialogMacroReplayStatus() = clearScriptDialogMacroReplayStatusInternal()

    fun isTouchGrabActive(localId: Long): Boolean = synchronized(touchGrabLock) {
        activeTouchGrab?.localId == localId
    }

    fun queryRlvaTouchReach(
        localId: Long,
        position: Vec3 = Vec3.ZERO,
        rlvaEnabled: Boolean = rlva.enabled,
    ): RlvaTouchReach = queryRlvaTouchReachImpl(localId, position, rlvaEnabled)
    fun beginTouchObject(
        localId: Long,
        faceIndex: Int,
        position: Vec3,
        uv: Vec3,
        st: Vec3,
        normal: Vec3 = Vec3.ZERO,
        binormal: Vec3 = Vec3.ZERO,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean = beginTouchObjectImpl(localId, faceIndex, position, uv, st, normal, binormal, nowMs)
    fun updateTouchObject(
        localId: Long,
        faceIndex: Int,
        position: Vec3,
        uv: Vec3,
        st: Vec3,
        normal: Vec3 = Vec3.ZERO,
        binormal: Vec3 = Vec3.ZERO,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean = updateTouchObjectImpl(localId, faceIndex, position, uv, st, normal, binormal, nowMs)
    fun endTouchObject(
        localId: Long,
        faceIndex: Int,
        position: Vec3,
        uv: Vec3,
        st: Vec3,
        normal: Vec3 = Vec3.ZERO,
        binormal: Vec3 = Vec3.ZERO,
    ): Boolean = endTouchObjectImpl(localId, faceIndex, position, uv, st, normal, binormal)
    fun touchObject(
        localId: Long,
        faceIndex: Int,
        position: Vec3,
        uv: Vec3,
        st: Vec3,
        normal: Vec3 = Vec3.ZERO,
        binormal: Vec3 = Vec3.ZERO,
    ): Boolean = touchObjectImpl(localId, faceIndex, position, uv, st, normal, binormal)

    /** The simulator's name for an object or agent id, if one has been learned this session (object names arrive via properties). */
    fun knownName(id: UUID): String? = names[id]

    /** The simulator's name for a group UUID, if one has been learned this session. */
    fun knownGroupName(id: UUID): String? = resolveGroupNameOrNull(id)
        ?: _groupProfiles.value[id]?.name?.takeIf { it.isNotBlank() && it != "—" }

    fun requestGroupNames(ids: Collection<UUID>) = requestGroupNamesImpl(ids)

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
    ): Int = prefetchMissingObjectNamesInternal(batchSize, batchDelayMs, maxRequests, onProgress)

    fun requestAgentName(id: UUID) = requestAgentNameImpl(id)
    fun requestObjectProperties(localId: Long, fullId: UUID? = null, force: Boolean = false) = requestObjectPropertiesImpl(localId, fullId, force)
    fun objectPropertiesFor(localId: Long, fullId: UUID? = null): ObjectPropertiesInfo? = objectPropertiesForImpl(localId, fullId)

    /**
     * Immediately publish any coalesced object metadata (`objectProperties`, `knownNames`,
     * `avatarNames`, `objectOwners`, `groupOwnedObjects`) and dispatch batched owner/group
     * name lookups. Invoked automatically on the coalescing window and on session logout;
     * also callable from deterministic unit tests.
     */
    fun flushPendingObjectMetadata() {
        flushPendingObjectMetadata(fromScheduledJob = false)
    }

    fun flushPendingGroupRosters() = flushPendingGroupRostersImpl()
    fun refreshBalance() = refreshBalanceImpl()
    fun isSameRegionDestination(regionName: String): Boolean = isSameRegionDestinationImpl(regionName)
    fun teleportLocal(x: Float, y: Float, z: Float, recordHistory: Boolean = true): Boolean = teleportLocalImpl(x, y, z, recordHistory)
    fun teleportByRegionHandle(
        regionHandle: Long,
        x: Float,
        y: Float,
        z: Float,
        destinationLabel: String = "Map Destination",
        recordHistory: Boolean = true,
    ): Boolean = teleportByRegionHandleImpl(regionHandle, x, y, z, destinationLabel, recordHistory)
    fun teleportToAvatar(targetId: UUID): Boolean = teleportToAvatarImpl(targetId)
    fun teleportBack(): Boolean = teleportBackImpl()
    fun teleportForward(): Boolean = teleportForwardImpl()
    fun teleportToHistoryEntry(entry: TeleportHistoryEntry): Boolean = teleportToHistoryEntryImpl(entry)
    suspend fun teleport(regionName: String, x: Float = 128f, y: Float = 128f, z: Float = 30f) = teleportImpl(regionName, x, y, z)
    fun teleportHome() = teleportHomeImpl()
    // ---- Auto-Pilot Walk-To & Follow Avatar (Lumiya parity) ------------------------------------

    fun startFollowAvatar(targetId: UUID, targetName: String? = null, stopDistanceMeters: Float = 2.5f): Boolean = startFollowAvatarImpl(targetId, targetName, stopDistanceMeters)
    fun startAutoPilotTo(
        x: Float,
        y: Float,
        z: Float? = null,
        label: String? = null,
        stopDistanceMeters: Float = 2.0f,
        announce: Boolean = true,
    ): Boolean = startAutoPilotToImpl(x, y, z, label, stopDistanceMeters, announce)
    fun stopAutoPilot(reason: String? = null) = stopAutoPilotImpl(reason)

    suspend fun cancelConnection(preserveReconnectState: Boolean = false) = cancelConnectionImpl(preserveReconnectState)
    suspend fun logout() = logoutImpl()

    /** Active outgoing LookAt privacy policy (`dontSendLookAtToOthers`, `dontSendAnyLookAt`). */
    val lookAtPrivacyPolicy: StateFlow<LookAtPrivacyPolicy> = _lookAtPrivacyPolicy.asStateFlow()

    /** Bounded, expiration-pruned list of active incoming `EffectLookAt` targets per source avatar. */
    val lookAtTargets: StateFlow<List<LookAtTargetState>> = _lookAtTargets.asStateFlow()

    fun setLookAtPrivacyPolicy(policy: LookAtPrivacyPolicy) = setLookAtPrivacyPolicyImpl(policy)
    fun pruneExpiredLookAtTargets(nowMs: Long = clock()) = pruneExpiredLookAtTargetsImpl(nowMs)

    // Lock order: sitStateLock -> autoPilotLock. Never call stepAutoPilot() while holding autoPilotLock.

    /** The way the avatar faces, in radians (0 faces east); the audio listener faces the same way. */
    val bodyYawRadians: Float get() = bodyYaw

    /**
     * Throttled north-up integer compass heading (`0..359`, `0` = North, `90` = East), updated
     * only when the rounded degree changes and at most once per 100 ms.
     */
    val headingDegrees: StateFlow<Int?> get() = headingTracker.headingDegrees

    fun updateCameraPose(eye: Vec3, center: Vec3, up: Vec3 = Vec3(0f, 0f, 1f)) = updateCameraPoseImpl(eye, center, up)

    /** Current configured foreground draw distance in meters (unclamped by background pause). */
    val configuredDrawDistanceMeters: Float get() = agentUpdateCoordinator.drawDistanceMeters

    fun updateDrawDistance(meters: Float) = updateDrawDistanceImpl(meters)
    fun setFlying(enabled: Boolean) = setFlyingImpl(enabled)
    fun haltMovement() = haltMovementImpl()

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
    ) = setMovementImpl(forward, strafe, up, yaw, fly, fast, turn, mouselook, fromAutoPilot, primaryFire, cameraHeadingOnly)

    // Leaf lock (order: sitStateLock -> autoPilotLock -> agentUpdateSendLock -> Circuit.sendLock)
    // serializing AgentUpdate snapshot/flag reads with root/child circuit transmission so an
    // earlier agentUpdateLoop() snapshot cannot overtake a newer state transition on the wire.

    internal val udpInventoryPacketSender = inventoryState.udpInventoryPacketSender
    internal val cofCoordinator = appearanceState.cofCoordinator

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

        /** Default upper bound (ms) when awaiting initial server `AgentWearablesUpdate` sync. */
        const val DEFAULT_WEARABLES_SYNC_TIMEOUT_MS = 8_000L

        /** Default upper bound (ms) for awaiting post-wake keepalive loops and UDP send-queue drain. */
        const val DEFAULT_BACKGROUND_HEARTBEAT_TIMEOUT_MS = 3_500L

        /** Maximum tracked incoming `EffectLookAt` targets retained simultaneously (LRU-evicted). */
        const val MAX_TRACKED_LOOKAT_TARGETS = 64

        /** Staleness window (ms) after which unrefreshed incoming LookAt targets expire. */
        const val LOOKAT_TARGET_EXPIRY_MS = 15_000L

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

        /** Maximum number of folder IDs batched into a single `FetchInventoryDescendents2` POST. */
        const val INVENTORY_FETCH_BATCH_SIZE = 12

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
        const val MAX_RESOLVED_LURES = 64
        const val MAX_FRIEND_LOCATION_CACHE_ENTRIES = 256
        const val FRIEND_LOCATION_STALE_TTL_MS = 30_000L
        const val AUTO_FIND_AGENT_MAX_BATCH_SIZE = 4
        const val AUTO_FIND_AGENT_MIN_BATCH_INTERVAL_MS = 2_000L

        /** Minimum interval between ObjectGrabUpdate packets (50ms = max 20 updates/sec). */
        const val TOUCH_GRAB_UPDATE_MIN_INTERVAL_MS = 50L
    }

    fun setPocketModeEnabled(enabled: Boolean) = setPocketModeEnabledImpl(enabled)
    fun onBackgroundHeartbeat() = onBackgroundHeartbeatImpl()
    suspend fun onBackgroundHeartbeatAndFlush(
        timeoutMs: Long = DEFAULT_BACKGROUND_HEARTBEAT_TIMEOUT_MS,
    ) = onBackgroundHeartbeatAndFlushImpl(timeoutMs)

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
            sendActiveThrottleToAllCircuits()
        }
    }

    fun setForeground(inForeground: Boolean) = setForegroundImpl(inForeground)

    /** Alias of [setForeground] for foreground visibility trackers. */
    fun setAppForeground(inForeground: Boolean) = setForeground(inForeground)

    fun completePendingBackgroundPause() = completePendingBackgroundPauseImpl()

    /** True when the current region advertises `SendUserReportWithScreenshot` for screenshot-backed abuse reports. */
    fun hasAbuseReportScreenshotCapability(): Boolean = _state.value == ConnectionState.CONNECTED &&
        !_capabilities.value["SendUserReportWithScreenshot"].isNullOrBlank()

    suspend fun submitAbuseReport(request: AbuseReportRequest): AbuseReportResult = submitAbuseReportImpl(request)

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

    fun hydrateChatHistory(entries: List<ChatEntry>) = hydrateChatHistoryImpl(entries)
    fun hydrateGroupChatHistory(byGroup: Map<UUID, List<GroupChatEntry>>) = hydrateGroupChatHistoryImpl(byGroup)
    fun clearHistoricalChat() = clearHistoricalChatImpl()
    fun clearRetainedChat() = clearRetainedChatImpl()
    fun appendSystemMessage(text: String) = appendSystemMessageImpl(text)

    // Reflection-accessible JVM delegators preserved for :core and :app unit tests.
    @Suppress("unused")
    @JvmName("scheduleScriptRunningQueries")
    private fun scheduleScriptRunningQueriesReflect(objectId: UUID, items: List<TaskInventoryItem>) = scheduleScriptRunningQueries(objectId, items)

    @Suppress("unused")
    @JvmName("resetSessionState")
    private fun resetSessionStateReflect() = resetSessionState()

    @Suppress("unused")
    @JvmName("startCaps")
    private fun startCapsReflect(seed: String, preserveEnvironment: Boolean = false, reuseExistingCaps: Boolean = false) = startCaps(seed, preserveEnvironment, reuseExistingCaps)

    @Suppress("unused")
    @JvmName("onMessage")
    private fun onMessageReflect(rx: Received, allowMovementRetry: Boolean = true) = onMessage(rx, allowMovementRetry)

    @Suppress("unused")
    @JvmName("sendAgentSetAppearance")
    private fun sendAgentSetAppearanceReflect(visualParams: ByteArray? = null) = sendAgentSetAppearance(visualParams)

    @Suppress("unused")
    @JvmName("selfAvatarBoundingSize")
    private fun selfAvatarBoundingSizeReflect(visualParams: ByteArray? = null): app.linkpoint.core.scene.Vec3 = selfAvatarBoundingSize(visualParams)

    @Suppress("unused")
    @JvmName("resolveWearableTargetFolderId")
    private fun resolveWearableTargetFolderIdReflect(isBodyPart: Boolean, targetFolderId: UUID? = null): UUID = resolveWearableTargetFolderId(isBodyPart, targetFolderId)

    @Suppress("unused")
    @JvmName("reconcileAttachmentLifecycle")
    private fun reconcileAttachmentLifecycleReflect() = reconcileAttachmentLifecycle()

    @Suppress("unused")
    @JvmName("applyMuteEntries")
    private fun applyMuteEntriesReflect(entries: List<MuteEntry>, persistToCache: Boolean) = applyMuteEntries(entries, persistToCache)

    @Suppress("unused")
    @JvmName("sendAgentUpdate")
    private fun sendAgentUpdateReflect(includeChildrenWhenPaused: Boolean = false) = sendAgentUpdate(includeChildrenWhenPaused)

    @Suppress("unused")
    @JvmName("fetchEnvironmentOnce")
    private suspend fun fetchEnvironmentOnceReflect(base: String, parcelLocalId: Int?, generation: Int) = fetchEnvironmentOnce(base, parcelLocalId, generation)

    @Suppress("unused")
    @JvmName("sendActiveThrottleToAllCircuits")
    private fun sendActiveThrottleToAllCircuitsReflect() = sendActiveThrottleToAllCircuits()

    @Suppress("unused")
    @JvmName("uploadLegacyBakedTexture")
    private suspend fun uploadLegacyBakedTextureReflect(j2kBytes: ByteArray, uploadSemaphore: kotlinx.coroutines.sync.Semaphore): UUID? = uploadLegacyBakedTexture(j2kBytes, uploadSemaphore)

    @Suppress("unused")
    @JvmName("syncAgentPauseOnConnected")
    private fun syncAgentPauseOnConnectedReflect() = syncAgentPauseOnConnected()

    @Suppress("unused")
    @JvmName("syncAgentPauseOnConnected")
    private fun syncAgentPauseOnConnectedReflect(immediateBackgroundPause: Boolean, syncPresence: Boolean = true) = syncAgentPauseOnConnected(immediateBackgroundPause, syncPresence)
}
