package app.linkpoint.core.scene

import java.util.Locale

internal sealed interface ResolvedRootKey {
    data class ExportedNode(val nodeIndex: Int) : ResolvedRootKey

    data class OmittedAncestor(val localId: Long) : ResolvedRootKey
}

internal data class ResolvedRootFrame(
    val key: ResolvedRootKey,
    val worldPos: Vec3,
    val worldRot: Quat,
)

internal fun computeWorldTransforms(
    nodes: List<PrimToColladaExporter.PrimExportNode>,
    ancestorTransforms: Map<Long, PrimToColladaExporter.AncestorTransform> = emptyMap(),
): List<Pair<Vec3, Quat>> {
    val indexByLocalId = HashMap<Long, Int>(nodes.size)
    for ((idx, n) in nodes.withIndex()) {
        if (n.localId != 0L) {
            indexByLocalId[n.localId] = idx
        }
    }
    return nodes.mapIndexed { nodeIdx, node ->
        var pos = node.position
        var rot = node.rotation.normalized()
        var curParentId = node.parentId
        var depth = 0
        val visitedNodes = HashSet<Int>()
        val visitedLocalIds = HashSet<Long>()
        val _ = visitedNodes.add(nodeIdx)
        if (node.localId != 0L) {
            val _ = visitedLocalIds.add(node.localId)
        }
        while (depth < 8) {
            if (curParentId == 0L) break
            val parentIdx = indexByLocalId[curParentId]
            if (parentIdx != null) {
                if (!visitedNodes.add(parentIdx)) break
                val parent = nodes[parentIdx]
                if (parent.localId != 0L) {
                    val _ = visitedLocalIds.add(parent.localId)
                }
                val pRot = parent.rotation.normalized()
                pos = parent.position + pRot.rotate(pos)
                rot = (pRot * rot).normalized()
                curParentId = parent.parentId
            } else {
                val ancestor = ancestorTransforms[curParentId] ?: break
                if (!visitedLocalIds.add(curParentId)) break
                val pRot = ancestor.rotation.normalized()
                pos = ancestor.position + pRot.rotate(pos)
                rot = (pRot * rot).normalized()
                curParentId = ancestor.parentId
            }
            depth++
        }
        pos to rot
    }
}

internal fun resolveRootFrames(
    nodes: List<PrimToColladaExporter.PrimExportNode>,
    worldTransforms: List<Pair<Vec3, Quat>>,
    ancestorTransforms: Map<Long, PrimToColladaExporter.AncestorTransform> = emptyMap(),
): List<ResolvedRootFrame> {
    val indexByLocalId = HashMap<Long, Int>(nodes.size)
    for ((idx, n) in nodes.withIndex()) {
        if (n.localId != 0L) {
            indexByLocalId[n.localId] = idx
        }
    }
    val ancestorWorldCache = HashMap<Long, Pair<Vec3, Quat>>()

    fun computeAncestorWorldTransform(localId: Long): Pair<Vec3, Quat> = ancestorWorldCache.getOrPut(localId) {
        val rootAncestor = ancestorTransforms[localId]
            ?: return@getOrPut Vec3.ZERO to Quat.IDENTITY
        var pos = rootAncestor.position
        var rot = rootAncestor.rotation.normalized()
        var curParentId = rootAncestor.parentId
        var depth = 0
        val visitedNodes = HashSet<Int>()
        val visitedLocalIds = HashSet<Long>()
        val _ = visitedLocalIds.add(localId)
        while (depth < 8) {
            if (curParentId == 0L) break
            val parentIdx = indexByLocalId[curParentId]
            if (parentIdx != null) {
                if (!visitedNodes.add(parentIdx)) break
                val parent = nodes[parentIdx]
                if (parent.localId != 0L) {
                    val _ = visitedLocalIds.add(parent.localId)
                }
                val pRot = parent.rotation.normalized()
                pos = parent.position + pRot.rotate(pos)
                rot = (pRot * rot).normalized()
                curParentId = parent.parentId
            } else {
                val ancestor = ancestorTransforms[curParentId] ?: break
                if (!visitedLocalIds.add(curParentId)) break
                val pRot = ancestor.rotation.normalized()
                pos = ancestor.position + pRot.rotate(pos)
                rot = (pRot * rot).normalized()
                curParentId = ancestor.parentId
            }
            depth++
        }
        pos to rot
    }

    return List(nodes.size) { nodeIdx ->
        var curKey: ResolvedRootKey = ResolvedRootKey.ExportedNode(nodeIdx)
        var depth = 0
        val path = ArrayList<ResolvedRootKey>(9)
        val _ = path.add(curKey)
        while (depth < 8) {
            val parentId = when (val key = curKey) {
                is ResolvedRootKey.ExportedNode -> nodes[key.nodeIndex].parentId
                is ResolvedRootKey.OmittedAncestor -> ancestorTransforms[key.localId]?.parentId ?: 0L
            }
            if (parentId == 0L) break
            val nextKey: ResolvedRootKey = when {
                parentId in indexByLocalId -> ResolvedRootKey.ExportedNode(indexByLocalId[parentId]!!)
                parentId in ancestorTransforms -> ResolvedRootKey.OmittedAncestor(parentId)
                else -> break
            }
            val cycleStart = path.indexOf(nextKey)
            if (cycleStart >= 0) {
                var canonical = path[cycleStart]
                for (i in cycleStart + 1 until path.size) {
                    val candidate = path[i]
                    if (isPreferredCanonicalRoot(candidate, canonical)) {
                        canonical = candidate
                    }
                }
                curKey = canonical
                break
            }
            val _ = path.add(nextKey)
            curKey = nextKey
            depth++
        }
        val (rootPos, rootRot) = when (val key = curKey) {
            is ResolvedRootKey.ExportedNode -> worldTransforms[key.nodeIndex]
            is ResolvedRootKey.OmittedAncestor -> computeAncestorWorldTransform(key.localId)
        }
        ResolvedRootFrame(
            key = curKey,
            worldPos = rootPos,
            worldRot = rootRot,
        )
    }
}

private fun isPreferredCanonicalRoot(candidate: ResolvedRootKey, current: ResolvedRootKey): Boolean = when {
    candidate is ResolvedRootKey.ExportedNode && current is ResolvedRootKey.OmittedAncestor -> true
    candidate is ResolvedRootKey.OmittedAncestor && current is ResolvedRootKey.ExportedNode -> false
    candidate is ResolvedRootKey.ExportedNode && current is ResolvedRootKey.ExportedNode -> candidate.nodeIndex < current.nodeIndex
    candidate is ResolvedRootKey.OmittedAncestor && current is ResolvedRootKey.OmittedAncestor -> candidate.localId < current.localId
    else -> false
}

internal fun resolveRootNodeIndices(nodes: List<PrimToColladaExporter.PrimExportNode>): IntArray {
    val indexByLocalId = HashMap<Long, Int>(nodes.size)
    for ((idx, n) in nodes.withIndex()) {
        if (n.localId != 0L) {
            indexByLocalId[n.localId] = idx
        }
    }
    return IntArray(nodes.size) { nodeIdx ->
        var curIdx = nodeIdx
        var depth = 0
        val path = IntArray(9)
        path[0] = nodeIdx
        var pathSize = 1
        while (depth < 8) {
            val parentId = nodes[curIdx].parentId
            if (parentId == 0L) break
            val parentIdx = indexByLocalId[parentId] ?: break
            var cycleStart = -1
            for (i in 0 until pathSize) {
                if (path[i] == parentIdx) {
                    cycleStart = i
                    break
                }
            }
            if (cycleStart >= 0) {
                var minCycleIdx = path[cycleStart]
                for (i in cycleStart + 1 until pathSize) {
                    if (path[i] < minCycleIdx) {
                        minCycleIdx = path[i]
                    }
                }
                curIdx = minCycleIdx
                break
            }
            path[pathSize++] = parentIdx
            curIdx = parentIdx
            depth++
        }
        curIdx
    }
}

internal fun lodLabelForDetail(detail: Int): String {
    val idx = MeshLod.PRIM_DETAIL_STEPS.indexOf(detail)
    return if (idx in MeshLod.LOD_NAMES.indices) MeshLod.LOD_NAMES[idx] else "high_lod"
}

internal fun sanitizeFloat(v: Float): Float = if (v.isFinite()) (if (v == 0f) 0f else v) else 0f

internal fun fmt(v: Float): String {
    val clean = sanitizeFloat(v)
    val formatted = String.format(Locale.US, "%.6f", clean)
    // Trim trailing zeros while preserving clean decimals.
    var end = formatted.length
    if ('.' in formatted) {
        while (end > 1 && formatted[end - 1] == '0') end--
        if (end > 1 && formatted[end - 1] == '.') end--
    }
    val trimmed = formatted.substring(0, end)
    return if (trimmed == "-0") "0" else trimmed
}

internal fun sanitizeXmlId(raw: String): String {
    val sb = StringBuilder(raw.length + 2)
    for ((i, ch) in raw.withIndex()) {
        val valid = ch in 'a'..'z' || ch in 'A'..'Z' || ch == '_' ||
            (i > 0 && (ch in '0'..'9' || ch == '-' || ch == '.'))
        val _ = sb.append(if (valid) ch else '_')
    }
    val res = sb.toString()
    return if (res.isEmpty() || res[0] in '0'..'9' || res[0] == '-' || res[0] == '.') {
        "id_$res"
    } else {
        res
    }
}
