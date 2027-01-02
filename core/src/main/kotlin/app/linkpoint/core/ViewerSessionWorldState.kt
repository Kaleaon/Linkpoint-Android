package app.linkpoint.core

import app.linkpoint.core.env.EnvironmentSelection
import app.linkpoint.core.env.ParcelEnvironmentTracker
import app.linkpoint.core.env.RegionEnvironment
import app.linkpoint.core.land.LandHoldingsController
import app.linkpoint.core.login.LoginEventNotification
import app.linkpoint.core.model.*
import app.linkpoint.core.model.CategoryDefaultPermissions
import app.linkpoint.core.model.PrimPreset
import app.linkpoint.core.net.*
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.parcel.ParcelOverlaySnapshot
import app.linkpoint.core.parcel.ParcelPropertiesSessionState
import app.linkpoint.core.scene.GriefGuardCoordinator
import app.linkpoint.core.scene.MaterialWriter
import app.linkpoint.core.scene.PhysicsLocomotionResolver
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.Vec4
import app.linkpoint.core.tools.AoLocomotionState
import app.linkpoint.core.tools.MapBlockChunkScheduler
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

internal data class PendingPostRezPermissions(
    val circuit: Circuit,
    val rezTarget: Vec3,
    val preset: PrimPreset,
    val permissions: CategoryDefaultPermissions,
    val knownLocalIds: Set<Long>,
    val createdAtMs: Long,
)

/**
 * Cohesive internal state holder for world, scene, parcel, build-studio, and region state
 * owned by [ViewerSession].
 */
internal class ViewerSessionWorldState(
    private val session: ViewerSession,
    initialAlwaysFlyAfterTeleport: Boolean = false,
) {
    val pendingPostRezLock = Any()
    val pendingPostRezPermissions = ArrayDeque<PendingPostRezPermissions>()
    val appliedPostRezLocalIds = HashSet<Long>()

    @Volatile var griefGuard: GriefGuardCoordinator? = null

    val ids = AtomicLong(1)
    val pingSeq = java.util.concurrent.atomic.AtomicInteger(0)
    val pauseSerial = java.util.concurrent.atomic.AtomicInteger(0)
    val pauseLock = Any()
    val _inForeground = MutableStateFlow(true)
    val _agentPaused = MutableStateFlow(false)
    val _pocketModeEnabled = MutableStateFlow(false)
    val _guestHandoffActive = MutableStateFlow(false)
    val watchdogWake = Channel<Unit>(Channel.CONFLATED)
    val _watchdogWakeCount = MutableStateFlow(0L)
    val watchdogWakeCount: StateFlow<Long> = _watchdogWakeCount
    val _watchdogCycleProgress = MutableStateFlow(HeartbeatLoopProgress())
    val _agentUpdateLoopWakeCount = MutableStateFlow(0L)
    val agentUpdateLoopWakeCount: StateFlow<Long> = _agentUpdateLoopWakeCount
    val _agentUpdateCycleProgress = MutableStateFlow(HeartbeatLoopProgress())

    @Volatile var currentSeedCapability: String = ""

    val capsGeneration = java.util.concurrent.atomic.AtomicLong(0L)

    /** Offline IMs are fetched once per login (not per region/teleport). */
    val offlineMsgsFetched = java.util.concurrent.atomic.AtomicBoolean(false)

    /** Last successful EventQueueGet poll (clock ms); TeleportFinish arrives only via the event queue. */
    @Volatile var lastEventQueueOkAt: Long = 0L

    /** Monotonic timestamp when the current EventQueueGet polling loop started (or was last restarted). */
    @Volatile var eventQueueStartedAt: Long = 0L

    /** Consecutive MAX_FAILURES or watchdog event-queue recovery attempts with no successful poll between them. */
    @Volatile var eventQueueRecoveryAttempts: Int = 0

    /** True while an async EventQueue MAX_FAILURES restart is scheduled and waiting to call startCaps. */
    val eventQueueRecoveryPending = AtomicBoolean(false)

    /** Last acknowledged EventQueueGet event id for the current [lastEventQueueUrl], preserved across handover restarts. */
    @Volatile var lastEventQueueAck: Int? = null

    @Volatile var lastEventQueueUrl: String = ""

    @Volatile var lastEventQueueStatus: Int = 0

    @Volatile var lastEventQueueError: String = ""
    val eventQueuePollCount = AtomicLong(0)
    val eventQueueTelemetry = EventQueueTelemetryTracker()

    @Volatile var currentCircuitCode: Int = 0

    @Volatile var lastRebindStartedAt: Long = 0L
    val transportRecoveryCoordinator = TransportRecoveryCoordinator()
    var transportRecoveryJob: Job? = null
    val _state = MutableStateFlow(ConnectionState.DISCONNECTED)
    val unreadCursorLock = Any()
    val nonUnreadLocalIds = HashSet<Long>()
    var unreadLocalCount: Int = 0
    val _nearby = MutableStateFlow<List<NearbyAvatar>>(emptyList())
    val _region = MutableStateFlow<RegionInfo?>(null)
    val _accountMaturity = MutableStateFlow(AccountMaturityState())
    val _subscribedEventNotifications = MutableStateFlow<List<LoginEventNotification>>(emptyList())
    val _eventNotificationsSupported = MutableStateFlow(false)
    val _userInfo = MutableStateFlow(UserInfoState())
    val _objectOwners = MutableStateFlow<Map<UUID, UUID>>(emptyMap())

    @Volatile var activeRegionSizeX: Float = RegionInfo.DEFAULT_SIZE_METERS

    @Volatile var activeRegionSizeY: Float = RegionInfo.DEFAULT_SIZE_METERS

    /** Raw simulator messages the 3D layer subscribes to (object updates etc.). */
    val _raw = MutableSharedFlow<Received>(extraBufferCapacity = 2048, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val activeSubtreePrefetchPinCounts = HashMap<UUID, Int>()
    val pendingLayerOrderMutations: MutableSet<Any> = ConcurrentHashMap.newKeySet()
    val activeUdpTransfers = ConcurrentHashMap<UUID, PendingUdpTransfer>()
    val _parcel = MutableStateFlow<ParcelInfo?>(null)
    val _parcelPropertiesRevision = MutableStateFlow(0L)
    val _parcelOverlay = MutableStateFlow(ParcelOverlayGrid.EMPTY)
    val parcelPropertiesState = ParcelPropertiesSessionState()
    val worldInteractionRlvaGate: WorldInteractionRlvaGate by lazy {
        WorldInteractionRlvaGate(session.rlva, session.scene, session::resolveSelfAvatarAndPosition) { val _ = session._notices.tryEmit(it) }
    }
    val _parcelOverlayVersion = MutableStateFlow(0)
    val _parcelOverlaySnapshot = MutableStateFlow(ParcelOverlaySnapshot.EMPTY)
    val regionDebugConsoleStore = RegionDebugConsoleStore()
    val _experiencePermissions = MutableStateFlow<List<ExperiencePermissionPrompt>>(emptyList())
    val _agentExperiences = MutableStateFlow(AgentExperiencesState())
    val _parcelExperiences = MutableStateFlow(ParcelExperiencesState())
    val _regionExperiences = MutableStateFlow(RegionExperiencesState())
    val _groupExperiences = MutableStateFlow<Map<UUID, GroupExperiencesState>>(emptyMap())
    val experienceSummariesLock = Any()
    val experienceFetchInFlight = java.util.concurrent.ConcurrentHashMap.newKeySet<UUID>()
    val scriptControlsLock = Any()
    val scriptControlTracker = ScriptControlTracker()
    val _scriptControls = MutableStateFlow(ScriptControlState.NONE)

    @Volatile
    var manualDoNotDisturb: Boolean = false
    val _doNotDisturb = MutableStateFlow(false)
    val inFlightLinkTargetFetches = java.util.concurrent.ConcurrentHashMap.newKeySet<UUID>()
    val wearingLinkResolver = WearingLinkResolver(
        confirmedMissingItemIds = { session.confirmedMissingInventoryItemIds },
    )
    val _alwaysRun = MutableStateFlow(false)

    @Volatile var transientRunActive = false

    @Volatile var lastSentAlwaysRun = false

    @Volatile var alwaysFlyAfterTeleport: Boolean = initialAlwaysFlyAfterTeleport

    @Volatile var pendingFlyAfterTeleportArrival: Boolean = false
    val _isSeated = MutableStateFlow(false)
    val _cameraConstraintPlane = MutableStateFlow<Vec4?>(null)
    val _locomotion = MutableStateFlow(AoLocomotionState())
    val _autoAwayActive = MutableStateFlow(false)
    val _objectProperties = MutableStateFlow<Map<UUID, ObjectPropertiesInfo>>(emptyMap())
    val objectMetadataFlushScheduled = java.util.concurrent.atomic.AtomicBoolean(false)
    val objectMetadataFlushLock = Any()
    var objectMetadataFlushJob: Job? = null
    val _parcelAllowedList = MutableStateFlow<List<ParcelAccessEntry>>(emptyList())
    val _parcelObjectOwners = MutableStateFlow<List<ParcelObjectOwner>>(emptyList())
    val _parcelHighlightedLocalIds = MutableStateFlow<Set<Long>>(emptySet())
    val _parcelObjectHighlight = MutableStateFlow<ParcelObjectHighlightState?>(null)
    val scriptRunningStatesLock = Any()
    val _scriptRunningStates = MutableStateFlow<Map<Pair<UUID, UUID>, ScriptRunStatus>>(emptyMap())
    val _estateCovenant = MutableStateFlow<EstateCovenantInfo?>(null)
    val _estateAccess = MutableStateFlow(EstateAccessState())
    val _estateSettings = MutableStateFlow(EstateSettingsState())
    val landStatLock = Any()
    val landStatEntriesByKey = LinkedHashMap<String, LandStatEntry>()
    val _landStatReport = MutableStateFlow(LandStatReportState())
    val _mapServerUrl = MutableStateFlow<String?>(null)
    val mapStateFlushScheduled = java.util.concurrent.atomic.AtomicBoolean(false)
    val mapStateFlushLock = Any()
    var mapStateFlushJob: Job? = null
    var lastAutoFindAgentBatchMs: Long = 0L
    val _terrainVersion = MutableStateFlow(0)
    var maxAutoScriptRunningQueries: Int = MAX_AUTO_SCRIPT_RUNNING_QUERIES
    var scriptRunningQueryBatchSize: Int = SCRIPT_RUNNING_QUERY_BATCH_SIZE
    var scriptRunningQueryBatchDelayMs: Long = SCRIPT_RUNNING_QUERY_BATCH_DELAY_MS
    val scriptRunningQueryJobs = ConcurrentHashMap<UUID, Job>()
    val pendingTerrainDownloads = ConcurrentHashMap<String, PendingTerrainDownload>()
    var terrainRawMaxRetries: Int = UdpAssetUploader.DEFAULT_XFER_MAX_RETRIES
    val notesWaits = java.util.concurrent.ConcurrentHashMap<UUID, CompletableDeferred<String>>()
    val parcelInfoWaits = java.util.concurrent.ConcurrentHashMap<UUID, CompletableDeferred<ParcelDirectoryInfo>>()
    val eventInfoWaits = java.util.concurrent.ConcurrentHashMap<Long, CompletableDeferred<EventDirectoryInfo>>()
    val activeTitleRequests = java.util.concurrent.ConcurrentHashMap<UUID, UUID>()
    val activeRoleRequests = java.util.concurrent.ConcurrentHashMap<UUID, UUID>()
    val roleBuffers = java.util.concurrent.ConcurrentHashMap<UUID, RoleRosterBuffer>()
    val pendingLinkRequests = java.util.concurrent.ConcurrentHashMap<Long, PendingLinkRequest>()
    val _environment = MutableStateFlow(RegionEnvironment.FALLBACK)

    /** The region/parcel environment from the ExtEnvironment cap (the REGION slot); the effective environment is this unless a fixed one is installed. */
    var regionEnvironment: RegionEnvironment = RegionEnvironment.FALLBACK

    /** The viewer-local fixed environment (the LOCAL slot), or null when none is installed. */
    var localEnvironment: RegionEnvironment? = null
    val _environmentSelection = MutableStateFlow(EnvironmentSelection.REGION)
    val _fixedSkyAssetId = MutableStateFlow<UUID?>(null)

    /** The ExtEnvironment cap URL of the current region, or null before caps arrive. */
    var environmentBaseUrl: String? = null

    /** One ExtEnvironment fetch per parcel id (plus one region fetch); reset on region change. */
    val environmentTracker = ParcelEnvironmentTracker()

    /** Bootstrap region environment; a parcel with no override needs this fallback. */
    var regionEnvironmentJob: Job? = null

    /** In-flight parcel fetch; cancelled when a newer parcel request supersedes it. */
    var environmentJob: Job? = null

    /** Region generation for ExtEnvironment fetches; a fetch applies only to the region it was requested from. */
    @Volatile var environmentGeneration = 0

    @Volatile var environmentParcelRequest = 0L
    val capabilitySeparator = GridCapabilitySeparator()
    val _capabilities = MutableStateFlow<Map<String, String>>(emptyMap())
    val _capabilitiesSettled = MutableStateFlow(false)
    val _activeMultiagentCall = MutableStateFlow<app.linkpoint.core.voice.ActiveVoiceCall?>(null)

    @Volatile var secureSessionId: UUID = Messages.NULL_UUID
    val teardownDepth = AtomicInteger(0)

    val jobsLock = Any()
    val jobs = mutableListOf<Job>()
    val circuitJobs = mutableListOf<Job>()
    val reconnectSnapshotLock = Any()

    @Volatile var currentGridKey: String = ""

    @Volatile var currentGrid: app.linkpoint.core.login.Grid? = null

    @Volatile var reconnectSnapshot: ReconnectSessionSnapshot? = null
    val _reconnectSnapshotActive = MutableStateFlow(false)
    val _reconnectRestoreWatermark = MutableStateFlow(ReconnectRestoreWatermark.EMPTY)
    var logoutDone: CompletableDeferred<Unit>? = null
    var mapReply: CompletableDeferred<List<MapBlockInfo>>? = null
    var coarse: Incoming.CoarseLocations? = null

    val switchLock = kotlinx.coroutines.sync.Mutex()
    val children = java.util.concurrent.ConcurrentHashMap<String, Child>()
    val pendingChildren = java.util.concurrent.ConcurrentHashMap<String, PendingChild>()
    val pendingCreations = java.util.concurrent.CopyOnWriteArrayList<PendingInventoryCreation>()
    val pendingNoCopyRezzes = java.util.concurrent.ConcurrentHashMap<UUID, PendingNoCopyRez>()

    @Volatile var noCopyRezReconcileDelayMs: Long = 2_500L

    @Volatile var arrivedAt = 0L

    /** When the current root region last sent RegionHandshake (destination entered, movement may still settle). */
    @Volatile var lastRegionHandshakeAt = 0L

    /** Last RegionHandshake packet received from the active root region (retained on child demotion). */
    @Volatile var lastRegionHandshake: Received? = null

    @Volatile var capsJob: Job? = null
    var activeTouchGrab: ActiveTouchGrab? = null
    var standUpLatchUntilMs = 0L
    val _standUpLatchActive = MutableStateFlow(false)
    val standUpLatchActive: StateFlow<Boolean> = _standUpLatchActive
    var wasObjectSeated = false
    var lastUnparentedRegionHandle = 0L

    val primaryFireState = PrimaryFireControlState()
    val agentUpdateWake = Channel<Unit>(Channel.CONFLATED)

    @Volatile var activeEventQueue: EventQueue? = null
    val localLocomotionHysteresis = PhysicsLocomotionResolver.LocalLocomotionHysteresis()
    val agentUpdateSendLock = Any()
    val _regionRestartState = MutableStateFlow<RegionRestartState?>(null)
    val _regionDebugConsoleState = MutableStateFlow(RegionDebugConsoleState())
    val experienceSummaryCache = SynchronizedLruMap<UUID, ExperienceSummary>(session.tierDefaults.experienceSummaryCacheCap)
    val objectPropertiesBacking = SynchronizedLruMap<UUID, ObjectPropertiesInfo>(session.tierDefaults.objectPropertiesCacheCap)
    val objectOwnersBacking = SynchronizedLruMap<UUID, UUID>(session.tierDefaults.objectOwnersCacheCap)
    val groupOwnedObjectsBacking = SynchronizedLruSet<UUID>(session.tierDefaults.groupOwnedObjectsCacheCap)
    val requestedObjectProps = SynchronizedLruSet<Long>(session.tierDefaults.requestedObjectPropsCacheCap)
    val _telehubState = MutableStateFlow(TelehubState())
    val _pathfindingState = MutableStateFlow(PathfindingState())
    val mapBlocksBacking = SynchronizedLruMap<Pair<Int, Int>, MapBlockInfo>(session.tierDefaults.mapBlocksCacheCap)
    val mapItemsBacking = SynchronizedLruMap<Long, Map<Int, List<MapItemInfo>>>(session.tierDefaults.mapItemsCacheCap)
    val mapBlockScheduler = MapBlockChunkScheduler(clockMs = { session.monotonicClock() })
    val materialWriter = MaterialWriter(session.http, { session._capabilities.value["ModifyMaterialParams"] })
    val terrainRawXferManager = TerrainRawXferManager(
        scope = session.scope,
        sendPacket = { packet -> session.circuit?.send(packet) },
        xferRetryIntervalMs = session.udpXferRetryIntervalMs,
        xferMaxRetries = session.udpXferMaxRetries,
    )
    val agentUpdateCoordinator = AgentUpdateCoordinator(clock = session.clock)
    val headingTracker = ThrottledHeadingTracker(
        initialYawRadians = session.bodyYaw,
        monotonicClock = session.monotonicClock,
    )
    val regionBorderMonitor = RegionBorderMonitor(
        monotonicClock = session.monotonicClock,
    )
    val _regionCrossingFailureCount = MutableStateFlow(0L)

    @Volatile var sitOnGroundLatchUntilMs = 0L

    @Volatile var pendingFlyState: Boolean? = null
    val landHoldingsController: LandHoldingsController by lazy { session.createLandHoldingsController() }
}

internal val ViewerSession.ids get() = worldState.ids
internal val ViewerSession.pingSeq get() = worldState.pingSeq
internal val ViewerSession.pauseSerial get() = worldState.pauseSerial
internal val ViewerSession.pauseLock get() = worldState.pauseLock
internal val ViewerSession._inForeground get() = worldState._inForeground
internal val ViewerSession._pocketModeEnabled get() = worldState._pocketModeEnabled
internal val ViewerSession._guestHandoffActive get() = worldState._guestHandoffActive
internal val ViewerSession.watchdogWake get() = worldState.watchdogWake
internal val ViewerSession._watchdogWakeCount get() = worldState._watchdogWakeCount
internal val ViewerSession.watchdogWakeCount get() = worldState.watchdogWakeCount
internal val ViewerSession._watchdogCycleProgress get() = worldState._watchdogCycleProgress
internal val ViewerSession._agentUpdateLoopWakeCount get() = worldState._agentUpdateLoopWakeCount
internal val ViewerSession.agentUpdateLoopWakeCount get() = worldState.agentUpdateLoopWakeCount
internal val ViewerSession._agentUpdateCycleProgress get() = worldState._agentUpdateCycleProgress
internal var ViewerSession.currentSeedCapability: String
    get() = worldState.currentSeedCapability
    set(value) {
        worldState.currentSeedCapability = value
    }
internal val ViewerSession.capsGeneration get() = worldState.capsGeneration
internal val ViewerSession.offlineMsgsFetched get() = worldState.offlineMsgsFetched
internal var ViewerSession.lastEventQueueOkAt: Long
    get() = worldState.lastEventQueueOkAt
    set(value) {
        worldState.lastEventQueueOkAt = value
    }
internal var ViewerSession.eventQueueStartedAt: Long
    get() = worldState.eventQueueStartedAt
    set(value) {
        worldState.eventQueueStartedAt = value
    }
internal var ViewerSession.eventQueueRecoveryAttempts: Int
    get() = worldState.eventQueueRecoveryAttempts
    set(value) {
        worldState.eventQueueRecoveryAttempts = value
    }
internal val ViewerSession.eventQueueRecoveryPending get() = worldState.eventQueueRecoveryPending
internal var ViewerSession.lastEventQueueAck: Int?
    get() = worldState.lastEventQueueAck
    set(value) {
        worldState.lastEventQueueAck = value
    }
internal var ViewerSession.lastEventQueueUrl: String
    get() = worldState.lastEventQueueUrl
    set(value) {
        worldState.lastEventQueueUrl = value
    }
internal var ViewerSession.lastEventQueueStatus: Int
    get() = worldState.lastEventQueueStatus
    set(value) {
        worldState.lastEventQueueStatus = value
    }
internal var ViewerSession.lastEventQueueError: String
    get() = worldState.lastEventQueueError
    set(value) {
        worldState.lastEventQueueError = value
    }
internal val ViewerSession.eventQueuePollCount get() = worldState.eventQueuePollCount
internal val ViewerSession.eventQueueTelemetry get() = worldState.eventQueueTelemetry
internal var ViewerSession.currentCircuitCode: Int
    get() = worldState.currentCircuitCode
    set(value) {
        worldState.currentCircuitCode = value
    }
internal var ViewerSession.lastRebindStartedAt: Long
    get() = worldState.lastRebindStartedAt
    set(value) {
        worldState.lastRebindStartedAt = value
    }
internal val ViewerSession.transportRecoveryCoordinator get() = worldState.transportRecoveryCoordinator
internal var ViewerSession.transportRecoveryJob: Job?
    get() = worldState.transportRecoveryJob
    set(value) {
        worldState.transportRecoveryJob = value
    }
internal val ViewerSession.unreadCursorLock get() = worldState.unreadCursorLock
internal val ViewerSession.nonUnreadLocalIds get() = worldState.nonUnreadLocalIds
internal var ViewerSession.unreadLocalCount: Int
    get() = worldState.unreadLocalCount
    set(value) {
        worldState.unreadLocalCount = value
    }
internal val ViewerSession._accountMaturity get() = worldState._accountMaturity
internal val ViewerSession._userInfo get() = worldState._userInfo
internal val ViewerSession._objectOwners get() = worldState._objectOwners
internal var ViewerSession.activeRegionSizeX: Float
    get() = worldState.activeRegionSizeX
    set(value) {
        worldState.activeRegionSizeX = value
    }
internal var ViewerSession.activeRegionSizeY: Float
    get() = worldState.activeRegionSizeY
    set(value) {
        worldState.activeRegionSizeY = value
    }
internal val ViewerSession._raw get() = worldState._raw
internal val ViewerSession.activeSubtreePrefetchPinCounts get() = worldState.activeSubtreePrefetchPinCounts
internal val ViewerSession.pendingLayerOrderMutations get() = worldState.pendingLayerOrderMutations
internal val ViewerSession.activeUdpTransfers get() = worldState.activeUdpTransfers
internal val ViewerSession.parcelPropertiesState get() = worldState.parcelPropertiesState
internal val ViewerSession.worldInteractionRlvaGate get() = worldState.worldInteractionRlvaGate
internal val ViewerSession._parcelOverlayVersion get() = worldState._parcelOverlayVersion
internal val ViewerSession._parcelOverlaySnapshot get() = worldState._parcelOverlaySnapshot
internal val ViewerSession.regionDebugConsoleStore get() = worldState.regionDebugConsoleStore
internal val ViewerSession._experiencePermissions get() = worldState._experiencePermissions
internal val ViewerSession.experienceSummariesLock get() = worldState.experienceSummariesLock
internal val ViewerSession.experienceFetchInFlight get() = worldState.experienceFetchInFlight
internal val ViewerSession.scriptControlsLock get() = worldState.scriptControlsLock
internal val ViewerSession.scriptControlTracker get() = worldState.scriptControlTracker
internal val ViewerSession._scriptControls get() = worldState._scriptControls
internal var ViewerSession.manualDoNotDisturb: Boolean
    get() = worldState.manualDoNotDisturb
    set(value) {
        worldState.manualDoNotDisturb = value
    }
internal val ViewerSession._doNotDisturb get() = worldState._doNotDisturb
internal val ViewerSession.inFlightLinkTargetFetches get() = worldState.inFlightLinkTargetFetches
internal val ViewerSession.wearingLinkResolver get() = worldState.wearingLinkResolver
internal val ViewerSession._alwaysRun get() = worldState._alwaysRun
internal var ViewerSession.transientRunActive: Boolean
    get() = worldState.transientRunActive
    set(value) {
        worldState.transientRunActive = value
    }
internal var ViewerSession.lastSentAlwaysRun: Boolean
    get() = worldState.lastSentAlwaysRun
    set(value) {
        worldState.lastSentAlwaysRun = value
    }
internal var ViewerSession.alwaysFlyAfterTeleport: Boolean
    get() = worldState.alwaysFlyAfterTeleport
    set(value) {
        worldState.alwaysFlyAfterTeleport = value
    }
internal var ViewerSession.pendingFlyAfterTeleportArrival: Boolean
    get() = worldState.pendingFlyAfterTeleportArrival
    set(value) {
        worldState.pendingFlyAfterTeleportArrival = value
    }
internal val ViewerSession._cameraConstraintPlane get() = worldState._cameraConstraintPlane
internal val ViewerSession._locomotion get() = worldState._locomotion
internal val ViewerSession._autoAwayActive get() = worldState._autoAwayActive
internal val ViewerSession.objectMetadataFlushScheduled get() = worldState.objectMetadataFlushScheduled
internal val ViewerSession.objectMetadataFlushLock get() = worldState.objectMetadataFlushLock
internal var ViewerSession.objectMetadataFlushJob: Job?
    get() = worldState.objectMetadataFlushJob
    set(value) {
        worldState.objectMetadataFlushJob = value
    }
internal val ViewerSession._parcelAllowedList get() = worldState._parcelAllowedList
internal val ViewerSession.scriptRunningStatesLock get() = worldState.scriptRunningStatesLock
internal val ViewerSession._scriptRunningStates get() = worldState._scriptRunningStates
internal val ViewerSession.landStatLock get() = worldState.landStatLock
internal val ViewerSession.landStatEntriesByKey get() = worldState.landStatEntriesByKey
internal val ViewerSession._landStatReport get() = worldState._landStatReport
internal val ViewerSession._mapServerUrl get() = worldState._mapServerUrl
internal val ViewerSession.mapStateFlushScheduled get() = worldState.mapStateFlushScheduled
internal val ViewerSession.mapStateFlushLock get() = worldState.mapStateFlushLock
internal var ViewerSession.mapStateFlushJob: Job?
    get() = worldState.mapStateFlushJob
    set(value) {
        worldState.mapStateFlushJob = value
    }
internal var ViewerSession.lastAutoFindAgentBatchMs: Long
    get() = worldState.lastAutoFindAgentBatchMs
    set(value) {
        worldState.lastAutoFindAgentBatchMs = value
    }
internal val ViewerSession._terrainVersion get() = worldState._terrainVersion
internal var ViewerSession.maxAutoScriptRunningQueries: Int
    get() = worldState.maxAutoScriptRunningQueries
    set(value) {
        worldState.maxAutoScriptRunningQueries = value
    }
internal var ViewerSession.scriptRunningQueryBatchSize: Int
    get() = worldState.scriptRunningQueryBatchSize
    set(value) {
        worldState.scriptRunningQueryBatchSize = value
    }
internal var ViewerSession.scriptRunningQueryBatchDelayMs: Long
    get() = worldState.scriptRunningQueryBatchDelayMs
    set(value) {
        worldState.scriptRunningQueryBatchDelayMs = value
    }
internal val ViewerSession.scriptRunningQueryJobs get() = worldState.scriptRunningQueryJobs
internal val ViewerSession.pendingTerrainDownloads get() = worldState.pendingTerrainDownloads
internal var ViewerSession.terrainRawMaxRetries: Int
    get() = worldState.terrainRawMaxRetries
    set(value) {
        worldState.terrainRawMaxRetries = value
    }
internal val ViewerSession.notesWaits get() = worldState.notesWaits
internal val ViewerSession.parcelInfoWaits get() = worldState.parcelInfoWaits
internal val ViewerSession.eventInfoWaits get() = worldState.eventInfoWaits
internal val ViewerSession.activeTitleRequests get() = worldState.activeTitleRequests
internal val ViewerSession.activeRoleRequests get() = worldState.activeRoleRequests
internal val ViewerSession.roleBuffers get() = worldState.roleBuffers
internal val ViewerSession.pendingLinkRequests get() = worldState.pendingLinkRequests
internal val ViewerSession._environment get() = worldState._environment
internal var ViewerSession.regionEnvironment: RegionEnvironment
    get() = worldState.regionEnvironment
    set(value) {
        worldState.regionEnvironment = value
    }
internal var ViewerSession.localEnvironment: RegionEnvironment?
    get() = worldState.localEnvironment
    set(value) {
        worldState.localEnvironment = value
    }
internal val ViewerSession._environmentSelection get() = worldState._environmentSelection
internal val ViewerSession._fixedSkyAssetId get() = worldState._fixedSkyAssetId
internal var ViewerSession.environmentBaseUrl: String?
    get() = worldState.environmentBaseUrl
    set(value) {
        worldState.environmentBaseUrl = value
    }
internal val ViewerSession.environmentTracker get() = worldState.environmentTracker
internal var ViewerSession.regionEnvironmentJob: Job?
    get() = worldState.regionEnvironmentJob
    set(value) {
        worldState.regionEnvironmentJob = value
    }
internal var ViewerSession.environmentJob: Job?
    get() = worldState.environmentJob
    set(value) {
        worldState.environmentJob = value
    }
internal var ViewerSession.environmentGeneration: Int
    get() = worldState.environmentGeneration
    set(value) {
        worldState.environmentGeneration = value
    }
internal var ViewerSession.environmentParcelRequest: Long
    get() = worldState.environmentParcelRequest
    set(value) {
        worldState.environmentParcelRequest = value
    }
internal val ViewerSession.capabilitySeparator get() = worldState.capabilitySeparator
internal val ViewerSession._capabilitiesSettled get() = worldState._capabilitiesSettled
internal val ViewerSession._activeMultiagentCall get() = worldState._activeMultiagentCall
internal var ViewerSession.secureSessionId: UUID
    get() = worldState.secureSessionId
    set(value) {
        worldState.secureSessionId = value
    }
internal val ViewerSession.teardownDepth get() = worldState.teardownDepth
internal val ViewerSession.jobsLock get() = worldState.jobsLock
internal val ViewerSession.jobs get() = worldState.jobs
internal val ViewerSession.circuitJobs get() = worldState.circuitJobs
internal val ViewerSession.reconnectSnapshotLock get() = worldState.reconnectSnapshotLock
internal var ViewerSession.currentGridKey: String
    get() = worldState.currentGridKey
    set(value) {
        worldState.currentGridKey = value
    }
internal var ViewerSession.currentGrid: app.linkpoint.core.login.Grid?
    get() = worldState.currentGrid
    set(value) {
        worldState.currentGrid = value
    }
internal var ViewerSession.reconnectSnapshot: ReconnectSessionSnapshot?
    get() = worldState.reconnectSnapshot
    set(value) {
        worldState.reconnectSnapshot = value
    }
internal val ViewerSession._reconnectRestoreWatermark get() = worldState._reconnectRestoreWatermark
internal var ViewerSession.logoutDone: CompletableDeferred<Unit>?
    get() = worldState.logoutDone
    set(value) {
        worldState.logoutDone = value
    }
internal var ViewerSession.mapReply: CompletableDeferred<List<MapBlockInfo>>?
    get() = worldState.mapReply
    set(value) {
        worldState.mapReply = value
    }
internal var ViewerSession.coarse: Incoming.CoarseLocations?
    get() = worldState.coarse
    set(value) {
        worldState.coarse = value
    }
internal val ViewerSession.switchLock get() = worldState.switchLock
internal val ViewerSession.children get() = worldState.children
internal val ViewerSession.pendingChildren get() = worldState.pendingChildren
internal val ViewerSession.pendingCreations get() = worldState.pendingCreations
internal val ViewerSession.pendingNoCopyRezzes get() = worldState.pendingNoCopyRezzes
internal var ViewerSession.noCopyRezReconcileDelayMs: Long
    get() = worldState.noCopyRezReconcileDelayMs
    set(value) {
        worldState.noCopyRezReconcileDelayMs = value
    }
internal var ViewerSession.arrivedAt: Long
    get() = worldState.arrivedAt
    set(value) {
        worldState.arrivedAt = value
    }
internal var ViewerSession.lastRegionHandshakeAt: Long
    get() = worldState.lastRegionHandshakeAt
    set(value) {
        worldState.lastRegionHandshakeAt = value
    }
internal var ViewerSession.lastRegionHandshake: Received?
    get() = worldState.lastRegionHandshake
    set(value) {
        worldState.lastRegionHandshake = value
    }
internal var ViewerSession.capsJob: Job?
    get() = worldState.capsJob
    set(value) {
        worldState.capsJob = value
    }
internal var ViewerSession.activeTouchGrab: ActiveTouchGrab?
    get() = worldState.activeTouchGrab
    set(value) {
        worldState.activeTouchGrab = value
    }
internal var ViewerSession.standUpLatchUntilMs: Long
    get() = worldState.standUpLatchUntilMs
    set(value) {
        worldState.standUpLatchUntilMs = value
    }
internal val ViewerSession._standUpLatchActive get() = worldState._standUpLatchActive
internal val ViewerSession.standUpLatchActive get() = worldState.standUpLatchActive
internal var ViewerSession.wasObjectSeated: Boolean
    get() = worldState.wasObjectSeated
    set(value) {
        worldState.wasObjectSeated = value
    }
internal var ViewerSession.lastUnparentedRegionHandle: Long
    get() = worldState.lastUnparentedRegionHandle
    set(value) {
        worldState.lastUnparentedRegionHandle = value
    }
internal val ViewerSession.primaryFireState get() = worldState.primaryFireState
internal val ViewerSession.agentUpdateWake get() = worldState.agentUpdateWake
internal var ViewerSession.activeEventQueue: EventQueue?
    get() = worldState.activeEventQueue
    set(value) {
        worldState.activeEventQueue = value
    }
internal val ViewerSession.localLocomotionHysteresis get() = worldState.localLocomotionHysteresis
internal val ViewerSession.agentUpdateSendLock get() = worldState.agentUpdateSendLock
internal val ViewerSession._regionRestartState get() = worldState._regionRestartState
internal val ViewerSession._regionDebugConsoleState get() = worldState._regionDebugConsoleState
internal val ViewerSession.experienceSummaryCache get() = worldState.experienceSummaryCache
internal val ViewerSession.objectOwnersBacking get() = worldState.objectOwnersBacking
internal val ViewerSession.groupOwnedObjectsBacking get() = worldState.groupOwnedObjectsBacking
internal val ViewerSession.mapBlocksBacking get() = worldState.mapBlocksBacking
internal val ViewerSession.mapItemsBacking get() = worldState.mapItemsBacking
internal val ViewerSession.mapBlockScheduler get() = worldState.mapBlockScheduler
internal val ViewerSession.materialWriter get() = worldState.materialWriter
internal val ViewerSession.terrainRawXferManager get() = worldState.terrainRawXferManager
internal val ViewerSession.agentUpdateCoordinator get() = worldState.agentUpdateCoordinator
internal val ViewerSession.headingTracker get() = worldState.headingTracker
internal val ViewerSession.regionBorderMonitor get() = worldState.regionBorderMonitor
internal val ViewerSession._regionCrossingFailureCount get() = worldState._regionCrossingFailureCount
internal var ViewerSession.sitOnGroundLatchUntilMs: Long
    get() = worldState.sitOnGroundLatchUntilMs
    set(value) {
        worldState.sitOnGroundLatchUntilMs = value
    }
internal var ViewerSession.pendingFlyState: Boolean?
    get() = worldState.pendingFlyState
    set(value) {
        worldState.pendingFlyState = value
    }
internal val ViewerSession.landHoldingsController get() = worldState.landHoldingsController
