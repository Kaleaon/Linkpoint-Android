package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Distinct geometric shape encoding for peer presence on IM thread chips and accessibility previews
 * so online, blocked, and offline states remain distinguishable independent of color perception.
 */
@Immutable
enum class PresenceMarkerKind(val shapeName: String) {
    ONLINE("filled_circle"),
    BLOCKED("slashed_circle"),
    OFFLINE("hollow_ring"),
}

val PresenceMarkerShapeKey = SemanticsPropertyKey<PresenceMarkerKind>("PresenceMarkerShape")
var SemanticsPropertyReceiver.presenceMarkerShape by PresenceMarkerShapeKey

/**
 * Renders a shape-encoded presence indicator:
 * - [PresenceMarkerKind.ONLINE]: filled circle
 * - [PresenceMarkerKind.BLOCKED]: stroked circle with diagonal slash
 * - [PresenceMarkerKind.OFFLINE]: hollow stroked ring
 */
@Composable
fun PresenceStatusMarker(
    kind: PresenceMarkerKind,
    color: Color,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    size: Dp = 12.dp,
) {
    Canvas(
        modifier = modifier
            .size(size)
            .semantics {
                presenceMarkerShape = kind
                if (contentDescription != null) {
                    this.contentDescription = contentDescription
                }
            },
    ) {
        val radius = this.size.minDimension * 0.42f
        val strokeWidth = (this.size.minDimension * 0.16f).coerceAtLeast(1.5f)
        val center = Offset(this.size.width * 0.5f, this.size.height * 0.5f)
        when (kind) {
            PresenceMarkerKind.ONLINE -> {
                drawCircle(
                    color = color,
                    radius = radius,
                    center = center,
                )
            }

            PresenceMarkerKind.BLOCKED -> {
                drawCircle(
                    color = color,
                    radius = radius,
                    center = center,
                    style = Stroke(width = strokeWidth),
                )
                val slashOffset = radius * 0.68f
                drawLine(
                    color = color,
                    start = Offset(center.x - slashOffset, center.y - slashOffset),
                    end = Offset(center.x + slashOffset, center.y + slashOffset),
                    strokeWidth = strokeWidth,
                    cap = StrokeCap.Round,
                )
            }

            PresenceMarkerKind.OFFLINE -> {
                drawCircle(
                    color = color,
                    radius = radius,
                    center = center,
                    style = Stroke(width = strokeWidth),
                )
            }
        }
    }
}
