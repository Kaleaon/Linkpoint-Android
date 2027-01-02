package app.linkpoint.viewer.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LocalDecorativeMotionAllowed
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.MacAquaAccessibilityPolicy
import kotlin.math.ceil

const val MAC_AQUA_LINEAR_PROGRESS_TAG = "skin_progress_linear_mac_aqua"
const val MAC_AQUA_CIRCULAR_PROGRESS_TAG = "skin_progress_circular_mac_aqua"

@Immutable
data class MacAquaProgressColors(
    val trackFill: Color,
    val trackBorder: Color,
    val trackInnerShadow: Color,
    val activeGel: MacAquaGelStyle,
    val stripeColor: Color,
    val activeFlatFill: Color,
    val activeBorder: Color,
)

/**
 * Pure WCAG-checked color resolver for Mac OS X Aqua linear and circular progress indicators.
 *
 * Grounds the recessed track and active gel fill against [colorScheme.surface] and enforces
 * [MacAquaAccessibilityPolicy.chromeFloor] (3.0:1 standard, 4.5:1 high-contrast) for borders,
 * active fills, and indeterminate stripes. When [highContrast] is `true` or [glassEnabled] is
 * `false`, returns opaque flat fills and suppresses translucent shadows and gel speculars.
 */
fun resolveMacAquaProgressColors(
    colorScheme: ColorScheme,
    specularHighlight: Color,
    color: Color,
    trackColor: Color,
    glassEnabled: Boolean,
    highContrast: Boolean,
): MacAquaProgressColors {
    val policy = MacAquaAccessibilityPolicy.from(
        highContrast = highContrast,
        glassEnabled = glassEnabled,
    )
    val chromeFloor = policy.chromeFloor
    val allowSpecular = policy.allowGelSpecular
    val opaqueSurface = colorScheme.surface.copy(alpha = 1f)
    val opaqueTrackBase = trackColor.copy(alpha = 1f)
    val trackFill = if (allowSpecular) {
        ColorContrast.blend(opaqueTrackBase, colorScheme.surfaceContainerHighest.copy(alpha = 1f), 0.18f)
    } else {
        opaqueTrackBase
    }
    val trackBorder = ColorContrast.ensureMinContrastAgainstBoth(
        fg = colorScheme.outline,
        bg1 = trackFill.copy(alpha = 1f),
        bg2 = opaqueSurface,
        minRatio = chromeFloor,
    )
    val trackInnerShadow = if (allowSpecular) {
        colorScheme.scrim.copy(alpha = 0.16f)
    } else {
        Color.Transparent
    }
    val groundedActive = ColorContrast.ensureMinContrastAgainstBoth(
        fg = color.copy(alpha = 1f),
        bg1 = trackFill.copy(alpha = 1f),
        bg2 = opaqueSurface,
        minRatio = chromeFloor,
    )
    val activeGel = resolveMacAquaGelStyle(
        containerColor = groundedActive,
        primary = colorScheme.primary,
        scrim = colorScheme.scrim,
        specularHighlight = specularHighlight,
        minContrastRatio = chromeFloor,
        cornerRadius = 999.dp,
        allowSpecular = allowSpecular,
    )
    val activeFlatFill = ColorContrast.ensureMinContrastAgainstBoth(
        fg = activeGel.base.copy(alpha = 1f),
        bg1 = trackFill.copy(alpha = 1f),
        bg2 = opaqueSurface,
        minRatio = chromeFloor,
    )
    val resolvedGel = if (activeFlatFill != activeGel.base.copy(alpha = 1f)) {
        activeGel.copy(base = activeFlatFill)
    } else {
        activeGel
    }
    val stripeColor = if (allowSpecular) {
        ColorContrast.ensureMinContrast(
            fg = ColorContrast.blend(
                resolvedGel.base.copy(alpha = 1f),
                specularHighlight.copy(alpha = 1f),
                0.34f,
            ),
            bg = activeFlatFill,
            minRatio = chromeFloor,
        )
    } else {
        ColorContrast.bestOnColor(
            container = activeFlatFill,
            preferred = colorScheme.onPrimary,
            alternate = colorScheme.onSurface,
            minRatio = chromeFloor,
        )
    }
    val activeBorder = ColorContrast.ensureMinContrastAgainstBoth(
        fg = colorScheme.primary.copy(alpha = 1f),
        bg1 = trackFill.copy(alpha = 1f),
        bg2 = opaqueSurface,
        minRatio = chromeFloor,
    )
    return MacAquaProgressColors(
        trackFill = trackFill,
        trackBorder = trackBorder,
        trackInnerShadow = trackInnerShadow,
        activeGel = resolvedGel,
        stripeColor = stripeColor,
        activeFlatFill = activeFlatFill,
        activeBorder = activeBorder,
    )
}

/**
 * Skin-native Mac OS X Aqua (`SurfaceTreatment.AQUA_PORCELAIN`) linear progress indicator.
 *
 * Renders a recessed porcelain capsule track with a glossy Aqua gel fill (reusing
 * [resolveMacAquaGelStyle] and [macAquaGelColorStops]) for determinate progress and an animated
 * diagonal-stripe Aqua gel bar for indeterminate progress. Respects [LocalGlassEffectsEnabled],
 * [LocalHighContrastEnabled], [rememberReducedMotionEnabled], `ProgressBarRangeInfo` semantics,
 * and RTL layout mirroring.
 */
@Composable
fun SkinMacAquaLinearProgressIndicator(
    progress: (() -> Float)?,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
    trackColor: Color = LocalLinkpoint.current.trackFill,
) {
    SkinMacAquaLinearProgressIndicatorInternal(
        progress = progress,
        modifier = modifier,
        color = color,
        trackColor = trackColor,
        options = LinearTrackRenderOptions.Default,
    )
}

@Composable
internal fun SkinMacAquaLinearProgressIndicatorInternal(
    progress: (() -> Float)?,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
    trackColor: Color = LocalLinkpoint.current.trackFill,
    options: LinearTrackRenderOptions = LinearTrackRenderOptions.Default,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val look = LocalLinkpointLook.current
    val glassEnabled = LocalGlassEffectsEnabled.current
    val highContrast = LocalHighContrastEnabled.current || look.highContrast

    val clampedProgress = progress?.invoke()?.let { value ->
        if (value.isNaN()) 0f else value.coerceIn(0f, 1f)
    }
    val policy = MacAquaAccessibilityPolicy.from(
        highContrast = highContrast,
        glassEnabled = glassEnabled,
    )
    val colors = resolveMacAquaProgressColors(
        colorScheme = cs,
        specularHighlight = lp.specularHighlight,
        color = color,
        trackColor = trackColor,
        glassEnabled = glassEnabled,
        highContrast = highContrast,
    )
    val gelPalette = macAquaGelColorStops(
        base = colors.activeGel.base,
        highlight = colors.activeGel.highlight,
        glassEnabled = policy.allowGelSpecular,
    )

    val motionCollapsed = rememberEffectiveLinkpointMotion().isMotionCollapsed
    val shouldAnimate = AccessibleControlsDefaults.shouldRunDecorativeAnimation(
        requested = clampedProgress == null,
        reducedMotion = motionCollapsed,
        decorativeMotionAllowed = LocalDecorativeMotionAllowed.current,
    )
    val stripePhase = if (shouldAnimate) {
        val transition = rememberInfiniteTransition(label = "mac_aqua_linear_progress")
        val animated by transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 900, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "mac_aqua_linear_stripe_phase",
        )
        animated
    } else {
        0f
    }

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
            .linearProgressTrackSize(options = options, defaultMinHeight = 12.dp),
    ) {
        Canvas(
            modifier = Modifier
                .matchParentSize()
                .testTag(MAC_AQUA_LINEAR_PROGRESS_TAG),
        ) {
            if (size.width <= 0f || size.height <= 0f) return@Canvas
            val borderWidthPx = (if (highContrast) 1.5.dp else 1.dp).toPx()
            val halfBorder = borderWidthPx / 2f
            val radius = (size.height / 2f).coerceAtMost(size.width / 2f)
            val trackRect = Rect(
                left = halfBorder,
                top = halfBorder,
                right = (size.width - halfBorder).coerceAtLeast(halfBorder),
                bottom = (size.height - halfBorder).coerceAtLeast(halfBorder),
            )
            val trackPath = Path().apply {
                addRoundRect(
                    RoundRect(
                        rect = trackRect,
                        cornerRadius = CornerRadius(radius, radius),
                    ),
                )
            }

            // Recessed capsule track fill + optional top inner shadow
            drawPath(path = trackPath, color = colors.trackFill)
            if (policy.allowGelSpecular && colors.trackInnerShadow.alpha > 0f) {
                clipPath(trackPath) {
                    drawRect(
                        brush = Brush.verticalGradient(
                            colors = listOf(colors.trackInnerShadow, Color.Transparent),
                            startY = trackRect.top,
                            endY = trackRect.top + trackRect.height * 0.55f,
                        ),
                        topLeft = trackRect.topLeft,
                        size = trackRect.size,
                    )
                }
            }

            val innerInset = borderWidthPx
            val innerLeft = innerInset
            val innerTop = innerInset
            val innerWidth = (size.width - innerInset * 2f).coerceAtLeast(0f)
            val innerHeight = (size.height - innerInset * 2f).coerceAtLeast(0f)
            val isRtl = layoutDirection == LayoutDirection.Rtl

            if (innerWidth > 0f && innerHeight > 0f) {
                val innerRadius = (innerHeight / 2f).coerceAtMost(innerWidth / 2f)
                val innerTrackPath = Path().apply {
                    addRoundRect(
                        RoundRect(
                            left = innerLeft,
                            top = innerTop,
                            right = innerLeft + innerWidth,
                            bottom = innerTop + innerHeight,
                            cornerRadius = CornerRadius(innerRadius, innerRadius),
                        ),
                    )
                }

                if (clampedProgress != null) {
                    if (clampedProgress > 0f) {
                        val fillWidth = (innerWidth * clampedProgress).coerceAtLeast(1f)
                        val fillLeft = if (isRtl) innerLeft + innerWidth - fillWidth else innerLeft
                        clipPath(innerTrackPath) {
                            val customFillBrush = options.fillBrush
                            val flatFill = gelPalette.flatFillColor
                            if (customFillBrush != null) {
                                drawRect(
                                    brush = customFillBrush,
                                    topLeft = Offset(fillLeft, innerTop),
                                    size = Size(fillWidth, innerHeight),
                                )
                                if (policy.allowGelSpecular) {
                                    val capH = (innerHeight * 0.44f).coerceAtLeast(1f).coerceAtMost(innerHeight)
                                    drawRect(
                                        brush = Brush.verticalGradient(
                                            colors = gelPalette.specularStops,
                                            startY = innerTop,
                                            endY = innerTop + capH,
                                        ),
                                        topLeft = Offset(fillLeft, innerTop),
                                        size = Size(fillWidth, capH),
                                    )
                                    drawRect(
                                        brush = Brush.verticalGradient(
                                            colors = gelPalette.bottomBounceStops,
                                            startY = innerTop + innerHeight * 0.6f,
                                            endY = innerTop + innerHeight,
                                        ),
                                        topLeft = Offset(fillLeft, innerTop + innerHeight * 0.6f),
                                        size = Size(fillWidth, innerHeight * 0.4f),
                                    )
                                }
                            } else if (flatFill != null) {
                                drawRect(
                                    color = flatFill,
                                    topLeft = Offset(fillLeft, innerTop),
                                    size = Size(fillWidth, innerHeight),
                                )
                            } else {
                                drawRect(
                                    brush = Brush.verticalGradient(
                                        colorStops = gelPalette.bodyStops.toTypedArray(),
                                        startY = innerTop,
                                        endY = innerTop + innerHeight,
                                    ),
                                    topLeft = Offset(fillLeft, innerTop),
                                    size = Size(fillWidth, innerHeight),
                                )
                                val capH = (innerHeight * 0.44f).coerceAtLeast(1f).coerceAtMost(innerHeight)
                                drawRect(
                                    brush = Brush.verticalGradient(
                                        colors = gelPalette.specularStops,
                                        startY = innerTop,
                                        endY = innerTop + capH,
                                    ),
                                    topLeft = Offset(fillLeft, innerTop),
                                    size = Size(fillWidth, capH),
                                )
                                drawRect(
                                    brush = Brush.verticalGradient(
                                        colors = gelPalette.bottomBounceStops,
                                        startY = innerTop + innerHeight * 0.6f,
                                        endY = innerTop + innerHeight,
                                    ),
                                    topLeft = Offset(fillLeft, innerTop + innerHeight * 0.6f),
                                    size = Size(fillWidth, innerHeight * 0.4f),
                                )
                            }
                        }
                    }
                } else {
                    // Indeterminate diagonal-stripe Aqua gel bar (static when reducedMotion is on)
                    clipPath(innerTrackPath) {
                        val flatFill = gelPalette.flatFillColor
                        if (flatFill != null) {
                            drawRect(
                                color = flatFill,
                                topLeft = Offset(innerLeft, innerTop),
                                size = Size(innerWidth, innerHeight),
                            )
                        } else {
                            drawRect(
                                brush = Brush.verticalGradient(
                                    colorStops = gelPalette.bodyStops.toTypedArray(),
                                    startY = innerTop,
                                    endY = innerTop + innerHeight,
                                ),
                                topLeft = Offset(innerLeft, innerTop),
                                size = Size(innerWidth, innerHeight),
                            )
                        }

                        val stripePeriodPx = 16.dp.toPx().coerceAtLeast(8f)
                        val stripeWidthPx = stripePeriodPx * 0.48f
                        val skewPx = innerHeight * 0.85f
                        val shiftPx = if (isRtl) -stripePhase * stripePeriodPx else stripePhase * stripePeriodPx
                        val stripeCount = ceil((innerWidth + skewPx * 2f) / stripePeriodPx).toInt() + 3
                        val startX = innerLeft - stripePeriodPx * 2f + shiftPx

                        for (i in 0 until stripeCount) {
                            val x0 = startX + i * stripePeriodPx
                            val stripePath = Path().apply {
                                if (isRtl) {
                                    moveTo(x0 + skewPx, innerTop)
                                    lineTo(x0 + skewPx + stripeWidthPx, innerTop)
                                    lineTo(x0 + stripeWidthPx, innerTop + innerHeight)
                                    lineTo(x0, innerTop + innerHeight)
                                } else {
                                    moveTo(x0, innerTop)
                                    lineTo(x0 + stripeWidthPx, innerTop)
                                    lineTo(x0 + stripeWidthPx + skewPx, innerTop + innerHeight)
                                    lineTo(x0 + skewPx, innerTop + innerHeight)
                                }
                                close()
                            }
                            drawPath(path = stripePath, color = colors.stripeColor)
                        }

                        if (gelPalette.flatFillColor == null) {
                            val capH = (innerHeight * 0.42f).coerceAtLeast(2f)
                            drawRect(
                                brush = Brush.verticalGradient(
                                    colors = gelPalette.specularStops,
                                    startY = innerTop,
                                    endY = innerTop + capH,
                                ),
                                topLeft = Offset(innerLeft, innerTop),
                                size = Size(innerWidth, capH),
                            )
                            drawRect(
                                brush = Brush.verticalGradient(
                                    colors = gelPalette.bottomBounceStops,
                                    startY = innerTop + innerHeight * 0.6f,
                                    endY = innerTop + innerHeight,
                                ),
                                topLeft = Offset(innerLeft, innerTop + innerHeight * 0.6f),
                                size = Size(innerWidth, innerHeight * 0.4f),
                            )
                        }
                    }
                }
            }

            // Crisp outer rim border
            drawPath(
                path = trackPath,
                color = colors.trackBorder,
                style = Stroke(width = borderWidthPx),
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
 * Skin-native Mac OS X Aqua (`SurfaceTreatment.AQUA_PORCELAIN`) circular progress indicator.
 *
 * Renders a recessed porcelain ring with a gel-shaded active arc for determinate values or a
 * smooth Aqua chasing spinner for indeterminate values. Respects [LocalGlassEffectsEnabled],
 * [LocalHighContrastEnabled], [rememberReducedMotionEnabled], and `ProgressBarRangeInfo` semantics.
 */
@Composable
fun SkinMacAquaCircularProgressIndicator(
    progress: (() -> Float)?,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
    trackColor: Color = LocalLinkpoint.current.trackFill,
    strokeWidth: Dp = 4.dp,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val glassEnabled = LocalGlassEffectsEnabled.current
    val highContrast = LocalHighContrastEnabled.current

    val clampedProgress = progress?.invoke()?.let { value ->
        if (value.isNaN()) 0f else value.coerceIn(0f, 1f)
    }
    val policy = MacAquaAccessibilityPolicy.from(
        highContrast = highContrast,
        glassEnabled = glassEnabled,
    )
    val colors = resolveMacAquaProgressColors(
        colorScheme = cs,
        specularHighlight = lp.specularHighlight,
        color = color,
        trackColor = trackColor,
        glassEnabled = glassEnabled,
        highContrast = highContrast,
    )
    val gelPalette = macAquaGelColorStops(
        base = colors.activeGel.base,
        highlight = colors.activeGel.highlight,
        glassEnabled = policy.allowGelSpecular,
    )

    val motionCollapsed = rememberEffectiveLinkpointMotion().isMotionCollapsed
    val shouldAnimate = AccessibleControlsDefaults.shouldRunDecorativeAnimation(
        requested = clampedProgress == null,
        reducedMotion = motionCollapsed,
        decorativeMotionAllowed = LocalDecorativeMotionAllowed.current,
    )
    val chaseRotation = if (shouldAnimate) {
        val transition = rememberInfiniteTransition(label = "mac_aqua_circular_progress")
        val animated by transition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1100, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "mac_aqua_circular_rotation",
        )
        animated
    } else {
        0f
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
            .defaultMinSize(minWidth = 40.dp, minHeight = 40.dp),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(
            modifier = Modifier
                .matchParentSize()
                .testTag(MAC_AQUA_CIRCULAR_PROGRESS_TAG),
        ) {
            val minDim = size.minDimension
            if (minDim <= 0f) return@Canvas

            val radius = minDim / 2f
            val borderPx = (if (highContrast) 1.5.dp else 1.dp).toPx()
            val strokePx = strokeWidth.toPx()
                .coerceAtMost(radius * 0.45f)
                .coerceAtLeast(1.5.dp.toPx())
            val ringRadius = (radius - borderPx - strokePx / 2f).coerceAtLeast(1f)
            val arcDiameter = ringRadius * 2f
            val arcTopLeft = Offset(
                x = center.x - ringRadius,
                y = center.y - ringRadius,
            )
            val arcSize = Size(arcDiameter, arcDiameter)

            // Recessed porcelain ring track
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
            val innerRimRadius = (ringRadius - strokePx / 2f).coerceAtLeast(0f)
            if (innerRimRadius > borderPx) {
                drawCircle(
                    color = colors.trackBorder.copy(alpha = if (policy.allowGelSpecular) 0.55f else 1f),
                    radius = innerRimRadius,
                    center = center,
                    style = Stroke(width = borderPx * 0.75f),
                )
            }

            val startAngle: Float
            val sweepAngle: Float
            if (clampedProgress != null) {
                startAngle = -90f
                sweepAngle = 360f * clampedProgress
            } else if (motionCollapsed) {
                startAngle = -90f
                sweepAngle = 240f
            } else {
                startAngle = -90f + chaseRotation
                sweepAngle = 110f
            }

            if (sweepAngle > 0f) {
                val flatFill = gelPalette.flatFillColor
                if (flatFill != null) {
                    drawArc(
                        color = flatFill,
                        startAngle = startAngle,
                        sweepAngle = sweepAngle,
                        useCenter = false,
                        topLeft = arcTopLeft,
                        size = arcSize,
                        style = Stroke(width = strokePx, cap = StrokeCap.Round),
                    )
                } else {
                    drawArc(
                        brush = Brush.verticalGradient(
                            colorStops = gelPalette.bodyStops.toTypedArray(),
                            startY = arcTopLeft.y,
                            endY = arcTopLeft.y + arcDiameter,
                        ),
                        startAngle = startAngle,
                        sweepAngle = sweepAngle,
                        useCenter = false,
                        topLeft = arcTopLeft,
                        size = arcSize,
                        style = Stroke(width = strokePx, cap = StrokeCap.Round),
                    )
                    // Upper gel specular sheen along active arc
                    val sheenStroke = (strokePx * 0.36f).coerceAtLeast(1f)
                    drawArc(
                        brush = Brush.verticalGradient(
                            colors = gelPalette.specularStops,
                            startY = arcTopLeft.y,
                            endY = arcTopLeft.y + arcDiameter * 0.65f,
                        ),
                        startAngle = startAngle,
                        sweepAngle = sweepAngle,
                        useCenter = false,
                        topLeft = arcTopLeft,
                        size = arcSize,
                        style = Stroke(width = sheenStroke, cap = StrokeCap.Round),
                    )
                }
            }
        }
    }
}
