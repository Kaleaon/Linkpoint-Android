package app.linkpoint.core.scene

import app.linkpoint.core.llsd.LlsdBinary
import app.linkpoint.core.llsd.asLlsdList
import app.linkpoint.core.llsd.asLlsdMap
import java.io.ByteArrayOutputStream
import java.util.zip.Inflater
import kotlin.math.sqrt

/** Decodes Second Life mesh assets (LLMesh): an LLSD header, then zlib-compressed LLSD blocks per level of detail. */
object LlMesh {
    internal val LODS = listOf("high_lod", "medium_lod", "low_lod", "lowest_lod")

    /** Byte range of a single compressed block relative to [Header.headerEnd]. */
    data class BlockRange(
        val offset: Int,
        val size: Int,
    ) {
        init {
            require(offset >= 0) { "BlockRange offset must be non-negative: $offset" }
            require(size > 0) { "BlockRange size must be positive: $size" }
        }

        /** Absolute start byte offset within the `.llmesh` asset for a given [headerEnd]. */
        fun fileStart(headerEnd: Int): Int = headerEnd + offset

        /** Absolute inclusive end byte offset within the `.llmesh` asset for a given [headerEnd]. */
        fun fileEndInclusive(headerEnd: Int): Int = headerEnd + offset + size - 1

        /** Absolute exclusive end byte offset within the `.llmesh` asset for a given [headerEnd]. */
        fun fileEndExclusive(headerEnd: Int): Int = headerEnd + offset + size
    }

    /**
     * Parsed LLSD header of a `.llmesh` asset. Geometry LODs (`high_lod`, `medium_lod`,
     * `low_lod`, `lowest_lod`) and optional `skin` ranges are fetched for normal rendering;
     * optional [physicsConvexRange] and [physicsMeshRange] offsets are recorded so the
     * Physics Shapes overlay can fetch them on demand only when enabled.
     */
    data class Header(
        val headerEnd: Int,
        val lodRanges: Map<String, BlockRange>,
        val skinRange: BlockRange?,
        val hasSkin: Boolean = skinRange != null,
        val physicsConvexRange: BlockRange? = null,
        val physicsMeshRange: BlockRange? = null,
    ) {
        val hasPhysicsConvex: Boolean get() = physicsConvexRange != null
        val hasPhysicsMesh: Boolean get() = physicsMeshRange != null

        /**
         * Returns available LOD names ordered for [preferred]: step down to cheaper LODs first,
         * then step up (matching [LlMesh.decode]).
         */
        fun lodFallbackOrder(preferred: String? = null): List<String> {
            val order = if (preferred != null && preferred in LODS) {
                val i = LODS.indexOf(preferred)
                LODS.drop(i) + LODS.take(i).reversed()
            } else if (preferred != null) {
                listOf(preferred) + LODS
            } else {
                LODS
            }
            return order.filter { it in lodRanges }
        }
    }

    /** Result of attempting to parse a potentially partial prefix of a `.llmesh` header. */
    sealed class HeaderParseResult {
        data class Complete(val header: Header) : HeaderParseResult()

        /** The input buffer ended before the LLSD header terminated; caller should fetch more bytes. */
        data object Truncated : HeaderParseResult()
    }

    /** Default maximum inflated size per zlib mesh block (32 MiB) for standard devices. */
    const val DEFAULT_MAX_INFLATED_BYTES: Int = 32 * 1024 * 1024

    /** Reduced maximum inflated size per zlib mesh block (16 MiB) for constrained devices. */
    const val CONSTRAINED_MAX_INFLATED_BYTES: Int = 16 * 1024 * 1024

    private const val INFLATE_SCRATCH_BYTES: Int = 8192
    private const val MIN_INFLATE_BUFFER_BYTES: Int = 4096

    /**
     * Computes the material slot span (`max(faceIndex) + 1`, at least `faces.size`) bounded to
     * `0..MAX_TES`. Returns `0` for empty lists.
     *
     * Sparse meshes omit `NoGeometry` submeshes while preserving each remaining face's original
     * slot index in [MeshFace.faceIndex]; downstream `0 until faceCount` loops need this slot
     * span so trailing material slots are not skipped.
     */
    fun faceSlotCount(faces: List<MeshFace>): Int = faceSlotCountOf(faces) { it.faceIndex }

    /**
     * Generic material slot-span helper for any face list whose elements expose a `faceIndex`.
     *
     * Returns `0` for empty lists, falls back to `faces.size` when all indices are negative,
     * avoids `Int` overflow on huge indices, and clamps the result to [MAX_TES].
     */
    inline fun <T> faceSlotCountOf(faces: List<T>, faceIndexOf: (T) -> Int): Int {
        if (faces.isEmpty()) return 0
        var span = faces.size.coerceAtMost(MAX_TES)
        for (i in faces.indices) {
            val idx = faceIndexOf(faces[i])
            if (idx >= 0) {
                if (idx >= MAX_TES - 1) return MAX_TES
                val candidate = idx + 1
                if (candidate > span) span = candidate
            }
        }
        return span
    }

    /**
     * Minimum share of total vertex skinning weight on head-region joints (`mHead` and descendants)
     * required to classify a decoded rigged mesh as a head-region attachment.
     */
    const val HEAD_REGION_WEIGHT_THRESHOLD: Float = 0.25f

    /**
     * The rig of a skinned mesh: which skeleton joints deform it and how. Matrices are 16 floats in the file's (column
     * major, as the official viewer reads them) order.
     */
    class MeshSkin(
        val jointNames: List<String>,
        val bindShape: FloatArray,
        val inverseBind: List<FloatArray>,
        val altInverseBind: List<FloatArray>?,
        val pelvisOffset: Float?,
    ) {
        /** Joints this viewer's avatar skeleton does not know (custom or Bento bones); informational. */
        val unknownJoints: List<String> get() = jointNames.filterNot { AvatarSkeleton.isKnown(it) }

        /**
         * Whether this skin can affect the shared skeleton pose, via either
         * `alt_inverse_bind_matrix` joint position overrides or a finite non-zero `pelvis_offset`.
         */
        val hasSkeletonOverrides: Boolean
            get() = altInverseBind != null || (pelvisOffset != null && pelvisOffset.isFinite() && pelvisOffset != 0f)

        /** Lazily precomputed static bind invariants shared across posed frames. */
        internal val prepared: MeshSkinner.PreparedSkin by lazy(LazyThreadSafetyMode.PUBLICATION) {
            MeshSkinner.prepareSkin(this)
        }
    }

    class Decoded(val lod: String, val faces: List<MeshFace>, val hasSkin: Boolean, val skin: MeshSkin? = null) {
        /** Lazily precomputed compact per-joint bind-space bounding boxes for posed AABB updates. */
        val jointBounds: MeshSkinner.JointBounds? by lazy(LazyThreadSafetyMode.PUBLICATION) {
            val activeSkin = skin ?: return@lazy null
            MeshSkinner.computeJointBounds(faces, activeSkin.jointNames.size)
        }

        /**
         * Lazily classifies whether this decoded rigged mesh has a significant share
         * (`>= [HEAD_REGION_WEIGHT_THRESHOLD]`) of its total vertex skinning weight on head-region
         * skeleton joints (`mHead` and descendants).
         */
        val isRiggedHeadRegion: Boolean by lazy(LazyThreadSafetyMode.PUBLICATION) {
            val activeSkin = skin ?: return@lazy false
            val jointNames = activeSkin.jointNames
            if (jointNames.isEmpty()) return@lazy false
            val isHeadJoint = BooleanArray(jointNames.size) { i ->
                AvatarRig.isHeadRegionJoint(jointNames[i])
            }
            var anyHeadJoint = false
            for (flag in isHeadJoint) {
                if (flag) {
                    anyHeadJoint = true
                    break
                }
            }
            if (!anyHeadJoint) return@lazy false
            var headWeight = 0.0
            var totalWeight = 0.0
            for (face in faces) {
                val joints = face.skinJoints ?: continue
                val weights = face.skinWeights ?: continue
                val count = minOf(joints.size, weights.size)
                for (i in 0 until count) {
                    val w = weights[i]
                    if (!w.isFinite() || w <= 0f) continue
                    val j = joints[i]
                    if (j !in isHeadJoint.indices) continue
                    totalWeight += w.toDouble()
                    if (isHeadJoint[j]) {
                        headWeight += w.toDouble()
                    }
                }
            }
            totalWeight > 0.0 && (headWeight / totalWeight) >= HEAD_REGION_WEIGHT_THRESHOLD.toDouble()
        }
    }

    /**
     * Parses only the LLSD header at byte 0 of [asset], returning [Header.headerEnd] and validated
     * byte ranges for geometry LODs (`high_lod`, `medium_lod`, `low_lod`, `lowest_lod`) and optional
     * `skin`. Throws [IllegalArgumentException] on truncated or malformed headers.
     */
    fun parseHeader(asset: ByteArray): Header {
        val parsed = LlsdBinary.parse(asset)
        val map = parsed.value.asLlsdMap() ?: throw IllegalArgumentException("Mesh header is not a map")
        fun extractRange(entry: Map<*, *>?): BlockRange? {
            entry ?: return null
            val offset = (entry["offset"] as? Number)?.toInt() ?: return null
            val size = (entry["size"] as? Number)?.toInt() ?: return null
            if (offset < 0 || size <= 0) return null
            if (parsed.end.toLong() + offset.toLong() + size.toLong() > Int.MAX_VALUE.toLong()) return null
            return BlockRange(offset = offset, size = size)
        }
        val lodRanges = LinkedHashMap<String, BlockRange>(LODS.size)
        for (lod in LODS) {
            extractRange(map[lod].asLlsdMap())?.let { lodRanges[lod] = it }
        }
        val skinMap = map["skin"].asLlsdMap()
        val skinRange = extractRange(skinMap)
        val declaredSkin = skinMap?.let { (it["size"] as? Number)?.toInt() ?: 0 }?.let { it > 0 } ?: false
        val physicsConvexRange = extractRange(map["physics_convex"].asLlsdMap())
        val physicsMeshRange = extractRange(map["physics_mesh"].asLlsdMap())
        return Header(
            headerEnd = parsed.end,
            lodRanges = lodRanges,
            skinRange = skinRange,
            hasSkin = declaredSkin || skinRange != null,
            physicsConvexRange = physicsConvexRange,
            physicsMeshRange = physicsMeshRange,
        )
    }

    /**
     * Attempts to parse the LLSD header from a potentially partial prefix [data] (e.g. an initial
     * `Range: bytes=0-4095` HTTP 206 response). Returns [HeaderParseResult.Truncated] when the
     * buffer ends before the LLSD header terminated, or throws [IllegalArgumentException] when the
     * bytes are definitively malformed.
     */
    fun tryParseHeader(data: ByteArray): HeaderParseResult {
        if (data.isEmpty()) return HeaderParseResult.Truncated
        return try {
            HeaderParseResult.Complete(parseHeader(data))
        } catch (e: IllegalArgumentException) {
            val msg = e.message.orEmpty()
            if (msg.startsWith("Truncated") || msg == "Unterminated LLSD header") {
                HeaderParseResult.Truncated
            } else {
                throw e
            }
        }
    }

    /**
     * Decodes a single pre-fetched zlib-compressed LOD slice [lodSliceBytes] and optional
     * zlib-compressed [skinSliceBytes] without requiring the full `.llmesh` archive in memory.
     * Enforces [maxInflatedBytes] on both LOD and skin zlib inflation.
     */
    fun decodeSlice(
        lod: String,
        lodSliceBytes: ByteArray,
        skinSliceBytes: ByteArray? = null,
        declaredSkin: Boolean = skinSliceBytes != null,
        maxInflatedBytes: Int = DEFAULT_MAX_INFLATED_BYTES,
    ): Decoded {
        val safeMaxInflated = maxInflatedBytes.coerceAtLeast(1)
        require(lodSliceBytes.isNotEmpty()) { "Mesh LOD slice is empty" }
        val inflater = Inflater()
        val scratch = ByteArray(INFLATE_SCRATCH_BYTES)
        try {
            val block = LlsdBinary.parse(inflate(lodSliceBytes, 0, lodSliceBytes.size, safeMaxInflated, inflater, scratch))
            val skin = if (skinSliceBytes != null && skinSliceBytes.isNotEmpty()) {
                decodeSkinSlice(skinSliceBytes, safeMaxInflated, inflater, scratch)
            } else {
                null
            }
            val faces = faces(
                block.value.asLlsdList() ?: throw IllegalArgumentException("Mesh block is not an array"),
                skin?.jointNames?.size ?: 0,
            )
            return Decoded(lod, faces, declaredSkin, skin)
        } finally {
            inflater.end()
        }
    }

    /**
     * Decodes a pre-fetched zlib-compressed `physics_mesh` slice into triangle [MeshFace]s.
     * Uses the same LLSD submesh array schema (`Position`, `PositionDomain`, `TriangleList`) as LODs.
     */
    fun decodePhysicsMeshSlice(
        physicsMeshSliceBytes: ByteArray,
        maxInflatedBytes: Int = DEFAULT_MAX_INFLATED_BYTES,
    ): List<MeshFace> {
        val safeMaxInflated = maxInflatedBytes.coerceAtLeast(1)
        require(physicsMeshSliceBytes.isNotEmpty()) { "Mesh physics_mesh slice is empty" }
        val inflater = Inflater()
        val scratch = ByteArray(INFLATE_SCRATCH_BYTES)
        try {
            val block = LlsdBinary.parse(
                inflate(physicsMeshSliceBytes, 0, physicsMeshSliceBytes.size, safeMaxInflated, inflater, scratch),
            )
            return faces(
                block.value.asLlsdList() ?: throw IllegalArgumentException("Mesh physics_mesh block is not an array"),
                jointCount = 0,
            )
        } finally {
            inflater.end()
        }
    }

    /**
     * Decodes a pre-fetched zlib-compressed `physics_convex` slice into renderable convex-hull
     * [MeshFace]s. Supports both decomposed `HullList` + `Positions` hulls and single-hull
     * `BoundingVerts` quantized U16 point sets in `[Min, Max]` domain.
     */
    fun decodePhysicsConvexSlice(
        physicsConvexSliceBytes: ByteArray,
        maxInflatedBytes: Int = DEFAULT_MAX_INFLATED_BYTES,
    ): List<MeshFace> {
        val safeMaxInflated = maxInflatedBytes.coerceAtLeast(1)
        require(physicsConvexSliceBytes.isNotEmpty()) { "Mesh physics_convex slice is empty" }
        val inflater = Inflater()
        val scratch = ByteArray(INFLATE_SCRATCH_BYTES)
        try {
            val parsed = LlsdBinary.parse(
                inflate(physicsConvexSliceBytes, 0, physicsConvexSliceBytes.size, safeMaxInflated, inflater, scratch),
            )
            val m = parsed.value.asLlsdMap()
                ?: throw IllegalArgumentException("Mesh physics_convex block is not a map")
            val min = floats(m["Min"]) ?: floatArrayOf(-0.5f, -0.5f, -0.5f)
            val max = floats(m["Max"]) ?: floatArrayOf(0.5f, 0.5f, 0.5f)
            val out = ArrayList<MeshFace>()

            val hullList = m["HullList"] as? ByteArray
            val positionsBytes = m["Positions"] as? ByteArray
            if (hullList != null && hullList.isNotEmpty() && positionsBytes != null && positionsBytes.size >= 18) {
                var byteOffset = 0
                for ((hullIndex, countByte) in hullList.withIndex()) {
                    val count = countByte.toInt() and 0xFF
                    if (count <= 0) continue
                    val hullBytes = count * 6
                    if (byteOffset + hullBytes > positionsBytes.size) break
                    val pts = decodeQuantizedPositions(positionsBytes, byteOffset, count, min, max)
                    byteOffset += hullBytes
                    buildConvexHullFace(hullIndex, pts)?.let { out += it }
                }
            }

            if (out.isEmpty()) {
                val boundingVerts = m["BoundingVerts"] as? ByteArray
                if (boundingVerts != null && boundingVerts.size >= 18) {
                    val count = boundingVerts.size / 6
                    val pts = decodeQuantizedPositions(boundingVerts, 0, count, min, max)
                    buildConvexHullFace(0, pts)?.let { out += it }
                }
            }

            return out
        } finally {
            inflater.end()
        }
    }

    private fun decodeQuantizedPositions(
        bytes: ByteArray,
        byteOffset: Int,
        count: Int,
        min: FloatArray,
        max: FloatArray,
    ): FloatArray {
        val pos = FloatArray(count * 3)
        for (i in 0 until count) {
            val base = byteOffset + i * 6
            for (a in 0..2) {
                pos[i * 3 + a] = min[a] + u16(bytes, base + a * 2) / 65535f * (max[a] - min[a])
            }
        }
        return pos
    }

    /**
     * Builds a closed triangle fan / convex-hull approximation [MeshFace] from a hull point cloud.
     * For >= 4 non-coplanar points, computes an exact gift-wrapped / incremental convex hull;
     * falls back to the hull's AABB box when points are degenerate or coplanar.
     */
    private fun buildConvexHullFace(faceIndex: Int, pts: FloatArray): MeshFace? {
        val n = pts.size / 3
        if (n < 3) return null
        if (n == 3) {
            val idx = intArrayOf(0, 1, 2)
            return MeshFace(faceIndex, pts, computeSmoothNormals(pts, idx), FloatArray(n * 2), idx)
        }
        // Compute tight AABB of the hull vertices and, for small point clouds (typical SL hulls have 4..64 verts),
        // triangulate outward-facing hull faces via convex hull half-space test.
        val hullIndices = ArrayList<Int>()
        if (n <= 64) {
            val eps = 1e-4f
            for (i in 0 until n) {
                val ax = pts[i * 3]
                val ay = pts[i * 3 + 1]
                val az = pts[i * 3 + 2]
                for (j in i + 1 until n) {
                    val bx = pts[j * 3] - ax
                    val by = pts[j * 3 + 1] - ay
                    val bz = pts[j * 3 + 2] - az
                    for (k in j + 1 until n) {
                        val cx = pts[k * 3] - ax
                        val cy = pts[k * 3 + 1] - ay
                        val cz = pts[k * 3 + 2] - az
                        val nx = by * cz - bz * cy
                        val ny = bz * cx - bx * cz
                        val nz = bx * cy - by * cx
                        val nLenSq = nx * nx + ny * ny + nz * nz
                        if (nLenSq < 1e-10f) continue
                        var posCount = 0
                        var negCount = 0
                        for (m in 0 until n) {
                            if (m == i || m == j || m == k) continue
                            val d = (pts[m * 3] - ax) * nx + (pts[m * 3 + 1] - ay) * ny + (pts[m * 3 + 2] - az) * nz
                            if (d > eps) {
                                posCount++
                            } else if (d < -eps) {
                                negCount++
                            }
                            if (posCount > 0 && negCount > 0) break
                        }
                        if (posCount == 0 && negCount > 0) {
                            hullIndices.add(i)
                            hullIndices.add(j)
                            hullIndices.add(k)
                        } else if (negCount == 0 && posCount > 0) {
                            hullIndices.add(i)
                            hullIndices.add(k)
                            hullIndices.add(j)
                        }
                    }
                }
            }
        }
        if (hullIndices.size >= 12) {
            val idx = hullIndices.toIntArray()
            return MeshFace(faceIndex, pts, computeSmoothNormals(pts, idx), FloatArray(n * 2), idx)
        }
        // Fallback: tight AABB box for degenerate/large hull point clouds.
        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var minZ = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        var maxZ = Float.NEGATIVE_INFINITY
        for (i in 0 until n) {
            val x = pts[i * 3]
            val y = pts[i * 3 + 1]
            val z = pts[i * 3 + 2]
            if (x < minX) minX = x
            if (y < minY) minY = y
            if (z < minZ) minZ = z
            if (x > maxX) maxX = x
            if (y > maxY) maxY = y
            if (z > maxZ) maxZ = z
        }
        if (!minX.isFinite() || !maxX.isFinite()) return null
        val boxPos = floatArrayOf(
            minX, minY, minZ,
            maxX, minY, minZ,
            maxX, maxY, minZ,
            minX, maxY, minZ,
            minX, minY, maxZ,
            maxX, minY, maxZ,
            maxX, maxY, maxZ,
            minX, maxY, maxZ,
        )
        val boxIdx = intArrayOf(
            0, 2, 1, 0, 3, 2,
            4, 5, 6, 4, 6, 7,
            0, 1, 5, 0, 5, 4,
            2, 3, 7, 2, 7, 6,
            1, 2, 6, 1, 6, 5,
            3, 0, 4, 3, 4, 7,
        )
        return MeshFace(faceIndex, boxPos, computeSmoothNormals(boxPos, boxIdx), FloatArray(16), boxIdx)
    }

    /** Decode the best available level of detail, or the one named by [preferred]. Throws on malformed assets. */
    fun decode(
        asset: ByteArray,
        preferred: String? = null,
        maxInflatedBytes: Int = DEFAULT_MAX_INFLATED_BYTES,
    ): Decoded {
        val safeMaxInflated = maxInflatedBytes.coerceAtLeast(1)
        val header = LlsdBinary.parse(asset)
        val map = header.value.asLlsdMap() ?: throw IllegalArgumentException("Mesh header is not a map")
        // Missing/corrupt preferred LOD: step down to cheaper LODs first, then up
        // (Lumiya MeshData walk); jumping straight to high_lod defeats distance LOD.
        val order = if (preferred != null && preferred in LODS) {
            val i = LODS.indexOf(preferred)
            LODS.drop(i) + LODS.take(i).reversed()
        } else if (preferred != null) {
            listOf(preferred) + LODS
        } else {
            LODS
        }
        // A level whose block is cut off or corrupt (seen in real archives) is skipped in favour of the next one.
        var failure: Exception? = null
        val inflater = Inflater()
        val scratch = ByteArray(INFLATE_SCRATCH_BYTES)
        try {
            for (lod in order) {
                val entry = map[lod].asLlsdMap() ?: continue
                val offset = (entry["offset"] as? Number)?.toInt() ?: continue
                val size = (entry["size"] as? Number)?.toInt() ?: continue
                if (size <= 0) continue
                val from = header.end + offset
                if (offset < 0 || from + size > asset.size) {
                    failure = failure ?: IllegalArgumentException("Mesh block is outside the asset")
                    continue
                }
                try {
                    val block = LlsdBinary.parse(inflate(asset, from, size, safeMaxInflated, inflater, scratch))
                    val skin = decodeSkin(asset, header.end, map["skin"].asLlsdMap(), safeMaxInflated, inflater, scratch)
                    val faces = faces(block.value.asLlsdList() ?: throw IllegalArgumentException("Mesh block is not an array"), skin?.jointNames?.size ?: 0)
                    val declared = map["skin"].asLlsdMap()?.let { (it["size"] as? Number)?.toInt() ?: 0 }?.let { it > 0 } ?: false
                    return Decoded(lod, faces, declared, skin)
                } catch (e: Exception) {
                    failure = failure ?: e
                }
            }
        } finally {
            inflater.end()
        }
        failure?.let { throw it }
        throw IllegalArgumentException("Mesh has no geometry")
    }

    /** The rig, or null when the mesh has none or its skin block is unusable (the geometry still loads, unskinned). */
    private fun decodeSkin(
        asset: ByteArray,
        headerEnd: Int,
        entry: Map<*, *>?,
        maxInflatedBytes: Int,
        inflater: Inflater,
        scratch: ByteArray,
    ): MeshSkin? {
        entry ?: return null
        val offset = (entry["offset"] as? Number)?.toInt() ?: return null
        val size = (entry["size"] as? Number)?.toInt() ?: return null
        val from = headerEnd + offset
        if (size <= 0 || offset < 0 || from + size > asset.size) return null
        return decodeSkinBytes(asset, from, size, maxInflatedBytes, inflater, scratch)
    }

    private fun decodeSkinSlice(
        skinSliceBytes: ByteArray,
        maxInflatedBytes: Int,
        inflater: Inflater,
        scratch: ByteArray,
    ): MeshSkin? = decodeSkinBytes(skinSliceBytes, 0, skinSliceBytes.size, maxInflatedBytes, inflater, scratch)

    private fun decodeSkinBytes(
        data: ByteArray,
        off: Int,
        len: Int,
        maxInflatedBytes: Int,
        inflater: Inflater,
        scratch: ByteArray,
    ): MeshSkin? = try {
        val m = LlsdBinary.parse(inflate(data, off, len, maxInflatedBytes, inflater, scratch)).value.asLlsdMap() ?: return null
        val names = m["joint_names"].asLlsdList()?.mapNotNull { it as? String } ?: return null
        if (names.isEmpty() || names.size > 255) return null
        fun matrix(v: Any?): FloatArray? = (v.asLlsdList()?.mapNotNull { (it as? Number)?.toFloat() })?.toFloatArray()?.takeIf { it.size == 16 }
        val inverse = m["inverse_bind_matrix"].asLlsdList()?.map { matrix(it) ?: return null } ?: return null
        if (inverse.size != names.size) return null
        val altList = m["alt_inverse_bind_matrix"].asLlsdList()?.mapNotNull { matrix(it) }
        val alt = altList?.takeIf { it.size == names.size }
        MeshSkin(names, matrix(m["bind_shape_matrix"]) ?: IDENTITY, inverse, alt, (m["pelvis_offset"] as? Number)?.toFloat())
    } catch (_: Exception) {
        null
    }

    private val IDENTITY = floatArrayOf(1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f)

    /**
     * Per-vertex influences: for each vertex up to four (joint u8, weight u16) pairs; a joint byte of 0xFF ends a vertex that
     * has fewer than four (no weight follows it). Influences naming a joint the rig does not have are dropped and the rest
     * renormalised; a vertex left with nothing keeps zero weights.
     */
    private fun weights(raw: ByteArray, vertexCount: Int, jointCount: Int): Pair<IntArray, FloatArray>? {
        val joints = IntArray(vertexCount * 4)
        val w = FloatArray(vertexCount * 4)
        var p = 0
        for (v in 0 until vertexCount) {
            var read = 0 // pairs consumed from the file (at most four per vertex), valid or not
            var kept = 0
            while (read < 4) {
                if (p >= raw.size) return null // truncated: not trustworthy
                val j = raw[p++].toInt() and 0xFF
                if (j == 0xFF) break
                if (p + 2 > raw.size) return null
                val weight = u16(raw, p) / 65535f
                p += 2
                read++
                if (j < jointCount) {
                    joints[v * 4 + kept] = j
                    w[v * 4 + kept] = weight
                    kept++
                }
            }
            var sum = 0f
            for (i in 0 until 4) sum += w[v * 4 + i]
            if (sum > 1e-6f) for (i in 0 until 4) w[v * 4 + i] /= sum
        }
        return joints to w
    }

    private fun inflate(
        data: ByteArray,
        off: Int,
        len: Int,
        maxInflatedBytes: Int,
        inflater: Inflater,
        scratch: ByteArray,
    ): ByteArray {
        inflater.reset()
        inflater.setInput(data, off, len)
        val initialCapacity = (len.toLong() * 4L)
            .coerceIn(minOf(MIN_INFLATE_BUFFER_BYTES, maxInflatedBytes).toLong(), maxInflatedBytes.toLong())
            .toInt()
        val out = ByteArrayOutputStream(initialCapacity)
        while (!inflater.finished()) {
            val n = inflater.inflate(scratch)
            if (n == 0 && (inflater.needsInput() || inflater.needsDictionary())) break
            out.write(scratch, 0, n)
            require(out.size() <= maxInflatedBytes) { "Mesh block is too large" }
        }
        return out.toByteArray()
    }

    private fun floats(v: Any?): FloatArray? = (v.asLlsdList()?.mapNotNull { (it as? Number)?.toFloat() })?.toFloatArray()?.takeIf { it.size >= 3 }

    private fun u16(b: ByteArray, i: Int) = (b[i].toInt() and 0xFF) or ((b[i + 1].toInt() and 0xFF) shl 8)

    private fun faces(submeshes: List<Any?>, jointCount: Int = 0): List<MeshFace> {
        val out = ArrayList<MeshFace>()
        for ((index, sm) in submeshes.withIndex()) {
            val m = sm.asLlsdMap() ?: continue
            if (m["NoGeometry"] == true) continue
            val posBytes = m["Position"] as? ByteArray ?: continue
            val tris = m["TriangleList"] as? ByteArray ?: continue
            val dom = m["PositionDomain"].asLlsdMap()
            val min = floats(dom?.get("Min")) ?: floatArrayOf(-0.5f, -0.5f, -0.5f)
            val max = floats(dom?.get("Max")) ?: floatArrayOf(0.5f, 0.5f, 0.5f)
            val n = posBytes.size / 6
            if (n <= 0) continue
            val pos = FloatArray(n * 3)
            for (i in 0 until n) for (a in 0..2) pos[i * 3 + a] = min[a] + u16(posBytes, i * 6 + a * 2) / 65535f * (max[a] - min[a])

            val u16Count = tris.size / 2
            val rawIndices = IntArray((u16Count / 3) * 3)
            var validCount = 0
            var t = 0
            while (t + 2 < u16Count) {
                val i0 = u16(tris, t * 2)
                val i1 = u16(tris, (t + 1) * 2)
                val i2 = u16(tris, (t + 2) * 2)
                if (i0 < n && i1 < n && i2 < n) {
                    rawIndices[validCount] = i0
                    rawIndices[validCount + 1] = i1
                    rawIndices[validCount + 2] = i2
                    validCount += 3
                }
                t += 3
            }
            val idx = if (validCount == rawIndices.size) rawIndices else rawIndices.copyOf(validCount)

            val nb = m["Normal"] as? ByteArray
            val normals = if (nb != null && nb.size >= n * 6) {
                FloatArray(n * 3).also { arr ->
                    for (i in 0 until n) {
                        val b = i * 3
                        val nx = u16(nb, b * 2) / 65535f * 2f - 1f
                        val ny = u16(nb, (b + 1) * 2) / 65535f * 2f - 1f
                        val nz = u16(nb, (b + 2) * 2) / 65535f * 2f - 1f
                        val len = sqrt(nx * nx + ny * ny + nz * nz)
                        if (len > 1e-6f) {
                            arr[b] = nx / len
                            arr[b + 1] = ny / len
                            arr[b + 2] = nz / len
                        } else {
                            arr[b + 2] = 1f
                        }
                    }
                }
            } else {
                computeSmoothNormals(pos, idx)
            }

            val tb = m["TexCoord0"] as? ByteArray
            val td = m["TexCoord0Domain"].asLlsdMap()
            val tmin = floats(td?.get("Min")?.let { listOf(it.asLlsdList()?.getOrNull(0), it.asLlsdList()?.getOrNull(1), 0f) }) ?: floatArrayOf(0f, 0f, 0f)
            val tmax = floats(td?.get("Max")?.let { listOf(it.asLlsdList()?.getOrNull(0), it.asLlsdList()?.getOrNull(1), 0f) }) ?: floatArrayOf(1f, 1f, 0f)
            val uvs = if (tb != null && tb.size >= n * 4) FloatArray(n * 2) { i -> tmin[i % 2] + u16(tb, i * 2) / 65535f * (tmax[i % 2] - tmin[i % 2]) } else FloatArray(n * 2)
            val rig = if (jointCount > 0) (m["Weights"] as? ByteArray)?.let { weights(it, n, jointCount) } else null
            out += MeshFace(index, pos, normals, uvs, idx, rig?.first, rig?.second)
        }
        return out
    }
}
