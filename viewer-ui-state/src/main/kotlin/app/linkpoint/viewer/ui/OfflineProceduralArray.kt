package app.linkpoint.viewer.ui

import app.linkpoint.core.model.PrimPreset
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.LinksetRules
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.ProceduralArraySolver
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.sim.PrimforgeProjectCodec
import app.linkpoint.viewer.host.ViewerResourceBridge
import java.util.UUID

/**
 * Atomically inserts all prims described by [request] into [OfflineBuildStudioState.scene],
 * optionally linking them root-first when [ProceduralArrayCreateRequest.autoLink] is enabled
 * and [LinksetRules] are satisfied, and records a single reversible [OfflineSceneEditKind.CREATE]
 * history entry so one Undo tap reverts the entire generated array.
 */
internal fun OfflineBuildStudioState.commitProceduralArray(
    request: ProceduralArrayCreateRequest,
    onError: (String) -> Unit = {},
): ProceduralArrayCreateResult {
    val instances = request.instances
    if (instances.isEmpty()) {
        val msg = "No instances to generate."
        onError(msg)
        return ProceduralArrayCreateResult(createdLocalIds = emptyList(), errorMessage = msg)
    }
    if (instances.size > ProceduralArraySolver.MAX_ARRAY_PRIMS) {
        val msg = "Cannot generate ${instances.size} prims: maximum batch size is ${ProceduralArraySolver.MAX_ARRAY_PRIMS}."
        onError(msg)
        return ProceduralArrayCreateResult(createdLocalIds = emptyList(), errorMessage = msg)
    }
    if (scene.size + instances.size > PrimforgeProjectCodec.MAX_PRIMS) {
        val msg = "Scene cannot exceed ${PrimforgeProjectCodec.MAX_PRIMS} prims (adding ${instances.size})."
        onError(msg)
        return ProceduralArrayCreateResult(createdLocalIds = emptyList(), errorMessage = msg)
    }

    val sourceObj = request.sourceLocalId?.let { scene.get(it) }?.takeIf { !it.isAvatar }
    val positions = instances.map { it.position }
    val maxSpan = LinksetRules.maxLinkDistanceMeters(positions)
    val shouldLink = request.autoLink &&
        instances.size in 2..LinksetRules.MAX_LINKSET_PRIMS &&
        maxSpan.isFinite() &&
        maxSpan <= LinksetRules.MAX_LINK_DISTANCE_METERS

    val allocatedIds = List(instances.size) { allocateLocalId() }
    val rootId = allocatedIds.first()
    val rootInstance = instances.first()
    val rootPos = rootInstance.position
    val rootRot = rootInstance.rotation.normalized()
    val invRootRot = rootRot.inverse().normalized()

    val createdPrims = ArrayList<SimObject>(instances.size)
    val defaultParams = primParamsForPreset(request.preset)
    val defaultTextures = TextureEntry(
        default = FaceAppearance(
            textureId = FaceAppearance.NULL_ID,
            color = floatArrayOf(0.85f, 0.85f, 0.85f, 1f),
            repeatU = 1f,
            repeatV = 1f,
            glow = 0f,
        ),
        faces = emptyMap(),
    )

    instances.forEachIndexed { idx, instance ->
        val localId = allocatedIds[idx]
        val fullId = UUID(0L, localId)
        val isLinkedChild = shouldLink && idx > 0
        val storedParentId = if (isLinkedChild) rootId else 0L
        val storedPos = if (isLinkedChild) {
            invRootRot.rotate(instance.position - rootPos)
        } else {
            instance.position
        }
        val storedRot = if (isLinkedChild) {
            (invRootRot * instance.rotation.normalized()).normalized()
        } else {
            instance.rotation.normalized()
        }
        val prim = if (sourceObj != null) {
            sourceObj.copy(
                localId = localId,
                fullId = fullId,
                parentId = storedParentId,
                position = storedPos,
                rotation = storedRot,
                scale = instance.scale,
            )
        } else {
            SimObject(
                localId = localId,
                fullId = fullId,
                parentId = storedParentId,
                position = storedPos,
                scale = instance.scale,
                rotation = storedRot,
                params = defaultParams,
                textures = defaultTextures,
            )
        }
        val _ = createdPrims.add(prim)
    }

    val nextSelected = if (shouldLink) listOf(rootId) else allocatedIds
    val committed = if (sourceObj != null) {
        commitClonedPrimsInternal(
            clones = createdPrims.map { OfflineClonedPrimSpec(sourceLocalId = sourceObj.localId, cloned = it) },
            nextSelectedLocalIds = nextSelected,
            label = request.label,
        )
    } else {
        commitMutation(
            kind = OfflineSceneEditKind.CREATE,
            affectedLocalIds = allocatedIds,
            label = request.label,
            beforeObjectsOverride = emptyMap(),
            beforeOverridesOverride = emptyMap(),
            beforeLegacyMaterialsOverride = emptyMap(),
        ) {
            for (prim in createdPrims) {
                scene.putObject(prim)
            }
            updateSelectionInternal(
                nextSelectedLocalIds = nextSelected,
                nextSelectedFaceIndex = OfflineBuildStudioState.ALL_FACES_INDEX,
            )
        }
    }

    return if (committed) {
        ProceduralArrayCreateResult(
            createdLocalIds = allocatedIds,
            linked = shouldLink,
        )
    } else {
        ProceduralArrayCreateResult(
            createdLocalIds = emptyList(),
            errorMessageRes = ViewerResourceBridge.stringResByName(
                "world_build_array_status_commit_failed",
                "Failed to commit generated array.",
            ),
        )
    }
}

private fun primParamsForPreset(preset: PrimPreset): PrimParams = PrimParams(
    pathCurve = preset.pathCurve,
    profileCurve = preset.profileCurve,
    pathScaleX = (200 - preset.pathScaleX) * 0.01f,
    pathScaleY = (200 - preset.pathScaleY) * 0.01f,
)
