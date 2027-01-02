package app.linkpoint.core.scene

import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Authoring mode for the Build Studio Sit Target tab. */
enum class SitTargetMode {
    /** Emits `llSitTarget` into the currently selected prim. */
    SINGLE_PRIM,

    /** Emits a consolidated root-prim `llLinkSitTarget` script across multiple prims in a linkset. */
    LINKSET_SEATS,
}

/**
 * Reference avatar heights used to verify leg, torso, and headroom clearance in the 3D ghost
 * preview. Matches Second Life's Short (1.6 m), Average (1.8 m), and Tall (2.1 m) reference rigs.
 */
enum class SitTargetAvatarHeight(
    val meters: Float,
) {
    SHORT(1.6f),
    AVERAGE(1.8f),
    TALL(2.1f),
    ;

    /** Relative scale factor against [AVERAGE] (1.8 m) for vertical pelvis adjustment. */
    val relativeScale: Float
        get() = meters / AVERAGE.meters
}

/**
 * Seated posture presets derived from [AvatarPoser] skeleton joint rotation conventions
 * (`BoneRotationDeg` in degrees: +pitch pitches forward/down, +yaw turns left, +roll tilts right).
 */
enum class SitTargetPosture(
    val rotations: Map<String, BoneRotationDeg>,
) {
    /** Upright dining/desk chair posture with thighs horizontal and shins vertical. */
    CHAIR(
        rotations = mapOf(
            "mTorso" to BoneRotationDeg(pitchDeg = -4f),
            "mChest" to BoneRotationDeg(pitchDeg = -2f),
            "mHead" to BoneRotationDeg(pitchDeg = 4f),
            "mHipLeft" to BoneRotationDeg(pitchDeg = -86f, yawDeg = 4f, rollDeg = -4f),
            "mHipRight" to BoneRotationDeg(pitchDeg = -86f, yawDeg = -4f, rollDeg = 4f),
            "mKneeLeft" to BoneRotationDeg(pitchDeg = 88f),
            "mKneeRight" to BoneRotationDeg(pitchDeg = 88f),
            "mAnkleLeft" to BoneRotationDeg(pitchDeg = -4f),
            "mAnkleRight" to BoneRotationDeg(pitchDeg = -4f),
            "mShoulderLeft" to BoneRotationDeg(pitchDeg = 18f, yawDeg = 12f, rollDeg = -58f),
            "mShoulderRight" to BoneRotationDeg(pitchDeg = 18f, yawDeg = -12f, rollDeg = 58f),
            "mElbowLeft" to BoneRotationDeg(pitchDeg = -32f, yawDeg = 28f),
            "mElbowRight" to BoneRotationDeg(pitchDeg = -32f, yawDeg = -28f),
        ),
    ),

    /** Relaxed reclined armchair/sofa posture with extended knees and reclined spine. */
    LOUNGE(
        rotations = mapOf(
            "mPelvis" to BoneRotationDeg(pitchDeg = -14f),
            "mTorso" to BoneRotationDeg(pitchDeg = -10f),
            "mChest" to BoneRotationDeg(pitchDeg = -8f),
            "mHead" to BoneRotationDeg(pitchDeg = 14f),
            "mHipLeft" to BoneRotationDeg(pitchDeg = -66f, yawDeg = 8f, rollDeg = -6f),
            "mHipRight" to BoneRotationDeg(pitchDeg = -66f, yawDeg = -8f, rollDeg = 6f),
            "mKneeLeft" to BoneRotationDeg(pitchDeg = 54f),
            "mKneeRight" to BoneRotationDeg(pitchDeg = 54f),
            "mAnkleLeft" to BoneRotationDeg(pitchDeg = 12f),
            "mAnkleRight" to BoneRotationDeg(pitchDeg = 12f),
            "mShoulderLeft" to BoneRotationDeg(pitchDeg = 10f, yawDeg = 16f, rollDeg = -52f),
            "mShoulderRight" to BoneRotationDeg(pitchDeg = 10f, yawDeg = -16f, rollDeg = 52f),
            "mElbowLeft" to BoneRotationDeg(pitchDeg = -24f, yawDeg = 22f),
            "mElbowRight" to BoneRotationDeg(pitchDeg = -24f, yawDeg = -22f),
        ),
    ),

    /** Perched high-stool posture with steeper downward thighs and tucked feet on a footrest. */
    BARSTOOL(
        rotations = mapOf(
            "mTorso" to BoneRotationDeg(pitchDeg = 4f),
            "mChest" to BoneRotationDeg(pitchDeg = -2f),
            "mHead" to BoneRotationDeg(pitchDeg = -2f),
            "mHipLeft" to BoneRotationDeg(pitchDeg = -58f, yawDeg = 5f, rollDeg = -3f),
            "mHipRight" to BoneRotationDeg(pitchDeg = -58f, yawDeg = -5f, rollDeg = 3f),
            "mKneeLeft" to BoneRotationDeg(pitchDeg = 76f),
            "mKneeRight" to BoneRotationDeg(pitchDeg = 76f),
            "mAnkleLeft" to BoneRotationDeg(pitchDeg = 18f),
            "mAnkleRight" to BoneRotationDeg(pitchDeg = 18f),
            "mShoulderLeft" to BoneRotationDeg(pitchDeg = 24f, yawDeg = 14f, rollDeg = -60f),
            "mShoulderRight" to BoneRotationDeg(pitchDeg = 24f, yawDeg = -14f, rollDeg = 60f),
            "mElbowLeft" to BoneRotationDeg(pitchDeg = -46f, yawDeg = 24f),
            "mElbowRight" to BoneRotationDeg(pitchDeg = -46f, yawDeg = -24f),
        ),
    ),

    /** Vehicle driver posture leaning slightly back with arms raised toward a steering wheel. */
    DRIVER(
        rotations = mapOf(
            "mPelvis" to BoneRotationDeg(pitchDeg = -8f),
            "mTorso" to BoneRotationDeg(pitchDeg = -6f),
            "mChest" to BoneRotationDeg(pitchDeg = -4f),
            "mHead" to BoneRotationDeg(pitchDeg = 10f),
            "mHipLeft" to BoneRotationDeg(pitchDeg = -74f, yawDeg = 3f, rollDeg = -3f),
            "mHipRight" to BoneRotationDeg(pitchDeg = -74f, yawDeg = -3f, rollDeg = 3f),
            "mKneeLeft" to BoneRotationDeg(pitchDeg = 58f),
            "mKneeRight" to BoneRotationDeg(pitchDeg = 58f),
            "mAnkleLeft" to BoneRotationDeg(pitchDeg = -10f),
            "mAnkleRight" to BoneRotationDeg(pitchDeg = -10f),
            "mShoulderLeft" to BoneRotationDeg(pitchDeg = -48f, yawDeg = 24f, rollDeg = -42f),
            "mShoulderRight" to BoneRotationDeg(pitchDeg = -48f, yawDeg = -24f, rollDeg = 42f),
            "mElbowLeft" to BoneRotationDeg(pitchDeg = -26f, yawDeg = 32f),
            "mElbowRight" to BoneRotationDeg(pitchDeg = -26f, yawDeg = -32f),
        ),
    ),

    /** Cross-legged / ground-sit posture with bent knees splayed outward and upright torso. */
    FLOOR(
        rotations = mapOf(
            "mTorso" to BoneRotationDeg(pitchDeg = 2f),
            "mHead" to BoneRotationDeg(pitchDeg = 2f),
            "mHipLeft" to BoneRotationDeg(pitchDeg = -96f, yawDeg = 34f, rollDeg = -26f),
            "mHipRight" to BoneRotationDeg(pitchDeg = -96f, yawDeg = -34f, rollDeg = 26f),
            "mKneeLeft" to BoneRotationDeg(pitchDeg = 112f),
            "mKneeRight" to BoneRotationDeg(pitchDeg = 112f),
            "mAnkleLeft" to BoneRotationDeg(pitchDeg = 14f),
            "mAnkleRight" to BoneRotationDeg(pitchDeg = 14f),
            "mShoulderLeft" to BoneRotationDeg(pitchDeg = 14f, yawDeg = 10f, rollDeg = -54f),
            "mShoulderRight" to BoneRotationDeg(pitchDeg = 14f, yawDeg = -10f, rollDeg = 54f),
            "mElbowLeft" to BoneRotationDeg(pitchDeg = -34f, yawDeg = 30f),
            "mElbowRight" to BoneRotationDeg(pitchDeg = -34f, yawDeg = -30f),
        ),
    ),
    ;

    fun toQuaternionMap(): Map<String, Quat> = AvatarPoser.toQuaternionMap(
        AvatarPoseState(
            enabled = true,
            rotations = rotations,
        ),
    )
}

/** Configuration for a single prim's sit target within Build Studio. */
data class SitTargetSeatConfig(
    val linkNumber: Int = 1,
    val primLocalId: Long = 0L,
    val primName: String = "",
    val enabled: Boolean = true,
    val offset: Vec3 = Vec3(0f, 0f, 0.35f),
    val rollDeg: Float = 0f,
    val pitchDeg: Float = 0f,
    val yawDeg: Float = 0f,
    val posture: SitTargetPosture = SitTargetPosture.CHAIR,
) {
    fun clamped(): SitTargetSeatConfig = copy(
        offset = Vec3(
            x = sanitizeFinite(offset.x).coerceIn(-MAX_OFFSET_METERS, MAX_OFFSET_METERS),
            y = sanitizeFinite(offset.y).coerceIn(-MAX_OFFSET_METERS, MAX_OFFSET_METERS),
            z = sanitizeFinite(offset.z).coerceIn(-MAX_OFFSET_METERS, MAX_OFFSET_METERS),
        ),
        rollDeg = normalizeSignedDegrees(rollDeg),
        pitchDeg = normalizeSignedDegrees(pitchDeg),
        yawDeg = normalizeYawDegrees(yawDeg),
    )

    companion object {
        const val MAX_OFFSET_METERS: Float = 5.0f

        private fun sanitizeFinite(v: Float): Float = if (v.isFinite()) v else 0f

        fun normalizeSignedDegrees(deg: Float): Float {
            val finite = if (deg.isFinite()) deg else 0f
            var n = ((finite + 180f) % 360f + 360f) % 360f - 180f
            if (n <= -180f) n += 360f
            return n
        }

        fun normalizeYawDegrees(deg: Float): Float {
            val finite = if (deg.isFinite()) deg else 0f
            val n = ((finite % 360f) + 360f) % 360f
            return if (abs(n - 360f) < 1e-4f) 0f else n
        }
    }
}

/** Optional script directives emitted alongside `llSitTarget` / `llLinkSitTarget`. */
data class SitTargetScriptOptions(
    val setClickActionSit: Boolean = true,
    val sitText: String = "",
)

/** Resolved LSL offset after applying the Second Life `ZERO_VECTOR` guard. */
data class ResolvedSitTargetOffset(
    val offset: Vec3,
    val zeroVectorSubstituted: Boolean,
)

/** One posed ghost avatar instance to render in the 3D viewport overlay. */
data class SitTargetGhostInstance(
    val linkNumber: Int,
    val primLocalId: Long,
    val worldPosition: Vec3,
    val worldRotation: Quat,
    val posture: SitTargetPosture,
    val height: SitTargetAvatarHeight,
    val isActive: Boolean,
)

/**
 * Purely client-side 3D ghost avatar preview state published by Build Studio's Sit Target tab
 * to the active Filament or GLES viewport renderer.
 */
data class SitTargetGhostPreview(
    val instances: List<SitTargetGhostInstance>,
)

/**
 * Coordinate solver, zero-vector guard, and posed ghost-avatar mesh builder for Second Life
 * `llSitTarget` and `llLinkSitTarget` authoring.
 */
object SitTargetSolver {
    /**
     * Second Life simulator vertical offset (meters) between the `llSitTarget` vector and the
     * seated avatar's pelvis center. In SL, an avatar seated via `llSitTarget(offset, rot)` has its
     * pelvis placed `0.35 m` above `offset` along the seat's vertical axis.
     */
    const val SL_SIT_TARGET_PELVIS_Z_OFFSET: Float = 0.35f

    /** Epsilon below which an enabled offset is considered `ZERO_VECTOR` in LSL. */
    const val ZERO_VECTOR_EPSILON: Float = 1e-4f

    /** Non-zero fallback substituted when an enabled sit target has an exact zero offset. */
    val ZERO_VECTOR_FALLBACK: Vec3 = Vec3(0f, 0f, 0.001f)

    /**
     * Resolves the LSL offset vector for an enabled seat, rejecting exact `ZERO_VECTOR` because
     * LSL treats `llSitTarget(ZERO_VECTOR, ...)` as clearing/disabling the sit target.
     */
    fun resolveEnabledOffset(offset: Vec3): ResolvedSitTargetOffset {
        val safeX = if (offset.x.isFinite()) offset.x else 0f
        val safeY = if (offset.y.isFinite()) offset.y else 0f
        val safeZ = if (offset.z.isFinite()) offset.z else 0f
        val isZero = abs(safeX) < ZERO_VECTOR_EPSILON &&
            abs(safeY) < ZERO_VECTOR_EPSILON &&
            abs(safeZ) < ZERO_VECTOR_EPSILON
        return if (isZero) {
            ResolvedSitTargetOffset(offset = ZERO_VECTOR_FALLBACK, zeroVectorSubstituted = true)
        } else {
            ResolvedSitTargetOffset(offset = Vec3(safeX, safeY, safeZ), zeroVectorSubstituted = false)
        }
    }

    /**
     * Computes a prim-local sit target offset that places the seated avatar cleanly above the
     * prim's top bounding-box face (`+scale.z / 2`), guaranteed non-zero for LSL.
     */
    fun snapToTopOffset(primScale: Vec3): Vec3 {
        val safeZ = if (primScale.z.isFinite()) primScale.z.coerceAtLeast(0f) else 0.5f
        val topZ = (safeZ * 0.5f).coerceAtLeast(ZERO_VECTOR_FALLBACK.z)
        return Vec3(0f, 0f, topZ)
    }

    /**
     * Converts Roll (X), Pitch (Y), Yaw (Z) in degrees to a normalized unit quaternion matching
     * LSL's `llEuler2Rot(<roll, pitch, yaw> * DEG_TO_RAD)` (`qZ * qY * qX`).
     */
    fun eulerDegreesToQuat(rollDeg: Float, pitchDeg: Float, yawDeg: Float): Quat {
        val halfRad = (PI / 360.0).toFloat()
        val hx = (if (rollDeg.isFinite()) rollDeg else 0f) * halfRad
        val hy = (if (pitchDeg.isFinite()) pitchDeg else 0f) * halfRad
        val hz = (if (yawDeg.isFinite()) yawDeg else 0f) * halfRad
        val qx = Quat(sin(hx), 0f, 0f, cos(hx))
        val qy = Quat(0f, sin(hy), 0f, cos(hy))
        val qz = Quat(0f, 0f, sin(hz), cos(hz))
        val q = qz * qy * qx
        val len = sqrt(q.x * q.x + q.y * q.y + q.z * q.z + q.w * q.w)
        return if (len > 1e-6f) Quat(q.x / len, q.y / len, q.z / len, q.w / len) else Quat.IDENTITY
    }

    /**
     * Solves the world-space pelvis position and orientation of a seated ghost avatar for [seat]
     * on a prim at ([primWorldPosition], [primWorldRotation]), accounting for Second Life's
     * [SL_SIT_TARGET_PELVIS_Z_OFFSET] (`0.35 m`) and reference avatar height.
     */
    fun solveGhostInstance(
        seat: SitTargetSeatConfig,
        primWorldPosition: Vec3,
        primWorldRotation: Quat,
        height: SitTargetAvatarHeight,
        isActive: Boolean,
    ): SitTargetGhostInstance {
        val clamped = seat.clamped()
        val resolved = resolveEnabledOffset(clamped.offset)
        val localRot = eulerDegreesToQuat(clamped.rollDeg, clamped.pitchDeg, clamped.yawDeg)
        val pelvisLift = SL_SIT_TARGET_PELVIS_Z_OFFSET * height.relativeScale
        val pelvisLocalInPrim = resolved.offset + localRot.rotate(Vec3(0f, 0f, pelvisLift))
        val worldPos = primWorldPosition + primWorldRotation.rotate(pelvisLocalInPrim)
        val worldRot = normalizeQuat(primWorldRotation * localRot)
        return SitTargetGhostInstance(
            linkNumber = clamped.linkNumber,
            primLocalId = clamped.primLocalId,
            worldPosition = worldPos,
            worldRotation = worldRot,
            posture = clamped.posture,
            height = height,
            isActive = isActive,
        )
    }

    /**
     * Computes world-space position and rotation for [prim] given its [parentRoot] (if child prim).
     * In Second Life scenes, child prims store positions and rotations relative to their root prim.
     */
    fun resolvePrimWorldTransform(prim: SimObject, parentRoot: SimObject?): Pair<Vec3, Quat> {
        if (prim.parentId == 0L || parentRoot == null || parentRoot.localId == prim.localId) {
            return prim.position to normalizeQuat(prim.rotation)
        }
        val rootRot = normalizeQuat(parentRoot.rotation)
        val worldPos = parentRoot.position + rootRot.rotate(prim.position)
        val worldRot = normalizeQuat(rootRot * prim.rotation)
        return worldPos to worldRot
    }

    /**
     * Builds a pelvis-centered posed 3D humanoid avatar mesh for [posture] and [height] using
     * [AvatarRig.computePose] and [MeshSkinner.skinFace] over [AvatarBodyMesh.FACES].
     *
     * Because vertices are recentered around `mPelvis`, placing the returned faces at
     * [SitTargetGhostInstance.worldPosition] and [SitTargetGhostInstance.worldRotation] aligns
     * the ghost pelvis and feet with Second Life's seated posture.
     */
    fun buildPosedGhostAvatarFaces(
        posture: SitTargetPosture,
        height: SitTargetAvatarHeight,
    ): List<MeshFace> {
        val pose = AvatarRig.computePose(
            avatarScaleZ = height.meters,
            motion = AvatarMotionPose.STAND,
            poserOverrides = posture.toQuaternionMap(),
        )
        val pelvis = pose.jointPosition("mPelvis")
        val pelvisX = pelvis.x
        val pelvisY = pelvis.y
        val pelvisZ = pelvis.z
        val skin = AvatarBodyMesh.SKIN
        val palette = MeshSkinner.palette(skin, pose)
        val out = ArrayList<MeshFace>(AvatarBodyMesh.FACES.size)
        for (face in AvatarBodyMesh.FACES) {
            val skinned = MeshSkinner.skinFace(face, skin, pose, palette)
            val pos = skinned.positions
            val shifted = FloatArray(pos.size)
            var i = 0
            while (i + 2 < pos.size) {
                shifted[i] = pos[i] - pelvisX
                shifted[i + 1] = pos[i + 1] - pelvisY
                shifted[i + 2] = pos[i + 2] - pelvisZ
                i += 3
            }
            val _ = out.add(
                MeshFace(
                    faceIndex = skinned.faceIndex,
                    positions = shifted,
                    normals = skinned.normals,
                    uvs = skinned.uvs,
                    indices = skinned.indices,
                ),
            )
        }
        return out
    }

    private fun normalizeQuat(q: Quat): Quat {
        val len = sqrt(q.x * q.x + q.y * q.y + q.z * q.z + q.w * q.w)
        return if (len > 1e-6f) Quat(q.x / len, q.y / len, q.z / len, q.w / len) else Quat.IDENTITY
    }
}

/**
 * Generates clean, Mono-compilable Second Life LSL scripts for single-prim `llSitTarget` and
 * multi-seat root-prim `llLinkSitTarget` configurations.
 */
object SitTargetLslGenerator {
    fun generateSinglePrim(
        seat: SitTargetSeatConfig,
        options: SitTargetScriptOptions = SitTargetScriptOptions(),
    ): String {
        val clamped = seat.clamped()
        val sb = StringBuilder(256)
        val _ = sb.append("// Generated by Linkpoint Build Studio — Sit Target\n")
        val _ = sb.append("default\n{\n    state_entry()\n    {\n")
        if (clamped.enabled) {
            val resolved = SitTargetSolver.resolveEnabledOffset(clamped.offset)
            val rot = SitTargetSolver.eulerDegreesToQuat(clamped.rollDeg, clamped.pitchDeg, clamped.yawDeg)
            if (resolved.zeroVectorSubstituted) {
                val _ = sb.append("        // ZERO_VECTOR clears sit targets in LSL; using <0.0, 0.0, 0.001>\n")
            }
            val _ = sb.append("        llSitTarget(")
                .append(formatVector(resolved.offset))
                .append(", ")
                .append(formatQuat(rot))
                .append(");\n")
        } else {
            val _ = sb.append("        llSitTarget(ZERO_VECTOR, ZERO_ROTATION);\n")
        }
        appendCommonOptions(sb, options, hasActiveSeat = clamped.enabled)
        val _ = sb.append("    }\n}\n")
        return sb.toString()
    }

    fun generateLinkset(
        seats: List<SitTargetSeatConfig>,
        options: SitTargetScriptOptions = SitTargetScriptOptions(),
    ): String {
        val ordered = seats.sortedBy { it.linkNumber }
        val hasAnyEnabled = ordered.any { it.enabled }
        val sb = StringBuilder(384)
        val _ = sb.append("// Generated by Linkpoint Build Studio — Multi-Seat Linkset Sit Targets\n")
        val _ = sb.append("default\n{\n    state_entry()\n    {\n")
        if (ordered.isEmpty()) {
            val _ = sb.append("        llLinkSitTarget(LINK_THIS, ZERO_VECTOR, ZERO_ROTATION);\n")
        } else {
            for (rawSeat in ordered) {
                val seat = rawSeat.clamped()
                val linkNum = seat.linkNumber.coerceAtLeast(1)
                val comment = seat.primName.trim().takeIf { it.isNotEmpty() }?.let { " // $it" }.orEmpty()
                if (seat.enabled) {
                    val resolved = SitTargetSolver.resolveEnabledOffset(seat.offset)
                    val rot = SitTargetSolver.eulerDegreesToQuat(seat.rollDeg, seat.pitchDeg, seat.yawDeg)
                    if (resolved.zeroVectorSubstituted) {
                        val _ = sb.append("        // Link ")
                            .append(linkNum)
                            .append(": ZERO_VECTOR clears sit targets; using <0.0, 0.0, 0.001>\n")
                    }
                    val _ = sb.append("        llLinkSitTarget(")
                        .append(linkNum)
                        .append(", ")
                        .append(formatVector(resolved.offset))
                        .append(", ")
                        .append(formatQuat(rot))
                        .append(");")
                        .append(comment)
                        .append('\n')
                } else {
                    val _ = sb.append("        llLinkSitTarget(")
                        .append(linkNum)
                        .append(", ZERO_VECTOR, ZERO_ROTATION);")
                        .append(comment)
                        .append('\n')
                }
            }
        }
        appendCommonOptions(sb, options, hasActiveSeat = hasAnyEnabled)
        val _ = sb.append("    }\n}\n")
        return sb.toString()
    }

    private fun appendCommonOptions(
        sb: StringBuilder,
        options: SitTargetScriptOptions,
        hasActiveSeat: Boolean,
    ) {
        if (options.setClickActionSit && hasActiveSeat) {
            val _ = sb.append("        llSetClickAction(CLICK_ACTION_SIT);\n")
        }
        val trimmedSitText = options.sitText.trim()
        if (trimmedSitText.isNotEmpty()) {
            val _ = sb.append("        llSetSitText(\"")
                .append(escapeLslString(trimmedSitText))
                .append("\");\n")
        }
    }

    private fun formatVector(v: Vec3): String = String.format(
        Locale.US,
        "<%.4f, %.4f, %.4f>",
        cleanZero(v.x),
        cleanZero(v.y),
        cleanZero(v.z),
    )

    private fun formatQuat(q: Quat): String = String.format(
        Locale.US,
        "<%.5f, %.5f, %.5f, %.5f>",
        cleanZero(q.x),
        cleanZero(q.y),
        cleanZero(q.z),
        cleanZero(q.w),
    )

    private fun cleanZero(v: Float): Float = if (abs(v) < 1e-6f) 0f else v

    internal fun escapeLslString(raw: String): String = buildString(raw.length) {
        for (ch in raw) {
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> Unit
                '\t' -> append("\\t")
                else -> append(ch)
            }
        }
    }
}
