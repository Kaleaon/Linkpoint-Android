package app.linkpoint.viewer

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.os.Build
import app.linkpoint.core.DeviceHardwareProfile
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.cache.BackgroundAssetCacheEngine
import app.linkpoint.core.cache.CacheBucket
import app.linkpoint.core.image.StudioLocalAssetStore
import app.linkpoint.core.login.DestinationKind
import app.linkpoint.core.login.Grid
import app.linkpoint.core.mcp.AutomationRuleEngine
import app.linkpoint.core.mcp.QuickRoutineRunner
import app.linkpoint.core.mcp.QuickRoutineStatus
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.ObjectPropertiesInfo
import app.linkpoint.core.net.AutoReconnectState
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.NetworkMonitor
import app.linkpoint.core.net.ProxyConfig
import app.linkpoint.core.scene.AssetBlacklistStore
import app.linkpoint.core.scene.AvatarComplexityReport
import app.linkpoint.core.scene.FileStudioBuildSyncManifestStore
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WorldPicker
import app.linkpoint.core.tools.ContactSetState
import app.linkpoint.core.tools.TeleportRallyState
import app.linkpoint.core.voice.VoiceSessionState
import app.linkpoint.viewer.audio.LocalUiSounds
import app.linkpoint.viewer.audio.ParcelAudioPlayer
import app.linkpoint.viewer.audio.SoundController
import app.linkpoint.viewer.data.*
import app.linkpoint.viewer.diagnostics.AutoBugReporter
import app.linkpoint.viewer.locale.AppLocaleController
import app.linkpoint.viewer.security.LoginCredentialGateway
import app.linkpoint.viewer.world.CapturedSnapshot
import app.linkpoint.viewer.world.FilamentGraphicsApi
import app.linkpoint.viewer.world.RenderBackendProbe
import app.linkpoint.viewer.world.RenderEngineBackend
import app.linkpoint.viewer.world.RenderMemoryTrimmable
import app.linkpoint.viewer.world.VulkanAutoFallbackLatchCategory
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import java.io.File
import java.util.Locale
import java.util.UUID

/**
 * Application-scoped owner of the live session, so a rotation or a backgrounded activity does not
 * drop the connection. A foreground service keeps the process alive while logged in.
 */
class ViewerHost private constructor(
    internal val runtime: ViewerHostRuntime,
    private val cacheLifecycleDomain: ViewerHostCacheLifecycleDomainImpl,
    private val renderDomain: ViewerHostRenderDomainImpl,
    private val graphicsCameraDomain: ViewerHostGraphicsCameraDomainImpl,
    private val audioVoiceDomain: ViewerHostAudioVoiceDomainImpl,
    private val chatDomain: ViewerHostChatDomainImpl,
    // Initialize HUD/quick prefs before social presence so prefs.navigationLayoutSettings completes
    // one-shot legacy compactGroupsSlot migration before compactGroupsSlot is read into memory.
    private val hudQuickPrefsDomain: ViewerHostHudQuickPrefsDomainImpl,
    private val socialPresenceDomain: ViewerHostSocialPresenceDomainImpl,
    private val notificationsDomain: ViewerHostNotificationsDomainImpl,
    private val worldNavigationDomain: ViewerHostWorldNavigationDomainImpl,
    private val explorationDomain: ViewerHostExplorationDomainImpl,
    internal val inventoryAppearanceDomain: ViewerHostInventoryAppearanceDomainImpl,
    private val accountGridDomain: ViewerHostAccountGridDomainImpl,
    private val settingsDiagnosticsDomain: ViewerHostSettingsDiagnosticsDomainImpl,
) : ViewerHostRuntimeApi by runtime,
    ViewerHostCacheLifecycleDomain by cacheLifecycleDomain,
    ViewerHostRenderDomain by renderDomain,
    ViewerHostGraphicsCameraDomain by graphicsCameraDomain,
    ViewerHostAudioVoiceDomain by audioVoiceDomain,
    ViewerHostChatDomain by chatDomain,
    ViewerHostHudQuickPrefsDomain by hudQuickPrefsDomain,
    ViewerHostSocialPresenceDomain by socialPresenceDomain,
    ViewerHostNotificationsDomain by notificationsDomain,
    ViewerHostWorldNavigationDomain by worldNavigationDomain,
    ViewerHostExplorationDomain by explorationDomain,
    ViewerHostInventoryAppearanceDomain by inventoryAppearanceDomain,
    ViewerHostAccountGridDomain by accountGridDomain,
    ViewerHostSettingsDiagnosticsDomain by settingsDiagnosticsDomain {
    private constructor(runtime: ViewerHostRuntime) : this(
        runtime,
        ViewerHostCacheLifecycleDomainImpl(runtime),
        ViewerHostRenderDomainImpl(runtime),
        ViewerHostGraphicsCameraDomainImpl(runtime),
        ViewerHostAudioVoiceDomainImpl(runtime),
        ViewerHostChatDomainImpl(runtime),
        ViewerHostHudQuickPrefsDomainImpl(runtime),
        ViewerHostSocialPresenceDomainImpl(runtime),
        ViewerHostNotificationsDomainImpl(runtime),
        ViewerHostWorldNavigationDomainImpl(runtime),
        ViewerHostExplorationDomainImpl(runtime),
        ViewerHostInventoryAppearanceDomainImpl(runtime),
        ViewerHostAccountGridDomainImpl(runtime),
        ViewerHostSettingsDiagnosticsDomainImpl(runtime),
    )

    constructor(
        app: Application,
        prefs: Prefs = Prefs(app),
        bugReporter: AutoBugReporter = AutoBugReporter(app, prefs),
        httpOverride: Http? = null,
        initialEndpointPolicy: EndpointPolicy = EndpointPolicy.PUBLIC_ONLY,
        scopeDispatcher: CoroutineDispatcher = Dispatchers.Default,
        renderBackendProbeDispatcher: CoroutineDispatcher = Dispatchers.Default,
        credentialGatewayOverride: LoginCredentialGateway? = null,
        networkMonitorOverride: NetworkMonitor? = null,
        notificationIoDispatcher: CoroutineDispatcher = Dispatchers.IO,
        persistenceIoDispatcher: CoroutineDispatcher = Dispatchers.IO,
        freeSpaceProviderOverride: ((File) -> Long)? = null,
    ) : this(
        ViewerHostRuntime(
            app = app,
            prefs = prefs,
            bugReporter = bugReporter,
            httpOverride = httpOverride,
            initialEndpointPolicy = initialEndpointPolicy,
            scopeDispatcher = scopeDispatcher,
            renderBackendProbeDispatcher = renderBackendProbeDispatcher,
            credentialGatewayOverride = credentialGatewayOverride,
            networkMonitorOverride = networkMonitorOverride,
            notificationIoDispatcher = notificationIoDispatcher,
            persistenceIoDispatcher = persistenceIoDispatcher,
            freeSpaceProviderOverride = freeSpaceProviderOverride,
        ),
    )

    companion object {
        /** Default background teardown grace period aligned with `AgentPause` background throttling (~10s). */
        const val DEFAULT_BACKGROUND_WORLD_TEARDOWN_GRACE_MS: Long = 10_000L

        /** Debounce window coalescing rapid `session.friends` presence emissions before AppSearch sync. */
        const val DEFAULT_APPSEARCH_FRIENDS_SYNC_DEBOUNCE_MS: Long = 1_000L

        /** Debounce window coalescing rapid landmark/teleport emissions before AppSearch sync. */
        const val DEFAULT_APPSEARCH_LANDMARKS_SYNC_DEBOUNCE_MS: Long = 300L

        /** Debounce window coalescing rapid outfit/inventory emissions before AppSearch sync. */
        const val DEFAULT_APPSEARCH_OUTFITS_SYNC_DEBOUNCE_MS: Long = 300L

        const val ASSET_HTTP_MAX_REQUESTS_PER_HOST_STANDARD: Int = 32
        const val ASSET_HTTP_MAX_REQUESTS_STANDARD: Int = 64
        const val ASSET_HTTP_MAX_REQUESTS_PER_HOST_CONSTRAINED: Int = 16
        const val ASSET_HTTP_MAX_REQUESTS_CONSTRAINED: Int = 32

        const val CAPABILITY_HTTP_MAX_REQUESTS_PER_HOST_STANDARD: Int = 16
        const val CAPABILITY_HTTP_MAX_REQUESTS_STANDARD: Int = 48
        const val CAPABILITY_HTTP_MAX_REQUESTS_PER_HOST_CONSTRAINED: Int = 8
        const val CAPABILITY_HTTP_MAX_REQUESTS_CONSTRAINED: Int = 24

        const val EVENT_QUEUE_HTTP_MAX_REQUESTS_PER_HOST: Int = 4
        const val EVENT_QUEUE_HTTP_MAX_REQUESTS: Int = 8

        const val SHARED_HTTP_POOL_MAX_IDLE_STANDARD: Int = 16
        const val SHARED_HTTP_POOL_MAX_IDLE_CONSTRAINED: Int = 8
        const val SHARED_HTTP_POOL_KEEP_ALIVE_MINUTES: Long = 5L

        const val MESH_SCAN_MAX_PRIMS_CONSTRAINED: Int = 64
        const val MESH_SCAN_MAX_REPORTS_CONSTRAINED: Int = 100

        internal const val CHANNEL_REGISTRATION_QUEUE_KEY = "__channel_registration__"

        /**
         * Recover from a leftover render-attempt crash marker persisted in [prefs].
         *
         * - When the interrupted attempt used Vulkan (either Auto-Vulkan or explicit Vulkan),
         *   records a [VulkanAutoFallbackLatchCategory.NATIVE_CRASH] latch, keeps Filament active,
         *   steps explicit [FilamentGraphicsApi.VULKAN] down to [FilamentGraphicsApi.AUTO] so the
         *   latch applies, clears the marker, and returns `null` (no legacy GLES revert).
         * - When the interrupted attempt used Filament OpenGL ES or a legacy 2-part marker with
         *   unknown resolved API, reverts [Prefs.renderEngineBackendKey] to
         *   [RenderEngineBackend.OPENGL_ES], persists [Prefs.renderCrashRecoveryNotice], clears
         *   the marker, and returns the interrupted [FilamentGraphicsApi].
         */
        fun recoverInterruptedRenderAttempt(
            prefs: Prefs,
            currentFingerprint: String = Build.FINGERPRINT.orEmpty(),
            currentAppVersion: String = RenderBackendProbe.currentAppVersionToken(),
        ): FilamentGraphicsApi? = recoverInterruptedRenderAttemptImpl(prefs, currentFingerprint, currentAppVersion)
    }

    init {
        runtime.host = this
    }

    internal val appSearchSyncController by lazy { ViewerHostAppSearchSyncController(this) }

    internal val auroraWeatherController by lazy { ViewerHostAuroraWeatherController(this) }

    internal val avatarPoserController by lazy { ViewerHostAvatarPoserController(this) }

    internal val mcpController by lazy { ViewerHostMcpController(this) }

    internal val settingsBackupController by lazy { ViewerHostSettingsBackupController(this) }

    /** Domain facade for Aurora sky/weather effects, EEP handoff, and cinematic look presets. */
    val auroraWeather: AuroraWeatherFacade get() = auroraWeatherController

    /** Domain facade for Avatar Poser Studio, multi-avatar staging, timeline, and mocap capture. */
    val avatarPoser: AvatarPoserFacade get() = avatarPoserController

    /** Domain facade for world-event, gamepad rumble, and beat-reactive parcel music haptics. */
    val haptics: HapticsFacade get() = hapticsController

    /** Domain facade for the beat-locked Dance Deck and opt-in Synced Group Dance coordinator. */
    val danceDeck: DanceDeckFacade get() = danceDeckController

    internal val localTextureController = ViewerHostLocalTextureController(this)

    val localMeshController = ViewerHostLocalMeshController(this)

    internal val teleportRallyController = ViewerHostTeleportRallyController(this)

    val activeTeleportRally: StateFlow<TeleportRallyState?> = teleportRallyController.activeTeleportRally

    val mcpBridge = McpSessionBridgeImpl(this)

    val quickRoutineRunner = QuickRoutineRunner(policy = mcpPolicy, bridge = mcpBridge)

    val quickRoutineStatus: StateFlow<QuickRoutineStatus> = quickRoutineRunner.status

    val automationRuleEngine = AutomationRuleEngine(
        runner = quickRoutineRunner,
        policy = mcpPolicy,
        scope = scope,
        rulesProvider = { automationRulesState.value },
        routinesProvider = { allRoutinesState.value },
        onBeforeExecute = { rule, routine, triggerPayload ->
            mcpController.onBeforeAutomaticRuleExecute(rule, routine, triggerPayload)
        },
    )

    internal val toneRequestCoordinator = NotificationToneRequestCoordinator(this)

    internal val safUriGrantReleaser = SafUriGrantReleaser(this)

    internal val persistenceIoDispatcher: CoroutineDispatcher get() = runtime.persistenceIoDispatcher
    var renderBackendProbeJob: kotlinx.coroutines.Job?
        get() = runtime.renderBackendProbeJob
        internal set(value) {
            runtime.renderBackendProbeJob = value
        }
    internal val _cellularDataSaverActive get() = runtime._cellularDataSaverActive
    internal val activeEndpointPolicy get() = runtime.activeEndpointPolicy
    internal val endpointPolicy get() = runtime.endpointPolicy
    internal val activeHttpClients get() = runtime.activeHttpClients
    internal fun resolveCacheRootPath(external: Boolean): File = runtime.resolveCacheRootPath(external)
    internal fun resolveCacheRoot(external: Boolean): File = runtime.resolveCacheRoot(external)
    internal val initialGrid get() = runtime.initialGrid
    internal val initialGridCacheKey get() = runtime.initialGridCacheKey
    internal var streamingCacheRef: StreamingCacheController?
        get() = runtime.streamingCacheRef
        set(value) {
            runtime.streamingCacheRef = value
        }
    internal var soundControllerRef: SoundController?
        get() = runtime.soundControllerRef
        set(value) {
            runtime.soundControllerRef = value
        }
    internal var assetBlacklistStoreRef: AssetBlacklistStore?
        get() = runtime.assetBlacklistStoreRef
        set(value) {
            runtime.assetBlacklistStoreRef = value
        }
    internal var griefPanicShieldControllerRef: GriefPanicShieldController?
        get() = runtime.griefPanicShieldControllerRef
        set(value) {
            runtime.griefPanicShieldControllerRef = value
        }
    internal var parcelAudioRef: ParcelAudioPlayer?
        get() = runtime.parcelAudioRef
        set(value) {
            runtime.parcelAudioRef = value
        }
    internal val hapticsController get() = runtime.hapticsController
    internal val danceDeckController get() = runtime.danceDeckController
    internal var backgroundCacheRef: BackgroundAssetCacheEngine?
        get() = runtime.backgroundCacheRef
        set(value) {
            runtime.backgroundCacheRef = value
        }
    internal var webViewStorageRef: GridWebViewStorageManager?
        get() = runtime.webViewStorageRef
        set(value) {
            runtime.webViewStorageRef = value
        }
    internal var chatLogStoreRef: ChatLogStore?
        get() = runtime.chatLogStoreRef
        set(value) {
            runtime.chatLogStoreRef = value
        }
    internal var outfitLookbookStoreRef: OutfitLookbookStore?
        get() = runtime.outfitLookbookStoreRef
        set(value) {
            runtime.outfitLookbookStoreRef = value
        }
    internal var notecardDraftStoreRef: NotecardDraftStore?
        get() = runtime.notecardDraftStoreRef
        set(value) {
            runtime.notecardDraftStoreRef = value
        }
    internal var trackJournalStoreRef: TrackJournalStore?
        get() = runtime.trackJournalStoreRef
        set(value) {
            runtime.trackJournalStoreRef = value
        }
    internal var snapshotJournalStoreRef: SnapshotJournalStore?
        get() = runtime.snapshotJournalStoreRef
        set(value) {
            runtime.snapshotJournalStoreRef = value
        }
    internal var lindenLedgerStoreRef: LindenLedgerStore?
        get() = runtime.lindenLedgerStoreRef
        set(value) {
            runtime.lindenLedgerStoreRef = value
        }
    internal var offlineOutboxStoreRef: OfflineOutboxStore?
        get() = runtime.offlineOutboxStoreRef
        set(value) {
            runtime.offlineOutboxStoreRef = value
        }
    internal var hopItineraryStoreRef: HopItineraryStore?
        get() = runtime.hopItineraryStoreRef
        set(value) {
            runtime.hopItineraryStoreRef = value
        }
    internal var rentLeaseStoreRef: RentLeaseStore?
        get() = runtime.rentLeaseStoreRef
        set(value) {
            runtime.rentLeaseStoreRef = value
        }
    internal var tenantLeaseStoreRef: TenantLeaseStore?
        get() = runtime.tenantLeaseStoreRef
        set(value) {
            runtime.tenantLeaseStoreRef = value
        }
    internal var studioLocalAssetStoreRef: StudioLocalAssetStore?
        get() = runtime.studioLocalAssetStoreRef
        set(value) {
            runtime.studioLocalAssetStoreRef = value
        }
    internal var studioBuildSyncManifestStoreRef: FileStudioBuildSyncManifestStore?
        get() = runtime.studioBuildSyncManifestStoreRef
        set(value) {
            runtime.studioBuildSyncManifestStoreRef = value
        }
    internal var offlineInventorySnapshotStoreRef: OfflineInventorySnapshotStore?
        get() = runtime.offlineInventorySnapshotStoreRef
        set(value) {
            runtime.offlineInventorySnapshotStoreRef = value
        }
    internal var groupNoticeDigestCacheStoreRef: GroupNoticeDigestCacheStore?
        get() = runtime.groupNoticeDigestCacheStoreRef
        set(value) {
            runtime.groupNoticeDigestCacheStoreRef = value
        }
    internal var uiSoundsRef: LocalUiSounds?
        get() = runtime.uiSoundsRef
        set(value) {
            runtime.uiSoundsRef = value
        }
    internal var spatialPinStoreRef: SpatialPinStore?
        get() = runtime.spatialPinStoreRef
        set(value) {
            runtime.spatialPinStoreRef = value
        }
    internal var performanceDeckStoreRef: PerformanceDeckStore?
        get() = runtime.performanceDeckStoreRef
        set(value) {
            runtime.performanceDeckStoreRef = value
        }
    internal var gestureSoundboardStoreRef: GestureSoundboardStore?
        get() = runtime.gestureSoundboardStoreRef
        set(value) {
            runtime.gestureSoundboardStoreRef = value
        }
    internal var scriptDialogShortcutsStoreRef: ScriptDialogShortcutsStore?
        get() = runtime.scriptDialogShortcutsStoreRef
        set(value) {
            runtime.scriptDialogShortcutsStoreRef = value
        }
    internal fun queryFreeDiskBytesFor(dir: File): Long = runtime.queryFreeDiskBytesFor(dir)
    internal val effectiveInitialExternal get() = runtime.effectiveInitialExternal
    internal val _streamingCacheGeneration get() = runtime._streamingCacheGeneration
    var memoryBudgetProfile: MemoryBudgetProfile
        get() = runtime.memoryBudgetProfile
        internal set(value) {
            runtime.memoryBudgetProfile = value
        }
    internal val gridCacheMutex get() = runtime.gridCacheMutex
    internal var companionSessionManagerRef: CompanionSessionManager?
        get() = runtime.companionSessionManagerRef
        set(value) {
            runtime.companionSessionManagerRef = value
        }
    internal val companionAlertFilterPolicy get() = runtime.companionAlertFilterPolicy
    internal var loginJob: Job?
        get() = runtime.loginJob
        set(value) {
            runtime.loginJob = value
        }
    internal var lastKnownRegionName: String?
        get() = runtime.lastKnownRegionName
        set(value) {
            runtime.lastKnownRegionName = value
        }

    @Volatile
    internal var activeSessionGridKey: String = runtime.prefs.gridKey

    @Volatile
    internal var activeSessionResidentName: String = runtime.prefs.rememberedName
    internal val tryOnSandboxController = runtime.tryOnSandboxController
    internal val backgroundWorldTeardownLock get() = runtime.backgroundWorldTeardownLock
    internal var backgroundWorldTeardownJob: Job?
        get() = runtime.backgroundWorldTeardownJob
        set(value) {
            runtime.backgroundWorldTeardownJob = value
        }
    internal val _backgroundWorldTeardownActive get() = runtime._backgroundWorldTeardownActive
    internal val _isInPictureInPictureMode get() = runtime._isInPictureInPictureMode
    internal fun cancelBackgroundWorldTeardown() = runtime.cancelBackgroundWorldTeardown()
    internal fun scheduleBackgroundWorldTeardown() = runtime.scheduleBackgroundWorldTeardown()
    internal fun onAppForegroundChanged(inForeground: Boolean) = runtime.onAppForegroundChanged(inForeground)
    var foregroundServiceTimedOut: Boolean
        get() = runtime.foregroundServiceTimedOut
        internal set(value) {
            runtime.foregroundServiceTimedOut = value
        }
    var timedOutForegroundServiceTypes: Int
        get() = runtime.timedOutForegroundServiceTypes
        internal set(value) {
            runtime.timedOutForegroundServiceTypes = value
        }

    @Volatile
    internal var retainedGrid: Grid? = null
    internal val lslFolders get() = runtime.lslFolders
    internal val navigationRequestSeq get() = runtime.navigationRequestSeq
    internal val resourcesReleased get() = runtime.resourcesReleased
    internal val exactAlarmPermissionReceiverLock get() = runtime.exactAlarmPermissionReceiverLock
    internal var exactAlarmPermissionReceiver: BroadcastReceiver?
        get() = runtime.exactAlarmPermissionReceiver
        set(value) {
            runtime.exactAlarmPermissionReceiver = value
        }
    internal fun onUiAudioSurfaceChanged(active: Boolean) = runtime.onUiAudioSurfaceChanged(active)
    internal fun unregisterExactAlarmPermissionReceiver() = runtime.unregisterExactAlarmPermissionReceiver()
    internal val pendingGridCacheJobs get() = runtime.pendingGridCacheJobs
    internal val inventorySnapshotJobsLock get() = runtime.inventorySnapshotJobsLock
    internal val pendingInventorySnapshotJobsByAccount get() = runtime.pendingInventorySnapshotJobsByAccount
    internal fun trackInventorySnapshotWriteJob(accountScope: String, isClosingSnapshot: Boolean = false, expectedWriteEpoch: OfflineInventorySnapshotStore.WriteEpoch? = null, block: suspend (OfflineInventorySnapshotStore.WriteEpoch) -> Unit): Job = runtime.trackInventorySnapshotWriteJob(accountScope, isClosingSnapshot, expectedWriteEpoch, block)

    @JvmName("clearSessionTransientState")
    internal fun clearSessionTransientState(userInitiated: Boolean, clearTransientUserStores: Boolean = userInitiated) = runtime.clearSessionTransientState(userInitiated, clearTransientUserStores, true)

    @JvmName("clearSessionTransientState")
    internal fun clearSessionTransientState(userInitiated: Boolean, clearTransientUserStores: Boolean, clearOutboundChat: Boolean) = runtime.clearSessionTransientState(userInitiated, clearTransientUserStores, clearOutboundChat)
    internal fun syncLookAtPrivacyToSession() = runtime.syncLookAtPrivacyToSession()
    internal fun mapTileMaxDimensionPx(tier: DeviceTier): Int = runtime.mapTileMaxDimensionPx(tier)
    internal fun resolveRoleplayAvatarId(): UUID? = runtime.resolveRoleplayAvatarId()

    internal val _cellularBudgetWarningActive get() = cacheLifecycleDomain._cellularBudgetWarningActive
    internal val _cellularHourlyBudgetWarningActive get() = cacheLifecycleDomain._cellularHourlyBudgetWarningActive
    internal val _proxyConfig get() = cacheLifecycleDomain._proxyConfig
    internal fun commitProxyConfig(config: ProxyConfig): Pair<ProxyConfig, ProxyConfig> = cacheLifecycleDomain.commitProxyConfig(config)
    internal fun advanceCacheTopologyEpoch(): Long = cacheLifecycleDomain.advanceCacheTopologyEpoch()
    internal fun cacheBucketLabel(bucket: CacheBucket): String = cacheLifecycleDomain.cacheBucketLabel(bucket)
    internal val _assetCacheClearGeneration get() = cacheLifecycleDomain._assetCacheClearGeneration
    internal fun syncPowerWifiLock(state: ConnectionState = session.state.value, keepWifi: Boolean = keepWifiOn.value, primaryAgentPaused: Boolean = session.isAgentPaused.value, voiceContinuityActive: Boolean = session.voice.voiceContinuityActive.value, loginInProgress: Boolean = loginUi.value is LoginUi.Working, autoReconnectActive: Boolean = isAutoReconnectActive(), companionState: ConnectionState = companionSessionManager.effectiveConnectionState(), companionsAllPaused: Boolean = companionSessionManager.areAllConnectedSessionsPaused()) = cacheLifecycleDomain.syncPowerWifiLock(state, keepWifi, primaryAgentPaused, voiceContinuityActive, loginInProgress, autoReconnectActive, companionState, companionsAllPaused)
    internal val _meshScanTrimSignal get() = renderDomain._meshScanTrimSignal
    internal val _poserCaptureTrimEvent get() = renderDomain._poserCaptureTrimEvent
    internal val _snapshotPreviewTrimEvent get() = renderDomain._snapshotPreviewTrimEvent
    internal val terrainTilePipeline get() = renderDomain.terrainTilePipeline
    internal val _worldTabActive get() = renderDomain._worldTabActive
    internal val _releaseParkedWorldSignal get() = renderDomain._releaseParkedWorldSignal
    internal val _pendingHandoffSession get() = renderDomain._pendingHandoffSession
    internal val localHandoffCoordinator get() = renderDomain.localHandoffCoordinator
    internal val _selfAvatarComplexity get() = renderDomain._selfAvatarComplexity
    internal val _nearbyAvatarComplexity get() = renderDomain._nearbyAvatarComplexity
    fun resolveSelfAvatarComplexity(rendererReport: AvatarComplexityReport? = _selfAvatarComplexity.value, localAttachmentProps: Map<UUID, ObjectPropertiesInfo>? = null): AvatarComplexityReport? = renderDomain.resolveSelfAvatarComplexity(rendererReport, localAttachmentProps)
    internal fun cancelPendingInventorySnapshotWritesForAccount(accountScope: String) = renderDomain.cancelPendingInventorySnapshotWritesForAccount(accountScope)
    internal fun cancelPendingInventorySnapshotWritesForGrid(gridCacheKey: String, includeClosingSnapshots: Boolean = true) = renderDomain.cancelPendingInventorySnapshotWritesForGrid(gridCacheKey, includeClosingSnapshots)
    internal fun cancelAllPendingInventorySnapshotWrites() = renderDomain.cancelAllPendingInventorySnapshotWrites()
    fun persistInventorySnapshotAsync(state: InventoryState, accountScope: String? = resolveLiveSessionAccountScopeOrNull(), persistenceScope: SessionPersistenceScope? = null, isClosingSnapshot: Boolean = false): Job? = renderDomain.persistInventorySnapshotAsync(state, accountScope, persistenceScope, isClosingSnapshot)
    fun prepareForOverlayRenderEngine(deviceTier: DeviceTier = deviceTierState.value, profile: MemoryBudgetProfile = memoryBudgetProfile, exclude: RenderMemoryTrimmable? = null): Boolean = renderDomain.prepareForOverlayRenderEngine(deviceTier, profile, exclude)
    internal val _cameraPassthroughTrimSignal get() = graphicsCameraDomain._cameraPassthroughTrimSignal
    internal val _desktopCameraHudVisible get() = graphicsCameraDomain._desktopCameraHudVisible
    internal val _aoMouselookActive get() = graphicsCameraDomain._aoMouselookActive
    internal val _externalPresentationState get() = graphicsCameraDomain._externalPresentationState
    internal val hoverSyncDebouncer get() = graphicsCameraDomain.hoverSyncDebouncer
    internal val backgroundHeadsetPttStandbyActive get() = audioVoiceDomain.backgroundHeadsetPttStandbyActive
    internal val parcelAudioHideLocation get() = audioVoiceDomain.parcelAudioHideLocation
    internal val parcelAudioAutoReconnectActive get() = audioVoiceDomain.parcelAudioAutoReconnectActive
    internal val performanceDeckController get() = audioVoiceDomain.performanceDeckController
    internal fun isLiveVoiceSession(voiceState: VoiceSessionState, voiceContinuityActive: Boolean): Boolean = audioVoiceDomain.isLiveVoiceSession(voiceState, voiceContinuityActive)
    internal val parcelAudioLocaleRefresh get() = audioVoiceDomain.parcelAudioLocaleRefresh
    internal fun currentVoiceServiceSyncSnapshot(): VoiceServiceSyncSnapshot = audioVoiceDomain.currentVoiceServiceSyncSnapshot()
    internal fun syncSystemAudioPolicyObservation(uiAudioSurfaceActive: Boolean = this.uiAudioSurfaceActive.value, spokenReadoutEnabled: Boolean = audioSettings.value.spokenReadoutEnabled, dndPresenceSyncEnabled: Boolean = syncAndroidDndToBusy.value, commuteBriefingActive: Boolean = commuteBriefingController.state.value.isActive, documentAudioReaderPlaying: Boolean = documentAudioReader.state.value.isPlaying) = audioVoiceDomain.syncSystemAudioPolicyObservation(uiAudioSurfaceActive, spokenReadoutEnabled, dndPresenceSyncEnabled, commuteBriefingActive, documentAudioReaderPlaying)
    internal val spokenReadoutOutputListenersRegistered get() = audioVoiceDomain.spokenReadoutOutputListenersRegistered
    internal fun registerSpokenReadoutOutputListeners() = audioVoiceDomain.registerSpokenReadoutOutputListeners()
    internal fun unregisterSpokenReadoutOutputListeners() = audioVoiceDomain.unregisterSpokenReadoutOutputListeners()
    suspend fun <T> withStreamingCacheResetLocked(resetStreamingCache: Boolean, audioMode: StreamingCacheResetAudioMode = StreamingCacheResetAudioMode.RELEASE_AND_RECONNECT, afterMainTeardown: () -> Unit = {}, block: suspend () -> T): T = audioVoiceDomain.withStreamingCacheResetLocked(resetStreamingCache, audioMode, afterMainTeardown, block)
    fun refreshParcelAudioLocale(refreshContext: Context = app) = audioVoiceDomain.refreshParcelAudioLocale(refreshContext)
    fun refreshVoiceLiveCaptionsLocale(refreshContext: Context = app) = audioVoiceDomain.refreshVoiceLiveCaptionsLocale(refreshContext)
    fun refreshSpokenReadoutLocale(refreshContext: Context = app) = audioVoiceDomain.refreshSpokenReadoutLocale(refreshContext)
    fun refreshVoiceTelecomLocale(refreshContext: Context = app) = audioVoiceDomain.refreshVoiceTelecomLocale(refreshContext)
    internal fun loginFailureMessage(resId: Int, vararg args: Any): String = chatDomain.loginFailureMessage(resId, args)
    internal fun localRegionStartMessage(resId: Int, vararg args: Any): String = chatDomain.localRegionStartMessage(resId, args)
    internal fun localRegionStartQuantityMessage(resId: Int, quantity: Int, vararg args: Any): String = chatDomain.localRegionStartQuantityMessage(resId, quantity, args)
    internal val _mapTileCacheTrimSignal get() = chatDomain._mapTileCacheTrimSignal
    internal val _hudLoupeTrimSignal get() = chatDomain._hudLoupeTrimSignal
    internal val _dressingRoomTrimEvent get() = chatDomain._dressingRoomTrimEvent
    internal val _bulkUploadTrimEvent get() = chatDomain._bulkUploadTrimEvent
    internal val _oxpBackupTrimEvent get() = chatDomain._oxpBackupTrimEvent
    internal val _creativeToolTrimEvent get() = chatDomain._creativeToolTrimEvent
    internal val _scriptEditorTrimEvent get() = chatDomain._scriptEditorTrimEvent
    internal val _notecardEditorTrimEvent get() = chatDomain._notecardEditorTrimEvent
    internal var criticalMessageSeenGridKey: String?
        get() = chatDomain.criticalMessageSeenGridKey
        set(value) {
            chatDomain.criticalMessageSeenGridKey = value
        }
    internal var chatHydrationJob: kotlinx.coroutines.Job?
        get() = chatDomain.chatHydrationJob
        set(value) {
            chatDomain.chatHydrationJob = value
        }
    internal val pendingExternalAoAnimDecodes get() = chatDomain.pendingExternalAoAnimDecodes
    internal var chatNavSeq: Long
        get() = chatDomain.chatNavSeq
        set(value) {
            chatDomain.chatNavSeq = value
        }
    internal var miniMapTrackingBeaconOwned: Boolean
        get() = chatDomain.miniMapTrackingBeaconOwned
        set(value) {
            chatDomain.miniMapTrackingBeaconOwned = value
        }
    fun refreshChatTranslationTargetLocale(refreshContext: Context = app) = chatDomain.refreshChatTranslationTargetLocale(refreshContext)
    fun applyRuntimeDeviceTierReclassification(newTier: DeviceTier, profile: DeviceHardwareProfile = _deviceHardwareProfile.value) = chatDomain.applyRuntimeDeviceTierReclassification(newTier, profile)
    suspend fun loadChatLogWindow(query: String = "", channelKey: String = ChatLogStore.CHANNEL_ALL, limit: Int = defaultChatLogDisplayWindow(), icOnly: Boolean = false, startTimestampMs: Long? = null, endTimestampMs: Long? = null, accountScope: ChatLogAccountScope = captureChatLogAccountScope()): ChatLogWindow = chatDomain.loadChatLogWindow(query, channelKey, limit, icOnly, startTimestampMs, endTimestampMs, accountScope)
    internal val groupNoticeDigestMemoryLock get() = socialPresenceDomain.groupNoticeDigestMemoryLock
    internal val loadedDigestConnection get() = socialPresenceDomain.loadedDigestConnection
    internal fun currentDigestConnectionScope(): DigestConnectionScope? = socialPresenceDomain.currentDigestConnectionScope()
    internal val groupChatSilenceLock get() = socialPresenceDomain.groupChatSilenceLock
    internal val _groupNotificationRules get() = socialPresenceDomain._groupNotificationRules
    internal val _groupChatSilence get() = socialPresenceDomain._groupChatSilence
    internal val _digestAttachmentStates get() = socialPresenceDomain._digestAttachmentStates
    internal var outboxLoadJob: Job?
        get() = socialPresenceDomain.outboxLoadJob
        set(value) {
            socialPresenceDomain.outboxLoadJob = value
        }
    internal var outboxSyncJob: Job?
        get() = socialPresenceDomain.outboxSyncJob
        set(value) {
            socialPresenceDomain.outboxSyncJob = value
        }
    internal val groupChatHydratedForSession get() = socialPresenceDomain.groupChatHydratedForSession
    internal val avatarNameplateSettingsState get() = socialPresenceDomain.avatarNameplateSettingsState
    internal var groupInspectorJob: kotlinx.coroutines.Job?
        get() = socialPresenceDomain.groupInspectorJob
        set(value) {
            socialPresenceDomain.groupInspectorJob = value
        }
    internal fun cancelPendingGroupNoticeDigestWritesForAccount(accountScope: String) = socialPresenceDomain.cancelPendingGroupNoticeDigestWritesForAccount(accountScope)
    internal fun cancelPendingGroupNoticeDigestWritesForGrid(gridCacheKey: String) = socialPresenceDomain.cancelPendingGroupNoticeDigestWritesForGrid(gridCacheKey)
    internal fun cancelAllPendingGroupNoticeDigestWrites() = socialPresenceDomain.cancelAllPendingGroupNoticeDigestWrites()
    internal fun clearInMemoryGroupNoticeDigest() = socialPresenceDomain.clearInMemoryGroupNoticeDigest()
    internal fun clearInMemoryGroupNoticeDigestIfGridMatches(gridCacheKey: String) = socialPresenceDomain.clearInMemoryGroupNoticeDigestIfGridMatches(gridCacheKey)
    internal fun clearInMemoryGroupNoticeDigestIfAccountMatches(accountScope: String) = socialPresenceDomain.clearInMemoryGroupNoticeDigestIfAccountMatches(accountScope)
    fun persistGroupNoticeDigestAsync(accountScope: String? = resolveActiveAccountScopeOrNull(), lastRefreshedAtMs: Long? = session.groupNoticeDigestRefresh.value.lastRefreshedAtMs, expectedEpoch: GroupNoticeDigestCacheStore.WriteEpoch? = null, delayMs: Long = 0L): Job? = socialPresenceDomain.persistGroupNoticeDigestAsync(accountScope, lastRefreshedAtMs, expectedEpoch, delayMs)
    internal fun startGroupNoticeChatLoggingBridge() = socialPresenceDomain.startGroupNoticeChatLoggingBridge()
    fun refreshPresenceConfigForLocale(refreshContext: Context = app) = socialPresenceDomain.refreshPresenceConfigForLocale(refreshContext)
    fun updateFriendTeleportPolicy(autoAcceptFriendTp: Boolean = prefs.autoAcceptFriendTpForAccount(activeAccountKey()), busyExemptFriendsFromTpDecline: Boolean = prefs.busyExemptFriendsFromTpDeclineForAccount(activeAccountKey())) = socialPresenceDomain.updateFriendTeleportPolicy(autoAcceptFriendTp, busyExemptFriendsFromTpDecline)
    fun updatePresenceSettings(awayMessage: String, busyMessage: String, busyAutoDeclineTp: Boolean, busyAutoDeclineInventory: Boolean = prefs.busyAutoDeclineInventoryForAccount(activeAccountKey()), autoAwayTimeoutSeconds: Int = prefs.autoAwayTimeoutSecondsForAccount(activeAccountKey()), autoAwayOnBackground: Boolean = prefs.autoAwayOnBackgroundForAccount(activeAccountKey()), autoResponseEnabled: Boolean = prefs.autoResponseEnabledForAccount(activeAccountKey()), autoResponseMessage: String = prefs.autoResponseMessageForAccount(activeAccountKey()), autoResponseNonFriendsEnabled: Boolean = prefs.autoResponseNonFriendsEnabledForAccount(activeAccountKey()), autoResponseNonFriendsMessage: String = prefs.autoResponseNonFriendsMessageForAccount(activeAccountKey()), autoResponseMutedEnabled: Boolean = prefs.autoResponseMutedEnabledForAccount(activeAccountKey()), autoResponseMutedMessage: String = prefs.autoResponseMutedMessageForAccount(activeAccountKey()), autoAcceptFriendTp: Boolean = prefs.autoAcceptFriendTpForAccount(activeAccountKey()), busyExemptFriendsFromTpDecline: Boolean = prefs.busyExemptFriendsFromTpDeclineForAccount(activeAccountKey()), syncAndroidDndToBusy: Boolean = prefs.syncAndroidDndToBusyForAccount(activeAccountKey()), vipFriendsSkipAutoReply: Boolean = prefs.vipFriendsSkipAutoReplyForAccount(activeAccountKey())) = socialPresenceDomain.updatePresenceSettings(awayMessage, busyMessage, busyAutoDeclineTp, busyAutoDeclineInventory, autoAwayTimeoutSeconds, autoAwayOnBackground, autoResponseEnabled, autoResponseMessage, autoResponseNonFriendsEnabled, autoResponseNonFriendsMessage, autoResponseMutedEnabled, autoResponseMutedMessage, autoAcceptFriendTp, busyExemptFriendsFromTpDecline, syncAndroidDndToBusy, vipFriendsSkipAutoReply)
    internal fun updateContactSetsState(transform: (ContactSetState) -> ContactSetState) = socialPresenceDomain.updateContactSetsState(transform)
    internal val privacyShieldController get() = notificationsDomain.privacyShieldController
    internal val _pocketModeEnabled get() = notificationsDomain._pocketModeEnabled
    internal val griefPanicShieldController get() = notificationsDomain.griefPanicShieldController
    internal val safeArrivalOverrideController get() = notificationsDomain.safeArrivalOverrideController
    internal val progressiveDrawDistanceController get() = graphicsCameraDomain.progressiveDrawDistanceController
    internal fun companionHttpClientsFor(grid: Grid, gridPolicy: EndpointPolicy): Pair<Http, Http> = notificationsDomain.companionHttpClientsFor(grid, gridPolicy)
    fun syncForegroundService(statusOverride: String? = null, foregroundEligible: Boolean = appInForeground.value, autoReconnectActive: Boolean = isAutoReconnectActive()) = notificationsDomain.syncForegroundService(statusOverride, foregroundEligible, autoReconnectActive)
    internal fun registerExactAlarmPermissionReceiver() = notificationsDomain.registerExactAlarmPermissionReceiver()
    internal fun startRadarPresenceAlertRouting() = notificationsDomain.startRadarPresenceAlertRouting()
    fun refreshRentRemindersLocale(refreshContext: Context = app) = notificationsDomain.refreshRentRemindersLocale(refreshContext)
    internal fun applyPocketModeRuntime(enabled: Boolean) = notificationsDomain.applyPocketModeRuntime(enabled)
    internal fun recordDndOverrideLostChannelIds(newlyLostChannelIds: Set<String>) = notificationsDomain.recordDndOverrideLostChannelIds(newlyLostChannelIds)
    internal fun activePrimaryCompanionScope(): String = notificationsDomain.activePrimaryCompanionScope()
    internal fun activePrimaryCanonicalCompanionScope(): String = notificationsDomain.activePrimaryCanonicalCompanionScope()
    fun scheduleAppSearchLandmarksSync(accountScope: String = activeAccountKey(), gridKey: String = activeGridAndResident().first, residentName: String = activeGridAndResident().second) = notificationsDomain.scheduleAppSearchLandmarksSync(accountScope, gridKey, residentName)
    fun scheduleAppSearchOutfitsSync(accountScope: String = activeAccountKey()) = notificationsDomain.scheduleAppSearchOutfitsSync(accountScope)
    fun scheduleAppSearchFriendsSync(accountScope: String = activeAccountKey(), friends: List<app.linkpoint.core.model.Friend> = session.friends.value) = notificationsDomain.scheduleAppSearchFriendsSync(accountScope, friends)
    internal var activeWorldGrid: Grid?
        get() = worldNavigationDomain.activeWorldGrid
        set(value) {
            worldNavigationDomain.activeWorldGrid = value
        }
    internal var spatialPinLoginResidentId: UUID?
        get() = worldNavigationDomain.spatialPinLoginResidentId
        set(value) {
            worldNavigationDomain.spatialPinLoginResidentId = value
        }
    internal val worldTransitionEpoch get() = worldNavigationDomain.worldTransitionEpoch
    internal val _shareLanguageWithObjects get() = worldNavigationDomain._shareLanguageWithObjects
    internal var parcelInspectorJob: kotlinx.coroutines.Job?
        get() = worldNavigationDomain.parcelInspectorJob
        set(value) {
            worldNavigationDomain.parcelInspectorJob = value
        }
    internal var classifiedInspectorJob: kotlinx.coroutines.Job?
        get() = worldNavigationDomain.classifiedInspectorJob
        set(value) {
            worldNavigationDomain.classifiedInspectorJob = value
        }
    internal var eventInspectorJob: kotlinx.coroutines.Job?
        get() = worldNavigationDomain.eventInspectorJob
        set(value) {
            worldNavigationDomain.eventInspectorJob = value
        }
    internal fun releaseResources() = worldNavigationDomain.releaseResources()
    internal val aoLock get() = inventoryAppearanceDomain.aoLock
    internal val aoController = inventoryAppearanceDomain.aoController
    internal val poseStandLock get() = inventoryAppearanceDomain.poseStandLock
    internal val poseStandController get() = inventoryAppearanceDomain.poseStandController
    internal val _poseStandState get() = inventoryAppearanceDomain._poseStandState
    internal val crowdDietController get() = inventoryAppearanceDomain.crowdDietController
    internal val boxUnpackCoordinator get() = inventoryAppearanceDomain.boxUnpackCoordinator
    internal val _activeAssetUpload get() = inventoryAppearanceDomain._activeAssetUpload
    fun filterLocalAttachmentObjectProperties(allProperties: Map<UUID, ObjectPropertiesInfo> = session.objectProperties.value): Map<UUID, ObjectPropertiesInfo> = inventoryAppearanceDomain.filterLocalAttachmentObjectProperties(allProperties)
    internal fun reloadLslPreprocessorConfigFromPrefs() = inventoryAppearanceDomain.reloadLslPreprocessorConfigFromPrefs()
    fun setLslLocalIncludeFolder(treeUri: android.net.Uri, expectedSelectionVersion: Long = captureLslFolderSelectionVersion(), expectedFolderUri: String? = lslPreprocessorConfig.value.localIncludeFolderUri): Result<Unit> = inventoryAppearanceDomain.setLslLocalIncludeFolder(treeUri, expectedSelectionVersion, expectedFolderUri)
    fun hasPersistedLslIncludeFolderPermission(uriString: String? = lslPreprocessorConfig.value.localIncludeFolderUri): Boolean = inventoryAppearanceDomain.hasPersistedLslIncludeFolderPermission(uriString)
    internal fun resolveActiveLookbookScopeOrNull(): Pair<String, String>? = inventoryAppearanceDomain.resolveActiveLookbookScopeOrNull()
    internal fun cancelPendingLookbookWritesForAccount(accountScope: String) = inventoryAppearanceDomain.cancelPendingLookbookWritesForAccount(accountScope)
    internal fun cancelPendingLookbookWritesForGrid(gridCacheKey: String) = inventoryAppearanceDomain.cancelPendingLookbookWritesForGrid(gridCacheKey)
    internal fun cancelAllPendingLookbookWrites() = inventoryAppearanceDomain.cancelAllPendingLookbookWrites()
    internal fun syncOutfitMetadataAsync(entries: List<CachedOutfitMetadata>, accountScope: String? = resolveLiveSessionAccountScopeOrNull(), persistenceScope: SessionPersistenceScope? = null, pruneMissing: Boolean = true, excludedFolderIds: Set<UUID> = emptySet()): Job? = inventoryAppearanceDomain.syncOutfitMetadataAsync(entries, accountScope, persistenceScope, pruneMissing, excludedFolderIds)
    fun recordCachedNotecardAsync(assetId: UUID, accountScope: String? = resolveLiveSessionAccountScopeOrNull(), persistenceScope: SessionPersistenceScope? = null, requireActiveCacheGridMatch: Boolean = false): Job? = inventoryAppearanceDomain.recordCachedNotecardAsync(assetId, accountScope, persistenceScope, requireActiveCacheGridMatch)
    fun openAbuseReport(target: AbuseReportTarget = AbuseReportTarget()) = inventoryAppearanceDomain.openAbuseReport(target)
    fun computeCrowdDietPlan(preset: CrowdDietPreset = crowdDietController.state.value.preset, complexityReport: AvatarComplexityReport? = resolveSelfAvatarComplexity(), scriptReport: app.linkpoint.core.model.AttachmentResourcesReport? = null): CrowdDietPlan = inventoryAppearanceDomain.computeCrowdDietPlan(preset, complexityReport, scriptReport)
    suspend fun startCrowdDiet(preset: CrowdDietPreset = crowdDietController.state.value.preset, complexityReport: AvatarComplexityReport? = resolveSelfAvatarComplexity(), scriptReport: app.linkpoint.core.model.AttachmentResourcesReport? = null): CrowdDietStartResult = inventoryAppearanceDomain.startCrowdDiet(preset, complexityReport, scriptReport)
    internal val connectivityObserver get() = accountGridDomain.connectivityObserver
    internal val _pendingCredentialSave get() = accountGridDomain._pendingCredentialSave

    @Volatile
    override var logoutJob: kotlinx.coroutines.Job? = null
    internal val sessionPersistenceScopeTracker = accountGridDomain.sessionPersistenceScopeTracker
    internal var userInitiatedLogout: Boolean
        get() = accountGridDomain.userInitiatedLogout
        set(value) {
            accountGridDomain.userInitiatedLogout = value
        }
    internal var recentPeopleBoundAccountScope: String?
        get() = accountGridDomain.recentPeopleBoundAccountScope
        set(value) {
            accountGridDomain.recentPeopleBoundAccountScope = value
        }
    internal var lastPersistedRecentAccountScope: String?
        get() = accountGridDomain.lastPersistedRecentAccountScope
        set(value) {
            accountGridDomain.lastPersistedRecentAccountScope = value
        }
    internal val autoReconnectController = accountGridDomain.autoReconnectController
    fun isEffectiveAgentPaused(primaryState: ConnectionState = session.state.value, primaryAgentPaused: Boolean = session.isAgentPaused.value, companionState: ConnectionState = companionSessionManager.effectiveConnectionState(), companionsAllPaused: Boolean = companionSessionManager.areAllConnectedSessionsPaused()): Boolean = accountGridDomain.isEffectiveAgentPaused(primaryState, primaryAgentPaused, companionState, companionsAllPaused)
    internal fun isLindenSessionActiveOrReconnecting(): Boolean = accountGridDomain.isLindenSessionActiveOrReconnecting()
    internal fun resolveActiveGrid(): Grid = accountGridDomain.resolveActiveGrid()
    internal fun refreshActiveGrid() = accountGridDomain.refreshActiveGrid()
    internal fun activeGridLabel(): String = accountGridDomain.activeGridLabel()
    internal val _userWantsConnected = accountGridDomain._userWantsConnected
    internal var userWantsConnected: Boolean
        get() = accountGridDomain.userWantsConnected
        set(value) {
            accountGridDomain.userWantsConnected = value
        }
    internal val _activeGrid get() = accountGridDomain._activeGrid
    internal var wasConnected: Boolean
        get() = accountGridDomain.wasConnected
        set(value) {
            accountGridDomain.wasConnected = value
        }
    internal val _observedConnected get() = accountGridDomain._observedConnected
    internal val _sessionStateCollectorProcessedCount get() = accountGridDomain._sessionStateCollectorProcessedCount
    internal var lastDisconnectWasKick: Boolean
        get() = accountGridDomain.lastDisconnectWasKick
        set(value) {
            accountGridDomain.lastDisconnectWasKick = value
        }
    fun login(grid: Grid, name: String, password: String, remember: Boolean, start: String, mfaToken: String, savePassword: Boolean = prefs.savePasswordEnabled, tosAccepted: Boolean = prefs.tosAccepted(grid.key), isAutoReconnect: Boolean = false, passwordEditedManually: Boolean = false) = accountGridDomain.login(grid, name, password, remember, start, mfaToken, savePassword, tosAccepted, isAutoReconnect, passwordEditedManually)
    suspend fun switchActiveGridCache(grid: Grid, updateLindenSession: Boolean = grid.kind != DestinationKind.LINKPOINT_WORLD, clearUntilRelogGroupSnoozes: Boolean = true, drainPendingPurges: Boolean = updateLindenSession || worldSession.value == null, shouldProceedLocked: () -> Boolean = { true }) = accountGridDomain.switchActiveGridCache(grid, updateLindenSession, clearUntilRelogGroupSnoozes, drainPendingPurges, shouldProceedLocked)
    internal fun reloadGridScopedPrefs(targetKey: String, gridKey: String, clearUntilRelogGroupSnoozes: Boolean = true) = accountGridDomain.reloadGridScopedPrefs(targetKey, gridKey, clearUntilRelogGroupSnoozes)
    internal fun resolveActiveAccountScopeOrNull(): String? = accountGridDomain.resolveActiveAccountScopeOrNull()
    internal fun clearSessionTransientStateBridge(userInitiated: Boolean, clearTransientUserStores: Boolean = userInitiated, clearOutboundChat: Boolean = true) = accountGridDomain.clearSessionTransientStateBridge(userInitiated, clearTransientUserStores, clearOutboundChat)
    internal var disconnectAllInProgress: Boolean
        get() = accountGridDomain.disconnectAllInProgress
        set(value) {
            accountGridDomain.disconnectAllInProgress = value
        }
    internal fun syncAgentLanguageToSession(systemLocale: Locale = AppLocaleController.resolveSystemLocale(app)) = accountGridDomain.syncAgentLanguageToSession(systemLocale)
    internal fun invalidateGridHealthState(vararg gridKeys: String) = accountGridDomain.invalidateGridHealthState(*gridKeys)
    internal val _hudClusterVisibility get() = hudQuickPrefsDomain._hudClusterVisibility
    internal val multiHudPersistence get() = hudQuickPrefsDomain.multiHudPersistence
    internal val _hudTapMacros = hudQuickPrefsDomain._hudTapMacros
    internal val _hudMacroStripVisible get() = hudQuickPrefsDomain._hudMacroStripVisible
    internal val updatesDelegate get() = settingsDiagnosticsDomain.updatesDelegate
    internal val recentPeoplePersistenceLock get() = settingsDiagnosticsDomain.recentPeoplePersistenceLock
    internal var lastPersistedRecentPeople: List<app.linkpoint.core.RecentPerson>?
        get() = settingsDiagnosticsDomain.lastPersistedRecentPeople
        set(value) {
            settingsDiagnosticsDomain.lastPersistedRecentPeople = value
        }
    internal val silencedIncomingCallId get() = settingsDiagnosticsDomain.silencedIncomingCallId

    @Volatile
    internal var backgroundTelecomPromotionPending: Boolean = false

    @Volatile
    internal var backgroundTelecomPromotionAcceptCompleted: Boolean = false
    internal var backgroundTelecomPromotionLabel: String?
        get() = settingsDiagnosticsDomain.backgroundTelecomPromotionLabel
        set(value) {
            settingsDiagnosticsDomain.backgroundTelecomPromotionLabel = value
        }
    internal fun clearBackgroundTelecomPromotion() = settingsDiagnosticsDomain.clearBackgroundTelecomPromotion()

    @Volatile
    internal var retainedName: String = ""

    @Volatile
    internal var retainedSecret: String = ""
    internal var retainedRemember: Boolean
        get() = settingsDiagnosticsDomain.retainedRemember
        set(value) {
            settingsDiagnosticsDomain.retainedRemember = value
        }
    internal var experienceInspectorJob: kotlinx.coroutines.Job?
        get() = settingsDiagnosticsDomain.experienceInspectorJob
        set(value) {
            settingsDiagnosticsDomain.experienceInspectorJob = value
        }
    internal val recentCommandPaletteIdsStateFlow get() = settingsDiagnosticsDomain.recentCommandPaletteIdsStateFlow
    internal fun resolveLocalizedContext(languageTag: String, forceTarget: Boolean): Context = settingsDiagnosticsDomain.resolveLocalizedContext(languageTag, forceTarget)

    data class MemoryTrimEvent(
        val sequence: Long = 0L,
        val tier: MemoryTrimTier = MemoryTrimTier.NORMAL,
    )

    internal data class PrimaryKeepaliveInputs(
        val state: ConnectionState,
        val agentPaused: Boolean,
        val online: Boolean,
        val autoReconnectState: AutoReconnectState,
        val inForeground: Boolean,
    )

    internal data class DigestConnectionScope(val account: String, val agent: UUID, val connectionToken: Long, val generation: Long)

    internal data class KeepaliveSyncInputs(
        val state: ConnectionState,
        val agentPaused: Boolean,
        val online: Boolean,
        val autoReconnectState: AutoReconnectState,
        val inForeground: Boolean,
    )

    /** Event reminder SLURL targeting a different grid than the active grid, awaiting explicit user confirmation. */
    data class CrossGridReminderTeleportPrompt(
        val slurl: String,
        val reminderGridScope: String,
        val activeGridScope: String,
        val reminderId: String? = null,
    )

    enum class StreamingCacheResetAudioMode {
        /** Releases active parcel audio players before reset and reconnects them in `finally`. */
        RELEASE_AND_RECONNECT,

        /** Permanently releases parcel audio and resets metered override before reset without reconnecting. */
        FULL_RELEASE,
    }

    /** Target resident for [app.linkpoint.viewer.ui.InventorySharePickerSheet]. */
    data class InventoryShareTarget(
        val recipientId: UUID,
        val recipientName: String,
        val initialFolderId: UUID? = null,
        val matchedListingFolderIds: List<UUID> = emptyList(),
    )

    /** Status feedback emitted after an inventory share attempt completes. */
    data class InventoryShareFeedback(
        val recipientId: UUID,
        val message: String,
        val isError: Boolean = false,
        val seq: Long = 0L,
    )

    /** Pre-filled target context for [app.linkpoint.viewer.ui.ReportAbuseDialog]. */
    data class AbuseReportTarget(
        val abuserId: UUID? = null,
        val abuserName: String? = null,
        val objectId: UUID? = null,
        val objectName: String? = null,
        val position: Vec3? = null,
        val regionName: String? = null,
        val regionId: UUID? = null,
        val dossierId: String? = null,
        val preCapturedScreenshotJ2kBytes: ByteArray? = null,
        val initialCategory: app.linkpoint.core.model.AbuseReportCategory? = null,
        val initialSummary: String = "",
        val initialDetails: String = "",
    ) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is AbuseReportTarget) return false
            return abuserId == other.abuserId &&
                abuserName == other.abuserName &&
                objectId == other.objectId &&
                objectName == other.objectName &&
                position == other.position &&
                regionName == other.regionName &&
                regionId == other.regionId &&
                dossierId == other.dossierId &&
                (
                    (preCapturedScreenshotJ2kBytes == null && other.preCapturedScreenshotJ2kBytes == null) ||
                        (
                            preCapturedScreenshotJ2kBytes != null &&
                                other.preCapturedScreenshotJ2kBytes != null &&
                                preCapturedScreenshotJ2kBytes.contentEquals(other.preCapturedScreenshotJ2kBytes)
                            )
                    ) &&
                initialCategory == other.initialCategory &&
                initialSummary == other.initialSummary &&
                initialDetails == other.initialDetails
        }

        override fun hashCode(): Int {
            var result = abuserId?.hashCode() ?: 0
            result = 31 * result + (abuserName?.hashCode() ?: 0)
            result = 31 * result + (objectId?.hashCode() ?: 0)
            result = 31 * result + (objectName?.hashCode() ?: 0)
            result = 31 * result + (position?.hashCode() ?: 0)
            result = 31 * result + (regionName?.hashCode() ?: 0)
            result = 31 * result + (regionId?.hashCode() ?: 0)
            result = 31 * result + (dossierId?.hashCode() ?: 0)
            result = 31 * result + (preCapturedScreenshotJ2kBytes?.contentHashCode() ?: 0)
            result = 31 * result + (initialCategory?.hashCode() ?: 0)
            result = 31 * result + initialSummary.hashCode()
            result = 31 * result + initialDetails.hashCode()
            return result
        }
    }

    data class CapturedWorldSceneBundle(
        val sceneReportMarkdown: String = "",
        val sceneReportJson: String = "",
        val sceneObjectCount: Int = 0,
        val sceneDrawnCount: Int = 0,
        val snapshot: CapturedSnapshot? = null,
    )

    init {
        applyMeshCacheLimits(memoryBudgetProfile)
        sculpts.updateCacheLimits(memoryBudgetProfile.sculptCacheBytes)
        localTextureController.syncStudioLocalAssetStoreBudget(deviceTier)
        WorldPicker.configureForTier(deviceTier)
        syncLookAtPrivacyToSession()
    }

    init {
        wireSessionAndRegionCollectors()
        wirePresenceAndNotificationCollectors()
        wireEventHostDeckCollectors()
        wireAudioAndVoiceCollectors()
        wireWearAndShortcutCollectors()
        scheduleStartupPendingGridStoragePurgeDrain()
        safUriGrantReleaser.scheduleStartupReconciliation()
    }
}
