package app.linkpoint.viewer

import android.app.AlarmManager
import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.StatFs
import android.os.SystemClock
import androidx.annotation.StringRes
import androidx.core.content.ContextCompat
import app.linkpoint.core.ChatSessionScope
import app.linkpoint.core.DeviceHardwareProfile
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.LookAtPrivacyPolicy
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.OutboundChatFlushReport
import app.linkpoint.core.OutboundChatQueue
import app.linkpoint.core.OutgoingTypingSettings
import app.linkpoint.core.QueuedChatMessage
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.audio.MediaDomainDecision
import app.linkpoint.core.audio.MediaDomainEvaluation
import app.linkpoint.core.audio.MediaDomainFilterStore
import app.linkpoint.core.audio.MediaFilterSnapshot
import app.linkpoint.core.audio.MediaFilterSource
import app.linkpoint.core.audio.SoundFetcher
import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.cache.BackgroundAssetCacheEngine
import app.linkpoint.core.cache.CacheBucket
import app.linkpoint.core.cache.CacheLocationChangeResult
import app.linkpoint.core.cache.CacheOverview
import app.linkpoint.core.cache.CachingHttp
import app.linkpoint.core.cache.DiskSpacePolicy
import app.linkpoint.core.cache.ExternalStorageClearLifecycle
import app.linkpoint.core.cache.ExternalStorageContributor
import app.linkpoint.core.cache.ExternalStorageSnapshot
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.cache.PurgeResult
import app.linkpoint.core.cancelAllGesturePlayback
import app.linkpoint.core.chat.AutoReplaceList
import app.linkpoint.core.chat.BoundedTranslationCache
import app.linkpoint.core.chat.ChatOutboundOptions
import app.linkpoint.core.chat.EmojiDictionary
import app.linkpoint.core.chat.OocBracketStyle
import app.linkpoint.core.classifyDeviceTier
import app.linkpoint.core.diagnostics.AssetPipelineTelemetry
import app.linkpoint.core.diagnostics.AvatarComplexitySummary
import app.linkpoint.core.diagnostics.MeshAssetDiagnostics
import app.linkpoint.core.diagnostics.MouselookSelfVisibility
import app.linkpoint.core.diagnostics.NetworkTelemetry
import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.diagnostics.SceneMeshScanSummary
import app.linkpoint.core.diagnostics.TextureStreamerTelemetry
import app.linkpoint.core.env.AuroraRenderSettings
import app.linkpoint.core.env.WeatherPreset
import app.linkpoint.core.griefGuard
import app.linkpoint.core.image.LocalTextureEntry
import app.linkpoint.core.image.PromotionDispatchStatus
import app.linkpoint.core.image.StudioLocalAssetStore
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.image.TextureMemoryTier
import app.linkpoint.core.inventory.BrokenLinkScope
import app.linkpoint.core.login.DestinationKind
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.GridLiveInfo
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.login.LoginRequest
import app.linkpoint.core.mcp.AutomationRule
import app.linkpoint.core.mcp.AutomationRuleEngine
import app.linkpoint.core.mcp.BuiltInRoutines
import app.linkpoint.core.mcp.DefaultAutomationRules
import app.linkpoint.core.mcp.McpAccessScope
import app.linkpoint.core.mcp.McpApprovalChoice
import app.linkpoint.core.mcp.McpExecutionResult
import app.linkpoint.core.mcp.McpPermissionProfile
import app.linkpoint.core.mcp.McpPolicyController
import app.linkpoint.core.mcp.McpToolPermission
import app.linkpoint.core.mcp.QuickRoutine
import app.linkpoint.core.mcp.QuickRoutineRunner
import app.linkpoint.core.mcp.QuickRoutineStatus
import app.linkpoint.core.model.AssetUploadQuote
import app.linkpoint.core.model.AutoPilotState
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.GroupNotice
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.LandResourcesReport
import app.linkpoint.core.model.LoadUrlValidationResult
import app.linkpoint.core.model.LoadUrlValidator
import app.linkpoint.core.model.NoticeAttachmentState
import app.linkpoint.core.model.NotificationCategory
import app.linkpoint.core.model.NotificationKind
import app.linkpoint.core.model.NotificationRecord
import app.linkpoint.core.model.NotificationStatus
import app.linkpoint.core.model.ObjectPropertiesInfo
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.PaymentNotice
import app.linkpoint.core.model.PendingOffer
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.model.TaskInventoryLoadState
import app.linkpoint.core.model.TeleportHistoryEntry
import app.linkpoint.core.model.TeleportHistoryFilter
import app.linkpoint.core.model.UploadedAssetResult
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.net.AutoReconnectController
import app.linkpoint.core.net.AutoReconnectState
import app.linkpoint.core.net.BasicNetworkMonitor
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.ErrorRecoveryManager
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.NetworkMonitor
import app.linkpoint.core.net.ProxyConfig
import app.linkpoint.core.net.ProxyReachabilityTester
import app.linkpoint.core.net.ProxyTestResult
import app.linkpoint.core.parcel.BanLineMode
import app.linkpoint.core.scene.AnimFetcher
import app.linkpoint.core.scene.AssetBlacklistEntry
import app.linkpoint.core.scene.AssetBlacklistSnapshot
import app.linkpoint.core.scene.AssetBlacklistStore
import app.linkpoint.core.scene.AssetBlacklistType
import app.linkpoint.core.scene.AssetStreamingTier
import app.linkpoint.core.scene.AvatarComplexity
import app.linkpoint.core.scene.AvatarComplexityReport
import app.linkpoint.core.scene.AvatarPoseState
import app.linkpoint.core.scene.AvatarPoseTimelineState
import app.linkpoint.core.scene.AvatarPoser
import app.linkpoint.core.scene.AvatarRenderOverride
import app.linkpoint.core.scene.BeaconCategory
import app.linkpoint.core.scene.CameraBookmark
import app.linkpoint.core.scene.CameraFocusTarget
import app.linkpoint.core.scene.CameraRail
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.CameraSnapAngle
import app.linkpoint.core.scene.CinematicLookComparisonState
import app.linkpoint.core.scene.FileStudioBuildSyncManifestStore
import app.linkpoint.core.scene.GriefGuardCoordinator
import app.linkpoint.core.scene.GriefGuardIncident
import app.linkpoint.core.scene.GriefGuardState
import app.linkpoint.core.scene.LegacyMaterialFetcher
import app.linkpoint.core.scene.MaterialFetcher
import app.linkpoint.core.scene.MeshFetcher
import app.linkpoint.core.scene.MiniMapMarkColor
import app.linkpoint.core.scene.MiniMapSpatialPin
import app.linkpoint.core.scene.MiniMapState
import app.linkpoint.core.scene.MultiAvatarPoseState
import app.linkpoint.core.scene.ParcelBudgetMetric
import app.linkpoint.core.scene.PredictivePreloadTelemetry
import app.linkpoint.core.scene.PredictiveTexturePreloader
import app.linkpoint.core.scene.SculptFetcher
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.SpatialPin
import app.linkpoint.core.scene.StudioBuildConflictResolution
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WaypointTarget
import app.linkpoint.core.scene.WorldBeacon
import app.linkpoint.core.scene.WorldPicker
import app.linkpoint.core.tools.AoProfile
import app.linkpoint.core.tools.AoRuntimeState
import app.linkpoint.core.tools.AoSet
import app.linkpoint.core.tools.AoSitOverrideMode
import app.linkpoint.core.tools.AoSlot
import app.linkpoint.core.tools.AoStepDirection
import app.linkpoint.core.tools.ClientAoController
import app.linkpoint.core.tools.Contact
import app.linkpoint.core.tools.ContactSetState
import app.linkpoint.core.tools.ContactSets
import app.linkpoint.core.tools.LovenseApiResult
import app.linkpoint.core.tools.LovenseConfig
import app.linkpoint.core.tools.LovenseStatusSnapshot
import app.linkpoint.core.tools.LslBridgeStatusSnapshot
import app.linkpoint.core.tools.PairingPayload
import app.linkpoint.core.tools.PairingPayloadCodec
import app.linkpoint.core.tools.PoseStandController
import app.linkpoint.core.tools.PoseStandStance
import app.linkpoint.core.tools.PoseStandState
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.core.tools.ResolvedContactSetInfo
import app.linkpoint.core.tools.RlvaCommandCategory
import app.linkpoint.core.tools.RlvaEngine
import app.linkpoint.core.tools.RlvaOwnerVerificationMode
import app.linkpoint.core.tools.RlvaTrustPolicy
import app.linkpoint.core.tools.RlvaTrustPreset
import app.linkpoint.core.tools.SlurlDestination
import app.linkpoint.core.tools.SlurlParser
import app.linkpoint.core.tools.TeleportRallyState
import app.linkpoint.core.tools.ZhaoAoImportResult
import app.linkpoint.core.voice.IncomingVoiceCall
import app.linkpoint.core.voice.VoiceProcessingSettings
import app.linkpoint.core.voice.VoiceSessionState
import app.linkpoint.core.worlds.LocalWorldSession
import app.linkpoint.core.worlds.PlanetParams
import app.linkpoint.core.worlds.WorldSession
import app.linkpoint.viewer.appfunctions.AppFunctionsSyncController
import app.linkpoint.viewer.appfunctions.AppFunctionsSyncSnapshot
import app.linkpoint.viewer.appfunctions.PlatformAppFunctionStateBackend
import app.linkpoint.viewer.audio.AndroidHeadsetRouteDetector
import app.linkpoint.viewer.audio.AndroidSpokenReadoutTtsEngine
import app.linkpoint.viewer.audio.AppAudioFocusCoordinator
import app.linkpoint.viewer.audio.AudioSettings
import app.linkpoint.viewer.audio.CommuteBriefingController
import app.linkpoint.viewer.audio.CommuteBriefingStrings
import app.linkpoint.viewer.audio.HeadTrackingHub
import app.linkpoint.viewer.audio.HeadTrackingStatus
import app.linkpoint.viewer.audio.InventorySoundPreviewController
import app.linkpoint.viewer.audio.LocalUiSounds
import app.linkpoint.viewer.audio.NotificationTonePreviewController
import app.linkpoint.viewer.audio.ParcelAudioPlayer
import app.linkpoint.viewer.audio.SoundController
import app.linkpoint.viewer.audio.SoundRadarVoiceCaption
import app.linkpoint.viewer.audio.SpokenReadoutCoordinator
import app.linkpoint.viewer.audio.SpokenReadoutDialogStrings
import app.linkpoint.viewer.audio.SystemAudioPolicyGate
import app.linkpoint.viewer.audio.UiSoundCooldownBucket
import app.linkpoint.viewer.audio.UiSoundEffect
import app.linkpoint.viewer.audio.UiSoundPolicy
import app.linkpoint.viewer.chat.ChatAiModelGovernance
import app.linkpoint.viewer.chat.ChatIntelligenceController
import app.linkpoint.viewer.chat.ChatTranslationController
import app.linkpoint.viewer.chat.ChatTranslationError
import app.linkpoint.viewer.chat.MlKitChatIntelligenceEngine
import app.linkpoint.viewer.chat.MlKitChatTranslationEngine
import app.linkpoint.viewer.chat.SharedPreferencesTranslationModelLruStore
import app.linkpoint.viewer.chat.TranslationModelGovernance
import app.linkpoint.viewer.data.*
import app.linkpoint.viewer.data.ParcelVenueProfileStore
import app.linkpoint.viewer.diagnostics.AutoBugReporter
import app.linkpoint.viewer.handoff.AndroidNsdHandoffAdvertiser
import app.linkpoint.viewer.handoff.AndroidNsdHandoffDiscoverer
import app.linkpoint.viewer.handoff.HandoffPayload
import app.linkpoint.viewer.handoff.LocalHandoffCoordinator
import app.linkpoint.viewer.handoff.LocalHandoffSourceServer
import app.linkpoint.viewer.handoff.PendingHandoffSession
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.input.InputConfig
import app.linkpoint.viewer.input.WorldInputController
import app.linkpoint.viewer.land.LandWatchdogController
import app.linkpoint.viewer.layout.LayoutPackStateController
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.layout.LpLayoutPackSwitcher
import app.linkpoint.viewer.layout.LpLayoutState
import app.linkpoint.viewer.layout.LpRect
import app.linkpoint.viewer.layout.LpViewport
import app.linkpoint.viewer.locale.AppLanguages
import app.linkpoint.viewer.locale.AppLocaleController
import app.linkpoint.viewer.media.ActiveExoPlayerRegistry
import app.linkpoint.viewer.media.CastSessionCoordinator
import app.linkpoint.viewer.media.MediaPlayerFactory
import app.linkpoint.viewer.net.AndroidConnectivityObserver
import app.linkpoint.viewer.net.CellularDataSaverMode
import app.linkpoint.viewer.net.CellularDataSaverPolicy
import app.linkpoint.viewer.net.CellularDataSaverPreset
import app.linkpoint.viewer.net.MeteredSessionTrafficTracker
import app.linkpoint.viewer.net.OkHttpViewerHttp
import app.linkpoint.viewer.search.AppSearchIndexManager
import app.linkpoint.viewer.security.AndroidLoginCredentialGateway
import app.linkpoint.viewer.security.BiometricGatePolicy
import app.linkpoint.viewer.security.LoginCredentialGateway
import app.linkpoint.viewer.security.PendingCredentialSave
import app.linkpoint.viewer.theme.CustomTheme
import app.linkpoint.viewer.theme.CustomThemeJsonCodec
import app.linkpoint.viewer.theme.DeviceHardwareTier
import app.linkpoint.viewer.theme.ThemeValidationResult
import app.linkpoint.viewer.theme.UiEffectsPolicy
import app.linkpoint.viewer.theme.UiEffectsState
import app.linkpoint.viewer.tiles.requestQuickSettingsTilesRefresh
import app.linkpoint.viewer.ui.AppearanceBomPreviewCoordinator
import app.linkpoint.viewer.ui.AppearanceDraftController
import app.linkpoint.viewer.ui.BuildStudioTab
import app.linkpoint.viewer.ui.BulkUploadSpooler
import app.linkpoint.viewer.ui.InventoryActionLogic
import app.linkpoint.viewer.ui.InventoryClipboardItem
import app.linkpoint.viewer.ui.InventoryMultiPaneCoordinator
import app.linkpoint.viewer.ui.InventoryNavigationController
import app.linkpoint.viewer.ui.InventoryNavigationHistoryState
import app.linkpoint.viewer.ui.InventoryUndoCommand
import app.linkpoint.viewer.ui.InventoryUndoCoordinator
import app.linkpoint.viewer.ui.LinkManagerLaunchRequest
import app.linkpoint.viewer.ui.LinkManagerTab
import app.linkpoint.viewer.ui.LocalChatRange
import app.linkpoint.viewer.ui.OfflineColladaExportHelper
import app.linkpoint.viewer.ui.PaymentTarget
import app.linkpoint.viewer.ui.PlacesTab
import app.linkpoint.viewer.ui.ScriptEditorDraftStore
import app.linkpoint.viewer.ui.SoftKeyHost
import app.linkpoint.viewer.ui.UiText
import app.linkpoint.viewer.ui.VoiceActionCoordinator
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.WorldHapticEngine
import app.linkpoint.viewer.update.UpdateController
import app.linkpoint.viewer.update.UpdateNotifications
import app.linkpoint.viewer.voice.AndroidWebRtcVoiceEngine
import app.linkpoint.viewer.voice.HardwarePttBinding
import app.linkpoint.viewer.voice.HardwarePttKeyRouter
import app.linkpoint.viewer.voice.IncomingCallRingtoneController
import app.linkpoint.viewer.voice.VoiceAudioRoutingState
import app.linkpoint.viewer.voice.VoiceCallNotifications
import app.linkpoint.viewer.voice.VoiceLiveCaptionController
import app.linkpoint.viewer.voice.VoiceTelecomCoordinator
import app.linkpoint.viewer.voice.createVoiceLiveCaptionController
import app.linkpoint.viewer.wear.WearCompanionPrivacyPolicy
import app.linkpoint.viewer.wear.WearPresencePublisher
import app.linkpoint.viewer.world.ActiveRenderEngineRegistry
import app.linkpoint.viewer.world.AntiAliasingMode
import app.linkpoint.viewer.world.CapturedSnapshot
import app.linkpoint.viewer.world.DeviceCapabilityProbe
import app.linkpoint.viewer.world.DevicePowerDisplayMonitor
import app.linkpoint.viewer.world.ExternalPresentationPolicy
import app.linkpoint.viewer.world.ExternalPresentationState
import app.linkpoint.viewer.world.FilamentBackendApi
import app.linkpoint.viewer.world.FilamentGraphicsApi
import app.linkpoint.viewer.world.FrameRateCap
import app.linkpoint.viewer.world.GraphicsPreset
import app.linkpoint.viewer.world.GraphicsQualitySnapshot
import app.linkpoint.viewer.world.HudTapMacro
import app.linkpoint.viewer.world.MobileMaterialCompiler
import app.linkpoint.viewer.world.MultiHudPersistenceController
import app.linkpoint.viewer.world.MultiHudState
import app.linkpoint.viewer.world.RenderBackendProbe
import app.linkpoint.viewer.world.RenderBackendStatus
import app.linkpoint.viewer.world.RenderEngineBackend
import app.linkpoint.viewer.world.RenderMemoryTrimmable
import app.linkpoint.viewer.world.SnapshotCapture
import app.linkpoint.viewer.world.SsaoQuality
import app.linkpoint.viewer.world.VSyncMode
import app.linkpoint.viewer.world.VideoAudioPcmTapProvider
import app.linkpoint.viewer.world.ViewportVideoRecorder
import app.linkpoint.viewer.world.VulkanAutoFallbackLatchCategory
import app.linkpoint.viewer.world.WorldRenderEngine
import app.linkpoint.viewer.world.WorldStats
import app.linkpoint.viewer.world.shared.SharedRenderResourcePool
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import okhttp3.ConnectionPool
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit

const val LOCAL_GRID_START_TIMEOUT_MS = 10_000L
const val LOCAL_GRID_BACKGROUND_START_MESSAGE =
    "Local Region cannot start while Linkpoint is in the background. Return to the app to resume."

/**
 * Application-scoped owner of the live session, so a rotation or a backgrounded activity does not
 * drop the connection. A foreground service keeps the process alive while logged in.
 */
class ViewerHost(
    val app: Application,
    val prefs: Prefs = Prefs(app),
    val bugReporter: AutoBugReporter = AutoBugReporter(app, prefs),
    private val httpOverride: Http? = null,
    initialEndpointPolicy: EndpointPolicy = EndpointPolicy.PUBLIC_ONLY,
    scopeDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val renderBackendProbeDispatcher: CoroutineDispatcher = Dispatchers.Default,
    credentialGatewayOverride: LoginCredentialGateway? = null,
    networkMonitorOverride: NetworkMonitor? = null,
    @Volatile
    var notificationIoDispatcher: CoroutineDispatcher = Dispatchers.IO,
    internal val persistenceIoDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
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

        private const val CHANNEL_REGISTRATION_QUEUE_KEY = "__channel_registration__"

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

    internal val appSearchSyncController by lazy { ViewerHostAppSearchSyncController(this) }
    private val auroraWeatherController by lazy { ViewerHostAuroraWeatherController(this) }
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
    val scope = CoroutineScope(SupervisorJob() + scopeDispatcher + bugReporter.coroutineExceptionHandler)
    val _deviceHardwareProfile = MutableStateFlow(
        ViewerHostBridge.deviceHardwareProfile(app) ?: DeviceCapabilityProbe.probeHardwareProfile(app),
    )

    /** Startup hardware profile (updated asynchronously with cached `GL_RENDERER` off the main thread). */
    val deviceHardwareProfile: StateFlow<DeviceHardwareProfile> = _deviceHardwareProfile.asStateFlow()

    val _deviceTier = MutableStateFlow(prefs.deviceTierDefaults.tier)

    /** Canonical runtime hardware tier observed by Graphics Settings and renderer policies. */
    val deviceTierState: StateFlow<DeviceTier> = _deviceTier.asStateFlow()

    val deviceTier: DeviceTier
        get() = _deviceTier.value
    val recommendedGraphicsPreset: GraphicsPreset
        get() = GraphicsPreset.byKey(DeviceTierDefaults.forTier(_deviceTier.value).recommendedGraphicsPresetKey)

    @Volatile
    var renderBackendProbeJob: kotlinx.coroutines.Job? = null
        internal set

    /**
     * Failure thrown by the async render-backend probe / tier reclassification, if any.
     * The probe runs under a [SupervisorJob], so without this record a mid-propagation
     * failure would leave later StateFlows stale with no observable cause.
     */
    @Volatile
    var renderBackendProbeFailure: Throwable? = null
        private set

    /**
     * Connectivity state owner. Production uses a [BasicNetworkMonitor] driven by
     * [AndroidConnectivityObserver]; when [networkMonitorOverride] is supplied (tests)
     * the Android observer is not created at all, so online/offline transitions are
     * solely owner-driven and cannot be flipped by the platform connectivity
     * callbacks (e.g. Robolectric, which has no validated network).
     */
    val networkMonitor: NetworkMonitor = networkMonitorOverride ?: BasicNetworkMonitor()
    internal val connectivityObserver: AndroidConnectivityObserver? =
        if (networkMonitorOverride == null) AndroidConnectivityObserver(app, networkMonitor) else null
    val bluetoothAudioMonitor: BluetoothAudioMonitor = BluetoothAudioMonitor(app)
    val carModeMonitor: CarModeMonitor = CarModeMonitor(app)
    val errorRecoveryManager = ErrorRecoveryManager(networkMonitor, scope)

    /** Reactive metered-network state populated by [AndroidConnectivityObserver]. */
    val isMeteredNetwork: StateFlow<Boolean> = networkMonitor.isMetered

    /** User-selected Cellular Data Saver activation policy (`OFF`, `AUTO_ON_METERED`, `ALWAYS_ON`). */
    val cellularDataSaverMode = MutableStateFlow(CellularDataSaverMode.byKey(prefs.cellularDataSaverModeKey))

    /** User-selected Cellular Data Saver texture cap preset (`BALANCED` = 512 px, `STRICT` = 256 px). */
    val cellularDataSaverPreset = MutableStateFlow(CellularDataSaverPreset.byKey(prefs.cellularDataSaverPresetKey))

    /** Optional per-session metered MB budget warning threshold (`0` disables budget warnings). */
    val cellularDataBudgetMb = MutableStateFlow(prefs.cellularDataBudgetMb)

    private val _cellularDataSaverActive = MutableStateFlow(
        CellularDataSaverPolicy.isActive(
            mode = cellularDataSaverMode.value,
            isMeteredNetwork = networkMonitor.isMetered.value,
        ),
    )

    /** True while Cellular Data Saver throttling is actively engaged (either auto-metered or always-on). */
    val cellularDataSaverActive: StateFlow<Boolean> = _cellularDataSaverActive.asStateFlow()

    val meteredTrafficTracker = MeteredSessionTrafficTracker()

    /** Cumulative bytes transferred by this app UID while on a metered network during this session. */
    val meteredSessionBytes: StateFlow<Long> = meteredTrafficTracker.meteredSessionBytes

    internal val _cellularBudgetWarningActive = MutableStateFlow(false)

    /** True when [meteredSessionBytes] meets or exceeds the configured [cellularDataBudgetMb] limit. */
    val cellularBudgetWarningActive: StateFlow<Boolean> = _cellularBudgetWarningActive.asStateFlow()

    /** Session-scoped, in-memory FIFO outbox for text chat and IMs composed while reconnecting. */
    val outboundChatQueue = OutboundChatQueue()

    internal val updatesDelegate = lazy {
        UpdateController(
            app = app,
            prefs = prefs,
            scope = scope,
            appInForeground = appInForeground,
            doNotDisturb = session.doNotDisturb,
            notifyAppUpdates = notifyAppUpdates,
            freeSpaceProvider = ::queryFreeDiskBytesFor,
            reclaimSpace = { bytesToFree -> caches.reclaimBytes(bytesToFree).bytesFreed },
            minFreeDiskBytesProvider = {
                prefs.cacheMinFreeDiskMb.toLong().coerceAtLeast(0L) * AssetCacheManager.BYTES_PER_MIB
            },
        )
    }

    /** GitHub-release self-updater: launch popup + the Settings manual check. */
    val updates: UpdateController by updatesDelegate
    internal val activeEndpointPolicy = java.util.concurrent.atomic.AtomicReference(initialEndpointPolicy)
    private val endpointPolicy = EndpointPolicy.dynamic { activeEndpointPolicy.get() }

    /**
     * Bounded shared [ConnectionPool] reused across the three traffic-class [OkHttpViewerHttp]
     * dispatchers so single-host grids share keep-alive/HTTP2 sockets without multiplying idle
     * sockets or background cleanup threads.
     */
    val sharedHttpConnectionPool: ConnectionPool? = if (httpOverride != null) {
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

    internal val _proxyConfig = MutableStateFlow(prefs.loadProxyConfig())
    val proxyConfig: StateFlow<ProxyConfig> = _proxyConfig.asStateFlow()

    private val proxyTransportRebindCoordinator by lazy { createProxyTransportRebindCoordinator(this) }

    internal fun commitProxyConfig(config: ProxyConfig): Pair<ProxyConfig, ProxyConfig> {
        val previous = _proxyConfig.value
        val saved = prefs.saveProxyConfig(config)
        _proxyConfig.value = saved
        evictAllHttpIdleConnections()
        return previous to saved
    }

    fun updateProxyConfig(config: ProxyConfig): ProxyConfig = proxyTransportRebindCoordinator.updateProxyConfig(config)

    suspend fun applyProxyConfig(config: ProxyConfig): ProxyApplyResult = proxyTransportRebindCoordinator.applyProxyConfig(config)

    suspend fun testProxyConfig(config: ProxyConfig): ProxyTestResult = withContext(Dispatchers.IO) {
        ProxyReachabilityTester.testProxy(config)
    }

    /** Dedicated HTTP client for simulator capability RPCs, login, and legacy materials. */
    val capabilityHttp: Http = httpOverride ?: OkHttpViewerHttp(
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
        proxyConfigProvider = { _proxyConfig.value },
    )

    /** Dedicated HTTP client for `EventQueueGet` 45s long-polls so they never occupy capability slots. */
    val eventQueueHttp: Http = httpOverride ?: OkHttpViewerHttp(
        endpointPolicy = endpointPolicy,
        maxRequestsPerHost = EVENT_QUEUE_HTTP_MAX_REQUESTS_PER_HOST,
        maxRequests = EVENT_QUEUE_HTTP_MAX_REQUESTS,
        connectionPool = sharedHttpConnectionPool,
        proxyConfigProvider = { _proxyConfig.value },
    )

    /** Dedicated HTTP client for CDN asset streaming (textures, meshes, sculpts, materials, anims, sounds, tiles). */
    val assetHttp: Http = httpOverride ?: OkHttpViewerHttp(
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
        proxyConfigProvider = { _proxyConfig.value },
    )

    private val activeHttpClients: List<Http> = buildList {
        for (client in listOf(capabilityHttp, eventQueueHttp, assetHttp)) {
            if (none { it === client }) {
                val _ = add(client)
            }
        }
    }

    fun evictAllHttpIdleConnections() {
        for (client in activeHttpClients) {
            client.evictIdleConnections()
        }
    }

    fun endpointPolicyForGrid(grid: Grid): EndpointPolicy {
        // Per-grid transport policy: cleartext caps / unverified TLS come only
        // from this grid's explicit opt-ins (Grid.allowCleartextCaps /
        // allowInsecureTls; always false for Agni/Aditi). A custom grid the
        // user opted into cleartext may also live on loopback/LAN addresses
        // (typical self-hosted OpenSim), so local endpoints are allowed for
        // that grid only.
        val allowsLocal = grid.key == Grid.LOCAL.key ||
            (grid.isCustom && grid.allowCleartextCaps) ||
            (
                grid.isCustom &&
                    EndpointPolicy.isExplicitLocalUrl(grid.loginUrl) &&
                    runCatching { EndpointPolicy.requireHttpsOrLoopback(grid.loginUrl) }.isSuccess
                )
        return EndpointPolicy.forGrid(
            allowsLocal = allowsLocal,
            allowCleartextCaps = grid.allowCleartextCaps,
            allowInsecureTls = grid.allowInsecureTls,
            tlsFingerprintSha256 = if (grid.isCustom) {
                EndpointPolicy.normalizeTlsFingerprint(grid.tlsFingerprintSha256)
            } else {
                null
            },
        )
    }
    val hasExternalCacheDir: Boolean get() = app.externalCacheDir != null
    internal fun resolveCacheRootPath(external: Boolean): File {
        val base = if (external) (app.externalCacheDir ?: app.cacheDir) else app.cacheDir
        return File(base, "linkpoint_cache")
    }
    private fun resolveCacheRoot(external: Boolean): File = resolveCacheRootPath(external).apply { mkdirs() }

    internal val initialGrid: Grid = Grid.byKey(prefs.gridKey, prefs.loadCustomGrids())
    private val initialGridCacheKey: String = GridCacheKey.fromGrid(initialGrid).also {
        prefs.activeGridCacheKey = it
    }

    private var streamingCacheRef: StreamingCacheController? = null
    private var soundControllerRef: SoundController? = null

    @Volatile
    private var assetBlacklistStoreRef: AssetBlacklistStore? = null

    @Volatile
    private var griefPanicShieldControllerRef: GriefPanicShieldController? = null
    private var parcelAudioRef: ParcelAudioPlayer? = null
    internal val hapticsController = ViewerHostHapticsController(
        app = app,
        prefs = prefs,
        sessionProvider = { session },
        worldInputProvider = { worldInput },
        displayPowerMonitorProvider = { displayPowerMonitor },
        batterySaverEnabledProvider = { batterySaverEnabled.value },
        appInForegroundProvider = { appInForeground.value },
    )
    internal val danceDeckController = ViewerHostDanceDeckController(
        sessionProvider = { session },
        hapticsController = hapticsController,
        selfDisplayNameProvider = {
            val selfId = session.selfId
            selfId?.let { session.knownNames.value[it] }?.takeIf { it.isNotBlank() }
                ?: session.selfName?.takeIf { it.isNotBlank() }
                ?: "You"
        },
    )
    private var backgroundCacheRef: BackgroundAssetCacheEngine? = null
    private var webViewStorageRef: GridWebViewStorageManager? = null
    var chatTranslationControllerRef: ChatTranslationController? = null
    private var chatLogStoreRef: ChatLogStore? = null
    private var outfitLookbookStoreRef: OutfitLookbookStore? = null
    private var notecardDraftStoreRef: NotecardDraftStore? = null
    private var trackJournalStoreRef: TrackJournalStore? = null

    @Volatile
    private var snapshotJournalStoreRef: SnapshotJournalStore? = null

    @Volatile
    private var lindenLedgerStoreRef: LindenLedgerStore? = null

    @Volatile
    private var offlineOutboxStoreRef: OfflineOutboxStore? = null

    @Volatile
    private var hopItineraryStoreRef: HopItineraryStore? = null

    @Volatile
    private var rentLeaseStoreRef: RentLeaseStore? = null

    @Volatile
    private var studioLocalAssetStoreRef: StudioLocalAssetStore? = null

    @Volatile
    private var studioBuildSyncManifestStoreRef: FileStudioBuildSyncManifestStore? = null

    @Volatile
    private var offlineInventorySnapshotStoreRef: OfflineInventorySnapshotStore? = null

    @Volatile
    private var groupNoticeDigestCacheStoreRef: GroupNoticeDigestCacheStore? = null

    @Volatile
    private var uiSoundsRef: LocalUiSounds? = null

    @Volatile
    private var spatialPinStoreRef: SpatialPinStore? = null

    @Volatile
    private var performanceDeckStoreRef: PerformanceDeckStore? = null

    @Volatile
    private var gestureSoundboardStoreRef: GestureSoundboardStore? = null

    @Volatile
    private var scriptDialogShortcutsStoreRef: ScriptDialogShortcutsStore? = null

    private fun queryFreeDiskBytesFor(dir: File): Long {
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

    private val effectiveInitialExternal: Boolean = prefs.cacheLocationExternal && hasExternalCacheDir

    val caches: AssetCacheManager = AssetCacheManager(
        initialRootDir = resolveCacheRoot(effectiveInitialExternal),
        initialTotalLimitBytes = prefs.cacheTotalLimitMb.toLong() * AssetCacheManager.BYTES_PER_MIB,
        initialPolicy = DiskSpacePolicy(
            minFreeDiskBytes = prefs.cacheMinFreeDiskMb.toLong() * AssetCacheManager.BYTES_PER_MIB,
            autoPurgeEnabled = prefs.cacheAutoPurgeEnabled,
        ),
        externalBytesProvider = { bucket ->
            when (bucket) {
                CacheBucket.STREAMING -> streamingCacheRef?.streamingBytesUsed() ?: 0L
                CacheBucket.DOWNLOADS -> streamingCacheRef?.downloadsExtraBytesUsed() ?: 0L
                CacheBucket.SOUNDS -> soundControllerRef?.stagedBytesUsed() ?: 0L
                else -> 0L
            }
        },
        externalClearer = { bucket ->
            when (bucket) {
                CacheBucket.STREAMING -> streamingCacheRef?.clearStreamingCache()
                CacheBucket.DOWNLOADS -> streamingCacheRef?.clearDownloadsExtraCache()
                CacheBucket.SOUNDS -> soundControllerRef?.clearStagedSounds()
                else -> Unit
            }
        },
        externalReclaimer = { bucket, bytesToFree ->
            if (bytesToFree <= 0L) {
                PurgeResult()
            } else {
                when (bucket) {
                    CacheBucket.DOWNLOADS -> streamingCacheRef?.reclaimDownloadsExtraBytes(bytesToFree) ?: PurgeResult()
                    CacheBucket.SOUNDS -> soundControllerRef?.reclaimStagedBytes(bytesToFree) ?: PurgeResult()
                    CacheBucket.STREAMING -> streamingCacheRef?.reclaimStreamingBytes(bytesToFree) ?: PurgeResult()
                    else -> PurgeResult()
                }
            }
        },
        externalAgePurger = { bucket, cutoff ->
            if (cutoff <= 0L) {
                PurgeResult()
            } else {
                when (bucket) {
                    CacheBucket.DOWNLOADS -> streamingCacheRef?.purgeDownloadsExtraOlderThan(cutoff) ?: PurgeResult()
                    CacheBucket.SOUNDS -> soundControllerRef?.purgeStagedOlderThan(cutoff) ?: PurgeResult()
                    CacheBucket.STREAMING -> streamingCacheRef?.purgeStreamingOlderThan(cutoff) ?: PurgeResult()
                    else -> PurgeResult()
                }
            }
        },
        freeSpaceProvider = ::queryFreeDiskBytesFor,
        initialGridKey = initialGridCacheKey,
        initialBucketEnabled = CacheBucket.entries.associateWith { prefs.isCacheBucketEnabled(it) },
        eagerScan = false,
        externalStorageContributors = listOf(
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_COLLADA_EXPORT_STAGE,
                purgePriority = -7,
                bytesUsedProvider = {
                    OfflineColladaExportHelper.stagedBytesUsed(app.cacheDir)
                },
                reclaimer = { bytesToFree ->
                    OfflineColladaExportHelper.reclaimStaleBytes(
                        cacheDir = app.cacheDir,
                        bytesToFree = bytesToFree,
                        keepFilePath = activeColladaStagedExportPath,
                    )
                },
                clearLifecycle = ExternalStorageClearLifecycle.CLEARED_ON_ALL_GRIDS_CLEAR,
            ),
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_VIDEO_CLIP_TEMP,
                purgePriority = -6,
                bytesUsedProvider = {
                    ViewportVideoRecorder.orphanClipBytesUsed(app.cacheDir)
                },
                reclaimer = { bytesToFree ->
                    ViewportVideoRecorder.reclaimOrphanClipBytes(
                        cacheDir = app.cacheDir,
                        bytesToFree = bytesToFree,
                    )
                },
                clearLifecycle = ExternalStorageClearLifecycle.CLEARED_ON_ALL_GRIDS_CLEAR,
            ),
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_INBOUND_SHARES,
                purgePriority = -5,
                bytesUsedProvider = {
                    InboundShareStager.stagedBytesUsed(app.cacheDir)
                },
                reclaimer = { bytesToFree ->
                    val activeUpload = pendingInboundUpload.value
                    val activeStagedPath = (activeUpload as? PendingInboundUpload.StagedImage)?.filePath
                    val activeBatchDir = (activeUpload as? PendingInboundUpload.StagedImageBatch)?.batchDirPath
                    InboundShareStager.reclaimStaleBytes(
                        cacheDir = app.cacheDir,
                        bytesToFree = bytesToFree,
                        keepFilePath = activeStagedPath,
                        keepDirPath = activeBatchDir,
                    )
                },
                clearLifecycle = ExternalStorageClearLifecycle.CLEARED_ON_ALL_GRIDS_CLEAR,
            ),
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_BULK_UPLOAD_SPOOL,
                purgePriority = -4,
                bytesUsedProvider = {
                    BulkUploadSpooler.spooledBytesUsed(app.cacheDir)
                },
                reclaimer = { bytesToFree ->
                    BulkUploadSpooler.reclaimStaleBytes(
                        cacheDir = app.cacheDir,
                        bytesToFree = bytesToFree,
                        keepDirPath = activeBulkUploadSpoolDirPath,
                    )
                },
                clearLifecycle = ExternalStorageClearLifecycle.CLEARED_ON_ALL_GRIDS_CLEAR,
            ),
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_UPDATE_APKS,
                purgePriority = -3,
                bytesUsedProvider = {
                    UpdateController.cachedUpdateBytes(File(app.cacheDir, "updates"))
                },
                reclaimer = { bytesToFree ->
                    if (updatesDelegate.isInitialized()) {
                        updates.reclaimUpdateApks(bytesToFree)
                    } else {
                        UpdateController.reclaimUpdateApks(
                            updatesDir = File(app.cacheDir, "updates"),
                            bytesToFree = bytesToFree,
                        )
                    }
                },
                clearLifecycle = ExternalStorageClearLifecycle.CLEARED_ON_ALL_GRIDS_CLEAR,
            ),
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_SHARED_EXPORTS,
                purgePriority = -2,
                bytesUsedProvider = {
                    AutoBugReporter.sharedExportsBytesUsed(File(app.cacheDir, "shared"))
                },
                reclaimer = { bytesToFree ->
                    AutoBugReporter.reclaimSharedExports(
                        sharedDir = File(app.cacheDir, "shared"),
                        bytesToFree = bytesToFree,
                        bypassGraceWindow = false,
                    )
                },
                clearLifecycle = ExternalStorageClearLifecycle.CLEARED_ON_ALL_GRIDS_CLEAR,
            ),
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_UI_SOUNDS,
                purgePriority = -1,
                bytesUsedProvider = {
                    uiSoundsRef?.cachedWavBytesUsed()
                        ?: AutoBugReporter.sharedExportsBytesUsed(File(app.cacheDir, "ui_sounds"))
                },
                reclaimer = { bytesToFree ->
                    uiSoundsRef?.reclaimCachedWavs(bytesToFree) ?: PurgeResult()
                },
                clearLifecycle = ExternalStorageClearLifecycle.CLEARED_ON_ALL_GRIDS_CLEAR,
            ),
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_WEBVIEW_PROFILES,
                purgePriority = 0,
                snapshotProvider = {
                    val snapshot = webViewStorageRef?.cachedStorageSnapshot()
                    if (snapshot == null) {
                        ExternalStorageSnapshot()
                    } else {
                        ExternalStorageSnapshot(
                            sharedBytes = snapshot.sharedBytes,
                            perGridBytes = snapshot.perGridBytes,
                            sharedReclaimableBytes = 0L,
                        )
                    }
                },
                reclaimer = { bytesToFree ->
                    webViewStorageRef?.reclaimInactiveProfiles(bytesToFree) ?: PurgeResult()
                },
                clearLifecycle = ExternalStorageClearLifecycle.CLEARED_ON_GRID_CLEAR,
            ),
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_TRANSLATION_MODELS,
                purgePriority = 1,
                snapshotProvider = {
                    chatTranslationControllerRef?.externalStorageSnapshot()
                        ?: ExternalStorageSnapshot(sharedReclaimableBytes = 0L)
                },
                reclaimer = { bytesToFree ->
                    chatTranslationControllerRef?.reclaimUnusedLanguagePacksBlocking(bytesToFree) ?: PurgeResult()
                },
                clearLifecycle = ExternalStorageClearLifecycle.CLEARED_ON_ALL_GRIDS_CLEAR,
            ),
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_FILAMAT_CACHE,
                purgePriority = 2,
                bytesUsedProvider = { MobileMaterialCompiler.cacheSizeBytes(app) },
                reclaimer = { bytesToFree ->
                    MobileMaterialCompiler.reclaimCacheBytes(app, bytesToFree)
                },
                clearLifecycle = ExternalStorageClearLifecycle.PRESERVED_ON_MANUAL_CLEAR,
            ),
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_OUTFIT_LOOKBOOK,
                purgePriority = 3,
                perGridBytesProvider = { outfitLookbookStoreRef?.perGridBytesOnDisk() ?: emptyMap() },
                reclaimer = { bytesToFree ->
                    outfitLookbookStoreRef?.reclaimBytes(bytesToFree) ?: PurgeResult()
                },
                clearLifecycle = ExternalStorageClearLifecycle.CLEARED_ON_GRID_CLEAR,
            ),
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_SNAPSHOT_JOURNAL_THUMBNAILS,
                purgePriority = 4,
                perGridBytesProvider = { snapshotJournalStoreRef?.perGridThumbnailBytesOnDisk() ?: emptyMap() },
                reclaimer = { bytesToFree ->
                    snapshotJournalStoreRef?.reclaimBytes(bytesToFree) ?: PurgeResult()
                },
                clearLifecycle = ExternalStorageClearLifecycle.CLEARED_ON_GRID_CLEAR,
            ),
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_APPSEARCH_INDEX,
                purgePriority = 5,
                bytesUsedProvider = { AppSearchIndexManager.legacyLocalStorageBytes(app) },
                reclaimer = { bytesToFree ->
                    AppSearchIndexManager.reclaimLegacyLocalStorageBytes(app, bytesToFree)
                },
                clearLifecycle = ExternalStorageClearLifecycle.PRESERVED_ON_MANUAL_CLEAR,
            ),
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_BUG_REPORTS,
                purgePriority = 6,
                bytesUsedProvider = { bugReporter.totalReportsDirBytes() },
                reclaimer = bugReporter::reclaimBytes,
                clearLifecycle = ExternalStorageClearLifecycle.PRESERVED_ON_MANUAL_CLEAR,
            ),
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_CHAT_LOGS,
                purgePriority = 7,
                bytesUsedProvider = { chatLogStoreRef?.sharedLegacyBytesOnDisk() ?: 0L },
                perGridBytesProvider = { chatLogStoreRef?.perGridBytesOnDisk() ?: emptyMap() },
                reclaimer = { bytesToFree ->
                    chatLogStoreRef?.reclaimBytes(bytesToFree) ?: PurgeResult()
                },
                clearLifecycle = ExternalStorageClearLifecycle.PRESERVED_ON_MANUAL_CLEAR,
            ),
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_NOTECARD_DRAFTS,
                purgePriority = 8,
                bytesUsedProvider = { notecardDraftStoreRef?.sharedLegacyBytesOnDisk() ?: 0L },
                perGridBytesProvider = { notecardDraftStoreRef?.perGridBytesOnDisk() ?: emptyMap() },
                reclaimer = { bytesToFree ->
                    notecardDraftStoreRef?.reclaimBytes(bytesToFree) ?: PurgeResult()
                },
                clearLifecycle = ExternalStorageClearLifecycle.PRESERVED_ON_MANUAL_CLEAR,
            ),
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_SNAPSHOT_JOURNAL_INDEX,
                purgePriority = 9,
                perGridBytesProvider = { snapshotJournalStoreRef?.perGridIndexBytesOnDisk() ?: emptyMap() },
                clearLifecycle = ExternalStorageClearLifecycle.PRESERVED_ON_MANUAL_CLEAR,
            ),
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_LINDEN_LEDGER,
                purgePriority = 10,
                bytesUsedProvider = { lindenLedgerStoreRef?.sharedLegacyBytesOnDisk() ?: 0L },
                perGridBytesProvider = { lindenLedgerStoreRef?.perGridBytesOnDisk() ?: emptyMap() },
                reclaimer = { bytesToFree ->
                    lindenLedgerStoreRef?.reclaimBytes(bytesToFree) ?: PurgeResult()
                },
                clearLifecycle = ExternalStorageClearLifecycle.PRESERVED_ON_MANUAL_CLEAR,
            ),
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_OFFLINE_OUTBOX,
                purgePriority = 11,
                perGridBytesProvider = { offlineOutboxStoreRef?.perGridBytesOnDisk() ?: emptyMap() },
                reclaimer = { bytesToFree ->
                    offlineOutboxStoreRef?.reclaimBytes(bytesToFree) ?: PurgeResult()
                },
                clearLifecycle = ExternalStorageClearLifecycle.PRESERVED_ON_MANUAL_CLEAR,
            ),
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_TRACK_JOURNAL,
                purgePriority = 12,
                perGridBytesProvider = { trackJournalStoreRef?.perGridBytesOnDisk() ?: emptyMap() },
                reclaimer = { bytesToFree ->
                    trackJournalStoreRef?.reclaimBytes(
                        bytesToFree = bytesToFree,
                        onAccountReclaimed = { reclaimedScope ->
                            parcelAudioRef?.clearInMemoryTrackJournalIfAccountMatches(reclaimedScope)
                        },
                    ) ?: PurgeResult()
                },
                clearLifecycle = ExternalStorageClearLifecycle.CLEARED_ON_GRID_CLEAR,
            ),
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_INVENTORY_SNAPSHOTS,
                purgePriority = 13,
                bytesUsedProvider = { offlineInventorySnapshotStoreRef?.sharedLegacyBytesOnDisk() ?: 0L },
                perGridBytesProvider = { offlineInventorySnapshotStoreRef?.perGridBytesOnDisk() ?: emptyMap() },
                reclaimer = { bytesToFree ->
                    offlineInventorySnapshotStoreRef?.reclaimBytes(bytesToFree) ?: PurgeResult()
                },
                clearLifecycle = ExternalStorageClearLifecycle.CLEARED_ON_GRID_CLEAR,
            ),
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_GROUP_NOTICE_DIGEST,
                purgePriority = 18,
                bytesUsedProvider = { groupNoticeDigestCacheStoreRef?.sharedLegacyBytesOnDisk() ?: 0L },
                perGridBytesProvider = { groupNoticeDigestCacheStoreRef?.perGridBytesOnDisk() ?: emptyMap() },
                reclaimer = { bytesToFree ->
                    groupNoticeDigestCacheStoreRef?.reclaimBytes(bytesToFree) ?: PurgeResult()
                },
                clearLifecycle = ExternalStorageClearLifecycle.CLEARED_ON_GRID_CLEAR,
            ),
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_HOP_ITINERARIES,
                purgePriority = 16,
                bytesUsedProvider = { hopItineraryStoreRef?.sharedLegacyBytesOnDisk() ?: 0L },
                perGridBytesProvider = { hopItineraryStoreRef?.perGridBytesOnDisk() ?: emptyMap() },
                clearLifecycle = ExternalStorageClearLifecycle.PRESERVED_ON_MANUAL_CLEAR,
            ),
            LocalGridRuntime.studioProjectStorageContributor(app.filesDir) { prefs.deviceTierDefaults },
            ViewerHostBridge.offlineBuildStudioStorageContributor(app.filesDir) { prefs.deviceTierDefaults },
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_RENT_LEASES,
                purgePriority = 14,
                bytesUsedProvider = { rentLeaseStoreRef?.sharedLegacyBytesOnDisk() ?: 0L },
                perGridBytesProvider = { rentLeaseStoreRef?.perGridBytesOnDisk() ?: emptyMap() },
                clearLifecycle = ExternalStorageClearLifecycle.PRESERVED_ON_MANUAL_CLEAR,
            ),
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_STUDIO_LOCAL_TEXTURES,
                purgePriority = 15,
                bytesUsedProvider = { studioLocalAssetStoreRef?.totalBytesOnDisk() ?: 0L },
                reclaimer = { bytesToFree ->
                    studioLocalAssetStoreRef?.reclaimOrphanTempBytes(bytesToFree) ?: PurgeResult()
                },
                clearLifecycle = ExternalStorageClearLifecycle.PRESERVED_ON_MANUAL_CLEAR,
            ),
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_STUDIO_BUILD_SYNC,
                purgePriority = 17,
                bytesUsedProvider = { studioBuildSyncManifestStoreRef?.sharedLegacyBytesOnDisk() ?: 0L },
                perGridBytesProvider = { studioBuildSyncManifestStoreRef?.perGridBytesOnDisk() ?: emptyMap() },
                reclaimer = { bytesToFree ->
                    studioBuildSyncManifestStoreRef?.reclaimBytes(bytesToFree) ?: PurgeResult()
                },
                clearLifecycle = ExternalStorageClearLifecycle.PRESERVED_ON_MANUAL_CLEAR,
            ),
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_SPATIAL_PINS,
                purgePriority = 19,
                perGridBytesProvider = { spatialPinStoreRef?.perGridBytesOnDisk() ?: emptyMap() },
                clearLifecycle = ExternalStorageClearLifecycle.PRESERVED_ON_MANUAL_CLEAR,
            ),
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_PERFORMANCE_DECK,
                purgePriority = 20,
                perGridBytesProvider = { performanceDeckStoreRef?.perGridBytesOnDisk() ?: emptyMap() },
                clearLifecycle = ExternalStorageClearLifecycle.PRESERVED_ON_MANUAL_CLEAR,
            ),
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_GESTURE_SOUNDBOARD,
                purgePriority = 21,
                perGridBytesProvider = { gestureSoundboardStoreRef?.perGridBytesOnDisk() ?: emptyMap() },
                clearLifecycle = ExternalStorageClearLifecycle.PRESERVED_ON_MANUAL_CLEAR,
            ),
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_SCRIPT_DIALOG_SHORTCUTS,
                purgePriority = 22,
                perGridBytesProvider = { scriptDialogShortcutsStoreRef?.perGridBytesOnDisk() ?: emptyMap() },
                clearLifecycle = ExternalStorageClearLifecycle.PRESERVED_ON_MANUAL_CLEAR,
            ),
        ),
        onStreamingDirDeleted = { dir -> streamingCacheRef?.deleteStreamingDirectory(dir) },
        initialExternalLocation = effectiveInitialExternal,
    )

    /** Active per-grid cache namespace key (`<cacheRoot>/grids/<key>`). */
    val activeGridCacheKey = MutableStateFlow(caches.activeGridKey())

    private val _streamingCacheGeneration = MutableStateFlow(0L)

    /**
     * Monotonic generation incremented after every streaming [androidx.media3.datasource.cache.SimpleCache]
     * reset so mounted video overlays recreate their `ExoPlayer` against the new cache instance.
     */
    val streamingCacheGeneration: StateFlow<Long> = _streamingCacheGeneration.asStateFlow()

    /** Display label of the grid whose cache namespace is currently active. */
    val activeGridDisplayLabel = MutableStateFlow(initialGrid.label)

    /** Centralized startup and live-VRAM memory budget profile scaled to JVM heap, device RAM, and VRAM budget. */
    @Volatile
    var memoryBudgetProfile: MemoryBudgetProfile = MemoryBudgetProfile.forAndroidContext(
        context = app,
        vramBudgetMb = prefs.vramBudgetMb,
        deviceTier = deviceTier,
    )
        internal set

    val activeExoPlayerRegistry = ActiveExoPlayerRegistry()

    /** Centralized tier-aware Media3 ExoPlayer factory with bounded buffers and trim hooks. */
    val mediaPlayerFactory: MediaPlayerFactory = MediaPlayerFactory(
        deviceTierProvider = { deviceTier },
        memoryBudgetProvider = { memoryBudgetProfile },
        registry = activeExoPlayerRegistry,
    )

    /** Serializes per-grid cache switches, clears, reconfigurations, custom-grid deletions, and world-entry cache transitions. */
    internal val gridCacheMutex = Mutex()

    /**
     * Monotonic cache topology epoch incremented at the start of grid switches, cache relocations,
     * and cache clears so concurrent background sweeps abort cleanly between phases and never
     * overwrite [cacheOverview] with stale grid statistics.
     */
    val cacheTopologyEpoch = java.util.concurrent.atomic.AtomicLong(0L)
    val cacheOverviewLock = Any()

    internal fun advanceCacheTopologyEpoch(): Long = synchronized(cacheOverviewLock) {
        cacheTopologyEpoch.incrementAndGet()
    }

    fun publishCacheOverview(overview: CacheOverview) {
        synchronized(cacheOverviewLock) {
            cacheOverview.value = overview
        }
    }

    fun publishSweepCacheOverview(overview: CacheOverview, sweepEpoch: Long) {
        synchronized(cacheOverviewLock) {
            if (cacheTopologyEpoch.get() == sweepEpoch && overview.activeGridKey == caches.activeGridKey()) {
                cacheOverview.value = overview
            }
        }
    }

    /** Per-grid AndroidX WebKit profile manager isolating WebView cookies, DOM storage, and HTTP cache. */
    val webViewStorage: GridWebViewStorageManager = GridWebViewStorageManager(
        initialGridKey = initialGridCacheKey,
        maxProfiles = prefs.deviceTierDefaults.maxWebViewProfiles,
        context = app,
    ).also { webViewStorageRef = it }

    val streamingCache: StreamingCacheController = StreamingCacheController(
        context = app,
        initialRootDir = caches.rootDirectory(),
        initialStreamingLimitBytes = caches.bucketLimitBytes(CacheBucket.STREAMING),
        initialDownloadsLimitBytes = caches.bucketLimitBytes(CacheBucket.DOWNLOADS),
        initialStreamingEnabled = prefs.isCacheBucketEnabled(CacheBucket.STREAMING),
        initialDownloadsEnabled = prefs.isCacheBucketEnabled(CacheBucket.DOWNLOADS),
        initialMemoryCacheBytes = memoryBudgetProfile.coilMemoryCacheBytes,
        isMediaSessionActive = { parcelAudioRef?.state?.value?.isAnyStreamActive == true },
        isDiskPressureActive = caches::isDiskPressureActive,
        onExternalBytesWritten = { bytes -> backgroundCacheRef?.recordExternalBytesWritten(bytes) },
    ).also { streamingCacheRef = it }

    /** Cached HTTP GET client for general asset/tile/download traffic. */
    val cachingHttp: Http = CachingHttp(assetHttp, caches.downloads)

    /** Grid-aware map tile loader backed by [assetHttp] (`OkHttpViewerHttp`) and [caches]'s `map_tiles` disk cache. */
    val mapTileLoader: MapTileLoader = MapTileLoader(
        http = assetHttp,
        diskCacheProvider = caches::activeMapTileDiskCache,
        maxMemoryEntries = prefs.deviceTierDefaults.worldMapTileBitmapCacheEntries,
        maxMemoryBytes = memoryBudgetProfile.mapTileCacheBytes,
        maxTileDimensionPx = mapTileMaxDimensionPx(deviceTier),
        preferRgb565 = deviceTier == DeviceTier.CONSTRAINED,
    )
    val cacheOverview = MutableStateFlow(caches.initialOverview())
    val cacheOperationCoordinator = CacheOperationCoordinator(scope = scope)
    val cacheOperationState: StateFlow<CacheOperationState> = cacheOperationCoordinator.state

    /** Localized cache-operation status message shown in cache settings. */
    fun cacheOperationMessage(resId: Int, vararg args: Any): String = LocalizedContextProvider.wrap(app).getString(resId, *args)

    /** Quantity-aware variant of [cacheOperationMessage] for `<plurals>` cache messages. */
    fun cacheOperationQuantityMessage(resId: Int, quantity: Int, vararg args: Any): String = LocalizedContextProvider.wrap(app).resources.getQuantityString(resId, quantity, *args)

    /** Localized login-failure message shown on the login screen. */
    internal fun loginFailureMessage(resId: Int, vararg args: Any): String = LocalizedContextProvider.wrap(app).getString(resId, *args)

    /** Localized local-region start failure message. */
    internal fun localRegionStartMessage(resId: Int, vararg args: Any): String = LocalizedContextProvider.wrap(app).getString(resId, *args)

    /** Quantity-aware variant of [localRegionStartMessage] for `<plurals>` local-region messages. */
    internal fun localRegionStartQuantityMessage(resId: Int, quantity: Int, vararg args: Any): String = LocalizedContextProvider.wrap(app).resources.getQuantityString(resId, quantity, *args)

    /** Localized host-level label (notification titles, fallback names, and formatted notices). */
    fun localizedHostString(resId: Int, vararg args: Any): String = if (args.isEmpty()) LocalizedContextProvider.wrap(app).getString(resId) else LocalizedContextProvider.wrap(app).getString(resId, *args)

    /** Localized cache-bucket name for cache-operation messages. */
    internal fun cacheBucketLabel(bucket: CacheBucket): String = cacheOperationMessage(
        when (bucket) {
            CacheBucket.SOUNDS -> ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_CACHE_BUCKET_SOUNDS)
            CacheBucket.TEXTURES -> ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_CACHE_BUCKET_TEXTURES)
            CacheBucket.MESHES_ASSETS -> ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_CACHE_BUCKET_MESHES_ASSETS)
            CacheBucket.GLTF_ASSETS -> ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_CACHE_BUCKET_GLTF_ASSETS)
            CacheBucket.DOWNLOADS -> ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_CACHE_BUCKET_DOWNLOADS)
            CacheBucket.STREAMING -> ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_CACHE_BUCKET_STREAMING)
        },
    )

    val cacheTotalLimitMb = MutableStateFlow(prefs.cacheTotalLimitMb)
    val cacheAutoPurgeEnabled = MutableStateFlow(prefs.cacheAutoPurgeEnabled)
    val cacheMinFreeDiskMb = MutableStateFlow(prefs.cacheMinFreeDiskMb)

    /** Background write-behind, disk-space auto-purge, glTF caching & avatar prefetch engine. */
    val backgroundCache = BackgroundAssetCacheEngine(
        cacheManager = caches,
        scope = scope,
        maxPendingWriteBytes = memoryBudgetProfile.backgroundPendingWriteBytes,
        topologyEpochProvider = { cacheTopologyEpoch.get() },
        onOverviewChangedWithEpoch = { overview, sweepEpoch ->
            publishSweepCacheOverview(overview, sweepEpoch)
        },
    ).also { backgroundCacheRef = it }
    val backgroundCacheTelemetry = backgroundCache.telemetry
    val savedPasswordCount = MutableStateFlow(0)
    val biometricPaymentConfirmEnabled = MutableStateFlow(prefs.biometricPaymentConfirmEnabled)
    val biometricPaymentThresholdLinden = MutableStateFlow(prefs.biometricPaymentThresholdLinden)
    val biometricSavedAccountUnlockEnabled = MutableStateFlow(prefs.biometricSavedAccountUnlockEnabled)
    val systemSearchIndexingEnabled = MutableStateFlow(prefs.systemSearchIndexingEnabled)
    val autoBackupSettingsEnabled = MutableStateFlow(prefs.autoBackupSettingsEnabled)
    val gesturesEnabled = MutableStateFlow(prefs.gesturesEnabled)

    fun setAutoBackupSettingsEnabled(enabled: Boolean) {
        prefs.autoBackupSettingsEnabled = enabled
        autoBackupSettingsEnabled.value = enabled
    }

    fun setGesturesEnabled(enabled: Boolean) {
        prefs.gesturesEnabled = enabled
        gesturesEnabled.value = enabled
        if (!enabled) {
            session.cancelAllGesturePlayback()
        }
    }

    fun setBiometricPaymentConfirmEnabled(enabled: Boolean) {
        prefs.biometricPaymentConfirmEnabled = enabled
        biometricPaymentConfirmEnabled.value = enabled
    }

    fun setBiometricPaymentThresholdLinden(threshold: Int) {
        val clamped = BiometricGatePolicy.clampThreshold(threshold)
        prefs.biometricPaymentThresholdLinden = clamped
        biometricPaymentThresholdLinden.value = clamped
    }

    fun setBiometricSavedAccountUnlockEnabled(enabled: Boolean) {
        prefs.biometricSavedAccountUnlockEnabled = enabled
        biometricSavedAccountUnlockEnabled.value = enabled
    }

    fun setSystemSearchIndexingEnabled(enabled: Boolean) {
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
    internal val groupChatSilenceLock = Any()
    internal val _groupChatSilence = MutableStateFlow(
        GroupChatSilenceState(persisted = prefs.loadGroupChatMuteRules()),
    )

    /** Single reactive source of truth for per-group chat mute and timed snooze rules. */
    val groupChatSilence: StateFlow<GroupChatSilenceState> = _groupChatSilence.asStateFlow()

    /** Evaluates whether [groupId] is silenced at [nowMs], lazily pruning expired timed snoozes. */
    fun isGroupMuted(
        groupId: UUID,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean = groupSilenceRule(groupId, nowMs) != null

    /** Returns the active [GroupSilenceRule] for [groupId] at [nowMs], lazily pruning expired timed snoozes. */
    fun groupSilenceRule(
        groupId: UUID,
        nowMs: Long = System.currentTimeMillis(),
    ): GroupSilenceRule? {
        val snapshot = _groupChatSilence.value
        if (!snapshot.hasExpiredPersisted(nowMs)) {
            return snapshot.activeRuleFor(groupId, nowMs)
        }
        val pruned = synchronized(groupChatSilenceLock) {
            val current = _groupChatSilence.value
            if (!current.hasExpiredPersisted(nowMs)) {
                current
            } else {
                val next = current.pruneExpired(nowMs)
                prefs.saveGroupChatMuteRules(next.persisted, nowMs = nowMs)
                _groupChatSilence.value = next
                next
            }
        }
        return pruned.activeRuleFor(groupId, nowMs)
    }

    private var companionSessionManagerRef: CompanionSessionManager? = null

    /**
     * Shared per-account filter policy resolving live companion DND/mute state, cached per-account
     * VIP friends, and grid-scoped group mutes without leaking primary account filters.
     */
    internal val companionAlertFilterPolicy = CompanionAlertFilterPolicy(
        sessionProvider = { accountScope -> companionSessionManagerRef?.sessionFor(accountScope) },
        vipFriendIdsLoader = { accountScope ->
            val profile = companionSessionManagerRef?.profileFor(accountScope)
            if (profile != null) {
                prefs.loadVipFriendIds(prefs.canonicalAccountScope(profile.gridKey, profile.residentName))
            } else {
                emptySet()
            }
        },
        gridScopeForAccount = { accountScope ->
            companionSessionManagerRef?.profileFor(accountScope)?.gridKey?.let { prefs.resolveGridScope(it) }
        },
        primaryGridScopeProvider = { prefs.resolveGridScope(activeGridCacheKey.value) },
        primaryIsGroupMuted = { groupId, nowMs -> isGroupMuted(groupId, nowMs) },
        groupMuteRulesLoader = { gridScope, nowMs ->
            prefs.loadGroupChatMuteRules(gridScope = gridScope, nowMs = nowMs)
        },
    )

    /** Standalone, project-scoped disk-backed Local Texture store persisted across sessions. */
    val studioLocalAssetStore: StudioLocalAssetStore = ViewerHostLocalTextureController.createStudioLocalAssetStore(
        filesDir = app.filesDir,
        deviceTier = deviceTier,
        localTextureCacheBytes = memoryBudgetProfile.localTextureCacheBytes,
    ).also { studioLocalAssetStoreRef = it }

    internal val localTextureController = ViewerHostLocalTextureController(this)
    val localMeshController = ViewerHostLocalMeshController(this)

    val session = ViewerSession(
        capabilityHttp, scope,
        socks5ProxyProvider = { _proxyConfig.value.activeSocks5UdpProxy() },
        parcelMediaAutoPlayEnabled = { prefs.mediaAutoPlayEnable },
        tentativeAutoPlay = { prefs.mediaTentativeAutoPlay },
        mirrorScriptDebugToLocalChat = { prefs.scriptDebugMirrorToLocalChat },
        mirrorObjectChatToLocalChat = { prefs.scriptDebugMirrorObjectChat },
        gesturesEnabled = { prefs.gesturesEnabled },
        defaultCreationPermissions = { defaultCreationPermissions.value },
        muteCacheStore = prefs.muteCacheStore,
        notificationStore = prefs.notificationStore,
        assetDiskCache = caches.meshesAssets,
        textureDiskCache = caches.textures,
        networkMonitor = networkMonitor,
        errorRecoveryManager = errorRecoveryManager,
        monotonicClock = SystemClock::elapsedRealtime,
        isGroupMuted = { isGroupMuted(it) },
        endpointPolicy = endpointPolicy,
        initialDisplayNameFormat = prefs.displayNameFormat,
        deviceTier = deviceTier,
        maxChatEntries = prefs.deviceTierDefaults.maxChatEntries,
        maxGroupChatPerSession = prefs.deviceTierDefaults.maxGroupChatEntriesPerSession,
        maxRetainedGroupChatSessions = prefs.deviceTierDefaults.maxRetainedGroupChatSessions,
        maxRetainedConferenceChatSessions = prefs.deviceTierDefaults.maxRetainedConferenceChatSessions,
        maxTotalGroupAndConferenceChatEntries = prefs.deviceTierDefaults.maxTotalGroupAndConferenceChatEntries,
        presenceNoticeFormatter = AndroidPresenceNoticeFormatter(app),
        eventQueueHttp = eventQueueHttp,
        initialChatOutboundOptions = ChatOutboundOptions(
            allowMuPose = prefs.chatAllowMuPose,
            autoCloseOoc = prefs.chatAutoCloseOoc,
            autoSplitLongMessages = prefs.chatAutoSplitLongMessages,
        ),
        initialTypingSettings = OutgoingTypingSettings(
            playTypingAnimation = prefs.playTypingAnimation,
            sendLocalTypingIndicators = prefs.sendLocalTypingIndicators,
            sendImTypingIndicators = prefs.sendImTypingIndicators,
        ),
        studioLocalAssets = studioLocalAssetStore,
        onBeforeInventoryReset = { snapshot ->
            val _ = persistInventorySnapshotAsync(snapshot)
        },
        onNotecardCached = { assetId ->
            val _ = recordCachedNotecardAsync(assetId)
        },
        initialLocalMeshMaxTotalBytes = memoryBudgetProfile.localMeshCacheBytes,
    ).apply {
        lslPreprocessorConfigProvider = { lslPreprocessorConfig.value }
        lslLocalIncludeReader = { folderUri, includeName -> lslFolders.readSafLslInclude(includeName, folderUri) }
    }

    internal val _mapTileCacheTrimSignal = MutableStateFlow(0L)

    /** Monotonic signal incremented on `trimMemory` and cache clears so active [MapScreen] instances clear their tile bitmap cache. */
    val mapTileCacheTrimSignal: StateFlow<Long> = _mapTileCacheTrimSignal.asStateFlow()

    internal val _assetCacheClearGeneration = MutableStateFlow(0L)

    /** Monotonic counter incremented on active-grid asset cache clears and texture/mesh/glTF bucket clears. */
    val assetCacheClearGeneration: StateFlow<Long> = _assetCacheClearGeneration.asStateFlow()

    internal val _meshScanTrimSignal = MutableStateFlow(0L)

    /** Monotonic signal incremented on `trimMemory` so active mesh integrity scanner panels release cached scan results. */
    val meshScanTrimSignal: StateFlow<Long> = _meshScanTrimSignal.asStateFlow()

    internal val _hudLoupeTrimSignal = MutableStateFlow(0L)

    /** Monotonic signal incremented on [trimMemory] so active HUD loupe sessions release their snapshot bitmap. */
    val hudLoupeTrimSignal: StateFlow<Long> = _hudLoupeTrimSignal.asStateFlow()

    internal val _cameraPassthroughTrimSignal = MutableStateFlow(0L)

    /** Monotonic signal incremented on [trimMemory] so active CameraX 2D passthrough pauses under memory pressure. */
    val cameraPassthroughTrimSignal: StateFlow<Long> = _cameraPassthroughTrimSignal.asStateFlow()

    data class MemoryTrimEvent(
        val sequence: Long = 0L,
        val tier: MemoryTrimTier = MemoryTrimTier.NORMAL,
    )

    internal val _dressingRoomTrimEvent = MutableStateFlow(MemoryTrimEvent())

    /**
     * Monotonic memory trim signal emitted on [trimMemory] so modal [OfflineDressingRoomSheet]
     * instances can trim GPU caches or fall back to 2D without overwriting
     * [activeRenderEngineRegistry].
     */
    val dressingRoomTrimEvent: StateFlow<MemoryTrimEvent> = _dressingRoomTrimEvent.asStateFlow()

    internal val _bulkUploadTrimEvent = MutableStateFlow(MemoryTrimEvent())

    /**
     * Monotonic memory trim signal emitted on [trimMemory] so active bulk upload queues can
     * recycle thumbnails while preserving spooled payload files on disk.
     */
    val bulkUploadTrimEvent: StateFlow<MemoryTrimEvent> = _bulkUploadTrimEvent.asStateFlow()

    internal val _oxpBackupTrimEvent = MutableStateFlow(MemoryTrimEvent())

    /**
     * Monotonic memory trim signal emitted on [trimMemory] so idle [app.linkpoint.viewer.ui.OxpImportWizardDialog]
     * instances can evict resident `.oxp` archives from Compose state under memory pressure.
     */
    val oxpBackupTrimEvent: StateFlow<MemoryTrimEvent> = _oxpBackupTrimEvent.asStateFlow()

    internal val _poserCaptureTrimEvent = MutableStateFlow(MemoryTrimEvent())

    /**
     * Monotonic memory trim signal emitted on [trimMemory] so active live face puppeteering and
     * Poser Studio camera capture sessions release CameraX pipelines and native ML detectors under
     * memory pressure.
     */
    val poserCaptureTrimEvent: StateFlow<MemoryTrimEvent> = _poserCaptureTrimEvent.asStateFlow()

    internal val _snapshotPreviewTrimEvent = MutableStateFlow(MemoryTrimEvent())

    /**
     * Monotonic memory trim signal emitted on [trimMemory] so open snapshot preview sheets can
     * drop before-frame bitmaps on moderate/normal trim and release idle preview bitmaps on
     * aggressive trim.
     */
    val snapshotPreviewTrimEvent: StateFlow<MemoryTrimEvent> = _snapshotPreviewTrimEvent.asStateFlow()

    internal val _creativeToolTrimEvent = MutableStateFlow(MemoryTrimEvent())

    /**
     * Monotonic memory trim signal emitted on [trimMemory] so open creative dialogs
     * ([app.linkpoint.viewer.ui.CameraTextureCaptureDialog] and
     * [app.linkpoint.viewer.ui.LocalTextureSketchpadDialog]) release expendable preview bitmaps,
     * redo stacks, and reduce reload pressure without losing active user edits.
     */
    val creativeToolTrimEvent: StateFlow<MemoryTrimEvent> = _creativeToolTrimEvent.asStateFlow()

    internal val _scriptEditorTrimEvent = MutableStateFlow(MemoryTrimEvent())

    /**
     * Monotonic memory trim signal emitted on [trimMemory] so open script editors can prune
     * undo/redo history snapshots and non-active draft buffers under memory pressure.
     */
    val scriptEditorTrimEvent: StateFlow<MemoryTrimEvent> = _scriptEditorTrimEvent.asStateFlow()

    /**
     * Bounded session-scoped holder for large active script drafts so configuration changes
     * preserve unsaved script text without overflowing Android's Binder saved-instance Bundle.
     */
    val scriptEditorDrafts = ScriptEditorDraftStore()

    /** Active session spool directory protected from background stale-file sweeps. */
    @Volatile
    var activeBulkUploadSpoolDirPath: String? = null

    /** Active staged COLLADA export file protected from background stale-file sweeps. */
    @Volatile
    var activeColladaStagedExportPath: String? = null

    internal val terrainTilePipeline = TerrainTileBitmapPipeline(
        regionFlow = session.region,
        terrainVersionFlow = session.terrainVersion,
        heightmap = session.heightmap,
        scope = scope,
    )

    /** Shared background-rasterized 128x128 procedural terrain tile bitmap for minimap, world map, and radar. */
    val terrainTileBitmap: StateFlow<Bitmap?> = terrainTilePipeline.terrainTileBitmap

    /** Shared appearance draft state hoisted across AppearanceEditorTab and BodyShapeStudioSheet. */
    val appearanceDraft = AppearanceDraftController(
        setSessionEditingDirty = session::setAppearanceEditingDirty,
        setSessionDirtyLayers = session::setDirtyAppearanceLayers,
        getSessionDirtyLayers = { session.dirtyAppearanceLayers.value },
        avatarAppearanceProvider = session.scene::avatarAppearance,
    )

    /** Coordinates client-only BoM compositing previews while editing wearable textures. */
    val appearanceBomPreview = AppearanceBomPreviewCoordinator(
        scope = scope,
        localTextures = session.localTextures,
        applyLocalBomOverride = ::applyLocalBomOverride,
        clearLocalBomOverride = ::clearLocalBomOverride,
        hotReloadLocalTexture = { id, width, height, rgbaBottomUp, hasAlpha ->
            hotReloadLocalTexture(
                localTextureId = id,
                width = width,
                height = height,
                rgbaBottomUp = rgbaBottomUp,
                hasAlpha = hasAlpha,
            )
        },
        removeLocalTexture = ::removeLocalTexture,
        evictLocalTextureIds = ::evictLocalTextureIds,
        wornWearablesProvider = { session.wornWearables.value },
        editorStateProvider = { appearanceDraft.state.value },
        fetchWornWearable = { type, itemId -> session.fetchWornWearable(type, itemId) },
        awaitTexture = { id, maxDim -> textures.awaitTexture(id, targetMaxDimension = maxDim) },
    )

    /** Controls the top-level slide-over Notification Center drawer across all shells and Zen mode. */
    val notificationDrawerOpen = MutableStateFlow(false)

    /** Controls the unified Places modal drawer (Favorites, Landmarks, History, Destinations). */
    val placesDrawerOpen = MutableStateFlow(false)

    /** Active tab requested when opening [PlacesDrawer]. */
    val placesDrawerTab = MutableStateFlow(PlacesTab.FAVORITES)

    /** Pending region name to search and preview on the World Map (e.g. triggered from Places History). */
    val pendingMapRegionQuery = MutableStateFlow<String?>(null)

    /** Persistent toggle controlling whether the global Favorites bar is shown below the top header. */
    val showFavoritesBar = MutableStateFlow(prefs.showFavoritesBar)

    /** Explicit opt-in toggle controlling whether the Favorites bar also appears on Chat. */
    val showFavoritesBarOnChat = MutableStateFlow(prefs.showFavoritesBarOnChat)

    /** Persistent toggle controlling whether `CHAT_TYPE_DEBUG_MSG` messages also mirror into local chat. */
    val scriptDebugMirrorToLocalChat = MutableStateFlow(prefs.scriptDebugMirrorToLocalChat)

    /** Persistent toggle controlling whether closing the Script Debug console clears stored entries. */
    val scriptDebugClearOnClose = MutableStateFlow(prefs.scriptDebugClearOnClose)

    fun openNotificationDrawer() {
        notificationDrawerOpen.value = true
        backgroundNotifications.clearWorldAlerts()
    }

    fun closeNotificationDrawer() {
        closeNotificationDrawerIfOpen(notificationDrawerOpen, session::markAllNotificationsRead)
    }

    fun openPlacesDrawer(initialTab: PlacesTab = PlacesTab.FAVORITES) {
        placesDrawerTab.value = initialTab
        placesDrawerOpen.value = true
        session.loadPlacesFolders()
    }

    fun closePlacesDrawer() {
        placesDrawerOpen.value = false
    }

    fun setShowFavoritesBar(enabled: Boolean) {
        prefs.showFavoritesBar = enabled
        showFavoritesBar.value = enabled
        if (enabled) {
            session.loadPlacesFolders()
        }
    }

    fun setShowFavoritesBarOnChat(enabled: Boolean) {
        prefs.showFavoritesBarOnChat = enabled
        showFavoritesBarOnChat.value = enabled
        if (enabled && showFavoritesBar.value) {
            session.loadPlacesFolders()
        }
    }

    fun setScriptDebugMirrorToLocalChat(enabled: Boolean) {
        prefs.scriptDebugMirrorToLocalChat = enabled
        scriptDebugMirrorToLocalChat.value = enabled
    }

    fun setScriptDebugClearOnClose(enabled: Boolean) {
        prefs.scriptDebugClearOnClose = enabled
        scriptDebugClearOnClose.value = enabled
    }

    fun previewRegionOnMap(regionName: String) {
        val clean = regionName.trim()
        if (clean.isEmpty()) return
        placesDrawerOpen.value = false
        pendingMapRegionQuery.value = clean
    }

    fun consumePendingMapRegionQuery(): String? {
        val current = pendingMapRegionQuery.value
        if (current != null) {
            pendingMapRegionQuery.value = null
        }
        return current
    }
    val textureMemoryTier: TextureMemoryTier
        get() = TextureMemoryTier.fromDeviceTier(deviceTier)
    val assetStreamingTier: AssetStreamingTier
        get() = AssetStreamingTier.fromDeviceTier(deviceTier)
    val textures = TextureFetcher.forMemoryTier(
        tier = textureMemoryTier,
        http = assetHttp,
        scope = scope,
        capability = { resolveTextureCapability(session.capabilities.value) },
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
        localTextureResolver = ::resolveLocalTextureData,
    )
    val sculpts = SculptFetcher.forStreamingTier(
        tier = assetStreamingTier,
        http = assetHttp,
        scope = scope,
        capability = { resolveTextureCapability(session.capabilities.value) },
        diskCache = caches.meshesAssets,
        maxCachedBytes = memoryBudgetProfile.sculptCacheBytes,
    )
    val meshes = MeshFetcher.forStreamingTier(
        tier = assetStreamingTier,
        http = assetHttp,
        scope = scope,
        capability = { resolveMeshCapability(session.capabilities.value) },
        diskCache = caches.meshesAssets,
        maxRawCacheBytes = memoryBudgetProfile.meshRawCacheBytes,
        maxDecodedEntries = memoryBudgetProfile.meshDecodedCacheEntries,
        maxDecodedCacheBytes = memoryBudgetProfile.meshDecodedCacheBytes,
        maxPhysicsEntries = memoryBudgetProfile.meshPhysicsCacheEntries,
        maxPhysicsCacheBytes = memoryBudgetProfile.meshPhysicsCacheBytes,
        localMeshResolver = session.localMeshes::resolveDecodedMesh,
    )

    /** PBR glTF 2.0 material assets (design §6, step 3b): cached in dedicated glTF disk bucket. */
    val materials = MaterialFetcher.forStreamingTier(
        tier = assetStreamingTier,
        http = assetHttp,
        scope = scope,
        capability = { session.capabilities.value["ViewerAsset"] },
        diskCache = caches.gltfAssets,
        maxCachedBytes = memoryBudgetProfile.materialCacheBytes,
        localMaterialResolver = session.localTextures::resolvePbrMaterial,
    )

    /** Legacy Blinn-Phong material alpha modes & cutoffs fetched from the RenderMaterials capability. */
    val legacyMaterials = LegacyMaterialFetcher.forStreamingTier(
        tier = assetStreamingTier,
        http = capabilityHttp,
        scope = scope,
        capability = { session.capabilities.value["RenderMaterials"] },
        maxEntries = memoryBudgetProfile.legacyMaterialCacheEntries,
    )

    /** Avatar & Animesh `.anim` keyframe animations fetched via ViewerAsset. */
    val animations = AnimFetcher.forStreamingTier(
        tier = assetStreamingTier,
        http = assetHttp,
        scope = scope,
        capability = { session.capabilities.value["ViewerAsset"] },
        diskCache = caches.meshesAssets,
        maxCachedBytes = memoryBudgetProfile.animCacheBytes,
    )

    /** Sound assets come from the region's ViewerAsset capability, backed by persistent disk cache. */
    val sounds = SoundFetcher.forStreamingTier(
        tier = assetStreamingTier,
        http = assetHttp,
        scope = scope,
        capability = { session.capabilities.value["ViewerAsset"] },
        maxCacheBytes = memoryBudgetProfile.soundRawCacheBytes,
        diskCache = caches.sounds,
    )

    /** Persist and apply WebRTC voice audio processing settings (AEC, AGC, 5-level NS). */
    fun updateVoiceProcessingSettings(settings: VoiceProcessingSettings) {
        prefs.saveVoiceProcessingSettings(settings)
        session.updateVoiceProcessingSettings(settings)
    }

    /** Shared Android OS audio policy gate (audio mode, ringer mode, DND, sound effects). */
    val systemAudioPolicyGate = SystemAudioPolicyGate(app)

    /** Centralized Android audio focus arbitration across voice, ringtone, previews, UI chimes, and parcel media. */
    val audioFocusCoordinator = AppAudioFocusCoordinator(app)

    /** Shared Android 13+ head-tracking hub feeding both 3D binaural SFX and WebRTC spatial voice. */
    val headTrackingHub = HeadTrackingHub(app)

    /** Live status of the shared Android 13+ head-tracking hub. */
    val headTrackingStatus: StateFlow<HeadTrackingStatus>
        get() = headTrackingHub.status

    /** Native Android WebRTC voice engine wired into `session.voice.engine`. */
    val voiceEngine = AndroidWebRtcVoiceEngine(
        context = app,
        audioFocusCoordinator = audioFocusCoordinator,
        onAudioModeChanged = { systemAudioPolicyGate.warmUpAsync() },
        defaultHandheldSpeaker = prefs.voiceHandheldSpeakerDefault,
    )

    /** Shared hardware Push-to-Talk key state machine used by both foreground window keys and background Media3 sessions. */
    val hardwarePttKeyRouter = HardwarePttKeyRouter()

    internal val backgroundHeadsetPttStandbyActive = MutableStateFlow(false)

    /** Jetpack Core-Telecom coordinator for incoming/outgoing calls, spatial voice, hold/resume, and endpoints. */
    val voiceTelecomCoordinator = VoiceTelecomCoordinator(
        context = app,
        scope = scope,
        onTelecomAnswerIncoming = { callId ->
            acceptIncomingVoiceCall(callId, fromTelecomAnswer = true)
        },
        onTelecomRejectIncoming = { callId ->
            rejectIncomingVoiceCall(callId)
        },
        onTelecomHangUp = {
            hangUpVoiceCall()
        },
        onTelecomMuteChanged = { muted ->
            if (session.voice.microphoneMuted.value != muted) {
                session.voice.setMicrophoneMuted(muted)
            }
        },
        onTelecomHoldChanged = { held ->
            voiceEngine.onTelecomHoldChanged(held)
        },
        onTelecomOwnershipChanged = { owned ->
            voiceEngine.setTelecomManaged(owned)
        },
        onTelecomRoutingChanged = { availableRoutes, activeRoute ->
            voiceEngine.updateTelecomRoutingState(availableRoutes, activeRoute)
        },
        shouldSuppressSpatialTelecomForHeadsetPtt = ::isSpatialHeadsetHookPttActive,
        privacyPolicyProvider = ::currentNotificationPrivacyPolicy,
    )

    /** Opt-in API 33+ on-device live captions and transcript controller for incoming WebRTC voice. */
    val voiceLiveCaptions: VoiceLiveCaptionController = createVoiceLiveCaptionController()

    /** Shared coordinator tracking busy state and inline failure feedback for all voice UI controls. */
    val voiceActionCoordinator = VoiceActionCoordinator()

    /** Live available and active voice communication audio routes. */
    val voiceAudioRoutingState: StateFlow<VoiceAudioRoutingState>
        get() = voiceEngine.audioRoutingState

    /** Unified hardware keyboard (SL defaults) + game controller input controller. */
    val worldInput = WorldInputController(
        initialConfig = InputConfig.parse(prefs.inputConfigRaw),
        expiryScope = scope,
    )
    val audioSettings = MutableStateFlow(AudioSettings.load(prefs))

    /** Places object sounds in 3D around the camera or avatar. */
    val soundController = SoundController(
        context = app,
        session = session,
        sounds = sounds,
        scope = scope,
        settings = audioSettings,
        soundStageDir = File(caches.rootDirectory(), "sound_stage"),
        powerProfile = session.powerProfile,
        maxPcmCacheBytes = memoryBudgetProfile.soundPcmCacheBytes,
        headTrackingHub = headTrackingHub,
        voiceAudioRoutingState = voiceEngine.audioRoutingState,
        blacklistedSoundIds = { assetBlacklistStoreRef?.state?.value?.soundIds ?: emptySet() },
        quarantinedObjectAndOwnerIds = { assetBlacklistStoreRef?.state?.value?.objectAndAvatarIds ?: emptySet() },
        muteNonHud3dSounds = { griefPanicShieldControllerRef?.state?.value?.effectiveMuteNonHud3dSounds == true },
        policyGate = systemAudioPolicyGate,
        audioFocusCoordinator = audioFocusCoordinator,
        isAppInForeground = { appInForeground.value },
        isVoiceOrRingingActive = ::isVoiceOrRingingActive,
        weatherSettings = { weatherSettings.value },
        maxBinauralSources = prefs.deviceTierDefaults.maxBinauralAudioSources,
        resolveVoiceSpeakerName = { id -> session.knownName(id) },
        formatFallbackSpeakerLabel = { id -> localizedHostString(ViewerHostBridge.stringRes(ViewerHostStringKey.WORLD_SOUND_RADAR_UNKNOWN_SPEAKER), id.toString().take(8)) },
        voiceRadarCaptionsProvider = {
            val captionState = voiceLiveCaptions.state.value
            if (!captionState.supported || !captionState.enabled || !captionState.layoutMode.showsEdgePills) {
                emptyMap()
            } else {
                val nowMs = System.currentTimeMillis()
                captionState.activeSpeakerCaptions(nowMs = nowMs).mapValues { (_, segment) ->
                    SoundRadarVoiceCaption(
                        text = segment.formattedCaptionText(
                            translationEnabled = captionState.translationEnabled,
                            displayMode = captionState.displayMode,
                            compact = true,
                        ),
                        timestampMs = segment.timestampMs,
                        isFinal = segment.isFinal,
                        speakerName = segment.speakerName,
                    )
                }
            }
        },
        allowVoiceRadarNamesProvider = {
            val rlvaAllowsNames = !(rlvaEnabled.value && !session.rlva.canShowNames())
            rlvaAllowsNames && !privacyShieldState.value.isActive
        },
        allowVoiceRadarCaptionsProvider = {
            val rlvaCanReceiveChat = !rlvaEnabled.value || session.rlva.canReceiveChat()
            rlvaCanReceiveChat && !privacyShieldState.value.isActive
        },
    ).also { soundControllerRef = it }

    /** Non-blocking in-process 44.1 kHz stereo PCM tap provider for Phototools video recording. */
    val worldAudioPcmTapProvider: VideoAudioPcmTapProvider = VideoAudioPcmTapProvider {
        soundController.openWorldAudioPcmTap()
    }

    internal val parcelAudioHideLocation = MutableStateFlow(prefs.privacyShieldManualEnabled)
    internal val parcelAudioAutoReconnectActive = MutableStateFlow(false)

    /** Per-account partitioned store for heard parcel/radio track history. */
    val trackJournalStore = TrackJournalStore(
        TrackJournalStore.defaultRootDir(app),
    ).also { trackJournalStoreRef = it }

    /** Per-account media domain filter store for parcel audio and Shared Media privacy gating. */
    val mediaDomainFilterStore = MediaDomainFilterStore()

    /** Reactive media domain filter snapshot observed by SoundScreen, SharedMediaSheet, and Root. */
    val mediaDomainFilter: StateFlow<MediaFilterSnapshot> = mediaDomainFilterStore.state

    /** Google Cast / Media3 CastPlayer coordinator for parcel streams and video overlays. */
    val castCoordinator = CastSessionCoordinator(
        context = app,
        audioFocusCoordinator = audioFocusCoordinator,
    )

    /** The parcel's music stream and audio-only media (Jetpack Media3). */
    val parcelAudio = ParcelAudioPlayer(
        context = app,
        session = session,
        prefs = prefs,
        scope = scope,
        settings = audioSettings,
        cacheController = streamingCache,
        audioFocusCoordinator = audioFocusCoordinator,
        dataSaverActive = cellularDataSaverActive,
        mediaPlayerFactory = mediaPlayerFactory,
        hideLocation = parcelAudioHideLocation,
        trackJournalStore = trackJournalStore,
        autoReconnectActive = parcelAudioAutoReconnectActive,
        musicBeatProcessor = danceDeckController.parcelAudioBeatProcessor,
        onMusicPlaybackInactive = danceDeckController::onMusicPlaybackInactive,
        headsetPttStandbyActive = backgroundHeadsetPttStandbyActive,
        onMediaButtonEvent = ::dispatchBackgroundHeadsetPttMediaButton,
        mediaDomainFilter = mediaDomainFilterStore,
        castCoordinator = castCoordinator,
    ).also { parcelAudioRef = it }

    /** Local procedural UI & viewer feedback sounds (IM, chat, teleport, shutter). */
    val uiSounds = LocalUiSounds(
        context = app,
        scope = scope,
        settings = audioSettings,
        cacheDir = File(app.cacheDir, "ui_sounds"),
        isAppInForeground = { uiAudioSurfaceActive.value },
        isVoiceActive = ::isVoiceOrRingingActive,
        policyGate = systemAudioPolicyGate,
        audioFocusCoordinator = audioFocusCoordinator,
        notificationToneProvider = { channel -> notificationToneUris.value[channel] },
        soundFetcher = sounds,
        stagedSoundDirProvider = { soundController.currentCacheDirectory() },
    ).also { uiSoundsRef = it }

    /** Category-routed sound policy enforcing category mutes, DND, muted senders, and cooldowns. */
    val uiSoundPolicy = UiSoundPolicy()

    /** Plays [effect] if allowed by [uiSoundPolicy] for the current audio settings and session state. */
    fun playUiSound(
        effect: UiSoundEffect,
        senderId: UUID? = null,
        respectDoNotDisturb: Boolean = true,
        bypassSystemDnd: Boolean = false,
        channel: BackgroundNotificationChannel? = null,
        cooldownBucket: UiSoundCooldownBucket = UiSoundCooldownBucket.defaultFor(effect),
        allowWhenBubbleOnly: Boolean = false,
        accountScope: String? = null,
    ) {
        dispatchUiSound(
            effect = effect,
            senderId = senderId,
            respectDoNotDisturb = respectDoNotDisturb,
            bypassSystemDnd = bypassSystemDnd,
            channel = channel,
            cooldownBucket = cooldownBucket,
            allowWhenBubbleOnly = allowWhenBubbleOnly,
            accountScope = accountScope,
            play = { resolvedEffect, resolvedChannel, resolvedBucket, bypassDnd ->
                uiSounds.play(
                    effect = resolvedEffect,
                    channel = resolvedChannel,
                    cooldownBucket = resolvedBucket,
                    bypassDnd = bypassDnd,
                )
            },
        )
    }

    /**
     * Dispatches a pack-aware UI interaction audio cue using the active layout pack's
     * [app.linkpoint.viewer.theme.NavChrome], respecting [AudioSettings.effectiveUiInteractionVolume],
     * [LocalUiSounds] rate limits, and [UiAudioPolicyCoordinator] gates.
     */
    fun playUiInteractionSound(
        sound: UiInteractionSound,
        userInitiated: Boolean = false,
    ) {
        uiSounds.playInteraction(
            sound = sound,
            navChrome = ViewerHostBridge.resolveLayoutPackNavChrome(layout.value),
            userInitiated = userInitiated,
        )
    }

    fun dispatchUiSound(
        effect: UiSoundEffect,
        senderId: UUID? = null,
        respectDoNotDisturb: Boolean = true,
        bypassSystemDnd: Boolean = false,
        channel: BackgroundNotificationChannel? = null,
        cooldownBucket: UiSoundCooldownBucket = UiSoundCooldownBucket.defaultFor(effect),
        allowWhenBubbleOnly: Boolean = false,
        accountScope: String? = null,
        play: (UiSoundEffect, BackgroundNotificationChannel?, UiSoundCooldownBucket, Boolean) -> Boolean,
    ) {
        if (!allowWhenBubbleOnly && !appInForeground.value) {
            return
        }
        val effectiveChannel = channel ?: LocalUiSounds.notificationChannelFor(effect)
        if (effectiveChannel != null && Prefs.isSilentNotificationTone(notificationToneUris.value[effectiveChannel])) {
            return
        }
        val effectiveDoNotDisturb = if (accountScope != null) {
            companionAlertFilterPolicy.isDoNotDisturb(accountScope)
        } else {
            session.doNotDisturb.value
        }
        val effectiveMutedIds = if (accountScope != null) {
            companionAlertFilterPolicy.mutedIds(accountScope)
        } else {
            session.mutedIds.value
        }
        if (uiSoundPolicy.canPlay(
                effect = effect,
                settings = audioSettings.value,
                doNotDisturb = effectiveDoNotDisturb,
                respectDoNotDisturb = respectDoNotDisturb,
                senderId = senderId,
                mutedIds = effectiveMutedIds,
                cooldownBucket = cooldownBucket,
            )
        ) {
            val played = play(effect, channel, cooldownBucket, bypassSystemDnd)
            if (played) {
                uiSoundPolicy.recordPlayed(cooldownBucket)
            }
        }
    }

    /** Plays the foreground chime for a firing scheduled event reminder via [LocalUiSounds]. */
    fun playEventReminderForegroundChime() {
        playUiSound(
            effect = UiSoundEffect.ALERT,
            respectDoNotDisturb = true,
            channel = BackgroundNotificationChannel.EVENT_REMINDERS,
            cooldownBucket = UiSoundCooldownBucket.EVENT_REMINDER,
        )
    }

    /** Local MCP Server governance, approval queue, audit trail, and Kill Switch. */
    val mcpPolicy = McpPolicyController(approvalTimeoutMs = prefs.mcpApprovalTimeoutMs).apply {
        applyPersistedPermissions(prefs.loadMcpToolPermissions())
    }

    /** Centralized unified Privacy Shield state (manual toggle + automatic recording protection). */
    internal val privacyShieldController = PrivacyShieldController(
        initialManualEnabled = prefs.privacyShieldManualEnabled,
        persistManualEnabled = { enabled -> prefs.privacyShieldManualEnabled = enabled },
        onStateChanged = { requestQuickSettingsTilesRefresh(app) },
    )

    val privacyShieldState: StateFlow<PrivacyShieldState> = privacyShieldController.state

    /** Persistent Pocket 3D-Off mode: unmounts 3D viewport, pauses scene downloads, and lowers simulator throttle. */
    internal val _pocketModeEnabled = MutableStateFlow(prefs.pocketModeEnabled)
    val pocketModeEnabled: StateFlow<Boolean> = _pocketModeEnabled.asStateFlow()

    /** Strictly in-memory one-tap Grief Panic Shield controller (never persisted to Prefs). */
    internal val griefPanicShieldController = GriefPanicShieldController().also {
        griefPanicShieldControllerRef = it
    }

    val griefPanicShieldState: StateFlow<GriefPanicShieldState> = griefPanicShieldController.state

    /** Strictly in-memory Safe Arrival override controller (never persisted to Prefs). */
    internal val safeArrivalOverrideController = SafeArrivalOverrideController(
        onStateChanged = { state ->
            val effectiveDraw = state.effectiveDrawDistanceMeters(drawDistanceMeters.value)
            session.updateDrawDistance(effectiveDraw)
            currentActiveWorldRenderEngine()?.let { engine ->
                engine.setSafeArrivalOverrideActive(state.active)
                engine.drawDistanceMeters = effectiveDraw
            }
        },
    )

    val safeArrivalOverrideState: StateFlow<SafeArrivalOverrideState> = safeArrivalOverrideController.state

    /** Commute spoken readout coordinator with priority queueing, audio focus, and locale routing. */
    val spokenReadout = SpokenReadoutCoordinator(
        engine = AndroidSpokenReadoutTtsEngine(appContext = app, scope = scope),
        audioFocusCoordinator = audioFocusCoordinator,
        settingsProvider = { audioSettings.value },
        policyGate = systemAudioPolicyGate,
        isVoiceOrRingingActive = ::isVoiceOrRingingActive,
        isDoNotDisturb = { session.doNotDisturb.value },
        mutedIdsProvider = { session.mutedIds.value },
        isDoNotDisturbForAccount = { companionAlertFilterPolicy.isDoNotDisturb(it) },
        mutedIdsForAccount = { companionAlertFilterPolicy.mutedIds(it) },
        isPrivacyShieldActive = { privacyShieldState.value.isActive },
        isHeadsetConnected = {
            AndroidHeadsetRouteDetector.isHeadsetOutputConnected(app, voiceEngine.audioRoutingState)
        },
        translationStatesProvider = { chatTranslationControllerRef?.messageStates?.value ?: emptyMap() },
        detectedLanguagesProvider = { chatTranslationControllerRef?.conversationDetectedLanguages?.value ?: emptyMap() },
        radarStringsProvider = { RadarAlertStrings.fromContext(LocalizedContextProvider.wrap(app)) },
        dialogStringsProvider = { SpokenReadoutDialogStrings.fromContext(LocalizedContextProvider.wrap(app)) },
        redactedSpokenStringsProvider = { PrivacyShieldRedactedSpokenStrings.fromContext(app) },
        canShowRadarNames = { !rlvaEnabled.value || session.rlva.canShowNames() },
        canShowRadarLocation = { !rlvaEnabled.value || session.rlva.canShowLocation() },
    )

    /** Centralized pure-Kotlin foreground sound router for live session flows and presented alerts. */
    val foregroundAlertRouter = ForegroundAlertRouter(
        scope = scope,
        chat = session.chat,
        groupChat = session.groupChat,
        conferenceChat = session.conferenceChat,
        offers = session.offers,
        dialogs = session.dialogs,
        scriptPermissions = session.scriptPermissions,
        paymentNotices = session.paymentNotices,
        groupNotices = session.groupNotices,
        playSound = { effect, senderId, respectDoNotDisturb, bypassSystemDnd, channel, cooldownBucket ->
            playUiSound(
                effect = effect,
                senderId = senderId,
                respectDoNotDisturb = respectDoNotDisturb,
                bypassSystemDnd = bypassSystemDnd,
                channel = channel?.toNotificationChannel(),
                cooldownBucket = cooldownBucket,
                allowWhenBubbleOnly = true,
            )
        },
        radarPresenceEvents = session.radarPresenceEvents,
        shouldPlayRadarPresenceSound = { event ->
            radarAlertSound.value && !RadarAlertFormatter.shouldSuppress(
                event = event,
                mutedIds = session.mutedIds.value,
                chatRangeEnabled = radarAlertChatRange.value,
                drawDistanceEnabled = radarAlertDrawDistance.value,
                regionEnabled = radarAlertRegion.value,
            )
        },
        keywordMatcherProvider = ::currentKeywordMatcher,
        scriptTeleportRequests = session.scriptTeleportRequests,
        isGroupMuted = { isGroupMuted(it) },
        mcpPendingApprovals = mcpPolicy.pendingApprovals,
        isMcpApprovalsEnabled = { notifyMcpApprovals.value },
        isInPictureInPictureMode = { isInPictureInPictureMode.value },
        isPrivacyShieldActive = { privacyShieldState.value.isActive },
        experiencePermissions = session.experiencePermissions,
        onSpokenAlert = spokenReadout::onAlertEvent,
        shouldSpeakRadarPresence = { event ->
            !RadarAlertFormatter.shouldSuppress(
                event = event,
                mutedIds = session.mutedIds.value,
                chatRangeEnabled = radarAlertChatRange.value,
                drawDistanceEnabled = radarAlertDrawDistance.value,
                regionEnabled = radarAlertRegion.value,
            )
        },
        isAppInForeground = { appInForeground.value },
        isConversationOpenInBubble = { backgroundNotifications.isConversationOpenInBubble(it) },
        isVipFriend = { it in vipFriendIds.value },
        moneyChangeSoundThresholdProvider = { audioSettings.value.moneyChangeSoundThreshold },
        playCompanionSound = { accountScope, effect, senderId, respectDoNotDisturb, bypassSystemDnd, channel, cooldownBucket ->
            playUiSound(
                effect = effect,
                senderId = senderId,
                respectDoNotDisturb = respectDoNotDisturb,
                bypassSystemDnd = bypassSystemDnd,
                channel = channel?.toNotificationChannel(),
                cooldownBucket = cooldownBucket,
                allowWhenBubbleOnly = true,
                accountScope = accountScope,
            )
        },
        companionFilterPolicy = companionAlertFilterPolicy,
        reconnectRestoreWatermark = session.reconnectRestoreWatermark,
    )

    /** Coordinates live simulator alert toasts, modal alert dialogs, and queued `LoadURL` modals. */
    val notificationPresentation = NotificationPresentationCoordinator(
        scope = scope,
        isDoNotDisturb = { session.doNotDisturb.value },
        onPlayAlertSound = { record -> foregroundAlertRouter.onNotificationPresented(record) },
        onMarkNotificationRead = { session.markNotificationRead(it) },
        isPrivacyShieldActive = { privacyShieldState.value.isActive },
        redactToast = { record ->
            val localized = LocalizedContextProvider.wrap(app)
            PrivacyShieldPolicy.redactNotificationToast(
                record = record,
                redactedTitle = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.PRIVACY_SHIELD_REDACTED_NOTIFICATION_TITLE)),
                redactedBody = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.PRIVACY_SHIELD_REDACTED_NOTIFICATION_BODY)),
            )
        },
    )

    /** Active floating non-modal simulator alert toasts (capped at 2). */
    val activeAlertToasts = notificationPresentation.activeAlertToasts

    /** Queued modal simulator alerts (`modal = true` or `ImDialog.MESSAGE_BOX`). */
    val pendingModalAlerts = notificationPresentation.pendingModalAlerts

    /** Currently presented modal simulator alert awaiting explicit `OK` acknowledgment. */
    val activeModalAlert = notificationPresentation.activeModalAlert

    /** Pending `LoadURL` / `IM_GOTO_URL` notification awaiting user host confirmation in `LoadUrlCautionModal`. */
    val pendingWebLinkModal = notificationPresentation.pendingWebLinkModal

    fun dismissAlertToast(id: String, markRead: Boolean = true) {
        notificationPresentation.dismissAlertToast(id, markRead = markRead)
    }

    fun acknowledgeModalAlert(id: String) {
        notificationPresentation.acknowledgeModalAlert(id)
    }

    fun openWebLinkCaution(record: app.linkpoint.core.model.NotificationRecord) {
        notificationPresentation.openWebLinkCaution(record)
    }

    fun openWebLinkCaution(url: String, senderName: String? = null, body: String = "") {
        val validation = LoadUrlValidator.validate(url)
        val resolvedUrl = (validation as? LoadUrlValidationResult.Valid)?.url ?: url.trim()
        val resolvedHost = (validation as? LoadUrlValidationResult.Valid)?.host
        val cleanSender = senderName?.trim().orEmpty()
        openWebLinkCaution(
            NotificationRecord(
                id = "chat_link_${System.nanoTime()}",
                category = NotificationCategory.LINKS,
                kind = NotificationKind.WEB_LINK,
                title = localizedHostString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTIFICATION_WEB_LINK_IN_CHAT)),
                subtitle = cleanSender,
                body = body,
                timestampMs = System.currentTimeMillis(),
                status = NotificationStatus.READ,
                requiresCaution = true,
                url = resolvedUrl,
                host = resolvedHost,
                senderName = cleanSender.takeIf { it.isNotEmpty() },
            ),
        )
    }

    fun dismissWebLinkCaution(markRead: Boolean = true) {
        notificationPresentation.dismissWebLinkCaution(markRead = markRead)
    }
    val loginUi = MutableStateFlow<LoginUi>(LoginUi.Idle)

    /** Testable Jetpack Credential Manager gateway; overridable in JVM/Robolectric tests. */
    @Volatile
    var credentialGateway: LoginCredentialGateway = credentialGatewayOverride ?: AndroidLoginCredentialGateway()

    @Volatile
    var credentialAutoPromptAttemptedThisSession: Boolean = false
        private set

    @Volatile
    var credentialPromptDismissedThisSession: Boolean = false
        private set

    fun markCredentialAutoPromptAttempted() {
        credentialAutoPromptAttemptedThisSession = true
    }

    fun markCredentialPromptDismissed() {
        credentialAutoPromptAttemptedThisSession = true
        credentialPromptDismissedThisSession = true
    }

    internal val _pendingCredentialSave = MutableStateFlow<PendingCredentialSave?>(null)

    /** One-shot request emitted after a successful remote login with a manually entered/edited password. */
    val pendingCredentialSave: StateFlow<PendingCredentialSave?> = _pendingCredentialSave.asStateFlow()

    fun consumePendingCredentialSave(id: String? = null) {
        if (id == null || _pendingCredentialSave.value?.id == id) {
            _pendingCredentialSave.value = null
        }
    }

    /**
     * In-memory login credential draft preserved across Activity recreation (e.g. locale changes).
     * Never persisted to `savedInstanceState` bundles or `Prefs`.
     */
    @Volatile
    private var loginFormDraft: LoginFormDraft? = null

    fun currentLoginFormDraft(accountKey: String): LoginFormDraft? = loginFormDraft?.takeIf { it.matchesAccount(accountKey) }

    fun updateLoginFormDraft(
        accountKey: String,
        password: String,
        passwordVisible: Boolean,
        passwordEditedManually: Boolean,
        unlockedAccountKey: String?,
    ) {
        val draft = LoginFormDraft(
            accountKey = accountKey,
            password = password,
            passwordVisible = passwordVisible,
            passwordEditedManually = passwordEditedManually,
            unlockedAccountKey = unlockedAccountKey,
        )
        loginFormDraft = draft.takeIf { it.hasRestorableState() }
    }

    fun clearLoginFormDraft() {
        loginFormDraft = null
    }

    /** Last unexpected disconnect reason preserved across the transition back to LoginScreen. */
    val lastDisconnectNotice = MutableStateFlow<DisconnectNotice?>(null)

    /** True when an unexpected disconnect notice is active and live session chat remains in memory. */
    val hasRetainedDisconnectChat: kotlinx.coroutines.flow.StateFlow<Boolean> =
        kotlinx.coroutines.flow.combine(
            lastDisconnectNotice,
            session.chat,
            session.groupChat,
            session.conferenceChat,
        ) { notice, chat, groupChat, conferenceChat ->
            notice != null && hasRetainedLiveChat(chat, groupChat, conferenceChat)
        }.stateIn(scope, SharingStarted.Eagerly, false)

    @Volatile internal var loginJob: kotlinx.coroutines.Job? = null

    @Volatile
    var logoutJob: kotlinx.coroutines.Job? = null

    @Volatile internal var lastKnownRegionName: String? = null

    @Volatile internal var activeSessionGridKey: String = prefs.gridKey

    @Volatile internal var activeSessionResidentName: String = prefs.rememberedName

    /** Bumps even when two consecutive logins reach the same named region/grid. */
    val spatialPinAccountEpoch = MutableStateFlow(0L)

    @Volatile internal var spatialPinLoginResidentId: UUID? = null

    internal val sessionPersistenceScopeTracker = SessionPersistenceScopeTracker()

    /** Monotonic revision bumped whenever per-account cached favorites are updated or cleared. */
    val cachedFavoritesRevision = MutableStateFlow(0L)

    @Volatile internal var userInitiatedLogout: Boolean = false

    /** Grid key whose critical login message has actually been shown to the user this session. */
    @Volatile internal var criticalMessageSeenGridKey: String? = null
    val customGrids = MutableStateFlow(prefs.loadCustomGrids())

    /**
     * Active Linkpoint Worlds (Track B) session, beside the Linden [session].
     * Exactly one is active at a time. Worlds identity/cache stay segregated
     * from SL credentials/cache; entering a world reads no SL state.
     */
    val worldSession = MutableStateFlow<WorldSession?>(null)

    @Volatile
    internal var activeWorldGrid: Grid? = null

    internal val worldTransitionEpoch = java.util.concurrent.atomic.AtomicLong(0L)

    /** Enter an offline manifold world destination. No password, MFA or ToS — that is SL-only. */
    fun enterWorld(grid: Grid, displayName: String) {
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

    fun leaveWorld() {
        val _ = worldTransitionEpoch.incrementAndGet()
        worldSession.value?.leave()
        worldSession.value = null
        activeWorldGrid = null
        activeSessionGridKey = ""
        activeSessionResidentName = ""
        syncActiveGridSelection()
    }
    val savedAccounts = MutableStateFlow(prefs.loadSavedAccounts())
    val contacts = MutableStateFlow(prefs.loadContacts())
    val lastSyncedMaturityRating = MutableStateFlow(prefs.loadLastSyncedMaturityRating())
    val movementControlStyle = MutableStateFlow(prefs.movementControlStyle)
    val joystickHorizontalMode = MutableStateFlow(prefs.joystickHorizontalMode)
    val thumbstickPlacement = MutableStateFlow(prefs.thumbstickPlacement)
    val doubleTapLandAction = MutableStateFlow(prefs.doubleTapLandAction)
    val hudOverlayLayoutSettings = MutableStateFlow(prefs.hudOverlayLayoutSettings)
    val navigationLayoutSettings = MutableStateFlow(prefs.navigationLayoutSettings)
    val quickPrefsLayoutSettings = MutableStateFlow(prefs.quickPrefsLayoutSettings)
    val hudToolbarLayoutSettings = MutableStateFlow(prefs.hudToolbarLayoutSettings)
    internal val _hudClusterVisibility = MutableStateFlow(prefs.hudClusterVisibilitySettings)
    val hudClusterVisibility: StateFlow<HudClusterVisibilitySettings> = _hudClusterVisibility.asStateFlow()
    internal val _desktopCameraHudVisible = MutableStateFlow(prefs.hudShowDesktopCameraHud)
    val desktopCameraHudVisible: StateFlow<Boolean> = _desktopCameraHudVisible.asStateFlow()
    private val _showHudInSnapshot = MutableStateFlow(prefs.showHudInSnapshot)
    val showHudInSnapshot: StateFlow<Boolean> = _showHudInSnapshot.asStateFlow()
    private val _showUiInSnapshot = MutableStateFlow(prefs.showUiInSnapshot)
    val showUiInSnapshot: StateFlow<Boolean> = _showUiInSnapshot.asStateFlow()
    val multiHudState = MultiHudState().apply {
        val initial = hudOverlayLayoutSettings.value
        val _ = setGlobalLayout(
            globalScale = initial.globalScale,
            paddingH = initial.horizontalPadding,
            paddingTop = initial.topPadding,
            paddingBottom = initial.bottomPadding,
        )
    }
    internal val multiHudPersistence = MultiHudPersistenceController(
        multiHudState = multiHudState,
        loadPersisted = { avatarId, gridScope -> prefs.loadMultiHudState(avatarId, gridScope) },
        savePersisted = { avatarId, entries, gridScope -> prefs.saveMultiHudState(avatarId, entries, gridScope) },
        scope = scope,
        loadMacros = { avatarId, gridScope -> prefs.loadHudTapMacros(avatarId, gridScope) },
        saveMacros = { avatarId, macros, gridScope -> prefs.saveHudTapMacros(avatarId, macros, gridScope) },
    )
    internal val _hudTapMacros = MutableStateFlow<List<HudTapMacro>>(emptyList())
    val hudTapMacros: StateFlow<List<HudTapMacro>> = _hudTapMacros.asStateFlow()
    internal val _hudMacroStripVisible = MutableStateFlow(prefs.hudMacroStripVisible)
    val hudMacroStripVisible: StateFlow<Boolean> = _hudMacroStripVisible.asStateFlow()
    val chatLogsEnabled = MutableStateFlow(prefs.chatLogsEnabled)
    val serverDmHistorySyncEnabled = MutableStateFlow(prefs.serverDmHistorySyncEnabled).also {
        session.setServerDmSyncEnabled(it.value)
    }
    val chatTranslationFollowsAppLanguage = MutableStateFlow(prefs.isChatTranslationFollowingAppLanguage)
    val chatTranslationTargetLanguage = MutableStateFlow(prefs.chatTranslationTargetLanguage)
    val chatTranslationLocalAuto = MutableStateFlow(prefs.chatTranslationLocalAuto)
    val chatTranslationAutoThreadIds = MutableStateFlow(prefs.chatTranslationAutoThreadIds)
    val chatTranslationWifiOnly = MutableStateFlow(prefs.chatTranslationWifiOnly)
    private val chatTranslationErrorMessage: (ChatTranslationError) -> String = { error ->
        LocalizedContextProvider.wrap(app).getString(
            when (error) {
                ChatTranslationError.TRANSLATION_FAILED ->
                    ViewerHostBridge.stringRes(ViewerHostStringKey.SOCIAL_CHAT_TRANSLATION_ERROR_TRANSLATION_FAILED)

                ChatTranslationError.LANGUAGE_DETECTION_UNAVAILABLE ->
                    ViewerHostBridge.stringRes(ViewerHostStringKey.SOCIAL_CHAT_TRANSLATION_ERROR_LANGUAGE_DETECTION_UNAVAILABLE)

                ChatTranslationError.DOWNLOAD_FAILED ->
                    ViewerHostBridge.stringRes(ViewerHostStringKey.SOCIAL_CHAT_TRANSLATION_ERROR_DOWNLOAD_FAILED)

                ChatTranslationError.DELETE_FAILED ->
                    ViewerHostBridge.stringRes(ViewerHostStringKey.SOCIAL_CHAT_TRANSLATION_ERROR_DELETE_FAILED)

                ChatTranslationError.INSUFFICIENT_STORAGE ->
                    ViewerHostBridge.stringRes(ViewerHostStringKey.SOCIAL_CHAT_TRANSLATION_ERROR_INSUFFICIENT_STORAGE)

                ChatTranslationError.INSUFFICIENT_STORAGE_DOWNLOAD ->
                    ViewerHostBridge.stringRes(ViewerHostStringKey.SOCIAL_CHAT_TRANSLATION_ERROR_INSUFFICIENT_STORAGE_DOWNLOAD)

                ChatTranslationError.OFFLINE_PACK_REQUIRED ->
                    ViewerHostBridge.stringRes(ViewerHostStringKey.SOCIAL_CHAT_TRANSLATION_ERROR_OFFLINE_PACK_REQUIRED)
            },
        )
    }
    private val translationModelGovernance = TranslationModelGovernance(
        targetLanguageProvider = { chatTranslationTargetLanguage.value },
        maxModelsProvider = { prefs.deviceTierDefaults.maxTranslationModels },
        freeDiskBytesProvider = { queryFreeDiskBytesFor(app.filesDir) },
        minFreeDiskBytesProvider = {
            maxOf(
                caches.diskSpacePolicy().minFreeDiskBytes,
                prefs.deviceTierDefaults.minFreeDiskForModelDownloadMb.toLong() * AssetCacheManager.BYTES_PER_MIB,
            )
        },
        lruStore = SharedPreferencesTranslationModelLruStore.fromContext(app),
        modelDirectoriesProvider = { TranslationModelGovernance.defaultModelDirectories(app) },
    )
    val chatTranslationController = ChatTranslationController(
        engine = MlKitChatTranslationEngine(
            context = app,
            cache = BoundedTranslationCache(maxEntries = prefs.deviceTierDefaults.translationCacheMaxEntries),
            governance = translationModelGovernance,
            maxCachedTranslators = prefs.deviceTierDefaults.maxLiveTranslators,
            errorMessageProvider = chatTranslationErrorMessage,
        ),
        scope = scope,
        targetLanguageProvider = { chatTranslationTargetLanguage.value },
        wifiOnlyProvider = { chatTranslationWifiOnly.value },
        isMeteredNetworkProvider = { networkMonitor.isMetered.value },
        governance = translationModelGovernance,
        errorMessageProvider = chatTranslationErrorMessage,
        maxMessageStates = prefs.deviceTierDefaults.maxTranslationMessageStates,
    ).also { chatTranslationControllerRef = it }
    val chatAiDigestEnabled = MutableStateFlow(prefs.chatAiDigestEnabled)
    val chatAiSmartReplyEnabled = MutableStateFlow(prefs.chatAiSmartReplyEnabled)
    val chatAiSmartReplyAutoSend = MutableStateFlow(prefs.chatAiSmartReplyAutoSend)
    val chatAiDigestUnreadThreshold = MutableStateFlow(prefs.chatAiDigestUnreadThreshold)
    val chatAiWifiOnly = MutableStateFlow(prefs.chatAiWifiOnly)
    val chatAiOptOutThreadIds = MutableStateFlow(prefs.chatAiOptOutThreadIds)
    val chatAiModelGovernance = ChatAiModelGovernance(
        wifiOnlyProvider = { chatAiWifiOnly.value },
        isMeteredNetworkProvider = { networkMonitor.isMetered.value },
        freeDiskBytesProvider = { queryFreeDiskBytesFor(app.filesDir) },
        minFreeDiskBytesProvider = {
            maxOf(
                caches.diskSpacePolicy().minFreeDiskBytes,
                prefs.deviceTierDefaults.minFreeDiskForModelDownloadMb.toLong() * AssetCacheManager.BYTES_PER_MIB,
            )
        },
        nativeMlKitAllowedProvider = { prefs.deviceTierDefaults.chatAiNativeMlKitEnabled },
    )
    val chatIntelligenceController = ChatIntelligenceController(
        engine = MlKitChatIntelligenceEngine(
            context = app,
            governance = chatAiModelGovernance,
            nativeMlKitAllowedProvider = { prefs.deviceTierDefaults.chatAiNativeMlKitEnabled },
        ),
        scope = scope,
        digestEnabledProvider = { chatAiDigestEnabled.value },
        smartReplyEnabledProvider = { chatAiSmartReplyEnabled.value },
        unreadThresholdProvider = { chatAiDigestUnreadThreshold.value },
        optedOutThreadsProvider = { chatAiOptOutThreadIds.value },
        selfDisplayNameProvider = { session.selfName },
        governance = chatAiModelGovernance,
        maxTrackedThreads = prefs.deviceTierDefaults.chatAiMaxTrackedThreads,
    )
    val commuteBriefingController = CommuteBriefingController(
        digestStatesProvider = { chatIntelligenceController.digestStates.value },
        spokenReadout = spokenReadout,
        isPrivacyShieldActive = { privacyShieldState.value.isActive },
        isHideLocationActive = { privacyShieldState.value.effectiveHideLocation(rlvaEnabled.value && !session.rlva.canShowLocation()) },
        stringsProvider = { CommuteBriefingStrings.fromContext(app) },
    )
    val chatLogStore = ChatLogStore(
        rootDir = File(app.filesDir, "chat_logs"),
        maxLogBytes = prefs.deviceTierDefaults.chatLogMaxBytes,
        maxGlobalLogBytes = prefs.deviceTierDefaults.chatLogGlobalMaxBytes,
    ).also {
        chatLogStoreRef = it
        MobileMaterialCompiler.updateMaxCacheBytes(prefs.deviceTierDefaults.filamatCacheMaxBytes)
    }

    /** Account-scoped persistent drafts for unsaved notecard edits (title/body only). */
    val notecardDraftStore = NotecardDraftStore(
        rootDir = File(app.filesDir, "notecard_drafts"),
        maxDraftsPerAccount = prefs.deviceTierDefaults.notecardDraftMaxDraftsPerAccount,
        maxTotalBytes = prefs.deviceTierDefaults.notecardDraftMaxBytes,
    ).also { notecardDraftStoreRef = it }
    val offlineInventorySnapshotStore = OfflineInventorySnapshotStore(
        rootDir = File(app.filesDir, OfflineInventorySnapshotStore.DIRECTORY_NAME),
        maxBytesPerAccount = prefs.deviceTierDefaults.inventorySnapshotMaxBytesPerAccount,
        maxTotalBytes = prefs.deviceTierDefaults.inventorySnapshotMaxTotalBytes,
        maxItemsPerAccount = prefs.deviceTierDefaults.inventorySnapshotMaxItemsPerAccount,
    ).also { offlineInventorySnapshotStoreRef = it }
    val groupNoticeDigestCacheStore = GroupNoticeDigestCacheStore(
        rootDir = File(app.filesDir, GroupNoticeDigestCacheStore.DIRECTORY_NAME),
    ).also { groupNoticeDigestCacheStoreRef = it }
    internal val groupNoticeDigestMemoryLock = Any()
    private var digestScopeGeneration = 0L

    @Volatile
    internal var loadedDigestConnection: DigestConnectionScope? = null
        private set

    internal data class DigestConnectionScope(val account: String, val agent: UUID, val connectionToken: Long, val generation: Long)

    internal fun currentDigestConnectionScope(): DigestConnectionScope? = synchronized(groupNoticeDigestMemoryLock) {
        if (session.state.value != ConnectionState.CONNECTED || session.isTearingDown) return@synchronized null
        val token = session.groupNoticeDigestConnectionToken() ?: return@synchronized null
        val agent = session.selfId ?: return@synchronized null
        val grid = activeSessionGridKey.trim()
        val name = activeSessionResidentName.trim()
        if (grid.isEmpty() || name.isEmpty() || session.groupNoticeDigestConnectionToken() != token) return@synchronized null
        DigestConnectionScope(prefs.canonicalAccountScope(grid, name), agent, token, digestScopeGeneration)
    }
    private val _cachedGroupNoticeDigest = MutableStateFlow<GroupNoticeDigestSnapshot?>(null)
    val cachedGroupNoticeDigest: StateFlow<GroupNoticeDigestSnapshot?> = _cachedGroupNoticeDigest.asStateFlow()
    private val _digestReadNoticeIds = MutableStateFlow<Set<UUID>>(emptySet())
    val digestReadNoticeIds: StateFlow<Set<UUID>> = _digestReadNoticeIds.asStateFlow()
    internal val _digestAttachmentStates = MutableStateFlow<Map<UUID, NoticeAttachmentState>>(emptyMap())
    val digestAttachmentStates: StateFlow<Map<UUID, NoticeAttachmentState>> = _digestAttachmentStates.asStateFlow()

    @Volatile
    var loadedDigestAccountScope: String? = null
        private set
    val lindenLedgerStore = LindenLedgerStore(
        rootDir = File(app.filesDir, "linden_ledger"),
        maxRecords = prefs.deviceTierDefaults.lindenLedgerMaxRecordsPerAccount,
        maxTotalBytes = prefs.deviceTierDefaults.lindenLedgerMaxBytes,
    ).also { lindenLedgerStoreRef = it }
    val performanceDeckStore = PerformanceDeckStore(
        rootDir = PerformanceDeckStore.defaultRootDir(app),
    ).also { performanceDeckStoreRef = it }
    internal val performanceDeckController = ViewerHostPerformanceDeckController(
        store = performanceDeckStore,
        scope = scope,
        sessionProvider = { session },
        playBookmarkLocallyAction = { bookmark ->
            parcelAudio.playBookmark(bookmark.id)
        },
        hideLocationProvider = {
            privacyShieldState.value.effectiveHideLocation(rlvaEnabled.value && !session.rlva.canShowLocation())
        },
        onLiveSetNotificationChanged = { _ -> if (ViewerService.isRunning && !ViewerService.stopPending) syncForegroundService() },
        stringResolver = PerformanceDeckStringResolver.forContext(app),
    )
    val performanceDeckState: StateFlow<PerformanceDeckUiState> = performanceDeckController.state
    val rentLeaseStore = RentLeaseStore(
        rootDir = File(app.filesDir, RentLeaseStore.DIRECTORY_NAME),
    ).also { rentLeaseStoreRef = it }
    val landWatchdog = LandWatchdogController(
        context = app,
        store = rentLeaseStore,
        scope = scope,
    )
    val lindenLedger = LindenLedgerController(
        store = lindenLedgerStore,
        prefs = prefs,
        scope = scope,
        onConfirmedOutgoingObjectPayment = { accountKey, notice ->
            val pos = session.agentPosition.value
            val _ = landWatchdog.onConfirmedOutgoingObjectPayment(
                accountKey = accountKey,
                notice = notice,
                currentRegionName = session.region.value?.name.orEmpty(),
                localX = pos?.x?.toInt() ?: 128,
                localY = pos?.y?.toInt() ?: 128,
                localZ = pos?.z?.toInt() ?: 25,
                gridHost = activeGridCacheKey.value,
            )
        },
    )
    val hopItineraryStore = HopItineraryStore(app).also { hopItineraryStoreRef = it }
    val hopItineraryController = HopItineraryController(
        store = hopItineraryStore,
        activeGridScopeProvider = { prefs.resolveGridScope(activeGridCacheKey.value) },
        normalizeGridScope = { raw -> prefs.resolveGridScope(raw) },
        launchTeleport = { stop ->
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
        },
        cancelActiveTeleport = { session.cancelTeleportSession() },
    )

    /** Shared pre-teleport crowd readiness coordinator intercepting all teleport entry points. */
    val preTeleportReadinessCoordinator: PreTeleportReadinessCoordinator = PreTeleportReadinessCoordinator(
        scope = scope,
        currentRegionProvider = { session.region.value },
        deviceTierProvider = { deviceTier },
        mapBlocksProvider = { session.mapBlocks.value },
        mapBlocksFetchedAtMsProvider = { session.mapBlocksFetchedAtMs.value },
        probeByGridCoords = { gridX, gridY, timeoutMs ->
            if (session.state.value != ConnectionState.CONNECTED) {
                null
            } else {
                session.requestMapBlocks(gridX, gridX, gridY, gridY)
                withTimeoutOrNull(timeoutMs) {
                    session.mapBlocks
                        .drop(1)
                        .mapNotNull { blocks -> blocks[gridX to gridY] }
                        .first()
                } ?: session.mapBlocks.value[gridX to gridY]
            }
        },
        probeByRegionName = { regionName, timeoutMs ->
            if (session.state.value != ConnectionState.CONNECTED) {
                null
            } else {
                val results = session.searchRegionsByName(regionName, timeoutMs = timeoutMs)
                results.firstOrNull { it.name.equals(regionName, ignoreCase = true) }
                    ?: results.singleOrNull()
            }
        },
        onArmSafeArrival = { regionName ->
            setSafeArrivalOverrideActive(active = true, targetRegionName = regionName)
        },
        onDeferHopStop = { stopId ->
            val _ = hopItineraryController.deferStopAndAdvance(stopId)
        },
        onBeforeSafeArrivalTeleport = { enableCrowdDiet ->
            if (enableCrowdDiet && tryOnSandboxController.session.value == null) {
                val _ = crowdDietController.startCrowdDiet(
                    preset = CrowdDietPreset.UNDER_80K_ARC,
                    complexityReport = resolveSelfAvatarComplexity(),
                )
            }
        },
    )

    val preTeleportReadinessPrompt: StateFlow<PreTeleportReadinessPrompt?> =
        preTeleportReadinessCoordinator.pendingPrompt
    val outfitLookbookStore = OutfitLookbookStore(
        rootDir = File(app.filesDir, "outfit_lookbook"),
        prefs = prefs,
        maxTotalBytes = prefs.deviceTierDefaults.outfitLookbookMaxBytes,
        maxFilesPerAccount = prefs.deviceTierDefaults.outfitLookbookMaxFilesPerAccount,
    ).also { outfitLookbookStoreRef = it }
    val snapshotJournalStore = SnapshotJournalStore(
        rootDir = File(app.filesDir, "snapshot_journal"),
        maxTotalBytes = prefs.deviceTierDefaults.snapshotJournalMaxBytes,
        maxEntriesPerAccount = prefs.deviceTierDefaults.snapshotJournalMaxEntriesPerAccount,
    ).also { snapshotJournalStoreRef = it }
    val spatialPinStore = SpatialPinStore(
        rootDir = File(app.filesDir, "spatial_pins"),
    ).also { spatialPinStoreRef = it }
    val scriptDialogShortcutsStore = ScriptDialogShortcutsStore(
        rootDir = File(app.filesDir, "script_dialog_shortcuts"),
    ).also { scriptDialogShortcutsStoreRef = it }
    val gestureSoundboardStore = GestureSoundboardStore(
        rootDir = File(app.filesDir, "gesture_soundboard"),
    ).also { gestureSoundboardStoreRef = it }
    val pendingSpatialPinImport = MutableStateFlow<PendingSpatialPinImport?>(null)
    var offlineOutboxStore = OfflineOutboxStore(
        rootDir = File(app.filesDir, "offline_outbox"),
        maxCachedPeersPerAccount = prefs.deviceTierDefaults.offlineOutboxMaxCachedPeersPerAccount,
        maxTotalBytes = prefs.deviceTierDefaults.offlineOutboxMaxBytes,
        maxStagedBuildBytes = prefs.deviceTierDefaults.offlineOutboxStagedBuildsMaxBytes,
    ).also { offlineOutboxStoreRef = it }
        set(value) {
            field = value
            offlineOutboxStoreRef = value
        }
    val studioBuildSyncManifestStore = FileStudioBuildSyncManifestStore(
        rootDir = File(app.filesDir, "studio_build_sync"),
        maxTotalBytes = prefs.deviceTierDefaults.studioBuildSyncManifestMaxBytes,
        freeSpaceProvider = ::queryFreeDiskBytesFor,
    ).also { studioBuildSyncManifestStoreRef = it }
    var offlineOutboxGatewayOverride: OfflineOutboxSyncGateway? = null
    val pendingOutboxItems = MutableStateFlow<List<OfflineOutboxItem>>(emptyList())
    val outboxReviewBannerVisible = MutableStateFlow(false)
    val outboxReviewSheetOpen = MutableStateFlow(false)
    val outboxSyncing = MutableStateFlow(false)
    val outboxSyncNotice = MutableStateFlow<String?>(null)
    internal var outboxLoadJob: Job? = null
    internal var outboxSyncJob: Job? = null
    var appSearchIndexManager = AppSearchIndexManager(
        context = app,
        initialMaxLandmarks = prefs.deviceTierDefaults.appSearchMaxLandmarks,
        initialMaxFriends = prefs.deviceTierDefaults.appSearchMaxFriends,
    )
    var appSearchFriendsSyncDebounceMs: Long
        get() = appSearchSyncController.friendsSyncDebounceMs
        set(value) {
            appSearchSyncController.friendsSyncDebounceMs = value
        }
    var appSearchLandmarksSyncDebounceMs: Long
        get() = appSearchSyncController.landmarksSyncDebounceMs
        set(value) {
            appSearchSyncController.landmarksSyncDebounceMs = value
        }
    var appSearchOutfitsSyncDebounceMs: Long
        get() = appSearchSyncController.outfitsSyncDebounceMs
        set(value) {
            appSearchSyncController.outfitsSyncDebounceMs = value
        }
    val pinnedOutfitIds = MutableStateFlow<Set<UUID>>(emptySet())
    val outfitTagsByFolder = MutableStateFlow<Map<UUID, List<OutfitTag>>>(emptyMap())
    val outfitColorsByFolder = MutableStateFlow<Map<UUID, List<Int>>>(emptyMap())
    val outfitWearHistoryByFolder = MutableStateFlow<Map<UUID, app.linkpoint.viewer.data.OutfitWearHistory>>(emptyMap())
    val contactSetState = MutableStateFlow(prefs.loadContactSets(activeAccountKey()))
    val vipFriendIds = MutableStateFlow(prefs.loadVipFriendIds(activeAccountKey()))
    val avatarMarkColors = MutableStateFlow<Map<UUID, MiniMapMarkColor>>(emptyMap())
    internal val recentPeoplePersistenceLock = Any()
    internal var recentPeopleBoundAccountScope: String? = null
    internal var lastPersistedRecentAccountScope: String? = null
    internal var lastPersistedRecentPeople: List<app.linkpoint.core.RecentPerson>? = null
    internal val teleportRallyController = ViewerHostTeleportRallyController(this)
    val activeTeleportRally: StateFlow<TeleportRallyState?> = teleportRallyController.activeTeleportRally
    val outfitThumbnailRevision = MutableStateFlow(0L)
    internal var chatHydrationJob: kotlinx.coroutines.Job? = null
    val shortcutOutfitEquipCoordinator = ShortcutOutfitEquipCoordinator(
        scope = scope,
        isConnected = { session.state.value == ConnectionState.CONNECTED },
        awaitWearablesSynced = { timeoutMs -> session.awaitWearablesSynced(timeoutMs) },
        wearOutfitFolder = { folderId, replace ->
            val res = session.wearOutfitFolderResult(folderId, replace)
            if (res.isSuccess) {
                recordOutfitWear(folderId, fallbackName = session.inventory.value.folders[folderId]?.name)
            }
            res
        },
        formatOutcome = { result ->
            val localizedContext = LocalizedContextProvider.wrap(app)
            InventoryActionLogic.formatOutfitActionOutcome(
                context = localizedContext,
                result = result,
                fallbackErrorMessage = localizedContext.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.OUTFITS_ACTION_FAILED)),
            ) { ok -> ok.toUserMessage() }
        },
        postErrorNotice = { message ->
            session.postErrorNotice(
                message = message,
                expectedUserError = true,
            )
        },
    )
    val eventReadyKitCoordinator = EventReadyKitCoordinator(
        scope = scope,
        isConnected = { session.state.value == ConnectionState.CONNECTED },
        currentGridScope = { prefs.resolveGridScope(activeGridCacheKey.value) },
        normalizeGridScope = prefs::resolveGridScope,
        currentRegionFlow = session.region,
        equipOutfit = { folderId, awaitWearablesSync ->
            shortcutOutfitEquipCoordinator.launchEquip(
                folderId = folderId,
                awaitWearablesSync = awaitWearablesSync,
            )
        },
        findLookPreset = { presetId ->
            savedLookPresets.value.firstOrNull { it.id == presetId }
        },
        applyLookPreset = { preset ->
            auroraWeather.applySavedLookPreset(preset)
        },
        requestTeleport = { request ->
            preTeleportReadinessCoordinator.requestTeleport(request)
        },
        executeTeleport = { regionName, x, y, z ->
            session.teleport(regionName = regionName, x = x, y = y, z = z)
        },
        resolveInviteTargets = { friendIds ->
            val friendsById = session.friends.value.associateBy { it.id }
            val online = ArrayList<Pair<UUID, String>>()
            val offline = ArrayList<Pair<UUID, String>>()
            for (id in friendIds) {
                val friend = friendsById[id]
                val name = friend?.name?.takeIf { it.isNotBlank() }
                    ?: session.knownName(id)?.takeIf { it.isNotBlank() }
                    ?: id.toString().take(8)
                if (friend?.online == true) {
                    online += id to name
                } else {
                    offline += id to name
                }
            }
            online to offline
        },
        startTeleportRally = { title, onlineTargets, offlineTargets, message, sendOfflineSlurl ->
            teleportRallyController.startTeleportRally(
                title = title,
                onlineTargets = onlineTargets,
                offlineTargets = offlineTargets,
                message = message,
                sendOfflineSlurl = sendOfflineSlurl,
            )
        },
        postNotice = { message ->
            session.postErrorNotice(
                message = message,
                expectedUserError = true,
            )
        },
        formatMissingOutfitNotice = { label ->
            LocalizedContextProvider.wrap(app).getString(
                ViewerHostBridge.stringRes(ViewerHostStringKey.EVENT_READY_KIT_MISSING_OUTFIT_NOTICE),
                label,
            )
        },
        formatMissingLookPresetNotice = { name ->
            LocalizedContextProvider.wrap(app).getString(
                ViewerHostBridge.stringRes(ViewerHostStringKey.EVENT_READY_KIT_MISSING_LOOK_NOTICE),
                name,
            )
        },
        formatInviteMessage = { eventTitle ->
            val localized = LocalizedContextProvider.wrap(app)
            if (eventTitle.isNotBlank()) {
                localized.getString(
                    ViewerHostBridge.stringRes(ViewerHostStringKey.EVENT_READY_KIT_INVITE_MESSAGE_WITH_TITLE),
                    eventTitle,
                )
            } else {
                localized.getString(
                    ViewerHostBridge.stringRes(ViewerHostStringKey.EVENT_READY_KIT_INVITE_MESSAGE_DEFAULT),
                )
            }
        },
        navigateToWorld = { requestAppNavigation(tab = "WORLD") },
    )
    val roleplayController = RoleplaySessionController(
        scope = scope,
        isConnected = { session.state.value == ConnectionState.CONNECTED },
        wearOutfitFolder = { folderId, replace ->
            val owner = roleplayController.accountScope.value
            val res = session.wearOutfitFolderResult(folderId, replace)
            if (res.isSuccess && roleplayController.isCurrentScope(owner)) {
                recordOutfitWear(folderId, fallbackName = session.inventory.value.folders[folderId]?.name)
            }
            res
        },
        selectAoSet = { setId ->
            val exists = aoProfile.value.sets.any { it.id == setId }
            if (exists) {
                selectAoSet(setId)
            }
            exists
        },
        sendTitlerCommand = { channel, command ->
            session.sendChat(text = command, chatType = 1, channel = channel)
        },
        formatOutfitOutcome = { result ->
            val localizedContext = LocalizedContextProvider.wrap(app)
            InventoryActionLogic.formatOutfitActionOutcome(
                context = localizedContext,
                result = result,
                fallbackErrorMessage = ViewerHostBridge.getString(localizedContext, ViewerHostStringKey.OUTFITS_ACTION_FAILED),
            ) { ok -> ok.toUserMessage() }
        },
        formatSwitchOutcomeSummary = { outcome ->
            val localizedContext = LocalizedContextProvider.wrap(app)
            if (outcome.hasPartialFailures) {
                ViewerHostBridge.getString(
                    localizedContext,
                    ViewerHostStringKey.ROLEPLAY_PERSONA_SWITCH_PARTIAL,
                    outcome.persona.displayName,
                    outcome.failures.joinToString("; ") { it.toUiText().asString(localizedContext) },
                )
            } else {
                ViewerHostBridge.getString(
                    localizedContext,
                    ViewerHostStringKey.ROLEPLAY_PERSONA_SWITCH_DONE,
                    outcome.persona.displayName,
                )
            }
        },
        onSwitchOutcomePublished = { outcome, summary ->
            if (outcome.hasPartialFailures) {
                session.postErrorNotice(message = summary, expectedUserError = true)
            } else {
                session.appendSystemMessage(summary)
            }
        },
        loadPersonas = { avatarId, gridScope ->
            prefs.loadRoleplayPersonas(avatarId, gridScope)
        },
        savePersonas = { avatarId, state, gridScope ->
            prefs.saveRoleplayPersonas(
                avatarId = avatarId,
                state = state,
                gridScope = gridScope,
            )
        },
        resolveAvatarId = ::resolveRoleplayAvatarId,
        resolveGridScope = { activeGridCacheKey.value },
        syncChatOutboundOptions = ::syncChatOutboundOptionsToSession,
    )
    val roleplayPersonaAccountScope: StateFlow<RoleplayPersonaSessionScope?> = roleplayController.accountScope
    val roleplayPersonas: StateFlow<List<RoleplayPersona>> = roleplayController.roleplayPersonas
    val activeRoleplayPersonaId: StateFlow<String?> = roleplayController.activeRoleplayPersonaId
    val roleplayOocMode: StateFlow<Boolean> = roleplayController.roleplayOocMode
    val roleplayOocStyle: StateFlow<OocBracketStyle> = roleplayController.roleplayOocStyle
    val localChatRange: StateFlow<LocalChatRange> = roleplayController.localChatRange
    val roleplaySwitchStatus: StateFlow<String?> = roleplayController.roleplaySwitchStatus
    internal val groupChatHydratedForSession = java.util.concurrent.atomic.AtomicBoolean(false)
    internal val aoLock = Any()
    internal val aoController = ClientAoController()
    internal val pendingExternalAoAnimDecodes: MutableSet<UUID> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    internal val _aoMouselookActive = MutableStateFlow(false)
    val aoProfile = MutableStateFlow(AoProfile())
    val aoRuntime = MutableStateFlow(AoRuntimeState())
    internal val poseStandLock = Any()
    internal val poseStandController = PoseStandController(
        initialStance = PoseStandStance.fromId(prefs.poseStandSelectedStance),
        initialAutoStand = prefs.poseStandAutoStand,
    )
    internal val _poseStandState = MutableStateFlow(poseStandController.state)
    val poseStandState: StateFlow<PoseStandState> = _poseStandState.asStateFlow()
    internal val tryOnSandboxController = TryOnSandboxController(
        gateway = object : TryOnSandboxGateway {
            override fun captureSnapshot(): app.linkpoint.core.TryOnOutfitSnapshot = session.captureTryOnSnapshot(resolveSelfAvatarComplexity())

            override fun computeDiff(
                baseline: app.linkpoint.core.TryOnOutfitSnapshot,
            ): app.linkpoint.core.TryOnOutfitDiff = session.computeTryOnDiff(baseline, resolveSelfAvatarComplexity())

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

    /** Live in-memory Try-On Sandbox session state, or null when no try-on session is active. */
    val tryOnSession: StateFlow<TryOnSessionState?> = tryOnSandboxController.session

    /** Post-session filing or trash-demo handoff state emitted after Keep & File or full Revert. */
    val tryOnHandoff: StateFlow<TryOnPostSessionHandoff?> = tryOnSandboxController.handoff

    internal val crowdDietController = CrowdDietController(
        gateway = object : CrowdDietGateway {
            override fun isConnected(): Boolean = session.state.value == ConnectionState.CONNECTED

            override fun isTryOnSessionActive(): Boolean = tryOnSandboxController.session.value != null

            override fun captureSnapshot(
                complexityReport: AvatarComplexityReport?,
            ): app.linkpoint.core.TryOnOutfitSnapshot = session.captureTryOnSnapshot(complexityReport ?: resolveSelfAvatarComplexity())

            override fun resolveComplexity(): AvatarComplexityReport? = resolveSelfAvatarComplexity()

            override fun isDetachBlockedByRlva(
                itemId: UUID?,
                localId: Long?,
                pointId: Int,
            ): String? = session.checkCrowdDietDetachRlva(itemId = itemId, localId = localId, pointId = pointId)

            override suspend fun shedAttachments(
                targets: List<app.linkpoint.core.CrowdDietDetachTarget>,
            ): app.linkpoint.core.CrowdDietDetachBatchResult = session.shedAttachmentsForCrowdDietResult(targets)

            override suspend fun restoreShedAttachments(
                snapshot: app.linkpoint.core.TryOnOutfitSnapshot,
                shedItemIds: Set<UUID>,
            ): app.linkpoint.core.TryOnRevertResult = session.revertToTryOnSnapshotResult(
                snapshot = snapshot,
                onlyRestoreAttachmentIds = shedItemIds,
            )
        },
    )

    /** Live strictly-in-memory Crowd Diet session state. */
    val crowdDietState: StateFlow<CrowdDietSessionState> = crowdDietController.state

    internal val boxUnpackCoordinator = BoxUnpackCoordinator(
        scope = scope,
        gateway = object : BoxUnpackGateway {
            override fun isConnected(): Boolean = session.state.value == ConnectionState.CONNECTED
            override fun selfId(): UUID? = session.selfId
            override fun activeGroupId(): UUID? = session.activeGroupId.value
            override fun sceneSnapshot(): List<SimObject> = session.scene.snapshot()
            override fun objectProperties(): Map<UUID, ObjectPropertiesInfo> = session.objectProperties.value
            override fun taskInventoryStates(): Map<UUID, TaskInventoryLoadState> = session.taskInventoryStates.value
            override fun taskInventories(): Map<UUID, List<TaskInventoryItem>> = session.taskInventories.value
            override val inventoryDeliveries get() = session.inventoryDeliveries
            override fun folderItemIds(folderId: UUID): Set<UUID> = session.inventory.value.items[folderId].orEmpty().mapTo(HashSet()) { it.id }
            override fun resolveInventoryItem(item: InventoryItem): InventoryItem = session.inventory.value.resolveItem(item)
            override fun isWritableUnpackParent(item: InventoryItem): Boolean = isWritableUnpackParentFolder(session.inventory.value, item)
            override fun receivedItemsOrObjectsFolderId(): UUID = resolvePersonalUnpackFallbackFolderId(
                session.inventory.value,
                session.receivedItemsOrObjectsFolderId(),
            )
            override fun objectsFolderId(): UUID? = session.inventory.value.personalSystemFolderId(6)
                ?: session.inventory.value.rootId
            override fun canRez(): Boolean = !rlvaEnabled.value || session.rlva.canRez()
            override fun canOpenInventory(): Boolean = !rlvaEnabled.value || session.rlva.canOpenInventory()
            override fun canEditObject(localId: Long, objectId: UUID?): Boolean = !rlvaEnabled.value ||
                session.canEditObjectByRlva(localId = localId, objectId = objectId, rlvaEnabled = rlvaEnabled.value)
            override fun rezInventoryItem(item: InventoryItem): Vec3 = session.rezInventoryItem(item)
            override fun inspectObject(localId: Long) = session.inspectObject(localId)
            override fun requestTaskInventory(localId: Long) = session.requestTaskInventory(localId)
            override suspend fun createInventoryFolderAsync(parentId: UUID, name: String): UUID = session.createInventoryFolderAsync(parentId, name)
            override suspend fun removeInventoryFolderAsync(folderId: UUID) = session.removeInventoryFolderAsync(folderId)
            override fun captureTaskInventoryTransferFence(localId: Long, objectId: UUID) = session.captureTaskInventoryTransferFence(localId, objectId)
            override fun copyTaskInventoryToFolder(localId: Long, folderId: UUID, itemId: UUID) = session.copyTaskInventoryToFolder(localId, folderId, itemId)
            override suspend fun fetchInventoryFolder(folderId: UUID, force: Boolean) = session.fetchInventoryFolder(folderId, force = force)
            override fun sceneContext(): BoxUnpackSceneContext? {
                if (!isConnected()) return null
                val agent = session.selfId ?: return null
                val sessionId = session.currentSessionId ?: return null
                val handle = session.region.value?.handle?.takeIf { it != 0L } ?: return null
                return BoxUnpackSceneContext(agent, sessionId, handle)
            }

            override fun takeObjectIfCurrent(localId: Long, fullId: UUID, context: BoxUnpackSceneContext): Boolean = session.takeObjectIfCurrent(localId, fullId, context.agentId, context.sessionId, context.regionHandle)
            override suspend fun wearFolderOutfitItemsResult(folderId: UUID): OutfitActionResult = session.wearFolderOutfitItemsResult(folderId)
            override suspend fun tryOnFolderOutfitItemsResult(folderId: UUID, demoName: String): OutfitActionResult = tryOnSandboxController.tryOnFolder(folderId, demoName) {
                session.wearFolderOutfitItemsResult(folderId)
            }
        },
        messages = BoxUnpackMessages(
            unpackedItemFallback = { ViewerHostBridge.getString(app, ViewerHostStringKey.UNPACK_FALLBACK_ITEM) },
            unpackedObjectFallback = { ViewerHostBridge.getString(app, ViewerHostStringKey.UNPACK_FALLBACK_OBJECT) },
            itemFallback = { ViewerHostBridge.getString(app, ViewerHostStringKey.NOTECARD_ASSET_TYPE_ITEM) },
        ),
        onUnpackSucceeded = {
            playUiSound(UiSoundEffect.INVENTORY_UNPACKED, respectDoNotDisturb = false)
        },
    )
    val unpackProgress: StateFlow<UnpackProgressState> = boxUnpackCoordinator.unpackProgress
    internal val _activeAssetUpload = MutableStateFlow<BackgroundTaskLiveUpdateState.AssetUpload?>(null)
    val activeAssetUpload: StateFlow<BackgroundTaskLiveUpdateState.AssetUpload?> = _activeAssetUpload.asStateFlow()

    fun reportAssetUploadQuoteState(
        quoteState: app.linkpoint.viewer.ui.UploadQuoteState,
        stage: AssetUploadLiveUpdateStage = AssetUploadLiveUpdateStage.UPLOADING,
    ) {
        _activeAssetUpload.value = BackgroundTaskLiveUpdateState.fromUploadQuoteState(quoteState, stage)
    }
    val palette: MutableStateFlow<String> = MutableStateFlow(ViewerHostBridge.resolvePaletteKey(prefs.paletteKey))
    val customTheme: MutableStateFlow<CustomTheme?> = MutableStateFlow(
        CustomThemeJsonCodec.parsePersistedOrNull(
            prefs.customThemeJson,
            ViewerHostBridge.getString(LocalizedContextProvider.wrap(app), ViewerHostStringKey.THEME_STUDIO_NAME_PLACEHOLDER),
        ),
    )
    val layout: MutableStateFlow<String> = MutableStateFlow(ViewerHostBridge.resolveLayoutPackKey(prefs.layoutKey))
    val appLanguageTag: MutableStateFlow<String> = MutableStateFlow(
        AppLocaleController.readInitialTag(app, prefs),
    )
    internal val _shareLanguageWithObjects: MutableStateFlow<Boolean> = MutableStateFlow(
        prefs.shareLanguageWithObjects,
    )
    val shareLanguageWithObjects: StateFlow<Boolean> = _shareLanguageWithObjects.asStateFlow()

    /** Layout pack switcher backed by persisted per-pack panel/slot overrides in [Prefs]. */
    val layoutPackSwitcher: LpLayoutPackSwitcher = LpLayoutPackSwitcher
    val layoutPackController = LayoutPackStateController(
        initialPackKey = layout.value,
        initialPaletteKey = palette.value,
        loadOverrides = { prefs.layoutPackOverrides },
        saveOverrides = { prefs.layoutPackOverrides = it },
        switcher = layoutPackSwitcher,
    )

    /** Active per-pack [LpLayoutState] managed by [LpLayoutPackSwitcher] and persisted via `mergeSave`. */
    val layoutState: StateFlow<LpLayoutState> = layoutPackController.layoutState

    /** Set of panel IDs currently rolled up (shaded) to their titlebar strip in desktop floaters mode. */
    val shadedLayoutPanels: StateFlow<Set<String>> = layoutPackController.shadedPanels

    /** Dynamic-sky IBL flag (design §6): on by default; Settings → Graphics toggles it. */
    val dynamicSkyIbl = MutableStateFlow(prefs.dynamicSkyIbl)

    /** Shadow detail (design §6, E-3 spot shadows): 0 None, 1 Sun/Moon, 2 Sun/Moon + Projectors. */
    val shadowDetail = MutableStateFlow(prefs.shadowDetail)

    /** Glow / bloom (design §6, E-5): the viewer's RenderGlow, on by default. */
    val glowOn = MutableStateFlow(prefs.glowOn)

    /** Projected in-world `llSetText` object hover text overlay toggle (default on). */
    val showHoverText = MutableStateFlow(prefs.showHoverText)

    /** Projected nearby avatar nameplate overlay toggle (default on, gated by RLVa). */
    val showAvatarNameplates = MutableStateFlow(prefs.showAvatarNameplates)
    internal val avatarNameplateSettingsState = ViewerHostNameplateSettingsState(prefs)

    /** Broadcast a neutral forward `(2.5, 0.0, 0.0)` LookAt target instead of live camera focus. */
    val hideLookAtFromOthers = MutableStateFlow(prefs.hideLookAtFromOthers)

    /** Suppress all outgoing `ViewerEffect` `EffectLookAt` packets. */
    val dontSendAnyLookAt = MutableStateFlow(prefs.dontSendAnyLookAt)

    /** Project nearby avatar LookAt targets as color-coded 2D crosshairs over the 3D viewport. */
    val showLookAtCrosshairs = MutableStateFlow(prefs.showLookAtCrosshairs)

    /** Show resident names under projected LookAt crosshairs (gated by Privacy Shield and RLVa). */
    val showLookAtNames = MutableStateFlow(prefs.showLookAtNames)

    /** Hide the resident's own LookAt crosshair reticle. */
    val hideOwnLookAtCrosshair = MutableStateFlow(prefs.hideOwnLookAtCrosshair)

    /** Draw faint dashed sightlines from source avatars to their projected LookAt crosshairs. */
    val showLookAtLines = MutableStateFlow(prefs.showLookAtLines)

    /** Projected in-world overhead chat bubbles toggle (default on, gated by RLVa and Privacy Shield). */
    val showChatBubbles = MutableStateFlow(prefs.showChatBubbles)

    /** Opacity (`0.40f..1.00f`) of translucent in-world overhead chat bubbles. */
    val chatBubbleOpacity = MutableStateFlow(prefs.chatBubbleOpacity)

    /** Fade duration in seconds (`5`, `12`, or `20`) for in-world overhead chat bubbles. */
    val chatBubbleFadeSeconds = MutableStateFlow(prefs.chatBubbleFadeSeconds)

    /** Whether speaking scripted in-world objects also display overhead chat bubbles. */
    val showObjectChatBubbles = MutableStateFlow(prefs.showObjectChatBubbles)

    init {
        WorldPicker.configureForTier(deviceTier)
        syncLookAtPrivacyToSession()
    }

    /** 3D and minimap parcel property lines overlay toggle (default off). */
    val showPropertyLines = MutableStateFlow(prefs.showPropertyLines)

    /** 3D and minimap land ownership tint overlay toggle (default off). */
    val showLandOwners = MutableStateFlow(prefs.showLandOwners)

    /** 3D parcel ban-line fence visibility mode (default hidden). */
    val banLineMode = MutableStateFlow(prefs.banLineMode)

    /** Filament anti-aliasing mode (`Off`, `FXAA`, `TAA`, `MSAA 4x`). */
    val antiAliasingMode = MutableStateFlow(prefs.antiAliasingMode)

    /** Filament Screen-Space Ambient Occlusion quality (`Off`, `Low`, `Medium`, `High`). */
    val ssaoQuality = MutableStateFlow(prefs.ssaoQuality)

    /** Filament Screen-Space Reflections toggle (active when Dynamic Sky IBL is also on). */
    val ssrEnabled = MutableStateFlow(prefs.ssrEnabled)

    /** User preference for glTF 2.0 PBR materials and PBR terrain (auto-disabled on Vulkan < 1.2). */
    val pbrMaterialsEnabled = MutableStateFlow(prefs.pbrMaterialsEnabled)

    /** Interior bounce-light level 0..2 (Afterlight study; preset-driven). */
    val bounceLightLevel = MutableStateFlow(prefs.bounceLightLevel)

    /** Adaptive exposure + filmic tonemap (Afterlight study; preset-driven). */
    val adaptiveExposure = MutableStateFlow(prefs.adaptiveExposure)

    /** Firestorm-compatible RLVa toggle — strictly OFF by default. */
    val rlvaEnabled = MutableStateFlow(prefs.rlvaEnabled)

    /** Opt-in Lovense Standard API local bridge configuration — strictly OFF by default. */
    val lovenseConfig = MutableStateFlow(prefs.loadLovenseConfig())
    val lovenseStatus: StateFlow<LovenseStatusSnapshot> get() = session.lovenseStatus

    /** Firestorm-compatible LSL Client Bridge configuration and live connection status. */
    val lslBridgeConfig = MutableStateFlow(prefs.loadLslBridgeConfig())
    val lslBridgeStatus: StateFlow<LslBridgeStatusSnapshot> get() = session.lslBridgeStatus

    /** Policy controlling which object owners may issue RLVa `@commands` — defaults to [RlvaOwnerVerificationMode.OWNER_ONLY]. */
    val rlvaOwnerVerificationMode = MutableStateFlow(prefs.rlvaOwnerVerificationMode)

    /** User-configured allowlist of trusted foreign owner UUIDs for [RlvaOwnerVerificationMode.TRUSTED_OWNERS]. */
    val rlvaTrustedOwners = MutableStateFlow(prefs.loadRlvaTrustedOwners())

    /** Grid-scoped RLVa command category trust policy and preset profile. */
    val rlvaTrustPolicy = MutableStateFlow(prefs.loadRlvaTrustPolicy())

    /** Configurable GPU texture VRAM budget in MB (default 256 MB). */
    val vramBudgetMb = MutableStateFlow(prefs.vramBudgetMb)

    /** Maximum decoded texture dimension in pixels ({128, 256, 512, 1024}, capped by memory tier). */
    val maxTextureDimension = MutableStateFlow(textures.maxDimension)

    /** Max Avatar Complexity (ARC) before JellyDoll silhouette fallback (default 120,000). */
    val maxAvatarComplexity = MutableStateFlow(prefs.maxAvatarComplexity)

    /** Max nearby full-detail non-impostor avatars (`-1` = Auto, `0` = Unlimited, `1..65` = numeric cap). */
    val maxNonImpostorAvatars = MutableStateFlow(prefs.maxNonImpostorAvatars)

    /** Avatar physics simulation detail (`0f..1f`, matching SL `RenderAvatarPhysicsLODFactor`). */
    val avatarPhysicsDetail = MutableStateFlow(prefs.avatarPhysicsDetail)

    /** Always render friends in full detail even above the global ARC ceiling (default false). */
    val alwaysShowFriends = MutableStateFlow(prefs.alwaysShowFriends)

    /** Hide all non-self, non-friend avatars and their non-HUD body attachments locally (default false). */
    val renderFriendsOnly = MutableStateFlow(prefs.renderFriendsOnly)

    /** Per-avatar JellyDoll / Always-Render override records with optional cached display names (persisted in [Prefs], LRU-bounded to 500). */
    val avatarOverrideRecords = MutableStateFlow<Map<UUID, AvatarOverrideRecord>>(prefs.loadAvatarOverrideRecords())

    /** Per-avatar JellyDoll / Always-Render overrides (persisted in [Prefs], LRU-bounded to 500). */
    val avatarOverrides = MutableStateFlow<Map<UUID, AvatarRenderOverride>>(
        avatarOverrideRecords.value.mapValues { it.value.override },
    )

    /**
     * Client-side Asset Blacklist store tracking session-only temporary derenders and
     * per-account/grid persisted permanent blacklist entries.
     */
    val assetBlacklistStore = AssetBlacklistStore(
        initialPermanent = prefs.loadAssetBlacklist(activeAccountKey(), legacyActiveAccountKey()),
    ).also {
        assetBlacklistStoreRef = it
        mediaDomainFilterStore.loadPermanent(
            rules = prefs.loadMediaFilterRules(activeAccountKey(), legacyActiveAccountKey()),
            clearSession = false,
        )
    }

    /** Reactive Asset Blacklist snapshot observed by Filament/GLES renderers and AssetBlacklistScreen. */
    val assetBlacklist: StateFlow<AssetBlacklistSnapshot> = assetBlacklistStore.state

    /** Unified rolling-window GriefGuard anomaly detector writing session-only temporary quarantines. */
    val griefGuard = GriefGuardCoordinator(
        blacklistStore = assetBlacklistStore,
        selfAvatarIdProvider = { session.selfId },
        regionNameProvider = { session.region.value?.name?.takeIf { it.isNotBlank() } ?: lastKnownRegionName ?: "—" },
        regionIdProvider = { session.region.value?.regionId },
        nameResolver = { session.knownName(it) },
        initialAntiSpamConfig = currentAntiSpamConfig(),
    ).also {
        soundControllerRef?.setGriefGuard(it)
        session.griefGuard = it
    }

    /** Reactive GriefGuard incident and quarantine state observed by WorldScreen overlays and tray. */
    val griefGuardState: StateFlow<GriefGuardState> = griefGuard.state

    /** Reactive communication anti-spam preferences synchronized with [griefGuard]. */
    val antiSpamEnabled = MutableStateFlow(prefs.antiSpamEnabled)
    val antiSpamEventThreshold = MutableStateFlow(prefs.antiSpamEventThreshold)
    val antiSpamWindowSeconds = MutableStateFlow(prefs.antiSpamWindowSeconds)
    val antiSpamNewlineCap = MutableStateFlow(prefs.antiSpamNewlineCap)
    val antiSpamIncludeOwnObjects = MutableStateFlow(prefs.antiSpamIncludeOwnObjects)

    /** OpenXR-ready stereoscopic side-by-side preview toggle. */
    val stereoPreviewEnabled = MutableStateFlow(prefs.stereoPreviewEnabled)

    /** Hardware GPU bone skinning toggle (default on). */
    val gpuSkinningEnabled = MutableStateFlow(prefs.gpuSkinningEnabled)

    /** Sun/Moon shadow map resolution multiplier (0.5x..1.5x). */
    val shadowResolutionScale = MutableStateFlow(prefs.shadowResolutionScale)

    /** 3D viewport draw distance in meters (64..256m). */
    val drawDistanceMeters = MutableStateFlow(prefs.drawDistanceMeters)

    /** Maximum rendered objects in the 3D viewport (300..2000). */
    val maxDrawnObjects = MutableStateFlow(prefs.maxDrawnObjects)

    /** Mesh Level-of-Detail bias factor (0.5x..2.0x). */
    val lodFactor = MutableStateFlow(prefs.lodFactor)

    /** Filament GPU-timed dynamic resolution scaling toggle. */
    val dynamicResolutionEnabled = MutableStateFlow(prefs.dynamicResolutionEnabled)

    /** Battery Saver mode: reduces 3D render resolution and caps framerate to 30 FPS. */
    val batterySaverEnabled = MutableStateFlow(prefs.batterySaverEnabled)

    /** V-Sync & frame pacing mode (Adaptive, Strict, Low Latency). */
    val vsyncMode = MutableStateFlow(VSyncMode.byKey(prefs.vsyncModeKey))

    val _frameRateCap = MutableStateFlow(FrameRateCap.byKey(prefs.frameRateCapKey))

    /** Decoupled user frame-rate cap (Auto, 24, 30, 45, 60 FPS). */
    val frameRateCap: StateFlow<FrameRateCap> = _frameRateCap.asStateFlow()

    /** Predictive frustum mipmap preloading toggle (preloads low-res mipmaps before viewport entry). */
    val predictiveTexturePreloading = MutableStateFlow(prefs.predictiveTexturePreloading)

    /** Keep the 3D World scene warm in background when swapping to Chat/IM/Map/More tabs. */
    val keepWorldSceneInBackground = MutableStateFlow(prefs.keepWorldSceneInBackground)

    internal val _worldTabActive = MutableStateFlow(false)

    /** True while the user is actively viewing the 3D World tab (including Split Cockpit). */
    val worldTabActive: StateFlow<Boolean> = _worldTabActive.asStateFlow()

    fun setWorldTabActive(active: Boolean) {
        _worldTabActive.value = active
    }

    internal val _releaseParkedWorldSignal = MutableStateFlow(0L)

    /** Monotonic signal incremented when aggressive memory pressure should unmount a parked World viewport. */
    val releaseParkedWorldSignal: StateFlow<Long> = _releaseParkedWorldSignal.asStateFlow()

    /**
     * Configurable grace period before unmounting the 3D viewport and running constrained aggressive trim
     * after the app enters the background. Defaults to 10s, aligned with `AgentPause` background throttling.
     */
    var backgroundWorldTeardownGraceMs: Long = DEFAULT_BACKGROUND_WORLD_TEARDOWN_GRACE_MS

    private val backgroundWorldTeardownLock = Any()
    private var backgroundWorldTeardownJob: Job? = null

    private val _backgroundWorldTeardownActive = MutableStateFlow(false)

    /**
     * True once the app has remained in the background past [backgroundWorldTeardownGraceMs] with
     * [keepWorldSceneInBackground] disabled, signaling `Root` to unmount `worldViewport`.
     */
    val backgroundWorldTeardownActive: StateFlow<Boolean> = _backgroundWorldTeardownActive.asStateFlow()

    /** Opt-in Android Picture-in-Picture toggle (Settings → Graphics, default off). */
    val pictureInPictureEnabled = MutableStateFlow(prefs.pictureInPictureEnabled)

    private val _isInPictureInPictureMode = MutableStateFlow(false)

    /** True while [MainActivity] is currently displayed in an Android Picture-in-Picture window. */
    val isInPictureInPictureMode: StateFlow<Boolean> = _isInPictureInPictureMode.asStateFlow()

    /** Lumiya-style auto-reconnect: re-login at last location after an unexpected disconnect. */
    val autoReconnect = MutableStateFlow(prefs.autoReconnect)

    /** User-selected foreground simulator UDP bandwidth cap in kbps (`500..10000`, default `1500`). */
    val maxBandwidthKbps = MutableStateFlow(prefs.maxBandwidthKbps)
    val syncAndroidDndToBusy = MutableStateFlow(prefs.syncAndroidDndToBusy)
    val notifyPrivateIm = MutableStateFlow(prefs.notifyPrivateIm)
    val notifyVipFriendIm = MutableStateFlow(prefs.notifyVipFriendIm)
    val notifyGroupChat = MutableStateFlow(prefs.notifyGroupChat)
    val notifyLocalChat = MutableStateFlow(prefs.notifyLocalChat)
    val notifyInventoryOffers = MutableStateFlow(prefs.notifyInventoryOffers)
    val notifyWorldAlerts = MutableStateFlow(prefs.notifyWorldAlerts)
    val notifyRadarAlerts = MutableStateFlow(prefs.notifyRadarAlerts)
    val notifyMcpApprovals = MutableStateFlow(prefs.notifyMcpApprovals)
    val notifyEventReminders = MutableStateFlow(prefs.notifyEventReminders)
    val radarAlertChatRange = MutableStateFlow(prefs.radarAlertChatRange)
    val radarAlertDrawDistance = MutableStateFlow(prefs.radarAlertDrawDistance)
    val radarAlertRegion = MutableStateFlow(prefs.radarAlertRegion)
    val radarAlertLocalChat = MutableStateFlow(prefs.radarAlertLocalChat)
    val radarAlertToast = MutableStateFlow(prefs.radarAlertToast)
    val radarAlertSound = MutableStateFlow(prefs.radarAlertSound)
    val friendPresenceToast = MutableStateFlow(prefs.friendPresenceToast)
    val friendPresenceLocalChat = MutableStateFlow(prefs.friendPresenceLocalChat)
    val friendPresenceSound = MutableStateFlow(prefs.friendPresenceSound)
    val notifyIncomingVoiceCalls = MutableStateFlow(prefs.notifyIncomingVoiceCalls)
    val notifyMissedVoiceCalls = MutableStateFlow(prefs.notifyMissedVoiceCalls)
    val notifyAppUpdates = MutableStateFlow(prefs.notifyAppUpdates)
    val notifyChatBubbles = MutableStateFlow(prefs.notifyChatBubbles)
    val keywordAlertConfig = MutableStateFlow(prefs.loadKeywordAlertConfig())

    @Volatile
    private var cachedKeywordMatcherKey: Pair<KeywordAlertConfig, String?>? = null

    @Volatile
    private var cachedKeywordMatcher: KeywordAlertMatcher? = null

    /** Returns a cached, precompiled [KeywordAlertMatcher] for the active config and avatar name. */
    fun currentKeywordMatcher(): KeywordAlertMatcher {
        val cfg = keywordAlertConfig.value
        val avatarName = session.selfName
        val key = cfg to avatarName
        val existing = cachedKeywordMatcher
        if (existing != null && cachedKeywordMatcherKey == key) {
            return existing
        }
        val compiled = KeywordAlertMatcher.compile(cfg, avatarName)
        cachedKeywordMatcherKey = key
        cachedKeywordMatcher = compiled
        return compiled
    }

    /** Optional auto-send after voice dictation completes in WorldChatBar (default off). */
    val autoSendDictatedChat = MutableStateFlow(prefs.autoSendDictatedChat)

    /** Play avatar typing animation (`ANIM_AGENT_TYPE` or client AO `TYPING` slot) while typing in local chat (default on). */
    val playTypingAnimation = MutableStateFlow(prefs.playTypingAnimation)

    /** Broadcast local chat `START_TYPING` / `STOP_TYPING` indicators to nearby residents (default on). */
    val sendLocalTypingIndicators = MutableStateFlow(prefs.sendLocalTypingIndicators)

    /** Send 1-to-1 IM `TYPING_START` / `TYPING_STOP` notifications to the other resident (default on). */
    val sendImTypingIndicators = MutableStateFlow(prefs.sendImTypingIndicators)

    /** Firestorm-compatible bare chat bar command line toggle (default on). */
    val chatBarCommandLineEnabled = MutableStateFlow(prefs.chatBarCommandLineEnabled)

    /** Firestorm-compatible MU* pose expansion (`:` / `:'` -> `/me `) toggle (default on). */
    val chatAllowMuPose = MutableStateFlow(prefs.chatAllowMuPose)

    /** Firestorm-compatible OOC delimiter auto-closing (`((` -> `))`, `[[` -> `]]`) toggle (default on). */
    val chatAutoCloseOoc = MutableStateFlow(prefs.chatAutoCloseOoc)

    /** Firestorm-compatible 1,023-byte UTF-8 outbound message splitting toggle (default on). */
    val chatAutoSplitLongMessages = MutableStateFlow(prefs.chatAutoSplitLongMessages)

    /** Firestorm-compatible live chat auto-replace toggle (default off). */
    val chatAutoReplaceEnabled = MutableStateFlow(prefs.chatAutoReplaceEnabled)

    /** Priority-ordered chat auto-replace lists (index 0 has highest priority). */
    val chatAutoReplaceLists = MutableStateFlow(prefs.loadChatAutoReplaceLists())

    /** Persisted recently used emoji shortcodes (most recent first, capped at [Prefs.MAX_RECENT_EMOJIS]). */
    val recentEmojiShortcodes = MutableStateFlow(prefs.loadChatRecentEmojis())

    val incomingVoiceCallRingtoneUri = MutableStateFlow(
        normalizeNotificationToneUri(
            toneUri = prefs.incomingVoiceCallRingtoneUri,
            systemDefaultUri = runCatching {
                android.media.RingtoneManager.getDefaultUri(android.media.RingtoneManager.TYPE_RINGTONE)?.toString()
            }.getOrNull(),
        ),
    )

    val incomingVoiceCallChannelRevision = MutableStateFlow(prefs.incomingVoiceCallChannelRevision)

    val missedVoiceCallToneUri = MutableStateFlow(
        normalizeNotificationToneUri(prefs.missedVoiceCallToneUri),
    )

    val missedVoiceCallChannelRevision = MutableStateFlow(prefs.missedVoiceCallChannelRevision)

    val appUpdatesToneUri = MutableStateFlow(
        normalizeNotificationToneUri(prefs.appUpdatesToneUri),
    )

    val appUpdatesChannelRevision = MutableStateFlow(prefs.appUpdatesChannelRevision)

    fun syncNotificationChannelRevision(
        channel: BackgroundNotificationChannel,
        revision: Int,
    ) {
        val normalized = revision.coerceAtLeast(1)
        notificationChannelRevisions.update { current ->
            if (current[channel] == normalized) current else current + (channel to normalized)
        }
    }

    fun syncIncomingVoiceCallChannelRevision(revision: Int) {
        incomingVoiceCallChannelRevision.value = revision.coerceAtLeast(
            VoiceCallNotifications.DEFAULT_INCOMING_CALL_CHANNEL_REVISION,
        )
    }

    fun syncMissedVoiceCallChannelRevision(revision: Int) {
        missedVoiceCallChannelRevision.value = revision.coerceAtLeast(
            VoiceCallNotifications.DEFAULT_MISSED_CALL_CHANNEL_REVISION,
        )
    }

    fun syncAppUpdatesChannelRevision(revision: Int) {
        appUpdatesChannelRevision.value = revision.coerceAtLeast(
            UpdateNotifications.DEFAULT_CHANNEL_REVISION,
        )
    }

    /** Loops the user's configured ringtone for foreground incoming voice calls while ducking parcel media. */
    val incomingCallRingtone = IncomingCallRingtoneController(
        context = app,
        audioFocusCoordinator = audioFocusCoordinator,
        policyGate = systemAudioPolicyGate,
        ringtoneUriProvider = { incomingVoiceCallRingtoneUri.value },
        scope = scope,
    )

    /** True while the foreground incoming-call ringtone is actively playing. */
    val isIncomingCallRinging: StateFlow<Boolean> = incomingCallRingtone.isRinging

    /** True when WebRTC voice is connecting/connected, Telecom voice is active, or an incoming call ringtone/focus is active. */
    fun isVoiceOrRingingActive(): Boolean {
        val vs = session.voice.state.value
        return vs == VoiceSessionState.CONNECTING ||
            vs == VoiceSessionState.CONNECTED ||
            voiceTelecomCoordinator.hasActiveTelecomCall.value ||
            incomingCallRingtone.isRinging.value ||
            audioFocusCoordinator.isRingtoneFocusActive
    }

    /** Host-owned notification tone preview controller enforcing OS policy, voice/ringing suppression, and audio focus. */
    val notificationTonePreview = NotificationTonePreviewController(
        context = app,
        scope = scope,
        policyGate = systemAudioPolicyGate,
        audioFocusCoordinator = audioFocusCoordinator,
        isAppInForeground = { appInForeground.value },
        isVoiceOrRingingActive = ::isVoiceOrRingingActive,
    )

    /** Previews the configured notification tone for [channel] under OS policy and focus arbitration. */
    fun previewNotificationTone(channel: BackgroundNotificationChannel): Boolean = notificationTonePreview.preview(notificationToneUris.value[channel])

    /** Previews the configured incoming voice call ringtone under OS policy and focus arbitration. */
    fun previewIncomingVoiceCallRingtone(): Boolean = notificationTonePreview.preview(
        uriString = incomingVoiceCallRingtoneUri.value,
        ringtoneType = android.media.RingtoneManager.TYPE_RINGTONE,
    )

    /** Previews the configured missed voice call notification tone under OS policy and focus arbitration. */
    fun previewMissedVoiceCallTone(): Boolean = notificationTonePreview.preview(missedVoiceCallToneUri.value)

    /** Previews the configured app updates notification tone under OS policy and focus arbitration. */
    fun previewAppUpdatesTone(): Boolean = notificationTonePreview.preview(appUpdatesToneUri.value)

    /** Stops any active notification tone preview and releases its transient focus lease. */
    fun stopNotificationTonePreview() = notificationTonePreview.stop()

    /** Host-owned local inventory sound preview controller enforcing OS policy, voice/ringing suppression, and audio focus. */
    val inventorySoundPreview = InventorySoundPreviewController(
        sounds = sounds,
        stagedDirProvider = { soundController.currentCacheDirectory() },
        scope = scope,
        settings = audioSettings,
        policyGate = systemAudioPolicyGate,
        audioFocusCoordinator = audioFocusCoordinator,
        isAppInForeground = { appInForeground.value },
        isVoiceOrRingingActive = ::isVoiceOrRingingActive,
    )

    internal val silencedIncomingCallId = MutableStateFlow<String?>(null)

    /**
     * True from a background Telecom `onAnswer` until the answered call connects
     * or ends. While set, voice/media syncs keep requesting background microphone
     * promotion instead of demoting it on stale IDLE snapshots taken while
     * credential resolution is still in flight.
     */
    @Volatile
    internal var backgroundTelecomPromotionPending = false

    /** True once the Telecom-answer accept attempt has finished (see above). */
    @Volatile
    internal var backgroundTelecomPromotionAcceptCompleted = false

    @Volatile
    internal var backgroundTelecomPromotionLabel: String? = null

    internal fun clearBackgroundTelecomPromotion() {
        backgroundTelecomPromotionPending = false
        backgroundTelecomPromotionAcceptCompleted = false
        backgroundTelecomPromotionLabel = null
    }

    internal fun isLiveVoiceSession(
        voiceState: VoiceSessionState,
        voiceContinuityActive: Boolean,
    ): Boolean = voiceState == VoiceSessionState.CONNECTING ||
        voiceState == VoiceSessionState.CONNECTED ||
        voiceContinuityActive

    val notificationToneUris = MutableStateFlow(
        BackgroundNotificationChannel.entries.associateWith { ch ->
            normalizeNotificationToneUri(prefs.notificationToneUri(ch.channelId))
        },
    )

    val notificationChannelRevisions = MutableStateFlow(
        BackgroundNotificationChannel.entries.associateWith { ch ->
            prefs.notificationChannelRevision(ch.channelId)
        },
    )

    val dndOverrideLostChannelIds = MutableStateFlow(prefs.dndOverrideLostChannelIds())

    private val _notificationPermissionVersion = MutableStateFlow(0)
    internal val parcelAudioLocaleRefresh = MutableStateFlow(0)

    /** Increments whenever an in-app POST_NOTIFICATIONS prompt completes so Settings refreshes immediately. */
    val notificationPermissionVersion: StateFlow<Int> = _notificationPermissionVersion.asStateFlow()

    fun hasRequestedNotificationPermission(): Boolean = prefs.notificationPermissionRequested

    fun markNotificationPermissionRequested() {
        prefs.notificationPermissionRequested = true
    }

    fun onNotificationPermissionResult(granted: Boolean) {
        prefs.notificationPermissionRequested = true
        _notificationPermissionVersion.value += 1
        if (granted) {
            enqueueToneRotation(CHANNEL_REGISTRATION_QUEUE_KEY) {
                backgroundNotifications.ensureChannelsRegistered()
            }
        }
    }

    fun hasRequestedMicrophonePermission(): Boolean = prefs.microphonePermissionRequested

    fun markMicrophonePermissionRequested() {
        prefs.microphonePermissionRequested = true
    }

    fun hasRequestedCameraPermission(): Boolean = prefs.cameraPermissionRequested

    fun markCameraPermissionRequested() {
        prefs.cameraPermissionRequested = true
    }

    /** Hold a Wi-Fi lock while connected (`keep_wifi_on`, default on). */
    val keepWifiOn = MutableStateFlow(prefs.keepWifiOn)

    /** Android 17 Handoff (Continue On) toggle (`android_handoff_enabled`, default on). */
    val androidHandoffEnabled = MutableStateFlow(prefs.androidHandoffEnabled)

    /** Opt-in local-network session release during Android 17 Handoff (default off). */
    val localHandoffReleaseEnabled = MutableStateFlow(prefs.localHandoffReleaseEnabled)

    internal val _pendingHandoffSession = MutableStateFlow<PendingHandoffSession?>(null)

    /** Incoming Android 17 Handoff context awaiting login completion on the receiving device. */
    val pendingHandoffSession: StateFlow<PendingHandoffSession?> = _pendingHandoffSession.asStateFlow()

    private val handoffServerLock = Any()
    private var activeLocalHandoffServer: LocalHandoffSourceServer? = null
    internal val localHandoffCoordinator: LocalHandoffCoordinator by lazy {
        LocalHandoffCoordinator(discoverer = AndroidNsdHandoffDiscoverer(app))
    }

    /** Manages scoped Wi-Fi and bounded-timeout partial wake locks for session resilience. */
    val powerAndWifiLocks: PowerAndWifiLockManager = PowerAndWifiLockManager.create(app)

    internal data class PrimaryKeepaliveInputs(
        val state: ConnectionState,
        val agentPaused: Boolean,
        val online: Boolean,
        val autoReconnectState: AutoReconnectState,
        val inForeground: Boolean,
    )

    internal data class KeepaliveSyncInputs(
        val state: ConnectionState,
        val agentPaused: Boolean,
        val online: Boolean,
        val autoReconnectState: AutoReconnectState,
        val inForeground: Boolean,
    )

    /** Drives bounded AlarmManager wakeup heartbeats while background-paused and online. */
    val backgroundKeepaliveScheduler: BackgroundKeepaliveScheduler = BackgroundKeepaliveScheduler(
        scope = scope,
        alarmBackend = AndroidBackgroundKeepaliveAlarmBackend(app),
        connectionStateProvider = {
            resolveEffectiveKeepaliveConnectionState(
                primaryState = session.state.value,
                companionState = companionSessionManager.effectiveConnectionState(),
            )
        },
        isAgentPausedProvider = { isEffectiveAgentPaused() },
        isOnlineProvider = { networkMonitor.isOnline.value },
        autoReconnectStateProvider = {
            resolveEffectiveAutoReconnectState(
                primaryState = autoReconnectController.state.value,
                companionState = companionSessionManager.companionAutoReconnectState.value,
            )
        },
        isInForegroundProvider = { session.inForeground.value },
        withWakeLock = { reason, timeoutMs, block ->
            powerAndWifiLocks.withWakeLock(reason, timeoutMs) {
                block()
            }
        },
        onHeartbeat = {
            coroutineScope {
                val primaryState = session.state.value
                if (primaryState != ConnectionState.DISCONNECTED && primaryState != ConnectionState.LOGGING_OUT) {
                    val _ = launch {
                        try {
                            session.onBackgroundHeartbeatAndFlush(timeoutMs = BACKGROUND_KEEPALIVE_WORK_TIMEOUT_MS)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Throwable) {
                            // Isolate primary heartbeat failures so companion heartbeats still flush.
                        }
                    }
                }
                val _ = launch {
                    companionSessionManager.onBackgroundHeartbeatAndFlush(
                        timeoutMs = BACKGROUND_KEEPALIVE_WORK_TIMEOUT_MS,
                    )
                }
            }
        },
        wakeAutoReconnect = {
            coroutineScope {
                val _ = launch {
                    val _ = autoReconnectController.wakeScheduledBackoffAndAwait(
                        timeoutMs = BACKGROUND_KEEPALIVE_WORK_TIMEOUT_MS,
                    )
                }
                val _ = launch {
                    val _ = companionSessionManager.wakeScheduledAutoReconnectsAndAwait(
                        timeoutMs = BACKGROUND_KEEPALIVE_WORK_TIMEOUT_MS,
                    )
                }
            }
        },
        onPauseTransitionDue = {
            session.completePendingBackgroundPause()
            companionSessionManager.completePendingBackgroundPauseForAll()
        },
        elapsedRealtimeMs = SystemClock::elapsedRealtime,
    )

    /** Live exact-alarm capability and armed scheduling mode for background keepalives. */
    val backgroundKeepaliveExactAlarmState: StateFlow<BackgroundKeepaliveExactAlarmState>
        get() = backgroundKeepaliveScheduler.exactAlarmState

    fun onBackgroundKeepaliveAlarmTriggered(onComplete: () -> Unit = {}) {
        backgroundKeepaliveScheduler.onAlarmTriggered(onComplete)
    }

    fun syncBackgroundKeepalive() {
        backgroundKeepaliveScheduler.sync()
    }

    fun cancelBackgroundKeepalive() {
        backgroundKeepaliveScheduler.cancel()
    }

    /** Shared host-managed monitor for display refresh rate, OS Battery Saver, and thermal throttling. */
    val displayPowerMonitor: DevicePowerDisplayMonitor = DevicePowerDisplayMonitor(app).apply {
        updateAppBatterySaver(prefs.batterySaverEnabled)
    }

    internal val _externalPresentationState = MutableStateFlow(
        ExternalPresentationState(availableDisplays = displayPowerMonitor.externalDisplays.value),
    )

    /** Live dual-display Presentation Theater Mode state observed by MainActivity and WorldScreen. */
    val externalPresentationState: StateFlow<ExternalPresentationState> = _externalPresentationState.asStateFlow()

    private val _activeWorldRenderEngine = MutableStateFlow<WorldRenderEngine?>(null)

    /** Active 3D [WorldRenderEngine] currently mounted by WorldScreen, or null when unmounted. */
    val activeWorldRenderEngine: StateFlow<WorldRenderEngine?> = _activeWorldRenderEngine.asStateFlow()

    internal val _selfAvatarComplexity = MutableStateFlow<AvatarComplexityReport?>(null)

    /**
     * Live evaluated Avatar Rendering Cost (ARC) report for the local resident published by the
     * active 3D renderer (Filament or GLES), or null when no renderer is actively publishing.
     */
    val selfAvatarComplexity: StateFlow<AvatarComplexityReport?> = _selfAvatarComplexity.asStateFlow()

    internal val _nearbyAvatarComplexity = MutableStateFlow<Map<UUID, AvatarComplexityReport>>(emptyMap())

    /**
     * Throttled read-only snapshot of evaluated Avatar Rendering Cost (ARC) reports for nearby
     * avatars published by the active 3D renderer (Filament or GLES), keyed by avatar UUID.
     */
    val nearbyAvatarComplexity: StateFlow<Map<UUID, AvatarComplexityReport>> = _nearbyAvatarComplexity.asStateFlow()

    private val _complexityXRayEnabled = MutableStateFlow(false)

    /** Live viewport Complexity X-Ray toggle showing ARC badges and one-tap triage over nearby avatars. */
    val complexityXRayEnabled: StateFlow<Boolean> = _complexityXRayEnabled.asStateFlow()

    fun setComplexityXRayEnabled(enabled: Boolean) {
        _complexityXRayEnabled.value = enabled
    }

    private val _objectBudgetXRayEnabled = MutableStateFlow(false)

    /** Live viewport 3D Parcel Budget X-Ray toggle showing color+numeric badges over parcel objects. */
    val objectBudgetXRayEnabled: StateFlow<Boolean> = _objectBudgetXRayEnabled.asStateFlow()

    fun setObjectBudgetXRayEnabled(enabled: Boolean) {
        _objectBudgetXRayEnabled.value = enabled
    }

    private val _objectBudgetMetric = MutableStateFlow(ParcelBudgetMetric.LAND_IMPACT)

    /** Active heatmap/ranking metric for Parcel Budget Inspector and 3D Budget X-Ray overlay. */
    val objectBudgetMetric: StateFlow<ParcelBudgetMetric> = _objectBudgetMetric.asStateFlow()

    fun setObjectBudgetMetric(metric: ParcelBudgetMetric) {
        _objectBudgetMetric.value = metric
    }

    fun cycleObjectBudgetMetric() {
        val entries = ParcelBudgetMetric.entries
        val nextIndex = (entries.indexOf(_objectBudgetMetric.value) + 1) % entries.size
        _objectBudgetMetric.value = entries[nextIndex]
    }

    private val _parcelLandResourcesReport =
        MutableStateFlow<Pair<app.linkpoint.core.model.ParcelBudgetScope, LandResourcesReport>?>(null)

    /** Latest fetched LandResourcesReport shared between Parcel Budget Inspector and 3D X-Ray badges. */
    val parcelLandResourcesReport = _parcelLandResourcesReport.asStateFlow()

    fun updateParcelLandResourcesReport(
        scope: app.linkpoint.core.model.ParcelBudgetScope,
        report: LandResourcesReport?,
    ) {
        if (session.currentParcelBudgetScope() == scope) {
            _parcelLandResourcesReport.value = report?.let { scope to it }
        }
    }

    private val _parcelBudgetFocusLocalId = MutableStateFlow<Long?>(null)

    /** Optional object localId highlighted when opening Parcel Budget Inspector from a 3D X-Ray badge. */
    val parcelBudgetFocusLocalId: StateFlow<Long?> = _parcelBudgetFocusLocalId.asStateFlow()

    fun setParcelBudgetFocusLocalId(localId: Long?) {
        _parcelBudgetFocusLocalId.value = localId
    }

    @Volatile
    var residentTextureBytesProvider: ((UUID) -> Long?)? = null

    /** Lock-free lookup of resident GPU texture bytes from the active renderer cache, if attached. */
    fun residentBytesForTexture(id: UUID): Long? = residentTextureBytesProvider?.invoke(id)

    fun updateSelfAvatarComplexity(report: AvatarComplexityReport?) {
        _selfAvatarComplexity.value = report
        if (tryOnSandboxController.session.value != null) {
            tryOnSandboxController.refreshDiff()
        }
    }

    fun updateNearbyAvatarComplexity(reports: Map<UUID, AvatarComplexityReport>) {
        _nearbyAvatarComplexity.value = reports
    }

    /**
     * Extracts only the [ObjectPropertiesInfo] entries belonging to the local avatar's currently
     * attached body and HUD objects from [allProperties]. Used to scope UI observation and
     * complexity evaluation so unrelated region object metadata flushes do not trigger work.
     */
    fun filterLocalAttachmentObjectProperties(
        allProperties: Map<UUID, ObjectPropertiesInfo> = session.objectProperties.value,
    ): Map<UUID, ObjectPropertiesInfo> = filterLocalAttachmentObjectPropertiesImpl(allProperties)

    /**
     * Scoped flow of [ObjectPropertiesInfo] containing only entries for the local avatar's live
     * body and HUD attachments. Emits only when the local avatar's attachments or their metadata
     * actually change, ignoring unrelated region object metadata flushes.
     */
    val localAttachmentObjectProperties: Flow<Map<UUID, ObjectPropertiesInfo>> by lazy {
        combine(
            session.scene.selfAttachmentRevision,
            session.objectProperties,
        ) { _, allProps ->
            filterLocalAttachmentObjectProperties(allProps)
        }.distinctUntilChanged()
    }

    /**
     * Resolves the local resident's [AvatarComplexityReport], preferring the live renderer report
     * when it matches the current scene's body attachments and falling back to evaluating
     * [AvatarComplexity.evaluate] directly against `session.scene` (using any cached decoded mesh
     * triangle counts from [meshes]) when no 3D renderer is actively publishing or when attachments
     * changed while the 3D view was paused.
     */
    fun resolveSelfAvatarComplexity(
        rendererReport: AvatarComplexityReport? = _selfAvatarComplexity.value,
        localAttachmentProps: Map<UUID, ObjectPropertiesInfo>? = null,
    ): AvatarComplexityReport? = resolveSelfAvatarComplexityImpl(rendererReport, localAttachmentProps)

    fun registerActiveWorldRenderEngine(engine: WorldRenderEngine?) {
        val previous = _activeWorldRenderEngine.value
        if (previous != null && previous !== engine) {
            previous.onSelfComplexityUpdated = null
            previous.onNearbyComplexityUpdated = null
        }
        engine?.pocketModeEnabled = _pocketModeEnabled.value
        _activeWorldRenderEngine.value = engine
        if (engine != null) {
            engine.onSelfComplexityUpdated = ::updateSelfAvatarComplexity
            _selfAvatarComplexity.value = engine.selfComplexityReport()
            engine.onNearbyComplexityUpdated = ::updateNearbyAvatarComplexity
            @Suppress("USELESS_ELVIS")
            _nearbyAvatarComplexity.value = engine.nearbyComplexityReports() ?: emptyMap()
        } else {
            _selfAvatarComplexity.value = null
            _nearbyAvatarComplexity.value = emptyMap()
        }
        if (engine == null || !engine.supportsExternalPresentationDisplay) {
            _externalPresentationState.update { current ->
                if (current.theaterModeEnabled) {
                    ExternalPresentationPolicy.setTheaterModeEnabled(current, enabled = false)
                } else {
                    current
                }
            }
        }
    }

    fun unregisterActiveWorldRenderEngine(engine: WorldRenderEngine) {
        if (_activeWorldRenderEngine.value === engine) {
            registerActiveWorldRenderEngine(null)
        }
    }

    fun setTheaterModeEnabled(
        enabled: Boolean,
        displayId: Int? = null,
    ) {
        if (enabled) {
            val fresh = displayPowerMonitor.refreshExternalDisplays()
            _externalPresentationState.update { current ->
                val synced = ExternalPresentationPolicy.onAvailableDisplaysChanged(current, fresh)
                ExternalPresentationPolicy.setTheaterModeEnabled(synced, enabled = true, preferredDisplayId = displayId)
            }
        } else {
            _externalPresentationState.update { current ->
                ExternalPresentationPolicy.setTheaterModeEnabled(current, enabled = false)
            }
        }
    }

    fun toggleTheaterMode() {
        val current = _externalPresentationState.value
        setTheaterModeEnabled(enabled = !current.theaterModeEnabled)
    }

    fun setExternalDisplayShowWornHuds(show: Boolean) {
        _externalPresentationState.update { current ->
            if (current.showWornHudsOnExternalDisplay == show) {
                current
            } else {
                current.copy(showWornHudsOnExternalDisplay = show)
            }
        }
    }

    fun updateExternalPresentationSurfaceReady(
        ready: Boolean,
        widthPx: Int = 0,
        heightPx: Int = 0,
    ) {
        _externalPresentationState.update { current ->
            ExternalPresentationPolicy.onSurfaceReadyChanged(current, ready, widthPx, heightPx)
        }
    }

    fun onExternalPresentationDismissed(displayId: Int? = null) {
        _externalPresentationState.update { current ->
            ExternalPresentationPolicy.onPresentationDismissed(current, displayId)
        }
    }

    /** Counted UI Activity tracker decoupling session persistence from Activity lifecycles. */
    val lifecycleTracker: SessionLifecycleTracker = SessionLifecycleTracker(
        onTransition = { visible -> onAppForegroundChanged(visible) },
        onUiAudioSurfaceTransition = { active -> onUiAudioSurfaceChanged(active) },
    )
    val visibleActivityCount: StateFlow<Int> = lifecycleTracker.visibleActivityCount

    /** True while at least one UI Activity is started; message notifications post only when false. */
    val appInForeground: StateFlow<Boolean> = lifecycleTracker.appInForeground

    /** True while either full-viewer foreground or at least one floating bubble window is active. */
    val uiAudioSurfaceActive: StateFlow<Boolean> = lifecycleTracker.uiAudioSurfaceActive

    internal val autoReconnectController = AutoReconnectController(
        scope = scope,
        networkMonitor = networkMonitor,
        maxAttempts = ReconnectBackoff.MAX_ATTEMPTS,
        baseDelayMs = ReconnectBackoff.BASE_DELAY_MS,
        maxDelayMs = ReconnectBackoff.MAX_DELAY_MS,
        delayCalculator = { attempt -> ReconnectBackoff.computeDelayMs(attempt - 1) },
        monotonicClock = SystemClock::elapsedRealtime,
    )

    /** Observable bounded exponential-backoff auto-reconnect state for UI banners and ViewerService. */
    val autoReconnectState: StateFlow<AutoReconnectState> = autoReconnectController.state

    /** Channel-separated, InboxStyle background notification manager with deep-link routing. */
    val backgroundNotifications = BackgroundNotificationManager(
        context = app,
        session = session,
        scope = scope,
        appInForeground = appInForeground,
        notifyPrivateIm = notifyPrivateIm,
        notifyGroupChat = notifyGroupChat,
        notifyLocalChat = notifyLocalChat,
        notifyInventoryOffers = notifyInventoryOffers,
        notifyWorldAlerts = notifyWorldAlerts,
        channelConfigProvider = { channel ->
            BackgroundNotificationChannelConfig(
                revision = notificationChannelRevisions.value[channel] ?: prefs.notificationChannelRevision(channel.channelId),
                toneUri = notificationToneUris.value[channel],
            )
        },
        notifyChatBubbles = notifyChatBubbles,
        notifyRadarAlerts = notifyRadarAlerts,
        keywordMatcherProvider = ::currentKeywordMatcher,
        sessionScopeProvider = ::activeDirectReplySessionScope,
        isRadarImportanceMigrated = { prefs.notifyRadarImportanceMigrated },
        markRadarImportanceMigrated = { prefs.notifyRadarImportanceMigrated = true },
        onChannelRevisionUpdated = { channel, nextRevision ->
            prefs.setNotificationChannelRevision(channel.channelId, nextRevision)
            notificationChannelRevisions.update { it + (channel to nextRevision) }
        },
        onDndOverrideLost = ::recordDndOverrideLostChannelIds,
        isGroupMuted = { isGroupMuted(it) },
        ioDispatcher = notificationIoDispatcher,
        ioDispatcherProvider = { notificationIoDispatcher },
        isPrivacyShieldActive = { privacyShieldState.value.isActive },
        canShowNames = { !rlvaEnabled.value || session.rlva.canShowNames() },
        canSendIm = { targetId -> canSendImTo(targetId) },
        canReceiveIm = { senderId -> !rlvaEnabled.value || session.rlva.canReceiveIm(senderId) },
        canShowLocation = { !rlvaEnabled.value || session.rlva.canShowLocation() },
        beforeInitialChannelRegistration = ::reconcilePendingNotificationChannelsOnStartup,
        notifyVipFriendIm = notifyVipFriendIm,
        isVipFriend = { it in vipFriendIds.value },
        companionFilterPolicy = companionAlertFilterPolicy,
    )

    /** Syncs Android OS Do Not Disturb state to Second Life Busy presence when opted in. */
    val dndPresenceSyncController = DndPresenceSyncController(
        scope = scope,
        osDndActive = systemAudioPolicyGate.isDoNotDisturbActive,
        syncEnabled = syncAndroidDndToBusy,
        currentStatus = { session.presenceConfig.value.status },
        isAutoAwayActive = { session.autoAwayActive.value },
        onApplyOsDndPresence = { status -> session.setPresenceFromOsDnd(status) },
        isSessionConnected = session.state.map { it == ConnectionState.CONNECTED },
    )

    /** In-memory per-thread chat drafts preserved across tabs, threads, rotations, and reconnects. */
    val chatDrafts = ChatDraftStore()

    /** Foreground quick-reply toasts for live IM/group/conference arrivals. */
    val quickReplyToasts = QuickReplyToastController(draftStore = chatDrafts)

    /**
     * Conversation key (`im:`/`group:`/`conference:`) of the thread open
     * in ChatScreen, reported by the chat surface; arrivals for it never
     * pop a quick-reply toast over the thread being read.
     */
    val quickReplyOpenConversationKey = MutableStateFlow<String?>(null)

    private val quickReplyWiring = QuickReplyToastWiring(
        scope = scope,
        controller = quickReplyToasts,
        chat = session.chat,
        groupChat = session.groupChat,
        conferenceChat = session.conferenceChat,
        connectionState = session.state,
        fallbacksProvider = {
            val localized = LocalizedContextProvider.wrap(app)
            QuickReplyToastFallbacks(
                resident = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTIF_FALLBACK_RESIDENT)),
                group = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTIF_FALLBACK_GROUP)),
                conference = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTIF_FALLBACK_CONFERENCE)),
                member = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTIF_FALLBACK_MEMBER)),
            )
        },
        selfIdProvider = { session.selfId },
        appInForeground = { appInForeground.value },
        doNotDisturb = { session.doNotDisturb.value },
        notificationsEnabled = { kind ->
            when (kind) {
                QuickReplyToastKind.GROUP_IM -> notifyGroupChat.value

                QuickReplyToastKind.PRIVATE_IM,
                QuickReplyToastKind.CONFERENCE_IM,
                -> notifyPrivateIm.value
            }
        },
        mutedIds = { session.mutedIds.value },
        isGroupMuted = { isGroupMuted(it) },
        openConversationKey = { quickReplyOpenConversationKey.value },
        openBubbleConversationKeys = { backgroundNotifications.openBubbleConversationKeys() },
        isPrivacyShieldActive = { privacyShieldState.value.isActive },
        canShowNames = { !rlvaEnabled.value || session.rlva.canShowNames() },
        groupNameProvider = { gid ->
            session.groups.value.firstOrNull { it.id == gid }?.name.orEmpty()
        },
        conferenceTitleProvider = { sid ->
            session.conferenceSessions.value[sid]?.title.orEmpty()
        },
        draftStore = chatDrafts,
    ).also { it.start() }

    /** ChatScreen reports its open thread here; null when none is open. */
    fun setQuickReplyOpenConversation(conversationKey: String?) {
        quickReplyOpenConversationKey.value = conversationKey
    }

    /** Controls visibility of the Alt Monitor bottom sheet. */
    val altMonitorSheetOpen = MutableStateFlow(false)

    /** Currently selected companion alt account scope inside the Alt Monitor bottom sheet. */
    val selectedCompanionAccountScope = MutableStateFlow<String?>(null)

    internal fun companionHttpClientsFor(
        grid: Grid,
        gridPolicy: EndpointPolicy,
    ): Pair<Http, Http> {
        if (httpOverride != null || grid.key.equals(activeGrid.value.key, ignoreCase = true)) {
            return capabilityHttp to eventQueueHttp
        }
        val companionCapabilityHttp = OkHttpViewerHttp(
            endpointPolicy = gridPolicy,
            maxRequestsPerHost = CAPABILITY_HTTP_MAX_REQUESTS_PER_HOST_CONSTRAINED,
            maxRequests = CAPABILITY_HTTP_MAX_REQUESTS_CONSTRAINED,
            connectionPool = sharedHttpConnectionPool,
            proxyConfigProvider = { _proxyConfig.value },
        )
        val companionEventQueueHttp = OkHttpViewerHttp(
            endpointPolicy = gridPolicy,
            maxRequestsPerHost = EVENT_QUEUE_HTTP_MAX_REQUESTS_PER_HOST,
            maxRequests = EVENT_QUEUE_HTTP_MAX_REQUESTS,
            connectionPool = sharedHttpConnectionPool,
            proxyConfigProvider = { _proxyConfig.value },
        )
        return companionCapabilityHttp to companionEventQueueHttp
    }

    /** Manages up to two concurrent headless companion alt sessions alongside the primary 3D [session]. */
    val companionSessionManager: CompanionSessionManager = CompanionSessionManager(
        parentScope = scope,
        activePrimaryAccountScope = ::activePrimaryCompanionScope,
        activePrimaryCanonicalAccountScope = ::activePrimaryCanonicalCompanionScope,
        endpointPolicyForGrid = ::endpointPolicyForGrid,
        sessionFactory = { grid, _, gridPolicy, sessionScope ->
            val (compCapHttp, compEqHttp) = companionHttpClientsFor(grid, gridPolicy)
            CompanionSessionManager.createHeadlessCompanionSession(
                http = compCapHttp,
                eventQueueHttp = compEqHttp,
                scope = sessionScope,
                endpointPolicy = gridPolicy,
                networkMonitor = networkMonitor,
                monotonicClock = SystemClock::elapsedRealtime,
                isGroupMuted = { groupId ->
                    companionAlertFilterPolicy.isGroupMutedForGrid(
                        gridScope = prefs.resolveGridScope(grid.key),
                        groupId = groupId,
                    )
                },
                socks5ProxyProvider = { _proxyConfig.value.activeSocks5UdpProxy() },
            )
        },
        loginAction = { grid, profile, password, mfaHash, gridPolicy ->
            val (compCapHttp, _) = companionHttpClientsFor(grid, gridPolicy)
            val req = LoginRequest(
                grid = grid,
                username = profile.residentName,
                password = password,
                start = profile.startLocation.ifBlank { "last" },
                mfaToken = "",
                mfaHash = mfaHash,
                deviceId = prefs.deviceId,
                platformVersion = "Android ${Build.VERSION.RELEASE}",
                viewerVersion = AppVersion.read(app).versionName,
                tosAccepted = true,
                criticalRead = true,
            )
            val result = LoginClient.login(compCapHttp, req, endpointPolicy = gridPolicy)
            val currentGrid = Grid.byKey(profile.gridKey, customGrids.value)
            if (sameCompanionGridEndpoint(grid, currentGrid)) {
                result.mfaHash?.let { prefs.saveMfaHash(grid.key, profile.residentName, it) }
            }
            result
        },
        listener = object : CompanionEventListener {
            override fun onCompanionSessionDetached(accountScope: String) {
                companionAlertFilterPolicy.evictAccount(accountScope)
                spokenReadout.stopCompanionUtterances(accountScope)
                backgroundNotifications.clearCompanionNotifications(accountScope)
                if (selectedCompanionAccountScope.value == accountScope) {
                    selectedCompanionAccountScope.value = companionSessionManager.companionAlts.value
                        .firstOrNull { it.accountScope != accountScope }
                        ?.accountScope
                }
            }

            override fun onCompanionStateChanged(activeCount: Int) {
                syncPowerWifiLock()
                syncBackgroundKeepalive()
                if (disconnectAllInProgress && activeCount == 0) {
                    return
                }
                if (shouldRetainSessionForegroundService(session.state.value, loginUi.value is LoginUi.Working, isAutoReconnectActive(), activeCount > 0 || companionSessionManager.hasActiveCompanionSessions(), companionSessionManager.hasActiveAutoReconnect())) {
                    connectivityObserver?.start()
                    syncForegroundService()
                } else if (ViewerService.isRunning && !ViewerService.stopPending) {
                    stopSessionForegroundService()
                }
            }

            override fun onCompanionReconnectStopped(
                accountScope: String,
                residentName: String,
                reason: CompanionDisconnectReason,
                detail: String?,
            ) {
                bugReporter.recordBreadcrumb(
                    "companion",
                    "Companion auto-reconnect stopped ($reason) for $accountScope",
                )
                backgroundNotifications.onCompanionDisconnectAlert(
                    accountScope = accountScope,
                    companionResidentName = residentName,
                    reason = reason,
                    detail = detail,
                )
            }

            override fun onCompanionIncomingIm(
                accountScope: String,
                residentName: String,
                entry: ChatEntry,
            ) {
                foregroundAlertRouter.onCompanionIncomingIm(accountScope, entry)
                backgroundNotifications.onCompanionIncomingIm(
                    accountScope = accountScope,
                    companionResidentName = residentName,
                    entry = entry,
                )
            }

            override fun onCompanionPaymentNotice(
                accountScope: String,
                residentName: String,
                notice: PaymentNotice,
            ) {
                foregroundAlertRouter.onCompanionPaymentNotice(accountScope, notice)
                backgroundNotifications.onCompanionPaymentNotice(
                    accountScope = accountScope,
                    companionResidentName = residentName,
                    notice = notice,
                )
            }

            override fun onCompanionInventoryOffer(
                accountScope: String,
                residentName: String,
                offer: PendingOffer.InventoryOffer,
                timestampMs: Long,
            ) {
                foregroundAlertRouter.onCompanionInventoryOffer(accountScope, offer)
                backgroundNotifications.onCompanionInventoryOffer(
                    accountScope = accountScope,
                    companionResidentName = residentName,
                    offer = offer,
                    timestampMs = timestampMs,
                )
            }

            override fun onCompanionGroupNotice(
                accountScope: String,
                residentName: String,
                notice: GroupNotice,
            ) {
                foregroundAlertRouter.onCompanionGroupNotice(accountScope, notice)
                backgroundNotifications.onCompanionGroupNotice(
                    accountScope = accountScope,
                    companionResidentName = residentName,
                    notice = notice,
                )
            }
        },
        isAltActivelyViewed = { scopeKey ->
            appInForeground.value &&
                altMonitorSheetOpen.value &&
                selectedCompanionAccountScope.value == scopeKey
        },
        maxCompanionSessionsProvider = { DeviceTierDefaults.forTier(deviceTier).maxCompanionSessions },
        deviceTierProvider = { deviceTier },
        networkMonitor = networkMonitor,
        autoReconnectEnabledProvider = { autoReconnect.value },
        credentialsProvider = { profile ->
            val targetGrid = Grid.byKey(profile.gridKey, customGrids.value)
            // Grid.byKey intentionally defaults to Agni for UI selection. Never use
            // that fallback to transmit a removed custom grid's saved credentials.
            if (profile.gridKey != targetGrid.key &&
                !(profile.gridKey == Grid.LEGACY_MOCK_KEY && targetGrid.key == Grid.LOCAL.key)
            ) {
                null
            } else {
                CompanionReconnectCredentials(
                    grid = targetGrid,
                    password = prefs.savedPassword(profile.gridKey, profile.residentName),
                    mfaHash = prefs.mfaHash(profile.gridKey, profile.residentName),
                    tosAccepted = prefs.tosAccepted(targetGrid.key),
                )
            }
        },
        withWakeLock = { reason, block ->
            powerAndWifiLocks.withWakeLock(reason) {
                block()
            }
        },
    ).also { companionSessionManagerRef = it }

    /** Observable list of active or connecting headless companion alts. */
    val companionAlts: StateFlow<List<CompanionAltState>> = companionSessionManager.companionAlts

    /**
     * Sends a quick reply from a toast, checking target presence, connection state,
     * and active RLVa `@sendim` restrictions. Clears the shared [chatDrafts] entry
     * only when the reply is handed to the session.
     */
    fun sendQuickReply(item: QuickReplyToastItem, text: String): QuickReplySendResult {
        val result = evaluateQuickReplySend(
            item = item,
            text = text,
            connectionState = session.state.value,
            rlvaEnabled = rlvaEnabled.value,
            canSendIm = { targetId -> session.rlva.canSendIm(targetId) },
            dispatch = { kind, targetId, cleanText, peerName ->
                when (kind) {
                    QuickReplyToastKind.PRIVATE_IM -> session.sendInstantMessage(
                        toId = targetId,
                        text = cleanText,
                        peerName = peerName,
                    )

                    QuickReplyToastKind.GROUP_IM -> session.sendGroupChat(
                        groupId = targetId,
                        text = cleanText,
                    )

                    QuickReplyToastKind.CONFERENCE_IM -> session.sendConferenceChat(
                        targetId,
                        cleanText,
                    )
                }
            },
        )
        if (result == QuickReplySendResult.Sent) {
            item.draftKey()?.let(chatDrafts::clear)
        }
        return result
    }

    /** Opens the full conversation behind a toast and dismisses it while keeping any draft in [chatDrafts]. */
    fun openQuickReply(item: QuickReplyToastItem) {
        val targetId = item.replyTargetId ?: return
        if (item.draft.isNotBlank()) {
            item.draftKey()?.let { key -> chatDrafts.setDraft(key, item.draft) }
        }
        when (item.kind) {
            QuickReplyToastKind.PRIVATE_IM -> {
                imTarget.value = targetId to item.title
                backgroundNotifications.clearPrivateIm(targetId)
            }

            QuickReplyToastKind.GROUP_IM -> {
                groupTarget.value = targetId to item.title
                backgroundNotifications.clearGroupChat(targetId)
            }

            QuickReplyToastKind.CONFERENCE_IM -> {
                conferenceTarget.value = targetId to item.title
                backgroundNotifications.clearConferenceChat(targetId)
            }
        }
        val _ = quickReplyToasts.dismiss(item.coalesceKey)
    }

    /** Called from Activity.onStart() to keep foreground state and AgentPause/AgentResume in sync. */
    fun onActivityStarted() {
        lifecycleTracker.onActivityStarted()
        if (
            backgroundTelecomPromotionPending ||
            isLiveVoiceSession(
                voiceState = session.voice.state.value,
                voiceContinuityActive = session.voice.voiceContinuityActive.value,
            )
        ) {
            val _ = syncVoiceAndMediaForegroundService(
                foregroundEligible = true,
                startIfNotRunning = false,
            )
        }
    }

    /** Called from Activity.onStop() to start the ~10s AgentPause debounce once no UI is visible. */
    fun onActivityStopped() {
        worldHaptics.cancelAll()
        lifecycleTracker.onActivityStopped()
    }

    /** Called from BubbleChatActivity.onStart() to enable UI audio without waking 3D foreground state. */
    fun onBubbleWindowStarted(token: Any) = lifecycleTracker.onBubbleWindowStarted(token)

    /** Called from BubbleChatActivity.onStop() to release UI audio once no bubble or full viewer is active. */
    fun onBubbleWindowStopped(token: Any) = lifecycleTracker.onBubbleWindowStopped(token)

    /** Called from MainActivity.onPictureInPictureModeChanged() to sync PiP UI and AgentPause state. */
    fun setPictureInPictureMode(inPip: Boolean) {
        if (_isInPictureInPictureMode.value != inPip) {
            _isInPictureInPictureMode.value = inPip
            bugReporter.recordBreadcrumb(
                "lifecycle",
                if (inPip) "Entered Picture-in-Picture mode" else "Exited Picture-in-Picture mode",
            )
        }
        lifecycleTracker.setPictureInPicture(inPip)
        displayPowerMonitor.updatePictureInPictureMode(inPip)
    }

    fun effectiveConnectionState(): ConnectionState = resolveForegroundServiceConnectionState(
        connectionState = session.state.value,
        loginInProgress = loginUi.value is LoginUi.Working,
        autoReconnectActive = isAutoReconnectActive(),
        companionState = companionSessionManager.effectiveConnectionState(),
    )

    fun isReconnectOrLoginActive(): Boolean {
        val state = session.state.value
        return state == ConnectionState.CONNECTING ||
            state == ConnectionState.RECONNECTING ||
            loginUi.value is LoginUi.Working ||
            isAutoReconnectActive() ||
            companionSessionManager.hasReconnectingOrConnectingSessions()
    }

    fun isEffectiveAgentPaused(
        primaryState: ConnectionState = session.state.value,
        primaryAgentPaused: Boolean = session.isAgentPaused.value,
        companionState: ConnectionState = companionSessionManager.effectiveConnectionState(),
        companionsAllPaused: Boolean = companionSessionManager.areAllConnectedSessionsPaused(),
    ): Boolean = resolveKeepaliveAgentPaused(
        primaryState = primaryState,
        primaryAgentPaused = primaryAgentPaused,
        companionState = companionState,
        companionsAllPaused = companionsAllPaused,
    )

    internal fun syncPowerWifiLock(
        state: ConnectionState = session.state.value,
        keepWifi: Boolean = keepWifiOn.value,
        primaryAgentPaused: Boolean = session.isAgentPaused.value,
        voiceContinuityActive: Boolean = session.voice.voiceContinuityActive.value,
        loginInProgress: Boolean = loginUi.value is LoginUi.Working,
        autoReconnectActive: Boolean = isAutoReconnectActive(),
        companionState: ConnectionState = companionSessionManager.effectiveConnectionState(),
        companionsAllPaused: Boolean = companionSessionManager.areAllConnectedSessionsPaused(),
    ) {
        val sessionActive = isEffectiveSessionActive(
            connectionState = state,
            loginInProgress = loginInProgress,
            autoReconnectActive = autoReconnectActive,
            companionState = companionState,
        )
        val effectiveAgentPaused = isEffectiveAgentPaused(
            primaryState = state,
            primaryAgentPaused = primaryAgentPaused,
            companionState = companionState,
            companionsAllPaused = companionsAllPaused,
        )
        val reconnectActive = state == ConnectionState.CONNECTING ||
            state == ConnectionState.RECONNECTING ||
            loginInProgress ||
            autoReconnectActive ||
            companionState == ConnectionState.CONNECTING ||
            companionState == ConnectionState.RECONNECTING
        powerAndWifiLocks.syncWifiLock(
            keepWifiOn = keepWifi,
            sessionActive = sessionActive,
            agentPaused = effectiveAgentPaused,
            voiceContinuityActive = voiceContinuityActive,
            reconnectActive = reconnectActive,
        )
    }

    private fun cancelBackgroundWorldTeardown() {
        synchronized(backgroundWorldTeardownLock) {
            backgroundWorldTeardownJob?.cancel()
            backgroundWorldTeardownJob = null
            _backgroundWorldTeardownActive.value = false
        }
    }

    private fun scheduleBackgroundWorldTeardown() {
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

    private fun onAppForegroundChanged(inForeground: Boolean) {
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

    internal fun currentVoiceServiceSyncSnapshot(): VoiceServiceSyncSnapshot {
        val pa = parcelAudio.state.value
        return VoiceServiceSyncSnapshot(
            voiceState = session.voice.state.value,
            voiceContinuityActive = session.voice.voiceContinuityActive.value,
            microphoneMuted = session.voice.microphoneMuted.value,
            voiceSpeakerOn = voiceEngine.audioRoutingState.value.isSpeakerActive,
            activeCallLabel = session.voice.activeCallLabel.value,
            musicName = pa.music.name,
            mediaActive = pa.isAnyStreamActive,
            mediaContinuityActive = pa.mediaContinuityActive,
            nowPlayingBanner = pa.nowPlayingBanner,
            masterMuted = audioSettings.value.masterMuted,
        )
    }

    internal fun isLindenSessionActiveOrReconnecting(): Boolean = isEffectiveSessionActive(
        connectionState = session.state.value,
        loginInProgress = loginUi.value is LoginUi.Working,
        autoReconnectActive = isAutoReconnectActive(),
    )

    fun isPrimarySessionActiveOrReconnecting(): Boolean = isLindenSessionActiveOrReconnecting() ||
        worldSession.value != null

    fun isAnySessionActiveOrReconnecting(): Boolean = isPrimarySessionActiveOrReconnecting() ||
        companionSessionManager.hasActiveCompanionSessions() ||
        companionSessionManager.hasActiveAutoReconnect()

    internal fun resolveActiveGrid(): Grid {
        if (worldSession.value != null) {
            activeWorldGrid?.let { return it }
        }
        return resolveActiveGridState(
            retainedGrid = retainedGrid,
            lindenSessionActiveOrReconnecting = isLindenSessionActiveOrReconnecting(),
            selectedGridKey = prefs.gridKey,
            customGrids = customGrids.value,
        )
    }
    internal fun refreshActiveGrid() {
        _activeGrid.value = resolveActiveGrid()
    }

    /**
     * Centralized grid-activation coordinator. Persists [gridKey] to [prefs], resolves the
     * effective active grid via [resolveActiveGrid] (preserving `retainedGrid` or an active
     * local world session while connected), refreshes [_activeGrid] and grid-scoped preferences,
     * and switches disk/in-memory/WebView/sound caches under [gridCacheMutex] when disconnected.
     */
    fun selectActiveGrid(
        gridKey: String,
        clearUntilRelogGroupSnoozes: Boolean = false,
    ) = selectActiveGridImpl(gridKey = gridKey, clearUntilRelogGroupSnoozes = clearUntilRelogGroupSnoozes)

    /**
     * Synchronizes [_activeGrid], [Prefs.activeGridCacheKey], grid-scoped preferences, and
     * (asynchronously under [gridCacheMutex]) disk caches to the current [resolveActiveGrid]
     * when disconnected.
     */
    fun syncActiveGridSelection(
        clearUntilRelogGroupSnoozes: Boolean = false,
    ) = syncActiveGridSelectionImpl(clearUntilRelogGroupSnoozes = clearUntilRelogGroupSnoozes)

    /**
     * Suspend variant of [selectActiveGrid] for coroutine callers that await completion of the
     * cache transition under [gridCacheMutex].
     */
    suspend fun activateGrid(
        gridKey: String? = null,
        clearUntilRelogGroupSnoozes: Boolean = false,
    ) = activateGridImpl(gridKey = gridKey, clearUntilRelogGroupSnoozes = clearUntilRelogGroupSnoozes)

    /**
     * Synchronously resolves the effective active grid via [resolveActiveGrid], updates
     * [_activeGrid], and when disconnected updates [Prefs.activeGridCacheKey],
     * [activeGridDisplayLabel], and reloads grid-scoped preferences. When a Linden or local world
     * session is active or reconnecting, preserves the session's active cache namespace.
     */
    fun syncActiveGridStateInMemory(
        clearUntilRelogGroupSnoozes: Boolean = false,
    ): Grid = syncActiveGridStateInMemoryImpl(clearUntilRelogGroupSnoozes = clearUntilRelogGroupSnoozes)

    /**
     * Switches active grid caches to [resolveActiveGrid] while the caller already holds
     * [gridCacheMutex]. Returns `true` if the active disk cache namespace changed.
     */
    suspend fun switchActiveGridCacheForResolvedGridLocked(
        clearUntilRelogGroupSnoozes: Boolean = false,
    ): Boolean = switchActiveGridCacheForResolvedGridLockedImpl(clearUntilRelogGroupSnoozes = clearUntilRelogGroupSnoozes)

    fun reloadAccountScopedPreferencesFromStore() = reloadAccountScopedPreferencesFromStoreImpl()

    internal fun activeGridLabel(): String = activeGrid.value.label

    @Volatile
    var foregroundServiceTimedOut: Boolean = false
        internal set

    @Volatile
    var timedOutForegroundServiceTypes: Int = 0
        internal set

    fun onForegroundServiceTimeout(
        timedOutFgsTypes: Int,
        serviceStopped: Boolean,
    ) = onForegroundServiceTimeoutImpl(timedOutFgsTypes = timedOutFgsTypes, serviceStopped = serviceStopped)

    fun clearForegroundServiceTimeoutState() = clearForegroundServiceTimeoutStateImpl()

    fun syncForegroundService(
        statusOverride: String? = null,
        foregroundEligible: Boolean = appInForeground.value,
        autoReconnectActive: Boolean = isAutoReconnectActive(),
    ) = syncForegroundServiceImpl(
        statusOverride = statusOverride,
        foregroundEligible = foregroundEligible,
        autoReconnectActive = autoReconnectActive,
    )

    fun currentNotificationPrivacyPolicy(): NotificationPrivacyPolicy = PrivacyShieldPolicy.resolveNotificationPrivacy(
        privacyShieldActive = privacyShieldState.value.isActive,
        canShowNames = !rlvaEnabled.value || session.rlva.canShowNames(),
        canShowLocation = !rlvaEnabled.value || session.rlva.canShowLocation(),
    )

    fun currentWearCompanionPrivacyPolicy(): WearCompanionPrivacyPolicy = WearCompanionPrivacyPolicy.resolve(
        privacyShieldActive = privacyShieldState.value.isActive,
        canShowNames = !rlvaEnabled.value || session.rlva.canShowNames(),
        canShowLocation = !rlvaEnabled.value || session.rlva.canShowLocation(),
    )

    // Retained for auto-relogin only (Lumiya keeps authParams in memory for the
    // process lifetime). Cleared on explicit logout / alt switch; never persisted
    // beyond the existing opt-in saved-password store.
    internal val _userWantsConnected = MutableStateFlow(false)
    internal var userWantsConnected: Boolean
        get() = _userWantsConnected.value
        set(value) {
            _userWantsConnected.value = value
        }

    @Volatile internal var retainedGrid: Grid? = null

    internal val _activeGrid = MutableStateFlow(Grid.byKey(prefs.gridKey, customGrids.value))

    /** Read-only active grid for the current session (or selected login grid when disconnected). */
    val activeGrid: StateFlow<Grid> = _activeGrid.asStateFlow()

    @Volatile internal var retainedName: String = ""

    @Volatile internal var retainedSecret: String = ""

    @Volatile internal var retainedRemember: Boolean = false

    @Volatile internal var wasConnected = false
    internal val _observedConnected = MutableStateFlow(false)
    val observedConnectedForTesting: StateFlow<Boolean> = _observedConnected.asStateFlow()

    internal val _sessionStateCollectorProcessedCount = MutableStateFlow(0L)

    /**
     * Number of session-state emissions the background collector has fully
     * processed. Lets tests deterministically await the initial DISCONNECTED
     * emission instead of sleeping on the wall clock.
     */
    val sessionStateCollectorProcessedCountForTesting: StateFlow<Long> =
        _sessionStateCollectorProcessedCount.asStateFlow()

    @Volatile internal var lastDisconnectWasKick = false

    /**
     * Non-null when a previous process died mid-Filament-OpenGL-ES-attempt (or
     * with a legacy 2-part non-Vulkan marker): the persisted backend is reverted
     * to Lumiya GLES and a persistent crash-recovery notice is recorded in
     * [Prefs.renderCrashRecoveryNotice]. When the interrupted attempt used
     * Vulkan, [recoverInterruptedRenderAttempt] instead latches Auto mode to
     * Filament OpenGL ES first and returns `null`.
     */
    private val interruptedRenderAttemptApi: FilamentGraphicsApi? =
        recoverInterruptedRenderAttempt(
            prefs = prefs,
            currentAppVersion = RenderBackendProbe.currentAppVersionToken(app),
        )

    /** Active 3D rendering backend (Filament PBR or Lumiya-inspired OpenGL ES 3.0/2.0). */
    val renderEngineBackend = MutableStateFlow(
        RenderEngineBackend.byKey(prefs.renderEngineBackendKey).also { backend ->
            if (backend == RenderEngineBackend.FILAMENT && prefs.renderCrashRecoveryNotice.isNotEmpty()) {
                prefs.renderCrashRecoveryNotice = ""
            }
        },
    )

    /** Selected Filament graphics API preference (Auto, Vulkan, or OpenGL ES). */
    val filamentGraphicsApi = MutableStateFlow(
        FilamentGraphicsApi.byKey(prefs.filamentGraphicsApiKey),
    )

    /** Monotonic nonce incremented when the user explicitly retries Filament/Vulkan after a latch or revert. */
    val renderEngineRetryNonce = MutableStateFlow(0)

    /** Live 3D render engine capability probe & Filament -> OpenGL ES auto-fallback state. */
    val renderBackendStatus = MutableStateFlow(
        RenderBackendProbe.detectDeviceGlEsVersion(app).let { (major, minor) ->
            val capability = RenderBackendProbe.detectDeviceVulkanCapability(app, allowEglProbe = false)
            val recoveredApi = interruptedRenderAttemptApi ?: if (renderEngineBackend.value == RenderEngineBackend.OPENGL_ES) {
                RenderBackendProbe.decodeCrashRecoveryNotice(prefs.renderCrashRecoveryNotice)
            } else {
                null
            }
            if (recoveredApi != null) {
                RenderBackendProbe.buildCrashRecoveryFallback(
                    apiPreference = recoveredApi,
                    glesMajor = major,
                    glesMinor = minor,
                    vulkanCapability = capability,
                )
            } else {
                RenderBackendProbe.evaluatePreFlight(
                    requested = renderEngineBackend.value,
                    glesMajor = major,
                    glesMinor = minor,
                    filamentApiPreference = filamentGraphicsApi.value,
                    vulkanCapability = capability,
                    vulkanRuntimeFallbackLatch = RenderBackendProbe.resolveVulkanAutoFallbackLatch(prefs, app),
                )
            }
        },
    )

    /** One-shot request for MoreScreen to open Settings directly (e.g. from the fallback notice). */
    val openSettingsRequested = MutableStateFlow(false)

    /** Optional one-shot LazyColumn item key for [SettingsScreen] to scroll to on open. */
    val openSettingsTargetKey = MutableStateFlow<String?>(null)
    val openSoundTargetKey = MutableStateFlow<String?>(null)

    /** Developer Mode switch gating the floating 3D Render Diagnostics Inspector on WorldScreen. */
    val developerModeEnabled = MutableStateFlow(prefs.developerModeEnabled)

    /** Developer toggle forcing keypad / flip-phone navigation and soft-key bar on touch devices. */
    val keypadModeOverrideEnabled = MutableStateFlow(prefs.keypadModeOverrideEnabled)

    /** App-wide LIFO soft-key host coordinating screen and modal soft-key hints & hardware dispatch. */
    val softKeyHost = SoftKeyHost(
        isInterceptBlocked = { worldInput.captureListener != null },
        isExternalTextInputFocused = { worldInput.textInputFocused },
    )

    /** Performance Monitor overlay toggle on WorldScreen. */
    val performanceMonitorEnabled = MutableStateFlow(prefs.performanceMonitorEnabled)

    /** Compact render stats HUD strip toggle on WorldScreen (Filament/GLES FPS, avatars, meshes). */
    val showRenderStats = MutableStateFlow(prefs.showRenderStats)

    /** Unified in-world Lag Meter pill and expandable Statistics HUD toggle on WorldScreen. */
    val showLagMeter = MutableStateFlow(prefs.showLagMeter)

    /** Controls whether World 3D HUD overlays render plain-language labels or raw technical telemetry. */
    val telemetryVerbosity = MutableStateFlow(prefs.telemetryVerbosity)

    /** Controls self avatar & attachment visibility while camera is in Mouselook. */
    val mouselookSelfVisibility = MutableStateFlow(prefs.mouselookSelfVisibility)

    /** Backward-compatible boolean flow; prefer [mouselookSelfVisibility]. */
    val hideSelfInMouselook = MutableStateFlow(prefs.hideSelfInMouselook)

    /** Controls whether worn HUD attachments remain visible and interactive while in Mouselook. */
    val showHudsInMouselook = MutableStateFlow(prefs.showHudsInMouselook)

    /** Effective predictive preloading policy gated on tier, battery saver, thermal, and cellular data saver. */
    val effectivePredictivePreloading: StateFlow<Boolean> = ReactivePreloadingPolicy.effectivePredictivePreloadingFlow(this)

    /** Reactive per-pass avatar prefetch cap derived from live [deviceTierState]. */
    val avatarPrefetchMaxAvatars: StateFlow<Int> = ReactivePreloadingPolicy.avatarPrefetchMaxAvatarsFlow(scope, deviceTierState)

    /** Shared predictive frustum texture preloader synced by [effectivePredictivePreloading] and observed in Settings. */
    val predictivePreloader = PredictiveTexturePreloader().apply { enabled = effectivePredictivePreloading.value }

    /** Session-scoped texture, geometry, and pre-packed vertex/index pool preserved across backend swaps. */
    val sharedRenderPool = SharedRenderResourcePool().also { pool ->
        pool.configureDeviceMemory(
            totalMemBytes = _deviceHardwareProfile.value.totalRamBytes,
            isLowRamDevice = _deviceHardwareProfile.value.isLowRamDevice,
        )
        pool.applyBudgetProfile(memoryBudgetProfile)
        applyMeshCacheLimits(memoryBudgetProfile)
        materials.updateCacheLimits(memoryBudgetProfile.materialCacheBytes)
        sculpts.updateCacheLimits(memoryBudgetProfile.sculptCacheBytes)
        localTextureController.syncStudioLocalAssetStoreBudget(deviceTier)
    }

    /** Registry of active 3D render engines; initialized before `init` so async GPU reclassification can dispatch cache invalidation safely. */
    val activeRenderEngineRegistry = ActiveRenderEngineRegistry()

    /** Live predictive mipmap preloading telemetry for Settings and diagnostics. */
    val predictivePreloadTelemetry: StateFlow<PredictivePreloadTelemetry> get() = predictivePreloader.telemetry

    /** User-saved named Second Life–style graphics presets. */
    val savedGraphicsPresets = MutableStateFlow(prefs.loadSavedGraphicsPresets())

    /** OpenXR interpupillary distance in millimeters (55..74 mm). */
    val xrIpdMm = MutableStateFlow(prefs.xrIpdMm)

    /** Hardware IMU head tracking toggle for OpenXR / stereo mode. */
    val xrHeadTrackingEnabled = MutableStateFlow(prefs.xrHeadTrackingEnabled)

    val _handheldGyroEnabled = MutableStateFlow(prefs.handheldGyroEnabled)

    /** Hardware rotation-vector gyroscope look toggle for handheld mono mode (default off). */
    val handheldGyroEnabled: StateFlow<Boolean> = _handheldGyroEnabled.asStateFlow()

    val _disableCameraConstraints = MutableStateFlow(prefs.disableCameraConstraints)

    /** Expand camera zoom limit to 496m and bypass simulator constraint planes while preserving RLVa limits (default off). */
    val disableCameraConstraints: StateFlow<Boolean> = _disableCameraConstraints.asStateFlow()

    /** Active 3D in-world Area Search beacon, or null when cleared. */
    val activeBeacon = MutableStateFlow<WorldBeacon?>(null)

    /** Live non-destructive 3D diagnostic filter (category beacons, Highlight Transparent, and visibility overrides). */
    val renderDebugFilter = MutableStateFlow(
        RenderDebugFilter(
            mouselookSelfVisibility = prefs.mouselookSelfVisibility,
            renderFriendsOnly = prefs.renderFriendsOnly,
            showPropertyLines = prefs.showPropertyLines,
            showLandOwners = prefs.showLandOwners,
            banLineMode = prefs.banLineMode,
        ),
    )

    /** Saved Phototools camera bookmarks (persisted in [Prefs], bounded to 50). */
    val cameraBookmarks = MutableStateFlow<List<CameraBookmark>>(prefs.loadCameraBookmarks())
    val cameraRails = MutableStateFlow<List<app.linkpoint.core.scene.CameraRail>>(prefs.loadCameraRails())

    /** One-shot camera focus target requested by Area Search or WorldActionSheet. */
    val focusCameraTarget = MutableStateFlow<CameraFocusTarget?>(null)

    /** Quick-touch mode toggle: short 3D taps send ObjectGrab/ObjectDeGrab directly instead of opening the sheet. */
    val quickTouchEnabled = MutableStateFlow(prefs.quickTouchEnabled)

    /** Hardware key bound to foreground spatial voice Push-to-Talk (defaults to OFF). */
    val voiceHardwarePttBinding = MutableStateFlow(prefs.voiceHardwarePttBinding)

    /** Anchored 8-slice radial pie menu toggle for in-world object/avatar picks. */
    val radialPieMenuEnabled = MutableStateFlow(prefs.radialPieMenuEnabled)

    val hapticFeedbackEnabled get() = hapticsController.hapticFeedbackEnabled
    val worldHapticsEnabled get() = hapticsController.worldHapticsEnabled
    val gamepadRumbleEnabled get() = hapticsController.gamepadRumbleEnabled
    val worldHapticsIntensity get() = hapticsController.worldHapticsIntensity
    val worldHapticsQuietMode get() = hapticsController.worldHapticsQuietMode
    val musicBeatHapticsEnabled get() = hapticsController.musicBeatHapticsEnabled
    val musicBeatHapticsIntensity get() = hapticsController.musicBeatHapticsIntensity
    val worldHaptics: WorldHapticEngine get() = hapticsController.worldHaptics
    val parcelBeatHub get() = danceDeckController.parcelBeatHub
    val beatClock get() = danceDeckController.beatClock
    val danceDeckState get() = danceDeckController.danceDeckState
    val syncedGroupDanceState get() = danceDeckController.syncedGroupDanceState

    /** In-app reduced motion preference that suppresses non-essential animations alongside system settings. */
    val reduceMotionEnabled = MutableStateFlow(prefs.reduceMotionEnabled)

    /** Persisted 3D visual comfort shield preset and individual shield switches. */
    val visualComfortSettings = MutableStateFlow(prefs.visualComfortSettings)
    val visualComfortMode = MutableStateFlow(visualComfortSettings.value.mode)

    /** Optional CRT scanline & subtle phosphor vignette overlay when Pip-Boy layout is active. */
    val crtEffectsEnabled = MutableStateFlow(prefs.crtEffectsEnabled)

    /** Optional Liquid Glass AGSL refractive shaders, frosted backdrop blur, and silk wave atmosphere. */
    val glassEffectsEnabled = MutableStateFlow(prefs.glassEffectsEnabled)

    /**
     * Live effective UI effects policy combining user preferences, live [deviceTierState],
     * live power/thermal telemetry from [displayPowerMonitor], and reduced-motion preference.
     */
    val uiEffectsState: StateFlow<UiEffectsState> = combine(
        combine(crtEffectsEnabled, glassEffectsEnabled, layout) { crtPref, glassPref, layoutKey ->
            Triple(crtPref, glassPref, layoutKey)
        },
        deviceTierState,
        displayPowerMonitor.telemetry,
        reduceMotionEnabled,
    ) { (crtPref, glassPref, layoutKey), tier, telemetry, reduceMotion ->
        val effectiveHardwareTier = if (tier == DeviceTier.CONSTRAINED) {
            DeviceHardwareTier.CONSTRAINED
        } else {
            prefs.hardwareTier
        }
        UiEffectsPolicy.resolve(
            crtPreference = crtPref,
            glassPreference = glassPref,
            hardwareTier = effectiveHardwareTier,
            powerState = telemetry.powerState,
            reducedMotion = reduceMotion,
            motionProfile = ViewerHostBridge.resolveLayoutPackMotionProfile(layoutKey),
        )
    }.stateIn(
        scope = scope,
        started = SharingStarted.Eagerly,
        initialValue = UiEffectsPolicy.resolve(
            crtPreference = prefs.crtEffectsEnabled,
            glassPreference = prefs.glassEffectsEnabled,
            hardwareTier = if (_deviceTier.value == DeviceTier.CONSTRAINED) {
                DeviceHardwareTier.CONSTRAINED
            } else {
                prefs.hardwareTier
            },
            powerState = displayPowerMonitor.telemetry.value.powerState,
            reducedMotion = prefs.reduceMotionEnabled,
            motionProfile = ViewerHostBridge.resolveLayoutPackMotionProfile(prefs.layoutKey),
        ),
    )

    /** Semantic Large Type typography scale across all layout packs. */
    val largeTypeEnabled = MutableStateFlow(prefs.largeTypeEnabled)

    /** Independent Compact Density Mode override applying tighter spacing while keeping 48dp touch targets. */
    val compactDensityEnabled = MutableStateFlow(prefs.compactDensityEnabled)

    /** Optional compact bottom-bar slot replaced by Groups ("" = default 6-item compact bar). */
    val compactGroupsSlot = MutableStateFlow(prefs.compactGroupsSlot)
    val desktopFloatersEnabled = MutableStateFlow(prefs.desktopFloatersEnabled)

    /** Debug builds only: a tab to switch to (set by an intent extra). */
    val debugTab = MutableStateFlow<String?>(null)

    /** Set when the resident picks someone to message; the chat screen opens that conversation. */
    val imTarget = MutableStateFlow<Pair<UUID, String>?>(null)

    /** Active resident or in-world object L$ payment modal target, or null when closed. */
    val paymentTarget = MutableStateFlow<PaymentTarget?>(null)

    /** Active resident profile modal target (self or another resident), or null when closed. */
    val profileTarget = MutableStateFlow<Pair<UUID, String>?>(null)

    /** Active inventory share picker modal target (recipient resident), or null when closed. */
    val inventoryShareTarget = MutableStateFlow<InventoryShareTarget?>(null)

    /** Pending inventory drag payload dropped onto the Chat tab selector to be handled by ChatScreen. */
    val pendingChatDropPayload = MutableStateFlow<app.linkpoint.viewer.ui.InventoryDragPayload?>(null)

    /** Latest inventory share outcome reported to the originating social surface. */
    val inventoryShareFeedback = MutableStateFlow<InventoryShareFeedback?>(null)
    private var inventoryShareFeedbackSeq = 0L

    /** Active Report Abuse modal target (resident, object, or general region report), or null when closed. */
    val abuseReportTarget = MutableStateFlow<AbuseReportTarget?>(null)

    /** Set when the resident opens a group chat from Groups; the chat screen switches to Groups and starts the session. */
    val groupTarget = MutableStateFlow<Pair<UUID, String>?>(null)

    /** Set when the resident starts or opens an ad-hoc conference; ChatScreen opens it in Messages. */
    val conferenceTarget = MutableStateFlow<Pair<UUID, String>?>(null)

    /** In-memory per-thread sent-message history buffers cleared on account switch or logout. */
    val chatSentHistory = ChatSentHistoryStore()

    /** In-memory session-scoped map of dismissed 1-to-1 IM peers to dismissal timestamps. */
    val dismissedImThreads = ImDismissedThreadStore()

    /** In-memory session-scoped chat thread selection, filters, transcript search, and scroll anchors. */
    val chatNavigationState = ChatNavigationStateStore()

    /** One-shot request to open ChatScreen on a specific sub-tab (`0` = Local, `1` = Messages, `2` = Groups). */
    val chatTabTarget = MutableStateFlow<Pair<Long, Int>?>(null)

    /** One-shot request to expand the notices panel for a group opened via a group notice notification. */
    val groupNoticeTarget = MutableStateFlow<UUID?>(null)
    internal var chatNavSeq = 0L

    /** Optional target sub-tab inside PeopleHubScreen (e.g. legacy `debug_tab=RADAR` -> Nearby). */
    val peopleHubTab = MutableStateFlow<app.linkpoint.viewer.ui.PeopleHubTab?>(null)

    /** External SLurl destination waiting to prefill LoginScreen's start location when disconnected. */
    val pendingLoginDestination = MutableStateFlow<SlurlDestination?>(null)

    /** Inbound `linkpoint://pair/local-region?...` invite (e.g. via NFC tap) awaiting confirmation. */
    val pendingLocalRegionPairing = MutableStateFlow<app.linkpoint.core.tools.PairingPayload.LocalRegion?>(null)

    /** Inbound resident pass, group invite, or L$ payment request queued while disconnected. */
    val pendingDisconnectedPassPayload = MutableStateFlow<app.linkpoint.core.tools.PairingPayload?>(null)

    /** Inbound shared image/text or Upload Texture shortcut queued for AssetUploadScreen. */
    val pendingInboundUpload = MutableStateFlow<PendingInboundUpload?>(null)

    /** Inbound shared plain text awaiting in-app destination selection or Direct Share routing. */
    val pendingInboundTextShare = MutableStateFlow<PendingInboundTextShare?>(null)

    /** Disconnected launcher shortcut action (Teleport Home / Favorite Landmark) queued until login. */
    val pendingShortcutAction = MutableStateFlow<PendingShortcutAction?>(null)

    /** External SLurl destination awaiting explicit resident confirmation before teleporting in-session. */
    val pendingTeleportPrompt = MutableStateFlow<SlurlDestination?>(null)

    /** Event reminder SLURL targeting a different grid than the active grid, awaiting explicit user confirmation. */
    data class CrossGridReminderTeleportPrompt(
        val slurl: String,
        val reminderGridScope: String,
        val activeGridScope: String,
        val reminderId: String? = null,
    )

    val pendingCrossGridReminderTeleport = MutableStateFlow<CrossGridReminderTeleportPrompt?>(null)

    /** SLurl destination queued from chat or social cards to prefill and view on the World Map tab. */
    val pendingMapDestination = MutableStateFlow<SlurlDestination?>(null)

    /** Pending `secondlife:///app/chat/<channel>/<text>` command awaiting explicit user confirmation. */
    val pendingChatCommandPrompt = MutableStateFlow<PendingChatCommand?>(null)

    /** Pending `linkpoint://routine/<id>` trigger awaiting explicit user confirmation. */
    val pendingRoutineTrigger = MutableStateFlow<PendingRoutineTrigger?>(null)

    /** In-app group profile inspector opened via a `secondlife:///app/group/<uuid>/about` URI. */
    val groupInspectorState = MutableStateFlow<UriGroupInspectorState?>(null)

    /** In-app parcel info inspector opened via a `secondlife:///app/parcel/<uuid>/about` URI. */
    val parcelInspectorState = MutableStateFlow<UriParcelInspectorState?>(null)

    /** Pending sensitive agent action URI (`pay`, `offerteleport`, `requestfriend`, `removefriend`, `mute`, `unmute`). */
    val pendingAgentActionPrompt = MutableStateFlow<PendingUriAgentAction?>(null)

    /** Object info bottom sheet opened via a `secondlife:///app/objectim/<uuid>?...` URI. */
    val pendingObjectImInfo = MutableStateFlow<PendingObjectImInfo?>(null)

    /** In-app experience profile inspector opened via a `secondlife:///app/experience/<uuid>/profile` URI. */
    val experienceInspectorState = MutableStateFlow<UriExperienceInspectorState?>(null)

    /** In-app classified inspector opened via a `secondlife:///app/classified/<uuid>/about` URI. */
    val classifiedInspectorState = MutableStateFlow<UriClassifiedInspectorState?>(null)

    /** In-app event inspector opened via a `secondlife:///app/event/<id>/about` URI. */
    val eventInspectorState = MutableStateFlow<UriEventInspectorState?>(null)

    /** Transient command token for an unsupported `secondlife:///app/<command>` URI notice. */
    val pendingUnsupportedUriNotice = MutableStateFlow<String?>(null)

    internal var groupInspectorJob: kotlinx.coroutines.Job? = null
    internal var parcelInspectorJob: kotlinx.coroutines.Job? = null
    internal var experienceInspectorJob: kotlinx.coroutines.Job? = null
    internal var classifiedInspectorJob: kotlinx.coroutines.Job? = null
    internal var eventInspectorJob: kotlinx.coroutines.Job? = null

    /** Persisted + live recent teleport locations for the searchable dropdown picker (newest first). */
    val recentTeleportLocations = MutableStateFlow(prefs.loadRecentTeleportLocations(prefs.gridKey))

    /** Aurora-Viewer shader, god-rays, sky-aurora, fog, bloom, and progressive streaming config. */
    val auroraSettings = MutableStateFlow(
        AuroraRenderSettings(
            godRaysEnabled = prefs.auroraGodRaysEnabled,
            godRaysIntensity = prefs.auroraGodRaysIntensity,
            skyAuroraEnabled = prefs.auroraSkyEnabled,
            skyAuroraIntensity = prefs.auroraSkyIntensity,
            skyAuroraForcePreview = false,
            fogDensityMultiplier = prefs.auroraFogDensityMultiplier,
            bloomStrength = prefs.auroraBloomStrength,
            progressiveAvatarStreaming = prefs.auroraProgressiveAvatarStreaming,
            avatarLoadingSilhouetteMode = prefs.auroraAvatarLoadingSilhouetteMode,
        ).normalized(),
    )

    /** Live avatar quick hover-height offset in meters (`-2.00..+2.00`). */
    val localHoverHeight = MutableStateFlow(0f)
    internal val hoverSyncDebouncer = HoverSyncDebouncer.forSession(scope, session)

    /** Aurora dynamic weather settings (persisted preset + live intensity/wind/lightning). */
    val weatherSettings = MutableStateFlow(WeatherPreset.fromKey(prefs.weatherPresetKey).toSettings())

    /** Hoisted Phototools & Quick-Prefs sky preset and sun orientation state (persisted across restarts). */
    val phototoolsSkyState = MutableStateFlow(prefs.loadPhototoolsSkyState())

    /** Filament cinematic color grading, look filters, Depth of Field, and Studio Backdrops. */
    val cinematicLook = MutableStateFlow(prefs.loadCinematicLook())

    /** Ephemeral live A/B comparison state (press-and-hold bypass, split-wipe, pinned reference A). Never persisted. */
    val cinematicLookComparison = MutableStateFlow(CinematicLookComparisonState.DEFAULT)
    val savedLookPresets = MutableStateFlow(prefs.loadSavedLookPresets())

    /** Unified Phototools scene presets linking EEP sky/weather, PostFX look, render quality, and optional camera pose. */
    val unifiedVisualPresets = MutableStateFlow(prefs.loadUnifiedVisualPresets())
    val activeUnifiedPresetId = MutableStateFlow<String?>(null)
    val lastUnifiedPresetApplyResult = MutableStateFlow<UnifiedPresetApplyResult?>(null)

    fun saveUnifiedVisualPreset(
        name: String,
        includeDomains: Set<UnifiedPresetDomain>,
        cameraRig: CameraRig? = null,
    ): UnifiedVisualPreset? = auroraWeatherController.saveUnifiedVisualPreset(name, includeDomains, cameraRig)

    fun overwriteUnifiedVisualPreset(
        id: String,
        includeDomains: Set<UnifiedPresetDomain>,
        cameraRig: CameraRig? = null,
    ): UnifiedVisualPreset? = auroraWeatherController.overwriteUnifiedVisualPreset(id, includeDomains, cameraRig)

    fun renameUnifiedVisualPreset(
        id: String,
        newName: String,
    ): Boolean = auroraWeatherController.renameUnifiedVisualPreset(id, newName)

    fun deleteUnifiedVisualPreset(id: String) = auroraWeatherController.deleteUnifiedVisualPreset(id)

    suspend fun applyUnifiedVisualPreset(
        preset: UnifiedVisualPreset,
        domains: Set<UnifiedPresetDomain> = preset.includedDomains,
        cameraRig: CameraRig? = null,
        onCameraChanged: () -> Unit = {},
    ): UnifiedPresetApplyResult = auroraWeatherController.applyUnifiedVisualPreset(preset, domains, cameraRig, onCameraChanged)

    fun clearUnifiedPresetNotice() = auroraWeatherController.clearUnifiedPresetNotice()

    /** Black Dragon–inspired local Avatar Poser state and saved user presets. */
    val avatarPoseState = MutableStateFlow(AvatarPoseState.INACTIVE)
    val multiAvatarPoseState = MutableStateFlow(MultiAvatarPoseState.EMPTY)
    val avatarPoseTimelineState = MutableStateFlow(AvatarPoseTimelineState.EMPTY)
    val customPosePresets = MutableStateFlow(AvatarPoser.parsePresets(prefs.savedPosePresetsJson))
    val customGroupPosePresets = MutableStateFlow(AvatarPoser.parseGroupPresets(prefs.savedGroupPosePresetsJson))

    /** Floating 3D Mini-Map HUD & active waypoint state. */
    val miniMapState = MutableStateFlow(
        MiniMapState(
            visible = prefs.miniMapVisible,
            autoCenter = prefs.miniMapAutoCenter,
            showChatRings = prefs.miniMapShowChatRings,
            showWhisperRing = prefs.miniMapShowWhisperRing,
            showChatRing = prefs.miniMapShowChatRing,
            showShoutRing = prefs.miniMapShowShoutRing,
            showObjects = prefs.miniMapShowObjects,
            showPropertyLines = prefs.miniMapShowPropertyLines,
            showParcelsForSale = prefs.miniMapShowParcelsForSale,
        ),
    )

    internal var miniMapTrackingBeaconOwned: Boolean = false

    /** One-shot camera preset request triggered by MCP agents (`requestId to presetKey`). */
    val pendingCameraPreset = MutableStateFlow<Pair<Long, String>?>(null)

    /** One-shot avatar skeleton reset request observed by WorldScreen to invoke `renderer.resetAvatarSkeleton`. */
    val pendingSkeletonReset = MutableStateFlow<Long?>(null)

    val mcpBridge = McpSessionBridgeImpl(this)
    val quickRoutineRunner = QuickRoutineRunner(policy = mcpPolicy, bridge = mcpBridge)
    val quickRoutineStatus: StateFlow<QuickRoutineStatus> = quickRoutineRunner.status
    val canUndoQuickRoutineStateFlow = MutableStateFlow(false)
    val canUndoQuickRoutine: StateFlow<Boolean> = canUndoQuickRoutineStateFlow.asStateFlow()
    internal val recentCommandPaletteIdsStateFlow = MutableStateFlow<List<String>>(emptyList())
    val recentCommandPaletteIds: StateFlow<List<String>> = recentCommandPaletteIdsStateFlow.asStateFlow()
    val customRoutinesState = MutableStateFlow(prefs.loadCustomRoutines(prefs.activeGridCacheKey))
    val customRoutines: StateFlow<List<QuickRoutine>> = customRoutinesState.asStateFlow()
    val allRoutinesState = MutableStateFlow(
        BuiltInRoutines.ALL + customRoutinesState.value,
    )
    val allRoutines: StateFlow<List<QuickRoutine>> = allRoutinesState.asStateFlow()
    val automationRulesState = MutableStateFlow(
        (prefs.loadAutomationRules(prefs.activeGridCacheKey) ?: DefaultAutomationRules.STARTER_RULES).map { rule ->
            if (rule.gridScope.isBlank()) rule.copy(gridScope = prefs.activeGridCacheKey) else rule
        },
    )
    val automationRules: StateFlow<List<AutomationRule>> = automationRulesState.asStateFlow()
    val automationBannerStateFlow = MutableStateFlow<AutomationBannerState?>(null)
    val automationBannerState: StateFlow<AutomationBannerState?> = automationBannerStateFlow.asStateFlow()
    val parcelVenueProfileStore = ParcelVenueProfileStore(prefs)
    val parcelVenueProfileController = ParcelVenueProfileController(
        store = parcelVenueProfileStore,
        captureBaseline = { ParcelVenueProfileController.captureViewerBaseline(this) },
        captureRuntimeCaps = { ParcelVenueProfileController.captureViewerRuntimeCaps(this) },
        applyProfileSnapshot = { resolved -> ParcelVenueProfileController.applyResolvedToViewer(this, resolved) },
        restoreBaseline = { baseline, caps -> ParcelVenueProfileController.restoreBaselineToViewer(this, baseline, caps) },
        emitBanner = { banner -> automationBannerStateFlow.value = banner },
    )
    val parcelVenueProfileState: StateFlow<ParcelVenueUiState> = parcelVenueProfileController.uiState
    val automationRuleEngine = AutomationRuleEngine(
        runner = quickRoutineRunner,
        policy = mcpPolicy,
        scope = scope,
        rulesProvider = { automationRulesState.value },
        routinesProvider = { allRoutinesState.value },
        onBeforeExecute = { rule, routine, reason ->
            mcpController.onBeforeAutomaticRuleExecute(rule, routine, reason)
        },
    )
    val mcpStatus: StateFlow<McpRuntimeStatus> = McpRuntime.status
    val mcpRelayState: StateFlow<McpRelayConnectionState> = McpRuntime.relayState
    val mcpPermissions = mcpPolicy.permissions

    // Declared before mcpApprovalNotifications and init {} because mcpApprovalNotifications.start()
    // runs inside init {} and synchronously reads toneRotationDispatcher via channelRegistrationContextProvider.
    var toneRotationDispatcher: kotlinx.coroutines.CoroutineDispatcher = Dispatchers.IO
    internal val toneRequestCoordinator = NotificationToneRequestCoordinator(this)

    val mcpPendingApprovals = mcpPolicy.pendingApprovals
    val mcpApprovalNotifications = McpApprovalNotificationController(
        scope = scope,
        pendingApprovals = mcpPolicy.pendingApprovals,
        appInForeground = appInForeground,
        isInPictureInPictureMode = isInPictureInPictureMode,
        poster = AndroidMcpApprovalNotificationPoster(
            context = app,
            ensureChannels = { backgroundNotifications.ensureChannelsRegistered() },
            ensureChannelsWithContext = { backgroundNotifications.ensureChannelsRegistered(it) },
            channelConfigProvider = { channel ->
                BackgroundNotificationChannelConfig(
                    revision = notificationChannelRevisions.value[channel] ?: prefs.notificationChannelRevision(channel.channelId),
                    toneUri = notificationToneUris.value[channel],
                )
            },
        ),
        doNotDisturb = session.doNotDisturb,
        notifyMcpApprovals = notifyMcpApprovals,
        channelRegistrationContextProvider = { toneRotationDispatcher },
    )
    val mcpAuditLog = mcpPolicy.auditLog
    val mcpKillSwitchEngaged = mcpPolicy.killSwitchEngaged
    val mcpApprovalTimeoutMs: StateFlow<Long> = mcpPolicy.approvalTimeoutMs
    val mcpAppFunctionsEnabled = MutableStateFlow(prefs.mcpAppFunctionsEnabled)
    val externalRoutineIntentEnabled = MutableStateFlow(prefs.externalRoutineIntentEnabled)
    val appFunctionsSync = AppFunctionsSyncController(
        backend = PlatformAppFunctionStateBackend(app),
        initialMasterEnabled = prefs.mcpAppFunctionsEnabled,
    )
    val appFunctionsSyncState: StateFlow<AppFunctionsSyncSnapshot> =
        appFunctionsSync.state
    val mcpAccessScope = MutableStateFlow(prefs.mcpAccessScope)
    val mcpLanEnabled = MutableStateFlow(
        prefs.mcpAccessScope == McpAccessScope.LAN || prefs.mcpAccessScope == McpAccessScope.REMOTE_PUBLIC,
    )
    val mcpPublicEndpointUrl = MutableStateFlow(prefs.mcpPublicEndpointUrl)
    val mcpRelayUrl = MutableStateFlow(prefs.mcpRelayUrl)
    val mcpPort = MutableStateFlow(prefs.mcpPort)
    val mcpTokensMutex = Mutex()
    val mcpBearerToken = MutableStateFlow("")
    val mcpRelayToken = MutableStateFlow("")
    val externalRoutineTriggerToken = MutableStateFlow("")

    /** Live UI navigation & overlay telemetry + remote automation triggers for MCP App Control. */
    val activeAppTab = MutableStateFlow("CHAT")
    private val chatScreenVisibleCount = java.util.concurrent.atomic.AtomicInteger(0)
    val chatScreenVisible = MutableStateFlow(false)
    fun setChatScreenVisible(visible: Boolean) {
        val next = if (visible) {
            chatScreenVisibleCount.incrementAndGet()
        } else {
            chatScreenVisibleCount.updateAndGet { current -> (current - 1).coerceAtLeast(0) }
        }
        chatScreenVisible.value = next > 0
    }
    val subViews = ScreenSubViewRegistry()
    val buildTransformClipboard = MutableStateFlow(BuildTransformClipboard())
    val buildShapeClipboard = MutableStateFlow(BuildShapeClipboard())
    val buildGridSettings = MutableStateFlow(prefs.loadBuildGridSettings())

    fun updateBuildGridSettings(transform: (app.linkpoint.core.scene.BuildGridSettings) -> app.linkpoint.core.scene.BuildGridSettings) {
        val next = transform(buildGridSettings.value).sanitized()
        if (next == buildGridSettings.value) return
        prefs.saveBuildGridSettings(next)
        buildGridSettings.value = next
    }

    val defaultCreationPermissions = MutableStateFlow(prefs.loadDefaultCreationPermissions())

    fun updateDefaultCreationPermissions(
        transform: (app.linkpoint.core.model.DefaultCreationPermissions) -> app.linkpoint.core.model.DefaultCreationPermissions,
    ) {
        val next = transform(defaultCreationPermissions.value).sanitized()
        if (next == defaultCreationPermissions.value) return
        prefs.saveDefaultCreationPermissions(next)
        defaultCreationPermissions.value = next
    }

    private val lslFolders = LslLocalIncludeFolderController(app, prefs)
    val lslPreprocessorConfig = lslFolders.lslPreprocessorConfig
    internal val safUriGrantReleaser = SafUriGrantReleaser(this)

    fun releaseUnreferencedSafReadGrant(uriString: String?): Boolean = safUriGrantReleaser.releaseIfUnreferenced(uriString)

    fun captureLslFolderSelectionVersion(): Long = lslFolders.captureLslFolderSelectionVersion()

    fun updateLslPreprocessorConfig(
        transform: (app.linkpoint.core.lsl.LslPreprocessorConfig) -> app.linkpoint.core.lsl.LslPreprocessorConfig,
    ) = lslFolders.updateLslPreprocessorConfig(transform)

    internal fun reloadLslPreprocessorConfigFromPrefs() = lslFolders.reloadLslPreprocessorConfigFromPrefs()

    fun setLslLocalIncludeFolder(
        treeUri: android.net.Uri,
        expectedSelectionVersion: Long = captureLslFolderSelectionVersion(),
        expectedFolderUri: String? = lslPreprocessorConfig.value.localIncludeFolderUri,
    ): Result<Unit> = lslFolders.setLslLocalIncludeFolder(treeUri, expectedSelectionVersion, expectedFolderUri)

    fun clearLslLocalIncludeFolder(): Result<Unit> = lslFolders.clearLslLocalIncludeFolder()

    fun hasPersistedLslIncludeFolderPermission(
        uriString: String? = lslPreprocessorConfig.value.localIncludeFolderUri,
    ): Boolean = lslFolders.hasPersistedLslIncludeFolderPermission(uriString)

    /** Session-scoped inventory clipboard (Copy/Paste/Paste as Link); never persisted. */
    val inventoryClipboard = MutableStateFlow<List<InventoryClipboardItem>>(emptyList())

    /** Session-scoped inventory folder paths and tab-aware Back/Forward navigation controller; never persisted. */
    val inventoryNavigation = InventoryNavigationController(subViews = subViews)

    /** Session-scoped inventory Back/Forward folder navigation history; backed by [inventoryNavigation]. */
    val inventoryNavigationHistory: MutableStateFlow<InventoryNavigationHistoryState>
        get() = inventoryNavigation.history

    /** Session-scoped bounded inventory Undo/Redo coordinator; never persisted. */
    val inventoryUndoCoordinator = InventoryUndoCoordinator()

    /** Session-scoped per-instance inventory pane state and dual-pane coordinator; never persisted. */
    val inventoryPaneCoordinator = InventoryMultiPaneCoordinator()
    private val navigationRequestSeq = java.util.concurrent.atomic.AtomicLong(0L)
    val activePeopleHubTab = MutableStateFlow<String?>(null)
    val pendingTabNavigation = MutableStateFlow<Pair<Long, String>?>(null)
    val pendingTabReturnPreserve = MutableStateFlow<Long?>(null)
    val pendingInventoryReveal = MutableStateFlow<PendingInventoryRevealRequest?>(null)
    val pendingWearableEdit = MutableStateFlow<PendingWearableEditRequest?>(null)
    val pendingBuildStudioEdit = MutableStateFlow<PendingBuildStudioEditRequest?>(null)
    val pendingDesktopBuildCommand = MutableStateFlow<PendingDesktopBuildCommand?>(null)
    val buildUndoRedoAvailability = MutableStateFlow(BuildUndoRedoAvailability())
    val activeMoreSubscreen = MutableStateFlow<String?>(null)
    val pendingMoreNavigation = MutableStateFlow<Pair<Long, String?>?>(null)
    val pendingGroupLandNavigation = MutableStateFlow<Pair<Long, UUID>?>(null)
    val pendingMorePush = MutableStateFlow<Long?>(null)
    val activeWorldToolName = MutableStateFlow("NONE")
    val pendingWorldToolNavigation = MutableStateFlow<Pair<Long, String>?>(null)
    val pendingHud2dEditLayoutRequest = MutableStateFlow<Long?>(null)
    val zenModeActive = MutableStateFlow(layoutPackController.layoutState.value.zen)
    val pendingZenModeRequest = MutableStateFlow<Pair<Long, Boolean>?>(null)
    val activeStartupOverlay = MutableStateFlow("NONE")
    val pendingStartupOverlayNavigation = MutableStateFlow<Pair<Long, String>?>(null)
    val latestWorldStats = MutableStateFlow(WorldStats())

    private val resourcesReleased = java.util.concurrent.atomic.AtomicBoolean(false)
    private val spokenReadoutOutputListenerLock = Any()
    private var spokenReadoutNoisyReceiver: BroadcastReceiver? = null
    private var spokenReadoutAudioDeviceCallback: AudioDeviceCallback? = null
    private val exactAlarmPermissionReceiverLock = Any()
    private var exactAlarmPermissionReceiver: BroadcastReceiver? = null

    private fun onUiAudioSurfaceChanged(active: Boolean) {
        if (active) {
            syncSystemAudioPolicyObservation(uiAudioSurfaceActive = true)
        } else {
            syncSystemAudioPolicyObservation(uiAudioSurfaceActive = false)
            uiSounds.onAppBackgrounded()
            ViewerHostBridge.flushOfflineBuildStudioAutosave(this)
        }
    }

    internal fun syncSystemAudioPolicyObservation(
        uiAudioSurfaceActive: Boolean = this.uiAudioSurfaceActive.value,
        spokenReadoutEnabled: Boolean = audioSettings.value.spokenReadoutEnabled,
        dndPresenceSyncEnabled: Boolean = syncAndroidDndToBusy.value,
        commuteBriefingActive: Boolean = commuteBriefingController.state.value.isActive,
    ) {
        if (resourcesReleased.get()) return
        if (uiAudioSurfaceActive || spokenReadoutEnabled || dndPresenceSyncEnabled || commuteBriefingActive) {
            systemAudioPolicyGate.startObserving()
            systemAudioPolicyGate.warmUpAsync()
        } else {
            systemAudioPolicyGate.stopObserving()
        }
    }

    internal fun registerSpokenReadoutOutputListeners() {
        synchronized(spokenReadoutOutputListenerLock) {
            if (resourcesReleased.get()) return
            if (spokenReadoutNoisyReceiver == null) {
                val receiver = object : BroadcastReceiver() {
                    override fun onReceive(context: Context?, intent: Intent?) {
                        if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                            spokenReadout.onAudioBecomingNoisy()
                        }
                    }
                }
                val registered = runCatching {
                    val _ = ContextCompat.registerReceiver(
                        app,
                        receiver,
                        IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
                        ContextCompat.RECEIVER_NOT_EXPORTED,
                    )
                }.isSuccess
                if (registered) {
                    spokenReadoutNoisyReceiver = receiver
                }
            }
            if (spokenReadoutAudioDeviceCallback == null) {
                val am = runCatching { app.getSystemService(AudioManager::class.java) }.getOrNull()
                if (am != null) {
                    val callback = object : AudioDeviceCallback() {
                        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
                            if (!AndroidHeadsetRouteDetector.isHeadsetOutputConnected(app, voiceEngine.audioRoutingState)) {
                                spokenReadout.onAudioBecomingNoisy()
                            }
                        }
                    }
                    val registered = runCatching {
                        am.registerAudioDeviceCallback(callback, null)
                    }.isSuccess
                    if (registered) {
                        spokenReadoutAudioDeviceCallback = callback
                    }
                }
            }
        }
    }

    internal fun unregisterSpokenReadoutOutputListeners() {
        val receiver: BroadcastReceiver?
        val callback: AudioDeviceCallback?
        synchronized(spokenReadoutOutputListenerLock) {
            receiver = spokenReadoutNoisyReceiver
            spokenReadoutNoisyReceiver = null
            callback = spokenReadoutAudioDeviceCallback
            spokenReadoutAudioDeviceCallback = null
        }
        if (receiver != null) {
            val _ = runCatching { app.unregisterReceiver(receiver) }
        }
        if (callback != null) {
            val am = runCatching { app.getSystemService(AudioManager::class.java) }.getOrNull()
            if (am != null) {
                val _ = runCatching { am.unregisterAudioDeviceCallback(callback) }
            }
        }
    }

    internal fun registerExactAlarmPermissionReceiver() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        synchronized(exactAlarmPermissionReceiverLock) {
            if (resourcesReleased.get() || exactAlarmPermissionReceiver != null) return
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context?, intent: Intent?) {
                    if (intent?.action == AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED) {
                        backgroundKeepaliveScheduler.sync()
                    }
                }
            }
            val registered = runCatching {
                val _ = ContextCompat.registerReceiver(
                    app,
                    receiver,
                    IntentFilter(AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED),
                    ContextCompat.RECEIVER_NOT_EXPORTED,
                )
            }.isSuccess
            if (registered) {
                exactAlarmPermissionReceiver = receiver
            }
        }
    }

    private fun unregisterExactAlarmPermissionReceiver() {
        val receiver = synchronized(exactAlarmPermissionReceiverLock) {
            exactAlarmPermissionReceiver.also { exactAlarmPermissionReceiver = null }
        }
        if (receiver != null) {
            val _ = runCatching { app.unregisterReceiver(receiver) }
        }
    }

    internal fun releaseResources() {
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
        val _ = runCatching { notificationTonePreview.release() }
        val _ = runCatching { inventorySoundPreview.release() }
        val _ = runCatching { incomingCallRingtone.release() }
        val _ = runCatching { voiceTelecomCoordinator.close() }
        val _ = runCatching { castCoordinator.release() }
        val _ = runCatching { audioFocusCoordinator.release() }
        val _ = runCatching { sharedRenderPool.shutdown() }
    }

    /**
     * Cancels [scope] and synchronously releases audio, voice, policy, and render-pool resources.
     * Safe to call multiple times and under Robolectric's paused main looper where
     * `Job.invokeOnCompletion` may not fire while child coroutines are suspended on `Dispatchers.Main`.
     */
    fun close() {
        val _ = runCatching { layoutPackController.commitLayoutState() }
        val _ = runCatching { scope.coroutineContext[kotlinx.coroutines.Job]?.cancel() }
        releaseResources()
    }

    private val pendingGridCacheJobs = java.util.concurrent.CopyOnWriteArrayList<Job>()

    init {
        wireSessionAndRegionCollectors()
        wirePresenceAndNotificationCollectors()
        wireAudioAndVoiceCollectors()
        wireWearAndShortcutCollectors()
        scheduleStartupPendingGridStoragePurgeDrain()
    }

    fun silenceIncomingCallRingtone() = silenceIncomingCallRingtoneImpl()

    fun acceptIncomingVoiceCall(
        callId: String?,
        fromTelecomAnswer: Boolean = false,
    ) = acceptIncomingVoiceCallImpl(callId, fromTelecomAnswer)

    fun rejectIncomingVoiceCall(callId: String? = null) = rejectIncomingVoiceCallImpl(callId)

    fun toggleVoiceMute() = toggleVoiceMuteImpl()

    /** Routes WebRTC voice output to [deviceType] and remembers Speaker vs Earpiece handheld preference. */
    fun selectVoiceAudioRoute(deviceType: Int): Boolean = selectVoiceAudioRouteImpl(deviceType)

    /** Toggles WebRTC voice output between built-in Speakerphone and Earpiece. */
    fun toggleVoiceSpeakerphone(): Boolean = toggleVoiceSpeakerphoneImpl()

    /** Refreshes the list of available voice audio routes for the route picker UI. */
    fun refreshVoiceAudioRoutes() = refreshVoiceAudioRoutesImpl()

    /** Re-zeros the shared Android 13+ head tracker orientation to face forward. */
    fun recenterHeadTracking() = recenterHeadTrackingImpl()

    fun hangUpVoiceCall() = hangUpVoiceCallImpl()

    fun openVoiceCallUi() = openVoiceCallUiImpl()

    fun openRegionRestartEvacuationUi() = openRegionRestartEvacuationUiImpl()

    suspend fun handleIncomingVoiceCallTimedOut(call: app.linkpoint.core.voice.IncomingVoiceCall) = handleIncomingVoiceCallTimedOutImpl(call)

    /** Dismisses any active incoming voice call notification off the main thread. */
    fun dismissIncomingVoiceCallNotificationAsync(expectedCallId: String? = null) = dismissIncomingVoiceCallNotificationAsyncImpl(expectedCallId)

    /** Initiates a return P2P or group voice call from a missed-call card or notification. */
    fun callBackMissedVoiceCall(
        sessionId: UUID,
        label: String,
        isGroupCall: Boolean,
        targetAgentId: UUID? = null,
        notificationId: String? = null,
    ) = callBackMissedVoiceCallImpl(sessionId, label, isGroupCall, targetAgentId, notificationId)

    fun setVoicePttEnabled(enabled: Boolean) = setVoicePttEnabledImpl(enabled)

    fun setVoicePttToggleMode(toggle: Boolean) = setVoicePttToggleModeImpl(toggle)

    fun isSpatialHeadsetHookPttActive(): Boolean = isSpatialHeadsetHookPttActiveImpl()

    fun releaseHardwarePttHold(clearToggleDownTracking: Boolean = false) = releaseHardwarePttHoldImpl(clearToggleDownTracking)

    fun dispatchBackgroundHeadsetPttMediaButton(mediaButtonIntent: Intent?): Boolean = dispatchBackgroundHeadsetPttMediaButtonImpl(mediaButtonIntent)

    fun setVoiceHardwarePttBinding(binding: HardwarePttBinding) = setVoiceHardwarePttBindingImpl(binding)

    fun login(
        grid: Grid,
        name: String,
        password: String,
        remember: Boolean,
        start: String,
        mfaToken: String,
        savePassword: Boolean = prefs.savePasswordEnabled,
        tosAccepted: Boolean = prefs.tosAccepted(grid.key),
        isAutoReconnect: Boolean = false,
        passwordEditedManually: Boolean = false,
    ) = loginImpl(
        grid = grid,
        name = name,
        password = password,
        remember = remember,
        start = start,
        mfaToken = mfaToken,
        savePassword = savePassword,
        tosAccepted = tosAccepted,
        isAutoReconnect = isAutoReconnect,
        passwordEditedManually = passwordEditedManually,
    )

    /** Immediately cancels any in-flight login HTTP request, auto-reconnect loop, region handshake, or logout wait. */
    fun cancelLogin() = cancelLoginImpl()

    fun clearRetainedChat() = clearRetainedChatImpl()

    fun dismissDisconnectNotice() = dismissDisconnectNoticeImpl()

    /** Manually retries pending recovery tasks and requests coordinated transport recovery if active. */
    fun retryActiveRecovery() = retryActiveRecoveryImpl()

    /** Wakes any scheduled auto-reconnect backoff immediately and triggers active recovery. */
    fun retryAutoReconnectNow() = retryAutoReconnectNowImpl()

    /** Cancels any active or exhausted auto-reconnect loop and tears down its foreground service and continuity state. */
    fun cancelAutoReconnect() = cancelAutoReconnectImpl()

    fun clearLoginPrompt() = clearLoginPromptImpl()

    fun savedCustomCameraSnap(): CameraSnapAngle? = CameraSnapAngle.parse(prefs.customCameraSnapRaw)

    fun saveCustomCameraSnap(angle: CameraSnapAngle) {
        prefs.customCameraSnapRaw = angle.serialize()
    }

    fun clearSavedPasswordFor(gridKey: String, name: String) {
        prefs.clearSavedPassword(gridKey, name)
        savedPasswordCount.value = prefs.savedPasswordCount()
    }

    fun clearAllSavedPasswords() {
        prefs.clearAllSavedPasswords()
        savedPasswordCount.value = prefs.savedPasswordCount()
    }

    private val cacheOverviewRefreshGeneration = java.util.concurrent.atomic.AtomicLong(0L)

    @Volatile
    var lastCacheOverviewRefreshJob: kotlinx.coroutines.Job? = null

    fun setCacheOverviewForTest(overview: CacheOverview) {
        cacheOverviewRefreshGeneration.incrementAndGet()
        lastCacheOverviewRefreshJob?.cancel()
        cacheOverview.value = overview
    }

    fun refreshCacheOverview() {
        val generation = cacheOverviewRefreshGeneration.incrementAndGet()
        lastCacheOverviewRefreshJob?.cancel()
        val job = scope.launch(Dispatchers.IO) {
            gridCacheMutex.withLock {
                val _ = webViewStorage.refreshStorageSnapshot()
                val _ = chatTranslationController.refreshStorageSnapshot()
                val snapshot = caches.overview()
                if (cacheOverviewRefreshGeneration.get() == generation) {
                    cacheOverview.value = snapshot
                }
            }
        }
        lastCacheOverviewRefreshJob = job
        trackGridCacheJob(job)
    }

    @Volatile
    var lastCacheLimitReconfigureJob: kotlinx.coroutines.Job? = null

    enum class StreamingCacheResetAudioMode {
        /** Releases active parcel audio players before reset and reconnects them in `finally`. */
        RELEASE_AND_RECONNECT,

        /** Permanently releases parcel audio and resets metered override before reset without reconnecting. */
        FULL_RELEASE,
    }

    /**
     * Coordinates main-thread teardown of active parcel audio and `VIDEO_OVERLAY` ExoPlayers
     * before a streaming [androidx.media3.datasource.cache.SimpleCache] reset under [gridCacheMutex],
     * then increments [streamingCacheGeneration] and (when applicable) reconnects parcel audio in `finally`.
     */
    suspend fun <T> withStreamingCacheResetLocked(
        resetStreamingCache: Boolean,
        audioMode: StreamingCacheResetAudioMode = StreamingCacheResetAudioMode.RELEASE_AND_RECONNECT,
        afterMainTeardown: () -> Unit = {},
        block: suspend () -> T,
    ): T {
        if (!resetStreamingCache) {
            return block()
        }
        streamingCache.beginStreamingReset()
        return try {
            withContext(Dispatchers.Main) {
                when (audioMode) {
                    StreamingCacheResetAudioMode.RELEASE_AND_RECONNECT -> parcelAudio.releaseActivePlayersForCacheReset()

                    StreamingCacheResetAudioMode.FULL_RELEASE -> {
                        parcelAudio.resetMeteredAudioOverride()
                        parcelAudio.release()
                    }
                }
                activeExoPlayerRegistry.releaseVideoOverlaysForCacheReset()
                afterMainTeardown()
            }
            try {
                block()
            } finally {
                _streamingCacheGeneration.update { it + 1L }
                if (audioMode == StreamingCacheResetAudioMode.RELEASE_AND_RECONNECT) {
                    withContext(Dispatchers.Main + NonCancellable) {
                        parcelAudio.reconnectActiveStreams()
                    }
                }
            }
        } finally {
            streamingCache.endStreamingReset()
        }
    }

    fun applyCacheTotalLimitMbAsync(limitMb: Int): kotlinx.coroutines.Job = scope.launch(Dispatchers.IO) {
        gridCacheMutex.withLock {
            caches.setTotalLimitMb(limitMb)
            val newRoot = caches.rootDirectory()
            val newStreamingLimit = caches.bucketLimitBytes(CacheBucket.STREAMING)
            val newStreamingEnabled = caches.isBucketEnabled(CacheBucket.STREAMING)
            val needsStreamReset = streamingCache.willResetStreamingCache(
                newRootDir = newRoot,
                newStreamingLimitBytes = newStreamingLimit,
                newStreamingEnabled = newStreamingEnabled,
            )
            withStreamingCacheResetLocked(resetStreamingCache = needsStreamReset) {
                streamingCache.reconfigure(
                    newRootDir = newRoot,
                    newStreamingLimitBytes = newStreamingLimit,
                    newDownloadsLimitBytes = caches.bucketLimitBytes(CacheBucket.DOWNLOADS),
                    newStreamingEnabled = newStreamingEnabled,
                    newDownloadsEnabled = caches.isBucketEnabled(CacheBucket.DOWNLOADS),
                )
                caches.enforceGlobalBudget()
                publishCacheOverview(caches.overview())
            }
        }
    }.also {
        lastCacheLimitReconfigureJob = it
        trackGridCacheJob(it)
    }

    fun setCacheTotalLimitMb(limitMb: Int) {
        prefs.cacheTotalLimitMb = limitMb
        val applied = prefs.cacheTotalLimitMb
        cacheTotalLimitMb.value = applied
        val _ = applyCacheTotalLimitMbAsync(applied)
    }

    /** Runs [action] while holding [gridCacheMutex] to serialize cache configuration and transitions. */
    suspend fun <T> withGridCacheLock(action: suspend () -> T): T = gridCacheMutex.withLock { action() }

    fun trackGridCacheJob(job: Job) {
        val _ = pendingGridCacheJobs.add(job)
        val _ = job.invokeOnCompletion { val _ = pendingGridCacheJobs.remove(job) }
    }

    /** Suspends until any in-flight serialized grid cache operation releases [gridCacheMutex]. */
    suspend fun awaitGridCacheIdle() {
        while (true) {
            val jobs = pendingGridCacheJobs.toList()
            if (jobs.isEmpty()) break
            jobs.forEach { it.join() }
        }
        gridCacheMutex.withLock {}
    }

    /**
     * Switch all disk and in-memory caches to [grid]'s isolated namespace before connecting to a
     * session on that grid, preventing cross-grid asset/UUID collisions and data leakage.
     */
    suspend fun switchActiveGridCache(
        grid: Grid,
        updateLindenSession: Boolean = grid.kind != DestinationKind.LINKPOINT_WORLD,
        clearUntilRelogGroupSnoozes: Boolean = true,
        drainPendingPurges: Boolean = updateLindenSession || worldSession.value == null,
        shouldProceedLocked: () -> Boolean = { true },
    ) {
        gridCacheMutex.withLock {
            if (!shouldProceedLocked()) return
            switchActiveGridCacheLocked(
                grid = grid,
                updateLindenSession = updateLindenSession,
                clearUntilRelogGroupSnoozes = clearUntilRelogGroupSnoozes,
                drainPendingPurges = drainPendingPurges,
            )
        }
    }

    fun reloadAutomationPrefs(
        gridScope: String,
        cancelPendingTriggers: Boolean = false,
    ) {
        val canonicalScope = prefs.resolveGridScope(gridScope)
        if (cancelPendingTriggers) {
            automationRuleEngine.onGridSwitched()
        }
        val reloadedRoutines = prefs.loadCustomRoutines(canonicalScope)
        customRoutinesState.value = reloadedRoutines
        allRoutinesState.value = BuiltInRoutines.ALL + reloadedRoutines
        val reloadedRules = (prefs.loadAutomationRules(canonicalScope) ?: DefaultAutomationRules.STARTER_RULES)
            .map { rule -> if (rule.gridScope.isBlank()) rule.copy(gridScope = canonicalScope) else rule }
        automationRulesState.value = reloadedRules
        parcelVenueProfileController.reloadForGrid(canonicalScope)
    }

    fun saveCurrentParcelVenueProfile(autoRevertOnExit: Boolean? = null) = parcelVenueProfileController.saveCurrentParcelProfile(autoRevertOnExit)

    fun setCurrentParcelVenueProfilePaused(paused: Boolean) = parcelVenueProfileController.setCurrentParcelPaused(paused)

    fun setCurrentParcelVenueAutoRevert(autoRevertOnExit: Boolean) = parcelVenueProfileController.setCurrentParcelAutoRevert(autoRevertOnExit)

    fun deleteCurrentParcelVenueProfile() = parcelVenueProfileController.deleteCurrentParcelProfile()

    internal fun reloadGridScopedPrefs(
        targetKey: String,
        gridKey: String,
        clearUntilRelogGroupSnoozes: Boolean = true,
    ) {
        val reloadedOverrides = prefs.loadAvatarOverrideRecords(targetKey)
        avatarOverrideRecords.value = reloadedOverrides
        avatarOverrides.value = reloadedOverrides.mapValues { it.value.override }
        contacts.value = prefs.loadContacts(targetKey)
        chatTranslationAutoThreadIds.value = prefs.loadChatTranslationAutoThreadIds(targetKey)
        chatAiOptOutThreadIds.value = prefs.loadChatAiOptOutThreadIds(targetKey)
        reloadPersistedGroupChatSilence(targetKey, clearUntilRelog = clearUntilRelogGroupSnoozes)
        val reloadedRlvaOwners = prefs.loadRlvaTrustedOwners(targetKey)
        rlvaTrustedOwners.value = reloadedRlvaOwners
        val reloadedRlvaPolicy = prefs.loadRlvaTrustPolicy(targetKey)
        rlvaTrustPolicy.value = reloadedRlvaPolicy
        val reloadedLovenseConfig = prefs.loadLovenseConfig(targetKey)
        lovenseConfig.value = reloadedLovenseConfig
        lastSyncedMaturityRating.value = prefs.loadLastSyncedMaturityRating(targetKey)
        recentTeleportLocations.value = prefs.loadRecentTeleportLocations(gridKey)
        syncFavoriteLandmarkOrderFromPrefs()
        syncUserProtectedFoldersFromPrefs()
        session.setRlvaTrustedOwners(reloadedRlvaOwners)
        session.setRlvaTrustPolicy(reloadedRlvaPolicy)
        session.configureLovense(reloadedLovenseConfig)
        reloadAutomationPrefs(targetKey, cancelPendingTriggers = true)
    }

    internal fun resolveActiveAccountScopeOrNull(): String? {
        val (gridKey, residentName) = resolveEffectiveGridAndResidentOrNull() ?: return null
        return prefs.canonicalAccountScope(gridKey, residentName)
    }

    internal fun resolveActiveLookbookScopeOrNull(): Pair<String, String>? {
        val (gridKey, residentName) = resolveEffectiveGridAndResidentOrNull() ?: return null
        val customGrids = prefs.loadCustomGrids()
        val accountScope = prefs.canonicalAccountScope(gridKey, residentName, customGrids)
        val canonicalGridKey = prefs.canonicalGridCacheKey(gridKey, customGrids)
        return accountScope to canonicalGridKey
    }

    private val lookbookWriteJobsLock = Any()
    private val pendingLookbookWriteJobsByAccount = HashMap<String, MutableSet<Job>>()

    fun trackLookbookWriteJob(
        accountScope: String,
        block: suspend (OutfitLookbookStore.WriteEpoch) -> Unit,
    ): Job {
        val normalizedScope = accountScope.trim()
        val epoch = outfitLookbookStore.currentWriteEpoch(normalizedScope)
        val job = scope.launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
            block(epoch)
        }
        synchronized(lookbookWriteJobsLock) {
            val _ = pendingLookbookWriteJobsByAccount
                .getOrPut(normalizedScope) { LinkedHashSet() }
                .add(job)
        }
        val _ = job.invokeOnCompletion {
            synchronized(lookbookWriteJobsLock) {
                val jobs = pendingLookbookWriteJobsByAccount[normalizedScope]
                if (jobs != null) {
                    val _ = jobs.remove(job)
                    if (jobs.isEmpty()) {
                        val _ = pendingLookbookWriteJobsByAccount.remove(normalizedScope)
                    }
                }
            }
        }
        val _ = job.start()
        return job
    }

    internal fun cancelPendingLookbookWritesForAccount(accountScope: String) {
        val normalizedScope = accountScope.trim()
        if (normalizedScope.isEmpty()) return
        val jobsToCancel = synchronized(lookbookWriteJobsLock) {
            pendingLookbookWriteJobsByAccount.remove(normalizedScope)?.toList().orEmpty()
        }
        for (job in jobsToCancel) {
            job.cancel()
        }
    }

    internal fun cancelPendingLookbookWritesForGrid(gridCacheKey: String) {
        val safeGrid = GridCacheKey.sanitize(gridCacheKey)
        val jobsToCancel = synchronized(lookbookWriteJobsLock) {
            val matchingScopes = pendingLookbookWriteJobsByAccount.keys.filter { scopeKey ->
                OutfitLookbookStore.matchesGrid(scopeKey, safeGrid)
            }
            val collected = ArrayList<Job>()
            for (scopeKey in matchingScopes) {
                pendingLookbookWriteJobsByAccount.remove(scopeKey)?.let { collected.addAll(it) }
            }
            collected
        }
        for (job in jobsToCancel) {
            job.cancel()
        }
    }

    internal fun cancelAllPendingLookbookWrites() {
        val jobsToCancel = synchronized(lookbookWriteJobsLock) {
            val collected = ArrayList<Job>()
            for (jobs in pendingLookbookWriteJobsByAccount.values) {
                collected.addAll(jobs)
            }
            pendingLookbookWriteJobsByAccount.clear()
            collected
        }
        for (job in jobsToCancel) {
            job.cancel()
        }
    }

    internal fun syncOutfitMetadataAsync(
        entries: List<CachedOutfitMetadata>,
        accountScope: String? = resolveActiveAccountScopeOrNull(),
        persistenceScope: SessionPersistenceScope? = null,
        pruneMissing: Boolean = true,
        excludedFolderIds: Set<UUID> = emptySet(),
    ): Job? {
        val targetScope = (persistenceScope?.accountKey ?: accountScope)?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (persistenceScope != null && !isPersistenceScopeActive(persistenceScope)) return null
        return trackLookbookWriteJob(targetScope) { epoch ->
            if (persistenceScope != null && !isPersistenceScopeActive(persistenceScope)) return@trackLookbookWriteJob
            val merged = outfitLookbookStore.syncOutfitMetadataPreservingTagsOrNull(
                accountScope = targetScope,
                entries = entries,
                expectedEpoch = epoch,
                pruneMissing = pruneMissing,
                excludedFolderIds = excludedFolderIds,
            ) ?: return@trackLookbookWriteJob
            if (!currentCoroutineContext().isActive) return@trackLookbookWriteJob
            if (persistenceScope != null && !isPersistenceScopeActive(persistenceScope)) return@trackLookbookWriteJob
            if (outfitLookbookStore.currentWriteEpoch(targetScope) != epoch) return@trackLookbookWriteJob
            outfitTagsByFolder.value = merged
                .asSequence()
                .filter { it.tags.isNotEmpty() }
                .associate { it.folderId to it.tags }
            outfitColorsByFolder.value = merged
                .asSequence()
                .filter { it.dominantColors.isNotEmpty() }
                .associate { it.folderId to it.dominantColors }
            outfitWearHistoryByFolder.value = merged
                .asSequence()
                .filter { it.wearCount > 0 || (it.lastWornAtMs ?: 0L) > 0L }
                .associate {
                    it.folderId to OutfitWearHistory(
                        wearCount = it.wearCount,
                        lastWornAtMs = it.lastWornAtMs,
                    )
                }
            outfitThumbnailRevision.value += 1L
            scheduleAppSearchOutfitsSync(targetScope)
        }
    }

    fun scheduleOutfitAppearanceSnapshotCapture(
        folderId: UUID,
        accountScope: String,
        canonicalGridKey: String,
        delayMs: Long = 750L,
    ): Job {
        val targetScope = accountScope.trim()
        val targetGridKey = canonicalGridKey.trim()
        return trackLookbookWriteJob(targetScope) { epoch ->
            if (delayMs > 0L) {
                delay(delayMs)
            }
            if (!currentCoroutineContext().isActive) return@trackLookbookWriteJob
            if (session.state.value != ConnectionState.CONNECTED) return@trackLookbookWriteJob
            val currentScope = resolveActiveLookbookScopeOrNull()
            if (currentScope != null && (currentScope.first != targetScope || currentScope.second != targetGridKey)) {
                return@trackLookbookWriteJob
            }
            val _ = captureOutfitAppearanceSnapshot(
                folderId = folderId,
                accountScope = targetScope,
                canonicalGridKey = targetGridKey,
                expectedEpoch = epoch,
            )
        }
    }

    private val inventorySnapshotJobsLock = Any()
    private val pendingInventorySnapshotJobsByAccount = HashMap<String, MutableSet<Job>>()

    private fun trackInventorySnapshotWriteJob(
        accountScope: String,
        block: suspend (OfflineInventorySnapshotStore.WriteEpoch) -> Unit,
    ): Job {
        val normalizedScope = accountScope.trim()
        val epoch = offlineInventorySnapshotStore.currentWriteEpoch(normalizedScope)
        val job = scope.launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
            block(epoch)
        }
        synchronized(inventorySnapshotJobsLock) {
            val _ = pendingInventorySnapshotJobsByAccount
                .getOrPut(normalizedScope) { LinkedHashSet() }
                .add(job)
        }
        val _ = job.invokeOnCompletion {
            synchronized(inventorySnapshotJobsLock) {
                val jobs = pendingInventorySnapshotJobsByAccount[normalizedScope]
                if (jobs != null) {
                    val _ = jobs.remove(job)
                    if (jobs.isEmpty()) {
                        val _ = pendingInventorySnapshotJobsByAccount.remove(normalizedScope)
                    }
                }
            }
        }
        val _ = job.start()
        return job
    }

    internal fun cancelPendingInventorySnapshotWritesForAccount(accountScope: String) {
        val normalizedScope = accountScope.trim()
        if (normalizedScope.isEmpty()) return
        val jobsToCancel = synchronized(inventorySnapshotJobsLock) {
            pendingInventorySnapshotJobsByAccount.remove(normalizedScope)?.toList().orEmpty()
        }
        for (job in jobsToCancel) {
            job.cancel()
        }
    }

    internal fun cancelPendingInventorySnapshotWritesForGrid(gridCacheKey: String) {
        val safeGrid = GridCacheKey.sanitize(gridCacheKey)
        val jobsToCancel = synchronized(inventorySnapshotJobsLock) {
            val matchingScopes = pendingInventorySnapshotJobsByAccount.keys.filter { scopeKey ->
                OfflineInventorySnapshotStore.matchesGrid(scopeKey, safeGrid)
            }
            val collected = ArrayList<Job>()
            for (scopeKey in matchingScopes) {
                pendingInventorySnapshotJobsByAccount.remove(scopeKey)?.let { collected.addAll(it) }
            }
            collected
        }
        for (job in jobsToCancel) {
            job.cancel()
        }
    }

    internal fun cancelAllPendingInventorySnapshotWrites() {
        val jobsToCancel = synchronized(inventorySnapshotJobsLock) {
            val collected = ArrayList<Job>()
            for (jobs in pendingInventorySnapshotJobsByAccount.values) {
                collected.addAll(jobs)
            }
            pendingInventorySnapshotJobsByAccount.clear()
            collected
        }
        for (job in jobsToCancel) {
            job.cancel()
        }
    }

    fun persistInventorySnapshotAsync(
        state: InventoryState,
        accountScope: String? = resolveActiveAccountScopeOrNull(),
    ): Job? {
        if (state.folders.isEmpty() && state.items.isEmpty()) return null
        val targetScope = accountScope?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return trackInventorySnapshotWriteJob(targetScope) { epoch ->
            val _ = offlineInventorySnapshotStore.saveSnapshot(
                accountScope = targetScope,
                state = state,
                expectedEpoch = epoch,
            )
        }
    }

    private val groupNoticeDigestJobsLock = Any()
    private val pendingGroupNoticeDigestJobsByAccount = HashMap<String, MutableSet<Job>>()

    private fun trackGroupNoticeDigestWriteJob(
        accountScope: String,
        expectedEpoch: GroupNoticeDigestCacheStore.WriteEpoch? = null,
        block: suspend (GroupNoticeDigestCacheStore.WriteEpoch) -> Unit,
    ): Job {
        val normalizedScope = accountScope.trim()
        val epoch = expectedEpoch ?: groupNoticeDigestCacheStore.currentWriteEpoch(normalizedScope)
        val job = scope.launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
            block(epoch)
        }
        synchronized(groupNoticeDigestJobsLock) {
            val _ = pendingGroupNoticeDigestJobsByAccount
                .getOrPut(normalizedScope) { LinkedHashSet() }
                .add(job)
        }
        val _ = job.invokeOnCompletion {
            synchronized(groupNoticeDigestJobsLock) {
                val jobs = pendingGroupNoticeDigestJobsByAccount[normalizedScope]
                if (jobs != null) {
                    val _ = jobs.remove(job)
                    if (jobs.isEmpty()) {
                        val _ = pendingGroupNoticeDigestJobsByAccount.remove(normalizedScope)
                    }
                }
            }
        }
        val _ = job.start()
        return job
    }

    internal fun cancelPendingGroupNoticeDigestWritesForAccount(accountScope: String) {
        val normalizedScope = accountScope.trim()
        if (normalizedScope.isEmpty()) return
        val jobsToCancel = synchronized(groupNoticeDigestJobsLock) {
            pendingGroupNoticeDigestJobsByAccount.remove(normalizedScope)?.toList().orEmpty()
        }
        for (job in jobsToCancel) {
            job.cancel()
        }
    }

    internal fun cancelPendingGroupNoticeDigestWritesForGrid(gridCacheKey: String) {
        val safeGrid = GridCacheKey.sanitize(gridCacheKey)
        val jobsToCancel = synchronized(groupNoticeDigestJobsLock) {
            val matchingScopes = pendingGroupNoticeDigestJobsByAccount.keys.filter { scopeKey ->
                GroupNoticeDigestCacheStore.matchesGrid(scopeKey, safeGrid)
            }
            val collected = ArrayList<Job>()
            for (scopeKey in matchingScopes) {
                pendingGroupNoticeDigestJobsByAccount.remove(scopeKey)?.let { collected.addAll(it) }
            }
            collected
        }
        for (job in jobsToCancel) {
            job.cancel()
        }
    }

    internal fun cancelAllPendingGroupNoticeDigestWrites() {
        val jobsToCancel = synchronized(groupNoticeDigestJobsLock) {
            val collected = ArrayList<Job>()
            for (jobs in pendingGroupNoticeDigestJobsByAccount.values) {
                collected.addAll(jobs)
            }
            pendingGroupNoticeDigestJobsByAccount.clear()
            collected
        }
        for (job in jobsToCancel) {
            job.cancel()
        }
    }

    internal fun clearInMemoryGroupNoticeDigest() {
        synchronized(groupNoticeDigestMemoryLock) {
            digestScopeGeneration++
            loadedDigestAccountScope = null
            loadedDigestConnection = null
            _cachedGroupNoticeDigest.value = null
            _digestReadNoticeIds.value = emptySet()
            _digestAttachmentStates.value = emptyMap()
        }
    }

    internal fun clearInMemoryGroupNoticeDigestIfGridMatches(gridCacheKey: String) {
        synchronized(groupNoticeDigestMemoryLock) {
            val loadedScope = loadedDigestAccountScope ?: return
            if (GroupNoticeDigestCacheStore.matchesGrid(loadedScope, gridCacheKey)) {
                clearInMemoryGroupNoticeDigest()
            }
        }
    }

    internal fun clearInMemoryGroupNoticeDigestIfAccountMatches(accountScope: String) {
        val normalizedScope = accountScope.trim()
        synchronized(groupNoticeDigestMemoryLock) {
            if (normalizedScope.isNotEmpty() && loadedDigestAccountScope == normalizedScope) {
                clearInMemoryGroupNoticeDigest()
            }
        }
    }

    fun seedLoadedGroupNoticeDigestForTest(
        accountScope: String,
        snapshot: GroupNoticeDigestSnapshot?,
        readNoticeIds: Set<UUID> = snapshot?.readNoticeUuidSet().orEmpty(),
        attachmentStates: Map<UUID, NoticeAttachmentState> = snapshot?.attachmentStateMap().orEmpty(),
    ) {
        synchronized(groupNoticeDigestMemoryLock) {
            loadedDigestAccountScope = accountScope.trim().takeIf { it.isNotEmpty() }
            loadedDigestConnection = currentDigestConnectionScope()?.takeIf { it.account == loadedDigestAccountScope }
            _cachedGroupNoticeDigest.value = snapshot
            _digestReadNoticeIds.value = readNoticeIds
            _digestAttachmentStates.value = attachmentStates
        }
    }

    suspend fun loadGroupNoticeDigestForAccount(accountScope: String) {
        val normalizedScope = accountScope.trim()
        val connection = synchronized(groupNoticeDigestMemoryLock) {
            val current = currentDigestConnectionScope()
            if (current?.account != normalizedScope) return
            if (loadedDigestConnection != current) clearInMemoryGroupNoticeDigest()
            currentDigestConnectionScope() ?: return
        }
        val loadEpoch = groupNoticeDigestCacheStore.currentWriteEpoch(normalizedScope)
        val snapshot = withContext(Dispatchers.IO) {
            groupNoticeDigestCacheStore.loadDigest(normalizedScope)
        }
        val _ = groupNoticeDigestCacheStore.publishIfEpochCurrent(normalizedScope, loadEpoch) {
            synchronized(groupNoticeDigestMemoryLock) {
                if (currentDigestConnectionScope() != connection) return@synchronized
                loadedDigestAccountScope = normalizedScope
                loadedDigestConnection = connection
                val visible = filterDigestSnapshotForMembership(snapshot)
                _cachedGroupNoticeDigest.value = visible
                if (visible != null) {
                    _digestReadNoticeIds.update { cur -> cur + visible.readNoticeUuidSet() }
                    _digestAttachmentStates.update { cur ->
                        val merged = LinkedHashMap(visible.attachmentStateMap())
                        merged.putAll(cur)
                        merged
                    }
                }
            }
        }
    }

    private fun filterDigestSnapshotForMembership(snapshot: GroupNoticeDigestSnapshot?): GroupNoticeDigestSnapshot? = snapshot?.forEligibleGroups(session.groups.value.filter { it.acceptNotices }.mapTo(HashSet()) { it.id })

    fun isDigestSnapshotCurrent(snapshot: GroupNoticeDigestSnapshot?): Boolean = synchronized(groupNoticeDigestMemoryLock) {
        val connection = currentDigestConnectionScope() ?: return@synchronized false
        loadedDigestConnection == connection && _cachedGroupNoticeDigest.value === snapshot
    }

    fun isDigestNoticeActionAllowed(groupId: UUID, noticeId: UUID): Boolean = synchronized(groupNoticeDigestMemoryLock) {
        val connection = currentDigestConnectionScope() ?: return@synchronized false
        if (loadedDigestConnection != connection || session.groups.value.none { it.id == groupId && it.acceptNotices }) {
            return@synchronized false
        }
        session.groupNotices.value.any { it.id == noticeId && it.groupId == groupId } ||
            session.groupNoticeSummaries.value[groupId].orEmpty().any { it.noticeId == noticeId } ||
            _cachedGroupNoticeDigest.value?.notices.orEmpty().any {
                it.noticeId == noticeId.toString() && it.groupId == groupId.toString()
            }
    }

    fun currentDigestAttachmentNotice(notice: GroupNotice): GroupNotice? = synchronized(groupNoticeDigestMemoryLock) {
        if (!isDigestNoticeActionAllowed(notice.groupId, notice.id)) return@synchronized null
        // The digest may copy a live row to decorate its group name. Always use the
        // current raw live offer, not that presentation copy, for the protocol action.
        session.groupNotices.value.firstOrNull {
            it.attachmentState == NoticeAttachmentState.AVAILABLE &&
                it.copy(groupName = notice.groupName) == notice
        }
    }

    fun markDigestNoticeRead(noticeId: UUID) {
        synchronized(groupNoticeDigestMemoryLock) {
            val accountScope = currentDigestConnectionScope()?.account ?: return
            if (loadedDigestConnection != currentDigestConnectionScope()) return
            val added = _digestReadNoticeIds.value.none { it == noticeId }
            if (added) {
                _digestReadNoticeIds.update { it + noticeId }
            }
            val _ = persistGroupNoticeDigestAsync(accountScope = accountScope)
        }
    }

    fun recordDigestAttachmentState(noticeId: UUID, state: NoticeAttachmentState) {
        synchronized(groupNoticeDigestMemoryLock) {
            if (state == NoticeAttachmentState.AVAILABLE) return
            val accountScope = currentDigestConnectionScope()?.account ?: return
            if (loadedDigestConnection != currentDigestConnectionScope()) return
            _digestAttachmentStates.update { it + (noticeId to state) }
            val _ = persistGroupNoticeDigestAsync(accountScope = accountScope)
        }
    }

    fun persistGroupNoticeDigestAsync(
        accountScope: String? = resolveActiveAccountScopeOrNull(),
        lastRefreshedAtMs: Long? = session.groupNoticeDigestRefresh.value.lastRefreshedAtMs,
        expectedEpoch: GroupNoticeDigestCacheStore.WriteEpoch? = null,
        delayMs: Long = 0L,
    ): Job? {
        val normalizedScope = accountScope?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val connection = synchronized(groupNoticeDigestMemoryLock) {
            val current = currentDigestConnectionScope()
            if (current != null) {
                if (normalizedScope != current.account || loadedDigestConnection != current) return null
            } else if (loadedDigestAccountScope != normalizedScope) {
                return null
            }
            current
        }
        val capturedEpoch = expectedEpoch ?: groupNoticeDigestCacheStore.currentWriteEpoch(normalizedScope)
        val eligibleIds = session.groups.value.filter { it.acceptNotices }.mapTo(HashSet()) { it.id }
        val live = session.groupNotices.value.filter { it.groupId in eligibleIds }
        val summaries = session.groupNoticeSummaries.value.filterKeys { it in eligibleIds }
        val groupNames = buildMap {
            session.knownGroupNames.value.forEach { (id, name) ->
                if (name.isNotBlank() && name != "—") put(id, name)
            }
            session.groups.value.forEach { g ->
                if (g.name.isNotBlank() && g.name != "—") put(g.id, g.name)
            }
        }
        val readIds = _digestReadNoticeIds.value
        val attachmentStates = _digestAttachmentStates.value
        return trackGroupNoticeDigestWriteJob(normalizedScope, capturedEpoch) { epoch ->
            if (delayMs > 0L) {
                delay(delayMs)
            }
            if (!currentCoroutineContext().isActive) return@trackGroupNoticeDigestWriteJob
            if (session.state.value != ConnectionState.CONNECTED) return@trackGroupNoticeDigestWriteJob
            if (connection != null && currentDigestConnectionScope() != connection) return@trackGroupNoticeDigestWriteJob
            if (resolveActiveAccountScopeOrNull()?.trim() != normalizedScope) return@trackGroupNoticeDigestWriteJob
            if (groupNoticeDigestCacheStore.currentWriteEpoch(normalizedScope) != epoch) {
                return@trackGroupNoticeDigestWriteJob
            }
            val saved = groupNoticeDigestCacheStore.saveDigest(
                accountScope = normalizedScope,
                liveNotices = live,
                archivedByGroup = summaries,
                groupNames = groupNames,
                readNoticeIds = readIds,
                attachmentStates = attachmentStates,
                lastRefreshedAtMs = lastRefreshedAtMs,
                expectedEpoch = epoch,
            )
            if (saved && currentCoroutineContext().isActive) {
                val snapshot = groupNoticeDigestCacheStore.loadDigest(normalizedScope)
                val context = currentCoroutineContext()
                val _ = groupNoticeDigestCacheStore.publishIfEpochCurrent(normalizedScope, epoch) {
                    synchronized(groupNoticeDigestMemoryLock) {
                        if (context.isActive &&
                            session.state.value == ConnectionState.CONNECTED &&
                            resolveActiveAccountScopeOrNull()?.trim() == normalizedScope &&
                            loadedDigestAccountScope == normalizedScope &&
                            (connection == null || loadedDigestConnection == connection)
                        ) {
                            _cachedGroupNoticeDigest.value = filterDigestSnapshotForMembership(snapshot)
                        }
                    }
                }
            }
        }
    }

    fun recordCachedNotecardAsync(
        assetId: UUID,
        accountScope: String? = resolveActiveAccountScopeOrNull(),
    ): Job? {
        val targetScope = accountScope?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val inv = session.inventory.value
        val matchingItem = inv.items.values
            .asSequence()
            .flatten()
            .firstOrNull { it.assetType == 7 && it.assetId == assetId }
        val folderPath = matchingItem?.let { item ->
            OfflineInventorySnapshotStore.resolveFolderPath(inv, item.parentId)
        }.orEmpty()
        val entry = CachedNotecardIndexEntry(
            itemId = matchingItem?.id?.toString(),
            assetId = assetId.toString(),
            title = matchingItem?.name?.takeIf { it.isNotBlank() } ?: "Notecard",
            folderPath = folderPath,
            lastReadAtMs = System.currentTimeMillis(),
        )
        return trackInventorySnapshotWriteJob(targetScope) { epoch ->
            val _ = offlineInventorySnapshotStore.recordCachedNotecard(
                accountScope = targetScope,
                entry = entry,
                expectedEpoch = epoch,
            )
        }
    }

    fun setCacheLocationExternal(external: Boolean) = setCacheLocationExternalImpl(external)

    suspend fun applyCacheLocationLocked(
        requestedExternal: Boolean,
        updateOverview: Boolean = true,
    ): CacheLocationChangeResult = applyCacheLocationLockedImpl(requestedExternal, updateOverview)

    fun setCacheBucketEnabled(bucket: CacheBucket, enabled: Boolean) = setCacheBucketEnabledImpl(bucket, enabled)

    fun clearCacheBucket(bucket: CacheBucket) = clearCacheBucketImpl(bucket)

    /** Clear all cache buckets and ephemeral session caches for the currently active grid only, leaving other grids intact. */
    fun clearAllCaches() = clearAllCachesImpl()

    /** Clear cached data and ephemeral session caches across ALL grids (active + inactive grids + any legacy un-namespaced caches). */
    fun clearAllGridCaches() = clearAllGridCachesImpl()

    /**
     * Clear cached data and ephemeral session caches for a single grid identified by [gridKey].
     * Evaluates [AssetCacheManager.activeGridKey] inside [Dispatchers.IO] under [gridCacheMutex]
     * so UI callers never block on `AssetCacheManager.lock` and active-grid checks never race with
     * concurrent grid switches: clears the active grid via [clearActiveGridCachesLocked] when
     * [gridKey] matches the active grid, or deletes only the inactive grid directory, its WebView
     * profile, and its session caches without disturbing active caches or media otherwise.
     */
    fun clearGridCache(gridKey: String) = clearGridCacheImpl(gridKey)

    fun clearCachesAndRelog(clearAllGrids: Boolean, targetGridKey: String? = null) = clearCachesAndRelogImpl(clearAllGrids = clearAllGrids, targetGridKey = targetGridKey)

    /**
     * Resolve a human-readable display label for a per-grid cache directory key, matching built-in
     * presets and saved [customGrids] before falling back to [gridKey].
     */
    fun resolveGridDisplayLabel(gridKey: String): String = resolveGridCacheDisplayLabel(gridKey, customGrids.value)

    fun setCacheAutoPurgeEnabled(enabled: Boolean) = setCacheAutoPurgeEnabledImpl(enabled)

    fun setCacheMinFreeDiskMb(minFreeMb: Int) = setCacheMinFreeDiskMbImpl(minFreeMb)

    fun runBackgroundCacheMaintenanceNow() = runBackgroundCacheMaintenanceNowImpl()

    fun configureAutoReconnectContextForTesting(grid: Grid, name: String, secret: String) = configureAutoReconnectContextForTestingImpl(grid, name, secret)

    /** Routes a tapped background notification deep link to the target chat thread or drawer. */
    fun handleNotificationDeepLink(deepLink: NotificationDeepLink) = handleNotificationDeepLinkImpl(deepLink)

    /**
     * Persists incoming group notices to the chat log store (always active when chat logging is
     * enabled, regardless of foreground or Do Not Disturb state) and forwards them to
     * [backgroundNotifications].
     */
    internal fun startGroupNoticeChatLoggingBridge() = startGroupNoticeChatLogging()

    private fun startGroupNoticeChatLogging() {
        val _ = scope.launch(persistenceIoDispatcher) {
            val seenNoticeIds = HashSet<UUID>()
            var firstEmission = true
            session.groupNotices.collect { notices ->
                firstEmission = persistGroupNoticesBatch(
                    notices = notices,
                    seenNoticeIds = seenNoticeIds,
                    firstEmission = firstEmission,
                    chatLogsEnabled = chatLogsEnabled.value,
                    resolveConnectedScope = ::connectedPersistenceScope,
                    isScopeActive = ::isPersistenceScopeActive,
                    chatLogStore = chatLogStore,
                    onIncomingGroupNotice = backgroundNotifications::onIncomingGroupNotice,
                    restoredNoticeIds = session.reconnectRestoreWatermark.value.restoredNoticeIds,
                )
            }
        }
    }

    /**
     * Routes live [app.linkpoint.core.model.RadarPresenceEvent] transitions into Local Chat system
     * notices, non-modal floating toasts, and optional background notifications while enforcing
     * zone toggles, mute lists, RLVa `canShowNames()`/`canShowLocation()`, and Do Not Disturb.
     */
    internal fun startRadarPresenceAlertRouting() {
        val _ = scope.launch {
            session.radarPresenceEvents.collect { event ->
                if (RadarAlertFormatter.shouldSuppress(
                        event = event,
                        mutedIds = session.mutedIds.value,
                        chatRangeEnabled = radarAlertChatRange.value,
                        drawDistanceEnabled = radarAlertDrawDistance.value,
                        regionEnabled = radarAlertRegion.value,
                    )
                ) {
                    return@collect
                }
                val rlvaActive = rlvaEnabled.value
                val canShowNames = !rlvaActive || session.rlva.canShowNames()
                val canShowLocation = !rlvaActive || session.rlva.canShowLocation()
                val strings = RadarAlertStrings.fromContext(app)
                val message = RadarAlertFormatter.formatMessage(
                    event = event,
                    canShowNames = canShowNames,
                    canShowLocation = canShowLocation,
                    strings = strings,
                )
                if (radarAlertLocalChat.value) {
                    session.appendSystemMessage(message)
                }
                if (radarAlertToast.value && appInForeground.value && !session.doNotDisturb.value) {
                    notificationPresentation.enqueueRadarAlertToast(
                        NotificationRecord(
                            id = "radar_${event.avatarId}_${event.zone}_${event.transition}_${event.timestampMs}",
                            category = NotificationCategory.ALERTS,
                            kind = NotificationKind.SIMULATOR_ALERT,
                            title = strings.title,
                            body = message,
                            timestampMs = event.timestampMs,
                            modal = false,
                            senderId = event.avatarId.toString(),
                        ),
                    )
                }
                if (notifyRadarAlerts.value && !appInForeground.value && !session.doNotDisturb.value) {
                    val alertKey = "radar:${event.avatarId}:${event.zone}:${event.transition}:${event.timestampMs}"
                    backgroundNotifications.onRadarPresenceAlert(
                        alertKey = alertKey,
                        summaryLine = message,
                        timestampMs = event.timestampMs,
                    )
                }
            }
        }
    }

    private fun clearSessionTransientState(
        userInitiated: Boolean,
        clearTransientUserStores: Boolean = userInitiated,
        clearOutboundChat: Boolean = true,
    ) = clearSessionTransientStateImpl(
        userInitiated = userInitiated,
        clearTransientUserStores = clearTransientUserStores,
        clearOutboundChat = clearOutboundChat,
    )

    internal fun clearSessionTransientStateBridge(
        userInitiated: Boolean,
        clearTransientUserStores: Boolean = userInitiated,
        clearOutboundChat: Boolean = true,
    ) = clearSessionTransientState(
        userInitiated = userInitiated,
        clearTransientUserStores = clearTransientUserStores,
        clearOutboundChat = clearOutboundChat,
    )

    @Volatile
    internal var disconnectAllInProgress: Boolean = false

    fun logout() = logoutImpl()

    /**
     * Full teardown entry point (used by [ViewerService.ACTION_DISCONNECT]) that logs out the
     * primary session and disconnects all companion sessions concurrently before stopping
     * [ViewerService].
     */
    fun disconnectAllSessions() = performLogoutImpl(includeCompanions = true)

    /**
     * Triggers graceful [logout] for an authenticated local-network handoff release request and
     * suspends until [ViewerSession.logout] finishes (awaiting `Incoming.LogoutReply`) or
     * [timeoutMs] elapses.
     */
    suspend fun logoutForHandoff(timeoutMs: Long = 4_500L): Boolean = logoutForHandoffImpl(timeoutMs)

    fun openPaymentModal(target: PaymentTarget) {
        paymentTarget.value = target
    }

    fun dismissPaymentModal() {
        paymentTarget.value = null
    }

    /** Open the unified full-screen resident profile for [id]. */
    fun openProfile(id: UUID, name: String) {
        profileTarget.value = id to name.ifBlank { session.knownName(id) ?: "Resident" }
        notificationDrawerOpen.value = false
        placesDrawerOpen.value = false
        val _ = requestAppNavigation(
            tab = "MORE",
            moreScreen = "PROFILE",
            zenMode = false,
            preserveReturnDestination = true,
            pushMoreScreen = true,
        )
    }

    /** Open the signed-in resident's own unified full-screen profile. */
    fun openOwnProfile() {
        val self = session.selfId ?: return
        val label = session.selfName?.takeIf { it.isNotBlank() } ?: session.knownName(self) ?: localizedHostString(ViewerHostBridge.stringRes(ViewerHostStringKey.MORE_PROFILE_LABEL))
        openProfile(self, label)
    }

    fun dismissProfile() {
        profileTarget.value = null
    }

    /** Target resident for [app.linkpoint.viewer.ui.InventorySharePickerSheet]. */
    data class InventoryShareTarget(
        val recipientId: UUID,
        val recipientName: String,
    )

    /** Status feedback emitted after an inventory share attempt completes. */
    data class InventoryShareFeedback(
        val recipientId: UUID,
        val message: String,
        val isError: Boolean = false,
        val seq: Long = 0L,
    )

    /**
     * Open the shared inventory share picker sheet targeting [recipientId] when connected to a
     * simulator and targeting another resident (never self or `NULL_UUID`).
     */
    fun openInventorySharePicker(recipientId: UUID, recipientName: String) {
        if (session.state.value != ConnectionState.CONNECTED) return
        if (recipientId == Messages.NULL_UUID || recipientId == session.selfId) return
        if (rlvaEnabled.value && !session.rlva.canOpenInventory()) {
            reportInventoryShareFeedback(
                recipientId = recipientId,
                message = app.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.WORLD_RLVA_INVENTORY_LOCKED_MESSAGE)),
                isError = true,
            )
            return
        }
        if (rlvaEnabled.value && !session.rlva.canShare(recipientId)) {
            reportInventoryShareFeedback(
                recipientId = recipientId,
                message = app.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.CORE_NOTICE_RLVA_SHARE_RESTRICTED)),
                isError = true,
            )
            return
        }
        val resolvedName = recipientName.ifBlank { session.knownName(recipientId) ?: "Resident" }
        inventoryShareTarget.value = InventoryShareTarget(
            recipientId = recipientId,
            recipientName = resolvedName,
        )
    }

    fun dismissInventorySharePicker() {
        inventoryShareTarget.value = null
    }

    fun reportInventoryShareFeedback(
        recipientId: UUID,
        message: String,
        isError: Boolean = false,
    ) {
        inventoryShareFeedbackSeq += 1L
        inventoryShareFeedback.value = InventoryShareFeedback(
            recipientId = recipientId,
            message = message,
            isError = isError,
            seq = inventoryShareFeedbackSeq,
        )
    }

    /** Pre-filled target context for [app.linkpoint.viewer.ui.ReportAbuseDialog]. */
    data class AbuseReportTarget(
        val abuserId: UUID? = null,
        val abuserName: String? = null,
        val objectId: UUID? = null,
        val objectName: String? = null,
        val position: Vec3? = null,
        val regionName: String? = null,
        val regionId: UUID? = null,
    )

    /** Open the Report Abuse dialog with optional pre-populated offender, object, and location metadata. */
    fun openAbuseReport(target: AbuseReportTarget = AbuseReportTarget()) {
        val currentRegion = session.region.value
        val resolvedPos = target.position ?: session.agentPosition.value
        val resolvedRegionName = target.regionName?.takeIf { it.isNotBlank() } ?: currentRegion?.name
        val resolvedRegionId = target.regionId ?: currentRegion?.regionId
        abuseReportTarget.value = target.copy(
            position = resolvedPos,
            regionName = resolvedRegionName,
            regionId = resolvedRegionId,
        )
    }

    fun dismissAbuseReport() {
        abuseReportTarget.value = null
    }

    /**
     * Capture the current 3D viewport (or reuse the latest cached viewport snapshot) and encode it
     * to JPEG2000 (`.j2c`) via [SnapshotCapture] and [app.linkpoint.core.image.J2kEncoder].
     */
    suspend fun captureAbuseReportScreenshotJ2k(maxDimension: Int = 512): ByteArray? {
        val bundle = captureFullSceneForBugReport(
            includeScene = false,
            includeSnapshot = true,
            resolveMissingNames = false,
        )
        val snap = bundle.snapshot ?: return null
        return SnapshotCapture.encodeJpegBytesToJ2c(snap.jpegBytes, maxDimension = maxDimension)?.bytes
    }

    /** Persist and apply the resident display name format preference immediately across the active session. */
    fun setDisplayNameFormat(format: app.linkpoint.core.model.DisplayNameFormat) {
        prefs.displayNameFormat = format
        session.setDisplayNameFormat(format)
    }

    /**
     * Sync a new account maturity rating with the connected grid and persist the confirmed
     * server value in [Prefs] for non-authoritative offline display.
     */
    suspend fun updateAccountMaturity(
        target: app.linkpoint.core.model.MaturityRating,
    ): Result<app.linkpoint.core.model.MaturityRating> = session.updateAccountMaturity(target).onSuccess { confirmed ->
        prefs.lastSyncedMaturityRating = confirmed.code
        lastSyncedMaturityRating.value = confirmed.code
    }

    /**
     * Raise the account's maturity rating to its server-permitted maximum and automatically
     * retry the blocked teleport once the simulator confirms the update.
     */
    fun raiseAccountMaturityAndRetryTeleport() {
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

    /** Launch a teleport on [scope] so dismissing a modal (e.g. Picks / Classifieds) does not cancel it. */
    fun teleportToLocation(regionName: String, x: Float = 128f, y: Float = 128f, z: Float = 25f) {
        if (session.state.value != ConnectionState.CONNECTED) return
        val target = regionName.trim()
        if (target.isEmpty()) return
        scope.launch {
            val _ = runCatching { session.teleport(target, x, y, z) }
        }
    }

    /** Launch a teleport to a saved recent location entry from the searchable dropdown. */
    fun teleportToHistoryLocation(entry: TeleportHistoryEntry) {
        if (session.state.value != ConnectionState.CONNECTED) return
        scope.launch {
            val _ = runCatching {
                if (!session.teleportToHistoryEntry(entry)) {
                    session.teleport(entry.regionName, entry.x, entry.y, entry.z)
                }
            }
        }
    }

    /** Resolve [parcelId] via `ParcelInfoRequest` and teleport to it on [scope] when connected. */
    fun teleportToParcel(parcelId: UUID) {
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

    /** Clear persisted recent teleport locations for the active grid. */
    fun clearRecentTeleportLocations() {
        prefs.clearRecentTeleportLocations(prefs.gridKey)
        recentTeleportLocations.value = emptyList()
    }

    /**
     * Clear persisted recent teleport locations for the active grid and return the captured
     * `(gridKey, snapshot)` pair so callers can restore them via [restoreRecentTeleportLocations].
     */
    fun clearRecentTeleportLocationsWithSnapshot(): Pair<String, List<TeleportHistoryEntry>> {
        val activeGrid = prefs.gridKey
        val snapshot = recentTeleportLocations.value.ifEmpty {
            prefs.loadRecentTeleportLocations(activeGrid)
        }
        prefs.clearRecentTeleportLocations(activeGrid)
        recentTeleportLocations.value = emptyList()
        return activeGrid to snapshot
    }

    /**
     * Restore a previously cleared teleport history [snapshot] for [gridKey], merging with any
     * newer teleports recorded in the meantime via [TeleportHistoryFilter.mergeRecent].
     * Updates [recentTeleportLocations] only when [gridKey] is still the active grid.
     */
    fun restoreRecentTeleportLocations(
        gridKey: String,
        snapshot: List<TeleportHistoryEntry>,
    ) {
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

    /** Switch to the Map tab and prefill [dest] so the resident can inspect or teleport from the map. */
    fun openLocationOnMap(dest: SlurlDestination) {
        pendingMapDestination.value = dest
        requestAppNavigation(tab = "MAP")
    }

    /** Route a decoded `ScriptTeleportRequest` (`Low 195`) event to the World Map without auto-teleporting. */
    fun handleScriptTeleportRequest(request: app.linkpoint.core.model.ScriptTeleportRequestEvent) {
        openLocationOnMap(request.toSlurlDestination())
    }

    /** Query [friendId]'s live global position (`FindAgent`) and switch to the Map tab. */
    fun locateFriendOnMap(friendId: UUID) {
        try {
            session.findFriendOnMap(friendId)
        } catch (_: IllegalStateException) {
            // Session disconnected while tapping Locate on Map; still switch to Map tab.
        }
        requestAppNavigation(tab = "MAP")
    }

    fun consumePendingMapDestination() {
        pendingMapDestination.value = null
    }

    /** Save an explicit SLurl destination into persisted recent teleport locations for quick access. */
    fun saveLandmarkDestination(dest: SlurlDestination) {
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

    /** Central URI router shared by external `ACTION_VIEW` intents and inline chat/notice links. */
    val uriRouter: ViewerUriRouter = createViewerUriRouter()

    /**
     * Handles an external `ACTION_VIEW` deep link (`secondlife://`, `sl://`, `hop://`,
     * `maps.secondlife.com/secondlife/`, or `secondlife:///app/...`).
     */
    fun handleExternalSlurl(rawUri: String): Boolean = uriRouter.route(rawUri, sourceLabel = null)

    /**
     * Handles an incoming `ACTION_NDEF_DISCOVERED` NFC intent containing a `PairingPayloadCodec`
     * URI record (`linkpoint://pair/...` or SLURL) via [ViewerUriRouter].
     */
    fun handleNdefIntent(intent: Intent): Boolean = uriRouter.routeNdefIntent(intent, sourceLabel = null)

    fun dismissLocalRegionPairing() {
        pendingLocalRegionPairing.value = null
    }

    fun dismissPendingDisconnectedPassPayload() {
        pendingDisconnectedPassPayload.value = null
    }

    /**
     * Routes a decoded [app.linkpoint.core.tools.PairingPayload] from an in-app QR scanner
     * through [uriRouter], preserving all confirmation and spend guardrails.
     */
    fun handleScannedPairingPayload(payload: PairingPayload): Boolean = handleScannedPairingPayloadImpl(payload)

    /**
     * Routes a teleport SLURL (and optional attached [app.linkpoint.viewer.calendar.EventReadyKit])
     * originating from a scheduled event reminder. If [reminderGridScope] is non-blank and does not
     * match the active grid scope, queues an explicit cross-grid confirmation prompt before
     * running any outfit, look preset, teleport, or invite actions.
     */
    fun handleReminderSlurl(
        rawUri: String,
        reminderGridScope: String,
        reminderId: String? = null,
    ): Boolean = handleReminderSlurlImpl(
        rawUri = rawUri,
        reminderGridScope = reminderGridScope,
        reminderId = reminderId,
    )

    fun confirmCrossGridReminderTeleport() = confirmCrossGridReminderTeleportImpl()

    fun dismissCrossGridReminderTeleport() {
        pendingCrossGridReminderTeleport.value = null
    }

    fun cleanupStagedPendingUpload(upload: PendingInboundUpload?) = cleanupStagedPendingUploadImpl(upload)

    /** Routes a staged inbound `ACTION_SEND` image to `AssetUploadScreen` (or queues until login). */
    fun handleInboundSharedImage(
        filePath: String,
        displayName: String,
        sourceAppLabel: String? = null,
    ) = handleInboundSharedImageImpl(
        filePath = filePath,
        displayName = displayName,
        sourceAppLabel = sourceAppLabel,
    )

    /** Routes a staged inbound `ACTION_SEND_MULTIPLE` image batch to `AssetUploadScreen` (or queues until login). */
    fun handleInboundSharedImageBatch(
        batchDirPath: String,
        items: List<PendingInboundUpload.StagedImageItem>,
        sourceAppLabel: String? = null,
    ) = handleInboundSharedImageBatchImpl(
        batchDirPath = batchDirPath,
        items = items,
        sourceAppLabel = sourceAppLabel,
    )

    fun resolveLocalTextureData(localTextureId: UUID): TextureData? = localTextureController.resolveLocalTextureData(localTextureId)

    fun resolveLocalTextureEntry(localTextureId: UUID): LocalTextureEntry? = localTextureController.resolveLocalTextureEntry(localTextureId)

    fun readLocalTexturePngBytes(localTextureId: UUID): ByteArray? = localTextureController.readLocalTexturePngBytes(localTextureId)

    fun promoteLocalTextureToUpload(localTextureId: UUID): Boolean = localTextureController.promoteLocalTextureToUpload(localTextureId)

    fun completeLocalTexturePromotion(localTextureId: UUID, serverAssetId: UUID): PromotionDispatchStatus = localTextureController.completeLocalTexturePromotion(localTextureId, serverAssetId)

    fun promoteLocalPbrMaterialToUpload(localMaterialId: UUID): Boolean = localTextureController.promoteLocalPbrMaterialToUpload(localMaterialId)

    fun completeLocalPbrMaterialPromotion(localMaterialId: UUID, serverMaterialAssetId: UUID): List<app.linkpoint.core.image.LocalPbrFacePromotion> = localTextureController.completeLocalPbrMaterialPromotion(localMaterialId, serverMaterialAssetId)

    fun hotReloadLocalTexture(
        localTextureId: UUID,
        width: Int,
        height: Int,
        rgbaBottomUp: ByteArray,
        hasAlpha: Boolean,
        pngBytes: ByteArray = ByteArray(0),
    ): LocalTextureEntry? = localTextureController.hotReloadLocalTexture(
        localTextureId = localTextureId,
        width = width,
        height = height,
        rgbaBottomUp = rgbaBottomUp,
        hasAlpha = hasAlpha,
        pngBytes = pngBytes,
    )

    fun applyLocalBomOverride(
        bakedSlot: Int,
        localTextureId: UUID,
    ): Boolean = localTextureController.applyLocalBomOverride(bakedSlot, localTextureId)

    fun clearLocalBomOverride(bakedSlot: Int): Boolean = localTextureController.clearLocalBomOverride(bakedSlot)

    fun removeLocalPbrMaterial(localMaterialId: UUID) = localTextureController.removeLocalPbrMaterial(localMaterialId)

    fun removeLocalTexture(localTextureId: UUID) = localTextureController.removeLocalTexture(localTextureId)

    fun evictLocalTextureIds(ids: Collection<UUID>) = localTextureController.evictLocalTextureIds(ids)

    fun clearSessionLocalTextureBindings() = localTextureController.clearSessionLocalTextureBindings()

    fun clearAllLocalTextures() = localTextureController.clearAllLocalTextures()

    /**
     * Queues non-SLURL inbound `ACTION_SEND` plain text for the in-app destination sheet
     * (or holds it until sign-in when disconnected).
     */
    fun handleInboundSharedText(
        text: String,
        subject: String? = null,
        sourceAppLabel: String? = null,
    ) = handleInboundSharedTextImpl(
        text = text,
        subject = subject,
        sourceAppLabel = sourceAppLabel,
    )

    /**
     * Routes Direct Share plain text directly into the target IM or Group Chat composer via
     * [ChatDraftStore] (pre-filling without auto-sending), or queues until sign-in.
     */
    fun handleDirectShareText(
        target: DirectShareTarget,
        text: String,
        subject: String? = null,
        sourceAppLabel: String? = null,
    ) = handleDirectShareTextImpl(
        target = target,
        text = text,
        subject = subject,
        sourceAppLabel = sourceAppLabel,
    )

    fun routePendingShareToLocalChat() = routePendingShareToLocalChatImpl()

    fun routePendingShareToIm(
        peerId: UUID,
        displayName: String,
    ) = routePendingShareToImImpl(peerId = peerId, displayName = displayName)

    fun routePendingShareToGroup(
        groupId: UUID,
        groupName: String,
    ) = routePendingShareToGroupImpl(groupId = groupId, groupName = groupName)

    fun routePendingShareToNotecard() = routePendingShareToNotecardImpl()

    fun dismissPendingInboundTextShare() {
        pendingInboundTextShare.value = null
    }

    /** Handles static and dynamic Android launcher shortcut intents with safe disconnected queuing. */
    fun handleLauncherShortcut(action: LauncherShortcutAction) = handleLauncherShortcutImpl(action)

    fun consumePendingInboundUpload(): PendingInboundUpload? {
        val current = pendingInboundUpload.value
        if (current != null) {
            pendingInboundUpload.value = null
        }
        return current
    }

    fun dismissPendingInboundActions() {
        cleanupStagedPendingUpload(pendingInboundUpload.value)
        pendingInboundUpload.value = null
        pendingInboundTextShare.value = null
        pendingShortcutAction.value = null
        shortcutOutfitEquipCoordinator.cancelPending()
        eventReadyKitCoordinator.cancelAll()
    }

    /**
     * Returns `true` when the session is actively reconnecting (transient UDP circuit recovery or
     * auto-reconnect handover) so outbound text chat and IMs should be queued instead of rejected.
     */
    fun canQueueOutboundChat(): Boolean = canQueueOutboundChatImpl()

    fun activeChatSessionGridKey(): String? = activeChatSessionGridKeyImpl()

    fun activeChatSessionAccountId(): UUID? = activeChatSessionAccountIdImpl()

    fun activeDirectReplySessionScope(): ChatSessionScope? = activeDirectReplySessionScopeImpl()

    /**
     * Returns `true` if sending an IM to [targetId] / [targetName] is permitted under the active
     * RLVa `@sendim` rules (respecting `rlvaEnabled` and Linden Lab staff exemptions).
     */
    fun canSendImTo(targetId: UUID?, targetName: String? = null): Boolean = canSendImToImpl(targetId = targetId, targetName = targetName)

    /** Enqueues a 1:1 IM into [outboundChatQueue] while reconnecting. */
    fun enqueuePrivateIm(
        peerId: UUID,
        text: String,
        peerName: String? = null,
        sessionId: UUID? = null,
    ): QueuedChatMessage? = enqueuePrivateImImpl(
        peerId = peerId,
        text = text,
        peerName = peerName,
        sessionId = sessionId,
    )

    /** Enqueues a group chat message into [outboundChatQueue] while reconnecting. */
    fun enqueueGroupChat(
        groupId: UUID,
        text: String,
        groupName: String? = null,
    ): QueuedChatMessage? = enqueueGroupChatImpl(
        groupId = groupId,
        text = text,
        groupName = groupName,
    )

    /** Enqueues an ad-hoc conference chat message into [outboundChatQueue] while reconnecting. */
    fun enqueueConferenceChat(
        sessionId: UUID,
        text: String,
        conferenceTitle: String? = null,
    ): QueuedChatMessage? = enqueueConferenceChatImpl(
        sessionId = sessionId,
        text = text,
        conferenceTitle = conferenceTitle,
    )

    /** Enqueues a local chat message tagged with the current/last-known region name. */
    fun enqueueLocalChat(
        text: String,
        chatType: Int = 1,
        channel: Int = 0,
    ): QueuedChatMessage? = enqueueLocalChatImpl(
        text = text,
        chatType = chatType,
        channel = channel,
    )

    /** Cancels a pending or failed queued chat message by [clientId] before delivery. */
    fun cancelQueuedChatMessage(clientId: String): Boolean = cancelQueuedChatMessageImpl(clientId)

    /** Prunes expired queued messages and alerts the user for any expired inline direct replies. */
    fun pruneExpiredOutboundChat(): List<QueuedChatMessage> = pruneExpiredOutboundChatImpl()

    /** Flushes queued outbound chat and IM messages once in strict FIFO order on reconnect. */
    fun flushOutboundChatQueueOnConnect(): OutboundChatFlushReport = flushOutboundChatQueueOnConnectImpl()

    /** Routes an inline URI tapped in chat, the mini-feed, or a group notice through [uriRouter]. */
    fun handleViewerUri(rawUri: String, sourceLabel: String? = null): Boolean = uriRouter.route(rawUri, sourceLabel = sourceLabel)

    fun <T, S> launchUriInspectorLoad(
        priorJob: Job?,
        stateFlow: MutableStateFlow<S?>,
        loadingState: S,
        @StringRes fallbackErrorResId: Int,
        logTag: String,
        load: suspend () -> T?,
        onLoaded: (T) -> S,
        onError: (String) -> S,
    ): Job = launchUriInspectorLoadImpl(priorJob, stateFlow, loadingState, fallbackErrorResId, logTag, load, onLoaded, onError)

    fun openGroupInspector(groupId: UUID) = openGroupInspectorImpl(groupId)

    fun dismissGroupInspector() {
        groupInspectorJob?.cancel()
        groupInspectorState.value = null
    }

    fun openParcelInspector(parcelId: UUID) = openParcelInspectorImpl(parcelId)

    fun dismissParcelInspector() {
        parcelInspectorJob?.cancel()
        parcelInspectorState.value = null
    }

    fun dismissPendingChatCommand() {
        pendingChatCommandPrompt.value = null
    }

    fun confirmPendingChatCommand() {
        val pending = pendingChatCommandPrompt.value ?: return
        pendingChatCommandPrompt.value = null
        session.sendChat(pending.message, chatType = 1, channel = pending.channel)
    }

    fun dismissPendingAgentAction() {
        pendingAgentActionPrompt.value = null
    }

    fun confirmPendingAgentAction() = confirmPendingAgentActionImpl()

    fun dismissPendingObjectImInfo() {
        pendingObjectImInfo.value = null
    }

    fun openExperienceInspector(experienceId: UUID) = openExperienceInspectorImpl(experienceId)

    fun dismissExperienceInspector() {
        experienceInspectorJob?.cancel()
        experienceInspectorState.value = null
    }

    fun openClassifiedInspector(classifiedId: UUID) = openClassifiedInspectorImpl(classifiedId)

    fun dismissClassifiedInspector() {
        classifiedInspectorJob?.cancel()
        classifiedInspectorState.value = null
    }

    fun openEventInspector(eventId: Long) = openEventInspectorImpl(eventId)

    fun dismissEventInspector() {
        eventInspectorJob?.cancel()
        eventInspectorState.value = null
    }

    fun consumeUnsupportedUriNotice() {
        pendingUnsupportedUriNotice.value = null
    }

    fun dismissPendingRoutineTrigger() {
        pendingRoutineTrigger.value = null
    }

    fun confirmPendingRoutineTrigger() = confirmPendingRoutineTriggerImpl()

    internal fun resolveLocalizedContext(
        languageTag: String,
        forceTarget: Boolean,
    ): Context {
        val base = LocalizedContextProvider.wrap(app)
        return if (languageTag.isNotBlank() || forceTarget) {
            AppLocaleController.createTargetLocaleContext(base, languageTag)
        } else {
            base
        }
    }

    fun consumePendingLoginDestination() {
        pendingLoginDestination.value = null
    }

    fun dismissPendingTeleport() {
        pendingTeleportPrompt.value = null
    }

    fun confirmPendingTeleport() = confirmPendingTeleportImpl()

    fun toggleMasterMute() {
        setAudio { it.copy(masterMuted = !it.masterMuted) }
    }

    fun setAudio(change: (AudioSettings) -> AudioSettings) {
        val prev = audioSettings.value
        val n = change(prev)
        persistAudioSettingsToPrefs(prefs, n)
        if (_hudClusterVisibility.value.soundRadarMode != n.soundRadarMode) {
            _hudClusterVisibility.update { it.copy(soundRadarMode = n.soundRadarMode) }
        }
        audioSettings.value = n
        uiSounds.onSettingsChanged(n)
        if (prev.customUiSoundUuids != n.customUiSoundUuids) {
            uiSounds.preloadConfiguredSounds(n)
        }
        spokenReadout.onSettingsChanged(n)
        if (prev.effectiveUiInteractionOn != n.effectiveUiInteractionOn) {
            val _ = WearPresencePublisher.publishAudioPreferencesUpdate(app)
        }
    }

    fun setSpokenReadoutEnabled(enabled: Boolean) {
        setAudio { it.copy(spokenReadoutEnabled = enabled) }
    }

    fun setPalette(key: String) {
        val resolved = ViewerHostBridge.resolvePaletteKey(key)
        prefs.paletteKey = resolved
        palette.value = resolved
        if (customTheme.value != null || prefs.customThemeJson.isNotBlank()) {
            prefs.customThemeJson = ""
            customTheme.value = null
        }
        layoutPackController.updatePalette(resolved)
        val _ = WearPresencePublisher.publishPaletteUpdate(app)
    }

    /** Updates the in-memory custom theme immediately for live preview across the app. */
    fun setCustomThemePreview(theme: CustomTheme?) {
        customTheme.value = theme?.copy(
            version = CustomThemeJsonCodec.SCHEMA_VERSION,
            active = true,
            name = theme.name.take(CustomThemeJsonCodec.MAX_THEME_NAME_LENGTH),
        )
    }

    /** Reverts any unsaved in-memory custom theme preview back to the last persisted theme. */
    fun discardCustomThemePreview() {
        customTheme.value = CustomThemeJsonCodec.parsePersistedOrNull(prefs.customThemeJson, localizedHostString(ViewerHostBridge.stringRes(ViewerHostStringKey.THEME_STUDIO_NAME_PLACEHOLDER)))
    }

    /** Persists [theme] to [Prefs] as version 1 JSON and activates it immediately. */
    fun saveCustomTheme(theme: CustomTheme) {
        val normalized = theme.copy(
            version = CustomThemeJsonCodec.SCHEMA_VERSION,
            active = true,
            name = CustomThemeJsonCodec.normalizeThemeName(theme.name, localizedHostString(ViewerHostBridge.stringRes(ViewerHostStringKey.THEME_STUDIO_NAME_PLACEHOLDER))),
        )
        prefs.customThemeJson = CustomThemeJsonCodec.toJsonString(
            normalized,
            pretty = false,
            localizedDefaultName = localizedHostString(ViewerHostBridge.stringRes(ViewerHostStringKey.THEME_STUDIO_NAME_PLACEHOLDER)),
        )
        customTheme.value = normalized
    }

    /**
     * Validates and imports a version 1 custom theme JSON string.
     * Fails closed on invalid/oversized/unsupported payloads, leaving the active theme intact.
     */
    fun importCustomThemeJson(json: String): ThemeValidationResult {
        val validation = CustomThemeJsonCodec.validateThemeJson(json, localizedDefaultName = localizedHostString(ViewerHostBridge.stringRes(ViewerHostStringKey.THEME_STUDIO_NAME_PLACEHOLDER)))
        if (validation.valid && validation.theme != null) {
            saveCustomTheme(validation.theme)
        }
        return validation
    }

    /** Clears any active custom theme override and restores the selected base palette. */
    fun resetCustomTheme() {
        prefs.customThemeJson = ""
        customTheme.value = null
    }

    fun setLayout(key: String) {
        val resolvedKey = ViewerHostBridge.resolveLayoutPackKey(key)
        val changed = resolvedKey != layout.value
        val outcome = layoutPackController.switchPack(resolvedKey, palette.value)
        if (outcome.switched) inventoryPaneCoordinator.disposeAllSecondaryPanes()
        prefs.layoutKey = resolvedKey
        layout.value = resolvedKey
        if (changed) {
            uiSounds.playInteraction(UiInteractionSound.LAYOUT_SWITCH, ViewerHostBridge.resolveLayoutPackNavChrome(resolvedKey))
        }
    }

    fun setLayoutPanelVisible(panelId: String, visible: Boolean) {
        layoutPackController.setPanelVisible(panelId, visible)
    }

    fun updateLayoutViewport(
        widthDp: Int,
        heightDp: Int,
        headerHeightDp: Int = LayoutPackStateController.DEFAULT_SHADED_HEADER_HEIGHT_DP,
    ) {
        layoutPackController.updateViewport(LpViewport(widthDp = widthDp, heightDp = heightDp), headerHeightDp)
    }

    fun floatLayoutPanel(
        panelId: String,
        rect: LpRect? = null,
        persist: Boolean = true,
        headerHeightDp: Int = LayoutPackStateController.DEFAULT_SHADED_HEADER_HEIGHT_DP,
    ) {
        layoutPackController.floatPanel(
            panelId = panelId,
            rect = rect,
            persist = persist,
            headerHeightDp = headerHeightDp,
        )
    }

    fun resetLayoutPanelFloatRect(panelId: String) {
        layoutPackController.resetPanelFloatRect(panelId)
    }

    /** Flushes any pending transient layout edits (such as floater drag/resize) to [Prefs]. */
    fun commitLayoutState() {
        layoutPackController.commitLayoutState()
    }

    fun focusLayoutPanel(panelId: String) {
        layoutPackController.focusPanel(panelId)
    }

    fun minimiseLayoutPanel(panelId: String) {
        layoutPackController.minimisePanel(panelId)
    }

    fun unminimiseLayoutPanel(panelId: String) {
        layoutPackController.unminimisePanel(panelId)
    }

    fun closeLayoutPanel(panelId: String) {
        layoutPackController.closePanel(panelId)
        if (LpLayoutModel.isSecondaryInventoryPanelId(panelId)) {
            inventoryPaneCoordinator.disposePane(panelId)
        }
    }

    /**
     * Opens a new desktop inventory floating window (`inventory`, then `inventory#2..#4`),
     * automatically enabling desktop floaters mode when needed. Returns the opened panel id,
     * or `null` if the maximum number of concurrent inventory floaters is already open.
     */
    fun openNewInventoryWindow(): String? {
        if (!desktopFloatersEnabled.value) {
            setDesktopFloatersEnabled(true)
        }
        return layoutPackController.openNewInventoryFloater()
    }

    /**
     * Closes every open desktop inventory floating window and clears secondary pane state
     * while preserving the primary inventory path.
     */
    fun closeAllInventoryWindows() {
        layoutPackController.closeAllInventoryFloaters()
        inventoryPaneCoordinator.disposeAllSecondaryPanes()
    }

    fun toggleLayoutPanelShaded(panelId: String) {
        layoutPackController.togglePanelShaded(panelId)
    }

    fun setDesktopFloatersEnabled(enabled: Boolean) {
        prefs.desktopFloatersEnabled = enabled
        desktopFloatersEnabled.value = enabled
    }

    fun setCrtEffectsEnabled(enabled: Boolean) {
        prefs.crtEffectsEnabled = enabled
        crtEffectsEnabled.value = enabled
    }

    fun setGlassEffectsEnabled(enabled: Boolean) {
        prefs.glassEffectsEnabled = enabled
        glassEffectsEnabled.value = enabled
    }

    fun setLargeTypeEnabled(enabled: Boolean) {
        prefs.largeTypeEnabled = enabled
        largeTypeEnabled.value = enabled
    }

    fun setCompactDensityEnabled(enabled: Boolean) {
        prefs.compactDensityEnabled = enabled
        compactDensityEnabled.value = enabled
    }

    fun setCompactGroupsSlot(slotKey: String) {
        val normalized = slotKey.trim().uppercase()
        prefs.compactGroupsSlot = normalized
        compactGroupsSlot.value = normalized
    }

    fun setAppLanguage(tag: String) {
        val normalized = AppLocaleController.writeStoredTag(prefs, tag)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            prefs.appLocaleMigratedToPlatform = true
        }
        appLanguageTag.value = normalized
        AppLocaleController.applyAppLocaleAndRefresh(
            context = app,
            languageTag = normalized,
            onRefresh = { ctx -> if (!ViewerHostBridge.enqueueLocaleRefresh(ctx)) LocaleRefreshCoordinator.refresh(ctx) },
        )
        refreshChatTranslationTargetLocale(app)
        syncAgentLanguageToSession()
    }

    fun setShareLanguageWithObjects(enabled: Boolean) {
        prefs.shareLanguageWithObjects = enabled
        _shareLanguageWithObjects.value = enabled
        syncAgentLanguageToSession()
    }

    internal fun syncAgentLanguageToSession(
        systemLocale: Locale = AppLocaleController.resolveSystemLocale(app),
    ) {
        val languageCode = AppLanguages.toSecondLifeLanguageCode(
            selectedTag = appLanguageTag.value,
            systemLocale = systemLocale,
        )
        session.updateAgentLanguage(
            language = languageCode,
            isPublic = _shareLanguageWithObjects.value,
        )
    }

    fun syncAppLanguageTagFromPlatform(tag: String) {
        appLanguageTag.value = AppLocaleController.normalizeStoredTag(tag)
        refreshChatTranslationTargetLocale(app)
        syncAgentLanguageToSession()
    }

    fun refreshChatTranslationTargetLocale(refreshContext: Context = app) {
        val following = prefs.isChatTranslationFollowingAppLanguage
        chatTranslationFollowsAppLanguage.value = following
        if (following) {
            chatTranslationTargetLanguage.value = prefs.resolveChatTranslationTargetLanguage(refreshContext)
        }
    }

    fun refreshParcelAudioLocale(refreshContext: Context = app) {
        parcelAudio.refreshLocale(refreshContext)
        parcelAudioLocaleRefresh.value += 1
    }

    fun refreshVoiceLiveCaptionsLocale(refreshContext: Context = app) {
        voiceLiveCaptions.refreshLocale(refreshContext)
    }

    fun refreshSpokenReadoutLocale(refreshContext: Context = app) {
        spokenReadout.refreshLocale(AppLocaleController.resolveEffectiveLocale(refreshContext))
    }

    fun refreshVoiceTelecomLocale(refreshContext: Context = app) {
        voiceTelecomCoordinator.refreshLocale(refreshContext)
    }

    fun refreshRentRemindersLocale(refreshContext: Context = app) {
        landWatchdog.refreshLocale(refreshContext)
    }

    fun setDynamicSkyIbl(on: Boolean) {
        prefs.dynamicSkyIbl = on
        dynamicSkyIbl.value = on
    }
    fun setShadowDetail(v: Int) {
        prefs.shadowDetail = v
        shadowDetail.value = prefs.shadowDetail
    }
    fun setGlowOn(on: Boolean) {
        prefs.glowOn = on
        glowOn.value = on
    }
    fun setBounceLightLevel(v: Int) {
        prefs.bounceLightLevel = v
        bounceLightLevel.value = prefs.bounceLightLevel
    }
    fun setAdaptiveExposure(on: Boolean) {
        prefs.adaptiveExposure = on
        adaptiveExposure.value = on
    }

    fun setShowHoverText(enabled: Boolean) {
        prefs.showHoverText = enabled
        showHoverText.value = enabled
    }

    fun setShowAvatarNameplates(enabled: Boolean) = setShowAvatarNameplatesEnabled(enabled)

    fun setHideLookAtFromOthers(enabled: Boolean) {
        prefs.hideLookAtFromOthers = enabled
        hideLookAtFromOthers.value = enabled
        syncLookAtPrivacyToSession()
    }

    fun setDontSendAnyLookAt(enabled: Boolean) {
        prefs.dontSendAnyLookAt = enabled
        dontSendAnyLookAt.value = enabled
        syncLookAtPrivacyToSession()
    }

    fun setShowLookAtCrosshairs(enabled: Boolean) {
        prefs.showLookAtCrosshairs = enabled
        showLookAtCrosshairs.value = enabled
    }

    fun setShowLookAtNames(enabled: Boolean) {
        prefs.showLookAtNames = enabled
        showLookAtNames.value = enabled
    }

    fun setHideOwnLookAtCrosshair(enabled: Boolean) {
        prefs.hideOwnLookAtCrosshair = enabled
        hideOwnLookAtCrosshair.value = enabled
    }

    fun setShowLookAtLines(enabled: Boolean) {
        prefs.showLookAtLines = enabled
        showLookAtLines.value = enabled
    }

    private fun syncLookAtPrivacyToSession() {
        session.setLookAtPrivacyPolicy(
            LookAtPrivacyPolicy(
                dontSendLookAtToOthers = hideLookAtFromOthers.value,
                dontSendAnyLookAt = dontSendAnyLookAt.value,
            ),
        )
    }

    fun setShowChatBubbles(enabled: Boolean) {
        prefs.showChatBubbles = enabled
        showChatBubbles.value = enabled
    }

    fun setChatBubbleOpacity(opacity: Float) {
        prefs.chatBubbleOpacity = opacity
        chatBubbleOpacity.value = prefs.chatBubbleOpacity
    }

    fun setChatBubbleFadeSeconds(seconds: Int) {
        prefs.chatBubbleFadeSeconds = seconds
        chatBubbleFadeSeconds.value = prefs.chatBubbleFadeSeconds
    }

    fun setShowObjectChatBubbles(enabled: Boolean) {
        prefs.showObjectChatBubbles = enabled
        showObjectChatBubbles.value = enabled
    }

    fun setShowPropertyLines(enabled: Boolean) {
        prefs.showPropertyLines = enabled
        showPropertyLines.value = enabled
        renderDebugFilter.value = renderDebugFilter.value.copy(showPropertyLines = enabled)
    }

    fun setShowLandOwners(enabled: Boolean) {
        prefs.showLandOwners = enabled
        showLandOwners.value = enabled
        renderDebugFilter.value = renderDebugFilter.value.copy(showLandOwners = enabled)
    }

    fun setBanLineMode(mode: BanLineMode) {
        prefs.banLineMode = mode
        banLineMode.value = mode
        renderDebugFilter.value = renderDebugFilter.value.copy(banLineMode = mode)
    }

    fun setPrivacyShieldManualEnabled(enabled: Boolean) {
        privacyShieldController.setManualEnabled(enabled)
    }

    fun onScreenRecordingStateChanged(
        sourceToken: Any,
        recordingVisible: Boolean,
    ) {
        privacyShieldController.onScreenRecordingStateChanged(sourceToken, recordingVisible)
    }

    fun onScreenRecordingStateChanged(recordingVisible: Boolean) {
        privacyShieldController.onScreenRecordingStateChanged(recordingVisible)
    }

    fun onScreenCaptured() {
        privacyShieldController.onScreenCaptured()
    }

    fun dismissPrivacyShieldScreenshotNotice() {
        privacyShieldController.dismissScreenshotNotice()
    }

    fun syncPrivacyShieldFromPrefs() {
        privacyShieldController.syncFromPersistedManualEnabled(prefs.privacyShieldManualEnabled)
    }

    /**
     * Enables or disables Pocket 3D-Off mode, persisting the choice without altering saved Wi-Fi
     * graphics preferences (`maxTextureDimension`, `keepWorldSceneInBackground`, etc.).
     */
    fun setPocketModeEnabled(enabled: Boolean) {
        prefs.pocketModeEnabled = enabled
        val changed = _pocketModeEnabled.value != enabled
        applyPocketModeRuntime(enabled)
        _pocketModeEnabled.value = enabled
        if (enabled) {
            cancelBackgroundWorldTeardown()
        } else if (!appInForeground.value && !keepWorldSceneInBackground.value) {
            scheduleBackgroundWorldTeardown()
        }
        if (changed) {
            bugReporter.recordBreadcrumb("lifecycle", if (enabled) "Pocket 3D-Off enabled" else "Pocket 3D-Off disabled")
        }
        requestQuickSettingsTilesRefresh(app)
    }

    fun togglePocketMode(): Boolean {
        val next = !_pocketModeEnabled.value
        setPocketModeEnabled(next)
        return next
    }

    fun syncPocketModeFromPrefs() {
        val persisted = prefs.pocketModeEnabled
        if (_pocketModeEnabled.value != persisted) {
            applyPocketModeRuntime(persisted)
            _pocketModeEnabled.value = persisted
            if (persisted) {
                cancelBackgroundWorldTeardown()
            }
            requestQuickSettingsTilesRefresh(app)
        }
    }

    internal fun applyPocketModeRuntime(enabled: Boolean) {
        // Update the mounted engine before publishing the host state that unmounts WorldScreen.
        // A composable effect can otherwise be disposed before it suppresses headless warmup.
        currentActiveWorldRenderEngine()?.pocketModeEnabled = enabled
        textures.setSceneFetchPaused(enabled)
        meshes.setSceneFetchPaused(enabled)
        session.setPocketModeEnabled(enabled)
    }

    fun setAntiAliasingMode(mode: AntiAliasingMode) {
        prefs.antiAliasingMode = mode
        antiAliasingMode.value = mode
    }

    fun setSsaoQuality(quality: SsaoQuality) {
        prefs.ssaoQuality = quality
        ssaoQuality.value = quality
    }

    fun setSsrEnabled(enabled: Boolean) {
        prefs.ssrEnabled = enabled
        ssrEnabled.value = enabled
    }

    fun setPbrMaterialsEnabled(enabled: Boolean) {
        prefs.pbrMaterialsEnabled = enabled
        pbrMaterialsEnabled.value = enabled
    }

    fun setRlvaEnabled(on: Boolean) {
        prefs.rlvaEnabled = on
        rlvaEnabled.value = on
        session.setRlvaEnabled(on)
    }

    fun setLovenseEnabled(on: Boolean) {
        prefs.lovenseEnabled = on
        val updated = lovenseConfig.value.copy(enabled = on).normalized()
        lovenseConfig.value = updated
        session.configureLovense(updated)
    }

    fun setLslBridgeEnabled(enabled: Boolean) {
        prefs.lslBridgeEnabled = enabled
        val updated = lslBridgeConfig.value.copy(enabled = enabled).normalized()
        lslBridgeConfig.value = updated
        session.configureLslBridge(updated)
    }

    fun setLslBridgeFlightAssist(enabled: Boolean) {
        prefs.lslBridgeFlightAssistEnabled = enabled
        val updated = lslBridgeConfig.value.copy(flightAssistEnabled = enabled).normalized()
        lslBridgeConfig.value = updated
        session.configureLslBridge(updated)
    }

    fun setLslBridgeMoveLock(enabled: Boolean) {
        prefs.lslBridgeMoveLockEnabled = enabled
        val updated = lslBridgeConfig.value.copy(moveLockEnabled = enabled).normalized()
        lslBridgeConfig.value = updated
        session.configureLslBridge(updated)
    }

    fun setLslBridgeMoveLockAutoRelease(enabled: Boolean) {
        prefs.lslBridgeMoveLockAutoRelease = enabled
        val updated = lslBridgeConfig.value.copy(moveLockAutoRelease = enabled).normalized()
        lslBridgeConfig.value = updated
        session.configureLslBridge(updated)
    }

    fun reconnectLslBridge(): Boolean = session.reconnectLslBridge()

    fun updateLovenseEndpoint(
        host: String,
        httpPort: Int,
        httpsPort: Int,
        useHttps: Boolean,
    ) {
        val cleanHost = host.trim().ifBlank { LovenseConfig.DEFAULT_HOST }
        val cleanHttpPort = httpPort.coerceIn(1, 65535)
        val cleanHttpsPort = httpsPort.coerceIn(1, 65535)
        prefs.lovenseHost = cleanHost
        prefs.lovenseHttpPort = cleanHttpPort
        prefs.lovenseHttpsPort = cleanHttpsPort
        prefs.lovenseUseHttps = useHttps
        val updated = lovenseConfig.value.copy(
            host = cleanHost,
            httpPort = cleanHttpPort,
            httpsPort = cleanHttpsPort,
            useHttps = useHttps,
        ).normalized()
        lovenseConfig.value = updated
        session.configureLovense(updated)
    }

    fun setLovenseIntensityCap(cap: Int) {
        val clamped = cap.coerceIn(LovenseConfig.MIN_INTENSITY_CAP, LovenseConfig.MAX_INTENSITY_CAP)
        prefs.lovenseIntensityCap = clamped
        val updated = lovenseConfig.value.copy(intensityCap = clamped).normalized()
        lovenseConfig.value = updated
        session.configureLovense(updated)
    }

    suspend fun discoverLovenseToys(): LovenseApiResult = session.lovense.discoverToys()

    suspend fun sendLovenseTestPulse(): LovenseApiResult = session.lovense.sendTestPulse()

    fun panicStopLovense() = session.lovense.panicStop()

    fun resumeLovense() = session.lovense.resume()

    fun approveLovensePrompt(
        objectId: UUID,
        approveOwnerForSession: Boolean = false,
        trustOwnerPermanently: Boolean = false,
    ) {
        val updatedTrusted = session.lovense.approvePrompt(
            objectId = objectId,
            approveOwnerForSession = approveOwnerForSession,
            trustOwnerPermanently = trustOwnerPermanently,
        )
        if (trustOwnerPermanently) {
            prefs.saveLovenseTrustedOwners(updatedTrusted)
            lovenseConfig.value = lovenseConfig.value.copy(trustedOwners = updatedTrusted)
        }
    }

    fun denyLovensePrompt(objectId: UUID) = session.lovense.denyPrompt(objectId)

    fun revokeLovenseObject(objectId: UUID) = session.lovense.revokeObject(objectId)

    fun revokeLovenseOwner(ownerId: UUID) {
        val updatedTrusted = session.lovense.revokeOwner(ownerId)
        prefs.saveLovenseTrustedOwners(updatedTrusted)
        lovenseConfig.value = lovenseConfig.value.copy(trustedOwners = updatedTrusted)
    }

    fun setRlvaOwnerVerificationMode(mode: RlvaOwnerVerificationMode) {
        prefs.rlvaOwnerVerificationMode = mode
        rlvaOwnerVerificationMode.value = mode
        session.setRlvaOwnerVerificationMode(mode)
    }

    fun addRlvaTrustedOwner(ownerId: UUID): Boolean {
        if (ownerId == RlvaEngine.NULL_UUID) return false
        val updated = rlvaTrustedOwners.value + ownerId
        prefs.saveRlvaTrustedOwners(updated)
        rlvaTrustedOwners.value = updated
        session.setRlvaTrustedOwners(updated)
        return true
    }

    fun removeRlvaTrustedOwner(ownerId: UUID) {
        val updated = rlvaTrustedOwners.value - ownerId
        prefs.saveRlvaTrustedOwners(updated)
        rlvaTrustedOwners.value = updated
        session.setRlvaTrustedOwners(updated)
    }

    fun setRlvaTrustPolicy(policy: RlvaTrustPolicy) {
        prefs.saveRlvaTrustPolicy(policy)
        rlvaTrustPolicy.value = policy
        session.setRlvaTrustPolicy(policy)
    }

    fun setRlvaTrustPreset(preset: RlvaTrustPreset) {
        val policy = RlvaTrustPolicy.forPreset(preset)
        setRlvaTrustPolicy(policy)
        when (preset) {
            RlvaTrustPreset.STRICT_OWNER_ONLY -> setRlvaOwnerVerificationMode(RlvaOwnerVerificationMode.OWNER_ONLY)
            RlvaTrustPreset.ROLEPLAY_RELAY -> setRlvaOwnerVerificationMode(RlvaOwnerVerificationMode.TRUSTED_OWNERS)
            RlvaTrustPreset.FURNITURE_SAFE, RlvaTrustPreset.CUSTOM -> Unit
        }
    }

    fun setRlvaCategoryAllowed(category: RlvaCommandCategory, allowed: Boolean) {
        val updated = rlvaTrustPolicy.value.withCategoryAllowed(category, allowed)
        setRlvaTrustPolicy(updated)
    }

    fun trustRlvaOwnerFromLog(ownerId: UUID): Boolean {
        if (!addRlvaTrustedOwner(ownerId)) return false
        if (rlvaOwnerVerificationMode.value == RlvaOwnerVerificationMode.OWNER_ONLY) {
            setRlvaOwnerVerificationMode(RlvaOwnerVerificationMode.TRUSTED_OWNERS)
        }
        return true
    }

    fun releaseRlvaObject(objectId: UUID) {
        session.releaseRlvaObject(objectId)
    }

    fun clearAllRlvaRestrictions() {
        session.clearRlvaRestrictions()
    }

    fun clearRlvaAuditLog() {
        session.clearRlvaAuditLog()
    }

    fun applyRenderMemoryBudget(requestedVramMb: Int) = applyRenderMemoryBudgetImpl(requestedVramMb)

    internal fun mapTileMaxDimensionPx(tier: DeviceTier): Int = if (tier == DeviceTier.CONSTRAINED) {
        MapTileLoader.CONSTRAINED_MAX_TILE_DIMENSION_PX
    } else {
        MapTileLoader.DEFAULT_MAX_TILE_DIMENSION_PX
    }

    fun setVramBudgetMb(mb: Int) {
        prefs.vramBudgetMb = mb
        vramBudgetMb.value = prefs.vramBudgetMb
        applyRenderMemoryBudget(prefs.vramBudgetMb)
    }

    fun applyRuntimeMaxTextureDimension(dimension: Int) = applyRuntimeMaxTextureDimensionImpl(dimension)

    fun applyMaxTextureDimension(dimension: Int) = applyMaxTextureDimensionImpl(dimension)

    /**
     * Re-evaluates runtime texture resolution caps and predictive preloader state from the active
     * [cellularDataSaverMode], [cellularDataSaverPreset], and [isMeteredNetwork] without ever
     * mutating saved user Wi-Fi preferences (`prefs.maxTextureDimension` or
     * `prefs.predictiveTexturePreloading`).
     */
    fun syncCellularDataSaverRuntime() {
        val saverActive = CellularDataSaverPolicy.isActive(
            mode = cellularDataSaverMode.value,
            isMeteredNetwork = networkMonitor.isMetered.value,
        )
        _cellularDataSaverActive.value = saverActive
        val targetDimension = CellularDataSaverPolicy.effectiveMaxTextureDimension(
            savedDimension = prefs.maxTextureDimension,
            saverActive = saverActive,
            preset = cellularDataSaverPreset.value,
        )
        applyRuntimeMaxTextureDimension(targetDimension)
    }

    fun setMaxTextureDimension(dimension: Int) {
        prefs.maxTextureDimension = dimension
        applyMaxTextureDimension(prefs.maxTextureDimension)
    }

    fun setMaxAvatarComplexity(arc: Int) {
        prefs.maxAvatarComplexity = arc
        maxAvatarComplexity.value = prefs.maxAvatarComplexity
    }

    fun setMaxNonImpostorAvatars(limit: Int) {
        prefs.maxNonImpostorAvatars = limit
        maxNonImpostorAvatars.value = prefs.maxNonImpostorAvatars
    }

    fun setAvatarPhysicsDetail(detail: Float) {
        prefs.avatarPhysicsDetail = detail
        avatarPhysicsDetail.value = prefs.avatarPhysicsDetail
    }

    fun setAlwaysShowFriends(enabled: Boolean) {
        prefs.alwaysShowFriends = enabled
        alwaysShowFriends.value = prefs.alwaysShowFriends
    }

    fun setRenderFriendsOnly(enabled: Boolean) {
        prefs.renderFriendsOnly = enabled
        val effective = prefs.renderFriendsOnly
        renderFriendsOnly.value = effective
        renderDebugFilter.value = renderDebugFilter.value.copy(renderFriendsOnly = effective)
    }

    fun toggleRenderFriendsOnly() {
        setRenderFriendsOnly(!renderFriendsOnly.value)
    }

    fun setAvatarOverride(
        avatarId: UUID,
        override: AvatarRenderOverride,
        displayName: String? = null,
    ) {
        val resolvedName = displayName?.trim()?.takeIf { it.isNotEmpty() && it != "—" }
            ?: session.knownName(avatarId)?.trim()?.takeIf { it.isNotEmpty() && it != "—" }
            ?: session.friends.value.firstOrNull { it.id == avatarId }?.name?.trim()?.takeIf { it.isNotEmpty() && it != "—" }
            ?: session.nearby.value.firstOrNull { it.id == avatarId }?.name?.trim()?.takeIf { it.isNotEmpty() && it != "—" }
        val updatedRecords = avatarOverrideRecords.updateAndGet { map ->
            AvatarOverrideCodec.applyRecordLruUpdate(
                current = map,
                avatarId = avatarId,
                override = override,
                displayName = resolvedName,
            )
        }
        avatarOverrides.value = updatedRecords.mapValues { it.value.override }
        prefs.saveAvatarOverrideRecords(updatedRecords)
    }

    fun clearAvatarOverrides() {
        avatarOverrideRecords.value = emptyMap()
        avatarOverrides.value = emptyMap()
        prefs.saveAvatarOverrideRecords(emptyMap())
    }

    /** Temporarily derender an object, avatar, texture, or sound until logout or region change. */
    fun derenderTemporary(
        id: UUID,
        name: String,
        type: AssetBlacklistType = AssetBlacklistType.OBJECT,
    ): Boolean {
        val selfId = session.selfId
        if (!AssetBlacklistStore.isValidTarget(id, selfId)) return false
        val regionName = session.region.value?.name?.takeIf { it.isNotBlank() } ?: lastKnownRegionName ?: "—"
        return assetBlacklistStore.addTemporary(
            entry = AssetBlacklistEntry(
                id = id,
                name = name.trim(),
                type = type,
                regionName = regionName,
                timestampMs = System.currentTimeMillis(),
            ),
            selfAvatarId = selfId,
        )
    }

    /** Permanently blacklist an object, avatar, texture, or sound and persist it for the active account/grid. */
    fun derenderPermanent(
        id: UUID,
        name: String,
        type: AssetBlacklistType = AssetBlacklistType.OBJECT,
    ): Boolean {
        val selfId = session.selfId
        if (!AssetBlacklistStore.isValidTarget(id, selfId)) return false
        val regionName = session.region.value?.name?.takeIf { it.isNotBlank() } ?: lastKnownRegionName ?: "—"
        val added = assetBlacklistStore.addPermanent(
            entry = AssetBlacklistEntry(
                id = id,
                name = name.trim(),
                type = type,
                regionName = regionName,
                timestampMs = System.currentTimeMillis(),
            ),
            selfAvatarId = selfId,
        )
        if (added) {
            prefs.saveAssetBlacklist(
                activeAccountKey(),
                assetBlacklistStore.state.value.permanentEntries,
                legacyActiveAccountKey(),
            )
        }
        return added
    }

    /** Remove an entry from either temporary or permanent blacklist so it restores on the next render frame. */
    fun removeFromAssetBlacklist(id: UUID): Boolean {
        val removed = assetBlacklistStore.remove(id)
        if (removed) {
            griefGuard.markSessionExempt(id)
            prefs.saveAssetBlacklist(
                activeAccountKey(),
                assetBlacklistStore.state.value.permanentEntries,
                legacyActiveAccountKey(),
            )
        }
        return removed
    }

    /** Clear all temporary session-only derenders immediately. */
    fun clearTemporaryDerenders(): Boolean {
        val cleared = assetBlacklistStore.clearTemporary()
        griefGuard.onSessionOrRegionReset()
        return cleared
    }

    /**
     * Re-adds a previously removed temporary or permanent [entry] (for example from an Undo
     * snackbar), persisting permanent blacklist updates and revoking any session exemption.
     */
    fun restoreBlacklistEntry(
        entry: AssetBlacklistEntry,
        isPermanent: Boolean,
    ): Boolean {
        val selfId = session.selfId
        if (!AssetBlacklistStore.isValidTarget(entry.id, selfId)) return false
        val added = if (isPermanent) {
            assetBlacklistStore.addPermanent(entry = entry, selfAvatarId = selfId)
        } else {
            assetBlacklistStore.addTemporary(entry = entry, selfAvatarId = selfId)
        }
        if (added) {
            val _ = griefGuard.revokeSessionExempt(entry.id)
            if (isPermanent) {
                prefs.saveAssetBlacklist(
                    activeAccountKey(),
                    assetBlacklistStore.state.value.permanentEntries,
                    legacyActiveAccountKey(),
                )
            }
        }
        return added
    }

    /**
     * Re-inserts previously cleared temporary derenders preserving original timestamps and region
     * names without overwriting newer permanent entries or derendering the local avatar.
     */
    fun restoreTemporaryDerenders(entries: List<AssetBlacklistEntry>): Int {
        val restored = assetBlacklistStore.restoreTemporary(
            entries = entries,
            selfAvatarId = session.selfId,
        )
        if (restored > 0) {
            for (entry in entries) {
                val _ = griefGuard.revokeSessionExempt(entry.id)
            }
        }
        return restored
    }

    /** Record the resident's decision for a pending media domain prompt, persisting permanent choices. */
    fun respondToMediaFilterPrompt(domain: String, decision: MediaDomainDecision) {
        val updatedRules = mediaDomainFilterStore.resolvePrompt(domain, decision)
        if (updatedRules != null) {
            prefs.saveMediaFilterRules(activeAccountKey(), updatedRules, legacyActiveAccountKey())
        }
    }

    /** Add a domain to the active account's persistent media allowlist. */
    fun addAllowedMediaDomain(rawDomain: String): Boolean {
        val updatedRules = mediaDomainFilterStore.addAllowedDomain(rawDomain) ?: return false
        prefs.saveMediaFilterRules(activeAccountKey(), updatedRules, legacyActiveAccountKey())
        return true
    }

    /** Add a domain to the active account's persistent media blocklist. */
    fun addBlockedMediaDomain(rawDomain: String): Boolean {
        val updatedRules = mediaDomainFilterStore.addBlockedDomain(rawDomain) ?: return false
        prefs.saveMediaFilterRules(activeAccountKey(), updatedRules, legacyActiveAccountKey())
        return true
    }

    /** Remove a domain from the active account's persistent media allowlist. */
    fun removeAllowedMediaDomain(domain: String): Boolean {
        val updatedRules = mediaDomainFilterStore.removeAllowedDomain(domain) ?: return false
        prefs.saveMediaFilterRules(activeAccountKey(), updatedRules, legacyActiveAccountKey())
        return true
    }

    /** Remove a domain from the active account's persistent media blocklist. */
    fun removeBlockedMediaDomain(domain: String): Boolean {
        val updatedRules = mediaDomainFilterStore.removeBlockedDomain(domain) ?: return false
        prefs.saveMediaFilterRules(activeAccountKey(), updatedRules, legacyActiveAccountKey())
        return true
    }

    /** Clear all session-only Allow Once / Deny Once media filter decisions. */
    fun clearMediaFilterSessionDecisions() {
        mediaDomainFilterStore.clearSessionDecisions()
    }

    /** Evaluate [url] against the active account's media domain filter, optionally queueing a prompt. */
    fun evaluateMediaDomain(
        url: String,
        source: MediaFilterSource,
        promptIfUnknown: Boolean = true,
    ): MediaDomainEvaluation {
        val evaluation = mediaDomainFilterStore.evaluateUrl(url, filterEnabled = audioSettings.value.mediaFilterEnabled)
        if (evaluation == MediaDomainEvaluation.PROMPT_REQUIRED && promptIfUnknown) {
            val _ = mediaDomainFilterStore.requestPrompt(url, source, parcelKey = null)
        }
        return evaluation
    }

    /** Toggle the strictly in-memory Grief Panic Shield without mutating saved user preferences. */
    fun setGriefPanicShieldActive(active: Boolean) = griefPanicShieldController.setActive(active)

    /** Toggle the one-tap Grief Panic Shield and return the new active state. */
    fun toggleGriefPanicShield(): Boolean = griefPanicShieldController.toggle()

    /** Arm or clear the strictly in-memory Safe Arrival render override without mutating Prefs. */
    fun setSafeArrivalOverrideActive(active: Boolean, targetRegionName: String? = null) {
        if (active) {
            safeArrivalOverrideController.activate(targetRegionName)
        } else {
            safeArrivalOverrideController.deactivate()
        }
    }

    /** Restore exact saved render settings after arriving in Safe Arrival mode. */
    fun restoreNormalVisualsFromSafeArrival() {
        safeArrivalOverrideController.deactivate()
    }

    /** Route a location/SLURL teleport through the shared pre-teleport crowd readiness coordinator. */
    fun requestPreTeleportLocation(
        regionName: String,
        x: Float = 128f,
        y: Float = 128f,
        z: Float = 25f,
        displayTitle: String = regionName,
        origin: PreTeleportOrigin = PreTeleportOrigin.TELEPORT_SCREEN,
    ) {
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

    /** Route a landmark teleport through the shared pre-teleport crowd readiness coordinator. */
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
    ) {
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

    /** Route a teleport-history entry through the shared pre-teleport crowd readiness coordinator. */
    fun requestPreTeleportHistory(
        entry: TeleportHistoryEntry,
        origin: PreTeleportOrigin = PreTeleportOrigin.TELEPORT_SCREEN,
    ) {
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

    fun confirmPreTeleportSafeArrival(enableCrowdDiet: Boolean = false) {
        preTeleportReadinessCoordinator.confirmSafeArrival(enableCrowdDiet = enableCrowdDiet)
    }

    fun selectCrowdDietPreset(preset: CrowdDietPreset) {
        crowdDietController.selectPreset(preset)
    }

    fun computeCrowdDietPlan(
        preset: CrowdDietPreset = crowdDietController.state.value.preset,
        complexityReport: AvatarComplexityReport? = resolveSelfAvatarComplexity(),
        scriptReport: app.linkpoint.core.model.AttachmentResourcesReport? = null,
    ): CrowdDietPlan = crowdDietController.buildPlan(
        preset = preset,
        complexityReport = complexityReport,
        scriptReport = scriptReport,
    )

    suspend fun startCrowdDiet(
        preset: CrowdDietPreset = crowdDietController.state.value.preset,
        complexityReport: AvatarComplexityReport? = resolveSelfAvatarComplexity(),
        scriptReport: app.linkpoint.core.model.AttachmentResourcesReport? = null,
    ): CrowdDietStartResult = crowdDietController.startCrowdDiet(
        preset = preset,
        complexityReport = complexityReport,
        scriptReport = scriptReport,
    )

    suspend fun restoreCrowdDietOutfit(): app.linkpoint.core.TryOnRevertResult = crowdDietController.restoreOutfit()

    fun confirmPreTeleportNormal() {
        preTeleportReadinessCoordinator.confirmNormalTeleport()
    }

    fun skipAndRetryLaterPreTeleport() {
        preTeleportReadinessCoordinator.skipAndRetryLater()
    }

    fun cancelPreTeleportReadiness() {
        preTeleportReadinessCoordinator.cancel()
    }

    /**
     * Restore a GriefGuard-quarantined UUID immediately and exempt it for the remainder of this
     * session so legitimate emitters or sound systems are not re-quarantined.
     */
    fun restoreGriefGuardIncident(targetId: UUID): Boolean = griefGuard.restoreIncident(targetId) { removeFromAssetBlacklist(it) }

    /** Promote a staged GriefGuard temporary quarantine incident to the permanent Asset Blacklist. */
    fun promoteGriefGuardIncidentPermanent(incident: GriefGuardIncident): Boolean {
        val label = incident.objectName?.takeIf { it.isNotBlank() }
            ?: incident.offenderName?.takeIf { it.isNotBlank() }
            ?: incident.targetId.toString().take(8)
        val added = derenderPermanent(
            id = incident.targetId,
            name = label,
            type = incident.targetType,
        )
        if (incident.reason.isCommunicationSpam) {
            session.muteEntity(
                id = incident.targetId,
                name = label,
                isObject = incident.targetType == AssetBlacklistType.OBJECT,
            )
        }
        if (added || incident.reason.isCommunicationSpam) {
            griefGuard.markPromotedPermanent(incident.targetId)
        }
        return added || incident.reason.isCommunicationSpam
    }

    /**
     * Launch `ReportAbuseDialog` pre-populated with offender, object, and region coordinate
     * metadata from a staged [GriefGuardIncident]. Never submits automatically.
     */
    fun openAbuseReportForIncident(incident: GriefGuardIncident) {
        openAbuseReport(
            AbuseReportTarget(
                abuserId = incident.offenderId,
                abuserName = incident.offenderName,
                objectId = incident.objectId,
                objectName = incident.objectName,
                position = incident.position,
                regionName = incident.regionName.takeIf { it.isNotBlank() && it != "—" },
                regionId = incident.regionId,
            ),
        )
    }

    /** Dismiss the active HUD quarantine toast/banner without restoring the quarantined source. */
    fun dismissGriefGuardBanner() {
        griefGuard.dismissLatestBanner()
    }

    fun setStereoPreviewEnabled(on: Boolean) {
        prefs.stereoPreviewEnabled = on
        stereoPreviewEnabled.value = on
    }

    fun setGpuSkinningEnabled(on: Boolean) {
        prefs.gpuSkinningEnabled = on
        gpuSkinningEnabled.value = on
    }

    fun setShadowResolutionScale(scale: Float) {
        prefs.shadowResolutionScale = scale
        shadowResolutionScale.value = prefs.shadowResolutionScale
    }

    fun setDrawDistanceMeters(meters: Float) {
        prefs.drawDistanceMeters = meters
        drawDistanceMeters.value = prefs.drawDistanceMeters
    }

    fun setMaxDrawnObjects(count: Int) {
        prefs.maxDrawnObjects = count
        maxDrawnObjects.value = prefs.maxDrawnObjects
    }

    fun setLodFactor(factor: Float) {
        prefs.lodFactor = factor
        lodFactor.value = prefs.lodFactor
    }

    fun setDynamicResolutionEnabled(on: Boolean) {
        prefs.dynamicResolutionEnabled = on
        dynamicResolutionEnabled.value = on
    }

    fun setBatterySaverEnabled(on: Boolean) {
        prefs.batterySaverEnabled = on
        batterySaverEnabled.value = on
        displayPowerMonitor.updateAppBatterySaver(on)
        hapticsController.onBatterySaverChanged(on)
    }

    fun setVSyncMode(mode: VSyncMode) {
        prefs.vsyncModeKey = mode.key
        vsyncMode.value = mode
    }

    fun setFrameRateCap(cap: FrameRateCap) {
        prefs.frameRateCapKey = cap.key
        _frameRateCap.value = cap
    }

    fun setPredictiveTexturePreloading(enabled: Boolean) {
        prefs.predictiveTexturePreloading = enabled
        predictiveTexturePreloading.value = enabled
        syncCellularDataSaverRuntime()
    }

    fun setKeepWorldSceneInBackground(enabled: Boolean) {
        prefs.keepWorldSceneInBackground = enabled
        keepWorldSceneInBackground.value = enabled
        if (enabled) {
            cancelBackgroundWorldTeardown()
        } else if (!appInForeground.value) {
            scheduleBackgroundWorldTeardown()
        }
    }

    fun setPictureInPictureEnabled(enabled: Boolean) {
        prefs.pictureInPictureEnabled = enabled
        pictureInPictureEnabled.value = enabled
    }

    fun setMaxBandwidthKbps(kbps: Int) {
        prefs.maxBandwidthKbps = kbps
        val applied = prefs.maxBandwidthKbps
        maxBandwidthKbps.value = applied
        session.setMaxBandwidthKbps(applied)
    }

    fun setAutoReconnect(on: Boolean) {
        prefs.autoReconnect = on
        autoReconnect.value = on
        if (!on) {
            companionSessionManager.cancelAllAutoReconnects()
            val wasAutoReconnectActive = autoReconnectController.isActive
            if (wasAutoReconnectActive && session.state.value != ConnectionState.CONNECTED) {
                userWantsConnected = false
                autoReconnectController.cancel()
                loginJob?.cancel()
                loginJob = null
                loginUi.value = LoginUi.Idle
                refreshActiveGrid()
                val drainedIds = outboundChatQueue.drainAll().map { it.clientId }
                session.clearReconnectSnapshot()
                session.clearVoiceContinuity()
                chatTranslationController.resetSessionState()
                chatIntelligenceController.resetSessionState()
                voiceLiveCaptions.resetForDisconnect()
                parcelAudio.resetMeteredAudioOverride()
                parcelAudio.clearReconnectMediaContinuity()
                clearUntilRelogGroupSnoozes()
                if (session.state.value != ConnectionState.DISCONNECTED) {
                    scope.launch {
                        session.cancelConnection()
                        stopSessionForegroundService()
                    }
                } else {
                    stopSessionForegroundService()
                }
                backgroundNotifications.failTrackedDirectRepliesAfter(drainedIds) {
                    clearSessionNotifications()
                }
            } else {
                autoReconnectController.cancel()
                if (session.state.value == ConnectionState.DISCONNECTED) {
                    session.clearVoiceContinuity()
                    chatTranslationController.resetSessionState()
                    chatIntelligenceController.resetSessionState()
                    stopSessionForegroundService()
                }
            }
        }
    }

    fun setKeepWifiOn(on: Boolean) {
        prefs.keepWifiOn = on
        keepWifiOn.value = on
        syncPowerWifiLock(keepWifi = on)
    }

    fun setAndroidHandoffEnabled(on: Boolean) {
        prefs.androidHandoffEnabled = on
        androidHandoffEnabled.value = on
        if (!on) {
            shutdownLocalHandoffSourceServer()
        }
    }

    fun setLocalHandoffReleaseEnabled(on: Boolean) {
        prefs.localHandoffReleaseEnabled = on
        localHandoffReleaseEnabled.value = on
        if (!on) {
            shutdownLocalHandoffSourceServer()
        }
    }

    fun shutdownLocalHandoffSourceServer() {
        val toClose = synchronized(handoffServerLock) {
            val current = activeLocalHandoffServer
            activeLocalHandoffServer = null
            current
        }
        toClose?.shutdown()
    }

    /**
     * Builds the non-PII [HandoffPayload] snapshot for Android 17 `onHandoffActivityDataRequested`.
     * When [includeLocalRelease] and [localHandoffReleaseEnabled] are both true and a session is
     * currently connected, starts (or reuses) a short-lived 60-second [LocalHandoffSourceServer]
     * advertising a single-use release nonce over NsdManager.
     */
    fun buildHandoffPayload(includeLocalRelease: Boolean = true): HandoffPayload? {
        if (!androidHandoffEnabled.value) return null
        val regionName = session.region.value?.name?.takeIf { it.isNotBlank() }
            ?: lastKnownRegionName?.takeIf { it.isNotBlank() }
        val pos = session.agentPosition.value
        val x = kotlin.math.round(pos?.x ?: 128f).toInt().coerceIn(SlurlParser.MIN_XY, SlurlParser.MAX_XY)
        val y = kotlin.math.round(pos?.y ?: 128f).toInt().coerceIn(SlurlParser.MIN_XY, SlurlParser.MAX_XY)
        val z = kotlin.math.round(pos?.z ?: 25f).toInt().coerceIn(SlurlParser.MIN_Z, SlurlParser.MAX_Z)
        val gridKey = resolveHandoffGridKey()
        val token = if (includeLocalRelease &&
            localHandoffReleaseEnabled.value &&
            session.state.value == ConnectionState.CONNECTED
        ) {
            ensureLocalHandoffToken()
        } else {
            null
        }
        return HandoffPayload(
            tab = activeAppTab.value,
            moreScreen = activeMoreSubscreen.value,
            gridKey = gridKey,
            regionName = regionName,
            x = x,
            y = y,
            z = z,
            localServiceId = token?.serviceId,
            localNonce = token?.nonce,
        )
    }

    private fun ensureLocalHandoffToken() = synchronized(handoffServerLock) {
        val existing = activeLocalHandoffServer?.activeToken(minRemainingMs = 15_000L)
        if (existing != null) {
            existing
        } else {
            activeLocalHandoffServer?.shutdown()
            val server = LocalHandoffSourceServer(
                advertiser = AndroidNsdHandoffAdvertiser(app),
                onReleaseRequested = { logoutForHandoff() },
            )
            activeLocalHandoffServer = server
            runCatching { server.start() }.getOrElse {
                server.shutdown()
                if (activeLocalHandoffServer === server) {
                    activeLocalHandoffServer = null
                }
                null
            }
        }
    }

    /**
     * Restores navigation state and preloads login destination / local release token received from
     * an Android 17 Handoff launch intent.
     */
    fun handleIncomingHandoff(payload: HandoffPayload) {
        bugReporter.recordBreadcrumb(
            "handoff",
            "Received handoff intent (tab=${payload.tab}, hasRegion=${payload.regionName != null}, hasLocalToken=${payload.hasLocalReleaseToken})",
        )
        requestAppNavigation(
            tab = payload.tab,
            moreScreen = payload.moreScreen,
            clearMoreScreen = payload.moreScreen == null,
        )
        val destination = payload.toSlurlDestination()
        val connected = session.state.value != ConnectionState.DISCONNECTED
        if (!connected) {
            val matchedGrid = payload.gridKey?.takeIf { it.isNotBlank() }?.let { key ->
                val known = Grid.ALL.any { it.key == key } || customGrids.value.any { it.key == key }
                if (known) key else null
            }
            if (matchedGrid != null) {
                retainedGrid = null
                selectActiveGrid(matchedGrid)
            }
            if (destination != null) {
                prefs.startLocation = destination.toStartLocationUri()
                pendingLoginDestination.value = destination
            }
            _pendingHandoffSession.value = PendingHandoffSession(
                tab = payload.tab,
                moreScreen = payload.moreScreen,
                gridKey = matchedGrid ?: payload.gridKey,
                regionName = destination?.region,
                localServiceId = payload.localServiceId,
                localNonce = payload.localNonce,
            )
        } else if (destination != null) {
            val currentRegion = session.region.value?.name
            if (currentRegion == null || !currentRegion.equals(destination.region, ignoreCase = true)) {
                pendingTeleportPrompt.value = destination
            }
        }
    }

    fun setCellularDataSaverMode(mode: CellularDataSaverMode) {
        prefs.cellularDataSaverModeKey = mode.key
        cellularDataSaverMode.value = mode
        syncCellularDataSaverRuntime()
    }

    fun setCellularDataSaverPreset(preset: CellularDataSaverPreset) {
        prefs.cellularDataSaverPresetKey = preset.key
        cellularDataSaverPreset.value = preset
        syncCellularDataSaverRuntime()
    }

    fun setCellularDataBudgetMb(budgetMb: Int) {
        val clamped = CellularDataSaverPolicy.clampBudgetMb(budgetMb)
        prefs.cellularDataBudgetMb = clamped
        cellularDataBudgetMb.value = clamped
        _cellularBudgetWarningActive.value = CellularDataSaverPolicy.isBudgetExceeded(
            meteredSessionBytes = meteredTrafficTracker.meteredSessionBytes.value,
            budgetMb = clamped,
        )
    }

    /** Samples Android UID [TrafficStats] counters on demand (e.g. when Settings opens). */
    fun refreshMeteredTrafficSample() {
        val bytes = meteredTrafficTracker.sample(isMeteredNow = networkMonitor.isMetered.value)
        _cellularBudgetWarningActive.value = CellularDataSaverPolicy.isBudgetExceeded(
            meteredSessionBytes = bytes,
            budgetMb = cellularDataBudgetMb.value,
        )
    }

    /** Resets the per-session metered MB counter and clears any active budget warning. */
    fun resetMeteredSessionTraffic() {
        meteredTrafficTracker.resetSession(isMeteredNow = networkMonitor.isMetered.value)
        _cellularBudgetWarningActive.value = false
    }
    fun setNotifyPrivateIm(on: Boolean) {
        prefs.notifyPrivateIm = on
        notifyPrivateIm.value = on
    }
    fun setNotifyVipFriendIm(on: Boolean) {
        prefs.notifyVipFriendIm = on
        notifyVipFriendIm.value = on
    }
    fun setNotifyGroupChat(on: Boolean) {
        prefs.notifyGroupChat = on
        notifyGroupChat.value = on
    }
    fun setNotifyLocalChat(on: Boolean) {
        prefs.notifyLocalChat = on
        notifyLocalChat.value = on
    }
    fun setNotifyInventoryOffers(on: Boolean) {
        prefs.notifyInventoryOffers = on
        notifyInventoryOffers.value = on
    }
    fun setNotifyWorldAlerts(on: Boolean) {
        prefs.notifyWorldAlerts = on
        notifyWorldAlerts.value = on
    }
    fun setNotifyRadarAlerts(on: Boolean) {
        prefs.notifyRadarAlerts = on
        notifyRadarAlerts.value = on
    }
    fun setNotifyMcpApprovals(on: Boolean) {
        prefs.notifyMcpApprovals = on
        notifyMcpApprovals.value = on
    }
    fun setNotifyEventReminders(on: Boolean) {
        prefs.notifyEventReminders = on
        notifyEventReminders.value = on
    }
    fun setRadarAlertChatRange(on: Boolean) {
        prefs.radarAlertChatRange = on
        radarAlertChatRange.value = on
    }
    fun setRadarAlertDrawDistance(on: Boolean) {
        prefs.radarAlertDrawDistance = on
        radarAlertDrawDistance.value = on
    }
    fun setRadarAlertRegion(on: Boolean) {
        prefs.radarAlertRegion = on
        radarAlertRegion.value = on
    }
    fun setRadarAlertLocalChat(on: Boolean) {
        prefs.radarAlertLocalChat = on
        radarAlertLocalChat.value = on
    }
    fun setRadarAlertToast(on: Boolean) {
        prefs.radarAlertToast = on
        radarAlertToast.value = on
    }
    fun setRadarAlertSound(on: Boolean) {
        prefs.radarAlertSound = on
        radarAlertSound.value = on
    }
    fun setFriendPresenceToast(on: Boolean) {
        prefs.friendPresenceToast = on
        friendPresenceToast.value = on
    }
    fun setFriendPresenceLocalChat(on: Boolean) {
        prefs.friendPresenceLocalChat = on
        friendPresenceLocalChat.value = on
    }
    fun setFriendPresenceSound(on: Boolean) {
        prefs.friendPresenceSound = on
        friendPresenceSound.value = on
    }
    fun setNotifyIncomingVoiceCalls(on: Boolean) {
        prefs.notifyIncomingVoiceCalls = on
        notifyIncomingVoiceCalls.value = on
    }
    fun setNotifyMissedVoiceCalls(on: Boolean) {
        prefs.notifyMissedVoiceCalls = on
        notifyMissedVoiceCalls.value = on
    }
    fun setNotifyAppUpdates(on: Boolean) {
        prefs.notifyAppUpdates = on
        notifyAppUpdates.value = on
    }
    fun setNotifyChatBubbles(on: Boolean) {
        prefs.notifyChatBubbles = on
        notifyChatBubbles.value = on
    }
    fun setKeywordAlertsEnabled(enabled: Boolean) {
        prefs.keywordAlertsEnabled = enabled
        keywordAlertConfig.update { it.copy(enabled = enabled) }
    }
    fun setKeywordAlertsList(rawKeywords: String) {
        prefs.keywordAlertsList = rawKeywords
        keywordAlertConfig.update { it.copy(rawKeywords = rawKeywords) }
    }
    fun setKeywordAlertsIncludeAvatarName(include: Boolean) {
        prefs.keywordAlertsIncludeAvatarName = include
        keywordAlertConfig.update { it.copy(includeAvatarName = include) }
    }
    fun setKeywordAlertsWholeWords(wholeWords: Boolean) {
        prefs.keywordAlertsWholeWords = wholeWords
        keywordAlertConfig.update { it.copy(wholeWordsOnly = wholeWords) }
    }
    fun setKeywordAlertsWatchLocal(watch: Boolean) {
        prefs.keywordAlertsWatchLocal = watch
        keywordAlertConfig.update { it.copy(watchLocalChat = watch) }
    }
    fun setKeywordAlertsWatchPrivateIm(watch: Boolean) {
        prefs.keywordAlertsWatchPrivateIm = watch
        keywordAlertConfig.update { it.copy(watchPrivateIm = watch) }
    }
    fun setKeywordAlertsWatchGroup(watch: Boolean) {
        prefs.keywordAlertsWatchGroup = watch
        keywordAlertConfig.update { it.copy(watchGroupChat = watch) }
    }
    fun setKeywordAlertsHighlightStyle(style: KeywordHighlightStyle) {
        prefs.keywordAlertsHighlightStyle = style
        keywordAlertConfig.update { it.copy(highlightStyle = style) }
    }
    fun setAutoSendDictatedChat(on: Boolean) {
        prefs.autoSendDictatedChat = on
        autoSendDictatedChat.value = on
    }

    fun setPlayTypingAnimation(on: Boolean) {
        prefs.playTypingAnimation = on
        playTypingAnimation.value = on
        syncTypingSettingsToSession()
    }

    fun setSendLocalTypingIndicators(on: Boolean) {
        prefs.sendLocalTypingIndicators = on
        sendLocalTypingIndicators.value = on
        syncTypingSettingsToSession()
    }

    fun setSendImTypingIndicators(on: Boolean) {
        prefs.sendImTypingIndicators = on
        sendImTypingIndicators.value = on
        syncTypingSettingsToSession()
    }

    fun syncTypingSettingsToSession() {
        session.updateTypingSettings(
            playTypingAnimation = playTypingAnimation.value,
            sendLocalTypingIndicators = sendLocalTypingIndicators.value,
            sendImTypingIndicators = sendImTypingIndicators.value,
        )
    }

    fun setChatBarCommandLineEnabled(on: Boolean) {
        prefs.chatBarCommandLineEnabled = on
        chatBarCommandLineEnabled.value = on
    }

    fun setChatAllowMuPose(on: Boolean) {
        prefs.chatAllowMuPose = on
        chatAllowMuPose.value = on
        syncChatOutboundOptionsToSession()
    }

    fun setChatAutoCloseOoc(on: Boolean) {
        prefs.chatAutoCloseOoc = on
        chatAutoCloseOoc.value = on
        syncChatOutboundOptionsToSession()
    }

    fun setChatAutoSplitLongMessages(on: Boolean) {
        prefs.chatAutoSplitLongMessages = on
        chatAutoSplitLongMessages.value = on
        syncChatOutboundOptionsToSession()
    }

    fun setRoleplayOocMode(enabled: Boolean) {
        roleplayController.setOocMode(enabled)
    }

    fun setRoleplayOocStyle(style: OocBracketStyle) {
        roleplayController.setOocStyle(style)
    }

    fun setLocalChatRange(range: LocalChatRange) {
        roleplayController.setLocalChatRange(range)
    }

    private fun resolveRoleplayAvatarId(): UUID? = session.selfId?.takeUnless { it == Messages.NULL_UUID }

    fun loadRoleplayPersonasForAvatar(avatarId: UUID) {
        roleplayController.loadPersonasForAvatar(avatarId)
    }

    fun saveRoleplayPersona(persona: RoleplayPersona, expected: RoleplayPersonaSessionScope? = roleplayPersonaAccountScope.value) {
        roleplayController.savePersona(persona, expected)
    }

    fun deleteRoleplayPersona(personaId: String, expected: RoleplayPersonaSessionScope? = roleplayPersonaAccountScope.value) {
        roleplayController.deletePersona(personaId, expected)
    }

    fun activateRoleplayPersona(persona: RoleplayPersona, expected: RoleplayPersonaSessionScope? = roleplayPersonaAccountScope.value) {
        val _ = roleplayController.activatePersona(persona, expected)
    }

    fun syncChatOutboundOptionsToSession() {
        session.updateChatOutboundOptions(
            ChatOutboundOptions(
                allowMuPose = chatAllowMuPose.value,
                autoCloseOoc = chatAutoCloseOoc.value,
                autoSplitLongMessages = chatAutoSplitLongMessages.value,
                wrapOutgoingOoc = roleplayOocMode.value,
                oocBracketStyle = roleplayOocStyle.value,
            ),
        )
    }

    fun setChatAutoReplaceEnabled(on: Boolean) {
        prefs.chatAutoReplaceEnabled = on
        chatAutoReplaceEnabled.value = on
    }

    fun setChatAutoReplaceLists(lists: List<AutoReplaceList>) {
        prefs.saveChatAutoReplaceLists(lists)
        chatAutoReplaceLists.value = lists
    }

    fun recordRecentEmoji(shortcode: String) {
        val canonical = EmojiDictionary.findByShortcode(shortcode)?.shortcode ?: return
        val updated = buildList(Prefs.MAX_RECENT_EMOJIS) {
            add(canonical)
            for (existing in recentEmojiShortcodes.value) {
                if (existing != canonical && size < Prefs.MAX_RECENT_EMOJIS) {
                    add(existing)
                }
            }
        }
        prefs.saveChatRecentEmojis(updated)
        recentEmojiShortcodes.value = updated
    }

    fun addAutoReplaceList(name: String): Boolean {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return false
        val current = chatAutoReplaceLists.value
        if (current.any { it.name.equals(trimmed, ignoreCase = true) }) return false
        setChatAutoReplaceLists(current + AutoReplaceList(name = trimmed, entries = emptyMap()))
        return true
    }

    fun deleteAutoReplaceList(name: String) {
        val updated = chatAutoReplaceLists.value.filterNot { it.name == name }
        setChatAutoReplaceLists(updated)
    }

    fun moveAutoReplaceList(index: Int, delta: Int) {
        val current = chatAutoReplaceLists.value
        val target = index + delta
        if (index !in current.indices || target !in current.indices || index == target) return
        val mutable = current.toMutableList()
        val item = mutable.removeAt(index)
        mutable.add(target, item)
        setChatAutoReplaceLists(mutable)
    }

    fun upsertAutoReplaceEntry(
        listName: String,
        originalKeyword: String?,
        keyword: String,
        replacement: String,
    ) {
        val cleanKeyword = keyword.trim()
        if (cleanKeyword.isEmpty()) return
        val updated = chatAutoReplaceLists.value.map { list ->
            if (list.name != listName) {
                list
            } else {
                val mutable = LinkedHashMap<String, String>(list.entries.size + 1)
                var replacedInPlace = false
                for ((k, v) in list.entries) {
                    if (originalKeyword != null && k == originalKeyword) {
                        mutable[cleanKeyword] = replacement
                        replacedInPlace = true
                    } else if (k != cleanKeyword) {
                        mutable[k] = v
                    }
                }
                if (!replacedInPlace) {
                    mutable[cleanKeyword] = replacement
                }
                list.copy(entries = mutable)
            }
        }
        setChatAutoReplaceLists(updated)
    }

    fun deleteAutoReplaceEntry(listName: String, keyword: String) {
        val updated = chatAutoReplaceLists.value.map { list ->
            if (list.name != listName) {
                list
            } else {
                val mutable = LinkedHashMap(list.entries)
                val _ = mutable.remove(keyword)
                list.copy(entries = mutable)
            }
        }
        setChatAutoReplaceLists(updated)
    }

    fun importAutoReplaceLists(imported: List<AutoReplaceList>) {
        if (imported.isEmpty()) return
        val merged = chatAutoReplaceLists.value.toMutableList()
        for (incoming in imported) {
            val existingIdx = merged.indexOfFirst { it.name.equals(incoming.name, ignoreCase = true) }
            if (existingIdx >= 0) {
                val existing = merged[existingIdx]
                val combinedEntries = LinkedHashMap(existing.entries)
                combinedEntries.putAll(incoming.entries)
                merged[existingIdx] = existing.copy(entries = combinedEntries)
            } else {
                merged.add(incoming)
            }
        }
        setChatAutoReplaceLists(merged)
    }

    fun nextToneRequestSeq(channelKey: String): Long = toneRequestCoordinator.nextToneRequestSeq(channelKey)

    fun isLatestToneRequest(channelKey: String, seq: Long): Boolean = toneRequestCoordinator.isLatestToneRequest(channelKey, seq)

    fun advanceAllToneRequestSeqs() = toneRequestCoordinator.advanceAllToneRequestSeqs()

    fun <T> withToneRotationLock(block: () -> T): T = toneRequestCoordinator.withToneRotationLock(block)

    fun enqueueToneRotation(
        channelKey: String,
        block: suspend () -> Unit,
    ) = toneRequestCoordinator.enqueueToneRotation(channelKey, block)

    suspend fun awaitPendingToneRotations() = toneRequestCoordinator.awaitPendingToneRotations()

    fun queryVersionedChannelCanBypassDnd(versionedChannelId: String): Boolean = queryVersionedChannelCanBypassDndImpl(versionedChannelId)

    internal fun recordDndOverrideLostChannelIds(newlyLostChannelIds: Set<String>) = recordDndOverrideLostChannelIdsImpl(newlyLostChannelIds)

    /**
     * Returns whether the active OS `NotificationChannel` for [channel] currently has Android's
     * Override Do Not Disturb enabled (`NotificationChannel.canBypassDnd()`).
     */
    fun activeChannelCanBypassDnd(channel: BackgroundNotificationChannel): Boolean = activeChannelCanBypassDndImpl(channel)

    /** Returns whether the active incoming voice call OS channel (standard or VIP) currently bypasses Do Not Disturb. */
    fun activeIncomingVoiceCallChannelCanBypassDnd(): Boolean = activeIncomingVoiceCallChannelCanBypassDndImpl()

    /** Returns whether the active VIP incoming voice call OS channel currently bypasses Do Not Disturb. */
    fun activeVipIncomingVoiceCallChannelCanBypassDnd(): Boolean = activeVipIncomingVoiceCallChannelCanBypassDndImpl()

    /** Returns whether the active missed voice call OS channel (standard or VIP) currently bypasses Do Not Disturb. */
    fun activeMissedVoiceCallChannelCanBypassDnd(): Boolean = activeMissedVoiceCallChannelCanBypassDndImpl()

    /** Returns whether the active VIP missed voice call OS channel currently bypasses Do Not Disturb. */
    fun activeVipMissedVoiceCallChannelCanBypassDnd(): Boolean = activeVipMissedVoiceCallChannelCanBypassDndImpl()

    /** Returns whether the active app updates OS channel currently bypasses Do Not Disturb. */
    fun activeAppUpdatesChannelCanBypassDnd(): Boolean = activeAppUpdatesChannelCanBypassDndImpl()

    /** Returns whether the active OS channel for logical [channelKey] currently bypasses Do Not Disturb. */
    fun activeChannelKeyCanBypassDnd(channelKey: String): Boolean = activeChannelKeyCanBypassDndImpl(channelKey)

    /** Reloads persisted DND-override-lost channels and clears any whose OS override was re-enabled. */
    fun refreshDndOverrideLostChannels() = refreshDndOverrideLostChannelsImpl()

    /** Dismisses the persisted Do Not Disturb override re-enable prompt. */
    fun dismissDndOverrideLostNotice() = dismissDndOverrideLostNoticeImpl()

    /**
     * Updates UI state immediately for [channel] and asynchronously persists [toneUri], increments
     * its Android notification channel revision counter, creates the new versioned channel
     * preserving OS customizations, and deletes the prior channel ID on [toneRotationDispatcher] in
     * strict per-channel order with latest-wins coalescing. Returns early without rotating when
     * superseded or when the live OS channel sound already matches [toneUri].
     */
    fun setNotificationTone(channel: BackgroundNotificationChannel, toneUri: String?) = toneRequestCoordinator.setBackgroundTone(channel, toneUri)

    /**
     * Updates incoming voice call ringtone UI state immediately and asynchronously persists
     * [toneUri], increments the device-local incoming call channel revision counter, creates the
     * new `voice_incoming_call_v<revision>` channel with `USAGE_NOTIFICATION_RINGTONE`, and
     * deletes the superseded channel ID on [toneRotationDispatcher] in strict revision order with
     * latest-wins coalescing.
     */
    fun setIncomingVoiceCallRingtone(toneUri: String?) = toneRequestCoordinator.setIncomingVoiceCallRingtone(toneUri)

    /**
     * Updates missed voice call tone UI state immediately and asynchronously persists [toneUri],
     * increments the device-local missed call channel revision counter, creates the new
     * `voice_missed_call_v<revision>` channel with `USAGE_NOTIFICATION`, and deletes the
     * superseded channel ID on [toneRotationDispatcher] in strict revision order with latest-wins
     * coalescing.
     */
    fun setMissedVoiceCallTone(toneUri: String?) = toneRequestCoordinator.setMissedVoiceCallTone(toneUri)

    /**
     * Updates app updates tone UI state immediately and asynchronously persists [toneUri],
     * increments the device-local app updates channel revision counter, creates the new
     * `app_updates_v<revision>` channel with `USAGE_NOTIFICATION`, and deletes the superseded
     * channel ID on [toneRotationDispatcher] in strict revision order with latest-wins coalescing.
     */
    fun setAppUpdatesTone(toneUri: String?) = toneRequestCoordinator.setAppUpdatesTone(toneUri)

    fun setAuroraGodRaysEnabled(enabled: Boolean) {
        if (rlvaEnabled.value && !session.rlva.canSetEnvironment()) return
        prefs.auroraGodRaysEnabled = enabled
        auroraSettings.update { it.copy(godRaysEnabled = enabled).normalized() }
    }

    fun setAuroraGodRaysIntensity(intensity: Float) {
        if (rlvaEnabled.value && !session.rlva.canSetEnvironment()) return
        val clamped = intensity.coerceIn(0f, 1f)
        prefs.auroraGodRaysIntensity = clamped
        auroraSettings.update { it.copy(godRaysIntensity = clamped).normalized() }
    }

    val pendingEepEditorSettingsItem = MutableStateFlow<InventoryItem?>(null)
    val pendingOpenEepEditor = MutableStateFlow(false)
    val pendingOpenLinkManager = MutableStateFlow<LinkManagerLaunchRequest?>(null)

    fun openLinkManagerBrokenLinks(scope: BrokenLinkScope = BrokenLinkScope.MY_OUTFITS) {
        pendingOpenLinkManager.value = LinkManagerLaunchRequest(
            initialTab = LinkManagerTab.BROKEN_LINKS,
            source = null,
            initialBrokenScope = scope,
        )
    }

    fun consumePendingOpenLinkManager(): LinkManagerLaunchRequest? {
        val current = pendingOpenLinkManager.value
        if (current != null) {
            pendingOpenLinkManager.value = null
        }
        return current
    }

    suspend fun requestPoseAnimationUploadQuote(
        name: String,
        description: String = "Created in Linkpoint Poser Studio",
    ): AssetUploadQuote = session.requestAnimationUploadQuote(
        name = name,
        description = description,
    )

    suspend fun uploadPoseAnimationAsset(
        name: String,
        animBytes: ByteArray,
        description: String = "Created in Linkpoint Poser Studio",
        quote: AssetUploadQuote,
    ): UploadedAssetResult = session.uploadAnimationAsset(
        name = name,
        animBytes = animBytes,
        description = description,
        quote = quote,
    )

    // ---- Floating 3D Mini-Map & Compass Waypoint Autopilot ----
    fun setMiniMapVisible(visible: Boolean) {
        prefs.miniMapVisible = visible
        miniMapState.update { it.copy(visible = visible) }
        _hudClusterVisibility.update { it.copy(showMiniMap = visible) }
        layoutPackController.setPanelVisible("map", visible)
    }

    fun cycleMiniMapZoom() {
        miniMapState.update { it.copy(zoom = it.zoom.next()) }
    }

    fun toggleMiniMapRotation() {
        miniMapState.update { it.copy(rotateWithCamera = !it.rotateWithCamera) }
    }

    fun panMiniMap(panOffsetX: Float, panOffsetY: Float) {
        if (!panOffsetX.isFinite() || !panOffsetY.isFinite()) return
        miniMapState.update { it.copy(panOffsetX = panOffsetX, panOffsetY = panOffsetY) }
    }

    fun recenterMiniMap() {
        miniMapState.update { it.copy(panOffsetX = 0f, panOffsetY = 0f) }
    }

    fun setMiniMapAutoCenter(enabled: Boolean) {
        prefs.miniMapAutoCenter = enabled
        miniMapState.update {
            if (enabled) {
                it.copy(autoCenter = true, panOffsetX = 0f, panOffsetY = 0f)
            } else {
                it.copy(autoCenter = false)
            }
        }
    }

    fun setMiniMapShowChatRings(enabled: Boolean) {
        prefs.miniMapShowChatRings = enabled
        miniMapState.update { it.copy(showChatRings = enabled) }
    }

    fun setMiniMapShowWhisperRing(enabled: Boolean) {
        prefs.miniMapShowWhisperRing = enabled
        miniMapState.update { it.copy(showWhisperRing = enabled) }
    }

    fun setMiniMapShowChatRing(enabled: Boolean) {
        prefs.miniMapShowChatRing = enabled
        miniMapState.update { it.copy(showChatRing = enabled) }
    }

    fun setMiniMapShowShoutRing(enabled: Boolean) {
        prefs.miniMapShowShoutRing = enabled
        miniMapState.update { it.copy(showShoutRing = enabled) }
    }

    fun setMiniMapShowObjects(enabled: Boolean) {
        prefs.miniMapShowObjects = enabled
        miniMapState.update { it.copy(showObjects = enabled) }
    }

    fun setMiniMapShowPropertyLines(enabled: Boolean) {
        prefs.miniMapShowPropertyLines = enabled
        miniMapState.update { it.copy(showPropertyLines = enabled) }
    }

    fun setMiniMapShowParcelsForSale(enabled: Boolean) {
        prefs.miniMapShowParcelsForSale = enabled
        miniMapState.update { it.copy(showParcelsForSale = enabled) }
    }

    fun startTrackingMiniMapAvatar(
        avatarId: UUID,
        displayLabel: String,
        position: Vec3,
    ) {
        miniMapState.update { it.copy(trackedAvatarId = avatarId) }
        val sceneObj = session.scene.findByFullId(avatarId)
        miniMapTrackingBeaconOwned = true
        setActiveBeacon(
            WorldBeacon(
                label = displayLabel.ifBlank { "Resident" },
                position = position,
                localId = sceneObj?.localId,
            ),
        )
    }

    fun syncTrackedMiniMapAvatarBeacon(
        avatarId: UUID,
        displayLabel: String,
        position: Vec3,
    ) {
        if (miniMapState.value.trackedAvatarId != avatarId) return
        val sceneObj = session.scene.findByFullId(avatarId)
        miniMapTrackingBeaconOwned = true
        setActiveBeacon(
            WorldBeacon(
                label = displayLabel.ifBlank { "Resident" },
                position = position,
                localId = sceneObj?.localId,
            ),
        )
    }

    fun stopTrackingMiniMapAvatar() {
        miniMapState.update { it.copy(trackedAvatarId = null) }
        if (miniMapTrackingBeaconOwned) {
            miniMapTrackingBeaconOwned = false
            setActiveBeacon(null)
        }
    }

    fun startWalkToWaypoint(x: Float, y: Float, z: Float? = null, label: String? = null): Boolean {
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

    fun stopWalkToWaypoint(reason: String = "Stopped") {
        session.stopAutoPilot(reason)
        miniMapState.update { it.copy(activeWaypoint = null) }
    }

    fun activeSpatialPinGridKey(): String = resolveActiveSpatialPinGridKey()

    fun activeScriptDialogAccountScope(): String = activeSpatialPinAccountScope()

    fun activeSpatialPinAccountScope(): String = resolveActiveSpatialPinAccountScope()

    /** Only a currently connected account and matching grid namespace may publish world pins. */
    fun currentSpatialPinRenderScope(): SpatialPinRenderScope? = resolveSpatialPinRenderScope(
        connected = session.state.value == ConnectionState.CONNECTED,
        expectedResidentId = spatialPinLoginResidentId,
        residentId = session.selfId,
        accountScope = resolveActiveAccountScopeOrNull(),
        sessionGrid = prefs.canonicalGridCacheKey(activeSessionGridKey, prefs.loadCustomGrids()),
        activeGrid = activeGridCacheKey.value,
        region = session.region.value,
        accountEpoch = spatialPinAccountEpoch.value,
    )

    fun updateMiniMapRegionPins(pins: List<SpatialPin>) {
        val mapped = pins.map { pin ->
            MiniMapSpatialPin(
                id = pin.id,
                x = pin.x,
                y = pin.y,
                z = pin.z,
                title = pin.title,
                category = pin.category,
                colorArgb = pin.color.argb,
            )
        }
        miniMapState.update { current ->
            if (current.regionPins == mapped) current else current.copy(regionPins = mapped)
        }
    }

    fun confirmSpatialPinImport(
        expected: PendingSpatialPinImport,
    ): Int {
        // A queued callback must consume exactly the request the user saw, never its replacement.
        if (!pendingSpatialPinImport.compareAndSet(expected, null)) return 0
        val accountScope = resolveActiveAccountScopeOrNull() ?: return 0
        val gridKey = activeSpatialPinGridKey()
        if (!expected.canImportInto(accountScope, gridKey, activeGrid.value)) return 0
        val imported = spatialPinStore.importPins(
            accountScope = accountScope,
            entries = expected.pins,
            gridScope = gridKey,
        )
        return imported.size
    }

    fun dismissSpatialPinImport(expected: PendingSpatialPinImport) {
        val _ = pendingSpatialPinImport.compareAndSet(expected, null)
    }

    fun requestCameraPreset(presetKey: String) {
        pendingCameraPreset.value = System.nanoTime() to presetKey
    }

    fun consumeCameraPreset(requestId: Long) {
        if (pendingCameraPreset.value?.first == requestId) {
            pendingCameraPreset.value = null
        }
    }

    /**
     * Resets avatar pose offsets and dispatches a one-shot skeleton reset request observed by
     * `WorldScreen` to invoke `renderer.resetAvatarSkeleton(session.selfId)`.
     */
    fun requestAvatarSkeletonReset() {
        avatarPoser.resetAvatarPose()
        val nextId = maxOf(System.nanoTime(), (pendingSkeletonReset.value ?: 0L) + 1L)
        pendingSkeletonReset.value = nextId
    }

    fun consumeAvatarSkeletonReset(requestId: Long) {
        if (pendingSkeletonReset.value == requestId) {
            pendingSkeletonReset.value = null
        }
    }

    // ---- Local & Internet MCP Server Control & Safety (delegated to ViewerHostMcpController) ----
    suspend fun ensureMcpTokensLoaded() {
        if (mcpBearerToken.value.isNotEmpty() &&
            mcpRelayToken.value.isNotEmpty() &&
            externalRoutineTriggerToken.value.isNotEmpty()
        ) {
            return
        }
        withContext(Dispatchers.IO) {
            mcpTokensMutex.withLock {
                if (mcpBearerToken.value.isEmpty()) {
                    mcpBearerToken.value = prefs.mcpBearerToken
                }
                if (mcpRelayToken.value.isEmpty()) {
                    mcpRelayToken.value = prefs.mcpRelayToken
                }
                if (externalRoutineTriggerToken.value.isEmpty()) {
                    externalRoutineTriggerToken.value = prefs.externalRoutineTriggerToken
                }
            }
        }
    }

    fun ensureMcpTokensLoadedAsync() {
        if (mcpBearerToken.value.isNotEmpty() &&
            mcpRelayToken.value.isNotEmpty() &&
            externalRoutineTriggerToken.value.isNotEmpty()
        ) {
            return
        }
        val _ = scope.launch(Dispatchers.IO) {
            ensureMcpTokensLoaded()
        }
    }

    fun setMcpServerEnabled(enabled: Boolean) = mcpController.setMcpServerEnabled(enabled)

    fun setAppFunctionsEnabled(enabled: Boolean) = mcpController.setAppFunctionsEnabled(enabled)

    fun setExternalRoutineIntentEnabled(enabled: Boolean) = mcpController.setExternalRoutineIntentEnabled(enabled)

    fun rotateExternalRoutineTriggerToken() = mcpController.rotateExternalRoutineTriggerToken()

    fun runRoutineFromTrigger(
        routineId: String,
        triggerSource: String,
        userInitiated: Boolean = false,
    ): Boolean = mcpController.runRoutineFromTrigger(
        routineId = routineId,
        triggerSource = triggerSource,
        userInitiated = userInitiated,
    )

    fun syncAppFunctions(forcePushAll: Boolean = false) = mcpController.syncAppFunctions(forcePushAll)

    fun setMcpAccessScope(scopeMode: McpAccessScope) = mcpController.setMcpAccessScope(scopeMode)

    fun setMcpLanEnabled(lan: Boolean) = mcpController.setMcpLanEnabled(lan)

    fun setMcpPublicEndpointUrl(url: String) = mcpController.setMcpPublicEndpointUrl(url)

    fun setMcpRelayUrl(url: String) = mcpController.setMcpRelayUrl(url)

    fun setMcpPort(port: Int) = mcpController.setMcpPort(port)

    fun rotateMcpBearerToken() = mcpController.rotateMcpBearerToken()

    fun rotateMcpRelayToken() = mcpController.rotateMcpRelayToken()

    fun setMcpToolPermission(toolName: String, perm: McpToolPermission) = mcpController.setMcpToolPermission(toolName, perm)

    fun applyMcpPermissionProfile(profile: McpPermissionProfile) = mcpController.applyMcpPermissionProfile(profile)

    fun resolveMcpApproval(requestId: String, choice: McpApprovalChoice) = mcpController.resolveMcpApproval(requestId, choice)

    fun extendMcpApproval(requestId: String) = mcpController.extendMcpApproval(requestId)

    fun setMcpApprovalTimeoutMs(timeoutMs: Long) = mcpController.setMcpApprovalTimeoutMs(timeoutMs)

    fun triggerMcpKillSwitch(source: String = "HUD") = mcpController.triggerMcpKillSwitch(source)

    /**
     * Execute a single MCP tool entirely in-process through [mcpPolicy] and the live [mcpBridge]
     * without starting [McpBridgeService] or binding network sockets.
     */
    suspend fun executeLocalMcpTool(
        toolName: String,
        arguments: JsonObject = buildJsonObject {},
        clientName: String = QuickRoutineRunner.DEFAULT_CLIENT_NAME,
    ): McpExecutionResult = mcpController.executeLocalMcpTool(toolName, arguments, clientName)

    suspend fun executeCommandPaletteTool(
        toolName: String,
        arguments: JsonObject = buildJsonObject {},
    ): McpExecutionResult = mcpController.executeCommandPaletteTool(toolName, arguments)

    fun recordRecentCommandPaletteId(commandId: String) = mcpController.recordRecentCommandPaletteId(commandId)

    @IgnorableReturnValue
    fun startQuickRoutine(routine: QuickRoutine): QuickRoutineStartResult = mcpController.startQuickRoutine(routine)

    fun stopQuickRoutine() = mcpController.stopQuickRoutine()

    fun dismissQuickRoutineStatus() = mcpController.dismissQuickRoutineStatus()

    fun undoLastQuickRoutine() = mcpController.undoLastQuickRoutine()

    fun saveCustomRoutine(routine: QuickRoutine) = mcpController.saveCustomRoutine(routine)

    fun deleteCustomRoutine(routineId: String) = mcpController.deleteCustomRoutine(routineId)

    fun moveCustomRoutine(routineId: String, delta: Int) = mcpController.moveCustomRoutine(routineId, delta)

    fun saveAutomationRule(rule: app.linkpoint.core.mcp.AutomationRule) = mcpController.saveAutomationRule(rule)

    fun setAutomationRuleEnabled(ruleId: String, enabled: Boolean) = mcpController.setAutomationRuleEnabled(ruleId, enabled)

    fun deleteAutomationRule(ruleId: String) = mcpController.deleteAutomationRule(ruleId)

    fun undoLastAutomationExecution() = mcpController.undoLastAutomationExecution()

    fun dismissAutomationBanner() = mcpController.dismissAutomationBanner()

    fun resetMcpKillSwitch() = mcpController.resetMcpKillSwitch()

    fun clearMcpAuditLog() = mcpController.clearMcpAuditLog()

    @IgnorableReturnValue
    fun requestAppNavigation(
        tab: String? = null,
        moreScreen: String? = null,
        clearMoreScreen: Boolean = false,
        worldTool: String? = null,
        zenMode: Boolean? = null,
        startupOverlay: String? = null,
        preserveReturnDestination: Boolean = false,
        pushMoreScreen: Boolean = false,
    ): Long {
        val stamp = navigationRequestSeq.incrementAndGet()
        if (!tab.isNullOrBlank()) {
            val cleanTab = tab.trim().uppercase()
            pendingTabReturnPreserve.value = if (preserveReturnDestination) stamp else null
            pendingTabNavigation.value = stamp to cleanTab
        }
        if (clearMoreScreen) {
            pendingMorePush.value = null
            pendingMoreNavigation.value = stamp to null
        } else if (!moreScreen.isNullOrBlank()) {
            val cleanMore = moreScreen.trim().uppercase()
            pendingMorePush.value = if (pushMoreScreen) stamp else null
            pendingMoreNavigation.value = stamp to cleanMore
        }
        if (!worldTool.isNullOrBlank()) {
            val cleanTool = worldTool.trim().uppercase()
            pendingWorldToolNavigation.value = stamp to cleanTool
        }
        if (zenMode != null) {
            pendingZenModeRequest.value = stamp to zenMode
        }
        if (!startupOverlay.isNullOrBlank()) {
            val cleanOverlay = startupOverlay.trim().uppercase()
            pendingStartupOverlayNavigation.value = stamp to cleanOverlay
        }
        return stamp
    }

    fun reportAppTab(tabName: String) {
        val pending = pendingTabNavigation.value
        if (pending != null && !pending.second.equals(tabName, ignoreCase = true)) {
            return
        }
        activeAppTab.value = tabName
        bugReporter.noteCurrentScreen(tabName)
    }

    fun consumeTabNavigation(requestId: Long) {
        if (pendingTabNavigation.value?.first == requestId) pendingTabNavigation.value = null
        if (pendingTabReturnPreserve.value == requestId) pendingTabReturnPreserve.value = null
    }

    /**
     * Queues a one-shot request to reveal [itemId] in `InventoryScreen` (resolving links to their
     * original item) and switches the app destination to `INVENTORY`.
     */
    fun requestInventoryReveal(itemId: UUID, fallbackName: String? = null) {
        val stamp = System.nanoTime()
        pendingInventoryReveal.value = PendingInventoryRevealRequest(
            requestId = stamp,
            itemId = itemId,
            fallbackName = fallbackName,
        )
        requestAppNavigation(tab = "INVENTORY", clearMoreScreen = true)
    }

    fun consumeInventoryReveal(requestId: Long) {
        if (pendingInventoryReveal.value?.requestId == requestId) pendingInventoryReveal.value = null
    }

    /**
     * Queues a one-shot request to focus [wearableType] (and optional layer [itemId]) in
     * `AppearanceEditorTab`, selects the `appearance` sub-view on `OUTFITS`, and switches the app
     * destination to `OUTFITS`.
     */
    fun requestWearableEdit(wearableType: WearableType, itemId: UUID? = null) {
        val stamp = System.nanoTime()
        pendingWearableEdit.value = PendingWearableEditRequest(
            requestId = stamp,
            wearableType = wearableType,
            itemId = itemId,
        )
        subViews.select(ScreenSubViewRegistry.SCREEN_OUTFITS, "appearance")
        requestAppNavigation(tab = "OUTFITS", clearMoreScreen = true)
    }

    fun consumeWearableEdit(requestId: Long) {
        if (pendingWearableEdit.value?.requestId == requestId) pendingWearableEdit.value = null
    }

    /**
     * Queues a one-shot request to select the live scene object [localId] in `BuildStudioSheet`
     * on [initialTab] and switches the app destination to `WORLD`.
     */
    fun requestBuildStudioEdit(
        localId: Long,
        initialTab: BuildStudioTab = BuildStudioTab.OBJECT,
    ) {
        val stamp = System.nanoTime()
        pendingBuildStudioEdit.value = PendingBuildStudioEditRequest(
            requestId = stamp,
            localId = localId,
            initialTab = initialTab,
        )
        requestAppNavigation(tab = "WORLD", clearMoreScreen = true)
    }

    fun consumeBuildStudioEdit(requestId: Long) {
        if (pendingBuildStudioEdit.value?.requestId == requestId) pendingBuildStudioEdit.value = null
    }

    /**
     * Queues a one-shot desktop build command for `WorldScreen` / `BuildStudioSheet`.
     *
     * `UNDO` and `REDO` are ignored when Build Studio is closed or has no available history so
     * they never unexpectedly open Build Studio. `TOGGLE_BUILD_TOOLS` only navigates to `WORLD`
     * when opening Build Studio.
     */
    fun requestDesktopBuildCommand(command: DesktopBuildCommand) {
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

    fun consumeDesktopBuildCommand(requestId: Long) {
        if (pendingDesktopBuildCommand.value?.requestId == requestId) {
            pendingDesktopBuildCommand.value = null
        }
    }

    fun reportBuildUndoRedoAvailability(canUndo: Boolean, canRedo: Boolean) {
        val next = BuildUndoRedoAvailability(canUndo = canUndo, canRedo = canRedo)
        if (buildUndoRedoAvailability.value != next) {
            buildUndoRedoAvailability.value = next
        }
    }

    fun reportMoreSubscreen(screenName: String?) {
        val pending = pendingMoreNavigation.value
        if (pending != null && !pending.second.equals(screenName, ignoreCase = true)) {
            return
        }
        activeMoreSubscreen.value = screenName
        if (screenName != null) bugReporter.noteCurrentScreen(screenName)
    }

    fun consumeMoreNavigation(requestId: Long) {
        if (pendingMoreNavigation.value?.first == requestId) pendingMoreNavigation.value = null
        if (pendingMorePush.value == requestId) pendingMorePush.value = null
    }

    fun reportWorldTool(toolName: String) {
        activeWorldToolName.value = toolName
    }

    fun consumeWorldToolNavigation(requestId: Long) {
        if (pendingWorldToolNavigation.value?.first == requestId) pendingWorldToolNavigation.value = null
    }

    fun reportZenMode(enabled: Boolean) {
        zenModeActive.value = enabled
        layoutPackController.setZen(enabled)
    }

    fun consumeZenModeRequest(requestId: Long) {
        if (pendingZenModeRequest.value?.first == requestId) pendingZenModeRequest.value = null
    }

    fun reportStartupOverlay(overlayName: String) {
        activeStartupOverlay.value = overlayName
    }

    fun consumeStartupOverlayNavigation(requestId: Long) {
        if (pendingStartupOverlayNavigation.value?.first == requestId) pendingStartupOverlayNavigation.value = null
    }

    fun updateLatestWorldStats(stats: WorldStats) {
        latestWorldStats.value = stats
    }

    fun startLocalGrid(shareable: Boolean = false) {
        val intent = Intent(app, LocalGridService::class.java)
            .putExtra(LocalGridService.EXTRA_ENABLED, true)
            .putExtra(LocalGridService.EXTRA_SHAREABLE, shareable)
        startLocalGridForegroundService(
            appInForeground = appInForeground.value,
            serviceRunning = LocalGridService.activeInstance != null,
            currentStatus = LocalGridRuntime.status.value,
            currentLocalGridEnabled = prefs.localGridEnabled,
            setLocalGridEnabled = { prefs.localGridEnabled = it },
            setLocalGridShareable = { prefs.localGridShareable = shareable },
            updateStatus = { LocalGridRuntime.update(it) },
            startForegroundService = { app.startForegroundService(intent) },
            backgroundStartMessage =
            localRegionStartMessage(ViewerHostBridge.stringRes(ViewerHostStringKey.LOGIN_LOCAL_REGION_BACKGROUND_START)),
            foregroundServiceFailureMessage =
            localRegionStartMessage(ViewerHostBridge.stringRes(ViewerHostStringKey.LOGIN_LOCAL_REGION_FOREGROUND_SERVICE_FAILED)),
        )
    }

    fun stopLocalGrid() {
        prefs.localGridEnabled = false
        app.stopService(Intent(app, LocalGridService::class.java))
        LocalGridRuntime.update(LocalGridStatus.Stopped)
    }

    fun setAuroraSkyForcePreview(preview: Boolean) {
        if (rlvaEnabled.value && !session.rlva.canSetEnvironment()) return
        auroraSettings.update { it.copy(skyAuroraForcePreview = preview).normalized() }
    }

    fun setAuroraFogDensityMultiplier(multiplier: Float) {
        if (rlvaEnabled.value && !session.rlva.canSetEnvironment()) return
        val clamped = multiplier.coerceIn(0f, 2f)
        prefs.auroraFogDensityMultiplier = clamped
        auroraSettings.update { it.copy(fogDensityMultiplier = clamped).normalized() }
    }

    fun setAuroraBloomStrength(strength: Float) {
        val clamped = strength.coerceIn(0f, 1.5f)
        prefs.auroraBloomStrength = clamped
        auroraSettings.update { it.copy(bloomStrength = clamped).normalized() }
    }

    fun setAuroraProgressiveAvatarStreaming(enabled: Boolean) {
        prefs.auroraProgressiveAvatarStreaming = enabled
        auroraSettings.update { it.copy(progressiveAvatarStreaming = enabled).normalized() }
    }

    fun setAuroraAvatarLoadingSilhouetteMode(mode: app.linkpoint.core.env.AvatarLoadingSilhouetteMode) {
        prefs.auroraAvatarLoadingSilhouetteMode = mode
        auroraSettings.update { it.copy(avatarLoadingSilhouetteMode = mode).normalized() }
    }

    fun setLocalHoverHeight(zMeters: Float, syncImmediately: Boolean = false) {
        val raw = if (zMeters.isFinite()) zMeters.coerceIn(ViewerSession.MIN_HOVER_HEIGHT, ViewerSession.MAX_HOVER_HEIGHT) else 0f
        val clamped = if (kotlin.math.abs(raw) < 0.004f) 0f else raw
        localHoverHeight.value = clamped
        session.selfId?.let { prefs.setAvatarHoverHeight(it, clamped) }
        session.setLocalHoverHeight(clamped, syncToGrid = syncImmediately)
        hoverSyncDebouncer.schedule(clamped, syncImmediately)
    }

    /**
     * Record that a Filament engine attempt is starting, synchronously, so a
     * native crash during engine creation is detected at next launch and either
     * steps Vulkan down to Filament OpenGL ES with a fallback latch or
     * auto-reverts to Lumiya GLES (see [interruptedRenderAttemptApi]).
     */
    fun beginRenderAttempt(resolvedApi: FilamentBackendApi? = null) {
        if (renderEngineBackend.value == RenderEngineBackend.FILAMENT) {
            prefs.renderAttemptMarker = RenderBackendProbe.encodeRenderAttemptMarker(
                apiPreference = filamentGraphicsApi.value,
                resolvedApi = resolvedApi,
            )
        }
    }

    /** Clear the render-attempt marker once any engine is ready (success or fallback). */
    fun completeRenderAttempt() {
        if (prefs.renderAttemptMarker.isNotEmpty()) {
            prefs.renderAttemptMarker = ""
        }
    }

    fun setRenderEngineBackend(backend: RenderEngineBackend) {
        if (backend != RenderEngineBackend.FILAMENT) {
            completeRenderAttempt()
        }
        if (prefs.renderCrashRecoveryNotice.isNotEmpty()) {
            prefs.renderCrashRecoveryNotice = ""
        }
        prefs.renderEngineBackendKey = backend.key
        renderEngineBackend.value = backend
        val cur = renderBackendStatus.value
        renderBackendStatus.value = RenderBackendProbe.evaluatePreFlight(
            requested = backend,
            glesMajor = cur.detectedGlesMajor,
            glesMinor = cur.detectedGlesMinor,
            filamentApiPreference = filamentGraphicsApi.value,
            vulkanCapability = cur.vulkanCapability,
            vulkanRuntimeFallbackLatch = RenderBackendProbe.resolveVulkanAutoFallbackLatch(prefs, app),
        )
    }

    fun setFilamentGraphicsApi(api: FilamentGraphicsApi) {
        if (prefs.renderCrashRecoveryNotice.isNotEmpty()) {
            prefs.renderCrashRecoveryNotice = ""
        }
        prefs.filamentGraphicsApiKey = api.key
        filamentGraphicsApi.value = api
        val cur = renderBackendStatus.value
        renderBackendStatus.value = RenderBackendProbe.evaluatePreFlight(
            requested = renderEngineBackend.value,
            glesMajor = cur.detectedGlesMajor,
            glesMinor = cur.detectedGlesMinor,
            filamentApiPreference = api,
            vulkanCapability = cur.vulkanCapability,
            vulkanRuntimeFallbackLatch = RenderBackendProbe.resolveVulkanAutoFallbackLatch(prefs, app),
        )
    }

    fun updateRenderBackendStatus(status: RenderBackendStatus) {
        renderBackendStatus.update { current ->
            RenderBackendProbe.mergeRenderBackendStatus(
                current = current,
                incoming = status,
            )
        }
    }

    fun refreshRenderBackendCapabilityAsync(): kotlinx.coroutines.Job = scope.launch(
        renderBackendProbeDispatcher,
    ) {
        try {
            refreshRenderBackendCapability()
        } catch (t: CancellationException) {
            throw t
        } catch (t: Throwable) {
            renderBackendProbeFailure = t
            throw t
        }
    }

    private fun refreshRenderBackendCapability() {
        val (major, minor) = RenderBackendProbe.detectDeviceGlEsVersion(app)
        val vulkanCapability = RenderBackendProbe.detectDeviceVulkanCapability(
            context = app,
            allowEglProbe = true,
            prefs = prefs,
        )
        renderBackendStatus.update { current ->
            RenderBackendProbe.mergeAsyncCapabilityRefresh(
                current = current,
                requestedBackend = renderEngineBackend.value,
                filamentApiPreference = filamentGraphicsApi.value,
                glesMajor = major,
                glesMinor = minor,
                vulkanCapability = vulkanCapability,
                vulkanRuntimeFallbackLatch = RenderBackendProbe.resolveVulkanAutoFallbackLatch(prefs, app),
            )
        }
        val probedRenderer = vulkanCapability.gpuRenderer.trim()
        val updatedProfile = _deviceHardwareProfile.updateAndGet { current ->
            current.copy(
                glesMajor = if (major > 0) major else current.glesMajor,
                glesMinor = if (major > 0) minor else current.glesMinor,
                vulkanSupported = vulkanCapability.supported || current.vulkanSupported,
                vulkanMajor = if (vulkanCapability.major > 0) vulkanCapability.major else current.vulkanMajor,
                vulkanMinor = if (vulkanCapability.minor > 0) vulkanCapability.minor else current.vulkanMinor,
                gpuRenderer = probedRenderer.ifBlank { current.gpuRenderer },
            )
        }
        if (probedRenderer.isNotBlank()) {
            val resolvedTier = classifyDeviceTier(updatedProfile)
            if (resolvedTier != deviceTier) {
                applyRuntimeDeviceTierReclassification(resolvedTier, updatedProfile)
            }
        }
    }

    fun applyRuntimeDeviceTierReclassification(
        newTier: DeviceTier,
        profile: DeviceHardwareProfile = _deviceHardwareProfile.value,
    ) = applyRuntimeDeviceTierReclassificationImpl(newTier = newTier, profile = profile)

    fun dismissRenderFallbackNotice() {
        val cur = renderBackendStatus.value
        if (!cur.noticeDismissed) {
            renderBackendStatus.value = cur.copy(noticeDismissed = true)
        }
    }

    /**
     * Dismiss the fallback or crash-recovery notice from Graphics Settings, clearing any
     * persisted crash-recovery revert notice so it does not reappear after restart/reboot.
     */
    fun dismissPersistedRenderFallbackNotice() = dismissPersistedRenderFallbackNoticeImpl()

    /**
     * Explicitly retry Filament / Vulkan from Graphics Settings: clears any persisted
     * crash-recovery revert notice and any per-fingerprint Vulkan Auto-mode crash latch,
     * restores Filament (and the interrupted API preference when recovering from crash-revert),
     * re-evaluates pre-flight status, and increments [renderEngineRetryNonce].
     */
    fun retryFilamentOrVulkanRenderer() = retryFilamentOrVulkanRendererImpl()

    fun currentGraphicsSnapshot(): GraphicsQualitySnapshot = currentGraphicsSnapshotImpl()

    fun applyGraphicsSnapshot(snapshot: GraphicsQualitySnapshot) = applyGraphicsSnapshotImpl(snapshot)

    fun applyGraphicsPreset(preset: GraphicsPreset) {
        applyGraphicsSnapshot(preset.toSnapshot())
    }

    fun resetGraphicsToRecommended() {
        applyGraphicsPreset(recommendedGraphicsPreset)
    }

    fun saveGraphicsPreset(rawName: String): Boolean = saveGraphicsPresetImpl(rawName)

    fun deleteSavedGraphicsPreset(name: String) = deleteSavedGraphicsPresetImpl(name)

    fun setXrIpdMm(mm: Float) {
        prefs.xrIpdMm = mm
        xrIpdMm.value = prefs.xrIpdMm
    }

    fun setXrHeadTrackingEnabled(on: Boolean) {
        prefs.xrHeadTrackingEnabled = on
        xrHeadTrackingEnabled.value = on
    }

    fun setHandheldGyroEnabled(on: Boolean) {
        prefs.handheldGyroEnabled = on
        _handheldGyroEnabled.value = on
    }

    fun setDisableCameraConstraints(on: Boolean) {
        prefs.disableCameraConstraints = on
        _disableCameraConstraints.value = on
    }

    @androidx.annotation.VisibleForTesting
    var gridLiveInfoFetcherOverride: (suspend (Grid) -> GridLiveInfo)? = null

    suspend fun fetchGridLiveInfo(grid: Grid): GridLiveInfo = fetchGridLiveInfoImpl(grid)

    suspend fun addCustomGrid(
        rawUri: String,
        customLabel: String = "",
        allowCleartextCaps: Boolean = false,
        allowInsecureTls: Boolean = false,
        tlsFingerprintSha256: String? = null,
    ): Grid = addCustomGridImpl(
        rawUri = rawUri,
        customLabel = customLabel,
        allowCleartextCaps = allowCleartextCaps,
        allowInsecureTls = allowInsecureTls,
        tlsFingerprintSha256 = tlsFingerprintSha256,
    )

    suspend fun updateCustomGrid(
        existingKey: String,
        rawUri: String,
        customLabel: String = "",
        allowCleartextCaps: Boolean = false,
        allowInsecureTls: Boolean = false,
    ): Grid = updateCustomGridImpl(
        existingKey = existingKey,
        rawUri = rawUri,
        customLabel = customLabel,
        allowCleartextCaps = allowCleartextCaps,
        allowInsecureTls = allowInsecureTls,
    )

    suspend fun refreshCustomGrid(
        existingKey: String,
        rawUri: String? = null,
        customLabel: String? = null,
        allowCleartextCaps: Boolean? = null,
        allowInsecureTls: Boolean? = null,
    ): Grid = refreshCustomGridImpl(
        existingKey = existingKey,
        rawUri = rawUri,
        customLabel = customLabel,
        allowCleartextCaps = allowCleartextCaps,
        allowInsecureTls = allowInsecureTls,
    )

    @androidx.annotation.VisibleForTesting
    fun finishCustomGridUpdate(
        existingGrid: Grid,
        updatedGrid: Grid,
        updatedList: List<Grid>,
    ): Grid = finishCustomGridUpdateImpl(
        existingGrid = existingGrid,
        updatedGrid = updatedGrid,
        updatedList = updatedList,
    )

    fun deleteCustomGrid(key: String) = deleteCustomGridImpl(key)

    fun setActiveBeacon(beacon: WorldBeacon?) {
        activeBeacon.value = beacon
    }

    fun updateRenderDebugFilter(transform: (RenderDebugFilter) -> RenderDebugFilter) {
        renderDebugFilter.value = transform(renderDebugFilter.value)
    }

    fun setBeaconCategoryEnabled(category: BeaconCategory, enabled: Boolean) {
        renderDebugFilter.value = renderDebugFilter.value.withBeaconCategory(category, enabled)
    }

    fun setHighlightTransparent(enabled: Boolean) {
        renderDebugFilter.value = renderDebugFilter.value.copy(highlightTransparent = enabled)
    }

    fun setShowWireframe(enabled: Boolean) {
        renderDebugFilter.value = renderDebugFilter.value.copy(showWireframe = enabled)
    }

    fun setShowPhysicsShapes(enabled: Boolean) {
        renderDebugFilter.value = renderDebugFilter.value.copy(showPhysicsShapes = enabled)
    }

    fun setPhysicsOverlayRangeMeters(rangeMeters: Float) {
        val clamped = rangeMeters.coerceIn(
            RenderDebugFilter.MIN_PHYSICS_OVERLAY_RANGE_METERS,
            RenderDebugFilter.MAX_PHYSICS_OVERLAY_RANGE_METERS,
        )
        renderDebugFilter.value = renderDebugFilter.value.copy(physicsOverlayRangeMeters = clamped)
    }

    fun setPhysicsOverlayOpacity(opacity: Float) {
        val clamped = opacity.coerceIn(
            RenderDebugFilter.MIN_PHYSICS_OVERLAY_OPACITY,
            RenderDebugFilter.MAX_PHYSICS_OVERLAY_OPACITY,
        )
        renderDebugFilter.value = renderDebugFilter.value.copy(physicsOverlayOpacity = clamped)
    }

    fun setBeaconRangeMeters(rangeMeters: Float) {
        val clamped = rangeMeters.coerceIn(
            RenderDebugFilter.MIN_BEACON_RANGE_METERS,
            RenderDebugFilter.MAX_BEACON_RANGE_METERS,
        )
        renderDebugFilter.value = renderDebugFilter.value.copy(beaconRangeMeters = clamped)
    }

    fun setBeaconWidthMeters(widthMeters: Float) {
        val clamped = widthMeters.coerceIn(
            RenderDebugFilter.MIN_BEACON_WIDTH_METERS,
            RenderDebugFilter.MAX_BEACON_WIDTH_METERS,
        )
        renderDebugFilter.value = renderDebugFilter.value.copy(beaconWidthMeters = clamped)
    }

    fun clearDiagnosticOverlays() {
        renderDebugFilter.value = renderDebugFilter.value.clearDiagnosticOverlays()
    }

    fun setQuickTouchEnabled(enabled: Boolean) {
        prefs.quickTouchEnabled = enabled
        quickTouchEnabled.value = enabled
    }

    fun setReduceMotionEnabled(enabled: Boolean) = applyReduceMotionEnabled(enabled)

    fun setDeveloperModeEnabled(enabled: Boolean) {
        prefs.developerModeEnabled = enabled
        developerModeEnabled.value = enabled
        bugReporter.recordBreadcrumb("settings", "3D diagnostic HUD ${if (enabled) "enabled" else "disabled"}")
    }

    fun setKeypadModeOverrideEnabled(enabled: Boolean) {
        prefs.keypadModeOverrideEnabled = enabled
        keypadModeOverrideEnabled.value = enabled
        bugReporter.recordBreadcrumb("settings", "Keypad mode override ${if (enabled) "enabled" else "disabled"}")
    }

    fun setPerformanceMonitorEnabled(enabled: Boolean) {
        prefs.performanceMonitorEnabled = enabled
        performanceMonitorEnabled.value = enabled
        _hudClusterVisibility.update { it.copy(performanceMonitorEnabled = enabled) }
        bugReporter.recordBreadcrumb("settings", "Performance monitor overlay ${if (enabled) "enabled" else "disabled"}")
    }

    fun setShowRenderStats(enabled: Boolean) {
        prefs.showRenderStats = enabled
        showRenderStats.value = enabled
        _hudClusterVisibility.update { it.copy(showRenderStats = enabled) }
        bugReporter.recordBreadcrumb("settings", "Render stats HUD ${if (enabled) "shown" else "hidden"}")
    }

    fun setShowLagMeter(enabled: Boolean) {
        prefs.showLagMeter = enabled
        showLagMeter.value = enabled
        _hudClusterVisibility.update { it.copy(showLagMeter = enabled) }
        bugReporter.recordBreadcrumb("settings", "Lag Meter HUD ${if (enabled) "shown" else "hidden"}")
    }

    fun setTelemetryVerbosity(verbosity: TelemetryVerbosity) {
        prefs.telemetryVerbosity = verbosity
        telemetryVerbosity.value = verbosity
        bugReporter.recordBreadcrumb("settings", "Telemetry verbosity set to ${verbosity.storageKey}")
    }

    fun setMouselookSelfVisibility(mode: MouselookSelfVisibility) {
        prefs.mouselookSelfVisibility = mode
        mouselookSelfVisibility.value = mode
        hideSelfInMouselook.value = mode != MouselookSelfVisibility.SHOW_ALL
        renderDebugFilter.value = renderDebugFilter.value.copy(mouselookSelfVisibility = mode)
    }

    fun setShowHudsInMouselook(enabled: Boolean) {
        prefs.showHudsInMouselook = enabled
        showHudsInMouselook.value = enabled
    }

    /**
     * Batch-requests missing object properties and resident names for up to [maxRequests]
     * unnamed in-sight objects and briefly waits up to [timeoutMs] for replies so the
     * self-diagnostic export can label scene entities accurately.
     */
    suspend fun resolveNamesForObjects(
        requests: List<Pair<Long, UUID?>>,
        maxRequests: Int = 100,
        timeoutMs: Long = 1200L,
    ) {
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

    fun addCameraBookmark(bookmark: CameraBookmark) {
        val updated = cameraBookmarks.updateAndGet { list ->
            CameraBookmarkCodec.addOrReplace(list, bookmark)
        }
        prefs.saveCameraBookmarks(updated)
    }

    fun removeCameraBookmark(name: String) {
        val updated = cameraBookmarks.updateAndGet { list ->
            list.filterNot { it.name == name }
        }
        prefs.saveCameraBookmarks(updated)
    }

    fun addCameraRail(rail: CameraRail) {
        if (!rail.isValid) return
        val updated = cameraRails.updateAndGet { list ->
            val filtered = list.filterNot { it.id == rail.id }
            (filtered + rail).takeLast(CameraRail.MAX_SAVED_RAILS)
        }
        prefs.saveCameraRails(updated)
    }

    fun removeCameraRail(id: String) {
        val updated = cameraRails.updateAndGet { list ->
            list.filterNot { it.id == id }
        }
        prefs.saveCameraRails(updated)
    }

    fun updateInputConfig(newConfig: InputConfig) {
        prefs.inputConfigRaw = newConfig.serialize()
        worldInput.updateConfig(newConfig)
    }

    // ---- Categorized Settings Backup, Restore & Scoped Reset (delegated to ViewerHostSettingsBackupController) ----

    /**
     * Resyncs every [Prefs]-backed [MutableStateFlow], [WorldInputController], [AssetCacheManager],
     * [app.linkpoint.core.model.DisplayNameFormat], [LayoutPackStateController], [AutoBugReporter],
     * [McpPolicyController], and [AssetBlacklistStore] immediately after a settings restore or reset,
     * without requiring an app restart or touching Keystore secrets / disk caches.
     */
    fun reloadPreferencesFromStore() = settingsBackupController.reloadPreferencesFromStore()

    /** Serializes allowlisted non-secret settings for [categories] into a versioned JSON backup. */
    fun exportSettingsBackupJson(
        categories: Set<SettingsCategory> = SettingsCategory.entries.toSet(),
    ): String = settingsBackupController.exportSettingsBackupJson(categories)

    /**
     * Imports only [selectedCategories] from [document], resyncs all live flows immediately, and
     * returns a [SettingsImportResult] with an in-memory rollback snapshot.
     */
    fun importSettingsBackup(
        document: SettingsBackupDocument,
        selectedCategories: Set<SettingsCategory>,
    ): SettingsImportResult = settingsBackupController.importSettingsBackup(document, selectedCategories)

    /**
     * Resets all allowlisted settings in [categories] to defaults, resyncs live flows immediately,
     * and returns an in-memory [SettingsRollbackSnapshot] for Undo.
     */
    fun resetSettingsCategories(categories: Set<SettingsCategory>): SettingsRollbackSnapshot = settingsBackupController.resetSettingsCategories(categories)

    /** Reverts a prior reset or import using [snapshot] and resyncs all live flows immediately. */
    fun restoreSettingsRollback(snapshot: SettingsRollbackSnapshot) = settingsBackupController.restoreSettingsRollback(snapshot)

    /** Releases any unreferenced SAF tone read grants retained for [snapshot] once Undo closes. */
    fun finalizeSettingsRollback(snapshot: SettingsRollbackSnapshot) = settingsBackupController.finalizeSettingsRollback(snapshot)

    fun saveContact(c: Contact) {
        val list = contacts.value.filterNot { it.id == c.id } + c
        contacts.value = list
        prefs.saveContacts(list)
    }

    fun deleteContact(id: String) {
        val list = contacts.value.filterNot { it.id == id }
        contacts.value = list
        prefs.saveContacts(list)
    }

    /**
     * Scans all currently loaded 3D meshes, sculpts, and scene objects for reversed normals,
     * inverted UV coordinates, and negative scaling issues.
     */
    fun scanLoaded3DMeshes(
        includePrimsAndAvatar: Boolean = true,
        isCancelled: () -> Boolean = { false },
    ): SceneMeshScanSummary {
        if (isCancelled()) throw CancellationException("Mesh asset scan cancelled")
        val propsByUuid = session.objectProperties.value
        val sceneObjects = session.scene.snapshot()
        val namesByLocalId = HashMap<Long, String>()
        for (obj in sceneObjects) {
            if (isCancelled()) throw CancellationException("Mesh asset scan cancelled")
            val name = obj.fullId?.let { propsByUuid[it]?.name }?.takeIf { it.isNotBlank() }
            if (name != null) {
                namesByLocalId[obj.localId] = name
            }
        }
        val constrained = deviceTier == DeviceTier.CONSTRAINED
        val summary = MeshAssetDiagnostics.scanSceneAndLoadedAssets(
            scene = session.scene,
            meshFetcher = meshes,
            sculptFetcher = sculpts,
            objectNames = namesByLocalId,
            includePrimsAndAvatar = includePrimsAndAvatar,
            sceneObjects = sceneObjects,
            maxPrimScans = if (constrained) MESH_SCAN_MAX_PRIMS_CONSTRAINED else Int.MAX_VALUE,
            maxReports = if (constrained) MESH_SCAN_MAX_REPORTS_CONSTRAINED else Int.MAX_VALUE,
            isCancelled = isCancelled,
        )
        bugReporter.recordBreadcrumb(
            "mesh_scan",
            "Scanned ${summary.totalAssetsScanned} 3D assets: ${summary.flaggedCount} flagged " +
                "(revNormals=${summary.reversedNormalsCount}, invUV=${summary.invertedUvsCount}, negScale=${summary.negativeScalingCount})",
        )
        return summary
    }

    data class CapturedWorldSceneBundle(
        val sceneReportMarkdown: String = "",
        val sceneReportJson: String = "",
        val sceneObjectCount: Int = 0,
        val sceneDrawnCount: Int = 0,
        val snapshot: CapturedSnapshot? = null,
    )

    /** Live hook registered by [WorldScreen] while mounted to capture the active Filament scene + SurfaceView snapshot. */
    @Volatile
    var activeWorldCaptureHook: (suspend (includeScene: Boolean, includeSnapshot: Boolean, resolveMissingNames: Boolean) -> CapturedWorldSceneBundle?)? = null

    /** Most recently captured live viewport snapshot from Phototools or 3D Diagnostics, reusable across tabs. */
    val lastCapturedSnapshot = MutableStateFlow<CapturedSnapshot?>(null)

    fun updateCachedViewportSnapshot(snapshot: CapturedSnapshot?) {
        if (snapshot != null) {
            lastCapturedSnapshot.value = snapshot
        }
    }

    fun hasActiveWorldViewport(): Boolean = appInForeground.value && activeWorldCaptureHook != null

    /**
     * Captures the full 3D scene report (every object/avatar/attachment/shader/filter in the active
     * region) and, if requested, the current 2D viewport snapshot for inclusion in a bug report.
     * Falls back gracefully to [session.scene] when called from `More -> Diagnostics` while logged in.
     */
    suspend fun captureFullSceneForBugReport(
        includeScene: Boolean = true,
        includeSnapshot: Boolean = true,
        resolveMissingNames: Boolean = true,
        snapshotOverride: CapturedSnapshot? = null,
    ): CapturedWorldSceneBundle = captureFullSceneForBugReportImpl(
        includeScene = includeScene,
        includeSnapshot = includeSnapshot,
        resolveMissingNames = resolveMissingNames,
        snapshotOverride = snapshotOverride,
    )

    /** Compute an on-demand snapshot of texture, mesh, material, and sculpt cache/HTTP/decode telemetry. */
    fun assetPipelineTelemetrySnapshot(): AssetPipelineTelemetry = assetPipelineTelemetrySnapshotImpl()

    /** Compute an immutable snapshot of nearby and self Avatar Rendering Cost (ARC) telemetry. */
    fun avatarComplexitySummarySnapshot(): AvatarComplexitySummary? = avatarComplexitySummarySnapshotImpl()

    /** Compute an on-demand snapshot of shared texture streamer queue depth and GPU staging counts. */
    fun textureStreamerTelemetrySnapshot(): TextureStreamerTelemetry = textureStreamerTelemetrySnapshotImpl()

    /** Compute an on-demand snapshot of UDP circuit bandwidth, loss, and EventQueue poll latency. */
    fun networkTelemetrySnapshot(): NetworkTelemetry? = session.networkTelemetrySnapshot()

    fun registerActiveRenderEngine(engine: WorldRenderEngine) = registerActiveRenderEngineImpl(engine)

    fun registerActiveRenderEngine(engine: RenderMemoryTrimmable) = registerActiveRenderEngineImpl(engine)

    /**
     * Proactively trims currently registered host renderers (such as a parked `WorldRenderer` or
     * paused `OfflineBuildStudioRenderer`) before an overlapping overlay engine constructs its own
     * native Filament `Engine`.
     *
     * Dispatches only to registered renderers via [activeRenderEngineRegistry]; does not destroy
     * parked host engines, clear on-disk [caches], or trim [exclude].
     */
    fun prepareForOverlayRenderEngine(
        deviceTier: DeviceTier = deviceTierState.value,
        profile: MemoryBudgetProfile = memoryBudgetProfile,
        exclude: RenderMemoryTrimmable? = null,
    ): Boolean = prepareForOverlayRenderEngineImpl(
        deviceTier = deviceTier,
        profile = profile,
        exclude = exclude,
    )

    fun unregisterActiveRenderEngine(engine: WorldRenderEngine) {
        activeRenderEngineRegistry.unregister(engine)
    }

    fun unregisterActiveRenderEngine(engine: RenderMemoryTrimmable) {
        activeRenderEngineRegistry.unregister(engine)
    }

    /** Returns the active 3D renderer's current camera eye position in region coordinates, or `null` if unavailable. */
    fun currentCameraEyePosition(): Vec3? = activeRenderEngineRegistry.currentCameraEyePosition()

    /** Returns the active mounted [WorldRenderEngine] if any, for live diagnostics capture. */
    fun currentActiveWorldRenderEngine(): WorldRenderEngine? = _activeWorldRenderEngine.value ?: activeRenderEngineRegistry.currentWorldRenderEngine()

    /**
     * Release evictable decoded asset buffers from JVM heap under Android memory pressure.
     * Raw assets remain persisted in [caches] so visible assets reload without re-downloading.
     */
    fun trimMemory(aggressive: Boolean) {
        trimMemory(if (aggressive) MemoryTrimTier.AGGRESSIVE else MemoryTrimTier.NORMAL)
    }

    /**
     * Release evictable CPU and GPU caches according to [tier] without clearing disk caches.
     */
    fun trimMemory(tier: MemoryTrimTier) = trimMemoryImpl(tier)

    // ---- Touch Joystick & Quick-Prefs ----------------------------------------------------------

    fun setMovementControlStyle(style: MovementControlStyle) = setMovementControlStyleImpl(style)

    fun setJoystickHorizontalMode(mode: JoystickHorizontalMode) = setJoystickHorizontalModeImpl(mode)

    fun setThumbstickPlacement(placement: ThumbstickPlacement) = setThumbstickPlacementImpl(placement)

    fun setDoubleTapLandAction(action: DoubleTapLandAction) = setDoubleTapLandActionImpl(action)

    fun onMultiHudStateMutated(immediate: Boolean) = onMultiHudStateMutatedImpl(immediate)

    fun setHudMacroStripVisible(visible: Boolean) = setHudMacroStripVisibleImpl(visible)

    fun addHudTapMacro(macro: HudTapMacro): Boolean = addHudTapMacroImpl(macro)

    fun renameHudTapMacro(macroId: String, newLabel: String): Boolean = renameHudTapMacroImpl(macroId, newLabel)

    fun reorderHudTapMacro(macroId: String, delta: Int): Boolean = reorderHudTapMacroImpl(macroId, delta)

    fun deleteHudTapMacro(macroId: String): Boolean = deleteHudTapMacroImpl(macroId)

    fun triggerHudTapMacroById(macroId: String): HudTapMacroExecutionResult = triggerHudTapMacroByIdImpl(macroId)

    fun triggerHudTapMacroByName(macroName: String): HudTapMacroExecutionResult = triggerHudTapMacroByNameImpl(macroName)

    fun triggerHudTapMacro(macro: HudTapMacro): HudTapMacroExecutionResult = triggerHudTapMacroImpl(macro)

    fun updateHudOverlayLayoutSettings(
        transform: (HudOverlayLayoutSettings) -> HudOverlayLayoutSettings,
    ) = updateHudOverlayLayoutSettingsImpl(transform)

    fun setGlobalHudScale(scale: Float) = updateHudOverlayLayoutSettings { it.copy(globalScale = scale) }

    fun setHudTopEssentialsScale(scale: Float) = updateHudOverlayLayoutSettings { it.copy(topEssentialsScale = scale) }

    fun setHudMovementPadScale(scale: Float) = updateHudOverlayLayoutSettings { it.copy(movementPadScale = scale) }

    fun setHudActionClusterScale(scale: Float) = updateHudOverlayLayoutSettings { it.copy(actionClusterScale = scale) }

    fun setHudChatBarScale(scale: Float) = updateHudOverlayLayoutSettings { it.copy(chatBarScale = scale) }

    fun setHudMinimapScale(scale: Float) = updateHudOverlayLayoutSettings { it.copy(minimapScale = scale) }

    fun setHudPerfOverlayScale(scale: Float) = updateHudOverlayLayoutSettings { it.copy(perfOverlayScale = scale) }

    fun setHudDesktopCameraHudScale(scale: Float) = updateHudOverlayLayoutSettings { it.copy(desktopCameraHudScale = scale) }

    fun setHudMacroStripScale(scale: Float) = updateHudOverlayLayoutSettings { it.copy(macroStripScale = scale) }

    fun setHudVoiceCaptionsScale(scale: Float) = updateHudOverlayLayoutSettings { it.copy(voiceCaptionsScale = scale) }

    fun setHudHopItineraryScale(scale: Float) = updateHudOverlayLayoutSettings { it.copy(hopItineraryScale = scale) }

    fun setHudSoundRadarScale(scale: Float) = updateHudOverlayLayoutSettings { it.copy(soundRadarScale = scale) }

    fun setHudHorizontalPadding(padding: Float) = updateHudOverlayLayoutSettings { it.copy(horizontalPadding = padding) }

    fun setHudTopPadding(padding: Float) = updateHudOverlayLayoutSettings { it.copy(topPadding = padding) }

    fun setHudBottomPadding(padding: Float) = updateHudOverlayLayoutSettings { it.copy(bottomPadding = padding) }

    fun applyHudPaddingPreset(preset: HudOverlayPaddingPreset) = updateHudOverlayLayoutSettings { it.withPreset(preset) }

    fun setHudOneHandedMode(mode: OneHandedHudMode) = updateHudOverlayLayoutSettings { it.withOneHandedMode(mode) }

    fun swapHudOneHandedSide() = updateHudOverlayLayoutSettings { it.withSwappedOneHandedHand() }

    fun setHud2dClusterPosition(
        clusterId: Hud2dClusterId,
        position: Hud2dClusterPosition,
        orientation: Hud2dLayoutOrientation = Hud2dLayoutOrientation.PORTRAIT,
    ) = updateHudOverlayLayoutSettings { it.withClusterPosition(clusterId, position, orientation) }

    fun clearHud2dClusterPosition(
        clusterId: Hud2dClusterId,
        orientation: Hud2dLayoutOrientation = Hud2dLayoutOrientation.PORTRAIT,
    ) = updateHudOverlayLayoutSettings { it.withoutClusterPosition(clusterId, orientation) }

    fun resetHud2dClusterPositions(
        orientation: Hud2dLayoutOrientation = Hud2dLayoutOrientation.PORTRAIT,
    ) = updateHudOverlayLayoutSettings { it.withClearedClusterPositions(orientation) }

    fun requestHud2dEditLayoutMode() = requestHud2dEditLayoutModeImpl()

    fun consumeHud2dEditLayoutRequest(requestId: Long) = consumeHud2dEditLayoutRequestImpl(requestId)

    fun resetHudOverlayLayoutSettings() = updateHudOverlayLayoutSettings { HudOverlayLayoutSettings.DEFAULT }

    fun updateNavigationLayoutSettings(
        transform: (NavigationLayoutSettings) -> NavigationLayoutSettings,
    ) = updateNavigationLayoutSettingsImpl(transform)

    fun applyNavigationLayoutPreset(preset: NavigationLayoutPreset) = updateNavigationLayoutSettings { it.withPreset(preset) }

    fun resetNavigationLayoutSettings() = updateNavigationLayoutSettings { NavigationLayoutSettings.DEFAULT }

    fun setHudTopEssentialsBarVisible(visible: Boolean) = setHudTopEssentialsBarVisibleImpl(visible)

    fun setHudMovementPadVisible(visible: Boolean) = setHudMovementPadVisibleImpl(visible)

    fun setHudActionClusterVisible(visible: Boolean) = setHudActionClusterVisibleImpl(visible)

    fun setHudBottomChatBarVisible(visible: Boolean) = setHudBottomChatBarVisibleImpl(visible)

    fun setHudInlineCamGfxOverlayVisible(visible: Boolean) = setHudInlineCamGfxOverlayVisibleImpl(visible)

    fun toggleHudInlineCamGfxOverlayVisible() = setHudInlineCamGfxOverlayVisible(!_hudClusterVisibility.value.showInlineCamGfxOverlay)

    fun setPerformanceOverlaysVisible(enabled: Boolean) = setPerformanceOverlaysVisibleImpl(enabled)

    fun showAllHudClusters() = showAllHudClustersImpl()

    fun setDesktopCameraHudVisible(visible: Boolean) = setDesktopCameraHudVisibleImpl(visible)

    fun toggleDesktopCameraHudVisible() = setDesktopCameraHudVisible(!_desktopCameraHudVisible.value)

    fun setShowHudInSnapshot(show: Boolean) {
        if (_showHudInSnapshot.value == show) return
        prefs.showHudInSnapshot = show
        _showHudInSnapshot.value = show
    }

    fun setShowUiInSnapshot(show: Boolean) {
        if (_showUiInSnapshot.value == show) return
        prefs.showUiInSnapshot = show
        _showUiInSnapshot.value = show
    }

    fun setHudHopItineraryVisible(visible: Boolean) = setHudHopItineraryVisibleImpl(visible)

    fun setSoundRadarVisible(visible: Boolean) = setSoundRadarVisibleImpl(visible)

    fun syncVoiceLiveCaptionsVisibility(enabled: Boolean) = syncVoiceLiveCaptionsVisibilityImpl(enabled)

    fun reloadHudClusterVisibilityFromPrefs() = reloadHudClusterVisibilityFromPrefsImpl()

    // ---- Presence (Online / Away / Busy & Auto-Response) ---------------------------------------
    fun setPresenceStatus(status: PresenceStatus) = setPresenceStatusImpl(status)

    fun setSyncAndroidDndToBusy(enabled: Boolean) = setSyncAndroidDndToBusyImpl(enabled)

    fun reloadVipFriendIds() = reloadVipFriendIdsImpl()

    fun setVipFriend(friendId: UUID, isVip: Boolean) = setVipFriendImpl(friendId, isVip)

    fun toggleVipFriend(friendId: UUID) = toggleVipFriendImpl(friendId)

    fun recordUserActivity() = recordUserActivityImpl()

    /** Re-reads presence auto-reply defaults from [prefs] after an in-app or system locale change. */
    fun refreshPresenceConfigForLocale(refreshContext: Context = app) = refreshPresenceConfigForLocaleImpl(refreshContext)

    fun setAutoResponseEnabled(enabled: Boolean) = setAutoResponseEnabledImpl(enabled)

    fun updateFriendTeleportPolicy(
        autoAcceptFriendTp: Boolean = prefs.autoAcceptFriendTp,
        busyExemptFriendsFromTpDecline: Boolean = prefs.busyExemptFriendsFromTpDecline,
    ) = updateFriendTeleportPolicyImpl(autoAcceptFriendTp, busyExemptFriendsFromTpDecline)

    fun updatePresenceSettings(
        awayMessage: String,
        busyMessage: String,
        busyAutoDeclineTp: Boolean,
        busyAutoDeclineInventory: Boolean = prefs.busyAutoDeclineInventory,
        autoAwayTimeoutSeconds: Int = prefs.autoAwayTimeoutSeconds,
        autoAwayOnBackground: Boolean = prefs.autoAwayOnBackground,
        autoResponseEnabled: Boolean = prefs.autoResponseEnabled,
        autoResponseMessage: String = prefs.autoResponseMessage,
        autoResponseNonFriendsEnabled: Boolean = prefs.autoResponseNonFriendsEnabled,
        autoResponseNonFriendsMessage: String = prefs.autoResponseNonFriendsMessage,
        autoResponseMutedEnabled: Boolean = prefs.autoResponseMutedEnabled,
        autoResponseMutedMessage: String = prefs.autoResponseMutedMessage,
        autoAcceptFriendTp: Boolean = prefs.autoAcceptFriendTp,
        busyExemptFriendsFromTpDecline: Boolean = prefs.busyExemptFriendsFromTpDecline,
        syncAndroidDndToBusy: Boolean = prefs.syncAndroidDndToBusy,
        vipFriendsSkipAutoReply: Boolean = prefs.vipFriendsSkipAutoReply,
    ) = updatePresenceSettingsImpl(awayMessage, busyMessage, busyAutoDeclineTp, busyAutoDeclineInventory, autoAwayTimeoutSeconds, autoAwayOnBackground, autoResponseEnabled, autoResponseMessage, autoResponseNonFriendsEnabled, autoResponseNonFriendsMessage, autoResponseMutedEnabled, autoResponseMutedMessage, autoAcceptFriendTp, busyExemptFriendsFromTpDecline, syncAndroidDndToBusy, vipFriendsSkipAutoReply)

    // ---- Per-Account Chat & IM Logs (Zero-Permission App-Private Storage) ----------------------
    fun activeGridAndResident(): Pair<String, String> = activeGridAndResidentImpl()

    fun activeAccountKey(): String = activeAccountKeyImpl()

    internal fun activePrimaryCompanionScope(): String = activePrimaryCompanionScopeImpl()

    internal fun activePrimaryCanonicalCompanionScope(): String = activePrimaryCanonicalCompanionScopeImpl()

    /** Load and apply the persisted custom Favorites order for the active avatar and grid. */
    fun syncFavoriteLandmarkOrderFromPrefs() = syncFavoriteLandmarkOrderFromPrefsImpl()

    /** Load and apply the persisted user-protected inventory folders for the active account. */
    fun syncUserProtectedFoldersFromPrefs() = syncUserProtectedFoldersFromPrefsImpl()

    /**
     * Protect or unprotect a personal custom inventory folder for the active account,
     * persisting immediately and updating [ViewerSession.inventory] in real time.
     * Returns `true` when [folderId] is protected after the update.
     */
    fun setFolderProtected(folderId: UUID, protected: Boolean): Boolean = setFolderProtectedImpl(folderId, protected)

    /** Persist and apply a custom ordered list of Favorite landmark item UUIDs. */
    fun saveFavoriteLandmarkOrder(orderedIds: List<UUID>) = saveFavoriteLandmarkOrderImpl(orderedIds)

    /**
     * Move a favorite landmark up (`delta < 0`) or down (`delta > 0`) in the active resident's
     * Favorites order, persisting immediately and updating [ViewerSession.favoriteLandmarks]
     * (and therefore `FavoritesBar`) in real time.
     */
    fun moveFavoriteLandmark(itemId: UUID, delta: Int): Boolean = moveFavoriteLandmarkImpl(itemId, delta)

    fun refreshOutfitLookbookState(syncAppSearch: Boolean = true) = refreshOutfitLookbookStateImpl(syncAppSearch)

    fun togglePinnedOutfit(folderId: UUID): Boolean = togglePinnedOutfitImpl(folderId)

    fun saveOutfitTags(
        folderId: UUID,
        tags: List<OutfitTag>,
        fallbackName: String? = null,
    ) = saveOutfitTagsImpl(folderId, tags, fallbackName)

    fun updateOutfitDominantColorsInMemory(
        folderId: UUID,
        colors: List<Int>,
    ) = updateOutfitDominantColorsInMemoryImpl(folderId, colors)

    fun recordOutfitWear(
        folderId: UUID,
        fallbackName: String? = null,
        wornAtMs: Long = System.currentTimeMillis(),
    ) = recordOutfitWearImpl(folderId, fallbackName, wornAtMs)

    fun saveOutfitThumbnail(
        folderId: UUID,
        bitmap: android.graphics.Bitmap,
        overriddenRemoteAssetId: UUID? = null,
    ): Boolean = saveOutfitThumbnailImpl(folderId, bitmap, overriddenRemoteAssetId)

    fun saveSyncedOutfitThumbnail(
        folderId: UUID,
        assetId: UUID,
        bitmap: android.graphics.Bitmap,
    ): Boolean = saveSyncedOutfitThumbnailImpl(folderId, assetId, bitmap)

    fun deleteOutfitThumbnail(folderId: UUID): Boolean = deleteOutfitThumbnailImpl(folderId)

    /**
     * Captures the local avatar's current shape parameters, Bakes on Mesh textures, and worn
     * non-HUD attachments from [session.scene] and persists them for [folderId] under the active
     * canonical account scope so the offline 3D dressing room can reconstruct this outfit later.
     */
    fun captureOutfitAppearanceSnapshot(
        folderId: UUID,
        accountScope: String? = null,
        canonicalGridKey: String? = null,
        expectedEpoch: OutfitLookbookStore.WriteEpoch? = null,
    ): Boolean = captureOutfitAppearanceSnapshotImpl(folderId, accountScope, canonicalGridKey, expectedEpoch)

    fun deleteOutfitLookbookEntry(folderId: UUID) = deleteOutfitLookbookEntryImpl(folderId)

    fun scheduleAppSearchLandmarksSync(
        accountScope: String = activeAccountKey(),
        gridKey: String = activeGridAndResident().first,
        residentName: String = activeGridAndResident().second,
    ) = appSearchSyncController.scheduleLandmarksSync(accountScope, gridKey, residentName)

    fun scheduleAppSearchOutfitsSync(accountScope: String = activeAccountKey()) = appSearchSyncController.scheduleOutfitsSync(accountScope)

    fun scheduleAppSearchFriendsSync(
        accountScope: String = activeAccountKey(),
        friends: List<app.linkpoint.core.model.Friend> = session.friends.value,
    ) = appSearchSyncController.scheduleFriendsSync(accountScope, friends)

    fun reloadContactSets() = reloadContactSetsImpl()

    fun setAvatarMarkColor(avatarId: UUID, color: MiniMapMarkColor) = setAvatarMarkColorImpl(avatarId, color)

    fun clearAvatarMarkColor(avatarId: UUID) = clearAvatarMarkColorImpl(avatarId)

    fun clearAllAvatarMarkColors() = clearAllAvatarMarkColorsImpl()

    fun reloadRecentPeople() = reloadRecentPeopleImpl()

    /** Clears all recently encountered residents from both session state and per-account storage. */
    fun clearRecentPeople() = clearRecentPeopleImpl()

    /** Shared cross-surface resolver for Contact Set colors, badges, aliases, and presence alert rules. */
    fun resolveContactSet(
        residentId: UUID?,
        isBlocked: Boolean = false,
    ): ResolvedContactSetInfo = resolveContactSetImpl(residentId, isBlocked)

    internal fun updateContactSetsState(transform: (ContactSetState) -> ContactSetState) = updateContactSetsStateImpl(transform)

    fun createContactSet(
        name: String,
        colorArgb: Long = ContactSets.DEFAULT_COLOR_ARGB,
        notifyPresence: Boolean = true,
        sortByOnline: Boolean = true,
        memberIds: Collection<UUID> = emptyList(),
    ) = createContactSetImpl(name, colorArgb, notifyPresence, sortByOnline, memberIds)

    fun updateContactSet(
        setId: String,
        name: String,
        colorArgb: Long,
        notifyPresence: Boolean,
        sortByOnline: Boolean,
    ) = updateContactSetImpl(setId, name, colorArgb, notifyPresence, sortByOnline)

    fun deleteContactSet(setId: String) = deleteContactSetImpl(setId)

    fun setContactSetMembership(
        setId: String,
        residentId: UUID,
        isMember: Boolean,
    ) = setContactSetMembershipImpl(setId, residentId, isMember)

    fun setContactSetMembers(
        setId: String,
        memberIds: Collection<UUID>,
    ) = setContactSetMembersImpl(setId, memberIds)

    fun setContactAlias(
        residentId: UUID,
        alias: String?,
    ) = setContactAliasImpl(residentId, alias)

    fun currentHostSlurl(): String = teleportRallyController.currentHostSlurl()

    fun offerBatchTeleport(
        recipientIds: Collection<UUID>,
        message: String = "Join me",
        onComplete: ((sentCount: Int) -> Unit)? = null,
    ) = teleportRallyController.offerBatchTeleport(recipientIds, message, onComplete)

    fun startTeleportRally(
        title: String,
        onlineTargets: List<Pair<UUID, String>>,
        offlineTargets: List<Pair<UUID, String>> = emptyList(),
        message: String = "Join me",
        sendOfflineSlurl: Boolean = false,
        onComplete: ((sentCount: Int) -> Unit)? = null,
    ) = startTeleportRallyImpl(title, onlineTargets, offlineTargets, message, sendOfflineSlurl, onComplete)

    fun resendTeleportRallyToPending(onComplete: ((sentCount: Int) -> Unit)? = null) = teleportRallyController.resendTeleportRallyToPending(onComplete)

    fun dismissTeleportRally() = teleportRallyController.dismissTeleportRally()

    /**
     * Captures a downscaled (`<= 256x320`) candidate outfit thumbnail bitmap from the live 3D
     * viewport hook if active, falling back to [lastCapturedSnapshot].
     */
    suspend fun captureOutfitCandidateBitmap(): android.graphics.Bitmap? = captureOutfitCandidateBitmapImpl()

    fun legacyActiveAccountKey(): String = legacyActiveAccountKeyImpl()

    fun activeAccountLabel(): String = activeAccountLabelImpl()

    fun setChatLogsEnabled(enabled: Boolean) = setChatLogsEnabledImpl(enabled)

    fun setServerDmHistorySyncEnabled(enabled: Boolean) = setServerDmHistorySyncEnabledImpl(enabled)

    // ---- On-Device ML Kit Chat Translation -----------------------------------------------------
    fun setChatTranslationTargetLanguage(languageCode: String) = setChatTranslationTargetLanguageImpl(languageCode)

    fun setChatTranslationTargetLanguageFollowApp() = setChatTranslationTargetLanguageFollowAppImpl()

    fun setChatTranslationLocalAuto(enabled: Boolean) = setChatTranslationLocalAutoImpl(enabled)

    fun setChatTranslationThreadAuto(
        threadId: String,
        enabled: Boolean,
    ) = setChatTranslationThreadAutoImpl(threadId, enabled)

    fun toggleChatTranslationThreadAuto(threadId: String) = toggleChatTranslationThreadAutoImpl(threadId)

    // ---- On-Device AI Catch-Up Digests & Smart Replies -----------------------------------------
    fun setChatAiDigestEnabled(enabled: Boolean) = setChatAiDigestEnabledImpl(enabled)

    fun setChatAiSmartReplyEnabled(enabled: Boolean) = setChatAiSmartReplyEnabledImpl(enabled)

    fun setChatAiSmartReplyAutoSend(autoSend: Boolean) = setChatAiSmartReplyAutoSendImpl(autoSend)

    fun setChatAiDigestUnreadThreshold(threshold: Int) = setChatAiDigestUnreadThresholdImpl(threshold)

    fun setChatAiWifiOnly(wifiOnly: Boolean) = setChatAiWifiOnlyImpl(wifiOnly)

    fun setChatAiThreadOptOut(threadKey: String, optedOut: Boolean) = setChatAiThreadOptOutImpl(threadKey, optedOut)

    fun toggleChatAiThreadOptOut(threadKey: String) = toggleChatAiThreadOptOutImpl(threadKey)

    fun clearAllChatAiThreadOptOuts() = clearAllChatAiThreadOptOutsImpl()

    /** Silence group chat alerts, notifications, and unread badges for [groupId] with [duration]. */
    fun silenceGroup(
        groupId: UUID,
        duration: GroupSilenceDuration,
        nowMs: Long = System.currentTimeMillis(),
    ) = silenceGroupImpl(groupId, duration, nowMs)

    /** Immediately restore foreground sounds, background notifications, and unread badges for [groupId]. */
    fun unmuteGroup(
        groupId: UUID,
        nowMs: Long = System.currentTimeMillis(),
    ) = unmuteGroupImpl(groupId, nowMs)

    fun clearUntilRelogGroupSnoozes() = clearUntilRelogGroupSnoozesImpl()

    fun reloadPersistedGroupChatSilence(
        gridScope: String,
        clearUntilRelog: Boolean,
        nowMs: Long = System.currentTimeMillis(),
    ) = reloadPersistedGroupChatSilenceImpl(gridScope, clearUntilRelog, nowMs)

    fun setChatTranslationWifiOnly(wifiOnly: Boolean) = setChatTranslationWifiOnlyImpl(wifiOnly)

    fun defaultChatLogDisplayWindow(): Int = defaultChatLogDisplayWindowImpl()

    fun captureChatLogAccountScope(): ChatLogAccountScope = captureChatLogAccountScopeImpl()

    suspend fun loadChatLogWindow(
        query: String = "",
        channelKey: String = ChatLogStore.CHANNEL_ALL,
        limit: Int = defaultChatLogDisplayWindow(),
        icOnly: Boolean = false,
        startTimestampMs: Long? = null,
        endTimestampMs: Long? = null,
        accountScope: ChatLogAccountScope = captureChatLogAccountScope(),
    ): ChatLogWindow = loadChatLogWindowImpl(query, channelKey, limit, icOnly, startTimestampMs, endTimestampMs, accountScope)

    suspend fun exportChatLogsToStream(
        output: java.io.OutputStream,
        query: String = "",
        channelKey: String = ChatLogStore.CHANNEL_ALL,
        channelLabel: String = "All Channels",
        icOnly: Boolean = false,
        startTimestampMs: Long? = null,
        endTimestampMs: Long? = null,
    ): Int = exportChatLogsToStreamImpl(output, query, channelKey, channelLabel, icOnly, startTimestampMs, endTimestampMs)

    suspend fun exportChatLogsToStream(output: java.io.OutputStream, request: ChatLogExportRequest): Int = exportChatLogsToStreamImpl(output, request)

    suspend fun clearChatLogs(accountScope: ChatLogAccountScope = captureChatLogAccountScope()) = clearChatLogsImpl(accountScope)

    fun updateLindenSpendGuardrails(config: LindenSpendGuardrailConfig) = updateLindenSpendGuardrailsImpl(config)

    suspend fun clearLindenLedger() = clearLindenLedgerImpl()

    // ---- Built-In Client-Side Animation Overrider (AO) -----------------------------------------
    fun setMouselookActive(active: Boolean) = setMouselookActiveImpl(active)

    fun setAoEnabled(enabled: Boolean) = setAoEnabledImpl(enabled)

    // ---- Built-in Client-Side Pose Stand -------------------------------------------------------

    /** Enable or disable the built-in client-side Pose Stand (requires zero parcel rez permissions). */
    fun setPoseStandEnabled(enabled: Boolean) = setPoseStandEnabledImpl(enabled)

    /** Toggle the built-in client-side Pose Stand on or off. */
    fun togglePoseStand() = togglePoseStandImpl()

    /** Select a neutral Pose Stand stance, switching live if the Pose Stand is active. */
    fun selectPoseStandStance(stance: PoseStandStance) = selectPoseStandStanceImpl(stance)

    /** Persist and update the Auto-Stand on Body Shape Studio open preference. */
    fun setPoseStandAutoStand(enabled: Boolean) = setPoseStandAutoStandImpl(enabled)

    /** Activate Pose Stand automatically when Body Shape Studio opens if Auto-Stand is enabled. */
    fun onBodyShapeStudioOpened() = onBodyShapeStudioOpenedImpl()

    /** Release an Auto-Stand Pose Stand when Body Shape Studio closes. */
    fun onBodyShapeStudioClosed() = onBodyShapeStudioClosedImpl()

    // ---- Avatar Health Recovery ----------------------------------------------------------------

    /**
     * Stop all active animations on the self avatar via `AgentAnimation`, pausing client-side AO
     * first so it does not immediately restart animations during recovery.
     */
    fun stopAvatarAnimationsForRecovery(): app.linkpoint.core.AvatarHealthActionResult = stopAvatarAnimationsForRecoveryImpl()

    /**
     * Stop all active animations, pause client-side AO, revoke runtime permissions from animating
     * and session-granted script objects, and release script-captured controls.
     */
    fun stopAnimationsAndRevokeForRecovery(): app.linkpoint.core.AvatarHealthActionResult = stopAnimationsAndRevokeForRecoveryImpl()

    /** Resync worn mesh and scripted attachments with the region. */
    fun refreshAttachmentsForRecovery(): app.linkpoint.core.AvatarHealthActionResult = session.refreshWornAttachments()

    /** Force a full Bakes on Mesh and classic wearable appearance rebake. */
    fun forceAppearanceUpdateForRecovery(): app.linkpoint.core.AvatarHealthActionResult = session.forceAvatarAppearanceUpdate()

    /** Run full one-tap avatar recovery: pause AO, stop & revoke, reset skeleton, refresh attachments, and rebake. */
    fun fullAvatarResetForRecovery(onResetSkeleton: () -> Unit): app.linkpoint.core.AvatarHealthActionResult = fullAvatarResetForRecoveryImpl(onResetSkeleton)

    // ---- Animation Explorer --------------------------------------------------------------------

    /**
     * Stop a single animation on the self avatar without pausing the client-side AO so unrelated
     * Bento/AO animations and worn attachments keep running.
     */
    fun stopSingleAnimationForExplorer(animationId: UUID): app.linkpoint.core.AvatarHealthActionResult = stopSingleAnimationForExplorerImpl(animationId)

    /**
     * Stop a single animation and revoke permissions only for its paired [sourceObjectId], without
     * pausing the client-side AO.
     */
    fun stopAndRevokeAnimationSourceForExplorer(
        animationId: UUID,
        sourceObjectId: UUID?,
    ): app.linkpoint.core.AvatarHealthActionResult = stopAndRevokeAnimationSourceForExplorerImpl(animationId, sourceObjectId)

    /**
     * Permanently blacklist an offending animation source object (or avatar) in [AssetBlacklistStore].
     */
    fun blacklistAnimationSource(
        sourceObjectId: UUID,
        sourceName: String,
        type: AssetBlacklistType = AssetBlacklistType.OBJECT,
    ): Boolean = derenderPermanent(sourceObjectId, sourceName, type)

    /**
     * Toggle a local-only animation preview on the self avatar using [SceneStore.setLocalPreviewAnimation].
     * Returns `true` if [animationId] is now actively previewing, or `false` if preview was cleared.
     */
    fun toggleLocalPreviewAnimation(animationId: UUID): Boolean = toggleLocalPreviewAnimationImpl(animationId)

    /** Clear any active local-only animation preview overlay on the self avatar. */
    fun clearLocalPreviewAnimationForSelf() = clearLocalPreviewAnimationForSelfImpl()

    fun selectAoSet(setId: String) = selectAoSetImpl(setId)

    fun createAoSet(name: String) = createAoSetImpl(name)

    fun renameAoSet(setId: String, newName: String) = renameAoSetImpl(setId, newName)

    fun deleteAoSet(setId: String) = deleteAoSetImpl(setId)

    fun updateAoSetOptions(
        setId: String,
        standCycleSeconds: Int? = null,
        randomizeStands: Boolean? = null,
        sitOverrideMode: AoSitOverrideMode? = null,
        yieldToHudAo: Boolean? = null,
        mouselookStandDisable: Boolean? = null,
    ) = updateAoSetOptionsImpl(setId, standCycleSeconds, randomizeStands, sitOverrideMode, yieldToHudAo, mouselookStandDisable)

    fun updateAoSlotConfig(
        setId: String,
        slot: AoSlot,
        cycleEnabled: Boolean? = null,
        randomize: Boolean? = null,
        cycleSeconds: Int? = null,
    ) = updateAoSlotConfigImpl(setId, slot, cycleEnabled, randomize, cycleSeconds)

    fun addAnimationToAo(slot: AoSlot, item: InventoryItem) = addAnimationToAoImpl(slot, item)

    fun removeAnimationFromAo(slot: AoSlot, assetId: UUID) = removeAnimationFromAoImpl(slot, assetId)

    fun moveAoAnimation(slot: AoSlot, fromIndex: Int, toIndex: Int) = moveAoAnimationImpl(slot, fromIndex, toIndex)

    fun stepAoSlotNow(direction: AoStepDirection) = stepAoSlotNowImpl(direction)

    fun selectAoSlotAnimation(slot: AoSlot, assetId: UUID) = selectAoSlotAnimationImpl(slot, assetId)

    fun selectedAoIndexForSlot(slot: AoSlot): Int = selectedAoIndexForSlotImpl(slot)

    // ---- DJ Booth & Club Host Performance Deck -------------------------------------------------

    fun performanceDeckNotificationState(): LiveSetNotificationState? = performanceDeckController.currentNotificationState()

    fun startPerformanceSet() = performanceDeckController.startSet()

    fun togglePerformanceSetActive() = performanceDeckController.toggleSetActive()

    fun resetPerformanceTipJar() = performanceDeckController.resetTipJar()

    fun setPerformanceAutoAnnounce(enabled: Boolean) = performanceDeckController.setAutoAnnounceEnabled(enabled)

    fun setPerformanceAnnounceChannel(channel: Int) = performanceDeckController.setAnnounceChannel(channel)

    fun setPerformanceCooldownSeconds(seconds: Int) = performanceDeckController.setCooldownSeconds(seconds)

    fun setPerformanceTrackTemplate(template: String) = performanceDeckController.setTrackTemplate(template)

    fun setPerformanceThankYouTemplate(template: String) = performanceDeckController.setThankYouTemplate(template)

    fun setPerformanceNotificationSummary(enabled: Boolean) = performanceDeckController.setShowNotificationSummary(enabled)

    fun updatePerformanceCueMacro(cueId: String, label: String, message: String) = performanceDeckController.updateCueMacro(cueId, label, message)

    fun announceCurrentTrackNow(): Boolean = performanceDeckController.announceCurrentTrackNow()

    fun thankPerformanceSupporter(noticeId: Long): Boolean = performanceDeckController.thankSupporter(noticeId)

    fun triggerPerformanceCueMacro(cueId: String): Boolean = performanceDeckController.triggerCueMacro(cueId)

    fun selectPerformanceBookmark(bookmarkId: String?) = performanceDeckController.selectBookmark(bookmarkId)

    fun playPerformanceBookmarkLocally(bookmark: StreamBookmark): Boolean = performanceDeckController.playBookmarkLocally(bookmark)

    fun pushPerformanceBookmarkToParcel(bookmark: StreamBookmark): Boolean = performanceDeckController.pushBookmarkToParcel(bookmark)

    @androidx.annotation.VisibleForTesting
    fun recordPerformancePaymentNoticesForTesting(notices: List<PaymentNotice>) = performanceDeckController.onSessionPaymentNoticesChanged(activeAccountKey(), notices)

    /**
     * Fetches a ZHAO-II / Firestorm AO configuration notecard from inventory, loads its parent
     * folder if unloaded, resolves referenced animation names against sibling folder items first
     * and loaded inventory animations second, and creates a new [AoSet] (or populates
     * [targetSetId] when provided).
     */
    suspend fun importZhaoAoNotecard(
        notecard: InventoryItem,
        targetSetId: String? = null,
    ): ZhaoAoImportResult = importZhaoAoNotecardImpl(notecard, targetSetId)

    // ---- Multi-Account Alt Switcher ------------------------------------------------------------
    @Volatile
    var lastAccountCleanupJob: Job? = null

    /**
     * Save or update a resident account profile before connecting.
     *
     * Validates a non-blank [residentName], preserves any existing `lastLoginMs` timestamp when
     * updating an already saved profile (or uses `0L` for a brand-new profile), and persists only
     * non-secret profile metadata via [Prefs.upsertSavedAccount]. Passwords and MFA hashes stay
     * strictly inside Keystore-backed [SecretStore].
     */
    fun saveAccountProfile(
        grid: Grid,
        residentName: String,
        startLocation: String = "last",
    ): SavedAccountProfile? = saveAccountProfileImpl(grid, residentName, startLocation)

    fun removeSavedAccount(profile: SavedAccountProfile, alsoClearPassword: Boolean = true) = removeSavedAccountImpl(profile, alsoClearPassword)

    fun clearConnectedOutboxUiState() = clearConnectedOutboxUiStateImpl()

    fun loadPendingOutboxOnConnect(accountScope: String) = loadPendingOutboxOnConnectImpl(accountScope)

    fun openOutboxReviewSheet() = openOutboxReviewSheetImpl()

    fun dismissOutboxReviewBanner() = dismissOutboxReviewBannerImpl()

    fun dismissOutboxReviewSheet() = dismissOutboxReviewSheetImpl()

    fun discardPendingOutboxItem(itemId: String) = discardPendingOutboxItemImpl(itemId)

    fun updatePendingOutboxImReply(itemId: String, newBody: String): OfflineOutboxResult<OfflineOutboxItem> = updatePendingOutboxImReplyImpl(itemId, newBody)

    fun updatePendingOutboxNotecard(
        itemId: String,
        title: String,
        description: String,
        bodyText: String,
    ): OfflineOutboxResult<OfflineOutboxItem> = updatePendingOutboxNotecardImpl(itemId, title, description, bodyText)

    fun updatePendingOutboxOutfitMode(itemId: String, replace: Boolean): OfflineOutboxResult<OfflineOutboxItem> = updatePendingOutboxOutfitModeImpl(itemId, replace)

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
    ): OfflineOutboxResult<OfflineOutboxItem> = queueOfflineStudioBuildSyncImpl(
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
    ): OfflineOutboxResult<OfflineOutboxItem> = queueOfflineStudioBuildSyncImpl(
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

    fun updatePendingOutboxStudioBuild(
        itemId: String,
        uploadBundledAssets: Boolean,
        approvedUploadFeeLinden: Int?,
        conflictResolution: StudioBuildConflictResolution,
        targetRegionName: String? = null,
        updateTargetRegion: Boolean = false,
    ): OfflineOutboxResult<OfflineOutboxItem> = updatePendingOutboxStudioBuildImpl(itemId, uploadBundledAssets, approvedUploadFeeLinden, conflictResolution, targetRegionName, updateTargetRegion)

    fun syncApprovedOutboxItems(
        approvedIds: Set<String>,
        onComplete: ((OfflineOutboxSyncReport) -> Unit)? = null,
    ) = syncApprovedOutboxItemsImpl(approvedIds, onComplete)

    /** Opens the Alt Monitor bottom sheet and selects [accountScope] (or the first active companion). */
    fun openAltMonitorSheet(accountScope: String? = null) = openAltMonitorSheetImpl(accountScope)

    /** Closes the Alt Monitor bottom sheet. */
    fun closeAltMonitorSheet() = closeAltMonitorSheetImpl()

    /** Selects a companion alt tab inside the Alt Monitor bottom sheet and clears its unread badge. */
    fun selectCompanionAlt(accountScope: String) = selectCompanionAltImpl(accountScope)

    /**
     * Starts a headless companion alt session for [profile] without disconnecting the active 3D
     * primary [session]. Callers must run [BiometricGatePolicy] before invoking this method when
     * biometric saved-account unlock is enabled.
     */
    fun startCompanionAccount(profile: SavedAccountProfile): CompanionStartResult = startCompanionAccountImpl(profile)

    /**
     * Reconnects a disconnected headless companion alt session for [profile] in place while
     * preserving its inbox history. Callers must run [BiometricGatePolicy] before invoking this
     * method when biometric saved-account unlock is enabled.
     */
    fun reconnectCompanionAccount(profile: SavedAccountProfile): CompanionStartResult = reconnectCompanionAccountImpl(profile)

    /** Cleanly disconnects a headless companion alt without affecting the primary 3D session. */
    fun disconnectCompanionAccount(accountScope: String) = disconnectCompanionAccountImpl(accountScope)

    /**
     * Promotes a monitored companion alt to the active 3D primary session by cleanly disconnecting
     * its headless companion session first and then running [switchToSavedAccount].
     */
    fun promoteCompanionToPrimary(profile: SavedAccountProfile) = promoteCompanionToPrimaryImpl(profile)

    /** Selects an IM reply recipient for the specified companion alt. */
    fun selectCompanionReplyTarget(
        accountScope: String,
        peerId: UUID,
        peerName: String,
    ) = selectCompanionReplyTargetImpl(accountScope, peerId, peerName)

    /** Sends an inline IM over the companion alt's [ViewerSession] (never the primary session). */
    fun sendCompanionInstantMessage(
        accountScope: String,
        peerId: UUID,
        text: String,
        peerName: String? = null,
    ): Boolean = sendCompanionInstantMessageImpl(accountScope, peerId, text, peerName)

    /** Accepts a pending inventory offer on the specified companion alt's [ViewerSession]. */
    fun acceptCompanionInventoryOffer(
        accountScope: String,
        offerId: UUID,
    ): Boolean = companionSessionManager.acceptInventoryOffer(accountScope, offerId)

    /** Declines a pending inventory offer on the specified companion alt's [ViewerSession]. */
    fun declineCompanionInventoryOffer(
        accountScope: String,
        offerId: UUID,
    ): Boolean = companionSessionManager.declineInventoryOffer(accountScope, offerId)

    /**
     * Switch cleanly to a saved alt profile. If currently logged in, logs out first; if a saved
     * Keystore password exists and grid ToS is already accepted, signs right in automatically,
     * otherwise lands on LoginScreen pre-filled for that alt.
     */
    fun switchToSavedAccount(profile: SavedAccountProfile) = switchToSavedAccountImpl(profile)

    // ---- Shopping Tools: Guided Boxed-Object Quick Unpacker ----
    fun dismissUnpackProgress() = dismissUnpackProgressImpl()

    /** Manual safe recovery invoked when the resident taps Take Box on the unconfirmed banner. */
    fun takeUnpackedBox(expected: UnpackProgressState.Unconfirmed) = takeUnpackedBoxImpl(expected)

    /** Manual cleanup invoked only when the resident explicitly confirms box deletion. */
    fun deleteUnpackedBox(expected: UnpackProgressState.Unconfirmed) = deleteUnpackedBoxImpl(expected)

    /**
     * Unpacks a boxed Inventory object (`assetType == 6`) via [BoxUnpackCoordinator].
     * Never calls `deleteObject`.
     */
    fun unpackBoxItem(
        item: InventoryItem,
        alsoTryOn: Boolean = false,
    ) = unpackBoxItemImpl(item, alsoTryOn)

    /**
     * Non-destructive in-world unpack helper for already-rezzed boxes (`WorldActionSheet` and
     * `BuildStudioSheet`) via [BoxUnpackCoordinator].
     */
    fun unpackRezzedObject(
        obj: SimObject,
        displayName: String? = null,
        alsoWear: Boolean = false,
        tryOn: Boolean = false,
    ) = unpackRezzedObjectImpl(obj, displayName, alsoWear, tryOn)

    /**
     * Start or chain an in-memory Try-On Sandbox session for [folderId] without creating any
     * temporary inventory folders or links.
     */
    suspend fun tryOnOutfitFolderResult(
        folderId: UUID,
        demoName: String,
        replace: Boolean = false,
    ): OutfitActionResult = tryOnOutfitFolderResultImpl(folderId, demoName, replace)

    /** Refresh the active try-on diff against the latest appearance and ARC state. */
    fun refreshTryOnDiff() = refreshTryOnDiffImpl()

    /** Keep the currently worn demo items and clear the in-memory try-on baseline. */
    fun keepTryOnSession() = keepTryOnSessionImpl()

    /** Keep the currently worn demo items and open the wardrobe filing handoff for tried folders. */
    fun keepAndFileTryOnSession() = keepAndFileTryOnSessionImpl()

    /** Surface a reversible completion notice after filing or trashing try-on folders. */
    fun reportTryOnHandoffResult(
        demoName: String,
        folderIds: List<UUID>,
        summary: UiText,
        undoCommand: InventoryUndoCommand?,
        errorMessage: UiText? = null,
    ) = reportTryOnHandoffResultImpl(demoName, folderIds, summary, undoCommand, errorMessage)

    /** Keep the active try-on handoff open and surface an error notice. */
    fun reportTryOnHandoffError(errorMessage: UiText) = reportTryOnHandoffErrorImpl(errorMessage)

    /** Dismiss any post-session filing or trash-demo handoff prompt. */
    fun dismissTryOnHandoff() = dismissTryOnHandoffImpl()

    /** Revert the avatar back to the original pre-try-on baseline snapshot (RLVa-gated per slot). */
    suspend fun revertTryOnSession(): app.linkpoint.core.TryOnRevertResult = tryOnSandboxController.revert()

    /** Toggle a single attachment diff entry (remove added or restore displaced item). */
    suspend fun toggleTryOnAttachmentDiff(
        entry: app.linkpoint.core.TryOnAttachmentDiffEntry,
    ): OutfitActionResult = tryOnSandboxController.toggleAttachmentDiff(entry)

    /** Toggle a single wearable/alpha diff entry (remove added or restore displaced item). */
    suspend fun toggleTryOnWearableDiff(
        entry: app.linkpoint.core.TryOnWearableDiffEntry,
    ): OutfitActionResult = tryOnSandboxController.toggleWearableDiff(entry)

    /** Dismiss any transient notice banner on the active try-on session. */
    fun dismissTryOnNotice() = dismissTryOnNoticeImpl()

    /** Copy a single item from an in-world object's task inventory into the resident's Inventory. */
    suspend fun copyTaskItemToInventory(
        obj: SimObject,
        item: TaskInventoryItem,
    ): TaskItemCopyResult = copyTaskItemToInventoryImpl(obj, item)
}
