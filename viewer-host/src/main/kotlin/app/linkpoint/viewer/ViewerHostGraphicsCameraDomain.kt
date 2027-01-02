package app.linkpoint.viewer

import app.linkpoint.core.ViewerSession
import app.linkpoint.core.cache.CacheOverview
import app.linkpoint.core.diagnostics.MouselookSelfVisibility
import app.linkpoint.core.env.AuroraRenderSettings
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.parcel.BanLineMode
import app.linkpoint.core.scene.AvatarPoser
import app.linkpoint.core.scene.CameraBookmark
import app.linkpoint.core.scene.CameraFocusTarget
import app.linkpoint.core.scene.CameraRail
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.CameraSnapAngle
import app.linkpoint.core.scene.FlycamState
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.RlvaOwnerVerificationMode
import app.linkpoint.core.tools.RlvaTrustPolicy
import app.linkpoint.core.tools.RlvaTrustPreset
import app.linkpoint.viewer.data.*
import app.linkpoint.viewer.net.CellularDataSaverPreset
import app.linkpoint.viewer.world.ExternalPresentationPolicy
import app.linkpoint.viewer.world.ExternalPresentationState
import app.linkpoint.viewer.world.GraphicsPreset
import app.linkpoint.viewer.world.GraphicsPresetApplyScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet

interface ViewerHostGraphicsCameraDomain {
    val cellularDataSaverPreset: MutableStateFlow<CellularDataSaverPreset>
    fun publishSweepCacheOverview(overview: CacheOverview, sweepEpoch: Long)
    val cameraPassthroughTrimSignal: StateFlow<Long>
    val desktopCameraHudVisible: StateFlow<Boolean>
    val outboxReviewBannerVisible: MutableStateFlow<Boolean>
    val outboxReviewSheetOpen: MutableStateFlow<Boolean>
    val showHoverText: MutableStateFlow<Boolean>
    val hideLookAtFromOthers: MutableStateFlow<Boolean>
    val dontSendAnyLookAt: MutableStateFlow<Boolean>
    val showLookAtCrosshairs: MutableStateFlow<Boolean>
    val showLookAtNames: MutableStateFlow<Boolean>
    val hideOwnLookAtCrosshair: MutableStateFlow<Boolean>
    val showLookAtLines: MutableStateFlow<Boolean>
    val privatePointAtTarget: MutableStateFlow<Boolean>
    val showSelectionBeam: MutableStateFlow<Boolean>
    val adaptiveExposure: MutableStateFlow<Boolean>
    val stereoPreviewEnabled: MutableStateFlow<Boolean>
    val drawDistanceMeters: MutableStateFlow<Float>
    val progressiveDrawDistanceEnabled: MutableStateFlow<Boolean>
    val progressiveDrawDistanceIntervalSeconds: MutableStateFlow<Int>
    val progressiveDrawDistanceState: StateFlow<ProgressiveDrawDistanceState>
    val keepWorldSceneInBackground: MutableStateFlow<Boolean>
    val pictureInPictureEnabled: MutableStateFlow<Boolean>
    val radarAlertDrawDistance: MutableStateFlow<Boolean>
    fun hasRequestedCameraPermission(): Boolean
    fun markCameraPermissionRequested()
    val keepWifiOn: MutableStateFlow<Boolean>
    val preferredBrowserBehavior: MutableStateFlow<PreferredBrowserBehavior>
    val backgroundKeepaliveScheduler: BackgroundKeepaliveScheduler
    val backgroundKeepaliveExactAlarmState: StateFlow<BackgroundKeepaliveExactAlarmState>
    fun onBackgroundKeepaliveAlarmTriggered(onComplete: () -> Unit = {})
    fun syncBackgroundKeepalive()
    fun cancelBackgroundKeepalive()
    val externalPresentationState: StateFlow<ExternalPresentationState>
    fun updateExternalPresentationSurfaceReady(
        ready: Boolean,
        widthPx: Int = 0,
        heightPx: Int = 0,
    )
    fun onExternalPresentationDismissed(displayId: Int? = null)
    fun setPictureInPictureMode(inPip: Boolean)
    val hideSelfInMouselook: MutableStateFlow<Boolean>
    val showHudsInMouselook: MutableStateFlow<Boolean>
    val savedGraphicsPresets: MutableStateFlow<List<app.linkpoint.viewer.world.SavedGraphicsPreset>>
    val xrIpdMm: MutableStateFlow<Float>
    val xrHeadTrackingEnabled: MutableStateFlow<Boolean>
    val _handheldGyroEnabled: MutableStateFlow<Boolean>
    val handheldGyroEnabled: StateFlow<Boolean>
    val _disableCameraConstraints: MutableStateFlow<Boolean>
    val disableCameraConstraints: StateFlow<Boolean>
    val _flycamEnabled: MutableStateFlow<Boolean>
    val flycamEnabled: StateFlow<Boolean>
    val _flycamSpeedMetersPerSec: MutableStateFlow<Float>
    val flycamSpeedMetersPerSec: StateFlow<Float>
    val _flycamFeathering: MutableStateFlow<Float>
    val flycamFeathering: StateFlow<Float>
    val _flycamAutoLeveling: MutableStateFlow<Boolean>
    val flycamAutoLeveling: StateFlow<Boolean>
    val cameraBookmarks: MutableStateFlow<List<CameraBookmark>>
    val cameraRails: MutableStateFlow<List<app.linkpoint.core.scene.CameraRail>>
    val focusCameraTarget: MutableStateFlow<CameraFocusTarget?>
    val auroraSettings: MutableStateFlow<AuroraRenderSettings>
    val localHoverHeight: MutableStateFlow<Float>
    val phototoolsSkyState: MutableStateFlow<PhototoolsSkyState>
    val savedLookPresets: MutableStateFlow<List<app.linkpoint.core.scene.SavedLookPreset>>
    val unifiedVisualPresets: MutableStateFlow<List<UnifiedVisualPreset>>
    val activeUnifiedPresetId: MutableStateFlow<String?>
    val lastUnifiedPresetApplyResult: MutableStateFlow<UnifiedPresetApplyResult?>
    fun saveUnifiedVisualPreset(
        name: String,
        includeDomains: Set<UnifiedPresetDomain>,
        cameraRig: app.linkpoint.core.scene.CameraRig? = null,
    ): UnifiedVisualPreset?
    fun overwriteUnifiedVisualPreset(
        id: String,
        includeDomains: Set<UnifiedPresetDomain>,
        cameraRig: app.linkpoint.core.scene.CameraRig? = null,
    ): UnifiedVisualPreset?
    fun renameUnifiedVisualPreset(id: String, newName: String): Boolean
    fun deleteUnifiedVisualPreset(id: String)
    suspend fun applyUnifiedVisualPreset(
        preset: UnifiedVisualPreset,
        domains: Set<UnifiedPresetDomain> = preset.includedDomains,
        cameraRig: app.linkpoint.core.scene.CameraRig? = null,
        onCameraChanged: () -> Unit = {},
    ): UnifiedPresetApplyResult
    fun clearUnifiedPresetNotice()
    val customPosePresets: MutableStateFlow<List<app.linkpoint.core.scene.PosePreset>>
    val customGroupPosePresets: MutableStateFlow<List<app.linkpoint.core.scene.GroupPosePreset>>
    val pendingCameraPreset: MutableStateFlow<Pair<Long, String>?>
    fun savedCustomCameraSnap(): CameraSnapAngle?
    fun saveCustomCameraSnap(angle: CameraSnapAngle)
    fun handleNotificationDeepLink(deepLink: NotificationDeepLink)
    fun setAdaptiveExposure(on: Boolean)
    fun setShowHoverText(enabled: Boolean)
    fun setHideLookAtFromOthers(enabled: Boolean)
    fun setDontSendAnyLookAt(enabled: Boolean)
    fun setShowLookAtCrosshairs(enabled: Boolean)
    fun setShowLookAtNames(enabled: Boolean)
    fun setHideOwnLookAtCrosshair(enabled: Boolean)
    fun setShowLookAtLines(enabled: Boolean)
    fun setPrivatePointAtTarget(enabled: Boolean)
    fun setShowSelectionBeam(enabled: Boolean)
    fun setShowPropertyLines(enabled: Boolean)
    fun setShowLandOwners(enabled: Boolean)
    fun setBanLineMode(mode: BanLineMode)
    fun setRlvaTrustPreset(preset: RlvaTrustPreset)
    fun selectCrowdDietPreset(preset: CrowdDietPreset)
    fun setStereoPreviewEnabled(on: Boolean)
    fun setDrawDistanceMeters(meters: Float)
    fun setProgressiveDrawDistanceEnabled(enabled: Boolean)
    fun setProgressiveDrawDistanceIntervalSeconds(seconds: Int)
    fun resolveEffectiveDrawDistanceMeters(): Float
    fun setKeepWorldSceneInBackground(enabled: Boolean)
    fun setPictureInPictureEnabled(enabled: Boolean)
    fun setKeepWifiOn(on: Boolean)
    fun setPreferredBrowserBehavior(behavior: PreferredBrowserBehavior)
    fun setCellularDataSaverPreset(preset: CellularDataSaverPreset)
    fun setRadarAlertDrawDistance(on: Boolean)
    fun setAuroraGodRaysEnabled(enabled: Boolean)
    fun setAuroraGodRaysIntensity(intensity: Float)
    val pendingEepEditorSettingsItem: MutableStateFlow<InventoryItem?>
    val pendingOpenEepEditor: MutableStateFlow<Boolean>
    fun setMiniMapShowPropertyLines(enabled: Boolean)
    fun requestCameraPreset(presetKey: String)
    fun consumeCameraPreset(requestId: Long)
    fun setAuroraSkyForcePreview(preview: Boolean)
    fun setAuroraCloudsPaused(paused: Boolean)
    fun setAuroraFogDensityMultiplier(multiplier: Float)
    fun setAuroraAvatarLoadingSilhouetteMode(mode: app.linkpoint.core.env.AvatarLoadingSilhouetteMode)
    fun setLocalHoverHeight(zMeters: Float, syncImmediately: Boolean = false)
    fun applyGraphicsPreset(
        preset: GraphicsPreset,
        scope: GraphicsPresetApplyScope = GraphicsPresetApplyScope.ALL,
    )
    fun resetGraphicsToRecommended()
    fun saveGraphicsPreset(rawName: String): Boolean
    fun deleteSavedGraphicsPreset(name: String)
    fun setXrIpdMm(mm: Float)
    fun setXrHeadTrackingEnabled(on: Boolean)
    fun setHandheldGyroEnabled(on: Boolean)
    fun setDisableCameraConstraints(on: Boolean)
    fun setFlycamEnabled(on: Boolean)
    fun syncFlycamActive(active: Boolean)
    fun setFlycamSpeedMetersPerSec(speedMetersPerSec: Float)
    fun setFlycamFeathering(feathering: Float)
    fun setFlycamAutoLeveling(enabled: Boolean)
    fun setMouselookSelfVisibility(mode: MouselookSelfVisibility)
    fun setShowHudsInMouselook(enabled: Boolean)
    fun addCameraBookmark(bookmark: CameraBookmark)
    fun removeCameraBookmark(name: String)
    fun addCameraRail(rail: CameraRail)
    fun removeCameraRail(id: String)
    fun currentCameraEyePosition(): Vec3?
    fun setHudPerfOverlayScale(scale: Float)
    fun setHudDesktopCameraHudScale(scale: Float)
    fun applyHudPaddingPreset(preset: HudOverlayPaddingPreset)
    fun applyNavigationLayoutPreset(preset: NavigationLayoutPreset)
    fun setDesktopCameraHudVisible(visible: Boolean)
    fun toggleDesktopCameraHudVisible()
    fun setMouselookActive(active: Boolean)
    fun openOutboxReviewSheet()
    fun dismissOutboxReviewBanner()
    fun dismissOutboxReviewSheet()
    fun keepTryOnSession()
    fun keepAndFileTryOnSession()
}

internal class ViewerHostGraphicsCameraDomainImpl(
    private val runtime: ViewerHostRuntime,
) : ViewerHostGraphicsCameraDomain {
    private val host: ViewerHost get() = runtime.host
    private val _isInPictureInPictureMode get() = runtime._isInPictureInPictureMode
    private val app get() = runtime.app
    private val appInForeground get() = runtime.appInForeground
    private val banLineMode get() = runtime.banLineMode
    private val bugReporter get() = runtime.bugReporter
    private val cacheOverview get() = runtime.cacheOverview
    private val cacheOverviewLock get() = runtime.cacheOverviewLock
    private val cacheTopologyEpoch get() = runtime.cacheTopologyEpoch
    private val caches get() = runtime.caches
    private val displayPowerMonitor get() = runtime.displayPowerMonitor
    private val lifecycleTracker get() = runtime.lifecycleTracker
    private val mouselookSelfVisibility get() = runtime.mouselookSelfVisibility
    private val networkMonitor get() = runtime.networkMonitor
    private val prefs get() = runtime.prefs
    private val recommendedGraphicsPreset get() = runtime.recommendedGraphicsPreset
    private val scope get() = runtime.scope
    private val session get() = runtime.session
    private val showLandOwners get() = runtime.showLandOwners
    private val showPropertyLines get() = runtime.showPropertyLines

    /** User-selected Cellular Data Saver texture cap preset (`BALANCED` = 512 px, `STRICT` = 256 px). */
    override val cellularDataSaverPreset = MutableStateFlow(CellularDataSaverPreset.byKey(prefs.cellularDataSaverPresetKey))

    override fun publishSweepCacheOverview(overview: CacheOverview, sweepEpoch: Long) {
        with(host) {
            synchronized(cacheOverviewLock) {
                if (cacheTopologyEpoch.get() == sweepEpoch && overview.activeGridKey == caches.activeGridKey()) {
                    cacheOverview.value = overview
                }
            }
        }
    }

    internal val _cameraPassthroughTrimSignal = MutableStateFlow(0L)

    /** Monotonic signal incremented on [trimMemory] so active CameraX 2D passthrough pauses under memory pressure. */
    override val cameraPassthroughTrimSignal: StateFlow<Long> = _cameraPassthroughTrimSignal.asStateFlow()

    internal val _desktopCameraHudVisible = MutableStateFlow(prefs.hudShowDesktopCameraHud)

    override val desktopCameraHudVisible: StateFlow<Boolean> = _desktopCameraHudVisible.asStateFlow()

    override val outboxReviewBannerVisible = MutableStateFlow(false)

    override val outboxReviewSheetOpen = MutableStateFlow(false)

    internal val _aoMouselookActive = MutableStateFlow(false)

    /** Projected in-world `llSetText` object hover text overlay toggle (default on). */
    override val showHoverText = MutableStateFlow(prefs.showHoverText)

    /** Broadcast a neutral forward `(2.5, 0.0, 0.0)` LookAt target instead of live camera focus. */
    override val hideLookAtFromOthers = MutableStateFlow(prefs.hideLookAtFromOthers)

    /** Suppress all outgoing `ViewerEffect` `EffectLookAt` packets. */
    override val dontSendAnyLookAt = MutableStateFlow(prefs.dontSendAnyLookAt)

    /** Project nearby avatar LookAt targets as color-coded 2D crosshairs over the 3D viewport. */
    override val showLookAtCrosshairs = MutableStateFlow(prefs.showLookAtCrosshairs)

    /** Show resident names under projected LookAt crosshairs (gated by Privacy Shield and RLVa). */
    override val showLookAtNames = MutableStateFlow(prefs.showLookAtNames)

    /** Hide the resident's own LookAt crosshair reticle. */
    override val hideOwnLookAtCrosshair = MutableStateFlow(prefs.hideOwnLookAtCrosshair)

    /** Draw faint dashed sightlines from source avatars to their projected LookAt crosshairs. */
    override val showLookAtLines = MutableStateFlow(prefs.showLookAtLines)

    /** Suppress outgoing `ViewerEffect` `EffectPointAt` selection target hints (`PrivatePointAtTarget`). */
    override val privatePointAtTarget = MutableStateFlow(prefs.privatePointAtTarget)

    /** Render projected selection beams when editing or grabbing objects (`ShowSelectionBeam`). */
    override val showSelectionBeam = MutableStateFlow(prefs.showSelectionBeam)

    /** Adaptive exposure + filmic tonemap (Afterlight study; preset-driven). */
    override val adaptiveExposure = MutableStateFlow(prefs.adaptiveExposure)

    /** OpenXR-ready stereoscopic side-by-side preview toggle. */
    override val stereoPreviewEnabled = MutableStateFlow(prefs.stereoPreviewEnabled)

    /** 3D viewport draw distance in meters (64..256m). */
    override val drawDistanceMeters = MutableStateFlow(prefs.drawDistanceMeters)

    /** Opt-in progressive draw distance stepping after login and region arrival (default off). */
    override val progressiveDrawDistanceEnabled = MutableStateFlow(prefs.progressiveDrawDistanceEnabled)

    /** Interval in seconds between progressive draw distance doubling steps (5..30 s, default 20 s). */
    override val progressiveDrawDistanceIntervalSeconds = MutableStateFlow(prefs.progressiveDrawDistanceIntervalSeconds)

    /** Strictly in-memory progressive draw distance controller (never mutates persisted Prefs). */
    internal val progressiveDrawDistanceController = ProgressiveDrawDistanceController(
        scope = scope,
        onStateChanged = {
            with(host) {
                val effectiveDraw = resolveEffectiveDrawDistanceMeters()
                session.updateDrawDistance(effectiveDraw)
                currentActiveWorldRenderEngine()?.let { engine ->
                    engine.drawDistanceMeters = effectiveDraw
                }
            }
        },
    )

    override val progressiveDrawDistanceState: StateFlow<ProgressiveDrawDistanceState> =
        progressiveDrawDistanceController.state

    /** Keep the 3D World scene warm in background when swapping to Chat/IM/Map/More tabs. */
    override val keepWorldSceneInBackground = MutableStateFlow(prefs.keepWorldSceneInBackground)

    /** Opt-in Android Picture-in-Picture toggle (Settings → Graphics, default off). */
    override val pictureInPictureEnabled = MutableStateFlow(prefs.pictureInPictureEnabled)

    override val radarAlertDrawDistance = MutableStateFlow(prefs.radarAlertDrawDistance)

    override fun hasRequestedCameraPermission(): Boolean = with(host) {
        prefs.cameraPermissionRequested
    }

    override fun markCameraPermissionRequested() {
        with(host) {
            prefs.cameraPermissionRequested = true
        }
    }

    /** Hold a Wi-Fi lock while connected (`keep_wifi_on`, default on). */
    override val keepWifiOn = MutableStateFlow(prefs.keepWifiOn)

    /** Preferred browser mode for user-triggered external web links (`preferred_browser_behavior`). */
    override val preferredBrowserBehavior = MutableStateFlow(prefs.preferredBrowserBehavior)

    /** Drives bounded AlarmManager wakeup heartbeats while background-paused and online. */
    override val backgroundKeepaliveScheduler: BackgroundKeepaliveScheduler = createViewerHostBackgroundKeepaliveScheduler(runtime, this)

    /** Live exact-alarm capability and armed scheduling mode for background keepalives. */
    override val backgroundKeepaliveExactAlarmState: StateFlow<BackgroundKeepaliveExactAlarmState>
        get() = with(host) { backgroundKeepaliveScheduler.exactAlarmState }

    override fun onBackgroundKeepaliveAlarmTriggered(onComplete: () -> Unit) {
        with(host) {
            backgroundKeepaliveScheduler.onAlarmTriggered(onComplete)
        }
    }

    override fun syncBackgroundKeepalive() {
        with(host) {
            backgroundKeepaliveScheduler.sync()
        }
    }

    override fun cancelBackgroundKeepalive() {
        with(host) {
            backgroundKeepaliveScheduler.cancel()
        }
    }

    internal val _externalPresentationState = MutableStateFlow(
        ExternalPresentationState(availableDisplays = displayPowerMonitor.externalDisplays.value),
    )

    /** Live dual-display Presentation Theater Mode state observed by MainActivity and WorldScreen. */
    override val externalPresentationState: StateFlow<ExternalPresentationState> = _externalPresentationState.asStateFlow()

    override fun updateExternalPresentationSurfaceReady(
        ready: Boolean,
        widthPx: Int,
        heightPx: Int,
    ) {
        with(host) {
            _externalPresentationState.update { current ->
                ExternalPresentationPolicy.onSurfaceReadyChanged(current, ready, widthPx, heightPx)
            }
        }
    }

    override fun onExternalPresentationDismissed(displayId: Int?) {
        with(host) {
            _externalPresentationState.update { current ->
                ExternalPresentationPolicy.onPresentationDismissed(current, displayId)
            }
        }
    }

    /** Called from MainActivity.onPictureInPictureModeChanged() to sync PiP UI and AgentPause state. */
    override fun setPictureInPictureMode(inPip: Boolean) {
        with(host) {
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
    }

    /** Backward-compatible boolean flow; prefer [mouselookSelfVisibility]. */
    override val hideSelfInMouselook = MutableStateFlow(prefs.hideSelfInMouselook)

    /** Controls whether worn HUD attachments remain visible and interactive while in Mouselook. */
    override val showHudsInMouselook = MutableStateFlow(prefs.showHudsInMouselook)

    /** User-saved named Second Life–style graphics presets. */
    override val savedGraphicsPresets = MutableStateFlow(prefs.loadSavedGraphicsPresets())

    /** OpenXR interpupillary distance in millimeters (55..74 mm). */
    override val xrIpdMm = MutableStateFlow(prefs.xrIpdMm)

    /** Hardware IMU head tracking toggle for OpenXR / stereo mode. */
    override val xrHeadTrackingEnabled = MutableStateFlow(prefs.xrHeadTrackingEnabled)

    override val _handheldGyroEnabled = MutableStateFlow(prefs.handheldGyroEnabled)

    /** Hardware rotation-vector gyroscope look toggle for handheld mono mode (default off). */
    override val handheldGyroEnabled: StateFlow<Boolean> = _handheldGyroEnabled.asStateFlow()

    override val _disableCameraConstraints = MutableStateFlow(prefs.disableCameraConstraints)

    /** Expand camera zoom limit to 496m and bypass simulator constraint planes while preserving RLVa limits (default off). */
    override val disableCameraConstraints: StateFlow<Boolean> = _disableCameraConstraints.asStateFlow()

    override val _flycamEnabled = MutableStateFlow(false)

    /** Live 6DoF Flycam active toggle synchronized with the active [app.linkpoint.core.scene.CameraRig]. */
    override val flycamEnabled: StateFlow<Boolean> = _flycamEnabled.asStateFlow()

    override val _flycamSpeedMetersPerSec = MutableStateFlow(prefs.flycamSpeedMetersPerSec)

    /** Persisted Flycam linear flight speed in meters per second. */
    override val flycamSpeedMetersPerSec: StateFlow<Float> = _flycamSpeedMetersPerSec.asStateFlow()

    override val _flycamFeathering = MutableStateFlow(prefs.flycamFeathering)

    /** Persisted Flycam velocity damping / feathering in `[0.0, 1.0]`. */
    override val flycamFeathering: StateFlow<Float> = _flycamFeathering.asStateFlow()

    override val _flycamAutoLeveling = MutableStateFlow(prefs.flycamAutoLeveling)

    /** Persisted Flycam roll auto-leveling toggle. */
    override val flycamAutoLeveling: StateFlow<Boolean> = _flycamAutoLeveling.asStateFlow()

    /** Saved Phototools camera bookmarks (persisted in [Prefs], bounded to 50). */
    override val cameraBookmarks = MutableStateFlow<List<CameraBookmark>>(prefs.loadCameraBookmarks())

    override val cameraRails = MutableStateFlow<List<app.linkpoint.core.scene.CameraRail>>(prefs.loadCameraRails())

    /** One-shot camera focus target requested by Area Search or WorldActionSheet. */
    override val focusCameraTarget = MutableStateFlow<CameraFocusTarget?>(null)

    /** Aurora-Viewer shader, god-rays, sky-aurora, fog, bloom, and progressive streaming config. */
    override val auroraSettings = MutableStateFlow(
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
    override val localHoverHeight = MutableStateFlow(0f)

    internal val hoverSyncDebouncer = HoverSyncDebouncer.forSession(scope, session)

    /** Hoisted Phototools & Quick-Prefs sky preset and sun orientation state (persisted across restarts). */
    override val phototoolsSkyState = MutableStateFlow(prefs.loadPhototoolsSkyState())

    override val savedLookPresets = MutableStateFlow(prefs.loadSavedLookPresets())

    /** Unified Phototools scene presets linking EEP sky/weather, PostFX look, render quality, and optional camera pose. */
    override val unifiedVisualPresets = MutableStateFlow(prefs.loadUnifiedVisualPresets())
    override val activeUnifiedPresetId = MutableStateFlow<String?>(null)
    override val lastUnifiedPresetApplyResult = MutableStateFlow<UnifiedPresetApplyResult?>(null)

    override fun saveUnifiedVisualPreset(
        name: String,
        includeDomains: Set<UnifiedPresetDomain>,
        cameraRig: app.linkpoint.core.scene.CameraRig?,
    ): UnifiedVisualPreset? = with(host) {
        auroraWeather.saveUnifiedVisualPreset(name, includeDomains, cameraRig)
    }

    override fun overwriteUnifiedVisualPreset(
        id: String,
        includeDomains: Set<UnifiedPresetDomain>,
        cameraRig: app.linkpoint.core.scene.CameraRig?,
    ): UnifiedVisualPreset? = with(host) {
        auroraWeather.overwriteUnifiedVisualPreset(id, includeDomains, cameraRig)
    }

    override fun renameUnifiedVisualPreset(id: String, newName: String): Boolean = with(host) {
        auroraWeather.renameUnifiedVisualPreset(id, newName)
    }

    override fun deleteUnifiedVisualPreset(id: String) = with(host) {
        auroraWeather.deleteUnifiedVisualPreset(id)
    }

    override suspend fun applyUnifiedVisualPreset(
        preset: UnifiedVisualPreset,
        domains: Set<UnifiedPresetDomain>,
        cameraRig: app.linkpoint.core.scene.CameraRig?,
        onCameraChanged: () -> Unit,
    ): UnifiedPresetApplyResult = with(host) {
        auroraWeather.applyUnifiedVisualPreset(preset, domains, cameraRig, onCameraChanged)
    }

    override fun clearUnifiedPresetNotice() = with(host) {
        auroraWeather.clearUnifiedPresetNotice()
    }

    override val customPosePresets = MutableStateFlow(AvatarPoser.parsePresets(prefs.savedPosePresetsJson))

    override val customGroupPosePresets = MutableStateFlow(AvatarPoser.parseGroupPresets(prefs.savedGroupPosePresetsJson))

    /** One-shot camera preset request triggered by MCP agents (`requestId to presetKey`). */
    override val pendingCameraPreset = MutableStateFlow<Pair<Long, String>?>(null)

    override fun savedCustomCameraSnap(): CameraSnapAngle? = with(host) {
        CameraSnapAngle.parse(prefs.customCameraSnapRaw)
    }

    override fun saveCustomCameraSnap(angle: CameraSnapAngle) {
        with(host) {
            prefs.customCameraSnapRaw = angle.serialize()
        }
    }

    /** Routes a tapped background notification deep link to the target chat thread or drawer. */
    override fun handleNotificationDeepLink(deepLink: NotificationDeepLink) = with(host) {
        if (isGuestHandoffActive) return@with
        handleNotificationDeepLinkImpl(deepLink)
    }

    override fun setAdaptiveExposure(on: Boolean) {
        with(host) {
            prefs.adaptiveExposure = on
            adaptiveExposure.value = on
        }
    }

    override fun setShowHoverText(enabled: Boolean) {
        with(host) {
            prefs.showHoverText = enabled
            showHoverText.value = enabled
        }
    }

    override fun setHideLookAtFromOthers(enabled: Boolean) {
        with(host) {
            prefs.hideLookAtFromOthers = enabled
            hideLookAtFromOthers.value = enabled
            syncLookAtPrivacyToSession()
        }
    }

    override fun setDontSendAnyLookAt(enabled: Boolean) {
        with(host) {
            prefs.dontSendAnyLookAt = enabled
            dontSendAnyLookAt.value = enabled
            syncLookAtPrivacyToSession()
        }
    }

    override fun setShowLookAtCrosshairs(enabled: Boolean) {
        with(host) {
            prefs.showLookAtCrosshairs = enabled
            showLookAtCrosshairs.value = enabled
        }
    }

    override fun setShowLookAtNames(enabled: Boolean) {
        with(host) {
            prefs.showLookAtNames = enabled
            showLookAtNames.value = enabled
        }
    }

    override fun setHideOwnLookAtCrosshair(enabled: Boolean) {
        with(host) {
            prefs.hideOwnLookAtCrosshair = enabled
            hideOwnLookAtCrosshair.value = enabled
        }
    }

    override fun setShowLookAtLines(enabled: Boolean) {
        with(host) {
            prefs.showLookAtLines = enabled
            showLookAtLines.value = enabled
        }
    }

    override fun setPrivatePointAtTarget(enabled: Boolean) {
        with(host) {
            prefs.privatePointAtTarget = enabled
            privatePointAtTarget.value = enabled
            syncLookAtPrivacyToSession()
        }
    }

    override fun setShowSelectionBeam(enabled: Boolean) {
        with(host) {
            prefs.showSelectionBeam = enabled
            showSelectionBeam.value = enabled
        }
    }

    override fun setShowPropertyLines(enabled: Boolean) {
        with(host) {
            prefs.showPropertyLines = enabled
            showPropertyLines.value = enabled
            renderDebugFilter.value = renderDebugFilter.value.copy(showPropertyLines = enabled)
        }
    }

    override fun setShowLandOwners(enabled: Boolean) {
        with(host) {
            prefs.showLandOwners = enabled
            showLandOwners.value = enabled
            renderDebugFilter.value = renderDebugFilter.value.copy(showLandOwners = enabled)
        }
    }

    override fun setBanLineMode(mode: BanLineMode) {
        with(host) {
            prefs.banLineMode = mode
            banLineMode.value = mode
            renderDebugFilter.value = renderDebugFilter.value.copy(banLineMode = mode)
        }
    }

    override fun setRlvaTrustPreset(preset: RlvaTrustPreset) {
        with(host) {
            val policy = RlvaTrustPolicy.forPreset(preset)
            setRlvaTrustPolicy(policy)
            when (preset) {
                RlvaTrustPreset.STRICT_OWNER_ONLY -> setRlvaOwnerVerificationMode(RlvaOwnerVerificationMode.OWNER_ONLY)
                RlvaTrustPreset.ROLEPLAY_RELAY -> setRlvaOwnerVerificationMode(RlvaOwnerVerificationMode.TRUSTED_OWNERS)
                RlvaTrustPreset.FURNITURE_SAFE, RlvaTrustPreset.CUSTOM -> Unit
            }
        }
    }

    override fun selectCrowdDietPreset(preset: CrowdDietPreset) {
        with(host) {
            crowdDietController.selectPreset(preset)
        }
    }

    override fun setStereoPreviewEnabled(on: Boolean) {
        with(host) {
            prefs.stereoPreviewEnabled = on
            stereoPreviewEnabled.value = on
        }
    }

    override fun setDrawDistanceMeters(meters: Float) {
        with(host) {
            prefs.drawDistanceMeters = meters
            drawDistanceMeters.value = prefs.drawDistanceMeters
            progressiveDrawDistanceController.cancel()
        }
    }

    override fun setProgressiveDrawDistanceEnabled(enabled: Boolean) {
        with(host) {
            prefs.progressiveDrawDistanceEnabled = enabled
            progressiveDrawDistanceEnabled.value = enabled
            if (!enabled) {
                progressiveDrawDistanceController.cancel()
            }
        }
    }

    override fun setProgressiveDrawDistanceIntervalSeconds(seconds: Int) {
        with(host) {
            prefs.progressiveDrawDistanceIntervalSeconds = seconds
            progressiveDrawDistanceIntervalSeconds.value = prefs.progressiveDrawDistanceIntervalSeconds
        }
    }

    override fun resolveEffectiveDrawDistanceMeters(): Float = with(host) {
        resolveEffectiveDrawDistanceMeters(
            savedDrawDistanceMeters = drawDistanceMeters.value,
            safeArrivalState = safeArrivalOverrideState.value,
            progressiveState = progressiveDrawDistanceState.value,
        )
    }

    override fun setKeepWorldSceneInBackground(enabled: Boolean) {
        with(host) {
            prefs.keepWorldSceneInBackground = enabled
            keepWorldSceneInBackground.value = enabled
            if (enabled) {
                cancelBackgroundWorldTeardown()
            } else if (!appInForeground.value) {
                scheduleBackgroundWorldTeardown()
            }
        }
    }

    override fun setPictureInPictureEnabled(enabled: Boolean) {
        with(host) {
            prefs.pictureInPictureEnabled = enabled
            pictureInPictureEnabled.value = enabled
        }
    }

    override fun setKeepWifiOn(on: Boolean) {
        with(host) {
            prefs.keepWifiOn = on
            keepWifiOn.value = on
            syncPowerWifiLock(keepWifi = on)
        }
    }

    override fun setPreferredBrowserBehavior(behavior: PreferredBrowserBehavior) {
        with(host) {
            prefs.preferredBrowserBehavior = behavior
            preferredBrowserBehavior.value = behavior
        }
    }

    override fun setCellularDataSaverPreset(preset: CellularDataSaverPreset) {
        with(host) {
            prefs.cellularDataSaverPresetKey = preset.key
            cellularDataSaverPreset.value = preset
            syncCellularDataSaverRuntime()
        }
    }

    override fun setRadarAlertDrawDistance(on: Boolean) {
        with(host) {
            prefs.radarAlertDrawDistance = on
            radarAlertDrawDistance.value = on
        }
    }

    override fun setAuroraGodRaysEnabled(enabled: Boolean) {
        with(host) {
            if (rlvaEnabled.value && !session.rlva.canSetEnvironment()) return
            prefs.auroraGodRaysEnabled = enabled
            auroraSettings.update { it.copy(godRaysEnabled = enabled).normalized() }
        }
    }

    override fun setAuroraGodRaysIntensity(intensity: Float) {
        with(host) {
            if (rlvaEnabled.value && !session.rlva.canSetEnvironment()) return
            val clamped = intensity.coerceIn(0f, 1f)
            prefs.auroraGodRaysIntensity = clamped
            auroraSettings.update { it.copy(godRaysIntensity = clamped).normalized() }
        }
    }

    override val pendingEepEditorSettingsItem = MutableStateFlow<InventoryItem?>(null)

    override val pendingOpenEepEditor = MutableStateFlow(false)

    override fun setMiniMapShowPropertyLines(enabled: Boolean) {
        with(host) {
            prefs.miniMapShowPropertyLines = enabled
            miniMapState.update { it.copy(showPropertyLines = enabled) }
        }
    }

    override fun requestCameraPreset(presetKey: String) {
        with(host) {
            val mouselookForced = session.rlva.maxCameraDistanceMeters()?.let {
                it <= CameraRig.MOUSELOOK_LOCK_MAX_DISTANCE
            } == true
            if (mouselookForced) return
            pendingCameraPreset.value = System.nanoTime() to presetKey
        }
    }

    override fun consumeCameraPreset(requestId: Long) {
        with(host) {
            if (pendingCameraPreset.value?.first == requestId) {
                pendingCameraPreset.value = null
            }
        }
    }

    override fun setAuroraSkyForcePreview(preview: Boolean) {
        with(host) {
            if (rlvaEnabled.value && !session.rlva.canSetEnvironment()) return
            auroraSettings.update { it.copy(skyAuroraForcePreview = preview).normalized() }
        }
    }

    override fun setAuroraCloudsPaused(paused: Boolean) {
        with(host) {
            if (rlvaEnabled.value && !session.rlva.canSetEnvironment()) return
            auroraSettings.update { it.copy(cloudsPaused = paused).normalized() }
        }
    }

    override fun setAuroraFogDensityMultiplier(multiplier: Float) {
        with(host) {
            if (rlvaEnabled.value && !session.rlva.canSetEnvironment()) return
            val clamped = multiplier.coerceIn(0f, 2f)
            prefs.auroraFogDensityMultiplier = clamped
            auroraSettings.update { it.copy(fogDensityMultiplier = clamped).normalized() }
        }
    }

    override fun setAuroraAvatarLoadingSilhouetteMode(mode: app.linkpoint.core.env.AvatarLoadingSilhouetteMode) {
        with(host) {
            prefs.auroraAvatarLoadingSilhouetteMode = mode
            auroraSettings.update { it.copy(avatarLoadingSilhouetteMode = mode).normalized() }
        }
    }

    override fun setLocalHoverHeight(zMeters: Float, syncImmediately: Boolean) {
        with(host) {
            val raw = if (zMeters.isFinite()) zMeters.coerceIn(ViewerSession.MIN_HOVER_HEIGHT, ViewerSession.MAX_HOVER_HEIGHT) else 0f
            val clamped = if (kotlin.math.abs(raw) < 0.004f) 0f else raw
            localHoverHeight.value = clamped
            session.selfId?.let { prefs.setAvatarHoverHeight(it, clamped) }
            session.setLocalHoverHeight(clamped, syncToGrid = syncImmediately)
            hoverSyncDebouncer.schedule(clamped, syncImmediately)
        }
    }

    override fun applyGraphicsPreset(
        preset: GraphicsPreset,
        scope: GraphicsPresetApplyScope,
    ) {
        with(host) {
            applyGraphicsSnapshot(preset.toSnapshot(), scope = scope)
        }
    }

    override fun resetGraphicsToRecommended() {
        with(host) {
            applyGraphicsPreset(recommendedGraphicsPreset, scope = GraphicsPresetApplyScope.ALL)
        }
    }

    override fun saveGraphicsPreset(rawName: String): Boolean = with(host) {
        saveGraphicsPresetImpl(rawName)
    }

    override fun deleteSavedGraphicsPreset(name: String) = with(host) {
        deleteSavedGraphicsPresetImpl(name)
    }

    override fun setXrIpdMm(mm: Float) {
        with(host) {
            prefs.xrIpdMm = mm
            xrIpdMm.value = prefs.xrIpdMm
        }
    }

    override fun setXrHeadTrackingEnabled(on: Boolean) {
        with(host) {
            prefs.xrHeadTrackingEnabled = on
            xrHeadTrackingEnabled.value = on
        }
    }

    override fun setHandheldGyroEnabled(on: Boolean) {
        with(host) {
            prefs.handheldGyroEnabled = on
            _handheldGyroEnabled.value = on
        }
    }

    override fun setDisableCameraConstraints(on: Boolean) {
        with(host) {
            prefs.disableCameraConstraints = on
            _disableCameraConstraints.value = on
        }
    }

    override fun setFlycamEnabled(on: Boolean) {
        with(host) {
            _flycamEnabled.value = on
        }
    }

    override fun syncFlycamActive(active: Boolean) {
        with(host) {
            if (_flycamEnabled.value != active) {
                _flycamEnabled.value = active
            }
        }
    }

    override fun setFlycamSpeedMetersPerSec(speedMetersPerSec: Float) {
        with(host) {
            val clamped = if (speedMetersPerSec.isFinite()) {
                speedMetersPerSec.coerceIn(
                    FlycamState.MIN_SPEED_METERS_PER_SEC,
                    FlycamState.MAX_SPEED_METERS_PER_SEC,
                )
            } else {
                FlycamState.DEFAULT_SPEED_METERS_PER_SEC
            }
            prefs.flycamSpeedMetersPerSec = clamped
            _flycamSpeedMetersPerSec.value = clamped
        }
    }

    override fun setFlycamFeathering(feathering: Float) {
        with(host) {
            val clamped = if (feathering.isFinite()) {
                feathering.coerceIn(
                    FlycamState.MIN_FEATHERING,
                    FlycamState.MAX_FEATHERING,
                )
            } else {
                FlycamState.DEFAULT_FEATHERING
            }
            prefs.flycamFeathering = clamped
            _flycamFeathering.value = clamped
        }
    }

    override fun setFlycamAutoLeveling(enabled: Boolean) {
        with(host) {
            prefs.flycamAutoLeveling = enabled
            _flycamAutoLeveling.value = enabled
        }
    }

    override fun setMouselookSelfVisibility(mode: MouselookSelfVisibility) {
        with(host) {
            prefs.mouselookSelfVisibility = mode
            mouselookSelfVisibility.value = mode
            hideSelfInMouselook.value = mode != MouselookSelfVisibility.SHOW_ALL
            renderDebugFilter.value = renderDebugFilter.value.copy(mouselookSelfVisibility = mode)
        }
    }

    override fun setShowHudsInMouselook(enabled: Boolean) {
        with(host) {
            prefs.showHudsInMouselook = enabled
            showHudsInMouselook.value = enabled
        }
    }

    override fun addCameraBookmark(bookmark: CameraBookmark) {
        with(host) {
            val updated = cameraBookmarks.updateAndGet { list ->
                CameraBookmarkCodec.addOrReplace(list, bookmark)
            }
            prefs.saveCameraBookmarks(updated)
        }
    }

    override fun removeCameraBookmark(name: String) {
        with(host) {
            val updated = cameraBookmarks.updateAndGet { list ->
                list.filterNot { it.name == name }
            }
            prefs.saveCameraBookmarks(updated)
        }
    }

    override fun addCameraRail(rail: CameraRail) {
        with(host) {
            if (!rail.isValid) return
            val updated = cameraRails.updateAndGet { list ->
                val filtered = list.filterNot { it.id == rail.id }
                (filtered + rail).takeLast(CameraRail.MAX_SAVED_RAILS)
            }
            prefs.saveCameraRails(updated)
        }
    }

    override fun removeCameraRail(id: String) {
        with(host) {
            val updated = cameraRails.updateAndGet { list ->
                list.filterNot { it.id == id }
            }
            prefs.saveCameraRails(updated)
        }
    }

    /** Returns the active 3D renderer's current camera eye position in region coordinates, or `null` if unavailable. */
    override fun currentCameraEyePosition(): Vec3? = with(host) {
        activeRenderEngineRegistry.currentCameraEyePosition()
    }

    override fun setHudPerfOverlayScale(scale: Float) = with(host) {
        updateHudOverlayLayoutSettings { it.copy(perfOverlayScale = scale) }
    }

    override fun setHudDesktopCameraHudScale(scale: Float) = with(host) {
        updateHudOverlayLayoutSettings { it.copy(desktopCameraHudScale = scale) }
    }

    override fun applyHudPaddingPreset(preset: HudOverlayPaddingPreset) = with(host) {
        updateHudOverlayLayoutSettings { it.withPreset(preset) }
    }

    override fun applyNavigationLayoutPreset(preset: NavigationLayoutPreset) = with(host) {
        updateNavigationLayoutSettings { it.withPreset(preset) }
    }

    override fun setDesktopCameraHudVisible(visible: Boolean) = with(host) {
        setDesktopCameraHudVisibleImpl(visible)
    }

    override fun toggleDesktopCameraHudVisible() = with(host) {
        setDesktopCameraHudVisible(!_desktopCameraHudVisible.value)
    }

    // ---- Built-In Client-Side Animation Overrider (AO) -----------------------------------------
    override fun setMouselookActive(active: Boolean) = with(host) {
        setMouselookActiveImpl(active)
    }

    override fun openOutboxReviewSheet() = with(host) {
        openOutboxReviewSheetImpl()
    }

    override fun dismissOutboxReviewBanner() = with(host) {
        dismissOutboxReviewBannerImpl()
    }

    override fun dismissOutboxReviewSheet() = with(host) {
        dismissOutboxReviewSheetImpl()
    }

    /** Keep the currently worn demo items and clear the in-memory try-on baseline. */
    override fun keepTryOnSession() = with(host) {
        keepTryOnSessionImpl()
    }

    /** Keep the currently worn demo items and open the wardrobe filing handoff for tried folders. */
    override fun keepAndFileTryOnSession() = with(host) {
        keepAndFileTryOnSessionImpl()
    }
}
