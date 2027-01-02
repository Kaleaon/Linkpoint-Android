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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.unit.sp
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.ArtDecoRuleHeaderDivider
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedVerticalDivider
import app.linkpoint.viewer.ui.components.resolveThemedDividerStyle

private const val RULE_AND_RAIL_COMPRESSED_LINE_HEIGHT_FACTOR = 0.8125f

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
    val hasSubscreenHeader = state.subscreenHeader != null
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
            val activeSafetyPillCount = if (compactPolicy.mergeHeaderIntoRail) {
                rememberActiveCompactRailSafetyPillCount(state)
            } else {
                0
            }
            val safetyPillSpacing = LocalLinkpointDensity.current.microSpacing.coerceAtMost(
                SHELL_COMPACT_RAIL_HEADER_STACK_GAP,
            )
            val railBudget = resolveShellRailChromeBudget(
                baseGap = railBaseGap,
                mergeHeaderIntoRail = compactPolicy.mergeHeaderIntoRail,
                dividerThickness = chromeRuleWidth,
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
                        if (!compactWorldMode || hasSubscreenHeader) {
                            ShellHeaderRow(
                                state = state,
                                modifier = Modifier.padding(start = LocalLinkpointDensity.current.screenPadding, end = LocalLinkpointDensity.current.microSpacing, top = 0.dp),
                                titleText = stringResource(R.string.shell_root_linkpoint, state.title.uppercase()),
                                subtitleText = "",
                                showInlineSubtitle = false,
                                titleStyle = headerTitleStyle,
                                titleColor = headerTitleColor,
                                titleFontWeight = headerTitleFontWeight,
                                titleLetterSpacing = headerTitleLetterSpacing,
                                minHeight = 48.dp,
                                subscreenTitleTransform = { it.lowercase() },
                            )
                        }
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
                            showInlineSubtitle = !compactPhoneMode,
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
                        // Zune/WP7 horizontal panorama pivot strip (4 canonical compactPivotSections, 0dp accent rule)
                        val pivotItems = state.navLayout.pivotItems
                        val pivotStrip: @Composable () -> Unit = {
                            AdaptiveCompactNavBar(
                                items = pivotItems,
                                selectedItem = state.navLayout.pivotSelectionFor(state.selectedDestination),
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
                                    active = state.isPivotDestinationActive(dest),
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
                        val showUltraCompactWorldOverflow = compactWorldMode && !hasSubscreenHeader
                        val metroCompactBarAvailableWidthDp = if (showUltraCompactWorldOverflow) {
                            val baseWidthDp = LocalCompactNavBarAvailableWidth.current
                                ?: rememberCompactNavBarAvailableWidthDp(
                                    viewportWidthDp = state.viewportWidthDp?.takeIf { it > 0.dp }
                                        ?: rememberWindowWidthDp(),
                                )
                            (baseWidthDp - METRO_COMPACT_APPBAR_MORE_BUTTON_WIDTH).coerceAtLeast(0.dp)
                        } else {
                            null
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            AdaptiveCompactNavBar(
                                items = state.navLayout.compactItems,
                                selectedItem = state.navLayout.compactSelectionFor(state.selectedDestination),
                                modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(
                                    horizontal = (spacingUnit * 0.4f).coerceIn(LocalLinkpointDensity.current.microSpacing, LocalLinkpointDensity.current.compactSpacing),
                                    vertical = 2.dp,
                                ),
                                horizontalArrangement = Arrangement.spacedBy((listSpacing * 0.3f).coerceIn(2.dp, 4.dp)),
                                scrollHorizontalArrangement = Arrangement.spacedBy((listSpacing * 0.3f).coerceIn(2.dp, 4.dp)),
                                availableWidthDp = metroCompactBarAvailableWidthDp,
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
                            if (showUltraCompactWorldOverflow) {
                                MetroUltraCompactWorldOverflowActions(state = state)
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
                    ShellBottomBarContainer(
                        minHeight = compactAppBarMinHeight,
                        color = cs.surfaceContainerLow,
                        border = chromeBorder,
                        verticalArrangement = Arrangement.Center,
                        modifier = Modifier.testTag("shell_metro_appbar"),
                    ) {
                        MetroCompactAppBarRow(
                            state = state,
                            compactWorldMode = compactWorldMode,
                            balanceFoldedIntoHeaderOverflow = balanceFoldedIntoHeaderOverflow,
                            pivotItems = pivotItems,
                        )
                    }
                }
            },
            content = content,
        )
    }
}

/**
 * Derives the Art Deco micro navigation label style (`10.sp` Jost with tightened tracking `<= 0.1em`)
 * from [baseLabelStyle] (`MaterialTheme.typography.labelSmall`) without mutating global typography.
 *
 * Aligns both the compact `360dp` bottom bar and the `104dp` wide rail to the upstream `10px` micro
 * nav scale so all six compact tabs fit in equal-weight slots and long single-word wide-rail labels
 * (`TRANSACTIONS`, `TRANSAKTIONEN`, `TRANSACCIONES`, `ABBIGLIAMENTO`) remain intact on one line.
 */
internal fun resolveRuleAndRailNavLabelStyle(
    baseLabelStyle: TextStyle,
    isCompressed: Boolean = false,
    allowCompressedTwoLines: Boolean = false,
): TextStyle {
    val baseSizeSp = if (baseLabelStyle.fontSize.isSpecified) baseLabelStyle.fontSize.value else 11f
    val microSizeSp = (baseSizeSp * (10f / 11f)).coerceAtLeast(10f)
    val microLineHeight = if (isCompressed && allowCompressedTwoLines) {
        val baseLabelLineHeight = resolveUnscaledRailLabelLineHeightDp(baseLabelStyle.lineHeight)
        (baseLabelLineHeight.value * RULE_AND_RAIL_COMPRESSED_LINE_HEIGHT_FACTOR).sp
    } else {
        baseLabelStyle.lineHeight
    }
    val microLetterSpacing = if (isCompressed) 0.25.sp else 0.5.sp
    return baseLabelStyle.copy(
        fontSize = microSizeSp.sp,
        lineHeight = microLineHeight,
        letterSpacing = microLetterSpacing,
    )
}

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
    val chromeElevation = resolveShellChromeElevation(state.look.shadowPolicy, state.look.chromeShadowElevation)
    val compactPolicy = rememberShellCompactHeightPolicy(state)
    val effectiveFontScale = currentEffectiveFontScale()
    val collapseHeader = rememberShouldCollapseShellHeader(compactPolicy, state)
    val fallbackWindowWidth = rememberWindowWidthDp()
    val activeViewportWidth = state.viewportWidthDp?.takeIf { it > 0.dp } ?: fallbackWindowWidth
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
            val activeSafetyPillCount = if (compactPolicy.mergeHeaderIntoRail) {
                rememberActiveCompactRailSafetyPillCount(state)
            } else {
                0
            }
            val safetyPillSpacing = LocalLinkpointDensity.current.microSpacing.coerceAtMost(
                SHELL_COMPACT_RAIL_HEADER_STACK_GAP,
            )
            val railLabelLineHeight = currentRailLabelLineHeight()
            val ruleRailMinHeaderHeight = resolveRuleAndRailMinHeaderHeight(
                mergeHeaderIntoRail = compactPolicy.mergeHeaderIntoRail,
                fontScale = effectiveFontScale,
                labelLineHeight = railLabelLineHeight,
                activeSafetyPillCount = activeSafetyPillCount,
                safetyPillSpacing = safetyPillSpacing,
            )
            val ruleRailBaseHeaderHeight = maxOf(
                resolveRuleAndRailBaseHeaderHeight(
                    mergeHeaderIntoRail = compactPolicy.mergeHeaderIntoRail,
                    fontScale = effectiveFontScale,
                    labelLineHeight = railLabelLineHeight,
                    activeSafetyPillCount = activeSafetyPillCount,
                    safetyPillSpacing = safetyPillSpacing,
                ),
                ruleRailMinHeaderHeight,
            )
            ScrollableShellRail(
                baseWidth = resolvePackRailBaseWidthForViewport(
                    packGeometry = packGeometry,
                    viewportWidthDp = activeViewportWidth,
                    preferSlimWorldRail = state.selectedDestination == NavDestination.WORLD,
                ),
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
                primaryItemMinHeight = resolveVerticalRailItemMinHeight(
                    fontScale = effectiveFontScale,
                    labelLineHeight = railLabelLineHeight,
                    interSlotSpacing = 2.dp,
                ),
                minHeaderHeight = ruleRailMinHeaderHeight,
                labelLineHeight = railLabelLineHeight,
                horizontalAlignment = Alignment.CenterHorizontally,
                overflowFadeColor = cs.surfaceContainerLow,
            ) {
                val isCompressed = fitMetrics.compressionPass > 0
                val baseLabelLineHeight = resolveUnscaledRailLabelLineHeightDp(MaterialTheme.typography.labelSmall.lineHeight)
                val compressedTwoLineLabelHeight = (baseLabelLineHeight.value * RULE_AND_RAIL_COMPRESSED_LINE_HEIGHT_FACTOR).dp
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
                    val badgeClearanceHeight = if (badgeCount > 0) {
                        resolveShellTabBadgeClearance(
                            fontScale = effectiveFontScale,
                            iconSize = 18.dp,
                            badgeCount = badgeCount,
                        ).top
                    } else {
                        0.dp
                    }
                    val allowCompressedTwoLines = canWrapCompressedLabel(
                        iconHeight = 18.dp,
                        verticalPadding = 6.dp,
                        lineHeight = compressedTwoLineLabelHeight,
                        badgeClearanceHeight = badgeClearanceHeight,
                    )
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
                            val railTabStyle = resolveRuleAndRailNavLabelStyle(
                                baseLabelStyle = MaterialTheme.typography.labelSmall,
                                isCompressed = isCompressed,
                                allowCompressedTwoLines = allowCompressedTwoLines,
                            )
                            val allowMultiLine = railTabLabel.any { it.isWhitespace() } &&
                                (!isCompressed || allowCompressedTwoLines)
                            if (allowMultiLine) {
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
                            } else {
                                Text(
                                    text = railTabLabel,
                                    style = railTabStyle,
                                    color = railTabColor,
                                    maxLines = 1,
                                    softWrap = false,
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
                        val hasLeadingHeaderContent =
                            subscreenHeader != null || (state.parcelStatus != null && state.onOpenParcelStatus != null)
                        val headerTextAlign = if (hasLeadingHeaderContent) TextAlign.Start else TextAlign.Center
                        Column(Modifier.fillMaxWidth()) {
                            ShellHeaderRow(
                                state = state,
                                modifier =
                                Modifier
                                    .testTag("shell_rule_rail_header_row")
                                    .padding(
                                        start = if (subscreenHeader != null) {
                                            LocalLinkpointDensity.current.microSpacing
                                        } else {
                                            LocalLinkpointDensity.current.screenPadding
                                        },
                                        end = LocalLinkpointDensity.current.microSpacing,
                                        top = if (collapseHeader) 0.dp else LocalLinkpointDensity.current.compactSpacing,
                                        bottom = if (collapseHeader || showRuleSubtitle) 0.dp else LocalLinkpointDensity.current.compactSpacing,
                                    ),
                                titleText = state.title,
                                titleTransform = { it.uppercase() },
                                subtitleText = "",
                                showInlineSubtitle = false,
                                titleStyle = MaterialTheme.typography.titleSmall,
                                titleColor = headerTitleColor,
                                titleFontWeight = FontWeight.SemiBold,
                                titleLetterSpacing = titleLetterSpacing,
                                titleTextAlign = headerTextAlign,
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
                                    textAlign = headerTextAlign,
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
                    ArtDecoRuleHeaderDivider(
                        modifier = Modifier.testTag("shell_rule_rail_bottom_divider"),
                        metallic = LocalLinkpoint.current.metallic,
                        fallbackAccent = railAccentColor,
                        showSteppedTicks = true,
                        surfaceBackground = cs.surfaceContainerLow,
                    )
                    val activeCompactTabContentColor = ColorContrast.bestOnColor(
                        container = cs.primaryContainer,
                        preferred = cs.onPrimaryContainer,
                        alternate = cs.onSurface,
                        minRatio = state.look.textFloor,
                    )
                    val ruleRailTabLabelStyle = resolveRuleAndRailNavLabelStyle(MaterialTheme.typography.labelSmall)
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
                        contentPadding = resolveRuleAndRailCompactBarContentPadding(
                            spacingUnit = spacingUnit,
                            microSpacing = LocalLinkpointDensity.current.microSpacing,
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
                                    modifier = if (isScrollable) Modifier.width(IntrinsicSize.Max) else Modifier,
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
 * Resolves the compact rule-rail bottom navigation bar [PaddingValues], preserving a `4.dp`
 * top-padding floor on ultra-compact density modes so stepped Art Deco chrome borders do not
 * clip tab focus rings.
 */
internal fun resolveRuleAndRailCompactBarContentPadding(
    spacingUnit: Dp,
    microSpacing: Dp,
): PaddingValues {
    val barHorizontalPadding = (spacingUnit * 0.25f).coerceIn(0.dp, 4.dp)
    return PaddingValues(
        start = barHorizontalPadding,
        top = microSpacing.coerceAtLeast(4.dp),
        end = barHorizontalPadding,
    )
}
