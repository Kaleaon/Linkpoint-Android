package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.ArtDecoRuleHeaderDivider
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedVerticalDivider
import app.linkpoint.viewer.ui.components.resolveThemedDividerStyle

/** 5. Art Deco: architectural left rail on wide screens and double-ruled bottom bar on phones. */
@Composable
internal fun RuleAndRailShell(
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
    val effectiveFontScale = currentEffectiveFontScale()
    val collapseHeader = rememberShouldCollapseShellHeader(compactPolicy, state)
    val activeTabIndicatorColor = resolveRuleAndRailActiveTabIndicatorColor(
        primary = cs.primary,
        primaryContainer = cs.primaryContainer,
        onPrimaryContainer = cs.onPrimaryContainer,
        chromeFloor = state.look.chromeFloor,
    )
    val railAccentColor = ColorContrast.ensureMinContrast(
        fg = cs.primary,
        bg = cs.surfaceContainerLow,
        minRatio = state.look.chromeFloor,
    )

    Row(
        modifier =
        Modifier
            .fillMaxSize()
            .background(cs.background)
            .testTag("shell_rule_rail"),
    ) {
        if (compactPolicy.useStartRail) {
            val ruleRailMinHeaderHeight = resolveRuleAndRailMinHeaderHeight(
                mergeHeaderIntoRail = compactPolicy.mergeHeaderIntoRail,
                fontScale = effectiveFontScale,
            )
            val ruleRailBaseHeaderHeight = maxOf(
                resolveRuleAndRailBaseHeaderHeight(
                    mergeHeaderIntoRail = compactPolicy.mergeHeaderIntoRail,
                    fontScale = effectiveFontScale,
                ),
                ruleRailMinHeaderHeight,
            )
            ScrollableShellRail(
                baseWidth = resolvePackRailBaseWidth(packGeometry),
                modifier =
                Modifier
                    .fillMaxHeight()
                    .background(cs.surfaceContainerLow)
                    .shadow(chromeElevation, RectangleShape)
                    .testTag("shell_rule_rail_rail"),
                contentPadding = PaddingValues(vertical = LocalLinkpointDensity.current.compactSpacing),
                baseGap = (panelGap * 0.5f).coerceIn(0.dp, 6.dp),
                itemCount = state.navLayout.wideItems.size,
                baseItemHeight = 68.dp,
                baseHeaderHeight = ruleRailBaseHeaderHeight,
                primaryItemMinHeight = resolveRuleAndRailPrimaryItemMinHeight(fontScale = effectiveFontScale),
                minHeaderHeight = ruleRailMinHeaderHeight,
                horizontalAlignment = Alignment.CenterHorizontally,
                overflowFadeColor = cs.surfaceContainerLow,
            ) {
                val isCompressed = fitMetrics.compressionPass > 0
                val allowCompressedTwoLines = canWrapCompressedLabel(
                    iconHeight = 18.dp,
                    verticalPadding = 6.dp,
                )
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    if (compactPolicy.mergeHeaderIntoRail) {
                        ShellCompactRailHeaderSection(state = state)
                    }
                    ShellStackedRailWordmark(
                        state = state,
                        modifier =
                        Modifier
                            .padding(
                                top = if (isCompressed) 2.dp else LocalLinkpointDensity.current.microSpacing,
                                start = LocalLinkpointDensity.current.microSpacing,
                                end = LocalLinkpointDensity.current.microSpacing,
                            ).testTag("shell_rule_rail_wordmark"),
                        foregroundColor = cs.primary,
                        surfaceColor = cs.surfaceContainerLow,
                    )
                    val accentSpacer = if (isCompressed) 2.dp else 6.dp
                    Spacer(Modifier.height(accentSpacer))
                    Box(
                        modifier =
                        Modifier
                            .width(24.dp)
                            .height(2.dp)
                            .background(railAccentColor),
                    )
                    Spacer(Modifier.height(accentSpacer))
                }
                val itemHairlineColor =
                    resolveThemedDividerStyle(
                        state.look,
                        style = ThemedDividerStyle.SUBTLE,
                        surfaceColor = cs.surfaceContainerLow,
                    ).color
                val itemHairlineThickness = (chromeRuleWidth * 0.5f).coerceAtLeast(0.5.dp)
                val activeTabContentColor = ColorContrast.bestOnColor(
                    container = cs.primaryContainer,
                    preferred = cs.onPrimaryContainer,
                    alternate = cs.onSurface,
                    minRatio = state.look.textFloor,
                )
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
                            .background(if (active) cs.primaryContainer else Color.Transparent)
                            .drawBehind {
                                val strokePx = itemHairlineThickness.toPx()
                                val y = size.height - strokePx * 0.5f
                                drawLine(
                                    color = itemHairlineColor,
                                    start = Offset(0f, y),
                                    end = Offset(size.width, y),
                                    strokeWidth = strokePx,
                                )
                            }
                            .shellTabSelectable(
                                selected = active,
                                shape = navShape,
                                onClick = { state.onSelectDestination(dest) },
                            )
                            .shellChatDropTarget(state, dest, RectangleShape)
                            .testTag("nav_tab_${dest.testTagKey}"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier =
                            Modifier
                                .width(3.dp)
                                .height(32.dp)
                                .background(if (active) activeTabIndicatorColor else Color.Transparent),
                        )
                        Column(
                            modifier =
                            Modifier
                                .weight(1f)
                                .padding(
                                    vertical = if (isCompressed) 2.dp else LocalLinkpointDensity.current.menuItemVerticalPadding,
                                    horizontal = if (isCompressed) 2.dp else LocalLinkpointDensity.current.microSpacing,
                                ),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            ShellBadgedTabIcon(
                                destination = dest,
                                badgeCount = badgeCount,
                                tint = if (active) activeTabContentColor else cs.onSurfaceVariant,
                                modifier = Modifier.testTag("nav_tab_icon_${dest.testTagKey}"),
                                iconSize = if (isCompressed) 18.dp else 20.dp,
                                active = active,
                            )
                            Spacer(Modifier.height(if (isCompressed) 2.dp else 3.dp))
                            val railTabLabel = localizedTabLabel(
                                dest,
                                ShellTabLabelCasing.UPPERCASE,
                                useRailLabel = true,
                            )
                            val railTabColor = if (active) activeTabContentColor else cs.onSurfaceVariant
                            val baseLabelStyle = MaterialTheme.typography.labelSmall
                            val railTabStyle = if (isCompressed) {
                                baseLabelStyle.copy(
                                    letterSpacing = 0.2.sp,
                                    lineHeight = if (allowCompressedTwoLines) (baseLabelStyle.lineHeight.value * 0.8125f).sp else baseLabelStyle.lineHeight,
                                )
                            } else {
                                baseLabelStyle
                            }
                            if (isCompressed && !allowCompressedTwoLines) {
                                Text(
                                    text = railTabLabel,
                                    style = railTabStyle,
                                    color = railTabColor,
                                    maxLines = 1,
                                    softWrap = true,
                                    textAlign = TextAlign.Center,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("nav_tab_label_${dest.testTagKey}"),
                                )
                            } else {
                                Text(
                                    text = railTabLabel,
                                    style = railTabStyle,
                                    color = railTabColor,
                                    maxLines = 2,
                                    softWrap = true,
                                    textAlign = TextAlign.Center,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("nav_tab_label_${dest.testTagKey}"),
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
                    if (!collapseHeader) {
                        // Signature leading double hairline architectural stepped rule with metallic gold highlights
                        ArtDecoRuleHeaderDivider(
                            modifier = Modifier.testTag("shell_rule_rail_top_divider"),
                            metallic = LocalLinkpoint.current.metallic,
                            fallbackAccent = cs.primary,
                            showSteppedTicks = true,
                            surfaceBackground = cs.surface,
                        )
                    }
                    ShellHeaderWithBottomRule(
                        overlayRule = collapseHeader,
                        rule = {
                            ThemedHorizontalDivider(
                                modifier = Modifier.testTag("shell_rule_rail_bottom_header_divider"),
                                thickness = chromeRuleWidth,
                            )
                        },
                    ) {
                        val headerTitleColor = ColorContrast.ensureMinContrast(
                            fg = cs.primary,
                            bg = cs.surface,
                            minRatio = state.look.textFloor,
                        )
                        val subscreenHeader = state.subscreenHeader
                        val activeRuleSubtitle = if (subscreenHeader != null) {
                            subscreenHeader.subtitle.orEmpty()
                        } else {
                            state.subtitle
                        }
                        val showRuleSubtitle = !collapseHeader && activeRuleSubtitle.isNotBlank()
                        val titleLetterSpacing = resolveRuleAndRailTitleLetterSpacing(
                            isWide = state.isWide,
                            isSubscreen = subscreenHeader != null,
                            collapseHeader = collapseHeader,
                            fontScale = effectiveFontScale,
                            isUltraCompactWidth = state.isUltraCompactWidth,
                        )
                        Column(Modifier.fillMaxWidth()) {
                            ShellHeaderRow(
                                state = state,
                                modifier =
                                Modifier
                                    .padding(
                                        start = if (subscreenHeader != null) {
                                            LocalLinkpointDensity.current.microSpacing
                                        } else {
                                            LocalLinkpointDensity.current.screenPadding
                                        },
                                        end = LocalLinkpointDensity.current.microSpacing,
                                        top = if (collapseHeader) 0.dp else LocalLinkpointDensity.current.compactSpacing,
                                        bottom = if (collapseHeader || showRuleSubtitle) 0.dp else LocalLinkpointDensity.current.compactSpacing,
                                    ).testTag("shell_rule_rail_header_row"),
                                titleText = state.title,
                                titleTransform = { it.uppercase() },
                                subtitleText = "",
                                showInlineSubtitle = false,
                                titleStyle = MaterialTheme.typography.titleSmall,
                                titleColor = headerTitleColor,
                                titleFontWeight = FontWeight.SemiBold,
                                titleLetterSpacing = titleLetterSpacing,
                                titleTextAlign = TextAlign.Start,
                                collapseToSingleLine = collapseHeader,
                            )
                            if (showRuleSubtitle) {
                                Text(
                                    text = activeRuleSubtitle.uppercase(),
                                    style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.16.em),
                                    color = ColorContrast.ensureMinContrast(
                                        fg = cs.onSurfaceVariant,
                                        bg = cs.surface,
                                        minRatio = state.look.textFloor,
                                    ),
                                    textAlign = TextAlign.Center,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(
                                            start = LocalLinkpointDensity.current.screenPadding,
                                            end = LocalLinkpointDensity.current.screenPadding,
                                            top = 2.dp,
                                            bottom = LocalLinkpointDensity.current.compactSpacing,
                                        )
                                        .testTag("shell_rule_rail_subtitle"),
                                )
                            }
                        }
                    }
                }
            },
            bottomBar = {
                ShellBottomBarContainer(
                    minHeight = dockBarHeight,
                    color = cs.surfaceContainerLow,
                    border = chromeBorder,
                    topDividerStyle = ThemedDividerStyle.DOUBLE_EDITORIAL,
                    modifier = Modifier.testTag("shell_rule_rail_bar"),
                ) {
                    ThemedHorizontalDivider(
                        modifier = Modifier.testTag("shell_rule_rail_bottom_divider"),
                        thickness = chromeRuleWidth,
                        color = railAccentColor,
                        style = ThemedDividerStyle.DOUBLE_EDITORIAL,
                    )
                    val barHorizontalPadding = (spacingUnit * 0.25f).coerceIn(0.dp, 4.dp)
                    val activeCompactTabContentColor = ColorContrast.bestOnColor(
                        container = cs.primaryContainer,
                        preferred = cs.onPrimaryContainer,
                        alternate = cs.onSurface,
                        minRatio = state.look.textFloor,
                    )
                    val ruleRailTabLabelStyle = MaterialTheme.typography.labelSmall
                    val ruleRailTabHorizontalPadding = 2.dp
                    // Book posture: the bar spans only the leading split
                    // pane, so resolve through the book-pane clamp instead
                    // of the full viewport width; otherwise the overflow
                    // decision measures 600dp slots while layout squeezes
                    // tabs below the 48dp minimum and ellipsizes labels.
                    val ruleRailAvailableWidthDp =
                        LocalCompactNavBarAvailableWidth.current
                            ?: rememberCompactNavBarAvailableWidthDp(
                                viewportWidthDp = state.viewportWidthDp?.takeIf { it > 0.dp }
                                    ?: rememberWindowWidthDp(),
                            )
                    AdaptiveCompactNavBar(
                        items = state.navLayout.compactItems,
                        selectedItem = state.navLayout.compactSelectionFor(state.selectedDestination),
                        contentPadding = PaddingValues(
                            start = barHorizontalPadding,
                            top = LocalLinkpointDensity.current.microSpacing,
                            end = barHorizontalPadding,
                        ),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        scrollHorizontalArrangement = Arrangement.spacedBy((listSpacing * 0.5f).coerceIn(2.dp, 8.dp)),
                        availableWidthDp = ruleRailAvailableWidthDp,
                        overflowFadeColor = cs.surfaceContainerLow,
                        overflowLabelStyle = ruleRailTabLabelStyle,
                        overflowLabelCasing = ShellTabLabelCasing.UPPERCASE,
                        overflowTabHorizontalPadding = ruleRailTabHorizontalPadding,
                    ) { dest, itemModifier, isScrollable ->
                        val active = state.navLayout.compactSelectionFor(state.selectedDestination) == dest
                        val badgeCount = state.badgeCount(dest)
                        Column(
                            modifier =
                            itemModifier
                                .minimumInteractiveComponentSize()
                                .defaultMinSize(minWidth = 48.dp, minHeight = 52.dp)
                                .clip(navShape)
                                .background(if (active) cs.primaryContainer else Color.Transparent)
                                .shellTabSelectable(
                                    selected = active,
                                    shape = navShape,
                                    onClick = { state.onSelectDestination(dest) },
                                ).testTag("nav_tab_${dest.testTagKey}"),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Box(
                                modifier =
                                (if (isScrollable) Modifier.width(32.dp) else Modifier.fillMaxWidth(0.7f))
                                    .height(3.dp)
                                    .background(if (active) activeTabIndicatorColor else Color.Transparent),
                            )
                            Column(
                                modifier = Modifier.padding(
                                    vertical = LocalLinkpointDensity.current.microSpacing,
                                    horizontal = if (isScrollable) LocalLinkpointDensity.current.listSpacing else ruleRailTabHorizontalPadding,
                                ),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                            ) {
                                ShellBadgedTabIcon(
                                    destination = dest,
                                    badgeCount = badgeCount,
                                    tint = if (active) activeCompactTabContentColor else cs.onSurfaceVariant,
                                    iconSize = 18.dp,
                                    active = active,
                                )
                                Text(
                                    text = localizedTabLabel(dest, ShellTabLabelCasing.UPPERCASE),
                                    style = ruleRailTabLabelStyle,
                                    color = if (active) activeCompactTabContentColor else cs.onSurfaceVariant,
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
