package app.linkpoint.viewer.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.world.shared.ProjectedPointAtBeam
import kotlinx.coroutines.flow.StateFlow

private const val POINTAT_OUTER_GLOW_ALPHA = 0.28f
private const val POINTAT_MID_GLOW_ALPHA = 0.58f
private const val POINTAT_CORE_ALPHA = 0.95f
private const val POINTAT_RING_OUTER_ALPHA = 0.35f
private const val POINTAT_RING_INNER_ALPHA = 0.90f

/**
 * Non-interactive 2D Compose [Canvas] overlay that renders projected avatar `EffectPointAt`
 * glowing segmented selection beams and concentric target rings above `WorldSurfaceView`
 * and strictly beneath RLVa vision-sphere scrims and HUD controls.
 *
 * Isolates [beamsFlow] collection inside this leaf composable so camera movement never
 * triggers recomposition of `WorldScreen`, intercepts zero pointer events, and adds zero
 * TalkBack nodes.
 */
@Composable
fun ProjectedPointAtBeamOverlay(
    beamsFlow: StateFlow<List<ProjectedPointAtBeam>>,
    visible: Boolean,
    modifier: Modifier = Modifier,
) {
    if (!visible) return

    val beamsState = beamsFlow.collectAsStateWithLifecycle()
    val coreHighlight = MaterialTheme.colorScheme.onPrimary.copy(alpha = POINTAT_CORE_ALPHA)

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .testTag("world_pointat_beam_overlay"),
    ) {
        val beams = beamsState.value
        if (beams.isEmpty() || size.width <= 1f || size.height <= 1f) return@Canvas

        val outerGlowWidth = 10.dp.toPx()
        val midGlowWidth = 4.5.dp.toPx()
        val coreWidth = 2.dp.toPx()
        val dashEffect = PathEffect.dashPathEffect(floatArrayOf(12.dp.toPx(), 4.dp.toPx()), 0f)
        val sourceHaloRadius = 7.dp.toPx()
        val sourceCoreRadius = 3.dp.toPx()
        val targetOuterRadius = 15.dp.toPx()
        val targetInnerRadius = 9.dp.toPx()
        val targetCoreRadius = 3.dp.toPx()
        val outerRingStroke = Stroke(width = 1.5.dp.toPx())
        val innerRingStroke = Stroke(width = 2.dp.toPx())

        // Draw far-to-near so closer selection beams remain crisp on top.
        for (i in beams.lastIndex downTo 0) {
            val beam = beams[i]
            val accent = Color(beam.colorArgb)
            val origin = Offset(beam.sourceScreenX, beam.sourceScreenY)
            val target = Offset(beam.targetScreenX, beam.targetScreenY)

            // Outer atmospheric glow along the beam
            drawLine(
                color = accent.copy(alpha = POINTAT_OUTER_GLOW_ALPHA),
                start = origin,
                end = target,
                strokeWidth = outerGlowWidth,
                cap = StrokeCap.Round,
            )
            // Mid luminous beam body
            drawLine(
                color = accent.copy(alpha = POINTAT_MID_GLOW_ALPHA),
                start = origin,
                end = target,
                strokeWidth = midGlowWidth,
                cap = StrokeCap.Round,
            )
            // Segmented bright core
            drawLine(
                color = coreHighlight,
                start = origin,
                end = target,
                strokeWidth = coreWidth,
                cap = StrokeCap.Round,
                pathEffect = dashEffect,
            )

            // Source hand glow anchor
            drawCircle(
                color = accent.copy(alpha = POINTAT_OUTER_GLOW_ALPHA),
                radius = sourceHaloRadius,
                center = origin,
            )
            drawCircle(
                color = coreHighlight,
                radius = sourceCoreRadius,
                center = origin,
            )

            // Concentric target rings at selection point
            drawCircle(
                color = accent.copy(alpha = POINTAT_RING_OUTER_ALPHA),
                radius = targetOuterRadius,
                center = target,
                style = outerRingStroke,
            )
            drawCircle(
                color = accent.copy(alpha = POINTAT_RING_INNER_ALPHA),
                radius = targetInnerRadius,
                center = target,
                style = innerRingStroke,
            )
            drawCircle(
                color = coreHighlight,
                radius = targetCoreRadius,
                center = target,
            )
        }
    }
}
