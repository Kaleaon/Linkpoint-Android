package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isFinite
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.SimTelemetry
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.viewer.R
import app.linkpoint.viewer.localizedShortLabel
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.CrtStatus
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalCrtEffectsEnabled
import app.linkpoint.viewer.theme.LocalCrtStatus
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.theme.opaqueContainerColors
import app.linkpoint.viewer.theme.subtleContainerTint
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedVerticalDivider
import app.linkpoint.viewer.ui.components.linkpointFocusRing
import app.linkpoint.viewer.ui.components.resolvePipBoyRuntimeContrastTokens
import app.linkpoint.viewer.ui.components.resolveThemedDividerStyle
import app.linkpoint.viewer.ui.components.themedAudioToggleable
import app.linkpoint.viewer.ui.components.themedBorder
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.util.Locale

/**
 * 9. Pip-Boy: authentic wrist-console CRT shell with top segmented telemetry strip,
 * monospace bracketed headers, bottom notched category tabs, and optional CRT scanline overlay.
 */
@Composable
internal fun PipBoyConsoleShell(
    state: ShellChromeState,
    content: @Composable () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val highContrast = LocalHighContrastEnabled.current
    val pipBoyContrastTokens = remember(cs, lp.isLight, lp.trackOutline, highContrast) {
        resolvePipBoyRuntimeContrastTokens(
            colorScheme = cs,
            isLight = lp.isLight,
            trackOutline = lp.trackOutline,
            highContrast = highContrast,
        )
    }
    val rawCrtStatus = LocalCrtStatus.current
    val crtEnabled = LocalCrtEffectsEnabled.current
    val baseCrtStatus = if (rawCrtStatus == CrtStatus.ON && !crtEnabled) CrtStatus.OFF else rawCrtStatus
    val shellCrtStatus = resolvePipBoyShellCrtStatus(
        baseStatus = baseCrtStatus,
        selectedDestination = state.selectedDestination,
    )
    val navShape = state.look.navIndicatorShape
    val spacingUnit = state.layout.spacingUnit
    val listSpacing = state.look.listSpacing
    val packGeometry = state.packGeometry
    val panelGap = packGeometry.panelGapDp.dp
    val dockBarHeight = packGeometry.dockBarHeightDp.dp
    val chromeBorder = state.look.panelBorder
    val chromeRuleWidth = resolveShellRuleWidth(state.layout.borderWidth, fallback = 1.5.dp)
    val chromeElevation = resolveShellChromeElevation(state.look.shadowPolicy, state.look.cardElevation)
    val compactPolicy = rememberShellCompactHeightPolicy(state)
    val isCompactWorldMode = isPipBoyCompactWorldMode(
        useStartRail = compactPolicy.useStartRail,
        selectedDestination = state.selectedDestination,
    )
    val collapseHeaderToSingleLine = rememberShouldCollapseShellHeader(compactPolicy, state) || isCompactWorldMode
    // When compact height suppresses the start rail on non-World tabs (both narrow viewports
    // below 560dp and wide tabletop/keypad postures), keep the restored navigation dock and make
    // telemetry available on demand below the compact header rather than permanently shrinking
    // the body.
    val useCompactNonWorldTelemetry = !compactPolicy.useStartRail &&
        collapseHeaderToSingleLine && !isCompactWorldMode
    val formattedBalance = formatPipBoyBalanceValue(state.balance)
    var worldTelemetryExpanded by rememberSaveable { mutableStateOf(false) }
    var compactNonWorldTelemetryExpanded by rememberSaveable { mutableStateOf(false) }
    var floatingTelemetryHeightPx by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    val effectiveFontScale = currentEffectiveFontScale()
    val railLabelLineHeight = currentRailLabelLineHeight()
    val pipBoyPrimaryItemMinHeight = resolveVerticalRailItemMinHeight(
        fontScale = effectiveFontScale,
        labelLineHeight = railLabelLineHeight,
        iconHeight = 16.dp,
    )
    val labelSmallLineHeight = MaterialTheme.typography.labelSmall.lineHeight
    val telemetryLineHeight = if (labelSmallLineHeight.isSp) {
        with(density) {
            maxOf(
                labelSmallLineHeight.toDp(),
                1.sp.toDp() * labelSmallLineHeight.value,
            )
        }
    } else {
        Dp.Unspecified
    }
    val telemetrySpacing = LocalLinkpointLook.current.densityTokens.microSpacing
    val railBaseGap = (panelGap * 0.5f).coerceIn(2.dp, 6.dp)
    val railVerticalPadding = (spacingUnit * 0.75f).coerceIn(6.dp, 10.dp)
    val safeVerticalInsets = with(density) {
        val insets = safeAreaChromeInsets()
        (insets.getTop(this) + insets.getBottom(this)).toDp()
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(cs.background)
            .testTag("shell_pipboy_root"),
    ) {
        val railAvailableHeight = if (maxHeight.isFinite) {
            (maxHeight - safeVerticalInsets - railVerticalPadding * 2).coerceAtLeast(0.dp)
        } else {
            Dp.Unspecified
        }
        val railLayoutBudget = rememberPipBoyRailLayoutBudget(
            state = state,
            useStartRail = compactPolicy.useStartRail,
            mergeHeaderIntoRail = compactPolicy.mergeHeaderIntoRail,
            collapseHeaderToSingleLine = collapseHeaderToSingleLine,
            railAvailableHeight = railAvailableHeight,
            railBaseGap = railBaseGap,
            dividerThickness = chromeRuleWidth,
            fontScale = effectiveFontScale,
            primaryItemMinHeight = pipBoyPrimaryItemMinHeight,
            railLabelLineHeight = railLabelLineHeight,
            telemetryLineHeight = telemetryLineHeight,
            telemetrySpacing = telemetrySpacing,
        )
        val dockTelemetryInRail = railLayoutBudget.dockTelemetryInRail
        val useFloatingTelemetry = isCompactWorldMode ||
            (
                !dockTelemetryInRail && compactPolicy.useStartRail &&
                    state.selectedDestination == NavDestination.WORLD
                )
        Row(Modifier.fillMaxSize()) {
            if (compactPolicy.useStartRail) {
                val railBudget = railLayoutBudget.railBudget
                ScrollableShellRail(
                    baseWidth = resolvePackRailBaseWidth(packGeometry),
                    modifier = Modifier
                        .fillMaxHeight()
                        .background(cs.surface)
                        .shadow(chromeElevation, RectangleShape)
                        .testTag("shell_pipboy_rail"),
                    contentPadding = PaddingValues(
                        vertical = railVerticalPadding,
                        horizontal = LocalLinkpointDensity.current.compactSpacing,
                    ),
                    baseGap = railBaseGap,
                    itemCount = state.navLayout.wideItems.size,
                    baseItemHeight = PIPBOY_RAIL_BASE_ITEM_HEIGHT,
                    baseHeaderHeight = railBudget.baseHeaderHeight,
                    primaryItemMinHeight = pipBoyPrimaryItemMinHeight,
                    minHeaderHeight = railBudget.minHeaderHeight,
                    extraFixedHeight = railBudget.extraFixedHeight,
                    labelLineHeight = railLabelLineHeight,
                    overflowFadeColor = cs.surface,
                ) {
                    val isCompressed = fitMetrics.compressionPass > 0
                    if (compactPolicy.mergeHeaderIntoRail) {
                        ShellCompactRailHeaderSection(state = state)
                        ThemedHorizontalDivider(thickness = chromeRuleWidth, color = pipBoyContrastTokens.sectionDivider)
                    }
                    Text(
                        text = stringResource(R.string.shell_design_pack_pip_os),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = cs.primary,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.compactSpacing, vertical = LocalLinkpointDensity.current.microSpacing),
                    )
                    ThemedHorizontalDivider(thickness = chromeRuleWidth, color = pipBoyContrastTokens.sectionDivider)
                    val activeTabColors = cs.opaqueContainerColors(ContainerTone.PRIMARY)
                    state.navLayout.wideItems.forEach { dest ->
                        val active = state.isWideDestinationActive(dest)
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .railItemModifier(selected = active, destination = dest)
                                .clip(navShape)
                                .background(if (active) activeTabColors.container else Color.Transparent)
                                .themedBorder(
                                    color = if (active) cs.primary else cs.outlineVariant,
                                    width = if (active) chromeRuleWidth else (chromeRuleWidth * 0.75f).coerceAtLeast(1.dp),
                                    shape = navShape,
                                )
                                .shellTabSelectable(
                                    selected = active,
                                    shape = navShape,
                                    onClick = { state.onSelectDestination(dest) },
                                )
                                .shellChatDropTarget(state, dest, navShape)
                                .padding(
                                    horizontal = LocalLinkpointDensity.current.compactSpacing,
                                    vertical = if (isCompressed) {
                                        2.dp
                                    } else {
                                        LocalLinkpointDensity.current.compactSpacing
                                    },
                                )
                                .testTag("nav_tab_${dest.testTagKey}"),
                            contentAlignment = Alignment.Center,
                        ) {
                            ShellVerticalRailItemContent(
                                destination = dest,
                                badgeCount = state.badgeCount(dest),
                                active = active,
                                isCompressed = isCompressed,
                                iconTint = if (active) activeTabColors.content else cs.onSurfaceVariant,
                                iconSize = if (isCompressed) 16.dp else 18.dp,
                                labelText = localizedTabLabel(dest, ShellTabLabelCasing.UPPERCASE, useRailLabel = true),
                                labelColor = if (active) activeTabColors.content else cs.onSurfaceVariant,
                                labelFontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                labelModifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("nav_tab_label_${dest.testTagKey}"),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                    if (dockTelemetryInRail) {
                        ThemedHorizontalDivider(
                            thickness = chromeRuleWidth,
                            color = pipBoyContrastTokens.sectionDivider,
                        )
                        PipBoyRailTelemetryBlock(
                            session = state.host.session,
                            balanceValue = formattedBalance,
                            crtStatus = shellCrtStatus,
                            borderWidth = chromeRuleWidth,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("shell_pipboy_rail_telemetry"),
                        )
                    }
                }
                ThemedVerticalDivider(thickness = chromeRuleWidth, color = pipBoyContrastTokens.sectionDivider)
            }

            ShellScaffoldFrame(
                state = state,
                modifier = Modifier.weight(1f),
                containerColor = cs.background,
                hideBottomBarOnWide = compactPolicy.useStartRail,
                topBar = {
                    ShellTopBarFrame(
                        host = state.host,
                        modifier = Modifier.background(cs.surface),
                    ) {
                        // Top phosphor bezel hairline + status row
                        if (!collapseHeaderToSingleLine) {
                            ThemedHorizontalDivider(thickness = chromeRuleWidth, color = cs.primary)
                        }
                        ShellHeaderWithBottomRule(
                            overlayRule = collapseHeaderToSingleLine,
                            rule = {
                                // Compact mode relocates read-only telemetry beneath the header so primary tabs stay in the bottom thumb dock.
                                if (!dockTelemetryInRail && !useFloatingTelemetry && !collapseHeaderToSingleLine) {
                                    PipBoyTelemetryStrip(
                                        session = state.host.session,
                                        balance = state.balance,
                                        crtStatus = shellCrtStatus,
                                        borderWidth = chromeRuleWidth,
                                        contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.compactSpacing, vertical = 3.dp),
                                        modifier = Modifier.testTag("shell_pipboy_telemetry_bar"),
                                    )
                                }
                                ThemedHorizontalDivider(thickness = chromeRuleWidth, color = pipBoyContrastTokens.sectionDivider)
                            },
                        ) {
                            ShellHeaderRow(
                                state = state,
                                collapseToSingleLine = collapseHeaderToSingleLine,
                                titleText = "[ ${state.title} ]",
                                titleSemanticText = state.title,
                                subtitleText = state.subtitle.uppercase(),
                                titleStyle = MaterialTheme.typography.titleMedium,
                                titleColor = cs.primary,
                                titleFontWeight = FontWeight.Bold,
                                trailingActions = {
                                    if (useFloatingTelemetry) {
                                        PipBoyWorldTelemetryToggleButton(
                                            expanded = worldTelemetryExpanded,
                                            borderWidth = chromeRuleWidth,
                                            onToggle = { worldTelemetryExpanded = !worldTelemetryExpanded },
                                        )
                                    } else if (useCompactNonWorldTelemetry) {
                                        PipBoyWorldTelemetryToggleButton(
                                            expanded = compactNonWorldTelemetryExpanded,
                                            borderWidth = chromeRuleWidth,
                                            onToggle = { compactNonWorldTelemetryExpanded = !compactNonWorldTelemetryExpanded },
                                        )
                                    }
                                    val headerScale = currentEffectiveFontScale()
                                    val headerActionState = if (
                                        (useFloatingTelemetry || useCompactNonWorldTelemetry) &&
                                        headerScale >= PIPBOY_TELEMETRY_TWO_ROW_FONT_SCALE_THRESHOLD &&
                                        !state.isUltraCompactWidth
                                    ) {
                                        state.copy(isUltraCompactWidth = true)
                                    } else {
                                        state
                                    }
                                    HeaderActionIcons(
                                        state = headerActionState,
                                        reservedLeadingWidthDp = if (useFloatingTelemetry || useCompactNonWorldTelemetry) 48.dp else 0.dp,
                                    )
                                },
                                modifier = Modifier.padding(
                                    start = LocalLinkpointDensity.current.listSpacing,
                                    end = LocalLinkpointDensity.current.microSpacing,
                                    top = if (dockTelemetryInRail || collapseHeaderToSingleLine) 0.dp else LocalLinkpointDensity.current.microSpacing,
                                    bottom = if (dockTelemetryInRail || collapseHeaderToSingleLine) 0.dp else 2.dp,
                                ),
                            )
                        }
                        if (useCompactNonWorldTelemetry && compactNonWorldTelemetryExpanded) {
                            // Unlike the World HUD overlay, the non-World strip occupies measured
                            // top-bar space only while expanded, so it cannot cover body controls.
                            PipBoyTelemetryStrip(
                                session = state.host.session,
                                balance = state.balance,
                                crtStatus = shellCrtStatus,
                                borderWidth = chromeRuleWidth,
                                contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.compactSpacing, vertical = 3.dp),
                                modifier = Modifier.testTag("shell_pipboy_telemetry_bar"),
                            )
                            ThemedHorizontalDivider(thickness = chromeRuleWidth, color = pipBoyContrastTokens.sectionDivider)
                        }
                    }
                },
                bottomBar = {
                    val borderColor = cs.primary
                    val tabBg = cs.background
                    val layoutDirection = LocalLayoutDirection.current
                    val isRtl = layoutDirection == LayoutDirection.Rtl
                    val currentDestination by rememberUpdatedState(state.selectedDestination)
                    val currentOnSelect by rememberUpdatedState(state.onSelectDestination)
                    val currentNavLayout by rememberUpdatedState(state.navLayout)
                    val swipeThresholdPx = with(density) { 48.dp.toPx() }
                    val compactDockContentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.compactSpacing)
                    val compactDockHorizontalArrangement = Arrangement.spacedBy((listSpacing * 0.25f).coerceIn(2.dp, 4.dp))
                    val compactDockOverflowLabelStyle = MaterialTheme.typography.labelSmall.copy(
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.4.sp,
                    )
                    val compactDockOverflowLabelCasing = ShellTabLabelCasing.UPPERCASE
                    val compactDockTabHorizontalPadding = 2.dp
                    val compactDockMinHeight = if (isCompactWorldMode) {
                        PIPBOY_COMPACT_WORLD_DOCK_MIN_HEIGHT
                    } else {
                        dockBarHeight
                    }
                    ShellBottomBarContainer(
                        minHeight = compactDockMinHeight,
                        color = cs.surface,
                        border = chromeBorder,
                        tonalElevation = chromeElevation,
                        shadowElevation = chromeElevation,
                        modifier = Modifier
                            .semantics { isTraversalGroup = true }
                            .testTag("shell_pipboy_bottom_dock"),
                    ) {
                        val resolvedAvailableWidthDp = LocalCompactNavBarAvailableWidth.current
                        val thresholdScroll = rememberShouldScrollCompactNavBar(availableWidthDp = resolvedAvailableWidthDp)
                        val pipBoyBadgeGap = LocalLinkpointDensity.current.microSpacing
                        val pipBoyPerTabBadgeWidthDp = state.navLayout.compactItems.associateWith { dest ->
                            rememberInlineTabBadgeReservedWidthDp(
                                badgeCount = state.badgeCount(dest),
                                gap = pipBoyBadgeGap,
                            )
                        }
                        val pipBoyPerTabReserved: (NavDestination) -> Dp = { dest ->
                            pipBoyPerTabBadgeWidthDp[dest] ?: 0.dp
                        }
                        val needsOverflowScroll = if (!thresholdScroll && state.navLayout.compactItems.isNotEmpty()) {
                            rememberCompactNavBarNeedsOverflowScroll(
                                items = state.navLayout.compactItems,
                                labelStyle = compactDockOverflowLabelStyle,
                                casing = compactDockOverflowLabelCasing,
                                barHorizontalPadding = compactDockContentPadding.averageHorizontalPadding(layoutDirection),
                                interTabSpacing = compactDockHorizontalArrangement.spacing,
                                tabHorizontalPadding = compactDockTabHorizontalPadding,
                                availableWidthDp = resolvedAvailableWidthDp ?: rememberCompactNavBarAvailableWidthDp(),
                                perTabInlineReservedWidthDp = pipBoyPerTabReserved,
                            )
                        } else {
                            false
                        }
                        val isCompactDockScrollable = resolveAdaptiveCompactNavBarScrollable(
                            forceScroll = false,
                            forceNonScroll = false,
                            preferNonScrollWhenLabelsFit = false,
                            thresholdScroll = thresholdScroll,
                            needsOverflowScroll = needsOverflowScroll,
                        )
                        AdaptiveCompactNavBar(
                            items = state.navLayout.compactItems,
                            selectedItem = state.navLayout.compactSelectionFor(state.selectedDestination),
                            forceScroll = isCompactDockScrollable,
                            forceNonScroll = !isCompactDockScrollable,
                            overflowFadeColor = cs.surface,
                            modifier = Modifier
                                .then(
                                    if (isCompactDockScrollable) {
                                        Modifier
                                    } else {
                                        Modifier.pointerInput(swipeThresholdPx, isRtl) {
                                            var accumulatedDragX = 0f
                                            var handledSwipe = false
                                            detectHorizontalDragGestures(
                                                onDragStart = {
                                                    accumulatedDragX = 0f
                                                    handledSwipe = false
                                                },
                                                onDragCancel = {
                                                    accumulatedDragX = 0f
                                                    handledSwipe = false
                                                },
                                                onDragEnd = {
                                                    accumulatedDragX = 0f
                                                    handledSwipe = false
                                                },
                                                onHorizontalDrag = { _, dragAmount ->
                                                    if (handledSwipe) return@detectHorizontalDragGestures
                                                    accumulatedDragX += dragAmount
                                                    val step = when {
                                                        accumulatedDragX <= -swipeThresholdPx -> if (isRtl) -1 else 1
                                                        accumulatedDragX >= swipeThresholdPx -> if (isRtl) 1 else -1
                                                        else -> 0
                                                    }
                                                    if (step != 0) {
                                                        handledSwipe = true
                                                        val currentCompact = currentNavLayout.compactSelectionFor(currentDestination)
                                                        val target = stepCompactDestination(currentCompact, step, currentNavLayout.compactItems)
                                                        if (target != currentCompact) {
                                                            currentOnSelect(target)
                                                        }
                                                    }
                                                },
                                            )
                                        }
                                    },
                                )
                                .drawBehind {
                                    val stroke = chromeRuleWidth.toPx()
                                    drawLine(
                                        color = pipBoyContrastTokens.sectionDivider,
                                        start = Offset(0f, stroke / 2f),
                                        end = Offset(size.width, stroke / 2f),
                                        strokeWidth = stroke,
                                    )
                                },
                            contentPadding = compactDockContentPadding,
                            horizontalArrangement = compactDockHorizontalArrangement,
                            scrollHorizontalArrangement = compactDockHorizontalArrangement,
                            verticalAlignment = Alignment.Top,
                            minScrollItemWidth = 56.dp,
                            overflowLabelStyle = compactDockOverflowLabelStyle,
                            overflowLabelCasing = compactDockOverflowLabelCasing,
                            overflowTabHorizontalPadding = compactDockTabHorizontalPadding,
                            overflowPerTabInlineReservedWidthDp = pipBoyPerTabReserved,
                        ) { dest, itemModifier, isScrollable ->
                            val active = state.navLayout.compactSelectionFor(state.selectedDestination) == dest
                            Box(
                                modifier = itemModifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .drawBehind {
                                        if (active) {
                                            val s = chromeRuleWidth.toPx()
                                            val bottomY = size.height - 4.dp.toPx()
                                            // Fill inverted notched tab opening upward into console screen
                                            drawRect(
                                                color = tabBg,
                                                topLeft = Offset(0f, 0f),
                                                size = Size(size.width, bottomY),
                                            )
                                            // Left, bottom, and right descending notch borders
                                            drawLine(borderColor, Offset(s / 2f, 0f), Offset(s / 2f, bottomY), s)
                                            drawLine(borderColor, Offset(0f, bottomY), Offset(size.width, bottomY), s)
                                            drawLine(borderColor, Offset(size.width - s / 2f, 0f), Offset(size.width - s / 2f, bottomY), s)
                                        }
                                    }
                                    .shellTabSelectable(
                                        selected = active,
                                        shape = navShape,
                                        onClick = { state.onSelectDestination(dest) },
                                    )
                                    .padding(
                                        horizontal = if (isScrollable) LocalLinkpointDensity.current.listSpacing else compactDockTabHorizontalPadding,
                                        vertical = if (isCompactWorldMode) LocalLinkpointDensity.current.microSpacing else LocalLinkpointDensity.current.menuItemVerticalPadding,
                                    )
                                    .testTag("nav_tab_${dest.testTagKey}"),
                                contentAlignment = Alignment.Center,
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(
                                        if (isScrollable) {
                                            LocalLinkpointDensity.current.compactSpacing
                                        } else {
                                            LocalLinkpointDensity.current.microSpacing
                                        },
                                    ),
                                ) {
                                    Text(
                                        text = localizedTabLabel(dest, ShellTabLabelCasing.UPPERCASE),
                                        style = if (isScrollable) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelSmall,
                                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                        letterSpacing = if (isScrollable) 1.1.sp else 0.4.sp,
                                        color = if (active) cs.primary else cs.onSurfaceVariant,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = if (isScrollable) TextOverflow.Clip else TextOverflow.Ellipsis,
                                        modifier = if (isScrollable) Modifier else Modifier.weight(1f, fill = false),
                                    )
                                    ShellTabBadge(count = state.badgeCount(dest), destination = dest, active = active)
                                }
                            }
                        }
                    }
                },
                content = {
                    if (useFloatingTelemetry) {
                        val bookLeadingPaneWidthDp = rememberBookLeadingPaneWidthDp(
                            viewportWidthDp = state.viewportWidthDp ?: rememberWindowWidthDp(),
                        )
                        var contentLeadingOffsetDp by remember { mutableStateOf<Dp?>(null) }
                        val fallbackRailWidthDp = if (bookLeadingPaneWidthDp != null && compactPolicy.useStartRail) {
                            rememberAdaptiveRailWidth(resolvePackRailBaseWidth(packGeometry))
                        } else {
                            0.dp
                        }
                        val splitDividerThicknessDp = resolveThemedDividerStyle(
                            look = state.look,
                            style = ThemedDividerStyle.SINGLE,
                            highContrast = highContrast,
                        ).thickness
                        val floatingTelemetryInsetDp = if (worldTelemetryExpanded) {
                            with(density) { floatingTelemetryHeightPx.toDp() }
                        } else {
                            0.dp
                        }
                        val overlayInsets = remember(floatingTelemetryInsetDp) {
                            PaddingValues(top = floatingTelemetryInsetDp)
                        }
                        BoxWithConstraints(
                            modifier = Modifier
                                .fillMaxSize()
                                .then(
                                    if (bookLeadingPaneWidthDp != null) {
                                        Modifier.trackLeadingWindowOffset {
                                            if (contentLeadingOffsetDp != it) {
                                                contentLeadingOffsetDp = it
                                            }
                                        }
                                    } else {
                                        Modifier
                                    },
                                ),
                        ) {
                            // In BOOK posture, bookLeadingPaneWidthDp is window-relative so we subtract
                            // the docked rail's window offset. In flat WIDE_HORIZONTAL splits, this
                            // BoxWithConstraints already measures the post-rail split container width,
                            // so pass useStartRail = false to avoid double-subtracting the docked rail.
                            val floatingTelemetryMaxWidthDp = if (bookLeadingPaneWidthDp != null) {
                                resolveBookLeadingPaneCanopyMaxWidth(
                                    bookLeadingPaneWidthDp = bookLeadingPaneWidthDp,
                                    useStartRail = compactPolicy.useStartRail,
                                    startRailWidthDp = contentLeadingOffsetDp ?: fallbackRailWidthDp,
                                    horizontalPadding = if (!compactPolicy.useStartRail) contentLeadingOffsetDp ?: 0.dp else 0.dp,
                                )
                            } else {
                                val dividerWidthDp = with(density) { splitDividerThicknessDp.roundToPx().toDp() }
                                val rawLeadingPaneWidthDp = resolveHorizontalSplitLeadingPaneWidthDp(
                                    splitMode = state.splitMode,
                                    isSplitCockpitOpen = state.isSplitCockpitOpen,
                                    containerWidthDp = maxWidth.takeIf { it.isFinite },
                                    bookLeadingPaneWidthDp = null,
                                    dividerWidthDp = dividerWidthDp,
                                )
                                val flooredLeadingPaneWidthDp = rawLeadingPaneWidthDp?.let { widthDp ->
                                    with(density) { kotlin.math.floor(widthDp.toPx().toDouble()).toFloat().toDp() }
                                }
                                resolveBookLeadingPaneCanopyMaxWidth(
                                    bookLeadingPaneWidthDp = flooredLeadingPaneWidthDp,
                                    useStartRail = false,
                                )
                            }
                            // ShellScaffoldFrame's keyboardSafeScaffoldBody already applied and
                            // consumed system top/bottom safe-area insets; overlayInsets reports
                            // only the floating telemetry strip height so World HUD overlays clear
                            // it without double-counting system bars.
                            CompositionLocalProvider(
                                LocalShellOverlayInsets provides overlayInsets,
                                LocalShellCompactHeightPolicy provides compactPolicy,
                            ) {
                                content()
                            }
                            if (worldTelemetryExpanded) {
                                Column(
                                    modifier = Modifier
                                        .align(if (floatingTelemetryMaxWidthDp != null) Alignment.TopStart else Alignment.TopCenter)
                                        .then(
                                            if (floatingTelemetryMaxWidthDp != null) {
                                                Modifier.widthIn(max = floatingTelemetryMaxWidthDp)
                                            } else {
                                                Modifier
                                            },
                                        )
                                        .fillMaxWidth()
                                        .onSizeChanged { floatingTelemetryHeightPx = it.height }
                                        .background(cs.hudOverlaySurface(state.look)),
                                ) {
                                    PipBoyTelemetryStrip(
                                        session = state.host.session,
                                        balance = state.balance,
                                        crtStatus = shellCrtStatus,
                                        borderWidth = chromeRuleWidth,
                                        contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.compactSpacing, vertical = 3.dp),
                                        modifier = Modifier.testTag("shell_pipboy_telemetry_bar"),
                                    )
                                    ThemedHorizontalDivider(
                                        thickness = chromeRuleWidth,
                                        color = pipBoyContrastTokens.sectionDivider,
                                    )
                                }
                            }
                        }
                    } else {
                        CompositionLocalProvider(LocalShellCompactHeightPolicy provides compactPolicy) {
                            content()
                        }
                    }
                },
            )
        }
        CrtScanlineOverlay(enabled = shellCrtStatus == CrtStatus.ON)
    }
}

internal fun resolvePipBoyShellCrtStatus(
    baseStatus: CrtStatus,
    selectedDestination: NavDestination,
): CrtStatus = if (baseStatus == CrtStatus.ON && selectedDestination == NavDestination.WORLD) {
    CrtStatus.SUPPRESSED_VIEWPORT
} else {
    baseStatus
}

@Composable
private fun pipBoyCrtTelemetryValue(crtStatus: CrtStatus): String = stringResource(
    when (crtStatus) {
        CrtStatus.ON -> R.string.shell_state_on
        CrtStatus.OFF -> R.string.shell_state_off
        CrtStatus.PAUSED_POWER, CrtStatus.PAUSED_A11Y -> R.string.shell_state_paused
        CrtStatus.SUPPRESSED_VIEWPORT -> R.string.shell_state_3d_off
    },
)

@Composable
private fun pipBoyCrtTelemetryContentDescription(crtStatus: CrtStatus): String? = when (crtStatus) {
    CrtStatus.ON, CrtStatus.OFF -> null
    CrtStatus.PAUSED_POWER -> stringResource(R.string.shell_crt_status_paused_power_cd)
    CrtStatus.PAUSED_A11Y -> stringResource(R.string.shell_crt_status_paused_a11y_cd)
    CrtStatus.SUPPRESSED_VIEWPORT -> stringResource(R.string.shell_crt_status_suppressed_viewport_cd)
}

internal val PIPBOY_COMPACT_WORLD_DOCK_MIN_HEIGHT: Dp = 48.dp

internal fun isPipBoyCompactWorldMode(
    useStartRail: Boolean,
    selectedDestination: NavDestination,
): Boolean = !useStartRail && selectedDestination == NavDestination.WORLD

@Composable
private fun PipBoyWorldTelemetryToggleButton(
    expanded: Boolean,
    borderWidth: Dp,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val activeColors = cs.opaqueContainerColors(ContainerTone.PRIMARY)
    val buttonShape = RoundedCornerShape(LocalLinkpointLayout.current.cornerSmall)
    val toggleDescription = stringResource(
        if (expanded) R.string.shell_pipboy_telemetry_hide else R.string.shell_pipboy_telemetry_show,
    )
    val interactionSource = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .linkpointFocusRing(interactionSource, shape = buttonShape)
            .semantics {
                contentDescription = toggleDescription
            }
            .themedAudioToggleable(
                shape = buttonShape,
                value = expanded,
                interactionSource = interactionSource,
                indication = ripple(),
                role = Role.Button,
                hapticEffect = { next -> if (next) HapticEffect.TOGGLE_ON else HapticEffect.TOGGLE_OFF },
                onValueChange = { onToggle() },
            )
            .testTag("shell_pipboy_telemetry_toggle"),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(buttonShape)
                .background(
                    if (expanded) {
                        activeColors.container
                    } else {
                        cs.subtleContainerTint(ContainerTone.PRIMARY, highContrast = LocalHighContrastEnabled.current)
                    },
                )
                .themedBorder(color = cs.primary, width = borderWidth, shape = buttonShape),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = LinkpointIcons.Status.Activity,
                    contentDescription = null,
                    tint = if (expanded) activeColors.content else cs.primary,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

private const val PIPBOY_LINK_GAUGE_BAR_COUNT: Int = 8

@Composable
private fun collectPipBoyCoordinates(session: ViewerSession): String {
    val initialCoordinates = remember(session) {
        formatPipBoyCoordinates(session.agentPosition.value)
    }
    val coordinatesFlow = remember(session) {
        session.agentPosition
            .map(::formatPipBoyCoordinates)
            .distinctUntilChanged()
    }
    val coordinates by coordinatesFlow.collectAsStateWithLifecycle(
        initialValue = initialCoordinates,
    )
    return coordinates
}

@Composable
private fun PipBoyTelemetryStrip(
    session: ViewerSession,
    balance: String,
    crtStatus: CrtStatus,
    borderWidth: Dp,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(0.dp),
) {
    val presence by session.presenceConfig.collectAsStateWithLifecycle()
    val simTelemetry by session.simTelemetry.collectAsStateWithLifecycle()
    val presenceStatus = presence.status
    val presenceStatusLabel = presenceStatus.localizedShortLabel().uppercase(Locale.getDefault())
    val scale = currentEffectiveFontScale()
    val isRtlLayout = LocalLayoutDirection.current == LayoutDirection.Rtl
    val posLabel = stringResource(R.string.shell_pipboy_telemetry_pos)
    val posValue = collectPipBoyCoordinates(session)
    val balanceLabel = formatPipBoyBalanceLabel(isRtlLayout = isRtlLayout)
    val balanceValue = formatPipBoyBalanceValue(balance)
    val crtLabel = stringResource(R.string.shell_pipboy_telemetry_crt)
    val crtValue = pipBoyCrtTelemetryValue(crtStatus)
    val crtContentDescription = pipBoyCrtTelemetryContentDescription(crtStatus)

    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val telemetryGap = (LocalLinkpointLook.current.densityTokens.listSpacing * 0.625f).coerceIn(4.dp, 6.dp)
        if (shouldUsePipBoyTwoRowTelemetryGrid(maxWidth = maxWidth, effectiveFontScale = scale)) {
            val stacked = shouldStackPipBoyTelemetryCells(maxWidth = maxWidth, effectiveFontScale = scale)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(contentPadding),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PipBoyTelemetryCell(
                        label = posLabel,
                        value = posValue,
                        borderWidth = borderWidth,
                        modifier = Modifier.weight(1f),
                        stacked = stacked,
                    )
                    PipBoyLinkGaugeCell(
                        status = presenceStatus,
                        statusLabel = presenceStatusLabel,
                        simTelemetry = simTelemetry,
                        borderWidth = borderWidth,
                        modifier = Modifier.weight(1f),
                        stacked = stacked,
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PipBoyTelemetryCell(
                        label = balanceLabel,
                        value = balanceValue,
                        borderWidth = borderWidth,
                        modifier = Modifier.weight(1f),
                        stacked = stacked,
                    )
                    PipBoyTelemetryCell(
                        label = crtLabel,
                        value = crtValue,
                        borderWidth = borderWidth,
                        modifier = Modifier.weight(1f),
                        stacked = stacked,
                        contentDescriptionOverride = crtContentDescription,
                    )
                }
            }
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(contentPadding),
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PipBoyTelemetryCell(
                    label = posLabel,
                    value = posValue,
                    borderWidth = borderWidth,
                    modifier = Modifier.weight(1.1f),
                )
                PipBoyLinkGaugeCell(
                    status = presenceStatus,
                    statusLabel = presenceStatusLabel,
                    simTelemetry = simTelemetry,
                    borderWidth = borderWidth,
                    modifier = Modifier.weight(1.15f),
                )
                PipBoyTelemetryCell(
                    label = balanceLabel,
                    value = balanceValue,
                    borderWidth = borderWidth,
                    modifier = Modifier.weight(0.9f),
                )
                PipBoyTelemetryCell(
                    label = crtLabel,
                    value = crtValue,
                    borderWidth = borderWidth,
                    modifier = Modifier.weight(0.75f),
                    contentDescriptionOverride = crtContentDescription,
                )
            }
        }
    }
}

@Composable
private fun PipBoyRailTelemetryBlock(
    session: ViewerSession,
    balanceValue: String,
    crtStatus: CrtStatus,
    borderWidth: Dp,
    modifier: Modifier = Modifier,
) {
    val presence by session.presenceConfig.collectAsStateWithLifecycle()
    val simTelemetry by session.simTelemetry.collectAsStateWithLifecycle()
    val positionValue = collectPipBoyCoordinates(session)
    val status = presence.status
    val statusLabel = status.localizedShortLabel().uppercase(Locale.getDefault())
    val isRtlLayout = LocalLayoutDirection.current == LayoutDirection.Rtl
    val balanceLabel = formatPipBoyBalanceLabel(isRtlLayout = isRtlLayout)
    val crtValue = pipBoyCrtTelemetryValue(crtStatus)
    val crtContentDescription = pipBoyCrtTelemetryContentDescription(crtStatus)
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
    ) {
        PipBoyTelemetryCell(
            label = stringResource(R.string.shell_pipboy_telemetry_pos),
            value = positionValue,
            borderWidth = borderWidth,
            modifier = Modifier.fillMaxWidth(),
            stacked = true,
        )
        PipBoyLinkGaugeCell(
            status = status,
            statusLabel = statusLabel,
            simTelemetry = simTelemetry,
            borderWidth = borderWidth,
            modifier = Modifier.fillMaxWidth(),
            stacked = true,
        )
        PipBoyTelemetryCell(
            label = balanceLabel,
            value = balanceValue,
            borderWidth = borderWidth,
            modifier = Modifier.fillMaxWidth(),
            stacked = true,
        )
        PipBoyTelemetryCell(
            label = stringResource(R.string.shell_pipboy_telemetry_crt),
            value = crtValue,
            borderWidth = borderWidth,
            modifier = Modifier.fillMaxWidth(),
            stacked = true,
            contentDescriptionOverride = crtContentDescription,
        )
    }
}

@Composable
private fun PipBoyTelemetryCell(
    label: String,
    value: String,
    borderWidth: Dp,
    modifier: Modifier = Modifier,
    stacked: Boolean = false,
    contentDescriptionOverride: String? = null,
) {
    val cs = MaterialTheme.colorScheme
    val cellShape = RoundedCornerShape(LocalLinkpointLayout.current.cornerSmall)
    val spokenValue = if (value == "—") {
        stringResource(R.string.shell_pipboy_telemetry_unavailable)
    } else {
        value
    }
    val cellDescription = contentDescriptionOverride
        ?: stringResource(R.string.shell_pipboy_telemetry_cell_cd, label, spokenValue)
    val highContrast = LocalHighContrastEnabled.current
    val cellBackground = remember(cs, highContrast) {
        cs.subtleContainerTint(ContainerTone.PRIMARY, highContrast = highContrast)
    }
    val cellModifier = modifier
        .background(cellBackground, cellShape)
        .themedBorder(color = cs.outlineVariant, width = borderWidth, shape = cellShape)
        .semantics(mergeDescendants = true) {
            contentDescription = cellDescription
        }
        .padding(horizontal = LocalLinkpointDensity.current.compactSpacing, vertical = if (stacked) 3.dp else LocalLinkpointDensity.current.microSpacing)
    if (stacked) {
        Column(
            modifier = cellModifier,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                softWrap = false,
                textAlign = TextAlign.Start,
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                text = value,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = cs.primary,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Start,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    } else {
        Row(
            modifier = cellModifier,
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                softWrap = false,
            )
            Text(
                text = value,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = cs.primary,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.End,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun PipBoyLinkGaugeCell(
    status: PresenceStatus,
    statusLabel: String,
    simTelemetry: SimTelemetry,
    borderWidth: Dp,
    modifier: Modifier = Modifier,
    stacked: Boolean = false,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val highContrast = LocalHighContrastEnabled.current
    val contrastTokens = remember(cs, lp.isLight, lp.trackOutline, highContrast) {
        resolvePipBoyRuntimeContrastTokens(
            colorScheme = cs,
            isLight = lp.isLight,
            trackOutline = lp.trackOutline,
            highContrast = highContrast,
        )
    }
    val cellBackground = remember(cs, highContrast) {
        cs.subtleContainerTint(ContainerTone.PRIMARY, highContrast = highContrast)
    }
    val cellShape = RoundedCornerShape(LocalLinkpointLayout.current.cornerSmall)
    val linkLabel = stringResource(R.string.shell_design_pack_link)
    val filledBars = resolvePipBoyLinkGaugeBars(status, simTelemetry)
    val linkDescription = stringResource(
        R.string.shell_pipboy_telemetry_link_cd,
        linkLabel,
        statusLabel,
        filledBars,
        PIPBOY_LINK_GAUGE_BAR_COUNT,
    )
    Column(
        modifier = modifier
            .background(cellBackground, cellShape)
            .themedBorder(color = cs.outlineVariant, width = borderWidth, shape = cellShape)
            .semantics(mergeDescendants = true) {
                contentDescription = linkDescription
            }
            .padding(horizontal = LocalLinkpointDensity.current.compactSpacing, vertical = 3.dp),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
    ) {
        if (stacked) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = linkLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    softWrap = false,
                    textAlign = TextAlign.Start,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    text = statusLabel,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = cs.primary,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Start,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = linkLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    softWrap = false,
                )
                Text(
                    text = statusLabel,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = cs.primary,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.End,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("shell_pipboy_link_gauge_bars"),
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
        ) {
            for (i in 0 until PIPBOY_LINK_GAUGE_BAR_COUNT) {
                val filled = i < filledBars
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(4.dp)
                        .background(
                            if (filled) cs.primary else contrastTokens.linkGaugeEmptyBar,
                        )
                        .testTag(if (filled) "shell_pipboy_link_bar_filled_$i" else "shell_pipboy_link_bar_empty_$i"),
                )
            }
        }
    }
}

private data class PipBoyRailLayoutBudget(
    val dockTelemetryInRail: Boolean,
    val railBudget: PipBoyRailChromeBudget,
)

@Composable
private fun rememberPipBoyRailLayoutBudget(
    state: ShellChromeState,
    useStartRail: Boolean,
    mergeHeaderIntoRail: Boolean,
    collapseHeaderToSingleLine: Boolean,
    railAvailableHeight: Dp,
    railBaseGap: Dp,
    dividerThickness: Dp,
    fontScale: Float,
    primaryItemMinHeight: Dp,
    railLabelLineHeight: Dp,
    telemetryLineHeight: Dp,
    telemetrySpacing: Dp,
): PipBoyRailLayoutBudget {
    val activeSafetyPillCount = if (mergeHeaderIntoRail) {
        rememberActiveCompactRailSafetyPillCount(state)
    } else {
        0
    }
    val safetyPillSpacing = LocalLinkpointDensity.current.microSpacing.coerceAtMost(
        SHELL_COMPACT_RAIL_HEADER_STACK_GAP,
    )
    val dockTelemetryInRail = useStartRail && (
        mergeHeaderIntoRail ||
            collapseHeaderToSingleLine ||
            shouldDockPipBoyTelemetryInRail(
                useStartRail = useStartRail,
                availableRailHeight = railAvailableHeight,
                baseGap = railBaseGap,
                mergeHeaderIntoRail = mergeHeaderIntoRail,
                dividerThickness = dividerThickness,
                fontScale = fontScale,
                itemCount = state.navLayout.wideItems.size,
                primaryItemMinHeight = primaryItemMinHeight,
                labelLineHeight = railLabelLineHeight,
                telemetryLineHeight = telemetryLineHeight,
                telemetrySpacing = telemetrySpacing,
                activeSafetyPillCount = activeSafetyPillCount,
                safetyPillSpacing = safetyPillSpacing,
            )
        )
    val railBudget = resolvePipBoyRailChromeBudget(
        baseGap = railBaseGap,
        mergeHeaderIntoRail = mergeHeaderIntoRail,
        dockTelemetryInRail = dockTelemetryInRail,
        dividerThickness = dividerThickness,
        fontScale = fontScale,
        telemetryLineHeight = telemetryLineHeight,
        telemetrySpacing = telemetrySpacing,
        activeSafetyPillCount = activeSafetyPillCount,
        safetyPillSpacing = safetyPillSpacing,
    )
    return PipBoyRailLayoutBudget(
        dockTelemetryInRail = dockTelemetryInRail,
        railBudget = railBudget,
    )
}
