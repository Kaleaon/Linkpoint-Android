package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isFinite
import androidx.compose.ui.unit.isSpecified
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.PackFontRegistry
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.viewerPluralStringResource
import kotlinx.coroutines.flow.map

/**
 * Formats an unread badge count as `"1"`..`"99"` or `"99+"`, returning `null` for `<= 0`.
 */
fun formatShellBadgeCount(count: Int): String? = when {
    count <= 0 -> null
    count > 99 -> "99+"
    else -> count.toString()
}

/**
 * Casing transform for localized primary navigation tab labels.
 */
enum class ShellTabLabelCasing {
    DEFAULT,
    UPPERCASE,
    LOWERCASE,
}

/**
 * Returns `true` when this [LayoutPack] uses monospace or Terminal compact navigation labels that
 * require abbreviated compact tab labels up to [SHELL_COMPACT_MONOSPACE_SHORT_LABEL_WIDTH_THRESHOLD].
 */
fun LayoutPack.usesMonospaceCompactNavLabels(): Boolean = navChrome == NavChrome.BOTTOM_TERMINAL ||
    bodyFontFamily == PackFontRegistry.JETBRAINS_MONO ||
    bodyFontFamily == PackFontRegistry.SHARE_TECH_MONO ||
    bodyFontFamily == PackFontRegistry.MONOSPACE

/**
 * Returns `true` when a compact bottom bar tab should render its abbreviated
 * [NavDestination.compactShortLabelRes] instead of full [NavDestination.labelRes]:
 * non-scrollable compact bars below `400.dp` (or below `480.dp` for monospace/Terminal bars),
 * never wide rails or scrollable bars.
 */
fun shouldUseCompactShortTabLabel(
    windowWidthDp: Dp,
    isScrollable: Boolean,
    useRailLabel: Boolean = false,
    useMonospaceShortLabelThreshold: Boolean = false,
): Boolean {
    if (useRailLabel || isScrollable) return false
    val threshold = if (useMonospaceShortLabelThreshold) {
        SHELL_COMPACT_MONOSPACE_SHORT_LABEL_WIDTH_THRESHOLD
    } else {
        SHELL_COMPACT_NARROW_WIDTH_THRESHOLD
    }
    return windowWidthDp < threshold
}

/**
 * Computes the horizontal width (in [Dp]) reserved by an inline [ShellTabBadge] pill plus its
 * adjacent spacing [gap] inside a compact navigation tab `Row`. Returns `0.dp` when [badgeCount]
 * produces no badge so unbadged tabs are not penalized.
 */
@Composable
fun rememberInlineTabBadgeReservedWidthDp(
    badgeCount: Int,
    gap: Dp = LocalLinkpointLook.current.densityTokens.microSpacing,
): Dp {
    val label = formatShellBadgeCount(badgeCount) ?: return 0.dp
    val density = LocalDensity.current
    val microSpacing = LocalLinkpointDensity.current.microSpacing
    val badgeStyle = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold)
    val textMeasurer = rememberTextMeasurer()
    return remember(label, badgeStyle, microSpacing, gap, density, textMeasurer) {
        val badgeTextWidthPx = textMeasurer.measure(
            text = label,
            style = badgeStyle,
            maxLines = 1,
            softWrap = false,
        ).size.width
        val pillWidthDp = (with(density) { badgeTextWidthPx.toDp() } + microSpacing * 2).coerceAtLeast(16.dp)
        pillWidthDp + gap.coerceAtLeast(0.dp)
    }
}

/**
 * Computes the extra horizontal width (in [Dp]) added by [ShellBadgedTabIcon] beyond its base
 * [iconSize] when [badgeCount] is positive, accounting for [resolveShellTabBadgeClearance] and the
 * measured badge pill width. Returns `0.dp` when [badgeCount] is `<= 0`.
 */
@Composable
fun rememberInlineBadgedTabIconExtraWidthDp(
    badgeCount: Int,
    iconSize: Dp = 16.dp,
): Dp {
    val label = formatShellBadgeCount(badgeCount) ?: return 0.dp
    val density = LocalDensity.current
    val microSpacing = LocalLinkpointDensity.current.microSpacing
    val fontScale = currentEffectiveFontScale()
    val badgeStyle = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold)
    val textMeasurer = rememberTextMeasurer()
    return remember(label, badgeCount, iconSize, fontScale, badgeStyle, microSpacing, density, textMeasurer) {
        val badgeTextWidthPx = textMeasurer.measure(
            text = label,
            style = badgeStyle,
            maxLines = 1,
            softWrap = false,
        ).size.width
        val pillWidthDp = (with(density) { badgeTextWidthPx.toDp() } + microSpacing * 2).coerceAtLeast(16.dp)
        val clearance = resolveShellTabBadgeClearance(
            fontScale = fontScale,
            iconSize = iconSize,
            badgeCount = badgeCount,
        )
        val endClearanceDp = if (iconSize <= SHELL_TAB_BADGE_COMPACT_ICON_THRESHOLD) {
            maxOf(clearance.end, pillWidthDp)
        } else {
            clearance.end
        }
        // ShellBadgedTabIcon reserves at least endClearanceDp on the trailing side (and shrinks
        // start clearance first under tight bounds), so its minimum extra width over iconSize is
        // endClearanceDp.
        endClearanceDp
    }
}

/**
 * Measures the non-scrollable compact tab labels for [items] against the equal-weight slot text
 * budget and returns `true` when any tab would still visually overflow (for example at elevated
 * font scales, with longer customized labels, with leading Start controls, with inline icons or
 * unread badges, or in unshortened locales), allowing [AdaptiveCompactNavBar] to fall back to
 * horizontal scrolling with full unclipped labels.
 */
@Composable
fun rememberCompactNavBarNeedsOverflowScroll(
    items: List<NavDestination>,
    labelStyle: TextStyle,
    casing: ShellTabLabelCasing,
    barHorizontalPadding: Dp,
    interTabSpacing: Dp,
    tabHorizontalPadding: Dp,
    activePrefix: String = "",
    availableWidthDp: Dp = LocalCompactNavBarAvailableWidth.current ?: rememberCompactNavBarAvailableWidthDp(),
    useMonospaceShortLabelThreshold: Boolean = LocalLinkpointLayout.current.usesMonospaceCompactNavLabels(),
    leadingReservedWidthDp: Dp = 0.dp,
    inlineIconReservedWidthDp: Dp = 0.dp,
    inlineBadgeReservedWidthDp: Dp = 0.dp,
    perTabInlineReservedWidthDp: ((NavDestination) -> Dp)? = null,
    trailingReservedWidthDp: Dp = 0.dp,
): Boolean {
    if (items.isEmpty() || availableWidthDp <= 0.dp) return false
    val density = LocalDensity.current
    val textBudgetDp = computeCompactNavBarSlotTextBudgetDp(
        availableWidthDp = availableWidthDp,
        itemCount = items.size,
        barHorizontalPadding = barHorizontalPadding,
        interTabSpacing = interTabSpacing,
        tabHorizontalPadding = tabHorizontalPadding,
        leadingReservedWidthDp = leadingReservedWidthDp,
        inlineIconReservedWidthDp = inlineIconReservedWidthDp,
        inlineBadgeReservedWidthDp = inlineBadgeReservedWidthDp,
        trailingReservedWidthDp = trailingReservedWidthDp,
    )
    val textBudgetPx = with(density) { textBudgetDp.toPx() }.toInt()
    val perTabExtraReservedPx = items.map { dest ->
        val extraDp = perTabInlineReservedWidthDp?.invoke(dest)?.coerceAtLeast(0.dp) ?: 0.dp
        with(density) { extraDp.toPx() }.toInt()
    }
    val useCompactShortLabel = shouldUseCompactShortTabLabel(
        windowWidthDp = availableWidthDp,
        isScrollable = false,
        useRailLabel = false,
        useMonospaceShortLabelThreshold = useMonospaceShortLabelThreshold,
    )
    val labels = items.map { dest ->
        val raw = stringResource(
            resolveTabLabelRes(
                destination = dest,
                useRailLabel = false,
                useCompactShortLabel = useCompactShortLabel,
            ),
        )
        when (casing) {
            ShellTabLabelCasing.DEFAULT -> raw
            ShellTabLabelCasing.UPPERCASE -> raw.uppercase()
            ShellTabLabelCasing.LOWERCASE -> raw.lowercase()
        }
    }
    val textMeasurer = rememberTextMeasurer()
    return remember(labels, labelStyle, activePrefix, textBudgetPx, perTabExtraReservedPx, textMeasurer) {
        val prefixWidthPx = if (activePrefix.isNotEmpty()) {
            textMeasurer.measure(
                text = activePrefix,
                style = labelStyle,
                maxLines = 1,
                softWrap = false,
            ).size.width
        } else {
            0
        }
        labels.indices.any { index ->
            val labelWidthPx = textMeasurer.measure(
                text = labels[index],
                style = labelStyle,
                maxLines = 1,
                softWrap = false,
            ).size.width
            val effectiveBudgetPx = (textBudgetPx - perTabExtraReservedPx[index]).coerceAtLeast(0)
            prefixWidthPx + labelWidthPx > effectiveBudgetPx
        }
    }
}

/**
 * Resolves the localized string resource for a [NavDestination] tab label.
 */
fun resolveTabLabelRes(
    destination: NavDestination,
    useRailLabel: Boolean = false,
    useCompactShortLabel: Boolean = false,
): Int = when {
    useRailLabel -> destination.railLabelRes
    useCompactShortLabel -> destination.compactShortLabelRes
    else -> destination.labelRes
}

/**
 * Preserves the full localized destination name ([NavDestination.labelRes]) in TalkBack semantics
 * whenever a narrow non-scrollable compact tab displays an abbreviated [NavDestination.compactShortLabelRes].
 */
@Composable
fun Modifier.compactTabFullLabelSemantics(
    destination: NavDestination,
    isScrollable: Boolean = LocalCompactNavBarScrollable.current ?: rememberShouldScrollCompactNavBar(),
    useMonospaceShortLabelThreshold: Boolean = LocalLinkpointLayout.current.usesMonospaceCompactNavLabels(),
): Modifier {
    val windowWidthDp = LocalCompactNavBarAvailableWidth.current ?: rememberCompactNavBarAvailableWidthDp()
    if (destination.compactShortLabelRes == destination.labelRes ||
        !shouldUseCompactShortTabLabel(
            windowWidthDp = windowWidthDp,
            isScrollable = isScrollable,
            useMonospaceShortLabelThreshold = useMonospaceShortLabelThreshold,
        )
    ) {
        return this
    }
    val shortLabel = stringResource(destination.compactShortLabelRes)
    val fullLabel = stringResource(destination.labelRes)
    if (shortLabel.equals(fullLabel, ignoreCase = true)) {
        return this
    }
    return semantics { contentDescription = fullLabel }
}

/**
 * Returns true when [destination]'s [NavDestination.railLabelRes] is an abbreviated or symbolic
 * form of [NavDestination.labelRes] (such as `Inv`, `Muted`, or `L$`) that needs the full
 * localized name attached for TalkBack, as opposed to longer or distinct rail labels such as
 * `3D World` or `Friends`.
 */
fun hasAbbreviatedRailLabel(destination: NavDestination): Boolean = when (destination) {
    NavDestination.INVENTORY,
    NavDestination.MUTE_LIST,
    NavDestination.TRANSACTIONS,
    -> destination.railLabelRes != destination.labelRes

    else -> false
}

/**
 * Preserves the full localized destination name ([NavDestination.labelRes]) in TalkBack semantics
 * whenever a navigation rail tab displays an abbreviated [NavDestination.railLabelRes], while
 * leaving non-abbreviated rail labels (`3D World`, `Friends`) and child badge semantics intact.
 */
@Composable
fun Modifier.railTabFullLabelSemantics(
    destination: NavDestination,
): Modifier {
    if (!hasAbbreviatedRailLabel(destination)) {
        return this
    }
    val railLabel = stringResource(destination.railLabelRes)
    val fullLabel = stringResource(destination.labelRes)
    if (railLabel.equals(fullLabel, ignoreCase = true)) {
        return this
    }
    return semantics { contentDescription = fullLabel }
}

/**
 * Resolves a [NavDestination]'s localized label from `strings_shell.xml` and applies [casing].
 *
 * Non-scrollable narrow compact bars (`< 400.dp`, or `< 480.dp` for monospace/Terminal bars)
 * resolve [NavDestination.compactShortLabelRes] while preserving full [NavDestination.labelRes]
 * in TalkBack semantics and in scrollable or wide-rail layouts. Callers outside compact tab
 * strips (such as overflow menus or status strips) can pass `allowCompactShortLabel = false`
 * to always resolve [NavDestination.labelRes] with the requested [casing].
 */
@Composable
fun localizedTabLabel(
    destination: NavDestination,
    casing: ShellTabLabelCasing = ShellTabLabelCasing.DEFAULT,
    useRailLabel: Boolean = false,
    useMonospaceShortLabelThreshold: Boolean = LocalLinkpointLayout.current.usesMonospaceCompactNavLabels(),
    allowCompactShortLabel: Boolean = true,
): String {
    val windowWidthDp = LocalCompactNavBarAvailableWidth.current ?: rememberCompactNavBarAvailableWidthDp()
    val isScrollable = LocalCompactNavBarScrollable.current ?: rememberShouldScrollCompactNavBar()
    val useCompactShortLabel = allowCompactShortLabel && shouldUseCompactShortTabLabel(
        windowWidthDp = windowWidthDp,
        isScrollable = isScrollable,
        useRailLabel = useRailLabel,
        useMonospaceShortLabelThreshold = useMonospaceShortLabelThreshold,
    )
    val raw = stringResource(
        resolveTabLabelRes(
            destination = destination,
            useRailLabel = useRailLabel,
            useCompactShortLabel = useCompactShortLabel,
        ),
    )
    return when (casing) {
        ShellTabLabelCasing.DEFAULT -> raw
        ShellTabLabelCasing.UPPERCASE -> raw.uppercase()
        ShellTabLabelCasing.LOWERCASE -> raw.lowercase()
    }
}

/** Resolved container and foreground colors for [ShellTabBadge]. */
@Immutable
data class ShellTabBadgeColors(
    val container: Color,
    val content: Color,
)

/**
 * Resolves WCAG-compliant container and content colors for [ShellTabBadge].
 *
 * Inactive badges keep `primaryContainer` / `onPrimaryContainer` in standard mode and enforce
 * [ColorContrast.textFloor] (`7.0:1`) against `primaryContainer` when [highContrast] is enabled.
 * Active badges keep `primary` / `onPrimary` when `primary` meets [ColorContrast.chromeFloor]
 * (`3.0:1`, or `4.5:1` in High Contrast) against [activeTabContainerColor] (defaulting to
 * `primaryContainer`). Otherwise, the badge container is adjusted with
 * [ColorContrast.ensureMinContrast] (falling back to `onPrimaryContainer` if needed) and the badge
 * text is chosen with [ColorContrast.bestOnColor] at [ColorContrast.textFloor] (`4.5:1`, or
 * `7.0:1` in High Contrast).
 */
fun resolveShellTabBadgeColors(
    colorScheme: ColorScheme,
    active: Boolean,
    activeTabContainerColor: Color = colorScheme.primaryContainer,
    highContrast: Boolean = false,
): ShellTabBadgeColors {
    val chromeFloor = ColorContrast.chromeFloor(highContrast)
    val textFloor = ColorContrast.textFloor(highContrast)
    if (!active) {
        val content = if (highContrast) {
            ColorContrast.bestOnColor(
                container = colorScheme.primaryContainer,
                preferred = colorScheme.onPrimaryContainer,
                alternate = colorScheme.onSurface,
                minRatio = textFloor,
            )
        } else {
            colorScheme.onPrimaryContainer
        }
        return ShellTabBadgeColors(
            container = colorScheme.primaryContainer,
            content = content,
        )
    }
    val tabContainer = if (activeTabContainerColor.isSpecified && activeTabContainerColor.alpha > 0f) {
        activeTabContainerColor
    } else {
        colorScheme.primaryContainer
    }
    if (ColorContrast.contrastRatio(colorScheme.primary, tabContainer) >= chromeFloor) {
        return ShellTabBadgeColors(
            container = colorScheme.primary,
            content = ColorContrast.bestOnColor(
                container = colorScheme.primary,
                preferred = colorScheme.onPrimary,
                alternate = colorScheme.onPrimaryContainer,
                minRatio = textFloor,
            ),
        )
    }
    val adjustedContainer = ColorContrast.ensureMinContrast(
        fg = colorScheme.primary,
        bg = tabContainer,
        minRatio = chromeFloor,
    )
    val resolvedContainer = if (ColorContrast.contrastRatio(adjustedContainer, tabContainer) >= chromeFloor) {
        adjustedContainer
    } else {
        colorScheme.onPrimaryContainer
    }
    val resolvedContent = ColorContrast.bestOnColor(
        container = resolvedContainer,
        preferred = colorScheme.onPrimary,
        alternate = colorScheme.primaryContainer,
        minRatio = textFloor,
    )
    return ShellTabBadgeColors(
        container = resolvedContainer,
        content = resolvedContent,
    )
}

/**
 * High-contrast unread count pill badge for primary navigation tabs across all 17 shells.
 * Uses [MaterialTheme.colorScheme] tokens by default (or an explicit contrast-verified
 * [badgeColors] override when supplied by a shell) and attaches localized unread count
 * semantics so TalkBack announces unread counts consistently with [NotificationBellButton].
 */
@Composable
fun ShellTabBadge(
    count: Int,
    destination: NavDestination,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    activeTabContainerColor: Color = Color.Unspecified,
    testTag: String = "nav_tab_badge_${destination.testTagKey}",
    badgeColors: ShellTabBadgeColors? = null,
) {
    val label = formatShellBadgeCount(count) ?: return
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val unreadSemantics = viewerPluralStringResource("shell_tab_unread_count", "%1\$d unread", "%1\$d unread", count, count)
    val resolvedBadgeColors = badgeColors ?: resolveShellTabBadgeColors(
        colorScheme = cs,
        active = active,
        activeTabContainerColor = activeTabContainerColor,
        highContrast = look.highContrast,
    )

    ThemedSurface(
        // A functional count must render the calibrated pair, not a decorative glass/card fill.
        role = ThemedSurfaceRole.BADGE,
        shape = look.badgeShape,
        containerColor = resolvedBadgeColors.container,
        contentColor = resolvedBadgeColors.content,
        applySurfaceTreatment = false,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        modifier = modifier
            .defaultMinSize(minWidth = 16.dp, minHeight = 16.dp)
            .testTag(testTag)
            .clearAndSetSemantics { stateDescription = unreadSemantics },
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.microSpacing, vertical = 1.dp),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private val SHELL_TAB_BADGE_MIN_HEIGHT: Dp = 16.dp
private val SHELL_TAB_BADGE_BASE_TOP_CLEARANCE: Dp = 5.dp
private val SHELL_TAB_BADGE_END_CLEARANCE: Dp = 8.dp
private val SHELL_TAB_BADGE_COMPACT_ICON_THRESHOLD: Dp = 16.dp
private val SHELL_TAB_BADGE_COMPACT_BASE_END_CLEARANCE: Dp = 16.dp
private val SHELL_TAB_BADGE_COMPACT_TWO_DIGIT_EXTRA: Dp = 5.dp
private val SHELL_TAB_BADGE_COMPACT_THREE_CHAR_EXTRA: Dp = 10.dp
private val SHELL_TAB_BADGE_COMPACT_MAX_END_CLEARANCE: Dp = 32.dp

/**
 * Reserved clearance inside [ShellBadgedTabIcon] so [ShellTabBadge] stays within the icon container
 * and clipped [ShellTabSurface] boundaries without relying on unguarded negative offsets.
 */
@Immutable
data class ShellTabBadgeClearance(
    val top: Dp,
    val end: Dp,
)

/**
 * Computes reserved top and end clearance for [ShellTabBadge], scaling top clearance with effective
 * [fontScale] as the badge grows taller than its `16.dp` minimum height.
 *
 * Compact icons (`<= 16.dp`) reserve at least `16.dp` of end clearance—growing for multi-digit
 * badges and enlarged font scales while staying capped for narrow tab keys—so the badge clears the
 * icon horizontally without exceeding compact vertical height budgets.
 */
fun resolveShellTabBadgeClearance(
    fontScale: Float = 1f,
    iconSize: Dp = 20.dp,
    badgeCount: Int = 0,
): ShellTabBadgeClearance {
    val safeFontScale = if (fontScale.isFinite()) fontScale.coerceAtLeast(1f) else 1f
    val badgeHeightGrowth = (SHELL_TAB_BADGE_MIN_HEIGHT * (safeFontScale - 1f)).coerceAtLeast(0.dp)
    val endClearance = if (iconSize <= SHELL_TAB_BADGE_COMPACT_ICON_THRESHOLD) {
        val digitExtra = when {
            badgeCount >= 100 -> SHELL_TAB_BADGE_COMPACT_THREE_CHAR_EXTRA
            badgeCount >= 10 -> SHELL_TAB_BADGE_COMPACT_TWO_DIGIT_EXTRA
            else -> 0.dp
        }
        val baseCompactEnd = SHELL_TAB_BADGE_COMPACT_BASE_END_CLEARANCE + digitExtra
        val scaledCompactEnd = baseCompactEnd + baseCompactEnd * ((safeFontScale - 1f) * 0.4f)
        scaledCompactEnd.coerceIn(
            SHELL_TAB_BADGE_COMPACT_BASE_END_CLEARANCE,
            SHELL_TAB_BADGE_COMPACT_MAX_END_CLEARANCE,
        )
    } else {
        SHELL_TAB_BADGE_END_CLEARANCE
    }
    return ShellTabBadgeClearance(
        top = SHELL_TAB_BADGE_BASE_TOP_CLEARANCE + badgeHeightGrowth * 0.5f,
        end = endClearance,
    )
}

/**
 * Renders a primary navigation tab icon with an optional top-end [ShellTabBadge] overlay.
 *
 * When [badgeCount] is positive, top clearance and symmetric horizontal clearance are reserved
 * inside the container so the icon glyph stays horizontally centered while the top-end badge
 * remains inside clipped [ShellTabSurface] boundaries across LTR, RTL, and enlarged font scales.
 * If the parent's bounded width is narrower than `iconSize + 2 * clearance.end` (for example,
 * compact phone bottom tabs displaying `99+` at enlarged font scales), full trailing badge
 * clearance and icon width are preserved while start clearance shrinks gracefully to fit.
 */
@Composable
fun ShellBadgedTabIcon(
    destination: NavDestination,
    badgeCount: Int,
    tint: Color,
    modifier: Modifier = Modifier,
    iconSize: Dp = 20.dp,
    active: Boolean = false,
    activeTabContainerColor: Color = Color.Unspecified,
    badgeColors: ShellTabBadgeColors? = null,
) {
    val showBadge = badgeCount > 0
    if (!showBadge) {
        Box(
            modifier = modifier,
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = destination.icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier
                    .size(iconSize)
                    .testTag("nav_tab_icon_glyph_${destination.testTagKey}"),
            )
        }
        return
    }
    val clearance = resolveShellTabBadgeClearance(
        fontScale = currentEffectiveFontScale(),
        iconSize = iconSize,
        badgeCount = badgeCount,
    )
    Layout(
        modifier = modifier,
        content = {
            Icon(
                imageVector = destination.icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier
                    .size(iconSize)
                    .testTag("nav_tab_icon_glyph_${destination.testTagKey}"),
            )
            ShellTabBadge(
                count = badgeCount,
                destination = destination,
                active = active,
                activeTabContainerColor = activeTabContainerColor,
                badgeColors = badgeColors,
            )
        },
    ) { measurables, constraints ->
        val childConstraints = constraints.copy(minWidth = 0, minHeight = 0)
        val iconPlaceable = measurables[0].measure(childConstraints)
        val badgePlaceable = measurables.getOrNull(1)?.measure(childConstraints)
        val topClearancePx = clearance.top.roundToPx()
        val badgeWidth = badgePlaceable?.width ?: 0
        val badgeHeight = badgePlaceable?.height ?: 0
        val endClearancePx = if (iconSize <= SHELL_TAB_BADGE_COMPACT_ICON_THRESHOLD) {
            maxOf(clearance.end.roundToPx(), badgeWidth)
        } else {
            clearance.end.roundToPx()
        }
        val maxStartClearancePx = if (constraints.hasBoundedWidth) {
            (constraints.maxWidth - iconPlaceable.width - endClearancePx).coerceAtLeast(0)
        } else {
            endClearancePx
        }
        val startClearancePx = endClearancePx.coerceAtMost(maxStartClearancePx)
        val iconPaddedWidth = startClearancePx + iconPlaceable.width + endClearancePx
        val iconPaddedHeight = topClearancePx + iconPlaceable.height
        val width = constraints.constrainWidth(maxOf(iconPaddedWidth, badgeWidth))
        val height = constraints.constrainHeight(maxOf(iconPaddedHeight, badgeHeight))
        layout(width, height) {
            val paddedStart = (width - iconPaddedWidth) / 2
            val paddedTop = (height - iconPaddedHeight) / 2
            iconPlaceable.placeRelative(
                x = paddedStart + startClearancePx,
                y = paddedTop + topClearancePx,
            )
            badgePlaceable?.placeRelative(
                x = width - badgeWidth,
                y = 0,
            )
        }
    }
}
