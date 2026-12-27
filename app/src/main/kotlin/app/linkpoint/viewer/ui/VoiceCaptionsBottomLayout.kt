package app.linkpoint.viewer.ui

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import app.linkpoint.viewer.data.Hud2dClusterId
import app.linkpoint.viewer.data.HudOverlayLayoutSettings

internal val VOICE_CAPTIONS_DEFAULT_MAX_WIDTH: Dp = 420.dp
internal val VOICE_CAPTIONS_INLINE_MIN_WIDTH: Dp = 220.dp
internal val WORLD_CHAT_BAR_SLOT_BOTTOM_PADDING: Dp = 6.dp
internal val COMPACT_CHAT_BAR_MIN_INPUT_WIDTH: Dp = 160.dp

/**
 * Returns true when a short landscape viewport (`0 < viewportHeightDp < HUD_SHORT_VIEWPORT_MAX_HEIGHT`)
 * has enough horizontal room to place the centered bottom chat bar (and optional [minCenterLaneWidthDp]
 * such as active voice captions) inline between the left and right bottom clusters with at least
 * [horizontalGutter] (`8.dp`) clearance on both sides.
 */
internal fun canPlaceBottomClustersInlineWithChatBar(
    viewportWidthDp: Dp,
    viewportHeightDp: Dp,
    chatBarVisible: Boolean,
    chatBarWidthDp: Dp,
    leftClusterWidthDp: Dp,
    rightClusterWidthDp: Dp,
    startEdgePaddingDp: Dp,
    endEdgePaddingDp: Dp,
    horizontalGutter: Dp = HUD_SLOT_HORIZONTAL_GUTTER,
    minCenterLaneWidthDp: Dp = 0.dp,
): Boolean {
    if (!chatBarVisible) return false
    if (viewportHeightDp <= 0.dp || viewportHeightDp >= HUD_SHORT_VIEWPORT_MAX_HEIGHT) return false
    if (chatBarWidthDp <= 0.dp) return false
    val requiredCenterWidth = maxOf(chatBarWidthDp, minCenterLaneWidthDp.coerceAtLeast(0.dp))
    val chatLeft = ((viewportWidthDp - requiredCenterWidth) * 0.5f).coerceAtLeast(0.dp)
    val chatRight = (chatLeft + requiredCenterWidth).coerceAtMost(viewportWidthDp)
    val leftClusterRight = startEdgePaddingDp + leftClusterWidthDp
    val rightClusterLeft = viewportWidthDp - endEdgePaddingDp - rightClusterWidthDp
    return (chatLeft - leftClusterRight) >= horizontalGutter &&
        (rightClusterLeft - chatRight) >= horizontalGutter
}

/**
 * Returns `true` when compact [WorldChatBar] controls would squeeze the text input below
 * [minInputWidth] in a single horizontal row and must reflow into the two-row compact layout.
 */
internal fun shouldUseTwoRowCompactChatBarLayout(
    availableWidth: Dp,
    targetSize: Dp,
    stackedChipWidth: Dp,
    horizontalPadding: Dp = 2.dp,
    itemSpacing: Dp = 2.dp,
    minInputWidth: Dp = COMPACT_CHAT_BAR_MIN_INPUT_WIDTH,
    extraInputChromeWidth: Dp = 0.dp,
    layoutDensity: Float? = null,
): Boolean {
    if (!availableWidth.isSpecified || availableWidth <= 0.dp) return false
    val requiredWidth = computeNonCompactChatBarMinWidthDp(
        targetSize = targetSize,
        buttonCount = 3,
        rangeButtonWidth = stackedChipWidth,
        outerHorizontalPadding = horizontalPadding,
        itemSpacing = itemSpacing,
        inputRowHorizontalPadding = 0.dp,
        inlineChromeWidth = extraInputChromeWidth,
        minInputWidth = minInputWidth,
        layoutDensity = layoutDensity,
    )
    return availableWidth < requiredWidth
}

/**
 * Shared pure-Kotlin layout contract for default-slot [Hud2dClusterId.VOICE_CAPTIONS], consumed by
 * both `WorldOverlaySheetHost` (Compose placement/width) and [WorldHudSlotLayout.computeDefaultClusterBounds]
 * (2D HUD collision solver) so rendered captions and solver obstacle bounds stay in exact parity.
 */
internal data class VoiceCaptionsBottomLayout(
    val bottomPaddingDp: Dp,
    val maxWidthDp: Dp,
    val startPaddingDp: Dp = 8.dp,
    val endPaddingDp: Dp = 8.dp,
    val inlineBottomRow: Boolean = false,
)

/**
 * Computes the symmetric centered horizontal lane width available between inline left and right
 * bottom HUD clusters with [horizontalGutter] (`8.dp`) clearance on both sides.
 */
internal fun computeInlineBottomCenterLaneWidthDp(
    viewportWidthDp: Dp,
    leftClusterWidthDp: Dp,
    rightClusterWidthDp: Dp,
    startEdgePaddingDp: Dp,
    endEdgePaddingDp: Dp,
    horizontalGutter: Dp = HUD_SLOT_HORIZONTAL_GUTTER,
): Dp {
    if (viewportWidthDp <= 0.dp) return 0.dp
    val leftMargin = startEdgePaddingDp.coerceAtLeast(0.dp) +
        leftClusterWidthDp.coerceAtLeast(0.dp) +
        horizontalGutter.coerceAtLeast(0.dp)
    val rightMargin = endEdgePaddingDp.coerceAtLeast(0.dp) +
        rightClusterWidthDp.coerceAtLeast(0.dp) +
        horizontalGutter.coerceAtLeast(0.dp)
    return (viewportWidthDp - (maxOf(leftMargin, rightMargin) * 2)).coerceAtLeast(0.dp)
}

internal fun shouldEstimateTwoRowCompactChatBar(
    viewportWidthDp: Dp,
    chatBarMaxWidth: Dp,
    chatBarMinHeight: Dp,
    isCompactChatBar: Boolean,
    horizontalEdgePaddingDp: Dp,
    microSpacing: Dp = 2.dp,
): Boolean {
    if (!isCompactChatBar) return false
    val innerWidth = minOf(viewportWidthDp - (horizontalEdgePaddingDp * 2), chatBarMaxWidth).coerceAtLeast(0.dp)
    return shouldUseTwoRowCompactChatBarLayout(
        availableWidth = innerWidth,
        targetSize = chatBarMinHeight,
        stackedChipWidth = chatBarMinHeight.coerceAtLeast(HUD_MIN_TOUCH_TARGET),
        itemSpacing = microSpacing.coerceAtMost(2.dp),
    )
}

/**
 * Estimates the pre-measurement floor height of persistent `WorldChatBar` chrome so frame 0
 * (before `onSizeChanged` reports) avoids 1-frame overlap in single-row and two-row compact modes.
 */
internal fun estimatePersistentChatChromeFloorDp(
    chatBarMinHeight: Dp,
    useTwoRowCompactChatBar: Boolean,
    compactSpacing: Dp = 4.dp,
): Dp {
    val resolvedTarget = chatBarMinHeight.coerceAtLeast(HUD_MIN_TOUCH_TARGET)
    return if (useTwoRowCompactChatBar) {
        (resolvedTarget * 2) + 8.dp + compactSpacing.coerceAtLeast(0.dp)
    } else {
        resolvedTarget
    }
}

/**
 * Computes the default bottom padding and maximum width for [Hud2dClusterId.VOICE_CAPTIONS] from
 * shared bottom-stack geometry inputs.
 */
internal fun computeVoiceCaptionsBottomLayout(
    viewportWidthDp: Dp,
    showChatBarContent: Boolean,
    measuredChatChromeHeightDp: Dp,
    chatBarMinHeight: Dp,
    voiceCaptionsScale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
    inlineBottomRow: Boolean = false,
    leftClusterWidthDp: Dp = 0.dp,
    rightClusterWidthDp: Dp = 0.dp,
    startEdgePaddingDp: Dp = 12.dp,
    endEdgePaddingDp: Dp = 12.dp,
    horizontalEdgePaddingDp: Dp = 8.dp,
    extraHudPadBottom: Dp = 0.dp,
    estimateTwoRowCompactChatBar: Boolean = false,
    compactSpacing: Dp = 4.dp,
    verticalGutter: Dp = HUD_SLOT_VERTICAL_GUTTER,
    horizontalGutter: Dp = HUD_SLOT_HORIZONTAL_GUTTER,
): VoiceCaptionsBottomLayout {
    val clampedScale = HudOverlayLayoutSettings.clampClusterScale(voiceCaptionsScale)
    val scaledDefaultMaxWidth = VOICE_CAPTIONS_DEFAULT_MAX_WIDTH * clampedScale
    val safeExtraBottom = extraHudPadBottom.coerceAtLeast(0.dp)
    val safeHorizPad = horizontalEdgePaddingDp.coerceAtLeast(0.dp)
    val safeVerticalGutter = verticalGutter.coerceAtLeast(0.dp)
    val bottomPaddingDp = if (!showChatBarContent) {
        WORLD_CHAT_BAR_SLOT_BOTTOM_PADDING + safeExtraBottom
    } else {
        val resolvedTarget = chatBarMinHeight.coerceAtLeast(HUD_MIN_TOUCH_TARGET)
        val floorHeight = estimatePersistentChatChromeFloorDp(
            chatBarMinHeight = resolvedTarget,
            useTwoRowCompactChatBar = estimateTwoRowCompactChatBar,
            compactSpacing = compactSpacing,
        )
        val effectiveChatChromeHeight = if (measuredChatChromeHeightDp > 0.dp) {
            maxOf(measuredChatChromeHeightDp, resolvedTarget)
        } else {
            floorHeight
        }
        WORLD_CHAT_BAR_SLOT_BOTTOM_PADDING + safeExtraBottom + effectiveChatChromeHeight + safeVerticalGutter
    }
    val viewportAvailableWidth = (viewportWidthDp - (safeHorizPad * 2)).coerceAtLeast(0.dp)
    val maxWidthDp = if (inlineBottomRow) {
        val centerLaneWidth = computeInlineBottomCenterLaneWidthDp(
            viewportWidthDp = viewportWidthDp,
            leftClusterWidthDp = leftClusterWidthDp,
            rightClusterWidthDp = rightClusterWidthDp,
            startEdgePaddingDp = startEdgePaddingDp,
            endEdgePaddingDp = endEdgePaddingDp,
            horizontalGutter = horizontalGutter,
        )
        minOf(scaledDefaultMaxWidth, viewportAvailableWidth, centerLaneWidth).coerceAtLeast(0.dp)
    } else {
        minOf(scaledDefaultMaxWidth, viewportAvailableWidth).coerceAtLeast(0.dp)
    }
    return VoiceCaptionsBottomLayout(
        bottomPaddingDp = bottomPaddingDp,
        maxWidthDp = maxWidthDp,
        startPaddingDp = safeHorizPad,
        endPaddingDp = safeHorizPad,
        inlineBottomRow = inlineBottomRow,
    )
}

internal fun computeDefaultVoiceCaptionsClusterBounds(
    safeW: Float,
    safeH: Float,
    safeMinimapTop: Float,
    padH: Float,
    padBottom: Float,
    clusterWidthDp: Float,
    clusterHeightDp: Float,
    voiceCaptionsBottomLayout: VoiceCaptionsBottomLayout?,
): HudRect {
    val vcStartPad = voiceCaptionsBottomLayout?.startPaddingDp?.value?.takeIf { it.isFinite() }?.coerceAtLeast(0f) ?: (8f + padH)
    val vcEndPad = voiceCaptionsBottomLayout?.endPaddingDp?.value?.takeIf { it.isFinite() }?.coerceAtLeast(0f) ?: (8f + padH)
    val vcBottomPad = voiceCaptionsBottomLayout?.bottomPaddingDp?.value?.takeIf { it.isFinite() }?.coerceAtLeast(0f)
        ?: (WORLD_CHAT_BAR_SLOT_BOTTOM_PADDING.value + padBottom)
    val vcMaxW = voiceCaptionsBottomLayout?.maxWidthDp?.value?.takeIf { it.isFinite() }?.coerceAtLeast(0f)
    val availW = (safeW - vcStartPad - vcEndPad).coerceAtLeast(0f)
    val availH = (safeH - safeMinimapTop - vcBottomPad).coerceAtLeast(0f)
    val effectiveMaxW = if (vcMaxW != null) minOf(availW, vcMaxW) else availW
    val effectiveW = clusterWidthDp.takeIf { it.isFinite() }?.coerceIn(0f, effectiveMaxW) ?: 0f
    val effectiveH = clusterHeightDp.takeIf { it.isFinite() }?.coerceIn(0f, availH) ?: 0f
    val left = vcStartPad + ((availW - effectiveW) * 0.5f)
    val top = ((safeH - vcBottomPad).coerceAtLeast(safeMinimapTop) - effectiveH).coerceAtLeast(safeMinimapTop)
    return HudRect(
        left = left,
        top = top,
        right = (left + effectiveW).coerceAtMost(safeW),
        bottom = (top + effectiveH).coerceAtMost(safeH),
    )
}
