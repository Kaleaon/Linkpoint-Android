package app.linkpoint.viewer.ui

import app.linkpoint.viewer.data.JoystickHorizontalMode
import kotlin.math.abs
import kotlin.math.hypot

/** Resolved analog & digital movement state produced by [VirtualTouchJoystick]. */
data class TouchJoystickState(
    val forwardDir: Int = 0,
    val strafeDir: Int = 0,
    val turnRate: Float = 0f,
    val runDetent: Boolean = false,
    val active: Boolean = false,
) {
    companion object {
        val NEUTRAL = TouchJoystickState()
    }
}

/** Pure, JVM-testable radial math translating touch displacement into movement & steering axes. */
object VirtualJoystickMath {
    const val DEFAULT_DEADZONE: Float = 0.18f
    const val DEFAULT_RUN_THRESHOLD: Float = 0.82f

    /** Unit-direction component threshold (sin(22.5°)) separating 8-way cardinal and diagonal sectors. */
    const val AXIS_DIRECTION_THRESHOLD: Float = 0.3827f

    /** Visual run-detent guide ring radius matching the physical run-detent trigger threshold. */
    fun runRingRadiusPx(
        maxRadiusPx: Float,
        runThreshold: Float = DEFAULT_RUN_THRESHOLD,
    ): Float = maxRadiusPx * runThreshold

    fun resolve(
        dxPx: Float,
        dyPx: Float,
        maxRadiusPx: Float,
        horizontalMode: JoystickHorizontalMode,
        deadzone: Float = DEFAULT_DEADZONE,
        runThreshold: Float = DEFAULT_RUN_THRESHOLD,
    ): Pair<TouchJoystickState, Pair<Float, Float>> {
        if (maxRadiusPx <= 0.001f) return TouchJoystickState.NEUTRAL to (0f to 0f)
        val dist = hypot(dxPx.toDouble(), dyPx.toDouble()).toFloat()
        val clampedDist = dist.coerceAtMost(maxRadiusPx)
        val scale = if (dist > 0.001f) clampedDist / dist else 0f
        val cx = dxPx * scale
        val cy = dyPx * scale
        val normX = (cx / maxRadiusPx).coerceIn(-1f, 1f)
        // Screen Y increases downward, so up = positive forward.
        val normY = (-cy / maxRadiusPx).coerceIn(-1f, 1f)
        val mag = (clampedDist / maxRadiusPx).coerceIn(0f, 1f)

        if (mag < deadzone || mag <= 0.001f) {
            return TouchJoystickState.NEUTRAL.copy(active = true) to (normX to normY)
        }

        val dirX = normX / mag
        val dirY = normY / mag
        val effectiveMag = ((mag - deadzone) / (1f - deadzone).coerceAtLeast(0.01f)).coerceIn(0f, 1f)

        val forwardDir = when {
            dirY >= AXIS_DIRECTION_THRESHOLD -> 1
            dirY <= -AXIS_DIRECTION_THRESHOLD -> -1
            else -> 0
        }
        val horizStrength = if (abs(dirX) >= AXIS_DIRECTION_THRESHOLD) {
            val horizRatio = ((abs(dirX) - AXIS_DIRECTION_THRESHOLD) / (1f - AXIS_DIRECTION_THRESHOLD)).coerceIn(0f, 1f)
            val shaped = (effectiveMag * horizRatio).coerceIn(0f, 1f)
            if (dirX > 0f) -shaped else shaped // positive turn = left (CCW), negative = right (CW)
        } else {
            0f
        }

        val strafeDir = if (horizontalMode == JoystickHorizontalMode.STRAFE) {
            when {
                dirX <= -AXIS_DIRECTION_THRESHOLD -> 1
                dirX >= AXIS_DIRECTION_THRESHOLD -> -1
                else -> 0
            }
        } else {
            0
        }
        val turnRate = if (horizontalMode == JoystickHorizontalMode.TURN) horizStrength else 0f
        val runDetent = mag >= runThreshold && (forwardDir != 0 || strafeDir != 0)

        return TouchJoystickState(
            forwardDir = forwardDir,
            strafeDir = strafeDir,
            turnRate = turnRate,
            runDetent = runDetent,
            active = true,
        ) to (normX to normY)
    }
}

/** Discrete movement directions supported by [VirtualTouchJoystick] keyboard and TalkBack actions. */
enum class JoystickDirection {
    FORWARD,
    BACKWARD,
    LEFT,
    RIGHT,
}
