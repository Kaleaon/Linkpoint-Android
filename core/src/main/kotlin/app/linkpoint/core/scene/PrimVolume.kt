package app.linkpoint.core.scene

import java.util.EnumMap
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/** Geometry for one face of a prim, in the prim's unit space (multiply by the object scale to place it). */
class MeshFace(
    val faceIndex: Int,
    val positions: FloatArray,
    val normals: FloatArray,
    val uvs: FloatArray,
    val indices: IntArray,
    /** Rigged meshes only: four joint indices per vertex (into [MeshSkin.jointNames]); unused slots are 0 with weight 0. */
    val skinJoints: IntArray? = null,
    /** Rigged meshes only: four weights per vertex, normalised to sum to 1 (all zero for a vertex with no influence). */
    val skinWeights: FloatArray? = null,
) {
    val vertexCount: Int get() = positions.size / 3
    val isRigged: Boolean get() = skinJoints != null && skinWeights != null
}

class PrimMesh(val faces: List<MeshFace>) {
    /** Axis-aligned bounds as (minX, minY, minZ, maxX, maxY, maxZ), or null when empty. */
    fun bounds(): FloatArray? {
        var any = false
        val b = floatArrayOf(Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE)
        for (f in faces) {
            for (i in 0 until f.vertexCount) {
                any = true
                for (a in 0..2) {
                    val v = f.positions[i * 3 + a]
                    if (v < b[a]) b[a] = v
                    if (v > b[a + 3]) b[a + 3] = v
                }
            }
        }
        return if (any) b else null
    }

    /**
     * One [MeshFace] per triangle, each with a fresh sequential faceIndex
     * and indices (0, 1, 2). The mesh/sculpt supply needs this: one
     * [LlMesh] submesh face — and [Sculpt.build]'s single grid face even
     * more so — spans the whole shape, so a per-face mean normal is
     * meaningless there; the triangle is the unit whose normal points up
     * or not (water-prims-format.md §4). The sequential indices are
     * triangle ids, NOT the source SL face numbers — [WaterPrimRender]
     * treats them as the surface units, and nothing downstream reads
     * them as SL faces (face-0 colour comes from the [TextureEntry],
     * hiding is by localId). Skin joints/weights are dropped: a water
     * plan is computed on the bind pose, and rigged water is out of
     * scope. Triangles with an out-of-range index are dropped (the
     * decoders already filter, this is defence in depth); degenerate
     * (zero-area) triangles are kept — they contribute no area to a
     * footprint and their vertices are real mesh vertices.
     */
    fun triangulated(): PrimMesh {
        val out = ArrayList<MeshFace>()
        var next = 0
        for (face in faces) {
            val idx = if (face.indices.isNotEmpty()) face.indices else IntArray(face.vertexCount) { it }
            var i = 0
            while (i + 2 < idx.size) {
                val a = idx[i]
                val b = idx[i + 1]
                val c = idx[i + 2]
                if (a in 0 until face.vertexCount && b in 0 until face.vertexCount && c in 0 until face.vertexCount) {
                    out += MeshFace(
                        next++,
                        floatArrayOf(
                            face.positions[a * 3], face.positions[a * 3 + 1], face.positions[a * 3 + 2],
                            face.positions[b * 3], face.positions[b * 3 + 1], face.positions[b * 3 + 2],
                            face.positions[c * 3], face.positions[c * 3 + 1], face.positions[c * 3 + 2],
                        ),
                        floatArrayOf(
                            face.normals[a * 3], face.normals[a * 3 + 1], face.normals[a * 3 + 2],
                            face.normals[b * 3], face.normals[b * 3 + 1], face.normals[b * 3 + 2],
                            face.normals[c * 3], face.normals[c * 3 + 1], face.normals[c * 3 + 2],
                        ),
                        floatArrayOf(
                            face.uvs[a * 2],
                            face.uvs[a * 2 + 1],
                            face.uvs[b * 2],
                            face.uvs[b * 2 + 1],
                            face.uvs[c * 2],
                            face.uvs[c * 2 + 1],
                        ),
                        intArrayOf(0, 1, 2),
                    )
                }
                i += 3
            }
        }
        return PrimMesh(out)
    }
}

/**
 * Builds prim geometry the way Second Life defines it: a 2D profile (circle, square, triangle,
 * half circle) swept along a path (line or circle), with cuts, hollow, twist, taper, top size,
 * shear and revolutions. Face indices follow Second Life `LLVolume` contiguous numbering:
 * linear paths emit path end, outer sides, path begin, inner side, and profile cuts; circular
 * paths emit outer sides, inner side, profile cuts, path end, and path begin.
 */
object PrimVolume {
    const val MIN_CIRCULAR_HOLE_SIZE_X: Float = 0.05f
    const val MAX_CIRCULAR_HOLE_SIZE_X: Float = 1.0f
    const val MIN_CIRCULAR_HOLE_SIZE_Y: Float = 0.05f
    const val MAX_CIRCULAR_HOLE_SIZE_Y: Float = 0.5f
    const val DEFAULT_CIRCULAR_HOLE_SIZE_Y: Float = 0.25f
    private const val SEAM_POSITION_EPSILON: Float = 1e-4f
    private const val SEAM_POSITION_EPSILON_SQ: Float = SEAM_POSITION_EPSILON * SEAM_POSITION_EPSILON
    private const val WELD_NORMAL_EPSILON: Float = 1e-9f
    private val ZERO_NORMAL = Vec3(0f, 0f, 0f)

    private enum class FaceRole {
        PATH_END,
        OUTER_SIDE_0,
        OUTER_SIDE_1,
        OUTER_SIDE_2,
        OUTER_SIDE_3,
        PATH_BEGIN,
        INNER_SIDE,
        PROFILE_CUT_A,
        PROFILE_CUT_B,
    }

    private val LINEAR_FACE_ORDER = listOf(
        FaceRole.PATH_END,
        FaceRole.OUTER_SIDE_0,
        FaceRole.OUTER_SIDE_1,
        FaceRole.OUTER_SIDE_2,
        FaceRole.OUTER_SIDE_3,
        FaceRole.PATH_BEGIN,
        FaceRole.INNER_SIDE,
        FaceRole.PROFILE_CUT_A,
        FaceRole.PROFILE_CUT_B,
    )

    private val CIRCULAR_FACE_ORDER = listOf(
        FaceRole.OUTER_SIDE_0,
        FaceRole.OUTER_SIDE_1,
        FaceRole.OUTER_SIDE_2,
        FaceRole.OUTER_SIDE_3,
        FaceRole.INNER_SIDE,
        FaceRole.PROFILE_CUT_A,
        FaceRole.PROFILE_CUT_B,
        FaceRole.PATH_END,
        FaceRole.PATH_BEGIN,
    )

    private fun outerSideRole(edgeIndex: Int): FaceRole = when (edgeIndex) {
        0 -> FaceRole.OUTER_SIDE_0
        1 -> FaceRole.OUTER_SIDE_1
        2 -> FaceRole.OUTER_SIDE_2
        3 -> FaceRole.OUTER_SIDE_3
        else -> error("Unsupported outer side index: $edgeIndex")
    }

    private class V2(val x: Float, val y: Float)

    private class Loop(
        val pts: List<V2>,
        /** Face role of the segment leaving point j (towards j+1, wrapping for closed loops). */
        val face: Array<FaceRole>,
        /** Whether point j blends smoothly between its two segments. */
        val smooth: BooleanArray,
        val closed: Boolean,
    )

    private class Step(
        val ox: Float,
        val oy: Float,
        val oz: Float,
        val xx: Float,
        val xy: Float,
        val xz: Float,
        val yx: Float,
        val yy: Float,
        val yz: Float,
        val sx: Float,
        val sy: Float,
        val twist: Float,
        val t: Float,
    ) {
        val cosTwist: Float = cos(twist)
        val sinTwist: Float = sin(twist)
    }

    private class FloatBuf(initialCapacity: Int = 64) {
        private var data = FloatArray(initialCapacity.coerceAtLeast(16))
        var size: Int = 0
            private set

        fun ensureCapacity(minCapacity: Int) {
            if (minCapacity <= data.size) return
            var next = data.size
            while (next < minCapacity) next = next shl 1
            data = data.copyOf(next)
        }

        fun add2(a: Float, b: Float) {
            val s = size
            ensureCapacity(s + 2)
            data[s] = a
            data[s + 1] = b
            size = s + 2
        }

        fun add3(a: Float, b: Float, c: Float) {
            val s = size
            ensureCapacity(s + 3)
            data[s] = a
            data[s + 1] = b
            data[s + 2] = c
            size = s + 3
        }

        fun toFloatArray(): FloatArray = data.copyOf(size)
    }

    private class IntBuf(initialCapacity: Int = 64) {
        var data = IntArray(initialCapacity.coerceAtLeast(16))
            private set
        var size: Int = 0
            private set

        fun ensureCapacity(minCapacity: Int) {
            if (minCapacity <= data.size) return
            var next = data.size
            while (next < minCapacity) next = next shl 1
            data = data.copyOf(next)
        }

        fun add(v: Int) {
            val s = size
            ensureCapacity(s + 1)
            data[s] = v
            size = s + 1
        }

        fun add2(a: Int, b: Int) {
            val s = size
            ensureCapacity(s + 2)
            data[s] = a
            data[s + 1] = b
            size = s + 2
        }

        fun add3(a: Int, b: Int, c: Int) {
            val s = size
            ensureCapacity(s + 3)
            data[s] = a
            data[s + 1] = b
            data[s + 2] = c
            size = s + 3
        }

        fun add4(a: Int, b: Int, c: Int, d: Int) {
            val s = size
            ensureCapacity(s + 4)
            data[s] = a
            data[s + 1] = b
            data[s + 2] = c
            data[s + 3] = d
            size = s + 4
        }

        fun toIntArray(): IntArray = data.copyOf(size)
    }

    // ---- profile shapes ---------------------------------------------------------------------------

    private val POLY_1 = listOf(V2(-.5f, -.5f), V2(.5f, -.5f), V2(.5f, .5f), V2(-.5f, .5f))
    private val POLY_2 = listOf(V2(-.5f, -.5f), V2(.5f, -.5f), V2(0f, .5f))
    private val POLY_3 = listOf(V2(-.5f, -.433f), V2(.5f, -.433f), V2(0f, .433f))
    private val POLY_4 = listOf(V2(-.5f, -.5f), V2(.5f, -.5f), V2(-.5f, .5f))
    private val CUM_1 = computeCum(POLY_1)
    private val CUM_2 = computeCum(POLY_2)
    private val CUM_3 = computeCum(POLY_3)
    private val CUM_4 = computeCum(POLY_4)
    private val CORNERS_1 = computeCorners(CUM_1)
    private val CORNERS_2 = computeCorners(CUM_2)
    private val CORNERS_3 = computeCorners(CUM_3)
    private val CORNERS_4 = computeCorners(CUM_4)
    private val EMPTY_FLOATS = FloatArray(0)

    private fun computeCum(poly: List<V2>): FloatArray {
        val c = FloatArray(poly.size + 1)
        for (i in poly.indices) {
            val a = poly[i]
            val b = poly[(i + 1) % poly.size]
            c[i + 1] = c[i] + sqrt((b.x - a.x) * (b.x - a.x) + (b.y - a.y) * (b.y - a.y))
        }
        return c
    }

    private fun computeCorners(c: FloatArray): FloatArray {
        val total = c.last()
        return FloatArray(c.size - 1) { c[it] / total }
    }

    private fun polygon(kind: Int): List<V2>? = when (kind) {
        1 -> POLY_1
        2 -> POLY_2
        3 -> POLY_3
        4 -> POLY_4
        else -> null // 0 circle, 5 half circle
    }

    private fun cumForKind(kind: Int): FloatArray? = when (kind) {
        1 -> CUM_1
        2 -> CUM_2
        3 -> CUM_3
        4 -> CUM_4
        else -> null
    }

    private fun pointAt(kind: Int, s: Float): V2 {
        val poly = polygon(kind)
        if (poly == null) {
            if (kind == 5) {
                val a = (-0.5 + s) * PI
                return V2((0.5 * cos(a)).toFloat(), (0.5 * sin(a)).toFloat())
            }
            val a = 2.0 * PI * s
            return V2((0.5 * cos(a)).toFloat(), (0.5 * sin(a)).toFloat())
        }
        val c = cumForKind(kind)!!
        val d = s * c.last()
        var i = 0
        while (i < poly.size - 1 && d > c[i + 1]) i++
        val seg = c[i + 1] - c[i]
        val f = if (seg > 0f) ((d - c[i]) / seg).coerceIn(0f, 1f) else 0f
        val a = poly[i]
        val b = poly[(i + 1) % poly.size]
        return V2(a.x + (b.x - a.x) * f, a.y + (b.y - a.y) * f)
    }

    private fun edgeAt(kind: Int, s: Float): Int {
        val poly = polygon(kind) ?: return 0
        val c = cumForKind(kind)!!
        val d = s * c.last()
        var i = 0
        while (i < poly.size - 1 && d >= c[i + 1] - 1e-6f) i++
        return i
    }

    private fun corners(kind: Int): FloatArray = when (kind) {
        1 -> CORNERS_1
        2 -> CORNERS_2
        3 -> CORNERS_3
        4 -> CORNERS_4
        else -> EMPTY_FLOATS
    }

    private fun hasNearCorner(corners: FloatArray, s: Float): Boolean {
        for (i in corners.indices) {
            if (abs(corners[i] - s) < 1e-5f) return true
        }
        return false
    }

    // ---- profile loops ----------------------------------------------------------------------------

    private class Profile(val loops: List<Loop>, val hollow: Boolean, val open: Boolean, val halfCircle: Boolean)

    private fun profile(p: PrimParams, detail: Int): Profile {
        val kind = p.profileCurve and 0x0F
        val holeKind = when (p.profileCurve and 0xF0) {
            0x10 -> 0
            0x20 -> 1
            0x30 -> 2
            else -> kind
        }
        val b = p.profileBegin.coerceIn(0f, 0.99f)
        val e = p.profileEnd.coerceIn(b + 0.01f, 1f)
        val poly = polygon(kind)
        val full = b <= 1e-4f && e >= 0.9999f
        val hollowAmt = if (p.profileHollow > 0.001f) p.profileHollow.coerceIn(0f, 0.95f) else 0f

        if (kind == 5) {
            val n = max(3, ceil(detail / 2.0 * (e - b)).toInt() + 1)
            val pts = (0 until n).map { pointAt(5, b + (e - b) * it / (n - 1)) }
            val outerLoop = Loop(
                pts,
                Array(n) { FaceRole.OUTER_SIDE_0 },
                BooleanArray(n) { it in 1 until n - 1 },
                false,
            )
            val cutBegin = b > 1e-4f
            val cutEnd = e < 0.9999f
            val loops = ArrayList<Loop>(4)
            loops += outerLoop
            if (hollowAmt <= 0f) {
                if (cutBegin) {
                    loops += Loop(
                        listOf(V2(0f, 0f), pts.first()),
                        Array(2) { FaceRole.PROFILE_CUT_A },
                        booleanArrayOf(false, false),
                        false,
                    )
                }
                if (cutEnd) {
                    loops += Loop(
                        listOf(pts.last(), V2(0f, 0f)),
                        Array(2) { FaceRole.PROFILE_CUT_B },
                        booleanArrayOf(false, false),
                        false,
                    )
                }
                return Profile(loops, false, true, true)
            }
            val innerPts = pts.asReversed().map { V2(it.x * hollowAmt, it.y * hollowAmt) }
            val innerLoop = Loop(
                innerPts,
                Array(n) { FaceRole.INNER_SIDE },
                BooleanArray(n) { it in 1 until n - 1 },
                false,
            )
            loops += innerLoop
            if (cutBegin) {
                loops += Loop(
                    listOf(innerPts.last(), pts.first()),
                    Array(2) { FaceRole.PROFILE_CUT_A },
                    booleanArrayOf(false, false),
                    false,
                )
            }
            if (cutEnd) {
                loops += Loop(
                    listOf(pts.last(), innerPts.first()),
                    Array(2) { FaceRole.PROFILE_CUT_B },
                    booleanArrayOf(false, false),
                    false,
                )
            }
            return Profile(loops, true, true, true)
        }

        // Sample parameters along the perimeter: ends, corners of either shape, and arc samples for circles.
        val outerCorners = corners(kind)
        val holeCorners = if (hollowAmt > 0f) corners(holeKind) else EMPTY_FLOATS
        val arcCount = if (kind == 0 || (hollowAmt > 0f && holeKind == 0)) max(2, ceil(detail * (e - b)).toInt()) else 0
        val rawSamples = FloatArray(2 + outerCorners.size + holeCorners.size + arcCount)
        var rawCount = 0
        rawSamples[rawCount++] = b
        rawSamples[rawCount++] = e
        for (i in outerCorners.indices) {
            val c = outerCorners[i]
            if (c > b + 1e-5f && c < e - 1e-5f) rawSamples[rawCount++] = c
        }
        if (hollowAmt > 0f) {
            for (i in holeCorners.indices) {
                val c = holeCorners[i]
                if (c > b + 1e-5f && c < e - 1e-5f) rawSamples[rawCount++] = c
            }
        }
        if (arcCount > 0) {
            for (i in 1 until arcCount) rawSamples[rawCount++] = b + (e - b) * i / arcCount
        }
        java.util.Arrays.sort(rawSamples, 0, rawCount)
        var uniqueCount = 0
        for (i in 0 until rawCount) {
            val v = rawSamples[i]
            if (uniqueCount == 0 || v != rawSamples[uniqueCount - 1]) {
                rawSamples[uniqueCount++] = v
            }
        }
        val sCount = if (full && uniqueCount > 0) uniqueCount - 1 else uniqueCount

        val outer = ArrayList<V2>(sCount)
        for (i in 0 until sCount) outer.add(pointAt(kind, rawSamples[i]))
        fun edgeFace(s0: Float, s1: Float) = outerSideRole(if (poly == null) 0 else edgeAt(kind, (s0 + s1) / 2f))
        val nSeg = if (full) sCount else sCount - 1
        val outerFace = Array(sCount) { j ->
            if (j < nSeg) edgeFace(rawSamples[j], if (j + 1 < sCount) rawSamples[j + 1] else e) else FaceRole.OUTER_SIDE_0
        }
        fun smoothOuter(j: Int): Boolean {
            val s = rawSamples[j]
            if (!full && (j == 0 || j == sCount - 1)) return false
            return poly == null || !hasNearCorner(outerCorners, s)
        }

        if (hollowAmt <= 0f) {
            if (full) {
                return Profile(listOf(Loop(outer, outerFace, BooleanArray(outer.size) { smoothOuter(it) }, true)), false, false, false)
            }
            // Pie: centre point plus the arc, closed through the centre; the two straight edges are the cut faces.
            val pts = ArrayList<V2>(outer.size + 1)
            pts.add(V2(0f, 0f))
            pts.addAll(outer)
            val face = Array(pts.size) { j ->
                when {
                    j == 0 -> FaceRole.PROFILE_CUT_A
                    j < outer.size -> outerFace[j - 1]
                    else -> FaceRole.PROFILE_CUT_B
                }
            }
            val smooth = BooleanArray(pts.size) { it != 0 && smoothOuter(it - 1) }
            return Profile(listOf(Loop(pts, face, smooth, true)), false, true, false)
        }

        val holeSc = hollowAmt
        val inner = ArrayList<V2>(sCount)
        for (i in 0 until sCount) {
            val pt = pointAt(holeKind, rawSamples[i])
            inner.add(V2(pt.x * holeSc, pt.y * holeSc))
        }
        fun smoothInner(j: Int): Boolean = if (!full && (j == 0 || j == sCount - 1)) false else holeKind == 0 || !hasNearCorner(holeCorners, rawSamples[j])
        if (full) {
            val rev = inner.reversed()
            return Profile(
                listOf(
                    Loop(outer, outerFace, BooleanArray(outer.size) { smoothOuter(it) }, true),
                    Loop(rev, Array(rev.size) { FaceRole.INNER_SIDE }, BooleanArray(rev.size) { smoothInner(rev.size - 1 - it) }, true),
                ),
                true,
                false,
                false,
            )
        }
        // Open and hollow: outer arc forward, a cut edge, inner arc backward, a cut edge back to the start.
        val pts = outer + inner.reversed()
        val k = outer.size
        val face = Array(pts.size) { j ->
            when {
                j < k - 1 -> outerFace[j]
                j == k - 1 -> FaceRole.PROFILE_CUT_B
                j < pts.size - 1 -> FaceRole.INNER_SIDE
                else -> FaceRole.PROFILE_CUT_A
            }
        }
        val smooth = BooleanArray(pts.size) { j -> if (j < k) smoothOuter(j) else smoothInner(pts.size - 1 - j) }
        return Profile(listOf(Loop(pts, face, smooth, true)), true, true, false)
    }

    // ---- paths ------------------------------------------------------------------------------------

    private fun taperScale(taper: Float, t: Float) = if (taper >= 0f) 1f + (1f - taper - 1f) * t else (1f + taper) + (1f - (1f + taper)) * t

    private fun path(p: PrimParams, kind: Int, halfCircle: Boolean, detail: Int): Triple<List<Step>, Boolean, Boolean> {
        val b = p.pathBegin.coerceIn(0f, 0.99f)
        val e = p.pathEnd.coerceIn(b + 0.01f, 1f)
        val twistSpan = abs(p.twist - p.twistBegin) * PI.toFloat()
        val circle2 = (p.pathCurve and 0xF0) == 0x30
        val circle = (p.pathCurve and 0xF0) == 0x20 || circle2
        if (!circle) {
            val n = 2 + ceil(twistSpan / (PI / 12)).toInt().coerceAtMost(48)
            val steps = (0 until n).map { k ->
                val t = b + (e - b) * k / (n - 1)
                Step(
                    p.shearX * (t - 0.5f), p.shearY * (t - 0.5f), t - 0.5f, 1f, 0f, 0f, 0f, 1f, 0f,
                    taperScale(1f - p.pathScaleX, t) * taperScale(p.taperX, t),
                    taperScale(1f - p.pathScaleY, t) * taperScale(p.taperY, t),
                    (p.twistBegin + (p.twist - p.twistBegin) * t) * PI.toFloat(), t,
                )
            }
            return Triple(steps, false, false)
        }
        val rev = p.revolutions.coerceIn(1f, 4f)
        val n = max(3, ceil(detail * rev * (e - b)).toInt() + 1)
        val tubeX: Float
        val tubeY: Float
        val r0: Float
        val clampedHoleX: Float
        if (halfCircle) {
            tubeX = p.pathScaleX
            tubeY = p.pathScaleY
            r0 = 0f
            clampedHoleX = p.pathScaleX
        } else {
            // Exact Second Life LLPath::genNGon circular-path hole-size mapping:
            // ObjectDecoder decodes wire bytes as (200 - wire) * 0.01f = 2 - slPathScale, giving
            // holeX in [0.05, 1.0] (axial width along Z) and holeY in [0.05, 0.5] (radial tube
            // diameter in XY). With unit profile radius 0.5:
            //   outerRadius = r0 + tubeX / 2 = 0.5
            //   innerRadius = r0 - tubeX / 2 = 0.5 - holeY
            //   zExtent     = [-holeX / 2, +holeX / 2]
            clampedHoleX = (if (p.pathScaleX.isFinite()) p.pathScaleX else 1f).coerceIn(MIN_CIRCULAR_HOLE_SIZE_X, MAX_CIRCULAR_HOLE_SIZE_X)
            val clampedHoleY = (if (p.pathScaleY.isFinite()) p.pathScaleY else DEFAULT_CIRCULAR_HOLE_SIZE_Y).coerceIn(MIN_CIRCULAR_HOLE_SIZE_Y, MAX_CIRCULAR_HOLE_SIZE_Y)
            tubeX = clampedHoleY
            tubeY = clampedHoleX
            r0 = 0.5f - tubeX * 0.5f
        }
        val radiusOffset = if (p.radiusOffset.isFinite()) p.radiusOffset else 0f
        val skew = if (p.skew.isFinite()) p.skew else 0f
        val taperX = if (p.taperX.isFinite()) p.taperX else 0f
        val taperY = if (p.taperY.isFinite()) p.taperY else 0f
        val shearX = if (p.shearX.isFinite()) p.shearX else 0f
        val shearY = if (p.shearY.isFinite()) p.shearY else 0f
        val radiusStart = r0 * if (radiusOffset < 0f) 1f + radiusOffset else 1f
        val radiusEnd = r0 * if (radiusOffset > 0f) 1f - radiusOffset else 1f
        val steps = (0 until n).map { k ->
            val t = b + (e - b) * k / (n - 1)
            val a = (2.0 * PI * rev * t).toFloat()
            val c = cos(a)
            val s = sin(a)
            val radius = radiusStart + (radiusEnd - radiusStart) * t
            val alternateOffset = if (circle2 && k % 2 == 0) {
                0.5f
            } else if (circle2) {
                -0.5f
            } else {
                0f
            }
            Step(
                radius * c + shearY * radius * s,
                radius * s,
                (t - 0.5f) * skew + shearX * radius * s + alternateOffset,
                c, s, 0f, 0f, 0f, 1f,
                tubeX * (1f - kotlin.math.abs(skew)) * taperScale(taperX, t), tubeY * taperScale(taperY, t),
                (p.twistBegin + (p.twist - p.twistBegin) * t) * PI.toFloat(), t,
            )
        }
        val closedRing =
            b <= 1e-4f && e >= 0.9999f && abs(rev - 1f) < 1e-3f &&
                abs(radiusOffset) < 1e-3f && abs(skew) < 1e-3f &&
                abs(taperX) < 1e-3f && abs(taperY) < 1e-3f &&
                abs(p.twist - p.twistBegin) < 1e-3f && (!circle2 || clampedHoleX >= 0.99f)
        return Triple(steps, closedRing, true)
    }

    // ---- assembly ---------------------------------------------------------------------------------

    private class Builder {
        val pos = FloatBuf(96)
        val uv = FloatBuf(64)
        val idx = IntBuf(96)
        val weldPairs = IntBuf(32)
        val weldFanVerts = IntBuf(16)
        val weldFanSizes = IntBuf(8)
        val vertexCount get() = pos.size / 3

        fun reserveGrid(vertexDelta: Int, indexDelta: Int) {
            pos.ensureCapacity(pos.size + vertexDelta * 3)
            uv.ensureCapacity(uv.size + vertexDelta * 2)
            idx.ensureCapacity(idx.size + indexDelta)
        }

        fun addPlaced(s: Step, x: Float, y: Float, u: Float, v: Float): Int {
            val cx = x * s.sx
            val cy = y * s.sy
            val rx = cx * s.cosTwist - cy * s.sinTwist
            val ry = cx * s.sinTwist + cy * s.cosTwist
            val vIdx = vertexCount
            pos.add3(
                s.ox + s.xx * rx + s.yx * ry,
                s.oy + s.xy * rx + s.yy * ry,
                s.oz + s.xz * rx + s.yz * ry,
            )
            uv.add2(u, v)
            return vIdx
        }

        fun tri(a: Int, b: Int, c: Int) {
            idx.add3(a, b, c)
        }

        fun weldPair(a: Int, b: Int) {
            weldPairs.add2(a, b)
        }

        fun weldQuad(a: Int, b: Int, c: Int, d: Int) {
            weldFanVerts.add4(a, b, c, d)
            weldFanSizes.add(4)
        }

        fun weldStridedFan(start: Int, stride: Int, count: Int) {
            if (count < 2) return
            weldFanVerts.ensureCapacity(weldFanVerts.size + count)
            var v = start
            for (i in 0 until count) {
                weldFanVerts.add(v)
                v += stride
            }
            weldFanSizes.add(count)
        }

        fun build(index: Int): MeshFace {
            val p = pos.toFloatArray()
            val iArr = idx.toIntArray()
            val normals = FloatArray(p.size)
            computeSmoothNormalsInto(p, iArr, normals, fallback = ZERO_NORMAL)
            // Apply multi-vertex pole/tip/corner fans before 2-vertex seam pairs so degenerate
            // fan vertices inherit the full fan normal rather than double-weighting one seam side.
            val fanSizes = weldFanSizes.data
            val fanVerts = weldFanVerts.data
            var fanOffset = 0
            for (g in 0 until weldFanSizes.size) {
                val count = fanSizes[g]
                weldCoincidentNormalsSlice(p, normals, fanVerts, fanOffset, count)
                fanOffset += count
            }
            val pairData = weldPairs.data
            var pi = 0
            while (pi + 1 < weldPairs.size) {
                weldCoincidentNormalPair(p, normals, pairData[pi], pairData[pi + 1])
                pi += 2
            }
            var k = 0
            while (k + 2 < normals.size) {
                val nx = normals[k]
                val ny = normals[k + 1]
                val nz = normals[k + 2]
                if (nx * nx + ny * ny + nz * nz < WELD_NORMAL_EPSILON * WELD_NORMAL_EPSILON) {
                    normals[k] = 0f
                    normals[k + 1] = 0f
                    normals[k + 2] = 1f
                }
                k += 3
            }
            return MeshFace(index, p, normals, uv.toFloatArray(), iArr)
        }
    }

    private fun weldCoincidentNormalPair(positions: FloatArray, normals: FloatArray, v0: Int, v1: Int) {
        val o0 = v0 * 3
        val o1 = v1 * 3
        val dx = positions[o1] - positions[o0]
        val dy = positions[o1 + 1] - positions[o0 + 1]
        val dz = positions[o1 + 2] - positions[o0 + 2]
        if (dx * dx + dy * dy + dz * dz > SEAM_POSITION_EPSILON_SQ) return
        val sx = normals[o0] + normals[o1]
        val sy = normals[o0 + 1] + normals[o1 + 1]
        val sz = normals[o0 + 2] + normals[o1 + 2]
        val len = sqrt(sx * sx + sy * sy + sz * sz)
        if (len < WELD_NORMAL_EPSILON) return
        val inv = 1f / len
        val nx = sx * inv
        val ny = sy * inv
        val nz = sz * inv
        normals[o0] = nx
        normals[o0 + 1] = ny
        normals[o0 + 2] = nz
        normals[o1] = nx
        normals[o1 + 1] = ny
        normals[o1 + 2] = nz
    }

    private fun weldCoincidentNormalsSlice(
        positions: FloatArray,
        normals: FloatArray,
        verts: IntArray,
        offset: Int,
        count: Int,
    ) {
        if (count < 2) return
        val first = verts[offset] * 3
        val fx = positions[first]
        val fy = positions[first + 1]
        val fz = positions[first + 2]
        for (i in 1 until count) {
            val o = verts[offset + i] * 3
            val dx = positions[o] - fx
            val dy = positions[o + 1] - fy
            val dz = positions[o + 2] - fz
            if (dx * dx + dy * dy + dz * dz > SEAM_POSITION_EPSILON_SQ) return
        }
        var sx = 0f
        var sy = 0f
        var sz = 0f
        for (i in 0 until count) {
            val o = verts[offset + i] * 3
            sx += normals[o]
            sy += normals[o + 1]
            sz += normals[o + 2]
        }
        val len = sqrt(sx * sx + sy * sy + sz * sz)
        if (len < WELD_NORMAL_EPSILON) return
        val inv = 1f / len
        val nx = sx * inv
        val ny = sy * inv
        val nz = sz * inv
        for (i in 0 until count) {
            val o = verts[offset + i] * 3
            normals[o] = nx
            normals[o + 1] = ny
            normals[o + 2] = nz
        }
    }

    fun build(params: PrimParams, detail: Int = 24): PrimMesh {
        val prof = profile(params, detail)
        val (steps, closedRing, isCirclePath) = path(params, params.profileCurve and 0x0F, prof.halfCircle, detail)
        val rows = steps.size
        val faces = EnumMap<FaceRole, Builder>(FaceRole::class.java)
        fun face(role: FaceRole) = faces.getOrPut(role) { Builder() }

        val tipCollapsedStart = abs(steps[0].sx) <= SEAM_POSITION_EPSILON && abs(steps[0].sy) <= SEAM_POSITION_EPSILON
        val tipCollapsedEnd = abs(steps[rows - 1].sx) <= SEAM_POSITION_EPSILON && abs(steps[rows - 1].sy) <= SEAM_POSITION_EPSILON

        for (loop in prof.loops) {
            val n = loop.pts.size
            val segCount = if (loop.closed) n else n - 1
            // Group consecutive segments into runs that share vertices (smooth joins) and have one face index.
            var j = 0
            var runCount = 0
            var firstRunBase = -1
            var lastRunBase = -1
            var lastRunCols = 0
            while (j < segCount) {
                var end = j
                while (end + 1 < segCount && loop.smooth[(end + 1) % n] && loop.face[end + 1] == loop.face[j]) end++
                val fb = face(loop.face[j])
                val cols = end - j + 2
                // Cumulative profile length for u (or v on circular paths so poles/latitude run vertically).
                val lens = FloatArray(cols)
                for (c in 1 until cols) {
                    val a = loop.pts[(j + c - 1) % n]
                    val b = loop.pts[(j + c) % n]
                    lens[c] = lens[c - 1] + sqrt((b.x - a.x) * (b.x - a.x) + (b.y - a.y) * (b.y - a.y))
                }
                val total = if (lens.last() > 0f) lens.last() else 1f
                val base = fb.vertexCount
                if (runCount == 0) firstRunBase = base
                lastRunBase = base
                lastRunCols = cols
                runCount++
                fb.reserveGrid(cols * rows, (cols - 1) * (rows - 1) * 6)
                for (c in 0 until cols) {
                    val pt = loop.pts[(j + c) % n]
                    val profFrac = lens[c] / total
                    for (k in 0 until rows) {
                        val step = steps[k]
                        val u = if (isCirclePath) step.t else profFrac
                        val v = if (isCirclePath) profFrac else step.t
                        val _ = fb.addPlaced(step, pt.x, pt.y, u, v)
                    }
                }
                for (c in 0 until cols - 1) {
                    for (k in 0 until rows - 1) {
                        val a = base + c * rows + k
                        val bq = base + (c + 1) * rows + k
                        val cq = base + (c + 1) * rows + k + 1
                        val d = base + c * rows + k + 1
                        if (isCirclePath) {
                            fb.tri(a, cq, bq)
                            fb.tri(a, d, cq)
                        } else {
                            fb.tri(a, bq, cq)
                            fb.tri(a, cq, d)
                        }
                    }
                }
                // Record collapsed pole fans and tapered tip fans before seam pairs so degenerate
                // fan vertices inherit the full fan normal rather than double-weighting one seam side.
                if (prof.halfCircle && rows >= 2) {
                    fb.weldStridedFan(base, 1, rows)
                    fb.weldStridedFan(base + (cols - 1) * rows, 1, rows)
                }
                if (tipCollapsedStart && cols >= 2) {
                    fb.weldStridedFan(base, rows, cols)
                }
                if (tipCollapsedEnd && cols >= 2) {
                    fb.weldStridedFan(base + rows - 1, rows, cols)
                }
                val wrapProfile = loop.closed && loop.smooth[0] && j == 0 && end == segCount - 1
                if (wrapProfile && closedRing) {
                    fb.weldQuad(
                        base,
                        base + rows - 1,
                        base + (cols - 1) * rows,
                        base + (cols - 1) * rows + rows - 1,
                    )
                    for (k in 1 until rows - 1) {
                        fb.weldPair(base + k, base + (cols - 1) * rows + k)
                    }
                    for (c in 1 until cols - 1) {
                        fb.weldPair(base + c * rows, base + c * rows + rows - 1)
                    }
                } else if (wrapProfile) {
                    for (k in 0 until rows) {
                        fb.weldPair(base + k, base + (cols - 1) * rows + k)
                    }
                } else if (closedRing) {
                    for (c in 0 until cols) {
                        fb.weldPair(base + c * rows, base + c * rows + rows - 1)
                    }
                }
                j = end + 1
            }
            if (runCount > 1 && loop.closed && loop.smooth[0] && loop.face[0] == loop.face[segCount - 1]) {
                val fb = face(loop.face[0])
                val lastColOffset = (lastRunCols - 1) * rows
                if (closedRing) {
                    fb.weldQuad(
                        firstRunBase,
                        firstRunBase + rows - 1,
                        lastRunBase + lastColOffset,
                        lastRunBase + lastColOffset + rows - 1,
                    )
                    for (k in 1 until rows - 1) {
                        fb.weldPair(firstRunBase + k, lastRunBase + lastColOffset + k)
                    }
                } else {
                    for (k in 0 until rows) {
                        fb.weldPair(firstRunBase + k, lastRunBase + lastColOffset + k)
                    }
                }
            }
        }

        // Close open path ends, including cut half-circle profiles.
        if (!closedRing) {
            for ((faceRole, k, up) in listOf(Triple(FaceRole.PATH_END, rows - 1, true), Triple(FaceRole.PATH_BEGIN, 0, false))) {
                val outwardUp = if (isCirclePath) !up else up
                val fb = face(faceRole)
                val step = steps[k]
                val ring = prof.loops[0]
                fun addPt(pt: V2): Int = fb.addPlaced(step, pt.x, pt.y, pt.x + 0.5f, pt.y + 0.5f)
                if (!prof.hollow) {
                    val centre = if (prof.open && !prof.halfCircle) ring.pts[0] else V2(0f, 0f)
                    val c = addPt(centre)
                    val start = if (prof.open && !prof.halfCircle) 1 else 0
                    val ids = (start until ring.pts.size).map { addPt(ring.pts[it]) }
                    val last = if (ring.closed && !prof.open) ids.size else ids.size - 1
                    for (i in 0 until last) {
                        val a = ids[i]
                        val b = ids[(i + 1) % ids.size]
                        if (outwardUp) fb.tri(c, a, b) else fb.tri(c, b, a)
                    }
                } else if (!prof.open) {
                    val o = prof.loops[0].pts.map { addPt(it) }
                    val inn = prof.loops[1].pts.reversed().map { addPt(it) }
                    for (i in o.indices) {
                        val i2 = (i + 1) % o.size
                        if (outwardUp) {
                            fb.tri(o[i], o[i2], inn[i2])
                            fb.tri(o[i], inn[i2], inn[i])
                        } else {
                            fb.tri(o[i], inn[i2], o[i2])
                            fb.tri(o[i], inn[i], inn[i2])
                        }
                    }
                } else if (prof.halfCircle) {
                    val o = prof.loops[0].pts.map { addPt(it) }
                    val inn = prof.loops[1].pts.reversed().map { addPt(it) }
                    for (i in 0 until o.size - 1) {
                        if (outwardUp) {
                            fb.tri(o[i], o[i + 1], inn[i + 1])
                            fb.tri(o[i], inn[i + 1], inn[i])
                        } else {
                            fb.tri(o[i], inn[i + 1], o[i + 1])
                            fb.tri(o[i], inn[i], inn[i + 1])
                        }
                    }
                } else {
                    val all = ring.pts
                    val half = all.size / 2
                    val o = (0 until half).map { addPt(all[it]) }
                    val inn = (all.size - 1 downTo half).map { addPt(all[it]) }
                    for (i in 0 until half - 1) {
                        if (outwardUp) {
                            fb.tri(o[i], o[i + 1], inn[i + 1])
                            fb.tri(o[i], inn[i + 1], inn[i])
                        } else {
                            fb.tri(o[i], inn[i + 1], o[i + 1])
                            fb.tri(o[i], inn[i], inn[i + 1])
                        }
                    }
                }
            }
        }

        // Emit faces with contiguous Second Life LLVolume face indices ordered by path topology.
        val faceOrder = if (isCirclePath) CIRCULAR_FACE_ORDER else LINEAR_FACE_ORDER
        val out = ArrayList<MeshFace>(faces.size)
        var nextFaceIndex = 0
        for (role in faceOrder) {
            val builder = faces[role] ?: continue
            if (builder.idx.size > 0) {
                out += builder.build(nextFaceIndex++)
            }
        }
        return PrimMesh(out)
    }
}
