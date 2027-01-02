package app.linkpoint.viewer.ui.components

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.ChromeProfile
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LocalFrostedBackdropHost
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.MacAquaAccessibilityPolicy
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SliderThumbStyle
import app.linkpoint.viewer.theme.SliderTrackStyle

fun resolveTerminalSliderThumbBorderColor(
    look: ResolvedLook,
    colorScheme: ColorScheme,
): Color = ColorContrast.resolveInteractiveBorderColor(
    borderColor = colorScheme.onPrimary.copy(alpha = 0.7f),
    backgrounds = listOf(colorScheme.primary),
    minRatio = look.chromeFloor,
    clampOpaque = true,
)

@Immutable
data class SegmentedBlocksSliderColors(
    val filledBlockFill: Color,
    val filledBlockOutline: Color,
    val unfilledBlockFill: Color,
    val unfilledBlockOutline: Color,
)

/**
 * Resolves WCAG-checked filled and unfilled block colors for [SliderTrackStyle.SEGMENTED_BLOCKS].
 *
 * Seeds unfilled block outlines from [ResolvedLook.wireframeInactiveBorderColor] for
 * [ChromeProfile.TERMINAL_CRT] (falling back to [trackOutline] for non-Terminal profiles) and
 * clamps both active fills and inactive outlines against [trackFill] and [ColorScheme.surface]
 * using the stricter of [ResolvedLook.chromeFloor] and [ColorContrast.chromeFloor].
 */
fun resolveSegmentedBlocksSliderColors(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    trackFill: Color,
    trackOutline: Color,
    highContrast: Boolean = look.highContrast,
): SegmentedBlocksSliderColors {
    val chromeFloor = maxOf(look.chromeFloor, ColorContrast.chromeFloor(highContrast))
    val opaqueSurface = colorScheme.surface.copy(alpha = 1f)
    val opaqueTrackFill = trackFill.copy(alpha = 1f)
    val resolvedActiveFill = ColorContrast.ensureMinContrastAgainstBoth(
        fg = colorScheme.primary.copy(alpha = 1f),
        bg1 = opaqueTrackFill,
        bg2 = opaqueSurface,
        minRatio = chromeFloor,
    )
    val inactiveOutlineSeed = if (look.chromeProfile == ChromeProfile.TERMINAL_CRT) {
        look.wireframeInactiveBorderColor(colorScheme)
    } else {
        trackOutline
    }
    val resolvedInactiveOutline = ColorContrast.ensureMinContrastAgainstBoth(
        fg = inactiveOutlineSeed.copy(alpha = 1f),
        bg1 = opaqueTrackFill,
        bg2 = opaqueSurface,
        minRatio = chromeFloor,
    )
    return SegmentedBlocksSliderColors(
        filledBlockFill = resolvedActiveFill,
        filledBlockOutline = resolvedActiveFill,
        unfilledBlockFill = opaqueTrackFill,
        unfilledBlockOutline = resolvedInactiveOutline,
    )
}

/**
 * Skin-native styled Material 3 [Slider] keeping identical touch drag, steps, haptics, and
 * TalkBack range semantics while rendering theme-authentic tracks and fader handles across all 17 skins.
 */
fun resolveSkinSliderAlpha(
    enabled: Boolean,
    highContrast: Boolean = false,
): Float = if (enabled) {
    1f
} else if (highContrast) {
    ThemedControlStateTokens.HIGH_CONTRAST_DISABLED_ALPHA
} else {
    ThemedControlStateTokens.DISABLED_ALPHA
}

fun resolveSkinSliderTrackStrokeWidth(
    resolved: ResolvedLook,
    trackStyle: SliderTrackStyle = resolved.sliderTrackStyle,
): Dp = when (trackStyle) {
    SliderTrackStyle.SHARP,
    SliderTrackStyle.CHAMFERED,
    -> resolveSkinControlBorderWidth(resolved)

    SliderTrackStyle.SEGMENTED_BLOCKS -> resolveSegmentedBlockStrokeWidth(resolved)

    SliderTrackStyle.ROUNDED -> resolveRoundedSliderTrackStrokeWidth(resolved)

    SliderTrackStyle.HAIRLINE -> resolveSwissControlBorderWidth(resolved)

    SliderTrackStyle.SEGMENTED_PILLS,
    SliderTrackStyle.TACTILE_GROOVE,
    -> resolved.controlBorderWidth
}

fun resolveInsetSharpSliderBevelStrokeWidth(
    resolved: ResolvedLook,
    highContrast: Boolean = resolved.highContrast,
): Dp = if (highContrast) {
    resolveSkinSliderTrackStrokeWidth(resolved, SliderTrackStyle.SHARP).coerceAtLeast(2.dp)
} else {
    1.dp
}

fun resolveSharpInsetSliderGrooveBevelWidth(
    resolved: ResolvedLook,
    highContrast: Boolean = resolved.highContrast,
    trackHeight: Dp = 6.dp,
): Dp = resolveInsetSharpSliderBevelStrokeWidth(
    resolved = resolved,
    highContrast = highContrast,
).coerceAtMost(trackHeight / 2f)

fun resolveChamferedSliderInactiveStrokeColor(
    controlBorder: Color,
    trackFill: Color,
    highContrast: Boolean = false,
): Color = ColorContrast.ensureMinContrast(
    controlBorder,
    trackFill,
    ColorContrast.chromeFloor(highContrast),
)

data class ArtDecoDiamondSliderThumbGeometry(
    val thumbSide: Dp,
    val thumbRotatedBounds: Dp,
)

fun resolveArtDecoDiamondSliderThumbGeometry(): ArtDecoDiamondSliderThumbGeometry = ArtDecoDiamondSliderThumbGeometry(
    thumbSide = 16.dp,
    thumbRotatedBounds = 23.dp,
)

// Material 3 Slider expands horizontal semantics bounds by 10.dp on each side;
// inset the Slider horizontally so its thumb, track, and semantics bounds stay inside parent bounds.
private val SKIN_SLIDER_HORIZONTAL_INSET = 10.dp

val M3_EXPRESSIVE_SLIDER_HANDLE_RESTING_WIDTH: Dp = 8.dp
val M3_EXPRESSIVE_SLIDER_HANDLE_ACTIVE_WIDTH: Dp = 4.dp
val M3_EXPRESSIVE_SLIDER_HANDLE_HEIGHT: Dp = 26.dp
val M3_EXPRESSIVE_SLIDER_TRACK_GAP_INSET: Dp = 4.dp
val M3_EXPRESSIVE_SLIDER_INDICATOR_DOT_RADIUS: Dp = 1.5.dp

fun resolveM3ExpressiveSliderHandleWidth(
    enabled: Boolean,
    isPressed: Boolean,
    isDragged: Boolean,
): Dp = if (enabled && (isPressed || isDragged)) {
    M3_EXPRESSIVE_SLIDER_HANDLE_ACTIVE_WIDTH
} else {
    M3_EXPRESSIVE_SLIDER_HANDLE_RESTING_WIDTH
}

@Composable
private fun rememberM3ExpressiveSliderHandleWidth(
    enabled: Boolean,
    isPressed: Boolean,
    isDragged: Boolean,
): Dp {
    val motion = rememberEffectiveLinkpointMotion()
    val handleSpec = remember(motion) { motion.pressSpec<Dp>() }
    val targetWidth = resolveM3ExpressiveSliderHandleWidth(
        enabled = enabled,
        isPressed = isPressed,
        isDragged = isDragged,
    )
    val animatedWidth by animateDpAsState(
        targetValue = targetWidth,
        animationSpec = handleSpec,
        label = "skin_slider_m3_expressive_handle_width",
    )
    return if (motion.isMotionCollapsed) targetWidth else animatedWidth
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SkinSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    steps: Int = 0,
    enabled: Boolean = true,
    onValueChangeFinished: (() -> Unit)? = null,
    interactionSource: MutableInteractionSource = remember { MutableInteractionSource() },
) {
    val resolved = LocalLinkpointLook.current
    val profile = resolved.controlProfile
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val glassEnabled = LocalGlassEffectsEnabled.current
    val highContrast = LocalHighContrastEnabled.current || resolved.highContrast
    val stateTokens = rememberThemedControlStateTokens()
    val useLcarsThumbPalette = profile.sliderThumbStyle == SliderThumbStyle.LCARS_PILL
    val useLcarsTrackPalette = resolved.sliderTrackStyle == SliderTrackStyle.SEGMENTED_PILLS && useLcarsThumbPalette
    val lcarsSliderColors = if (useLcarsThumbPalette || useLcarsTrackPalette) {
        resolveLcarsSliderColors(
            look = resolved,
            colorScheme = cs,
            trackFill = lp.trackFill,
            trackOutline = lp.trackOutline,
            stateTokens = stateTokens,
            enabled = enabled,
            highContrast = highContrast,
        )
    } else {
        null
    }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val isPressed by interactionSource.collectIsPressedAsState()
    val isDragged by interactionSource.collectIsDraggedAsState()
    val m3ExpressiveHandleWidth = rememberM3ExpressiveSliderHandleWidth(
        enabled = enabled,
        isPressed = isPressed,
        isDragged = isDragged,
    )
    val chamferPath = remember { Path() }
    val bevelTopLeftPath = remember { Path() }
    val bevelBottomRightPath = remember { Path() }

    val sliderRipple = remember { ripple() }
    CompositionLocalProvider(LocalIndication provides sliderRipple) {
        // ui-audio-primitive: SkinSlider wraps Material3 Slider for audio-aware ThemedSlider callers
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = valueRange,
            steps = steps,
            onValueChangeFinished = onValueChangeFinished,
            enabled = enabled,
            interactionSource = interactionSource,
            modifier = modifier
                .defaultMinSize(minHeight = 48.dp)
                .padding(horizontal = SKIN_SLIDER_HORIZONTAL_INSET)
                .hoverable(interactionSource = interactionSource, enabled = enabled)
                .themedPointerHoverIcon(enabled = enabled, icon = PointerIcon.Hand),
            thumb = {
                SkinSliderThumb(
                    resolved = resolved,
                    stateTokens = stateTokens,
                    usePillThumbPalette = useLcarsThumbPalette,
                    pillThumbFill = lcarsSliderColors?.thumbFill,
                    pillThumbBorder = lcarsSliderColors?.thumbBorder,
                    enabled = enabled,
                    highContrast = highContrast,
                    glassEnabled = glassEnabled,
                    isHovered = isHovered,
                    isPressed = isPressed,
                    isDragged = isDragged,
                    m3ExpressiveHandleWidth = m3ExpressiveHandleWidth,
                    interactionSource = interactionSource,
                )
            },
            track = { state ->
                val span = state.valueRange.endInclusive - state.valueRange.start
                val frac = if (span > 0f) ((state.value - state.valueRange.start) / span).coerceIn(0f, 1f) else 0f
                Canvas(
                    modifier = Modifier
                        .testTag("skin_slider_track")
                        .then(
                            if (useLcarsTrackPalette) {
                                Modifier
                            } else {
                                Modifier.themedEnabledState(enabled, stateTokens.disabledAlpha)
                            },
                        )
                        .fillMaxWidth()
                        .height(14.dp),
                ) {
                    val centerY = size.height / 2f
                    val isRtl = layoutDirection == LayoutDirection.Rtl
                    when (resolved.sliderTrackStyle) {
                        SliderTrackStyle.SEGMENTED_BLOCKS -> {
                            val blocks = 12
                            val gap = 3.dp.toPx()
                            val blockW = ((size.width - gap * (blocks - 1)) / blocks).coerceAtLeast(2f)
                            val blockH = 8.dp.toPx()
                            val cornerRadiusPx = resolveSegmentedBlockCornerRadius(resolved)
                                .toPx()
                                .coerceAtMost(blockH / 2f)
                            val blockStrokePx = resolveSegmentedBlockStrokeWidth(resolved).toPx()
                            val insetStroke = blockStrokePx.coerceAtMost(minOf(blockW, blockH))
                            val filled = (frac * blocks).toInt().coerceIn(0, blocks)
                            val segmentedColors = resolveSegmentedBlocksSliderColors(
                                look = resolved,
                                colorScheme = cs,
                                trackFill = lp.trackFill,
                                trackOutline = lp.trackOutline,
                                highContrast = highContrast,
                            )
                            for (i in 0 until blocks) {
                                val x = resolveSliderSegmentStartX(
                                    trackWidthPx = size.width,
                                    segmentIndex = i,
                                    segmentWidthPx = blockW,
                                    gapPx = gap,
                                    isRtl = isRtl,
                                )
                                val top = centerY - blockH / 2f
                                val topLeft = Offset(x, top)
                                val blockSize = Size(blockW, blockH)
                                val fillColor = if (i < filled) {
                                    segmentedColors.filledBlockFill
                                } else {
                                    segmentedColors.unfilledBlockFill
                                }
                                val outlineColor = if (i < filled) {
                                    segmentedColors.filledBlockOutline
                                } else {
                                    segmentedColors.unfilledBlockOutline
                                }
                                if (cornerRadiusPx > 0f) {
                                    val cornerRadius = CornerRadius(cornerRadiusPx, cornerRadiusPx)
                                    drawRoundRect(
                                        color = fillColor,
                                        topLeft = topLeft,
                                        size = blockSize,
                                        cornerRadius = cornerRadius,
                                    )
                                    if (insetStroke > 0f) {
                                        drawRoundRect(
                                            color = outlineColor,
                                            topLeft = Offset(x + insetStroke / 2f, top + insetStroke / 2f),
                                            size = Size(
                                                (blockW - insetStroke).coerceAtLeast(0f),
                                                (blockH - insetStroke).coerceAtLeast(0f),
                                            ),
                                            cornerRadius = CornerRadius(
                                                (cornerRadiusPx - insetStroke / 2f).coerceAtLeast(0f),
                                                (cornerRadiusPx - insetStroke / 2f).coerceAtLeast(0f),
                                            ),
                                            style = Stroke(width = insetStroke),
                                        )
                                    }
                                } else {
                                    drawRect(
                                        color = fillColor,
                                        topLeft = topLeft,
                                        size = blockSize,
                                    )
                                    if (insetStroke > 0f) {
                                        drawRect(
                                            color = outlineColor,
                                            topLeft = Offset(x + insetStroke / 2f, top + insetStroke / 2f),
                                            size = Size(
                                                (blockW - insetStroke).coerceAtLeast(0f),
                                                (blockH - insetStroke).coerceAtLeast(0f),
                                            ),
                                            style = Stroke(width = insetStroke),
                                        )
                                    }
                                }
                            }
                        }

                        SliderTrackStyle.SEGMENTED_PILLS -> {
                            // 10 discrete pill-shaped fader segments: LCARS uses LCARS palette/tokens;
                            // non-LCARS packs (e.g. Orbital HUD) use WCAG-checked theme colors and neutral pill dimensions.
                            val pillColors = if (useLcarsTrackPalette) {
                                lcarsSliderColors?.let { lcarsColors ->
                                    SegmentedPillSliderTrackColors(
                                        filledSegmentFill = lcarsColors.filledSegmentFill,
                                        unfilledSegmentFill = lcarsColors.unfilledSegmentFill,
                                        unfilledSegmentOutline = lcarsColors.unfilledSegmentOutline,
                                    )
                                }
                            } else {
                                resolveSegmentedPillSliderTrackColors(
                                    look = resolved,
                                    colorScheme = cs,
                                    trackFill = lp.trackFill,
                                    trackOutline = lp.trackOutline,
                                    highContrast = highContrast,
                                )
                            }
                            if (pillColors != null) {
                                val pillDimensions = resolveSegmentedPillSliderDimensions(
                                    look = resolved,
                                    useLcarsDimensions = useLcarsTrackPalette,
                                )
                                val geometry = resolveSegmentedPillTrackGeometry(
                                    trackWidthPx = size.width,
                                    trackHeightPx = size.height,
                                    segments = 10,
                                    nominalGapPx = pillDimensions.segmentGap.toPx(),
                                    nominalHeightPx = pillDimensions.segmentHeight.toPx(),
                                    fraction = frac,
                                    isRtl = isRtl,
                                )
                                if (geometry != null) {
                                    val pillStrokePx = resolved.controlBorderWidth.toPx()
                                    val r = CornerRadius(geometry.segmentHeightPx / 2f, geometry.segmentHeightPx / 2f)
                                    val top = centerY - geometry.segmentHeightPx / 2f
                                    for (i in 0 until geometry.segments) {
                                        val x = geometry.leftPxFor(i)
                                        val isFilled = geometry.isFilled(i)
                                        drawRoundRect(
                                            color = if (isFilled) {
                                                pillColors.filledSegmentFill
                                            } else {
                                                pillColors.unfilledSegmentFill
                                            },
                                            topLeft = Offset(x, top),
                                            size = Size(geometry.segmentWidthPx, geometry.segmentHeightPx),
                                            cornerRadius = r,
                                        )
                                        if (!isFilled) {
                                            val insetStroke = pillStrokePx.coerceAtMost(
                                                minOf(geometry.segmentWidthPx, geometry.segmentHeightPx),
                                            )
                                            if (insetStroke > 0f) {
                                                drawRoundRect(
                                                    color = pillColors.unfilledSegmentOutline,
                                                    topLeft = Offset(x + insetStroke / 2f, top + insetStroke / 2f),
                                                    size = Size(
                                                        (geometry.segmentWidthPx - insetStroke).coerceAtLeast(0f),
                                                        (geometry.segmentHeightPx - insetStroke).coerceAtLeast(0f),
                                                    ),
                                                    cornerRadius = CornerRadius(
                                                        (r.x - insetStroke / 2f).coerceAtLeast(0f),
                                                        (r.y - insetStroke / 2f).coerceAtLeast(0f),
                                                    ),
                                                    style = Stroke(width = insetStroke),
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        SliderTrackStyle.HAIRLINE -> {
                            val hairlineColors = resolveHairlineSliderTrackColors(resolved)
                            val h = resolveHairlineSliderTrackHeight(highContrast).toPx().coerceAtMost(size.height)
                            val activeWidth = resolveSliderActiveFillWidth(size.width, frac)
                            val activeStartX = resolveSliderActiveFillStartX(size.width, activeWidth, isRtl)
                            drawRect(
                                color = hairlineColors.trackColor,
                                topLeft = Offset(0f, centerY - h / 2f),
                                size = Size(size.width, h),
                            )
                            drawRect(
                                color = hairlineColors.activeTrackColor,
                                topLeft = Offset(activeStartX, centerY - h / 2f),
                                size = Size(activeWidth, h),
                            )
                            // Swiss end-rule ticks
                            val tickStrokePx = resolveSwissControlBorderWidth(resolved).toPx()
                            val tickH = 8.dp.toPx()
                            drawLine(
                                color = hairlineColors.endTickColor,
                                start = Offset(tickStrokePx / 2f, centerY - tickH / 2f),
                                end = Offset(tickStrokePx / 2f, centerY + tickH / 2f),
                                strokeWidth = tickStrokePx,
                            )
                            drawLine(
                                color = hairlineColors.endTickColor,
                                start = Offset(size.width - tickStrokePx / 2f, centerY - tickH / 2f),
                                end = Offset(size.width - tickStrokePx / 2f, centerY + tickH / 2f),
                                strokeWidth = tickStrokePx,
                            )
                        }

                        SliderTrackStyle.SHARP -> {
                            drawSharpSliderTrack(
                                resolved = resolved,
                                colorScheme = cs,
                                trackFill = lp.trackFill,
                                trackOutline = lp.trackOutline,
                                isLight = lp.isLight,
                                specularHighlight = lp.specularHighlight,
                                highContrast = highContrast,
                                centerY = centerY,
                                frac = frac,
                                isRtl = isRtl,
                                bevelTopLeftPath = bevelTopLeftPath,
                                bevelBottomRightPath = bevelBottomRightPath,
                            )
                        }

                        SliderTrackStyle.TACTILE_GROOVE -> {
                            val h = 9.dp.toPx()
                            val r = CornerRadius(h / 2f, h / 2f)
                            val grooveStrokePx = (
                                if (highContrast) {
                                    resolved.controlBorderWidth.coerceAtLeast(2.dp)
                                } else {
                                    resolved.controlBorderWidth
                                }
                                ).toPx()
                            val grooveLighting = resolveSkeuomorphRecessedLighting(
                                isLight = lp.isLight,
                                scrim = cs.scrim,
                                surfaceContainerLowest = cs.surfaceContainerLowest,
                                specularHighlight = lp.specularHighlight,
                                highContrast = highContrast,
                                enabled = enabled,
                            )
                            val activeWidth = resolveSliderActiveFillWidth(size.width, frac)
                            val activeStartX = resolveSliderActiveFillStartX(size.width, activeWidth, isRtl)
                            drawRoundRect(
                                color = lp.trackFill,
                                topLeft = Offset(0f, centerY - h / 2f),
                                size = Size(size.width, h),
                                cornerRadius = r,
                            )
                            drawRoundRect(
                                color = cs.primary,
                                topLeft = Offset(activeStartX, centerY - h / 2f),
                                size = Size(activeWidth, h),
                                cornerRadius = r,
                            )
                            // Top-lit recessed groove: dark top inner shadow + subtle bottom catchlight
                            if (!highContrast && size.width > h) {
                                val innerShadowStrokePx = 1.dp.toPx()
                                val startX = h / 2f
                                val endX = size.width - h / 2f
                                drawLine(
                                    color = grooveLighting.topShadowColor,
                                    start = Offset(startX, centerY - h / 2f + innerShadowStrokePx),
                                    end = Offset(endX, centerY - h / 2f + innerShadowStrokePx),
                                    strokeWidth = innerShadowStrokePx,
                                )
                                drawLine(
                                    color = grooveLighting.bottomCatchlightColor,
                                    start = Offset(startX, centerY + h / 2f - innerShadowStrokePx),
                                    end = Offset(endX, centerY + h / 2f - innerShadowStrokePx),
                                    strokeWidth = innerShadowStrokePx,
                                )
                            }
                            drawRoundRect(
                                color = lp.trackOutline,
                                topLeft = Offset(grooveStrokePx / 2f, centerY - h / 2f + grooveStrokePx / 2f),
                                size = Size((size.width - grooveStrokePx).coerceAtLeast(1f), (h - grooveStrokePx).coerceAtLeast(1f)),
                                cornerRadius = r,
                                style = Stroke(width = grooveStrokePx),
                            )
                        }

                        SliderTrackStyle.CHAMFERED -> {
                            val segments = 10
                            val gap = 3.dp.toPx()
                            val segW = ((size.width - gap * (segments - 1)) / segments).coerceAtLeast(3f)
                            val segH = 7.dp.toPx()
                            val cut = 2.dp.toPx().coerceAtMost(minOf(segW, segH) / 2f).coerceAtLeast(0f)
                            val filled = (frac * segments).toInt().coerceIn(0, segments)
                            val top = centerY - segH / 2f
                            val bottom = top + segH
                            val chamferStrokePx = resolveSkinSliderTrackStrokeWidth(resolved, SliderTrackStyle.CHAMFERED).toPx()
                            for (i in 0 until segments) {
                                val left = resolveSliderSegmentStartX(
                                    trackWidthPx = size.width,
                                    segmentIndex = i,
                                    segmentWidthPx = segW,
                                    gapPx = gap,
                                    isRtl = isRtl,
                                )
                                val right = left + segW
                                chamferPath.rewind()
                                chamferPath.moveTo(left + cut, top)
                                chamferPath.lineTo(right - cut, top)
                                chamferPath.lineTo(right, top + cut)
                                chamferPath.lineTo(right, bottom - cut)
                                chamferPath.lineTo(right - cut, bottom)
                                chamferPath.lineTo(left + cut, bottom)
                                chamferPath.lineTo(left, bottom - cut)
                                chamferPath.lineTo(left, top + cut)
                                chamferPath.close()
                                drawPath(
                                    path = chamferPath,
                                    color = if (i < filled) cs.primary else lp.trackFill,
                                )
                                drawPath(
                                    path = chamferPath,
                                    color = if (i < filled) cs.primary else stateTokens.sliderUnfilledSegmentBorderColor,
                                    style = Stroke(width = chamferStrokePx),
                                )
                            }
                        }

                        SliderTrackStyle.ROUNDED -> {
                            val h = resolveRoundedSliderTrackHeight(profile.sliderThumbStyle).toPx()
                            val r = CornerRadius(h / 2f, h / 2f)
                            val trackTop = centerY - h / 2f
                            val roundedStroke = resolveRoundedSliderTrackStrokeWidth(resolved).toPx()
                            if (profile.sliderThumbStyle == SliderThumbStyle.M3_EXPRESSIVE_BAR) {
                                val splitGeometry = resolveSplitSliderTrackGeometry(
                                    trackWidthPx = size.width,
                                    fraction = frac,
                                    handleWidthPx = m3ExpressiveHandleWidth.toPx(),
                                    gapInsetPx = M3_EXPRESSIVE_SLIDER_TRACK_GAP_INSET.toPx(),
                                    isRtl = isRtl,
                                )
                                fun drawRoundedSegment(segment: SliderTrackSegmentBounds, fillColor: Color) {
                                    if (!segment.isVisible) return
                                    val segRadius = minOf(r.x, segment.width / 2f)
                                    val segCorner = CornerRadius(segRadius, segRadius)
                                    drawRoundRect(
                                        color = fillColor,
                                        topLeft = Offset(segment.startX, trackTop),
                                        size = Size(segment.width, h),
                                        cornerRadius = segCorner,
                                    )
                                    val segStroke = roundedStroke.coerceAtMost(minOf(segment.width, h))
                                    if (segStroke > 0f) {
                                        drawRoundRect(
                                            color = lp.trackOutline,
                                            topLeft = Offset(segment.startX + segStroke / 2f, trackTop + segStroke / 2f),
                                            size = Size(
                                                (segment.width - segStroke).coerceAtLeast(0f),
                                                (h - segStroke).coerceAtLeast(0f),
                                            ),
                                            cornerRadius = CornerRadius(
                                                (segRadius - segStroke / 2f).coerceAtLeast(0f),
                                                (segRadius - segStroke / 2f).coerceAtLeast(0f),
                                            ),
                                            style = Stroke(width = segStroke),
                                        )
                                    }
                                }
                                drawRoundedSegment(splitGeometry.inactiveSegment, lp.trackFill)
                                drawRoundedSegment(splitGeometry.activeSegment, cs.primary)
                                drawM3ExpressiveSliderTrackIndicators(h, centerY, roundedStroke, steps, splitGeometry, isRtl, cs, lp.trackFill, highContrast)
                            } else {
                                val activeWidth = resolveSliderActiveFillWidth(size.width, frac)
                                val activeStartX = resolveSliderActiveFillStartX(size.width, activeWidth, isRtl)
                                drawRoundRect(
                                    color = lp.trackFill,
                                    topLeft = Offset(0f, trackTop),
                                    size = Size(size.width, h),
                                    cornerRadius = r,
                                )
                                drawRoundRect(
                                    color = cs.primary,
                                    topLeft = Offset(activeStartX, trackTop),
                                    size = Size(activeWidth, h),
                                    cornerRadius = r,
                                )
                                val clampedStroke = roundedStroke.coerceAtMost(minOf(size.width, h))
                                if (clampedStroke > 0f) {
                                    drawRoundRect(
                                        color = lp.trackOutline,
                                        topLeft = Offset(clampedStroke / 2f, trackTop + clampedStroke / 2f),
                                        size = Size((size.width - clampedStroke).coerceAtLeast(0f), (h - clampedStroke).coerceAtLeast(0f)),
                                        cornerRadius = CornerRadius(
                                            (r.x - clampedStroke / 2f).coerceAtLeast(0f),
                                            (r.y - clampedStroke / 2f).coerceAtLeast(0f),
                                        ),
                                        style = Stroke(width = clampedStroke),
                                    )
                                }
                            }
                        }
                    }
                }
            },
        )
    }
}

@Composable
private fun SkinSliderThumb(
    resolved: ResolvedLook,
    stateTokens: ThemedControlStateTokens,
    usePillThumbPalette: Boolean,
    pillThumbFill: Color?,
    pillThumbBorder: Color?,
    enabled: Boolean,
    highContrast: Boolean,
    glassEnabled: Boolean,
    isHovered: Boolean,
    isPressed: Boolean,
    isDragged: Boolean,
    m3ExpressiveHandleWidth: Dp,
    interactionSource: MutableInteractionSource,
) {
    val profile = resolved.controlProfile
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    Box(
        modifier = Modifier
            .testTag("skin_slider_thumb_overlay")
            .then(
                if (usePillThumbPalette) {
                    Modifier
                } else {
                    Modifier.themedEnabledState(enabled, stateTokens.disabledAlpha)
                },
            )
            .themedInteractiveStateOverlay(
                tokens = stateTokens,
                shape = resolved.controlThumbShape,
                enabled = enabled,
                hovered = isHovered,
                pressed = isPressed,
                dragged = isDragged,
                borderWidth = resolved.controlBorderWidth,
                drawBorder = resolved.shouldDrawInteractiveBorder(),
            ),
    ) {
        when (profile.sliderThumbStyle) {
            SliderThumbStyle.TERMINAL_BLOCK -> {
                val shape = resolved.controlThumbShape
                val thumbBorderColor = resolveTerminalSliderThumbBorderColor(resolved, cs)
                Box(
                    modifier = Modifier
                        .size(width = 12.dp, height = 20.dp)
                        .linkpointFocusRing(interactionSource = interactionSource, shape = shape)
                        .background(cs.primary, shape)
                        .border(resolved.controlBorderWidth, thumbBorderColor, shape)
                        .testTag("skin_slider_thumb_terminal"),
                )
            }

            SliderThumbStyle.METRO_BAR -> {
                Box(
                    modifier = Modifier
                        .size(width = 10.dp, height = 22.dp)
                        .linkpointFocusRing(interactionSource = interactionSource, shape = RectangleShape)
                        .background(cs.onSurface, RectangleShape),
                )
            }

            SliderThumbStyle.LCARS_PILL -> {
                val shape = resolved.controlThumbShape
                Box(
                    modifier = Modifier
                        .size(width = 16.dp, height = 20.dp)
                        .linkpointFocusRing(interactionSource = interactionSource, shape = shape)
                        .clip(shape)
                        .background(requireNotNull(pillThumbFill))
                        .border(resolved.controlBorderWidth, requireNotNull(pillThumbBorder), shape)
                        .testTag("skin_slider_thumb_lcars"),
                )
            }

            SliderThumbStyle.STARGATE_CHAMFER -> {
                val shape = ChamferedCornerShape(3.dp)
                val stargateThumbColors = resolveStargateSliderThumbColors(
                    colorScheme = cs,
                    chromeFloor = resolved.chromeFloor,
                )
                Box(
                    modifier = Modifier
                        .size(width = 14.dp, height = 20.dp)
                        .linkpointFocusRing(interactionSource = interactionSource, shape = shape)
                        .clip(shape)
                        .background(stargateThumbColors.fill)
                        .border(resolveSkinControlBorderWidth(resolved), stargateThumbColors.border, shape)
                        .testTag("skin_slider_thumb_stargate"),
                )
            }

            SliderThumbStyle.WINAMP_FADER -> {
                val retroBevel = resolveWinampNativeBevel(resolved)
                val thumbPolarity = resolveRetroBevelPolarity(pressed = enabled && (isPressed || isDragged))
                val gripColor = resolveWinampFaderGripColor(
                    colorScheme = cs,
                    chromeFloor = resolved.chromeFloor,
                )
                // Beveled horizontal EQ fader knob with center grip line
                Box(
                    modifier = Modifier
                        .size(width = 14.dp, height = 22.dp)
                        .linkpointFocusRing(interactionSource = interactionSource, shape = RectangleShape)
                        .retroBevelChrome(
                            tokens = retroBevel,
                            polarity = thumbPolarity,
                        )
                        .background(cs.surfaceContainerHighest)
                        .testTag("skin_slider_thumb_winamp"),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .width(2.dp)
                            .height(10.dp)
                            .background(gripColor),
                    )
                }
            }

            SliderThumbStyle.WIN95_BEVEL -> {
                val retroBevel = resolveWin95NativeBevel(resolved)
                val thumbPolarity = resolveRetroBevelPolarity(pressed = isPressed || isDragged)
                Box(
                    modifier = Modifier
                        .size(width = 12.dp, height = 22.dp)
                        .linkpointFocusRing(interactionSource = interactionSource, shape = RectangleShape)
                        .retroBevelChrome(
                            tokens = retroBevel,
                            polarity = thumbPolarity,
                            compact = true,
                        )
                        .background(cs.surfaceContainer)
                        .testTag("skin_slider_thumb_win95"),
                )
            }

            SliderThumbStyle.AQUA_ORB -> {
                val orbColors = resolveMacAquaSliderOrbColors(
                    colorScheme = cs,
                    specularHighlight = lp.specularHighlight,
                    policy = MacAquaAccessibilityPolicy.from(resolved, glassEnabled = glassEnabled),
                )
                Box(
                    modifier = Modifier
                        .size(20.dp)
                        .linkpointFocusRing(interactionSource = interactionSource, shape = CircleShape)
                        .clip(CircleShape)
                        .macAquaGel(
                            base = orbColors.orbGel.base,
                            highlight = orbColors.orbGel.highlight,
                            cornerRadius = orbColors.orbGel.cornerRadius,
                        )
                        .border(resolveSkinControlBorderWidth(resolved), orbColors.border, CircleShape)
                        .testTag("skin_slider_thumb_aqua"),
                )
            }

            SliderThumbStyle.FROSTED_GLASS -> {
                val inFrostedHost = LocalFrostedBackdropHost.current
                val colors = resolveFrostedNativeSliderThumbColors(
                    look = resolved,
                    colorScheme = cs,
                    highlight = lp.specularHighlight,
                    themeIsLight = lp.isLight,
                    glassEnabled = glassEnabled,
                    inFrostedHost = inFrostedHost,
                )
                val thumbSurfaceModifier = if (colors.useLiquidGlassSurface) {
                    Modifier
                        .clip(CircleShape)
                        .liquidGlassSurface(
                            tint = colors.thumbTint,
                            accent = cs.primary,
                            highlight = lp.specularHighlight,
                            cornerRadius = 11.dp,
                            isLight = colors.thumbIsLight,
                            refractionStrength = FROSTED_NATIVE_CONTROL_REFRACTION,
                            glassEnabled = true,
                            borderColor = colors.thumbBorder,
                            overlayColor = colors.overlayColor,
                            overlayOpacity = colors.overlayOpacity,
                            overlayBlendMode = colors.overlayBlendMode,
                        )
                } else {
                    Modifier
                        .clip(resolved.controlThumbShape)
                        .background(colors.thumbTint)
                        .border(resolveSkinControlBorderWidth(resolved, 1.5.dp), colors.thumbBorder, resolved.controlThumbShape)
                }
                Box(
                    modifier = Modifier
                        .size(22.dp)
                        .linkpointFocusRing(interactionSource = interactionSource, shape = resolved.controlThumbShape)
                        .then(thumbSurfaceModifier)
                        .testTag(if (glassEnabled) "skin_slider_thumb_frosted_glass" else "skin_slider_thumb_frosted_glass_solid"),
                )
            }

            SliderThumbStyle.XMB_ORB -> {
                val colors = resolveXmbSliderOrbColors(resolved)
                Box(
                    modifier = Modifier
                        .size(16.dp)
                        .linkpointFocusRing(interactionSource = interactionSource, shape = resolved.controlThumbShape)
                        .clip(resolved.controlThumbShape)
                        .background(colors.fill)
                        .border(resolveSkinControlBorderWidth(resolved, 1.5.dp), colors.border, resolved.controlThumbShape)
                        .testTag("skin_slider_thumb_xmb"),
                )
            }

            SliderThumbStyle.ART_DECO_DIAMOND -> {
                val geometry = resolveArtDecoDiamondSliderThumbGeometry()
                Box(
                    modifier = Modifier
                        .size(geometry.thumbRotatedBounds)
                        .linkpointFocusRing(interactionSource = interactionSource, shape = resolved.controlThumbShape)
                        .testTag("skin_slider_thumb_artdeco"),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .size(geometry.thumbSide)
                            .rotate(45f)
                            .background(resolved.controlTrackOn)
                            .border(resolveSkinControlBorderWidth(resolved, 1.5.dp), resolved.controlThumbOn),
                    )
                }
            }

            SliderThumbStyle.EDITORIAL_MARKER -> {
                val shape = resolved.controlThumbShape
                Box(
                    modifier = Modifier
                        .size(width = 12.dp, height = 20.dp)
                        .linkpointFocusRing(interactionSource = interactionSource, shape = shape)
                        .clip(shape)
                        .background(cs.onSurface)
                        .border(resolved.controlBorderWidth, cs.surface, shape),
                )
            }

            SliderThumbStyle.M3_EXPRESSIVE_BAR -> {
                Box(
                    modifier = Modifier
                        .size(width = m3ExpressiveHandleWidth, height = M3_EXPRESSIVE_SLIDER_HANDLE_HEIGHT)
                        .linkpointFocusRing(interactionSource = interactionSource, shape = resolved.controlThumbShape)
                        .clip(resolved.controlThumbShape)
                        .background(resolved.controlTrackOn)
                        .testTag("skin_slider_thumb_m3_expressive"),
                )
            }

            SliderThumbStyle.SWISS_BAR -> {
                Box(
                    modifier = Modifier
                        .size(width = 10.dp, height = 20.dp)
                        .linkpointFocusRing(interactionSource = interactionSource, shape = resolved.controlThumbShape)
                        .clip(resolved.controlThumbShape)
                        .background(resolved.controlTrackOn)
                        .border(
                            resolveSwissControlBorderWidth(resolved),
                            resolved.controlBorder,
                            resolved.controlThumbShape,
                        ),
                )
            }

            SliderThumbStyle.BRUTALIST_BLOCK -> {
                Box(
                    modifier = Modifier
                        .size(width = 12.dp, height = 22.dp)
                        .linkpointFocusRing(interactionSource = interactionSource, shape = resolved.controlThumbShape)
                        .clip(resolved.controlThumbShape)
                        .background(resolved.controlTrackOn)
                        .border(resolveBrutalistControlBorderWidth(resolved), resolved.controlBorder, resolved.controlThumbShape),
                )
            }

            SliderThumbStyle.SKEUOMORPH_KNOB -> {
                val knobBorderWidth = if (highContrast) {
                    resolved.controlBorderWidth.coerceAtLeast(2.dp)
                } else {
                    resolved.controlBorderWidth.coerceAtLeast(1.25.dp)
                }
                val knobHighlight = resolveSkeuomorphHighlightColor(
                    isLight = lp.isLight,
                    surfaceContainerLowest = cs.surfaceContainerLowest,
                    specularHighlight = lp.specularHighlight,
                )
                Box(
                    modifier = Modifier
                        .size(20.dp)
                        .linkpointFocusRing(interactionSource = interactionSource, shape = resolved.controlThumbShape)
                        .then(
                            if (highContrast) {
                                Modifier
                            } else {
                                Modifier.shadow(
                                    elevation = if (enabled) 3.dp else 0.5.dp,
                                    shape = resolved.controlThumbShape,
                                    ambientColor = cs.scrim,
                                    spotColor = cs.scrim,
                                    clip = false,
                                )
                            },
                        )
                        .clip(resolved.controlThumbShape)
                        .then(
                            if (highContrast) {
                                Modifier.background(cs.surfaceContainerHigh)
                            } else {
                                Modifier.background(
                                    Brush.verticalGradient(
                                        listOf(knobHighlight, cs.surfaceContainerHigh),
                                    ),
                                )
                            },
                        )
                        .border(knobBorderWidth, resolved.controlTrackOn, resolved.controlThumbShape)
                        .testTag("skin_slider_thumb_skeuomorph"),
                )
            }

            SliderThumbStyle.CYBERPUNK_HUD -> {
                val thumbColors = resolveCyberpunkSliderThumbColors(resolved)
                Box(
                    modifier = Modifier
                        .size(width = 14.dp, height = 20.dp)
                        .linkpointFocusRing(interactionSource = interactionSource, shape = resolved.controlThumbShape)
                        .clip(resolved.controlThumbShape)
                        .background(thumbColors.fill)
                        .border(thumbColors.borderWidth, thumbColors.border, resolved.controlThumbShape)
                        .testTag("skin_slider_thumb_cyberpunk"),
                )
            }

            SliderThumbStyle.ORBITAL_BEACON -> {
                val colors = resolveOrbitalSliderThumbColors(
                    resolved = resolved,
                    specularHighlight = lp.specularHighlight,
                    activeTrack = cs.primary,
                )
                Box(
                    modifier = Modifier
                        .size(18.dp)
                        .linkpointFocusRing(interactionSource = interactionSource, shape = resolved.controlThumbShape)
                        .clip(resolved.controlThumbShape)
                        .background(colors.fill)
                        .border(resolveSkinControlBorderWidth(resolved, 1.5.dp), colors.border, resolved.controlThumbShape)
                        .testTag("skin_slider_thumb_orbital"),
                )
            }

            SliderThumbStyle.COMPACT_DOT -> {
                Box(
                    modifier = Modifier
                        .size(15.dp)
                        .linkpointFocusRing(interactionSource = interactionSource, shape = resolved.controlThumbShape)
                        .clip(resolved.controlThumbShape)
                        .background(resolved.controlTrackOn)
                        .border(resolved.controlBorderWidth.coerceAtLeast(1.25.dp), resolved.controlThumbOn, resolved.controlThumbShape)
                        .testTag("skin_slider_thumb_compact"),
                )
            }

            SliderThumbStyle.DOCK_ORB -> {
                Box(
                    modifier = Modifier
                        .size(18.dp)
                        .linkpointFocusRing(interactionSource = interactionSource, shape = resolved.controlThumbShape)
                        .clip(resolved.controlThumbShape)
                        .background(resolved.controlTrackOn)
                        .border(resolved.controlBorderWidth.coerceAtLeast(1.5.dp), resolved.controlThumbOn, resolved.controlThumbShape)
                        .testTag("skin_slider_thumb_polished"),
                )
            }
        }
    }
}

fun resolveSliderActiveFillWidth(
    trackWidthPx: Float,
    fraction: Float,
): Float {
    if (!trackWidthPx.isFinite() || trackWidthPx <= 0f) return 0f
    val clampedFraction = if (fraction.isFinite()) fraction.coerceIn(0f, 1f) else 0f
    return (trackWidthPx * clampedFraction).coerceIn(0f, trackWidthPx)
}

fun resolveSliderActiveFillStartX(
    trackWidthPx: Float,
    activeWidthPx: Float,
    isRtl: Boolean,
): Float {
    if (!trackWidthPx.isFinite() || trackWidthPx <= 0f) return 0f
    val clampedActive = if (activeWidthPx.isFinite()) activeWidthPx.coerceIn(0f, trackWidthPx) else 0f
    return if (isRtl) (trackWidthPx - clampedActive).coerceIn(0f, trackWidthPx) else 0f
}

@Immutable
data class SliderTrackSegmentBounds(
    val startX: Float,
    val width: Float,
) {
    val endX: Float
        get() = startX + width

    val isVisible: Boolean
        get() = width > 0f
}

@Immutable
data class SplitSliderTrackGeometry(
    val activeSegment: SliderTrackSegmentBounds,
    val inactiveSegment: SliderTrackSegmentBounds,
    val thumbCenterX: Float,
    val gapStartX: Float,
    val gapEndX: Float,
)

fun resolveSplitSliderTrackGeometry(
    trackWidthPx: Float,
    fraction: Float,
    handleWidthPx: Float,
    gapInsetPx: Float,
    isRtl: Boolean,
): SplitSliderTrackGeometry {
    if (!trackWidthPx.isFinite() || trackWidthPx <= 0f) {
        val empty = SliderTrackSegmentBounds(startX = 0f, width = 0f)
        return SplitSliderTrackGeometry(
            activeSegment = empty,
            inactiveSegment = empty,
            thumbCenterX = 0f,
            gapStartX = 0f,
            gapEndX = 0f,
        )
    }
    val clampedFraction = if (fraction.isFinite()) fraction.coerceIn(0f, 1f) else 0f
    val safeHandleWidth = if (handleWidthPx.isFinite()) handleWidthPx.coerceAtLeast(0f) else 0f
    val safeGapInset = if (gapInsetPx.isFinite()) gapInsetPx.coerceAtLeast(0f) else 0f
    val halfGap = safeHandleWidth / 2f + safeGapInset
    val thumbCenterX = if (isRtl) {
        (trackWidthPx * (1f - clampedFraction)).coerceIn(0f, trackWidthPx)
    } else {
        (trackWidthPx * clampedFraction).coerceIn(0f, trackWidthPx)
    }
    val gapStartX = (thumbCenterX - halfGap).coerceIn(0f, trackWidthPx)
    val gapEndX = (thumbCenterX + halfGap).coerceIn(0f, trackWidthPx)
    val leftSegment = SliderTrackSegmentBounds(
        startX = 0f,
        width = (gapStartX - 0f).coerceAtLeast(0f),
    )
    val rightSegment = SliderTrackSegmentBounds(
        startX = gapEndX,
        width = (trackWidthPx - gapEndX).coerceAtLeast(0f),
    )
    return if (isRtl) {
        SplitSliderTrackGeometry(
            activeSegment = rightSegment,
            inactiveSegment = leftSegment,
            thumbCenterX = thumbCenterX,
            gapStartX = gapStartX,
            gapEndX = gapEndX,
        )
    } else {
        SplitSliderTrackGeometry(
            activeSegment = leftSegment,
            inactiveSegment = rightSegment,
            thumbCenterX = thumbCenterX,
            gapStartX = gapStartX,
            gapEndX = gapEndX,
        )
    }
}

@Immutable
data class SliderTrackIndicatorDot(
    val centerX: Float,
    val isActive: Boolean,
)

@Immutable
data class SplitSliderTrackIndicators(
    val ticks: List<SliderTrackIndicatorDot>,
    val stopIndicator: SliderTrackIndicatorDot?,
    val dotRadiusPx: Float,
) {
    val isEmpty: Boolean
        get() = ticks.isEmpty() && stopIndicator == null
}

@Immutable
data class M3ExpressiveSliderIndicatorColors(
    val activeTick: Color,
    val inactiveTick: Color,
    val stopIndicator: Color,
)

fun resolveM3ExpressiveSliderIndicatorColors(
    colorScheme: ColorScheme,
    trackFill: Color,
    highContrast: Boolean = false,
): M3ExpressiveSliderIndicatorColors {
    val chromeFloor = ColorContrast.chromeFloor(highContrast)
    val activeTrack = colorScheme.primary.copy(alpha = 1f)
    val inactiveTrack = trackFill.copy(alpha = 1f)
    val activeTick = ColorContrast.ensureMinContrast(
        fg = colorScheme.onPrimary.copy(alpha = 1f),
        bg = activeTrack,
        minRatio = chromeFloor,
    )
    val inactiveTick = ColorContrast.ensureMinContrast(
        fg = colorScheme.primary.copy(alpha = 1f),
        bg = inactiveTrack,
        minRatio = chromeFloor,
    )
    val stopIndicator = ColorContrast.ensureMinContrast(
        fg = colorScheme.primary.copy(alpha = 1f),
        bg = inactiveTrack,
        minRatio = chromeFloor,
    )
    return M3ExpressiveSliderIndicatorColors(
        activeTick = activeTick,
        inactiveTick = inactiveTick,
        stopIndicator = stopIndicator,
    )
}

fun resolveSplitSliderTrackIndicators(
    trackWidthPx: Float,
    trackHeightPx: Float,
    strokeWidthPx: Float,
    steps: Int,
    splitGeometry: SplitSliderTrackGeometry,
    isRtl: Boolean,
    nominalDotRadiusPx: Float,
): SplitSliderTrackIndicators {
    val empty = SplitSliderTrackIndicators(
        ticks = emptyList(),
        stopIndicator = null,
        dotRadiusPx = 0f,
    )
    if (steps < 0) return empty
    if (!trackWidthPx.isFinite() || trackWidthPx <= 0f) return empty
    if (!trackHeightPx.isFinite() || trackHeightPx <= 0f) return empty
    if (!nominalDotRadiusPx.isFinite() || nominalDotRadiusPx <= 0f) return empty
    if (!splitGeometry.gapStartX.isFinite() || !splitGeometry.gapEndX.isFinite()) return empty

    val safeStroke = if (strokeWidthPx.isFinite()) strokeWidthPx.coerceAtLeast(0f) else 0f
    val maxDotRadiusPx = ((trackHeightPx - safeStroke * 2f) / 2f).coerceAtLeast(0f)
    val dotRadiusPx = nominalDotRadiusPx.coerceAtMost(maxDotRadiusPx)
    if (dotRadiusPx <= 0f) return empty

    val endCapInset = trackHeightPx / 2f
    val usableSpan = trackWidthPx - endCapInset * 2f
    if (usableSpan <= 0f) return empty

    fun fitsInSegment(
        centerX: Float,
        segment: SliderTrackSegmentBounds,
    ): Boolean {
        if (!segment.isVisible) return false
        val segStroke = safeStroke.coerceAtMost(minOf(segment.width, trackHeightPx))
        val dotLeft = centerX - dotRadiusPx
        val dotRight = centerX + dotRadiusPx
        if (dotRight >= splitGeometry.gapStartX && dotLeft <= splitGeometry.gapEndX) return false
        return dotLeft >= segment.startX + segStroke && dotRight <= segment.endX - segStroke
    }

    if (steps == 0) {
        val stopCenterX = if (isRtl) endCapInset else trackWidthPx - endCapInset
        val stopDot = if (fitsInSegment(stopCenterX, splitGeometry.inactiveSegment)) {
            SliderTrackIndicatorDot(centerX = stopCenterX, isActive = false)
        } else {
            null
        }
        return SplitSliderTrackIndicators(
            ticks = emptyList(),
            stopIndicator = stopDot,
            dotRadiusPx = dotRadiusPx,
        )
    }

    val intervals = steps.toLong() + 1L
    val stepSpacing = usableSpan / intervals.toFloat()
    if (stepSpacing <= dotRadiusPx * 2f) {
        return SplitSliderTrackIndicators(
            ticks = emptyList(),
            stopIndicator = null,
            dotRadiusPx = dotRadiusPx,
        )
    }

    val ticks = ArrayList<SliderTrackIndicatorDot>(steps + 2)
    for (i in 0..(steps + 1)) {
        val tickFraction = i.toFloat() / intervals.toFloat()
        val centerX = if (isRtl) {
            trackWidthPx - endCapInset - usableSpan * tickFraction
        } else {
            endCapInset + usableSpan * tickFraction
        }
        when {
            fitsInSegment(centerX, splitGeometry.activeSegment) -> {
                ticks.add(SliderTrackIndicatorDot(centerX = centerX, isActive = true))
            }

            fitsInSegment(centerX, splitGeometry.inactiveSegment) -> {
                ticks.add(SliderTrackIndicatorDot(centerX = centerX, isActive = false))
            }
        }
    }
    return SplitSliderTrackIndicators(
        ticks = ticks,
        stopIndicator = null,
        dotRadiusPx = dotRadiusPx,
    )
}

private fun DrawScope.drawSharpSliderTrack(
    resolved: ResolvedLook,
    colorScheme: ColorScheme,
    trackFill: Color,
    trackOutline: Color,
    isLight: Boolean,
    specularHighlight: Color,
    highContrast: Boolean,
    centerY: Float,
    frac: Float,
    isRtl: Boolean,
    bevelTopLeftPath: Path,
    bevelBottomRightPath: Path,
) {
    val profile = resolved.controlProfile
    val h = if (profile.sliderThumbStyle == SliderThumbStyle.BRUTALIST_BLOCK) {
        8.dp.toPx()
    } else {
        6.dp.toPx()
    }
    val insetFill = profile.sliderThumbStyle == SliderThumbStyle.WINAMP_FADER ||
        profile.sliderThumbStyle == SliderThumbStyle.WIN95_BEVEL
    val activeWidth = resolveSliderActiveFillWidth(size.width, frac)
    val activeStartX = resolveSliderActiveFillStartX(size.width, activeWidth, isRtl)
    val activeFillColor = resolveSharpSliderActiveFillColor(
        colorScheme = colorScheme,
        trackFill = trackFill,
        chromeFloor = resolved.chromeFloor,
    )
    drawRect(
        color = trackFill,
        topLeft = Offset(0f, centerY - h / 2f),
        size = Size(size.width, h),
    )
    drawRect(
        color = activeFillColor,
        topLeft = Offset(activeStartX, centerY - h / 2f + if (insetFill) 1f else 0f),
        size = Size(activeWidth, (h - if (insetFill) 2f else 0f).coerceAtLeast(1f)),
    )
    if (insetFill) {
        val top = centerY - h / 2f
        val bevelStrokePx = resolveSharpInsetSliderGrooveBevelWidth(
            resolved = resolved,
            highContrast = highContrast,
        ).toPx()
        val clampedStroke = bevelStrokePx.coerceAtMost(minOf(size.width, h) / 2f)
        if (size.width > 0f && h > 0f && clampedStroke > 0f) {
            val bevelColors = resolveBevel3DColors(
                isLight = isLight,
                specularHighlight = specularHighlight,
                surfaceBright = colorScheme.surfaceBright,
                scrim = colorScheme.scrim,
                hostSurfaces = bevel3DHostSurfaceEnvelope(colorScheme),
                highContrast = highContrast,
            )
            // Sunken 3D beveled groove: dark top and left edges, light bottom and right edges
            translate(top = top) {
                drawMiteredBevelRing(
                    width = size.width,
                    height = h,
                    inset = 0f,
                    thickness = clampedStroke,
                    topLeftColor = bevelColors.outerDark,
                    bottomRightColor = bevelColors.outerLight,
                    topLeftPath = bevelTopLeftPath,
                    bottomRightPath = bevelBottomRightPath,
                )
            }
        }
    } else {
        val sharpStrokePx = resolveSkinSliderTrackStrokeWidth(resolved, SliderTrackStyle.SHARP).toPx()
        drawRect(
            color = if (profile.sliderThumbStyle == SliderThumbStyle.BRUTALIST_BLOCK) {
                resolved.controlBorder
            } else {
                trackOutline
            },
            topLeft = Offset(sharpStrokePx / 2f, centerY - h / 2f + sharpStrokePx / 2f),
            size = Size((size.width - sharpStrokePx).coerceAtLeast(1f), (h - sharpStrokePx).coerceAtLeast(1f)),
            style = Stroke(width = sharpStrokePx),
        )
    }
}

private fun DrawScope.drawM3ExpressiveSliderTrackIndicators(
    trackHeightPx: Float,
    centerY: Float,
    roundedStrokePx: Float,
    steps: Int,
    splitGeometry: SplitSliderTrackGeometry,
    isRtl: Boolean,
    colorScheme: ColorScheme,
    trackFill: Color,
    highContrast: Boolean,
) {
    val indicators = resolveSplitSliderTrackIndicators(
        trackWidthPx = size.width,
        trackHeightPx = trackHeightPx,
        strokeWidthPx = roundedStrokePx,
        steps = steps,
        splitGeometry = splitGeometry,
        isRtl = isRtl,
        nominalDotRadiusPx = M3_EXPRESSIVE_SLIDER_INDICATOR_DOT_RADIUS.toPx(),
    )
    if (!indicators.isEmpty) {
        val indicatorColors = resolveM3ExpressiveSliderIndicatorColors(
            colorScheme = colorScheme,
            trackFill = trackFill,
            highContrast = highContrast,
        )
        for (tick in indicators.ticks) {
            drawCircle(
                color = if (tick.isActive) indicatorColors.activeTick else indicatorColors.inactiveTick,
                radius = indicators.dotRadiusPx,
                center = Offset(tick.centerX, centerY),
            )
        }
        indicators.stopIndicator?.let { stopDot ->
            drawCircle(
                color = indicatorColors.stopIndicator,
                radius = indicators.dotRadiusPx,
                center = Offset(stopDot.centerX, centerY),
            )
        }
    }
}

fun resolveSliderSegmentStartX(
    trackWidthPx: Float,
    segmentIndex: Int,
    segmentWidthPx: Float,
    gapPx: Float,
    isRtl: Boolean,
): Float {
    val safeIndex = segmentIndex.coerceAtLeast(0)
    val safeSegW = if (segmentWidthPx.isFinite()) segmentWidthPx.coerceAtLeast(0f) else 0f
    val safeGap = if (gapPx.isFinite()) gapPx.coerceAtLeast(0f) else 0f
    val ltrX = safeIndex * (safeSegW + safeGap)
    if (!isRtl) return ltrX
    val safeTrackW = if (trackWidthPx.isFinite()) trackWidthPx.coerceAtLeast(0f) else 0f
    return (safeTrackW - safeSegW - ltrX).coerceAtLeast(0f)
}
