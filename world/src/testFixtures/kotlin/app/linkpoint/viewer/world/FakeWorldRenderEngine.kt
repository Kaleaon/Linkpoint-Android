package app.linkpoint.viewer.world

import app.linkpoint.core.diagnostics.DiagnosticPickHit
import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.diagnostics.SceneDiagnosticsSnapshot
import app.linkpoint.core.env.AuroraRenderSettings
import app.linkpoint.core.env.WeatherFrame
import app.linkpoint.core.env.WeatherSettings
import app.linkpoint.core.scene.AssetBlacklistSnapshot
import app.linkpoint.core.scene.AvatarComplexityReport
import app.linkpoint.core.scene.AvatarPoseState
import app.linkpoint.core.scene.AvatarRenderOverride
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.CinematicLookComparisonState
import app.linkpoint.core.scene.CinematicLookSettings
import app.linkpoint.core.scene.LiveFacialOverride
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WorldBeacon
import app.linkpoint.viewer.world.shared.ProjectedWorldLabel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.UUID

/**
 * Shared test double implementing all abstract members of [WorldRenderEngine] with safe defaults.
 *
 * Subclass this fake in unit tests and override only the specific methods or properties under test
 * so interface additions only require updating this single file while preserving compile-time
 * exhaustiveness on production renderers ([WorldRenderer] and `GlesWorldRenderer`).
 */
open class FakeWorldRenderEngine(
    override val backend: RenderEngineBackend = RenderEngineBackend.FILAMENT,
) : WorldRenderEngine {
    override val cameraRig: CameraRig = CameraRig()
    override var yaw: Float = 0f
    override var pitch: Float = 0f
    override var distance: Float = 5f
    override var fovDegrees: Float = 60f
    override var dynamicSkyIbl: Boolean = true
    override var shadowDetail: Int = 1
    override var shadowResolutionScale: Float = 1f
    override var glowOn: Boolean = true
    override var antiAliasingMode: AntiAliasingMode = AntiAliasingMode.DEFAULT
    override var ssaoQuality: SsaoQuality = SsaoQuality.DEFAULT
    override var ssrEnabled: Boolean = false
    override var bounceLightLevel: Int = 0
    override var adaptiveExposureEnabled: Boolean = false
    override var gpuSkinningEnabled: Boolean = true
    override var stereoPreviewEnabled: Boolean = false
    override var stereoHeadTrackingPaused: Boolean = false
    override var drawDistanceMeters: Float = 128f
    override var maxDrawnObjects: Int = 500
    override var lodFactor: Float = 1f
    override var ignoreFovZoomForLods: Boolean = false
    override var avatarPhysicsDetail: Float = RenderSettingBounds.DEFAULT_AVATAR_PHYSICS_DETAIL
    override var maxNonImpostorAvatars: Int = RenderSettingBounds.MAX_NON_IMPOSTOR_AVATARS_AUTO
    override var avatarLodFactor: Float = RenderSettingBounds.DEFAULT_AVATAR_LOD_FACTOR
    override var pbrAutoDisabledForVulkan: Boolean = false
    override var avatarPbrMaterialsMode: AvatarPbrMaterialsMode = AvatarPbrMaterialsMode.DEFAULT
    override var avatarDrawDistanceMeters: Float = RenderSettingBounds.DEFAULT_AVATAR_DRAW_DISTANCE_METERS
    override var maxAttachmentsPerAvatar: Int = RenderSettingBounds.MAX_ATTACHMENTS_PER_AVATAR_AUTO
    override var renderAttachedLights: Boolean = RenderSettingBounds.DEFAULT_RENDER_ATTACHED_LIGHTS
    override var maxLocalLights: Int = RenderSettingBounds.MAX_LOCAL_LIGHTS_AUTO
    override var dynamicResolutionEnabled: Boolean = true
    override var batterySaverEnabled: Boolean = false
    override var pictureInPictureMode: Boolean = false
    override var vsyncMode: VSyncMode = VSyncMode.DEFAULT
    override var frameRateCap: FrameRateCap = FrameRateCap.DEFAULT
    override var governorDegradationPriority: app.linkpoint.core.scene.GovernorDegradationPriority =
        app.linkpoint.core.scene.GovernorDegradationPriority.DEFAULT
    override var hapticsEnabled: Boolean = true
    override var sharedMediaEnabled: Boolean = true
    override var predictiveTexturePreloadingEnabled: Boolean = true
    override var backgroundWarmupEnabled: Boolean = true
    override var auroraSettings: AuroraRenderSettings = AuroraRenderSettings.DEFAULT
    override var weatherSettings: WeatherSettings = WeatherSettings.DEFAULT
    override var cinematicLook: CinematicLookSettings = CinematicLookSettings.DEFAULT
    override var cinematicLookComparison: CinematicLookComparisonState = CinematicLookComparisonState.DEFAULT
    override var avatarPoseState: AvatarPoseState = AvatarPoseState.INACTIVE
    override var multiAvatarPoseState: app.linkpoint.core.scene.MultiAvatarPoseState =
        app.linkpoint.core.scene.MultiAvatarPoseState.EMPTY
    override var selfLiveFaceOverrides: LiveFacialOverride = LiveFacialOverride.EMPTY
    override var voiceLipSyncOverrides: Map<UUID, LiveFacialOverride> = emptyMap()
    override val latestWeatherFrame: WeatherFrame = WeatherFrame.CLEAR
    override var freezeFrameEnabled: Boolean = false
    override var activeBeacon: WorldBeacon? = null
    override var cubemapPoseOverride: CameraPose? = null
    override suspend fun awaitCubemapFaceReady(timeoutMs: Long): Boolean = cubemapPoseOverride != null
    override var onCameraPoseUpdated: ((pose: CameraPose) -> Unit)? = null
    override var onSpatialPoseUpdated: ((pose: CameraPose, avatarPos: Vec3) -> Unit)? = null
    override var onWorldPick: ((PickHit) -> Unit)? = null
    override var onWorldTerrainTap: ((Vec3) -> Unit)? = null
    override var buildModeSelectionActive: Boolean = false
    override var onHudMediaPick: ((PickHit) -> Unit)? = null
    override var onHudClickAction: ((PickHit, Int) -> Unit)? = null
    override var diagnosticPickMode: Boolean = false
    override var onDiagnosticPick: ((List<DiagnosticPickHit>) -> Unit)? = null
    override var tapFocusPickMode: Boolean = false
    override var onTapFocusPick: ((app.linkpoint.viewer.world.shared.DofTapFocusPickResult) -> Unit)? = null
    override var renderDebugFilter: RenderDebugFilter = RenderDebugFilter()
    override var showWorldHoverTextLabels: Boolean = true
    override var showHudHoverTextLabels: Boolean = true
    override var showHoverTextLabels: Boolean
        get() = showWorldHoverTextLabels && showHudHoverTextLabels
        set(value) {
            showWorldHoverTextLabels = value
            showHudHoverTextLabels = value
        }
    override var showAvatarNameplateLabels: Boolean = true
    override var allowAvatarNameplateLabels: Boolean = true
    override var showChatBubbleLabels: Boolean = true
    override var allowChatBubbleLabels: Boolean = true
    override var showObjectChatBubbleLabels: Boolean = false
    override var chatBubbleOpacity: Float = 0.80f
    override var chatBubbleFadeDurationMs: Long = 12_000L
    override var showVoiceCaptionBubbles: Boolean = false
    override var allowVoiceCaptionBubbles: Boolean = true
    override var voiceCaptionInputs: Map<UUID, app.linkpoint.viewer.world.shared.ProjectedVoiceCaptionInput> = emptyMap()
    override var showSpatialPinLabels: Boolean = true
    override var spatialPins: List<app.linkpoint.core.scene.SpatialPin> = emptyList()
    override val projectedWorldLabels: StateFlow<List<ProjectedWorldLabel>> = MutableStateFlow(emptyList())
    override val stats: WorldStats = WorldStats()
    override val wornHuds: List<HudOption> = emptyList()
    override val visibleHudIds: List<Long> = emptyList()
    override val displayedHudId: Long? = null
    override var hudEditLayoutMode: Boolean = false
    override var showHudsInMouselook: Boolean = false
    override val hudScaleFactor: Float = 1f
    override val hudOffsetX: Float = 0f
    override val hudOffsetY: Float = 0f

    override fun setVramBudgetMb(mb: Int) = Unit
    override fun setAvatarComplexitySettings(
        maxArc: Int,
        overrides: Map<UUID, AvatarRenderOverride>,
        alwaysShowFriends: Boolean,
        friendIds: Set<UUID>,
    ) = Unit
    override fun setAssetBlacklist(snapshot: AssetBlacklistSnapshot) = Unit
    override fun avatarComplexityOf(avatarId: UUID): AvatarComplexityReport? = null
    override var onSelfComplexityUpdated: ((AvatarComplexityReport?) -> Unit)? = null
    override fun selfComplexityReport(): AvatarComplexityReport? = null
    override fun resetAvatarSkeleton(ownAvatarId: UUID?) = Unit
    override fun updateRenderDebugFilter(transform: (RenderDebugFilter) -> RenderDebugFilter) = Unit
    override fun resetRenderDebugFilter(preserveMouselookPref: Boolean) = Unit
    override fun selectHud(id: Long?) = Unit
    override fun setHudVisible(id: Long, visible: Boolean) = Unit
    override fun toggleHudVisibility(id: Long) = Unit
    override fun bringHudToFront(id: Long): Boolean = false
    override fun showAllHuds() = Unit
    override fun hideAllHuds() = Unit
    override fun startEditingHud(id: Long) = Unit
    override fun hudTransformFor(id: Long): HudLayoutTransform = HudLayoutTransform()
    override fun hudLayoutSnapshots(): Map<Long, HudLayoutTransform> = emptyMap()
    override fun adjustHudScale(delta: Float) = Unit
    override fun nudgeHudOffset(deltaX: Float, deltaY: Float) = Unit
    override fun nudgeCameraPitch(deltaRadians: Float) = Unit
    override fun activateFocusedHudPrim(): Boolean = false
    override fun resetHudLayout() = Unit
    override fun restoreHudLayout(
        displayedHudId: Long?,
        scaleFactor: Float,
        offsetX: Float,
        offsetY: Float,
        visibleHudIds: List<Long>,
        layouts: Map<Long, HudLayoutTransform>,
        knownWornHudIds: List<Long>,
    ) = Unit
    override fun currentEyePosition(): Vec3 = Vec3.ZERO
    override fun pickCenter(): PickHit? = null
    override fun pickDiagnosticCenter(): Boolean = false
    override fun captureSceneDiagnostics(
        includeMeshIntegrityCheck: Boolean,
        includeAllRegionObjects: Boolean,
    ): SceneDiagnosticsSnapshot = throw UnsupportedOperationException()

    override fun attach(sv: WorldSurfaceView) = Unit
    override fun start() = Unit
    override fun stop() = Unit
    override fun trimMemory(aggressive: Boolean) = Unit
    override fun invalidateGpuCaches(
        flushTextures: Boolean,
        flushGeometry: Boolean,
        flushMedia: Boolean,
    ) = Unit
    override fun destroy() = Unit
}
