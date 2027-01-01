package app.linkpoint.viewer.world.shared

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.AvatarPhysicsProfile
import app.linkpoint.core.scene.AvatarPhysicsSolver
import app.linkpoint.core.scene.AvatarPose
import app.linkpoint.core.scene.AvatarPoseWorkspace
import app.linkpoint.core.scene.AvatarRig
import app.linkpoint.core.scene.GovernorDegradationPriority
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.RenderSettingBounds
import kotlin.math.sqrt

/**
 * Resolve effective avatar physics detail (`0..1`) accounting for device tier ceiling, user setting,
 * battery saver / thermal governor tier, load degradation priority, and remote avatar distance LOD.
 */
internal fun resolveEffectiveAvatarPhysicsDetailImpl(
    baseDetail: Float,
    isSelf: Boolean,
    batterySaverEnabled: Boolean,
    governorTier: AdaptiveFrameGovernor.BudgetTier,
    camDistSq: Float,
    hasCamera: Boolean,
    deviceTier: DeviceTier = DeviceTier.STANDARD,
    degradationPriority: GovernorDegradationPriority = GovernorDegradationPriority.BALANCED,
): Float {
    if (deviceTier == DeviceTier.CONSTRAINED) return 0f

    val clampedBase = RenderSettingBounds.clampAvatarPhysicsDetail(baseDetail)
    if (clampedBase <= 0f) return 0f

    val thermalScale = when {
        batterySaverEnabled -> if (isSelf) 0.5f else 0f

        governorTier == AdaptiveFrameGovernor.BudgetTier.CONSERVE -> when (degradationPriority) {
            GovernorDegradationPriority.PROTECT_AVATARS -> if (isSelf) 0.70f else 0f
            GovernorDegradationPriority.BALANCED -> if (isSelf) 0.50f else 0f
            GovernorDegradationPriority.PROTECT_WORLD -> if (isSelf) 0.35f else 0f
        }

        governorTier == AdaptiveFrameGovernor.BudgetTier.BALANCED -> when (degradationPriority) {
            GovernorDegradationPriority.PROTECT_AVATARS -> 1.0f
            GovernorDegradationPriority.BALANCED -> if (isSelf) 0.85f else 0.75f
            GovernorDegradationPriority.PROTECT_WORLD -> if (isSelf) 0.65f else 0.50f
        }

        else -> 1f
    }
    if (thermalScale <= 0f) return 0f

    var detail = clampedBase * thermalScale
    if (!isSelf && hasCamera) {
        val maxDist = SharedAvatarPoseCoordinator.DEFAULT_MAX_PHYSICS_DISTANCE_METERS * (0.5f + 0.5f * clampedBase)
        val maxDistSq = maxDist * maxDist
        if (camDistSq >= maxDistSq) return 0f
        val fadeStart = maxDist * 0.5f
        if (camDistSq > fadeStart * fadeStart) {
            val dist = sqrt(camDistSq)
            val falloff = ((maxDist - dist) / (maxDist - fadeStart)).coerceIn(0f, 1f)
            detail *= falloff
        }
    }
    return detail.coerceIn(0f, 1f)
}

/**
 * Resolve elapsed seconds since the previous physics step, clamped to [AvatarPhysicsSolver.MAX_FRAME_DT]
 * so throttled skinning intervals preserve time-accurate spring motion without numerical instability.
 */
internal fun resolvePhysicsStepDt(
    lastPhysicsStepNanos: Long,
    nowNanos: Long,
    frameDt: Float,
): Float = if (lastPhysicsStepNanos != Long.MIN_VALUE && nowNanos > lastPhysicsStepNanos) {
    ((nowNanos - lastPhysicsStepNanos) * 1e-9f).coerceAtMost(AvatarPhysicsSolver.MAX_FRAME_DT)
} else {
    frameDt.coerceAtMost(AvatarPhysicsSolver.MAX_FRAME_DT)
}

/**
 * Step [solver] for `mChest` and `mPelvis` world transforms derived from [avatarWorldPos],
 * [avatarWorldRot], and [pose] using inline primitive math (zero per-frame heap allocations).
 */
internal fun stepAvatarPhysicsInto(
    solver: AvatarPhysicsSolver,
    profile: AvatarPhysicsProfile,
    dt: Float,
    effectiveDetail: Float,
    avatarWorldPos: Vec3,
    avatarWorldRot: Quat,
    pose: AvatarPose,
    workspace: AvatarPoseWorkspace,
) {
    val rx = avatarWorldRot.x
    val ry = avatarWorldRot.y
    val rz = avatarWorldRot.z
    val rw = avatarWorldRot.w

    // Transform mChest local position & rotation to world space: p_world = avatarPos + rot * p_local.
    val clx = pose.jointPosX(AvatarRig.IDX_CHEST)
    val cly = pose.jointPosY(AvatarRig.IDX_CHEST)
    val clz = pose.jointPosZ(AvatarRig.IDX_CHEST)
    val ctx = 2f * (ry * clz - rz * cly)
    val cty = 2f * (rz * clx - rx * clz)
    val ctz = 2f * (rx * cly - ry * clx)
    val chestPosX = avatarWorldPos.x + clx + rw * ctx + (ry * ctz - rz * cty)
    val chestPosY = avatarWorldPos.y + cly + rw * cty + (rz * ctx - rx * ctz)
    val chestPosZ = avatarWorldPos.z + clz + rw * ctz + (rx * cty - ry * ctx)

    val qcx = pose.jointRotX(AvatarRig.IDX_CHEST)
    val qcy = pose.jointRotY(AvatarRig.IDX_CHEST)
    val qcz = pose.jointRotZ(AvatarRig.IDX_CHEST)
    val qcw = pose.jointRotW(AvatarRig.IDX_CHEST)
    val chestRotX = rw * qcx + rx * qcw + ry * qcz - rz * qcy
    val chestRotY = rw * qcy - rx * qcz + ry * qcw + rz * qcx
    val chestRotZ = rw * qcz + rx * qcy - ry * qcx + rz * qcw
    val chestRotW = rw * qcw - rx * qcx - ry * qcy - rz * qcz

    // Transform mPelvis local position & rotation to world space.
    val plx = pose.jointPosX(AvatarRig.IDX_PELVIS)
    val ply = pose.jointPosY(AvatarRig.IDX_PELVIS)
    val plz = pose.jointPosZ(AvatarRig.IDX_PELVIS)
    val ptx = 2f * (ry * plz - rz * ply)
    val pty = 2f * (rz * plx - rx * plz)
    val ptz = 2f * (rx * ply - ry * plx)
    val pelvisPosX = avatarWorldPos.x + plx + rw * ptx + (ry * ptz - rz * pty)
    val pelvisPosY = avatarWorldPos.y + ply + rw * pty + (rz * ptx - rx * ptz)
    val pelvisPosZ = avatarWorldPos.z + plz + rw * ptz + (rx * pty - ry * ptx)

    val qpx = pose.jointRotX(AvatarRig.IDX_PELVIS)
    val qpy = pose.jointRotY(AvatarRig.IDX_PELVIS)
    val qpz = pose.jointRotZ(AvatarRig.IDX_PELVIS)
    val qpw = pose.jointRotW(AvatarRig.IDX_PELVIS)
    val pelvisRotX = rw * qpx + rx * qpw + ry * qpz - rz * qpy
    val pelvisRotY = rw * qpy - rx * qpz + ry * qpw + rz * qpx
    val pelvisRotZ = rw * qpz + rx * qpy - ry * qpx + rz * qpw
    val pelvisRotW = rw * qpw - rx * qpx - ry * qpy - rz * qpz

    val _ = solver.stepInto(
        profile = profile,
        dtSeconds = dt,
        effectiveDetail = effectiveDetail,
        chestPosX = chestPosX,
        chestPosY = chestPosY,
        chestPosZ = chestPosZ,
        chestRotX = chestRotX,
        chestRotY = chestRotY,
        chestRotZ = chestRotZ,
        chestRotW = chestRotW,
        pelvisPosX = pelvisPosX,
        pelvisPosY = pelvisPosY,
        pelvisPosZ = pelvisPosZ,
        pelvisRotX = pelvisRotX,
        pelvisRotY = pelvisRotY,
        pelvisRotZ = pelvisRotZ,
        pelvisRotW = pelvisRotW,
        workspace = workspace,
    )
}
