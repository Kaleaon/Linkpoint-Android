package app.linkpoint.viewer.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.data.JoystickHorizontalMode
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.rememberHapticPerformer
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

        if (mag < deadzone) {
            return TouchJoystickState.NEUTRAL.copy(active = true) to (normX to normY)
        }

        val forwardDir = when {
            normY >= deadzone -> 1
            normY <= -deadzone -> -1
            else -> 0
        }
        val horizStrength = if (abs(normX) >= deadzone) {
            val shaped = ((abs(normX) - deadzone) / (1f - deadzone).coerceAtLeast(0.01f)).coerceIn(0f, 1f)
            if (normX > 0f) -shaped else shaped // positive turn = left (CCW), negative = right (CW)
        } else {
            0f
        }

        val strafeDir = if (horizontalMode == JoystickHorizontalMode.STRAFE) {
            when {
                normX <= -deadzone -> 1 // strafe left
                normX >= deadzone -> -1 // strafe right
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

/**
 * Theme-faithful on-screen virtual analog thumbstick for one-handed 3D avatar movement.
 * Uses only `MaterialTheme.colorScheme` and `LocalLinkpointLayout` tokens so it blends seamlessly
 * across all 41 palettes and 8 layout packs.
 */
@Composable
fun VirtualTouchJoystick(
    horizontalMode: JoystickHorizontalMode,
    onStateChanged: (TouchJoystickState) -> Unit,
    modifier: Modifier = Modifier,
    diameter: Dp = 136.dp,
) {
    val cs = MaterialTheme.colorScheme
    val layout = LocalLinkpointLayout.current
    val density = LocalDensity.current
    val performHaptic = rememberHapticPerformer()
    val maxRadiusPx = with(density) { (diameter * 0.34f).toPx() }
    val currentHorizontalMode by rememberUpdatedState(horizontalMode)
    val currentMaxRadiusPx by rememberUpdatedState(maxRadiusPx)
    val currentOnStateChanged by rememberUpdatedState(onStateChanged)

    var knobNormX by remember { mutableFloatStateOf(0f) }
    var knobNormY by remember { mutableFloatStateOf(0f) }
    var isPressed by remember { mutableStateOf(false) }
    var isRunDetent by remember { mutableStateOf(false) }

    DisposableEffect(Unit) {
        onDispose { currentOnStateChanged(TouchJoystickState.NEUTRAL) }
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(diameter)
            .semantics {
                contentDescription = if (horizontalMode == JoystickHorizontalMode.TURN) {
                    "Virtual movement joystick: drag to walk, run, and turn"
                } else {
                    "Virtual movement joystick: drag to walk, run, and strafe"
                }
            }
            .testTag("world_touch_joystick")
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    val center = Offset(size.width / 2f, size.height / 2f)
                    isPressed = true
                    performHaptic(HapticEffect.MOVEMENT_PRESS)

                    fun emitForPosition(pos: Offset) {
                        val (state, norm) = VirtualJoystickMath.resolve(
                            dxPx = pos.x - center.x,
                            dyPx = pos.y - center.y,
                            maxRadiusPx = currentMaxRadiusPx,
                            horizontalMode = currentHorizontalMode,
                        )
                        knobNormX = norm.first
                        knobNormY = norm.second
                        if (state.runDetent && !isRunDetent) {
                            performHaptic(HapticEffect.SELECTION_TICK)
                        }
                        isRunDetent = state.runDetent
                        currentOnStateChanged(state)
                    }

                    try {
                        emitForPosition(down.position)
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id }
                            if (change == null || !change.pressed) {
                                break
                            }
                            change.consume()
                            emitForPosition(change.position)
                        }
                    } finally {
                        knobNormX = 0f
                        knobNormY = 0f
                        isPressed = false
                        isRunDetent = false
                        currentOnStateChanged(TouchJoystickState.NEUTRAL)
                    }
                }
            },
    ) {
        Canvas(modifier = Modifier.size(diameter)) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val outerRadius = size.minDimension * 0.46f
            val runRingRadius = VirtualJoystickMath.runRingRadiusPx(maxRadiusPx)
            val strokePx = layout.borderWidth.coerceAtLeast(1.dp).toPx()

            // Translucent themed base ring
            drawCircle(
                color = cs.surface.copy(alpha = if (isPressed) 0.72f else 0.56f),
                radius = outerRadius,
                center = center,
            )
            // Outer border highlighting active run detent in tertiary/primary color
            drawCircle(
                color = when {
                    isRunDetent -> cs.tertiary
                    isPressed -> cs.primary
                    else -> cs.outlineVariant.copy(alpha = 0.85f)
                },
                radius = outerRadius,
                center = center,
                style = Stroke(width = if (isRunDetent) strokePx * 2.2f else strokePx * 1.4f),
            )
            // Subtle inner run-threshold guide ring
            drawCircle(
                color = (if (isRunDetent) cs.tertiary else cs.onSurfaceVariant).copy(alpha = if (isRunDetent) 0.45f else 0.18f),
                radius = runRingRadius,
                center = center,
                style = Stroke(width = strokePx),
            )
            // Crosshair direction ticks
            val tickInner = outerRadius * 0.72f
            val tickOuter = outerRadius * 0.88f
            val tickColor = cs.onSurfaceVariant.copy(alpha = 0.42f)
            drawLine(tickColor, Offset(center.x, center.y - tickInner), Offset(center.x, center.y - tickOuter), strokeWidth = strokePx * 1.5f)
            drawLine(tickColor, Offset(center.x, center.y + tickInner), Offset(center.x, center.y + tickOuter), strokeWidth = strokePx * 1.5f)
            drawLine(tickColor, Offset(center.x - tickInner, center.y), Offset(center.x - tickOuter, center.y), strokeWidth = strokePx * 1.5f)
            drawLine(tickColor, Offset(center.x + tickInner, center.y), Offset(center.x + tickOuter, center.y), strokeWidth = strokePx * 1.5f)

            // Thumbstick knob
            val knobCenter = Offset(
                x = center.x + knobNormX * maxRadiusPx,
                y = center.y - knobNormY * maxRadiusPx,
            )
            val knobRadius = outerRadius * 0.40f
            drawCircle(
                color = when {
                    isRunDetent -> cs.tertiaryContainer
                    isPressed -> cs.primaryContainer
                    else -> cs.surfaceContainerHigh.copy(alpha = 0.94f)
                },
                radius = knobRadius,
                center = knobCenter,
            )
            drawCircle(
                color = when {
                    isRunDetent -> cs.tertiary
                    isPressed -> cs.primary
                    else -> cs.outline
                },
                radius = knobRadius,
                center = knobCenter,
                style = Stroke(width = strokePx * 1.8f),
            )
            drawCircle(
                color = when {
                    isRunDetent -> cs.tertiary
                    isPressed -> cs.primary
                    else -> cs.onSurfaceVariant.copy(alpha = 0.65f)
                },
                radius = knobRadius * 0.24f,
                center = knobCenter,
            )
        }
    }
}
