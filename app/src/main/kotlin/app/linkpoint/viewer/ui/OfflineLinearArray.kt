package app.linkpoint.viewer.ui

import app.linkpoint.core.scene.PrimAlignSolver
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.sim.PrimforgeProjectCodec
import java.util.UUID

// Bound the size of a single synchronous edit and its undo snapshot on mobile.
private const val MAX_NEW_PARTS = 512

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

internal fun OfflineBuildStudioState.arrayPartCount(copies: Int, step: Vec3): Int = (arraySources(copies, step)?.size ?: 0) * copies

/** Step is in world metres. Child transforms stay local to their newly allocated parents. */
internal fun OfflineBuildStudioState.createLinearArray(copies: Int, step: Vec3): Boolean {
    val sources = arraySources(copies, step) ?: return false
    val batches = List(copies) { sources.associate { it.localId to allocateLocalId() } }
    return commitMutation(
        kind = OfflineSceneEditKind.CREATE,
        affectedLocalIds = batches.flatMap { it.values },
    ) {
        val newRoots = mutableListOf<Long>()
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
                scene.putObject(part)
                if (root) {
                    val _ = newRoots.add(id)
                }
                scene.overridesFor(source.localId)?.forEach { (face, value) ->
                    scene.setLocalFaceOverride(id, face, value)
                }
                inspectInfoFor(source.localId)?.let { info ->
                    setInspectInfoInternal(id, info.copy(objectId = fullId))
                }
                val items = taskInventoryFor(source.localId)
                if (items.isNotEmpty()) {
                    setTaskInventoryInternal(id, items.map { it.copy(itemId = UUID.randomUUID(), parentId = fullId) })
                }
            }
        }
        updateSelectionInternal(newRoots, nextSelectedFaceIndex = OfflineBuildStudioState.ALL_FACES_INDEX)
    }
}
