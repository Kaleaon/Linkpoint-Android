package app.linkpoint.viewer.world

import android.content.Context
import android.view.MotionEvent
import android.view.TextureView
import app.linkpoint.core.image.J2kImage
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.EditableStudioMesh
import app.linkpoint.core.scene.LlMesh
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.ParticlePreviewOverride
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.PrimGeometryNormalizer
import app.linkpoint.core.scene.ProceduralArrayGhostPreview
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.SitTargetGhostPreview
import app.linkpoint.core.scene.SubObjectEditMode
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WorldPicker
import app.linkpoint.core.scene.composeTrsMatrix
import app.linkpoint.viewer.world.shared.GizmoBuildTransformUpdate
import app.linkpoint.viewer.world.shared.GizmoHandleId
import app.linkpoint.viewer.world.shared.ProjectedGizmoState
import app.linkpoint.viewer.world.shared.ProjectedSubObjectOverlay
import app.linkpoint.viewer.world.shared.SharedRenderResourcePool
import app.linkpoint.viewer.world.shared.SharedWorldPickingSupport
import app.linkpoint.viewer.world.shared.SubObjectMeshProjector
import app.linkpoint.viewer.world.shared.ViewportGizmoCallbacks
import app.linkpoint.viewer.world.shared.ViewportGizmoConfig
import app.linkpoint.viewer.world.shared.ViewportGizmoController
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.round
import kotlin.math.sin

/** Source-compatible alias for [StudioPreFlightDecision]. */
typealias BuildStudioPreFlightDecision = StudioPreFlightDecision

fun evaluateBuildStudioPreFlight(
    vulkanCapability: VulkanCapabilityInfo,
    glesMajor: Int = 3,
    glesMinor: Int = 0,
    requestedBackend: RenderEngineBackend = RenderEngineBackend.FILAMENT,
    filamentApiPreference: FilamentGraphicsApi = FilamentGraphicsApi.AUTO,
    filamentInitError: Throwable? = FilamentRuntimeState.initError,
    vulkanRuntimeFallbackActive: Boolean = false,
    vulkanRuntimeFallbackLatch: VulkanAutoFallbackLatch? = null,
): BuildStudioPreFlightDecision = evaluateStudioPreFlight(
    vulkanCapability,
    glesMajor,
    glesMinor,
    requestedBackend,
    filamentApiPreference,
    filamentInitError,
    vulkanRuntimeFallbackActive,
    vulkanRuntimeFallbackLatch,
)

fun evaluateBuildStudioPreFlight(
    context: Context,
    requestedBackend: RenderEngineBackend = RenderEngineBackend.FILAMENT,
    filamentApiPreference: FilamentGraphicsApi = FilamentGraphicsApi.AUTO,
    filamentInitError: Throwable? = FilamentRuntimeState.initError,
): BuildStudioPreFlightDecision = evaluateStudioPreFlight(context, requestedBackend, filamentApiPreference, filamentInitError)

/**
 * Pure-Kotlin orbit, two-finger pan, pinch-zoom, and focus-on-selection camera state for
 * [OfflineBuildStudioRenderer] in Second Life's Z-up world coordinate convention.
 */
data class BuildStudioCameraState(
    val yawDeg: Float = DEFAULT_YAW_DEG,
    val pitchDeg: Float = DEFAULT_PITCH_DEG,
    val distanceMeters: Float = DEFAULT_DISTANCE_METERS,
    val target: Vec3 = Vec3(0f, 0f, DEFAULT_TARGET_Z),
) {
    fun orbit(deltaX: Float, deltaY: Float): BuildStudioCameraState {
        if (!deltaX.isFinite() || !deltaY.isFinite()) return this
        val nextYaw = (yawDeg - deltaX * ORBIT_SENSITIVITY_DEG_PER_PX) % 360f
        val nextPitch = (pitchDeg + deltaY * ORBIT_SENSITIVITY_DEG_PER_PX).coerceIn(MIN_PITCH_DEG, MAX_PITCH_DEG)
        return copy(yawDeg = nextYaw, pitchDeg = nextPitch)
    }

    fun pan(deltaX: Float, deltaY: Float): BuildStudioCameraState {
        if (!deltaX.isFinite() || !deltaY.isFinite()) return this
        val eye = eyePosition()
        val fwd = (target - eye).normalized(1e-6f, Vec3(1f, 0f, 0f))
        val right = fwd.cross(WORLD_UP).normalized(1e-6f, Vec3(0f, 1f, 0f))
        val camUp = right.cross(fwd).normalized(1e-6f, WORLD_UP)
        val scale = distanceMeters * PAN_SENSITIVITY_PER_PX
        val move = right * (-deltaX * scale) + camUp * (deltaY * scale)
        val nextTarget = Vec3(
            (target.x + move.x).coerceIn(-MAX_PAN_EXTENT_METERS, MAX_PAN_EXTENT_METERS),
            (target.y + move.y).coerceIn(-MAX_PAN_EXTENT_METERS, MAX_PAN_EXTENT_METERS),
            (target.z + move.z).coerceIn(MIN_TARGET_Z_METERS, MAX_TARGET_Z_METERS),
        )
        return copy(target = nextTarget)
    }

    fun zoom(scaleFactor: Float): BuildStudioCameraState {
        if (!scaleFactor.isFinite() || scaleFactor <= 0f) return this
        val nextDistance = (distanceMeters / scaleFactor).coerceIn(MIN_DISTANCE_METERS, MAX_DISTANCE_METERS)
        return copy(distanceMeters = nextDistance)
    }

    fun focusOn(center: Vec3, radiusMeters: Float = DEFAULT_FOCUS_RADIUS_METERS): BuildStudioCameraState {
        if (!center.x.isFinite() || !center.y.isFinite() || !center.z.isFinite()) return this
        val safeRadius = if (radiusMeters.isFinite() && radiusMeters > 0f) radiusMeters else DEFAULT_FOCUS_RADIUS_METERS
        val clampedTarget = Vec3(
            center.x.coerceIn(-MAX_PAN_EXTENT_METERS, MAX_PAN_EXTENT_METERS),
            center.y.coerceIn(-MAX_PAN_EXTENT_METERS, MAX_PAN_EXTENT_METERS),
            center.z.coerceIn(MIN_TARGET_Z_METERS, MAX_TARGET_Z_METERS),
        )
        val nextDistance = (safeRadius * FOCUS_DISTANCE_MULTIPLIER).coerceIn(MIN_DISTANCE_METERS, MAX_DISTANCE_METERS)
        return copy(target = clampedTarget, distanceMeters = nextDistance)
    }

    fun eyePosition(): Vec3 {
        val yawRad = Math.toRadians(yawDeg.toDouble())
        val pitchRad = Math.toRadians(pitchDeg.toDouble())
        val horiz = distanceMeters * cos(pitchRad)
        val ex = target.x + (horiz * cos(yawRad)).toFloat()
        val ey = target.y + (horiz * sin(yawRad)).toFloat()
        val ez = target.z + (distanceMeters * sin(pitchRad)).toFloat()
        return Vec3(ex, ey, ez)
    }

    fun targetPosition(): Vec3 = target

    fun toCameraPose(fovYDegrees: Float = DEFAULT_FOV_DEGREES): CameraPose = CameraPose(
        eye = eyePosition(),
        center = target,
        up = WORLD_UP,
        fovYDegrees = fovYDegrees,
    )

    companion object {
        val WORLD_UP: Vec3 = Vec3(0f, 0f, 1f)
        const val DEFAULT_YAW_DEG: Float = 45f
        const val DEFAULT_PITCH_DEG: Float = 24f
        const val DEFAULT_DISTANCE_METERS: Float = 4.5f
        const val DEFAULT_TARGET_Z: Float = 0.5f
        const val DEFAULT_FOV_DEGREES: Float = 45f
        const val MIN_PITCH_DEG: Float = -80f
        const val MAX_PITCH_DEG: Float = 85f
        const val MIN_DISTANCE_METERS: Float = 0.4f
        const val MAX_DISTANCE_METERS: Float = 64f
        const val MAX_PAN_EXTENT_METERS: Float = 256f
        const val MIN_TARGET_Z_METERS: Float = -16f
        const val MAX_TARGET_Z_METERS: Float = 4096f
        const val ORBIT_SENSITIVITY_DEG_PER_PX: Float = 0.35f
        const val PAN_SENSITIVITY_PER_PX: Float = 0.0022f
        const val DEFAULT_FOCUS_RADIUS_METERS: Float = 0.75f
        const val FOCUS_DISTANCE_MULTIPLIER: Float = 3.2f

        fun reset(): BuildStudioCameraState = BuildStudioCameraState()
    }
}

/**
 * Pure-Kotlin procedural studio floor grid geometry at `z = 0` in Second Life Z-up coordinates.
 *
 * Uses thin horizontal quads so lines render with consistent thickness across Vulkan, hardware
 * OpenGL ES, and software OpenGL ES using the existing unlit [Materials.face] shader.
 */
internal data class StudioFloorGridMeshes(
    val minorLines: MeshFace,
    val majorLines: MeshFace,
    val xAxis: MeshFace,
    val yAxis: MeshFace,
)

internal object StudioFloorGridGeometry {
    const val DEFAULT_HALF_EXTENT_METERS: Int = 10
    const val DEFAULT_MAJOR_INTERVAL_METERS: Int = 5
    const val MINOR_LINE_HALF_WIDTH: Float = 0.007f
    const val MAJOR_LINE_HALF_WIDTH: Float = 0.014f
    const val AXIS_LINE_HALF_WIDTH: Float = 0.020f
    const val FLOOR_Z: Float = 0f
    const val AXIS_Z_OFFSET: Float = 0.0005f

    fun build(
        halfExtentMeters: Int = DEFAULT_HALF_EXTENT_METERS,
        majorIntervalMeters: Int = DEFAULT_MAJOR_INTERVAL_METERS,
    ): StudioFloorGridMeshes {
        val extent = halfExtentMeters.coerceIn(1, 64)
        val majorStep = majorIntervalMeters.coerceAtLeast(1)
        val extentF = extent.toFloat()

        val minorBuilder = QuadRibbonBuilder(faceIndex = 0)
        val majorBuilder = QuadRibbonBuilder(faceIndex = 1)
        val xAxisBuilder = QuadRibbonBuilder(faceIndex = 2)
        val yAxisBuilder = QuadRibbonBuilder(faceIndex = 3)

        for (i in -extent..extent) {
            if (i == 0) continue
            val coord = i.toFloat()
            val isMajor = i % majorStep == 0
            val builder = if (isMajor) majorBuilder else minorBuilder
            val hw = if (isMajor) MAJOR_LINE_HALF_WIDTH else MINOR_LINE_HALF_WIDTH
            // Line parallel to Y axis at x = coord
            builder.addQuad(
                x0 = coord - hw,
                y0 = -extentF,
                x1 = coord + hw,
                y1 = extentF,
                z = FLOOR_Z,
            )
            // Line parallel to X axis at y = coord
            builder.addQuad(
                x0 = -extentF,
                y0 = coord - hw,
                x1 = extentF,
                y1 = coord + hw,
                z = FLOOR_Z,
            )
        }

        // Origin X-axis (red) and Y-axis (green) slightly raised above minor/major grid to avoid z-fighting.
        xAxisBuilder.addQuad(
            x0 = -extentF,
            y0 = -AXIS_LINE_HALF_WIDTH,
            x1 = extentF,
            y1 = AXIS_LINE_HALF_WIDTH,
            z = FLOOR_Z + AXIS_Z_OFFSET,
        )
        yAxisBuilder.addQuad(
            x0 = -AXIS_LINE_HALF_WIDTH,
            y0 = -extentF,
            x1 = AXIS_LINE_HALF_WIDTH,
            y1 = extentF,
            z = FLOOR_Z + AXIS_Z_OFFSET,
        )

        return StudioFloorGridMeshes(
            minorLines = minorBuilder.build(),
            majorLines = majorBuilder.build(),
            xAxis = xAxisBuilder.build(),
            yAxis = yAxisBuilder.build(),
        )
    }

    private class QuadRibbonBuilder(private val faceIndex: Int) {
        private val positions = ArrayList<Float>()
        private val normals = ArrayList<Float>()
        private val uvs = ArrayList<Float>()
        private val indices = ArrayList<Int>()

        fun addQuad(x0: Float, y0: Float, x1: Float, y1: Float, z: Float) {
            val base = positions.size / 3
            addVertex(x0, y0, z, 0f, 0f)
            addVertex(x1, y0, z, 1f, 0f)
            addVertex(x1, y1, z, 1f, 1f)
            addVertex(x0, y1, z, 0f, 1f)
            val _ = indices.add(base)
            val _ = indices.add(base + 1)
            val _ = indices.add(base + 2)
            val _ = indices.add(base)
            val _ = indices.add(base + 2)
            val _ = indices.add(base + 3)
        }

        private fun addVertex(x: Float, y: Float, z: Float, u: Float, v: Float) {
            val _ = positions.add(x)
            val _ = positions.add(y)
            val _ = positions.add(z)
            val _ = normals.add(0f)
            val _ = normals.add(0f)
            val _ = normals.add(1f)
            val _ = uvs.add(u)
            val _ = uvs.add(v)
        }

        fun build(): MeshFace = MeshFace(
            faceIndex = faceIndex,
            positions = positions.toFloatArray(),
            normals = normals.toFloatArray(),
            uvs = uvs.toFloatArray(),
            indices = indices.toIntArray(),
        )
    }
}

internal const val BUILD_STUDIO_STAGE_CAMERA_REANCHOR_DISTANCE_METERS: Float = 5.0f

/**
 * Pure-Kotlin stage anchor placing the Offline Build Studio floor grid, shadow-catcher ground
 * plane, and fill/rim studio point lights in world space around the active build bounds (or
 * camera focus target when the scene has no active prims).
 */
internal data class BuildStudioStageAnchor(
    val floorOrigin: Vec3,
    val lightCenter: Vec3,
    val hasActivePrims: Boolean,
) {
    val shadowFloorZ: Float
        get() = floorOrigin.z + BUILD_STUDIO_SHADOW_FLOOR_Z
}

private fun snapBuildStudioGridCoord(value: Float, snapIncrementMeters: Float): Float {
    if (!value.isFinite()) return 0f
    val step = if (snapIncrementMeters.isFinite() && snapIncrementMeters > 0f) {
        snapIncrementMeters
    } else {
        StudioFloorGridGeometry.DEFAULT_MAJOR_INTERVAL_METERS.toFloat()
    }
    val snapped = (round(value.toDouble() / step.toDouble()) * step.toDouble()).toFloat()
    return if (!snapped.isFinite() || snapped == 0f) 0f else snapped
}

private fun normalizeZeroFloat(value: Float): Float = if (value == 0f) 0f else value

/**
 * Computes a [BuildStudioStageAnchor] from active `PCode.PRIM` bounds in [scene], falling back
 * to [cameraTarget] when the scene contains no valid finite prims.
 *
 * The floor grid XY anchor snaps to [snapIncrementMeters] (defaulting to major 5m region grid
 * increments) so minor and major grid lines align with Second Life region coordinates and stay
 * stable during small prim drags. The floor Z sits at the lowest active prim bottom elevation.
 */
internal fun resolveBuildStudioStageAnchor(
    scene: SceneStore,
    cameraTarget: Vec3,
    snapIncrementMeters: Float = StudioFloorGridGeometry.DEFAULT_MAJOR_INTERVAL_METERS.toFloat(),
): BuildStudioStageAnchor {
    var minX = Float.POSITIVE_INFINITY
    var minY = Float.POSITIVE_INFINITY
    var minZ = Float.POSITIVE_INFINITY
    var maxX = Float.NEGATIVE_INFINITY
    var maxY = Float.NEGATIVE_INFINITY
    var maxZ = Float.NEGATIVE_INFINITY
    var foundPrim = false

    for (obj in scene.snapshot()) {
        if (obj.isAvatar || (obj.pcode != PCode.PRIM && !PCode.isFoliage(obj.pcode))) continue
        val (worldPos, worldRot) = scene.worldTransform(obj) ?: (obj.position to obj.rotation)
        if (!worldPos.x.isFinite() || !worldPos.y.isFinite() || !worldPos.z.isFinite()) continue

        val baseHx = if (obj.scale.x.isFinite()) abs(obj.scale.x) * 0.5f else 0f
        val baseHy = if (obj.scale.y.isFinite()) abs(obj.scale.y) * 0.5f else 0f
        val baseHz = if (obj.scale.z.isFinite()) abs(obj.scale.z) * 0.5f else 0f
        val flexPad = obj.flexible?.let { flex ->
            PrimGeometryNormalizer.flexibleLocalBendPadding(
                flexible = flex,
                scale = obj.scale,
                worldRot = worldRot,
                includeWindEnvelope = false,
            )
        }
        val hx = baseHx + (flexPad?.x ?: 0f)
        val hy = baseHy + (flexPad?.y ?: 0f)
        val hz = baseHz + (flexPad?.z ?: 0f)

        val rotFinite = worldRot.x.isFinite() &&
            worldRot.y.isFinite() &&
            worldRot.z.isFinite() &&
            worldRot.w.isFinite()
        val worldHx: Float
        val worldHy: Float
        val worldHz: Float
        if (rotFinite) {
            val ex = worldRot.rotate(Vec3(1f, 0f, 0f))
            val ey = worldRot.rotate(Vec3(0f, 1f, 0f))
            val ez = worldRot.rotate(Vec3(0f, 0f, 1f))
            val rotatedHx = abs(ex.x) * hx + abs(ey.x) * hy + abs(ez.x) * hz
            val rotatedHy = abs(ex.y) * hx + abs(ey.y) * hy + abs(ez.y) * hz
            val rotatedHz = abs(ex.z) * hx + abs(ey.z) * hy + abs(ez.z) * hz
            worldHx = if (rotatedHx.isFinite()) rotatedHx else hx
            worldHy = if (rotatedHy.isFinite()) rotatedHy else hy
            worldHz = if (rotatedHz.isFinite()) rotatedHz else hz
        } else {
            worldHx = hx
            worldHy = hy
            worldHz = hz
        }

        val pMinX = worldPos.x - worldHx
        val pMaxX = worldPos.x + worldHx
        val pMinY = worldPos.y - worldHy
        val pMaxY = worldPos.y + worldHy
        val pMinZ = worldPos.z - worldHz
        val pMaxZ = worldPos.z + worldHz
        if (
            !pMinX.isFinite() || !pMaxX.isFinite() ||
            !pMinY.isFinite() || !pMaxY.isFinite() ||
            !pMinZ.isFinite() || !pMaxZ.isFinite()
        ) {
            continue
        }

        if (pMinX < minX) minX = pMinX
        if (pMinY < minY) minY = pMinY
        if (pMinZ < minZ) minZ = pMinZ
        if (pMaxX > maxX) maxX = pMaxX
        if (pMaxY > maxY) maxY = pMaxY
        if (pMaxZ > maxZ) maxZ = pMaxZ
        foundPrim = true
    }

    if (foundPrim) {
        val centerX = normalizeZeroFloat((minX + maxX) * 0.5f)
        val centerY = normalizeZeroFloat((minY + maxY) * 0.5f)
        val centerZ = normalizeZeroFloat((minZ + maxZ) * 0.5f)
        val floorZ = normalizeZeroFloat(minZ)
        return BuildStudioStageAnchor(
            floorOrigin = Vec3(
                x = snapBuildStudioGridCoord(centerX, snapIncrementMeters),
                y = snapBuildStudioGridCoord(centerY, snapIncrementMeters),
                z = floorZ,
            ),
            lightCenter = Vec3(centerX, centerY, centerZ),
            hasActivePrims = true,
        )
    }

    val safeTargetX = normalizeZeroFloat(if (cameraTarget.x.isFinite()) cameraTarget.x else 0f)
    val safeTargetY = normalizeZeroFloat(if (cameraTarget.y.isFinite()) cameraTarget.y else 0f)
    val safeTargetZ = normalizeZeroFloat(if (cameraTarget.z.isFinite()) cameraTarget.z else 0f)
    return BuildStudioStageAnchor(
        floorOrigin = Vec3(
            x = snapBuildStudioGridCoord(safeTargetX, snapIncrementMeters),
            y = snapBuildStudioGridCoord(safeTargetY, snapIncrementMeters),
            z = safeTargetZ,
        ),
        lightCenter = Vec3(safeTargetX, safeTargetY, safeTargetZ),
        hasActivePrims = false,
    )
}

internal fun shouldMarkBuildStudioStageAnchorDirtyForCamera(
    currentAnchor: BuildStudioStageAnchor,
    cameraTarget: Vec3,
    reanchorDistanceMeters: Float = BUILD_STUDIO_STAGE_CAMERA_REANCHOR_DISTANCE_METERS,
): Boolean {
    if (!cameraTarget.x.isFinite() || !cameraTarget.y.isFinite() || !cameraTarget.z.isFinite()) {
        return false
    }
    if (!currentAnchor.hasActivePrims) return true
    val threshold = if (reanchorDistanceMeters.isFinite() && reanchorDistanceMeters > 0f) {
        reanchorDistanceMeters
    } else {
        BUILD_STUDIO_STAGE_CAMERA_REANCHOR_DISTANCE_METERS
    }
    val dx = cameraTarget.x - currentAnchor.floorOrigin.x
    val dy = cameraTarget.y - currentAnchor.floorOrigin.y
    val dz = cameraTarget.z - currentAnchor.floorOrigin.z
    return dx * dx + dy * dy + dz * dz >= threshold * threshold
}

internal fun applyBuildStudioStageAnchorUpdate(
    currentAnchor: BuildStudioStageAnchor,
    nextAnchor: BuildStudioStageAnchor,
    updateGridTransform: (FloatArray) -> Unit,
    updateShadowFloor: (centerX: Float, centerY: Float, floorZ: Float) -> Unit,
    updatePointLightCenter: (Vec3) -> Unit,
): Boolean {
    if (nextAnchor == currentAnchor) return false
    updateGridTransform(composeTrsMatrix(nextAnchor.floorOrigin, Quat.IDENTITY, 1f))
    updateShadowFloor(
        nextAnchor.floorOrigin.x,
        nextAnchor.floorOrigin.y,
        nextAnchor.shadowFloorZ,
    )
    updatePointLightCenter(nextAnchor.lightCenter)
    return true
}

/**
 * Pure-Kotlin offline Build Studio scene, ray-picking, and transform-gizmo session.
 *
 * Completely decoupled from `ViewerSession`, network fetchers, and native Filament JNI so
 * multi-prim staging, tap picking via [SharedWorldPickingSupport] + [WorldPicker], and
 * translate/rotate/scale manipulation via [ViewportGizmoController] are deterministic and
 * unit-testable on the JVM.
 */
class OfflineBuildStudioSession(
    val scene: SceneStore = SceneStore(),
    private val localMeshResolver: (UUID, String?) -> LlMesh.Decoded? = { _, _ -> null },
    private val localSculptResolver: (UUID) -> J2kImage? = { null },
    private val editableMeshProvider: (Long) -> EditableStudioMesh? = { null },
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val onSceneMutated: () -> Unit = {},
) {
    private val sharedPool = SharedRenderResourcePool(
        maxTexturePoolBytes = 4L * 1024L * 1024L,
        maxGeometryPoolBytes = 4L * 1024L * 1024L,
        maxRiggedGeometryPoolBytes = 1L * 1024L * 1024L,
        maxTextureStagingPoolBytes = 2L * 1024L * 1024L,
        maxGeometryScratchPoolBytes = 2L * 1024L * 1024L,
    )

    /**
     * Local-only [SharedWorldPickingSupport]: mesh and sculpt requests are strict no-ops and
     * cache misses return `null` without issuing any network call.
     */
    val pickingSupport: SharedWorldPickingSupport = SharedWorldPickingSupport(
        scene = scene,
        sharedPool = sharedPool,
        lodFactorProvider = { DEFAULT_LOD_FACTOR },
        peekMesh = localMeshResolver,
        requestMesh = { _ -> },
        requestSculpt = { id -> localSculptResolver(id) != null },
        peekSculpt = localSculptResolver,
        peekMeshCached = localMeshResolver,
        requestMeshForLod = { _, _ -> },
        editableMeshProvider = editableMeshProvider,
    )

    val gizmoController: ViewportGizmoController = ViewportGizmoController(
        scene = scene,
        ownLocalIdProvider = { null },
        clockMs = clockMs,
        networkThrottleMs = ViewportGizmoController.DEFAULT_NETWORK_THROTTLE_MS,
    )

    val gizmoState: StateFlow<ProjectedGizmoState>
        get() = gizmoController.gizmoState

    private val subObjectOverlayLock = Any()
    private val _subObjectOverlayState = MutableStateFlow(ProjectedSubObjectOverlay.INACTIVE)
    val subObjectOverlayState: StateFlow<ProjectedSubObjectOverlay> = _subObjectOverlayState.asStateFlow()

    private var subObjectOverlayLocalId: Long? = null
    private var subObjectOverlayMode: SubObjectEditMode = SubObjectEditMode.VERTEX
    private var subObjectOverlaySelectedIds: Set<Int> = emptySet()
    private var lastOverlayCameraPose: CameraPose? = null
    private var lastOverlayFovDegrees: Float = BuildStudioCameraState.DEFAULT_FOV_DEGREES
    private var lastOverlayNearPlane: Float = 0.05f
    private var lastOverlayFarPlane: Float = 256f
    private var lastOverlayViewportWidth: Int = 0
    private var lastOverlayViewportHeight: Int = 0

    @Volatile
    private var externalGizmoCallbacks: ViewportGizmoCallbacks = ViewportGizmoCallbacks()

    @Volatile
    var selectedLocalIds: Set<Long> = emptySet()
        private set

    init {
        installGizmoCallbacks()
    }

    private fun installGizmoCallbacks() {
        gizmoController.setCallbacks(
            ViewportGizmoCallbacks(
                onBuildTransformApply = transform@{ updates, isFinal, beforePositions ->
                    if (gizmoController.isMeasureMode) return@transform
                    onSceneMutated()
                    externalGizmoCallbacks.onBuildTransformApply(updates, isFinal, beforePositions)
                },
                onPoserSelectBone = { bone ->
                    externalGizmoCallbacks.onPoserSelectBone(bone)
                },
                onPoserBoneDrag = { bone, rot, isFinal ->
                    externalGizmoCallbacks.onPoserBoneDrag(bone, rot, isFinal)
                },
                onMeasurePinDrag = { pin, worldPoint, isFinal ->
                    externalGizmoCallbacks.onMeasurePinDrag(pin, worldPoint, isFinal)
                },
                onHapticEvent = { haptic ->
                    externalGizmoCallbacks.onHapticEvent(haptic)
                },
                onBuildTransformCancel = {
                    externalGizmoCallbacks.onBuildTransformCancel()
                },
                onSubObjectTranslate = { localId, localDelta, isFinal ->
                    externalGizmoCallbacks.onSubObjectTranslate(localId, localDelta, isFinal)
                    reprojectSubObjectOverlay()
                },
                onSubObjectTranslateCancel = {
                    externalGizmoCallbacks.onSubObjectTranslateCancel()
                    reprojectSubObjectOverlay()
                },
            ),
        )
    }

    fun setGizmoCallbacks(callbacks: ViewportGizmoCallbacks?) {
        externalGizmoCallbacks = callbacks ?: ViewportGizmoCallbacks()
    }

    fun configureGizmo(config: ViewportGizmoConfig) {
        selectedLocalIds = config.selectedLocalIds.toSet()
        gizmoController.configure(config)
    }

    fun configureSubObjectOverlay(
        localId: Long?,
        mode: SubObjectEditMode,
        selectedIds: Set<Int>,
    ) {
        synchronized(subObjectOverlayLock) {
            subObjectOverlayLocalId = localId
            subObjectOverlayMode = mode
            subObjectOverlaySelectedIds = selectedIds
            reprojectSubObjectOverlayLocked()
        }
    }

    fun reprojectSubObjectOverlay() {
        synchronized(subObjectOverlayLock) {
            reprojectSubObjectOverlayLocked()
        }
    }

    fun pickSubObjectAtPixels(
        xPx: Float,
        yPx: Float,
        density: Float = 2f,
    ): Int? = SubObjectMeshProjector.pickElement(
        overlay = _subObjectOverlayState.value,
        xPx = xPx,
        yPx = yPx,
        density = density,
    )

    private fun reprojectSubObjectOverlayLocked() {
        val localId = subObjectOverlayLocalId
        val pose = lastOverlayCameraPose
        if (localId == null || pose == null || lastOverlayViewportWidth <= 0 || lastOverlayViewportHeight <= 0) {
            if (_subObjectOverlayState.value.isActive) {
                _subObjectOverlayState.value = ProjectedSubObjectOverlay.INACTIVE
            }
            return
        }
        val prim = scene.get(localId)
        val mesh = editableMeshProvider(localId)
        if (prim == null || mesh == null) {
            if (_subObjectOverlayState.value.isActive) {
                _subObjectOverlayState.value = ProjectedSubObjectOverlay.INACTIVE
            }
            return
        }
        val (worldPos, worldRot) = scene.worldTransform(prim) ?: (prim.position to prim.rotation)
        _subObjectOverlayState.value = SubObjectMeshProjector.project(
            localId = localId,
            mesh = mesh,
            worldPos = worldPos,
            worldRot = worldRot,
            scale = prim.scale,
            mode = subObjectOverlayMode,
            selectedIds = subObjectOverlaySelectedIds,
            pose = pose,
            fovDegrees = lastOverlayFovDegrees,
            nearPlane = lastOverlayNearPlane,
            farPlane = lastOverlayFarPlane,
            width = lastOverlayViewportWidth,
            height = lastOverlayViewportHeight,
        )
    }

    fun updateGizmoFrame(
        cameraState: BuildStudioCameraState,
        fovDegrees: Float,
        nearPlane: Float,
        farPlane: Float,
        viewportWidth: Int,
        viewportHeight: Int,
        nowNanos: Long,
        destroyed: Boolean = false,
    ) {
        val pose = cameraState.toCameraPose(fovDegrees)
        gizmoController.updateFrame(
            pose = pose,
            fovDegrees = fovDegrees,
            nearPlane = nearPlane,
            farPlane = farPlane,
            viewportWidth = viewportWidth,
            viewportHeight = viewportHeight,
            nowNanos = nowNanos,
            destroyed = destroyed,
            cubemapPoseOverride = null,
            stereoPreviewEnabled = false,
            lastStereoEyes = null,
        )
        synchronized(subObjectOverlayLock) {
            if (destroyed || viewportWidth <= 0 || viewportHeight <= 0) {
                lastOverlayCameraPose = null
                if (_subObjectOverlayState.value.isActive) {
                    _subObjectOverlayState.value = ProjectedSubObjectOverlay.INACTIVE
                }
            } else {
                lastOverlayCameraPose = pose
                lastOverlayFovDegrees = fovDegrees
                lastOverlayNearPlane = nearPlane
                lastOverlayFarPlane = farPlane
                lastOverlayViewportWidth = viewportWidth
                lastOverlayViewportHeight = viewportHeight
                reprojectSubObjectOverlayLocked()
            }
        }
    }

    fun onStylusHover(action: Int, xPx: Float, yPx: Float): GizmoHandleId? = gizmoController.onStylusHover(action, xPx, yPx)

    fun onGizmoGrabDown(
        xPx: Float,
        yPx: Float,
        toolType: Int = MotionEvent.TOOL_TYPE_FINGER,
    ): Boolean = gizmoController.onGizmoGrabDown(xPx, yPx, toolType)

    fun onGizmoGrabMove(xPx: Float, yPx: Float) {
        gizmoController.onGizmoGrabMove(xPx, yPx)
        if (!gizmoController.isMeasureMode) {
            onSceneMutated()
        }
    }

    fun onGizmoGrabUp(xPx: Float, yPx: Float) {
        gizmoController.onGizmoGrabUp(xPx, yPx)
        if (!gizmoController.isMeasureMode) {
            onSceneMutated()
        }
    }

    fun onGizmoGrabCancel() {
        gizmoController.onGizmoGrabCancel()
        if (!gizmoController.isMeasureMode) {
            onSceneMutated()
        }
    }

    fun pickAtNormalized(
        normX: Float,
        normY: Float,
        cameraState: BuildStudioCameraState,
        fovYDegrees: Float = BuildStudioCameraState.DEFAULT_FOV_DEGREES,
        aspect: Float = 16f / 9f,
        maxDistance: Float = MAX_STUDIO_PICK_DISTANCE_METERS,
    ): PickHit? {
        if (!normX.isFinite() || !normY.isFinite() || !aspect.isFinite() || aspect <= 0f) return null
        val ray = WorldPicker.screenToRay(
            normX = normX.coerceIn(0f, 1f),
            normY = normY.coerceIn(0f, 1f),
            eye = cameraState.eyePosition(),
            lookAt = cameraState.targetPosition(),
            upHint = BuildStudioCameraState.WORLD_UP,
            fovYDegrees = fovYDegrees,
            aspect = aspect,
        )
        return WorldPicker.pick(
            ray = ray,
            scene = scene,
            ignoreLocalId = null,
            maxDistance = maxDistance,
            geometryProvider = pickingSupport::cpuFacesForPick,
            transformProvider = pickingSupport::pickTransformForObject,
            isRiggedProvider = { false },
            riggedHalfExtentsProvider = { null },
            ignoreAvatars = true,
            localHalfExtentsProvider = pickingSupport::editableLocalHalfExtentsForObject,
            usesNormalizedUnitSpaceProvider = pickingSupport::usesNormalizedUnitSpaceForPick,
        )
    }

    fun pickAtPixels(
        xPx: Float,
        yPx: Float,
        viewportWidth: Int,
        viewportHeight: Int,
        cameraState: BuildStudioCameraState,
        fovYDegrees: Float = BuildStudioCameraState.DEFAULT_FOV_DEGREES,
        maxDistance: Float = MAX_STUDIO_PICK_DISTANCE_METERS,
    ): PickHit? {
        if (viewportWidth <= 0 || viewportHeight <= 0) return null
        val normX = xPx / viewportWidth.toFloat()
        val normY = yPx / viewportHeight.toFloat()
        val aspect = viewportWidth.toFloat() / viewportHeight.toFloat()
        return pickAtNormalized(
            normX = normX,
            normY = normY,
            cameraState = cameraState,
            fovYDegrees = fovYDegrees,
            aspect = aspect,
            maxDistance = maxDistance,
        )?.copy(screenX = xPx, screenY = yPx)
    }

    fun selectInMarqueePixels(
        rect: app.linkpoint.viewer.world.shared.MarqueeSelectionRect,
        viewportWidth: Int,
        viewportHeight: Int,
        cameraState: BuildStudioCameraState,
        fovYDegrees: Float = BuildStudioCameraState.DEFAULT_FOV_DEGREES,
        candidateFilter: ((SimObject, Vec3) -> Boolean)? = null,
        selectBySurrounding: Boolean = false,
    ): List<Long> {
        if (viewportWidth <= 0 || viewportHeight <= 0) return emptyList()
        val pose = app.linkpoint.core.scene.CameraPose(
            eye = cameraState.eyePosition(),
            center = cameraState.targetPosition(),
            up = BuildStudioCameraState.WORLD_UP,
        )
        return app.linkpoint.viewer.world.shared.MarqueeSelectionProjector.selectRootsInMarquee(
            rect = rect,
            viewWidth = viewportWidth,
            viewHeight = viewportHeight,
            pose = pose,
            fovDegrees = fovYDegrees,
            scene = scene,
            transformProvider = pickingSupport::pickTransformForObject,
            candidateFilter = candidateFilter,
            selectBySurrounding = selectBySurrounding,
        )
    }

    fun pickGroundPlaneAtPixels(
        xPx: Float,
        yPx: Float,
        viewportWidth: Int,
        viewportHeight: Int,
        cameraState: BuildStudioCameraState,
        fovYDegrees: Float = BuildStudioCameraState.DEFAULT_FOV_DEGREES,
        groundZ: Float? = null,
    ): Vec3? {
        if (viewportWidth <= 0 || viewportHeight <= 0) return null
        val resolvedGroundZ = groundZ ?: resolveBuildStudioStageAnchor(
            scene = scene,
            cameraTarget = cameraState.targetPosition(),
        ).floorOrigin.z
        val normX = (xPx / viewportWidth.toFloat()).coerceIn(0f, 1f)
        val normY = (yPx / viewportHeight.toFloat()).coerceIn(0f, 1f)
        val aspect = viewportWidth.toFloat() / viewportHeight.toFloat()
        val ray = WorldPicker.screenToRay(
            normX = normX,
            normY = normY,
            eye = cameraState.eyePosition(),
            lookAt = cameraState.targetPosition(),
            upHint = BuildStudioCameraState.WORLD_UP,
            fovYDegrees = fovYDegrees,
            aspect = aspect,
        )
        val dz = ray.dir.z
        if (kotlin.math.abs(dz) < 1e-5f) return null
        val t = (resolvedGroundZ - ray.origin.z) / dz
        if (!t.isFinite() || t <= 0f || t > MAX_STUDIO_PICK_DISTANCE_METERS) return null
        return ray.pointAt(t)
    }

    fun applyTransformUpdates(updates: List<GizmoBuildTransformUpdate>) {
        if (updates.isEmpty()) return
        for (update in updates) {
            scene.updateObjectLocal(update.localId) { obj ->
                obj.copy(
                    position = update.position ?: obj.position,
                    rotation = update.rotation ?: obj.rotation,
                    scale = update.scale ?: obj.scale,
                )
            }
        }
        onSceneMutated()
    }

    fun clearCaches() {
        pickingSupport.clearSculptFaceCache()
        sharedPool.clear()
        gizmoController.reset()
        synchronized(subObjectOverlayLock) {
            lastOverlayCameraPose = null
            _subObjectOverlayState.value = ProjectedSubObjectOverlay.INACTIVE
        }
    }

    companion object {
        private const val DEFAULT_LOD_FACTOR = 2f
        const val MAX_STUDIO_PICK_DISTANCE_METERS = 160f
    }
}

/**
 * Replaces the active Build Studio async asset resolution [Job] when a new resolution batch is
 * launched, cancelling any superseded in-flight job while keeping the current job running when
 * [nextJob] is `null`.
 */
internal fun replaceBuildStudioAssetResolutionJob(
    previousJob: Job?,
    nextJob: Job?,
): Job? {
    if (nextJob == null) return previousJob
    if (previousJob !== nextJob) {
        previousJob?.cancel()
    }
    return nextJob
}

private val INACTIVE_SUB_OBJECT_OVERLAY_FLOW: StateFlow<ProjectedSubObjectOverlay> =
    MutableStateFlow(ProjectedSubObjectOverlay.INACTIVE).asStateFlow()

/**
 * Viewport-facing contract implemented by [OfflineBuildStudioRenderer] so
 * [app.linkpoint.viewer.ui.OfflineBuildStudioViewport] can be unit-tested in Robolectric
 * without loading native Filament libraries.
 */
interface BuildStudioViewportRenderer :
    RenderMemoryTrimmable,
    GpuCacheInvalidatable {
    val gizmoState: StateFlow<ProjectedGizmoState>

    val subObjectOverlayState: StateFlow<ProjectedSubObjectOverlay>
        get() = INACTIVE_SUB_OBJECT_OVERLAY_FLOW

    fun attach(textureView: TextureView)

    fun setPaused(paused: Boolean)

    fun updateSettings(settings: StudioRenderSettings) {}

    fun updateCamera(next: BuildStudioCameraState)

    fun setLightingPreset(preset: DressingRoomLightingPreset)

    fun markSceneGeometryDirty()

    fun markPrimGeometryDirty(localId: Long) {
        markSceneGeometryDirty()
    }

    fun markSceneTransformsDirty()

    fun setArrayGhostPreview(preview: ProceduralArrayGhostPreview?) {}

    fun setSitTargetGhostPreview(preview: SitTargetGhostPreview?) {}

    fun setParticlePreviewOverride(override: ParticlePreviewOverride?) {}

    fun configureGizmo(config: ViewportGizmoConfig)

    fun configureSubObjectOverlay(
        localId: Long?,
        mode: SubObjectEditMode,
        selectedIds: Set<Int>,
    ) {}

    fun pickSubObjectAtPixels(
        xPx: Float,
        yPx: Float,
        density: Float = 2f,
    ): Int? = null

    fun setGizmoCallbacks(callbacks: ViewportGizmoCallbacks?)

    fun onGizmoGrabDown(
        xPx: Float,
        yPx: Float,
        toolType: Int = MotionEvent.TOOL_TYPE_FINGER,
    ): Boolean

    fun onGizmoGrabMove(xPx: Float, yPx: Float)

    fun onGizmoGrabUp(xPx: Float, yPx: Float)

    fun onGizmoGrabCancel()

    fun pickAtPixels(xPx: Float, yPx: Float): PickHit?

    fun selectInMarqueePixels(
        rect: app.linkpoint.viewer.world.shared.MarqueeSelectionRect,
        candidateFilter: ((SimObject, Vec3) -> Boolean)? = null,
        selectBySurrounding: Boolean = false,
    ): List<Long> = emptyList()

    fun pickGroundPlaneAtPixels(xPx: Float, yPx: Float): Vec3? = null

    fun destroy()
}
