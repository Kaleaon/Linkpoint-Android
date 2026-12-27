package app.linkpoint.viewer.ui

import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import java.util.UUID

/**
 * Clones every prim in [sources] using pre-allocated [idMap] (`sourceLocalId -> newLocalId`),
 * preserving child local transforms and remapping child `parentId` links to their newly allocated
 * parents. Each cloned prim also copies face overrides, local legacy materials, inspect info,
 * and task inventory entries (with fresh item and parent UUIDs).
 *
 * Returns the newly allocated local IDs of all cloned root/detached prims (`parentId == 0L`).
 */
internal fun OfflineBuildStudioState.clonePrimBatch(
    sources: List<SimObject>,
    idMap: Map<Long, Long>,
    rootTransformFor: (SimObject) -> Pair<Vec3, Quat>,
    fullIdFor: (Long) -> UUID = { UUID.randomUUID() },
): List<Long> {
    val newRoots = mutableListOf<Long>()
    for (source in sources) {
        val newLocalId = idMap.getValue(source.localId)
        val newFullId = fullIdFor(newLocalId)
        val isRootInBatch = source.parentId == 0L || source.parentId !in idMap
        val newParentId = if (isRootInBatch) 0L else idMap.getValue(source.parentId)
        val (position, rotation) = if (isRootInBatch) {
            rootTransformFor(source)
        } else {
            source.position to source.rotation
        }
        val cloned = source.copy(
            localId = newLocalId,
            fullId = newFullId,
            parentId = newParentId,
            position = position,
            rotation = rotation,
        )
        scene.putObject(cloned)
        if (isRootInBatch) {
            val _ = newRoots.add(newLocalId)
        }
        scene.overridesFor(source.localId)?.toMap()?.forEach { (face, override) ->
            scene.setLocalFaceOverride(newLocalId, face, override)
        }
        scene.localLegacyMaterialsFor(source.localId)?.toMap()?.forEach { (face, material) ->
            scene.setLocalLegacyMaterial(newLocalId, face, material)
        }
        inspectInfoFor(source.localId)?.let { info ->
            setInspectInfoInternal(newLocalId, info.copy(objectId = newFullId))
        }
        val items = taskInventoryFor(source.localId)
        if (items.isNotEmpty()) {
            setTaskInventoryInternal(
                newLocalId,
                items.map { it.copy(itemId = UUID.randomUUID(), parentId = newFullId) },
            )
        }
    }
    return newRoots
}
