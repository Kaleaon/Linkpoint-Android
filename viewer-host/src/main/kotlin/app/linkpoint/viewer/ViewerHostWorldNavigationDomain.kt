package app.linkpoint.viewer

import app.linkpoint.core.ViewerSession
import app.linkpoint.core.login.DestinationKind
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.AutoPilotState
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.HypergridPassportEntry
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.model.TeleportHistoryEntry
import app.linkpoint.core.model.TeleportHistoryFilter
import app.linkpoint.core.scene.FileStudioBuildSyncManifestStore
import app.linkpoint.core.scene.StudioBuildConflictResolution
import app.linkpoint.core.scene.WaypointTarget
import app.linkpoint.core.tools.LovenseConfig
import app.linkpoint.core.tools.PairingPayload
import app.linkpoint.core.tools.SlurlDestination
import app.linkpoint.core.worlds.LocalWorldSession
import app.linkpoint.core.worlds.PlanetParams
import app.linkpoint.core.worlds.WorldSession
import app.linkpoint.viewer.ViewerHost.Companion.DEFAULT_BACKGROUND_WORLD_TEARDOWN_GRACE_MS
import app.linkpoint.viewer.data.*
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.input.InputConfig
import app.linkpoint.viewer.input.WorldInputController
import app.linkpoint.viewer.ui.BuildStudioTab
import app.linkpoint.viewer.ui.PlacesTab
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

interface ViewerHostWorldNavigationDomain {
    val systemSearchIndexingEnabled: MutableStateFlow<Boolean>
    fun setSystemSearchIndexingEnabled(enabled: Boolean)
    val voiceShortcutsSyncEnabled: MutableStateFlow<Boolean>
    val voiceShortcutsConfirmRoutines: MutableStateFlow<Boolean>
    val voiceShortcutsSyncSummary: MutableStateFlow<VoiceShortcutsSyncSummary>
    fun setVoiceShortcutsSyncEnabled(enabled: Boolean)
    fun setVoiceShortcutsConfirmRoutines(enabled: Boolean)
    fun syncVoiceShortcutsNow(): VoiceShortcutsSyncSummary
    val placesDrawerOpen: MutableStateFlow<Boolean>
    val placesDrawerTab: MutableStateFlow<PlacesTab>
    val pendingMapRegionQuery: MutableStateFlow<String?>
    fun openPlacesDrawer(initialTab: PlacesTab = PlacesTab.FAVORITES)
    fun closePlacesDrawer()
    fun previewRegionOnMap(regionName: String)
    fun consumePendingMapRegionQuery(): String?
    val worldInput: WorldInputController
    val worldSession: MutableStateFlow<WorldSession?>
    fun enterWorld(grid: Grid, displayName: String)
    fun leaveWorld()
    val lastSyncedMaturityRating: MutableStateFlow<String>
    val movementControlStyle: MutableStateFlow<app.linkpoint.viewer.data.MovementControlStyle>
    val joystickHorizontalMode: MutableStateFlow<app.linkpoint.viewer.data.JoystickHorizontalMode>
    val thumbstickPlacement: MutableStateFlow<app.linkpoint.viewer.data.ThumbstickPlacement>
    val hopItineraryStore: app.linkpoint.viewer.data.HopItineraryStore
    val shoppingWishlistStore: app.linkpoint.viewer.data.ShoppingWishlistStore
    val hopItineraryController: HopItineraryController
    val regionTrackerStore: app.linkpoint.viewer.data.RegionTrackerStore
    val regionTrackerController: RegionTrackerController
    val hypergridPassportStore: app.linkpoint.viewer.data.HypergridPassportStore
    val hypergridPassportController: HypergridPassportController
    val pendingCrossGridTeleportTarget: MutableStateFlow<SlurlDestination?>
    fun requestHypergridPassportHopBack(entry: HypergridPassportEntry)
    val preTeleportReadinessCoordinator: PreTeleportReadinessCoordinator
    val preTeleportReadinessPrompt: StateFlow<PreTeleportReadinessPrompt?>
    val spatialPinStore: app.linkpoint.viewer.data.SpatialPinStore
    val studioBuildSyncManifestStore: FileStudioBuildSyncManifestStore
    val eventReadyKitCoordinator: EventReadyKitCoordinator
    val shareLanguageWithObjects: StateFlow<Boolean>
    val maxDrawnObjects: MutableStateFlow<Int>
    var backgroundWorldTeardownGraceMs: Long
    val backgroundWorldTeardownActive: StateFlow<Boolean>
    val parcelBudgetFocusLocalId: StateFlow<Long?>
    fun setParcelBudgetFocusLocalId(localId: Long?)
    fun clearParcelBudgetFocusLocalId()
    val telemetryVerbosity: MutableStateFlow<app.linkpoint.viewer.data.TelemetryVerbosity>
    val parcelBeatHub: app.linkpoint.viewer.audio.ParcelBeatHub
    val compactDensityEnabled: MutableStateFlow<Boolean>
    val pendingLoginDestination: MutableStateFlow<SlurlDestination?>
    val pendingLocalRegionPairing: MutableStateFlow<app.linkpoint.core.tools.PairingPayload.LocalRegion?>
    val pendingTeleportPrompt: MutableStateFlow<SlurlDestination?>
    val pendingMapDestination: MutableStateFlow<SlurlDestination?>
    val parcelInspectorState: MutableStateFlow<UriParcelInspectorState?>
    val aboutLandTargetParcel: MutableStateFlow<ParcelInfo?>
    fun setAboutLandTargetParcel(parcel: ParcelInfo?)
    val classifiedInspectorState: MutableStateFlow<UriClassifiedInspectorState?>
    val eventInspectorState: MutableStateFlow<UriEventInspectorState?>
    val recentTeleportLocations: MutableStateFlow<List<TeleportHistoryEntry>>
    val buildTransformClipboard: MutableStateFlow<BuildTransformClipboard>
    val buildGridSettings: MutableStateFlow<app.linkpoint.core.scene.BuildGridSettings>
    fun updateBuildGridSettings(transform: (app.linkpoint.core.scene.BuildGridSettings) -> app.linkpoint.core.scene.BuildGridSettings)
    fun releaseUnreferencedSafReadGrant(uriString: String?): Boolean
    val pendingTabReturnPreserve: MutableStateFlow<Long?>
    val pendingBuildStudioEdit: MutableStateFlow<PendingBuildStudioEditRequest?>
    val pendingAttachmentFitter: MutableStateFlow<PendingAttachmentFitterRequest?>
    val pendingDesktopBuildCommand: MutableStateFlow<PendingDesktopBuildCommand?>
    val buildUndoRedoAvailability: MutableStateFlow<BuildUndoRedoAvailability>
    val activeWorldToolName: MutableStateFlow<String>
    val pendingWorldToolNavigation: MutableStateFlow<Pair<Long, String>?>
    fun openRegionRestartEvacuationUi()
    fun releaseHardwarePttHold(clearToggleDownTracking: Boolean = false)
    fun runBackgroundCacheMaintenanceNow()
    suspend fun updateAccountMaturity(
        target: app.linkpoint.core.model.MaturityRating,
    ): Result<app.linkpoint.core.model.MaturityRating>
    fun raiseAccountMaturityAndRetryTeleport()
    fun teleportToLocation(regionName: String, x: Float = 128f, y: Float = 128f, z: Float = 25f)
    fun teleportToHistoryLocation(entry: TeleportHistoryEntry)
    fun teleportToParcel(parcelId: UUID)
    fun clearRecentTeleportLocations()
    fun restoreRecentTeleportLocations(
        gridKey: String,
        snapshot: List<TeleportHistoryEntry>,
    )
    fun openLocationOnMap(dest: SlurlDestination)
    fun consumePendingMapDestination()
    fun saveLandmarkDestination(dest: SlurlDestination)
    fun dismissLocalRegionPairing()
    fun openParcelInspector(parcelId: UUID)
    fun dismissParcelInspector()
    fun openClassifiedInspector(classifiedId: UUID)
    fun dismissClassifiedInspector()
    fun openEventInspector(eventId: Long)
    fun dismissEventInspector()
    fun consumePendingLoginDestination()
    fun dismissPendingTeleport()
    fun confirmPendingTeleport()
    fun setCompactDensityEnabled(enabled: Boolean)
    fun setShareLanguageWithObjects(enabled: Boolean)
    fun setLovenseIntensityCap(cap: Int)
    fun revokeLovenseObject(objectId: UUID)
    fun requestPreTeleportLocation(
        regionName: String,
        x: Float = 128f,
        y: Float = 128f,
        z: Float = 25f,
        displayTitle: String = regionName,
        origin: PreTeleportOrigin = PreTeleportOrigin.TELEPORT_SCREEN,
    )
    fun requestPreTeleportLandmark(
        assetId: UUID,
        landmarkName: String,
        regionName: String? = null,
        x: Int? = null,
        y: Int? = null,
        z: Int? = null,
        gridX: Int? = null,
        gridY: Int? = null,
        origin: PreTeleportOrigin = PreTeleportOrigin.TELEPORT_SCREEN,
    )
    fun requestPreTeleportHistory(
        entry: TeleportHistoryEntry,
        origin: PreTeleportOrigin = PreTeleportOrigin.TELEPORT_SCREEN,
    )
    fun confirmPreTeleportNormal()
    fun skipAndRetryLaterPreTeleport()
    fun cancelPreTeleportReadiness()
    fun setMaxDrawnObjects(count: Int)
    fun startWalkToWaypoint(x: Float, y: Float, z: Float? = null, label: String? = null): Boolean
    fun stopWalkToWaypoint(reason: String = "Stopped")
    fun activeSpatialPinGridKey(): String
    fun activeSpatialPinAccountScope(): String
    val spatialPinAccountEpoch: MutableStateFlow<Long>
    fun currentSpatialPinRenderScope(): SpatialPinRenderScope?
    fun runRoutineFromTrigger(
        routineId: String,
        triggerSource: String,
        userInitiated: Boolean = false,
        actor: app.linkpoint.core.mcp.McpAuditActor = app.linkpoint.core.mcp.McpAuditActor.fromClientName(triggerSource),
    ): Boolean
    fun moveCustomRoutine(routineId: String, delta: Int)
    fun requestBuildStudioEdit(
        localId: Long,
        initialTab: BuildStudioTab = BuildStudioTab.OBJECT,
    )
    fun consumeBuildStudioEdit(requestId: Long)
    fun requestAttachmentFitter(localId: Long)
    fun consumeAttachmentFitter(requestId: Long)
    fun requestDesktopBuildCommand(command: DesktopBuildCommand)
    fun consumeDesktopBuildCommand(requestId: Long)
    fun reportBuildUndoRedoAvailability(canUndo: Boolean, canRedo: Boolean)
    fun reportWorldTool(toolName: String)
    fun consumeWorldToolNavigation(requestId: Long)
    fun setTelemetryVerbosity(verbosity: TelemetryVerbosity)
    suspend fun resolveNamesForObjects(
        requests: List<Pair<Long, UUID?>>,
        maxRequests: Int = 100,
        timeoutMs: Long = 1200L,
    )
    fun hasActiveWorldViewport(): Boolean
    fun setMovementControlStyle(style: MovementControlStyle)
    fun setJoystickHorizontalMode(mode: JoystickHorizontalMode)
    fun setThumbstickPlacement(placement: ThumbstickPlacement)
    fun setHudMovementPadScale(scale: Float)
    fun setHudHopItineraryScale(scale: Float)
    fun setHud2dClusterPosition(
        clusterId: Hud2dClusterId,
        position: Hud2dClusterPosition,
        orientation: Hud2dLayoutOrientation = Hud2dLayoutOrientation.PORTRAIT,
    )
    fun clearHud2dClusterPosition(
        clusterId: Hud2dClusterId,
        orientation: Hud2dLayoutOrientation = Hud2dLayoutOrientation.PORTRAIT,
    )
    fun resetHud2dClusterPositions(
        orientation: Hud2dLayoutOrientation = Hud2dLayoutOrientation.PORTRAIT,
    )
    fun setHudMovementPadVisible(visible: Boolean)
    fun setHudHopItineraryVisible(visible: Boolean)
    fun syncFavoriteLandmarkOrderFromPrefs()
    fun saveFavoriteLandmarkOrder(orderedIds: List<UUID>)
    fun moveFavoriteLandmark(itemId: UUID, delta: Int): Boolean
    fun currentHostSlurl(): String
    fun startTeleportRally(
        title: String,
        onlineTargets: List<Pair<UUID, String>>,
        offlineTargets: List<Pair<UUID, String>> = emptyList(),
        message: String = "Join me",
        sendOfflineSlurl: Boolean = false,
        onComplete: ((sentCount: Int) -> Unit)? = null,
    )
    fun resendTeleportRallyToPending(onComplete: ((sentCount: Int) -> Unit)? = null)
    fun dismissTeleportRally()
    fun announceCurrentTrackNow(): Boolean
    fun pushPerformanceBookmarkToParcel(bookmark: StreamBookmark): Boolean
    fun removeSavedAccount(profile: SavedAccountProfile, alsoClearPassword: Boolean = true)
    fun updateSavedAccountIdentity(
        profile: SavedAccountProfile,
        accentColorKey: String? = profile.accentColorKey,
        roleBadge: String? = profile.roleBadge,
        notificationToneUri: String? = profile.notificationToneUri,
        useDistinctNotificationGroup: Boolean = profile.useDistinctNotificationGroup,
    )
    fun queueOfflineStudioBuildSync(
        projectId: String,
        projectName: String,
        pfsFilePath: String,
        targetRegionName: String? = null,
        targetRegionHandle: Long? = null,
        targetParcelName: String? = null,
        uploadBundledAssets: Boolean = true,
        approvedUploadFeeLinden: Int? = null,
        conflictResolution: StudioBuildConflictResolution = StudioBuildConflictResolution.PAUSE_ON_CONFLICT,
        manifestProvenanceToken: String? = null,
        allowInPlaceUpdates: Boolean = false,
        replaceExistingItemId: String? = null,
    ): OfflineOutboxResult<OfflineOutboxItem>
    fun queueOfflineStudioBuildSync(
        projectId: String,
        projectName: String,
        enqueueId: String = UUID.randomUUID().toString(),
        targetRegionName: String? = null,
        targetRegionHandle: Long? = null,
        targetParcelName: String? = null,
        uploadBundledAssets: Boolean = true,
        approvedUploadFeeLinden: Int? = null,
        conflictResolution: StudioBuildConflictResolution = StudioBuildConflictResolution.PAUSE_ON_CONFLICT,
        manifestProvenanceToken: String? = null,
        allowInPlaceUpdates: Boolean = false,
        replaceExistingItemId: String? = null,
        writeArchive: (FileOutputStream) -> Unit,
    ): OfflineOutboxResult<OfflineOutboxItem>
}

internal class ViewerHostWorldNavigationDomainImpl(
    private val runtime: ViewerHostRuntime,
) : ViewerHostWorldNavigationDomain {
    private val host: ViewerHost get() = runtime.host
    private val _backgroundWorldTeardownActive get() = runtime._backgroundWorldTeardownActive
    private val activeGridCacheKey get() = runtime.activeGridCacheKey
    private var activeSessionGridKey get() = runtime.activeSessionGridKey
        set(value) {
            runtime.activeSessionGridKey = value
        }
    private var activeSessionResidentName get() = runtime.activeSessionResidentName
        set(value) {
            runtime.activeSessionResidentName = value
        }
    private val app get() = runtime.app
    private val appInForeground get() = runtime.appInForeground
    private val audioFocusCoordinator get() = runtime.audioFocusCoordinator
    private val bugReporter get() = runtime.bugReporter
    private val caches get() = runtime.caches
    private val castCoordinator get() = runtime.castCoordinator
    private val danceDeckController get() = runtime.danceDeckController
    private val deviceTier get() = runtime.deviceTier
    private var hopItineraryStoreRef get() = runtime.hopItineraryStoreRef
        set(value) {
            runtime.hopItineraryStoreRef = value
        }
    private val incomingCallRingtone get() = runtime.incomingCallRingtone
    private val navigationRequestSeq get() = runtime.navigationRequestSeq
    private val persistenceIoDispatcher get() = runtime.persistenceIoDispatcher
    private val prefs get() = runtime.prefs
    private val resourcesReleased get() = runtime.resourcesReleased
    private var retainedGrid get() = runtime.retainedGrid
        set(value) {
            runtime.retainedGrid = value
        }
    private val scope get() = runtime.scope
    private val session get() = runtime.session
    private var spatialPinStoreRef get() = runtime.spatialPinStoreRef
        set(value) {
            runtime.spatialPinStoreRef = value
        }
    private val spokenReadout get() = runtime.spokenReadout
    private var studioBuildSyncManifestStoreRef get() = runtime.studioBuildSyncManifestStoreRef
        set(value) {
            runtime.studioBuildSyncManifestStoreRef = value
        }
    private val systemAudioPolicyGate get() = runtime.systemAudioPolicyGate
    private val tryOnSandboxController get() = runtime.tryOnSandboxController
    override val systemSearchIndexingEnabled = MutableStateFlow(prefs.systemSearchIndexingEnabled)
    override val voiceShortcutsSyncEnabled = MutableStateFlow(prefs.voiceShortcutsSyncEnabled)
    override val voiceShortcutsConfirmRoutines = MutableStateFlow(prefs.voiceShortcutsConfirmRoutines)
    override val voiceShortcutsSyncSummary = MutableStateFlow(VoiceShortcutsSyncSummary())

    /** Bumps even when two consecutive logins reach the same named region/grid. */
    override val spatialPinAccountEpoch = MutableStateFlow(0L)

    @Volatile
    internal var spatialPinLoginResidentId: UUID? = null

    override fun setSystemSearchIndexingEnabled(enabled: Boolean) {
        with(host) {
            prefs.systemSearchIndexingEnabled = enabled
            systemSearchIndexingEnabled.value = enabled
            if (!enabled) {
                cancelAppSearchFriendsSync(resetCache = true)
                scope.launch(Dispatchers.IO) {
                    val _ = appSearchIndexManager.clearAll()
                    appSearchIndexManager.close()
                }
            } else {
                scheduleAppSearchFullAccountSync()
            }
        }
    }

    override fun setVoiceShortcutsSyncEnabled(enabled: Boolean) {
        with(host) {
            prefs.voiceShortcutsSyncEnabled = enabled
            voiceShortcutsSyncEnabled.value = enabled
            val _ = syncVoiceShortcutsNow()
        }
    }

    override fun setVoiceShortcutsConfirmRoutines(enabled: Boolean) {
        with(host) {
            prefs.voiceShortcutsConfirmRoutines = enabled
            voiceShortcutsConfirmRoutines.value = enabled
        }
    }

    override fun syncVoiceShortcutsNow(): VoiceShortcutsSyncSummary = with(host) {
        val syncEnabled = voiceShortcutsSyncEnabled.value
        val summary = LauncherShortcutPublisher.publishAssistantShortcuts(
            context = app,
            favoriteLandmarks = session.favoriteLandmarks.value,
            routines = allRoutinesState.value,
            syncEnabled = syncEnabled,
        )
        // Re-publish primary launcher slots (ranks 0..1) so they stay at the front of the
        // 4-slot Android launcher long-press menu after Assistant dynamic shortcuts are pushed.
        LauncherShortcutPublisher.publish(
            context = app,
            savedAccounts = savedAccounts.value,
            favoriteLandmarks = session.favoriteLandmarks.value,
        )
        voiceShortcutsSyncSummary.value = summary
        summary
    }

    /** Controls the unified Places modal drawer (Favorites, Landmarks, History, Destinations). */
    override val placesDrawerOpen = MutableStateFlow(false)

    /** Active tab requested when opening [PlacesDrawer]. */
    override val placesDrawerTab = MutableStateFlow(PlacesTab.FAVORITES)

    /** Pending region name to search and preview on the World Map (e.g. triggered from Places History). */
    override val pendingMapRegionQuery = MutableStateFlow<String?>(null)

    override fun openPlacesDrawer(initialTab: PlacesTab) {
        with(host) {
            placesDrawerTab.value = initialTab
            placesDrawerOpen.value = true
            session.loadPlacesFolders()
        }
    }

    override fun closePlacesDrawer() {
        with(host) {
            placesDrawerOpen.value = false
        }
    }

    override fun previewRegionOnMap(regionName: String) {
        with(host) {
            val clean = regionName.trim()
            if (clean.isEmpty()) return
            placesDrawerOpen.value = false
            pendingMapRegionQuery.value = clean
        }
    }

    override fun consumePendingMapRegionQuery(): String? {
        with(host) {
            val current = pendingMapRegionQuery.value
            if (current != null) {
                pendingMapRegionQuery.value = null
            }
            return current
        }
    }

    /** Unified hardware keyboard (SL defaults) + game controller input controller. */
    override val worldInput = WorldInputController(
        initialConfig = InputConfig.parse(prefs.inputConfigRaw),
        expiryScope = scope,
    )

    /**
     * Active Linkpoint Worlds (Track B) session, beside the Linden [session].
     * Exactly one is active at a time. Worlds identity/cache stay segregated
     * from SL credentials/cache; entering a world reads no SL state.
     */
    override val worldSession = MutableStateFlow<WorldSession?>(null)

    @Volatile
    internal var activeWorldGrid: Grid? = null

    internal val worldTransitionEpoch = java.util.concurrent.atomic.AtomicLong(0L)

    /** Enter an offline manifold world destination. No password, MFA or ToS — that is SL-only. */
    override fun enterWorld(grid: Grid, displayName: String) {
        with(host) {
            require(grid.kind == DestinationKind.LINKPOINT_WORLD) { "not a world destination" }
            val disconnectJob = abortInFlightLindenLoginAndConnection(markUserInitiatedLogout = true)
            val transitionEpoch = worldTransitionEpoch.incrementAndGet()
            retainedGrid = null
            activeSessionGridKey = ""
            activeSessionResidentName = ""
            invalidateSessionPersistenceScope()
            outboundChatQueue.clear()
            clearSessionNotifications()
            session.clearRetainedChat()
            clearSessionTransientState(userInitiated = false, clearTransientUserStores = true)
            activeWorldGrid = grid
            prefs.gridKey = grid.key
            refreshActiveGrid()
            worldSession.value = LocalWorldSession(
                params = PlanetParams(seed = grid.worldSeed, name = grid.label.substringBefore(" (")),
                displayName = displayName.trim().ifEmpty {
                    localizedHostString(ViewerHostBridge.stringRes(ViewerHostStringKey.WORLD_TRAVELLER_FALLBACK_NAME))
                },
            )
            trackGridCacheJob(
                scope.launch(Dispatchers.IO) {
                    disconnectJob?.join()
                    switchActiveGridCache(grid, updateLindenSession = false) {
                        worldTransitionEpoch.get() == transitionEpoch && activeWorldGrid == grid
                    }
                },
            )
        }
    }

    override fun leaveWorld() {
        with(host) {
            val _ = worldTransitionEpoch.incrementAndGet()
            worldSession.value?.leave()
            worldSession.value = null
            activeWorldGrid = null
            activeSessionGridKey = ""
            activeSessionResidentName = ""
            syncActiveGridSelection()
        }
    }

    override val lastSyncedMaturityRating = MutableStateFlow(prefs.loadLastSyncedMaturityRating())

    override val movementControlStyle = MutableStateFlow(prefs.movementControlStyle)

    override val joystickHorizontalMode = MutableStateFlow(prefs.joystickHorizontalMode)

    override val thumbstickPlacement = MutableStateFlow(prefs.thumbstickPlacement)

    override val hopItineraryStore = HopItineraryStore(app).also { hopItineraryStoreRef = it }

    override val shoppingWishlistStore = ShoppingWishlistStore(app).also { runtime.shoppingWishlistStoreRef = it }

    override val hopItineraryController = HopItineraryController(
        store = hopItineraryStore,
        activeGridScopeProvider = { with(host) { prefs.resolveGridScope(activeGridCacheKey.value) } },
        normalizeGridScope = { raw -> with(host) { prefs.resolveGridScope(raw) } },
        launchTeleport = { stop ->
            with(host) {
                val landmarkUuid = stop.landmarkAssetId?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                preTeleportReadinessCoordinator.requestTeleport(
                    PreTeleportRequest(
                        displayTitle = stop.title.takeIf { it.isNotBlank() } ?: stop.regionName,
                        regionName = stop.regionName,
                        x = stop.x,
                        y = stop.y,
                        z = stop.z,
                        origin = PreTeleportOrigin.HOP_ITINERARY,
                        hopStopId = stop.id,
                        executeTeleport = {
                            if (landmarkUuid != null && session.state.value == ConnectionState.CONNECTED) {
                                session.teleportToLandmark(landmarkUuid, stop.title)
                            } else {
                                session.teleport(
                                    stop.regionName,
                                    stop.x.toFloat(),
                                    stop.y.toFloat(),
                                    stop.z.toFloat(),
                                )
                            }
                        },
                    ),
                )
            }
        },
        cancelActiveTeleport = { with(host) { session.cancelTeleportSession() } },
        scope = scope,
        ioDispatcher = persistenceIoDispatcher,
    )

    override val hypergridPassportStore = HypergridPassportStore(app).also { runtime.hypergridPassportStoreRef = it }

    override val regionTrackerStore = RegionTrackerStore(app).also { runtime.regionTrackerStoreRef = it }

    override val regionTrackerController = RegionTrackerController(
        store = regionTrackerStore,
        isConnectedProvider = { with(host) { session.state.value == ConnectionState.CONNECTED } },
        queryRegionByNameIfIdle = { regionName ->
            with(host) { session.queryTrackedRegionByNameIfIdle(regionName) }
        },
        scope = scope,
        ioDispatcher = persistenceIoDispatcher,
    )

    override val hypergridPassportController = HypergridPassportController(
        store = hypergridPassportStore,
        scope = scope,
        ioDispatcher = persistenceIoDispatcher,
    )

    override val pendingCrossGridTeleportTarget = MutableStateFlow<SlurlDestination?>(null)

    override fun requestHypergridPassportHopBack(entry: HypergridPassportEntry) {
        pendingTeleportPrompt.value = entry.toSlurlDestination()
    }

    /** Shared pre-teleport crowd readiness coordinator intercepting all teleport entry points. */
    override val preTeleportReadinessCoordinator: PreTeleportReadinessCoordinator = createViewerHostPreTeleportReadinessCoordinator(runtime, this)

    override val preTeleportReadinessPrompt: StateFlow<PreTeleportReadinessPrompt?> =
        preTeleportReadinessCoordinator.pendingPrompt

    override val spatialPinStore = SpatialPinStore(
        rootDir = File(app.filesDir, "spatial_pins"),
    ).also { spatialPinStoreRef = it }

    override val studioBuildSyncManifestStore = FileStudioBuildSyncManifestStore(
        rootDir = File(app.filesDir, "studio_build_sync"),
        maxTotalBytes = prefs.deviceTierDefaults.studioBuildSyncManifestMaxBytes,
        freeSpaceProvider = runtime::queryFreeDiskBytesFor,
    ).also { studioBuildSyncManifestStoreRef = it }

    override val eventReadyKitCoordinator = createViewerHostEventReadyKitCoordinator(runtime, this)

    internal val _shareLanguageWithObjects: MutableStateFlow<Boolean> = MutableStateFlow(
        prefs.shareLanguageWithObjects,
    )

    override val shareLanguageWithObjects: StateFlow<Boolean> = _shareLanguageWithObjects.asStateFlow()

    /** Maximum rendered objects in the 3D viewport (300..2000). */
    override val maxDrawnObjects = MutableStateFlow(prefs.maxDrawnObjects)

    /**
     * Configurable grace period before unmounting the 3D viewport and running constrained aggressive trim
     * after the app enters the background. Defaults to 10s, aligned with `AgentPause` background throttling.
     */
    override var backgroundWorldTeardownGraceMs: Long = DEFAULT_BACKGROUND_WORLD_TEARDOWN_GRACE_MS

    /**
     * True once the app has remained in the background past [backgroundWorldTeardownGraceMs] with
     * [keepWorldSceneInBackground] disabled, signaling `Root` to unmount `worldViewport`.
     */
    override val backgroundWorldTeardownActive: StateFlow<Boolean> = _backgroundWorldTeardownActive.asStateFlow()

    private val _parcelBudgetFocusLocalId = MutableStateFlow<Long?>(null)

    /** Optional object localId highlighted when opening Parcel Budget Inspector from a 3D X-Ray badge. */
    override val parcelBudgetFocusLocalId: StateFlow<Long?> = _parcelBudgetFocusLocalId.asStateFlow()

    override fun setParcelBudgetFocusLocalId(localId: Long?) {
        with(host) {
            _parcelBudgetFocusLocalId.value = localId
        }
    }

    override fun clearParcelBudgetFocusLocalId() {
        _parcelBudgetFocusLocalId.value = null
    }

    /** Controls whether World 3D HUD overlays render plain-language labels or raw technical telemetry. */
    override val telemetryVerbosity = MutableStateFlow(prefs.telemetryVerbosity)

    override val parcelBeatHub get() = with(host) { danceDeckController.parcelBeatHub }

    /** Independent Compact Density Mode override applying tighter spacing while keeping 48dp touch targets. */
    override val compactDensityEnabled = MutableStateFlow(prefs.compactDensityEnabled)

    /** External SLurl destination waiting to prefill LoginScreen's start location when disconnected. */
    override val pendingLoginDestination = MutableStateFlow<SlurlDestination?>(null)

    /** Inbound `linkpoint://pair/local-region?...` invite (e.g. via NFC tap) awaiting confirmation. */
    override val pendingLocalRegionPairing = MutableStateFlow<app.linkpoint.core.tools.PairingPayload.LocalRegion?>(null)

    /** External SLurl destination awaiting explicit resident confirmation before teleporting in-session. */
    override val pendingTeleportPrompt = MutableStateFlow<SlurlDestination?>(null)

    /** SLurl destination queued from chat or social cards to prefill and view on the World Map tab. */
    override val pendingMapDestination = MutableStateFlow<SlurlDestination?>(null)

    /** In-app parcel info inspector opened via a `secondlife:///app/parcel/<uuid>/about` URI. */
    override val parcelInspectorState = MutableStateFlow<UriParcelInspectorState?>(null)

    /** Transient remote/minimap-inspected parcel target for About Land (`ParcelAdminScreen`) without mutating active `session.parcel`. */
    override val aboutLandTargetParcel = MutableStateFlow<ParcelInfo?>(null)

    override fun setAboutLandTargetParcel(parcel: ParcelInfo?) {
        aboutLandTargetParcel.value = parcel
    }

    /** In-app classified inspector opened via a `secondlife:///app/classified/<uuid>/about` URI. */
    override val classifiedInspectorState = MutableStateFlow<UriClassifiedInspectorState?>(null)

    /** In-app event inspector opened via a `secondlife:///app/event/<id>/about` URI. */
    override val eventInspectorState = MutableStateFlow<UriEventInspectorState?>(null)

    internal var parcelInspectorJob: kotlinx.coroutines.Job? = null

    internal var classifiedInspectorJob: kotlinx.coroutines.Job? = null

    internal var eventInspectorJob: kotlinx.coroutines.Job? = null

    /** Persisted + live recent teleport locations for the searchable dropdown picker (newest first). */
    override val recentTeleportLocations = MutableStateFlow(prefs.loadRecentTeleportLocations(prefs.gridKey))

    override val buildTransformClipboard = MutableStateFlow(BuildTransformClipboard())

    override val buildGridSettings = MutableStateFlow(prefs.loadBuildGridSettings())

    override fun updateBuildGridSettings(transform: (app.linkpoint.core.scene.BuildGridSettings) -> app.linkpoint.core.scene.BuildGridSettings) {
        with(host) {
            val next = transform(buildGridSettings.value).sanitized()
            if (next == buildGridSettings.value) return
            prefs.saveBuildGridSettings(next)
            buildGridSettings.value = next
            val currentFilter = renderDebugFilter.value
            if (currentFilter.showLightRadius != next.showLightRadius ||
                currentFilter.showSoundRadius != next.showSoundRadius ||
                currentFilter.showHiddenSelection != next.showHiddenSelection
            ) {
                renderDebugFilter.value = currentFilter.copy(
                    showLightRadius = next.showLightRadius,
                    showSoundRadius = next.showSoundRadius,
                    showHiddenSelection = next.showHiddenSelection,
                )
            }
        }
    }

    override fun releaseUnreferencedSafReadGrant(uriString: String?): Boolean = with(host) {
        safUriGrantReleaser.releaseIfUnreferenced(uriString)
    }

    override val pendingTabReturnPreserve = MutableStateFlow<Long?>(null)

    override val pendingBuildStudioEdit = MutableStateFlow<PendingBuildStudioEditRequest?>(null)
    override val pendingAttachmentFitter = MutableStateFlow<PendingAttachmentFitterRequest?>(null)

    override val pendingDesktopBuildCommand = MutableStateFlow<PendingDesktopBuildCommand?>(null)

    override val buildUndoRedoAvailability = MutableStateFlow(BuildUndoRedoAvailability())

    override val activeWorldToolName = MutableStateFlow("NONE")

    override val pendingWorldToolNavigation = MutableStateFlow<Pair<Long, String>?>(null)

    internal fun releaseResources() {
        with(host) {
            if (!resourcesReleased.compareAndSet(false, true)) return
            val _ = runCatching { layoutPackController.commitLayoutState() }
            val _ = runCatching { unregisterExactAlarmPermissionReceiver() }
            val _ = runCatching { backgroundKeepaliveScheduler.stop() }
            val _ = runCatching { unregisterSpokenReadoutOutputListeners() }
            val _ = runCatching { bluetoothAudioMonitor.stop() }
            val _ = runCatching { carModeMonitor.stop() }
            val _ = runCatching { commuteBriefingController.stop() }
            val _ = runCatching { dndPresenceSyncController.stop() }
            val _ = runCatching { systemAudioPolicyGate.stopObserving() }
            val _ = runCatching { soundController.release() }
            val _ = runCatching { uiSounds.release() }
            val _ = runCatching { spokenReadout.release() }
            val _ = runCatching { documentAudioReader.release() }
            val _ = runCatching { runtime.sharedTtsEngine.shutdown() }
            val _ = runCatching { notificationTonePreview.release() }
            val _ = runCatching { inventorySoundPreview.release() }
            val _ = runCatching { incomingCallRingtone.release() }
            val _ = runCatching { voiceTelecomCoordinator.close() }
            val _ = runCatching { castCoordinator.release() }
            val _ = runCatching { voiceEngine.release() }
            val _ = runCatching { audioFocusCoordinator.release() }
            val _ = runCatching { sharedRenderPool.shutdown() }
        }
    }

    override fun openRegionRestartEvacuationUi() = with(host) {
        openRegionRestartEvacuationUiImpl()
    }

    override fun releaseHardwarePttHold(clearToggleDownTracking: Boolean) = with(host) {
        releaseHardwarePttHoldImpl(clearToggleDownTracking)
    }

    override fun runBackgroundCacheMaintenanceNow() = with(host) {
        runBackgroundCacheMaintenanceNowImpl()
    }

    /**
     * Sync a new account maturity rating with the connected grid and persist the confirmed
     * server value in [Prefs] for non-authoritative offline display.
     */
    override suspend fun updateAccountMaturity(
        target: app.linkpoint.core.model.MaturityRating,
    ): Result<app.linkpoint.core.model.MaturityRating> = with(host) {
        session.updateAccountMaturity(target).onSuccess { confirmed ->
            prefs.lastSyncedMaturityRating = confirmed.code
            lastSyncedMaturityRating.value = confirmed.code
        }
    }

    /**
     * Raise the account's maturity rating to its server-permitted maximum and automatically
     * retry the blocked teleport once the simulator confirms the update.
     */
    override fun raiseAccountMaturityAndRetryTeleport() {
        with(host) {
            val state = session.accountMaturity.value
            val target = state.maxAllowed ?: return
            if (!state.canRaise) return
            scope.launch {
                val result = updateAccountMaturity(target)
                if (result.isSuccess) {
                    session.retryTeleport()
                }
            }
        }
    }

    /** Launch a teleport on [scope] so dismissing a modal (e.g. Picks / Classifieds) does not cancel it. */
    override fun teleportToLocation(regionName: String, x: Float, y: Float, z: Float) {
        with(host) {
            if (isGuestHandoffActive) return
            if (session.state.value != ConnectionState.CONNECTED) return
            val target = regionName.trim()
            if (target.isEmpty()) return
            scope.launch {
                val _ = runCatching { session.teleport(target, x, y, z) }
            }
        }
    }

    /** Launch a teleport to a saved recent location entry from the searchable dropdown. */
    override fun teleportToHistoryLocation(entry: TeleportHistoryEntry) {
        with(host) {
            if (isGuestHandoffActive) return
            if (session.state.value != ConnectionState.CONNECTED) return
            scope.launch {
                val _ = runCatching {
                    if (!session.teleportToHistoryEntry(entry)) {
                        session.teleport(entry.regionName, entry.x, entry.y, entry.z)
                    }
                }
            }
        }
    }

    /** Resolve [parcelId] via `ParcelInfoRequest` and teleport to it on [scope] when connected. */
    override fun teleportToParcel(parcelId: UUID) {
        with(host) {
            if (isGuestHandoffActive) return
            if (session.state.value != ConnectionState.CONNECTED) return
            scope.launch {
                try {
                    val _ = session.teleportToParcel(parcelId)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // Session notices report teleport failures to the user.
                }
            }
        }
    }

    /** Clear persisted recent teleport locations for the active grid. */
    override fun clearRecentTeleportLocations() {
        with(host) {
            prefs.clearRecentTeleportLocations(prefs.gridKey)
            recentTeleportLocations.value = emptyList()
        }
    }

    /**
     * Restore a previously cleared teleport history [snapshot] for [gridKey], merging with any
     * newer teleports recorded in the meantime via [TeleportHistoryFilter.mergeRecent].
     * Updates [recentTeleportLocations] only when [gridKey] is still the active grid.
     */
    override fun restoreRecentTeleportLocations(
        gridKey: String,
        snapshot: List<TeleportHistoryEntry>,
    ) {
        with(host) {
            if (snapshot.isEmpty()) return
            val currentForGrid = if (prefs.gridKey == gridKey) {
                TeleportHistoryFilter.mergeRecent(
                    incoming = recentTeleportLocations.value,
                    existing = prefs.loadRecentTeleportLocations(gridKey),
                )
            } else {
                prefs.loadRecentTeleportLocations(gridKey)
            }
            val merged = TeleportHistoryFilter.mergeRecent(
                incoming = currentForGrid,
                existing = snapshot,
            )
            prefs.saveRecentTeleportLocations(gridKey, merged)
            if (prefs.gridKey == gridKey) {
                recentTeleportLocations.value = merged
            }
        }
    }

    /** Switch to the Map tab and prefill [dest] so the resident can inspect or teleport from the map. */
    override fun openLocationOnMap(dest: SlurlDestination) {
        with(host) {
            pendingMapDestination.value = dest
            requestAppNavigation(tab = "MAP")
        }
    }

    override fun consumePendingMapDestination() {
        with(host) {
            pendingMapDestination.value = null
        }
    }

    /** Save an explicit SLurl destination into persisted recent teleport locations for quick access. */
    override fun saveLandmarkDestination(dest: SlurlDestination) {
        with(host) {
            val activeGrid = prefs.gridKey
            val entry = TeleportHistoryEntry(
                regionName = dest.region,
                regionHandle = 0L,
                x = dest.x.toFloat(),
                y = dest.y.toFloat(),
                z = dest.z.toFloat(),
                timestampMs = System.currentTimeMillis(),
            )
            val merged = TeleportHistoryFilter.mergeRecent(
                incoming = listOf(entry),
                existing = prefs.loadRecentTeleportLocations(activeGrid),
            )
            prefs.saveRecentTeleportLocations(activeGrid, merged)
            recentTeleportLocations.value = merged
        }
    }

    override fun dismissLocalRegionPairing() {
        with(host) {
            pendingLocalRegionPairing.value = null
        }
    }

    override fun openParcelInspector(parcelId: UUID) = with(host) {
        openParcelInspectorImpl(parcelId)
    }

    override fun dismissParcelInspector() {
        with(host) {
            parcelInspectorJob?.cancel()
            parcelInspectorState.value = null
        }
    }

    override fun openClassifiedInspector(classifiedId: UUID) = with(host) {
        openClassifiedInspectorImpl(classifiedId)
    }

    override fun dismissClassifiedInspector() {
        with(host) {
            classifiedInspectorJob?.cancel()
            classifiedInspectorState.value = null
        }
    }

    override fun openEventInspector(eventId: Long) = with(host) {
        openEventInspectorImpl(eventId)
    }

    override fun dismissEventInspector() {
        with(host) {
            eventInspectorJob?.cancel()
            eventInspectorState.value = null
        }
    }

    override fun consumePendingLoginDestination() {
        with(host) {
            pendingLoginDestination.value = null
        }
    }

    override fun dismissPendingTeleport() {
        with(host) {
            pendingTeleportPrompt.value = null
        }
    }

    override fun confirmPendingTeleport() = with(host) {
        confirmPendingTeleportImpl()
    }

    override fun setCompactDensityEnabled(enabled: Boolean) {
        with(host) {
            prefs.compactDensityEnabled = enabled
            compactDensityEnabled.value = enabled
        }
    }

    override fun setShareLanguageWithObjects(enabled: Boolean) {
        with(host) {
            prefs.shareLanguageWithObjects = enabled
            _shareLanguageWithObjects.value = enabled
            syncAgentLanguageToSession()
        }
    }

    override fun setLovenseIntensityCap(cap: Int) {
        with(host) {
            val clamped = cap.coerceIn(LovenseConfig.MIN_INTENSITY_CAP, LovenseConfig.MAX_INTENSITY_CAP)
            prefs.lovenseIntensityCap = clamped
            val updated = lovenseConfig.value.copy(intensityCap = clamped).normalized()
            lovenseConfig.value = updated
            session.configureLovense(updated)
        }
    }

    override fun revokeLovenseObject(objectId: UUID) = with(host) {
        session.lovense.revokeObject(objectId)
    }

    /** Route a location/SLURL teleport through the shared pre-teleport crowd readiness coordinator. */
    override fun requestPreTeleportLocation(
        regionName: String,
        x: Float,
        y: Float,
        z: Float,
        displayTitle: String,
        origin: PreTeleportOrigin,
    ) {
        with(host) {
            val target = regionName.trim()
            if (target.isEmpty() || session.state.value != ConnectionState.CONNECTED) return
            preTeleportReadinessCoordinator.requestTeleport(
                PreTeleportRequest(
                    displayTitle = displayTitle.trim().takeIf { it.isNotEmpty() } ?: target,
                    regionName = target,
                    x = x.toInt(),
                    y = y.toInt(),
                    z = z.toInt(),
                    origin = origin,
                    executeTeleport = {
                        session.teleport(target, x, y, z)
                    },
                ),
            )
        }
    }

    /** Route a landmark teleport through the shared pre-teleport crowd readiness coordinator. */
    override fun requestPreTeleportLandmark(
        assetId: UUID,
        landmarkName: String,
        regionName: String?,
        x: Int?,
        y: Int?,
        z: Int?,
        gridX: Int?,
        gridY: Int?,
        origin: PreTeleportOrigin,
    ) {
        with(host) {
            if (session.state.value != ConnectionState.CONNECTED) return
            val cachedResolved = session.resolvedLandmarks.value.values.firstOrNull { it.assetId == assetId }
            val resolvedRegionName = regionName?.trim()?.takeIf { it.isNotEmpty() }
                ?: cachedResolved?.regionName?.trim()?.takeIf { it.isNotEmpty() }
            val resolvedGridX = gridX ?: cachedResolved?.gridX
            val resolvedGridY = gridY ?: cachedResolved?.gridY
            val resolvedX = x ?: cachedResolved?.localX?.toInt()
            val resolvedY = y ?: cachedResolved?.localY?.toInt()
            val resolvedZ = z ?: cachedResolved?.localZ?.toInt()
            preTeleportReadinessCoordinator.requestTeleport(
                PreTeleportRequest(
                    displayTitle = landmarkName.trim().takeIf { it.isNotEmpty() } ?: (resolvedRegionName ?: "Landmark"),
                    regionName = resolvedRegionName,
                    x = resolvedX,
                    y = resolvedY,
                    z = resolvedZ,
                    gridX = resolvedGridX,
                    gridY = resolvedGridY,
                    origin = origin,
                    resolveTargetMetadata = if (resolvedRegionName == null && (resolvedGridX == null || resolvedGridY == null)) {
                        {
                            val parsed = session.fetchLandmarkAsset(assetId)
                            if (parsed != null) {
                                val gx = parsed.gridX.takeIf { parsed.regionHandle != 0L }
                                val gy = parsed.gridY.takeIf { parsed.regionHandle != 0L }
                                PreTeleportResolvedTarget(
                                    regionName = if (gx != null && gy != null) {
                                        session.mapBlocks.value[gx to gy]?.name?.takeIf { it.isNotBlank() }
                                    } else {
                                        null
                                    },
                                    x = parsed.localX.toInt(),
                                    y = parsed.localY.toInt(),
                                    z = parsed.localZ.toInt(),
                                    gridX = gx,
                                    gridY = gy,
                                )
                            } else {
                                null
                            }
                        }
                    } else {
                        null
                    },
                    executeTeleport = {
                        session.teleportToLandmark(assetId, landmarkName)
                    },
                ),
            )
        }
    }

    /** Route a teleport-history entry through the shared pre-teleport crowd readiness coordinator. */
    override fun requestPreTeleportHistory(
        entry: TeleportHistoryEntry,
        origin: PreTeleportOrigin,
    ) {
        with(host) {
            if (session.state.value != ConnectionState.CONNECTED) return
            val gx = entry.gridX.takeIf { entry.regionHandle != 0L }
            val gy = entry.gridY.takeIf { entry.regionHandle != 0L }
            preTeleportReadinessCoordinator.requestTeleport(
                PreTeleportRequest(
                    displayTitle = entry.regionName,
                    regionName = entry.regionName,
                    x = entry.x.toInt(),
                    y = entry.y.toInt(),
                    z = entry.z.toInt(),
                    gridX = gx,
                    gridY = gy,
                    origin = origin,
                    executeTeleport = {
                        if (!session.teleportToHistoryEntry(entry)) {
                            session.teleport(entry.regionName, entry.x, entry.y, entry.z)
                        }
                    },
                ),
            )
        }
    }

    override fun confirmPreTeleportNormal() {
        with(host) {
            preTeleportReadinessCoordinator.confirmNormalTeleport()
        }
    }

    override fun skipAndRetryLaterPreTeleport() {
        with(host) {
            preTeleportReadinessCoordinator.skipAndRetryLater()
        }
    }

    override fun cancelPreTeleportReadiness() {
        with(host) {
            preTeleportReadinessCoordinator.cancel()
        }
    }

    override fun setMaxDrawnObjects(count: Int) {
        with(host) {
            prefs.maxDrawnObjects = count
            maxDrawnObjects.value = prefs.maxDrawnObjects
        }
    }

    override fun startWalkToWaypoint(x: Float, y: Float, z: Float?, label: String?): Boolean {
        with(host) {
            val reg = session.region.value
            val maxX = ((RegionInfo.sanitizeSizeMeters(reg?.regionSizeX) ?: RegionInfo.DEFAULT_SIZE_METERS) - 1f).coerceAtLeast(1f)
            val maxY = ((RegionInfo.sanitizeSizeMeters(reg?.regionSizeY) ?: RegionInfo.DEFAULT_SIZE_METERS) - 1f).coerceAtLeast(1f)
            val cx = x.coerceIn(1f, maxX)
            val cy = y.coerceIn(1f, maxY)
            val ok = session.startAutoPilotTo(cx, cy, z, label = label)
            if (ok && session.autoPilot.value !is AutoPilotState.Idle) {
                miniMapState.update { it.copy(activeWaypoint = WaypointTarget(cx, cy, z, label)) }
            } else {
                miniMapState.update { it.copy(activeWaypoint = null) }
            }
            return ok
        }
    }

    override fun stopWalkToWaypoint(reason: String) {
        with(host) {
            session.stopAutoPilot(reason)
            miniMapState.update { it.copy(activeWaypoint = null) }
        }
    }

    override fun activeSpatialPinGridKey(): String = with(host) {
        resolveActiveSpatialPinGridKey()
    }

    override fun activeSpatialPinAccountScope(): String = with(host) {
        resolveActiveSpatialPinAccountScope()
    }

    /** Only a currently connected account and matching grid namespace may publish world pins. */
    override fun currentSpatialPinRenderScope(): SpatialPinRenderScope? = with(host) {
        resolveSpatialPinRenderScope(
            connected = session.state.value == ConnectionState.CONNECTED,
            expectedResidentId = spatialPinLoginResidentId,
            residentId = session.selfId,
            accountScope = resolveActiveAccountScopeOrNull(),
            sessionGrid = prefs.canonicalGridCacheKey(activeSessionGridKey, prefs.loadCustomGrids()),
            activeGrid = activeGridCacheKey.value,
            region = session.region.value,
            accountEpoch = spatialPinAccountEpoch.value,
        )
    }

    override fun runRoutineFromTrigger(
        routineId: String,
        triggerSource: String,
        userInitiated: Boolean,
        actor: app.linkpoint.core.mcp.McpAuditActor,
    ): Boolean = with(host) {
        mcpController.runRoutineFromTrigger(
            routineId = routineId,
            triggerSource = triggerSource,
            userInitiated = userInitiated,
            actor = actor,
        )
    }

    override fun moveCustomRoutine(routineId: String, delta: Int) = with(host) {
        mcpController.moveCustomRoutine(routineId, delta)
    }

    /**
     * Queues a one-shot request to select the live scene object [localId] in `BuildStudioSheet`
     * on [initialTab] and switches the app destination to `WORLD`.
     */
    override fun requestBuildStudioEdit(
        localId: Long,
        initialTab: BuildStudioTab,
    ) {
        with(host) {
            val stamp = System.nanoTime()
            pendingBuildStudioEdit.value = PendingBuildStudioEditRequest(
                requestId = stamp,
                localId = localId,
                initialTab = initialTab,
            )
            requestAppNavigation(tab = "WORLD", clearMoreScreen = true)
        }
    }

    override fun consumeBuildStudioEdit(requestId: Long) {
        with(host) {
            if (pendingBuildStudioEdit.value?.requestId == requestId) pendingBuildStudioEdit.value = null
        }
    }

    /**
     * Queues a one-shot request to open `AttachmentFitterStudioSheet` for the live worn attachment
     * [localId] and switches the app destination to `WORLD` without opening `BuildStudioTab.OBJECT`.
     */
    override fun requestAttachmentFitter(localId: Long) {
        with(host) {
            val stamp = System.nanoTime()
            pendingAttachmentFitter.value = PendingAttachmentFitterRequest(
                requestId = stamp,
                localId = localId,
            )
            val _ = requestAppNavigation(tab = "WORLD", clearMoreScreen = true)
        }
    }

    override fun consumeAttachmentFitter(requestId: Long) {
        with(host) {
            if (pendingAttachmentFitter.value?.requestId == requestId) pendingAttachmentFitter.value = null
        }
    }

    /**
     * Queues a one-shot desktop build command for `WorldScreen` / `BuildStudioSheet`.
     *
     * `UNDO` and `REDO` are ignored when Build Studio is closed or has no available history so
     * they never unexpectedly open Build Studio. `TOGGLE_BUILD_TOOLS` only navigates to `WORLD`
     * when opening Build Studio.
     */
    override fun requestDesktopBuildCommand(command: DesktopBuildCommand) {
        with(host) {
            val isBuildStudioOpen = activeWorldToolName.value.equals("BUILD_STUDIO", ignoreCase = true)
            when (command) {
                DesktopBuildCommand.UNDO -> {
                    if (!isBuildStudioOpen || !buildUndoRedoAvailability.value.canUndo) return
                }

                DesktopBuildCommand.REDO -> {
                    if (!isBuildStudioOpen || !buildUndoRedoAvailability.value.canRedo) return
                }

                DesktopBuildCommand.TOGGLE_BUILD_TOOLS -> {
                    val requestId = navigationRequestSeq.incrementAndGet()
                    pendingDesktopBuildCommand.value = PendingDesktopBuildCommand(
                        requestId = requestId,
                        command = command,
                    )
                    if (!isBuildStudioOpen) {
                        val _ = requestAppNavigation(tab = "WORLD", clearMoreScreen = true)
                    }
                    return
                }

                DesktopBuildCommand.MODE_FOCUS,
                DesktopBuildCommand.MODE_MOVE,
                DesktopBuildCommand.MODE_ROTATE,
                DesktopBuildCommand.MODE_STRETCH,
                -> {
                    val requestId = navigationRequestSeq.incrementAndGet()
                    pendingDesktopBuildCommand.value = PendingDesktopBuildCommand(
                        requestId = requestId,
                        command = command,
                    )
                    val _ = requestAppNavigation(tab = "WORLD", clearMoreScreen = true)
                    return
                }
            }
            val requestId = navigationRequestSeq.incrementAndGet()
            pendingDesktopBuildCommand.value = PendingDesktopBuildCommand(
                requestId = requestId,
                command = command,
            )
        }
    }

    override fun consumeDesktopBuildCommand(requestId: Long) {
        with(host) {
            if (pendingDesktopBuildCommand.value?.requestId == requestId) {
                pendingDesktopBuildCommand.value = null
            }
        }
    }

    override fun reportBuildUndoRedoAvailability(canUndo: Boolean, canRedo: Boolean) {
        with(host) {
            val next = BuildUndoRedoAvailability(canUndo = canUndo, canRedo = canRedo)
            if (buildUndoRedoAvailability.value != next) {
                buildUndoRedoAvailability.value = next
            }
        }
    }

    override fun reportWorldTool(toolName: String) {
        with(host) {
            activeWorldToolName.value = toolName
        }
    }

    override fun consumeWorldToolNavigation(requestId: Long) {
        with(host) {
            if (pendingWorldToolNavigation.value?.first == requestId) pendingWorldToolNavigation.value = null
        }
    }

    override fun setTelemetryVerbosity(verbosity: TelemetryVerbosity) {
        with(host) {
            prefs.telemetryVerbosity = verbosity
            telemetryVerbosity.value = verbosity
            bugReporter.recordBreadcrumb("settings", "Telemetry verbosity set to ${verbosity.storageKey}")
        }
    }

    /**
     * Batch-requests missing object properties and resident names for up to [maxRequests]
     * unnamed in-sight objects and briefly waits up to [timeoutMs] for replies so the
     * self-diagnostic export can label scene entities accurately.
     */
    override suspend fun resolveNamesForObjects(
        requests: List<Pair<Long, UUID?>>,
        maxRequests: Int,
        timeoutMs: Long,
    ) {
        with(host) {
            if (requests.isEmpty()) return
            val capped = requests.distinctBy { it.first }.take(maxRequests)
            val trackedObjects = ArrayList<Pair<Long, UUID?>>(capped.size)
            val trackedAgents = HashSet<UUID>()
            for ((localId, fullId) in capped) {
                val simObj = session.scene.get(localId)
                if (simObj?.isAvatar == true) {
                    val avId = fullId ?: simObj.fullId
                    if (avId != null && trackedAgents.add(avId)) {
                        session.requestAgentName(avId)
                    }
                } else {
                    session.requestObjectProperties(localId, fullId)
                    trackedObjects += localId to (fullId ?: simObj?.fullId)
                    val ownerId = simObj?.ownerId
                    if (ownerId != null && (ownerId.mostSignificantBits != 0L || ownerId.leastSignificantBits != 0L)) {
                        if (trackedAgents.add(ownerId)) {
                            session.requestAgentName(ownerId)
                        }
                    }
                }
            }
            val deadline = System.currentTimeMillis() + timeoutMs.coerceAtLeast(0L)
            while (System.currentTimeMillis() < deadline) {
                val allObjsResolved = trackedObjects.all { (id, uuid) ->
                    val props = session.objectPropertiesFor(id, uuid)
                    !props?.name.isNullOrBlank() || (uuid != null && !session.knownName(uuid).isNullOrBlank())
                }
                val allAgentsResolved = trackedAgents.all { !session.knownName(it).isNullOrBlank() }
                if (allObjsResolved && allAgentsResolved) break
                kotlinx.coroutines.delay(150L)
            }
        }
    }

    override fun hasActiveWorldViewport(): Boolean = with(host) {
        appInForeground.value && activeWorldCaptureHook != null
    }

    override fun setMovementControlStyle(style: MovementControlStyle) = with(host) {
        setMovementControlStyleImpl(style)
    }

    override fun setJoystickHorizontalMode(mode: JoystickHorizontalMode) = with(host) {
        setJoystickHorizontalModeImpl(mode)
    }

    override fun setThumbstickPlacement(placement: ThumbstickPlacement) = with(host) {
        setThumbstickPlacementImpl(placement)
    }

    override fun setHudMovementPadScale(scale: Float) = with(host) {
        updateHudOverlayLayoutSettings { it.copy(movementPadScale = scale) }
    }

    override fun setHudHopItineraryScale(scale: Float) = with(host) {
        updateHudOverlayLayoutSettings { it.copy(hopItineraryScale = scale) }
    }

    override fun setHud2dClusterPosition(
        clusterId: Hud2dClusterId,
        position: Hud2dClusterPosition,
        orientation: Hud2dLayoutOrientation,
    ) = with(host) {
        updateHudOverlayLayoutSettings { it.withClusterPosition(clusterId, position, orientation) }
    }

    override fun clearHud2dClusterPosition(
        clusterId: Hud2dClusterId,
        orientation: Hud2dLayoutOrientation,
    ) = with(host) {
        updateHudOverlayLayoutSettings { it.withoutClusterPosition(clusterId, orientation) }
    }

    override fun resetHud2dClusterPositions(
        orientation: Hud2dLayoutOrientation,
    ) = with(host) {
        updateHudOverlayLayoutSettings { it.withClearedClusterPositions(orientation) }
    }

    override fun setHudMovementPadVisible(visible: Boolean) = with(host) {
        setHudMovementPadVisibleImpl(visible)
    }

    override fun setHudHopItineraryVisible(visible: Boolean) = with(host) {
        setHudHopItineraryVisibleImpl(visible)
    }

    /** Load and apply the persisted custom Favorites order for the active avatar and grid. */
    override fun syncFavoriteLandmarkOrderFromPrefs() = with(host) {
        syncFavoriteLandmarkOrderFromPrefsImpl()
    }

    /** Persist and apply a custom ordered list of Favorite landmark item UUIDs. */
    override fun saveFavoriteLandmarkOrder(orderedIds: List<UUID>) = with(host) {
        saveFavoriteLandmarkOrderImpl(orderedIds)
    }

    /**
     * Move a favorite landmark up (`delta < 0`) or down (`delta > 0`) in the active resident's
     * Favorites order, persisting immediately and updating [ViewerSession.favoriteLandmarks]
     * (and therefore `FavoritesBar`) in real time.
     */
    override fun moveFavoriteLandmark(itemId: UUID, delta: Int): Boolean = with(host) {
        moveFavoriteLandmarkImpl(itemId, delta)
    }

    override fun currentHostSlurl(): String = with(host) {
        teleportRallyController.currentHostSlurl()
    }

    override fun startTeleportRally(
        title: String,
        onlineTargets: List<Pair<UUID, String>>,
        offlineTargets: List<Pair<UUID, String>>,
        message: String,
        sendOfflineSlurl: Boolean,
        onComplete: ((sentCount: Int) -> Unit)?,
    ) = with(host) {
        startTeleportRallyImpl(title, onlineTargets, offlineTargets, message, sendOfflineSlurl, onComplete)
    }

    override fun resendTeleportRallyToPending(onComplete: ((sentCount: Int) -> Unit)?) = with(host) {
        teleportRallyController.resendTeleportRallyToPending(onComplete)
    }

    override fun dismissTeleportRally() = with(host) {
        teleportRallyController.dismissTeleportRally()
    }

    override fun announceCurrentTrackNow(): Boolean = with(host) {
        performanceDeckController.announceCurrentTrackNow()
    }

    override fun pushPerformanceBookmarkToParcel(bookmark: StreamBookmark): Boolean = with(host) {
        performanceDeckController.pushBookmarkToParcel(bookmark)
    }

    override fun removeSavedAccount(profile: SavedAccountProfile, alsoClearPassword: Boolean) = with(host) {
        removeSavedAccountImpl(profile, alsoClearPassword)
    }

    override fun updateSavedAccountIdentity(
        profile: SavedAccountProfile,
        accentColorKey: String?,
        roleBadge: String?,
        notificationToneUri: String?,
        useDistinctNotificationGroup: Boolean,
    ) = with(host) {
        updateSavedAccountIdentityImpl(
            profile = profile,
            accentColorKey = accentColorKey,
            roleBadge = roleBadge,
            notificationToneUri = notificationToneUri,
            useDistinctNotificationGroup = useDistinctNotificationGroup,
        )
    }

    override fun queueOfflineStudioBuildSync(
        projectId: String,
        projectName: String,
        pfsFilePath: String,
        targetRegionName: String?,
        targetRegionHandle: Long?,
        targetParcelName: String?,
        uploadBundledAssets: Boolean,
        approvedUploadFeeLinden: Int?,
        conflictResolution: StudioBuildConflictResolution,
        manifestProvenanceToken: String?,
        allowInPlaceUpdates: Boolean,
        replaceExistingItemId: String?,
    ): OfflineOutboxResult<OfflineOutboxItem> = with(host) {
        queueOfflineStudioBuildSyncImpl(
            projectId = projectId,
            projectName = projectName,
            pfsFilePath = pfsFilePath,
            targetRegionName = targetRegionName,
            targetRegionHandle = targetRegionHandle,
            targetParcelName = targetParcelName,
            uploadBundledAssets = uploadBundledAssets,
            approvedUploadFeeLinden = approvedUploadFeeLinden,
            conflictResolution = conflictResolution,
            manifestProvenanceToken = manifestProvenanceToken,
            allowInPlaceUpdates = allowInPlaceUpdates,
            replaceExistingItemId = replaceExistingItemId,
        )
    }

    override fun queueOfflineStudioBuildSync(
        projectId: String,
        projectName: String,
        enqueueId: String,
        targetRegionName: String?,
        targetRegionHandle: Long?,
        targetParcelName: String?,
        uploadBundledAssets: Boolean,
        approvedUploadFeeLinden: Int?,
        conflictResolution: StudioBuildConflictResolution,
        manifestProvenanceToken: String?,
        allowInPlaceUpdates: Boolean,
        replaceExistingItemId: String?,
        writeArchive: (FileOutputStream) -> Unit,
    ): OfflineOutboxResult<OfflineOutboxItem> = with(host) {
        queueOfflineStudioBuildSyncImpl(
            projectId = projectId,
            projectName = projectName,
            enqueueId = enqueueId,
            targetRegionName = targetRegionName,
            targetRegionHandle = targetRegionHandle,
            targetParcelName = targetParcelName,
            uploadBundledAssets = uploadBundledAssets,
            approvedUploadFeeLinden = approvedUploadFeeLinden,
            conflictResolution = conflictResolution,
            manifestProvenanceToken = manifestProvenanceToken,
            allowInPlaceUpdates = allowInPlaceUpdates,
            replaceExistingItemId = replaceExistingItemId,
            writeArchive = writeArchive,
        )
    }
}
