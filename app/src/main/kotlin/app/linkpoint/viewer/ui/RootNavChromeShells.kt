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
import androidx.compose.material3.ColorScheme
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
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.opaqueContainerColors
import app.linkpoint.viewer.ui.components.LinkpointSnackbarHost
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedVerticalDivider
import app.linkpoint.viewer.ui.components.drawBottomHairlineRule
import app.linkpoint.viewer.ui.components.resolveLiquidGlassPolarity
import app.linkpoint.viewer.ui.components.themedBorder

internal const val POLISHED_TOP_BAR_GLASS_ALPHA: Float = 0.82f
internal const val POLISHED_TOP_BAR_GLASS_REFRACTION: Float = 0.95f

/**
 * Resolves a WCAG 2.2 AA non-text contrast (>= [ResolvedLook.chromeFloor]) color for the
 * [PolishedGlassShell] top bar bottom divider against opaque [ColorScheme.surfaceContainer] and
 * [ColorScheme.background], plus the frosted [ColorContrast.liquidGlassCompositeEnvelope] when
 * [isFrosted] is active.
 */
internal fun resolvePolishedTopBarRuleColor(
    colorScheme: ColorScheme,
    look: ResolvedLook,
    isFrosted: Boolean,
    highlight: Color,
    isLight: Boolean,
    glassAlpha: Float = POLISHED_TOP_BAR_GLASS_ALPHA,
    refractionStrength: Float = POLISHED_TOP_BAR_GLASS_REFRACTION,
): Color {
    val opaqueBackgrounds = listOf(colorScheme.surfaceContainer, colorScheme.background)
    val backgrounds = if (isFrosted) {
        val baseContainer = colorScheme.surfaceContainerHigh
        val opaqueBase = baseContainer.copy(alpha = 1f)
        val polarity = resolveLiquidGlassPolarity(
            resolvedBaseColor = baseContainer,
            isLightOverride = null,
            themeIsLight = isLight,
            themeSpecularHighlight = highlight,
            onSurface = colorScheme.onSurface,
        )
        val overlaidBase = if (look.paletteOverlayEnabled) {
            ColorContrast.applyLiquidGlassOverlayTint(
                tint = opaqueBase,
                overlayColor = look.paletteOverlayColor,
                overlayOpacity = look.paletteOverlayOpacity,
                overlayBlendMode = look.paletteOverlayBlendMode,
            )
        } else {
            opaqueBase
        }
        val calibratedTint = ColorContrast.resolveLiquidGlassTint(
            baseTint = overlaidBase,
            alpha = glassAlpha,
            highlight = polarity.highlight,
            isLight = polarity.isLight,
            refractionStrength = refractionStrength,
            minTextContrast = look.textFloor,
        )
        opaqueBackgrounds + ColorContrast.liquidGlassCompositeEnvelope(
            tint = calibratedTint,
            highlight = polarity.highlight,
            isLight = polarity.isLight,
            refractionStrength = refractionStrength,
        )
    } else {
        opaqueBackgrounds
    }
    return ColorContrast.ensureMinContrastAgainstAll(
        fg = colorScheme.outlineVariant,
        backgrounds = backgrounds,
        minRatio = look.chromeFloor,
    )
}

/**
 * Resolves a WCAG 2.2 AA non-text contrast (>= [ResolvedLook.chromeFloor]) color for the
 * [PolishedGlassShell] compact dock active tab 2dp bottom accent rule against the opaque
 * [ContainerTone.PRIMARY] tab container, preserving [ColorScheme.primary] when it already passes.
 */
internal fun resolvePolishedDockActiveTabRuleColor(
    colorScheme: ColorScheme,
    look: ResolvedLook,
): Color {
    val container = colorScheme.opaqueContainerColors(ContainerTone.PRIMARY).container
    return ColorContrast.ensureMinContrast(
        fg = colorScheme.primary,
        bg = container,
        minRatio = look.chromeFloor,
    )
}

/** 1. Polished / Glass: bottom-anchored 18dp top-rounded glass dock on mobile, sleek edge-docked side rail on wide screens. */
@Composable
internal fun PolishedGlassShell(
    state: ShellChromeState,
    content: @Composable () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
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
    val imeVisible = rememberEffectiveImeVisible()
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
    val dockOuterHorizontalMargin = 8.dp
    val dockHorizontalContentPadding = 6.dp
    val dockAvailableWidthDp = rememberFloatingDockAvailableWidthDp(
        outerHorizontalMarginDp = dockOuterHorizontalMargin,
        bookDockWidthDp = bookDockWidthDp,
        viewportWidthDp = state.viewportWidthDp,
    )
    val forceScrollBookDock = bookDockWidthDp != null && shouldScrollCompactNavBar(
        windowWidthDp = dockAvailableWidthDp,
        fontScale = currentEffectiveFontScale(),
    )
    var bottomDockHeightPx by remember { mutableIntStateOf(0) }
    var startRailWidthPx by remember { mutableIntStateOf(0) }
    val dockDensity = LocalLinkpointDensity.current
    val dockVerticalPadding = dockDensity.microSpacing
    val polishedPreferNonScrollWhenLabelsFit = shouldPreferNonScrollMicroFloatingDock(
        bookDockWidthDp = bookDockWidthDp,
        dockAvailableWidthDp = dockAvailableWidthDp,
        itemCount = state.navLayout.compactItems.size,
        horizontalContentPadding = dockHorizontalContentPadding,
    )
    val bottomOverlayInsetDp = if (showBottomDock) with(density) { bottomDockHeightPx.toDp() } else 0.dp
    val overlayInsets = remember(bottomOverlayInsetDp) { PaddingValues(bottom = bottomOverlayInsetDp) }
    val dockFallbackBorder = chromeBorder ?: LocalLinkpointLook.current.borderStroke(cs.outlineVariant, width = chromeRuleWidth)
    val dockBorderBrush = if (isFrosted && !state.look.highContrast && state.look.liquidGlassRimBorder != Color.Unspecified) {
        SolidColor(state.look.liquidGlassRimBorder)
    } else {
        dockFallbackBorder.brush
    }
    val dockBorderWidth = maxOf(dockFallbackBorder.width, chromeRuleWidth)
    Row(Modifier.fillMaxSize().background(cs.background)) {
        if (compactPolicy.useStartRail) {
            val effectiveFontScale = currentEffectiveFontScale()
            val railLabelLineHeight = currentRailLabelLineHeight()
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
                primaryItemMinHeight = resolveVerticalRailItemMinHeight(
                    fontScale = effectiveFontScale,
                    labelLineHeight = railLabelLineHeight,
                ),
                minHeaderHeight = railBudget.minHeaderHeight,
                extraFixedHeight = railBudget.extraFixedHeight,
                labelLineHeight = railLabelLineHeight,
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
                    val topBarRuleColor = resolvePolishedTopBarRuleColor(
                        colorScheme = cs,
                        look = state.look,
                        isFrosted = isFrosted,
                        highlight = lp.specularHighlight,
                        isLight = lp.isLight,
                    )
                    ShellHeaderWithBottomRule(
                        overlayRule = compactPolicy.collapseHeaderToSingleLine,
                        rule = {
                            ThemedHorizontalDivider(
                                thickness = chromeRuleWidth,
                                color = topBarRuleColor,
                                modifier = Modifier.testTag("shell_polished_top_bar_divider"),
                            )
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
                        val dockTopCornerRadius = 18.dp
                        val dockBottomCornerRadius = 0.dp
                        val dockShape = RoundedCornerShape(
                            topStart = dockTopCornerRadius,
                            topEnd = dockTopCornerRadius,
                            bottomEnd = dockBottomCornerRadius,
                            bottomStart = dockBottomCornerRadius,
                        )
                        Box(
                            modifier = Modifier
                                .align(if (bookDockWidthDp != null) Alignment.BottomStart else Alignment.BottomCenter)
                                .then(if (bookDockWidthDp != null) Modifier.widthIn(max = bookDockWidthDp) else Modifier)
                                .fillMaxWidth()
                                .onSizeChanged { bottomDockHeightPx = it.height }
                                .then(
                                    if (bookDockWidthDp != null) {
                                        Modifier.safeAreaChromePadding(WindowInsetsSides.Start)
                                    } else {
                                        Modifier.safeAreaChromePadding(WindowInsetsSides.Horizontal)
                                    },
                                )
                                .padding(start = dockOuterHorizontalMargin, end = dockOuterHorizontalMargin, bottom = 0.dp),
                        ) {
                            ShellBottomBarContainer(
                                minHeight = dockBarHeight,
                                color = cs.surfaceContainerHigh,
                                contentColor = chromeFg,
                                shape = dockShape,
                                border = null,
                                drawRim = false,
                                tonalElevation = chromeElevation,
                                shadowElevation = chromeElevation,
                                applySystemBarPadding = true,
                                applyHorizontalSystemBarPadding = false,
                                applySurfaceTreatment = true,
                                verticalArrangement = Arrangement.Center,
                                clampToBookLeadingPane = false,
                                availableWidthDpOverride = dockAvailableWidthDp,
                                containerModifier = Modifier
                                    .drawTopAndSideRoundedBorder(
                                        topCornerRadius = dockTopCornerRadius,
                                        strokeWidth = dockBorderWidth,
                                        brush = dockBorderBrush,
                                    )
                                    .testTag("shell_polished_dock"),
                            ) {
                                val activeDockTabColors = cs.opaqueContainerColors(ContainerTone.PRIMARY)
                                val activeDockTabRuleColor = resolvePolishedDockActiveTabRuleColor(cs, state.look)
                                AdaptiveCompactNavBar(
                                    items = state.navLayout.compactItems,
                                    selectedItem = state.navLayout.compactSelectionFor(state.selectedDestination),
                                    contentPadding = PaddingValues(horizontal = dockHorizontalContentPadding, vertical = dockVerticalPadding),
                                    horizontalArrangement = dockDensity.microArrangement,
                                    scrollHorizontalArrangement = dockDensity.microArrangement,
                                    verticalAlignment = Alignment.CenterVertically,
                                    forceScroll = forceScrollBookDock,
                                    overflowFadeColor = cs.surfaceContainerHigh,
                                    overflowChevronInset = dockHorizontalContentPadding,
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
                                            .clip(navShape)
                                            .background(pillBg, navShape)
                                            .then(
                                                if (active) {
                                                    Modifier.drawBottomHairlineRule(width = 2.dp, color = activeDockTabRuleColor)
                                                } else {
                                                    Modifier
                                                },
                                            )
                                            .shellTabSelectable(
                                                selected = active,
                                                shape = navShape,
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
    val activeSafetyPillCount = if (compactPolicy.mergeHeaderIntoRail) {
        rememberActiveCompactRailSafetyPillCount(state)
    } else {
        0
    }
    val safetyPillSpacing = LocalLinkpointDensity.current.microSpacing.coerceAtMost(
        SHELL_COMPACT_RAIL_HEADER_STACK_GAP,
    )
    val railBudget = resolveTerminalRailChromeBudget(
        baseGap = railBaseGap,
        mergeHeaderIntoRail = compactPolicy.mergeHeaderIntoRail,
        dividerThickness = chromeRuleWidth,
        fontScale = currentEffectiveFontScale(),
        activeSafetyPillCount = activeSafetyPillCount,
        safetyPillSpacing = safetyPillSpacing,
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
                val collapseHeader = rememberShouldCollapseShellHeader(compactPolicy, state)
                ShellTopBarFrame(
                    host = state.host,
                    modifier = Modifier.background(cs.surface),
                    contentModifier = if (collapseHeader) {
                        Modifier
                    } else {
                        Modifier.heightIn(min = packGeometry.toolbarHeightDp.dp)
                    },
                ) {
                    ShellHeaderWithBottomRule(
                        overlayRule = collapseHeader,
                        rule = { ThemedHorizontalDivider(thickness = chromeRuleWidth, color = terminalChrome.barDividerColor) },
                    ) {
                        ShellHeaderRow(
                            state = state,
                            modifier = Modifier.padding(
                                horizontal = LocalLinkpointDensity.current.listSpacing,
                                vertical = if (collapseHeader) 0.dp else LocalLinkpointDensity.current.compactSpacing,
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
                            collapseToSingleLine = collapseHeader,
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

private fun Modifier.drawTopAndSideRoundedBorder(
    topCornerRadius: Dp,
    strokeWidth: Dp,
    brush: Brush,
): Modifier = if (strokeWidth > 0.dp) {
    drawWithContent {
        drawContent()
        val strokePx = strokeWidth.toPx()
        if (strokePx > 0f && size.width > 0f && size.height > 0f) {
            val halfStroke = strokePx / 2f
            val maxRadiusPx = minOf(size.width / 2f, size.height)
            val cornerRadiusPx = topCornerRadius.toPx().coerceIn(0f, maxRadiusPx)
            val arcRadiusPx = (cornerRadiusPx - halfStroke).coerceAtLeast(0f)
            val borderPath = Path().apply {
                moveTo(halfStroke, size.height)
                lineTo(halfStroke, halfStroke + arcRadiusPx)
                if (arcRadiusPx > 0f) {
                    arcTo(
                        rect = Rect(
                            left = halfStroke,
                            top = halfStroke,
                            right = halfStroke + arcRadiusPx * 2f,
                            bottom = halfStroke + arcRadiusPx * 2f,
                        ),
                        startAngleDegrees = 180f,
                        sweepAngleDegrees = 90f,
                        forceMoveTo = false,
                    )
                }
                lineTo(size.width - halfStroke - arcRadiusPx, halfStroke)
                if (arcRadiusPx > 0f) {
                    arcTo(
                        rect = Rect(
                            left = size.width - halfStroke - arcRadiusPx * 2f,
                            top = halfStroke,
                            right = size.width - halfStroke,
                            bottom = halfStroke + arcRadiusPx * 2f,
                        ),
                        startAngleDegrees = 270f,
                        sweepAngleDegrees = 90f,
                        forceMoveTo = false,
                    )
                }
                lineTo(size.width - halfStroke, size.height)
            }
            drawPath(
                path = borderPath,
                brush = brush,
                style = Stroke(width = strokePx),
            )
        }
    }
} else {
    this
}
