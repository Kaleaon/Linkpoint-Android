package app.linkpoint.viewer.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.LinkpointColors
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LocalLinkpointMotion
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.RadialHudCenterReticleStyle
import app.linkpoint.viewer.theme.hudOverlayBorderColor
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.theme.resolveTacticalStrokeTokens
import app.linkpoint.viewer.theme.resolveViewportDualToneStrokeColors
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.drawArtDecoDiamondReticle
import app.linkpoint.viewer.ui.components.drawPipBoyViewportReticle
import app.linkpoint.viewer.ui.components.rememberReducedMotionEnabled
import app.linkpoint.viewer.ui.components.resolveArtDecoRadialHudColors
import kotlin.math.roundToInt

/** Live stylus hover cursor state rendered above `ProjectedWorldLabelOverlay` on `WorldScreen`. */
data class StylusHoverState(
    val xPx: Float,
    val yPx: Float,
    val targetLabel: String? = null,
    val isHudTarget: Boolean = false,
)

/**
 * Resolves the contrasting halo stroke color for [StylusHoverReticleOverlay] so the dual-ring
 * reticle maintains >= 3.0:1 non-text contrast over both pure black and pure white 3D scenes.
 */
fun resolveStylusReticleHaloColor(
    reticleColor: Color,
    extra: LinkpointColors,
    colorScheme: ColorScheme,
    highContrast: Boolean = false,
): Color = resolveViewportDualToneStrokeColors(
    strokeColor = reticleColor,
    preferredHalo = extra.reticleHalo,
    alternateHalo = colorScheme.onSurface,
    highContrast = highContrast,
).halo

/**
 * Lightweight stylus hover reticle and compact target label chip layered above
 * `ProjectedWorldLabelOverlay` in `WorldScreen`.
 */
@Composable
fun StylusHoverReticleOverlay(
    hoverState: StylusHoverState?,
    visible: Boolean,
    modifier: Modifier = Modifier,
    safeDrawingInsets: WindowInsets = WindowInsets.safeDrawing,
) {
    if (!visible || hoverState == null) return

    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val look = LocalLinkpointLook.current
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val safeLeftPx = safeDrawingInsets.getLeft(density, layoutDirection).toFloat()
    val safeTopPx = safeDrawingInsets.getTop(density).toFloat()
    val safeRightPx = safeDrawingInsets.getRight(density, layoutDirection).toFloat()
    val safeBottomPx = safeDrawingInsets.getBottom(density).toFloat()
    val reticleColor = if (hoverState.isHudTarget) cs.tertiary else cs.primary
    val haloColor = resolveStylusReticleHaloColor(reticleColor, lp, cs, highContrast = look.highContrast)
    val ringRadiusPx = with(density) { 12.dp.toPx() }
    val innerDotRadiusPx = with(density) { 2.5.dp.toPx() }
    val dotHaloPadPx = with(density) { 1.25.dp.toPx() }
    val tickInnerPx = with(density) { 15.dp.toPx() }
    val tickOuterPx = with(density) { 20.dp.toPx() }
    val tacticalStrokes = remember(look.highContrast) { resolveTacticalStrokeTokens(look.highContrast) }
    val strokeWidthPx = with(density) { tacticalStrokes.stylusHoverReticle.toPx() }
    val haloPadPx = with(density) { 2.dp.toPx() }
    val haloStrokeWidthPx = strokeWidthPx + haloPadPx
    val isCyberpunk = look.radialHudChrome.useOctagonGeometry
    val isPipBoy = look.navChrome == NavChrome.PIP_BOY
    val isArtDeco = look.radialHudChrome.centerReticleStyle == RadialHudCenterReticleStyle.ART_DECO_DIAMOND
    val reducedMotion = rememberReducedMotionEnabled() || LocalLinkpointMotion.current.isMotionCollapsed
    val artDecoColors = remember(isArtDeco, cs, lp, hoverState.isHudTarget, reducedMotion, look.highContrast) {
        if (isArtDeco) {
            resolveArtDecoRadialHudColors(
                metallic = lp.metallic,
                primary = cs.primary,
                secondary = cs.secondary,
                tertiary = cs.tertiary,
                reticleHalo = lp.reticleHalo,
                alternateHalo = cs.onSurface,
                accentOverride = if (hoverState.isHudTarget) cs.tertiary else null,
                reducedMotion = reducedMotion,
                highContrast = look.highContrast,
            )
        } else {
            null
        }
    }
    val cyberpunkOctagonPath = remember { Path() }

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
            when {
                isCyberpunk -> {
                    populateCyberpunkOctagonPath(
                        center = center,
                        radius = ringRadiusPx,
                        target = cyberpunkOctagonPath,
                    )
                    drawPath(
                        path = cyberpunkOctagonPath,
                        color = reticleColor.copy(alpha = 0.24f),
                    )
                    drawCyberpunkOctagonWireframe(
                        center = center,
                        radius = ringRadiusPx,
                        strokeColor = reticleColor,
                        haloColor = haloColor,
                        strokeWidthPx = strokeWidthPx,
                        haloPadPx = haloPadPx,
                        cap = StrokeCap.Square,
                    )
                    drawCyberpunkDiamondDot(
                        center = center,
                        radius = innerDotRadiusPx,
                        fillColor = reticleColor,
                        haloColor = haloColor,
                        haloPadPx = dotHaloPadPx,
                    )
                    drawCyberpunkDualHaloLine(
                        start = Offset(cx - tickOuterPx, cy),
                        end = Offset(cx - tickInnerPx, cy),
                        strokeColor = reticleColor,
                        haloColor = haloColor,
                        strokeWidthPx = strokeWidthPx,
                        haloPadPx = haloPadPx,
                        cap = StrokeCap.Square,
                    )
                    drawCyberpunkDualHaloLine(
                        start = Offset(cx + tickInnerPx, cy),
                        end = Offset(cx + tickOuterPx, cy),
                        strokeColor = reticleColor,
                        haloColor = haloColor,
                        strokeWidthPx = strokeWidthPx,
                        haloPadPx = haloPadPx,
                        cap = StrokeCap.Square,
                    )
                    drawCyberpunkDualHaloLine(
                        start = Offset(cx, cy - tickOuterPx),
                        end = Offset(cx, cy - tickInnerPx),
                        strokeColor = reticleColor,
                        haloColor = haloColor,
                        strokeWidthPx = strokeWidthPx,
                        haloPadPx = haloPadPx,
                        cap = StrokeCap.Square,
                    )
                    drawCyberpunkDualHaloLine(
                        start = Offset(cx, cy + tickInnerPx),
                        end = Offset(cx, cy + tickOuterPx),
                        strokeColor = reticleColor,
                        haloColor = haloColor,
                        strokeWidthPx = strokeWidthPx,
                        haloPadPx = haloPadPx,
                        cap = StrokeCap.Square,
                    )
                }

                isPipBoy -> {
                    drawRect(
                        color = reticleColor.copy(alpha = 0.18f),
                        topLeft = Offset(cx - ringRadiusPx, cy - ringRadiusPx),
                        size = Size(ringRadiusPx * 2f, ringRadiusPx * 2f),
                    )
                    drawPipBoyViewportReticle(
                        center = center,
                        radius = ringRadiusPx,
                        strokeColor = reticleColor,
                        haloColor = haloColor,
                        strokeWidthPx = strokeWidthPx,
                        haloPadPx = haloPadPx,
                        tickInnerPx = tickInnerPx,
                        tickOuterPx = tickOuterPx,
                        centerPipRadiusPx = innerDotRadiusPx,
                        pipHaloPadPx = dotHaloPadPx,
                        cap = StrokeCap.Square,
                    )
                }

                isArtDeco && artDecoColors != null -> {
                    drawArtDecoDiamondReticle(
                        center = center,
                        outerRadiusPx = ringRadiusPx,
                        colors = artDecoColors,
                        strokeWidthPx = strokeWidthPx,
                        haloPadPx = haloPadPx,
                        tickInnerPx = tickInnerPx,
                        tickOuterPx = tickOuterPx,
                        centerPipHalfExtentPx = innerDotRadiusPx,
                        pipHaloPadPx = dotHaloPadPx,
                        fillAlpha = 0.20f,
                    )
                }

                else -> {
                    drawCircle(
                        color = reticleColor.copy(alpha = 0.24f),
                        radius = ringRadiusPx,
                        center = center,
                    )
                    // Dual-ring reticle halo + foreground ring (matching WorldCenterReticle)
                    drawCircle(
                        color = haloColor,
                        radius = ringRadiusPx,
                        center = center,
                        style = Stroke(width = haloStrokeWidthPx),
                    )
                    drawCircle(
                        color = reticleColor,
                        radius = ringRadiusPx,
                        center = center,
                        style = Stroke(width = strokeWidthPx),
                    )
                    drawCircle(
                        color = haloColor,
                        radius = innerDotRadiusPx + dotHaloPadPx,
                        center = center,
                    )
                    drawCircle(
                        color = reticleColor,
                        radius = innerDotRadiusPx,
                        center = center,
                    )
                    val tickSegments = arrayOf(
                        Offset(cx - tickOuterPx, cy) to Offset(cx - tickInnerPx, cy),
                        Offset(cx + tickInnerPx, cy) to Offset(cx + tickOuterPx, cy),
                        Offset(cx, cy - tickOuterPx) to Offset(cx, cy - tickInnerPx),
                        Offset(cx, cy + tickInnerPx) to Offset(cx, cy + tickOuterPx),
                    )
                    for ((start, end) in tickSegments) {
                        drawLine(color = haloColor, start = start, end = end, strokeWidth = haloStrokeWidthPx)
                        drawLine(color = reticleColor, start = start, end = end, strokeWidth = strokeWidthPx)
                    }
                }
            }
        }

        val label = hoverState.targetLabel?.takeIf { it.isNotBlank() }
        if (label != null) {
            val horizontalOffsetPx = with(density) { 18.dp.toPx() }
            val verticalOffsetPx = with(density) { 36.dp.toPx() }
            val marginPx = with(density) { 8.dp.toPx() }
            val safeWidthPx = (maxWidthPx - safeLeftPx - safeRightPx - marginPx * 2f).coerceAtLeast(0f)
            val safeWidthDp = with(density) { safeWidthPx.toDp() }
            val maxChipWidthDp = minOf(200.dp, safeWidthDp)
            val minChipX = safeLeftPx + marginPx
            val minChipY = safeTopPx + marginPx
            val maxRightEdgePx = maxWidthPx - safeRightPx - marginPx
            val maxBottomEdgePx = maxHeightPx - safeBottomPx - marginPx

            val labelSurfaceColor = cs.hudOverlaySurface(look)
            ThemedSurface(
                role = ThemedSurfaceRole.BADGE,
                shape = look.chipShape,
                containerColor = labelSurfaceColor,
                contentColor = cs.onSurface,
                border = look.borderStroke(
                    color = cs.hudOverlayBorderColor(
                        look = look,
                        baseColor = reticleColor,
                        surfaceBackground = labelSurfaceColor,
                    ),
                ),
                modifier = Modifier
                    .layout { measurable, constraints ->
                        val placeable = measurable.measure(constraints)
                        val chipW = placeable.width.toFloat()
                        val chipH = placeable.height.toFloat()
                        val maxChipX = (maxRightEdgePx - chipW).coerceAtLeast(minChipX)
                        val maxChipY = (maxBottomEdgePx - chipH).coerceAtLeast(minChipY)
                        val chipX = if (cx + horizontalOffsetPx + chipW > maxRightEdgePx) {
                            (cx - horizontalOffsetPx - chipW).coerceIn(minChipX, maxChipX)
                        } else {
                            (cx + horizontalOffsetPx).coerceIn(minChipX, maxChipX)
                        }
                        val chipY = if (cy - verticalOffsetPx < minChipY) {
                            (cy + horizontalOffsetPx).coerceIn(minChipY, maxChipY)
                        } else {
                            (cy - verticalOffsetPx).coerceIn(minChipY, maxChipY)
                        }
                        layout(placeable.width, placeable.height) {
                            placeable.place(chipX.roundToInt(), chipY.roundToInt())
                        }
                    }
                    .widthIn(max = maxChipWidthDp)
                    // Transient hover label: keep it out of the TalkBack tree
                    // while preserving the testTag for UI layout tests.
                    .clearAndSetSemantics {
                        testTag = "stylus_hover_label"
                    },
            ) {
                val contentCs = MaterialTheme.colorScheme
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Medium,
                    color = contentCs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = LocalLinkpointDensity.current.microSpacing),
                )
            }
        }
    }
}
