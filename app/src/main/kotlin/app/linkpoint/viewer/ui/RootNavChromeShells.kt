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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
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
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.opaqueContainerColors
import app.linkpoint.viewer.ui.components.ArtDecoRuleHeaderDivider
import app.linkpoint.viewer.ui.components.LinkpointSnackbarHost
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedVerticalDivider
import app.linkpoint.viewer.ui.components.resolveChromeSurfaceBorder
import app.linkpoint.viewer.ui.components.resolveThemedDividerStyle
import app.linkpoint.viewer.ui.components.themedBorder

/** 1. Polished / Glass: rounded floating pill dock on mobile, sleek edge-docked side rail on wide screens. */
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
    val docReaderState by state.host.documentAudioReader.state.collectAsStateWithLifecycle()
    val showMiniPlayer = docReaderState.isActive && !imeVisible
    val hasDockedBottomChrome = showSoftKeyBar || showMiniPlayer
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
    var dockSurfaceHeightPx by remember { mutableIntStateOf(0) }
    var startRailWidthPx by remember { mutableIntStateOf(0) }
    val dockDensity = LocalLinkpointDensity.current
    val dockVerticalPadding = dockDensity.microSpacing
    val measuredDockSurfaceHeight = if (dockSurfaceHeightPx > 0) with(density) { dockSurfaceHeightPx.toDp() } else 0.dp
    val dockEndcapHorizontalInset = rememberFloatingCapsuleDockHorizontalInset(
        dockBarHeight = dockBarHeight,
        tabVerticalPadding = dockVerticalPadding,
        dockVerticalPadding = dockVerticalPadding,
        minHorizontalPadding = dockDensity.microSpacing,
        measuredDockHeight = measuredDockSurfaceHeight,
        iconSize = 20.dp,
        iconLabelSpacing = 2.dp,
    )
    val polishedPreferNonScrollWhenLabelsFit = shouldPreferNonScrollMicroFloatingDock(
        bookDockWidthDp = bookDockWidthDp,
        dockAvailableWidthDp = dockAvailableWidthDp,
        itemCount = state.navLayout.compactItems.size,
        horizontalContentPadding = dockEndcapHorizontalInset,
    )
    val bottomOverlayInsetDp = if (showBottomDock) with(density) { bottomDockHeightPx.toDp() } else 0.dp
    val overlayInsets = remember(bottomOverlayInsetDp) { PaddingValues(bottom = bottomOverlayInsetDp) }
    val dockFallbackBorder = chromeBorder ?: LocalLinkpointLook.current.borderStroke(cs.outlineVariant, width = chromeRuleWidth)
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
                contentPadding = PaddingValues(
                    horizontal = LocalLinkpointDensity.current.compactSpacing,
                    vertical = LocalLinkpointDensity.current.listSpacing,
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
                    val active = state.isWideDestinationActive(dest)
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
                            titleText = state.title,
                            subtitleText = state.subtitle,
                            titleStyle = MaterialTheme.typography.titleMedium,
                            titleColor = chromeFg,
                            titleLetterSpacing = state.layout.headerLetterSpacing.sp,
                            subtitleStyle = MaterialTheme.typography.labelSmall,
                            subtitleColor = chromeSecondaryFg,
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
                val bodyPadding = if (showBottomDock && !hasDockedBottomChrome) {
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
                    hasBottomOverlayInset = showBottomDock && !hasDockedBottomChrome && bottomOverlayInsetDp > 0.dp,
                    bottomCoversLeadingPaneOnly = bookDockWidthDp != null,
                )
                val coveredSafeAreaInsets = coveredSafeAreaSides?.let { safeAreaChromeInsets().only(it) }
                val hasFloatingBottomDockPreIme = !compactPolicy.hideBottomBar && !keypadActive && !docReaderState.isActive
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
                    val snackbarBottomOverlayInset = if (hasDockedBottomChrome) 0.dp else bottomOverlayInsetDp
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
                        modifier = Modifier.bookLeadingPaneOverlayHost(
                            boxScope = this,
                            bookLeadingPaneWidthDp = snackbarBookLeadingPaneWidthDp,
                            bookAlignment = Alignment.BottomStart,
                            defaultAlignment = Alignment.BottomCenter,
                        ).then(
                            if (hasDockedBottomChrome && showBottomDock) Modifier.padding(bottom = bottomOverlayInsetDp) else Modifier,
                        ),
                        windowInsets = snackbarWindowInsets,
                        applyWorldBottomClearance = true,
                    )
                    if (showBottomDock) {
                        val dockPillRadius = 999.dp
                        val dockPillShape = RoundedCornerShape(dockPillRadius)
                        Box(
                            modifier = Modifier
                                .align(if (bookDockWidthDp != null) Alignment.BottomStart else Alignment.BottomCenter)
                                .then(if (bookDockWidthDp != null) Modifier.widthIn(max = bookDockWidthDp) else Modifier)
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
                                containerModifier = Modifier
                                    .onSizeChanged { dockSurfaceHeightPx = it.height }
                                    .testTag("shell_polished_dock"),
                            ) {
                                val activeDockTabColors = cs.opaqueContainerColors(ContainerTone.PRIMARY)
                                AdaptiveCompactNavBar(
                                    items = state.navLayout.compactItems,
                                    selectedItem = state.navLayout.compactSelectionFor(state.selectedDestination),
                                    contentPadding = PaddingValues(horizontal = dockEndcapHorizontalInset, vertical = dockVerticalPadding),
                                    horizontalArrangement = dockDensity.microArrangement,
                                    scrollHorizontalArrangement = dockDensity.microArrangement,
                                    verticalAlignment = Alignment.CenterVertically,
                                    forceScroll = forceScrollBookDock,
                                    overflowFadeColor = cs.surfaceContainerHigh,
                                    overflowChevronInset = dockEndcapHorizontalInset,
                                    overflowChevronTint = chromeFg,
                                    overflowTabHorizontalPadding = 2.dp,
                                    preferNonScrollWhenLabelsFit = polishedPreferNonScrollWhenLabelsFit,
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
                                            .padding(vertical = LocalLinkpointDensity.current.microSpacing, horizontal = if (isScrollable) LocalLinkpointDensity.current.listSpacing else 2.dp)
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
                            thickness = if (state.look.highContrast) {
                                chromeRuleWidth
                            } else {
                                (chromeRuleWidth * 0.5f).coerceAtLeast(0.5.dp)
                            },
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
    val chromeRuleWidth = maxOf(
        resolveShellRuleWidth(state.layout.borderWidth, fallback = 0.75.dp),
        state.look.controlBorderWidth,
    )
    val chromeDividerColor = ColorContrast.ensureMinContrastAgainstAll(
        fg = state.look.headerDividerColor,
        backgrounds = listOf(cs.surfaceContainerLow, cs.background),
        minRatio = state.look.chromeFloor,
    )
    val activeTabBorderColor = resolveCompactDockActiveTabBorderColor(
        primary = cs.primary,
        primaryContainer = cs.primaryContainer,
        surfaceContainerLow = cs.surfaceContainerLow,
        chromeFloor = state.look.chromeFloor,
    )
    val chromeElevation = resolveShellChromeElevation(state.look.shadowPolicy, state.look.cardElevation)
    val compactPolicy = rememberShellCompactHeightPolicy(state)
    val effectiveFontScale = currentEffectiveFontScale()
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
                contentPadding = PaddingValues(
                    vertical = LocalLinkpointDensity.current.compactSpacing,
                    horizontal = LocalLinkpointDensity.current.microSpacing,
                ),
                baseGap = railBaseGap,
                itemCount = state.navLayout.wideItems.size,
                baseItemHeight = 66.dp,
                baseHeaderHeight = railBudget.baseHeaderHeight,
                primaryItemMinHeight = resolveCompactDockPrimaryItemMinHeight(fontScale = effectiveFontScale),
                minHeaderHeight = railBudget.minHeaderHeight,
                extraFixedHeight = railBudget.extraFixedHeight,
                horizontalAlignment = Alignment.CenterHorizontally,
                overflowFadeColor = cs.surfaceContainerLow,
            ) {
                val isCompressed = fitMetrics.compressionPass > 0
                if (compactPolicy.mergeHeaderIntoRail) {
                    ShellCompactRailHeaderSection(state = state)
                    ThemedHorizontalDivider(
                        thickness = chromeRuleWidth,
                        color = chromeDividerColor,
                        modifier = Modifier.testTag("shell_compact_rail_header_divider"),
                    )
                }
                for (dest in state.navLayout.wideItems) {
                    val active = state.isWideDestinationActive(dest)
                    val badgeCount = state.badgeCount(dest)
                    val itemModifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .defaultMinSize(minWidth = 48.dp)
                        .railItemModifier(selected = active, destination = dest)
                        .clip(navShape)
                        .background(if (active) cs.primaryContainer else Color.Transparent)
                        .then(
                            if (active) {
                                Modifier.themedBorder(
                                    color = activeTabBorderColor,
                                    width = chromeRuleWidth,
                                    shape = navShape,
                                    enforceContrast = false,
                                    allowOnRetroBevel = true,
                                )
                            } else {
                                Modifier
                            },
                        )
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
                        Text(
                            text = labelText,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                            color = labelColor,
                            maxLines = if (isCompressed) 1 else 2,
                            softWrap = true,
                            textAlign = TextAlign.Center,
                            overflow = TextOverflow.Ellipsis,
                            modifier = labelModifier,
                        )
                    }
                }
            }
            ThemedVerticalDivider(
                thickness = chromeRuleWidth,
                color = chromeDividerColor,
                modifier = Modifier.testTag("shell_compact_rail_edge_divider"),
            )
        }

        ShellScaffoldFrame(
            state = state,
            modifier = Modifier.weight(1f),
            containerColor = cs.background,
            topBar = {
                val collapseHeader = rememberShouldCollapseShellHeader(compactPolicy, state)
                ShellTopBarFrame(
                    host = state.host,
                    modifier = Modifier
                        .background(cs.surfaceContainerLow)
                        .testTag("shell_compact_topbar"),
                ) {
                    ShellHeaderWithBottomRule(
                        overlayRule = collapseHeader,
                        rule = {
                            ThemedHorizontalDivider(
                                thickness = chromeRuleWidth,
                                color = chromeDividerColor,
                                modifier = Modifier.testTag("shell_compact_top_bar_divider"),
                            )
                        },
                    ) {
                        ShellHeaderRow(
                            state = state,
                            modifier = Modifier.padding(
                                start = LocalLinkpointDensity.current.screenPadding,
                                end = LocalLinkpointDensity.current.microSpacing,
                                top = if (collapseHeader) 0.dp else 2.dp,
                                bottom = if (collapseHeader) 0.dp else 2.dp,
                            ),
                            titleStyle = MaterialTheme.typography.titleSmall,
                            collapseToSingleLine = collapseHeader,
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
                    ThemedHorizontalDivider(
                        thickness = chromeRuleWidth,
                        color = chromeDividerColor,
                        modifier = Modifier.testTag("shell_compact_bottom_bar_divider"),
                    )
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
                        overflowLabelStyle = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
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
                                .then(
                                    if (active) {
                                        Modifier.themedBorder(
                                            color = activeTabBorderColor,
                                            width = chromeRuleWidth,
                                            shape = navShape,
                                            enforceContrast = false,
                                            allowOnRetroBevel = true,
                                        )
                                    } else {
                                        Modifier
                                    },
                                )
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
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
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
