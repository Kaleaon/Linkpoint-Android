package app.linkpoint.viewer.ui

import androidx.compose.runtime.Immutable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.DesktopHeaderStyle
import app.linkpoint.viewer.theme.ResolvedFloaterChrome

/**
 * Returns whether an expanded desktop floater should emit a separate [ThemedHorizontalDivider]
 * below its titlebar row. Headers that already draw their own bottom rule (`RULE`, `EDITORIAL`,
 * `TERMINAL_BAR`, `STARGATE_TACTICAL`), omit header rules (`FLAT`), or join the titlebar badge
 * directly to the body rail (`LCARS_ELBOW`) return `false` to prevent double or severing dividers.
 */
fun shouldEmitFloaterHeaderDivider(headerStyle: DesktopHeaderStyle): Boolean = headerStyle != DesktopHeaderStyle.FLAT &&
    headerStyle != DesktopHeaderStyle.RULE &&
    headerStyle != DesktopHeaderStyle.EDITORIAL &&
    headerStyle != DesktopHeaderStyle.TERMINAL_BAR &&
    headerStyle != DesktopHeaderStyle.LCARS_ELBOW &&
    headerStyle != DesktopHeaderStyle.STARGATE_TACTICAL

/**
 * Resolves the bottom rule stroke width for [DesktopHeaderStyle.RULE] floater titlebars.
 * Returns `0.dp` when [shaded] is `true` so the titlebar rule does not overlap the outer bottom
 * frame border. When expanded, preserves `2.dp` active and `1.dp` inactive strokes in standard
 * mode, and scales to `3.dp` active and `2.dp` inactive strokes in High Contrast mode so active
 * indicators stay thicker than `2.dp` High Contrast structural hairlines.
 */
fun resolveRuleHeaderStrokeWidth(
    isActive: Boolean,
    highContrast: Boolean = false,
    shaded: Boolean = false,
): Dp = when {
    shaded -> 0.dp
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
fun resolveTerminalBarHeaderRuleStrokeWidth(
    chrome: ResolvedFloaterChrome,
    shaded: Boolean,
): Dp = if (shaded) {
    0.dp
} else {
    chrome.borderWidth.coerceAtLeast(1.dp)
}

@Immutable
data class EditorialHeaderRuleGeometry(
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
fun resolveEditorialHeaderRuleGeometry(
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

@Immutable
data class StargateHeaderRuleGeometry(
    val dividerStrokeWidth: Dp,
    val chevronStripHeight: Dp,
    val horizontalInset: Dp = 8.dp,
    val verticalPadding: Dp = 2.dp,
    val chevronCount: Int = 7,
    val activeChevronIndex: Int = 0,
)

/**
 * Resolves the tactical header divider and chevron telemetry strip geometry for
 * [DesktopHeaderStyle.STARGATE_TACTICAL] floater titlebars.
 *
 * Returns `null` when [shaded] is `true` (so the bottom rule does not collide with the outer
 * chamfered tactical frame) or when [chrome.headerStyle] is not
 * [DesktopHeaderStyle.STARGATE_TACTICAL]. Scales rule stroke width and chevron strip height up
 * for focused and High Contrast states.
 */
fun resolveStargateHeaderRuleGeometry(
    chrome: ResolvedFloaterChrome,
    shaded: Boolean,
    highContrast: Boolean = false,
): StargateHeaderRuleGeometry? {
    if (shaded || chrome.headerStyle != DesktopHeaderStyle.STARGATE_TACTICAL) return null
    val effectiveHighContrast = highContrast || chrome.borderWidth >= 2.dp
    val dividerStrokeWidth = when {
        effectiveHighContrast && chrome.isActive -> 3.dp
        effectiveHighContrast -> 2.dp
        chrome.isActive -> maxOf(2.dp, chrome.borderWidth)
        else -> chrome.borderWidth.coerceAtLeast(1.dp)
    }
    val chevronStripHeight = when {
        effectiveHighContrast && chrome.isActive -> 5.dp
        effectiveHighContrast -> 4.dp
        chrome.isActive -> 4.dp
        else -> 3.dp
    }
    val chevronCount = 7
    val activeChevronIndex = if (chrome.isActive) chevronCount - 1 else 0
    return StargateHeaderRuleGeometry(
        dividerStrokeWidth = dividerStrokeWidth,
        chevronStripHeight = chevronStripHeight,
        chevronCount = chevronCount,
        activeChevronIndex = activeChevronIndex,
    )
}
