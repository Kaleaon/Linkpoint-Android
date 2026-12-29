package app.linkpoint.core.scene

import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure-Kotlin shared unit-space geometry normalizer for Second Life prims, sculpts, and meshes.
 *
 * Unifies the canonical preparation order across viewport rendering, COLLADA export, and ray
 * picking so mirrored (negative-scale) and flexible prims produce identical geometry and
 * positive-determinant transforms:
 * 1. Mirror unit-space vertices/normals across negative scale axes and flip triangle winding on
 *    odd negative-axis counts so transform matrices can always use positive scale magnitudes.
 * 2. Apply optional rest-pose [FlexibleParams.deformFaceInto] at `timeSeconds = 0f` using the
 *    object's world rotation.
 * 3. Apply optional [PlanarUvProjector.applyIfNeeded] projection on the prepared unit-space faces.
 */
object PrimGeometryNormalizer {
    private val REST_POSE_GUST: Float = sin(1.1f) * 0.35f

    /** Bitmask of negative object scale axes: bit 0 = X, bit 1 = Y, bit 2 = Z. */
    fun mirrorMask(sx: Float, sy: Float, sz: Float): Int = (if (sx < 0f) 1 else 0) or (if (sy < 0f) 2 else 0) or (if (sz < 0f) 4 else 0)

    /** Bitmask of negative components in [scale]: bit 0 = X, bit 1 = Y, bit 2 = Z. */
    fun mirrorMask(scale: Vec3): Int = mirrorMask(scale.x, scale.y, scale.z)

    /** Absolute scale magnitudes keeping transform determinants non-negative. */
    fun positiveScale(scale: Vec3): Vec3 = Vec3(abs(scale.x), abs(scale.y), abs(scale.z))

    /**
     * Composes a column-major 4x4 TRS matrix using absolute scale magnitudes so negative-scale
     * mirroring baked into unit-space geometry always pairs with a positive-determinant transform.
     */
    fun composePositiveScaleTrsMatrix(
        worldPos: Vec3,
        worldRot: Quat,
        scale: Vec3,
    ): FloatArray = composeTrsMatrix(
        worldPos,
        worldRot,
        abs(scale.x),
        abs(scale.y),
        abs(scale.z),
    )

    /**
     * Mirror geometry vertices and normals across negative-scaled axes in unit space and flip
     * triangle winding when an odd number of axes are mirrored, keeping positive scale determinants
     * so backface culling and exported COLLADA normals never turn meshes inside-out.
     */
    fun mirrorFace(face: MeshFace, mask: Int): MeshFace {
        if (mask == 0) return face
        val mx = (mask and 1) != 0
        val my = (mask and 2) != 0
        val mz = (mask and 4) != 0
        val p = face.positions.copyOf()
        val n = face.normals.copyOf()
        var i = 0
        while (i + 2 < p.size) {
            if (mx) {
                p[i] = -p[i]
                n[i] = -n[i]
            }
            if (my) {
                p[i + 1] = -p[i + 1]
                n[i + 1] = -n[i + 1]
            }
            if (mz) {
                p[i + 2] = -p[i + 2]
                n[i + 2] = -n[i + 2]
            }
            i += 3
        }
        val flipWinding = (mask.countOneBits() and 1) == 1
        val idx = if (flipWinding) {
            face.indices.copyOf().also { out ->
                var t = 0
                while (t + 2 < out.size) {
                    val tmp = out[t + 1]
                    out[t + 1] = out[t + 2]
                    out[t + 2] = tmp
                    t += 3
                }
            }
        } else {
            face.indices
        }
        return MeshFace(face.faceIndex, p, n, face.uvs, idx, face.skinJoints, face.skinWeights)
    }

    /** Mirror all [faces] according to [mask], returning [faces] directly when [mask] is 0. */
    fun mirrorFaces(faces: List<MeshFace>, mask: Int): List<MeshFace> {
        if (mask == 0 || faces.isEmpty()) return faces
        return faces.map { mirrorFace(it, mask) }
    }

    /** Mirror all [faces] according to negative axes in [scale]. */
    fun mirrorFaces(faces: List<MeshFace>, scale: Vec3): List<MeshFace> = mirrorFaces(faces, mirrorMask(scale))

    /**
     * Applies static rest-pose (`timeSeconds = 0f`) [FlexibleParams.deformFaceInto] deformation to
     * each face in [faces] using [worldRot]. Returns [faces] directly when [flexible] is `null`.
     */
    fun applyRestPoseFlexible(
        faces: List<MeshFace>,
        flexible: FlexibleParams?,
        worldRot: Quat = Quat.IDENTITY,
    ): List<MeshFace> {
        if (flexible == null || faces.isEmpty()) return faces
        return faces.map { face ->
            val vertexCount = face.vertexCount
            if (vertexCount == 0) {
                face
            } else {
                val outPos = FloatArray(vertexCount * 3)
                val outNormals = FloatArray(vertexCount * 3)
                val _ = flexible.deformFaceInto(
                    face = face,
                    timeSeconds = 0f,
                    outPositions = outPos,
                    outNormals = outNormals,
                    worldRot = worldRot,
                )
                MeshFace(
                    faceIndex = face.faceIndex,
                    positions = outPos,
                    normals = outNormals,
                    uvs = face.uvs,
                    indices = face.indices,
                    skinJoints = face.skinJoints,
                    skinWeights = face.skinWeights,
                )
            }
        }
    }

    /**
     * Prepares unit-space [faces] before planar UV projection:
     * 1. Negative-scale mirroring (vertices, normals, odd-axis winding flip).
     * 2. Optional rest-pose flexible deformation at `timeSeconds = 0f`.
     */
    fun prepareUnprojectedUnitSpaceFaces(
        faces: List<MeshFace>,
        scale: Vec3,
        flexible: FlexibleParams? = null,
        worldRot: Quat = Quat.IDENTITY,
    ): List<MeshFace> {
        if (faces.isEmpty()) return faces
        val mirrored = mirrorFaces(faces, scale)
        return applyRestPoseFlexible(mirrored, flexible, worldRot)
    }

    /**
     * Prepares unit-space [faces] through the complete shared pipeline:
     * 1. Negative-scale mirroring (vertices, normals, odd-axis winding flip).
     * 2. Optional rest-pose flexible deformation at `timeSeconds = 0f`.
     * 3. Optional [PlanarUvProjector.applyIfNeeded] UV projection.
     */
    fun prepareUnitSpaceFaces(
        faces: List<MeshFace>,
        scale: Vec3,
        textures: TextureEntry? = null,
        flexible: FlexibleParams? = null,
        worldRot: Quat = Quat.IDENTITY,
    ): List<MeshFace> {
        if (faces.isEmpty()) return faces
        val unprojected = prepareUnprojectedUnitSpaceFaces(
            faces = faces,
            scale = scale,
            flexible = flexible,
            worldRot = worldRot,
        )
        return PlanarUvProjector.applyIfNeeded(unprojected, scale, textures)
    }

    /**
     * Computes local-space half-extent padding (in meters) needed to enclose the maximum tip
     * displacement produced by [FlexibleParams.deformFaceInto] for a prim with [scale] and
     * [worldRot].
     *
     * When [includeWindEnvelope] is `true`, uses the worst-case wind gust amplitude (`1.0f`) so
     * broadphase picking bounds cover both rest-pose and animated sway. When `false`, evaluates
     * the exact static rest-pose (`timeSeconds = 0f`) displacement.
     */
    fun flexibleLocalBendPadding(
        flexible: FlexibleParams,
        scale: Vec3,
        worldRot: Quat = Quat.IDENTITY,
        includeWindEnvelope: Boolean = true,
        windDir: Vec3 = FlexibleParams.DEFAULT_WIND_DIR,
    ): Vec3 {
        val tension = if (flexible.tension.isFinite()) flexible.tension.coerceAtLeast(0.25f) else 1.0f
        val flexScale = ((flexible.softness.coerceIn(0, 3) + 1) * 0.08f) / tension
        val gravity = if (flexible.gravity.isFinite()) flexible.gravity else 0f
        val wind = if (flexible.wind.isFinite()) flexible.wind else 0f
        val fx = if (flexible.force.x.isFinite()) flexible.force.x else 0f
        val fy = if (flexible.force.y.isFinite()) flexible.force.y else 0f
        val fz = if (flexible.force.z.isFinite()) flexible.force.z else 0f

        val sx = if (scale.x.isFinite()) abs(scale.x) else 0f
        val sy = if (scale.y.isFinite()) abs(scale.y) else 0f
        val sz = if (scale.z.isFinite()) abs(scale.z) else 0f

        val padUnitX: Float
        val padUnitY: Float
        val padUnitZ: Float
        if (includeWindEnvelope) {
            val staticLocal = rotateWorldToLocal(fx, fy, -gravity * 0.45f + fz, worldRot)
            val windLocal = rotateWorldToLocal(windDir.x * wind, windDir.y * wind, windDir.z * wind, worldRot)
            padUnitX = (abs(staticLocal.x) + abs(windLocal.x)) * flexScale
            padUnitY = (abs(staticLocal.y) + abs(windLocal.y)) * flexScale
            padUnitZ = (abs(staticLocal.z) + abs(windLocal.z)) * flexScale * 0.5f
        } else {
            val worldForceX = windDir.x * wind * REST_POSE_GUST + fx
            val worldForceY = windDir.y * wind * REST_POSE_GUST + fy
            val worldForceZ = windDir.z * wind * REST_POSE_GUST - gravity * 0.45f + fz
            val localForce = rotateWorldToLocal(worldForceX, worldForceY, worldForceZ, worldRot)
            padUnitX = abs(localForce.x) * flexScale
            padUnitY = abs(localForce.y) * flexScale
            padUnitZ = abs(localForce.z) * flexScale * 0.5f
        }

        val padX = (padUnitX * sx).let { if (it.isFinite() && it > 0f) it else 0f }
        val padY = (padUnitY * sy).let { if (it.isFinite() && it > 0f) it else 0f }
        val padZ = (padUnitZ * sz).let { if (it.isFinite() && it > 0f) it else 0f }
        return Vec3(padX, padY, padZ)
    }

    private fun rotateWorldToLocal(
        wx: Float,
        wy: Float,
        wz: Float,
        worldRot: Quat,
    ): Vec3 {
        val qx = worldRot.x
        val qy = worldRot.y
        val qz = worldRot.z
        val qw = worldRot.w
        if (qx == 0f && qy == 0f && qz == 0f) {
            return Vec3(wx, wy, wz)
        }
        val lenSq = qx * qx + qy * qy + qz * qz + qw * qw
        if (lenSq <= 1e-12f || !lenSq.isFinite()) {
            return Vec3(wx, wy, wz)
        }
        val invLen = 1f / sqrt(lenSq)
        val ix = -qx * invLen
        val iy = -qy * invLen
        val iz = -qz * invLen
        val iw = qw * invLen
        val tx = 2f * (iy * wz - iz * wy)
        val ty = 2f * (iz * wx - ix * wz)
        val tz = 2f * (ix * wy - iy * wx)
        return Vec3(
            wx + iw * tx + (iy * tz - iz * ty),
            wy + iw * ty + (iz * tx - ix * tz),
            wz + iw * tz + (ix * ty - iy * tx),
        )
    }
}
