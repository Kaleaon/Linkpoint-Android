package app.linkpoint.viewer.world

import app.linkpoint.core.image.J2kImage
import app.linkpoint.core.scene.LlMesh
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.scene.PlanarUvCacheKey
import app.linkpoint.core.scene.PlanarUvProjector
import app.linkpoint.core.scene.PrimVolume
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.Sculpt
import app.linkpoint.core.scene.SculptKind
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.composeTrsMatrix
import java.util.UUID
import kotlin.math.abs

/**
 * Builds mirrored (and optionally rest-pose flexible-deformed) CPU [MeshFace] geometry for a
 * single offline Build Studio prim before planar UV projection.
 */
internal fun buildOfflineStudioUnprojectedPrimFaces(
    obj: SimObject,
    worldRot: Quat,
    peekMesh: (UUID, String?) -> LlMesh.Decoded? = { _, _ -> null },
    peekSculpt: (UUID) -> J2kImage? = { null },
    sculptGridSize: Int = Sculpt.DEFAULT_MAX_GRID,
): List<MeshFace> {
    val baseFaces: List<MeshFace> = when (val sculpt = obj.sculpt) {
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
    if (baseFaces.isEmpty()) return baseFaces
    val mirrorMask = Geometry.mirrorMask(obj.scale.x, obj.scale.y, obj.scale.z)
    val mirroredFaces = if (mirrorMask == 0) {
        baseFaces
    } else {
        baseFaces.map { Geometry.mirrorFace(it, mirrorMask) }
    }
    val flex = obj.flexible ?: return mirroredFaces
    return mirroredFaces.map { face ->
        val vertexCount = face.vertexCount
        if (vertexCount == 0) {
            face
        } else {
            val outPos = FloatArray(vertexCount * 3)
            val outNormals = FloatArray(vertexCount * 3)
            val _ = flex.deformFaceInto(
                face = face,
                timeSeconds = 0f,
                outPositions = outPos,
                outNormals = outNormals,
                worldRot = worldRot,
            )
            MeshFace(
                faceIndex = face.faceIndex,
                positions = outPos,
                normals = outNormals,
                uvs = face.uvs,
                indices = face.indices,
                skinJoints = face.skinJoints,
                skinWeights = face.skinWeights,
            )
        }
    }
}

/**
 * Builds CPU [MeshFace] geometry for a single offline Build Studio prim using pre-resolved
 * in-memory meshes ([peekMesh]), pre-resolved sculpt maps ([peekSculpt] + [Sculpt.build]), or
 * fallback [PrimVolume.build]. Applies negative-scale mirroring via [Geometry.mirrorFace],
 * optional static rest-pose flexible deformation at `timeSeconds = 0f` via
 * [app.linkpoint.core.scene.FlexibleParams.deformFaceInto], and planar UV projection via
 * [PlanarUvProjector.applyIfNeeded].
 */
internal fun buildOfflineStudioPrimFaces(
    obj: SimObject,
    worldRot: Quat,
    peekMesh: (UUID, String?) -> LlMesh.Decoded? = { _, _ -> null },
    peekSculpt: (UUID) -> J2kImage? = { null },
    sculptGridSize: Int = Sculpt.DEFAULT_MAX_GRID,
): List<MeshFace> {
    val unprojected = buildOfflineStudioUnprojectedPrimFaces(
        obj = obj,
        worldRot = worldRot,
        peekMesh = peekMesh,
        peekSculpt = peekSculpt,
        sculptGridSize = sculptGridSize,
    )
    return PlanarUvProjector.applyIfNeeded(unprojected, obj.scale, obj.textures)
}

/**
 * Composes the Filament world TRS matrix for an Offline Build Studio prim using absolute scale
 * magnitudes. Negative-scale mirroring is baked into unit-space CPU geometry via
 * [Geometry.mirrorFace] so the entity transform determinant stays positive.
 */
internal fun composeOfflineStudioPrimTransform(
    worldPos: Vec3,
    worldRot: Quat,
    scale: Vec3,
): FloatArray = composeTrsMatrix(
    worldPos,
    worldRot,
    abs(scale.x),
    abs(scale.y),
    abs(scale.z),
)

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
 * Per-prim upload metadata retained by [OfflineBuildStudioRenderer] to classify in-place
 * transform updates vs planar UV re-projection vs single-prim mirror rebuilds.
 */
internal class UploadedStudioPrim<F>(
    val localId: Long,
    val mirrorMask: Int,
    var planarUvCacheKey: PlanarUvCacheKey?,
    val faces: List<UploadedStudioPrimFace<F>>,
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
): StudioPrimSyncAction {
    if (nextMirrorMask != currentMirrorMask) {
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
 * - Non-planar prims with unchanged [Geometry.mirrorMask] take the fast matrix-only path.
 * - Planar prims whose scale changed without a mirror-mask flip re-project UVs from their cached
 *   unprojected CPU faces and upload in place via [updateFaceVertices], falling back to
 *   [rebuildSinglePrim] if any face fails vertex-count validation.
 * - Prims whose [Geometry.mirrorMask] or planar face assignment changed rebuild only that prim.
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
        val nextMirrorMask = Geometry.mirrorMask(obj.scale.x, obj.scale.y, obj.scale.z)
        val nextPlanarKey = PlanarUvProjector.cacheKey(obj.textures, obj.scale)
        when (
            classifyStudioPrimTransformSync(
                currentMirrorMask = entry.mirrorMask,
                currentPlanarKey = entry.planarUvCacheKey,
                nextMirrorMask = nextMirrorMask,
                nextPlanarKey = nextPlanarKey,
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
