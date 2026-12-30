package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.diagnostics.DiagnosticPickHit
import app.linkpoint.core.parcel.BanLineMode
import app.linkpoint.core.scene.AssetBlacklistSnapshot
import app.linkpoint.core.scene.AvatarComplexity
import app.linkpoint.core.scene.AvatarComplexityReport
import app.linkpoint.core.scene.AvatarPose
import app.linkpoint.core.scene.AvatarRenderOverride
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.GriefGuardCoordinator
import app.linkpoint.core.scene.MeshFetcher
import app.linkpoint.core.scene.MouselookSelfVisibilitySnapshot
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.ProceduralArrayGhostPreview
import app.linkpoint.core.scene.SculptFetcher
import app.linkpoint.core.scene.SculptKind
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.SpatialPin
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.RlvaVisionSphereState
import app.linkpoint.viewer.MemoryBudgetProfile
import app.linkpoint.viewer.world.shared.AvatarNameplateRenderConfig
import app.linkpoint.viewer.world.shared.AvatarVisibilityFilter
import app.linkpoint.viewer.world.shared.GizmoHandleId
import app.linkpoint.viewer.world.shared.HudTapOutcome
import app.linkpoint.viewer.world.shared.ObjectBudgetBadgeData
import app.linkpoint.viewer.world.shared.ProjectedGizmoState
import app.linkpoint.viewer.world.shared.ProjectedLookAtCrosshair
import app.linkpoint.viewer.world.shared.ProjectedPointAtBeam
import app.linkpoint.viewer.world.shared.ProjectedScriptErrorBadge
import app.linkpoint.viewer.world.shared.ProjectedVoiceCaptionInput
import app.linkpoint.viewer.world.shared.ProjectedWorldLabel
import app.linkpoint.viewer.world.shared.SharedHudControlCoordinator
import app.linkpoint.viewer.world.shared.SharedInWorldTouchGrabCoordinator
import app.linkpoint.viewer.world.shared.SharedPendingRayTarget
import app.linkpoint.viewer.world.shared.SharedProjectedWorldLabelCoordinator
import app.linkpoint.viewer.world.shared.SharedRenderResourcePool
import app.linkpoint.viewer.world.shared.SharedViewportPickCoordinator
import app.linkpoint.viewer.world.shared.SharedWorldPickingSupport
import app.linkpoint.viewer.world.shared.ViewportGizmoCallbacks
import app.linkpoint.viewer.world.shared.ViewportGizmoConfig
import app.linkpoint.viewer.world.shared.ViewportGizmoController
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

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

    /** OpenXR-ready side-by-side stereo rendering preview (split viewport). */
    @Volatile
    override var stereoPreviewEnabled: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                onStereoPreviewEnabledChanged(value)
            }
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

    private var cachedAvatarVisibilityFilter: AvatarVisibilityFilter? = null

    /**
     * Returns an immutable [AvatarVisibilityFilter] snapshot for the active frame, reusing the
     * cached instance when none of the policy inputs have changed.
     */
    internal fun resolveAvatarVisibilityFilter(
        renderFriendsOnly: Boolean = renderDebugFilter.renderFriendsOnly,
        maxAvatarDistanceMeters: Float?,
        isolatedLocalId: Long? = renderDebugFilter.isolatedLocalId,
        selfLocalId: Long?,
        ownAvatarId: UUID?,
    ): AvatarVisibilityFilter {
        val friends = friendAvatarIds
        val existing = cachedAvatarVisibilityFilter
        if (existing != null &&
            existing.renderFriendsOnly == renderFriendsOnly &&
            existing.friendAvatarIds === friends &&
            existing.maxAvatarDistanceMeters == maxAvatarDistanceMeters &&
            existing.isolatedLocalId == isolatedLocalId &&
            existing.selfLocalId == selfLocalId &&
            existing.ownAvatarId == ownAvatarId
        ) {
            return existing
        }
        return AvatarVisibilityFilter(
            renderFriendsOnly = renderFriendsOnly,
            friendAvatarIds = friends,
            maxAvatarDistanceMeters = maxAvatarDistanceMeters,
            isolatedLocalId = isolatedLocalId,
            selfLocalId = selfLocalId,
            ownAvatarId = ownAvatarId,
        ).also { cachedAvatarVisibilityFilter = it }
    }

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
        lodFactorProvider = { lodFactor },
        animeshPoseProvider = { animeshPoseFor(it) },
        avatarPoseProvider = { avatarPoseFor(it) },
        heightmapProvider = { session.heightmap },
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
