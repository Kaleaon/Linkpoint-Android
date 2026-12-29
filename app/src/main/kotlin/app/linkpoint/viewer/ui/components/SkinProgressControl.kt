package app.linkpoint.viewer.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.ResolvedLook
import kotlin.math.floor
import kotlin.math.roundToInt

internal data class RetroProgressBlockBounds(
    val leftPx: Float,
    val widthPx: Float,
)

internal fun resolveRetroLinearProgressBlockBounds(
    insetPx: Float,
    innerWidth: Float,
    blockIndex: Int,
    blockWidthPx: Float,
    gapPx: Float,
    isRtl: Boolean,
): RetroProgressBlockBounds {
    if (
        !insetPx.isFinite() ||
        !innerWidth.isFinite() ||
        innerWidth <= 0f ||
        !blockWidthPx.isFinite() ||
        blockWidthPx <= 0f ||
        !gapPx.isFinite() ||
        blockIndex < 0
    ) {
        return RetroProgressBlockBounds(leftPx = 0f, widthPx = 0f)
    }
    val safeInset = insetPx.coerceAtLeast(0f)
    val safeGap = gapPx.coerceAtLeast(0f)
    val pitchPx = blockWidthPx + safeGap
    val trackLeft = safeInset
    val trackRight = safeInset + innerWidth
    return if (!isRtl) {
        val left = trackLeft + blockIndex * pitchPx
        val clampedRight = (left + blockWidthPx).coerceAtMost(trackRight)
        val width = (clampedRight - left).coerceAtLeast(0f)
        RetroProgressBlockBounds(
            leftPx = left.coerceIn(trackLeft, trackRight),
            widthPx = width,
        )
    } else {
        val right = trackRight - blockIndex * pitchPx
        val clampedLeft = (right - blockWidthPx).coerceAtLeast(trackLeft)
        val clampedRight = right.coerceAtMost(trackRight)
        val width = (clampedRight - clampedLeft).coerceAtLeast(0f)
        RetroProgressBlockBounds(
            leftPx = clampedLeft.coerceIn(trackLeft, trackRight),
            widthPx = width,
        )
    }
}

internal data class HairlineSliderTrackColors(
    val trackColor: Color,
    val activeTrackColor: Color,
    val endTickColor: Color,
)

internal fun resolveBrutalistControlBorderWidth(resolved: ResolvedLook): Dp = resolved.controlBorderWidth

internal fun resolveEditorialControlBorderWidth(resolved: ResolvedLook): Dp = resolved.controlBorderWidth

internal fun resolveSwissControlBorderWidth(resolved: ResolvedLook): Dp = resolved.controlBorderWidth

internal fun resolveEditorialRadioBorderWidth(resolved: ResolvedLook, selected: Boolean): Dp = if (selected) resolved.controlBorderWidth.coerceAtLeast(1.5.dp) else resolved.controlBorderWidth

internal fun resolveSegmentedBlockCornerRadius(resolved: ResolvedLook): Dp = if (resolved.navChrome == NavChrome.BOTTOM_TERMINAL) 2.dp else 0.dp

internal fun resolveSegmentedBlockStrokeWidth(resolved: ResolvedLook): Dp = resolved.controlBorderWidth

internal fun resolveHairlineSliderTrackColors(look: ResolvedLook): HairlineSliderTrackColors = HairlineSliderTrackColors(
    trackColor = look.controlBorder,
    activeTrackColor = look.controlTrackOn,
    endTickColor = look.controlBorder,
)

internal data class SkeuomorphRecessedLighting(
    val topShadowColor: Color,
    val bottomCatchlightColor: Color,
)

internal fun resolveSkeuomorphHighlightColor(
    isLight: Boolean,
    surfaceContainerLowest: Color,
    specularHighlight: Color,
): Color = if (isLight) surfaceContainerLowest else specularHighlight

internal fun resolveSkeuomorphRecessedLighting(
    isLight: Boolean,
    scrim: Color,
    surfaceContainerLowest: Color = Color.Unspecified,
    specularHighlight: Color,
    highContrast: Boolean = false,
    enabled: Boolean = true,
): SkeuomorphRecessedLighting {
    if (highContrast) {
        return SkeuomorphRecessedLighting(
            topShadowColor = Color.Transparent,
            bottomCatchlightColor = Color.Transparent,
        )
    }
    val alphaScale = if (enabled) 1f else 0.38f
    return SkeuomorphRecessedLighting(
        topShadowColor = scrim.copy(alpha = (if (isLight) 0.26f else 0.38f) * alphaScale),
        bottomCatchlightColor = resolveSkeuomorphHighlightColor(
            isLight = isLight,
            surfaceContainerLowest = if (surfaceContainerLowest == Color.Unspecified) specularHighlight else surfaceContainerLowest,
            specularHighlight = specularHighlight,
        ).copy(alpha = (if (isLight) 0.24f else 0.18f) * alphaScale),
    )
}

internal fun skeuomorphRecessedWellBrush(lighting: SkeuomorphRecessedLighting): Brush = Brush.verticalGradient(
    colorStops = arrayOf(
        0.0f to lighting.topShadowColor,
        0.48f to Color.Transparent,
        1.0f to lighting.bottomCatchlightColor,
    ),
)

internal data class SkeuomorphFillSheenColors(
    val topHighlightColor: Color,
    val bottomShadowColor: Color,
)

internal fun resolveSkeuomorphFillSheenColors(
    isLight: Boolean,
    scrim: Color,
    surfaceContainerLowest: Color,
    specularHighlight: Color,
    highContrast: Boolean = false,
): SkeuomorphFillSheenColors {
    if (highContrast) {
        return SkeuomorphFillSheenColors(
            topHighlightColor = Color.Transparent,
            bottomShadowColor = Color.Transparent,
        )
    }
    val highlight = resolveSkeuomorphHighlightColor(
        isLight = isLight,
        surfaceContainerLowest = surfaceContainerLowest,
        specularHighlight = specularHighlight,
    )
    return SkeuomorphFillSheenColors(
        topHighlightColor = highlight.copy(alpha = if (isLight) 0.32f else 0.20f),
        bottomShadowColor = scrim.copy(alpha = if (isLight) 0.14f else 0.22f),
    )
}

internal fun skeuomorphFillSheenBrush(
    isLight: Boolean,
    scrim: Color,
    surfaceContainerLowest: Color,
    specularHighlight: Color,
    highContrast: Boolean = false,
): Brush? {
    if (highContrast) return null
    val sheen = resolveSkeuomorphFillSheenColors(
        isLight = isLight,
        scrim = scrim,
        surfaceContainerLowest = surfaceContainerLowest,
        specularHighlight = specularHighlight,
        highContrast = false,
    )
    return Brush.verticalGradient(
        colorStops = arrayOf(
            0.0f to sheen.topHighlightColor,
            0.5f to Color.Transparent,
            1.0f to sheen.bottomShadowColor,
        ),
    )
}

internal const val SKEUOMORPH_LINEAR_PROGRESS_TAG = "skin_progress_linear_skeuomorph"

internal data class SkeuomorphProgressFillBounds(
    val leftPx: Float,
    val widthPx: Float,
)

internal fun resolveSkeuomorphLinearProgressFillBounds(
    trackWidthPx: Float,
    clampedProgress: Float?,
    indeterminatePhase: Float,
    reducedMotion: Boolean,
    isRtl: Boolean,
): SkeuomorphProgressFillBounds {
    if (!trackWidthPx.isFinite() || trackWidthPx <= 0f) {
        return SkeuomorphProgressFillBounds(leftPx = 0f, widthPx = 0f)
    }
    if (clampedProgress != null) {
        val safeProgress = if (clampedProgress.isNaN()) 0f else clampedProgress.coerceIn(0f, 1f)
        if (safeProgress <= 0f) {
            return SkeuomorphProgressFillBounds(leftPx = 0f, widthPx = 0f)
        }
        val widthPx = (trackWidthPx * safeProgress).coerceIn(0f, trackWidthPx)
        val leftPx = if (isRtl) trackWidthPx - widthPx else 0f
        return SkeuomorphProgressFillBounds(leftPx = leftPx, widthPx = widthPx)
    }
    val segmentWidth = (trackWidthPx * 0.34f).coerceIn(0f, trackWidthPx)
    if (reducedMotion) {
        val leftPx = ((trackWidthPx - segmentWidth) / 2f).coerceAtLeast(0f)
        return SkeuomorphProgressFillBounds(leftPx = leftPx, widthPx = segmentWidth)
    }
    val safePhase = if (indeterminatePhase.isFinite()) indeterminatePhase.coerceIn(0f, 1f) else 0f
    val totalTravel = trackWidthPx + segmentWidth
    val rawLeft = if (isRtl) {
        trackWidthPx - safePhase * totalTravel
    } else {
        -segmentWidth + safePhase * totalTravel
    }
    val clampedLeft = rawLeft.coerceIn(0f, trackWidthPx)
    val clampedRight = (rawLeft + segmentWidth).coerceIn(0f, trackWidthPx)
    return SkeuomorphProgressFillBounds(
        leftPx = clampedLeft,
        widthPx = (clampedRight - clampedLeft).coerceAtLeast(0f),
    )
}

/**
 * Skin-native Skeuomorph linear progress indicator rendered inside a recessed tactile groove with
 * a top-lit beveled fill sheen for determinate progress and a sweeping (or static reduced-motion)
 * indicator segment for indeterminate progress. Respects [LocalHighContrastEnabled],
 * [ResolvedLook.highContrast], [rememberReducedMotionEnabled], `ProgressBarRangeInfo` semantics,
 * and RTL layout mirroring.
 */
@Composable
internal fun SkinSkeuomorphLinearProgressIndicator(
    progress: (() -> Float)?,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
    trackColor: Color = LocalLinkpoint.current.trackFill,
) {
    val look = LocalLinkpointLook.current
    val lp = LocalLinkpoint.current
    val cs = MaterialTheme.colorScheme
    val highContrast = LocalHighContrastEnabled.current || look.highContrast
    val reducedMotion = rememberReducedMotionEnabled()
    val resolvedShape = look.progressTrackShape
    val defaultHeight = 12.dp
    val grooveCornerRadius = if (resolvedShape == RectangleShape) 0.dp else defaultHeight / 2
    val borderWidth = if (highContrast) look.controlBorderWidth.coerceAtLeast(2.dp) else look.controlBorderWidth

    val clampedProgress = progress?.invoke()?.let { value ->
        if (value.isNaN()) 0f else value.coerceIn(0f, 1f)
    }
    val indeterminatePhase = if (clampedProgress == null && !reducedMotion) {
        val transition = rememberInfiniteTransition(label = "skeuomorph_linear_progress")
        val animated by transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1200, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "skeuomorph_linear_sweep_phase",
        )
        animated
    } else {
        0f
    }

    val recessedWellBrush = if (!highContrast) {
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
    val fillSheenBrush = skeuomorphFillSheenBrush(
        isLight = lp.isLight,
        scrim = cs.scrim,
        surfaceContainerLowest = cs.surfaceContainerLowest,
        specularHighlight = lp.specularHighlight,
        highContrast = highContrast,
    )

    val rangeInfo = if (clampedProgress != null) {
        ProgressBarRangeInfo(current = clampedProgress, range = 0f..1f)
    } else {
        ProgressBarRangeInfo.Indeterminate
    }

    Box(
        modifier = modifier
            .semantics(mergeDescendants = true) {
                progressBarRangeInfo = rangeInfo
            }
            .defaultMinSize(minWidth = 240.dp, minHeight = defaultHeight)
            .clip(resolvedShape)
            .background(trackColor)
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
            .themedBorder(color = lp.trackOutline, width = borderWidth, shape = resolvedShape),
    ) {
        Canvas(
            modifier = Modifier
                .matchParentSize()
                .testTag(SKEUOMORPH_LINEAR_PROGRESS_TAG),
        ) {
            if (size.width <= 0f || size.height <= 0f) return@Canvas
            val isRtl = layoutDirection == LayoutDirection.Rtl
            val bounds = resolveSkeuomorphLinearProgressFillBounds(
                trackWidthPx = size.width,
                clampedProgress = clampedProgress,
                indeterminatePhase = indeterminatePhase,
                reducedMotion = reducedMotion,
                isRtl = isRtl,
            )
            if (bounds.widthPx > 0f) {
                drawRect(
                    color = color,
                    topLeft = Offset(bounds.leftPx, 0f),
                    size = Size(bounds.widthPx, size.height),
                )
                if (fillSheenBrush != null) {
                    drawRect(
                        brush = fillSheenBrush,
                        topLeft = Offset(bounds.leftPx, 0f),
                        size = Size(bounds.widthPx, size.height),
                    )
                }
            }
        }
    }
}

/**
 * Skin-native Retro OS (`NavChrome.WIN95_CLASSIC` and `NavChrome.WINAMP_CLASSIC`) linear progress
 * indicator rendered inside a sharp `RectangleShape` [sunkenWellBevel] track with classic
 * segmented rectangular fill blocks for determinate progress and stepped marquee blocks for
 * indeterminate progress.
 */
@Composable
internal fun SkinRetroLinearProgressIndicator(
    progress: (() -> Float)?,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
    trackColor: Color = LocalLinkpoint.current.trackFill,
) {
    val look = LocalLinkpointLook.current
    val retroBevel = look.retroControlBevel
    val reducedMotion = rememberReducedMotionEnabled()
    val clampedProgress = progress?.invoke()?.let { value ->
        if (value.isNaN()) 0f else value.coerceIn(0f, 1f)
    }
    val marqueePhase = if (clampedProgress == null && !reducedMotion) {
        val transition = rememberInfiniteTransition(label = "win95_linear_progress")
        val animated by transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1200, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "win95_linear_marquee_phase",
        )
        animated
    } else {
        0.35f
    }

    val rangeInfo = if (clampedProgress != null) {
        ProgressBarRangeInfo(current = clampedProgress, range = 0f..1f)
    } else {
        ProgressBarRangeInfo.Indeterminate
    }

    Box(
        modifier = modifier
            .semantics(mergeDescendants = true) {
                progressBarRangeInfo = rangeInfo
            }
            .defaultMinSize(minWidth = 240.dp, minHeight = 16.dp)
            .clip(RectangleShape)
            .background(trackColor)
            .sunkenWellBevel(
                thickness = retroBevel.thickness,
                doubleBevel = retroBevel.doubleBevel,
            ),
    ) {
        Canvas(
            modifier = Modifier
                .matchParentSize()
                .testTag("skin_progress_linear_win95"),
        ) {
            val insetPx = (retroBevel.thickness + 2.dp).toPx()
            val innerWidth = size.width - insetPx * 2f
            val innerHeight = size.height - insetPx * 2f
            if (innerWidth <= 0f || innerHeight <= 0f) return@Canvas

            val blockWidthPx = 8.dp.toPx()
            val gapPx = 2.dp.toPx()
            val pitchPx = blockWidthPx + gapPx
            val totalBlocks = ((innerWidth + gapPx) / pitchPx).toInt().coerceAtLeast(1)
            val isRtl = layoutDirection == LayoutDirection.Rtl

            if (clampedProgress != null) {
                val filledBlocks = if (clampedProgress <= 0f) {
                    0
                } else {
                    (totalBlocks * clampedProgress).roundToInt().coerceIn(1, totalBlocks)
                }
                for (i in 0 until filledBlocks) {
                    val bounds = resolveRetroLinearProgressBlockBounds(
                        insetPx = insetPx,
                        innerWidth = innerWidth,
                        blockIndex = i,
                        blockWidthPx = blockWidthPx,
                        gapPx = gapPx,
                        isRtl = isRtl,
                    )
                    if (bounds.widthPx > 0f) {
                        drawRect(
                            color = color,
                            topLeft = Offset(bounds.leftPx, insetPx),
                            size = Size(bounds.widthPx, innerHeight),
                        )
                    }
                }
            } else {
                val marqueeBlocks = 3.coerceAtMost(totalBlocks)
                val stepCount = totalBlocks + marqueeBlocks
                val startIdx = if (reducedMotion) {
                    ((totalBlocks - marqueeBlocks) / 2).coerceAtLeast(0)
                } else {
                    floor(marqueePhase * stepCount).toInt() - marqueeBlocks + 1
                }
                for (offset in 0 until marqueeBlocks) {
                    val idx = startIdx + offset
                    if (idx in 0 until totalBlocks) {
                        val bounds = resolveRetroLinearProgressBlockBounds(
                            insetPx = insetPx,
                            innerWidth = innerWidth,
                            blockIndex = idx,
                            blockWidthPx = blockWidthPx,
                            gapPx = gapPx,
                            isRtl = isRtl,
                        )
                        if (bounds.widthPx > 0f) {
                            drawRect(
                                color = color,
                                topLeft = Offset(bounds.leftPx, insetPx),
                                size = Size(bounds.widthPx, innerHeight),
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Skin-native Retro OS (`NavChrome.WIN95_CLASSIC` and `NavChrome.WINAMP_CLASSIC`) circular
 * progress indicator rendered inside a [circularSunkenBevel] well with stepped retro segments.
 */
@Composable
internal fun SkinRetroCircularProgressIndicator(
    progress: (() -> Float)?,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
    trackColor: Color = LocalLinkpoint.current.trackFill,
    strokeWidth: Dp = 4.dp,
) {
    val look = LocalLinkpointLook.current
    val retroBevel = look.retroControlBevel
    val reducedMotion = rememberReducedMotionEnabled()
    val clampedProgress = progress?.invoke()?.let { value ->
        if (value.isNaN()) 0f else value.coerceIn(0f, 1f)
    }
    val segmentCount = 8
    val activeStep = if (clampedProgress == null && !reducedMotion) {
        val transition = rememberInfiniteTransition(label = "win95_circular_progress")
        val animated by transition.animateFloat(
            initialValue = 0f,
            targetValue = segmentCount.toFloat(),
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 960, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "win95_circular_step",
        )
        floor(animated).toInt().mod(segmentCount)
    } else {
        0
    }

    val rangeInfo = if (clampedProgress != null) {
        ProgressBarRangeInfo(current = clampedProgress, range = 0f..1f)
    } else {
        ProgressBarRangeInfo.Indeterminate
    }

    Box(
        modifier = modifier
            .semantics(mergeDescendants = true) {
                progressBarRangeInfo = rangeInfo
            }
            .defaultMinSize(minWidth = 40.dp, minHeight = 40.dp)
            .circularSunkenBevel(thickness = retroBevel.thickness),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(
            modifier = Modifier
                .matchParentSize()
                .testTag("skin_progress_circular_win95"),
        ) {
            val minDim = size.minDimension
            if (minDim <= 0f) return@Canvas

            val radius = minDim / 2f
            drawCircle(
                color = trackColor,
                radius = radius,
                center = center,
            )

            val strokePx = strokeWidth.toPx().coerceAtMost(radius * 0.4f).coerceAtLeast(1.5.dp.toPx())
            val insetPx = (retroBevel.thickness + 3.dp).toPx() + strokePx / 2f
            val arcDiameter = (minDim - insetPx * 2f).coerceAtLeast(0f)
            if (arcDiameter <= 0f) return@Canvas

            val arcTopLeft = Offset(
                x = (size.width - arcDiameter) / 2f,
                y = (size.height - arcDiameter) / 2f,
            )
            val arcSize = Size(arcDiameter, arcDiameter)
            val stepDegrees = 360f / segmentCount
            val sweepDegrees = stepDegrees * 0.62f
            val inactiveColor = color.copy(alpha = 0.20f)

            val filledCount = clampedProgress?.let { value ->
                if (value <= 0f) 0 else (segmentCount * value).roundToInt().coerceIn(1, segmentCount)
            }

            for (i in 0 until segmentCount) {
                val isActive = if (filledCount != null) {
                    i < filledCount
                } else {
                    val dist = (i - activeStep).mod(segmentCount)
                    dist < 3
                }
                drawArc(
                    color = if (isActive) color else inactiveColor,
                    startAngle = -90f + i * stepDegrees,
                    sweepAngle = sweepDegrees,
                    useCenter = false,
                    topLeft = arcTopLeft,
                    size = arcSize,
                    style = Stroke(width = strokePx, cap = StrokeCap.Butt),
                )
            }
        }
    }
}

internal fun resolveSkeuomorphSwitchThumbBorderColor(
    look: ResolvedLook,
    containerColor: Color,
): Color = look.resolveInteractiveBorderColor(
    color = look.controlBorder,
    containerColor = containerColor,
    clampOpaque = true,
)

internal fun resolveSkeuomorphRadioRingBorderColor(
    look: ResolvedLook,
    selected: Boolean,
    containerColor: Color,
): Color = look.resolveInteractiveBorderColor(
    color = if (selected) look.controlTrackOn else look.controlBorder,
    containerColor = containerColor,
    clampOpaque = true,
)
