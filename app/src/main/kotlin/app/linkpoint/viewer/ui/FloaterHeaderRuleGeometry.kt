package app.linkpoint.viewer.ui

import androidx.compose.runtime.Immutable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.DesktopHeaderStyle
import app.linkpoint.viewer.theme.ResolvedFloaterChrome

/**
 * Returns whether an expanded desktop floater should emit a separate [ThemedHorizontalDivider]
 * below its titlebar row. Headers that already draw their own bottom rule (`RULE`, `EDITORIAL`,
 * `TERMINAL_BAR`), omit header rules (`FLAT`), or join the titlebar badge directly to the body
 * rail (`LCARS_ELBOW`) return `false` to prevent double or severing dividers.
 */
internal fun shouldEmitFloaterHeaderDivider(headerStyle: DesktopHeaderStyle): Boolean = headerStyle != DesktopHeaderStyle.FLAT &&
    headerStyle != DesktopHeaderStyle.RULE &&
    headerStyle != DesktopHeaderStyle.EDITORIAL &&
    headerStyle != DesktopHeaderStyle.TERMINAL_BAR &&
    headerStyle != DesktopHeaderStyle.LCARS_ELBOW

/**
 * Resolves the bottom rule stroke width for [DesktopHeaderStyle.RULE] floater titlebars.
 * Preserves `2.dp` active and `1.dp` inactive strokes in standard mode, and scales to `3.dp`
 * active and `2.dp` inactive strokes in High Contrast mode so active indicators stay thicker
 * than `2.dp` High Contrast structural hairlines.
 */
internal fun resolveRuleHeaderStrokeWidth(
    isActive: Boolean,
    highContrast: Boolean = false,
): Dp = when {
    highContrast && isActive -> 3.dp
    highContrast -> 2.dp
    isActive -> 2.dp
    else -> 1.dp
}

/**
 * Resolves the bottom rule stroke width for [DesktopHeaderStyle.TERMINAL_BAR] floater titlebars.
 * Returns `0.dp` when [shaded] is `true` so the titlebar rule does not overlap the outer bottom
 * frame border, and matches [ResolvedFloaterChrome.borderWidth] (at least `1.dp`, scaling to
 * `2.dp` in High Contrast) when expanded.
 */
internal fun resolveTerminalBarHeaderRuleStrokeWidth(
    chrome: ResolvedFloaterChrome,
    shaded: Boolean,
): Dp = if (shaded) {
    0.dp
} else {
    chrome.borderWidth.coerceAtLeast(1.dp)
}

@Immutable
internal data class EditorialHeaderRuleGeometry(
    val primaryStrokeWidth: Dp,
    val secondaryStrokeWidth: Dp,
    val gap: Dp = 2.dp,
    val inset: Dp = 8.dp,
)

/**
 * Resolves the double bottom rule geometry for [DesktopHeaderStyle.EDITORIAL] floater titlebars.
 * Returns `null` when [shaded] is `true` so the titlebar rules do not overlap the outer bottom
 * frame border, preserves the `1.5.dp`/`0.5.dp` editorial pair in standard mode, and scales both
 * strokes to at least [ResolvedFloaterChrome.borderWidth] (`>= 2.dp`) in High Contrast mode.
 */
internal fun resolveEditorialHeaderRuleGeometry(
    chrome: ResolvedFloaterChrome,
    shaded: Boolean,
    highContrast: Boolean = false,
): EditorialHeaderRuleGeometry? {
    if (shaded) return null
    val effectiveHighContrast = highContrast || chrome.borderWidth >= 2.dp
    val baseStroke = chrome.borderWidth.coerceAtLeast(1.dp)
    return if (effectiveHighContrast) {
        val scaledBase = baseStroke.coerceAtLeast(2.dp)
        EditorialHeaderRuleGeometry(
            primaryStrokeWidth = (scaledBase * 1.5f).coerceAtLeast(2.dp),
            secondaryStrokeWidth = scaledBase,
        )
    } else {
        EditorialHeaderRuleGeometry(
            primaryStrokeWidth = maxOf(1.5.dp, baseStroke),
            secondaryStrokeWidth = 0.5.dp,
        )
    }
}
