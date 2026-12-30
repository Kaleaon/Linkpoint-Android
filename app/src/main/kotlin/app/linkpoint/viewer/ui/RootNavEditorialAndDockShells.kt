package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedVerticalDivider
import app.linkpoint.viewer.ui.components.themedBorder

/** 6. Press: editorial serif masthead framed by ink rules + clean ruled index strip. */
@Composable
internal fun PressEditorialShell(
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
    val chromeRuleWidth = maxOf(resolveShellRuleWidth(state.layout.borderWidth), state.look.controlBorderWidth)
    val chromeElevation = resolveShellChromeElevation(state.look.shadowPolicy, state.look.cardElevation)
    val compactPolicy = rememberShellCompactHeightPolicy(state)
    Row(Modifier.fillMaxSize().background(cs.background)) {
        if (compactPolicy.useStartRail) {
            val railBaseGap = (panelGap * 0.5f).coerceIn(0.dp, 6.dp)
            val railBudget = resolvePressRailChromeBudget(
                baseGap = railBaseGap,
                mergeHeaderIntoRail = compactPolicy.mergeHeaderIntoRail,
                dividerThickness = chromeRuleWidth,
                fontScale = currentEffectiveFontScale(),
            )
            ScrollableShellRail(
                baseWidth = resolveTextOnlyPackRailBaseWidth(packGeometry),
                maxWidth = SHELL_TEXT_RAIL_MAX_WIDTH,
                modifier =
                Modifier
                    .fillMaxHeight()
                    .background(cs.background)
                    .shadow(chromeElevation, RectangleShape)
                    .testTag("shell_press_rail"),
                contentPadding = PaddingValues(
                    horizontal = LocalLinkpointDensity.current.compactSpacing,
                    vertical = LocalLinkpointDensity.current.listSpacing,
                ),
                baseGap = railBaseGap,
                itemCount = state.navLayout.wideItems.size,
                baseItemHeight = 48.dp,
                baseHeaderHeight = railBudget.baseHeaderHeight,
                minHeaderHeight = railBudget.minHeaderHeight,
                extraFixedHeight = railBudget.extraFixedHeight,
                overflowFadeColor = cs.background,
            ) {
                if (compactPolicy.mergeHeaderIntoRail) {
                    ShellCompactRailHeaderSection(state = state)
                    ThemedHorizontalDivider(thickness = chromeRuleWidth)
                }
                val railScope = this
                val isCompressed = fitMetrics.compressionPass > 0
                Column(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        stringResource(R.string.shell_root_contents),
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    ThemedHorizontalDivider(
                        thickness = (chromeRuleWidth * 1.5f).coerceAtLeast(1.5.dp),
                        color = cs.onBackground,
                        modifier = Modifier.padding(vertical = if (isCompressed) 2.dp else LocalLinkpointDensity.current.compactSpacing),
                    )
                }
                for (dest in state.navLayout.wideItems) {
                    val active = state.isWideDestinationActive(dest)
                    val badgeCount = state.badgeCount(dest)
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier =
                            with(railScope) {
                                Modifier
                                    .fillMaxWidth()
                                    .minimumInteractiveComponentSize()
                                    .defaultMinSize(minWidth = 48.dp)
                                    .railItemModifier(selected = active, destination = dest)
                            }
                                .clip(navShape)
                                .shellTabSelectable(
                                    selected = active,
                                    shape = navShape,
                                    onClick = { state.onSelectDestination(dest) },
                                )
                                .shellChatDropTarget(state, dest, RectangleShape)
                                .padding(vertical = if (isCompressed) LocalLinkpointDensity.current.microSpacing else LocalLinkpointDensity.current.menuItemVerticalPadding, horizontal = LocalLinkpointDensity.current.microSpacing)
                                .testTag("nav_tab_${dest.testTagKey}"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                        ) {
                            Box(
                                modifier =
                                Modifier
                                    .width((chromeRuleWidth * 1.5f).coerceAtLeast(2.dp))
                                    .height(20.dp)
                                    .background(if (active) cs.primary else Color.Transparent)
                                    .then(
                                        if (active) {
                                            Modifier.testTag("press_rail_tab_indicator_${dest.testTagKey}")
                                        } else {
                                            Modifier
                                        },
                                    ),
                            )
                            Text(
                                text = localizedTabLabel(dest, useRailLabel = true),
                                style = MaterialTheme.typography.titleSmall.copy(
                                    fontFamily = state.layout.bodyFontFamily,
                                ),
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                                color = if (active) cs.primary else cs.onSurfaceVariant,
                                maxLines = if (isCompressed) 1 else 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            ShellTabBadge(count = badgeCount, destination = dest, active = active)
                        }
                        ThemedHorizontalDivider(
                            thickness = if (state.look.highContrast) {
                                chromeRuleWidth
                            } else {
                                (chromeRuleWidth * 0.5f).coerceAtLeast(0.5.dp)
                            },
                            style = ThemedDividerStyle.SUBTLE,
                        )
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
                    modifier = Modifier.background(cs.background),
                ) {
                    val typography = MaterialTheme.typography
                    ShellHeaderWithBottomRule(
                        overlayRule = compactPolicy.collapseHeaderToSingleLine,
                        rule = {
                            ThemedHorizontalDivider(
                                modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.screenPadding),
                                style = ThemedDividerStyle.DOUBLE_EDITORIAL,
                            )
                        },
                    ) {
                        ShellHeaderRow(
                            state = state,
                            modifier = Modifier.padding(
                                start = LocalLinkpointDensity.current.sectionSpacing,
                                end = LocalLinkpointDensity.current.compactSpacing,
                                top = if (compactPolicy.collapseHeaderToSingleLine) 0.dp else LocalLinkpointDensity.current.menuItemVerticalPadding,
                                bottom = if (compactPolicy.collapseHeaderToSingleLine) 0.dp else LocalLinkpointDensity.current.compactSpacing,
                            ),
                            titleStyle = LayoutPacks.editorialMastheadTitleStyle(state.layout, typography),
                            subtitleStyle = LayoutPacks.editorialMastheadSubtitleStyle(state.layout, typography),
                        )
                    }
                }
            },
            bottomBar = {
                ShellBottomBarContainer(
                    minHeight = dockBarHeight,
                    color = cs.surface,
                    modifier = Modifier.testTag("shell_press_bar"),
                ) {
                    ThemedHorizontalDivider(thickness = chromeRuleWidth)
                    AdaptiveCompactNavBar(
                        items = state.navLayout.compactItems,
                        selectedItem = state.navLayout.compactSelectionFor(state.selectedDestination),
                        contentPadding = PaddingValues(horizontal = (spacingUnit * 0.25f).coerceIn(0.dp, LocalLinkpointDensity.current.microSpacing)),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        scrollHorizontalArrangement = Arrangement.spacedBy((listSpacing * 0.5f).coerceIn(2.dp, 8.dp)),
                        overflowLabelStyle = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        overflowTabHorizontalPadding = 0.dp,
                    ) { dest, itemModifier, isScrollable ->
                        val active = state.navLayout.compactSelectionFor(state.selectedDestination) == dest
                        val badgeCount = state.badgeCount(dest)
                        Column(
                            modifier =
                            itemModifier
                                .then(if (isScrollable) Modifier.width(IntrinsicSize.Max) else Modifier)
                                .minimumInteractiveComponentSize()
                                .defaultMinSize(minWidth = 48.dp, minHeight = 52.dp)
                                .clip(navShape)
                                .shellTabSelectable(
                                    selected = active,
                                    shape = navShape,
                                    onClick = { state.onSelectDestination(dest) },
                                ).padding(horizontal = if (isScrollable) LocalLinkpointDensity.current.listSpacing else 0.dp)
                                .testTag("nav_tab_${dest.testTagKey}"),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Spacer(Modifier.height(LocalLinkpointDensity.current.compactSpacing))
                            ShellBadgedTabIcon(
                                destination = dest,
                                badgeCount = badgeCount,
                                tint = if (active) cs.primary else cs.onSurfaceVariant,
                                iconSize = 18.dp,
                                active = active,
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = localizedTabLabel(dest),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                                color = if (active) cs.primary else cs.onSurfaceVariant,
                                maxLines = 1,
                                softWrap = false,
                                overflow = if (isScrollable) TextOverflow.Clip else TextOverflow.Ellipsis,
                            )
                            Spacer(Modifier.height(2.dp))
                            Box(
                                modifier =
                                Modifier
                                    .defaultMinSize(minWidth = 32.dp)
                                    .fillMaxWidth(0.7f)
                                    .height(chromeRuleWidth.coerceAtLeast(1.dp))
                                    .background(if (active) cs.primary else Color.Transparent)
                                    .then(
                                        if (active) {
                                            Modifier.testTag("press_compact_tab_underline_${dest.testTagKey}")
                                        } else {
                                            Modifier
                                        },
                                    ),
                            )
                            Spacer(Modifier.height(LocalLinkpointDensity.current.microSpacing))
                        }
                    }
                }
            },
            content = content,
        )
    }
}

/** 8. Compact Dock: ultra-slim spatial rail & micro top header for maximum 3D viewport area. */
@Composable
internal fun CompactDockShell(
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
    val chromeRuleWidth = maxOf(
        resolveShellRuleWidth(state.layout.borderWidth, fallback = 0.75.dp),
        state.look.controlBorderWidth,
    )
    val chromeDividerColor = ColorContrast.ensureMinContrastAgainstAll(
        fg = state.look.headerDividerColor,
        backgrounds = listOf(cs.surfaceContainerLow, cs.background),
        minRatio = state.look.chromeFloor,
    )
    val activeTabBorderColor = resolveCompactDockActiveTabBorderColor(
        primary = cs.primary,
        primaryContainer = cs.primaryContainer,
        surfaceContainerLow = cs.surfaceContainerLow,
        chromeFloor = state.look.chromeFloor,
    )
    val chromeElevation = resolveShellChromeElevation(state.look.shadowPolicy, state.look.cardElevation)
    val compactPolicy = rememberShellCompactHeightPolicy(state)
    val effectiveFontScale = currentEffectiveFontScale()
    val railBaseGap = (panelGap * 0.5f).coerceIn(2.dp, 6.dp)
    val railBudget = resolveCompactDockRailChromeBudget(
        baseGap = railBaseGap,
        mergeHeaderIntoRail = compactPolicy.mergeHeaderIntoRail,
        dividerThickness = chromeRuleWidth,
    )
    Row(Modifier.fillMaxSize().background(cs.background)) {
        if (compactPolicy.useStartRail) {
            DecoratedScrollableShellRail(
                color = cs.surfaceContainerLow,
                shadowElevation = chromeElevation,
                applySurfaceTreatment = false,
                baseWidth = resolvePackRailBaseWidth(packGeometry),
                modifier = Modifier.testTag("shell_compact_rail"),
                contentPadding = PaddingValues(
                    vertical = LocalLinkpointDensity.current.compactSpacing,
                    horizontal = LocalLinkpointDensity.current.microSpacing,
                ),
                baseGap = railBaseGap,
                itemCount = state.navLayout.wideItems.size,
                baseItemHeight = 66.dp,
                baseHeaderHeight = railBudget.baseHeaderHeight,
                primaryItemMinHeight = resolveCompactDockPrimaryItemMinHeight(fontScale = effectiveFontScale),
                minHeaderHeight = railBudget.minHeaderHeight,
                extraFixedHeight = railBudget.extraFixedHeight,
                horizontalAlignment = Alignment.CenterHorizontally,
                overflowFadeColor = cs.surfaceContainerLow,
            ) {
                val isCompressed = fitMetrics.compressionPass > 0
                if (compactPolicy.mergeHeaderIntoRail) {
                    ShellCompactRailHeaderSection(state = state)
                    ThemedHorizontalDivider(
                        thickness = chromeRuleWidth,
                        color = chromeDividerColor,
                        modifier = Modifier.testTag("shell_compact_rail_header_divider"),
                    )
                }
                for (dest in state.navLayout.wideItems) {
                    val active = state.isWideDestinationActive(dest)
                    val badgeCount = state.badgeCount(dest)
                    val itemModifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .defaultMinSize(minWidth = 48.dp)
                        .railItemModifier(selected = active, destination = dest)
                        .clip(navShape)
                        .background(if (active) cs.primaryContainer else Color.Transparent)
                        .then(
                            if (active) {
                                Modifier.themedBorder(
                                    color = activeTabBorderColor,
                                    width = chromeRuleWidth,
                                    shape = navShape,
                                    enforceContrast = false,
                                    allowOnRetroBevel = true,
                                )
                            } else {
                                Modifier
                            },
                        )
                        .shellTabSelectable(
                            selected = active,
                            shape = navShape,
                            onClick = { state.onSelectDestination(dest) },
                        )
                        .shellChatDropTarget(state, dest, navShape)
                        .padding(vertical = if (isCompressed) 2.dp else LocalLinkpointDensity.current.compactSpacing, horizontal = 2.dp)
                        .testTag("nav_tab_${dest.testTagKey}")
                    Column(
                        modifier = itemModifier,
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        ShellBadgedTabIcon(
                            destination = dest,
                            badgeCount = badgeCount,
                            tint = if (active) cs.onPrimaryContainer else cs.onSurfaceVariant,
                            modifier = Modifier.testTag("nav_tab_icon_${dest.testTagKey}"),
                            iconSize = 18.dp,
                            active = active,
                        )
                        val labelText = localizedTabLabel(dest, useRailLabel = true)
                        val labelColor = if (active) cs.onPrimaryContainer else cs.onSurfaceVariant
                        val labelModifier = Modifier.testTag("nav_tab_label_${dest.testTagKey}")
                        Text(
                            text = labelText,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                            color = labelColor,
                            maxLines = if (isCompressed) 1 else 2,
                            softWrap = true,
                            textAlign = TextAlign.Center,
                            overflow = TextOverflow.Ellipsis,
                            modifier = labelModifier,
                        )
                    }
                }
            }
            ThemedVerticalDivider(
                thickness = chromeRuleWidth,
                color = chromeDividerColor,
                modifier = Modifier.testTag("shell_compact_rail_edge_divider"),
            )
        }

        ShellScaffoldFrame(
            state = state,
            modifier = Modifier.weight(1f),
            containerColor = cs.background,
            topBar = {
                val collapseHeader = rememberShouldCollapseShellHeader(compactPolicy, state)
                ShellTopBarFrame(
                    host = state.host,
                    modifier = Modifier
                        .background(cs.surfaceContainerLow)
                        .testTag("shell_compact_topbar"),
                ) {
                    ShellHeaderWithBottomRule(
                        overlayRule = collapseHeader,
                        rule = {
                            ThemedHorizontalDivider(
                                thickness = chromeRuleWidth,
                                color = chromeDividerColor,
                                modifier = Modifier.testTag("shell_compact_top_bar_divider"),
                            )
                        },
                    ) {
                        ShellHeaderRow(
                            state = state,
                            modifier = Modifier.padding(
                                start = LocalLinkpointDensity.current.screenPadding,
                                end = LocalLinkpointDensity.current.microSpacing,
                                top = if (collapseHeader) 0.dp else 2.dp,
                                bottom = if (collapseHeader) 0.dp else 2.dp,
                            ),
                            titleStyle = MaterialTheme.typography.titleSmall,
                            collapseToSingleLine = collapseHeader,
                        )
                    }
                }
            },
            bottomBar = {
                val keypadActive = LocalKeypadMode.current.isKeypadActive
                ShellBottomBarContainer(
                    minHeight = dockBarHeight,
                    color = cs.surfaceContainerLow,
                    border = null,
                    shadowElevation = chromeElevation,
                    applySystemBarPadding = !keypadActive,
                    modifier = Modifier.testTag("shell_compact_bar"),
                ) {
                    ThemedHorizontalDivider(
                        thickness = chromeRuleWidth,
                        color = chromeDividerColor,
                        modifier = Modifier.testTag("shell_compact_bottom_bar_divider"),
                    )
                    AdaptiveCompactNavBar(
                        items = state.navLayout.compactItems,
                        selectedItem = state.navLayout.compactSelectionFor(state.selectedDestination),
                        overflowFadeColor = cs.surfaceContainerLow,
                        surfaceTreatment = SurfaceTreatment.STANDARD,
                        contentPadding = PaddingValues(
                            horizontal = (spacingUnit * 0.4f).coerceIn(2.dp, LocalLinkpointDensity.current.compactSpacing),
                            vertical = (spacingUnit * 0.25f).coerceIn(2.dp, LocalLinkpointDensity.current.microSpacing),
                        ),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        scrollHorizontalArrangement = Arrangement.spacedBy((listSpacing * 0.5f).coerceIn(2.dp, 6.dp)),
                        overflowLabelStyle = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                    ) { dest, itemModifier, isScrollable ->
                        val active = state.navLayout.compactSelectionFor(state.selectedDestination) == dest
                        val badgeCount = state.badgeCount(dest)
                        Column(
                            modifier =
                            itemModifier
                                .minimumInteractiveComponentSize()
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .clip(navShape)
                                .background(if (active) cs.primaryContainer else Color.Transparent)
                                .then(
                                    if (active) {
                                        Modifier.themedBorder(
                                            color = activeTabBorderColor,
                                            width = chromeRuleWidth,
                                            shape = navShape,
                                            enforceContrast = false,
                                            allowOnRetroBevel = true,
                                        )
                                    } else {
                                        Modifier
                                    },
                                )
                                .shellTabSelectable(
                                    selected = active,
                                    shape = navShape,
                                    onClick = { state.onSelectDestination(dest) },
                                ).padding(vertical = LocalLinkpointDensity.current.microSpacing, horizontal = if (isScrollable) LocalLinkpointDensity.current.listSpacing else 2.dp)
                                .testTag("nav_tab_${dest.testTagKey}"),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            ShellBadgedTabIcon(
                                destination = dest,
                                badgeCount = badgeCount,
                                tint = if (active) cs.onPrimaryContainer else cs.onSurfaceVariant,
                                iconSize = 18.dp,
                                active = active,
                            )
                            Text(
                                text = localizedTabLabel(dest),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (active) cs.onPrimaryContainer else cs.onSurfaceVariant,
                                maxLines = 1,
                                softWrap = false,
                                overflow = if (isScrollable) TextOverflow.Clip else TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            },
            content = content,
        )
    }
}
