package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.LlMesh
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.Vec3
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Scale preset chips shown in the shared AR Spatial Inspector dock. */
enum class ArSpatialScalePreset {
    TABLETOP,
    TRUE_SCALE,
}

/** Selectable Second Life `LLMesh` detail levels for pre-upload mesh inspection. */
enum class ArSpatialMeshLod(
    val llMeshKey: String,
) {
    HIGH("high_lod"),
    MEDIUM("medium_lod"),
    LOW("low_lod"),
    LOWEST("lowest_lod"),
    ;

    companion object {
        /** Default initial mesh LOD for [deviceTier], keeping constrained devices on [MEDIUM]. */
        fun defaultForTier(deviceTier: DeviceTier): ArSpatialMeshLod = when (deviceTier) {
            DeviceTier.CONSTRAINED -> MEDIUM

            DeviceTier.STANDARD,
            DeviceTier.HIGH_END,
            -> HIGH
        }
    }
}

/** Reason why the AR Spatial Inspector fell back to the interactive 3D orbit studio viewport. */
enum class ArSpatialFallbackReason {
    ARCORE_UNSUPPORTED,
    ARCORE_NEEDS_INSTALL,
    CAMERA_PERMISSION_DENIED,
    SESSION_ERROR,
}

/** Normalized prim entry anchored relative to the linkset's grounded bottom-center `(0, 0, 0)`. */
data class ArSpatialRenderablePrim(
    val localId: Long,
    val params: PrimParams,
    val localPosition: Vec3,
    val localRotation: Quat,
    val scale: Vec3,
    val textures: TextureEntry?,
)

/**
 * Unified subject contract rendered by [ArSpatialInspectorRenderer] and presented by
 * `ArSpatialInspectorSheet`. All subjects are normalized so their horizontal center sits at
 * `(0, 0)` and their lowest point rests cleanly on the surface plane `z = 0`.
 */
sealed interface ArSpatialInspectorSubject {
    val title: String
    val boundsSizeMeters: Vec3
    val landImpact: Int?
    val primCount: Int?
    val supportsLodSwitching: Boolean
    val lodTriangleCounts: Map<ArSpatialMeshLod, Int>

    /** Horizontal radius of the subject's footprint on the placement surface in meters. */
    val footprintRadiusMeters: Float
        get() = max(0.08f, hypot(boundsSizeMeters.x.toDouble(), boundsSizeMeters.y.toDouble()).toFloat() * 0.5f)

    /** 3D bounding sphere radius around the subject center in meters. */
    val boundingRadiusMeters: Float
        get() {
            val hx = boundsSizeMeters.x * 0.5
            val hy = boundsSizeMeters.y * 0.5
            val hz = boundsSizeMeters.z * 0.5
            return max(0.08f, sqrt(hx * hx + hy * hy + hz * hz).toFloat())
        }

    /** Offline Build Studio linkset snapshot with advisory Land Impact. */
    data class OfflineBuild(
        override val title: String,
        val prims: List<ArSpatialRenderablePrim>,
        override val boundsSizeMeters: Vec3,
        override val landImpact: Int?,
    ) : ArSpatialInspectorSubject {
        override val primCount: Int = prims.size
        override val supportsLodSwitching: Boolean = false
        override val lodTriangleCounts: Map<ArSpatialMeshLod, Int> = emptyMap()
    }

    /** Pre-upload `LLMesh` package with all four selectable LOD blocks and verified metric bounds. */
    data class MeshUpload(
        override val title: String,
        val llMeshBytes: ByteArray,
        override val boundsSizeMeters: Vec3,
        override val lodTriangleCounts: Map<ArSpatialMeshLod, Int>,
        override val landImpact: Int? = null,
    ) : ArSpatialInspectorSubject {
        override val primCount: Int? = null
        override val supportsLodSwitching: Boolean = true

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is MeshUpload) return false
            return title == other.title &&
                llMeshBytes.contentEquals(other.llMeshBytes) &&
                boundsSizeMeters == other.boundsSizeMeters &&
                lodTriangleCounts == other.lodTriangleCounts &&
                landImpact == other.landImpact
        }

        override fun hashCode(): Int {
            var result = title.hashCode()
            result = 31 * result + llMeshBytes.contentHashCode()
            result = 31 * result + boundsSizeMeters.hashCode()
            result = 31 * result + lodTriangleCounts.hashCode()
            result = 31 * result + (landImpact ?: 0)
            return result
        }
    }

    /** Cloned in-world `SimObject` linkset snapshot with cached texture references and Land Impact. */
    data class WorldObject(
        override val title: String,
        val prims: List<ArSpatialRenderablePrim>,
        override val boundsSizeMeters: Vec3,
        override val landImpact: Int?,
    ) : ArSpatialInspectorSubject {
        override val primCount: Int = prims.size
        override val supportsLodSwitching: Boolean = false
        override val lodTriangleCounts: Map<ArSpatialMeshLod, Int> = emptyMap()
    }
}

/** Normalized decoded `LLMesh` faces grounded at `z = 0` with horizontal center at `(0, 0)`. */
data class NormalizedDecodedMesh(
    val lodKey: String,
    val faces: List<MeshFace>,
    val translationOffset: Vec3,
    val decodedSizeMeters: Vec3,
)

/**
 * Pure-Kotlin subject adapters that normalize Offline Build Studio `SceneStore` snapshots,
 * `AssetInspection.Mesh` `LLMesh` packages, and live `SimObject` linksets into grounded
 * metric-space [ArSpatialInspectorSubject] payloads.
 */
object ArSpatialSubjectAdapter {
    private const val MIN_DIMENSION_METERS = 0.01f

    /** Build a normalized [ArSpatialInspectorSubject.OfflineBuild] from a Build Studio [SceneStore] snapshot. */
    fun fromOfflineBuild(
        scene: SceneStore,
        advisoryLandImpact: Int?,
        title: String,
    ): ArSpatialInspectorSubject.OfflineBuild {
        val prims = scene.snapshot().sortedBy { it.localId }
        val (normalized, bounds) = normalizeSimObjects(prims) { obj ->
            scene.worldTransform(obj) ?: (obj.position to obj.rotation)
        }
        return ArSpatialInspectorSubject.OfflineBuild(
            title = title.ifBlank { "Build Studio Linkset" },
            prims = normalized,
            boundsSizeMeters = bounds,
            landImpact = advisoryLandImpact?.takeIf { it > 0 },
        )
    }

    /** Build a normalized [ArSpatialInspectorSubject.OfflineBuild] from an explicit prim list. */
    fun fromOfflineBuildPrims(
        prims: List<SimObject>,
        advisoryLandImpact: Int?,
        title: String,
        worldTransformResolver: (SimObject) -> Pair<Vec3, Quat> = { it.position to it.rotation },
    ): ArSpatialInspectorSubject.OfflineBuild {
        val (normalized, bounds) = normalizeSimObjects(prims, worldTransformResolver)
        return ArSpatialInspectorSubject.OfflineBuild(
            title = title.ifBlank { "Build Studio Linkset" },
            prims = normalized,
            boundsSizeMeters = bounds,
            landImpact = advisoryLandImpact?.takeIf { it > 0 },
        )
    }

    /** Build a normalized [ArSpatialInspectorSubject.MeshUpload] from an encoded `LLMesh` package. */
    fun fromMeshUpload(
        title: String,
        llMeshBytes: ByteArray,
        boundsSizeMeters: FloatArray,
        highTriangles: Int,
        mediumTriangles: Int,
        lowTriangles: Int,
        lowestTriangles: Int,
        landImpact: Int? = null,
    ): ArSpatialInspectorSubject.MeshUpload {
        val sx = sanitizeDimension(boundsSizeMeters.getOrElse(0) { 1f })
        val sy = sanitizeDimension(boundsSizeMeters.getOrElse(1) { 1f })
        val sz = sanitizeDimension(boundsSizeMeters.getOrElse(2) { 1f })
        return ArSpatialInspectorSubject.MeshUpload(
            title = title.ifBlank { "Mesh Upload" },
            llMeshBytes = llMeshBytes.copyOf(),
            boundsSizeMeters = Vec3(sx, sy, sz),
            lodTriangleCounts = mapOf(
                ArSpatialMeshLod.HIGH to highTriangles.coerceAtLeast(0),
                ArSpatialMeshLod.MEDIUM to mediumTriangles.coerceAtLeast(0),
                ArSpatialMeshLod.LOW to lowTriangles.coerceAtLeast(0),
                ArSpatialMeshLod.LOWEST to lowestTriangles.coerceAtLeast(0),
            ),
            landImpact = landImpact?.takeIf { it > 0 },
        )
    }

    /**
     * Build a normalized [ArSpatialInspectorSubject.WorldObject] by cloning the linkset containing
     * [targetObject] from [scene] (root + linked children) while preserving cached texture UUIDs.
     */
    fun fromWorldObject(
        scene: SceneStore,
        targetObject: SimObject,
        title: String,
        landImpact: Int?,
    ): ArSpatialInspectorSubject.WorldObject {
        val root = scene.linksetRoot(targetObject) ?: targetObject
        val allInScene = scene.snapshot()
        val linkset = allInScene.filter { obj ->
            obj.localId == root.localId || obj.parentId == root.localId
        }.ifEmpty { listOf(targetObject) }
        val (normalized, bounds) = normalizeSimObjects(linkset) { obj ->
            scene.worldTransform(obj) ?: (obj.position to obj.rotation)
        }
        return ArSpatialInspectorSubject.WorldObject(
            title = title.ifBlank { "World Object" },
            prims = normalized,
            boundsSizeMeters = bounds,
            landImpact = landImpact?.takeIf { it > 0 },
        )
    }

    /**
     * Decode [lod] from [llMeshBytes] via [LlMesh.decode] and compute the grounding translation
     * offset so the decoded mesh rests centered at `(0, 0)` on `z = 0`.
     */
    fun decodeAndNormalizeMeshLod(
        llMeshBytes: ByteArray,
        lod: ArSpatialMeshLod,
        maxInflatedBytes: Int = LlMesh.CONSTRAINED_MAX_INFLATED_BYTES,
    ): NormalizedDecodedMesh? = runCatching {
        val decoded = LlMesh.decode(
            asset = llMeshBytes,
            preferred = lod.llMeshKey,
            maxInflatedBytes = maxInflatedBytes,
        )
        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var minZ = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        var maxZ = Float.NEGATIVE_INFINITY
        var hasVertices = false

        for (face in decoded.faces) {
            val pos = face.positions
            var i = 0
            while (i + 2 < pos.size) {
                val x = pos[i]
                val y = pos[i + 1]
                val z = pos[i + 2]
                if (x.isFinite() && y.isFinite() && z.isFinite()) {
                    hasVertices = true
                    minX = min(minX, x)
                    minY = min(minY, y)
                    minZ = min(minZ, z)
                    maxX = max(maxX, x)
                    maxY = max(maxY, y)
                    maxZ = max(maxZ, z)
                }
                i += 3
            }
        }
        if (!hasVertices) {
            return@runCatching NormalizedDecodedMesh(
                lodKey = decoded.lod,
                faces = decoded.faces,
                translationOffset = Vec3.ZERO,
                decodedSizeMeters = Vec3(1f, 1f, 1f),
            )
        }
        val centerX = (minX + maxX) * 0.5f
        val centerY = (minY + maxY) * 0.5f
        val sizeX = sanitizeDimension(maxX - minX)
        val sizeY = sanitizeDimension(maxY - minY)
        val sizeZ = sanitizeDimension(maxZ - minZ)
        NormalizedDecodedMesh(
            lodKey = decoded.lod,
            faces = decoded.faces,
            translationOffset = Vec3(-centerX, -centerY, -minZ),
            decodedSizeMeters = Vec3(sizeX, sizeY, sizeZ),
        )
    }.getOrNull()

    /**
     * Normalize a collection of [SimObject]s by computing the rotated world AABB across all prims
     * and translating them so horizontal center is `(0, 0)` and minimum Z rests at `z = 0`.
     */
    internal fun normalizeSimObjects(
        prims: List<SimObject>,
        worldTransformResolver: (SimObject) -> Pair<Vec3, Quat>,
    ): Pair<List<ArSpatialRenderablePrim>, Vec3> {
        if (prims.isEmpty()) {
            return emptyList<ArSpatialRenderablePrim>() to Vec3(0.5f, 0.5f, 0.5f)
        }
        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var minZ = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        var maxZ = Float.NEGATIVE_INFINITY

        val resolved = ArrayList<Triple<SimObject, Vec3, Quat>>(prims.size)
        for (obj in prims) {
            val (worldPos, worldRot) = worldTransformResolver(obj)
            val safeScale = Vec3(
                sanitizeDimension(obj.scale.x),
                sanitizeDimension(obj.scale.y),
                sanitizeDimension(obj.scale.z),
            )
            val (hx, hy, hz) = rotatedHalfExtents(safeScale, worldRot)
            minX = min(minX, worldPos.x - hx)
            minY = min(minY, worldPos.y - hy)
            minZ = min(minZ, worldPos.z - hz)
            maxX = max(maxX, worldPos.x + hx)
            maxY = max(maxY, worldPos.y + hy)
            maxZ = max(maxZ, worldPos.z + hz)
            val _ = resolved.add(Triple(obj, worldPos, worldRot))
        }

        val centerX = (minX + maxX) * 0.5f
        val centerY = (minY + maxY) * 0.5f
        val baseZ = minZ
        val bounds = Vec3(
            sanitizeDimension(maxX - minX),
            sanitizeDimension(maxY - minY),
            sanitizeDimension(maxZ - minZ),
        )
        val normalized = resolved.map { (obj, worldPos, worldRot) ->
            ArSpatialRenderablePrim(
                localId = obj.localId,
                params = obj.params,
                localPosition = Vec3(
                    worldPos.x - centerX,
                    worldPos.y - centerY,
                    worldPos.z - baseZ,
                ),
                localRotation = worldRot,
                scale = Vec3(
                    sanitizeDimension(obj.scale.x),
                    sanitizeDimension(obj.scale.y),
                    sanitizeDimension(obj.scale.z),
                ),
                textures = obj.textures,
            )
        }
        return normalized to bounds
    }

    private fun rotatedHalfExtents(scale: Vec3, rotation: Quat): Triple<Float, Float, Float> {
        val hx = scale.x * 0.5f
        val hy = scale.y * 0.5f
        val hz = scale.z * 0.5f
        val x = rotation.x
        val y = rotation.y
        val z = rotation.z
        val w = rotation.w
        val m00 = 1f - 2f * (y * y + z * z)
        val m01 = 2f * (x * y - w * z)
        val m02 = 2f * (x * z + w * y)
        val m10 = 2f * (x * y + w * z)
        val m11 = 1f - 2f * (x * x + z * z)
        val m12 = 2f * (y * z - w * x)
        val m20 = 2f * (x * z - w * y)
        val m21 = 2f * (y * z + w * x)
        val m22 = 1f - 2f * (x * x + y * y)
        val ex = abs(m00) * hx + abs(m01) * hy + abs(m02) * hz
        val ey = abs(m10) * hx + abs(m11) * hy + abs(m12) * hz
        val ez = abs(m20) * hx + abs(m21) * hy + abs(m22) * hz
        return Triple(ex, ey, ez)
    }

    private fun sanitizeDimension(value: Float): Float = if (value.isFinite() && abs(value) >= MIN_DIMENSION_METERS) {
        abs(value)
    } else {
        MIN_DIMENSION_METERS
    }
}

/** UI and renderer state for the shared AR Spatial Inspector. */
data class ArSpatialInspectorState(
    val scalePreset: ArSpatialScalePreset = ArSpatialScalePreset.TABLETOP,
    val tabletopAutoFitScale: Float = 1.0f,
    val currentScale: Float = 1.0f,
    val selectedLod: ArSpatialMeshLod = ArSpatialMeshLod.HIGH,
    val liveLightMatchEnabled: Boolean = true,
    val showBoundsOverlay: Boolean = true,
    val isArMode: Boolean = false,
    val arTrackingStatus: ArCoreTrackingStatus = ArCoreTrackingStatus.INACTIVE,
    val fallbackReason: ArSpatialFallbackReason? = null,
) {
    /** Live scale ratio badge displayed on the Tabletop chip (e.g. `"1:4"` or `"1:1"`). */
    val tabletopRatioBadge: String
        get() = ArCoreCoordinateBridge.formatScaleRatioBadge(
            if (scalePreset == ArSpatialScalePreset.TABLETOP) currentScale else tabletopAutoFitScale,
        )

    /** Live scale ratio badge for the currently applied scale. */
    val activeScaleRatioBadge: String
        get() = ArCoreCoordinateBridge.formatScaleRatioBadge(currentScale)

    val isAnchored: Boolean
        get() = isArMode && arTrackingStatus == ArCoreTrackingStatus.ANCHORED
}

/** Pure-Kotlin reducer for [ArSpatialInspectorState] transitions. */
object ArSpatialInspectorReducer {

    fun initial(
        subject: ArSpatialInspectorSubject,
        defaultScalePreset: ArSpatialScalePreset = ArSpatialScalePreset.TABLETOP,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
    ): ArSpatialInspectorState {
        val autoFit = ArCoreCoordinateBridge.computeTabletopAutoFitScale(subject.boundsSizeMeters)
        val startScale = when (defaultScalePreset) {
            ArSpatialScalePreset.TABLETOP -> autoFit
            ArSpatialScalePreset.TRUE_SCALE -> 1.0f
        }
        return ArSpatialInspectorState(
            scalePreset = defaultScalePreset,
            tabletopAutoFitScale = autoFit,
            currentScale = startScale,
            selectedLod = ArSpatialMeshLod.defaultForTier(deviceTier),
            liveLightMatchEnabled = true,
            showBoundsOverlay = true,
            isArMode = false,
            arTrackingStatus = ArCoreTrackingStatus.INACTIVE,
            fallbackReason = null,
        )
    }

    fun selectScalePreset(
        state: ArSpatialInspectorState,
        preset: ArSpatialScalePreset,
    ): ArSpatialInspectorState {
        val targetScale = when (preset) {
            ArSpatialScalePreset.TABLETOP -> state.tabletopAutoFitScale
            ArSpatialScalePreset.TRUE_SCALE -> 1.0f
        }
        return state.copy(
            scalePreset = preset,
            currentScale = ArCoreCoordinateBridge.clampSubjectScale(targetScale),
        )
    }

    fun applyPinchScale(
        state: ArSpatialInspectorState,
        pinchRatio: Float,
    ): ArSpatialInspectorState {
        if (!pinchRatio.isFinite() || pinchRatio <= 0f) return state
        val nextScale = ArCoreCoordinateBridge.clampSubjectScale(state.currentScale * pinchRatio)
        val nextPreset = if (abs(nextScale - 1.0f) <= 0.03f) {
            ArSpatialScalePreset.TRUE_SCALE
        } else {
            ArSpatialScalePreset.TABLETOP
        }
        return state.copy(
            scalePreset = nextPreset,
            currentScale = nextScale,
        )
    }

    fun selectLod(
        state: ArSpatialInspectorState,
        lod: ArSpatialMeshLod,
    ): ArSpatialInspectorState = state.copy(selectedLod = lod)

    fun toggleLiveLightMatch(state: ArSpatialInspectorState): ArSpatialInspectorState = state.copy(liveLightMatchEnabled = !state.liveLightMatchEnabled)

    fun toggleBoundsOverlay(state: ArSpatialInspectorState): ArSpatialInspectorState = state.copy(showBoundsOverlay = !state.showBoundsOverlay)

    fun onArModeReady(state: ArSpatialInspectorState): ArSpatialInspectorState = state.copy(
        isArMode = true,
        arTrackingStatus = ArCoreTrackingStatus.SCANNING_SURFACES,
        fallbackReason = null,
    )

    fun onFallbackTo3DStudio(
        state: ArSpatialInspectorState,
        reason: ArSpatialFallbackReason,
    ): ArSpatialInspectorState = state.copy(
        isArMode = false,
        arTrackingStatus = ArCoreTrackingStatus.INACTIVE,
        fallbackReason = reason,
    )

    fun onTrackingStatusChanged(
        state: ArSpatialInspectorState,
        status: ArCoreTrackingStatus,
    ): ArSpatialInspectorState = if (state.isArMode) {
        state.copy(arTrackingStatus = status)
    } else {
        state
    }
}
