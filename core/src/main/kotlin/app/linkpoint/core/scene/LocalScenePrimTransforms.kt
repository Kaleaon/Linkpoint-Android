package app.linkpoint.core.scene

import app.linkpoint.core.sim.LocalScenePrim

/**
 * Maximum parent-chain hops traversed when resolving a [LocalScenePrim] into world space,
 * matching [SceneStore.worldTransform] and `LocalGridServer.toPrimCollider`.
 */
internal const val MAX_LOCAL_SCENE_PRIM_PARENT_DEPTH: Int = 8

/**
 * Composed world-space position and normalized rotation for a [LocalScenePrim] after walking
 * its `parentId` chain.
 */
data class LocalScenePrimWorldTransform(
    val position: Vec3,
    val rotation: Quat,
)

/**
 * Resolves [prim]'s world-space position and normalized rotation within [primsByLocalId] by
 * composing parent-local transforms up the `parentId` chain (matching [SceneStore.worldTransform]
 * and `LocalGridServer.toPrimCollider`).
 *
 * Traversal stops safely when a parent is missing, a cycle is detected, or the chain reaches
 * [MAX_LOCAL_SCENE_PRIM_PARENT_DEPTH] hops.
 */
fun resolveLocalScenePrimWorldTransform(
    prim: LocalScenePrim,
    primsByLocalId: Map<Long, LocalScenePrim>,
): LocalScenePrimWorldTransform {
    var pos = Vec3(prim.x, prim.y, prim.z)
    var rot = prim.rotation.normalized()
    var cur = prim
    var depth = 0
    var visited: HashSet<Long>? = null
    while (cur.parentId != 0L && depth < MAX_LOCAL_SCENE_PRIM_PARENT_DEPTH) {
        val seen = visited ?: HashSet<Long>(4).also {
            val _ = it.add(prim.localId)
            visited = it
        }
        if (!seen.add(cur.parentId)) break
        val parent = primsByLocalId[cur.parentId] ?: break
        val parentRot = parent.rotation.normalized()
        pos = Vec3(parent.x, parent.y, parent.z) + parentRot.rotate(pos)
        rot = (parentRot * rot).normalized()
        cur = parent
        depth++
    }
    return LocalScenePrimWorldTransform(position = pos, rotation = rot)
}

/**
 * Resolves world-space transforms for every [LocalScenePrim] in [prims], keyed by
 * [LocalScenePrim.localId].
 */
fun resolveLocalScenePrimWorldTransforms(
    prims: List<LocalScenePrim>,
): Map<Long, LocalScenePrimWorldTransform> {
    val byLocalId = HashMap<Long, LocalScenePrim>(prims.size)
    for (prim in prims) {
        byLocalId[prim.localId] = prim
    }
    val resolved = LinkedHashMap<Long, LocalScenePrimWorldTransform>(prims.size)
    for (prim in prims) {
        resolved[prim.localId] = resolveLocalScenePrimWorldTransform(prim, byLocalId)
    }
    return resolved
}
