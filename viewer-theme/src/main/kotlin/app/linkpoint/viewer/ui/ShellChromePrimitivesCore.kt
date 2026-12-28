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
