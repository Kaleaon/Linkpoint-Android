package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedVerticalDivider

private const val EDITORIAL_SUBTITLE_MAX_WIDTH_CH_FACTOR = 46f * 0.55f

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
            val railItemDividerThickness = resolvePressRailItemDividerThickness(
                dividerThickness = chromeRuleWidth,
                highContrast = state.look.highContrast,
            )
            val activeSafetyPillCount = if (compactPolicy.mergeHeaderIntoRail) {
                rememberActiveCompactRailSafetyPillCount(state)
            } else {
                0
            }
            val safetyPillSpacing = LocalLinkpointDensity.current.microSpacing.coerceAtMost(
                SHELL_COMPACT_RAIL_HEADER_STACK_GAP,
            )
            val railBudget = resolvePressRailChromeBudget(
                baseGap = railBaseGap,
                mergeHeaderIntoRail = compactPolicy.mergeHeaderIntoRail,
                dividerThickness = chromeRuleWidth,
                fontScale = currentEffectiveFontScale(),
                highContrast = state.look.highContrast,
                itemCount = state.navLayout.wideItems.size,
                activeSafetyPillCount = activeSafetyPillCount,
                safetyPillSpacing = safetyPillSpacing,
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
                            thickness = railItemDividerThickness,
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
                    val mastheadTitleStyle = LayoutPacks.editorialMastheadTitleStyle(state.layout, typography)
                    val mastheadSubtitleStyle = LayoutPacks.editorialMastheadSubtitleStyle(state.layout, typography)
                    val subtitleMaxWidth = with(LocalDensity.current) {
                        val subtitleFontSizeDp = if (mastheadSubtitleStyle.fontSize.isSp) {
                            mastheadSubtitleStyle.fontSize.toDp()
                        } else {
                            12.dp
                        }
                        subtitleFontSizeDp * EDITORIAL_SUBTITLE_MAX_WIDTH_CH_FACTOR
                    }
                    val collapseHeader = rememberShouldCollapseShellHeader(compactPolicy, state)
                    ShellHeaderWithBottomRule(
                        overlayRule = compactPolicy.collapseHeaderToSingleLine,
                        rule = {
                            ThemedHorizontalDivider(
                                modifier = Modifier
                                    .padding(horizontal = LocalLinkpointDensity.current.screenPadding)
                                    .testTag("shell_press_masthead_rule"),
                                style = ThemedDividerStyle.DOUBLE_EDITORIAL,
                            )
                        },
                    ) {
                        ShellHeaderRow(
                            state = state,
                            modifier = Modifier.padding(
                                start = LocalLinkpointDensity.current.sectionSpacing,
                                end = LocalLinkpointDensity.current.compactSpacing,
                                top = if (collapseHeader) 0.dp else LocalLinkpointDensity.current.menuItemVerticalPadding,
                                bottom = if (compactPolicy.collapseHeaderToSingleLine) 0.dp else LocalLinkpointDensity.current.compactSpacing,
                            ),
                            titleStyle = mastheadTitleStyle,
                            subtitleStyle = mastheadSubtitleStyle,
                            subtitleMaxLines = if (collapseHeader) 1 else 2,
                            subtitleMaxWidth = subtitleMaxWidth,
                            collapseToSingleLine = collapseHeader,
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
