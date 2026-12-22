package app.linkpoint.viewer.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import androidx.window.layout.WindowLayoutInfo
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.theme.LocalLargeTypeEnabled
import app.linkpoint.viewer.theme.effectiveFontScale
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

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
) {
    val isTabletop: Boolean
        get() = kind == DevicePostureKind.TABLETOP && isSeparating && hingeBoundsPx != null

    val isBook: Boolean
        get() = kind == DevicePostureKind.BOOK && isSeparating && hingeBoundsPx != null

    companion object {
        val FLAT = WindowPostureState()
    }
}

/** Active split-cockpit layout mode combining posture state and available viewport width. */
enum class SplitCockpitMode {
    NONE,
    WIDE_HORIZONTAL,
    TABLETOP,
    BOOK,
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

internal const val COMPACT_PHONE_MAX_WIDTH_DP = 600f
internal const val WIDE_RAIL_MIN_WIDTH_DP = LpLayoutModel.NARROW_BREAKPOINT_DP.toFloat()
internal const val PORTRAIT_TABLET_SPLIT_MIN_WIDTH_DP = 768f
internal const val PORTRAIT_TABLET_SPLIT_MIN_HEIGHT_DP = 900f
internal const val TABLET_HUD_MIN_WIDTH_DP = 800f
internal const val WIDE_SPLIT_MIN_WIDTH_DP = 840f
internal const val DESKTOP_SHEET_MIN_WIDTH_DP = 1024f
internal const val HEADER_COLLAPSE_FONT_SCALE_THRESHOLD = 1.3f
internal const val DEFAULT_MIN_CREASE_GAP_DP = 16f
internal const val DEFAULT_MIN_PANE_SIZE_DP = 120f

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
 * - Wide rail activates at `>= 720dp` (aligned with [LpLayoutModel.NARROW_BREAKPOINT_DP]).
 * - Tablet HUD activates at `>= 800dp`; compact phone HUD applies below `600dp`.
 * - Split layouts activate for separating `TABLETOP`/`BOOK` postures, portrait tablets
 *   (`>= 768dp` wide and `>= 900dp` tall), and landscape/square tablets (`>= 840dp` wide).
 * - Header actions stay expanded on wide and portrait-tablet viewports (`>= 720dp`) unless
 *   `effectiveFontScale(fontScale, largeTypeEnabled) > 1.3f`.
 */
internal fun classifyLinkpointWindowClass(
    widthDp: Float,
    heightDp: Float,
    posture: WindowPostureState = WindowPostureState.FLAT,
    fontScale: Float = 1.0f,
    largeTypeEnabled: Boolean = false,
): LinkpointWindowClass {
    val safeWidth = widthDp.coerceAtLeast(0f)
    val safeHeight = heightDp.coerceAtLeast(0f)
    val orientation = when {
        safeHeight > safeWidth -> WindowOrientation.PORTRAIT
        safeWidth > safeHeight -> WindowOrientation.LANDSCAPE
        else -> WindowOrientation.SQUARE
    }
    val isPortraitTablet = orientation == WindowOrientation.PORTRAIT &&
        safeWidth >= PORTRAIT_TABLET_SPLIT_MIN_WIDTH_DP &&
        safeHeight >= PORTRAIT_TABLET_SPLIT_MIN_HEIGHT_DP
    val splitMode = when {
        posture.isTabletop -> SplitCockpitMode.TABLETOP
        posture.isBook -> SplitCockpitMode.BOOK
        isPortraitTablet || safeWidth >= WIDE_SPLIT_MIN_WIDTH_DP -> SplitCockpitMode.WIDE_HORIZONTAL
        else -> SplitCockpitMode.NONE
    }
    val effectiveScale = effectiveFontScale(fontScale, largeTypeEnabled)
    val isCompactPhone = safeWidth < COMPACT_PHONE_MAX_WIDTH_DP
    val useWideRail = safeWidth >= WIDE_RAIL_MIN_WIDTH_DP
    val useTabletHud = safeWidth >= TABLET_HUD_MIN_WIDTH_DP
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
    )
}

/**
 * Resolves the active [SplitCockpitMode] from the centralized [LinkpointWindowClass].
 */
internal fun resolveSplitCockpitMode(
    windowClass: LinkpointWindowClass,
): SplitCockpitMode = windowClass.splitMode

/**
 * Resolves the active [SplitCockpitMode] from container dimensions and current [WindowPostureState].
 *
 * Separating tabletop and book postures activate split mode regardless of viewport size.
 * Portrait tablets (`>= 768dp x >= 900dp`) and landscape/square tablets (`>= 840dp`) activate
 * [SplitCockpitMode.WIDE_HORIZONTAL].
 */
internal fun resolveSplitCockpitMode(
    availWidthDp: Float,
    posture: WindowPostureState,
    availHeightDp: Float = 0f,
): SplitCockpitMode = classifyLinkpointWindowClass(
    widthDp = availWidthDp,
    heightDp = availHeightDp,
    posture = posture,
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
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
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
    val fontScale = density.fontScale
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
 * Returns the ambient [LocalLinkpointWindowClass] provided by [LinkpointApp], or computes a live
 * [LinkpointWindowClass] when rendered standalone (e.g. in isolated Compose tests or previews).
 */
@Composable
internal fun currentLinkpointWindowClass(): LinkpointWindowClass = LocalLinkpointWindowClass.current ?: rememberLinkpointWindowClass()
