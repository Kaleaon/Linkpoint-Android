package app.linkpoint.viewer.world

import app.linkpoint.core.scene.FrustumCuller
import app.linkpoint.core.scene.LlMesh
import app.linkpoint.core.scene.MeshSkinner
import app.linkpoint.viewer.world.shared.BackgroundGeometryWorker
import app.linkpoint.viewer.world.shared.GeometryBuildSpec
import app.linkpoint.viewer.world.shared.SecondaryPassVisibilityVolumes
import app.linkpoint.viewer.world.shared.SharedGeometryKey
import java.util.UUID

/**
 * Conservative bounding sphere radius (meters) for an avatar's rigged attachments, matching
 * [app.linkpoint.viewer.world.shared.SharedAvatarPoseCoordinator]'s frustum sphere heuristic so
 * off-screen attachments cull safely without popping at screen edges.
 */
internal fun conservativeAvatarCullRadius(avatarScaleZ: Float): Float = (avatarScaleZ.coerceIn(0.8f, 4.0f) * 1.25f).coerceAtLeast(1.8f)

/**
 * Visibility gate for rigged attachment and Animesh reskinning.
 *
 * Self-avatar attachments are exempt from main-frustum culling so shadows and reflections stay
 * synchronized with the live self pose. Remote attachments and Animesh are admitted when they
 * intersect the main camera frustum or any active secondary-pass visibility volume.
 */
internal fun shouldReskinRiggedInFrustum(
    frustumCuller: FrustumCuller?,
    cx: Float,
    cy: Float,
    cz: Float,
    radius: Float,
    isSelf: Boolean = false,
    secondaryVisibility: SecondaryPassVisibilityVolumes? = null,
): Boolean {
    if (isSelf) return true
    if (frustumCuller == null || frustumCuller.intersectsSphere(cx, cy, cz, radius)) return true
    return secondaryVisibility != null && secondaryVisibility.intersectsAny(cx, cy, cz, radius)
}

internal class ResolvedGpuRiggedMesh<F>(
    val faces: List<F>,
    val activeJointIndices: IntArray?,
    val jointBounds: MeshSkinner.JointBounds?,
    val boneCount: Int,
)

internal fun gpuRiggedMeshSharedKey(
    assetId: UUID,
    lod: String,
    skinJointCount: Int,
    maxBones: Int,
): SharedGeometryKey.RiggedMesh = SharedGeometryKey.RiggedMesh(
    assetId = assetId,
    lod = lod,
    maxBoneIndex = (skinJointCount - 1).coerceIn(0, maxBones),
    maxBonesLimit = maxBones,
    meshLevelCompacted = true,
)

internal fun hasFailedGpuRiggedMesh(
    assetId: UUID,
    lod: String,
    skinJointCount: Int,
    maxBones: Int,
    geometryWorker: BackgroundGeometryWorker,
): Boolean {
    if (skinJointCount <= 0 || maxBones <= 0) return false
    return geometryWorker.hasFailedRiggedMesh(
        gpuRiggedMeshSharedKey(
            assetId = assetId,
            lod = lod,
            skinJointCount = skinJointCount,
            maxBones = maxBones,
        ),
    )
}

/**
 * Look up a GPU-skinned rigged mesh in [riggedMeshCache] without running [MeshSkinner.compactMeshJoints]
 * on the render thread. On cache misses, enqueue an asynchronous [GeometryBuildSpec.RiggedMesh] build
 * onto [geometryWorker], register [ownerAvatarLocalId] in [pendingRiggedAttachmentOwners] so
 * `avatarRevealCoordinator` holds premature reveal, and trigger [onRequestFollowUpSync].
 *
 * When [geometryWorker] has already reported GPU preparation failure for the mesh's
 * [SharedGeometryKey.RiggedMesh], invokes [onGpuSkinningFailed] and returns `null` without
 * re-enqueuing, marking [ownerAvatarLocalId] pending, or requesting a follow-up sync.
 */
internal fun <F> resolveOrEnqueueGpuRiggedMesh(
    assetId: UUID,
    lod: String,
    decoded: LlMesh.Decoded,
    skinJointCount: Int,
    maxBones: Int,
    distanceSq: Float,
    localId: Long,
    ownerAvatarLocalId: Long?,
    includeCpuFaces: Boolean,
    riggedMeshCache: BoundedGpuGeometryCache<RiggedMeshCacheKey, F>,
    riggedCompactedActiveJoints: MutableMap<RiggedMeshCacheKey, IntArray>,
    riggedCompactedJointBounds: MutableMap<RiggedMeshCacheKey, MeshSkinner.JointBounds>,
    geometryWorker: BackgroundGeometryWorker,
    pendingRiggedAttachmentOwners: MutableSet<Long>,
    onRequestFollowUpSync: () -> Unit,
    onGpuSkinningFailed: (() -> Unit)? = null,
): ResolvedGpuRiggedMesh<F>? {
    if (skinJointCount <= 0 || maxBones <= 0 || decoded.faces.isEmpty()) return null
    val rawMaxIdx = (skinJointCount - 1).coerceIn(0, maxBones)
    val compactedKey = RiggedMeshCacheKey(
        assetId = assetId,
        lod = lod,
        maxBoneIndex = rawMaxIdx,
        maxBonesLimit = maxBones,
        meshLevelCompacted = true,
    )
    val cachedCompactedFaces = riggedMeshCache[compactedKey]
    val cachedCompactedJoints = riggedCompactedActiveJoints[compactedKey]
    if (cachedCompactedFaces != null && cachedCompactedJoints != null) {
        val jointBounds = riggedCompactedJointBounds[compactedKey]
            ?: decoded.jointBounds?.let { jb ->
                MeshSkinner.remapJointBounds(jb, cachedCompactedJoints).also {
                    riggedCompactedJointBounds[compactedKey] = it
                }
            }
        return ResolvedGpuRiggedMesh(
            faces = cachedCompactedFaces,
            activeJointIndices = cachedCompactedJoints,
            jointBounds = jointBounds,
            boneCount = cachedCompactedJoints.size,
        )
    }

    val uncompactedKey = RiggedMeshCacheKey(
        assetId = assetId,
        lod = lod,
        maxBoneIndex = rawMaxIdx,
        maxBonesLimit = maxBones,
        meshLevelCompacted = false,
    )
    val cachedUncompactedFaces = riggedMeshCache[uncompactedKey]
    if (cachedUncompactedFaces != null && skinJointCount in 1..maxBones) {
        return ResolvedGpuRiggedMesh(
            faces = cachedUncompactedFaces,
            activeJointIndices = null,
            jointBounds = decoded.jointBounds,
            boneCount = skinJointCount,
        )
    }

    val sharedKey = gpuRiggedMeshSharedKey(
        assetId = assetId,
        lod = lod,
        skinJointCount = skinJointCount,
        maxBones = maxBones,
    )
    if (geometryWorker.hasFailedRiggedMesh(sharedKey)) {
        onGpuSkinningFailed?.invoke()
        return null
    }
    val _ = geometryWorker.enqueue(
        key = sharedKey,
        spec = GeometryBuildSpec.RiggedMesh(
            rawFaces = decoded.faces,
            skinJointCount = skinJointCount,
            maxBones = maxBones,
            compactJoints = true,
            jointBounds = decoded.jointBounds,
        ),
        distanceSq = distanceSq,
        localId = localId,
        includeCpuFaces = includeCpuFaces,
    )
    if (ownerAvatarLocalId != null) {
        val _ = pendingRiggedAttachmentOwners.add(ownerAvatarLocalId)
    }
    onRequestFollowUpSync()
    return null
}
