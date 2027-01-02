package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.opaqueContainerColors
import app.linkpoint.viewer.ui.components.FrostedBackdropScope
import app.linkpoint.viewer.ui.components.LinkpointSnackbarHost
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.resolveThemedDividerStyle
import app.linkpoint.viewer.ui.components.themedLiquidGlass

internal val LIQUID_GLASS_DOCK_OVERFLOW_CHEVRON_INSET: Dp = 10.dp

/**
 * Resolves a WCAG 2.2 AA non-text contrast (>= [minRatio], defaulting to [ResolvedLook.chromeFloor])
 * divider color for frosted/glass start rails, using [ResolvedLook.liquidGlassRimBorder] under
 * active frosted glass and a contrast-verified divider over opaque [surfaceColor] when glass
 * effects are disabled or downgraded (such as in High Contrast mode).
 */
internal fun resolveLiquidGlassRailDividerColor(
    colorScheme: ColorScheme,
    look: ResolvedLook,
    glassEnabled: Boolean,
    surfaceColor: Color = colorScheme.surfaceContainerHigh,
    minRatio: Double = look.chromeFloor,
): Color = if (look.surfaceTreatment == SurfaceTreatment.FROSTED && glassEnabled) {
    look.liquidGlassRimBorder
} else {
    ColorContrast.ensureMinContrast(
        fg = colorScheme.outlineVariant,
        bg = surfaceColor.copy(alpha = 1f),
        minRatio = minRatio,
    )
}

/**
 * 11. Liquid Glass: luminous floating frosted capsule canopy & bottom navigation island
 * backed by AGSL Fresnel refraction shaders on API 33+ (with smooth specular glass fallback
 * on API 26–32 and full support for the user's Glass Effects toggle).
 *
 * Renders destination [content] full-bleed edge-to-edge inside a root overlay [Box] and floats
 * translucent glass chrome above it, publishing measured chrome insets via
 * [LocalShellOverlayInsets] so non-World scrollable screens pad content clear of the capsules
 * while [WorldScreen] remains 100% edge-to-edge.
 */
@Composable
internal fun LiquidGlassShell(
    state: ShellChromeState,
    content: @Composable () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val layout = state.layout
    val look = state.look
    val navShape = look.navIndicatorShape
    val spacingUnit = layout.spacingUnit
    val listSpacing = look.listSpacing
    val packGeometry = state.packGeometry
    val panelGap = packGeometry.panelGapDp.dp
    val dockBarHeight = packGeometry.dockBarHeightDp.dp
    val glassEnabled = LocalGlassEffectsEnabled.current
    val imeVisible = rememberEffectiveImeVisible()
    val density = LocalDensity.current
    val chromeRuleWidth = resolveShellRuleWidth(layout.borderWidth)
    val glassRimWidth = if (look.highContrast) look.controlBorderWidth else chromeRuleWidth
    val chromeElevation = resolveShellChromeElevation(
        shadowPolicy = look.shadowPolicy,
        cardElevation = look.cardElevation,
        surfaceTreatment = look.surfaceTreatment,
        glassEnabled = glassEnabled,
    )
    val glassContainerShape = RoundedCornerShape(layout.cornerLarge)
    val compactPolicy = rememberShellCompactHeightPolicy(state)
    val collapseHeader = rememberShouldCollapseShellHeader(compactPolicy, state)
    val dockPillRadius = 999.dp
    val dockPillShape = RoundedCornerShape(dockPillRadius)
    val isWorldDestination = state.selectedDestination == NavDestination.WORLD
    val keypadActive = LocalKeypadMode.current.isKeypadActive
    val effectiveNavChrome = resolveEffectiveNavChrome(
        requested = NavChrome.LIQUID_GLASS,
        keypadActive = keypadActive,
    )
    val bookLeadingPaneWidthDp = rememberBookLeadingPaneWidthDp(state.viewportWidthDp)
    val splitDividerThicknessDp = resolveThemedDividerStyle(
        look = look,
        style = ThemedDividerStyle.SINGLE,
        highContrast = look.highContrast,
    ).thickness
    // LiquidGlass compact-height book foldables use the floating start rail (canopy
    // constrained between rail and hinge) instead of a leading-pane bottom dock.
    // Shared compact-height policy stays unchanged for other shells.
    val effectiveCompactPolicy = resolveEffectiveShellCompactHeightPolicy(
        effectiveNavChrome = effectiveNavChrome,
        keypadActive = keypadActive,
        hasBookLeadingPane = bookLeadingPaneWidthDp != null,
        isCompactHeight = state.isCompactHeight,
        compactPolicy = compactPolicy,
    )
    val useBookCompactRail = effectiveCompactPolicy.useStartRail && !compactPolicy.useStartRail
    val useStartRail = effectiveCompactPolicy.useStartRail
    val renderedNavChromeMode = if (useStartRail) {
        RenderedNavChromeMode.START_RAIL
    } else {
        RenderedNavChromeMode.COMPACT_BAR
    }
    val showBottomDock = !effectiveCompactPolicy.hideBottomBar && !imeVisible
    val bookDockWidthDp = if (!useStartRail) bookLeadingPaneWidthDp else null
    val dockAvailableWidthDp = rememberFloatingDockAvailableWidthDp(
        outerHorizontalMarginDp = panelGap,
        bookDockWidthDp = bookDockWidthDp,
        viewportWidthDp = state.viewportWidthDp,
    )
    val forceScrollBookDock = bookDockWidthDp != null && shouldScrollCompactNavBar(
        windowWidthDp = dockAvailableWidthDp,
        fontScale = currentEffectiveFontScale(),
    )
    var topBarHeightPx by remember { mutableIntStateOf(0) }
    var topBarCapsuleWidthPx by remember { mutableIntStateOf(0) }
    var mergedErrorBannerHeightPx by remember { mutableIntStateOf(0) }
    var bottomDockHeightPx by remember { mutableIntStateOf(0) }
    var dockSurfaceHeightPx by remember { mutableIntStateOf(0) }
    var startRailWidthPx by remember { mutableIntStateOf(0) }
    val dockDensity = LocalLinkpointDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val liquidBarHorizontalPadding = (spacingUnit * 0.5f).coerceIn(4.dp, 8.dp)
    val liquidInterTabSpacing = (listSpacing * 0.25f).coerceIn(2.dp, 4.dp)
    val liquidTabHorizontalPadding = 2.dp
    val liquidDockVerticalPadding = if (state.isUltraCompactWidth) 0.dp else dockDensity.microSpacing
    val measuredDockSurfaceHeight = if (dockSurfaceHeightPx > 0) {
        with(density) { dockSurfaceHeightPx.toDp() }
    } else {
        0.dp
    }
    val liquidDockEndcapHorizontalInset = rememberFloatingCapsuleDockHorizontalInset(
        dockBarHeight = dockBarHeight,
        tabVerticalPadding = liquidDockVerticalPadding,
        dockVerticalPadding = liquidDockVerticalPadding,
        minHorizontalPadding = liquidBarHorizontalPadding,
        measuredDockHeight = measuredDockSurfaceHeight,
        iconSize = 19.dp,
        iconLabelSpacing = LocalLinkpointLook.current.densityTokens.microSpacing,
    )
    // Inner capsule width trips the compact scroll threshold at a 360dp
    // viewport even when every label fits an equal slot; keep the six-tab
    // bar fully visible when labels fit after reserving the capsule endcap
    // insets. Book posture keeps threshold scroll.
    val liquidPreferNonScrollWhenLabelsFit = shouldPreferNonScrollFloatingDock(
        bookDockWidthDp = bookDockWidthDp,
        dockAvailableWidthDp = dockAvailableWidthDp,
        contentPadding = PaddingValues(
            horizontal = liquidDockEndcapHorizontalInset,
            vertical = liquidDockVerticalPadding,
        ),
        layoutDirection = layoutDirection,
        interTabSpacing = liquidInterTabSpacing,
        itemCount = state.navLayout.compactItems.size,
        minTouchTarget = dockDensity.minTouchTarget,
    )

    val errorBannerActive = rememberErrorRecoveryBannerActive(state.host)
    val mergedHeaderErrorBannerActive = compactPolicy.mergeHeaderIntoRail && errorBannerActive

    val topOverlayInsetDp = when {
        !compactPolicy.mergeHeaderIntoRail -> with(density) { topBarHeightPx.toDp() }
        mergedHeaderErrorBannerActive -> with(density) { mergedErrorBannerHeightPx.toDp() }
        else -> 0.dp
    }
    val bottomOverlayInsetDp = if (showBottomDock) with(density) { bottomDockHeightPx.toDp() } else 0.dp
    val startOverlayInsetDp = if (useStartRail) with(density) { startRailWidthPx.toDp() } else 0.dp
    val horizontalSplitLeadingPaneWidthDp = resolveHorizontalSplitLeadingPaneWidthDp(
        splitMode = state.splitMode,
        isSplitCockpitOpen = state.isSplitCockpitOpen,
        containerWidthDp = state.viewportWidthDp ?: rememberWindowWidthDp(),
        bookLeadingPaneWidthDp = bookLeadingPaneWidthDp,
        dividerWidthDp = splitDividerThicknessDp,
        floatingStartInsetDp = if (useStartRail) startOverlayInsetDp else 0.dp,
    )

    val isHorizontalSplit = state.isSplitCockpitOpen &&
        (state.splitMode == SplitCockpitMode.BOOK || state.splitMode == SplitCockpitMode.WIDE_HORIZONTAL)
    val useTopCenterCanopyClearance = isWorldDestination &&
        useStartRail &&
        !compactPolicy.mergeHeaderIntoRail &&
        !isHorizontalSplit &&
        bookLeadingPaneWidthDp == null &&
        !errorBannerActive
    val topCenterClearance = if (useTopCenterCanopyClearance && topOverlayInsetDp > 0.dp) {
        val measuredCanopyWidthDp = if (topBarCapsuleWidthPx > 0) {
            with(density) { topBarCapsuleWidthPx.toDp() }
        } else {
            LIQUID_GLASS_WIDE_CANOPY_MAX_WIDTH
        }
        ShellTopCenterClearance(
            heightDp = topOverlayInsetDp,
            occupiedWidthDp = measuredCanopyWidthDp,
            contentStartOffsetDp = startOverlayInsetDp,
            includesTopSafeArea = true,
        )
    } else {
        ShellTopCenterClearance.Zero
    }
    val floatingTopOverlayInsetDp = if (useTopCenterCanopyClearance) 0.dp else topOverlayInsetDp

    val topInsetReporter = LocalShellTopOverlayInsetReporter.current
    val topCenterClearanceReporter = LocalShellTopCenterClearanceReporter.current
    val reportedFullWidthTopInsetDp = if (topCenterClearanceReporter != null) {
        floatingTopOverlayInsetDp
    } else {
        topOverlayInsetDp
    }
    DisposableEffect(topInsetReporter, reportedFullWidthTopInsetDp) {
        topInsetReporter?.invoke(reportedFullWidthTopInsetDp)
        onDispose {
            topInsetReporter?.invoke(0.dp)
        }
    }
    DisposableEffect(topCenterClearanceReporter, topCenterClearance) {
        topCenterClearanceReporter?.invoke(topCenterClearance)
        onDispose {
            topCenterClearanceReporter?.invoke(ShellTopCenterClearance.Zero)
        }
    }

    val overlayInsets = remember(startOverlayInsetDp, floatingTopOverlayInsetDp, bottomOverlayInsetDp) {
        PaddingValues(
            start = startOverlayInsetDp,
            top = floatingTopOverlayInsetDp,
            bottom = bottomOverlayInsetDp,
        )
    }

    val topCoversLeadingPaneOnly = horizontalSplitLeadingPaneWidthDp != null ||
        (isHorizontalSplit && useStartRail)
    val bottomCoversLeadingPaneOnly = bookDockWidthDp != null
    val coveredSafeAreaSides = resolveFloatingChromeCoveredSafeAreaSides(
        hasTopOverlayInset = floatingTopOverlayInsetDp > 0.dp,
        hasBottomOverlayInset = bottomOverlayInsetDp > 0.dp,
        hasStartOverlayInset = startOverlayInsetDp > 0.dp,
        topCoversLeadingPaneOnly = topCoversLeadingPaneOnly,
        bottomCoversLeadingPaneOnly = bottomCoversLeadingPaneOnly,
    )
    val coveredSafeAreaInsets = coveredSafeAreaSides?.let { safeAreaChromeInsets().only(it) }

    var uncoveredSafeAreaSides: WindowInsetsSides = WindowInsetsSides.End
    if (floatingTopOverlayInsetDp <= 0.dp) {
        uncoveredSafeAreaSides += WindowInsetsSides.Top
    }
    if (bottomOverlayInsetDp <= 0.dp) {
        uncoveredSafeAreaSides += WindowInsetsSides.Bottom
    }
    if (startOverlayInsetDp <= 0.dp) {
        uncoveredSafeAreaSides += WindowInsetsSides.Start
    }
    val uncoveredSafeAreaInsets = safeAreaChromeInsets().only(uncoveredSafeAreaSides)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .testTag("shell_liquid_glass_root"),
    ) {
        // Full-bleed destination content layer underneath floating glass chrome.
        // WorldScreen renders edge-to-edge without any opaque shell background bands;
        // non-World screens keep cs.background edge-to-edge behind translucent system bars
        // while padding and consuming uncovered safe-area edges before imePadding().
        // Consume only the safe-area chrome edges already included in LocalShellOverlayInsets so
        // downstream consumers combining WindowInsets.safeDrawing or safeBottomBarPadding() with
        // LocalShellOverlayInsets do not double-count system bar or cutout padding.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .then(
                    if (!isWorldDestination) {
                        Modifier
                            .background(cs.background)
                            .windowInsetsPadding(uncoveredSafeAreaInsets)
                            .consumeWindowInsets(uncoveredSafeAreaInsets)
                    } else {
                        Modifier
                    },
                )
                .imePadding()
                .then(
                    if (coveredSafeAreaInsets != null) {
                        Modifier.consumeWindowInsets(coveredSafeAreaInsets)
                    } else {
                        Modifier
                    },
                ),
        ) {
            CompositionLocalProvider(
                LocalShellOverlayInsets provides overlayInsets,
                LocalShellTopCenterClearance provides topCenterClearance,
                LocalShellLeadingPaneBottomDock provides (showBottomDock && bookDockWidthDp != null),
                LocalShellCompactHeightPolicy provides effectiveCompactPolicy,
                LocalRenderedNavChromeMode provides renderedNavChromeMode,
            ) {
                content()
            }
        }

        // Floating wide navigation rail on start edge (landscape phone / tablet)
        if (useStartRail) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .onSizeChanged { startRailWidthPx = it.width }
                    .safeStartRailPadding()
                    .padding(start = panelGap, top = panelGap, bottom = panelGap),
            ) {
                Box(
                    modifier = Modifier
                        .width(rememberAdaptiveRailWidth(rememberLiquidGlassRailBaseWidth(state, isWorldDestination)))
                        .wrapContentHeight()
                        .shadow(chromeElevation, glassContainerShape)
                        .themedLiquidGlass(
                            cornerRadius = layout.cornerLarge,
                            alpha = 0.78f,
                            refractionStrength = 1.0f,
                            rimWidth = glassRimWidth,
                        )
                        .clip(glassContainerShape)
                        .testTag("shell_liquid_glass_rail"),
                ) {
                    FrostedBackdropScope(
                        active = true,
                        containerTint = cs.surfaceContainerHigh,
                        rawContentColor = look.liquidGlassForeground,
                        glassAlpha = 0.78f,
                        refractionStrength = 1.0f,
                    ) {
                        val railBaseGap = (panelGap * 0.4f).coerceIn(4.dp, 6.dp)
                        val railBudget = rememberLiquidGlassRailChromeBudget(state, railBaseGap, compactPolicy.mergeHeaderIntoRail, chromeRuleWidth)
                        val effectiveFontScale = currentEffectiveFontScale()
                        val railLabelLineHeight = currentRailLabelLineHeight()
                        ScrollableShellRail(
                            modifier = Modifier.fillMaxWidth(),
                            applySystemBarPadding = false,
                            contentPadding = PaddingValues(
                                vertical = LocalLinkpointDensity.current.listSpacing,
                                horizontal = LocalLinkpointDensity.current.microSpacing,
                            ),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            baseGap = railBaseGap,
                            itemCount = state.navLayout.wideItems.size,
                            baseItemHeight = 64.dp,
                            baseHeaderHeight = railBudget.baseHeaderHeight,
                            primaryItemMinHeight = resolveVerticalRailItemMinHeight(
                                fontScale = effectiveFontScale,
                                labelLineHeight = railLabelLineHeight,
                            ),
                            minHeaderHeight = railBudget.minHeaderHeight,
                            extraFixedHeight = railBudget.extraFixedHeight,
                            labelLineHeight = railLabelLineHeight,
                            overflowFadeColor = cs.surfaceContainerHigh,
                            surfaceTreatment = look.surfaceTreatment,
                            fillMaxHeight = false,
                        ) {
                            val isCompressed = fitMetrics.compressionPass > 0
                            if (compactPolicy.mergeHeaderIntoRail) {
                                ShellCompactRailHeaderSection(state = state)
                                ThemedHorizontalDivider(
                                    thickness = chromeRuleWidth,
                                    color = resolveLiquidGlassRailDividerColor(
                                        colorScheme = cs,
                                        look = look,
                                        glassEnabled = glassEnabled,
                                    ),
                                    modifier = Modifier.testTag("shell_liquid_glass_rail_header_divider"),
                                )
                            }
                            state.navLayout.wideItems.forEach { dest ->
                                val active = state.isWideDestinationActive(dest)
                                val itemModifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 48.dp)
                                    .railItemModifier(selected = active, destination = dest)
                                    .then(
                                        if (active) {
                                            Modifier
                                                .clip(navShape)
                                                .background(cs.opaqueContainerColors(ContainerTone.PRIMARY).container)
                                        } else {
                                            Modifier.clip(navShape)
                                        },
                                    )
                                    .shellTabSelectable(
                                        selected = active,
                                        shape = navShape,
                                        onClick = { state.onSelectDestination(dest) },
                                    )
                                    .shellChatDropTarget(state, dest, navShape)
                                    .padding(
                                        vertical = if (isCompressed) 2.dp else LocalLinkpointDensity.current.compactSpacing,
                                        horizontal = if (isCompressed) 2.dp else LocalLinkpointDensity.current.microSpacing,
                                    )
                                    .testTag("nav_tab_${dest.testTagKey}")
                                Column(
                                    modifier = itemModifier,
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = if (isCompressed) {
                                        Arrangement.Center
                                    } else {
                                        Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing)
                                    },
                                ) {
                                    ShellBadgedTabIcon(
                                        destination = dest,
                                        badgeCount = state.badgeCount(dest),
                                        tint = if (active) cs.onPrimaryContainer else look.liquidGlassSecondaryForeground,
                                        iconSize = if (isCompressed) 18.dp else 20.dp,
                                        active = active,
                                    )
                                    Text(
                                        text = localizedTabLabel(dest, useRailLabel = true),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                        color = if (active) cs.onPrimaryContainer else look.liquidGlassSecondaryForeground,
                                        textAlign = TextAlign.Center,
                                        softWrap = true,
                                        maxLines = if (isCompressed) 1 else 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Floating top canopy capsule (omitted when merged into the start rail on wide compact-height viewports)
        if (compactPolicy.mergeHeaderIntoRail) {
            val mergedBannerMaxWidthDp = resolveBookLeadingPaneCanopyMaxWidth(
                bookLeadingPaneWidthDp = horizontalSplitLeadingPaneWidthDp,
                useStartRail = useStartRail,
                startRailWidthDp = startOverlayInsetDp,
            )
            ShellTopBarFrame(
                host = state.host,
                applyStatusBarsPadding = false,
                clampToBookLeadingPane = false,
                availableWidthDpOverride = mergedBannerMaxWidthDp,
                modifier = Modifier.bookLeadingPaneOverlayHost(
                    boxScope = this,
                    bookLeadingPaneWidthDp = horizontalSplitLeadingPaneWidthDp,
                    bookAlignment = Alignment.TopStart,
                    defaultAlignment = Alignment.TopCenter,
                    startOffsetDp = if (useStartRail) startOverlayInsetDp else 0.dp,
                    verticalSafeAreaSide = WindowInsetsSides.Top,
                    applySafeAreaPadding = mergedHeaderErrorBannerActive,
                    startEdgeCovered = useStartRail,
                    onSizeChanged = { mergedErrorBannerHeightPx = it.height },
                ),
            ) {}
        } else {
            val useLeadingPaneTopChrome = horizontalSplitLeadingPaneWidthDp != null
            val leadingRailCanopyMaxWidth = if (useLeadingPaneTopChrome && useStartRail) {
                resolveBookLeadingPaneCanopyMaxWidth(
                    bookLeadingPaneWidthDp = horizontalSplitLeadingPaneWidthDp,
                    useStartRail = true,
                    startRailWidthDp = startOverlayInsetDp,
                    horizontalPadding = panelGap * 2,
                )
            } else {
                null
            }
            val resolvedLeadingCanopyMaxWidthDp = when {
                leadingRailCanopyMaxWidth != null && state.isWide -> minOf(LIQUID_GLASS_WIDE_CANOPY_MAX_WIDTH, leadingRailCanopyMaxWidth)
                leadingRailCanopyMaxWidth != null -> leadingRailCanopyMaxWidth
                else -> horizontalSplitLeadingPaneWidthDp
            }
            ShellTopBarFrame(
                host = state.host,
                applyStatusBarsPadding = false,
                clampToBookLeadingPane = false,
                availableWidthDpOverride = resolvedLeadingCanopyMaxWidthDp,
                modifier = Modifier.bookLeadingPaneOverlayHost(
                    boxScope = this,
                    bookLeadingPaneWidthDp = horizontalSplitLeadingPaneWidthDp,
                    bookAlignment = Alignment.TopStart,
                    defaultAlignment = Alignment.TopCenter,
                    startOffsetDp = if (useStartRail) startOverlayInsetDp else 0.dp,
                    verticalSafeAreaSide = WindowInsetsSides.Top,
                    applySafeAreaPadding = true,
                    startEdgeCovered = useStartRail,
                    onSizeChanged = { topBarHeightPx = it.height },
                ),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            horizontal = panelGap,
                            vertical = if (collapseHeader) 0.dp else LocalLinkpointDensity.current.microSpacing,
                        ),
                    contentAlignment = if (useLeadingPaneTopChrome) Alignment.TopStart else Alignment.TopCenter,
                ) {
                    Box(
                        modifier = Modifier
                            .then(
                                when {
                                    leadingRailCanopyMaxWidth != null -> {
                                        val maxCanopyWidth = if (state.isWide) {
                                            minOf(LIQUID_GLASS_WIDE_CANOPY_MAX_WIDTH, leadingRailCanopyMaxWidth)
                                        } else {
                                            leadingRailCanopyMaxWidth
                                        }
                                        Modifier.widthIn(max = maxCanopyWidth).fillMaxWidth()
                                    }

                                    state.isWide -> Modifier.widthIn(max = LIQUID_GLASS_WIDE_CANOPY_MAX_WIDTH).fillMaxWidth()

                                    state.isUltraCompactWidth && isWorldDestination -> {
                                        Modifier.widthIn(max = 208.dp).fillMaxWidth()
                                    }

                                    else -> Modifier.fillMaxWidth()
                                },
                            )
                            .onSizeChanged { topBarCapsuleWidthPx = it.width }
                            .shadow(chromeElevation, glassContainerShape)
                            .themedLiquidGlass(
                                cornerRadius = layout.cornerLarge,
                                alpha = 0.80f,
                                refractionStrength = 1.0f,
                                rimWidth = glassRimWidth,
                            )
                            .clip(glassContainerShape)
                            .testTag("shell_liquid_glass_topbar"),
                    ) {
                        FrostedBackdropScope(
                            active = true,
                            containerTint = cs.surfaceContainerHigh,
                            rawContentColor = look.liquidGlassForeground,
                            glassAlpha = 0.80f,
                            refractionStrength = 1.0f,
                        ) {
                            ShellHeaderRow(
                                state = state,
                                titleStyle = MaterialTheme.typography.titleMedium,
                                titleColor = look.liquidGlassForeground,
                                titleFontWeight = FontWeight.SemiBold,
                                titleLetterSpacing = layout.headerLetterSpacing.sp,
                                subtitleColor = look.liquidGlassSecondaryForeground,
                                collapseToSingleLine = collapseHeader,
                                trailingActions = {
                                    HeaderActionIcons(
                                        state = state,
                                        forceCollapseSecondary = state.isWide || bookDockWidthDp != null || useBookCompactRail,
                                    )
                                },
                                modifier = Modifier.padding(
                                    start = if (state.isUltraCompactWidth) LocalLinkpointDensity.current.screenPadding else LocalLinkpointDensity.current.sectionSpacing,
                                    end = if (state.isUltraCompactWidth) LocalLinkpointDensity.current.microSpacing else LocalLinkpointDensity.current.compactSpacing,
                                    top = if (collapseHeader) 0.dp else 2.dp,
                                    bottom = if (collapseHeader) 0.dp else 2.dp,
                                ),
                            )
                        }
                    }
                }
            }
        }

        // Floating snackbar host positioned cleanly above the floating bottom dock, navigation bar, or IME
        val snackbarHorizontalSides = resolveBookLeadingPaneHorizontalSafeAreaSides(
            bookLeadingPaneClamped = bookLeadingPaneWidthDp != null,
            startEdgeCovered = startOverlayInsetDp > 0.dp,
        )
        val baseSnackbarInsets = safeSnackbarInsets()
            .only(WindowInsetsSides.Bottom)
            .union(WindowInsets(bottom = bottomOverlayInsetDp))
        val snackbarWindowInsets = if (snackbarHorizontalSides != null) {
            baseSnackbarInsets.union(safeAreaChromeInsets().only(snackbarHorizontalSides))
        } else {
            baseSnackbarInsets
        }
        LinkpointSnackbarHost(
            hostState = state.snack,
            modifier = Modifier.bookLeadingPaneOverlayHost(
                boxScope = this,
                bookLeadingPaneWidthDp = bookLeadingPaneWidthDp,
                bookAlignment = Alignment.BottomStart,
                defaultAlignment = Alignment.BottomCenter,
                startOffsetDp = startOverlayInsetDp,
            ),
            windowInsets = snackbarWindowInsets,
            applyWorldBottomClearance = true,
        )

        // Floating pill bottom dock (compact portrait / non-wide, hidden when IME is visible)
        if (showBottomDock) {
            val dockOuterVerticalPadding = if (state.isUltraCompactWidth) {
                0.dp
            } else {
                (panelGap * 0.5f).coerceAtLeast(4.dp)
            }
            Box(
                modifier = Modifier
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
                    .padding(horizontal = panelGap, vertical = dockOuterVerticalPadding),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = dockBarHeight)
                        .onSizeChanged { dockSurfaceHeightPx = it.height }
                        .shadow(chromeElevation, dockPillShape)
                        .themedLiquidGlass(
                            cornerRadius = dockPillRadius,
                            alpha = 0.82f,
                            refractionStrength = 1.1f,
                            rimWidth = glassRimWidth,
                        )
                        .clip(dockPillShape)
                        .testTag("shell_liquid_glass_dock"),
                ) {
                    FrostedBackdropScope(
                        active = true,
                        containerTint = cs.surfaceContainerHigh,
                        rawContentColor = look.liquidGlassForeground,
                        glassAlpha = 0.82f,
                        refractionStrength = 1.1f,
                    ) {
                        AdaptiveCompactNavBar(
                            items = state.navLayout.compactItems,
                            selectedItem = state.navLayout.compactSelectionFor(state.selectedDestination),
                            contentPadding = PaddingValues(
                                horizontal = liquidDockEndcapHorizontalInset,
                                vertical = liquidDockVerticalPadding,
                            ),
                            horizontalArrangement = Arrangement.spacedBy(liquidInterTabSpacing),
                            scrollHorizontalArrangement = Arrangement.spacedBy((listSpacing * 0.4f).coerceIn(2.dp, 6.dp)),
                            forceScroll = forceScrollBookDock,
                            availableWidthDp = dockAvailableWidthDp,
                            overflowFadeColor = cs.surfaceContainerHigh,
                            surfaceTreatment = look.surfaceTreatment,
                            overflowChevronInset = liquidDockEndcapHorizontalInset,
                            overflowChevronTint = look.liquidGlassForeground,
                            overflowLabelStyle = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                            overflowTabHorizontalPadding = liquidTabHorizontalPadding,
                            preferNonScrollWhenLabelsFit = liquidPreferNonScrollWhenLabelsFit,
                        ) { dest, itemModifier, isScrollable ->
                            LiquidGlassDockTabItem(
                                state = state,
                                dest = dest,
                                navShape = navShape,
                                liquidTabHorizontalPadding = liquidTabHorizontalPadding,
                                isScrollable = isScrollable,
                                modifier = itemModifier,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LiquidGlassDockTabItem(
    state: ShellChromeState,
    dest: NavDestination,
    navShape: Shape,
    liquidTabHorizontalPadding: Dp,
    isScrollable: Boolean,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = state.look
    val active = state.navLayout.compactSelectionFor(state.selectedDestination) == dest
    Column(
        modifier = modifier
            .defaultMinSize(minHeight = 48.dp)
            .then(
                if (active) {
                    Modifier
                        .clip(navShape)
                        .background(cs.opaqueContainerColors(ContainerTone.PRIMARY).container)
                } else {
                    Modifier.clip(navShape)
                },
            )
            .shellTabSelectable(
                selected = active,
                shape = navShape,
                onClick = { state.onSelectDestination(dest) },
            )
            .padding(
                vertical = if (state.isUltraCompactWidth) 0.dp else LocalLinkpointDensity.current.microSpacing,
                horizontal = if (isScrollable) LocalLinkpointDensity.current.listSpacing else liquidTabHorizontalPadding,
            )
            .testTag("nav_tab_${dest.testTagKey}"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
    ) {
        ShellBadgedTabIcon(
            destination = dest,
            badgeCount = state.badgeCount(dest),
            tint = if (active) cs.onPrimaryContainer else look.liquidGlassSecondaryForeground,
            iconSize = 19.dp,
            active = active,
        )
        Text(
            text = localizedTabLabel(dest),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
            color = if (active) cs.onPrimaryContainer else look.liquidGlassSecondaryForeground,
            maxLines = 1,
            softWrap = !isScrollable,
            overflow = if (isScrollable) TextOverflow.Clip else TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun rememberLiquidGlassRailBaseWidth(
    state: ShellChromeState,
    preferSlimWorldRail: Boolean,
): Dp {
    val fallbackWindowWidth = rememberWindowWidthDp()
    val activeViewportWidth = state.viewportWidthDp?.takeIf { it > 0.dp } ?: fallbackWindowWidth
    return resolvePackRailBaseWidthForViewport(
        packGeometry = state.packGeometry,
        viewportWidthDp = activeViewportWidth,
        preferSlimWorldRail = preferSlimWorldRail,
    )
}

@Composable
private fun rememberLiquidGlassRailChromeBudget(
    state: ShellChromeState,
    baseGap: Dp,
    mergeHeaderIntoRail: Boolean,
    dividerThickness: Dp,
): LiquidGlassRailChromeBudget {
    val activeSafetyPillCount = if (mergeHeaderIntoRail) {
        rememberActiveCompactRailSafetyPillCount(state)
    } else {
        0
    }
    val safetyPillSpacing = LocalLinkpointDensity.current.microSpacing.coerceAtMost(
        SHELL_COMPACT_RAIL_HEADER_STACK_GAP,
    )
    return resolveLiquidGlassRailChromeBudget(
        baseGap = baseGap,
        mergeHeaderIntoRail = mergeHeaderIntoRail,
        dividerThickness = dividerThickness,
        activeSafetyPillCount = activeSafetyPillCount,
        safetyPillSpacing = safetyPillSpacing,
    )
}
