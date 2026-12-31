package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LocalTonalContainerTier
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.TonalSurfaceTier
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedNavigationBarItem
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedVerticalDivider

internal fun resolveM3ExpressiveBodySheetShape(
    selectedDestination: NavDestination,
    cornerLarge: Dp,
): Shape = if (selectedDestination == NavDestination.WORLD) {
    RectangleShape
} else {
    RoundedCornerShape(topStart = cornerLarge, topEnd = cornerLarge)
}

internal fun resolveM3ExpressiveSelectedNavLabelColor(
    onSurface: Color,
    containerColor: Color,
    highContrast: Boolean = false,
): Color = ColorContrast.ensureMinContrast(
    fg = onSurface,
    bg = containerColor,
    minRatio = ColorContrast.textFloor(highContrast),
)

internal const val M3_EXPRESSIVE_PORTRAIT_NAV_TOP_DIVIDER_TAG = "shell_m3_expressive_dock_top_divider"

internal fun resolveM3ExpressivePortraitNavTopDividerThickness(
    look: ResolvedLook,
    borderWidth: Dp,
): Dp? = if (look.panelBorder != null) {
    resolveShellRuleWidth(borderWidth)
} else {
    null
}

internal fun resolveM3ExpressiveScrolledTopBarColor(
    colorScheme: ColorScheme,
): Color = if (colorScheme.surfaceContainer != colorScheme.surfaceContainerLow) {
    colorScheme.surfaceContainer
} else {
    colorScheme.surfaceContainerHigh
}

/**
 * 12. Material 3 Expressive: bold tactile M3 NavigationBar/Rail with oversized pill
 * active indicators, expressive typography, and sculpted tonal surface contrast.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun M3ExpressiveShell(
    state: ShellChromeState,
    content: @Composable () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val layout = state.layout
    val look = state.look
    val navShape = look.navIndicatorShape
    val spacingUnit = layout.spacingUnit
    val packGeometry = state.packGeometry
    val panelGap = packGeometry.panelGapDp.dp
    val dockBarHeight = packGeometry.dockBarHeightDp.dp
    val chromeBorder = look.panelBorder
    val chromeRuleWidth = resolveShellRuleWidth(layout.borderWidth)
    val portraitNavTopDividerThickness = resolveM3ExpressivePortraitNavTopDividerThickness(
        look = look,
        borderWidth = layout.borderWidth,
    )
    val chromeElevation = resolveShellChromeElevation(look.shadowPolicy, look.cardElevation)
    val chromeTonalElevation = resolveShellChromeElevation(look.shadowPolicy, look.cardTonalElevation)
    val bodySheetShape = resolveM3ExpressiveBodySheetShape(state.selectedDestination, layout.cornerLarge)
    val selectedRailTextColor = resolveM3ExpressiveSelectedNavLabelColor(
        cs.onSurface,
        cs.surfaceContainer,
        highContrast = look.highContrast,
    )
    val selectedCompressedRailTextColor = resolveM3ExpressiveSelectedNavLabelColor(
        cs.onPrimaryContainer,
        cs.primaryContainer,
        highContrast = look.highContrast,
    )
    val selectedBarTextColor = resolveM3ExpressiveSelectedNavLabelColor(
        cs.onSurface,
        cs.surfaceContainerHigh,
        highContrast = look.highContrast,
    )
    val compactPolicy = rememberShellCompactHeightPolicy(state)
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior(
        rememberTopAppBarState(initialHeightOffsetLimit = -1f),
    )
    val scrolledTopBarColor = resolveM3ExpressiveScrolledTopBarColor(cs)
    val topBarContainerColor = lerp(
        cs.surfaceContainerLow,
        scrolledTopBarColor,
        scrollBehavior.state.overlappedFraction.coerceIn(0f, 1f),
    )

    LaunchedEffect(state.selectedDestination) {
        scrollBehavior.state.contentOffset = 0f
        scrollBehavior.state.heightOffset = 0f
    }

    Row(
        modifier = Modifier
            .fillMaxSize()
            .background(cs.surfaceContainerLow)
            .testTag("shell_m3_expressive_root"),
    ) {
        if (compactPolicy.useStartRail) {
            val railBaseGap = (panelGap * 0.4f).coerceIn(0.dp, 6.dp)
            val railBudget = resolveM3ExpressiveRailChromeBudget(
                baseGap = railBaseGap,
                mergeHeaderIntoRail = compactPolicy.mergeHeaderIntoRail,
                dividerThickness = chromeRuleWidth,
            )
            val effectiveFontScale = currentEffectiveFontScale()
            val railLabelLineHeight = currentRailLabelLineHeight()
            AdaptiveM3NavigationRail(
                containerColor = cs.surfaceContainer,
                contentColor = cs.onSurface,
                windowInsets = safeAreaChromeInsets().only(WindowInsetsSides.Start + WindowInsetsSides.Vertical),
                packGeometry = packGeometry,
                baseGap = railBaseGap,
                topSpacerHeight = (spacingUnit * 0.6f).coerceIn(6.dp, 10.dp),
                itemCount = state.navLayout.wideItems.size,
                primaryItemMinHeight = resolveVerticalRailItemMinHeight(
                    fontScale = effectiveFontScale,
                    labelLineHeight = railLabelLineHeight,
                ),
                baseHeaderHeight = railBudget.baseHeaderHeight,
                minHeaderHeight = railBudget.minHeaderHeight,
                extraFixedHeight = railBudget.extraFixedHeight,
                labelLineHeight = railLabelLineHeight,
                overflowFadeColor = cs.surfaceContainer,
                modifier = Modifier.testTag("shell_m3_expressive_rail"),
            ) {
                val isCompressed = fitMetrics.compressionPass > 0
                if (compactPolicy.mergeHeaderIntoRail) {
                    ShellCompactRailHeaderSection(state = state)
                    ThemedHorizontalDivider(thickness = chromeRuleWidth)
                }
                state.navLayout.wideItems.forEach { dest ->
                    val active = state.isWideDestinationActive(dest)
                    AdaptiveM3NavigationRailItem(
                        selected = active,
                        destination = dest,
                        onClick = { state.onSelectDestination(dest) },
                        icon = {
                            ShellBadgedTabIcon(
                                destination = dest,
                                badgeCount = state.badgeCount(dest),
                                tint = if (active) cs.onPrimaryContainer else cs.onSurfaceVariant,
                                modifier = Modifier.testTag("nav_tab_icon_${dest.testTagKey}"),
                                iconSize = if (isCompressed) 18.dp else 24.dp,
                                active = active,
                            )
                        },
                        label = {
                            Text(
                                text = localizedTabLabel(dest, useRailLabel = true),
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                textAlign = TextAlign.Center,
                                softWrap = true,
                                maxLines = if (isCompressed) 1 else 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.testTag("nav_tab_label_${dest.testTagKey}"),
                            )
                        },
                        colors = NavigationRailItemDefaults.colors(
                            selectedIconColor = cs.onPrimaryContainer,
                            selectedTextColor = selectedRailTextColor,
                            indicatorColor = cs.primaryContainer,
                            unselectedIconColor = cs.onSurfaceVariant,
                            unselectedTextColor = cs.onSurfaceVariant,
                        ),
                        indicatorColor = cs.primaryContainer,
                        selectedIndicatorContentColor = selectedCompressedRailTextColor,
                        indicatorShape = navShape,
                        selectedTextColor = selectedRailTextColor,
                        unselectedTextColor = cs.onSurfaceVariant,
                        modifier = Modifier
                            .shellChatDropTarget(state, dest, navShape)
                            .testTag("nav_tab_${dest.testTagKey}"),
                    )
                }
            }
            if (chromeBorder != null) {
                ThemedVerticalDivider(thickness = chromeRuleWidth)
            }
        }

        ShellScaffoldFrame(
            state = state,
            modifier = Modifier
                .weight(1f)
                .nestedScroll(scrollBehavior.nestedScrollConnection),
            containerColor = cs.surfaceContainerLow,
            topBar = {
                ShellTopBarFrame(
                    host = state.host,
                    modifier = Modifier
                        .background(topBarContainerColor)
                        .testTag("shell_m3_expressive_top_bar"),
                ) {
                    val collapseHeader = rememberShouldCollapseShellHeader(compactPolicy, state)
                    val soundButtonVerticalInset = if (collapseHeader) {
                        LocalLinkpointDensity.current.compactSpacing.coerceAtMost(5.dp)
                    } else {
                        0.dp
                    }
                    ShellHeaderRow(
                        state = state,
                        titleStyle = if (collapseHeader) {
                            MaterialTheme.typography.titleMedium
                        } else {
                            MaterialTheme.typography.titleLarge
                        },
                        titleColor = cs.onSurface,
                        titleFontWeight = FontWeight.Bold,
                        subtitleStyle = MaterialTheme.typography.labelSmall,
                        subtitleColor = cs.primary,
                        subtitleFontWeight = FontWeight.SemiBold,
                        trailingActions = {
                            HeaderActionIcons(
                                state = state,
                                soundButtonVerticalInset = soundButtonVerticalInset,
                            )
                        },
                        minHeight = packGeometry.toolbarHeightDp.dp,
                        collapseToSingleLine = collapseHeader,
                        modifier = Modifier.padding(
                            start = LocalLinkpointDensity.current.screenPadding,
                            end = LocalLinkpointDensity.current.microSpacing,
                        ),
                    )
                }
            },
            bottomBar = {
                val bookLeadingPaneWidthDp = rememberBookLeadingPaneWidthDp(
                    viewportWidthDp = state.viewportWidthDp ?: rememberWindowWidthDp(),
                )
                val m3AvailableWidthDp = bookLeadingPaneWidthDp
                    ?: state.viewportWidthDp?.takeIf { it > 0.dp }
                    ?: LocalCompactNavBarAvailableWidth.current
                    ?: rememberCompactNavBarAvailableWidthDp()
                val m3NeedsOverflowScroll = rememberCompactNavBarNeedsOverflowScroll(
                    items = state.navLayout.compactItems,
                    labelStyle = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                    casing = ShellTabLabelCasing.DEFAULT,
                    barHorizontalPadding = 0.dp,
                    interTabSpacing = 0.dp,
                    tabHorizontalPadding = 4.dp,
                    availableWidthDp = m3AvailableWidthDp,
                )
                Column {
                    if (portraitNavTopDividerThickness != null) {
                        ThemedHorizontalDivider(
                            thickness = portraitNavTopDividerThickness,
                            modifier = Modifier.testTag(M3_EXPRESSIVE_PORTRAIT_NAV_TOP_DIVIDER_TAG),
                        )
                    }
                    if (rememberShouldScrollCompactNavBar() || bookLeadingPaneWidthDp != null || m3NeedsOverflowScroll) {
                        val tabContainerShape = look.cardShape
                        ShellBottomBarContainer(
                            minHeight = dockBarHeight,
                            color = cs.surfaceContainerHigh,
                            tonalElevation = chromeTonalElevation,
                            shadowElevation = chromeElevation,
                            modifier = Modifier.testTag("shell_m3_expressive_dock"),
                        ) {
                            val densityTokens = LocalLinkpointDensity.current
                            AdaptiveCompactNavBar(
                                items = state.navLayout.compactItems,
                                selectedItem = state.navLayout.compactSelectionFor(state.selectedDestination),
                                forceScroll = true,
                                contentPadding = PaddingValues(
                                    horizontal = densityTokens.compactSpacing,
                                    vertical = densityTokens.compactSpacing,
                                ),
                                scrollHorizontalArrangement = Arrangement.spacedBy(densityTokens.microSpacing),
                                minScrollItemWidth = 56.dp,
                            ) { dest, itemModifier, _ ->
                                val active = state.navLayout.compactSelectionFor(state.selectedDestination) == dest
                                Column(
                                    modifier = itemModifier
                                        .defaultMinSize(minWidth = 56.dp, minHeight = 52.dp)
                                        .clip(tabContainerShape)
                                        .shellTabSelectable(
                                            selected = active,
                                            shape = tabContainerShape,
                                            onClick = { state.onSelectDestination(dest) },
                                        )
                                        .semantics { selected = active }
                                        .padding(
                                            horizontal = densityTokens.microSpacing,
                                            vertical = densityTokens.compactSpacing,
                                        )
                                        .testTag("nav_tab_${dest.testTagKey}"),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .clip(navShape)
                                            .background(if (active) cs.primaryContainer else Color.Transparent)
                                            .padding(
                                                horizontal = densityTokens.textButtonHorizontalPadding,
                                                vertical = densityTokens.microSpacing,
                                            ),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        ShellBadgedTabIcon(
                                            destination = dest,
                                            badgeCount = state.badgeCount(dest),
                                            tint = if (active) cs.onPrimaryContainer else cs.onSurfaceVariant,
                                            iconSize = 24.dp,
                                            active = active,
                                        )
                                    }
                                    Text(
                                        text = localizedTabLabel(dest),
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                        color = if (active) selectedBarTextColor else cs.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        softWrap = false,
                                    )
                                }
                            }
                        }
                    } else {
                        NavigationBar(
                            containerColor = cs.surfaceContainerHigh,
                            tonalElevation = chromeTonalElevation,
                            windowInsets = safeAreaChromeInsets().only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal),
                            modifier = Modifier
                                .heightIn(min = dockBarHeight)
                                .testTag("shell_m3_expressive_dock"),
                        ) {
                            state.navLayout.compactItems.forEach { dest ->
                                val active = state.navLayout.compactSelectionFor(state.selectedDestination) == dest
                                ThemedNavigationBarItem(
                                    selected = active,
                                    onClick = { state.onSelectDestination(dest) },
                                    icon = {
                                        ShellBadgedTabIcon(
                                            destination = dest,
                                            badgeCount = state.badgeCount(dest),
                                            tint = if (active) cs.onPrimaryContainer else cs.onSurfaceVariant,
                                            iconSize = 24.dp,
                                            active = active,
                                        )
                                    },
                                    label = {
                                        Text(
                                            text = localizedTabLabel(dest),
                                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    },
                                    colors = NavigationBarItemDefaults.colors(
                                        selectedIconColor = cs.onPrimaryContainer,
                                        selectedTextColor = selectedBarTextColor,
                                        indicatorColor = cs.primaryContainer,
                                        unselectedIconColor = cs.onSurfaceVariant,
                                        unselectedTextColor = cs.onSurfaceVariant,
                                    ),
                                    playInteractionSound = false,
                                    modifier = Modifier
                                        .compactTabFullLabelSemantics(destination = dest, isScrollable = false)
                                        .semantics { selected = active }
                                        .testTag("nav_tab_${dest.testTagKey}"),
                                )
                            }
                        }
                    }
                }
            },
            bodyWrapper = { pad, body ->
                ThemedSurface(
                    shape = bodySheetShape,
                    containerColor = cs.background,
                    useDefaultBorder = false,
                    allowBorderlessInBrutalist = true,
                    tonalElevation = 0.dp,
                    shadowElevation = 0.dp,
                    applySurfaceTreatment = false,
                    allowNeutralCardFillNormalization = false,
                    modifier = Modifier
                        .keyboardSafeScaffoldBody(pad)
                        .testTag("shell_m3_expressive_body_sheet"),
                ) {
                    CompositionLocalProvider(LocalTonalContainerTier provides TonalSurfaceTier.BASE) {
                        body()
                    }
                }
            },
            content = content,
        )
    }
}
