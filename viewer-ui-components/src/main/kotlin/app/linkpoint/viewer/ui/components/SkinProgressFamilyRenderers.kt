package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.CanonicalLayoutPacks
import app.linkpoint.viewer.theme.ChromeProfile
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.resolveHighContrastHairlineWidth
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin

internal fun resolveSegmentedBlocksLinearBorderColor(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    trackOutline: Color,
): Color = if (look.chromeProfile == ChromeProfile.TERMINAL_CRT) {
    look.wireframeInactiveBorderColor(colorScheme)
} else {
    trackOutline
}

internal fun resolveSegmentedBlocksCircularBorderColor(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    trackColor: Color,
    trackOutline: Color,
): Color {
    if (look.chromeProfile != ChromeProfile.TERMINAL_CRT) return trackOutline
    val opaqueTrack = trackColor.copy(alpha = 1f)
    val wireframeBorder = look.wireframeInactiveBorderColor(colorScheme).copy(alpha = 1f)
    val isLightTrack = ColorContrast.relativeLuminance(opaqueTrack) > 0.35
    return ColorContrast.blend(
        a = opaqueTrack,
        b = wireframeBorder,
        fraction = if (isLightTrack) 0.68f else 0.45f,
    )
}

/**
 * Skin-native segmented-blocks linear progress indicator for `BOTTOM_TERMINAL` and `PIP_BOY`.
 */
@Composable
internal fun SkinSegmentedBlocksLinearProgressIndicator(
    progress: (() -> Float)?,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
    trackColor: Color = LocalLinkpoint.current.trackFill,
    options: LinearTrackRenderOptions = LinearTrackRenderOptions.Default,
) {
    val look = LocalLinkpointLook.current
    val lp = LocalLinkpoint.current
    val cs = MaterialTheme.colorScheme
    val highContrast = LocalHighContrastEnabled.current || look.highContrast
    val reducedMotion = rememberEffectiveLinkpointMotion().isMotionCollapsed
    val clampedProgress = clampProgressValue(progress)
    val phase = rememberIndeterminateProgressPhase(
        active = clampedProgress == null && !reducedMotion,
        durationMillis = 1100,
        label = "segmented_blocks_linear_progress",
    )
    val borderColor = resolveSegmentedBlocksLinearBorderColor(
        look = look,
        colorScheme = cs,
        trackOutline = options.borderColor ?: lp.trackOutline,
    )
    val colors = resolveSkinProgressColors(
        colorScheme = cs,
        specularHighlight = lp.specularHighlight,
        color = color,
        trackColor = trackColor,
        borderColor = borderColor,
        highContrast = highContrast,
        glassEnabled = false,
    )
    val borderWidth = if (highContrast) look.controlBorderWidth.coerceAtLeast(1.5.dp) else look.controlBorderWidth
    val semanticsMod = if (options.exposeSemantics) {
        Modifier.semantics(mergeDescendants = true) {
            progressBarRangeInfo = progressRangeInfoFor(clampedProgress)
        }
    } else {
        Modifier
    }

    Box(
        modifier = modifier
            .then(semanticsMod)
            .linearProgressTrackSize(options = options, defaultMinHeight = 12.dp),
    ) {
        Canvas(
            modifier = Modifier
                .matchParentSize()
                .testTag(SEGMENTED_BLOCKS_LINEAR_PROGRESS_TAG),
        ) {
            if (size.width <= 0f || size.height <= 0f) return@Canvas
            val segments = 12
            val gapPx = 3.dp.toPx()
            val segW = ((size.width - gapPx * (segments - 1)) / segments).coerceAtLeast(2f)
            val strokePx = borderWidth.toPx().coerceAtMost(minOf(segW, size.height) / 2f)
            val isRtl = layoutDirection == LayoutDirection.Rtl
            val activeRange = resolveSegmentedProgressActiveRange(
                segmentCount = segments,
                clampedProgress = clampedProgress,
                indeterminatePhase = phase,
                reducedMotion = reducedMotion,
            )
            val fillBrush = options.fillBrush

            for (i in 0 until segments) {
                val bounds = resolveRetroLinearProgressBlockBounds(
                    insetPx = 0f,
                    innerWidth = size.width,
                    blockIndex = i,
                    blockWidthPx = segW,
                    gapPx = gapPx,
                    isRtl = isRtl,
                )
                if (bounds.widthPx <= 0f) continue
                val isFilled = activeRange.contains(i)
                if (isFilled && fillBrush != null) {
                    drawRect(
                        brush = fillBrush,
                        topLeft = Offset(bounds.leftPx, 0f),
                        size = Size(bounds.widthPx, size.height),
                    )
                } else {
                    drawRect(
                        color = if (isFilled) colors.activeFill else colors.trackFill,
                        topLeft = Offset(bounds.leftPx, 0f),
                        size = Size(bounds.widthPx, size.height),
                    )
                }
                if (strokePx > 0f) {
                    val strokeTopLeft = Offset(bounds.leftPx + strokePx / 2f, strokePx / 2f)
                    val strokeSize = Size(
                        (bounds.widthPx - strokePx).coerceAtLeast(0f),
                        (size.height - strokePx).coerceAtLeast(0f),
                    )
                    if (isFilled && fillBrush != null) {
                        drawRect(
                            brush = fillBrush,
                            topLeft = strokeTopLeft,
                            size = strokeSize,
                            style = Stroke(width = strokePx),
                        )
                    } else {
                        drawRect(
                            color = if (isFilled) colors.activeFill else colors.trackBorder,
                            topLeft = strokeTopLeft,
                            size = strokeSize,
                            style = Stroke(width = strokePx),
                        )
                    }
                }
            }
        }
        LinearTrackFillModifierOverlay(
            clampedProgress = clampedProgress,
            modifier = options.fillModifier,
        )
        LinearTrackCeilingMarkerOverlay(
            markerFraction = options.markerFraction,
            markerColor = options.markerColor,
            markerWidth = options.markerWidth,
        )
    }
}

/**
 * Skin-native segmented-blocks circular progress indicator for `BOTTOM_TERMINAL` and `PIP_BOY`.
 */
@Composable
internal fun SkinSegmentedBlocksCircularProgressIndicator(
    progress: (() -> Float)?,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
    trackColor: Color = LocalLinkpoint.current.trackFill,
    strokeWidth: Dp = 4.dp,
) {
    val look = LocalLinkpointLook.current
    val lp = LocalLinkpoint.current
    val cs = MaterialTheme.colorScheme
    val highContrast = LocalHighContrastEnabled.current || look.highContrast
    val reducedMotion = rememberEffectiveLinkpointMotion().isMotionCollapsed
    val clampedProgress = clampProgressValue(progress)
    val segmentCount = 12
    val phase = rememberIndeterminateProgressPhase(
        active = clampedProgress == null && !reducedMotion,
        durationMillis = 1080,
        label = "segmented_blocks_circular_progress",
    )
    val activeStep = floor(phase * segmentCount).toInt().mod(segmentCount)
    val borderColor = resolveSegmentedBlocksCircularBorderColor(
        look = look,
        colorScheme = cs,
        trackColor = trackColor,
        trackOutline = lp.trackOutline,
    )
    val colors = resolveSkinProgressColors(
        colorScheme = cs,
        specularHighlight = lp.specularHighlight,
        color = color,
        trackColor = trackColor,
        borderColor = borderColor,
        highContrast = highContrast,
        glassEnabled = false,
    )
    val strokeCap = resolveThemedCircularProgressStrokeCap(look)

    Box(
        modifier = modifier
            .semantics(mergeDescendants = true) {
                progressBarRangeInfo = progressRangeInfoFor(clampedProgress)
            }
            .defaultMinSize(minWidth = 40.dp, minHeight = 40.dp),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(
            modifier = Modifier
                .matchParentSize()
                .testTag(SEGMENTED_BLOCKS_CIRCULAR_PROGRESS_TAG),
        ) {
            val minDim = size.minDimension
            if (minDim <= 0f) return@Canvas
            val radius = minDim / 2f
            val strokePx = resolveCircularProgressStrokePx(
                strokeWidthPx = strokeWidth.toPx(),
                minDimensionPx = minDim,
                density = density,
            )
            val ringRadius = (radius - strokePx / 2f).coerceAtLeast(1f)
            val arcDiameter = ringRadius * 2f
            val arcTopLeft = Offset(center.x - ringRadius, center.y - ringRadius)
            val arcSize = Size(arcDiameter, arcDiameter)
            val stepDegrees = 360f / segmentCount
            val sweepDegrees = stepDegrees * 0.65f
            val filledCount = clampedProgress?.let { value ->
                if (value <= 0f) 0 else (segmentCount * value).roundToInt().coerceIn(1, segmentCount)
            }

            for (i in 0 until segmentCount) {
                val isActive = if (filledCount != null) {
                    i < filledCount
                } else if (reducedMotion) {
                    i < 4
                } else {
                    (i - activeStep).mod(segmentCount) < 3
                }
                drawArc(
                    color = if (isActive) colors.activeFill else colors.trackBorder,
                    startAngle = -90f + i * stepDegrees,
                    sweepAngle = sweepDegrees,
                    useCenter = false,
                    topLeft = arcTopLeft,
                    size = arcSize,
                    style = Stroke(width = strokePx, cap = strokeCap),
                )
            }
        }
    }
}

/**
 * Skin-native segmented-pills linear progress indicator for `LCARS_SPLIT_FRAME`.
 */
@Composable
internal fun SkinSegmentedPillsLinearProgressIndicator(
    progress: (() -> Float)?,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
    trackColor: Color = LocalLinkpoint.current.trackFill,
    options: LinearTrackRenderOptions = LinearTrackRenderOptions.Default,
) {
    val look = LocalLinkpointLook.current
    val lp = LocalLinkpoint.current
    val cs = MaterialTheme.colorScheme
    val highContrast = LocalHighContrastEnabled.current || look.highContrast
    val reducedMotion = rememberEffectiveLinkpointMotion().isMotionCollapsed
    val clampedProgress = clampProgressValue(progress)
    val phase = rememberIndeterminateProgressPhase(
        active = clampedProgress == null && !reducedMotion,
        durationMillis = 1050,
        label = "segmented_pills_linear_progress",
    )
    val colors = resolveSkinProgressColors(
        colorScheme = cs,
        specularHighlight = lp.specularHighlight,
        color = color,
        trackColor = trackColor,
        borderColor = options.borderColor ?: lp.trackOutline,
        highContrast = highContrast,
        glassEnabled = false,
    )
    val borderWidth = if (highContrast) {
        look.controlBorderWidth.coerceAtLeast(look.lcars.hudSurfaceBorderWidth)
    } else {
        look.controlBorderWidth
    }
    val semanticsMod = if (options.exposeSemantics) {
        Modifier.semantics(mergeDescendants = true) {
            progressBarRangeInfo = progressRangeInfoFor(clampedProgress)
        }
    } else {
        Modifier
    }

    Box(
        modifier = modifier
            .then(semanticsMod)
            .linearProgressTrackSize(options = options, defaultMinHeight = look.lcars.sliderSegmentHeight),
    ) {
        Canvas(
            modifier = Modifier
                .matchParentSize()
                .testTag(SEGMENTED_PILLS_LINEAR_PROGRESS_TAG),
        ) {
            if (size.width <= 0f || size.height <= 0f) return@Canvas
            val segments = 10
            val isRtl = layoutDirection == LayoutDirection.Rtl
            val geometry = resolveSegmentedPillTrackGeometry(
                trackWidthPx = size.width,
                trackHeightPx = size.height,
                segments = segments,
                nominalGapPx = look.lcars.sliderSegmentGap.toPx(),
                nominalHeightPx = look.lcars.sliderSegmentHeight.toPx(),
                fraction = clampedProgress ?: 0f,
                isRtl = isRtl,
            ) ?: return@Canvas
            val strokePx = borderWidth.toPx()
                .coerceAtMost(minOf(geometry.segmentWidthPx, geometry.segmentHeightPx) / 2f)
            val topPx = (size.height - geometry.segmentHeightPx) / 2f
            val activeRange = resolveSegmentedProgressActiveRange(
                segmentCount = geometry.segments,
                clampedProgress = clampedProgress,
                indeterminatePhase = phase,
                reducedMotion = reducedMotion,
            )
            val fillBrush = options.fillBrush

            for (i in 0 until geometry.segments) {
                val leftPx = geometry.leftPxFor(i)
                val isFilled = activeRange.contains(i)
                val pillPath = buildCapsulePath(
                    left = leftPx,
                    top = topPx,
                    width = geometry.segmentWidthPx,
                    height = geometry.segmentHeightPx,
                    cornerRadiusPx = geometry.segmentHeightPx / 2f,
                )
                if (isFilled && fillBrush != null) {
                    drawPath(
                        path = pillPath,
                        brush = fillBrush,
                    )
                } else {
                    drawPath(
                        path = pillPath,
                        color = if (isFilled) colors.activeFill else colors.trackFill,
                    )
                }
                if (!isFilled && strokePx > 0f) {
                    val insetPath = buildCapsulePath(
                        left = leftPx + strokePx / 2f,
                        top = topPx + strokePx / 2f,
                        width = (geometry.segmentWidthPx - strokePx).coerceAtLeast(0f),
                        height = (geometry.segmentHeightPx - strokePx).coerceAtLeast(0f),
                        cornerRadiusPx = (geometry.segmentHeightPx - strokePx).coerceAtLeast(0f) / 2f,
                    )
                    drawPath(
                        path = insetPath,
                        color = colors.trackBorder,
                        style = Stroke(width = strokePx),
                    )
                }
            }
        }
        LinearTrackFillModifierOverlay(
            clampedProgress = clampedProgress,
            modifier = options.fillModifier,
        )
        LinearTrackCeilingMarkerOverlay(
            markerFraction = options.markerFraction,
            markerColor = options.markerColor,
            markerWidth = options.markerWidth,
        )
    }
}

/**
 * Skin-native segmented-pills circular progress indicator for `LCARS_SPLIT_FRAME`.
 */
@Composable
internal fun SkinSegmentedPillsCircularProgressIndicator(
    progress: (() -> Float)?,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
    trackColor: Color = LocalLinkpoint.current.trackFill,
    strokeWidth: Dp = LocalLinkpointLook.current.lcars.progressCircularStrokeWidth,
) {
    val look = LocalLinkpointLook.current
    val lp = LocalLinkpoint.current
    val cs = MaterialTheme.colorScheme
    val highContrast = LocalHighContrastEnabled.current || look.highContrast
    val reducedMotion = rememberEffectiveLinkpointMotion().isMotionCollapsed
    val clampedProgress = clampProgressValue(progress)
    val segmentCount = 10
    val phase = rememberIndeterminateProgressPhase(
        active = clampedProgress == null && !reducedMotion,
        durationMillis = 1000,
        label = "segmented_pills_circular_progress",
    )
    val activeStep = floor(phase * segmentCount).toInt().mod(segmentCount)
    val colors = resolveSkinProgressColors(
        colorScheme = cs,
        specularHighlight = lp.specularHighlight,
        color = color,
        trackColor = trackColor,
        borderColor = lp.trackOutline,
        highContrast = highContrast,
        glassEnabled = false,
    )
    val borderWidth = if (highContrast) {
        look.controlBorderWidth.coerceAtLeast(look.lcars.hudSurfaceBorderWidth)
    } else {
        look.controlBorderWidth
    }
    val strokeCap = resolveThemedCircularProgressStrokeCap(look)

    Box(
        modifier = modifier
            .semantics(mergeDescendants = true) {
                progressBarRangeInfo = progressRangeInfoFor(clampedProgress)
            }
            .defaultMinSize(minWidth = 40.dp, minHeight = 40.dp),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(
            modifier = Modifier
                .matchParentSize()
                .testTag(SEGMENTED_PILLS_CIRCULAR_PROGRESS_TAG),
        ) {
            val minDim = size.minDimension
            if (minDim <= 0f) return@Canvas
            val radius = minDim / 2f
            val strokePx = resolveCircularProgressStrokePx(
                strokeWidthPx = strokeWidth.toPx(),
                minDimensionPx = minDim,
                density = density,
                standardMinStrokeDp = look.lcars.progressCircularMinStrokeWidth.value,
            )
            val ringRadius = (radius - strokePx / 2f).coerceAtLeast(1f)
            val arcDiameter = ringRadius * 2f
            val arcTopLeft = Offset(center.x - ringRadius, center.y - ringRadius)
            val arcSize = Size(arcDiameter, arcDiameter)
            val stepDegrees = 360f / segmentCount
            val sweepDegrees = stepDegrees * 0.56f
            val arcStyle = resolveSegmentedPillsCircularArcStyle(
                colors = colors,
                strokePx = strokePx,
                borderWidthPx = borderWidth.toPx(),
                ringRadius = ringRadius,
                strokeCap = strokeCap,
            )
            val filledCount = clampedProgress?.let { value ->
                if (value <= 0f) 0 else (segmentCount * value).roundToInt().coerceIn(1, segmentCount)
            }

            for (i in 0 until segmentCount) {
                val isActive = if (filledCount != null) {
                    i < filledCount
                } else if (reducedMotion) {
                    i < 4
                } else {
                    (i - activeStep).mod(segmentCount) < 3
                }
                val startAngle = -90f + i * stepDegrees
                if (isActive) {
                    drawArc(
                        color = arcStyle.activeArcFill,
                        startAngle = startAngle,
                        sweepAngle = sweepDegrees,
                        useCenter = false,
                        topLeft = arcTopLeft,
                        size = arcSize,
                        style = Stroke(width = strokePx, cap = strokeCap),
                    )
                } else {
                    if (arcStyle.outlineStrokePx > 0f) {
                        drawArc(
                            color = arcStyle.inactiveArcOutline,
                            startAngle = startAngle,
                            sweepAngle = sweepDegrees,
                            useCenter = false,
                            topLeft = arcTopLeft,
                            size = arcSize,
                            style = Stroke(width = strokePx, cap = strokeCap),
                        )
                    }
                    val innerStartAngle = startAngle + arcStyle.innerFillAngleInsetDegrees
                    val innerSweepAngle = (sweepDegrees - 2f * arcStyle.innerFillAngleInsetDegrees).coerceAtLeast(0f)
                    if (arcStyle.innerFillStrokePx > 0f && innerSweepAngle > 0f) {
                        drawArc(
                            color = arcStyle.inactiveArcFill,
                            startAngle = innerStartAngle,
                            sweepAngle = innerSweepAngle,
                            useCenter = false,
                            topLeft = arcTopLeft,
                            size = arcSize,
                            style = Stroke(width = arcStyle.innerFillStrokePx, cap = strokeCap),
                        )
                    }
                }
            }
        }
    }
}

/**
 * Skin-native chamfered HUD linear progress indicator for `CYBERPUNK`.
 */
@Composable
internal fun SkinChamferedHudLinearProgressIndicator(
    progress: (() -> Float)?,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
    trackColor: Color = LocalLinkpoint.current.trackFill,
    options: LinearTrackRenderOptions = LinearTrackRenderOptions.Default,
) {
    val look = LocalLinkpointLook.current
    val lp = LocalLinkpoint.current
    val cs = MaterialTheme.colorScheme
    val highContrast = LocalHighContrastEnabled.current || look.highContrast
    val reducedMotion = rememberEffectiveLinkpointMotion().isMotionCollapsed
    val clampedProgress = clampProgressValue(progress)
    val phase = rememberIndeterminateProgressPhase(
        active = clampedProgress == null && !reducedMotion,
        durationMillis = 1050,
        label = "chamfered_hud_linear_progress",
    )
    val colors = resolveSkinProgressColors(
        colorScheme = cs,
        specularHighlight = lp.specularHighlight,
        color = color,
        trackColor = trackColor,
        borderColor = options.borderColor ?: lp.trackOutline,
        highContrast = highContrast,
        glassEnabled = false,
    )
    val borderWidth = if (highContrast) look.controlBorderWidth.coerceAtLeast(1.5.dp) else look.controlBorderWidth
    val semanticsMod = if (options.exposeSemantics) {
        Modifier.semantics(mergeDescendants = true) {
            progressBarRangeInfo = progressRangeInfoFor(clampedProgress)
        }
    } else {
        Modifier
    }

    Box(
        modifier = modifier
            .then(semanticsMod)
            .linearProgressTrackSize(options = options, defaultMinHeight = 12.dp),
    ) {
        Canvas(
            modifier = Modifier
                .matchParentSize()
                .testTag(CHAMFERED_HUD_LINEAR_PROGRESS_TAG),
        ) {
            if (size.width <= 0f || size.height <= 0f) return@Canvas
            val segments = 10
            val gapPx = 3.dp.toPx()
            val segW = ((size.width - gapPx * (segments - 1)) / segments).coerceAtLeast(3f)
            val cut = 2.dp.toPx().coerceAtMost(minOf(segW, size.height) / 2f).coerceAtLeast(0f)
            val strokePx = borderWidth.toPx().coerceAtMost(minOf(segW, size.height) / 2f)
            val isRtl = layoutDirection == LayoutDirection.Rtl
            val activeRange = resolveSegmentedProgressActiveRange(
                segmentCount = segments,
                clampedProgress = clampedProgress,
                indeterminatePhase = phase,
                reducedMotion = reducedMotion,
            )
            val chamferPath = Path()
            val fillBrush = options.fillBrush

            for (i in 0 until segments) {
                val bounds = resolveRetroLinearProgressBlockBounds(
                    insetPx = 0f,
                    innerWidth = size.width,
                    blockIndex = i,
                    blockWidthPx = segW,
                    gapPx = gapPx,
                    isRtl = isRtl,
                )
                if (bounds.widthPx <= 0f) continue
                val left = bounds.leftPx
                val right = left + bounds.widthPx
                val top = 0f
                val bottom = size.height
                val segCut = cut.coerceAtMost(bounds.widthPx / 2f)
                chamferPath.rewind()
                chamferPath.moveTo(left + segCut, top)
                chamferPath.lineTo(right - segCut, top)
                chamferPath.lineTo(right, top + segCut)
                chamferPath.lineTo(right, bottom - segCut)
                chamferPath.lineTo(right - segCut, bottom)
                chamferPath.lineTo(left + segCut, bottom)
                chamferPath.lineTo(left, bottom - segCut)
                chamferPath.lineTo(left, top + segCut)
                chamferPath.close()

                val isFilled = activeRange.contains(i)
                if (isFilled && fillBrush != null) {
                    drawPath(
                        path = chamferPath,
                        brush = fillBrush,
                    )
                } else {
                    drawPath(
                        path = chamferPath,
                        color = if (isFilled) colors.activeFill else colors.trackFill,
                    )
                }
                if (strokePx > 0f) {
                    if (isFilled && fillBrush != null) {
                        drawPath(
                            path = chamferPath,
                            brush = fillBrush,
                            style = Stroke(width = strokePx),
                        )
                    } else {
                        drawPath(
                            path = chamferPath,
                            color = if (isFilled) colors.activeFill else colors.trackBorder,
                            style = Stroke(width = strokePx),
                        )
                    }
                }
            }
        }
        LinearTrackFillModifierOverlay(
            clampedProgress = clampedProgress,
            modifier = options.fillModifier,
        )
        LinearTrackCeilingMarkerOverlay(
            markerFraction = options.markerFraction,
            markerColor = options.markerColor,
            markerWidth = options.markerWidth,
        )
    }
}

/**
 * Skin-native chamfered HUD circular progress indicator for `CYBERPUNK`.
 */
@Composable
internal fun SkinChamferedHudCircularProgressIndicator(
    progress: (() -> Float)?,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
    trackColor: Color = LocalLinkpoint.current.trackFill,
    strokeWidth: Dp = 4.dp,
) {
    val look = LocalLinkpointLook.current
    val lp = LocalLinkpoint.current
    val cs = MaterialTheme.colorScheme
    val highContrast = LocalHighContrastEnabled.current || look.highContrast
    val reducedMotion = rememberEffectiveLinkpointMotion().isMotionCollapsed
    val clampedProgress = clampProgressValue(progress)
    val chaseRotation = rememberIndeterminateRotationDegrees(
        active = clampedProgress == null && !reducedMotion,
        durationMillis = 1050,
        label = "chamfered_hud_circular_progress",
    )
    val colors = resolveSkinProgressColors(
        colorScheme = cs,
        specularHighlight = lp.specularHighlight,
        color = color,
        trackColor = trackColor,
        borderColor = lp.trackOutline,
        highContrast = highContrast,
        glassEnabled = false,
    )
    val strokeCap = resolveThemedCircularProgressStrokeCap(look)
    val tickWidth = if (highContrast) 1.5.dp else 1.dp

    Box(
        modifier = modifier
            .semantics(mergeDescendants = true) {
                progressBarRangeInfo = progressRangeInfoFor(clampedProgress)
            }
            .defaultMinSize(minWidth = 40.dp, minHeight = 40.dp),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(
            modifier = Modifier
                .matchParentSize()
                .testTag(CHAMFERED_HUD_CIRCULAR_PROGRESS_TAG),
        ) {
            val minDim = size.minDimension
            if (minDim <= 0f) return@Canvas
            val radius = minDim / 2f
            val strokePx = resolveCircularProgressStrokePx(
                strokeWidthPx = strokeWidth.toPx(),
                minDimensionPx = minDim,
                density = density,
            )
            val ringRadius = (radius - strokePx / 2f).coerceAtLeast(1f)
            val arcDiameter = ringRadius * 2f
            val arcTopLeft = Offset(center.x - ringRadius, center.y - ringRadius)
            val arcSize = Size(arcDiameter, arcDiameter)

            drawCircle(
                color = colors.trackFill,
                radius = ringRadius,
                center = center,
                style = Stroke(width = strokePx),
            )
            val tickPx = tickWidth.toPx()
            val innerTickR = (ringRadius - strokePx * 0.7f).coerceAtLeast(1f)
            val outerTickR = (ringRadius + strokePx * 0.5f).coerceAtMost(radius)
            for (step in 0 until 8) {
                val rad = Math.toRadians(step * 45.0)
                val cosA = cos(rad).toFloat()
                val sinA = sin(rad).toFloat()
                drawLine(
                    color = colors.trackBorder,
                    start = Offset(center.x + innerTickR * cosA, center.y + innerTickR * sinA),
                    end = Offset(center.x + outerTickR * cosA, center.y + outerTickR * sinA),
                    strokeWidth = tickPx,
                    cap = StrokeCap.Butt,
                )
            }

            val arc = resolveCircularProgressArcGeometry(
                clampedProgress = clampedProgress,
                chaseRotationDegrees = chaseRotation,
                reducedMotion = reducedMotion,
            )
            if (arc.sweepAngle > 0f) {
                drawArc(
                    color = colors.activeFill,
                    startAngle = arc.startAngle,
                    sweepAngle = arc.sweepAngle,
                    useCenter = false,
                    topLeft = arcTopLeft,
                    size = arcSize,
                    style = Stroke(width = strokePx, cap = strokeCap),
                )
            }
        }
    }
}

private class CachedProgressStroke {
    private var lastWidthPx: Float = Float.NaN
    private var lastCap: StrokeCap = StrokeCap.Butt
    private var cached: Stroke = Stroke(width = 0f, cap = StrokeCap.Butt)

    fun getOrCreate(widthPx: Float, cap: StrokeCap): Stroke {
        if (lastWidthPx == widthPx && lastCap == cap) return cached
        val stroke = Stroke(width = widthPx, cap = cap)
        lastWidthPx = widthPx
        lastCap = cap
        cached = stroke
        return stroke
    }
}

/**
 * Skin-native 7-chevron linear progress indicator for `STARGATE_COMMAND`.
 */
@Composable
internal fun SkinStargateChevronsLinearProgressIndicator(
    progress: (() -> Float)?,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
    trackColor: Color = LocalLinkpoint.current.trackFill,
    options: LinearTrackRenderOptions = LinearTrackRenderOptions.Default,
) {
    val look = LocalLinkpointLook.current
    val lp = LocalLinkpoint.current
    val cs = MaterialTheme.colorScheme
    val highContrast = LocalHighContrastEnabled.current || look.highContrast
    val reducedMotion = rememberEffectiveLinkpointMotion().isMotionCollapsed
    val clampedProgress = clampProgressValue(progress)
    val phase = rememberIndeterminateProgressPhase(
        active = clampedProgress == null && !reducedMotion,
        durationMillis = 1050,
        label = "stargate_chevrons_linear_progress",
    )
    val colors = resolveSkinProgressColors(
        colorScheme = cs,
        specularHighlight = lp.specularHighlight,
        color = color,
        trackColor = trackColor,
        borderColor = options.borderColor ?: lp.trackOutline,
        highContrast = highContrast,
        glassEnabled = false,
    )
    val telemetry = CanonicalLayoutPacks.STARGATE_TELEMETRY
    val chevronCount = telemetry.chevronCount
    val borderWidth = if (highContrast) look.controlBorderWidth.coerceAtLeast(1.5.dp) else look.controlBorderWidth
    val chevronPath = remember { Path() }
    val segmentCache = remember { StargateChevronSegmentCache() }
    val strokeCache = remember { CachedProgressStroke() }
    val semanticsMod = if (options.exposeSemantics) {
        Modifier.semantics(mergeDescendants = true) {
            progressBarRangeInfo = progressRangeInfoFor(clampedProgress)
        }
    } else {
        Modifier
    }

    Box(
        modifier = modifier
            .then(semanticsMod)
            .linearProgressTrackSize(options = options, defaultMinHeight = 12.dp),
    ) {
        Canvas(
            modifier = Modifier
                .matchParentSize()
                .clipToBounds()
                .testTag(STARGATE_CHEVRONS_LINEAR_PROGRESS_TAG),
        ) {
            if (chevronCount <= 0 || size.width <= 0f || size.height <= 0f) return@Canvas
            val segments = segmentCache.getOrCompute(
                totalWidth = size.width,
                count = chevronCount,
                preferredGapPx = telemetry.chevronAccentPreferredGap.toPx(),
                isRtl = layoutDirection == LayoutDirection.Rtl,
            )
            if (segments.isEmpty()) return@Canvas
            val activeRange = resolveSegmentedProgressActiveRange(
                segmentCount = chevronCount,
                clampedProgress = clampedProgress,
                indeterminatePhase = phase,
                reducedMotion = reducedMotion,
                windowSize = 2,
            )
            val maxTipPx = telemetry.chevronAccentMaxTip.toPx()
            val rawBorderPx = borderWidth.toPx()
            val fillBrush = options.fillBrush

            for (segment in segments) {
                val left = segment.left
                val segWidth = segment.width
                if (segWidth <= 0f) continue
                val strokePx = rawBorderPx.coerceAtMost(minOf(segWidth, size.height) / 2f)
                val tip = maxTipPx.coerceAtMost(segWidth * telemetry.chevronAccentTipMaxWidthRatio)
                chevronPath.rewind()
                chevronPath.moveTo(left + tip, 0f)
                chevronPath.lineTo(left + segWidth - tip, 0f)
                chevronPath.lineTo(left + segWidth, size.height)
                chevronPath.lineTo(left, size.height)
                chevronPath.close()

                val isFilled = activeRange.contains(segment.logicalIndex)
                if (isFilled && fillBrush != null) {
                    drawPath(
                        path = chevronPath,
                        brush = fillBrush,
                    )
                } else {
                    drawPath(
                        path = chevronPath,
                        color = if (isFilled) colors.activeFill else colors.trackFill,
                    )
                }
                if (strokePx > 0f) {
                    val strokeStyle = strokeCache.getOrCreate(strokePx, StrokeCap.Butt)
                    if (isFilled && fillBrush != null) {
                        drawPath(
                            path = chevronPath,
                            brush = fillBrush,
                            style = strokeStyle,
                        )
                    } else {
                        drawPath(
                            path = chevronPath,
                            color = if (isFilled) colors.activeFill else colors.trackBorder,
                            style = strokeStyle,
                        )
                    }
                }
            }
        }
        LinearTrackFillModifierOverlay(
            clampedProgress = clampedProgress,
            modifier = options.fillModifier,
        )
        LinearTrackCeilingMarkerOverlay(
            markerFraction = options.markerFraction,
            markerColor = options.markerColor,
            markerWidth = options.markerWidth,
        )
    }
}

/**
 * Skin-native 7-chevron gate ring circular progress indicator for `STARGATE_COMMAND`.
 */
@Composable
internal fun SkinStargateChevronsCircularProgressIndicator(
    progress: (() -> Float)?,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
    trackColor: Color = LocalLinkpoint.current.trackFill,
    strokeWidth: Dp = 4.dp,
) {
    val look = LocalLinkpointLook.current
    val lp = LocalLinkpoint.current
    val cs = MaterialTheme.colorScheme
    val highContrast = LocalHighContrastEnabled.current || look.highContrast
    val reducedMotion = rememberEffectiveLinkpointMotion().isMotionCollapsed
    val clampedProgress = clampProgressValue(progress)
    val chaseRotation = rememberIndeterminateRotationDegrees(
        active = clampedProgress == null && !reducedMotion,
        durationMillis = 1050,
        label = "stargate_chevrons_circular_progress",
    )
    val colors = resolveSkinProgressColors(
        colorScheme = cs,
        specularHighlight = lp.specularHighlight,
        color = color,
        trackColor = trackColor,
        borderColor = lp.trackOutline,
        highContrast = highContrast,
        glassEnabled = false,
    )
    val strokeCap = resolveThemedCircularProgressStrokeCap(look)
    val tickWidth = if (highContrast) 1.5.dp else 1.dp
    val primaryTickWidth = if (highContrast) 2.dp else 1.5.dp
    val trackStrokeCache = remember { CachedProgressStroke() }
    val activeStrokeCache = remember { CachedProgressStroke() }

    Box(
        modifier = modifier
            .semantics(mergeDescendants = true) {
                progressBarRangeInfo = progressRangeInfoFor(clampedProgress)
            }
            .defaultMinSize(minWidth = 40.dp, minHeight = 40.dp),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(
            modifier = Modifier
                .matchParentSize()
                .testTag(STARGATE_CHEVRONS_CIRCULAR_PROGRESS_TAG),
        ) {
            val minDim = size.minDimension
            if (minDim <= 0f) return@Canvas
            val radius = minDim / 2f
            val strokePx = resolveCircularProgressStrokePx(
                strokeWidthPx = strokeWidth.toPx(),
                minDimensionPx = minDim,
                density = density,
            )
            val ringRadius = (radius - strokePx / 2f).coerceAtLeast(1f)
            val arcDiameter = ringRadius * 2f
            val arcTopLeft = Offset(center.x - ringRadius, center.y - ringRadius)
            val arcSize = Size(arcDiameter, arcDiameter)

            drawCircle(
                color = colors.trackFill,
                radius = ringRadius,
                center = center,
                style = trackStrokeCache.getOrCreate(strokePx, StrokeCap.Butt),
            )
            val tickPx = tickWidth.toPx()
            val primaryTickPx = primaryTickWidth.toPx()
            val innerTickR = (ringRadius - strokePx * 0.7f).coerceAtLeast(1f)
            val outerTickR = (ringRadius + strokePx * 0.5f).coerceAtMost(radius)
            val stepDeg = 360.0 / STARGATE_CHEVRON_COUNT
            for (step in 0 until STARGATE_CHEVRON_COUNT) {
                val rad = (-90.0 + step * stepDeg) * PI / 180.0
                val cosA = cos(rad).toFloat()
                val sinA = sin(rad).toFloat()
                drawLine(
                    color = colors.trackBorder,
                    start = Offset(center.x + innerTickR * cosA, center.y + innerTickR * sinA),
                    end = Offset(center.x + outerTickR * cosA, center.y + outerTickR * sinA),
                    strokeWidth = if (step == 0) primaryTickPx else tickPx,
                    cap = StrokeCap.Butt,
                )
            }

            val arc = resolveCircularProgressArcGeometry(
                clampedProgress = clampedProgress,
                chaseRotationDegrees = chaseRotation,
                reducedMotion = reducedMotion,
            )
            if (arc.sweepAngle > 0f) {
                drawArc(
                    color = colors.activeFill,
                    startAngle = arc.startAngle,
                    sweepAngle = arc.sweepAngle,
                    useCenter = false,
                    topLeft = arcTopLeft,
                    size = arcSize,
                    style = activeStrokeCache.getOrCreate(strokePx, strokeCap),
                )
            }
        }
    }
}

/**
 * Skin-native hairline rule linear progress indicator for `SWISS_GRID`, `LEFT_RAIL`, and
 * `BOTTOM_EDITORIAL`.
 */
@Composable
internal fun SkinHairlineRuleLinearProgressIndicator(
    progress: (() -> Float)?,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
    trackColor: Color = LocalLinkpoint.current.trackFill,
    options: LinearTrackRenderOptions = LinearTrackRenderOptions.Default,
) {
    val look = LocalLinkpointLook.current
    val lp = LocalLinkpoint.current
    val cs = MaterialTheme.colorScheme
    val highContrast = LocalHighContrastEnabled.current || look.highContrast
    val reducedMotion = rememberEffectiveLinkpointMotion().isMotionCollapsed
    val clampedProgress = clampProgressValue(progress)
    val phase = rememberIndeterminateProgressPhase(
        active = clampedProgress == null && !reducedMotion,
        durationMillis = 1200,
        label = "hairline_rule_linear_progress",
    )
    val resolvedBorder = options.borderColor?.takeIf { it != lp.trackOutline } ?: look.controlBorder
    val colors = resolveSkinProgressColors(
        colorScheme = cs,
        specularHighlight = lp.specularHighlight,
        color = color,
        trackColor = trackColor,
        borderColor = resolvedBorder,
        highContrast = highContrast,
        glassEnabled = false,
    )
    val tickStroke = resolveHighContrastHairlineWidth(
        highContrast = highContrast,
        baseWidth = look.controlBorderWidth,
    )
    val semanticsMod = if (options.exposeSemantics) {
        Modifier.semantics(mergeDescendants = true) {
            progressBarRangeInfo = progressRangeInfoFor(clampedProgress)
        }
    } else {
        Modifier
    }

    Box(
        modifier = modifier
            .then(semanticsMod)
            .linearProgressTrackSize(options = options, defaultMinHeight = 10.dp),
    ) {
        Canvas(
            modifier = Modifier
                .matchParentSize()
                .testTag(HAIRLINE_RULE_LINEAR_PROGRESS_TAG),
        ) {
            if (size.width <= 0f || size.height <= 0f) return@Canvas
            val centerY = size.height / 2f
            val ruleH = (if (highContrast) 3.dp else 2.dp).toPx().coerceAtMost(size.height)
            val tickPx = tickStroke.toPx().coerceAtLeast(1f)
            val isRtl = layoutDirection == LayoutDirection.Rtl

            drawRect(
                color = colors.trackBorder,
                topLeft = Offset(0f, centerY - ruleH / 2f),
                size = Size(size.width, ruleH),
            )
            val bounds = resolveSkeuomorphLinearProgressFillBounds(
                trackWidthPx = size.width,
                clampedProgress = clampedProgress,
                indeterminatePhase = phase,
                reducedMotion = reducedMotion,
                isRtl = isRtl,
            )
            if (bounds.widthPx > 0f) {
                val fillBrush = options.fillBrush
                if (fillBrush != null) {
                    drawRect(
                        brush = fillBrush,
                        topLeft = Offset(bounds.leftPx, centerY - ruleH / 2f),
                        size = Size(bounds.widthPx, ruleH),
                    )
                } else {
                    drawRect(
                        color = colors.activeFill,
                        topLeft = Offset(bounds.leftPx, centerY - ruleH / 2f),
                        size = Size(bounds.widthPx, ruleH),
                    )
                }
            }
            val tickH = size.height.coerceAtMost(8.dp.toPx())
            drawLine(
                color = colors.trackBorder,
                start = Offset(tickPx / 2f, centerY - tickH / 2f),
                end = Offset(tickPx / 2f, centerY + tickH / 2f),
                strokeWidth = tickPx,
                cap = StrokeCap.Butt,
            )
            drawLine(
                color = colors.trackBorder,
                start = Offset(size.width - tickPx / 2f, centerY - tickH / 2f),
                end = Offset(size.width - tickPx / 2f, centerY + tickH / 2f),
                strokeWidth = tickPx,
                cap = StrokeCap.Butt,
            )
        }
        LinearTrackFillModifierOverlay(
            clampedProgress = clampedProgress,
            modifier = options.fillModifier,
        )
        LinearTrackCeilingMarkerOverlay(
            markerFraction = options.markerFraction,
            markerColor = options.markerColor,
            markerWidth = options.markerWidth,
        )
    }
}

/**
 * Skin-native hairline rule circular progress indicator for `SWISS_GRID`, `LEFT_RAIL`, and
 * `BOTTOM_EDITORIAL`.
 */
@Composable
internal fun SkinHairlineRuleCircularProgressIndicator(
    progress: (() -> Float)?,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
    trackColor: Color = LocalLinkpoint.current.trackFill,
    strokeWidth: Dp = 4.dp,
) {
    val look = LocalLinkpointLook.current
    val lp = LocalLinkpoint.current
    val cs = MaterialTheme.colorScheme
    val highContrast = LocalHighContrastEnabled.current || look.highContrast
    val reducedMotion = rememberEffectiveLinkpointMotion().isMotionCollapsed
    val clampedProgress = clampProgressValue(progress)
    val chaseRotation = rememberIndeterminateRotationDegrees(
        active = clampedProgress == null && !reducedMotion,
        durationMillis = 1200,
        label = "hairline_rule_circular_progress",
    )
    val colors = resolveSkinProgressColors(
        colorScheme = cs,
        specularHighlight = lp.specularHighlight,
        color = color,
        trackColor = trackColor,
        borderColor = look.controlBorder,
        highContrast = highContrast,
        glassEnabled = false,
    )
    val strokeCap = resolveThemedCircularProgressStrokeCap(look)
    val ruleStroke = resolveHighContrastHairlineWidth(
        highContrast = highContrast,
        baseWidth = look.controlBorderWidth,
    )

    Box(
        modifier = modifier
            .semantics(mergeDescendants = true) {
                progressBarRangeInfo = progressRangeInfoFor(clampedProgress)
            }
            .defaultMinSize(minWidth = 40.dp, minHeight = 40.dp),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(
            modifier = Modifier
                .matchParentSize()
                .testTag(HAIRLINE_RULE_CIRCULAR_PROGRESS_TAG),
        ) {
            val minDim = size.minDimension
            if (minDim <= 0f) return@Canvas
            val radius = minDim / 2f
            val activeStrokePx = resolveCircularProgressStrokePx(
                strokeWidthPx = strokeWidth.toPx(),
                minDimensionPx = minDim,
                density = density,
                maxRadiusFraction = 0.35f,
            )
            val trackStrokePx = ruleStroke.toPx().coerceAtLeast(1f)
            val ringRadius = (radius - activeStrokePx / 2f).coerceAtLeast(1f)
            val arcDiameter = ringRadius * 2f
            val arcTopLeft = Offset(center.x - ringRadius, center.y - ringRadius)
            val arcSize = Size(arcDiameter, arcDiameter)

            drawCircle(
                color = colors.trackBorder,
                radius = ringRadius,
                center = center,
                style = Stroke(width = trackStrokePx),
            )
            val innerTickR = (ringRadius - activeStrokePx * 0.8f).coerceAtLeast(1f)
            val outerTickR = (ringRadius + activeStrokePx * 0.5f).coerceAtMost(radius)
            for (deg in listOf(0.0, 90.0, 180.0, 270.0)) {
                val rad = Math.toRadians(deg)
                val cosA = cos(rad).toFloat()
                val sinA = sin(rad).toFloat()
                drawLine(
                    color = colors.trackBorder,
                    start = Offset(center.x + innerTickR * cosA, center.y + innerTickR * sinA),
                    end = Offset(center.x + outerTickR * cosA, center.y + outerTickR * sinA),
                    strokeWidth = trackStrokePx,
                    cap = StrokeCap.Butt,
                )
            }

            val arc = resolveCircularProgressArcGeometry(
                clampedProgress = clampedProgress,
                chaseRotationDegrees = chaseRotation,
                reducedMotion = reducedMotion,
            )
            if (arc.sweepAngle > 0f) {
                drawArc(
                    color = colors.activeFill,
                    startAngle = arc.startAngle,
                    sweepAngle = arc.sweepAngle,
                    useCenter = false,
                    topLeft = arcTopLeft,
                    size = arcSize,
                    style = Stroke(width = activeStrokePx, cap = strokeCap),
                )
            }
        }
    }
}

/**
 * Skin-native sharp block linear progress indicator for `BRUTALIST` and `TOP_PIVOT`.
 */
@Composable
internal fun SkinSharpBlockLinearProgressIndicator(
    progress: (() -> Float)?,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
    trackColor: Color = LocalLinkpoint.current.trackFill,
    options: LinearTrackRenderOptions = LinearTrackRenderOptions.Default,
) {
    val look = LocalLinkpointLook.current
    val lp = LocalLinkpoint.current
    val cs = MaterialTheme.colorScheme
    val highContrast = LocalHighContrastEnabled.current || look.highContrast
    val reducedMotion = rememberEffectiveLinkpointMotion().isMotionCollapsed
    val clampedProgress = clampProgressValue(progress)
    val borderWidth = if (highContrast) look.controlBorderWidth.coerceAtLeast(2.dp) else look.controlBorderWidth
    val semanticsMod = if (options.exposeSemantics) {
        Modifier.semantics(mergeDescendants = true) {
            progressBarRangeInfo = progressRangeInfoFor(clampedProgress)
        }
    } else {
        Modifier
    }

    if (options.height != null) {
        val resolvedBorderColor = options.borderColor ?: look.controlBorder
        Box(
            modifier = modifier
                .then(semanticsMod)
                .linearProgressTrackSize(options = options, defaultMinHeight = 10.dp)
                .clip(RectangleShape)
                .background(trackColor)
                .themedBorder(color = resolvedBorderColor, width = borderWidth, shape = RectangleShape),
        ) {
            if (clampedProgress != null && clampedProgress > 0f) {
                val fillBackgroundModifier = if (options.fillBrush != null) {
                    Modifier.background(options.fillBrush)
                } else {
                    Modifier.background(color)
                }
                val hasCustomFillModifier = options.fillModifier !== Modifier
                Box(
                    modifier = options.fillModifier
                        .fillMaxHeight()
                        .fillMaxWidth(fraction = clampedProgress)
                        .then(fillBackgroundModifier)
                        .then(if (!hasCustomFillModifier) Modifier.testTag(SHARP_BLOCK_LINEAR_PROGRESS_TAG) else Modifier),
                )
                if (hasCustomFillModifier) {
                    Box(modifier = Modifier.matchParentSize().testTag(SHARP_BLOCK_LINEAR_PROGRESS_TAG))
                }
            }
            LinearTrackCeilingMarkerOverlay(
                markerFraction = options.markerFraction,
                markerColor = options.markerColor,
                markerWidth = options.markerWidth,
            )
        }
        return
    }

    val phase = rememberIndeterminateProgressPhase(
        active = clampedProgress == null && !reducedMotion,
        durationMillis = 1150,
        label = "sharp_block_linear_progress",
    )
    val colors = resolveSkinProgressColors(
        colorScheme = cs,
        specularHighlight = lp.specularHighlight,
        color = color,
        trackColor = trackColor,
        borderColor = options.borderColor ?: look.controlBorder,
        highContrast = highContrast,
        glassEnabled = false,
    )

    Box(
        modifier = modifier
            .then(semanticsMod)
            .defaultMinSize(minWidth = 240.dp, minHeight = 10.dp)
            .clip(RectangleShape),
    ) {
        Canvas(
            modifier = Modifier
                .matchParentSize()
                .testTag(SHARP_BLOCK_LINEAR_PROGRESS_TAG),
        ) {
            if (size.width <= 0f || size.height <= 0f) return@Canvas
            val strokePx = borderWidth.toPx().coerceAtMost(minOf(size.width, size.height) / 2f)
            val isRtl = layoutDirection == LayoutDirection.Rtl

            drawRect(
                color = colors.trackFill,
                topLeft = Offset.Zero,
                size = size,
            )
            val bounds = resolveSkeuomorphLinearProgressFillBounds(
                trackWidthPx = size.width,
                clampedProgress = clampedProgress,
                indeterminatePhase = phase,
                reducedMotion = reducedMotion,
                isRtl = isRtl,
            )
            if (bounds.widthPx > 0f) {
                drawRect(
                    color = colors.activeFill,
                    topLeft = Offset(bounds.leftPx, 0f),
                    size = Size(bounds.widthPx, size.height),
                )
            }
            if (strokePx > 0f) {
                drawRect(
                    color = colors.trackBorder,
                    topLeft = Offset(strokePx / 2f, strokePx / 2f),
                    size = Size(
                        (size.width - strokePx).coerceAtLeast(0f),
                        (size.height - strokePx).coerceAtLeast(0f),
                    ),
                    style = Stroke(width = strokePx),
                )
            }
        }
    }
}

/**
 * Skin-native sharp block circular progress indicator for `BRUTALIST` and `TOP_PIVOT`.
 */
@Composable
internal fun SkinSharpBlockCircularProgressIndicator(
    progress: (() -> Float)?,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
    trackColor: Color = LocalLinkpoint.current.trackFill,
    strokeWidth: Dp = 4.dp,
) {
    val look = LocalLinkpointLook.current
    val lp = LocalLinkpoint.current
    val cs = MaterialTheme.colorScheme
    val highContrast = LocalHighContrastEnabled.current || look.highContrast
    val reducedMotion = rememberEffectiveLinkpointMotion().isMotionCollapsed
    val clampedProgress = clampProgressValue(progress)
    val chaseRotation = rememberIndeterminateRotationDegrees(
        active = clampedProgress == null && !reducedMotion,
        durationMillis = 1150,
        label = "sharp_block_circular_progress",
    )
    val colors = resolveSkinProgressColors(
        colorScheme = cs,
        specularHighlight = lp.specularHighlight,
        color = color,
        trackColor = trackColor,
        borderColor = look.controlBorder,
        highContrast = highContrast,
        glassEnabled = false,
    )
    val strokeCap = resolveThemedCircularProgressStrokeCap(look)
    val borderWidth = if (highContrast) look.controlBorderWidth.coerceAtLeast(1.5.dp) else look.controlBorderWidth

    Box(
        modifier = modifier
            .semantics(mergeDescendants = true) {
                progressBarRangeInfo = progressRangeInfoFor(clampedProgress)
            }
            .defaultMinSize(minWidth = 40.dp, minHeight = 40.dp),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(
            modifier = Modifier
                .matchParentSize()
                .testTag(SHARP_BLOCK_CIRCULAR_PROGRESS_TAG),
        ) {
            val minDim = size.minDimension
            if (minDim <= 0f) return@Canvas
            val radius = minDim / 2f
            val borderPx = borderWidth.toPx().coerceAtLeast(1f)
            val strokePx = resolveCircularProgressStrokePx(
                strokeWidthPx = strokeWidth.toPx(),
                minDimensionPx = minDim,
                density = density,
            )
            val ringRadius = (radius - borderPx - strokePx / 2f).coerceAtLeast(1f)
            val arcDiameter = ringRadius * 2f
            val arcTopLeft = Offset(center.x - ringRadius, center.y - ringRadius)
            val arcSize = Size(arcDiameter, arcDiameter)

            drawCircle(
                color = colors.trackFill,
                radius = ringRadius,
                center = center,
                style = Stroke(width = strokePx),
            )
            drawCircle(
                color = colors.trackBorder,
                radius = ringRadius + strokePx / 2f,
                center = center,
                style = Stroke(width = borderPx),
            )
            val arc = resolveCircularProgressArcGeometry(
                clampedProgress = clampedProgress,
                chaseRotationDegrees = chaseRotation,
                reducedMotion = reducedMotion,
            )
            if (arc.sweepAngle > 0f) {
                drawArc(
                    color = colors.activeFill,
                    startAngle = arc.startAngle,
                    sweepAngle = arc.sweepAngle,
                    useCenter = false,
                    topLeft = arcTopLeft,
                    size = arcSize,
                    style = Stroke(width = strokePx, cap = strokeCap),
                )
            }
        }
    }
}

/**
 * Skin-native glass specular linear progress indicator for `FRUTIGER_AERO`, frosted
 * `LIQUID_GLASS`, `ORBITAL_HUD`, and `PSP_XMB`.
 */
@Composable
internal fun SkinGlassSpecularLinearProgressIndicator(
    progress: (() -> Float)?,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
    trackColor: Color = LocalLinkpoint.current.trackFill,
    options: LinearTrackRenderOptions = LinearTrackRenderOptions.Default,
) {
    val look = LocalLinkpointLook.current
    val lp = LocalLinkpoint.current
    val cs = MaterialTheme.colorScheme
    val highContrast = LocalHighContrastEnabled.current || look.highContrast
    val glassEnabled = LocalGlassEffectsEnabled.current && !highContrast
    val reducedMotion = rememberEffectiveLinkpointMotion().isMotionCollapsed
    val clampedProgress = clampProgressValue(progress)
    val phase = rememberIndeterminateProgressPhase(
        active = clampedProgress == null && !reducedMotion,
        durationMillis = 1200,
        label = "glass_specular_linear_progress",
    )
    val colors = resolveSkinProgressColors(
        colorScheme = cs,
        specularHighlight = lp.specularHighlight,
        color = color,
        trackColor = trackColor,
        borderColor = options.borderColor ?: lp.trackOutline,
        highContrast = highContrast,
        glassEnabled = glassEnabled,
    )
    val borderWidth = if (highContrast) look.controlBorderWidth.coerceAtLeast(1.5.dp) else 1.dp
    val semanticsMod = if (options.exposeSemantics) {
        Modifier.semantics(mergeDescendants = true) {
            progressBarRangeInfo = progressRangeInfoFor(clampedProgress)
        }
    } else {
        Modifier
    }

    Box(
        modifier = modifier
            .then(semanticsMod)
            .linearProgressTrackSize(options = options, defaultMinHeight = 10.dp),
    ) {
        Canvas(
            modifier = Modifier
                .matchParentSize()
                .testTag(GLASS_SPECULAR_LINEAR_PROGRESS_TAG),
        ) {
            if (size.width <= 0f || size.height <= 0f) return@Canvas
            val borderPx = borderWidth.toPx().coerceAtMost(minOf(size.width, size.height) / 2f)
            val halfBorder = borderPx / 2f
            val trackPath = buildCapsulePath(
                left = halfBorder,
                top = halfBorder,
                width = (size.width - borderPx).coerceAtLeast(0f),
                height = (size.height - borderPx).coerceAtLeast(0f),
                cornerRadiusPx = size.height / 2f,
            )
            drawPath(path = trackPath, color = colors.trackFill)

            val isRtl = layoutDirection == LayoutDirection.Rtl
            val bounds = resolveSkeuomorphLinearProgressFillBounds(
                trackWidthPx = size.width,
                clampedProgress = clampedProgress,
                indeterminatePhase = phase,
                reducedMotion = reducedMotion,
                isRtl = isRtl,
            )
            if (bounds.widthPx > 0f) {
                clipPath(trackPath) {
                    val fillBrush = options.fillBrush
                    if (fillBrush != null) {
                        drawRect(
                            brush = fillBrush,
                            topLeft = Offset(bounds.leftPx, 0f),
                            size = Size(bounds.widthPx, size.height),
                        )
                    } else {
                        drawRect(
                            color = colors.activeFill,
                            topLeft = Offset(bounds.leftPx, 0f),
                            size = Size(bounds.widthPx, size.height),
                        )
                    }
                    if (glassEnabled && colors.specularHighlight.alpha > 0f) {
                        val sheenH = (size.height * 0.48f).coerceAtLeast(1f)
                        drawRect(
                            brush = Brush.verticalGradient(
                                colors = listOf(colors.specularHighlight, Color.Transparent),
                                startY = 0f,
                                endY = sheenH,
                            ),
                            topLeft = Offset(bounds.leftPx, 0f),
                            size = Size(bounds.widthPx, sheenH),
                        )
                    }
                }
            }
            drawPath(
                path = trackPath,
                color = colors.trackBorder,
                style = Stroke(width = borderPx),
            )
        }
        LinearTrackFillModifierOverlay(
            clampedProgress = clampedProgress,
            modifier = options.fillModifier,
        )
        LinearTrackCeilingMarkerOverlay(
            markerFraction = options.markerFraction,
            markerColor = options.markerColor,
            markerWidth = options.markerWidth,
        )
    }
}

/**
 * Skin-native glass specular circular progress indicator for `FRUTIGER_AERO`, frosted
 * `LIQUID_GLASS`, `ORBITAL_HUD`, and `PSP_XMB`.
 */
@Composable
internal fun SkinGlassSpecularCircularProgressIndicator(
    progress: (() -> Float)?,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
    trackColor: Color = LocalLinkpoint.current.trackFill,
    strokeWidth: Dp = 4.dp,
) {
    val look = LocalLinkpointLook.current
    val lp = LocalLinkpoint.current
    val cs = MaterialTheme.colorScheme
    val highContrast = LocalHighContrastEnabled.current || look.highContrast
    val glassEnabled = LocalGlassEffectsEnabled.current && !highContrast
    val reducedMotion = rememberEffectiveLinkpointMotion().isMotionCollapsed
    val clampedProgress = clampProgressValue(progress)
    val chaseRotation = rememberIndeterminateRotationDegrees(
        active = clampedProgress == null && !reducedMotion,
        durationMillis = 1150,
        label = "glass_specular_circular_progress",
    )
    val colors = resolveSkinProgressColors(
        colorScheme = cs,
        specularHighlight = lp.specularHighlight,
        color = color,
        trackColor = trackColor,
        borderColor = lp.trackOutline,
        highContrast = highContrast,
        glassEnabled = glassEnabled,
    )
    val strokeCap = resolveThemedCircularProgressStrokeCap(look)
    val borderWidth = if (highContrast) look.controlBorderWidth.coerceAtLeast(1.5.dp) else 1.dp

    Box(
        modifier = modifier
            .semantics(mergeDescendants = true) {
                progressBarRangeInfo = progressRangeInfoFor(clampedProgress)
            }
            .defaultMinSize(minWidth = 40.dp, minHeight = 40.dp),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(
            modifier = Modifier
                .matchParentSize()
                .testTag(GLASS_SPECULAR_CIRCULAR_PROGRESS_TAG),
        ) {
            val minDim = size.minDimension
            if (minDim <= 0f) return@Canvas
            val radius = minDim / 2f
            val borderPx = borderWidth.toPx().coerceAtLeast(1f)
            val strokePx = resolveCircularProgressStrokePx(
                strokeWidthPx = strokeWidth.toPx(),
                minDimensionPx = minDim,
                density = density,
            )
            val ringRadius = (radius - borderPx - strokePx / 2f).coerceAtLeast(1f)
            val arcDiameter = ringRadius * 2f
            val arcTopLeft = Offset(center.x - ringRadius, center.y - ringRadius)
            val arcSize = Size(arcDiameter, arcDiameter)

            drawCircle(
                color = colors.trackFill,
                radius = ringRadius,
                center = center,
                style = Stroke(width = strokePx),
            )
            drawCircle(
                color = colors.trackBorder,
                radius = ringRadius + strokePx / 2f,
                center = center,
                style = Stroke(width = borderPx),
            )
            val arc = resolveCircularProgressArcGeometry(
                clampedProgress = clampedProgress,
                chaseRotationDegrees = chaseRotation,
                reducedMotion = reducedMotion,
            )
            if (arc.sweepAngle > 0f) {
                drawArc(
                    color = colors.activeFill,
                    startAngle = arc.startAngle,
                    sweepAngle = arc.sweepAngle,
                    useCenter = false,
                    topLeft = arcTopLeft,
                    size = arcSize,
                    style = Stroke(width = strokePx, cap = strokeCap),
                )
                if (glassEnabled && colors.specularHighlight.alpha > 0f) {
                    val sheenStroke = (strokePx * 0.34f).coerceAtLeast(1f)
                    drawArc(
                        brush = Brush.verticalGradient(
                            colors = listOf(colors.specularHighlight, Color.Transparent),
                            startY = arcTopLeft.y,
                            endY = arcTopLeft.y + arcDiameter * 0.65f,
                        ),
                        startAngle = arc.startAngle,
                        sweepAngle = arc.sweepAngle,
                        useCenter = false,
                        topLeft = arcTopLeft,
                        size = arcSize,
                        style = Stroke(width = sheenStroke, cap = strokeCap),
                    )
                }
            }
        }
    }
}

/**
 * Skin-native soft rounded linear progress indicator for `M3_EXPRESSIVE`, `BOTTOM_DOCK`,
 * `COMPACT_DOCK`, and non-frosted `LIQUID_GLASS`.
 */
@Composable
internal fun SkinSoftRoundedLinearProgressIndicator(
    progress: (() -> Float)?,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
    trackColor: Color = LocalLinkpoint.current.trackFill,
    options: LinearTrackRenderOptions = LinearTrackRenderOptions.Default,
) {
    val look = LocalLinkpointLook.current
    val lp = LocalLinkpoint.current
    val cs = MaterialTheme.colorScheme
    val highContrast = LocalHighContrastEnabled.current || look.highContrast
    val reducedMotion = rememberEffectiveLinkpointMotion().isMotionCollapsed
    val clampedProgress = clampProgressValue(progress)
    val linearStyle = resolveThemedLinearProgressStyle(look)
    val isSharpCap = linearStyle.strokeCap == StrokeCap.Butt
    val semanticsMod = if (options.exposeSemantics) {
        Modifier.semantics(mergeDescendants = true) {
            progressBarRangeInfo = progressRangeInfoFor(clampedProgress)
        }
    } else {
        Modifier
    }

    if (options.height != null) {
        val resolvedShape = if (isSharpCap) RectangleShape else (options.shape ?: look.progressTrackShape)
        val borderWidth = if (highContrast) look.controlBorderWidth.coerceAtLeast(2.dp) else look.controlBorderWidth
        val resolvedBorderColor = options.borderColor ?: lp.trackOutline
        Box(
            modifier = modifier
                .then(semanticsMod)
                .linearProgressTrackSize(options = options, defaultMinHeight = 8.dp)
                .clip(resolvedShape)
                .background(trackColor)
                .themedBorder(color = resolvedBorderColor, width = borderWidth, shape = resolvedShape),
        ) {
            if (clampedProgress != null && clampedProgress > 0f) {
                val fillBackgroundModifier = if (options.fillBrush != null) {
                    Modifier.background(options.fillBrush)
                } else {
                    Modifier.background(color)
                }
                Box(
                    modifier = options.fillModifier
                        .fillMaxHeight()
                        .fillMaxWidth(fraction = clampedProgress)
                        .clip(resolvedShape)
                        .then(fillBackgroundModifier),
                )
            }
            Box(modifier = Modifier.matchParentSize().testTag(SOFT_ROUNDED_LINEAR_PROGRESS_TAG))
            LinearTrackCeilingMarkerOverlay(
                markerFraction = options.markerFraction,
                markerColor = options.markerColor,
                markerWidth = options.markerWidth,
            )
        }
        return
    }

    val phase = rememberIndeterminateProgressPhase(
        active = clampedProgress == null && !reducedMotion,
        durationMillis = 1200,
        label = "soft_rounded_linear_progress",
    )
    val colors = resolveSkinProgressColors(
        colorScheme = cs,
        specularHighlight = lp.specularHighlight,
        color = color,
        trackColor = trackColor,
        borderColor = options.borderColor ?: lp.trackOutline,
        highContrast = highContrast,
        glassEnabled = false,
    )

    Box(
        modifier = modifier
            .then(semanticsMod)
            .defaultMinSize(minWidth = 240.dp, minHeight = 8.dp),
    ) {
        Canvas(
            modifier = Modifier
                .matchParentSize()
                .testTag(SOFT_ROUNDED_LINEAR_PROGRESS_TAG),
        ) {
            if (size.width <= 0f || size.height <= 0f) return@Canvas
            val cornerPx = if (isSharpCap) 0f else size.height / 2f
            val trackPath = buildCapsulePath(
                left = 0f,
                top = 0f,
                width = size.width,
                height = size.height,
                cornerRadiusPx = cornerPx,
            )
            drawPath(path = trackPath, color = colors.trackFill)

            val isRtl = layoutDirection == LayoutDirection.Rtl
            val bounds = resolveSkeuomorphLinearProgressFillBounds(
                trackWidthPx = size.width,
                clampedProgress = clampedProgress,
                indeterminatePhase = phase,
                reducedMotion = reducedMotion,
                isRtl = isRtl,
            )
            if (bounds.widthPx > 0f) {
                clipPath(trackPath) {
                    val fillPath = buildCapsulePath(
                        left = bounds.leftPx,
                        top = 0f,
                        width = bounds.widthPx,
                        height = size.height,
                        cornerRadiusPx = cornerPx,
                    )
                    drawPath(path = fillPath, color = colors.activeFill)
                }
            }
            if (highContrast) {
                val borderPx = look.controlBorderWidth.coerceAtLeast(1.5.dp).toPx()
                val borderPath = buildCapsulePath(
                    left = borderPx / 2f,
                    top = borderPx / 2f,
                    width = (size.width - borderPx).coerceAtLeast(0f),
                    height = (size.height - borderPx).coerceAtLeast(0f),
                    cornerRadiusPx = cornerPx,
                )
                drawPath(
                    path = borderPath,
                    color = colors.trackBorder,
                    style = Stroke(width = borderPx),
                )
            }
        }
    }
}

internal fun resolveSoftRoundedCircularProgressRingRadius(
    radiusPx: Float,
    strokePx: Float,
    borderPx: Float,
): Float = (radiusPx - borderPx - strokePx / 2f).coerceAtLeast(1f)

/**
 * Skin-native soft rounded circular progress indicator for `M3_EXPRESSIVE`, `BOTTOM_DOCK`,
 * `COMPACT_DOCK`, and non-frosted `LIQUID_GLASS`.
 */
@Composable
internal fun SkinSoftRoundedCircularProgressIndicator(
    progress: (() -> Float)?,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
    trackColor: Color = LocalLinkpoint.current.trackFill,
    strokeWidth: Dp = 4.dp,
) {
    val look = LocalLinkpointLook.current
    val lp = LocalLinkpoint.current
    val cs = MaterialTheme.colorScheme
    val highContrast = LocalHighContrastEnabled.current || look.highContrast
    val reducedMotion = rememberEffectiveLinkpointMotion().isMotionCollapsed
    val clampedProgress = clampProgressValue(progress)
    val chaseRotation = rememberIndeterminateRotationDegrees(
        active = clampedProgress == null && !reducedMotion,
        durationMillis = 1200,
        label = "soft_rounded_circular_progress",
    )
    val colors = resolveSkinProgressColors(
        colorScheme = cs,
        specularHighlight = lp.specularHighlight,
        color = color,
        trackColor = trackColor,
        borderColor = lp.trackOutline,
        highContrast = highContrast,
        glassEnabled = false,
    )
    val strokeCap = resolveThemedCircularProgressStrokeCap(look)

    Box(
        modifier = modifier
            .semantics(mergeDescendants = true) {
                progressBarRangeInfo = progressRangeInfoFor(clampedProgress)
            }
            .defaultMinSize(minWidth = 40.dp, minHeight = 40.dp),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(
            modifier = Modifier
                .matchParentSize()
                .testTag(SOFT_ROUNDED_CIRCULAR_PROGRESS_TAG),
        ) {
            val minDim = size.minDimension
            if (minDim <= 0f) return@Canvas
            val radius = minDim / 2f
            val borderPx = if (highContrast) {
                look.controlBorderWidth.coerceAtLeast(1.5.dp).toPx().coerceAtLeast(1f)
            } else {
                0f
            }
            val strokePx = resolveCircularProgressStrokePx(
                strokeWidthPx = strokeWidth.toPx(),
                minDimensionPx = minDim,
                density = density,
            )
            val ringRadius = resolveSoftRoundedCircularProgressRingRadius(
                radiusPx = radius,
                strokePx = strokePx,
                borderPx = borderPx,
            )
            val arcDiameter = ringRadius * 2f
            val arcTopLeft = Offset(center.x - ringRadius, center.y - ringRadius)
            val arcSize = Size(arcDiameter, arcDiameter)

            drawCircle(
                color = colors.trackFill,
                radius = ringRadius,
                center = center,
                style = Stroke(width = strokePx),
            )
            if (highContrast) {
                drawCircle(
                    color = colors.trackBorder,
                    radius = ringRadius + strokePx / 2f,
                    center = center,
                    style = Stroke(width = borderPx),
                )
            }
            val arc = resolveCircularProgressArcGeometry(
                clampedProgress = clampedProgress,
                chaseRotationDegrees = chaseRotation,
                reducedMotion = reducedMotion,
            )
            if (arc.sweepAngle > 0f) {
                drawArc(
                    color = colors.activeFill,
                    startAngle = arc.startAngle,
                    sweepAngle = arc.sweepAngle,
                    useCenter = false,
                    topLeft = arcTopLeft,
                    size = arcSize,
                    style = Stroke(width = strokePx, cap = strokeCap),
                )
            }
        }
    }
}
