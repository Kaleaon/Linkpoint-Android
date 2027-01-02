package app.linkpoint.viewer.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.guestHandoffState

private val PRESS_RAIL_BASE_HEADER_HEIGHT = 32.dp
private val PRESS_RAIL_BASE_EXTRA_FIXED_HEIGHT = 12.dp

/**
 * Counts how many `48.dp` safety pills [ShellCompactRailHeaderSection] will render above the
 * overflow trigger (matching its Guest Handoff / Pocket Mode / Privacy Shield gating rules).
 */
fun countActiveCompactRailSafetyPills(
    guestHandoffActive: Boolean,
    pocketModeEnabled: Boolean,
    privacyShieldActive: Boolean,
): Int {
    val showPocketModePill = !guestHandoffActive && pocketModeEnabled
    return (if (guestHandoffActive) 1 else 0) +
        (if (showPocketModePill) 1 else 0) +
        (if (privacyShieldActive) 1 else 0)
}

/**
 * Observes the active safety-pill count rendered by [ShellCompactRailHeaderSection] for [state].
 */
@Composable
fun rememberActiveCompactRailSafetyPillCount(
    state: ShellChromeState,
): Int {
    val guestHandoffState by state.host.guestHandoffState.collectAsStateWithLifecycle()
    val pocketModeEnabled by state.host.pocketModeEnabled.collectAsStateWithLifecycle()
    val privacyShield by state.host.privacyShieldState.collectAsStateWithLifecycle()
    return countActiveCompactRailSafetyPills(
        guestHandoffActive = guestHandoffState.active,
        pocketModeEnabled = pocketModeEnabled,
        privacyShieldActive = privacyShield.isActive,
    )
}

/**
 * Computes the rendered vertical height of [ShellCompactRailHeaderSection] (excluding any optional
 * `topContent` badge) for [activeSafetyPillCount] stacked `48.dp` safety pills plus the `48.dp`
 * overflow menu trigger separated by [pillSpacing].
 */
fun resolveCompactRailHeaderSectionHeight(
    activeSafetyPillCount: Int = 0,
    pillSpacing: Dp = SHELL_COMPACT_RAIL_HEADER_STACK_GAP,
): Dp {
    val safePillCount = activeSafetyPillCount.coerceAtLeast(0)
    val safeSpacing = pillSpacing.coerceAtLeast(0.dp)
    return SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT +
        (SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT + safeSpacing) * safePillCount
}

/**
 * Resolved rail chrome height budget for [PressEditorialShell].
 *
 * When `mergeHeaderIntoRail` is true, [PressEditorialShell] prepends a
 * [ShellCompactRailHeaderSection] (`48.dp` baseline, growing with active safety pills) and a
 * divider above the "CONTENTS" masthead, which adds the compact header section height to the
 * header budget and accounts for the divider thickness plus two extra `Column` gaps.
 */
@Immutable
data class PressRailChromeBudget(
    val baseHeaderHeight: Dp,
    val minHeaderHeight: Dp,
    val extraFixedHeight: Dp,
)

fun resolvePressRailItemDividerThickness(
    dividerThickness: Dp,
    highContrast: Boolean,
): Dp {
    val safeDivider = dividerThickness.coerceAtLeast(0.dp)
    return if (highContrast) {
        safeDivider
    } else {
        (safeDivider * 0.5f).coerceAtLeast(0.5.dp)
    }
}

fun resolvePressRailChromeBudget(
    baseGap: Dp,
    mergeHeaderIntoRail: Boolean,
    dividerThickness: Dp,
    fontScale: Float = 1f,
    highContrast: Boolean = false,
    itemCount: Int = 12,
    activeSafetyPillCount: Int = 0,
    safetyPillSpacing: Dp = SHELL_COMPACT_RAIL_HEADER_STACK_GAP,
): PressRailChromeBudget {
    val safeGap = baseGap.coerceAtLeast(0.dp)
    val safeDivider = dividerThickness.coerceAtLeast(0.dp)
    val safeFontScale = if (fontScale.isFinite()) fontScale.coerceAtLeast(1f) else 1f
    val safeItemCount = itemCount.coerceAtLeast(0)
    val itemDividerThickness = resolvePressRailItemDividerThickness(
        dividerThickness = safeDivider,
        highContrast = highContrast,
    )
    val baseExtraFixedHeight = maxOf(
        PRESS_RAIL_BASE_EXTRA_FIXED_HEIGHT,
        itemDividerThickness * safeItemCount,
    )
    val contentsRuleThickness = (safeDivider * 1.5f).coerceAtLeast(1.5.dp)
    val contentsLabelHeight = 16.dp * safeFontScale
    val contentsBaseHeaderHeight = maxOf(
        PRESS_RAIL_BASE_HEADER_HEIGHT,
        contentsLabelHeight + contentsRuleThickness + 12.dp,
    )
    val contentsMinHeaderHeight = maxOf(
        SHELL_FIT_RAIL_MIN_HEADER_HEIGHT,
        contentsLabelHeight + contentsRuleThickness + 4.dp,
    )
    return if (mergeHeaderIntoRail) {
        val compactHeaderHeight = resolveCompactRailHeaderSectionHeight(
            activeSafetyPillCount = activeSafetyPillCount,
            pillSpacing = safetyPillSpacing,
        )
        PressRailChromeBudget(
            baseHeaderHeight = compactHeaderHeight + contentsBaseHeaderHeight,
            minHeaderHeight = compactHeaderHeight + contentsMinHeaderHeight,
            extraFixedHeight = baseExtraFixedHeight + safeDivider + safeGap * 2,
        )
    } else {
        PressRailChromeBudget(
            baseHeaderHeight = contentsBaseHeaderHeight,
            minHeaderHeight = contentsMinHeaderHeight,
            extraFixedHeight = baseExtraFixedHeight,
        )
    }
}

/**
 * Resolved rail chrome height budget for [CompactDockShell] when the compact header trigger
 * is merged into the rail.
 */
@Immutable
data class CompactDockRailChromeBudget(
    val baseHeaderHeight: Dp,
    val minHeaderHeight: Dp,
    val extraFixedHeight: Dp,
)

fun resolveCompactDockRailChromeBudget(
    baseGap: Dp,
    mergeHeaderIntoRail: Boolean,
    dividerThickness: Dp,
    activeSafetyPillCount: Int = 0,
    safetyPillSpacing: Dp = SHELL_COMPACT_RAIL_HEADER_STACK_GAP,
): CompactDockRailChromeBudget {
    val safeGap = baseGap.coerceAtLeast(0.dp)
    val safeDivider = dividerThickness.coerceAtLeast(0.dp)
    return if (mergeHeaderIntoRail) {
        val compactHeaderHeight = resolveCompactRailHeaderSectionHeight(
            activeSafetyPillCount = activeSafetyPillCount,
            pillSpacing = safetyPillSpacing,
        )
        // baseHeaderHeight accounts for the ShellCompactRailHeaderSection (48dp trigger + active
        // safety pills) and 1 Column gap; extraFixedHeight adds the divider thickness and its 1
        // remaining uncounted Column gap.
        CompactDockRailChromeBudget(
            baseHeaderHeight = compactHeaderHeight,
            minHeaderHeight = compactHeaderHeight,
            extraFixedHeight = safeDivider + safeGap,
        )
    } else {
        CompactDockRailChromeBudget(
            baseHeaderHeight = 0.dp,
            minHeaderHeight = SHELL_FIT_RAIL_MIN_HEADER_HEIGHT,
            extraFixedHeight = 0.dp,
        )
    }
}
