package app.linkpoint.viewer.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItemColors
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isFinite
import androidx.compose.ui.unit.isSpecified
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.layout.LpPackGeometry
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.linkpointFocusRingIndicator
import app.linkpoint.viewer.ui.components.ThemedNavigationRailItem
import app.linkpoint.viewer.ui.components.audioClickable
import app.linkpoint.viewer.ui.components.rememberEffectiveLinkpointMotion
import app.linkpoint.viewer.ui.components.themedInteractiveState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Reads the active `labelSmall` line height in `dp` from [MaterialTheme.typography], falling back
 * to [SHELL_FIT_RAIL_SINGLE_LINE_TEXT_HEIGHT] (`16.dp`) when unspecified or non-`sp`.
 */
@Composable
fun currentRailLabelLineHeight(): Dp = MaterialTheme.typography.labelSmall.lineHeight
    .takeIf { it.isSp }
    ?.value
    ?.dp
    ?: SHELL_FIT_RAIL_SINGLE_LINE_TEXT_HEIGHT

/**
 * Scope provided to callers of [ScrollableShellRail], [DecoratedScrollableShellRail], and
 * [AdaptiveM3NavigationRail] exposing solved `fitRail` dimensions and automatic
 * [BringIntoViewRequester] / focus-scroll wiring for each rail item.
 */
interface AdaptiveShellRailScope : ColumnScope {
    val fitMetrics: FitRailMetrics
    val fontScale: Float
    val labelLineHeight: Dp
    val itemHeight: Dp
    val subItemHeight: Dp
    val headerHeight: Dp
    val itemSpacing: Dp
    val isOverflowing: Boolean
    val remainingHeight: Dp

    fun canWrapCompressedLabel(
        iconHeight: Dp = 18.dp,
        verticalPadding: Dp = 4.dp,
        lineHeight: Dp = this.labelLineHeight,
        badgeClearanceHeight: Dp = 0.dp,
    ): Boolean = canWrapCompressedRailLabel(
        fitMetrics = fitMetrics,
        fontScale = fontScale,
        iconHeight = iconHeight,
        verticalPadding = verticalPadding,
        lineHeight = lineHeight,
        badgeClearanceHeight = badgeClearanceHeight,
    )

    @Composable
    fun Modifier.railItemModifier(
        selected: Boolean,
        minHeight: Dp = itemHeight,
        applyMinHeight: Boolean = true,
        destination: NavDestination? = null,
    ): Modifier
}

/**
 * Extracts an unscaled `Dp` line height from an `sp` [TextUnit] without multiplying by
 * `LocalDensity.current.fontScale`, so rail budget and wrap-guard helpers can apply
 * `effectiveFontScale` exactly once.
 */
fun resolveUnscaledRailLabelLineHeightDp(
    lineHeight: TextUnit,
    fallback: Dp = SHELL_FIT_RAIL_SINGLE_LINE_TEXT_HEIGHT,
): Dp = if (lineHeight.isSp && lineHeight.value.isFinite() && lineHeight.value > 0f) {
    lineHeight.value.dp
} else {
    sanitizeShellRailBudgetDp(fallback)
}

/**
 * Preserve the normal overflow step, but finish at the actual edge when it would land
 * in the small range where the rail has already hidden its overflow control.
 */
fun resolveRailOverflowScrollDelta(
    value: Int,
    maxValue: Int,
    requestedDelta: Float,
    overflowThresholdPx: Int,
): Float {
    if (maxValue !in 1 until Int.MAX_VALUE || !requestedDelta.isFinite() || requestedDelta == 0f) return 0f
    val current = value.coerceIn(0, maxValue).toFloat()
    val max = maxValue.toFloat()
    val target = (current + requestedDelta).coerceIn(0f, max)
    val threshold = overflowThresholdPx.coerceAtLeast(0).toFloat()
    val destination = when {
        requestedDelta > 0f && max - target <= threshold -> max
        requestedDelta < 0f && target <= threshold -> 0f
        else -> target
    }
    return destination - current
}

@Composable
private fun Modifier.sharedRailItemModifier(
    selected: Boolean,
    minHeight: Dp,
    applyMinHeight: Boolean,
    destination: NavDestination?,
    clampCompressedHeight: Boolean,
    scrollState: ScrollState,
    scrollViewportCoordinates: LayoutCoordinates?,
    coroutineScope: CoroutineScope,
): Modifier {
    val bringIntoViewRequester = remember { BringIntoViewRequester() }
    val isScrollable = scrollState.maxValue in 1 until Int.MAX_VALUE
    // On initial composition, only scroll if the selected tab starts clipped or
    // outside the visible scroll viewport so visible top tabs leave merged rail
    // headers and wordmarks untouched. Always follow later selection changes.
    val previousSelected = remember { mutableStateOf<Boolean?>(null) }
    var itemBoundsInViewport by remember { mutableStateOf<Rect?>(null) }
    LaunchedEffect(selected, isScrollable, scrollState.viewportSize, itemBoundsInViewport) {
        val wasSelected = previousSelected.value
        if (!selected) {
            previousSelected.value = false
            return@LaunchedEffect
        }
        if (wasSelected == false) {
            previousSelected.value = true
            if (isScrollable) {
                bringIntoViewRequester.bringIntoView()
            }
            return@LaunchedEffect
        }
        if (wasSelected == null && isScrollable) {
            val viewportSize = scrollState.viewportSize
            val bounds = itemBoundsInViewport
            if (viewportSize > 0 && bounds != null && bounds.height > 0f) {
                previousSelected.value = true
                if (bounds.top < -1f || bounds.bottom > viewportSize.toFloat() + 1f) {
                    bringIntoViewRequester.bringIntoView()
                }
            }
        }
    }
    return this
        .then(
            if (!applyMinHeight) {
                Modifier
            } else if (clampCompressedHeight) {
                // Solver says the rail fits at minHeight: enforce it
                // exactly, or intrinsic tab content taller than the
                // allocation pushes the last destinations off-rail.
                Modifier.heightIn(min = minHeight, max = minHeight)
            } else {
                Modifier.defaultMinSize(minHeight = minHeight)
            },
        )
        .then(if (destination != null) Modifier.railTabFullLabelSemantics(destination = destination) else Modifier)
        .then(
            if (selected) {
                Modifier.onGloballyPositioned { coordinates ->
                    val viewport = scrollViewportCoordinates
                    if (viewport != null && viewport.isAttached && coordinates.isAttached && coordinates.size.height > 0) {
                        itemBoundsInViewport = viewport.localBoundingBoxOf(coordinates, clipBounds = false)
                    }
                }
            } else {
                Modifier
            },
        )
        .bringIntoViewRequester(bringIntoViewRequester)
        .onFocusChanged { focusState ->
            if (focusState.hasFocus) {
                val _ = coroutineScope.launch { bringIntoViewRequester.bringIntoView() }
            }
        }
}

private class AdaptiveShellRailScopeImpl(
    columnScope: ColumnScope,
    override val fitMetrics: FitRailMetrics,
    override val fontScale: Float,
    override val labelLineHeight: Dp,
    override val isOverflowing: Boolean,
    override val remainingHeight: Dp,
    private val scrollState: ScrollState,
    private val scrollViewportCoordinates: LayoutCoordinates?,
    private val coroutineScope: CoroutineScope,
) : AdaptiveShellRailScope,
    ColumnScope by columnScope {
    override val itemHeight: Dp = fitMetrics.itemHeight
    override val subItemHeight: Dp = fitMetrics.subItemHeight
    override val headerHeight: Dp = fitMetrics.headerHeight
    override val itemSpacing: Dp = fitMetrics.itemSpacing

    @Composable
    override fun Modifier.railItemModifier(
        selected: Boolean,
        minHeight: Dp,
        applyMinHeight: Boolean,
        destination: NavDestination?,
    ): Modifier = sharedRailItemModifier(
        selected = selected,
        minHeight = minHeight,
        applyMinHeight = applyMinHeight,
        destination = destination,
        clampCompressedHeight = fitMetrics.compressionPass > 0 && !fitMetrics.requiresScroll,
        scrollState = scrollState,
        scrollViewportCoordinates = scrollViewportCoordinates,
        coroutineScope = coroutineScope,
    )
}

@Composable
private fun AdaptiveRailOverflowButton(
    isTop: Boolean,
    onScrollBy: (Float) -> Unit,
    fadeColor: Color,
    modifier: Modifier = Modifier,
    surfaceTreatment: SurfaceTreatment = LocalLinkpointLook.current.surfaceTreatment,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val glassEnabled = LocalGlassEffectsEnabled.current
    val interactionSource = remember { MutableInteractionSource() }
    val stepPx = with(LocalDensity.current) { 144.dp.toPx() }
    val isFrosted = surfaceTreatment == SurfaceTreatment.FROSTED
    val resolvedFadeBase = if (isFrosted) cs.surfaceContainerHigh else fadeColor
    val chevronTint = resolveAdaptiveNavOverflowChevronTint(
        colorScheme = cs,
        look = look,
        surfaceTreatment = surfaceTreatment,
        fadeColor = resolvedFadeBase,
        glassEnabled = glassEnabled,
    )
    val useFlatWireframeChrome = look.usesFlatWireframeOverflowChrome()
    val label = stringResource(if (isTop) ViewerResourceBridge.stringResByName("shell_rail_scroll_up", "Scroll navigation rail up") else ViewerResourceBridge.stringResByName("shell_rail_scroll_down", "Scroll navigation rail down"))
    val alignment = if (isTop) Alignment.TopCenter else Alignment.BottomCenter
    val tag = if (isTop) "adaptive_rail_overflow_top" else "adaptive_rail_overflow_bottom"
    val scrollDelta = if (isTop) -stepPx else stepPx

    Box(
        modifier = modifier
            .fillMaxWidth()
            .minimumInteractiveComponentSize()
            .defaultMinSize(minHeight = 48.dp)
            .linkpointFocusRingIndicator(
                interactionSource = interactionSource,
                shape = look.navIndicatorShape,
            )
            .themedInteractiveState(
                interactionSource = interactionSource,
                shape = look.navIndicatorShape,
            )
            .audioClickable(
                interactionSource = interactionSource,
                indication = ripple(),
                role = Role.Button,
            ) {
                onScrollBy(scrollDelta)
            }
            .testTag(tag),
        contentAlignment = alignment,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = SHELL_RAIL_OVERFLOW_CONTROL_HEIGHT)
                .adaptiveRailOverflowButtonDecoration(
                    isTop = isTop,
                    resolvedFadeBase = resolvedFadeBase,
                    isFrosted = isFrosted,
                    glassEnabled = glassEnabled,
                    useFlatWireframeChrome = useFlatWireframeChrome,
                    dividerColor = resolveFlatWireframeOverflowDividerColor(
                        look = look,
                        colorScheme = cs,
                        containerColor = resolvedFadeBase,
                    ),
                    dividerWidth = look.controlBorderWidth,
                ),
            contentAlignment = alignment,
        ) {
            Icon(
                imageVector = if (isTop) LinkpointIcons.Nav.ChevronUp else LinkpointIcons.Nav.ChevronDown,
                contentDescription = label,
                tint = chevronTint,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

/**
 * Shared wide-screen navigation rail container that wraps [ScrollableShellRail] in a [Surface]
 * decorated via [themedChromeSurfaceDecoration] while keeping [safeStartRailPadding] inside the
 * scrollable rail content so the rail surface extends continuously behind system bars and cutouts.
 */
@Composable
fun DecoratedScrollableShellRail(
    color: Color,
    modifier: Modifier = Modifier,
    contentColor: Color = MaterialTheme.colorScheme.onSurface,
    railModifier: Modifier = Modifier,
    baseWidth: Dp? = null,
    packGeometry: LpPackGeometry? = null,
    shape: Shape = RectangleShape,
    cornerRadius: Dp? = null,
    border: BorderStroke? = null,
    tonalElevation: Dp = 0.dp,
    shadowElevation: Dp = 0.dp,
    applySystemBarPadding: Boolean = true,
    applySurfaceTreatment: Boolean = true,
    glassAlpha: Float = 0.82f,
    contentPadding: PaddingValues = PaddingValues(
        vertical = (LocalLinkpointLayout.current.spacingUnit * 0.5f).coerceIn(0.dp, 8.dp),
    ),
    baseGap: Dp = (LocalLinkpointLook.current.listSpacing * 0.5f).coerceIn(0.dp, 8.dp),
    verticalArrangement: Arrangement.Vertical? = null,
    horizontalAlignment: Alignment.Horizontal = Alignment.Start,
    itemCount: Int = NavDestination.PRIMARY_ITEMS.size,
    subItemCount: Int = 0,
    baseItemHeight: Dp = SHELL_FIT_RAIL_DEFAULT_ITEM_HEIGHT,
    baseSubItemHeight: Dp = SHELL_FIT_RAIL_DEFAULT_SUB_ITEM_HEIGHT,
    baseHeaderHeight: Dp = 0.dp,
    primaryItemMinHeight: Dp = SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT,
    primarySubItemMinHeight: Dp = 44.dp,
    minHeaderHeight: Dp = SHELL_FIT_RAIL_MIN_HEADER_HEIGHT,
    secondaryItemMinHeight: Dp = primaryItemMinHeight,
    secondarySubItemMinHeight: Dp = primarySubItemMinHeight,
    extraFixedHeight: Dp = 0.dp,
    pinnedPrimaryItemCount: Int = 0,
    labelLineHeight: Dp = currentRailLabelLineHeight(),
    overflowFadeColor: Color = color,
    fillMaxHeight: Boolean = true,
    content: @Composable AdaptiveShellRailScope.() -> Unit,
) {
    DecoratedChromeSurface(
        color = color,
        contentColor = contentColor,
        shape = shape,
        cornerRadius = cornerRadius,
        border = border,
        tonalElevation = tonalElevation,
        shadowElevation = shadowElevation,
        applySurfaceTreatment = applySurfaceTreatment,
        glassAlpha = glassAlpha,
        modifier = modifier.then(
            if (fillMaxHeight) {
                Modifier.fillMaxHeight()
            } else {
                Modifier.wrapContentHeight()
            },
        ),
    ) {
        ScrollableShellRail(
            modifier = railModifier.then(
                if (fillMaxHeight) {
                    Modifier.fillMaxHeight()
                } else {
                    Modifier
                },
            ),
            baseWidth = baseWidth,
            packGeometry = packGeometry,
            applySystemBarPadding = applySystemBarPadding,
            contentPadding = contentPadding,
            baseGap = baseGap,
            verticalArrangement = verticalArrangement,
            horizontalAlignment = horizontalAlignment,
            itemCount = itemCount,
            subItemCount = subItemCount,
            baseItemHeight = baseItemHeight,
            baseSubItemHeight = baseSubItemHeight,
            baseHeaderHeight = baseHeaderHeight,
            primaryItemMinHeight = primaryItemMinHeight,
            primarySubItemMinHeight = primarySubItemMinHeight,
            minHeaderHeight = minHeaderHeight,
            secondaryItemMinHeight = secondaryItemMinHeight,
            secondarySubItemMinHeight = secondarySubItemMinHeight,
            extraFixedHeight = extraFixedHeight,
            pinnedPrimaryItemCount = pinnedPrimaryItemCount,
            labelLineHeight = labelLineHeight,
            overflowFadeColor = overflowFadeColor,
            fillMaxHeight = fillMaxHeight,
            content = content,
        )
    }
}

/**
 * Reusable vertically adaptive wide-screen navigation rail container that measures available
 * vertical height via [BoxWithConstraints], solves item heights and gaps via
 * [computeFitRailMetrics], exposes [AdaptiveShellRailScope] with automatic
 * [BringIntoViewRequester] / focus scrolling, and displays top/bottom fade overlays with tappable
 * chevrons whenever content overflows vertically.
 */
@Composable
fun ScrollableShellRail(
    modifier: Modifier = Modifier,
    baseWidth: Dp? = null,
    maxWidth: Dp = SHELL_ADAPTIVE_RAIL_MAX_WIDTH,
    packGeometry: LpPackGeometry? = null,
    applySystemBarPadding: Boolean = true,
    contentPadding: PaddingValues = PaddingValues(
        vertical = (LocalLinkpointLayout.current.spacingUnit * 0.5f).coerceIn(0.dp, 8.dp),
    ),
    baseGap: Dp = (LocalLinkpointLook.current.listSpacing * 0.5f).coerceIn(0.dp, 8.dp),
    verticalArrangement: Arrangement.Vertical? = null,
    horizontalAlignment: Alignment.Horizontal = Alignment.Start,
    itemCount: Int = NavDestination.PRIMARY_ITEMS.size,
    subItemCount: Int = 0,
    baseItemHeight: Dp = SHELL_FIT_RAIL_DEFAULT_ITEM_HEIGHT,
    baseSubItemHeight: Dp = SHELL_FIT_RAIL_DEFAULT_SUB_ITEM_HEIGHT,
    baseHeaderHeight: Dp = 0.dp,
    primaryItemMinHeight: Dp = SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT,
    primarySubItemMinHeight: Dp = 44.dp,
    minHeaderHeight: Dp = SHELL_FIT_RAIL_MIN_HEADER_HEIGHT,
    secondaryItemMinHeight: Dp = primaryItemMinHeight,
    secondarySubItemMinHeight: Dp = primarySubItemMinHeight,
    extraFixedHeight: Dp = 0.dp,
    pinnedPrimaryItemCount: Int = 0,
    labelLineHeight: Dp = currentRailLabelLineHeight(),
    overflowFadeColor: Color = MaterialTheme.colorScheme.surfaceContainer,
    surfaceTreatment: SurfaceTreatment = LocalLinkpointLook.current.surfaceTreatment,
    fillMaxHeight: Boolean = true,
    content: @Composable AdaptiveShellRailScope.() -> Unit,
) {
    val resolvedBaseWidth = packGeometry?.let(::resolvePackRailBaseWidth) ?: baseWidth
    val adaptiveWidthModifier = if (resolvedBaseWidth != null) {
        Modifier.width(rememberAdaptiveRailWidth(resolvedBaseWidth, maxWidth = maxWidth))
    } else {
        Modifier
    }
    val scrollState = rememberScrollState()
    val coroutineScope = rememberCoroutineScope()
    val fontScale = currentEffectiveFontScale()
    val defaultOverflowThresholdPx = with(LocalDensity.current) { 12.dp.roundToPx() }
    val tightOverflowThresholdPx = with(LocalDensity.current) { 2.dp.roundToPx() }

    BoxWithConstraints(
        modifier = modifier
            .then(
                if (applySystemBarPadding) {
                    Modifier.safeStartRailPadding()
                } else {
                    Modifier
                },
            )
            .then(adaptiveWidthModifier),
    ) {
        val verticalPadding = contentPadding.calculateTopPadding() + contentPadding.calculateBottomPadding()
        val availableHeight = if (maxHeight.isFinite) {
            (maxHeight - verticalPadding).coerceAtLeast(0.dp)
        } else {
            Dp.Unspecified
        }
        val fitMetrics = computeFitRailMetrics(
            availableHeight = availableHeight,
            itemCount = itemCount,
            subItemCount = subItemCount,
            baseItemHeight = baseItemHeight,
            baseSubItemHeight = baseSubItemHeight,
            baseHeaderHeight = baseHeaderHeight,
            baseGap = baseGap,
            primaryItemMinHeight = primaryItemMinHeight,
            primarySubItemMinHeight = primarySubItemMinHeight,
            minHeaderHeight = minHeaderHeight,
            secondaryItemMinHeight = secondaryItemMinHeight,
            secondarySubItemMinHeight = secondarySubItemMinHeight,
            extraFixedHeight = extraFixedHeight,
            pinnedPrimaryItemCount = pinnedPrimaryItemCount,
            fontScale = fontScale,
            labelLineHeight = labelLineHeight,
        )
        val overflowThresholdPx = if (fitMetrics.requiresScroll) {
            tightOverflowThresholdPx
        } else {
            defaultOverflowThresholdPx
        }
        // The overflow control may leave composition before its animation reaches the edge.
        // Own the action in the parent rail so removing the control cannot cancel scrolling.
        val scrollByOverflow: (Float) -> Unit = { requestedDelta ->
            val _ = coroutineScope.launch {
                scrollState.animateScrollBy(
                    resolveRailOverflowScrollDelta(
                        value = scrollState.value,
                        maxValue = scrollState.maxValue,
                        requestedDelta = requestedDelta,
                        overflowThresholdPx = overflowThresholdPx,
                    ),
                )
            }
        }
        val showTopOverflow by remember(scrollState, overflowThresholdPx) {
            derivedStateOf {
                scrollState.maxValue < Int.MAX_VALUE &&
                    scrollState.canScrollBackward &&
                    scrollState.value > overflowThresholdPx
            }
        }
        val showBottomOverflow by remember(scrollState, overflowThresholdPx) {
            derivedStateOf {
                scrollState.maxValue < Int.MAX_VALUE &&
                    scrollState.canScrollForward &&
                    (scrollState.maxValue - scrollState.value) > overflowThresholdPx
            }
        }
        val resolvedArrangement = verticalArrangement ?: Arrangement.spacedBy(fitMetrics.itemSpacing)
        val isOverflowing = fitMetrics.requiresScroll || showTopOverflow || showBottomOverflow
        val maskOpaqueColor = overflowFadeColor.copy(alpha = 1f)
        val frostedFadeMaskModifier = if (
            surfaceTreatment == SurfaceTreatment.FROSTED &&
            (showTopOverflow || showBottomOverflow)
        ) {
            Modifier
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .drawWithContent {
                    drawContent()
                    val fadeHeightPx = 24.dp.toPx().coerceAtMost(size.height * 0.45f)
                    if (fadeHeightPx > 0f) {
                        if (showTopOverflow) {
                            drawRect(
                                brush = Brush.verticalGradient(
                                    colors = listOf(Color.Transparent, maskOpaqueColor),
                                    startY = 0f,
                                    endY = fadeHeightPx,
                                ),
                                topLeft = Offset.Zero,
                                size = Size(size.width, fadeHeightPx),
                                blendMode = BlendMode.DstIn,
                            )
                        }
                        if (showBottomOverflow) {
                            val bottomStartY = (size.height - fadeHeightPx).coerceAtLeast(0f)
                            drawRect(
                                brush = Brush.verticalGradient(
                                    colors = listOf(maskOpaqueColor, Color.Transparent),
                                    startY = bottomStartY,
                                    endY = size.height,
                                ),
                                topLeft = Offset(0f, bottomStartY),
                                size = Size(size.width, size.height - bottomStartY),
                                blendMode = BlendMode.DstIn,
                            )
                        }
                    }
                }
        } else {
            Modifier
        }
        val remainingHeight = if (availableHeight.isSpecified && availableHeight.isFinite) {
            (availableHeight - fitMetrics.totalHeight).coerceAtLeast(0.dp)
        } else {
            0.dp
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (fillMaxHeight) Modifier.fillMaxHeight() else Modifier)
                .semantics { shellRailFitMetrics = fitMetrics },
        ) {
            if (showTopOverflow) {
                AdaptiveRailOverflowButton(
                    isTop = true,
                    onScrollBy = scrollByOverflow,
                    fadeColor = overflowFadeColor,
                    surfaceTreatment = surfaceTreatment,
                )
            }
            var scrollViewportCoordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = fillMaxHeight)
                    .onGloballyPositioned { scrollViewportCoordinates = it },
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(if (fillMaxHeight) Modifier.fillMaxHeight() else Modifier)
                        .focusGroup()
                        .then(frostedFadeMaskModifier)
                        .verticalScroll(scrollState)
                        .padding(contentPadding)
                        .selectableGroup(),
                    verticalArrangement = resolvedArrangement,
                    horizontalAlignment = horizontalAlignment,
                ) {
                    val railScope = AdaptiveShellRailScopeImpl(
                        columnScope = this,
                        fitMetrics = fitMetrics,
                        fontScale = fontScale,
                        labelLineHeight = labelLineHeight,
                        isOverflowing = isOverflowing,
                        remainingHeight = remainingHeight,
                        scrollState = scrollState,
                        scrollViewportCoordinates = scrollViewportCoordinates,
                        coroutineScope = coroutineScope,
                    )
                    railScope.content()
                }
            }
            if (showBottomOverflow) {
                AdaptiveRailOverflowButton(
                    isTop = false,
                    onScrollBy = scrollByOverflow,
                    fadeColor = overflowFadeColor,
                    surfaceTreatment = surfaceTreatment,
                )
            }
        }
    }
}

/**
 * Shared Material 3 [NavigationRail] wrapper used by `PolishedGlassShell` and `M3ExpressiveShell`
 * that measures available vertical height inside [NavigationRail]'s [windowInsets] bounds via
 * [BoxWithConstraints], solves item spacing via [computeFitRailMetrics], exposes
 * [AdaptiveShellRailScope] with [BringIntoViewRequester] / focus-scroll wiring, and displays
 * top/bottom fade overlays with tappable scroll chevrons when items overflow vertically.
 */
@Composable
fun AdaptiveM3NavigationRail(
    containerColor: Color,
    contentColor: Color,
    windowInsets: WindowInsets,
    modifier: Modifier = Modifier,
    baseWidth: Dp? = null,
    maxWidth: Dp = SHELL_ADAPTIVE_RAIL_MAX_WIDTH,
    packGeometry: LpPackGeometry? = null,
    baseGap: Dp = 4.dp,
    topSpacerHeight: Dp = 8.dp,
    itemCount: Int = NavDestination.PRIMARY_ITEMS.size,
    baseItemHeight: Dp = 68.dp,
    primaryItemMinHeight: Dp = SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT,
    baseHeaderHeight: Dp = 0.dp,
    minHeaderHeight: Dp = SHELL_FIT_RAIL_MIN_HEADER_HEIGHT,
    extraFixedHeight: Dp = 4.dp,
    labelLineHeight: Dp = currentRailLabelLineHeight(),
    overflowFadeColor: Color = containerColor,
    content: @Composable AdaptiveShellRailScope.() -> Unit,
) {
    val resolvedBaseWidth = packGeometry?.let(::resolvePackRailBaseWidth) ?: baseWidth
    val adaptiveWidthModifier = if (resolvedBaseWidth != null) {
        Modifier.width(rememberAdaptiveRailWidth(resolvedBaseWidth, maxWidth = maxWidth))
    } else {
        val windowWidthDp = rememberWindowWidthDp()
        val viewportCap = if (windowWidthDp > 0.dp) {
            windowWidthDp * SHELL_ADAPTIVE_RAIL_MAX_VIEWPORT_FRACTION
        } else {
            maxWidth
        }
        val fallbackMaxWidth = minOf(maxWidth, viewportCap).coerceAtLeast(SHELL_PACK_RAIL_MIN_WIDTH)
        Modifier.widthIn(max = fallbackMaxWidth)
    }
    val scrollState = rememberScrollState()
    val coroutineScope = rememberCoroutineScope()
    val fontScale = currentEffectiveFontScale()
    val defaultOverflowThresholdPx = with(LocalDensity.current) { 12.dp.roundToPx() }
    val tightOverflowThresholdPx = with(LocalDensity.current) { 2.dp.roundToPx() }

    NavigationRail(
        containerColor = containerColor,
        contentColor = contentColor,
        windowInsets = WindowInsets(0, 0, 0, 0),
        modifier = modifier
            .fillMaxHeight(),
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .weight(1f)
                .windowInsetsPadding(windowInsets)
                .consumeWindowInsets(windowInsets)
                .then(adaptiveWidthModifier),
        ) {
            val fullAvailableHeight = if (maxHeight.isFinite) {
                maxHeight.coerceAtLeast(0.dp)
            } else {
                Dp.Unspecified
            }
            val solvedM3Rail = resolveAdaptiveM3RailMetrics(
                availableHeight = fullAvailableHeight,
                topSpacerHeight = topSpacerHeight,
                itemCount = itemCount,
                baseItemHeight = baseItemHeight,
                baseHeaderHeight = baseHeaderHeight,
                baseGap = baseGap,
                primaryItemMinHeight = primaryItemMinHeight,
                minHeaderHeight = minHeaderHeight,
                extraFixedHeight = extraFixedHeight,
                fontScale = fontScale,
                labelLineHeight = labelLineHeight,
            )
            val fitMetrics = solvedM3Rail.fitMetrics
            val appliedTopSpacerHeight = solvedM3Rail.appliedTopSpacerHeight
            val overflowThresholdPx = if (fitMetrics.requiresScroll) {
                tightOverflowThresholdPx
            } else {
                defaultOverflowThresholdPx
            }
            // The overflow control may leave composition before its animation reaches the edge.
            // Own the action in the parent rail so removing the control cannot cancel scrolling.
            val scrollByOverflow: (Float) -> Unit = { requestedDelta ->
                val _ = coroutineScope.launch {
                    scrollState.animateScrollBy(
                        resolveRailOverflowScrollDelta(
                            value = scrollState.value,
                            maxValue = scrollState.maxValue,
                            requestedDelta = requestedDelta,
                            overflowThresholdPx = overflowThresholdPx,
                        ),
                    )
                }
            }
            val showTopOverflow by remember(scrollState, overflowThresholdPx) {
                derivedStateOf {
                    scrollState.maxValue < Int.MAX_VALUE &&
                        scrollState.canScrollBackward &&
                        scrollState.value > overflowThresholdPx
                }
            }
            val showBottomOverflow by remember(scrollState, overflowThresholdPx) {
                derivedStateOf {
                    scrollState.maxValue < Int.MAX_VALUE &&
                        scrollState.canScrollForward &&
                        (scrollState.maxValue - scrollState.value) > overflowThresholdPx
                }
            }
            val isOverflowing = fitMetrics.requiresScroll || showTopOverflow || showBottomOverflow
            val effectiveAvailableHeight = if (fullAvailableHeight.isSpecified && fullAvailableHeight.isFinite) {
                (fullAvailableHeight - appliedTopSpacerHeight).coerceAtLeast(0.dp)
            } else {
                Dp.Unspecified
            }
            val remainingHeight = if (effectiveAvailableHeight.isSpecified && effectiveAvailableHeight.isFinite) {
                (effectiveAvailableHeight - fitMetrics.totalHeight).coerceAtLeast(0.dp)
            } else {
                0.dp
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight()
                    .semantics { shellRailFitMetrics = fitMetrics },
            ) {
                if (showTopOverflow) {
                    AdaptiveRailOverflowButton(
                        isTop = true,
                        onScrollBy = scrollByOverflow,
                        fadeColor = overflowFadeColor,
                    )
                }
                var scrollViewportCoordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .onGloballyPositioned { scrollViewportCoordinates = it },
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .fillMaxHeight()
                            .focusGroup()
                            .verticalScroll(scrollState)
                            .padding(top = appliedTopSpacerHeight)
                            .selectableGroup(),
                        verticalArrangement = Arrangement.spacedBy(fitMetrics.itemSpacing),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        val railScope = AdaptiveShellRailScopeImpl(
                            columnScope = this,
                            fitMetrics = fitMetrics,
                            fontScale = fontScale,
                            labelLineHeight = labelLineHeight,
                            isOverflowing = isOverflowing,
                            remainingHeight = remainingHeight,
                            scrollState = scrollState,
                            scrollViewportCoordinates = scrollViewportCoordinates,
                            coroutineScope = coroutineScope,
                        )
                        railScope.content()
                    }
                }
                if (showBottomOverflow) {
                    AdaptiveRailOverflowButton(
                        isTop = false,
                        onScrollBy = scrollByOverflow,
                        fadeColor = overflowFadeColor,
                    )
                }
            }
        }
    }
}

/**
 * Shared vertical rail item container stacking an optional [leadingChrome] slot, [icon], [label],
 * and optional [trailingChrome] slot in a centered [Column] for both normal and compressed rail
 * states so narrow-rail labels always retain the full inner rail width.
 */
@Composable
fun ShellVerticalRailItemColumn(
    isCompressed: Boolean,
    icon: @Composable () -> Unit,
    label: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    leadingChrome: (@Composable () -> Unit)? = null,
    trailingChrome: (@Composable () -> Unit)? = null,
    uncompressedVerticalSpacing: Dp = LocalLinkpointLook.current.densityTokens.microSpacing,
    compressedVerticalSpacing: Dp = 0.dp,
    verticalArrangement: Arrangement.Vertical = if (isCompressed) {
        if (compressedVerticalSpacing > 0.dp) {
            Arrangement.spacedBy(compressedVerticalSpacing, Alignment.CenterVertically)
        } else {
            Arrangement.Center
        }
    } else if (uncompressedVerticalSpacing > 0.dp) {
        Arrangement.spacedBy(uncompressedVerticalSpacing, Alignment.CenterVertically)
    } else {
        Arrangement.Center
    },
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = verticalArrangement,
    ) {
        leadingChrome?.invoke()
        icon()
        label()
        trailingChrome?.invoke()
    }
}

/**
 * Shared vertical rail item content stacking an optional [leadingChrome] slot, a badged
 * [ShellBadgedTabIcon], a centered `labelSmall` [Text] label, and an optional [trailingChrome]
 * slot in a vertical [Column] across both normal and compressed rail states.
 */
@Composable
fun ShellVerticalRailItemContent(
    destination: NavDestination,
    badgeCount: Int,
    active: Boolean,
    isCompressed: Boolean,
    iconTint: Color,
    labelText: String,
    modifier: Modifier = Modifier,
    iconModifier: Modifier = Modifier.testTag("nav_tab_icon_${destination.testTagKey}"),
    labelModifier: Modifier = Modifier.testTag("nav_tab_label_${destination.testTagKey}"),
    iconSize: Dp = if (isCompressed) 18.dp else 20.dp,
    activeTabContainerColor: Color = Color.Unspecified,
    labelColor: Color = Color.Unspecified,
    labelStyle: TextStyle = MaterialTheme.typography.labelSmall,
    labelFontWeight: FontWeight? = null,
    labelMaxLines: Int = 2,
    compressedLabelMaxLines: Int = 1,
    labelSoftWrap: Boolean = true,
    leadingChrome: (@Composable () -> Unit)? = null,
    trailingChrome: (@Composable () -> Unit)? = null,
    uncompressedVerticalSpacing: Dp = LocalLinkpointLook.current.densityTokens.microSpacing,
    compressedVerticalSpacing: Dp = 0.dp,
    verticalArrangement: Arrangement.Vertical = if (isCompressed) {
        if (compressedVerticalSpacing > 0.dp) {
            Arrangement.spacedBy(compressedVerticalSpacing, Alignment.CenterVertically)
        } else {
            Arrangement.Center
        }
    } else if (uncompressedVerticalSpacing > 0.dp) {
        Arrangement.spacedBy(uncompressedVerticalSpacing, Alignment.CenterVertically)
    } else {
        Arrangement.Center
    },
) {
    ShellVerticalRailItemColumn(
        isCompressed = isCompressed,
        modifier = modifier,
        leadingChrome = leadingChrome,
        trailingChrome = trailingChrome,
        uncompressedVerticalSpacing = uncompressedVerticalSpacing,
        compressedVerticalSpacing = compressedVerticalSpacing,
        verticalArrangement = verticalArrangement,
        icon = {
            ShellBadgedTabIcon(
                destination = destination,
                badgeCount = badgeCount,
                tint = iconTint,
                modifier = iconModifier,
                iconSize = iconSize,
                active = active,
                activeTabContainerColor = activeTabContainerColor,
            )
        },
        label = {
            Text(
                text = labelText,
                style = labelStyle,
                fontWeight = labelFontWeight,
                color = labelColor,
                textAlign = TextAlign.Center,
                softWrap = labelSoftWrap,
                maxLines = if (isCompressed) compressedLabelMaxLines else labelMaxLines,
                overflow = TextOverflow.Ellipsis,
                modifier = labelModifier,
            )
        },
    )
}

/**
 * Adaptive Material 3 rail item inside [AdaptiveM3NavigationRail].
 * Renders [ThemedNavigationRailItem] when the rail is unconstrained
 * (`compressionPass == 0`), and smoothly switches to a height-solved Material 3 pill item
 * bound to [AdaptiveShellRailScope.itemHeight] (`>= 48.dp`) when vertical compression is active
 * so all 12 destinations fit cleanly inside landscape tablet viewports without vertical clipping.
 */
@Composable
fun AdaptiveShellRailScope.AdaptiveM3NavigationRailItem(
    selected: Boolean,
    onClick: () -> Unit,
    icon: @Composable () -> Unit,
    label: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    destination: NavDestination? = null,
    colors: NavigationRailItemColors = NavigationRailItemDefaults.colors(),
    indicatorColor: Color = MaterialTheme.colorScheme.secondaryContainer,
    selectedIndicatorContentColor: Color = MaterialTheme.colorScheme.onSecondaryContainer,
    indicatorShape: Shape = LocalLinkpointLook.current.navIndicatorShape,
    selectedTextColor: Color = MaterialTheme.colorScheme.onSurface,
    unselectedTextColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    interactionSource: MutableInteractionSource = remember { MutableInteractionSource() },
) {
    if (fitMetrics.compressionPass == 0) {
        ThemedNavigationRailItem(
            selected = selected,
            onClick = onClick,
            icon = icon,
            label = label,
            colors = colors,
            interactionSource = interactionSource,
            // ui-audio-quiet: destination switch audio is dispatched centrally on route change
            playInteractionSound = false,
            modifier = modifier.railItemModifier(
                selected = selected,
                applyMinHeight = false,
                destination = destination,
            ),
        )
    } else {
        val motion = rememberEffectiveLinkpointMotion()
        val toggleColorSpec = remember(motion) { motion.toggleSlideSpec<Color>() }
        val targetContainerColor = if (selected) indicatorColor else Color.Transparent
        val animatedContainerColor by animateColorAsState(
            targetValue = targetContainerColor,
            animationSpec = toggleColorSpec,
            label = "adaptive_m3_compressed_rail_container",
        )
        val resolvedContainerColor = if (motion.isMotionCollapsed) {
            targetContainerColor
        } else {
            animatedContainerColor
        }
        val targetContentColor = if (selected) selectedIndicatorContentColor else unselectedTextColor
        val animatedContentColor by animateColorAsState(
            targetValue = targetContentColor,
            animationSpec = toggleColorSpec,
            label = "adaptive_m3_compressed_rail_content",
        )
        val resolvedContentColor = if (motion.isMotionCollapsed) {
            targetContentColor
        } else {
            animatedContentColor
        }
        ShellTabSurface(
            selected = selected,
            onClick = onClick,
            shape = indicatorShape,
            color = resolvedContainerColor,
            contentColor = resolvedContentColor,
            modifier = modifier
                .fillMaxWidth()
                .railItemModifier(
                    selected = selected,
                    minHeight = itemHeight,
                    destination = destination,
                )
                .heightIn(min = itemHeight)
                .widthIn(min = 56.dp)
                .padding(horizontal = LocalLinkpointDensity.current.microSpacing),
        ) {
            ShellVerticalRailItemColumn(
                isCompressed = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 2.dp, vertical = 2.dp),
                icon = icon,
                label = {
                    ProvideTextStyle(
                        MaterialTheme.typography.labelSmall.copy(
                            color = resolvedContentColor,
                        ),
                    ) {
                        label()
                    }
                },
            )
        }
    }
}
