package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LocalCrtEffectsEnabled
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.opaqueContainerColors
import app.linkpoint.viewer.ui.components.FrostedBackdropScope
import app.linkpoint.viewer.ui.components.LinkpointSnackbarHost
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedNavigationBarItem
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedVerticalDivider
import app.linkpoint.viewer.ui.components.themedLiquidGlass
import kotlin.math.roundToInt
import androidx.compose.ui.graphics.Canvas as ComposeCanvas

/**
 * Non-blocking, pointer-transparent CRT phosphor scanline and subtle vignette overlay
 * used by [PipBoyConsoleShell] and Appearance Studio live previews when [enabled] is true.
 * Uses strictly low-opacity drawing so text readability and WCAG AA contrast remain crisp.
 */
@Composable
fun CrtScanlineOverlay(
    modifier: Modifier = Modifier,
    enabled: Boolean = LocalCrtEffectsEnabled.current,
) {
    if (!enabled) return
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val isLight = lp.isLight
    val lineColor = if (isLight) {
        cs.primary.copy(alpha = 0.045f)
    } else {
        lp.overlayScrim.copy(alpha = 0.14f)
    }
    val glowColor = cs.primary.copy(alpha = if (isLight) 0.03f else 0.045f)
    val vignetteEdge = if (isLight) cs.onSurface.copy(alpha = 0.06f) else lp.overlayScrim.copy(alpha = 0.22f)

    Spacer(
        modifier = modifier
            .fillMaxSize()
            .testTag("pipboy_crt_scanline_overlay")
            .drawWithCache {
                val widthPx = size.width
                val heightPx = size.height
                val stepPx = 3.dp.toPx().roundToInt().coerceAtLeast(3)
                val strokePx = 1.dp.toPx().coerceAtLeast(1f)
                val scanlineBrush = if (widthPx >= 1f && heightPx >= 1f && stepPx >= 1) {
                    val tile = ImageBitmap(width = 1, height = stepPx)
                    val tileCanvas = ComposeCanvas(tile)
                    val linePaint = Paint().apply { color = lineColor }
                    tileCanvas.drawRect(
                        left = 0f,
                        top = 0f,
                        right = 1f,
                        bottom = strokePx.coerceAtMost(stepPx.toFloat()),
                        paint = linePaint,
                    )
                    ShaderBrush(
                        ImageShader(
                            image = tile,
                            tileModeX = TileMode.Repeated,
                            tileModeY = TileMode.Repeated,
                        ),
                    )
                } else {
                    null
                }
                // Subtle phosphor glow + soft CRT bezel vignette at corners
                val radius = maxOf(widthPx, heightPx) * 0.78f
                val vignetteBrush = if (widthPx >= 1f && heightPx >= 1f && radius > 1f) {
                    Brush.radialGradient(
                        colorStops = arrayOf(
                            0.0f to glowColor,
                            0.68f to Color.Transparent,
                            1.0f to vignetteEdge,
                        ),
                        center = Offset(widthPx * 0.5f, heightPx * 0.45f),
                        radius = radius,
                    )
                } else {
                    null
                }
                onDrawBehind {
                    if (scanlineBrush != null) {
                        drawRect(brush = scanlineBrush)
                    }
                    if (vignetteBrush != null) {
                        drawRect(brush = vignetteBrush)
                    }
                }
            },
    )
}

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
    val imeVisible = rememberImeVisible()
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
    val bookLeadingPaneWidthDp = rememberBookLeadingPaneWidthDp(state.viewportWidthDp)
    // LiquidGlass compact-height book foldables use the floating start rail (canopy
    // constrained between rail and hinge) instead of a leading-pane bottom dock.
    // Shared compact-height policy stays unchanged for other shells.
    val useBookCompactRail = bookLeadingPaneWidthDp != null &&
        state.isCompactHeight &&
        !compactPolicy.useStartRail
    val useStartRail = compactPolicy.useStartRail || useBookCompactRail
    val showBottomDock = !compactPolicy.hideBottomBar && !useBookCompactRail && !imeVisible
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
    val liquidBarHorizontalPadding = (spacingUnit * 0.5f).coerceIn(4.dp, 8.dp)
    val liquidInterTabSpacing = (listSpacing * 0.25f).coerceIn(2.dp, 4.dp)
    val liquidTabHorizontalPadding = 2.dp
    val liquidItemCount = state.navLayout.compactItems.size.coerceAtLeast(1)
    val liquidEqualSlotWidthDp = (
        dockAvailableWidthDp - liquidBarHorizontalPadding * 2 -
            liquidInterTabSpacing * (liquidItemCount - 1)
        ) / liquidItemCount
    // Inner capsule width trips the compact scroll threshold at a 360dp
    // viewport even when every label fits an equal slot; keep the six-tab
    // bar fully visible when labels fit. Book posture keeps threshold scroll.
    val liquidPreferNonScrollWhenLabelsFit = bookDockWidthDp == null &&
        liquidEqualSlotWidthDp >= LocalLinkpointDensity.current.minTouchTarget

    val mergedHeaderErrorBannerActive = if (compactPolicy.mergeHeaderIntoRail) {
        rememberErrorRecoveryBannerActive(state.host)
    } else {
        false
    }

    var topBarHeightPx by remember { mutableIntStateOf(0) }
    var mergedErrorBannerHeightPx by remember { mutableIntStateOf(0) }
    var bottomDockHeightPx by remember { mutableIntStateOf(0) }
    var startRailWidthPx by remember { mutableIntStateOf(0) }

    val topOverlayInsetDp = when {
        !compactPolicy.mergeHeaderIntoRail -> with(density) { topBarHeightPx.toDp() }
        mergedHeaderErrorBannerActive -> with(density) { mergedErrorBannerHeightPx.toDp() }
        else -> 0.dp
    }
    val bottomOverlayInsetDp = if (showBottomDock) with(density) { bottomDockHeightPx.toDp() } else 0.dp
    val startOverlayInsetDp = if (useStartRail) with(density) { startRailWidthPx.toDp() } else 0.dp

    val topInsetReporter = LocalShellTopOverlayInsetReporter.current
    DisposableEffect(topInsetReporter, topOverlayInsetDp) {
        topInsetReporter?.invoke(topOverlayInsetDp)
        onDispose {
            topInsetReporter?.invoke(0.dp)
        }
    }

    val overlayInsets = remember(startOverlayInsetDp, topOverlayInsetDp, bottomOverlayInsetDp) {
        PaddingValues(
            start = startOverlayInsetDp,
            top = topOverlayInsetDp,
            bottom = bottomOverlayInsetDp,
        )
    }

    val isHorizontalSplit = state.isSplitCockpitOpen &&
        (state.splitMode == SplitCockpitMode.BOOK || state.splitMode == SplitCockpitMode.WIDE_HORIZONTAL)
    val topCoversLeadingPaneOnly = bookLeadingPaneWidthDp != null ||
        (isHorizontalSplit && useStartRail)
    val bottomCoversLeadingPaneOnly = bookDockWidthDp != null
    val coveredSafeAreaSides = resolveFloatingChromeCoveredSafeAreaSides(
        hasTopOverlayInset = topOverlayInsetDp > 0.dp,
        hasBottomOverlayInset = bottomOverlayInsetDp > 0.dp,
        hasStartOverlayInset = startOverlayInsetDp > 0.dp,
        topCoversLeadingPaneOnly = topCoversLeadingPaneOnly,
        bottomCoversLeadingPaneOnly = bottomCoversLeadingPaneOnly,
    )
    val coveredSafeAreaInsets = coveredSafeAreaSides?.let { safeAreaChromeInsets().only(it) }

    var uncoveredSafeAreaSides: WindowInsetsSides = WindowInsetsSides.End
    if (topOverlayInsetDp <= 0.dp) {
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
                LocalShellLeadingPaneBottomDock provides (showBottomDock && bookDockWidthDp != null),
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
                        .width(rememberAdaptiveRailWidth(resolvePackRailBaseWidth(packGeometry)))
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
                        val railBudget = resolveLiquidGlassRailChromeBudget(
                            baseGap = railBaseGap,
                            mergeHeaderIntoRail = compactPolicy.mergeHeaderIntoRail,
                            dividerThickness = chromeRuleWidth,
                        )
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
                            minHeaderHeight = railBudget.minHeaderHeight,
                            extraFixedHeight = railBudget.extraFixedHeight,
                            overflowFadeColor = cs.surfaceContainerHigh,
                            surfaceTreatment = look.surfaceTreatment,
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
                                val active = state.isDestinationActive(dest)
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
            ShellTopBarFrame(
                host = state.host,
                applyStatusBarsPadding = false,
                modifier = Modifier.bookLeadingPaneOverlayHost(
                    boxScope = this,
                    bookLeadingPaneWidthDp = bookLeadingPaneWidthDp,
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
            val useBookLeadingTopChrome = bookLeadingPaneWidthDp != null
            val bookRailCanopyMaxWidth = if (useBookLeadingTopChrome && useStartRail) {
                (bookLeadingPaneWidthDp - startOverlayInsetDp - panelGap * 2).coerceAtLeast(0.dp)
            } else {
                null
            }
            ShellTopBarFrame(
                host = state.host,
                applyStatusBarsPadding = false,
                modifier = Modifier.bookLeadingPaneOverlayHost(
                    boxScope = this,
                    bookLeadingPaneWidthDp = bookLeadingPaneWidthDp,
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
                    contentAlignment = if (useBookLeadingTopChrome) Alignment.TopStart else Alignment.TopCenter,
                ) {
                    Box(
                        modifier = Modifier
                            .then(
                                when {
                                    bookRailCanopyMaxWidth != null -> {
                                        val maxCanopyWidth = if (state.isWide) {
                                            minOf(400.dp, bookRailCanopyMaxWidth)
                                        } else {
                                            bookRailCanopyMaxWidth
                                        }
                                        Modifier.widthIn(max = maxCanopyWidth).fillMaxWidth()
                                    }

                                    state.isWide -> Modifier.widthIn(max = 400.dp).fillMaxWidth()

                                    state.isUltraCompactWidth && isWorldDestination -> {
                                        Modifier.widthIn(max = 208.dp).fillMaxWidth()
                                    }

                                    else -> Modifier.fillMaxWidth()
                                },
                            )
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
                                        forceCollapseSecondary = state.isWide || bookDockWidthDp != null,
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
                                horizontal = liquidBarHorizontalPadding,
                                vertical = if (state.isUltraCompactWidth) 0.dp else LocalLinkpointDensity.current.microSpacing,
                            ),
                            horizontalArrangement = Arrangement.spacedBy(liquidInterTabSpacing),
                            scrollHorizontalArrangement = Arrangement.spacedBy((listSpacing * 0.4f).coerceIn(2.dp, 6.dp)),
                            forceScroll = forceScrollBookDock,
                            availableWidthDp = dockAvailableWidthDp,
                            overflowFadeColor = cs.surfaceContainerHigh,
                            surfaceTreatment = look.surfaceTreatment,
                            overflowChevronInset = LIQUID_GLASS_DOCK_OVERFLOW_CHEVRON_INSET,
                            overflowChevronTint = look.liquidGlassForeground,
                            overflowLabelStyle = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                            overflowTabHorizontalPadding = liquidTabHorizontalPadding,
                            preferNonScrollWhenLabelsFit = liquidPreferNonScrollWhenLabelsFit,
                        ) { dest, itemModifier, isScrollable ->
                            val active = state.navLayout.compactSelectionFor(state.selectedDestination) == dest
                            Column(
                                modifier = itemModifier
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
                                    .padding(vertical = if (state.isUltraCompactWidth) 0.dp else LocalLinkpointDensity.current.microSpacing, horizontal = if (isScrollable) LocalLinkpointDensity.current.listSpacing else liquidTabHorizontalPadding)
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
                    }
                }
            }
        }
    }
}

internal fun resolveM3ExpressiveBodySheetShape(
    selectedDestination: NavDestination,
    cornerLarge: Dp,
): Shape = if (selectedDestination == NavDestination.WORLD) {
    RectangleShape
} else {
    RoundedCornerShape(topStart = cornerLarge, topEnd = cornerLarge)
}

internal fun resolveM3ExpressiveSelectedNavLabelColor(
    onSurface: Color,
    containerColor: Color,
    highContrast: Boolean = false,
): Color = ColorContrast.ensureMinContrast(
    fg = onSurface,
    bg = containerColor,
    minRatio = ColorContrast.textFloor(highContrast),
)

internal fun resolveM3ExpressiveScrolledTopBarColor(
    colorScheme: ColorScheme,
): Color = if (colorScheme.surfaceContainer != colorScheme.surfaceContainerLow) {
    colorScheme.surfaceContainer
} else {
    colorScheme.surfaceContainerHigh
}

/**
 * 12. Material 3 Expressive: bold tactile M3 NavigationBar/Rail with oversized pill
 * active indicators, expressive typography, and sculpted tonal surface contrast.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun M3ExpressiveShell(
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
    val chromeBorder = look.panelBorder
    val chromeRuleWidth = resolveShellRuleWidth(layout.borderWidth)
    val chromeElevation = resolveShellChromeElevation(look.shadowPolicy, look.cardElevation)
    val chromeTonalElevation = resolveShellChromeElevation(look.shadowPolicy, look.cardTonalElevation)
    val bodySheetShape = resolveM3ExpressiveBodySheetShape(state.selectedDestination, layout.cornerLarge)
    val selectedRailTextColor = resolveM3ExpressiveSelectedNavLabelColor(
        cs.onSurface,
        cs.surfaceContainer,
        highContrast = look.highContrast,
    )
    val selectedCompressedRailTextColor = resolveM3ExpressiveSelectedNavLabelColor(
        cs.onPrimaryContainer,
        cs.primaryContainer,
        highContrast = look.highContrast,
    )
    val selectedBarTextColor = resolveM3ExpressiveSelectedNavLabelColor(
        cs.onSurface,
        cs.surfaceContainerHigh,
        highContrast = look.highContrast,
    )
    val compactPolicy = rememberShellCompactHeightPolicy(state)
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior(
        rememberTopAppBarState(initialHeightOffsetLimit = -1f),
    )
    val scrolledTopBarColor = resolveM3ExpressiveScrolledTopBarColor(cs)
    val topBarContainerColor = lerp(
        cs.surfaceContainerLow,
        scrolledTopBarColor,
        scrollBehavior.state.overlappedFraction.coerceIn(0f, 1f),
    )

    LaunchedEffect(state.selectedDestination) {
        scrollBehavior.state.contentOffset = 0f
        scrollBehavior.state.heightOffset = 0f
    }

    Row(
        modifier = Modifier
            .fillMaxSize()
            .background(cs.surfaceContainerLow)
            .testTag("shell_m3_expressive_root"),
    ) {
        if (compactPolicy.useStartRail) {
            val railBaseGap = (panelGap * 0.4f).coerceIn(0.dp, 6.dp)
            val railBudget = resolveM3ExpressiveRailChromeBudget(
                baseGap = railBaseGap,
                mergeHeaderIntoRail = compactPolicy.mergeHeaderIntoRail,
                dividerThickness = chromeRuleWidth,
            )
            AdaptiveM3NavigationRail(
                containerColor = cs.surfaceContainer,
                contentColor = cs.onSurface,
                windowInsets = safeAreaChromeInsets().only(WindowInsetsSides.Start + WindowInsetsSides.Vertical),
                packGeometry = packGeometry,
                baseGap = railBaseGap,
                topSpacerHeight = (spacingUnit * 0.6f).coerceIn(6.dp, 10.dp),
                itemCount = state.navLayout.wideItems.size,
                baseHeaderHeight = railBudget.baseHeaderHeight,
                minHeaderHeight = railBudget.minHeaderHeight,
                extraFixedHeight = railBudget.extraFixedHeight,
                overflowFadeColor = cs.surfaceContainer,
                modifier = Modifier.testTag("shell_m3_expressive_rail"),
            ) {
                val isCompressed = fitMetrics.compressionPass > 0
                if (compactPolicy.mergeHeaderIntoRail) {
                    ShellCompactRailHeaderSection(state = state)
                    ThemedHorizontalDivider(thickness = chromeRuleWidth)
                }
                state.navLayout.wideItems.forEach { dest ->
                    val active = state.isDestinationActive(dest)
                    AdaptiveM3NavigationRailItem(
                        selected = active,
                        destination = dest,
                        onClick = { state.onSelectDestination(dest) },
                        icon = {
                            ShellBadgedTabIcon(
                                destination = dest,
                                badgeCount = state.badgeCount(dest),
                                tint = if (active) cs.onPrimaryContainer else cs.onSurfaceVariant,
                                modifier = Modifier.testTag("nav_tab_icon_${dest.testTagKey}"),
                                iconSize = if (isCompressed) 18.dp else 24.dp,
                                active = active,
                            )
                        },
                        label = {
                            Text(
                                text = localizedTabLabel(dest, useRailLabel = true),
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                textAlign = TextAlign.Center,
                                softWrap = true,
                                maxLines = if (isCompressed) 1 else 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.testTag("nav_tab_label_${dest.testTagKey}"),
                            )
                        },
                        colors = NavigationRailItemDefaults.colors(
                            selectedIconColor = cs.onPrimaryContainer,
                            selectedTextColor = selectedRailTextColor,
                            indicatorColor = cs.primaryContainer,
                            unselectedIconColor = cs.onSurfaceVariant,
                            unselectedTextColor = cs.onSurfaceVariant,
                        ),
                        indicatorColor = cs.primaryContainer,
                        selectedIndicatorContentColor = selectedCompressedRailTextColor,
                        indicatorShape = navShape,
                        selectedTextColor = selectedRailTextColor,
                        unselectedTextColor = cs.onSurfaceVariant,
                        modifier = Modifier
                            .shellChatDropTarget(state, dest, navShape)
                            .testTag("nav_tab_${dest.testTagKey}"),
                    )
                }
            }
            if (chromeBorder != null) {
                ThemedVerticalDivider(thickness = chromeRuleWidth)
            }
        }

        ShellScaffoldFrame(
            state = state,
            modifier = Modifier
                .weight(1f)
                .nestedScroll(scrollBehavior.nestedScrollConnection),
            containerColor = cs.surfaceContainerLow,
            topBar = {
                ShellTopBarFrame(
                    host = state.host,
                    modifier = Modifier
                        .background(topBarContainerColor)
                        .testTag("shell_m3_expressive_top_bar"),
                ) {
                    val collapseHeader = rememberShouldCollapseShellHeader(compactPolicy, state)
                    ShellHeaderRow(
                        state = state,
                        titleStyle = if (collapseHeader) {
                            MaterialTheme.typography.titleMedium
                        } else {
                            MaterialTheme.typography.titleLarge
                        },
                        titleColor = cs.onSurface,
                        titleFontWeight = FontWeight.Bold,
                        subtitleStyle = MaterialTheme.typography.labelSmall,
                        subtitleColor = cs.primary,
                        subtitleFontWeight = FontWeight.SemiBold,
                        minHeight = packGeometry.toolbarHeightDp.dp,
                        collapseToSingleLine = collapseHeader,
                        modifier = Modifier.padding(start = LocalLinkpointDensity.current.screenPadding, end = LocalLinkpointDensity.current.microSpacing),
                    )
                }
            },
            bottomBar = {
                val bookLeadingPaneWidthDp = rememberBookLeadingPaneWidthDp(
                    viewportWidthDp = state.viewportWidthDp ?: rememberWindowWidthDp(),
                )
                val m3AvailableWidthDp = bookLeadingPaneWidthDp
                    ?: state.viewportWidthDp?.takeIf { it > 0.dp }
                    ?: LocalCompactNavBarAvailableWidth.current
                    ?: rememberCompactNavBarAvailableWidthDp()
                val m3NeedsOverflowScroll = rememberCompactNavBarNeedsOverflowScroll(
                    items = state.navLayout.compactItems,
                    labelStyle = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                    casing = ShellTabLabelCasing.DEFAULT,
                    barHorizontalPadding = 0.dp,
                    interTabSpacing = 0.dp,
                    tabHorizontalPadding = 4.dp,
                    availableWidthDp = m3AvailableWidthDp,
                )
                if (rememberShouldScrollCompactNavBar() || bookLeadingPaneWidthDp != null || m3NeedsOverflowScroll) {
                    val tabContainerShape = look.cardShape
                    ShellBottomBarContainer(
                        minHeight = dockBarHeight,
                        color = cs.surfaceContainerHigh,
                        border = chromeBorder,
                        tonalElevation = chromeTonalElevation,
                        shadowElevation = chromeElevation,
                        modifier = Modifier.testTag("shell_m3_expressive_dock"),
                    ) {
                        AdaptiveCompactNavBar(
                            items = state.navLayout.compactItems,
                            selectedItem = state.navLayout.compactSelectionFor(state.selectedDestination),
                            forceScroll = true,
                            contentPadding = PaddingValues(
                                horizontal = LocalLinkpointDensity.current.listSpacing,
                                vertical = LocalLinkpointDensity.current.compactSpacing,
                            ),
                            scrollHorizontalArrangement = Arrangement.spacedBy((listSpacing * 0.6f).coerceIn(4.dp, 8.dp)),
                            minScrollItemWidth = 64.dp,
                        ) { dest, itemModifier, _ ->
                            val active = state.navLayout.compactSelectionFor(state.selectedDestination) == dest
                            Column(
                                modifier = itemModifier
                                    .defaultMinSize(minWidth = 64.dp, minHeight = 52.dp)
                                    .clip(tabContainerShape)
                                    .shellTabSelectable(
                                        selected = active,
                                        shape = tabContainerShape,
                                        onClick = { state.onSelectDestination(dest) },
                                    )
                                    .semantics { selected = active }
                                    .padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.compactSpacing)
                                    .testTag("nav_tab_${dest.testTagKey}"),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .clip(navShape)
                                        .background(if (active) cs.primaryContainer else Color.Transparent)
                                        .padding(horizontal = LocalLinkpointDensity.current.menuItemHorizontalPadding, vertical = LocalLinkpointDensity.current.microSpacing),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    ShellBadgedTabIcon(
                                        destination = dest,
                                        badgeCount = state.badgeCount(dest),
                                        tint = if (active) cs.onPrimaryContainer else cs.onSurfaceVariant,
                                        iconSize = 24.dp,
                                        active = active,
                                    )
                                }
                                Text(
                                    text = localizedTabLabel(dest),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                    color = if (active) selectedBarTextColor else cs.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    softWrap = false,
                                )
                            }
                        }
                    }
                } else {
                    NavigationBar(
                        containerColor = cs.surfaceContainerHigh,
                        tonalElevation = chromeTonalElevation,
                        windowInsets = safeAreaChromeInsets().only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal),
                        modifier = Modifier
                            .heightIn(min = dockBarHeight)
                            .testTag("shell_m3_expressive_dock"),
                    ) {
                        state.navLayout.compactItems.forEach { dest ->
                            val active = state.navLayout.compactSelectionFor(state.selectedDestination) == dest
                            ThemedNavigationBarItem(
                                selected = active,
                                onClick = { state.onSelectDestination(dest) },
                                icon = {
                                    ShellBadgedTabIcon(
                                        destination = dest,
                                        badgeCount = state.badgeCount(dest),
                                        tint = if (active) cs.onPrimaryContainer else cs.onSurfaceVariant,
                                        iconSize = 24.dp,
                                        active = active,
                                    )
                                },
                                label = {
                                    Text(
                                        text = localizedTabLabel(dest),
                                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = cs.onPrimaryContainer,
                                    selectedTextColor = selectedBarTextColor,
                                    indicatorColor = cs.primaryContainer,
                                    unselectedIconColor = cs.onSurfaceVariant,
                                    unselectedTextColor = cs.onSurfaceVariant,
                                ),
                                playInteractionSound = false,
                                modifier = Modifier
                                    .compactTabFullLabelSemantics(destination = dest, isScrollable = false)
                                    .semantics { selected = active }
                                    .testTag("nav_tab_${dest.testTagKey}"),
                            )
                        }
                    }
                }
            },
            bodyWrapper = { pad, body ->
                ThemedSurface(
                    shape = bodySheetShape,
                    containerColor = cs.background,
                    shadowElevation = 0.dp,
                    modifier = Modifier
                        .keyboardSafeScaffoldBody(pad)
                        .testTag("shell_m3_expressive_body_sheet"),
                ) {
                    body()
                }
            },
            content = content,
        )
    }
}
