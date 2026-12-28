package app.linkpoint.core.scene

import kotlin.math.abs

internal fun rawSpatialRadius(
    obj: SimObject,
    worldRot: Quat = obj.rotation,
): Float {
    val pad = if (
        abs(obj.params.shearX) > 1e-4f ||
        abs(obj.params.shearY) > 1e-4f ||
        abs(obj.params.radiusOffset) > 1e-4f
    ) {
        0.65f
    } else {
        0.5f
    }
    val baseRadius = pad * obj.scale.length()
    val flex = obj.flexible ?: return baseRadius
    if (obj.pcode != PCode.PRIM || obj.sculpt != null) return baseRadius
    val flexPad = PrimGeometryNormalizer.flexibleLocalBendPadding(
        flexible = flex,
        scale = obj.scale,
        worldRot = worldRot,
        includeWindEnvelope = true,
    )
    return baseRadius + flexPad.length()
}

internal fun SceneStore.computeSpatialBoundingRadius(
    obj: SimObject,
    resolvedAnimeshRoot: SimObject?,
    minAnimeshRadius: Float,
): Float {
    val isAnimeshAnchored = resolvedAnimeshRoot != null &&
        (resolvedAnimeshRoot.localId == obj.localId || obj.sculpt?.kind == SculptKind.MESH)
    if (!isAnimeshAnchored) {
        val worldRot = if (obj.flexible != null) worldTransform(obj)?.second ?: obj.rotation else obj.rotation
        return rawSpatialRadius(obj, worldRot).coerceAtLeast(1f)
    }
    var maxRadius = maxOf(
        minAnimeshRadius,
        rawSpatialRadius(resolvedAnimeshRoot),
        rawSpatialRadius(obj),
    )
    val directChildren = childrenByParent[resolvedAnimeshRoot.localId] ?: return maxRadius
    var deepFrontier: ArrayList<Long>? = null
    for (cid in directChildren) {
        val child = objects[cid] ?: continue
        val childRadius = rawSpatialRadius(child)
        if (childRadius > maxRadius) maxRadius = childRadius
        val grandChildren = childrenByParent[cid]
        if (grandChildren != null && grandChildren.isNotEmpty()) {
            val dst = deepFrontier ?: ArrayList<Long>().also { deepFrontier = it }
            dst.addAll(grandChildren)
        }
    }
    var frontier = deepFrontier
    var depth = 1
    while (frontier != null && frontier.isNotEmpty() && depth++ < 8) {
        var next: ArrayList<Long>? = null
        for (i in 0 until frontier.size) {
            val cid = frontier[i]
            val child = objects[cid] ?: continue
            val childRadius = rawSpatialRadius(child)
            if (childRadius > maxRadius) maxRadius = childRadius
            val grandChildren = childrenByParent[cid]
            if (grandChildren != null && grandChildren.isNotEmpty()) {
                val dst = next ?: ArrayList<Long>().also { next = it }
                dst.addAll(grandChildren)
            }
        }
        frontier = next
    }
    return maxRadius
}

internal fun SceneStore.isAttachedOrHasAttachedAncestorHelper(obj: SimObject): Boolean {
    if (obj.attachmentPoint != 0) return true
    var cur = obj
    var depth = 0
    while (cur.parentId != 0L && depth++ < 8) {
        val parent = objects[cur.parentId] ?: break
        if (parent.isAvatar || parent.attachmentPoint != 0) return true
        cur = parent
    }
    return false
}

internal fun SceneStore.hasMeshInLinksetHelper(root: SimObject): Boolean {
    if (root.sculpt?.kind == SculptKind.MESH) return true
    var frontier = childrenByParent[root.localId]?.toList().orEmpty()
    var depth = 0
    while (frontier.isNotEmpty() && depth++ < 8) {
        val next = ArrayList<Long>()
        for (cid in frontier) {
            val child = objects[cid] ?: continue
            if (child.sculpt?.kind == SculptKind.MESH) return true
            childrenByParent[cid]?.let { next.addAll(it) }
        }
        frontier = next
    }
    return false
}

internal fun SceneStore.refreshAnimeshLinksetSpatialEntriesHelper(
    root: SimObject,
    worldSpatialIndex: SpatialOctree,
) {
    if (root.isAvatar || isAttachedOrHasAttachedAncestorHelper(root)) return
    val rootWt = worldTransform(root) ?: return
    val radius = spatialBoundingRadius(root, root)
    worldSpatialIndex.upsert(root.localId, rootWt.first.x, rootWt.first.y, rootWt.first.z, radius)
    val childIds = childrenByParent[root.localId] ?: return
    var frontier = childIds.toList()
    var depth = 0
    while (frontier.isNotEmpty() && depth++ < 8) {
        val next = ArrayList<Long>()
        for (cid in frontier) {
            val child = objects[cid] ?: continue
            if (!child.isAvatar && !isAttachedOrHasAttachedAncestorHelper(child) && child.sculpt?.kind == SculptKind.MESH) {
                worldSpatialIndex.upsert(child.localId, rootWt.first.x, rootWt.first.y, rootWt.first.z, radius)
            }
            childrenByParent[cid]?.let { next.addAll(it) }
        }
        frontier = next
    }
}
