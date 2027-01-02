package app.linkpoint.viewer.ui

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.DragAndDropTargetModifierNode
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.DelegatingNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ChatUnreadState
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.layout.LpPackGeometry
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.DEFAULT_FOCUS_HALO_WIDTH
import app.linkpoint.viewer.theme.DEFAULT_FOCUS_RING_WIDTH
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpointColorScheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LocalLinkpointShapes
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.linkpointFocusRingIndicator
import app.linkpoint.viewer.ui.components.themedAudioSelectable
import app.linkpoint.viewer.ui.components.usesRetroBevelChrome
import kotlinx.coroutines.launch

@Composable
fun AdaptiveCompactNavBar(
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(
        horizontal = (LocalLinkpointLayout.current.spacingUnit * 0.5f).coerceIn(4.dp, 8.dp),
        vertical = (LocalLinkpointLayout.current.spacingUnit * 0.35f).coerceIn(2.dp, 6.dp),
    ),
    horizontalArrangement: Arrangement.Horizontal = Arrangement.SpaceEvenly,
    scrollHorizontalArrangement: Arrangement.Horizontal = Arrangement.spacedBy(
        (LocalLinkpointLook.current.listSpacing * 0.5f).coerceIn(2.dp, 8.dp),
    ),
    verticalAlignment: Alignment.Vertical = Alignment.CenterVertically,
    forceScroll: Boolean = false,
    availableWidthDp: Dp? = null,
    overflowFadeColor: Color = MaterialTheme.colorScheme.surface,
    overflowChevronInset: Dp = 0.dp,
    surfaceTreatment: SurfaceTreatment = LocalLinkpointLook.current.surfaceTreatment,
    overflowChevronTint: Color = Color.Unspecified,
    content: @Composable AdaptiveCompactNavBarScope.() -> Unit,
) {
    val resolvedAvailableWidthDp = availableWidthDp ?: LocalCompactNavBarAvailableWidth.current
    val isScrollable = forceScroll || rememberShouldScrollCompactNavBar(availableWidthDp = resolvedAvailableWidthDp)
    val scrollState = rememberScrollState()
    val scope = rememberCoroutineScope()
    val layoutDirection = LocalLayoutDirection.current
    val resolvedChevronInset = overflowChevronInset.coerceAtLeast(0.dp)
    val gutterWidth = ADAPTIVE_NAV_OVERFLOW_FADE_WIDTH + resolvedChevronInset
    val hasMeasuredOverflow by remember(scrollState, isScrollable) {
        derivedStateOf {
            hasMeasuredAdaptiveNavBarOverflow(
                isScrollable = isScrollable,
                maxScrollValue = scrollState.maxValue,
            )
        }
    }
    val effectiveScrollContentPadding = resolveAdaptiveNavBarScrollContentPadding(
        contentPadding = contentPadding,
        layoutDirection = layoutDirection,
        hasMeasuredOverflow = hasMeasuredOverflow,
        overflowChevronInset = resolvedChevronInset,
    )
    val initialScrollSnap = rememberAdaptiveCompactNavBarInitialScrollSnap(
        isScrollable = isScrollable,
        contentPadding = effectiveScrollContentPadding,
        scrollState = scrollState,
    )
    val showStartOverflow by remember(scrollState, isScrollable) {
        derivedStateOf {
            hasMeasuredAdaptiveNavBarOverflow(
                isScrollable = isScrollable,
                maxScrollValue = scrollState.maxValue,
            ) && scrollState.canScrollBackward
        }
    }
    val showEndOverflow by remember(scrollState, isScrollable) {
        derivedStateOf {
            hasMeasuredAdaptiveNavBarOverflow(
                isScrollable = isScrollable,
                maxScrollValue = scrollState.maxValue,
            ) && scrollState.canScrollForward
        }
    }
    val look = LocalLinkpointLook.current
    val useFlatWireframeChrome = look.usesFlatWireframeOverflowChrome()
    val skipEdgeFadeMask = useFlatWireframeChrome || look.usesRetroBevelChrome()
    val useFrostedMask = surfaceTreatment == SurfaceTreatment.FROSTED && LocalGlassEffectsEnabled.current
    val edgeFadeMaskModifier = Modifier.adaptiveNavBarEdgeFadeMaskModifier(
        useEdgeFadeMask = !skipEdgeFadeMask,
        showStart = showStartOverflow,
        showEnd = showEndOverflow,
        maskColor = overflowFadeColor,
        fadeWidth = ADAPTIVE_NAV_OVERFLOW_EDGE_FADE_WIDTH,
    )

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (hasMeasuredOverflow) {
            if (showStartOverflow) {
                AdaptiveNavBarOverflowGutter(
                    isStart = true,
                    fadeColor = overflowFadeColor,
                    surfaceTreatment = surfaceTreatment,
                    useFrostedMask = useFrostedMask,
                    chevronInset = resolvedChevronInset,
                    chevronTint = overflowChevronTint,
                )
            } else {
                Spacer(modifier = Modifier.width(gutterWidth))
            }
        }
        Row(
            modifier = Modifier
                .weight(1f)
                .focusGroup()
                .then(edgeFadeMaskModifier)
                .then(if (isScrollable) Modifier.horizontalScroll(scrollState) else Modifier)
                .padding(effectiveScrollContentPadding)
                .selectableGroup(),
            horizontalArrangement = if (isScrollable) scrollHorizontalArrangement else horizontalArrangement,
            verticalAlignment = verticalAlignment,
        ) {
            val rowScope: RowScope = this
            val navScope = object : AdaptiveCompactNavBarScope, RowScope by rowScope {
                override val isScrollable: Boolean = isScrollable

                @Composable
                override fun Modifier.adaptiveItemModifier(
                    selected: Boolean,
                    minScrollItemWidth: Dp,
                ): Modifier {
                    val bringIntoViewRequester = remember { BringIntoViewRequester() }
                    LaunchedEffect(selected, isScrollable) {
                        if (isScrollable && selected && initialScrollSnap.hasCompletedInitialScrollSnap) {
                            bringIntoViewRequester.bringIntoView()
                        }
                    }
                    return if (isScrollable) {
                        defaultMinSize(minWidth = minScrollItemWidth, minHeight = 48.dp)
                            .then(with(initialScrollSnap) { Modifier.trackSelected(selected) })
                            .bringIntoViewRequester(bringIntoViewRequester)
                            .onFocusChanged { focusState ->
                                if (focusState.hasFocus) {
                                    val _ = scope.launch { bringIntoViewRequester.bringIntoView() }
                                }
                            }
                    } else {
                        with(rowScope) {
                            weight(1f).defaultMinSize(minHeight = 48.dp)
                        }
                    }
                }
            }
            CompositionLocalProvider(
                LocalCompactNavBarScrollable provides isScrollable,
                LocalCompactNavBarAvailableWidth provides resolvedAvailableWidthDp,
            ) {
                navScope.content()
            }
        }
        if (hasMeasuredOverflow) {
            if (showEndOverflow) {
                AdaptiveNavBarOverflowGutter(
                    isStart = false,
                    fadeColor = overflowFadeColor,
                    surfaceTreatment = surfaceTreatment,
                    useFrostedMask = useFrostedMask,
                    chevronInset = resolvedChevronInset,
                    chevronTint = overflowChevronTint,
                )
            } else {
                Spacer(modifier = Modifier.width(gutterWidth))
            }
        }
    }
}

/**
 * Shared compact navigation bar primitive across Linkpoint shells.
 *
 * At default font scale (`<= 1.3f`) on standard viewports (`>= 360.dp`), items occupy equal-width
 * `weight(1f)` slots preserving each shell's exact default layout. When [shouldScrollCompactNavBar]
 * triggers (or [forceScroll] is true), the bar switches to a horizontally scrollable [Row] where
 * tabs size to their intrinsic label width (minimum [minScrollItemWidth] x `48.dp`), automatically
 * bring the selected or keyboard/TalkBack-focused tab into view, and display directional edge fades
 * with subtle chevron cues whenever content overflows either side.
 */
@Composable
fun <T> AdaptiveCompactNavBar(
    items: List<T>,
    selectedItem: T?,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(
        horizontal = (LocalLinkpointLayout.current.spacingUnit * 0.5f).coerceIn(4.dp, 8.dp),
        vertical = (LocalLinkpointLayout.current.spacingUnit * 0.35f).coerceIn(2.dp, 6.dp),
    ),
    horizontalArrangement: Arrangement.Horizontal = Arrangement.SpaceEvenly,
    scrollHorizontalArrangement: Arrangement.Horizontal = Arrangement.spacedBy(
        (LocalLinkpointLook.current.listSpacing * 0.5f).coerceIn(2.dp, 8.dp),
    ),
    verticalAlignment: Alignment.Vertical = Alignment.CenterVertically,
    minScrollItemWidth: Dp = 48.dp,
    forceScroll: Boolean = false,
    forceNonScroll: Boolean = false,
    availableWidthDp: Dp? = null,
    overflowFadeColor: Color = MaterialTheme.colorScheme.surface,
    overflowChevronInset: Dp = 0.dp,
    surfaceTreatment: SurfaceTreatment = LocalLinkpointLook.current.surfaceTreatment,
    overflowChevronTint: Color = Color.Unspecified,
    overflowLabelStyle: TextStyle = MaterialTheme.typography.labelSmall,
    overflowLabelCasing: ShellTabLabelCasing = ShellTabLabelCasing.DEFAULT,
    overflowTabHorizontalPadding: Dp = 2.dp,
    overflowActivePrefix: String = "",
    leadingReservedWidthDp: Dp = 0.dp,
    trailingReservedWidthDp: Dp = 0.dp,
    overflowInlineIconReservedWidthDp: Dp = 0.dp,
    overflowInlineBadgeReservedWidthDp: Dp = 0.dp,
    overflowPerTabInlineReservedWidthDp: ((NavDestination) -> Dp)? = null,
    preferNonScrollWhenLabelsFit: Boolean = false,
    pinLeadingContent: Boolean = false,
    leadingContent: (@Composable RowScope.() -> Unit)? = null,
    trailingContent: (@Composable RowScope.() -> Unit)? = null,
    itemContent: @Composable RowScope.(item: T, itemModifier: Modifier, isScrollable: Boolean) -> Unit,
) {
    val resolvedAvailableWidthDp = availableWidthDp ?: LocalCompactNavBarAvailableWidth.current
    val thresholdScroll = rememberShouldScrollCompactNavBar(availableWidthDp = resolvedAvailableWidthDp)
    val navDestinationItems = remember(items) { extractCompactNavDestinations(items) }
    val needsOverflowScroll = if (!forceScroll && !forceNonScroll && navDestinationItems.isNotEmpty() && (preferNonScrollWhenLabelsFit || !thresholdScroll)) {
        rememberCompactNavBarNeedsOverflowScroll(
            items = navDestinationItems,
            labelStyle = overflowLabelStyle,
            casing = overflowLabelCasing,
            barHorizontalPadding = contentPadding.averageHorizontalPadding(LocalLayoutDirection.current),
            interTabSpacing = horizontalArrangement.spacing,
            tabHorizontalPadding = overflowTabHorizontalPadding,
            activePrefix = overflowActivePrefix,
            availableWidthDp = resolvedAvailableWidthDp ?: rememberCompactNavBarAvailableWidthDp(),
            leadingReservedWidthDp = leadingReservedWidthDp,
            inlineIconReservedWidthDp = overflowInlineIconReservedWidthDp,
            inlineBadgeReservedWidthDp = overflowInlineBadgeReservedWidthDp,
            perTabInlineReservedWidthDp = overflowPerTabInlineReservedWidthDp,
            trailingReservedWidthDp = trailingReservedWidthDp,
        )
    } else {
        false
    }
    val isScrollable = resolveAdaptiveCompactNavBarScrollable(
        forceScroll = forceScroll,
        forceNonScroll = forceNonScroll,
        preferNonScrollWhenLabelsFit = preferNonScrollWhenLabelsFit,
        thresholdScroll = thresholdScroll,
        needsOverflowScroll = needsOverflowScroll,
    )
    val scrollState = rememberScrollState()
    val scope = rememberCoroutineScope()
    val layoutDirection = LocalLayoutDirection.current
    val resolvedChevronInset = overflowChevronInset.coerceAtLeast(0.dp)
    val gutterWidth = ADAPTIVE_NAV_OVERFLOW_FADE_WIDTH + resolvedChevronInset
    val hasMeasuredOverflow by remember(scrollState, isScrollable) {
        derivedStateOf {
            hasMeasuredAdaptiveNavBarOverflow(
                isScrollable = isScrollable,
                maxScrollValue = scrollState.maxValue,
            )
        }
    }
    val effectiveScrollContentPadding = resolveAdaptiveNavBarScrollContentPadding(
        contentPadding = contentPadding,
        layoutDirection = layoutDirection,
        hasMeasuredOverflow = hasMeasuredOverflow,
        overflowChevronInset = resolvedChevronInset,
    )
    val initialScrollSnap = rememberAdaptiveCompactNavBarInitialScrollSnap(
        isScrollable = isScrollable,
        contentPadding = effectiveScrollContentPadding,
        scrollState = scrollState,
    )
    val showStartOverflow by remember(scrollState, isScrollable) {
        derivedStateOf {
            hasMeasuredAdaptiveNavBarOverflow(
                isScrollable = isScrollable,
                maxScrollValue = scrollState.maxValue,
            ) && scrollState.canScrollBackward
        }
    }
    val showEndOverflow by remember(scrollState, isScrollable) {
        derivedStateOf {
            hasMeasuredAdaptiveNavBarOverflow(
                isScrollable = isScrollable,
                maxScrollValue = scrollState.maxValue,
            ) && scrollState.canScrollForward
        }
    }
    val look = LocalLinkpointLook.current
    val useFlatWireframeChrome = look.usesFlatWireframeOverflowChrome()
    val skipEdgeFadeMask = useFlatWireframeChrome || look.usesRetroBevelChrome()
    val useFrostedMask = surfaceTreatment == SurfaceTreatment.FROSTED && LocalGlassEffectsEnabled.current
    val edgeFadeMaskModifier = Modifier.adaptiveNavBarEdgeFadeMaskModifier(
        useEdgeFadeMask = !skipEdgeFadeMask,
        showStart = showStartOverflow,
        showEnd = showEndOverflow,
        maskColor = overflowFadeColor,
        fadeWidth = ADAPTIVE_NAV_OVERFLOW_EDGE_FADE_WIDTH,
    )

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leadingContent != null && pinLeadingContent) {
            val leadingGap = if (isScrollable) scrollHorizontalArrangement.spacing else horizontalArrangement.spacing
            Row(
                modifier = Modifier.padding(
                    start = contentPadding.calculateStartPadding(layoutDirection),
                    end = if (hasMeasuredOverflow) 0.dp else leadingGap.coerceAtLeast(0.dp),
                    top = contentPadding.calculateTopPadding(),
                    bottom = contentPadding.calculateBottomPadding(),
                ),
                verticalAlignment = verticalAlignment,
                content = leadingContent,
            )
        }
        if (hasMeasuredOverflow) {
            if (showStartOverflow) {
                AdaptiveNavBarOverflowGutter(
                    isStart = true,
                    fadeColor = overflowFadeColor,
                    surfaceTreatment = surfaceTreatment,
                    useFrostedMask = useFrostedMask,
                    chevronInset = resolvedChevronInset,
                    chevronTint = overflowChevronTint,
                )
            } else {
                Spacer(modifier = Modifier.width(gutterWidth))
            }
        }
        val effectiveInnerRowPadding = PaddingValues(
            start = if (leadingContent != null && pinLeadingContent && !hasMeasuredOverflow) {
                0.dp
            } else {
                effectiveScrollContentPadding.calculateStartPadding(layoutDirection)
            },
            top = effectiveScrollContentPadding.calculateTopPadding(),
            end = if (trailingContent != null && !hasMeasuredOverflow) {
                0.dp
            } else {
                effectiveScrollContentPadding.calculateEndPadding(layoutDirection)
            },
            bottom = effectiveScrollContentPadding.calculateBottomPadding(),
        )
        Row(
            modifier = Modifier
                .weight(1f)
                .focusGroup()
                .then(edgeFadeMaskModifier)
                .then(if (isScrollable) Modifier.horizontalScroll(scrollState) else Modifier)
                .padding(effectiveInnerRowPadding)
                .selectableGroup(),
            horizontalArrangement = if (isScrollable) scrollHorizontalArrangement else horizontalArrangement,
            verticalAlignment = verticalAlignment,
        ) {
            CompositionLocalProvider(
                LocalCompactNavBarScrollable provides isScrollable,
                LocalCompactNavBarAvailableWidth provides resolvedAvailableWidthDp,
            ) {
                if (!pinLeadingContent) {
                    leadingContent?.invoke(this)
                }
                items.forEach { item ->
                    val isSelected = item == selectedItem
                    val bringIntoViewRequester = remember { BringIntoViewRequester() }
                    LaunchedEffect(isSelected, isScrollable) {
                        if (isScrollable && isSelected && initialScrollSnap.hasCompletedInitialScrollSnap) {
                            bringIntoViewRequester.bringIntoView()
                        }
                    }
                    val baseSlotModifier = if (isScrollable) {
                        Modifier
                            .defaultMinSize(minWidth = minScrollItemWidth, minHeight = 48.dp)
                            .then(with(initialScrollSnap) { Modifier.trackSelected(isSelected) })
                            .bringIntoViewRequester(bringIntoViewRequester)
                            .onFocusChanged { focusState ->
                                if (focusState.hasFocus) {
                                    val _ = scope.launch { bringIntoViewRequester.bringIntoView() }
                                }
                            }
                    } else {
                        Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                    }
                    val slotModifier = if (item is NavDestination) {
                        baseSlotModifier.compactTabFullLabelSemantics(
                            destination = item,
                            isScrollable = isScrollable,
                        )
                    } else {
                        baseSlotModifier
                    }
                    itemContent(item, slotModifier, isScrollable)
                }
            }
        }
        if (hasMeasuredOverflow) {
            if (showEndOverflow) {
                AdaptiveNavBarOverflowGutter(
                    isStart = false,
                    fadeColor = overflowFadeColor,
                    surfaceTreatment = surfaceTreatment,
                    useFrostedMask = useFrostedMask,
                    chevronInset = resolvedChevronInset,
                    chevronTint = overflowChevronTint,
                )
            } else {
                Spacer(modifier = Modifier.width(gutterWidth))
            }
        }
        if (trailingContent != null) {
            val trailingGap = if (isScrollable) scrollHorizontalArrangement.spacing else horizontalArrangement.spacing
            Row(
                modifier = Modifier.padding(
                    start = if (hasMeasuredOverflow) 0.dp else trailingGap.coerceAtLeast(0.dp),
                    end = contentPadding.calculateEndPadding(layoutDirection),
                    top = contentPadding.calculateTopPadding(),
                    bottom = contentPadding.calculateBottomPadding(),
                ),
                verticalAlignment = verticalAlignment,
                content = trailingContent,
            )
        }
    }
}

private val ADAPTIVE_NAV_OVERFLOW_FADE_WIDTH: Dp = 22.dp

/**
 * Resolves a WCAG 2.2 AA non-text contrast (`>= 3.0:1`, or `>= 4.5:1` in High Contrast via
 * [ResolvedLook.chromeFloor]) tint for [AdaptiveCompactNavBar] overflow chevron indicators across
 * frosted glass envelopes and opaque navigation bar surfaces.
 */
fun resolveAdaptiveNavOverflowChevronTint(
    colorScheme: ColorScheme,
    look: ResolvedLook,
    surfaceTreatment: SurfaceTreatment,
    fadeColor: Color,
    glassEnabled: Boolean = true,
    explicitTint: Color = Color.Unspecified,
): Color {
    if (explicitTint.isSpecified) return explicitTint
    if (surfaceTreatment == SurfaceTreatment.FROSTED && glassEnabled) {
        return look.liquidGlassForeground
    }
    return ColorContrast.ensureMinContrast(
        fg = colorScheme.primary,
        bg = fadeColor.copy(alpha = 1f),
        minRatio = look.chromeFloor,
    )
}

@Composable
private fun AdaptiveNavBarOverflowGutter(
    isStart: Boolean,
    fadeColor: Color,
    surfaceTreatment: SurfaceTreatment = LocalLinkpointLook.current.surfaceTreatment,
    useFrostedMask: Boolean = false,
    chevronInset: Dp = 0.dp,
    chevronTint: Color = Color.Unspecified,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val glassEnabled = LocalGlassEffectsEnabled.current
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val resolvedChevronInset = chevronInset.coerceAtLeast(0.dp)
    val gutterWidth = ADAPTIVE_NAV_OVERFLOW_FADE_WIDTH + resolvedChevronInset
    val resolvedChevronTint = resolveAdaptiveNavOverflowChevronTint(
        colorScheme = cs,
        look = look,
        surfaceTreatment = surfaceTreatment,
        fadeColor = fadeColor,
        glassEnabled = glassEnabled,
        explicitTint = chevronTint,
    )
    val useFlatWireframeChrome = look.usesFlatWireframeOverflowChrome()

    Box(
        modifier = Modifier
            .fillMaxHeight()
            .width(gutterWidth)
            .adaptiveNavBarOverflowGutterDecoration(
                isStart = isStart,
                fadeColor = fadeColor,
                useFrostedMask = useFrostedMask,
                useFlatWireframeChrome = useFlatWireframeChrome,
                isRtl = isRtl,
                dividerColor = resolveFlatWireframeOverflowDividerColor(
                    look = look,
                    colorScheme = cs,
                    containerColor = fadeColor,
                ),
                dividerWidth = look.controlBorderWidth,
            )
            .testTag(if (isStart) "adaptive_nav_overflow_start" else "adaptive_nav_overflow_end"),
        contentAlignment = if (isStart) Alignment.CenterStart else Alignment.CenterEnd,
    ) {
        Icon(
            imageVector = if (isStart) LinkpointIcons.Nav.ChevronLeft else LinkpointIcons.Nav.ChevronRight,
            contentDescription = null,
            tint = resolvedChevronTint,
            modifier = Modifier
                .then(
                    if (isStart) {
                        Modifier.padding(start = resolvedChevronInset)
                    } else {
                        Modifier.padding(end = resolvedChevronInset)
                    },
                )
                .testTag(if (isStart) "adaptive_nav_overflow_start_chevron" else "adaptive_nav_overflow_end_chevron")
                .size(16.dp),
        )
    }
}

/**
 * Attaches a contrast-verified shape-matched inset focus ring ([DEFAULT_FOCUS_RING_WIDTH]
 * primary stroke + [DEFAULT_FOCUS_HALO_WIDTH] separation halo) to a primary navigation tab
 * that manages its own [interactionSource] (for example Material 3 `NavigationRailItem` and
 * `NavigationBarItem` or clickable Start controls).
 */
fun Modifier.shellTabFocusRing(
    interactionSource: InteractionSource,
    shape: Shape,
): Modifier = linkpointFocusRingIndicator(
    interactionSource = interactionSource,
    shape = shape,
    ringWidth = DEFAULT_FOCUS_RING_WIDTH,
    haloWidth = DEFAULT_FOCUS_HALO_WIDTH,
)

/**
 * Attaches a Compose `dragAndDropTarget` to the persistent wide-rail [NavDestination.CHAT]
 * selector (which maps to `SplitCockpitPane.CHAT` in split-cockpit mode) so dragging an
 * inventory landmark or transferable item onto the Chat tab highlights it, switches the docked
 * pane to Chat, and hands off the dropped payload to `ChatScreen`.
 */
fun Modifier.shellChatDropTarget(
    state: ShellChromeState,
    destination: NavDestination,
    shape: Shape? = null,
): Modifier {
    if (!state.isWide || destination != NavDestination.CHAT) return this
    return this then ShellChatDropTargetElement(
        state = state,
        shape = shape,
    )
}

private data class ShellChatDropTargetElement(
    val state: ShellChromeState,
    val shape: Shape?,
) : ModifierNodeElement<ShellChatDropTargetNode>() {

    override fun create(): ShellChatDropTargetNode = ShellChatDropTargetNode(
        state = state,
        shape = shape,
    )

    override fun update(node: ShellChatDropTargetNode) {
        node.update(
            state = state,
            shape = shape,
        )
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "shellChatDropTarget"
        properties["state"] = state
        properties["shape"] = shape
    }
}

private class ShellChatDropTargetNode(
    private var state: ShellChromeState,
    private var shape: Shape?,
) : DelegatingNode(),
    DrawModifierNode,
    CompositionLocalConsumerModifierNode {

    private var isHovering: Boolean = false

    init {
        val _ = delegate(
            DragAndDropTargetModifierNode(
                shouldStartDragAndDrop = InventoryDragPayload::hasInventoryMimeType,
                target = object : DragAndDropTarget {
                    override fun onEntered(event: DragAndDropEvent) {
                        setHovering(true)
                        state.onSelectDestination(NavDestination.CHAT)
                    }

                    override fun onExited(event: DragAndDropEvent) {
                        setHovering(false)
                    }

                    override fun onEnded(event: DragAndDropEvent) {
                        setHovering(false)
                    }

                    override fun onDrop(event: DragAndDropEvent): Boolean {
                        setHovering(false)
                        val payload = InventoryDragPayload.fromDragEvent(event) ?: return false
                        state.onSelectDestination(NavDestination.CHAT)
                        state.host.pendingChatDropPayload.value = payload
                        return true
                    }
                },
            ),
        )
    }

    fun update(
        state: ShellChromeState,
        shape: Shape?,
    ) {
        val shapeChanged = this.shape != shape
        this.state = state
        this.shape = shape
        if (shapeChanged && isHovering && isAttached) {
            invalidateDraw()
        }
    }

    override fun onDetach() {
        isHovering = false
    }

    private fun setHovering(hovering: Boolean) {
        if (isHovering != hovering) {
            isHovering = hovering
            if (isAttached) {
                invalidateDraw()
            }
        }
    }

    override fun ContentDrawScope.draw() {
        drawContent()
        if (!isHovering) return
        val strokeWidthPx = 2.dp.toPx()
        if (size.width <= strokeWidthPx || size.height <= strokeWidthPx) return
        val primaryColor = currentValueOf(LocalLinkpointColorScheme).primary
        val resolvedShape = shape ?: currentValueOf(LocalLinkpointShapes).medium
        val halfStroke = strokeWidthPx / 2f
        inset(halfStroke) {
            val outline = resolvedShape.createOutline(size, layoutDirection, this)
            drawOutline(
                outline = outline,
                color = primaryColor,
                style = Stroke(width = strokeWidthPx),
            )
        }
    }
}

/**
 * Shared selectable primary-tab modifier for all Linkpoint layout shells.
 *
 * Wires [Role.Tab] selection semantics, touch [ripple] feedback, and a shape-matched inset
 * focus ring via [shellTabFocusRing] so custom-shaped tabs draw a single crisp focus ring
 * matching [shape] instead of the generic `LocalIndication` fallback.
 */
@Composable
fun Modifier.shellTabSelectable(
    selected: Boolean,
    shape: Shape,
    onClick: () -> Unit,
    role: Role = Role.Tab,
    interactionSource: MutableInteractionSource? = null,
): Modifier {
    val resolvedInteractionSource = interactionSource ?: remember { MutableInteractionSource() }
    return this
        .shellTabFocusRing(
            interactionSource = resolvedInteractionSource,
            shape = shape,
        )
        .themedAudioSelectable(
            shape = shape,
            selected = selected,
            interactionSource = resolvedInteractionSource,
            indication = ripple(),
            role = role,
            // ui-audio-quiet: destination switch audio is dispatched centrally on route change
            sound = null,
            onClick = onClick,
        )
}

/**
 * Resolves the shared compact-height chrome policy for a shell viewport:
 * - Portrait phones (`isWide = false, isCompactHeight = false`) keep bottom bars and full headers.
 * - Narrow landscape phones (`isCompactHeight = true, windowWidthDp >= 560.dp, isWide = false`)
 *   switch primary navigation to a scrollable start rail, suppress the bottom bar, and collapse
 *   the top header into a single-line `40-48.dp` strip.
 * - Wide landscape phones (`isWide = true, isCompactHeight = true`) keep the start rail, fold
 *   header actions into the rail, and omit the top bar.
 * - Tablets (`isWide = true, isCompactHeight = false`) keep their standard wide rail and top bar.
 * - Keypad / flip-phone mode (`keypadActive = true`) always retains bottom-tab navigation and
 *   suppresses rail switching while still collapsing the top header in compact height.
 * - Separating tabletop foldables (`posture.isTabletop = true`) always suppress start rails and
 *   header-into-rail merging so vertical chrome never crosses the horizontal hinge, keeping bottom
 *   navigation visible while still collapsing the top header in compact height.
 * - Separating narrow book foldables (`posture.isBook = true && windowWidthDp < 840.dp`) suppress
 *   start rails and header-into-rail merging (matching [shouldUseWideNavChrome]) so the leading
 *   split pane keeps the full left half beside the physical vertical hinge, keeping bottom
 *   navigation visible while still collapsing the top header in compact height.
 */
fun resolveShellCompactHeightPolicy(
    isWide: Boolean,
    isCompactHeight: Boolean,
    windowWidthDp: Dp,
    keypadActive: Boolean = false,
    posture: WindowPostureState = WindowPostureState.FLAT,
): ShellCompactHeightPolicy {
    val suppressStartRail = keypadActive ||
        posture.isTabletop ||
        (posture.isBook && windowWidthDp < BOOK_WIDE_NAV_CHROME_MIN_WIDTH_DP.dp)
    val compactLandscapeRail = !suppressStartRail && isCompactHeight && windowWidthDp >= SHELL_COMPACT_HEIGHT_RAIL_MIN_WIDTH
    val useStartRail = !suppressStartRail && (isWide || compactLandscapeRail)
    val mergeHeaderIntoRail = !suppressStartRail && isWide && isCompactHeight
    return ShellCompactHeightPolicy(
        isCompactHeight = isCompactHeight,
        useStartRail = useStartRail,
        hideBottomBar = useStartRail,
        collapseHeaderToSingleLine = isCompactHeight && !mergeHeaderIntoRail,
        mergeHeaderIntoRail = mergeHeaderIntoRail,
    )
}

/**
 * Resolves whether floating-chrome shells (`LiquidGlassShell` and `OrbitalHudShell`) should
 * promote compact-height narrow book foldables to their floating start rail instead of a
 * leading-pane bottom dock.
 *
 * Shared between `RootMainShellHost` (when resolving [LocalRenderedNavChromeMode]),
 * `LiquidGlassShell`, and `OrbitalHudShell` so `MoreScreen` recovery tiles and
 * `SettingsNavigationLayoutPanel` previews match the rendered floating start rail without
 * altering [resolveShellCompactHeightPolicy] for other layout shells.
 */
fun shouldUseFloatingBookCompactRail(
    effectiveNavChrome: NavChrome,
    keypadActive: Boolean,
    hasBookLeadingPane: Boolean,
    isCompactHeight: Boolean,
    compactPolicy: ShellCompactHeightPolicy,
): Boolean = (effectiveNavChrome == NavChrome.LIQUID_GLASS || effectiveNavChrome == NavChrome.ORBITAL_HUD) &&
    !keypadActive &&
    hasBookLeadingPane &&
    isCompactHeight &&
    !compactPolicy.useStartRail

/**
 * Resolves the effective [ShellCompactHeightPolicy] published through
 * [LocalShellCompactHeightPolicy] for the active navigation chrome.
 *
 * Preserves [resolveShellCompactHeightPolicy] unchanged for standard shells while promoting
 * [ShellCompactHeightPolicy.useStartRail] and [ShellCompactHeightPolicy.hideBottomBar] to `true`
 * when [shouldUseFloatingBookCompactRail] activates a floating start rail on compact-height narrow
 * book foldables (`LiquidGlassShell` and `OrbitalHudShell`), keeping
 * [LocalShellCompactHeightPolicy] synchronized with [LocalRenderedNavChromeMode].
 */
fun resolveEffectiveShellCompactHeightPolicy(
    effectiveNavChrome: NavChrome,
    keypadActive: Boolean,
    hasBookLeadingPane: Boolean,
    isCompactHeight: Boolean,
    compactPolicy: ShellCompactHeightPolicy,
): ShellCompactHeightPolicy = if (
    shouldUseFloatingBookCompactRail(
        effectiveNavChrome = effectiveNavChrome,
        keypadActive = keypadActive,
        hasBookLeadingPane = hasBookLeadingPane,
        isCompactHeight = isCompactHeight,
        compactPolicy = compactPolicy,
    )
) {
    compactPolicy.copy(
        useStartRail = true,
        hideBottomBar = true,
    )
} else {
    compactPolicy
}

/**
 * Resolves whether the active shell should lift [MoreScreen] and nested subscreen
 * navigation into its top app bar instead of letting subscreens render stacked inline headers.
 *
 * When [ShellCompactHeightPolicy.mergeHeaderIntoRail] is true (wide compact-height viewports
 * such as landscape phones), the shell omits its top bar in favor of compact rail actions, so
 * shell hosting must be disabled to keep inline back controls visible.
 */
fun shouldHostMoreHeaderInShell(
    @Suppress("UNUSED_PARAMETER") effectiveNavChrome: NavChrome,
    isDesktopShellActive: Boolean,
    zenMode: Boolean,
    compactPolicy: ShellCompactHeightPolicy,
): Boolean = !isDesktopShellActive &&
    !zenMode &&
    !compactPolicy.mergeHeaderIntoRail

@Composable
fun rememberShellCompactHeightPolicy(state: ShellChromeState): ShellCompactHeightPolicy {
    val resolvedWidth = state.viewportWidthDp ?: rememberWindowWidthDp()
    val keypadActive = LocalKeypadMode.current.isKeypadActive
    val posture = LocalWindowPosture.current
    return resolveShellCompactHeightPolicy(
        isWide = state.isWide,
        isCompactHeight = state.isCompactHeight,
        windowWidthDp = resolvedWidth,
        keypadActive = keypadActive,
        posture = posture,
    )
}

/**
 * Resolves whether a shell header should collapse to a single line to preserve viewport height.
 *
 * Collapses when [compactPolicy] requests compact-height single-line collapse, when [fontScale]
 * reaches or exceeds [COMPACT_FONT_SCALE_BREAKPOINT] (`1.5f`), or when [isUltraCompactWidth] is
 * `true`.
 */
fun shouldCollapseShellHeader(
    compactPolicy: ShellCompactHeightPolicy,
    fontScale: Float,
    isUltraCompactWidth: Boolean,
): Boolean = compactPolicy.collapseHeaderToSingleLine ||
    fontScale >= COMPACT_FONT_SCALE_BREAKPOINT ||
    isUltraCompactWidth

/**
 * Composable wrapper around [shouldCollapseShellHeader] reading [currentEffectiveFontScale] and
 * [ShellChromeState.isUltraCompactWidth] so shells share one single-line header collapse policy.
 */
@Composable
fun rememberShouldCollapseShellHeader(
    compactPolicy: ShellCompactHeightPolicy,
    state: ShellChromeState,
): Boolean = shouldCollapseShellHeader(
    compactPolicy = compactPolicy,
    fontScale = currentEffectiveFontScale(),
    isUltraCompactWidth = state.isUltraCompactWidth,
)

/**
 * Active More or nested subscreen header metadata lifted into the outer shell top bar
 * so every shell renders at most one header bar across all navigation depths.
 */
@Immutable
data class ShellSubscreenHeader(
    val title: String,
    val onBack: () -> Unit,
    val subtitle: String? = null,
    val backContentDescription: String? = null,
    val backButtonTestTag: String = "more_back_button",
    val returnToTabLabel: String? = null,
    val onReturnToTab: (() -> Unit)? = null,
    val extraActions: (@Composable () -> Unit)? = null,
)

/**
 * Stack-backed controller allowing More subscreens and nested detail screens
 * (`GroupsScreen` detail/roles, `InventoryScreen` subfolder/search, `BomLayerManagerTab`)
 * to register their active title and back action with the single outer shell top bar.
 */
class ShellSubscreenHeaderController {
    private val entries = androidx.compose.runtime.mutableStateListOf<Pair<Any, ShellSubscreenHeader>>()

    val activeHeader: ShellSubscreenHeader?
        get() = entries.lastOrNull()?.second

    fun set(key: Any, header: ShellSubscreenHeader?) {
        val index = entries.indexOfFirst { it.first == key }
        if (header == null) {
            if (index >= 0) {
                val _ = entries.removeAt(index)
            }
        } else if (index >= 0) {
            entries[index] = key to header
        } else {
            val _ = entries.add(key to header)
        }
    }

    fun clear() {
        entries.clear()
    }
}

/**
 * Stack-backed subscreen header controller provided by [Main] to all Linkpoint shells
 * whenever the outer shell top bar is visible.
 */
val LocalShellSubscreenHeaderController =
    compositionLocalOf<ShellSubscreenHeaderController?> { null }

/**
 * Callback provided by shells that host active [MoreScreen] subscreen navigation in their
 * top app bar. When non-null, [MoreScreen] publishes its active subscreen header metadata
 * here and suppresses its inline back bar and divider.
 */
val LocalMoreSubscreenHeaderHost =
    compositionLocalOf<((ShellSubscreenHeader?) -> Unit)?> { null }

/**
 * Canonical [app.linkpoint.viewer.ScreenSubViewRegistry] key currently hosted by outer shell
 * chrome (top/bottom [SubViewBarHost], LCARS spine rail, or split-cockpit header). Screens that
 * also support standalone rendering (unit tests, previews, startup overlays) suppress their
 * duplicate inline tab/chip bars whenever `LocalShellHostedSubViewKey.current` matches their key.
 */
val LocalShellHostedSubViewKey =
    compositionLocalOf<String?> { null }

/**
 * Shared navigation and chrome state passed from [Main] to all 21 Linkpoint layout-pack shells.
 */
data class ShellChromeState(
    val title: String,
    val subtitle: String,
    val balance: String,
    val isWide: Boolean,
    val isCompactHeight: Boolean = false,
    val isUltraCompactWidth: Boolean = false,
    val snack: SnackbarHostState,
    val host: ViewerHost,
    val destinationBadges: Map<NavDestination, Int> = emptyMap(),
    val onOpenBalance: () -> Unit,
    val onOpenMyProfile: () -> Unit,
    val onOpenAppearance: () -> Unit,
    val onLogout: () -> Unit,
    val selectedDestination: NavDestination,
    val onSelectDestination: (NavDestination) -> Unit,
    val compactItems: List<NavDestination> = NavDestination.COMPACT_ITEMS,
    val onOpenSettings: () -> Unit = {
        host.openSettingsRequested.value = true
        onSelectDestination(NavDestination.MORE)
    },
    val dockedDestination: NavDestination? = null,
    val navLayout: NavigationLayoutProjection = NavigationLayoutProjection(compactItems = compactItems),
    val layout: LayoutPack = LayoutPacks.DEFAULT,
    val look: ResolvedLook = LookResolver.default(),
    val packGeometry: LpPackGeometry = LpLayoutModel.geometryFor(layout.key),
    val telemetry: ShellTelemetrySummary? = null,
    val desktopChrome: DesktopChromeState = DesktopChromeState(),
    val splitMode: SplitCockpitMode = SplitCockpitMode.NONE,
    val isSplitCockpitOpen: Boolean =
        splitMode != SplitCockpitMode.NONE && splitMode != SplitCockpitMode.DESKTOP_FLOATERS,
    val viewportWidthDp: Dp? = null,
    val subscreenHeader: ShellSubscreenHeader? = null,
    val renderedNavChromeMode: RenderedNavChromeMode? = null,
    val parcelStatus: ParcelStatusSnapshot? = null,
    val onOpenParcelStatus: (() -> Unit)? = null,
    val onOpenSoundSheet: (() -> Unit)? = null,
    val onOpenAccountHub: (() -> Unit)? = null,
) {
    val isDesktopMode: Boolean
        get() = isWide && splitMode == SplitCockpitMode.DESKTOP_FLOATERS && desktopChrome.enabled
    val isUltraCompact: Boolean
        get() = isUltraCompactWidth || isCompactHeight

    fun badgeCount(destination: NavDestination): Int = (destinationBadges[destination] ?: 0).coerceAtLeast(0)
    fun isDestinationActive(destination: NavDestination): Boolean = selectedDestination == destination || dockedDestination == destination
    fun isWideDestinationActive(destination: NavDestination): Boolean = navLayout.wideSelectionFor(selectedDestination) == destination ||
        dockedDestination?.let(navLayout::wideSelectionFor) == destination
    fun isPivotDestinationActive(destination: NavDestination): Boolean = navLayout.pivotSelectionFor(selectedDestination) == destination ||
        dockedDestination?.let(navLayout::pivotSelectionFor) == destination
}

/**
 * Derives top-level shell navigation badges directly from incremental [ChatUnreadState]
 * and pending social counts without rescanning retained chat transcripts.
 */
fun resolveShellDestinationBadges(
    chatUnread: ChatUnreadState,
    unreadNotices: Int,
    pendingOffersCount: Int,
): Map<NavDestination, Int> = mapOf(
    NavDestination.CHAT to chatUnread.totalCount.coerceAtLeast(0),
    NavDestination.FRIENDS to (unreadNotices.coerceAtLeast(0) + pendingOffersCount.coerceAtLeast(0)),
    NavDestination.GROUPS to unreadNotices.coerceAtLeast(0),
)

/**
 * Rolls unread counts from hidden or overflowed badged destinations (`CHAT`, `FRIENDS`, `GROUPS`)
 * onto [NavDestination.MORE] based on [visibleNavDestinations], without double-counting shared
 * group notices (`unreadNotices`) or rolling them into `MORE` while `FRIENDS` is visible.
 */
fun resolveShellDestinationBadgesWithMoreRollup(
    baseBadges: Map<NavDestination, Int>,
    visibleNavDestinations: Collection<NavDestination>,
): Map<NavDestination, Int> {
    val chatCount = (baseBadges[NavDestination.CHAT] ?: 0).coerceAtLeast(0)
    val friendsCount = (baseBadges[NavDestination.FRIENDS] ?: 0).coerceAtLeast(0)
    val unreadNotices = (baseBadges[NavDestination.GROUPS] ?: 0).coerceAtLeast(0)
    val pendingOffersCount = (friendsCount - unreadNotices).coerceAtLeast(0)
    val chatVisible = NavDestination.CHAT in visibleNavDestinations
    val friendsVisible = NavDestination.FRIENDS in visibleNavDestinations
    val groupsVisible = NavDestination.GROUPS in visibleNavDestinations
    val moreCount =
        (if (!chatVisible) chatCount else 0) +
            (if (!friendsVisible) pendingOffersCount else 0) +
            (if (!friendsVisible && !groupsVisible) unreadNotices else 0)
    return baseBadges + (NavDestination.MORE to moreCount)
}

/**
 * Observes incremental session unread/social counters ([ViewerSession.chatUnreadState],
 * [ViewerSession.unreadNoticeCount], and [ViewerSession.offers]) to derive top-level shell
 * destination badge counts without subscribing to or rescanning full chat transcripts.
 */
@Composable
fun rememberShellDestinationBadges(session: ViewerSession): Map<NavDestination, Int> {
    val chatUnread by session.chatUnreadState.collectAsStateWithLifecycle()
    val unreadNotices by session.unreadNoticeCount.collectAsStateWithLifecycle()
    val pendingOffers by session.offers.collectAsStateWithLifecycle()
    return remember(chatUnread.totalCount, unreadNotices, pendingOffers.size) {
        resolveShellDestinationBadges(
            chatUnread = chatUnread,
            unreadNotices = unreadNotices,
            pendingOffersCount = pendingOffers.size,
        )
    }
}

@Immutable
data class TerminalShellChromeTokens(
    val ruleWidth: Dp,
    val railDividerColor: Color,
    val barDividerColor: Color,
)

private fun blendSrgbOpaque(
    background: Color,
    foreground: Color,
    alpha: Float,
): Color = Color(
    red = background.red + (foreground.red - background.red) * alpha,
    green = background.green + (foreground.green - background.green) * alpha,
    blue = background.blue + (foreground.blue - background.blue) * alpha,
    alpha = 1f,
)

fun resolveTerminalShellChromeTokens(
    look: ResolvedLook,
    colorScheme: ColorScheme,
): TerminalShellChromeTokens {
    val surfaceBackgrounds = listOf(colorScheme.surface, colorScheme.background).distinct()
    val railDividerColor = ColorContrast.ensureMinContrastAgainstAll(
        fg = blendSrgbOpaque(colorScheme.background, colorScheme.primary, 0.5f),
        backgrounds = surfaceBackgrounds,
        minRatio = look.chromeFloor,
    )
    val barDividerColor = ColorContrast.ensureMinContrast(
        fg = blendSrgbOpaque(colorScheme.surface, colorScheme.primary, 0.65f),
        bg = colorScheme.surface,
        minRatio = look.chromeFloor,
    )
    return TerminalShellChromeTokens(
        ruleWidth = look.controlBorderWidth,
        railDividerColor = railDividerColor,
        barDividerColor = barDividerColor,
    )
}
