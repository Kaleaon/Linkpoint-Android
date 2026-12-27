package app.linkpoint.viewer.world

import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Choreographer
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.cache.CacheBucket
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.image.J2kDecoder
import app.linkpoint.core.image.J2kHeader
import app.linkpoint.core.image.J2kImage
import app.linkpoint.core.image.LocalTextureRegistry
import app.linkpoint.core.image.StudioLocalAssetStore
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TextureOps
import app.linkpoint.core.scene.AlphaMode
import app.linkpoint.core.scene.AlphaResolver
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.FilamentDithering
import app.linkpoint.core.scene.FilamentEngineWorkload
import app.linkpoint.core.scene.FilamentLightSpec
import app.linkpoint.core.scene.FilamentQualityLevel
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.LIGHT_FAR_CLIP
import app.linkpoint.core.scene.LegacyAlphaMode
import app.linkpoint.core.scene.LegacyMaterial
import app.linkpoint.core.scene.LightCandidate
import app.linkpoint.core.scene.LlMesh
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.PlanarUvProjector
import app.linkpoint.core.scene.PrimVolume
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.ResolvedFaceAlpha
import app.linkpoint.core.scene.ResolvedPbr
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WorldPicker
import app.linkpoint.core.scene.composeTrsMatrix
import app.linkpoint.core.scene.resolveFilamentLights
import app.linkpoint.core.scene.selectNearbyLights
import app.linkpoint.viewer.BoundedBitmapDecoder
import app.linkpoint.viewer.MemoryBudgetProfile
import app.linkpoint.viewer.world.shared.GizmoBuildTransformUpdate
import app.linkpoint.viewer.world.shared.GizmoHandleId
import app.linkpoint.viewer.world.shared.GizmoMode
import app.linkpoint.viewer.world.shared.ProjectedGizmoState
import app.linkpoint.viewer.world.shared.SharedFramePacingCoordinator
import app.linkpoint.viewer.world.shared.SharedRenderResourcePool
import app.linkpoint.viewer.world.shared.SharedSurfaceFrameRateApplier
import app.linkpoint.viewer.world.shared.SharedWorldPickingSupport
import app.linkpoint.viewer.world.shared.TextureColorSpace
import app.linkpoint.viewer.world.shared.ViewportGizmoCallbacks
import app.linkpoint.viewer.world.shared.ViewportGizmoConfig
import app.linkpoint.viewer.world.shared.ViewportGizmoController
import com.google.android.filament.Box
import com.google.android.filament.Camera
import com.google.android.filament.ColorGrading
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.LightManager
import com.google.android.filament.MaterialInstance
import com.google.android.filament.RenderableManager
import com.google.android.filament.Renderer
import com.google.android.filament.Scene
import com.google.android.filament.SwapChain
import com.google.android.filament.Texture
import com.google.android.filament.ToneMapper
import com.google.android.filament.View
import com.google.android.filament.Viewport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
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
        if (obj.isAvatar || obj.pcode != PCode.PRIM) continue
        val (worldPos, worldRot) = scene.worldTransform(obj) ?: (obj.position to obj.rotation)
        if (!worldPos.x.isFinite() || !worldPos.y.isFinite() || !worldPos.z.isFinite()) continue

        val hx = if (obj.scale.x.isFinite() && obj.scale.x > 0f) obj.scale.x * 0.5f else 0f
        val hy = if (obj.scale.y.isFinite() && obj.scale.y > 0f) obj.scale.y * 0.5f else 0f
        val hz = if (obj.scale.z.isFinite() && obj.scale.z > 0f) obj.scale.z * 0.5f else 0f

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
 * Pure-Kotlin render quality and frame-pacing profile for [OfflineBuildStudioRenderer].
 */
internal data class BuildStudioRenderProfile(
    val deviceTier: DeviceTier,
    val capTo30Fps: Boolean,
    val antiAliasingEnabled: Boolean,
    val resolutionProfile: WorldRenderOptimization.RenderResolutionProfile,
    val anisotropyLevel: Float = 0f,
    val shadowsEnabled: Boolean = false,
    val shadowMapSize: Int = 0,
    val ssaoEnabled: Boolean = false,
    val ssaoResolution: Float = 0.5f,
    val ssaoQuality: FilamentQualityLevel = FilamentQualityLevel.LOW,
    val screenSpaceRefractionEnabled: Boolean = false,
    val hdrColorBufferQuality: FilamentQualityLevel = FilamentQualityLevel.HIGH,
    val dithering: FilamentDithering = FilamentDithering.NONE,
)

internal fun resolveBuildStudioRenderProfile(
    deviceTier: DeviceTier,
    postProcessingSupported: Boolean,
    batterySaverEnabled: Boolean = false,
    thermalTier: ThermalHeadroomTier = ThermalHeadroomTier.NORMAL,
    gameMode: AndroidGameMode = AndroidGameMode.UNSUPPORTED,
): BuildStudioRenderProfile {
    val isConstrained = deviceTier == DeviceTier.CONSTRAINED
    val effectiveBatteryEco = batterySaverEnabled || gameMode == AndroidGameMode.BATTERY
    val dynamicResolutionEnabled = isConstrained || effectiveBatteryEco || thermalTier != ThermalHeadroomTier.NORMAL
    val base = resolveStudioBaseRenderProfile(
        deviceTier = deviceTier,
        postProcessingSupported = postProcessingSupported,
        dynamicResolutionEnabled = dynamicResolutionEnabled,
        batterySaverEnabled = batterySaverEnabled,
        thermalTier = thermalTier,
        gameMode = gameMode,
    )
    return BuildStudioRenderProfile(
        deviceTier = deviceTier,
        capTo30Fps = base.capTo30Fps,
        antiAliasingEnabled = base.antiAliasingEnabled,
        resolutionProfile = base.resolutionProfile,
        anisotropyLevel = base.anisotropyLevel,
        shadowsEnabled = base.shadowsEnabled,
        shadowMapSize = base.shadowMapSize,
        ssaoEnabled = base.ssaoEnabled,
        ssaoResolution = base.ssaoResolution,
        ssaoQuality = base.ssaoQuality,
        screenSpaceRefractionEnabled = base.screenSpaceRefractionEnabled,
        hdrColorBufferQuality = base.hdrColorBufferQuality,
        dithering = base.dithering,
    )
}

/**
 * Immutable token representing an active cached-texture decode batch started by
 * [BuildStudioTextureLoadQueue].
 */
internal data class BuildStudioTextureLoadBatch(
    val generation: Long,
    val ids: List<UUID>,
)

/**
 * Pure-Kotlin texture load queue coordinator for [OfflineBuildStudioRenderer].
 *
 * Tracks [pendingTextureIds], [inFlightTextureIds], and [attemptedTextureIds] separately so
 * overlapping scene edits queue newly discovered texture UUIDs without cancelling an active
 * decode batch, record UUIDs in [attemptedTextureIds] only after completion, and release
 * [inFlightTextureIds] on cancellation so interrupted textures remain retryable.
 */
internal class BuildStudioTextureLoadQueue {
    private val lock = Any()
    private val pendingIds = LinkedHashSet<UUID>()
    private val inFlightIds = LinkedHashSet<UUID>()
    private val attemptedIds = LinkedHashSet<UUID>()
    private var nextGeneration: Long = 0L
    private var activeBatchGeneration: Long = 0L

    val pendingTextureIds: Set<UUID>
        get() = synchronized(lock) { LinkedHashSet(pendingIds) }

    val inFlightTextureIds: Set<UUID>
        get() = synchronized(lock) { LinkedHashSet(inFlightIds) }

    val attemptedTextureIds: Set<UUID>
        get() = synchronized(lock) { LinkedHashSet(attemptedIds) }

    val isBatchRunning: Boolean
        get() = synchronized(lock) { inFlightIds.isNotEmpty() }

    val hasPending: Boolean
        get() = synchronized(lock) { pendingIds.isNotEmpty() }

    /**
     * Enqueues [ids] that are not already pending, in-flight, or completed in [attemptedIds].
     * Returns `true` if at least one new UUID was added to [pendingTextureIds].
     */
    fun enqueue(ids: Iterable<UUID>): Boolean = synchronized(lock) {
        var addedAny = false
        for (id in ids) {
            if (id !in pendingIds && id !in inFlightIds && id !in attemptedIds) {
                val _ = pendingIds.add(id)
                addedAny = true
            }
        }
        addedAny
    }

    /**
     * Enqueues new eligible UUIDs from [prioritizedIds] and reorders existing [pendingTextureIds]
     * so higher-priority entries decode ahead of lower-priority pending entries. Any previously
     * pending UUIDs absent from [prioritizedIds] remain queued after the prioritized entries in
     * their original relative order. Returns `true` if at least one new UUID was added.
     */
    fun enqueuePrioritized(prioritizedIds: Iterable<UUID>): Boolean = synchronized(lock) {
        var addedAny = false
        val reordered = LinkedHashSet<UUID>()
        for (id in prioritizedIds) {
            if (id in pendingIds) {
                val _ = reordered.add(id)
            } else if (id !in inFlightIds && id !in attemptedIds) {
                val _ = reordered.add(id)
                addedAny = true
            }
        }
        for (id in pendingIds) {
            val _ = reordered.add(id)
        }
        pendingIds.clear()
        val _ = pendingIds.addAll(reordered)
        addedAny
    }

    /**
     * Moves all currently pending UUIDs into [inFlightTextureIds] and returns a new
     * [BuildStudioTextureLoadBatch] if no batch is currently running and [pendingTextureIds]
     * is non-empty; otherwise returns `null`.
     */
    fun startNextBatch(): BuildStudioTextureLoadBatch? = synchronized(lock) {
        if (inFlightIds.isNotEmpty() || pendingIds.isEmpty()) return@synchronized null
        val batchIds = ArrayList<UUID>(pendingIds)
        pendingIds.clear()
        val _ = inFlightIds.addAll(batchIds)
        val generation = ++nextGeneration
        activeBatchGeneration = generation
        BuildStudioTextureLoadBatch(generation = generation, ids = batchIds)
    }

    fun isActiveBatch(batch: BuildStudioTextureLoadBatch): Boolean = synchronized(lock) {
        activeBatchGeneration == batch.generation && batch.generation != 0L
    }

    /**
     * Completes [batch], removing its UUIDs from [inFlightTextureIds] and recording only
     * [completedIds] (uploaded textures, cache misses, or decode errors) in [attemptedTextureIds].
     * UUIDs omitted from [completedIds] (e.g. skipped due to texture budget limits) remain
     * eligible for future loads; any omitted UUID present in [requeueActiveIds] is immediately
     * returned to [pendingTextureIds] so follow-up batches can drain it without another edit.
     */
    fun completeBatch(
        batch: BuildStudioTextureLoadBatch,
        completedIds: Iterable<UUID>,
        requeueActiveIds: Set<UUID> = emptySet(),
    ): Boolean = synchronized(lock) {
        if (activeBatchGeneration != batch.generation || batch.generation == 0L) {
            return@synchronized false
        }
        val completedSet = if (completedIds is Set<UUID>) completedIds else completedIds.toSet()
        val _ = inFlightIds.removeAll(batch.ids.toSet())
        for (id in completedSet) {
            val _ = attemptedIds.add(id)
            val _ = pendingIds.remove(id)
        }
        if (requeueActiveIds.isNotEmpty()) {
            for (id in batch.ids) {
                if (id in requeueActiveIds && id !in completedSet && id !in attemptedIds && id !in inFlightIds) {
                    val _ = pendingIds.add(id)
                }
            }
        }
        if (inFlightIds.isEmpty()) {
            activeBatchGeneration = 0L
        }
        true
    }

    /**
     * Releases [batch] from [inFlightTextureIds] without marking any of its UUIDs as attempted
     * (used in a `finally` block when a decode batch is cancelled or aborted early).
     */
    fun releaseBatch(batch: BuildStudioTextureLoadBatch) {
        synchronized(lock) {
            if (activeBatchGeneration != batch.generation || batch.generation == 0L) {
                return
            }
            val _ = inFlightIds.removeAll(batch.ids.toSet())
            if (inFlightIds.isEmpty()) {
                activeBatchGeneration = 0L
            }
        }
    }

    /** Removes UUIDs no longer referenced by the scene from pending and attempted sets. */
    fun pruneUnreferenced(activeTextureIds: Set<UUID>) {
        synchronized(lock) {
            val _ = pendingIds.retainAll(activeTextureIds)
            val _ = attemptedIds.retainAll(activeTextureIds)
        }
    }

    /** Synchronizes [attemptedTextureIds] with external eviction or tier-upgrade resets. */
    fun retainAttempted(attempted: Set<UUID>) {
        synchronized(lock) {
            val _ = attemptedIds.retainAll(attempted)
        }
    }

    /** Drops queued pending UUIDs without marking them attempted (e.g. when budget is exhausted). */
    fun clearPending() {
        synchronized(lock) {
            pendingIds.clear()
        }
    }

    /** Cancels pending and in-flight tracking without clearing completed [attemptedTextureIds]. */
    fun clearPendingAndInFlight() {
        synchronized(lock) {
            pendingIds.clear()
            inFlightIds.clear()
            nextGeneration++
            activeBatchGeneration = 0L
        }
    }

    /** Resets all pending, in-flight, and attempted tracking during renderer teardown. */
    fun clear() {
        synchronized(lock) {
            pendingIds.clear()
            inFlightIds.clear()
            attemptedIds.clear()
            nextGeneration++
            activeBatchGeneration = 0L
        }
    }
}

internal data class BuildStudioBatchCommitResult(
    val uploadedCount: Int,
    val completedIds: Set<UUID>,
    val skippedStaleDecodedCount: Int,
    val shouldLaunchNextBatch: Boolean,
)

/**
 * Pure-Kotlin main-thread batch completion helper for [OfflineBuildStudioRenderer].
 *
 * Filters [decodedMap] and [missedIds] against [activeRequiredColorSpaces] before uploading or
 * recording attempts, re-queues active unuploaded [BuildStudioTextureLoadBatch.ids] when
 * remaining texture budget allows another load (and the batch either made progress or its tier
 * budget expanded mid-batch), and indicates whether a follow-up batch should launch immediately.
 */
internal fun <T : Any> finishBuildStudioTextureLoadBatch(
    batch: BuildStudioTextureLoadBatch,
    decodedMap: Map<UUID, TextureData>,
    missedIds: Iterable<UUID>,
    activeRequiredColorSpaces: Map<UUID, Set<TextureColorSpace>>,
    initialMaxSlots: Int,
    initialMaxBytes: Long,
    currentDeviceTier: DeviceTier,
    textureBudgetController: BuildStudioTextureBudgetController<T>,
    textureLoadQueue: BuildStudioTextureLoadQueue,
    createTexture: (TextureData, Texture.InternalFormat) -> T?,
): BuildStudioBatchCommitResult {
    val completedIds = LinkedHashSet<UUID>()
    for (id in missedIds) {
        if (id !in activeRequiredColorSpaces) continue
        textureBudgetController.markAttempted(id)
        val _ = completedIds.add(id)
    }

    val filteredDecoded = LinkedHashMap<UUID, TextureData>()
    val filteredRequiredColorSpaces = LinkedHashMap<UUID, Set<TextureColorSpace>>()
    var skippedStaleDecodedCount = 0
    for ((id, texData) in decodedMap) {
        val activeSpaces = activeRequiredColorSpaces[id]
        if (activeSpaces == null) {
            skippedStaleDecodedCount++
            continue
        }
        filteredDecoded[id] = texData
        filteredRequiredColorSpaces[id] = activeSpaces.ifEmpty { setOf(TextureColorSpace.SRGB) }
    }

    var uploadedCount = 0
    if (filteredDecoded.isNotEmpty()) {
        uploadedCount = textureBudgetController.commitDecodedTextures(
            decoded = filteredDecoded,
            deviceTier = currentDeviceTier,
            requiredColorSpaces = filteredRequiredColorSpaces,
            createTexture = createTexture,
        )
        for (id in filteredDecoded.keys) {
            val spaces = filteredRequiredColorSpaces[id].orEmpty().ifEmpty { setOf(TextureColorSpace.SRGB) }
            if (textureBudgetController.hasAllColorSpaces(id, spaces)) {
                val _ = completedIds.add(id)
            }
        }
    }

    val remainingSlots = textureBudgetController.remainingTextureSlots(currentDeviceTier)
    val remainingBytes = textureBudgetController.remainingDecodedBytes(currentDeviceTier)
    val hasRemainingBudget = remainingSlots > 0 && remainingBytes > 0L
    val budgetExpanded = textureBudgetController.maxTextureCount(currentDeviceTier) > initialMaxSlots ||
        textureBudgetController.maxDecodedBytes(currentDeviceTier) > initialMaxBytes
    val madeProgress = uploadedCount > 0 || completedIds.isNotEmpty() || skippedStaleDecodedCount > 0
    val requeueActiveIds = if (hasRemainingBudget && (budgetExpanded || madeProgress)) {
        activeRequiredColorSpaces.keys
    } else {
        emptySet()
    }
    val _ = textureLoadQueue.completeBatch(
        batch = batch,
        completedIds = completedIds,
        requeueActiveIds = requeueActiveIds,
    )
    return BuildStudioBatchCommitResult(
        uploadedCount = uploadedCount,
        completedIds = completedIds,
        skippedStaleDecodedCount = skippedStaleDecodedCount,
        shouldLaunchNextBatch = textureLoadQueue.hasPending && hasRemainingBudget,
    )
}

/**
 * Pure-Kotlin face shader and alpha routing decision for offline prim faces.
 */
internal data class BuildStudioFaceDecision(
    val effectiveAlpha: Float,
    val resolvedAlpha: ResolvedFaceAlpha,
    val shader: WorldRenderOptimization.FilamentFaceShader,
) {
    val isHidden: Boolean
        get() = shader == WorldRenderOptimization.FilamentFaceShader.HIDDEN
}

internal fun resolveBuildStudioFaceDecision(
    faceApp: FaceAppearance,
    textureHasAlpha: Boolean,
    textureFullyTransparent: Boolean,
    allowLit: Boolean = true,
    pbrAlphaMode: AlphaMode? = null,
    pbrAlphaCutoff: Float = BUILD_STUDIO_ALPHA_MASK_CUTOFF,
    pbrBaseColorAlpha: Float = 1f,
    transmissionFactor: Float = 0f,
    allowLitRefraction: Boolean = false,
    isUnlit: Boolean = false,
    legacyAlphaMode: LegacyAlphaMode? = null,
    legacyAlphaCutoff: Float = 0f,
): BuildStudioFaceDecision {
    val effectiveAlpha = (faceApp.color.getOrElse(3) { 1f } * pbrBaseColorAlpha).coerceIn(0f, 1f)
    val resolvedAlpha = AlphaResolver.resolve(
        hud = false,
        isInvisibleTexture = false,
        faceAlpha = effectiveAlpha,
        isBom = false,
        textureHasAlpha = textureHasAlpha,
        textureFullyTransparent = textureFullyTransparent,
        pbrAlphaMode = pbrAlphaMode,
        pbrAlphaCutoff = pbrAlphaCutoff,
        legacyAlphaMode = legacyAlphaMode,
        legacyAlphaCutoff = legacyAlphaCutoff,
    )
    val shader = WorldRenderOptimization.selectFilamentFaceShader(
        resolvedAlpha = resolvedAlpha,
        fullbright = faceApp.fullbright,
        glow = faceApp.glow,
        hud = false,
        allowLitBlend = true,
        allowLit = allowLit,
        isUnlit = isUnlit,
        transmissionFactor = transmissionFactor,
        allowLitRefraction = allowLitRefraction,
    )
    return BuildStudioFaceDecision(
        effectiveAlpha = effectiveAlpha,
        resolvedAlpha = resolvedAlpha,
        shader = shader,
    )
}

private const val BUILD_STUDIO_ALPHA_MASK_CUTOFF = 0.5f

/**
 * Pure-Kotlin per-face material resolution for [OfflineBuildStudioRenderer], enforcing strict
 * glTF 2.0 PBR precedence over legacy Blinn-Phong [LegacyMaterial] parameters, textures, UV
 * transforms, emissive alpha masking, and alpha routing.
 */
internal data class BuildStudioFaceMaterialResolution(
    val baseTextureId: UUID?,
    val normalTextureId: UUID?,
    val mrOrSpecTextureId: UUID?,
    val emissiveTextureId: UUID?,
    val occlusionTextureId: UUID?,
    val effectivePbr: ResolvedPbr,
    val baseKhr: TextureTransform?,
    val normalKhr: TextureTransform?,
    val mrKhr: TextureTransform?,
    val emissiveKhr: TextureTransform?,
    val occlusionKhr: TextureTransform?,
    val emissiveMask: Boolean,
    val legacyNormalUv: Boolean,
    val legacyAlphaMode: LegacyAlphaMode?,
    val legacyAlphaCutoff: Float,
    val extendedPbr: ExtendedPbrPlan = ExtendedPbrPlan(),
)

internal fun resolveBuildStudioFaceMaterial(
    faceApp: FaceAppearance,
    pbr: ResolvedPbr?,
    legacyMaterial: LegacyMaterial?,
    allowExtendedPbr: Boolean = true,
): BuildStudioFaceMaterialResolution {
    val effectivePbr = resolveEffectiveFacePbr(
        pbr = pbr,
        legacyMaterial = legacyMaterial,
        isBom = false,
        isGpuSkinned = false,
        hud = false,
        shininess = faceApp.shininess,
    )
    val baseTextureId = pbr?.textures?.get(TextureSlot.BASE_COLOR)?.takeUnless { it == FaceAppearance.NULL_ID }
        ?: faceApp.textureId.takeIf { it != FaceAppearance.NULL_ID }
    val normalTextureId = resolveEffectiveNormalTextureId(
        pbr = pbr,
        legacyMaterial = legacyMaterial,
        hud = false,
    )?.takeUnless { it == FaceAppearance.NULL_ID }
    val mrOrSpecTextureId = resolveEffectiveMrOrSpecTextureId(
        pbr = pbr,
        legacyMaterial = legacyMaterial,
        hud = false,
    )?.takeUnless { it == FaceAppearance.NULL_ID }
    val emissiveTextureId = pbr?.textures?.get(TextureSlot.EMISSIVE)?.takeUnless { it == FaceAppearance.NULL_ID }
    val occlusionTextureId = pbr?.textures?.get(TextureSlot.OCCLUSION)?.takeUnless { it == FaceAppearance.NULL_ID }
    val baseKhr = pbr?.textures?.get(TextureSlot.BASE_COLOR)
        ?.let { pbr.transforms[TextureSlot.BASE_COLOR] }
    val normalKhr = normalTextureId?.let { effectivePbr.transforms[TextureSlot.NORMAL] }
    val mrKhr = mrOrSpecTextureId?.let {
        if (pbr != null) {
            pbr.transforms[TextureSlot.METALLIC_ROUGHNESS]
        } else {
            effectivePbr.legacySpecular?.specTransform
        }
    }
    val emissiveKhr = emissiveTextureId?.let { pbr.transforms[TextureSlot.EMISSIVE] }
    val occlusionKhr = occlusionTextureId?.let { pbr.transforms[TextureSlot.OCCLUSION] }
    val emissiveMask = resolveDiffuseAlphaEmissiveMask(
        pbr = pbr,
        legacyMaterial = legacyMaterial,
        hud = false,
    )
    val legacyNormalUv = normalTextureId != null && resolveLegacyNormalUv(
        pbr = pbr,
        legacyMaterial = legacyMaterial,
        hud = false,
    )
    val extendedPbr = resolveBuildStudioExtendedPbrPlan(
        pbr = effectivePbr,
        allowExtendedPbr = allowExtendedPbr,
    )
    return BuildStudioFaceMaterialResolution(
        baseTextureId = baseTextureId,
        normalTextureId = normalTextureId,
        mrOrSpecTextureId = mrOrSpecTextureId,
        emissiveTextureId = emissiveTextureId,
        occlusionTextureId = occlusionTextureId,
        effectivePbr = effectivePbr,
        baseKhr = baseKhr,
        normalKhr = normalKhr,
        mrKhr = mrKhr,
        emissiveKhr = emissiveKhr,
        occlusionKhr = occlusionKhr,
        emissiveMask = emissiveMask,
        legacyNormalUv = legacyNormalUv,
        legacyAlphaMode = if (pbr == null) legacyMaterial?.diffuseAlphaMode else null,
        legacyAlphaCutoff = if (pbr == null) legacyMaterial?.normalizedAlphaCutoff ?: 0f else 0f,
        extendedPbr = extendedPbr,
    )
}

/**
 * Pure-Kotlin extended PBR texture binding bundle for Offline Build Studio lit faces.
 */
internal data class BuildStudioExtendedPbrBinding<T>(
    val clearcoatTexture: T? = null,
    val clearcoatKhr: TextureTransform? = null,
    val clearcoatChannelMask: Float = 0f,
    val clearcoatNormalTexture: T? = null,
    val clearcoatNormalKhr: TextureTransform? = null,
    val sheenTexture: T? = null,
    val sheenKhr: TextureTransform? = null,
    val sheenChannelMask: Float = 0f,
    val sheenTextureRequiresShaderSrgbDecode: Boolean = false,
    val anisotropyTexture: T? = null,
    val anisotropyKhr: TextureTransform? = null,
)

internal fun <T : Any> resolveBuildStudioExtendedPbrBinding(
    plan: ExtendedPbrPlan,
    shader: WorldRenderOptimization.FilamentFaceShader,
    deviceTier: DeviceTier,
    allowLit: Boolean = true,
    colorRequiresShaderSrgbDecode: Boolean = false,
    colorTexture: (UUID) -> T?,
    linearTexture: (UUID) -> T?,
): BuildStudioExtendedPbrBinding<T> {
    if (!plan.hasAnyId ||
        !isBuildStudioExtendedPbrEnabled(deviceTier = deviceTier, allowLit = allowLit) ||
        !shaderSupportsBuildStudioExtendedPbr(shader)
    ) {
        return BuildStudioExtendedPbrBinding()
    }
    val clearcoatTex = plan.clearcoatId?.let(linearTexture)
    val clearcoatKhr = clearcoatTex?.let { plan.clearcoatKhr }
    val clearcoatChannelMask = if (clearcoatTex != null) plan.clearcoatChannelMask else 0f
    val clearcoatNormalTex = plan.clearcoatNormalId?.let(linearTexture)
    val clearcoatNormalKhr = clearcoatNormalTex?.let { plan.clearcoatNormalKhr }
    val sheenTex = plan.sheenId?.let { id ->
        if (plan.sheenUsesSrgb) colorTexture(id) else linearTexture(id)
    }
    val sheenKhr = sheenTex?.let { plan.sheenKhr }
    val sheenChannelMask = if (sheenTex != null) plan.sheenChannelMask else 0f
    val sheenNeedsSrgbDecode = sheenTex != null && plan.sheenUsesSrgb && colorRequiresShaderSrgbDecode
    val anisotropyTex = plan.anisotropyId?.let(linearTexture)
    val anisotropyKhr = anisotropyTex?.let { plan.anisotropyKhr }
    return BuildStudioExtendedPbrBinding(
        clearcoatTexture = clearcoatTex,
        clearcoatKhr = clearcoatKhr,
        clearcoatChannelMask = clearcoatChannelMask,
        clearcoatNormalTexture = clearcoatNormalTex,
        clearcoatNormalKhr = clearcoatNormalKhr,
        sheenTexture = sheenTex,
        sheenKhr = sheenKhr,
        sheenChannelMask = sheenChannelMask,
        sheenTextureRequiresShaderSrgbDecode = sheenNeedsSrgbDecode,
        anisotropyTexture = anisotropyTex,
        anisotropyKhr = anisotropyKhr,
    )
}

/**
 * Pure-Kotlin unlit [Materials.face] argument bundle for Offline Build Studio faces.
 */
internal data class BuildStudioUnlitFaceArgs<T>(
    val app: FaceAppearance,
    val texture: T?,
    val blend: Boolean,
    val light: Lighting,
    val doubleSided: Boolean,
    val outputLinear: Boolean,
    val pbr: ResolvedPbr?,
    val khr: TextureTransform?,
    val masked: Boolean,
    val cutoff: Float,
    val baseTextureRequiresShaderSrgbDecode: Boolean,
    val emissiveTexture: T?,
    val emissiveKhr: TextureTransform?,
    val emissiveTextureRequiresShaderSrgbDecode: Boolean,
)

internal fun <T> resolveBuildStudioUnlitFaceArgs(
    faceApp: FaceAppearance,
    decision: BuildStudioFaceDecision,
    baseTex: T?,
    baseNeedsSrgbDecode: Boolean,
    lighting: Lighting,
    outputLinear: Boolean,
    pbr: ResolvedPbr? = null,
    khr: TextureTransform? = null,
    emissiveTex: T? = null,
    emissiveKhr: TextureTransform? = null,
    emissiveNeedsSrgbDecode: Boolean = false,
): BuildStudioUnlitFaceArgs<T> {
    val masked = decision.shader == WorldRenderOptimization.FilamentFaceShader.UNLIT_MASK
    val blend = decision.shader == WorldRenderOptimization.FilamentFaceShader.UNLIT_BLEND
    return BuildStudioUnlitFaceArgs(
        app = faceApp,
        texture = baseTex,
        blend = blend,
        light = lighting,
        doubleSided = pbr?.doubleSided == true,
        outputLinear = outputLinear,
        pbr = pbr,
        khr = khr,
        masked = masked,
        cutoff = if (masked) decision.resolvedAlpha.alphaCutoff else BUILD_STUDIO_ALPHA_MASK_CUTOFF,
        baseTextureRequiresShaderSrgbDecode = baseNeedsSrgbDecode,
        emissiveTexture = emissiveTex,
        emissiveKhr = emissiveKhr,
        emissiveTextureRequiresShaderSrgbDecode = emissiveNeedsSrgbDecode,
    )
}

/**
 * Converts a decoded [TextureData] (top-down or bottom-up RGBA8) to top-row-first RGBA8
 * downsampled to [targetMax] for Filament upload.
 */
internal fun normalizeBuildStudioRgbaToTopDown(
    rgba: ByteArray,
    width: Int,
    height: Int,
    isTopDown: Boolean,
    targetMax: Int,
): TextureData? {
    if (width <= 0 || height <= 0) return null
    val expectedBytes = width.toLong() * height.toLong() * 4L
    if (rgba.size.toLong() < expectedBytes) return null
    val topDownBytes = if (isTopDown) {
        rgba
    } else {
        val flipped = ByteArray(width * height * 4)
        val rowBytes = width * 4
        for (y in 0 until height) {
            val srcOffset = (height - 1 - y) * rowBytes
            val dstOffset = y * rowBytes
            System.arraycopy(rgba, srcOffset, flipped, dstOffset, rowBytes)
        }
        flipped
    }
    val sized = TextureOps.downsampleToMaxDimension(
        img = J2kImage(width = width, height = height, components = 4, data = topDownBytes),
        targetMaxDimension = targetMax.coerceAtLeast(1),
    )
    val topDown = TextureOps.toTopDownRgba(sized)
    return TextureData(
        width = sized.width,
        height = sized.height,
        hasAlpha = topDown.hasAlpha,
        levels = listOf(topDown.rgba),
        isFullyTransparent = topDown.isFullyTransparent,
        isTopDown = true,
    )
}

/**
 * Decodes an offline Build Studio texture [id] as top-down RGBA8 downsampled to [targetMax].
 *
 * Local synthetic UUIDs (`4c504c54-...`) are hydrated from [localAssetStore] first (supporting
 * PNG and WebP local assets via [StudioLocalAssetStore.resolveTextureData] or [encodedImageDecoder])
 * before falling back to [assetCacheManager] J2K decoding.
 */
internal fun decodeBuildStudioTexture(
    id: UUID,
    targetMax: Int,
    maxSourcePixels: Long,
    localAssetStore: StudioLocalAssetStore? = null,
    assetCacheManager: AssetCacheManager? = null,
    effectiveGrid: String = GridCacheKey.DEFAULT,
    encodedImageDecoder: (ByteArray, Int) -> TextureData? = ::decodeAndroidPngOrWebpToTopDown,
): TextureData? {
    if (LocalTextureRegistry.isLocalTextureId(id) && localAssetStore != null) {
        localAssetStore.ensureLoaded()
        val hydrated = runCatching { localAssetStore.resolveTextureData(id) }.getOrNull()
        val level0 = hydrated?.levels?.firstOrNull()
        if (hydrated != null && level0 != null) {
            normalizeBuildStudioRgbaToTopDown(
                rgba = level0,
                width = hydrated.width,
                height = hydrated.height,
                isTopDown = hydrated.isTopDown,
                targetMax = targetMax,
            )?.let { return it }
        }
        val rawBytes = runCatching { localAssetStore.readPngBytes(id) }.getOrNull()
            ?: runCatching {
                val webpFile = java.io.File(localAssetStore.assetsDir, "$id.webp")
                if (webpFile.isFile) webpFile.readBytes() else null
            }.getOrNull()
        if (rawBytes != null && rawBytes.isNotEmpty()) {
            val decodedLocal = runCatching { encodedImageDecoder(rawBytes, targetMax) }.getOrNull()
            if (decodedLocal != null) return decodedLocal
        }
    }

    val cache = assetCacheManager ?: return null
    val bytes = cache.readCachedBytesForGrid(effectiveGrid, CacheBucket.TEXTURES, "tex_$id")
        ?: return null
    return try {
        val discardLevels = J2kHeader.discardLevelsFor(bytes, targetMax)
        val img = J2kDecoder.decode(
            bytes = bytes,
            discardLevels = discardLevels,
            maxSourcePixels = maxSourcePixels.coerceAtLeast(1L),
        )
        val sized = TextureOps.downsampleToMaxDimension(img, targetMax)
        val topDown = TextureOps.toTopDownRgba(sized)
        TextureData(
            width = sized.width,
            height = sized.height,
            hasAlpha = topDown.hasAlpha,
            levels = listOf(topDown.rgba),
            isFullyTransparent = topDown.isFullyTransparent,
            isTopDown = true,
        )
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) {
        null
    }
}

private fun decodeAndroidPngOrWebpToTopDown(
    bytes: ByteArray,
    targetMax: Int,
): TextureData? {
    val bmp = BoundedBitmapDecoder.decodeByteArray(
        bytes = bytes,
        maxEdgePx = targetMax.coerceAtLeast(1),
        preferredConfig = Bitmap.Config.ARGB_8888,
    ) ?: return null
    return try {
        val w = bmp.width
        val h = bmp.height
        if (w <= 0 || h <= 0) return null
        val pixels = IntArray(w * h)
        bmp.getPixels(pixels, 0, w, 0, 0, w, h)
        val rgba = ByteArray(w * h * 4)
        for (i in pixels.indices) {
            val argb = pixels[i]
            val d = i * 4
            rgba[d] = ((argb ushr 16) and 0xFF).toByte()
            rgba[d + 1] = ((argb ushr 8) and 0xFF).toByte()
            rgba[d + 2] = (argb and 0xFF).toByte()
            rgba[d + 3] = ((argb ushr 24) and 0xFF).toByte()
        }
        normalizeBuildStudioRgbaToTopDown(
            rgba = rgba,
            width = w,
            height = h,
            isTopDown = true,
            targetMax = targetMax,
        )
    } finally {
        bmp.recycle()
    }
}

/**
 * Resolves offline Build Studio prim lights (`obj.light` and optional `obj.lightImage`) into
 * capped [FilamentLightSpec]s for Filament `POINT` and `SPOT` entity creation.
 */
internal fun resolveOfflineStudioLights(
    scene: SceneStore,
    objects: Iterable<SimObject>,
    selectedLocalIds: Set<Long>,
    cameraPos: Vec3,
    deviceTier: DeviceTier,
): List<FilamentLightSpec> {
    val maxLights = DeviceTierDefaults.forTier(deviceTier).maxFilamentLocalLights
    if (maxLights <= 0) return emptyList()
    val candidates = ArrayList<LightCandidate>()
    for (obj in objects) {
        if (obj.isAvatar || obj.pcode != PCode.PRIM) continue
        val light = obj.light ?: continue
        val (worldPos, worldRot) = scene.worldTransform(obj) ?: (obj.position to obj.rotation)
        val _ = candidates.add(
            LightCandidate(
                localId = obj.localId,
                position = worldPos,
                params = light,
                isMoving = false,
                isSelected = obj.localId in selectedLocalIds,
                rotation = worldRot,
                lightImage = obj.lightImage,
            ),
        )
    }
    if (candidates.isEmpty()) return emptyList()
    val nearby = selectNearbyLights(
        candidates = candidates,
        cameraPos = cameraPos,
        farClip = LIGHT_FAR_CLIP,
        deferred = true,
        localLightCount = maxLights,
    ).take(maxLights)
    return resolveFilamentLights(nearby)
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
    )

    val gizmoController: ViewportGizmoController = ViewportGizmoController(
        scene = scene,
        ownLocalIdProvider = { null },
        clockMs = clockMs,
        networkThrottleMs = ViewportGizmoController.DEFAULT_NETWORK_THROTTLE_MS,
    )

    val gizmoState: StateFlow<ProjectedGizmoState>
        get() = gizmoController.gizmoState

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
                onBuildTransformApply = { updates, isFinal, beforePositions ->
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
        gizmoController.updateFrame(
            pose = cameraState.toCameraPose(fovDegrees),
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
    }

    fun onStylusHover(action: Int, xPx: Float, yPx: Float): GizmoHandleId? = gizmoController.onStylusHover(action, xPx, yPx)

    fun onGizmoGrabDown(
        xPx: Float,
        yPx: Float,
        toolType: Int = MotionEvent.TOOL_TYPE_FINGER,
    ): Boolean = gizmoController.onGizmoGrabDown(xPx, yPx, toolType)

    fun onGizmoGrabMove(xPx: Float, yPx: Float) {
        gizmoController.onGizmoGrabMove(xPx, yPx)
        if (gizmoState.value.mode != GizmoMode.MEASURE) {
            onSceneMutated()
        }
    }

    fun onGizmoGrabUp(xPx: Float, yPx: Float) {
        gizmoController.onGizmoGrabUp(xPx, yPx)
        if (gizmoState.value.mode != GizmoMode.MEASURE) {
            onSceneMutated()
        }
    }

    fun onGizmoGrabCancel() {
        gizmoController.onGizmoGrabCancel()
        if (gizmoState.value.mode != GizmoMode.MEASURE) {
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

/**
 * Viewport-facing contract implemented by [OfflineBuildStudioRenderer] so
 * [app.linkpoint.viewer.ui.OfflineBuildStudioViewport] can be unit-tested in Robolectric
 * without loading native Filament libraries.
 */
interface BuildStudioViewportRenderer :
    RenderMemoryTrimmable,
    GpuCacheInvalidatable {
    val gizmoState: StateFlow<ProjectedGizmoState>

    fun attach(surfaceView: SurfaceView)

    fun setPaused(paused: Boolean)

    fun updateCamera(next: BuildStudioCameraState)

    fun setLightingPreset(preset: DressingRoomLightingPreset)

    fun markSceneGeometryDirty()

    fun markSceneTransformsDirty()

    fun configureGizmo(config: ViewportGizmoConfig)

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

    fun destroy()
}

/**
 * Standalone, strictly offline Filament 3D renderer for Build Studio prim and linkset staging.
 *
 * Modeled on [OfflineDressingRoomRenderer]:
 * - Initializes an isolated Filament [Engine] via [createFilamentEngineWithFallback] and
 *   [FilamentEngineConfigFactory.createEngine] using [FilamentEngineWorkload.BUILD_STUDIO]
 *   (20 MiB arena ceiling on constrained devices).
 * - Manages [SurfaceHolder] / [SwapChain] creation and teardown through
 *   [SwapChainLifecycleCoordinator] and [destroyFilamentRendererBounded] without main-thread ANRs.
 * - Renders a procedural studio floor grid at `z = 0`, three-point studio lighting, and all prims
 *   and linksets from its private offline [SceneStore] via [PrimVolume.build] and [Materials].
 * - Wires [SharedWorldPickingSupport] + [WorldPicker] and [ViewportGizmoController] directly to
 *   the private [SceneStore] with zero `ViewerSession` or network dependencies.
 */
class OfflineBuildStudioRenderer(
    private val context: Context,
    deviceTier: DeviceTier,
    private val memoryBudgetProfile: MemoryBudgetProfile,
    private val assetCacheManager: AssetCacheManager? = null,
    private val localAssetStore: StudioLocalAssetStore? = null,
    private val gridKey: String = GridCacheKey.DEFAULT,
    requestedFilamentApi: FilamentBackendApi = FilamentBackendApi.OPENGL_ES,
    filamentApiPreference: FilamentGraphicsApi = FilamentGraphicsApi.AUTO,
    private val gridCacheKeyResolver: (String) -> String = GridCacheKey::sanitize,
    val session: OfflineBuildStudioSession = OfflineBuildStudioSession(),
    private val projectBaseMaterialProvider: (UUID) -> GltfMaterial? = { null },
    private val projectMeshBytesProvider: (UUID) -> ByteArray? = { null },
    private val projectSculptBytesProvider: (UUID) -> ByteArray? = { null },
    assetResolver: BuildStudioAsyncAssetResolver? = null,
) : SurfaceHolder.Callback,
    Choreographer.FrameCallback,
    BuildStudioViewportRenderer {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val loadScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var deviceTier: DeviceTier = deviceTier

    @Volatile
    private var started = false

    @Volatile
    private var destroyed = false

    @Volatile
    internal var teardownAbandoned: Boolean = false

    @Volatile
    private var cameraState: BuildStudioCameraState = BuildStudioCameraState.reset()

    @Volatile
    private var lightingPreset: DressingRoomLightingPreset = DressingRoomLightingPreset.SOFT_STUDIO

    @Volatile
    private var lightingDirty: Boolean = true

    @Volatile
    private var sceneGeometryDirty: Boolean = true

    @Volatile
    private var sceneTransformsDirty: Boolean = false

    @Volatile
    private var stageAnchorDirty: Boolean = true

    private var stageAnchor: BuildStudioStageAnchor = resolveBuildStudioStageAnchor(
        scene = session.scene,
        cameraTarget = cameraState.target,
    )

    private var appliedCoreLitMaterialGeneration: Int = -1

    private val pendingTrim = PendingTrimSignal()
    private val pendingGpuCacheFlush = PendingGpuCacheFlushSignal()
    private val pendingGpuCacheFlushDrainScheduled = AtomicBoolean(false)
    private val pendingGpuCacheFlushDrainRunnable: Runnable = Runnable {
        pendingGpuCacheFlushDrainScheduled.set(false)
        if (!destroyed) {
            drainPendingGpuCacheFlush(fromStoppedHandler = true)
        }
    }
    private val pendingDeviceTier = PendingDeviceTierSignal()
    private val displayPowerMonitor = DevicePowerDisplayMonitor(context)
    private val vsyncController = AdaptiveVSyncController()
    private val surfaceFrameRateApplier = SharedSurfaceFrameRateApplier()
    private val performanceHintController = RenderPerformanceHintController.create(context)
    private var appliedDisplayTelemetry: DisplayPowerTelemetry? = null
    private var appliedRenderProfile: BuildStudioRenderProfile? = null
    private var vsyncDirty: Boolean = true
    private var profileDirty: Boolean = true
    private var currentVSyncDecision: VSyncDecision = vsyncController.resolve(
        mode = VSyncMode.ADAPTIVE,
        displayRefreshHz = AdaptiveVSyncController.DEFAULT_REFRESH_HZ,
        power = DevicePowerState(),
        deviceTier = deviceTier,
    )

    private val engineInitResult: FilamentEngineInitResult<Engine> = createFilamentEngineWithFallback(
        requestedApi = requestedFilamentApi,
        createEngine = { api ->
            FilamentEngineConfigFactory.createEngine(
                api = api,
                deviceTier = deviceTier,
                memoryBudgetProfile = memoryBudgetProfile,
                workload = FilamentEngineWorkload.BUILD_STUDIO,
                isSoftwareOpenGlEs = api == FilamentBackendApi.OPENGL_ES &&
                    !RenderBackendProbe.isPostProcessingSupportedOnOpenGlEs(context, allowEglProbe = false),
            )
        },
        onVulkanInitFailed = { t ->
            RenderBackendProbe.recordVulkanInitFailureAutoFallback(
                context = context,
                filamentApiPreference = filamentApiPreference,
                error = t,
            )
            Log.w(TAG, "Filament Vulkan init failed in OfflineBuildStudioRenderer; falling back to OpenGL ES", t)
        },
    )
    private val engine: Engine = engineInitResult.engine
    val activeFilamentApi: FilamentBackendApi = engineInitResult.activeApi
    val vulkanFallbackReason: RenderFallbackReason? = engineInitResult.fallbackReason

    private val postProcessingSupported: Boolean =
        activeFilamentApi != FilamentBackendApi.OPENGL_ES ||
            RenderBackendProbe.isPostProcessingSupportedOnOpenGlEs(context, allowEglProbe = false)

    private val litMaterialSupported: Boolean = postProcessingSupported

    private val initialPowerState: DevicePowerState = displayPowerMonitor.telemetry.value.powerState
    private val initialRenderProfile: BuildStudioRenderProfile = resolveBuildStudioRenderProfile(
        deviceTier = deviceTier,
        postProcessingSupported = postProcessingSupported,
        batterySaverEnabled = initialPowerState.effectiveBatterySaver,
        thermalTier = initialPowerState.thermalTier,
        gameMode = initialPowerState.gameMode,
    )

    private val framePacer: BuildStudioFramePacer = BuildStudioFramePacer(
        capTo30Fps = initialRenderProfile.capTo30Fps,
        scheduleFrame = { Choreographer.getInstance().postFrameCallback(this) },
        cancelFrame = { Choreographer.getInstance().removeFrameCallback(this) },
    )

    private val trimDispatcher = RenderThreadTrimDispatcher(
        pendingTrim = pendingTrim,
        mainHandler = mainHandler,
        isStarted = { framePacer.isFrameScheduled },
        isDestroyed = { destroyed },
        onDrainStopped = { drainPendingTrim(fromStoppedHandler = true) },
    )

    private val coreHandles = FilamentCoreHandles<Renderer, Scene, View, Camera>()
    private val renderer: Renderer? get() = coreHandles.renderer
    private val scene: Scene? get() = coreHandles.scene
    private val view: View? get() = coreHandles.view
    private val camera: Camera? get() = coreHandles.camera
    private var materials: Materials? = null
    private var colorGrading: ColorGrading? = null
    private val lightingRig = OfflineStudioLightingRig()
    private val shadowCatcherFloor = OfflineStudioShadowCatcherFloor(
        context = context,
        sizeMeters = OfflineStudioShadowCatcherFloor.BUILD_STUDIO_FLOOR_SIZE_METERS,
        initialFloorZ = stageAnchor.shadowFloorZ,
        initialCenterX = stageAnchor.floorOrigin.x,
        initialCenterY = stageAnchor.floorOrigin.y,
    )

    private val supportsSrgbTextureUpload: Boolean = runCatching {
        Texture.isTextureFormatSupported(engine, Texture.InternalFormat.SRGB8_A8)
    }.getOrDefault(false)
    private val allowGpuMipmapGeneration: Boolean =
        activeFilamentApi != FilamentBackendApi.OPENGL_ES ||
            RenderBackendProbe.isGpuMipmapGenerationSupportedOnOpenGlEs(context)
    private val stagingBufferPool = DressingRoomStagingBufferPool()
    private val uploadedTextures = DressingRoomTextureCache<Texture>(supportsSrgbTextureUpload)
    private val textureBudgetController = BuildStudioTextureBudgetController(uploadedTextures)
    private val textureLoadQueue = BuildStudioTextureLoadQueue()
    private val trimCoordinator = BuildStudioTrimCoordinator(textureBudgetController)
    private val assetResolver: BuildStudioAsyncAssetResolver = assetResolver ?: BuildStudioAsyncAssetResolver(
        projectBaseMaterialProvider = projectBaseMaterialProvider,
        projectMeshBytesProvider = projectMeshBytesProvider,
        projectSculptBytesProvider = projectSculptBytesProvider,
        assetCacheManager = assetCacheManager,
        effectiveGridKeyProvider = ::effectiveGridKey,
        deviceTierProvider = { this.deviceTier },
    )
    private var textureLoadJob: Job? = null
    private var assetResolutionJob: Job? = null
    private var extendedPbrMaterialsJob: Job? = null
    private var activeRequiredColorSpaces: Map<UUID, Set<TextureColorSpace>> = emptyMap()

    private val floorGrid = OfflineStudioFloorGrid(StudioFloorGridPalette.BUILD_STUDIO)

    private val uploadedPrimsByLocalId = LinkedHashMap<Long, UploadedStudioPrim<GpuFace>>()
    private val primLightEntitiesByLocalId = LinkedHashMap<Long, Int>()
    private val primLightEntities = ArrayList<Int>()

    @Volatile
    private var attachedSurface: SurfaceView? = null
    private var attachedHolder: SurfaceHolder? = null
    private var width: Int = 1
    private var height: Int = 1

    private val pendingSwapChainDrainRunnable: Runnable = Runnable {
        if (!destroyed) {
            val _ = swapChainCoordinator.drainPending()
        }
    }
    private val swapChainCoordinator: SwapChainLifecycleCoordinator<SwapChain> = SwapChainLifecycleCoordinator(
        flushAndWait = { timeoutNanos -> engine.flushAndWait(timeoutNanos) },
        destroySwapChain = { sc -> engine.destroySwapChain(sc) },
        scheduleDeferredDrain = { delayMs ->
            mainHandler.removeCallbacks(pendingSwapChainDrainRunnable)
            val _ = mainHandler.postDelayed(pendingSwapChainDrainRunnable, delayMs)
        },
        cancelDeferredDrain = {
            mainHandler.removeCallbacks(pendingSwapChainDrainRunnable)
        },
    )

    override val gizmoState: StateFlow<ProjectedGizmoState>
        get() = session.gizmoState

    init {
        val targetApi = activeFilamentApi.toMaterialTargetApi()
        coreHandles.createAll(engine)
        applyStudioCameraExposure(camera)
        materials = Materials(
            engine = engine,
            context = context,
            deferOptionalMaterials = true,
            targetApi = targetApi,
            deviceTier = deviceTier,
            loadProfile = MaterialLoadProfile.STUDIO,
        )
        view?.apply {
            this.scene = this@OfflineBuildStudioRenderer.scene
            this.camera = this@OfflineBuildStudioRenderer.camera
            isPostProcessingEnabled = postProcessingSupported
            isScreenSpaceRefractionEnabled = initialRenderProfile.screenSpaceRefractionEnabled
            if (postProcessingSupported) {
                colorGrading = ColorGrading.Builder()
                    .toneMapper(ToneMapper.ACES())
                    .build(engine)
                this.colorGrading = this@OfflineBuildStudioRenderer.colorGrading
            }
        }
        applyRenderProfileToView(initialRenderProfile)
        appliedRenderProfile = initialRenderProfile
        profileDirty = false
        applyStudioLighting(lightingPreset)
        buildFloorGrid()
        scheduleExtendedPbrMaterialAttachment()
    }

    private fun scheduleExtendedPbrMaterialAttachment() {
        if (destroyed) return
        val mats = materials ?: return
        val loaded = buildSet {
            if (mats.isPrimLitExtReady) {
                val _ = add(app.linkpoint.core.scene.RenderTierPolicy.MATERIAL_PRIM_LIT_EXT)
            }
            if (mats.isPrimLitExtMaskReady) {
                val _ = add(app.linkpoint.core.scene.RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_MASK)
            }
            if (mats.isPrimLitExtBlendReady) {
                val _ = add(app.linkpoint.core.scene.RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_BLEND)
            }
        }
        val missing = selectBuildStudioExtendedPbrMaterialNames(
            deviceTier = deviceTier,
            allowLit = litMaterialSupported,
            loadedMaterialNames = loaded,
        )
        if (missing.isEmpty()) return
        extendedPbrMaterialsJob?.cancel()
        val targetApi = activeFilamentApi.toMaterialTargetApi()
        extendedPbrMaterialsJob = loadScope.launch {
            for (name in missing) {
                val payload = MobileMaterialCompiler.prepareOptionalMaterialPayload(
                    context = context,
                    name = name,
                    targetApi = targetApi,
                )
                withContext(Dispatchers.Main) {
                    if (destroyed) return@withContext
                    val currentMats = materials ?: return@withContext
                    if (currentMats.attachOptionalMaterial(name, payload)) {
                        sceneGeometryDirty = true
                        framePacer.markDirty(started = started, destroyed = destroyed)
                    }
                }
            }
        }
    }

    override fun attach(surfaceView: SurfaceView) {
        if (destroyed) return
        if (attachedSurface === surfaceView) return
        SurfaceCallbackPolicy.attach(
            previousSurface = attachedSurface,
            newSurface = surfaceView,
            holderOf = { it.holder },
            removeCallback = { it.removeCallback(this) },
            addCallback = { it.addCallback(this) },
            onReplaceSurface = {
                surfaceFrameRateApplier.reset()
                val _ = swapChainCoordinator.onSurfaceDestroyed()
            },
            onAttachSurface = { nextSurfaceView ->
                attachedSurface = nextSurfaceView
                attachedHolder = nextSurfaceView.holder
                displayPowerMonitor.start(nextSurfaceView.display)
                vsyncDirty = true
                profileDirty = true
            },
        )
        val holder = surfaceView.holder
        val surface = holder.surface
        if (surface != null && surface.isValid) {
            width = surfaceView.width.coerceAtLeast(1)
            height = surfaceView.height.coerceAtLeast(1)
            recreateSwapChain(holder)
        }
        if (!started) {
            started = true
        }
        framePacer.markDirty(started = started, destroyed = destroyed)
    }

    override fun setPaused(paused: Boolean) {
        framePacer.setPaused(paused = paused, started = started, destroyed = destroyed)
        if (paused) {
            trimDispatcher.onStopped()
        }
    }

    override fun updateCamera(next: BuildStudioCameraState) {
        if (cameraState == next) return
        cameraState = next
        if (shouldMarkBuildStudioStageAnchorDirtyForCamera(stageAnchor, next.target)) {
            stageAnchorDirty = true
        }
        framePacer.markDirty(started = started, destroyed = destroyed)
    }

    override fun setLightingPreset(preset: DressingRoomLightingPreset) {
        if (lightingPreset == preset) return
        lightingPreset = preset
        lightingDirty = true
        framePacer.markDirty(started = started, destroyed = destroyed)
    }

    /** Marks prim geometry/materials/linkset membership dirty (triggers a prim scene rebuild on next frame). */
    override fun markSceneGeometryDirty() {
        sceneGeometryDirty = true
        assetResolver.clearMisses()
        framePacer.markDirty(started = started, destroyed = destroyed)
        scheduleAsyncAssetResolution()
        scheduleCachedTextureLoads()
    }

    /** Marks only prim transforms dirty (updates Filament transforms in-place without rebuilding geometry). */
    override fun markSceneTransformsDirty() {
        sceneTransformsDirty = true
        framePacer.markDirty(started = started, destroyed = destroyed)
    }

    override fun configureGizmo(config: ViewportGizmoConfig) {
        val previousSelected = session.selectedLocalIds
        session.configureGizmo(config)
        val nextSelected = session.selectedLocalIds
        if (nextSelected != previousSelected) {
            if (nextSelected.any { it !in uploadedPrimsByLocalId }) {
                sceneGeometryDirty = true
            }
            scheduleAsyncAssetResolution()
            scheduleCachedTextureLoads()
        }
        framePacer.markDirty(started = started, destroyed = destroyed)
    }

    override fun setGizmoCallbacks(callbacks: ViewportGizmoCallbacks?) {
        session.setGizmoCallbacks(
            ViewportGizmoCallbacks(
                onBuildTransformApply = { updates, isFinal, beforePositions ->
                    markSceneTransformsDirty()
                    callbacks?.onBuildTransformApply?.invoke(updates, isFinal, beforePositions)
                },
                onPoserSelectBone = { bone ->
                    callbacks?.onPoserSelectBone?.invoke(bone)
                },
                onPoserBoneDrag = { bone, rot, isFinal ->
                    callbacks?.onPoserBoneDrag?.invoke(bone, rot, isFinal)
                },
                onMeasurePinDrag = { pin, worldPoint, isFinal ->
                    callbacks?.onMeasurePinDrag?.invoke(pin, worldPoint, isFinal)
                },
                onHapticEvent = { haptic ->
                    callbacks?.onHapticEvent?.invoke(haptic)
                },
                onBuildTransformCancel = {
                    callbacks?.onBuildTransformCancel?.invoke()
                },
            ),
        )
    }

    fun onStylusHover(action: Int, xPx: Float, yPx: Float): GizmoHandleId? = session.onStylusHover(action, xPx, yPx)

    override fun onGizmoGrabDown(
        xPx: Float,
        yPx: Float,
        toolType: Int,
    ): Boolean = session.onGizmoGrabDown(xPx, yPx, toolType)

    override fun onGizmoGrabMove(xPx: Float, yPx: Float) {
        session.onGizmoGrabMove(xPx, yPx)
        if (gizmoState.value.mode != GizmoMode.MEASURE) {
            markSceneTransformsDirty()
        }
    }

    override fun onGizmoGrabUp(xPx: Float, yPx: Float) {
        session.onGizmoGrabUp(xPx, yPx)
        if (gizmoState.value.mode != GizmoMode.MEASURE) {
            markSceneTransformsDirty()
        }
    }

    override fun onGizmoGrabCancel() {
        session.onGizmoGrabCancel()
        if (gizmoState.value.mode != GizmoMode.MEASURE) {
            markSceneTransformsDirty()
        }
    }

    override fun pickAtPixels(xPx: Float, yPx: Float): PickHit? = session.pickAtPixels(
        xPx = xPx,
        yPx = yPx,
        viewportWidth = width,
        viewportHeight = height,
        cameraState = cameraState,
        fovYDegrees = BuildStudioCameraState.DEFAULT_FOV_DEGREES,
    )

    override fun trimMemory(tier: MemoryTrimTier) {
        trimDispatcher.requestTrim(tier)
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
        if (pendingGpuCacheFlush.isPending && !framePacer.isFrameScheduled) {
            scheduleStoppedGpuCacheFlushDrain()
        }
    }

    private fun scheduleStoppedGpuCacheFlushDrain() {
        if (!destroyed && pendingGpuCacheFlushDrainScheduled.compareAndSet(false, true)) {
            val _ = mainHandler.post(pendingGpuCacheFlushDrainRunnable)
        }
    }

    override fun applyDeviceTier(tier: DeviceTier) {
        if (destroyed) return
        pendingDeviceTier.request(tier)
        if (!framePacer.isFrameScheduled) {
            val _ = mainHandler.post {
                if (!destroyed) {
                    drainPendingDeviceTier()
                }
            }
        }
    }

    private fun drainPendingDeviceTier() {
        val nextTier = pendingDeviceTier.consume() ?: return
        if (nextTier == deviceTier) return
        val previousTier = deviceTier
        deviceTier = nextTier
        val previousCoreLitGeneration = materials?.coreLitMaterialGeneration
        materials?.updateDeviceTier(nextTier)
        val coreLitSwapped = materials?.let { mats ->
            previousCoreLitGeneration != null && mats.coreLitMaterialGeneration != previousCoreLitGeneration
        } == true
        vsyncController.resetLoadState()
        vsyncDirty = true
        profileDirty = true
        syncRenderProfile()
        syncVSyncAndDisplayInfo()
        val prioritizedTextureIds = collectActiveBuildStudioTextureIds(
            objects = prioritizedDrawnPrims(),
            overridesForObject = session.scene::overridesFor,
            baseMaterialLookup = ::lookupCachedBaseMaterial,
            legacyMaterialsForObject = session.scene::localLegacyMaterialsFor,
        )
        val evictedTextures = textureBudgetController.enforceTierCap(
            deviceTier = nextTier,
            flushAndWait = {
                flushFilamentEngineBounded(
                    timeoutNanos = SwapChainLifecycleCoordinator.DEFAULT_SURFACE_DESTROY_FLUSH_TIMEOUT_NS,
                    flushAndWait = { ns -> engine.flushAndWait(ns) },
                    onTimeout = { waitedNanos ->
                        Log.w(
                            TAG,
                            "Filament engine.flushAndWait($waitedNanos ns) timed out during build studio tier-cap eviction ($nextTier); deferring texture teardown",
                        )
                    },
                )
            },
            onBeforeDestroyTexture = { tex ->
                materials?.onBeforeDestroyTexture(tex, null)
            },
            destroyTexture = { tex ->
                engine.destroyTexture(tex)
            },
            prioritizedTextureIds = prioritizedTextureIds,
        )
        if (evictedTextures > 0 || coreLitSwapped) {
            reclaimUnusedRetiredMaterials()
        }
        val previousExtendedPbrEnabled = isBuildStudioExtendedPbrEnabled(previousTier, allowLit = litMaterialSupported)
        val nextExtendedPbrEnabled = isBuildStudioExtendedPbrEnabled(nextTier, allowLit = litMaterialSupported)
        if (!nextExtendedPbrEnabled) {
            extendedPbrMaterialsJob?.cancel()
            extendedPbrMaterialsJob = null
        } else {
            scheduleExtendedPbrMaterialAttachment()
        }
        val upgraded = maxOfflineGpuTexturesForTier(nextTier) > maxOfflineGpuTexturesForTier(previousTier) ||
            DressingRoomTextureBudget.forDeviceTier(nextTier).maxDecodedBytes >
            DressingRoomTextureBudget.forDeviceTier(previousTier).maxDecodedBytes
        if (upgraded) {
            textureBudgetController.clearUnresidentAttempts()
        }
        textureLoadQueue.retainAttempted(textureBudgetController.attemptedTextureIds)
        sceneGeometryDirty = true
        framePacer.markDirty(started = started, destroyed = destroyed)
        if ((upgraded || previousExtendedPbrEnabled != nextExtendedPbrEnabled) &&
            swapChainCoordinator.windowSwapChain != null &&
            !framePacer.isPaused
        ) {
            scheduleCachedTextureLoads()
        }
    }

    private fun drainPendingTrim(fromStoppedHandler: Boolean = false) {
        if (destroyed) return
        val tier = pendingTrim.consumeTier() ?: return
        if (tier.isAggressive) {
            destroy()
            return
        }
        val result = trimCoordinator.executeNormalTrim(
            cancelTextureLoad = {
                textureLoadQueue.clearPendingAndInFlight()
                textureLoadJob?.cancel()
                textureLoadJob = null
                assetResolutionJob?.cancel()
                assetResolutionJob = null
            },
            clearPrimScene = ::clearPrimScene,
            flushAndWait = {
                flushFilamentEngineBounded(
                    timeoutNanos = SwapChainLifecycleCoordinator.DEFAULT_SURFACE_DESTROY_FLUSH_TIMEOUT_NS,
                    flushAndWait = { ns -> engine.flushAndWait(ns) },
                    onTimeout = { waitedNanos ->
                        Log.w(
                            TAG,
                            "Filament engine.flushAndWait($waitedNanos ns) timed out during build studio memory trim ($tier); deferring GPU teardown",
                        )
                    },
                )
            },
            onBeforeDestroyTexture = { tex ->
                materials?.onBeforeDestroyTexture(tex, null)
            },
            destroyTexture = { tex ->
                engine.destroyTexture(tex)
            },
            trimMaterials = {
                materials?.trimCaches(aggressive = false)
            },
            reclaimRetiredMaterials = {
                reclaimUnusedRetiredMaterials()
            },
            clearStagingPool = {
                stagingBufferPool.clear()
            },
            clearSessionCaches = {
                session.clearCaches()
                assetResolver.clearAll()
            },
            releaseScratchBuffers = {
                Geometry.releaseScratchBuffers()
            },
            markSceneGeometryDirty = {
                sceneGeometryDirty = true
            },
            requestActiveFrameIfVisible = {
                val hasVisibleSurface = started && !framePacer.isPaused && swapChainCoordinator.windowSwapChain != null
                if ((!fromStoppedHandler && hasVisibleSurface) || framePacer.isPaused) {
                    framePacer.markDirty(started = started, destroyed = destroyed)
                }
            },
        )
        textureLoadQueue.retainAttempted(textureBudgetController.attemptedTextureIds)
        if (!result.completed) {
            val _ = trimDispatcher.scheduleRetry(tier)
        } else {
            trimDispatcher.resetRetries()
        }
    }

    private fun drainPendingGpuCacheFlush(fromStoppedHandler: Boolean = false) {
        if (destroyed) return
        val request = pendingGpuCacheFlush.consume() ?: return
        val result = trimCoordinator.executeGpuCacheFlush(
            flushTextures = request.flushTextures,
            flushGeometry = request.flushGeometry,
            cancelTextureLoad = {
                textureLoadQueue.clearPendingAndInFlight()
                textureLoadJob?.cancel()
                textureLoadJob = null
                assetResolutionJob?.cancel()
                assetResolutionJob = null
            },
            clearPrimScene = ::clearPrimScene,
            flushAndWait = {
                flushFilamentEngineBounded(
                    timeoutNanos = SwapChainLifecycleCoordinator.DEFAULT_SURFACE_DESTROY_FLUSH_TIMEOUT_NS,
                    flushAndWait = { ns -> engine.flushAndWait(ns) },
                    onTimeout = { waitedNanos ->
                        Log.w(
                            TAG,
                            "Filament engine.flushAndWait($waitedNanos ns) timed out during build studio GPU cache flush; deferring teardown",
                        )
                    },
                )
            },
            onBeforeDestroyTexture = { tex ->
                materials?.onBeforeDestroyTexture(tex, null)
            },
            destroyTexture = { tex ->
                engine.destroyTexture(tex)
            },
            trimMaterials = {
                materials?.trimCaches(aggressive = false)
            },
            reclaimRetiredMaterials = {
                reclaimUnusedRetiredMaterials()
            },
            clearStagingPool = {
                stagingBufferPool.clear()
            },
            clearSessionCaches = {
                session.clearCaches()
                assetResolver.clearAll()
            },
            releaseScratchBuffers = {
                Geometry.releaseScratchBuffers()
            },
            markSceneGeometryDirty = {
                sceneGeometryDirty = true
            },
            requestActiveFrameIfVisible = {
                val hasVisibleSurface = started && !framePacer.isPaused && swapChainCoordinator.windowSwapChain != null
                if ((!fromStoppedHandler && hasVisibleSurface) || framePacer.isPaused) {
                    framePacer.markDirty(started = started, destroyed = destroyed)
                }
            },
        )
        textureLoadQueue.retainAttempted(textureBudgetController.attemptedTextureIds)
        if (!result.completed) {
            pendingGpuCacheFlush.request(
                flushTextures = request.flushTextures,
                flushGeometry = request.flushGeometry,
                flushMedia = request.flushMedia,
            )
        }
    }

    private fun applyRenderProfileToView(profile: BuildStudioRenderProfile) {
        val activeView = view ?: return
        activeView.isScreenSpaceRefractionEnabled = profile.screenSpaceRefractionEnabled
        activeView.antiAliasing = if (profile.antiAliasingEnabled) {
            View.AntiAliasing.FXAA
        } else {
            View.AntiAliasing.NONE
        }
        applyFilamentViewBufferAndDithering(
            view = activeView,
            hdrColorBufferQuality = profile.hdrColorBufferQuality,
            dithering = profile.dithering,
        )
        val resProfile = profile.resolutionProfile
        activeView.dynamicResolutionOptions = View.DynamicResolutionOptions().apply {
            enabled = resProfile.enabled
            minScale = resProfile.minScale
            maxScale = resProfile.maxScale
            quality = if (resProfile.highQualityUpscaling) View.QualityLevel.MEDIUM else View.QualityLevel.LOW
        }
        applyStudioViewShadowAndSsao(
            view = activeView,
            shadowsEnabled = profile.shadowsEnabled,
            ssaoEnabled = profile.ssaoEnabled,
            ssaoResolution = profile.ssaoResolution,
            ssaoQuality = profile.ssaoQuality,
        )
        lightingRig.setKeyLightShadows(
            engine = engine,
            enabled = profile.shadowsEnabled,
            shadowMapSize = profile.shadowMapSize,
            shadowFarMeters = BUILD_STUDIO_SHADOW_FAR_METERS,
        )
        shadowCatcherFloor.setVisible(
            engine = engine,
            scene = scene,
            visible = profile.shadowsEnabled,
        )
        val _ = materials?.setAnisotropy(profile.anisotropyLevel)
        framePacer.updateCapTo30Fps(profile.capTo30Fps)
    }

    private fun syncRenderProfile() {
        val powerState = displayPowerMonitor.telemetry.value.powerState
        val nextProfile = resolveBuildStudioRenderProfile(
            deviceTier = deviceTier,
            postProcessingSupported = postProcessingSupported,
            batterySaverEnabled = powerState.effectiveBatterySaver,
            thermalTier = powerState.thermalTier,
            gameMode = powerState.gameMode,
        )
        val previousProfile = appliedRenderProfile
        if (!profileDirty && nextProfile == previousProfile) return
        profileDirty = false
        appliedRenderProfile = nextProfile
        applyRenderProfileToView(nextProfile)
        if (
            previousProfile != null &&
            previousProfile.screenSpaceRefractionEnabled != nextProfile.screenSpaceRefractionEnabled
        ) {
            markSceneGeometryDirty()
        }
    }

    private fun syncVSyncAndDisplayInfo() {
        val r = renderer ?: return
        val telemetry = displayPowerMonitor.telemetry.value
        val telemetryChanged = telemetry != appliedDisplayTelemetry
        if (telemetryChanged || profileDirty) {
            syncRenderProfile()
        }
        val forceSync = vsyncDirty
        if (!telemetryChanged && !forceSync) return
        if (telemetryChanged) {
            r.displayInfo = Renderer.DisplayInfo(
                telemetry.refreshRateHz,
                telemetry.presentationDeadlineNanos,
                telemetry.appVsyncOffsetNanos,
            )
            appliedDisplayTelemetry = telemetry
        }
        val activeProfile = appliedRenderProfile ?: initialRenderProfile
        val effectiveFrameRateCap = PlanetRendererConfig.resolveEffectiveFrameRateCap(
            userFrameRateCap = FrameRateCap.AUTO,
            capTo30Fps = activeProfile.capTo30Fps,
        )
        val decision = vsyncController.resolve(
            mode = VSyncMode.ADAPTIVE,
            displayRefreshHz = telemetry.refreshRateHz,
            power = telemetry.powerState,
            userFrameRateCap = effectiveFrameRateCap,
            deviceTier = deviceTier,
        )
        if (decision != currentVSyncDecision || forceSync) {
            currentVSyncDecision = decision
            r.frameRateOptions = Renderer.FrameRateOptions(
                decision.headRoomRatio,
                decision.scaleRate,
                decision.historySize,
                decision.vsyncInterval,
            )
            surfaceFrameRateApplier.apply(attachedHolder?.surface, decision)
            performanceHintController.updateTargetFps(decision.targetFps)
        }
        val powerState = telemetry.powerState
        val preferPowerEfficiency = SharedFramePacingCoordinator.resolvePreferPowerEfficiency(
            effectiveBatterySaver = powerState.effectiveBatterySaver,
            powerState = powerState,
        )
        performanceHintController.setPreferPowerEfficiency(preferPowerEfficiency)
        vsyncDirty = false
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        if (!SurfaceCallbackPolicy.shouldHandleCallback(destroyed, holder, attachedSurface?.holder)) return
        displayPowerMonitor.start(attachedSurface?.display)
        surfaceFrameRateApplier.reset()
        vsyncDirty = true
        profileDirty = true
        recreateSwapChain(holder)
        framePacer.markDirty(started = started, destroyed = destroyed)
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        if (!SurfaceCallbackPolicy.shouldHandleCallback(destroyed, holder, attachedSurface?.holder)) return
        this.width = width.coerceAtLeast(1)
        this.height = height.coerceAtLeast(1)
        view?.viewport = Viewport(0, 0, this.width, this.height)
        updateProjection()
        displayPowerMonitor.updateDisplay(attachedSurface?.display)
        vsyncDirty = true
        profileDirty = true
        framePacer.markDirty(started = started, destroyed = destroyed)
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        if (!SurfaceCallbackPolicy.shouldHandleCallback(destroyed, holder, attachedSurface?.holder)) return
        displayPowerMonitor.stop()
        surfaceFrameRateApplier.reset()
        val _ = swapChainCoordinator.onSurfaceDestroyed()
        trimDispatcher.onStopped()
        if (pendingGpuCacheFlush.isPending && !framePacer.isFrameScheduled) {
            scheduleStoppedGpuCacheFlushDrain()
        }
    }

    override fun doFrame(frameTimeNanos: Long) {
        if (destroyed) return
        if (swapChainCoordinator.hasPendingDestroy) {
            val _ = swapChainCoordinator.drainPending()
        }
        if (pendingTrim.isPending) {
            drainPendingTrim(fromStoppedHandler = false)
            if (destroyed) return
        }
        if (pendingGpuCacheFlush.isPending) {
            drainPendingGpuCacheFlush(fromStoppedHandler = false)
        }
        drainPendingDeviceTier()
        syncVSyncAndDisplayInfo()
        val sc = swapChainCoordinator.windowSwapChain
        val r = renderer
        val v = view
        if (sc != null && r != null && v != null && started && !framePacer.isPaused) {
            val _ = trimCoordinator.reloadEvictedTexturesIfNeeded(
                hasValidSwapChain = true,
                isLoadRunning = textureLoadJob?.isActive == true || textureLoadQueue.isBatchRunning,
                startTextureLoad = {
                    scheduleAsyncAssetResolution()
                    scheduleCachedTextureLoads()
                },
            )
        }
        val _ = framePacer.onDoFrame(
            frameTimeNanos = frameTimeNanos,
            started = started,
            destroyed = destroyed,
            hasSurface = sc != null && r != null && v != null,
            renderFrame = {
                val activeSc = sc ?: return@onDoFrame false
                val activeRenderer = r ?: return@onDoFrame false
                val activeView = v ?: return@onDoFrame false
                val workStartNs = System.nanoTime()

                val needsStageAnchorRefresh = stageAnchorDirty || sceneGeometryDirty || sceneTransformsDirty
                if (lightingDirty) {
                    lightingDirty = false
                    if (needsStageAnchorRefresh) {
                        stageAnchorDirty = false
                        syncStageAnchorInPlace(updateLightingRig = false)
                    }
                    applyStudioLighting(lightingPreset)
                }
                val currentCoreLitGeneration = materials?.coreLitMaterialGeneration
                if (
                    currentCoreLitGeneration != null &&
                    WorldRenderOptimization.shouldMarkOfflineSceneDirtyForCoreLitSwap(
                        appliedCoreLitGeneration = appliedCoreLitMaterialGeneration,
                        currentCoreLitGeneration = currentCoreLitGeneration,
                    )
                ) {
                    sceneGeometryDirty = true
                }
                if (sceneGeometryDirty) {
                    sceneGeometryDirty = false
                    sceneTransformsDirty = false
                    rebuildPrimScene()
                    stageAnchorDirty = true
                } else if (sceneTransformsDirty) {
                    sceneTransformsDirty = false
                    syncPrimTransformsInPlace()
                    stageAnchorDirty = true
                }
                if (stageAnchorDirty) {
                    stageAnchorDirty = false
                    syncStageAnchorInPlace(updateLightingRig = true)
                }

                updateCameraTransform()
                session.updateGizmoFrame(
                    cameraState = cameraState,
                    fovDegrees = BuildStudioCameraState.DEFAULT_FOV_DEGREES,
                    nearPlane = NEAR_PLANE_METERS,
                    farPlane = FAR_PLANE_METERS,
                    viewportWidth = width,
                    viewportHeight = height,
                    nowNanos = frameTimeNanos,
                    destroyed = destroyed,
                )

                if (activeRenderer.beginFrame(activeSc, frameTimeNanos)) {
                    activeRenderer.render(activeView)
                    activeRenderer.endFrame()
                    val workNanos = (System.nanoTime() - workStartNs).coerceAtLeast(1L)
                    performanceHintController.reportActualWorkDuration(
                        totalDurationNanos = workNanos,
                        cpuDurationNanos = workNanos,
                        gpuDurationNanos = 0L,
                        workPeriodStartTimestampNanos = workStartNs,
                        targetFps = currentVSyncDecision.targetFps,
                    )
                    true
                } else {
                    false
                }
            },
        )
    }

    private fun recreateSwapChain(holder: SurfaceHolder) {
        val surface = holder.surface ?: return
        if (!surface.isValid) return
        val _ = swapChainCoordinator.onSurfaceCreated {
            createSwapChainGuarded(
                isDestroyed = destroyed,
                isSurfaceValid = surface.isValid,
                create = { engine.createSwapChain(surface) },
                onFailure = { t ->
                    Log.w(TAG, "Failed to create Filament SwapChain in OfflineBuildStudioRenderer", t)
                },
            )
        }
        view?.viewport = Viewport(0, 0, width.coerceAtLeast(1), height.coerceAtLeast(1))
        updateProjection()
    }

    private fun updateProjection() {
        val aspect = width.toDouble() / height.coerceAtLeast(1).toDouble()
        camera?.setProjection(
            BuildStudioCameraState.DEFAULT_FOV_DEGREES.toDouble(),
            aspect,
            NEAR_PLANE_METERS.toDouble(),
            FAR_PLANE_METERS.toDouble(),
            Camera.Fov.VERTICAL,
        )
    }

    private fun updateCameraTransform() {
        applyStudioCameraLookAt(
            camera = camera,
            eye = cameraState.eyePosition(),
            target = cameraState.targetPosition(),
        )
    }

    private fun applyStudioLighting(preset: DressingRoomLightingPreset) {
        val activeProfile = appliedRenderProfile ?: initialRenderProfile
        lightingRig.apply(
            engine = engine,
            scene = scene,
            materials = materials,
            preset = preset,
            castKeyShadows = activeProfile.shadowsEnabled,
            shadowMapSize = activeProfile.shadowMapSize,
            shadowFarMeters = BUILD_STUDIO_SHADOW_FAR_METERS,
            pointLightCenterX = stageAnchor.lightCenter.x,
            pointLightCenterY = stageAnchor.lightCenter.y,
            pointLightCenterZ = stageAnchor.lightCenter.z,
        )
    }

    private fun syncStageAnchorInPlace(updateLightingRig: Boolean) {
        val nextAnchor = resolveBuildStudioStageAnchor(
            scene = session.scene,
            cameraTarget = cameraState.target,
        )
        val previousAnchor = stageAnchor
        stageAnchor = nextAnchor
        val _ = applyBuildStudioStageAnchorUpdate(
            currentAnchor = previousAnchor,
            nextAnchor = nextAnchor,
            updateGridTransform = ::syncFloorGridTransformInPlace,
            updateShadowFloor = { centerX, centerY, floorZ ->
                shadowCatcherFloor.setFloorCenter(
                    engine = engine,
                    nextCenterX = centerX,
                    nextCenterY = centerY,
                    nextFloorZ = floorZ,
                )
            },
            updatePointLightCenter = { lightCenter ->
                if (updateLightingRig) {
                    lightingRig.setPointLightCenter(
                        engine = engine,
                        preset = lightingPreset,
                        centerX = lightCenter.x,
                        centerY = lightCenter.y,
                        centerZ = lightCenter.z,
                    )
                }
            },
        )
    }

    private fun syncFloorGridTransformInPlace(transform: FloatArray) = floorGrid.setTransform(engine, transform)

    private fun buildFloorGrid() = floorGrid.build(
        engine,
        scene,
        materials,
        currentLighting(),
        composeTrsMatrix(stageAnchor.floorOrigin, Quat.IDENTITY, 1f),
        postProcessingSupported,
    )

    private fun clearFloorGrid() = floorGrid.clear(engine, scene)

    private fun clearPrimScene() {
        val sc = scene
        val em = EntityManager.get()
        for (uploaded in uploadedPrimsByLocalId.values) {
            for (face in uploaded.faces) {
                sc?.remove(face.entity)
                engine.destroyEntity(face.entity)
                em.destroy(face.entity)
                face.gpuFace.destroy(engine)
            }
        }
        uploadedPrimsByLocalId.clear()
        val lm = engine.lightManager
        for (lightEntity in primLightEntities) {
            sc?.remove(lightEntity)
            lm.destroy(lightEntity)
            engine.destroyEntity(lightEntity)
            em.destroy(lightEntity)
        }
        primLightEntities.clear()
        primLightEntitiesByLocalId.clear()
    }

    private fun currentLighting(): Lighting = Lighting(
        lightDir = floatArrayOf(
            -lightingPreset.keyDirection[0],
            -lightingPreset.keyDirection[1],
            -lightingPreset.keyDirection[2],
        ),
        lightColor = lightingPreset.keyColor,
        ambient = lightingPreset.ambientSh,
    )

    private fun effectiveGridKey(): String = OfflineDressingRoomAssetLoader.resolveGridCacheKey(
        snapshotGridKey = "",
        fallbackGridKey = gridKey,
        gridCacheKeyResolver = gridCacheKeyResolver,
    )

    private fun lookupCachedBaseMaterial(materialId: UUID): GltfMaterial? = assetResolver.peekBaseMaterial(materialId)

    private fun prioritizedDrawnPrims(): List<SimObject> = selectBuildStudioPrimsForUpload(
        scene = session.scene,
        selectedLocalIds = session.selectedLocalIds,
        cameraTarget = cameraState.target,
        deviceTier = deviceTier,
    )

    private fun scheduleAsyncAssetResolution() {
        if (destroyed) return
        val job = assetResolver.scheduleResolution(
            scope = loadScope,
            objects = prioritizedDrawnPrims(),
            onResolved = { summary ->
                if (destroyed) return@scheduleResolution
                if (summary.sculptsResolved > 0) {
                    session.pickingSupport.clearSculptFaceCache()
                }
                sceneGeometryDirty = true
                framePacer.markDirty(started = started, destroyed = destroyed)
                if (summary.materialsResolved > 0) {
                    scheduleCachedTextureLoads()
                }
            },
        )
        assetResolutionJob = replaceBuildStudioAssetResolutionJob(
            previousJob = assetResolutionJob,
            nextJob = job,
        )
    }

    private fun resolveOfflinePbr(obj: SimObject, faceIdx: Int): ResolvedPbr? {
        val baseId = obj.materialIds.getOrNull(faceIdx)?.takeUnless { it == FaceAppearance.NULL_ID }
        val override = session.scene.overridesFor(obj.localId)?.get(faceIdx)
        if (baseId == null && override == null) return null
        val baseMat = baseId?.let(::lookupCachedBaseMaterial)
        return ResolvedPbr.resolve(baseMat, override)
    }

    private fun destroyUploadedPrim(localId: Long, sc: Scene?) {
        val existing = uploadedPrimsByLocalId.remove(localId) ?: return
        val em = EntityManager.get()
        for (face in existing.faces) {
            sc?.remove(face.entity)
            engine.destroyEntity(face.entity)
            em.destroy(face.entity)
            face.gpuFace.destroy(engine)
        }
    }

    private fun uploadStudioPrim(
        sc: Scene,
        mats: Materials,
        lighting: Lighting,
        obj: SimObject,
        worldPos: Vec3,
        worldRot: Quat,
    ) {
        val transform = composeOfflineStudioPrimTransform(worldPos, worldRot, obj.scale)
        val unprojectedFaces = buildOfflineStudioUnprojectedPrimFaces(
            obj = obj,
            worldRot = worldRot,
            peekMesh = assetResolver::peekMesh,
            peekSculpt = assetResolver::peekSculpt,
        )
        if (unprojectedFaces.isEmpty()) return

        val mirrorMask = Geometry.mirrorMask(obj.scale.x, obj.scale.y, obj.scale.z)
        val planarKey = PlanarUvProjector.cacheKey(obj.textures, obj.scale)
        val faces = PlanarUvProjector.applyIfNeeded(unprojectedFaces, obj.scale, obj.textures)
        val uploadedFaces = ArrayList<UploadedStudioPrimFace<GpuFace>>(faces.size)
        val legacyMaterials = session.scene.localLegacyMaterialsFor(obj.localId)
        faces.forEachIndexed { idx, meshFace ->
            val faceIdx = if (meshFace.faceIndex >= 0) meshFace.faceIndex else idx
            val faceApp = obj.textures?.face(faceIdx) ?: DEFAULT_FACE_APPEARANCE
            val pbr = resolveOfflinePbr(obj, faceIdx)
            val legacyMat = legacyMaterials?.get(faceIdx)
            val allowExtendedPbr = isBuildStudioExtendedPbrEnabled(
                deviceTier = deviceTier,
                allowLit = litMaterialSupported,
            )
            val resolvedMaterial = resolveBuildStudioFaceMaterial(
                faceApp = faceApp,
                pbr = pbr,
                legacyMaterial = legacyMat,
                allowExtendedPbr = allowExtendedPbr,
            )
            val baseTexId = resolvedMaterial.baseTextureId
            val meta = baseTexId?.let { textureBudgetController.metadataFor(it) }
            val decision = resolveBuildStudioFaceDecision(
                faceApp = faceApp,
                textureHasAlpha = meta?.hasAlpha == true,
                textureFullyTransparent = meta?.isFullyTransparent == true,
                allowLit = litMaterialSupported,
                pbrAlphaMode = pbr?.alphaMode,
                pbrAlphaCutoff = pbr?.alphaCutoff ?: BUILD_STUDIO_ALPHA_MASK_CUTOFF,
                pbrBaseColorAlpha = pbr?.baseColor?.getOrElse(3) { 1f } ?: 1f,
                transmissionFactor = pbr?.transmissionFactor ?: 0f,
                allowLitRefraction = (appliedRenderProfile ?: initialRenderProfile).screenSpaceRefractionEnabled &&
                    mats.primLitRefract != null,
                isUnlit = pbr?.unlit == true,
                legacyAlphaMode = resolvedMaterial.legacyAlphaMode,
                legacyAlphaCutoff = resolvedMaterial.legacyAlphaCutoff,
            )
            if (decision.isHidden) return@forEachIndexed

            val gpuFace = Geometry.upload(engine, meshFace)
            val baseTex = baseTexId?.let { textureBudgetController.colorTexture(it) }
            val normalTex = resolvedMaterial.normalTextureId?.let { textureBudgetController.linearTexture(it) }
            val mrTex = resolvedMaterial.mrOrSpecTextureId?.let { textureBudgetController.linearTexture(it) }
            val emissiveTex = resolvedMaterial.emissiveTextureId?.let { textureBudgetController.colorTexture(it) }
            val occlusionTex = resolvedMaterial.occlusionTextureId?.let { textureBudgetController.linearTexture(it) }
            val khr = resolvedMaterial.baseKhr
            val normalKhr = normalTex?.let { resolvedMaterial.normalKhr }
            val mrKhr = mrTex?.let { resolvedMaterial.mrKhr }
            val emissiveKhr = emissiveTex?.let { resolvedMaterial.emissiveKhr }
            val occlusionKhr = occlusionTex?.let { resolvedMaterial.occlusionKhr }
            val legacyNormalUv = normalTex != null && resolvedMaterial.legacyNormalUv
            val baseNeedsSrgbDecode = baseTex != null && textureBudgetController.colorRequiresShaderSrgbDecode
            val emissiveNeedsSrgbDecode = emissiveTex != null && textureBudgetController.colorRequiresShaderSrgbDecode
            val extendedPbrBinding = resolveBuildStudioExtendedPbrBinding(
                plan = resolvedMaterial.extendedPbr,
                shader = decision.shader,
                deviceTier = deviceTier,
                allowLit = litMaterialSupported,
                colorRequiresShaderSrgbDecode = textureBudgetController.colorRequiresShaderSrgbDecode,
                colorTexture = textureBudgetController::colorTexture,
                linearTexture = textureBudgetController::linearTexture,
            )
            val mi = buildMaterialInstance(
                mats = mats,
                faceApp = faceApp,
                decision = decision,
                baseTex = baseTex,
                baseNeedsSrgbDecode = baseNeedsSrgbDecode,
                lighting = lighting,
                pbr = pbr,
                effectivePbr = resolvedMaterial.effectivePbr,
                khr = khr,
                normalTex = normalTex,
                normalKhr = normalKhr,
                mrTex = mrTex,
                mrKhr = mrKhr,
                emissiveTex = emissiveTex,
                emissiveKhr = emissiveKhr,
                emissiveMask = resolvedMaterial.emissiveMask,
                legacyNormalUv = legacyNormalUv,
                emissiveNeedsSrgbDecode = emissiveNeedsSrgbDecode,
                occlusionTex = occlusionTex,
                occlusionKhr = occlusionKhr,
                extendedPbr = extendedPbrBinding,
            )
            val shadowFlags = resolveStudioFaceShadowFlags(decision.shader)
            val entity = createRenderableEntity(
                sc = sc,
                gpuFace = gpuFace,
                mi = mi,
                transform = transform,
                bounds = gpuFace.bounds,
                castShadows = shadowFlags.castShadows,
                receiveShadows = shadowFlags.receiveShadows,
            )
            val unprojectedFace = unprojectedFaces[idx]
            val retainedUnprojected = if (
                planarKey != null &&
                PlanarUvProjector.isPlanar(obj.textures?.face(unprojectedFace.faceIndex))
            ) {
                unprojectedFace
            } else {
                null
            }
            val _ = uploadedFaces.add(
                UploadedStudioPrimFace(
                    entity = entity,
                    gpuFace = gpuFace,
                    faceIndex = unprojectedFace.faceIndex,
                    unprojectedFace = retainedUnprojected,
                ),
            )
        }
        if (uploadedFaces.isNotEmpty()) {
            uploadedPrimsByLocalId[obj.localId] = UploadedStudioPrim(
                localId = obj.localId,
                mirrorMask = mirrorMask,
                planarUvCacheKey = planarKey,
                faces = uploadedFaces,
            )
        }
    }

    private fun rebuildPrimScene() {
        val sc = scene ?: return
        val mats = materials ?: return
        appliedCoreLitMaterialGeneration = mats.coreLitMaterialGeneration
        clearPrimScene()

        val lighting = currentLighting()
        val objects = prioritizedDrawnPrims()
        for (obj in objects) {
            val (worldPos, worldRot) = session.scene.worldTransform(obj) ?: (obj.position to obj.rotation)
            uploadStudioPrim(
                sc = sc,
                mats = mats,
                lighting = lighting,
                obj = obj,
                worldPos = worldPos,
                worldRot = worldRot,
            )
        }
        rebuildPrimLights(sc, objects)
        reclaimUnusedRetiredMaterials()
    }

    private fun rebuildPrimLights(sc: Scene, objects: List<SimObject>) {
        val specs = resolveOfflineStudioLights(
            scene = session.scene,
            objects = objects,
            selectedLocalIds = session.selectedLocalIds,
            cameraPos = cameraState.eyePosition(),
            deviceTier = deviceTier,
        )
        if (specs.isEmpty()) return
        val em = EntityManager.get()
        for (spec in specs) {
            val entity = em.create()
            val builder = if (spec.isSpot) {
                LightManager.Builder(LightManager.Type.SPOT)
            } else {
                LightManager.Builder(LightManager.Type.POINT)
            }
            builder.position(spec.position.x, spec.position.y, spec.position.z)
                .color(spec.colorR, spec.colorG, spec.colorB)
                .intensityCandela(spec.intensityCandela)
                .falloff(spec.falloff)
                .castShadows(false)
            if (spec.isSpot) {
                val dir = spec.direction ?: Vec3(0f, 0f, -1f)
                builder.direction(dir.x, dir.y, dir.z)
                    .spotLightCone(spec.spotInner, spec.spotOuter)
            }
            builder.build(engine, entity)
            sc.addEntity(entity)
            primLightEntitiesByLocalId[spec.localId] = entity
            val _ = primLightEntities.add(entity)
        }
    }

    private fun reclaimUnusedRetiredMaterials() {
        val mats = materials ?: return
        val rm = engine.renderableManager
        var primEntityCount = 0
        for (uploaded in uploadedPrimsByLocalId.values) {
            primEntityCount += uploaded.faces.size
        }
        val activePrimEntities = ArrayList<Int>(primEntityCount)
        for (uploaded in uploadedPrimsByLocalId.values) {
            for (face in uploaded.faces) {
                val _ = activePrimEntities.add(face.entity)
            }
        }
        val activeNativeObjects = HashSet<Long>((activePrimEntities.size + floorGrid.entities.size) * 2)
        collectActiveRenderableMaterialHandles(
            entities = activePrimEntities,
            out = activeNativeObjects,
            instanceOf = rm::getInstance,
            primitiveCountOf = rm::getPrimitiveCount,
            materialHandleAt = { ri, idx -> safeMaterialNativeObject(rm.getMaterialInstanceAt(ri, idx)) },
        )
        collectActiveRenderableMaterialHandles(
            entities = floorGrid.entities,
            out = activeNativeObjects,
            instanceOf = rm::getInstance,
            primitiveCountOf = rm::getPrimitiveCount,
            materialHandleAt = { ri, idx -> safeMaterialNativeObject(rm.getMaterialInstanceAt(ri, idx)) },
        )
        val _ = mats.reclaimUnusedRetired(activeNativeObjects)
    }

    private fun syncPrimTransformsInPlace() {
        val tm = engine.transformManager
        val lm = engine.lightManager
        val sc = scene
        val mats = materials
        val lighting = if (sc != null && mats != null) currentLighting() else null
        val _ = syncUploadedStudioPrimsInPlace(
            uploadedPrimsByLocalId = uploadedPrimsByLocalId,
            getObject = session.scene::get,
            worldTransformOf = { obj -> session.scene.worldTransform(obj) ?: (obj.position to obj.rotation) },
            setEntityTransform = { entity, transform ->
                val ti = tm.getInstance(entity)
                if (ti != 0) {
                    tm.setTransform(ti, transform)
                }
            },
            updateFaceVertices = { gpuFace, projectedFace ->
                Geometry.updateVertices(engine, gpuFace, projectedFace) != null
            },
            rebuildSinglePrim = { localId, obj, worldPos, worldRot ->
                if (sc != null && mats != null && lighting != null) {
                    destroyUploadedPrim(localId, sc)
                    uploadStudioPrim(
                        sc = sc,
                        mats = mats,
                        lighting = lighting,
                        obj = obj,
                        worldPos = worldPos,
                        worldRot = worldRot,
                    )
                } else {
                    sceneGeometryDirty = true
                }
            },
        )
        for ((localId, lightEntity) in primLightEntitiesByLocalId) {
            val obj = session.scene.get(localId) ?: continue
            val (worldPos, worldRot) = session.scene.worldTransform(obj) ?: (obj.position to obj.rotation)
            val li = lm.getInstance(lightEntity)
            if (li != 0) {
                lm.setPosition(li, worldPos.x, worldPos.y, worldPos.z)
                if (obj.lightImage?.isSpotlight == true) {
                    val dir = worldRot.rotate(Vec3(0f, 0f, -1f)).normalized()
                    lm.setDirection(li, dir.x, dir.y, dir.z)
                }
            }
        }
    }

    private fun buildMaterialInstance(
        mats: Materials,
        faceApp: FaceAppearance,
        decision: BuildStudioFaceDecision,
        baseTex: Texture?,
        baseNeedsSrgbDecode: Boolean,
        lighting: Lighting,
        pbr: ResolvedPbr? = null,
        effectivePbr: ResolvedPbr = pbr ?: LitMaterial.LEGACY_PRIM_PBR,
        khr: TextureTransform? = null,
        normalTex: Texture? = null,
        normalKhr: TextureTransform? = null,
        mrTex: Texture? = null,
        mrKhr: TextureTransform? = null,
        emissiveTex: Texture? = null,
        emissiveKhr: TextureTransform? = null,
        emissiveMask: Boolean = false,
        legacyNormalUv: Boolean = false,
        emissiveNeedsSrgbDecode: Boolean = false,
        occlusionTex: Texture? = null,
        occlusionKhr: TextureTransform? = null,
        extendedPbr: BuildStudioExtendedPbrBinding<Texture> = BuildStudioExtendedPbrBinding(),
    ): MaterialInstance = when (decision.shader) {
        WorldRenderOptimization.FilamentFaceShader.MASKED_LIT ->
            mats.faceLitMasked(
                app = faceApp,
                texture = baseTex,
                pbr = effectivePbr,
                khr = khr,
                normalTexture = normalTex,
                normalKhr = normalKhr,
                mrTexture = mrTex,
                mrKhr = mrKhr,
                emissiveTexture = emissiveTex,
                emissiveKhr = emissiveKhr,
                cutoff = decision.resolvedAlpha.alphaCutoff,
                emissiveMask = emissiveMask,
                legacyNormalUv = legacyNormalUv,
                baseTextureRequiresShaderSrgbDecode = baseNeedsSrgbDecode,
                emissiveTextureRequiresShaderSrgbDecode = emissiveNeedsSrgbDecode,
                occlusionTexture = occlusionTex,
                occlusionKhr = occlusionKhr,
                clearcoatTexture = extendedPbr.clearcoatTexture,
                clearcoatKhr = extendedPbr.clearcoatKhr,
                clearcoatChannelMask = extendedPbr.clearcoatChannelMask,
                clearcoatNormalTexture = extendedPbr.clearcoatNormalTexture,
                clearcoatNormalKhr = extendedPbr.clearcoatNormalKhr,
                sheenTexture = extendedPbr.sheenTexture,
                sheenKhr = extendedPbr.sheenKhr,
                sheenChannelMask = extendedPbr.sheenChannelMask,
                sheenTextureRequiresShaderSrgbDecode = extendedPbr.sheenTextureRequiresShaderSrgbDecode,
                anisotropyTexture = extendedPbr.anisotropyTexture,
                anisotropyKhr = extendedPbr.anisotropyKhr,
            )

        WorldRenderOptimization.FilamentFaceShader.BLEND_LIT ->
            mats.faceLitBlend(
                app = faceApp,
                texture = baseTex,
                pbr = effectivePbr,
                khr = khr,
                normalTexture = normalTex,
                normalKhr = normalKhr,
                mrTexture = mrTex,
                mrKhr = mrKhr,
                emissiveTexture = emissiveTex,
                emissiveKhr = emissiveKhr,
                emissiveMask = emissiveMask,
                legacyNormalUv = legacyNormalUv,
                baseTextureRequiresShaderSrgbDecode = baseNeedsSrgbDecode,
                emissiveTextureRequiresShaderSrgbDecode = emissiveNeedsSrgbDecode,
                occlusionTexture = occlusionTex,
                occlusionKhr = occlusionKhr,
                clearcoatTexture = extendedPbr.clearcoatTexture,
                clearcoatKhr = extendedPbr.clearcoatKhr,
                clearcoatChannelMask = extendedPbr.clearcoatChannelMask,
                clearcoatNormalTexture = extendedPbr.clearcoatNormalTexture,
                clearcoatNormalKhr = extendedPbr.clearcoatNormalKhr,
                sheenTexture = extendedPbr.sheenTexture,
                sheenKhr = extendedPbr.sheenKhr,
                sheenChannelMask = extendedPbr.sheenChannelMask,
                sheenTextureRequiresShaderSrgbDecode = extendedPbr.sheenTextureRequiresShaderSrgbDecode,
                anisotropyTexture = extendedPbr.anisotropyTexture,
                anisotropyKhr = extendedPbr.anisotropyKhr,
            )

        WorldRenderOptimization.FilamentFaceShader.REFRACTIVE_LIT ->
            mats.faceLitRefract(
                app = faceApp,
                texture = baseTex,
                pbr = effectivePbr,
                khr = khr,
                normalTexture = normalTex,
                normalKhr = normalKhr,
                mrTexture = mrTex,
                mrKhr = mrKhr,
                emissiveTexture = emissiveTex,
                emissiveKhr = emissiveKhr,
                emissiveMask = emissiveMask,
                legacyNormalUv = legacyNormalUv,
                baseTextureRequiresShaderSrgbDecode = baseNeedsSrgbDecode,
                emissiveTextureRequiresShaderSrgbDecode = emissiveNeedsSrgbDecode,
                occlusionTexture = occlusionTex,
                occlusionKhr = occlusionKhr,
            )

        WorldRenderOptimization.FilamentFaceShader.OPAQUE_LIT ->
            mats.faceLit(
                app = faceApp,
                texture = baseTex,
                pbr = effectivePbr,
                khr = khr,
                normalTexture = normalTex,
                normalKhr = normalKhr,
                mrTexture = mrTex,
                mrKhr = mrKhr,
                emissiveTexture = emissiveTex,
                emissiveKhr = emissiveKhr,
                emissiveMask = emissiveMask,
                legacyNormalUv = legacyNormalUv,
                baseTextureRequiresShaderSrgbDecode = baseNeedsSrgbDecode,
                emissiveTextureRequiresShaderSrgbDecode = emissiveNeedsSrgbDecode,
                occlusionTexture = occlusionTex,
                occlusionKhr = occlusionKhr,
                clearcoatTexture = extendedPbr.clearcoatTexture,
                clearcoatKhr = extendedPbr.clearcoatKhr,
                clearcoatChannelMask = extendedPbr.clearcoatChannelMask,
                clearcoatNormalTexture = extendedPbr.clearcoatNormalTexture,
                clearcoatNormalKhr = extendedPbr.clearcoatNormalKhr,
                sheenTexture = extendedPbr.sheenTexture,
                sheenKhr = extendedPbr.sheenKhr,
                sheenChannelMask = extendedPbr.sheenChannelMask,
                sheenTextureRequiresShaderSrgbDecode = extendedPbr.sheenTextureRequiresShaderSrgbDecode,
                anisotropyTexture = extendedPbr.anisotropyTexture,
                anisotropyKhr = extendedPbr.anisotropyKhr,
            )

        WorldRenderOptimization.FilamentFaceShader.UNLIT_MASK,
        WorldRenderOptimization.FilamentFaceShader.UNLIT_BLEND,
        WorldRenderOptimization.FilamentFaceShader.UNLIT_OPAQUE,
        WorldRenderOptimization.FilamentFaceShader.HIDDEN,
        -> resolveBuildStudioUnlitFaceArgs(
            faceApp = faceApp,
            decision = decision,
            baseTex = baseTex,
            baseNeedsSrgbDecode = baseNeedsSrgbDecode,
            lighting = lighting,
            outputLinear = postProcessingSupported,
            pbr = pbr,
            khr = khr,
            emissiveTex = emissiveTex,
            emissiveKhr = emissiveKhr,
            emissiveNeedsSrgbDecode = emissiveNeedsSrgbDecode,
        ).let { args ->
            mats.face(
                app = args.app,
                texture = args.texture,
                blend = args.blend,
                light = args.light,
                doubleSided = args.doubleSided,
                outputLinear = args.outputLinear,
                pbr = args.pbr,
                khr = args.khr,
                masked = args.masked,
                cutoff = args.cutoff,
                baseTextureRequiresShaderSrgbDecode = args.baseTextureRequiresShaderSrgbDecode,
                emissiveTexture = args.emissiveTexture,
                emissiveKhr = args.emissiveKhr,
                emissiveTextureRequiresShaderSrgbDecode = args.emissiveTextureRequiresShaderSrgbDecode,
            )
        }
    }

    private fun createRenderableEntity(
        sc: Scene,
        gpuFace: GpuFace,
        mi: MaterialInstance,
        transform: FloatArray,
        bounds: Box,
        castShadows: Boolean = false,
        receiveShadows: Boolean = false,
    ): Int {
        val entity = EntityManager.get().create()
        RenderableManager.Builder(1)
            .boundingBox(bounds)
            .geometry(
                0,
                RenderableManager.PrimitiveType.TRIANGLES,
                gpuFace.vb,
                gpuFace.ib,
                gpuFace.indexOffset,
                gpuFace.indexCount,
            )
            .material(0, mi)
            .culling(false)
            .castShadows(castShadows)
            .receiveShadows(receiveShadows)
            .build(engine, entity)
        val tm = engine.transformManager
        val ti = tm.getInstance(entity)
        if (ti != 0) {
            tm.setTransform(ti, transform)
        }
        sc.addEntity(entity)
        return entity
    }

    private fun scheduleCachedTextureLoads() {
        if ((assetCacheManager == null && localAssetStore == null) || destroyed) return
        val allowLitRefraction = (appliedRenderProfile ?: initialRenderProfile).screenSpaceRefractionEnabled &&
            materials?.primLitRefract != null
        val requiredColorSpaces = collectActiveBuildStudioTextureColorSpaces(
            objects = prioritizedDrawnPrims(),
            overridesForObject = session.scene::overridesFor,
            baseMaterialLookup = ::lookupCachedBaseMaterial,
            legacyMaterialsForObject = session.scene::localLegacyMaterialsFor,
            deviceTier = deviceTier,
            allowLit = litMaterialSupported,
            allowLitRefraction = allowLitRefraction,
        )
        activeRequiredColorSpaces = requiredColorSpaces
        val activeTextureIds = LinkedHashSet(requiredColorSpaces.keys)
        val evictedUnreferenced = textureBudgetController.evictUnreferenced(
            activeTextureIds = activeTextureIds,
            flushAndWait = {
                flushFilamentEngineBounded(
                    timeoutNanos = SwapChainLifecycleCoordinator.DEFAULT_SURFACE_DESTROY_FLUSH_TIMEOUT_NS,
                    flushAndWait = { ns -> engine.flushAndWait(ns) },
                    onTimeout = { waitedNanos ->
                        Log.w(
                            TAG,
                            "Filament engine.flushAndWait($waitedNanos ns) timed out during build studio unreferenced texture eviction; deferring texture teardown",
                        )
                    },
                )
            },
            onBeforeDestroyTexture = { tex ->
                materials?.onBeforeDestroyTexture(tex, null)
            },
            destroyTexture = { tex ->
                engine.destroyTexture(tex)
            },
        )
        if (evictedUnreferenced > 0) {
            reclaimUnusedRetiredMaterials()
        }
        textureBudgetController.clearAttemptsForMissingColorSpaces(requiredColorSpaces)
        val currentTier = deviceTier
        val evictedForPriority = textureBudgetController.evictLowerPriorityForMissing(
            prioritizedTextureIds = activeTextureIds,
            deviceTier = currentTier,
            requiredColorSpaces = requiredColorSpaces,
            flushAndWait = {
                flushFilamentEngineBounded(
                    timeoutNanos = SwapChainLifecycleCoordinator.DEFAULT_SURFACE_DESTROY_FLUSH_TIMEOUT_NS,
                    flushAndWait = { ns -> engine.flushAndWait(ns) },
                    onTimeout = { waitedNanos ->
                        Log.w(
                            TAG,
                            "Filament engine.flushAndWait($waitedNanos ns) timed out during build studio priority texture eviction; deferring texture teardown",
                        )
                    },
                )
            },
            onBeforeDestroyTexture = { tex ->
                materials?.onBeforeDestroyTexture(tex, null)
            },
            destroyTexture = { tex ->
                engine.destroyTexture(tex)
            },
        )
        if (evictedForPriority > 0) {
            reclaimUnusedRetiredMaterials()
            sceneGeometryDirty = true
            framePacer.markDirty(started = started, destroyed = destroyed)
        }
        textureLoadQueue.pruneUnreferenced(activeTextureIds)
        textureLoadQueue.retainAttempted(textureBudgetController.attemptedTextureIds)

        val missingIds = textureBudgetController.selectMissingIdsToLoad(
            activeTextureIds = activeTextureIds,
            deviceTier = currentTier,
            requiredColorSpaces = requiredColorSpaces,
        )
        if (missingIds.isNotEmpty()) {
            val _ = textureLoadQueue.enqueuePrioritized(missingIds)
        }
        if (textureLoadQueue.isBatchRunning) return
        launchNextTextureLoadBatch()
    }

    private fun launchNextTextureLoadBatch() {
        val cache = assetCacheManager
        val localStore = localAssetStore
        if ((cache == null && localStore == null) || destroyed) return
        val currentTier = deviceTier
        val initialMaxSlots = textureBudgetController.maxTextureCount(currentTier)
        val initialMaxBytes = textureBudgetController.maxDecodedBytes(currentTier)
        val remainingSlots = textureBudgetController.remainingTextureSlots(currentTier)
        val remainingBytes = textureBudgetController.remainingDecodedBytes(currentTier)
        if (remainingSlots <= 0 || remainingBytes <= 0L) {
            textureLoadQueue.clearPending()
            return
        }
        val batch = textureLoadQueue.startNextBatch() ?: return
        val batchRequiredColorSpaces = LinkedHashMap<UUID, Set<TextureColorSpace>>(batch.ids.size)
        for (id in batch.ids) {
            batchRequiredColorSpaces[id] = activeRequiredColorSpaces[id]?.toSet()
                ?: setOf(TextureColorSpace.SRGB)
        }

        val budget = DressingRoomTextureBudget.forDeviceTier(currentTier)
        val effectiveGrid = effectiveGridKey()
        textureLoadJob = loadScope.launch {
            var batchCompleted = false
            try {
                val decodedMap = LinkedHashMap<UUID, TextureData>()
                val missedIds = ArrayList<UUID>()
                val targetMax = budget.maxTextureDim.coerceAtLeast(64)
                var plannedSlots = 0
                var decodedBytes = 0L
                for (id in batch.ids) {
                    if (plannedSlots >= remainingSlots || decodedBytes >= remainingBytes) break
                    val decoded = decodeBuildStudioTexture(
                        id = id,
                        targetMax = targetMax,
                        maxSourcePixels = budget.maxSourcePixels.coerceAtLeast(1L),
                        localAssetStore = localStore,
                        assetCacheManager = cache,
                        effectiveGrid = effectiveGrid,
                    )
                    if (decoded == null) {
                        val _ = missedIds.add(id)
                        continue
                    }
                    val texBytes = decoded.levels.sumOf { it.size.toLong() }
                    val spaces = batchRequiredColorSpaces[id].orEmpty().ifEmpty { setOf(TextureColorSpace.SRGB) }
                    val neededCopies = spaces.size.coerceAtLeast(1)
                    if (decodedBytes + texBytes > remainingBytes) break
                    decodedMap[id] = decoded
                    plannedSlots += neededCopies
                    decodedBytes += texBytes * neededCopies.toLong()
                }
                withContext(Dispatchers.Main) {
                    if (destroyed || !textureLoadQueue.isActiveBatch(batch)) return@withContext
                    val commitResult = finishBuildStudioTextureLoadBatch(
                        batch = batch,
                        decodedMap = decodedMap,
                        missedIds = missedIds,
                        activeRequiredColorSpaces = activeRequiredColorSpaces,
                        initialMaxSlots = initialMaxSlots,
                        initialMaxBytes = initialMaxBytes,
                        currentDeviceTier = deviceTier,
                        textureBudgetController = textureBudgetController,
                        textureLoadQueue = textureLoadQueue,
                    ) { texData, internalFormat ->
                        uploadStudioRgba8Texture(
                            engine = engine,
                            texData = texData,
                            internalFormat = internalFormat,
                            stagingBufferPool = stagingBufferPool,
                            enableMipmaps = true,
                            allowGpuMipmapGeneration = allowGpuMipmapGeneration,
                        )
                    }
                    batchCompleted = true
                    textureLoadJob = null
                    if (commitResult.uploadedCount > 0) {
                        trimCoordinator.onTexturesUploaded()
                        sceneGeometryDirty = true
                        framePacer.markDirty(started = started, destroyed = destroyed)
                    }
                    if (!destroyed && commitResult.shouldLaunchNextBatch) {
                        launchNextTextureLoadBatch()
                    } else if (!destroyed && textureLoadQueue.hasPending) {
                        scheduleCachedTextureLoads()
                    }
                }
            } finally {
                if (!batchCompleted) {
                    textureLoadQueue.releaseBatch(batch)
                }
            }
        }
    }

    override fun destroy() {
        if (destroyed) return
        destroyed = true
        started = false
        trimDispatcher.cancel()
        mainHandler.removeCallbacks(pendingGpuCacheFlushDrainRunnable)
        pendingGpuCacheFlushDrainScheduled.set(false)
        pendingGpuCacheFlush.clear()
        displayPowerMonitor.stop()
        performanceHintController.close()
        surfaceFrameRateApplier.reset()
        textureLoadQueue.clear()
        textureLoadJob?.cancel()
        textureLoadJob = null
        assetResolutionJob?.cancel()
        assetResolutionJob = null
        extendedPbrMaterialsJob?.cancel()
        extendedPbrMaterialsJob = null
        loadScope.cancel()
        stagingBufferPool.close()
        framePacer.cancelAll()
        mainHandler.removeCallbacks(pendingSwapChainDrainRunnable)
        session.clearCaches()
        attachedHolder?.removeCallback(this)
        attachedHolder = null
        attachedSurface?.holder?.removeCallback(this)
        attachedSurface = null
        val _ = destroyFilamentRendererBounded(
            timeoutNanos = SwapChainLifecycleCoordinator.DEFAULT_SURFACE_DESTROY_FLUSH_TIMEOUT_NS,
            flushAndWait = { ns -> engine.flushAndWait(ns) },
            hasAnySwapChain = { swapChainCoordinator.hasAnySwapChain },
            onInitialFlushTimeout = { waitedNanos ->
                Log.w(TAG, "Filament engine.flushAndWait($waitedNanos ns) timed out during build studio renderer destroy")
            },
            onPostSwapChainFlushTimeout = { waitedNanos ->
                Log.w(TAG, "Filament engine.flushAndWait($waitedNanos ns) timed out during build studio swapchain destroy")
            },
            destroySceneResources = {
                clearPrimScene()
                clearFloorGrid()
                shadowCatcherFloor.destroy(engine, scene)
                lightingRig.destroy(engine, scene)
                view?.colorGrading = null
                colorGrading?.let { engine.destroyColorGrading(it) }
                colorGrading = null
                materials?.destroy()
                materials = null
                val _ = textureBudgetController.evictAll(
                    onBeforeDestroyTexture = {},
                    destroyTexture = { tex -> engine.destroyTexture(tex) },
                )
                assetResolver.clearAll()
                activeRequiredColorSpaces = emptyMap()
                true
            },
            abandonResourcesCpuOnly = {
                abandonBuildStudioResourcesCpuOnly()
            },
            destroyAllSwapChains = { swapChainCoordinator.destroyAll() },
            abandonAllSwapChains = { swapChainCoordinator.abandonAll() },
            releaseScratchBuffers = { Geometry.releaseScratchBuffers() },
            destroyEngineAndCoreHandles = {
                coreHandles.destroyAll(engine)
                engine.destroy()
            },
            onAbandonStalledBackend = { stage ->
                teardownAbandoned = true
                coreHandles.clearReferences()
                Log.e(
                    TAG,
                    "Abandoning synchronous Filament SwapChain/Engine teardown at $stage after flushAndWait timeout to avoid permanent main-thread wedge",
                )
            },
        )
    }

    private fun abandonBuildStudioResourcesCpuOnly() {
        stagingBufferPool.close()
        uploadedPrimsByLocalId.clear()
        primLightEntities.clear()
        primLightEntitiesByLocalId.clear()
        floorGrid.abandonCpuOnly()
        textureLoadQueue.clear()
        textureBudgetController.clearCpuOnly()
        assetResolver.clearAll()
        activeRequiredColorSpaces = emptyMap()
        shadowCatcherFloor.abandonCpuOnly()
        lightingRig.abandonCpuOnly()
        colorGrading = null
        materials = null
        coreHandles.clearReferences()
    }

    companion object {
        private const val TAG = "OfflineBuildStudio"
        const val NEAR_PLANE_METERS: Float = 0.05f
        const val FAR_PLANE_METERS: Float = 200f
        private val DEFAULT_FACE_APPEARANCE = FaceAppearance(
            textureId = FaceAppearance.NULL_ID,
            color = floatArrayOf(0.85f, 0.85f, 0.85f, 1f),
            repeatU = 1f,
            repeatV = 1f,
            glow = 0f,
        )
    }
}
