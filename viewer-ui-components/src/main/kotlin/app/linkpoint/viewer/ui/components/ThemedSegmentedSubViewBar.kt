package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.MeasurePolicy
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.linkpoint.viewer.SubViewEntry
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LocalFocusRingShape
import app.linkpoint.viewer.theme.LocalFrostedBackdropHost
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.MacAquaAccessibilityPolicy
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SegStyle
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.hudOverlayBorderColor
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.theme.linkpointFocusRingIndicator
import app.linkpoint.viewer.theme.metadataFontSize
import app.linkpoint.viewer.theme.metadataLineHeight
import app.linkpoint.viewer.theme.resolveFrostedInsetBorder
import app.linkpoint.viewer.theme.resolveFrostedInsetContainerColor
import app.linkpoint.viewer.theme.resolveSegmentedTextActiveUnderlineWidth
import app.linkpoint.viewer.theme.resolveSegmentedTextHairlineWidth
import app.linkpoint.viewer.ui.LocalCompactNavBarAvailableWidth
import app.linkpoint.viewer.ui.StargateChevronLockBar
import app.linkpoint.viewer.ui.currentLinkpointWindowClass
import app.linkpoint.viewer.ui.rememberCompactNavBarAvailableWidthDp
import app.linkpoint.viewer.ui.rememberShouldScrollCompactNavBar
import app.linkpoint.viewer.ui.shouldScrollCompactNavBar
import kotlinx.coroutines.launch
import java.util.Locale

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
): BorderStroke? = when {
    isPipBoy -> null

    isStargateCommand -> null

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
        horizontalItemPad * 2 +
            indicatorAndGap +
            iconAndGap +
            promptWidth +
            spec.textWidthDp +
            badgeAndGap +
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
        minRatio = ColorContrast.WCAG_AA_CHROME,
    )
    val activeBorder = ColorContrast.ensureMinContrastAgainstAll(
        fg = primary,
        backgrounds = activeEnvelope,
        minRatio = ColorContrast.WCAG_AA_CHROME,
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
        minRatio = ColorContrast.WCAG_AA_TEXT,
    )
    var resolvedActiveBorder = ColorContrast.ensureMinContrastAgainstAll(
        fg = colorScheme.primary,
        backgrounds = activePillEnvelope,
        minRatio = ColorContrast.WCAG_AA_CHROME,
    )
    val meetsAtBaseAlpha = activePillEnvelope.all { bg ->
        ColorContrast.contrastRatio(resolvedActiveContent, bg) >= ColorContrast.WCAG_AA_TEXT &&
            ColorContrast.contrastRatio(resolvedActiveBorder, bg) >= ColorContrast.WCAG_AA_CHROME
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
                minRatio = ColorContrast.WCAG_AA_TEXT,
            )
            val candidateBorder = ColorContrast.ensureMinContrastAgainstAll(
                fg = colorScheme.primary,
                backgrounds = candidateEnvelope,
                minRatio = ColorContrast.WCAG_AA_CHROME,
            )
            val ok = candidateEnvelope.all { bg ->
                ColorContrast.contrastRatio(candidateContent, bg) >= ColorContrast.WCAG_AA_TEXT &&
                    ColorContrast.contrastRatio(candidateBorder, bg) >= ColorContrast.WCAG_AA_CHROME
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
            minRatio = ColorContrast.WCAG_AA_TEXT,
        )
        resolvedActiveBorder = ColorContrast.ensureMinContrastAgainstAll(
            fg = colorScheme.primary,
            backgrounds = activePillEnvelope,
            minRatio = ColorContrast.WCAG_AA_CHROME,
        )
    }
    val resolvedInactiveContent = ColorContrast.ensureMinContrastAgainstAll(
        fg = inactiveContent,
        backgrounds = trackEnvelope,
        minRatio = ColorContrast.WCAG_AA_TEXT,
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
    val enabled: Boolean = true,
    val testTag: String? = null,
    val badgeCount: Int = 0,
    val badgeTag: String? = null,
    val icon: ImageVector? = null,
    val subtitle: String? = null,
    val leadingIndicatorColor: Color? = null,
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
    )
    val stargateOpaqueContainerColor = if (containerColor.alpha > 0f) {
        containerColor.copy(alpha = 1f)
    } else {
        colorScheme.surfaceContainer.copy(alpha = 1f)
    }
    val stargateChromeFloor = ColorContrast.chromeFloor(look.highContrast)
    val stargateActiveLockBarColor = ColorContrast.ensureMinContrast(
        fg = activeContent,
        bg = activeContainer.copy(alpha = 1f),
        minRatio = stargateChromeFloor,
    )
    val stargateInactiveLockBarColor = ColorContrast.ensureMinContrast(
        fg = colorScheme.outlineVariant,
        bg = stargateOpaqueContainerColor,
        minRatio = stargateChromeFloor,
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

/**
 * Reusable theme-driven segmented selector backing [ThemedSegmentedSubViewBar] and inline
 * mode/filter selectors across the viewer.
 *
 * Driven by [LocalLinkpointLook] and [SegStyle]:
 * - [SegStyle.FILL]: filled pill/box segments with frosted/bevel/aqua/aero surface treatments.
 * - [SegStyle.PIVOT]: transparent lowercase pivot headers with bottom indicator.
 * - [SegStyle.TEXT]: transparent track (or [hudOverlaySurface] scrim when [useHudScrim] is true),
 *   a 1dp full-width bottom hairline, a 2dp active underline, and bold selected text weight.
 * - [NavChrome.PIP_BOY]: CRT rule dividers, solid inverted active segment, and `> ` prompt prefix.
 */
@Composable
fun <T> ThemedSegmentedSelector(
    options: List<ThemedSegmentedOption<T>>,
    selectedValue: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    role: Role = Role.Tab,
    fillMaxWidth: Boolean = true,
    scrollable: Boolean = fillMaxWidth && options.size > 3,
    compact: Boolean = false,
    useHudScrim: Boolean = false,
    minTouchTargetHeight: Dp? = null,
    containerTestTag: String? = null,
    rowTestTag: String? = null,
    sound: UiInteractionSound = UiInteractionSound.TAB_SWITCH,
    hapticEffect: HapticEffect? = HapticEffect.SELECTION_TICK,
    drawBottomHairline: Boolean = true,
) {
    if (options.isEmpty()) return
    val look = LocalLinkpointLook.current
    val layout = LocalLinkpointLayout.current
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val glassEnabled = LocalGlassEffectsEnabled.current
    val inFrostedHost = LocalFrostedBackdropHost.current

    val segStyle = look.look.seg
    val compactMetroPivot = compact || !currentLinkpointWindowClass().useWideRail
    val tokens = resolveSegmentedSelectorVisualTokens(
        look = look,
        colorScheme = cs,
        isLight = lp.isLight,
        trackOutline = lp.trackOutline,
        glassEnabled = glassEnabled,
        useHudScrim = useHudScrim,
        inFrostedHost = inFrostedHost,
        compactMetroPivot = compactMetroPivot,
    )
    val isPipBoy = tokens.isPipBoy
    val isFrostedFill = tokens.isFrostedFill
    val isFrostedMode = tokens.isFrostedMode
    val nestedInFrostedHost = tokens.nestedInFrostedHost
    val useFrostedGlass = tokens.useFrostedGlass
    val frostedPillStyle = tokens.frostedPillStyle
    val isMacAquaFill = tokens.isMacAquaFill
    val isCompactMetroPivot = tokens.isCompactMetroPivot
    val segShape = tokens.segShape
    val isRetroBevel = tokens.isRetroBevel
    val isSkeuomorphBevel = tokens.isSkeuomorphBevel
    val isStargateCommand = tokens.isStargateCommand
    val pipBoyRuleWidth = tokens.pipBoyRuleWidth
    val activeContainer = tokens.activeContainer
    val activeContent = tokens.activeContent
    val inactiveContainer = tokens.inactiveContainer
    val inactiveContent = tokens.inactiveContent
    val frostedOuterBorder = tokens.frostedOuterBorder
    val frostedActiveBorder = tokens.frostedActiveBorder
    val containerColor = tokens.containerColor
    val containerBorder = tokens.containerBorder
    val containerShape = tokens.containerShape

    val densityTokens = look.densityTokens
    val outerHorizontalPadding = when {
        !fillMaxWidth || isPipBoy || compact -> 0.dp
        segStyle == SegStyle.FILL -> densityTokens.listSpacing
        segStyle == SegStyle.PIVOT -> densityTokens.menuItemHorizontalPadding
        else -> densityTokens.listSpacing
    }
    val outerVerticalPadding = when {
        !fillMaxWidth || isPipBoy || compact || isCompactMetroPivot -> 0.dp
        segStyle == SegStyle.FILL -> densityTokens.controlVerticalPadding / 2
        segStyle == SegStyle.PIVOT -> densityTokens.controlVerticalPadding / 3
        else -> 0.dp
    }
    val bottomHairlineColor = tokens.bottomHairlineColor
    val containerModifier = modifier
        .then(if (fillMaxWidth) Modifier.fillMaxWidth() else Modifier)
        .padding(horizontal = outerHorizontalPadding, vertical = outerVerticalPadding)
        .then(
            when {
                isStargateCommand -> Modifier.stargateTacticalFrameForSurface(
                    accentColor = cs.primary,
                    containerColor = if (containerColor.alpha > 0f) {
                        containerColor.copy(alpha = 1f)
                    } else {
                        cs.surfaceContainer.copy(alpha = 1f)
                    },
                    colorScheme = cs,
                    chamferSize = layout.cornerSmall.coerceAtLeast(4.dp),
                    showChevronNotches = false,
                    highContrast = look.highContrast,
                )

                isRetroBevel && segStyle == SegStyle.FILL -> Modifier.retroBevelChrome(
                    look = look,
                    polarity = RetroBevelPolarity.SUNKEN,
                    doubleBevel = false,
                )

                isSkeuomorphBevel && segStyle == SegStyle.FILL -> Modifier.roundedTactileBevel(
                    cornerRadius = layout.cornerSmall.coerceAtLeast(8.dp),
                    raised = false,
                    drawRim = containerBorder == null,
                )

                else -> Modifier
            },
        )
        .then(
            if (drawBottomHairline && tokens.drawsBottomHairline && bottomHairlineColor != null) {
                Modifier.drawBehind {
                    val strokePx = tokens.bottomHairlineWidth.toPx()
                    drawRect(
                        color = bottomHairlineColor,
                        topLeft = Offset(0f, size.height - strokePx),
                        size = Size(size.width, strokePx),
                    )
                }
            } else {
                Modifier
            },
        )
        .then(if (containerTestTag != null) Modifier.testTag(containerTestTag) else Modifier)

    val applyContainerSurfaceTreatment = shouldApplySegmentedSubViewBarSurfaceTreatment(
        look = look,
        segStyle = segStyle,
        isPipBoy = isPipBoy,
        nestedInFrostedHost = nestedInFrostedHost,
    )

    ThemedSurface(
        modifier = containerModifier,
        role = ThemedSurfaceRole.BADGE,
        shape = containerShape,
        containerColor = containerColor,
        border = containerBorder,
        useDefaultBorder = false,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        applySurfaceTreatment = applyContainerSurfaceTreatment,
        bevelRaised = false,
    ) {
        val contentCs = MaterialTheme.colorScheme
        val innerPadding = when {
            isPipBoy -> 0.dp
            segStyle == SegStyle.FILL && compact -> (densityTokens.controlVerticalPadding / 2).coerceAtMost(4.dp)
            segStyle == SegStyle.FILL -> densityTokens.controlVerticalPadding / 2
            else -> 0.dp
        }
        val itemSpacing = when {
            isPipBoy -> 0.dp
            segStyle == SegStyle.FILL -> densityTokens.listSpacing / 2
            segStyle == SegStyle.PIVOT -> if (compact) densityTokens.listSpacing else densityTokens.controlHorizontalPadding
            else -> densityTokens.listSpacing
        }
        val adaptiveScroll = rememberShouldScrollCompactNavBar()
        val effectiveFontScale = currentEffectiveFontScale()
        val clampedAvailableWidthDp = LocalCompactNavBarAvailableWidth.current
        val availableWindowWidthDp = clampedAvailableWidthDp ?: rememberCompactNavBarAvailableWidthDp()
        val density = LocalDensity.current
        var measuredWidthPx by remember { mutableStateOf<Int?>(null) }
        val textMeasurer = rememberTextMeasurer()
        val currentLocale = LocalConfiguration.current.locales.get(0) ?: Locale.getDefault()
        val textStyle = when {
            isPipBoy -> MaterialTheme.typography.labelMedium
            isCompactMetroPivot -> MaterialTheme.typography.titleSmall
            segStyle == SegStyle.PIVOT && compact -> MaterialTheme.typography.titleMedium
            segStyle == SegStyle.PIVOT -> MaterialTheme.typography.headlineSmall
            else -> MaterialTheme.typography.labelMedium
        }
        val textLetterSpacing = if (isPipBoy) {
            0.8.sp
        } else {
            segmentedSubViewLetterSpacing(
                segStyle = segStyle,
                uppercaseLabels = look.uppercaseLabels,
                headerLetterSpacing = look.headerLetterSpacing,
                isCompactMetroPivot = isCompactMetroPivot,
            )
        }
        val horizontalItemPad = when {
            isPipBoy -> 10.dp
            segStyle == SegStyle.PIVOT -> densityTokens.listSpacing / 2
            else -> densityTokens.menuItemHorizontalPadding
        }
        val verticalItemPad = when {
            isPipBoy -> 10.dp
            isCompactMetroPivot -> (densityTokens.controlVerticalPadding / 2).coerceAtLeast(2.dp)
            compact -> densityTokens.controlVerticalPadding / 2
            else -> densityTokens.controlVerticalPadding
        }
        val measuredTextStyle = textStyle.copy(
            fontWeight = tokens.selectedFontWeight,
            letterSpacing = textLetterSpacing,
        )
        val badgeTextStyle = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold)
        val subtitleBaseStyle = MaterialTheme.typography.labelSmall
        val subtitleTextStyle = subtitleBaseStyle.copy(
            fontFamily = look.monoFontFamily,
            fontSize = metadataFontSize(subtitleBaseStyle.fontSize),
            lineHeight = metadataLineHeight(subtitleBaseStyle.fontSize, subtitleBaseStyle.lineHeight),
        )
        val transformedLabels = options.map { option ->
            when {
                isPipBoy -> option.label.uppercase(currentLocale)
                segStyle == SegStyle.PIVOT -> option.label.lowercase(currentLocale)
                else -> if (look.uppercaseLabels) option.label.uppercase(currentLocale) else option.label
            }
        }
        val compactSpacing = densityTokens.compactSpacing
        val contentWidthBudgetDp = remember(
            options,
            transformedLabels,
            measuredTextStyle,
            subtitleTextStyle,
            badgeTextStyle,
            segStyle,
            isPipBoy,
            innerPadding,
            itemSpacing,
            horizontalItemPad,
            compactSpacing,
            density,
            textMeasurer,
        ) {
            val pipBoyPromptWidthDp = if (isPipBoy) {
                with(density) {
                    textMeasurer.measure(
                        text = "> ",
                        style = measuredTextStyle,
                        maxLines = 1,
                        softWrap = false,
                    ).size.width.toDp()
                }
            } else {
                0.dp
            }
            val specs = options.mapIndexed { idx, option ->
                val labelWidthDp = with(density) {
                    textMeasurer.measure(
                        text = transformedLabels[idx],
                        style = measuredTextStyle,
                        maxLines = 1,
                        softWrap = false,
                    ).size.width.toDp()
                }
                val subtitleWidthDp = option.subtitle?.let { subtitle ->
                    with(density) {
                        textMeasurer.measure(
                            text = subtitle,
                            style = subtitleTextStyle,
                            maxLines = 1,
                            softWrap = false,
                        ).size.width.toDp()
                    }
                } ?: 0.dp
                val textWidthDp = maxOf(labelWidthDp, subtitleWidthDp)
                val badgeLabel = formatBadgeCount(option.badgeCount)
                val badgeWidthDp = if (badgeLabel != null) {
                    val badgeTextWidthDp = with(density) {
                        textMeasurer.measure(
                            text = badgeLabel,
                            style = badgeTextStyle,
                            maxLines = 1,
                            softWrap = false,
                        ).size.width.toDp()
                    }
                    (badgeTextWidthDp + 10.dp).coerceAtLeast(18.dp)
                } else {
                    0.dp
                }
                SegmentedOptionWidthSpec(
                    textWidthDp = textWidthDp,
                    hasIcon = option.icon != null,
                    hasLeadingIndicator = option.leadingIndicatorColor != null,
                    badgeWidthDp = badgeWidthDp,
                )
            }
            computeSegmentedSelectorWidthBudgetDp(
                optionSpecs = specs,
                segStyle = segStyle,
                isPipBoy = isPipBoy,
                innerPadding = innerPadding,
                itemSpacing = itemSpacing,
                horizontalItemPad = horizontalItemPad,
                compactSpacing = compactSpacing,
                pipBoyPromptWidthDp = pipBoyPromptWidthDp,
            )
        }
        var measuredWidthDp by remember { mutableStateOf<Dp?>(null) }
        // Panel width, not window width: beside the nav rail a phone-width window leaves a
        // ~300dp panel, where equal-weight segments ellipsize labels ("ALL FRI...").
        // Scrolling keeps every label whole (Vince, 2.0.490 Friends panel).
        // Avoid BoxWithConstraints (SubcomposeLayout) so IntrinsicSize.Min parents (e.g. LCARS
        // PanelSpineContainer) can measure safely without throwing.
        val frostedTint = if (useHudScrim) contentCs.hudOverlaySurface(look) else inactiveContainer
        val widthModifier = if (fillMaxWidth) Modifier.fillMaxWidth() else Modifier
        Column(modifier = widthModifier) {
            if (isPipBoy) {
                ThemedHorizontalDivider(
                    thickness = pipBoyRuleWidth,
                    color = tokens.pipBoyDividerColor,
                )
            }
            ThemedFrostedGlassHost(
                active = useFrostedGlass,
                cornerRadius = layout.cornerLarge,
                glassAlpha = ColorContrast.LIQUID_GLASS_SEGMENTED_INACTIVE_ALPHA,
                refractionStrength = ColorContrast.LIQUID_GLASS_SEGMENTED_REFRACTION,
                borderColor = frostedOuterBorder,
                containerTint = frostedTint,
                tintOverride = frostedTint,
                modifier = widthModifier
                    .then(
                        if (useFrostedGlass) {
                            Modifier.clip(RoundedCornerShape(layout.cornerLarge))
                        } else {
                            Modifier
                        },
                    )
                    .onSizeChanged { size ->
                        measuredWidthPx = size.width
                        measuredWidthDp = with(density) { size.width.toDp() }
                    },
            ) {
                val isWideTrackedText = !isPipBoy &&
                    segStyle == SegStyle.TEXT &&
                    look.uppercaseLabels &&
                    look.headerLetterSpacing > 0.8f
                val effectivePanelWidthDp = measuredWidthDp
                    ?: clampedAvailableWidthDp?.let { (it - outerHorizontalPadding * 2).coerceAtLeast(0.dp) }
                val useScroll = fillMaxWidth && (
                    adaptiveScroll ||
                        shouldScrollSegmentedSubViewBar(
                            entryCount = options.size,
                            explicitScrollable = scrollable,
                            segStyle = segStyle,
                            windowWidthDp = availableWindowWidthDp,
                            fontScale = effectiveFontScale,
                            panelWidthDp = effectivePanelWidthDp ?: SEGMENTED_SUBVIEW_PANEL_SCROLL_THRESHOLD_DP,
                            wideTrackedText = isWideTrackedText,
                            isPipBoy = isPipBoy,
                            contentWidthBudgetDp = if (effectivePanelWidthDp != null) contentWidthBudgetDp else null,
                        )
                    )
                val useFitOrScrollLayout = useScroll && segStyle != SegStyle.PIVOT
                val scrollState = rememberScrollState()
                val scope = rememberCoroutineScope()
                val rowModifier = if (useScroll) {
                    widthModifier
                        .horizontalScroll(scrollState)
                        .selectableGroup()
                        .padding(innerPadding)
                } else {
                    widthModifier
                        .selectableGroup()
                        .padding(innerPadding)
                }.let { base ->
                    if (rowTestTag != null) base.testTag(rowTestTag) else base
                }

                val renderSegments: @Composable (RowScope?) -> Unit = { rowScope ->
                    options.forEachIndexed { index, option ->
                        val selected = option.value == selectedValue
                        val enabled = option.enabled
                        val bringIntoViewRequester = remember { BringIntoViewRequester() }
                        var isPlaced by remember { mutableStateOf(false) }
                        LaunchedEffect(selected, useScroll, isPlaced) {
                            if (useScroll && selected && isPlaced) {
                                try {
                                    bringIntoViewRequester.bringIntoView()
                                } catch (_: IllegalStateException) {
                                    // Outer scroll parent not yet placed in compact-height viewports.
                                }
                            }
                        }
                        val baseLabel = transformedLabels[index]
                        val stateTokens = rememberThemedControlStateTokens()
                        val macAquaTabGel = if (isMacAquaFill && selected) {
                            resolveMacAquaSegmentedTabGel(
                                containerColor = activeContainer,
                                contentColor = activeContent,
                                primary = contentCs.primary,
                                scrim = contentCs.scrim,
                                onSurface = contentCs.onSurface,
                                specularHighlight = lp.specularHighlight,
                                policy = MacAquaAccessibilityPolicy.from(
                                    highContrast = stateTokens.highContrast || look.highContrast,
                                    glassEnabled = glassEnabled,
                                    textFloor = if (stateTokens.highContrast) ColorContrast.WCAG_HIGH_CONTRAST_TEXT else look.textFloor,
                                    chromeFloor = if (stateTokens.highContrast) ColorContrast.WCAG_HIGH_CONTRAST_CHROME else look.chromeFloor,
                                ),
                                enabled = enabled,
                                surface = contentCs.surface,
                            )
                        } else {
                            null
                        }
                        val segBg = if (selected) {
                            if (enabled) activeContainer else stateTokens.chipDisabledSelectedContainerColor
                        } else {
                            inactiveContainer
                        }
                        val baseFg = if (selected) {
                            frostedPillStyle?.activeContent ?: activeContent
                        } else {
                            frostedPillStyle?.inactiveContent ?: inactiveContent
                        }
                        val segFg = macAquaTabGel?.contentColor
                            ?: if (enabled) {
                                baseFg
                            } else if (selected) {
                                stateTokens.chipDisabledSelectedContentColor
                            } else {
                                stateTokens.chipDisabledContentColor
                            }
                        val underlineColor = if (enabled) activeContent else stateTokens.chipDisabledSelectedBorderColor
                        val minTouchHeight = segmentedTabMinTouchHeight(
                            densityTokens.minTouchTarget,
                            minTouchTargetHeight,
                        )

                        val itemBaseModifier = when {
                            !fillMaxWidth -> Modifier.defaultMinSize(
                                minWidth = 48.dp,
                                minHeight = minTouchHeight,
                            )

                            useScroll ->
                                Modifier
                                    .defaultMinSize(minWidth = 64.dp, minHeight = minTouchHeight)
                                    .onGloballyPositioned { coords ->
                                        if (coords.size.width > 0 && coords.size.height > 0) {
                                            isPlaced = true
                                        }
                                    }
                                    .bringIntoViewRequester(bringIntoViewRequester)
                                    .onFocusChanged { focusState ->
                                        if (focusState.isFocused && isPlaced) {
                                            scope.launch {
                                                try {
                                                    bringIntoViewRequester.bringIntoView()
                                                } catch (_: IllegalStateException) {
                                                    // Outer scroll parent not yet placed.
                                                }
                                            }
                                        }
                                    }

                            else ->
                                (rowScope?.run { Modifier.weight(1f) } ?: Modifier)
                                    .defaultMinSize(minHeight = minTouchHeight)
                        }

                        val activeUnderlineDp = tokens.activeUnderlineDp
                        val underlineModifier = when {
                            isPipBoy -> if (index < options.lastIndex) {
                                val pipBoyDividerColor = tokens.pipBoyDividerColor
                                Modifier.drawBehind {
                                    val drawnWidthPx = pipBoyRuleWidth.toPx()
                                        .coerceIn(0f, size.width.coerceAtLeast(0f))
                                    if (drawnWidthPx > 0f && size.height > 0f) {
                                        drawRect(
                                            color = pipBoyDividerColor,
                                            topLeft = Offset(
                                                x = resolvePipBoySegmentDividerLeftPx(
                                                    segmentWidthPx = size.width,
                                                    strokeWidthPx = drawnWidthPx,
                                                    layoutDirection = layoutDirection,
                                                ),
                                                y = 0f,
                                            ),
                                            size = Size(drawnWidthPx, size.height),
                                        )
                                    }
                                }
                            } else {
                                Modifier
                            }

                            selected && activeUnderlineDp != null -> Modifier.drawBehind {
                                val barPx = activeUnderlineDp.toPx()
                                drawRect(
                                    color = underlineColor,
                                    topLeft = Offset(0f, size.height - barPx),
                                    size = Size(size.width, barPx),
                                )
                            }

                            else -> Modifier
                        }

                        val textWeight = if (selected) tokens.selectedFontWeight else tokens.unselectedFontWeight

                        val segmentInteractionSource = remember { MutableInteractionSource() }
                        val isSegmentPressed = if (isRetroBevel || isSkeuomorphBevel) {
                            segmentInteractionSource.collectIsPressedAsState().value
                        } else {
                            false
                        }
                        val segmentBevelPolarity = resolveRetroBevelPolarity(
                            selectedOrChecked = selected,
                            pressed = isSegmentPressed,
                        )
                        val isAeroFill = !isPipBoy &&
                            segStyle == SegStyle.FILL &&
                            look.navChrome == NavChrome.FRUTIGER_AERO &&
                            look.surfaceTreatment == SurfaceTreatment.GLOSS
                        val segmentFillModifier = when {
                            isPipBoy -> Modifier.background(segBg)

                            isFrostedMode && selected -> {
                                val pillFill = if (enabled) {
                                    frostedPillStyle?.activeFill ?: activeContainer.copy(alpha = ColorContrast.LIQUID_GLASS_SEGMENTED_ACTIVE_ALPHA)
                                } else {
                                    stateTokens.chipDisabledSelectedContainerColor
                                }
                                val pillBorder = if (enabled) {
                                    frostedActiveBorder
                                } else {
                                    stateTokens.chipDisabledSelectedBorderColor
                                }
                                Modifier
                                    .background(pillFill, segShape)
                                    .themedBorder(width = 1.dp, color = pillBorder, shape = segShape)
                            }

                            isFrostedMode -> Modifier

                            isFrostedFill -> Modifier.background(segBg.copy(alpha = 1f))

                            macAquaTabGel != null -> Modifier.macAquaGel(
                                base = macAquaTabGel.base,
                                highlight = macAquaTabGel.highlight,
                                cornerRadius = macAquaTabGel.cornerRadius,
                            )

                            isAeroFill && selected -> Modifier.frutigerAeroGloss(
                                cornerRadius = layout.cornerSmall,
                                tint = segBg,
                            )

                            isAeroFill -> Modifier

                            else -> Modifier.background(segBg)
                        }
                        val optionContentDescription = option.contentDescription
                        CompositionLocalProvider(LocalFocusRingShape provides segShape) {
                            Box(
                                modifier = itemBaseModifier
                                    .semantics(mergeDescendants = true) {}
                                    .clip(segShape)
                                    .then(segmentFillModifier)
                                    .linkpointFocusRingIndicator(
                                        segmentInteractionSource,
                                        shape = segShape,
                                    )
                                    .retroBevelChrome(
                                        look = look,
                                        polarity = segmentBevelPolarity,
                                        doubleBevel = false,
                                    )
                                    .then(
                                        if (isSkeuomorphBevel && segStyle == SegStyle.FILL) {
                                            Modifier.roundedTactileBevel(
                                                cornerRadius = layout.cornerSmall.coerceAtLeast(8.dp),
                                                raised = !selected && !isSegmentPressed,
                                                drawRim = true,
                                                enabled = enabled,
                                            )
                                        } else {
                                            Modifier
                                        },
                                    )
                                    .then(underlineModifier)
                                    .then(
                                        if (optionContentDescription != null) {
                                            Modifier.semantics {
                                                contentDescription = optionContentDescription
                                            }
                                        } else {
                                            Modifier
                                        },
                                    )
                                    .themedInteractiveState(
                                        interactionSource = segmentInteractionSource,
                                        enabled = enabled,
                                        shape = segShape,
                                        pointerIcon = PointerIcon.Hand,
                                        stateTokens = stateTokens,
                                        drawBorder = shouldDrawInteractiveBorderForTabStyle(
                                            segStyle = segStyle,
                                            isRetroBevel = isRetroBevel,
                                            isSkeuomorphBevel = isSkeuomorphBevel,
                                        ),
                                    )
                                    .audioSelectable(
                                        selected = selected,
                                        interactionSource = segmentInteractionSource,
                                        indication = LocalIndication.current,
                                        enabled = enabled,
                                        role = role,
                                        sound = sound,
                                        hapticEffect = hapticEffect,
                                        onClick = { onSelect(option.value) },
                                    )
                                    .padding(horizontal = horizontalItemPad, vertical = verticalItemPad)
                                    .then(if (option.testTag != null) Modifier.testTag(option.testTag) else Modifier),
                                contentAlignment = when {
                                    isPipBoy -> Alignment.Center
                                    isCompactMetroPivot -> Alignment.CenterStart
                                    segStyle == SegStyle.PIVOT -> Alignment.BottomStart
                                    else -> Alignment.Center
                                },
                            ) {
                                val segmentContentRow: @Composable () -> Unit = {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                                    ) {
                                        val indicatorColor = option.leadingIndicatorColor
                                        if (indicatorColor != null) {
                                            Box(
                                                modifier = Modifier
                                                    .size(SEGMENTED_OPTION_INDICATOR_SIZE_DP)
                                                    .clip(look.hudStatusIndicatorShape)
                                                    .background(indicatorColor),
                                            )
                                        }
                                        val optionIcon = option.icon
                                        if (optionIcon != null && segStyle != SegStyle.PIVOT) {
                                            Icon(
                                                imageVector = optionIcon,
                                                contentDescription = null,
                                                tint = segFg,
                                                modifier = Modifier.size(SEGMENTED_OPTION_ICON_SIZE_DP),
                                            )
                                        }
                                        val optionSubtitle = option.subtitle
                                        if (optionSubtitle != null) {
                                            Column(
                                                horizontalAlignment = if (isCompactMetroPivot || segStyle == SegStyle.PIVOT) {
                                                    Alignment.Start
                                                } else {
                                                    Alignment.CenterHorizontally
                                                },
                                            ) {
                                                Row(verticalAlignment = Alignment.CenterVertically) {
                                                    if (isPipBoy && selected) {
                                                        PipBoyTerminalPromptPrefix(
                                                            glyph = "> ",
                                                            style = textStyle,
                                                            fontWeight = textWeight,
                                                            letterSpacing = textLetterSpacing,
                                                            color = segFg,
                                                            testTagValue = option.testTag?.let { "${it}_pipboy_prompt" },
                                                        )
                                                    }
                                                    Text(
                                                        text = baseLabel,
                                                        style = textStyle,
                                                        fontWeight = textWeight,
                                                        letterSpacing = textLetterSpacing,
                                                        color = segFg,
                                                        maxLines = 1,
                                                        softWrap = !useScroll,
                                                        overflow = if (useScroll) TextOverflow.Clip else TextOverflow.Ellipsis,
                                                    )
                                                }
                                                Text(
                                                    text = optionSubtitle,
                                                    style = subtitleTextStyle,
                                                    color = segFg,
                                                    maxLines = 1,
                                                    softWrap = !useScroll,
                                                    overflow = if (useScroll) TextOverflow.Clip else TextOverflow.Ellipsis,
                                                )
                                            }
                                        } else {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                if (isPipBoy && selected) {
                                                    PipBoyTerminalPromptPrefix(
                                                        glyph = "> ",
                                                        style = textStyle,
                                                        fontWeight = textWeight,
                                                        letterSpacing = textLetterSpacing,
                                                        color = segFg,
                                                        testTagValue = option.testTag?.let { "${it}_pipboy_prompt" },
                                                    )
                                                }
                                                Text(
                                                    text = baseLabel,
                                                    style = textStyle,
                                                    fontWeight = textWeight,
                                                    letterSpacing = textLetterSpacing,
                                                    color = segFg,
                                                    maxLines = 1,
                                                    softWrap = !useScroll,
                                                    overflow = if (useScroll) TextOverflow.Clip else TextOverflow.Ellipsis,
                                                )
                                            }
                                        }
                                        if (option.badgeCount > 0) {
                                            LinkpointBadge(count = option.badgeCount, tag = option.badgeTag)
                                        }
                                    }
                                }
                                if (isStargateCommand) {
                                    val lockActiveColor = if (enabled) {
                                        tokens.stargateActiveLockBarColor
                                    } else {
                                        stateTokens.chipDisabledSelectedContentColor
                                    }
                                    val lockInactiveColor = if (enabled) {
                                        tokens.stargateInactiveLockBarColor
                                    } else {
                                        stateTokens.chipDisabledContentColor
                                    }
                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(
                                            look.densityTokens.microSpacing,
                                            Alignment.CenterVertically,
                                        ),
                                    ) {
                                        StargateChevronLockBar(
                                            active = selected,
                                            activeColor = lockActiveColor,
                                            inactiveColor = lockInactiveColor,
                                            modifier = option.testTag?.let {
                                                Modifier.testTag("${it}_stargate_chevron_lock")
                                            } ?: Modifier,
                                        )
                                        segmentContentRow()
                                    }
                                } else {
                                    segmentContentRow()
                                }
                            }
                        }
                    }
                }
                val barContent: @Composable () -> Unit = {
                    if (useFitOrScrollLayout) {
                        val fitOrScrollMeasurePolicy = remember(itemSpacing, innerPadding, scrollable) {
                            MeasurePolicy { measurables, constraints ->
                                if (measurables.isEmpty()) {
                                    return@MeasurePolicy layout(constraints.minWidth, constraints.minHeight) {}
                                }
                                val spacingPx = itemSpacing.roundToPx()
                                val minSegmentWidthPx = 64.dp.roundToPx()
                                val intrinsicWidthsPx = measurables.map { measurable ->
                                    measurable.maxIntrinsicWidth(constraints.maxHeight)
                                        .coerceAtLeast(minSegmentWidthPx)
                                }
                                // Explicitly scrollable bars keep intrinsic, density-scaled
                                // segment widths: fill-distributing leftover width made
                                // compact tabs wider than standard ones (smaller outer
                                // padding/spacing left more to distribute), inverting
                                // density monotonicity. Bars that only scroll because the
                                // panel is narrow (scrollable=false) are fill bars, so
                                // when their segments fit they fill the tray width;
                                // computeSegmentedBarWidthsPx returns intrinsic widths
                                // unchanged on overflow, preserving scroll behaviour.
                                val availableInnerWidthPx = measuredWidthPx?.let { widthPx ->
                                    (widthPx - innerPadding.roundToPx() * 2).coerceAtLeast(0)
                                }
                                val targetWidthsPx = if (
                                    !scrollable && availableInnerWidthPx != null && availableInnerWidthPx > 0
                                ) {
                                    computeSegmentedBarWidthsPx(
                                        intrinsicWidthsPx = intrinsicWidthsPx,
                                        availableWidthPx = availableInnerWidthPx,
                                        spacingPx = spacingPx,
                                    )
                                } else {
                                    intrinsicWidthsPx
                                }
                                val childConstraintsBase = constraints.copy(minWidth = 0)
                                val placeables = measurables.mapIndexed { index, measurable ->
                                    val targetWidth = targetWidthsPx[index]
                                    measurable.measure(
                                        childConstraintsBase.copy(
                                            minWidth = targetWidth,
                                            maxWidth = targetWidth,
                                        ),
                                    )
                                }
                                val totalWidth = (
                                    placeables.sumOf { it.width } +
                                        spacingPx * (placeables.size - 1).coerceAtLeast(0)
                                    ).coerceIn(constraints.minWidth, constraints.maxWidth)
                                val maxHeight = placeables.maxOf { it.height }
                                    .coerceIn(constraints.minHeight, constraints.maxHeight)
                                layout(totalWidth, maxHeight) {
                                    var x = 0
                                    placeables.forEach { placeable ->
                                        val y = Alignment.CenterVertically.align(placeable.height, maxHeight)
                                        placeable.placeRelative(x, y)
                                        x += placeable.width + spacingPx
                                    }
                                }
                            }
                        }
                        Layout(
                            content = { renderSegments(null) },
                            modifier = rowModifier,
                            measurePolicy = fitOrScrollMeasurePolicy,
                        )
                    } else {
                        Row(
                            modifier = rowModifier,
                            horizontalArrangement = Arrangement.spacedBy(itemSpacing),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            renderSegments(this)
                        }
                    }
                }
                if (useFrostedGlass) {
                    CompositionLocalProvider(LocalFrostedBackdropHost provides true) {
                        barContent()
                    }
                } else {
                    barContent()
                }
            }
        }
    }
}

@Composable
fun ThemedSegmentedSubViewBar(
    entries: List<SubViewEntry>,
    selectedId: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
    hideOnLcars: Boolean = false,
    scrollable: Boolean = entries.size > 3,
    compact: Boolean = false,
    rowTestTag: String? = null,
    enabledProvider: (SubViewEntry) -> Boolean = { true },
    labelProvider: @Composable (SubViewEntry) -> String = { entry ->
        entry.labelRes?.let { stringResource(it) } ?: entry.label
    },
    badgeCountProvider: (SubViewEntry) -> Int = { 0 },
    badgeTagProvider: (SubViewEntry) -> String? = { null },
    testTagProvider: (SubViewEntry) -> String = { "subview_tab_${it.id}" },
    trailingContent: (@Composable RowScope.() -> Unit)? = null,
) {
    if (entries.isEmpty()) return
    val isHostedByLcarsRail = LocalLcarsRailHostedSubViewKey.current != null
    if (hideOnLcars && isHostedByLcarsRail) return
    // labelProvider runs inside the frosted-host scope the selector will
    // render in, so labels composed there observe
    // LocalFrostedBackdropHost=true on frosted fill packs. The selector
    // itself is nested back under the caller's host value so it still
    // applies its own liquid-glass container instead of treating itself as
    // nested. Options and selector share this provider scope: snapshot
    // reads in enabledProvider/labelProvider (e.g. a caller-side `locked`
    // state) subscribe this scope, so the selector recomposes with fresh
    // options when they change (assigning a var inside a provider lambda
    // with the selector outside it left stale enabled state).
    val look = LocalLinkpointLook.current
    val glassEnabled = LocalGlassEffectsEnabled.current
    val inFrostedHost = LocalFrostedBackdropHost.current
    val labelFrostedHost = inFrostedHost || (
        look.navChrome != NavChrome.PIP_BOY &&
            look.look.seg == SegStyle.FILL &&
            look.surfaceTreatment == SurfaceTreatment.FROSTED &&
            glassEnabled
        )
    CompositionLocalProvider(LocalFrostedBackdropHost provides labelFrostedHost) {
        val options = entries.map { entry ->
            ThemedSegmentedOption(
                value = entry.id,
                label = labelProvider(entry),
                enabled = enabledProvider(entry),
                testTag = testTagProvider(entry),
                badgeCount = badgeCountProvider(entry),
                badgeTag = badgeTagProvider(entry),
            )
        }
        CompositionLocalProvider(LocalFrostedBackdropHost provides inFrostedHost) {
            if (trailingContent == null) {
                ThemedSegmentedSelector(
                    options = options,
                    selectedValue = selectedId,
                    onSelect = onSelect,
                    modifier = modifier,
                    role = Role.Tab,
                    fillMaxWidth = true,
                    scrollable = scrollable,
                    compact = compact,
                    containerTestTag = "themed_segmented_subview_bar",
                    rowTestTag = rowTestTag,
                )
            } else {
                val drawsOuterBottomHairline =
                    look.navChrome != NavChrome.PIP_BOY && look.look.seg == SegStyle.TEXT
                val outerBottomHairlineColor = if (drawsOuterBottomHairline) {
                    look.headerDividerColor.copy(alpha = look.segmentedDividerAlpha)
                } else {
                    null
                }
                val outerBottomHairlineWidth = resolveSegmentedTextHairlineWidth(look)
                val outerHairlineHorizontalInset = if (compact) 0.dp else look.densityTokens.listSpacing
                Row(
                    modifier = modifier
                        .fillMaxWidth()
                        .then(
                            if (outerBottomHairlineColor != null) {
                                Modifier.drawBehind {
                                    val strokePx = outerBottomHairlineWidth.toPx()
                                    val insetPx = outerHairlineHorizontalInset.toPx()
                                    val ruleWidth = (size.width - insetPx * 2f).coerceAtLeast(0f)
                                    drawRect(
                                        color = outerBottomHairlineColor,
                                        topLeft = Offset(insetPx, size.height - strokePx),
                                        size = Size(ruleWidth, strokePx),
                                    )
                                }
                            } else {
                                Modifier
                            },
                        )
                        .testTag("themed_segmented_subview_bar"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ThemedSegmentedSelector(
                        options = options,
                        selectedValue = selectedId,
                        onSelect = onSelect,
                        modifier = Modifier
                            .weight(1f)
                            .then(
                                if (drawsOuterBottomHairline) {
                                    Modifier.align(Alignment.Bottom)
                                } else {
                                    Modifier
                                },
                            ),
                        role = Role.Tab,
                        fillMaxWidth = true,
                        scrollable = scrollable,
                        compact = compact,
                        containerTestTag = null,
                        rowTestTag = rowTestTag,
                        drawBottomHairline = !drawsOuterBottomHairline,
                    )
                    Row(
                        modifier = Modifier
                            .padding(end = look.densityTokens.listSpacing)
                            .testTag("themed_segmented_subview_bar_trailing"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing / 2),
                        content = trailingContent,
                    )
                }
            }
        }
    }
}

fun resolveMacAquaSegmentedTabGel(
    containerColor: Color,
    contentColor: Color,
    primary: Color,
    scrim: Color,
    onSurface: Color,
    specularHighlight: Color,
    policy: MacAquaAccessibilityPolicy,
    enabled: Boolean = true,
    surface: Color = Color.Unspecified,
): MacAquaGelStyle {
    val resolved = resolveMacAquaGelStyle(
        containerColor = containerColor.copy(alpha = 1f),
        primary = primary,
        scrim = scrim,
        specularHighlight = specularHighlight,
        foreground = contentColor,
        alternateForeground = onSurface,
        minContrastRatio = policy.textFloor,
        cornerRadius = 999.dp,
        allowSpecular = policy.allowGelSpecular,
    )
    if (enabled) return resolved
    val disabledAlpha = if (policy.highContrast) {
        ThemedControlStateTokens.HIGH_CONTRAST_DISABLED_ALPHA
    } else {
        ThemedControlStateTokens.DISABLED_ALPHA
    }
    val disabledFloor = policy.chromeFloor
    val blendTarget = if (surface != Color.Unspecified) {
        surface.copy(alpha = 1f)
    } else if (ColorContrast.relativeLuminance(resolved.base) > 0.5) {
        ColorContrast.NEUTRAL_LIGHT
    } else {
        ColorContrast.NEUTRAL_DARK
    }
    val disabledBase = ColorContrast.blend(
        blendTarget,
        resolved.base.copy(alpha = 1f),
        disabledAlpha,
    )
    return resolveMacAquaGelStyle(
        containerColor = disabledBase,
        primary = primary,
        scrim = scrim,
        specularHighlight = specularHighlight.copy(alpha = specularHighlight.alpha * 0.55f),
        foreground = ColorContrast.blend(
            resolved.contentColor ?: onSurface,
            disabledBase,
            0.32f,
        ),
        alternateForeground = onSurface,
        minContrastRatio = disabledFloor,
        cornerRadius = 999.dp,
        allowSpecular = policy.allowGelSpecular,
    )
}

data class HairlineChipTabTokens(
    val containerColor: Color,
    val contentColor: Color,
    val underlineColor: Color?,
    val shape: Shape,
    val underlineWidth: Dp = 2.dp,
)

fun resolveHairlineChipTabTokens(
    selected: Boolean?,
    enabled: Boolean,
    look: ResolvedLook,
    colorScheme: ColorScheme,
    highContrast: Boolean = false,
    stateTokens: ThemedControlStateTokens = ThemedControlStateTokens.resolve(
        look = look,
        colorScheme = colorScheme,
        highContrast = highContrast,
    ),
    accent: Color? = null,
): HairlineChipTabTokens {
    val effectiveHighContrast = highContrast || look.highContrast
    val effectiveLook = if (effectiveHighContrast == look.highContrast) {
        look
    } else {
        look.copy(highContrast = true)
    }
    val contentColor = when {
        !enabled -> stateTokens.buttonTextDisabledContentColor
        selected == true -> look.segActiveContent
        selected == false -> look.segInactiveContent
        else -> look.chipInactiveContent
    }
    val underlineColor = when {
        selected == true && enabled -> accent ?: look.chipActiveContainer
        selected == true && !enabled -> stateTokens.buttonOutlinedDisabledBorderColor
        else -> null
    }
    return HairlineChipTabTokens(
        containerColor = Color.Transparent,
        contentColor = contentColor,
        underlineColor = underlineColor,
        shape = RectangleShape,
        underlineWidth = resolveSegmentedTextActiveUnderlineWidth(effectiveLook),
    )
}

/**
 * Draws the bottom hairline indicator for a hairline chip/tab using [tokens]'s
 * [HairlineChipTabTokens.underlineColor] and [HairlineChipTabTokens.underlineWidth].
 */
fun Modifier.hairlineChipTabUnderline(tokens: HairlineChipTabTokens): Modifier {
    val ruleColor = tokens.underlineColor ?: return this
    if (tokens.underlineWidth <= 0.dp) return this
    return drawBehind {
        val barPx = tokens.underlineWidth.toPx()
        if (barPx > 0f) {
            drawRect(
                color = ruleColor,
                topLeft = Offset(0f, size.height - barPx),
                size = Size(size.width, barPx),
            )
        }
    }
}

@Composable
fun ThemedHairlineChipTab(
    onClick: () -> Unit,
    label: @Composable () -> Unit,
    modifier: Modifier,
    selected: Boolean?,
    enabled: Boolean,
    playInteractionSound: Boolean,
    leadingIcon: (@Composable () -> Unit)?,
    interactionSource: MutableInteractionSource,
    tokens: HairlineChipTabTokens,
    minTouchTarget: Dp,
    horizontalPadding: Dp,
    verticalPadding: Dp,
    trailingContent: (@Composable RowScope.() -> Unit)? = null,
    sound: UiInteractionSound? = if (selected != null) UiInteractionSound.SELECTION_TICK else UiInteractionSound.BUTTON_TAP,
    suppressSoundWhenSelected: Boolean = false,
    semanticsModifier: Modifier = Modifier,
    checked: Boolean? = null,
    role: Role? = null,
    onClickLabel: String? = null,
) {
    val look = LocalLinkpointLook.current
    val indication = LocalIndication.current
    val drawInteractiveBorder = shouldDrawInteractiveBorderForTabStyle(
        segStyle = look.look.seg,
        isRetroBevel = look.usesRetroBevelChrome(),
        isSkeuomorphBevel = look.usesSkeuomorphTactileBevel(),
    )
    val isActive = checked ?: (selected == true)
    val interactionModifier = when {
        checked != null -> {
            val resolvedToggleRole = if (role == null || role == Role.Button) Role.Checkbox else role
            Modifier.audioToggleable(
                value = checked,
                interactionSource = interactionSource,
                indication = indication,
                enabled = enabled,
                role = resolvedToggleRole,
                onClickLabel = onClickLabel,
                sound = if (playInteractionSound) {
                    { nextValue ->
                        if (nextValue) UiInteractionSound.TOGGLE_ON else UiInteractionSound.TOGGLE_OFF
                    }
                } else {
                    { null }
                },
                hapticEffect = { HapticEffect.SELECTION_TICK },
                onValueChange = { onClick() },
            )
        }

        selected != null || role == Role.Tab || role == Role.RadioButton -> {
            Modifier.audioSelectable(
                selected = selected == true,
                interactionSource = interactionSource,
                indication = indication,
                enabled = enabled,
                role = role ?: Role.Tab,
                onClickLabel = onClickLabel,
                sound = if (playInteractionSound) sound else null,
                suppressWhenSelected = suppressSoundWhenSelected,
                hapticEffect = HapticEffect.SELECTION_TICK,
                onClick = onClick,
            )
        }

        else -> {
            Modifier.audioClickable(
                interactionSource = interactionSource,
                indication = indication,
                enabled = enabled,
                onClickLabel = onClickLabel,
                role = role ?: Role.Button,
                sound = if (playInteractionSound) sound else null,
                hapticEffect = HapticEffect.CHIP_TAP,
                onClick = onClick,
            )
        }
    }
    val baseStyle = MaterialTheme.typography.labelLarge
    val labelStyle = baseStyle.copy(
        fontWeight = if (isActive) FontWeight.Bold else FontWeight.Medium,
    )

    CompositionLocalProvider(LocalFocusRingShape provides tokens.shape) {
        Box(
            modifier = modifier
                .then(semanticsModifier)
                .linkpointBringIntoViewOnFocus(enabled = LocalInsideHorizontalScrollStrip.current)
                .minimumInteractiveComponentSize()
                .defaultMinSize(minHeight = minTouchTarget)
                .linkpointFocusRingIndicator(interactionSource, shape = tokens.shape)
                .clip(tokens.shape)
                .background(tokens.containerColor)
                .hairlineChipTabUnderline(tokens)
                .themedInteractiveState(
                    interactionSource = interactionSource,
                    enabled = enabled,
                    shape = tokens.shape,
                    drawBorder = drawInteractiveBorder,
                )
                .then(interactionModifier)
                .padding(horizontal = horizontalPadding, vertical = verticalPadding),
            contentAlignment = Alignment.Center,
        ) {
            CompositionLocalProvider(
                LocalContentColor provides tokens.contentColor,
                LocalTextStyle provides labelStyle,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                ) {
                    leadingIcon?.invoke()
                    label()
                    trailingContent?.invoke(this)
                }
            }
        }
    }
}
