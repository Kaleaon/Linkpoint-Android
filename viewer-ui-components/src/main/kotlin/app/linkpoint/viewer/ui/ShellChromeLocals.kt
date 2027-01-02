package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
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
val SHELL_NARROW_SPLIT_SCREEN_WIDTH_THRESHOLD: Dp = 320.dp
val ORBITAL_WIDE_CANOPY_MAX_WIDTH: Dp = 360.dp
val LIQUID_GLASS_WIDE_CANOPY_MAX_WIDTH: Dp = 400.dp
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
 * Region-scoped top-leading clearance published by floating overlay shells whose top chrome
 * (such as wide non-split [OrbitalHudShell] canopy and [ParcelAudioBar]) occupies only a bounded
 * leading column rather than the full viewport width.
 *
 * All horizontal measurements are expressed relative to the logical start edge so RTL layouts
 * mirror automatically:
 * - [heightDp]: total vertical depth from the top of the root window (including top safe-area
 *   insets such as the status bar or display cutout when [includesTopSafeArea] is `true`).
 * - [occupiedWidthDp]: horizontal span from the logical start edge of the root window occupied
 *   by the leading chrome (including any start navigation rail inset).
 * - [contentStartOffsetDp]: leading start inset already applied to the destination content
 *   container (such as the floating start rail width), so consumers inside the content container
 *   can compute the occupied leading width relative to their own start edge via
 *   [occupiedContentWidthDp].
 */
@Immutable
data class ShellTopLeadingClearance(
    val heightDp: Dp = 0.dp,
    val occupiedWidthDp: Dp = 0.dp,
    val contentStartOffsetDp: Dp = 0.dp,
    val includesTopSafeArea: Boolean = true,
) {
    val isActive: Boolean
        get() = heightDp > 0.dp && occupiedWidthDp > 0.dp

    /** Occupied horizontal width relative to a container already offset by [contentStartOffsetDp]. */
    val occupiedContentWidthDp: Dp
        get() = (occupiedWidthDp - contentStartOffsetDp).coerceAtLeast(0.dp)

    companion object {
        val Zero: ShellTopLeadingClearance = ShellTopLeadingClearance()
    }
}

/**
 * Resolves the additional top padding needed inside a container that already applies top
 * safe-area padding (such as `WorldStandardHudOverlayHost` via [worldHudOverlayInsetPadding]
 * when [LocalShellOverlayInsets] top is `0.dp`).
 *
 * Subtracts [topSafeAreaInsetDp] when [ShellTopLeadingClearance.includesTopSafeArea] is `true`
 * so status bar and display cutout insets are never double-counted.
 */
fun ShellTopLeadingClearance.resolveUnconsumedTopClearanceDp(
    topSafeAreaInsetDp: Dp,
): Dp {
    if (!isActive) return 0.dp
    val safeTop = if (topSafeAreaInsetDp.value.isFinite()) topSafeAreaInsetDp.coerceAtLeast(0.dp) else 0.dp
    return if (includesTopSafeArea) {
        (heightDp - safeTop).coerceAtLeast(0.dp)
    } else {
        heightDp.coerceAtLeast(0.dp)
    }
}

/**
 * Returns `true` when a horizontally centered overlay of [centeredWidthDp] inside a container
 * of [containerWidthDp] (with optional [startPaddingDp] and [endPaddingDp] shifting its
 * centering box) intersects the leading horizontal clearance span `[0, occupiedLeadingWidthDp]`.
 *
 * All coordinates are measured from the logical start edge so RTL layouts mirror automatically.
 */
fun doesCenteredOverlayIntersectLeadingClearance(
    containerWidthDp: Dp,
    centeredWidthDp: Dp,
    occupiedLeadingWidthDp: Dp,
    startPaddingDp: Dp = 0.dp,
    endPaddingDp: Dp = 0.dp,
): Boolean {
    if (occupiedLeadingWidthDp <= 0.dp || containerWidthDp <= 0.dp) return false
    val safeStartPad = if (startPaddingDp.value.isFinite()) startPaddingDp.coerceAtLeast(0.dp) else 0.dp
    val safeEndPad = if (endPaddingDp.value.isFinite()) endPaddingDp.coerceAtLeast(0.dp) else 0.dp
    val availableWidth = (containerWidthDp - safeStartPad - safeEndPad).coerceAtLeast(0.dp)
    val safeCenteredWidth = if (centeredWidthDp.value.isFinite()) centeredWidthDp.coerceIn(0.dp, availableWidth) else availableWidth
    val overlayStart = safeStartPad + (availableWidth - safeCenteredWidth) / 2f
    return overlayStart < occupiedLeadingWidthDp
}

/**
 * Resolves the effective top clearance in [Dp] for a horizontally centered overlay of
 * [centeredWidthDp] inside a container of [containerWidthDp].
 *
 * When this [ShellTopLeadingClearance] is active and the centered overlay's horizontal span
 * intersects the leading clearance span ([occupiedContentWidthDp] when [useContentRelativeWidth]
 * is `true` for containers already offset by [contentStartOffsetDp], or [occupiedWidthDp] when
 * `false` for full-bleed viewport containers), returns at least
 * `resolveUnconsumedTopClearanceDp(topSafeAreaInsetDp) + clearanceGapDp`. Otherwise returns
 * [baseTopClearanceDp] unchanged.
 */
fun ShellTopLeadingClearance.resolveCenteredOverlayTopClearanceDp(
    baseTopClearanceDp: Dp,
    topSafeAreaInsetDp: Dp,
    containerWidthDp: Dp,
    centeredWidthDp: Dp,
    startPaddingDp: Dp = 0.dp,
    endPaddingDp: Dp = 0.dp,
    clearanceGapDp: Dp = 0.dp,
    useContentRelativeWidth: Boolean = false,
): Dp {
    val safeBase = if (baseTopClearanceDp.value.isFinite()) baseTopClearanceDp.coerceAtLeast(0.dp) else 0.dp
    if (!isActive) return safeBase
    val unconsumedTop = resolveUnconsumedTopClearanceDp(topSafeAreaInsetDp)
    if (unconsumedTop <= 0.dp) return safeBase
    val occupiedLeadingWidthDp = if (useContentRelativeWidth) {
        occupiedContentWidthDp
    } else {
        occupiedWidthDp
    }
    val intersects = doesCenteredOverlayIntersectLeadingClearance(
        containerWidthDp = containerWidthDp,
        centeredWidthDp = centeredWidthDp,
        occupiedLeadingWidthDp = occupiedLeadingWidthDp,
        startPaddingDp = startPaddingDp,
        endPaddingDp = endPaddingDp,
    )
    if (!intersects) return safeBase
    val safeGap = if (clearanceGapDp.value.isFinite()) clearanceGapDp.coerceAtLeast(0.dp) else 0.dp
    return maxOf(safeBase, unconsumedTop + safeGap)
}

/**
 * Computes the effective top clamp in pixels for an overlay rectangle whose horizontal span is
 * `[overlayLeftPx, overlayRightPx]` inside a container of width [containerWidthPx], accounting
 * for a region-scoped top-leading exclusion box of width [leadingOccupiedWidthPx] and vertical
 * depth [leadingClearanceTopPx].
 *
 * In [LayoutDirection.Ltr] the exclusion box occupies `[0, leadingOccupiedWidthPx]`; in
 * [LayoutDirection.Rtl] it mirrors to `[containerWidthPx - leadingOccupiedWidthPx, containerWidthPx]`.
 * When the overlay's horizontal span intersects the exclusion box, returns
 * `maxOf(baseSafeTopPx, leadingClearanceTopPx)`; otherwise returns [baseSafeTopPx].
 */
fun resolveRegionalTopLeadingExclusionClampPx(
    baseSafeTopPx: Float,
    overlayLeftPx: Float,
    overlayRightPx: Float,
    containerWidthPx: Float,
    leadingOccupiedWidthPx: Float,
    leadingClearanceTopPx: Float,
    layoutDirection: LayoutDirection = LayoutDirection.Ltr,
): Float {
    val safeBaseTop = if (baseSafeTopPx.isFinite()) baseSafeTopPx.coerceAtLeast(0f) else 0f
    if (!containerWidthPx.isFinite() || containerWidthPx <= 0f) return safeBaseTop
    if (!leadingOccupiedWidthPx.isFinite() || leadingOccupiedWidthPx <= 0f) return safeBaseTop
    if (!leadingClearanceTopPx.isFinite() || leadingClearanceTopPx <= 0f) return safeBaseTop
    if (!overlayLeftPx.isFinite() || !overlayRightPx.isFinite()) return safeBaseTop
    val spanLeft = minOf(overlayLeftPx, overlayRightPx)
    val spanRight = maxOf(overlayLeftPx, overlayRightPx)
    val clampedOccupiedWidth = leadingOccupiedWidthPx.coerceAtMost(containerWidthPx)
    val intersects = when (layoutDirection) {
        LayoutDirection.Ltr -> spanLeft < clampedOccupiedWidth && spanRight > 0f
        LayoutDirection.Rtl -> spanRight > (containerWidthPx - clampedOccupiedWidth) && spanLeft < containerWidthPx
    }
    return if (intersects) {
        maxOf(safeBaseTop, leadingClearanceTopPx)
    } else {
        safeBaseTop
    }
}

/**
 * Active region-scoped top-leading clearance for floating overlay shells whose top chrome covers
 * only a bounded leading column rather than the full viewport width. Defaults to
 * [ShellTopLeadingClearance.Zero].
 */
val LocalShellTopLeadingClearance = compositionLocalOf { ShellTopLeadingClearance.Zero }

/**
 * Optional callback provided by [Main] so floating overlay shells (and [ShellBodyWithOverlayInsets]
 * when `ParcelAudioBar` expands the leading column) can report their active
 * [ShellTopLeadingClearance] for positioning [TopOverlayStack] below leading chrome only when
 * horizontal bounds intersect.
 */
val LocalShellTopLeadingClearanceReporter = staticCompositionLocalOf<((ShellTopLeadingClearance) -> Unit)?> { null }

/**
 * Region-scoped top-center clearance published by floating overlay shells whose top chrome
 * (such as wide non-split [LiquidGlassShell] canopy and centered [ParcelAudioBar]) occupies only
 * a bounded centered span rather than the full viewport width.
 *
 * All horizontal measurements are expressed relative to the logical start edge so RTL layouts
 * mirror automatically:
 * - [heightDp]: total vertical depth from the top of the root window (including top safe-area
 *   insets such as the status bar or display cutout when [includesTopSafeArea] is `true`).
 * - [occupiedWidthDp]: horizontal width of the centered top chrome capsule.
 * - [contentStartOffsetDp]: leading start inset already applied to the destination content
 *   container (such as the floating start rail width), defining the `[contentStartOffsetDp, W]`
 *   region in which the top-center chrome is horizontally centered.
 */
@Immutable
data class ShellTopCenterClearance(
    val heightDp: Dp = 0.dp,
    val occupiedWidthDp: Dp = 0.dp,
    val contentStartOffsetDp: Dp = 0.dp,
    val includesTopSafeArea: Boolean = true,
) {
    val isActive: Boolean
        get() = heightDp > 0.dp && occupiedWidthDp > 0.dp

    companion object {
        val Zero: ShellTopCenterClearance = ShellTopCenterClearance()
    }
}

/**
 * Resolves the additional top padding needed inside a container that already applies top
 * safe-area padding (such as `WorldStandardHudOverlayHost` via [worldHudOverlayInsetPadding]
 * when [LocalShellOverlayInsets] top is `0.dp`).
 *
 * Subtracts [topSafeAreaInsetDp] when [ShellTopCenterClearance.includesTopSafeArea] is `true`
 * so status bar and display cutout insets are never double-counted.
 */
fun ShellTopCenterClearance.resolveUnconsumedTopClearanceDp(
    topSafeAreaInsetDp: Dp,
): Dp {
    if (!isActive) return 0.dp
    val safeTop = if (topSafeAreaInsetDp.value.isFinite()) topSafeAreaInsetDp.coerceAtLeast(0.dp) else 0.dp
    return if (includesTopSafeArea) {
        (heightDp - safeTop).coerceAtLeast(0.dp)
    } else {
        heightDp.coerceAtLeast(0.dp)
    }
}

/**
 * Returns `true` when a horizontally centered overlay of [centeredWidthDp] inside a container
 * of [containerWidthDp] (with optional [startPaddingDp] and [endPaddingDp] shifting its
 * centering box) intersects the top-center clearance span of width [occupiedCenterWidthDp]
 * centered inside `[contentStartOffsetDp, containerWidthDp]`.
 *
 * All coordinates are measured from the logical start edge so RTL layouts mirror automatically.
 */
fun doesCenteredOverlayIntersectCenterClearance(
    containerWidthDp: Dp,
    centeredWidthDp: Dp,
    occupiedCenterWidthDp: Dp,
    contentStartOffsetDp: Dp = 0.dp,
    startPaddingDp: Dp = 0.dp,
    endPaddingDp: Dp = 0.dp,
): Boolean {
    if (occupiedCenterWidthDp <= 0.dp || containerWidthDp <= 0.dp) return false
    val safeStartPad = if (startPaddingDp.value.isFinite()) startPaddingDp.coerceAtLeast(0.dp) else 0.dp
    val safeEndPad = if (endPaddingDp.value.isFinite()) endPaddingDp.coerceAtLeast(0.dp) else 0.dp
    val availableWidth = (containerWidthDp - safeStartPad - safeEndPad).coerceAtLeast(0.dp)
    val safeCenteredWidth = if (centeredWidthDp.value.isFinite()) centeredWidthDp.coerceIn(0.dp, availableWidth) else availableWidth
    val overlayStart = safeStartPad + (availableWidth - safeCenteredWidth) / 2f
    val overlayEnd = overlayStart + safeCenteredWidth

    val safeContentStart = if (contentStartOffsetDp.value.isFinite()) {
        contentStartOffsetDp.coerceIn(0.dp, containerWidthDp)
    } else {
        0.dp
    }
    val centerAvailableWidth = (containerWidthDp - safeContentStart).coerceAtLeast(0.dp)
    val clampedOccupiedWidth = occupiedCenterWidthDp.coerceAtMost(centerAvailableWidth)
    val clearanceStart = safeContentStart + (centerAvailableWidth - clampedOccupiedWidth) / 2f
    val clearanceEnd = clearanceStart + clampedOccupiedWidth

    return overlayStart < clearanceEnd && overlayEnd > clearanceStart
}

/**
 * Resolves the effective top clearance in [Dp] for a horizontally centered overlay of
 * [centeredWidthDp] inside a container of [containerWidthDp].
 *
 * When this [ShellTopCenterClearance] is active and the centered overlay's horizontal span
 * intersects the top-center clearance span (with [contentStartOffsetDp] omitted when
 * [useContentRelativeWidth] is `true` for containers already offset by [contentStartOffsetDp]),
 * returns at least `resolveUnconsumedTopClearanceDp(topSafeAreaInsetDp) + clearanceGapDp`.
 * Otherwise returns [baseTopClearanceDp] unchanged.
 */
fun ShellTopCenterClearance.resolveCenteredOverlayTopClearanceDp(
    baseTopClearanceDp: Dp,
    topSafeAreaInsetDp: Dp,
    containerWidthDp: Dp,
    centeredWidthDp: Dp,
    startPaddingDp: Dp = 0.dp,
    endPaddingDp: Dp = 0.dp,
    clearanceGapDp: Dp = 0.dp,
    useContentRelativeWidth: Boolean = false,
): Dp {
    val safeBase = if (baseTopClearanceDp.value.isFinite()) baseTopClearanceDp.coerceAtLeast(0.dp) else 0.dp
    if (!isActive) return safeBase
    val unconsumedTop = resolveUnconsumedTopClearanceDp(topSafeAreaInsetDp)
    if (unconsumedTop <= 0.dp) return safeBase
    val intersects = doesCenteredOverlayIntersectCenterClearance(
        containerWidthDp = containerWidthDp,
        centeredWidthDp = centeredWidthDp,
        occupiedCenterWidthDp = occupiedWidthDp,
        contentStartOffsetDp = if (useContentRelativeWidth) 0.dp else contentStartOffsetDp,
        startPaddingDp = startPaddingDp,
        endPaddingDp = endPaddingDp,
    )
    if (!intersects) return safeBase
    val safeGap = if (clearanceGapDp.value.isFinite()) clearanceGapDp.coerceAtLeast(0.dp) else 0.dp
    return maxOf(safeBase, unconsumedTop + safeGap)
}

/**
 * Computes the effective top clamp in pixels for an overlay rectangle whose horizontal span is
 * `[overlayLeftPx, overlayRightPx]` inside a container of width [containerWidthPx], accounting
 * for a region-scoped top-center exclusion box of width [centerOccupiedWidthPx] centered inside
 * the logical post-rail region `[contentStartOffsetPx, containerWidthPx]` with vertical depth
 * [centerClearanceTopPx].
 *
 * In [LayoutDirection.Ltr] the logical span maps directly to physical pixels; in
 * [LayoutDirection.Rtl] it mirrors around `containerWidthPx`. When the overlay's horizontal
 * span intersects the exclusion box, returns `maxOf(baseSafeTopPx, centerClearanceTopPx)`;
 * otherwise returns [baseSafeTopPx].
 */
fun resolveRegionalTopCenterExclusionClampPx(
    baseSafeTopPx: Float,
    overlayLeftPx: Float,
    overlayRightPx: Float,
    containerWidthPx: Float,
    centerOccupiedWidthPx: Float,
    centerClearanceTopPx: Float,
    contentStartOffsetPx: Float = 0f,
    layoutDirection: LayoutDirection = LayoutDirection.Ltr,
): Float {
    val safeBaseTop = if (baseSafeTopPx.isFinite()) baseSafeTopPx.coerceAtLeast(0f) else 0f
    if (!containerWidthPx.isFinite() || containerWidthPx <= 0f) return safeBaseTop
    if (!centerOccupiedWidthPx.isFinite() || centerOccupiedWidthPx <= 0f) return safeBaseTop
    if (!centerClearanceTopPx.isFinite() || centerClearanceTopPx <= 0f) return safeBaseTop
    if (!overlayLeftPx.isFinite() || !overlayRightPx.isFinite()) return safeBaseTop
    val spanLeft = minOf(overlayLeftPx, overlayRightPx)
    val spanRight = maxOf(overlayLeftPx, overlayRightPx)
    val clampedStartOffset = if (contentStartOffsetPx.isFinite()) {
        contentStartOffsetPx.coerceIn(0f, containerWidthPx)
    } else {
        0f
    }
    val availableWidth = (containerWidthPx - clampedStartOffset).coerceAtLeast(0f)
    val clampedOccupiedWidth = centerOccupiedWidthPx.coerceAtMost(availableWidth)
    val logicalStart = clampedStartOffset + (availableWidth - clampedOccupiedWidth) * 0.5f
    val logicalEnd = logicalStart + clampedOccupiedWidth
    val exclusionLeft = when (layoutDirection) {
        LayoutDirection.Ltr -> logicalStart
        LayoutDirection.Rtl -> containerWidthPx - logicalEnd
    }
    val exclusionRight = when (layoutDirection) {
        LayoutDirection.Ltr -> logicalEnd
        LayoutDirection.Rtl -> containerWidthPx - logicalStart
    }
    val intersects = spanLeft < exclusionRight && spanRight > exclusionLeft
    return if (intersects) {
        maxOf(safeBaseTop, centerClearanceTopPx)
    } else {
        safeBaseTop
    }
}

/**
 * Active region-scoped top-center clearance for floating overlay shells whose top chrome covers
 * only a bounded centered span rather than the full viewport width. Defaults to
 * [ShellTopCenterClearance.Zero].
 */
val LocalShellTopCenterClearance = compositionLocalOf { ShellTopCenterClearance.Zero }

/**
 * Optional callback provided by [Main] so floating overlay shells (and [ShellBodyWithOverlayInsets]
 * when `ParcelAudioBar` expands the centered column) can report their active
 * [ShellTopCenterClearance] for positioning [TopOverlayStack] below centered chrome only when
 * horizontal bounds intersect.
 */
val LocalShellTopCenterClearanceReporter = staticCompositionLocalOf<((ShellTopCenterClearance) -> Unit)?> { null }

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
 * Indicates whether the active split host has collapsed its secondary pane, allowing outer
 * `BOOK` shell chrome to unclamp to full width on non-occluding flexible foldables while
 * staying bounded to the leading half-pane on occluding dual-screen hinges.
 */
val LocalBookSplitCollapsed = compositionLocalOf { false }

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
 * [glassEnabled], optional [paletteShadowElevation], and [highContrast].
 * Flat (`ShadowPolicy.NONE`), beveled (`ShadowPolicy.BEVEL`), and active shader-backed
 * (`SurfaceTreatment.FROSTED` / `SurfaceTreatment.GLOSS` with [glassEnabled] `true`)
 * surfaces suppress drop shadows (`0.dp`), while opaque elevated surfaces apply [cardElevation]
 * (or the clamped [paletteShadowElevation] when [highContrast] is `false`).
 */
fun resolveShellChromeElevation(
    shadowPolicy: ShadowPolicy,
    cardElevation: Dp,
    surfaceTreatment: SurfaceTreatment = SurfaceTreatment.STANDARD,
    glassEnabled: Boolean = true,
    paletteShadowElevation: Dp = 0.dp,
    highContrast: Boolean = false,
): Dp = if (glassEnabled && surfaceTreatment.usesShaderBackdrop()) {
    0.dp
} else {
    when (shadowPolicy) {
        ShadowPolicy.NONE -> 0.dp

        ShadowPolicy.BEVEL -> 0.dp

        ShadowPolicy.ELEVATED -> if (highContrast) {
            cardElevation
        } else {
            maxOf(
                cardElevation,
                app.linkpoint.viewer.theme.clampPaletteShadowElevation(paletteShadowElevation),
            )
        }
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
