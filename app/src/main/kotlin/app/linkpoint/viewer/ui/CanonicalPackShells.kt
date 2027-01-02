package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.CyberpunkTelemetryHeaderRule
import app.linkpoint.viewer.ui.components.LocalTelemetryPauseController
import app.linkpoint.viewer.ui.components.TelemetryPausedBadge
import app.linkpoint.viewer.ui.components.ThemedClickableSurface
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedVerticalDivider
import app.linkpoint.viewer.ui.components.rememberSkeuomorphBevelRaised
import app.linkpoint.viewer.ui.components.roundedTactileBevel
import app.linkpoint.viewer.ui.components.sheetTopShapeFor
import kotlin.math.ceil
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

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

internal fun resolveSwissGridWordmarkColor(
    colorScheme: ColorScheme,
    textFloor: Double = ColorContrast.WCAG_AA_TEXT,
): Color = ColorContrast.ensureMinContrast(
    fg = colorScheme.onSurface,
    bg = colorScheme.surfaceContainerLow,
    minRatio = textFloor,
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
    activeSafetyPillCount: Int = 0,
    safetyPillSpacing: Dp = SHELL_COMPACT_RAIL_HEADER_STACK_GAP,
): ShellRailChromeBudget = resolveShellRailChromeBudget(
    baseGap = baseGap,
    mergeHeaderIntoRail = mergeHeaderIntoRail,
    dividerThickness = dividerThickness,
    customBaseHeaderHeight = SWISS_GRID_WORDMARK_BASE_HEIGHT,
    customMinHeaderFontScaledHeight = SWISS_GRID_WORDMARK_MIN_LINE_BLOCK_HEIGHT,
    fontScale = fontScale,
    activeSafetyPillCount = activeSafetyPillCount,
    safetyPillSpacing = safetyPillSpacing,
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
    val chromeRuleWidth = resolveHighContrastShellRuleWidth(
        layoutBorderWidth = state.layout.borderWidth,
        controlBorderWidth = state.look.controlBorderWidth,
    )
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
            val effectiveFontScale = currentEffectiveFontScale()
            val railLabelLineHeight = currentRailLabelLineHeight()
            val activeSafetyPillCount = if (compactPolicy.mergeHeaderIntoRail) {
                rememberActiveCompactRailSafetyPillCount(state)
            } else {
                0
            }
            val safetyPillSpacing = LocalLinkpointDensity.current.microSpacing.coerceAtMost(
                SHELL_COMPACT_RAIL_HEADER_STACK_GAP,
            )
            val railBudget = resolveSwissGridRailChromeBudget(
                baseGap = swissSpacing.railItemSpacing,
                mergeHeaderIntoRail = compactPolicy.mergeHeaderIntoRail,
                dividerThickness = chromeRuleWidth,
                fontScale = effectiveFontScale,
                activeSafetyPillCount = activeSafetyPillCount,
                safetyPillSpacing = safetyPillSpacing,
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
                itemCount = state.navLayout.wideItems.size,
                baseItemHeight = 68.dp,
                baseHeaderHeight = railBudget.baseHeaderHeight,
                minHeaderHeight = railBudget.minHeaderHeight,
                primaryItemMinHeight = resolveVerticalRailItemMinHeight(
                    fontScale = effectiveFontScale,
                    labelLineHeight = railLabelLineHeight,
                ),
                extraFixedHeight = railBudget.extraFixedHeight,
                labelLineHeight = railLabelLineHeight,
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
                    foregroundColor = resolveSwissGridWordmarkColor(
                        colorScheme = cs,
                        textFloor = state.look.textFloor,
                    ),
                    surfaceColor = cs.surfaceContainerLow,
                )
                state.navLayout.wideItems.forEach { dest ->
                    val active = state.isWideDestinationActive(dest)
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
                        ShellVerticalRailItemContent(
                            destination = dest,
                            badgeCount = badgeCount,
                            active = active,
                            isCompressed = isCompressed,
                            iconTint = tabColors.content,
                            labelText = localizedTabLabel(dest, useRailLabel = true),
                            modifier = Modifier
                                .weight(1f)
                                .padding(
                                    vertical = if (isCompressed) 2.dp else LocalLinkpointDensity.current.menuItemVerticalPadding,
                                    horizontal = if (isCompressed) 2.dp else LocalLinkpointDensity.current.microSpacing,
                                ),
                            iconSize = if (isCompressed) 18.dp else 20.dp,
                            activeTabContainerColor = tabColors.container,
                            labelColor = tabColors.content,
                            labelFontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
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
                val collapseHeader = rememberShouldCollapseShellHeader(compactPolicy, state)
                ShellTopBarFrame(
                    host = state.host,
                    modifier = Modifier.background(cs.surface),
                ) {
                    ShellHeaderWithBottomRule(
                        overlayRule = false,
                        rule = { ThemedHorizontalDivider(thickness = chromeRuleWidth) },
                    ) {
                        ShellHeaderRow(
                            state = state,
                            modifier = Modifier.padding(
                                horizontal = swissSpacing.headerHorizontalPadding,
                                vertical = if (collapseHeader) 2.dp else swissSpacing.headerVerticalPadding,
                            ),
                            titleStyle = MaterialTheme.typography.titleLarge,
                            titleColor = cs.onSurface,
                            titleFontWeight = FontWeight.SemiBold,
                            collapseToSingleLine = collapseHeader,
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
                        items = state.navLayout.compactItems,
                        selectedItem = state.navLayout.compactSelectionFor(state.selectedDestination),
                        contentPadding = PaddingValues(
                            horizontal = (spacingUnit * 0.125f).coerceIn(0.dp, LocalLinkpointDensity.current.microSpacing),
                        ),
                        horizontalArrangement = Arrangement.Start,
                        scrollHorizontalArrangement = Arrangement.spacedBy((listSpacing * 0.25f).coerceIn(0.dp, 4.dp)),
                        overflowFadeColor = cs.surfaceContainerLow,
                        overflowLabelStyle = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                    ) { dest, itemModifier, isScrollable ->
                        val active = state.navLayout.compactSelectionFor(state.selectedDestination) == dest
                        val tabColors = resolveSwissGridTabColors(cs, active)
                        Column(
                            modifier = itemModifier
                                .then(if (isScrollable) Modifier.width(IntrinsicSize.Max) else Modifier)
                                .defaultMinSize(minWidth = 48.dp, minHeight = 52.dp)
                                .heightIn(min = 52.dp)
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
                                    .background(tabColors.indicator)
                                    .then(
                                        if (active) {
                                            Modifier.testTag("nav_tab_indicator_${dest.testTagKey}")
                                        } else {
                                            Modifier
                                        },
                                    ),
                            )
                            Column(
                                modifier = Modifier.padding(
                                    vertical = LocalLinkpointDensity.current.microSpacing,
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
            val effectiveFontScale = currentEffectiveFontScale()
            val railLabelLineHeight = currentRailLabelLineHeight()
            ScrollableShellRail(
                baseWidth = resolvePackRailBaseWidth(packGeometry),
                modifier = Modifier
                    .fillMaxHeight()
                    .background(cs.surface)
                    .shadow(chromeElevation, RectangleShape)
                    .testTag("shell_brutalist_rail"),
                contentPadding = PaddingValues(
                    vertical = (spacingUnit * 0.25f).coerceIn(0.dp, LocalLinkpointDensity.current.microSpacing),
                ),
                baseGap = railBaseGap,
                itemCount = state.navLayout.wideItems.size,
                baseItemHeight = 66.dp,
                baseHeaderHeight = railBudget.baseHeaderHeight,
                primaryItemMinHeight = resolveVerticalRailItemMinHeight(
                    fontScale = effectiveFontScale,
                    labelLineHeight = railLabelLineHeight,
                ),
                minHeaderHeight = railBudget.minHeaderHeight,
                extraFixedHeight = railBudget.extraFixedHeight,
                labelLineHeight = railLabelLineHeight,
                overflowFadeColor = cs.surface,
            ) {
                val isCompressed = fitMetrics.compressionPass > 0
                if (compactPolicy.mergeHeaderIntoRail) {
                    ShellCompactRailHeaderSection(state = state)
                    ThemedHorizontalDivider(thickness = chromeRuleWidth, color = cs.outline)
                }
                state.navLayout.wideItems.forEach { dest ->
                    val active = state.isWideDestinationActive(dest)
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
                        ShellVerticalRailItemContent(
                            destination = dest,
                            badgeCount = state.badgeCount(dest),
                            active = active,
                            isCompressed = isCompressed,
                            iconTint = if (active) cs.onPrimary else cs.onSurface,
                            labelText = localizedTabLabel(dest, ShellTabLabelCasing.UPPERCASE, useRailLabel = true),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(
                                    horizontal = if (isCompressed) 2.dp else LocalLinkpointDensity.current.compactSpacing,
                                    vertical = if (isCompressed) 2.dp else LocalLinkpointDensity.current.compactSpacing,
                                ),
                            iconSize = 18.dp,
                            labelStyle = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = state.layout.displayFontFamily,
                                letterSpacing = state.layout.headerLetterSpacing.sp,
                            ),
                            labelFontWeight = FontWeight.Bold,
                            uncompressedVerticalSpacing = 0.dp,
                        )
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
                val collapseHeader = rememberShouldCollapseShellHeader(compactPolicy, state)
                ShellTopBarFrame(
                    host = state.host,
                    modifier = Modifier.background(cs.surface),
                ) {
                    ShellHeaderWithBottomRule(
                        overlayRule = collapseHeader,
                        rule = { ThemedHorizontalDivider(thickness = chromeRuleWidth, color = cs.outline) },
                    ) {
                        ShellHeaderRow(
                            state = state,
                            modifier = if (collapseHeader) {
                                Modifier.padding(horizontal = spacingUnit, vertical = 0.dp)
                            } else {
                                Modifier.padding(horizontal = spacingUnit, vertical = spacingUnit)
                            },
                            titleText = state.title.uppercase(),
                            subtitleText = state.subtitle.uppercase(),
                            titleStyle = MaterialTheme.typography.titleMedium,
                            titleColor = cs.onSurface,
                            titleFontWeight = FontWeight.Bold,
                            collapseToSingleLine = collapseHeader,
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
                    val brutalistTabLabelStyle = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = state.layout.displayFontFamily,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = state.layout.headerLetterSpacing.sp,
                    )
                    val tabHorizontalArrangement = Arrangement.spacedBy((listSpacing * 0.25f).coerceIn(0.dp, 4.dp))
                    AdaptiveCompactNavBar(
                        items = state.navLayout.compactItems,
                        selectedItem = state.navLayout.compactSelectionFor(state.selectedDestination),
                        contentPadding = PaddingValues(
                            horizontal = (spacingUnit * 0.25f).coerceIn(0.dp, LocalLinkpointDensity.current.microSpacing),
                        ),
                        horizontalArrangement = tabHorizontalArrangement,
                        scrollHorizontalArrangement = tabHorizontalArrangement,
                        overflowLabelStyle = brutalistTabLabelStyle,
                        overflowLabelCasing = ShellTabLabelCasing.UPPERCASE,
                    ) { dest, itemModifier, scrollableBar ->
                        val active = state.navLayout.compactSelectionFor(state.selectedDestination) == dest
                        ShellTabSurface(
                            selected = active,
                            shape = navShape,
                            color = if (active) cs.primary else cs.surface,
                            contentColor = if (active) cs.onPrimary else cs.onSurface,
                            border = chromeBorder ?: state.look.borderStroke(cs.outline, chromeRuleWidth),
                            onClick = { state.onSelectDestination(dest) },
                            modifier = itemModifier
                                .defaultMinSize(minHeight = dockBarHeight)
                                .semantics { selected = active }
                                .testTag("nav_tab_${dest.testTagKey}"),
                        ) {
                            Column(
                                modifier = Modifier.padding(
                                    vertical = LocalLinkpointDensity.current.compactSpacing,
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
                                    style = brutalistTabLabelStyle,
                                    maxLines = 1,
                                    softWrap = !scrollableBar,
                                    overflow = if (scrollableBar) TextOverflow.Clip else TextOverflow.Ellipsis,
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
            val effectiveFontScale = currentEffectiveFontScale()
            val railLabelLineHeight = currentRailLabelLineHeight()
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
                contentPadding = PaddingValues(LocalLinkpointDensity.current.compactSpacing),
                baseGap = railBaseGap,
                itemCount = state.navLayout.wideItems.size,
                baseItemHeight = 66.dp,
                baseHeaderHeight = railBudget.baseHeaderHeight,
                primaryItemMinHeight = resolveVerticalRailItemMinHeight(
                    fontScale = effectiveFontScale,
                    labelLineHeight = railLabelLineHeight,
                ),
                minHeaderHeight = railBudget.minHeaderHeight,
                extraFixedHeight = railBudget.extraFixedHeight,
                labelLineHeight = railLabelLineHeight,
            ) {
                val isCompressed = fitMetrics.compressionPass > 0
                if (compactPolicy.mergeHeaderIntoRail) {
                    ShellCompactRailHeaderSection(state = state)
                    ThemedHorizontalDivider(thickness = chromeRuleWidth)
                }
                state.navLayout.wideItems.forEach { dest ->
                    val active = state.isWideDestinationActive(dest)
                    val tabInteractionSource = remember(dest) { MutableInteractionSource() }
                    val tabBevelRaised = rememberSkeuomorphBevelRaised(
                        look = state.look,
                        interactionSource = tabInteractionSource,
                        selectedOrActive = active,
                    )
                    ShellTabSurface(
                        selected = active,
                        shape = navShape,
                        color = if (active) cs.primary else cs.surfaceContainer,
                        contentColor = if (active) cs.onPrimary else cs.onSurface,
                        border = state.look.borderStroke(if (active) cs.primary else cs.outlineVariant, chromeRuleWidth),
                        onClick = { state.onSelectDestination(dest) },
                        interactionSource = tabInteractionSource,
                        modifier = Modifier
                            .fillMaxWidth()
                            .railItemModifier(selected = active, destination = dest)
                            .clip(navShape)
                            .roundedTactileBevel(
                                cornerRadius = pack.navIndicatorRadius.topStart,
                                bottomCornerRadius = pack.navIndicatorRadius.bottomStart,
                                raised = tabBevelRaised,
                                drawRim = false,
                            )
                            .shellChatDropTarget(state, dest, navShape)
                            .testTag("nav_tab_${dest.testTagKey}"),
                    ) {
                        ShellVerticalRailItemContent(
                            destination = dest,
                            badgeCount = state.badgeCount(dest),
                            active = active,
                            isCompressed = isCompressed,
                            iconTint = if (active) cs.onPrimary else cs.onSurface,
                            labelText = localizedTabLabel(dest, useRailLabel = true),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(
                                    horizontal = if (isCompressed) 2.dp else LocalLinkpointDensity.current.compactSpacing,
                                    vertical = if (isCompressed) 2.dp else LocalLinkpointDensity.current.compactSpacing,
                                ),
                            iconSize = 18.dp,
                            labelFontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                            uncompressedVerticalSpacing = 0.dp,
                        )
                    }
                }
            }
        }

        ShellScaffoldFrame(
            state = state,
            modifier = Modifier.weight(1f),
            containerColor = cs.background,
            topBar = {
                val collapseHeader = rememberShouldCollapseShellHeader(compactPolicy, state)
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
                            vertical = if (collapseHeader) 0.dp else LocalLinkpointDensity.current.menuItemVerticalPadding,
                        ),
                        titleStyle = MaterialTheme.typography.titleMedium,
                        titleColor = cs.onSurface,
                        titleFontWeight = FontWeight.SemiBold,
                        collapseToSingleLine = collapseHeader,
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
                        items = state.navLayout.compactItems,
                        selectedItem = state.navLayout.compactSelectionFor(state.selectedDestination),
                        contentPadding = PaddingValues(
                            horizontal = LocalLinkpointDensity.current.compactSpacing,
                            vertical = LocalLinkpointDensity.current.microSpacing,
                        ),
                        horizontalArrangement = Arrangement.spacedBy((listSpacing * 0.5f).coerceIn(2.dp, 6.dp)),
                        scrollHorizontalArrangement = Arrangement.spacedBy((listSpacing * 0.6f).coerceIn(4.dp, 8.dp)),
                        overflowLabelStyle = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                    ) { dest, itemModifier, scrollableBar ->
                        val active = state.navLayout.compactSelectionFor(state.selectedDestination) == dest
                        val tabInteractionSource = remember(dest) { MutableInteractionSource() }
                        val tabBevelRaised = rememberSkeuomorphBevelRaised(
                            look = state.look,
                            interactionSource = tabInteractionSource,
                            selectedOrActive = active,
                        )
                        ShellTabSurface(
                            selected = active,
                            shape = navShape,
                            color = if (active) cs.primary else cs.surfaceContainer,
                            contentColor = if (active) cs.onPrimary else cs.onSurface,
                            border = state.look.borderStroke(if (active) cs.primary else cs.outlineVariant, chromeRuleWidth),
                            onClick = { state.onSelectDestination(dest) },
                            interactionSource = tabInteractionSource,
                            modifier = itemModifier
                                .defaultMinSize(minHeight = 48.dp)
                                .clip(navShape)
                                .roundedTactileBevel(
                                    cornerRadius = pack.navIndicatorRadius.topStart,
                                    bottomCornerRadius = pack.navIndicatorRadius.bottomStart,
                                    raised = tabBevelRaised,
                                    drawRim = false,
                                )
                                .shellChatDropTarget(state, dest, navShape)
                                .semantics { selected = active }
                                .testTag("nav_tab_${dest.testTagKey}"),
                        ) {
                            Column(
                                modifier = Modifier.padding(
                                    vertical = LocalLinkpointDensity.current.compactSpacing,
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
    val inactiveTabLabel: Color,
    val inactiveTabIcon: Color,
    val headerTitle: Color,
    val headerSubtitle: Color,
    val railDivider: Color,
    val topBarDivider: Color,
)

internal fun resolveCyberpunkShellChromeColors(
    cs: ColorScheme,
    highContrast: Boolean = false,
): CyberpunkShellChromeColors {
    val chromeFloor = ColorContrast.chromeFloor(highContrast)
    val textFloor = ColorContrast.textFloor(highContrast)
    val outerSurface = cs.surfaceContainerLowest
    val singleSurfaceBorder = ColorContrast.ensureMinContrast(
        cs.primary,
        cs.primaryContainer,
        chromeFloor,
    )
    val baseContent = if (highContrast) {
        ColorContrast.bestOnColor(
            container = cs.primaryContainer,
            preferred = cs.onPrimaryContainer,
            alternate = cs.onSurface,
            minRatio = textFloor,
        )
    } else {
        cs.onPrimaryContainer
    }
    val baseContentMeetsFloor = ColorContrast.contrastRatio(baseContent, cs.primaryContainer) >= textFloor
    val (activeTabBorder, activeTabContainer, activeTabContent) = if (
        baseContentMeetsFloor &&
        ColorContrast.contrastRatio(singleSurfaceBorder, cs.primaryContainer) >= chromeFloor &&
        ColorContrast.contrastRatio(singleSurfaceBorder, outerSurface) >= chromeFloor
    ) {
        Triple(singleSurfaceBorder, cs.primaryContainer, baseContent)
    } else {
        val dualSurfaceBorder = ColorContrast.ensureMinContrastAgainstBoth(
            cs.primary,
            cs.primaryContainer,
            outerSurface,
            chromeFloor,
        )
        if (
            baseContentMeetsFloor &&
            ColorContrast.contrastRatio(dualSurfaceBorder, cs.primaryContainer) >= chromeFloor &&
            ColorContrast.contrastRatio(dualSurfaceBorder, outerSurface) >= chromeFloor
        ) {
            Triple(dualSurfaceBorder, cs.primaryContainer, baseContent)
        } else {
            val whiteAnchor = ColorContrast.WHITE
            val blackAnchor = ColorContrast.BLACK
            val borderAnchor = if (
                ColorContrast.contrastRatio(whiteAnchor, outerSurface) >=
                ColorContrast.contrastRatio(blackAnchor, outerSurface)
            ) {
                whiteAnchor
            } else {
                blackAnchor
            }
            val containerFloor = if (highContrast) maxOf(chromeFloor, textFloor) else chromeFloor
            val adjustedContainer = ColorContrast.ensureMinContrast(
                cs.primaryContainer,
                borderAnchor,
                containerFloor,
            )
            val adjustedBorder = ColorContrast.ensureMinContrastAgainstBoth(
                cs.primary,
                adjustedContainer,
                outerSurface,
                chromeFloor,
            )
            val adjustedContent = ColorContrast.bestOnColor(
                container = adjustedContainer,
                preferred = cs.onPrimaryContainer,
                alternate = cs.onSurface,
                minRatio = textFloor,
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
            chromeFloor,
        ),
        inactiveTabLabel = ColorContrast.ensureMinContrast(
            cs.onSurfaceVariant,
            cs.surfaceContainer,
            textFloor,
        ),
        inactiveTabIcon = ColorContrast.ensureMinContrast(
            cs.secondary,
            cs.surfaceContainer,
            chromeFloor,
        ),
        headerTitle = ColorContrast.ensureMinContrast(
            cs.primary,
            cs.surfaceContainerLow,
            textFloor,
        ),
        headerSubtitle = ColorContrast.ensureMinContrast(
            cs.secondary,
            cs.surfaceContainerLow,
            textFloor,
        ),
        railDivider = ColorContrast.ensureMinContrast(
            cs.primary,
            outerSurface,
            chromeFloor,
        ),
        topBarDivider = ColorContrast.ensureMinContrast(
            cs.primary,
            cs.surfaceContainerLow,
            chromeFloor,
        ),
    )
}

private val CYBERPUNK_RAIL_TOP_ACCENT_HEIGHT = 3.dp
private val CYBERPUNK_RAIL_TELEMETRY_BAR_HEIGHT = 2.dp
private val CYBERPUNK_RAIL_TELEMETRY_STRIP_CHROME_HEIGHT = 20.dp
private val CYBERPUNK_RAIL_TELEMETRY_PAUSE_BUTTON_HEIGHT = 48.dp
private val CYBERPUNK_RAIL_TELEMETRY_PAUSED_BADGE_VERTICAL_PADDING = 6.dp
private val CYBERPUNK_RAIL_TELEMETRY_OUTER_ITEM_GAP = 2.dp
private const val CYBERPUNK_RAIL_TELEMETRY_ROW_COUNT = 3
private const val CYBERPUNK_RAIL_TELEMETRY_WRAPPED_LINES_PER_ROW = 2
private val CYBERPUNK_RAIL_BASE_ITEM_HEIGHT = 66.dp

/**
 * Fixed vertical chrome budget passed from [CyberpunkShell] to [ScrollableShellRail] so
 * [computeFitRailMetrics] accounts for the 3dp top accent bar, typography-driven
 * [CyberpunkRailTelemetryStrip] height (3 `labelSmall` rows, wrapping up to 2 lines per row when
 * `fontScale > 1f`, non-text strip chrome, the 48dp [CyberpunkTelemetryPauseToggleButton],
 * conditional [TelemetryPausedBadge] when [isTelemetryPaused] is true, and [outerItemGap] spacing),
 * extra `Column` gaps, and conditional 48dp [ShellCompactRailHeaderSection] + divider.
 *
 * Unit contract:
 * - [labelLineHeight] is the unscaled `Dp` equivalent of the active `labelSmall.lineHeight`
 *   (for example `22.dp` for `22.sp`), scaled once by [fontScale].
 * - [stripChromeHeight] is the unscaled non-text vertical chrome inside
 *   [CyberpunkRailTelemetryStrip] (vertical content padding, 2dp accent bar, and inter-row gaps).
 * - [outerItemGap] is the vertical gap between sibling items inside [CyberpunkRailTelemetryStrip]
 *   (telemetry card, optional paused badge, and pause toggle button).
 *
 * Negative, unspecified, or non-finite [Dp] inputs are clamped to `0.dp`, and non-finite or `< 1f`
 * [fontScale] values are clamped to `1f`.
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
    labelLineHeight: Dp = SHELL_FIT_RAIL_SINGLE_LINE_TEXT_HEIGHT,
    stripChromeHeight: Dp = CYBERPUNK_RAIL_TELEMETRY_STRIP_CHROME_HEIGHT,
    isTelemetryPaused: Boolean = false,
    outerItemGap: Dp = CYBERPUNK_RAIL_TELEMETRY_OUTER_ITEM_GAP,
    activeSafetyPillCount: Int = 0,
    safetyPillSpacing: Dp = SHELL_COMPACT_RAIL_HEADER_STACK_GAP,
): CyberpunkRailChromeBudget {
    val safeGap = sanitizeShellRailBudgetDp(baseGap)
    val safeDivider = sanitizeShellRailBudgetDp(dividerThickness)
    val safeFontScale = if (fontScale.isFinite()) fontScale.coerceAtLeast(1f) else 1f
    val safeLabelLineHeight = sanitizeShellRailBudgetDp(labelLineHeight)
    val safeStripChromeHeight = sanitizeShellRailBudgetDp(stripChromeHeight)
    val safeOuterItemGap = sanitizeShellRailBudgetDp(outerItemGap)
    val linesPerRow = if (safeFontScale > 1f) CYBERPUNK_RAIL_TELEMETRY_WRAPPED_LINES_PER_ROW else 1
    val telemetryTextHeight = ceil(
        (safeLabelLineHeight.value * CYBERPUNK_RAIL_TELEMETRY_ROW_COUNT * linesPerRow * safeFontScale).toDouble(),
    ).toFloat().dp
    val pauseToggleHeight = CYBERPUNK_RAIL_TELEMETRY_PAUSE_BUTTON_HEIGHT + safeOuterItemGap
    val pausedBadgeHeight = if (isTelemetryPaused) {
        val badgeTextHeight = ceil((safeLabelLineHeight.value * safeFontScale).toDouble()).toFloat().dp
        CYBERPUNK_RAIL_TELEMETRY_PAUSED_BADGE_VERTICAL_PADDING + badgeTextHeight + safeOuterItemGap
    } else {
        0.dp
    }
    val telemetryStripHeight = safeStripChromeHeight + telemetryTextHeight + pauseToggleHeight + pausedBadgeHeight
    val baseExtraFixed = CYBERPUNK_RAIL_TOP_ACCENT_HEIGHT +
        telemetryStripHeight +
        safeGap * 2
    return if (mergeHeaderIntoRail) {
        val compactHeaderHeight = resolveCompactRailHeaderSectionHeight(
            activeSafetyPillCount = activeSafetyPillCount,
            pillSpacing = safetyPillSpacing,
        )
        // baseHeaderHeight accounts for the ShellCompactRailHeaderSection (48dp trigger + active
        // safety pills) and 1 Column gap; extraFixedHeight adds the divider thickness and its 1
        // remaining uncounted Column gap.
        CyberpunkRailChromeBudget(
            baseHeaderHeight = compactHeaderHeight,
            minHeaderHeight = compactHeaderHeight,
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
    val cyberpunkChrome = resolveCyberpunkShellChromeColors(cs, highContrast = state.look.highContrast)
    val navShape = state.look.navIndicatorShape
    val spacingUnit = state.layout.spacingUnit
    val listSpacing = state.look.listSpacing
    val packGeometry = state.packGeometry
    val panelGap = packGeometry.panelGapDp.dp
    val dockBarHeight = packGeometry.dockBarHeightDp.dp
    val chromeBorder = state.look.panelBorder
    val chromeRuleWidth = resolveHighContrastShellRuleWidth(
        layoutBorderWidth = state.layout.borderWidth,
        controlBorderWidth = state.look.controlBorderWidth,
    )
    val chromeElevation = resolveShellChromeElevation(state.look.shadowPolicy, state.look.cardElevation)
    val compactPolicy = rememberShellCompactHeightPolicy(state)
    val effectiveFontScale = currentEffectiveFontScale().coerceAtLeast(1f)
    val railLabelLineHeight = resolveUnscaledRailLabelLineHeightDp(MaterialTheme.typography.labelSmall.lineHeight)
    val density = LocalLinkpointDensity.current
    val isTelemetryPaused = LocalTelemetryPauseController.current.isPaused
    val telemetryStripChromeHeight = density.compactSpacing * 2 +
        CYBERPUNK_RAIL_TELEMETRY_BAR_HEIGHT +
        LocalLinkpointLook.current.densityTokens.microSpacing * CYBERPUNK_RAIL_TELEMETRY_ROW_COUNT
    val railBaseGap = panelGap.coerceIn(4.dp, 8.dp)
    val activeSafetyPillCount = if (compactPolicy.mergeHeaderIntoRail) {
        rememberActiveCompactRailSafetyPillCount(state)
    } else {
        0
    }
    val safetyPillSpacing = density.microSpacing.coerceAtMost(
        SHELL_COMPACT_RAIL_HEADER_STACK_GAP,
    )
    val railBudget = resolveCyberpunkRailChromeBudget(
        baseGap = railBaseGap,
        mergeHeaderIntoRail = compactPolicy.mergeHeaderIntoRail,
        dividerThickness = chromeRuleWidth,
        fontScale = effectiveFontScale,
        labelLineHeight = railLabelLineHeight,
        stripChromeHeight = telemetryStripChromeHeight,
        isTelemetryPaused = isTelemetryPaused,
        outerItemGap = density.microSpacing,
        activeSafetyPillCount = activeSafetyPillCount,
        safetyPillSpacing = safetyPillSpacing,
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
                contentPadding = PaddingValues(
                    horizontal = LocalLinkpointDensity.current.microSpacing,
                    vertical = LocalLinkpointDensity.current.compactSpacing,
                ),
                baseGap = railBaseGap,
                itemCount = state.navLayout.wideItems.size,
                baseItemHeight = CYBERPUNK_RAIL_BASE_ITEM_HEIGHT,
                baseHeaderHeight = railBudget.baseHeaderHeight,
                primaryItemMinHeight = resolveVerticalRailItemMinHeight(
                    fontScale = effectiveFontScale,
                    labelLineHeight = railLabelLineHeight,
                    compressedVerticalPadding = LocalLinkpointDensity.current.microSpacing * 2,
                    iconHeight = 16.dp,
                ),
                minHeaderHeight = railBudget.minHeaderHeight,
                extraFixedHeight = railBudget.extraFixedHeight,
                labelLineHeight = railLabelLineHeight,
                horizontalAlignment = Alignment.CenterHorizontally,
                overflowFadeColor = cs.surfaceContainerLowest,
            ) {
                val isCompressed = fitMetrics.compressionPass > 0
                val compressedVerticalPadding = LocalLinkpointDensity.current.microSpacing * 2
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(CYBERPUNK_RAIL_TOP_ACCENT_HEIGHT)
                        .background(cyberpunkChrome.railDivider)
                        .testTag("shell_cyberpunk_rail_top_accent"),
                )
                if (compactPolicy.mergeHeaderIntoRail) {
                    ShellCompactRailHeaderSection(state = state)
                    ThemedHorizontalDivider(
                        modifier = Modifier.testTag("shell_cyberpunk_compact_rail_divider"),
                        thickness = chromeRuleWidth,
                        color = cyberpunkChrome.railDivider,
                    )
                }
                state.navLayout.wideItems.forEach { dest ->
                    val active = state.isWideDestinationActive(dest)
                    val badgeCount = state.badgeCount(dest)
                    val badgeClearanceHeight = if (badgeCount > 0) {
                        resolveShellTabBadgeClearance(
                            fontScale = effectiveFontScale,
                            iconSize = 16.dp,
                            badgeCount = badgeCount,
                        ).top
                    } else {
                        0.dp
                    }
                    val allowCompressedLabelWrap = canWrapCompressedLabel(
                        iconHeight = 16.dp,
                        verticalPadding = compressedVerticalPadding,
                        lineHeight = railLabelLineHeight,
                        badgeClearanceHeight = badgeClearanceHeight,
                    )
                    ShellTabSurface(
                        selected = active,
                        shape = navShape,
                        color = if (active) cyberpunkChrome.activeTabContainer else cs.surfaceContainer,
                        contentColor = if (active) cyberpunkChrome.activeTabContent else cyberpunkChrome.inactiveTabLabel,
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
                        ShellVerticalRailItemContent(
                            destination = dest,
                            badgeCount = badgeCount,
                            active = active,
                            isCompressed = isCompressed,
                            iconTint = if (active) cyberpunkChrome.activeTabContent else cyberpunkChrome.inactiveTabIcon,
                            labelText = localizedTabLabel(dest, ShellTabLabelCasing.UPPERCASE, useRailLabel = true),
                            modifier = Modifier.padding(
                                vertical = if (isCompressed) {
                                    LocalLinkpointDensity.current.microSpacing
                                } else {
                                    LocalLinkpointDensity.current.compactSpacing
                                },
                                horizontal = 2.dp,
                            ),
                            labelModifier = if (isCompressed) {
                                Modifier
                                    .fillMaxWidth()
                                    .testTag("nav_tab_label_${dest.testTagKey}")
                            } else {
                                Modifier.testTag("nav_tab_label_${dest.testTagKey}")
                            },
                            iconSize = if (isCompressed) 16.dp else 18.dp,
                            activeTabContainerColor = cyberpunkChrome.activeTabContainer,
                            labelFontWeight = FontWeight.Bold,
                            labelMaxLines = 2,
                            compressedLabelMaxLines = if (allowCompressedLabelWrap) 2 else 1,
                            labelSoftWrap = if (isCompressed) allowCompressedLabelWrap else true,
                            uncompressedVerticalSpacing = 0.dp,
                        )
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
                val collapseHeader = rememberShouldCollapseShellHeader(compactPolicy, state)
                val showCompactTopBarTelemetry = !compactPolicy.useStartRail && !collapseHeader
                val headerRuleFillFraction = resolveCyberpunkHeaderRuleFillFraction(state.telemetry)
                ShellTopBarFrame(
                    host = state.host,
                    modifier = Modifier.background(cs.surfaceContainerLow),
                ) {
                    ShellHeaderWithBottomRule(
                        overlayRule = collapseHeader,
                        rule = {
                            CyberpunkTelemetryHeaderRule(
                                activeIndex = state.selectedDestination.ordinal,
                                fillFraction = headerRuleFillFraction,
                                accentColor = cyberpunkChrome.topBarDivider,
                                surfaceBackground = cs.surfaceContainerLow,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(4.dp)
                                    .testTag("shell_cyberpunk_header_rule"),
                            )
                        },
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            ShellHeaderRow(
                                state = state,
                                modifier = Modifier.padding(
                                    horizontal = LocalLinkpointDensity.current.screenPadding,
                                    vertical = if (collapseHeader) 0.dp else LocalLinkpointDensity.current.menuItemVerticalPadding,
                                ),
                                titleText = state.title.uppercase(),
                                subtitleText = state.subtitle.uppercase(),
                                titleStyle = MaterialTheme.typography.titleMedium,
                                titleColor = cyberpunkChrome.headerTitle,
                                titleFontWeight = FontWeight.Bold,
                                titleLetterSpacing = state.layout.headerLetterSpacing.sp,
                                subtitleColor = cyberpunkChrome.headerSubtitle,
                                collapseToSingleLine = collapseHeader,
                            )
                            if (showCompactTopBarTelemetry) {
                                CyberpunkCompactTopBarTelemetryTicker(
                                    state = state,
                                    allowStackedLayout = effectiveFontScale > 1f,
                                )
                            }
                        }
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
                    val cyberpunkBarHorizontalPadding = (spacingUnit * 0.4f).coerceIn(4.dp, 6.dp)
                    val cyberpunkInterTabSpacing = (listSpacing * 0.5f).coerceIn(2.dp, 6.dp)
                    val cyberpunkTabHorizontalPadding = 2.dp
                    val cyberpunkTabLabelStyle = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold)
                    AdaptiveCompactNavBar(
                        items = state.navLayout.compactItems,
                        selectedItem = state.navLayout.compactSelectionFor(state.selectedDestination),
                        contentPadding = PaddingValues(
                            horizontal = cyberpunkBarHorizontalPadding,
                            vertical = (spacingUnit * 0.4f).coerceIn(
                                LocalLinkpointDensity.current.microSpacing,
                                LocalLinkpointDensity.current.compactSpacing,
                            ),
                        ),
                        horizontalArrangement = Arrangement.spacedBy(cyberpunkInterTabSpacing),
                        scrollHorizontalArrangement = Arrangement.spacedBy(cyberpunkInterTabSpacing),
                        overflowFadeColor = cs.surfaceContainerLowest,
                        overflowLabelStyle = cyberpunkTabLabelStyle,
                        overflowLabelCasing = ShellTabLabelCasing.UPPERCASE,
                        overflowTabHorizontalPadding = cyberpunkTabHorizontalPadding,
                    ) { dest, itemModifier, isScrollable ->
                        val active = state.navLayout.compactSelectionFor(state.selectedDestination) == dest
                        ShellTabSurface(
                            selected = active,
                            shape = navShape,
                            color = if (active) cyberpunkChrome.activeTabContainer else cs.surfaceContainer,
                            contentColor = if (active) cyberpunkChrome.activeTabContent else cyberpunkChrome.inactiveTabLabel,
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
                                    vertical = LocalLinkpointDensity.current.compactSpacing,
                                    horizontal = if (isScrollable) LocalLinkpointDensity.current.listSpacing else cyberpunkTabHorizontalPadding,
                                ),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center,
                            ) {
                                ShellBadgedTabIcon(
                                    destination = dest,
                                    badgeCount = state.badgeCount(dest),
                                    tint = if (active) cyberpunkChrome.activeTabContent else cyberpunkChrome.inactiveTabIcon,
                                    iconSize = 18.dp,
                                    active = active,
                                    activeTabContainerColor = cyberpunkChrome.activeTabContainer,
                                )
                                Text(
                                    text = localizedTabLabel(dest, ShellTabLabelCasing.UPPERCASE),
                                    style = cyberpunkTabLabelStyle,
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
private fun CyberpunkTelemetryPauseToggleButton(
    isPaused: Boolean,
    onToggle: () -> Unit,
    containerColor: Color,
    borderColor: Color,
    activeTint: Color,
    inactiveTint: Color,
    testTag: String,
    modifier: Modifier = Modifier,
) {
    val look = LocalLinkpointLook.current
    val density = LocalLinkpointDensity.current
    val contentDesc = stringResource(
        if (isPaused) {
            UiComponentsR.string.telemetry_resume_live_cd
        } else {
            UiComponentsR.string.telemetry_pause_live_cd
        },
    )
    val stateDesc = stringResource(
        if (isPaused) {
            UiComponentsR.string.telemetry_state_paused
        } else {
            UiComponentsR.string.telemetry_state_live
        },
    )
    ThemedClickableSurface(
        onClick = onToggle,
        enabled = true,
        role = ThemedSurfaceRole.TILE,
        shape = look.buttonShape,
        color = containerColor,
        borderColor = borderColor,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        contentPadding = PaddingValues(density.microSpacing),
        modifier = modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .testTag(testTag)
            .semantics {
                role = Role.Button
                contentDescription = contentDesc
                toggleableState = ToggleableState(isPaused)
                stateDescription = stateDesc
            },
    ) {
        Box(
            modifier = Modifier.defaultMinSize(minWidth = 40.dp, minHeight = 40.dp),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = if (isPaused) LinkpointIcons.Media.Play else LinkpointIcons.Media.Pause,
                contentDescription = null,
                tint = if (isPaused) activeTint else inactiveTint,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun CyberpunkCompactTopBarTelemetryTicker(
    state: ShellChromeState,
    allowStackedLayout: Boolean,
) {
    val cs = MaterialTheme.colorScheme
    val extra = LocalLinkpoint.current
    val density = LocalLinkpointDensity.current
    val telemetryPause = LocalTelemetryPauseController.current
    val isPaused = telemetryPause.isPaused
    val display = formatCyberpunkRailTelemetry(state.telemetry)
    val telemetryDescription = formatCyberpunkRailTelemetryContentDescription(
        telemetry = state.telemetry,
        paused = isPaused,
    )
    val containerColor = cs.surfaceContainerLow
    val borderColor = ColorContrast.ensureMinContrast(
        cs.primary,
        containerColor,
        state.look.chromeFloor,
    )
    val fpsColor = ColorContrast.ensureMinContrast(
        cs.primary,
        containerColor,
        state.look.textFloor,
    )
    val rawStatusColor = when {
        display.isHealthy -> extra.ok
        display.isDegraded -> cs.error
        else -> cs.secondary
    }
    val statusColor = ColorContrast.ensureMinContrast(
        rawStatusColor,
        containerColor,
        state.look.textFloor,
    )
    val regionColor = ColorContrast.ensureMinContrast(
        cs.onSurfaceVariant,
        containerColor,
        state.look.textFloor,
    )
    val monoStyle = MaterialTheme.typography.labelSmall.copy(
        fontFamily = state.look.monoFontFamily,
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                start = density.screenPadding,
                end = density.screenPadding,
                bottom = density.microSpacing,
            ),
        horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val readoutModifier = Modifier
            .weight(1f)
            .testTag("shell_cyberpunk_topbar_telemetry")
            .clearAndSetSemantics { contentDescription = telemetryDescription }

        if (allowStackedLayout) {
            Column(
                modifier = readoutModifier,
                verticalArrangement = Arrangement.spacedBy(density.microSpacing),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = display.fpsLabel,
                        style = monoStyle,
                        color = fpsColor,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("shell_cyberpunk_topbar_telemetry_fps"),
                    )
                    Text(
                        text = display.statusLabel,
                        style = monoStyle,
                        color = statusColor,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        softWrap = true,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .testTag("shell_cyberpunk_topbar_telemetry_status"),
                    )
                }
                Text(
                    text = display.regionLabel,
                    style = monoStyle,
                    color = regionColor,
                    textAlign = TextAlign.Start,
                    maxLines = 2,
                    softWrap = true,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("shell_cyberpunk_topbar_telemetry_region"),
                )
            }
        } else {
            Row(
                modifier = readoutModifier,
                horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = display.fpsLabel,
                    style = monoStyle,
                    color = fpsColor,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("shell_cyberpunk_topbar_telemetry_fps"),
                )
                Text(
                    text = display.statusLabel,
                    style = monoStyle,
                    color = statusColor,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("shell_cyberpunk_topbar_telemetry_status"),
                )
                Text(
                    text = display.regionLabel,
                    style = monoStyle,
                    color = regionColor,
                    textAlign = TextAlign.End,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("shell_cyberpunk_topbar_telemetry_region"),
                )
            }
        }
        if (isPaused) {
            TelemetryPausedBadge(
                compact = true,
                modifier = Modifier.testTag("shell_cyberpunk_topbar_telemetry_paused_badge"),
            )
        }
        CyberpunkTelemetryPauseToggleButton(
            isPaused = isPaused,
            onToggle = { telemetryPause.toggle() },
            containerColor = containerColor,
            borderColor = borderColor,
            activeTint = fpsColor,
            inactiveTint = regionColor,
            testTag = "shell_cyberpunk_topbar_telemetry_pause_toggle",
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
    val density = LocalLinkpointDensity.current
    val telemetryPause = LocalTelemetryPauseController.current
    val isPaused = telemetryPause.isPaused
    val display = formatCyberpunkRailTelemetry(state.telemetry)
    val telemetryDescription = formatCyberpunkRailTelemetryContentDescription(
        telemetry = state.telemetry,
        paused = isPaused,
    )
    val containerColor = cs.surfaceContainer
    val borderColor = ColorContrast.ensureMinContrast(
        cs.primary,
        containerColor,
        state.look.chromeFloor,
    )
    val fpsColor = ColorContrast.ensureMinContrast(
        cs.primary,
        containerColor,
        state.look.textFloor,
    )
    val rawStatusColor = when {
        display.isHealthy -> extra.ok
        display.isDegraded -> cs.error
        else -> cs.secondary
    }
    val statusColor = ColorContrast.ensureMinContrast(
        rawStatusColor,
        containerColor,
        state.look.textFloor,
    )
    val regionColor = ColorContrast.ensureMinContrast(
        cs.onSurfaceVariant,
        containerColor,
        state.look.textFloor,
    )
    val monoStyle = MaterialTheme.typography.labelSmall.copy(
        fontFamily = state.look.monoFontFamily,
    )

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(density.microSpacing),
    ) {
        ThemedSurface(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("shell_cyberpunk_rail_telemetry")
                .clearAndSetSemantics { contentDescription = telemetryDescription },
            shape = state.look.cardShape,
            containerColor = containerColor,
            borderColor = borderColor,
            contentPadding = PaddingValues(
                horizontal = density.microSpacing,
                vertical = density.compactSpacing,
            ),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(CYBERPUNK_RAIL_TELEMETRY_BAR_HEIGHT)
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
        if (isPaused) {
            TelemetryPausedBadge(
                compact = true,
                modifier = Modifier.testTag("shell_cyberpunk_rail_telemetry_paused_badge"),
            )
        }
        CyberpunkTelemetryPauseToggleButton(
            isPaused = isPaused,
            onToggle = { telemetryPause.toggle() },
            containerColor = containerColor,
            borderColor = borderColor,
            activeTint = fpsColor,
            inactiveTint = regionColor,
            testTag = "shell_cyberpunk_rail_telemetry_pause_toggle",
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
