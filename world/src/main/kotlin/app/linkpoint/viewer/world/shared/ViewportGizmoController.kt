package app.linkpoint.viewer.world.shared

import android.view.MotionEvent
import app.linkpoint.core.scene.AvatarLimbIkSolver
import app.linkpoint.core.scene.AvatarPose
import app.linkpoint.core.scene.AvatarPoseState
import app.linkpoint.core.scene.AvatarRig
import app.linkpoint.core.scene.BoneRotationDeg
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.IkLimb
import app.linkpoint.core.scene.PoseBoneGroup
import app.linkpoint.core.scene.PrimAlignSolver
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.SoundRadiusPreviewOverride
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WorldAabb
import app.linkpoint.core.scene.WorldPicker
import app.linkpoint.core.terrain.Heightmap
import app.linkpoint.viewer.world.WorldGizmoHaptic
import app.linkpoint.viewer.world.WorldHostBridge
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Active tool context driving [ViewportGizmoController]. */
enum class ViewportGizmoKind {
    NONE,
    BUILD_STUDIO,
    AVATAR_POSER,
    TERRAIN_SCULPT,
}

/** Configuration pushed from UI (`WorldScreen`) into [ViewportGizmoController]. */
data class ViewportGizmoConfig(
    val kind: ViewportGizmoKind = ViewportGizmoKind.NONE,
    val mode: GizmoMode = GizmoMode.TRANSLATE,
    val coordFrame: GizmoCoordFrame = GizmoCoordFrame.WORLD,
    val snapEnabled: Boolean = false,
    val gridSnapMeters: Float = DEFAULT_GRID_SNAP_METERS,
    val angleSnapDegrees: Float = DEFAULT_ANGLE_SNAP_DEGREES,
    val scaleSnapMeters: Float = DEFAULT_SCALE_SNAP_METERS,
    val isObjectLocked: Boolean = false,
    val buildEditLinkedMode: Boolean = false,
    val buildMultiSelectMode: Boolean = false,
    val selectedLocalIds: List<Long> = emptyList(),
    val poserGroup: PoseBoneGroup = PoseBoneGroup.HEAD_SPINE,
    val selectedBoneName: String = PoseBoneGroup.HEAD_SPINE.joints.first().boneName,
    val avatarPoseState: AvatarPoseState = AvatarPoseState.INACTIVE,
    val poserIkMode: Boolean = false,
    val groundedFeet: Set<IkLimb> = emptySet(),
    val density: Float = 2f,
    val measurePointA: Vec3? = null,
    val measurePointB: Vec3? = null,
    val measureShowAvatarSilhouette: Boolean = false,
    val measureAvatarHeightMeters: Float = ViewportGizmoProjector.DEFAULT_AVATAR_HEIGHT_METERS,
    val terrainActionLabel: String = "Raise",
    val terrainRadiusMeters: Float = 4f,
    val terrainBaseSeconds: Float = 0.25f,
    val terrainCameraMode: Boolean = false,
    val terrainSampleMode: Boolean = false,
    val terrainBlocked: Boolean = false,
    val terrainLockedHeightMeters: Float? = null,
    val subObjectMode: Boolean = false,
    val subObjectLocalId: Long? = null,
    val subObjectPivotWorld: Vec3? = null,
    val showLightRadius: Boolean = false,
    val showSoundRadius: Boolean = false,
    val soundRadiusPreviewOverride: SoundRadiusPreviewOverride? = null,
    val showHiddenSelection: Boolean = false,
    val referenceObjectLocalId: Long? = null,
    val editAxisAtRoot: Boolean = false,
) {
    companion object {
        const val DEFAULT_GRID_SNAP_METERS: Float = 0.25f
        const val DEFAULT_ANGLE_SNAP_DEGREES: Float = 15f
        const val DEFAULT_SCALE_SNAP_METERS: Float = 0.05f
        val INACTIVE = ViewportGizmoConfig()
    }
}

/** Callbacks wired from `WorldScreen` to bridge gizmo edits to `ViewerSession`, `PoserDrawer`, and `WorldHapticEngine`. */
data class ViewportGizmoCallbacks(
    val onBuildTransformApply: (
        updates: List<GizmoBuildTransformUpdate>,
        isFinal: Boolean,
        beforePositions: Map<Long, Vec3>,
    ) -> Unit = { _, _, _ -> },
    val onPoserSelectBone: (boneName: String) -> Unit = {},
    val onPoserBoneDrag: (boneName: String, rotation: BoneRotationDeg, isFinal: Boolean) -> Unit = { _, _, _ -> },
    val onPoserIkSolve: (boneRotations: Map<String, BoneRotationDeg>, isFinal: Boolean) -> Unit = { _, _ -> },
    val onMeasurePinDrag: (pin: MeasurePinId, worldPoint: Vec3, isFinal: Boolean) -> Unit = { _, _, _ -> },
    val onTerrainSculptStroke: (worldPoint: Vec3, seconds: Float, pressure: Float?) -> Unit = { _, _, _ -> },
    val onTerrainSampleHeight: (heightMeters: Float) -> Unit = {},
    val onTerrainHoverUpdate: (worldPoint: Vec3?, pressure: Float?) -> Unit = { _, _ -> },
    val onHapticEvent: (WorldGizmoHaptic) -> Unit = {},
    val onBuildTransformCancel: () -> Unit = {},
    val onSubObjectTranslate: (localId: Long, localDelta: Vec3, isFinal: Boolean) -> Unit = { _, _, _ -> },
    val onSubObjectTranslateCancel: () -> Unit = {},
)

/**
 * Shared, backend-agnostic gizmo state and drag controller composed by both Filament
 * (`WorldRenderer`) and OpenGL ES (`GlesWorldRenderer`).
 *
 * Projects Build Studio, Avatar Poser, and Terrain Sculpt gizmos every frame via
 * [ViewportGizmoProjector], handles pointer-ID-scoped touch grabs from
 * [app.linkpoint.viewer.world.ViewportTouchController], hit-tests 30 Hz stylus hover updates
 * from [app.linkpoint.viewer.world.StylusHoverTracker], and emits throttled transform / terrain
 * updates plus LRA haptic detents.
 */
class ViewportGizmoController(
    private val scene: SceneStore,
    private val ownLocalIdProvider: () -> Long?,
    private val avatarPoseProvider: (Long) -> AvatarPose? = { null },
    private val heightmapProvider: () -> Heightmap? = { null },
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val networkThrottleMs: Long = DEFAULT_NETWORK_THROTTLE_MS,
    private val terrainStrokeThrottleMs: Long = DEFAULT_TERRAIN_STROKE_THROTTLE_MS,
) {
    private data class CameraSnapshot(
        val pose: CameraPose,
        val fovDegrees: Float,
        val nearPlane: Float,
        val farPlane: Float,
        val viewportWidth: Int,
        val viewportHeight: Int,
        val activeViewportWidth: Int,
        val viewportOffsetX: Int,
        val nowNanos: Long,
    )

    private data class BuildObjectBaseline(
        val localId: Long,
        val parentId: Long,
        val parentWorldRot: Quat,
        val localPosition: Vec3,
        val worldPosition: Vec3,
        val localRotation: Quat,
        val worldRotation: Quat,
        val scale: Vec3,
    )

    private data class ActiveBuildDrag(
        val mode: GizmoMode,
        val axis: GizmoAxis,
        val pivotWorld: Vec3,
        val axisDir: Vec3,
        val tangentRef: Vec3,
        val handleLengthMeters: Float,
        val startParam: Float,
        val baselines: List<BuildObjectBaseline>,
        var lastSnappedStepIndex: Int? = null,
        var lastRawValue: Float = 0f,
        var lastNetworkSendMs: Long = 0L,
        var latestUpdates: List<GizmoBuildTransformUpdate> = emptyList(),
    )

    private data class ActivePoserDrag(
        val boneName: String,
        val axis: GizmoAxis,
        val pivotWorld: Vec3,
        val axisDir: Vec3,
        val tangentRef: Vec3,
        val startAngleDeg: Float,
        val baselineRotation: BoneRotationDeg,
        var lastSnappedStepIndex: Int? = null,
        var lastRawAngleDeg: Float = 0f,
        var latestRotation: BoneRotationDeg = baselineRotation,
    )

    private data class ActivePoserIkDrag(
        val limb: IkLimb,
        val startWorldPoint: Vec3,
        val planeNormal: Vec3,
        val avatarWorldPos: Vec3,
        val avatarWorldRot: Quat,
        val baselineAvatarPose: AvatarPose,
        val baselineRotations: Map<String, BoneRotationDeg>,
        var latestRotations: Map<String, BoneRotationDeg> = baselineRotations,
    )

    private data class ActiveMeasurePinDrag(
        val pin: MeasurePinId,
        val startWorldPoint: Vec3,
        val planeNormal: Vec3,
        var latestWorldPoint: Vec3 = startWorldPoint,
        var lastSnappedStepKey: Triple<Int, Int, Int>? = null,
    )

    private data class ActiveSubObjectDrag(
        val localId: Long,
        val axis: GizmoAxis,
        val startPivotWorld: Vec3,
        val axisDir: Vec3,
        val startParam: Float,
        val primWorldRot: Quat,
        val primScale: Vec3,
        var currentPivotWorld: Vec3 = startPivotWorld,
        var latestLocalDelta: Vec3 = Vec3.ZERO,
        var lastSnappedStepIndex: Int? = null,
        var lastRawValue: Float = 0f,
    )

    private val lock = Any()
    private val _gizmoState = MutableStateFlow(ProjectedGizmoState.INACTIVE)
    val gizmoState: StateFlow<ProjectedGizmoState> = _gizmoState.asStateFlow()

    @Volatile private var config: ViewportGizmoConfig = ViewportGizmoConfig.INACTIVE

    @Volatile private var callbacks: ViewportGizmoCallbacks = ViewportGizmoCallbacks()

    private var lastCamera: CameraSnapshot? = null
    private var hoveredHandle: GizmoHandleId? = null
    private var activeHandle: GizmoHandleId? = null
    private var activeDeltaLabel: String? = null
    private var activeBuildDrag: ActiveBuildDrag? = null
    private var activePoserDrag: ActivePoserDrag? = null
    private var activePoserIkDrag: ActivePoserIkDrag? = null
    private var activeMeasurePinDrag: ActiveMeasurePinDrag? = null
    private var activeSubObjectDrag: ActiveSubObjectDrag? = null
    private var activeTerrainStroke: Boolean = false
    private var terrainBrushWorldPoint: Vec3? = null
    private var lastTerrainStrokeSendMs: Long = 0L
    private var lastPointerToolType: Int = MotionEvent.TOOL_TYPE_FINGER
    private var lastPointerPressure: Float = 1f

    /** True when Terrain Sculpt is active in Sculpt mode (enabling two-finger camera handoff). */
    val isTerrainSculptActive: Boolean
        get() = config.kind == ViewportGizmoKind.TERRAIN_SCULPT && !config.terrainCameraMode

    /** Records the latest touch/stylus pressure from [MotionEvent] before grab down/move. */
    fun updatePointerPressure(pressure: Float, toolType: Int) {
        synchronized(lock) {
            lastPointerToolType = toolType
            lastPointerPressure = if (pressure.isFinite() && pressure > 0f) {
                pressure.coerceIn(0.05f, 1.0f)
            } else {
                1.0f
            }
        }
    }

    /** True from the configured tool, even before the first camera projection. */
    val isMeasureMode: Boolean
        get() = synchronized(lock) { config.kind == ViewportGizmoKind.BUILD_STUDIO && config.mode == GizmoMode.MEASURE }

    fun configure(next: ViewportGizmoConfig) {
        synchronized(lock) {
            val kindChanged = config.kind != next.kind
            val modeChanged = config.mode != next.mode
            val subObjectChanged = config.subObjectMode != next.subObjectMode ||
                config.subObjectLocalId != next.subObjectLocalId
            val ikModeChanged = config.poserIkMode != next.poserIkMode
            config = next
            if (kindChanged || modeChanged || subObjectChanged || ikModeChanged || next.kind == ViewportGizmoKind.NONE) {
                activeBuildDrag = null
                activePoserDrag = null
                activePoserIkDrag = null
                activeMeasurePinDrag = null
                activeSubObjectDrag = null
                activeTerrainStroke = false
                if (kindChanged || next.kind == ViewportGizmoKind.NONE) {
                    terrainBrushWorldPoint = null
                    lastTerrainStrokeSendMs = 0L
                }
                activeHandle = null
                activeDeltaLabel = null
                hoveredHandle = null
            }
            if (next.kind == ViewportGizmoKind.NONE) {
                _gizmoState.value = ProjectedGizmoState.INACTIVE
                return
            }
            reprojectLocked()
        }
    }

    fun setCallbacks(next: ViewportGizmoCallbacks?) {
        callbacks = next ?: ViewportGizmoCallbacks()
    }

    fun reset() {
        synchronized(lock) {
            lastCamera = null
            hoveredHandle = null
            activeHandle = null
            activeDeltaLabel = null
            activeBuildDrag = null
            activePoserDrag = null
            activeMeasurePinDrag = null
            activeSubObjectDrag = null
            activeTerrainStroke = false
            terrainBrushWorldPoint = null
            lastTerrainStrokeSendMs = 0L
            if (_gizmoState.value.active) {
                _gizmoState.value = ProjectedGizmoState.INACTIVE
            }
        }
    }

    /** Called once per rendered frame from both Filament and OpenGL ES renderers. */
    fun updateFrame(
        pose: CameraPose,
        fovDegrees: Float,
        nearPlane: Float,
        farPlane: Float,
        viewportWidth: Int,
        viewportHeight: Int,
        nowNanos: Long,
        destroyed: Boolean,
        cubemapPoseOverride: CameraPose?,
        stereoPreviewEnabled: Boolean,
        lastStereoEyes: Pair<CameraPose, CameraPose>?,
    ) {
        synchronized(lock) {
            if (destroyed || cubemapPoseOverride != null || viewportWidth <= 0 || viewportHeight <= 0) {
                if (_gizmoState.value.active) {
                    _gizmoState.value = ProjectedGizmoState.INACTIVE
                }
                return
            }
            val isStereo = stereoPreviewEnabled && viewportWidth >= 2
            val activePose = if (isStereo) lastStereoEyes?.first ?: pose else pose
            val vpWidth = if (isStereo) (viewportWidth / 2).coerceAtLeast(1) else viewportWidth
            lastCamera = CameraSnapshot(
                pose = activePose,
                fovDegrees = fovDegrees,
                nearPlane = nearPlane,
                farPlane = farPlane,
                viewportWidth = viewportWidth,
                viewportHeight = viewportHeight,
                activeViewportWidth = vpWidth,
                viewportOffsetX = 0,
                nowNanos = nowNanos,
            )
            if (config.kind == ViewportGizmoKind.NONE) {
                if (_gizmoState.value.active) {
                    _gizmoState.value = ProjectedGizmoState.INACTIVE
                }
                return
            }
            reprojectLocked()
        }
    }

    /**
     * Hit-tests a 30 Hz stylus hover event against the currently projected gizmo handles and
     * updates [ProjectedGizmoState.hoveredHandle] immediately without full-scene raycasting.
     */
    fun onStylusHover(
        action: Int,
        xPx: Float,
        yPx: Float,
    ): GizmoHandleId? {
        var terrainHoverPoint: Vec3? = null
        var notifyTerrainHover = false
        val hit = synchronized(lock) {
            val state = _gizmoState.value
            if (config.kind == ViewportGizmoKind.TERRAIN_SCULPT) {
                if (action == MotionEvent.ACTION_HOVER_EXIT) {
                    notifyTerrainHover = true
                    terrainHoverPoint = null
                    reprojectLocked()
                    return@synchronized null
                }
                val cam = lastCamera ?: return@synchronized null
                val picked = raycastTerrainLocked(cam, xPx, yPx)
                if (picked != null) {
                    terrainBrushWorldPoint = picked
                    terrainHoverPoint = picked
                    notifyTerrainHover = true
                    reprojectLocked()
                }
                return@synchronized null
            }
            if (!state.active || action == MotionEvent.ACTION_HOVER_EXIT) {
                if (hoveredHandle != null) {
                    hoveredHandle = null
                    _gizmoState.value = state.copy(hoveredHandle = null)
                }
                return@synchronized null
            }
            val radius = ViewportGizmoProjector.hitRadiusPx(MotionEvent.TOOL_TYPE_STYLUS, config.density)
            val handleHit = ViewportGizmoProjector.hitTestHandle(state, xPx, yPx, radius)
            if (handleHit != hoveredHandle) {
                hoveredHandle = handleHit
                _gizmoState.value = state.copy(hoveredHandle = handleHit)
            }
            handleHit
        }
        if (notifyTerrainHover) {
            callbacks.onTerrainHoverUpdate(terrainHoverPoint, null)
        }
        return hit
    }

    /**
     * Non-touch center-reticle trigger for terrain sculpting and elevation sampling.
     *
     * Raycasts the viewport center using [raycastTerrainLocked] (matching [reprojectLocked]),
     * updates [terrainBrushWorldPoint] and hover telemetry, respects [ViewportGizmoConfig.terrainBlocked]
     * and [terrainStrokeThrottleMs], and invokes [ViewportGizmoCallbacks.onTerrainSampleHeight] in
     * sample mode or [ViewportGizmoCallbacks.onTerrainSculptStroke] in sculpt mode.
     *
     * @param sampleOverride When non-null, explicitly forces sampling (`true`) or sculpting (`false`)
     *   regardless of [ViewportGizmoConfig.terrainSampleMode] or [ViewportGizmoConfig.terrainCameraMode]
     *   (used by explicit keypad panel actions). When `null`, follows the active gizmo configuration.
     */
    fun triggerTerrainReticleAction(sampleOverride: Boolean? = null): Boolean {
        var sampledHeight: Float? = null
        var terrainStroke: Triple<Vec3, Float, Float?>? = null
        var terrainHoverPoint: Vec3? = null
        val executed = synchronized(lock) {
            val cam = lastCamera ?: return@synchronized false
            if (config.kind != ViewportGizmoKind.TERRAIN_SCULPT) return@synchronized false
            if (sampleOverride == null && config.terrainCameraMode) return@synchronized false
            val centerX = cam.viewportOffsetX + cam.activeViewportWidth * 0.5f
            val centerY = cam.viewportHeight * 0.5f
            val picked = raycastTerrainLocked(cam, centerX, centerY) ?: return@synchronized false
            terrainBrushWorldPoint = picked
            terrainHoverPoint = picked
            val useSample = sampleOverride ?: config.terrainSampleMode
            if (useSample) {
                sampledHeight = picked.z
                activeTerrainStroke = false
                reprojectLocked()
                return@synchronized true
            }
            if (config.terrainBlocked) {
                activeTerrainStroke = false
                reprojectLocked()
                return@synchronized false
            }
            val nowMs = clockMs()
            if (lastTerrainStrokeSendMs != 0L && (nowMs - lastTerrainStrokeSendMs) < terrainStrokeThrottleMs) {
                activeTerrainStroke = false
                reprojectLocked()
                return@synchronized false
            }
            lastTerrainStrokeSendMs = nowMs
            val effectiveSeconds = computeTerrainStrokeSeconds(config.terrainBaseSeconds, null)
            activeTerrainStroke = false
            terrainStroke = Triple(picked, effectiveSeconds, null)
            reprojectLocked()
            true
        }

        terrainHoverPoint?.let { callbacks.onTerrainHoverUpdate(it, null) }
        if (!executed) return false
        sampledHeight?.let { h ->
            callbacks.onTerrainSampleHeight(h)
            callbacks.onHapticEvent(WorldGizmoHaptic.SnapDetent(isZeroCrossing = true))
            return true
        }
        terrainStroke?.let { (pt, secs, press) ->
            callbacks.onTerrainSculptStroke(pt, secs, press)
            callbacks.onHapticEvent(WorldGizmoHaptic.AxisSelect)
            return true
        }
        return false
    }

    /**
     * Touch-down handler wired into [app.linkpoint.viewer.world.ViewportTouchController.onGizmoGrabDown].
     * Returns `true` if a gizmo handle, joint pin, or terrain brush claimed the pointer; `false`
     * allows camera orbit, pinch zoom, and tap picking to proceed normally.
     */
    fun onGizmoGrabDown(
        xPx: Float,
        yPx: Float,
        toolType: Int = MotionEvent.TOOL_TYPE_FINGER,
        pressure: Float? = null,
    ): Boolean {
        val hapticToDispatch: WorldGizmoHaptic?
        var boneToSelect: String? = null
        var sampledHeight: Float? = null
        var terrainStroke: Triple<Vec3, Float, Float?>? = null
        var terrainHoverPoint: Vec3? = null
        var terrainHoverPressure: Float? = null
        val claimed = synchronized(lock) {
            val state = _gizmoState.value
            val cam = lastCamera ?: return@synchronized false
            if (config.kind == ViewportGizmoKind.TERRAIN_SCULPT) {
                if (config.terrainCameraMode) return@synchronized false
                val picked = raycastTerrainLocked(cam, xPx, yPx) ?: return@synchronized false
                terrainBrushWorldPoint = picked
                val effectivePressure = resolveStylusPressureLocked(toolType, pressure)
                terrainHoverPoint = picked
                terrainHoverPressure = effectivePressure
                if (config.terrainSampleMode) {
                    sampledHeight = picked.z
                    activeTerrainStroke = false
                    reprojectLocked()
                    return@synchronized true
                }
                if (config.terrainBlocked) {
                    activeTerrainStroke = false
                    reprojectLocked()
                    return@synchronized false
                }
                activeTerrainStroke = true
                val effectiveSeconds = computeTerrainStrokeSeconds(config.terrainBaseSeconds, effectivePressure)
                val nowMs = clockMs()
                if (lastTerrainStrokeSendMs == 0L || (nowMs - lastTerrainStrokeSendMs) >= terrainStrokeThrottleMs) {
                    lastTerrainStrokeSendMs = nowMs
                    terrainStroke = Triple(picked, effectiveSeconds, effectivePressure)
                }
                reprojectLocked()
                return@synchronized true
            }
            if (!state.active) return@synchronized false
            if (!state.isPoserMode && state.mode != GizmoMode.MEASURE && (state.locked || config.isObjectLocked)) {
                return@synchronized false
            }

            val radius = ViewportGizmoProjector.hitRadiusPx(toolType, config.density)
            val hit = ViewportGizmoProjector.hitTestHandle(state, xPx, yPx, radius)
                ?: return@synchronized false

            when (hit) {
                is GizmoHandleId.IkEffector -> {
                    val effector = state.ikEffectors.firstOrNull { it.limb == hit.limb }
                        ?: return@synchronized false
                    val selfId = ownLocalIdProvider()
                    val selfAvatar = selfId?.let { scene.get(it) } ?: return@synchronized false
                    val wt = scene.interpolatedWorldTransform(selfAvatar, cam.nowNanos)
                        ?: scene.worldTransform(selfAvatar)
                    val avPos = wt?.first ?: selfAvatar.position
                    val avRot = wt?.second ?: selfAvatar.rotation
                    val avPose = avatarPoseProvider(selfAvatar.localId)
                        ?: AvatarRig.computePose(selfAvatar.scale.z)
                    val planeNormal = (cam.pose.center - cam.pose.eye).normalized(1e-5f, Vec3(0f, 1f, 0f))
                    val baselineRotations = mapOf(
                        hit.limb.upperBone to (config.avatarPoseState.rotations[hit.limb.upperBone] ?: BoneRotationDeg.ZERO),
                        hit.limb.midBone to (config.avatarPoseState.rotations[hit.limb.midBone] ?: BoneRotationDeg.ZERO),
                    )
                    activePoserIkDrag = ActivePoserIkDrag(
                        limb = hit.limb,
                        startWorldPoint = effector.worldPoint,
                        planeNormal = planeNormal,
                        avatarWorldPos = avPos,
                        avatarWorldRot = avRot,
                        baselineAvatarPose = avPose,
                        baselineRotations = baselineRotations,
                        latestRotations = baselineRotations,
                    )
                    activeBuildDrag = null
                    activePoserDrag = null
                    activeMeasurePinDrag = null
                    activeSubObjectDrag = null
                    boneToSelect = hit.boneName
                    config = config.copy(selectedBoneName = hit.boneName)
                    activeHandle = hit
                    activeDeltaLabel = formatMetersDelta(0f)
                    _gizmoState.value = state.copy(activeHandle = hit, deltaLabel = activeDeltaLabel)
                    return@synchronized true
                }

                is GizmoHandleId.JointPin -> {
                    boneToSelect = hit.boneName
                    config = config.copy(selectedBoneName = hit.boneName)
                    activeHandle = null
                    activeDeltaLabel = null
                    reprojectLocked()
                    return@synchronized true
                }

                is GizmoHandleId.MeasurePin -> {
                    val startWorld = when (hit.pin) {
                        MeasurePinId.POINT_A -> config.measurePointA
                        MeasurePinId.POINT_B -> config.measurePointB
                    } ?: return@synchronized false
                    val planeNormal = (cam.pose.center - cam.pose.eye).normalized(1e-5f, Vec3(0f, 1f, 0f))
                    val initialSnapKey = if (config.snapEnabled && config.gridSnapMeters > 0f) {
                        Triple(
                            ViewportGizmoProjector.quantizeSnap(startWorld.x, config.gridSnapMeters).stepIndex,
                            ViewportGizmoProjector.quantizeSnap(startWorld.y, config.gridSnapMeters).stepIndex,
                            ViewportGizmoProjector.quantizeSnap(startWorld.z, config.gridSnapMeters).stepIndex,
                        )
                    } else {
                        null
                    }
                    activeMeasurePinDrag = ActiveMeasurePinDrag(
                        pin = hit.pin,
                        startWorldPoint = startWorld,
                        planeNormal = planeNormal,
                        lastSnappedStepKey = initialSnapKey,
                        latestWorldPoint = startWorld,
                    )
                    activeBuildDrag = null
                    activePoserDrag = null
                    activeHandle = hit
                    activeDeltaLabel = formatMeasureDistanceLabel(config.measurePointA, config.measurePointB)
                    _gizmoState.value = state.copy(activeHandle = hit, deltaLabel = activeDeltaLabel)
                    return@synchronized true
                }

                is GizmoHandleId.Axis -> {
                    val handle = state.handles.firstOrNull { it.axis == hit.axis }
                        ?: return@synchronized false
                    val ray = ViewportGizmoProjector.pointerRay(
                        xPx = xPx,
                        yPx = yPx,
                        pose = cam.pose,
                        fovDegrees = cam.fovDegrees,
                        viewportWidth = cam.activeViewportWidth,
                        viewportHeight = cam.viewportHeight,
                        viewportOffsetX = cam.viewportOffsetX,
                    )
                    if (state.isPoserMode) {
                        val startAngle = ViewportGizmoProjector.solveRayPlaneAngleDeg(
                            ray = ray,
                            pivot = state.pivotWorld,
                            planeNormal = handle.worldAxisDir,
                            refTangent = handle.worldTangentRef,
                        ) ?: return@synchronized false
                        val boneName = state.selectedBoneName ?: config.selectedBoneName
                        val baseRot = config.avatarPoseState.rotations[boneName] ?: BoneRotationDeg.ZERO
                        activePoserDrag = ActivePoserDrag(
                            boneName = boneName,
                            axis = hit.axis,
                            pivotWorld = state.pivotWorld,
                            axisDir = handle.worldAxisDir,
                            tangentRef = handle.worldTangentRef,
                            startAngleDeg = startAngle,
                            baselineRotation = baseRot,
                            lastSnappedStepIndex = null,
                            lastRawAngleDeg = 0f,
                            latestRotation = baseRot,
                        )
                        activeBuildDrag = null
                        activeSubObjectDrag = null
                        activeHandle = hit
                        activeDeltaLabel = formatAngleDelta(0f)
                        _gizmoState.value = state.copy(activeHandle = hit, deltaLabel = activeDeltaLabel)
                        return@synchronized true
                    } else if (config.subObjectMode) {
                        val localId = config.subObjectLocalId ?: return@synchronized false
                        val prim = scene.get(localId) ?: return@synchronized false
                        val worldRot = scene.interpolatedWorldTransform(prim, cam.nowNanos)?.second
                            ?: scene.worldTransform(prim)?.second
                            ?: prim.rotation
                        val startParam = ViewportGizmoProjector.solveRayAxisParameter(
                            ray = ray,
                            pivot = state.pivotWorld,
                            axisDir = handle.worldAxisDir,
                        ) ?: return@synchronized false
                        activeSubObjectDrag = ActiveSubObjectDrag(
                            localId = localId,
                            axis = hit.axis,
                            startPivotWorld = state.pivotWorld,
                            axisDir = handle.worldAxisDir,
                            startParam = startParam,
                            primWorldRot = worldRot,
                            primScale = prim.scale,
                        )
                        activeBuildDrag = null
                        activePoserDrag = null
                        activeHandle = hit
                        activeDeltaLabel = formatMetersDelta(0f)
                        _gizmoState.value = state.copy(activeHandle = hit, deltaLabel = activeDeltaLabel)
                        return@synchronized true
                    } else {
                        val baselines = captureBuildBaselinesLocked(cam.nowNanos)
                        if (baselines.isEmpty()) return@synchronized false
                        val startParam = if (state.mode == GizmoMode.ROTATE) {
                            ViewportGizmoProjector.solveRayPlaneAngleDeg(
                                ray = ray,
                                pivot = state.pivotWorld,
                                planeNormal = handle.worldAxisDir,
                                refTangent = handle.worldTangentRef,
                            )
                        } else {
                            ViewportGizmoProjector.solveRayAxisParameter(
                                ray = ray,
                                pivot = state.pivotWorld,
                                axisDir = handle.worldAxisDir,
                            )
                        } ?: return@synchronized false
                        activeBuildDrag = ActiveBuildDrag(
                            mode = state.mode,
                            axis = hit.axis,
                            pivotWorld = state.pivotWorld,
                            axisDir = handle.worldAxisDir,
                            tangentRef = handle.worldTangentRef,
                            handleLengthMeters = state.worldHandleLengthMeters,
                            startParam = startParam,
                            baselines = baselines,
                            lastNetworkSendMs = 0L,
                        )
                        activePoserDrag = null
                        activeHandle = hit
                        activeDeltaLabel = initialDeltaLabel(state.mode)
                        _gizmoState.value = state.copy(activeHandle = hit, deltaLabel = activeDeltaLabel)
                        return@synchronized true
                    }
                }
            }
        }

        if (!claimed) {
            terrainHoverPoint?.let { callbacks.onTerrainHoverUpdate(it, terrainHoverPressure) }
            return false
        }
        terrainHoverPoint?.let { callbacks.onTerrainHoverUpdate(it, terrainHoverPressure) }
        sampledHeight?.let { h ->
            callbacks.onTerrainSampleHeight(h)
            callbacks.onHapticEvent(WorldGizmoHaptic.SnapDetent(isZeroCrossing = true))
            return true
        }
        terrainStroke?.let { (pt, secs, press) ->
            callbacks.onTerrainSculptStroke(pt, secs, press)
            callbacks.onHapticEvent(WorldGizmoHaptic.AxisSelect)
            return true
        }
        hapticToDispatch = WorldGizmoHaptic.AxisSelect
        boneToSelect?.let { callbacks.onPoserSelectBone(it) }
        callbacks.onHapticEvent(hapticToDispatch)
        return true
    }

    /** Touch-move handler wired into [app.linkpoint.viewer.world.ViewportTouchController.onGizmoGrabMove]. */
    fun onGizmoGrabMove(
        xPx: Float,
        yPx: Float,
        pressure: Float? = null,
    ) {
        var buildUpdatesToSend: List<GizmoBuildTransformUpdate>? = null
        var beforePositions: Map<Long, Vec3> = emptyMap()
        var subObjectUpdateToSend: Pair<Long, Vec3>? = null
        var poserUpdateToSend: Pair<String, BoneRotationDeg>? = null
        var poserIkUpdateToSend: Map<String, BoneRotationDeg>? = null
        var measurePinUpdateToSend: Pair<MeasurePinId, Vec3>? = null
        var terrainStrokeToSend: Triple<Vec3, Float, Float?>? = null
        var terrainHoverPoint: Vec3? = null
        var terrainHoverPressure: Float? = null
        var detentHaptic: WorldGizmoHaptic? = null

        synchronized(lock) {
            val cam = lastCamera ?: return
            if (activeTerrainStroke && config.kind == ViewportGizmoKind.TERRAIN_SCULPT) {
                if (config.terrainBlocked || config.terrainCameraMode || config.terrainSampleMode) {
                    activeTerrainStroke = false
                    reprojectLocked()
                    return@synchronized
                }
                val picked = raycastTerrainLocked(cam, xPx, yPx) ?: return@synchronized
                terrainBrushWorldPoint = picked
                val effectivePressure = resolveStylusPressureLocked(lastPointerToolType, pressure)
                terrainHoverPoint = picked
                terrainHoverPressure = effectivePressure
                val nowMs = clockMs()
                if (lastTerrainStrokeSendMs == 0L || (nowMs - lastTerrainStrokeSendMs) >= terrainStrokeThrottleMs) {
                    lastTerrainStrokeSendMs = nowMs
                    val effectiveSeconds = computeTerrainStrokeSeconds(config.terrainBaseSeconds, effectivePressure)
                    terrainStrokeToSend = Triple(picked, effectiveSeconds, effectivePressure)
                }
                reprojectLocked()
                return@synchronized
            }
            val ray = ViewportGizmoProjector.pointerRay(
                xPx = xPx,
                yPx = yPx,
                pose = cam.pose,
                fovDegrees = cam.fovDegrees,
                viewportWidth = cam.activeViewportWidth,
                viewportHeight = cam.viewportHeight,
                viewportOffsetX = cam.viewportOffsetX,
            )

            val measureDrag = activeMeasurePinDrag
            if (measureDrag != null) {
                val rawPoint = WorldPicker.pick(
                    ray = ray,
                    scene = scene,
                    ignoreLocalId = ownLocalIdProvider(),
                    ignoreAvatars = true,
                )?.worldPoint ?: ViewportGizmoProjector.solveRayPlanePoint(
                    ray = ray,
                    planePoint = measureDrag.startWorldPoint,
                    planeNormal = measureDrag.planeNormal,
                ) ?: return

                val effectivePoint = if (config.snapEnabled && config.gridSnapMeters > 0f) {
                    val sx = ViewportGizmoProjector.quantizeSnap(rawPoint.x, config.gridSnapMeters)
                    val sy = ViewportGizmoProjector.quantizeSnap(rawPoint.y, config.gridSnapMeters)
                    val sz = ViewportGizmoProjector.quantizeSnap(rawPoint.z, config.gridSnapMeters)
                    val stepKey = Triple(sx.stepIndex, sy.stepIndex, sz.stepIndex)
                    if (measureDrag.lastSnappedStepKey != null && stepKey != measureDrag.lastSnappedStepKey) {
                        detentHaptic = WorldGizmoHaptic.SnapDetent(isZeroCrossing = false)
                    }
                    measureDrag.lastSnappedStepKey = stepKey
                    Vec3(sx.value, sy.value, sz.value)
                } else {
                    rawPoint
                }
                measureDrag.latestWorldPoint = effectivePoint
                config = when (measureDrag.pin) {
                    MeasurePinId.POINT_A -> config.copy(measurePointA = effectivePoint)
                    MeasurePinId.POINT_B -> config.copy(measurePointB = effectivePoint)
                }
                activeDeltaLabel = formatMeasureDistanceLabel(config.measurePointA, config.measurePointB)
                measurePinUpdateToSend = measureDrag.pin to effectivePoint
                reprojectLocked()
                return@synchronized
            }

            val poserIkDrag = activePoserIkDrag
            if (poserIkDrag != null) {
                val worldTarget = ViewportGizmoProjector.solveRayPlanePoint(
                    ray = ray,
                    planePoint = poserIkDrag.startWorldPoint,
                    planeNormal = poserIkDrag.planeNormal,
                ) ?: return
                val targetAvatarLocal = poserIkDrag.avatarWorldRot.normalized().inverse()
                    .rotate(worldTarget - poserIkDrag.avatarWorldPos)
                val solution = AvatarLimbIkSolver.solveLimb(
                    limb = poserIkDrag.limb,
                    targetAvatarLocal = targetAvatarLocal,
                    avatarPose = poserIkDrag.baselineAvatarPose,
                    currentPoseState = AvatarPoseState(
                        enabled = true,
                        rotations = poserIkDrag.baselineRotations,
                    ),
                )
                val solvedMap = solution.toRotationMap()
                poserIkDrag.latestRotations = solvedMap
                val dragDist = (worldTarget - poserIkDrag.startWorldPoint).length()
                activeDeltaLabel = formatMetersDelta(dragDist)
                config = config.copy(
                    avatarPoseState = config.avatarPoseState.copy(
                        enabled = true,
                        rotations = config.avatarPoseState.rotations + solvedMap,
                    ),
                )
                poserIkUpdateToSend = solvedMap
                reprojectLocked()
                return@synchronized
            }

            val poserDrag = activePoserDrag
            if (poserDrag != null) {
                val curAngle = ViewportGizmoProjector.solveRayPlaneAngleDeg(
                    ray = ray,
                    pivot = poserDrag.pivotWorld,
                    planeNormal = poserDrag.axisDir,
                    refTangent = poserDrag.tangentRef,
                ) ?: return
                val rawDelta = ViewportGizmoProjector.shortestAngleDeltaDeg(poserDrag.startAngleDeg, curAngle)
                val effectiveDelta = if (config.snapEnabled) {
                    val snap = ViewportGizmoProjector.quantizeSnap(rawDelta, config.angleSnapDegrees)
                    if (poserDrag.lastSnappedStepIndex != null && snap.stepIndex != poserDrag.lastSnappedStepIndex) {
                        detentHaptic = WorldGizmoHaptic.SnapDetent(isZeroCrossing = snap.stepIndex == 0)
                    }
                    poserDrag.lastSnappedStepIndex = snap.stepIndex
                    snap.value
                } else {
                    if (ViewportGizmoProjector.crossedZero(poserDrag.lastRawAngleDeg, rawDelta)) {
                        detentHaptic = WorldGizmoHaptic.SnapDetent(isZeroCrossing = true)
                    }
                    rawDelta
                }
                poserDrag.lastRawAngleDeg = rawDelta

                val updatedRot = applyPoserAxisDelta(poserDrag.baselineRotation, poserDrag.axis, effectiveDelta).clamped()
                poserDrag.latestRotation = updatedRot
                val axisValue = when (poserDrag.axis) {
                    GizmoAxis.X -> updatedRot.rollDeg
                    GizmoAxis.Y -> updatedRot.pitchDeg
                    GizmoAxis.Z -> updatedRot.yawDeg
                }
                activeDeltaLabel = formatAngleDelta(axisValue)
                config = config.copy(
                    avatarPoseState = config.avatarPoseState.copy(
                        enabled = true,
                        rotations = config.avatarPoseState.rotations + (poserDrag.boneName to updatedRot),
                    ),
                )
                poserUpdateToSend = poserDrag.boneName to updatedRot
                reprojectLocked()
                return@synchronized
            }

            val subDrag = activeSubObjectDrag
            if (subDrag != null) {
                val curT = ViewportGizmoProjector.solveRayAxisParameter(ray, subDrag.startPivotWorld, subDrag.axisDir)
                    ?: return
                val rawDelta = curT - subDrag.startParam
                val effectiveDelta = if (config.snapEnabled && config.gridSnapMeters > 0f) {
                    val snap = ViewportGizmoProjector.quantizeSnap(rawDelta, config.gridSnapMeters)
                    if (subDrag.lastSnappedStepIndex != null && snap.stepIndex != subDrag.lastSnappedStepIndex) {
                        detentHaptic = WorldGizmoHaptic.SnapDetent(isZeroCrossing = snap.stepIndex == 0)
                    }
                    subDrag.lastSnappedStepIndex = snap.stepIndex
                    snap.value
                } else {
                    if (ViewportGizmoProjector.crossedZero(subDrag.lastRawValue, rawDelta)) {
                        detentHaptic = WorldGizmoHaptic.SnapDetent(isZeroCrossing = true)
                    }
                    rawDelta
                }
                subDrag.lastRawValue = rawDelta
                val worldDelta = subDrag.axisDir * effectiveDelta
                val localDelta = SubObjectMeshProjector.worldDeltaToLocal(
                    worldDelta = worldDelta,
                    worldRot = subDrag.primWorldRot,
                    scale = subDrag.primScale,
                )
                subDrag.currentPivotWorld = subDrag.startPivotWorld + worldDelta
                subDrag.latestLocalDelta = localDelta
                activeDeltaLabel = formatMetersDelta(effectiveDelta)
                subObjectUpdateToSend = subDrag.localId to localDelta
                reprojectLocked()
                return@synchronized
            }

            val buildDrag = activeBuildDrag ?: return
            val updates = solveBuildDragLocked(buildDrag, ray) { haptic -> detentHaptic = haptic } ?: return
            buildDrag.latestUpdates = updates
            applyOptimisticLocalUpdates(updates)
            reprojectLocked()

            val nowMs = clockMs()
            if (buildDrag.lastNetworkSendMs == 0L || (nowMs - buildDrag.lastNetworkSendMs) >= networkThrottleMs) {
                buildDrag.lastNetworkSendMs = nowMs
                buildUpdatesToSend = updates
                beforePositions = buildDrag.baselines.associate { it.localId to it.localPosition }
            }
        }

        detentHaptic?.let { callbacks.onHapticEvent(it) }
        terrainHoverPoint?.let { callbacks.onTerrainHoverUpdate(it, terrainHoverPressure) }
        terrainStrokeToSend?.let { (pt, secs, press) -> callbacks.onTerrainSculptStroke(pt, secs, press) }
        measurePinUpdateToSend?.let { (pin, pt) -> callbacks.onMeasurePinDrag(pin, pt, false) }
        poserUpdateToSend?.let { (bone, rot) -> callbacks.onPoserBoneDrag(bone, rot, false) }
        poserIkUpdateToSend?.let { rotations -> callbacks.onPoserIkSolve(rotations, false) }
        subObjectUpdateToSend?.let { (id, localDelta) ->
            callbacks.onSubObjectTranslate(id, localDelta, false)
        }
        buildUpdatesToSend?.let { updates ->
            if (!isMeasureMode) callbacks.onBuildTransformApply(updates, false, beforePositions)
        }
    }

    /** Touch-up handler wired into [app.linkpoint.viewer.world.ViewportTouchController.onGizmoGrabUp]. */
    fun onGizmoGrabUp(
        xPx: Float,
        yPx: Float,
    ) {
        // Process final pointer coordinates before releasing.
        onGizmoGrabMove(xPx, yPx)

        var finalBuildUpdates: List<GizmoBuildTransformUpdate>? = null
        var beforePositions: Map<Long, Vec3> = emptyMap()
        var finalSubObjectUpdate: Pair<Long, Vec3>? = null
        var finalPoserUpdate: Pair<String, BoneRotationDeg>? = null
        var finalPoserIkUpdate: Map<String, BoneRotationDeg>? = null
        var finalMeasurePinUpdate: Pair<MeasurePinId, Vec3>? = null

        synchronized(lock) {
            val subDrag = activeSubObjectDrag
            if (subDrag != null) {
                finalSubObjectUpdate = subDrag.localId to subDrag.latestLocalDelta
                activeSubObjectDrag = null
            }
            val buildDrag = activeBuildDrag
            if (buildDrag != null) {
                if (buildDrag.latestUpdates.isNotEmpty()) {
                    finalBuildUpdates = buildDrag.latestUpdates
                    beforePositions = buildDrag.baselines.associate { it.localId to it.localPosition }
                }
                activeBuildDrag = null
            }
            val poserDrag = activePoserDrag
            if (poserDrag != null) {
                finalPoserUpdate = poserDrag.boneName to poserDrag.latestRotation
                activePoserDrag = null
            }
            val poserIkDrag = activePoserIkDrag
            if (poserIkDrag != null) {
                finalPoserIkUpdate = poserIkDrag.latestRotations
                activePoserIkDrag = null
            }
            val measureDrag = activeMeasurePinDrag
            if (measureDrag != null) {
                finalMeasurePinUpdate = measureDrag.pin to measureDrag.latestWorldPoint
                activeMeasurePinDrag = null
            }
            activeTerrainStroke = false
            activeHandle = null
            activeDeltaLabel = null
            reprojectLocked()
        }

        finalBuildUpdates?.let { updates ->
            if (!isMeasureMode) callbacks.onBuildTransformApply(updates, true, beforePositions)
        }
        finalSubObjectUpdate?.let { (id, localDelta) ->
            callbacks.onSubObjectTranslate(id, localDelta, true)
        }
        finalPoserUpdate?.let { (bone, rot) ->
            callbacks.onPoserBoneDrag(bone, rot, true)
        }
        finalPoserIkUpdate?.let { rotations ->
            callbacks.onPoserIkSolve(rotations, true)
        }
        finalMeasurePinUpdate?.let { (pin, pt) ->
            callbacks.onMeasurePinDrag(pin, pt, true)
        }
    }

    /** Cancel handler wired into [app.linkpoint.viewer.world.ViewportTouchController.onGizmoGrabCancel]. */
    fun onGizmoGrabCancel() {
        var cancelledBuildDrag = false
        var cancelledSubObjectDrag = false
        var restorePoser: Pair<String, BoneRotationDeg>? = null
        var restorePoserIk: Map<String, BoneRotationDeg>? = null
        var restoreMeasurePin: Pair<MeasurePinId, Vec3>? = null
        synchronized(lock) {
            if (activeSubObjectDrag != null) {
                activeSubObjectDrag = null
                cancelledSubObjectDrag = true
            }
            val buildDrag = activeBuildDrag
            if (buildDrag != null) {
                val restoreUpdates = buildDrag.baselines.map { base ->
                    GizmoBuildTransformUpdate(
                        localId = base.localId,
                        position = base.localPosition,
                        rotation = base.localRotation,
                        scale = base.scale,
                    )
                }
                applyOptimisticLocalUpdates(restoreUpdates)
                activeBuildDrag = null
                cancelledBuildDrag = true
            }
            val poserDrag = activePoserDrag
            if (poserDrag != null) {
                restorePoser = poserDrag.boneName to poserDrag.baselineRotation
                activePoserDrag = null
            }
            val poserIkDrag = activePoserIkDrag
            if (poserIkDrag != null) {
                restorePoserIk = poserIkDrag.baselineRotations
                activePoserIkDrag = null
            }
            val measureDrag = activeMeasurePinDrag
            if (measureDrag != null) {
                restoreMeasurePin = measureDrag.pin to measureDrag.startWorldPoint
                config = when (measureDrag.pin) {
                    MeasurePinId.POINT_A -> config.copy(measurePointA = measureDrag.startWorldPoint)
                    MeasurePinId.POINT_B -> config.copy(measurePointB = measureDrag.startWorldPoint)
                }
                activeMeasurePinDrag = null
            }
            activeTerrainStroke = false
            activeHandle = null
            activeDeltaLabel = null
            reprojectLocked()
        }
        if (cancelledBuildDrag) {
            callbacks.onBuildTransformCancel()
        }
        if (cancelledSubObjectDrag) {
            callbacks.onSubObjectTranslateCancel()
        }
        restorePoser?.let { (bone, rot) ->
            callbacks.onPoserBoneDrag(bone, rot, false)
        }
        restorePoserIk?.let { rotations ->
            callbacks.onPoserIkSolve(rotations, false)
        }
        restoreMeasurePin?.let { (pin, pt) ->
            callbacks.onMeasurePinDrag(pin, pt, false)
        }
    }

    private fun solveBuildDragLocked(
        drag: ActiveBuildDrag,
        ray: app.linkpoint.core.scene.Ray3,
        onDetent: (WorldGizmoHaptic) -> Unit,
    ): List<GizmoBuildTransformUpdate>? = when (drag.mode) {
        GizmoMode.TRANSLATE -> {
            val curT = ViewportGizmoProjector.solveRayAxisParameter(ray, drag.pivotWorld, drag.axisDir)
                ?: return null
            val rawDelta = curT - drag.startParam
            val effectiveDelta = resolveSnappedDelta(
                drag = drag,
                rawDelta = rawDelta,
                snapStep = config.gridSnapMeters,
                onDetent = onDetent,
            )
            val worldDelta = drag.axisDir * effectiveDelta
            activeDeltaLabel = formatMetersDelta(effectiveDelta)
            drag.baselines.map { base ->
                val localDelta = if (base.parentId != 0L) {
                    base.parentWorldRot.inverse().rotate(worldDelta)
                } else {
                    worldDelta
                }
                GizmoBuildTransformUpdate(
                    localId = base.localId,
                    position = base.localPosition + localDelta,
                )
            }
        }

        GizmoMode.ROTATE -> {
            val curAngle = ViewportGizmoProjector.solveRayPlaneAngleDeg(
                ray = ray,
                pivot = drag.pivotWorld,
                planeNormal = drag.axisDir,
                refTangent = drag.tangentRef,
            ) ?: return null
            val rawDelta = ViewportGizmoProjector.shortestAngleDeltaDeg(drag.startParam, curAngle)
            val effectiveDelta = resolveSnappedDelta(
                drag = drag,
                rawDelta = rawDelta,
                snapStep = config.angleSnapDegrees,
                onDetent = onDetent,
            )
            val deltaQuat = axisAngleQuat(drag.axisDir, (effectiveDelta * PI / 180.0).toFloat())
            activeDeltaLabel = formatAngleDelta(effectiveDelta)
            val multiSelect = drag.baselines.size > 1
            drag.baselines.map { base ->
                val newWorldRot = (deltaQuat * base.worldRotation).normalized()
                val newLocalRot = if (base.parentId != 0L) {
                    (base.parentWorldRot.inverse() * newWorldRot).normalized()
                } else {
                    newWorldRot
                }
                val newPos = if (multiSelect || (config.editAxisAtRoot && base.parentId != 0L)) {
                    val rotatedOffset = deltaQuat.rotate(base.worldPosition - drag.pivotWorld)
                    val newWorldPos = drag.pivotWorld + rotatedOffset
                    if (base.parentId != 0L) {
                        base.localPosition + base.parentWorldRot.inverse().rotate(newWorldPos - base.worldPosition)
                    } else {
                        newWorldPos
                    }
                } else {
                    null
                }
                GizmoBuildTransformUpdate(
                    localId = base.localId,
                    position = newPos,
                    rotation = newLocalRot,
                )
            }
        }

        GizmoMode.SCALE -> {
            val curT = ViewportGizmoProjector.solveRayAxisParameter(ray, drag.pivotWorld, drag.axisDir)
                ?: return null
            val rawDelta = curT - drag.startParam
            val effectiveDelta = resolveSnappedDelta(
                drag = drag,
                rawDelta = rawDelta,
                snapStep = config.scaleSnapMeters,
                onDetent = onDetent,
            )
            val ratio = ViewportGizmoProjector.computeScaleRatio(effectiveDelta, drag.handleLengthMeters)
            val snapStep = if (config.snapEnabled) config.scaleSnapMeters else 0f
            activeDeltaLabel = formatScaleRatio(ratio)
            drag.baselines.map { base ->
                GizmoBuildTransformUpdate(
                    localId = base.localId,
                    scale = ViewportGizmoProjector.applyAxisScale(base.scale, drag.axis, ratio, snapStep),
                )
            }
        }

        GizmoMode.MEASURE -> null
    }

    private fun resolveSnappedDelta(
        drag: ActiveBuildDrag,
        rawDelta: Float,
        snapStep: Float,
        onDetent: (WorldGizmoHaptic) -> Unit,
    ): Float {
        val result = if (config.snapEnabled && snapStep > 0f) {
            val snap = ViewportGizmoProjector.quantizeSnap(rawDelta, snapStep)
            if (drag.lastSnappedStepIndex != null && snap.stepIndex != drag.lastSnappedStepIndex) {
                onDetent(WorldGizmoHaptic.SnapDetent(isZeroCrossing = snap.stepIndex == 0))
            }
            drag.lastSnappedStepIndex = snap.stepIndex
            snap.value
        } else {
            if (ViewportGizmoProjector.crossedZero(drag.lastRawValue, rawDelta)) {
                onDetent(WorldGizmoHaptic.SnapDetent(isZeroCrossing = true))
            }
            rawDelta
        }
        drag.lastRawValue = rawDelta
        return result
    }

    private fun applyOptimisticLocalUpdates(updates: List<GizmoBuildTransformUpdate>) {
        for (update in updates) {
            scene.updateObjectLocal(update.localId) { obj ->
                obj.copy(
                    position = update.position ?: obj.position,
                    rotation = update.rotation ?: obj.rotation,
                    scale = update.scale ?: obj.scale,
                )
            }
        }
    }

    private fun captureBuildBaselinesLocked(nowNanos: Long): List<BuildObjectBaseline> {
        val targets = resolveBuildTargetObjectsLocked()
        return targets.map { obj ->
            val wt = scene.interpolatedWorldTransform(obj, nowNanos) ?: scene.worldTransform(obj)
            val worldPos = wt?.first ?: obj.position
            val worldRot = wt?.second ?: obj.rotation
            val parentRot = if (obj.parentId != 0L) {
                val parent = scene.get(obj.parentId)
                parent?.let { scene.interpolatedWorldTransform(it, nowNanos)?.second ?: scene.worldTransform(it)?.second }
                    ?: Quat.IDENTITY
            } else {
                Quat.IDENTITY
            }
            BuildObjectBaseline(
                localId = obj.localId,
                parentId = obj.parentId,
                parentWorldRot = parentRot,
                localPosition = obj.position,
                worldPosition = worldPos,
                localRotation = obj.rotation,
                worldRotation = worldRot,
                scale = obj.scale,
            )
        }
    }

    private fun resolveBuildTargetObjectsLocked(): List<SimObject> {
        val ids = config.selectedLocalIds
        if (ids.isEmpty()) return emptyList()
        val resolved = LinkedHashMap<Long, SimObject>(ids.size)
        for (id in ids) {
            val obj = scene.get(id) ?: continue
            if (obj.isAvatar) continue
            val target = if (config.buildEditLinkedMode && !config.buildMultiSelectMode) {
                obj
            } else {
                scene.linksetRoot(obj) ?: obj
            }
            resolved[target.localId] = target
        }
        return resolved.values.toList()
    }

    private fun reprojectLocked() {
        val cam = lastCamera ?: return
        val cfg = config
        val nextState = when (cfg.kind) {
            ViewportGizmoKind.NONE -> ProjectedGizmoState.INACTIVE

            ViewportGizmoKind.TERRAIN_SCULPT -> {
                val hm = heightmapProvider()
                val center = terrainBrushWorldPoint
                    ?: raycastTerrainLocked(
                        cam = cam,
                        xPx = cam.viewportOffsetX + cam.activeViewportWidth * 0.5f,
                        yPx = cam.viewportHeight * 0.5f,
                    )?.also { terrainBrushWorldPoint = it }
                if (center == null) {
                    ProjectedGizmoState.INACTIVE
                } else {
                    val stylusPressure = if (isStylusToolType(lastPointerToolType)) lastPointerPressure else 0f
                    ViewportGizmoProjector.projectTerrainBrushRing(
                        centerWorld = center,
                        radiusMeters = cfg.terrainRadiusMeters,
                        actionLabel = cfg.terrainActionLabel,
                        isActiveStroke = activeTerrainStroke,
                        isSampleMode = cfg.terrainSampleMode,
                        isBlocked = cfg.terrainBlocked,
                        pressure = stylusPressure,
                        lockedHeightMeters = cfg.terrainLockedHeightMeters,
                        pose = cam.pose,
                        fovDegrees = cam.fovDegrees,
                        nearPlane = cam.nearPlane,
                        farPlane = cam.farPlane,
                        width = cam.viewportWidth,
                        height = cam.viewportHeight,
                        viewportOffsetX = cam.viewportOffsetX,
                        viewportWidth = cam.activeViewportWidth,
                        heightSampler = { wx, wy -> hm?.sampleBilinear(wx, wy) },
                    )
                }
            }

            ViewportGizmoKind.BUILD_STUDIO -> {
                val targets = resolveBuildTargetObjectsLocked()
                val referenceRot = if (cfg.coordFrame == GizmoCoordFrame.REFERENCE) {
                    cfg.referenceObjectLocalId?.let { refId ->
                        scene.get(refId)?.let { refObj ->
                            scene.interpolatedWorldTransform(refObj, cam.nowNanos)?.second
                                ?: scene.worldTransform(refObj)?.second
                                ?: refObj.rotation
                        }
                    }
                } else {
                    null
                }
                val overlayPrims = if (cfg.showLightRadius || cfg.showSoundRadius || cfg.showHiddenSelection) {
                    resolveBuildOverlayPrimsLocked(targets, cfg)
                } else {
                    emptyList()
                }
                val lightSpheres = if (cfg.showLightRadius && overlayPrims.isNotEmpty()) {
                    projectSelectedLightSpheresLocked(overlayPrims, cam)
                } else {
                    emptyList()
                }
                val soundBounds = if ((cfg.showSoundRadius && overlayPrims.isNotEmpty()) || cfg.soundRadiusPreviewOverride != null) {
                    projectSelectedSoundRadiusBoundsLocked(
                        prims = if (cfg.showSoundRadius) overlayPrims else emptyList(),
                        previewOverride = cfg.soundRadiusPreviewOverride,
                        cam = cam,
                    )
                } else {
                    emptyList()
                }
                val hiddenOutlines = if (cfg.showHiddenSelection && overlayPrims.isNotEmpty()) {
                    projectSelectedHiddenOutlinesLocked(overlayPrims, cam)
                } else {
                    emptyList()
                }
                val baseState = if (cfg.subObjectMode) {
                    val pivotWorld = activeSubObjectDrag?.currentPivotWorld ?: cfg.subObjectPivotWorld
                    val subLocalId = cfg.subObjectLocalId
                    if (pivotWorld == null || subLocalId == null) {
                        ProjectedGizmoState.INACTIVE
                    } else {
                        val prim = scene.get(subLocalId)
                        val primaryRot = prim?.let {
                            scene.interpolatedWorldTransform(it, cam.nowNanos)?.second
                                ?: scene.worldTransform(it)?.second
                                ?: it.rotation
                        } ?: Quat.IDENTITY
                        ViewportGizmoProjector.projectBuildGizmo(
                            pivotWorld = pivotWorld,
                            pivotRotation = primaryRot,
                            mode = GizmoMode.TRANSLATE,
                            coordFrame = cfg.coordFrame,
                            snapEnabled = cfg.snapEnabled,
                            locked = cfg.isObjectLocked,
                            pose = cam.pose,
                            fovDegrees = cam.fovDegrees,
                            nearPlane = cam.nearPlane,
                            farPlane = cam.farPlane,
                            width = cam.viewportWidth,
                            height = cam.viewportHeight,
                            density = cfg.density,
                            viewportOffsetX = cam.viewportOffsetX,
                            viewportWidth = cam.activeViewportWidth,
                            hoveredHandle = hoveredHandle,
                            activeHandle = activeHandle,
                            deltaLabel = activeDeltaLabel,
                            referenceRotation = referenceRot,
                        )
                    }
                } else if (cfg.mode == GizmoMode.MEASURE) {
                    val roots = PrimAlignSolver.promoteLinksetRoots(scene, cfg.selectedLocalIds)
                    val linksetBounds = ArrayList<Pair<Long, WorldAabb>>(roots.size)
                    var primaryRot = Quat.IDENTITY
                    var selectedBaseWorld: Vec3? = null
                    for ((index, root) in roots.withIndex()) {
                        val aabb = PrimAlignSolver.computeLinksetWorldAabb(scene, root) ?: continue
                        linksetBounds += root.localId to aabb
                        if (index == roots.lastIndex) {
                            val wt = scene.interpolatedWorldTransform(root, cam.nowNanos) ?: scene.worldTransform(root)
                            primaryRot = wt?.second ?: root.rotation
                            selectedBaseWorld = Vec3(
                                (aabb.min.x + aabb.max.x) * 0.5f,
                                (aabb.min.y + aabb.max.y) * 0.5f,
                                aabb.min.z,
                            )
                        }
                    }
                    ViewportGizmoProjector.projectMeasureGizmo(
                        pointAWorld = cfg.measurePointA,
                        pointBWorld = cfg.measurePointB,
                        linksetBounds = linksetBounds,
                        selectedBaseWorld = selectedBaseWorld,
                        pivotRotation = primaryRot,
                        coordFrame = cfg.coordFrame,
                        snapEnabled = cfg.snapEnabled,
                        showAvatarSilhouette = cfg.measureShowAvatarSilhouette,
                        avatarHeightMeters = cfg.measureAvatarHeightMeters,
                        pose = cam.pose,
                        fovDegrees = cam.fovDegrees,
                        nearPlane = cam.nearPlane,
                        farPlane = cam.farPlane,
                        width = cam.viewportWidth,
                        height = cam.viewportHeight,
                        density = cfg.density,
                        viewportOffsetX = cam.viewportOffsetX,
                        viewportWidth = cam.activeViewportWidth,
                        hoveredHandle = hoveredHandle,
                        activeHandle = activeHandle,
                        deltaLabel = activeDeltaLabel,
                        referenceRotation = referenceRot,
                    )
                } else if (targets.isEmpty()) {
                    ProjectedGizmoState.INACTIVE
                } else {
                    val pivotWorld: Vec3
                    val pivotRotation: Quat
                    if (cfg.editAxisAtRoot) {
                        val rootObj = scene.linksetRoot(targets.last()) ?: targets.last()
                        val wt = scene.interpolatedWorldTransform(rootObj, cam.nowNanos) ?: scene.worldTransform(rootObj)
                        pivotWorld = wt?.first ?: rootObj.position
                        pivotRotation = wt?.second ?: rootObj.rotation
                    } else {
                        var sumX = 0f
                        var sumY = 0f
                        var sumZ = 0f
                        var primaryRot = Quat.IDENTITY
                        for ((index, obj) in targets.withIndex()) {
                            val wt = scene.interpolatedWorldTransform(obj, cam.nowNanos) ?: scene.worldTransform(obj)
                            val pos = wt?.first ?: obj.position
                            sumX += pos.x
                            sumY += pos.y
                            sumZ += pos.z
                            if (index == targets.lastIndex) {
                                primaryRot = wt?.second ?: obj.rotation
                            }
                        }
                        val invCount = 1f / targets.size.toFloat()
                        pivotWorld = Vec3(sumX * invCount, sumY * invCount, sumZ * invCount)
                        pivotRotation = primaryRot
                    }
                    ViewportGizmoProjector.projectBuildGizmo(
                        pivotWorld = pivotWorld,
                        pivotRotation = pivotRotation,
                        mode = cfg.mode,
                        coordFrame = cfg.coordFrame,
                        snapEnabled = cfg.snapEnabled,
                        locked = cfg.isObjectLocked,
                        pose = cam.pose,
                        fovDegrees = cam.fovDegrees,
                        nearPlane = cam.nearPlane,
                        farPlane = cam.farPlane,
                        width = cam.viewportWidth,
                        height = cam.viewportHeight,
                        density = cfg.density,
                        viewportOffsetX = cam.viewportOffsetX,
                        viewportWidth = cam.activeViewportWidth,
                        hoveredHandle = hoveredHandle,
                        activeHandle = activeHandle,
                        deltaLabel = activeDeltaLabel,
                        referenceRotation = referenceRot,
                    )
                }
                if (lightSpheres.isEmpty() && soundBounds.isEmpty() && hiddenOutlines.isEmpty()) {
                    baseState
                } else {
                    baseState.copy(
                        active = true,
                        lightRadiusSpheres = lightSpheres,
                        soundRadiusBounds = soundBounds,
                        hiddenSelectionOutlines = hiddenOutlines,
                    )
                }
            }

            ViewportGizmoKind.AVATAR_POSER -> {
                val selfId = ownLocalIdProvider()
                val selfAvatar = selfId?.let { scene.get(it) }
                if (selfAvatar == null) {
                    ProjectedGizmoState.INACTIVE
                } else {
                    val wt = scene.interpolatedWorldTransform(selfAvatar, cam.nowNanos)
                        ?: scene.worldTransform(selfAvatar)
                    val avPos = wt?.first ?: selfAvatar.position
                    val avRot = wt?.second ?: selfAvatar.rotation
                    val avPose = avatarPoseProvider(selfAvatar.localId)
                        ?: AvatarRig.computePose(selfAvatar.scale.z)
                    val overriddenBones = cfg.avatarPoseState.rotations.entries
                        .filter { !it.value.isZero }
                        .map { it.key }
                        .toSet()
                    ViewportGizmoProjector.projectPoserGizmo(
                        avatarWorldPos = avPos,
                        avatarWorldRot = avRot,
                        avatarPose = avPose,
                        boneGroup = cfg.poserGroup,
                        selectedBoneName = cfg.selectedBoneName,
                        overriddenBones = overriddenBones,
                        snapEnabled = cfg.snapEnabled,
                        pose = cam.pose,
                        fovDegrees = cam.fovDegrees,
                        nearPlane = cam.nearPlane,
                        farPlane = cam.farPlane,
                        width = cam.viewportWidth,
                        height = cam.viewportHeight,
                        density = cfg.density,
                        viewportOffsetX = cam.viewportOffsetX,
                        viewportWidth = cam.activeViewportWidth,
                        hoveredHandle = hoveredHandle,
                        activeHandle = activeHandle,
                        deltaLabel = activeDeltaLabel,
                        ikMode = cfg.poserIkMode,
                        groundedFeet = cfg.groundedFeet,
                    )
                }
            }
        }
        _gizmoState.value = nextState
    }

    private fun resolveBuildOverlayPrimsLocked(
        targets: List<SimObject>,
        cfg: ViewportGizmoConfig,
    ): List<SimObject> {
        if (targets.isEmpty()) return emptyList()
        if (cfg.buildEditLinkedMode && !cfg.buildMultiSelectMode) {
            return targets
        }
        val expanded = LinkedHashMap<Long, SimObject>(targets.size)
        for (target in targets) {
            val members = scene.linksetMembers(target)
            if (members.isEmpty()) {
                expanded[target.localId] = target
            } else {
                for (member in members) {
                    if (!member.isAvatar) {
                        expanded[member.localId] = member
                    }
                }
            }
        }
        return expanded.values.toList()
    }

    private fun projectSelectedLightSpheresLocked(
        prims: List<SimObject>,
        cam: CameraSnapshot,
    ): List<ProjectedLightRadiusSphere> {
        val result = ArrayList<ProjectedLightRadiusSphere>()
        for (prim in prims) {
            if (result.size >= ViewportGizmoProjector.MAX_PROJECTED_LIGHT_SPHERES) break
            val light = prim.light ?: continue
            val wt = scene.interpolatedWorldTransform(prim, cam.nowNanos) ?: scene.worldTransform(prim)
            val worldPos = wt?.first ?: prim.position
            val sphere = ViewportGizmoProjector.projectLightRadiusSphere(
                localId = prim.localId,
                centerWorld = worldPos,
                light = light,
                pose = cam.pose,
                fovDegrees = cam.fovDegrees,
                nearPlane = cam.nearPlane,
                farPlane = cam.farPlane,
                width = cam.viewportWidth,
                height = cam.viewportHeight,
                viewportOffsetX = cam.viewportOffsetX,
                viewportWidth = cam.activeViewportWidth,
            ) ?: continue
            result += sphere
        }
        return result
    }

    private fun projectSelectedSoundRadiusBoundsLocked(
        prims: List<SimObject>,
        previewOverride: SoundRadiusPreviewOverride?,
        cam: CameraSnapshot,
    ): List<ProjectedSoundRadiusBounds> {
        val result = ArrayList<ProjectedSoundRadiusBounds>()
        val projectedIds = HashSet<Long>()
        if (previewOverride != null && previewOverride.radiusMeters >= ViewportGizmoProjector.MIN_SOUND_RADIUS_METERS) {
            val previewPrim = scene.get(previewOverride.localId)
            if (previewPrim != null) {
                val wt = scene.interpolatedWorldTransform(previewPrim, cam.nowNanos) ?: scene.worldTransform(previewPrim)
                val worldPos = wt?.first ?: previewPrim.position
                val bounds = ViewportGizmoProjector.projectSoundRadiusBounds(
                    localId = previewPrim.localId,
                    centerWorld = worldPos,
                    radiusMeters = previewOverride.radiusMeters,
                    pose = cam.pose,
                    fovDegrees = cam.fovDegrees,
                    nearPlane = cam.nearPlane,
                    farPlane = cam.farPlane,
                    width = cam.viewportWidth,
                    height = cam.viewportHeight,
                    viewportOffsetX = cam.viewportOffsetX,
                    viewportWidth = cam.activeViewportWidth,
                )
                if (bounds != null) {
                    result += bounds
                    val _ = projectedIds.add(previewPrim.localId)
                }
            }
        }
        for (prim in prims) {
            if (result.size >= ViewportGizmoProjector.MAX_PROJECTED_SOUND_BOUNDS) break
            if (prim.localId in projectedIds) continue
            val sound = prim.sound?.takeIf { !it.stopped } ?: continue
            if (sound.radius < ViewportGizmoProjector.MIN_SOUND_RADIUS_METERS) continue
            val wt = scene.interpolatedWorldTransform(prim, cam.nowNanos) ?: scene.worldTransform(prim)
            val worldPos = wt?.first ?: prim.position
            val bounds = ViewportGizmoProjector.projectSoundRadiusBounds(
                localId = prim.localId,
                centerWorld = worldPos,
                radiusMeters = sound.radius,
                pose = cam.pose,
                fovDegrees = cam.fovDegrees,
                nearPlane = cam.nearPlane,
                farPlane = cam.farPlane,
                width = cam.viewportWidth,
                height = cam.viewportHeight,
                viewportOffsetX = cam.viewportOffsetX,
                viewportWidth = cam.activeViewportWidth,
            ) ?: continue
            result += bounds
        }
        return result
    }

    private fun projectSelectedHiddenOutlinesLocked(
        prims: List<SimObject>,
        cam: CameraSnapshot,
    ): List<ProjectedHiddenSelectionOutline> {
        val result = ArrayList<ProjectedHiddenSelectionOutline>(
            prims.size.coerceAtMost(ViewportGizmoProjector.MAX_PROJECTED_HIDDEN_OUTLINES),
        )
        for (prim in prims) {
            if (result.size >= ViewportGizmoProjector.MAX_PROJECTED_HIDDEN_OUTLINES) break
            val wt = scene.interpolatedWorldTransform(prim, cam.nowNanos) ?: scene.worldTransform(prim)
            val worldPos = wt?.first ?: prim.position
            val worldRot = wt?.second ?: prim.rotation
            val outline = ViewportGizmoProjector.projectHiddenSelectionOutline(
                localId = prim.localId,
                centerWorld = worldPos,
                rotation = worldRot,
                scale = prim.scale,
                pose = cam.pose,
                fovDegrees = cam.fovDegrees,
                nearPlane = cam.nearPlane,
                farPlane = cam.farPlane,
                width = cam.viewportWidth,
                height = cam.viewportHeight,
                viewportOffsetX = cam.viewportOffsetX,
                viewportWidth = cam.activeViewportWidth,
            ) ?: continue
            result += outline
        }
        return result
    }

    private fun applyPoserAxisDelta(
        base: BoneRotationDeg,
        axis: GizmoAxis,
        deltaDeg: Float,
    ): BoneRotationDeg = when (axis) {
        GizmoAxis.X -> base.copy(rollDeg = base.rollDeg + deltaDeg)
        GizmoAxis.Y -> base.copy(pitchDeg = base.pitchDeg + deltaDeg)
        GizmoAxis.Z -> base.copy(yawDeg = base.yawDeg + deltaDeg)
    }

    private fun initialDeltaLabel(mode: GizmoMode): String = when (mode) {
        GizmoMode.TRANSLATE -> formatMetersDelta(0f)
        GizmoMode.ROTATE -> formatAngleDelta(0f)
        GizmoMode.SCALE -> formatScaleRatio(1f)
        GizmoMode.MEASURE -> formatMetersDelta(0f)
    }

    private fun formatMeasureDistanceLabel(pointA: Vec3?, pointB: Vec3?): String? {
        if (pointA == null || pointB == null) return null
        val dx = pointB.x - pointA.x
        val dy = pointB.y - pointA.y
        val dz = pointB.z - pointA.z
        val dist = sqrt(dx * dx + dy * dy + dz * dz)
        return "${WorldHostBridge.localeFormatter.formatDecimal(dist, decimals = 2)} m"
    }

    private fun formatMetersDelta(meters: Float): String {
        val sign = if (meters > 0.0005f) "+" else ""
        return "$sign${WorldHostBridge.localeFormatter.formatDecimal(meters, decimals = 2)} m"
    }

    private fun formatAngleDelta(degrees: Float): String {
        val sign = if (degrees > 0.05f) "+" else ""
        return "$sign${WorldHostBridge.localeFormatter.formatDecimal(degrees, decimals = 1)}\u00B0"
    }

    private fun formatScaleRatio(ratio: Float): String = "${WorldHostBridge.localeFormatter.formatDecimal(ratio, decimals = 2)}\u00D7"

    private fun axisAngleQuat(axis: Vec3, radians: Float): Quat {
        val unit = axis.normalized(1e-6f, Vec3(0f, 0f, 1f))
        val half = radians * 0.5f
        val s = sin(half)
        val c = cos(half)
        return Quat(unit.x * s, unit.y * s, unit.z * s, c).normalized()
    }

    private fun Quat.normalized(): Quat {
        val len = sqrt(x * x + y * y + z * z + w * w)
        return if (len > 1e-6f) Quat(x / len, y / len, z / len, w / len) else Quat.IDENTITY
    }

    private fun raycastTerrainLocked(
        cam: CameraSnapshot,
        xPx: Float,
        yPx: Float,
    ): Vec3? {
        val hm = heightmapProvider() ?: return null
        val ray = ViewportGizmoProjector.pointerRay(
            xPx = xPx,
            yPx = yPx,
            pose = cam.pose,
            fovDegrees = cam.fovDegrees,
            viewportWidth = cam.activeViewportWidth,
            viewportHeight = cam.viewportHeight,
            viewportOffsetX = cam.viewportOffsetX,
        )
        return hm.raycast(ray)?.worldPoint
    }

    private fun resolveStylusPressureLocked(toolType: Int, explicitPressure: Float?): Float? {
        if (!isStylusToolType(toolType)) return null
        val raw = explicitPressure ?: lastPointerPressure
        return if (raw.isFinite() && raw > 0f) raw.coerceIn(0.05f, 1.0f) else 1.0f
    }

    private fun isStylusToolType(toolType: Int): Boolean = toolType == MotionEvent.TOOL_TYPE_STYLUS || toolType == MotionEvent.TOOL_TYPE_ERASER

    private fun computeTerrainStrokeSeconds(baseSeconds: Float, stylusPressure: Float?): Float {
        val safeBase = baseSeconds.coerceIn(0.05f, 2.0f)
        if (stylusPressure == null) return safeBase
        val scale = 0.25f + 0.75f * stylusPressure.coerceIn(0.05f, 1.0f)
        return (safeBase * scale).coerceIn(0.05f, 2.0f)
    }

    companion object {
        /** ~20 Hz network update cadence while dragging; final release always sends immediately. */
        const val DEFAULT_NETWORK_THROTTLE_MS: Long = 50L

        /** At most 8 Hz (`125 ms`) `ModifyLand` UDP cadence during continuous terrain brush drags. */
        const val DEFAULT_TERRAIN_STROKE_THROTTLE_MS: Long = 125L
    }
}
