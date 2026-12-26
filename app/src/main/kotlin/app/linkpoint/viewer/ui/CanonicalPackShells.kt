package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedVerticalDivider
import app.linkpoint.viewer.ui.components.roundedTactileBevel
import app.linkpoint.viewer.ui.components.sheetTopShapeFor

/** Resolved surface, foreground, and indicator colors for a [SwissGridShell] navigation tab. */
@Immutable
internal data class SwissGridTabColors(
    val container: Color,
    val content: Color,
    val indicator: Color,
)

/** Modular spacing increments for [SwissGridShell] derived from `spacingUnit` and `panelGap`. */
@Immutable
internal data class SwissGridSpacingTokens(
    val railContentVerticalPadding: Dp,
    val railItemSpacing: Dp,
    val wordmarkBottomSpacing: Dp,
    val headerHorizontalPadding: Dp,
    val headerVerticalPadding: Dp,
)

internal fun resolveSwissGridTabColors(
    colorScheme: ColorScheme,
    active: Boolean,
): SwissGridTabColors = if (active) {
    SwissGridTabColors(
        container = colorScheme.primaryContainer,
        content = colorScheme.onPrimaryContainer,
        indicator = colorScheme.onPrimaryContainer,
    )
} else {
    SwissGridTabColors(
        container = Color.Transparent,
        content = colorScheme.onSurfaceVariant,
        indicator = Color.Transparent,
    )
}

internal fun resolveSwissGridWordmarkColor(colorScheme: ColorScheme): Color = ColorContrast.ensureMinContrast(
    fg = colorScheme.onSurface,
    bg = colorScheme.surfaceContainerLow,
    minRatio = ColorContrast.WCAG_AA_TEXT,
)

internal fun resolveSwissGridSpacing(
    spacingUnit: Dp,
    panelGap: Dp,
): SwissGridSpacingTokens = SwissGridSpacingTokens(
    railContentVerticalPadding = spacingUnit * 0.5f,
    railItemSpacing = spacingUnit * 0.25f,
    wordmarkBottomSpacing = spacingUnit * 0.5f,
    headerHorizontalPadding = panelGap,
    headerVerticalPadding = spacingUnit * 0.5f,
)

internal val SWISS_GRID_WORDMARK_BASE_HEIGHT: Dp = 56.dp
internal val SWISS_GRID_WORDMARK_MIN_LINE_BLOCK_HEIGHT: Dp = 32.dp

internal fun resolveSwissGridBaseHeaderHeight(mergeHeaderIntoRail: Boolean): Dp = if (mergeHeaderIntoRail) 104.dp else 56.dp

internal fun resolveSwissGridRailChromeBudget(
    baseGap: Dp,
    mergeHeaderIntoRail: Boolean,
    dividerThickness: Dp,
    fontScale: Float = 1f,
): ShellRailChromeBudget = resolveShellRailChromeBudget(
    baseGap = baseGap,
    mergeHeaderIntoRail = mergeHeaderIntoRail,
    dividerThickness = dividerThickness,
    customBaseHeaderHeight = SWISS_GRID_WORDMARK_BASE_HEIGHT,
    customMinHeaderFontScaledHeight = SWISS_GRID_WORDMARK_MIN_LINE_BLOCK_HEIGHT,
    fontScale = fontScale,
)

/**
 * International Typographic Style shell: persistent left rail, strict 0dp corners,
 * hairline 1dp rules, and grotesque typography.
 */
@Composable
internal fun SwissGridShell(
    state: ShellChromeState,
    content: @Composable () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val navShape = state.look.navIndicatorShape
    val spacingUnit = state.layout.spacingUnit
    val listSpacing = state.look.listSpacing
    val packGeometry = state.packGeometry
    val panelGap = packGeometry.panelGapDp.dp
    val dockBarHeight = packGeometry.dockBarHeightDp.dp
    val chromeRuleWidth = resolveShellRuleWidth(state.layout.borderWidth)
    val chromeElevation = resolveShellChromeElevation(state.look.shadowPolicy, state.look.cardElevation)
    val swissSpacing = resolveSwissGridSpacing(spacingUnit = spacingUnit, panelGap = panelGap)
    val compactPolicy = rememberShellCompactHeightPolicy(state)

    Row(
        modifier = Modifier
            .fillMaxSize()
            .background(cs.background)
            .testTag("shell_swiss_root"),
    ) {
        if (compactPolicy.useStartRail) {
            val railBudget = resolveSwissGridRailChromeBudget(
                baseGap = swissSpacing.railItemSpacing,
                mergeHeaderIntoRail = compactPolicy.mergeHeaderIntoRail,
                dividerThickness = chromeRuleWidth,
                fontScale = currentEffectiveFontScale(),
            )
            ScrollableShellRail(
                baseWidth = resolvePackRailBaseWidth(packGeometry),
                modifier = Modifier
                    .fillMaxHeight()
                    .background(cs.surfaceContainerLow)
                    .shadow(chromeElevation, RectangleShape)
                    .testTag("shell_swiss_rail"),
                contentPadding = PaddingValues(vertical = swissSpacing.railContentVerticalPadding),
                baseGap = swissSpacing.railItemSpacing,
                baseItemHeight = 68.dp,
                baseHeaderHeight = railBudget.baseHeaderHeight,
                minHeaderHeight = railBudget.minHeaderHeight,
                primaryItemMinHeight = SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT,
                secondaryItemMinHeight = SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT,
                extraFixedHeight = railBudget.extraFixedHeight,
                horizontalAlignment = Alignment.CenterHorizontally,
                overflowFadeColor = cs.surfaceContainerLow,
            ) {
                val isCompressed = fitMetrics.compressionPass > 0
                if (compactPolicy.mergeHeaderIntoRail) {
                    ShellCompactRailHeaderSection(state = state)
                    ThemedHorizontalDivider(thickness = chromeRuleWidth)
                }
                ShellStackedRailWordmark(
                    state = state,
                    modifier = Modifier
                        .padding(
                            start = swissSpacing.railItemSpacing,
                            end = swissSpacing.railItemSpacing,
                            bottom = if (isCompressed) 0.dp else swissSpacing.wordmarkBottomSpacing,
                        )
                        .testTag("shell_swiss_wordmark"),
                    foregroundColor = cs.onSurface,
                    surfaceColor = cs.surfaceContainerLow,
                )
                NavDestination.ALL_ITEMS.forEach { dest ->
                    val active = state.isDestinationActive(dest)
                    val badgeCount = state.badgeCount(dest)
                    val tabColors = resolveSwissGridTabColors(cs, active)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .railItemModifier(selected = active, destination = dest)
                            .clip(navShape)
                            .background(tabColors.container)
                            .shellTabSelectable(
                                selected = active,
                                shape = navShape,
                                onClick = { state.onSelectDestination(dest) },
                            )
                            .shellChatDropTarget(state, dest, navShape)
                            .testTag("nav_tab_${dest.testTagKey}"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .width(3.dp)
                                .height(32.dp)
                                .background(tabColors.indicator)
                                .then(
                                    if (active) {
                                        Modifier.testTag("nav_tab_indicator_${dest.testTagKey}")
                                    } else {
                                        Modifier
                                    },
                                ),
                        )
                        if (isCompressed) {
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(vertical = 2.dp, horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing, Alignment.CenterHorizontally),
                            ) {
                                ShellBadgedTabIcon(
                                    destination = dest,
                                    badgeCount = badgeCount,
                                    tint = tabColors.content,
                                    iconSize = 18.dp,
                                    active = active,
                                    activeTabContainerColor = tabColors.container,
                                )
                                Text(
                                    text = localizedTabLabel(dest, useRailLabel = true),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                                    color = tabColors.content,
                                    textAlign = TextAlign.Center,
                                    softWrap = true,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false),
                                )
                            }
                        } else {
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(vertical = LocalLinkpointDensity.current.menuItemVerticalPadding, horizontal = 4.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                            ) {
                                ShellBadgedTabIcon(
                                    destination = dest,
                                    badgeCount = badgeCount,
                                    tint = tabColors.content,
                                    iconSize = 20.dp,
                                    active = active,
                                    activeTabContainerColor = tabColors.container,
                                )
                                Text(
                                    text = localizedTabLabel(dest, useRailLabel = true),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                                    color = tabColors.content,
                                    textAlign = TextAlign.Center,
                                    softWrap = true,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
            ThemedVerticalDivider(thickness = chromeRuleWidth)
        }
        ShellScaffoldFrame(
            state = state,
            modifier = Modifier.weight(1f),
            containerColor = cs.background,
            topBar = {
                ShellTopBarFrame(
                    host = state.host,
                    modifier = Modifier.background(cs.surface),
                ) {
                    ShellHeaderWithBottomRule(
                        overlayRule = compactPolicy.collapseHeaderToSingleLine,
                        rule = { ThemedHorizontalDivider(thickness = chromeRuleWidth) },
                    ) {
                        ShellHeaderRow(
                            state = state,
                            modifier = Modifier.padding(
                                horizontal = swissSpacing.headerHorizontalPadding,
                                vertical = if (compactPolicy.collapseHeaderToSingleLine) 0.dp else swissSpacing.headerVerticalPadding,
                            ),
                            titleStyle = MaterialTheme.typography.titleLarge,
                            titleColor = cs.onSurface,
                            titleFontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            },
            bottomBar = {
                ShellBottomBarContainer(
                    minHeight = dockBarHeight,
                    color = cs.surfaceContainerLow,
                    modifier = Modifier.testTag("shell_swiss_bar"),
                ) {
                    ThemedHorizontalDivider(thickness = chromeRuleWidth)
                    AdaptiveCompactNavBar(
                        items = NavDestination.COMPACT_ITEMS,
                        selectedItem = state.selectedDestination.compactSelection(),
                        contentPadding = PaddingValues(horizontal = (spacingUnit * 0.125f).coerceIn(0.dp, 4.dp)),
                        horizontalArrangement = Arrangement.Start,
                        scrollHorizontalArrangement = Arrangement.spacedBy((listSpacing * 0.25f).coerceIn(0.dp, 4.dp)),
                    ) { dest, itemModifier, isScrollable ->
                        val active = state.selectedDestination.compactSelection() == dest
                        val tabColors = resolveSwissGridTabColors(cs, active)
                        Column(
                            modifier = itemModifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 52.dp)
                                .clip(navShape)
                                .background(tabColors.container)
                                .shellTabSelectable(
                                    selected = active,
                                    shape = navShape,
                                    onClick = { state.onSelectDestination(dest) },
                                )
                                .semantics { selected = active }
                                .testTag("nav_tab_${dest.testTagKey}"),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(3.dp)
                                    .background(tabColors.indicator),
                            )
                            Column(
                                modifier = Modifier.padding(
                                    vertical = 5.dp,
                                    horizontal = if (isScrollable) LocalLinkpointDensity.current.listSpacing else 2.dp,
                                ),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                            ) {
                                ShellBadgedTabIcon(
                                    destination = dest,
                                    badgeCount = state.badgeCount(dest),
                                    tint = tabColors.content,
                                    iconSize = 18.dp,
                                    active = active,
                                    activeTabContainerColor = tabColors.container,
                                )
                                Text(
                                    text = localizedTabLabel(dest),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                                    color = tabColors.content,
                                    maxLines = 1,
                                    softWrap = !isScrollable,
                                    overflow = if (isScrollable) TextOverflow.Clip else TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            },
            content = content,
        )
    }
}

/**
 * Raw web brutalism shell: 0dp sharp corners, 1dp hard-bordered boxes,
 * exposed structure, and monospace display headers.
 */
@Composable
internal fun BrutalistShell(
    state: ShellChromeState,
    content: @Composable () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val navShape = state.look.navIndicatorShape
    val spacingUnit = state.layout.spacingUnit
    val listSpacing = state.look.listSpacing
    val packGeometry = state.packGeometry
    val panelGap = packGeometry.panelGapDp.dp
    val dockBarHeight = packGeometry.dockBarHeightDp.dp
    val chromeBorder = state.look.panelBorder
    val chromeRuleWidth = resolveShellRuleWidth(state.layout.borderWidth)
    val chromeElevation = resolveShellChromeElevation(state.look.shadowPolicy, state.look.cardElevation)
    val compactPolicy = rememberShellCompactHeightPolicy(state)

    Row(
        modifier = Modifier
            .fillMaxSize()
            .background(cs.background)
            .testTag("shell_brutalist_root"),
    ) {
        if (compactPolicy.useStartRail) {
            val railBaseGap = (panelGap * 0.5f).coerceIn(0.dp, 4.dp)
            val railBudget = resolveShellRailChromeBudget(
                baseGap = railBaseGap,
                mergeHeaderIntoRail = compactPolicy.mergeHeaderIntoRail,
                dividerThickness = chromeRuleWidth,
            )
            ScrollableShellRail(
                baseWidth = resolvePackRailBaseWidth(packGeometry),
                modifier = Modifier
                    .fillMaxHeight()
                    .background(cs.surface)
                    .shadow(chromeElevation, RectangleShape)
                    .testTag("shell_brutalist_rail"),
                contentPadding = PaddingValues(vertical = (spacingUnit * 0.25f).coerceIn(0.dp, 4.dp)),
                baseGap = railBaseGap,
                baseItemHeight = 66.dp,
                baseHeaderHeight = railBudget.baseHeaderHeight,
                minHeaderHeight = railBudget.minHeaderHeight,
                extraFixedHeight = railBudget.extraFixedHeight,
                overflowFadeColor = cs.surface,
            ) {
                val isCompressed = fitMetrics.compressionPass > 0
                if (compactPolicy.mergeHeaderIntoRail) {
                    ShellCompactRailHeaderSection(state = state)
                    ThemedHorizontalDivider(thickness = chromeRuleWidth, color = cs.outline)
                }
                NavDestination.ALL_ITEMS.forEach { dest ->
                    val active = state.isDestinationActive(dest)
                    ShellTabSurface(
                        selected = active,
                        shape = navShape,
                        color = if (active) cs.primary else cs.surface,
                        contentColor = if (active) cs.onPrimary else cs.onSurface,
                        border = chromeBorder ?: state.look.borderStroke(cs.outline, chromeRuleWidth),
                        onClick = { state.onSelectDestination(dest) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .railItemModifier(selected = active, destination = dest)
                            .shellChatDropTarget(state, dest, navShape)
                            .testTag("nav_tab_${dest.testTagKey}"),
                    ) {
                        if (isCompressed) {
                            Row(
                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing, Alignment.CenterHorizontally),
                            ) {
                                ShellBadgedTabIcon(
                                    destination = dest,
                                    badgeCount = state.badgeCount(dest),
                                    tint = if (active) cs.onPrimary else cs.onSurface,
                                    iconSize = 18.dp,
                                    active = active,
                                )
                                Text(
                                    text = localizedTabLabel(dest, ShellTabLabelCasing.UPPERCASE, useRailLabel = true),
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontFamily = state.layout.displayFontFamily,
                                        letterSpacing = state.layout.headerLetterSpacing.sp,
                                    ),
                                    fontWeight = FontWeight.Bold,
                                    textAlign = TextAlign.Center,
                                    softWrap = true,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false),
                                )
                            }
                        } else {
                            Column(
                                modifier = Modifier.padding(6.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center,
                            ) {
                                ShellBadgedTabIcon(
                                    destination = dest,
                                    badgeCount = state.badgeCount(dest),
                                    tint = if (active) cs.onPrimary else cs.onSurface,
                                    iconSize = 18.dp,
                                    active = active,
                                )
                                Text(
                                    text = localizedTabLabel(dest, ShellTabLabelCasing.UPPERCASE, useRailLabel = true),
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontFamily = state.layout.displayFontFamily,
                                        letterSpacing = state.layout.headerLetterSpacing.sp,
                                    ),
                                    fontWeight = FontWeight.Bold,
                                    textAlign = TextAlign.Center,
                                    softWrap = true,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
            ThemedVerticalDivider(thickness = chromeRuleWidth, color = cs.outline)
        }

        ShellScaffoldFrame(
            state = state,
            modifier = Modifier.weight(1f),
            containerColor = cs.background,
            topBar = {
                ShellTopBarFrame(
                    host = state.host,
                    modifier = Modifier.background(cs.surface),
                ) {
                    ShellHeaderWithBottomRule(
                        overlayRule = compactPolicy.collapseHeaderToSingleLine,
                        rule = { ThemedHorizontalDivider(thickness = chromeRuleWidth, color = cs.outline) },
                    ) {
                        ShellHeaderRow(
                            state = state,
                            modifier = if (compactPolicy.collapseHeaderToSingleLine) {
                                Modifier.padding(horizontal = spacingUnit, vertical = 0.dp)
                            } else {
                                Modifier.padding(horizontal = spacingUnit, vertical = spacingUnit)
                            },
                            titleText = state.title.uppercase(),
                            subtitleText = state.subtitle.uppercase(),
                            titleStyle = MaterialTheme.typography.titleMedium,
                            titleColor = cs.onSurface,
                            titleFontWeight = FontWeight.Bold,
                        )
                    }
                }
            },
            bottomBar = {
                ShellBottomBarContainer(
                    minHeight = dockBarHeight,
                    color = cs.surface,
                    modifier = Modifier.testTag("shell_brutalist_bar"),
                ) {
                    ThemedHorizontalDivider(thickness = chromeRuleWidth, color = cs.outline)
                    AdaptiveCompactNavBar(
                        contentPadding = PaddingValues(horizontal = (spacingUnit * 0.25f).coerceIn(0.dp, 4.dp)),
                        horizontalArrangement = Arrangement.Start,
                        scrollHorizontalArrangement = Arrangement.spacedBy((listSpacing * 0.25f).coerceIn(0.dp, 4.dp)),
                    ) {
                        val scrollableBar = isScrollable
                        NavDestination.COMPACT_ITEMS.forEach { dest ->
                            val active = state.selectedDestination.compactSelection() == dest
                            val itemModifier = Modifier.adaptiveItemModifier(selected = active)
                            ShellTabSurface(
                                selected = active,
                                shape = navShape,
                                color = if (active) cs.primary else cs.surface,
                                contentColor = if (active) cs.onPrimary else cs.onSurface,
                                onClick = { state.onSelectDestination(dest) },
                                modifier = itemModifier
                                    .defaultMinSize(minHeight = dockBarHeight)
                                    .compactTabFullLabelSemantics(destination = dest, isScrollable = scrollableBar)
                                    .semantics { selected = active }
                                    .testTag("nav_tab_${dest.testTagKey}"),
                            ) {
                                Column(
                                    modifier = Modifier.padding(
                                        vertical = 6.dp,
                                        horizontal = if (scrollableBar) LocalLinkpointDensity.current.listSpacing else 2.dp,
                                    ),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.Center,
                                ) {
                                    ShellBadgedTabIcon(
                                        destination = dest,
                                        badgeCount = state.badgeCount(dest),
                                        tint = if (active) cs.onPrimary else cs.onSurface,
                                        iconSize = 18.dp,
                                        active = active,
                                    )
                                    Text(
                                        text = localizedTabLabel(dest, ShellTabLabelCasing.UPPERCASE),
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontFamily = state.layout.displayFontFamily,
                                            letterSpacing = state.layout.headerLetterSpacing.sp,
                                        ),
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        softWrap = !scrollableBar,
                                        overflow = if (scrollableBar) TextOverflow.Clip else TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            },
            content = content,
        )
    }
}

/**
 * Tactile Skeuomorph shell: deep rounded corners, filled segmented bottom bar,
 * and soft physical surface hierarchy.
 */
@Composable
internal fun SkeuomorphShell(
    state: ShellChromeState,
    content: @Composable () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val pack = state.layout
    val navShape = state.look.navIndicatorShape
    val spacingUnit = state.layout.spacingUnit
    val listSpacing = state.look.listSpacing
    val packGeometry = state.packGeometry
    val panelGap = packGeometry.panelGapDp.dp
    val dockBarHeight = packGeometry.dockBarHeightDp.dp
    val chromeBorder = state.look.panelBorder
    val chromeRuleWidth = resolveShellRuleWidth(state.layout.borderWidth)
    val chromeElevation = resolveShellChromeElevation(state.look.shadowPolicy, state.look.cardElevation)
    val compactPolicy = rememberShellCompactHeightPolicy(state)
    val railShape = LookResolver.railTrailingEdgeShapeFor(pack)
    val topBarShape = LookResolver.topBarBottomShapeFor(pack, compactPolicy.useStartRail)

    Row(
        modifier = Modifier
            .fillMaxSize()
            .background(cs.background)
            .testTag("shell_skeuomorph_root"),
    ) {
        if (compactPolicy.useStartRail) {
            val railBaseGap = (panelGap * 0.75f).coerceIn(4.dp, 8.dp)
            val railBudget = resolveShellRailChromeBudget(
                baseGap = railBaseGap,
                mergeHeaderIntoRail = compactPolicy.mergeHeaderIntoRail,
                dividerThickness = chromeRuleWidth,
            )
            DecoratedScrollableShellRail(
                color = cs.surfaceContainerHigh,
                baseWidth = resolvePackRailBaseWidth(packGeometry),
                shape = railShape,
                border = chromeBorder ?: state.look.borderStroke(cs.outlineVariant, chromeRuleWidth),
                tonalElevation = chromeElevation,
                shadowElevation = chromeElevation,
                applySystemBarPadding = true,
                applySurfaceTreatment = true,
                modifier = Modifier.testTag("shell_skeuomorph_rail"),
                // guardrail-allow-literal-content-padding: layout pack density clamp bounds
                contentPadding = PaddingValues((spacingUnit * 0.6f).coerceIn(6.dp, 10.dp)),
                baseGap = railBaseGap,
                baseItemHeight = 66.dp,
                baseHeaderHeight = railBudget.baseHeaderHeight,
                minHeaderHeight = railBudget.minHeaderHeight,
                extraFixedHeight = railBudget.extraFixedHeight,
            ) {
                val isCompressed = fitMetrics.compressionPass > 0
                if (compactPolicy.mergeHeaderIntoRail) {
                    ShellCompactRailHeaderSection(state = state)
                    ThemedHorizontalDivider(thickness = chromeRuleWidth)
                }
                NavDestination.ALL_ITEMS.forEach { dest ->
                    val active = state.isDestinationActive(dest)
                    ShellTabSurface(
                        selected = active,
                        shape = navShape,
                        color = if (active) cs.primary else cs.surfaceContainer,
                        contentColor = if (active) cs.onPrimary else cs.onSurface,
                        border = state.look.borderStroke(if (active) cs.primary else cs.outlineVariant, chromeRuleWidth),
                        onClick = { state.onSelectDestination(dest) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .railItemModifier(selected = active, destination = dest)
                            .clip(navShape)
                            .roundedTactileBevel(
                                cornerRadius = pack.navIndicatorRadius.topStart,
                                bottomCornerRadius = pack.navIndicatorRadius.bottomStart,
                                raised = !active,
                                drawRim = false,
                            )
                            .shellChatDropTarget(state, dest, navShape)
                            .testTag("nav_tab_${dest.testTagKey}"),
                    ) {
                        if (isCompressed) {
                            Row(
                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing, Alignment.CenterHorizontally),
                            ) {
                                ShellBadgedTabIcon(
                                    destination = dest,
                                    badgeCount = state.badgeCount(dest),
                                    tint = if (active) cs.onPrimary else cs.onSurface,
                                    iconSize = 18.dp,
                                    active = active,
                                )
                                Text(
                                    text = localizedTabLabel(dest, useRailLabel = true),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                    textAlign = TextAlign.Center,
                                    softWrap = true,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false),
                                )
                            }
                        } else {
                            Column(
                                modifier = Modifier.padding(6.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center,
                            ) {
                                ShellBadgedTabIcon(
                                    destination = dest,
                                    badgeCount = state.badgeCount(dest),
                                    tint = if (active) cs.onPrimary else cs.onSurface,
                                    iconSize = 18.dp,
                                    active = active,
                                )
                                Text(
                                    text = localizedTabLabel(dest, useRailLabel = true),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                    textAlign = TextAlign.Center,
                                    softWrap = true,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }

        ShellScaffoldFrame(
            state = state,
            modifier = Modifier.weight(1f),
            containerColor = cs.background,
            topBar = {
                ShellTopBarFrame(
                    host = state.host,
                    applySurfaceTreatment = true,
                    containerColor = cs.surfaceContainerHigh,
                    shape = topBarShape,
                    tonalElevation = chromeElevation,
                    shadowElevation = chromeElevation,
                    border = chromeBorder ?: state.look.borderStroke(cs.outlineVariant, chromeRuleWidth),
                ) {
                    ShellHeaderRow(
                        state = state,
                        modifier = Modifier.padding(
                            horizontal = LocalLinkpointDensity.current.screenPadding,
                            vertical = if (compactPolicy.collapseHeaderToSingleLine) 0.dp else LocalLinkpointDensity.current.menuItemVerticalPadding,
                        ),
                        titleStyle = MaterialTheme.typography.titleMedium,
                        titleColor = cs.onSurface,
                        titleFontWeight = FontWeight.SemiBold,
                    )
                }
            },
            bottomBar = {
                ShellBottomBarContainer(
                    minHeight = dockBarHeight,
                    color = cs.surfaceContainerHigh,
                    tonalElevation = chromeElevation,
                    shadowElevation = chromeElevation,
                    border = chromeBorder ?: state.look.borderStroke(cs.outlineVariant, chromeRuleWidth),
                    shape = sheetTopShapeFor(pack),
                    applySurfaceTreatment = true,
                    modifier = Modifier.testTag("shell_skeuomorph_dock"),
                ) {
                    AdaptiveCompactNavBar(
                        // guardrail-allow-literal-content-padding: layout pack density clamp bounds
                        contentPadding = PaddingValues(
                            horizontal = (spacingUnit * 0.6f).coerceIn(6.dp, 8.dp),
                            vertical = (spacingUnit * 0.45f).coerceIn(4.dp, 6.dp),
                        ),
                        horizontalArrangement = Arrangement.spacedBy((listSpacing * 0.5f).coerceIn(2.dp, 6.dp)),
                        scrollHorizontalArrangement = Arrangement.spacedBy((listSpacing * 0.6f).coerceIn(4.dp, 8.dp)),
                    ) {
                        val scrollableBar = isScrollable
                        NavDestination.COMPACT_ITEMS.forEach { dest ->
                            val active = state.selectedDestination.compactSelection() == dest
                            val itemModifier = Modifier.adaptiveItemModifier(selected = active)
                            ShellTabSurface(
                                selected = active,
                                shape = navShape,
                                color = if (active) cs.primary else cs.surfaceContainer,
                                contentColor = if (active) cs.onPrimary else cs.onSurface,
                                border = state.look.borderStroke(if (active) cs.primary else cs.outlineVariant, chromeRuleWidth),
                                onClick = { state.onSelectDestination(dest) },
                                modifier = itemModifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .clip(navShape)
                                    .roundedTactileBevel(
                                        cornerRadius = pack.navIndicatorRadius.topStart,
                                        bottomCornerRadius = pack.navIndicatorRadius.bottomStart,
                                        raised = !active,
                                        drawRim = false,
                                    )
                                    .shellChatDropTarget(state, dest, navShape)
                                    .compactTabFullLabelSemantics(destination = dest, isScrollable = scrollableBar)
                                    .semantics { selected = active }
                                    .testTag("nav_tab_${dest.testTagKey}"),
                            ) {
                                Column(
                                    modifier = Modifier.padding(
                                        vertical = 6.dp,
                                        horizontal = if (scrollableBar) LocalLinkpointDensity.current.listSpacing else 2.dp,
                                    ),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.Center,
                                ) {
                                    ShellBadgedTabIcon(
                                        destination = dest,
                                        badgeCount = state.badgeCount(dest),
                                        tint = if (active) cs.onPrimary else cs.onSurface,
                                        iconSize = 18.dp,
                                        active = active,
                                    )
                                    Text(
                                        text = localizedTabLabel(dest),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                        maxLines = 1,
                                        softWrap = !scrollableBar,
                                        overflow = if (scrollableBar) TextOverflow.Clip else TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            },
            content = content,
        )
    }
}

internal data class CyberpunkShellChromeColors(
    val activeTabBorder: Color,
    val activeTabContainer: Color,
    val activeTabContent: Color,
    val inactiveTabBorder: Color,
    val railDivider: Color,
    val topBarDivider: Color,
)

internal fun resolveCyberpunkShellChromeColors(cs: ColorScheme): CyberpunkShellChromeColors {
    val outerSurface = cs.surfaceContainerLowest
    val singleSurfaceBorder = ColorContrast.ensureMinContrast(
        cs.primary,
        cs.primaryContainer,
        ColorContrast.WCAG_AA_CHROME,
    )
    val (activeTabBorder, activeTabContainer, activeTabContent) = if (
        ColorContrast.contrastRatio(singleSurfaceBorder, cs.primaryContainer) >= ColorContrast.WCAG_AA_CHROME &&
        ColorContrast.contrastRatio(singleSurfaceBorder, outerSurface) >= ColorContrast.WCAG_AA_CHROME
    ) {
        Triple(singleSurfaceBorder, cs.primaryContainer, cs.onPrimaryContainer)
    } else {
        val dualSurfaceBorder = ColorContrast.ensureMinContrastAgainstBoth(
            cs.primary,
            cs.primaryContainer,
            outerSurface,
            ColorContrast.WCAG_AA_CHROME,
        )
        if (
            ColorContrast.contrastRatio(dualSurfaceBorder, cs.primaryContainer) >= ColorContrast.WCAG_AA_CHROME &&
            ColorContrast.contrastRatio(dualSurfaceBorder, outerSurface) >= ColorContrast.WCAG_AA_CHROME
        ) {
            Triple(dualSurfaceBorder, cs.primaryContainer, cs.onPrimaryContainer)
        } else {
            val whiteAnchor = Color.White // guardrail-allow-hardcoded-color: WCAG luminance anchor
            val blackAnchor = Color.Black // guardrail-allow-hardcoded-color: WCAG luminance anchor
            val borderAnchor = if (
                ColorContrast.contrastRatio(whiteAnchor, outerSurface) >=
                ColorContrast.contrastRatio(blackAnchor, outerSurface)
            ) {
                whiteAnchor
            } else {
                blackAnchor
            }
            val adjustedContainer = ColorContrast.ensureMinContrast(
                cs.primaryContainer,
                borderAnchor,
                ColorContrast.WCAG_AA_CHROME,
            )
            val adjustedBorder = ColorContrast.ensureMinContrastAgainstBoth(
                cs.primary,
                adjustedContainer,
                outerSurface,
                ColorContrast.WCAG_AA_CHROME,
            )
            val adjustedContent = ColorContrast.bestOnColor(
                container = adjustedContainer,
                preferred = cs.onPrimaryContainer,
                alternate = cs.onSurface,
                minRatio = ColorContrast.WCAG_AA_TEXT,
            )
            Triple(adjustedBorder, adjustedContainer, adjustedContent)
        }
    }

    return CyberpunkShellChromeColors(
        activeTabBorder = activeTabBorder,
        activeTabContainer = activeTabContainer,
        activeTabContent = activeTabContent,
        inactiveTabBorder = ColorContrast.ensureMinContrast(
            cs.outlineVariant,
            cs.surfaceContainer,
            ColorContrast.WCAG_AA_CHROME,
        ),
        railDivider = ColorContrast.ensureMinContrast(
            cs.primary,
            outerSurface,
            ColorContrast.WCAG_AA_CHROME,
        ),
        topBarDivider = ColorContrast.ensureMinContrast(
            cs.primary,
            cs.surfaceContainerLow,
            ColorContrast.WCAG_AA_CHROME,
        ),
    )
}

private val CYBERPUNK_RAIL_TOP_ACCENT_HEIGHT = 3.dp
private val CYBERPUNK_RAIL_TELEMETRY_STRIP_HEIGHT = 68.dp
private val CYBERPUNK_RAIL_TELEMETRY_WRAPPED_ROW_ALLOWANCE = 32.dp
private val CYBERPUNK_RAIL_BASE_ITEM_HEIGHT = 66.dp

/**
 * Fixed vertical chrome budget passed from [CyberpunkShell] to [ScrollableShellRail] so
 * [computeFitRailMetrics] accounts for the 3dp top accent bar, font-scaled 68dp
 * [CyberpunkRailTelemetryStrip] (plus wrapped-row allowance when `fontScale > 1f`), extra
 * `Column` gaps, and conditional 48dp [ShellCompactRailHeaderSection] + divider.
 */
@Immutable
internal data class CyberpunkRailChromeBudget(
    val baseHeaderHeight: Dp,
    val minHeaderHeight: Dp,
    val extraFixedHeight: Dp,
)

internal fun resolveCyberpunkRailChromeBudget(
    baseGap: Dp,
    mergeHeaderIntoRail: Boolean,
    dividerThickness: Dp,
    fontScale: Float = 1f,
): CyberpunkRailChromeBudget {
    val safeGap = baseGap.coerceAtLeast(0.dp)
    val safeDivider = dividerThickness.coerceAtLeast(0.dp)
    val safeFontScale = if (fontScale.isFinite()) fontScale.coerceAtLeast(1f) else 1f
    val wrappedRowAllowance = if (safeFontScale > 1f) {
        CYBERPUNK_RAIL_TELEMETRY_WRAPPED_ROW_ALLOWANCE * safeFontScale
    } else {
        0.dp
    }
    val telemetryStripHeight = CYBERPUNK_RAIL_TELEMETRY_STRIP_HEIGHT * safeFontScale + wrappedRowAllowance
    val baseExtraFixed = CYBERPUNK_RAIL_TOP_ACCENT_HEIGHT +
        telemetryStripHeight +
        safeGap * 2
    return if (mergeHeaderIntoRail) {
        // baseHeaderHeight accounts for the 48dp ShellCompactRailHeaderSection trigger and 1 Column gap;
        // extraFixedHeight adds the divider thickness and its 1 remaining uncounted Column gap.
        CyberpunkRailChromeBudget(
            baseHeaderHeight = SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT,
            minHeaderHeight = SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT,
            extraFixedHeight = baseExtraFixed + safeDivider + safeGap,
        )
    } else {
        CyberpunkRailChromeBudget(
            baseHeaderHeight = 0.dp,
            minHeaderHeight = SHELL_FIT_RAIL_MIN_HEADER_HEIGHT,
            extraFixedHeight = baseExtraFixed,
        )
    }
}

/**
 * Cyberpunk HUD shell: chamfered cuts, wireframe borders, monospace telemetry headers,
 * and persistent left HUD rail.
 */
@Composable
internal fun CyberpunkShell(
    state: ShellChromeState,
    content: @Composable () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val cyberpunkChrome = resolveCyberpunkShellChromeColors(cs)
    val navShape = state.look.navIndicatorShape
    val spacingUnit = state.layout.spacingUnit
    val listSpacing = state.look.listSpacing
    val packGeometry = state.packGeometry
    val panelGap = packGeometry.panelGapDp.dp
    val dockBarHeight = packGeometry.dockBarHeightDp.dp
    val chromeBorder = state.look.panelBorder
    val chromeRuleWidth = resolveShellRuleWidth(state.layout.borderWidth)
    val chromeElevation = resolveShellChromeElevation(state.look.shadowPolicy, state.look.cardElevation)
    val compactPolicy = rememberShellCompactHeightPolicy(state)
    val effectiveFontScale = currentEffectiveFontScale().coerceAtLeast(1f)
    val railBaseGap = panelGap.coerceIn(4.dp, 8.dp)
    val railBudget = resolveCyberpunkRailChromeBudget(
        baseGap = railBaseGap,
        mergeHeaderIntoRail = compactPolicy.mergeHeaderIntoRail,
        dividerThickness = chromeRuleWidth,
        fontScale = effectiveFontScale,
    )

    Row(
        modifier = Modifier
            .fillMaxSize()
            .background(cs.background)
            .testTag("shell_cyberpunk_root"),
    ) {
        if (compactPolicy.useStartRail) {
            ScrollableShellRail(
                baseWidth = resolvePackRailBaseWidth(packGeometry),
                maxWidth = SHELL_TEXT_RAIL_MAX_WIDTH,
                modifier = Modifier
                    .fillMaxHeight()
                    .background(cs.surfaceContainerLowest)
                    .shadow(chromeElevation, state.look.panelShape)
                    .testTag("shell_cyberpunk_rail"),
                // guardrail-allow-literal-content-padding: layout pack density clamp bounds
                contentPadding = PaddingValues(
                    horizontal = (spacingUnit * 0.4f).coerceIn(4.dp, 6.dp),
                    vertical = (spacingUnit * 0.75f).coerceIn(6.dp, 10.dp),
                ),
                baseGap = railBaseGap,
                baseItemHeight = CYBERPUNK_RAIL_BASE_ITEM_HEIGHT * effectiveFontScale,
                baseHeaderHeight = railBudget.baseHeaderHeight,
                minHeaderHeight = railBudget.minHeaderHeight,
                extraFixedHeight = railBudget.extraFixedHeight,
                horizontalAlignment = Alignment.CenterHorizontally,
                overflowFadeColor = cs.surfaceContainerLowest,
            ) {
                val isCompressed = fitMetrics.compressionPass > 0
                val allowCompressedLabelWrap = effectiveFontScale > 1f
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(CYBERPUNK_RAIL_TOP_ACCENT_HEIGHT)
                        .background(cs.primary),
                )
                if (compactPolicy.mergeHeaderIntoRail) {
                    ShellCompactRailHeaderSection(state = state)
                    ThemedHorizontalDivider(
                        modifier = Modifier.testTag("shell_cyberpunk_compact_rail_divider"),
                        thickness = chromeRuleWidth,
                        color = cyberpunkChrome.railDivider,
                    )
                }
                NavDestination.ALL_ITEMS.forEach { dest ->
                    val active = state.isDestinationActive(dest)
                    ShellTabSurface(
                        selected = active,
                        shape = navShape,
                        color = if (active) cyberpunkChrome.activeTabContainer else cs.surfaceContainer,
                        contentColor = if (active) cyberpunkChrome.activeTabContent else cs.onSurfaceVariant,
                        border = state.look.borderStroke(
                            color = if (active) cyberpunkChrome.activeTabBorder else cyberpunkChrome.inactiveTabBorder,
                            width = if (active) (chromeRuleWidth * 1.5f).coerceAtLeast(1.5.dp) else chromeRuleWidth,
                        ),
                        onClick = { state.onSelectDestination(dest) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .railItemModifier(selected = active, destination = dest)
                            .shellChatDropTarget(state, dest, navShape)
                            .testTag("nav_tab_${dest.testTagKey}"),
                    ) {
                        if (isCompressed) {
                            Column(
                                modifier = Modifier.padding(vertical = 4.dp, horizontal = 2.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center,
                            ) {
                                ShellBadgedTabIcon(
                                    destination = dest,
                                    badgeCount = state.badgeCount(dest),
                                    tint = if (active) cyberpunkChrome.activeTabContent else cs.secondary,
                                    iconSize = 16.dp,
                                    active = active,
                                )
                                Text(
                                    text = localizedTabLabel(dest, ShellTabLabelCasing.UPPERCASE, useRailLabel = true),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    textAlign = TextAlign.Center,
                                    softWrap = allowCompressedLabelWrap,
                                    maxLines = if (allowCompressedLabelWrap) 2 else 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        } else {
                            Column(
                                modifier = Modifier.padding(vertical = 6.dp, horizontal = 2.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center,
                            ) {
                                ShellBadgedTabIcon(
                                    destination = dest,
                                    badgeCount = state.badgeCount(dest),
                                    tint = if (active) cyberpunkChrome.activeTabContent else cs.secondary,
                                    iconSize = 18.dp,
                                    active = active,
                                )
                                Text(
                                    text = localizedTabLabel(dest, ShellTabLabelCasing.UPPERCASE, useRailLabel = true),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    textAlign = TextAlign.Center,
                                    softWrap = true,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
                CyberpunkRailTelemetryStrip(
                    state = state,
                    allowWrappedRows = effectiveFontScale > 1f,
                )
            }
            ThemedVerticalDivider(thickness = chromeRuleWidth, color = cyberpunkChrome.railDivider)
        }
        ShellScaffoldFrame(
            state = state,
            modifier = Modifier.weight(1f),
            containerColor = cs.background,
            topBar = {
                ShellTopBarFrame(
                    host = state.host,
                    modifier = Modifier.background(cs.surfaceContainerLow),
                ) {
                    ShellHeaderWithBottomRule(
                        overlayRule = compactPolicy.collapseHeaderToSingleLine,
                        rule = { ThemedHorizontalDivider(thickness = chromeRuleWidth, color = cyberpunkChrome.topBarDivider) },
                    ) {
                        ShellHeaderRow(
                            state = state,
                            modifier = Modifier.padding(
                                horizontal = LocalLinkpointDensity.current.screenPadding,
                                vertical = if (compactPolicy.collapseHeaderToSingleLine) 0.dp else LocalLinkpointDensity.current.menuItemVerticalPadding,
                            ),
                            titleText = state.title.uppercase(),
                            subtitleText = state.subtitle.uppercase(),
                            titleStyle = MaterialTheme.typography.titleMedium,
                            titleColor = cs.primary,
                            titleFontWeight = FontWeight.Bold,
                            subtitleColor = cs.secondary,
                        )
                    }
                }
            },
            bottomBar = {
                ShellBottomBarContainer(
                    minHeight = dockBarHeight,
                    color = cs.surfaceContainerLowest,
                    shadowElevation = chromeElevation,
                    border = chromeBorder,
                    modifier = Modifier.testTag("shell_cyberpunk_bar"),
                ) {
                    AdaptiveCompactNavBar(
                        items = NavDestination.COMPACT_ITEMS,
                        selectedItem = state.selectedDestination.compactSelection(),
                        contentPadding = PaddingValues(
                            horizontal = (spacingUnit * 0.4f).coerceIn(4.dp, 6.dp),
                            vertical = (spacingUnit * 0.4f).coerceIn(4.dp, 6.dp),
                        ),
                        horizontalArrangement = Arrangement.spacedBy((listSpacing * 0.5f).coerceIn(2.dp, 6.dp)),
                        scrollHorizontalArrangement = Arrangement.spacedBy((listSpacing * 0.5f).coerceIn(2.dp, 6.dp)),
                        overflowFadeColor = cs.surfaceContainerLowest,
                    ) { dest, itemModifier, isScrollable ->
                        val active = state.selectedDestination.compactSelection() == dest
                        ShellTabSurface(
                            selected = active,
                            shape = navShape,
                            color = if (active) cyberpunkChrome.activeTabContainer else cs.surfaceContainer,
                            contentColor = if (active) cyberpunkChrome.activeTabContent else cs.onSurfaceVariant,
                            border = state.look.borderStroke(
                                color = if (active) cyberpunkChrome.activeTabBorder else cyberpunkChrome.inactiveTabBorder,
                                width = if (active) (chromeRuleWidth * 1.5f).coerceAtLeast(1.5.dp) else chromeRuleWidth,
                            ),
                            onClick = { state.onSelectDestination(dest) },
                            modifier = itemModifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 52.dp)
                                .semantics { selected = active }
                                .testTag("nav_tab_${dest.testTagKey}"),
                        ) {
                            Column(
                                modifier = Modifier.padding(
                                    vertical = 6.dp,
                                    horizontal = if (isScrollable) LocalLinkpointDensity.current.listSpacing else 2.dp,
                                ),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center,
                            ) {
                                ShellBadgedTabIcon(
                                    destination = dest,
                                    badgeCount = state.badgeCount(dest),
                                    tint = if (active) cyberpunkChrome.activeTabContent else cs.secondary,
                                    iconSize = 18.dp,
                                    active = active,
                                )
                                Text(
                                    text = localizedTabLabel(dest, ShellTabLabelCasing.UPPERCASE),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    softWrap = !isScrollable,
                                    overflow = if (isScrollable) TextOverflow.Clip else TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            },
            content = content,
        )
    }
}

@Composable
private fun CyberpunkRailTelemetryStrip(
    state: ShellChromeState,
    allowWrappedRows: Boolean,
) {
    val cs = MaterialTheme.colorScheme
    val extra = LocalLinkpoint.current
    val display = formatCyberpunkRailTelemetry(state.telemetry)
    val telemetryDescription = formatCyberpunkRailTelemetryContentDescription(state.telemetry)
    val containerColor = cs.surfaceContainer
    val borderColor = ColorContrast.ensureMinContrast(
        cs.primary,
        containerColor,
        ColorContrast.WCAG_AA_CHROME,
    )
    val fpsColor = ColorContrast.ensureMinContrast(
        cs.primary,
        containerColor,
        ColorContrast.WCAG_AA_TEXT,
    )
    val rawStatusColor = when {
        display.isHealthy -> extra.ok
        display.isDegraded -> cs.error
        else -> cs.secondary
    }
    val statusColor = ColorContrast.ensureMinContrast(
        rawStatusColor,
        containerColor,
        ColorContrast.WCAG_AA_TEXT,
    )
    val regionColor = ColorContrast.ensureMinContrast(
        cs.onSurfaceVariant,
        containerColor,
        ColorContrast.WCAG_AA_TEXT,
    )
    val monoStyle = MaterialTheme.typography.labelSmall.copy(
        fontFamily = state.look.monoFontFamily,
    )

    ThemedSurface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("shell_cyberpunk_rail_telemetry")
            .clearAndSetSemantics { contentDescription = telemetryDescription },
        shape = state.look.cardShape,
        containerColor = containerColor,
        borderColor = borderColor,
        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp)
                    .background(borderColor),
            )
            Text(
                text = display.fpsLabel,
                style = monoStyle,
                color = fpsColor,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
                softWrap = allowWrappedRows,
                maxLines = if (allowWrappedRows) 2 else 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("shell_cyberpunk_telemetry_fps"),
            )
            Text(
                text = display.statusLabel,
                style = monoStyle,
                color = statusColor,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                softWrap = allowWrappedRows,
                maxLines = if (allowWrappedRows) 2 else 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("shell_cyberpunk_telemetry_status"),
            )
            Text(
                text = display.regionLabel,
                style = monoStyle,
                color = regionColor,
                textAlign = TextAlign.Center,
                softWrap = allowWrappedRows,
                maxLines = if (allowWrappedRows) 2 else 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("shell_cyberpunk_telemetry_region"),
            )
        }
    }
}
