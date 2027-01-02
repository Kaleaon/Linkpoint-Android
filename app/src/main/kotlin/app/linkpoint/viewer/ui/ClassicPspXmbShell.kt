package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.XmbSilkWaveBackdrop

/**
 * 16. PSP XMB (Cross Media Bar): serene animated silk wave ribbons drifting behind an
 * unboxed floating horizontal category crossbar with glowing active focus halo.
 */
@Composable
internal fun PspXmbShell(
    state: ShellChromeState,
    content: @Composable () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val layout = state.layout
    val glassEnabled = LocalGlassEffectsEnabled.current
    val chromeColors = resolvePspXmbChromeColors(
        look = state.look,
        colorScheme = cs,
        glassEnabled = glassEnabled,
    )
    val navShape = state.look.navIndicatorShape
    val spacingUnit = layout.spacingUnit
    val listSpacing = state.look.listSpacing
    val packGeometry = state.packGeometry
    val panelGap = packGeometry.panelGapDp.dp
    val dockBarHeight = packGeometry.dockBarHeightDp.dp
    val chromeBorder = state.look.panelBorder
    val chromeRuleWidth = if (state.look.highContrast) {
        resolveHighContrastShellRuleWidth(
            layoutBorderWidth = layout.borderWidth,
            controlBorderWidth = state.look.controlBorderWidth,
            fallback = 0.75.dp,
        )
    } else {
        resolveShellRuleWidth(layout.borderWidth, fallback = 0.75.dp)
    }
    val chromeElevation = resolveShellChromeElevation(state.look.shadowPolicy, state.look.cardElevation)
    val activeHaloShape = RoundedCornerShape(layout.cornerLarge)
    val compactPolicy = rememberShellCompactHeightPolicy(state)
    val collapseHeader = rememberShouldCollapseShellHeader(compactPolicy, state)
    val isTabletopPosture = LocalWindowPosture.current.isTabletop ||
        LocalWindowPosture.current.kind == DevicePostureKind.TABLETOP
    val renderedNavChromeMode = state.renderedNavChromeMode ?: resolveRenderedNavChromeMode(
        effectiveNavChrome = NavChrome.PSP_XMB,
        useStartRail = compactPolicy.useStartRail,
        isUltraCompact = state.isUltraCompact,
        suppressPspPivotStrip = compactPolicy.collapseHeaderToSingleLine || isTabletopPosture,
    )
    val railBaseGap = panelGap.coerceIn(6.dp, 12.dp)
    val activeSafetyPillCount = if (compactPolicy.mergeHeaderIntoRail) {
        rememberActiveCompactRailSafetyPillCount(state)
    } else {
        0
    }
    val safetyPillSpacing = LocalLinkpointDensity.current.microSpacing.coerceAtMost(
        SHELL_COMPACT_RAIL_HEADER_STACK_GAP,
    )
    val railBudget = resolveCompactDockRailChromeBudget(
        baseGap = railBaseGap,
        mergeHeaderIntoRail = compactPolicy.mergeHeaderIntoRail,
        dividerThickness = chromeRuleWidth,
        activeSafetyPillCount = activeSafetyPillCount,
        safetyPillSpacing = safetyPillSpacing,
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(cs.background)
            .testTag("shell_psp_xmb_root"),
    ) {
        // Serene PSP XMB undulating silk wave ribbon atmosphere (paused behind the 3D world viewport)
        XmbSilkWaveBackdrop(animate = glassEnabled && state.selectedDestination != NavDestination.WORLD)

        Row(modifier = Modifier.fillMaxSize()) {
            if (renderedNavChromeMode == RenderedNavChromeMode.START_RAIL) {
                val effectiveFontScale = currentEffectiveFontScale()
                val railLabelLineHeight = currentRailLabelLineHeight()
                DecoratedScrollableShellRail(
                    color = cs.surfaceContainerLow,
                    contentColor = chromeColors.primaryForeground,
                    baseWidth = resolvePackRailBaseWidth(packGeometry),
                    border = chromeBorder,
                    tonalElevation = chromeElevation,
                    shadowElevation = chromeElevation,
                    applySurfaceTreatment = true,
                    glassAlpha = 0.82f,
                    modifier = Modifier.testTag("shell_psp_xmb_rail"),
                    contentPadding = PaddingValues(
                        vertical = LocalLinkpointDensity.current.screenPadding,
                        horizontal = LocalLinkpointDensity.current.compactSpacing,
                    ),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    baseGap = railBaseGap,
                    itemCount = state.navLayout.wideItems.size,
                    baseItemHeight = 71.dp,
                    baseHeaderHeight = railBudget.baseHeaderHeight,
                    primaryItemMinHeight = resolveVerticalRailItemMinHeight(
                        fontScale = effectiveFontScale,
                        labelLineHeight = railLabelLineHeight,
                        minIconSlotHeight = 24.dp,
                    ),
                    minHeaderHeight = railBudget.minHeaderHeight,
                    extraFixedHeight = railBudget.extraFixedHeight,
                    labelLineHeight = railLabelLineHeight,
                ) {
                    val isCompressed = fitMetrics.compressionPass > 0
                    if (compactPolicy.mergeHeaderIntoRail) {
                        ShellCompactRailHeaderSection(state = state)
                        ThemedHorizontalDivider(
                            thickness = chromeRuleWidth,
                            color = if (state.look.highContrast) {
                                state.look.headerDividerColor
                            } else {
                                chromeColors.primaryForeground.copy(alpha = 0.16f)
                            },
                        )
                    }
                    state.navLayout.wideItems.forEach { dest ->
                        val active = state.isWideDestinationActive(dest)
                        val tabLabel = localizedTabLabel(dest, useRailLabel = true)
                        val itemModifier = Modifier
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
                            .shellChatDropTarget(state, dest, navShape)
                            .padding(vertical = if (isCompressed) 2.dp else LocalLinkpointDensity.current.microSpacing, horizontal = if (isCompressed) 2.dp else 0.dp)
                            .testTag("nav_tab_${dest.testTagKey}")
                        ShellVerticalRailItemColumn(
                            isCompressed = isCompressed,
                            modifier = itemModifier,
                            icon = {
                                val minBoxSize = if (isCompressed) 20.dp else 24.dp
                                Box(
                                    modifier = Modifier.defaultMinSize(minWidth = minBoxSize, minHeight = minBoxSize),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (active) {
                                        Box(
                                            modifier = Modifier
                                                .size(if (isCompressed) 24.dp else 32.dp)
                                                .clip(activeHaloShape)
                                                .background(chromeColors.activeHaloColor),
                                        )
                                    }
                                    ShellBadgedTabIcon(
                                        destination = dest,
                                        badgeCount = state.badgeCount(dest),
                                        tint = if (active) chromeColors.activeIconForeground else chromeColors.secondaryForeground,
                                        modifier = Modifier.testTag("nav_tab_icon_${dest.testTagKey}"),
                                        iconSize = if (isCompressed) {
                                            if (active) 18.dp else 16.dp
                                        } else {
                                            if (active) 24.dp else 19.dp
                                        },
                                        active = active,
                                    )
                                }
                            },
                            label = {
                                Text(
                                    text = tabLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = if (active) FontWeight.Medium else FontWeight.Normal,
                                    color = if (active) chromeColors.primaryForeground else chromeColors.secondaryForeground,
                                    textAlign = TextAlign.Center,
                                    softWrap = true,
                                    maxLines = if (isCompressed) 1 else 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.testTag("nav_tab_label_${dest.testTagKey}"),
                                )
                            },
                        )
                    }
                }
            }

            ShellScaffoldFrame(
                state = state,
                modifier = Modifier.weight(1f),
                containerColor = Color.Transparent,
                topBar = {
                    val xmbHeaderHorizontalPadding = (spacingUnit * 1.5f).coerceIn(10.dp, 16.dp)
                    ShellTopBarFrame(
                        host = state.host,
                        applySurfaceTreatment = true,
                        containerColor = cs.surfaceContainerLow,
                        contentColor = chromeColors.primaryForeground,
                        border = chromeBorder,
                        tonalElevation = chromeElevation,
                        shadowElevation = chromeElevation,
                        glassAlpha = 0.82f,
                        modifier = Modifier.padding(
                            horizontal = xmbHeaderHorizontalPadding,
                            vertical = if (collapseHeader) 0.dp else LocalLinkpointDensity.current.compactSpacing,
                        ),
                    ) {
                        ShellHeaderWithBottomRule(
                            overlayRule = collapseHeader,
                            rule = {
                                if (renderedNavChromeMode == RenderedNavChromeMode.DUAL_PIVOT_AND_COMPACT) {
                                    val bookLeadingPaneWidthDp = rememberBookLeadingPaneWidthDp(
                                        viewportWidthDp = state.viewportWidthDp ?: rememberWindowWidthDp(),
                                    )
                                    val xmbPivotAvailableWidthDp = rememberFloatingDockAvailableWidthDp(
                                        outerHorizontalMarginDp = xmbHeaderHorizontalPadding,
                                        bookDockWidthDp = bookLeadingPaneWidthDp,
                                        viewportWidthDp = state.viewportWidthDp,
                                    )
                                    val xmbPivotMaxWidthDp = bookLeadingPaneWidthDp?.let { xmbPivotAvailableWidthDp }
                                    val xmbPivotStripContent: @Composable () -> Unit = {
                                        Column(
                                            modifier = Modifier
                                                .then(
                                                    if (xmbPivotMaxWidthDp != null) {
                                                        Modifier.widthIn(max = xmbPivotMaxWidthDp)
                                                    } else {
                                                        Modifier
                                                    },
                                                )
                                                .fillMaxWidth()
                                                .testTag("shell_psp_xmb_pivot_strip"),
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                        ) {
                                            val xmbBadgeGap = LocalLinkpointLook.current.densityTokens.microSpacing
                                            val xmbPerTabBadgeWidthDp = state.navLayout.pivotItems.associateWith { dest ->
                                                rememberInlineTabBadgeReservedWidthDp(
                                                    badgeCount = state.badgeCount(dest),
                                                    gap = xmbBadgeGap,
                                                )
                                            }
                                            AdaptiveCompactNavBar(
                                                items = state.navLayout.pivotItems,
                                                selectedItem = state.navLayout.pivotSelectionFor(state.selectedDestination),
                                                availableWidthDp = xmbPivotAvailableWidthDp,
                                                overflowFadeColor = cs.surfaceContainerLow,
                                                contentPadding = PaddingValues(
                                                    horizontal = (spacingUnit * 0.25f).coerceIn(2.dp, LocalLinkpointDensity.current.compactSpacing),
                                                    vertical = 0.dp,
                                                ),
                                                horizontalArrangement = Arrangement.SpaceEvenly,
                                                scrollHorizontalArrangement = Arrangement.spacedBy((listSpacing * 0.8f).coerceIn(6.dp, 12.dp)),
                                                verticalAlignment = Alignment.CenterVertically,
                                                overflowLabelStyle = MaterialTheme.typography.titleSmall.copy(
                                                    fontWeight = FontWeight.SemiBold,
                                                    letterSpacing = layout.headerLetterSpacing.sp,
                                                ),
                                                overflowTabHorizontalPadding = LocalLinkpointDensity.current.microSpacing,
                                                overflowPerTabInlineReservedWidthDp = { dest -> xmbPerTabBadgeWidthDp[dest] ?: 0.dp },
                                            ) { dest, itemModifier, isScrollable ->
                                                val active = state.isPivotDestinationActive(dest)
                                                val badgeCount = state.badgeCount(dest)
                                                Column(
                                                    modifier = itemModifier
                                                        .minimumInteractiveComponentSize()
                                                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                                        .clip(navShape)
                                                        .shellTabSelectable(
                                                            selected = active,
                                                            shape = navShape,
                                                            onClick = { state.onSelectDestination(dest) },
                                                        )
                                                        .padding(horizontal = if (isScrollable) LocalLinkpointDensity.current.listSpacing else LocalLinkpointDensity.current.microSpacing, vertical = LocalLinkpointDensity.current.microSpacing)
                                                        .testTag("xmb_pivot_tab_${dest.testTagKey}"),
                                                    horizontalAlignment = Alignment.CenterHorizontally,
                                                    verticalArrangement = Arrangement.Center,
                                                ) {
                                                    Row(
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing, Alignment.CenterHorizontally),
                                                    ) {
                                                        Text(
                                                            text = localizedTabLabel(dest),
                                                            style = MaterialTheme.typography.titleSmall,
                                                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Light,
                                                            letterSpacing = layout.headerLetterSpacing.sp,
                                                            color = if (active) chromeColors.primaryForeground else chromeColors.secondaryForeground,
                                                            maxLines = 1,
                                                            softWrap = !isScrollable,
                                                            overflow = if (isScrollable) TextOverflow.Clip else TextOverflow.Ellipsis,
                                                            modifier = if (isScrollable) Modifier else Modifier.weight(1f, fill = false),
                                                        )
                                                        if (badgeCount > 0) {
                                                            ShellTabBadge(
                                                                count = badgeCount,
                                                                destination = dest,
                                                                active = active,
                                                                testTag = "xmb_pivot_badge_${dest.testTagKey}",
                                                            )
                                                        }
                                                    }
                                                    Spacer(Modifier.height(2.dp))
                                                    Box(
                                                        modifier = Modifier
                                                            .width(if (active) 24.dp else 0.dp)
                                                            .height(2.dp)
                                                            .clip(LocalLinkpointLook.current.badgeShape)
                                                            .background(if (active) chromeColors.accentForeground else Color.Transparent)
                                                            .then(if (active) Modifier.testTag("xmb_pivot_active_bar_${dest.testTagKey}") else Modifier),
                                                    )
                                                }
                                            }
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(top = 2.dp, bottom = LocalLinkpointDensity.current.microSpacing)
                                                    .testTag("shell_psp_xmb_dot_axis"),
                                                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing, Alignment.CenterHorizontally),
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                state.navLayout.pivotItems.forEach { dest ->
                                                    val active = state.isPivotDestinationActive(dest)
                                                    Box(
                                                        modifier = Modifier
                                                            .size(if (active) 7.dp else 5.dp)
                                                            .clip(LocalLinkpointLook.current.statusDotShape)
                                                            .background(if (active) chromeColors.accentForeground else chromeColors.secondaryForeground)
                                                            .testTag("xmb_pivot_dot_${dest.testTagKey}"),
                                                    )
                                                }
                                            }
                                        }
                                    }
                                    if (bookLeadingPaneWidthDp != null) {
                                        Box(
                                            modifier = Modifier.fillMaxWidth(),
                                            contentAlignment = Alignment.CenterStart,
                                        ) {
                                            xmbPivotStripContent()
                                        }
                                    } else {
                                        xmbPivotStripContent()
                                    }
                                }
                                if (!collapseHeader) {
                                    Spacer(Modifier.height((spacingUnit * 0.5f).coerceIn(2.dp, LocalLinkpointDensity.current.compactSpacing)))
                                }
                                ThemedHorizontalDivider(
                                    thickness = chromeRuleWidth,
                                    color = if (state.look.highContrast) {
                                        state.look.headerDividerColor
                                    } else {
                                        chromeColors.primaryForeground.copy(alpha = 0.16f)
                                    },
                                )
                            },
                        ) {
                            ShellHeaderRow(
                                state = state,
                                titleStyle = MaterialTheme.typography.titleMedium,
                                titleFontWeight = FontWeight.Light,
                                titleColor = chromeColors.primaryForeground,
                                subtitleColor = chromeColors.accentForeground,
                                collapseToSingleLine = collapseHeader,
                            )
                        }
                    }
                },
                bottomBar = if (renderedNavChromeMode == RenderedNavChromeMode.START_RAIL) {
                    null
                } else {
                    {
                        ShellBottomBarContainer(
                            minHeight = dockBarHeight,
                            color = cs.surfaceContainerLow,
                            border = chromeBorder,
                            tonalElevation = chromeElevation,
                            shadowElevation = chromeElevation,
                            applySurfaceTreatment = true,
                            modifier = Modifier.testTag("shell_psp_xmb_crossbar"),
                        ) {
                            ThemedHorizontalDivider(
                                thickness = chromeRuleWidth,
                                color = if (state.look.highContrast) {
                                    state.look.headerDividerColor
                                } else {
                                    chromeColors.accentForeground.copy(alpha = 0.30f)
                                },
                            )
                            AdaptiveCompactNavBar(
                                items = state.navLayout.compactItems,
                                selectedItem = state.navLayout.compactSelectionFor(state.selectedDestination),
                                overflowFadeColor = cs.surfaceContainerLow,
                                contentPadding = LocalLinkpointDensity.current.compactContentPadding,
                                horizontalArrangement = Arrangement.SpaceEvenly,
                                scrollHorizontalArrangement = Arrangement.spacedBy((listSpacing * 0.6f).coerceIn(4.dp, 8.dp)),
                                verticalAlignment = Alignment.CenterVertically,
                                overflowLabelStyle = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                            ) { dest, itemModifier, isScrollable ->
                                val active = state.navLayout.compactSelectionFor(state.selectedDestination) == dest
                                Column(
                                    modifier = itemModifier
                                        .minimumInteractiveComponentSize()
                                        .defaultMinSize(minWidth = 48.dp, minHeight = 52.dp)
                                        .clip(navShape)
                                        .shellTabSelectable(
                                            selected = active,
                                            shape = navShape,
                                            onClick = { state.onSelectDestination(dest) },
                                        )
                                        .padding(vertical = 3.dp, horizontal = if (isScrollable) LocalLinkpointDensity.current.listSpacing else 2.dp)
                                        .testTag("nav_tab_${dest.testTagKey}"),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.Center,
                                ) {
                                    Box(
                                        modifier = Modifier.defaultMinSize(minWidth = 24.dp, minHeight = 24.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        if (active) {
                                            Box(
                                                modifier = Modifier
                                                    .size(32.dp)
                                                    .clip(activeHaloShape)
                                                    .background(chromeColors.activeHaloColor),
                                            )
                                        }
                                        ShellBadgedTabIcon(
                                            destination = dest,
                                            badgeCount = state.badgeCount(dest),
                                            tint = if (active) chromeColors.activeIconForeground else chromeColors.secondaryForeground,
                                            iconSize = if (active) 22.dp else 18.dp,
                                            active = active,
                                        )
                                    }
                                    Text(
                                        text = localizedTabLabel(dest),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Light,
                                        color = if (active) chromeColors.primaryForeground else chromeColors.secondaryForeground,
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
}
