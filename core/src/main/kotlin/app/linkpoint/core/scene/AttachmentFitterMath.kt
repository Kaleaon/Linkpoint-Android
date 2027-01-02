package app.linkpoint.core.scene

import app.linkpoint.core.model.AttachmentPoints
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.tools.RlvaEngine
import java.util.UUID
import kotlin.math.PI

/** Anatomical framing groups for 3D attachment fitting, plus orthographic 2D [HUD] mode. */
enum class AttachmentBodyZone {
    HEAD,
    UPPER_BODY,
    ARMS_AND_HANDS,
    WINGS_AND_TAIL,
    LEGS_AND_FEET,
    HUD,
}

/** Quick camera orbit angles around the framed body zone. */
enum class FitterCameraAngle {
    FRONT,
    SIDE,
    BACK,
}

/** Active touch-pad transform editing mode inside Attachment Fitter Studio. */
enum class FitterTransformMode {
    MOVE,
    ROTATE,
    SCALE,
}

/** Snapshot of an attachment's local transform relative to its attachment point. */
data class AttachmentLocalTransform(
    val position: Vec3,
    val rotation: Quat,
    val scale: Vec3,
)

/** Resolved 3D camera framing target for an avatar body zone and angle. */
data class AttachmentCameraFraming(
    val focusTarget: CameraFocusTarget,
    val focusDistance: Float,
    val yawRadians: Float,
    val pitchRadians: Float,
    val bodyZone: AttachmentBodyZone,
)

/**
 * Bilateral Second Life attachment slot mapping, body-zone classification, and sagittal-plane
 * (XZ plane, normal `+Y`) position and quaternion mirror solver.
 *
 * In Second Life avatar-local coordinates, `+X` is forward, `+Y` is left, and `+Z` is up.
 * Reflecting across the sagittal XZ plane negates `Y` for positions and negates `(x, z)`
 * imaginary components for unit quaternions (`q' = (-qx, qy, -qz, qw)`), forming an exact
 * involution that preserves handedness and prim scale dimensions.
 */
object AttachmentSymmetry {
    /** All 16 canonical Left ↔ Right attachment point pairs from [AttachmentPoints.ALL]. */
    val BILATERAL_PAIRS: List<Pair<Int, Int>> = listOf(
        3 to 4, // Left Shoulder <-> Right Shoulder
        5 to 6, // Left Hand <-> Right Hand
        7 to 8, // Left Foot <-> Right Foot
        13 to 14, // Left Ear <-> Right Ear
        15 to 16, // Left Eyeball <-> Right Eyeball
        20 to 18, // Left Upper Arm <-> Right Upper Arm
        21 to 19, // Left Forearm <-> Right Forearm
        25 to 22, // Left Hip <-> Right Hip
        26 to 23, // Left Upper Leg <-> Right Upper Leg
        27 to 24, // Left Lower Leg <-> Right Lower Leg
        29 to 30, // Left Pec <-> Right Pec
        41 to 42, // Left Ring Finger <-> Right Ring Finger
        45 to 46, // Left Wing <-> Right Wing
        48 to 49, // Alt Left Ear <-> Alt Right Ear
        50 to 51, // Alt Left Eye <-> Alt Right Eye
        54 to 55, // Left Hind Foot <-> Right Hind Foot
    )

    private val pairedSlotMap: Map<Int, Int> = buildMap {
        for ((left, right) in BILATERAL_PAIRS) {
            put(left, right)
            put(right, left)
        }
    }

    /** Returns the opposite-side attachment point ID for [attachmentPoint], or null if midline/HUD. */
    fun pairedPointOf(attachmentPoint: Int): Int? = pairedSlotMap[attachmentPoint]

    /** True when [attachmentPoint] belongs to a Left/Right bilateral pair. */
    fun isBilateral(attachmentPoint: Int): Boolean = pairedSlotMap.containsKey(attachmentPoint)

    /** Returns the display name of the paired opposite slot, or null if [attachmentPoint] is not bilateral. */
    fun pairedPointNameOf(attachmentPoint: Int): String? = pairedPointOf(attachmentPoint)?.let(AttachmentPoints::nameOf)

    /** Classifies any Second Life attachment point ID into its camera-framing [AttachmentBodyZone]. */
    fun bodyZoneFor(attachmentPoint: Int): AttachmentBodyZone = when {
        AttachmentPoints.isHud(attachmentPoint) -> AttachmentBodyZone.HUD

        attachmentPoint in setOf(2, 11, 12, 13, 14, 15, 16, 17, 39, 47, 48, 49, 50, 51, 52) ->
            AttachmentBodyZone.HEAD

        attachmentPoint in setOf(3, 4, 5, 6, 18, 19, 20, 21, 41, 42) ->
            AttachmentBodyZone.ARMS_AND_HANDS

        attachmentPoint in setOf(43, 44, 45, 46) ->
            AttachmentBodyZone.WINGS_AND_TAIL

        attachmentPoint in setOf(7, 8, 22, 23, 24, 25, 26, 27, 54, 55) ->
            AttachmentBodyZone.LEGS_AND_FEET

        else -> AttachmentBodyZone.UPPER_BODY
    }

    /** Mirrors a local attachment position across the avatar's sagittal XZ plane (`y -> -y`). */
    fun mirrorPosition(position: Vec3): Vec3 = Vec3(
        x = position.x,
        y = if (position.y == 0f) 0f else -position.y,
        z = position.z,
    )

    /**
     * Mirrors a local attachment orientation across the avatar's sagittal XZ plane (normal `+Y`).
     * Under reflection `M = diag(1, -1, 1)`, `R' = M * R * M` corresponds to `(-qx, qy, -qz, qw)`.
     */
    fun mirrorRotation(rotation: Quat): Quat {
        val n = rotation.normalized()
        return Quat(
            x = if (n.x == 0f) 0f else -n.x,
            y = n.y,
            z = if (n.z == 0f) 0f else -n.z,
            w = n.w,
        ).normalized()
    }

    /** Mirrors an attachment's full local transform across the sagittal plane, preserving scale. */
    fun mirrorTransform(transform: AttachmentLocalTransform): AttachmentLocalTransform = AttachmentLocalTransform(
        position = mirrorPosition(transform.position),
        rotation = mirrorRotation(transform.rotation),
        scale = transform.scale,
    )

    /** Minimum and maximum prim scale bounds enforced by Second Life simulators. */
    const val MIN_PRIM_SCALE: Float = 0.01f
    const val MAX_PRIM_SCALE: Float = 64.0f

    /**
     * Applies a 2D touch-pad delta (`dx`, `dy`) and optional 3rd-axis delta (`dz`) to [current]
     * in [mode]. For HUD attachments ([isHud] = true), horizontal drag maps to HUD `+Y` and
     * vertical drag maps to HUD `+Z` while depth `X` remains untouched.
     */
    fun applyNudgeDelta(
        current: AttachmentLocalTransform,
        mode: FitterTransformMode,
        dx: Float,
        dy: Float,
        dz: Float,
        uniformScaleLock: Boolean = true,
        isHud: Boolean = false,
    ): AttachmentLocalTransform = when (mode) {
        FitterTransformMode.MOVE -> {
            val nextPos = if (isHud) {
                Vec3(
                    x = current.position.x,
                    y = current.position.y + dx,
                    z = current.position.z + dy,
                )
            } else {
                Vec3(
                    x = current.position.x + dx,
                    y = current.position.y + dy,
                    z = current.position.z + dz,
                )
            }
            current.copy(position = nextPos)
        }

        FitterTransformMode.ROTATE -> {
            val euler = current.rotation.toEulerDegrees()
            val nextRot = Quat.fromEulerDegrees(
                xDeg = wrapAngleDegrees(euler.x + dx),
                yDeg = wrapAngleDegrees(euler.y + dy),
                zDeg = wrapAngleDegrees(euler.z + if (isHud) 0f else dz),
            ).normalized()
            current.copy(rotation = nextRot)
        }

        FitterTransformMode.SCALE -> {
            val nextScale = if (uniformScaleLock) {
                val factor = (1f + dx + dy).coerceIn(0.1f, 4.0f)
                Vec3(
                    x = (current.scale.x * factor).coerceIn(MIN_PRIM_SCALE, MAX_PRIM_SCALE),
                    y = (current.scale.y * factor).coerceIn(MIN_PRIM_SCALE, MAX_PRIM_SCALE),
                    z = (current.scale.z * factor).coerceIn(MIN_PRIM_SCALE, MAX_PRIM_SCALE),
                )
            } else {
                val factorX = (1f + dx).coerceIn(0.1f, 4.0f)
                val factorY = (1f + dy).coerceIn(0.1f, 4.0f)
                val factorZ = (1f + if (isHud) 0f else dz).coerceIn(0.1f, 4.0f)
                Vec3(
                    x = (current.scale.x * factorX).coerceIn(MIN_PRIM_SCALE, MAX_PRIM_SCALE),
                    y = (current.scale.y * factorY).coerceIn(MIN_PRIM_SCALE, MAX_PRIM_SCALE),
                    z = (current.scale.z * factorZ).coerceIn(MIN_PRIM_SCALE, MAX_PRIM_SCALE),
                )
            }
            current.copy(scale = nextScale)
        }
    }

    private fun wrapAngleDegrees(deg: Float): Float {
        var wrapped = deg % 360f
        if (wrapped > 180f) wrapped -= 360f
        if (wrapped < -180f) wrapped += 360f
        return wrapped
    }
}

/**
 * Computes auto-framed 3D [CameraFocusTarget] and orbit parameters for an attachment's body zone
 * so the target remains framed in the upper 60% of a portrait mobile screen above the docked sheet.
 */
object AttachmentCameraFramingSolver {
    /**
     * Returns framing parameters for a 3D attachment, or `null` when [attachmentPoint] is a HUD
     * point (HUD attachments use orthographic 2D HUD nudge mode rather than 3D camera framing).
     */
    fun computeFraming(
        avatarPosition: Vec3,
        avatarYawRadians: Float,
        attachmentPoint: Int,
        angle: FitterCameraAngle,
        attachmentLocalId: Long? = null,
        attachmentFullId: UUID? = null,
        attachmentName: String? = null,
    ): AttachmentCameraFraming? {
        val zone = AttachmentSymmetry.bodyZoneFor(attachmentPoint)
        if (zone == AttachmentBodyZone.HUD) return null

        // Shift the focus center slightly downward relative to the anatomical landmark so the
        // body zone projects into the upper 60% of the viewport above the 40% docked sheet.
        val (zOffsetMeters, distanceMeters, pitchRad) = when (zone) {
            AttachmentBodyZone.HEAD -> Triple(0.55f, 1.35f, 0.08f)
            AttachmentBodyZone.UPPER_BODY -> Triple(0.18f, 1.95f, 0.12f)
            AttachmentBodyZone.ARMS_AND_HANDS -> Triple(0.10f, 1.85f, 0.10f)
            AttachmentBodyZone.WINGS_AND_TAIL -> Triple(0.15f, 2.75f, 0.16f)
            AttachmentBodyZone.LEGS_AND_FEET -> Triple(-0.55f, 2.10f, 0.14f)
            AttachmentBodyZone.HUD -> return null
        }

        val yawOffset = when (angle) {
            FitterCameraAngle.FRONT -> PI.toFloat()
            FitterCameraAngle.SIDE -> (PI / 2.0).toFloat()
            FitterCameraAngle.BACK -> 0f
        }

        val fallbackPos = Vec3(
            x = avatarPosition.x,
            y = avatarPosition.y,
            z = avatarPosition.z + zOffsetMeters,
        )
        val focusTarget = CameraFocusTarget(
            fallbackPosition = fallbackPos,
            localId = attachmentLocalId,
            fullId = attachmentFullId,
            displayName = attachmentName,
        )
        return AttachmentCameraFraming(
            focusTarget = focusTarget,
            focusDistance = distanceMeters,
            yawRadians = avatarYawRadians + yawOffset,
            pitchRadians = pitchRad,
            bodyZone = zone,
        )
    }
}

/** Result of evaluating Second Life permissions and RLVa restrictions for an attachment fitter session. */
data class AttachmentFitterGateResult(
    val canEdit: Boolean,
    val canMirrorToPaired: Boolean,
    val canDetachOrReattach: Boolean,
    val editBlockReason: String? = null,
    val mirrorBlockReason: String? = null,
    val detachBlockReason: String? = null,
)

/**
 * Pure-Kotlin permission and RLVa restriction gate evaluator for Attachment Fitter Studio.
 */
object AttachmentFitterPermissionEvaluator {
    fun evaluate(
        canMutateBackend: Boolean,
        isObjectMovable: Boolean,
        inspectInfo: ObjectInspectInfo?,
        attachmentPoint: Int,
        attachmentObjectId: UUID?,
        rlvaEngine: RlvaEngine?,
        pairedAttachmentPresent: Boolean,
        pairedAttachmentMovable: Boolean,
        pairedInspectInfo: ObjectInspectInfo?,
        pairedObjectId: UUID?,
    ): AttachmentFitterGateResult {
        val pointName = AttachmentPoints.nameOf(attachmentPoint)
        val pairedPoint = AttachmentSymmetry.pairedPointOf(attachmentPoint)
        val pairedPointName = pairedPoint?.let(AttachmentPoints::nameOf)

        val rlvaBlocksEdit = rlvaEngine != null && rlvaEngine.enabled && rlvaEngine.isRestricted("edit")
        val objectIds = listOfNotNull(attachmentObjectId)
        val rlvaAllowsDetach = rlvaEngine == null || rlvaEngine.canDetach(
            attachPointName = pointName,
            objectIds = objectIds,
        )
        val rlvaAllowsAddAttach = rlvaEngine == null || rlvaEngine.canAddAttach(attachPointName = pointName)
        val canDetachOrReattach = rlvaAllowsDetach && rlvaAllowsAddAttach
        val detachBlockReason = when {
            !rlvaAllowsDetach -> "RLVa lock prevents detaching from $pointName."
            !rlvaAllowsAddAttach -> "RLVa lock prevents re-attaching on $pointName."
            else -> null
        }

        val ownerMask = inspectInfo?.ownerMask ?: 0L
        val isLocked = ObjectPermissionsLogic.isObjectLocked(ownerMask)
        val lacksModifyPerm = ownerMask != 0L && (ownerMask and ObjectPermissionsLogic.PERM_MODIFY) == 0L

        val editBlockReason = when {
            !canMutateBackend -> "Connect to a region to adjust attachments."
            rlvaBlocksEdit -> "Editing attachments is blocked by RLVa (@edit=n)."
            !rlvaAllowsDetach -> "Attachment slot $pointName is locked by RLVa."
            isLocked -> "Attachment is locked against movement."
            lacksModifyPerm || !isObjectMovable -> "No-modify permissions prevent editing this attachment."
            else -> null
        }
        val canEdit = editBlockReason == null

        val pairedOwnerMask = pairedInspectInfo?.ownerMask ?: 0L
        val pairedLocked = ObjectPermissionsLogic.isObjectLocked(pairedOwnerMask)
        val pairedLacksModify = pairedOwnerMask != 0L && (pairedOwnerMask and ObjectPermissionsLogic.PERM_MODIFY) == 0L
        val pairedRlvaAllowsDetach = rlvaEngine == null || pairedPointName == null || rlvaEngine.canDetach(
            attachPointName = pairedPointName,
            objectIds = listOfNotNull(pairedObjectId),
        )

        val mirrorBlockReason = when {
            pairedPointName == null -> "No bilateral opposite slot for $pointName."
            !canMutateBackend -> "Connect to a region to mirror attachments."
            rlvaBlocksEdit -> "Mirroring is blocked by RLVa (@edit=n)."
            !pairedAttachmentPresent -> "No attachment worn on $pairedPointName."
            !pairedRlvaAllowsDetach -> "Paired slot $pairedPointName is locked by RLVa."
            pairedLocked -> "Paired attachment on $pairedPointName is locked."
            pairedLacksModify || !pairedAttachmentMovable -> "Paired attachment on $pairedPointName is no-modify."
            else -> null
        }
        val canMirrorToPaired = mirrorBlockReason == null

        return AttachmentFitterGateResult(
            canEdit = canEdit,
            canMirrorToPaired = canMirrorToPaired,
            canDetachOrReattach = canDetachOrReattach,
            editBlockReason = editBlockReason,
            mirrorBlockReason = mirrorBlockReason,
            detachBlockReason = detachBlockReason,
        )
    }
}

/**
 * Pure-Kotlin Undo / Redo / Reset session history for an active Attachment Fitter session.
 */
class AttachmentFitterSessionHistory(
    val initialTransform: AttachmentLocalTransform,
    private val maxDepth: Int = 64,
) {
    private val undoStack = ArrayDeque<AttachmentLocalTransform>()
    private val redoStack = ArrayDeque<AttachmentLocalTransform>()

    var currentTransform: AttachmentLocalTransform = initialTransform
        private set

    val canUndo: Boolean
        get() = undoStack.isNotEmpty()

    val canRedo: Boolean
        get() = redoStack.isNotEmpty()

    val isModified: Boolean
        get() = currentTransform != initialTransform

    /** Records a new committed transform, pushing the previous state onto the undo stack. */
    fun commit(next: AttachmentLocalTransform): AttachmentLocalTransform {
        if (next == currentTransform) return currentTransform
        undoStack.addLast(currentTransform)
        while (undoStack.size > maxDepth) {
            val _ = undoStack.removeFirst()
        }
        redoStack.clear()
        currentTransform = next
        return currentTransform
    }

    /** Reverts to the previous transform if available; returns the restored transform or null. */
    fun undo(): AttachmentLocalTransform? {
        if (undoStack.isEmpty()) return null
        redoStack.addLast(currentTransform)
        currentTransform = undoStack.removeLast()
        return currentTransform
    }

    /** Re-applies the next undone transform if available; returns the restored transform or null. */
    fun redo(): AttachmentLocalTransform? {
        if (redoStack.isEmpty()) return null
        undoStack.addLast(currentTransform)
        currentTransform = redoStack.removeLast()
        return currentTransform
    }

    /** Resets to [initialTransform], pushing the current state onto the undo stack so Reset itself is undoable. */
    fun reset(): AttachmentLocalTransform {
        if (currentTransform == initialTransform) return currentTransform
        return commit(initialTransform)
    }
}

/**
 * Deterministic rate limiter for live simulator transform commits during continuous touch drags.
 */
class AttachmentTransformCommitThrottler(
    private val minIntervalMs: Long = 80L,
) {
    private var lastCommitMs: Long = Long.MIN_VALUE

    /**
     * Returns true when a simulator packet should be dispatched at [nowMs].
     * Always returns true when [force] is true (e.g. pointer release or discrete button action).
     */
    fun shouldDispatch(nowMs: Long, force: Boolean = false): Boolean {
        if (force || lastCommitMs == Long.MIN_VALUE || (nowMs - lastCommitMs) >= minIntervalMs) {
            lastCommitMs = nowMs
            return true
        }
        return false
    }

    fun reset() {
        lastCommitMs = Long.MIN_VALUE
    }
}
