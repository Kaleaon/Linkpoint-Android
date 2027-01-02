package app.linkpoint.viewer.ui.components

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.ui.COMPACT_HEIGHT_MIN_DP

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
    val applyReadingMeasure: Boolean = true,
)

val ADAPTIVE_SHEET_TABLET_MIN_WIDTH_DP: Dp = 600.dp
val ADAPTIVE_SHEET_STUDIO_TWO_COLUMN_MIN_WIDTH_DP: Dp = 840.dp
val ADAPTIVE_SHEET_DESKTOP_MIN_WIDTH_DP: Dp = 1024.dp
val CENTERED_MODAL_FALLBACK_MAX_HEIGHT_DP: Dp = 680.dp

/** Current [AdaptiveSheetSpec] exposed to [ThemedBottomSheet] content. */
val LocalAdaptiveSheetSpec = compositionLocalOf {
    AdaptiveSheetSpec(
        presentation = AdaptiveSheetPresentation.BOTTOM_SHEET,
        maxWidth = Dp.Unspecified,
        twoColumn = false,
        applyReadingMeasure = true,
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
    leadingPaneWidthPx: Float? = null,
): SplitCockpitWorldPaneBounds {
    if (!isHorizontalSplitActive || containerWidthPx <= 0f || containerHeightPx <= 0f) {
        return SplitCockpitWorldPaneBounds(isHorizontalSplitActive = isHorizontalSplitActive)
    }
    val paneWidthPx = if (leadingPaneWidthPx != null && leadingPaneWidthPx.isFinite()) {
        leadingPaneWidthPx.coerceIn(0f, containerWidthPx)
    } else {
        val clampedWeight = if (worldWeight.isFinite()) worldWeight.coerceIn(0f, 1f) else 0f
        containerWidthPx * clampedWeight
    }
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
    val applyReadingMeasure = archetype != AdaptiveSheetArchetype.CREATIVE_STUDIO
    val baseSpec = if (effectiveHeightDp < COMPACT_HEIGHT_MIN_DP.dp) {
        AdaptiveSheetSpec(
            presentation = AdaptiveSheetPresentation.BOTTOM_SHEET,
            maxWidth = bottomSheetMaxWidth,
            twoColumn = false,
            applyReadingMeasure = applyReadingMeasure,
        )
    } else {
        when (archetype) {
            AdaptiveSheetArchetype.DEFAULT -> AdaptiveSheetSpec(
                presentation = AdaptiveSheetPresentation.BOTTOM_SHEET,
                maxWidth = bottomSheetMaxWidth,
                twoColumn = false,
                applyReadingMeasure = true,
            )

            AdaptiveSheetArchetype.WORLD_HUD_DRAWER -> when {
                windowWidthDp < ADAPTIVE_SHEET_TABLET_MIN_WIDTH_DP -> AdaptiveSheetSpec(
                    presentation = AdaptiveSheetPresentation.BOTTOM_SHEET,
                    maxWidth = bottomSheetMaxWidth,
                    twoColumn = false,
                    applyReadingMeasure = true,
                )

                windowWidthDp < ADAPTIVE_SHEET_DESKTOP_MIN_WIDTH_DP -> AdaptiveSheetSpec(
                    presentation = AdaptiveSheetPresentation.TRAILING_SIDE_SHEET,
                    maxWidth = 340.dp,
                    twoColumn = false,
                    applyReadingMeasure = true,
                )

                else -> AdaptiveSheetSpec(
                    presentation = AdaptiveSheetPresentation.TRAILING_SIDE_SHEET,
                    maxWidth = 360.dp,
                    twoColumn = false,
                    applyReadingMeasure = true,
                )
            }

            AdaptiveSheetArchetype.CONTENT_READER -> when {
                windowWidthDp < ADAPTIVE_SHEET_TABLET_MIN_WIDTH_DP -> AdaptiveSheetSpec(
                    presentation = AdaptiveSheetPresentation.BOTTOM_SHEET,
                    maxWidth = bottomSheetMaxWidth,
                    twoColumn = false,
                    applyReadingMeasure = true,
                )

                windowWidthDp < ADAPTIVE_SHEET_DESKTOP_MIN_WIDTH_DP -> AdaptiveSheetSpec(
                    presentation = AdaptiveSheetPresentation.TRAILING_SIDE_SHEET,
                    maxWidth = effectiveResponsiveMaxWidth(maxWidth = 480.dp, lookMeasure = lookMeasure),
                    twoColumn = false,
                    applyReadingMeasure = true,
                )

                else -> AdaptiveSheetSpec(
                    presentation = AdaptiveSheetPresentation.CENTERED_MODAL,
                    maxWidth = effectiveResponsiveMaxWidth(maxWidth = 560.dp, lookMeasure = lookMeasure),
                    twoColumn = false,
                    applyReadingMeasure = true,
                )
            }

            AdaptiveSheetArchetype.CREATIVE_STUDIO -> when {
                windowWidthDp < ADAPTIVE_SHEET_TABLET_MIN_WIDTH_DP -> AdaptiveSheetSpec(
                    presentation = AdaptiveSheetPresentation.BOTTOM_SHEET,
                    maxWidth = bottomSheetMaxWidth,
                    twoColumn = false,
                    applyReadingMeasure = false,
                )

                windowWidthDp < ADAPTIVE_SHEET_STUDIO_TWO_COLUMN_MIN_WIDTH_DP -> AdaptiveSheetSpec(
                    presentation = AdaptiveSheetPresentation.CENTERED_MODAL,
                    maxWidth = (windowWidthDp * 0.85f).coerceAtMost(640.dp),
                    twoColumn = false,
                    applyReadingMeasure = false,
                )

                windowWidthDp < ADAPTIVE_SHEET_DESKTOP_MIN_WIDTH_DP -> AdaptiveSheetSpec(
                    presentation = AdaptiveSheetPresentation.TRAILING_SIDE_SHEET,
                    maxWidth = (windowWidthDp - 32.dp).coerceAtMost(840.dp),
                    twoColumn = true,
                    applyReadingMeasure = false,
                )

                else -> AdaptiveSheetSpec(
                    presentation = AdaptiveSheetPresentation.CENTERED_MODAL,
                    maxWidth = 1040.dp,
                    twoColumn = true,
                    applyReadingMeasure = false,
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
 * Pure, JVM-testable viewport height fraction for [AdaptiveSheetPresentation.CENTERED_MODAL],
 * matching the `linkpoint-design` contract:
 * - [AdaptiveSheetArchetype.CREATIVE_STUDIO]: `0.88f` on tablets, `0.84f` on desktop (`>= 1024.dp`).
 * - [AdaptiveSheetArchetype.CONTENT_READER]: `0.90f` on tablets, `0.82f` on desktop (`>= 1024.dp`).
 * - Other centered modals: `0.85f`.
 */
fun centeredModalHeightFractionFor(
    archetype: AdaptiveSheetArchetype = AdaptiveSheetArchetype.DEFAULT,
    windowWidthDp: Dp = Dp.Unspecified,
): Float {
    val isDesktop = windowWidthDp != Dp.Unspecified && windowWidthDp >= ADAPTIVE_SHEET_DESKTOP_MIN_WIDTH_DP
    return when (archetype) {
        AdaptiveSheetArchetype.CREATIVE_STUDIO -> if (isDesktop) 0.84f else 0.88f

        AdaptiveSheetArchetype.CONTENT_READER -> if (isDesktop) 0.82f else 0.90f

        AdaptiveSheetArchetype.DEFAULT,
        AdaptiveSheetArchetype.WORLD_HUD_DRAWER,
        -> 0.85f
    }
}

/**
 * Pure, JVM-testable responsive proportional height cap for
 * [AdaptiveSheetPresentation.CENTERED_MODAL], scaling with [windowHeightDp] using
 * [centeredModalHeightFractionFor] and falling back to [CENTERED_MODAL_FALLBACK_MAX_HEIGHT_DP]
 * (`680.dp`) when [windowHeightDp] is non-positive or unspecified.
 */
fun centeredModalMaxHeightFor(
    windowHeightDp: Dp,
    archetype: AdaptiveSheetArchetype = AdaptiveSheetArchetype.DEFAULT,
    windowWidthDp: Dp = Dp.Unspecified,
): Dp = if (windowHeightDp != Dp.Unspecified && windowHeightDp > 0.dp) {
    windowHeightDp * centeredModalHeightFractionFor(
        archetype = archetype,
        windowWidthDp = windowWidthDp,
    )
} else {
    CENTERED_MODAL_FALLBACK_MAX_HEIGHT_DP
}
