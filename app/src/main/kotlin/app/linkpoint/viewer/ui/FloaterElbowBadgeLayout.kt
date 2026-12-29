package app.linkpoint.viewer.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.linkpoint.viewer.theme.ResolvedFloaterChrome
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.fitLcarsElbowLabelStyle
import app.linkpoint.viewer.ui.components.resolveLcarsElbowLabelStyle
import kotlin.math.ceil

internal const val FLOATER_ELBOW_BADGE_MAX_WIDTH_DP = 68

/**
 * Resolves the maximum outer width allowed for the decorative LCARS floater elbow badge container
 * (excluding the trailing separator), always honoring [elbowWidth] as a lower bound.
 */
internal fun resolveFloaterElbowBadgeMaxWidth(
    elbowWidth: Dp,
    maxWidth: Dp = FLOATER_ELBOW_BADGE_MAX_WIDTH_DP.dp,
): Dp = maxOf(elbowWidth.coerceAtLeast(0.dp), maxWidth.coerceAtLeast(0.dp))

/**
 * Resolves the bounded decorative [TextStyle] for a floater LCARS elbow badge by converting
 * [letterSpacingEm] into `sp` relative to [baseStyle] and delegating to
 * [resolveLcarsElbowLabelStyle] so glyph scaling caps at `1.35x` and tracking stays normalized
 * in dp.
 */
internal fun resolveFloaterElbowBadgeLabelStyle(
    baseStyle: TextStyle,
    letterSpacingEm: Float,
    fontScale: Float,
): TextStyle {
    val baseLetterSpacing = if (baseStyle.fontSize.isSp) {
        (baseStyle.fontSize.value * letterSpacingEm).sp
    } else {
        letterSpacingEm.em
    }
    return resolveLcarsElbowLabelStyle(
        baseStyle = baseStyle,
        baseLetterSpacing = baseLetterSpacing,
        fontScale = fontScale,
    )
}

@Immutable
internal data class FloaterElbowBadgeLayout(
    val effectiveFontScale: Float,
    val maxBadgeWidth: Dp,
    val hasSeparator: Boolean,
    val labelStyle: TextStyle,
    val estimatedTotalWidth: Dp?,
)

/**
 * Resolves the bounded LCARS floater elbow badge typography, max width, and first-frame estimated
 * total width (badge box + horizontal padding + optional separator) without performing any text
 * measurement for non-LCARS themes where [chrome.elbowBadge.visible] is `false`.
 */
@Composable
internal fun rememberFloaterElbowBadgeLayout(
    chrome: ResolvedFloaterChrome,
    horizontalPadding: Dp,
): FloaterElbowBadgeLayout {
    val effectiveFontScale = currentEffectiveFontScale()
    val maxBadgeWidth = resolveFloaterElbowBadgeMaxWidth(chrome.elbowBadge.elbowWidth)
    val baseStyle = MaterialTheme.typography.labelSmall
    if (!chrome.elbowBadge.visible) {
        return FloaterElbowBadgeLayout(
            effectiveFontScale = effectiveFontScale,
            maxBadgeWidth = maxBadgeWidth,
            hasSeparator = false,
            labelStyle = baseStyle,
            estimatedTotalWidth = null,
        )
    }

    val density = LocalDensity.current
    val hasSeparator = chrome.elbowBadge.separatorColor != Color.Unspecified &&
        chrome.elbowBadge.separatorColor.alpha > 0f &&
        chrome.elbowBadge.separatorWidth > 0.dp
    val separatorWidth = if (hasSeparator) chrome.elbowBadge.separatorWidth else 0.dp
    val textMeasurer = rememberTextMeasurer()
    val boundedStyle = resolveFloaterElbowBadgeLabelStyle(
        baseStyle = baseStyle,
        letterSpacingEm = chrome.elbowBadge.letterSpacingEm,
        fontScale = effectiveFontScale,
    )
    val availableLabelWidthDp = (maxBadgeWidth - (horizontalPadding * 2)).coerceAtLeast(0.dp)
    val label = chrome.elbowBadge.label
    val fittedStyle = if (label.isNotEmpty()) {
        val measuredPx = textMeasurer.measure(
            text = label,
            style = boundedStyle,
            maxLines = 1,
            softWrap = false,
        ).size.width
        val measuredLabelWidthDp = ceil(measuredPx / density.density).dp + 2.dp
        val fitted = fitLcarsElbowLabelStyle(
            style = boundedStyle,
            measuredWidth = measuredLabelWidthDp,
            availableWidth = availableLabelWidthDp,
            fontScale = effectiveFontScale,
        )
        if (fitted != boundedStyle && availableLabelWidthDp > 0.dp) {
            val remeasuredPx = textMeasurer.measure(
                text = label,
                style = fitted,
                maxLines = 1,
                softWrap = false,
            ).size.width
            val remeasuredWidthDp = ceil(remeasuredPx / density.density).dp + 2.dp
            if (remeasuredWidthDp > availableLabelWidthDp) {
                fitLcarsElbowLabelStyle(
                    style = fitted,
                    measuredWidth = remeasuredWidthDp,
                    availableWidth = availableLabelWidthDp,
                    fontScale = effectiveFontScale,
                )
            } else {
                fitted
            }
        } else {
            fitted
        }
    } else {
        boundedStyle
    }
    val fittedLabelWidthDp = if (label.isNotEmpty()) {
        val measuredPx = textMeasurer.measure(
            text = label,
            style = fittedStyle,
            maxLines = 1,
            softWrap = false,
        ).size.width
        ceil(measuredPx / density.density).dp
    } else {
        0.dp
    }
    val boxWidth = (fittedLabelWidthDp + (horizontalPadding * 2))
        .coerceIn(chrome.elbowBadge.elbowWidth, maxBadgeWidth)
    return FloaterElbowBadgeLayout(
        effectiveFontScale = effectiveFontScale,
        maxBadgeWidth = maxBadgeWidth,
        hasSeparator = hasSeparator,
        labelStyle = fittedStyle,
        estimatedTotalWidth = boxWidth + separatorWidth,
    )
}
