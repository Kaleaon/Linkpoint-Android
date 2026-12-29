package app.linkpoint.viewer.theme

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Resolves a structural hairline rule width, stepping up to at least `2.dp` when High Contrast
 * mode is enabled while preserving [baseWidth] in standard mode.
 */
fun resolveHighContrastHairlineWidth(
    highContrast: Boolean,
    baseWidth: Dp = 1.dp,
): Dp = if (highContrast) baseWidth.coerceAtLeast(2.dp) else baseWidth

/**
 * Resolves the baseline bottom hairline stroke width for `SegStyle.TEXT` segmented bars and tabs.
 */
fun resolveSegmentedTextHairlineWidth(look: ResolvedLook): Dp = look.controlBorderWidth

/**
 * Resolves the active tab underline stroke width for `SegStyle.TEXT` segmented bars, stepping up
 * from `2.dp` to `3.dp` in High Contrast mode so active indicators stay thicker than `2.dp`
 * baseline hairlines.
 */
fun resolveSegmentedTextActiveUnderlineWidth(look: ResolvedLook): Dp = if (look.highContrast) 3.dp else 2.dp
