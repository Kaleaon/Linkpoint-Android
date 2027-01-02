package app.linkpoint.viewer.world

import app.linkpoint.core.image.J2kImage
import app.linkpoint.core.scene.EditableStudioMesh
import app.linkpoint.core.scene.FlexibleParams
import app.linkpoint.core.scene.FoliageMeshGenerator
import app.linkpoint.core.scene.LlMesh
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PlanarUvCacheKey
import app.linkpoint.core.scene.PlanarUvProjector
import app.linkpoint.core.scene.PrimGeometryNormalizer
import app.linkpoint.core.scene.PrimVolume
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.Sculpt
import app.linkpoint.core.scene.SculptKind
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import java.util.UUID
import kotlin.math.sqrt

/**
 * Builds mirrored (and optionally rest-pose flexible-deformed) CPU [MeshFace] geometry for a
 * single offline Build Studio prim before planar UV projection.
 */
internal fun buildOfflineStudioUnprojectedPrimFaces(
    obj: SimObject,
    worldRot: Quat,
    peekMesh: (UUID, String?) -> LlMesh.Decoded? = { _, _ -> null },
    peekSculpt: (UUID) -> J2kImage? = { null },
    peekEditableMesh: (Long) -> EditableStudioMesh? = { null },
    sculptGridSize: Int = Sculpt.DEFAULT_MAX_GRID,
): List<MeshFace> {
    val baseFaces: List<MeshFace> = if (PCode.isFoliage(obj.pcode)) {
        FoliageMeshGenerator.build(obj)
    } else {
        val editableMesh = peekEditableMesh(obj.localId)
        if (editableMesh != null) {
            editableMesh.toPrimMesh().faces
        } else {
            when (val sculpt = obj.sculpt) {
                null -> PrimVolume.build(obj.params).faces

                else -> when (sculpt.kind) {
                    SculptKind.MESH -> {
                        val decoded = peekMesh(sculpt.assetId, "high_lod")
                        if (decoded != null && decoded.faces.isNotEmpty()) {
                            decoded.faces
                        } else {
                            PrimVolume.build(obj.params).faces
                        }
                    }

                    SculptKind.SCULPT -> {
                        val image = peekSculpt(sculpt.assetId)
                        if (image != null) {
                            listOf(Sculpt.build(image, sculpt.type, maxGrid = sculptGridSize))
                        } else {
                            PrimVolume.build(obj.params).faces
                        }
                    }

                    SculptKind.NONE -> PrimVolume.build(obj.params).faces
                }
            }
        }
    }
    if (baseFaces.isEmpty()) return baseFaces
    return PrimGeometryNormalizer.prepareUnprojectedUnitSpaceFaces(
        faces = baseFaces,
        scale = obj.scale,
        flexible = obj.flexible,
        worldRot = worldRot,
    )
}

/**
 * Builds CPU [MeshFace] geometry for a single offline Build Studio prim using pre-resolved
 * in-memory meshes ([peekMesh]), pre-resolved sculpt maps ([peekSculpt] + [Sculpt.build]), active
 * [EditableStudioMesh] overrides ([peekEditableMesh]), or fallback [PrimVolume.build]. Applies
 * negative-scale mirroring, optional static rest-pose flexible deformation at `timeSeconds = 0f`,
 * and planar UV projection via [PrimGeometryNormalizer] and [PlanarUvProjector.applyIfNeeded].
 */
internal fun buildOfflineStudioPrimFaces(
    obj: SimObject,
    worldRot: Quat,
    peekMesh: (UUID, String?) -> LlMesh.Decoded? = { _, _ -> null },
    peekSculpt: (UUID) -> J2kImage? = { null },
    peekEditableMesh: (Long) -> EditableStudioMesh? = { null },
    sculptGridSize: Int = Sculpt.DEFAULT_MAX_GRID,
): List<MeshFace> {
    val unprojected = buildOfflineStudioUnprojectedPrimFaces(
        obj = obj,
        worldRot = worldRot,
        peekMesh = peekMesh,
        peekSculpt = peekSculpt,
        peekEditableMesh = peekEditableMesh,
        sculptGridSize = sculptGridSize,
    )
    return PlanarUvProjector.applyIfNeeded(unprojected, obj.scale, obj.textures)
}

/**
 * Composes the Filament world TRS matrix for an Offline Build Studio prim using absolute scale
 * magnitudes. Negative-scale mirroring is baked into unit-space CPU geometry via
 * [PrimGeometryNormalizer] so the entity transform determinant stays positive.
 */
internal fun composeOfflineStudioPrimTransform(
    worldPos: Vec3,
    worldRot: Quat,
    scale: Vec3,
): FloatArray = PrimGeometryNormalizer.composePositiveScaleTrsMatrix(worldPos, worldRot, scale)

/**
 * Tracks a single uploaded Filament face for an Offline Build Studio prim.
 *
 * [unprojectedFace] is retained only for faces using [app.linkpoint.core.scene.FaceAppearance.TEX_GEN_PLANAR]
 * so scale drags can re-project planar UVs in place without rebuilding the scene.
 */
internal data class UploadedStudioPrimFace<F>(
    val entity: Int,
    val gpuFace: F,
    val faceIndex: Int,
    val unprojectedFace: MeshFace?,
)

/**
 * Compact canonical key for a flexible prim's normalized world rotation.
 *
 * Components are normalized to unit length, sign-canonicalized so equivalent quaternions `q` and
 * `-q` produce identical keys, and converted to IEEE-754 bits with `-0.0f` mapped to `+0.0f`.
 */
internal data class FlexibleRotationKey(
    val xBits: Int,
    val yBits: Int,
    val zBits: Int,
    val wBits: Int,
)

private const val MIN_FLEXIBLE_QUAT_LEN_SQ: Float = 1e-12f

private fun canonicalZero(value: Float): Float = if (value == 0f) 0f else value

/**
 * Returns a canonical [FlexibleRotationKey] when [flexible] is non-null, or `null` for
 * non-flexible prims.
 *
 * Mirrors [FlexibleParams.deformFaceInto]'s finite-length guard so degenerate or non-finite
 * quaternions map consistently to identity, and enforces a canonical sign so `q` and `-q`
 * (including 180-degree rotations with `w == 0f`) compare equal.
 */
internal fun canonicalFlexibleRotationKey(
    flexible: FlexibleParams?,
    worldRot: Quat,
): FlexibleRotationKey? {
    if (flexible == null) return null
    val lenSq = worldRot.x * worldRot.x +
        worldRot.y * worldRot.y +
        worldRot.z * worldRot.z +
        worldRot.w * worldRot.w
    val nx: Float
    val ny: Float
    val nz: Float
    val nw: Float
    if (lenSq > MIN_FLEXIBLE_QUAT_LEN_SQ && lenSq.isFinite()) {
        val invLen = 1f / sqrt(lenSq)
        nx = worldRot.x * invLen
        ny = worldRot.y * invLen
        nz = worldRot.z * invLen
        nw = worldRot.w * invLen
    } else {
        nx = 0f
        ny = 0f
        nz = 0f
        nw = 1f
    }
    val flipSign = when {
        nw != 0f -> nw < 0f
        nz != 0f -> nz < 0f
        ny != 0f -> ny < 0f
        else -> nx < 0f
    }
    val cx = canonicalZero(if (flipSign) -nx else nx)
    val cy = canonicalZero(if (flipSign) -ny else ny)
    val cz = canonicalZero(if (flipSign) -nz else nz)
    val cw = canonicalZero(if (flipSign) -nw else nw)
    return FlexibleRotationKey(
        xBits = cx.toBits(),
        yBits = cy.toBits(),
        zBits = cz.toBits(),
        wBits = cw.toBits(),
    )
}

/**
 * Per-prim upload metadata retained by [OfflineBuildStudioRenderer] to classify in-place
 * transform updates vs planar UV re-projection vs single-prim mirror/flexible rebuilds.
 */
internal class UploadedStudioPrim<F>(
    val localId: Long,
    val mirrorMask: Int,
    var planarUvCacheKey: PlanarUvCacheKey?,
    val faces: List<UploadedStudioPrimFace<F>>,
    val flexibleRotationKey: FlexibleRotationKey? = null,
)

/** Incremental sync strategy for a single uploaded prim during transform-only updates. */
internal enum class StudioPrimSyncAction {
    MATRIX_ONLY,
    UPDATE_PLANAR_UVS_IN_PLACE,
    REBUILD_PRIM,
}

/** Counters summarizing one [syncUploadedStudioPrimsInPlace] pass. */
internal data class StudioPrimSyncSummary(
    val matrixOnlyCount: Int = 0,
    val planarUpdatedInPlaceCount: Int = 0,
    val rebuiltPrimCount: Int = 0,
)

/**
 * Classifies how an uploaded Offline Build Studio prim should respond to a transform/scale sync.
 */
internal fun classifyStudioPrimTransformSync(
    currentMirrorMask: Int,
    currentPlanarKey: PlanarUvCacheKey?,
    nextMirrorMask: Int,
    nextPlanarKey: PlanarUvCacheKey?,
    currentFlexibleRotationKey: FlexibleRotationKey? = null,
    nextFlexibleRotationKey: FlexibleRotationKey? = null,
): StudioPrimSyncAction {
    if (nextMirrorMask != currentMirrorMask) {
        return StudioPrimSyncAction.REBUILD_PRIM
    }
    if (nextFlexibleRotationKey != currentFlexibleRotationKey) {
        return StudioPrimSyncAction.REBUILD_PRIM
    }
    if (nextPlanarKey == currentPlanarKey) {
        return StudioPrimSyncAction.MATRIX_ONLY
    }
    if (
        currentPlanarKey != null &&
        nextPlanarKey != null &&
        currentPlanarKey.defaultPlanar == nextPlanarKey.defaultPlanar &&
        currentPlanarKey.explicitPlanarHash == nextPlanarKey.explicitPlanarHash
    ) {
        return StudioPrimSyncAction.UPDATE_PLANAR_UVS_IN_PLACE
    }
    return StudioPrimSyncAction.REBUILD_PRIM
}

/**
 * Synchronizes uploaded Offline Build Studio prims during transform-dirty frames:
 * - Non-planar prims with unchanged [Geometry.mirrorMask] and flexible rotation take the fast
 *   matrix-only path.
 * - Planar prims whose scale changed without a mirror-mask flip or flexible rotation change
 *   re-project UVs from their cached unprojected CPU faces and upload in place via
 *   [updateFaceVertices], falling back to [rebuildSinglePrim] if any face fails vertex-count
 *   validation.
 * - Prims whose [Geometry.mirrorMask], flexible rotation key, or planar face assignment changed
 *   rebuild only that prim.
 */
internal fun <F> syncUploadedStudioPrimsInPlace(
    uploadedPrimsByLocalId: MutableMap<Long, UploadedStudioPrim<F>>,
    getObject: (Long) -> SimObject?,
    worldTransformOf: (SimObject) -> Pair<Vec3, Quat>,
    setEntityTransform: (Int, FloatArray) -> Unit,
    updateFaceVertices: (F, MeshFace) -> Boolean,
    rebuildSinglePrim: (Long, SimObject, Vec3, Quat) -> Unit,
): StudioPrimSyncSummary {
    var matrixOnlyCount = 0
    var planarUpdatedInPlaceCount = 0
    var rebuiltPrimCount = 0
    val localIds = uploadedPrimsByLocalId.keys.toList()
    for (localId in localIds) {
        val entry = uploadedPrimsByLocalId[localId] ?: continue
        val obj = getObject(localId) ?: continue
        val (worldPos, worldRot) = worldTransformOf(obj)
        val nextMirrorMask = PrimGeometryNormalizer.mirrorMask(obj.scale)
        val nextPlanarKey = PlanarUvProjector.cacheKey(obj.textures, obj.scale)
        val nextFlexibleRotationKey = canonicalFlexibleRotationKey(obj.flexible, worldRot)
        when (
            classifyStudioPrimTransformSync(
                currentMirrorMask = entry.mirrorMask,
                currentPlanarKey = entry.planarUvCacheKey,
                nextMirrorMask = nextMirrorMask,
                nextPlanarKey = nextPlanarKey,
                currentFlexibleRotationKey = entry.flexibleRotationKey,
                nextFlexibleRotationKey = nextFlexibleRotationKey,
            )
        ) {
            StudioPrimSyncAction.MATRIX_ONLY -> {
                val transform = composeOfflineStudioPrimTransform(worldPos, worldRot, obj.scale)
                for (face in entry.faces) {
                    setEntityTransform(face.entity, transform)
                }
                matrixOnlyCount++
            }

            StudioPrimSyncAction.UPDATE_PLANAR_UVS_IN_PLACE -> {
                val updatedFaces = ArrayList<Pair<F, MeshFace>>(entry.faces.size)
                var canUpdateInPlace = true
                for (face in entry.faces) {
                    val unprojected = face.unprojectedFace
                    if (unprojected != null) {
                        val projected = PlanarUvProjector.projectFace(unprojected, obj.scale)
                        val _ = updatedFaces.add(face.gpuFace to projected)
                    } else if (PlanarUvProjector.isPlanar(obj.textures?.face(face.faceIndex))) {
                        canUpdateInPlace = false
                        break
                    }
                }
                if (canUpdateInPlace) {
                    for ((gpuFace, projected) in updatedFaces) {
                        if (!updateFaceVertices(gpuFace, projected)) {
                            canUpdateInPlace = false
                            break
                        }
                    }
                }
                if (canUpdateInPlace) {
                    entry.planarUvCacheKey = nextPlanarKey
                    val transform = composeOfflineStudioPrimTransform(worldPos, worldRot, obj.scale)
                    for (face in entry.faces) {
                        setEntityTransform(face.entity, transform)
                    }
                    planarUpdatedInPlaceCount++
                } else {
                    rebuildSinglePrim(localId, obj, worldPos, worldRot)
                    rebuiltPrimCount++
                }
            }

            StudioPrimSyncAction.REBUILD_PRIM -> {
                rebuildSinglePrim(localId, obj, worldPos, worldRot)
                rebuiltPrimCount++
            }
        }
    }
    return StudioPrimSyncSummary(
        matrixOnlyCount = matrixOnlyCount,
        planarUpdatedInPlaceCount = planarUpdatedInPlaceCount,
        rebuiltPrimCount = rebuiltPrimCount,
    )
}

/**
 * Pure-Kotlin upload dispatcher for Offline Build Studio prim faces:
 * - Static prims (`isFlexible == false`) pack all visible non-degenerate faces into a single
 *   consolidated GPU buffer upload via [uploadConsolidated].
 * - Flexible prims (`isFlexible == true`) retain per-face uploads via [uploadPerFace] so
 *   in-place vertex updates via `Geometry.updateVertices` never mutate a shared buffer.
 */
internal fun <F> uploadStudioPrimFaces(
    meshFaces: List<MeshFace>,
    isFlexible: Boolean,
    uploadConsolidated: (List<MeshFace>) -> List<F>,
    uploadPerFace: (MeshFace) -> F,
): List<F> {
    if (meshFaces.isEmpty()) return emptyList()
    return if (isFlexible) {
        meshFaces.map(uploadPerFace)
    } else {
        uploadConsolidated(meshFaces)
    }
}

/**
 * Returns `true` when [gpuFace] owns a dedicated vertex buffer that can safely be rewritten at
 * byte offset 0 by `Geometry.updateVertices`, and `false` for consolidated multi-face slices
 * (`hasSharedBuffer == true`) so callers fall back cleanly to single-prim rebuild.
 */
internal fun canUpdateStudioFaceVerticesInPlace(hasSharedBuffer: Boolean): Boolean = !hasSharedBuffer
