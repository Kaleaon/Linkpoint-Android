package app.linkpoint.viewer.world

import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.diagnostics.DiagnosticPickHit
import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.diagnostics.SceneDiagnosticsSnapshot
import app.linkpoint.core.diagnostics.TextureConsoleSnapshot
import app.linkpoint.core.env.AuroraRenderSettings
import app.linkpoint.core.env.WeatherFrame
import app.linkpoint.core.env.WeatherSettings
import app.linkpoint.core.parcel.BanLineMode
import app.linkpoint.core.scene.AssetBlacklistSnapshot
import app.linkpoint.core.scene.AvatarComplexityReport
import app.linkpoint.core.scene.AvatarPoseState
import app.linkpoint.core.scene.AvatarRenderOverride
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.CinematicLookComparisonState
import app.linkpoint.core.scene.CinematicLookSettings
import app.linkpoint.core.scene.GovernorDegradationPriority
import app.linkpoint.core.scene.LiveFacialOverride
import app.linkpoint.core.scene.MultiAvatarPoseState
import app.linkpoint.core.scene.ParticlePreviewOverride
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.ProceduralArrayGhostPreview
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.SitTargetGhostPreview
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WorldBeacon
import app.linkpoint.core.tools.RlvaVisionSphereState
import app.linkpoint.viewer.world.shared.GizmoHandleId
import app.linkpoint.viewer.world.shared.ProjectedGizmoState
import app.linkpoint.viewer.world.shared.ProjectedLookAtCrosshair
import app.linkpoint.viewer.world.shared.ProjectedPointAtBeam
import app.linkpoint.viewer.world.shared.ProjectedScriptErrorBadge
import app.linkpoint.viewer.world.shared.ProjectedWorldLabel
import app.linkpoint.viewer.world.shared.ViewportGizmoCallbacks
import app.linkpoint.viewer.world.shared.ViewportGizmoConfig
import com.google.android.filament.Engine
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

private val DefaultUnavailableVideoRecordingState: StateFlow<VideoRecordingSnapshot> =
    MutableStateFlow(VideoRecordingSnapshot()).asStateFlow()

private val DefaultEmptyHoverTargetState: StateFlow<ViewportHoverTarget?> =
    MutableStateFlow<ViewportHoverTarget?>(null).asStateFlow()

private val DefaultEmptyScriptErrorBadgesState: StateFlow<List<ProjectedScriptErrorBadge>> =
    MutableStateFlow<List<ProjectedScriptErrorBadge>>(emptyList()).asStateFlow()

private val DefaultEmptyLookAtCrosshairsState: StateFlow<List<ProjectedLookAtCrosshair>> =
    MutableStateFlow<List<ProjectedLookAtCrosshair>>(emptyList()).asStateFlow()

private val DefaultEmptyPointAtBeamsState: StateFlow<List<ProjectedPointAtBeam>> =
    MutableStateFlow<List<ProjectedPointAtBeam>>(emptyList()).asStateFlow()

private val DefaultInactiveGizmoState: StateFlow<ProjectedGizmoState> =
    MutableStateFlow(ProjectedGizmoState.INACTIVE).asStateFlow()

private val DefaultStudioLightThermalCapState: StateFlow<Boolean> =
    MutableStateFlow(false).asStateFlow()

private val DefaultLiveDofFocusDistanceState: StateFlow<Float> =
    MutableStateFlow(CinematicLookSettings.DEFAULT.dofFocusDistanceMeters).asStateFlow()

private val DefaultVisionSphere3dDepthActiveState: StateFlow<Boolean> =
    MutableStateFlow(false).asStateFlow()

private val DefaultGpuSkinningSupportedState: StateFlow<Boolean?> =
    MutableStateFlow<Boolean?>(null).asStateFlow()

/** Maps [FilamentBackendApi] to Filament's native [Engine.Backend]. */
fun FilamentBackendApi.toEngineBackend(): Engine.Backend = when (this) {
    FilamentBackendApi.VULKAN -> Engine.Backend.VULKAN
    FilamentBackendApi.OPENGL_ES -> Engine.Backend.OPENGL
}

/** Maps [FilamentBackendApi] to [MaterialTargetApi] for mobile material compilation. */
fun FilamentBackendApi.toMaterialTargetApi(): MaterialTargetApi = when (this) {
    FilamentBackendApi.VULKAN -> MaterialTargetApi.VULKAN
    FilamentBackendApi.OPENGL_ES -> MaterialTargetApi.OPENGL
}

/**
 * Shared contract implemented by both Linkpoint's Filament renderer ([WorldRenderer])
 * and the Lumiya-inspired OpenGL ES 3.0/2.0 renderer (`GlesWorldRenderer`).
 */
interface WorldRenderEngine :
    RenderMemoryTrimmable,
    GpuCacheInvalidatable {
    val backend: RenderEngineBackend
    val cameraRig: CameraRig
    var yaw: Float
    var pitch: Float
    var distance: Float
    var fovDegrees: Float

    var dynamicSkyIbl: Boolean
    var shadowDetail: Int
    var shadowResolutionScale: Float
    var glowOn: Boolean
    var antiAliasingMode: AntiAliasingMode
    var ssaoQuality: SsaoQuality
    var ssrEnabled: Boolean
    var basePresetLevel: Int
        get() = RenderSettingBounds.DEFAULT_BASE_PRESET_LEVEL
        set(_) {}
    var anisotropyLevel: Float
        get() = RenderSettingBounds.DEFAULT_ANISOTROPY_LEVEL
        set(_) {}
    var terrainTriplanarEnabled: Boolean
        get() = false
        set(_) {}
    var volumetricCloudsEnabled: Boolean
        get() = false
        set(_) {}
    var softShadowPcssEnabled: Boolean
        get() = false
        set(_) {}
    var effectsBudgetTier: EffectsBudgetTier
        get() = EffectsBudgetTier.DEFAULT
        set(_) {}

    /** Whether body-attached avatar point/spot lights (e.g. face lights) are rendered. */
    var renderAttachedLights: Boolean
        get() = RenderSettingBounds.DEFAULT_RENDER_ATTACHED_LIGHTS
        set(_) {}

    /** User local light cap (`-1` = Auto, `0` = Off, `1..24` = explicit cap). */
    var maxLocalLights: Int
        get() = RenderSettingBounds.MAX_LOCAL_LIGHTS_AUTO
        set(_) {}

    /**
     * Whether glTF 2.0 PBR prim/mesh materials and PBR terrain layers are active.
     * When false, renderers fall back cleanly to standard non-PBR legacy diffuse rendering.
     */
    var pbrMaterialsEnabled: Boolean
        get() = true
        set(_) {}

    /**
     * Whether glTF 2.0 PBR materials are auto-disabled because Filament is running on a Vulkan
     * driver below 1.2. Forces runtime avatar attachment PBR off without mutating saved preferences.
     */
    var pbrAutoDisabledForVulkan: Boolean
        get() = false
        set(_) {}

    /** Interior bounce-light level 0..2 (core/scene/InteriorLight.kt). */
    var bounceLightLevel: Int

    /** Adaptive exposure + filmic tonemap (core/scene/InteriorLight.kt). */
    var adaptiveExposureEnabled: Boolean
    var gpuSkinningEnabled: Boolean

    /**
     * Runtime hardware GPU bone skinning support reported by the active renderer, or `null`
     * while the graphics context has not yet been initialized.
     */
    val gpuSkinningSupportedState: StateFlow<Boolean?>
        get() = DefaultGpuSkinningSupportedState
    var stereoPreviewEnabled: Boolean
    var stereoHeadTrackingPaused: Boolean
    var drawDistanceMeters: Float
    var maxDrawnObjects: Int
    var lodFactor: Float

    /** Mirror of Second Life's `IgnoreFOVZoomForLODs` (`false` = scale mesh LOD by camera FOV zoom). */
    var ignoreFovZoomForLods: Boolean
        get() = false
        set(_) {}
    var avatarPhysicsDetail: Float
        get() = RenderSettingBounds.DEFAULT_AVATAR_PHYSICS_DETAIL
        set(_) {}
    var maxNonImpostorAvatars: Int
        get() = RenderSettingBounds.MAX_NON_IMPOSTOR_AVATARS_AUTO
        set(_) {}

    /** Independent avatar attachment mesh LOD factor (`0f` = Match World, `0.5f..4.0f` = override). */
    var avatarLodFactor: Float
        get() = RenderSettingBounds.DEFAULT_AVATAR_LOD_FACTOR
        set(_) {}

    /** Per-avatar PBR material policy (`MATCH_WORLD`, `FULL`, `BASE_COLOR_ONLY`, `OFF`). */
    var avatarPbrMaterialsMode: AvatarPbrMaterialsMode
        get() = AvatarPbrMaterialsMode.DEFAULT
        set(_) {}

    /** Remote avatar draw distance in meters (`0f` = Match World, `16f..512f` = cap). */
    var avatarDrawDistanceMeters: Float
        get() = RenderSettingBounds.DEFAULT_AVATAR_DRAW_DISTANCE_METERS
        set(_) {}

    /** Max rendered body attachments per remote avatar (`-1` = Auto, `0` = Unlimited, `1..64` = cap). */
    var maxAttachmentsPerAvatar: Int
        get() = RenderSettingBounds.MAX_ATTACHMENTS_PER_AVATAR_AUTO
        set(_) {}
    var dynamicResolutionEnabled: Boolean
    var batterySaverEnabled: Boolean
    var pictureInPictureMode: Boolean
    var vsyncMode: VSyncMode
    var frameRateCap: FrameRateCap
    var governorDegradationPriority: GovernorDegradationPriority
        get() = GovernorDegradationPriority.DEFAULT
        set(_) {}
    var hapticsEnabled: Boolean
    var predictiveTexturePreloadingEnabled: Boolean
    var backgroundWarmupEnabled: Boolean
    var pocketModeEnabled: Boolean
        get() = false
        set(_) {}
    var auroraSettings: AuroraRenderSettings
    var weatherSettings: WeatherSettings
    var cinematicLook: CinematicLookSettings
    var cinematicLookComparison: CinematicLookComparisonState
        get() = CinematicLookComparisonState.DEFAULT
        set(_) {}
    var avatarPoseState: AvatarPoseState

    /** Local-only multi-avatar bone pose and spatial alignment overrides keyed by avatar UUID. */
    var multiAvatarPoseState: MultiAvatarPoseState
        get() = MultiAvatarPoseState.EMPTY
        set(_) {}

    /** Ephemeral live camera facial overrides for the local avatar (isolated from [avatarPoseState]). */
    var selfLiveFaceOverrides: LiveFacialOverride

    /** Ephemeral per-avatar voice lip-sync overrides keyed by resident UUID. */
    var voiceLipSyncOverrides: Map<UUID, LiveFacialOverride>

    val latestWeatherFrame: WeatherFrame

    /**
     * When true, holds local world simulation clocks (`elapsedSeconds`, `envTimeSeconds`)
     * constant and pauses avatar animations, Animesh, flexi prims, texture animations,
     * water surfaces, weather, and particles while keeping camera controls, EEP lighting,
     * and post-processing interactive.
     */
    var freezeFrameEnabled: Boolean

    var activeBeacon: WorldBeacon?
    var cubemapPoseOverride: CameraPose?

    /**
     * Suspend until at least one post-sync frame has finished rendering for the active
     * [cubemapPoseOverride], or return `false` if [timeoutMs] elapses or the renderer stops.
     */
    suspend fun awaitCubemapFaceReady(
        timeoutMs: Long = app.linkpoint.viewer.world.shared.CubemapCaptureCoordinator.DEFAULT_FACE_READY_TIMEOUT_MS,
    ): Boolean
    var onCameraPoseUpdated: ((pose: CameraPose) -> Unit)?
    var onSpatialPoseUpdated: ((pose: CameraPose, avatarPos: Vec3) -> Unit)?
    var onWorldPick: ((PickHit) -> Unit)?
    var buildModeSelectionActive: Boolean
        get() = false
        set(_) {}
    var arrayGhostPreview: ProceduralArrayGhostPreview?
        get() = null
        set(_) {}
    var sitTargetGhostPreview: SitTargetGhostPreview?
        get() = null
        set(_) {}
    var particlePreviewOverride: ParticlePreviewOverride?
        get() = null
        set(_) {}
    var boxSelectModeEnabled: Boolean
        get() = false
        set(_) {}
    var onMarqueeRectChanged: ((app.linkpoint.viewer.world.shared.MarqueeSelectionRect?) -> Unit)?
        get() = null
        set(_) {}
    var onMarqueeSelectionResult: ((List<Long>) -> Unit)?
        get() = null
        set(_) {}
    var buildPickCandidateFilter: ((SimObject, Vec3) -> Boolean)?
        get() = null
        set(_) {}
    var buildSelectBySurrounding: Boolean
        get() = false
        set(_) {}
    var onBuildPickFilteredOut: ((PickHit) -> Unit)?
        get() = null
        set(_) {}
    var onStylusContextMenu: ((PickHit) -> Unit)?
        get() = null
        set(_) {}
    var doubleTapLandEnabled: Boolean
        get() = false
        set(_) {}
    var sharedMediaEnabled: Boolean
    var onWorldDoubleTap: ((Vec3) -> Unit)?
        get() = null
        set(_) {}
    var onWorldTerrainTap: ((Vec3) -> Unit)?
        get() = null
        set(_) {}
    var onWorldSecondaryPick: ((PickHit) -> Unit)?
        get() = null
        set(_) {}
    var onHudMediaPick: ((PickHit) -> Unit)?
        get() = null
        set(_) {}
    var onHudClickAction: ((PickHit, Int) -> Unit)?
        get() = null
        set(_) {}
    var diagnosticPickMode: Boolean
    var onDiagnosticPick: ((List<DiagnosticPickHit>) -> Unit)?
    var renderDebugFilter: RenderDebugFilter
    var selectedLocalIds: Set<Long>
        get() = emptySet()
        set(_) {}
    var parcelHighlightedLocalIds: Set<Long>
        get() = emptySet()
        set(_) {}
    var showHoverTextLabels: Boolean
    var showWorldHoverTextLabels: Boolean
        get() = showHoverTextLabels
        set(value) {
            showHoverTextLabels = value
        }
    var showHudHoverTextLabels: Boolean
        get() = showHoverTextLabels
        set(value) {
            showHoverTextLabels = value
        }
    var showAvatarNameplateLabels: Boolean
    var allowAvatarNameplateLabels: Boolean
    var avatarNameplateConfig: app.linkpoint.viewer.world.shared.AvatarNameplateRenderConfig
        get() = app.linkpoint.viewer.world.shared.AvatarNameplateRenderConfig.DEFAULT
        set(_) = Unit
    fun revealAvatarNameplate(avatarId: UUID, nowMs: Long = System.currentTimeMillis()) = Unit
    var showComplexityXRay: Boolean
        get() = false
        set(_) = Unit
    var showObjectBudgetXRay: Boolean
        get() = false
        set(_) = Unit
    var objectBudgetBadges: Map<Long, app.linkpoint.viewer.world.shared.ObjectBudgetBadgeData>
        get() = emptyMap()
        set(_) = Unit

    /** Thread-safe resident GPU bytes for texture [id], or `null` when not currently resident. */
    fun residentBytesForTexture(id: UUID): Long? = null
    var showLookAtCrosshairs: Boolean
        get() = false
        set(_) {}
    var showLookAtNames: Boolean
        get() = true
        set(_) {}
    var hideOwnLookAtCrosshair: Boolean
        get() = true
        set(_) {}
    var showLookAtLines: Boolean
        get() = false
        set(_) {}
    var showSelectionBeam: Boolean
        get() = true
        set(_) {}
    var showChatBubbleLabels: Boolean
    var allowChatBubbleLabels: Boolean
    var showObjectChatBubbleLabels: Boolean
    var chatBubbleOpacity: Float
    var chatBubbleFadeDurationMs: Long
    var showVoiceCaptionBubbles: Boolean
        get() = false
        set(_) {}
    var allowVoiceCaptionBubbles: Boolean
        get() = true
        set(_) {}
    var voiceCaptionInputs: Map<UUID, app.linkpoint.viewer.world.shared.ProjectedVoiceCaptionInput>
        get() = emptyMap()
        set(_) {}
    var showSpatialPinLabels: Boolean
        get() = true
        set(_) {}
    var spatialPins: List<app.linkpoint.core.scene.SpatialPin>
        get() = emptyList()
        set(_) {}
    var showPropertyLines: Boolean
        get() = false
        set(_) {}
    var showLandOwners: Boolean
        get() = false
        set(_) {}
    var banLineMode: BanLineMode
        get() = BanLineMode.HIDE
        set(_) {}
    val projectedWorldLabels: StateFlow<List<ProjectedWorldLabel>>
    val projectedScriptErrorBadges: StateFlow<List<ProjectedScriptErrorBadge>>
        get() = DefaultEmptyScriptErrorBadgesState
    val projectedLookAtCrosshairs: StateFlow<List<ProjectedLookAtCrosshair>>
        get() = DefaultEmptyLookAtCrosshairsState
    val projectedPointAtBeams: StateFlow<List<ProjectedPointAtBeam>>
        get() = DefaultEmptyPointAtBeamsState
    val projectedGizmoState: StateFlow<ProjectedGizmoState>
        get() = DefaultInactiveGizmoState
    val hoveredWorldTarget: StateFlow<ViewportHoverTarget?>
        get() = DefaultEmptyHoverTargetState

    fun configureGizmo(config: ViewportGizmoConfig) = Unit

    fun setGizmoCallbacks(callbacks: ViewportGizmoCallbacks?) = Unit

    fun onGizmoStylusHover(action: Int, xPx: Float, yPx: Float): GizmoHandleId? = null

    fun triggerTerrainReticleAction(sampleOverride: Boolean? = null): Boolean = false

    /**
     * True exactly while the renderer is reducing the client-only studio
     * light's effective intensity below the requested value for thermal
     * protection. Renderers without a studio light report false.
     */
    val studioLightThermalCapActive: StateFlow<Boolean>
        get() = DefaultStudioLightThermalCapState

    /**
     * Live resolved Depth of Field focus distance in meters (tracking the active camera target in
     * [app.linkpoint.core.scene.DofFocusMode.AUTO] or the locked/manual/tracked/rack distance otherwise).
     */
    val liveDofFocusDistanceMeters: StateFlow<Float>
        get() = DefaultLiveDofFocusDistanceState

    /** True while Phototools Tap Focus mode is intercepting single viewport taps for 3D DoF picking. */
    var tapFocusPickMode: Boolean
        get() = false
        set(_) {}

    /** Callback receiving 3D tap-to-focus raycast results on the main thread. */
    var onTapFocusPick: ((app.linkpoint.viewer.world.shared.DofTapFocusPickResult) -> Unit)?
        get() = null
        set(_) {}

    /** Whether RLVa enforcement is currently enabled for this viewport. */
    var rlvaEnabled: Boolean
        get() = false
        set(_) {}

    /** Active RLVa `@setsphere` / `@camdraw*` vision-sphere configuration for 3D depth-buffer rendering. */
    var rlvaVisionSphere: RlvaVisionSphereState
        get() = RlvaVisionSphereState.INACTIVE
        set(_) {}

    /**
     * True while the active 3D renderer is enforcing [rlvaVisionSphere] via a valid scene depth buffer.
     * When false, the Compose 2D fallback overlay automatically engages.
     */
    val visionSphere3dDepthActive: StateFlow<Boolean>
        get() = DefaultVisionSphere3dDepthActiveState

    val stats: WorldStats
    val isDisplayP3OutputActive: Boolean
        get() = false

    fun isHdrSnapshotEligible(
        batterySaverActive: Boolean = batterySaverEnabled,
        thermalProtectionActive: Boolean = false,
    ): Boolean = false

    suspend fun captureHdrLinearFrame(
        maxEdgePx: Int = 2048,
        timeoutMs: Long = 3_000L,
    ): HdrLinearFrame? = null

    /**
     * True when this renderer supports on-demand offscreen high-resolution Filament snapshot
     * rendering (`RenderTarget` + `Renderer.readPixels`). Returns `false` on GLES fallback.
     */
    fun isOffscreenSnapshotEligible(
        batterySaverActive: Boolean = batterySaverEnabled,
        thermalProtectionActive: Boolean = false,
    ): Boolean = false

    /**
     * Maximum safe offscreen snapshot edge dimension in pixels clamped by GPU texture limits and
     * device memory ceiling (`0` when unsupported).
     */
    fun resolveMaxOffscreenSnapshotDimensionPx(): Int = 0

    /**
     * Render one on-demand offscreen snapshot at `[width] x [height]` matching the main world
     * view's camera, EEP environment, color grading, tone mapping, anti-aliasing, and Phototools
     * post-processing settings. Returns `null` when unsupported, cancelled, or allocation fails.
     */
    suspend fun captureOffscreenSnapshotBitmap(
        width: Int,
        height: Int,
        preferredColorSpace: android.graphics.ColorSpace? = null,
        timeoutMs: Long = 5_000L,
    ): android.graphics.Bitmap? = null

    val supportsViewportVideoRecording: Boolean
        get() = false
    val videoRecordingState: StateFlow<VideoRecordingSnapshot>
        get() = DefaultUnavailableVideoRecordingState

    fun startVideoRecording(
        resolution: VideoResolution,
        metadata: SnapshotMetadata? = null,
        audioMode: VideoAudioMode = VideoAudioMode.WORLD_AUDIO,
        captureMode: app.linkpoint.core.scene.VideoCaptureMode = app.linkpoint.core.scene.VideoCaptureMode.VIDEO,
        timelapseConfig: app.linkpoint.core.scene.TimelapseConfig? = null,
        onTimelapseFrameEncoded: ((Int) -> Unit)? = null,
    ): Boolean = false

    fun stopVideoRecording(reason: VideoStopReason = VideoStopReason.USER_STOPPED) = Unit

    fun armReplayBuffer(
        resolution: VideoResolution,
        windowSeconds: Int = app.linkpoint.core.scene.VideoRecordingPolicy.DEFAULT_REPLAY_WINDOW_SECONDS,
        audioMode: VideoAudioMode = VideoAudioMode.WORLD_AUDIO,
    ): Boolean = false

    fun disarmReplayBuffer(reason: VideoStopReason = VideoStopReason.USER_STOPPED) = Unit

    fun saveReplayClip(metadata: SnapshotMetadata? = null): Boolean = false

    suspend fun extractTrailingReplayMp4(
        trailingDurationMs: Long = ViewportVideoRecorder.DEFAULT_MOTION_PHOTO_DURATION_MS,
    ): ReplayMicroVideoClip? = null

    val wornHuds: List<HudOption>
    val visibleHudIds: List<Long>
    val displayedHudId: Long?
    var hudEditLayoutMode: Boolean
    var hudLoupeModeEnabled: Boolean
        get() = false
        set(_) {}
    var onHudLoupeStart: ((xPx: Float, yPx: Float) -> Boolean)?
        get() = null
        set(_) {}
    var onHudLoupeMove: ((xPx: Float, yPx: Float) -> Unit)?
        get() = null
        set(_) {}
    var onHudLoupeCommit: ((xPx: Float, yPx: Float) -> Unit)?
        get() = null
        set(_) {}
    var onHudLoupeCancel: (() -> Unit)?
        get() = null
        set(_) {}
    fun commitHudLoupeTap(xPx: Float, yPx: Float): HudPickHit? = null
    var showHudsInMouselook: Boolean
    val hudScaleFactor: Float
    val hudOffsetX: Float
    val hudOffsetY: Float

    fun setVramBudgetMb(mb: Int)
    fun updateDeviceTier(tier: app.linkpoint.core.DeviceTier) = Unit
    override fun applyDeviceTier(tier: app.linkpoint.core.DeviceTier) = updateDeviceTier(tier)
    fun setAvatarComplexitySettings(
        maxArc: Int,
        overrides: Map<UUID, AvatarRenderOverride>,
        alwaysShowFriends: Boolean = false,
        friendIds: Set<UUID> = emptySet(),
    )
    fun setAssetBlacklist(snapshot: AssetBlacklistSnapshot)
    fun setGriefGuard(coordinator: app.linkpoint.core.scene.GriefGuardCoordinator?) = Unit
    fun setGriefPanicShieldActive(active: Boolean) = Unit
    fun setVisualComfortSettings(settings: app.linkpoint.core.scene.VisualComfortSettings) = Unit
    fun setSafeArrivalOverrideActive(active: Boolean) = Unit
    fun avatarComplexityOf(avatarId: UUID): AvatarComplexityReport?
    var onSelfComplexityUpdated: ((AvatarComplexityReport?) -> Unit)?
    fun selfComplexityReport(): AvatarComplexityReport?
    var onNearbyComplexityUpdated: ((Map<UUID, AvatarComplexityReport>) -> Unit)?
        get() = null
        set(_) = Unit
    fun nearbyComplexityReports(): Map<UUID, AvatarComplexityReport> = emptyMap()
    fun resetAvatarSkeleton(ownAvatarId: UUID? = null)

    fun updateRenderDebugFilter(transform: (RenderDebugFilter) -> RenderDebugFilter)
    fun resetRenderDebugFilter(preserveMouselookPref: Boolean = true)

    fun selectHud(id: Long?)
    fun setHudVisible(id: Long, visible: Boolean)
    fun toggleHudVisibility(id: Long)
    fun bringHudToFront(id: Long): Boolean = false
    fun showAllHuds()
    fun hideAllHuds()
    fun onRlvaRestrictionsChanged() = Unit
    fun onHudVisibilityPolicyChanged() = onRlvaRestrictionsChanged()
    fun suppressAllHudsTemporarily(): MultiHudState.HudVisibilitySnapshot = MultiHudState.HudVisibilitySnapshot(emptyList(), null)
    fun restoreTemporaryHudSuppression(snapshot: MultiHudState.HudVisibilitySnapshot) = Unit
    fun startEditingHud(id: Long)
    fun hudTransformFor(id: Long): HudLayoutTransform
    fun hudLayoutSnapshots(): Map<Long, HudLayoutTransform>
    fun adjustHudScale(delta: Float)
    fun nudgeHudOffset(deltaX: Float, deltaY: Float)
    fun nudgeCameraPitch(deltaRadians: Float)
    fun activateFocusedHudPrim(): Boolean
    fun resetHudLayout()
    fun setGlobalHudLayout(
        globalScale: Float,
        paddingH: Float,
        paddingTop: Float,
        paddingBottom: Float,
    ) = Unit
    fun restoreHudLayout(
        displayedHudId: Long?,
        scaleFactor: Float,
        offsetX: Float,
        offsetY: Float,
        visibleHudIds: List<Long> = listOfNotNull(displayedHudId),
        layouts: Map<Long, HudLayoutTransform> = emptyMap(),
        knownWornHudIds: List<Long> = emptyList(),
    )

    fun currentEyePosition(): Vec3
    fun pickCenter(): PickHit?
    fun pickAtScreen(xPx: Float, yPx: Float): PickHit? = null
    fun pickTerrainAtScreen(xPx: Float, yPx: Float): Vec3? = null
    fun pickHudLabelAtScreen(xPx: Float, yPx: Float): String? = null
    fun requestStylusContextPick(xPx: Float, yPx: Float): Boolean = false
    fun pickDiagnosticCenter(): Boolean
    fun captureSceneDiagnostics(
        includeMeshIntegrityCheck: Boolean = true,
        includeAllRegionObjects: Boolean = false,
    ): SceneDiagnosticsSnapshot

    fun attach(sv: WorldSurfaceView)

    /**
     * Cancel any in-flight 3D viewport touch, stylus, mouse, gizmo grab, HUD grab,
     * HUD loupe, or deferred single-tap gesture on the main thread.
     */
    fun cancelActiveTouchGestures() = Unit

    /**
     * Suppress or re-enable 3D viewport touch gesture routing on the main thread (for example,
     * while 2D HUD layout edit mode is active). Enabling suppression cancels any in-flight
     * gesture and ignores subsequent viewport touch sequences until cleared.
     */
    fun setViewportTouchSuppressed(suppressed: Boolean) = Unit

    /**
     * Cancel any in-flight hover pick, clear [hoveredWorldTarget], and reset the attached
     * [WorldSurfaceView] cursor state on the main thread.
     */
    fun clearViewportHover() = Unit

    /**
     * Suppress or re-enable 3D viewport mouse hover picking and cursor updates (for example,
     * while an overlay is open, in PiP, inactive, or in 2D HUD layout edit mode). Enabling
     * suppression also clears any active hover target and resets the cursor icon.
     */
    fun setViewportHoverSuppressed(suppressed: Boolean) = Unit

    /** True when this renderer supports presenting onto a secondary Android `Presentation` display. */
    val supportsExternalPresentationDisplay: Boolean
        get() = false

    /** True when this renderer supports transparent SwapChain + BlendMode.TRANSLUCENT camera passthrough. */
    val supportsCameraPassthrough: Boolean
        get() = false

    /** True when this renderer supports in-Filament ARCore 6DoF passthrough (hardware OpenGL ES + shared EGL context). */
    val supportsArCorePassthrough: Boolean
        get() = false

    /** Callback invoked on viewport tap-to-recenter while 2D CameraX Passthrough mode is active. */
    var onCameraPassthroughRecenter: (() -> Unit)?
        get() = null
        set(_) {}

    /** Enable or disable ARCore 6DoF passthrough rendering, surface anchoring, and HDR light estimation. */
    fun setArCorePassthroughConfig(
        enabled: Boolean,
        liveLightMatchEnabled: Boolean,
    ) = Unit

    /** Reset the current ARCore surface anchor, scale, and yaw offset. */
    fun resetArCoreAnchor() = Unit

    /** Callback invoked when ARCore tracking / anchoring state changes. */
    var onArCoreTrackingStatusChanged: ((ArCoreTrackingStatus) -> Unit)?
        get() = null
        set(_) {}

    /** Callback invoked when ARCore session creation or resume fails so UI can fall back to CameraX 2D. */
    var onArCoreSessionError: ((String) -> Unit)?
        get() = null
        set(_) {}

    /**
     * When true and an external presentation surface is attached and ready, skip redundant primary
     * 3D viewport rendering while the primary screen hosts the Touch Cockpit.
     */
    var externalDisplayOnlyMode: Boolean
        get() = false
        set(_) {}

    /**
     * Controls whether worn 3D Second Life HUD prims are composited on the external presentation
     * display (false = clean HUD-free theater output, true = HUD-visible demo projection).
     */
    var showWornHudsOnExternalDisplay: Boolean
        get() = false
        set(_) {}

    /** Attach a secondary `SurfaceView` hosted inside an `android.app.Presentation` window. */
    fun attachExternalDisplay(
        surfaceView: android.view.SurfaceView,
        display: android.view.Display? = null,
        onSurfaceReadyChanged: ((ready: Boolean, widthPx: Int, heightPx: Int) -> Unit)? = null,
    ) = Unit

    /** Detach the secondary external `Presentation` surface and tear down its SwapChain cleanly. */
    fun detachExternalDisplay() = Unit

    fun start()
    fun stop()
    fun trimMemory(aggressive: Boolean)
    override fun trimMemory(tier: MemoryTrimTier) = trimMemory(tier.isAggressive)

    /** Schedule GPU eviction of specific texture UUIDs on the owning render/GL thread. */
    fun evictTextures(ids: Collection<UUID>) = Unit

    /**
     * Thread-safe, bounded per-texture diagnostics snapshot combining GPU residency and active
     * streamer metadata for the live Texture Console without acquiring render-thread locks.
     */
    fun textureConsoleSnapshot(
        maxEntries: Int = TextureConsoleSnapshot.DEFAULT_MAX_ENTRIES,
    ): TextureConsoleSnapshot = TextureConsoleSnapshot.EMPTY

    /** Schedule GPU eviction of all synthetic Local Texture UUIDs on the owning render/GL thread. */
    fun evictLocalTextures() = Unit

    /** Schedule GPU eviction of specific mesh UUIDs (static & rigged) on the owning render/GL thread. */
    fun evictMeshes(ids: Collection<UUID>) = Unit

    /** Schedule GPU eviction of all synthetic Local Mesh UUIDs on the owning render/GL thread. */
    fun evictLocalMeshes() = Unit
    fun destroy()
}
