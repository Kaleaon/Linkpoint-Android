package app.linkpoint.core

import app.linkpoint.core.appearance.BakedTextureLayer
import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import app.linkpoint.core.scene.FollowCamParams
import app.linkpoint.core.scene.FollowCamSourceStack
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.LureReplyEvent
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.*
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

/** Cohesive internal teleport state holder owned by [ViewerSession]. */
internal class ViewerSessionTeleportState {
    val regionHandoffCoordinator = RegionHandoffCoordinator()
    var teleportDeadlineJob: Job? = null
    var fullRegionRetryJob: Job? = null

    /**
     * Bounded increasing backoff schedule for `CODE_REGION_FULL` and `CODE_PARCEL_FULL`
     * auto-retries (default: 15s, 30s, 45s, 60s, 60s; 5 attempts max).
     */
    var fullRegionAutoRetryDelaysMs: List<Long> = listOf(15_000L, 30_000L, 45_000L, 60_000L, 60_000L)

    /** Countdown tick granularity for full-region auto-retry banners (overridable in unit tests). */
    var fullRegionAutoRetryTickMs: Long = 1_000L

    @Volatile var fullRegionRetryAttempt: Int = 0

    @Volatile var preservedFailedTeleportRequest: Outgoing? = null

    @Volatile var preservedFailedTeleportDestination: String? = null

    @Volatile var preservedFailedTeleportIsLandmark: Boolean = false

    @Volatile var preservedFailedTeleportLureSenderId: UUID? = null

    @Volatile var teleportCancelled: Boolean = false

    @Volatile var lastTeleportProgressMessage: String = ""

    /** Monotonic teleport-attempt epoch (session 236): every TeleportSessionState is stamped with the id its attempt started under, so a stale attempt's async failure can be told apart from the current attempt's (see failTeleportSession). */
    val teleportAttemptIds = AtomicLong(0)
    val _lureReplyEvents = MutableSharedFlow<LureReplyEvent>(extraBufferCapacity = 64)
    val _agentPosition = MutableStateFlow<Vec3?>(null)
    val _teleportSession = MutableStateFlow<TeleportSessionState?>(null)
    val _teleportHistory = MutableStateFlow(TeleportHistoryState())
    val autoPilotLock = Any()
    val _autoPilot = MutableStateFlow<AutoPilotState>(AutoPilotState.Idle)

    @Volatile var autoPilotStopDistance: Float = 2.5f
    var autoPilotBestProgressDist: Float = Float.POSITIVE_INFINITY
    var autoPilotLastProgressAtMs: Long = 0L
    var autoPilotBestVerticalDist: Float = Float.POSITIVE_INFINITY
    var autoPilotLastVerticalProgressAtMs: Long = 0L
    var autoPilotFlightSuppression: AutoPilotFlightSuppression? = null
    var autoPilotLastParcelAllowsFly: Boolean? = null
    var autoPilotTrackedTargetX: Float = Float.NaN
    var autoPilotTrackedTargetY: Float = Float.NaN
    var autoPilotTrackedTargetZ: Float = Float.NaN
    val _scriptTeleportRequests = MutableSharedFlow<ScriptTeleportRequestEvent>(
        extraBufferCapacity = 16,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val _forcedYawEvents = MutableSharedFlow<Float>(
        extraBufferCapacity = 16,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    var lastOutfitsItemsRef: Map<UUID, List<InventoryItem>>? = null
    var regionTransitionAttachmentGraceMs: Long = AttachmentStateReconciler.DEFAULT_REGION_TRANSITION_GRACE_MS
    val regionTransitionReconcileJob = java.util.concurrent.atomic.AtomicReference<Job?>(null)
    val parcelPropertiesFallbackJob = java.util.concurrent.atomic.AtomicReference<Job?>(null)
    var parcelPropertiesFallbackInitialDelayMs: Long = DEFAULT_PARCEL_PROPERTIES_FALLBACK_INITIAL_DELAY_MS
    var parcelPropertiesFallbackRetryIntervalMs: Long = DEFAULT_PARCEL_PROPERTIES_FALLBACK_RETRY_INTERVAL_MS
    var parcelPropertiesFallbackMaxAttempts: Int = DEFAULT_PARCEL_PROPERTIES_FALLBACK_MAX_ATTEMPTS
    var parcelPropertiesFallbackDelay: suspend (Long) -> Unit = { delay(it) }
    val _resolvedLures = MutableStateFlow<List<ResolvedLure>>(emptyList())
    val _isGroundSitting = MutableStateFlow(false)
    val _sitCamera = MutableStateFlow<SitCameraConfig?>(null)
    val followCamLock = Any()
    val followCamStack = FollowCamSourceStack()
    val _followCam = MutableStateFlow<FollowCamParams?>(null)
    val _isFlying = MutableStateFlow(false)
    val _parcelAllowsFly = MutableStateFlow(true)
    val _avatarHealth = MutableStateFlow(DEFAULT_AVATAR_HEALTH)
    val _parcelAllowsDamage = MutableStateFlow(false)
    val _combatLog = MutableStateFlow<List<CombatLogEntry>>(emptyList())
    val _healthDrops = MutableSharedFlow<HealthDropEvent>(
        extraBufferCapacity = 32,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val _regionCombatSettings = MutableStateFlow(RegionCombatSettings())
    var terrainRawRetryIntervalMs: Long = UdpAssetUploader.DEFAULT_XFER_RETRY_INTERVAL_MS
    var inventoryHttpFetchRetryBaseDelayMs: Long = 250L

    @Volatile var movementDone: CompletableDeferred<Unit>? = null

    /**
     * The teleport request we last sent (by name or home), kept for one automatic retry. OpenSim can accept the teleport
     * (TeleportFinish) and then drop our connection into a region that still holds a stale presence of ours; its
     * arrival authorisation is spent, so reconnecting cannot help, but asking for the teleport again works at once.
     */
    @Volatile var lastTeleportRequest: Outgoing? = null

    @Volatile var teleportRetriesLeft = 0

    @Volatile var retriedAt = -STALE_FAILURE_WINDOW_MS

    /** After a re-request: true until OpenSim announces the new attempt (TeleportStart); a failure before that is the old one. */
    @Volatile var awaitingRetryStart = false

    /** Set when we have asked for a teleport and not yet arrived or heard that it failed. */
    @Volatile var teleportAskedAt = 0L

    @Volatile
    var legacyBakeCompositeHookForTest: (suspend (BakedTextureLayer) -> Unit)? = null

    @Volatile var controlFlags = 0L

    @Volatile var bodyYaw = 0f

    @Volatile var lastAutoPilotEmittedYaw = Float.NaN
    val sitStateLock = Any()

    @Volatile var pendingSitTarget: PendingSitTarget? = null

    @Volatile var pendingSitUntilMs = 0L

    @Volatile var pendingObjectSit: PendingObjectSitTransition? = null

    @Volatile var pendingGroundSitAfterStand = false

    @Volatile var pendingGroundSitAfterStandRlvaForced = false

    /**
     * True only while the still-unconfirmed pending ground sit was requested after a
     * teleport/handoff was already in flight. Arrival resets queue the destination
     * re-sit only for that case: a sit requested before the teleport (including one
     * the simulator has not confirmed yet) does not carry across it, and arrivals
     * that bypass sendTeleportRequest (TeleportLocal, scripted teleports) must not
     * resurrect it at the destination.
     */
    @Volatile var groundSitRequestedDuringTeleport = false
    var lastUnparentedPosition: Vec3? = null

    @Volatile var pendingSitRequest: PendingSitRequest? = null

    @Volatile var pendingFlyUntilMs = 0L
}

internal val ViewerSession.regionHandoffCoordinator get() = teleportState.regionHandoffCoordinator
internal var ViewerSession.teleportDeadlineJob: Job?
    get() = teleportState.teleportDeadlineJob
    set(value) {
        teleportState.teleportDeadlineJob = value
    }
internal var ViewerSession.fullRegionRetryJob: Job?
    get() = teleportState.fullRegionRetryJob
    set(value) {
        teleportState.fullRegionRetryJob = value
    }
internal var ViewerSession.fullRegionAutoRetryDelaysMs: List<Long>
    get() = teleportState.fullRegionAutoRetryDelaysMs
    set(value) {
        teleportState.fullRegionAutoRetryDelaysMs = value
    }
internal var ViewerSession.fullRegionAutoRetryTickMs: Long
    get() = teleportState.fullRegionAutoRetryTickMs
    set(value) {
        teleportState.fullRegionAutoRetryTickMs = value
    }
internal var ViewerSession.fullRegionRetryAttempt: Int
    get() = teleportState.fullRegionRetryAttempt
    set(value) {
        teleportState.fullRegionRetryAttempt = value
    }
internal var ViewerSession.preservedFailedTeleportRequest: Outgoing?
    get() = teleportState.preservedFailedTeleportRequest
    set(value) {
        teleportState.preservedFailedTeleportRequest = value
    }
internal var ViewerSession.preservedFailedTeleportDestination: String?
    get() = teleportState.preservedFailedTeleportDestination
    set(value) {
        teleportState.preservedFailedTeleportDestination = value
    }
internal var ViewerSession.preservedFailedTeleportIsLandmark: Boolean
    get() = teleportState.preservedFailedTeleportIsLandmark
    set(value) {
        teleportState.preservedFailedTeleportIsLandmark = value
    }
internal var ViewerSession.preservedFailedTeleportLureSenderId: UUID?
    get() = teleportState.preservedFailedTeleportLureSenderId
    set(value) {
        teleportState.preservedFailedTeleportLureSenderId = value
    }
internal var ViewerSession.teleportCancelled: Boolean
    get() = teleportState.teleportCancelled
    set(value) {
        teleportState.teleportCancelled = value
    }
internal var ViewerSession.lastTeleportProgressMessage: String
    get() = teleportState.lastTeleportProgressMessage
    set(value) {
        teleportState.lastTeleportProgressMessage = value
    }
internal val ViewerSession.teleportAttemptIds get() = teleportState.teleportAttemptIds
internal val ViewerSession._lureReplyEvents get() = teleportState._lureReplyEvents
internal val ViewerSession._teleportSession get() = teleportState._teleportSession
internal val ViewerSession.autoPilotLock get() = teleportState.autoPilotLock
internal val ViewerSession._autoPilot get() = teleportState._autoPilot
internal var ViewerSession.autoPilotStopDistance: Float
    get() = teleportState.autoPilotStopDistance
    set(value) {
        teleportState.autoPilotStopDistance = value
    }
internal var ViewerSession.autoPilotBestProgressDist: Float
    get() = teleportState.autoPilotBestProgressDist
    set(value) {
        teleportState.autoPilotBestProgressDist = value
    }
internal var ViewerSession.autoPilotLastProgressAtMs: Long
    get() = teleportState.autoPilotLastProgressAtMs
    set(value) {
        teleportState.autoPilotLastProgressAtMs = value
    }
internal var ViewerSession.autoPilotBestVerticalDist: Float
    get() = teleportState.autoPilotBestVerticalDist
    set(value) {
        teleportState.autoPilotBestVerticalDist = value
    }
internal var ViewerSession.autoPilotLastVerticalProgressAtMs: Long
    get() = teleportState.autoPilotLastVerticalProgressAtMs
    set(value) {
        teleportState.autoPilotLastVerticalProgressAtMs = value
    }
internal var ViewerSession.autoPilotFlightSuppression: AutoPilotFlightSuppression?
    get() = teleportState.autoPilotFlightSuppression
    set(value) {
        teleportState.autoPilotFlightSuppression = value
    }
internal var ViewerSession.autoPilotLastParcelAllowsFly: Boolean?
    get() = teleportState.autoPilotLastParcelAllowsFly
    set(value) {
        teleportState.autoPilotLastParcelAllowsFly = value
    }
internal var ViewerSession.autoPilotTrackedTargetX: Float
    get() = teleportState.autoPilotTrackedTargetX
    set(value) {
        teleportState.autoPilotTrackedTargetX = value
    }
internal var ViewerSession.autoPilotTrackedTargetY: Float
    get() = teleportState.autoPilotTrackedTargetY
    set(value) {
        teleportState.autoPilotTrackedTargetY = value
    }
internal var ViewerSession.autoPilotTrackedTargetZ: Float
    get() = teleportState.autoPilotTrackedTargetZ
    set(value) {
        teleportState.autoPilotTrackedTargetZ = value
    }
internal val ViewerSession._scriptTeleportRequests get() = teleportState._scriptTeleportRequests
internal val ViewerSession._forcedYawEvents get() = teleportState._forcedYawEvents
internal var ViewerSession.lastOutfitsItemsRef: Map<UUID, List<InventoryItem>>?
    get() = teleportState.lastOutfitsItemsRef
    set(value) {
        teleportState.lastOutfitsItemsRef = value
    }
internal var ViewerSession.regionTransitionAttachmentGraceMs: Long
    get() = teleportState.regionTransitionAttachmentGraceMs
    set(value) {
        teleportState.regionTransitionAttachmentGraceMs = value
    }
internal val ViewerSession.regionTransitionReconcileJob get() = teleportState.regionTransitionReconcileJob
internal val ViewerSession.parcelPropertiesFallbackJob get() = teleportState.parcelPropertiesFallbackJob
internal var ViewerSession.parcelPropertiesFallbackInitialDelayMs: Long
    get() = teleportState.parcelPropertiesFallbackInitialDelayMs
    set(value) {
        teleportState.parcelPropertiesFallbackInitialDelayMs = value
    }
internal var ViewerSession.parcelPropertiesFallbackRetryIntervalMs: Long
    get() = teleportState.parcelPropertiesFallbackRetryIntervalMs
    set(value) {
        teleportState.parcelPropertiesFallbackRetryIntervalMs = value
    }
internal var ViewerSession.parcelPropertiesFallbackMaxAttempts: Int
    get() = teleportState.parcelPropertiesFallbackMaxAttempts
    set(value) {
        teleportState.parcelPropertiesFallbackMaxAttempts = value
    }
internal var ViewerSession.parcelPropertiesFallbackDelay: suspend (Long) -> Unit
    get() = teleportState.parcelPropertiesFallbackDelay
    set(value) {
        teleportState.parcelPropertiesFallbackDelay = value
    }
internal val ViewerSession._isGroundSitting get() = teleportState._isGroundSitting
internal val ViewerSession.followCamLock get() = teleportState.followCamLock
internal val ViewerSession.followCamStack get() = teleportState.followCamStack
internal val ViewerSession._followCam get() = teleportState._followCam
internal val ViewerSession._isFlying get() = teleportState._isFlying
internal val ViewerSession._parcelAllowsFly get() = teleportState._parcelAllowsFly
internal val ViewerSession._avatarHealth get() = teleportState._avatarHealth
internal val ViewerSession._parcelAllowsDamage get() = teleportState._parcelAllowsDamage
internal val ViewerSession._combatLog get() = teleportState._combatLog
internal val ViewerSession._healthDrops get() = teleportState._healthDrops
internal val ViewerSession._regionCombatSettings get() = teleportState._regionCombatSettings
internal var ViewerSession.terrainRawRetryIntervalMs: Long
    get() = teleportState.terrainRawRetryIntervalMs
    set(value) {
        teleportState.terrainRawRetryIntervalMs = value
    }
internal var ViewerSession.inventoryHttpFetchRetryBaseDelayMs: Long
    get() = teleportState.inventoryHttpFetchRetryBaseDelayMs
    set(value) {
        teleportState.inventoryHttpFetchRetryBaseDelayMs = value
    }
internal var ViewerSession.movementDone: CompletableDeferred<Unit>?
    get() = teleportState.movementDone
    set(value) {
        teleportState.movementDone = value
    }
internal var ViewerSession.lastTeleportRequest: Outgoing?
    get() = teleportState.lastTeleportRequest
    set(value) {
        teleportState.lastTeleportRequest = value
    }
internal var ViewerSession.teleportRetriesLeft: Int
    get() = teleportState.teleportRetriesLeft
    set(value) {
        teleportState.teleportRetriesLeft = value
    }
internal var ViewerSession.retriedAt: Long
    get() = teleportState.retriedAt
    set(value) {
        teleportState.retriedAt = value
    }
internal var ViewerSession.awaitingRetryStart: Boolean
    get() = teleportState.awaitingRetryStart
    set(value) {
        teleportState.awaitingRetryStart = value
    }
internal var ViewerSession.teleportAskedAt: Long
    get() = teleportState.teleportAskedAt
    set(value) {
        teleportState.teleportAskedAt = value
    }
internal var ViewerSession.legacyBakeCompositeHookForTest: (suspend (BakedTextureLayer) -> Unit)?
    get() = teleportState.legacyBakeCompositeHookForTest
    set(value) {
        teleportState.legacyBakeCompositeHookForTest = value
    }
internal var ViewerSession.controlFlags: Long
    get() = teleportState.controlFlags
    set(value) {
        teleportState.controlFlags = value
    }
internal var ViewerSession.bodyYaw: Float
    get() = teleportState.bodyYaw
    set(value) {
        teleportState.bodyYaw = value
    }
internal var ViewerSession.lastAutoPilotEmittedYaw: Float
    get() = teleportState.lastAutoPilotEmittedYaw
    set(value) {
        teleportState.lastAutoPilotEmittedYaw = value
    }
internal val ViewerSession.sitStateLock get() = teleportState.sitStateLock
internal var ViewerSession.pendingSitTarget: PendingSitTarget?
    get() = teleportState.pendingSitTarget
    set(value) {
        teleportState.pendingSitTarget = value
    }
internal var ViewerSession.pendingSitUntilMs: Long
    get() = teleportState.pendingSitUntilMs
    set(value) {
        teleportState.pendingSitUntilMs = value
    }
internal var ViewerSession.pendingObjectSit: PendingObjectSitTransition?
    get() = teleportState.pendingObjectSit
    set(value) {
        teleportState.pendingObjectSit = value
    }
internal var ViewerSession.pendingGroundSitAfterStand: Boolean
    get() = teleportState.pendingGroundSitAfterStand
    set(value) {
        teleportState.pendingGroundSitAfterStand = value
    }
internal var ViewerSession.pendingGroundSitAfterStandRlvaForced: Boolean
    get() = teleportState.pendingGroundSitAfterStandRlvaForced
    set(value) {
        teleportState.pendingGroundSitAfterStandRlvaForced = value
    }
internal var ViewerSession.groundSitRequestedDuringTeleport: Boolean
    get() = teleportState.groundSitRequestedDuringTeleport
    set(value) {
        teleportState.groundSitRequestedDuringTeleport = value
    }
internal var ViewerSession.lastUnparentedPosition: Vec3?
    get() = teleportState.lastUnparentedPosition
    set(value) {
        teleportState.lastUnparentedPosition = value
    }
internal var ViewerSession.pendingSitRequest: PendingSitRequest?
    get() = teleportState.pendingSitRequest
    set(value) {
        teleportState.pendingSitRequest = value
    }
internal var ViewerSession.pendingFlyUntilMs: Long
    get() = teleportState.pendingFlyUntilMs
    set(value) {
        teleportState.pendingFlyUntilMs = value
    }
