package app.linkpoint.viewer.ui

import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.scene.EditableStudioMesh
import app.linkpoint.core.scene.LegacyMaterial
import app.linkpoint.core.scene.MaterialOverride
import app.linkpoint.core.scene.SimObject
import java.util.UUID

internal fun OfflineBuildStudioState.commitMutationImpl(
    kind: OfflineSceneEditKind,
    affectedLocalIds: Collection<Long>,
    label: String?,
    beforeObjectsOverride: Map<Long, SimObject>?,
    beforeOverridesOverride: Map<Long, Map<Int, MaterialOverride>>?,
    beforeLegacyMaterialsOverride: Map<Long, Map<Int, LegacyMaterial>>?,
    mutate: () -> Unit,
): Boolean {
    val idList = LinkedHashSet<Long>(affectedLocalIds).toList()
    if (kind != OfflineSceneEditKind.PERMISSIONS && kind != OfflineSceneEditKind.CREATE) {
        if (idList.any { isPrimLocked(it) }) {
            return false
        }
    }
    val beforeObjects = beforeObjectsOverride ?: idList.mapNotNull { id ->
        scene.get(id)?.let { id to it }
    }.toMap()
    val beforeOverrides = beforeOverridesOverride ?: snapshotOverrides(idList)
    val beforeLegacyMaterials = beforeLegacyMaterialsOverride ?: snapshotLegacyMaterials(idList)
    val beforeInspect = idList.associateWith { inspectInfoMap[it] }
    val beforeContents = idList.associateWith { taskInventoryMap[it].orEmpty() }
    val beforeAllAssetTexts = taskAssetTextMap.toMap()
    val beforeLinkOrder = idList.associateWith { linkOrderMap[it] ?: 0 }
    val beforePrimNames = idList.associateWith { primNameMap[it] }
    val beforeEditableMeshes = idList.associateWith { editableMeshMap[it] }
    val beforeSelected = selectedLocalIds
    val beforeReference = referenceLocalId
    val beforeFace = selectedFaceIndex

    mutate()

    val allIds = LinkedHashSet<Long>(idList)
    val _ = allIds.addAll(beforeObjects.keys)
    val afterObjects = allIds.mapNotNull { id ->
        scene.get(id)?.let { id to it }
    }.toMap()
    val deletedIds = beforeObjects.keys.filter { it !in afterObjects }
    for (id in deletedIds) {
        val _ = inspectInfoMap.remove(id)
        val _ = taskInventoryMap.remove(id)
        val _ = linkOrderMap.remove(id)
        val _ = primNameMap.remove(id)
        val _ = editableMeshMap.remove(id)
        if (subObjectEditLocalId == id) {
            subObjectEditLocalId = null
            selectedSubObjectIds = emptySet()
        }
    }
    val afterOverrides = snapshotOverrides(allIds)
    val afterLegacyMaterials = snapshotLegacyMaterials(allIds)
    val afterInspect = allIds.associateWith { inspectInfoMap[it] }
    val afterContents = allIds.associateWith { taskInventoryMap[it].orEmpty() }
    val beforeTaskAssetTexts = LinkedHashMap<UUID, String?>()
    val afterTaskAssetTexts = LinkedHashMap<UUID, String?>()
    val allAssetKeys = LinkedHashSet<UUID>(beforeAllAssetTexts.keys.size + taskAssetTextMap.size)
    val _ = allAssetKeys.addAll(beforeAllAssetTexts.keys)
    val _ = allAssetKeys.addAll(taskAssetTextMap.keys)
    for (assetId in allAssetKeys) {
        val beforeText = beforeAllAssetTexts[assetId]
        val afterText = taskAssetTextMap[assetId]
        if (beforeText != afterText) {
            beforeTaskAssetTexts[assetId] = beforeText
            afterTaskAssetTexts[assetId] = afterText
        }
    }
    val afterLinkOrder = allIds.associateWith { linkOrderMap[it] ?: 0 }
    val afterPrimNames = allIds.associateWith { primNameMap[it] }
    val afterEditableMeshes = allIds.associateWith { editableMeshMap[it] }

    val changed =
        beforeObjects != afterObjects ||
            beforeOverrides != afterOverrides ||
            beforeLegacyMaterials != afterLegacyMaterials ||
            beforeInspect != afterInspect ||
            beforeContents != afterContents ||
            beforeTaskAssetTexts != afterTaskAssetTexts ||
            beforeLinkOrder != afterLinkOrder ||
            beforePrimNames != afterPrimNames ||
            beforeEditableMeshes != afterEditableMeshes
    if (!changed) return false

    for (id in deletedIds) {
        val _ = committedSnapshots.remove(id)
    }
    for ((id, obj) in afterObjects) {
        committedSnapshots[id] = obj
    }

    recordHistoryEntry(
        kind = kind,
        beforeObjects = beforeObjects,
        afterObjects = afterObjects,
        beforeSelectedLocalIds = beforeSelected,
        afterSelectedLocalIds = selectedLocalIds,
        beforeReferenceLocalId = beforeReference,
        afterReferenceLocalId = referenceLocalId,
        beforeSelectedFaceIndex = beforeFace,
        afterSelectedFaceIndex = selectedFaceIndex,
        label = label,
        beforeOverrides = beforeOverrides,
        afterOverrides = afterOverrides,
        beforeLegacyMaterials = beforeLegacyMaterials,
        afterLegacyMaterials = afterLegacyMaterials,
        beforeInspectInfo = beforeInspect,
        afterInspectInfo = afterInspect,
        beforeTaskInventory = beforeContents,
        afterTaskInventory = afterContents,
        beforeLinkOrder = beforeLinkOrder,
        afterLinkOrder = afterLinkOrder,
        beforePrimNames = beforePrimNames,
        afterPrimNames = afterPrimNames,
        beforeTaskAssetTexts = beforeTaskAssetTexts,
        afterTaskAssetTexts = afterTaskAssetTexts,
        beforeEditableMeshes = beforeEditableMeshes,
        afterEditableMeshes = afterEditableMeshes,
    )
    when (
        classifyOfflineSceneChange(
            beforeObjects = beforeObjects,
            afterObjects = afterObjects,
            beforeOverrides = beforeOverrides,
            afterOverrides = afterOverrides,
            beforeLegacyMaterials = beforeLegacyMaterials,
            afterLegacyMaterials = afterLegacyMaterials,
        )
    ) {
        OfflineBuildStudioState.SceneChangeKind.GEOMETRY -> sceneGeometryVersion++
        OfflineBuildStudioState.SceneChangeKind.TRANSFORM -> sceneTransformVersion++
        OfflineBuildStudioState.SceneChangeKind.NONE -> Unit
    }
    markSceneMutated()
    return true
}

internal fun classifyOfflineSceneChange(
    beforeObjects: Map<Long, SimObject>,
    afterObjects: Map<Long, SimObject>,
    beforeOverrides: Map<Long, Map<Int, MaterialOverride>>,
    afterOverrides: Map<Long, Map<Int, MaterialOverride>>,
    beforeLegacyMaterials: Map<Long, Map<Int, LegacyMaterial>> = emptyMap(),
    afterLegacyMaterials: Map<Long, Map<Int, LegacyMaterial>> = emptyMap(),
): OfflineBuildStudioState.SceneChangeKind {
    if (beforeObjects.keys != afterObjects.keys) {
        return OfflineBuildStudioState.SceneChangeKind.GEOMETRY
    }
    val overrideIds = beforeOverrides.keys + afterOverrides.keys
    if (overrideIds.any { id -> beforeOverrides[id].orEmpty() != afterOverrides[id].orEmpty() }) {
        return OfflineBuildStudioState.SceneChangeKind.GEOMETRY
    }
    val legacyMaterialIds = beforeLegacyMaterials.keys + afterLegacyMaterials.keys
    if (legacyMaterialIds.any { id -> beforeLegacyMaterials[id].orEmpty() != afterLegacyMaterials[id].orEmpty() }) {
        return OfflineBuildStudioState.SceneChangeKind.GEOMETRY
    }
    var transformChanged = false
    for ((id, afterObj) in afterObjects) {
        val beforeObj = beforeObjects[id] ?: return OfflineBuildStudioState.SceneChangeKind.GEOMETRY
        if (beforeObj == afterObj) continue
        val geometryChanged =
            beforeObj.params != afterObj.params ||
                beforeObj.sculpt != afterObj.sculpt ||
                beforeObj.textures != afterObj.textures ||
                beforeObj.materialIds != afterObj.materialIds ||
                beforeObj.mediaEntries != afterObj.mediaEntries ||
                beforeObj.parentId != afterObj.parentId ||
                beforeObj.light != afterObj.light ||
                beforeObj.lightImage != afterObj.lightImage ||
                beforeObj.hasFlexible != afterObj.hasFlexible ||
                beforeObj.flexible != afterObj.flexible ||
                beforeObj.reflectionProbe != afterObj.reflectionProbe ||
                beforeObj.isAnimesh != afterObj.isAnimesh ||
                beforeObj.updateFlags != afterObj.updateFlags
        if (geometryChanged) {
            return OfflineBuildStudioState.SceneChangeKind.GEOMETRY
        }
        if (
            beforeObj.position != afterObj.position ||
            beforeObj.rotation != afterObj.rotation ||
            beforeObj.scale != afterObj.scale
        ) {
            transformChanged = true
        }
    }
    return if (transformChanged) {
        OfflineBuildStudioState.SceneChangeKind.TRANSFORM
    } else {
        OfflineBuildStudioState.SceneChangeKind.NONE
    }
}

internal fun OfflineBuildStudioState.applySceneTransitionImpl(
    targetObjects: Map<Long, SimObject>,
    previousObjects: Map<Long, SimObject>,
    targetOverrides: Map<Long, Map<Int, MaterialOverride>>,
    previousOverrides: Map<Long, Map<Int, MaterialOverride>>,
    targetLegacyMaterials: Map<Long, Map<Int, LegacyMaterial>>,
    previousLegacyMaterials: Map<Long, Map<Int, LegacyMaterial>>,
    targetInspectInfo: Map<Long, ObjectInspectInfo?>,
    targetTaskInventory: Map<Long, List<TaskInventoryItem>>,
    targetLinkOrder: Map<Long, Int>,
    targetPrimNames: Map<Long, String?>,
    targetTaskAssetTexts: Map<UUID, String?> = emptyMap(),
    targetEditableMeshes: Map<Long, EditableStudioMesh?> = emptyMap(),
    targetSelectedLocalIds: List<Long>,
    targetReferenceLocalId: Long?,
    targetSelectedFaceIndex: Int,
) {
    for (id in previousObjects.keys) {
        if (id !in targetObjects) {
            val _ = scene.removeObjectLocal(id)
            val _ = committedSnapshots.remove(id)
            val _ = inspectInfoMap.remove(id)
            val _ = taskInventoryMap.remove(id)
            val _ = linkOrderMap.remove(id)
            val _ = primNameMap.remove(id)
        }
    }
    for ((id, obj) in targetObjects) {
        if (scene.get(id) != null) {
            scene.updateObjectLocal(id) { obj }
        } else {
            scene.putObject(obj)
        }
        committedSnapshots[id] = obj
    }
    val overrideIds = targetOverrides.keys + previousOverrides.keys
    for (id in overrideIds) {
        val prevFaces = previousOverrides[id].orEmpty()
        val targetFaces = targetOverrides[id].orEmpty()
        val allFaces = prevFaces.keys + targetFaces.keys
        for (face in allFaces) {
            scene.setLocalFaceOverride(id, face, targetFaces[face])
        }
    }
    val legacyMaterialIds = targetLegacyMaterials.keys + previousLegacyMaterials.keys
    for (id in legacyMaterialIds) {
        val prevFaces = previousLegacyMaterials[id].orEmpty()
        val targetFaces = targetLegacyMaterials[id].orEmpty()
        val allFaces = prevFaces.keys + targetFaces.keys
        for (face in allFaces) {
            scene.setLocalLegacyMaterial(id, face, targetFaces[face])
        }
    }
    for ((id, info) in targetInspectInfo) {
        if (info == null) {
            val _ = inspectInfoMap.remove(id)
        } else {
            inspectInfoMap[id] = info
        }
    }
    for ((id, items) in targetTaskInventory) {
        if (items.isEmpty()) {
            val _ = taskInventoryMap.remove(id)
        } else {
            taskInventoryMap[id] = items
        }
    }
    for ((id, order) in targetLinkOrder) {
        setLinkOrderInternal(id, order)
    }
    for ((id, name) in targetPrimNames) {
        setPrimNameInternal(id, name)
    }
    for ((assetId, text) in targetTaskAssetTexts) {
        setTaskAssetTextInternal(assetId, text)
    }
    activeSubObjectDragBaseline = null
    if (targetEditableMeshes.isNotEmpty()) {
        for ((id, mesh) in targetEditableMeshes) {
            if (mesh == null) {
                val _ = editableMeshMap.remove(id)
            } else {
                editableMeshMap[id] = mesh
            }
        }
        lastEditedMeshLocalId = if (targetEditableMeshes.size == 1) targetEditableMeshes.keys.first() else null
        editedMeshRevision++
    }
    if (subObjectEditLocalId != null && editableMeshMap[subObjectEditLocalId] == null) {
        subObjectEditLocalId = null
        selectedSubObjectIds = emptySet()
    }
    selectedLocalIds = targetSelectedLocalIds.filter { scene.get(it) != null }
    referenceLocalId = targetReferenceLocalId?.takeIf { scene.get(it) != null }
        ?: scene.snapshot().minByOrNull { it.localId }?.localId
    selectedFaceIndex = targetSelectedFaceIndex
    historyRevision++
    sceneGeometryVersion++
    markSceneMutated()
}
