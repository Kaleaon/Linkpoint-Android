package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedVerticalDivider
import app.linkpoint.viewer.ui.components.themedBorder

/** 2. Terminal: crisp wireframe chrome, monospace status readout, `>` active command tabs. */
@Composable
internal fun TerminalWireframeShell(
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
    val terminalChrome = resolveTerminalShellChromeTokens(state.look, cs)
    val chromeRuleWidth = terminalChrome.ruleWidth
    val chromeElevation = resolveShellChromeElevation(state.look.shadowPolicy, state.look.cardElevation)
    val compactPolicy = rememberShellCompactHeightPolicy(state)
    val railBaseGap = (panelGap * 0.5f).coerceIn(2.dp, 8.dp)
    val railBudget = resolveTerminalRailChromeBudget(
        baseGap = railBaseGap,
        mergeHeaderIntoRail = compactPolicy.mergeHeaderIntoRail,
        dividerThickness = chromeRuleWidth,
        fontScale = currentEffectiveFontScale(),
    )
    Row(Modifier.fillMaxSize().background(cs.background)) {
        if (compactPolicy.useStartRail) {
            ScrollableShellRail(
                baseWidth = resolveTextOnlyPackRailBaseWidth(packGeometry),
                maxWidth = SHELL_TEXT_RAIL_MAX_WIDTH,
                modifier =
                Modifier
                    .fillMaxHeight()
                    .background(cs.surface)
                    .shadow(chromeElevation, RectangleShape)
                    .testTag("shell_terminal_rail"),
                contentPadding = LocalLinkpointDensity.current.compactContentPadding,
                baseGap = railBaseGap,
                itemCount = state.navLayout.wideItems.size,
                baseItemHeight = 48.dp,
                baseHeaderHeight = railBudget.baseHeaderHeight,
                minHeaderHeight = railBudget.minHeaderHeight,
                extraFixedHeight = railBudget.extraFixedHeight,
                overflowFadeColor = cs.surface,
            ) {
                if (compactPolicy.mergeHeaderIntoRail) {
                    ShellCompactRailHeaderSection(state = state)
                    ThemedHorizontalDivider(thickness = chromeRuleWidth, color = terminalChrome.railDividerColor)
                }
                val navLabel = stringResource(R.string.shell_root_nav)
                val cleanNavLabel = navLabel.removePrefix("//").trimStart()
                Text(
                    navLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.primary,
                    modifier = Modifier
                        .padding(horizontal = LocalLinkpointDensity.current.compactSpacing, vertical = LocalLinkpointDensity.current.microSpacing)
                        .semantics { if (cleanNavLabel != navLabel) contentDescription = cleanNavLabel },
                )
                val isCompressed = fitMetrics.compressionPass > 0
                for (dest in state.navLayout.wideItems) {
                    val active = state.isWideDestinationActive(dest)
                    val badgeCount = state.badgeCount(dest)
                    val tabFg = if (active) cs.onPrimaryContainer else cs.onSurface
                    Row(
                        modifier =
                        Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .defaultMinSize(minWidth = 48.dp)
                            .railItemModifier(selected = active, destination = dest)
                            .clip(navShape)
                            .themedBorder(color = if (active) cs.primary else cs.outlineVariant, width = chromeRuleWidth, shape = navShape)
                            .background(if (active) cs.primaryContainer else cs.surface, navShape)
                            .shellTabSelectable(
                                selected = active,
                                shape = navShape,
                                onClick = { state.onSelectDestination(dest) },
                            )
                            .shellChatDropTarget(state, dest, navShape)
                            .padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = if (isCompressed) LocalLinkpointDensity.current.microSpacing else LocalLinkpointDensity.current.menuItemVerticalPadding)
                            .testTag("nav_tab_${dest.testTagKey}"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                    ) {
                        Text(
                            text = if (active) "> " else "  ",
                            style = MaterialTheme.typography.labelMedium,
                            color = tabFg,
                            modifier = Modifier.clearAndSetSemantics {},
                        )
                        Text(
                            text = localizedTabLabel(dest, ShellTabLabelCasing.UPPERCASE, useRailLabel = true),
                            style = MaterialTheme.typography.labelMedium,
                            color = tabFg,
                            maxLines = if (isCompressed) 1 else 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        ShellTabBadge(count = badgeCount, destination = dest, active = active)
                    }
                }
            }
            ThemedVerticalDivider(thickness = chromeRuleWidth, color = terminalChrome.railDividerColor)
        }

        ShellScaffoldFrame(
            state = state,
            modifier = Modifier.weight(1f),
            containerColor = cs.background,
            topBar = {
                ShellTopBarFrame(
                    host = state.host,
                    modifier = Modifier.background(cs.surface),
                    contentModifier = if (compactPolicy.collapseHeaderToSingleLine) {
                        Modifier
                    } else {
                        Modifier.heightIn(min = packGeometry.toolbarHeightDp.dp)
                    },
                ) {
                    ShellHeaderWithBottomRule(
                        overlayRule = compactPolicy.collapseHeaderToSingleLine,
                        rule = { ThemedHorizontalDivider(thickness = chromeRuleWidth, color = terminalChrome.barDividerColor) },
                    ) {
                        ShellHeaderRow(
                            state = state,
                            modifier = Modifier.padding(
                                horizontal = LocalLinkpointDensity.current.listSpacing,
                                vertical = if (compactPolicy.collapseHeaderToSingleLine) 0.dp else LocalLinkpointDensity.current.compactSpacing,
                            ),
                            titleText =
                            if (state.layout.uppercaseHeaders) {
                                "[ ${state.title.uppercase()} ]"
                            } else {
                                "[ ${state.title} ]"
                            },
                            titleContentDescription = state.title,
                            subtitleText =
                            if (state.subtitle.isNotBlank()) {
                                stringResource(R.string.shell_root_uid, state.subtitle.uppercase())
                            } else {
                                ""
                            },
                            titleStyle = MaterialTheme.typography.titleSmall,
                            titleColor = cs.primary,
                        )
                    }
                }
            },
            bottomBar = {
                ShellBottomBarContainer(
                    minHeight = dockBarHeight,
                    color = cs.surface,
                    modifier = Modifier.testTag("shell_terminal_bar"),
                ) {
                    ThemedHorizontalDivider(
                        modifier = Modifier.testTag("shell_terminal_bar_top_divider"),
                        thickness = chromeRuleWidth,
                        color = terminalChrome.barDividerColor,
                    )
                    val terminalBarHorizontalPadding = (spacingUnit * 0.2f).coerceIn(2.dp, 4.dp)
                    val terminalInterTabSpacing = (listSpacing * 0.25f).coerceIn(2.dp, 4.dp)
                    val terminalTabHorizontalPadding = 2.dp
                    val terminalTabLabelStyle = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.2.sp)
                    AdaptiveCompactNavBar(
                        items = state.navLayout.compactItems,
                        selectedItem = state.navLayout.compactSelectionFor(state.selectedDestination),
                        contentPadding = PaddingValues(
                            horizontal = terminalBarHorizontalPadding,
                            vertical = (spacingUnit * 0.4f).coerceIn(2.dp, LocalLinkpointDensity.current.compactSpacing),
                        ),
                        horizontalArrangement = Arrangement.spacedBy(terminalInterTabSpacing),
                        scrollHorizontalArrangement = Arrangement.spacedBy(terminalInterTabSpacing),
                        overflowLabelStyle = terminalTabLabelStyle,
                        overflowLabelCasing = ShellTabLabelCasing.UPPERCASE,
                        overflowTabHorizontalPadding = terminalTabHorizontalPadding,
                        overflowActivePrefix = ">",
                    ) { dest, itemModifier, isScrollable ->
                        val active = state.navLayout.compactSelectionFor(state.selectedDestination) == dest
                        val badgeCount = state.badgeCount(dest)
                        val tabFg = if (active) cs.onPrimaryContainer else cs.onSurfaceVariant
                        Column(
                            modifier =
                            itemModifier
                                .minimumInteractiveComponentSize()
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .clip(navShape)
                                .themedBorder(color = if (active) cs.primary else cs.outlineVariant, width = chromeRuleWidth, shape = navShape).background(
                                    if (active) cs.primaryContainer else Color.Transparent,
                                    navShape,
                                ).shellTabSelectable(
                                    selected = active,
                                    shape = navShape,
                                    onClick = { state.onSelectDestination(dest) },
                                ).padding(vertical = LocalLinkpointDensity.current.microSpacing, horizontal = if (isScrollable) LocalLinkpointDensity.current.listSpacing else terminalTabHorizontalPadding)
                                .testTag("nav_tab_${dest.testTagKey}"),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            ShellBadgedTabIcon(
                                destination = dest,
                                badgeCount = badgeCount,
                                tint = tabFg,
                                iconSize = 16.dp,
                                active = active,
                            )
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (active) {
                                    Text(
                                        text = ">",
                                        style = terminalTabLabelStyle,
                                        color = tabFg,
                                        modifier = Modifier.clearAndSetSemantics {},
                                    )
                                }
                                Text(
                                    text = localizedTabLabel(dest, ShellTabLabelCasing.UPPERCASE),
                                    style = terminalTabLabelStyle,
                                    color = tabFg,
                                    maxLines = 1,
                                    softWrap = false,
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
