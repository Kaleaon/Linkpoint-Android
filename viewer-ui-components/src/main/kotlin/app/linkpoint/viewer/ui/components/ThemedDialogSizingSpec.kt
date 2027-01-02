package app.linkpoint.viewer.ui.components

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.ui.COMPACT_HEIGHT_MIN_DP

/**
 * Semantic modal dialog archetype controlling responsive width breakpoints and reading-measure
 * opt-out for [ThemedDialog].
 */
enum class AdaptiveDialogArchetype {
    /** Standard confirmation, form, or short-content modal (`460.dp`, honors reading measure). */
    STANDARD,

    /**
     * Wide creative studio or multi-step wizard modal (`460.dp` on phones `< 600.dp` or compact
     * height `< 480.dp`, `720.dp` on `600..1023.dp`, `860.dp` on `>= 1024.dp`, opting out of
     * editorial reading measure).
     */
    CREATIVE_STUDIO,
}

/** Resolved sizing specification for [ThemedDialog]. */
@Immutable
data class AdaptiveDialogSpec(
    val maxWidth: Dp,
    val maxHeight: Dp,
    val applyReadingMeasure: Boolean,
    val twoColumn: Boolean = false,
    val heightFraction: Float = ADAPTIVE_DIALOG_STANDARD_HEIGHT_FRACTION,
)

val ADAPTIVE_DIALOG_STANDARD_MAX_WIDTH_DP: Dp = DEFAULT_DIALOG_MAX_WIDTH
val ADAPTIVE_DIALOG_STANDARD_MAX_HEIGHT_DP: Dp = 680.dp
val ADAPTIVE_DIALOG_STUDIO_TABLET_MAX_WIDTH_DP: Dp = 720.dp
val ADAPTIVE_DIALOG_STUDIO_DESKTOP_MAX_WIDTH_DP: Dp = 860.dp
const val ADAPTIVE_DIALOG_STANDARD_HEIGHT_FRACTION: Float = 0.85f
const val ADAPTIVE_DIALOG_STUDIO_TABLET_HEIGHT_FRACTION: Float = 0.88f
const val ADAPTIVE_DIALOG_STUDIO_DESKTOP_HEIGHT_FRACTION: Float = 0.84f

/** Current [AdaptiveDialogSpec] exposed to [ThemedDialog] content. */
val LocalAdaptiveDialogSpec = compositionLocalOf {
    AdaptiveDialogSpec(
        maxWidth = ADAPTIVE_DIALOG_STANDARD_MAX_WIDTH_DP,
        maxHeight = ADAPTIVE_DIALOG_STANDARD_MAX_HEIGHT_DP,
        applyReadingMeasure = true,
        twoColumn = false,
        heightFraction = ADAPTIVE_DIALOG_STANDARD_HEIGHT_FRACTION,
    )
}

/**
 * Pure, JVM-testable breakpoint resolver mapping [windowWidthDp], [archetype], [windowHeightDp],
 * optional foldable [safePaneWidthDp], and optional foldable [safePaneHeightDp] to an
 * [AdaptiveDialogSpec].
 *
 * Compact-height viewports (`< 480.dp`, including tabletop foldable panes where
 * [safePaneHeightDp] is positive and below `480.dp`) and phone widths (`< 600.dp`) keep the narrow
 * `460.dp` width ceiling and `twoColumn = false`. When [safePaneWidthDp] is specified (separating
 * foldable posture), [maxWidth] is clamped to [safePaneWidthDp] and [twoColumn] is clamped to
 * `false` when `safePaneWidthDp < ADAPTIVE_SHEET_TABLET_MIN_WIDTH_DP`.
 */
fun resolveAdaptiveDialogSpec(
    windowWidthDp: Dp,
    archetype: AdaptiveDialogArchetype,
    windowHeightDp: Dp = COMPACT_HEIGHT_MIN_DP.dp,
    safePaneWidthDp: Dp = Dp.Unspecified,
    safePaneHeightDp: Dp = Dp.Unspecified,
): AdaptiveDialogSpec {
    val effectiveHeightDp = if (safePaneHeightDp != Dp.Unspecified && safePaneHeightDp > 0.dp) {
        safePaneHeightDp
    } else {
        windowHeightDp
    }
    val baseSpec = when (archetype) {
        AdaptiveDialogArchetype.STANDARD -> AdaptiveDialogSpec(
            maxWidth = ADAPTIVE_DIALOG_STANDARD_MAX_WIDTH_DP,
            maxHeight = ADAPTIVE_DIALOG_STANDARD_MAX_HEIGHT_DP,
            applyReadingMeasure = true,
            twoColumn = false,
            heightFraction = ADAPTIVE_DIALOG_STANDARD_HEIGHT_FRACTION,
        )

        AdaptiveDialogArchetype.CREATIVE_STUDIO -> {
            val isCompactHeight = effectiveHeightDp < COMPACT_HEIGHT_MIN_DP.dp
            val isTabletOrWider = windowWidthDp >= ADAPTIVE_SHEET_TABLET_MIN_WIDTH_DP
            val isDesktop = windowWidthDp >= ADAPTIVE_SHEET_DESKTOP_MIN_WIDTH_DP
            val width = when {
                isCompactHeight -> ADAPTIVE_DIALOG_STANDARD_MAX_WIDTH_DP
                !isTabletOrWider -> ADAPTIVE_DIALOG_STANDARD_MAX_WIDTH_DP
                !isDesktop -> ADAPTIVE_DIALOG_STUDIO_TABLET_MAX_WIDTH_DP
                else -> ADAPTIVE_DIALOG_STUDIO_DESKTOP_MAX_WIDTH_DP
            }
            val studioHeightFraction = if (isDesktop) {
                ADAPTIVE_DIALOG_STUDIO_DESKTOP_HEIGHT_FRACTION
            } else {
                ADAPTIVE_DIALOG_STUDIO_TABLET_HEIGHT_FRACTION
            }
            val studioMaxHeight = if (effectiveHeightDp != Dp.Unspecified && effectiveHeightDp > 0.dp) {
                effectiveHeightDp * studioHeightFraction
            } else {
                ADAPTIVE_DIALOG_STANDARD_MAX_HEIGHT_DP
            }
            AdaptiveDialogSpec(
                maxWidth = width,
                maxHeight = studioMaxHeight,
                applyReadingMeasure = false,
                twoColumn = !isCompactHeight && isTabletOrWider,
                heightFraction = studioHeightFraction,
            )
        }
    }
    if (safePaneWidthDp == Dp.Unspecified || safePaneWidthDp <= 0.dp) {
        return baseSpec
    }
    val clampedTwoColumn = baseSpec.twoColumn && safePaneWidthDp >= ADAPTIVE_SHEET_TABLET_MIN_WIDTH_DP
    return baseSpec.copy(
        maxWidth = baseSpec.maxWidth.coerceAtMost(safePaneWidthDp),
        twoColumn = clampedTwoColumn,
    )
}

/**
 * Pure, JVM-testable resolver computing the base maximum width for [ThemedDialog] after applying
 * the archetype default or explicit [applyReadingMeasure] override against [lookMeasure].
 *
 * When [applyReadingMeasure] is `null`, falls back to [AdaptiveDialogSpec.applyReadingMeasure]
 * (`true` for [AdaptiveDialogArchetype.STANDARD], `false` for
 * [AdaptiveDialogArchetype.CREATIVE_STUDIO]) regardless of whether an explicit [maxWidth] exceeds
 * [DEFAULT_DIALOG_MAX_WIDTH]. Callers requiring wider non-reading layouts under editorial layout
 * packs (such as Press `520.dp`) opt out explicitly via `applyReadingMeasure = false` or
 * [AdaptiveDialogArchetype.CREATIVE_STUDIO].
 */
fun resolveThemedDialogBaseMaxWidth(
    adaptiveDialogSpec: AdaptiveDialogSpec,
    maxWidth: Dp? = null,
    applyReadingMeasure: Boolean? = null,
    lookMeasure: Dp? = null,
): Dp {
    val effectiveMaxWidth = maxWidth ?: adaptiveDialogSpec.maxWidth
    val effectiveApplyReadingMeasure = applyReadingMeasure ?: adaptiveDialogSpec.applyReadingMeasure
    return if (effectiveMaxWidth != Dp.Unspecified) {
        if (effectiveApplyReadingMeasure && lookMeasure != null && lookMeasure != Dp.Unspecified && lookMeasure > 0.dp) {
            lookMeasure.coerceAtMost(effectiveMaxWidth)
        } else {
            effectiveMaxWidth
        }
    } else {
        Dp.Unspecified
    }
}

/**
 * Pure, JVM-testable resolver computing the effective maximum width for [ThemedDialog].
 *
 * Computes `availableWidthDp * widthFraction` (using [safePaneWidthDp] when constrained on a
 * separating foldable or [windowWidthDp] otherwise) and caps it at [dialogMaxWidth] when
 * specified. Applying `Modifier.widthIn(max = resolvedMaxWidth).fillMaxWidth()` preserves the
 * `widthFraction` margin on phones and narrow panes while letting tablets use the full
 * [dialogMaxWidth] budget without an extra fractional reduction.
 */
fun resolveThemedDialogMaxWidth(
    windowWidthDp: Dp,
    dialogMaxWidth: Dp,
    widthFraction: Float = 0.92f,
    safePaneWidthDp: Dp = Dp.Unspecified,
): Dp {
    val availableWidthDp = if (safePaneWidthDp != Dp.Unspecified && safePaneWidthDp > 0.dp) {
        safePaneWidthDp
    } else {
        windowWidthDp
    }
    val clampedFraction = widthFraction.coerceIn(0f, 1f)
    val fractionalWidth = if (availableWidthDp != Dp.Unspecified && availableWidthDp > 0.dp) {
        availableWidthDp * clampedFraction
    } else {
        Dp.Unspecified
    }
    return when {
        fractionalWidth == Dp.Unspecified -> dialogMaxWidth
        dialogMaxWidth == Dp.Unspecified -> fractionalWidth
        else -> fractionalWidth.coerceAtMost(dialogMaxWidth)
    }
}

/**
 * Pure, JVM-testable resolver computing the effective maximum height for [ThemedDialog].
 *
 * Computes `availableHeightDp * heightFraction` (using [safePaneHeightDp] when constrained on a
 * separating foldable or [windowHeightDp] otherwise) and caps it at [dialogMaxHeight] when
 * specified. Applying `Modifier.heightIn(max = resolvedMaxHeight)` preserves vertical scrim
 * margin on landscape tablets, split-screen windows, and foldable panes while letting tall
 * viewports use the full [dialogMaxHeight] budget.
 */
fun resolveThemedDialogMaxHeight(
    windowHeightDp: Dp,
    dialogMaxHeight: Dp,
    heightFraction: Float = 0.85f,
    safePaneHeightDp: Dp = Dp.Unspecified,
): Dp {
    val availableHeightDp = if (safePaneHeightDp != Dp.Unspecified && safePaneHeightDp > 0.dp) {
        safePaneHeightDp
    } else {
        windowHeightDp
    }
    val clampedFraction = heightFraction.coerceIn(0f, 1f)
    val fractionalHeight = if (availableHeightDp != Dp.Unspecified && availableHeightDp > 0.dp) {
        availableHeightDp * clampedFraction
    } else {
        Dp.Unspecified
    }
    return when {
        fractionalHeight == Dp.Unspecified -> dialogMaxHeight
        dialogMaxHeight == Dp.Unspecified -> fractionalHeight
        else -> fractionalHeight.coerceAtMost(dialogMaxHeight)
    }
}
