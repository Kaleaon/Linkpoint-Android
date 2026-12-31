package app.linkpoint.viewer.ui

import app.linkpoint.core.scene.LocalScenePrimMapper
import app.linkpoint.core.sim.PrimforgeProject
import app.linkpoint.core.sim.PrimforgeProjectCodec
import java.util.UUID

/** Result of inserting a compiled [PrimforgeProject] into [OfflineBuildStudioState]. */
data class OfflineFloorplanInsertResult(
    val insertedLocalIds: List<Long>,
    val rootLocalIds: List<Long>,
    val errorMessage: String? = null,
) {
    val isSuccess: Boolean get() = errorMessage == null && insertedLocalIds.isNotEmpty()
}

/**
 * Inserts all prims from [project] into [OfflineBuildStudioState.scene] with freshly allocated
 * local IDs, preserving linkset parent-child relationships, link orders, and prim names, and
 * records a single reversible [OfflineSceneEditKind.CREATE] history entry so one Undo removes
 * the entire inserted floorplan.
 */
fun OfflineBuildStudioState.insertPrimforgeProject(
    project: PrimforgeProject,
    label: String = "Insert Floorplan",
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

    val idRemap = LinkedHashMap<Long, Long>(sourcePrims.size)
    for (prim in sourcePrims) {
        idRemap[prim.localId] = allocateLocalId()
    }

    val allocatedIds = ArrayList<Long>(sourcePrims.size)
    val rootIds = ArrayList<Long>()
    val remappedObjects = ArrayList<app.linkpoint.core.scene.SimObject>(sourcePrims.size)
    val remappedNames = LinkedHashMap<Long, String>(sourcePrims.size)
    val remappedLinkOrders = LinkedHashMap<Long, Int>(sourcePrims.size)

    for (prim in sourcePrims) {
        val newLocalId = idRemap.getValue(prim.localId)
        val newParentId = if (prim.parentId != 0L) idRemap[prim.parentId] ?: 0L else 0L
        val remappedPrim = prim.copy(
            localId = newLocalId,
            fullId = UUID(0L, newLocalId),
            parentId = newParentId,
        )
        val _ = allocatedIds.add(newLocalId)
        if (newParentId == 0L) {
            val _ = rootIds.add(newLocalId)
        }
        val _ = remappedObjects.add(LocalScenePrimMapper.toSimObject(remappedPrim))
        prim.name.takeIf { it.isNotBlank() }?.let { remappedNames[newLocalId] = it }
        if (prim.linkOrder > 0) {
            remappedLinkOrders[newLocalId] = prim.linkOrder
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
