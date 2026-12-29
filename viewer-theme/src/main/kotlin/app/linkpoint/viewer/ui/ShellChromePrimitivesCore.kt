package app.linkpoint.viewer.ui

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Resolves a structural chrome divider/rule stroke width from [borderWidth], falling back to
 * [fallback] when a pack declares `0.dp` panel borders.
 */
fun resolveShellRuleWidth(
    borderWidth: Dp,
    fallback: Dp = 1.dp,
): Dp = if (borderWidth > 0.dp) borderWidth else fallback

/**
 * Resolves a structural shell chrome rule width that also honors [controlBorderWidth] in
 * High Contrast mode (for example `2.dp` when system High Contrast is active).
 */
fun resolveHighContrastShellRuleWidth(
    layoutBorderWidth: Dp,
    controlBorderWidth: Dp,
    fallback: Dp = 1.dp,
): Dp = maxOf(resolveShellRuleWidth(layoutBorderWidth, fallback), controlBorderWidth)
