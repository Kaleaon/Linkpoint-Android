package app.linkpoint.core.scene

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Articulated, anatomically proportioned humanoid system avatar body mesh aligned to
 * [AvatarRig]'s exact bind-pose skeleton and partitioned into Second Life's four classic
 * baked-texture regions (`HEAD`, `UPPER`, `LOWER`, `EYES`).
 *
 * Every vertex carries normalized joint weights into [SKIN], so the system body deforms
 * through the exact same [MeshSkinner] pipeline as rigged mesh attachments and moves in
 * lockstep with worn clothing, hair, and accessories.
 */
object AvatarBodyMesh {
    const val FACE_HEAD = 0
    const val FACE_UPPER = 1
    const val FACE_LOWER = 2
    const val FACE_EYES = 3

    /** Maps each face index of [FACES] to its Second Life baked texture slot. */
    val FACE_TO_BAKED_SLOT: IntArray = intArrayOf(
        AvatarTextureSlots.HEAD_BAKED,
        AvatarTextureSlots.UPPER_BAKED,
        AvatarTextureSlots.LOWER_BAKED,
        AvatarTextureSlots.EYES_BAKED,
    )

    private val SKIN_JOINT_NAMES: List<String> = AvatarRig.JOINTS.map { it.name }

    /** Bind-pose skin matching [AvatarRig.REST_POSITIONS]: identity bindShape + inverse-bind translations. */
    val SKIN: LlMesh.MeshSkin by lazy {
        val identity = floatArrayOf(1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f)
        val invBind = AvatarRig.REST_POSITIONS.map { p ->
            floatArrayOf(1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f, -p.x, -p.y, -p.z, 1f)
        }
        LlMesh.MeshSkin(SKIN_JOINT_NAMES, identity, invBind, null, null)
    }

    /** The four bind-pose system avatar faces (`HEAD`, `UPPER`, `LOWER`, `EYES`). */
    val FACES: List<MeshFace> by lazy {
        listOf(
            buildHeadFace(),
            buildUpperFace(),
            buildLowerFace(),
            buildEyesFace(),
        )
    }

    /** Skin the four system avatar body faces for [pose]. */
    fun skinFor(pose: AvatarPose): List<MeshFace> {
        val pal = MeshSkinner.palette(SKIN, pose)
        return FACES.map { MeshSkinner.skinFace(it, SKIN, pose, pal) }
    }

    // ---- mesh builder helper ------------------------------------------------------------------

    private fun jIdx(name: String): Int = AvatarRig.JOINT_INDEX.getValue(name)

    private class Builder(private val faceIndex: Int) {
        private val pos = ArrayList<Float>()
        private val uvs = ArrayList<Float>()
        private val idx = ArrayList<Int>()
        private val joints = ArrayList<Int>()
        private val weights = ArrayList<Float>()

        fun vertex(
            x: Float, y: Float, z: Float,
            u: Float, v: Float,
            j0: Int, w0: Float,
            j1: Int = 0, w1: Float = 0f,
            j2: Int = 0, w2: Float = 0f,
        ): Int {
            val id = pos.size / 3
            pos += x; pos += y; pos += z
            uvs += u.coerceIn(0f, 1f); uvs += v.coerceIn(0f, 1f)
            val sum = (w0 + w1 + w2).coerceAtLeast(1e-6f)
            joints += j0; joints += j1; joints += j2; joints += 0
            weights += w0 / sum; weights += w1 / sum; weights += w2 / sum; weights += 0f
            return id
        }

        fun tri(a: Int, b: Int, c: Int) {
            idx += a; idx += b; idx += c
        }

        fun quad(a: Int, b: Int, c: Int, d: Int) {
            tri(a, b, c)
            tri(a, c, d)
        }

        fun build(): MeshFace {
            val pArr = pos.toFloatArray()
            val iArr = idx.toIntArray()
            val nArr = computeSmoothNormals(pArr, iArr)
            return MeshFace(
                faceIndex = faceIndex,
                positions = pArr,
                normals = nArr,
                uvs = uvs.toFloatArray(),
                indices = iArr,
                skinJoints = joints.toIntArray(),
                skinWeights = weights.toFloatArray(),
            )
        }
    }

    private fun computeSmoothNormals(p: FloatArray, idx: IntArray): FloatArray {
        val n = FloatArray(p.size)
        var i = 0
        while (i + 2 < idx.size) {
            val a = idx[i] * 3; val b = idx[i + 1] * 3; val c = idx[i + 2] * 3
            val ux = p[b] - p[a]; val uy = p[b + 1] - p[a + 1]; val uz = p[b + 2] - p[a + 2]
            val vx = p[c] - p[a]; val vy = p[c + 1] - p[a + 1]; val vz = p[c + 2] - p[a + 2]
            val nx = uy * vz - uz * vy
            val ny = uz * vx - ux * vz
            val nz = ux * vy - uy * vx
            for (q in intArrayOf(a, b, c)) {
                n[q] += nx; n[q + 1] += ny; n[q + 2] += nz
            }
            i += 3
        }
        var k = 0
        while (k < n.size) {
            val l = sqrt(n[k] * n[k] + n[k + 1] * n[k + 1] + n[k + 2] * n[k + 2])
            if (l > 1e-8f) {
                n[k] /= l; n[k + 1] /= l; n[k + 2] /= l
            } else {
                n[k + 2] = 1f
            }
            k += 3
        }
        return n
    }

    private data class Ring(
        val cx: Float, val cy: Float, val cz: Float,
        val rx: Float, val ry: Float,
        val v: Float,
        val j0: Int, val w0: Float,
        val j1: Int = 0, val w1: Float = 0f,
    )

    /**
     * Loft a closed vertical tube along +Z from bottom ring to top ring.
     * Angle theta = 0 faces +X (front); CCW around +Z produces outward-facing triangles.
     */
    private fun loftZ(
        b: Builder,
        rings: List<Ring>,
        segs: Int,
        capBottom: Boolean,
        capTop: Boolean,
        uvMap: (theta: Float, v: Float) -> Pair<Float, Float>,
        radialDeform: ((ringIdx: Int, theta: Float, rx: Float, ry: Float) -> Pair<Float, Float>)? = null,
    ) {
        val grid = Array(rings.size) { IntArray(segs + 1) }
        for ((rIdx, r) in rings.withIndex()) {
            for (s in 0..segs) {
                // Start seam at back (-X, theta = PI) so front face (+X, theta = 0) has continuous UVs.
                val frac = s.toFloat() / segs
                val theta = (-PI + frac * 2.0 * PI).toFloat()
                val (drx, dry) = radialDeform?.invoke(rIdx, theta, r.rx, r.ry) ?: (r.rx to r.ry)
                val x = r.cx + drx * cos(theta)
                val y = r.cy + dry * sin(theta)
                val (u, v) = uvMap(theta, r.v)
                grid[rIdx][s] = b.vertex(x, y, r.cz, u, v, r.j0, r.w0, r.j1, r.w1)
            }
        }
        for (r in 0 until rings.size - 1) {
            for (s in 0 until segs) {
                b.quad(grid[r][s], grid[r][s + 1], grid[r + 1][s + 1], grid[r + 1][s])
            }
        }
        if (capBottom) {
            val first = rings.first()
            val (cu, cv) = uvMap(0f, first.v)
            val center = b.vertex(first.cx, first.cy, first.cz, cu, cv, first.j0, first.w0, first.j1, first.w1)
            for (s in 0 until segs) b.tri(center, grid[0][s + 1], grid[0][s])
        }
        if (capTop) {
            val last = rings.last()
            val (cu, cv) = uvMap(0f, last.v)
            val center = b.vertex(last.cx, last.cy, last.cz, cu, cv, last.j0, last.w0, last.j1, last.w1)
            val top = rings.size - 1
            for (s in 0 until segs) b.tri(center, grid[top][s], grid[top][s + 1])
        }
    }

    /**
     * Loft a limb along the Y axis (left arm: dir = +1 along +Y; right arm: dir = -1 along -Y).
     */
    private fun loftY(
        b: Builder,
        rings: List<Ring>,
        segs: Int,
        dirY: Float,
        capStart: Boolean,
        capEnd: Boolean,
        uRange: Pair<Float, Float>,
    ) {
        val grid = Array(rings.size) { IntArray(segs + 1) }
        for ((rIdx, r) in rings.withIndex()) {
            for (s in 0..segs) {
                val frac = s.toFloat() / segs
                val theta = (frac * 2.0 * PI).toFloat()
                // Flip Z sign for +Y vs -Y so triangle winding is always outward-facing.
                val x = r.cx + r.rx * cos(theta)
                val z = r.cz + (if (dirY > 0f) -r.ry else r.ry) * sin(theta)
                val u = uRange.first + frac * (uRange.second - uRange.first)
                grid[rIdx][s] = b.vertex(x, r.cy, z, u, r.v, r.j0, r.w0, r.j1, r.w1)
            }
        }
        for (r in 0 until rings.size - 1) {
            for (s in 0 until segs) {
                b.quad(grid[r][s], grid[r][s + 1], grid[r + 1][s + 1], grid[r + 1][s])
            }
        }
        if (capStart) {
            val first = rings.first()
            val c = b.vertex(first.cx, first.cy, first.cz, (uRange.first + uRange.second) * 0.5f, first.v, first.j0, first.w0, first.j1, first.w1)
            for (s in 0 until segs) b.tri(c, grid[0][s + 1], grid[0][s])
        }
        if (capEnd) {
            val last = rings.last()
            val c = b.vertex(last.cx, last.cy, last.cz, (uRange.first + uRange.second) * 0.5f, last.v, last.j0, last.w0, last.j1, last.w1)
            val end = rings.size - 1
            for (s in 0 until segs) b.tri(c, grid[end][s], grid[end][s + 1])
        }
    }

    // ---- Face 0: Head & Neck (TEX_HEAD_BAKED) -------------------------------------------------

    private fun buildHeadFace(): MeshFace {
        val b = Builder(FACE_HEAD)
        val neck = jIdx("mNeck")
        val head = jIdx("mHead")
        val skull = jIdx("mSkull")

        val rings = listOf(
            // Neck base (overlaps collar cleanly) -> neck -> jaw -> chin -> mouth -> nose -> brow -> cranium -> crown
            Ring(-0.008f, 0f, 0.510f, 0.058f, 0.056f, 0.08f, neck, 0.90f, head, 0.10f),
            Ring(-0.006f, 0f, 0.555f, 0.052f, 0.050f, 0.17f, neck, 0.70f, head, 0.30f),
            Ring(0.000f, 0f, 0.592f, 0.056f, 0.054f, 0.25f, neck, 0.30f, head, 0.70f),
            Ring(0.022f, 0f, 0.618f, 0.072f, 0.064f, 0.34f, head, 0.90f, neck, 0.10f),
            Ring(0.026f, 0f, 0.652f, 0.088f, 0.074f, 0.46f, head, 0.95f, skull, 0.05f),
            Ring(0.022f, 0f, 0.688f, 0.095f, 0.080f, 0.58f, head, 0.75f, skull, 0.25f),
            Ring(0.016f, 0f, 0.725f, 0.098f, 0.082f, 0.70f, skull, 0.60f, head, 0.40f),
            Ring(0.008f, 0f, 0.764f, 0.092f, 0.078f, 0.81f, skull, 0.85f, head, 0.15f),
            Ring(0.002f, 0f, 0.794f, 0.068f, 0.060f, 0.91f, skull, 1.0f),
            Ring(0.000f, 0f, 0.812f, 0.026f, 0.024f, 0.98f, skull, 1.0f),
        )
        // SL Head UV template: front face (+X, theta = 0) centered at u = 0.5; sides wrap toward 0 and 1.
        loftZ(
            b, rings, segs = 20, capBottom = false, capTop = true,
            uvMap = { theta, v ->
                val u = 0.5f - (theta / (2.0 * PI).toFloat())
                u to v
            },
            radialDeform = { rIdx, theta, rx, ry ->
                // Subtle nose bridge/tip contour on the front (+X) at nose/brow rings.
                val front = cos(theta).coerceAtLeast(0f)
                val nose = if (rIdx == 4 || rIdx == 5) 0.012f * front * front * front else 0f
                (rx + nose) to ry
            },
        )
        return b.build()
    }

    // ---- Face 1: Upper Body & Arms (TEX_UPPER_BAKED) ------------------------------------------

    private fun buildUpperFace(): MeshFace {
        val b = Builder(FACE_UPPER)
        val pelvis = jIdx("mPelvis")
        val torso = jIdx("mTorso")
        val chest = jIdx("mChest")
        val neck = jIdx("mNeck")
        val collarL = jIdx("mCollarLeft"); val shoulderL = jIdx("mShoulderLeft"); val elbowL = jIdx("mElbowLeft"); val wristL = jIdx("mWristLeft")
        val collarR = jIdx("mCollarRight"); val shoulderR = jIdx("mShoulderRight"); val elbowR = jIdx("mElbowRight"); val wristR = jIdx("mWristRight")

        val torsoRings = listOf(
            // Waist-pelvis join -> waist -> lower ribcage -> chest -> upper chest -> shoulders -> neck collar
            Ring(0.004f, 0f, 0.020f, 0.112f, 0.154f, 0.04f, pelvis, 0.75f, torso, 0.25f),
            Ring(0.006f, 0f, 0.095f, 0.104f, 0.136f, 0.14f, torso, 0.80f, pelvis, 0.20f),
            Ring(0.008f, 0f, 0.175f, 0.108f, 0.142f, 0.23f, torso, 0.60f, chest, 0.40f),
            Ring(0.012f, 0f, 0.265f, 0.124f, 0.162f, 0.33f, chest, 0.85f, torso, 0.15f),
            Ring(0.010f, 0f, 0.355f, 0.128f, 0.178f, 0.42f, chest, 0.95f, torso, 0.05f),
            Ring(-0.004f, 0f, 0.435f, 0.105f, 0.184f, 0.48f, chest, 0.80f, neck, 0.20f),
            Ring(-0.010f, 0f, 0.492f, 0.076f, 0.112f, 0.52f, neck, 0.65f, chest, 0.35f),
            Ring(-0.010f, 0f, 0.532f, 0.058f, 0.058f, 0.55f, neck, 0.90f, chest, 0.10f),
        )
        // SL Upper Body UV template: front torso occupies left half (u 0.04..0.48), back occupies right half (u 0.52..0.96).
        loftZ(
            b, torsoRings, segs = 20, capBottom = true, capTop = false,
            uvMap = { theta, v ->
                val isFront = abs(theta) <= (PI * 0.5).toFloat()
                val u = if (isFront) {
                    val t = (theta / (PI * 0.5).toFloat()) * 0.5f + 0.5f // 0..1 across front
                    0.06f + (1f - t) * 0.40f
                } else {
                    val backAng = if (theta > 0f) theta - (PI * 0.5).toFloat() else theta + (1.5 * PI).toFloat()
                    val t = (backAng / PI.toFloat()).coerceIn(0f, 1f)
                    0.54f + t * 0.40f
                }
                u to v
            },
        )

        // Left arm (along +Y, from collar y=0.12 out to fingertips y=0.77)
        val armZ = 0.444f // mShoulderLeft Z = 0.084 + 0.205 + 0.165 - 0.010 = 0.444
        val leftArm = listOf(
            Ring(-0.018f, 0.120f, armZ + 0.006f, 0.064f, 0.068f, 0.58f, collarL, 0.60f, shoulderL, 0.40f),
            Ring(-0.020f, 0.175f, armZ, 0.058f, 0.060f, 0.64f, shoulderL, 0.85f, collarL, 0.15f),
            Ring(-0.021f, 0.285f, armZ, 0.049f, 0.051f, 0.72f, shoulderL, 0.90f, elbowL, 0.10f),
            Ring(-0.021f, 0.412f, armZ, 0.044f, 0.045f, 0.79f, elbowL, 0.65f, shoulderL, 0.35f),
            Ring(-0.020f, 0.520f, armZ, 0.040f, 0.041f, 0.86f, elbowL, 0.85f, wristL, 0.15f),
            Ring(-0.018f, 0.617f, armZ, 0.032f, 0.028f, 0.91f, wristL, 0.90f, elbowL, 0.10f),
            Ring(-0.014f, 0.695f, armZ, 0.042f, 0.018f, 0.95f, wristL, 1.0f),
            Ring(-0.012f, 0.768f, armZ, 0.028f, 0.011f, 0.99f, wristL, 1.0f),
        )
        loftY(b, leftArm, segs = 14, dirY = 1f, capStart = true, capEnd = true, uRange = 0.06f to 0.46f)

        // Right arm (mirrored along -Y)
        val rightArm = listOf(
            Ring(-0.018f, -0.120f, armZ + 0.006f, 0.064f, 0.068f, 0.58f, collarR, 0.60f, shoulderR, 0.40f),
            Ring(-0.020f, -0.175f, armZ, 0.058f, 0.060f, 0.64f, shoulderR, 0.85f, collarR, 0.15f),
            Ring(-0.021f, -0.285f, armZ, 0.049f, 0.051f, 0.72f, shoulderR, 0.90f, elbowR, 0.10f),
            Ring(-0.021f, -0.412f, armZ, 0.044f, 0.045f, 0.79f, elbowR, 0.65f, shoulderR, 0.35f),
            Ring(-0.020f, -0.520f, armZ, 0.040f, 0.041f, 0.86f, elbowR, 0.85f, wristR, 0.15f),
            Ring(-0.018f, -0.617f, armZ, 0.032f, 0.028f, 0.91f, wristR, 0.90f, elbowR, 0.10f),
            Ring(-0.014f, -0.695f, armZ, 0.042f, 0.018f, 0.95f, wristR, 1.0f),
            Ring(-0.012f, -0.768f, armZ, 0.028f, 0.011f, 0.99f, wristR, 1.0f),
        )
        loftY(b, rightArm, segs = 14, dirY = -1f, capStart = true, capEnd = true, uRange = 0.54f to 0.94f)

        return b.build()
    }

    // ---- Face 2: Lower Body & Feet (TEX_LOWER_BAKED) ------------------------------------------

    private fun buildLowerFace(): MeshFace {
        val b = Builder(FACE_LOWER)
        val pelvis = jIdx("mPelvis")
        val hipL = jIdx("mHipLeft"); val kneeL = jIdx("mKneeLeft"); val ankleL = jIdx("mAnkleLeft"); val footL = jIdx("mFootLeft"); val toeL = jIdx("mToeLeft")
        val hipR = jIdx("mHipRight"); val kneeR = jIdx("mKneeRight"); val ankleR = jIdx("mAnkleRight"); val footR = jIdx("mFootRight"); val toeR = jIdx("mToeRight")

        val uvLower: (Float, Float) -> Pair<Float, Float> = { theta, v ->
            val isFront = abs(theta) <= (PI * 0.5).toFloat()
            val u = if (isFront) {
                val t = (theta / (PI * 0.5).toFloat()) * 0.5f + 0.5f
                0.06f + (1f - t) * 0.40f
            } else {
                val backAng = if (theta > 0f) theta - (PI * 0.5).toFloat() else theta + (1.5 * PI).toFloat()
                val t = (backAng / PI.toFloat()).coerceIn(0f, 1f)
                0.54f + t * 0.40f
            }
            u to v
        }

        // Pelvis / Hips block (z = -0.14 up to z = +0.045 overlapping lower torso cleanly)
        val hipRings = listOf(
            Ring(-0.002f, 0f, -0.135f, 0.114f, 0.172f, 0.66f, pelvis, 1.0f),
            Ring(0.002f, 0f, -0.055f, 0.122f, 0.178f, 0.78f, pelvis, 1.0f),
            Ring(0.004f, 0f, 0.035f, 0.114f, 0.156f, 0.92f, pelvis, 1.0f),
        )
        loftZ(b, hipRings, segs = 20, capBottom = true, capTop = true, uvMap = uvLower)

        // Left & right legs + feet
        fun addLeg(side: Float, hip: Int, knee: Int, ankle: Int, foot: Int, toe: Int) {
            val hy = 0.108f * side
            val ky = 0.088f * side
            val ay = 0.086f * side
            val legRings = listOf(
                // Sole / ankle bottom -> ankle -> calf -> knee -> thigh -> hip join
                Ring(0.004f, ay, -1.065f, 0.052f, 0.044f, 0.08f, ankle, 0.50f, foot, 0.50f),
                Ring(0.004f, ay, -0.995f, 0.044f, 0.040f, 0.16f, ankle, 0.85f, knee, 0.15f),
                Ring(0.008f, ay, -0.780f, 0.062f, 0.056f, 0.30f, knee, 0.80f, ankle, 0.20f),
                Ring(0.030f, ky, -0.532f, 0.064f, 0.060f, 0.44f, knee, 0.55f, hip, 0.45f),
                Ring(0.032f, (ky + hy) * 0.5f, -0.295f, 0.084f, 0.082f, 0.58f, hip, 0.90f, knee, 0.10f),
                Ring(0.024f, hy, -0.060f, 0.092f, 0.090f, 0.72f, hip, 0.65f, pelvis, 0.35f),
            )
            loftZ(b, legRings, segs = 14, capBottom = true, capTop = true, uvMap = uvLower)

            // Sculpted foot extending forward along +X from heel (-0.04) to toes (+0.23), sole at z = -1.09
            val footRings = listOf(
                Ring(-0.020f, ay, -1.065f, 0.044f, 0.034f, 0.05f, ankle, 0.60f, foot, 0.40f),
                Ring(0.055f, ay, -1.066f, 0.054f, 0.040f, 0.04f, foot, 0.85f, ankle, 0.15f),
                Ring(0.135f, ay, -1.072f, 0.052f, 0.034f, 0.03f, foot, 0.60f, toe, 0.40f),
                Ring(0.215f, ay, -1.078f, 0.036f, 0.018f, 0.01f, toe, 1.0f),
            )
            // Loft foot along +X using cross-sections in (Y, Z)
            val segs = 12
            val grid = Array(footRings.size) { IntArray(segs + 1) }
            for ((rIdx, r) in footRings.withIndex()) {
                for (s in 0..segs) {
                    val frac = s.toFloat() / segs
                    val theta = (frac * 2.0 * PI).toFloat()
                    // Angle in Y-Z plane: (y = rx * cos, z = ry * sin); tangent x (+X) = (-sin, cos) -> outward!
                    val y = r.cy + r.rx * cos(theta)
                    val z = (r.cz + r.ry * sin(theta)).coerceAtLeast(-AvatarRig.SOLE_TO_PELVIS)
                    val u = if (side > 0f) 0.10f + frac * 0.25f else 0.65f + frac * 0.25f
                    grid[rIdx][s] = b.vertex(r.cx, y, z, u, r.v, r.j0, r.w0, r.j1, r.w1)
                }
            }
            for (r in 0 until footRings.size - 1) {
                for (s in 0 until segs) {
                    b.quad(grid[r][s], grid[r][s + 1], grid[r + 1][s + 1], grid[r + 1][s])
                }
            }
            val heel = footRings.first()
            val hc = b.vertex(heel.cx, heel.cy, heel.cz, 0.2f, heel.v, heel.j0, heel.w0, heel.j1, heel.w1)
            for (s in 0 until segs) b.tri(hc, grid[0][s + 1], grid[0][s])
            val tip = footRings.last()
            val tc = b.vertex(tip.cx, tip.cy, tip.cz, 0.2f, tip.v, tip.j0, tip.w0, tip.j1, tip.w1)
            val last = footRings.size - 1
            for (s in 0 until segs) b.tri(tc, grid[last][s], grid[last][s + 1])
        }

        addLeg(1f, hipL, kneeL, ankleL, footL, toeL)
        addLeg(-1f, hipR, kneeR, ankleR, footR, toeR)
        return b.build()
    }

    // ---- Face 3: Eyes (TEX_EYES_BAKED) --------------------------------------------------------

    private fun buildEyesFace(): MeshFace {
        val b = Builder(FACE_EYES)
        val eyeL = jIdx("mEyeLeft")
        val eyeR = jIdx("mEyeRight")

        fun addEye(jointIdx: Int) {
            val center = AvatarRig.REST_POSITIONS[jointIdx]
            val radius = 0.0155f
            val stacks = 8
            val slices = 12
            val grid = Array(stacks + 1) { IntArray(slices + 1) }
            for (st in 0..stacks) {
                val phi = (-PI * 0.5 + PI * st / stacks).toFloat() // -pi/2 (bottom) .. +pi/2 (top)
                val cp = cos(phi); val sp = sin(phi)
                for (sl in 0..slices) {
                    val theta = (-PI + 2.0 * PI * sl / slices).toFloat()
                    val nx = cp * cos(theta)
                    val ny = cp * sin(theta)
                    val nz = sp
                    // Forward-facing (+X) planar projection onto iris center (0.5, 0.5).
                    val u = (0.5f - ny * 0.42f).coerceIn(0.02f, 0.98f)
                    val v = (0.5f + nz * 0.42f).coerceIn(0.02f, 0.98f)
                    grid[st][sl] = b.vertex(
                        center.x + radius * nx,
                        center.y + radius * ny,
                        center.z + radius * nz,
                        u, v,
                        jointIdx, 1f,
                    )
                }
            }
            for (st in 0 until stacks) {
                for (sl in 0 until slices) {
                    b.quad(grid[st][sl], grid[st][sl + 1], grid[st + 1][sl + 1], grid[st + 1][sl])
                }
            }
        }

        addEye(eyeL)
        addEye(eyeR)
        return b.build()
    }
}
