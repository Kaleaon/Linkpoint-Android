package app.linkpoint.viewer.ui

import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import app.linkpoint.viewer.data.ClockDisplayMode
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.theme.DensityProfile
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.ResolvedDensityTokens
import app.linkpoint.viewer.theme.clampMetadataFontSize
import app.linkpoint.viewer.theme.clampMetadataLineHeight
import app.linkpoint.viewer.theme.effectiveFontScale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor

const val WORLD_CHAT_BAR_BASE_NON_COMPACT_BUTTON_COUNT: Int = 6
const val WORLD_CHAT_BAR_DEFAULT_NON_COMPACT_BUTTON_COUNT: Int = 7
val WORLD_CHAT_BAR_OUTER_HORIZONTAL_PADDING: Dp = 4.dp
val WORLD_CHAT_BAR_INPUT_ROW_HORIZONTAL_PADDING: Dp = 4.dp
val WORLD_CHAT_BAR_ESTIMATED_CHANNEL_BADGE_BASE_WIDTH: Dp = 44.dp
val WORLD_CHAT_BAR_COMMAND_PROMPT_ESTIMATED_WIDTH: Dp = 16.dp
val WORLD_CHAT_BAR_RETRO_INPUT_WELL_CHROME_WIDTH: Dp = 12.dp

/**
 * Returns the number of interactive buttons rendered directly in the non-compact single-row
 * [WorldChatBar] layout (6 base buttons: history, range, emoji, translate, roleplay, send; plus optional
 * voice dictation and sent-history recall triggers).
 */
fun computeNonCompactChatBarButtonCount(
    speechRecognitionAvailable: Boolean,
    showHistoryRecallTrigger: Boolean,
): Int = WORLD_CHAT_BAR_BASE_NON_COMPACT_BUTTON_COUNT +
    (if (speechRecognitionAvailable) 1 else 0) +
    (if (showHistoryRecallTrigger) 1 else 0)

/**
 * Computes the minimum container width required for the non-compact single-row [WorldChatBar]
 * layout to preserve at least [minInputWidth] (`160.dp`) for the text input after reserving
 * space for [buttonCount] scaled buttons, outer/input-row padding, inter-item spacing, and
 * inline input chrome (channel badge, optional command-prompt prefix, and retro input well).
 */
fun computeNonCompactChatBarMinWidthDp(
    targetSize: Dp,
    buttonCount: Int = WORLD_CHAT_BAR_DEFAULT_NON_COMPACT_BUTTON_COUNT,
    rangeButtonWidth: Dp = targetSize,
    outerHorizontalPadding: Dp = WORLD_CHAT_BAR_OUTER_HORIZONTAL_PADDING,
    itemSpacing: Dp = LookResolver.densityTokensFor(DensityProfile.STANDARD).microSpacing,
    inputRowHorizontalPadding: Dp = WORLD_CHAT_BAR_INPUT_ROW_HORIZONTAL_PADDING,
    inlineChromeWidth: Dp = 0.dp,
    minInputWidth: Dp = COMPACT_CHAT_BAR_MIN_INPUT_WIDTH,
    layoutDensity: Float? = null,
): Dp {
    // Unspecified/NaN measurements must not poison the budget: NaN comparisons
    // are always false, so a NaN target or chrome width would pass coerceAtLeast
    // untouched, turn the required width NaN, and silently disable the compact
    // fallback that protects the input. Fall back to the declared defaults
    // instead; +infinity stays, since it correctly forces compact mode.
    val resolvedTarget = (if (targetSize.isSpecified) targetSize else HUD_MIN_TOUCH_TARGET)
        .coerceAtLeast(HUD_MIN_TOUCH_TARGET)
    val resolvedButtonCount = buttonCount.coerceAtLeast(1)
    val resolvedRangeWidth = (if (rangeButtonWidth.isSpecified) rangeButtonWidth else resolvedTarget)
        .coerceAtLeast(resolvedTarget)
    val resolvedOuterPadding = (if (outerHorizontalPadding.isSpecified) outerHorizontalPadding else 0.dp)
        .coerceAtLeast(0.dp)
    val resolvedItemSpacing = (if (itemSpacing.isSpecified) itemSpacing else 0.dp)
        .coerceAtLeast(0.dp)
    val resolvedInputRowPadding = (if (inputRowHorizontalPadding.isSpecified) inputRowHorizontalPadding else 0.dp)
        .coerceAtLeast(0.dp)
    val resolvedInlineChrome = (if (inlineChromeWidth.isSpecified) inlineChromeWidth else 0.dp)
        .coerceAtLeast(0.dp)
    val resolvedMinInput = (if (minInputWidth.isSpecified) minInputWidth else COMPACT_CHAT_BAR_MIN_INPUT_WIDTH)
        .coerceAtLeast(0.dp)

    // Compose rounds each child, gap and padding edge independently to actual pixels.
    // Add them in pixels instead of comparing an idealized dp sum near the cutoff.
    val safeDensity = layoutDensity?.takeIf { it.isFinite() && it > 0f }
    if (safeDensity != null) {
        // Keep the existing infinity sentinel and avoid Int overflow for unusually large widths.
        fun px(value: Dp): Double = floor((value.value * safeDensity).toDouble() + 0.5)
        val targetPixels = px(resolvedTarget)
        val buttonPixels = if (resolvedButtonCount > 1) targetPixels * (resolvedButtonCount - 1) else 0.0
        val requiredPixels = px(resolvedOuterPadding) * 2 +
            buttonPixels + px(resolvedRangeWidth) +
            px(resolvedItemSpacing) * resolvedButtonCount +
            px(resolvedInputRowPadding) * 2 + px(resolvedInlineChrome) +
            ceil(resolvedMinInput.value.toDouble() * safeDensity)
        return (requiredPixels / safeDensity).toFloat().dp
    }

    val buttonsWidth = if (resolvedButtonCount > 1) {
        (resolvedTarget * (resolvedButtonCount - 1)) + resolvedRangeWidth
    } else {
        resolvedRangeWidth
    }
    val gapsWidth = resolvedItemSpacing * resolvedButtonCount
    return (resolvedOuterPadding * 2) +
        buttonsWidth +
        gapsWidth +
        (resolvedInputRowPadding * 2) +
        resolvedInlineChrome +
        resolvedMinInput
}

/**
 * Computes the remaining width available for the text input inside the non-compact single-row
 * [WorldChatBar] layout for a given [availableWidth].
 */
fun computeNonCompactChatBarRemainingInputWidthDp(
    availableWidth: Dp,
    targetSize: Dp,
    buttonCount: Int = WORLD_CHAT_BAR_DEFAULT_NON_COMPACT_BUTTON_COUNT,
    rangeButtonWidth: Dp = targetSize,
    outerHorizontalPadding: Dp = WORLD_CHAT_BAR_OUTER_HORIZONTAL_PADDING,
    itemSpacing: Dp = LookResolver.densityTokensFor(DensityProfile.STANDARD).microSpacing,
    inputRowHorizontalPadding: Dp = WORLD_CHAT_BAR_INPUT_ROW_HORIZONTAL_PADDING,
    inlineChromeWidth: Dp = 0.dp,
    layoutDensity: Float? = null,
): Dp {
    val nonInputWidth = computeNonCompactChatBarMinWidthDp(
        targetSize = targetSize,
        buttonCount = buttonCount,
        rangeButtonWidth = rangeButtonWidth,
        outerHorizontalPadding = outerHorizontalPadding,
        itemSpacing = itemSpacing,
        inputRowHorizontalPadding = inputRowHorizontalPadding,
        inlineChromeWidth = inlineChromeWidth,
        minInputWidth = 0.dp,
        layoutDensity = layoutDensity,
    )
    return (availableWidth - nonInputWidth).coerceAtLeast(0.dp)
}

/**
 * Returns `true` when [availableWidth] is too narrow for the non-compact single-row [WorldChatBar]
 * layout to leave at least [minInputWidth] (`160.dp`) for text entry (or falls below the baseline
 * [HUD_COMPACT_CHAT_BAR_MAX_WIDTH] floor), requiring compact mode fallback.
 */
fun shouldUseCompactChatBarForWidthBudget(
    availableWidth: Dp,
    targetSize: Dp,
    buttonCount: Int = WORLD_CHAT_BAR_DEFAULT_NON_COMPACT_BUTTON_COUNT,
    rangeButtonWidth: Dp = targetSize,
    outerHorizontalPadding: Dp = WORLD_CHAT_BAR_OUTER_HORIZONTAL_PADDING,
    itemSpacing: Dp = LookResolver.densityTokensFor(DensityProfile.STANDARD).microSpacing,
    inputRowHorizontalPadding: Dp = WORLD_CHAT_BAR_INPUT_ROW_HORIZONTAL_PADDING,
    inlineChromeWidth: Dp = 0.dp,
    minInputWidth: Dp = COMPACT_CHAT_BAR_MIN_INPUT_WIDTH,
    layoutDensity: Float? = null,
): Boolean {
    // Unknown (unspecified/NaN) or non-positive width never forces compact:
    // the caller has not measured the container yet.
    if (!availableWidth.isSpecified || availableWidth <= 0.dp) return false
    val requiredMinWidth = maxOf(
        HUD_COMPACT_CHAT_BAR_MAX_WIDTH,
        computeNonCompactChatBarMinWidthDp(
            targetSize = targetSize,
            buttonCount = buttonCount,
            rangeButtonWidth = rangeButtonWidth,
            outerHorizontalPadding = outerHorizontalPadding,
            itemSpacing = itemSpacing,
            inputRowHorizontalPadding = inputRowHorizontalPadding,
            inlineChromeWidth = inlineChromeWidth,
            minInputWidth = minInputWidth,
            layoutDensity = layoutDensity,
        ),
    )
    return availableWidth < requiredMinWidth
}

/**
 * Computes the scale-aware compact-mode width threshold for [WorldViewportAndOverlayHost] so
 * enlarging [chatBarScale] (up to `1.40x`) or increasing font scale/density never lets the
 * single-row non-compact layout crush the chat input below [minInputWidth] (`160.dp`).
 */
fun computeScaledChatBarCompactThresholdDp(
    chatBarScale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
    densityTokens: ResolvedDensityTokens = LookResolver.densityTokensFor(DensityProfile.STANDARD),
    isCommandPromptChrome: Boolean = false,
    hasRetroInputWell: Boolean = false,
    fontScale: Float = 1f,
    buttonCount: Int = WORLD_CHAT_BAR_DEFAULT_NON_COMPACT_BUTTON_COUNT,
    minInputWidth: Dp = COMPACT_CHAT_BAR_MIN_INPUT_WIDTH,
    layoutDensity: Float? = null,
): Dp {
    val safeFontScale = fontScale.takeIf { it.isFinite() }?.coerceAtLeast(0.5f) ?: 1f
    val targetSize = computeScaledTouchTargetDp(scale = chatBarScale)
    val channelBadgeChrome = (WORLD_CHAT_BAR_ESTIMATED_CHANNEL_BADGE_BASE_WIDTH.value * safeFontScale).dp +
        densityTokens.compactSpacing
    val commandPromptChrome = if (isCommandPromptChrome) {
        (WORLD_CHAT_BAR_COMMAND_PROMPT_ESTIMATED_WIDTH.value * safeFontScale).dp +
            densityTokens.compactSpacing
    } else {
        0.dp
    }
    val retroInputChrome = if (hasRetroInputWell) WORLD_CHAT_BAR_RETRO_INPUT_WELL_CHROME_WIDTH else 0.dp
    val fontScaleSafetyBump = if (safeFontScale > 1.25f) ((safeFontScale - 1f) * 60f).dp else 0.dp
    val budgetMinWidth = computeNonCompactChatBarMinWidthDp(
        targetSize = targetSize,
        buttonCount = buttonCount,
        outerHorizontalPadding = WORLD_CHAT_BAR_OUTER_HORIZONTAL_PADDING,
        itemSpacing = densityTokens.microSpacing,
        inputRowHorizontalPadding = WORLD_CHAT_BAR_INPUT_ROW_HORIZONTAL_PADDING,
        inlineChromeWidth = channelBadgeChrome + commandPromptChrome + retroInputChrome + fontScaleSafetyBump,
        minInputWidth = minInputWidth,
        layoutDensity = layoutDensity,
    )
    return maxOf(HUD_COMPACT_CHAT_BAR_MAX_WIDTH, budgetMinWidth)
}

/**
 * Computes the scaled width ceiling for performance and lag overlays so [perfOverlayScale]
 * values above `1.0x` (up to `1.40x`) are not discarded by the base [HUD_PERF_OVERLAY_MAX_WIDTH]
 * constant.
 */
fun computePerfOverlayMaxWidthCeiling(
    perfOverlayScale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
): Dp {
    val clampedScale = HudOverlayLayoutSettings.clampClusterScale(perfOverlayScale)
    return (HUD_PERF_OVERLAY_MAX_WIDTH.value * clampedScale).dp
}

/**
 * Scales typography proportionally for 2D HUD overlays while respecting the clamped cluster scale
 * range (`0.75f..1.40f`) and optional pack [minMetadataDp] legibility floor.
 */
fun TextStyle.scaledForHudOverlay(
    scale: Float,
    minMetadataDp: Int = 0,
): TextStyle {
    val clampedScale = HudOverlayLayoutSettings.clampClusterScale(scale)
    val scaleChanged = abs(clampedScale - HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE) >= 1e-3f
    val scaledFontSize = if (scaleChanged && fontSize.isSpecified) fontSize * clampedScale else fontSize
    val scaledLineHeight = if (scaleChanged && lineHeight.isSpecified) lineHeight * clampedScale else lineHeight
    val finalFontSize = clampMetadataFontSize(scaledFontSize, minMetadataDp)
    val finalLineHeight = clampMetadataLineHeight(scaledFontSize, scaledLineHeight, minMetadataDp)
    if (finalFontSize == fontSize && finalLineHeight == lineHeight) {
        return this
    }
    return copy(
        fontSize = finalFontSize,
        lineHeight = finalLineHeight,
    )
}

/**
 * Shared scaling tokens for secondary 2D HUD overlays so touch targets, icons, and typography
 * scale proportionally from one clamped cluster scale while enforcing [HUD_MIN_TOUCH_TARGET].
 */
data class SecondaryHudOverlayScaleTokens(
    val clampedScale: Float,
    val touchTargetMinSize: Dp,
    val iconSize: Dp,
    val minMetadataDp: Int = 0,
) {
    /** Scales [style] proportionally using [clampedScale] and [minMetadataDp]. */
    fun scaleTextStyle(style: TextStyle): TextStyle = style.scaledForHudOverlay(
        scale = clampedScale,
        minMetadataDp = minMetadataDp,
    )

    /** Scales a base icon dimension [baseIconSize] proportionally using [clampedScale]. */
    fun scaledIconSize(baseIconSize: Dp): Dp = (baseIconSize.value * clampedScale).dp
}

/**
 * Computes [SecondaryHudOverlayScaleTokens] from a raw HUD cluster [scale], clamping to the
 * supported range (`0.75f..1.40f`), preserving the `48.dp` minimum touch-target floor, and
 * scaling [baseIconSize] proportionally.
 */
fun computeSecondaryHudOverlayScaleTokens(
    scale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
    baseTouchTarget: Dp = HUD_MIN_TOUCH_TARGET,
    baseIconSize: Dp = 16.dp,
    minMetadataDp: Int = 0,
): SecondaryHudOverlayScaleTokens {
    val clampedScale = HudOverlayLayoutSettings.clampClusterScale(scale)
    return SecondaryHudOverlayScaleTokens(
        clampedScale = clampedScale,
        touchTargetMinSize = computeScaledTouchTargetDp(scale = clampedScale, baseDp = baseTouchTarget),
        iconSize = (baseIconSize.value * clampedScale).dp,
        minMetadataDp = minMetadataDp,
    )
}

const val HUD_CHIP_ICON_ONLY_SIZE_DP: Float = 20f
const val HUD_CHIP_ACTIVE_CONFIRMATION_ICON_SIZE_DP: Float = 14f
const val HUD_CHIP_WINAMP_LED_SIZE_DP: Float = 6f

/**
 * Shared scale-aware tokens for [ThemedHudChip] and sibling primary HUD cluster controls so icons,
 * labels, internal padding, icon-to-label gap, and visible pill height scale proportionally across
 * `0.75x..1.40x` while preserving the `48.dp` minimum touch-target floor on the outer interactive
 * container.
 */
data class HudChipScaleTokens(
    val clampedScale: Float,
    val labeledIconSize: Dp,
    val iconOnlySize: Dp,
    val activeConfirmationIconSize: Dp,
    val winampLedSize: Dp,
    val visualPillMinHeight: Dp,
    val touchTargetMinSize: Dp,
    val horizontalPadding: Dp,
    val verticalPadding: Dp,
    val iconGap: Dp,
    val minMetadataDp: Int = 0,
) {
    /** Scales [style] proportionally using [clampedScale] and [minMetadataDp]. */
    fun scaleTextStyle(style: TextStyle): TextStyle = style.scaledForHudOverlay(
        scale = clampedScale,
        minMetadataDp = minMetadataDp,
    )
}

/**
 * Computes [HudChipScaleTokens] from a raw HUD cluster [scale] and [densityTokens], clamping to
 * the supported range (`0.75f..1.40f`), preserving the `48.dp` touch-target floor, and scaling
 * visual pill height, icon sizes, padding, and icon gap proportionally.
 */
fun computeHudChipScaleTokens(
    scale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
    densityTokens: ResolvedDensityTokens = LookResolver.densityTokensFor(DensityProfile.STANDARD),
    minMetadataDp: Int = 0,
): HudChipScaleTokens {
    val clampedScale = HudOverlayLayoutSettings.clampClusterScale(scale)
    return HudChipScaleTokens(
        clampedScale = clampedScale,
        labeledIconSize = (HUD_CHIP_ICON_SIZE_DP * clampedScale).dp,
        iconOnlySize = (HUD_CHIP_ICON_ONLY_SIZE_DP * clampedScale).dp,
        activeConfirmationIconSize = (HUD_CHIP_ACTIVE_CONFIRMATION_ICON_SIZE_DP * clampedScale).dp,
        winampLedSize = (HUD_CHIP_WINAMP_LED_SIZE_DP * clampedScale).dp,
        visualPillMinHeight = (HUD_MIN_TOUCH_TARGET.value * clampedScale).dp,
        touchTargetMinSize = computeScaledTouchTargetDp(scale = clampedScale),
        horizontalPadding = (densityTokens.hudChipHorizontalPadding.value * clampedScale).dp,
        verticalPadding = (densityTokens.menuItemVerticalPadding.value * clampedScale).dp,
        iconGap = (densityTokens.hudChipIconGap.value * clampedScale).dp,
        minMetadataDp = minMetadataDp,
    )
}

/**
 * Computes the available width inside Slot 1 (Top-Start) so overlays such as
 * [WorldPerformanceMonitorOverlay] respect [perfOverlayScale] while never colliding with
 * Slot 2 (Top-End) even when [McpHudKillSwitchChip] is visible on a 360dp phone.
 */
fun computeTopStartAvailableWidth(
    viewportWidthDp: Dp,
    topStartEndPadding: Dp,
    startPadding: Dp = 8.dp,
    perfOverlayScale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
): Dp {
    val viewportLimit = (viewportWidthDp - startPadding - topStartEndPadding)
        .coerceAtLeast(HUD_PERF_OVERLAY_MIN_WIDTH)
    val scaledCeiling = computePerfOverlayMaxWidthCeiling(perfOverlayScale)
        .coerceAtLeast(HUD_PERF_OVERLAY_MIN_WIDTH)
    val baseWidth = viewportLimit.coerceAtMost(HUD_PERF_OVERLAY_MAX_WIDTH)
    val clampedScale = HudOverlayLayoutSettings.clampClusterScale(perfOverlayScale)
    return (baseWidth.value * clampedScale).dp
        .coerceIn(HUD_PERF_OVERLAY_MIN_WIDTH, minOf(viewportLimit, scaledCeiling))
}

/**
 * Computes the maximum combined vertical height budget for performance and lag overlays, capping
 * at `45%` of [viewportHeightDp] or the remaining space above bottom HUD clusters while preserving
 * a safe [HUD_MIN_TOUCH_TARGET] floor.
 */
fun computePerfOverlayMaxHeightDp(
    viewportHeightDp: Dp,
    topOffsetDp: Dp,
    bottomClearanceDp: Dp,
    gutter: Dp = HUD_SLOT_VERTICAL_GUTTER,
): Dp {
    val viewportBudget = (viewportHeightDp.value * HUD_PERF_OVERLAY_MAX_HEIGHT_FRACTION).dp
    val remainingBudget = viewportHeightDp - topOffsetDp - bottomClearanceDp - gutter
    return minOf(viewportBudget, remainingBudget).coerceAtLeast(HUD_MIN_TOUCH_TARGET)
}

/**
 * Computes responsive chrome dimensions and header stacking flags for [WorldMinimapOverlay]
 * from [overlayWidthDp], [fontScale], [largeTypeEnabled], [densityTokens], and [isPanned].
 */
fun computeMinimapChromeMetrics(
    overlayWidthDp: Dp,
    fontScale: Float = 1f,
    largeTypeEnabled: Boolean = false,
    densityTokens: ResolvedDensityTokens = LookResolver.densityTokensFor(DensityProfile.STANDARD),
    isPanned: Boolean = false,
    topStripHeightDp: Dp = 0.dp,
): WorldMinimapChromeMetrics {
    val sanitizedFontScale = fontScale.takeIf { it.isFinite() }?.coerceAtLeast(1f) ?: 1f
    val sanitizedTopStripHeightDp = topStripHeightDp.takeIf { it.isSpecified }?.coerceAtLeast(0.dp) ?: 0.dp
    val baseLabelSmallLineHeightDp = if (largeTypeEnabled) {
        HUD_MINIMAP_LARGE_TYPE_LABEL_SMALL_LINE_HEIGHT_DP
    } else {
        HUD_MINIMAP_LABEL_SMALL_LINE_HEIGHT_DP
    }
    val labelSmallLineHeightDp = ceil(baseLabelSmallLineHeightDp * sanitizedFontScale).dp
    val outerVerticalPaddingDp = densityTokens.menuItemVerticalPadding * 2
    val gapDp = densityTokens.compactSpacing
    val headerStackGapDp = densityTokens.microSpacing

    val stackExpandedHeader = shouldStackMinimapHeader(
        containerWidthDp = overlayWidthDp,
        fontScale = sanitizedFontScale,
        buttonCount = 2,
        horizontalPaddingDp = outerVerticalPaddingDp,
        largeTypeEnabled = largeTypeEnabled,
    )
    val expandedHeaderHeightDp = if (stackExpandedHeader) {
        labelSmallLineHeightDp + headerStackGapDp + HUD_MIN_TOUCH_TARGET
    } else {
        maxOf(HUD_MIN_TOUCH_TARGET, labelSmallLineHeightDp)
    }

    val effectiveChipFontScale = effectiveFontScale(sanitizedFontScale, largeTypeEnabled).coerceAtLeast(1f)
    val sideBySideChipWidthDp = (overlayWidthDp - outerVerticalPaddingDp - gapDp) / 2f
    val minSideBySideChipWidthDp = maxOf(
        HUD_MIN_TOUCH_TARGET,
        densityTokens.hudChipHorizontalPadding * 2 +
            HUD_MINIMAP_BOTTOM_CHIP_ICON_SIZE_DP +
            densityTokens.hudChipIconGap +
            ceil(HUD_MINIMAP_BOTTOM_CHIP_SHORT_LABEL_WIDTH_DP * effectiveChipFontScale).dp,
    )
    val stackBottomControls = sideBySideChipWidthDp < minSideBySideChipWidthDp

    val bottomChipHeightDp = maxOf(HUD_MIN_TOUCH_TARGET, labelSmallLineHeightDp + outerVerticalPaddingDp)
    val pannedRecenterHeightDp = if (isPanned) {
        bottomChipHeightDp + gapDp
    } else {
        0.dp
    }
    val stackedBottomControlsHeightDp = if (stackBottomControls) {
        bottomChipHeightDp + gapDp
    } else {
        0.dp
    }
    val expandedChromeWithoutHintDp = sanitizedTopStripHeightDp +
        outerVerticalPaddingDp +
        expandedHeaderHeightDp +
        gapDp * 2 +
        pannedRecenterHeightDp +
        bottomChipHeightDp +
        stackedBottomControlsHeightDp
    val hintLineHeightWithGapDp = gapDp + labelSmallLineHeightDp
    val expandedChromeWithHintDp = expandedChromeWithoutHintDp + hintLineHeightWithGapDp

    val stackCollapsedHeader = shouldStackMinimapHeader(
        containerWidthDp = overlayWidthDp,
        fontScale = sanitizedFontScale,
        buttonCount = 1,
        horizontalPaddingDp = HUD_MINIMAP_COLLAPSED_PILL_HORIZONTAL_PADDING,
        largeTypeEnabled = largeTypeEnabled,
    )
    val collapsedPillHeightDp = if (stackCollapsedHeader) {
        HUD_MINIMAP_COLLAPSED_PILL_VERTICAL_PADDING * 2 +
            labelSmallLineHeightDp +
            headerStackGapDp +
            HUD_MIN_TOUCH_TARGET
    } else {
        maxOf(HUD_MINIMAP_COLLAPSED_PILL_HEIGHT, labelSmallLineHeightDp)
    }

    return WorldMinimapChromeMetrics(
        stackExpandedHeader = stackExpandedHeader,
        stackCollapsedHeader = stackCollapsedHeader,
        stackBottomControls = stackBottomControls,
        expandedHeaderHeightDp = expandedHeaderHeightDp,
        expandedChromeWithoutHintDp = expandedChromeWithoutHintDp,
        hintLineHeightWithGapDp = hintLineHeightWithGapDp,
        expandedChromeWithHintDp = expandedChromeWithHintDp,
        collapsedPillHeightDp = collapsedPillHeightDp,
    )
}

/**
 * Computes the 2D minimap size budget from viewport width, open vertical gap between
 * the minimap top clearance and the bottom HUD cluster, the user's [scale] multiplier,
 * typography scale ([fontScale], [largeTypeEnabled]), and [densityTokens].
 *
 * Uses [computeMinimapChromeMetrics] so stacked expanded headers, density padding/gaps,
 * panned recenter chip height, optional bottom hint line, and stacked collapsed pills
 * match the rendered [WorldMinimapOverlay].
 *
 * When vertical space is constrained, drops the non-essential bottom hint line first
 * (`showHintLine = false`) before shrinking the canvas toward [HUD_MINIMAP_MIN_CANVAS]
 * or collapsing to a pill.
 */
fun computeMinimapBudget(
    viewportWidthDp: Dp,
    availableHeightDp: Dp,
    scale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
    extraHorizontalInsetDp: Dp = 0.dp,
    isPanned: Boolean = false,
    fontScale: Float = 1f,
    largeTypeEnabled: Boolean = false,
    densityTokens: ResolvedDensityTokens = LookResolver.densityTokensFor(DensityProfile.STANDARD),
    topStripHeightDp: Dp = 0.dp,
    sideToolbarStartClearanceDp: Dp = 0.dp,
    sideToolbarEndClearanceDp: Dp = 0.dp,
): WorldMinimapBudget {
    val clampedScale = HudOverlayLayoutSettings.clampClusterScale(scale)
    val isCompactMinimap = viewportWidthDp < HUD_COMPACT_MINIMAP_MAX_WIDTH
    val baseWidth = if (isCompactMinimap) HUD_MINIMAP_COMPACT_WIDTH else HUD_MINIMAP_STANDARD_WIDTH
    val baseCanvas = if (isCompactMinimap) HUD_MINIMAP_COMPACT_CANVAS else HUD_MINIMAP_STANDARD_CANVAS
    val startInset = maxOf(10.dp + extraHorizontalInsetDp, sideToolbarStartClearanceDp)
    val endInset = maxOf(10.dp + extraHorizontalInsetDp, sideToolbarEndClearanceDp)
    val maxSafeWidth = minOf(
        (viewportWidthDp - startInset - endInset).coerceAtLeast(HUD_MINIMAP_MIN_WIDTH),
        (viewportWidthDp * 0.68f).coerceAtLeast(HUD_MINIMAP_MIN_WIDTH),
    )
    val width = (baseWidth.value * clampedScale).dp.coerceIn(HUD_MINIMAP_MIN_WIDTH, maxSafeWidth)
    val targetCanvas = (baseCanvas.value * clampedScale).dp.coerceIn(
        HUD_MINIMAP_MIN_CANVAS,
        (width - densityTokens.menuItemVerticalPadding * 2).coerceAtLeast(HUD_MINIMAP_MIN_CANVAS),
    )
    val chrome = computeMinimapChromeMetrics(
        overlayWidthDp = width,
        fontScale = fontScale,
        largeTypeEnabled = largeTypeEnabled,
        densityTokens = densityTokens,
        isPanned = isPanned,
        topStripHeightDp = topStripHeightDp,
    )
    if (availableHeightDp >= targetCanvas + chrome.expandedChromeWithHintDp) {
        return WorldMinimapBudget(
            widthDp = width,
            canvasSizeDp = targetCanvas,
            totalHeightDp = targetCanvas + chrome.expandedChromeWithHintDp,
            collapsedToPill = false,
            showHintLine = true,
        )
    }
    val minExpandedHeight = HUD_MINIMAP_MIN_CANVAS + chrome.expandedChromeWithoutHintDp
    if (availableHeightDp < minExpandedHeight) {
        return WorldMinimapBudget(
            widthDp = width,
            canvasSizeDp = 0.dp,
            totalHeightDp = chrome.collapsedPillHeightDp,
            collapsedToPill = true,
            showHintLine = false,
        )
    }
    val canvas = (availableHeightDp - chrome.expandedChromeWithoutHintDp).coerceIn(
        HUD_MINIMAP_MIN_CANVAS,
        targetCanvas,
    )
    return WorldMinimapBudget(
        widthDp = width,
        canvasSizeDp = canvas,
        totalHeightDp = canvas + chrome.expandedChromeWithoutHintDp,
        collapsedToPill = false,
        showHintLine = false,
    )
}

/**
 * Returns true when the top-start essentials bar must stay on a single horizontal scroll row
 * rather than wrapping into multiple rows.
 *
 * All non-tablet viewports (portrait and landscape phones), compact phones, scaled bars
 * (`topEssentialsScale > 1.0f`), narrow/short viewports, enlarged font scales, and tablet bars
 * whose modeled chip strip exceeds available top-start width stay single-row so the 3D viewport
 * center is never squeezed by multi-row chip wrapping. Wide tablet viewports (`isTabletViewport`)
 * with sufficient top-start width remain eligible for `ThemedFlowActionRow`.
 */
fun shouldUseSingleRowTopEssentials(
    viewportWidthDp: Dp,
    viewportHeightDp: Dp,
    isTabletViewport: Boolean,
    isCompactPhone: Boolean = viewportWidthDp < HUD_COMPACT_PHONE_MAX_WIDTH,
    topEssentialsScale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
    effectiveFontScale: Float = 1f,
    densityProfile: DensityProfile = DensityProfile.STANDARD,
    clockDisplayMode: ClockDisplayMode = ClockDisplayMode.LOCAL,
    availableTopStartWidthDp: Dp? = null,
    chipSpacingDp: Dp = computeScaledHudSpacingDp(baseSpacing = 6.dp, scale = topEssentialsScale),
): Boolean {
    if (!isTabletViewport ||
        isCompactPhone ||
        topEssentialsScale > HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE ||
        viewportWidthDp <= 360.dp ||
        viewportHeightDp < 520.dp ||
        effectiveFontScale >= 1.2f
    ) {
        return true
    }
    val effectiveAvailableWidthDp = availableTopStartWidthDp ?: run {
        val densityTokens = LookResolver.densityTokensFor(densityProfile)
        val insets = resolveTopEssentialsContainerInsets(densityTokens = densityTokens)
        computeTopStartAvailableWidth(
            viewportWidthDp = viewportWidthDp,
            topStartEndPadding = computeHudTopStartEndPadding(measuredTopEndWidth = HUD_MIN_TOP_END_WIDTH),
            startPadding = insets.startPadding,
        )
    }
    val modeledStripWidthDp = estimateDefaultTopEssentialsStripWidthDp(
        isTabletViewport = isTabletViewport,
        densityProfile = densityProfile,
        fontScale = effectiveFontScale,
        clockDisplayMode = clockDisplayMode,
        spacingDp = chipSpacingDp,
    )
    return modeledStripWidthDp > effectiveAvailableWidthDp
}
