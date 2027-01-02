package app.linkpoint.viewer.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.isFinite
import androidx.compose.ui.unit.isSpecified
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.ColorContrast
import kotlin.math.ceil

@Composable
internal fun rememberRootNavigationLayoutProjection(host: ViewerHost): NavigationLayoutProjection {
    val navigationLayoutSettings by host.navigationLayoutSettings.collectAsStateWithLifecycle()
    val compactGroupsSlot by host.compactGroupsSlot.collectAsStateWithLifecycle()
    return remember(navigationLayoutSettings, compactGroupsSlot) {
        navigationLayoutSettings.toProjection(compactGroupsSlot = compactGroupsSlot)
    }
}

@Composable
internal fun resolveCurrentVisibleNavDestinations(
    navLayout: NavigationLayoutProjection,
    chromeMode: RenderedNavChromeMode = LocalRenderedNavChromeMode.current,
): List<NavDestination> = resolveVisibleNavDestinations(
    navLayout = navLayout,
    chromeMode = chromeMode,
)

@Composable
internal fun DesktopMoreModalContent(
    host: ViewerHost,
    visibleNavDestinations: List<NavDestination>,
    onDismiss: () -> Unit,
    onSelectNavDestination: (NavDestination) -> Unit,
    destinationBadges: Map<NavDestination, Int> = emptyMap(),
) {
    MoreScreen(
        host = host,
        returnDestination = NavDestination.WORLD,
        onReturnToDestination = { onDismiss() },
        visibleNavDestinations = visibleNavDestinations,
        onSelectNavDestination = { target ->
            onDismiss()
            onSelectNavDestination(target)
        },
        destinationBadges = destinationBadges,
    )
}

internal fun resolveRuleAndRailBaseHeaderHeight(
    mergeHeaderIntoRail: Boolean,
    fontScale: Float = 1f,
    labelLineHeight: Dp = SHELL_FIT_RAIL_SINGLE_LINE_TEXT_HEIGHT,
    activeSafetyPillCount: Int = 0,
    safetyPillSpacing: Dp = SHELL_COMPACT_RAIL_HEADER_STACK_GAP,
): Dp {
    val safeFontScale = if (fontScale.isFinite()) fontScale.coerceAtLeast(1f) else 1f
    val safeLabelLineHeight = sanitizeRailItemBudgetDp(labelLineHeight)
        .let { if (it > 0.dp) it else SHELL_FIT_RAIL_SINGLE_LINE_TEXT_HEIGHT }
    // Uncompressed header column: 2dp microSpacing + 2-line labelSmall wordmark (2 * labelLineHeight * fontScale)
    // + 6dp spacer + 2dp accent bar + 6dp spacer.
    val uncompressedWordmarkBlockHeight = maxOf(56.dp, 16.dp + safeLabelLineHeight * 2f * safeFontScale)
    return if (mergeHeaderIntoRail) {
        val compactHeaderHeight = resolveCompactRailHeaderSectionHeight(
            activeSafetyPillCount = activeSafetyPillCount,
            pillSpacing = safetyPillSpacing,
        )
        compactHeaderHeight + uncompressedWordmarkBlockHeight
    } else {
        uncompressedWordmarkBlockHeight
    }
}

internal fun resolveRuleAndRailMinHeaderHeight(
    mergeHeaderIntoRail: Boolean,
    fontScale: Float = 1f,
    labelLineHeight: Dp = SHELL_FIT_RAIL_SINGLE_LINE_TEXT_HEIGHT,
    activeSafetyPillCount: Int = 0,
    safetyPillSpacing: Dp = SHELL_COMPACT_RAIL_HEADER_STACK_GAP,
): Dp {
    val safeFontScale = if (fontScale.isFinite()) fontScale.coerceAtLeast(1f) else 1f
    val safeLabelLineHeight = sanitizeRailItemBudgetDp(labelLineHeight)
        .let { if (it > 0.dp) it else SHELL_FIT_RAIL_SINGLE_LINE_TEXT_HEIGHT }
    // Compressed header column: 2dp top padding + 2-line labelSmall wordmark (2 * labelLineHeight * fontScale)
    // + 2dp spacer + 2dp accent bar + 2dp spacer.
    val compressedWordmarkBlockHeight = 8.dp + safeLabelLineHeight * 2f * safeFontScale
    return if (mergeHeaderIntoRail) {
        val compactHeaderHeight = resolveCompactRailHeaderSectionHeight(
            activeSafetyPillCount = activeSafetyPillCount,
            pillSpacing = safetyPillSpacing,
        )
        compactHeaderHeight + compressedWordmarkBlockHeight
    } else {
        compressedWordmarkBlockHeight
    }
}

private val VERTICAL_RAIL_TAB_BADGE_MIN_HEIGHT = 16.dp
private val VERTICAL_RAIL_TAB_BADGE_VERTICAL_PADDING = 2.dp

private fun sanitizeRailItemBudgetDp(value: Dp): Dp = if (value.isSpecified && value.isFinite) value.coerceAtLeast(0.dp) else 0.dp

/**
 * Shared badge- and typography-aware minimum height resolver for vertical-stack wide-screen rail
 * items across all 16 vertical-stack shells.
 *
 * Sums compressed vertical padding, the badged icon slot height
 * (`maxOf(minIconSlotHeight, iconHeight + badgeTopClearance, badgeHeight)` matching
 * [ShellBadgedTabIcon] and [ShellTabBadge]), inter-slot spacing, scaled single-line `labelSmall`
 * text height, and optional leading or trailing chrome height. Subtracts
 * [resolveShellRailScaledFloorIncrement] because [computeFitRailMetrics] adds that increment back
 * to `primaryItemMinHeight`, while clamping to [SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT] (`48.dp`).
 */
internal fun resolveVerticalRailItemMinHeight(
    fontScale: Float = 1f,
    labelLineHeight: Dp = SHELL_FIT_RAIL_SINGLE_LINE_TEXT_HEIGHT,
    compressedVerticalPadding: Dp = 4.dp,
    iconHeight: Dp = 18.dp,
    minIconSlotHeight: Dp = 0.dp,
    interSlotSpacing: Dp = 0.dp,
    extraChromeHeight: Dp = 0.dp,
): Dp {
    val safeFontScale = if (fontScale.isFinite()) fontScale.coerceAtLeast(1f) else 1f
    val safeLabelLineHeight = sanitizeRailItemBudgetDp(labelLineHeight)
        .let { if (it > 0.dp) it else SHELL_FIT_RAIL_SINGLE_LINE_TEXT_HEIGHT }
    val safeVerticalPadding = sanitizeRailItemBudgetDp(compressedVerticalPadding)
    val safeIconHeight = sanitizeRailItemBudgetDp(iconHeight)
    val safeMinIconSlotHeight = sanitizeRailItemBudgetDp(minIconSlotHeight)
    val safeInterSlotSpacing = sanitizeRailItemBudgetDp(interSlotSpacing)
    val safeExtraChromeHeight = sanitizeRailItemBudgetDp(extraChromeHeight)

    val scaledLabelHeight = ceil((safeLabelLineHeight.value * safeFontScale).toDouble()).toFloat().dp
    val badgeTopClearance = resolveShellTabBadgeClearance(
        fontScale = safeFontScale,
        iconSize = safeIconHeight,
    ).top
    val badgeHeight = maxOf(
        VERTICAL_RAIL_TAB_BADGE_MIN_HEIGHT,
        scaledLabelHeight + VERTICAL_RAIL_TAB_BADGE_VERTICAL_PADDING,
    )
    val badgedIconHeight = maxOf(
        safeMinIconSlotHeight,
        safeIconHeight + badgeTopClearance,
        badgeHeight,
    )
    val compressedBadgedTabHeight = ceil(
        (
            safeVerticalPadding +
                badgedIconHeight +
                safeInterSlotSpacing +
                scaledLabelHeight +
                safeExtraChromeHeight
            ).value.toDouble(),
    ).toFloat().dp
    val scaledFloorIncrement = resolveShellRailScaledFloorIncrement(
        fontScale = safeFontScale,
        labelLineHeight = safeLabelLineHeight,
    )
    return (compressedBadgedTabHeight - scaledFloorIncrement).coerceAtLeast(SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT)
}

/**
 * Resolves the uppercase header title letter spacing for [RuleAndRailShell].
 *
 * Preserves the signature architectural tracking (`0.35.em` on wide top-level headers and
 * `0.25.em` on compact and subscreen headers) at standard `1.0x` font scale and widths
 * `>= 360.dp`, while tightening tracking when the header collapses (`collapseHeader`), under large
 * accessibility font scales (`>= COMPACT_FONT_SCALE_BREAKPOINT`), or on ultra-compact widths
 * (`< 360.dp`) so uppercase titles stay legible beside header controls without premature ellipsis.
 */
internal fun resolveRuleAndRailTitleLetterSpacing(
    isWide: Boolean,
    isSubscreen: Boolean,
    collapseHeader: Boolean,
    fontScale: Float,
    isUltraCompactWidth: Boolean,
): TextUnit {
    val safeFontScale = if (fontScale.isFinite()) fontScale.coerceAtLeast(1f) else 1f
    val constrained = collapseHeader ||
        safeFontScale >= COMPACT_FONT_SCALE_BREAKPOINT ||
        isUltraCompactWidth
    if (!constrained) {
        return if (isWide && !isSubscreen) 0.35.em else 0.25.em
    }
    return when {
        safeFontScale >= 2.0f -> 0.em
        safeFontScale >= COMPACT_FONT_SCALE_BREAKPOINT || isUltraCompactWidth -> 0.08.em
        else -> 0.12.em
    }
}

/**
 * Resolves a non-text contrast active tab indicator color meeting [chromeFloor] for
 * [RuleAndRailShell]'s wide left rail bar and compact bottom bar stripe against
 * [primaryContainer].
 *
 * Keeps raw [primary] when it already meets [chromeFloor] against [primaryContainer], falls back
 * to [onPrimaryContainer] when [primary] fails, and adjusts lightness via
 * [ColorContrast.ensureMinContrast] if neither token passes on a custom theme.
 */
internal fun resolveRuleAndRailActiveTabIndicatorColor(
    primary: Color,
    primaryContainer: Color,
    onPrimaryContainer: Color,
    chromeFloor: Double = ColorContrast.WCAG_AA_CHROME,
): Color = ColorContrast.bestOnColor(
    container = primaryContainer,
    preferred = primary,
    alternate = onPrimaryContainer,
    minRatio = chromeFloor,
)

/**
 * Resolves an opaque active tab border color for [CompactDockShell] that meets [chromeFloor]
 * against both the active tab fill ([primaryContainer]) and the surrounding rail/dock surface
 * ([surfaceContainerLow]).
 */
internal fun resolveCompactDockActiveTabBorderColor(
    primary: Color,
    primaryContainer: Color,
    surfaceContainerLow: Color,
    chromeFloor: Double,
): Color = ColorContrast.ensureMinContrastAgainstAll(
    fg = primary,
    backgrounds = listOf(primaryContainer, surfaceContainerLow),
    minRatio = chromeFloor,
)
