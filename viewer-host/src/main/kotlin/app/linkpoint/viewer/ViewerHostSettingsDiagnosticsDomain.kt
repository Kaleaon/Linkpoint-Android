package app.linkpoint.viewer

import android.content.Context
import android.content.Intent
import androidx.annotation.StringRes
import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.chat.EmojiDictionary
import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.mcp.AutomationRule
import app.linkpoint.core.mcp.BuiltInRoutines
import app.linkpoint.core.mcp.DefaultAutomationRules
import app.linkpoint.core.mcp.McpAccessScope
import app.linkpoint.core.mcp.McpApprovalChoice
import app.linkpoint.core.mcp.McpExecutionResult
import app.linkpoint.core.mcp.McpKillSwitchSource
import app.linkpoint.core.mcp.McpPolicyController
import app.linkpoint.core.mcp.McpToolPermission
import app.linkpoint.core.mcp.OutboundBridgeConfig
import app.linkpoint.core.mcp.OutboundDeliveryResult
import app.linkpoint.core.mcp.OutboundPackageTarget
import app.linkpoint.core.mcp.OutboundWebhookEndpoint
import app.linkpoint.core.mcp.QuickRoutine
import app.linkpoint.core.mcp.QuickRoutineRunner
import app.linkpoint.core.model.LoadUrlValidationResult
import app.linkpoint.core.model.LoadUrlValidator
import app.linkpoint.core.model.NotificationCategory
import app.linkpoint.core.model.NotificationKind
import app.linkpoint.core.model.NotificationRecord
import app.linkpoint.core.model.NotificationStatus
import app.linkpoint.core.net.Messages
import app.linkpoint.core.scene.AssetBlacklistStore
import app.linkpoint.core.scene.AvatarRenderOverride
import app.linkpoint.core.scene.BeaconCategory
import app.linkpoint.core.scene.CinematicLookComparisonState
import app.linkpoint.core.scene.MiniMapMarkColor
import app.linkpoint.core.scene.SculptFetcher
import app.linkpoint.core.scene.WorldBeacon
import app.linkpoint.core.tools.LovenseApiResult
import app.linkpoint.core.tools.LovenseConfig
import app.linkpoint.core.tools.LovenseStatusSnapshot
import app.linkpoint.core.tools.PairingPayload
import app.linkpoint.viewer.appfunctions.AppFunctionsSyncController
import app.linkpoint.viewer.appfunctions.AppFunctionsSyncSnapshot
import app.linkpoint.viewer.appfunctions.OutboundEventBridge
import app.linkpoint.viewer.appfunctions.PlatformAppFunctionStateBackend
import app.linkpoint.viewer.audio.HeadTrackingStatus
import app.linkpoint.viewer.data.*
import app.linkpoint.viewer.data.ParcelVenueProfile
import app.linkpoint.viewer.data.ParcelVenueProfileStore
import app.linkpoint.viewer.diagnostics.AutoBugReporter
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.input.InputConfig
import app.linkpoint.viewer.input.WorldInputController
import app.linkpoint.viewer.land.LandWatchdogController
import app.linkpoint.viewer.layout.LayoutPackStateController
import app.linkpoint.viewer.locale.AppLocaleController
import app.linkpoint.viewer.ui.SoftKeyHost
import app.linkpoint.viewer.update.UpdateController
import app.linkpoint.viewer.update.UpdateNotifications
import app.linkpoint.viewer.voice.HardwarePttKeyRouter
import app.linkpoint.viewer.wear.WearPresencePublisher
import app.linkpoint.viewer.world.ExternalPresentationPolicy
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import java.util.UUID

interface ViewerHostSettingsDiagnosticsDomain {
    val carModeMonitor: CarModeMonitor
    val updates: UpdateController
    fun localizedHostString(resId: Int, vararg args: Any): String
    val autoBackupSettingsEnabled: MutableStateFlow<Boolean>
    fun setAutoBackupSettingsEnabled(enabled: Boolean)
    val autoBackupResidentStoresEnabled: MutableStateFlow<Boolean>
    fun setAutoBackupResidentStoresEnabled(enabled: Boolean)
    var activeColladaStagedExportPath: String?
    val showFavoritesBar: MutableStateFlow<Boolean>
    fun setShowFavoritesBar(enabled: Boolean)
    val showFavoritesBarOnChat: MutableStateFlow<Boolean>
    fun setShowFavoritesBarOnChat(enabled: Boolean)
    val sculpts: SculptFetcher
    val headTrackingStatus: StateFlow<HeadTrackingStatus>
    val hardwarePttKeyRouter: HardwarePttKeyRouter
    fun openWebLinkCaution(record: app.linkpoint.core.model.NotificationRecord)
    fun openWebLinkCaution(url: String, senderName: String? = null, body: String = "")
    fun dismissWebLinkCaution(markRead: Boolean = true)
    val doubleTapLandAction: MutableStateFlow<app.linkpoint.viewer.data.DoubleTapLandAction>
    val alwaysFlyAfterTeleport: MutableStateFlow<Boolean>
    val worldMapDoubleTapTeleport: MutableStateFlow<Boolean>
    val landWatchdog: LandWatchdogController
    val avatarMarkColors: MutableStateFlow<Map<UUID, MiniMapMarkColor>>
    val glowOn: MutableStateFlow<Boolean>
    val lovenseConfig: MutableStateFlow<LovenseConfig>
    val lovenseStatus: StateFlow<LovenseStatusSnapshot>
    val avatarPhysicsDetail: MutableStateFlow<Float>
    val avatarOverrideRecords: MutableStateFlow<Map<UUID, AvatarOverrideRecord>>
    val avatarOverrides: MutableStateFlow<Map<UUID, AvatarRenderOverride>>
    val recentEmojiShortcodes: MutableStateFlow<List<String>>
    val appUpdatesChannelRevision: MutableStateFlow<Int>
    fun syncAppUpdatesChannelRevision(revision: Int)
    val isIncomingCallRinging: StateFlow<Boolean>
    fun setTheaterModeEnabled(
        enabled: Boolean,
        displayId: Int? = null,
    )
    fun toggleTheaterMode()
    fun onActivityStarted()
    fun onActivityStopped()
    val openSettingsRequested: MutableStateFlow<Boolean>
    val openSettingsTargetKey: MutableStateFlow<String?>
    val developerModeEnabled: MutableStateFlow<Boolean>
    val keypadModeOverride: MutableStateFlow<KeypadModeOverride>
    val softKeyHost: SoftKeyHost
    val performanceMonitorEnabled: MutableStateFlow<Boolean>
    val showLagMeter: MutableStateFlow<Boolean>
    val activeBeacon: MutableStateFlow<WorldBeacon?>
    val gamepadRumbleEnabled: MutableStateFlow<Boolean>
    val beatClock: StateFlow<app.linkpoint.viewer.audio.BeatClockSnapshot>
    val largeTypeEnabled: MutableStateFlow<Boolean>
    val colorVisionModeKey: MutableStateFlow<String>
    val dyslexiaReadingModeEnabled: MutableStateFlow<Boolean>
    val pendingInboundUpload: MutableStateFlow<PendingInboundUpload?>
    val pendingInboundTextShare: MutableStateFlow<PendingInboundTextShare?>
    val pendingRoutineTrigger: MutableStateFlow<PendingRoutineTrigger?>
    val experienceInspectorState: MutableStateFlow<UriExperienceInspectorState?>
    val cinematicLook: MutableStateFlow<app.linkpoint.core.scene.CinematicLookSettings>
    val cinematicLookComparison: MutableStateFlow<CinematicLookComparisonState>
    val pendingSkeletonReset: MutableStateFlow<Long?>
    val recentCommandPaletteIds: StateFlow<List<String>>
    val customRoutinesState: MutableStateFlow<List<QuickRoutine>>
    val customRoutines: StateFlow<List<QuickRoutine>>
    val allRoutinesState: MutableStateFlow<List<QuickRoutine>>
    val allRoutines: StateFlow<List<QuickRoutine>>
    val automationRulesState: MutableStateFlow<List<AutomationRule>>
    val automationRules: StateFlow<List<AutomationRule>>
    val automationBannerStateFlow: MutableStateFlow<AutomationBannerState?>
    val automationBannerState: StateFlow<AutomationBannerState?>
    val parcelVenueProfileStore: app.linkpoint.viewer.data.ParcelVenueProfileStore
    val parcelVenueProfileController: ParcelVenueProfileController
    val parcelVenueProfileState: StateFlow<ParcelVenueUiState>
    fun saveCurrentParcelVenueProfile(autoRevertOnExit: Boolean? = null): app.linkpoint.viewer.data.ParcelVenueProfile?
    fun setCurrentParcelVenueProfilePaused(paused: Boolean)
    fun setCurrentParcelVenueAutoRevert(autoRevertOnExit: Boolean)
    fun deleteCurrentParcelVenueProfile()
    val mcpStatus: StateFlow<McpRuntimeStatus>
    val mcpRelayState: StateFlow<McpRelayConnectionState>
    val mcpPermissions: StateFlow<Map<String, McpToolPermission>>
    val mcpAuditLog: StateFlow<List<app.linkpoint.core.mcp.McpAuditEntry>>
    val mcpKillSwitchEngaged: StateFlow<Boolean>
    val mcpAppFunctionsEnabled: MutableStateFlow<Boolean>
    val externalRoutineIntentEnabled: MutableStateFlow<Boolean>
    val outboundEventBridgeEnabled: MutableStateFlow<Boolean>
    val outboundBroadcastPackages: MutableStateFlow<List<OutboundPackageTarget>>
    val outboundWebhookEndpoints: MutableStateFlow<List<OutboundWebhookEndpoint>>
    val outboundBroadcastHmacSecret: MutableStateFlow<String>
    val outboundEventBridge: OutboundEventBridge
    val outboundRecentDeliveries: StateFlow<List<OutboundDeliveryResult>>
    val appFunctionsSync: AppFunctionsSyncController
    val appFunctionsSyncState: StateFlow<AppFunctionsSyncSnapshot>
    val mcpAccessScope: MutableStateFlow<McpAccessScope>
    val mcpLanEnabled: MutableStateFlow<Boolean>
    val mcpPublicEndpointUrl: MutableStateFlow<String>
    val mcpRelayUrl: MutableStateFlow<String>
    val mcpPort: MutableStateFlow<Int>
    fun updateDefaultCreationPermissions(
        transform: (app.linkpoint.core.model.DefaultCreationPermissions) -> app.linkpoint.core.model.DefaultCreationPermissions,
    )
    val activeMoreSubscreen: MutableStateFlow<String?>
    val pendingMorePush: MutableStateFlow<Long?>
    val activeStartupOverlay: MutableStateFlow<String>
    fun close()
    fun recenterHeadTracking()
    fun reloadAutomationPrefs(
        gridScope: String,
        cancelPendingTriggers: Boolean = false,
    )
    val uriRouter: ViewerUriRouter
    fun handleNdefIntent(intent: Intent): Boolean
    fun handleScannedPairingPayload(payload: PairingPayload): Boolean
    fun cleanupStagedPendingUpload(upload: PendingInboundUpload?)
    fun handleInboundSharedText(
        text: String,
        subject: String? = null,
        sourceAppLabel: String? = null,
    )
    fun handleDirectShareText(
        target: DirectShareTarget,
        text: String,
        subject: String? = null,
        sourceAppLabel: String? = null,
    )
    fun consumePendingInboundUpload(): PendingInboundUpload?
    fun handleViewerUri(rawUri: String, sourceLabel: String? = null): Boolean
    fun <T, S> launchUriInspectorLoad(
        priorJob: Job?,
        stateFlow: MutableStateFlow<S?>,
        loadingState: S,
        @StringRes fallbackErrorResId: Int,
        logTag: String,
        load: suspend () -> T?,
        onLoaded: (T) -> S,
        onError: (String) -> S,
    ): Job
    fun openExperienceInspector(experienceId: UUID)
    fun dismissExperienceInspector()
    fun confirmPendingRoutineTrigger()
    fun setPalette(key: String)
    fun setCrtEffectsEnabled(enabled: Boolean)
    fun setGlassEffectsEnabled(enabled: Boolean)
    fun setLargeTypeEnabled(enabled: Boolean)
    fun setColorVisionModeKey(key: String)
    fun setDyslexiaReadingModeEnabled(enabled: Boolean)
    fun setGlowOn(on: Boolean)
    fun onScreenRecordingStateChanged(
        sourceToken: Any,
        recordingVisible: Boolean,
    )
    fun onScreenRecordingStateChanged(recordingVisible: Boolean)
    fun setLovenseEnabled(on: Boolean)
    fun updateLovenseEndpoint(
        host: String,
        httpPort: Int,
        httpsPort: Int,
        useHttps: Boolean,
    )
    suspend fun discoverLovenseToys(): LovenseApiResult
    suspend fun sendLovenseTestPulse(): LovenseApiResult
    fun resumeLovense()
    fun approveLovensePrompt(
        objectId: UUID,
        approveOwnerForSession: Boolean = false,
        trustOwnerPermanently: Boolean = false,
    )
    fun denyLovensePrompt(objectId: UUID)
    fun addLovenseTrustedOwner(ownerId: UUID): Boolean
    fun revokeLovenseOwner(ownerId: UUID)
    fun setAvatarPhysicsDetail(detail: Float)
    fun setAvatarOverride(
        avatarId: UUID,
        override: AvatarRenderOverride,
        displayName: String? = null,
    )
    fun clearAvatarOverrides()
    fun recordRecentEmoji(shortcode: String)
    fun requestAvatarSkeletonReset()
    fun consumeAvatarSkeletonReset(requestId: Long)
    fun setMcpServerEnabled(enabled: Boolean)
    fun setAppFunctionsEnabled(enabled: Boolean)
    fun setExternalRoutineIntentEnabled(enabled: Boolean)
    fun setOutboundEventBridgeEnabled(enabled: Boolean)
    fun addOrUpdateOutboundPackage(target: OutboundPackageTarget)
    fun removeOutboundPackage(packageName: String)
    fun saveOutboundWebhookEndpoint(endpoint: OutboundWebhookEndpoint, secret: String? = null)
    fun removeOutboundWebhookEndpoint(endpointId: String)
    fun rotateOutboundBroadcastHmacSecret()
    fun clearOutboundRecentDeliveries()
    suspend fun sendTestOutboundBroadcast(
        packageName: String,
        eventName: String,
        includeContext: Boolean = true,
        signWithHmac: Boolean = true,
    ): OutboundDeliveryResult
    suspend fun sendTestOutboundWebhook(
        endpointId: String,
        eventName: String,
        includeContext: Boolean = true,
        signWithHmac: Boolean = true,
    ): OutboundDeliveryResult
    fun syncAppFunctions(forcePushAll: Boolean = false)
    fun setMcpAccessScope(scopeMode: McpAccessScope)
    fun setMcpPublicEndpointUrl(url: String)
    fun setMcpRelayUrl(url: String)
    fun setMcpPort(port: Int)
    fun setMcpToolPermission(toolName: String, perm: McpToolPermission)
    fun resolveMcpApproval(requestId: String, choice: McpApprovalChoice)
    fun extendMcpApproval(requestId: String)
    fun triggerMcpKillSwitch(source: McpKillSwitchSource = McpKillSwitchSource.WORLD_HUD)
    suspend fun executeLocalMcpTool(
        toolName: String,
        arguments: JsonObject = buildJsonObject {},
        clientName: String = QuickRoutineRunner.DEFAULT_CLIENT_NAME,
    ): McpExecutionResult
    suspend fun executeCommandPaletteTool(
        toolName: String,
        arguments: JsonObject = buildJsonObject {},
    ): McpExecutionResult
    fun recordRecentCommandPaletteId(commandId: String)
    fun saveCustomRoutine(routine: QuickRoutine)
    fun deleteCustomRoutine(routineId: String)
    fun saveAutomationRule(rule: app.linkpoint.core.mcp.AutomationRule)
    fun setAutomationRuleEnabled(ruleId: String, enabled: Boolean)
    fun deleteAutomationRule(ruleId: String)
    fun simulateQuickRoutine(
        routine: QuickRoutine,
        userInitiated: Boolean = true,
    ): app.linkpoint.core.mcp.RoutineSimulationReport
    fun simulateAutomationRule(
        rule: app.linkpoint.core.mcp.AutomationRule,
        previousContext: app.linkpoint.core.mcp.AutomationContextSnapshot,
        sampleContext: app.linkpoint.core.mcp.AutomationContextSnapshot,
    ): app.linkpoint.core.mcp.AutomationRuleSimulationReport
    fun undoLastAutomationExecution()
    fun dismissAutomationBanner()
    fun resetMcpKillSwitch()
    fun clearMcpAuditLog()
    fun reportMoreSubscreen(screenName: String?)
    fun reportStartupOverlay(overlayName: String)
    fun setActiveBeacon(beacon: WorldBeacon?)
    fun setBeaconCategoryEnabled(category: BeaconCategory, enabled: Boolean)
    fun setShowWireframe(enabled: Boolean)
    fun setPhysicsOverlayRangeMeters(rangeMeters: Float)
    fun setPhysicsOverlayOpacity(opacity: Float)
    fun setBeaconRangeMeters(rangeMeters: Float)
    fun setBeaconWidthMeters(widthMeters: Float)
    fun clearDiagnosticOverlays()
    fun setReduceMotionEnabled(enabled: Boolean)
    fun setTelemetryPausedOverride(paused: Boolean?)
    fun setDeveloperModeEnabled(enabled: Boolean)
    fun setKeypadModeOverride(override: KeypadModeOverride)
    fun setPerformanceMonitorEnabled(enabled: Boolean)
    fun setShowLagMeter(enabled: Boolean)
    fun updateInputConfig(newConfig: InputConfig)
    fun reloadPreferencesFromStore()
    fun exportSettingsBackupJson(
        categories: Set<SettingsCategory> = SettingsCategory.entries.toSet(),
    ): String
    fun resetSettingsCategories(categories: Set<SettingsCategory>): SettingsRollbackSnapshot
    fun restoreSettingsRollback(snapshot: SettingsRollbackSnapshot)
    fun finalizeSettingsRollback(snapshot: SettingsRollbackSnapshot)
    fun setDoubleTapLandAction(action: DoubleTapLandAction)
    fun setAlwaysFlyAfterTeleport(enabled: Boolean)
    fun setWorldMapDoubleTapTeleport(enabled: Boolean)
    fun setPerformanceOverlaysVisible(enabled: Boolean)
    fun recordUserActivity()
    fun setAvatarMarkColor(avatarId: UUID, color: MiniMapMarkColor)
    fun clearAvatarMarkColor(avatarId: UUID)
    fun clearAllAvatarMarkColors()
    fun restoreAvatarMarkColors(snapshot: Map<UUID, MiniMapMarkColor>)
    fun reloadRecentPeople()
    fun ensureRecentPeopleHydrated()
    fun onRecentPeoplePanelOpened()
    fun onRecentPeoplePanelClosed()
    fun clearRecentPeople()
    fun startPerformanceSet()
    fun togglePerformanceSetActive()
    fun resetPerformanceTipJar()
    fun setPerformanceAutoAnnounce(enabled: Boolean)
    fun setPerformanceAnnounceChannel(channel: Int)
    fun setPerformanceCooldownSeconds(seconds: Int)
    fun setPerformanceTrackTemplate(template: String)
    fun setPerformanceThankYouTemplate(template: String)
    fun updatePerformanceCueMacro(cueId: String, label: String, message: String)
    fun thankPerformanceSupporter(noticeId: Long): Boolean
    fun triggerPerformanceCueMacro(cueId: String): Boolean
    fun selectPerformanceBookmark(bookmarkId: String?)
    fun playPerformanceBookmarkLocally(bookmark: StreamBookmark): Boolean
}

internal class ViewerHostSettingsDiagnosticsDomainImpl(
    private val runtime: ViewerHostRuntime,
) : ViewerHostSettingsDiagnosticsDomain {
    private val host: ViewerHost get() = runtime.host
    private val activeGridCacheKey get() = runtime.activeGridCacheKey
    private val app get() = runtime.app
    private val appInForeground get() = runtime.appInForeground
    private val assetHttp get() = runtime.assetHttp
    private val assetStreamingTier get() = runtime.assetStreamingTier
    private val bugReporter get() = runtime.bugReporter
    private val caches get() = runtime.caches
    private val crtEffectsEnabled get() = runtime.crtEffectsEnabled
    private val danceDeckController get() = runtime.danceDeckController
    private val defaultCreationPermissions get() = runtime.defaultCreationPermissions
    private val displayPowerMonitor get() = runtime.displayPowerMonitor
    private val glassEffectsEnabled get() = runtime.glassEffectsEnabled
    private val hapticsController get() = runtime.hapticsController
    private val headTrackingHub get() = runtime.headTrackingHub
    private val incomingCallRingtone get() = runtime.incomingCallRingtone
    private val lifecycleTracker get() = runtime.lifecycleTracker
    private val mcpPolicy get() = runtime.mcpPolicy
    private var memoryBudgetProfile get() = runtime.memoryBudgetProfile
        set(value) {
            runtime.memoryBudgetProfile = value
        }
    private val palette get() = runtime.palette
    private val prefs get() = runtime.prefs
    private val reduceMotionEnabled get() = runtime.reduceMotionEnabled
    private val rentLeaseStore get() = runtime.rentLeaseStore
    private val tenantLeaseStore get() = runtime.tenantLeaseStore
    private val scope get() = runtime.scope
    private val session get() = runtime.session
    override val carModeMonitor: CarModeMonitor = CarModeMonitor(app)

    internal val updatesDelegate = lazy {
        UpdateController(
            app = app,
            prefs = prefs,
            scope = scope,
            appInForeground = appInForeground,
            doNotDisturb = session.doNotDisturb,
            notifyAppUpdates = host.notifyAppUpdates,
            freeSpaceProvider = runtime::queryFreeDiskBytesFor,
            reclaimSpace = { bytesToFree ->
                val startEpoch = runtime.cacheTopologyEpoch.get()
                caches.reclaimBytes(
                    bytesToFree = bytesToFree,
                    shouldAbort = { runtime.cacheTopologyEpoch.get() != startEpoch },
                ).bytesFreed
            },
            minFreeDiskBytesProvider = {
                prefs.cacheMinFreeDiskMb.toLong().coerceAtLeast(0L) * AssetCacheManager.BYTES_PER_MIB
            },
        )
    }

    /** GitHub-release self-updater: launch popup + the Settings manual check. */
    override val updates: UpdateController by updatesDelegate

    /** Localized host-level label (notification titles, fallback names, and formatted notices). */
    override fun localizedHostString(resId: Int, vararg args: Any): String = with(host) {
        if (args.isEmpty()) LocalizedContextProvider.wrap(app).getString(resId) else LocalizedContextProvider.wrap(app).getString(resId, *args)
    }

    override val autoBackupSettingsEnabled = MutableStateFlow(prefs.autoBackupSettingsEnabled)

    override fun setAutoBackupSettingsEnabled(enabled: Boolean) {
        with(host) {
            prefs.autoBackupSettingsEnabled = enabled
            autoBackupSettingsEnabled.value = enabled
        }
    }

    override val autoBackupResidentStoresEnabled = MutableStateFlow(prefs.autoBackupResidentStoresEnabled)

    override fun setAutoBackupResidentStoresEnabled(enabled: Boolean) {
        with(host) {
            prefs.autoBackupResidentStoresEnabled = enabled
            autoBackupResidentStoresEnabled.value = enabled
        }
    }

    /** Active staged COLLADA export file protected from background stale-file sweeps. */
    @Volatile
    override var activeColladaStagedExportPath: String? = null

    /** Persistent toggle controlling whether the global Favorites bar is shown below the top header. */
    override val showFavoritesBar = MutableStateFlow(prefs.showFavoritesBar)

    override fun setShowFavoritesBar(enabled: Boolean) {
        with(host) {
            prefs.showFavoritesBar = enabled
            showFavoritesBar.value = enabled
            if (enabled) {
                session.loadPlacesFolders()
            }
        }
    }

    /** Explicit opt-in toggle controlling whether the Favorites bar also appears on Chat. */
    override val showFavoritesBarOnChat = MutableStateFlow(prefs.showFavoritesBarOnChat)

    override fun setShowFavoritesBarOnChat(enabled: Boolean) {
        with(host) {
            prefs.showFavoritesBarOnChat = enabled
            showFavoritesBarOnChat.value = enabled
            if (enabled && showFavoritesBar.value) {
                session.loadPlacesFolders()
            }
        }
    }

    override val sculpts = SculptFetcher.forStreamingTier(
        tier = assetStreamingTier,
        http = assetHttp,
        scope = scope,
        capability = { with(host) { resolveTextureCapability(session.capabilities.value) } },
        diskCache = caches.meshesAssets,
        maxCachedBytes = memoryBudgetProfile.sculptCacheBytes,
    )

    /** Live status of the shared Android 13+ head-tracking hub. */
    override val headTrackingStatus: StateFlow<HeadTrackingStatus>
        get() = with(host) { headTrackingHub.status }

    /** Shared hardware Push-to-Talk key state machine used by both foreground window keys and background Media3 sessions. */
    override val hardwarePttKeyRouter = HardwarePttKeyRouter()

    override fun openWebLinkCaution(record: app.linkpoint.core.model.NotificationRecord) {
        with(host) {
            notificationPresentation.openWebLinkCaution(record)
        }
    }

    override fun openWebLinkCaution(url: String, senderName: String?, body: String) {
        with(host) {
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
    }

    override fun dismissWebLinkCaution(markRead: Boolean) {
        with(host) {
            notificationPresentation.dismissWebLinkCaution(markRead = markRead)
        }
    }

    override val doubleTapLandAction = MutableStateFlow(prefs.doubleTapLandAction)

    override val alwaysFlyAfterTeleport = MutableStateFlow(prefs.alwaysFlyAfterTeleport)

    override val worldMapDoubleTapTeleport = MutableStateFlow(prefs.worldMapDoubleTapTeleport)

    override val landWatchdog = LandWatchdogController(
        context = app,
        store = rentLeaseStore,
        scope = scope,
        ioDispatcher = runtime.persistenceIoDispatcher,
        tenantStore = tenantLeaseStore,
    )

    override val avatarMarkColors = MutableStateFlow<Map<UUID, MiniMapMarkColor>>(emptyMap())

    internal val recentPeoplePersistenceLock = Any()

    internal var lastPersistedRecentPeople: List<app.linkpoint.core.RecentPerson>? = null

    /** Glow / bloom (design §6, E-5): the viewer's RenderGlow, on by default. */
    override val glowOn = MutableStateFlow(prefs.glowOn)

    /** Opt-in Lovense Standard API local bridge configuration — strictly OFF by default. */
    override val lovenseConfig = MutableStateFlow(prefs.loadLovenseConfig())

    override val lovenseStatus: StateFlow<LovenseStatusSnapshot> get() = with(host) { session.lovenseStatus }

    /** Avatar physics simulation detail (`0f..1f`, matching SL `RenderAvatarPhysicsLODFactor`). */
    override val avatarPhysicsDetail = MutableStateFlow(prefs.avatarPhysicsDetail)

    /** Per-avatar JellyDoll / Always-Render override records with optional cached display names (persisted in [Prefs], LRU-bounded to 500). */
    override val avatarOverrideRecords = MutableStateFlow<Map<UUID, AvatarOverrideRecord>>(prefs.loadAvatarOverrideRecords())

    /** Per-avatar JellyDoll / Always-Render overrides (persisted in [Prefs], LRU-bounded to 500). */
    override val avatarOverrides = MutableStateFlow<Map<UUID, AvatarRenderOverride>>(
        avatarOverrideRecords.value.mapValues { it.value.override },
    )

    /** Persisted recently used emoji shortcodes (most recent first, capped at [Prefs.MAX_RECENT_EMOJIS]). */
    override val recentEmojiShortcodes = MutableStateFlow(prefs.loadChatRecentEmojis())

    override val appUpdatesChannelRevision = MutableStateFlow(prefs.appUpdatesChannelRevision)

    override fun syncAppUpdatesChannelRevision(revision: Int) {
        with(host) {
            appUpdatesChannelRevision.value = revision.coerceAtLeast(
                UpdateNotifications.DEFAULT_CHANNEL_REVISION,
            )
        }
    }

    /** True while the foreground incoming-call ringtone is actively playing. */
    override val isIncomingCallRinging: StateFlow<Boolean> = incomingCallRingtone.isRinging

    internal val silencedIncomingCallId = MutableStateFlow<String?>(null)

    /**
     * True from a background Telecom `onAnswer` until the answered call connects
     * or ends. While set, voice/media syncs keep requesting background microphone
     * promotion instead of demoting it on stale IDLE snapshots taken while
     * credential resolution is still in flight.
     */
    internal var backgroundTelecomPromotionPending: Boolean
        get() = if (runtime.isHostInitialized) runtime.host.backgroundTelecomPromotionPending else false
        set(value) {
            if (runtime.isHostInitialized) runtime.host.backgroundTelecomPromotionPending = value
        }

    /** True once the Telecom-answer accept attempt has finished (see above). */
    internal var backgroundTelecomPromotionAcceptCompleted: Boolean
        get() = if (runtime.isHostInitialized) runtime.host.backgroundTelecomPromotionAcceptCompleted else false
        set(value) {
            if (runtime.isHostInitialized) runtime.host.backgroundTelecomPromotionAcceptCompleted = value
        }

    @Volatile
    internal var backgroundTelecomPromotionLabel: String? = null

    internal fun clearBackgroundTelecomPromotion() {
        with(host) {
            backgroundTelecomPromotionPending = false
            backgroundTelecomPromotionAcceptCompleted = false
            backgroundTelecomPromotionLabel = null
        }
    }

    override fun setTheaterModeEnabled(
        enabled: Boolean,
        displayId: Int?,
    ) {
        with(host) {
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
    }

    override fun toggleTheaterMode() {
        with(host) {
            val current = _externalPresentationState.value
            setTheaterModeEnabled(enabled = !current.theaterModeEnabled)
        }
    }

    /** Called from Activity.onStart() to keep foreground state and AgentPause/AgentResume in sync. */
    override fun onActivityStarted() {
        with(host) {
            lifecycleTracker.onActivityStarted()
            val hadMediaPromotion = backgroundMediaPromotionState().pending
            if (hadMediaPromotion) {
                clearBackgroundMediaPromotion()
            }
            if (
                backgroundTelecomPromotionPending ||
                hadMediaPromotion ||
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
    }

    /** Called from Activity.onStop() to start the ~10s AgentPause debounce once no UI is visible. */
    override fun onActivityStopped() {
        with(host) {
            worldHaptics.cancelAll()
            lifecycleTracker.onActivityStopped()
        }
    }

    internal var retainedName: String
        get() = if (runtime.isHostInitialized) runtime.host.retainedName else ""
        set(value) {
            if (runtime.isHostInitialized) runtime.host.retainedName = value
        }

    internal var retainedSecret: String
        get() = if (runtime.isHostInitialized) runtime.host.retainedSecret else ""
        set(value) {
            if (runtime.isHostInitialized) runtime.host.retainedSecret = value
        }

    @Volatile internal var retainedRemember: Boolean = false

    /** One-shot request for MoreScreen to open Settings directly (e.g. from the fallback notice). */
    override val openSettingsRequested = MutableStateFlow(false)

    /** Optional one-shot LazyColumn item key for [SettingsScreen] to scroll to on open. */
    override val openSettingsTargetKey = MutableStateFlow<String?>(null)

    /** Developer Mode switch gating the floating 3D Render Diagnostics Inspector on WorldScreen. */
    override val developerModeEnabled = MutableStateFlow(prefs.developerModeEnabled)

    /** Developer tri-state override controlling keypad / flip-phone navigation and soft-key bar. */
    override val keypadModeOverride = MutableStateFlow(prefs.keypadModeOverride)

    /** App-wide LIFO soft-key host coordinating screen and modal soft-key hints & hardware dispatch. */
    override val softKeyHost = SoftKeyHost(
        isInterceptBlocked = { with(host) { worldInput.captureListener != null } },
        isExternalTextInputFocused = { with(host) { worldInput.textInputFocused } },
        externalTextInputFocusedFlowProvider = { with(host) { worldInput.textInputFocusedState } },
    )

    /** Performance Monitor overlay toggle on WorldScreen. */
    override val performanceMonitorEnabled = MutableStateFlow(prefs.performanceMonitorEnabled)

    /** Unified in-world Lag Meter pill and expandable Statistics HUD toggle on WorldScreen. */
    override val showLagMeter = MutableStateFlow(prefs.showLagMeter)

    /** Active 3D in-world Area Search beacon, or null when cleared. */
    override val activeBeacon = MutableStateFlow<WorldBeacon?>(null)

    override val gamepadRumbleEnabled get() = with(host) { hapticsController.gamepadRumbleEnabled }

    override val beatClock get() = with(host) { danceDeckController.beatClock }

    /** Semantic Large Type typography scale across all layout packs. */
    override val largeTypeEnabled = MutableStateFlow(prefs.largeTypeEnabled)

    /** Persisted color-vision deficiency palette remapping mode key. */
    override val colorVisionModeKey = MutableStateFlow(prefs.colorVisionModeKey)

    /** Dyslexia Reading Mode toggle switching long-form text to Atkinson Hyperlegible Next. */
    override val dyslexiaReadingModeEnabled = MutableStateFlow(prefs.dyslexiaReadingModeEnabled)

    /** Inbound shared image/text or Upload Texture shortcut queued for AssetUploadScreen. */
    override val pendingInboundUpload = MutableStateFlow<PendingInboundUpload?>(null)

    /** Inbound shared plain text awaiting in-app destination selection or Direct Share routing. */
    override val pendingInboundTextShare = MutableStateFlow<PendingInboundTextShare?>(null)

    /** Pending `linkpoint://routine/<id>` trigger awaiting explicit user confirmation. */
    override val pendingRoutineTrigger = MutableStateFlow<PendingRoutineTrigger?>(null)

    /** In-app experience profile inspector opened via a `secondlife:///app/experience/<uuid>/profile` URI. */
    override val experienceInspectorState = MutableStateFlow<UriExperienceInspectorState?>(null)

    internal var experienceInspectorJob: kotlinx.coroutines.Job? = null

    /** Filament cinematic color grading, look filters, Depth of Field, and Studio Backdrops. */
    override val cinematicLook = MutableStateFlow(prefs.loadCinematicLook())

    /** Ephemeral live A/B comparison state (press-and-hold bypass, split-wipe, pinned reference A). Never persisted. */
    override val cinematicLookComparison = MutableStateFlow(CinematicLookComparisonState.DEFAULT)

    /** One-shot avatar skeleton reset request observed by WorldScreen to invoke `renderer.resetAvatarSkeleton`. */
    override val pendingSkeletonReset = MutableStateFlow<Long?>(null)

    internal val recentCommandPaletteIdsStateFlow = MutableStateFlow<List<String>>(emptyList())

    override val recentCommandPaletteIds: StateFlow<List<String>> = recentCommandPaletteIdsStateFlow.asStateFlow()

    override val customRoutinesState = MutableStateFlow(prefs.loadCustomRoutines(prefs.activeGridCacheKey))

    override val customRoutines: StateFlow<List<QuickRoutine>> = customRoutinesState.asStateFlow()

    override val allRoutinesState = MutableStateFlow(
        BuiltInRoutines.ALL + customRoutinesState.value,
    )

    override val allRoutines: StateFlow<List<QuickRoutine>> = allRoutinesState.asStateFlow()

    override val automationRulesState = MutableStateFlow(
        (prefs.loadAutomationRules(prefs.activeGridCacheKey) ?: DefaultAutomationRules.STARTER_RULES).map { rule ->
            if (rule.gridScope.isBlank()) rule.copy(gridScope = prefs.activeGridCacheKey) else rule
        },
    )

    override val automationRules: StateFlow<List<AutomationRule>> = automationRulesState.asStateFlow()
    override val parcelVenueProfileStore = ParcelVenueProfileStore(prefs)
    override val parcelVenueProfileController = ParcelVenueProfileController(
        store = parcelVenueProfileStore,
        captureBaseline = { ParcelVenueProfileController.captureViewerBaseline(host) },
        captureRuntimeCaps = { ParcelVenueProfileController.captureViewerRuntimeCaps(host) },
        applyProfileSnapshot = { resolved -> ParcelVenueProfileController.applyResolvedToViewer(host, resolved) },
        restoreBaseline = { baseline, caps -> ParcelVenueProfileController.restoreBaselineToViewer(host, baseline, caps) },
        emitBanner = { banner -> automationBannerStateFlow.value = banner },
    )
    override val parcelVenueProfileState: StateFlow<ParcelVenueUiState> = parcelVenueProfileController.uiState
    override fun saveCurrentParcelVenueProfile(autoRevertOnExit: Boolean?): ParcelVenueProfile? = parcelVenueProfileController.saveCurrentParcelProfile(autoRevertOnExit)
    override fun setCurrentParcelVenueProfilePaused(paused: Boolean) = parcelVenueProfileController.setCurrentParcelPaused(paused)
    override fun setCurrentParcelVenueAutoRevert(autoRevertOnExit: Boolean) = parcelVenueProfileController.setCurrentParcelAutoRevert(autoRevertOnExit)
    override fun deleteCurrentParcelVenueProfile() = parcelVenueProfileController.deleteCurrentParcelProfile()

    override val automationBannerStateFlow = MutableStateFlow<AutomationBannerState?>(null)

    override val automationBannerState: StateFlow<AutomationBannerState?> = automationBannerStateFlow.asStateFlow()

    override val mcpStatus: StateFlow<McpRuntimeStatus> = McpRuntime.status

    override val mcpRelayState: StateFlow<McpRelayConnectionState> = McpRuntime.relayState

    override val mcpPermissions = mcpPolicy.permissions

    override val mcpAuditLog = mcpPolicy.auditLog

    override val mcpKillSwitchEngaged = mcpPolicy.killSwitchEngaged

    override val mcpAppFunctionsEnabled = MutableStateFlow(prefs.mcpAppFunctionsEnabled)

    override val externalRoutineIntentEnabled = MutableStateFlow(prefs.externalRoutineIntentEnabled)

    override val outboundEventBridgeEnabled = MutableStateFlow(prefs.outboundEventBridgeEnabled)

    override val outboundBroadcastPackages = MutableStateFlow(prefs.loadOutboundBroadcastPackages())

    override val outboundWebhookEndpoints = MutableStateFlow(prefs.loadOutboundWebhookEndpoints())

    override val outboundBroadcastHmacSecret = MutableStateFlow("")

    override val outboundEventBridge = OutboundEventBridge(
        context = app,
        policy = mcpPolicy,
        scope = scope,
        configProvider = {
            OutboundBridgeConfig(
                enabled = outboundEventBridgeEnabled.value,
                allowlistedPackages = outboundBroadcastPackages.value,
                webhookEndpoints = outboundWebhookEndpoints.value,
            )
        },
        broadcastHmacSecretProvider = {
            outboundBroadcastHmacSecret.value.ifEmpty { prefs.outboundBroadcastHmacSecret }
        },
        webhookSecretProvider = { endpointId ->
            prefs.getOutboundWebhookSecret(endpointId)
        },
    )

    override val outboundRecentDeliveries: StateFlow<List<OutboundDeliveryResult>> =
        outboundEventBridge.recentDeliveries

    override val appFunctionsSync = AppFunctionsSyncController(
        backend = PlatformAppFunctionStateBackend(app),
        initialMasterEnabled = prefs.mcpAppFunctionsEnabled,
    )

    override val appFunctionsSyncState: StateFlow<AppFunctionsSyncSnapshot> =
        appFunctionsSync.state

    override val mcpAccessScope = MutableStateFlow(prefs.mcpAccessScope)

    override val mcpLanEnabled = MutableStateFlow(
        prefs.mcpAccessScope == McpAccessScope.LAN || prefs.mcpAccessScope == McpAccessScope.REMOTE_PUBLIC,
    )

    override val mcpPublicEndpointUrl = MutableStateFlow(prefs.mcpPublicEndpointUrl)

    override val mcpRelayUrl = MutableStateFlow(prefs.mcpRelayUrl)

    override val mcpPort = MutableStateFlow(prefs.mcpPort)

    override fun updateDefaultCreationPermissions(
        transform: (app.linkpoint.core.model.DefaultCreationPermissions) -> app.linkpoint.core.model.DefaultCreationPermissions,
    ) {
        with(host) {
            val next = transform(defaultCreationPermissions.value).sanitized()
            if (next == defaultCreationPermissions.value) return
            prefs.saveDefaultCreationPermissions(next)
            defaultCreationPermissions.value = next
        }
    }

    override val activeMoreSubscreen = MutableStateFlow<String?>(null)

    override val pendingMorePush = MutableStateFlow<Long?>(null)

    override val activeStartupOverlay = MutableStateFlow("NONE")

    /**
     * Cancels [scope] and synchronously releases audio, voice, policy, and render-pool resources.
     * Safe to call multiple times and under Robolectric's paused main looper where
     * `Job.invokeOnCompletion` may not fire while child coroutines are suspended on `Dispatchers.Main`.
     */
    override fun close() {
        with(host) {
            val _ = runCatching { studioLocalAssetStore.flushAccessMetadata() }
            val _ = runCatching { layoutPackController.commitLayoutState() }
            val _ = runCatching { scope.coroutineContext[kotlinx.coroutines.Job]?.cancel() }
            releaseResources()
        }
    }

    /** Re-zeros the shared Android 13+ head tracker orientation to face forward. */
    override fun recenterHeadTracking() = with(host) {
        recenterHeadTrackingImpl()
    }

    override fun reloadAutomationPrefs(
        gridScope: String,
        cancelPendingTriggers: Boolean,
    ) {
        with(host) {
            val canonicalScope = prefs.resolveGridScope(gridScope)
            if (cancelPendingTriggers) {
                automationRuleEngine.onGridSwitched()
                automationBannerStateFlow.value = null
                mcpController.clearUndoSnapshots()
            }
            val reloadedRoutines = prefs.loadCustomRoutines(canonicalScope)
            customRoutinesState.value = reloadedRoutines
            allRoutinesState.value = BuiltInRoutines.ALL + reloadedRoutines
            val reloadedRules = (prefs.loadAutomationRules(canonicalScope) ?: DefaultAutomationRules.STARTER_RULES)
                .map { rule -> if (rule.gridScope.isBlank()) rule.copy(gridScope = canonicalScope) else rule }
            automationRulesState.value = reloadedRules
            parcelVenueProfileController.reloadForGrid(canonicalScope)
        }
    }

    /** Central URI router shared by external `ACTION_VIEW` intents and inline chat/notice links. */
    override val uriRouter: ViewerUriRouter by lazy { host.createViewerUriRouter() }

    /**
     * Handles an incoming `ACTION_NDEF_DISCOVERED` NFC intent containing a `PairingPayloadCodec`
     * URI record (`linkpoint://pair/...` or SLURL) via [ViewerUriRouter].
     */
    override fun handleNdefIntent(intent: Intent): Boolean = with(host) {
        uriRouter.routeNdefIntent(intent, sourceLabel = null)
    }

    /**
     * Routes a decoded [app.linkpoint.core.tools.PairingPayload] from an in-app QR scanner
     * through [uriRouter], preserving all confirmation and spend guardrails.
     */
    override fun handleScannedPairingPayload(payload: PairingPayload): Boolean = with(host) {
        handleScannedPairingPayloadImpl(payload)
    }

    override fun cleanupStagedPendingUpload(upload: PendingInboundUpload?) = with(host) {
        cleanupStagedPendingUploadImpl(upload)
    }

    /**
     * Queues non-SLURL inbound `ACTION_SEND` plain text for the in-app destination sheet
     * (or holds it until sign-in when disconnected).
     */
    override fun handleInboundSharedText(
        text: String,
        subject: String?,
        sourceAppLabel: String?,
    ) = with(host) {
        handleInboundSharedTextImpl(
            text = text,
            subject = subject,
            sourceAppLabel = sourceAppLabel,
        )
    }

    /**
     * Routes Direct Share plain text directly into the target IM or Group Chat composer via
     * [ChatDraftStore] (pre-filling without auto-sending), or queues until sign-in.
     */
    override fun handleDirectShareText(
        target: DirectShareTarget,
        text: String,
        subject: String?,
        sourceAppLabel: String?,
    ) = with(host) {
        handleDirectShareTextImpl(
            target = target,
            text = text,
            subject = subject,
            sourceAppLabel = sourceAppLabel,
        )
    }

    override fun consumePendingInboundUpload(): PendingInboundUpload? {
        with(host) {
            val current = pendingInboundUpload.value
            if (current != null) {
                pendingInboundUpload.value = null
            }
            return current
        }
    }

    /** Routes an inline URI tapped in chat, the mini-feed, or a group notice through [uriRouter]. */
    override fun handleViewerUri(rawUri: String, sourceLabel: String?): Boolean = with(host) {
        uriRouter.route(rawUri, sourceLabel = sourceLabel)
    }

    override fun <T, S> launchUriInspectorLoad(
        priorJob: Job?,
        stateFlow: MutableStateFlow<S?>,
        loadingState: S,
        @StringRes fallbackErrorResId: Int,
        logTag: String,
        load: suspend () -> T?,
        onLoaded: (T) -> S,
        onError: (String) -> S,
    ): Job = with(host) {
        launchUriInspectorLoadImpl(priorJob, stateFlow, loadingState, fallbackErrorResId, logTag, load, onLoaded, onError)
    }

    override fun openExperienceInspector(experienceId: UUID) = with(host) {
        openExperienceInspectorImpl(experienceId)
    }

    override fun dismissExperienceInspector() {
        with(host) {
            experienceInspectorJob?.cancel()
            experienceInspectorState.value = null
        }
    }

    override fun confirmPendingRoutineTrigger() = with(host) {
        confirmPendingRoutineTriggerImpl()
    }

    internal fun resolveLocalizedContext(
        languageTag: String,
        forceTarget: Boolean,
    ): Context {
        with(host) {
            val base = LocalizedContextProvider.wrap(app)
            return if (languageTag.isNotBlank() || forceTarget) {
                AppLocaleController.createTargetLocaleContext(base, languageTag)
            } else {
                base
            }
        }
    }

    override fun setPalette(key: String) {
        with(host) {
            val resolved = ViewerHostBridge.resolvePaletteKey(key)
            prefs.paletteKey = resolved
            palette.value = resolved
            if (customTheme.value != null || prefs.customThemeJson.isNotBlank()) {
                prefs.customThemeJson = ""
                customTheme.value = null
            }
            layoutPackController.updatePalette(resolved)
            ViewerHostBridge.pushPresenceWidgetUpdate(app)
            val _ = WearPresencePublisher.publishPaletteUpdate(app)
        }
    }

    override fun setCrtEffectsEnabled(enabled: Boolean) {
        with(host) {
            prefs.crtEffectsEnabled = enabled
            crtEffectsEnabled.value = enabled
        }
    }

    override fun setGlassEffectsEnabled(enabled: Boolean) {
        with(host) {
            prefs.glassEffectsEnabled = enabled
            glassEffectsEnabled.value = enabled
        }
    }

    override fun setLargeTypeEnabled(enabled: Boolean) {
        with(host) {
            prefs.largeTypeEnabled = enabled
            largeTypeEnabled.value = enabled
        }
    }

    override fun setColorVisionModeKey(key: String) {
        with(host) {
            prefs.colorVisionModeKey = key
            colorVisionModeKey.value = key
            ViewerHostBridge.pushPresenceWidgetUpdate(app)
            val _ = WearPresencePublisher.publishPaletteUpdate(app)
        }
    }

    override fun setDyslexiaReadingModeEnabled(enabled: Boolean) {
        with(host) {
            prefs.dyslexiaReadingModeEnabled = enabled
            dyslexiaReadingModeEnabled.value = enabled
        }
    }

    override fun setGlowOn(on: Boolean) {
        with(host) {
            prefs.glowOn = on
            glowOn.value = on
        }
    }

    override fun onScreenRecordingStateChanged(
        sourceToken: Any,
        recordingVisible: Boolean,
    ) {
        with(host) {
            privacyShieldController.onScreenRecordingStateChanged(sourceToken, recordingVisible)
        }
    }

    override fun onScreenRecordingStateChanged(recordingVisible: Boolean) {
        with(host) {
            privacyShieldController.onScreenRecordingStateChanged(recordingVisible)
        }
    }

    override fun setLovenseEnabled(on: Boolean) {
        with(host) {
            prefs.lovenseEnabled = on
            val updated = lovenseConfig.value.copy(enabled = on).normalized()
            lovenseConfig.value = updated
            session.configureLovense(updated)
        }
    }

    override fun updateLovenseEndpoint(
        host: String,
        httpPort: Int,
        httpsPort: Int,
        useHttps: Boolean,
    ) {
        with(host) {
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
    }

    override suspend fun discoverLovenseToys(): LovenseApiResult = with(host) {
        session.lovense.discoverToys()
    }

    override suspend fun sendLovenseTestPulse(): LovenseApiResult = with(host) {
        session.lovense.sendTestPulse()
    }

    override fun resumeLovense() = with(host) {
        session.lovense.resume()
    }

    override fun approveLovensePrompt(
        objectId: UUID,
        approveOwnerForSession: Boolean,
        trustOwnerPermanently: Boolean,
    ) {
        with(host) {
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
    }

    override fun denyLovensePrompt(objectId: UUID) = with(host) {
        session.lovense.denyPrompt(objectId)
    }

    override fun addLovenseTrustedOwner(ownerId: UUID): Boolean {
        with(host) {
            if (ownerId == Messages.NULL_UUID) return false
            val updated = lovenseConfig.value.copy(
                trustedOwners = lovenseConfig.value.trustedOwners + ownerId,
            ).normalized()
            prefs.saveLovenseTrustedOwners(updated.trustedOwners)
            lovenseConfig.value = updated
            session.configureLovense(updated)
            return true
        }
    }

    override fun revokeLovenseOwner(ownerId: UUID) {
        with(host) {
            val updatedTrusted = session.lovense.revokeOwner(ownerId)
            prefs.saveLovenseTrustedOwners(updatedTrusted)
            lovenseConfig.value = lovenseConfig.value.copy(trustedOwners = updatedTrusted)
        }
    }

    override fun setAvatarPhysicsDetail(detail: Float) {
        with(host) {
            prefs.avatarPhysicsDetail = detail
            avatarPhysicsDetail.value = prefs.avatarPhysicsDetail
        }
    }

    override fun setAvatarOverride(
        avatarId: UUID,
        override: AvatarRenderOverride,
        displayName: String?,
    ) {
        with(host) {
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
    }

    override fun clearAvatarOverrides() {
        with(host) {
            avatarOverrideRecords.value = emptyMap()
            avatarOverrides.value = emptyMap()
            prefs.saveAvatarOverrideRecords(emptyMap())
        }
    }

    override fun recordRecentEmoji(shortcode: String) {
        with(host) {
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
    }

    /**
     * Resets avatar pose offsets and dispatches a one-shot skeleton reset request observed by
     * `WorldScreen` to invoke `renderer.resetAvatarSkeleton(session.selfId)`.
     */
    override fun requestAvatarSkeletonReset() {
        with(host) {
            avatarPoser.resetAvatarPose()
            val nextId = maxOf(System.nanoTime(), (pendingSkeletonReset.value ?: 0L) + 1L)
            pendingSkeletonReset.value = nextId
        }
    }

    override fun consumeAvatarSkeletonReset(requestId: Long) {
        with(host) {
            if (pendingSkeletonReset.value == requestId) {
                pendingSkeletonReset.value = null
            }
        }
    }

    override fun setMcpServerEnabled(enabled: Boolean) = with(host) {
        mcpController.setMcpServerEnabled(enabled)
    }

    override fun setAppFunctionsEnabled(enabled: Boolean) = with(host) {
        mcpController.setAppFunctionsEnabled(enabled)
    }

    override fun setExternalRoutineIntentEnabled(enabled: Boolean) = with(host) {
        mcpController.setExternalRoutineIntentEnabled(enabled)
    }

    override fun setOutboundEventBridgeEnabled(enabled: Boolean) = with(host) {
        mcpController.setOutboundEventBridgeEnabled(enabled)
    }

    override fun addOrUpdateOutboundPackage(target: OutboundPackageTarget) = with(host) {
        mcpController.addOrUpdateOutboundPackage(target)
    }

    override fun removeOutboundPackage(packageName: String) = with(host) {
        mcpController.removeOutboundPackage(packageName)
    }

    override fun saveOutboundWebhookEndpoint(endpoint: OutboundWebhookEndpoint, secret: String?) = with(host) {
        mcpController.saveOutboundWebhookEndpoint(endpoint, secret)
    }

    override fun removeOutboundWebhookEndpoint(endpointId: String) = with(host) {
        mcpController.removeOutboundWebhookEndpoint(endpointId)
    }

    override fun rotateOutboundBroadcastHmacSecret() = with(host) {
        mcpController.rotateOutboundBroadcastHmacSecret()
    }

    override fun clearOutboundRecentDeliveries() = with(host) {
        mcpController.clearOutboundRecentDeliveries()
    }

    override suspend fun sendTestOutboundBroadcast(
        packageName: String,
        eventName: String,
        includeContext: Boolean,
        signWithHmac: Boolean,
    ): OutboundDeliveryResult = with(host) {
        mcpController.sendTestOutboundBroadcast(
            packageName = packageName,
            eventName = eventName,
            includeContext = includeContext,
            signWithHmac = signWithHmac,
        )
    }

    override suspend fun sendTestOutboundWebhook(
        endpointId: String,
        eventName: String,
        includeContext: Boolean,
        signWithHmac: Boolean,
    ): OutboundDeliveryResult = with(host) {
        mcpController.sendTestOutboundWebhook(
            endpointId = endpointId,
            eventName = eventName,
            includeContext = includeContext,
            signWithHmac = signWithHmac,
        )
    }

    override fun syncAppFunctions(forcePushAll: Boolean) = with(host) {
        mcpController.syncAppFunctions(forcePushAll)
    }

    override fun setMcpAccessScope(scopeMode: McpAccessScope) = with(host) {
        mcpController.setMcpAccessScope(scopeMode)
    }

    override fun setMcpPublicEndpointUrl(url: String) = with(host) {
        mcpController.setMcpPublicEndpointUrl(url)
    }

    override fun setMcpRelayUrl(url: String) = with(host) {
        mcpController.setMcpRelayUrl(url)
    }

    override fun setMcpPort(port: Int) = with(host) {
        mcpController.setMcpPort(port)
    }

    override fun setMcpToolPermission(toolName: String, perm: McpToolPermission) = with(host) {
        mcpController.setMcpToolPermission(toolName, perm)
    }

    override fun resolveMcpApproval(requestId: String, choice: McpApprovalChoice) = with(host) {
        mcpController.resolveMcpApproval(requestId, choice)
    }

    override fun extendMcpApproval(requestId: String) = with(host) {
        mcpController.extendMcpApproval(requestId)
    }

    override fun triggerMcpKillSwitch(source: McpKillSwitchSource) = with(host) {
        mcpController.triggerMcpKillSwitch(source)
    }

    /**
     * Execute a single MCP tool entirely in-process through [mcpPolicy] and the live [mcpBridge]
     * without starting [McpBridgeService] or binding network sockets.
     */
    override suspend fun executeLocalMcpTool(
        toolName: String,
        arguments: JsonObject,
        clientName: String,
    ): McpExecutionResult = with(host) {
        mcpController.executeLocalMcpTool(toolName, arguments, clientName)
    }

    override suspend fun executeCommandPaletteTool(
        toolName: String,
        arguments: JsonObject,
    ): McpExecutionResult = with(host) {
        mcpController.executeCommandPaletteTool(toolName, arguments)
    }

    override fun recordRecentCommandPaletteId(commandId: String) = with(host) {
        mcpController.recordRecentCommandPaletteId(commandId)
    }

    override fun saveCustomRoutine(routine: QuickRoutine) = with(host) {
        mcpController.saveCustomRoutine(routine)
    }

    override fun deleteCustomRoutine(routineId: String) = with(host) {
        mcpController.deleteCustomRoutine(routineId)
    }

    override fun saveAutomationRule(rule: app.linkpoint.core.mcp.AutomationRule) = with(host) {
        mcpController.saveAutomationRule(rule)
    }

    override fun setAutomationRuleEnabled(ruleId: String, enabled: Boolean) = with(host) {
        mcpController.setAutomationRuleEnabled(ruleId, enabled)
    }

    override fun deleteAutomationRule(ruleId: String) = with(host) {
        mcpController.deleteAutomationRule(ruleId)
    }

    override fun simulateQuickRoutine(
        routine: QuickRoutine,
        userInitiated: Boolean,
    ): app.linkpoint.core.mcp.RoutineSimulationReport = with(host) {
        mcpController.simulateQuickRoutine(routine, userInitiated)
    }

    override fun simulateAutomationRule(
        rule: app.linkpoint.core.mcp.AutomationRule,
        previousContext: app.linkpoint.core.mcp.AutomationContextSnapshot,
        sampleContext: app.linkpoint.core.mcp.AutomationContextSnapshot,
    ): app.linkpoint.core.mcp.AutomationRuleSimulationReport = with(host) {
        mcpController.simulateAutomationRule(rule, previousContext, sampleContext)
    }

    override fun undoLastAutomationExecution() = with(host) {
        mcpController.undoLastAutomationExecution()
    }

    override fun dismissAutomationBanner() = with(host) {
        mcpController.dismissAutomationBanner()
    }

    override fun resetMcpKillSwitch() = with(host) {
        mcpController.resetMcpKillSwitch()
    }

    override fun clearMcpAuditLog() = with(host) {
        mcpController.clearMcpAuditLog()
    }

    override fun reportMoreSubscreen(screenName: String?) {
        with(host) {
            val pending = pendingMoreNavigation.value
            if (pending != null && !pending.second.equals(screenName, ignoreCase = true)) {
                return
            }
            activeMoreSubscreen.value = screenName
            if (screenName != null) bugReporter.noteCurrentScreen(screenName)
        }
    }

    override fun reportStartupOverlay(overlayName: String) {
        with(host) {
            activeStartupOverlay.value = overlayName
        }
    }

    override fun setActiveBeacon(beacon: WorldBeacon?) {
        with(host) {
            activeBeacon.value = beacon
        }
    }

    override fun setBeaconCategoryEnabled(category: BeaconCategory, enabled: Boolean) {
        with(host) {
            renderDebugFilter.value = renderDebugFilter.value.withBeaconCategory(category, enabled)
        }
    }

    override fun setShowWireframe(enabled: Boolean) {
        with(host) {
            renderDebugFilter.value = renderDebugFilter.value.copy(showWireframe = enabled)
        }
    }

    override fun setPhysicsOverlayRangeMeters(rangeMeters: Float) {
        with(host) {
            val clamped = rangeMeters.coerceIn(
                RenderDebugFilter.MIN_PHYSICS_OVERLAY_RANGE_METERS,
                RenderDebugFilter.MAX_PHYSICS_OVERLAY_RANGE_METERS,
            )
            renderDebugFilter.value = renderDebugFilter.value.copy(physicsOverlayRangeMeters = clamped)
        }
    }

    override fun setPhysicsOverlayOpacity(opacity: Float) {
        with(host) {
            val clamped = opacity.coerceIn(
                RenderDebugFilter.MIN_PHYSICS_OVERLAY_OPACITY,
                RenderDebugFilter.MAX_PHYSICS_OVERLAY_OPACITY,
            )
            renderDebugFilter.value = renderDebugFilter.value.copy(physicsOverlayOpacity = clamped)
        }
    }

    override fun setBeaconRangeMeters(rangeMeters: Float) {
        with(host) {
            val clamped = rangeMeters.coerceIn(
                RenderDebugFilter.MIN_BEACON_RANGE_METERS,
                RenderDebugFilter.MAX_BEACON_RANGE_METERS,
            )
            renderDebugFilter.value = renderDebugFilter.value.copy(beaconRangeMeters = clamped)
        }
    }

    override fun setBeaconWidthMeters(widthMeters: Float) {
        with(host) {
            val clamped = widthMeters.coerceIn(
                RenderDebugFilter.MIN_BEACON_WIDTH_METERS,
                RenderDebugFilter.MAX_BEACON_WIDTH_METERS,
            )
            renderDebugFilter.value = renderDebugFilter.value.copy(beaconWidthMeters = clamped)
        }
    }

    override fun clearDiagnosticOverlays() {
        with(host) {
            renderDebugFilter.value = renderDebugFilter.value.clearDiagnosticOverlays()
        }
    }

    override fun setReduceMotionEnabled(enabled: Boolean) {
        with(host) {
            prefs.reduceMotionEnabled = enabled
            reduceMotionEnabled.value = enabled
        }
    }

    override fun setTelemetryPausedOverride(paused: Boolean?) {
        with(host) {
            prefs.telemetryPausedOverride = paused
            telemetryPausedOverride.value = paused
        }
    }

    override fun setDeveloperModeEnabled(enabled: Boolean) {
        with(host) {
            prefs.developerModeEnabled = enabled
            developerModeEnabled.value = enabled
            bugReporter.recordBreadcrumb("settings", "3D diagnostic HUD ${if (enabled) "enabled" else "disabled"}")
        }
    }

    override fun setKeypadModeOverride(override: KeypadModeOverride) {
        with(host) {
            prefs.keypadModeOverride = override
            keypadModeOverride.value = override
            bugReporter.recordBreadcrumb("settings", "Keypad mode override set to ${override.storageKey}")
        }
    }

    override fun setPerformanceMonitorEnabled(enabled: Boolean) {
        with(host) {
            prefs.performanceMonitorEnabled = enabled
            performanceMonitorEnabled.value = enabled
            if (enabled && !_hudClusterVisibility.value.performanceOverlaysMasterVisible) {
                prefs.hudShowPerformanceOverlays = true
            }
            _hudClusterVisibility.update {
                it.copy(
                    performanceMonitorEnabled = enabled,
                    performanceOverlaysMasterVisible = if (enabled) true else it.performanceOverlaysMasterVisible,
                )
            }
            bugReporter.recordBreadcrumb("settings", "Performance monitor overlay ${if (enabled) "enabled" else "disabled"}")
        }
    }

    override fun setShowLagMeter(enabled: Boolean) {
        with(host) {
            prefs.showLagMeter = enabled
            showLagMeter.value = enabled
            if (enabled && !_hudClusterVisibility.value.performanceOverlaysMasterVisible) {
                prefs.hudShowPerformanceOverlays = true
            }
            _hudClusterVisibility.update {
                it.copy(
                    showLagMeter = enabled,
                    performanceOverlaysMasterVisible = if (enabled) true else it.performanceOverlaysMasterVisible,
                )
            }
            bugReporter.recordBreadcrumb("settings", "Lag Meter HUD ${if (enabled) "shown" else "hidden"}")
        }
    }

    override fun updateInputConfig(newConfig: InputConfig) {
        with(host) {
            prefs.inputConfigRaw = newConfig.serialize()
            worldInput.updateConfig(newConfig)
        }
    }

    /**
     * Resyncs every [Prefs]-backed [MutableStateFlow], [WorldInputController], [AssetCacheManager],
     * [app.linkpoint.core.model.DisplayNameFormat], [LayoutPackStateController], [AutoBugReporter],
     * [McpPolicyController], and [AssetBlacklistStore] immediately after a settings restore or reset,
     * without requiring an app restart or touching Keystore secrets / disk caches.
     */
    override fun reloadPreferencesFromStore() = with(host) {
        settingsBackupController.reloadPreferencesFromStore()
    }

    /** Serializes allowlisted non-secret settings for [categories] into a versioned JSON backup. */
    override fun exportSettingsBackupJson(
        categories: Set<SettingsCategory>,
    ): String = with(host) {
        settingsBackupController.exportSettingsBackupJson(categories)
    }

    /**
     * Resets all allowlisted settings in [categories] to defaults, resyncs live flows immediately,
     * and returns an in-memory [SettingsRollbackSnapshot] for Undo.
     */
    override fun resetSettingsCategories(categories: Set<SettingsCategory>): SettingsRollbackSnapshot = with(host) {
        settingsBackupController.resetSettingsCategories(categories)
    }

    /** Reverts a prior reset or import using [snapshot] and resyncs all live flows immediately. */
    override fun restoreSettingsRollback(snapshot: SettingsRollbackSnapshot) = with(host) {
        settingsBackupController.restoreSettingsRollback(snapshot)
    }

    /** Releases any unreferenced SAF tone read grants retained for [snapshot] once Undo closes. */
    override fun finalizeSettingsRollback(snapshot: SettingsRollbackSnapshot) = with(host) {
        settingsBackupController.finalizeSettingsRollback(snapshot)
    }

    override fun setDoubleTapLandAction(action: DoubleTapLandAction) = with(host) {
        setDoubleTapLandActionImpl(action)
    }

    override fun setAlwaysFlyAfterTeleport(enabled: Boolean) = with(host) {
        setAlwaysFlyAfterTeleportImpl(enabled)
    }

    override fun setWorldMapDoubleTapTeleport(enabled: Boolean) = with(host) {
        setWorldMapDoubleTapTeleportImpl(enabled)
    }

    override fun setPerformanceOverlaysVisible(enabled: Boolean) = with(host) {
        setPerformanceOverlaysVisibleImpl(enabled)
    }

    override fun recordUserActivity() = with(host) {
        recordUserActivityImpl()
    }

    override fun setAvatarMarkColor(avatarId: UUID, color: MiniMapMarkColor) = with(host) {
        setAvatarMarkColorImpl(avatarId, color)
    }

    override fun clearAvatarMarkColor(avatarId: UUID) = with(host) {
        clearAvatarMarkColorImpl(avatarId)
    }

    override fun clearAllAvatarMarkColors() = with(host) {
        clearAllAvatarMarkColorsImpl()
    }

    override fun restoreAvatarMarkColors(snapshot: Map<UUID, MiniMapMarkColor>) = with(host) {
        restoreAvatarMarkColorsImpl(snapshot)
    }

    override fun reloadRecentPeople() = with(host) {
        reloadRecentPeopleImpl()
    }

    override fun ensureRecentPeopleHydrated() = with(host) {
        ensureRecentPeopleHydratedImpl()
    }

    override fun onRecentPeoplePanelOpened() = with(host) {
        onRecentPeoplePanelOpenedImpl()
    }

    override fun onRecentPeoplePanelClosed() = with(host) {
        onRecentPeoplePanelClosedImpl()
    }

    /** Clears all recently encountered residents from both session state and per-account storage. */
    override fun clearRecentPeople() = with(host) {
        clearRecentPeopleImpl()
    }

    override fun startPerformanceSet() = with(host) {
        performanceDeckController.startSet()
    }

    override fun togglePerformanceSetActive() = with(host) {
        performanceDeckController.toggleSetActive()
    }

    override fun resetPerformanceTipJar() = with(host) {
        performanceDeckController.resetTipJar()
    }

    override fun setPerformanceAutoAnnounce(enabled: Boolean) = with(host) {
        performanceDeckController.setAutoAnnounceEnabled(enabled)
    }

    override fun setPerformanceAnnounceChannel(channel: Int) = with(host) {
        performanceDeckController.setAnnounceChannel(channel)
    }

    override fun setPerformanceCooldownSeconds(seconds: Int) = with(host) {
        performanceDeckController.setCooldownSeconds(seconds)
    }

    override fun setPerformanceTrackTemplate(template: String) = with(host) {
        performanceDeckController.setTrackTemplate(template)
    }

    override fun setPerformanceThankYouTemplate(template: String) = with(host) {
        performanceDeckController.setThankYouTemplate(template)
    }

    override fun updatePerformanceCueMacro(cueId: String, label: String, message: String) = with(host) {
        performanceDeckController.updateCueMacro(cueId, label, message)
    }

    override fun thankPerformanceSupporter(noticeId: Long): Boolean = with(host) {
        performanceDeckController.thankSupporter(noticeId)
    }

    override fun triggerPerformanceCueMacro(cueId: String): Boolean = with(host) {
        performanceDeckController.triggerCueMacro(cueId)
    }

    override fun selectPerformanceBookmark(bookmarkId: String?) = with(host) {
        performanceDeckController.selectBookmark(bookmarkId)
    }

    override fun playPerformanceBookmarkLocally(bookmark: StreamBookmark): Boolean = with(host) {
        performanceDeckController.playBookmarkLocally(bookmark)
    }
}
