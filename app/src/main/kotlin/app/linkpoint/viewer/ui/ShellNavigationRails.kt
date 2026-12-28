package app.linkpoint.viewer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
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
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isFinite
import androidx.compose.ui.unit.isSpecified
import app.linkpoint.viewer.R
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
import kotlinx.coroutines.launch

/**
 * Scope provided to callers of [ScrollableShellRail], [DecoratedScrollableShellRail], and
 * [AdaptiveM3NavigationRail] exposing solved `fitRail` dimensions and automatic
 * [BringIntoViewRequester] / focus-scroll wiring for each rail item.
 */
internal interface AdaptiveShellRailScope : ColumnScope {
    val fitMetrics: FitRailMetrics
    val itemHeight: Dp
    val subItemHeight: Dp
    val headerHeight: Dp
    val itemSpacing: Dp
    val isOverflowing: Boolean
    val remainingHeight: Dp

    @Composable
    fun Modifier.railItemModifier(
        selected: Boolean,
        minHeight: Dp = itemHeight,
        applyMinHeight: Boolean = true,
        destination: NavDestination? = null,
    ): Modifier
}

/**
 * Preserve the normal overflow step, but finish at the actual edge when it would land
 * in the small range where the rail has already hidden its overflow control.
 */
internal fun resolveRailOverflowScrollDelta(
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
    val label = stringResource(if (isTop) R.string.shell_rail_scroll_up else R.string.shell_rail_scroll_down)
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
                    dividerColor = cs.outline,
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
internal fun DecoratedScrollableShellRail(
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
    overflowFadeColor: Color = color,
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
        modifier = modifier.fillMaxHeight(),
    ) {
        ScrollableShellRail(
            modifier = railModifier.fillMaxHeight(),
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
            overflowFadeColor = overflowFadeColor,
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
internal fun ScrollableShellRail(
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
    overflowFadeColor: Color = MaterialTheme.colorScheme.surfaceContainer,
    surfaceTreatment: SurfaceTreatment = LocalLinkpointLook.current.surfaceTreatment,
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
                .fillMaxHeight()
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
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .fillMaxHeight()
                        .focusGroup()
                        .then(frostedFadeMaskModifier)
                        .verticalScroll(scrollState)
                        .padding(contentPadding)
                        .selectableGroup(),
                    verticalArrangement = resolvedArrangement,
                    horizontalAlignment = horizontalAlignment,
                ) {
                    val columnScope: ColumnScope = this
                    val railScope = object : AdaptiveShellRailScope, ColumnScope by columnScope {
                        override val fitMetrics: FitRailMetrics = fitMetrics
                        override val itemHeight: Dp = fitMetrics.itemHeight
                        override val subItemHeight: Dp = fitMetrics.subItemHeight
                        override val headerHeight: Dp = fitMetrics.headerHeight
                        override val itemSpacing: Dp = fitMetrics.itemSpacing
                        override val isOverflowing: Boolean = isOverflowing
                        override val remainingHeight: Dp = remainingHeight

                        @Composable
                        override fun Modifier.railItemModifier(
                            selected: Boolean,
                            minHeight: Dp,
                            applyMinHeight: Boolean,
                            destination: NavDestination?,
                        ): Modifier {
                            val bringIntoViewRequester = remember { BringIntoViewRequester() }
                            val isScrollable = scrollState.maxValue in 1 until Int.MAX_VALUE
                            // Do not scroll on initial composition: bringing the initially
                            // selected tab into view pushed merged rail headers/wordmarks
                            // above the viewport. Only follow later selection changes.
                            val previousSelected = remember { mutableStateOf<Boolean?>(null) }
                            LaunchedEffect(selected, isScrollable) {
                                val wasSelected = previousSelected.value
                                previousSelected.value = selected
                                if (wasSelected == false && selected && isScrollable) {
                                    bringIntoViewRequester.bringIntoView()
                                }
                            }
                            return this
                                .then(
                                    if (!applyMinHeight) {
                                        Modifier
                                    } else if (fitMetrics.compressionPass > 0 && !fitMetrics.requiresScroll) {
                                        // Solver says the rail fits at minHeight: enforce it
                                        // exactly, or intrinsic tab content taller than the
                                        // allocation pushes the last destinations off-rail.
                                        Modifier.heightIn(min = minHeight, max = minHeight)
                                    } else {
                                        Modifier.defaultMinSize(minHeight = minHeight)
                                    },
                                )
                                .then(if (destination != null) Modifier.railTabFullLabelSemantics(destination = destination) else Modifier)
                                .bringIntoViewRequester(bringIntoViewRequester)
                                .onFocusChanged { focusState ->
                                    if (focusState.hasFocus) {
                                        val _ = coroutineScope.launch { bringIntoViewRequester.bringIntoView() }
                                    }
                                }
                        }
                    }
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
internal fun AdaptiveM3NavigationRail(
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
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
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
                        val columnScope: ColumnScope = this
                        val railScope = object : AdaptiveShellRailScope, ColumnScope by columnScope {
                            override val fitMetrics: FitRailMetrics = fitMetrics
                            override val itemHeight: Dp = fitMetrics.itemHeight
                            override val subItemHeight: Dp = fitMetrics.subItemHeight
                            override val headerHeight: Dp = fitMetrics.headerHeight
                            override val itemSpacing: Dp = fitMetrics.itemSpacing
                            override val isOverflowing: Boolean = isOverflowing
                            override val remainingHeight: Dp = remainingHeight

                            @Composable
                            override fun Modifier.railItemModifier(
                                selected: Boolean,
                                minHeight: Dp,
                                applyMinHeight: Boolean,
                                destination: NavDestination?,
                            ): Modifier {
                                val bringIntoViewRequester = remember { BringIntoViewRequester() }
                                val isScrollable = scrollState.maxValue in 1 until Int.MAX_VALUE
                                LaunchedEffect(selected, isScrollable) {
                                    if (selected && isScrollable) {
                                        bringIntoViewRequester.bringIntoView()
                                    }
                                }
                                return this
                                    .then(
                                        if (!applyMinHeight) {
                                            Modifier
                                        } else if (fitMetrics.compressionPass > 0 && !fitMetrics.requiresScroll) {
                                            // Solver says the rail fits at minHeight: enforce it
                                            // exactly, or intrinsic tab content taller than the
                                            // allocation pushes the last destinations off-rail.
                                            Modifier.heightIn(min = minHeight, max = minHeight)
                                        } else {
                                            Modifier.defaultMinSize(minHeight = minHeight)
                                        },
                                    )
                                    .then(if (destination != null) Modifier.railTabFullLabelSemantics(destination = destination) else Modifier)
                                    .bringIntoViewRequester(bringIntoViewRequester)
                                    .onFocusChanged { focusState ->
                                        if (focusState.hasFocus) {
                                            val _ = coroutineScope.launch { bringIntoViewRequester.bringIntoView() }
                                        }
                                    }
                            }
                        }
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
internal fun ShellVerticalRailItemColumn(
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
internal fun ShellVerticalRailItemContent(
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
    useRowWhenCompressed: Boolean = false,
    badgedIconStartOffset: Dp = 17.dp,
) {
    if (isCompressed && useRowWhenCompressed) {
        Row(
            modifier = modifier,
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            leadingChrome?.invoke()
            ShellBadgedTabIcon(
                destination = destination,
                badgeCount = badgeCount,
                tint = iconTint,
                modifier = iconModifier,
                iconSize = iconSize,
                active = active,
                activeTabContainerColor = activeTabContainerColor,
            )
            Spacer(
                Modifier.width(
                    LocalLinkpointDensity.current.microSpacing,
                ),
            )
            Text(
                text = labelText,
                style = labelStyle,
                fontWeight = labelFontWeight,
                color = labelColor,
                textAlign = TextAlign.Start,
                softWrap = labelSoftWrap,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = labelModifier.weight(1f),
            )
            trailingChrome?.invoke()
        }
        return
    }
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
                // Badge sits at the icon's top-end; shift badged icons start-ward when configured
                // so the badge clears the centered label below at enlarged font scales.
                modifier = if (badgeCount > 0 && badgedIconStartOffset != 0.dp) {
                    iconModifier.offset(
                        x = if (LocalLayoutDirection.current == LayoutDirection.Rtl) {
                            badgedIconStartOffset
                        } else {
                            -badgedIconStartOffset
                        },
                    )
                } else {
                    iconModifier
                },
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
                maxLines = if (isCompressed) 1 else labelMaxLines,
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
internal fun AdaptiveShellRailScope.AdaptiveM3NavigationRailItem(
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
            playInteractionSound = false,
            modifier = modifier.railItemModifier(
                selected = selected,
                applyMinHeight = false,
                destination = destination,
            ),
        )
    } else {
        val resolvedContentColor = if (selected) selectedIndicatorContentColor else unselectedTextColor
        ShellTabSurface(
            selected = selected,
            onClick = onClick,
            shape = indicatorShape,
            color = if (selected) indicatorColor else Color.Transparent,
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
