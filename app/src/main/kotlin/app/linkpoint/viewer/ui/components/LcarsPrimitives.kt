package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.linkpoint.viewer.theme.LcarsChromeTokens
import app.linkpoint.viewer.theme.LocalLinkpointLook

/**
 * Pure geometry builder for an authentic LCARS concave quarter-arc elbow [Path].
 *
 * When [flipVertical] is `false` (default), traces a top-left outer arc sweeping right into the
 * top horizontal bar with a concave inner quarter-arc cut where the bar meets the vertical spine.
 * When [flipVertical] is `true`, mirrors vertically to trace a bottom-left concave elbow.
 */
fun buildLcarsElbowPath(
    widthPx: Float,
    heightPx: Float,
    spineWidthPx: Float,
    barHeightPx: Float,
    outerRadiusPx: Float,
    innerRadiusPx: Float,
    flipVertical: Boolean = false,
): Path {
    val path = Path()
    if (widthPx <= 0f || heightPx <= 0f) return path

    val spineW = spineWidthPx.coerceIn(0f, widthPx)
    val barH = barHeightPx.coerceIn(0f, heightPx)
    val outerR = outerRadiusPx.coerceIn(0f, minOf(widthPx, heightPx * 0.7f))
    val innerR = innerRadiusPx.coerceIn(0f, minOf(widthPx - spineW, heightPx - barH).coerceAtLeast(0f))

    if (!flipVertical) {
        path.moveTo(0f, heightPx)
        path.lineTo(0f, outerR)
        if (outerR > 0f) {
            path.arcTo(
                rect = Rect(0f, 0f, outerR * 2f, outerR * 2f),
                startAngleDegrees = 180f,
                sweepAngleDegrees = 90f,
                forceMoveTo = false,
            )
        }
        path.lineTo(widthPx, 0f)
        path.lineTo(widthPx, barH)
        path.lineTo(spineW + innerR, barH)
        if (innerR > 0f) {
            path.arcTo(
                rect = Rect(spineW, barH, spineW + innerR * 2f, barH + innerR * 2f),
                startAngleDegrees = 270f,
                sweepAngleDegrees = -90f,
                forceMoveTo = false,
            )
        }
        path.lineTo(spineW, heightPx)
        path.close()
    } else {
        val barTop = heightPx - barH
        path.moveTo(0f, 0f)
        path.lineTo(spineW, 0f)
        path.lineTo(spineW, barTop - innerR)
        if (innerR > 0f) {
            path.arcTo(
                rect = Rect(spineW, barTop - innerR * 2f, spineW + innerR * 2f, barTop),
                startAngleDegrees = 180f,
                sweepAngleDegrees = -90f,
                forceMoveTo = false,
            )
        }
        path.lineTo(widthPx, barTop)
        path.lineTo(widthPx, heightPx)
        path.lineTo(outerR, heightPx)
        if (outerR > 0f) {
            path.arcTo(
                rect = Rect(0f, heightPx - outerR * 2f, outerR * 2f, heightPx),
                startAngleDegrees = 90f,
                sweepAngleDegrees = 90f,
                forceMoveTo = false,
            )
        }
        path.close()
    }
    return path
}

/**
 * Tokenized LCARS pill cap indicator (used in section titles and settings group headers).
 */
@Composable
fun LcarsPillCap(
    color: Color,
    width: Dp,
    height: Dp,
    modifier: Modifier = Modifier,
    shape: Shape = LocalLinkpointLook.current.lcars.pillShape,
) {
    Box(
        modifier = modifier
            .size(width = width, height = height)
            .clip(shape)
            .background(color),
    )
}

/**
 * Tokenized LCARS dual-capsule bottom-sheet drag handle.
 */
@Composable
fun LcarsDualCapsuleHandle(
    primaryColor: Color,
    secondaryColor: Color,
    modifier: Modifier = Modifier,
    tokens: LcarsChromeTokens = LocalLinkpointLook.current.lcars,
) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(tokens.dragHandleGap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LcarsPillCap(
            color = primaryColor,
            width = tokens.dragHandlePrimaryWidth,
            height = tokens.dragHandleHeight,
            shape = tokens.pillShape,
        )
        LcarsPillCap(
            color = secondaryColor,
            width = tokens.dragHandleSecondaryWidth,
            height = tokens.dragHandleHeight,
            shape = tokens.pillShape,
        )
    }
}

/**
 * Horizontal LCARS three-segment sweep bar: primary flex segment, secondary accent block,
 * and tertiary rounded end-cap.
 */
@Composable
fun LcarsSweepBar(
    modifier: Modifier = Modifier,
    height: Dp = LocalLinkpointLook.current.lcars.sweepBarHeight,
    gap: Dp = (LocalLinkpointLook.current.spacingUnit * 0.5f).coerceAtLeast(LocalLinkpointLook.current.lcars.dragHandleGap),
    primaryColor: Color = MaterialTheme.colorScheme.primary,
    secondaryColor: Color = MaterialTheme.colorScheme.secondary,
    tertiaryColor: Color = MaterialTheme.colorScheme.tertiary,
    accentBlockWidth: Dp = LocalLinkpointLook.current.lcars.sweepAccentBlockWidth,
    endCapWidth: Dp = LocalLinkpointLook.current.lcars.sweepEndCapWidth,
    endCapShape: Shape = LocalLinkpointLook.current.navIndicatorShape,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(height),
        horizontalArrangement = Arrangement.spacedBy(gap),
    ) {
        Box(
            Modifier
                .weight(1f)
                .fillMaxHeight()
                .background(primaryColor),
        )
        if (accentBlockWidth > 0.dp) {
            Box(
                Modifier
                    .width(accentBlockWidth)
                    .fillMaxHeight()
                    .background(secondaryColor),
            )
        }
        Box(
            Modifier
                .width(endCapWidth)
                .fillMaxHeight()
                .clip(endCapShape)
                .background(tertiaryColor),
        )
    }
}

/**
 * Shared LCARS concave-elbow header combining a [buildLcarsElbowPath] spine/elbow canvas,
 * optional spine code label, tokenized [LcarsSweepBar], and optional header content slot.
 */
@Composable
fun LcarsElbowHeader(
    spineWidth: Dp,
    barHeight: Dp,
    outerRadius: Dp,
    innerRadius: Dp,
    gap: Dp,
    modifier: Modifier = Modifier,
    elbowOverhang: Dp = LocalLinkpointLook.current.lcars.elbowOverhang,
    minHeight: Dp = LocalLinkpointLook.current.lcars.wideHeaderMinHeight,
    elbowColor: Color = MaterialTheme.colorScheme.primary,
    elbowLabel: String? = null,
    elbowLabelColor: Color = MaterialTheme.colorScheme.onPrimary,
    sweepPrimaryColor: Color = MaterialTheme.colorScheme.primary,
    sweepSecondaryColor: Color = MaterialTheme.colorScheme.secondary,
    sweepTertiaryColor: Color = MaterialTheme.colorScheme.tertiary,
    accentBlockWidth: Dp = LocalLinkpointLook.current.lcars.sweepAccentBlockWidth,
    endCapWidth: Dp = LocalLinkpointLook.current.lcars.sweepEndCapWidth,
    endCapShape: Shape = LocalLinkpointLook.current.navIndicatorShape,
    showSweepBar: Boolean = true,
    showLeadingElbow: Boolean = true,
    headerContent: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = minHeight)
            .height(IntrinsicSize.Min),
        verticalAlignment = if (showSweepBar) Alignment.Top else Alignment.CenterVertically,
    ) {
        if (showLeadingElbow) {
            Box(
                modifier = Modifier
                    .width(spineWidth + elbowOverhang)
                    .fillMaxHeight(),
            ) {
                Canvas(Modifier.fillMaxSize()) {
                    val elbowPath = buildLcarsElbowPath(
                        widthPx = size.width,
                        heightPx = size.height,
                        spineWidthPx = spineWidth.toPx(),
                        barHeightPx = barHeight.toPx(),
                        outerRadiusPx = outerRadius.toPx(),
                        innerRadiusPx = innerRadius.toPx(),
                    )
                    drawPath(elbowPath, color = elbowColor)
                }
                if (!elbowLabel.isNullOrEmpty()) {
                    val compactSpine = spineWidth < 68.dp
                    val baseLabelStyle = MaterialTheme.typography.labelSmall
                    Text(
                        text = elbowLabel,
                        style = if (compactSpine) {
                            baseLabelStyle.copy(fontSize = 8.5.sp)
                        } else {
                            baseLabelStyle
                        },
                        fontWeight = FontWeight.Bold,
                        letterSpacing = if (compactSpine) 0.2.sp else 0.8.sp,
                        color = elbowLabelColor,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .width(spineWidth)
                            .padding(horizontal = if (compactSpine) 3.dp else 6.dp, vertical = 4.dp),
                    )
                }
            }
            Spacer(Modifier.width(gap))
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
            verticalArrangement = if (showSweepBar) Arrangement.SpaceBetween else Arrangement.Center,
        ) {
            if (showSweepBar) {
                LcarsSweepBar(
                    height = barHeight,
                    gap = gap,
                    primaryColor = sweepPrimaryColor,
                    secondaryColor = sweepSecondaryColor,
                    tertiaryColor = sweepTertiaryColor,
                    accentBlockWidth = accentBlockWidth,
                    endCapWidth = endCapWidth,
                    endCapShape = endCapShape,
                )
            }
            if (headerContent != null) {
                headerContent()
            }
        }
    }
}

/**
 * Tokenized LCARS vertical panel spine using [buildLcarsElbowPath] for authentic top and bottom
 * concave elbows separated by a secondary accent block.
 */
@Composable
fun LcarsPanelSpine(
    accentColor: Color,
    modifier: Modifier = Modifier,
    secondaryColor: Color = MaterialTheme.colorScheme.secondary,
    tertiaryColor: Color = MaterialTheme.colorScheme.tertiary,
    tokens: LcarsChromeTokens = LocalLinkpointLook.current.lcars,
) {
    val totalWidth = tokens.wideSpineWidth + tokens.panelSpineSweepBarHeight
    Column(
        modifier = modifier
            .width(totalWidth)
            .fillMaxHeight()
            .padding(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(tokens.panelSpineGap),
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1.4f),
        ) {
            val topPath = buildLcarsElbowPath(
                widthPx = size.width,
                heightPx = size.height,
                spineWidthPx = tokens.wideSpineWidth.toPx(),
                barHeightPx = tokens.panelSpineSweepBarHeight.toPx(),
                outerRadiusPx = tokens.compactElbowOuterRadius.toPx(),
                innerRadiusPx = tokens.compactElbowInnerRadius.toPx(),
                flipVertical = false,
            )
            drawPath(topPath, color = accentColor)
        }
        Box(
            Modifier
                .width(tokens.wideSpineWidth)
                .weight(0.6f)
                .background(secondaryColor),
        )
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .weight(0.8f),
        ) {
            val bottomPath = buildLcarsElbowPath(
                widthPx = size.width,
                heightPx = size.height,
                spineWidthPx = tokens.wideSpineWidth.toPx(),
                barHeightPx = tokens.panelSpineSweepBarHeight.toPx(),
                outerRadiusPx = tokens.compactElbowOuterRadius.toPx(),
                innerRadiusPx = tokens.compactElbowInnerRadius.toPx(),
                flipVertical = true,
            )
            drawPath(bottomPath, color = tertiaryColor)
        }
    }
}
