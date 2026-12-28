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
import app.linkpoint.core.tools.LovenseEngine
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

/**
 * Immutable originating session identity bound to a [ViewerSession] connection epoch.
 *
 * Retained alongside `_inventory` until inventory resets so `onBeforeInventoryReset` and
 * `onNotecardCached` callbacks never guess ownership from mutable host preferences.
 */
data class SessionInventoryScope(
    val gridKey: String,
    val residentName: String,
    val agentId: UUID?,
    val connectionGeneration: Long,
)

/**
 * Payload emitted by [ViewerSession.onBeforeInventoryReset] containing the retained
 * [InventoryState] snapshot and the immutable [SessionInventoryScope] it originated from.
 */
data class InventoryResetSnapshot(
    val inventory: InventoryState,
    val originScope: SessionInventoryScope?,
)

/**
 * Payload emitted by [ViewerSession.onNotecardCached] when a notecard asset is read from the
 * local disk cache, downloaded from `ViewerAsset`, or uploaded via `UpdateNotecardAgentInventory`.
 */
data class CachedNotecardEvent(
    val assetId: UUID,
    val originScope: SessionInventoryScope?,
    val fromLocalCache: Boolean,
)

class ViewerSession private constructor(
    internal val http: Http,
    internal val scope: CoroutineScope,
    internal val circuitFactory: ((CoroutineScope, String, Int) -> Circuit)?,
    internal val socks5ProxyProvider: () -> app.linkpoint.core.net.Socks5ProxyEndpoint?,
    internal val clock: () -> Long,
    internal val handshakeTimeoutMs: Long,
    internal val silenceTimeoutMs: Long,
    internal val watchdogIntervalMs: Long,
    internal val parcelMediaAutoPlayEnabled: () -> Boolean,
    internal val tentativeAutoPlay: () -> Boolean,
    internal val mirrorScriptDebugToLocalChat: () -> Boolean,
    internal val mirrorObjectChatToLocalChat: () -> Boolean,
    internal val gesturesEnabled: () -> Boolean,
    internal val defaultCreationPermissions: () -> DefaultCreationPermissions,
    internal val muteCacheStore: MuteCacheStore,
    internal val notificationStore: NotificationStore,
    internal val assetDiskCache: DiskByteCache?,
    internal val textureDiskCache: DiskByteCache?,
    internal val networkMonitor: NetworkMonitor?,
    internal val errorRecoveryManager: ErrorRecoveryManager?,
    internal val teleportTimeoutMs: Long,
    internal val reconnectProbeMs: Long,
    internal val eventQueueBaseBackoffMs: Long,
    internal val monotonicClock: () -> Long,
    internal val pingIntervalMs: Long,
    internal val pingTimeoutMs: Long,
    internal val maxMissedPings: Int,
    internal val backgroundPauseDelayMs: Long,
    internal val foregroundIdleUpdateIntervalMs: Long,
    internal val backgroundIdleUpdateIntervalMs: Long,
    internal val agentUpdateIdleIntervalMs: Long,
    internal val agentUpdatePausedIntervalMs: Long,
    internal val appearanceBakeDebounceMs: Long,
    internal val appearanceBakeRetryBaseDelayMs: Long,
    internal val isGroupMuted: (UUID) -> Boolean,
    internal val meanCollisionCooldownMs: Long,
    internal val endpointPolicy: EndpointPolicy,
    initialDisplayNameFormat: DisplayNameFormat,
    internal val objectMetadataFlushWindowMs: Long,
    internal val groupRosterFlushWindowMs: Long,
    internal val mapStateFlushWindowMs: Long,
    internal val settleDelay: suspend (Long) -> Unit,
    internal val backgroundPauseDelay: suspend (Long) -> Unit,
    internal val oneShotAnimationDelay: suspend (Long) -> Unit,
    internal val udpUploadTimeoutMs: Long,
    internal val udpXferRetryIntervalMs: Long,
    internal val udpXferMaxRetries: Int,
    internal val udpTransferTimeoutMs: Long,
    internal val udpImageTimeoutMs: Long,
    internal val eventQueueMinHeldPollMs: Long,
    internal val eventQueueStaleTimeoutMs: Long,
    internal val maxEventQueueWatchdogRecoveries: Int,
    internal val arrivalGraceMs: Long,
    internal val teleportRetryDelayMs: Long,
    internal val sitTransitionGraceMs: Long,
    internal val inventoryUpdateConfirmTimeoutMs: Long,
    internal val movementRetryIntervalMs: Long,
    deviceTier: DeviceTier,
    inventoryMaxLoadedItems: Int,
    inventoryMaxLoadedFolders: Int,
    maxKnownInventoryIds: Int,
    maxChatEntries: Int,
    maxGroupChatPerSession: Int,
    maxRetainedGroupChatSessions: Int,
    maxRetainedConferenceChatSessions: Int,
    maxTotalGroupAndConferenceChatEntries: Int,
    maxMediaFrameQueueBytes: Long,
    logoutTimeoutMs: Long,
    internal val presenceNoticeFormatter: PresenceNoticeFormatter,
    internal val eventQueueHttp: Http,
    initialChatOutboundOptions: ChatOutboundOptions,
    initialTypingSettings: OutgoingTypingSettings,
    val studioLocalAssets: app.linkpoint.core.image.StudioLocalAssetStore?,
    internal val onBeforeInventoryReset: ((InventoryResetSnapshot) -> Unit)?,
    internal val onNotecardCached: ((CachedNotecardEvent) -> Unit)?,
    initialLocalMeshMaxTotalBytes: Long?,
    private val runtime: ViewerSessionDelegateRuntime,
) : ViewerSessionWorldApi by runtime.world,
    ViewerSessionInventoryApi by runtime.inventory,
    ViewerSessionAppearanceApi by runtime.appearance,
    ViewerSessionSocialApi by runtime.social,
    ViewerSessionMediaVoiceApi by runtime.mediaVoice,
    ViewerSessionBuildStudioApi by runtime.buildStudio {
    init {
        runtime.attach(this)
    }

    constructor(
        http: Http,
        scope: CoroutineScope,
        circuitFactory: ((CoroutineScope, String, Int) -> Circuit)? = null,
        socks5ProxyProvider: () -> app.linkpoint.core.net.Socks5ProxyEndpoint? = { null },
        clock: () -> Long = System::currentTimeMillis,
        handshakeTimeoutMs: Long = 30_000,
        silenceTimeoutMs: Long = 60_000,
        watchdogIntervalMs: Long = BackgroundPowerProfile.FOREGROUND_WATCHDOG_INTERVAL_MS,
        /**
         * Object-media auto-play settings (design §6, Phase 5): the viewer's
         * ParcelMediaAutoPlayEnable / MediaTentativeAutoPlay, both default 1 in
         * settings.xml. Wired from Prefs by ViewerHost; the defaults keep the
         * session usable standalone.
         */
        parcelMediaAutoPlayEnabled: () -> Boolean = { true },
        tentativeAutoPlay: () -> Boolean = { true },
        mirrorScriptDebugToLocalChat: () -> Boolean = { false },
        mirrorObjectChatToLocalChat: () -> Boolean = { true },
        gesturesEnabled: () -> Boolean = { true },
        defaultCreationPermissions: () -> DefaultCreationPermissions = { DefaultCreationPermissions.DEFAULT },
        muteCacheStore: MuteCacheStore = InMemoryMuteCacheStore(),
        notificationStore: NotificationStore = InMemoryNotificationStore(),
        assetDiskCache: DiskByteCache? = null,
        textureDiskCache: DiskByteCache? = null,
        networkMonitor: NetworkMonitor? = null,
        errorRecoveryManager: ErrorRecoveryManager? = null,
        teleportTimeoutMs: Long = 45_000L,
        reconnectProbeMs: Long = 3_000L,
        eventQueueBaseBackoffMs: Long = 1_000L,
        monotonicClock: () -> Long = { System.nanoTime() / 1_000_000L },
        pingIntervalMs: Long = DEFAULT_PING_INTERVAL_MS,
        pingTimeoutMs: Long = 5_000L,
        maxMissedPings: Int = 3,
        backgroundPauseDelayMs: Long = 10_000L,
        foregroundIdleUpdateIntervalMs: Long = AGENT_UPDATE_IDLE_MS,
        backgroundIdleUpdateIntervalMs: Long = BackgroundPowerProfile.BACKGROUND_IDLE_AGENT_UPDATE_INTERVAL_MS,
        agentUpdateIdleIntervalMs: Long = foregroundIdleUpdateIntervalMs,
        agentUpdatePausedIntervalMs: Long = backgroundIdleUpdateIntervalMs,
        appearanceBakeDebounceMs: Long = AppearanceBakeCoordinator.DEFAULT_DEBOUNCE_MS,
        appearanceBakeRetryBaseDelayMs: Long = AppearanceBakeCoordinator.DEFAULT_RETRY_BASE_DELAY_MS,
        isGroupMuted: (UUID) -> Boolean = { false },
        meanCollisionCooldownMs: Long = DEFAULT_MEAN_COLLISION_COOLDOWN_MS,
        endpointPolicy: EndpointPolicy = EndpointPolicy.PUBLIC_ONLY,
        initialDisplayNameFormat: DisplayNameFormat = DisplayNameFormat.DEFAULT,
        objectMetadataFlushWindowMs: Long = OBJECT_METADATA_FLUSH_WINDOW_MS,
        groupRosterFlushWindowMs: Long = OBJECT_METADATA_FLUSH_WINDOW_MS,
        mapStateFlushWindowMs: Long = MAP_STATE_FLUSH_WINDOW_MS,
        settleDelay: suspend (Long) -> Unit = { delay(it) },
        backgroundPauseDelay: suspend (Long) -> Unit = { delay(it) },
        oneShotAnimationDelay: suspend (Long) -> Unit = { delay(it) },
        udpUploadTimeoutMs: Long = UdpAssetUploader.DEFAULT_UPLOAD_TIMEOUT_MS,
        udpXferRetryIntervalMs: Long = UdpAssetUploader.DEFAULT_XFER_RETRY_INTERVAL_MS,
        udpXferMaxRetries: Int = UdpAssetUploader.DEFAULT_XFER_MAX_RETRIES,
        udpTransferTimeoutMs: Long = DEFAULT_UDP_TRANSFER_TIMEOUT_MS,
        udpImageTimeoutMs: Long = DEFAULT_UDP_IMAGE_TIMEOUT_MS,
        eventQueueMinHeldPollMs: Long = EventQueue.DEFAULT_MIN_HELD_POLL_MS,
        eventQueueStaleTimeoutMs: Long = DEFAULT_EVENT_QUEUE_STALE_TIMEOUT_MS,
        maxEventQueueWatchdogRecoveries: Int = DEFAULT_MAX_EVENT_QUEUE_WATCHDOG_RECOVERIES,
        arrivalGraceMs: Long = ARRIVAL_GRACE_MS,
        teleportRetryDelayMs: Long = TELEPORT_RETRY_DELAY_MS,
        sitTransitionGraceMs: Long = SIT_TRANSITION_GRACE_MS,
        inventoryUpdateConfirmTimeoutMs: Long = DEFAULT_INVENTORY_UPDATE_CONFIRM_TIMEOUT_MS,
        movementRetryIntervalMs: Long = DEFAULT_MOVEMENT_RETRY_INTERVAL_MS,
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
        presenceNoticeFormatter: PresenceNoticeFormatter = PresenceNoticeFormatter.Default,
        eventQueueHttp: Http = http,
        initialChatOutboundOptions: ChatOutboundOptions = ChatOutboundOptions.DEFAULT,
        initialTypingSettings: OutgoingTypingSettings = OutgoingTypingSettings.DEFAULT,
        studioLocalAssets: app.linkpoint.core.image.StudioLocalAssetStore? = null,
        onBeforeInventoryReset: ((InventoryResetSnapshot) -> Unit)? = null,
        onNotecardCached: ((CachedNotecardEvent) -> Unit)? = null,
        initialLocalMeshMaxTotalBytes: Long? = null,
    ) : this(
        http = http,
        scope = scope,
        circuitFactory = circuitFactory,
        socks5ProxyProvider = socks5ProxyProvider,
        clock = clock,
        handshakeTimeoutMs = handshakeTimeoutMs,
        silenceTimeoutMs = silenceTimeoutMs,
        watchdogIntervalMs = watchdogIntervalMs,
        parcelMediaAutoPlayEnabled = parcelMediaAutoPlayEnabled,
        tentativeAutoPlay = tentativeAutoPlay,
        mirrorScriptDebugToLocalChat = mirrorScriptDebugToLocalChat,
        mirrorObjectChatToLocalChat = mirrorObjectChatToLocalChat,
        gesturesEnabled = gesturesEnabled,
        defaultCreationPermissions = defaultCreationPermissions,
        muteCacheStore = muteCacheStore,
        notificationStore = notificationStore,
        assetDiskCache = assetDiskCache,
        textureDiskCache = textureDiskCache,
        networkMonitor = networkMonitor,
        errorRecoveryManager = errorRecoveryManager,
        teleportTimeoutMs = teleportTimeoutMs,
        reconnectProbeMs = reconnectProbeMs,
        eventQueueBaseBackoffMs = eventQueueBaseBackoffMs,
        monotonicClock = monotonicClock,
        pingIntervalMs = pingIntervalMs,
        pingTimeoutMs = pingTimeoutMs,
        maxMissedPings = maxMissedPings,
        backgroundPauseDelayMs = backgroundPauseDelayMs,
        foregroundIdleUpdateIntervalMs = foregroundIdleUpdateIntervalMs,
        backgroundIdleUpdateIntervalMs = backgroundIdleUpdateIntervalMs,
        agentUpdateIdleIntervalMs = agentUpdateIdleIntervalMs,
        agentUpdatePausedIntervalMs = agentUpdatePausedIntervalMs,
        appearanceBakeDebounceMs = appearanceBakeDebounceMs,
        appearanceBakeRetryBaseDelayMs = appearanceBakeRetryBaseDelayMs,
        isGroupMuted = isGroupMuted,
        meanCollisionCooldownMs = meanCollisionCooldownMs,
        endpointPolicy = endpointPolicy,
        initialDisplayNameFormat = initialDisplayNameFormat,
        objectMetadataFlushWindowMs = objectMetadataFlushWindowMs,
        groupRosterFlushWindowMs = groupRosterFlushWindowMs,
        mapStateFlushWindowMs = mapStateFlushWindowMs,
        settleDelay = settleDelay,
        backgroundPauseDelay = backgroundPauseDelay,
        oneShotAnimationDelay = oneShotAnimationDelay,
        udpUploadTimeoutMs = udpUploadTimeoutMs,
        udpXferRetryIntervalMs = udpXferRetryIntervalMs,
        udpXferMaxRetries = udpXferMaxRetries,
        udpTransferTimeoutMs = udpTransferTimeoutMs,
        udpImageTimeoutMs = udpImageTimeoutMs,
        eventQueueMinHeldPollMs = eventQueueMinHeldPollMs,
        eventQueueStaleTimeoutMs = eventQueueStaleTimeoutMs,
        maxEventQueueWatchdogRecoveries = maxEventQueueWatchdogRecoveries,
        arrivalGraceMs = arrivalGraceMs,
        teleportRetryDelayMs = teleportRetryDelayMs,
        sitTransitionGraceMs = sitTransitionGraceMs,
        inventoryUpdateConfirmTimeoutMs = inventoryUpdateConfirmTimeoutMs,
        movementRetryIntervalMs = movementRetryIntervalMs,
        deviceTier = deviceTier,
        inventoryMaxLoadedItems = inventoryMaxLoadedItems,
        inventoryMaxLoadedFolders = inventoryMaxLoadedFolders,
        maxKnownInventoryIds = maxKnownInventoryIds,
        maxChatEntries = maxChatEntries,
        maxGroupChatPerSession = maxGroupChatPerSession,
        maxRetainedGroupChatSessions = maxRetainedGroupChatSessions,
        maxRetainedConferenceChatSessions = maxRetainedConferenceChatSessions,
        maxTotalGroupAndConferenceChatEntries = maxTotalGroupAndConferenceChatEntries,
        maxMediaFrameQueueBytes = maxMediaFrameQueueBytes,
        logoutTimeoutMs = logoutTimeoutMs,
        presenceNoticeFormatter = presenceNoticeFormatter,
        eventQueueHttp = eventQueueHttp,
        initialChatOutboundOptions = initialChatOutboundOptions,
        initialTypingSettings = initialTypingSettings,
        studioLocalAssets = studioLocalAssets,
        onBeforeInventoryReset = onBeforeInventoryReset,
        onNotecardCached = onNotecardCached,
        initialLocalMeshMaxTotalBytes = initialLocalMeshMaxTotalBytes,
        runtime = ViewerSessionDelegateRuntime(),
    )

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

    @Volatile internal var inventoryOriginScope: SessionInventoryScope? = null

    @Volatile internal var seedCapabilityConsumed: Boolean = false

    @Volatile internal var sessionIdBacking: UUID? = null

    @Volatile internal var cachedInventoryAisUrl: String? = null

    @Volatile internal var cachedInventoryRepo: InventoryRepository? = null

    @Volatile internal var inventoryRepoOverrideForTest: InventoryRepository? = null

    @Volatile internal var localHoverHeightOverride: Float? = null

    @Volatile internal var teleportProtocolStage: TeleportProtocolStage = TeleportProtocolStage.IDLE

    @Volatile
    internal var chatOutboundOptionsBacking: ChatOutboundOptions = initialChatOutboundOptions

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

    internal val agentUpdateCompletedCycles: Flow<Long>
        get() = _agentUpdateCycleProgress.map { it.completed }

    init {
        startDerivedInventoryObserver()
    }

    val appearanceBakeCoordinator: AppearanceBakeCoordinator = createAppearanceBakeCoordinator()

    /** 64x64 region parcel boundary, ownership, and restricted-parcel overlay grid (4m x 4m cells) for 3D and minimap rendering. */
    val parcelOverlayState = ParcelOverlayRenderGrid()

    fun activeOverheadChatUtterances(
        nowMs: Long = clock(),
        maxAgeMs: Long = OverheadChatBuffer.DEFAULT_FADE_DURATION_MS,
        includeObjects: Boolean = false,
    ): Map<UUID, List<OverheadChatUtterance>> = activeOverheadChatUtterancesImpl(nowMs, maxAgeMs, includeObjects)

    /** Coordinates Avatar Health recovery actions (stop animations, revoke permissions, refresh attachments, rebake). */
    val avatarHealthCoordinator: AvatarHealthCoordinator by lazy { createAvatarHealthCoordinator() }

    fun updateTypingSettings(
        playTypingAnimation: Boolean = typingSettingsBacking.playTypingAnimation,
        sendLocalTypingIndicators: Boolean = typingSettingsBacking.sendLocalTypingIndicators,
        sendImTypingIndicators: Boolean = typingSettingsBacking.sendImTypingIndicators,
    ) = updateTypingSettingsImpl(playTypingAnimation, sendLocalTypingIndicators, sendImTypingIndicators)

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

    /** Opt-in RLVa (RestrainedLove Viewer API) engine — disabled by default in Settings. */
    override val rlva: RlvaEngine = RlvaEngine(enabled = false)

    /**
     * Opt-in Lovense Standard API bridge — disabled by default; when disabled, OwnerSay
     * payloads are ordinary object chat and no local network traffic occurs.
     */
    val lovense: LovenseEngine = createLovenseEngine()

    /**
     * Firestorm-compatible LSL Client Bridge controller for Flight Assist (up to 4096m) and
     * anti-push MoveLock over the deterministic negative bridge channel (never channel 0).
     */
    val lslBridge: LslClientBridgeController = createLslBridgeController()

    fun recordRlvaRejectedOwnerCommand(
        objectId: UUID,
        objectName: String,
        ownerId: UUID,
        rawMessage: String,
        timestampMs: Long = clock(),
    ) = recordRlvaRejectedOwnerCommandInternal(objectId, objectName, ownerId, rawMessage, timestampMs)

    internal var logoutTimeoutMs: Long = logoutTimeoutMs

    /** Cached EEP Settings asset (`AssetType = 56`) fetcher backed by `ViewerAsset` (`?settings_id=<uuid>`). */
    val settingsAssets: SettingsAssetFetcher = createSettingsAssetFetcher()

    init {
        startFavoriteLandmarksResolver()
    }

    /**
     * WebRTC voice (U-10): the gate, the active channel and its participants.
     * The app installs a platform engine on it (`voice.engine`) and calls
     * `voice.joinLocal()` / `voice.leave()`; until an engine is installed,
     * joins fail cleanly. No WebRTC native code lives in this core (U-32).
     */
    override val voice: app.linkpoint.core.voice.VoiceController = createVoiceController()

    typealias ChatSessionRequestResult = app.linkpoint.core.ChatSessionRequestResult

    /** Objects of the current region, kept up to date from the simulator's object messages. */
    val scene = SceneStore(selfIdProvider = { agentIdBacking })

    /** Session-scoped client-only Local Textures & PBR Materials (Firestorm parity) for zero-L$ prim preview. */
    val localTextures = createLocalTextureRegistry()

    val localMeshes = app.linkpoint.core.scene.LocalMeshRegistry.forDeviceTier(
        deviceTier = deviceTier,
        maxTotalBytesCap = initialLocalMeshMaxTotalBytes,
    ) { restoreLocalMeshObjects(it) }

    /** Terrain heights of the current region, filled in as LayerData arrives. */
    val heightmap = Heightmap()

    internal val gestureHandler = ViewerSessionGestureHandler(this)

    internal val materialHandler = ViewerSessionMaterialHandler(this)

    internal val directorySearchHandler = ViewerSessionDirectorySearchHandler(this)

    /** True when the current grid exposes AISv3 (`InventoryAPIv3`) and category thumbnail PATCHes are enabled. */
    val isAisThumbnailSupported: Boolean
        get() {
            val aisUrl = _capabilities.value["InventoryAPIv3"]?.takeIf { it.isNotBlank() }
            return aisUrl != null && inventoryRepository().isCategoryThumbnailSupported
        }

    @JvmName("copyInventoryItemIdsBatchAsync")
    suspend fun copyInventoryItemsBatchAsync(
        itemIds: List<UUID>,
        targetFolderId: UUID,
    ): InventoryCopyBatchResult = copyInventoryItemsBatchAsyncImpl(itemIds, targetFolderId)

    /** Side-effect-free result of evaluating RLVa touch eligibility and reachability. */
    typealias RlvaTouchReach = app.linkpoint.core.RlvaTouchReach

    /** Side-effect-free result of evaluating RLVa sit eligibility and reachability (`@sit=n`, `@sittp`, `@unsit=n`). */
    typealias RlvaSitReach = app.linkpoint.core.RlvaSitReach

    internal val hoverHeightSync = ViewerSessionHoverHeightSync(this)

    internal val agentLanguageCoordinator = ViewerSessionAgentLanguageCoordinator(this)

    internal val agentLanguageJob: Job? get() = agentLanguageCoordinator.activeJob

    internal val uploadScopeTracker = ViewerSessionAssetUploadScope(this)

    /**
     * Slot-scoped appearance draft invalidation event emitted when individual wearable slots are
     * worn, taken off, or partially updated without a full outfit replacement or session reset.
     */
    typealias AppearanceSlotInvalidation = app.linkpoint.core.AppearanceSlotInvalidation

    @Volatile override var allowNoCopyRezRestoreToWorld: Boolean = false

    internal val simTelemetryLock = Any()

    /** No guessed parcel membership: require a complete standard-region bitmap and current agent position. */
    fun currentParcelBudgetScope(): ParcelBudgetScope? {
        if (_state.value != ConnectionState.CONNECTED) return null
        val resident = selfId ?: return null
        val regionInfo = _region.value ?: return null
        if (regionInfo.regionSizeX != 256f || regionInfo.regionSizeY != 256f) return null
        val info = _parcel.value ?: return null
        if (info.localId < 0) return null
        val footprint = info.budgetFootprint ?: return null
        val position = _agentPosition.value ?: return null
        if (!footprint.contains(position)) return null
        return ParcelBudgetScope(resident, regionInfo.handle, info.localId, _parcelPropertiesRevision.value, footprint)
    }

    /** Group/estate authority for individual return categories is not established by canManageParcel. */
    fun canReturnParcelBudgetObjects(scope: ParcelBudgetScope): Boolean {
        val info = _parcel.value ?: return false
        return currentParcelBudgetScope() == scope && info.ownerId == scope.agentId &&
            !info.isGroupOwned && !info.ownerIsGroup
    }

    /** Revalidate the immutable confirmation target; do not use the generic missing-object fallback. */
    fun returnParcelBudgetObject(scope: ParcelBudgetScope, localId: Long, fullId: UUID): Boolean {
        if (!canReturnParcelBudgetObjects(scope)) return false
        val obj = scene.get(localId) ?: return false
        if (obj.fullId != fullId || !scope.containsRoot(obj) || scene.attachmentRoot(obj) != null) return false
        if (!canReturnParcelBudgetObjects(scope)) return false
        return returnObjectCheckedImpl(localId, scope, fullId)
    }

    /** Opaque generation for UI cache publication; never exposes session credentials. */
    fun groupNoticeDigestConnectionToken(): Long? = groupNoticeDigestConnectionGeneration.get().takeIf { state.value == ConnectionState.CONNECTED && !isTearingDown && circuit != null }

    /** A short-lived, simulator- and resident-bound handle for a confirmed bulk task transfer. */
    interface TaskInventoryTransferFence {
        fun isCurrent(): Boolean
        fun copyToFolder(folderId: UUID, itemId: UUID): Boolean
    }

    fun captureTaskInventoryTransferFence(localId: Long, objectId: UUID): TaskInventoryTransferFence? = captureTaskInventoryTransferFenceImpl(localId, objectId)

    /** Explicit viewer-owned gesture/Play in World animation; opt in to one-shot expiry. */
    fun sendOneShotAnimation(animationId: UUID) = sendAnimationsImpl(listOf(animationId to true), autoStopOneShots = true)

    /**
     * Provider for the active Firestorm-compatible LSL preprocessor configuration.
     * Defaults to disabled until wired by the viewer host.
     */
    @Volatile
    override var lslPreprocessorConfigProvider: () -> LslPreprocessorConfig = { LslPreprocessorConfig() }

    /**
     * Optional platform reader (e.g. Android SAF document tree) for local `#include` files
     * when a local include folder is configured.
     */
    @Volatile
    var lslLocalIncludeReader: (suspend (folderUri: String, includeName: String) -> String?)? = null

    suspend fun downloadTerrainRaw(
        filename: String = defaultTerrainRawFilename(),
        onProgress: (receivedBytes: Int, totalBytes: Int?) -> Unit = { _, _ -> },
    ): ByteArray = downloadTerrainRawImpl(filename, onProgress)

    suspend fun uploadTerrainRaw(
        payload: ByteArray,
        filename: String = defaultTerrainRawFilename(),
        onProgress: (sentBytes: Int, totalBytes: Int) -> Unit = { _, _ -> },
    ) = uploadTerrainRawImpl(payload, filename, onProgress)

    /** Summary of folders loaded and explicitly rejected in a `FetchInventoryDescendents2` batch fetch. */
    typealias InventoryBatchFetchResult = app.linkpoint.core.InventoryBatchFetchResult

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

    fun pruneExpiredLookAtTargets(nowMs: Long = clock()) = pruneExpiredLookAtTargetsImpl(nowMs)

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
        fun chunkObjectDetachIds(localIds: List<Long>, maxPerPacket: Int = MAX_OBJECT_DETACH_BATCH): List<List<Long>> = chunkObjectDetachIdsImpl(localIds, maxPerPacket)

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
        fun sortRegionSearchResults(blocks: Collection<MapBlockInfo>, query: String): List<MapBlockInfo> = sortRegionSearchResultsImpl(blocks, query)
        const val MAX_RESOLVED_LURES = 64
        const val MAX_FRIEND_LOCATION_CACHE_ENTRIES = 256
        const val FRIEND_LOCATION_STALE_TTL_MS = 30_000L
        const val AUTO_FIND_AGENT_MAX_BATCH_SIZE = 4
        const val AUTO_FIND_AGENT_MIN_BATCH_INTERVAL_MS = 2_000L

        /** Minimum interval between ObjectGrabUpdate packets (50ms = max 20 updates/sec). */
        const val TOUCH_GRAB_UPDATE_MIN_INTERVAL_MS = 50L
    }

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

    override val inventory: StateFlow<InventoryState> get() = inventoryState._inventory
    override val selfName: String? get() = login?.fullName
    override val selfId: UUID? get() = agentIdBacking
    override val currentCircuit: Circuit? get() = circuit
    override val currentSessionId: UUID? get() = sessionIdBacking
    override val retainedReconnectAgentId: UUID? get() = synchronized(reconnectSnapshotLock) { reconnectSnapshot?.agentId }
    override val loginTimestampSec: Long? get() = loginTimestampSecBacking
    override val eventQueueLatencyMs: Long? get() = eventQueueTelemetry.lastLatencyMs
}
