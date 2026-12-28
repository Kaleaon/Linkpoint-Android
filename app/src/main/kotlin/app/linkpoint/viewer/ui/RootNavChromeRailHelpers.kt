package app.linkpoint.viewer.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LocalLinkpointLayout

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
    useWideRail: Boolean,
): List<NavDestination> {
    val effectiveNavChrome = resolveEffectiveNavChrome(
        requested = LocalLinkpointLayout.current.navChrome,
        keypadActive = LocalKeypadMode.current.isKeypadActive,
    )
    return resolveVisibleNavDestinations(
        navLayout = navLayout,
        useWideRail = useWideRail,
        effectiveNavChrome = effectiveNavChrome,
    )
}

@Composable
internal fun DesktopMoreModalContent(
    host: ViewerHost,
    visibleNavDestinations: List<NavDestination>,
    onDismiss: () -> Unit,
    onSelectNavDestination: (NavDestination) -> Unit,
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
    )
}

internal fun resolveRuleAndRailBaseHeaderHeight(mergeHeaderIntoRail: Boolean): Dp = if (mergeHeaderIntoRail) 104.dp else 56.dp

internal fun resolveRuleAndRailMinHeaderHeight(
    mergeHeaderIntoRail: Boolean,
    fontScale: Float = 1f,
): Dp {
    val safeFontScale = if (fontScale.isFinite()) fontScale.coerceAtLeast(1f) else 1f
    // Compressed header column: 2dp top padding + 2-line labelSmall wordmark (32dp * fontScale)
    // + 2dp spacer + 2dp accent bar + 2dp spacer.
    val compressedWordmarkBlockHeight = 8.dp + 32.dp * safeFontScale
    return if (mergeHeaderIntoRail) {
        SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT + compressedWordmarkBlockHeight
    } else {
        compressedWordmarkBlockHeight
    }
}

/**
 * Resolves a WCAG 2.1 AA non-text contrast (>= 3.0:1) active tab indicator color for
 * [RuleAndRailShell]'s wide left rail bar and compact bottom bar stripe against
 * [primaryContainer].
 *
 * Keeps raw [primary] when it already meets [ColorContrast.WCAG_AA_CHROME] against
 * [primaryContainer], falls back to [onPrimaryContainer] when [primary] fails, and adjusts
 * lightness via [ColorContrast.ensureMinContrast] if neither token passes on a custom theme.
 */
internal fun resolveRuleAndRailActiveTabIndicatorColor(
    primary: Color,
    primaryContainer: Color,
    onPrimaryContainer: Color,
): Color = ColorContrast.bestOnColor(
    container = primaryContainer,
    preferred = primary,
    alternate = onPrimaryContainer,
    minRatio = ColorContrast.WCAG_AA_CHROME,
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
