package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.LinkpointColors
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.ResolvedLook

/*
 * The themed linear/stacked track chrome (TrackSegment, ThemedLinearTrack, ThemedStackedTrack), extracted verbatim from
 * ThemedToolChrome.kt so that file stays within its shrinking
 * file-size ratchet budget. Same package; callers unchanged.
 */
/** A single proportional segment rendered inside [ThemedStackedTrack]. */
@Immutable
data class TrackSegment(
    val fraction: Float,
    val color: Color,
)

/**
 * Theme-adapted linear progress/meter track with a recessed [LinkpointColors.trackFill]
 * interior and a [ResolvedLook.controlBorderWidth] [LinkpointColors.trackOutline] border
 * (WCAG 2.2 SC 1.4.11, G209). Defaults to [ResolvedLook.progressTrackShape].
 *
 * Exposes determinate [ProgressBarRangeInfo] semantics in `0f..1f` by default (WCAG 2.2
 * SC 4.1.2, SC 1.3.1), with optional [contentDescription] and [stateDescription]. Set
 * [decorative] to `true` to suppress progress semantics on purely ornamental bars.
 */
@Composable
fun ThemedLinearTrack(
    progress: Float,
    modifier: Modifier = Modifier,
    fillColor: Color = MaterialTheme.colorScheme.primary,
    fillBrush: Brush? = null,
    fillModifier: Modifier = Modifier,
    trackFillColor: Color = LocalLinkpoint.current.trackFill,
    borderColor: Color = LocalLinkpoint.current.trackOutline,
    height: Dp = 6.dp,
    shape: Shape? = null,
    markerFraction: Float? = null,
    markerColor: Color = MaterialTheme.colorScheme.onSurface,
    markerWidth: Dp = 2.dp,
    contentDescription: String? = null,
    stateDescription: String? = null,
    decorative: Boolean = false,
) {
    val look = LocalLinkpointLook.current
    val lp = LocalLinkpoint.current
    val cs = MaterialTheme.colorScheme
    val highContrast = LocalHighContrastEnabled.current || look.highContrast
    val resolvedShape = shape ?: look.progressTrackShape
    val borderWidth = if (highContrast) look.controlBorderWidth.coerceAtLeast(2.dp) else look.controlBorderWidth
    val clamped = if (progress.isNaN()) 0f else progress.coerceIn(0f, 1f)
    val isSkeuomorphBevel = look.usesSkeuomorphTactileBevel()
    val grooveCornerRadius = if (resolvedShape == RectangleShape) 0.dp else height / 2
    val recessedWellBrush = if (isSkeuomorphBevel && !highContrast) {
        skeuomorphRecessedWellBrush(
            resolveSkeuomorphRecessedLighting(
                isLight = lp.isLight,
                scrim = cs.scrim,
                surfaceContainerLowest = cs.surfaceContainerLowest,
                specularHighlight = lp.specularHighlight,
                highContrast = false,
            ),
        )
    } else {
        null
    }
    val fillSheenBrush = if (isSkeuomorphBevel) {
        skeuomorphFillSheenBrush(
            isLight = lp.isLight,
            scrim = cs.scrim,
            surfaceContainerLowest = cs.surfaceContainerLowest,
            specularHighlight = lp.specularHighlight,
            highContrast = highContrast,
        )
    } else {
        null
    }
    val semanticsModifier = if (decorative) {
        Modifier.clearAndSetSemantics {}
    } else {
        Modifier.semantics {
            progressBarRangeInfo = ProgressBarRangeInfo(current = clamped, range = 0f..1f)
            if (!contentDescription.isNullOrBlank()) {
                this.contentDescription = contentDescription
            }
            if (!stateDescription.isNullOrBlank()) {
                this.stateDescription = stateDescription
            }
        }
    }
    Box(
        modifier = modifier
            .then(semanticsModifier)
            .fillMaxWidth()
            .height(height)
            .clip(resolvedShape)
            .background(trackFillColor)
            .then(
                if (recessedWellBrush != null) {
                    Modifier
                        .background(recessedWellBrush)
                        .roundedTactileBevel(
                            cornerRadius = grooveCornerRadius,
                            raised = false,
                            drawRim = false,
                        )
                } else {
                    Modifier
                },
            )
            .themedBorder(color = borderColor, width = borderWidth, shape = resolvedShape),
    ) {
        if (clamped > 0f) {
            val fillBackgroundModifier = if (fillBrush != null) {
                Modifier.background(fillBrush)
            } else {
                Modifier.background(fillColor)
            }
            Box(
                modifier = fillModifier
                    .fillMaxHeight()
                    .fillMaxWidth(fraction = clamped)
                    .then(fillBackgroundModifier)
                    .then(
                        if (fillSheenBrush != null) {
                            Modifier.background(fillSheenBrush)
                        } else {
                            Modifier
                        },
                    ),
            )
        }
        val clampedMarker = markerFraction?.takeIf { it.isFinite() }?.coerceIn(0f, 1f)
        if (clampedMarker != null) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val markerWidthPx = markerWidth.toPx().coerceAtLeast(1f)
                val rawX = if (layoutDirection == LayoutDirection.Rtl) {
                    size.width * (1f - clampedMarker) - markerWidthPx
                } else {
                    size.width * clampedMarker
                }
                val x = rawX.coerceIn(0f, (size.width - markerWidthPx).coerceAtLeast(0f))
                drawRect(
                    color = markerColor,
                    topLeft = Offset(x, 0f),
                    size = Size(markerWidthPx, size.height),
                )
            }
        }
    }
}

/**
 * Theme-adapted multi-segment stacked bar with a recessed [LinkpointColors.trackFill]
 * interior and a [ResolvedLook.controlBorderWidth] [LinkpointColors.trackOutline] border
 * (WCAG 2.2 SC 1.4.11, G209). Defaults to [ResolvedLook.progressTrackShape].
 */
@Composable
fun ThemedStackedTrack(
    segments: List<TrackSegment>,
    modifier: Modifier = Modifier,
    trackFillColor: Color = LocalLinkpoint.current.trackFill,
    borderColor: Color = LocalLinkpoint.current.trackOutline,
    height: Dp = 16.dp,
    shape: Shape? = null,
    minSegmentWidth: Dp = 3.dp,
) {
    val look = LocalLinkpointLook.current
    val lp = LocalLinkpoint.current
    val cs = MaterialTheme.colorScheme
    val highContrast = LocalHighContrastEnabled.current || look.highContrast
    val resolvedShape = shape ?: look.progressTrackShape
    val borderWidth = if (highContrast) look.controlBorderWidth.coerceAtLeast(2.dp) else look.controlBorderWidth
    val isSkeuomorphBevel = look.usesSkeuomorphTactileBevel()
    val grooveCornerRadius = if (resolvedShape == RectangleShape) 0.dp else height / 2
    val recessedWellBrush = if (isSkeuomorphBevel && !highContrast) {
        skeuomorphRecessedWellBrush(
            resolveSkeuomorphRecessedLighting(
                isLight = lp.isLight,
                scrim = cs.scrim,
                surfaceContainerLowest = cs.surfaceContainerLowest,
                specularHighlight = lp.specularHighlight,
                highContrast = false,
            ),
        )
    } else {
        null
    }
    val segmentSheenBrush = if (isSkeuomorphBevel) {
        skeuomorphFillSheenBrush(
            isLight = lp.isLight,
            scrim = cs.scrim,
            surfaceContainerLowest = cs.surfaceContainerLowest,
            specularHighlight = lp.specularHighlight,
            highContrast = highContrast,
        )
    } else {
        null
    }
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .clip(resolvedShape)
            .background(trackFillColor)
            .then(
                if (recessedWellBrush != null) {
                    Modifier
                        .background(recessedWellBrush)
                        .roundedTactileBevel(
                            cornerRadius = grooveCornerRadius,
                            raised = false,
                            drawRim = false,
                        )
                } else {
                    Modifier
                },
            )
            .themedBorder(color = borderColor, width = borderWidth, shape = resolvedShape),
    ) {
        var cursorX = 0f
        val minNonZeroPx = minSegmentWidth.toPx()
        for (segment in segments) {
            if (segment.fraction <= 0f || cursorX >= size.width) continue
            val rawW = segment.fraction.coerceIn(0f, 1f) * size.width
            val w = maxOf(minNonZeroPx, rawW).coerceAtMost(size.width - cursorX)
            if (w > 0f) {
                drawRect(
                    color = segment.color,
                    topLeft = Offset(cursorX, 0f),
                    size = Size(w, size.height),
                )
                if (segmentSheenBrush != null) {
                    drawRect(
                        brush = segmentSheenBrush,
                        topLeft = Offset(cursorX, 0f),
                        size = Size(w, size.height),
                    )
                }
                cursorX += w
            }
        }
    }
}
