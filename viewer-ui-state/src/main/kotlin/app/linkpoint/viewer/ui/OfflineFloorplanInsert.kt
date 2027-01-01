package app.linkpoint.viewer.ui

import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.scene.LegacyMaterial
import app.linkpoint.core.scene.LocalScenePrimMapper
import app.linkpoint.core.scene.MaterialOverride
import app.linkpoint.core.scene.PrimAlignSolver
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.resolveLocalScenePrimWorldTransforms
import app.linkpoint.core.sim.LocalScenePrim
import app.linkpoint.core.sim.PrimforgeProject
import app.linkpoint.core.sim.PrimforgeProjectCodec
import java.util.UUID
import kotlin.math.max
import kotlin.math.min

/** Result of inserting a compiled [PrimforgeProject] into [OfflineBuildStudioState]. */
data class OfflineFloorplanInsertResult(
    val insertedLocalIds: List<Long>,
    val rootLocalIds: List<Long>,
    val errorMessage: String? = null,
) {
    val isSuccess: Boolean get() = errorMessage == null && insertedLocalIds.isNotEmpty()
}

private sealed interface FloorplanTranslationResult {
    data class Valid(val offset: Vec3) : FloorplanTranslationResult
    data class Error(val message: String) : FloorplanTranslationResult
}

/**
 * Inserts all prims from [project] into [OfflineBuildStudioState.scene] with freshly allocated
 * local IDs, translating all root prims by a single shared vector centered on [targetOrigin] and
 * clamped inside region bounds while preserving linkset parent-child offsets, link orders, prim
 * names, inspect permissions, task inventory, and per-face materials inside a single reversible
 * [OfflineSceneEditKind.CREATE] history entry.
 */
fun OfflineBuildStudioState.insertPrimforgeProject(
    project: PrimforgeProject,
    label: String = "Insert Floorplan",
    targetOrigin: Vec3 = OfflineBuildStudioState.DEFAULT_SPAWN_ORIGIN,
): OfflineFloorplanInsertResult {
    val sourcePrims = project.prims
    if (sourcePrims.isEmpty()) {
        return OfflineFloorplanInsertResult(
            insertedLocalIds = emptyList(),
            rootLocalIds = emptyList(),
            errorMessage = "Floorplan contains no prims to insert.",
        )
    }
    if (scene.size + sourcePrims.size > PrimforgeProjectCodec.MAX_PRIMS) {
        return OfflineFloorplanInsertResult(
            insertedLocalIds = emptyList(),
            rootLocalIds = emptyList(),
            errorMessage = "Scene cannot exceed ${PrimforgeProjectCodec.MAX_PRIMS} prims (adding ${sourcePrims.size}).",
        )
    }

    val translation = when (val result = computeSharedRootTranslation(sourcePrims, targetOrigin)) {
        is FloorplanTranslationResult.Valid -> result.offset

        is FloorplanTranslationResult.Error -> return OfflineFloorplanInsertResult(
            insertedLocalIds = emptyList(),
            rootLocalIds = emptyList(),
            errorMessage = result.message,
        )
    }

    val idRemap = LinkedHashMap<Long, Long>(sourcePrims.size)
    for (prim in sourcePrims) {
        idRemap[prim.localId] = allocateLocalId()
    }

    val allocatedIds = ArrayList<Long>(sourcePrims.size)
    val rootIds = ArrayList<Long>()
    val remappedObjects = ArrayList<SimObject>(sourcePrims.size)
    val remappedNames = LinkedHashMap<Long, String>(sourcePrims.size)
    val remappedLinkOrders = LinkedHashMap<Long, Int>(sourcePrims.size)
    val remappedInspectInfo = LinkedHashMap<Long, ObjectInspectInfo>(sourcePrims.size)
    val remappedTaskInventory = LinkedHashMap<Long, List<TaskInventoryItem>>()
    val remappedOverrides = LinkedHashMap<Long, Map<Int, MaterialOverride>>()
    val remappedLegacyMaterials = LinkedHashMap<Long, Map<Int, LegacyMaterial>>()

    for (prim in sourcePrims) {
        val newLocalId = idRemap.getValue(prim.localId)
        val newFullId = UUID(0L, newLocalId)
        val newParentId = if (prim.parentId != 0L) idRemap[prim.parentId] ?: 0L else 0L
        val remappedPrim = if (newParentId == 0L) {
            prim.copy(
                localId = newLocalId,
                fullId = newFullId,
                parentId = 0L,
                x = prim.x + translation.x,
                y = prim.y + translation.y,
                z = prim.z + translation.z,
            )
        } else {
            prim.copy(
                localId = newLocalId,
                fullId = newFullId,
                parentId = newParentId,
            )
        }
        val _ = allocatedIds.add(newLocalId)
        if (newParentId == 0L) {
            val _ = rootIds.add(newLocalId)
        }
        val _ = remappedObjects.add(LocalScenePrimMapper.toSimObject(remappedPrim))
        val resolvedName = prim.name.takeIf { it.isNotBlank() }
            ?: prim.inspectInfo?.name?.takeIf { it.isNotBlank() }
        resolvedName?.let { remappedNames[newLocalId] = it }
        if (prim.linkOrder > 0) {
            remappedLinkOrders[newLocalId] = prim.linkOrder
        }
        prim.inspectInfo?.let { info ->
            val infoName = info.name.takeIf { it.isNotBlank() } ?: resolvedName ?: "Object #$newLocalId"
            remappedInspectInfo[newLocalId] = info.copy(
                objectId = newFullId,
                name = infoName,
            )
        }
        if (prim.taskInventory.isNotEmpty()) {
            remappedTaskInventory[newLocalId] = prim.taskInventory.map { item ->
                item.copy(parentId = newFullId)
            }
        }
        if (prim.faceMaterialOverrides.isNotEmpty()) {
            remappedOverrides[newLocalId] = prim.faceMaterialOverrides.toMap()
        }
        if (prim.faceLegacyMaterials.isNotEmpty()) {
            remappedLegacyMaterials[newLocalId] = prim.faceLegacyMaterials.toMap()
        }
    }

    val nextSelected = if (rootIds.isNotEmpty()) rootIds else allocatedIds
    val committed = commitMutation(
        kind = OfflineSceneEditKind.CREATE,
        affectedLocalIds = allocatedIds,
        label = label,
        beforeObjectsOverride = emptyMap(),
        beforeOverridesOverride = emptyMap(),
        beforeLegacyMaterialsOverride = emptyMap(),
    ) {
        for (obj in remappedObjects) {
            scene.putObject(obj)
            setPrimNameInternal(obj.localId, remappedNames[obj.localId])
            setLinkOrderInternal(obj.localId, remappedLinkOrders[obj.localId] ?: 0)
            val info = remappedInspectInfo[obj.localId] ?: createInitialInspectInfo(obj)
            setInspectInfoInternal(obj.localId, info)
            remappedTaskInventory[obj.localId]?.let { items ->
                setTaskInventoryInternal(obj.localId, items)
            }
            remappedOverrides[obj.localId]?.forEach { (faceIndex, override) ->
                scene.setLocalFaceOverride(obj.localId, faceIndex, override)
            }
            remappedLegacyMaterials[obj.localId]?.forEach { (faceIndex, material) ->
                scene.setLocalLegacyMaterial(obj.localId, faceIndex, material)
            }
        }
        updateSelectionInternal(
            nextSelectedLocalIds = nextSelected,
            nextReferenceLocalId = nextSelected.firstOrNull(),
            nextSelectedFaceIndex = OfflineBuildStudioState.ALL_FACES_INDEX,
        )
    }

    return if (committed) {
        OfflineFloorplanInsertResult(
            insertedLocalIds = allocatedIds,
            rootLocalIds = rootIds,
        )
    } else {
        OfflineFloorplanInsertResult(
            insertedLocalIds = emptyList(),
            rootLocalIds = emptyList(),
            errorMessage = "Failed to insert floorplan into offline scene.",
        )
    }
}

private fun computeSharedRootTranslation(
    sourcePrims: List<LocalScenePrim>,
    targetOrigin: Vec3,
): FloorplanTranslationResult {
    val sourceIds = HashSet<Long>(sourcePrims.size)
    for (prim in sourcePrims) {
        if (!prim.x.isFinite() || !prim.y.isFinite() || !prim.z.isFinite()) {
            return FloorplanTranslationResult.Error("Floorplan contains prims with non-finite coordinates.")
        }
        val _ = sourceIds.add(prim.localId)
    }

    val worldTransforms = resolveLocalScenePrimWorldTransforms(sourcePrims)
    var minWorldX = Float.POSITIVE_INFINITY
    var maxWorldX = Float.NEGATIVE_INFINITY
    var minWorldY = Float.POSITIVE_INFINITY
    var maxWorldY = Float.NEGATIVE_INFINITY
    var minWorldZ = Float.POSITIVE_INFINITY
    var maxWorldZ = Float.NEGATIVE_INFINITY
    for (transform in worldTransforms.values) {
        val pos = transform.position
        if (!pos.x.isFinite() || !pos.y.isFinite() || !pos.z.isFinite()) {
            return FloorplanTranslationResult.Error("Floorplan contains prims with non-finite world coordinates.")
        }
        minWorldX = min(minWorldX, pos.x)
        maxWorldX = max(maxWorldX, pos.x)
        minWorldY = min(minWorldY, pos.y)
        maxWorldY = max(maxWorldY, pos.y)
        minWorldZ = min(minWorldZ, pos.z)
        maxWorldZ = max(maxWorldZ, pos.z)
    }

    val rootPrims = sourcePrims.filter { it.parentId == 0L || it.parentId !in sourceIds }
    val boundsRoots = if (rootPrims.isNotEmpty()) rootPrims else sourcePrims
    var minRootX = Float.POSITIVE_INFINITY
    var maxRootX = Float.NEGATIVE_INFINITY
    var minRootY = Float.POSITIVE_INFINITY
    var maxRootY = Float.NEGATIVE_INFINITY
    var minRootZ = Float.POSITIVE_INFINITY
    var maxRootZ = Float.NEGATIVE_INFINITY
    for (root in boundsRoots) {
        minRootX = min(minRootX, root.x)
        maxRootX = max(maxRootX, root.x)
        minRootY = min(minRootY, root.y)
        maxRootY = max(maxRootY, root.y)
        minRootZ = min(minRootZ, root.z)
        maxRootZ = max(maxRootZ, root.z)
    }

    val maxRegionX = PrimAlignSolver.DEFAULT_REGION_SIZE_X
    val maxRegionY = PrimAlignSolver.DEFAULT_REGION_SIZE_Y
    val maxRegionZ = PrimAlignSolver.DEFAULT_MAX_REGION_Z
    val minDx = -minRootX
    val maxDx = maxRegionX - maxRootX
    val minDy = -minRootY
    val maxDy = maxRegionY - maxRootY
    val minDz = -minRootZ
    val maxDz = maxRegionZ - maxRootZ

    if (
        (maxRootX - minRootX) > maxRegionX ||
        (maxWorldX - minWorldX) > maxRegionX ||
        minDx > maxDx ||
        (maxRootY - minRootY) > maxRegionY ||
        (maxWorldY - minWorldY) > maxRegionY ||
        minDy > maxDy
    ) {
        return FloorplanTranslationResult.Error(
            "Floorplan bounding span exceeds the ${maxRegionX.toInt()}m x ${maxRegionY.toInt()}m region bounds.",
        )
    }
    if ((maxRootZ - minRootZ) > maxRegionZ || (maxWorldZ - minWorldZ) > maxRegionZ || minDz > maxDz) {
        return FloorplanTranslationResult.Error(
            "Floorplan height span exceeds the ${maxRegionZ.toInt()}m region altitude limit.",
        )
    }

    val resolvedTargetX = if (targetOrigin.x.isFinite()) targetOrigin.x else OfflineBuildStudioState.DEFAULT_ORIGIN_X
    val resolvedTargetY = if (targetOrigin.y.isFinite()) targetOrigin.y else OfflineBuildStudioState.DEFAULT_ORIGIN_Y
    val resolvedTargetZ = if (targetOrigin.z.isFinite()) targetOrigin.z else OfflineBuildStudioState.DEFAULT_ORIGIN_Z

    val centerX = (minWorldX + maxWorldX) * 0.5f
    val centerY = (minWorldY + maxWorldY) * 0.5f
    val centerZ = (minWorldZ + maxWorldZ) * 0.5f

    return FloorplanTranslationResult.Valid(
        Vec3(
            x = (resolvedTargetX - centerX).coerceIn(minDx, maxDx),
            y = (resolvedTargetY - centerY).coerceIn(minDy, maxDy),
            z = (resolvedTargetZ - centerZ).coerceIn(minDz, maxDz),
        ),
    )
}
