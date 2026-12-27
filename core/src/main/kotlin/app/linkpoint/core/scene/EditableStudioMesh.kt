package app.linkpoint.core.scene

/**
 * Immutable editing snapshot of unrigged prim/mesh geometry in object-local coordinates.
 *
 * Source material faces, triangle winding, UV seams, and hard-normal seams are retained as
 * render buffers; the separate editable vertex IDs let a single drag update all copies at a
 * welded prim corner. Callers can keep the previous snapshot for undo, and [toPrimMesh] returns
 * independent geometry suitable for the existing renderer and COLLADA exporter.
 *
 * Edges and faces refer to the triangle topology (including triangulation edges), not Second
 * Life material-face numbers. This is the topology foundation for offline mesh editing rather
 * than a replacement for [PrimVolume]'s parametric modelling.
 */
class EditableStudioMesh private constructor(
    private val originalPositions: List<Vec3>,
    private val positions: List<Vec3>,
    private val surfaces: List<Surface>,
    private val triangleList: List<Triangle>,
    private val edgeList: List<Edge>,
) {
    data class Edge(
        val first: Int,
        val second: Int,
    )

    data class Triangle(
        val materialFace: Int,
        val a: Int,
        val b: Int,
        val c: Int,
    )

    private data class Surface(
        val face: MeshFace,
        val vertexIds: IntArray,
    )

    private data class NormalKey(
        val vertexId: Int,
        val normal: Vec3,
    )

    val vertexCount: Int get() = positions.size
    val edgeCount: Int get() = edgeList.size
    val triangleCount: Int get() = triangleList.size

    fun vertexPosition(id: Int): Vec3 = positions[id]

    fun edge(id: Int): Edge = edgeList[id]

    fun triangle(id: Int): Triangle = triangleList[id]

    /** Move vertices once, even when a selection contains shared corners from several edges/faces. */
    fun translateVertices(
        vertexIds: Collection<Int>,
        delta: Vec3,
    ): EditableStudioMesh {
        require(delta.isFinite()) { "Mesh translation must be finite" }
        val selected = vertexIds.toSet()
        require(selected.all { it in positions.indices }) { "Invalid editable mesh vertex ID" }
        if (selected.isEmpty() || delta == Vec3.ZERO) return this
        val updated =
            positions.mapIndexed { index, position ->
                if (index in selected) {
                    (position + delta).also {
                        require(it.isFinite()) { "Mesh vertex position must be finite" }
                    }
                } else {
                    position
                }
            }
        return EditableStudioMesh(originalPositions, updated, surfaces, triangleList, edgeList)
    }

    fun translateEdges(
        edgeIds: Collection<Int>,
        delta: Vec3,
    ): EditableStudioMesh {
        require(edgeIds.all { it in edgeList.indices }) { "Invalid editable mesh edge ID" }
        return translateVertices(
            edgeIds.flatMap { id ->
                val edge = edgeList[id]
                listOf(edge.first, edge.second)
            },
            delta,
        )
    }

    fun translateTriangles(
        triangleIds: Collection<Int>,
        delta: Vec3,
    ): EditableStudioMesh {
        require(triangleIds.all { it in triangleList.indices }) { "Invalid editable mesh triangle ID" }
        return translateVertices(
            triangleIds.flatMap { id ->
                val triangle = triangleList[id]
                listOf(triangle.a, triangle.b, triangle.c)
            },
            delta,
        )
    }

    /**
     * Rebuild render buffers with edited positions. Area-weighted normals are updated for
     * vertices adjacent to changed triangles; equal source normals can smooth across a UV seam
     * but differing source normals stay independent. Untouched normals and UVs are copied exactly.
     */
    fun toPrimMesh(): PrimMesh {
        if (positions == originalPositions) {
            return PrimMesh(surfaces.map { it.face.independentCopy() })
        }
        val displacements = positions.zip(originalPositions) { edited, original -> edited - original }
        val editedPositions =
            surfaces.map { surface ->
                FloatArray(surface.face.positions.size).also { out ->
                    for (i in surface.vertexIds.indices) {
                        val edited = surface.face.positions.vectorAt(i) + displacements[surface.vertexIds[i]]
                        require(edited.isFinite()) { "Edited mesh vertex position must be finite" }
                        out.setVector(i, edited)
                    }
                }
            }
        val normalSums = HashMap<NormalKey, Vec3>()
        val affectedNormals = HashSet<NormalKey>()
        for ((surfaceIndex, surface) in surfaces.withIndex()) {
            val face = surface.face
            val edited = editedPositions[surfaceIndex]
            for (offset in face.indices.indices step 3) {
                val a = face.indices[offset]
                val b = face.indices[offset + 1]
                val c = face.indices[offset + 2]
                val geometricNormal = (edited.vectorAt(b) - edited.vectorAt(a)).cross(edited.vectorAt(c) - edited.vectorAt(a))
                val changed =
                    displacements[surface.vertexIds[a]] != Vec3.ZERO ||
                        displacements[surface.vertexIds[b]] != Vec3.ZERO ||
                        displacements[surface.vertexIds[c]] != Vec3.ZERO
                for (i in listOf(a, b, c)) {
                    val key = NormalKey(surface.vertexIds[i], face.normals.vectorAt(i))
                    if (geometricNormal.isFinite()) {
                        normalSums[key] = (normalSums[key] ?: Vec3.ZERO) + geometricNormal
                    }
                    if (changed) {
                        val _ = affectedNormals.add(key)
                    }
                }
            }
        }
        return PrimMesh(
            surfaces.mapIndexed { surfaceIndex, surface ->
                val face = surface.face
                val normals = face.normals.copyOf()
                for (i in surface.vertexIds.indices) {
                    val key = NormalKey(surface.vertexIds[i], face.normals.vectorAt(i))
                    if (key in affectedNormals) {
                        val sum = normalSums[key] ?: Vec3.ZERO
                        val length = sum.length()
                        if (length.isFinite() && length > 1e-12f) {
                            normals.setVector(i, sum * (1f / length))
                        }
                    }
                }
                MeshFace(face.faceIndex, editedPositions[surfaceIndex], normals, face.uvs.copyOf(), face.indices.copyOf())
            },
        )
    }

    companion object {
        /**
         * Convert the existing SL prim generator to real editable geometry. Coincident corners
         * are welded together even if they occur in different material or UV faces.
         */
        fun fromPrim(
            params: PrimParams,
            detail: Int = 24,
        ): EditableStudioMesh = fromMesh(PrimVolume.build(params, detail), weldCoincidentVertices = true)

        /**
         * Convert an existing unrigged mesh. Welding is optional so disconnected imported shells
         * are not joined unexpectedly; even when welded, per-corner UVs/normals stay separate.
         */
        fun fromMesh(
            mesh: PrimMesh,
            weldCoincidentVertices: Boolean = false,
        ): EditableStudioMesh {
            val vertices = ArrayList<Vec3>()
            val welded = HashMap<Vec3, Int>()
            val surfaces = ArrayList<Surface>()
            val triangles = ArrayList<Triangle>()
            val edges = LinkedHashSet<Edge>()

            for (face in mesh.faces) {
                require(face.skinJoints == null && face.skinWeights == null) { "Rigged mesh editing is unsupported" }
                val count = face.vertexCount
                require(face.positions.size == count * 3 && face.normals.size == count * 3 && face.uvs.size == count * 2) {
                    "Malformed mesh vertex attributes"
                }
                require(face.positions.all { it.isFinite() } && face.normals.all { it.isFinite() } && face.uvs.all { it.isFinite() }) {
                    "Mesh vertex attributes must be finite"
                }
                val indices = if (face.indices.isNotEmpty()) face.indices.copyOf() else IntArray(count) { it }
                require(indices.size % 3 == 0 && indices.all { it in 0 until count }) { "Malformed mesh triangle indices" }
                val vertexIds =
                    IntArray(count) { i ->
                        val p = face.positions.vectorAt(i).cleanZero()
                        if (weldCoincidentVertices) {
                            welded.getOrPut(p) {
                                vertices += p
                                vertices.lastIndex
                            }
                        } else {
                            vertices += p
                            vertices.lastIndex
                        }
                    }
                surfaces +=
                    Surface(MeshFace(face.faceIndex, face.positions.copyOf(), face.normals.copyOf(), face.uvs.copyOf(), indices), vertexIds)
                for (offset in indices.indices step 3) {
                    val a = vertexIds[indices[offset]]
                    val b = vertexIds[indices[offset + 1]]
                    val c = vertexIds[indices[offset + 2]]
                    triangles += Triangle(face.faceIndex, a, b, c)
                    for ((x, y) in listOf(a to b, b to c, c to a)) {
                        if (x != y) {
                            val _ = edges.add(Edge(minOf(x, y), maxOf(x, y)))
                        }
                    }
                }
            }
            return EditableStudioMesh(vertices, vertices, surfaces, triangles, edges.toList())
        }

        private fun Vec3.isFinite(): Boolean = x.isFinite() && y.isFinite() && z.isFinite()

        private fun Vec3.cleanZero(): Vec3 =
            Vec3(
                if (x == 0f) 0f else x,
                if (y == 0f) 0f else y,
                if (z == 0f) 0f else z,
            )

        private fun FloatArray.vectorAt(index: Int): Vec3 = Vec3(this[index * 3], this[index * 3 + 1], this[index * 3 + 2])

        private fun FloatArray.setVector(
            index: Int,
            p: Vec3,
        ) {
            this[index * 3] = p.x
            this[index * 3 + 1] = p.y
            this[index * 3 + 2] = p.z
        }

        private fun MeshFace.independentCopy(): MeshFace =
            MeshFace(faceIndex, positions.copyOf(), normals.copyOf(), uvs.copyOf(), indices.copyOf())
    }
}
