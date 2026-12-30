package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.LcarsChromeTokens
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import kotlin.math.ceil

/**
 * Pure geometry builder for an authentic LCARS concave quarter-arc elbow [Path].
 *
 * When [flipVertical] is `false` (default) and [mirrorHorizontal] is `false` (default), traces a
 * top-left outer arc sweeping right into the top horizontal bar with a concave inner quarter-arc
 * cut where the bar meets the vertical spine.
 * When [flipVertical] is `true`, mirrors vertically to trace a bottom concave elbow.
 * When [mirrorHorizontal] is `true`, mirrors horizontally to anchor the vertical spine on the
 * physical right edge and sweep leftward into the horizontal bar (for RTL layouts).
 */
fun buildLcarsElbowPath(
    widthPx: Float,
    heightPx: Float,
    spineWidthPx: Float,
    barHeightPx: Float,
    outerRadiusPx: Float,
    innerRadiusPx: Float,
    flipVertical: Boolean = false,
    mirrorHorizontal: Boolean = false,
): Path {
    val path = Path()
    if (widthPx <= 0f || heightPx <= 0f) return path

    val spineW = spineWidthPx.coerceIn(0f, widthPx)
    val barH = barHeightPx.coerceIn(0f, heightPx)
    val outerR = outerRadiusPx.coerceIn(0f, minOf(widthPx, heightPx * 0.7f))
    val innerR = innerRadiusPx.coerceIn(0f, minOf(widthPx - spineW, heightPx - barH).coerceAtLeast(0f))

    if (!mirrorHorizontal) {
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
    } else {
        val spineLeft = widthPx - spineW
        if (!flipVertical) {
            path.moveTo(widthPx, heightPx)
            path.lineTo(widthPx, outerR)
            if (outerR > 0f) {
                path.arcTo(
                    rect = Rect(widthPx - outerR * 2f, 0f, widthPx, outerR * 2f),
                    startAngleDegrees = 0f,
                    sweepAngleDegrees = -90f,
                    forceMoveTo = false,
                )
            }
            path.lineTo(0f, 0f)
            path.lineTo(0f, barH)
            path.lineTo(spineLeft - innerR, barH)
            if (innerR > 0f) {
                path.arcTo(
                    rect = Rect(spineLeft - innerR * 2f, barH, spineLeft, barH + innerR * 2f),
                    startAngleDegrees = 270f,
                    sweepAngleDegrees = 90f,
                    forceMoveTo = false,
                )
            }
            path.lineTo(spineLeft, heightPx)
            path.close()
        } else {
            val barTop = heightPx - barH
            path.moveTo(widthPx, 0f)
            path.lineTo(spineLeft, 0f)
            path.lineTo(spineLeft, barTop - innerR)
            if (innerR > 0f) {
                path.arcTo(
                    rect = Rect(spineLeft - innerR * 2f, barTop - innerR * 2f, spineLeft, barTop),
                    startAngleDegrees = 0f,
                    sweepAngleDegrees = 90f,
                    forceMoveTo = false,
                )
            }
            path.lineTo(0f, barTop)
            path.lineTo(0f, heightPx)
            path.lineTo(widthPx - outerR, heightPx)
            if (outerR > 0f) {
                path.arcTo(
                    rect = Rect(widthPx - outerR * 2f, heightPx - outerR * 2f, widthPx, heightPx),
                    startAngleDegrees = 90f,
                    sweepAngleDegrees = -90f,
                    forceMoveTo = false,
                )
            }
            path.close()
        }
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
 * Non-spoken semantics metadata key recording the rendered text of decorative LCARS chrome
 * (such as `"LCARS-47"`, `"47-OK"`, `"LCARS"`, or `"SYS"`) after clearing TalkBack semantics.
 */
val LcarsDecorativeLabelKey: SemanticsPropertyKey<String> =
    SemanticsPropertyKey("LcarsDecorativeLabel")

/**
 * Non-spoken semantics metadata key recording the latest [TextLayoutResult] of decorative LCARS
 * chrome text so overflow tests can inspect layout metrics without exposing spoken text to TalkBack.
 */
val LcarsDecorativeTextLayoutKey: SemanticsPropertyKey<TextLayoutResult> =
    SemanticsPropertyKey("LcarsDecorativeTextLayout")

/**
 * Renders purely decorative LCARS chrome text (such as `"LCARS-47"`, `"47-OK"`, `"LCARS"`,
 * `"SYS"`, or numeric rail codes) excluded from TalkBack semantics via
 * [Modifier.clearAndSetSemantics], while optionally preserving [testTagValue] and non-spoken
 * test metadata ([LcarsDecorativeLabelKey] / [LcarsDecorativeTextLayoutKey]) for UI assertions.
 */
@Composable
fun LcarsDecorativeText(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.labelSmall,
    fontWeight: FontWeight? = null,
    letterSpacing: TextUnit = TextUnit.Unspecified,
    color: Color = Color.Unspecified,
    maxLines: Int = 1,
    softWrap: Boolean = true,
    overflow: TextOverflow = TextOverflow.Ellipsis,
    testTagValue: String? = null,
    recordDecorativeLabel: Boolean = false,
    recordTextLayout: Boolean = false,
    onTextLayout: ((TextLayoutResult) -> Unit)? = null,
) {
    var lastTextLayout by remember(recordTextLayout) { mutableStateOf<TextLayoutResult?>(null) }
    Text(
        text = text,
        style = style,
        fontWeight = fontWeight,
        letterSpacing = letterSpacing,
        color = color,
        maxLines = maxLines,
        softWrap = softWrap,
        overflow = overflow,
        onTextLayout = { result ->
            if (recordTextLayout && lastTextLayout != result) {
                lastTextLayout = result
            }
            onTextLayout?.invoke(result)
        },
        modifier = modifier.clearAndSetSemantics {
            if (testTagValue != null) {
                testTag = testTagValue
            }
            if (recordDecorativeLabel) {
                this[LcarsDecorativeLabelKey] = text
            }
            if (recordTextLayout) {
                lastTextLayout?.let { this[LcarsDecorativeTextLayoutKey] = it }
            }
        },
    )
}

/**
 * Tokenized LCARS header code badge (for example the compact world-mode `"47"` badge)
 * using [LcarsChromeTokens.worldBadgeShape] and density-scaled padding tokens.
 *
 * Semantics are cleared by default so TalkBack skips decorative LCARS codes, while caller
 * [modifier] test tags are preserved and non-spoken metadata is recorded under
 * [LcarsDecorativeLabelKey] and [LcarsDecorativeTextLayoutKey].
 */
@Composable
fun LcarsCodeBadge(
    label: String,
    modifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.primary,
    contentColor: Color = MaterialTheme.colorScheme.onPrimary,
    tokens: LcarsChromeTokens = LocalLinkpointLook.current.lcars,
    maxWidth: Dp? = null,
    onTextLayout: ((TextLayoutResult) -> Unit)? = null,
) {
    var lastTextLayout by remember { mutableStateOf<TextLayoutResult?>(null) }
    var measuredOuterWidthDp by remember { mutableStateOf<Dp?>(null) }
    val density = LocalDensity.current
    val effectiveFontScale = currentEffectiveFontScale()
    val boundedLabelStyle = resolveLcarsElbowLabelStyle(
        baseStyle = MaterialTheme.typography.labelSmall,
        baseLetterSpacing = tokens.labelLetterSpacing,
        fontScale = effectiveFontScale,
    )
    val textMeasurer = rememberTextMeasurer()
    val rawMeasuredLabelWidthDp = if (label.isNotBlank()) {
        val measuredPx = textMeasurer.measure(
            text = label,
            style = boundedLabelStyle,
            maxLines = 1,
            softWrap = false,
        ).size.width
        ceil(measuredPx / density.density).dp
    } else {
        0.dp
    }
    val horizontalPaddingTotal = tokens.worldBadgeHorizontalPadding.coerceAtLeast(0.dp) * 2
    val effectiveAvailableWidthDp = when {
        maxWidth != null -> (maxWidth - horizontalPaddingTotal).coerceAtLeast(0.dp)

        measuredOuterWidthDp != null -> {
            val fromLayout = (requireNotNull(measuredOuterWidthDp) - horizontalPaddingTotal).coerceAtLeast(0.dp)
            if (fromLayout < rawMeasuredLabelWidthDp - 1.dp) fromLayout else null
        }

        else -> null
    }
    val badgeLabelStyle = if (label.isNotBlank() && effectiveAvailableWidthDp != null) {
        fitMeasuredLcarsDecorativeLabelStyle(
            label = label,
            boundedStyle = boundedLabelStyle,
            measuredWidthDp = rawMeasuredLabelWidthDp + 2.dp,
            availableWidthDp = effectiveAvailableWidthDp,
            fontScale = effectiveFontScale,
            density = density,
            textMeasurer = textMeasurer,
        )
    } else {
        boundedLabelStyle
    }
    Box(
        modifier = modifier
            .then(
                if (maxWidth == null) {
                    Modifier.onSizeChanged { size ->
                        val widthDp = with(density) { size.width.toDp() }
                        if (measuredOuterWidthDp != widthDp) {
                            measuredOuterWidthDp = widthDp
                        }
                    }
                } else {
                    Modifier
                },
            )
            .clearAndSetSemantics {
                this[LcarsDecorativeLabelKey] = label
                lastTextLayout?.let { this[LcarsDecorativeTextLayoutKey] = it }
            }
            .clip(tokens.worldBadgeShape)
            .background(containerColor)
            .padding(
                horizontal = tokens.worldBadgeHorizontalPadding,
                vertical = tokens.worldBadgeVerticalPadding,
            ),
        contentAlignment = Alignment.Center,
    ) {
        LcarsDecorativeText(
            text = label,
            style = badgeLabelStyle,
            color = contentColor,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            onTextLayout = { result ->
                if (lastTextLayout != result) {
                    lastTextLayout = result
                }
                onTextLayout?.invoke(result)
            },
        )
    }
}

const val LCARS_WORLD_BADGE_BASE_TEXT_WIDTH_DP = 60

/**
 * Pure helper computing the leading header width reserved for a compact World-mode
 * [LcarsCodeBadge] and its trailing [panelGap] spacer.
 *
 * Combines `badgeHorizontalPadding * 2`, [panelGap], and the badge text width (taking the larger
 * of [measuredLabelWidth] and a font-scaled floor of `baseTextWidth * cappedFontScale`, where
 * `cappedFontScale` is clamped to [maxFontScale], defaulting to
 * [LCARS_ELBOW_LABEL_MAX_FONT_SCALE]).
 */
fun resolveLcarsWorldBadgeReservedWidth(
    badgeHorizontalPadding: Dp,
    panelGap: Dp,
    effectiveFontScale: Float = 1f,
    measuredLabelWidth: Dp = 0.dp,
    baseTextWidth: Dp = LCARS_WORLD_BADGE_BASE_TEXT_WIDTH_DP.dp,
    maxFontScale: Float = LCARS_ELBOW_LABEL_MAX_FONT_SCALE,
): Dp {
    val safePadding = badgeHorizontalPadding.coerceAtLeast(0.dp)
    val safeGap = panelGap.coerceAtLeast(0.dp)
    val safeScale = if (effectiveFontScale.isFinite()) effectiveFontScale.coerceAtLeast(1f) else 1f
    val safeMaxFontScale = if (maxFontScale.isFinite()) maxFontScale.coerceAtLeast(1f) else 1f
    val cappedScale = safeScale.coerceAtMost(safeMaxFontScale)
    val scaledTextFloor = baseTextWidth.coerceAtLeast(0.dp) * cappedScale
    val textWidth = maxOf(measuredLabelWidth.coerceAtLeast(0.dp), scaledTextFloor)
    return safePadding * 2 + textWidth + safeGap
}

/**
 * Measures [label] with the capped [LcarsCodeBadge] typography and delegates to
 * [resolveLcarsWorldBadgeReservedWidth] so compact World-mode headers reserve accurate leading
 * width across standard (`1.0x`) and Large Type (`1.35x+`) scales without over-reserving past
 * [LCARS_ELBOW_LABEL_MAX_FONT_SCALE].
 */
@Composable
fun rememberLcarsWorldBadgeReservedWidth(
    label: String,
    panelGap: Dp,
    effectiveFontScale: Float,
    tokens: LcarsChromeTokens = LocalLinkpointLook.current.lcars,
): Dp {
    val density = LocalDensity.current
    val textMeasurer = rememberTextMeasurer()
    val badgeTextStyle = resolveLcarsElbowLabelStyle(
        baseStyle = MaterialTheme.typography.labelSmall,
        baseLetterSpacing = tokens.labelLetterSpacing,
        fontScale = effectiveFontScale,
    )
    val measuredLabelWidthDp = if (label.isNotBlank()) {
        val measuredPx = textMeasurer.measure(
            text = label,
            style = badgeTextStyle,
            maxLines = 1,
            softWrap = false,
        ).size.width
        ceil(measuredPx / density.density).dp
    } else {
        0.dp
    }
    return resolveLcarsWorldBadgeReservedWidth(
        badgeHorizontalPadding = tokens.worldBadgeHorizontalPadding,
        panelGap = panelGap,
        effectiveFontScale = effectiveFontScale,
        measuredLabelWidth = measuredLabelWidthDp,
    )
}

/**
 * Pure helper resolving effective [LcarsElbowHeader] horizontal overhang: when [showSweepBar]
 * is `false` (such as wide world mode), overhang is `0.dp` so no dangling elbow stub renders.
 */
fun resolveLcarsElbowOverhang(
    showSweepBar: Boolean,
    elbowOverhang: Dp,
): Dp = if (showSweepBar) elbowOverhang.coerceAtLeast(0.dp) else 0.dp

const val LCARS_ELBOW_LABEL_HORIZONTAL_PADDING_DP = 6
const val LCARS_ELBOW_MAX_SPINE_WIDTH_FRACTION = 0.32f
const val LCARS_ELBOW_LABEL_MAX_FONT_SCALE = 1.35f
const val LCARS_ELBOW_LABEL_MIN_EFFECTIVE_FONT_SIZE_SP = 9f

/**
 * Pure helper resolving the [LcarsElbowHeader] decorative spine label [TextStyle] for the current
 * [fontScale]. Keeps tracking constant in dp by dividing [baseLetterSpacing] by the clamped
 * [fontScale] and caps effective glyph scaling at [maxFontScale] so the spine does not crowd
 * adjacent header content at large accessibility font scales.
 */
fun resolveLcarsElbowLabelStyle(
    baseStyle: TextStyle,
    baseLetterSpacing: TextUnit,
    fontScale: Float,
    maxFontScale: Float = LCARS_ELBOW_LABEL_MAX_FONT_SCALE,
): TextStyle {
    val safeFontScale = if (fontScale.isFinite()) fontScale.coerceAtLeast(1f) else 1f
    val safeMaxFontScale = if (maxFontScale.isFinite()) maxFontScale.coerceAtLeast(1f) else 1f
    val glyphScaleFactor = if (safeFontScale > safeMaxFontScale) {
        safeMaxFontScale / safeFontScale
    } else {
        1f
    }
    val adjustedFontSize = if (baseStyle.fontSize.isSp && glyphScaleFactor < 1f) {
        baseStyle.fontSize * glyphScaleFactor
    } else {
        baseStyle.fontSize
    }
    val adjustedLineHeight = if (baseStyle.lineHeight.isSp && glyphScaleFactor < 1f) {
        baseStyle.lineHeight * glyphScaleFactor
    } else {
        baseStyle.lineHeight
    }
    val adjustedLetterSpacing = if (baseLetterSpacing.isSp && safeFontScale > 1f) {
        baseLetterSpacing * (1f / safeFontScale)
    } else {
        baseLetterSpacing
    }
    return baseStyle.copy(
        fontWeight = FontWeight.Bold,
        fontSize = adjustedFontSize,
        lineHeight = adjustedLineHeight,
        letterSpacing = adjustedLetterSpacing,
    )
}

/**
 * Pure helper shrinking [style] proportionally when [measuredWidth] exceeds [availableWidth],
 * stopping at a legible effective font-size floor ([minEffectiveFontSizeSp] divided by the
 * clamped [fontScale]) so abnormally long custom labels fall back cleanly to ellipsis.
 */
fun fitLcarsElbowLabelStyle(
    style: TextStyle,
    measuredWidth: Dp,
    availableWidth: Dp,
    fontScale: Float,
    minEffectiveFontSizeSp: Float = LCARS_ELBOW_LABEL_MIN_EFFECTIVE_FONT_SIZE_SP,
): TextStyle {
    if (!style.fontSize.isSp || measuredWidth <= availableWidth || measuredWidth <= 0.dp || availableWidth <= 0.dp) {
        return style
    }
    val safeFontScale = if (fontScale.isFinite()) fontScale.coerceAtLeast(1f) else 1f
    val safeMinEffective = if (minEffectiveFontSizeSp.isFinite()) minEffectiveFontSizeSp.coerceAtLeast(1f) else 1f
    val minFontSizeSp = safeMinEffective / safeFontScale
    val currentFontSizeSp = style.fontSize.value
    if (currentFontSizeSp <= minFontSizeSp) {
        return style
    }
    val rawRatio = (availableWidth.value / measuredWidth.value).coerceIn(0f, 1f)
    val targetFontSizeSp = (currentFontSizeSp * rawRatio).coerceIn(minFontSizeSp, currentFontSizeSp)
    val appliedScale = targetFontSizeSp / currentFontSizeSp
    if (appliedScale >= 1f) {
        return style
    }
    return style.copy(
        fontSize = style.fontSize * appliedScale,
        lineHeight = if (style.lineHeight.isSp) style.lineHeight * appliedScale else style.lineHeight,
        letterSpacing = if (style.letterSpacing.isSp) style.letterSpacing * appliedScale else style.letterSpacing,
    )
}

private fun fitMeasuredLcarsDecorativeLabelStyle(
    label: String,
    boundedStyle: TextStyle,
    measuredWidthDp: Dp,
    availableWidthDp: Dp,
    fontScale: Float,
    density: Density,
    textMeasurer: TextMeasurer,
): TextStyle {
    val fitted = fitLcarsElbowLabelStyle(
        style = boundedStyle,
        measuredWidth = measuredWidthDp,
        availableWidth = availableWidthDp,
        fontScale = fontScale,
    )
    if (fitted == boundedStyle || availableWidthDp <= 0.dp) {
        return fitted
    }
    val remeasuredPx = textMeasurer.measure(
        text = label,
        style = fitted,
        maxLines = 1,
        softWrap = false,
    ).size.width
    val remeasuredWidthDp = ceil(remeasuredPx / density.density).dp + 2.dp
    return if (remeasuredWidthDp > availableWidthDp) {
        fitLcarsElbowLabelStyle(
            style = fitted,
            measuredWidth = remeasuredWidthDp,
            availableWidth = availableWidthDp,
            fontScale = fontScale,
        )
    } else {
        fitted
    }
}

/**
 * Pure helper resolving effective [LcarsElbowHeader] vertical spine width so a non-blank
 * [elbowLabel] fits without clipping while clamping expansion to [maxSpineFraction] of
 * [maxContainerWidth]. When [lockSpineWidth] is `true` (for wide headers aligned above
 * `LcarsStartRailSpine`) or [elbowLabel] is null or blank, [baseSpineWidth] is preserved
 * unchanged.
 */
fun resolveLcarsElbowSpineWidth(
    baseSpineWidth: Dp,
    elbowLabel: String?,
    measuredLabelWidth: Dp,
    maxContainerWidth: Dp,
    horizontalPadding: Dp = (LCARS_ELBOW_LABEL_HORIZONTAL_PADDING_DP * 2).dp,
    maxSpineFraction: Float = LCARS_ELBOW_MAX_SPINE_WIDTH_FRACTION,
    lockSpineWidth: Boolean = false,
): Dp {
    val safeBase = baseSpineWidth.coerceAtLeast(0.dp)
    if (lockSpineWidth || elbowLabel.isNullOrBlank()) {
        return safeBase
    }
    val requiredForLabel = measuredLabelWidth.coerceAtLeast(0.dp) + horizontalPadding.coerceAtLeast(0.dp)
    val desired = maxOf(safeBase, requiredForLabel)
    val safeContainer = maxContainerWidth.coerceAtLeast(0.dp)
    if (safeContainer <= 0.dp) {
        return desired
    }
    val safeFraction = if (maxSpineFraction.isFinite()) maxSpineFraction.coerceIn(0f, 1f) else 0f
    val maxAllowed = maxOf(safeBase, safeContainer * safeFraction)
    return desired.coerceAtMost(maxAllowed)
}

/**
 * Pure helper resolving the total horizontal leading width reserved by [LcarsElbowHeader]
 * (`effectiveSpineWidth + effectiveOverhang + gap`) when [showLeadingElbow] is `true`, or `0.dp`
 * when the leading elbow is omitted. Negative inputs are clamped to `0.dp`.
 */
fun resolveLcarsElbowReservedLeadingWidth(
    showLeadingElbow: Boolean,
    effectiveSpineWidth: Dp,
    effectiveOverhang: Dp,
    gap: Dp,
): Dp {
    if (!showLeadingElbow) return 0.dp
    return effectiveSpineWidth.coerceAtLeast(0.dp) +
        effectiveOverhang.coerceAtLeast(0.dp) +
        gap.coerceAtLeast(0.dp)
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
    lockSpineWidth: Boolean = false,
    elbowLabelTestTag: String? = null,
    onTextLayout: ((TextLayoutResult) -> Unit)? = null,
    headerContent: (@Composable (Dp) -> Unit)? = null,
) {
    val density = LocalDensity.current
    val effectiveFontScale = currentEffectiveFontScale()
    val fallbackContainerWidthDp = with(density) { LocalWindowInfo.current.containerSize.width.toDp() }
    val boundedLabelStyle = resolveLcarsElbowLabelStyle(
        baseStyle = MaterialTheme.typography.labelSmall,
        baseLetterSpacing = LocalLinkpointLook.current.lcars.labelLetterSpacing,
        fontScale = effectiveFontScale,
    )
    val textMeasurer = rememberTextMeasurer()
    val measuredLabelWidthDp = if (!elbowLabel.isNullOrBlank()) {
        val measuredPx = textMeasurer.measure(
            text = elbowLabel,
            style = boundedLabelStyle,
            maxLines = 1,
            softWrap = false,
        ).size.width
        ceil(measuredPx / density.density).dp + 2.dp
    } else {
        0.dp
    }
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val containerWidthDp = if (constraints.hasBoundedWidth) maxWidth else fallbackContainerWidthDp
        val effectiveSpineWidth = resolveLcarsElbowSpineWidth(
            baseSpineWidth = spineWidth,
            elbowLabel = elbowLabel,
            measuredLabelWidth = measuredLabelWidthDp,
            maxContainerWidth = containerWidthDp,
            lockSpineWidth = lockSpineWidth,
        )
        val elbowLabelStyle = if (!elbowLabel.isNullOrBlank()) {
            val availableLabelWidthDp = (effectiveSpineWidth - (LCARS_ELBOW_LABEL_HORIZONTAL_PADDING_DP * 2).dp)
                .coerceAtLeast(0.dp)
            fitMeasuredLcarsDecorativeLabelStyle(
                label = elbowLabel,
                boundedStyle = boundedLabelStyle,
                measuredWidthDp = measuredLabelWidthDp,
                availableWidthDp = availableLabelWidthDp,
                fontScale = effectiveFontScale,
                density = density,
                textMeasurer = textMeasurer,
            )
        } else {
            boundedLabelStyle
        }
        val effectiveOverhang = resolveLcarsElbowOverhang(
            showSweepBar = showSweepBar,
            elbowOverhang = elbowOverhang,
        )
        val reservedLeadingWidth = resolveLcarsElbowReservedLeadingWidth(
            showLeadingElbow = showLeadingElbow,
            effectiveSpineWidth = effectiveSpineWidth,
            effectiveOverhang = effectiveOverhang,
            gap = gap,
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = minHeight)
                .height(IntrinsicSize.Min),
            verticalAlignment = if (showSweepBar) Alignment.Top else Alignment.CenterVertically,
        ) {
            if (showLeadingElbow) {
                val effectiveInnerRadius = if (showSweepBar) innerRadius else 0.dp
                Box(
                    modifier = Modifier
                        .width(effectiveSpineWidth + effectiveOverhang)
                        .fillMaxHeight(),
                ) {
                    Canvas(Modifier.fillMaxSize()) {
                        val elbowPath = buildLcarsElbowPath(
                            widthPx = size.width,
                            heightPx = size.height,
                            spineWidthPx = effectiveSpineWidth.toPx(),
                            barHeightPx = barHeight.toPx(),
                            outerRadiusPx = outerRadius.toPx(),
                            innerRadiusPx = effectiveInnerRadius.toPx(),
                            mirrorHorizontal = layoutDirection == LayoutDirection.Rtl,
                        )
                        drawPath(elbowPath, color = elbowColor)
                    }
                    if (!elbowLabel.isNullOrEmpty()) {
                        LcarsDecorativeText(
                            text = elbowLabel,
                            style = elbowLabelStyle,
                            color = elbowLabelColor,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            testTagValue = elbowLabelTestTag,
                            recordDecorativeLabel = true,
                            onTextLayout = onTextLayout,
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .width(effectiveSpineWidth)
                                .padding(
                                    horizontal = LCARS_ELBOW_LABEL_HORIZONTAL_PADDING_DP.dp,
                                    vertical = LocalLinkpointDensity.current.microSpacing,
                                ),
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
                    headerContent(reservedLeadingWidth)
                }
            }
        }
    }
}

private const val PANEL_SPINE_TOP_WEIGHT = 1.4f
private const val PANEL_SPINE_MIDDLE_WEIGHT = 0.6f
private const val PANEL_SPINE_BOTTOM_WEIGHT = 0.8f
private const val PANEL_SPINE_TOTAL_WEIGHT =
    PANEL_SPINE_TOP_WEIGHT + PANEL_SPINE_MIDDLE_WEIGHT + PANEL_SPINE_BOTTOM_WEIGHT

enum class LcarsPanelSpineMode {
    COMPACT_CAP,
    THREE_BAND,
}

/**
 * Exact minimum total height required for [LcarsPanelSpine] to render all three weighted bands
 * (`1.4f`, `0.6f`, `0.8f`) without clamping either concave elbow's inner radius.
 *
 * When [topSweepBarHeight] is positive, the top elbow anchors flush at `y = 0.dp` (no top vertical
 * padding) and reserves at least `topSweepBarHeight + panelSpineInnerRadius` for the top band while
 * preserving the unclamped bottom elbow and proportional middle band below it.
 */
fun lcarsPanelSpineMinThreeBandHeight(
    tokens: LcarsChromeTokens,
    topSweepBarHeight: Dp? = null,
): Dp {
    val hasHeaderMatchedTop = topSweepBarHeight != null && topSweepBarHeight > 0.dp
    val verticalPadding = tokens.panelSpineVerticalPadding.coerceAtLeast(0.dp)
    val topPadding = if (hasHeaderMatchedTop) 0.dp else verticalPadding
    val bottomPadding = verticalPadding
    val gap = tokens.panelSpineGap.coerceAtLeast(0.dp)
    val innerRadius = tokens.panelSpineInnerRadius.coerceAtLeast(0.dp)
    val minBottomBandHeight =
        tokens.panelSpineSweepBarHeight.coerceAtLeast(0.dp) + innerRadius
    val minWeightedContentHeight =
        minBottomBandHeight * (PANEL_SPINE_TOTAL_WEIGHT / PANEL_SPINE_BOTTOM_WEIGHT)
    val minContentHeight = if (hasHeaderMatchedTop) {
        val minTopBandHeight = topSweepBarHeight.coerceAtLeast(0.dp) + innerRadius
        val minRemainingHeight =
            minBottomBandHeight *
                ((PANEL_SPINE_MIDDLE_WEIGHT + PANEL_SPINE_BOTTOM_WEIGHT) / PANEL_SPINE_BOTTOM_WEIGHT)
        maxOf(minWeightedContentHeight, minTopBandHeight + minRemainingHeight)
    } else {
        minWeightedContentHeight
    }
    return topPadding + bottomPadding + gap * 2f + minContentHeight
}

/**
 * Pure helper selecting between a single rounded LCARS cap ([LcarsPanelSpineMode.COMPACT_CAP])
 * and the full three-band concave elbow spine ([LcarsPanelSpineMode.THREE_BAND]) based on
 * [availableHeight] and optional header-matched [topSweepBarHeight].
 */
fun resolveLcarsPanelSpineMode(
    availableHeight: Dp,
    tokens: LcarsChromeTokens,
    topSweepBarHeight: Dp? = null,
): LcarsPanelSpineMode = if (availableHeight >= lcarsPanelSpineMinThreeBandHeight(tokens, topSweepBarHeight)) {
    LcarsPanelSpineMode.THREE_BAND
} else {
    LcarsPanelSpineMode.COMPACT_CAP
}

data class LcarsPanelSpineGeometry(
    val mode: LcarsPanelSpineMode,
    val headerMatchedTop: Boolean,
    val spineWidthPx: Float,
    val spineLeftPx: Float,
    val topPadPx: Float,
    val bottomPadPx: Float,
    val topBandHeightPx: Float,
    val middleBandTopPx: Float,
    val middleBandHeightPx: Float,
    val bottomBandTopPx: Float,
    val bottomBandHeightPx: Float,
    val topSweepBarHeightPx: Float,
    val bottomSweepBarHeightPx: Float,
    val innerRadiusPx: Float,
    val outerRadiusPx: Float,
    val capLeftPx: Float,
    val capTopPx: Float,
    val capWidthPx: Float,
    val capHeightPx: Float,
)

fun resolveLcarsPanelSpineGeometry(
    widthPx: Float,
    heightPx: Float,
    density: Density,
    isRtl: Boolean,
    tokens: LcarsChromeTokens,
    topSweepBarHeight: Dp? = null,
): LcarsPanelSpineGeometry? {
    if (widthPx <= 0f || heightPx <= 0f) return null

    val hasHeaderMatchedTop = topSweepBarHeight != null && topSweepBarHeight > 0.dp
    val padY = with(density) { tokens.panelSpineVerticalPadding.coerceAtLeast(0.dp).toPx() }
    val topPadPx = if (hasHeaderMatchedTop) 0f else padY
    val bottomPadPx = padY
    val availableBandHeight = heightPx - topPadPx - bottomPadPx
    val spineWidthPx = with(density) { tokens.wideSpineWidth.toPx() }.coerceIn(0f, widthPx)
    val outerRadiusPx = with(density) { tokens.compactElbowOuterRadius.toPx() }
    val innerRadiusPx = with(density) { tokens.panelSpineInnerRadius.coerceAtLeast(0.dp).toPx() }
    val bottomBarHeightPx = with(density) { tokens.panelSpineSweepBarHeight.coerceAtLeast(0.dp).toPx() }
    val spineLeftPx = if (isRtl) widthPx - spineWidthPx else 0f
    val availableHeightDp = with(density) { heightPx.toDp() }
    val mode = resolveLcarsPanelSpineMode(availableHeightDp, tokens, topSweepBarHeight)

    return when (mode) {
        LcarsPanelSpineMode.COMPACT_CAP -> {
            val capLeftPx = if (hasHeaderMatchedTop) 0f else spineLeftPx
            val capTopPx = if (hasHeaderMatchedTop) 0f else padY
            val capWidthPx = if (hasHeaderMatchedTop) widthPx else spineWidthPx
            val capHeightPx = if (hasHeaderMatchedTop) heightPx else availableBandHeight
            if (capWidthPx <= 0f || capHeightPx <= 0f) return null
            LcarsPanelSpineGeometry(
                mode = mode,
                headerMatchedTop = hasHeaderMatchedTop,
                spineWidthPx = spineWidthPx,
                spineLeftPx = spineLeftPx,
                topPadPx = topPadPx,
                bottomPadPx = bottomPadPx,
                topBandHeightPx = 0f,
                middleBandTopPx = 0f,
                middleBandHeightPx = 0f,
                bottomBandTopPx = 0f,
                bottomBandHeightPx = 0f,
                topSweepBarHeightPx = if (hasHeaderMatchedTop) {
                    with(density) { topSweepBarHeight.toPx() }.coerceIn(0f, heightPx)
                } else {
                    bottomBarHeightPx
                },
                bottomSweepBarHeightPx = bottomBarHeightPx,
                innerRadiusPx = innerRadiusPx,
                outerRadiusPx = outerRadiusPx,
                capLeftPx = capLeftPx,
                capTopPx = capTopPx,
                capWidthPx = capWidthPx,
                capHeightPx = capHeightPx,
            )
        }

        LcarsPanelSpineMode.THREE_BAND -> {
            if (availableBandHeight <= 0f) return null
            val gapPx = with(density) { tokens.panelSpineGap.coerceAtLeast(0.dp).toPx() }
            val contentHeight = availableBandHeight - gapPx * 2f
            if (contentHeight <= 0f) return null

            val effectiveTopBarHeightPx = if (hasHeaderMatchedTop) {
                with(density) { topSweepBarHeight.toPx() }.coerceIn(0f, contentHeight)
            } else {
                bottomBarHeightPx
            }
            val weightedTopHeight = contentHeight * (PANEL_SPINE_TOP_WEIGHT / PANEL_SPINE_TOTAL_WEIGHT)
            val topHeight = if (hasHeaderMatchedTop) {
                maxOf(weightedTopHeight, effectiveTopBarHeightPx + innerRadiusPx).coerceAtMost(contentHeight)
            } else {
                weightedTopHeight
            }
            val remainingHeight = (contentHeight - topHeight).coerceAtLeast(0f)
            val middleWeightFraction =
                PANEL_SPINE_MIDDLE_WEIGHT / (PANEL_SPINE_MIDDLE_WEIGHT + PANEL_SPINE_BOTTOM_WEIGHT)
            val middleHeight = remainingHeight * middleWeightFraction
            val bottomHeight = (remainingHeight - middleHeight).coerceAtLeast(0f)
            val middleTop = topPadPx + topHeight + gapPx
            val bottomTop = middleTop + middleHeight + gapPx

            LcarsPanelSpineGeometry(
                mode = mode,
                headerMatchedTop = hasHeaderMatchedTop,
                spineWidthPx = spineWidthPx,
                spineLeftPx = spineLeftPx,
                topPadPx = topPadPx,
                bottomPadPx = bottomPadPx,
                topBandHeightPx = topHeight,
                middleBandTopPx = middleTop,
                middleBandHeightPx = middleHeight,
                bottomBandTopPx = bottomTop,
                bottomBandHeightPx = bottomHeight,
                topSweepBarHeightPx = effectiveTopBarHeightPx,
                bottomSweepBarHeightPx = bottomBarHeightPx,
                innerRadiusPx = innerRadiusPx,
                outerRadiusPx = outerRadiusPx,
                capLeftPx = 0f,
                capTopPx = 0f,
                capWidthPx = 0f,
                capHeightPx = 0f,
            )
        }
    }
}

/**
 * Tokenized LCARS vertical panel spine using height-adaptive [Canvas] rendering: short or
 * collapsed panels draw a single clean LCARS rounded cap, while taller panels draw authentic
 * top and bottom concave elbows separated by a secondary accent block.
 *
 * When [topSweepBarHeight] is provided (for example from an adjacent [PanelChromeHeader]), the top
 * elbow anchors flush at `y = 0.dp` and sweeps horizontally across the full measured header band
 * height so the junction forms a seamless LCARS L-elbow in both LTR and RTL layouts.
 */
@Composable
fun LcarsPanelSpine(
    accentColor: Color,
    modifier: Modifier = Modifier,
    secondaryColor: Color = MaterialTheme.colorScheme.secondary,
    tertiaryColor: Color = MaterialTheme.colorScheme.tertiary,
    tokens: LcarsChromeTokens = LocalLinkpointLook.current.lcars,
    topSweepBarHeight: Dp? = null,
) {
    Canvas(
        modifier = modifier
            .width(tokens.panelSpineTotalWidth)
            .fillMaxHeight(),
    ) {
        val isRtl = layoutDirection == LayoutDirection.Rtl
        val geometry = resolveLcarsPanelSpineGeometry(
            widthPx = size.width,
            heightPx = size.height,
            density = this,
            isRtl = isRtl,
            tokens = tokens,
            topSweepBarHeight = topSweepBarHeight,
        ) ?: return@Canvas

        when (geometry.mode) {
            LcarsPanelSpineMode.COMPACT_CAP -> {
                val outerCornerRadius = geometry.outerRadiusPx.coerceIn(
                    0f,
                    minOf(geometry.capWidthPx, geometry.capHeightPx * 0.5f),
                )
                val outerCorner = CornerRadius(outerCornerRadius, outerCornerRadius)
                val leftCorner = if (isRtl) CornerRadius.Zero else outerCorner
                val rightCorner = if (isRtl) outerCorner else CornerRadius.Zero
                val capPath = Path().apply {
                    addRoundRect(
                        RoundRect(
                            left = geometry.capLeftPx,
                            top = geometry.capTopPx,
                            right = geometry.capLeftPx + geometry.capWidthPx,
                            bottom = geometry.capTopPx + geometry.capHeightPx,
                            topLeftCornerRadius = leftCorner,
                            topRightCornerRadius = rightCorner,
                            bottomRightCornerRadius = rightCorner,
                            bottomLeftCornerRadius = leftCorner,
                        ),
                    )
                }
                drawPath(capPath, color = accentColor)
            }

            LcarsPanelSpineMode.THREE_BAND -> {
                translate(top = geometry.topPadPx) {
                    val topPath = buildLcarsElbowPath(
                        widthPx = size.width,
                        heightPx = geometry.topBandHeightPx,
                        spineWidthPx = geometry.spineWidthPx,
                        barHeightPx = geometry.topSweepBarHeightPx,
                        outerRadiusPx = geometry.outerRadiusPx,
                        innerRadiusPx = geometry.innerRadiusPx,
                        flipVertical = false,
                        mirrorHorizontal = isRtl,
                    )
                    drawPath(topPath, color = accentColor)
                }

                if (geometry.spineWidthPx > 0f && geometry.middleBandHeightPx > 0f) {
                    drawRect(
                        color = secondaryColor,
                        topLeft = Offset(geometry.spineLeftPx, geometry.middleBandTopPx),
                        size = Size(geometry.spineWidthPx, geometry.middleBandHeightPx),
                    )
                }

                translate(top = geometry.bottomBandTopPx) {
                    val bottomPath = buildLcarsElbowPath(
                        widthPx = size.width,
                        heightPx = geometry.bottomBandHeightPx,
                        spineWidthPx = geometry.spineWidthPx,
                        barHeightPx = geometry.bottomSweepBarHeightPx,
                        outerRadiusPx = geometry.outerRadiusPx,
                        innerRadiusPx = geometry.innerRadiusPx,
                        flipVertical = true,
                        mirrorHorizontal = isRtl,
                    )
                    drawPath(bottomPath, color = tertiaryColor)
                }
            }
        }
    }
}

/**
 * Concave LCARS vertical elbow rail for expanded desktop floaters, anchored flush beneath the
 * titlebar elbow badge (`outerRadiusPx = 0f`) with a concave quarter-arc cut curving smoothly into
 * the vertical body spine in both LTR and RTL layouts.
 */
@Composable
fun LcarsFloaterElbowRail(
    color: Color,
    spineWidth: Dp,
    innerRadius: Dp,
    railWidth: Dp,
    modifier: Modifier = Modifier,
) {
    Canvas(
        modifier = modifier
            .fillMaxHeight()
            .width(railWidth),
    ) {
        if (size.width <= 0f || size.height <= 0f) return@Canvas
        val spineWidthPx = spineWidth.toPx().coerceIn(0f, size.width)
        val maxInnerRadiusPx = minOf(
            (size.width - spineWidthPx).coerceAtLeast(0f),
            size.height,
        )
        val innerRadiusPx = innerRadius.toPx().coerceIn(0f, maxInnerRadiusPx)
        val elbowPath = buildLcarsElbowPath(
            widthPx = size.width,
            heightPx = size.height,
            spineWidthPx = spineWidthPx,
            barHeightPx = 0f,
            outerRadiusPx = 0f,
            innerRadiusPx = innerRadiusPx,
            flipVertical = false,
            mirrorHorizontal = layoutDirection == LayoutDirection.Rtl,
        )
        drawPath(
            path = elbowPath,
            color = color,
        )
    }
}
