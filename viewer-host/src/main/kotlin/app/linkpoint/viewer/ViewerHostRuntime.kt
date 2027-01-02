package app.linkpoint.viewer

import android.app.Application
import android.content.BroadcastReceiver
import android.os.StatFs
import app.linkpoint.core.DeviceHardwareProfile
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.LookAtPrivacyPolicy
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.audio.MediaDomainFilterStore
import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.cache.BackgroundAssetCacheEngine
import app.linkpoint.core.cache.CacheBucket
import app.linkpoint.core.cache.CacheOverview
import app.linkpoint.core.cache.CachingHttp
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.diagnostics.MouselookSelfVisibility
import app.linkpoint.core.env.WeatherPreset
import app.linkpoint.core.image.StudioLocalAssetStore
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.image.TextureMemoryTier
import app.linkpoint.core.login.Grid
import app.linkpoint.core.mcp.McpPolicyController
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.net.BasicNetworkMonitor
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.ErrorRecoveryManager
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.NetworkMonitor
import app.linkpoint.core.net.ProxyConfig
import app.linkpoint.core.parcel.BanLineMode
import app.linkpoint.core.resolveLocalBakedTextureData
import app.linkpoint.core.scene.AssetBlacklistStore
import app.linkpoint.core.scene.AssetStreamingTier
import app.linkpoint.core.scene.FileStudioBuildSyncManifestStore
import app.linkpoint.core.scene.SafetyWatchlistStore
import app.linkpoint.core.setLocalBakedTextureEvictionListener
import app.linkpoint.viewer.ViewerHost.Companion.ASSET_HTTP_MAX_REQUESTS_CONSTRAINED
import app.linkpoint.viewer.ViewerHost.Companion.ASSET_HTTP_MAX_REQUESTS_PER_HOST_CONSTRAINED
import app.linkpoint.viewer.ViewerHost.Companion.ASSET_HTTP_MAX_REQUESTS_PER_HOST_STANDARD
import app.linkpoint.viewer.ViewerHost.Companion.ASSET_HTTP_MAX_REQUESTS_STANDARD
import app.linkpoint.viewer.ViewerHost.Companion.CAPABILITY_HTTP_MAX_REQUESTS_CONSTRAINED
import app.linkpoint.viewer.ViewerHost.Companion.CAPABILITY_HTTP_MAX_REQUESTS_PER_HOST_CONSTRAINED
import app.linkpoint.viewer.ViewerHost.Companion.CAPABILITY_HTTP_MAX_REQUESTS_PER_HOST_STANDARD
import app.linkpoint.viewer.ViewerHost.Companion.CAPABILITY_HTTP_MAX_REQUESTS_STANDARD
import app.linkpoint.viewer.ViewerHost.Companion.EVENT_QUEUE_HTTP_MAX_REQUESTS
import app.linkpoint.viewer.ViewerHost.Companion.EVENT_QUEUE_HTTP_MAX_REQUESTS_PER_HOST
import app.linkpoint.viewer.ViewerHost.Companion.SHARED_HTTP_POOL_KEEP_ALIVE_MINUTES
import app.linkpoint.viewer.ViewerHost.Companion.SHARED_HTTP_POOL_MAX_IDLE_CONSTRAINED
import app.linkpoint.viewer.ViewerHost.Companion.SHARED_HTTP_POOL_MAX_IDLE_STANDARD
import app.linkpoint.viewer.audio.AndroidHeadsetRouteDetector
import app.linkpoint.viewer.audio.AndroidSpokenReadoutTtsEngine
import app.linkpoint.viewer.audio.AppAudioFocusCoordinator
import app.linkpoint.viewer.audio.DocumentAudioReaderController
import app.linkpoint.viewer.audio.HeadTrackingHub
import app.linkpoint.viewer.audio.LocalUiSounds
import app.linkpoint.viewer.audio.ParcelAudioPlayer
import app.linkpoint.viewer.audio.SharedSpokenReadoutTtsEngine
import app.linkpoint.viewer.audio.SoundController
import app.linkpoint.viewer.audio.SpokenReadoutCoordinator
import app.linkpoint.viewer.audio.SpokenReadoutDialogStrings
import app.linkpoint.viewer.audio.SystemAudioPolicyGate
import app.linkpoint.viewer.chat.ChatTranslationController
import app.linkpoint.viewer.data.*
import app.linkpoint.viewer.diagnostics.AutoBugReporter
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.media.ActiveExoPlayerRegistry
import app.linkpoint.viewer.media.CastSessionCoordinator
import app.linkpoint.viewer.media.MediaPlayerFactory
import app.linkpoint.viewer.net.AndroidConnectivityObserver
import app.linkpoint.viewer.net.CellularDataSaverMode
import app.linkpoint.viewer.net.CellularDataSaverPolicy
import app.linkpoint.viewer.net.CellularDataSaverPreset
import app.linkpoint.viewer.net.MeteredSessionTrafficSnapshot
import app.linkpoint.viewer.net.MeteredSessionTrafficTracker
import app.linkpoint.viewer.net.MeteredSubsystemCounters
import app.linkpoint.viewer.net.OkHttpViewerHttp
import app.linkpoint.viewer.net.ThermalPresetCoordinationState
import app.linkpoint.viewer.net.ThermalPresetCoordinator
import app.linkpoint.viewer.net.evictConnectionPoolOffMainThread
import app.linkpoint.viewer.security.LoginCredentialGateway
import app.linkpoint.viewer.voice.IncomingCallRingtoneController
import app.linkpoint.viewer.world.DeviceCapabilityProbe
import app.linkpoint.viewer.world.DevicePowerDisplayMonitor
import app.linkpoint.viewer.world.GraphicsPreset
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit

interface ViewerHostRuntimeApi {
    val app: Application
    val prefs: Prefs
    val bugReporter: AutoBugReporter
    var notificationIoDispatcher: CoroutineDispatcher
    val scope: CoroutineScope
    val _deviceHardwareProfile: MutableStateFlow<DeviceHardwareProfile>
    val deviceHardwareProfile: StateFlow<DeviceHardwareProfile>
    val _deviceTier: MutableStateFlow<DeviceTier>
    val deviceTierState: StateFlow<DeviceTier>
    val deviceTier: DeviceTier
    val recommendedGraphicsPreset: GraphicsPreset
    val renderBackendProbeFailure: Throwable?
    val networkMonitor: NetworkMonitor
    val errorRecoveryManager: ErrorRecoveryManager
    val isMeteredNetwork: StateFlow<Boolean>
    val cellularDataSaverMode: MutableStateFlow<CellularDataSaverMode>
    val cellularDataSaverActive: StateFlow<Boolean>
    val effectiveCellularDataSaverPreset: StateFlow<CellularDataSaverPreset>
    val thermalPresetState: StateFlow<ThermalPresetCoordinationState>
    val meteredTrafficTracker: MeteredSessionTrafficTracker
    val meteredSessionBytes: StateFlow<Long>
    val meteredTrafficSnapshot: StateFlow<MeteredSessionTrafficSnapshot>
    val sharedHttpConnectionPool: ConnectionPool?
    val sharedBaseOkHttpClient: OkHttpClient?
    val capabilityHttp: Http
    val eventQueueHttp: Http
    val assetHttp: Http
    val publicHttp: Http
    fun createPolicyScopedHttpClient(
        endpointPolicy: EndpointPolicy,
        dispatcher: Dispatcher? = null,
        proxyConfigProvider: (() -> ProxyConfig)? = null,
    ): OkHttpViewerHttp
    val hasExternalCacheDir: Boolean
    var chatTranslationControllerRef: ChatTranslationController?
    val caches: AssetCacheManager
    val activeGridCacheKey: MutableStateFlow<String>
    val streamingCacheGeneration: StateFlow<Long>
    val activeGridDisplayLabel: MutableStateFlow<String>
    val activeExoPlayerRegistry: ActiveExoPlayerRegistry
    val mediaPlayerFactory: MediaPlayerFactory
    val cacheTopologyEpoch: java.util.concurrent.atomic.AtomicLong
    val cacheOverviewLock: Any
    val webViewStorage: GridWebViewStorageManager
    val streamingCache: StreamingCacheController
    val cachingHttp: Http
    val mapTileLoader: MapTileLoader
    val cacheOverview: MutableStateFlow<CacheOverview>
    val cacheOperationCoordinator: CacheOperationCoordinator
    val cacheOperationState: StateFlow<CacheOperationState>
    val backgroundCache: BackgroundAssetCacheEngine
    val backgroundCacheTelemetry: StateFlow<app.linkpoint.core.cache.BackgroundCacheTelemetry>
    val gesturesEnabled: MutableStateFlow<Boolean>
    val studioLocalAssetStore: StudioLocalAssetStore
    val session: ViewerSession
    val textureMemoryTier: TextureMemoryTier
    val assetStreamingTier: AssetStreamingTier
    val textures: TextureFetcher
    val systemAudioPolicyGate: SystemAudioPolicyGate
    val audioFocusCoordinator: AppAudioFocusCoordinator
    val headTrackingHub: HeadTrackingHub
    val mediaDomainFilterStore: MediaDomainFilterStore
    val castCoordinator: CastSessionCoordinator
    val mcpPolicy: McpPolicyController
    val spokenReadout: SpokenReadoutCoordinator
    val documentAudioReader: DocumentAudioReaderController
    val lastDisconnectNotice: MutableStateFlow<DisconnectNotice?>
    val rentLeaseStore: app.linkpoint.viewer.data.RentLeaseStore
    val tenantLeaseStore: app.linkpoint.viewer.data.TenantLeaseStore
    val roleplayController: RoleplaySessionController
    val palette: MutableStateFlow<String>
    val showPropertyLines: MutableStateFlow<Boolean>
    val showLandOwners: MutableStateFlow<Boolean>
    val banLineMode: MutableStateFlow<BanLineMode>
    val vramBudgetMb: MutableStateFlow<Int>
    val memoryBudgetProfileState: StateFlow<MemoryBudgetProfile>
    val effectiveVramBudgetMb: StateFlow<Int>
    val maxAllowedVramBudgetMb: StateFlow<Int>
    val assetBlacklistStore: AssetBlacklistStore
    val safetyWatchlistStore: SafetyWatchlistStore
    val latestWatchlistAlert: MutableStateFlow<RadarWatchlistAlertState?>
    val isInPictureInPictureMode: StateFlow<Boolean>
    val playTypingAnimation: MutableStateFlow<Boolean>
    val sendLocalTypingIndicators: MutableStateFlow<Boolean>
    val sendImTypingIndicators: MutableStateFlow<Boolean>
    val incomingCallRingtone: IncomingCallRingtoneController
    val displayPowerMonitor: DevicePowerDisplayMonitor
    val isDisplayPowerThermalLimited: Boolean
        get() =
            displayPowerMonitor.telemetry.value.powerState.isThermalProtectionActive ||
                displayPowerMonitor.telemetry.value.powerState.isThermalPreThrottle
    val displayPowerThermalLimited: Flow<Boolean>
        get() = displayPowerMonitor.telemetry.map {
            it.powerState.isThermalProtectionActive || it.powerState.isThermalPreThrottle
        }
    val lifecycleTracker: SessionLifecycleTracker
    val visibleActivityCount: StateFlow<Int>
    val appInForeground: StateFlow<Boolean>
    val uiAudioSurfaceActive: StateFlow<Boolean>
    val chatDrafts: ChatDraftStore
    val mouselookSelfVisibility: MutableStateFlow<MouselookSelfVisibility>
    val reduceMotionEnabled: MutableStateFlow<Boolean>
    val telemetryPausedOverride: MutableStateFlow<Boolean?>
    val visualComfortSettings: MutableStateFlow<app.linkpoint.core.scene.VisualComfortSettings>
    val visualComfortMode: MutableStateFlow<app.linkpoint.core.scene.VisualComfortMode>
    val crtEffectsEnabled: MutableStateFlow<Boolean>
    val glassEffectsEnabled: MutableStateFlow<Boolean>
    val weatherSettings: MutableStateFlow<app.linkpoint.core.env.WeatherSettings>
    val canUndoQuickRoutineStateFlow: MutableStateFlow<Boolean>
    val mcpPendingApprovals: StateFlow<List<app.linkpoint.core.mcp.McpPendingApproval>>
    val subViews: ScreenSubViewRegistry
    val companionWindowRegistry: CompanionWindowRegistry
    val defaultCreationPermissions: MutableStateFlow<app.linkpoint.core.model.DefaultCreationPermissions>
    fun activeAccountKey(): String
    fun legacyActiveAccountKey(): String
}

internal class ViewerHostRuntime(
    override val app: Application,
    override val prefs: Prefs,
    override val bugReporter: AutoBugReporter,
    internal val httpOverride: Http?,
    internal val initialEndpointPolicy: EndpointPolicy,
    internal val scopeDispatcher: CoroutineDispatcher,
    internal val renderBackendProbeDispatcher: CoroutineDispatcher,
    internal val credentialGatewayOverride: LoginCredentialGateway?,
    internal val networkMonitorOverride: NetworkMonitor?,
    @Volatile
    override var notificationIoDispatcher: CoroutineDispatcher,
    internal val persistenceIoDispatcher: CoroutineDispatcher,
    internal val freeSpaceProviderOverride: ((File) -> Long)? = null,
) : ViewerHostRuntimeApi {
    internal lateinit var host: ViewerHost

    internal val isHostInitialized: Boolean
        get() = ::host.isInitialized

    override val scope = CoroutineScope(SupervisorJob() + scopeDispatcher + bugReporter.coroutineExceptionHandler)

    override val _deviceHardwareProfile = MutableStateFlow(
        ViewerHostBridge.deviceHardwareProfile(app) ?: DeviceCapabilityProbe.probeHardwareProfile(app),
    )

    /** Startup hardware profile (updated asynchronously with cached `GL_RENDERER` off the main thread). */
    override val deviceHardwareProfile: StateFlow<DeviceHardwareProfile> = _deviceHardwareProfile.asStateFlow()

    override val _deviceTier = MutableStateFlow(prefs.deviceTierDefaults.tier)

    /** Canonical runtime hardware tier observed by Graphics Settings and renderer policies. */
    override val deviceTierState: StateFlow<DeviceTier> = _deviceTier.asStateFlow()

    override val deviceTier: DeviceTier
        get() = _deviceTier.value

    override val recommendedGraphicsPreset: GraphicsPreset
        get() = GraphicsPreset.byKey(DeviceTierDefaults.forTier(_deviceTier.value).recommendedGraphicsPresetKey)

    @Volatile
    internal var renderBackendProbeJob: kotlinx.coroutines.Job? = null

    /**
     * Failure thrown by the async render-backend probe / tier reclassification, if any.
     * The probe runs under a [SupervisorJob], so without this record a mid-propagation
     * failure would leave later StateFlows stale with no observable cause.
     */
    @Volatile
    override var renderBackendProbeFailure: Throwable? = null
        internal set

    /**
     * Connectivity state owner. Production uses a [BasicNetworkMonitor] driven by
     * [AndroidConnectivityObserver]; when [networkMonitorOverride] is supplied (tests)
     * the Android observer is not created at all, so online/offline transitions are
     * solely owner-driven and cannot be flipped by the platform connectivity
     * callbacks (e.g. Robolectric, which has no validated network).
     */
    override val networkMonitor: NetworkMonitor = networkMonitorOverride ?: BasicNetworkMonitor()

    override val errorRecoveryManager = ErrorRecoveryManager(networkMonitor, scope)

    /** Reactive metered-network state populated by [AndroidConnectivityObserver]. */
    override val isMeteredNetwork: StateFlow<Boolean> = networkMonitor.isMetered

    /** User-selected Cellular Data Saver activation policy (`OFF`, `AUTO_ON_METERED`, `ALWAYS_ON`). */
    override val cellularDataSaverMode = MutableStateFlow(CellularDataSaverMode.byKey(prefs.cellularDataSaverModeKey))

    internal val _cellularDataSaverActive = MutableStateFlow(
        CellularDataSaverPolicy.isActive(
            mode = cellularDataSaverMode.value,
            isMeteredNetwork = networkMonitor.isMetered.value,
        ),
    )

    /** True while Cellular Data Saver throttling is actively engaged (either auto-metered or always-on). */
    override val cellularDataSaverActive: StateFlow<Boolean> = _cellularDataSaverActive.asStateFlow()

    internal val _effectiveCellularDataSaverPreset = MutableStateFlow(
        CellularDataSaverPreset.byKey(prefs.cellularDataSaverPresetKey),
    )

    /** Effective runtime data saver preset (may be stricter than saved preset under thermal step-down). */
    override val effectiveCellularDataSaverPreset: StateFlow<CellularDataSaverPreset> =
        _effectiveCellularDataSaverPreset.asStateFlow()

    internal val thermalPresetCoordinator = ThermalPresetCoordinator()

    internal val _thermalPresetState = MutableStateFlow(
        ThermalPresetCoordinationState(
            coordinationEnabled = prefs.cellularThermalCoordinationEnabled,
            effectiveSaverActive = _cellularDataSaverActive.value,
            effectivePreset = _effectiveCellularDataSaverPreset.value,
        ),
    )

    /** Live opt-in thermal-linked preset coordination state and plain-language health level. */
    override val thermalPresetState: StateFlow<ThermalPresetCoordinationState> = _thermalPresetState.asStateFlow()

    override val meteredTrafficTracker = MeteredSessionTrafficTracker(
        subsystemCountersProvider = {
            val h = runCatching { host }.getOrNull()
            if (h == null) {
                MeteredSubsystemCounters()
            } else {
                val assets = runCatching { h.assetPipelineTelemetrySnapshot() }.getOrNull()
                val net = runCatching { h.networkTelemetrySnapshot() }.getOrNull()
                val parcelAudioBytes = runCatching { h.parcelAudio.networkBytesTransferred }.getOrNull() ?: 0L
                val voiceBytes = runCatching { h.voiceEngine.transportStatsSnapshot().totalBytes }.getOrNull() ?: 0L
                MeteredSubsystemCounters(
                    texturesBytes = assets?.textures?.httpBytesIn ?: 0L,
                    meshesBytes = assets?.meshes?.httpBytesIn ?: 0L,
                    materialsBytes = assets?.materials?.httpBytesIn ?: 0L,
                    sculptsBytes = assets?.sculpts?.httpBytesIn ?: 0L,
                    udpBytes = (net?.bytesIn ?: 0L) + (net?.bytesOut ?: 0L),
                    parcelAudioBytes = parcelAudioBytes,
                    voiceBytes = voiceBytes,
                )
            }
        },
    )

    /** Cumulative bytes transferred by this app UID while on a metered network during this session. */
    override val meteredSessionBytes: StateFlow<Long> = meteredTrafficTracker.meteredSessionBytes

    /** Live per-subsystem attribution breakdown and rolling hourly burn-rate forecast. */
    override val meteredTrafficSnapshot: StateFlow<MeteredSessionTrafficSnapshot> =
        meteredTrafficTracker.meteredTrafficSnapshot

    internal val activeEndpointPolicy = java.util.concurrent.atomic.AtomicReference(initialEndpointPolicy)

    internal val endpointPolicy = EndpointPolicy.dynamic { activeEndpointPolicy.get() }

    /**
     * Bounded shared [ConnectionPool] reused across all traffic-class, auxiliary, public, and
     * cross-grid companion [OkHttpViewerHttp] views so single-host grids share keep-alive/HTTP2
     * sockets without multiplying idle sockets or background cleanup threads.
     */
    override val sharedHttpConnectionPool: ConnectionPool? = if (httpOverride != null) {
        null
    } else {
        ConnectionPool(
            maxIdleConnections = if (deviceTier == DeviceTier.CONSTRAINED) {
                SHARED_HTTP_POOL_MAX_IDLE_CONSTRAINED
            } else {
                SHARED_HTTP_POOL_MAX_IDLE_STANDARD
            },
            keepAliveDuration = SHARED_HTTP_POOL_KEEP_ALIVE_MINUTES,
            timeUnit = TimeUnit.MINUTES,
        )
    }

    /**
     * Shared base [OkHttpClient] backing all derived [OkHttpViewerHttp] views via `newBuilder()`
     * so startup, grid probes, custom grid resolution, companion alts, and Flickr uploads never
     * allocate throwaway default [OkHttpClient] or [ConnectionPool] instances.
     */
    override val sharedBaseOkHttpClient: OkHttpClient? = sharedHttpConnectionPool?.let { pool ->
        OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .connectionPool(pool)
            .build()
    }

    private val fallbackBaseOkHttpClientDelegate = lazy {
        OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }

    internal fun evictFallbackHttpPoolIfInitialized() {
        if (fallbackBaseOkHttpClientDelegate.isInitialized()) {
            evictConnectionPoolOffMainThread(fallbackBaseOkHttpClientDelegate.value.connectionPool)
        }
    }

    /** Bounded shared [Dispatcher] for grid health probes, custom grid resolution, and public-only requests. */
    internal val auxiliaryHttpDispatcher: Dispatcher = Dispatcher().apply {
        maxRequestsPerHost = AUXILIARY_HTTP_MAX_REQUESTS_PER_HOST
        maxRequests = AUXILIARY_HTTP_MAX_REQUESTS
    }

    /** Bounded shared [Dispatcher] for cross-grid companion capability RPCs and logins. */
    internal val companionCapabilityHttpDispatcher: Dispatcher = Dispatcher().apply {
        maxRequestsPerHost = CAPABILITY_HTTP_MAX_REQUESTS_PER_HOST_CONSTRAINED
        maxRequests = CAPABILITY_HTTP_MAX_REQUESTS_CONSTRAINED
    }

    /** Dedicated bounded [Dispatcher] for cross-grid companion `EventQueueGet` 45s long-polls. */
    internal val companionEventQueueHttpDispatcher: Dispatcher = Dispatcher().apply {
        maxRequestsPerHost = EVENT_QUEUE_HTTP_MAX_REQUESTS_PER_HOST
        maxRequests = EVENT_QUEUE_HTTP_MAX_REQUESTS
    }

    override fun createPolicyScopedHttpClient(
        endpointPolicy: EndpointPolicy,
        dispatcher: Dispatcher?,
        proxyConfigProvider: (() -> ProxyConfig)?,
    ): OkHttpViewerHttp = OkHttpViewerHttp(
        baseClient = sharedBaseOkHttpClient ?: fallbackBaseOkHttpClientDelegate.value,
        endpointPolicy = endpointPolicy,
        connectionPool = sharedHttpConnectionPool,
        proxyConfigProvider = proxyConfigProvider ?: { with(host) { _proxyConfig.value } },
        dispatcher = dispatcher ?: auxiliaryHttpDispatcher,
    )

    /** Dedicated HTTP client for simulator capability RPCs, login, and legacy materials. */
    override val capabilityHttp: Http = httpOverride ?: OkHttpViewerHttp(
        baseClient = checkNotNull(sharedBaseOkHttpClient),
        endpointPolicy = endpointPolicy,
        maxRequestsPerHost = if (deviceTier == DeviceTier.CONSTRAINED) {
            CAPABILITY_HTTP_MAX_REQUESTS_PER_HOST_CONSTRAINED
        } else {
            CAPABILITY_HTTP_MAX_REQUESTS_PER_HOST_STANDARD
        },
        maxRequests = if (deviceTier == DeviceTier.CONSTRAINED) {
            CAPABILITY_HTTP_MAX_REQUESTS_CONSTRAINED
        } else {
            CAPABILITY_HTTP_MAX_REQUESTS_STANDARD
        },
        connectionPool = sharedHttpConnectionPool,
        proxyConfigProvider = { with(host) { _proxyConfig.value } },
    )

    /** Dedicated HTTP client for `EventQueueGet` 45s long-polls so they never occupy capability slots. */
    override val eventQueueHttp: Http = httpOverride ?: OkHttpViewerHttp(
        baseClient = checkNotNull(sharedBaseOkHttpClient),
        endpointPolicy = endpointPolicy,
        maxRequestsPerHost = EVENT_QUEUE_HTTP_MAX_REQUESTS_PER_HOST,
        maxRequests = EVENT_QUEUE_HTTP_MAX_REQUESTS,
        connectionPool = sharedHttpConnectionPool,
        proxyConfigProvider = { with(host) { _proxyConfig.value } },
    )

    /** Dedicated HTTP client for CDN asset streaming (textures, meshes, sculpts, materials, anims, sounds, tiles). */
    override val assetHttp: Http = httpOverride ?: OkHttpViewerHttp(
        baseClient = checkNotNull(sharedBaseOkHttpClient),
        endpointPolicy = endpointPolicy,
        maxRequestsPerHost = if (deviceTier == DeviceTier.CONSTRAINED) {
            ASSET_HTTP_MAX_REQUESTS_PER_HOST_CONSTRAINED
        } else {
            ASSET_HTTP_MAX_REQUESTS_PER_HOST_STANDARD
        },
        maxRequests = if (deviceTier == DeviceTier.CONSTRAINED) {
            ASSET_HTTP_MAX_REQUESTS_CONSTRAINED
        } else {
            ASSET_HTTP_MAX_REQUESTS_STANDARD
        },
        connectionPool = sharedHttpConnectionPool,
        proxyConfigProvider = { with(host) { _proxyConfig.value } },
    )

    /** Shared [EndpointPolicy.PUBLIC_ONLY] HTTP client (e.g. Flickr OAuth and uploads) sharing [sharedHttpConnectionPool]. */
    override val publicHttp: Http by lazy {
        createPolicyScopedHttpClient(
            endpointPolicy = EndpointPolicy.PUBLIC_ONLY,
            dispatcher = auxiliaryHttpDispatcher,
        )
    }

    internal val activeHttpClients: List<Http> = buildList {
        for (client in listOf(capabilityHttp, eventQueueHttp, assetHttp)) {
            if (none { it === client }) {
                val _ = add(client)
            }
        }
    }

    override val hasExternalCacheDir: Boolean get() = app.externalCacheDir != null

    internal fun resolveCacheRootPath(external: Boolean): File {
        val base = if (external) (app.externalCacheDir ?: app.cacheDir) else app.cacheDir
        return File(base, "linkpoint_cache")
    }

    internal fun resolveCacheRoot(external: Boolean): File = resolveCacheRootPath(external).apply { mkdirs() }

    internal val initialGrid: Grid = Grid.byKey(prefs.gridKey, prefs.loadCustomGrids())

    internal val initialGridCacheKey: String = GridCacheKey.fromGrid(initialGrid).also {
        prefs.activeGridCacheKey = it
    }

    internal var streamingCacheRef: StreamingCacheController? = null

    internal var soundControllerRef: SoundController? = null

    @Volatile
    internal var assetBlacklistStoreRef: AssetBlacklistStore? = null

    @Volatile
    internal var griefPanicShieldControllerRef: GriefPanicShieldController? = null

    internal var parcelAudioRef: ParcelAudioPlayer? = null

    internal val hapticsController = ViewerHostHapticsController(
        app = app,
        prefs = prefs,
        sessionProvider = { with(host) { session } },
        worldInputProvider = { with(host) { worldInput } },
        displayPowerMonitorProvider = { with(host) { displayPowerMonitor } },
        batterySaverEnabledProvider = { with(host) { batterySaverEnabled.value } },
        appInForegroundProvider = { with(host) { appInForeground.value } },
    )

    internal val danceDeckController = ViewerHostDanceDeckController(
        sessionProvider = { with(host) { session } },
        hapticsController = hapticsController,
        selfDisplayNameProvider = {
            with(host) {
                val selfId = session.selfId
                selfId?.let { session.knownNames.value[it] }?.takeIf { it.isNotBlank() }
                    ?: session.selfName?.takeIf { it.isNotBlank() }
                    ?: "You"
            }
        },
    )

    internal var backgroundCacheRef: BackgroundAssetCacheEngine? = null

    internal var webViewStorageRef: GridWebViewStorageManager? = null

    override var chatTranslationControllerRef: ChatTranslationController? = null

    internal var chatLogStoreRef: ChatLogStore? = null

    internal var outfitLookbookStoreRef: OutfitLookbookStore? = null

    internal var notecardDraftStoreRef: NotecardDraftStore? = null

    @Volatile
    internal var scriptRevisionStoreRef: ScriptRevisionStore? = null

    @Volatile
    internal var merchantReplyTemplateStoreRef: MerchantReplyTemplateStore? = null

    @Volatile
    internal var imInboxTriageStoreRef: ImInboxTriageStore? = null

    internal var trackJournalStoreRef: TrackJournalStore? = null

    @Volatile
    internal var streamLibraryStoreRef: StreamLibraryStore? = null

    @Volatile
    internal var snapshotJournalStoreRef: SnapshotJournalStore? = null

    @Volatile
    internal var lindenLedgerStoreRef: LindenLedgerStore? = null

    @Volatile
    internal var offlineOutboxStoreRef: OfflineOutboxStore? = null

    @Volatile
    internal var hopItineraryStoreRef: HopItineraryStore? = null

    @Volatile
    internal var rentLeaseStoreRef: RentLeaseStore? = null

    @Volatile
    internal var tenantLeaseStoreRef: TenantLeaseStore? = null

    @Volatile
    internal var studioLocalAssetStoreRef: StudioLocalAssetStore? = null

    @Volatile
    internal var studioBuildSyncManifestStoreRef: FileStudioBuildSyncManifestStore? = null

    @Volatile
    internal var offlineInventorySnapshotStoreRef: OfflineInventorySnapshotStore? = null

    @Volatile
    internal var groupNoticeComposerStoreRef: GroupNoticeComposerStore? = null

    @Volatile
    internal var groupNoticeDigestCacheStoreRef: GroupNoticeDigestCacheStore? = null

    @Volatile
    internal var uiSoundsRef: LocalUiSounds? = null

    @Volatile
    internal var spatialPinStoreRef: SpatialPinStore? = null

    @Volatile
    internal var performanceDeckStoreRef: PerformanceDeckStore? = null

    @Volatile
    internal var gestureSoundboardStoreRef: GestureSoundboardStore? = null

    @Volatile
    internal var scriptDialogShortcutsStoreRef: ScriptDialogShortcutsStore? = null

    @Volatile
    internal var shoppingWishlistStoreRef: ShoppingWishlistStore? = null

    @Volatile
    internal var hypergridPassportStoreRef: HypergridPassportStore? = null

    @Volatile
    internal var regionTrackerStoreRef: RegionTrackerStore? = null

    @Volatile
    internal var groupTitleRegionRuleStoreRef: GroupTitleRegionRuleStore? = null

    @Volatile
    internal var incidentEvidenceLockerStoreRef: IncidentEvidenceLockerStore? = null

    @Volatile
    internal var explorationPassportStoreRef: ExplorationPassportStore? = null

    internal val inventorySmartCollectionStore: InventorySmartCollectionStore = InventorySmartCollectionStore(app)

    internal val inventoryItemTagStore: InventoryItemTagStore = InventoryItemTagStore(app)

    internal val inventoryOrganizationController: InventoryOrganizationController = InventoryOrganizationController(
        smartCollectionStore = inventorySmartCollectionStore,
        itemTagStore = inventoryItemTagStore,
        scope = scope,
        ioDispatcher = persistenceIoDispatcher,
    )

    internal fun queryFreeDiskBytesFor(dir: File): Long {
        freeSpaceProviderOverride?.let { return it(dir).coerceAtLeast(0L) }
        var target: File? = dir
        while (target != null && !target.exists()) target = target.parentFile
        val resolved = target ?: app.cacheDir
        val androidReported = runCatching {
            val sm = app.getSystemService(android.os.storage.StorageManager::class.java)
            if (sm != null) {
                sm.getAllocatableBytes(sm.getUuidForPath(resolved))
            } else {
                StatFs(resolved.absolutePath).availableBytes
            }
        }.getOrElse {
            runCatching { StatFs(resolved.absolutePath).availableBytes }.getOrDefault(0L)
        }
        return if (androidReported > 0L) androidReported else resolved.usableSpace.coerceAtLeast(0L)
    }

    internal val effectiveInitialExternal: Boolean = prefs.cacheLocationExternal && hasExternalCacheDir

    override val caches: AssetCacheManager = createViewerHostAssetCacheManager(this)

    /** Active per-grid cache namespace key (`<cacheRoot>/grids/<key>`). */
    override val activeGridCacheKey = MutableStateFlow(caches.activeGridKey())

    internal val _streamingCacheGeneration = MutableStateFlow(0L)

    /**
     * Monotonic generation incremented after every streaming [androidx.media3.datasource.cache.SimpleCache]
     * reset so mounted video overlays recreate their `ExoPlayer` against the new cache instance.
     */
    override val streamingCacheGeneration: StateFlow<Long> = _streamingCacheGeneration.asStateFlow()

    /** Display label of the grid whose cache namespace is currently active. */
    override val activeGridDisplayLabel = MutableStateFlow(initialGrid.label)

    /** Centralized startup and live-VRAM memory budget profile scaled to JVM heap, device RAM, and VRAM budget. */
    internal val _memoryBudgetProfile = MutableStateFlow(
        MemoryBudgetProfile.forAndroidContext(
            context = app,
            vramBudgetMb = prefs.vramBudgetMb,
            deviceTier = deviceTier,
        ),
    )

    override val memoryBudgetProfileState: StateFlow<MemoryBudgetProfile> = _memoryBudgetProfile.asStateFlow()

    internal val _effectiveVramBudgetMb = MutableStateFlow(_memoryBudgetProfile.value.effectiveVramBudgetMb)

    /** Effective GPU texture VRAM budget in MiB after RAM, Java heap, and device-tier clamping. */
    override val effectiveVramBudgetMb: StateFlow<Int> = _effectiveVramBudgetMb.asStateFlow()

    internal val _maxAllowedVramBudgetMb = MutableStateFlow(_memoryBudgetProfile.value.maxAllowedVramBudgetMb)

    /** Maximum GPU texture VRAM budget ceiling in MiB allowed by device RAM, Java heap, and tier. */
    override val maxAllowedVramBudgetMb: StateFlow<Int> = _maxAllowedVramBudgetMb.asStateFlow()

    internal var memoryBudgetProfile: MemoryBudgetProfile
        get() = _memoryBudgetProfile.value
        set(value) {
            _memoryBudgetProfile.value = value
            _effectiveVramBudgetMb.value = value.effectiveVramBudgetMb
            _maxAllowedVramBudgetMb.value = value.maxAllowedVramBudgetMb
        }

    override val activeExoPlayerRegistry = ActiveExoPlayerRegistry()

    /** Centralized tier-aware Media3 ExoPlayer factory with bounded buffers and trim hooks. */
    override val mediaPlayerFactory: MediaPlayerFactory = MediaPlayerFactory(
        deviceTierProvider = { with(host) { deviceTier } },
        memoryBudgetProvider = { with(host) { memoryBudgetProfile } },
        registry = activeExoPlayerRegistry,
    )

    /** Serializes per-grid cache switches, clears, reconfigurations, custom-grid deletions, and world-entry cache transitions. */
    internal val gridCacheMutex = Mutex()

    /**
     * Monotonic cache topology epoch incremented at the start of grid switches, cache relocations,
     * and cache clears so concurrent background sweeps abort cleanly between phases and never
     * overwrite [cacheOverview] with stale grid statistics.
     */
    override val cacheTopologyEpoch = java.util.concurrent.atomic.AtomicLong(0L)

    override val cacheOverviewLock = Any()

    /** Per-grid AndroidX WebKit profile manager isolating WebView cookies, DOM storage, and HTTP cache. */
    override val webViewStorage: GridWebViewStorageManager = GridWebViewStorageManager(
        initialGridKey = initialGridCacheKey,
        maxProfiles = prefs.deviceTierDefaults.maxWebViewProfiles,
        context = app,
    ).also { webViewStorageRef = it }

    override val streamingCache: StreamingCacheController = StreamingCacheController(
        context = app,
        initialRootDir = caches.rootDirectory(),
        initialStreamingLimitBytes = caches.bucketLimitBytes(CacheBucket.STREAMING),
        initialDownloadsLimitBytes = caches.bucketLimitBytes(CacheBucket.DOWNLOADS),
        initialStreamingEnabled = prefs.isCacheBucketEnabled(CacheBucket.STREAMING),
        initialDownloadsEnabled = prefs.isCacheBucketEnabled(CacheBucket.DOWNLOADS),
        initialMemoryCacheBytes = memoryBudgetProfile.coilMemoryCacheBytes,
        isMediaSessionActive = { with(host) { parcelAudioRef?.state?.value?.isAnyStreamActive == true } },
        isDiskPressureActive = caches::isDiskPressureActive,
        onExternalBytesWritten = { bytes -> with(host) { backgroundCacheRef?.recordExternalBytesWritten(bytes) } },
    ).also { streamingCacheRef = it }

    /** Cached HTTP GET client for general asset/tile/download traffic. */
    override val cachingHttp: Http = CachingHttp(assetHttp, caches.downloads)

    /** Grid-aware map tile loader backed by [assetHttp] (`OkHttpViewerHttp`) and [caches]'s `map_tiles` disk cache. */
    override val mapTileLoader: MapTileLoader = MapTileLoader(
        http = assetHttp,
        diskCacheProvider = caches::activeMapTileDiskCache,
        maxMemoryEntries = prefs.deviceTierDefaults.worldMapTileBitmapCacheEntries,
        maxMemoryBytes = memoryBudgetProfile.mapTileCacheBytes,
        maxTileDimensionPx = mapTileMaxDimensionPx(deviceTier),
        preferRgb565 = deviceTier == DeviceTier.CONSTRAINED,
    )

    override val cacheOverview = MutableStateFlow(caches.initialOverview())

    override val cacheOperationCoordinator = CacheOperationCoordinator(scope = scope)

    override val cacheOperationState: StateFlow<CacheOperationState> = cacheOperationCoordinator.state

    /** Background write-behind, disk-space auto-purge, glTF caching & avatar prefetch engine. */
    override val backgroundCache = BackgroundAssetCacheEngine(
        cacheManager = caches,
        scope = scope,
        maxPendingWriteBytes = memoryBudgetProfile.backgroundPendingWriteBytes,
        topologyEpochProvider = { with(host) { cacheTopologyEpoch.get() } },
        onOverviewChangedWithEpoch = { overview, sweepEpoch ->
            with(host) {
                publishSweepCacheOverview(overview, sweepEpoch)
            }
        },
    ).also { backgroundCacheRef = it }

    override val backgroundCacheTelemetry = backgroundCache.telemetry

    override val gesturesEnabled = MutableStateFlow(prefs.gesturesEnabled)

    internal var companionSessionManagerRef: CompanionSessionManager? = null

    /**
     * Shared per-account filter policy resolving live companion DND/mute state, cached per-account
     * VIP friends, and grid-scoped group mutes without leaking primary account filters.
     */
    internal val companionAlertFilterPolicy = CompanionAlertFilterPolicy(
        sessionProvider = { accountScope -> with(host) { companionSessionManagerRef?.sessionFor(accountScope) } },
        vipFriendIdsLoader = { accountScope ->
            with(host) {
                val profile = companionSessionManagerRef?.profileFor(accountScope)
                if (profile != null) {
                    prefs.loadVipFriendIds(prefs.canonicalAccountScope(profile.gridKey, profile.residentName))
                } else {
                    emptySet()
                }
            }
        },
        gridScopeForAccount = { accountScope ->
            with(host) {
                companionSessionManagerRef?.profileFor(accountScope)?.gridKey?.let { prefs.resolveGridScope(it) }
            }
        },
        primaryGridScopeProvider = { with(host) { prefs.resolveGridScope(activeGridCacheKey.value) } },
        primaryIsGroupMuted = { groupId, nowMs -> with(host) { isGroupMuted(groupId, nowMs) } },
        groupMuteRulesLoader = { gridScope, nowMs ->
            with(host) {
                prefs.loadGroupChatMuteRules(gridScope = gridScope, nowMs = nowMs)
            }
        },
        keywordConfigLoader = { accountScope ->
            with(host) {
                val profile = companionSessionManagerRef?.profileFor(accountScope)
                if (profile != null) {
                    prefs.loadKeywordAlertConfig(prefs.canonicalAccountScope(profile.gridKey, profile.residentName))
                } else {
                    null
                }
            }
        },
        avatarNameFallbackProvider = { accountScope ->
            with(host) {
                companionSessionManagerRef?.profileFor(accountScope)?.residentName
            }
        },
        primaryGroupNotificationRule = { groupId, nowMs ->
            with(host) {
                groupNotificationRule(groupId, nowMs)
            }
        },
        primaryIsGroupUntilRelogSnoozed = { groupId ->
            with(host) {
                isGroupUntilRelogSnoozed(groupId)
            }
        },
        groupNotificationRulesLoader = { gridScope, nowMs ->
            with(host) {
                prefs.loadGroupNotificationRules(gridScope = gridScope, nowMs = nowMs)
            }
        },
    )

    /** Standalone, project-scoped disk-backed Local Texture store persisted across sessions. */
    override val studioLocalAssetStore: StudioLocalAssetStore = ViewerHostLocalTextureController.createStudioLocalAssetStore(
        filesDir = app.filesDir,
        deviceTier = deviceTier,
        localTextureCacheBytes = memoryBudgetProfile.localTextureCacheBytes,
    ).also { studioLocalAssetStoreRef = it }

    override val session = createViewerHostSession(this)

    override val textureMemoryTier: TextureMemoryTier
        get() = TextureMemoryTier.fromDeviceTier(deviceTier)

    override val assetStreamingTier: AssetStreamingTier
        get() = AssetStreamingTier.fromDeviceTier(deviceTier)

    override val textures = TextureFetcher.forMemoryTier(
        tier = textureMemoryTier,
        http = assetHttp,
        scope = scope,
        capability = { with(host) { resolveTextureCapability(session.capabilities.value) } },
        maxDimension = prefs.maxTextureDimension,
        diskCache = caches.textures,
        maxDecodedCacheBytes = minOf(
            memoryBudgetProfile.textureDecodedCacheBytes,
            textureMemoryTier.maxDecodedCacheBytes,
        ),
        maxMipCacheBytes = minOf(
            memoryBudgetProfile.textureMipCacheBytes,
            textureMemoryTier.maxMipCacheBytes,
        ),
        generateCpuMipChain = false,
        maxStagedRawBytes = memoryBudgetProfile.textureStagedRawBytes,
        localTextureResolver = { host.resolveLocalTextureData(it) },
        bakedTextureResolver = { host.session.resolveLocalBakedTextureData(it) },
    ).also { fetcher ->
        session.setLocalBakedTextureEvictionListener { assetId ->
            fetcher.evictLocalPrepared(assetId)
        }
    }

    /** Shared Android OS audio policy gate (audio mode, ringer mode, DND, sound effects). */
    override val systemAudioPolicyGate = SystemAudioPolicyGate(app)

    /** Centralized Android audio focus arbitration across voice, ringtone, previews, UI chimes, and parcel media. */
    override val audioFocusCoordinator = AppAudioFocusCoordinator(app)

    /** Shared Android 13+ head-tracking hub feeding both 3D binaural SFX and WebRTC spatial voice. */
    override val headTrackingHub = HeadTrackingHub(app)

    /** Per-account media domain filter store for parcel audio and Shared Media privacy gating. */
    override val mediaDomainFilterStore = MediaDomainFilterStore()

    /** Google Cast / Media3 CastPlayer coordinator for parcel streams and video overlays. */
    override val castCoordinator = CastSessionCoordinator(
        context = app,
        audioFocusCoordinator = audioFocusCoordinator,
    )

    /** Local MCP Server governance, approval queue, audit trail, and Kill Switch. */
    override val mcpPolicy = McpPolicyController(approvalTimeoutMs = prefs.mcpApprovalTimeoutMs).apply {
        applyPersistedPermissions(prefs.loadMcpToolPermissions())
    }

    /** Shared rebindable Android TTS engine coordinator backing live readout and document playback. */
    internal val sharedTtsEngine = SharedSpokenReadoutTtsEngine(
        delegate = AndroidSpokenReadoutTtsEngine(appContext = app, scope = scope),
    )

    /** Commute spoken readout coordinator with priority queueing, audio focus, and locale routing. */
    override val spokenReadout = SpokenReadoutCoordinator(
        engine = sharedTtsEngine.createClient(),
        audioFocusCoordinator = audioFocusCoordinator,
        settingsProvider = { with(host) { audioSettings.value } },
        policyGate = systemAudioPolicyGate,
        isVoiceOrRingingActive = { host.isVoiceOrRingingActive() },
        isDoNotDisturb = { with(host) { session.doNotDisturb.value } },
        mutedIdsProvider = { with(host) { session.mutedIds.value } },
        isDoNotDisturbForAccount = { with(host) { companionAlertFilterPolicy.isDoNotDisturb(it) } },
        mutedIdsForAccount = { with(host) { companionAlertFilterPolicy.mutedIds(it) } },
        isPrivacyShieldActive = { with(host) { privacyShieldState.value.isActive } },
        isHeadsetConnected = {
            with(host) {
                AndroidHeadsetRouteDetector.isHeadsetOutputConnected(app, voiceEngine.audioRoutingState)
            }
        },
        translationStatesProvider = { with(host) { chatTranslationControllerRef?.messageStates?.value ?: emptyMap() } },
        detectedLanguagesProvider = { with(host) { chatTranslationControllerRef?.conversationDetectedLanguages?.value ?: emptyMap() } },
        radarStringsProvider = { with(host) { RadarAlertStrings.fromContext(LocalizedContextProvider.wrap(app)) } },
        dialogStringsProvider = { with(host) { SpokenReadoutDialogStrings.fromContext(LocalizedContextProvider.wrap(app)) } },
        redactedSpokenStringsProvider = { with(host) { PrivacyShieldRedactedSpokenStrings.fromContext(app) } },
        canShowRadarNames = { with(host) { !rlvaEnabled.value || session.rlva.canShowNames() } },
        canShowRadarLocation = { with(host) { !rlvaEnabled.value || session.rlva.canShowLocation() } },
        canShowNameFor = { avatarId ->
            with(host) {
                RlvaPrivacyRedactor.resolve(rlvaEnabled.value, session.rlva).canShowNameFor(avatarId)
            }
        },
        redactedResidentNameProvider = {
            with(host) {
                ViewerHostBridge.getString(
                    LocalizedContextProvider.wrap(app),
                    ViewerHostStringKey.CHAT_AI_RESIDENT_FALLBACK,
                )
            }
        },
    )

    /** Long-form document audio reader controller for notecards and group notices. */
    override val documentAudioReader = DocumentAudioReaderController(
        engine = sharedTtsEngine.createClient(),
        audioFocusCoordinator = audioFocusCoordinator,
        settingsProvider = { with(host) { audioSettings.value } },
        scope = scope,
        policyGate = systemAudioPolicyGate,
        isVoiceOrRingingActive = { host.isVoiceOrRingingActive() },
        contentTranslationStatesProvider = { with(host) { chatTranslationControllerRef?.contentStates?.value ?: emptyMap() } },
    )

    /** Last unexpected disconnect reason preserved across the transition back to LoginScreen. */
    override val lastDisconnectNotice = MutableStateFlow<DisconnectNotice?>(null)

    @Volatile internal var loginJob: kotlinx.coroutines.Job? = null

    @Volatile internal var lastKnownRegionName: String? = null

    internal var activeSessionGridKey: String
        get() = if (isHostInitialized) host.activeSessionGridKey else prefs.gridKey
        set(value) {
            if (isHostInitialized) host.activeSessionGridKey = value
        }

    internal var activeSessionResidentName: String
        get() = if (isHostInitialized) host.activeSessionResidentName else prefs.rememberedName
        set(value) {
            if (isHostInitialized) host.activeSessionResidentName = value
        }

    override val rentLeaseStore = RentLeaseStore(
        rootDir = File(app.filesDir, RentLeaseStore.DIRECTORY_NAME),
    ).also { rentLeaseStoreRef = it }

    override val tenantLeaseStore = TenantLeaseStore(
        rootDir = File(app.filesDir, TenantLeaseStore.DIRECTORY_NAME),
    ).also { tenantLeaseStoreRef = it }

    override val roleplayController = createViewerHostRoleplayController(this)

    internal val tryOnSandboxController = TryOnSandboxController(
        gateway = object : TryOnSandboxGateway {
            override fun isCrowdDietActive(): Boolean = if (isHostInitialized) host.crowdDietState.value.active else false

            override fun crowdDietActiveNotice(): String = ViewerHostBridge.getString(
                LocalizedContextProvider.wrap(app),
                ViewerHostStringKey.TRY_ON_NOTICE_CROWD_DIET_ACTIVE,
            )

            override fun captureSnapshot(): app.linkpoint.core.TryOnOutfitSnapshot = session.captureTryOnSnapshot(host.resolveSelfAvatarComplexity())

            override fun computeDiff(
                baseline: app.linkpoint.core.TryOnOutfitSnapshot,
            ): app.linkpoint.core.TryOnOutfitDiff = session.computeTryOnDiff(baseline, host.resolveSelfAvatarComplexity())

            override suspend fun revertToSnapshot(
                snapshot: app.linkpoint.core.TryOnOutfitSnapshot,
            ): app.linkpoint.core.TryOnRevertResult = session.revertToTryOnSnapshotResult(snapshot)

            override suspend fun restoreWearableSlotOrder(
                snapshot: app.linkpoint.core.TryOnOutfitSnapshot,
                slot: app.linkpoint.core.model.WearableType,
            ): OutfitActionResult = session.restoreTryOnWearableSlotOrderResult(snapshot, slot)

            override fun detachAttachment(itemId: UUID, pointName: String): OutfitActionResult = session.detachInventoryItemResult(itemId, pointName)

            override suspend fun validateRestoreAttachment(itemId: UUID, pointId: Int): OutfitActionResult = session.validateTryOnAttachmentRestoreResult(itemId, pointId)

            override suspend fun restoreAttachment(itemId: UUID, pointId: Int): OutfitActionResult = session.restoreTryOnAttachmentItemResult(itemId, pointId)

            override fun takeOffWearable(itemId: UUID): OutfitActionResult = session.takeOffWearableItemResult(itemId)

            override suspend fun restoreWearable(
                itemId: UUID,
                slot: app.linkpoint.core.model.WearableType,
            ): OutfitActionResult = session.restoreTryOnWearableItemResult(itemId, slot)
        },
    )

    override val palette: MutableStateFlow<String> = MutableStateFlow(ViewerHostBridge.resolvePaletteKey(prefs.paletteKey))

    /** 3D and minimap parcel property lines overlay toggle (default off). */
    override val showPropertyLines = MutableStateFlow(prefs.showPropertyLines)

    /** 3D and minimap land ownership tint overlay toggle (default off). */
    override val showLandOwners = MutableStateFlow(prefs.showLandOwners)

    /** 3D parcel ban-line fence visibility mode (default hidden). */
    override val banLineMode = MutableStateFlow(prefs.banLineMode)

    /** Configurable GPU texture VRAM budget in MB (default 256 MB). */
    override val vramBudgetMb = MutableStateFlow(prefs.vramBudgetMb)

    /**
     * Client-side Asset Blacklist store tracking session-only temporary derenders and
     * per-account/grid persisted permanent blacklist entries.
     */
    override val assetBlacklistStore = AssetBlacklistStore(
        initialPermanent = prefs.loadAssetBlacklist(activeAccountKey(), legacyActiveAccountKey()),
    ).also {
        assetBlacklistStoreRef = it
        mediaDomainFilterStore.loadPermanent(
            rules = prefs.loadMediaFilterRules(activeAccountKey(), legacyActiveAccountKey()),
            clearSession = false,
        )
    }

    /**
     * Account- and grid-scoped persistent safety watchlist store tracking repeat griefers
     * across sessions.
     */
    override val safetyWatchlistStore = SafetyWatchlistStore(
        initialEntries = prefs.loadSafetyWatchlist(activeAccountKey(), legacyActiveAccountKey()),
    )

    override val latestWatchlistAlert = MutableStateFlow<RadarWatchlistAlertState?>(null)

    internal val backgroundWorldTeardownLock = Any()

    internal var backgroundWorldTeardownJob: Job? = null

    internal val _backgroundWorldTeardownActive = MutableStateFlow(false)

    internal val _isInPictureInPictureMode = MutableStateFlow(false)

    /** True while [MainActivity] is currently displayed in an Android Picture-in-Picture window. */
    override val isInPictureInPictureMode: StateFlow<Boolean> = _isInPictureInPictureMode.asStateFlow()

    /** Play avatar typing animation (`ANIM_AGENT_TYPE` or client AO `TYPING` slot) while typing in local chat (default on). */
    override val playTypingAnimation = MutableStateFlow(prefs.playTypingAnimation)

    /** Broadcast local chat `START_TYPING` / `STOP_TYPING` indicators to nearby residents (default on). */
    override val sendLocalTypingIndicators = MutableStateFlow(prefs.sendLocalTypingIndicators)

    /** Send 1-to-1 IM `TYPING_START` / `TYPING_STOP` notifications to the other resident (default on). */
    override val sendImTypingIndicators = MutableStateFlow(prefs.sendImTypingIndicators)

    /** Loops the user's configured ringtone for foreground incoming voice calls while ducking parcel media. */
    override val incomingCallRingtone = IncomingCallRingtoneController(
        context = app,
        audioFocusCoordinator = audioFocusCoordinator,
        policyGate = systemAudioPolicyGate,
        ringtoneUriProvider = { with(host) { incomingVoiceCallRingtoneUri.value } },
        scope = scope,
    )

    /** Shared host-managed monitor for display refresh rate, OS Battery Saver, and thermal throttling. */
    override val displayPowerMonitor: DevicePowerDisplayMonitor = DevicePowerDisplayMonitor(app).apply {
        updateAppBatterySaver(prefs.batterySaverEnabled)
    }

    /** Counted UI Activity tracker decoupling session persistence from Activity lifecycles. */
    override val lifecycleTracker: SessionLifecycleTracker = SessionLifecycleTracker(
        onTransition = { visible -> with(host) { onAppForegroundChanged(visible) } },
        onUiAudioSurfaceTransition = { active -> with(host) { onUiAudioSurfaceChanged(active) } },
    )

    override val visibleActivityCount: StateFlow<Int> = lifecycleTracker.visibleActivityCount

    /** True while at least one UI Activity is started; message notifications post only when false. */
    override val appInForeground: StateFlow<Boolean> = lifecycleTracker.appInForeground

    /** True while either full-viewer foreground or at least one floating bubble window is active. */
    override val uiAudioSurfaceActive: StateFlow<Boolean> = lifecycleTracker.uiAudioSurfaceActive

    /** In-memory per-thread chat drafts preserved across tabs, threads, rotations, and reconnects. */
    override val chatDrafts = ChatDraftStore()

    internal fun cancelBackgroundWorldTeardown() {
        with(host) {
            synchronized(backgroundWorldTeardownLock) {
                backgroundWorldTeardownJob?.cancel()
                backgroundWorldTeardownJob = null
                _backgroundWorldTeardownActive.value = false
            }
        }
    }

    internal fun scheduleBackgroundWorldTeardown() {
        with(host) {
            synchronized(backgroundWorldTeardownLock) {
                backgroundWorldTeardownJob?.cancel()
                backgroundWorldTeardownJob = null
                if (appInForeground.value || keepWorldSceneInBackground.value || _pocketModeEnabled.value) {
                    _backgroundWorldTeardownActive.value = false
                    return
                }
                val graceMs = backgroundWorldTeardownGraceMs.coerceAtLeast(0L)
                backgroundWorldTeardownJob = scope.launch {
                    if (graceMs > 0L) {
                        delay(graceMs)
                    }
                    val shouldTrimConstrained = synchronized(backgroundWorldTeardownLock) {
                        if (!appInForeground.value && !keepWorldSceneInBackground.value) {
                            _backgroundWorldTeardownActive.value = true
                            deviceTier == DeviceTier.CONSTRAINED
                        } else {
                            false
                        }
                    }
                    if (shouldTrimConstrained) {
                        trimMemory(MemoryTrimTier.AGGRESSIVE)
                    }
                }
            }
        }
    }

    internal fun onAppForegroundChanged(inForeground: Boolean) {
        with(host) {
            session.setAppForeground(inForeground)
            bugReporter.recordBreadcrumb("lifecycle", if (inForeground) "App entered foreground" else "App moved to background")
            session.setForeground(inForeground)
            syncPowerWifiLock()
            if (!inForeground) {
                multiHudPersistence.flushPending()
                val _ = scope.launch(Dispatchers.IO) {
                    val _ = offlineOutboxStore.flushPendingPeers()
                }
                displayPowerMonitor.stop()
                soundController.cancelStereoPanTest()
                notificationTonePreview.stop()
                inventorySoundPreview.stop()
                backgroundNotifications.onAppBackgrounded()
                scheduleBackgroundWorldTeardown()
            }
            if (inForeground) {
                syncPocketModeFromPrefs()
                clearForegroundServiceTimeoutState()
                cancelBackgroundWorldTeardown()
                displayPowerMonitor.start()
                backgroundNotifications.onAppForegrounded()
                if (updatesDelegate.isInitialized()) {
                    updates.onAppForegrounded()
                }
                resumeConnectivityAndReconnectOnForegroundReturn(
                    connectionState = effectiveConnectionState(),
                    autoReconnectActive = isAutoReconnectActive() || companionSessionManager.hasActiveAutoReconnect(),
                    refreshConnectivity = { connectivityObserver?.refreshNow() },
                    wakeScheduledBackoff = {
                        autoReconnectController.wakeScheduledBackoff()
                        companionSessionManager.wakeScheduledAutoReconnects()
                    },
                )
                val _ = syncVoiceAndMediaForegroundService(foregroundEligible = true)
            }
        }
    }

    @Volatile
    internal var foregroundServiceTimedOut: Boolean = false

    @Volatile
    internal var timedOutForegroundServiceTypes: Int = 0

    internal var retainedGrid: Grid?
        get() = if (isHostInitialized) host.retainedGrid else null
        set(value) {
            if (isHostInitialized) host.retainedGrid = value
        }

    /** Controls self avatar & attachment visibility while camera is in Mouselook. */
    override val mouselookSelfVisibility = MutableStateFlow(prefs.mouselookSelfVisibility)

    /** In-app reduced motion preference that suppresses non-essential animations alongside system settings. */
    override val reduceMotionEnabled = MutableStateFlow(prefs.reduceMotionEnabled)

    /** Optional explicit user override for pausing live telemetry (`null` = follow reduced motion). */
    override val telemetryPausedOverride = MutableStateFlow(prefs.telemetryPausedOverride)

    /** Persisted 3D visual comfort shield preset and individual shield switches. */
    override val visualComfortSettings = MutableStateFlow(prefs.visualComfortSettings)
    override val visualComfortMode = MutableStateFlow(visualComfortSettings.value.mode)

    /** Optional CRT scanline & subtle phosphor vignette overlay when Pip-Boy layout is active. */
    override val crtEffectsEnabled = MutableStateFlow(prefs.crtEffectsEnabled)

    /** Optional Liquid Glass AGSL refractive shaders, frosted backdrop blur, and silk wave atmosphere. */
    override val glassEffectsEnabled = MutableStateFlow(prefs.glassEffectsEnabled)

    /** Aurora dynamic weather settings (persisted preset + live intensity/wind/lightning). */
    override val weatherSettings = MutableStateFlow(WeatherPreset.fromKey(prefs.weatherPresetKey).toSettings())

    override val canUndoQuickRoutineStateFlow = MutableStateFlow(false)

    override val mcpPendingApprovals = mcpPolicy.pendingApprovals

    override val subViews = ScreenSubViewRegistry()

    override val defaultCreationPermissions = MutableStateFlow(prefs.loadDefaultCreationPermissions())

    override val companionWindowRegistry = CompanionWindowRegistry()

    internal val lslFolders = LslLocalIncludeFolderController(app, prefs)

    internal val navigationRequestSeq = java.util.concurrent.atomic.AtomicLong(0L)

    internal val resourcesReleased = java.util.concurrent.atomic.AtomicBoolean(false)

    internal val exactAlarmPermissionReceiverLock = Any()

    internal var exactAlarmPermissionReceiver: BroadcastReceiver? = null

    internal fun onUiAudioSurfaceChanged(active: Boolean) {
        with(host) {
            if (active) {
                syncSystemAudioPolicyObservation(uiAudioSurfaceActive = true)
            } else {
                syncSystemAudioPolicyObservation(uiAudioSurfaceActive = false)
                uiSounds.onAppBackgrounded()
                ViewerHostBridge.flushOfflineBuildStudioAutosave(this)
            }
        }
    }

    internal fun unregisterExactAlarmPermissionReceiver() {
        with(host) {
            val receiver = synchronized(exactAlarmPermissionReceiverLock) {
                exactAlarmPermissionReceiver.also { exactAlarmPermissionReceiver = null }
            }
            if (receiver != null) {
                val _ = runCatching { app.unregisterReceiver(receiver) }
            }
        }
    }

    internal val pendingGridCacheJobs = java.util.concurrent.CopyOnWriteArrayList<Job>()

    internal data class TrackedInventorySnapshotJob(
        val job: Job,
        val isClosingSnapshot: Boolean,
    )

    internal val inventorySnapshotJobsLock = Any()

    internal val pendingInventorySnapshotJobsByAccount = HashMap<String, MutableSet<TrackedInventorySnapshotJob>>()

    internal fun trackInventorySnapshotWriteJob(
        accountScope: String,
        isClosingSnapshot: Boolean = false,
        expectedWriteEpoch: OfflineInventorySnapshotStore.WriteEpoch? = null,
        block: suspend (OfflineInventorySnapshotStore.WriteEpoch) -> Unit,
    ): Job {
        with(host) {
            val normalizedScope = accountScope.trim()
            val epoch = expectedWriteEpoch ?: offlineInventorySnapshotStore.currentWriteEpoch(normalizedScope)
            val job = scope.launch(persistenceIoDispatcher, start = CoroutineStart.LAZY) {
                block(epoch)
            }
            val tracked = TrackedInventorySnapshotJob(job = job, isClosingSnapshot = isClosingSnapshot)
            synchronized(inventorySnapshotJobsLock) {
                val _ = pendingInventorySnapshotJobsByAccount
                    .getOrPut(normalizedScope) { LinkedHashSet() }
                    .add(tracked)
            }
            val _ = job.invokeOnCompletion {
                synchronized(inventorySnapshotJobsLock) {
                    val jobs = pendingInventorySnapshotJobsByAccount[normalizedScope]
                    if (jobs != null) {
                        val _ = jobs.remove(tracked)
                        if (jobs.isEmpty()) {
                            val _ = pendingInventorySnapshotJobsByAccount.remove(normalizedScope)
                        }
                    }
                }
            }
            trackGridCacheJob(job)
            val _ = job.start()
            return job
        }
    }

    internal fun clearSessionTransientState(
        userInitiated: Boolean,
        clearTransientUserStores: Boolean = userInitiated,
        clearOutboundChat: Boolean = true,
    ) = with(host) {
        clearSessionTransientStateImpl(
            userInitiated = userInitiated,
            clearTransientUserStores = clearTransientUserStores,
            clearOutboundChat = clearOutboundChat,
        )
    }

    internal fun syncLookAtPrivacyToSession() {
        with(host) {
            session.setLookAtPrivacyPolicy(
                LookAtPrivacyPolicy(
                    dontSendLookAtToOthers = hideLookAtFromOthers.value,
                    dontSendAnyLookAt = dontSendAnyLookAt.value,
                ),
            )
            session.setPrivatePointAtTarget(privatePointAtTarget.value)
        }
    }

    internal fun mapTileMaxDimensionPx(tier: DeviceTier): Int = if (tier == DeviceTier.CONSTRAINED) {
        MapTileLoader.CONSTRAINED_MAX_TILE_DIMENSION_PX
    } else {
        MapTileLoader.DEFAULT_MAX_TILE_DIMENSION_PX
    }

    internal fun resolveRoleplayAvatarId(): UUID? = with(host) {
        session.selfId?.takeUnless { it == Messages.NULL_UUID }
    }

    override fun activeAccountKey(): String = if (::host.isInitialized) {
        host.activeAccountKeyImpl()
    } else {
        val grid = prefs.gridKey.ifBlank { Grid.AGNI.key }
        val name = prefs.rememberedName.ifBlank { "resident" }
        prefs.canonicalAccountScope(grid, name)
    }

    override fun legacyActiveAccountKey(): String = if (::host.isInitialized) {
        host.legacyActiveAccountKeyImpl()
    } else {
        val grid = prefs.gridKey.ifBlank { Grid.AGNI.key }
        val name = prefs.rememberedName.ifBlank { "resident" }
        "${grid}_$name"
    }

    companion object {
        internal const val AUXILIARY_HTTP_MAX_REQUESTS_PER_HOST: Int = 4
        internal const val AUXILIARY_HTTP_MAX_REQUESTS: Int = 8
    }
}
