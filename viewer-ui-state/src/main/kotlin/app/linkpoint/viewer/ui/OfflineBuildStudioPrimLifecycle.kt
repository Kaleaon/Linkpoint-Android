package app.linkpoint.viewer.ui

import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.PrimPreset
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.scene.BuildTransformGridSolver
import app.linkpoint.core.scene.EditableStudioMesh
import app.linkpoint.core.scene.FoliageMeshGenerator
import app.linkpoint.core.scene.LegacyMaterial
import app.linkpoint.core.scene.LinksetRules
import app.linkpoint.core.scene.MaterialOverride
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.Vec3
import java.util.UUID

internal fun OfflineBuildStudioState.createPrimFromPresetImpl(
    preset: PrimPreset,
    position: Vec3?,
    scale: Vec3,
): SimObject {
    val localId = allocateLocalId()
    val (finalPosition, finalScale) = resolveSpawnPositionAndScale(localId, position, scale)
    val prim = SimObject(
        localId = localId,
        fullId = UUID(0L, localId),
        position = finalPosition,
        scale = finalScale,
        rotation = Quat.IDENTITY,
        params = PrimParams(
            pathCurve = preset.pathCurve,
            profileCurve = preset.profileCurve,
            pathScaleX = (200 - preset.pathScaleX) * 0.01f,
            pathScaleY = (200 - preset.pathScaleY) * 0.01f,
        ),
        textures = TextureEntry(
            default = OfflineBuildStudioState.defaultFaceAppearance(),
            faces = emptyMap(),
        ),
    )
    return registerCreatedObject(prim = prim, historyLabel = preset.label)
}

internal fun OfflineBuildStudioState.createFoliageImpl(
    pcode: Int,
    speciesId: Int,
    position: Vec3?,
    scale: Vec3?,
): SimObject {
    require(PCode.isFoliage(pcode)) { "Expected foliage PCode (TREE/NEW_TREE/GRASS), got $pcode" }
    val isGrass = PCode.isGrass(pcode)
    val wirePcode = if (isGrass) PCode.GRASS else PCode.TREE
    val resolvedSpecies = FoliageMeshGenerator.normalizedSpeciesId(wirePcode, speciesId)
    val speciesLabel = if (isGrass) {
        FoliageMeshGenerator.grassSpecies(resolvedSpecies).name
    } else {
        FoliageMeshGenerator.treeSpecies(resolvedSpecies).name
    }
    val localId = allocateLocalId()
    val defaultScale = if (isGrass) {
        OfflineBuildStudioState.DEFAULT_GRASS_SCALE
    } else {
        OfflineBuildStudioState.DEFAULT_TREE_SCALE
    }
    val (finalPosition, finalScale) = resolveSpawnPositionAndScale(localId, position, scale ?: defaultScale)
    val foliage = SimObject(
        localId = localId,
        fullId = UUID(0L, localId),
        pcode = wirePcode,
        treeSpecies = resolvedSpecies,
        position = finalPosition,
        scale = finalScale,
        rotation = Quat.IDENTITY,
    )
    return registerCreatedObject(prim = foliage, historyLabel = speciesLabel)
}

internal fun OfflineBuildStudioState.createPrimImpl(
    preset: OfflinePrimShapePreset,
    position: Vec3?,
    scale: Vec3,
): SimObject {
    val localId = allocateLocalId()
    val (finalPosition, finalScale) = resolveSpawnPositionAndScale(localId, position, scale)
    val prim = SimObject(
        localId = localId,
        fullId = UUID(0L, localId),
        position = finalPosition,
        scale = finalScale,
        rotation = Quat.IDENTITY,
        params = PrimParams(
            pathCurve = preset.pathCurve,
            profileCurve = preset.profileCurve,
        ),
        textures = TextureEntry(
            default = OfflineBuildStudioState.defaultFaceAppearance(),
            faces = emptyMap(),
        ),
    )
    return registerCreatedObject(prim = prim, historyLabel = null)
}

private fun OfflineBuildStudioState.resolveSpawnPositionAndScale(
    localId: Long,
    position: Vec3?,
    scale: Vec3,
): Pair<Vec3, Vec3> {
    val index = (localId - OfflineBuildStudioState.FIRST_LOCAL_ID).toInt()
    val rawPosition = position ?: Vec3(
        x = OfflineBuildStudioState.DEFAULT_ORIGIN_X + (index % 8) * OfflineBuildStudioState.DEFAULT_SPAWN_SPACING,
        y = OfflineBuildStudioState.DEFAULT_ORIGIN_Y + (index / 8) * OfflineBuildStudioState.DEFAULT_SPAWN_SPACING,
        z = OfflineBuildStudioState.DEFAULT_ORIGIN_Z,
    )
    val finalPosition = if (gridSettings.snapEnabled) {
        BuildTransformGridSolver.snapVec3(rawPosition, gridSettings)
    } else {
        rawPosition
    }
    val finalScale = BuildTransformGridSolver.snapSize(scale, gridSettings)
    return finalPosition to finalScale
}

private fun OfflineBuildStudioState.registerCreatedObject(
    prim: SimObject,
    historyLabel: String?,
): SimObject {
    val localId = prim.localId
    val beforeSelected = selectedLocalIds
    val beforeReference = referenceLocalId
    val beforeFaceIndex = selectedFaceIndex
    scene.putObject(prim)
    val storedObj = scene.get(localId) ?: prim
    committedSnapshots[localId] = storedObj
    val createdInspectInfo = createInitialInspectInfo(storedObj)
    inspectInfoMap[localId] = createdInspectInfo
    updateSelectionInternal(
        nextSelectedLocalIds = listOf(localId),
        nextReferenceLocalId = referenceLocalId ?: localId,
        nextSelectedFaceIndex = OfflineBuildStudioState.ALL_FACES_INDEX,
    )
    recordHistoryEntry(
        kind = OfflineSceneEditKind.CREATE,
        beforeObjects = emptyMap(),
        afterObjects = mapOf(localId to storedObj),
        beforeSelectedLocalIds = beforeSelected,
        afterSelectedLocalIds = selectedLocalIds,
        beforeReferenceLocalId = beforeReference,
        afterReferenceLocalId = referenceLocalId,
        beforeSelectedFaceIndex = beforeFaceIndex,
        afterSelectedFaceIndex = selectedFaceIndex,
        label = historyLabel,
        beforeInspectInfo = mapOf(localId to null),
        afterInspectInfo = mapOf(localId to createdInspectInfo),
    )
    sceneGeometryVersion++
    markSceneMutated()
    return storedObj
}

internal fun OfflineBuildStudioState.deleteSelectedPrimsWithResultImpl(): OfflineDeleteSelectionResult {
    if (selectedLocalIds.isEmpty()) return OfflineDeleteSelectionResult(deletedCount = 0, skippedLockedCount = 0)
    val beforeSelected = selectedLocalIds
    val beforeReference = referenceLocalId
    val beforeFaceIndex = selectedFaceIndex
    val beforeSnapshot = scene.snapshot().associateBy { it.localId }
    val toDeleteSet = LinkedHashSet<Long>()
    var skippedLockedCount = 0
    for (seedId in selectedLocalIds.distinct()) {
        if (seedId !in beforeSnapshot) continue
        val descendants = LinksetRules.collectTransitiveDescendants(
            seedIds = listOf(seedId),
            objects = beforeSnapshot.values,
            includeSeeds = true,
        )
        if (descendants.any { isPrimLocked(it) }) {
            skippedLockedCount++
            continue
        }
        val _ = toDeleteSet.addAll(descendants)
    }
    if (toDeleteSet.isEmpty()) {
        return OfflineDeleteSelectionResult(deletedCount = 0, skippedLockedCount = skippedLockedCount)
    }
    val beforeOverridesAll = snapshotOverrides(beforeSnapshot.keys)
    val beforeLegacyMaterialsAll = snapshotLegacyMaterials(beforeSnapshot.keys)
    var removed = 0
    for (id in toDeleteSet) {
        if (scene.removeObjectLocal(id)) {
            removed++
        }
    }
    if (removed > 0) {
        val remaining = scene.snapshot().sortedBy { it.localId }
        val remainingIds = remaining.mapTo(HashSet(remaining.size)) { it.localId }
        val removedObjects = LinkedHashMap<Long, SimObject>()
        val removedOverrides = LinkedHashMap<Long, Map<Int, MaterialOverride>>()
        val removedLegacyMaterials = LinkedHashMap<Long, Map<Int, LegacyMaterial>>()
        val removedInspectInfo = LinkedHashMap<Long, ObjectInspectInfo?>()
        val removedTaskInventory = LinkedHashMap<Long, List<TaskInventoryItem>>()
        val removedLinkOrder = LinkedHashMap<Long, Int>()
        val removedPrimNames = LinkedHashMap<Long, String?>()
        val removedEditableMeshes = LinkedHashMap<Long, EditableStudioMesh?>()
        for ((id, obj) in beforeSnapshot) {
            if (id !in remainingIds) {
                removedObjects[id] = obj
                removedOverrides[id] = beforeOverridesAll[id].orEmpty()
                removedLegacyMaterials[id] = beforeLegacyMaterialsAll[id].orEmpty()
                removedInspectInfo[id] = inspectInfoMap.remove(id)
                removedTaskInventory[id] = taskInventoryMap.remove(id).orEmpty()
                removedLinkOrder[id] = linkOrderMap.remove(id) ?: 0
                removedPrimNames[id] = primNameMap.remove(id)
                removedEditableMeshes[id] = editableMeshMap.remove(id)
                val _ = committedSnapshots.remove(id)
            }
        }
        val remainingSelected = beforeSelected.filter { it in remainingIds }
        val nextSelected = remainingSelected.ifEmpty {
            remaining.lastOrNull()?.let { listOf(it.localId) } ?: emptyList()
        }
        val nextReference = if (referenceLocalId != null && scene.get(referenceLocalId!!) == null) {
            remaining.firstOrNull()?.localId
        } else {
            referenceLocalId
        }
        updateSelectionInternal(
            nextSelectedLocalIds = nextSelected,
            nextReferenceLocalId = nextReference,
            nextSelectedFaceIndex = OfflineBuildStudioState.ALL_FACES_INDEX,
        )
        recordHistoryEntry(
            kind = OfflineSceneEditKind.DELETE,
            beforeObjects = removedObjects,
            afterObjects = emptyMap(),
            beforeSelectedLocalIds = beforeSelected,
            afterSelectedLocalIds = selectedLocalIds,
            beforeReferenceLocalId = beforeReference,
            afterReferenceLocalId = referenceLocalId,
            beforeSelectedFaceIndex = beforeFaceIndex,
            afterSelectedFaceIndex = selectedFaceIndex,
            beforeOverrides = removedOverrides,
            afterOverrides = emptyMap(),
            beforeLegacyMaterials = removedLegacyMaterials,
            afterLegacyMaterials = emptyMap(),
            beforeInspectInfo = removedInspectInfo,
            afterInspectInfo = removedObjects.keys.associateWith { null },
            beforeTaskInventory = removedTaskInventory,
            afterTaskInventory = removedObjects.keys.associateWith { emptyList() },
            beforeLinkOrder = removedLinkOrder,
            afterLinkOrder = removedObjects.keys.associateWith { 0 },
            beforePrimNames = removedPrimNames,
            afterPrimNames = removedObjects.keys.associateWith { null },
            beforeEditableMeshes = removedEditableMeshes,
            afterEditableMeshes = removedObjects.keys.associateWith { null },
        )
        sceneGeometryVersion++
        markSceneMutated()
        return OfflineDeleteSelectionResult(
            deletedCount = removedObjects.size,
            skippedLockedCount = skippedLockedCount,
        )
    }
    return OfflineDeleteSelectionResult(deletedCount = 0, skippedLockedCount = skippedLockedCount)
}
