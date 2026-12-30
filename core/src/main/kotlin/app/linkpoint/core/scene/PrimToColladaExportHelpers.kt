package app.linkpoint.core.scene

import java.util.Locale

internal fun computeWorldTransforms(nodes: List<PrimToColladaExporter.PrimExportNode>): List<Pair<Vec3, Quat>> {
    val indexByLocalId = HashMap<Long, Int>(nodes.size)
    for ((idx, n) in nodes.withIndex()) {
        if (n.localId != 0L) {
            indexByLocalId[n.localId] = idx
        }
    }
    return nodes.mapIndexed { nodeIdx, node ->
        var pos = node.position
        var rot = node.rotation.normalized()
        var curIdx = nodeIdx
        var depth = 0
        val visited = HashSet<Int>()
        val _ = visited.add(nodeIdx)
        while (depth < 8) {
            val parentId = nodes[curIdx].parentId
            if (parentId == 0L) break
            val parentIdx = indexByLocalId[parentId] ?: break
            if (!visited.add(parentIdx)) break
            val parent = nodes[parentIdx]
            val pRot = parent.rotation.normalized()
            pos = parent.position + pRot.rotate(pos)
            rot = (pRot * rot).normalized()
            curIdx = parentIdx
            depth++
        }
        pos to rot
    }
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
