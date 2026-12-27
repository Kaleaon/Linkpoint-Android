package app.linkpoint.viewer.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import androidx.window.layout.WindowLayoutInfo
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.theme.LocalLargeTypeEnabled
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.effectiveFontScale
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlin.math.roundToInt

/** Physical foldable posture classification derived from Jetpack WindowManager [FoldingFeature]. */
enum class DevicePostureKind {
    FLAT,
    TABLETOP,
    BOOK,
}

/** Hinge bounds in window coordinates (pixels). */
data class HingeBoundsPx(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
) {
    val width: Int get() = (right - left).coerceAtLeast(0)
    val height: Int get() = (bottom - top).coerceAtLeast(0)
}

/** Observed window posture state exposed through [LocalWindowPosture]. */
data class WindowPostureState(
    val kind: DevicePostureKind = DevicePostureKind.FLAT,
    val hingeBoundsPx: HingeBoundsPx? = null,
    val isSeparating: Boolean = false,
    val occlusionType: FoldingFeature.OcclusionType = FoldingFeature.OcclusionType.NONE,
    val foldState: FoldingFeature.State = FoldingFeature.State.FLAT,
) {
    val isTabletop: Boolean
        get() = kind == DevicePostureKind.TABLETOP && isSeparating && hingeBoundsPx != null

    val isBook: Boolean
        get() = kind == DevicePostureKind.BOOK && isSeparating && hingeBoundsPx != null

    val isOccluding: Boolean
        get() = occlusionType == FoldingFeature.OcclusionType.FULL

    companion object {
        val FLAT = WindowPostureState()
    }
}

/** Active split-cockpit layout mode combining posture state and available viewport width. */
enum class SplitCockpitMode {
    NONE,
    WIDE_HORIZONTAL,
    PORTRAIT_STACKED,
    TABLETOP,
    BOOK,
    DESKTOP_FLOATERS,
    ;

    internal val isDockedSplitCockpit: Boolean
        get() = when (this) {
            WIDE_HORIZONTAL,
            PORTRAIT_STACKED,
            TABLETOP,
            BOOK,
            -> true

            NONE,
            DESKTOP_FLOATERS,
            -> false
        }
}

/**
 * Pixel geometry for docking the 3D world viewport and supporting cockpit pane on opposite sides
 * of a foldable hinge within a local layout container.
 */
data class HingeSplitGeometry(
    val leadingSizePx: Float,
    val hingeGapPx: Float,
    val trailingSizePx: Float,
)

/**
 * Logical start/end pixel geometry for a horizontal (`BOOK`) foldable split resolved for a
 * specific [LayoutDirection].
 *
 * In [LayoutDirection.Ltr], [startSizePx] maps to physical-left [HingeSplitGeometry.leadingSizePx]
 * and [endSizePx] maps to physical-right [HingeSplitGeometry.trailingSizePx]. In
 * [LayoutDirection.Rtl], [startSizePx] maps to physical-right [HingeSplitGeometry.trailingSizePx]
 * and [endSizePx] maps to physical-left [HingeSplitGeometry.leadingSizePx] so mirrored Compose
 * `Row` children and `Alignment.TopStart` chrome stay aligned with the physical hinge.
 */
internal data class DirectionalHingeSplitGeometry(
    val startSizePx: Float,
    val hingeGapPx: Float,
    val endSizePx: Float,
)

/** Vertical anchor for non-blocking hinge-safe overlays (toasts, banners, chips, and snackbars). */
enum class HingeSafeOverlayVerticalAnchor {
    /** Top-anchored overlays (toasts, banners, status chips): upper pane in `TABLETOP`. */
    TOP,

    /** Bottom-anchored overlays (snackbars): lower pane in `TABLETOP`. */
    BOTTOM,
}

/** Horizontal anchor for non-blocking hinge-safe overlays in `BOOK` posture. */
enum class HingeSafeOverlayHorizontalAnchor {
    /** Start-aligned overlays: physical left pane in LTR, physical right pane in RTL. */
    LEADING,

    /** End-aligned or centered overlays: physical right pane in LTR, physical left pane in RTL. */
    TRAILING,
}

/**
 * Pixel rectangle inside the host container representing the hinge-safe placement pane for modal
 * overlays (dialogs, bottom/side sheets, and system dialog sheets).
 *
 * When [isConstrained] is `false` (flat posture or unusable hinge geometry), the rectangle spans
 * the full container `[0, 0, widthPx, heightPx]`.
 */
data class ModalSafePanePx(
    val leftPx: Float,
    val topPx: Float,
    val widthPx: Float,
    val heightPx: Float,
    val isConstrained: Boolean,
    val postureKind: DevicePostureKind = DevicePostureKind.FLAT,
    val isRelocatedAboveHinge: Boolean = false,
) {
    val rightPx: Float get() = leftPx + widthPx
    val bottomPx: Float get() = topPx + heightPx
}

/**
 * Physical pixel window insets already covered by the opposite foldable pane and hinge gap
 * surrounding a constrained [ModalSafePanePx] inside [HingeSafeModalFrame].
 */
internal data class HingeSafeConsumedInsetsPx(
    val leftPx: Int = 0,
    val topPx: Int = 0,
    val rightPx: Int = 0,
    val bottomPx: Int = 0,
) {
    val hasAny: Boolean
        get() = leftPx > 0 || topPx > 0 || rightPx > 0 || bottomPx > 0

    companion object {
        val ZERO = HingeSafeConsumedInsetsPx()
    }
}

internal const val MEDIUM_WIDTH_BREAKPOINT_DP = 600f
internal val MEDIUM_WIDTH_BREAKPOINT: Dp = MEDIUM_WIDTH_BREAKPOINT_DP.dp
internal const val COMPACT_PHONE_MAX_WIDTH_DP = MEDIUM_WIDTH_BREAKPOINT_DP
internal const val TWO_PANE_MIN_WIDTH_DP = MEDIUM_WIDTH_BREAKPOINT_DP
internal const val WIDE_RAIL_MIN_WIDTH_DP = LpLayoutModel.NARROW_BREAKPOINT_DP.toFloat()
internal const val PORTRAIT_TABLET_SPLIT_MIN_WIDTH_DP = 768f
internal const val PORTRAIT_TABLET_SPLIT_MIN_HEIGHT_DP = 900f
internal const val TABLET_HUD_MIN_WIDTH_DP = 800f
internal const val WIDE_SPLIT_MIN_WIDTH_DP = 840f
internal const val BOOK_WIDE_NAV_CHROME_MIN_WIDTH_DP = 840f
internal const val DESKTOP_FLOATERS_MIN_WIDTH_DP = 1440f
internal const val COMPACT_HEIGHT_MIN_DP = 480f
internal const val COMPACT_MIN_CREASE_GAP_DP = 8f
internal const val DESKTOP_SHEET_MIN_WIDTH_DP = 1024f
internal const val HEADER_COLLAPSE_FONT_SCALE_THRESHOLD = 1.3f
internal const val LARGE_FONT_COLLAPSE_SCALE_THRESHOLD = 1.5f
internal val ADAPTIVE_TWO_COLUMN_MIN_WIDTH: Dp = 340.dp
internal val COMPACT_AXIS_ROW_MIN_WIDTH: Dp = 360.dp
internal val EXPANDED_TOOLBAR_HEADER_MIN_WIDTH: Dp = 680.dp
internal const val DEFAULT_MIN_CREASE_GAP_DP = 16f
internal const val DEFAULT_MIN_PANE_SIZE_DP = 120f
internal const val DEFAULT_MIN_TABLETOP_IME_PANE_HEIGHT_DP = 200f
internal const val BOOK_MIN_PANE_WIDTH_DP = 240f
internal const val FRIEND_DETAIL_PANE_WIDTH_FRACTION = 0.38f
internal val FRIEND_DETAIL_PANE_MIN_WIDTH: Dp = 220.dp
internal val FRIEND_DETAIL_PANE_MAX_WIDTH: Dp = 340.dp
internal val FRIEND_LIST_MIN_PRIMARY_WIDTH: Dp = 360.dp
internal const val GROUP_ROSTER_PANE_WIDTH_FRACTION = 0.36f
internal val GROUP_ROSTER_PANE_MIN_WIDTH: Dp = 200.dp
internal val GROUP_ROSTER_PANE_MAX_WIDTH: Dp = 280.dp
internal val GROUP_TRANSCRIPT_MIN_PRIMARY_WIDTH: Dp = 370.dp
internal val NARROW_CARD_STACK_MIN_WIDTH: Dp = 280.dp
internal val COMPACT_ACTION_ROW_STACK_MIN_WIDTH: Dp = 300.dp
internal val COMPACT_ROSTER_ROW_MIN_WIDTH: Dp = 220.dp
internal val COMPACT_MODERATION_ROSTER_ROW_MIN_WIDTH: Dp = 260.dp
internal val COMPACT_STRIP_MAX_WIDTH: Dp = 360.dp
internal val WIDE_DIAGRAM_MIN_WIDTH: Dp = 520.dp
internal val LOGIN_TOP_BAR_WRAP_MIN_WIDTH: Dp = 480.dp
internal val WIDE_MESH_UPLOAD_SPLIT_MIN_WIDTH: Dp = 820.dp
internal val MAP_ZOOM_VERTICAL_MAX_WIDTH: Dp = 224.dp
internal val MAP_ZOOM_HORIZONTAL_MAX_WIDTH: Dp = 300.dp
internal val PLANET_UPPER_DOCK_TWO_ROW_MAX_WIDTH: Dp = 400.dp
internal val COMPACT_WORLD_OVERLAY_MIN_WIDTH: Dp = 340.dp
internal val COMPACT_WORLD_OVERLAY_MIN_HEIGHT: Dp = 420.dp
internal val COMPACT_ALT_MONITOR_FEED_MIN_HEIGHT: Dp = 380.dp
internal val COMPACT_INSPECTOR_CALLOUT_ROW_MIN_HEIGHT: Dp = 120.dp
internal val COMPACT_FOOTER_FOLD_MIN_HEIGHT: Dp = 420.dp
internal val COMPACT_SEARCH_HEADER_FOLD_MIN_HEIGHT: Dp = 480.dp
internal val COMPACT_DEBUG_FILTER_STACK_MIN_WIDTH: Dp = 400.dp
internal val COMPACT_DEBUG_ROW_VALUE_STACK_MIN_WIDTH: Dp = 360.dp
internal val COMPACT_LOCAL_TRANSCRIPT_HEADER_FOLD_MIN_HEIGHT: Dp = 280.dp
internal val COMPACT_GROUP_DETAIL_BOTTOM_ACTIONS_FOLD_MIN_HEIGHT: Dp = 280.dp
internal val COMPACT_DESTINATIONS_SCROLL_MIN_HEIGHT: Dp = 460.dp
internal val COMPACT_SCRIPT_EDITOR_BODY_SCROLL_MIN_HEIGHT: Dp = 280.dp
internal val COMPACT_MAP_SEARCH_HUD_SIDE_BY_SIDE_MAX_HEIGHT: Dp = 220.dp
internal val COMPACT_MAP_SEARCH_HUD_MIN_WIDTH: Dp = 340.dp
internal val COMPACT_DISCONNECT_LIST_MIN_HEIGHT: Dp = 360.dp
internal val COMPACT_HUD_OVERLAY_MAX_HEIGHT_BUDGET: Dp = 140.dp
internal val COMPACT_DPAD_TOOLBAR_MIN_HEIGHT: Dp = 400.dp

/**
 * Computes a bounded proportional width for a secondary side pane inside a two-pane container
 * of [containerWidth].
 *
 * The proportional target (`containerWidth * fraction`) is clamped to `[minWidth, maxWidth]` and
 * further capped so the primary pane retains at least [minPrimaryWidth] (accounting for
 * [dividerWidth]) whenever the container is wide enough to satisfy the primary floor.
 */
internal fun computeAdaptiveSidePaneWidth(
    containerWidth: Dp,
    fraction: Float,
    minWidth: Dp,
    maxWidth: Dp,
    minPrimaryWidth: Dp = 0.dp,
    dividerWidth: Dp = 1.dp,
): Dp {
    val safeContainer = containerWidth.coerceAtLeast(0.dp)
    val safeFraction = if (fraction.isFinite()) fraction.coerceIn(0f, 1f) else 0f
    val safeMin = minWidth.coerceAtLeast(0.dp)
    val safeMax = maxWidth.coerceAtLeast(safeMin)
    val safeDivider = dividerWidth.coerceAtLeast(0.dp)
    val safeMinPrimary = minPrimaryWidth.coerceAtLeast(0.dp)

    val proportional = safeContainer * safeFraction
    val clamped = proportional.coerceIn(safeMin, safeMax)
    val maxAllowedByPrimary = (safeContainer - safeDivider - safeMinPrimary).coerceAtLeast(0.dp)
    return minOf(clamped, maxAllowedByPrimary)
}

/**
 * Returns `true` when running in a ChromeOS, desktop PC, or Android freeform windowing
 * environment where multi-window Desktop Floaters should default to enabled on `>= 1440dp`
 * flat viewports.
 */
internal fun isDesktopFreeformEnvironment(context: Context): Boolean {
    val pm = runCatching { context.packageManager }.getOrNull() ?: return false
    return runCatching {
        pm.hasSystemFeature(PackageManager.FEATURE_PC) ||
            pm.hasSystemFeature(PackageManager.FEATURE_FREEFORM_WINDOW_MANAGEMENT) ||
            pm.hasSystemFeature("org.chromium.arc") ||
            pm.hasSystemFeature("org.chromium.arc.device_management")
    }.getOrDefault(false)
}

/**
 * Shared window-level adaptive layout classification combining window width, window height,
 * and physical foldable [WindowPostureState].
 *
 * Height classification is derived from the top-level window container (`LocalWindowInfo`),
 * never inner `BoxWithConstraints.maxHeight`, so opening the soft keyboard on a tablet does
 * not collapse multi-pane screens mid-edit.
 */
data class WindowLayoutClass(
    val widthDp: Float,
    val heightDp: Float,
    val posture: WindowPostureState = WindowPostureState.FLAT,
) {
    val isCompactHeight: Boolean
        get() = heightDp < COMPACT_HEIGHT_MIN_DP

    val supportsTwoPane: Boolean
        get() = !isCompactHeight && widthDp >= TWO_PANE_MIN_WIDTH_DP

    val supportsWideSplit: Boolean
        get() = posture.isTabletop ||
            posture.isBook ||
            (!isCompactHeight && widthDp >= WIDE_SPLIT_MIN_WIDTH_DP)

    val supportsSideSheet: Boolean
        get() = !isCompactHeight && widthDp >= TWO_PANE_MIN_WIDTH_DP

    /**
     * Evaluates two-pane eligibility for a screen or panel with [containerWidthDp], combining
     * the window-level compact-height guard with the container's available width.
     */
    fun supportsTwoPaneForContainer(containerWidthDp: Dp): Boolean = !isCompactHeight && containerWidthDp.value >= TWO_PANE_MIN_WIDTH_DP

    /**
     * Evaluates whether a hosted screen may open an internal horizontal two-pane split for
     * [containerWidthDp].
     *
     * Returns `false` in [WindowPostureState.isBook] and [WindowPostureState.isTabletop] postures
     * so non-hinge-aware internal rows never span a vertical or horizontal hinge, whenever
     * [inSplitCockpitPane] is `true` so screens docked inside an [AdaptiveSplitCockpitPane] or
     * secondary split pane stay single-column, and whenever [splitSelection] reports an active
     * [NonWorldSplitHost] secondary pane so hosted screens fill the 56% primary pane cleanly
     * instead of nesting a three-pane split. When the host split pane is collapsed or absent
     * (`false` or `null`) outside `BOOK`/`TABLETOP` postures and not inside a split cockpit pane,
     * delegates to [supportsTwoPaneForContainer].
     */
    fun canUseInternalTwoPaneSplit(
        containerWidthDp: Dp,
        splitSelection: NonWorldSplitSelectionState? = null,
        inSplitCockpitPane: Boolean = false,
    ): Boolean = if (
        posture.isBook ||
        posture.isTabletop ||
        inSplitCockpitPane ||
        splitSelection?.isSplitSecondaryPaneVisible == true ||
        splitSelection?.isSplitDetailPaneActive == true
    ) {
        false
    } else {
        supportsTwoPaneForContainer(containerWidthDp)
    }

    companion object {
        /** Safe flat-portrait phone default for isolated Compose tests that do not mount `Root`. */
        val DEFAULT = WindowLayoutClass(
            widthDp = 412f,
            heightDp = 915f,
            posture = WindowPostureState.FLAT,
        )
    }
}

/** Classifies window dimensions and [posture] into a shared [WindowLayoutClass]. */
internal fun classifyWindowLayout(
    widthDp: Float,
    heightDp: Float,
    posture: WindowPostureState = WindowPostureState.FLAT,
): WindowLayoutClass = WindowLayoutClass(
    widthDp = widthDp,
    heightDp = heightDp,
    posture = posture,
)

/** Geometric window orientation derived from container width and height in dp. */
enum class WindowOrientation {
    PORTRAIT,
    LANDSCAPE,
    SQUARE,
}

/** Semantic adaptive sheet presentation tier derived from window width in dp. */
enum class AdaptiveSheetTier {
    /** Compact phone (`< 600dp`): modal bottom sheet. */
    COMPACT,

    /** Tablet / foldable (`600..1023dp`): trailing side sheet. */
    TABLET,

    /** Large tablet / desktop (`>= 1024dp`): centered modal dialog. */
    DESKTOP,
}

/**
 * Centralized orientation-aware window classification replacing scattered raw width checks across
 * Linkpoint's shell, split cockpit, non-world split host, World HUD, and login screen.
 */
data class LinkpointWindowClass(
    val widthDp: Float,
    val heightDp: Float,
    val orientation: WindowOrientation,
    val posture: WindowPostureState = WindowPostureState.FLAT,
    val effectiveFontScale: Float = 1.0f,
    val isCompactPhone: Boolean,
    val useWideRail: Boolean,
    val useTabletHud: Boolean,
    val allowSplitCockpit: Boolean,
    val allowNonWorldSplit: Boolean,
    val allowLoginSplit: Boolean,
    val collapseHeaderActions: Boolean,
    val adaptiveSheetTier: AdaptiveSheetTier,
    val splitMode: SplitCockpitMode,
) {
    val isPortrait: Boolean
        get() = orientation == WindowOrientation.PORTRAIT

    val isLandscape: Boolean
        get() = orientation == WindowOrientation.LANDSCAPE

    val isPortraitTablet: Boolean
        get() = isPortrait &&
            widthDp >= PORTRAIT_TABLET_SPLIT_MIN_WIDTH_DP &&
            heightDp >= PORTRAIT_TABLET_SPLIT_MIN_HEIGHT_DP

    companion object {
        val COMPACT_DEFAULT: LinkpointWindowClass = classifyLinkpointWindowClass(
            widthDp = 411f,
            heightDp = 891f,
            posture = WindowPostureState.FLAT,
        )
    }
}
val LocalWindowPosture = compositionLocalOf { WindowPostureState.FLAT }

val LocalWindowLayoutClass = compositionLocalOf { WindowLayoutClass.DEFAULT }

/**
 * Ambient [LinkpointWindowClass] provided at the root of [LinkpointApp].
 *
 * Defaults to `null` so standalone composable tests that do not wrap content in [LinkpointApp]
 * automatically compute a live window class via [currentLinkpointWindowClass].
 */
val LocalLinkpointWindowClass = compositionLocalOf<LinkpointWindowClass?> { null }

/**
 * Pure orientation-aware classifier mapping window dimensions, foldable [posture], and font scale
 * into a [LinkpointWindowClass].
 *
 * - Wide rail activates at `>= 720dp` (aligned with [LpLayoutModel.NARROW_BREAKPOINT_DP]), except
 *   on book-posture foldables below `840dp` where wide rail is deferred so the leading pane keeps
 *   the full left half beside the vertical hinge.
 * - Tablet HUD activates at `>= 800dp`; compact phone HUD applies below `600dp`.
 * - Split layouts activate for separating `TABLETOP`/`BOOK` postures, portrait tablets
 *   (`>= 768dp` wide and `>= 900dp` tall, routing to [SplitCockpitMode.PORTRAIT_STACKED] when
 *   available width is below `840dp`), and landscape/square tablets (`>= 840dp` wide and
 *   `>= 480dp` tall).
 * - Header actions stay expanded on wide and portrait-tablet viewports (`>= 720dp`) unless
 *   `effectiveFontScale(fontScale, largeTypeEnabled) > 1.3f`.
 */
internal fun classifyLinkpointWindowClass(
    widthDp: Float,
    heightDp: Float,
    posture: WindowPostureState = WindowPostureState.FLAT,
    fontScale: Float = 1.0f,
    largeTypeEnabled: Boolean = false,
    desktopFloatersEnabled: Boolean = false,
): LinkpointWindowClass {
    val safeWidth = widthDp.coerceAtLeast(0f)
    val safeHeight = heightDp.coerceAtLeast(0f)
    val orientation = when {
        safeHeight > safeWidth -> WindowOrientation.PORTRAIT
        safeWidth > safeHeight -> WindowOrientation.LANDSCAPE
        else -> WindowOrientation.SQUARE
    }
    val isCompactHeight = safeHeight < COMPACT_HEIGHT_MIN_DP
    val isPortraitTablet = orientation == WindowOrientation.PORTRAIT &&
        safeWidth >= PORTRAIT_TABLET_SPLIT_MIN_WIDTH_DP &&
        safeHeight >= PORTRAIT_TABLET_SPLIT_MIN_HEIGHT_DP
    val splitMode = when {
        posture.isTabletop -> SplitCockpitMode.TABLETOP

        posture.isBook -> SplitCockpitMode.BOOK

        desktopFloatersEnabled &&
            !isCompactHeight &&
            safeWidth >= DESKTOP_FLOATERS_MIN_WIDTH_DP -> SplitCockpitMode.DESKTOP_FLOATERS

        !isCompactHeight && safeWidth >= WIDE_SPLIT_MIN_WIDTH_DP -> SplitCockpitMode.WIDE_HORIZONTAL

        isPortraitTablet -> SplitCockpitMode.PORTRAIT_STACKED

        else -> SplitCockpitMode.NONE
    }
    val effectiveScale = effectiveFontScale(fontScale, largeTypeEnabled)
    val isCompactPhone = safeWidth < COMPACT_PHONE_MAX_WIDTH_DP
    val useWideRail = shouldUseWideNavChrome(availWidthDp = safeWidth, posture = posture)
    val useTabletHud = safeWidth >= TABLET_HUD_MIN_WIDTH_DP && !isCompactHeight
    val splitAllowed = splitMode != SplitCockpitMode.NONE
    val collapseHeaderActions = !useWideRail || effectiveScale > HEADER_COLLAPSE_FONT_SCALE_THRESHOLD
    val adaptiveSheetTier = when {
        safeWidth < COMPACT_PHONE_MAX_WIDTH_DP -> AdaptiveSheetTier.COMPACT
        safeWidth < DESKTOP_SHEET_MIN_WIDTH_DP -> AdaptiveSheetTier.TABLET
        else -> AdaptiveSheetTier.DESKTOP
    }
    return LinkpointWindowClass(
        widthDp = safeWidth,
        heightDp = safeHeight,
        orientation = orientation,
        posture = posture,
        effectiveFontScale = effectiveScale,
        isCompactPhone = isCompactPhone,
        useWideRail = useWideRail,
        useTabletHud = useTabletHud,
        allowSplitCockpit = splitAllowed,
        allowNonWorldSplit = splitAllowed,
        allowLoginSplit = splitAllowed,
        collapseHeaderActions = collapseHeaderActions,
        adaptiveSheetTier = adaptiveSheetTier,
        splitMode = splitMode,
    )
}

/**
 * Pure classification helper mapping folding-feature flags and window-coordinate hinge bounds
 * into a [WindowPostureState].
 */
internal fun classifyFoldingFeature(
    isHalfOpened: Boolean,
    isSeparating: Boolean,
    isHorizontal: Boolean,
    bounds: HingeBoundsPx,
    occlusionType: FoldingFeature.OcclusionType = FoldingFeature.OcclusionType.NONE,
    foldState: FoldingFeature.State = if (isHalfOpened) {
        FoldingFeature.State.HALF_OPENED
    } else {
        FoldingFeature.State.FLAT
    },
): WindowPostureState {
    val separatingPosture = isSeparating || isHalfOpened
    if (!separatingPosture) {
        return WindowPostureState.FLAT
    }
    val kind = if (isHorizontal) DevicePostureKind.TABLETOP else DevicePostureKind.BOOK
    return WindowPostureState(
        kind = kind,
        hingeBoundsPx = bounds,
        isSeparating = true,
        occlusionType = occlusionType,
        foldState = foldState,
    )
}

/** Classifies a Jetpack WindowManager [WindowLayoutInfo] into a [WindowPostureState]. */
internal fun classifyWindowLayoutInfo(layoutInfo: WindowLayoutInfo): WindowPostureState {
    val foldingFeatures = layoutInfo.displayFeatures.filterIsInstance<FoldingFeature>()
    val activeFeature =
        foldingFeatures.firstOrNull {
            it.isSeparating || it.state == FoldingFeature.State.HALF_OPENED
        } ?: return WindowPostureState.FLAT
    val rect = activeFeature.bounds
    return classifyFoldingFeature(
        isHalfOpened = activeFeature.state == FoldingFeature.State.HALF_OPENED,
        isSeparating = activeFeature.isSeparating,
        isHorizontal = activeFeature.orientation == FoldingFeature.Orientation.HORIZONTAL,
        bounds = HingeBoundsPx(
            left = rect.left,
            top = rect.top,
            right = rect.right,
            bottom = rect.bottom,
        ),
        occlusionType = activeFeature.occlusionType,
        foldState = activeFeature.state,
    )
}

/**
 * Returns the minimum crease/hinge gap in dp for [posture].
 *
 * Opaque physical hinges (`FULL` occlusion) preserve the full [DEFAULT_MIN_CREASE_GAP_DP] floor
 * (in addition to their reported physical bounds), while seamless flexible creases (`NONE`) use
 * [COMPACT_MIN_CREASE_GAP_DP] so narrow book panes keep maximum usable width.
 */
internal fun resolveMinHingeGapDp(posture: WindowPostureState): Float = if (posture.isOccluding) {
    DEFAULT_MIN_CREASE_GAP_DP
} else {
    COMPACT_MIN_CREASE_GAP_DP
}

/**
 * Resolves whether `LinkpointNavChromeShell` should render a wide left navigation rail.
 *
 * Separating tabletop foldables (`posture.isTabletop`) always suppress the wide rail so vertical
 * chrome never crosses the horizontal hinge. Flat viewports switch to the wide rail at
 * [WIDE_RAIL_MIN_WIDTH_DP] (720dp, aligned with [LpLayoutModel.NARROW_BREAKPOINT_DP]).
 * Book-posture foldables below [BOOK_WIDE_NAV_CHROME_MIN_WIDTH_DP] (840dp) stay in compact
 * bottom navigation so the leading split pane keeps the full left half beside the vertical hinge.
 */
internal fun shouldUseWideNavChrome(
    availWidthDp: Float,
    posture: WindowPostureState,
): Boolean = when {
    posture.isTabletop -> false
    posture.isBook && availWidthDp < BOOK_WIDE_NAV_CHROME_MIN_WIDTH_DP -> false
    else -> availWidthDp >= WIDE_RAIL_MIN_WIDTH_DP
}

/**
 * Resolves the active [SplitCockpitMode] from the centralized [LinkpointWindowClass], whether
 * Desktop Floaters mode is enabled, and the post-rail [containerWidthDp] available to the split
 * host.
 *
 * Compact-height and portrait-tablet checks are derived from [LinkpointWindowClass] (window-level
 * dimensions from `LocalWindowInfo`), while flat [SplitCockpitMode.WIDE_HORIZONTAL] eligibility is
 * gated by [containerWidthDp] `>= 840dp` so wide navigation rails never squeeze side-by-side panes.
 */
internal fun resolveSplitCockpitMode(
    windowClass: LinkpointWindowClass,
    desktopFloatersEnabled: Boolean = false,
    containerWidthDp: Float = windowClass.widthDp,
): SplitCockpitMode {
    val safeContainerWidth = containerWidthDp.coerceAtLeast(0f)
    val isCompactHeight = windowClass.heightDp < COMPACT_HEIGHT_MIN_DP
    return when {
        windowClass.posture.isTabletop -> SplitCockpitMode.TABLETOP

        windowClass.posture.isBook -> SplitCockpitMode.BOOK

        desktopFloatersEnabled &&
            !isCompactHeight &&
            windowClass.widthDp >= DESKTOP_FLOATERS_MIN_WIDTH_DP -> SplitCockpitMode.DESKTOP_FLOATERS

        !isCompactHeight && safeContainerWidth >= WIDE_SPLIT_MIN_WIDTH_DP -> SplitCockpitMode.WIDE_HORIZONTAL

        windowClass.isPortraitTablet -> SplitCockpitMode.PORTRAIT_STACKED

        else -> SplitCockpitMode.NONE
    }
}

internal const val PORTRAIT_STACKED_IME_FOCUSED_WEIGHT = 0.64f
internal const val PORTRAIT_STACKED_IME_UNFOCUSED_WEIGHT = 0.36f

internal data class SplitPaneWeights(
    val primaryWeight: Float,
    val secondaryWeight: Float,
)

/**
 * Resolves live primary/secondary pane weights for vertical and horizontal split hosts
 * ([RootSplitCockpitContent] and [NonWorldSplitHost]).
 *
 * When [SplitCockpitMode.PORTRAIT_STACKED] and the soft keyboard (IME) are both active, vertical
 * allocation temporarily shifts in favor of the focused pane (`0.36f / 0.64f` when the secondary
 * pane has focus or by default, `0.64f / 0.36f` when the primary pane has focus) so text inputs
 * and action buttons remain unobstructed above the keyboard without altering structural
 * [LocalWindowLayoutClass]. Other postures (`WIDE_HORIZONTAL`, `BOOK`, `TABLETOP`, `NONE`) and
 * non-IME states retain `[defaultPrimaryWeight] / [defaultSecondaryWeight]`.
 */
internal fun resolveSplitPaneWeights(
    splitMode: SplitCockpitMode,
    imeVisible: Boolean,
    primaryFocused: Boolean,
    secondaryFocused: Boolean,
    defaultPrimaryWeight: Float = SPLIT_COCKPIT_WORLD_WEIGHT,
    defaultSecondaryWeight: Float = SPLIT_COCKPIT_DOCKED_WEIGHT,
): SplitPaneWeights {
    if (splitMode != SplitCockpitMode.PORTRAIT_STACKED || !imeVisible) {
        return SplitPaneWeights(
            primaryWeight = defaultPrimaryWeight,
            secondaryWeight = defaultSecondaryWeight,
        )
    }
    return when {
        secondaryFocused -> SplitPaneWeights(
            primaryWeight = PORTRAIT_STACKED_IME_UNFOCUSED_WEIGHT,
            secondaryWeight = PORTRAIT_STACKED_IME_FOCUSED_WEIGHT,
        )

        primaryFocused -> SplitPaneWeights(
            primaryWeight = PORTRAIT_STACKED_IME_FOCUSED_WEIGHT,
            secondaryWeight = PORTRAIT_STACKED_IME_UNFOCUSED_WEIGHT,
        )

        else -> SplitPaneWeights(
            primaryWeight = PORTRAIT_STACKED_IME_UNFOCUSED_WEIGHT,
            secondaryWeight = PORTRAIT_STACKED_IME_FOCUSED_WEIGHT,
        )
    }
}

/**
 * Resolves the active [SplitCockpitMode] from container dimensions, current [WindowPostureState],
 * and whether Desktop Floaters mode is enabled.
 *
 * Separating tabletop and book postures take precedence regardless of flat-screen thresholds.
 * On flat viewports with `availHeightDp >= 480dp`, widths `>= 1440dp` route to
 * [SplitCockpitMode.DESKTOP_FLOATERS] when [desktopFloatersEnabled] is true; widths `>= 840dp`
 * activate [SplitCockpitMode.WIDE_HORIZONTAL]; portrait tablets (`>= 768dp x >= 900dp`) below
 * `840dp` route to [SplitCockpitMode.PORTRAIT_STACKED]; compact-height landscape phones stay
 * single-pane.
 */
internal fun resolveSplitCockpitMode(
    availWidthDp: Float,
    posture: WindowPostureState,
    availHeightDp: Float = COMPACT_HEIGHT_MIN_DP,
    desktopFloatersEnabled: Boolean = false,
): SplitCockpitMode = classifyLinkpointWindowClass(
    widthDp = availWidthDp,
    heightDp = availHeightDp,
    posture = posture,
    desktopFloatersEnabled = desktopFloatersEnabled,
).splitMode

/**
 * Converts window-coordinate hinge bounds (`[hingeStartPx, hingeEndPx]`) into local pane sizes
 * for a container starting at [containerOriginPx] with span [containerSizePx].
 *
 * When a flexible foldable reports a zero-thickness crease (`hingeStartPx == hingeEndPx`), the
 * gap is expanded symmetrically around the crease to [minHingeGapPx] so UI chrome stays clear of
 * the fold. Returns `null` if the hinge does not divide the container into two usable panes.
 */
internal fun computeHingeSplitGeometry(
    containerOriginPx: Float,
    containerSizePx: Float,
    hingeStartPx: Float,
    hingeEndPx: Float,
    minHingeGapPx: Float,
    minPaneSizePx: Float = 0f,
): HingeSplitGeometry? {
    if (containerSizePx <= 0f) return null
    val localStart = hingeStartPx - containerOriginPx
    val localEnd = hingeEndPx - containerOriginPx
    val midpoint = (localStart + localEnd) * 0.5f
    if (midpoint <= 0f || midpoint >= containerSizePx) return null

    val rawGap = (localEnd - localStart).coerceAtLeast(0f)
    val effectiveGap = maxOf(rawGap, minHingeGapPx.coerceAtLeast(0f))
    val adjustedStart =
        if (rawGap < effectiveGap) {
            midpoint - effectiveGap * 0.5f
        } else {
            localStart
        }
    val adjustedEnd = adjustedStart + effectiveGap
    val leading = adjustedStart.coerceAtLeast(0f)
    val trailing = (containerSizePx - adjustedEnd).coerceAtLeast(0f)
    val minPane = minPaneSizePx.coerceAtLeast(0f)
    if (leading < minPane || trailing < minPane) return null

    return HingeSplitGeometry(
        leadingSizePx = leading,
        hingeGapPx = (containerSizePx - leading - trailing).coerceAtLeast(0f),
        trailingSizePx = trailing,
    )
}

/**
 * Maps physical-left (`leadingSizePx`) and physical-right (`trailingSizePx`) spans from
 * [HingeSplitGeometry] to logical start and end spans for [layoutDirection].
 */
internal fun HingeSplitGeometry.resolveForLayoutDirection(
    layoutDirection: LayoutDirection,
): DirectionalHingeSplitGeometry = if (layoutDirection == LayoutDirection.Rtl) {
    DirectionalHingeSplitGeometry(
        startSizePx = trailingSizePx,
        hingeGapPx = hingeGapPx,
        endSizePx = leadingSizePx,
    )
} else {
    DirectionalHingeSplitGeometry(
        startSizePx = leadingSizePx,
        hingeGapPx = hingeGapPx,
        endSizePx = trailingSizePx,
    )
}

/**
 * Pure, JVM-testable helper computing the leading (logical start) book-pane width in dp from
 * [posture], [viewportWidthDp], [density], and [layoutDirection].
 *
 * Returns `null` when [posture] is not `BOOK`, when [viewportWidthDp] is `null` or non-positive,
 * or when `posture.hingeBoundsPx` is `null` or does not divide the viewport into two usable panes
 * via [computeHingeSplitGeometry].
 */
internal fun resolveBookLeadingPaneWidthDp(
    posture: WindowPostureState,
    viewportWidthDp: Dp?,
    density: Density,
    layoutDirection: LayoutDirection,
    containerOriginXPx: Float = 0f,
): Dp? {
    if (!posture.isBook || viewportWidthDp == null || viewportWidthDp <= 0.dp) {
        return null
    }
    val bounds = posture.hingeBoundsPx ?: return null
    return with(density) {
        val minGapDp = resolveMinHingeGapDp(posture)
        computeHingeSplitGeometry(
            containerOriginPx = containerOriginXPx,
            containerSizePx = viewportWidthDp.toPx(),
            hingeStartPx = bounds.left.toFloat(),
            hingeEndPx = bounds.right.toFloat(),
            minHingeGapPx = minGapDp.dp.toPx(),
            minPaneSizePx = BOOK_MIN_PANE_WIDTH_DP.dp.toPx(),
        )?.resolveForLayoutDirection(layoutDirection)?.startSizePx?.toDp()
    }
}

/**
 * Remembers the leading (logical start) book-pane width in dp for floating shells using
 * [LocalWindowPosture], [LocalDensity], and [LocalLayoutDirection].
 */
@Composable
internal fun rememberBookLeadingPaneWidthDp(
    viewportWidthDp: Dp?,
    posture: WindowPostureState = LocalWindowPosture.current,
    layoutDirection: LayoutDirection = LocalLayoutDirection.current,
): Dp? {
    val density = LocalDensity.current
    return remember(posture, viewportWidthDp, density, layoutDirection) {
        resolveBookLeadingPaneWidthDp(
            posture = posture,
            viewportWidthDp = viewportWidthDp,
            density = density,
            layoutDirection = layoutDirection,
        )
    }
}

/**
 * Pure, JVM-testable resolver mapping [posture], container dimensions, [layoutDirection], and
 * active bottom keyboard inset ([imeBottomPx]) to the hinge-safe modal pane rectangle in
 * container-local pixels.
 *
 * - In [DevicePostureKind.BOOK] posture, targets the trailing half-pane (physical right in
 *   [LayoutDirection.Ltr], physical left in [LayoutDirection.Rtl]) clear of the vertical hinge.
 * - In [DevicePostureKind.TABLETOP] posture, targets the lower half-pane below the horizontal
 *   hinge unless [imeBottomPx] reduces the remaining lower half-pane height below
 *   [minUsableImePaneHeightPx] (or `<= 0f`), in which case it relocates to the upper half-pane
 *   above the hinge and sets [ModalSafePanePx.isRelocatedAboveHinge] to `true`.
 * - In [DevicePostureKind.FLAT] posture, or whenever [computeHingeSplitGeometry] returns `null`
 *   (out-of-bounds hinge, zero container size, or insufficient pane size), returns an unconstrained
 *   full-container rectangle with [ModalSafePanePx.isConstrained] set to `false`.
 */
internal fun resolveHingeSafeModalPane(
    posture: WindowPostureState,
    windowWidthPx: Float,
    windowHeightPx: Float,
    layoutDirection: LayoutDirection = LayoutDirection.Ltr,
    minHingeGapPx: Float = 0f,
    minPaneSizePx: Float = 0f,
    containerOriginX: Float = 0f,
    containerOriginY: Float = 0f,
    imeBottomPx: Float = 0f,
    minUsableImePaneHeightPx: Float = minPaneSizePx,
): ModalSafePanePx {
    val safeWidth = windowWidthPx.coerceAtLeast(0f)
    val safeHeight = windowHeightPx.coerceAtLeast(0f)
    val unconstrained = ModalSafePanePx(
        leftPx = 0f,
        topPx = 0f,
        widthPx = safeWidth,
        heightPx = safeHeight,
        isConstrained = false,
        postureKind = DevicePostureKind.FLAT,
        isRelocatedAboveHinge = false,
    )
    if (safeWidth <= 0f || safeHeight <= 0f) return unconstrained
    val bounds = posture.hingeBoundsPx ?: return unconstrained

    return when {
        posture.isBook -> {
            val geometry = computeHingeSplitGeometry(
                containerOriginPx = containerOriginX,
                containerSizePx = safeWidth,
                hingeStartPx = bounds.left.toFloat(),
                hingeEndPx = bounds.right.toFloat(),
                minHingeGapPx = minHingeGapPx,
                minPaneSizePx = minPaneSizePx,
            ) ?: return unconstrained
            if (layoutDirection == LayoutDirection.Rtl) {
                ModalSafePanePx(
                    leftPx = 0f,
                    topPx = 0f,
                    widthPx = geometry.leadingSizePx,
                    heightPx = safeHeight,
                    isConstrained = true,
                    postureKind = DevicePostureKind.BOOK,
                )
            } else {
                ModalSafePanePx(
                    leftPx = geometry.leadingSizePx + geometry.hingeGapPx,
                    topPx = 0f,
                    widthPx = geometry.trailingSizePx,
                    heightPx = safeHeight,
                    isConstrained = true,
                    postureKind = DevicePostureKind.BOOK,
                )
            }
        }

        posture.isTabletop -> {
            val geometry = computeHingeSplitGeometry(
                containerOriginPx = containerOriginY,
                containerSizePx = safeHeight,
                hingeStartPx = bounds.top.toFloat(),
                hingeEndPx = bounds.bottom.toFloat(),
                minHingeGapPx = minHingeGapPx,
                minPaneSizePx = minPaneSizePx,
            ) ?: return unconstrained
            val safeImeBottom = imeBottomPx.coerceAtLeast(0f)
            val imeUsableThreshold = minUsableImePaneHeightPx.coerceAtLeast(minPaneSizePx.coerceAtLeast(0f))
            val remainingLowerHeight = geometry.trailingSizePx - safeImeBottom
            val relocateAboveHinge = safeImeBottom > 0f &&
                (remainingLowerHeight <= 0f || remainingLowerHeight < imeUsableThreshold)
            if (relocateAboveHinge) {
                ModalSafePanePx(
                    leftPx = 0f,
                    topPx = 0f,
                    widthPx = safeWidth,
                    heightPx = geometry.leadingSizePx,
                    isConstrained = true,
                    postureKind = DevicePostureKind.TABLETOP,
                    isRelocatedAboveHinge = true,
                )
            } else {
                ModalSafePanePx(
                    leftPx = 0f,
                    topPx = geometry.leadingSizePx + geometry.hingeGapPx,
                    widthPx = safeWidth,
                    heightPx = geometry.trailingSizePx,
                    isConstrained = true,
                    postureKind = DevicePostureKind.TABLETOP,
                    isRelocatedAboveHinge = false,
                )
            }
        }

        else -> unconstrained
    }
}

/**
 * Pure, JVM-testable resolver mapping [posture], container dimensions, [verticalAnchor],
 * [horizontalAnchor], and [layoutDirection] to the hinge-safe placement pane in container-local
 * pixels for non-blocking overlays (toasts, banners, floating chips, HUD clusters, and snackbars).
 *
 * - In [DevicePostureKind.BOOK] posture, maps [HingeSafeOverlayHorizontalAnchor.LEADING] to the
 *   leading half-pane (physical left in [LayoutDirection.Ltr], physical right in
 *   [LayoutDirection.Rtl]) and [HingeSafeOverlayHorizontalAnchor.TRAILING] to the trailing
 *   half-pane (physical right in [LayoutDirection.Ltr], physical left in [LayoutDirection.Rtl]),
 *   clear of the vertical hinge and [minHingeGapPx] (defaulting to
 *   `resolveMinHingeGapDp(posture) * density`).
 * - In [DevicePostureKind.TABLETOP] posture, selects the upper pane above the horizontal hinge
 *   for [HingeSafeOverlayVerticalAnchor.TOP] overlays and the lower pane below the horizontal
 *   hinge for [HingeSafeOverlayVerticalAnchor.BOTTOM] overlays unless [imeBottomPx] reduces the
 *   remaining lower pane height below [minUsableImePaneHeightPx] (or `<= 0f`), in which case
 *   `BOTTOM` overlays relocate to the upper pane above the hinge with
 *   [ModalSafePanePx.isRelocatedAboveHinge] set to `true`.
 * - In [DevicePostureKind.FLAT] posture, or whenever [computeHingeSplitGeometry] returns `null`
 *   (out-of-bounds hinge, zero container size, container already clear of the hinge, or
 *   insufficient pane size), returns an unconstrained full-container rectangle with
 *   [ModalSafePanePx.isConstrained] set to `false`.
 */
internal fun resolveHingeSafeOverlayPane(
    posture: WindowPostureState,
    containerWidthPx: Float,
    containerHeightPx: Float,
    verticalAnchor: HingeSafeOverlayVerticalAnchor = HingeSafeOverlayVerticalAnchor.TOP,
    horizontalAnchor: HingeSafeOverlayHorizontalAnchor = HingeSafeOverlayHorizontalAnchor.TRAILING,
    layoutDirection: LayoutDirection = LayoutDirection.Ltr,
    density: Float = 1f,
    minHingeGapPx: Float = resolveMinHingeGapDp(posture) * density.coerceAtLeast(0f),
    minPaneSizePx: Float = 0f,
    containerOriginX: Float = 0f,
    containerOriginY: Float = 0f,
    imeBottomPx: Float = 0f,
    minUsableImePaneHeightPx: Float = minPaneSizePx,
    imeActive: Boolean = imeBottomPx > 0f,
): ModalSafePanePx {
    val safeWidth = containerWidthPx.coerceAtLeast(0f)
    val safeHeight = containerHeightPx.coerceAtLeast(0f)
    val unconstrained = ModalSafePanePx(
        leftPx = 0f,
        topPx = 0f,
        widthPx = safeWidth,
        heightPx = safeHeight,
        isConstrained = false,
        postureKind = DevicePostureKind.FLAT,
        isRelocatedAboveHinge = false,
    )
    if (safeWidth <= 0f || safeHeight <= 0f) return unconstrained
    val bounds = posture.hingeBoundsPx ?: return unconstrained

    return when {
        posture.isBook -> {
            val geometry = computeHingeSplitGeometry(
                containerOriginPx = containerOriginX,
                containerSizePx = safeWidth,
                hingeStartPx = bounds.left.toFloat(),
                hingeEndPx = bounds.right.toFloat(),
                minHingeGapPx = minHingeGapPx,
                minPaneSizePx = minPaneSizePx,
            ) ?: return unconstrained
            val targetPhysicalLeft = when (horizontalAnchor) {
                HingeSafeOverlayHorizontalAnchor.LEADING -> layoutDirection == LayoutDirection.Ltr
                HingeSafeOverlayHorizontalAnchor.TRAILING -> layoutDirection == LayoutDirection.Rtl
            }
            if (targetPhysicalLeft) {
                ModalSafePanePx(
                    leftPx = 0f,
                    topPx = 0f,
                    widthPx = geometry.leadingSizePx,
                    heightPx = safeHeight,
                    isConstrained = true,
                    postureKind = DevicePostureKind.BOOK,
                )
            } else {
                ModalSafePanePx(
                    leftPx = geometry.leadingSizePx + geometry.hingeGapPx,
                    topPx = 0f,
                    widthPx = geometry.trailingSizePx,
                    heightPx = safeHeight,
                    isConstrained = true,
                    postureKind = DevicePostureKind.BOOK,
                )
            }
        }

        posture.isTabletop -> {
            val safeImeBottom = if (imeBottomPx.isFinite()) imeBottomPx.coerceAtLeast(0f) else 0f
            val isImeOpen = imeActive || safeImeBottom > 0f
            val safeMinPane = if (minPaneSizePx.isFinite()) minPaneSizePx.coerceAtLeast(0f) else 0f
            val geometry = computeHingeSplitGeometry(
                containerOriginPx = containerOriginY,
                containerSizePx = safeHeight,
                hingeStartPx = bounds.top.toFloat(),
                hingeEndPx = bounds.bottom.toFloat(),
                minHingeGapPx = minHingeGapPx,
                minPaneSizePx = minPaneSizePx,
            )
            if (geometry == null) {
                if (verticalAnchor == HingeSafeOverlayVerticalAnchor.BOTTOM && isImeOpen) {
                    val upperSpanPx = minOf(
                        (bounds.top.toFloat() - containerOriginY).coerceAtLeast(0f),
                        safeHeight,
                    )
                    if (upperSpanPx >= safeMinPane && upperSpanPx > 0f) {
                        return ModalSafePanePx(
                            leftPx = 0f,
                            topPx = 0f,
                            widthPx = safeWidth,
                            heightPx = upperSpanPx,
                            isConstrained = true,
                            postureKind = DevicePostureKind.TABLETOP,
                            isRelocatedAboveHinge = true,
                        )
                    }
                }
                return unconstrained
            }
            when (verticalAnchor) {
                HingeSafeOverlayVerticalAnchor.TOP -> ModalSafePanePx(
                    leftPx = 0f,
                    topPx = 0f,
                    widthPx = safeWidth,
                    heightPx = geometry.leadingSizePx,
                    isConstrained = true,
                    postureKind = DevicePostureKind.TABLETOP,
                    isRelocatedAboveHinge = false,
                )

                HingeSafeOverlayVerticalAnchor.BOTTOM -> {
                    val imeUsableThreshold = if (minUsableImePaneHeightPx.isFinite()) {
                        minUsableImePaneHeightPx.coerceAtLeast(safeMinPane)
                    } else {
                        safeMinPane
                    }
                    val remainingLowerHeight = geometry.trailingSizePx - safeImeBottom
                    val relocateAboveHinge = isImeOpen &&
                        (remainingLowerHeight <= 0f || remainingLowerHeight < imeUsableThreshold)
                    if (relocateAboveHinge) {
                        ModalSafePanePx(
                            leftPx = 0f,
                            topPx = 0f,
                            widthPx = safeWidth,
                            heightPx = geometry.leadingSizePx,
                            isConstrained = true,
                            postureKind = DevicePostureKind.TABLETOP,
                            isRelocatedAboveHinge = true,
                        )
                    } else {
                        ModalSafePanePx(
                            leftPx = 0f,
                            topPx = geometry.leadingSizePx + geometry.hingeGapPx,
                            widthPx = safeWidth,
                            heightPx = geometry.trailingSizePx,
                            isConstrained = true,
                            postureKind = DevicePostureKind.TABLETOP,
                            isRelocatedAboveHinge = false,
                        )
                    }
                }
            }
        }

        else -> unconstrained
    }
}

/**
 * Pure, JVM-testable resolver computing the bottom window inset in pixels already covered below a
 * top-anchored or IME-relocated upper-pane tabletop [HingeSafeOverlayFrame] pane (lower pane +
 * hinge gap + any offset between the host container bottom and the window bottom).
 *
 * Returns `0` for unconstrained panes, `FLAT` or `BOOK` postures, and non-relocated
 * `BOTTOM`-anchored tabletop panes so child `.imePadding()` continues to lift content in those
 * modes.
 */
internal fun resolveHingeSafeOverlayConsumedBottomInsetPx(
    safePanePx: ModalSafePanePx,
    verticalAnchor: HingeSafeOverlayVerticalAnchor,
    containerHeightPx: Float,
    containerOriginY: Float = 0f,
    windowHeightPx: Float = containerOriginY + containerHeightPx,
): Int {
    if (!safePanePx.isConstrained ||
        safePanePx.postureKind != DevicePostureKind.TABLETOP ||
        (verticalAnchor != HingeSafeOverlayVerticalAnchor.TOP && !safePanePx.isRelocatedAboveHinge)
    ) {
        return 0
    }
    val lowerCoveredPx = (containerHeightPx - safePanePx.bottomPx).coerceAtLeast(0f)
    val containerBottomToWindowBottomPx =
        (windowHeightPx - (containerOriginY + containerHeightPx)).coerceAtLeast(0f)
    return (lowerCoveredPx + containerBottomToWindowBottomPx).roundToInt().coerceAtLeast(0)
}

/**
 * Pure, JVM-testable resolver computing the physical pixel window insets already covered on every
 * hinge-facing edge of a constrained [ModalSafePanePx] (opposite pane + hinge gap + any offset
 * between the host container edge and the outer window edge).
 *
 * Returns [HingeSafeConsumedInsetsPx.ZERO] when [safePanePx] is unconstrained, and returns `0` for
 * every edge that still touches the host container boundary so outer system bar, cutout, and IME
 * insets remain intact.
 */
internal fun resolveHingeSafeModalConsumedInsetsPx(
    safePanePx: ModalSafePanePx,
    containerWidthPx: Float,
    containerHeightPx: Float,
    containerOriginX: Float = 0f,
    containerOriginY: Float = 0f,
    windowWidthPx: Float = containerOriginX + containerWidthPx,
    windowHeightPx: Float = containerOriginY + containerHeightPx,
): HingeSafeConsumedInsetsPx {
    if (!safePanePx.isConstrained) return HingeSafeConsumedInsetsPx.ZERO

    val safeContainerWidth = containerWidthPx.coerceAtLeast(0f)
    val safeContainerHeight = containerHeightPx.coerceAtLeast(0f)
    val safeWindowWidth = windowWidthPx.coerceAtLeast(0f)
    val safeWindowHeight = windowHeightPx.coerceAtLeast(0f)

    val leftCoveredPx = safePanePx.leftPx.coerceAtLeast(0f)
    val topCoveredPx = safePanePx.topPx.coerceAtLeast(0f)
    val rightCoveredPx = (safeContainerWidth - safePanePx.rightPx).coerceAtLeast(0f)
    val bottomCoveredPx = (safeContainerHeight - safePanePx.bottomPx).coerceAtLeast(0f)

    // A translated or oversized host can extend beyond the window. Keep the signed
    // origin and end offsets until transforming the pane edge to window coordinates.
    // Clamping either offset independently over-consumes insets on that edge.

    val consumedLeftPx =
        if (leftCoveredPx >= 0.5f) {
            (containerOriginX + safePanePx.leftPx).coerceIn(0f, safeWindowWidth).roundToInt()
        } else {
            0
        }
    val consumedTopPx =
        if (topCoveredPx >= 0.5f) {
            (containerOriginY + safePanePx.topPx).coerceIn(0f, safeWindowHeight).roundToInt()
        } else {
            0
        }
    val consumedRightPx =
        if (rightCoveredPx >= 0.5f) {
            (safeWindowWidth - (containerOriginX + safePanePx.rightPx)).coerceIn(0f, safeWindowWidth).roundToInt()
        } else {
            0
        }
    val consumedBottomPx =
        if (bottomCoveredPx >= 0.5f) {
            (safeWindowHeight - (containerOriginY + safePanePx.bottomPx)).coerceIn(0f, safeWindowHeight).roundToInt()
        } else {
            0
        }

    return HingeSafeConsumedInsetsPx(
        leftPx = consumedLeftPx,
        topPx = consumedTopPx,
        rightPx = consumedRightPx,
        bottomPx = consumedBottomPx,
    )
}

internal tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/**
 * Observes [WindowInfoTracker.windowLayoutInfo] for the hosting [Activity] and emits the
 * classified [WindowPostureState] without triggering activity recreation.
 */
@Composable
internal fun rememberWindowPosture(): WindowPostureState {
    val activity = LocalActivity.current
    val postureFlow =
        remember(activity) {
            if (activity != null) {
                WindowInfoTracker
                    .getOrCreate(activity)
                    .windowLayoutInfo(activity)
                    .map(::classifyWindowLayoutInfo)
                    .catch { emit(WindowPostureState.FLAT) }
            } else {
                flowOf(WindowPostureState.FLAT)
            }
        }
    val posture by postureFlow.collectAsStateWithLifecycle(initialValue = WindowPostureState.FLAT)
    return posture
}

/**
 * Computes and remembers a live [LinkpointWindowClass] from the current window container size,
 * foldable [posture], system font scale, and [largeTypeEnabled] preference.
 */
@Composable
internal fun rememberLinkpointWindowClass(
    posture: WindowPostureState = LocalWindowPosture.current,
    largeTypeEnabled: Boolean = LocalLargeTypeEnabled.current,
): LinkpointWindowClass {
    val density = LocalDensity.current
    val containerSize = LocalWindowInfo.current.containerSize
    val widthDp = with(density) { containerSize.width.toDp().value }
    val heightDp = with(density) { containerSize.height.toDp().value }
    val fontScale = currentEffectiveFontScale(largeTypeEnabled)
    return remember(widthDp, heightDp, posture, fontScale, largeTypeEnabled) {
        classifyLinkpointWindowClass(
            widthDp = widthDp,
            heightDp = heightDp,
            posture = posture,
            fontScale = fontScale,
            largeTypeEnabled = largeTypeEnabled,
        )
    }
}

/**
 * Returns `true` when a two-column component grid should collapse to a single column because
 * [containerWidth] is below [minTwoColumnWidth] or [effectiveFontScale] reaches
 * [collapseFontScale] (default `1.5f`).
 */
internal fun shouldUseSingleColumnLayout(
    containerWidth: Dp,
    effectiveFontScale: Float,
    minTwoColumnWidth: Dp = ADAPTIVE_TWO_COLUMN_MIN_WIDTH,
    collapseFontScale: Float = LARGE_FONT_COLLAPSE_SCALE_THRESHOLD,
): Boolean {
    val safeWidth = containerWidth.coerceAtLeast(0.dp)
    val safeScale = if (effectiveFontScale.isFinite()) effectiveFontScale.coerceAtLeast(0f) else 1.0f
    return safeWidth < minTwoColumnWidth.coerceAtLeast(0.dp) || safeScale >= collapseFontScale
}

/**
 * Resolves the column count for an adaptive multi-column component grid, collapsing to `1` when
 * [shouldUseSingleColumnLayout] is `true` or [maxColumns] is at most `1`.
 */
internal fun resolveAdaptiveColumnCount(
    containerWidth: Dp,
    effectiveFontScale: Float,
    maxColumns: Int = 2,
    minTwoColumnWidth: Dp = ADAPTIVE_TWO_COLUMN_MIN_WIDTH,
    collapseFontScale: Float = LARGE_FONT_COLLAPSE_SCALE_THRESHOLD,
): Int {
    if (maxColumns <= 1) return 1
    return if (
        shouldUseSingleColumnLayout(
            containerWidth = containerWidth,
            effectiveFontScale = effectiveFontScale,
            minTwoColumnWidth = minTwoColumnWidth,
            collapseFontScale = collapseFontScale,
        )
    ) {
        1
    } else {
        maxColumns
    }
}

/**
 * Resolves the column count (1..[maxColumns]) for a width-driven adaptive tile grid.
 *
 * Collapses to `1` when [maxColumns] <= `1`, [effectiveFontScale] reaches [collapseFontScale]
 * (default `1.5f`), or [containerWidth] is below [minColumnWidth] (or non-positive/non-finite).
 * Otherwise computes the maximum number of [minColumnWidth] columns separated by
 * [horizontalSpacing] that fit within [containerWidth], clamped to `1..maxColumns`.
 */
internal fun resolveAdaptiveTileColumnCount(
    containerWidth: Dp,
    effectiveFontScale: Float,
    minColumnWidth: Dp,
    horizontalSpacing: Dp = 0.dp,
    maxColumns: Int = 4,
    collapseFontScale: Float = LARGE_FONT_COLLAPSE_SCALE_THRESHOLD,
): Int {
    if (maxColumns <= 1) return 1
    val safeScale = if (effectiveFontScale.isFinite()) effectiveFontScale.coerceAtLeast(0f) else 1.0f
    val safeCollapseScale = if (collapseFontScale.isFinite()) {
        collapseFontScale.coerceAtLeast(0f)
    } else {
        LARGE_FONT_COLLAPSE_SCALE_THRESHOLD
    }
    if (safeScale >= safeCollapseScale) return 1

    val widthDp = containerWidth.value
    val minColDp = minColumnWidth.value
    if (!widthDp.isFinite() || widthDp <= 0f || !minColDp.isFinite() || minColDp <= 0f) {
        return 1
    }
    if (widthDp < minColDp) return 1

    val spacingDp = if (horizontalSpacing.value.isFinite()) horizontalSpacing.value.coerceAtLeast(0f) else 0f
    val fittingColumns = ((widthDp + spacingDp) / (minColDp + spacingDp)).toInt()
    return fittingColumns.coerceIn(1, maxColumns)
}

/**
 * Returns `true` when an inline numeric/control row (such as Build Studio axis rows) has enough
 * horizontal room ([containerWidth] >= [minInlineWidth]) and text scale is below
 * [collapseFontScale] (default `1.5f`) to stay on a single horizontal line rather than stacking.
 */
internal fun shouldUseExpandedInlineRow(
    containerWidth: Dp,
    effectiveFontScale: Float,
    minInlineWidth: Dp = COMPACT_AXIS_ROW_MIN_WIDTH,
    collapseFontScale: Float = LARGE_FONT_COLLAPSE_SCALE_THRESHOLD,
): Boolean {
    val safeWidth = containerWidth.coerceAtLeast(0.dp)
    val safeScale = if (effectiveFontScale.isFinite()) effectiveFontScale.coerceAtLeast(0f) else 1.0f
    return safeWidth >= minInlineWidth.coerceAtLeast(0.dp) && safeScale < collapseFontScale
}

/**
 * Returns `true` when a dense multi-action toolbar header should wrap into a compact two-row
 * layout because [containerWidth] is below [minExpandedWidth] or [effectiveFontScale] exceeds
 * [collapseFontScale] (default [HEADER_COLLAPSE_FONT_SCALE_THRESHOLD]).
 */
internal fun shouldUseCompactHeaderLayout(
    containerWidth: Dp,
    effectiveFontScale: Float,
    minExpandedWidth: Dp = EXPANDED_TOOLBAR_HEADER_MIN_WIDTH,
    collapseFontScale: Float = HEADER_COLLAPSE_FONT_SCALE_THRESHOLD,
): Boolean {
    val safeWidth = containerWidth.coerceAtLeast(0.dp)
    val safeScale = if (effectiveFontScale.isFinite()) effectiveFontScale.coerceAtLeast(0f) else 1.0f
    return safeWidth < minExpandedWidth.coerceAtLeast(0.dp) || safeScale > collapseFontScale
}

/**
 * Composable wrapper around [shouldUseExpandedInlineRow] that reads [currentEffectiveFontScale].
 */
@Composable
internal fun rememberShouldUseExpandedInlineRow(
    containerWidth: Dp,
    minInlineWidth: Dp = COMPACT_AXIS_ROW_MIN_WIDTH,
    collapseFontScale: Float = LARGE_FONT_COLLAPSE_SCALE_THRESHOLD,
): Boolean {
    val effectiveScale = currentEffectiveFontScale()
    return shouldUseExpandedInlineRow(
        containerWidth = containerWidth,
        effectiveFontScale = effectiveScale,
        minInlineWidth = minInlineWidth,
        collapseFontScale = collapseFontScale,
    )
}

/**
 * Composable wrapper around [shouldUseCompactHeaderLayout] that reads [currentEffectiveFontScale].
 */
@Composable
internal fun rememberShouldUseCompactHeaderLayout(
    containerWidth: Dp,
    minExpandedWidth: Dp = EXPANDED_TOOLBAR_HEADER_MIN_WIDTH,
    collapseFontScale: Float = HEADER_COLLAPSE_FONT_SCALE_THRESHOLD,
): Boolean {
    val effectiveScale = currentEffectiveFontScale()
    return shouldUseCompactHeaderLayout(
        containerWidth = containerWidth,
        effectiveFontScale = effectiveScale,
        minExpandedWidth = minExpandedWidth,
        collapseFontScale = collapseFontScale,
    )
}

/**
 * Returns the ambient [LocalLinkpointWindowClass] provided by [LinkpointApp], or computes a live
 * [LinkpointWindowClass] when rendered standalone (e.g. in isolated Compose tests or previews).
 */
@Composable
internal fun currentLinkpointWindowClass(): LinkpointWindowClass = LocalLinkpointWindowClass.current ?: rememberLinkpointWindowClass()

/**
 * Composable helper that checks [WindowLayoutClass.canUseInternalTwoPaneSplit] while automatically
 * suppressing nested splits when hosted inside a docked split-cockpit pane
 * ([LocalInSplitCockpitPane]).
 */
@Composable
internal fun WindowLayoutClass.canUseInternalTwoPaneSplitInPane(
    containerWidthDp: Dp,
    splitSelection: NonWorldSplitSelectionState? = LocalNonWorldSplitSelection.current,
): Boolean = canUseInternalTwoPaneSplit(
    containerWidthDp = containerWidthDp,
    splitSelection = splitSelection,
    inSplitCockpitPane = LocalInSplitCockpitPane.current,
)

internal fun resolveOfflineBuildStudioSplitMode(
    maxWidthDp: Float,
    posture: WindowPostureState,
    windowLayoutClass: WindowLayoutClass = WindowLayoutClass.DEFAULT,
    splitSelection: NonWorldSplitSelectionState? = null,
    inSplitCockpitPane: Boolean = false,
): SplitCockpitMode = when {
    inSplitCockpitPane ||
        splitSelection?.isSplitSecondaryPaneVisible == true ||
        splitSelection?.isSplitDetailPaneActive == true -> SplitCockpitMode.NONE

    posture.isTabletop -> SplitCockpitMode.TABLETOP

    posture.isBook -> SplitCockpitMode.BOOK

    windowLayoutClass.canUseInternalTwoPaneSplit(
        containerWidthDp = maxWidthDp.dp,
        splitSelection = splitSelection,
        inSplitCockpitPane = inSplitCockpitPane,
    ) -> SplitCockpitMode.WIDE_HORIZONTAL

    else -> SplitCockpitMode.NONE
}

/**
 * Returns `true` when card action buttons should stack full-width instead of pairing two actions
 * on the first row, because [containerWidth] is below [minPairWidth] or [effectiveFontScale]
 * reaches [collapseFontScale].
 */
internal fun shouldStackCardActionRows(
    containerWidth: Dp,
    effectiveFontScale: Float,
    minPairWidth: Dp = COMPACT_ACTION_ROW_STACK_MIN_WIDTH,
    collapseFontScale: Float = HEADER_COLLAPSE_FONT_SCALE_THRESHOLD,
): Boolean {
    val safeWidth = containerWidth.coerceAtLeast(0.dp)
    val safeScale = if (effectiveFontScale.isFinite()) effectiveFontScale.coerceAtLeast(0f) else 1.0f
    return safeWidth < minPairWidth.coerceAtLeast(0.dp) || safeScale >= collapseFontScale
}

/**
 * Returns `true` when inline roster row actions should stack below member metadata.
 */
internal fun shouldStackCompactRosterActions(
    containerWidth: Dp,
    canModerate: Boolean,
): Boolean {
    val safeWidth = containerWidth.coerceAtLeast(0.dp)
    val minWidth = if (canModerate) COMPACT_MODERATION_ROSTER_ROW_MIN_WIDTH else COMPACT_ROSTER_ROW_MIN_WIDTH
    return safeWidth < minWidth
}

/**
 * Returns `true` when a compact horizontal readout strip (such as the Classic Winamp EQ strip)
 * should tighten its bar count and padding for narrow widths (`<= 360.dp`).
 */
internal fun shouldUseCompactStripLayout(containerWidth: Dp): Boolean = containerWidth <= COMPACT_STRIP_MAX_WIDTH

/**
 * Returns `true` when a wide diagram container has enough width (`>= 520.dp`) and is not in a
 * compact-height window.
 */
internal fun WindowLayoutClass.supportsWideDiagramForContainer(containerWidth: Dp): Boolean = !isCompactHeight && containerWidth >= WIDE_DIAGRAM_MIN_WIDTH

/**
 * Returns `true` when a stacked destination message layout should activate due to explicit
 * stacking or narrow width (`< 300.dp`).
 */
internal fun shouldUseStackedDestinationCard(
    containerWidth: Dp,
    stackMessageBelow: Boolean,
): Boolean = stackMessageBelow || containerWidth < COMPACT_ACTION_ROW_STACK_MIN_WIDTH

/**
 * Returns `true` when the login top bar should wrap onto multiple rows for large text or
 * narrow container width (`< 480.dp`).
 */
internal fun shouldWrapLoginTopBar(
    containerWidth: Dp,
    effectiveFontScale: Float,
): Boolean {
    val safeScale = if (effectiveFontScale.isFinite()) effectiveFontScale.coerceAtLeast(0f) else 1.0f
    return safeScale >= HEADER_COLLAPSE_FONT_SCALE_THRESHOLD || containerWidth < LOGIN_TOP_BAR_WRAP_MIN_WIDTH
}

/**
 * Returns `true` when the Mesh Upload dialog can open its wide two-pane layout (`>= 820.dp`).
 */
@Composable
internal fun WindowLayoutClass.canUseWideMeshUploadSplitInPane(
    containerWidth: Dp,
    splitSelection: NonWorldSplitSelectionState? = LocalNonWorldSplitSelection.current,
): Boolean = canUseInternalTwoPaneSplitInPane(containerWidth, splitSelection) &&
    containerWidth >= WIDE_MESH_UPLOAD_SPLIT_MIN_WIDTH

/**
 * Returns `true` when the Planet HUD upper dock should split into two rows on narrow viewports
 * (`< 400.dp`) while flying or at large text scale.
 */
internal fun shouldUseTwoRowPlanetUpperDock(
    containerWidth: Dp,
    effectiveFontScale: Float,
    fly: Boolean,
): Boolean {
    val safeScale = if (effectiveFontScale.isFinite()) effectiveFontScale.coerceAtLeast(0f) else 1.0f
    return containerWidth < PLANET_UPPER_DOCK_TWO_ROW_MAX_WIDTH &&
        (fly || safeScale > HEADER_COLLAPSE_FONT_SCALE_THRESHOLD)
}

/**
 * Returns `true` when an in-world viewport is too compact in both width (`< 340.dp`) and height
 * (`< 420.dp`) to host inline sub-view overlays cleanly.
 */
internal fun isCompactWorldOverlayViewport(
    containerWidth: Dp,
    containerHeight: Dp,
): Boolean = containerWidth < COMPACT_WORLD_OVERLAY_MIN_WIDTH &&
    containerHeight < COMPACT_WORLD_OVERLAY_MIN_HEIGHT

/**
 * Resolves the effective [MapScreenAccessibility.MapZoomStackLayout] when narrow map canvas
 * widths require stepping down from a 2x2 grid.
 */
internal fun resolveMapZoomStackLayoutForWidth(
    resolvedLayout: MapScreenAccessibility.MapZoomStackLayout,
    availableWidth: Dp,
): MapScreenAccessibility.MapZoomStackLayout = when {
    resolvedLayout == MapScreenAccessibility.MapZoomStackLayout.GRID_2X2 &&
        availableWidth < MAP_ZOOM_VERTICAL_MAX_WIDTH -> MapScreenAccessibility.MapZoomStackLayout.VERTICAL

    resolvedLayout == MapScreenAccessibility.MapZoomStackLayout.GRID_2X2 &&
        availableWidth < MAP_ZOOM_HORIZONTAL_MAX_WIDTH -> MapScreenAccessibility.MapZoomStackLayout.HORIZONTAL

    else -> resolvedLayout
}

/**
 * Returns `true` when the floating map search bar and coordinate HUD should sit side-by-side
 * inside a short landscape canvas (`< 220.dp` tall and `>= 340.dp` usable width).
 */
internal fun shouldPlaceMapSearchAndHudSideBySide(
    availableWidth: Dp,
    availableHeight: Dp,
): Boolean = availableHeight < COMPACT_MAP_SEARCH_HUD_SIDE_BY_SIDE_MAX_HEIGHT &&
    availableWidth >= COMPACT_MAP_SEARCH_HUD_MIN_WIDTH

/**
 * Returns `true` when Theme Studio tabs should omit icons on narrow windows (`< 360.dp`) or
 * large font scales (`>= 1.5f`).
 */
internal fun shouldUseCompactThemeStudioTabs(
    windowClass: LinkpointWindowClass,
    effectiveFontScale: Float,
): Boolean {
    val safeScale = if (effectiveFontScale.isFinite()) effectiveFontScale.coerceAtLeast(0f) else 1.0f
    return safeScale >= LARGE_FONT_COLLAPSE_SCALE_THRESHOLD ||
        windowClass.widthDp.dp < COMPACT_AXIS_ROW_MIN_WIDTH
}

/**
 * Returns `true` when a world mode banner should switch to compact layout for large font scales,
 * narrow windows (`< 340.dp`), or short viewports below [shortViewportMaxHeight].
 */
internal fun shouldUseCompactWorldBanner(
    windowClass: LinkpointWindowClass,
    effectiveFontScale: Float,
    shortViewportMaxHeight: Dp,
): Boolean {
    val safeScale = if (effectiveFontScale.isFinite()) effectiveFontScale.coerceAtLeast(0f) else 1.0f
    val heightDp = windowClass.heightDp.dp
    return safeScale >= LARGE_FONT_COLLAPSE_SCALE_THRESHOLD ||
        windowClass.widthDp.dp < ADAPTIVE_TWO_COLUMN_MIN_WIDTH ||
        (heightDp > 0.dp && heightDp < shortViewportMaxHeight)
}

/**
 * Returns `true` when the top-center world banner slot needs extra start clearance for compact
 * widths (`< 340.dp`) or large font scales (`>= 1.5f`).
 */
internal fun shouldUseCompactTopBannerStartPadding(
    windowClass: LinkpointWindowClass,
    effectiveFontScale: Float,
): Boolean {
    val safeScale = if (effectiveFontScale.isFinite()) effectiveFontScale.coerceAtLeast(0f) else 1.0f
    return safeScale >= LARGE_FONT_COLLAPSE_SCALE_THRESHOLD ||
        windowClass.widthDp.dp < ADAPTIVE_TWO_COLUMN_MIN_WIDTH
}

/**
 * Returns `true` when Alt Monitor tabs should scroll together with the feed in bounded short
 * sheet viewports (`< 380.dp`).
 */
internal fun shouldScrollAltMonitorTabsWithFeed(
    hasBoundedHeight: Boolean,
    availableHeight: Dp,
): Boolean = hasBoundedHeight && availableHeight < COMPACT_ALT_MONITOR_FEED_MIN_HEIGHT

/**
 * Returns `true` when AR spatial inspector callout metrics should render in a compact horizontal
 * strip due to compact window height or tight callout slot height (`< 120.dp`).
 */
internal fun shouldUseCompactInspectorCalloutRow(
    isCompactHeight: Boolean,
    availableHeight: Dp,
): Boolean = isCompactHeight || availableHeight < COMPACT_INSPECTOR_CALLOUT_ROW_MIN_HEIGHT

/**
 * Returns `true` when a settings screen footer should fold into the scrolling list on short
 * containers (`< 420.dp`) or large font scales (`>= 1.5f`).
 */
internal fun shouldFoldSettingsFooterIntoList(
    availableHeight: Dp,
    effectiveFontScale: Float,
): Boolean {
    val safeScale = if (effectiveFontScale.isFinite()) effectiveFontScale.coerceAtLeast(0f) else 1.0f
    return availableHeight < COMPACT_FOOTER_FOLD_MIN_HEIGHT ||
        safeScale >= LARGE_FONT_COLLAPSE_SCALE_THRESHOLD
}

/**
 * Returns `true` when a screen's search and filter header should fold into the scrolling
 * `LazyColumn` on compact-height containers (`< 480.dp`) or large font scales (`>= 1.5f`).
 */
internal fun shouldFoldSearchFilterHeaderIntoList(
    availableHeight: Dp,
    effectiveFontScale: Float,
): Boolean {
    val safeScale = if (effectiveFontScale.isFinite()) effectiveFontScale.coerceAtLeast(0f) else 1.0f
    return (availableHeight != Dp.Unspecified && availableHeight < COMPACT_SEARCH_HEADER_FOLD_MIN_HEIGHT) ||
        safeScale >= LARGE_FONT_COLLAPSE_SCALE_THRESHOLD
}

/**
 * Returns `true` when the Debug Settings `"Changed only"` toggle should stack below the
 * horizontal category chip strip on narrow widths (`< 400.dp`) or large font scales (`>= 1.5f`).
 */
internal fun shouldStackDebugFilterToggle(
    availableWidth: Dp,
    effectiveFontScale: Float,
): Boolean {
    val safeScale = if (effectiveFontScale.isFinite()) effectiveFontScale.coerceAtLeast(0f) else 1.0f
    return (availableWidth != Dp.Unspecified && availableWidth < COMPACT_DEBUG_FILTER_STACK_MIN_WIDTH) ||
        safeScale >= LARGE_FONT_COLLAPSE_SCALE_THRESHOLD
}

/**
 * Returns `true` when a `DebugSettingRow` should stack its value below the key column on narrow
 * widths (`< 360.dp`) or large font scales (`>= 1.5f`) so long values never crush the key name.
 */
internal fun shouldStackDebugSettingValue(
    availableWidth: Dp,
    effectiveFontScale: Float,
): Boolean {
    val safeScale = if (effectiveFontScale.isFinite()) effectiveFontScale.coerceAtLeast(0f) else 1.0f
    return (availableWidth != Dp.Unspecified && availableWidth < COMPACT_DEBUG_ROW_VALUE_STACK_MIN_WIDTH) ||
        safeScale >= LARGE_FONT_COLLAPSE_SCALE_THRESHOLD
}

/**
 * Returns `true` when local chat top chrome should fold into the scrolling transcript in very
 * short containers (`< 280.dp`).
 */
internal fun shouldFoldChatTopChromeIntoTranscript(availableHeight: Dp): Boolean = availableHeight < COMPACT_LOCAL_TRANSCRIPT_HEADER_FOLD_MIN_HEIGHT

/**
 * Returns `true` when group detail bottom actions should fold into the scrolling list in very
 * short containers (`< 280.dp`).
 */
internal fun shouldFoldGroupDetailBottomActionsIntoList(availableHeight: Dp): Boolean = availableHeight < COMPACT_GROUP_DETAIL_BOTTOM_ACTIONS_FOLD_MIN_HEIGHT

/**
 * Returns `true` when Destinations Guide should manage its own vertical scroll because the
 * container is short (`< 460.dp`) or text scale is large (`>= 1.5f`).
 */
internal fun shouldUseOwnDestinationsScroll(
    unifiedScroll: Boolean,
    availableHeight: Dp,
    effectiveFontScale: Float,
): Boolean {
    val safeScale = if (effectiveFontScale.isFinite()) effectiveFontScale.coerceAtLeast(0f) else 1.0f
    return !unifiedScroll &&
        (safeScale >= LARGE_FONT_COLLAPSE_SCALE_THRESHOLD || availableHeight < COMPACT_DESTINATIONS_SCROLL_MIN_HEIGHT)
}

/**
 * Returns `true` when the LSL script editor body should enable outer vertical scroll in short
 * IME-reduced containers (`< 280.dp`).
 */
internal fun shouldUseCompactScriptEditorBodyScroll(availableHeight: Dp): Boolean = availableHeight < COMPACT_SCRIPT_EDITOR_BODY_SCROLL_MIN_HEIGHT

/**
 * Returns `true` when the post-disconnect chat sheet should render a unified compact list in
 * short containers (`< 360.dp`).
 */
internal fun shouldUseUnifiedCompactDisconnectList(availableHeight: Dp): Boolean = availableHeight < COMPACT_DISCONNECT_LIST_MIN_HEIGHT

/**
 * Returns `true` when a HUD telemetry overlay (Lag Meter / Performance Overlay) is constrained
 * to a compact vertical budget (`<= 140.dp`).
 */
internal fun isCompactHudOverlayHeightBudget(availableHeight: Dp): Boolean = availableHeight != Dp.Unspecified && availableHeight <= COMPACT_HUD_OVERLAY_MAX_HEIGHT_BUDGET

/**
 * Returns `true` when the world D-pad toolbar should use compact layout in short containers
 * (`0.dp < availableHeight < 400.dp`).
 */
internal fun shouldUseCompactDpadToolbar(availableHeight: Dp): Boolean = availableHeight > 0.dp && availableHeight < COMPACT_DPAD_TOOLBAR_MIN_HEIGHT

/** Height threshold (dp) below which OfflineBuildStudioScreen switches to unified compact scroll. */
internal const val OFFLINE_BUILD_STUDIO_COMPACT_SCROLL_MAX_HEIGHT_DP = 440f

/**
 * Returns `true` when [OfflineBuildStudioScreen] should switch to unified compact scroll based on
 * structural window height (`< 440.dp`) or large font scale (`>= 1.5x`).
 */
internal fun shouldUseOfflineBuildStudioCompactScroll(
    structuralHeightDp: Float,
    fontScale: Float,
): Boolean {
    val safeScale = if (fontScale.isFinite()) fontScale.coerceAtLeast(0f) else 1.0f
    return structuralHeightDp < OFFLINE_BUILD_STUDIO_COMPACT_SCROLL_MAX_HEIGHT_DP ||
        safeScale >= LARGE_FONT_COLLAPSE_SCALE_THRESHOLD
}
