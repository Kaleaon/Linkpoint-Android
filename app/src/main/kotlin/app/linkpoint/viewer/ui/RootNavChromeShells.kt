package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.opaqueContainerColors
import app.linkpoint.viewer.ui.components.ArtDecoRuleHeaderDivider
import app.linkpoint.viewer.ui.components.LinkpointSnackbarHost
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedVerticalDivider
import app.linkpoint.viewer.ui.components.resolveChromeSurfaceBorder
import app.linkpoint.viewer.ui.components.resolveThemedDividerStyle
import app.linkpoint.viewer.ui.components.themedBorder

/** 1. Polished / Glass: rounded floating pill dock on mobile, sleek edge-docked side rail on wide screens. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PolishedGlassShell(
    state: ShellChromeState,
    content: @Composable () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val glassEnabled = LocalGlassEffectsEnabled.current
    val isFrosted = state.look.surfaceTreatment == SurfaceTreatment.FROSTED && glassEnabled
    val chromeFg = if (isFrosted) state.look.liquidGlassForeground else cs.onSurface
    val chromeSecondaryFg = if (isFrosted) state.look.liquidGlassSecondaryForeground else cs.onSurfaceVariant
    val navShape = state.look.navIndicatorShape
    val spacingUnit = state.layout.spacingUnit
    val packGeometry = state.packGeometry
    val panelGap = packGeometry.panelGapDp.dp
    val dockBarHeight = packGeometry.dockBarHeightDp.dp
    val chromeBorder = state.look.panelBorder
    val chromeRuleWidth = maxOf(resolveShellRuleWidth(state.layout.borderWidth), state.look.controlBorderWidth)
    val chromeElevation = resolveShellChromeElevation(
        shadowPolicy = state.look.shadowPolicy,
        cardElevation = state.look.cardElevation,
        surfaceTreatment = state.look.surfaceTreatment,
        glassEnabled = glassEnabled,
    )
    val compactPolicy = rememberShellCompactHeightPolicy(state)
    val railBaseGap = (panelGap * 0.5f).coerceIn(0.dp, 6.dp)
    val railBudget = resolveCompactDockRailChromeBudget(
        baseGap = railBaseGap,
        mergeHeaderIntoRail = compactPolicy.mergeHeaderIntoRail,
        dividerThickness = chromeRuleWidth,
    )
    val imeVisible = rememberImeVisible()
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val keypadActive = LocalKeypadMode.current.isKeypadActive
    val showSoftKeyBar = keypadActive && !imeVisible
    val showBottomDock = !compactPolicy.hideBottomBar && !imeVisible
    val bookLeadingPaneWidthDp = rememberBookLeadingPaneWidthDp(state.viewportWidthDp)
    val bookDockWidthDp = if (!compactPolicy.useStartRail) bookLeadingPaneWidthDp else null
    val dockAvailableWidthDp = rememberFloatingDockAvailableWidthDp(
        outerHorizontalMarginDp = panelGap,
        bookDockWidthDp = bookDockWidthDp,
        viewportWidthDp = state.viewportWidthDp,
    )
    val forceScrollBookDock = bookDockWidthDp != null && shouldScrollCompactNavBar(
        windowWidthDp = dockAvailableWidthDp,
        fontScale = currentEffectiveFontScale(),
    )
    var bottomDockHeightPx by remember { mutableIntStateOf(0) }
    var startRailWidthPx by remember { mutableIntStateOf(0) }
    val bottomOverlayInsetDp = if (showBottomDock) with(density) { bottomDockHeightPx.toDp() } else 0.dp
    val overlayInsets = remember(bottomOverlayInsetDp) {
        PaddingValues(bottom = bottomOverlayInsetDp)
    }
    val dockFallbackBorder = chromeBorder ?: LocalLinkpointLook.current.borderStroke(
        cs.outlineVariant,
        width = chromeRuleWidth,
    )
    val dockBorder = resolveChromeSurfaceBorder(
        pack = state.layout,
        border = dockFallbackBorder,
        glassEnabled = glassEnabled,
        highContrast = state.look.highContrast,
    )
    Row(Modifier.fillMaxSize().background(cs.background)) {
        if (compactPolicy.useStartRail) {
            DecoratedScrollableShellRail(
                color = cs.surfaceContainer,
                contentColor = chromeFg,
                baseWidth = resolvePackRailBaseWidth(packGeometry),
                applySurfaceTreatment = true,
                modifier = Modifier
                    .onSizeChanged { startRailWidthPx = it.width }
                    .testTag("shell_polished_rail"),
                // guardrail-allow-literal-content-padding: layout pack density clamp bounds
                contentPadding = PaddingValues(
                    horizontal = (spacingUnit * 0.5f).coerceIn(4.dp, 8.dp),
                    vertical = (spacingUnit * 0.75f).coerceIn(6.dp, 10.dp),
                ),
                baseGap = railBaseGap,
                itemCount = state.navLayout.wideItems.size,
                baseItemHeight = 64.dp,
                baseHeaderHeight = railBudget.baseHeaderHeight,
                minHeaderHeight = railBudget.minHeaderHeight,
                extraFixedHeight = railBudget.extraFixedHeight,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                val isCompressed = state.isCompactHeight || fitMetrics.compressionPass > 0
                val itemVerticalPadding = when {
                    isCompressed -> 2.dp
                    fitMetrics.itemHeight < 54.dp -> 4.dp
                    else -> 8.dp
                }
                if (compactPolicy.mergeHeaderIntoRail) {
                    ShellCompactRailHeaderSection(state = state)
                    ThemedHorizontalDivider(
                        thickness = chromeRuleWidth,
                        color = resolveLiquidGlassRailDividerColor(
                            colorScheme = cs,
                            look = state.look,
                            glassEnabled = isFrosted,
                            surfaceColor = cs.surfaceContainer,
                        ),
                        modifier = Modifier.testTag("shell_polished_rail_header_divider"),
                    )
                }
                val activeRailTabColors = cs.opaqueContainerColors(ContainerTone.PRIMARY)
                for (dest in state.navLayout.wideItems) {
                    val active = state.isDestinationActive(dest)
                    val badgeCount = state.badgeCount(dest)
                    val pillBg = if (active) activeRailTabColors.container else Color.Transparent
                    val pillFg = if (active) activeRailTabColors.content else chromeSecondaryFg
                    val itemModifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .defaultMinSize(minWidth = 48.dp)
                        .railItemModifier(selected = active, destination = dest)
                        .clip(navShape)
                        .background(pillBg, navShape)
                        .shellTabSelectable(
                            selected = active,
                            shape = navShape,
                            onClick = { state.onSelectDestination(dest) },
                        )
                        .shellChatDropTarget(state, dest, navShape)
                        .padding(
                            vertical = itemVerticalPadding,
                            horizontal = if (isCompressed) 2.dp else LocalLinkpointDensity.current.microSpacing,
                        )
                        .testTag("nav_tab_${dest.testTagKey}")
                    ShellVerticalRailItemContent(
                        destination = dest,
                        badgeCount = badgeCount,
                        active = active,
                        isCompressed = isCompressed,
                        iconTint = pillFg,
                        labelText = localizedTabLabel(dest, useRailLabel = true),
                        modifier = itemModifier,
                        iconSize = if (isCompressed) 18.dp else 20.dp,
                        labelColor = pillFg,
                        uncompressedVerticalSpacing = 2.dp,
                        useRowWhenCompressed = true,
                    )
                }
            }
            ThemedVerticalDivider(
                thickness = chromeRuleWidth,
                modifier = Modifier.testTag("shell_polished_rail_edge_divider"),
            )
        }
        ShellScaffoldFrame(
            state = state,
            modifier = Modifier.weight(1f),
            containerColor = cs.background,
            showSnackbarHost = false,
            topBar = {
                ShellTopBarFrame(
                    host = state.host,
                    applySurfaceTreatment = true,
                    containerColor = cs.surfaceContainer,
                    contentColor = chromeFg,
                ) {
                    val subscreenHeader = state.subscreenHeader
                    val showTopBarBottomRule = !isFrosted || state.look.highContrast
                    val topBarRuleColor = if (showTopBarBottomRule) {
                        ColorContrast.ensureMinContrastAgainstAll(
                            fg = cs.outlineVariant,
                            backgrounds = listOf(cs.surfaceContainer, cs.background),
                            minRatio = state.look.chromeFloor,
                        )
                    } else {
                        Color.Transparent
                    }
                    ShellHeaderWithBottomRule(
                        overlayRule = compactPolicy.collapseHeaderToSingleLine,
                        rule = {
                            if (showTopBarBottomRule) {
                                ThemedHorizontalDivider(
                                    thickness = chromeRuleWidth,
                                    color = topBarRuleColor,
                                    modifier = Modifier.testTag("shell_polished_top_bar_divider"),
                                )
                            }
                        },
                    ) {
                        ShellHeaderRow(
                            state = state,
                            titleText = subscreenHeader?.title ?: state.title,
                            subtitleText = if (subscreenHeader != null) "" else state.subtitle,
                            titleStyle = MaterialTheme.typography.titleMedium,
                            titleColor = chromeFg,
                            titleLetterSpacing = state.layout.headerLetterSpacing.sp,
                            subtitleStyle = MaterialTheme.typography.labelSmall,
                            subtitleColor = chromeSecondaryFg,
                            leadingContent = if (subscreenHeader != null) {
                                {
                                    ThemedIconButton(
                                        onClick = subscreenHeader.onBack,
                                        modifier = Modifier
                                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                            .testTag("more_back_button"),
                                    ) {
                                        Icon(
                                            LinkpointIcons.Nav.Back,
                                            stringResource(R.string.shell_more_back_cd),
                                        )
                                    }
                                }
                            } else {
                                null
                            },
                            trailingActions = {
                                if (subscreenHeader?.returnToTabLabel != null && subscreenHeader.onReturnToTab != null) {
                                    ThemedChip(
                                        onClick = subscreenHeader.onReturnToTab,
                                        label = { Text(subscreenHeader.returnToTabLabel) },
                                        respectLookChips = true,
                                        modifier = Modifier
                                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                            .testTag("more_return_tab_chip"),
                                    )
                                } else {
                                    HeaderActionIcons(state)
                                }
                            },
                            minHeight = packGeometry.toolbarHeightDp.dp,
                            collapseToSingleLine = rememberShouldCollapseShellHeader(compactPolicy, state),
                            modifier = Modifier.padding(
                                start = if (subscreenHeader != null) LocalLinkpointDensity.current.microSpacing else LocalLinkpointDensity.current.screenPadding,
                                end = LocalLinkpointDensity.current.microSpacing,
                            ),
                        )
                    }
                }
            },
            bottomBar = null,
            bodyWrapper = { pad, body ->
                val bodyPadding = if (showBottomDock && !showSoftKeyBar) {
                    PaddingValues(
                        start = pad.calculateStartPadding(layoutDirection),
                        top = pad.calculateTopPadding(),
                        end = pad.calculateEndPadding(layoutDirection),
                        bottom = 0.dp,
                    )
                } else {
                    pad
                }
                val coveredSafeAreaSides = resolveFloatingChromeCoveredSafeAreaSides(
                    hasBottomOverlayInset = showBottomDock && !showSoftKeyBar && bottomOverlayInsetDp > 0.dp,
                    bottomCoversLeadingPaneOnly = bookDockWidthDp != null,
                )
                val coveredSafeAreaInsets = coveredSafeAreaSides?.let { safeAreaChromeInsets().only(it) }
                val hasFloatingBottomDockPreIme = !compactPolicy.hideBottomBar && !keypadActive
                val effectiveBottomChromeHeightDp = if (hasFloatingBottomDockPreIme) {
                    0.dp
                } else {
                    LocalShellBottomChromeHeightDp.current
                }
                Box(Modifier.keyboardSafeScaffoldBody(bodyPadding)) {
                    CompositionLocalProvider(
                        LocalShellOverlayInsets provides overlayInsets,
                        LocalShellLeadingPaneBottomDock provides (showBottomDock && bookDockWidthDp != null),
                        LocalShellBottomChromeHeightDp provides effectiveBottomChromeHeightDp,
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .then(
                                    if (coveredSafeAreaInsets != null) {
                                        Modifier.consumeWindowInsets(coveredSafeAreaInsets)
                                    } else {
                                        Modifier
                                    },
                                ),
                        ) {
                            body()
                        }
                    }
                    val snackbarBottomOverlayInset = if (showSoftKeyBar) 0.dp else bottomOverlayInsetDp
                    val snackbarBookLeadingPaneWidthDp = if (bookLeadingPaneWidthDp != null && compactPolicy.useStartRail) {
                        (bookLeadingPaneWidthDp - with(density) { startRailWidthPx.toDp() } - chromeRuleWidth).coerceAtLeast(0.dp)
                    } else {
                        bookLeadingPaneWidthDp
                    }
                    val snackbarHorizontalSides = resolveBookLeadingPaneHorizontalSafeAreaSides(
                        bookLeadingPaneClamped = snackbarBookLeadingPaneWidthDp != null,
                        startEdgeCovered = compactPolicy.useStartRail,
                    )
                    val baseSnackbarInsets = safeSnackbarInsets()
                        .only(WindowInsetsSides.Bottom)
                        .union(WindowInsets(bottom = snackbarBottomOverlayInset))
                    val snackbarWindowInsets = if (snackbarHorizontalSides != null) {
                        baseSnackbarInsets.union(safeAreaChromeInsets().only(snackbarHorizontalSides))
                    } else {
                        baseSnackbarInsets
                    }
                    LinkpointSnackbarHost(
                        hostState = state.snack,
                        modifier = bookLeadingPaneOverlayHost(
                            bookLeadingPaneWidthDp = snackbarBookLeadingPaneWidthDp,
                            bookAlignment = Alignment.BottomStart,
                            defaultAlignment = Alignment.BottomCenter,
                        ).then(
                            if (showSoftKeyBar && showBottomDock) {
                                Modifier.padding(bottom = bottomOverlayInsetDp)
                            } else {
                                Modifier
                            },
                        ),
                        windowInsets = snackbarWindowInsets,
                    )
                    if (showBottomDock) {
                        val dockPillRadius = 999.dp
                        val dockPillShape = RoundedCornerShape(dockPillRadius)
                        Box(
                            modifier =
                            Modifier
                                .align(if (bookDockWidthDp != null) Alignment.BottomStart else Alignment.BottomCenter)
                                .then(
                                    if (bookDockWidthDp != null) {
                                        Modifier.widthIn(max = bookDockWidthDp)
                                    } else {
                                        Modifier
                                    },
                                )
                                .fillMaxWidth()
                                .onSizeChanged { bottomDockHeightPx = it.height }
                                .then(
                                    if (bookDockWidthDp != null) {
                                        Modifier.safeAreaChromePadding(WindowInsetsSides.Bottom + WindowInsetsSides.Start)
                                    } else {
                                        Modifier.safeBottomBarPadding()
                                    },
                                )
                                .padding(start = panelGap, end = panelGap, bottom = panelGap),
                        ) {
                            ShellBottomBarContainer(
                                minHeight = dockBarHeight,
                                color = cs.surfaceContainerHigh,
                                contentColor = chromeFg,
                                shape = dockPillShape,
                                cornerRadius = dockPillRadius,
                                border = dockBorder,
                                tonalElevation = chromeElevation,
                                shadowElevation = chromeElevation,
                                applySystemBarPadding = false,
                                applySurfaceTreatment = true,
                                verticalArrangement = Arrangement.Center,
                                clampToBookLeadingPane = false,
                                availableWidthDpOverride = dockAvailableWidthDp,
                                containerModifier = Modifier.testTag("shell_polished_dock"),
                            ) {
                                val activeDockTabColors = cs.opaqueContainerColors(ContainerTone.PRIMARY)
                                AdaptiveCompactNavBar(
                                    items = state.navLayout.compactItems,
                                    selectedItem = state.navLayout.compactSelectionFor(state.selectedDestination),
                                    // guardrail-allow-literal-content-padding: linkpoint-design 4px floating pill dock bar inset
                                    contentPadding = PaddingValues(
                                        horizontal = 4.dp,
                                        vertical = 4.dp,
                                    ),
                                    // guardrail-allow-literal-spacing: linkpoint-design 4px floating pill dock tab gap
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    // guardrail-allow-literal-spacing: linkpoint-design 4px floating pill dock tab gap
                                    scrollHorizontalArrangement = Arrangement.spacedBy(4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    forceScroll = forceScrollBookDock,
                                    overflowFadeColor = cs.surfaceContainerHigh,
                                    overflowChevronInset = 8.dp,
                                    overflowChevronTint = chromeFg,
                                ) { dest, itemModifier, isScrollable ->
                                    val active = state.navLayout.compactSelectionFor(state.selectedDestination) == dest
                                    val badgeCount = state.badgeCount(dest)
                                    val pillBg = if (active) activeDockTabColors.container else Color.Transparent
                                    val pillFg = if (active) activeDockTabColors.content else chromeSecondaryFg
                                    Column(
                                        modifier =
                                        itemModifier
                                            .minimumInteractiveComponentSize()
                                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                            .clip(dockPillShape)
                                            .background(pillBg, dockPillShape)
                                            .shellTabSelectable(
                                                selected = active,
                                                shape = dockPillShape,
                                                onClick = { state.onSelectDestination(dest) },
                                            )
                                            // guardrail-allow-literal-padding: floating pill dock 4dp tab vertical inset
                                            .padding(vertical = 4.dp, horizontal = if (isScrollable) LocalLinkpointDensity.current.listSpacing else 2.dp)
                                            .testTag("nav_tab_${dest.testTagKey}"),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.Center,
                                    ) {
                                        ShellBadgedTabIcon(
                                            destination = dest,
                                            badgeCount = badgeCount,
                                            tint = pillFg,
                                            iconSize = 20.dp,
                                            active = active,
                                        )
                                        Spacer(Modifier.height(2.dp))
                                        Text(
                                            localizedTabLabel(dest),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = pillFg,
                                            maxLines = 1,
                                            softWrap = false,
                                            overflow = if (isScrollable) TextOverflow.Clip else TextOverflow.Ellipsis,
                                        )
                                    }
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

/** 2. Terminal: crisp 1dp wireframe chrome, monospace status readout, `>` active command tabs. */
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
    val chromeRuleWidth = resolveShellRuleWidth(state.layout.borderWidth)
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
                // guardrail-allow-literal-content-padding: layout pack density clamp bounds
                contentPadding = PaddingValues((spacingUnit * 0.5f).coerceIn(4.dp, 8.dp)),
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
                    ThemedHorizontalDivider(thickness = chromeRuleWidth, color = cs.primary.copy(alpha = 0.5f))
                }
                Text(
                    stringResource(R.string.shell_root_nav),
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.primary,
                    modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.compactSpacing, vertical = LocalLinkpointDensity.current.microSpacing),
                )
                val isCompressed = fitMetrics.compressionPass > 0
                for (dest in state.navLayout.wideItems) {
                    val active = state.isDestinationActive(dest)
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
            ThemedVerticalDivider(thickness = chromeRuleWidth, color = cs.primary.copy(alpha = 0.5f))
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
                        rule = { ThemedHorizontalDivider(thickness = chromeRuleWidth, color = cs.primary.copy(alpha = 0.65f)) },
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
                        color = cs.primary.copy(alpha = 0.65f),
                    )
                    val terminalBarHorizontalPadding = (spacingUnit * 0.2f).coerceIn(2.dp, 4.dp)
                    val terminalInterTabSpacing = (listSpacing * 0.25f).coerceIn(2.dp, 4.dp)
                    val terminalTabHorizontalPadding = 2.dp
                    val terminalTabLabelStyle = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.2.sp)
                    val terminalNeedsOverflowScroll = rememberCompactNavBarNeedsOverflowScroll(
                        items = state.navLayout.compactItems,
                        labelStyle = terminalTabLabelStyle,
                        casing = ShellTabLabelCasing.UPPERCASE,
                        barHorizontalPadding = terminalBarHorizontalPadding,
                        interTabSpacing = terminalInterTabSpacing,
                        tabHorizontalPadding = terminalTabHorizontalPadding,
                        activePrefix = ">",
                    )
                    AdaptiveCompactNavBar(
                        items = state.navLayout.compactItems,
                        selectedItem = state.navLayout.compactSelectionFor(state.selectedDestination),
                        contentPadding = PaddingValues(
                            horizontal = terminalBarHorizontalPadding,
                            vertical = (spacingUnit * 0.4f).coerceIn(2.dp, LocalLinkpointDensity.current.compactSpacing),
                        ),
                        horizontalArrangement = Arrangement.spacedBy(terminalInterTabSpacing),
                        scrollHorizontalArrangement = Arrangement.spacedBy(terminalInterTabSpacing),
                        forceScroll = terminalNeedsOverflowScroll,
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
    val compactPhoneMode = !state.isWide
    val compactWorldMode = isMetroCompactWorldMode(state) && !compactPolicy.useStartRail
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
        if (compactPolicy.useStartRail) {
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
                // guardrail-allow-literal-content-padding: layout pack density clamp bounds
                contentPadding = PaddingValues(
                    horizontal = (spacingUnit * 0.85f).coerceIn(8.dp, 12.dp),
                    vertical = (spacingUnit * 0.85f).coerceIn(8.dp, 12.dp),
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
                for (dest in state.navLayout.wideItems) {
                    val active = state.isDestinationActive(dest)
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
                    val ultraCompactMetro = !state.isWide && state.isUltraCompact
                    if (ultraCompactMetro) {
                        ShellHeaderRow(
                            state = state,
                            modifier = Modifier.padding(start = LocalLinkpointDensity.current.screenPadding, end = LocalLinkpointDensity.current.microSpacing, top = 0.dp),
                            titleText = stringResource(R.string.shell_root_linkpoint, state.title.uppercase()),
                            subtitleText = "",
                            titleStyle = MaterialTheme.typography.labelMedium,
                            titleColor = cs.primary,
                            titleFontWeight = FontWeight.Bold,
                            titleLetterSpacing = 1.4.sp,
                            minHeight = 48.dp,
                        )
                    } else if (!compactWorldMode) {
                        // Crisp WP7/Zune uppercase app eyebrow row
                        ShellHeaderRow(
                            state = state,
                            modifier = Modifier.padding(
                                start = LocalLinkpointDensity.current.sectionSpacing,
                                end = LocalLinkpointDensity.current.compactSpacing,
                                top = if (compactPolicy.collapseHeaderToSingleLine || compactPhoneMode) 0.dp else LocalLinkpointDensity.current.compactSpacing,
                            ),
                            titleText = stringResource(R.string.shell_root_linkpoint, state.title.uppercase()),
                            subtitleText = if (compactPhoneMode) "" else state.subtitle.lowercase(),
                            titleStyle = MaterialTheme.typography.labelMedium,
                            titleColor = cs.primary,
                            titleFontWeight = FontWeight.Bold,
                            titleLetterSpacing = 1.4.sp,
                            minHeight = compactHeaderMinHeight,
                        )
                    }
                    if (!compactPolicy.useStartRail && !state.isUltraCompact) {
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
                if (!state.isWide && state.isUltraCompact) {
                    ShellBottomBarContainer(
                        minHeight = 52.dp,
                        color = cs.surfaceContainerLow,
                        border = chromeBorder,
                        verticalArrangement = Arrangement.Center,
                        modifier = Modifier.testTag("shell_metro_appbar"),
                    ) {
                        AdaptiveCompactNavBar(
                            items = state.navLayout.compactItems,
                            selectedItem = state.navLayout.compactSelectionFor(state.selectedDestination),
                            contentPadding = PaddingValues(
                                horizontal = (spacingUnit * 0.4f).coerceIn(LocalLinkpointDensity.current.microSpacing, LocalLinkpointDensity.current.compactSpacing),
                                vertical = 2.dp,
                            ),
                            horizontalArrangement = Arrangement.spacedBy((listSpacing * 0.3f).coerceIn(2.dp, 4.dp)),
                            scrollHorizontalArrangement = Arrangement.spacedBy((listSpacing * 0.3f).coerceIn(2.dp, 4.dp)),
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
                    val overflowActions = metroOverflowMenuActions(
                        state = state,
                        includeHeaderActions = compactWorldMode,
                        pivotItems = pivotItems,
                    )
                    val overflowStateDescription = if (state.selectedDestination !in pivotItems) {
                        localizedTabLabel(state.selectedDestination)
                    } else {
                        null
                    }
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
                        )
                    }
                }
            },
            content = content,
        )
    }
}

internal fun resolveRuleAndRailBaseHeaderHeight(mergeHeaderIntoRail: Boolean): Dp = if (mergeHeaderIntoRail) 104.dp else 56.dp

internal fun resolveRuleAndRailMinHeaderHeight(
    mergeHeaderIntoRail: Boolean,
    fontScale: Float = 1f,
): Dp {
    val safeFontScale = if (fontScale.isFinite()) fontScale.coerceAtLeast(1f) else 1f
    // Compressed header column: 2dp top padding + 2-line labelSmall wordmark (32dp * fontScale)
    // + 2dp spacer + 2dp accent bar + 2dp spacer.
    val compressedWordmarkBlockHeight = 8.dp + 32.dp * safeFontScale
    return if (mergeHeaderIntoRail) {
        SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT + compressedWordmarkBlockHeight
    } else {
        compressedWordmarkBlockHeight
    }
}

/**
 * Resolves a WCAG 2.1 AA non-text contrast (>= 3.0:1) active tab indicator color for
 * [RuleAndRailShell]'s wide left rail bar and compact bottom bar stripe against
 * [primaryContainer].
 *
 * Keeps raw [primary] when it already meets [ColorContrast.WCAG_AA_CHROME] against
 * [primaryContainer], falls back to [onPrimaryContainer] when [primary] fails, and adjusts
 * lightness via [ColorContrast.ensureMinContrast] if neither token passes on a custom theme.
 */
internal fun resolveRuleAndRailActiveTabIndicatorColor(
    primary: Color,
    primaryContainer: Color,
    onPrimaryContainer: Color,
): Color = ColorContrast.bestOnColor(
    container = primaryContainer,
    preferred = primary,
    alternate = onPrimaryContainer,
    minRatio = ColorContrast.WCAG_AA_CHROME,
)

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
    val activeTabIndicatorColor = resolveRuleAndRailActiveTabIndicatorColor(
        primary = cs.primary,
        primaryContainer = cs.primaryContainer,
        onPrimaryContainer = cs.onPrimaryContainer,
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
                fontScale = currentEffectiveFontScale(),
            )
            val ruleRailBaseHeaderHeight = maxOf(
                resolveRuleAndRailBaseHeaderHeight(compactPolicy.mergeHeaderIntoRail),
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
                // guardrail-allow-literal-content-padding: layout pack density clamp bounds
                contentPadding = PaddingValues(vertical = (spacingUnit * 0.5f).coerceIn(4.dp, 10.dp)),
                baseGap = (panelGap * 0.5f).coerceIn(0.dp, 6.dp),
                itemCount = state.navLayout.wideItems.size,
                baseItemHeight = 68.dp,
                baseHeaderHeight = ruleRailBaseHeaderHeight,
                minHeaderHeight = ruleRailMinHeaderHeight,
                horizontalAlignment = Alignment.CenterHorizontally,
                overflowFadeColor = cs.surfaceContainerLow,
            ) {
                val isCompressed = fitMetrics.compressionPass > 0
                val allowCompressedTwoLines = fitMetrics.itemHeight >= 58.dp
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
                            .background(cs.primary),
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
                    minRatio = ColorContrast.WCAG_AA_TEXT,
                )
                for (dest in state.navLayout.wideItems) {
                    val active = state.isDestinationActive(dest)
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
                    if (!compactPolicy.collapseHeaderToSingleLine) {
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
                        overlayRule = compactPolicy.collapseHeaderToSingleLine,
                        rule = {
                            ThemedHorizontalDivider(
                                modifier = Modifier.testTag("shell_rule_rail_bottom_header_divider"),
                                thickness = chromeRuleWidth,
                                color = cs.outlineVariant,
                            )
                        },
                    ) {
                        val headerTitleColor = ColorContrast.ensureMinContrast(
                            fg = cs.primary,
                            bg = cs.surface,
                            minRatio = ColorContrast.WCAG_AA_TEXT,
                        )
                        val showRuleSubtitle = !compactPolicy.collapseHeaderToSingleLine && state.subtitle.isNotBlank()
                        Column(Modifier.fillMaxWidth()) {
                            ShellHeaderRow(
                                state = state,
                                modifier =
                                Modifier
                                    .padding(
                                        start = LocalLinkpointDensity.current.screenPadding,
                                        end = LocalLinkpointDensity.current.microSpacing,
                                        top = if (compactPolicy.collapseHeaderToSingleLine) 0.dp else LocalLinkpointDensity.current.compactSpacing,
                                        bottom = if (compactPolicy.collapseHeaderToSingleLine || showRuleSubtitle) 0.dp else LocalLinkpointDensity.current.compactSpacing,
                                    ).testTag("shell_rule_rail_header_row"),
                                titleText = state.title.uppercase(),
                                subtitleText = "",
                                titleStyle = MaterialTheme.typography.titleSmall,
                                titleColor = headerTitleColor,
                                titleFontWeight = FontWeight.SemiBold,
                                titleLetterSpacing = 0.35.em,
                                titleTextAlign = TextAlign.Center,
                                collapseToSingleLine = compactPolicy.collapseHeaderToSingleLine,
                            )
                            if (showRuleSubtitle) {
                                Text(
                                    text = state.subtitle.uppercase(),
                                    style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.16.em),
                                    color = ColorContrast.ensureMinContrast(
                                        fg = cs.onSurfaceVariant,
                                        bg = cs.surface,
                                        minRatio = ColorContrast.WCAG_AA_TEXT,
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
                        color = cs.primary,
                        style = ThemedDividerStyle.DOUBLE_EDITORIAL,
                    )
                    val barHorizontalPadding = (spacingUnit * 0.25f).coerceIn(0.dp, 4.dp)
                    val activeCompactTabContentColor = ColorContrast.bestOnColor(
                        container = cs.primaryContainer,
                        preferred = cs.onPrimaryContainer,
                        alternate = cs.onSurface,
                        minRatio = ColorContrast.WCAG_AA_TEXT,
                    )
                    val ruleRailTabLabelStyle = MaterialTheme.typography.labelSmall
                    val ruleRailTabHorizontalPadding = 2.dp
                    val ruleRailAvailableWidthDp =
                        state.viewportWidthDp?.takeIf { it > 0.dp }
                            ?: LocalCompactNavBarAvailableWidth.current
                            ?: rememberCompactNavBarAvailableWidthDp()
                    val ruleRailNeedsOverflowScroll = rememberCompactNavBarNeedsOverflowScroll(
                        items = state.navLayout.compactItems,
                        labelStyle = ruleRailTabLabelStyle,
                        casing = ShellTabLabelCasing.UPPERCASE,
                        barHorizontalPadding = barHorizontalPadding,
                        interTabSpacing = 0.dp,
                        tabHorizontalPadding = ruleRailTabHorizontalPadding,
                        availableWidthDp = ruleRailAvailableWidthDp,
                    )
                    AdaptiveCompactNavBar(
                        items = state.navLayout.compactItems,
                        selectedItem = state.navLayout.compactSelectionFor(state.selectedDestination),
                        contentPadding = PaddingValues(
                            start = barHorizontalPadding,
                            top = LocalLinkpointDensity.current.microSpacing.coerceAtLeast(4.dp),
                            end = barHorizontalPadding,
                        ),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        scrollHorizontalArrangement = Arrangement.spacedBy((listSpacing * 0.5f).coerceIn(2.dp, 8.dp)),
                        forceScroll = ruleRailNeedsOverflowScroll,
                        availableWidthDp = ruleRailAvailableWidthDp,
                        overflowFadeColor = cs.surfaceContainerLow,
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

private val PRESS_RAIL_BASE_HEADER_HEIGHT = 32.dp
private val PRESS_RAIL_BASE_EXTRA_FIXED_HEIGHT = 12.dp

/**
 * Resolved vertical chrome budget for [PressEditorialShell]'s start rail.
 *
 * Scales the `Contents` header block for [fontScale] while preserving the unmerged `1.0x` baseline
 * (`32.dp` base, `28.dp` min, `12.dp` extra fixed height). When `mergeHeaderIntoRail` is active,
 * expands the header budget by the `48.dp` compact rail overflow trigger plus the merged divider
 * and two extra `Column` gaps.
 */
@Immutable
internal data class PressRailChromeBudget(
    val baseHeaderHeight: Dp,
    val minHeaderHeight: Dp,
    val extraFixedHeight: Dp,
)

internal fun resolvePressRailChromeBudget(
    baseGap: Dp,
    mergeHeaderIntoRail: Boolean,
    dividerThickness: Dp,
    fontScale: Float = 1f,
): PressRailChromeBudget {
    val safeGap = baseGap.coerceAtLeast(0.dp)
    val safeDivider = dividerThickness.coerceAtLeast(0.dp)
    val safeFontScale = if (fontScale.isFinite()) fontScale.coerceAtLeast(1f) else 1f
    val contentsRuleThickness = (safeDivider * 1.5f).coerceAtLeast(1.5.dp)
    val contentsLabelHeight = 16.dp * safeFontScale
    val contentsBaseHeaderHeight = maxOf(
        PRESS_RAIL_BASE_HEADER_HEIGHT,
        contentsLabelHeight + contentsRuleThickness + 12.dp,
    )
    val contentsMinHeaderHeight = maxOf(
        SHELL_FIT_RAIL_MIN_HEADER_HEIGHT,
        contentsLabelHeight + contentsRuleThickness + 4.dp,
    )
    return if (mergeHeaderIntoRail) {
        PressRailChromeBudget(
            baseHeaderHeight = SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT + contentsBaseHeaderHeight,
            minHeaderHeight = SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT + contentsMinHeaderHeight,
            extraFixedHeight = PRESS_RAIL_BASE_EXTRA_FIXED_HEIGHT + safeDivider + safeGap * 2,
        )
    } else {
        PressRailChromeBudget(
            baseHeaderHeight = contentsBaseHeaderHeight,
            minHeaderHeight = contentsMinHeaderHeight,
            extraFixedHeight = PRESS_RAIL_BASE_EXTRA_FIXED_HEIGHT,
        )
    }
}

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
    val chromeRuleWidth = resolveShellRuleWidth(state.layout.borderWidth)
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
                // guardrail-allow-literal-content-padding: layout pack density clamp bounds
                contentPadding = PaddingValues(
                    horizontal = (spacingUnit * 0.6f).coerceIn(6.dp, 10.dp),
                    vertical = spacingUnit.coerceIn(8.dp, 14.dp),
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
                    )
                    ThemedHorizontalDivider(
                        thickness = (chromeRuleWidth * 1.5f).coerceAtLeast(1.5.dp),
                        color = cs.onBackground,
                        modifier = Modifier.padding(vertical = if (isCompressed) 2.dp else LocalLinkpointDensity.current.compactSpacing),
                    )
                }
                for (dest in state.navLayout.wideItems) {
                    val active = state.isDestinationActive(dest)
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
                            thickness = (chromeRuleWidth * 0.5f).coerceAtLeast(0.5.dp),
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
                    ) { dest, itemModifier, isScrollable ->
                        val active = state.navLayout.compactSelectionFor(state.selectedDestination) == dest
                        val badgeCount = state.badgeCount(dest)
                        Column(
                            modifier =
                            itemModifier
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
                                (if (isScrollable) Modifier.width(32.dp) else Modifier.fillMaxWidth(0.7f))
                                    .height(chromeRuleWidth.coerceIn(1.dp, 1.5.dp))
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

/**
 * Fixed vertical chrome budget passed from [CompactDockShell] and [PolishedGlassShell] to
 * [ScrollableShellRail] so [computeFitRailMetrics] accounts for the conditional 48dp
 * [ShellCompactRailHeaderSection], divider thickness, and extra `Column` gap when the top header
 * is merged into the rail.
 */
@Immutable
internal data class CompactDockRailChromeBudget(
    val baseHeaderHeight: Dp,
    val minHeaderHeight: Dp,
    val extraFixedHeight: Dp,
)

internal fun resolveCompactDockRailChromeBudget(
    baseGap: Dp,
    mergeHeaderIntoRail: Boolean,
    dividerThickness: Dp,
): CompactDockRailChromeBudget {
    val safeGap = baseGap.coerceAtLeast(0.dp)
    val safeDivider = dividerThickness.coerceAtLeast(0.dp)
    return if (mergeHeaderIntoRail) {
        // baseHeaderHeight accounts for the 48dp ShellCompactRailHeaderSection trigger and 1 Column gap;
        // extraFixedHeight adds the divider thickness and its 1 remaining uncounted Column gap.
        CompactDockRailChromeBudget(
            baseHeaderHeight = SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT,
            minHeaderHeight = SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT,
            extraFixedHeight = safeDivider + safeGap,
        )
    } else {
        CompactDockRailChromeBudget(
            baseHeaderHeight = 0.dp,
            minHeaderHeight = SHELL_FIT_RAIL_MIN_HEADER_HEIGHT,
            extraFixedHeight = 0.dp,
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
    val chromeRuleWidth = resolveShellRuleWidth(state.layout.borderWidth, fallback = 0.75.dp)
    val chromeElevation = resolveShellChromeElevation(state.look.shadowPolicy, state.look.cardElevation)
    val compactPolicy = rememberShellCompactHeightPolicy(state)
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
                // guardrail-allow-literal-content-padding: layout pack density clamp bounds
                contentPadding = PaddingValues(
                    vertical = (spacingUnit * 0.6f).coerceIn(4.dp, 8.dp),
                    horizontal = (spacingUnit * 0.4f).coerceIn(2.dp, 6.dp),
                ),
                baseGap = railBaseGap,
                itemCount = state.navLayout.wideItems.size,
                baseItemHeight = 66.dp,
                baseHeaderHeight = railBudget.baseHeaderHeight,
                minHeaderHeight = railBudget.minHeaderHeight,
                extraFixedHeight = railBudget.extraFixedHeight,
                horizontalAlignment = Alignment.CenterHorizontally,
                overflowFadeColor = cs.surfaceContainerLow,
            ) {
                val isCompressed = fitMetrics.compressionPass > 0
                if (compactPolicy.mergeHeaderIntoRail) {
                    ShellCompactRailHeaderSection(state = state)
                    ThemedHorizontalDivider(thickness = chromeRuleWidth)
                }
                for (dest in state.navLayout.wideItems) {
                    val active = state.isDestinationActive(dest)
                    val badgeCount = state.badgeCount(dest)
                    val itemModifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .defaultMinSize(minWidth = 48.dp)
                        .railItemModifier(selected = active, destination = dest)
                        .clip(navShape)
                        .background(if (active) cs.primaryContainer else Color.Transparent)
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
                        if (isCompressed) {
                            Text(
                                text = labelText,
                                style = MaterialTheme.typography.labelSmall,
                                color = labelColor,
                                maxLines = 1,
                                softWrap = true,
                                textAlign = TextAlign.Center,
                                overflow = TextOverflow.Ellipsis,
                                modifier = labelModifier,
                            )
                        } else {
                            Text(
                                text = labelText,
                                style = MaterialTheme.typography.labelSmall,
                                color = labelColor,
                                maxLines = 2,
                                softWrap = true,
                                textAlign = TextAlign.Center,
                                overflow = TextOverflow.Ellipsis,
                                modifier = labelModifier,
                            )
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
                    modifier = Modifier
                        .background(cs.surfaceContainerLow)
                        .testTag("shell_compact_topbar"),
                ) {
                    ShellHeaderWithBottomRule(
                        overlayRule = compactPolicy.collapseHeaderToSingleLine,
                        rule = { ThemedHorizontalDivider(thickness = chromeRuleWidth) },
                    ) {
                        ShellHeaderRow(
                            state = state,
                            modifier = Modifier.padding(
                                start = LocalLinkpointDensity.current.screenPadding,
                                end = LocalLinkpointDensity.current.microSpacing,
                                top = if (compactPolicy.collapseHeaderToSingleLine) 0.dp else 2.dp,
                                bottom = if (compactPolicy.collapseHeaderToSingleLine) 0.dp else 2.dp,
                            ),
                            titleStyle = MaterialTheme.typography.titleSmall,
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
                    ThemedHorizontalDivider(thickness = chromeRuleWidth)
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
