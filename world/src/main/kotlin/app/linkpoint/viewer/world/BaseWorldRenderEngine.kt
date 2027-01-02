package app.linkpoint.viewer.world

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewConfiguration
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.diagnostics.DiagnosticPickHit
import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.parcel.BanLineMode
import app.linkpoint.core.scene.AssetBlacklistSnapshot
import app.linkpoint.core.scene.AvatarComplexity
import app.linkpoint.core.scene.AvatarComplexityReport
import app.linkpoint.core.scene.AvatarPose
import app.linkpoint.core.scene.AvatarRenderOverride
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.FovZoomPolicy
import app.linkpoint.core.scene.FrustumCuller
import app.linkpoint.core.scene.GriefGuardCoordinator
import app.linkpoint.core.scene.MeshFetcher
import app.linkpoint.core.scene.MouselookSelfVisibilitySnapshot
import app.linkpoint.core.scene.ParticlePreviewOverride
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.ProceduralArrayGhostPreview
import app.linkpoint.core.scene.SculptFetcher
import app.linkpoint.core.scene.SculptKind
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.SitTargetGhostPreview
import app.linkpoint.core.scene.SpatialPin
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WorldPicker
import app.linkpoint.core.tools.RlvaVisionSphereState
import app.linkpoint.viewer.MemoryBudgetProfile
import app.linkpoint.viewer.RendererMemoryResidency
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.AvatarNameplateRenderConfig
import app.linkpoint.viewer.world.shared.BackgroundFramePrepWorker
import app.linkpoint.viewer.world.shared.CrowdBudgetResolution
import app.linkpoint.viewer.world.shared.CubemapCaptureCoordinator
import app.linkpoint.viewer.world.shared.CubemapCullingParams
import app.linkpoint.viewer.world.shared.GizmoHandleId
import app.linkpoint.viewer.world.shared.GpuMemoryBreakdown
import app.linkpoint.viewer.world.shared.HudTapOutcome
import app.linkpoint.viewer.world.shared.LocalProbeCullingVolume
import app.linkpoint.viewer.world.shared.MarqueeSelectionRect
import app.linkpoint.viewer.world.shared.ObjectBudgetBadgeData
import app.linkpoint.viewer.world.shared.OcclusionCullingConfig
import app.linkpoint.viewer.world.shared.ProjectedGizmoState
import app.linkpoint.viewer.world.shared.ProjectedLookAtCrosshair
import app.linkpoint.viewer.world.shared.ProjectedPointAtBeam
import app.linkpoint.viewer.world.shared.ProjectedScriptErrorBadge
import app.linkpoint.viewer.world.shared.ProjectedVoiceCaptionInput
import app.linkpoint.viewer.world.shared.ProjectedWorldLabel
import app.linkpoint.viewer.world.shared.SceneCullingResult
import app.linkpoint.viewer.world.shared.SceneDrawCandidate
import app.linkpoint.viewer.world.shared.SharedFramePacingCoordinator
import app.linkpoint.viewer.world.shared.SharedHudControlCoordinator
import app.linkpoint.viewer.world.shared.SharedInWorldTouchGrabCoordinator
import app.linkpoint.viewer.world.shared.SharedPendingRayTarget
import app.linkpoint.viewer.world.shared.SharedProjectedWorldLabelCoordinator
import app.linkpoint.viewer.world.shared.SharedRenderResourcePool
import app.linkpoint.viewer.world.shared.SharedSceneCuller
import app.linkpoint.viewer.world.shared.SharedViewportPickCoordinator
import app.linkpoint.viewer.world.shared.SharedWorldPickingSupport
import app.linkpoint.viewer.world.shared.SunShadowCullingVolume
import app.linkpoint.viewer.world.shared.ViewportGizmoCallbacks
import app.linkpoint.viewer.world.shared.ViewportGizmoConfig
import app.linkpoint.viewer.world.shared.ViewportGizmoController
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.sqrt

internal fun isHudEditAllowedForTouch(
    isMeasureMode: Boolean,
    isHudEditActive: () -> Boolean,
): Boolean = !isMeasureMode && isHudEditActive()

internal fun dispatchGuardedHudGrabDown(
    isMeasureMode: Boolean,
    view: View,
    x: Float,
    y: Float,
    onHudGrabDown: (View, Float, Float) -> Boolean,
): Boolean = !isMeasureMode && onHudGrabDown(view, x, y)

/**
 * Shared base class for both production 3D world renderers ([WorldRenderer] and
 * `GlesWorldRenderer`), owning common [WorldRenderEngine] forwarding overrides,
 * coordinator wiring, and backend-agnostic viewport state.
 */
abstract class BaseWorldRenderEngine internal constructor(
    internal val session: ViewerSession,
    internal val meshes: MeshFetcher,
    internal val sculpts: SculptFetcher,
    internal val sharedPool: SharedRenderResourcePool,
    internal val memoryBudgetProfile: MemoryBudgetProfile,
    deviceTier: DeviceTier,
    internal val multiHudState: MultiHudState,
    internal val onHudStateMutated: (immediate: Boolean) -> Unit,
    pickerThreadName: String,
    initialForceSync: Boolean,
    initialCameraPose: CameraPose,
) : WorldRenderEngine {
    @Volatile
    internal var deviceTier: DeviceTier = deviceTier

    @Volatile
    internal var lastResolvedBudget: MemoryBudgetProfile = memoryBudgetProfile

    internal val pendingBudget = PendingBudgetSignal()
    internal val pendingTrim = PendingTrimSignal()
    internal val pendingDeviceTier = PendingDeviceTierSignal()
    internal val pendingGpuCacheFlush = PendingGpuCacheFlushSignal()

    internal val mainHandler: Handler by lazy { Handler(Looper.getMainLooper()) }

    @Volatile
    internal var started: Boolean = false

    @Volatile
    internal var vsyncDirty: Boolean = true

    internal val framePacing = SharedFramePacingCoordinator(deviceTier = deviceTier)

    internal val trimDispatcher = RenderThreadTrimDispatcher(
        pendingTrim = pendingTrim,
        postToMain = { runnable -> postRunnableToMainThread(runnable) },
        removeFromMain = { runnable -> removeRunnableFromMainThread(runnable) },
        isStarted = { started },
        isDestroyed = { destroyed },
        onDrainStopped = { onDrainPendingTrimWhenStopped() },
        postDelayedToMain = { runnable, delayMs -> postRunnableDelayedToMainThread(runnable, delayMs) },
    )

    internal val cubemapCapture = CubemapCaptureCoordinator()
    internal var activeFrameCubemapToken: CubemapCaptureCoordinator.FrameToken =
        CubemapCaptureCoordinator.FrameToken.NONE
    internal val sceneCullerScratch = SharedSceneCuller.Scratch()
    internal val lastVisibleCandidateIds = HashSet<Long>()
    internal val camPos = FloatArray(3)
    internal val terrainHeightSampler: (Float, Float) -> Float? = { x, y -> session.heightmap.sampleBilinear(x, y) }

    /**
     * Reusable zero-allocation holder populated in place by [collectAndBudgetSceneCandidates].
     */
    internal class SceneCullingOutcome {
        var culling: SceneCullingResult = SceneCullingResult(
            candidates = emptyList(),
            avatarsCount = 0,
            attachmentsCount = 0,
            culledCount = 0,
            culledAvatarIds = emptySet(),
            occludedLocalIds = emptySet(),
            occludedCount = 0,
        )
            internal set
        var budgetedCandidates: List<SceneDrawCandidate> = emptyList()
            internal set
        var secondaryBudget: Int = 0
            internal set
        var shadowBudget: Int = 0
            internal set
    }

    internal val sceneCullingOutcome = SceneCullingOutcome()
    private val isAvatarJellyDolledRef: (Long) -> Boolean = { isAvatarJellyDolled(it) }
    private val isHeadRiggedMeshRef: (UUID) -> Boolean = meshes::peekIsHeadRigged
    private val isRiggedMeshRef: (UUID) -> Boolean = meshes::peekIsRigged

    @Volatile
    internal var attachedSurface: WorldSurfaceView? = null

    @Volatile
    internal var destroyed: Boolean = false

    internal var viewportWidth: Int = 1
    internal var viewportHeight: Int = 1

    @Volatile
    internal var ownLocalId: Long? = null

    internal var targetX: Float = 128f
    internal var targetY: Float = 128f
    internal var targetZ: Float = 30f

    @Volatile
    internal var lastCameraPose: CameraPose = initialCameraPose

    @Volatile
    internal var lastAvatarHeadWorld: Vec3 = Vec3(128f, 128f, 30f)

    @Volatile
    override var rlvaEnabled: Boolean = false

    @Volatile
    override var arrayGhostPreview: ProceduralArrayGhostPreview? = null

    @Volatile
    override var sitTargetGhostPreview: SitTargetGhostPreview? = null

    @Volatile
    override var particlePreviewOverride: ParticlePreviewOverride? = null

    @Volatile
    override var rlvaVisionSphere: RlvaVisionSphereState = RlvaVisionSphereState.INACTIVE

    internal val _visionSphere3dDepthActive = MutableStateFlow(false)
    override val visionSphere3dDepthActive: StateFlow<Boolean> = _visionSphere3dDepthActive.asStateFlow()

    internal fun isVisionSphereRenderActive(): Boolean = rlvaEnabled && rlvaVisionSphere.active

    @Volatile
    internal var mouselookSelfVisibilitySnapshot: MouselookSelfVisibilitySnapshot =
        MouselookSelfVisibilitySnapshot.INACTIVE

    @Volatile
    internal var forceSync: Boolean = initialForceSync

    @Volatile
    internal var lastEffectiveMaxAvatarComplexity: Int = Int.MIN_VALUE

    /** Unified CameraRig driving Orbit, Mouselook, Focus, Free Pan, Bookmarks, and OpenXR Stereo. */
    override val cameraRig = CameraRig()

    override var yaw: Float
        get() = cameraRig.yaw
        set(v) {
            cameraRig.yaw = v
        }

    override var pitch: Float
        get() = cameraRig.pitch
        set(v) {
            cameraRig.pitch = v
        }

    override var distance: Float
        get() = cameraRig.distance
        set(v) {
            cameraRig.distance = v
        }

    override var fovDegrees: Float
        get() = cameraRig.fovDegrees
        set(v) {
            cameraRig.fovDegrees = CameraRig.clampFovDegrees(v)
        }

    /** Active FOV degrees used for mesh LOD selection (respects [ignoreFovZoomForLods]). */
    internal fun effectiveLodFovDegrees(): Float = if (ignoreFovZoomForLods) CameraRig.DEFAULT_FOV_DEGREES else fovDegrees

    /**
     * Resolves the active tiered FOV zoom LOD, priority, and debouncer policy shared across
     * Filament (`WorldRenderer`), OpenGL ES (`GlesWorldRenderer`), `SharedWorldPickingSupport`,
     * and multi-region sync without mutating user preferences.
     */
    internal fun resolveFovZoomPolicy(): FovZoomPolicy = FovZoomPolicy.resolve(
        ignoreFovZoomForLods = ignoreFovZoomForLods,
        deviceTier = deviceTier,
        budgetTier = currentBudgetTier().toOffscreenPassBudgetTier(),
        batterySaverEnabled = isEffectiveBatterySaverActive(),
        thermalThrottling = isEffectiveThermalThrottlingActive(),
    )

    @Volatile
    private var stereoPreviewPreference: Boolean = false

    @Volatile
    private var frameEffectiveStereoLatched: Boolean = false

    @Volatile
    private var frameEffectiveStereoValue: Boolean = false

    /**
     * Frame-scoped effective stereo preview state latched once at frame start by the active
     * renderer (`WorldRenderer` or `GlesWorldRenderer`) from [evaluateEffectiveStereoPreviewActive]
     * and the active cubemap capture state. Outside an active frame, falls back to the live
     * policy gate and cubemap override state.
     */
    internal val activeFrameEffectiveStereoActive: Boolean
        get() = if (frameEffectiveStereoLatched) {
            frameEffectiveStereoValue
        } else {
            cubemapPoseOverride == null && resolveEffectiveStereoPreviewActive()
        }

    /** OpenXR-ready side-by-side stereo rendering preview (split viewport). */
    override var stereoPreviewEnabled: Boolean
        get() = stereoPreviewPreference
        set(value) {
            if (stereoPreviewPreference != value) {
                stereoPreviewPreference = value
                onStereoPreviewEnabledChanged(value)
            }
        }

    /**
     * Sole internal policy gate that reads [stereoPreviewPreference] and delegates to
     * [shouldAllowStereoPreviewForRenderer] so renderer delegates never branch on the raw
     * user preference directly.
     */
    internal fun evaluateEffectiveStereoPreviewActive(
        viewportWidth: Int,
        effectiveBatterySaver: Boolean = isEffectiveBatterySaverActive(),
        appliedThermalTier: ThermalHeadroomTier = framePacing.appliedThermalTier,
        powerStateThermalThrottling: Boolean = false,
        budgetTier: AdaptiveFrameGovernor.BudgetTier = currentBudgetTier(),
    ): Boolean = shouldAllowStereoPreviewForRenderer(
        stereoPreviewEnabled = stereoPreviewPreference,
        viewportWidth = viewportWidth,
        deviceTier = deviceTier,
        effectiveBatterySaver = effectiveBatterySaver,
        appliedThermalTier = appliedThermalTier,
        powerStateThermalThrottling = powerStateThermalThrottling,
        budgetTier = budgetTier,
    )

    /**
     * Latches the authoritative per-frame effective stereo state once at frame start so scene
     * sync, culling, overlay projection, offscreen passes, and post-frame gates all observe the
     * exact same stereo decision with zero mid-frame drift.
     */
    internal fun beginFrameEffectiveStereoState(
        cubemapActive: Boolean,
        effectiveStereoPreviewActive: Boolean,
    ): Boolean {
        val active = !cubemapActive && effectiveStereoPreviewActive
        frameEffectiveStereoValue = active
        frameEffectiveStereoLatched = true
        return active
    }

    /** Clears the per-frame effective stereo latch at frame end. */
    internal fun endFrameEffectiveStereoState() {
        frameEffectiveStereoLatched = false
    }

    protected open fun onStereoPreviewEnabledChanged(enabled: Boolean) = Unit

    @Volatile
    override var stereoHeadTrackingPaused: Boolean = false

    @Volatile
    internal var lastStereoEyes: Pair<CameraPose, CameraPose>? = null

    /** Callback invoked on the main thread when the user taps an object or avatar in the 3D world. */
    @Volatile
    override var onWorldPick: ((PickHit) -> Unit)? = null

    /**
     * True while Build Studio selection is active (Quick-Touch off), keeping `ClickAction.IGNORE`
     * prims selectable and preserving raw attachment targeting.
     */
    @Volatile
    override var buildModeSelectionActive: Boolean = false

    /** Optional build-mode candidate predicate evaluated during viewport ray picking. */
    @Volatile
    override var buildPickCandidateFilter: ((SimObject, Vec3) -> Boolean)? = null

    /** When true, Build Studio marquee box selection only matches objects fully enclosed by the drag rectangle. */
    @Volatile
    override var buildSelectBySurrounding: Boolean = false

    /** Callback invoked on the main thread when a build-mode tap matches only filtered-out objects. */
    @Volatile
    override var onBuildPickFilteredOut: ((PickHit) -> Unit)? = null

    @Volatile
    override var onStylusContextMenu: ((PickHit) -> Unit)? = null

    /** When true, viewport touch controller defers single-tap confirmation to detect double-taps. */
    @Volatile
    override var doubleTapLandEnabled: Boolean = false

    /** Live Shared Media enabled flag synced from `AudioSettings.mediaOn`. */
    @Volatile
    override var sharedMediaEnabled: Boolean = true

    /** Callback invoked on the main thread when a 3D viewport double-tap resolves to a world position. */
    @Volatile
    override var onWorldDoubleTap: ((Vec3) -> Unit)? = null

    @Volatile
    override var onWorldTerrainTap: ((Vec3) -> Unit)? = null

    internal var activeTouchController: ViewportTouchController? = null

    @Volatile
    internal var viewportTouchSuppressed: Boolean = false

    @Volatile
    internal var viewportHoverSuppressed: Boolean = false

    @Volatile
    override var onWorldSecondaryPick: ((PickHit) -> Unit)? = null

    internal val _hoveredWorldTarget = MutableStateFlow<ViewportHoverTarget?>(null)
    override val hoveredWorldTarget: StateFlow<ViewportHoverTarget?> = _hoveredWorldTarget.asStateFlow()

    /** Callback invoked on the main thread when the user activates a worn HUD Shared Media face. */
    @Volatile
    override var onHudMediaPick: ((PickHit) -> Unit)? = null

    /** Callback invoked on the main thread when the user activates a worn HUD prim with a non-touch ClickAction. */
    @Volatile
    override var onHudClickAction: ((PickHit, Int) -> Unit)? = null

    /** When true, taps on the 3D viewport cast a multi-hit diagnostic ray including self avatar & attachments. */
    @Volatile
    override var diagnosticPickMode: Boolean = false

    /** Callback invoked on the main thread with front-to-back diagnostic ray hits when [diagnosticPickMode] is true. */
    @Volatile
    override var onDiagnosticPick: ((List<DiagnosticPickHit>) -> Unit)? = null

    internal val projectedLabels = SharedProjectedWorldLabelCoordinator()
    override val projectedWorldLabels: StateFlow<List<ProjectedWorldLabel>> get() = projectedLabels.projectedWorldLabels
    override val projectedScriptErrorBadges: StateFlow<List<ProjectedScriptErrorBadge>> get() = projectedLabels.projectedScriptErrorBadges
    override val projectedLookAtCrosshairs: StateFlow<List<ProjectedLookAtCrosshair>> get() = projectedLabels.projectedLookAtCrosshairs
    override val projectedPointAtBeams: StateFlow<List<ProjectedPointAtBeam>> get() = projectedLabels.projectedPointAtBeams

    internal val gizmoController = ViewportGizmoController(
        scene = session.scene,
        ownLocalIdProvider = { gizmoOwnLocalId() },
        avatarPoseProvider = { avatarPoseFor(it) },
        heightmapProvider = { session.heightmap },
    )
    override val projectedGizmoState: StateFlow<ProjectedGizmoState> get() = gizmoController.gizmoState

    override fun configureGizmo(config: ViewportGizmoConfig) {
        val wasMeasuring = gizmoController.isMeasureMode
        gizmoController.configure(config)
        if (!wasMeasuring && gizmoController.isMeasureMode) {
            // End only gestures already started before entering Measure; never start a scripted grab in it.
            hudControls.onHudGrabCancel()
            worldTouchGrab.onWorldGrabCancel()
        }
    }
    override fun setGizmoCallbacks(callbacks: ViewportGizmoCallbacks?) = gizmoController.setCallbacks(callbacks)
    override fun onGizmoStylusHover(action: Int, xPx: Float, yPx: Float): GizmoHandleId? = gizmoController.onStylusHover(action, xPx, yPx)
    override fun triggerTerrainReticleAction(sampleOverride: Boolean?): Boolean = gizmoController.triggerTerrainReticleAction(sampleOverride)

    override var showHoverTextLabels: Boolean
        get() = projectedLabels.showHoverTextLabels
        set(value) {
            projectedLabels.showHoverTextLabels = value
        }

    override var showWorldHoverTextLabels: Boolean
        get() = projectedLabels.showWorldHoverTextLabels
        set(value) {
            projectedLabels.showWorldHoverTextLabels = value
        }

    override var showHudHoverTextLabels: Boolean
        get() = projectedLabels.showHudHoverTextLabels
        set(value) {
            projectedLabels.showHudHoverTextLabels = value
        }

    override var showAvatarNameplateLabels: Boolean
        get() = projectedLabels.showAvatarNameplateLabels
        set(value) {
            projectedLabels.showAvatarNameplateLabels = value
        }

    override var allowAvatarNameplateLabels: Boolean
        get() = projectedLabels.allowAvatarNameplateLabels
        set(value) {
            projectedLabels.allowAvatarNameplateLabels = value
        }

    override var avatarNameplateConfig: AvatarNameplateRenderConfig
        get() = projectedLabels.avatarNameplateConfig
        set(value) {
            projectedLabels.avatarNameplateConfig = value
        }

    override fun revealAvatarNameplate(avatarId: UUID, nowMs: Long) = projectedLabels.revealAvatarNameplate(avatarId, nowMs)

    override var showComplexityXRay: Boolean
        get() = projectedLabels.showComplexityXRay
        set(value) {
            projectedLabels.showComplexityXRay = value
        }

    override var showObjectBudgetXRay: Boolean
        get() = projectedLabels.showObjectBudgetXRay
        set(value) {
            projectedLabels.showObjectBudgetXRay = value
        }

    override var objectBudgetBadges: Map<Long, ObjectBudgetBadgeData>
        get() = projectedLabels.objectBudgetBadges
        set(value) {
            projectedLabels.objectBudgetBadges = value
        }

    override var showLookAtCrosshairs: Boolean
        get() = projectedLabels.showLookAtCrosshairs
        set(value) {
            projectedLabels.showLookAtCrosshairs = value
        }

    override var showLookAtNames: Boolean
        get() = projectedLabels.showLookAtNames
        set(value) {
            projectedLabels.showLookAtNames = value
        }

    override var hideOwnLookAtCrosshair: Boolean
        get() = projectedLabels.hideOwnLookAtCrosshair
        set(value) {
            projectedLabels.hideOwnLookAtCrosshair = value
        }

    override var showLookAtLines: Boolean
        get() = projectedLabels.showLookAtLines
        set(value) {
            projectedLabels.showLookAtLines = value
        }

    override var showSelectionBeam: Boolean
        get() = projectedLabels.showSelectionBeam
        set(value) {
            projectedLabels.showSelectionBeam = value
        }

    override var showChatBubbleLabels: Boolean
        get() = projectedLabels.showChatBubbleLabels
        set(value) {
            projectedLabels.showChatBubbleLabels = value
        }

    override var allowChatBubbleLabels: Boolean
        get() = projectedLabels.allowChatBubbleLabels
        set(value) {
            projectedLabels.allowChatBubbleLabels = value
        }

    override var showObjectChatBubbleLabels: Boolean
        get() = projectedLabels.showObjectChatBubbleLabels
        set(value) {
            projectedLabels.showObjectChatBubbleLabels = value
        }

    override var chatBubbleOpacity: Float
        get() = projectedLabels.chatBubbleOpacity
        set(value) {
            projectedLabels.chatBubbleOpacity = value
        }

    override var chatBubbleFadeDurationMs: Long
        get() = projectedLabels.chatBubbleFadeDurationMs
        set(value) {
            projectedLabels.chatBubbleFadeDurationMs = value
        }

    override var showVoiceCaptionBubbles: Boolean
        get() = projectedLabels.showVoiceCaptionBubbles
        set(value) {
            projectedLabels.showVoiceCaptionBubbles = value
        }

    override var allowVoiceCaptionBubbles: Boolean
        get() = projectedLabels.allowVoiceCaptionBubbles
        set(value) {
            projectedLabels.allowVoiceCaptionBubbles = value
        }

    override var voiceCaptionInputs: Map<UUID, ProjectedVoiceCaptionInput>
        get() = projectedLabels.voiceCaptionInputs
        set(value) {
            projectedLabels.voiceCaptionInputs = value
        }

    override var showSpatialPinLabels: Boolean
        get() = projectedLabels.showSpatialPinLabels
        set(value) {
            projectedLabels.showSpatialPinLabels = value
        }

    override var spatialPins: List<SpatialPin>
        get() = projectedLabels.spatialPins
        set(value) {
            projectedLabels.spatialPins = value
        }

    @Volatile
    override var showPropertyLines: Boolean = false

    @Volatile
    override var showLandOwners: Boolean = false

    @Volatile
    override var banLineMode: BanLineMode = BanLineMode.HIDE

    @Volatile
    internal var assetBlacklist: AssetBlacklistSnapshot = AssetBlacklistSnapshot.EMPTY
    internal val blacklistVersion = AtomicLong(0L)

    @Volatile
    internal var friendAvatarIds: Set<UUID> = emptySet()
    internal val friendIdsVersion = AtomicLong(0L)

    @Volatile
    internal var griefGuard: GriefGuardCoordinator? = null

    @Volatile
    internal var griefPanicShieldActive: Boolean = false

    @Volatile
    internal var visualComfortSettings: app.linkpoint.core.scene.VisualComfortSettings =
        app.linkpoint.core.scene.VisualComfortSettings.OFF

    @Volatile
    internal var safeArrivalOverrideActive: Boolean = false

    /**
     * Resolves effective visual comfort settings, letting strictly in-memory Grief Panic Shield
     * override saved settings without mutating them.
     */
    internal fun effectiveVisualComfortSettings(): app.linkpoint.core.scene.VisualComfortSettings = if (griefPanicShieldActive) {
        app.linkpoint.core.scene.VisualComfortSettings.PANIC_SHIELD
    } else {
        visualComfortSettings
    }

    /** Configure GPU texture VRAM cap and unified renderer cache budgets in megabytes. */
    override fun setVramBudgetMb(mb: Int) {
        if (destroyed) return
        val profile = MemoryBudgetProfile.forDevice(
            maxHeapBytes = memoryBudgetProfile.maxHeapBytes,
            totalDeviceRamBytes = memoryBudgetProfile.totalDeviceRamBytes,
            vramBudgetMb = mb,
            isLowRamDevice = memoryBudgetProfile.isLowRamDevice,
            deviceTier = deviceTier,
        )
        lastResolvedBudget = profile
        pendingBudget.request(profile)
        sharedPool.applyBudgetProfile(profile)
    }

    /** Configure max avatar complexity (ARC), per-avatar JellyDoll overrides, and friend exemption. */
    override fun setAvatarComplexitySettings(
        maxArc: Int,
        overrides: Map<UUID, AvatarRenderOverride>,
        alwaysShowFriends: Boolean,
        friendIds: Set<UUID>,
    ) {
        if (friendAvatarIds != friendIds) {
            friendAvatarIds = if (friendIds.isEmpty()) emptySet() else HashSet(friendIds)
            friendIdsVersion.incrementAndGet()
        }
        applyAvatarComplexitySettings(
            maxArc = maxArc,
            overrides = overrides,
            alwaysShowFriends = alwaysShowFriends,
            friendIds = friendIds,
        )
        lastEffectiveMaxAvatarComplexity = computeEffectiveMaxAvatarComplexity()
        forceSync = true
    }

    override fun setAssetBlacklist(snapshot: AssetBlacklistSnapshot) {
        if (assetBlacklist == snapshot) return
        assetBlacklist = snapshot
        blacklistVersion.incrementAndGet()
        forceSync = true
    }

    override fun setGriefGuard(coordinator: GriefGuardCoordinator?) {
        griefGuard = coordinator
        setBackendGriefGuard(coordinator)
    }

    override fun setGriefPanicShieldActive(active: Boolean) {
        if (griefPanicShieldActive == active) return
        griefPanicShieldActive = active
        setBackendForceJellyDollNonSelf(griefPanicShieldActive || safeArrivalOverrideActive)
        forceSync = true
    }

    override fun setVisualComfortSettings(settings: app.linkpoint.core.scene.VisualComfortSettings) {
        if (visualComfortSettings == settings) return
        visualComfortSettings = settings
        forceSync = true
    }

    override fun setSafeArrivalOverrideActive(active: Boolean) {
        if (safeArrivalOverrideActive == active) return
        safeArrivalOverrideActive = active
        setBackendForceJellyDollNonSelf(griefPanicShieldActive || safeArrivalOverrideActive)
        forceSync = true
    }

    override fun avatarComplexityOf(avatarId: UUID): AvatarComplexityReport? = backendAvatarComplexityOf(avatarId)

    override var onSelfComplexityUpdated: ((AvatarComplexityReport?) -> Unit)?
        get() = backendOnSelfComplexityUpdated
        set(value) {
            backendOnSelfComplexityUpdated = value
        }

    override fun selfComplexityReport(): AvatarComplexityReport? = backendSelfComplexityReport()

    override var onNearbyComplexityUpdated: ((Map<UUID, AvatarComplexityReport>) -> Unit)?
        get() = backendOnNearbyComplexityUpdated
        set(value) {
            backendOnNearbyComplexityUpdated = value
        }

    override fun nearbyComplexityReports(): Map<UUID, AvatarComplexityReport> = backendNearbyComplexityReports()

    internal val pickingSupport = SharedWorldPickingSupport(
        session.scene,
        meshes,
        sculpts,
        sharedPool,
        lodFactorProvider = { effectiveLodFactor() },
        animeshPoseProvider = { animeshPoseFor(it) },
        avatarPoseProvider = { avatarPoseFor(it) },
        heightmapProvider = { session.heightmap },
        fovDegreesProvider = { effectiveLodFovDegrees() },
        maxFovZoomMultiplierProvider = { resolveFovZoomPolicy().maxZoomMultiplier },
    )

    @Volatile
    internal var _showHudsInMouselook: Boolean = false

    override var showHudsInMouselook: Boolean
        get() = _showHudsInMouselook
        set(value) {
            if (_showHudsInMouselook != value) {
                _showHudsInMouselook = value
                val _ = hudControls.syncHudVisibilityRestrictions()
            }
        }

    internal val hudControls = SharedHudControlCoordinator(
        session = session,
        multiHudState = multiHudState,
        isDestroyed = { destroyed },
        isStereoPreviewEnabled = { resolveEffectiveStereoPreviewActive() },
        isDiagnosticPickMode = { diagnosticPickMode || gizmoController.isMeasureMode },
        isHapticsEnabled = { hapticsEnabled },
        surfaceProvider = { attachedSurface },
        pickAt = { x, y, w, h -> pickHudAt(x, y, w, h) },
        pickHud = { hudRootId, x, y, w, h, targetLocalId ->
            pickSpecificHud(hudRootId, x, y, w, h, targetLocalId)
        },
        onTap = { x, y, w, h -> tapHud(x, y, w, h) },
        activateVirtualPrim = { localId, centerX, centerY, w, h ->
            activateVirtualHudPrim(localId, centerX, centerY, w, h)
        },
        onHudMediaPickProvider = { onHudMediaPick },
        onHudClickActionProvider = { onHudClickAction },
        mediaEnabledProvider = { sharedMediaEnabled },
        cameraModeProvider = { cameraRig.mode },
        showHudsInMouselookProvider = { showHudsInMouselook },
        onHudStateMutated = onHudStateMutated,
    )

    internal val viewportPicker = SharedViewportPickCoordinator(
        threadName = pickerThreadName,
        session = session,
        cameraRig = cameraRig,
        hudControls = hudControls,
        pickingSupport = pickingSupport,
        isDestroyed = { destroyed },
        isStereoPreviewEnabled = { resolveEffectiveStereoPreviewActive() },
        isStereoHeadTrackingPaused = { stereoHeadTrackingPaused },
        lastStereoEyesProvider = { lastStereoEyes },
        lastCameraPoseProvider = { lastCameraPose },
        targetProvider = { Vec3(targetX, targetY, targetZ) },
        fovDegreesProvider = { fovDegrees },
        isDiagnosticPickMode = { diagnosticPickMode },
        isReadOnlyMeasureMode = { gizmoController.isMeasureMode },
        setDiagnosticPickMode = { diagnosticPickMode = it },
        ownLocalIdProvider = { ownLocalId },
        assetBlacklistProvider = { assetBlacklist },
        buildDiagnosticRayTargets = { activePose, fov ->
            buildDiagnosticRayTargets(activePose, fov)
        },
        onWorldPickProvider = { onWorldPick },
        onWorldSecondaryPickProvider = { onWorldSecondaryPick },
        onDiagnosticPickProvider = { onDiagnosticPick },
        onWorldDoubleTapProvider = { onWorldDoubleTap },
        onWorldTerrainTapProvider = { onWorldTerrainTap },
        mouselookSelfVisibilityProvider = { renderDebugFilter.mouselookSelfVisibility },
        mouselookSelfVisibilitySnapshotProvider = { mouselookSelfVisibilitySnapshot },
        isHeadRiggedMesh = meshes::peekIsHeadRigged,
        buildPickCandidateFilterProvider = { buildPickCandidateFilter },
        isBuildSelectBySurrounding = { buildSelectBySurrounding },
        onBuildPickFilteredOutProvider = { onBuildPickFilteredOut },
        sharedMediaEnabledProvider = { sharedMediaEnabled },
        isBuildModeSelectionActive = { buildModeSelectionActive },
        isTapFocusPickMode = { tapFocusPickMode },
        onTapFocusPickProvider = { onTapFocusPick },
    )

    internal val worldTouchGrab = SharedInWorldTouchGrabCoordinator(
        session = session,
        viewportPicker = viewportPicker,
        isDestroyed = { destroyed },
        isDiagnosticPickMode = { diagnosticPickMode || gizmoController.isMeasureMode || tapFocusPickMode },
        isHapticsEnabled = { hapticsEnabled },
    )

    @Volatile
    override var tapFocusPickMode: Boolean = false

    @Volatile
    override var onTapFocusPick: ((app.linkpoint.viewer.world.shared.DofTapFocusPickResult) -> Unit)? = null

    /**
     * Resolve the live Depth of Field focal distance in meters for the current frame across
     * active rack-focus pulls, active `CameraRail` DoF keyframes, tracked scene subjects,
     * tapped targets, auto orbit target distance, and manual/locked fallback.
     */
    internal fun resolveLiveDofFocusDistanceForFrame(
        grade: app.linkpoint.core.scene.ResolvedCinematicGrade,
        nowNanos: Long,
    ): Float {
        val lookSnap = cinematicLook
        val rackDistance = lookSnap.dofRackFocus.activePull?.sampleDistanceMeters(nowNanos)
        val railDistance = cameraRig.currentRailDofFocusDistanceMeters
        val tapTarget = lookSnap.dofTapFocusTarget
        val trackedDistance = if (grade.dofFocusMode == app.linkpoint.core.scene.DofFocusMode.TRACK_SUBJECT && tapTarget != null && tapTarget.isTrackableEntity) {
            resolveTrackedDofSubjectDistanceMeters(tapTarget, nowNanos)
        } else {
            null
        }
        val cameraTargetDistance = app.linkpoint.core.scene.CinematicLook.computeAutoFocusDistanceMeters(
            pose = lastCameraPose,
            fallbackMeters = grade.dofFocusDistanceMeters,
        )
        return app.linkpoint.core.scene.CinematicLook.resolveLiveDofFocusDistanceMeters(
            grade = grade,
            cameraTargetDistanceMeters = cameraTargetDistance,
            rackFocusDistanceMeters = rackDistance,
            railDofFocusDistanceMeters = railDistance,
            trackedSubjectDistanceMeters = trackedDistance,
            tappedDistanceMeters = tapTarget?.distanceMeters,
        )
    }

    internal fun resolveTrackedDofSubjectDistanceMeters(
        target: app.linkpoint.core.scene.DofTapFocusTarget,
        nowNanos: Long,
    ): Float? {
        val obj = target.localId
            ?.let { session.scene.get(it) }
            ?.takeIf { candidate -> target.fullId == null || candidate.fullId == target.fullId }
            ?: target.fullId?.let { session.scene.findByFullId(it) }
            ?: return null
        val objFullId = obj.fullId
        if (objFullId != null && objFullId in assetBlacklist.objectAndAvatarIds) {
            return null
        }
        val worldPos = session.scene.interpolatedWorldTransform(obj, nowNanos)?.first ?: return null
        val dist = (worldPos - lastCameraPose.eye).length()
        return dist.takeIf { it.isFinite() }?.let(app.linkpoint.core.scene.CinematicLook::clampTapFocusDistance)
    }

    override val visibleHudIds: List<Long> get() = hudControls.visibleHudIds

    internal val effectiveVisibleHudIds: List<Long> get() = hudControls.effectiveVisibleHudIds

    override fun onRlvaRestrictionsChanged() {
        val _ = hudControls.syncHudVisibilityRestrictions()
    }

    /** The HUD currently targeted for Adjust HUD mode, or topmost visible HUD, or null. */
    override val displayedHudId: Long? get() = hudControls.displayedHudId

    /** True while the user explicitly enabled Adjust HUD mode to drag/pinch HUD layout. */
    override var hudEditLayoutMode: Boolean
        get() = hudControls.hudEditLayoutMode
        set(value) {
            if (hudControls.hudEditLayoutMode != value) {
                hudControls.hudEditLayoutMode = value
                attachedSurface?.invalidateVirtualNodes()
            }
        }

    @Volatile
    override var hudLoupeModeEnabled: Boolean = false

    @Volatile
    override var boxSelectModeEnabled: Boolean = false

    @Volatile
    override var onMarqueeRectChanged: ((app.linkpoint.viewer.world.shared.MarqueeSelectionRect?) -> Unit)? = null

    @Volatile
    override var onMarqueeSelectionResult: ((List<Long>) -> Unit)? = null

    @Volatile
    internal var activeMarqueeStartX: Float = 0f

    @Volatile
    internal var activeMarqueeStartY: Float = 0f

    @Volatile
    override var onHudLoupeStart: ((xPx: Float, yPx: Float) -> Boolean)? = null

    @Volatile
    override var onHudLoupeMove: ((xPx: Float, yPx: Float) -> Unit)? = null

    @Volatile
    override var onHudLoupeCommit: ((xPx: Float, yPx: Float) -> Unit)? = null

    @Volatile
    override var onHudLoupeCancel: (() -> Unit)? = null

    override fun commitHudLoupeTap(xPx: Float, yPx: Float): HudPickHit? = hudControls.commitHudLoupeTap(attachedSurface, viewportWidth, viewportHeight, xPx, yPx)

    /** The active HUD's scale factor (1 = default fit). */
    override val hudScaleFactor: Float get() = hudControls.hudScaleFactor

    /** The active HUD's horizontal pan in view units (feeds HUD y). */
    override val hudOffsetX: Float get() = hudControls.hudOffsetX

    /** The active HUD's vertical pan in view units (feeds HUD z). */
    override val hudOffsetY: Float get() = hudControls.hudOffsetY

    /** The worn HUDs the menu offers, refreshed on the object sync cadence. */
    override val wornHuds: List<HudOption> get() = hudControls.wornHuds

    override fun hudTransformFor(id: Long): HudLayoutTransform = hudControls.hudTransformFor(id)
    override fun hudLayoutSnapshots(): Map<Long, HudLayoutTransform> = hudControls.hudLayoutSnapshots()

    /** Display [id] (null hides all HUDs). Preserves per-HUD saved offsets and scale. */
    override fun selectHud(id: Long?) = hudControls.selectHud(id)

    override fun setHudVisible(id: Long, visible: Boolean) = hudControls.setHudVisible(id, visible)

    override fun toggleHudVisibility(id: Long) = hudControls.toggleHudVisibility(id)

    override fun bringHudToFront(id: Long): Boolean = hudControls.bringHudToFront(id)

    override fun showAllHuds() = hudControls.showAllHuds()

    override fun hideAllHuds() = hudControls.hideAllHuds()

    override fun suppressAllHudsTemporarily(): MultiHudState.HudVisibilitySnapshot = hudControls.suppressAllHudsTemporarily()

    override fun restoreTemporaryHudSuppression(snapshot: MultiHudState.HudVisibilitySnapshot) = hudControls.restoreTemporaryHudSuppression(snapshot)

    override fun startEditingHud(id: Long) = hudControls.startEditingHud(id)

    /** Single-pointer HUD scale adjustment (`+` / `-` buttons on `WorldScreen`). */
    override fun adjustHudScale(delta: Float) = hudControls.adjustHudScale(delta)

    /** Single-pointer HUD pan adjustment in view units. */
    override fun nudgeHudOffset(deltaX: Float, deltaY: Float) = hudControls.nudgeHudOffset(deltaX, deltaY)

    /** Single-pointer camera pitch adjustment in radians. */
    override fun nudgeCameraPitch(deltaRadians: Float) {
        cameraRig.orbit(deltaYaw = 0f, deltaPitch = deltaRadians)
        attachedSurface?.invalidateVirtualNodes()
    }

    /** Activate the currently accessibility-focused HUD prim or a HUD prim under the viewport center. */
    override fun activateFocusedHudPrim(): Boolean = hudControls.activateFocusedHudPrim()

    /** Reset active HUD scale and pan offsets to default anchored fit. */
    override fun resetHudLayout() = hudControls.resetHudLayout()

    override fun setGlobalHudLayout(
        globalScale: Float,
        paddingH: Float,
        paddingTop: Float,
        paddingBottom: Float,
    ) = hudControls.setGlobalHudLayout(globalScale, paddingH, paddingTop, paddingBottom)

    /** Restore multi-HUD visibility and per-HUD layout offsets/scale across an in-place engine swap. */
    override fun restoreHudLayout(
        displayedHudId: Long?,
        scaleFactor: Float,
        offsetX: Float,
        offsetY: Float,
        visibleHudIds: List<Long>,
        layouts: Map<Long, HudLayoutTransform>,
        knownWornHudIds: List<Long>,
    ) = hudControls.restoreHudLayout(
        displayedHudId = displayedHudId,
        scaleFactor = scaleFactor,
        offsetX = offsetX,
        offsetY = offsetY,
        visibleHudIds = visibleHudIds,
        layouts = layouts,
        knownWornHudIds = knownWornHudIds,
    )

    override fun pickHudLabelAtScreen(xPx: Float, yPx: Float): String? {
        val w = viewportWidth
        val h = viewportHeight
        if (w <= 0 || h <= 0) return null
        val hudHit = pickHudAt(xPx, yPx, w, h) ?: return null
        val obj = session.scene.get(hudHit.pick.localId)
        val props = session.objectPropertiesFor(hudHit.pick.localId, obj?.fullId)
        return props?.name?.takeIf { it.isNotBlank() }
            ?: obj?.text?.lineSequence()?.firstOrNull()?.trim()?.takeIf { it.isNotBlank() }
            ?: hudHit.point.name
    }

    override fun requestStylusContextPick(xPx: Float, yPx: Float): Boolean {
        val sv = attachedSurface ?: return false
        return viewportPicker.dispatchStylusContextPick(sv, xPx, yPx) { hit ->
            (onStylusContextMenu ?: onWorldPick)?.invoke(hit)
        }
    }

    internal val attachmentTriangleLookup: (SimObject) -> Int = { obj ->
        val sculpt = obj.sculpt
        if (sculpt != null && sculpt.kind == SculptKind.MESH) {
            meshes.peekTriangleCount(sculpt.assetId) ?: AvatarComplexity.defaultTriangleEstimate(obj)
        } else {
            AvatarComplexity.defaultTriangleEstimate(obj)
        }
    }

    internal val attachmentFaceCountLookup: (SimObject) -> Int? = { obj ->
        drawnFaceCount(obj.localId)?.takeIf { it > 0 }
            ?: obj.sculpt?.takeIf { it.kind == SculptKind.MESH }?.let { meshes.peekFaceCount(it.assetId) }
    }

    internal val attachmentIsRiggedLookup: (SimObject) -> Boolean = { obj ->
        isDrawnRiggedAttachment(obj.localId) ||
            (obj.sculpt?.takeIf { it.kind == SculptKind.MESH }?.let { meshes.peekIsRigged(it.assetId) } == true)
    }

    internal val attachmentNameLookup: (SimObject) -> String? = { obj ->
        session.objectPropertiesFor(obj.localId, obj.fullId)?.name
    }

    internal fun isViewportHoverSuppressed(): Boolean = viewportTouchSuppressed || viewportHoverSuppressed

    override fun cancelActiveTouchGestures() {
        runOnMainThread { activeTouchController?.dispatchCancel() }
    }

    override fun setViewportTouchSuppressed(suppressed: Boolean) {
        viewportTouchSuppressed = suppressed
        if (suppressed) {
            clearViewportHover()
        }
        runOnMainThread {
            activeTouchController?.setTouchInputSuppressed(viewportTouchSuppressed)
        }
    }

    override fun setViewportHoverSuppressed(suppressed: Boolean) {
        viewportHoverSuppressed = suppressed
        if (suppressed) {
            clearViewportHover()
        }
    }

    override fun clearViewportHover() {
        viewportPicker.clearHover()
        _hoveredWorldTarget.value = null
        runOnMainThread {
            attachedSurface?.clearMouseHoverState(notifyExit = false)
        }
    }

    internal fun dispatchViewportHover(
        sv: WorldSurfaceView,
        hoverX: Float,
        hoverY: Float,
        viewWidth: Int,
        viewHeight: Int,
    ) {
        if (isViewportHoverSuppressed()) {
            clearViewportHover()
            return
        }
        viewportPicker.dispatchViewportHover(
            hoverX = hoverX,
            hoverY = hoverY,
            viewWidth = viewWidth,
            viewHeight = viewHeight,
            resolveHudLabel = { localId, hudRootId -> resolveHoverHudLabel(localId, hudRootId) },
            resolveWorldLabel = { hit -> resolveHoverWorldLabel(hit) },
            postToMainThread = { action -> sv.post(action) },
            onHoverTarget = { target ->
                if (isViewportHoverSuppressed()) {
                    _hoveredWorldTarget.value = null
                    if (attachedSurface === sv) {
                        sv.clearMouseHoverState(notifyExit = false)
                    }
                    return@dispatchViewportHover
                }
                _hoveredWorldTarget.value = target
                if (attachedSurface === sv) {
                    sv.applyHoverPointerIcon(target?.isInteractive == true)
                }
            },
            isHoverSuppressed = { isViewportHoverSuppressed() },
        )
    }

    internal fun resolveHoverHudLabel(localId: Long, hudRootId: Long): String {
        val prim = session.scene.get(localId)
        val root = session.scene.get(hudRootId)
        val primProps = session.objectPropertiesFor(localId, prim?.fullId)
        val rootProps = session.objectPropertiesFor(hudRootId, root?.fullId)
        return primProps?.name?.takeIf { it.isNotBlank() }
            ?: prim?.fullId?.let { session.knownName(it) }?.takeIf { it.isNotBlank() }
            ?: rootProps?.name?.takeIf { it.isNotBlank() }
            ?: root?.fullId?.let { session.knownName(it) }?.takeIf { it.isNotBlank() }
            ?: "HUD #$localId"
    }

    internal fun resolveHoverWorldLabel(hit: PickHit): String {
        val targetId = hit.fullId ?: hit.obj.fullId
        return if (hit.isAvatar) {
            targetId?.let { session.knownName(it) }?.takeIf { it.isNotBlank() }
                ?: "Resident"
        } else {
            val props = session.objectPropertiesFor(hit.obj.localId, targetId)
            props?.name?.takeIf { it.isNotBlank() }
                ?: targetId?.let { session.knownName(it) }?.takeIf { it.isNotBlank() }
                ?: "Object #${hit.obj.localId}"
        }
    }

    internal fun dispatchViewportTap(hostView: View, tapX: Float, tapY: Float): Boolean = viewportPicker.dispatchViewportTap(hostView, tapX, tapY)

    internal fun dispatchViewportDoubleTap(hostView: View, tapX: Float, tapY: Float): Boolean = viewportPicker.dispatchViewportDoubleTap(hostView, tapX, tapY)

    /** Cast a picking ray from screen pixel coordinates ([xPx], [yPx]) against the live scene. */
    fun pickAtScreen(
        xPx: Float,
        yPx: Float,
        widthPx: Int = viewportWidth,
        heightPx: Int = viewportHeight,
    ): PickHit? = viewportPicker.pickAtScreen(xPx, yPx, widthPx, heightPx)

    override fun pickAtScreen(xPx: Float, yPx: Float): PickHit? = pickAtScreen(xPx, yPx, viewportWidth, viewportHeight)

    internal fun createViewportTouchController(context: Context): ViewportTouchController {
        val viewConfig = ViewConfiguration.get(context)
        val touchSlop = viewConfig.scaledTouchSlop.toFloat().coerceAtLeast(16f)
        val doubleTapSlop = viewConfig.scaledDoubleTapSlop.toFloat().coerceAtLeast(touchSlop * 2f)
        hudControls.setTouchSlopPx(touchSlop)
        return ViewportTouchController(
            cameraRig = cameraRig,
            touchSlopPx = touchSlop,
            tapMaxDurationMs = ViewportTapDetector.DEFAULT_TAP_MAX_DURATION_MS,
            doubleTapTimeoutMs = ViewConfiguration.getDoubleTapTimeout().toLong().coerceAtLeast(150L),
            doubleTapSlopPx = doubleTapSlop,
            isHudEditActive = { isHudEditAllowedForTouch(gizmoController.isMeasureMode, hudControls::isHudEditActive) },
            onHudPinch = hudControls::onHudPinch,
            onHudPan = hudControls::onHudPan,
            onHudGrabDown = { view, x, y ->
                dispatchGuardedHudGrabDown(gizmoController.isMeasureMode, view, x, y, hudControls::onHudGrabDown)
            },
            onHudGrabMove = hudControls::onHudGrabMove,
            onHudGrabUp = hudControls::onHudGrabUp,
            onHudGrabCancel = hudControls::onHudGrabCancel,
            onGizmoGrabDown = { _, x, y, toolType -> gizmoController.onGizmoGrabDown(x, y, toolType) },
            onGizmoGrabMove = { _, x, y -> gizmoController.onGizmoGrabMove(x, y) },
            onGizmoGrabUp = { _, x, y -> gizmoController.onGizmoGrabUp(x, y) },
            onGizmoGrabCancel = gizmoController::onGizmoGrabCancel,
            onGizmoPressureUpdate = gizmoController::updatePointerPressure,
            canHandoffGizmoToTwoFingerCamera = { gizmoController.isTerrainSculptActive },
            onWorldGrabHold = { view, x, y -> !gizmoController.isMeasureMode && worldTouchGrab.onWorldGrabHold(view, x, y) },
            onWorldGrabMove = worldTouchGrab::onWorldGrabMove,
            onWorldGrabUp = worldTouchGrab::onWorldGrabUp,
            onWorldGrabCancel = worldTouchGrab::onWorldGrabCancel,
            isHapticsEnabled = { hapticsEnabled },
            isDoubleTapEnabled = { doubleTapLandEnabled && !diagnosticPickMode && !gizmoController.isMeasureMode },
            onFallbackTap = { view, x, y -> val _ = viewportPicker.dispatchViewportTap(view, x, y) },
            onFallbackDoubleTap = { view, x, y -> val _ = viewportPicker.dispatchViewportDoubleTap(view, x, y) },
            onStylusPrimaryButton = { view, x, y ->
                viewportPicker.dispatchStylusContextPick(view, x, y) { hit ->
                    (onStylusContextMenu ?: onWorldPick)?.invoke(hit)
                }
            },
            onSecondaryClick = { view, x, y ->
                val _ = viewportPicker.dispatchSecondaryPick(view, x, y)
            },
            onAltPrimaryFocusDown = { view, x, y ->
                viewportPicker.dispatchAltFocusPick(view, x, y)
            },
            isCameraPassthroughActive = { isCameraPassthroughActiveForTouch() },
            onPassthroughDrag = { panDx, panDy, viewHeight -> onCameraPassthroughDrag(panDx, panDy, viewHeight) },
            onPassthroughPinch = { pinchRatio -> onCameraPassthroughPinch(pinchRatio) },
            onPassthroughRecenterTap = { onCameraPassthroughRecenterTap() },
            onPassthroughTap = { x, y -> onCameraPassthroughTap(x, y) },
            isHudLoupeModeEnabled = { hudLoupeModeEnabled && !gizmoController.isMeasureMode },
            canStartHudLoupeAt = { view, x, y ->
                onHudLoupeStart != null && hudControls.canStartHudLoupeAt(view, x, y)
            },
            onHudLoupeStart = { _, x, y -> onHudLoupeStart?.invoke(x, y) == true },
            onHudLoupeMove = { _, x, y -> onHudLoupeMove?.invoke(x, y) },
            onHudLoupeCommit = { _, x, y -> onHudLoupeCommit?.invoke(x, y) },
            onHudLoupeCancel = { onHudLoupeCancel?.invoke() },
            isBoxSelectModeEnabled = { boxSelectModeEnabled },
            onMarqueeStart = { _, x, y ->
                activeMarqueeStartX = x
                activeMarqueeStartY = y
                onMarqueeRectChanged?.invoke(MarqueeSelectionRect(x, y, x, y))
            },
            onMarqueeMove = { _, x, y ->
                onMarqueeRectChanged?.invoke(
                    MarqueeSelectionRect(activeMarqueeStartX, activeMarqueeStartY, x, y),
                )
            },
            onMarqueeCommit = { view, startX, startY, endX, endY ->
                onMarqueeRectChanged?.invoke(null)
                val _ = viewportPicker.dispatchMarqueeSelect(view, startX, startY, endX, endY) { ids ->
                    onMarqueeSelectionResult?.invoke(ids)
                }
            },
            onMarqueeCancel = {
                onMarqueeRectChanged?.invoke(null)
            },
        )
    }

    internal fun attachViewportSurfaceListeners(sv: WorldSurfaceView, context: Context) {
        sv.onSurfaceTap = { x, y -> dispatchViewportTap(sv, x, y) }
        sv.onSurfaceDoubleTap = { x, y -> dispatchViewportDoubleTap(sv, x, y) }
        sv.virtualNodesProvider = { width, height -> collectVirtualAccessibilityNodes(width, height) }
        sv.virtualNodeClickHandler = { node, width, height -> handleVirtualNodeClick(node, width, height) }
        activeTouchController?.dispatchCancel()
        val touchController = createViewportTouchController(context).apply {
            setTouchInputSuppressed(viewportTouchSuppressed)
        }
        activeTouchController = touchController
        sv.isPointerGestureActiveProvider = { touchController.isPointerGestureActive }
        sv.isViewportPointerSuppressedProvider = { isViewportHoverSuppressed() }
        sv.onMouseHover = { x, y, width, height -> dispatchViewportHover(sv, x, y, width, height) }
        sv.onMouseHoverExit = { clearViewportHover() }
        sv.setOnTouchListener(touchController)
    }

    internal fun handleVirtualNodeClick(
        node: VirtualWorldNode,
        viewWidth: Int,
        viewHeight: Int,
    ): Boolean {
        if (destroyed) return false
        if (node.isHudPrim) {
            return activateVirtualHudPrim(node.localId, node.centerXPx, node.centerYPx, viewWidth, viewHeight)
        }
        if (diagnosticPickMode) {
            val sv = attachedSurface ?: return false
            return dispatchViewportTap(sv, node.centerXPx, node.centerYPx)
        }
        val obj = session.scene.get(node.localId) ?: return false
        val wt = session.scene.worldTransform(obj) ?: return false
        val eye = (if (isEffectiveStereoPreviewActiveForWidth(viewWidth)) lastStereoEyes?.first else null)?.eye
            ?: lastCameraPose.eye
        val dx = wt.first.x - eye.x
        val dy = wt.first.y - eye.y
        val dz = wt.first.z - eye.z
        val dist = sqrt(dx * dx + dy * dy + dz * dz)
        val picked = pickAtScreen(node.centerXPx, node.centerYPx, viewWidth, viewHeight)
            ?.takeIf { it.obj.localId == obj.localId }
            ?: WorldPicker.defaultTouchHit(obj, wt.first, dist)
        onWorldPick?.invoke(picked)
        return true
    }

    override fun start() {
        if (!started && !destroyed) {
            started = true
            val _ = framePacing.resetOnLifecycleTransition(resetRenderedTimestamp = true, resetLoadState = true)
            onStartResetBackendPacer()
            onStartLifecycleMonitoring()
            vsyncDirty = true
            postStartFrameCallback()
        }
    }

    override fun trimMemory(aggressive: Boolean) {
        trimMemory(if (aggressive) MemoryTrimTier.AGGRESSIVE else MemoryTrimTier.NORMAL)
    }

    override fun trimMemory(tier: MemoryTrimTier) {
        trimDispatcher.requestTrim(tier)
    }

    fun memoryResidencySnapshot(): RendererMemoryResidency {
        if (destroyed) {
            return RendererMemoryResidency(0L, 0L, false, 0)
        }
        val gpuMem = computeResidencyGpuMemoryBreakdown(GpuMemoryBreakdown())
        return RendererMemoryResidency(
            gpuTextureBytes = gpuMem.textureBytes,
            gpuGeometryBytes = gpuMem.geometryBytes,
            pendingTrim = pendingTrim.isPending,
            drawnCount = currentDrawnObjectCount(),
        )
    }

    override fun updateDeviceTier(tier: DeviceTier) {
        if (destroyed) return
        // A transition may have been consumed but not yet applied; a same-tier request can supersede it.
        pendingDeviceTier.request(tier)
    }

    override fun invalidateGpuCaches(
        flushTextures: Boolean,
        flushGeometry: Boolean,
        flushMedia: Boolean,
    ) {
        if (destroyed) return
        pendingGpuCacheFlush.request(
            flushTextures = flushTextures,
            flushGeometry = flushGeometry,
            flushMedia = flushMedia,
        )
    }

    internal fun drainPendingBudget() {
        val budget = pendingBudget.consume() ?: return
        val effectiveBudget = if (budget.deviceTier == deviceTier) {
            budget
        } else {
            recomputeMemoryBudgetForDeviceTier(budget, deviceTier)
        }
        applyResolvedBudgetOnRenderThread(effectiveBudget)
    }

    internal fun collectAndBudgetSceneCandidates(
        cullingParams: CubemapCullingParams,
        sceneVersion: Long,
        drawDistanceMeters: Float,
        culler: FrustumCuller?,
        filter: RenderDebugFilter,
        selfLocalId: Long?,
        isMouselook: Boolean,
        derenderedIds: Set<UUID>,
        blacklistVersion: Long,
        selfAvatarId: UUID?,
        camForward: Vec3,
        minScreenSizePx: Float,
        exemptLocalIds: Set<Long>,
        meshDecodeVersion: Long,
        jellyDollStateVersion: Long,
        crowdBudget: CrowdBudgetResolution,
        maxDrawnObjects: Int,
        maxAvatarDistanceMeters: Float?,
        maxAttachmentsPerAvatar: Int,
        alwaysShowFriends: Boolean,
        avatarOverrides: Map<UUID, AvatarRenderOverride>,
        avatarOverridesVersion: Long,
        occlusionEnabled: Boolean,
        occlusionConfig: OcclusionCullingConfig?,
        retainMouselookSelfForReflections: Boolean = false,
        waterHiddenLocalIds: Set<Long> = emptySet(),
        reflectionCuller: FrustumCuller? = null,
        waterHeight: Float = Float.NaN,
        localProbeVolume: LocalProbeCullingVolume? = null,
        planarMirrorCuller: FrustumCuller? = null,
        planarMirrorLocalId: Long? = null,
        sunShadowVolume: SunShadowCullingVolume? = null,
        projectorShadowFrustums: List<FrustumCuller> = emptyList(),
        maxShadowOnlyObjects: Int = 0,
        useNonDestructiveBackgroundPrepPeek: Boolean = false,
    ): SceneCullingOutcome {
        val camVec = cullingParams.camPos
        val vpHeight = cullingParams.viewportHeightPx
        val currentFov = cullingParams.fovYDegrees
        val culling = (
            if (cullingParams.bypassBackgroundPrepCache) {
                null
            } else if (useNonDestructiveBackgroundPrepPeek) {
                backgroundPrepWorker().peekIfFresh(
                    sceneVersion = sceneVersion,
                    camPos = camVec,
                    drawDistanceMeters = drawDistanceMeters,
                    isMouselook = isMouselook,
                    filter = filter,
                    selfLocalId = selfLocalId,
                    blacklistVersion = blacklistVersion,
                    camForward = camForward,
                    minScreenSizePx = minScreenSizePx,
                    viewportHeightPx = vpHeight,
                    fovYDegrees = currentFov,
                    exemptLocalIds = exemptLocalIds,
                    meshDecodeVersion = meshDecodeVersion,
                    jellyDollStateVersion = jellyDollStateVersion,
                    cullWorldAnimeshByScreenSize = crowdBudget.cullWorldAnimeshByScreenSize,
                    maxDrawnObjects = maxDrawnObjects,
                    minWorldGeometryShare = crowdBudget.minWorldGeometryShare,
                    reflectionEnabled = reflectionCuller != null,
                    waterHeight = waterHeight,
                    localProbeLocalId = localProbeVolume?.probeLocalId,
                    planarMirrorLocalId = planarMirrorLocalId,
                    friendIdsVersion = friendIdsVersion.get(),
                    maxAvatarDistanceMeters = maxAvatarDistanceMeters,
                    maxAttachmentsPerAvatar = maxAttachmentsPerAvatar,
                    alwaysShowFriends = alwaysShowFriends,
                    retainMouselookSelfForReflections = retainMouselookSelfForReflections,
                    avatarOverridesVersion = avatarOverridesVersion,
                    occlusionEnabled = occlusionEnabled,
                    sunShadowVolume = sunShadowVolume,
                    projectorShadowFrustums = projectorShadowFrustums,
                )
            } else {
                backgroundPrepWorker().consumeIfFresh(
                    sceneVersion = sceneVersion,
                    camPos = camVec,
                    drawDistanceMeters = drawDistanceMeters,
                    isMouselook = isMouselook,
                    filter = filter,
                    selfLocalId = selfLocalId,
                    blacklistVersion = blacklistVersion,
                    camForward = camForward,
                    minScreenSizePx = minScreenSizePx,
                    viewportHeightPx = vpHeight,
                    fovYDegrees = currentFov,
                    exemptLocalIds = exemptLocalIds,
                    meshDecodeVersion = meshDecodeVersion,
                    jellyDollStateVersion = jellyDollStateVersion,
                    cullWorldAnimeshByScreenSize = crowdBudget.cullWorldAnimeshByScreenSize,
                    maxDrawnObjects = maxDrawnObjects,
                    minWorldGeometryShare = crowdBudget.minWorldGeometryShare,
                    reflectionEnabled = reflectionCuller != null,
                    waterHeight = waterHeight,
                    localProbeLocalId = localProbeVolume?.probeLocalId,
                    planarMirrorLocalId = planarMirrorLocalId,
                    friendIdsVersion = friendIdsVersion.get(),
                    maxAvatarDistanceMeters = maxAvatarDistanceMeters,
                    maxAttachmentsPerAvatar = maxAttachmentsPerAvatar,
                    alwaysShowFriends = alwaysShowFriends,
                    retainMouselookSelfForReflections = retainMouselookSelfForReflections,
                    avatarOverridesVersion = avatarOverridesVersion,
                    occlusionEnabled = occlusionEnabled,
                    sunShadowVolume = sunShadowVolume,
                    projectorShadowFrustums = projectorShadowFrustums,
                )
            }
            ) ?: SharedSceneCuller.collectCandidates(
            scene = session.scene,
            camX = camVec.x,
            camY = camVec.y,
            camZ = camVec.z,
            drawDistanceMeters = drawDistanceMeters,
            culler = culler,
            filter = filter,
            selfLocalId = selfLocalId,
            isMouselook = isMouselook,
            waterHiddenLocalIds = waterHiddenLocalIds,
            isJellyDolled = isAvatarJellyDolledRef,
            derenderedIds = derenderedIds,
            selfAvatarId = selfAvatarId,
            minScreenSizePx = minScreenSizePx,
            viewportHeightPx = vpHeight,
            fovYDegrees = currentFov,
            exemptLocalIds = exemptLocalIds,
            priorVisibleLocalIds = lastVisibleCandidateIds,
            isHeadRiggedMesh = isHeadRiggedMeshRef,
            cullWorldAnimeshByScreenSize = crowdBudget.cullWorldAnimeshByScreenSize,
            reflectionCuller = reflectionCuller,
            mouselookSelfVisibility = mouselookSelfVisibilitySnapshot,
            localProbeVolume = localProbeVolume,
            planarMirrorCuller = planarMirrorCuller,
            sunShadowVolume = sunShadowVolume,
            projectorShadowFrustums = projectorShadowFrustums,
            scratch = sceneCullerScratch,
            occlusionConfig = occlusionConfig,
            friendAvatarIds = friendAvatarIds,
            maxAvatarDistanceMeters = maxAvatarDistanceMeters,
            maxAttachmentsPerAvatar = maxAttachmentsPerAvatar,
            isRiggedMesh = isRiggedMeshRef,
            alwaysShowFriends = alwaysShowFriends,
            retainMouselookSelfForReflections = retainMouselookSelfForReflections,
            avatarOverrides = avatarOverrides,
        )
        cubemapCapture.markSceneSynced(activeFrameCubemapToken)
        val candidates = culling.candidates
        lastVisibleCandidateIds.clear()
        for (i in 0 until candidates.size) {
            lastVisibleCandidateIds += candidates[i].obj.localId
        }
        val hasSecondaryReflections = retainMouselookSelfForReflections ||
            reflectionCuller != null ||
            localProbeVolume != null ||
            planarMirrorCuller != null
        val secondaryBudget = if (hasSecondaryReflections) {
            SharedSceneCuller.DEFAULT_MAX_SECONDARY_REFLECTION_OBJECTS
        } else {
            0
        }
        val budgetedCandidates = SharedSceneCuller.selectDrawBudgetCandidates(
            candidates = candidates,
            maxDrawnObjects = maxDrawnObjects,
            minWorldGeometryShare = crowdBudget.minWorldGeometryShare,
            maxSecondaryReflectionObjects = secondaryBudget,
            maxShadowOnlyObjects = maxShadowOnlyObjects,
        )
        sceneCullingOutcome.culling = culling
        sceneCullingOutcome.budgetedCandidates = budgetedCandidates
        sceneCullingOutcome.secondaryBudget = secondaryBudget
        sceneCullingOutcome.shadowBudget = maxShadowOnlyObjects
        return sceneCullingOutcome
    }

    internal fun scheduleBackgroundCullingIfStale(
        cullingParams: CubemapCullingParams,
        drawDistanceMeters: Float,
        culler: FrustumCuller?,
        filter: RenderDebugFilter,
        selfLocalId: Long?,
        isMouselook: Boolean,
        minScreenSizePx: Float,
        exemptLocalIds: Set<Long>,
        jellyDollStateVersion: Long,
        crowdBudget: CrowdBudgetResolution,
        maxDrawnObjects: Int,
        occlusionConfig: OcclusionCullingConfig?,
        maxAvatarDistanceMeters: Float?,
        maxAttachmentsPerAvatar: Int,
        alwaysShowFriends: Boolean,
        avatarOverrides: Map<UUID, AvatarRenderOverride>,
        avatarOverridesVersion: Long,
        retainMouselookSelfForReflections: Boolean = false,
        waterHiddenLocalIds: Set<Long> = emptySet(),
        reflectionCuller: FrustumCuller? = null,
        waterHeight: Float = Float.NaN,
        localProbeVolume: LocalProbeCullingVolume? = null,
        planarMirrorCuller: FrustumCuller? = null,
        planarMirrorLocalId: Long? = null,
        sunShadowVolume: SunShadowCullingVolume? = null,
        projectorShadowFrustums: List<FrustumCuller> = emptyList(),
    ) {
        if (destroyed || cullingParams.bypassBackgroundPrepCache) return
        backgroundPrepWorker().scheduleIfStale(
            cullingParams = cullingParams,
            scene = session.scene,
            drawDistanceMeters = drawDistanceMeters,
            culler = culler,
            filter = filter,
            selfLocalId = selfLocalId,
            isMouselook = isMouselook,
            waterHiddenLocalIds = waterHiddenLocalIds,
            isAvatarJellyDolled = isAvatarJellyDolledRef,
            derenderedIds = assetBlacklist.objectAndAvatarIds,
            selfAvatarId = session.selfId,
            blacklistVersion = blacklistVersion.get(),
            minScreenSizePx = minScreenSizePx,
            exemptLocalIds = exemptLocalIds,
            priorVisibleLocalIds = lastVisibleCandidateIds,
            meshDecodeVersion = meshes.decodeCompletionVersion,
            isHeadRiggedMesh = isHeadRiggedMeshRef,
            jellyDollStateVersion = jellyDollStateVersion,
            crowdBudget = crowdBudget,
            maxDrawnObjects = maxDrawnObjects,
            reflectionCuller = reflectionCuller,
            waterHeight = waterHeight,
            localProbeVolume = localProbeVolume,
            planarMirrorCuller = planarMirrorCuller,
            planarMirrorLocalId = planarMirrorLocalId,
            occlusionConfig = occlusionConfig,
            friendAvatarIds = friendAvatarIds,
            friendIdsVersion = friendIdsVersion.get(),
            maxAvatarDistanceMeters = maxAvatarDistanceMeters,
            maxAttachmentsPerAvatar = maxAttachmentsPerAvatar,
            isRiggedMesh = isRiggedMeshRef,
            alwaysShowFriends = alwaysShowFriends,
            retainMouselookSelfForReflections = retainMouselookSelfForReflections,
            avatarOverrides = avatarOverrides,
            avatarOverridesVersion = avatarOverridesVersion,
            sunShadowVolume = sunShadowVolume,
            projectorShadowFrustums = projectorShadowFrustums,
        )
    }

    internal inline fun runOnMainThread(crossinline action: () -> Unit) {
        if (isMainThread()) {
            action()
        } else {
            postRunnableToMainThread(Runnable { action() })
        }
    }

    protected open fun isMainThread(): Boolean = Looper.myLooper() == Looper.getMainLooper()

    protected open fun postRunnableToMainThread(runnable: Runnable) {
        val _ = mainHandler.post(runnable)
    }

    protected open fun postRunnableDelayedToMainThread(runnable: Runnable, delayMs: Long) {
        val _ = mainHandler.postDelayed(runnable, delayMs)
    }

    protected open fun removeRunnableFromMainThread(runnable: Runnable) {
        mainHandler.removeCallbacks(runnable)
    }

    protected open fun isCameraPassthroughActiveForTouch(): Boolean = false

    protected open fun onCameraPassthroughDrag(panDx: Float, panDy: Float, viewHeight: Int) = Unit

    protected open fun onCameraPassthroughPinch(pinchRatio: Float) = Unit

    protected open fun onCameraPassthroughRecenterTap() = Unit

    protected open fun onCameraPassthroughTap(x: Float, y: Float) = onCameraPassthroughRecenterTap()

    protected open fun onStartResetBackendPacer() = Unit

    protected open fun onStartLifecycleMonitoring() = Unit

    protected open fun postStartFrameCallback() = Unit

    protected open fun isEffectiveStereoPreviewActiveForWidth(width: Int): Boolean = resolveEffectiveStereoPreviewActive()

    protected abstract fun backgroundPrepWorker(): BackgroundFramePrepWorker

    protected abstract fun isAvatarJellyDolled(localId: Long): Boolean

    protected abstract fun collectVirtualAccessibilityNodes(viewWidth: Int, viewHeight: Int): List<VirtualWorldNode>

    protected abstract fun onDrainPendingTrimWhenStopped()

    protected abstract fun computeResidencyGpuMemoryBreakdown(out: GpuMemoryBreakdown): GpuMemoryBreakdown

    protected abstract fun currentDrawnObjectCount(): Int

    protected abstract fun applyResolvedBudgetOnRenderThread(budget: MemoryBudgetProfile)

    internal abstract fun effectiveLodFactor(): Float

    internal open fun currentBudgetTier(): AdaptiveFrameGovernor.BudgetTier = framePacing.currentBudget.tier

    internal open fun isEffectiveBatterySaverActive(): Boolean = framePacing.effectiveBatterySaver

    internal open fun isEffectiveThermalThrottlingActive(): Boolean = framePacing.appliedThermalTier == ThermalHeadroomTier.THROTTLED

    protected abstract fun resolveEffectiveStereoPreviewActive(): Boolean

    protected abstract fun avatarPoseFor(localId: Long): AvatarPose?

    protected abstract fun animeshPoseFor(localId: Long): AvatarPose?

    protected open fun gizmoOwnLocalId(): Long? = ownLocalId

    protected abstract fun pickHudAt(x: Float, y: Float, viewWidth: Int, viewHeight: Int): HudPickHit?

    protected abstract fun pickSpecificHud(
        hudRootId: Long,
        x: Float,
        y: Float,
        viewWidth: Int,
        viewHeight: Int,
        targetLocalId: Long?,
    ): HudPickHit?

    protected abstract fun tapHud(x: Float, y: Float, viewWidth: Int, viewHeight: Int): HudTapOutcome

    protected abstract fun activateVirtualHudPrim(
        localId: Long,
        centerX: Float,
        centerY: Float,
        viewWidth: Int,
        viewHeight: Int,
    ): Boolean

    protected abstract fun buildDiagnosticRayTargets(pose: CameraPose, fovDegrees: Float): List<SharedPendingRayTarget>

    protected abstract fun applyAvatarComplexitySettings(
        maxArc: Int,
        overrides: Map<UUID, AvatarRenderOverride>,
        alwaysShowFriends: Boolean,
        friendIds: Set<UUID>,
    )

    protected abstract fun computeEffectiveMaxAvatarComplexity(): Int

    protected abstract fun setBackendGriefGuard(coordinator: GriefGuardCoordinator?)

    protected abstract fun setBackendForceJellyDollNonSelf(force: Boolean)

    protected abstract fun backendAvatarComplexityOf(avatarId: UUID): AvatarComplexityReport?

    protected abstract var backendOnSelfComplexityUpdated: ((AvatarComplexityReport?) -> Unit)?

    protected abstract fun backendSelfComplexityReport(): AvatarComplexityReport?

    protected abstract var backendOnNearbyComplexityUpdated: ((Map<UUID, AvatarComplexityReport>) -> Unit)?

    protected abstract fun backendNearbyComplexityReports(): Map<UUID, AvatarComplexityReport>

    protected abstract fun drawnFaceCount(localId: Long): Int?

    protected abstract fun isDrawnRiggedAttachment(localId: Long): Boolean
}
