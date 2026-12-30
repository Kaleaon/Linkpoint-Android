package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.text
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.layout.LpPackGeometry
import app.linkpoint.viewer.theme.ShadowPolicy
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.effectiveFontScale
import app.linkpoint.viewer.ui.components.usesShaderBackdrop
import kotlin.math.roundToInt

const val SHELL_LARGE_FONT_SCALE_THRESHOLD: Float = 1.3f
val SHELL_COMPACT_SCROLL_WIDTH_THRESHOLD: Dp = 360.dp
val SHELL_COMPACT_NARROW_WIDTH_THRESHOLD: Dp = 400.dp
val SHELL_COMPACT_MONOSPACE_SHORT_LABEL_WIDTH_THRESHOLD: Dp = 480.dp
const val SHELL_COMPACT_NARROW_FONT_SCALE_THRESHOLD: Float = 1.15f
val SHELL_ADAPTIVE_RAIL_MAX_WIDTH: Dp = 148.dp
const val SHELL_ADAPTIVE_RAIL_MAX_VIEWPORT_FRACTION: Float = 0.35f
val SHELL_PACK_RAIL_MIN_WIDTH: Dp = 68.dp
val SHELL_PACK_RAIL_MAX_BASE_WIDTH: Dp = 120.dp
val SHELL_RULE_RAIL_BASE_WIDTH: Dp = 104.dp
val SHELL_NARROW_SPLIT_SCREEN_WIDTH_THRESHOLD: Dp = 320.dp
val ORBITAL_WIDE_CANOPY_MAX_WIDTH: Dp = 360.dp
val SHELL_TEXT_RAIL_MIN_WIDTH: Dp = 148.dp
val SHELL_TEXT_RAIL_MAX_BASE_WIDTH: Dp = 180.dp
val SHELL_TEXT_RAIL_MAX_WIDTH: Dp = 220.dp

val LocalCompactNavBarScrollable = compositionLocalOf<Boolean?> { null }
val LocalCompactNavBarAvailableWidth = compositionLocalOf<Dp?> { null }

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
val LocalShellOverlayInsets = compositionLocalOf<PaddingValues> { PaddingValues(0.dp) }

/**
 * Region-scoped top-leading chrome clearance published by floating overlay shells (such as wide
 * non-split [OrbitalHudShell]) whose top chrome occupies only a bounded span on the start side of
 * the viewport rather than the full top edge.
 *
 * - [heightDp] is the total measured vertical depth from the window top edge (including any
 *   status bar / display cutout inset) down to the bottom of the top-leading chrome stack (such as
 *   `shell_orbital_canopy` plus `ParcelAudioBar` when active).
 * - [widthDp] is the occupied horizontal span measured relative to the start edge (including any
 *   start rail and horizontal margins) so RTL layouts mirror cleanly.
 */
@Immutable
data class ShellTopLeadingClearance(
    val heightDp: Dp = 0.dp,
    val widthDp: Dp = 0.dp,
) {
    val isActive: Boolean
        get() = heightDp > 0.dp && widthDp > 0.dp

    companion object {
        val Zero: ShellTopLeadingClearance = ShellTopLeadingClearance()
    }
}

/**
 * Active region-scoped top-leading chrome clearance for floating shells that leave full-width
 * [LocalShellOverlayInsets] top padding at `0.dp` so trailing 3D HUD overlays align directly below
 * the status bar safe area.
 */
val LocalShellTopLeadingClearance = compositionLocalOf { ShellTopLeadingClearance.Zero }

/**
 * Optional callback provided by [Main] so floating overlay shells and [ShellBodyWithOverlayInsets]
 * can report region-scoped top-leading chrome clearance (including status bar / cutout padding and
 * active `ParcelAudioBar` height) for [TopOverlayStack] horizontal intersection checks.
 */
val LocalShellTopLeadingClearanceReporter = staticCompositionLocalOf<((ShellTopLeadingClearance) -> Unit)?> { null }

/**
 * Computes the remaining vertical clearance needed below [clearance] inside a container that has
 * already applied [alreadyAppliedTopInsetDp] (such as `WindowInsets.safeDrawing` top inset via
 * [worldHudOverlayInsetPadding]) so status bar and display cutout heights are never double-counted.
 */
fun resolveRemainingTopLeadingClearanceDp(
    clearance: ShellTopLeadingClearance,
    alreadyAppliedTopInsetDp: Dp,
): Dp {
    if (!clearance.isActive) return 0.dp
    val appliedTop = if (alreadyAppliedTopInsetDp.value.isFinite()) {
        alreadyAppliedTopInsetDp.coerceAtLeast(0.dp)
    } else {
        0.dp
    }
    val targetHeight = if (clearance.heightDp.value.isFinite()) {
        clearance.heightDp.coerceAtLeast(0.dp)
    } else {
        0.dp
    }
    return (targetHeight - appliedTop).coerceAtLeast(0.dp)
}

/**
 * Resolves the remaining vertical clearance inside a [worldHudOverlayInsetPadding] host for
 * [clearance], subtracting the top safe-area inset already applied by the HUD host when
 * [shellOverlayInsets] has `top <= 0.dp`.
 */
@Composable
fun rememberRemainingShellTopLeadingClearanceDp(
    clearance: ShellTopLeadingClearance = LocalShellTopLeadingClearance.current,
    shellOverlayInsets: PaddingValues = LocalShellOverlayInsets.current,
): Dp {
    if (!clearance.isActive) return 0.dp
    val density = LocalDensity.current
    val overlayTopDp = shellOverlayInsets.calculateTopPadding()
    val appliedTopInsetDp = if (overlayTopDp > 0.dp) {
        overlayTopDp
    } else {
        with(density) { WindowInsets.safeDrawing.getTop(this).toDp() }
    }
    return resolveRemainingTopLeadingClearanceDp(
        clearance = clearance,
        alreadyAppliedTopInsetDp = appliedTopInsetDp,
    )
}

/**
 * Returns `true` when a horizontally centered overlay of width [overlayWidthDp] placed inside a
 * container of width [containerWidthDp] (with optional [containerStartPaddingDp] and
 * [containerEndPaddingDp]) horizontally intersects the start-anchored [clearance] span after
 * accounting for any [containerStartOffsetDp] already applied before the container's start edge.
 *
 * All horizontal spans are expressed relative to the start edge so RTL layouts mirror identically.
 */
fun doesCenteredOverlayIntersectTopLeadingClearance(
    clearance: ShellTopLeadingClearance,
    containerWidthDp: Dp,
    overlayWidthDp: Dp,
    containerStartOffsetDp: Dp = 0.dp,
    containerStartPaddingDp: Dp = 0.dp,
    containerEndPaddingDp: Dp = 0.dp,
): Boolean {
    if (!clearance.isActive) return false
    if (!containerWidthDp.value.isFinite() || containerWidthDp <= 0.dp) return false
    val safeStartOffset = if (containerStartOffsetDp.value.isFinite()) containerStartOffsetDp.coerceAtLeast(0.dp) else 0.dp
    val clearanceEndInContainer = (clearance.widthDp - safeStartOffset).coerceAtLeast(0.dp)
    if (clearanceEndInContainer <= 0.dp) return false
    val safeStartPad = if (containerStartPaddingDp.value.isFinite()) containerStartPaddingDp.coerceAtLeast(0.dp) else 0.dp
    val safeEndPad = if (containerEndPaddingDp.value.isFinite()) containerEndPaddingDp.coerceAtLeast(0.dp) else 0.dp
    val availableSpan = (containerWidthDp - safeStartPad - safeEndPad).coerceAtLeast(0.dp)
    val safeOverlayWidth = if (overlayWidthDp.value.isFinite()) {
        overlayWidthDp.coerceIn(0.dp, availableSpan)
    } else {
        availableSpan
    }
    val overlayStartInContainer = safeStartPad + (availableSpan - safeOverlayWidth) / 2f
    return overlayStartInContainer < clearanceEndInContainer
}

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
val LocalShellBottomChromeHeightDp = compositionLocalOf<Dp> { 0.dp }

private class PreImeBottomChromeHolder(var heightDp: Dp? = null)

/**
 * Tracks a scaffold's pre-IME bottom chrome height in [Dp], holding the last non-IME measurement
 * while [imeVisible] is `true` so `hideBottomBarOnIme` does not reset structural bottom chrome to
 * `0.dp` during typing, and resetting whenever [configKeys] change (such as layout pack, compact
 * height policy, keypad mode, or density changes).
 */
@Composable
fun rememberPreImeBottomChromeHeightDp(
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
val LocalShellLeadingPaneBottomDock = compositionLocalOf { false }

/**
 * Optional callback provided by [Main] so floating overlay shells can report their measured
 * top-chrome height (including status bar / cutout padding) for positioning [TopOverlayStack]
 * cleanly below the floating top canopy without overlapping glass chrome.
 */
val LocalShellTopOverlayInsetReporter = staticCompositionLocalOf<((Dp) -> Unit)?> { null }

/**
 * Shared compact-height chrome policy for the active navigation shell.
 *
 * Defaults to a non-compact portrait policy (`useStartRail = false`) and is provided by
 * [LinkpointRoot] (and [PipBoyConsoleShell]) from the resolved [ShellCompactHeightPolicy] so
 * downstream sub-view bars stay aligned with whether the shell renders a start rail or bottom dock.
 */
val LocalShellCompactHeightPolicy = compositionLocalOf {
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
val LocalRenderedNavChromeMode = compositionLocalOf { RenderedNavChromeMode.COMPACT_BAR }

/**
 * Indicates whether the current composable subtree is hosted inside a docked [AdaptiveSplitCockpitPane].
 *
 * Defaults to `false` for full-screen shell destinations and is set to `true` inside
 * [AdaptiveSplitCockpitPane] so pane-hosted screens keep sub-view tabs docked at the top edge
 * even on `720dp..839dp` Book-posture foldables where the outer shell rail is inactive.
 */
val LocalInSplitCockpitPane = compositionLocalOf { false }

/**
 * Returns a copy of this [PaddingValues] with [extraBottom] added to its bottom padding.
 * When [extraBottom] is `0.dp`, returns this instance unchanged.
 */
@Composable
fun PaddingValues.withAddedBottom(extraBottom: Dp): PaddingValues {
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
fun PaddingValues.withShellOverlayBottom(): PaddingValues = withAddedBottom(LocalShellOverlayInsets.current.calculateBottomPadding())

@Composable
fun Modifier.shellOverlayBottomPadding(): Modifier = padding(bottom = LocalShellOverlayInsets.current.calculateBottomPadding())

/**
 * Shared responsive scaling policy aligned with [shouldCollapseHeaderActions] on wide viewports.
 * Enables horizontal scrolling on compact bottom bars and segmented sub-view bars when:
 * - Android font scale (or large-type boost) exceeds `1.3f`,
 * - viewport width is below `360.dp`, or
 * - viewport width is below `400.dp` and effective font scale is at least `1.15f`.
 */
fun shouldScrollCompactNavBar(
    windowWidthDp: Dp,
    fontScale: Float,
    largeTypeEnabled: Boolean = false,
): Boolean {
    val scale = effectiveFontScale(fontScale, largeTypeEnabled)
    return scale > SHELL_LARGE_FONT_SCALE_THRESHOLD ||
        windowWidthDp < SHELL_COMPACT_SCROLL_WIDTH_THRESHOLD ||
        (windowWidthDp < SHELL_COMPACT_NARROW_WIDTH_THRESHOLD && scale >= SHELL_COMPACT_NARROW_FONT_SCALE_THRESHOLD)
}

fun shouldScrollCompactNavBar(
    screenWidthDp: Int,
    fontScale: Float,
    largeTypeEnabled: Boolean = false,
): Boolean = shouldScrollCompactNavBar(
    windowWidthDp = screenWidthDp.dp,
    fontScale = fontScale,
    largeTypeEnabled = largeTypeEnabled,
)

@Composable
fun rememberWindowWidthDp(): Dp {
    val density = LocalDensity.current
    val containerWidthPx = LocalWindowInfo.current.containerSize.width
    return with(density) { containerWidthPx.toDp() }
}

@Composable
fun rememberWindowHeightDp(): Dp {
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
fun rememberCompactNavBarAvailableWidthDp(
    viewportWidthDp: Dp = rememberWindowWidthDp(),
): Dp = rememberBookLeadingPaneWidthDp(viewportWidthDp = viewportWidthDp) ?: viewportWidthDp

@Composable
fun rememberShouldScrollCompactNavBar(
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
fun computeAdaptiveRailWidth(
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
fun rememberAdaptiveRailWidth(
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
fun resolvePackRailBaseWidth(packGeometry: LpPackGeometry): Dp {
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

val SHELL_WIDE_TABLET_RAIL_WIDTH_THRESHOLD: Dp = 1024.dp

/**
 * Resolves a pack's wide navigation rail base width with optional wide-tablet expansion
 * (for example, LCARS expanding from `76.dp` to `132.dp` on `>= 1024.dp` non-world tablet
 * viewports while preserving the slim `76.dp` contract on narrower viewports and 3D world mode).
 */
fun resolvePackRailBaseWidthForViewport(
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
fun resolveTextOnlyPackRailBaseWidth(packGeometry: LpPackGeometry): Dp {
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
fun resolveShellChromeElevation(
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
interface AdaptiveCompactNavBarScope : RowScope {
    val isScrollable: Boolean

    @Composable
    fun Modifier.adaptiveItemModifier(
        selected: Boolean,
        minScrollItemWidth: Dp = 48.dp,
    ): Modifier
}

/**
 * Height threshold below which viewports (such as landscape phones and 320x533dp flip phones)
 * are treated as compact-height shells so chrome can compact or dock secondary bars.
 */
val SHELL_COMPACT_HEIGHT_BREAKPOINT = 560.dp

/**
 * Width threshold below which narrow viewports (such as 320dp flip phones) enter the
 * ultra-compact shell tier, omitting decorative header chrome and folding the balance pill.
 */
val SHELL_ULTRA_COMPACT_WIDTH_BREAKPOINT = 360.dp

/**
 * Minimum viewport width at which a compact-height shell switches primary navigation from a
 * bottom bar to a scrollable start rail so landscape phones maximize vertical viewport height.
 */
val SHELL_COMPACT_HEIGHT_RAIL_MIN_WIDTH: Dp = 560.dp

/** Minimum height for a single-line compact-height shell header strip. */
val SHELL_COMPACT_HEADER_MIN_HEIGHT: Dp = 40.dp

/** Maximum height for a single-line compact-height shell header strip (matching 48dp touch targets). */
val SHELL_COMPACT_HEADER_MAX_HEIGHT: Dp = 48.dp

/**
 * Shared compact-height chrome adaptation policy derived from [ShellChromeState.isCompactHeight]
 * and viewport width across all 21 Linkpoint layout shells.
 */
data class ShellCompactHeightPolicy(
    val isCompactHeight: Boolean,
    val useStartRail: Boolean,
    val hideBottomBar: Boolean,
    val collapseHeaderToSingleLine: Boolean,
    val mergeHeaderIntoRail: Boolean,
)
