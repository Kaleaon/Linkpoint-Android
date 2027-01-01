package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.SheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.DialogFooterDividerKind
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LocalAeroGlossHost
import app.linkpoint.viewer.theme.LocalFrostedBackdropHost
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LocalLinkpointMotion
import app.linkpoint.viewer.theme.LocalTonalContainerTier
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.RegisterBackdropBlurOverlay
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SyncDialogWindowSystemBars
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.resolveTonalSurfaceTier
import app.linkpoint.viewer.ui.COMPACT_HEIGHT_MIN_DP
import app.linkpoint.viewer.ui.ModalSoftKeyBar
import app.linkpoint.viewer.ui.dispatchComposeKeyEvent
import app.linkpoint.viewer.ui.rememberEffectiveImeVisible
import app.linkpoint.viewer.ui.safeAreaChromeInsets
import app.linkpoint.viewer.ui.safeAreaChromePadding
import app.linkpoint.viewer.ui.safeBottomBarOrImePadding
import app.linkpoint.viewer.ui.safeBottomBarPadding
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
const val THEMED_SHEET_ART_DECO_DRAG_HANDLE_TAG = "themed_sheet_art_deco_drag_handle"
const val THEMED_SHEET_STARGATE_DRAG_HANDLE_TAG = "themed_sheet_stargate_drag_handle"

/**
 * Semantic drag-handle geometry per [LayoutPack] so bottom sheets replace the stock Material 3
 * pill with a pack-native drag indicator.
 */
enum class SheetDragHandleStyle {
    ROUNDED_PILL,
    SHARP_BAR,
    CHAMFERED_BAR,
    STARGATE_CHEVRON_HANDLE,
    LCARS_DUAL_CAPSULE,
    TERMINAL_RULE,
    ART_DECO_STEPPED_RULE,
}

/**
 * Semantic overlay archetype controlling responsive tablet and desktop presentation breakpoints
 * for [ThemedBottomSheet].
 */
enum class AdaptiveSheetArchetype {
    /** Always presents as a modal bottom sheet across all window sizes. */
    DEFAULT,

    /**
     * `world-hud-drawer` (e.g. World tools, worn HUDs, map legend): bottom sheet `< 600.dp`,
     * `340.dp` trailing side sheet `600..1023.dp`, `360.dp` trailing side sheet `>= 1024.dp`,
     * rendered with a transparent scrim so the live 3D scene remains un-dimmed.
     */
    WORLD_HUD_DRAWER,

    /**
     * `content-reader-sheet` (e.g. Notecard reader): bottom sheet `< 600.dp`, `480.dp` trailing
     * side sheet `600..1023.dp`, `560.dp` centered modal `>= 1024.dp`.
     */
    CONTENT_READER,

    /**
     * `creative-studio-sheet` (e.g. Theme Studio): bottom sheet `< 600.dp`, single-column
     * centered modal capped at `min(640.dp, 85% viewport)` for `600..839.dp`, two-column trailing
     * side sheet capped at `min(840.dp, viewport - 32.dp)` for `840..1023.dp` so four `176.dp`
     * tiles fit at all densities, and `1040.dp` two-column centered modal `>= 1024.dp`.
     */
    CREATIVE_STUDIO,
}

/** Resolved adaptive surface presentation for [ThemedBottomSheet]. */
enum class AdaptiveSheetPresentation {
    BOTTOM_SHEET,
    TRAILING_SIDE_SHEET,
    CENTERED_MODAL,
}

/** Resolved breakpoint specification provided to sheet content via [LocalAdaptiveSheetSpec]. */
data class AdaptiveSheetSpec(
    val presentation: AdaptiveSheetPresentation,
    val maxWidth: Dp,
    val twoColumn: Boolean = false,
)

val ADAPTIVE_SHEET_TABLET_MIN_WIDTH_DP: Dp = 600.dp
val ADAPTIVE_SHEET_STUDIO_TWO_COLUMN_MIN_WIDTH_DP: Dp = 840.dp
val ADAPTIVE_SHEET_DESKTOP_MIN_WIDTH_DP: Dp = 1024.dp

/** Current [AdaptiveSheetSpec] exposed to [ThemedBottomSheet] content. */
val LocalAdaptiveSheetSpec = compositionLocalOf {
    AdaptiveSheetSpec(
        presentation = AdaptiveSheetPresentation.BOTTOM_SHEET,
        maxWidth = Dp.Unspecified,
        twoColumn = false,
    )
}

/**
 * Active horizontal split-cockpit geometry for the leading 3D World pane in window coordinates,
 * published via [LocalSplitCockpitWorldPaneBounds] so [AdaptiveSheetArchetype.WORLD_HUD_DRAWER]
 * can anchor to the trailing edge of the leading World pane without colliding with the trailing
 * 44% docked 2D cockpit pane.
 */
data class SplitCockpitWorldPaneBounds(
    val isHorizontalSplitActive: Boolean = false,
    val leftPx: Float = 0f,
    val topPx: Float = 0f,
    val widthPx: Float = 0f,
    val heightPx: Float = 0f,
) {
    val rightPx: Float get() = leftPx + widthPx
    val bottomPx: Float get() = topPx + heightPx
    val hasValidBounds: Boolean get() = isHorizontalSplitActive && widthPx > 0f && heightPx > 0f
}

/**
 * Publishes the active horizontal split-cockpit leading World pane bounds (in window pixels) to
 * modal overlays opened from the 3D World viewport.
 */
val LocalSplitCockpitWorldPaneBounds = compositionLocalOf { SplitCockpitWorldPaneBounds() }

/**
 * Pure, JVM-testable helper computing fallback leading World pane bounds in window coordinates
 * before `onGloballyPositioned` fires on the live `world_split_primary_pane`.
 */
fun resolveHorizontalSplitWorldPaneBounds(
    isHorizontalSplitActive: Boolean,
    containerOriginInWindow: Offset,
    containerWidthPx: Float,
    containerHeightPx: Float,
    worldWeight: Float,
    layoutDirection: LayoutDirection = LayoutDirection.Ltr,
): SplitCockpitWorldPaneBounds {
    if (!isHorizontalSplitActive || containerWidthPx <= 0f || containerHeightPx <= 0f) {
        return SplitCockpitWorldPaneBounds(isHorizontalSplitActive = isHorizontalSplitActive)
    }
    val clampedWeight = worldWeight.coerceIn(0f, 1f)
    val paneWidthPx = containerWidthPx * clampedWeight
    val paneLeftPx = if (layoutDirection == LayoutDirection.Rtl) {
        containerOriginInWindow.x + (containerWidthPx - paneWidthPx)
    } else {
        containerOriginInWindow.x
    }
    return SplitCockpitWorldPaneBounds(
        isHorizontalSplitActive = true,
        leftPx = paneLeftPx,
        topPx = containerOriginInWindow.y,
        widthPx = paneWidthPx,
        heightPx = containerHeightPx,
    )
}

enum class WorldHudDrawerSplitAnchorMode {
    FULL_WINDOW_UNSCRIMMED,
    LEADING_WORLD_PANE_UNSCRIMMED,
    CONSTRAINED_SCRIMMED_FALLBACK,
}

data class WorldHudDrawerSplitPlacement(
    val mode: WorldHudDrawerSplitAnchorMode,
    val useScrimFallback: Boolean,
)

/**
 * Pure, JVM-testable placement resolver for [AdaptiveSheetArchetype.WORLD_HUD_DRAWER] in
 * horizontal split-cockpit mode.
 *
 * - Full-window World, vertical stacked splits, and hinge-constrained foldable postures preserve
 *   their existing un-scrimmed [HingeSafeModalFrame] / `Alignment.CenterEnd` behavior.
 * - Active horizontal split-cockpit anchors the drawer inside the leading World pane when that
 *   pane can cleanly host [drawerMaxWidthDp].
 * - When the leading pane is narrower than [drawerMaxWidthDp] (or has no valid bounds yet), falls
 *   back to a scrimmed overlay (`FLAG_DIM_BEHIND` enabled) so the drawer never floats un-scrimmed
 *   over the trailing 2D docked pane.
 */
fun resolveWorldHudDrawerSplitPlacement(
    archetype: AdaptiveSheetArchetype,
    presentation: AdaptiveSheetPresentation,
    drawerMaxWidthDp: Dp,
    splitWorldPaneBounds: SplitCockpitWorldPaneBounds,
    density: Density,
    isHingeConstrained: Boolean,
): WorldHudDrawerSplitPlacement {
    if (
        archetype != AdaptiveSheetArchetype.WORLD_HUD_DRAWER ||
        presentation != AdaptiveSheetPresentation.TRAILING_SIDE_SHEET ||
        !splitWorldPaneBounds.isHorizontalSplitActive ||
        isHingeConstrained
    ) {
        return WorldHudDrawerSplitPlacement(
            mode = WorldHudDrawerSplitAnchorMode.FULL_WINDOW_UNSCRIMMED,
            useScrimFallback = false,
        )
    }
    if (!splitWorldPaneBounds.hasValidBounds) {
        return WorldHudDrawerSplitPlacement(
            mode = WorldHudDrawerSplitAnchorMode.CONSTRAINED_SCRIMMED_FALLBACK,
            useScrimFallback = true,
        )
    }
    val leadingPaneWidthDp = with(density) { splitWorldPaneBounds.widthPx.toDp() }
    val minRequiredWidthDp = if (drawerMaxWidthDp != Dp.Unspecified) {
        drawerMaxWidthDp
    } else {
        340.dp
    }
    return if (leadingPaneWidthDp >= minRequiredWidthDp) {
        WorldHudDrawerSplitPlacement(
            mode = WorldHudDrawerSplitAnchorMode.LEADING_WORLD_PANE_UNSCRIMMED,
            useScrimFallback = false,
        )
    } else {
        WorldHudDrawerSplitPlacement(
            mode = WorldHudDrawerSplitAnchorMode.CONSTRAINED_SCRIMMED_FALLBACK,
            useScrimFallback = true,
        )
    }
}

/**
 * Pure breakpoint resolver mapping [windowWidthDp], [archetype], [windowHeightDp], optional
 * [safePaneWidthDp], optional [safePaneHeightDp], and optional reading [lookMeasure] to an
 * [AdaptiveSheetSpec].
 *
 * Compact-height viewports (`< 480.dp`, such as phones in landscape or tabletop foldable panes
 * where [safePaneHeightDp] is below `480.dp`) stay in single-column
 * [AdaptiveSheetPresentation.BOTTOM_SHEET] mode. For [AdaptiveSheetArchetype.CONTENT_READER],
 * tablet and desktop widths are clamped to [lookMeasure] via [effectiveResponsiveMaxWidth] so
 * editorial packs like Press honor their reading measure (520dp). When [safePaneWidthDp] is
 * specified (separating foldable posture), `TRAILING_SIDE_SHEET` and `CENTERED_MODAL` widths are
 * clamped to [safePaneWidthDp], and `CREATIVE_STUDIO` drops back to single-column layout when the
 * safe pane is narrower than [ADAPTIVE_SHEET_TABLET_MIN_WIDTH_DP].
 */
fun resolveAdaptiveSheetSpec(
    windowWidthDp: Dp,
    archetype: AdaptiveSheetArchetype,
    windowHeightDp: Dp = COMPACT_HEIGHT_MIN_DP.dp,
    safePaneWidthDp: Dp = Dp.Unspecified,
    safePaneHeightDp: Dp = Dp.Unspecified,
    lookMeasure: Dp? = null,
): AdaptiveSheetSpec {
    val effectiveHeightDp = if (safePaneHeightDp != Dp.Unspecified && safePaneHeightDp > 0.dp) {
        safePaneHeightDp
    } else {
        windowHeightDp
    }
    val bottomSheetMaxWidth = effectiveResponsiveMaxWidth(
        maxWidth = Dp.Unspecified,
        lookMeasure = lookMeasure,
    )
    val baseSpec = if (effectiveHeightDp < COMPACT_HEIGHT_MIN_DP.dp) {
        AdaptiveSheetSpec(
            presentation = AdaptiveSheetPresentation.BOTTOM_SHEET,
            maxWidth = bottomSheetMaxWidth,
            twoColumn = false,
        )
    } else {
        when (archetype) {
            AdaptiveSheetArchetype.DEFAULT -> AdaptiveSheetSpec(
                presentation = AdaptiveSheetPresentation.BOTTOM_SHEET,
                maxWidth = bottomSheetMaxWidth,
                twoColumn = false,
            )

            AdaptiveSheetArchetype.WORLD_HUD_DRAWER -> when {
                windowWidthDp < ADAPTIVE_SHEET_TABLET_MIN_WIDTH_DP -> AdaptiveSheetSpec(
                    presentation = AdaptiveSheetPresentation.BOTTOM_SHEET,
                    maxWidth = bottomSheetMaxWidth,
                    twoColumn = false,
                )

                windowWidthDp < ADAPTIVE_SHEET_DESKTOP_MIN_WIDTH_DP -> AdaptiveSheetSpec(
                    presentation = AdaptiveSheetPresentation.TRAILING_SIDE_SHEET,
                    maxWidth = 340.dp,
                    twoColumn = false,
                )

                else -> AdaptiveSheetSpec(
                    presentation = AdaptiveSheetPresentation.TRAILING_SIDE_SHEET,
                    maxWidth = 360.dp,
                    twoColumn = false,
                )
            }

            AdaptiveSheetArchetype.CONTENT_READER -> when {
                windowWidthDp < ADAPTIVE_SHEET_TABLET_MIN_WIDTH_DP -> AdaptiveSheetSpec(
                    presentation = AdaptiveSheetPresentation.BOTTOM_SHEET,
                    maxWidth = bottomSheetMaxWidth,
                    twoColumn = false,
                )

                windowWidthDp < ADAPTIVE_SHEET_DESKTOP_MIN_WIDTH_DP -> AdaptiveSheetSpec(
                    presentation = AdaptiveSheetPresentation.TRAILING_SIDE_SHEET,
                    maxWidth = effectiveResponsiveMaxWidth(maxWidth = 480.dp, lookMeasure = lookMeasure),
                    twoColumn = false,
                )

                else -> AdaptiveSheetSpec(
                    presentation = AdaptiveSheetPresentation.CENTERED_MODAL,
                    maxWidth = effectiveResponsiveMaxWidth(maxWidth = 560.dp, lookMeasure = lookMeasure),
                    twoColumn = false,
                )
            }

            AdaptiveSheetArchetype.CREATIVE_STUDIO -> when {
                windowWidthDp < ADAPTIVE_SHEET_TABLET_MIN_WIDTH_DP -> AdaptiveSheetSpec(
                    presentation = AdaptiveSheetPresentation.BOTTOM_SHEET,
                    maxWidth = bottomSheetMaxWidth,
                    twoColumn = false,
                )

                windowWidthDp < ADAPTIVE_SHEET_STUDIO_TWO_COLUMN_MIN_WIDTH_DP -> AdaptiveSheetSpec(
                    presentation = AdaptiveSheetPresentation.CENTERED_MODAL,
                    maxWidth = (windowWidthDp * 0.85f).coerceAtMost(640.dp),
                    twoColumn = false,
                )

                windowWidthDp < ADAPTIVE_SHEET_DESKTOP_MIN_WIDTH_DP -> AdaptiveSheetSpec(
                    presentation = AdaptiveSheetPresentation.TRAILING_SIDE_SHEET,
                    maxWidth = (windowWidthDp - 32.dp).coerceAtMost(840.dp),
                    twoColumn = true,
                )

                else -> AdaptiveSheetSpec(
                    presentation = AdaptiveSheetPresentation.CENTERED_MODAL,
                    maxWidth = 1040.dp,
                    twoColumn = true,
                )
            }
        }
    }
    if (safePaneWidthDp == Dp.Unspecified || safePaneWidthDp <= 0.dp) {
        return baseSpec
    }
    val clampedMaxWidth = if (baseSpec.maxWidth != Dp.Unspecified) {
        baseSpec.maxWidth.coerceAtMost(safePaneWidthDp)
    } else {
        baseSpec.maxWidth
    }
    val clampedTwoColumn = baseSpec.twoColumn && safePaneWidthDp >= ADAPTIVE_SHEET_TABLET_MIN_WIDTH_DP
    return baseSpec.copy(
        maxWidth = clampedMaxWidth,
        twoColumn = clampedTwoColumn,
    )
}

/**
 * Pure, JVM-testable scrim color resolver for adaptive [ThemedBottomSheet] presentations.
 *
 * [AdaptiveSheetArchetype.WORLD_HUD_DRAWER] uses [Color.Transparent] so the live 3D viewport and
 * world map remain un-dimmed beside the trailing side drawer while preserving tap-outside dismissal.
 */
fun adaptiveSheetScrimColorFor(
    archetype: AdaptiveSheetArchetype,
    scrimBaseColor: Color,
    forceScrimFallback: Boolean = false,
): Color = if (archetype == AdaptiveSheetArchetype.WORLD_HUD_DRAWER && !forceScrimFallback) {
    Color.Transparent
} else {
    scrimBaseColor.copy(alpha = 0.55f)
}

/**
 * Pure, JVM-testable resolver for pack-matched top sheet corner geometry across all 21 packs.
 */
fun sheetTopShapeFor(pack: LayoutPack): Shape = LookResolver.sheetTopShapeFor(pack)

/**
 * Pure, JVM-testable resolver for leading-edge sheet corner geometry (`topStart` and `bottomStart`
 * shaped, trailing `topEnd` and `bottomEnd` flat `0.dp`) used by trailing side sheets across all
 * 21 layout packs.
 */
fun sheetLeadingEdgeShapeFor(pack: LayoutPack): Shape = LookResolver.sheetLeadingEdgeShapeFor(pack)

/**
 * Pure, JVM-testable resolver selecting pack-native corner geometry for each
 * [AdaptiveSheetPresentation]:
 * - [AdaptiveSheetPresentation.BOTTOM_SHEET] -> [sheetTopShapeFor]
 * - [AdaptiveSheetPresentation.TRAILING_SIDE_SHEET] -> [sheetLeadingEdgeShapeFor]
 * - [AdaptiveSheetPresentation.CENTERED_MODAL] -> [dialogShape]
 */
fun adaptiveSheetShapeFor(
    pack: LayoutPack,
    presentation: AdaptiveSheetPresentation,
    dialogShape: Shape,
): Shape = when (presentation) {
    AdaptiveSheetPresentation.BOTTOM_SHEET -> sheetTopShapeFor(pack)
    AdaptiveSheetPresentation.TRAILING_SIDE_SHEET -> sheetLeadingEdgeShapeFor(pack)
    AdaptiveSheetPresentation.CENTERED_MODAL -> dialogShape
}

/**
 * Pure, JVM-testable responsive height cap for [AdaptiveSheetPresentation.CENTERED_MODAL],
 * matching [ThemedDialog]'s `680.dp` ceiling while staying within `85%` of shorter viewports.
 */
fun centeredModalMaxHeightFor(windowHeightDp: Dp): Dp = if (windowHeightDp > 0.dp) {
    (windowHeightDp * 0.85f).coerceAtMost(680.dp)
} else {
    680.dp
}

/**
 * Pure, JVM-testable resolver for the pack-native drag handle indicator across all 21 packs.
 */
fun sheetDragHandleStyleFor(pack: LayoutPack): SheetDragHandleStyle = when (pack.look.card) {
    CardStyle.CAP -> SheetDragHandleStyle.LCARS_DUAL_CAPSULE

    CardStyle.CHAMFER -> if (pack.navChrome == NavChrome.STARGATE_COMMAND) {
        SheetDragHandleStyle.STARGATE_CHEVRON_HANDLE
    } else {
        SheetDragHandleStyle.CHAMFERED_BAR
    }

    CardStyle.FLAT -> SheetDragHandleStyle.SHARP_BAR

    CardStyle.CRT -> SheetDragHandleStyle.TERMINAL_RULE

    CardStyle.BOX -> when {
        pack.navChrome == NavChrome.PIP_BOY || pack.navChrome == NavChrome.BOTTOM_TERMINAL ->
            SheetDragHandleStyle.TERMINAL_RULE

        pack.isSharpCorners || pack.cornerSmall == 0.dp -> SheetDragHandleStyle.SHARP_BAR

        else -> SheetDragHandleStyle.ROUNDED_PILL
    }

    CardStyle.RULE, CardStyle.QUIET -> when {
        pack.navChrome == NavChrome.LEFT_RAIL -> SheetDragHandleStyle.ART_DECO_STEPPED_RULE
        pack.isSharpCorners -> SheetDragHandleStyle.SHARP_BAR
        else -> SheetDragHandleStyle.ROUNDED_PILL
    }

    CardStyle.BEVEL -> if (LookResolver.isSharpBevel(pack)) {
        SheetDragHandleStyle.SHARP_BAR
    } else {
        SheetDragHandleStyle.ROUNDED_PILL
    }

    CardStyle.SOFT, CardStyle.GLOSS, CardStyle.FROSTED, CardStyle.TONAL -> if (pack.isSharpCorners) {
        SheetDragHandleStyle.SHARP_BAR
    } else {
        SheetDragHandleStyle.ROUNDED_PILL
    }
}

/**
 * Resolves the clip shape for [SheetDragHandleStyle.ROUNDED_PILL] via [ResolvedLook.badgeShape]
 * and [SheetDragHandleStyle.CHAMFERED_BAR] via [LookResolver.sheetChamferDragHandleShapeFor],
 * keeping pack-native geometry routed through [LookResolver].
 */
fun sheetDragHandleShapeFor(
    style: SheetDragHandleStyle,
    resolvedLook: ResolvedLook,
): Shape? = when (style) {
    SheetDragHandleStyle.ROUNDED_PILL -> resolvedLook.badgeShape

    SheetDragHandleStyle.CHAMFERED_BAR -> LookResolver.sheetChamferDragHandleShapeFor(resolvedLook)

    SheetDragHandleStyle.SHARP_BAR,
    SheetDragHandleStyle.STARGATE_CHEVRON_HANDLE,
    SheetDragHandleStyle.LCARS_DUAL_CAPSULE,
    SheetDragHandleStyle.TERMINAL_RULE,
    SheetDragHandleStyle.ART_DECO_STEPPED_RULE,
    -> null
}

/**
 * Renders the pack-native drag indicator bar inside [ThemedBottomSheet].
 */
@Composable
fun ThemedSheetDragHandle(
    style: SheetDragHandleStyle,
    color: Color,
    modifier: Modifier = Modifier,
    secondaryColor: Color = MaterialTheme.colorScheme.secondary,
    surfaceBackground: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
) {
    val resolvedLook = LocalLinkpointLook.current
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(
                top = LocalLinkpointDensity.current.rowVerticalPadding,
                bottom = LocalLinkpointDensity.current.compactSpacing,
            ),
        contentAlignment = Alignment.Center,
    ) {
        when (style) {
            SheetDragHandleStyle.ROUNDED_PILL -> Box(
                Modifier
                    .width(36.dp)
                    .height(4.dp)
                    .clip(sheetDragHandleShapeFor(style, resolvedLook) ?: resolvedLook.badgeShape)
                    .background(color),
            )

            SheetDragHandleStyle.SHARP_BAR -> Box(
                Modifier
                    .width(40.dp)
                    .height(3.dp)
                    .background(color),
            )

            SheetDragHandleStyle.CHAMFERED_BAR -> Box(
                Modifier
                    .width(44.dp)
                    .height(4.dp)
                    .clip(
                        sheetDragHandleShapeFor(style, resolvedLook)
                            ?: LookResolver.sheetChamferDragHandleShapeFor(resolvedLook),
                    )
                    .background(color),
            )

            SheetDragHandleStyle.STARGATE_CHEVRON_HANDLE -> StargateChevronDragHandle(
                accentColor = color,
                surfaceBackground = surfaceBackground,
            )

            SheetDragHandleStyle.LCARS_DUAL_CAPSULE -> LcarsDualCapsuleHandle(
                primaryColor = color,
                secondaryColor = secondaryColor,
            )

            SheetDragHandleStyle.TERMINAL_RULE -> Row(
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.width(6.dp).height(3.dp).background(color))
                Box(Modifier.width(28.dp).height(3.dp).background(color))
                Box(Modifier.width(6.dp).height(3.dp).background(color))
            }

            SheetDragHandleStyle.ART_DECO_STEPPED_RULE -> ArtDecoSteppedDragHandle(
                fallbackAccent = color,
                surfaceBackground = surfaceBackground,
            )
        }
    }
}

@Composable
private fun ArtDecoSteppedDragHandle(
    fallbackAccent: Color,
    surfaceBackground: Color,
) {
    val metallic = LocalLinkpoint.current.metallic
    val reducedMotion = rememberReducedMotionEnabled() || LocalLinkpointMotion.current.isMotionCollapsed
    val highContrast = rememberHighContrastEnabled() || LocalLinkpointLook.current.highContrast
    val style = remember(metallic, fallbackAccent, reducedMotion, highContrast, surfaceBackground) {
        resolveArtDecoMetallicStyle(
            metallic = metallic,
            fallbackAccent = fallbackAccent,
            reducedMotion = reducedMotion,
            highContrast = highContrast,
            isFocused = true,
            surfaceBackground = surfaceBackground,
        )
    }
    Canvas(
        modifier = Modifier
            .width(56.dp)
            .height(8.dp)
            .testTag(THEMED_SHEET_ART_DECO_DRAG_HANDLE_TAG),
    ) {
        val w = size.width
        val h = size.height
        if (w <= 4f || h <= 2f) return@Canvas
        val cx = w / 2f
        val cy = h / 2f
        val brush = style.horizontalBrush(w)
        val diamondHalf = 3.dp.toPx().coerceAtMost(h / 2f)
        val diamondGap = 3.dp.toPx()
        val innerBarHeight = 3.dp.toPx().coerceAtMost(h)
        val outerBarHeight = 1.5.dp.toPx().coerceAtLeast(1f)
        val innerStart = (diamondHalf + diamondGap).coerceAtMost(cx)
        val outerLength = 12.dp.toPx().coerceAtMost((cx - innerStart).coerceAtLeast(0f))
        val innerEnd = (cx - outerLength).coerceAtLeast(innerStart)

        // Centered geometric diamond accent
        val diamondPath = Path().apply {
            moveTo(cx, cy - diamondHalf)
            lineTo(cx + diamondHalf, cy)
            lineTo(cx, cy + diamondHalf)
            lineTo(cx - diamondHalf, cy)
            close()
        }
        drawPath(path = diamondPath, brush = brush)

        // Inner stepped horizontal bars flanking the center diamond
        val innerWidth = (innerEnd - innerStart).coerceAtLeast(0f)
        if (innerWidth > 0f) {
            drawRect(
                brush = brush,
                topLeft = Offset(cx - innerEnd, cy - innerBarHeight / 2f),
                size = Size(innerWidth, innerBarHeight),
            )
            drawRect(
                brush = brush,
                topLeft = Offset(cx + innerStart, cy - innerBarHeight / 2f),
                size = Size(innerWidth, innerBarHeight),
            )
        }

        // Outer stepped hairline wings
        if (outerLength > 0f) {
            drawRect(
                brush = brush,
                topLeft = Offset(0f, cy - outerBarHeight / 2f),
                size = Size(outerLength, outerBarHeight),
            )
            drawRect(
                brush = brush,
                topLeft = Offset(w - outerLength, cy - outerBarHeight / 2f),
                size = Size(outerLength, outerBarHeight),
            )
        }
    }
}

@Composable
private fun StargateChevronDragHandle(
    accentColor: Color,
    surfaceBackground: Color,
) {
    val cs = MaterialTheme.colorScheme
    val highContrast = rememberHighContrastEnabled() || LocalLinkpointLook.current.highContrast
    val tactical = remember(cs, accentColor, surfaceBackground, highContrast) {
        stargateTacticalColors(
            colorScheme = cs,
            accentColor = accentColor,
            surfaceBackground = surfaceBackground,
            highContrast = highContrast,
        )
    }
    val chevronPath = remember { Path() }
    Canvas(
        modifier = Modifier
            .width(52.dp)
            .height(6.dp)
            .testTag(THEMED_SHEET_STARGATE_DRAG_HANDLE_TAG),
    ) {
        val w = size.width
        val h = size.height
        if (w <= 4f || h <= 2f) return@Canvas

        val cx = w * 0.5f
        val centerW = 18.dp.toPx().coerceAtMost(w * 0.4f)
        val gap = 4.dp.toPx().coerceAtMost(w * 0.1f)
        val flankW = 12.dp.toPx().coerceAtMost(((w - centerW) * 0.5f - gap).coerceAtLeast(0f))
        val centerTip = 3.dp.toPx().coerceAtMost(centerW * 0.25f)
        val flankTip = 2.dp.toPx().coerceAtMost(flankW * 0.25f)
        val flankH = (h * 0.67f).coerceAtLeast(2.dp.toPx()).coerceAtMost(h)
        val flankTop = (h - flankH) * 0.5f

        fun drawChevron(left: Float, top: Float, width: Float, height: Float, tip: Float, color: Color) {
            if (width <= 0f || height <= 0f) return
            chevronPath.rewind()
            chevronPath.moveTo(left, top)
            chevronPath.lineTo(left + width, top)
            chevronPath.lineTo(left + width - tip, top + height)
            chevronPath.lineTo(left + tip, top + height)
            chevronPath.close()
            drawPath(path = chevronPath, color = color)
        }

        // Flanking idle chevrons (symmetric left and right)
        val centerLeft = cx - centerW * 0.5f
        val centerRight = cx + centerW * 0.5f
        if (flankW > 0f) {
            drawChevron(
                left = centerLeft - gap - flankW,
                top = flankTop,
                width = flankW,
                height = flankH,
                tip = flankTip,
                color = tactical.chevronIdle,
            )
            drawChevron(
                left = centerRight + gap,
                top = flankTop,
                width = flankW,
                height = flankH,
                tip = flankTip,
                color = tactical.chevronIdle,
            )
        }

        // Center active lock chevron
        drawChevron(
            left = centerLeft,
            top = 0f,
            width = centerW,
            height = h,
            tip = centerTip,
            color = tactical.chevronActive,
        )
    }
}

/**
 * Pure, JVM-testable resolver for four-corner shader radii on [ThemedDockedSheetSurface] and
 * chrome surfaces. Resolves all four corners directly from [CornerBasedShape] so asymmetric
 * trailing side sheets (`topStart`/`bottomStart` rounded, `topEnd`/`bottomEnd` flat `0.dp`)
 * and bottom sheets (`topStart`/`topEnd` rounded, `bottomStart`/`bottomEnd` flat `0.dp`) match
 * their clipped surface shape without exposing corner notches.
 */
fun resolveSheetShaderCornerRadii(
    pack: LayoutPack,
    shape: Shape = sheetTopShapeFor(pack),
): SurfaceCornerRadii {
    if (shape == RectangleShape) return SurfaceCornerRadii.Zero
    if (shape is CornerBasedShape) {
        val probeDensity = Density(1f)
        val probeSize = Size(1000f, 1000f)
        return SurfaceCornerRadii(
            topStart = shape.topStart.toPx(probeSize, probeDensity).coerceAtLeast(0f).dp,
            topEnd = shape.topEnd.toPx(probeSize, probeDensity).coerceAtLeast(0f).dp,
            bottomEnd = shape.bottomEnd.toPx(probeSize, probeDensity).coerceAtLeast(0f).dp,
            bottomStart = shape.bottomStart.toPx(probeSize, probeDensity).coerceAtLeast(0f).dp,
        )
    }
    val fallback = if (pack.cornerLarge > 0.dp) pack.cornerLarge else 14.dp
    return SurfaceCornerRadii.all(fallback)
}

/**
 * Pure, JVM-testable resolver for bottom-corner shader radius on [ThemedDockedSheetSurface].
 * Returns `0.dp` whenever [shape] has flat bottom edges (including [sheetTopShapeFor] on all
 * docked and modal bottom sheets) so `FROSTED` and `GLOSS` shaders never round off bottom corners.
 */
fun resolveSheetShaderBottomCornerRadius(
    pack: LayoutPack,
    shape: Shape = sheetTopShapeFor(pack),
): Dp {
    if (shape == RectangleShape) return 0.dp
    if (shape is CornerBasedShape) {
        val probeDensity = Density(1f)
        val probeSize = Size(1000f, 1000f)
        val bottomStartPx = shape.bottomStart.toPx(probeSize, probeDensity)
        val bottomEndPx = shape.bottomEnd.toPx(probeSize, probeDensity)
        if (bottomStartPx == 0f && bottomEndPx == 0f) return 0.dp
    }
    return if (pack.cornerLarge > 0.dp) pack.cornerLarge else 14.dp
}

/**
 * Reusable layout-pack-native docked sheet surface for non-modal bottom sheet hosts and
 * [ThemedBottomSheet], applying pack chrome decoration and TalkBack `paneTitle` semantics.
 */
@Composable
fun ThemedDockedSheetSurface(
    modifier: Modifier = Modifier,
    contentModifier: Modifier = Modifier,
    accentColor: Color = MaterialTheme.colorScheme.primary,
    paneTitleText: String? = null,
    showDragHandle: Boolean = true,
    applyNavigationBarsPadding: Boolean = true,
    applyImePadding: Boolean = true,
    shape: Shape? = null,
    insetsModifier: Modifier? = null,
    topSurfaceColor: Color? = null,
    frameContainerColor: Color? = null,
    dragHandle: (@Composable (SheetDragHandleStyle, Color) -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val pack = LocalLinkpointLayout.current
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val resolvedLook = LocalLinkpointLook.current
    val glassEnabled = LocalGlassEffectsEnabled.current
    val tokens = modalChromeTokens(
        pack = pack,
        accentColor = accentColor,
        colorScheme = cs,
        typography = MaterialTheme.typography,
        extra = lp,
        resolvedLook = resolvedLook,
        glassEnabled = glassEnabled,
    )
    val sheetShape = shape ?: sheetTopShapeFor(pack)
    val shaderCornerRadii = resolveSheetShaderCornerRadii(pack = pack, shape = sheetShape)
    val shaderBottomCornerRadius = resolveSheetShaderBottomCornerRadius(pack = pack, shape = sheetShape)
    val dragHandleStyle = sheetDragHandleStyleFor(pack)

    val baseSurfaceModifier = modifier
        .fillMaxWidth()
        .then(
            if (!paneTitleText.isNullOrBlank()) {
                Modifier.accessibleOverlayPane(paneTitleText)
            } else {
                Modifier.semantics { isTraversalGroup = true }
            },
        )

    val elevation = chromeElevationFor(
        shadowPolicy = tokens.panelStyle.shadowPolicy,
        elevatedShadow = 10.dp,
        bevelShadow = 2.dp,
        isTransparentSurface = tokens.surfaceColor == Color.Transparent,
        flatOverlayChrome = tokens.panelStyle.flatOverlayChrome,
        suppressTonalElevation = tokens.panelStyle.suppressTonalElevation,
    )

    val decorationKind = resolveChromeSurfaceDecorationKind(
        pack = pack,
        hasContainerColorOverride = false,
        glassEnabled = glassEnabled,
        highContrast = resolvedLook.highContrast,
        inFrostedHost = false,
    )
    val isFrostedHost = decorationKind == ChromeSurfaceDecorationKind.FROSTED
    val isAeroGlossHost = decorationKind == ChromeSurfaceDecorationKind.GLOSS
    val frameSurfaceColors = resolveDockedSheetFrameSurfaceColors(
        tokens = tokens,
        hasTopDragHandle = dragHandle != null || showDragHandle,
        topSurfaceColor = topSurfaceColor,
        frameContainerColor = frameContainerColor,
    )

    Surface(
        modifier = baseSurfaceModifier,
        shape = sheetShape,
        color = tokens.surfaceColor,
        contentColor = if (isFrostedHost) resolvedLook.liquidGlassForeground else tokens.contentColor,
        border = tokens.border,
        tonalElevation = elevation.tonal,
        shadowElevation = elevation.shadow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .rememberThemedChromeSurfaceDecoration(
                    pack = pack,
                    accentColor = accentColor,
                    colorScheme = cs,
                    glassAlpha = 0.88f,
                    bottomCornerRadius = shaderBottomCornerRadius,
                    drawRim = tokens.border == null,
                    glassEnabled = glassEnabled,
                    cornerRadii = shaderCornerRadii,
                    topSurfaceColor = frameSurfaceColors.topSurfaceColor,
                    frameContainerColor = frameSurfaceColors.frameContainerColor,
                    frameSurfaceBackground = tokens.opaqueSurfaceRef,
                    showChevronNotches = frameSurfaceColors.showChevronNotches,
                    allowFrostedBackdropInHost = true,
                )
                .then(
                    when {
                        insetsModifier != null -> insetsModifier.then(
                            if (applyImePadding) Modifier.imePadding() else Modifier,
                        )

                        applyNavigationBarsPadding && applyImePadding -> Modifier.safeBottomBarOrImePadding()

                        applyNavigationBarsPadding -> Modifier.safeBottomBarPadding()

                        applyImePadding -> Modifier.imePadding()

                        else -> Modifier
                    },
                )
                .then(contentModifier),
        ) {
            if (dragHandle != null) {
                dragHandle(dragHandleStyle, tokens.dragHandleColor)
            } else if (showDragHandle) {
                ThemedSheetDragHandle(
                    style = dragHandleStyle,
                    color = tokens.dragHandleColor,
                    secondaryColor = cs.secondary,
                    surfaceBackground = tokens.opaqueSurfaceRef,
                    modifier = Modifier.padding(
                        top = (pack.spacingUnit * 0.25f).coerceIn(0.dp, LocalLinkpointDensity.current.microSpacing),
                    ),
                )
            }
            val sheetTonalTier = resolveTonalSurfaceTier(
                containerColor = tokens.opaqueSurfaceRef,
                colorScheme = cs,
                fallback = LocalTonalContainerTier.current,
            )
            CompositionLocalProvider(
                LocalTonalContainerTier provides sheetTonalTier,
                LocalAeroGlossHost provides isAeroGlossHost,
            ) {
                FrostedBackdropScope(
                    active = isFrostedHost,
                    containerTint = cs.surfaceContainerHigh,
                    rawContentColor = resolvedLook.liquidGlassForeground,
                    glassAlpha = 0.88f,
                    refractionStrength = 0.95f,
                ) {
                    GlossedBackdropScope(
                        active = isAeroGlossHost,
                        containerColor = cs.surfaceContainerHigh,
                        rawContentColor = tokens.contentColor,
                        containerAlpha = cs.surfaceContainerHigh.alpha,
                    ) {
                        content()
                    }
                }
            }
        }
    }
}

/**
 * Shared layout-pack-native modal bottom sheet with [ThemedToolPanel] chrome replacing raw
 * Material 3 `ModalBottomSheet` across Linkpoint.
 *
 * Wraps [ModalBottomSheet] with a transparent outer container (`containerColor = Color.Transparent`,
 * `dragHandle = null`), renders a pack-matched top shape, contrast-verified border, pack-native
 * [ThemedSheetDragHandle], and [ThemedToolPanel] chrome while preserving `safeBottomBarPadding()`,
 * `imePadding()`, and non-blank TalkBack `paneTitle` semantics.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ThemedBottomSheet(
    onDismissRequest: () -> Unit,
    title: String,
    modifier: Modifier = Modifier,
    sheetState: SheetState? = null,
    subtitle: String? = null,
    subtitleTestTag: String? = null,
    accentColor: Color = MaterialTheme.colorScheme.primary,
    onClose: (() -> Unit)? = onDismissRequest,
    closeTestTag: String? = null,
    closeContentDescription: String? = null,
    leadingHeaderContent: (@Composable () -> Unit)? = null,
    headerActions: (@Composable () -> Unit)? = null,
    enableReaderTypographyToggle: Boolean = false,
    scrollableBody: Boolean = true,
    compactHeightScrollAdaptive: Boolean = true,
    compactMinBodyHeight: Dp = COMPACT_CHROME_MIN_BODY_HEIGHT_DP,
    compactBodyHeaderReserve: Dp = 0.dp,
    showDragHandle: Boolean = true,
    paneTitleText: String = title,
    playTransitionSound: Boolean = true,
    playHeaderCloseSound: Boolean = !playTransitionSound,
    canDismiss: Boolean = true,
    onDismissBlocked: (() -> Unit)? = null,
    headerFocusRequester: FocusRequester = remember { FocusRequester() },
    restoreFocusRequester: FocusRequester? = null,
    focusKey: Any? = Unit,
    archetype: AdaptiveSheetArchetype = AdaptiveSheetArchetype.DEFAULT,
    scrimTestTag: String? = null,
    footer: (@Composable ColumnScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    ThemedBottomSheetImpl(
        onDismissRequest = onDismissRequest,
        modifier = modifier,
        sheetState = sheetState,
        title = title,
        subtitle = subtitle,
        subtitleTestTag = subtitleTestTag,
        accentColor = accentColor,
        onClose = onClose,
        closeTestTag = closeTestTag,
        closeContentDescription = closeContentDescription,
        leadingHeaderContent = leadingHeaderContent,
        headerActions = headerActions,
        enableReaderTypographyToggle = enableReaderTypographyToggle,
        scrollableBody = scrollableBody,
        compactHeightScrollAdaptive = compactHeightScrollAdaptive,
        compactMinBodyHeight = compactMinBodyHeight,
        compactBodyHeaderReserve = compactBodyHeaderReserve,
        showDragHandle = showDragHandle,
        paneTitleText = paneTitleText,
        playTransitionSound = playTransitionSound,
        playHeaderCloseSound = playHeaderCloseSound,
        canDismiss = canDismiss,
        onDismissBlocked = onDismissBlocked,
        delegateHeaderFocus = true,
        headerFocusRequester = headerFocusRequester,
        restoreFocusRequester = restoreFocusRequester,
        focusKey = focusKey,
        archetype = archetype,
        scrimTestTag = scrimTestTag,
        footer = footer,
        content = content,
    )
}

/**
 * Shared layout-pack-native modal bottom sheet for custom or inner-[ThemedToolPanel] layouts.
 *
 * Requires a non-null [paneTitleText] so TalkBack always announces the modal sheet pane on open.
 * Set [delegateHeaderFocus] to `true` when the sheet body binds [LocalPanelHeaderFocusRequester]
 * (for example via an inner [ThemedToolPanel] or [linkpointFocusableHeader]) so initial focus lands
 * directly on the visible heading instead of the unlabeled outer wrapper `Column`.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ThemedBottomSheet(
    onDismissRequest: () -> Unit,
    paneTitleText: String,
    modifier: Modifier = Modifier,
    sheetState: SheetState? = null,
    accentColor: Color = MaterialTheme.colorScheme.primary,
    scrollableBody: Boolean = false,
    compactHeightScrollAdaptive: Boolean = true,
    compactMinBodyHeight: Dp = COMPACT_CHROME_MIN_BODY_HEIGHT_DP,
    compactBodyHeaderReserve: Dp = COMPACT_TITLELESS_SHEET_DEFAULT_HEADER_RESERVE_DP,
    showDragHandle: Boolean = true,
    playTransitionSound: Boolean = true,
    canDismiss: Boolean = true,
    onDismissBlocked: (() -> Unit)? = null,
    delegateHeaderFocus: Boolean = false,
    headerFocusRequester: FocusRequester = remember { FocusRequester() },
    restoreFocusRequester: FocusRequester? = null,
    focusKey: Any? = Unit,
    archetype: AdaptiveSheetArchetype = AdaptiveSheetArchetype.DEFAULT,
    scrimTestTag: String? = null,
    footer: (@Composable ColumnScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    ThemedBottomSheetImpl(
        onDismissRequest = onDismissRequest,
        modifier = modifier,
        sheetState = sheetState,
        title = null,
        subtitle = null,
        subtitleTestTag = null,
        accentColor = accentColor,
        onClose = null,
        closeTestTag = null,
        closeContentDescription = null,
        leadingHeaderContent = null,
        headerActions = null,
        enableReaderTypographyToggle = false,
        scrollableBody = scrollableBody,
        compactHeightScrollAdaptive = compactHeightScrollAdaptive,
        compactMinBodyHeight = compactMinBodyHeight,
        compactBodyHeaderReserve = compactBodyHeaderReserve,
        showDragHandle = showDragHandle,
        paneTitleText = paneTitleText,
        playTransitionSound = playTransitionSound,
        playHeaderCloseSound = !playTransitionSound,
        canDismiss = canDismiss,
        onDismissBlocked = onDismissBlocked,
        delegateHeaderFocus = delegateHeaderFocus,
        headerFocusRequester = headerFocusRequester,
        restoreFocusRequester = restoreFocusRequester,
        focusKey = focusKey,
        archetype = archetype,
        scrimTestTag = scrimTestTag,
        footer = footer,
        content = content,
    )
}

// Both platform windows can coexist for a composition while movable content changes owner.
// A delayed platform callback must not dismiss the now-active sheet from the inactive host.
fun sheetHostDismissAction(
    modalHost: Boolean,
    ownsModalSlot: () -> Boolean,
    action: () -> Unit,
): () -> Unit = {
    if (modalHost == ownsModalSlot()) action()
}

/**
 * Remembers a Material 3 [SheetState] whose [confirmValueChange] vetoes swipe-down transitions to
 * [SheetValue.Hidden] whenever [canDismiss] is `false`, invoking [onDismissBlocked] at most once
 * per blocked gesture before any extra [confirmValueChange] predicate runs.
 *
 * Prefer omitting `sheetState` on [ThemedBottomSheet] when programmatic control is unnecessary;
 * when an explicit `sheetState` is required alongside `canDismiss`, use this helper so swipe-down
 * gestures cannot bypass the shell's dismissal guard.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun rememberGuardedThemedBottomSheetState(
    canDismiss: Boolean = true,
    onDismissBlocked: (() -> Unit)? = null,
    skipPartiallyExpanded: Boolean = true,
    confirmValueChange: (SheetValue) -> Boolean = { true },
): SheetState {
    val currentCanDismiss by rememberUpdatedState(canDismiss)
    val currentOnDismissBlocked by rememberUpdatedState(onDismissBlocked)
    val currentConfirmValueChange by rememberUpdatedState(confirmValueChange)
    val coroutineScope = rememberCoroutineScope()
    val blockedByConfirmGuard = remember { booleanArrayOf(false) }
    return rememberModalBottomSheetState(
        skipPartiallyExpanded = skipPartiallyExpanded,
        confirmValueChange = { targetValue ->
            if (targetValue == SheetValue.Hidden && !currentCanDismiss) {
                if (!blockedByConfirmGuard[0]) {
                    blockedByConfirmGuard[0] = true
                    currentOnDismissBlocked?.invoke()
                    val _ = coroutineScope.launch {
                        delay(300L)
                        blockedByConfirmGuard[0] = false
                    }
                }
                false
            } else {
                currentConfirmValueChange(targetValue)
            }
        },
    )
}

private data class SheetSurfaceSlotParams(
    val surfaceModifier: Modifier,
    val displayDragHandle: Boolean,
    val surfaceInsetsModifier: Modifier?,
    val applySurfaceImePadding: Boolean,
    val applyPaneTitle: Boolean,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ThemedBottomSheetImpl(
    onDismissRequest: () -> Unit,
    modifier: Modifier,
    sheetState: SheetState?,
    title: String?,
    subtitle: String?,
    subtitleTestTag: String?,
    accentColor: Color,
    onClose: (() -> Unit)?,
    closeTestTag: String?,
    closeContentDescription: String?,
    leadingHeaderContent: (@Composable () -> Unit)?,
    headerActions: (@Composable () -> Unit)?,
    enableReaderTypographyToggle: Boolean,
    scrollableBody: Boolean,
    compactHeightScrollAdaptive: Boolean,
    compactMinBodyHeight: Dp,
    compactBodyHeaderReserve: Dp,
    showDragHandle: Boolean,
    paneTitleText: String,
    playTransitionSound: Boolean,
    playHeaderCloseSound: Boolean,
    canDismiss: Boolean,
    onDismissBlocked: (() -> Unit)?,
    delegateHeaderFocus: Boolean,
    headerFocusRequester: FocusRequester,
    restoreFocusRequester: FocusRequester?,
    focusKey: Any?,
    archetype: AdaptiveSheetArchetype,
    scrimTestTag: String?,
    footer: (@Composable ColumnScope.() -> Unit)?,
    content: @Composable ColumnScope.() -> Unit,
) {
    val pack = LocalLinkpointLayout.current
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val resolvedLook = LocalLinkpointLook.current
    val currentOnDismiss by rememberUpdatedState(onDismissRequest)
    val currentCanDismiss by rememberUpdatedState(canDismiss)
    val currentOnDismissBlocked by rememberUpdatedState(onDismissBlocked)
    val transitionAudio = rememberModalTransitionAudioController(
        playTransitionSound = playTransitionSound,
        canDismiss = canDismiss,
    )
    val handleDismissRequest: () -> Unit = {
        if (currentCanDismiss) {
            transitionAudio.emitCloseOnce()
            currentOnDismiss()
        } else {
            currentOnDismissBlocked?.invoke()
        }
    }
    val handleClose: (() -> Unit)? = onClose?.let { closeAction ->
        {
            if (currentCanDismiss) {
                transitionAudio.emitCloseOnce()
                closeAction()
            } else {
                currentOnDismissBlocked?.invoke()
            }
        }
    }
    val glassEnabled = LocalGlassEffectsEnabled.current
    val tokens = modalChromeTokens(
        pack = pack,
        accentColor = accentColor,
        colorScheme = cs,
        typography = MaterialTheme.typography,
        extra = lp,
        resolvedLook = resolvedLook,
        glassEnabled = glassEnabled,
    )
    val density = LocalDensity.current
    val containerSize = LocalWindowInfo.current.containerSize
    val windowWidthDp = with(density) { containerSize.width.toDp() }
    val windowHeightDp = with(density) { containerSize.height.toDp() }
    val safePane = rememberHingeSafeModalPaneMetrics()
    val adaptiveSpec = resolveAdaptiveSheetSpec(
        windowWidthDp = windowWidthDp,
        archetype = archetype,
        windowHeightDp = windowHeightDp,
        safePaneWidthDp = if (safePane.isConstrained) safePane.paneWidthDp else Dp.Unspecified,
        safePaneHeightDp = if (safePane.isConstrained) safePane.paneHeightDp else Dp.Unspecified,
        lookMeasure = resolvedLook.measure,
    )
    val adaptiveSheetShape = adaptiveSheetShapeFor(
        pack = pack,
        presentation = adaptiveSpec.presentation,
        dialogShape = tokens.dialogShape,
    )

    val softKeyRegistry = app.linkpoint.viewer.ui.LocalSoftKeyRegistry.current
    val sheetCloseSoftKeyLabel = viewerStringResource("shell_soft_key_close", "Close")

    val currentHandleDismissRequest by rememberUpdatedState(handleDismissRequest)
    val currentHandleClose by rememberUpdatedState(handleClose)
    val currentTitle by rememberUpdatedState(title)
    val currentSubtitle by rememberUpdatedState(subtitle)
    val currentSubtitleTestTag by rememberUpdatedState(subtitleTestTag)
    val currentAccentColor by rememberUpdatedState(accentColor)
    val currentCloseTestTag by rememberUpdatedState(closeTestTag)
    val currentCloseContentDescription by rememberUpdatedState(closeContentDescription)
    val currentLeadingHeaderContent by rememberUpdatedState(leadingHeaderContent)
    val currentHeaderActions by rememberUpdatedState(headerActions)
    val currentEnableReaderTypographyToggle by rememberUpdatedState(enableReaderTypographyToggle)
    val currentScrollableBody by rememberUpdatedState(scrollableBody)
    val currentCompactHeightScrollAdaptive by rememberUpdatedState(compactHeightScrollAdaptive)
    val currentCompactMinBodyHeight by rememberUpdatedState(compactMinBodyHeight)
    val currentCompactBodyHeaderReserve by rememberUpdatedState(compactBodyHeaderReserve)
    val currentPaneTitleText by rememberUpdatedState(paneTitleText)
    val currentPlayHeaderCloseSound by rememberUpdatedState(playHeaderCloseSound)
    val currentDelegateHeaderFocus by rememberUpdatedState(delegateHeaderFocus)
    val currentHeaderFocusRequester by rememberUpdatedState(headerFocusRequester)
    val currentRestoreFocusRequester by rememberUpdatedState(restoreFocusRequester)
    val currentFocusKey by rememberUpdatedState(focusKey)
    val currentArchetype by rememberUpdatedState(archetype)
    val currentFooter by rememberUpdatedState(footer)
    val currentContent by rememberUpdatedState(content)
    val currentAdaptiveSpec by rememberUpdatedState(adaptiveSpec)
    val currentAdaptiveSheetShape by rememberUpdatedState(adaptiveSheetShape)
    val currentTransitionAudio by rememberUpdatedState(transitionAudio)
    val currentSoftKeyRegistry by rememberUpdatedState(softKeyRegistry)
    val currentSheetCloseSoftKeyLabel by rememberUpdatedState(sheetCloseSoftKeyLabel)
    val currentResolvedLook by rememberUpdatedState(resolvedLook)
    val currentTokens by rememberUpdatedState(tokens)
    val currentHostImeVisible by rememberUpdatedState(rememberEffectiveImeVisible())

    val movableSheetSurfaceContent = remember {
        movableContentOf<SheetSurfaceSlotParams> { params ->
            app.linkpoint.viewer.ui.RegisterSoftKeys(
                right = if (currentCanDismiss) {
                    app.linkpoint.viewer.ui.SoftKeyAction(
                        label = currentSheetCloseSoftKeyLabel,
                        sound = null,
                        allowDuringTextInput = true,
                        onInvoke = currentHandleDismissRequest,
                    )
                } else {
                    null
                },
                priority = app.linkpoint.viewer.ui.SoftKeyPriority.MODAL,
            )
            val modalSheetTonalTier = resolveTonalSurfaceTier(
                containerColor = tokens.opaqueSurfaceRef,
                colorScheme = cs,
                fallback = LocalTonalContainerTier.current,
            )
            CompositionLocalProvider(
                LocalAdaptiveSheetSpec provides currentAdaptiveSpec,
                app.linkpoint.viewer.ui.LocalHostImeVisible provides currentHostImeVisible,
                LocalInsideModalWindow provides true,
                LocalEmbeddedInFloater provides false,
                LocalEmbeddedInPanelSpine provides false,
                LocalPanelSpineHeaderHeightReporter provides null,
                LocalTonalContainerTier provides modalSheetTonalTier,
                LocalFrostedBackdropHost provides false,
            ) {
                var panelHasFocus by remember { mutableStateOf(false) }
                NonModalPanelFocusEffect(
                    panelFocusRequester = currentHeaderFocusRequester,
                    restoreFocusRequester = currentRestoreFocusRequester,
                    focusKey = currentFocusKey,
                    panelHasFocus = { panelHasFocus },
                )

                val dpadCaptureCoordinator = LocalDpadCaptureCoordinator.current
                val sheetView = LocalView.current
                val imeVisible = rememberEffectiveImeVisible()
                ThemedDockedSheetSurface(
                    modifier = params.surfaceModifier
                        .onFocusChanged { panelHasFocus = it.hasFocus }
                        // ui-audio-primitive: modal sheet primitive dispatches transition close audio via currentHandleDismissRequest
                        .onPreviewKeyEvent { keyEvent ->
                            if (
                                currentSoftKeyRegistry?.dispatchComposeKeyEvent(
                                    keyEvent,
                                    focusedView = sheetView,
                                    isImeVisible = imeVisible,
                                ) == true
                            ) {
                                true
                            } else if (
                                isDpadCaptureExitKey(keyEvent.key, keyEvent.type) &&
                                dpadCaptureCoordinator?.tryExitActiveCapture() == true
                            ) {
                                true
                            } else if (
                                shouldDismissOverlayOnKeyEvent(
                                    keyEvent.key,
                                    keyEvent.type,
                                    currentCanDismiss || currentOnDismissBlocked != null,
                                )
                            ) {
                                currentHandleDismissRequest()
                                true
                            } else {
                                false
                            }
                        },
                    contentModifier = if (currentTitle == null && !currentDelegateHeaderFocus) {
                        Modifier
                            .focusRequester(currentHeaderFocusRequester)
                            .linkpointFocusable()
                    } else {
                        Modifier
                    },
                    accentColor = currentAccentColor,
                    paneTitleText = if (params.applyPaneTitle) currentPaneTitleText else null,
                    showDragHandle = params.displayDragHandle,
                    applyNavigationBarsPadding = true,
                    applyImePadding = params.applySurfaceImePadding,
                    shape = currentAdaptiveSheetShape,
                    insetsModifier = params.surfaceInsetsModifier,
                ) {
                    ProvideModalTransitionAudioScope(currentTransitionAudio) {
                        val applyReadingMeasure =
                            !(currentArchetype == AdaptiveSheetArchetype.CREATIVE_STUDIO && currentAdaptiveSpec.twoColumn)
                        val activeTitle = currentTitle
                        if (activeTitle != null) {
                            ThemedToolPanel(
                                title = activeTitle,
                                subtitle = currentSubtitle,
                                subtitleTestTag = currentSubtitleTestTag,
                                accentColor = currentAccentColor,
                                onClose = currentHandleClose,
                                closeEnabled = currentCanDismiss || currentOnDismissBlocked != null,
                                playCloseSound = currentPlayHeaderCloseSound,
                                closeTestTag = currentCloseTestTag,
                                closeContentDescription = currentCloseContentDescription,
                                leadingHeaderContent = currentLeadingHeaderContent,
                                headerActions = currentHeaderActions,
                                enableReaderTypographyToggle = currentEnableReaderTypographyToggle,
                                headerFocusRequester = currentHeaderFocusRequester,
                                scrollableBody = currentScrollableBody,
                                compactHeightScrollAdaptive = currentCompactHeightScrollAdaptive,
                                compactMinBodyHeight = currentCompactMinBodyHeight,
                                compactBodyHeaderReserve = currentCompactBodyHeaderReserve,
                                embeddedInSheet = true,
                                applyReadingMeasure = applyReadingMeasure,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f, fill = false),
                                footer = currentFooter,
                                content = currentContent,
                            )
                        } else {
                            val panelStyle = panelChromeStyle(
                                pack = LocalLinkpointLayout.current,
                                accentColor = currentAccentColor,
                                colorScheme = MaterialTheme.colorScheme,
                                typography = MaterialTheme.typography,
                                extra = LocalLinkpoint.current,
                                resolvedLook = currentResolvedLook,
                                glassEnabled = LocalGlassEffectsEnabled.current,
                            )
                            PanelSpineContainer(
                                spine = panelStyle.spine,
                                accentColor = currentAccentColor,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f, fill = false),
                            ) { spineContentModifier ->
                                CompositionLocalProvider(LocalPanelHeaderFocusRequester provides currentHeaderFocusRequester) {
                                    val maxMeasure = if (applyReadingMeasure) {
                                        currentResolvedLook.measure
                                    } else {
                                        null
                                    }
                                    val bodyScrollState = rememberScrollState()
                                    val activeFooter = currentFooter
                                    var measuredFooterHeightPx by remember { mutableIntStateOf(0) }
                                    val footerChrome: (@Composable () -> Unit)? = activeFooter?.let { footerContent ->
                                        {
                                            val densityTokens = currentResolvedLook.densityTokens
                                            Column(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .onSizeChanged { measuredFooterHeightPx = it.height },
                                            ) {
                                                val sheetPack = LocalLinkpointLayout.current
                                                if (
                                                    currentResolvedLook.dialogFooterChrome.dividerKind ==
                                                    DialogFooterDividerKind.ART_DECO_RULE ||
                                                    sheetPack.navChrome == NavChrome.LEFT_RAIL
                                                ) {
                                                    ArtDecoRuleHeaderDivider(
                                                        modifier = Modifier.testTag("bottom_sheet_footer_divider"),
                                                        metallic = LocalLinkpoint.current.metallic,
                                                        fallbackAccent = currentAccentColor,
                                                        showSteppedTicks = true,
                                                        surfaceBackground = currentTokens.opaqueSurfaceRef,
                                                    )
                                                } else {
                                                    ThemedHorizontalDivider(
                                                        modifier = Modifier.testTag("bottom_sheet_footer_divider"),
                                                        style = resolveToolChromeFooterDividerStyle(sheetPack.navChrome),
                                                    )
                                                }
                                                Box(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    contentAlignment = Alignment.TopCenter,
                                                ) {
                                                    Column(
                                                        modifier = Modifier
                                                            .then(
                                                                if (maxMeasure != null) {
                                                                    Modifier.widthIn(max = maxMeasure)
                                                                } else {
                                                                    Modifier
                                                                },
                                                            )
                                                            .fillMaxWidth()
                                                            .padding(
                                                                horizontal = densityTokens.screenPadding,
                                                                vertical = densityTokens.itemSpacing,
                                                            ),
                                                        verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                                                    ) {
                                                        CompositionLocalProvider(LocalPanelHeaderFocusRequester provides null) {
                                                            footerContent()
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                    BoxWithConstraints(
                                        modifier = spineContentModifier.fillMaxWidth(),
                                        contentAlignment = Alignment.TopCenter,
                                    ) {
                                        val hasBoundedHeight = constraints.hasBoundedHeight
                                        val effectiveMinBodyHeight = resolveEffectiveCompactMinBodyHeight(
                                            compactMinBodyHeight = currentCompactMinBodyHeight,
                                            compactBodyHeaderReserve = currentCompactBodyHeaderReserve,
                                            fontScale = currentEffectiveFontScale(),
                                        )
                                        val minBodyHeightPx = with(LocalDensity.current) { effectiveMinBodyHeight.roundToPx() }
                                        val effectiveFooterHeightPx = if (footerChrome != null) measuredFooterHeightPx else 0
                                        val rawUseCompactUnifiedScroll = currentCompactHeightScrollAdaptive &&
                                            hasBoundedHeight &&
                                            (constraints.maxHeight - effectiveFooterHeightPx) < minBodyHeightPx
                                        val useCompactUnifiedScroll = rememberLatchedCompactScroll(
                                            rawEnabled = rawUseCompactUnifiedScroll,
                                            canLatch = currentCompactHeightScrollAdaptive && hasBoundedHeight,
                                        )
                                        val inheritedUnifiedScroll = LocalCompactChromeUnifiedScroll.current
                                        CompositionLocalProvider(
                                            LocalCompactChromeUnifiedScroll provides (inheritedUnifiedScroll || useCompactUnifiedScroll),
                                        ) {
                                            Column(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .then(
                                                        // verticalScroll crashes under infinite max height
                                                        // (unbounded dialog/bottom-sheet hosts in compact
                                                        // landscape, tabletop and flip configs); only
                                                        // scroll when the host bounds our height.
                                                        if (hasBoundedHeight && useCompactUnifiedScroll) {
                                                            Modifier.verticalScroll(bodyScrollState)
                                                        } else {
                                                            Modifier
                                                        },
                                                    ),
                                                horizontalAlignment = Alignment.CenterHorizontally,
                                            ) {
                                                Column(
                                                    modifier = Modifier
                                                        .then(
                                                            if (maxMeasure != null) {
                                                                Modifier.widthIn(max = maxMeasure)
                                                            } else {
                                                                Modifier
                                                            },
                                                        )
                                                        .fillMaxWidth()
                                                        .then(
                                                            if (!useCompactUnifiedScroll && footerChrome != null) {
                                                                Modifier.weight(1f, fill = false)
                                                            } else {
                                                                Modifier
                                                            },
                                                        )
                                                        .then(
                                                            if (hasBoundedHeight &&
                                                                !useCompactUnifiedScroll &&
                                                                currentScrollableBody
                                                            ) {
                                                                Modifier.verticalScroll(bodyScrollState)
                                                            } else {
                                                                Modifier
                                                            },
                                                        ),
                                                    content = currentContent,
                                                )
                                                footerChrome?.invoke()
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    ModalSoftKeyBar(applySystemBarPadding = false)
                }
            }
        }
    }

    val wantModalBottomSheet =
        adaptiveSpec.presentation == AdaptiveSheetPresentation.BOTTOM_SHEET && !safePane.isConstrained
    var slotInModalBottomSheet by remember { mutableStateOf(wantModalBottomSheet) }
    var mountModalBottomSheet by remember { mutableStateOf(wantModalBottomSheet) }
    var mountDialogHost by remember { mutableStateOf(!wantModalBottomSheet) }

    LaunchedEffect(wantModalBottomSheet, slotInModalBottomSheet) {
        if (wantModalBottomSheet) {
            if (!mountModalBottomSheet) {
                mountModalBottomSheet = true
            }
            if (slotInModalBottomSheet && mountDialogHost) {
                mountDialogHost = false
            }
        } else {
            if (!mountDialogHost) {
                mountDialogHost = true
            }
            if (!slotInModalBottomSheet && mountModalBottomSheet) {
                mountModalBottomSheet = false
            }
        }
    }

    if (mountModalBottomSheet) {
        RegisterBackdropBlurOverlay()
        val dpadCaptureCoordinator = remember { DpadCaptureCoordinator() }
        val coroutineScope = rememberCoroutineScope()
        val blockedByConfirmGuard = remember { booleanArrayOf(false) }
        val effectiveSheetState = sheetState ?: rememberModalBottomSheetState(
            skipPartiallyExpanded = true,
            confirmValueChange = { targetValue ->
                if (targetValue == SheetValue.Hidden && slotInModalBottomSheet && !currentCanDismiss) {
                    if (!blockedByConfirmGuard[0]) {
                        blockedByConfirmGuard[0] = true
                        currentOnDismissBlocked?.invoke()
                        val _ = coroutineScope.launch {
                            delay(300L)
                            blockedByConfirmGuard[0] = false
                        }
                    }
                    false
                } else {
                    true
                }
            },
        )
        var hasBeenVisible by remember(effectiveSheetState) {
            mutableStateOf(effectiveSheetState.isVisible)
        }
        LaunchedEffect(effectiveSheetState, canDismiss) {
            snapshotFlow { effectiveSheetState.currentValue to effectiveSheetState.targetValue }
                .collect { (currentValue, targetValue) ->
                    if (currentValue != SheetValue.Hidden) {
                        hasBeenVisible = true
                    } else if (slotInModalBottomSheet && hasBeenVisible && !currentCanDismiss && targetValue == SheetValue.Hidden) {
                        effectiveSheetState.show()
                    }
                }
        }
        // ui-audio-primitive: ThemedBottomSheet wraps Material3 ModalBottomSheet with sheet open/close audio
        ModalBottomSheet(
            onDismissRequest = sheetHostDismissAction(true, { slotInModalBottomSheet }) dismiss@{
                if (dpadCaptureCoordinator.tryExitActiveCapture()) {
                    val _ = coroutineScope.launch {
                        effectiveSheetState.show()
                    }
                    return@dismiss
                }
                val alreadyReportedBlocked = !currentCanDismiss && blockedByConfirmGuard[0]
                blockedByConfirmGuard[0] = false
                if (!alreadyReportedBlocked) {
                    handleDismissRequest()
                }
                if (
                    !currentCanDismiss &&
                    (
                        effectiveSheetState.currentValue == SheetValue.Hidden ||
                            effectiveSheetState.targetValue == SheetValue.Hidden
                        )
                ) {
                    val _ = coroutineScope.launch {
                        effectiveSheetState.show()
                    }
                }
            },
            sheetState = effectiveSheetState,
            sheetMaxWidth = if (adaptiveSpec.maxWidth != Dp.Unspecified) {
                adaptiveSpec.maxWidth
            } else {
                BottomSheetDefaults.SheetMaxWidth
            },
            shape = RectangleShape,
            containerColor = Color.Transparent,
            contentColor = tokens.contentColor,
            dragHandle = null,
            contentWindowInsets = { WindowInsets(0, 0, 0, 0) },
            properties = ModalBottomSheetProperties(
                shouldDismissOnBackPress = slotInModalBottomSheet && (canDismiss || onDismissBlocked != null),
            ),
            modifier = modifier,
        ) {
            SyncDialogWindowSystemBars()
            LaunchedEffect(wantModalBottomSheet) {
                if (wantModalBottomSheet && !slotInModalBottomSheet) {
                    slotInModalBottomSheet = true
                }
            }
            if (slotInModalBottomSheet) {
                val topSafeInsetDp = with(density) { safeAreaChromeInsets().getTop(density).toDp() }
                val bottomSheetHeightBound = if (windowHeightDp > 0.dp) {
                    Modifier.heightIn(max = (windowHeightDp - topSafeInsetDp).coerceAtLeast(0.dp))
                } else {
                    Modifier
                }
                CompositionLocalProvider(LocalDpadCaptureCoordinator provides dpadCaptureCoordinator) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .safeAreaChromePadding(WindowInsetsSides.Top),
                    ) {
                        movableSheetSurfaceContent(
                            SheetSurfaceSlotParams(
                                surfaceModifier = bottomSheetHeightBound.testTag("adaptive_bottom_sheet"),
                                displayDragHandle = showDragHandle,
                                surfaceInsetsModifier = null,
                                applySurfaceImePadding = true,
                                applyPaneTitle = true,
                            ),
                        )
                    }
                }
            }
        }
    }

    if (mountDialogHost) {
        val presentation = adaptiveSpec.presentation
        val splitWorldPaneBounds = LocalSplitCockpitWorldPaneBounds.current
        val splitPlacement = resolveWorldHudDrawerSplitPlacement(
            archetype = archetype,
            presentation = presentation,
            drawerMaxWidthDp = adaptiveSpec.maxWidth,
            splitWorldPaneBounds = splitWorldPaneBounds,
            density = density,
            isHingeConstrained = safePane.isConstrained,
        )
        val dialogScrimColor = when (presentation) {
            AdaptiveSheetPresentation.BOTTOM_SHEET -> cs.scrim.copy(alpha = 0.55f)

            AdaptiveSheetPresentation.TRAILING_SIDE_SHEET,
            AdaptiveSheetPresentation.CENTERED_MODAL,
            -> adaptiveSheetScrimColorFor(
                archetype = archetype,
                scrimBaseColor = cs.scrim,
                forceScrimFallback = splitPlacement.useScrimFallback,
            )
        }
        val paneContentAlignment = when (presentation) {
            AdaptiveSheetPresentation.BOTTOM_SHEET -> Alignment.BottomCenter
            AdaptiveSheetPresentation.TRAILING_SIDE_SHEET -> Alignment.CenterEnd
            AdaptiveSheetPresentation.CENTERED_MODAL -> Alignment.Center
        }
        val resolvedScrimTestTag = scrimTestTag ?: when (presentation) {
            AdaptiveSheetPresentation.BOTTOM_SHEET -> "adaptive_bottom_sheet_scrim"
            AdaptiveSheetPresentation.TRAILING_SIDE_SHEET -> "adaptive_trailing_side_sheet_scrim"
            AdaptiveSheetPresentation.CENTERED_MODAL -> "adaptive_centered_modal_scrim"
        }
        val resolvedPaneTestTag = when (presentation) {
            AdaptiveSheetPresentation.BOTTOM_SHEET -> "hinge_safe_bottom_sheet_pane"
            AdaptiveSheetPresentation.TRAILING_SIDE_SHEET -> "hinge_safe_trailing_side_sheet_pane"
            AdaptiveSheetPresentation.CENTERED_MODAL -> "hinge_safe_centered_modal_pane"
        }

        val dismissDialogHost = sheetHostDismissAction(
            modalHost = false,
            ownsModalSlot = { slotInModalBottomSheet },
            action = handleDismissRequest,
        )
        ThemedModalDialog(
            onDismissRequest = dismissDialogHost,
            paneTitle = paneTitleText.orEmpty(),
            properties = DialogProperties(
                usePlatformDefaultWidth = false,
                decorFitsSystemWindows = false,
                dismissOnBackPress = !slotInModalBottomSheet && (canDismiss || onDismissBlocked != null),
                dismissOnClickOutside = !slotInModalBottomSheet && (canDismiss || onDismissBlocked != null),
            ),
            playTransitionSound = false,
            canDismiss = canDismiss,
            onDismissBlocked = onDismissBlocked?.let { action ->
                sheetHostDismissAction(false, { slotInModalBottomSheet }, action)
            },
            hingeSafe = false,
            dimBehind = dialogScrimColor != Color.Transparent,
            registerSoftKeys = false,
            showSoftKeyBar = false,
        ) { _ ->
            LaunchedEffect(wantModalBottomSheet) {
                if (!wantModalBottomSheet && slotInModalBottomSheet) {
                    slotInModalBottomSheet = false
                }
            }
            HingeSafeModalFrame(
                paneContentAlignment = paneContentAlignment,
                fillWindowWhenUnconstrained = true,
                scrimColor = dialogScrimColor,
                scrimTestTag = resolvedScrimTestTag,
                onScrimClick = {
                    if (currentCanDismiss || currentOnDismissBlocked != null) {
                        dismissDialogHost()
                    }
                },
                paneTestTag = resolvedPaneTestTag,
            ) { activePane ->
                if (!slotInModalBottomSheet) {
                    val outerBoxModifier = if (presentation == AdaptiveSheetPresentation.CENTERED_MODAL) {
                        Modifier
                            .fillMaxSize()
                            .safeAreaChromePadding()
                            .imePadding()
                            .padding(LocalLinkpointDensity.current.controlHorizontalPadding)
                    } else {
                        Modifier
                    }
                    val innerBoxModifier = when (presentation) {
                        AdaptiveSheetPresentation.BOTTOM_SHEET -> {
                            val topSafeInsetPx = safeAreaChromeInsets().getTop(density)
                            val remainingTopClearanceDp = with(density) {
                                (topSafeInsetPx - activePane.safePanePx.topPx).coerceAtLeast(0f).toDp()
                            }
                            val foldableMaxHeightDp =
                                (activePane.paneHeightDp - remainingTopClearanceDp).coerceAtLeast(0.dp)
                            val sheetMaxWidth = if (adaptiveSpec.maxWidth != Dp.Unspecified) {
                                adaptiveSpec.maxWidth.coerceAtMost(activePane.paneWidthDp)
                            } else {
                                activePane.paneWidthDp
                            }
                            modifier
                                .widthIn(max = sheetMaxWidth)
                                .fillMaxWidth()
                                .heightIn(max = foldableMaxHeightDp)
                        }

                        AdaptiveSheetPresentation.TRAILING_SIDE_SHEET -> {
                            val sheetMaxWidth = if (activePane.isConstrained && activePane.paneWidthDp > 0.dp) {
                                adaptiveSpec.maxWidth.coerceAtMost(activePane.paneWidthDp)
                            } else {
                                adaptiveSpec.maxWidth
                            }
                            modifier
                                .widthIn(max = sheetMaxWidth)
                                .fillMaxWidth()
                                .fillMaxHeight()
                        }

                        AdaptiveSheetPresentation.CENTERED_MODAL -> {
                            val effectiveHeightDp = if (activePane.isConstrained && activePane.paneHeightDp > 0.dp) {
                                activePane.paneHeightDp
                            } else {
                                windowHeightDp
                            }
                            val centeredMaxHeight = centeredModalMaxHeightFor(effectiveHeightDp)
                            val sheetMaxWidth = if (activePane.isConstrained && activePane.paneWidthDp > 0.dp) {
                                adaptiveSpec.maxWidth.coerceAtMost(activePane.paneWidthDp)
                            } else {
                                adaptiveSpec.maxWidth
                            }
                            modifier
                                .widthIn(max = sheetMaxWidth)
                                .fillMaxWidth()
                                .heightIn(max = centeredMaxHeight)
                        }
                    }
                    val slotParams = when (presentation) {
                        AdaptiveSheetPresentation.BOTTOM_SHEET -> SheetSurfaceSlotParams(
                            surfaceModifier = Modifier
                                .fillMaxWidth()
                                .testTag("adaptive_bottom_sheet"),
                            displayDragHandle = showDragHandle,
                            surfaceInsetsModifier = null,
                            applySurfaceImePadding = true,
                            applyPaneTitle = false,
                        )

                        AdaptiveSheetPresentation.TRAILING_SIDE_SHEET -> SheetSurfaceSlotParams(
                            surfaceModifier = Modifier
                                .fillMaxSize()
                                .testTag("adaptive_trailing_side_sheet"),
                            displayDragHandle = false,
                            surfaceInsetsModifier = Modifier.safeAreaChromePadding(
                                if (
                                    splitPlacement.mode == WorldHudDrawerSplitAnchorMode.LEADING_WORLD_PANE_UNSCRIMMED &&
                                    !activePane.isConstrained
                                ) {
                                    WindowInsetsSides.Vertical
                                } else {
                                    WindowInsetsSides.End + WindowInsetsSides.Vertical
                                },
                            ),
                            applySurfaceImePadding = true,
                            applyPaneTitle = false,
                        )

                        AdaptiveSheetPresentation.CENTERED_MODAL -> SheetSurfaceSlotParams(
                            surfaceModifier = Modifier
                                .fillMaxWidth()
                                .testTag("adaptive_centered_modal"),
                            displayDragHandle = false,
                            surfaceInsetsModifier = Modifier,
                            applySurfaceImePadding = false,
                            applyPaneTitle = false,
                        )
                    }

                    val anchorToLeadingWorldPane =
                        presentation == AdaptiveSheetPresentation.TRAILING_SIDE_SHEET &&
                            splitPlacement.mode == WorldHudDrawerSplitAnchorMode.LEADING_WORLD_PANE_UNSCRIMMED &&
                            !activePane.isConstrained &&
                            splitWorldPaneBounds.hasValidBounds

                    if (anchorToLeadingWorldPane) {
                        var anchorHostOriginInWindow by remember { mutableStateOf(Offset.Zero) }
                        Layout(
                            content = {
                                Box(
                                    modifier = Modifier.fillMaxSize(),
                                    contentAlignment = Alignment.CenterEnd,
                                ) {
                                    Box(
                                        modifier = innerBoxModifier.pointerInput(Unit) {
                                            // ui-audio-quiet: consumes interior sheet taps so backdrop scrim does not dismiss
                                            detectTapGestures {}
                                        },
                                    ) {
                                        movableSheetSurfaceContent(slotParams)
                                    }
                                }
                            },
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("world_hud_drawer_split_anchor_pane")
                                .onGloballyPositioned { coords ->
                                    val origin = coords.positionInWindow()
                                    if (origin != anchorHostOriginInWindow) {
                                        anchorHostOriginInWindow = origin
                                    }
                                },
                        ) { measurables, constraints ->
                            val maxW = constraints.maxWidth
                            val maxH = constraints.maxHeight
                            val paneLeft = (splitWorldPaneBounds.leftPx - anchorHostOriginInWindow.x)
                                .roundToInt()
                                .coerceIn(0, maxW)
                            val paneTop = (splitWorldPaneBounds.topPx - anchorHostOriginInWindow.y)
                                .roundToInt()
                                .coerceIn(0, maxH)
                            val paneWidth = splitWorldPaneBounds.widthPx
                                .roundToInt()
                                .coerceIn(0, (maxW - paneLeft).coerceAtLeast(0))
                            val paneHeight = splitWorldPaneBounds.heightPx
                                .roundToInt()
                                .coerceIn(0, (maxH - paneTop).coerceAtLeast(0))
                            val placeable = measurables.first().measure(
                                Constraints.fixed(width = paneWidth, height = paneHeight),
                            )
                            layout(maxW, maxH) {
                                placeable.place(x = paneLeft, y = paneTop)
                            }
                        }
                    } else {
                        Box(
                            modifier = outerBoxModifier,
                            contentAlignment = paneContentAlignment,
                        ) {
                            Box(
                                modifier = innerBoxModifier.pointerInput(Unit) {
                                    // ui-audio-quiet: consumes interior sheet taps so backdrop scrim does not dismiss
                                    detectTapGestures {}
                                },
                            ) {
                                movableSheetSurfaceContent(slotParams)
                            }
                        }
                    }
                }
            }
        }
    }
}
