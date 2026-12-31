package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.RetroBevelPolarity
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.audioClickable
import app.linkpoint.viewer.ui.components.linkpointBringIntoViewOnFocus
import app.linkpoint.viewer.ui.components.rememberRetroBevelPolarity
import app.linkpoint.viewer.ui.components.resolveSharpBevelFrameInset
import app.linkpoint.viewer.ui.components.resolveWin95TitlebarGradientColors
import app.linkpoint.viewer.ui.components.retroBevelChrome
import app.linkpoint.viewer.ui.components.sharpBevelFrameInset
import app.linkpoint.viewer.ui.components.themedInteractiveState

internal const val WIN95_LARGE_FONT_COMPACT_HEADER_THRESHOLD: Float = 1.5f
internal val WIN95_SINGLE_LINE_HEADER_RESERVED_LEADING_WIDTH_DP: Dp = 120.dp
internal val WIN95_MENU_BAR_MIN_RESERVED_LEADING_WIDTH_DP: Dp = 204.dp

/**
 * Returns `true` when [Win95ClassicShell]'s two-row portrait header should compact its titlebar
 * (hiding the subtitle and tightening vertical padding) to preserve vertical viewport space at
 * large font scales (`>= 1.5x`) while keeping all four 48dp menu triggers unobstructed.
 */
internal fun shouldCompactWin95TwoRowHeader(
    effectiveFontScale: Float,
    isWide: Boolean,
): Boolean = !isWide && effectiveFontScale.isFinite() && effectiveFontScale >= WIN95_LARGE_FONT_COMPACT_HEADER_THRESHOLD

/**
 * 14. Windows 95 / 98 Classic: authentic chiseled 3D beveled desktop window frame,
 * vibrant royal titlebar, and iconic bottom Start taskbar with sunken active window tabs.
 */
@Composable
internal fun Win95ClassicShell(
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
    val chromeElevation = resolveShellChromeElevation(state.look.shadowPolicy, state.look.cardElevation)
    val compactPolicy = rememberShellCompactHeightPolicy(state)
    val showCompactRail = compactPolicy.isCompactHeight && compactPolicy.useStartRail
    val sharpBevelInset = resolveSharpBevelFrameInset(
        look = state.look,
        layout = state.layout,
    )

    Row(
        modifier = Modifier
            .fillMaxSize()
            .background(cs.surface)
            .testTag("shell_win95_root"),
    ) {
        if (showCompactRail) {
            val railBaseGap = (panelGap * 0.5f).coerceIn(2.dp, 6.dp)
            val railDividerThickness = resolveShellRuleWidth(state.layout.borderWidth, fallback = 1.dp)
            val railBudget = resolveShellRailChromeBudget(
                baseGap = railBaseGap,
                mergeHeaderIntoRail = compactPolicy.mergeHeaderIntoRail,
                dividerThickness = railDividerThickness,
            )
            ScrollableShellRail(
                baseWidth = resolvePackRailBaseWidth(packGeometry),
                modifier = Modifier
                    .fillMaxHeight()
                    .background(cs.surface)
                    .shadow(chromeElevation, RectangleShape)
                    .retroBevelChrome(look = state.look, polarity = RetroBevelPolarity.RAISED)
                    .testTag("shell_win95_compact_rail"),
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
                    ThemedHorizontalDivider(thickness = railDividerThickness)
                }
                val isCompressed = fitMetrics.compressionPass > 0
                state.navLayout.wideItems.forEach { dest ->
                    val active = state.isWideDestinationActive(dest)
                    val tabInteractionSource = remember(dest) { MutableInteractionSource() }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minWidth = 48.dp)
                            .railItemModifier(selected = active, destination = dest)
                            .clip(navShape)
                            .background(if (active) cs.surfaceContainerHigh else cs.surface)
                            .shellTabSelectable(
                                selected = active,
                                shape = navShape,
                                onClick = { state.onSelectDestination(dest) },
                                interactionSource = tabInteractionSource,
                            )
                            .retroBevelChrome(
                                look = state.look,
                                polarity = rememberRetroBevelPolarity(
                                    look = state.look,
                                    interactionSource = tabInteractionSource,
                                    selectedOrChecked = active,
                                ),
                            )
                            .shellChatDropTarget(state, dest, navShape)
                            .padding(horizontal = LocalLinkpointDensity.current.compactSpacing, vertical = if (isCompressed) 2.dp else LocalLinkpointDensity.current.compactSpacing)
                            .testTag("nav_tab_${dest.testTagKey}"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                    ) {
                        ShellBadgedTabIcon(
                            destination = dest,
                            badgeCount = state.badgeCount(dest),
                            tint = if (active) cs.primary else cs.onSurface,
                            iconSize = 16.dp,
                            active = active,
                        )
                        Text(
                            text = localizedTabLabel(dest, useRailLabel = true),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                            color = cs.onSurface,
                            softWrap = true,
                            maxLines = if (isCompressed) 1 else 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                    }
                }
            }
        }

        ShellScaffoldFrame(
            state = state,
            modifier = Modifier.weight(1f),
            containerColor = cs.background,
            hideBottomBarOnWide = false,
            hideBottomBarOnIme = true,
            hideTopBarWhenHeaderMerged = true,
            consumeStartInsetForRail = showCompactRail,
            topBar = {
                ShellTopBarFrame(
                    host = state.host,
                    modifier = Modifier
                        .background(cs.surface)
                        .retroBevelChrome(look = state.look, polarity = RetroBevelPolarity.RAISED)
                        .testTag("shell_win95_top_bar"),
                ) {
                    val titlebarColors = resolveWin95TitlebarGradientColors(
                        colorScheme = cs,
                        highContrast = state.look.highContrast,
                    )
                    if (compactPolicy.collapseHeaderToSingleLine) {
                        CompositionLocalProvider(LocalContentColor provides titlebarColors.content) {
                            ShellHeaderRow(
                                state = state,
                                titleText = stringResource(R.string.shell_classic_app_linkpoint, state.title),
                                titleStyle = MaterialTheme.typography.titleSmall,
                                titleFontWeight = FontWeight.Bold,
                                titleColor = titlebarColors.content,
                                leadingContent = {
                                    Box(
                                        modifier = Modifier
                                            .padding(end = LocalLinkpointDensity.current.compactSpacing)
                                            .size(18.dp)
                                            .background(cs.surface)
                                            .retroBevelChrome(look = state.look, polarity = RetroBevelPolarity.RAISED, doubleBevel = false)
                                            .testTag("shell_win95_titlebar_icon"),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(state.selectedDestination.icon, null, Modifier.size(12.dp), tint = cs.primary)
                                    }
                                },
                                trailingActions = {
                                    Row(
                                        modifier = Modifier
                                            .testTag("shell_win95_compact_action_tray")
                                            .background(cs.surface)
                                            .retroBevelChrome(look = state.look, polarity = RetroBevelPolarity.RAISED)
                                            .padding(horizontal = 2.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        CompositionLocalProvider(LocalContentColor provides cs.onSurface) {
                                            HeaderActionIcons(
                                                state = state,
                                                reservedLeadingWidthDp = WIN95_SINGLE_LINE_HEADER_RESERVED_LEADING_WIDTH_DP,
                                            )
                                        }
                                    }
                                },
                                modifier = Modifier
                                    .sharpBevelFrameInset(look = state.look, layout = state.layout)
                                    .background(Brush.horizontalGradient(listOf(titlebarColors.start, titlebarColors.end)))
                                    .padding(start = LocalLinkpointDensity.current.textButtonHorizontalPadding, end = LocalLinkpointDensity.current.microSpacing),
                            )
                        }
                    } else {
                        val compactLargeFontHeader = shouldCompactWin95TwoRowHeader(
                            effectiveFontScale = currentEffectiveFontScale(),
                            isWide = state.isWide,
                        )
                        val menuBarItemSpacing = (panelGap * 0.5f).coerceIn(2.dp, 6.dp)
                        val menuBarExtraHorizontalPadding = if (state.isWide) {
                            LocalLinkpointDensity.current.compactSpacing
                        } else {
                            0.dp
                        }
                        val menuBarReservedLeadingWidthDp = maxOf(
                            WIN95_MENU_BAR_MIN_RESERVED_LEADING_WIDTH_DP,
                            48.dp * Win95MenuSection.entries.size +
                                menuBarItemSpacing * (Win95MenuSection.entries.size - 1) +
                                (menuBarExtraHorizontalPadding + sharpBevelInset) * 2,
                        )
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .sharpBevelFrameInset(look = state.look, layout = state.layout)
                                .then(
                                    if (compactLargeFontHeader) {
                                        Modifier
                                    } else {
                                        Modifier.heightIn(min = packGeometry.toolbarHeightDp.dp)
                                    },
                                ),
                        ) {
                            // Iconic Win95 vibrant titlebar delegated to ShellHeaderRow for subscreen parity
                            CompositionLocalProvider(LocalContentColor provides titlebarColors.content) {
                                ShellHeaderRow(
                                    state = state,
                                    titleText = stringResource(R.string.shell_classic_app_linkpoint, state.title),
                                    titleStyle = if (compactLargeFontHeader) {
                                        MaterialTheme.typography.labelSmall
                                    } else {
                                        MaterialTheme.typography.titleSmall
                                    },
                                    titleFontWeight = FontWeight.Bold,
                                    titleColor = titlebarColors.content,
                                    subtitleColor = titlebarColors.content,
                                    showInlineSubtitle = !compactLargeFontHeader,
                                    minHeight = 0.dp,
                                    collapseToSingleLine = false,
                                    leadingContent = {
                                        Box(
                                            modifier = Modifier
                                                .padding(end = LocalLinkpointDensity.current.compactSpacing)
                                                .size(18.dp)
                                                .background(cs.surface)
                                                .retroBevelChrome(look = state.look, polarity = RetroBevelPolarity.RAISED, doubleBevel = false)
                                                .testTag("shell_win95_titlebar_icon"),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Icon(state.selectedDestination.icon, null, Modifier.size(12.dp), tint = cs.primary)
                                        }
                                    },
                                    trailingActions = {},
                                    modifier = Modifier
                                        .background(Brush.horizontalGradient(listOf(titlebarColors.start, titlebarColors.end)))
                                        .padding(
                                            start = LocalLinkpointDensity.current.textButtonHorizontalPadding,
                                            end = LocalLinkpointDensity.current.microSpacing,
                                            top = if (compactLargeFontHeader) 1.dp else 3.dp,
                                            bottom = if (compactLargeFontHeader) 1.dp else 3.dp,
                                        ),
                                )
                            }
                            // Classic beveled interactive menu bar strip directly beneath titlebar
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(cs.surface)
                                    .padding(vertical = if (compactLargeFontHeader) 1.dp else 2.dp)
                                    .then(
                                        if (menuBarExtraHorizontalPadding > 0.dp) {
                                            Modifier.padding(horizontal = menuBarExtraHorizontalPadding)
                                        } else {
                                            Modifier
                                        },
                                    ),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Win95MenuBarStrip(
                                    state = state,
                                    itemSpacing = menuBarItemSpacing,
                                    modifier = Modifier.weight(1f),
                                )
                                HeaderActionIcons(
                                    state = state,
                                    reservedLeadingWidthDp = menuBarReservedLeadingWidthDp,
                                )
                            }
                        }
                    }
                }
            },
            bottomBar = if (showCompactRail) {
                null
            } else {
                {
                    ShellBottomBarContainer(
                        minHeight = dockBarHeight,
                        color = cs.surface,
                        border = null,
                        tonalElevation = chromeElevation,
                        shadowElevation = chromeElevation,
                        containerModifier = Modifier.retroBevelChrome(look = state.look, polarity = RetroBevelPolarity.RAISED),
                        modifier = Modifier.testTag("shell_win95_taskbar"),
                    ) {
                        val taskbarItems =
                            (if (state.isWide) state.navLayout.wideItems else state.navLayout.compactItems)
                                .filterNot { it == NavDestination.MORE }
                        val selectedTaskbarItem =
                            if (state.isWide) {
                                state.navLayout.wideSelectionFor(state.selectedDestination)
                            } else {
                                state.navLayout.compactSelectionFor(state.selectedDestination)
                            }
                        val win95Density = LocalDensity.current
                        val win95StartLabel = stringResource(R.string.shell_classic_start)
                        val win95TabLabelStyle = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold)
                        val win95StartTextMeasurer = rememberTextMeasurer()
                        val win95StartTextWidthPx = remember(win95StartLabel, win95TabLabelStyle, win95StartTextMeasurer) {
                            win95StartTextMeasurer.measure(
                                text = win95StartLabel,
                                style = win95TabLabelStyle,
                                maxLines = 1,
                                softWrap = false,
                            ).size.width
                        }
                        val startBadgeCount = state.badgeCount(NavDestination.MORE)
                        val startBadgeLabel = formatShellBadgeCount(startBadgeCount)
                        val startBadgeExtraWidthDp = if (startBadgeLabel != null) {
                            val badgeTextWidthPx = remember(startBadgeLabel, win95TabLabelStyle, win95StartTextMeasurer) {
                                win95StartTextMeasurer.measure(
                                    text = startBadgeLabel,
                                    style = win95TabLabelStyle,
                                    maxLines = 1,
                                    softWrap = false,
                                ).size.width
                            }
                            val badgePillWidthDp = (
                                with(win95Density) { badgeTextWidthPx.toDp() } +
                                    LocalLinkpointDensity.current.microSpacing * 2
                                ).coerceAtLeast(16.dp)
                            badgePillWidthDp + LocalLinkpointLook.current.densityTokens.microSpacing
                        } else {
                            0.dp
                        }
                        val win95StartReservedWidthDp = (
                            with(win95Density) { win95StartTextWidthPx.toDp() } +
                                14.dp +
                                LocalLinkpointLook.current.densityTokens.microSpacing +
                                LocalLinkpointDensity.current.compactSpacing * 2 +
                                4.dp +
                                startBadgeExtraWidthDp
                            ).coerceAtLeast(48.dp)
                        AdaptiveCompactNavBar(
                            items = taskbarItems,
                            selectedItem = selectedTaskbarItem,
                            forceScroll = state.isWide,
                            contentPadding = PaddingValues(
                                horizontal = maxOf(
                                    sharpBevelInset,
                                    (spacingUnit * 0.4f).coerceIn(LocalLinkpointDensity.current.microSpacing, LocalLinkpointDensity.current.compactSpacing),
                                ),
                                vertical = maxOf(
                                    sharpBevelInset,
                                    (spacingUnit * 0.4f).coerceIn(LocalLinkpointDensity.current.microSpacing, LocalLinkpointDensity.current.compactSpacing),
                                ),
                            ),
                            horizontalArrangement = Arrangement.spacedBy((listSpacing * 0.4f).coerceIn(2.dp, 4.dp)),
                            scrollHorizontalArrangement = Arrangement.spacedBy((listSpacing * 0.4f).coerceIn(2.dp, 4.dp)),
                            verticalAlignment = Alignment.CenterVertically,
                            overflowLabelStyle = win95TabLabelStyle,
                            leadingReservedWidthDp = win95StartReservedWidthDp,
                            leadingContent = {
                                // Classic Start button opening More hub
                                val startSelected =
                                    if (state.isWide) {
                                        state.isWideDestinationActive(NavDestination.MORE)
                                    } else {
                                        state.navLayout.compactSelectionFor(state.selectedDestination) == NavDestination.MORE
                                    }
                                val startInteractionSource = remember { MutableInteractionSource() }
                                val startBevelPolarity = rememberRetroBevelPolarity(
                                    look = state.look,
                                    interactionSource = startInteractionSource,
                                    selectedOrChecked = startSelected,
                                )
                                Row(
                                    modifier = Modifier
                                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                        .clip(navShape)
                                        .background(cs.surface)
                                        .shellTabFocusRing(startInteractionSource, navShape)
                                        .retroBevelChrome(look = state.look, polarity = startBevelPolarity)
                                        .semantics { selected = startSelected }
                                        .themedInteractiveState(
                                            interactionSource = startInteractionSource,
                                            enabled = true,
                                            shape = navShape,
                                            pointerIcon = PointerIcon.Hand,
                                            drawBorder = false,
                                        )
                                        .audioClickable(
                                            interactionSource = startInteractionSource,
                                            indication = ripple(),
                                            role = Role.Button,
                                            sound = null,
                                        ) { state.onSelectDestination(NavDestination.MORE) }
                                        .padding(horizontal = LocalLinkpointDensity.current.compactSpacing, vertical = LocalLinkpointDensity.current.microSpacing)
                                        .testTag("win95_start_button"),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                                ) {
                                    Icon(
                                        imageVector = LinkpointIcons.Nav.TilesGrid,
                                        contentDescription = null,
                                        tint = cs.primary,
                                        modifier = Modifier.size(14.dp),
                                    )
                                    Text(
                                        text = stringResource(R.string.shell_classic_start),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = cs.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    ShellTabBadge(
                                        count = startBadgeCount,
                                        destination = NavDestination.MORE,
                                        active = startSelected,
                                    )
                                }
                            },
                        ) { dest, itemModifier, isScrollable ->
                            val active =
                                if (state.isWide) {
                                    state.isWideDestinationActive(dest)
                                } else {
                                    state.navLayout.compactSelectionFor(state.selectedDestination) == dest
                                }
                            val tabInteractionSource = remember(dest) { MutableInteractionSource() }
                            val tabModifier = itemModifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .clip(navShape)
                                .background(if (active) cs.surfaceContainerHigh else cs.surface)
                                .shellTabSelectable(
                                    selected = active,
                                    shape = navShape,
                                    onClick = { state.onSelectDestination(dest) },
                                    interactionSource = tabInteractionSource,
                                )
                                .retroBevelChrome(
                                    look = state.look,
                                    polarity = rememberRetroBevelPolarity(
                                        look = state.look,
                                        interactionSource = tabInteractionSource,
                                        selectedOrChecked = active,
                                    ),
                                )
                                .shellChatDropTarget(state, dest, navShape)
                                .padding(horizontal = if (isScrollable) LocalLinkpointDensity.current.listSpacing else 2.dp, vertical = LocalLinkpointDensity.current.microSpacing)
                                .testTag("nav_tab_${dest.testTagKey}")
                            if (state.isWide) {
                                Row(
                                    modifier = tabModifier.railTabFullLabelSemantics(destination = dest),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                                ) {
                                    ShellBadgedTabIcon(
                                        destination = dest,
                                        badgeCount = state.badgeCount(dest),
                                        tint = if (active) cs.primary else cs.onSurface,
                                        iconSize = 16.dp,
                                        active = active,
                                    )
                                    Text(
                                        text = localizedTabLabel(dest, useRailLabel = true),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                                        color = cs.onSurface,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = if (isScrollable) TextOverflow.Clip else TextOverflow.Ellipsis,
                                    )
                                }
                            } else {
                                Column(
                                    modifier = tabModifier,
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.Center,
                                ) {
                                    ShellBadgedTabIcon(
                                        destination = dest,
                                        badgeCount = state.badgeCount(dest),
                                        tint = if (active) cs.primary else cs.onSurface,
                                        iconSize = 16.dp,
                                        active = active,
                                    )
                                    Text(
                                        text = localizedTabLabel(dest),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                                        color = cs.onSurface,
                                        maxLines = 1,
                                        softWrap = !isScrollable,
                                        overflow = if (isScrollable) TextOverflow.Clip else TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            },
            content = content,
        )
    }
}

private enum class Win95MenuSection(
    val testTagKey: String,
    @param:androidx.annotation.StringRes val labelRes: Int,
) {
    FILE("file", R.string.shell_classic_menu_file),
    VIEW("view", R.string.shell_classic_menu_view),
    WORLD("world", R.string.shell_classic_menu_world),
    HELP("help", R.string.shell_classic_menu_help),
}

@Composable
private fun Win95MenuBarStrip(
    state: ShellChromeState,
    itemSpacing: androidx.compose.ui.unit.Dp,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    var openMenu by remember { mutableStateOf<Win95MenuSection?>(null) }

    Row(
        modifier = modifier
            .horizontalScroll(rememberScrollState())
            .testTag("win95_menu_bar"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(itemSpacing),
    ) {
        Win95MenuSection.entries.forEach { section ->
            val expanded = openMenu == section
            val interactionSource = remember { MutableInteractionSource() }
            val label = stringResource(section.labelRes)
            Box {
                app.linkpoint.viewer.ui.components.DesktopMenuBarTrigger(
                    label = label,
                    expanded = expanded,
                    onClick = { openMenu = if (expanded) null else section },
                    emphasized = expanded,
                    minWidth = 48.dp,
                    minHeight = 48.dp,
                    shape = RectangleShape,
                    containerColor = if (expanded) cs.surfaceContainerHigh else cs.surface,
                    contentColor = cs.onSurface,
                    contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = LocalLinkpointDensity.current.microSpacing),
                    frameModifier = Modifier.retroBevelChrome(
                        look = state.look,
                        polarity = rememberRetroBevelPolarity(
                            look = state.look,
                            interactionSource = interactionSource,
                            selectedOrChecked = expanded,
                        ),
                    ),
                    interactionSource = interactionSource,
                    labelStyle = MaterialTheme.typography.labelSmall,
                    modifier = Modifier
                        .linkpointBringIntoViewOnFocus()
                        .testTag("win95_menu_${section.testTagKey}"),
                )

                ThemedDropdownMenu(
                    expanded = expanded,
                    onDismissRequest = { openMenu = null },
                    shape = RectangleShape,
                    containerColor = cs.surface,
                    modifier = Modifier.testTag("win95_menu_${section.testTagKey}_dropdown"),
                ) {
                    when (section) {
                        Win95MenuSection.FILE -> {
                            ThemedDropdownMenuItem(
                                text = { Text(stringResource(R.string.shell_classic_menu_balance)) },
                                onClick = {
                                    openMenu = null
                                    state.onOpenBalance()
                                },
                                modifier = Modifier.testTag("win95_menu_item_balance"),
                            )
                            ThemedDropdownMenuItem(
                                text = { Text(stringResource(R.string.shell_root_my_profile)) },
                                onClick = {
                                    openMenu = null
                                    state.onOpenMyProfile()
                                },
                                modifier = Modifier.testTag("win95_menu_item_profile"),
                            )
                            ThemedDropdownMenuItem(
                                text = { Text(stringResource(R.string.shell_root_log_out)) },
                                onClick = {
                                    openMenu = null
                                    state.onLogout()
                                },
                                modifier = Modifier.testTag("win95_menu_item_logout"),
                            )
                        }

                        Win95MenuSection.VIEW -> {
                            ThemedDropdownMenuItem(
                                text = { Text(stringResource(R.string.settings_panel_category_appearance)) },
                                onClick = {
                                    openMenu = null
                                    state.onOpenAppearance()
                                },
                                modifier = Modifier.testTag("win95_menu_item_appearance"),
                            )
                            ThemedDropdownMenuItem(
                                text = { Text(stringResource(R.string.tab_chat)) },
                                selected = state.isDestinationActive(NavDestination.CHAT),
                                playInteractionSound = false,
                                onClick = {
                                    openMenu = null
                                    state.onSelectDestination(NavDestination.CHAT)
                                },
                                modifier = Modifier.testTag("win95_menu_item_chat"),
                            )
                            ThemedDropdownMenuItem(
                                text = { Text(stringResource(R.string.tab_inventory)) },
                                selected = state.isDestinationActive(NavDestination.INVENTORY),
                                playInteractionSound = false,
                                onClick = {
                                    openMenu = null
                                    state.onSelectDestination(NavDestination.INVENTORY)
                                },
                                modifier = Modifier.testTag("win95_menu_item_inventory"),
                            )
                        }

                        Win95MenuSection.WORLD -> {
                            ThemedDropdownMenuItem(
                                text = { Text(stringResource(R.string.tab_world_rail)) },
                                selected = state.isDestinationActive(NavDestination.WORLD),
                                playInteractionSound = false,
                                onClick = {
                                    openMenu = null
                                    state.onSelectDestination(NavDestination.WORLD)
                                },
                                modifier = Modifier.testTag("win95_menu_item_world"),
                            )
                            ThemedDropdownMenuItem(
                                text = { Text(stringResource(R.string.tab_map)) },
                                selected = state.isDestinationActive(NavDestination.MAP),
                                playInteractionSound = false,
                                onClick = {
                                    openMenu = null
                                    state.onSelectDestination(NavDestination.MAP)
                                },
                                modifier = Modifier.testTag("win95_menu_item_map"),
                            )
                            ThemedDropdownMenuItem(
                                text = { Text(stringResource(R.string.tab_radar)) },
                                selected = state.isDestinationActive(NavDestination.RADAR),
                                playInteractionSound = false,
                                onClick = {
                                    openMenu = null
                                    state.onSelectDestination(NavDestination.RADAR)
                                },
                                modifier = Modifier.testTag("win95_menu_item_radar"),
                            )
                            ThemedDropdownMenuItem(
                                text = { Text(stringResource(R.string.tab_friends)) },
                                selected = state.isDestinationActive(NavDestination.FRIENDS),
                                playInteractionSound = false,
                                onClick = {
                                    openMenu = null
                                    state.onSelectDestination(NavDestination.FRIENDS)
                                },
                                modifier = Modifier.testTag("win95_menu_item_friends"),
                            )
                        }

                        Win95MenuSection.HELP -> {
                            ThemedDropdownMenuItem(
                                text = { Text(stringResource(R.string.shell_classic_menu_more_hub)) },
                                selected = state.isDestinationActive(NavDestination.MORE),
                                playInteractionSound = false,
                                onClick = {
                                    openMenu = null
                                    state.onSelectDestination(NavDestination.MORE)
                                },
                                modifier = Modifier.testTag("win95_menu_item_more"),
                            )
                        }
                    }
                }
            }
        }
    }
}
