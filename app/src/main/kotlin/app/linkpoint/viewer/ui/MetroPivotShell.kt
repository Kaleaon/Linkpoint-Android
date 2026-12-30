package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedVerticalDivider

/**
 * 4. Metro / Zune HD: authentic Windows Phone 7 & Zune HD typographic panorama shell —
 * uppercase crisp app eyebrow, massive Light-weight lowercase pivot headers with off-edge
 * muted peek, 0dp flat chrome, and subtle WP7 bottom application bar ellipsis cue.
 */
@Composable
internal fun MetroPivotShell(
    state: ShellChromeState,
    content: @Composable () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val navShape = state.look.navIndicatorShape
    val spacingUnit = state.layout.spacingUnit
    val listSpacing = state.look.listSpacing
    val packGeometry = state.packGeometry
    val panelGap = packGeometry.panelGapDp.dp
    val dockBarHeight = packGeometry.dockBarHeightDp.dp
    val compactPolicy = rememberShellCompactHeightPolicy(state)
    val renderedNavChromeMode = state.renderedNavChromeMode ?: resolveRenderedNavChromeMode(
        effectiveNavChrome = NavChrome.TOP_PIVOT,
        useStartRail = compactPolicy.useStartRail,
        isUltraCompact = state.isUltraCompact,
        suppressPspPivotStrip = false,
    )
    val compactPhoneMode = !state.isWide
    val compactWorldMode = isMetroCompactWorldMode(state) && renderedNavChromeMode != RenderedNavChromeMode.START_RAIL
    val compactHeaderMinHeight = resolveMetroCompactHeaderMinHeight(
        isWide = state.isWide,
        toolbarHeight = packGeometry.toolbarHeightDp.dp,
    )
    val compactAppBarMinHeight = resolveMetroCompactAppBarMinHeight(
        isWide = state.isWide,
        dockBarHeight = dockBarHeight,
    )
    val chromeBorder = state.look.panelBorder
    val chromeRuleWidth = resolveShellRuleWidth(state.layout.borderWidth)
    val chromeElevation = resolveShellChromeElevation(state.look.shadowPolicy, state.look.cardElevation)
    Row(Modifier.fillMaxSize().background(cs.background)) {
        if (renderedNavChromeMode == RenderedNavChromeMode.START_RAIL) {
            val railBaseGap = (panelGap * 0.5f).coerceIn(2.dp, 8.dp)
            val railBudget = resolveShellRailChromeBudget(
                baseGap = railBaseGap,
                mergeHeaderIntoRail = compactPolicy.mergeHeaderIntoRail,
                dividerThickness = chromeRuleWidth,
            )
            ScrollableShellRail(
                baseWidth = resolveTextOnlyPackRailBaseWidth(packGeometry),
                maxWidth = SHELL_TEXT_RAIL_MAX_WIDTH,
                modifier =
                Modifier
                    .fillMaxHeight()
                    .background(cs.background)
                    .shadow(chromeElevation, RectangleShape)
                    .testTag("shell_metro_rail"),
                contentPadding = PaddingValues(LocalLinkpointDensity.current.listSpacing),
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
                for (dest in state.navLayout.wideItems) {
                    val active = state.isWideDestinationActive(dest)
                    val badgeCount = state.badgeCount(dest)
                    Row(
                        modifier =
                        Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .defaultMinSize(minWidth = 48.dp)
                            .railItemModifier(selected = active, destination = dest)
                            .clip(navShape)
                            .shellTabSelectable(
                                selected = active,
                                shape = navShape,
                                onClick = { state.onSelectDestination(dest) },
                            )
                            .shellChatDropTarget(state, dest, RectangleShape)
                            .padding(vertical = if (fitMetrics.compressionPass > 0) LocalLinkpointDensity.current.microSpacing else LocalLinkpointDensity.current.compactSpacing, horizontal = LocalLinkpointDensity.current.microSpacing)
                            .testTag("nav_tab_${dest.testTagKey}"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    ) {
                        Box(
                            modifier =
                            Modifier
                                .width(3.dp)
                                .height(24.dp)
                                .background(if (active) cs.primary else Color.Transparent),
                        )
                        Text(
                            text = localizedTabLabel(dest, ShellTabLabelCasing.LOWERCASE, useRailLabel = true),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = if (active) FontWeight.Normal else FontWeight.Light,
                            color = if (active) cs.onBackground else lp.mutedTabOnBackground,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        ShellTabBadge(count = badgeCount, destination = dest, active = active)
                    }
                }
            }
            ThemedVerticalDivider(thickness = chromeRuleWidth)
        }

        ShellScaffoldFrame(
            state = state,
            modifier = Modifier.weight(1f),
            containerColor = cs.background,
            hideBottomBarOnWide = true,
            topBar = {
                ShellTopBarFrame(
                    host = state.host,
                    modifier =
                    Modifier
                        .background(cs.background)
                        .testTag("shell_metro_pivot"),
                ) {
                    val ultraCompactMetro = renderedNavChromeMode == RenderedNavChromeMode.COMPACT_BAR
                    val hasSubscreenHeader = state.subscreenHeader != null
                    val headerTitleStyle = if (hasSubscreenHeader) {
                        MaterialTheme.typography.headlineSmall
                    } else {
                        MaterialTheme.typography.labelMedium
                    }
                    val headerTitleColor = if (hasSubscreenHeader) cs.onBackground else cs.primary
                    val headerTitleFontWeight = if (hasSubscreenHeader) FontWeight.Light else FontWeight.Bold
                    val headerTitleLetterSpacing = if (hasSubscreenHeader) {
                        state.layout.headerLetterSpacing.sp
                    } else {
                        1.4.sp
                    }
                    if (ultraCompactMetro) {
                        ShellHeaderRow(
                            state = state,
                            modifier = Modifier.padding(start = LocalLinkpointDensity.current.screenPadding, end = LocalLinkpointDensity.current.microSpacing, top = 0.dp),
                            titleText = stringResource(R.string.shell_root_linkpoint, state.title.uppercase()),
                            subtitleText = "",
                            titleStyle = headerTitleStyle,
                            titleColor = headerTitleColor,
                            titleFontWeight = headerTitleFontWeight,
                            titleLetterSpacing = headerTitleLetterSpacing,
                            minHeight = 48.dp,
                            subscreenTitleTransform = { it.lowercase() },
                        )
                    } else if (!compactWorldMode) {
                        // Crisp WP7/Zune uppercase app eyebrow row (or 24sp Light lowercase pivot title for hosted subscreens)
                        ShellHeaderRow(
                            state = state,
                            modifier = Modifier.padding(
                                start = LocalLinkpointDensity.current.sectionSpacing,
                                end = LocalLinkpointDensity.current.compactSpacing,
                                top = if (compactPolicy.collapseHeaderToSingleLine || compactPhoneMode) 0.dp else LocalLinkpointDensity.current.compactSpacing,
                            ),
                            titleText = stringResource(R.string.shell_root_linkpoint, state.title.uppercase()),
                            subtitleText = if (compactPhoneMode) "" else state.subtitle.lowercase(),
                            titleStyle = headerTitleStyle,
                            titleColor = headerTitleColor,
                            titleFontWeight = headerTitleFontWeight,
                            titleLetterSpacing = headerTitleLetterSpacing,
                            minHeight = compactHeaderMinHeight,
                            subscreenTitleTransform = { it.lowercase() },
                        )
                    }
                    if (renderedNavChromeMode == RenderedNavChromeMode.PIVOT_ONLY) {
                        val bookLeadingPaneWidthDp = rememberBookLeadingPaneWidthDp(
                            viewportWidthDp = state.viewportWidthDp ?: rememberWindowWidthDp(),
                        )
                        // Zune/WP7 horizontal panorama pivot strip (5 canonical compactPivotSections, 0dp accent rule)
                        val pivotItems = state.navLayout.pivotItems
                        val pivotStrip: @Composable () -> Unit = {
                            AdaptiveCompactNavBar(
                                items = pivotItems,
                                selectedItem = state.selectedDestination.takeIf { it in pivotItems },
                                modifier = if (bookLeadingPaneWidthDp != null) {
                                    Modifier.widthIn(max = bookLeadingPaneWidthDp)
                                } else {
                                    Modifier
                                },
                                forceScroll = true,
                                overflowFadeColor = cs.background,
                                contentPadding = resolveMetroCompactPivotContentPadding(
                                    spacingUnit = spacingUnit,
                                    compactPhoneMode = compactPhoneMode,
                                ),
                                scrollHorizontalArrangement = Arrangement.spacedBy((listSpacing * 2f).coerceIn(12.dp, 24.dp)),
                                verticalAlignment = if (compactPhoneMode) Alignment.CenterVertically else Alignment.Bottom,
                            ) { dest, itemModifier, _ ->
                                MetroCompactPivotTab(
                                    dest = dest,
                                    active = state.isDestinationActive(dest),
                                    badgeCount = state.badgeCount(dest),
                                    compactPhoneMode = compactPhoneMode,
                                    navShape = navShape,
                                    onSelect = { state.onSelectDestination(dest) },
                                    modifier = itemModifier,
                                )
                            }
                        }
                        if (bookLeadingPaneWidthDp != null) {
                            Box(
                                modifier = Modifier.fillMaxWidth(),
                                contentAlignment = Alignment.CenterStart,
                            ) {
                                pivotStrip()
                            }
                        } else {
                            pivotStrip()
                        }
                    }
                }
            },
            bottomBar = {
                if (renderedNavChromeMode == RenderedNavChromeMode.COMPACT_BAR) {
                    ShellBottomBarContainer(
                        minHeight = 52.dp,
                        color = cs.surfaceContainerLow,
                        border = chromeBorder,
                        verticalArrangement = Arrangement.Center,
                        modifier = Modifier.testTag("shell_metro_appbar"),
                    ) {
                        val metroInlineIconSpacing = LocalLinkpointLook.current.densityTokens.microSpacing
                        val metroPerTabBadgeExtraWidthDp = state.navLayout.compactItems.associateWith { dest ->
                            rememberInlineBadgedTabIconExtraWidthDp(
                                badgeCount = state.badgeCount(dest),
                                iconSize = 16.dp,
                            )
                        }
                        AdaptiveCompactNavBar(
                            items = state.navLayout.compactItems,
                            selectedItem = state.navLayout.compactSelectionFor(state.selectedDestination),
                            contentPadding = PaddingValues(
                                horizontal = (spacingUnit * 0.4f).coerceIn(LocalLinkpointDensity.current.microSpacing, LocalLinkpointDensity.current.compactSpacing),
                                vertical = 2.dp,
                            ),
                            horizontalArrangement = Arrangement.spacedBy((listSpacing * 0.3f).coerceIn(2.dp, 4.dp)),
                            scrollHorizontalArrangement = Arrangement.spacedBy((listSpacing * 0.3f).coerceIn(2.dp, 4.dp)),
                            overflowFadeColor = cs.surfaceContainerLow,
                            overflowLabelStyle = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            overflowLabelCasing = ShellTabLabelCasing.LOWERCASE,
                            overflowTabHorizontalPadding = LocalLinkpointDensity.current.microSpacing,
                            overflowInlineIconReservedWidthDp = 16.dp + metroInlineIconSpacing,
                            overflowPerTabInlineReservedWidthDp = { dest -> metroPerTabBadgeExtraWidthDp[dest] ?: 0.dp },
                        ) { dest, itemModifier, isScrollable ->
                            val active = state.navLayout.compactSelectionFor(state.selectedDestination) == dest
                            val badgeCount = state.badgeCount(dest)
                            val fg = if (active) cs.primary else lp.mutedTabOnBackground
                            Column(
                                modifier =
                                itemModifier
                                    .minimumInteractiveComponentSize()
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .clip(navShape)
                                    .shellTabSelectable(
                                        selected = active,
                                        shape = navShape,
                                        onClick = { state.onSelectDestination(dest) },
                                    ).padding(vertical = 2.dp, horizontal = if (isScrollable) LocalLinkpointDensity.current.listSpacing else LocalLinkpointDensity.current.microSpacing)
                                    .testTag("nav_tab_${dest.testTagKey}"),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing, Alignment.CenterVertically),
                            ) {
                                Box(
                                    modifier =
                                    Modifier
                                        .width(if (active) 24.dp else 0.dp)
                                        .height(2.dp)
                                        .background(if (active) cs.primary else Color.Transparent),
                                )
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                                ) {
                                    ShellBadgedTabIcon(
                                        destination = dest,
                                        badgeCount = badgeCount,
                                        tint = fg,
                                        iconSize = 16.dp,
                                        active = active,
                                    )
                                    Text(
                                        text = localizedTabLabel(dest, ShellTabLabelCasing.LOWERCASE),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = if (active) FontWeight.Bold else FontWeight.Light,
                                        color = fg,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = if (isScrollable) TextOverflow.Clip else TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                } else {
                    // Authentic WP7 minimalist application bar strip with interactive ellipsis menu for secondary destinations
                    val windowClass = currentLinkpointWindowClass()
                    val balanceFoldedIntoHeaderOverflow =
                        state.isUltraCompactWidth ||
                            shouldFoldBalanceIntoOverflow(windowClass.widthDp.toInt())
                    val pivotItems = state.navLayout.pivotItems
                    val moreBadgeCount = state.badgeCount(NavDestination.MORE)
                    val overflowActions = metroOverflowMenuActions(
                        state = state,
                        includeHeaderActions = false,
                        pivotItems = pivotItems,
                    )
                    val activeOverflowLabel = if (state.selectedDestination !in pivotItems) {
                        localizedTabLabel(state.selectedDestination)
                    } else {
                        null
                    }
                    val unreadLabel = if (moreBadgeCount > 0) {
                        pluralStringResource(
                            R.plurals.shell_tab_unread_count,
                            moreBadgeCount,
                            moreBadgeCount,
                        )
                    } else {
                        null
                    }
                    val overflowStateDescription = formatMetroOverflowStateDescription(
                        activeOverflowLabel = activeOverflowLabel,
                        unreadLabel = unreadLabel,
                    )
                    ShellBottomBarContainer(
                        minHeight = compactAppBarMinHeight,
                        color = cs.surfaceContainerLow,
                        border = chromeBorder,
                        verticalArrangement = Arrangement.Center,
                        modifier = Modifier.testTag("shell_metro_appbar"),
                    ) {
                        MetroCompactAppBarRow(
                            statusText = formatMetroCompactAppBarStatusText(
                                destinationLabel = localizedTabLabel(
                                    state.selectedDestination,
                                    ShellTabLabelCasing.LOWERCASE,
                                ),
                                balance = state.balance,
                                compactWorldMode = compactWorldMode,
                                balanceFoldedIntoHeaderOverflow = balanceFoldedIntoHeaderOverflow,
                            ),
                            actions = overflowActions,
                            overflowStateDescription = overflowStateDescription,
                            moreBadgeCount = moreBadgeCount,
                            trailingActions = if (compactWorldMode) {
                                {
                                    HeaderActionIcons(
                                        state = state,
                                        forceCollapseSecondary = true,
                                    )
                                }
                            } else {
                                null
                            },
                        )
                    }
                }
            },
            content = content,
        )
    }
}
