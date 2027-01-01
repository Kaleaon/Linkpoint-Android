package app.linkpoint.viewer.ui

import app.linkpoint.core.scene.EditableStudioMesh
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PrimMesh
import app.linkpoint.core.scene.SubObjectEditMode
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.host.ViewerResourceBridge

internal fun OfflineBuildStudioState.computeActiveSubObjectCentroidWorld(): Vec3? {
    val localId = subObjectEditLocalId ?: return null
    val localCentroid = activeSubObjectCentroidLocal() ?: return null
    val prim = scene.get(localId) ?: return null
    val (worldPos, worldRot) = scene.worldTransform(prim) ?: (prim.position to prim.rotation)
    val scaled = Vec3(
        localCentroid.x * prim.scale.x,
        localCentroid.y * prim.scale.y,
        localCentroid.z * prim.scale.z,
    )
    return worldPos + worldRot.rotate(scaled)
}

internal fun OfflineBuildStudioState.convertToEditableMeshImpl(
    localId: Long,
    resolvedMesh: PrimMesh?,
    isRiggedMesh: Boolean,
    detail: Int,
    enterEditMode: Boolean,
): ConvertEditableMeshResult {
    val prim = scene.get(localId) ?: return ConvertEditableMeshResult.MissingPrim
    if (isPrimLocked(localId)) return ConvertEditableMeshResult.Locked
    editableMeshMap[localId]?.let { existing ->
        if (enterEditMode) {
            val _ = enterSubObjectEditMode(localId)
        }
        return ConvertEditableMeshResult.AlreadyEditable(localId, existing)
    }
    if (isRiggedMesh || prim.isAnimesh || (resolvedMesh != null && EditableStudioMesh.isRigged(resolvedMesh))) {
        return ConvertEditableMeshResult.RiggedUnsupported
    }
    if (PCode.isFoliage(prim.pcode)) {
        return ConvertEditableMeshResult.UnsupportedGeometry(
            reasonRes = ViewerResourceBridge.stringResByName(
                "offline_build_sub_object_unsupported_foliage",
                "Foliage objects cannot be converted to editable meshes.",
            ),
        )
    }
    val editable = try {
        when {
            resolvedMesh != null -> EditableStudioMesh.fromMesh(resolvedMesh, weldCoincidentVertices = false)

            prim.sculpt != null -> {
                return ConvertEditableMeshResult.UnsupportedGeometry(
                    reasonRes = ViewerResourceBridge.stringResByName(
                        "offline_build_sub_object_unsupported_loading",
                        "Mesh or sculpt geometry must finish loading before converting to an editable mesh.",
                    ),
                )
            }

            else -> EditableStudioMesh.fromPrim(prim.params, detail = detail)
        }
    } catch (_: IllegalArgumentException) {
        return ConvertEditableMeshResult.UnsupportedGeometry(
            reasonRes = ViewerResourceBridge.stringResByName(
                "offline_build_sub_object_unsupported_geometry",
                "Unsupported mesh geometry",
            ),
        )
    }
    editableMeshMap[localId] = editable
    recordHistoryEntry(
        kind = OfflineSceneEditKind.SUB_OBJECT_MESH,
        beforeObjects = mapOf(localId to prim),
        afterObjects = mapOf(localId to prim),
        beforeSelectedLocalIds = selectedLocalIds,
        afterSelectedLocalIds = selectedLocalIds,
        beforeReferenceLocalId = referenceLocalId,
        afterReferenceLocalId = referenceLocalId,
        beforeSelectedFaceIndex = selectedFaceIndex,
        afterSelectedFaceIndex = selectedFaceIndex,
        beforeEditableMeshes = mapOf(localId to null),
        afterEditableMeshes = mapOf(localId to editable),
    )
    lastEditedMeshLocalId = localId
    editedMeshRevision++
    sceneGeometryVersion++
    if (enterEditMode) {
        val _ = enterSubObjectEditMode(localId)
    }
    markSceneMutated()
    return ConvertEditableMeshResult.Converted(localId, editable)
}

internal fun OfflineBuildStudioState.enterSubObjectEditModeImpl(localId: Long): Boolean {
    if (isPrimLocked(localId)) return false
    if (scene.get(localId) == null || !editableMeshMap.containsKey(localId)) return false
    if (localId !in selectedLocalIds) {
        updateSelectionInternal(
            nextSelectedLocalIds = listOf(localId),
            nextSelectedFaceIndex = OfflineBuildStudioState.ALL_FACES_INDEX,
        )
    }
    activeSubObjectDragBaseline = null
    subObjectEditLocalId = localId
    selectedSubObjectIds = emptySet()
    return true
}

internal fun OfflineBuildStudioState.exitSubObjectEditModeImpl() {
    if (activeSubObjectDragBaseline != null) {
        cancelSubObjectTranslation()
    }
    selectedSubObjectIds = emptySet()
    subObjectEditLocalId = null
}

internal fun OfflineBuildStudioState.setSubObjectEditModeImpl(mode: SubObjectEditMode) {
    if (subObjectEditMode != mode) {
        if (activeSubObjectDragBaseline != null) {
            cancelSubObjectTranslation()
        }
        _subObjectEditMode = mode
        selectedSubObjectIds = emptySet()
    }
}

internal fun OfflineBuildStudioState.selectSubObjectElementImpl(
    elementId: Int?,
    additive: Boolean,
) {
    if (elementId == null) {
        selectedSubObjectIds = emptySet()
        return
    }
    val mesh = activeEditableMesh() ?: return
    val maxExclusive = when (subObjectEditMode) {
        SubObjectEditMode.VERTEX -> mesh.vertexCount
        SubObjectEditMode.EDGE -> mesh.edgeCount
        SubObjectEditMode.TRIANGLE -> mesh.triangleCount
    }
    if (elementId !in 0 until maxExclusive) return
    selectedSubObjectIds = if (additive) {
        if (elementId in selectedSubObjectIds) {
            selectedSubObjectIds - elementId
        } else {
            selectedSubObjectIds + elementId
        }
    } else {
        setOf(elementId)
    }
}

internal fun OfflineBuildStudioState.applySubObjectTranslationImpl(
    localDelta: Vec3,
    isFinal: Boolean,
): Boolean {
    val localId = subObjectEditLocalId ?: return false
    if (isPrimLocked(localId)) return false
    val currentMesh = editableMeshMap[localId] ?: return false
    if (selectedSubObjectIds.isEmpty()) return false
    if (!localDelta.x.isFinite() || !localDelta.y.isFinite() || !localDelta.z.isFinite()) return false

    val baseline = activeSubObjectDragBaseline?.takeIf { it.first == localId }?.second
        ?: currentMesh.also { activeSubObjectDragBaseline = localId to it }

    val nextMesh = when (subObjectEditMode) {
        SubObjectEditMode.VERTEX -> baseline.translateVertices(selectedSubObjectIds, localDelta)
        SubObjectEditMode.EDGE -> baseline.translateEdges(selectedSubObjectIds, localDelta)
        SubObjectEditMode.TRIANGLE -> baseline.translateTriangles(selectedSubObjectIds, localDelta)
    }
    editableMeshMap[localId] = nextMesh
    lastEditedMeshLocalId = localId
    editedMeshRevision++

    if (isFinal) {
        activeSubObjectDragBaseline = null
        if (nextMesh !== baseline) {
            val prim = scene.get(localId)
            recordHistoryEntry(
                kind = OfflineSceneEditKind.SUB_OBJECT_MESH,
                beforeObjects = prim?.let { mapOf(localId to it) }.orEmpty(),
                afterObjects = prim?.let { mapOf(localId to it) }.orEmpty(),
                beforeSelectedLocalIds = selectedLocalIds,
                afterSelectedLocalIds = selectedLocalIds,
                beforeReferenceLocalId = referenceLocalId,
                afterReferenceLocalId = referenceLocalId,
                beforeSelectedFaceIndex = selectedFaceIndex,
                afterSelectedFaceIndex = selectedFaceIndex,
                beforeEditableMeshes = mapOf(localId to baseline),
                afterEditableMeshes = mapOf(localId to nextMesh),
            )
            markSceneMutated()
        }
    }
    return true
}

internal fun OfflineBuildStudioState.cancelSubObjectTranslationImpl() {
    val (localId, baseline) = activeSubObjectDragBaseline ?: return
    activeSubObjectDragBaseline = null
    if (scene.get(localId) != null && editableMeshMap.containsKey(localId)) {
        editableMeshMap[localId] = baseline
        lastEditedMeshLocalId = localId
        editedMeshRevision++
    }
}
