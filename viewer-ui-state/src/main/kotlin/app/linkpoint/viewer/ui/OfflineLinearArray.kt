package app.linkpoint.viewer.ui

import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.scene.EditableStudioMesh
import app.linkpoint.core.scene.LegacyMaterial
import app.linkpoint.core.scene.MaterialOverride
import app.linkpoint.core.scene.PrimAlignSolver
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.sim.PrimforgeProjectCodec
import java.util.UUID

// Bound the size of a single synchronous edit and its undo snapshot on mobile.
private const val MAX_NEW_PARTS = 512

internal data class OfflineClonedPrimSpec(
    val sourceLocalId: Long,
    val cloned: SimObject,
)

/**
 * Inserts [clones] into [OfflineBuildStudioState.scene] while copying face overrides, local
 * legacy materials, [ObjectInspectInfo], [TaskInventoryItem] entries (with fresh item and
 * parent UUIDs), and immutable [EditableStudioMesh] references inside a single atomic
 * [OfflineSceneEditKind.CREATE] mutation.
 */
internal fun OfflineBuildStudioState.commitClonedPrimsInternal(
    clones: List<OfflineClonedPrimSpec>,
    nextSelectedLocalIds: List<Long>,
    label: String? = null,
): Boolean {
    if (clones.isEmpty()) return false
    val clonedOverrides = HashMap<Long, Map<Int, MaterialOverride>>()
    val clonedLegacy = HashMap<Long, Map<Int, LegacyMaterial>>()
    val clonedInspect = HashMap<Long, ObjectInspectInfo>()
    val clonedInventory = HashMap<Long, List<TaskInventoryItem>>()
    val clonedLinkOrders = HashMap<Long, Int>()
    val clonedPrimNames = HashMap<Long, String>()
    val clonedEditableMeshes = HashMap<Long, EditableStudioMesh>()

    for ((sourceLocalId, cloned) in clones) {
        val newId = cloned.localId
        val fullId = cloned.fullId ?: UUID(0L, newId)
        scene.overridesFor(sourceLocalId)?.toMap()?.takeIf { it.isNotEmpty() }?.let {
            clonedOverrides[newId] = it
        }
        scene.localLegacyMaterialsFor(sourceLocalId)?.toMap()?.takeIf { it.isNotEmpty() }?.let {
            clonedLegacy[newId] = it
        }
        inspectInfoFor(sourceLocalId)?.let { info ->
            clonedInspect[newId] = info.copy(objectId = fullId)
        }
        val items = taskInventoryFor(sourceLocalId)
        if (items.isNotEmpty()) {
            clonedInventory[newId] = items.map {
                it.copy(itemId = UUID.randomUUID(), parentId = fullId)
            }
        }
        val sourceLinkOrder = linkOrderFor(sourceLocalId)
        if (sourceLinkOrder > 0) {
            clonedLinkOrders[newId] = sourceLinkOrder
        }
        primNameFor(sourceLocalId)?.let { clonedPrimNames[newId] = it }
        peekEditableMesh(sourceLocalId)?.let { clonedEditableMeshes[newId] = it }
    }

    val allNewIds = clones.map { it.cloned.localId }
    return commitMutation(
        kind = OfflineSceneEditKind.CREATE,
        affectedLocalIds = allNewIds,
        label = label,
        beforeObjectsOverride = emptyMap(),
        beforeOverridesOverride = emptyMap(),
        beforeLegacyMaterialsOverride = emptyMap(),
    ) {
        for ((_, obj) in clones) {
            scene.putObject(obj)
        }
        for ((newId, overrides) in clonedOverrides) {
            for ((face, ov) in overrides) {
                scene.setLocalFaceOverride(newId, face, ov)
            }
        }
        for ((newId, legacy) in clonedLegacy) {
            for ((face, mat) in legacy) {
                scene.setLocalLegacyMaterial(newId, face, mat)
            }
        }
        for ((newId, info) in clonedInspect) {
            setInspectInfoInternal(newId, info)
        }
        for ((newId, inv) in clonedInventory) {
            setTaskInventoryInternal(newId, inv)
        }
        for ((newId, order) in clonedLinkOrders) {
            setLinkOrderInternal(newId, order)
        }
        for ((newId, name) in clonedPrimNames) {
            setPrimNameInternal(newId, name)
        }
        for ((newId, mesh) in clonedEditableMeshes) {
            setEditableMeshInternal(newId, mesh)
        }
        updateSelectionInternal(
            nextSelectedLocalIds = nextSelectedLocalIds,
            nextSelectedFaceIndex = OfflineBuildStudioState.ALL_FACES_INDEX,
        )
    }
}

private fun Vec3.insideRegion(): Boolean = x in 0f..PrimAlignSolver.DEFAULT_REGION_SIZE_X &&
    y in 0f..PrimAlignSolver.DEFAULT_REGION_SIZE_Y &&
    z in 0f..PrimAlignSolver.DEFAULT_MAX_REGION_Z

/** Reject the entire array instead of clamping individual copies and collapsing the spacing. */
private fun OfflineBuildStudioState.arraySources(copies: Int, step: Vec3): List<SimObject>? {
    if (copies !in 1..64 || step.length() < 0.001f) return null
    val roots = promotedSelectedRoots()
    val limit = minOf(MAX_NEW_PARTS, PrimforgeProjectCodec.MAX_PRIMS - scene.size) / copies
    if (roots.isEmpty() || roots.size > limit) return null
    val parts = mutableListOf<SimObject>()
    for (root in roots) {
        if (root.parentId != 0L || !root.position.insideRegion() ||
            !(root.position + step * copies.toFloat()).insideRegion()
        ) {
            return null
        }
        val _ = parts.addAll(scene.linksetMembers(root))
        if (parts.size > limit) return null
    }
    return parts.takeIf { it.isNotEmpty() }
}

fun OfflineBuildStudioState.arrayPartCount(copies: Int, step: Vec3): Int = (arraySources(copies, step)?.size ?: 0) * copies

/** Step is in world metres. Child transforms stay local to their newly allocated parents. */
fun OfflineBuildStudioState.createLinearArray(copies: Int, step: Vec3): Boolean {
    val sources = arraySources(copies, step) ?: return false
    val batches = List(copies) { sources.associate { it.localId to allocateLocalId() } }
    val clones = ArrayList<OfflineClonedPrimSpec>(sources.size * copies)
    val newRoots = ArrayList<Long>(copies)
    batches.forEachIndexed { index, ids ->
        for (source in sources) {
            val id = ids.getValue(source.localId)
            val fullId = UUID.randomUUID()
            val root = source.parentId == 0L
            val part = source.copy(
                localId = id,
                fullId = fullId,
                parentId = if (root) 0L else ids.getValue(source.parentId),
                position = if (root) source.position + step * (index + 1).toFloat() else source.position,
            )
            val _ = clones.add(OfflineClonedPrimSpec(sourceLocalId = source.localId, cloned = part))
            if (root) {
                val _ = newRoots.add(id)
            }
        }
    }
    return commitClonedPrimsInternal(
        clones = clones,
        nextSelectedLocalIds = newRoots,
    )
}
