package app.linkpoint.viewer.ui

import androidx.annotation.StringRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.nestedscroll.nestedScroll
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
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.SimTelemetry
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.viewer.R
import app.linkpoint.viewer.localizedShortLabel
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalCrtEffectsEnabled
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LocalLinkpointMotion
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.borderStroke
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.theme.opaqueContainerColors
import app.linkpoint.viewer.theme.subtleContainerTint
import app.linkpoint.viewer.ui.components.FrostedBackdropScope
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.LinkpointSnackbarHost
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.StargateChevronSegmentCache
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedNavigationBarItem
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedVerticalDivider
import app.linkpoint.viewer.ui.components.audioToggleable
import app.linkpoint.viewer.ui.components.linkpointFocusable
import app.linkpoint.viewer.ui.components.resolvePipBoyRuntimeContrastTokens
import app.linkpoint.viewer.ui.components.stargateTacticalColors
import app.linkpoint.viewer.ui.components.themedBorder
import app.linkpoint.viewer.ui.components.themedLiquidGlass
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.util.Locale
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

private val PIPBOY_RAIL_HEADER_LABEL_HEIGHT = 28.dp
private val PIPBOY_RAIL_TELEMETRY_BLOCK_HEIGHT = 168.dp

/**
 * Fixed vertical chrome budget passed from [PipBoyConsoleShell] to [ScrollableShellRail] so
 * [computeFitRailMetrics] accounts for the font-scaled `PIP-OS` label, divider rules, extra
 * `Column` gaps, conditional 48dp [ShellCompactRailHeaderSection], and font-scaled
 * [PipBoyRailTelemetryBlock].
 */
@Immutable
internal data class PipBoyRailChromeBudget(
    val baseHeaderHeight: Dp,
    val minHeaderHeight: Dp,
    val extraFixedHeight: Dp,
)

internal fun resolvePipBoyRailChromeBudget(
    baseGap: Dp,
    mergeHeaderIntoRail: Boolean,
    dockTelemetryInRail: Boolean,
    dividerThickness: Dp,
    fontScale: Float = 1f,
): PipBoyRailChromeBudget {
    val safeGap = baseGap.coerceAtLeast(0.dp)
    val safeDivider = dividerThickness.coerceAtLeast(0.dp)
    val safeFontScale = if (fontScale.isFinite()) fontScale.coerceAtLeast(1f) else 1f
    val headerLabelHeight = PIPBOY_RAIL_HEADER_LABEL_HEIGHT * safeFontScale
    val telemetryFixedHeight = if (dockTelemetryInRail) {
        PIPBOY_RAIL_TELEMETRY_BLOCK_HEIGHT * safeFontScale + safeDivider + safeGap * 2
    } else {
        0.dp
    }
    return if (mergeHeaderIntoRail) {
        val mergedHeaderHeight = SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT + headerLabelHeight
        PipBoyRailChromeBudget(
            baseHeaderHeight = mergedHeaderHeight,
            minHeaderHeight = mergedHeaderHeight,
            extraFixedHeight = safeDivider * 2 + safeGap * 3 + telemetryFixedHeight,
        )
    } else {
        PipBoyRailChromeBudget(
            baseHeaderHeight = headerLabelHeight,
            minHeaderHeight = headerLabelHeight,
            extraFixedHeight = safeDivider + safeGap + telemetryFixedHeight,
        )
    }
}

/**
 * 9. Pip-Boy: authentic wrist-console CRT shell with notched top category tabs,
 * monospace bracketed headers, bottom segmented telemetry bar, and optional CRT scanline overlay.
 */
@Composable
internal fun PipBoyConsoleShell(
    state: ShellChromeState,
    content: @Composable () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val pipBoyContrastTokens = remember(cs, lp.isLight, lp.trackOutline) {
        resolvePipBoyRuntimeContrastTokens(
            colorScheme = cs,
            isLight = lp.isLight,
            trackOutline = lp.trackOutline,
        )
    }
    val crtEnabled = LocalCrtEffectsEnabled.current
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
    val collapseHeaderToSingleLine = compactPolicy.collapseHeaderToSingleLine || isCompactWorldMode
    val dockTelemetryInRail = compactPolicy.useStartRail
    val formattedBalance = formatPipBoyBalanceValue(state.balance)
    val crtStateLabel = stringResource(if (crtEnabled) R.string.shell_state_on else R.string.shell_state_off)
    var worldTelemetryExpanded by rememberSaveable { mutableStateOf(false) }
    var floatingTelemetryHeightPx by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(cs.background)
            .testTag("shell_pipboy_root"),
    ) {
        Row(Modifier.fillMaxSize()) {
            if (compactPolicy.useStartRail) {
                val railBaseGap = (panelGap * 0.5f).coerceIn(2.dp, 6.dp)
                val railBudget = resolvePipBoyRailChromeBudget(
                    baseGap = railBaseGap,
                    mergeHeaderIntoRail = compactPolicy.mergeHeaderIntoRail,
                    dockTelemetryInRail = dockTelemetryInRail,
                    dividerThickness = chromeRuleWidth,
                    fontScale = currentEffectiveFontScale(),
                )
                ScrollableShellRail(
                    baseWidth = resolvePackRailBaseWidth(packGeometry),
                    modifier = Modifier
                        .fillMaxHeight()
                        .background(cs.surface)
                        .shadow(chromeElevation, RectangleShape)
                        .testTag("shell_pipboy_rail"),
                    // guardrail-allow-literal-content-padding: layout pack density clamp bounds
                    contentPadding = PaddingValues(
                        vertical = (spacingUnit * 0.75f).coerceIn(6.dp, 10.dp),
                        horizontal = (spacingUnit * 0.5f).coerceIn(4.dp, 8.dp),
                    ),
                    baseGap = railBaseGap,
                    baseItemHeight = 48.dp,
                    baseHeaderHeight = railBudget.baseHeaderHeight,
                    minHeaderHeight = railBudget.minHeaderHeight,
                    extraFixedHeight = railBudget.extraFixedHeight,
                    overflowFadeColor = cs.surface,
                ) {
                    if (compactPolicy.mergeHeaderIntoRail) {
                        ShellCompactRailHeaderSection(state = state)
                        ThemedHorizontalDivider(thickness = chromeRuleWidth, color = cs.primary.copy(alpha = 0.7f))
                    }
                    Text(
                        text = stringResource(R.string.shell_design_pack_pip_os),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = cs.primary,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
                    )
                    ThemedHorizontalDivider(thickness = chromeRuleWidth, color = cs.primary.copy(alpha = 0.7f))
                    val activeTabColors = cs.opaqueContainerColors(ContainerTone.PRIMARY)
                    NavDestination.ALL_ITEMS.forEach { dest ->
                        val active = state.isDestinationActive(dest)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .railItemModifier(selected = active, destination = dest)
                                .clip(navShape)
                                .background(if (active) activeTabColors.container else Color.Transparent)
                                .themedBorder(color = if (active) cs.primary else cs.outlineVariant, width = if (active) chromeRuleWidth else (chromeRuleWidth * 0.75f).coerceAtLeast(1.dp), shape = navShape)
                                .shellTabSelectable(
                                    selected = active,
                                    shape = navShape,
                                    onClick = { state.onSelectDestination(dest) },
                                )
                                .shellChatDropTarget(state, dest, navShape)
                                .padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = if (fitMetrics.compressionPass > 0) 4.dp else LocalLinkpointDensity.current.menuItemVerticalPadding)
                                .testTag("nav_tab_${dest.testTagKey}"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                        ) {
                            ShellBadgedTabIcon(
                                destination = dest,
                                badgeCount = state.badgeCount(dest),
                                tint = if (active) activeTabColors.content else cs.onSurfaceVariant,
                                iconSize = 16.dp,
                                active = active,
                            )
                            Text(
                                text = localizedTabLabel(dest, ShellTabLabelCasing.UPPERCASE, useRailLabel = true),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                color = if (active) activeTabColors.content else cs.onSurfaceVariant,
                                softWrap = true,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                        }
                    }
                    if (dockTelemetryInRail) {
                        ThemedHorizontalDivider(
                            thickness = chromeRuleWidth,
                            color = cs.primary.copy(alpha = 0.7f),
                        )
                        PipBoyRailTelemetryBlock(
                            session = state.host.session,
                            balanceValue = formattedBalance,
                            crtStateLabel = crtStateLabel,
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
                                if (!compactPolicy.useStartRail && !collapseHeaderToSingleLine) {
                                    PipBoyTelemetryStrip(
                                        session = state.host.session,
                                        balance = state.balance,
                                        crtEnabled = crtEnabled,
                                        borderWidth = chromeRuleWidth,
                                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 3.dp),
                                        modifier = Modifier.testTag("shell_pipboy_telemetry_bar"),
                                    )
                                }
                                ThemedHorizontalDivider(thickness = chromeRuleWidth, color = cs.primary.copy(alpha = 0.7f))
                            },
                        ) {
                            ShellHeaderRow(
                                state = if (collapseHeaderToSingleLine && !state.isCompactHeight) {
                                    state.copy(isCompactHeight = true)
                                } else {
                                    state
                                },
                                titleText = "[ ${state.title} ]",
                                subtitleText = state.subtitle.uppercase(),
                                titleStyle = MaterialTheme.typography.titleMedium,
                                titleColor = cs.primary,
                                titleFontWeight = FontWeight.Bold,
                                trailingActions = {
                                    if (isCompactWorldMode) {
                                        PipBoyWorldTelemetryToggleButton(
                                            expanded = worldTelemetryExpanded,
                                            borderWidth = chromeRuleWidth,
                                            onToggle = { worldTelemetryExpanded = !worldTelemetryExpanded },
                                        )
                                    }
                                    val headerScale = currentEffectiveFontScale()
                                    val headerActionState = if (
                                        isCompactWorldMode &&
                                        headerScale >= PIPBOY_TELEMETRY_TWO_ROW_FONT_SCALE_THRESHOLD &&
                                        !state.isUltraCompactWidth
                                    ) {
                                        state.copy(isUltraCompactWidth = true)
                                    } else {
                                        state
                                    }
                                    HeaderActionIcons(headerActionState)
                                },
                                modifier = Modifier.padding(
                                    start = LocalLinkpointDensity.current.listSpacing,
                                    end = 4.dp,
                                    top = if (dockTelemetryInRail || collapseHeaderToSingleLine) 0.dp else 4.dp,
                                    bottom = if (dockTelemetryInRail || collapseHeaderToSingleLine) 0.dp else 2.dp,
                                ),
                            )
                        }
                    }
                },
                bottomBar = {
                    val borderColor = cs.primary
                    val tabBg = cs.background
                    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
                    val currentDestination by rememberUpdatedState(state.selectedDestination)
                    val currentOnSelect by rememberUpdatedState(state.onSelectDestination)
                    val swipeThresholdPx = with(density) { 48.dp.toPx() }
                    val isCompactDockScrollable = rememberShouldScrollCompactNavBar()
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
                            .linkpointFocusable()
                            .onKeyEvent { event ->
                                if (event.type != KeyEventType.KeyDown) {
                                    false
                                } else {
                                    val step = when (event.key) {
                                        Key.DirectionRight -> if (isRtl) -1 else 1
                                        Key.DirectionLeft -> if (isRtl) 1 else -1
                                        else -> 0
                                    }
                                    if (step != 0) {
                                        val compact = currentDestination.compactSelection()
                                        val target = stepCompactDestination(compact, step)
                                        if (target != compact) {
                                            currentOnSelect(target)
                                        }
                                        true
                                    } else {
                                        false
                                    }
                                }
                            }
                            .testTag("shell_pipboy_bottom_dock")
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
                                                    val currentCompact = currentDestination.compactSelection()
                                                    val target = stepCompactDestination(currentCompact, step)
                                                    if (target != currentCompact) {
                                                        currentOnSelect(target)
                                                    }
                                                }
                                            },
                                        )
                                    }
                                },
                            ),
                    ) {
                        AdaptiveCompactNavBar(
                            items = NavDestination.COMPACT_ITEMS,
                            selectedItem = state.selectedDestination.compactSelection(),
                            overflowFadeColor = cs.surface,
                            modifier = Modifier.drawBehind {
                                val stroke = chromeRuleWidth.toPx()
                                drawLine(
                                    color = borderColor.copy(alpha = 0.75f),
                                    start = Offset(0f, stroke / 2f),
                                    end = Offset(size.width, stroke / 2f),
                                    strokeWidth = stroke,
                                )
                            },
                            // guardrail-allow-literal-content-padding: layout pack density clamp bounds
                            contentPadding = PaddingValues(horizontal = (spacingUnit * 0.5f).coerceIn(4.dp, 8.dp)),
                            horizontalArrangement = Arrangement.spacedBy((listSpacing * 0.25f).coerceIn(2.dp, 4.dp)),
                            scrollHorizontalArrangement = Arrangement.spacedBy((listSpacing * 0.25f).coerceIn(2.dp, 4.dp)),
                            verticalAlignment = Alignment.Top,
                            minScrollItemWidth = 56.dp,
                        ) { dest, itemModifier, isScrollable ->
                            val active = state.selectedDestination.compactSelection() == dest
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
                                        horizontal = if (isScrollable) LocalLinkpointDensity.current.listSpacing else 2.dp,
                                        vertical = if (isCompactWorldMode) 4.dp else LocalLinkpointDensity.current.menuItemVerticalPadding,
                                    )
                                    .testTag("nav_tab_${dest.testTagKey}"),
                                contentAlignment = Alignment.Center,
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(if (isScrollable) 4.dp else 2.dp),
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
                    if (isCompactWorldMode) {
                        val floatingTelemetryInsetDp = if (worldTelemetryExpanded) {
                            with(density) { floatingTelemetryHeightPx.toDp() }
                        } else {
                            0.dp
                        }
                        val overlayInsets = remember(floatingTelemetryInsetDp) {
                            PaddingValues(top = floatingTelemetryInsetDp)
                        }
                        Box(Modifier.fillMaxSize()) {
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
                                        .align(Alignment.TopCenter)
                                        .fillMaxWidth()
                                        .onSizeChanged { floatingTelemetryHeightPx = it.height }
                                        .background(cs.hudOverlaySurface(state.look)),
                                ) {
                                    PipBoyTelemetryStrip(
                                        session = state.host.session,
                                        balance = state.balance,
                                        crtEnabled = crtEnabled,
                                        borderWidth = chromeRuleWidth,
                                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 3.dp),
                                        modifier = Modifier.testTag("shell_pipboy_telemetry_bar"),
                                    )
                                    ThemedHorizontalDivider(
                                        thickness = chromeRuleWidth,
                                        color = cs.primary.copy(alpha = 0.7f),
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
        CrtScanlineOverlay(enabled = crtEnabled && state.selectedDestination != NavDestination.WORLD)
    }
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
    Box(
        modifier = modifier
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .semantics {
                contentDescription = toggleDescription
            }
            .audioToggleable(
                value = expanded,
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
                .background(if (expanded) activeColors.container else cs.subtleContainerTint(ContainerTone.PRIMARY))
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

/**
 * Pure helper that advances or rewinds a compact [NavDestination] within [items] (clamped to bounds),
 * projecting wide-only destinations through [NavDestination.compactSelection] first.
 */
internal fun stepCompactDestination(
    current: NavDestination,
    step: Int,
    items: List<NavDestination> = NavDestination.COMPACT_ITEMS,
): NavDestination {
    if (items.isEmpty() || step == 0) return current
    val compactCurrent = current.compactSelection()
    val currentIndex = items.indexOf(compactCurrent)
    if (currentIndex < 0) return items.first()
    val targetIndex = (currentIndex + step).coerceIn(0, items.lastIndex)
    return items[targetIndex]
}

internal const val PIPBOY_TELEMETRY_TWO_ROW_FONT_SCALE_THRESHOLD: Float = 1.35f
internal val PIPBOY_TELEMETRY_TWO_ROW_WIDTH_THRESHOLD: Dp = 360.dp
private const val PIPBOY_LINK_GAUGE_BAR_COUNT: Int = 8

internal fun shouldUsePipBoyTwoRowTelemetryGrid(
    maxWidth: Dp,
    effectiveFontScale: Float,
): Boolean = effectiveFontScale >= PIPBOY_TELEMETRY_TWO_ROW_FONT_SCALE_THRESHOLD ||
    maxWidth < PIPBOY_TELEMETRY_TWO_ROW_WIDTH_THRESHOLD

@Composable
private fun collectPipBoyCoordinates(session: ViewerSession): String {
    val coordinatesFlow = remember(session) {
        session.agentPosition
            .map(::formatPipBoyCoordinates)
            .distinctUntilChanged()
    }
    val coordinates by coordinatesFlow.collectAsStateWithLifecycle(
        initialValue = formatPipBoyCoordinates(session.agentPosition.value),
    )
    return coordinates
}

@Composable
private fun PipBoyTelemetryStrip(
    session: ViewerSession,
    balance: String,
    crtEnabled: Boolean,
    borderWidth: Dp,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(0.dp),
) {
    val presence by session.presenceConfig.collectAsStateWithLifecycle()
    val simTelemetry by session.simTelemetry.collectAsStateWithLifecycle()
    val presenceStatus = presence.status
    val presenceStatusLabel = presenceStatus.localizedShortLabel().uppercase(Locale.getDefault())
    val scale = currentEffectiveFontScale()
    val posLabel = stringResource(R.string.shell_pipboy_telemetry_pos)
    val posValue = collectPipBoyCoordinates(session)
    val balanceValue = formatPipBoyBalanceValue(balance)
    val crtLabel = stringResource(R.string.shell_pipboy_telemetry_crt)
    val crtValue = stringResource(if (crtEnabled) R.string.shell_state_on else R.string.shell_state_off)

    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val telemetryGap = (LocalLinkpointLook.current.densityTokens.listSpacing * 0.625f).coerceIn(4.dp, 6.dp)
        if (shouldUsePipBoyTwoRowTelemetryGrid(maxWidth = maxWidth, effectiveFontScale = scale)) {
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
                    )
                    PipBoyLinkGaugeCell(
                        status = presenceStatus,
                        statusLabel = presenceStatusLabel,
                        simTelemetry = simTelemetry,
                        borderWidth = borderWidth,
                        modifier = Modifier.weight(1f),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PipBoyTelemetryCell(
                        label = "L$",
                        value = balanceValue,
                        borderWidth = borderWidth,
                        modifier = Modifier.weight(1f),
                    )
                    PipBoyTelemetryCell(
                        label = crtLabel,
                        value = crtValue,
                        borderWidth = borderWidth,
                        modifier = Modifier.weight(1f),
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
                    label = "L$",
                    value = balanceValue,
                    borderWidth = borderWidth,
                    modifier = Modifier.weight(0.9f),
                )
                PipBoyTelemetryCell(
                    label = crtLabel,
                    value = crtValue,
                    borderWidth = borderWidth,
                    modifier = Modifier.weight(0.75f),
                )
            }
        }
    }
}

internal fun formatPipBoyBalanceValue(balance: String): String = balance
    .filterNot(LocaleFormatters::isDirectionalMark)
    .trim()
    .removePrefix("L$")
    .trim()
    .ifBlank { "—" }

internal fun formatPipBoyCoordinates(position: Vec3?): String {
    if (position == null) return "—"
    if (!position.x.isFinite() || !position.y.isFinite() || !position.z.isFinite()) return "—"
    return "${position.x.roundToInt()},${position.y.roundToInt()},${position.z.roundToInt()}"
}

internal fun resolvePipBoyLinkGaugeBars(
    status: PresenceStatus,
    simTelemetry: SimTelemetry,
): Int {
    val baseBars = when (status) {
        PresenceStatus.ONLINE -> 8
        PresenceStatus.AWAY, PresenceStatus.BUSY -> 5
    }
    if (!simTelemetry.hasLiveSample) return baseBars
    val lossPenalty = when {
        simTelemetry.packetLossRatio >= 0.15f -> 4
        simTelemetry.packetLossRatio >= 0.05f -> 2
        simTelemetry.packetLossRatio > 0.02f -> 1
        else -> 0
    }
    val fps = simTelemetry.simFps
    val fpsPenalty = when {
        fps == null -> 0
        fps < 20f -> 3
        fps < 35f -> 1
        else -> 0
    }
    return (baseBars - lossPenalty - fpsPenalty).coerceIn(1, 8)
}

@Composable
private fun PipBoyRailTelemetryBlock(
    session: ViewerSession,
    balanceValue: String,
    crtStateLabel: String,
    borderWidth: Dp,
    modifier: Modifier = Modifier,
) {
    val presence by session.presenceConfig.collectAsStateWithLifecycle()
    val simTelemetry by session.simTelemetry.collectAsStateWithLifecycle()
    val positionValue = collectPipBoyCoordinates(session)
    val status = presence.status
    val statusLabel = status.localizedShortLabel().uppercase(Locale.getDefault())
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
        )
        PipBoyTelemetryCell(
            label = "L$",
            value = balanceValue,
            borderWidth = borderWidth,
            modifier = Modifier.fillMaxWidth(),
            stacked = true,
        )
        PipBoyTelemetryCell(
            label = stringResource(R.string.shell_pipboy_telemetry_crt),
            value = crtStateLabel,
            borderWidth = borderWidth,
            modifier = Modifier.fillMaxWidth(),
            stacked = true,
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
) {
    val cs = MaterialTheme.colorScheme
    val cellShape = RoundedCornerShape(LocalLinkpointLayout.current.cornerSmall)
    val spokenValue = if (value == "—") {
        stringResource(R.string.shell_pipboy_telemetry_unavailable)
    } else {
        value
    }
    val cellDescription = stringResource(R.string.shell_pipboy_telemetry_cell_cd, label, spokenValue)
    val cellBackground = remember(cs) { cs.subtleContainerTint(ContainerTone.PRIMARY) }
    val cellModifier = modifier
        .background(cellBackground, cellShape)
        .themedBorder(color = cs.outlineVariant, width = borderWidth, shape = cellShape)
        .semantics(mergeDescendants = true) {
            contentDescription = cellDescription
        }
        .padding(horizontal = 6.dp, vertical = if (stacked) 3.dp else 4.dp)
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
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val contrastTokens = remember(cs, lp.isLight, lp.trackOutline) {
        resolvePipBoyRuntimeContrastTokens(
            colorScheme = cs,
            isLight = lp.isLight,
            trackOutline = lp.trackOutline,
        )
    }
    val cellBackground = remember(cs) { cs.subtleContainerTint(ContainerTone.PRIMARY) }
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
            .padding(horizontal = 6.dp, vertical = 3.dp),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
    ) {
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

/**
 * Exhaustive 7-sector SGC chevron mapping for all 12 [NavDestination] entries in [StargateCommandShell].
 */
internal enum class StargateChevronSector(
    val chevronIndex: Int,
    @param:StringRes val labelRes: Int,
) {
    COMMS(chevronIndex = 0, labelRes = R.string.shell_stargate_sector_comms),
    CONTACTS(chevronIndex = 1, labelRes = R.string.shell_stargate_sector_contacts),
    CARTOGRAPHY(chevronIndex = 2, labelRes = R.string.shell_stargate_sector_cartography),
    GATE_ROOM(chevronIndex = 3, labelRes = R.string.shell_stargate_sector_gate_room),
    ARMORY(chevronIndex = 4, labelRes = R.string.shell_stargate_sector_armory),
    OPERATIONS(chevronIndex = 5, labelRes = R.string.shell_stargate_sector_operations),
    COMMAND(chevronIndex = 6, labelRes = R.string.shell_stargate_sector_command),
    ;

    val chevronNumber: Int
        get() = chevronIndex + 1

    companion object {
        const val CHEVRON_COUNT: Int = 7

        fun forDestination(destination: NavDestination): StargateChevronSector = when (destination) {
            NavDestination.CHAT -> COMMS
            NavDestination.FRIENDS, NavDestination.RADAR -> CONTACTS
            NavDestination.MAP, NavDestination.PARCEL -> CARTOGRAPHY
            NavDestination.WORLD -> GATE_ROOM
            NavDestination.INVENTORY, NavDestination.OUTFITS -> ARMORY
            NavDestination.OBJECTS, NavDestination.TRANSACTIONS -> OPERATIONS
            NavDestination.MUTE_LIST, NavDestination.MORE -> COMMAND
        }
    }
}

private val STARGATE_RAIL_HEADER_LABEL_HEIGHT = 20.dp
private val STARGATE_RAIL_UNMERGED_BASE_HEADER_HEIGHT = 44.dp

/**
 * Fixed vertical chrome budget passed from [StargateCommandShell] to [ScrollableShellRail] so
 * [computeFitRailMetrics] accounts for the `SGC` label, horizontal divider(s), uncounted `Column`
 * gaps, and, when compact landscape mode merges the top bar into the rail, the 48dp
 * [ShellCompactRailHeaderSection].
 */
@Immutable
internal data class StargateRailChromeBudget(
    val baseHeaderHeight: Dp,
    val minHeaderHeight: Dp,
    val extraFixedHeight: Dp,
)

internal fun resolveStargateRailChromeBudget(
    baseGap: Dp,
    mergeHeaderIntoRail: Boolean,
    dividerThickness: Dp,
): StargateRailChromeBudget {
    val safeGap = baseGap.coerceAtLeast(0.dp)
    val safeDivider = dividerThickness.coerceAtLeast(0.dp)
    return if (mergeHeaderIntoRail) {
        val mergedHeaderHeight = SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT + STARGATE_RAIL_HEADER_LABEL_HEIGHT
        StargateRailChromeBudget(
            baseHeaderHeight = mergedHeaderHeight,
            minHeaderHeight = mergedHeaderHeight,
            extraFixedHeight = safeDivider * 2 + safeGap * 3,
        )
    } else {
        StargateRailChromeBudget(
            baseHeaderHeight = STARGATE_RAIL_UNMERGED_BASE_HEADER_HEIGHT,
            minHeaderHeight = STARGATE_RAIL_HEADER_LABEL_HEIGHT,
            extraFixedHeight = safeDivider + safeGap,
        )
    }
}

private val STARGATE_COMPACT_INLINE_MIN_WIDTH: Dp = 480.dp
private val STARGATE_COMPACT_INLINE_WIDE_WIDTH: Dp = 600.dp
private val STARGATE_COMPACT_INLINE_STRIP_WIDE_WIDTH: Dp = 76.dp
private val STARGATE_COMPACT_INLINE_STRIP_COMPACT_WIDTH: Dp = 64.dp
private val STARGATE_COMPACT_INLINE_STRIP_HEIGHT: Dp = 10.dp
private val STARGATE_COMPACT_HAIRLINE_STRIP_HEIGHT: Dp = 4.dp
private val STARGATE_FULL_STRIP_HEIGHT: Dp = 10.dp

internal enum class StargateHeaderChevronMode {
    FULL_ROW,
    COMPACT_INLINE,
    COMPACT_HAIRLINE,
}

@Immutable
internal data class StargateHeaderChevronLayout(
    val mode: StargateHeaderChevronMode,
    val stripWidth: Dp = Dp.Unspecified,
    val stripHeight: Dp,
)

/**
 * Resolves how [StargateCommandShell] renders its 7-chevron telemetry strip across normal-height
 * and compact-height viewports, matching the tiered degradation model in
 * [resolveDesktopMenuStargateTelemetryLayout]:
 * - Normal height (`!collapseHeaderToSingleLine`): full-width 10dp strip + locked-sector readout.
 * - Compact height with effective width >= 480dp: compact 64-76dp x 10dp inline strip inside the
 *   single-line header row (keeping total header height <= 48dp and omitting the text readout).
 * - Compact height with effective width < 480dp (narrow phones or elevated font scale >= 1.5x):
 *   slim 4dp full-width hairline strip above the single-line header row so title and actions keep
 *   full horizontal width.
 */
internal fun resolveStargateHeaderChevronLayout(
    collapseHeaderToSingleLine: Boolean,
    viewportWidth: Dp,
    fontScale: Float = 1f,
): StargateHeaderChevronLayout {
    if (!collapseHeaderToSingleLine) {
        return StargateHeaderChevronLayout(
            mode = StargateHeaderChevronMode.FULL_ROW,
            stripHeight = STARGATE_FULL_STRIP_HEIGHT,
        )
    }
    val effectiveWidth = (viewportWidth.coerceAtLeast(0.dp).value / fontScale.coerceAtLeast(1f)).dp
    return when {
        effectiveWidth >= STARGATE_COMPACT_INLINE_WIDE_WIDTH -> StargateHeaderChevronLayout(
            mode = StargateHeaderChevronMode.COMPACT_INLINE,
            stripWidth = STARGATE_COMPACT_INLINE_STRIP_WIDE_WIDTH,
            stripHeight = STARGATE_COMPACT_INLINE_STRIP_HEIGHT,
        )

        effectiveWidth >= STARGATE_COMPACT_INLINE_MIN_WIDTH -> StargateHeaderChevronLayout(
            mode = StargateHeaderChevronMode.COMPACT_INLINE,
            stripWidth = STARGATE_COMPACT_INLINE_STRIP_COMPACT_WIDTH,
            stripHeight = STARGATE_COMPACT_INLINE_STRIP_HEIGHT,
        )

        else -> StargateHeaderChevronLayout(
            mode = StargateHeaderChevronMode.COMPACT_HAIRLINE,
            stripHeight = STARGATE_COMPACT_HAIRLINE_STRIP_HEIGHT,
        )
    }
}

/**
 * 10. Stargate Command: angular tactical shell crowned by a 7-chevron telemetry strip
 * with active chevron lock indicator and geometric bottom/side navigation.
 */
@Composable
internal fun StargateCommandShell(
    state: ShellChromeState,
    content: @Composable () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val stargateColors = stargateTacticalColors(cs, surfaceBackground = cs.surfaceContainerLow)
    val activeSector = StargateChevronSector.forDestination(state.selectedDestination)
    val sectorLabel = stringResource(activeSector.labelRes)
    val sectorLabelUpper = sectorLabel.uppercase(Locale.getDefault())
    val destinationLabel = localizedTabLabel(
        destination = state.selectedDestination,
        casing = ShellTabLabelCasing.DEFAULT,
        useRailLabel = true,
    )
    val navShape = state.look.navIndicatorShape
    val spacingUnit = state.layout.spacingUnit
    val listSpacing = state.look.listSpacing
    val packGeometry = state.packGeometry
    val panelGap = packGeometry.panelGapDp.dp
    val dockBarHeight = packGeometry.dockBarHeightDp.dp
    val chromeRuleWidth = resolveShellRuleWidth(state.layout.borderWidth, fallback = 1.25.dp)
    val chromeElevation = resolveShellChromeElevation(state.look.shadowPolicy, state.look.cardElevation)
    val compactPolicy = rememberShellCompactHeightPolicy(state)
    val viewportWidth = state.viewportWidthDp ?: rememberWindowWidthDp()
    val chevronLayout = resolveStargateHeaderChevronLayout(
        collapseHeaderToSingleLine = compactPolicy.collapseHeaderToSingleLine,
        viewportWidth = viewportWidth,
        fontScale = currentEffectiveFontScale(),
    )
    val railBaseGap = (panelGap * 0.75f).coerceIn(4.dp, 8.dp)
    val railBudget = resolveStargateRailChromeBudget(
        baseGap = railBaseGap,
        mergeHeaderIntoRail = compactPolicy.mergeHeaderIntoRail,
        dividerThickness = chromeRuleWidth,
    )

    Row(
        modifier = Modifier
            .fillMaxSize()
            .background(cs.background)
            .testTag("shell_stargate_root"),
    ) {
        if (compactPolicy.useStartRail) {
            ScrollableShellRail(
                baseWidth = resolvePackRailBaseWidth(packGeometry),
                modifier = Modifier
                    .fillMaxHeight()
                    .background(cs.surfaceContainerLow)
                    .shadow(chromeElevation, RectangleShape)
                    .testTag("shell_stargate_rail"),
                // guardrail-allow-literal-content-padding: layout pack density clamp bounds
                contentPadding = PaddingValues(
                    vertical = (spacingUnit * 0.75f).coerceIn(6.dp, 10.dp),
                    horizontal = (spacingUnit * 0.5f).coerceIn(4.dp, 8.dp),
                ),
                baseGap = railBaseGap,
                baseItemHeight = 68.dp,
                baseHeaderHeight = railBudget.baseHeaderHeight,
                minHeaderHeight = railBudget.minHeaderHeight,
                extraFixedHeight = railBudget.extraFixedHeight,
                horizontalAlignment = Alignment.CenterHorizontally,
                overflowFadeColor = cs.surfaceContainerLow,
            ) {
                val isCompressed = fitMetrics.compressionPass > 0
                if (compactPolicy.mergeHeaderIntoRail) {
                    ShellCompactRailHeaderSection(state = state)
                    ThemedHorizontalDivider(thickness = chromeRuleWidth, color = stargateColors.divider)
                }
                Text(
                    text = stringResource(R.string.shell_design_pack_sgc),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 2.sp,
                    color = stargateColors.labelColor,
                )
                ThemedHorizontalDivider(thickness = chromeRuleWidth, color = stargateColors.divider)
                val activeTabColors = cs.opaqueContainerColors(ContainerTone.PRIMARY)
                val railTabChromeColors = resolveStargateTabChromeColors(
                    colorScheme = cs,
                    activeSurface = activeTabColors.container,
                    inactiveSurface = cs.surfaceContainer,
                    outerSurface = cs.surfaceContainerLow,
                )
                NavDestination.ALL_ITEMS.forEach { dest ->
                    val active = state.isDestinationActive(dest)
                    ShellTabSurface(
                        selected = active,
                        shape = navShape,
                        color = if (active) railTabChromeColors.activeContainer else cs.surfaceContainer,
                        border = LocalLinkpointLook.current.borderStroke(
                            color = if (active) railTabChromeColors.activeBorder else railTabChromeColors.inactiveBorder,
                            width = if (active) (chromeRuleWidth * 1.25f).coerceAtLeast(1.5.dp) else chromeRuleWidth,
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
                            badgeCount = state.badgeCount(dest),
                            active = active,
                            isCompressed = isCompressed,
                            iconTint = if (active) railTabChromeColors.activeContent else cs.onSurfaceVariant,
                            labelText = localizedTabLabel(dest, ShellTabLabelCasing.UPPERCASE, useRailLabel = true),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(
                                    vertical = if (isCompressed) 2.dp else 6.dp,
                                    horizontal = if (isCompressed) 2.dp else 4.dp,
                                ),
                            iconSize = if (isCompressed) 15.dp else 18.dp,
                            labelColor = if (active) railTabChromeColors.activeContent else cs.onSurfaceVariant,
                            labelFontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                            leadingChrome = {
                                StargateChevronLockBar(
                                    active = active,
                                    activeColor = railTabChromeColors.activeContent,
                                    inactiveColor = railTabChromeColors.inactiveLockBar,
                                    modifier = Modifier.testTag("stargate_chevron_lock_${dest.testTagKey}"),
                                )
                            },
                        )
                    }
                }
            }
            ThemedVerticalDivider(thickness = chromeRuleWidth, color = stargateColors.divider)
        }

        ShellScaffoldFrame(
            state = state,
            modifier = Modifier.weight(1f),
            containerColor = cs.background,
            topBar = {
                ShellTopBarFrame(
                    host = state.host,
                    modifier = Modifier.background(cs.surfaceContainerLow),
                ) {
                    // 7-chevron telemetry strip + technical coordinate lock readout
                    when (chevronLayout.mode) {
                        StargateHeaderChevronMode.FULL_ROW -> {
                            BoxWithConstraints(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = 2.dp),
                            ) {
                                val rowSpacing = 8.dp
                                val minStripWidth = minOf(96.dp, maxWidth * 0.35f)
                                val readoutMaxWidth = (maxWidth - minStripWidth - rowSpacing).coerceAtLeast(0.dp)
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(rowSpacing),
                                ) {
                                    StargateChevronStrip(
                                        activeSector = activeSector,
                                        destinationLabel = destinationLabel,
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(chevronLayout.stripHeight),
                                    )
                                    Text(
                                        text = stringResource(
                                            R.string.shell_design_pack_chv_0_locked,
                                            activeSector.chevronNumber,
                                            sectorLabelUpper,
                                        ),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        letterSpacing = 1.sp,
                                        color = stargateColors.labelColor,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier
                                            .widthIn(max = readoutMaxWidth)
                                            .testTag("stargate_chevron_readout"),
                                    )
                                }
                            }
                        }

                        StargateHeaderChevronMode.COMPACT_HAIRLINE -> {
                            StargateChevronStrip(
                                activeSector = activeSector,
                                destinationLabel = destinationLabel,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = LocalLinkpointDensity.current.screenPadding)
                                    .height(chevronLayout.stripHeight),
                            )
                        }

                        StargateHeaderChevronMode.COMPACT_INLINE -> Unit
                    }
                    val chevronSectorSubtitle = if (state.subtitle.isNotBlank()) {
                        "$sectorLabelUpper · ${state.subtitle.uppercase(Locale.getDefault())}"
                    } else {
                        sectorLabelUpper
                    }
                    ShellHeaderWithBottomRule(
                        overlayRule = compactPolicy.collapseHeaderToSingleLine,
                        rule = { ThemedHorizontalDivider(thickness = chromeRuleWidth, color = stargateColors.divider) },
                    ) {
                        ShellHeaderRow(
                            state = state,
                            subtitleText = stringResource(
                                R.string.shell_design_pack_chevron,
                                activeSector.chevronNumber,
                                chevronSectorSubtitle,
                            ),
                            titleStyle = MaterialTheme.typography.titleMedium,
                            titleColor = stargateColors.labelColor,
                            titleFontWeight = FontWeight.Bold,
                            titleLetterSpacing = 1.4.sp,
                            trailingActions = {
                                if (chevronLayout.mode == StargateHeaderChevronMode.COMPACT_INLINE) {
                                    val inlineSpacing = LocalLinkpointLook.current.densityTokens.listSpacing
                                    StargateChevronStrip(
                                        activeSector = activeSector,
                                        destinationLabel = destinationLabel,
                                        modifier = Modifier
                                            .width(chevronLayout.stripWidth)
                                            .height(chevronLayout.stripHeight),
                                    )
                                    Spacer(Modifier.width(inlineSpacing))
                                    HeaderActionIcons(
                                        state = state,
                                        reservedLeadingWidthDp = chevronLayout.stripWidth + inlineSpacing,
                                    )
                                } else {
                                    HeaderActionIcons(state)
                                }
                            },
                            modifier = Modifier
                                .testTag("shell_stargate_header")
                                .padding(
                                    start = LocalLinkpointDensity.current.screenPadding,
                                    end = 4.dp,
                                    top = if (compactPolicy.collapseHeaderToSingleLine) 0.dp else 2.dp,
                                    bottom = if (compactPolicy.collapseHeaderToSingleLine) 0.dp else 6.dp,
                                ),
                        )
                    }
                }
            },
            bottomBar = {
                ShellBottomBarContainer(
                    minHeight = dockBarHeight,
                    color = cs.surfaceContainerLow,
                    tonalElevation = chromeElevation,
                    shadowElevation = chromeElevation,
                    modifier = Modifier.testTag("shell_stargate_dock"),
                ) {
                    ThemedHorizontalDivider(thickness = chromeRuleWidth, color = stargateColors.divider)
                    AdaptiveCompactNavBar(
                        items = NavDestination.COMPACT_ITEMS,
                        selectedItem = state.selectedDestination.compactSelection(),
                        // guardrail-allow-literal-content-padding: layout pack density clamp bounds
                        contentPadding = PaddingValues(
                            horizontal = (spacingUnit * 0.5f).coerceIn(4.dp, 8.dp),
                            vertical = (spacingUnit * 0.4f).coerceIn(4.dp, 6.dp),
                        ),
                        horizontalArrangement = Arrangement.spacedBy((listSpacing * 0.5f).coerceIn(2.dp, 6.dp)),
                        scrollHorizontalArrangement = Arrangement.spacedBy((listSpacing * 0.5f).coerceIn(2.dp, 6.dp)),
                    ) { dest, itemModifier, isScrollable ->
                        val active = state.selectedDestination.compactSelection() == dest
                        val activeTabColors = cs.opaqueContainerColors(ContainerTone.PRIMARY)
                        val dockTabChromeColors = resolveStargateTabChromeColors(
                            colorScheme = cs,
                            activeSurface = activeTabColors.container,
                            inactiveSurface = cs.surfaceContainerLow,
                            outerSurface = cs.surfaceContainerLow,
                        )
                        Box(
                            modifier = itemModifier
                                .defaultMinSize(minHeight = 52.dp)
                                .clip(navShape)
                                .background(if (active) dockTabChromeColors.activeContainer else Color.Transparent)
                                .themedBorder(
                                    color = if (active) dockTabChromeColors.activeBorder else dockTabChromeColors.inactiveBorder,
                                    width = if (active) chromeRuleWidth else (chromeRuleWidth * 0.6f).coerceAtLeast(0.75.dp),
                                    shape = navShape,
                                )
                                .shellTabSelectable(
                                    selected = active,
                                    shape = navShape,
                                    onClick = { state.onSelectDestination(dest) },
                                )
                                .padding(vertical = 6.dp, horizontal = if (isScrollable) LocalLinkpointDensity.current.listSpacing else 2.dp)
                                .testTag("nav_tab_${dest.testTagKey}"),
                            contentAlignment = Alignment.Center,
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                            ) {
                                StargateChevronLockBar(
                                    active = active,
                                    activeColor = dockTabChromeColors.activeContent,
                                    inactiveColor = dockTabChromeColors.inactiveLockBar,
                                    modifier = Modifier.testTag("stargate_chevron_lock_${dest.testTagKey}"),
                                )
                                ShellBadgedTabIcon(
                                    destination = dest,
                                    badgeCount = state.badgeCount(dest),
                                    tint = if (active) dockTabChromeColors.activeContent else cs.onSurfaceVariant,
                                    iconSize = 18.dp,
                                    active = active,
                                )
                                Text(
                                    text = localizedTabLabel(dest, ShellTabLabelCasing.UPPERCASE),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                    color = if (active) dockTabChromeColors.activeContent else cs.onSurfaceVariant,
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
internal fun StargateChevronLockBar(
    active: Boolean,
    activeColor: Color,
    inactiveColor: Color,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .width(if (active) 18.dp else 8.dp)
            .height(2.5.dp)
            .background(if (active) activeColor else inactiveColor),
    )
}

@Immutable
internal data class StargateTabChromeColors(
    val activeBorder: Color,
    val activeContainer: Color,
    val activeContent: Color,
    val inactiveBorder: Color,
    val inactiveLockBar: Color,
)

internal fun resolveStargateTabChromeColors(
    colorScheme: ColorScheme,
    activeSurface: Color,
    inactiveSurface: Color,
    outerSurface: Color = colorScheme.surfaceContainerLow,
): StargateTabChromeColors {
    val activeBg = activeSurface.copy(alpha = 1f)
    val outerBg = outerSurface.copy(alpha = 1f)
    val inactiveBg = inactiveSurface.copy(alpha = 1f)
    val defaultActiveContent = colorScheme.onPrimaryContainer.copy(alpha = 1f)
    val singleSurfaceBorder = ColorContrast.ensureMinContrast(
        fg = colorScheme.primary,
        bg = activeBg,
        minRatio = ColorContrast.WCAG_AA_CHROME,
    )
    val (activeBorder, activeContainer, activeContent) = if (
        ColorContrast.contrastRatio(singleSurfaceBorder, activeBg) >= ColorContrast.WCAG_AA_CHROME &&
        ColorContrast.contrastRatio(singleSurfaceBorder, outerBg) >= ColorContrast.WCAG_AA_CHROME
    ) {
        Triple(singleSurfaceBorder, activeBg, defaultActiveContent)
    } else {
        val dualSurfaceBorder = ColorContrast.ensureMinContrastAgainstBoth(
            fg = colorScheme.primary,
            bg1 = activeBg,
            bg2 = outerBg,
            minRatio = ColorContrast.WCAG_AA_CHROME,
        )
        if (
            ColorContrast.contrastRatio(dualSurfaceBorder, activeBg) >= ColorContrast.WCAG_AA_CHROME &&
            ColorContrast.contrastRatio(dualSurfaceBorder, outerBg) >= ColorContrast.WCAG_AA_CHROME
        ) {
            Triple(dualSurfaceBorder, activeBg, defaultActiveContent)
        } else {
            val borderAnchor = ColorContrast.highestContrastAnchor(outerBg)
            val adjustedContainer = ColorContrast.ensureMinContrast(
                fg = activeBg,
                bg = borderAnchor,
                minRatio = ColorContrast.WCAG_AA_CHROME,
            )
            val adjustedBorder = ColorContrast.ensureMinContrastAgainstBoth(
                fg = colorScheme.primary,
                bg1 = adjustedContainer,
                bg2 = outerBg,
                minRatio = ColorContrast.WCAG_AA_CHROME,
            )
            val adjustedContent = ColorContrast.bestOnColor(
                container = adjustedContainer,
                preferred = defaultActiveContent,
                alternate = colorScheme.onSurface,
                minRatio = ColorContrast.WCAG_AA_TEXT,
            )
            Triple(adjustedBorder, adjustedContainer, adjustedContent)
        }
    }
    val inactiveStroke = ColorContrast.ensureMinContrast(
        fg = colorScheme.outlineVariant,
        bg = inactiveBg,
        minRatio = ColorContrast.WCAG_AA_CHROME,
    )
    return StargateTabChromeColors(
        activeBorder = activeBorder,
        activeContainer = activeContainer,
        activeContent = activeContent,
        inactiveBorder = inactiveStroke,
        inactiveLockBar = inactiveStroke,
    )
}

@Immutable
internal data class StargateChevronStripColors(
    val active: Color,
    val engaged: Color,
    val idle: Color,
    val activeHighlight: Color,
    val engagedHighlight: Color,
)

internal fun resolveStargateChevronStripColors(
    colorScheme: ColorScheme,
    surfaceBackground: Color = colorScheme.surfaceContainerLow,
): StargateChevronStripColors {
    val bg = surfaceBackground.copy(alpha = 1f)
    val tactical = stargateTacticalColors(colorScheme, surfaceBackground = bg)
    val activeHighlight = ColorContrast.bestOnColor(
        container = tactical.chevronActive,
        preferred = colorScheme.onPrimary,
        alternate = colorScheme.onSurface,
        minRatio = ColorContrast.WCAG_AA_CHROME,
    )
    val engagedHighlight = ColorContrast.bestOnColor(
        container = tactical.chevronIdle,
        preferred = colorScheme.onPrimary,
        alternate = colorScheme.onSurface,
        minRatio = ColorContrast.WCAG_AA_CHROME,
    )
    return StargateChevronStripColors(
        active = tactical.chevronActive,
        engaged = tactical.chevronIdle,
        idle = tactical.chevronUnengaged,
        activeHighlight = activeHighlight,
        engagedHighlight = engagedHighlight,
    )
}

@Composable
internal fun StargateChevronStrip(
    activeSector: StargateChevronSector,
    destinationLabel: String,
    modifier: Modifier = Modifier,
    onEngagementSnapshot: ((List<Float>) -> Unit)? = null,
    surfaceBackground: Color = MaterialTheme.colorScheme.surfaceContainerLow,
) {
    val cs = MaterialTheme.colorScheme
    val stripColors = resolveStargateChevronStripColors(cs, surfaceBackground = surfaceBackground)
    val motion = LocalLinkpointMotion.current
    val sectorLabel = stringResource(activeSector.labelRes)
    val stripStateDescription = stringResource(
        R.string.shell_stargate_chevron_strip_state,
        activeSector.chevronNumber,
        StargateChevronSector.CHEVRON_COUNT,
        sectorLabel,
        destinationLabel,
    )
    val activeChevron = activeSector.chevronIndex
    val colorSpec = remember(motion) {
        if (motion.isMotionCollapsed) snap<Color>() else motion.toggleSlideSpec<Color>()
    }
    val floatSpec = remember(motion) {
        if (motion.isMotionCollapsed) snap<Float>() else motion.toggleSlideSpec<Float>()
    }
    val chevronColors = List(StargateChevronSector.CHEVRON_COUNT) { index ->
        val targetColor = when {
            index == activeChevron -> stripColors.active
            index < activeChevron -> stripColors.engaged
            else -> stripColors.idle
        }
        val animatedColor by animateColorAsState(
            targetValue = targetColor,
            animationSpec = colorSpec,
            label = "stargateChevronColor_$index",
        )
        if (motion.isMotionCollapsed) targetColor else animatedColor
    }
    val chevronProgress = List(StargateChevronSector.CHEVRON_COUNT) { index ->
        val targetProgress = when {
            index == activeChevron -> 1f
            index < activeChevron -> 0.65f
            else -> 0f
        }
        val animatedProgress by animateFloatAsState(
            targetValue = targetProgress,
            animationSpec = floatSpec,
            label = "stargateChevronEngagement_$index",
        )
        if (motion.isMotionCollapsed) targetProgress else animatedProgress
    }
    if (onEngagementSnapshot != null) {
        SideEffect {
            onEngagementSnapshot(chevronProgress)
        }
    }
    val chevronPath = remember { Path() }
    val segmentCache = remember { StargateChevronSegmentCache() }
    Canvas(
        modifier = modifier
            .clipToBounds()
            .testTag("stargate_chevron_strip")
            .semantics {
                stateDescription = stripStateDescription
            },
    ) {
        val count = StargateChevronSector.CHEVRON_COUNT
        if (count <= 0 || size.width <= 0f || size.height <= 0f) return@Canvas
        val segments = segmentCache.getOrCompute(
            totalWidth = size.width,
            count = count,
            preferredGapPx = 6.dp.toPx(),
            isRtl = layoutDirection == LayoutDirection.Rtl,
        )
        if (segments.isEmpty()) return@Canvas
        for (segment in segments) {
            val i = segment.logicalIndex
            val left = segment.left
            val segWidth = segment.width
            val color = chevronColors[i]
            val progress = chevronProgress[i].coerceIn(0f, 1f)
            val tip = 4.dp.toPx().coerceAtMost(segWidth * 0.25f)
            chevronPath.rewind()
            chevronPath.moveTo(left + tip, 0f)
            chevronPath.lineTo(left + segWidth - tip, 0f)
            chevronPath.lineTo(left + segWidth, size.height)
            chevronPath.lineTo(left, size.height)
            chevronPath.close()
            drawPath(path = chevronPath, color = color)
            if (progress > 0.01f) {
                val availableSpan = (segWidth - tip * 2f).coerceAtLeast(0f)
                val insetSpan = availableSpan * progress
                val highlightLeft = left + tip + (availableSpan - insetSpan) * 0.5f
                val highlightHeight = (size.height * 0.28f).coerceIn(0f, size.height)
                if (insetSpan > 0f && highlightHeight > 0f) {
                    val highlightBase = if (i == activeChevron) {
                        stripColors.activeHighlight
                    } else {
                        stripColors.engagedHighlight
                    }
                    drawRect(
                        color = highlightBase.copy(alpha = 0.35f * progress),
                        topLeft = Offset(highlightLeft, 0f),
                        size = Size(insetSpan, highlightHeight),
                    )
                }
            }
        }
    }
}

internal val LIQUID_GLASS_DOCK_OVERFLOW_CHEVRON_INSET: Dp = 10.dp

/**
 * Explicit vertical chrome budget for [LiquidGlassShell]'s floating start rail so
 * [computeFitRailMetrics] accounts for the conditional 48dp [ShellCompactRailHeaderSection],
 * divider thickness, and extra `Column` gap when the top header is merged into the rail.
 */
@Immutable
internal data class LiquidGlassRailChromeBudget(
    val baseHeaderHeight: Dp,
    val minHeaderHeight: Dp,
    val extraFixedHeight: Dp,
)

internal fun resolveLiquidGlassRailChromeBudget(
    baseGap: Dp,
    mergeHeaderIntoRail: Boolean,
    dividerThickness: Dp,
): LiquidGlassRailChromeBudget {
    val safeGap = baseGap.coerceAtLeast(0.dp)
    val safeDivider = dividerThickness.coerceAtLeast(0.dp)
    return if (mergeHeaderIntoRail) {
        // baseHeaderHeight accounts for the 48dp ShellCompactRailHeaderSection trigger and 1 Column gap;
        // extraFixedHeight adds the divider thickness and its 1 remaining uncounted Column gap.
        LiquidGlassRailChromeBudget(
            baseHeaderHeight = SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT,
            minHeaderHeight = SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT,
            extraFixedHeight = safeDivider + safeGap,
        )
    } else {
        LiquidGlassRailChromeBudget(
            baseHeaderHeight = 0.dp,
            minHeaderHeight = SHELL_FIT_RAIL_MIN_HEADER_HEIGHT,
            extraFixedHeight = 0.dp,
        )
    }
}

/**
 * Resolves a WCAG 2.2 AA non-text contrast (>= 3.0:1) divider color for [LiquidGlassShell]'s
 * landscape start rail, using [ResolvedLook.liquidGlassRimBorder] under active frosted glass and
 * a contrast-verified divider over opaque `surfaceContainerHigh` when glass effects are disabled.
 */
internal fun resolveLiquidGlassRailDividerColor(
    colorScheme: ColorScheme,
    look: ResolvedLook,
    glassEnabled: Boolean,
): Color = if (glassEnabled) {
    look.liquidGlassRimBorder
} else {
    ColorContrast.ensureMinContrast(
        fg = colorScheme.outlineVariant,
        bg = colorScheme.surfaceContainerHigh.copy(alpha = 1f),
        minRatio = ColorContrast.WCAG_AA_CHROME,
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
    val chromeElevation = resolveShellChromeElevation(
        shadowPolicy = look.shadowPolicy,
        cardElevation = look.cardElevation,
        surfaceTreatment = look.surfaceTreatment,
        glassEnabled = glassEnabled,
    )
    val glassContainerShape = RoundedCornerShape(layout.cornerLarge)
    val compactPolicy = rememberShellCompactHeightPolicy(state)
    val collapseHeader = compactPolicy.collapseHeaderToSingleLine || state.isUltraCompactWidth
    val dockPillRadius = 999.dp
    val dockPillShape = RoundedCornerShape(dockPillRadius)
    val showBottomDock = !compactPolicy.hideBottomBar && !imeVisible
    val isWorldDestination = state.selectedDestination == NavDestination.WORLD
    val bookLeadingPaneWidthDp = rememberBookLeadingPaneWidthDp(state.viewportWidthDp)
    val bookDockWidthDp = if (!compactPolicy.useStartRail) bookLeadingPaneWidthDp else null
    val forceScrollBookDock = bookDockWidthDp != null && shouldScrollCompactNavBar(
        windowWidthDp = bookDockWidthDp,
        fontScale = currentEffectiveFontScale(),
    )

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
    val startOverlayInsetDp = if (compactPolicy.useStartRail) with(density) { startRailWidthPx.toDp() } else 0.dp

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

    var coveredSafeAreaSides: WindowInsetsSides? = null
    if (topOverlayInsetDp > 0.dp) {
        coveredSafeAreaSides = coveredSafeAreaSides?.plus(WindowInsetsSides.Top) ?: WindowInsetsSides.Top
    }
    if (bottomOverlayInsetDp > 0.dp) {
        coveredSafeAreaSides = coveredSafeAreaSides?.plus(WindowInsetsSides.Bottom) ?: WindowInsetsSides.Bottom
    }
    if (startOverlayInsetDp > 0.dp) {
        coveredSafeAreaSides = coveredSafeAreaSides?.plus(WindowInsetsSides.Start) ?: WindowInsetsSides.Start
    }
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
        if (compactPolicy.useStartRail) {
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
                            rimWidth = chromeRuleWidth,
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
                            // guardrail-allow-literal-content-padding: layout pack density clamp bounds
                            contentPadding = PaddingValues(
                                vertical = (spacingUnit * 0.6f).coerceIn(6.dp, 10.dp),
                                horizontal = (spacingUnit * 0.4f).coerceIn(4.dp, 6.dp),
                            ),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            baseGap = railBaseGap,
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
                            NavDestination.ALL_ITEMS.forEach { dest ->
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
                                        vertical = if (isCompressed) 2.dp else 6.dp,
                                        horizontal = if (isCompressed) 2.dp else 4.dp,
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
                applyStatusBarsPadding = !compactPolicy.useStartRail && mergedHeaderErrorBannerActive,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .then(if (compactPolicy.useStartRail) Modifier.padding(start = startOverlayInsetDp) else Modifier)
                    .onSizeChanged { mergedErrorBannerHeightPx = it.height }
                    .then(
                        if (compactPolicy.useStartRail && mergedHeaderErrorBannerActive) {
                            Modifier.safeAreaChromePadding(WindowInsetsSides.Top + WindowInsetsSides.End)
                        } else {
                            Modifier
                        },
                    ),
            ) {}
        } else {
            val useBookLeadingTopChrome = bookLeadingPaneWidthDp != null
            val bookRailCanopyMaxWidth = if (useBookLeadingTopChrome && compactPolicy.useStartRail) {
                (bookLeadingPaneWidthDp - startOverlayInsetDp - panelGap * 2).coerceAtLeast(0.dp)
            } else {
                null
            }
            ShellTopBarFrame(
                host = state.host,
                applyStatusBarsPadding = !compactPolicy.useStartRail && !useBookLeadingTopChrome,
                modifier = Modifier
                    .align(if (useBookLeadingTopChrome) Alignment.TopStart else Alignment.TopCenter)
                    .then(
                        when {
                            compactPolicy.useStartRail -> Modifier.padding(start = startOverlayInsetDp)
                            bookLeadingPaneWidthDp != null -> Modifier.widthIn(max = bookLeadingPaneWidthDp)
                            else -> Modifier
                        },
                    )
                    .onSizeChanged { topBarHeightPx = it.height }
                    .then(
                        when {
                            compactPolicy.useStartRail -> Modifier.safeAreaChromePadding(WindowInsetsSides.Top + WindowInsetsSides.End)
                            useBookLeadingTopChrome -> Modifier.safeAreaChromePadding(WindowInsetsSides.Top + WindowInsetsSides.Start)
                            else -> Modifier
                        },
                    ),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            horizontal = panelGap,
                            vertical = if (collapseHeader) 0.dp else 4.dp,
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
                                rimWidth = chromeRuleWidth,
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
                                        forceCollapseSecondary = state.isWide,
                                    )
                                },
                                modifier = Modifier.padding(
                                    start = if (state.isUltraCompactWidth) LocalLinkpointDensity.current.screenPadding else LocalLinkpointDensity.current.sectionSpacing,
                                    end = if (state.isUltraCompactWidth) 4.dp else 6.dp,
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
        val snackbarHorizontalSides = if (startOverlayInsetDp > 0.dp) {
            WindowInsetsSides.End
        } else {
            WindowInsetsSides.Horizontal
        }
        val snackbarWindowInsets = safeSnackbarInsets()
            .only(WindowInsetsSides.Bottom)
            .union(WindowInsets(bottom = bottomOverlayInsetDp))
            .union(safeAreaChromeInsets().only(snackbarHorizontalSides))
        LinkpointSnackbarHost(
            hostState = state.snack,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(start = startOverlayInsetDp),
            windowInsets = snackbarWindowInsets,
        )

        // Floating pill bottom dock (compact portrait / non-wide, hidden when IME is visible)
        if (showBottomDock) {
            val dockOuterVerticalPadding = if (state.isUltraCompactWidth) {
                2.dp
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
                            rimWidth = chromeRuleWidth,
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
                            items = NavDestination.COMPACT_ITEMS,
                            selectedItem = state.selectedDestination.compactSelection(),
                            // guardrail-allow-literal-content-padding: layout pack density clamp bounds
                            contentPadding = PaddingValues(
                                horizontal = (spacingUnit * 0.5f).coerceIn(4.dp, 8.dp),
                                vertical = if (state.isUltraCompactWidth) 1.dp else 4.dp,
                            ),
                            horizontalArrangement = Arrangement.spacedBy((listSpacing * 0.25f).coerceIn(2.dp, 4.dp)),
                            scrollHorizontalArrangement = Arrangement.spacedBy((listSpacing * 0.4f).coerceIn(2.dp, 6.dp)),
                            forceScroll = forceScrollBookDock,
                            overflowFadeColor = cs.surfaceContainerHigh,
                            surfaceTreatment = look.surfaceTreatment,
                            overflowChevronInset = LIQUID_GLASS_DOCK_OVERFLOW_CHEVRON_INSET,
                            overflowChevronTint = look.liquidGlassForeground,
                        ) { dest, itemModifier, isScrollable ->
                            val active = state.selectedDestination.compactSelection() == dest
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
                                    .padding(vertical = 4.dp, horizontal = if (isScrollable) LocalLinkpointDensity.current.listSpacing else 2.dp)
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
): Color = ColorContrast.ensureMinContrast(
    fg = onSurface,
    bg = containerColor,
    minRatio = ColorContrast.WCAG_AA_TEXT,
)

internal fun resolveM3ExpressiveScrolledTopBarColor(
    colorScheme: ColorScheme,
): Color = if (colorScheme.surfaceContainer != colorScheme.surfaceContainerLow) {
    colorScheme.surfaceContainer
} else {
    colorScheme.surfaceContainerHigh
}

private val M3_EXPRESSIVE_RAIL_BASE_EXTRA_FIXED_HEIGHT = 4.dp

/**
 * Fixed vertical chrome budget passed from [M3ExpressiveShell] to [AdaptiveM3NavigationRail] so
 * [computeFitRailMetrics] accounts for the conditional 48dp [ShellCompactRailHeaderSection],
 * [ThemedHorizontalDivider], and extra `Column` gap when the top header merges into the rail.
 */
@Immutable
internal data class M3ExpressiveRailChromeBudget(
    val baseHeaderHeight: Dp,
    val minHeaderHeight: Dp,
    val extraFixedHeight: Dp,
)

internal fun resolveM3ExpressiveRailChromeBudget(
    baseGap: Dp,
    mergeHeaderIntoRail: Boolean,
    dividerThickness: Dp,
): M3ExpressiveRailChromeBudget {
    val safeGap = baseGap.coerceAtLeast(0.dp)
    val safeDivider = dividerThickness.coerceAtLeast(0.dp)
    return if (mergeHeaderIntoRail) {
        // baseHeaderHeight accounts for the 48dp ShellCompactRailHeaderSection trigger and 1 Column gap;
        // extraFixedHeight adds the baseline buffer, divider thickness, and the 1 remaining uncounted Column gap.
        M3ExpressiveRailChromeBudget(
            baseHeaderHeight = SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT,
            minHeaderHeight = SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT,
            extraFixedHeight = M3_EXPRESSIVE_RAIL_BASE_EXTRA_FIXED_HEIGHT + safeDivider + safeGap,
        )
    } else {
        M3ExpressiveRailChromeBudget(
            baseHeaderHeight = 0.dp,
            minHeaderHeight = SHELL_FIT_RAIL_MIN_HEADER_HEIGHT,
            extraFixedHeight = M3_EXPRESSIVE_RAIL_BASE_EXTRA_FIXED_HEIGHT,
        )
    }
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
    val selectedRailTextColor = resolveM3ExpressiveSelectedNavLabelColor(cs.onSurface, cs.surfaceContainer)
    val selectedCompressedRailTextColor = resolveM3ExpressiveSelectedNavLabelColor(
        cs.onPrimaryContainer,
        cs.primaryContainer,
    )
    val selectedBarTextColor = resolveM3ExpressiveSelectedNavLabelColor(cs.onSurface, cs.surfaceContainerHigh)
    val compactPolicy = rememberShellCompactHeightPolicy(state)
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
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
                NavDestination.ALL_ITEMS.forEach { dest ->
                    val active = state.isDestinationActive(dest)
                    val interactionSource = remember { MutableInteractionSource() }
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
                                maxLines = 2,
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
                        interactionSource = interactionSource,
                        modifier = Modifier
                            .shellTabFocusRing(interactionSource, navShape)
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
                    val collapseHeader = compactPolicy.collapseHeaderToSingleLine ||
                        currentEffectiveFontScale() >= 1.5f ||
                        state.isUltraCompactWidth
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
                        modifier = Modifier.padding(start = LocalLinkpointDensity.current.screenPadding, end = 4.dp),
                    )
                }
            },
            bottomBar = {
                if (rememberShouldScrollCompactNavBar()) {
                    ShellBottomBarContainer(
                        minHeight = dockBarHeight,
                        color = cs.surfaceContainerHigh,
                        border = chromeBorder,
                        tonalElevation = chromeTonalElevation,
                        shadowElevation = chromeElevation,
                        modifier = Modifier.testTag("shell_m3_expressive_dock"),
                    ) {
                        AdaptiveCompactNavBar(
                            items = NavDestination.COMPACT_ITEMS,
                            selectedItem = state.selectedDestination.compactSelection(),
                            forceScroll = true,
                            // guardrail-allow-literal-content-padding: layout pack density clamp bounds
                            contentPadding = PaddingValues(
                                horizontal = (spacingUnit * 0.6f).coerceIn(6.dp, 10.dp),
                                vertical = (spacingUnit * 0.45f).coerceIn(4.dp, 8.dp),
                            ),
                            scrollHorizontalArrangement = Arrangement.spacedBy((listSpacing * 0.6f).coerceIn(4.dp, 8.dp)),
                            minScrollItemWidth = 64.dp,
                        ) { dest, itemModifier, _ ->
                            val active = state.selectedDestination.compactSelection() == dest
                            Column(
                                modifier = itemModifier
                                    .defaultMinSize(minWidth = 64.dp, minHeight = 52.dp)
                                    .clip(navShape)
                                    .shellTabSelectable(
                                        selected = active,
                                        shape = navShape,
                                        onClick = { state.onSelectDestination(dest) },
                                    )
                                    .semantics { selected = active }
                                    .padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = 6.dp)
                                    .testTag("nav_tab_${dest.testTagKey}"),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .clip(navShape)
                                        .background(if (active) cs.primaryContainer else Color.Transparent)
                                        .padding(horizontal = LocalLinkpointDensity.current.menuItemHorizontalPadding, vertical = 4.dp),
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
                        NavDestination.COMPACT_ITEMS.forEach { dest ->
                            val active = state.selectedDestination.compactSelection() == dest
                            val interactionSource = remember { MutableInteractionSource() }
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
                                interactionSource = interactionSource,
                                playInteractionSound = false,
                                modifier = Modifier
                                    .shellTabFocusRing(interactionSource, navShape)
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
