package app.linkpoint.viewer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.LocalLinkpointLook
import kotlin.math.roundToInt

/** Live stylus hover cursor state rendered above `ProjectedWorldLabelOverlay` on `WorldScreen`. */
internal data class StylusHoverState(
    val xPx: Float,
    val yPx: Float,
    val targetLabel: String? = null,
    val isHudTarget: Boolean = false,
)

/**
 * Lightweight stylus hover reticle and compact target label chip layered above
 * `ProjectedWorldLabelOverlay` in `WorldScreen`.
 */
@Composable
internal fun StylusHoverReticleOverlay(
    hoverState: StylusHoverState?,
    visible: Boolean,
    modifier: Modifier = Modifier,
) {
    if (!visible || hoverState == null) return

    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = LocalDensity.current
    val reticleColor = if (hoverState.isHudTarget) cs.tertiary else cs.primary
    val ringRadiusPx = with(density) { 12.dp.toPx() }
    val innerDotRadiusPx = with(density) { 2.5.dp.toPx() }
    val tickInnerPx = with(density) { 15.dp.toPx() }
    val tickOuterPx = with(density) { 20.dp.toPx() }
    val strokeWidthPx = with(density) { 1.75.dp.toPx() }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .testTag("stylus_hover_reticle"),
    ) {
        val maxWidthPx = with(density) { maxWidth.toPx() }
        val maxHeightPx = with(density) { maxHeight.toPx() }
        val cx = hoverState.xPx.coerceIn(0f, maxWidthPx)
        val cy = hoverState.yPx.coerceIn(0f, maxHeightPx)

        Canvas(modifier = Modifier.fillMaxSize()) {
            val center = Offset(cx, cy)
            drawCircle(
                color = reticleColor.copy(alpha = 0.22f),
                radius = ringRadiusPx,
                center = center,
            )
            drawCircle(
                color = reticleColor,
                radius = ringRadiusPx,
                center = center,
                style = Stroke(width = strokeWidthPx),
            )
            drawCircle(
                color = reticleColor,
                radius = innerDotRadiusPx,
                center = center,
            )
            drawLine(
                color = reticleColor,
                start = Offset(cx - tickOuterPx, cy),
                end = Offset(cx - tickInnerPx, cy),
                strokeWidth = strokeWidthPx,
            )
            drawLine(
                color = reticleColor,
                start = Offset(cx + tickInnerPx, cy),
                end = Offset(cx + tickOuterPx, cy),
                strokeWidth = strokeWidthPx,
            )
            drawLine(
                color = reticleColor,
                start = Offset(cx, cy - tickOuterPx),
                end = Offset(cx, cy - tickInnerPx),
                strokeWidth = strokeWidthPx,
            )
            drawLine(
                color = reticleColor,
                start = Offset(cx, cy + tickInnerPx),
                end = Offset(cx, cy + tickOuterPx),
                strokeWidth = strokeWidthPx,
            )
        }

        val label = hoverState.targetLabel?.takeIf { it.isNotBlank() }
        if (label != null) {
            val horizontalOffsetPx = with(density) { 18.dp.toPx() }
            val verticalOffsetPx = with(density) { 36.dp.toPx() }
            val estimatedChipWidthPx = with(density) { 200.dp.toPx() }
            val marginPx = with(density) { 8.dp.toPx() }
            val chipX = if (cx + horizontalOffsetPx + estimatedChipWidthPx > maxWidthPx) {
                (cx - estimatedChipWidthPx).coerceAtLeast(marginPx)
            } else {
                (cx + horizontalOffsetPx).coerceAtLeast(marginPx)
            }
            val chipY = if (cy - verticalOffsetPx < marginPx) {
                (cy + horizontalOffsetPx).coerceAtMost((maxHeightPx - verticalOffsetPx).coerceAtLeast(marginPx))
            } else {
                cy - verticalOffsetPx
            }

            Surface(
                shape = look.chipShape,
                color = cs.surfaceContainerHigh.copy(alpha = 0.92f),
                contentColor = cs.onSurface,
                border = BorderStroke(1.dp, reticleColor.copy(alpha = 0.65f)),
                shadowElevation = 4.dp,
                modifier = Modifier
                    .offset { IntOffset(chipX.roundToInt(), chipY.roundToInt()) }
                    // Transient hover label: keep it out of the TalkBack tree
                    // (the chip testTag in this chain stays findable in tests).
                    .clearAndSetSemantics {}
                    .testTag("stylus_hover_label"),
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Medium,
                    color = cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
        }
    }
}
