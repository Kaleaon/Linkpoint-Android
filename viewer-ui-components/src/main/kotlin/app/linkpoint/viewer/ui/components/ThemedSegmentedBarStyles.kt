package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SegStyle
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.hudOverlayBorderColor
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.theme.resolveFrostedInsetBorder
import app.linkpoint.viewer.theme.resolveFrostedInsetContainerColor
import app.linkpoint.viewer.theme.resolveSegmentedTextActiveUnderlineWidth
import app.linkpoint.viewer.theme.resolveSegmentedTextHairlineWidth
import app.linkpoint.viewer.ui.shouldScrollCompactNavBar

fun resolveSegmentedSubViewBarBorder(look: ResolvedLook): BorderStroke? = when (look.look.seg) {
    SegStyle.FILL -> if (look.usesRetroBevelChrome() || (look.look.card == CardStyle.TONAL && !look.highContrast)) {
        null
    } else {
        look.cardBorder ?: look.borderStroke(color = look.headerDividerColor)
    }

    SegStyle.PIVOT, SegStyle.TEXT -> null
}

fun resolveSegmentedSubViewBarContainerBorder(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    segStyle: SegStyle = look.look.seg,
    isPipBoy: Boolean = look.navChrome == NavChrome.PIP_BOY,
    useFrostedGlass: Boolean = false,
    nestedInFrostedHost: Boolean = false,
    useHudScrim: Boolean = false,
    isStargateCommand: Boolean = !isPipBoy && segStyle == SegStyle.FILL && look.navChrome == NavChrome.STARGATE_COMMAND,
    isCyberpunk: Boolean = !isPipBoy && segStyle == SegStyle.FILL && look.navChrome == NavChrome.CYBERPUNK,
): BorderStroke? = when {
    isPipBoy -> null

    isStargateCommand -> null

    isCyberpunk -> null

    useFrostedGlass -> null

    nestedInFrostedHost -> resolveFrostedInsetBorder(look = look, colorScheme = colorScheme)

    useHudScrim && segStyle == SegStyle.FILL -> if (
        (look.look.card == CardStyle.TONAL && !look.highContrast) ||
        look.usesRetroBevelChrome()
    ) {
        null
    } else {
        resolveSegmentedSubViewBarBorder(look) ?: look.borderStroke(colorScheme.hudOverlayBorderColor(look))
    }

    else -> resolveSegmentedSubViewBarBorder(look)
}

fun shouldApplySegmentedSubViewBarSurfaceTreatment(
    look: ResolvedLook,
    segStyle: SegStyle = look.look.seg,
    isPipBoy: Boolean = look.navChrome == NavChrome.PIP_BOY,
    nestedInFrostedHost: Boolean = false,
): Boolean {
    if (nestedInFrostedHost) return false
    if (isPipBoy || segStyle != SegStyle.FILL) return true
    val hasCustomRetroBevel = look.usesRetroBevelChrome() && look.retroControlBevel.enabled
    val hasCustomSkeuomorphBevel = look.usesSkeuomorphTactileBevel()
    return !(hasCustomRetroBevel || hasCustomSkeuomorphBevel)
}

val SEGMENTED_SUBVIEW_PANEL_SCROLL_THRESHOLD_DP: Dp = 360.dp

val SEGMENTED_OPTION_ICON_SIZE_DP: Dp = 18.dp
val SEGMENTED_OPTION_INDICATOR_SIZE_DP: Dp = 10.dp
private val SEGMENTED_OPTION_WIDTH_SAFETY_MARGIN_DP: Dp = 1.dp

data class SegmentedOptionWidthSpec(
    val textWidthDp: Dp,
    val hasIcon: Boolean = false,
    val hasLeadingIndicator: Boolean = false,
    val badgeWidthDp: Dp = 0.dp,
    val trailingLabelWidthDp: Dp = 0.dp,
    val siblingActionWidthDp: Dp = 0.dp,
)

/**
 * Computes the total horizontal width budget required for [ThemedSegmentedSelector] to render
 * every option in equal-width `Modifier.weight(1f)` slots without ellipsizing any label,
 * accounting for icons, Pip-Boy prompt prefixes, badges, item padding, outer inner padding,
 * and inter-item spacing.
 */
fun computeSegmentedSelectorWidthBudgetDp(
    optionSpecs: List<SegmentedOptionWidthSpec>,
    segStyle: SegStyle,
    isPipBoy: Boolean,
    innerPadding: Dp,
    itemSpacing: Dp,
    horizontalItemPad: Dp,
    compactSpacing: Dp,
    pipBoyPromptWidthDp: Dp = 0.dp,
): Dp {
    if (optionSpecs.isEmpty()) return 0.dp
    val maxSegmentWidth = optionSpecs.maxOf { spec ->
        val indicatorAndGap = if (spec.hasLeadingIndicator) {
            SEGMENTED_OPTION_INDICATOR_SIZE_DP + compactSpacing
        } else {
            0.dp
        }
        val iconAndGap = if (spec.hasIcon && segStyle != SegStyle.PIVOT) {
            SEGMENTED_OPTION_ICON_SIZE_DP + compactSpacing
        } else {
            0.dp
        }
        val promptWidth = if (isPipBoy) pipBoyPromptWidthDp else 0.dp
        val badgeAndGap = if (spec.badgeWidthDp > 0.dp) {
            compactSpacing + spec.badgeWidthDp
        } else {
            0.dp
        }
        val trailingLabelAndGap = if (spec.trailingLabelWidthDp > 0.dp) {
            compactSpacing + spec.trailingLabelWidthDp
        } else {
            0.dp
        }
        horizontalItemPad * 2 +
            indicatorAndGap +
            iconAndGap +
            promptWidth +
            spec.textWidthDp +
            trailingLabelAndGap +
            badgeAndGap +
            spec.siblingActionWidthDp +
            SEGMENTED_OPTION_WIDTH_SAFETY_MARGIN_DP
    }
    return innerPadding * 2 +
        itemSpacing * (optionSpecs.size - 1) +
        maxSegmentWidth * optionSpecs.size
}

/**
 * Computes target widths in pixels for segments inside a scrollable segmented bar.
 * - When all segments fit an equal share of [availableWidthPx] (minus inter-item [spacingPx]),
 *   returns equal slot widths that fill [availableWidthPx].
 * - When segments have uneven widths that still fit within [availableWidthPx] together,
 *   distributes leftover pixels across segments so every segment keeps at least its intrinsic
 *   width and the bar fills [availableWidthPx].
 * - When total intrinsic width plus spacing meets or exceeds [availableWidthPx], returns
 *   [intrinsicWidthsPx] unchanged so horizontal scrolling preserves full labels.
 */
fun computeSegmentedBarWidthsPx(
    intrinsicWidthsPx: List<Int>,
    availableWidthPx: Int,
    spacingPx: Int,
): List<Int> {
    if (intrinsicWidthsPx.isEmpty()) return emptyList()
    if (availableWidthPx <= 0) return intrinsicWidthsPx
    val count = intrinsicWidthsPx.size
    val totalSpacingPx = spacingPx.coerceAtLeast(0) * (count - 1)
    val contentAvailablePx = availableWidthPx - totalSpacingPx
    val totalIntrinsicPx = intrinsicWidthsPx.sum()
    if (contentAvailablePx <= 0 || totalIntrinsicPx >= contentAvailablePx) {
        return intrinsicWidthsPx
    }
    val baseEqual = contentAvailablePx / count
    val equalRemainder = contentAvailablePx % count
    val maxEqual = baseEqual + if (equalRemainder > 0) 1 else 0
    val requiredRemainder = intrinsicWidthsPx.count { it > baseEqual }
    if (requiredRemainder <= equalRemainder && intrinsicWidthsPx.all { it <= maxEqual }) {
        // Reserve the remainder pixels for labels that cannot fit in baseEqual first.
        // Spend any discretionary remainder on leading slots to retain stable ordering.
        var discretionaryRemainder = equalRemainder - requiredRemainder
        return intrinsicWidthsPx.map { intrinsic ->
            if (intrinsic > baseEqual) {
                baseEqual + 1
            } else if (discretionaryRemainder > 0) {
                discretionaryRemainder--
                baseEqual + 1
            } else {
                baseEqual
            }
        }
    }
    val extraPx = contentAvailablePx - totalIntrinsicPx
    val extraPerItem = extraPx / count
    val extraRemainder = extraPx % count
    return List(count) { index ->
        intrinsicWidthsPx[index] + extraPerItem + if (index < extraRemainder) 1 else 0
    }
}

/**
 * Computes the physical left x-offset in pixels for a Pip-Boy vertical inter-tab divider.
 * In LTR, dividers sit on the physical right (logical trailing) edge of each non-last segment.
 * In RTL, segments are mirrored so the logical trailing edge is at physical x = 0.
 * Narrow or zero-width segments clamp to 0f to prevent negative draw coordinates.
 */
internal fun resolvePipBoySegmentDividerLeftPx(
    segmentWidthPx: Float,
    strokeWidthPx: Float,
    layoutDirection: LayoutDirection,
): Float = when (layoutDirection) {
    LayoutDirection.Ltr -> (segmentWidthPx - strokeWidthPx).coerceAtLeast(0f)
    LayoutDirection.Rtl -> 0f
}

/**
 * Minimum touch height for a segmented tab: never below 48dp, whatever
 * explicit height a caller asks for or density token a look supplies;
 * a larger explicit height or density token still wins.
 */
fun segmentedTabMinTouchHeight(densityMinTouchTarget: Dp, explicitHeight: Dp?): Dp = densityMinTouchTarget
    .coerceAtLeast(48.dp)
    .let { floored -> explicitHeight?.let { floored.coerceAtLeast(it) } ?: floored }

fun shouldScrollSegmentedSubViewBar(
    entryCount: Int,
    explicitScrollable: Boolean,
    segStyle: SegStyle,
    windowWidthDp: Dp,
    fontScale: Float,
    largeTypeEnabled: Boolean = false,
    panelWidthDp: Dp = windowWidthDp,
    wideTrackedText: Boolean = false,
    isPipBoy: Boolean = false,
    contentWidthBudgetDp: Dp? = null,
): Boolean = explicitScrollable ||
    entryCount > 3 ||
    (!isPipBoy && segStyle == SegStyle.PIVOT) ||
    (!isPipBoy && segStyle == SegStyle.TEXT && wideTrackedText) ||
    panelWidthDp < SEGMENTED_SUBVIEW_PANEL_SCROLL_THRESHOLD_DP ||
    (contentWidthBudgetDp != null && panelWidthDp > 0.dp && contentWidthBudgetDp > panelWidthDp) ||
    shouldScrollCompactNavBar(
        windowWidthDp = windowWidthDp,
        fontScale = fontScale,
        largeTypeEnabled = largeTypeEnabled,
    )

fun segmentedSubViewLetterSpacing(
    segStyle: SegStyle,
    uppercaseLabels: Boolean,
    headerLetterSpacing: Float,
    isCompactMetroPivot: Boolean = false,
): TextUnit = if (isCompactMetroPivot) {
    0.sp
} else {
    when (segStyle) {
        SegStyle.PIVOT -> (-0.25).sp

        SegStyle.FILL -> if (uppercaseLabels) 0.8.sp else 0.sp

        SegStyle.TEXT -> if (headerLetterSpacing != 0f) {
            headerLetterSpacing.sp
        } else {
            0.sp
        }
    }
}

/**
 * Identifies the [app.linkpoint.viewer.ScreenSubViewRegistry] screen key whose sub-views are
 * currently rendered by the wide LCARS side rail (`shell_lcars_rail`), or `null` when no LCARS
 * side rail is actively hosting sub-views.
 */
val LocalLcarsRailHostedSubViewKey = compositionLocalOf<String?> { null }

/**
 * Unified segmented sub-view bar driven by [LocalLinkpointLook] and [SegStyle].
 * Renders filled pill/box segments for [SegStyle.FILL], transparent lowercase pivot headers
 * for [SegStyle.PIVOT], and transparent bottom-underlined tabs for [SegStyle.TEXT].
 *
 * Defaults to visible (`hideOnLcars = false`). When a caller opts into `hideOnLcars = true`,
 * the bar suppresses itself only while [LocalLcarsRailHostedSubViewKey] indicates that the wide
 * LCARS side rail is actively hosting sub-views.
 */
data class FrostedSegmentedBarBorders(
    val outerBorder: Color,
    val activeBorder: Color,
)

fun resolveFrostedSegmentedBarBorders(
    look: ResolvedLook,
    primary: Color,
    outlineVariant: Color,
): FrostedSegmentedBarBorders {
    val overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified
    val overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f
    val overlayBlendMode = if (look.paletteOverlayEnabled) look.paletteOverlayBlendMode else null
    val inactiveEnvelope = ColorContrast.frostedControlCompositeEnvelope(
        baseSurface = look.segInactiveContainer,
        alpha = ColorContrast.LIQUID_GLASS_SEGMENTED_INACTIVE_ALPHA,
        highlight = look.specularHighlight,
        isLight = look.isLight,
        refractionStrength = ColorContrast.LIQUID_GLASS_SEGMENTED_REFRACTION,
        overlayColor = overlayColor,
        overlayOpacity = overlayOpacity,
        overlayBlendMode = overlayBlendMode,
    )
    val activeEnvelope = ColorContrast.frostedControlCompositeEnvelope(
        baseSurface = look.segActiveContainer,
        alpha = ColorContrast.LIQUID_GLASS_SEGMENTED_ACTIVE_ALPHA,
        highlight = look.specularHighlight,
        isLight = ColorContrast.isLightSurface(look.segActiveContainer),
        refractionStrength = ColorContrast.LIQUID_GLASS_SEGMENTED_REFRACTION,
        overlayColor = overlayColor,
        overlayOpacity = overlayOpacity,
        overlayBlendMode = overlayBlendMode,
    )
    val outerBorder = ColorContrast.ensureMinContrastAgainstAll(
        fg = outlineVariant,
        backgrounds = inactiveEnvelope,
        minRatio = look.chromeFloor,
    )
    val activeBorder = ColorContrast.ensureMinContrastAgainstAll(
        fg = primary,
        backgrounds = activeEnvelope,
        minRatio = look.chromeFloor,
    )
    return FrostedSegmentedBarBorders(
        outerBorder = outerBorder,
        activeBorder = activeBorder,
    )
}

data class FrostedSegmentedPillStyle(
    val activeFill: Color,
    val activeBorder: Color,
    val activeContent: Color,
    val inactiveContent: Color,
)

fun resolveFrostedSegmentedPillStyle(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    activeContainer: Color = look.segActiveContainer,
    activeContent: Color = look.segActiveContent,
    inactiveContent: Color = look.segInactiveContent,
    inFrostedHost: Boolean = false,
): FrostedSegmentedPillStyle {
    val overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified
    val overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f
    val overlayBlendMode = if (look.paletteOverlayEnabled) look.paletteOverlayBlendMode else null
    val trackEnvelope = if (inFrostedHost) {
        val insetOverlay = resolveFrostedInsetContainerColor(
            colorScheme = colorScheme,
            isLight = look.isLight,
        )
        val hostEnvelope = ColorContrast.frostedControlCompositeEnvelope(
            baseSurface = colorScheme.surfaceContainerHigh,
            alpha = ColorContrast.LIQUID_GLASS_CARD_ALPHA,
            highlight = look.specularHighlight,
            isLight = look.isLight,
            refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
            overlayColor = overlayColor,
            overlayOpacity = overlayOpacity,
            overlayBlendMode = overlayBlendMode,
        )
        hostEnvelope + hostEnvelope.map { ColorContrast.compositeOver(insetOverlay, it) }
    } else {
        val standaloneBaseSurface = if (
            look.segInactiveContainer == Color.Transparent ||
            look.segInactiveContainer.alpha == 0f
        ) {
            colorScheme.surfaceContainerHigh
        } else {
            look.segInactiveContainer
        }
        ColorContrast.frostedControlCompositeEnvelope(
            baseSurface = standaloneBaseSurface,
            alpha = ColorContrast.LIQUID_GLASS_SEGMENTED_INACTIVE_ALPHA,
            highlight = look.specularHighlight,
            isLight = look.isLight,
            refractionStrength = ColorContrast.LIQUID_GLASS_SEGMENTED_REFRACTION,
            overlayColor = overlayColor,
            overlayOpacity = overlayOpacity,
            overlayBlendMode = overlayBlendMode,
        )
    }
    var activeFill = activeContainer.copy(alpha = ColorContrast.LIQUID_GLASS_SEGMENTED_ACTIVE_ALPHA)
    var activePillEnvelope = listOf(activeContainer.copy(alpha = 1f)) +
        trackEnvelope.map { ColorContrast.compositeOver(activeFill, it) }
    var resolvedActiveContent = ColorContrast.ensureMinContrastAgainstAll(
        fg = activeContent,
        backgrounds = activePillEnvelope,
        minRatio = look.textFloor,
    )
    var resolvedActiveBorder = ColorContrast.ensureMinContrastAgainstAll(
        fg = colorScheme.primary,
        backgrounds = activePillEnvelope,
        minRatio = look.chromeFloor,
    )
    val meetsAtBaseAlpha = activePillEnvelope.all { bg ->
        ColorContrast.contrastRatio(resolvedActiveContent, bg) >= look.textFloor &&
            ColorContrast.contrastRatio(resolvedActiveBorder, bg) >= look.chromeFloor
    }
    if (!meetsAtBaseAlpha) {
        var lo = ColorContrast.LIQUID_GLASS_SEGMENTED_ACTIVE_ALPHA
        var hi = 1f
        repeat(8) {
            val mid = (lo + hi) * 0.5f
            val candidateFill = activeContainer.copy(alpha = mid)
            val candidateEnvelope = listOf(activeContainer.copy(alpha = 1f)) +
                trackEnvelope.map { ColorContrast.compositeOver(candidateFill, it) }
            val candidateContent = ColorContrast.ensureMinContrastAgainstAll(
                fg = activeContent,
                backgrounds = candidateEnvelope,
                minRatio = look.textFloor,
            )
            val candidateBorder = ColorContrast.ensureMinContrastAgainstAll(
                fg = colorScheme.primary,
                backgrounds = candidateEnvelope,
                minRatio = look.chromeFloor,
            )
            val ok = candidateEnvelope.all { bg ->
                ColorContrast.contrastRatio(candidateContent, bg) >= look.textFloor &&
                    ColorContrast.contrastRatio(candidateBorder, bg) >= look.chromeFloor
            }
            if (ok) {
                hi = mid
            } else {
                lo = mid
            }
        }
        activeFill = activeContainer.copy(alpha = hi)
        activePillEnvelope = listOf(activeContainer.copy(alpha = 1f)) +
            trackEnvelope.map { ColorContrast.compositeOver(activeFill, it) }
        resolvedActiveContent = ColorContrast.ensureMinContrastAgainstAll(
            fg = activeContent,
            backgrounds = activePillEnvelope,
            minRatio = look.textFloor,
        )
        resolvedActiveBorder = ColorContrast.ensureMinContrastAgainstAll(
            fg = colorScheme.primary,
            backgrounds = activePillEnvelope,
            minRatio = look.chromeFloor,
        )
    }
    val resolvedInactiveContent = ColorContrast.ensureMinContrastAgainstAll(
        fg = inactiveContent,
        backgrounds = trackEnvelope,
        minRatio = look.textFloor,
    )
    return FrostedSegmentedPillStyle(
        activeFill = activeFill,
        activeBorder = resolvedActiveBorder,
        activeContent = resolvedActiveContent,
        inactiveContent = resolvedInactiveContent,
    )
}

/**
 * Generic option item rendered by [ThemedSegmentedSelector].
 */
data class ThemedSegmentedOption<T>(
    val value: T,
    val label: String,
    val contentDescription: String? = null,
    val stateDescription: String? = null,
    val enabled: Boolean = true,
    val testTag: String? = null,
    val badgeCount: Int = 0,
    val badgeContentDescription: String? = null,
    val badgeTag: String? = null,
    val icon: ImageVector? = null,
    val subtitle: String? = null,
    val leadingIndicatorColor: Color? = null,
    val leadingContent: (@Composable () -> Unit)? = null,
    val trailingLabel: String? = null,
    val trailingLabelTestTag: String? = null,
    val siblingAction: (@Composable () -> Unit)? = null,
)

data class SegmentedSelectorVisualTokens(
    val isPipBoy: Boolean,
    val isFrostedFill: Boolean,
    val isFrostedMode: Boolean,
    val nestedInFrostedHost: Boolean,
    val useFrostedGlass: Boolean,
    val frostedPillStyle: FrostedSegmentedPillStyle?,
    val isMacAquaFill: Boolean,
    val isCompactMetroPivot: Boolean,
    val isRetroBevel: Boolean,
    val isSkeuomorphBevel: Boolean,
    val isStargateCommand: Boolean,
    val isCyberpunk: Boolean,
    val segShape: Shape,
    val containerColor: Color,
    val containerBorder: BorderStroke?,
    val containerShape: Shape,
    val activeContainer: Color,
    val activeContent: Color,
    val inactiveContainer: Color,
    val inactiveContent: Color,
    val drawsBottomHairline: Boolean,
    val bottomHairlineColor: Color?,
    val bottomHairlineWidth: Dp,
    val activeUnderlineDp: Dp?,
    val selectedFontWeight: FontWeight,
    val unselectedFontWeight: FontWeight,
    val frostedOuterBorder: Color,
    val frostedActiveBorder: Color,
    val pipBoyRuleWidth: Dp,
    val pipBoyDividerColor: Color,
    val stargateActiveLockBarColor: Color,
    val stargateInactiveLockBarColor: Color,
)

fun resolveSegmentedSelectorVisualTokens(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    isLight: Boolean,
    trackOutline: Color,
    glassEnabled: Boolean,
    useHudScrim: Boolean = false,
    inFrostedHost: Boolean = false,
    compactMetroPivot: Boolean = false,
): SegmentedSelectorVisualTokens {
    val segStyle = look.look.seg
    val isPipBoy = look.navChrome == NavChrome.PIP_BOY
    val isFrostedFill = !isPipBoy && segStyle == SegStyle.FILL && look.surfaceTreatment == SurfaceTreatment.FROSTED
    val isFrostedMode = isFrostedFill && glassEnabled
    val nestedInFrostedHost = isFrostedMode && inFrostedHost
    val useFrostedGlass = isFrostedMode && !inFrostedHost
    val isMacAquaFill = !isPipBoy && segStyle == SegStyle.FILL && look.navChrome == NavChrome.MAC_AQUA
    val isCompactMetroPivot = compactMetroPivot && !isPipBoy && segStyle == SegStyle.PIVOT && look.navChrome == NavChrome.TOP_PIVOT
    val segShape = if (isPipBoy) RectangleShape else look.segShape
    val isRetroBevel = !isPipBoy && look.usesRetroBevelChrome()
    val isSkeuomorphBevel = !isPipBoy && look.usesSkeuomorphTactileBevel()
    val isStargateCommand = !isPipBoy && segStyle == SegStyle.FILL && look.navChrome == NavChrome.STARGATE_COMMAND
    val isCyberpunk = !isPipBoy && segStyle == SegStyle.FILL && look.navChrome == NavChrome.CYBERPUNK
    val pipBoyRuleWidth = look.panelBorder?.width ?: 1.5.dp
    val pipBoySurface = colorScheme.surface
    val activeContainer = if (isPipBoy) colorScheme.primary else look.segActiveContainer
    val activeContent = if (isPipBoy) {
        ColorContrast.ensureMinContrast(
            fg = colorScheme.onPrimary,
            bg = colorScheme.primary,
            minRatio = look.textFloor,
        )
    } else {
        look.segActiveContent
    }
    val inactiveContainer = when {
        isPipBoy -> Color.Transparent
        useHudScrim && segStyle == SegStyle.FILL -> Color.Transparent
        else -> look.segInactiveContainer
    }
    val inactiveContent = if (isPipBoy) {
        ColorContrast.ensureMinContrast(
            fg = colorScheme.onSurfaceVariant,
            bg = pipBoySurface,
            minRatio = look.textFloor,
        )
    } else {
        look.segInactiveContent
    }
    val pipBoyContrastTokens = if (isPipBoy) {
        resolvePipBoyRuntimeContrastTokens(
            colorScheme = colorScheme,
            isLight = isLight,
            trackOutline = trackOutline,
            highContrast = look.highContrast,
        )
    } else {
        null
    }
    val frostedBorders = if (useFrostedGlass) {
        resolveFrostedSegmentedBarBorders(
            look = look,
            primary = colorScheme.primary,
            outlineVariant = colorScheme.outlineVariant,
        )
    } else {
        null
    }
    val frostedPillStyle = if (isFrostedMode) {
        resolveFrostedSegmentedPillStyle(
            look = look,
            colorScheme = colorScheme,
            activeContainer = activeContainer,
            activeContent = activeContent,
            inactiveContent = inactiveContent,
            inFrostedHost = nestedInFrostedHost,
        )
    } else {
        null
    }
    val frostedOuterBorder = frostedBorders?.outerBorder ?: colorScheme.outlineVariant
    val frostedActiveBorder = frostedPillStyle?.activeBorder ?: frostedBorders?.activeBorder ?: colorScheme.primary
    val hudScrimColor = if (useHudScrim) colorScheme.hudOverlaySurface(look) else Color.Transparent
    val containerColor = when {
        isPipBoy -> pipBoySurface
        useFrostedGlass -> Color.Transparent
        nestedInFrostedHost -> resolveFrostedInsetContainerColor(colorScheme = colorScheme, isLight = isLight)
        useHudScrim -> hudScrimColor
        isFrostedFill -> inactiveContainer.copy(alpha = 1f)
        segStyle == SegStyle.FILL -> inactiveContainer
        else -> Color.Transparent
    }
    val containerBorder = resolveSegmentedSubViewBarContainerBorder(
        look = look,
        colorScheme = colorScheme,
        segStyle = segStyle,
        isPipBoy = isPipBoy,
        useFrostedGlass = useFrostedGlass,
        nestedInFrostedHost = nestedInFrostedHost,
        useHudScrim = useHudScrim,
        isStargateCommand = isStargateCommand,
        isCyberpunk = isCyberpunk,
    )
    val stargateOpaqueContainerColor = if (containerColor.alpha > 0f) {
        containerColor.copy(alpha = 1f)
    } else {
        colorScheme.surfaceContainer.copy(alpha = 1f)
    }
    val stargateActiveLockBarColor = ColorContrast.ensureMinContrast(
        fg = activeContent,
        bg = activeContainer.copy(alpha = 1f),
        minRatio = look.chromeFloor,
    )
    val stargateInactiveLockBarColor = ColorContrast.ensureMinContrast(
        fg = colorScheme.outlineVariant,
        bg = stargateOpaqueContainerColor,
        minRatio = look.chromeFloor,
    )
    val containerShape = when {
        isPipBoy -> RectangleShape
        segStyle == SegStyle.FILL -> segShape
        else -> RectangleShape
    }
    val drawsBottomHairline = !isPipBoy && segStyle == SegStyle.TEXT
    val bottomHairlineColor = if (drawsBottomHairline) {
        look.headerDividerColor.copy(alpha = look.segmentedDividerAlpha)
    } else {
        null
    }
    val bottomHairlineWidth = if (drawsBottomHairline) {
        resolveSegmentedTextHairlineWidth(look)
    } else {
        0.dp
    }
    val activeUnderlineDp = when {
        isPipBoy -> null
        segStyle == SegStyle.FILL -> null
        segStyle == SegStyle.PIVOT -> if (isCompactMetroPivot) 2.dp else 3.dp
        else -> resolveSegmentedTextActiveUnderlineWidth(look)
    }
    val selectedFontWeight = when {
        isPipBoy -> FontWeight.Bold
        isCompactMetroPivot -> FontWeight.SemiBold
        segStyle == SegStyle.PIVOT -> FontWeight.Normal
        else -> FontWeight.Bold
    }
    val unselectedFontWeight = when {
        isPipBoy -> FontWeight.Medium
        isCompactMetroPivot -> FontWeight.Normal
        segStyle == SegStyle.PIVOT -> FontWeight.Light
        else -> FontWeight.Medium
    }
    return SegmentedSelectorVisualTokens(
        isPipBoy = isPipBoy,
        isFrostedFill = isFrostedFill,
        isFrostedMode = isFrostedMode,
        nestedInFrostedHost = nestedInFrostedHost,
        useFrostedGlass = useFrostedGlass,
        frostedPillStyle = frostedPillStyle,
        isMacAquaFill = isMacAquaFill,
        isCompactMetroPivot = isCompactMetroPivot,
        isRetroBevel = isRetroBevel,
        isSkeuomorphBevel = isSkeuomorphBevel,
        isStargateCommand = isStargateCommand,
        isCyberpunk = isCyberpunk,
        segShape = segShape,
        containerColor = containerColor,
        containerBorder = containerBorder,
        containerShape = containerShape,
        activeContainer = activeContainer,
        activeContent = activeContent,
        inactiveContainer = inactiveContainer,
        inactiveContent = inactiveContent,
        drawsBottomHairline = drawsBottomHairline,
        bottomHairlineColor = bottomHairlineColor,
        bottomHairlineWidth = bottomHairlineWidth,
        activeUnderlineDp = activeUnderlineDp,
        selectedFontWeight = selectedFontWeight,
        unselectedFontWeight = unselectedFontWeight,
        frostedOuterBorder = frostedOuterBorder,
        frostedActiveBorder = frostedActiveBorder,
        pipBoyRuleWidth = pipBoyRuleWidth,
        pipBoyDividerColor = pipBoyContrastTokens?.sectionDivider ?: colorScheme.primary,
        stargateActiveLockBarColor = stargateActiveLockBarColor,
        stargateInactiveLockBarColor = stargateInactiveLockBarColor,
    )
}
