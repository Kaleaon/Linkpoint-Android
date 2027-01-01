package app.linkpoint.core.scene

import app.linkpoint.core.DeviceTier
import kotlin.math.PI

/**
 * Multi-angle turnaround presets for Phototools contact-sheet photography.
 *
 * Angle sequences are derived from [CameraSnapPreset] cardinal orbits and
 * [CameraRailPreset.ORBIT_360] uniform orbital divisions around the subject.
 */
enum class TurnaroundPreset(
    val label: String,
    val gridLabel: String,
    val columns: Int,
    val rows: Int,
) {
    LOOKBOOK_4(
        label = "4-Angle Lookbook",
        gridLabel = "2x2 Grid",
        columns = 2,
        rows = 2,
    ),
    VENDOR_6(
        label = "6-Angle Vendor",
        gridLabel = "3x2 Vendor",
        columns = 3,
        rows = 2,
    ),
    ORBIT_360_8(
        label = "8-Angle 360°",
        gridLabel = "4x2 360°",
        columns = 4,
        rows = 2,
    ),
    ;

    val tileCount: Int
        get() = columns * rows
}

/**
 * One deterministic camera pose in a turnaround sequence, stored so any individual tile can be
 * retaken later at the exact same yaw, pitch, distance, FOV, roll, and focus anchor.
 */
data class TurnaroundAnglePose(
    val index: Int,
    val label: String,
    val yawOffsetRad: Float,
    val yawRad: Float,
    val pitchRad: Float,
    val distanceMeters: Float,
    val fovDegrees: Float,
    val rollDegrees: Float,
    val focusTarget: Vec3? = null,
    val freeOffset: Vec3 = Vec3.ZERO,
)

/**
 * Complete deterministic capture plan anchored on an immutable [CameraRailAnchorPose] so the
 * original camera pose can always be restored after completion, cancellation, or timeout.
 */
data class TurnaroundCapturePlan(
    val preset: TurnaroundPreset,
    val anchor: CameraRailAnchorPose,
    val angles: List<TurnaroundAnglePose>,
)

/**
 * Pure-Kotlin turnaround sequencing, RLVa permission checks, and thermal/tier cap helpers.
 */
object TurnaroundCapture {
    const val MAX_TILE_LONG_EDGE_HIGH_END_PX: Int = 1024
    const val MAX_TILE_LONG_EDGE_STANDARD_PX: Int = 768
    const val MAX_TILE_LONG_EDGE_CONSTRAINED_PX: Int = 512

    private data class AngleSpec(
        val label: String,
        val yawOffsetRad: Float,
    )

    private val LOOKBOOK_4_SPECS = listOf(
        AngleSpec("Front", CameraSnapPreset.FRONT.yawOffsetRad),
        AngleSpec("Left", CameraSnapPreset.LEFT.yawOffsetRad),
        AngleSpec("Back", CameraSnapPreset.BEHIND.yawOffsetRad),
        AngleSpec("Right", CameraSnapPreset.RIGHT.yawOffsetRad),
    )

    private val VENDOR_6_SPECS = listOf(
        AngleSpec("Front", PI.toFloat()),
        AngleSpec("Front-Left", (2.0 * PI / 3.0).toFloat()),
        AngleSpec("Back-Left", (PI / 3.0).toFloat()),
        AngleSpec("Back", 0f),
        AngleSpec("Back-Right", -(PI / 3.0).toFloat()),
        AngleSpec("Front-Right", -(2.0 * PI / 3.0).toFloat()),
    )

    private val ORBIT_360_8_SPECS = listOf(
        AngleSpec("Front", PI.toFloat()),
        AngleSpec("Front-Left", (3.0 * PI / 4.0).toFloat()),
        AngleSpec("Left", (PI / 2.0).toFloat()),
        AngleSpec("Back-Left", (PI / 4.0).toFloat()),
        AngleSpec("Back", 0f),
        AngleSpec("Back-Right", -(PI / 4.0).toFloat()),
        AngleSpec("Right", -(PI / 2.0).toFloat()),
        AngleSpec("Front-Right", -(3.0 * PI / 4.0).toFloat()),
    )

    /**
     * Returns `true` when RLVa camera restrictions permit decoupled turnaround orbiting.
     * Both `@camunlock=n` (`!cameraUnlockAllowed`) and forced mouselook block turnaround capture.
     */
    fun canRunTurnaround(
        cameraUnlockAllowed: Boolean,
        mouselookForced: Boolean,
    ): Boolean = cameraUnlockAllowed && !mouselookForced

    /**
     * Resolve the effective [TurnaroundPreset] under device-tier, battery-saver, or
     * thermal-throttling limits.
     * When constrained, falls back to [TurnaroundPreset.LOOKBOOK_4].
     */
    fun resolveEffectivePreset(
        requested: TurnaroundPreset,
        deviceTier: DeviceTier,
        batterySaverEnabled: Boolean,
        thermalProtectionActive: Boolean,
    ): TurnaroundPreset = if (
        deviceTier == DeviceTier.CONSTRAINED ||
        batterySaverEnabled ||
        thermalProtectionActive
    ) {
        TurnaroundPreset.LOOKBOOK_4
    } else {
        requested
    }

    /**
     * Cap per-tile capture long-edge pixels by [DeviceTier], thermal/battery state, and tile count
     * so multi-tile contact-sheet composition stays within Android bitmap memory budgets.
     */
    fun resolveTileMaxLongEdgePx(
        deviceTier: DeviceTier,
        batterySaverEnabled: Boolean,
        thermalProtectionActive: Boolean,
        preset: TurnaroundPreset,
    ): Int {
        if (deviceTier == DeviceTier.CONSTRAINED || batterySaverEnabled || thermalProtectionActive) {
            return MAX_TILE_LONG_EDGE_CONSTRAINED_PX
        }
        val base = when (deviceTier) {
            DeviceTier.HIGH_END -> MAX_TILE_LONG_EDGE_HIGH_END_PX
            DeviceTier.STANDARD -> MAX_TILE_LONG_EDGE_STANDARD_PX
            DeviceTier.CONSTRAINED -> MAX_TILE_LONG_EDGE_CONSTRAINED_PX
        }
        return when (preset) {
            TurnaroundPreset.LOOKBOOK_4 -> base
            TurnaroundPreset.VENDOR_6 -> minOf(base, MAX_TILE_LONG_EDGE_STANDARD_PX)
            TurnaroundPreset.ORBIT_360_8 -> minOf(base, MAX_TILE_LONG_EDGE_STANDARD_PX)
        }
    }

    /**
     * Build a deterministic [TurnaroundCapturePlan] for [preset] anchored on [anchor].
     *
     * [subjectYawRad] is the reference heading (typically the avatar's facing yaw when orbiting
     * the avatar, or `anchor.yaw` when orbiting a focused world object). Each angle preserves the
     * anchor's pitch, distance, FOV, roll, and focus target while stepping cleanly around 360°.
     */
    fun buildPlan(
        preset: TurnaroundPreset,
        anchor: CameraRailAnchorPose,
        subjectYawRad: Float = anchor.yaw,
    ): TurnaroundCapturePlan {
        val safeSubjectYaw = if (subjectYawRad.isFinite()) CameraRig.wrapAngle(subjectYawRad) else 0f
        val safePitch = if (anchor.pitch.isFinite()) anchor.pitch.coerceIn(-0.45f, 1.42f) else CameraRig.DEFAULT_PITCH
        val safeMaxDist = if (anchor.maxDistance.isFinite()) {
            anchor.maxDistance.coerceAtLeast(CameraRig.MIN_DISTANCE)
        } else {
            CameraRig.MAX_DISTANCE
        }
        val safeDistance = if (anchor.distance.isFinite()) {
            anchor.distance.coerceIn(CameraRig.MIN_DISTANCE, safeMaxDist)
        } else {
            CameraRig.DEFAULT_DISTANCE.coerceIn(CameraRig.MIN_DISTANCE, safeMaxDist)
        }
        val safeFov = if (anchor.fovDegrees.isFinite()) {
            anchor.fovDegrees.coerceIn(CameraRig.MIN_FOV_DEGREES, CameraRig.MAX_FOV_DEGREES)
        } else {
            60f
        }
        val safeRoll = if (anchor.rollDegrees.isFinite()) {
            anchor.rollDegrees.coerceIn(CameraRig.MIN_ROLL_DEGREES, CameraRig.MAX_ROLL_DEGREES)
        } else {
            0f
        }
        val specs = when (preset) {
            TurnaroundPreset.LOOKBOOK_4 -> LOOKBOOK_4_SPECS
            TurnaroundPreset.VENDOR_6 -> VENDOR_6_SPECS
            TurnaroundPreset.ORBIT_360_8 -> ORBIT_360_8_SPECS
        }
        val angles = specs.mapIndexed { idx, spec ->
            TurnaroundAnglePose(
                index = idx,
                label = spec.label,
                yawOffsetRad = spec.yawOffsetRad,
                yawRad = CameraRig.wrapAngle(safeSubjectYaw + spec.yawOffsetRad),
                pitchRad = safePitch,
                distanceMeters = safeDistance,
                fovDegrees = safeFov,
                rollDegrees = safeRoll,
                focusTarget = anchor.focusTarget,
                freeOffset = Vec3.ZERO,
            )
        }
        return TurnaroundCapturePlan(
            preset = preset,
            anchor = anchor,
            angles = angles,
        )
    }
}
