package app.linkpoint.viewer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.layout.LpPackGeometry
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LcarsChromeTokens
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.LcarsCodeBadge
import app.linkpoint.viewer.ui.components.LcarsDecorativeText
import app.linkpoint.viewer.ui.components.LcarsElbowHeader
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.fitLcarsElbowLabelStyle
import app.linkpoint.viewer.ui.components.rememberLcarsWorldBadgeReservedWidth
import app.linkpoint.viewer.ui.components.rememberUiAudioPerformer
import app.linkpoint.viewer.ui.components.themedBorder
import java.util.Locale
import kotlin.math.ceil

internal class LcarsSplitFrameContext(
    val state: ShellChromeState,
    val cs: ColorScheme,
    val look: ResolvedLook,
    val lcars: LcarsChromeTokens,
    val packGeometry: LpPackGeometry,
    val panelGap: Dp,
    val dockBarHeight: Dp,
    val chromeBorder: BorderStroke?,
    val chromeRuleWidth: Dp,
    val chromeElevation: Dp,
    val isWorldMode: Boolean,
    val spineWidth: Dp,
    val navShape: Shape,
    val spacingUnit: Dp,
    val listSpacing: Dp,
    val lcarsColors: LcarsChromeColors,
    val compactPolicy: ShellCompactHeightPolicy,
    val useWideLcarsFrame: Boolean,
    val showCompactBottomBar: Boolean,
    val mergeHeaderIntoRail: Boolean,
    val omitTopBar: Boolean,
    val frameHorizontalPadding: Dp,
    val lcarsViewportWidth: Dp,
    val bookLeadingPaneWidthDp: Dp?,
    val lcarsStartInsetDp: Dp,
    val worldChromePolicy: LcarsWorldChromePolicy,
)

@Composable
internal fun LcarsCompactBottomNavBar(ctx: LcarsSplitFrameContext) {
    with(ctx) {
        if (showCompactBottomBar) {
            val lcarsBottomSurface: @Composable () -> Unit = {
                ThemedSurface(
                    role = ThemedSurfaceRole.PANEL,
                    shape = RectangleShape,
                    containerColor = cs.surface,
                    border = if (chromeRuleWidth > 0.dp) chromeBorder else null,
                    useDefaultBorder = false,
                    allowBorderlessInBrutalist = false,
                    tonalElevation = chromeElevation,
                    shadowElevation = chromeElevation,
                    modifier =
                    Modifier
                        .then(
                            if (bookLeadingPaneWidthDp != null) {
                                Modifier.widthIn(max = bookLeadingPaneWidthDp)
                            } else {
                                Modifier
                            },
                        )
                        .fillMaxWidth()
                        .then(
                            if (bookLeadingPaneWidthDp != null) {
                                Modifier.safeBookLeadingBottomBarPadding()
                            } else {
                                Modifier.safeBottomBarPadding()
                            },
                        )
                        .heightIn(min = dockBarHeight)
                        .testTag("shell_lcars_bar"),
                ) {
                    val density = LocalLinkpointDensity.current
                    val barHorizontalPadding = (spacingUnit * 0.5f).coerceIn(density.compactSpacing, density.screenPadding)
                    val barVerticalPadding = if (isWorldMode) {
                        lcars.worldBottomBarVerticalPadding
                    } else {
                        (spacingUnit * 0.45f).coerceIn(density.compactSpacing, density.listSpacing)
                    }
                    val interTabSpacing = (listSpacing * 0.5f).coerceIn(density.microSpacing, density.listSpacing)
                    val tabVerticalPadding = density.microSpacing
                    val lcarsTabStartPadding = density.microSpacing
                    val navEndCornerRadius = maxOf(
                        state.layout.navIndicatorRadius.topEnd,
                        state.layout.navIndicatorRadius.bottomEnd,
                    )
                    val effectiveFontScale = currentEffectiveFontScale()
                    val labelSmallLineHeightSp = MaterialTheme.typography.labelSmall.lineHeight
                        .takeIf { it.isSp }
                        ?.value
                        ?: LCARS_WORLD_BOTTOM_BAR_DEFAULT_LINE_HEIGHT_SP
                    val estimatedTabHeight = maxOf(
                        SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT,
                        lcars.compactNavTabIconSize +
                            lcars.activeTabIndicatorHeight +
                            ceil(labelSmallLineHeightSp * effectiveFontScale).dp +
                            (tabVerticalPadding * 2),
                    )
                    val lcarsTabEndChordInset = LookResolver.resolveRoundedCapHorizontalInset(
                        cornerRadius = navEndCornerRadius,
                        containerHeight = estimatedTabHeight,
                        verticalPadding = tabVerticalPadding,
                    )
                    val lcarsTabNonScrollEndPadding = maxOf(lcarsTabStartPadding, lcarsTabEndChordInset)
                    val lcarsTabOverflowHorizontalPadding = (lcarsTabStartPadding + lcarsTabNonScrollEndPadding) / 2f
                    val lcarsTabLabelStyle = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold)
                    val horizontalInsetWidthDp = rememberSafeAreaChromeHorizontalInsetWidthDp(
                        bookLeadingPaneOnly = bookLeadingPaneWidthDp != null,
                    )
                    val insetAdjustedWidthDp =
                        ((bookLeadingPaneWidthDp ?: lcarsViewportWidth) - horizontalInsetWidthDp).coerceAtLeast(0.dp)
                    val effectiveNavBarWidth = resolveLcarsEffectiveNavBarWidth(
                        viewportWidth = insetAdjustedWidthDp,
                        collapseTopBarIntoBottomBar = worldChromePolicy.collapseTopBarIntoBottomBar,
                        barHorizontalPadding = barHorizontalPadding,
                        overflowTriggerWidth = density.minTouchTarget,
                    )
                    val barContent: @Composable (Modifier) -> Unit = { navBarModifier ->
                        AdaptiveCompactNavBar(
                            items = state.navLayout.compactItems,
                            selectedItem = state.navLayout.compactSelectionFor(state.selectedDestination),
                            modifier = navBarModifier,
                            contentPadding = PaddingValues(
                                horizontal = barHorizontalPadding,
                                vertical = barVerticalPadding,
                            ),
                            horizontalArrangement = Arrangement.spacedBy(interTabSpacing),
                            scrollHorizontalArrangement = Arrangement.spacedBy(interTabSpacing),
                            verticalAlignment = Alignment.CenterVertically,
                            availableWidthDp = effectiveNavBarWidth,
                            overflowLabelStyle = lcarsTabLabelStyle,
                            overflowLabelCasing = ShellTabLabelCasing.UPPERCASE,
                            overflowTabHorizontalPadding = lcarsTabOverflowHorizontalPadding,
                        ) { dest, itemModifier, isScrollable ->
                            val active = state.navLayout.compactSelectionFor(state.selectedDestination) == dest
                            val badgeCount = state.badgeCount(dest)
                            val blockIndex = state.navLayout.compactItems.indexOf(dest).coerceAtLeast(0)
                            val blockColors = lcarsColors.primaryBlockFor(blockIndex, active)
                            val badgeColors = ShellTabBadgeColors(
                                container = blockColors.badgeBackground,
                                content = blockColors.badgeForeground,
                            )
                            val pillBg = blockColors.background
                            val preferredPillFg = blockColors.foreground
                            val pillFg =
                                ColorContrast.bestOnColor(
                                    container = pillBg,
                                    preferred = preferredPillFg,
                                    alternate = cs.scrim,
                                    minRatio = look.textFloor,
                                )
                            val tabStartPadding = if (isScrollable) {
                                LocalLinkpointDensity.current.screenPadding
                            } else {
                                lcarsTabStartPadding
                            }
                            val tabEndPadding = maxOf(tabStartPadding, lcarsTabEndChordInset)
                            Column(
                                modifier =
                                itemModifier
                                    .minimumInteractiveComponentSize()
                                    .defaultMinSize(minWidth = density.minTouchTarget, minHeight = density.minTouchTarget)
                                    .clip(navShape)
                                    .background(pillBg)
                                    .lcarsActivePrimaryBorderModifier(
                                        look = look,
                                        blockColors = blockColors,
                                        active = active,
                                        shape = navShape,
                                    )
                                    .shellTabSelectable(
                                        selected = active,
                                        shape = navShape,
                                        onClick = { state.onSelectDestination(dest) },
                                    )
                                    .padding(
                                        start = tabStartPadding,
                                        end = tabEndPadding,
                                        top = tabVerticalPadding,
                                        bottom = tabVerticalPadding,
                                    )
                                    .testTag("nav_tab_${dest.testTagKey}"),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center,
                            ) {
                                if (active) {
                                    Box(
                                        modifier = Modifier
                                            .width(lcars.compactNavActiveIndicatorWidth)
                                            .heightIn(
                                                min = lcars.activeTabIndicatorHeight,
                                                max = lcars.activeTabIndicatorHeight,
                                            )
                                            .clip(look.badgeShape)
                                            .background(pillFg)
                                            .testTag("lcars_nav_${dest.testTagKey}_active_indicator"),
                                    )
                                }
                                ShellBadgedTabIcon(
                                    destination = dest,
                                    badgeCount = badgeCount,
                                    tint = pillFg,
                                    iconSize = lcars.compactNavTabIconSize,
                                    active = active,
                                    badgeColors = badgeColors,
                                )
                                Text(
                                    text = localizedTabLabel(dest, ShellTabLabelCasing.UPPERCASE),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                    color = pillFg,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = if (isScrollable) TextOverflow.Clip else TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                    if (worldChromePolicy.collapseTopBarIntoBottomBar) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            barContent(Modifier.weight(1f))
                            ShellCompactHeaderOverflowMenu(
                                state = state,
                                modifier = Modifier.padding(end = barHorizontalPadding),
                                triggerTestTag = "shell_lcars_bar_header_actions_button",
                                menuTestTag = "shell_lcars_bar_header_actions_menu",
                                iconTint = cs.onSurface,
                                triggerMinSize = density.minTouchTarget,
                            )
                        }
                    } else {
                        barContent(Modifier)
                    }
                }
            }
            if (bookLeadingPaneWidthDp != null) {
                Box(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.BottomStart,
                ) {
                    lcarsBottomSurface()
                }
            } else {
                lcarsBottomSurface()
            }
        }
    }
}

@Composable
internal fun LcarsTopHeaderBand(ctx: LcarsSplitFrameContext) {
    with(ctx) {
        if (!omitTopBar) {
            val collapseHeaderToSingleLine = rememberShouldCollapseShellHeader(compactPolicy, state)
            val bookTopHeaderMaxWidthDp = if (bookLeadingPaneWidthDp != null) {
                (bookLeadingPaneWidthDp - lcarsStartInsetDp).coerceAtLeast(0.dp)
            } else {
                null
            }
            val lcarsTopBarFrame: @Composable () -> Unit = {
                ShellTopBarFrame(
                    host = state.host,
                    modifier = Modifier
                        .then(
                            if (bookTopHeaderMaxWidthDp != null) {
                                Modifier.widthIn(max = bookTopHeaderMaxWidthDp)
                            } else {
                                Modifier
                            },
                        )
                        .testTag("shell_lcars_top_bar_frame"),
                    applyStatusBarsPadding = false,
                    clampToBookLeadingPane = false,
                    availableWidthDpOverride = bookTopHeaderMaxWidthDp,
                ) {
                    if (compactPolicy.collapseHeaderToSingleLine) {
                        ShellHeaderRow(
                            state = state,
                            modifier = Modifier.padding(horizontal = frameHorizontalPadding),
                            titleText = state.title.uppercase(),
                            subtitleText = "",
                            titleStyle = MaterialTheme.typography.titleSmall,
                            titleColor = cs.primary,
                            titleFontWeight = FontWeight.Bold,
                            titleLetterSpacing = lcars.headerTitleLetterSpacing,
                            subtitleColor = cs.secondary,
                            collapseToSingleLine = collapseHeaderToSingleLine,
                            trailingActions = {
                                HeaderActionIcons(
                                    state = state,
                                )
                            },
                        )
                    } else if (useWideLcarsFrame) {
                        // Top LCARS authentic swept concave-inner-radius elbow bar
                        val wideElbowInnerRadius = if (isWorldMode) lcars.worldElbowInnerRadius else lcars.elbowInnerRadius
                        LcarsElbowHeader(
                            spineWidth = spineWidth,
                            barHeight = if (isWorldMode) lcars.worldSweepBarHeight else lcars.sweepBarHeight,
                            outerRadius = if (isWorldMode) lcars.worldElbowOuterRadius else lcars.elbowOuterRadius,
                            innerRadius = wideElbowInnerRadius,
                            gap = panelGap,
                            elbowOverhang = if (isWorldMode) 0.dp else lcars.elbowOverhang,
                            minHeight = if (isWorldMode) packGeometry.toolbarHeightDp.dp else lcars.wideHeaderMinHeight,
                            elbowLabel = stringResource(R.string.shell_root_lcars_47),
                            accentBlockWidth = lcars.sweepAccentBlockWidth,
                            endCapWidth = lcars.sweepEndCapWidth,
                            endCapShape = look.navIndicatorShape,
                            showSweepBar = !isWorldMode,
                            lockSpineWidth = true,
                            elbowLabelTestTag = "shell_lcars_elbow_label",
                            modifier = Modifier
                                .padding(
                                    horizontal = frameHorizontalPadding,
                                    vertical = if (isWorldMode) 0.dp else lcars.headerVerticalPadding,
                                )
                                .testTag("shell_lcars_elbow_header"),
                        ) { reservedLeadingWidth ->
                            ShellHeaderRow(
                                state = state,
                                modifier = Modifier.padding(start = LocalLinkpointDensity.current.microSpacing),
                                titleText = state.title.uppercase(),
                                subtitleText = if (isWorldMode) "" else state.subtitle.uppercase(),
                                titleStyle = MaterialTheme.typography.titleSmall,
                                titleColor = cs.primary,
                                titleFontWeight = FontWeight.Bold,
                                titleLetterSpacing = lcars.headerTitleLetterSpacing,
                                subtitleColor = cs.secondary,
                                collapseToSingleLine = collapseHeaderToSingleLine,
                                trailingActions = {
                                    HeaderActionIcons(
                                        state = state,
                                        reservedLeadingWidthDp = reservedLeadingWidth,
                                    )
                                },
                            )
                        }
                    } else {
                        val showLeadingElbow = !isWorldMode && !state.isUltraCompactWidth
                        val showLeadingWorldBadge = isWorldMode && !state.isUltraCompactWidth
                        val lcarsBadgeLabel = stringResource(R.string.shell_root_lcars_47)
                        val worldBadgeReservedWidth = if (showLeadingWorldBadge) {
                            rememberLcarsWorldBadgeReservedWidth(
                                label = lcarsBadgeLabel,
                                panelGap = panelGap,
                                effectiveFontScale = currentLinkpointWindowClass().effectiveFontScale,
                                tokens = lcars,
                            )
                        } else {
                            0.dp
                        }
                        val compactHeaderContent: @Composable (Dp) -> Unit = { reservedLeadingWidth ->
                            ShellHeaderRow(
                                state = state,
                                modifier = Modifier.padding(horizontal = if (isWorldMode) 0.dp else LocalLinkpointDensity.current.microSpacing),
                                titleText = state.title.uppercase(),
                                subtitleText = if (isWorldMode) "" else state.subtitle.uppercase(),
                                titleStyle = MaterialTheme.typography.titleSmall,
                                titleColor = cs.primary,
                                titleFontWeight = FontWeight.Bold,
                                titleLetterSpacing = lcars.headerTitleLetterSpacing,
                                subtitleColor = cs.secondary,
                                collapseToSingleLine = collapseHeaderToSingleLine,
                                leadingContent =
                                if (showLeadingWorldBadge) {
                                    {
                                        LcarsCodeBadge(
                                            label = lcarsBadgeLabel,
                                            containerColor = cs.primary,
                                            contentColor = cs.onPrimary,
                                            tokens = lcars,
                                        )
                                        Spacer(Modifier.width(panelGap))
                                    }
                                } else {
                                    null
                                },
                                trailingActions = {
                                    HeaderActionIcons(
                                        state = state,
                                        reservedLeadingWidthDp = reservedLeadingWidth,
                                    )
                                },
                            )
                        }
                        if (isWorldMode) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = frameHorizontalPadding, vertical = 0.dp)
                                    .testTag("shell_lcars_world_header"),
                            ) {
                                compactHeaderContent(worldBadgeReservedWidth)
                            }
                        } else {
                            // Compact LCARS concave elbow header + sweep bar (no side rail on phones)
                            LcarsElbowHeader(
                                spineWidth = lcars.compactSpineWidth,
                                barHeight = lcars.compactSweepBarHeight,
                                outerRadius = lcars.compactElbowOuterRadius,
                                innerRadius = lcars.compactElbowInnerRadius,
                                gap = panelGap,
                                elbowOverhang = lcars.compactElbowInnerRadius,
                                minHeight = lcars.compactHeaderMinHeight,
                                elbowLabel = stringResource(R.string.shell_root_lcars_47),
                                accentBlockWidth = lcars.sweepAccentBlockWidth,
                                endCapWidth = lcars.sweepEndCapWidth,
                                endCapShape = look.navIndicatorShape,
                                showLeadingElbow = showLeadingElbow,
                                elbowLabelTestTag = "shell_lcars_elbow_label",
                                modifier = Modifier
                                    .padding(
                                        horizontal = frameHorizontalPadding,
                                        vertical = lcars.headerVerticalPadding,
                                    )
                                    .testTag("shell_lcars_elbow_header"),
                                headerContent = compactHeaderContent,
                            )
                        }
                    }
                }
            }
            if (bookTopHeaderMaxWidthDp != null) {
                Box(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.TopStart,
                ) {
                    lcarsTopBarFrame()
                }
            } else {
                lcarsTopBarFrame()
            }
        }
    }
}

@Composable
internal fun LcarsStartRailSpine(
    ctx: LcarsSplitFrameContext,
    resolvedRailSubViews: ResolvedSubViewState?,
) {
    with(ctx) {
        if (compactPolicy.useStartRail) {
            val activeSubEntries = resolvedRailSubViews?.entries.orEmpty()
            val hasInlineSubViews = activeSubEntries.isNotEmpty()
            val activePrimaryCount = state.navLayout.wideItems.count { state.isWideDestinationActive(it) }
            val fontScale = currentEffectiveFontScale()
            val labelSmallLineHeightSp = MaterialTheme.typography.labelSmall.lineHeight
                .takeIf { it.isSp }
                ?.value
                ?: LCARS_RAIL_TWO_ROW_BASE_LINE_HEIGHT_SP
            val density = LocalLinkpointDensity.current
            val railBadgeVerticalPadding = (lcars.worldBadgeVerticalPadding * 0.5f)
                .coerceAtMost(lcars.railMergedBadgeVerticalPadding)
            val activeSafetyPillCount = if (mergeHeaderIntoRail) {
                rememberActiveCompactRailSafetyPillCount(state)
            } else {
                0
            }
            val safetyPillSpacing = density.microSpacing.coerceAtMost(
                SHELL_COMPACT_RAIL_HEADER_STACK_GAP,
            )
            val lcarsBaseHeaderHeight = resolveLcarsRailBaseHeaderHeight(
                mergeHeaderIntoRail = mergeHeaderIntoRail,
                effectiveFontScale = fontScale,
                labelSmallLineHeightSp = labelSmallLineHeightSp,
                badgeVerticalPadding = railBadgeVerticalPadding,
                minBadgeHeight = lcars.railMergedBadgeHeight,
                activeSafetyPillCount = activeSafetyPillCount,
                safetyPillSpacing = safetyPillSpacing,
            )
            ScrollableShellRail(
                modifier =
                Modifier
                    .width(spineWidth)
                    .fillMaxHeight()
                    .testTag("shell_lcars_rail"),
                applySystemBarPadding = false,
                contentPadding = PaddingValues(vertical = (spacingUnit * 0.2f).coerceIn(0.dp, density.microSpacing)),
                baseGap = (listSpacing * 0.5f).coerceIn(density.microSpacing, density.listSpacing),
                itemCount = state.navLayout.wideItems.size,
                subItemCount = activeSubEntries.size,
                baseItemHeight = lcars.railBaseItemHeight,
                baseSubItemHeight = lcars.railBaseSubItemHeight,
                baseHeaderHeight = lcarsBaseHeaderHeight,
                primaryItemMinHeight = SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT,
                primarySubItemMinHeight = SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT,
                minHeaderHeight = if (mergeHeaderIntoRail) {
                    lcarsBaseHeaderHeight
                } else {
                    SHELL_FIT_RAIL_MIN_HEADER_HEIGHT
                },
                secondaryItemMinHeight = SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT,
                secondarySubItemMinHeight = SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT,
                extraFixedHeight = if (hasInlineSubViews) lcars.railSubViewExtraFixedHeight else 0.dp,
                pinnedPrimaryItemCount = activePrimaryCount,
                overflowFadeColor = cs.background,
            ) {
                val railScope = this
                val isSlimRail = spineWidth <= lcars.slimRailMaxWidth
                val itemHorizontalPadding = if (isSlimRail) {
                    lcars.slimRailItemHorizontalPadding
                } else {
                    lcars.wideRailItemHorizontalPadding
                }
                val itemIconSize = if (isSlimRail) lcars.slimRailIconSize else lcars.wideRailIconSize
                val labelLetterSpacing = if (isSlimRail) lcars.slimRailLabelLetterSpacing else lcars.labelLetterSpacing
                val solvedSubItemHeight = maxOf(subItemHeight, SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT)
                if (mergeHeaderIntoRail) {
                    val badgeFg = ColorContrast.bestOnColor(
                        container = cs.primary,
                        preferred = cs.onPrimary,
                        alternate = cs.scrim,
                        minRatio = look.textFloor,
                    )
                    ShellCompactRailHeaderSection(
                        state = state,
                        topContent = {
                            LcarsCodeBadge(
                                label = stringResource(R.string.shell_root_lcars_47),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("shell_lcars_rail_badge"),
                                containerColor = cs.primary,
                                contentColor = badgeFg,
                                tokens = lcars.copy(
                                    worldBadgeHorizontalPadding = (lcars.worldBadgeHorizontalPadding * 0.5f).coerceAtMost(density.compactSpacing),
                                    worldBadgeVerticalPadding = railBadgeVerticalPadding,
                                ),
                                maxWidth = spineWidth,
                            )
                        },
                    )
                }
                state.navLayout.wideItems.forEachIndexed { idx, dest ->
                    LcarsRailDestinationItem(
                        ctx = ctx,
                        railScope = railScope,
                        idx = idx,
                        dest = dest,
                        isSlimRail = isSlimRail,
                        itemHorizontalPadding = itemHorizontalPadding,
                        itemIconSize = itemIconSize,
                        labelLetterSpacing = labelLetterSpacing,
                        fontScale = fontScale,
                        labelSmallLineHeightSp = labelSmallLineHeightSp,
                        itemHeight = itemHeight,
                    )
                    LcarsRailSubViewItems(
                        ctx = ctx,
                        railScope = railScope,
                        isPrimaryActive = state.selectedDestination == dest,
                        resolvedRailSubViews = resolvedRailSubViews,
                        isSlimRail = isSlimRail,
                        solvedSubItemHeight = solvedSubItemHeight,
                    )
                }
                // Decorative LCARS lower spine fill block with zero minimum height:
                // absorbs slack when uncompressed and collapses before shrinking nav items.
                val terminatorHeight = if (fitMetrics.compressionPass == 0 && remainingHeight > itemSpacing) {
                    (remainingHeight - itemSpacing).coerceAtLeast(0.dp)
                } else {
                    0.dp
                }
                val clampedTerminatorHeight = terminatorHeight.coerceAtMost(lcars.terminatorMaxHeight)
                val terminatorMinLabelHeight = resolveLcarsTerminatorMinLabelHeight(
                    effectiveFontScale = fontScale,
                    labelSmallLineHeightSp = labelSmallLineHeightSp,
                    verticalPadding = lcars.terminatorVerticalPadding,
                )
                if (clampedTerminatorHeight >= terminatorMinLabelHeight) {
                    val terminatorLabelStyle = resolveLcarsTerminatorLabelStyle(
                        baseStyle = MaterialTheme.typography.labelSmall,
                        fontScale = fontScale,
                    )
                    Box(
                        modifier =
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = clampedTerminatorHeight, max = clampedTerminatorHeight)
                            .clip(lcars.lowerSpineCapShape)
                            .background(lcarsColors.lowerSpineBackground)
                            .padding(
                                horizontal = density.compactSpacing,
                                vertical = lcars.terminatorVerticalPadding,
                            ),
                        contentAlignment = Alignment.BottomEnd,
                    ) {
                        LcarsDecorativeText(
                            text = stringResource(R.string.shell_root_47_ok),
                            style = terminatorLabelStyle,
                            fontWeight = FontWeight.SemiBold,
                            color = lcarsColors.lowerSpineForeground,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            testTagValue = "shell_lcars_lower_spine_terminator",
                            recordDecorativeLabel = true,
                            recordTextLayout = true,
                        )
                    }
                } else if (clampedTerminatorHeight > 0.dp) {
                    Box(
                        modifier =
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = clampedTerminatorHeight, max = clampedTerminatorHeight)
                            .clip(lcars.lowerSpineCapShape)
                            .background(lcarsColors.lowerSpineBackground),
                    )
                }
            }

            Spacer(Modifier.width(panelGap))
        }
    }
}

@Composable
private fun LcarsRailDestinationItem(
    ctx: LcarsSplitFrameContext,
    railScope: AdaptiveShellRailScope,
    idx: Int,
    dest: NavDestination,
    isSlimRail: Boolean,
    itemHorizontalPadding: Dp,
    itemIconSize: Dp,
    labelLetterSpacing: TextUnit,
    fontScale: Float,
    labelSmallLineHeightSp: Float,
    itemHeight: Dp,
) {
    with(ctx) {
        with(railScope) {
            val active = state.isWideDestinationActive(dest)
            val badgeCount = state.badgeCount(dest)
            val blockColors = lcarsColors.primaryBlockFor(idx, active)
            val badgeColors = ShellTabBadgeColors(
                container = blockColors.badgeBackground,
                content = blockColors.badgeForeground,
            )
            val bg = blockColors.background
            val fg = blockColors.foreground
            val codeColor = blockColors.codeColor
            val code = lcarsCodeFor(dest)
            val resolvedPrimaryHeight = maxOf(itemHeight, SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT)
            val isCompactSingleRow = shouldUseCompactSingleRowLcarsRailItem(
                itemHeight = resolvedPrimaryHeight,
                fontScale = fontScale,
                baseLineHeightSp = labelSmallLineHeightSp,
                minTwoRowBaseHeight = lcars.railTwoRowMinHeight,
                minVerticalPadding = lcars.railTwoRowMinVerticalPadding,
            )
            val density = LocalLinkpointDensity.current
            val itemVerticalPadding = when {
                isCompactSingleRow -> lcars.railItemCompactVerticalPadding
                resolvedPrimaryHeight < lcars.railItemMediumHeightThreshold -> lcars.railItemMediumVerticalPadding
                else -> lcars.railItemExpandedVerticalPadding
            }
            val navEndCornerRadius = maxOf(
                state.layout.navIndicatorRadius.topEnd,
                state.layout.navIndicatorRadius.bottomEnd,
            )
            val itemEndPadding = maxOf(
                itemHorizontalPadding,
                LookResolver.resolveRoundedCapHorizontalInset(
                    cornerRadius = navEndCornerRadius,
                    containerHeight = resolvedPrimaryHeight,
                    verticalPadding = itemVerticalPadding,
                ),
            )
            val itemHorizontalGap = if (isSlimRail) {
                (density.microSpacing * 0.5f).coerceAtMost(lcars.slimRailItemHorizontalPadding)
            } else {
                density.compactSpacing
            }
            val activeIndicatorWidth = if (isSlimRail) {
                lcars.railActiveIndicatorSlimWidth
            } else {
                lcars.railActiveIndicatorWideWidth
            }
            val labelText = localizedTabLabel(dest, ShellTabLabelCasing.UPPERCASE, useRailLabel = true)
            val compactRowSpacing = LocalLinkpointLook.current.densityTokens.microSpacing
            val baseLabelStyle = MaterialTheme.typography.labelSmall.copy(
                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                letterSpacing = if (isCompactSingleRow) lcars.slimRailLabelLetterSpacing else labelLetterSpacing,
            )
            val localDensity = LocalDensity.current
            val textMeasurer = rememberTextMeasurer()
            val resolvedLabelStyle = if (isSlimRail && labelText.isNotEmpty()) {
                val activeIndicatorReservedWidth = if (active) {
                    activeIndicatorWidth + itemHorizontalGap
                } else {
                    0.dp
                }
                val columnAvailableWidth = (
                    spineWidth - itemHorizontalPadding - itemEndPadding - activeIndicatorReservedWidth
                    ).coerceAtLeast(0.dp)
                val availableLabelWidthDp = if (isCompactSingleRow) {
                    val badgeReservedWidth = if (badgeCount > 0) {
                        lcars.subViewBadgeMinSize + compactRowSpacing
                    } else {
                        0.dp
                    }
                    (columnAvailableWidth - itemIconSize - compactRowSpacing - badgeReservedWidth)
                        .coerceAtLeast(0.dp)
                } else {
                    columnAvailableWidth
                }
                val labelMeasureBuffer = lcars.slimRailItemHorizontalPadding
                val measuredPx = textMeasurer.measure(
                    text = labelText,
                    style = baseLabelStyle,
                    maxLines = 1,
                    softWrap = false,
                ).size.width
                val measuredWidthDp = ceil(measuredPx / localDensity.density).dp + labelMeasureBuffer
                val fitted = fitLcarsElbowLabelStyle(
                    style = baseLabelStyle,
                    measuredWidth = measuredWidthDp,
                    availableWidth = availableLabelWidthDp,
                    fontScale = fontScale,
                )
                if (fitted != baseLabelStyle && availableLabelWidthDp > 0.dp) {
                    val remeasuredPx = textMeasurer.measure(
                        text = labelText,
                        style = fitted,
                        maxLines = 1,
                        softWrap = false,
                    ).size.width
                    val remeasuredWidthDp = ceil(remeasuredPx / localDensity.density).dp + labelMeasureBuffer
                    if (remeasuredWidthDp > availableLabelWidthDp) {
                        fitLcarsElbowLabelStyle(
                            style = fitted,
                            measuredWidth = remeasuredWidthDp,
                            availableWidth = availableLabelWidthDp,
                            fontScale = fontScale,
                        )
                    } else {
                        fitted
                    }
                } else {
                    fitted
                }
            } else {
                baseLabelStyle
            }
            Row(
                modifier =
                Modifier
                    .fillMaxWidth()
                    .minimumInteractiveComponentSize()
                    .railItemModifier(
                        selected = active,
                        minHeight = resolvedPrimaryHeight,
                        destination = dest,
                    )
                    .defaultMinSize(minWidth = density.minTouchTarget, minHeight = density.minTouchTarget)
                    .clip(navShape)
                    .background(bg)
                    .lcarsActivePrimaryBorderModifier(
                        look = look,
                        blockColors = blockColors,
                        active = active,
                        shape = navShape,
                    )
                    .shellTabSelectable(
                        selected = active,
                        shape = navShape,
                        onClick = { state.onSelectDestination(dest) },
                    )
                    .shellChatDropTarget(state, dest, navShape)
                    .padding(
                        start = itemHorizontalPadding,
                        end = itemEndPadding,
                        top = itemVerticalPadding,
                        bottom = itemVerticalPadding,
                    )
                    .testTag("nav_tab_${dest.testTagKey}"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(itemHorizontalGap),
            ) {
                if (active) {
                    val activeIndicatorHeight = if (isCompactSingleRow) {
                        lcars.railActiveIndicatorCompactHeight
                    } else {
                        lcars.railActiveIndicatorExpandedHeight
                    }
                    Box(
                        modifier = Modifier
                            .width(activeIndicatorWidth)
                            .heightIn(min = activeIndicatorHeight, max = activeIndicatorHeight)
                            .clip(look.badgeShape)
                            .background(fg)
                            .testTag("lcars_nav_${dest.testTagKey}_active_indicator"),
                    )
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = (resolvedPrimaryHeight - itemVerticalPadding * 2).coerceAtLeast(0.dp)),
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = if (isCompactSingleRow) Arrangement.Center else Arrangement.SpaceBetween,
                ) {
                    if (isCompactSingleRow) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(compactRowSpacing, Alignment.End),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            ShellTabBadge(
                                count = badgeCount,
                                destination = dest,
                                active = active,
                                badgeColors = badgeColors,
                            )
                            Icon(dest.icon, contentDescription = null, tint = fg, modifier = Modifier.size(itemIconSize))
                            Text(
                                text = labelText,
                                style = resolvedLabelStyle,
                                color = fg,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                        }
                    } else {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(compactRowSpacing),
                        ) {
                            ShellTabBadge(
                                count = badgeCount,
                                destination = dest,
                                active = active,
                                badgeColors = badgeColors,
                            )
                            Text(
                                text = code,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = if (isSlimRail) lcars.slimRailLabelLetterSpacing else MaterialTheme.typography.labelSmall.letterSpacing,
                                color = codeColor,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .weight(1f, fill = false)
                                    .testTag("lcars_rail_code_${dest.testTagKey}")
                                    .clearAndSetSemantics {},
                            )
                            Icon(
                                dest.icon,
                                contentDescription = null,
                                tint = fg,
                                modifier = Modifier
                                    .size(itemIconSize)
                                    .testTag("lcars_rail_icon_${dest.testTagKey}"),
                            )
                        }
                        Text(
                            text = labelText,
                            style = resolvedLabelStyle,
                            color = fg,
                            textAlign = TextAlign.End,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LcarsRailSubViewItems(
    ctx: LcarsSplitFrameContext,
    railScope: AdaptiveShellRailScope,
    isPrimaryActive: Boolean,
    resolvedRailSubViews: ResolvedSubViewState?,
    isSlimRail: Boolean,
    solvedSubItemHeight: Dp,
) {
    with(ctx) {
        with(railScope) {
            if (isPrimaryActive && resolvedRailSubViews != null) {
                val subViewKey = resolvedRailSubViews.screenKey
                val subEntries = resolvedRailSubViews.entries
                val selectedSubId = resolvedRailSubViews.selectedId
                val performSubViewAudio = rememberUiAudioPerformer()
                val density = LocalLinkpointDensity.current
                val subViewStartIndent = if (isSlimRail) lcars.slimRailSubViewStartIndent else density.listSpacing
                val subViewHorizontalPadding = if (isSlimRail) {
                    lcars.slimRailItemHorizontalPadding
                } else {
                    lcars.wideRailItemHorizontalPadding
                }
                val subViewVerticalPadding = if (railScope.fitMetrics.compressionPass > 0) {
                    0.dp
                } else {
                    density.microSpacing
                }
                val navEndCornerRadius = maxOf(
                    state.layout.navIndicatorRadius.topEnd,
                    state.layout.navIndicatorRadius.bottomEnd,
                )
                val subViewEndPadding = maxOf(
                    subViewHorizontalPadding,
                    LookResolver.resolveRoundedCapHorizontalInset(
                        cornerRadius = navEndCornerRadius,
                        containerHeight = solvedSubItemHeight,
                        verticalPadding = subViewVerticalPadding,
                    ),
                )
                Column(
                    modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(start = subViewStartIndent)
                        .selectableGroup()
                        .testTag("lcars_subview_group_${subViewKey.lowercase()}"),
                    verticalArrangement = Arrangement.spacedBy(itemSpacing),
                ) {
                    val activeLocale = LocalConfiguration.current.locales.get(0) ?: Locale.getDefault()
                    subEntries.forEach { entry ->
                        val isSubActive = entry.id == selectedSubId
                        val segColors = lcarsColors.subViewBlockFor(isSubActive)
                        val segBg = segColors.background
                        val segFg = segColors.foreground
                        val segCodeColor = segColors.codeColor
                        val fullLabel = entry.labelRes?.let { stringResource(it) } ?: entry.label
                        val shortLabel = (entry.shortLabelRes ?: entry.labelRes)
                            ?.let { stringResource(it) }
                            ?: entry.shortLabel
                        val badgeCount = resolvedRailSubViews.badgeCount(entry)
                        val badgeLabel = formatShellBadgeCount(badgeCount)
                        val rowContentDescription = if (badgeCount > 0) {
                            val unreadSemantics = pluralStringResource(
                                R.plurals.shell_tab_unread_count,
                                badgeCount,
                                badgeCount,
                            )
                            "$fullLabel, $unreadSemantics"
                        } else {
                            fullLabel
                        }
                        ThemedSurface(
                            role = ThemedSurfaceRole.TILE,
                            shape = navShape,
                            containerColor = segBg,
                            border = segColors.borderColor.takeIf { it != Color.Unspecified && it.alpha > 0f }?.let { look.borderStroke(color = it) },
                            useDefaultBorder = false,
                            allowBorderlessInBrutalist = false,
                            modifier =
                            with(railScope) {
                                Modifier
                                    .fillMaxWidth()
                                    .minimumInteractiveComponentSize()
                                    .railItemModifier(selected = isSubActive, minHeight = solvedSubItemHeight)
                                    .defaultMinSize(minWidth = density.minTouchTarget, minHeight = density.minTouchTarget)
                            }
                                .shellTabSelectable(
                                    selected = isSubActive,
                                    shape = navShape,
                                    onClick = {
                                        if (!isSubActive) {
                                            performSubViewAudio(UiInteractionSound.TAB_SWITCH)
                                        }
                                        resolvedRailSubViews.onSelect(entry.id)
                                    },
                                )
                                .semantics(mergeDescendants = true) {
                                    contentDescription = rowContentDescription
                                }
                                .testTag("lcars_subview_${subViewKey.lowercase()}_${entry.id}"),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(
                                        start = subViewHorizontalPadding,
                                        end = subViewEndPadding,
                                        top = subViewVerticalPadding,
                                        bottom = subViewVerticalPadding,
                                    ),
                                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (isSubActive) {
                                    Box(
                                        modifier = Modifier
                                            .width(if (isSlimRail) lcars.railActiveIndicatorSlimWidth else lcars.railActiveIndicatorWideWidth)
                                            .heightIn(
                                                min = lcars.railActiveIndicatorCompactHeight,
                                                max = lcars.railActiveIndicatorCompactHeight,
                                            )
                                            .clip(look.badgeShape)
                                            .background(segFg)
                                            .testTag("lcars_subview_${subViewKey.lowercase()}_${entry.id}_active_indicator"),
                                    )
                                }
                                LcarsDecorativeText(
                                    text = shortLabel.uppercase(activeLocale),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = if (isSubActive) FontWeight.Bold else FontWeight.Medium,
                                    color = segFg,
                                    maxLines = if (railScope.fitMetrics.compressionPass > 0) 1 else 2,
                                    softWrap = true,
                                    overflow = TextOverflow.Ellipsis,
                                    testTagValue = "lcars_subview_${subViewKey.lowercase()}_${entry.id}_label",
                                    recordDecorativeLabel = true,
                                    modifier = Modifier.weight(1f),
                                )
                                if (badgeLabel != null) {
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier
                                            .defaultMinSize(
                                                minWidth = lcars.subViewBadgeMinSize,
                                                minHeight = lcars.subViewBadgeMinSize,
                                            )
                                            .clip(look.badgeShape)
                                            .background(segColors.badgeBackground)
                                            .padding(
                                                horizontal = density.microSpacing,
                                                vertical = lcars.subViewBadgeVerticalPadding,
                                            )
                                            .testTag("lcars_subview_${subViewKey.lowercase()}_${entry.id}_badge"),
                                    ) {
                                        LcarsDecorativeText(
                                            text = badgeLabel,
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = segColors.badgeForeground,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            recordDecorativeLabel = true,
                                        )
                                    }
                                }
                                if (!isSlimRail && entry.code.isNotBlank()) {
                                    LcarsDecorativeText(
                                        text = entry.code,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = segCodeColor,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        testTagValue = "lcars_subview_${subViewKey.lowercase()}_${entry.id}_code",
                                        recordDecorativeLabel = true,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun rememberLcarsRailSubViews(
    host: ViewerHost,
    selectedDestination: NavDestination,
    wideItems: List<NavDestination>,
    useStartRail: Boolean,
): ResolvedSubViewState? {
    val railHostedSubViewKey: String? = if (useStartRail && selectedDestination in wideItems) {
        val activeMoreSubscreen by host.activeMoreSubscreen.collectAsStateWithLifecycle()
        val activeWorldToolName by host.activeWorldToolName.collectAsStateWithLifecycle()
        val activePeopleHubTab by host.activePeopleHubTab.collectAsStateWithLifecycle()
        val resolvedKey = resolveSubViewKey(
            destination = selectedDestination,
            activeMoreSubscreen = activeMoreSubscreen,
            activeWorldToolName = activeWorldToolName,
            activePeopleHubTab = activePeopleHubTab,
        )
        if (
            resolvedKey != null &&
            ScreenSubViewRegistry.hasLiveShellConsumer(resolvedKey) &&
            host.subViews.entriesFor(resolvedKey).isNotEmpty()
        ) {
            resolvedKey
        } else {
            null
        }
    } else {
        null
    }
    return if (railHostedSubViewKey != null) {
        rememberResolvedSubViewState(host = host, screenKey = railHostedSubViewKey)
    } else {
        null
    }
}

@Composable
private fun Modifier.lcarsActivePrimaryBorderModifier(
    look: ResolvedLook,
    blockColors: LcarsRailBlockColors,
    active: Boolean,
    shape: Shape,
): Modifier {
    val hasActiveBorder = (active || look.highContrast) &&
        blockColors.borderColor != Color.Unspecified &&
        blockColors.borderColor.alpha > 0f
    if (!hasActiveBorder) return this
    val outerWidth = look.emphasisBorderWidth()
    val hasSeparator = blockColors.borderSeparatorColor != Color.Unspecified &&
        blockColors.borderSeparatorColor.alpha > 0f
    // Modifier.border draws after drawContent(), so the outer stroke comes first in the chain
    // and paints over the outer half of the wider inner separator stroke.
    return if (hasSeparator) {
        themedBorder(
            border = look.borderStroke(
                color = blockColors.borderColor,
                width = outerWidth,
                enforceContrast = false,
            ),
            shape = shape,
            enforceContrast = false,
        )
            .themedBorder(
                border = look.borderStroke(
                    color = blockColors.borderSeparatorColor,
                    width = outerWidth + look.lcars.dualRingSeparatorWidth,
                    enforceContrast = false,
                ),
                shape = shape,
                enforceContrast = false,
            )
    } else {
        themedBorder(
            border = look.borderStroke(
                color = blockColors.borderColor,
                width = outerWidth,
                enforceContrast = false,
            ),
            shape = shape,
            enforceContrast = false,
        )
    }
}
