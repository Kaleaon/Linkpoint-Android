package app.linkpoint.core.scene

import kotlin.math.sqrt

internal fun resolvePrimMesh(node: PrimToColladaExporter.PrimExportNode, detail: Int): PrimMesh = when {
    node.mesh != null -> node.mesh
    node.params != null -> PrimVolume.build(node.params, detail = detail)
    else -> PrimVolume.build(PrimParams(), detail = detail)
}

internal fun countNonEmptyFaces(mesh: PrimMesh): Int = mesh.faces.count { face ->
    val idxCount = if (face.indices.isNotEmpty()) face.indices.size else face.vertexCount
    face.vertexCount >= 3 && idxCount >= 3
}

internal fun hasValidTriangle(face: MeshFace): Boolean {
    val vCount = face.vertexCount
    if (vCount < 3) return false
    val rawIdx = face.indices
    if (rawIdx.isEmpty()) return true
    var t = 0
    while (t + 2 < rawIdx.size) {
        val a = rawIdx[t]
        val b = rawIdx[t + 1]
        val c = rawIdx[t + 2]
        if (a in 0 until vCount && b in 0 until vCount && c in 0 until vCount && a != b && b != c && a != c) {
            return true
        }
        t += 3
    }
    return false
}

internal fun extractValidFaceIndices(mesh: PrimMesh): List<Int> {
    val out = ArrayList<Int>(mesh.faces.size)
    for (face in mesh.faces) {
        if (hasValidTriangle(face)) {
            val _ = out.add(face.faceIndex)
        }
    }
    return out
}

internal fun partitionFacesForPolicy(
    normalizedFaces: List<MeshFace>,
    policy: PrimToColladaExporter.FaceLimitPolicy,
): List<List<MeshFace>> = when {
    normalizedFaces.size <= PrimToColladaExporter.MAX_SL_MATERIAL_FACES -> listOf(normalizedFaces)
    policy == PrimToColladaExporter.FaceLimitPolicy.SPLIT_MESHES -> normalizedFaces.chunked(PrimToColladaExporter.MAX_SL_MATERIAL_FACES)
    policy == PrimToColladaExporter.FaceLimitPolicy.REMAP_EXCESS_FACES -> listOf(remapExcessFaces(normalizedFaces))
    else -> listOf(normalizedFaces)
}

internal fun computeFacesCentroid(faces: List<MeshFace>): FloatArray? {
    var sumX = 0f
    var sumY = 0f
    var sumZ = 0f
    var totalVerts = 0
    for (f in faces) {
        val n = f.vertexCount
        for (v in 0 until n) {
            val px = f.positions[v * 3]
            val py = f.positions[v * 3 + 1]
            val pz = f.positions[v * 3 + 2]
            if (px.isFinite() && py.isFinite() && pz.isFinite()) {
                sumX += px
                sumY += py
                sumZ += pz
                totalVerts++
            }
        }
    }
    return if (totalVerts > 0) {
        floatArrayOf(sumX / totalVerts, sumY / totalVerts, sumZ / totalVerts)
    } else {
        null
    }
}

/**
 * Normalize [PrimMesh] faces (handling both indexed [PrimVolume.build] buffers and
 * non-indexed/triangulated [PrimMesh.triangulated] buffers), sanitize non-finite floats,
 * and guarantee valid unit normals aligned with triangle winding.
 */
internal fun extractNormalizedFaces(mesh: PrimMesh): List<MeshFace> {
    val out = ArrayList<MeshFace>(mesh.faces.size)
    for (face in mesh.faces) {
        val vCount = face.vertexCount
        if (vCount < 3) continue
        val rawIdx = if (face.indices.isNotEmpty()) face.indices else IntArray(vCount) { it }
        val validIdx = ArrayList<Int>(rawIdx.size)
        var t = 0
        while (t + 2 < rawIdx.size) {
            val a = rawIdx[t]
            val b = rawIdx[t + 1]
            val c = rawIdx[t + 2]
            if (a in 0 until vCount && b in 0 until vCount && c in 0 until vCount && a != b && b != c && a != c) {
                validIdx += a
                validIdx += b
                validIdx += c
            }
            t += 3
        }
        if (validIdx.size < 3) continue

        val indices = validIdx.toIntArray()
        val positions = FloatArray(vCount * 3) { i -> sanitizeFloat(face.positions.getOrElse(i) { 0f }) }
        val uvs = FloatArray(vCount * 2) { i -> sanitizeFloat(face.uvs.getOrElse(i) { 0f }) }
        val normals = sanitizeOrComputeNormals(positions, face.normals, indices, vCount)
        out += MeshFace(
            faceIndex = face.faceIndex,
            positions = positions,
            normals = normals,
            uvs = uvs,
            indices = indices,
        )
    }
    return out
}

internal fun sanitizeOrComputeNormals(
    positions: FloatArray,
    rawNormals: FloatArray,
    indices: IntArray,
    vCount: Int,
): FloatArray {
    var needsRecompute = rawNormals.size < vCount * 3
    val normals = FloatArray(vCount * 3)
    if (!needsRecompute) {
        for (v in 0 until vCount) {
            val nx = rawNormals[v * 3]
            val ny = rawNormals[v * 3 + 1]
            val nz = rawNormals[v * 3 + 2]
            if (!nx.isFinite() || !ny.isFinite() || !nz.isFinite()) {
                needsRecompute = true
                break
            }
            val len = sqrt(nx * nx + ny * ny + nz * nz)
            if (len < 1e-5f) {
                needsRecompute = true
                break
            }
            normals[v * 3] = nx / len
            normals[v * 3 + 1] = ny / len
            normals[v * 3 + 2] = nz / len
        }
    }
    if (needsRecompute) {
        return computeSmoothNormals(positions, indices, fallback = Vec3(0f, 0f, 1f))
    }
    return normals
}

/** Merge faces at indices >= 7 into a single face at slot 7 so the prim fits within 8 SL faces. */
internal fun remapExcessFaces(faces: List<MeshFace>): List<MeshFace> {
    val kept = ArrayList<MeshFace>(PrimToColladaExporter.MAX_SL_MATERIAL_FACES)
    for (i in 0 until PrimToColladaExporter.MAX_SL_MATERIAL_FACES - 1) {
        kept += faces[i]
    }
    val tail = faces.subList(PrimToColladaExporter.MAX_SL_MATERIAL_FACES - 1, faces.size)
    val totalVerts = tail.sumOf { it.vertexCount }
    val totalIdx = tail.sumOf { it.indices.size }
    val mergedPos = FloatArray(totalVerts * 3)
    val mergedNorm = FloatArray(totalVerts * 3)
    val mergedUv = FloatArray(totalVerts * 2)
    val mergedIdx = IntArray(totalIdx)

    var vOffset = 0
    var iOffset = 0
    for (f in tail) {
        val vc = f.vertexCount
        f.positions.copyInto(mergedPos, destinationOffset = vOffset * 3, startIndex = 0, endIndex = vc * 3)
        f.normals.copyInto(mergedNorm, destinationOffset = vOffset * 3, startIndex = 0, endIndex = vc * 3)
        f.uvs.copyInto(mergedUv, destinationOffset = vOffset * 2, startIndex = 0, endIndex = vc * 2)
        for (k in f.indices.indices) {
            mergedIdx[iOffset + k] = f.indices[k] + vOffset
        }
        vOffset += vc
        iOffset += f.indices.size
    }

    kept += MeshFace(
        faceIndex = tail.first().faceIndex,
        positions = mergedPos,
        normals = mergedNorm,
        uvs = mergedUv,
        indices = mergedIdx,
    )
    return kept
}

internal data class BuiltLodMesh(
    val mesh: PrimMesh,
    val wasDecimated: Boolean,
)

internal fun buildLowerLodMeshForNode(
    nodeIndex: Int,
    node: PrimToColladaExporter.PrimExportNode,
    prevMesh: PrimMesh?,
    prevDetail: Int,
    prevTris: Int,
    prevFaces: Int,
    detail: Int,
    targetRatio: Float,
    gridCells: Int,
    tierMeshProvider: (Int, PrimToColladaExporter.PrimExportNode, Int) -> PrimMesh,
    hasCustomMeshResolver: Boolean,
): BuiltLodMesh {
    val fromParams = !hasCustomMeshResolver && node.mesh == null && node.params != null
    val candidate = when {
        hasCustomMeshResolver -> tierMeshProvider(nodeIndex, node, detail)

        fromParams -> PrimVolume.build(requireNotNull(node.params), detail = detail)

        else -> {
            val higher = prevMesh ?: tierMeshProvider(nodeIndex, node, prevDetail)
            decimatePrimMesh(higher, targetRatio = targetRatio, gridCells = gridCells)
        }
    }
    val candidateTris = totalTriangles(candidate)
    return if (candidateTris < prevTris) {
        BuiltLodMesh(mesh = candidate, wasDecimated = !fromParams && !hasCustomMeshResolver)
    } else if (prevTris > prevFaces * 2) {
        val higher = prevMesh ?: tierMeshProvider(nodeIndex, node, prevDetail)
        val decimated = decimatePrimMesh(higher, targetRatio = targetRatio, gridCells = gridCells)
        if (totalTriangles(decimated) <= prevTris) {
            BuiltLodMesh(mesh = decimated, wasDecimated = true)
        } else {
            BuiltLodMesh(mesh = candidate, wasDecimated = !fromParams && !hasCustomMeshResolver)
        }
    } else {
        BuiltLodMesh(mesh = candidate, wasDecimated = !fromParams && !hasCustomMeshResolver)
    }
}

internal fun decimatePrimMesh(mesh: PrimMesh, targetRatio: Float, gridCells: Int): PrimMesh {
    val outFaces = mesh.faces.map { face ->
        val indices = if (face.indices.isNotEmpty()) {
            face.indices
        } else {
            IntArray((face.vertexCount / 3) * 3) { it }
        }
        val sub = MeshUploadEncoder.SubmeshInput(
            name = "face_${face.faceIndex}",
            positions = face.positions,
            normals = face.normals,
            uvs = face.uvs,
            indices = indices,
        )
        val dec = MeshUploadEncoder.decimateSubmesh(sub, targetRatio = targetRatio, gridCells = gridCells)
        val cleanNormals = computeSmoothNormals(
            dec.positions,
            dec.indices,
            fallback = Vec3(0f, 0f, 1f),
            fallbackNormals = dec.normals,
        )
        MeshFace(
            faceIndex = face.faceIndex,
            positions = dec.positions,
            normals = cleanNormals,
            uvs = dec.uvs,
            indices = dec.indices,
        )
    }
    return PrimMesh(outFaces)
}

internal fun totalTriangles(mesh: PrimMesh): Int = mesh.faces.sumOf { face ->
    val count = if (face.indices.isNotEmpty()) face.indices.size else face.vertexCount
    count / 3
}
