package app.linkpoint.viewer.ui

import app.linkpoint.core.scene.PrimAlignSolver
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.sim.PrimforgeProjectCodec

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
        beforeObjectsOverride = emptyMap(),
        beforeOverridesOverride = emptyMap(),
        beforeLegacyMaterialsOverride = emptyMap(),
    ) {
        val newRoots = mutableListOf<Long>()
        batches.forEachIndexed { index, ids ->
            val _ = newRoots.addAll(
                clonePrimBatch(
                    sources = sources,
                    idMap = ids,
                    rootTransformFor = { root ->
                        (root.position + step * (index + 1).toFloat()) to root.rotation
                    },
                ),
            )
        }
        updateSelectionInternal(newRoots, nextSelectedFaceIndex = OfflineBuildStudioState.ALL_FACES_INDEX)
    }
}
