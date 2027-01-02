package app.linkpoint.viewer.ui.components

import androidx.compose.animation.core.Animatable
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
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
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
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LocalDecorativeMotionAllowed
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.RetroControlBevelTokens
import app.linkpoint.viewer.ui.crystal.LocalCrystalLoaderBounded
import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * Resolves the inner track inset for [SkinRetroLinearProgressIndicator] so segmented fill blocks
 * clear the bevel rings drawn by [Modifier.sunkenWellBevel] (including High Contrast stroke
 * expansion from [resolveBevel3DStrokeWidth]) with a `2.dp` inner margin.
 */
fun resolveRetroLinearProgressInset(
    retroBevel: RetroControlBevelTokens,
    highContrast: Boolean = false,
): Dp {
    val bevelStroke = resolveBevel3DStrokeWidth(
        retroBevel.thickness.coerceAtMost(1.5.dp),
        highContrast,
    )
    val bevelDepth = if (retroBevel.doubleBevel) bevelStroke * 2 else bevelStroke
    return bevelDepth + 2.dp
}

data class RetroProgressBlockBounds(
    val leftPx: Float,
    val widthPx: Float,
)

fun resolveRetroLinearProgressBlockBounds(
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

data class HairlineSliderTrackColors(
    val trackColor: Color,
    val activeTrackColor: Color,
    val endTickColor: Color,
)

fun resolveSkinControlBorderWidth(resolved: ResolvedLook, baseWidth: Dp = 1.dp): Dp = resolved.controlBorderWidth.coerceAtLeast(baseWidth)

fun resolveBrutalistControlBorderWidth(resolved: ResolvedLook): Dp = resolved.controlBorderWidth

fun resolveEditorialControlBorderWidth(resolved: ResolvedLook): Dp = resolved.controlBorderWidth

fun resolveSwissControlBorderWidth(resolved: ResolvedLook): Dp = resolved.controlBorderWidth

fun resolveEditorialRadioBorderWidth(resolved: ResolvedLook, selected: Boolean): Dp = if (selected) resolved.controlBorderWidth.coerceAtLeast(1.5.dp) else resolved.controlBorderWidth

fun resolveSegmentedBlockCornerRadius(resolved: ResolvedLook): Dp = if (resolved.navChrome == NavChrome.BOTTOM_TERMINAL) 2.dp else 0.dp

fun resolveSegmentedBlockStrokeWidth(resolved: ResolvedLook): Dp = resolved.controlBorderWidth

fun resolveHairlineSliderTrackColors(look: ResolvedLook): HairlineSliderTrackColors = HairlineSliderTrackColors(
    trackColor = look.controlBorder,
    activeTrackColor = look.controlTrackOn,
    endTickColor = look.controlBorder,
)

fun resolveHairlineSliderTrackHeight(highContrast: Boolean): Dp = if (highContrast) 3.dp else 2.dp

data class SkeuomorphRecessedLighting(
    val topShadowColor: Color,
    val bottomCatchlightColor: Color,
)

fun resolveSkeuomorphHighlightColor(
    isLight: Boolean,
    surfaceContainerLowest: Color,
    specularHighlight: Color,
): Color = if (isLight) surfaceContainerLowest else specularHighlight

fun resolveSkeuomorphRecessedLighting(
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

fun skeuomorphRecessedWellBrush(lighting: SkeuomorphRecessedLighting): Brush = Brush.verticalGradient(
    colorStops = arrayOf(
        0.0f to lighting.topShadowColor,
        0.48f to Color.Transparent,
        1.0f to lighting.bottomCatchlightColor,
    ),
)

data class SkeuomorphFillSheenColors(
    val topHighlightColor: Color,
    val bottomShadowColor: Color,
)

fun resolveSkeuomorphFillSheenColors(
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

fun skeuomorphFillSheenBrush(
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

const val SKEUOMORPH_LINEAR_PROGRESS_TAG = "skin_progress_linear_skeuomorph"

data class SkeuomorphProgressFillBounds(
    val leftPx: Float,
    val widthPx: Float,
)

fun resolveSkeuomorphLinearProgressFillBounds(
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
    options: LinearTrackRenderOptions = LinearTrackRenderOptions.Default,
) {
    val look = LocalLinkpointLook.current
    val lp = LocalLinkpoint.current
    val cs = MaterialTheme.colorScheme
    val highContrast = LocalHighContrastEnabled.current || look.highContrast
    val reducedMotion = rememberEffectiveLinkpointMotion().isMotionCollapsed
    val decorativeMotionAllowed = LocalDecorativeMotionAllowed.current
    val resolvedShape = options.shape ?: look.progressTrackShape
    val defaultHeight = 12.dp
    val effectiveHeight = options.height ?: defaultHeight
    val grooveCornerRadius = if (resolvedShape == RectangleShape) 0.dp else effectiveHeight / 2
    val borderWidth = if (highContrast) look.controlBorderWidth.coerceAtLeast(2.dp) else look.controlBorderWidth
    val resolvedBorderColor = options.borderColor ?: lp.trackOutline

    val clampedProgress = progress?.invoke()?.let { value ->
        if (value.isNaN()) 0f else value.coerceIn(0f, 1f)
    }
    val indeterminatePhase = rememberIndeterminateProgressPhase(
        active = clampedProgress == null && !reducedMotion,
        durationMillis = 1200,
        label = "skeuomorph_linear_progress",
    )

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
    val semanticsMod = if (options.exposeSemantics) {
        Modifier.semantics(mergeDescendants = true) {
            progressBarRangeInfo = rangeInfo
        }
    } else {
        Modifier
    }

    Box(
        modifier = modifier
            .then(semanticsMod)
            .linearProgressTrackSize(options = options, defaultMinHeight = defaultHeight)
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
            .themedBorder(color = resolvedBorderColor, width = borderWidth, shape = resolvedShape),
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
                val fillBrush = options.fillBrush
                if (fillBrush != null) {
                    drawRect(
                        brush = fillBrush,
                        topLeft = Offset(bounds.leftPx, 0f),
                        size = Size(bounds.widthPx, size.height),
                    )
                } else {
                    drawRect(
                        color = color,
                        topLeft = Offset(bounds.leftPx, 0f),
                        size = Size(bounds.widthPx, size.height),
                    )
                }
                if (fillSheenBrush != null) {
                    drawRect(
                        brush = fillSheenBrush,
                        topLeft = Offset(bounds.leftPx, 0f),
                        size = Size(bounds.widthPx, size.height),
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
 * Skin-native Retro OS (`NavChrome.WIN95_CLASSIC` and `NavChrome.WINAMP_CLASSIC`) linear progress
 * indicator rendered inside a sharp `RectangleShape` [sunkenWellBevel] track with classic
 * segmented rectangular fill blocks for determinate progress and stepped marquee blocks for
 * indeterminate progress.
 */
@Composable
fun SkinRetroLinearProgressIndicator(
    progress: (() -> Float)?,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
    trackColor: Color = LocalLinkpoint.current.trackFill,
) {
    SkinRetroLinearProgressIndicatorInternal(
        progress = progress,
        modifier = modifier,
        color = color,
        trackColor = trackColor,
        options = LinearTrackRenderOptions.Default,
    )
}

@Composable
internal fun SkinRetroLinearProgressIndicatorInternal(
    progress: (() -> Float)?,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
    trackColor: Color = LocalLinkpoint.current.trackFill,
    options: LinearTrackRenderOptions = LinearTrackRenderOptions.Default,
) {
    val look = LocalLinkpointLook.current
    val highContrast = LocalHighContrastEnabled.current || look.highContrast
    val retroBevel = look.retroControlBevel
    val reducedMotion = rememberEffectiveLinkpointMotion().isMotionCollapsed
    val decorativeMotionAllowed = LocalDecorativeMotionAllowed.current
    val clampedProgress = progress?.invoke()?.let { value ->
        if (value.isNaN()) 0f else value.coerceIn(0f, 1f)
    }
    val shouldAnimate = AccessibleControlsDefaults.shouldRunDecorativeAnimation(
        requested = clampedProgress == null,
        reducedMotion = reducedMotion,
        decorativeMotionAllowed = decorativeMotionAllowed,
    )
    val animatedPhase = rememberIndeterminateProgressPhase(
        active = shouldAnimate,
        durationMillis = 1200,
        label = "win95_linear_progress",
    )
    val marqueePhase = if (shouldAnimate) animatedPhase else 0.35f

    val rangeInfo = if (clampedProgress != null) {
        ProgressBarRangeInfo(current = clampedProgress, range = 0f..1f)
    } else {
        ProgressBarRangeInfo.Indeterminate
    }
    val semanticsMod = if (options.exposeSemantics) {
        Modifier.semantics(mergeDescendants = true) {
            progressBarRangeInfo = rangeInfo
        }
    } else {
        Modifier
    }

    Box(
        modifier = modifier
            .then(semanticsMod)
            .linearProgressTrackSize(options = options, defaultMinHeight = 16.dp)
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
            val baseInsetPx = resolveRetroLinearProgressInset(retroBevel, highContrast).toPx()
            val horizontalInsetPx = baseInsetPx.coerceAtMost(((size.width - 4.dp.toPx()).coerceAtLeast(0f)) / 2f)
            val verticalInsetPx = baseInsetPx.coerceAtMost(((size.height - 2.dp.toPx()).coerceAtLeast(0f)) / 2f)
            val innerWidth = size.width - horizontalInsetPx * 2f
            val innerHeight = size.height - verticalInsetPx * 2f
            if (innerWidth <= 0f || innerHeight <= 0f) return@Canvas

            val blockWidthPx = 8.dp.toPx()
            val gapPx = 2.dp.toPx()
            val pitchPx = blockWidthPx + gapPx
            val totalBlocks = ((innerWidth + gapPx) / pitchPx).toInt().coerceAtLeast(1)
            val isRtl = layoutDirection == LayoutDirection.Rtl
            val fillBrush = options.fillBrush

            if (clampedProgress != null) {
                val filledBlocks = if (clampedProgress <= 0f) {
                    0
                } else {
                    (totalBlocks * clampedProgress).roundToInt().coerceIn(1, totalBlocks)
                }
                for (i in 0 until filledBlocks) {
                    val bounds = resolveRetroLinearProgressBlockBounds(
                        insetPx = horizontalInsetPx,
                        innerWidth = innerWidth,
                        blockIndex = i,
                        blockWidthPx = blockWidthPx,
                        gapPx = gapPx,
                        isRtl = isRtl,
                    )
                    if (bounds.widthPx > 0f) {
                        if (fillBrush != null) {
                            drawRect(
                                brush = fillBrush,
                                topLeft = Offset(bounds.leftPx, verticalInsetPx),
                                size = Size(bounds.widthPx, innerHeight),
                            )
                        } else {
                            drawRect(
                                color = color,
                                topLeft = Offset(bounds.leftPx, verticalInsetPx),
                                size = Size(bounds.widthPx, innerHeight),
                            )
                        }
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
                            insetPx = horizontalInsetPx,
                            innerWidth = innerWidth,
                            blockIndex = idx,
                            blockWidthPx = blockWidthPx,
                            gapPx = gapPx,
                            isRtl = isRtl,
                        )
                        if (bounds.widthPx > 0f) {
                            if (fillBrush != null) {
                                drawRect(
                                    brush = fillBrush,
                                    topLeft = Offset(bounds.leftPx, verticalInsetPx),
                                    size = Size(bounds.widthPx, innerHeight),
                                )
                            } else {
                                drawRect(
                                    color = color,
                                    topLeft = Offset(bounds.leftPx, verticalInsetPx),
                                    size = Size(bounds.widthPx, innerHeight),
                                )
                            }
                        }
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
 * Skin-native Retro OS (`NavChrome.WIN95_CLASSIC` and `NavChrome.WINAMP_CLASSIC`) circular
 * progress indicator rendered inside a [circularSunkenBevel] well with stepped retro segments.
 */
@Composable
fun SkinRetroCircularProgressIndicator(
    progress: (() -> Float)?,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
    trackColor: Color = LocalLinkpoint.current.trackFill,
    strokeWidth: Dp = 4.dp,
) {
    val look = LocalLinkpointLook.current
    val highContrast = LocalHighContrastEnabled.current || look.highContrast
    val retroBevel = look.retroControlBevel
    val effectiveBevelThickness = resolveCircularSunkenBevelStrokeWidth(retroBevel.thickness, highContrast)
    val motionCollapsed = rememberEffectiveLinkpointMotion().isMotionCollapsed
    val clampedProgress = progress?.invoke()?.let { value ->
        if (value.isNaN()) 0f else value.coerceIn(0f, 1f)
    }
    val segmentCount = 8
    val phase = rememberIndeterminateProgressPhase(
        active = clampedProgress == null && !motionCollapsed,
        durationMillis = 960,
        label = "win95_circular_progress",
    )
    val activeStep = floor(phase * segmentCount).toInt().mod(segmentCount)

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

            val strokePx = resolveCircularProgressStrokePx(
                strokeWidthPx = strokeWidth.toPx(),
                minDimensionPx = minDim,
                density = density,
                maxRadiusFraction = 0.4f,
                standardMinStrokeDp = 1.5f,
            )
            val insetPx = (effectiveBevelThickness.coerceAtLeast(retroBevel.thickness) + 3.dp).toPx() + strokePx / 2f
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

fun resolveSkeuomorphSwitchThumbBorderColor(
    look: ResolvedLook,
    containerColor: Color,
): Color = look.resolveInteractiveBorderColor(
    color = look.controlBorder,
    containerColor = containerColor,
    clampOpaque = true,
)

fun resolveSkeuomorphRadioRingBorderColor(
    look: ResolvedLook,
    selected: Boolean,
    containerColor: Color,
): Color = look.resolveInteractiveBorderColor(
    color = if (selected) look.controlTrackOn else look.controlBorder,
    containerColor = containerColor,
    clampOpaque = true,
)

const val SKEUOMORPH_CIRCULAR_PROGRESS_TAG = "skin_progress_circular_skeuomorph"
const val SEGMENTED_BLOCKS_LINEAR_PROGRESS_TAG = "skin_progress_linear_segmented_blocks"
const val SEGMENTED_BLOCKS_CIRCULAR_PROGRESS_TAG = "skin_progress_circular_segmented_blocks"
const val SEGMENTED_PILLS_LINEAR_PROGRESS_TAG = "skin_progress_linear_segmented_pills"
const val SEGMENTED_PILLS_CIRCULAR_PROGRESS_TAG = "skin_progress_circular_segmented_pills"
const val CHAMFERED_HUD_LINEAR_PROGRESS_TAG = "skin_progress_linear_chamfered_hud"
const val CHAMFERED_HUD_CIRCULAR_PROGRESS_TAG = "skin_progress_circular_chamfered_hud"
const val STARGATE_CHEVRONS_LINEAR_PROGRESS_TAG = "skin_progress_linear_stargate_chevrons"
const val STARGATE_CHEVRONS_CIRCULAR_PROGRESS_TAG = "skin_progress_circular_stargate_chevrons"
const val HAIRLINE_RULE_LINEAR_PROGRESS_TAG = "skin_progress_linear_hairline_rule"
const val HAIRLINE_RULE_CIRCULAR_PROGRESS_TAG = "skin_progress_circular_hairline_rule"
const val SHARP_BLOCK_LINEAR_PROGRESS_TAG = "skin_progress_linear_sharp_block"
const val SHARP_BLOCK_CIRCULAR_PROGRESS_TAG = "skin_progress_circular_sharp_block"
const val GLASS_SPECULAR_LINEAR_PROGRESS_TAG = "skin_progress_linear_glass_specular"
const val GLASS_SPECULAR_CIRCULAR_PROGRESS_TAG = "skin_progress_circular_glass_specular"
const val SOFT_ROUNDED_LINEAR_PROGRESS_TAG = "skin_progress_linear_soft_rounded"
const val SOFT_ROUNDED_CIRCULAR_PROGRESS_TAG = "skin_progress_circular_soft_rounded"

@Immutable
data class SkinProgressColors(
    val trackFill: Color,
    val trackBorder: Color,
    val activeFill: Color,
    val inactiveSegmentFill: Color,
    val specularHighlight: Color,
)

/**
 * Pure WCAG-checked color resolver shared across family-grouped skin-native progress indicators.
 *
 * Enforces [ColorContrast.chromeFloor] (3.0:1 standard, 4.5:1 high-contrast) for active fills and
 * track borders against both the track and [colorScheme.surface]. Suppresses translucent gloss
 * highlights when [highContrast] is `true` or [glassEnabled] is `false`.
 */
fun resolveSkinProgressColors(
    colorScheme: ColorScheme,
    specularHighlight: Color,
    color: Color,
    trackColor: Color,
    borderColor: Color,
    highContrast: Boolean,
    glassEnabled: Boolean,
): SkinProgressColors {
    val chromeFloor = ColorContrast.chromeFloor(highContrast)
    val opaqueSurface = colorScheme.surface.copy(alpha = 1f)
    val opaqueTrack = trackColor.copy(alpha = 1f)
    val resolvedTrackFill = if (glassEnabled && !highContrast) {
        ColorContrast.blend(opaqueTrack, colorScheme.surfaceContainerHighest.copy(alpha = 1f), 0.16f)
    } else {
        opaqueTrack
    }
    val resolvedActiveFill = ColorContrast.ensureMinContrastAgainstBoth(
        fg = color.copy(alpha = 1f),
        bg1 = resolvedTrackFill.copy(alpha = 1f),
        bg2 = opaqueSurface,
        minRatio = chromeFloor,
    )
    val resolvedBorder = ColorContrast.ensureMinContrastAgainstBoth(
        fg = borderColor.copy(alpha = 1f),
        bg1 = resolvedTrackFill.copy(alpha = 1f),
        bg2 = opaqueSurface,
        minRatio = chromeFloor,
    )
    val resolvedInactiveSegment = ColorContrast.blend(
        resolvedTrackFill.copy(alpha = 1f),
        resolvedActiveFill,
        if (highContrast) 0.12f else 0.16f,
    )
    val resolvedSpecular = if (glassEnabled && !highContrast) {
        specularHighlight.copy(alpha = 0.34f)
    } else {
        Color.Transparent
    }
    return SkinProgressColors(
        trackFill = resolvedTrackFill,
        trackBorder = resolvedBorder,
        activeFill = resolvedActiveFill,
        inactiveSegmentFill = resolvedInactiveSegment,
        specularHighlight = resolvedSpecular,
    )
}

@Immutable
data class SegmentedPillsCircularArcStyle(
    val activeArcFill: Color,
    val inactiveArcOutline: Color,
    val inactiveArcFill: Color,
    val outlineStrokePx: Float,
    val innerFillStrokePx: Float,
    val innerFillAngleInsetDegrees: Float,
)

/**
 * Pure arc-color and stroke helper for [SkinSegmentedPillsCircularProgressIndicator].
 *
 * Maps active arcs to [SkinProgressColors.activeFill], inactive arc cores to
 * [SkinProgressColors.trackFill], and inactive arc outlines to [SkinProgressColors.trackBorder].
 * Clamps [outlineStrokePx] to at most 28% of [strokePx] so [innerFillStrokePx] retains at least
 * 44% of [strokePx] for a visible recessed core even at narrow stroke widths. When [strokeCap] is
 * [StrokeCap.Butt], insets the inner fill arc angle by `outlineStrokePx / ringRadius` radians at
 * each end so flat end caps also retain a visible outline frame.
 */
fun resolveSegmentedPillsCircularArcStyle(
    colors: SkinProgressColors,
    strokePx: Float,
    borderWidthPx: Float,
    ringRadius: Float = 0f,
    strokeCap: StrokeCap = StrokeCap.Round,
): SegmentedPillsCircularArcStyle {
    val safeStrokePx = if (strokePx.isFinite()) strokePx.coerceAtLeast(0f) else 0f
    val safeBorderPx = if (borderWidthPx.isFinite()) borderWidthPx.coerceAtLeast(0f) else 0f
    val safeRingRadius = if (ringRadius.isFinite()) ringRadius.coerceAtLeast(0f) else 0f
    val outlineStrokePx = safeBorderPx.coerceAtMost(safeStrokePx * 0.28f)
    val innerFillStrokePx = (safeStrokePx - 2f * outlineStrokePx).coerceAtLeast(safeStrokePx * 0.44f)
    val innerFillAngleInsetDegrees = if (
        strokeCap == StrokeCap.Butt &&
        safeRingRadius > 0f &&
        outlineStrokePx > 0f
    ) {
        (outlineStrokePx / safeRingRadius) * (180f / PI.toFloat())
    } else {
        0f
    }
    return SegmentedPillsCircularArcStyle(
        activeArcFill = colors.activeFill,
        inactiveArcOutline = colors.trackBorder,
        inactiveArcFill = colors.trackFill,
        outlineStrokePx = outlineStrokePx,
        innerFillStrokePx = innerFillStrokePx,
        innerFillAngleInsetDegrees = innerFillAngleInsetDegrees,
    )
}

@Immutable
data class SegmentedProgressActiveRange(
    val startInclusive: Int,
    val endExclusive: Int,
) {
    fun contains(index: Int): Boolean = index in startInclusive until endExclusive
}

/**
 * Pure helper computing the active segment range for determinate and indeterminate segmented
 * linear progress bars, respecting reduced-motion static fallback.
 */
fun resolveSegmentedProgressActiveRange(
    segmentCount: Int,
    clampedProgress: Float?,
    indeterminatePhase: Float,
    reducedMotion: Boolean,
    windowSize: Int = 3,
): SegmentedProgressActiveRange {
    if (segmentCount <= 0) return SegmentedProgressActiveRange(0, 0)
    if (clampedProgress != null) {
        val safe = if (clampedProgress.isNaN()) 0f else clampedProgress.coerceIn(0f, 1f)
        val filled = if (safe <= 0f) 0 else (segmentCount * safe).roundToInt().coerceIn(1, segmentCount)
        return SegmentedProgressActiveRange(0, filled)
    }
    val safeWindow = windowSize.coerceIn(1, segmentCount)
    if (reducedMotion) {
        val start = ((segmentCount - safeWindow) / 2).coerceAtLeast(0)
        return SegmentedProgressActiveRange(start, (start + safeWindow).coerceAtMost(segmentCount))
    }
    val safePhase = if (indeterminatePhase.isFinite()) indeterminatePhase.coerceIn(0f, 1f) else 0f
    val stepCount = segmentCount + safeWindow
    val startIdx = floor(safePhase * stepCount).toInt() - safeWindow + 1
    val clampedStart = startIdx.coerceIn(0, segmentCount)
    val clampedEnd = (startIdx + safeWindow).coerceIn(0, segmentCount)
    return SegmentedProgressActiveRange(clampedStart, clampedEnd)
}

@Immutable
data class CircularProgressArcGeometry(
    val startAngle: Float,
    val sweepAngle: Float,
)

/**
 * Pure helper computing circular arc start and sweep angles for determinate and indeterminate
 * circular progress indicators, rendering a clear static 240-degree arc under reduced motion.
 */
fun resolveCircularProgressArcGeometry(
    clampedProgress: Float?,
    chaseRotationDegrees: Float,
    reducedMotion: Boolean,
): CircularProgressArcGeometry = if (clampedProgress != null) {
    val safe = if (clampedProgress.isNaN()) 0f else clampedProgress.coerceIn(0f, 1f)
    CircularProgressArcGeometry(startAngle = -90f, sweepAngle = 360f * safe)
} else if (reducedMotion) {
    CircularProgressArcGeometry(startAngle = -90f, sweepAngle = 240f)
} else {
    val safeRotation = if (chaseRotationDegrees.isFinite()) chaseRotationDegrees else 0f
    CircularProgressArcGeometry(startAngle = -90f + safeRotation, sweepAngle = 110f)
}

/**
 * Pure helper computing circular progress stroke width in pixels. Scales default stroke widths
 * cleanly for compact inline indicators (`< 24.dp`, e.g. 14–20.dp button spinners) while
 * preserving standard `>= 24.dp` proportions and caller overrides.
 */
internal fun resolveCircularProgressStrokePx(
    strokeWidthPx: Float,
    minDimensionPx: Float,
    density: Float,
    maxRadiusFraction: Float = 0.42f,
    standardMinStrokeDp: Float = 2f,
    compactMinStrokeDp: Float = 1.5f,
): Float {
    val radius = minDimensionPx / 2f
    val minDimensionDp = if (density > 0f) minDimensionPx / density else 40f
    val isCompact = minDimensionDp < 24f
    val scaledStrokePx = if (isCompact) {
        minOf(strokeWidthPx, (minDimensionDp * 0.125f) * density)
    } else {
        strokeWidthPx
    }
    val minStrokePx = (if (isCompact) compactMinStrokeDp else standardMinStrokeDp) * density
    return scaledStrokePx.coerceAtMost(radius * maxRadiusFraction).coerceAtLeast(minStrokePx)
}

internal fun clampProgressValue(progress: (() -> Float)?): Float? = progress?.invoke()?.let { value ->
    if (value.isNaN()) 0f else value.coerceIn(0f, 1f)
}

internal fun progressRangeInfoFor(clampedProgress: Float?): ProgressBarRangeInfo = if (clampedProgress != null) {
    ProgressBarRangeInfo(current = clampedProgress, range = 0f..1f)
} else {
    ProgressBarRangeInfo.Indeterminate
}

@Composable
internal fun rememberIndeterminateProgressPhase(
    active: Boolean,
    durationMillis: Int,
    label: String,
): Float {
    val motion = rememberEffectiveLinkpointMotion()
    val bounded = LocalCrystalLoaderBounded.current
    val shouldAnimate = AccessibleControlsDefaults.shouldRunDecorativeAnimation(
        requested = active,
        reducedMotion = motion.isMotionCollapsed,
        decorativeMotionAllowed = LocalDecorativeMotionAllowed.current,
    )
    if (!shouldAnimate) return 0f
    if (bounded) {
        val animated = remember(label) { Animatable(0f) }
        LaunchedEffect(label, durationMillis) {
            animated.snapTo(0f)
            animated.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = durationMillis, easing = LinearEasing),
            )
        }
        return animated.value
    }
    val transition = rememberInfiniteTransition(label = label)
    val animated by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = durationMillis, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "${label}_phase",
    )
    return animated
}

@Composable
internal fun rememberIndeterminateRotationDegrees(
    active: Boolean,
    durationMillis: Int,
    label: String,
): Float {
    val motion = rememberEffectiveLinkpointMotion()
    val bounded = LocalCrystalLoaderBounded.current
    val shouldAnimate = AccessibleControlsDefaults.shouldRunDecorativeAnimation(
        requested = active,
        reducedMotion = motion.isMotionCollapsed,
        decorativeMotionAllowed = LocalDecorativeMotionAllowed.current,
    )
    if (!shouldAnimate) return 0f
    if (bounded) {
        val animated = remember(label) { Animatable(0f) }
        LaunchedEffect(label, durationMillis) {
            animated.snapTo(0f)
            animated.animateTo(
                targetValue = 360f,
                animationSpec = tween(durationMillis = durationMillis, easing = LinearEasing),
            )
        }
        return animated.value
    }
    val transition = rememberInfiniteTransition(label = label)
    val animated by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = durationMillis, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "${label}_rotation",
    )
    return animated
}

internal fun buildCapsulePath(
    left: Float,
    top: Float,
    width: Float,
    height: Float,
    cornerRadiusPx: Float,
): Path = Path().apply {
    val r = cornerRadiusPx.coerceIn(0f, minOf(width, height) / 2f)
    addRoundRect(
        RoundRect(
            rect = Rect(left, top, left + width, top + height),
            cornerRadius = CornerRadius(r, r),
        ),
    )
}

/**
 * Skin-native Skeuomorph circular progress indicator rendered inside a recessed tactile ring well
 * with top-lit beveled arc shading for determinate progress and a chasing (or static
 * reduced-motion) arc for indeterminate progress.
 */
@Composable
internal fun SkinSkeuomorphCircularProgressIndicator(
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
        label = "skeuomorph_circular_progress",
    )
    val colors = resolveSkinProgressColors(
        colorScheme = cs,
        specularHighlight = lp.specularHighlight,
        color = color,
        trackColor = trackColor,
        borderColor = lp.trackOutline,
        highContrast = highContrast,
        glassEnabled = !highContrast,
    )
    val recessedLighting = resolveSkeuomorphRecessedLighting(
        isLight = lp.isLight,
        scrim = cs.scrim,
        surfaceContainerLowest = cs.surfaceContainerLowest,
        specularHighlight = lp.specularHighlight,
        highContrast = highContrast,
    )
    val sheenColors = resolveSkeuomorphFillSheenColors(
        isLight = lp.isLight,
        scrim = cs.scrim,
        surfaceContainerLowest = cs.surfaceContainerLowest,
        specularHighlight = lp.specularHighlight,
        highContrast = highContrast,
    )
    val strokeCap = resolveThemedCircularProgressStrokeCap(look)
    val borderWidth = if (highContrast) look.controlBorderWidth.coerceAtLeast(2.dp) else look.controlBorderWidth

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
                .testTag(SKEUOMORPH_CIRCULAR_PROGRESS_TAG),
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
            if (!highContrast) {
                drawCircle(
                    brush = skeuomorphRecessedWellBrush(recessedLighting),
                    radius = ringRadius,
                    center = center,
                    style = Stroke(width = strokePx),
                )
            }
            drawCircle(
                color = colors.trackBorder,
                radius = ringRadius + strokePx / 2f,
                center = center,
                style = Stroke(width = borderPx),
            )
            val innerRimRadius = (ringRadius - strokePx / 2f).coerceAtLeast(0f)
            if (innerRimRadius > borderPx) {
                drawCircle(
                    color = colors.trackBorder.copy(alpha = if (highContrast) 1f else 0.6f),
                    radius = innerRimRadius,
                    center = center,
                    style = Stroke(width = borderPx * 0.75f),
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
                if (!highContrast) {
                    val sheenStroke = (strokePx * 0.34f).coerceAtLeast(1f)
                    drawArc(
                        brush = Brush.verticalGradient(
                            colors = listOf(sheenColors.topHighlightColor, Color.Transparent, sheenColors.bottomShadowColor),
                            startY = arcTopLeft.y,
                            endY = arcTopLeft.y + arcDiameter,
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
