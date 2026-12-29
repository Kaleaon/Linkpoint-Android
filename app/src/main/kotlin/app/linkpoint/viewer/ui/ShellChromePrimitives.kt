package app.linkpoint.viewer.ui

import androidx.compose.foundation.ScrollState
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
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.only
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
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.staticCompositionLocalOf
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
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
import app.linkpoint.viewer.theme.ShadowPolicy
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.effectiveFontScale
import app.linkpoint.viewer.theme.linkpointFocusRingIndicator
import app.linkpoint.viewer.ui.components.audioSelectable
import app.linkpoint.viewer.ui.components.usesShaderBackdrop
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

internal const val SHELL_LARGE_FONT_SCALE_THRESHOLD: Float = 1.3f
internal val SHELL_COMPACT_SCROLL_WIDTH_THRESHOLD: Dp = 360.dp
internal val SHELL_COMPACT_NARROW_WIDTH_THRESHOLD: Dp = 400.dp
internal val SHELL_COMPACT_MONOSPACE_SHORT_LABEL_WIDTH_THRESHOLD: Dp = 480.dp
internal const val SHELL_COMPACT_NARROW_FONT_SCALE_THRESHOLD: Float = 1.15f
internal val SHELL_ADAPTIVE_RAIL_MAX_WIDTH: Dp = 148.dp
internal const val SHELL_ADAPTIVE_RAIL_MAX_VIEWPORT_FRACTION: Float = 0.35f
internal val SHELL_PACK_RAIL_MIN_WIDTH: Dp = 68.dp
internal val SHELL_PACK_RAIL_MAX_BASE_WIDTH: Dp = 120.dp
internal val SHELL_RULE_RAIL_BASE_WIDTH: Dp = 104.dp
internal val SHELL_NARROW_SPLIT_SCREEN_WIDTH_THRESHOLD: Dp = 320.dp
internal val ORBITAL_WIDE_CANOPY_MAX_WIDTH: Dp = 360.dp
internal val SHELL_TEXT_RAIL_MIN_WIDTH: Dp = 148.dp
internal val SHELL_TEXT_RAIL_MAX_BASE_WIDTH: Dp = 180.dp
internal val SHELL_TEXT_RAIL_MAX_WIDTH: Dp = 220.dp

internal val LocalCompactNavBarScrollable = compositionLocalOf<Boolean?> { null }
internal val LocalCompactNavBarAvailableWidth = compositionLocalOf<Dp?> { null }

/**
 * Measured chrome insets for floating overlay shells (such as [LiquidGlassShell] and the floating
 * Orbital HUD) that render translucent top canopy, bottom dock, and wide rail capsules above
 * edge-to-edge content.
 *
 * Non-overlay shells leave this at `PaddingValues(0.dp)`. When non-zero:
 * - [WorldScreen] renders full-bleed underneath the floating capsules.
 * - Non-World scrollable screens apply bottom (and top/start) content padding so scrollable lists
 *   pass visibly beneath translucent glass capsules without clipping first/last items or composers.
 *
 * Inset consumption contract for floating shells:
 * - Shells that measure chrome inside safe-area padding publish chrome-only insets and leave
 *   [WindowInsets] unconsumed.
 * - Shells that measure chrome outside safe-area padding (such as [LiquidGlassShell] and
 *   [OrbitalHudShell]) publish total measured chrome-plus-safe-area depth and must consume only
 *   the covered [safeAreaChromeInsets] edges (never `End`, [WindowInsets.ime], or edges with
 *   `0.dp` inset) on their destination content layer so downstream consumers combining
 *   `WindowInsets.safeDrawing` or [safeBottomBarPadding] with [LocalShellOverlayInsets] never
 *   double-count safe-area insets.
 */
internal val LocalShellOverlayInsets = compositionLocalOf<PaddingValues> { PaddingValues(0.dp) }

/**
 * Measured pre-IME bottom chrome height in [Dp] reserved by the active docked navigation shell
 * (such as [ShellScaffoldFrame], [LcarsSplitFrameShell], or the Zen soft-key scaffold).
 *
 * Floating overlay shells that do not shrink their content container for a docked bottom bar
 * (such as [LiquidGlassShell], [OrbitalHudShell], and [PolishedGlassShell] when its floating pill
 * dock is active) keep this at `0.dp` so split-pane scaffolds never double-count
 * [LocalShellOverlayInsets].
 *
 * Docked shells hold the last non-IME measured height while the soft keyboard is visible so
 * `hideBottomBarOnIme` never resets structural `TABLETOP` / `PORTRAIT_STACKED` pane height
 * classifications mid-edit.
 */
internal val LocalShellBottomChromeHeightDp = compositionLocalOf<Dp> { 0.dp }

private class PreImeBottomChromeHolder(var heightDp: Dp? = null)

/**
 * Tracks a scaffold's pre-IME bottom chrome height in [Dp], holding the last non-IME measurement
 * while [imeVisible] is `true` so `hideBottomBarOnIme` does not reset structural bottom chrome to
 * `0.dp` during typing, and resetting whenever [configKeys] change (such as layout pack, compact
 * height policy, keypad mode, or density changes).
 */
@Composable
internal fun rememberPreImeBottomChromeHeightDp(
    measuredBottomPaddingDp: Dp,
    imeVisible: Boolean,
    vararg configKeys: Any?,
): Dp {
    val safeMeasured = measuredBottomPaddingDp.coerceAtLeast(0.dp)
    val holder = remember(*configKeys) { PreImeBottomChromeHolder() }
    SideEffect {
        if (!imeVisible) {
            holder.heightDp = safeMeasured
        }
    }
    return if (imeVisible) {
        holder.heightDp ?: safeMeasured
    } else {
        safeMeasured
    }
}

/**
 * Indicates whether the active floating shell has constrained its bottom navigation dock strictly
 * to the leading book pane, so horizontal split hosts (such as [RootSplitCockpitContent]) do not
 * reserve bottom dock padding on the trailing pane.
 */
internal val LocalShellLeadingPaneBottomDock = compositionLocalOf { false }

/**
 * Optional callback provided by [Main] so floating overlay shells can report their measured
 * top-chrome height (including status bar / cutout padding) for positioning [TopOverlayStack]
 * cleanly below the floating top canopy without overlapping glass chrome.
 */
internal val LocalShellTopOverlayInsetReporter = staticCompositionLocalOf<((Dp) -> Unit)?> { null }

/**
 * Shared compact-height chrome policy for the active navigation shell.
 *
 * Defaults to a non-compact portrait policy (`useStartRail = false`) and is provided by
 * [LinkpointRoot] (and [PipBoyConsoleShell]) from the resolved [ShellCompactHeightPolicy] so
 * downstream sub-view bars stay aligned with whether the shell renders a start rail or bottom dock.
 */
internal val LocalShellCompactHeightPolicy = compositionLocalOf {
    ShellCompactHeightPolicy(
        isCompactHeight = false,
        useStartRail = false,
        hideBottomBar = false,
        collapseHeaderToSingleLine = false,
        mergeHeaderIntoRail = false,
    )
}

/**
 * Shared rendered navigation chrome mode for the active shell.
 *
 * Defaults to [RenderedNavChromeMode.COMPACT_BAR] and is provided by [LinkpointRoot] from
 * [resolveRenderedNavChromeMode] so shell chrome and `MoreScreen` recovery stay aligned.
 */
internal val LocalRenderedNavChromeMode = compositionLocalOf { RenderedNavChromeMode.COMPACT_BAR }

/**
 * Indicates whether the current composable subtree is hosted inside a docked [AdaptiveSplitCockpitPane].
 *
 * Defaults to `false` for full-screen shell destinations and is set to `true` inside
 * [AdaptiveSplitCockpitPane] so pane-hosted screens keep sub-view tabs docked at the top edge
 * even on `720dp..839dp` Book-posture foldables where the outer shell rail is inactive.
 */
internal val LocalInSplitCockpitPane = compositionLocalOf { false }

/**
 * Returns a copy of this [PaddingValues] with [extraBottom] added to its bottom padding.
 * When [extraBottom] is `0.dp`, returns this instance unchanged.
 */
@Composable
internal fun PaddingValues.withAddedBottom(extraBottom: Dp): PaddingValues {
    if (extraBottom <= 0.dp) return this
    val layoutDirection = LocalLayoutDirection.current
    return PaddingValues(
        start = calculateStartPadding(layoutDirection),
        top = calculateTopPadding(),
        end = calculateEndPadding(layoutDirection),
        bottom = calculateBottomPadding() + extraBottom,
    )
}

@Composable
internal fun PaddingValues.withShellOverlayBottom(): PaddingValues = withAddedBottom(LocalShellOverlayInsets.current.calculateBottomPadding())

@Composable
internal fun Modifier.shellOverlayBottomPadding(): Modifier = padding(bottom = LocalShellOverlayInsets.current.calculateBottomPadding())

/**
 * Shared responsive scaling policy aligned with [shouldCollapseHeaderActions] on wide viewports.
 * Enables horizontal scrolling on compact bottom bars and segmented sub-view bars when:
 * - Android font scale (or large-type boost) exceeds `1.3f`,
 * - viewport width is below `360.dp`, or
 * - viewport width is below `400.dp` and effective font scale is at least `1.15f`.
 */
internal fun shouldScrollCompactNavBar(
    windowWidthDp: Dp,
    fontScale: Float,
    largeTypeEnabled: Boolean = false,
): Boolean {
    val scale = effectiveFontScale(fontScale, largeTypeEnabled)
    return scale > SHELL_LARGE_FONT_SCALE_THRESHOLD ||
        windowWidthDp < SHELL_COMPACT_SCROLL_WIDTH_THRESHOLD ||
        (windowWidthDp < SHELL_COMPACT_NARROW_WIDTH_THRESHOLD && scale >= SHELL_COMPACT_NARROW_FONT_SCALE_THRESHOLD)
}

internal fun shouldScrollCompactNavBar(
    screenWidthDp: Int,
    fontScale: Float,
    largeTypeEnabled: Boolean = false,
): Boolean = shouldScrollCompactNavBar(
    windowWidthDp = screenWidthDp.dp,
    fontScale = fontScale,
    largeTypeEnabled = largeTypeEnabled,
)

@Composable
internal fun rememberWindowWidthDp(): Dp {
    val density = LocalDensity.current
    val containerWidthPx = LocalWindowInfo.current.containerSize.width
    return with(density) { containerWidthPx.toDp() }
}

@Composable
internal fun rememberWindowHeightDp(): Dp {
    val density = LocalDensity.current
    val containerHeightPx = LocalWindowInfo.current.containerSize.height
    return with(density) { containerHeightPx.toDp() }
}

/**
 * Resolves the available width in dp for compact navigation chrome, clamping to the logical
 * leading BOOK pane when the window is in BOOK posture with valid split geometry so scrolling,
 * overflow fades, and short-label thresholds match the clamped bar width.
 */
@Composable
internal fun rememberCompactNavBarAvailableWidthDp(
    viewportWidthDp: Dp = rememberWindowWidthDp(),
): Dp = rememberBookLeadingPaneWidthDp(viewportWidthDp = viewportWidthDp) ?: viewportWidthDp

@Composable
internal fun rememberShouldScrollCompactNavBar(
    availableWidthDp: Dp? = null,
): Boolean {
    val effectiveScale = currentEffectiveFontScale()
    val widthDp = availableWidthDp ?: LocalCompactNavBarAvailableWidth.current ?: rememberCompactNavBarAvailableWidthDp()
    return shouldScrollCompactNavBar(
        windowWidthDp = widthDp,
        fontScale = effectiveScale,
    )
}

/**
 * Scales a side navigation rail's [baseWidth] proportionally with [fontScale] (for `fontScale > 1f`),
 * capped at the lesser of [maxWidth] (`148.dp`) and `windowWidthDp * maxViewportFraction` (`35%`),
 * while preserving [baseWidth] at default `1.0f` font scale on standard viewports (`>= 320.dp`).
 * On extra-narrow split-screen windows (`< 320.dp`), the effective base width clamps gracefully to
 * `windowWidthDp * maxViewportFraction` (floored at `minOf(baseWidth, SHELL_PACK_RAIL_MIN_WIDTH)`)
 * so main content retains usable width.
 */
internal fun computeAdaptiveRailWidth(
    baseWidth: Dp,
    fontScale: Float,
    windowWidthDp: Dp,
    maxWidth: Dp = SHELL_ADAPTIVE_RAIL_MAX_WIDTH,
    maxViewportFraction: Float = SHELL_ADAPTIVE_RAIL_MAX_VIEWPORT_FRACTION,
    largeTypeEnabled: Boolean = false,
): Dp {
    val effectiveScale = effectiveFontScale(fontScale, largeTypeEnabled).coerceAtLeast(1f)
    val viewportCap = if (windowWidthDp > 0.dp) windowWidthDp * maxViewportFraction else maxWidth
    val effectiveBase = if (windowWidthDp > 0.dp && windowWidthDp < SHELL_NARROW_SPLIT_SCREEN_WIDTH_THRESHOLD) {
        val minFloor = minOf(baseWidth, SHELL_PACK_RAIL_MIN_WIDTH)
        minOf(baseWidth, viewportCap.coerceAtLeast(minFloor))
    } else {
        baseWidth
    }
    val scaled = effectiveBase * effectiveScale
    val cap = minOf(maxWidth, viewportCap).coerceAtLeast(effectiveBase)
    return scaled.coerceIn(effectiveBase, cap)
}

@Composable
internal fun rememberAdaptiveRailWidth(
    baseWidth: Dp,
    maxWidth: Dp = SHELL_ADAPTIVE_RAIL_MAX_WIDTH,
    maxViewportFraction: Float = SHELL_ADAPTIVE_RAIL_MAX_VIEWPORT_FRACTION,
): Dp {
    val effectiveScale = currentEffectiveFontScale()
    val windowWidthDp = rememberWindowWidthDp()
    return computeAdaptiveRailWidth(
        baseWidth = baseWidth,
        fontScale = effectiveScale,
        windowWidthDp = windowWidthDp,
        maxWidth = maxWidth,
        maxViewportFraction = maxViewportFraction,
    )
}

/**
 * Maps a layout pack's declared [LpPackGeometry.dockRailWidthDp] into the wide navigation rail
 * band while preserving exact standards contracts (such as LCARS `76.dp` and Art Deco `rule_rail`
 * `104.dp`) and keeping desktop side-dock budgets (`260dp-328dp`) within
 * `[SHELL_PACK_RAIL_MIN_WIDTH, SHELL_PACK_RAIL_MAX_BASE_WIDTH]`.
 */
internal fun resolvePackRailBaseWidth(packGeometry: LpPackGeometry): Dp {
    if (packGeometry.packKey == "rule_rail") {
        return SHELL_RULE_RAIL_BASE_WIDTH.coerceIn(
            SHELL_PACK_RAIL_MIN_WIDTH,
            SHELL_PACK_RAIL_MAX_BASE_WIDTH,
        )
    }
    val declared = packGeometry.dockRailWidthDp
    if (declared <= SHELL_ADAPTIVE_RAIL_MAX_WIDTH.value.toInt()) {
        return declared.dp.coerceIn(SHELL_PACK_RAIL_MIN_WIDTH, SHELL_ADAPTIVE_RAIL_MAX_WIDTH)
    }
    return (declared / 3f).roundToInt().dp.coerceIn(
        SHELL_PACK_RAIL_MIN_WIDTH,
        SHELL_PACK_RAIL_MAX_BASE_WIDTH,
    )
}

internal val SHELL_WIDE_TABLET_RAIL_WIDTH_THRESHOLD: Dp = 1024.dp

/**
 * Resolves a pack's wide navigation rail base width with optional wide-tablet expansion
 * (for example, LCARS expanding from `76.dp` to `132.dp` on `>= 1024.dp` non-world tablet
 * viewports while preserving the slim `76.dp` contract on narrower viewports and 3D world mode).
 */
internal fun resolvePackRailBaseWidthForViewport(
    packGeometry: LpPackGeometry,
    viewportWidthDp: Dp,
    preferSlimWorldRail: Boolean = false,
): Dp {
    val wideOverride = if (!preferSlimWorldRail && viewportWidthDp >= SHELL_WIDE_TABLET_RAIL_WIDTH_THRESHOLD) {
        LpLayoutModel.wideTabletRailWidthDp(packGeometry.packKey)
    } else {
        null
    }
    if (wideOverride != null) {
        return wideOverride.dp.coerceIn(SHELL_PACK_RAIL_MIN_WIDTH, SHELL_ADAPTIVE_RAIL_MAX_WIDTH)
    }
    return resolvePackRailBaseWidth(packGeometry)
}

/**
 * Maps a layout pack's declared [LpPackGeometry.dockRailWidthDp] into a wider text-only
 * navigation rail band (`[SHELL_TEXT_RAIL_MIN_WIDTH, SHELL_TEXT_RAIL_MAX_BASE_WIDTH]`) for
 * shells that render text-only labels without icons (such as Metro's `320dp` dock width, which
 * resolves to `160.dp`).
 */
internal fun resolveTextOnlyPackRailBaseWidth(packGeometry: LpPackGeometry): Dp {
    val declared = packGeometry.dockRailWidthDp
    if (declared <= SHELL_ADAPTIVE_RAIL_MAX_WIDTH.value.toInt()) {
        return declared.dp.coerceIn(SHELL_TEXT_RAIL_MIN_WIDTH, SHELL_TEXT_RAIL_MAX_BASE_WIDTH)
    }
    return (declared / 2f).roundToInt().dp.coerceIn(
        SHELL_TEXT_RAIL_MIN_WIDTH,
        SHELL_TEXT_RAIL_MAX_BASE_WIDTH,
    )
}

/**
 * Resolves shell chrome elevation from [shadowPolicy], [cardElevation], [surfaceTreatment],
 * and [glassEnabled].
 * Flat (`ShadowPolicy.NONE`), beveled (`ShadowPolicy.BEVEL`), and active shader-backed
 * (`SurfaceTreatment.FROSTED` / `SurfaceTreatment.GLOSS` with [glassEnabled] `true`)
 * surfaces suppress drop shadows (`0.dp`), while opaque elevated surfaces apply [cardElevation].
 */
internal fun resolveShellChromeElevation(
    shadowPolicy: ShadowPolicy,
    cardElevation: Dp,
    surfaceTreatment: SurfaceTreatment = SurfaceTreatment.STANDARD,
    glassEnabled: Boolean = true,
): Dp = if (glassEnabled && surfaceTreatment.usesShaderBackdrop()) {
    0.dp
} else {
    when (shadowPolicy) {
        ShadowPolicy.NONE -> 0.dp
        ShadowPolicy.BEVEL -> 0.dp
        ShadowPolicy.ELEVATED -> cardElevation
    }
}

/**
 * Scope provided to callers of the container-form [AdaptiveCompactNavBar] overload, allowing
 * standard `forEach` item loops while inheriting adaptive scrolling and bring-into-view behavior.
 */
internal interface AdaptiveCompactNavBarScope : RowScope {
    val isScrollable: Boolean

    @Composable
    fun Modifier.adaptiveItemModifier(
        selected: Boolean,
        minScrollItemWidth: Dp = 48.dp,
    ): Modifier
}

@Composable
internal fun AdaptiveCompactNavBar(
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
    val initialScrollSnap = rememberAdaptiveCompactNavBarInitialScrollSnap(
        isScrollable = isScrollable,
        contentPadding = contentPadding,
        scrollState = scrollState,
    )
    val showStartOverflow by remember(scrollState, isScrollable) {
        derivedStateOf { isScrollable && scrollState.canScrollBackward }
    }
    val showEndOverflow by remember(scrollState, isScrollable) {
        derivedStateOf { isScrollable && scrollState.canScrollForward }
    }
    val resolvedChevronInset = overflowChevronInset.coerceAtLeast(0.dp)
    val useFlatWireframeChrome = LocalLinkpointLook.current.usesFlatWireframeOverflowChrome()
    val useFrostedMask = surfaceTreatment == SurfaceTreatment.FROSTED && LocalGlassEffectsEnabled.current
    val edgeFadeMaskModifier = Modifier.adaptiveNavBarEdgeFadeMaskModifier(
        useEdgeFadeMask = !useFlatWireframeChrome,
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
        if (showStartOverflow) {
            AdaptiveNavBarOverflowGutter(
                isStart = true,
                fadeColor = overflowFadeColor,
                surfaceTreatment = surfaceTreatment,
                useFrostedMask = useFrostedMask,
                chevronInset = resolvedChevronInset,
                chevronTint = overflowChevronTint,
            )
        }
        Row(
            modifier = Modifier
                .weight(1f)
                .focusGroup()
                .then(edgeFadeMaskModifier)
                .then(if (isScrollable) Modifier.horizontalScroll(scrollState) else Modifier)
                .padding(contentPadding)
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
        if (showEndOverflow) {
            AdaptiveNavBarOverflowGutter(
                isStart = false,
                fadeColor = overflowFadeColor,
                surfaceTreatment = surfaceTreatment,
                useFrostedMask = useFrostedMask,
                chevronInset = resolvedChevronInset,
                chevronTint = overflowChevronTint,
            )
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
internal fun <T> AdaptiveCompactNavBar(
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
    overflowInlineIconReservedWidthDp: Dp = 0.dp,
    overflowInlineBadgeReservedWidthDp: Dp = 0.dp,
    overflowPerTabInlineReservedWidthDp: ((NavDestination) -> Dp)? = null,
    preferNonScrollWhenLabelsFit: Boolean = false,
    leadingContent: (@Composable RowScope.() -> Unit)? = null,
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
    val initialScrollSnap = rememberAdaptiveCompactNavBarInitialScrollSnap(
        isScrollable = isScrollable,
        contentPadding = contentPadding,
        scrollState = scrollState,
    )
    val showStartOverflow by remember(scrollState, isScrollable) {
        derivedStateOf { isScrollable && scrollState.canScrollBackward }
    }
    val showEndOverflow by remember(scrollState, isScrollable) {
        derivedStateOf { isScrollable && scrollState.canScrollForward }
    }
    val resolvedChevronInset = overflowChevronInset.coerceAtLeast(0.dp)
    val useFlatWireframeChrome = LocalLinkpointLook.current.usesFlatWireframeOverflowChrome()
    val useFrostedMask = surfaceTreatment == SurfaceTreatment.FROSTED && LocalGlassEffectsEnabled.current
    val edgeFadeMaskModifier = Modifier.adaptiveNavBarEdgeFadeMaskModifier(
        useEdgeFadeMask = !useFlatWireframeChrome,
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
        if (showStartOverflow) {
            AdaptiveNavBarOverflowGutter(
                isStart = true,
                fadeColor = overflowFadeColor,
                surfaceTreatment = surfaceTreatment,
                useFrostedMask = useFrostedMask,
                chevronInset = resolvedChevronInset,
                chevronTint = overflowChevronTint,
            )
        }
        Row(
            modifier = Modifier
                .weight(1f)
                .focusGroup()
                .then(edgeFadeMaskModifier)
                .then(if (isScrollable) Modifier.horizontalScroll(scrollState) else Modifier)
                .padding(contentPadding)
                .selectableGroup(),
            horizontalArrangement = if (isScrollable) scrollHorizontalArrangement else horizontalArrangement,
            verticalAlignment = verticalAlignment,
        ) {
            CompositionLocalProvider(
                LocalCompactNavBarScrollable provides isScrollable,
                LocalCompactNavBarAvailableWidth provides resolvedAvailableWidthDp,
            ) {
                leadingContent?.invoke(this)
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
        if (showEndOverflow) {
            AdaptiveNavBarOverflowGutter(
                isStart = false,
                fadeColor = overflowFadeColor,
                surfaceTreatment = surfaceTreatment,
                useFrostedMask = useFrostedMask,
                chevronInset = resolvedChevronInset,
                chevronTint = overflowChevronTint,
            )
        }
    }
}

/**
 * Scope for [FocusableHorizontalStrip] providing [stripFocusableItem] so each focusable child
 * automatically scrolls into the horizontal viewport when it (or any descendant) gains focus.
 */
internal interface FocusableHorizontalStripScope : RowScope {
    @Composable
    fun Modifier.stripFocusableItem(): Modifier
}

/**
 * Shared focus-aware horizontally scrollable strip container for tool pills, filter chips,
 * breadcrumbs, and horizontal carousels. Groups focus traversal with [Modifier.focusGroup] and
 * ensures every focused child stays visible inside the viewport via [BringIntoViewRequester] on
 * `focusState.hasFocus` (WCAG 2.2 SC 2.4.7, SC 2.4.11).
 */
@Composable
internal fun FocusableHorizontalStrip(
    modifier: Modifier = Modifier,
    scrollState: ScrollState = rememberScrollState(),
    horizontalArrangement: Arrangement.Horizontal = Arrangement.Start,
    verticalAlignment: Alignment.Vertical = Alignment.Top,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    content: @Composable FocusableHorizontalStripScope.() -> Unit,
) {
    val scope = rememberCoroutineScope()
    Row(
        modifier = modifier
            .focusGroup()
            .horizontalScroll(scrollState)
            .padding(contentPadding),
        horizontalArrangement = horizontalArrangement,
        verticalAlignment = verticalAlignment,
    ) {
        val rowScope: RowScope = this
        val stripScope = remember(rowScope, scope) {
            object : FocusableHorizontalStripScope, RowScope by rowScope {
                @Composable
                override fun Modifier.stripFocusableItem(): Modifier {
                    val bringIntoViewRequester = remember { BringIntoViewRequester() }
                    return this
                        .bringIntoViewRequester(bringIntoViewRequester)
                        .onFocusChanged { focusState ->
                            if (focusState.hasFocus) {
                                val _ = scope.launch { bringIntoViewRequester.bringIntoView() }
                            }
                        }
                }
            }
        }
        stripScope.content()
    }
}

private val ADAPTIVE_NAV_OVERFLOW_FADE_WIDTH: Dp = 22.dp

/**
 * Resolves a WCAG 2.2 AA non-text contrast (`>= 3.0:1`, or `>= 4.5:1` in High Contrast via
 * [ResolvedLook.chromeFloor]) tint for [AdaptiveCompactNavBar] overflow chevron indicators across
 * frosted glass envelopes and opaque navigation bar surfaces.
 */
internal fun resolveAdaptiveNavOverflowChevronTint(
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
                dividerColor = cs.outline,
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
internal fun Modifier.shellTabFocusRing(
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
internal fun Modifier.shellChatDropTarget(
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
internal fun Modifier.shellTabSelectable(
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
        .audioSelectable(
            selected = selected,
            interactionSource = resolvedInteractionSource,
            indication = ripple(),
            role = role,
            sound = null,
            onClick = onClick,
        )
}

/**
 * Height threshold below which viewports (such as landscape phones and 320x533dp flip phones)
 * are treated as compact-height shells so chrome can compact or dock secondary bars.
 */
internal val SHELL_COMPACT_HEIGHT_BREAKPOINT = 560.dp

/**
 * Width threshold below which narrow viewports (such as 320dp flip phones) enter the
 * ultra-compact shell tier, omitting decorative header chrome and folding the balance pill.
 */
internal val SHELL_ULTRA_COMPACT_WIDTH_BREAKPOINT = 360.dp

/**
 * Minimum viewport width at which a compact-height shell switches primary navigation from a
 * bottom bar to a scrollable start rail so landscape phones maximize vertical viewport height.
 */
internal val SHELL_COMPACT_HEIGHT_RAIL_MIN_WIDTH: Dp = 560.dp

/** Minimum height for a single-line compact-height shell header strip. */
internal val SHELL_COMPACT_HEADER_MIN_HEIGHT: Dp = 40.dp

/** Maximum height for a single-line compact-height shell header strip (matching 48dp touch targets). */
internal val SHELL_COMPACT_HEADER_MAX_HEIGHT: Dp = 48.dp

/**
 * Shared compact-height chrome adaptation policy derived from [ShellChromeState.isCompactHeight]
 * and viewport width across all 21 Linkpoint layout shells.
 */
internal data class ShellCompactHeightPolicy(
    val isCompactHeight: Boolean,
    val useStartRail: Boolean,
    val hideBottomBar: Boolean,
    val collapseHeaderToSingleLine: Boolean,
    val mergeHeaderIntoRail: Boolean,
)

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
internal fun resolveShellCompactHeightPolicy(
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
 * Resolves whether `LiquidGlassShell` should promote compact-height narrow book foldables to its
 * floating start rail instead of a leading-pane bottom dock.
 *
 * Shared between `Root` (when resolving [LocalRenderedNavChromeMode]) and `LiquidGlassShell` so
 * `MoreScreen` recovery tiles and `SettingsNavigationLayoutPanel` previews match the rendered
 * floating start rail without altering [resolveShellCompactHeightPolicy] for other layout shells.
 */
internal fun shouldUseLiquidGlassBookCompactRail(
    effectiveNavChrome: NavChrome,
    keypadActive: Boolean,
    hasBookLeadingPane: Boolean,
    isCompactHeight: Boolean,
    compactPolicy: ShellCompactHeightPolicy,
): Boolean = effectiveNavChrome == NavChrome.LIQUID_GLASS &&
    !keypadActive &&
    hasBookLeadingPane &&
    isCompactHeight &&
    !compactPolicy.useStartRail

/**
 * Resolves whether the active shell should lift [MoreScreen] and nested subscreen
 * navigation into its top app bar instead of letting subscreens render stacked inline headers.
 *
 * When [ShellCompactHeightPolicy.mergeHeaderIntoRail] is true (wide compact-height viewports
 * such as landscape phones), the shell omits its top bar in favor of compact rail actions, so
 * shell hosting must be disabled to keep inline back controls visible.
 */
internal fun shouldHostMoreHeaderInShell(
    @Suppress("UNUSED_PARAMETER") effectiveNavChrome: NavChrome,
    isDesktopShellActive: Boolean,
    zenMode: Boolean,
    compactPolicy: ShellCompactHeightPolicy,
): Boolean = !isDesktopShellActive &&
    !zenMode &&
    !compactPolicy.mergeHeaderIntoRail

@Composable
internal fun rememberShellCompactHeightPolicy(state: ShellChromeState): ShellCompactHeightPolicy {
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
internal fun shouldCollapseShellHeader(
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
internal fun rememberShouldCollapseShellHeader(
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
internal data class ShellSubscreenHeader(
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
internal class ShellSubscreenHeaderController {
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
internal val LocalShellSubscreenHeaderController =
    compositionLocalOf<ShellSubscreenHeaderController?> { null }

/**
 * Callback provided by shells that host active [MoreScreen] subscreen navigation in their
 * top app bar. When non-null, [MoreScreen] publishes its active subscreen header metadata
 * here and suppresses its inline back bar and divider.
 */
internal val LocalMoreSubscreenHeaderHost =
    compositionLocalOf<((ShellSubscreenHeader?) -> Unit)?> { null }

/**
 * Shared navigation and chrome state passed from [Main] to all 21 Linkpoint layout-pack shells.
 */
internal data class ShellChromeState(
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
) {
    val isDesktopMode: Boolean
        get() = isWide && splitMode == SplitCockpitMode.DESKTOP_FLOATERS && desktopChrome.enabled
    val isUltraCompact: Boolean
        get() = isUltraCompactWidth || isCompactHeight

    fun badgeCount(destination: NavDestination): Int = (destinationBadges[destination] ?: 0).coerceAtLeast(0)
    fun isDestinationActive(destination: NavDestination): Boolean = selectedDestination == destination || dockedDestination == destination
    fun compactSelectedDestination(): NavDestination = navLayout.compactSelectionFor(selectedDestination)
}

/**
 * Derives top-level shell navigation badges directly from incremental [ChatUnreadState]
 * and pending social counts without rescanning retained chat transcripts.
 */
internal fun resolveShellDestinationBadges(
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
internal fun resolveShellDestinationBadgesWithMoreRollup(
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
internal fun rememberShellDestinationBadges(session: ViewerSession): Map<NavDestination, Int> {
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
internal data class TerminalShellChromeTokens(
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

internal fun resolveTerminalShellChromeTokens(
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
