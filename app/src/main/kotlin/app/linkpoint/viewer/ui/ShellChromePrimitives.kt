package app.linkpoint.viewer.ui

import android.content.res.Resources
import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.captionBar
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItemColors
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.DragAndDropTargetModifierNode
import androidx.compose.ui.draw.clip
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
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.graphicsLayer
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
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.isFinite
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ChatUnreadState
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.SimTelemetry
import app.linkpoint.core.tools.MapTiles
import app.linkpoint.core.tools.RegionRatingKind
import app.linkpoint.viewer.R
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
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointColorScheme
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LocalLinkpointShapes
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.PackFontRegistry
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.ShadowPolicy
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.effectiveFontScale
import app.linkpoint.viewer.theme.linkpointFocusRingIndicator
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.FrostedBackdropScope
import app.linkpoint.viewer.ui.components.LinkpointBadge
import app.linkpoint.viewer.ui.components.OverflowMenuAction
import app.linkpoint.viewer.ui.components.SurfaceCornerRadii
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedNavigationRailItem
import app.linkpoint.viewer.ui.components.ThemedOverflowActionMenu
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.audioClickable
import app.linkpoint.viewer.ui.components.audioSelectable
import app.linkpoint.viewer.ui.components.chromeSurfaceUsesShaderBackdrop
import app.linkpoint.viewer.ui.components.linkpointHeading
import app.linkpoint.viewer.ui.components.rememberThemedChromeSurfaceDecoration
import app.linkpoint.viewer.ui.components.resolveChromeSurfaceContainerColor
import app.linkpoint.viewer.ui.components.resolveSheetShaderBottomCornerRadius
import app.linkpoint.viewer.ui.components.resolveSheetShaderCornerRadii
import app.linkpoint.viewer.ui.components.themedBorder
import app.linkpoint.viewer.ui.components.usesShaderBackdrop
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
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

private val LocalCompactNavBarScrollable = compositionLocalOf<Boolean?> { null }
private val LocalCompactNavBarAvailableWidth = compositionLocalOf<Dp?> { null }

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
 * Resolves a structural chrome divider/rule stroke width from [borderWidth], falling back to
 * [fallback] when a pack declares `0.dp` panel borders.
 */
internal fun resolveShellRuleWidth(
    borderWidth: Dp,
    fallback: Dp = 1.dp,
): Dp = if (borderWidth > 0.dp) borderWidth else fallback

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
    val isScrollable = forceScroll || rememberShouldScrollCompactNavBar(availableWidthDp = availableWidthDp)
    val scrollState = rememberScrollState()
    val scope = rememberCoroutineScope()
    val showStartOverflow by remember(scrollState, isScrollable) {
        derivedStateOf { isScrollable && scrollState.canScrollBackward }
    }
    val showEndOverflow by remember(scrollState, isScrollable) {
        derivedStateOf { isScrollable && scrollState.canScrollForward }
    }
    val resolvedChevronInset = overflowChevronInset.coerceAtLeast(0.dp)
    val useFrostedMask = surfaceTreatment == SurfaceTreatment.FROSTED && LocalGlassEffectsEnabled.current
    val frostedFadeMaskModifier = Modifier.adaptiveNavBarFrostedFadeMaskModifier(
        useFrostedMask = useFrostedMask,
        showStart = showStartOverflow,
        showEnd = showEndOverflow,
        maskColor = overflowFadeColor,
        fadeWidth = ADAPTIVE_NAV_OVERFLOW_FROSTED_EDGE_FADE_WIDTH,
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
                .then(frostedFadeMaskModifier)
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
                        if (isScrollable && selected) {
                            bringIntoViewRequester.bringIntoView()
                        }
                    }
                    return if (isScrollable) {
                        defaultMinSize(minWidth = minScrollItemWidth, minHeight = 48.dp)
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
                LocalCompactNavBarAvailableWidth provides availableWidthDp,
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
    availableWidthDp: Dp? = null,
    overflowFadeColor: Color = MaterialTheme.colorScheme.surface,
    overflowChevronInset: Dp = 0.dp,
    surfaceTreatment: SurfaceTreatment = LocalLinkpointLook.current.surfaceTreatment,
    overflowChevronTint: Color = Color.Unspecified,
    leadingContent: (@Composable RowScope.() -> Unit)? = null,
    itemContent: @Composable RowScope.(item: T, itemModifier: Modifier, isScrollable: Boolean) -> Unit,
) {
    val isScrollable = forceScroll || rememberShouldScrollCompactNavBar(availableWidthDp = availableWidthDp)
    val scrollState = rememberScrollState()
    val scope = rememberCoroutineScope()
    val showStartOverflow by remember(scrollState, isScrollable) {
        derivedStateOf { isScrollable && scrollState.canScrollBackward }
    }
    val showEndOverflow by remember(scrollState, isScrollable) {
        derivedStateOf { isScrollable && scrollState.canScrollForward }
    }
    val resolvedChevronInset = overflowChevronInset.coerceAtLeast(0.dp)
    val useFrostedMask = surfaceTreatment == SurfaceTreatment.FROSTED && LocalGlassEffectsEnabled.current
    val frostedFadeMaskModifier = Modifier.adaptiveNavBarFrostedFadeMaskModifier(
        useFrostedMask = useFrostedMask,
        showStart = showStartOverflow,
        showEnd = showEndOverflow,
        maskColor = overflowFadeColor,
        fadeWidth = ADAPTIVE_NAV_OVERFLOW_FROSTED_EDGE_FADE_WIDTH,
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
                .then(frostedFadeMaskModifier)
                .then(if (isScrollable) Modifier.horizontalScroll(scrollState) else Modifier)
                .padding(contentPadding)
                .selectableGroup(),
            horizontalArrangement = if (isScrollable) scrollHorizontalArrangement else horizontalArrangement,
            verticalAlignment = verticalAlignment,
        ) {
            CompositionLocalProvider(
                LocalCompactNavBarScrollable provides isScrollable,
                LocalCompactNavBarAvailableWidth provides availableWidthDp,
            ) {
                leadingContent?.invoke(this)
                items.forEach { item ->
                    val isSelected = item == selectedItem
                    val bringIntoViewRequester = remember { BringIntoViewRequester() }
                    LaunchedEffect(isSelected, isScrollable) {
                        if (isScrollable && isSelected) {
                            bringIntoViewRequester.bringIntoView()
                        }
                    }
                    val baseSlotModifier = if (isScrollable) {
                        Modifier
                            .defaultMinSize(minWidth = minScrollItemWidth, minHeight = 48.dp)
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

private fun Modifier.adaptiveNavBarFrostedFadeMaskModifier(
    useFrostedMask: Boolean,
    showStart: Boolean,
    showEnd: Boolean,
    maskColor: Color,
    fadeWidth: Dp,
): Modifier {
    if (!useFrostedMask || (!showStart && !showEnd)) return this
    val maskOpaqueColor = maskColor.copy(alpha = 1f)
    return this
        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithContent {
            drawContent()
            val fadeWidthPx = fadeWidth.toPx().coerceAtMost(size.width * 0.45f)
            if (fadeWidthPx > 0f) {
                val isRtl = layoutDirection == LayoutDirection.Rtl
                val fadeLeft = if (isRtl) showEnd else showStart
                val fadeRight = if (isRtl) showStart else showEnd
                if (fadeLeft) {
                    drawRect(
                        brush = Brush.horizontalGradient(
                            colors = listOf(Color.Transparent, maskOpaqueColor),
                            startX = 0f,
                            endX = fadeWidthPx,
                        ),
                        topLeft = Offset.Zero,
                        size = Size(fadeWidthPx, size.height),
                        blendMode = BlendMode.DstIn,
                    )
                }
                if (fadeRight) {
                    val rightStartX = (size.width - fadeWidthPx).coerceAtLeast(0f)
                    drawRect(
                        brush = Brush.horizontalGradient(
                            colors = listOf(maskOpaqueColor, Color.Transparent),
                            startX = rightStartX,
                            endX = size.width,
                        ),
                        topLeft = Offset(rightStartX, 0f),
                        size = Size(size.width - rightStartX, size.height),
                        blendMode = BlendMode.DstIn,
                    )
                }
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
private val ADAPTIVE_NAV_OVERFLOW_FROSTED_EDGE_FADE_WIDTH: Dp = 12.dp

/**
 * Resolves a WCAG 2.2 AA non-text contrast (>= 3.0:1) tint for [AdaptiveCompactNavBar] overflow
 * chevron indicators across frosted glass envelopes and opaque navigation bar surfaces.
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
        minRatio = ColorContrast.WCAG_AA_CHROME,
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
    val startColors = listOf(
        fadeColor.copy(alpha = 0.96f),
        fadeColor.copy(alpha = 0.72f),
        Color.Transparent,
    )
    val endColors = listOf(
        Color.Transparent,
        fadeColor.copy(alpha = 0.72f),
        fadeColor.copy(alpha = 0.96f),
    )

    val gradientColors = if (isStart) {
        if (isRtl) endColors else startColors
    } else {
        if (isRtl) startColors else endColors
    }

    Box(
        modifier = Modifier
            .fillMaxHeight()
            .width(gutterWidth)
            .then(
                if (useFrostedMask) {
                    Modifier
                } else {
                    Modifier.background(Brush.horizontalGradient(gradientColors))
                },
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
 * Resolves whether [rememberShellTelemetrySummary] should observe live session and render
 * telemetry for the active shell chrome and viewport policy.
 *
 * Telemetry collection is enabled only when a rendered chrome strip reads
 * [ShellChromeState.telemetry]:
 * - [DesktopMenuTelemetryStrip] when desktop floaters mode is active ([desktopModeEnabled]
 *   and `!keypadActive`).
 * - [CyberpunkRailTelemetryStrip] when the effective shell is [NavChrome.CYBERPUNK] and
 *   [ShellCompactHeightPolicy.useStartRail] is true (covering both wide rails and
 *   compact-height start rails at [SHELL_COMPACT_HEIGHT_RAIL_MIN_WIDTH] and wider).
 * - [LiveWinampEqVisualizer] when the effective shell is [NavChrome.WINAMP_CLASSIC].
 *
 * When [keypadActive] is true, [resolveEffectiveNavChrome] forces [NavChrome.COMPACT_DOCK],
 * start-rail switching is suppressed, and desktop mode is inactive, keeping telemetry
 * collection disabled.
 */
internal fun shouldCollectShellTelemetry(
    navChrome: NavChrome,
    compactPolicy: ShellCompactHeightPolicy,
    desktopModeEnabled: Boolean = false,
    keypadActive: Boolean = false,
): Boolean {
    if (desktopModeEnabled && !keypadActive) return true
    val effectiveNavChrome = resolveEffectiveNavChrome(
        requested = navChrome,
        keypadActive = keypadActive,
    )
    return when (effectiveNavChrome) {
        NavChrome.CYBERPUNK -> compactPolicy.useStartRail

        NavChrome.WINAMP_CLASSIC -> true

        NavChrome.BOTTOM_DOCK,
        NavChrome.BOTTOM_TERMINAL,
        NavChrome.LCARS_SPLIT_FRAME,
        NavChrome.TOP_PIVOT,
        NavChrome.LEFT_RAIL,
        NavChrome.BOTTOM_EDITORIAL,
        NavChrome.ORBITAL_HUD,
        NavChrome.COMPACT_DOCK,
        NavChrome.PIP_BOY,
        NavChrome.STARGATE_COMMAND,
        NavChrome.LIQUID_GLASS,
        NavChrome.M3_EXPRESSIVE,
        NavChrome.WIN95_CLASSIC,
        NavChrome.FRUTIGER_AERO,
        NavChrome.PSP_XMB,
        NavChrome.MAC_AQUA,
        NavChrome.SWISS_GRID,
        NavChrome.BRUTALIST,
        NavChrome.SKEUOMORPH,
        -> false
    }
}

/**
 * Resolves whether the Polished bottom-dock shell should lift [MoreScreen] subscreen
 * navigation into its top app bar instead of letting [MoreScreen] render an inline header.
 *
 * When [ShellCompactHeightPolicy.mergeHeaderIntoRail] is true (wide compact-height viewports
 * such as landscape phones), the shell omits its top bar in favor of compact rail actions, so
 * shell hosting must be disabled to keep the inline More back button, title, and return chip
 * visible.
 */
internal fun shouldHostMoreHeaderInShell(
    effectiveNavChrome: NavChrome,
    isDesktopShellActive: Boolean,
    zenMode: Boolean,
    compactPolicy: ShellCompactHeightPolicy,
): Boolean = effectiveNavChrome == NavChrome.BOTTOM_DOCK &&
    !isDesktopShellActive &&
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
 * Lightweight HUD telemetry snapshot passed through [ShellChromeState] for shells that display
 * compact live status readouts (such as the Cyberpunk wide navigation rail).
 */
internal data class ShellTelemetrySummary(
    val fps: Int? = null,
    val simStatus: String? = null,
    val regionName: String? = null,
    val regionMaturity: String? = null,
    val connectionState: ConnectionState = ConnectionState.DISCONNECTED,
)

/**
 * Formatted monospace telemetry strings for [CyberpunkShell]'s wide HUD rail.
 */
internal data class CyberpunkRailTelemetryDisplay(
    val fpsLabel: String,
    val statusLabel: String,
    val regionLabel: String,
    val isHealthy: Boolean,
    val isDegraded: Boolean,
)

/**
 * Maps connection state and live [SimTelemetry] into a compact, single-line HUD status token.
 */
internal fun resolveShellSimStatus(
    connectionState: ConnectionState,
    simTelemetry: SimTelemetry,
): String = when (connectionState) {
    ConnectionState.DISCONNECTED, ConnectionState.LOGGING_OUT -> "OFFLINE"

    ConnectionState.CONNECTING -> "SYNC"

    ConnectionState.RECONNECTING -> "RETRY"

    ConnectionState.CONNECTED -> {
        if (!simTelemetry.hasLiveSample) {
            "ONLINE"
        } else {
            val simFps = simTelemetry.simFps
            val dilation = simTelemetry.timeDilation
            when {
                (simFps != null && simFps < 20f) || (dilation != null && dilation < 0.50f) -> "SIM LAG"
                (simFps != null && simFps >= 35f) && (dilation == null || dilation >= 0.85f) -> "SIM OK"
                simFps != null || dilation != null -> "SIM WARN"
                else -> "ONLINE"
            }
        }
    }
}

/**
 * Formats an optional [ShellTelemetrySummary] for the narrow Cyberpunk HUD rail with graceful
 * `"—"` / `"OFFLINE"` fallbacks when disconnected or when render stats are unavailable.
 */
internal fun formatCyberpunkRailTelemetry(
    telemetry: ShellTelemetrySummary?,
): CyberpunkRailTelemetryDisplay {
    val connectionState = telemetry?.connectionState ?: ConnectionState.DISCONNECTED
    val isConnected = connectionState == ConnectionState.CONNECTED
    val fpsValue = telemetry?.fps?.takeIf { it > 0 && isConnected }
    val fpsLabel = if (fpsValue != null) "FPS $fpsValue" else "FPS —"
    val explicitStatus = telemetry?.simStatus?.trim()?.takeIf { it.isNotEmpty() }?.uppercase()
    val statusLabel = explicitStatus ?: when (connectionState) {
        ConnectionState.DISCONNECTED, ConnectionState.LOGGING_OUT -> "OFFLINE"
        ConnectionState.CONNECTING -> "SYNC"
        ConnectionState.RECONNECTING -> "RETRY"
        ConnectionState.CONNECTED -> "ONLINE"
    }
    val regionLabel = telemetry?.regionName
        ?.trim()
        ?.takeIf { it.isNotEmpty() && isConnected }
        ?.uppercase()
        ?: "—"
    val isHealthy = isConnected && (statusLabel == "SIM OK" || statusLabel == "ONLINE")
    val isDegraded = !isConnected || statusLabel == "SIM LAG" || statusLabel == "OFFLINE" || statusLabel == "RETRY"
    return CyberpunkRailTelemetryDisplay(
        fpsLabel = fpsLabel,
        statusLabel = statusLabel,
        regionLabel = regionLabel,
        isHealthy = isHealthy,
        isDegraded = isDegraded,
    )
}

@StringRes
private fun resolveCyberpunkRailTelemetryStatusRes(statusToken: String): Int? = when (statusToken) {
    "SIM OK" -> R.string.shell_cyberpunk_telemetry_status_sim_ok
    "SIM WARN" -> R.string.shell_cyberpunk_telemetry_status_sim_warn
    "SIM LAG" -> R.string.shell_cyberpunk_telemetry_status_sim_lag
    "ONLINE" -> R.string.shell_cyberpunk_telemetry_status_online
    "SYNC" -> R.string.shell_cyberpunk_telemetry_status_sync
    "RETRY" -> R.string.shell_cyberpunk_telemetry_status_retry
    "OFFLINE" -> R.string.shell_cyberpunk_telemetry_status_offline
    else -> null
}

private fun resolveCyberpunkRailTelemetryStatusToken(
    telemetry: ShellTelemetrySummary?,
): String {
    val connectionState = telemetry?.connectionState ?: ConnectionState.DISCONNECTED
    val explicitStatus = telemetry?.simStatus
        ?.trim()
        ?.takeIf { it.isNotEmpty() && it != "—" }
        ?.uppercase()
    return explicitStatus ?: when (connectionState) {
        ConnectionState.DISCONNECTED, ConnectionState.LOGGING_OUT -> "OFFLINE"
        ConnectionState.CONNECTING -> "SYNC"
        ConnectionState.RECONNECTING -> "RETRY"
        ConnectionState.CONNECTED -> "ONLINE"
    }
}

/**
 * Formats an optional [ShellTelemetrySummary] into a localized plain-language accessibility summary
 * for [CyberpunkRailTelemetryStrip] without raw em-dash placeholders or bare status tokens.
 */
internal fun formatCyberpunkRailTelemetryAccessibility(
    resources: Resources,
    telemetry: ShellTelemetrySummary?,
): String {
    val connectionState = telemetry?.connectionState ?: ConnectionState.DISCONNECTED
    val isConnected = connectionState == ConnectionState.CONNECTED
    val unavailable = resources.getString(R.string.shell_cyberpunk_telemetry_unavailable)
    val fpsValue = telemetry?.fps?.takeIf { it > 0 && isConnected }
    val spokenFps = if (fpsValue != null) {
        resources.getString(R.string.shell_cyberpunk_telemetry_fps_value, fpsValue)
    } else {
        unavailable
    }
    val statusToken = resolveCyberpunkRailTelemetryStatusToken(telemetry)
    val spokenStatus = resolveCyberpunkRailTelemetryStatusRes(statusToken)
        ?.let(resources::getString)
        ?: statusToken
    val spokenRegion = telemetry?.regionName
        ?.trim()
        ?.takeIf { it.isNotEmpty() && it != "—" && isConnected }
        ?: unavailable
    return resources.getString(
        R.string.shell_cyberpunk_telemetry_summary_cd,
        spokenFps,
        spokenStatus,
        spokenRegion,
    )
}

/**
 * Composable wrapper around [formatCyberpunkRailTelemetryAccessibility] using localized string
 * resources so [CyberpunkRailTelemetryStrip] recomposes automatically on locale changes.
 */
@Composable
internal fun formatCyberpunkRailTelemetryContentDescription(
    telemetry: ShellTelemetrySummary?,
): String {
    val connectionState = telemetry?.connectionState ?: ConnectionState.DISCONNECTED
    val isConnected = connectionState == ConnectionState.CONNECTED
    val unavailable = stringResource(R.string.shell_cyberpunk_telemetry_unavailable)
    val fpsValue = telemetry?.fps?.takeIf { it > 0 && isConnected }
    val spokenFps = if (fpsValue != null) {
        stringResource(R.string.shell_cyberpunk_telemetry_fps_value, fpsValue)
    } else {
        unavailable
    }
    val statusToken = resolveCyberpunkRailTelemetryStatusToken(telemetry)
    val statusRes = resolveCyberpunkRailTelemetryStatusRes(statusToken)
    val spokenStatus = if (statusRes != null) stringResource(statusRes) else statusToken
    val spokenRegion = telemetry?.regionName
        ?.trim()
        ?.takeIf { it.isNotEmpty() && it != "—" && isConnected }
        ?: unavailable
    return stringResource(
        R.string.shell_cyberpunk_telemetry_summary_cd,
        spokenFps,
        spokenStatus,
        spokenRegion,
    )
}

/**
 * Observes lightweight, distinct-filtered HUD telemetry (integer FPS, coarse sim/connection
 * status, and region name) only when [enabled] is true so high-frequency render stats never
 * trigger unnecessary recompositions on non-Cyberpunk shells or narrow viewports.
 */
@Composable
internal fun rememberShellTelemetrySummary(
    host: ViewerHost,
    session: ViewerSession,
    hideLocation: Boolean,
    enabled: Boolean,
): ShellTelemetrySummary? {
    if (!enabled) return null
    val telemetryFlow = remember(host, session, hideLocation) {
        combine(
            host.latestWorldStats
                .map { stats -> stats.fps.takeIf { it > 0 } }
                .distinctUntilChanged(),
            session.state,
            session.simTelemetry
                .map { sim ->
                    Triple(
                        sim.hasLiveSample,
                        sim.simFps?.roundToInt(),
                        sim.timeDilation?.let { (it * 20f).roundToInt() },
                    )
                }
                .distinctUntilChanged(),
            session.region
                .map { region ->
                    if (hideLocation) {
                        null to null
                    } else {
                        val name = region?.name?.takeIf(String::isNotBlank)
                        val maturity = when (MapTiles.ratingKind(region?.access)) {
                            RegionRatingKind.GENERAL -> "G"
                            RegionRatingKind.MODERATE -> "M"
                            RegionRatingKind.ADULT -> "A"
                            else -> null
                        }
                        name to maturity
                    }
                }
                .distinctUntilChanged(),
        ) { fps, connectionState, _, regionPair ->
            val simStatus = resolveShellSimStatus(
                connectionState = connectionState,
                simTelemetry = session.simTelemetry.value,
            )
            ShellTelemetrySummary(
                fps = fps,
                simStatus = simStatus,
                regionName = regionPair.first,
                regionMaturity = regionPair.second,
                connectionState = connectionState,
            )
        }.distinctUntilChanged()
    }
    val initialSnapshot = remember(host, session, hideLocation) {
        val currentState = session.state.value
        val currentRegion = session.region.value
        val initialMaturity = if (hideLocation) {
            null
        } else {
            when (MapTiles.ratingKind(currentRegion?.access)) {
                RegionRatingKind.GENERAL -> "G"
                RegionRatingKind.MODERATE -> "M"
                RegionRatingKind.ADULT -> "A"
                else -> null
            }
        }
        ShellTelemetrySummary(
            fps = host.latestWorldStats.value.fps.takeIf { it > 0 },
            simStatus = resolveShellSimStatus(currentState, session.simTelemetry.value),
            regionName = if (hideLocation) null else currentRegion?.name?.takeIf(String::isNotBlank),
            regionMaturity = initialMaturity,
            connectionState = currentState,
        )
    }
    val summary by telemetryFlow.collectAsStateWithLifecycle(initialValue = initialSnapshot)
    return summary
}

/**
 * Active More subscreen header metadata lifted into shells that host subscreen navigation
 * inside their top app bar (such as [PolishedGlassShell]).
 */
@Immutable
internal data class ShellSubscreenHeader(
    val title: String,
    val onBack: () -> Unit,
    val returnToTabLabel: String? = null,
    val onReturnToTab: (() -> Unit)? = null,
)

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
    val dockedDestination: NavDestination? = null,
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
) {
    val isDesktopMode: Boolean
        get() = isWide && splitMode == SplitCockpitMode.DESKTOP_FLOATERS && desktopChrome.enabled
    val isUltraCompact: Boolean
        get() = isUltraCompactWidth || isCompactHeight

    fun badgeCount(destination: NavDestination): Int = (destinationBadges[destination] ?: 0).coerceAtLeast(0)
    fun isDestinationActive(destination: NavDestination): Boolean = selectedDestination == destination || dockedDestination == destination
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
)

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

/**
 * Formats an unread badge count as `"1"`..`"99"` or `"99+"`, returning `null` for `<= 0`.
 */
internal fun formatShellBadgeCount(count: Int): String? = when {
    count <= 0 -> null
    count > 99 -> "99+"
    else -> count.toString()
}

/**
 * Casing transform for localized primary navigation tab labels.
 */
internal enum class ShellTabLabelCasing {
    DEFAULT,
    UPPERCASE,
    LOWERCASE,
}

/**
 * Returns `true` when this [LayoutPack] uses monospace or Terminal compact navigation labels that
 * require abbreviated compact tab labels up to [SHELL_COMPACT_MONOSPACE_SHORT_LABEL_WIDTH_THRESHOLD].
 */
internal fun LayoutPack.usesMonospaceCompactNavLabels(): Boolean = navChrome == NavChrome.BOTTOM_TERMINAL ||
    bodyFontFamily == PackFontRegistry.JETBRAINS_MONO ||
    bodyFontFamily == PackFontRegistry.SHARE_TECH_MONO ||
    bodyFontFamily == PackFontRegistry.MONOSPACE

/**
 * Returns `true` when a compact bottom bar tab should render its abbreviated
 * [NavDestination.compactShortLabelRes] instead of full [NavDestination.labelRes]:
 * non-scrollable compact bars below `400.dp` (or below `480.dp` for monospace/Terminal bars),
 * never wide rails or scrollable bars.
 */
internal fun shouldUseCompactShortTabLabel(
    windowWidthDp: Dp,
    isScrollable: Boolean,
    useRailLabel: Boolean = false,
    useMonospaceShortLabelThreshold: Boolean = false,
): Boolean {
    if (useRailLabel || isScrollable) return false
    val threshold = if (useMonospaceShortLabelThreshold) {
        SHELL_COMPACT_MONOSPACE_SHORT_LABEL_WIDTH_THRESHOLD
    } else {
        SHELL_COMPACT_NARROW_WIDTH_THRESHOLD
    }
    return windowWidthDp < threshold
}

/**
 * Measures the non-scrollable compact tab labels for [items] against the equal-weight slot text
 * budget and returns `true` when any tab would still visually overflow (for example at elevated
 * font scales or in unshortened locales), allowing [AdaptiveCompactNavBar] to fall back to
 * horizontal scrolling with full unclipped labels.
 */
@Composable
internal fun rememberCompactNavBarNeedsOverflowScroll(
    items: List<NavDestination>,
    labelStyle: TextStyle,
    casing: ShellTabLabelCasing,
    barHorizontalPadding: Dp,
    interTabSpacing: Dp,
    tabHorizontalPadding: Dp,
    activePrefix: String = "",
    availableWidthDp: Dp = LocalCompactNavBarAvailableWidth.current ?: rememberCompactNavBarAvailableWidthDp(),
    useMonospaceShortLabelThreshold: Boolean = LocalLinkpointLayout.current.usesMonospaceCompactNavLabels(),
): Boolean {
    if (items.isEmpty() || availableWidthDp <= 0.dp) return false
    val density = LocalDensity.current
    val slotWidthDp = (availableWidthDp - barHorizontalPadding * 2 - interTabSpacing * (items.size - 1)) / items.size
    val textBudgetPx = with(density) { (slotWidthDp - tabHorizontalPadding * 2).coerceAtLeast(0.dp).toPx() }
    val useCompactShortLabel = shouldUseCompactShortTabLabel(
        windowWidthDp = availableWidthDp,
        isScrollable = false,
        useRailLabel = false,
        useMonospaceShortLabelThreshold = useMonospaceShortLabelThreshold,
    )
    val labels = items.map { dest ->
        val raw = stringResource(
            resolveTabLabelRes(
                destination = dest,
                useRailLabel = false,
                useCompactShortLabel = useCompactShortLabel,
            ),
        )
        when (casing) {
            ShellTabLabelCasing.DEFAULT -> raw
            ShellTabLabelCasing.UPPERCASE -> raw.uppercase()
            ShellTabLabelCasing.LOWERCASE -> raw.lowercase()
        }
    }
    val textMeasurer = rememberTextMeasurer()
    return remember(labels, labelStyle, activePrefix, textBudgetPx, textMeasurer) {
        val prefixWidthPx = if (activePrefix.isNotEmpty()) {
            textMeasurer.measure(
                text = activePrefix,
                style = labelStyle,
                maxLines = 1,
                softWrap = false,
            ).size.width
        } else {
            0
        }
        labels.any { label ->
            val labelWidthPx = textMeasurer.measure(
                text = label,
                style = labelStyle,
                maxLines = 1,
                softWrap = false,
            ).size.width
            prefixWidthPx + labelWidthPx > textBudgetPx
        }
    }
}

/**
 * Resolves the localized string resource for a [NavDestination] tab label.
 */
internal fun resolveTabLabelRes(
    destination: NavDestination,
    useRailLabel: Boolean = false,
    useCompactShortLabel: Boolean = false,
): Int = when {
    useRailLabel -> destination.railLabelRes
    useCompactShortLabel -> destination.compactShortLabelRes
    else -> destination.labelRes
}

/**
 * Preserves the full localized destination name ([NavDestination.labelRes]) in TalkBack semantics
 * whenever a narrow non-scrollable compact tab displays an abbreviated [NavDestination.compactShortLabelRes].
 */
@Composable
internal fun Modifier.compactTabFullLabelSemantics(
    destination: NavDestination,
    isScrollable: Boolean = LocalCompactNavBarScrollable.current ?: rememberShouldScrollCompactNavBar(),
    useMonospaceShortLabelThreshold: Boolean = LocalLinkpointLayout.current.usesMonospaceCompactNavLabels(),
): Modifier {
    val windowWidthDp = LocalCompactNavBarAvailableWidth.current ?: rememberCompactNavBarAvailableWidthDp()
    if (destination.compactShortLabelRes == destination.labelRes ||
        !shouldUseCompactShortTabLabel(
            windowWidthDp = windowWidthDp,
            isScrollable = isScrollable,
            useMonospaceShortLabelThreshold = useMonospaceShortLabelThreshold,
        )
    ) {
        return this
    }
    val shortLabel = stringResource(destination.compactShortLabelRes)
    val fullLabel = stringResource(destination.labelRes)
    if (shortLabel.equals(fullLabel, ignoreCase = true)) {
        return this
    }
    return semantics { contentDescription = fullLabel }
}

/**
 * Returns true when [destination]'s [NavDestination.railLabelRes] is an abbreviated or symbolic
 * form of [NavDestination.labelRes] (such as `Inv`, `Muted`, or `L$`) that needs the full
 * localized name attached for TalkBack, as opposed to longer or distinct rail labels such as
 * `3D World` or `Friends`.
 */
internal fun hasAbbreviatedRailLabel(destination: NavDestination): Boolean = when (destination) {
    NavDestination.INVENTORY,
    NavDestination.MUTE_LIST,
    NavDestination.TRANSACTIONS,
    -> destination.railLabelRes != destination.labelRes

    else -> false
}

/**
 * Preserves the full localized destination name ([NavDestination.labelRes]) in TalkBack semantics
 * whenever a navigation rail tab displays an abbreviated [NavDestination.railLabelRes], while
 * leaving non-abbreviated rail labels (`3D World`, `Friends`) and child badge semantics intact.
 */
@Composable
internal fun Modifier.railTabFullLabelSemantics(
    destination: NavDestination,
): Modifier {
    if (!hasAbbreviatedRailLabel(destination)) {
        return this
    }
    val railLabel = stringResource(destination.railLabelRes)
    val fullLabel = stringResource(destination.labelRes)
    if (railLabel.equals(fullLabel, ignoreCase = true)) {
        return this
    }
    return semantics { contentDescription = fullLabel }
}

/**
 * Resolves a [NavDestination]'s localized label from `strings_shell.xml` and applies [casing].
 *
 * Non-scrollable narrow compact bars (`< 400.dp`, or `< 480.dp` for monospace/Terminal bars)
 * resolve [NavDestination.compactShortLabelRes] while preserving full [NavDestination.labelRes]
 * in TalkBack semantics and in scrollable or wide-rail layouts.
 */
@Composable
internal fun localizedTabLabel(
    destination: NavDestination,
    casing: ShellTabLabelCasing = ShellTabLabelCasing.DEFAULT,
    useRailLabel: Boolean = false,
    useMonospaceShortLabelThreshold: Boolean = LocalLinkpointLayout.current.usesMonospaceCompactNavLabels(),
): String {
    val windowWidthDp = LocalCompactNavBarAvailableWidth.current ?: rememberCompactNavBarAvailableWidthDp()
    val isScrollable = LocalCompactNavBarScrollable.current ?: rememberShouldScrollCompactNavBar()
    val useCompactShortLabel = shouldUseCompactShortTabLabel(
        windowWidthDp = windowWidthDp,
        isScrollable = isScrollable,
        useRailLabel = useRailLabel,
        useMonospaceShortLabelThreshold = useMonospaceShortLabelThreshold,
    )
    val raw = stringResource(
        resolveTabLabelRes(
            destination = destination,
            useRailLabel = useRailLabel,
            useCompactShortLabel = useCompactShortLabel,
        ),
    )
    return when (casing) {
        ShellTabLabelCasing.DEFAULT -> raw
        ShellTabLabelCasing.UPPERCASE -> raw.uppercase()
        ShellTabLabelCasing.LOWERCASE -> raw.lowercase()
    }
}

/** Resolved container and foreground colors for [ShellTabBadge]. */
@Immutable
internal data class ShellTabBadgeColors(
    val container: Color,
    val content: Color,
)

/**
 * Resolves WCAG-compliant container and content colors for [ShellTabBadge].
 *
 * Inactive badges keep `primaryContainer` / `onPrimaryContainer`. Active badges keep
 * `primary` / `onPrimary` when `primary` meets [ColorContrast.WCAG_AA_CHROME] (3.0:1) against
 * [activeTabContainerColor] (defaulting to `primaryContainer`). Otherwise, the badge container is
 * adjusted with [ColorContrast.ensureMinContrast] (falling back to `onPrimaryContainer` if needed)
 * and the badge text is chosen with [ColorContrast.bestOnColor] at [ColorContrast.WCAG_AA_TEXT]
 * (4.5:1).
 */
internal fun resolveShellTabBadgeColors(
    colorScheme: ColorScheme,
    active: Boolean,
    activeTabContainerColor: Color = colorScheme.primaryContainer,
): ShellTabBadgeColors {
    if (!active) {
        return ShellTabBadgeColors(
            container = colorScheme.primaryContainer,
            content = colorScheme.onPrimaryContainer,
        )
    }
    val tabContainer = if (activeTabContainerColor.isSpecified && activeTabContainerColor.alpha > 0f) {
        activeTabContainerColor
    } else {
        colorScheme.primaryContainer
    }
    if (ColorContrast.contrastRatio(colorScheme.primary, tabContainer) >= ColorContrast.WCAG_AA_CHROME) {
        return ShellTabBadgeColors(
            container = colorScheme.primary,
            content = ColorContrast.bestOnColor(
                container = colorScheme.primary,
                preferred = colorScheme.onPrimary,
                alternate = colorScheme.onPrimaryContainer,
                minRatio = ColorContrast.WCAG_AA_TEXT,
            ),
        )
    }
    val adjustedContainer = ColorContrast.ensureMinContrast(
        fg = colorScheme.primary,
        bg = tabContainer,
        minRatio = ColorContrast.WCAG_AA_CHROME,
    )
    val resolvedContainer = if (ColorContrast.contrastRatio(adjustedContainer, tabContainer) >= ColorContrast.WCAG_AA_CHROME) {
        adjustedContainer
    } else {
        colorScheme.onPrimaryContainer
    }
    val resolvedContent = ColorContrast.bestOnColor(
        container = resolvedContainer,
        preferred = colorScheme.onPrimary,
        alternate = colorScheme.primaryContainer,
        minRatio = ColorContrast.WCAG_AA_TEXT,
    )
    return ShellTabBadgeColors(
        container = resolvedContainer,
        content = resolvedContent,
    )
}

/**
 * High-contrast unread count pill badge for primary navigation tabs across all 17 shells.
 * Uses [MaterialTheme.colorScheme] tokens exclusively and attaches localized unread count
 * semantics so TalkBack announces unread counts consistently with [NotificationBellButton].
 */
@Composable
internal fun ShellTabBadge(
    count: Int,
    destination: NavDestination,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    activeTabContainerColor: Color = Color.Unspecified,
    testTag: String = "nav_tab_badge_${destination.testTagKey}",
) {
    val label = formatShellBadgeCount(count) ?: return
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val unreadSemantics = pluralStringResource(R.plurals.shell_tab_unread_count, count, count)
    val badgeColors = resolveShellTabBadgeColors(
        colorScheme = cs,
        active = active,
        activeTabContainerColor = activeTabContainerColor,
    )

    ThemedSurface(
        shape = look.badgeShape,
        containerColor = badgeColors.container,
        contentColor = badgeColors.content,
        modifier = modifier
            .defaultMinSize(minWidth = 16.dp, minHeight = 16.dp)
            .testTag(testTag)
            .clearAndSetSemantics { contentDescription = unreadSemantics },
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private val SHELL_TAB_BADGE_MIN_HEIGHT: Dp = 16.dp
private val SHELL_TAB_BADGE_BASE_TOP_CLEARANCE: Dp = 5.dp
private val SHELL_TAB_BADGE_END_CLEARANCE: Dp = 8.dp

/**
 * Reserved clearance inside [ShellBadgedTabIcon] so [ShellTabBadge] stays within the icon container
 * and clipped [ShellTabSurface] boundaries without relying on unguarded negative offsets.
 */
@Immutable
internal data class ShellTabBadgeClearance(
    val top: Dp,
    val end: Dp,
)

/**
 * Computes reserved top and end clearance for [ShellTabBadge], scaling top clearance with effective
 * [fontScale] as the badge grows taller than its `16.dp` minimum height.
 */
internal fun resolveShellTabBadgeClearance(
    fontScale: Float = 1f,
): ShellTabBadgeClearance {
    val safeFontScale = if (fontScale.isFinite()) fontScale.coerceAtLeast(1f) else 1f
    val badgeHeightGrowth = (SHELL_TAB_BADGE_MIN_HEIGHT * (safeFontScale - 1f)).coerceAtLeast(0.dp)
    return ShellTabBadgeClearance(
        top = SHELL_TAB_BADGE_BASE_TOP_CLEARANCE + badgeHeightGrowth * 0.5f,
        end = SHELL_TAB_BADGE_END_CLEARANCE,
    )
}

/**
 * Renders a primary navigation tab icon with an optional top-end [ShellTabBadge] overlay.
 *
 * When [badgeCount] is positive, top and end clearance is reserved inside the container so the
 * badge remains inside clipped [ShellTabSurface] boundaries across default and enlarged font scales.
 */
@Composable
internal fun ShellBadgedTabIcon(
    destination: NavDestination,
    badgeCount: Int,
    tint: Color,
    modifier: Modifier = Modifier,
    iconSize: Dp = 20.dp,
    active: Boolean = false,
    activeTabContainerColor: Color = Color.Unspecified,
) {
    val showBadge = badgeCount > 0
    val clearance = if (showBadge) {
        resolveShellTabBadgeClearance(currentEffectiveFontScale())
    } else {
        null
    }
    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = destination.icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier
                .then(
                    if (clearance != null) {
                        Modifier.padding(top = clearance.top, end = clearance.end)
                    } else {
                        Modifier
                    },
                )
                .size(iconSize),
        )
        if (showBadge) {
            ShellTabBadge(
                count = badgeCount,
                destination = destination,
                active = active,
                activeTabContainerColor = activeTabContainerColor,
                modifier = Modifier.align(Alignment.TopEnd),
            )
        }
    }
}

/**
 * Combined non-IME safe-area [WindowInsets] covering system bars (status & navigation),
 * display cutouts (notches, punch-holes, waterfalls), and desktop/freeform window caption bars.
 *
 * Intentionally omits [WindowInsets.ime] so persistent chrome (top bars, navigation rails, and
 * `Scaffold` outer frames) remains anchored while [keyboardSafeScaffoldBody] or explicit
 * `.imePadding()` lifts text inputs above the soft keyboard.
 */
@Composable
internal fun safeAreaChromeInsets(): WindowInsets = WindowInsets.systemBars
    .union(WindowInsets.displayCutout)
    .union(WindowInsets.captionBar)

/**
 * Bottom-and-horizontal [WindowInsets] for snackbar hosts, unioning system navigation bars,
 * display cutouts, and the soft keyboard ([WindowInsets.ime]) so transient feedback stays clear
 * of gesture handles, 3-button navigation bars, side cutouts, and an open keyboard.
 */
@Composable
fun safeSnackbarInsets(): WindowInsets = WindowInsets.navigationBars
    .union(WindowInsets.displayCutout)
    .union(WindowInsets.ime)
    .only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)

/**
 * Pads and consumes safe-area chrome insets (system bars, display cutouts, and desktop caption
 * bars) along the specified [sides]. Uses [WindowInsetsSides.Start]/[WindowInsetsSides.End]
 * rather than hardcoded left/right edges so RTL layouts mirror automatically.
 */
@Composable
internal fun Modifier.safeAreaChromePadding(sides: WindowInsetsSides): Modifier {
    val insets = safeAreaChromeInsets().only(sides)
    return this
        .windowInsetsPadding(insets)
        .consumeWindowInsets(insets)
}

/**
 * Pads and consumes all four edges of [safeAreaChromeInsets] (system bars, display cutouts,
 * and desktop caption bars) without IME insets so drawers, overlays, and full-screen dialogs
 * stay clear of cutouts and window title bars while pairing cleanly with `.imePadding()`.
 */
@Composable
internal fun Modifier.safeAreaChromePadding(): Modifier {
    val insets = safeAreaChromeInsets()
    return this
        .windowInsetsPadding(insets)
        .consumeWindowInsets(insets)
}

/**
 * Top-bar safe-area inset modifier covering top and horizontal edges
 * (status bar, desktop caption bar, and top/side display cutouts).
 */
@Composable
internal fun Modifier.safeTopBarPadding(): Modifier = safeAreaChromePadding(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)

/**
 * Navigation-rail safe-area inset modifier covering start and vertical edges
 * (status bar, desktop caption bar, navigation bar, and start/top/bottom display cutouts).
 */
@Composable
internal fun Modifier.safeStartRailPadding(): Modifier = safeAreaChromePadding(WindowInsetsSides.Start + WindowInsetsSides.Vertical)

/**
 * Bottom-bar safe-area inset modifier covering bottom and horizontal edges
 * (navigation bar and bottom/side display cutouts).
 */
@Composable
internal fun Modifier.safeBottomBarPadding(): Modifier = safeAreaChromePadding(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)

/**
 * Bottom-bar safe-area inset modifier for BOOK-posture leading-pane chrome, covering only the
 * bottom and logical start edges so clamped bars sit cleanly against the leading pane's outer
 * edge without adding trailing-edge insets beside the vertical hinge.
 */
@Composable
internal fun Modifier.safeBookLeadingBottomBarPadding(): Modifier = safeAreaChromePadding(WindowInsetsSides.Bottom + WindowInsetsSides.Start)

/**
 * Bottom-bar and IME safe-area inset modifier covering bottom and horizontal edges
 * (navigation bar, bottom/side display cutouts, and the soft keyboard).
 *
 * Unions [safeAreaChromeInsets] and [WindowInsets.ime] before padding and consuming the combined
 * inset once so navigation bar padding and keyboard padding never stack.
 */
@Composable
internal fun Modifier.safeBottomBarOrImePadding(): Modifier {
    val insets = safeAreaChromeInsets()
        .union(WindowInsets.ime)
        .only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)
    return this
        .windowInsetsPadding(insets)
        .consumeWindowInsets(insets)
}

internal data class DecoratedChromeSurfaceStyle(
    val containerColor: Color,
    val tonalElevation: Dp,
    val shadowElevation: Dp,
    val usesShaderBackdrop: Boolean,
)

internal fun resolveDecoratedChromeSurfaceStyle(
    pack: LayoutPack,
    color: Color,
    tonalElevation: Dp,
    shadowElevation: Dp,
    applySurfaceTreatment: Boolean,
    glassEnabled: Boolean = true,
): DecoratedChromeSurfaceStyle {
    val usesShaderBackdrop = applySurfaceTreatment && chromeSurfaceUsesShaderBackdrop(pack, glassEnabled = glassEnabled)
    val effectiveColor = if (applySurfaceTreatment) {
        resolveChromeSurfaceContainerColor(
            pack = pack,
            fallbackContainerColor = color,
            glassEnabled = glassEnabled,
        )
    } else {
        color
    }
    return DecoratedChromeSurfaceStyle(
        containerColor = effectiveColor,
        tonalElevation = if (usesShaderBackdrop) 0.dp else tonalElevation,
        shadowElevation = if (usesShaderBackdrop) 0.dp else shadowElevation,
        usesShaderBackdrop = usesShaderBackdrop,
    )
}

@Composable
private fun DecoratedChromeSurface(
    color: Color,
    contentColor: Color,
    shape: Shape,
    border: BorderStroke?,
    tonalElevation: Dp,
    shadowElevation: Dp,
    applySurfaceTreatment: Boolean,
    glassAlpha: Float,
    modifier: Modifier = Modifier,
    cornerRadius: Dp? = null,
    bottomCornerRadius: Dp? = null,
    content: @Composable () -> Unit,
) {
    val pack = LocalLinkpointLayout.current
    val cs = MaterialTheme.colorScheme
    val glassEnabled = LocalGlassEffectsEnabled.current
    val isRectangularEdgeChrome = shape == RectangleShape
    val resolvedCornerRadius = if (isRectangularEdgeChrome) 0.dp else cornerRadius
    val surfaceStyle = resolveDecoratedChromeSurfaceStyle(
        pack = pack,
        color = color,
        tonalElevation = tonalElevation,
        shadowElevation = shadowElevation,
        applySurfaceTreatment = applySurfaceTreatment,
        glassEnabled = glassEnabled,
    )
    val effectiveBottomCornerRadius = when {
        isRectangularEdgeChrome -> 0.dp
        bottomCornerRadius != null -> bottomCornerRadius
        resolveSheetShaderBottomCornerRadius(pack = pack, shape = shape) == 0.dp -> 0.dp
        else -> null
    }
    val resolvedCornerRadii = when {
        isRectangularEdgeChrome -> SurfaceCornerRadii.Zero

        cornerRadius == null && bottomCornerRadius == null && shape is CornerBasedShape ->
            resolveSheetShaderCornerRadii(pack = pack, shape = shape)

        else -> null
    }
    val decoratedModifier = modifier.then(
        if (applySurfaceTreatment) {
            Modifier
                .then(if (surfaceStyle.usesShaderBackdrop) Modifier.clip(shape) else Modifier)
                .rememberThemedChromeSurfaceDecoration(
                    pack = pack,
                    accentColor = cs.primary,
                    colorScheme = cs,
                    glassAlpha = glassAlpha,
                    cornerRadius = resolvedCornerRadius,
                    bottomCornerRadius = effectiveBottomCornerRadius,
                    drawRim = border == null && !isRectangularEdgeChrome,
                    glassEnabled = glassEnabled,
                    cornerRadii = resolvedCornerRadii,
                )
        } else {
            Modifier
        },
    )
    ThemedSurface(
        containerColor = surfaceStyle.containerColor,
        contentColor = contentColor,
        shape = shape,
        border = border,
        useDefaultBorder = false,
        tonalElevation = surfaceStyle.tonalElevation,
        shadowElevation = surfaceStyle.shadowElevation,
        applySurfaceTreatment = false,
        allowSurfaceTreatment = false,
        allowNeutralCardFillNormalization = false,
        modifier = decoratedModifier,
    ) {
        FrostedBackdropScope(
            active = surfaceStyle.usesShaderBackdrop &&
                LookResolver.surfaceTreatmentFor(pack) == SurfaceTreatment.FROSTED,
            containerTint = cs.surfaceContainerHigh,
            rawContentColor = contentColor,
            glassAlpha = glassAlpha,
            refractionStrength = 0.95f,
            content = content,
        )
    }
}

/**
 * Resolves the outer [BorderStroke] for [ShellBottomBarContainer], omitting [chromeBorder] when
 * [topDividerStyle] is [ThemedDividerStyle.DOUBLE_EDITORIAL] so the double editorial hairline rule
 * owns the top separation without stacking a third outer border line.
 */
internal fun resolveShellBottomBarBorder(
    chromeBorder: BorderStroke?,
    topDividerStyle: ThemedDividerStyle? = null,
): BorderStroke? = if (topDividerStyle == ThemedDividerStyle.DOUBLE_EDITORIAL) null else chromeBorder

/**
 * Shared edge-to-edge bottom-bar container for Linkpoint layout shells.
 *
 * Draws the outer chrome background, shape, border, and elevation continuously behind the system
 * navigation bar, then applies [safeBottomBarPadding] BEFORE enforcing `heightIn(min = minHeight)`
 * on the inner content column so gesture insets never shrink the interactive bar area.
 *
 * When [clampToBookLeadingPane] is enabled and [LocalWindowPosture] reports a BOOK foldable with
 * valid split geometry, the interactive container clamps to [rememberBookLeadingPaneWidthDp],
 * aligns to logical [Alignment.BottomStart], and applies [safeBookLeadingBottomBarPadding] so
 * navigation controls stay clear of the vertical hinge.
 */
@Composable
internal fun ShellBottomBarContainer(
    minHeight: Dp,
    color: Color,
    modifier: Modifier = Modifier,
    contentColor: Color = MaterialTheme.colorScheme.onSurface,
    containerModifier: Modifier = Modifier,
    shape: Shape = RectangleShape,
    border: BorderStroke? = null,
    topDividerStyle: ThemedDividerStyle? = null,
    tonalElevation: Dp = 0.dp,
    shadowElevation: Dp = 0.dp,
    applySystemBarPadding: Boolean = true,
    applySurfaceTreatment: Boolean = false,
    glassAlpha: Float = 0.82f,
    cornerRadius: Dp? = null,
    verticalArrangement: Arrangement.Vertical = Arrangement.Top,
    horizontalAlignment: Alignment.Horizontal = Alignment.Start,
    clampToBookLeadingPane: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val bookLeadingPaneWidthDp = if (clampToBookLeadingPane) {
        rememberBookLeadingPaneWidthDp(viewportWidthDp = rememberWindowWidthDp())
    } else {
        null
    }
    val surfaceContent: @Composable () -> Unit = {
        DecoratedChromeSurface(
            color = color,
            contentColor = contentColor,
            shape = shape,
            border = resolveShellBottomBarBorder(border, topDividerStyle),
            tonalElevation = tonalElevation,
            shadowElevation = shadowElevation,
            applySurfaceTreatment = applySurfaceTreatment,
            glassAlpha = glassAlpha,
            cornerRadius = cornerRadius,
            modifier = Modifier
                .then(
                    if (bookLeadingPaneWidthDp != null) {
                        Modifier.widthIn(max = bookLeadingPaneWidthDp)
                    } else {
                        Modifier
                    },
                )
                .fillMaxWidth()
                .then(containerModifier),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(
                        if (applySystemBarPadding) {
                            if (bookLeadingPaneWidthDp != null) {
                                Modifier.safeBookLeadingBottomBarPadding()
                            } else {
                                Modifier.safeBottomBarPadding()
                            }
                        } else {
                            Modifier
                        },
                    )
                    .heightIn(min = minHeight)
                    .then(modifier),
                verticalArrangement = verticalArrangement,
                horizontalAlignment = horizontalAlignment,
                content = content,
            )
        }
    }
    if (bookLeadingPaneWidthDp != null) {
        Box(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.BottomStart,
        ) {
            surfaceContent()
        }
    } else {
        surfaceContent()
    }
}

internal val SHELL_FIT_RAIL_DEFAULT_ITEM_HEIGHT = 52.dp
internal val SHELL_FIT_RAIL_DEFAULT_SUB_ITEM_HEIGHT = 48.dp
internal val SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT = 48.dp
internal val SHELL_FIT_RAIL_DENSE_MIN_HEIGHT = 30.dp
internal val SHELL_FIT_RAIL_MIN_GAP = 2.dp
internal val SHELL_FIT_RAIL_MIN_HEADER_HEIGHT = 28.dp
internal val SHELL_FIT_RAIL_SINGLE_LINE_TEXT_HEIGHT = 16.dp
internal val SHELL_RAIL_OVERFLOW_CONTROL_HEIGHT = 24.dp

/**
 * Fixed vertical chrome budget passed from wide-screen shells to [ScrollableShellRail] or
 * [DecoratedScrollableShellRail] so [computeFitRailMetrics] accounts for conditional merged
 * [ShellCompactRailHeaderSection] headers, dividers, uncounted `Column` spacing gaps, and optional
 * persistent header or wordmark chrome.
 */
@Immutable
internal data class ShellRailChromeBudget(
    val baseHeaderHeight: Dp,
    val minHeaderHeight: Dp,
    val extraFixedHeight: Dp,
)

private fun sanitizeShellRailBudgetDp(value: Dp): Dp = if (value.isSpecified && value.isFinite) value.coerceAtLeast(0.dp) else 0.dp

/**
 * Shared rail chrome budget resolver for wide-screen shells rendering a conditional
 * [ShellCompactRailHeaderSection] + [ThemedHorizontalDivider] and/or a persistent custom header
 * (such as [ShellStackedRailWordmark]).
 *
 * Negative, unspecified, or non-finite [Dp] inputs are clamped to `0.dp`, and non-finite or `< 1f`
 * [fontScale] values are clamped to `1f`.
 *
 * Because [computeFitRailMetrics] allocates at most 1 header slot (and therefore 1 header-to-item
 * gap), each additional fixed child rendered inside the rail `Column` when [mergeHeaderIntoRail]
 * is `true` adds 1 uncounted `Column` spacing gap to [ShellRailChromeBudget.extraFixedHeight]:
 * - With no persistent custom header and a merged divider (`hasMergedDivider = true`),
 *   `extraFixedHeight` includes `dividerThickness + baseGap`.
 * - With a persistent custom header and a merged divider, `extraFixedHeight` includes
 *   `dividerThickness + baseGap * 2`.
 */
internal fun resolveShellRailChromeBudget(
    baseGap: Dp,
    mergeHeaderIntoRail: Boolean,
    dividerThickness: Dp = 0.dp,
    hasMergedDivider: Boolean = true,
    customBaseHeaderHeight: Dp = 0.dp,
    customMinHeaderHeight: Dp = 0.dp,
    customMinHeaderFontScaledHeight: Dp = 0.dp,
    baseExtraFixedHeight: Dp = 0.dp,
    fontScale: Float = 1f,
): ShellRailChromeBudget {
    val safeGap = sanitizeShellRailBudgetDp(baseGap)
    val safeDivider = sanitizeShellRailBudgetDp(dividerThickness)
    val safeFontScale = if (fontScale.isFinite()) fontScale.coerceAtLeast(1f) else 1f
    val safeBaseExtraFixed = sanitizeShellRailBudgetDp(baseExtraFixedHeight)

    val safeCustomMinHeader = sanitizeShellRailBudgetDp(customMinHeaderHeight) +
        sanitizeShellRailBudgetDp(customMinHeaderFontScaledHeight) * safeFontScale
    val safeCustomBaseHeader = maxOf(
        sanitizeShellRailBudgetDp(customBaseHeaderHeight),
        safeCustomMinHeader,
    )
    val hasCustomHeader = safeCustomBaseHeader > 0.dp

    if (!mergeHeaderIntoRail) {
        return ShellRailChromeBudget(
            baseHeaderHeight = safeCustomBaseHeader,
            minHeaderHeight = if (hasCustomHeader) safeCustomMinHeader else SHELL_FIT_RAIL_MIN_HEADER_HEIGHT,
            extraFixedHeight = safeBaseExtraFixed,
        )
    }

    val uncountedGaps = (if (hasMergedDivider) 1 else 0) + (if (hasCustomHeader) 1 else 0)
    val mergedDividerHeight = if (hasMergedDivider) safeDivider else 0.dp
    return ShellRailChromeBudget(
        baseHeaderHeight = SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT + safeCustomBaseHeader,
        minHeaderHeight = SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT + safeCustomMinHeader,
        extraFixedHeight = safeBaseExtraFixed + mergedDividerHeight + safeGap * uncountedGaps,
    )
}

/**
 * Solved vertical layout budget for a wide-screen navigation rail produced by [computeFitRailMetrics].
 */
internal data class FitRailMetrics(
    val itemHeight: Dp,
    val subItemHeight: Dp,
    val headerHeight: Dp,
    val itemSpacing: Dp,
    val totalHeight: Dp,
    val requiresScroll: Boolean,
    val compressionPass: Int,
)

internal val ShellRailFitMetricsKey: SemanticsPropertyKey<FitRailMetrics> =
    SemanticsPropertyKey("ShellRailFitMetrics")

internal var SemanticsPropertyReceiver.shellRailFitMetrics: FitRailMetrics by ShellRailFitMetricsKey

/**
 * Pure four-pass vertical rail height solver modeled on `fitRailHeights` in `linkpoint-design`
 * (`docs/react/src/components/ConsoleFrame.jsx`).
 *
 * When total content height exceeds [availableHeight]:
 * - Pass 1 scales item and sub-item heights proportionally down to [primaryItemMinHeight] /
 *   [primarySubItemMinHeight].
 * - Pass 2 reduces inter-item gap down to [minGap] (`2.dp`).
 * - Pass 3 reduces header or arm height down to [minHeaderHeight] (`28.dp`) when present.
 * - Pass 4 scales item and sub-item heights down to [secondaryItemMinHeight] /
 *   [secondarySubItemMinHeight] and sets [FitRailMetrics.requiresScroll] if content still overflows.
 */
internal fun computeFitRailMetrics(
    availableHeight: Dp,
    itemCount: Int,
    subItemCount: Int = 0,
    baseItemHeight: Dp = SHELL_FIT_RAIL_DEFAULT_ITEM_HEIGHT,
    baseSubItemHeight: Dp = SHELL_FIT_RAIL_DEFAULT_SUB_ITEM_HEIGHT,
    baseHeaderHeight: Dp = 0.dp,
    baseGap: Dp = 4.dp,
    primaryItemMinHeight: Dp = SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT,
    primarySubItemMinHeight: Dp = 44.dp,
    minGap: Dp = SHELL_FIT_RAIL_MIN_GAP,
    minHeaderHeight: Dp = SHELL_FIT_RAIL_MIN_HEADER_HEIGHT,
    secondaryItemMinHeight: Dp = primaryItemMinHeight,
    secondarySubItemMinHeight: Dp = primarySubItemMinHeight,
    extraFixedHeight: Dp = 0.dp,
    pinnedPrimaryItemCount: Int = 0,
    fontScale: Float = 1f,
): FitRailMetrics {
    val safeItemCount = itemCount.coerceAtLeast(0)
    val safeSubCount = subItemCount.coerceAtLeast(0)
    val safePinnedCount = pinnedPrimaryItemCount.coerceIn(0, safeItemCount)
    val compressibleItemCount = safeItemCount - safePinnedCount
    val safeFontScale = if (fontScale.isFinite()) fontScale.coerceAtLeast(1f) else 1f
    val fontScaleDelta = safeFontScale - 1f
    val scaledFloorIncrement = if (fontScaleDelta > 0f) {
        kotlin.math.ceil((SHELL_FIT_RAIL_SINGLE_LINE_TEXT_HEIGHT.value * fontScaleDelta).toDouble()).toFloat().dp
    } else {
        0.dp
    }
    val rawBaseItem = baseItemHeight.coerceAtLeast(0.dp)
    val safeBaseItem = if (rawBaseItem > 0.dp && fontScaleDelta > 0f) {
        kotlin.math.ceil((rawBaseItem.value * safeFontScale).toDouble()).toFloat().dp
    } else {
        rawBaseItem
    }
    val rawBaseSub = if (safeSubCount > 0) baseSubItemHeight.coerceAtLeast(0.dp) else 0.dp
    val safeBaseSub = if (rawBaseSub > 0.dp && fontScaleDelta > 0f) {
        kotlin.math.ceil((rawBaseSub.value * safeFontScale).toDouble()).toFloat().dp
    } else {
        rawBaseSub
    }
    val safeBaseHeader = baseHeaderHeight.coerceAtLeast(0.dp)
    val safeBaseGap = baseGap.coerceAtLeast(0.dp)
    val safeExtraFixed = extraFixedHeight.coerceAtLeast(0.dp)

    val totalSlots = safeItemCount + safeSubCount + (if (safeBaseHeader > 0.dp) 1 else 0)
    val gapCount = (totalSlots - 1).coerceAtLeast(0)

    fun calcTotal(
        itemH: Dp,
        subH: Dp,
        headerH: Dp,
        gap: Dp,
        pinnedItemH: Dp = itemH,
    ): Dp = pinnedItemH * safePinnedCount +
        itemH * compressibleItemCount +
        subH * safeSubCount +
        headerH +
        gap * gapCount +
        safeExtraFixed

    var itemH = safeBaseItem
    var subH = safeBaseSub
    var headerH = safeBaseHeader
    var gap = safeBaseGap
    var total = calcTotal(itemH, subH, headerH, gap)

    if (!availableHeight.isSpecified || !availableHeight.isFinite || total <= availableHeight) {
        return FitRailMetrics(
            itemHeight = itemH,
            subItemHeight = subH,
            headerHeight = headerH,
            itemSpacing = gap,
            totalHeight = total,
            requiresScroll = false,
            compressionPass = 0,
        )
    }

    val targetHeight = availableHeight.coerceAtLeast(0.dp)

    // Pass 1: proportionally compress item & sub-item heights down to primary floors.
    val scaledPrimaryItemMin = primaryItemMinHeight.coerceAtLeast(0.dp).let {
        if (it > 0.dp) it + scaledFloorIncrement else 0.dp
    }
    val scaledPrimarySubMin = primarySubItemMinHeight.coerceAtLeast(0.dp).let {
        if (it > 0.dp) it + scaledFloorIncrement else 0.dp
    }
    val primaryItemFloor = minOf(safeBaseItem, scaledPrimaryItemMin)
    val primarySubFloor = if (safeSubCount > 0) minOf(safeBaseSub, scaledPrimarySubMin) else 0.dp
    val pass1Fixed = headerH + gap * gapCount + safeExtraFixed
    val pass1Budget = (targetHeight - pass1Fixed).coerceAtLeast(0.dp)
    val baseItemsTotal = safeBaseItem * safeItemCount + safeBaseSub * safeSubCount
    if (baseItemsTotal > 0.dp) {
        val scale = (pass1Budget.value / baseItemsTotal.value).coerceIn(0f, 1f)
        itemH = kotlin.math.floor((safeBaseItem * scale).value.toDouble()).toFloat().dp.coerceIn(primaryItemFloor, safeBaseItem)
        if (safeSubCount > 0) {
            subH = kotlin.math.floor((safeBaseSub * scale).value.toDouble()).toFloat().dp.coerceIn(primarySubFloor, safeBaseSub)
        }
    }
    total = calcTotal(itemH, subH, headerH, gap)
    if (total <= targetHeight) {
        return FitRailMetrics(
            itemHeight = itemH,
            subItemHeight = subH,
            headerHeight = headerH,
            itemSpacing = gap,
            totalHeight = total,
            requiresScroll = false,
            compressionPass = 1,
        )
    }

    // Pass 2: compress inter-item gap down to minGap (default 2.dp).
    val gapFloor = minOf(gap, minGap.coerceAtLeast(0.dp))
    if (gapCount > 0 && gap > gapFloor) {
        val excess = total - targetHeight
        val reductionPerGap = excess / gapCount
        gap = kotlin.math.floor((gap - reductionPerGap).value.toDouble()).toFloat().dp.coerceIn(gapFloor, gap)
        total = calcTotal(itemH, subH, headerH, gap)
    }
    if (total <= targetHeight) {
        return FitRailMetrics(
            itemHeight = itemH,
            subItemHeight = subH,
            headerHeight = headerH,
            itemSpacing = gap,
            totalHeight = total,
            requiresScroll = false,
            compressionPass = 2,
        )
    }

    // Pass 3: compress header / arm height down to minHeaderHeight (default 28.dp) when present.
    val headerFloor = minOf(headerH, minHeaderHeight.coerceAtLeast(0.dp))
    if (headerH > headerFloor) {
        val excess = total - targetHeight
        headerH = kotlin.math.floor((headerH - excess).value.toDouble()).toFloat().dp.coerceIn(headerFloor, headerH)
        total = calcTotal(itemH, subH, headerH, gap)
    }
    if (total <= targetHeight) {
        return FitRailMetrics(
            itemHeight = itemH,
            subItemHeight = subH,
            headerHeight = headerH,
            itemSpacing = gap,
            totalHeight = total,
            requiresScroll = false,
            compressionPass = 3,
        )
    }

    // Pass 4: proportionally compress non-pinned item & sub-item heights down to secondary minimum floors,
    // keeping pinned active primary items budgeted at their Pass 1-3 floor height.
    val pinnedItemH = itemH
    val scaledSecondaryItemMin = secondaryItemMinHeight.coerceAtLeast(0.dp).let {
        if (it > 0.dp) it + scaledFloorIncrement else 0.dp
    }
    val scaledSecondarySubMin = secondarySubItemMinHeight.coerceAtLeast(0.dp).let {
        if (it > 0.dp) it + scaledFloorIncrement else 0.dp
    }
    val secondaryItemFloor = minOf(itemH, scaledSecondaryItemMin)
    val secondarySubFloor = if (safeSubCount > 0) minOf(subH, scaledSecondarySubMin) else 0.dp
    val pass4Fixed = headerH + gap * gapCount + safeExtraFixed + pinnedItemH * safePinnedCount
    val pass4Budget = (targetHeight - pass4Fixed).coerceAtLeast(0.dp)
    val currentItemsTotal = itemH * compressibleItemCount + subH * safeSubCount
    if (currentItemsTotal > 0.dp) {
        val scale = (pass4Budget.value / currentItemsTotal.value).coerceIn(0f, 1f)
        if (compressibleItemCount > 0) {
            itemH = kotlin.math.floor((itemH * scale).value.toDouble()).toFloat().dp.coerceIn(secondaryItemFloor, itemH)
        }
        if (safeSubCount > 0) {
            subH = kotlin.math.floor((subH * scale).value.toDouble()).toFloat().dp.coerceIn(secondarySubFloor, subH)
        }
    }
    total = calcTotal(itemH, subH, headerH, gap, pinnedItemH = pinnedItemH)
    if (total > targetHeight && compressibleItemCount > 0 && itemH > secondaryItemFloor) {
        val excess = total - targetHeight
        itemH = kotlin.math.floor((itemH - excess / compressibleItemCount).value.toDouble()).toFloat().dp.coerceIn(secondaryItemFloor, itemH)
        total = calcTotal(itemH, subH, headerH, gap, pinnedItemH = pinnedItemH)
    }
    if (total > targetHeight && safeSubCount > 0 && subH > secondarySubFloor) {
        val excess = total - targetHeight
        subH = kotlin.math.floor((subH - excess / safeSubCount).value.toDouble()).toFloat().dp.coerceIn(secondarySubFloor, subH)
        total = calcTotal(itemH, subH, headerH, gap, pinnedItemH = pinnedItemH)
    }
    return FitRailMetrics(
        itemHeight = itemH,
        subItemHeight = subH,
        headerHeight = headerH,
        itemSpacing = gap,
        totalHeight = total,
        requiresScroll = total > targetHeight,
        compressionPass = 4,
    )
}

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

@Composable
private fun AdaptiveRailOverflowButton(
    isTop: Boolean,
    scrollState: ScrollState,
    fadeColor: Color,
    modifier: Modifier = Modifier,
    surfaceTreatment: SurfaceTreatment = LocalLinkpointLook.current.surfaceTreatment,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val glassEnabled = LocalGlassEffectsEnabled.current
    val scope = rememberCoroutineScope()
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
    val edgeAlpha = when {
        !isFrosted -> 0.94f
        glassEnabled -> 0.32f
        else -> 0.72f
    }
    val midAlpha = when {
        !isFrosted -> 0.58f
        glassEnabled -> 0.14f
        else -> 0.38f
    }
    val label = stringResource(if (isTop) R.string.shell_rail_scroll_up else R.string.shell_rail_scroll_down)
    val colors = if (isTop) {
        listOf(
            resolvedFadeBase.copy(alpha = edgeAlpha),
            resolvedFadeBase.copy(alpha = midAlpha),
            Color.Transparent,
        )
    } else {
        listOf(
            Color.Transparent,
            resolvedFadeBase.copy(alpha = midAlpha),
            resolvedFadeBase.copy(alpha = edgeAlpha),
        )
    }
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
                val _ = scope.launch { scrollState.animateScrollBy(scrollDelta) }
            }
            .testTag(tag),
        contentAlignment = alignment,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = SHELL_RAIL_OVERFLOW_CONTROL_HEIGHT)
                .background(Brush.verticalGradient(colors)),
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

@Composable
private fun resolveRailScrollContentPadding(
    basePadding: PaddingValues,
    overflowClearance: Dp,
): PaddingValues {
    if (overflowClearance <= 0.dp) return basePadding
    val layoutDirection = LocalLayoutDirection.current
    return PaddingValues(
        start = basePadding.calculateStartPadding(layoutDirection),
        top = basePadding.calculateTopPadding(),
        end = basePadding.calculateEndPadding(layoutDirection),
        bottom = basePadding.calculateBottomPadding() + overflowClearance,
    )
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
    itemCount: Int = NavDestination.ALL_ITEMS.size,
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
    itemCount: Int = NavDestination.ALL_ITEMS.size,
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
        val overflowClearance = if (showTopOverflow || showBottomOverflow) {
            SHELL_RAIL_OVERFLOW_CONTROL_HEIGHT
        } else {
            0.dp
        }
        val resolvedContentPadding = resolveRailScrollContentPadding(contentPadding, overflowClearance)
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
                    scrollState = scrollState,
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
                        .padding(resolvedContentPadding)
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
                            LaunchedEffect(selected, isScrollable) {
                                if (selected && isScrollable) {
                                    bringIntoViewRequester.bringIntoView()
                                }
                            }
                            return this
                                .then(if (applyMinHeight) Modifier.defaultMinSize(minHeight = minHeight) else Modifier)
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
                if (showBottomOverflow) {
                    AdaptiveRailOverflowButton(
                        isTop = false,
                        scrollState = scrollState,
                        fadeColor = overflowFadeColor,
                        surfaceTreatment = surfaceTreatment,
                        modifier = Modifier.align(Alignment.BottomCenter),
                    )
                }
            }
        }
    }
}

/**
 * Solved metrics and effective top spacer padding for [AdaptiveM3NavigationRail].
 */
@Immutable
internal data class AdaptiveM3RailMetrics(
    val fitMetrics: FitRailMetrics,
    val appliedTopSpacerHeight: Dp,
)

/**
 * Solves [AdaptiveM3NavigationRail] metrics so [topSpacerHeight] is budgeted and applied only when
 * the rail fits without compression (`compressionPass == 0`), and reclaimed completely whenever
 * compression is needed.
 */
internal fun resolveAdaptiveM3RailMetrics(
    availableHeight: Dp,
    topSpacerHeight: Dp,
    itemCount: Int,
    baseItemHeight: Dp,
    baseHeaderHeight: Dp,
    baseGap: Dp,
    primaryItemMinHeight: Dp,
    minHeaderHeight: Dp,
    extraFixedHeight: Dp,
    fontScale: Float = 1f,
): AdaptiveM3RailMetrics {
    val safeTopSpacer = sanitizeShellRailBudgetDp(topSpacerHeight)
    val fullAvailableHeight = if (availableHeight.isSpecified && availableHeight.isFinite) {
        availableHeight.coerceAtLeast(0.dp)
    } else {
        Dp.Unspecified
    }
    val uncompressedAvailableHeight = if (fullAvailableHeight.isSpecified) {
        (fullAvailableHeight - safeTopSpacer).coerceAtLeast(0.dp)
    } else {
        Dp.Unspecified
    }
    val uncompressedMetrics = computeFitRailMetrics(
        availableHeight = uncompressedAvailableHeight,
        itemCount = itemCount,
        baseItemHeight = baseItemHeight,
        baseHeaderHeight = baseHeaderHeight,
        baseGap = baseGap,
        primaryItemMinHeight = primaryItemMinHeight,
        minHeaderHeight = minHeaderHeight,
        extraFixedHeight = extraFixedHeight,
        fontScale = fontScale,
    )
    val useTopSpacer = safeTopSpacer > 0.dp && uncompressedMetrics.compressionPass == 0
    val resolvedMetrics = if (useTopSpacer || safeTopSpacer <= 0.dp) {
        uncompressedMetrics
    } else {
        computeFitRailMetrics(
            availableHeight = fullAvailableHeight,
            itemCount = itemCount,
            baseItemHeight = baseItemHeight,
            baseHeaderHeight = baseHeaderHeight,
            baseGap = baseGap,
            primaryItemMinHeight = primaryItemMinHeight,
            minHeaderHeight = minHeaderHeight,
            extraFixedHeight = extraFixedHeight,
            fontScale = fontScale,
        )
    }
    return AdaptiveM3RailMetrics(
        fitMetrics = resolvedMetrics,
        appliedTopSpacerHeight = if (useTopSpacer) safeTopSpacer else 0.dp,
    )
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
    itemCount: Int = NavDestination.ALL_ITEMS.size,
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
            val overflowClearance = if (showTopOverflow || showBottomOverflow) {
                SHELL_RAIL_OVERFLOW_CONTROL_HEIGHT
            } else {
                0.dp
            }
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
                        scrollState = scrollState,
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
                            .verticalScroll(scrollState)
                            .padding(top = appliedTopSpacerHeight, bottom = overflowClearance)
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
                                    .then(if (applyMinHeight) Modifier.defaultMinSize(minHeight = minHeight) else Modifier)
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
                    if (showBottomOverflow) {
                        AdaptiveRailOverflowButton(
                            isTop = false,
                            scrollState = scrollState,
                            fadeColor = overflowFadeColor,
                            modifier = Modifier.align(Alignment.BottomCenter),
                        )
                    }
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
    labelOverflow: TextOverflow = TextOverflow.Ellipsis,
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
                maxLines = if (isCompressed) 1 else labelMaxLines,
                overflow = labelOverflow,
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
                .padding(horizontal = 4.dp),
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

internal val SHELL_COMPACT_RAIL_HEADER_STACK_GAP: Dp = 4.dp

/**
 * Shared overflow action button (`>= 48.dp` touch target) exposing all five global header actions
 * (Balance, Notifications, Theme & Layout, My Profile, Log Out) plus the logout confirmation dialog
 * whenever a shell omits its top header bar (either merged into a start rail or collapsed into a
 * compact bottom bar).
 */
@Composable
internal fun ShellCompactHeaderOverflowMenu(
    state: ShellChromeState,
    modifier: Modifier = Modifier,
    triggerTestTag: String = "shell_rail_header_actions_button",
    menuTestTag: String = "shell_rail_header_actions_menu",
    iconTint: Color = LocalContentColor.current,
    triggerMinSize: Dp = 48.dp,
) {
    val unreadCount by state.host.session.unreadNotificationCount.collectAsStateWithLifecycle()
    var showLogoutConfirm by rememberSaveable { mutableStateOf(false) }

    val notificationsLabel = if (unreadCount > 0) {
        stringResource(R.string.shell_topbar_notifications_count, unreadCount)
    } else {
        stringResource(R.string.shell_notification_center_notifications)
    }
    val headerActions = listOf(
        OverflowMenuAction(
            label = state.balance,
            icon = LinkpointIcons.System.Wallet,
            onClick = state.onOpenBalance,
            testTag = "topbar_balance_pill",
            playInteractionSound = false,
        ),
        OverflowMenuAction(
            label = notificationsLabel,
            icon = LinkpointIcons.Comms.Notifications,
            onClick = state.host::openNotificationDrawer,
            testTag = "topbar_notifications_menu_item",
            playInteractionSound = false,
        ),
        OverflowMenuAction(
            label = stringResource(R.string.shell_root_theme_and_layout),
            icon = LinkpointIcons.System.ThemeStudio,
            onClick = state.onOpenAppearance,
            testTag = "topbar_appearance_button",
            playInteractionSound = false,
        ),
        OverflowMenuAction(
            label = stringResource(R.string.shell_root_my_profile),
            icon = LinkpointIcons.Avatar.AccountCircle,
            onClick = state.onOpenMyProfile,
            testTag = "topbar_my_profile_button",
            playInteractionSound = false,
        ),
        OverflowMenuAction(
            label = stringResource(R.string.shell_root_log_out),
            icon = LinkpointIcons.System.Logout,
            onClick = { showLogoutConfirm = true },
            destructive = true,
            testTag = "topbar_logout_button",
            playInteractionSound = false,
        ),
    )

    ThemedOverflowActionMenu(
        actions = headerActions,
        modifier = modifier,
        contentDescription = stringResource(R.string.inventory_preview_more_actions),
        iconTint = iconTint,
        triggerTestTag = triggerTestTag,
        menuTestTag = menuTestTag,
        triggerMinSize = triggerMinSize,
    )

    if (showLogoutConfirm) {
        ConfirmDestructiveDialog(
            title = stringResource(R.string.shell_root_confirm_logout_title),
            message = stringResource(R.string.shell_root_confirm_logout_message),
            confirmLabel = stringResource(R.string.shell_root_log_out),
            onConfirm = {
                showLogoutConfirm = false
                state.onLogout()
            },
            onDismiss = { showLogoutConfirm = false },
            confirmTestTag = "topbar_logout_confirm",
        )
    }
}

/**
 * Shared rail-header action section for viewports where the top header bar is omitted and global
 * header actions (Balance, Notifications, Theme & Layout, My Profile, Log Out) fold into the start
 * rail.
 *
 * When [topContent] is provided, it renders centered above the overflow trigger inside a single
 * semantic heading [Column] so narrow slim rails (such as LCARS `76.dp`) give badges the full
 * rail width while keeping the `48.dp` overflow touch target intact.
 */
@Composable
internal fun ShellCompactRailHeaderSection(
    state: ShellChromeState,
    modifier: Modifier = Modifier,
    headerTestTag: String = "shell_compact_rail_header",
    triggerTestTag: String = "shell_rail_header_actions_button",
    menuTestTag: String = "shell_rail_header_actions_menu",
    leadingContent: (@Composable RowScope.() -> Unit)? = null,
    topContent: (@Composable ColumnScope.() -> Unit)? = null,
    topContentSpacing: Dp = SHELL_COMPACT_RAIL_HEADER_STACK_GAP,
) {
    if (topContent != null) {
        Column(
            modifier = modifier
                .fillMaxWidth()
                .linkpointHeading()
                .testTag(headerTestTag),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(topContentSpacing),
        ) {
            topContent()
            if (leadingContent != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    leadingContent()
                    ShellCompactHeaderOverflowMenu(
                        state = state,
                        triggerTestTag = triggerTestTag,
                        menuTestTag = menuTestTag,
                    )
                }
            } else {
                ShellCompactHeaderOverflowMenu(
                    state = state,
                    triggerTestTag = triggerTestTag,
                    menuTestTag = menuTestTag,
                )
            }
        }
    } else {
        Row(
            modifier = modifier
                .fillMaxWidth()
                .linkpointHeading()
                .testTag(headerTestTag),
            horizontalArrangement = if (leadingContent != null) Arrangement.SpaceEvenly else Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            leadingContent?.invoke(this)
            ShellCompactHeaderOverflowMenu(
                state = state,
                triggerTestTag = triggerTestTag,
                menuTestTag = menuTestTag,
            )
        }
    }
}

/**
 * Preserves [ErrorRecoveryBanner] at the top of the shell body whenever the top bar is omitted
 * (whether header actions were merged into the start rail or collapsed into the compact bottom
 * bar).
 */
@Composable
internal fun ShellCompactMergedHeaderContent(
    host: ViewerHost,
    merged: Boolean,
    content: @Composable () -> Unit,
) {
    Column(Modifier.fillMaxWidth().fillMaxHeight()) {
        if (merged) {
            ShellTopBarFrame(
                host = host,
                applyStatusBarsPadding = false,
            ) {}
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            content()
        }
    }
}

private const val SHELL_STACKED_WORDMARK_LINE_TOP = "LINK"
private const val SHELL_STACKED_WORDMARK_LINE_BOTTOM = "POINT"

/**
 * Shared stacked two-line rail monogram ("LINK" / "POINT") used by architectural rail shells.
 * Renders in [ShellChromeState.layout]'s `displayFontFamily` at `0.2.em` letter spacing, merges
 * descendants under [R.string.shell_logo_content_description], and enforces WCAG AA contrast
 * against [surfaceColor].
 */
@Composable
internal fun ShellStackedRailWordmark(
    state: ShellChromeState,
    modifier: Modifier = Modifier,
    foregroundColor: Color = MaterialTheme.colorScheme.onSurface,
    surfaceColor: Color = MaterialTheme.colorScheme.surfaceContainerLow,
) {
    val wordmarkColor = ColorContrast.ensureMinContrast(
        fg = foregroundColor,
        bg = surfaceColor,
        minRatio = ColorContrast.WCAG_AA_TEXT,
    )
    val wordmarkContentDescription = stringResource(R.string.shell_logo_content_description)
    val wordmarkStyle = MaterialTheme.typography.labelSmall.copy(
        fontFamily = state.layout.displayFontFamily,
        fontWeight = FontWeight.Bold,
        letterSpacing = 0.2.em,
    )
    Column(
        modifier = modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) {
                contentDescription = wordmarkContentDescription
            },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = SHELL_STACKED_WORDMARK_LINE_TOP,
            style = wordmarkStyle,
            color = wordmarkColor,
            textAlign = TextAlign.Center,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = SHELL_STACKED_WORDMARK_LINE_BOTTOM,
            style = wordmarkStyle,
            color = wordmarkColor,
            textAlign = TextAlign.Center,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Renders a shell header alongside its bottom hairline divider. In compact height ([overlayRule]
 * true), the divider overlays the bottom edge of the header box so the total top bar height stays
 * at or below `48.dp` without shrinking `48.dp` interactive touch targets.
 */
@Composable
internal fun ShellHeaderWithBottomRule(
    overlayRule: Boolean,
    rule: @Composable () -> Unit,
    content: @Composable () -> Unit,
) {
    if (overlayRule) {
        Box(Modifier.fillMaxWidth()) {
            content()
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth()) {
                rule()
            }
        }
    } else {
        content()
        rule()
    }
}

/**
 * Shared top-bar frame that anchors [ErrorRecoveryBanner] inside the `Scaffold` `topBar` slot
 * with top and horizontal safe-area insets (status bar, desktop caption bar, and display cutouts)
 * across all 17 shells.
 */
@Composable
internal fun ShellTopBarFrame(
    host: ViewerHost,
    modifier: Modifier = Modifier,
    containerModifier: Modifier = Modifier,
    contentModifier: Modifier = Modifier,
    applyStatusBarsPadding: Boolean = true,
    applySurfaceTreatment: Boolean = false,
    bannerOutsideSurface: Boolean = false,
    containerColor: Color = Color.Unspecified,
    contentColor: Color = Color.Unspecified,
    shape: Shape = RectangleShape,
    border: BorderStroke? = null,
    tonalElevation: Dp = 0.dp,
    shadowElevation: Dp = 0.dp,
    glassAlpha: Float = 0.82f,
    cornerRadius: Dp? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (!applySurfaceTreatment) {
        Column(
            modifier = modifier
                .fillMaxWidth()
                .then(if (applyStatusBarsPadding) Modifier.safeTopBarPadding() else Modifier),
        ) {
            ErrorRecoveryBanner(host)
            if (contentModifier === Modifier) {
                content()
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(contentModifier),
                    content = content,
                )
            }
        }
        return
    }
    val cs = MaterialTheme.colorScheme
    val fallbackColor = if (containerColor != Color.Unspecified) containerColor else cs.surfaceContainer
    val resolvedContentColor = if (contentColor != Color.Unspecified) contentColor else cs.onSurface
    if (bannerOutsideSurface) {
        Column(
            modifier = modifier
                .fillMaxWidth()
                .then(if (applyStatusBarsPadding) Modifier.safeTopBarPadding() else Modifier),
        ) {
            ErrorRecoveryBanner(host)
            DecoratedChromeSurface(
                color = fallbackColor,
                contentColor = resolvedContentColor,
                shape = shape,
                border = border,
                tonalElevation = tonalElevation,
                shadowElevation = shadowElevation,
                applySurfaceTreatment = true,
                glassAlpha = glassAlpha,
                cornerRadius = cornerRadius ?: if (shape == RectangleShape) 0.dp else null,
                modifier = Modifier
                    .fillMaxWidth()
                    .then(containerModifier),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(contentModifier),
                    content = content,
                )
            }
        }
        return
    }
    DecoratedChromeSurface(
        color = fallbackColor,
        contentColor = resolvedContentColor,
        shape = shape,
        border = border,
        tonalElevation = tonalElevation,
        shadowElevation = shadowElevation,
        applySurfaceTreatment = true,
        glassAlpha = glassAlpha,
        cornerRadius = cornerRadius ?: if (shape == RectangleShape) 0.dp else null,
        modifier = Modifier
            .fillMaxWidth()
            .then(containerModifier),
    ) {
        Column(
            modifier = modifier
                .fillMaxWidth()
                .then(if (applyStatusBarsPadding) Modifier.safeTopBarPadding() else Modifier),
        ) {
            ErrorRecoveryBanner(host)
            if (contentModifier === Modifier) {
                content()
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(contentModifier),
                    content = content,
                )
            }
        }
    }
}

/**
 * Shared region title text composable that attaches `Modifier.semantics { heading() }`
 * for consistent TalkBack heading navigation across all 17 shells.
 */
@Composable
internal fun ShellTitleHeading(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.titleMedium,
    color: Color = Color.Unspecified,
    fontWeight: FontWeight? = null,
    letterSpacing: TextUnit = TextUnit.Unspecified,
    maxLines: Int = 1,
    overflow: TextOverflow = TextOverflow.Ellipsis,
    textAlign: TextAlign? = null,
) {
    Text(
        text = text,
        style = style,
        color = color,
        fontWeight = fontWeight,
        letterSpacing = letterSpacing,
        maxLines = maxLines,
        overflow = overflow,
        textAlign = textAlign,
        modifier = modifier.semantics { heading() },
    )
}

/**
 * Selectable tab container with background, optional border, content color, and shape-matched
 * focus ring. Uses [Box] instead of non-clickable Material3 [Surface] so pointer events are never
 * intercepted before [shellTabSelectable].
 */
@Composable
internal fun ShellTabSurface(
    selected: Boolean,
    color: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    shape: Shape = LocalLinkpointLook.current.navIndicatorShape,
    contentColor: Color = LocalContentColor.current,
    border: BorderStroke? = null,
    contentAlignment: Alignment = Alignment.Center,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(
        modifier = modifier
            .clip(shape)
            .background(color, shape)
            .then(if (border != null) Modifier.themedBorder(border = border, shape = shape) else Modifier)
            .shellTabSelectable(
                selected = selected,
                shape = shape,
                onClick = onClick,
            ),
        contentAlignment = contentAlignment,
    ) {
        CompositionLocalProvider(LocalContentColor provides contentColor) {
            content()
        }
    }
}

internal val METRO_COMPACT_HEADER_MIN_HEIGHT: Dp = 48.dp
internal val METRO_COMPACT_APPBAR_MIN_HEIGHT: Dp = 48.dp

/**
 * True on compact phones (`< 680.dp`) when viewing the live 3D [NavDestination.WORLD], where
 * Metro collapses the top eyebrow [ShellHeaderRow] and slims its pivot/app bars to `48.dp`.
 */
internal fun isMetroCompactWorldMode(state: ShellChromeState): Boolean = !state.isWide && state.selectedDestination == NavDestination.WORLD

/**
 * Resolves the minimum height of Metro's [ShellHeaderRow]: `48.dp` on compact phones to trim
 * non-World fixed chrome while preserving `48.dp` touch targets, and `toolbarHeight` on wide
 * viewports to preserve the `64.dp` Metro header contract.
 */
internal fun resolveMetroCompactHeaderMinHeight(
    isWide: Boolean,
    toolbarHeight: Dp,
): Dp = if (isWide) toolbarHeight else METRO_COMPACT_HEADER_MIN_HEIGHT

/**
 * Resolves the minimum height of `shell_metro_appbar`: `48.dp` on compact phones to keep total
 * non-Zen World chrome at or under `96.dp`, while preserving the pack's `dockBarHeightDp` contract
 * on wide viewports.
 */
internal fun resolveMetroCompactAppBarMinHeight(
    isWide: Boolean,
    dockBarHeight: Dp,
): Dp = if (isWide) dockBarHeight else METRO_COMPACT_APPBAR_MIN_HEIGHT

internal fun resolveMetroCompactPivotContentPadding(
    spacingUnit: Dp,
    compactPhoneMode: Boolean,
): PaddingValues = PaddingValues(
    start = spacingUnit.coerceIn(12.dp, 16.dp),
    end = (spacingUnit * 1.5f).coerceIn(16.dp, 24.dp),
    top = 0.dp,
    bottom = if (compactPhoneMode) 0.dp else (spacingUnit * 0.3f).coerceIn(2.dp, 6.dp),
)

@Composable
internal fun MetroCompactPivotTab(
    dest: NavDestination,
    active: Boolean,
    badgeCount: Int,
    compactPhoneMode: Boolean,
    navShape: Shape,
    onSelect: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val verticalPadding = if (compactPhoneMode) {
        PaddingValues(vertical = 2.dp)
    } else {
        PaddingValues(top = 2.dp, bottom = 4.dp)
    }
    Column(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .clip(navShape)
            .shellTabSelectable(
                selected = active,
                shape = navShape,
                onClick = onSelect,
            )
            .padding(verticalPadding)
            .testTag("nav_tab_${dest.testTagKey}"),
        verticalArrangement = if (compactPhoneMode) Arrangement.Center else Arrangement.Bottom,
    ) {
        Row(
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
        ) {
            Text(
                text = localizedTabLabel(dest, ShellTabLabelCasing.LOWERCASE),
                style = if (compactPhoneMode) {
                    MaterialTheme.typography.titleLarge
                } else {
                    MaterialTheme.typography.headlineLarge
                },
                fontWeight = FontWeight.Light,
                letterSpacing = if (compactPhoneMode) (-0.25).sp else (-0.5).sp,
                color = if (active) cs.onBackground else lp.mutedTabOnBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            LinkpointBadge(
                count = badgeCount,
                tag = "nav_badge_${dest.testTagKey}",
                modifier = Modifier.padding(top = if (compactPhoneMode) 2.dp else 4.dp),
            )
        }
        Spacer(Modifier.height(if (compactPhoneMode) 2.dp else 3.dp))
        Box(
            modifier = Modifier
                .width(if (active) (if (compactPhoneMode) 36.dp else 44.dp) else 0.dp)
                .height(3.dp)
                .background(if (active) cs.primary else Color.Transparent),
        )
    }
}

@Composable
internal fun metroOverflowMenuActions(
    state: ShellChromeState,
    includeHeaderActions: Boolean,
): List<OverflowMenuAction> {
    val secondaryDestinations = NavDestination.ALL_ITEMS.filterNot { it in NavDestination.COMPACT_PIVOT_ITEMS }
    val balanceLabel = "${state.balance} · ${stringResource(R.string.shell_root_refresh_balance)}"
    val profileLabel = stringResource(R.string.shell_root_my_profile)
    val appearanceLabel = stringResource(R.string.shell_root_theme_and_layout)
    val logoutLabel = stringResource(R.string.shell_root_log_out)

    return buildList {
        for (dest in secondaryDestinations) {
            add(
                OverflowMenuAction(
                    label = localizedTabLabel(dest, ShellTabLabelCasing.LOWERCASE),
                    icon = dest.icon,
                    onClick = { state.onSelectDestination(dest) },
                    testTag = "metro_appbar_dest_${dest.testTagKey}",
                    playInteractionSound = false,
                ),
            )
        }
        if (includeHeaderActions) {
            add(
                OverflowMenuAction(
                    label = balanceLabel,
                    icon = LinkpointIcons.System.Wallet,
                    onClick = state.onOpenBalance,
                    testTag = "metro_appbar_action_balance",
                    playInteractionSound = false,
                ),
            )
            add(
                OverflowMenuAction(
                    label = profileLabel,
                    icon = LinkpointIcons.Avatar.AccountCircle,
                    onClick = state.onOpenMyProfile,
                    testTag = "metro_appbar_action_profile",
                    playInteractionSound = false,
                ),
            )
            add(
                OverflowMenuAction(
                    label = appearanceLabel,
                    icon = LinkpointIcons.System.ThemeStudio,
                    onClick = state.onOpenAppearance,
                    testTag = "metro_appbar_action_appearance",
                    playInteractionSound = false,
                ),
            )
            add(
                OverflowMenuAction(
                    label = logoutLabel,
                    icon = LinkpointIcons.System.Logout,
                    onClick = state.onLogout,
                    destructive = true,
                    testTag = "metro_appbar_action_logout",
                    playInteractionSound = false,
                ),
            )
        }
    }
}

internal fun formatMetroCompactAppBarStatusText(
    destinationLabel: String,
    balance: String,
    compactWorldMode: Boolean,
    balanceFoldedIntoHeaderOverflow: Boolean,
): String = if ((compactWorldMode || balanceFoldedIntoHeaderOverflow) && balance.isNotBlank()) {
    "$destinationLabel  ·  $balance"
} else {
    destinationLabel
}

@Composable
internal fun MetroCompactAppBarRow(
    statusText: String,
    actions: List<OverflowMenuAction>,
) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = LocalLinkpointDensity.current.sectionSpacing, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        Text(
            text = statusText,
            style = MaterialTheme.typography.labelSmall,
            color = cs.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .testTag("metro_appbar_status_text"),
        )
        ThemedOverflowActionMenu(
            actions = actions,
            contentDescription = stringResource(R.string.tab_more),
            triggerTestTag = "metro_appbar_more_button",
        )
    }
}
