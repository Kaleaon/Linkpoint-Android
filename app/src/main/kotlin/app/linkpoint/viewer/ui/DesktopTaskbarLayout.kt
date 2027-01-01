package app.linkpoint.viewer.ui

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.ui.components.DESKTOP_MIN_TARGET_SIZE

private val DESKTOP_FLOATER_PILLS_WIDE_RESERVE = 230.dp
private val DESKTOP_TASKBAR_PILLS_WIDE_BREAKPOINT = 1200.dp
private val DESKTOP_TASKBAR_CAM_HUD_RESERVE = 120.dp
private val DESKTOP_TASKBAR_HORIZONTAL_OVERHEAD = 48.dp
private val DESKTOP_TASKBAR_WIDE_BREAKPOINT = 1024.dp
private val DESKTOP_CHAT_INPUT_FLOOR_WIDTH = 140.dp
private val DESKTOP_TASKBAR_DOCK_FLOOR_WIDTH = 160.dp
private val DESKTOP_TASKBAR_DOCK_COMPACT_FLOOR_WIDTH = 96.dp
private val DESKTOP_WIN95_START_BASE_WIDTH = 72.dp
private val DESKTOP_WIN95_START_TEXT_GROWTH_PER_SCALE = 44.dp
private val DESKTOP_WIN95_TRAY_BASE_WIDTH = 64.dp
private val DESKTOP_WIN95_TRAY_TEXT_GROWTH_PER_SCALE = 24.dp
private val DESKTOP_WIN95_TRAY_UNREAD_CUE_WIDTH = 24.dp

internal data class DesktopTaskbarWidthCaps(
    val chatMinWidth: Dp,
    val chatMaxWidth: Dp,
    val dockMaxWidth: Dp,
)

/**
 * Computes the horizontal taskbar width reserve required by an optional leading Start button,
 * Frutiger Aero Start orb, LCARS leading pill cap, or caller-supplied `leadingContent` slot
 * (including its trailing `Row` item spacing gap).
 */
internal fun resolveDesktopTaskbarLeadingControlReserve(
    hasCustomLeadingContent: Boolean,
    isFrutigerAero: Boolean,
    isWin95Classic: Boolean,
    fontScale: Float = 1f,
    itemSpacing: Dp = 0.dp,
    lcarsLeadingCapWidth: Dp = 0.dp,
    hasWin95StartBadge: Boolean = false,
): Dp {
    val gap = itemSpacing.coerceAtLeast(0.dp)
    val normalizedLcarsCapWidth = lcarsLeadingCapWidth.coerceAtLeast(0.dp)
    return when {
        hasCustomLeadingContent -> DESKTOP_MIN_TARGET_SIZE + gap

        isFrutigerAero -> DESKTOP_MIN_TARGET_SIZE + gap

        isWin95Classic ->
            DESKTOP_WIN95_START_BASE_WIDTH +
                ((fontScale - 1f).coerceAtLeast(0f) * DESKTOP_WIN95_START_TEXT_GROWTH_PER_SCALE.value).dp +
                (if (hasWin95StartBadge) 28.dp else 0.dp) +
                gap

        normalizedLcarsCapWidth > 0.dp -> normalizedLcarsCapWidth + gap

        else -> 0.dp
    }
}

/**
 * Computes the horizontal taskbar width reserve required by an optional trailing Win95 recessed
 * system tray clock well (including its leading `Row` item spacing gap). Returns `0.dp` for all
 * non-Win95 themes.
 */
internal fun resolveDesktopTaskbarTrailingControlReserve(
    isWin95Classic: Boolean,
    fontScale: Float = 1f,
    itemSpacing: Dp = 0.dp,
    hasUnreadCue: Boolean = false,
): Dp {
    if (!isWin95Classic) return 0.dp
    val gap = itemSpacing.coerceAtLeast(0.dp)
    return DESKTOP_WIN95_TRAY_BASE_WIDTH +
        ((fontScale - 1f).coerceAtLeast(0f) * DESKTOP_WIN95_TRAY_TEXT_GROWTH_PER_SCALE.value).dp +
        (if (hasUnreadCue) DESKTOP_WIN95_TRAY_UNREAD_CUE_WIDTH else 0.dp) +
        gap
}

/**
 * Computes responsive width caps for the unweighted Nearby Chat form and dock buttons strip in
 * [DesktopTaskbar] so the weighted floater-pills strip always retains visible width while all
 * eight default dock buttons fit cleanly at `1024.dp` (including floating-margin themes such as
 * Mac Aqua whose inner width is `1000.dp`).
 *
 * When [leadingControlReserve] or [trailingControlReserve] is positive (e.g. Win95 Start button,
 * Win95 recessed system tray, Frutiger Aero Start orb, LCARS leading pill cap, or custom
 * `leadingContent`), it is deducted before computing `dockMaxWidth`, and any shortfall once
 * `dockMaxWidth` reaches its `160.dp` floor reduces `chatMaxWidth` down to the `140.dp` floor
 * before allowing the floater-pills reserve to drop below [DESKTOP_FLOATER_PILLS_MIN_WIDTH].
 */
internal fun resolveDesktopTaskbarWidthCaps(
    taskbarWidth: Dp,
    fontScale: Float = 1f,
    extraHorizontalInset: Dp = 0.dp,
    leadingControlReserve: Dp = 0.dp,
    trailingControlReserve: Dp = 0.dp,
): DesktopTaskbarWidthCaps {
    val effectiveTaskbarWidth = (taskbarWidth - extraHorizontalInset.coerceAtLeast(0.dp)).coerceAtLeast(0.dp)
    val normalizedLeadingReserve = leadingControlReserve.coerceAtLeast(0.dp)
    val normalizedTrailingReserve = trailingControlReserve.coerceAtLeast(0.dp)
    val totalControlReserve = normalizedLeadingReserve + normalizedTrailingReserve
    val baseChatMinWidth = if (effectiveTaskbarWidth >= DESKTOP_TASKBAR_WIDE_BREAKPOINT) {
        DESKTOP_CHAT_INPUT_MIN_WIDTH
    } else {
        (effectiveTaskbarWidth * 0.24f).coerceIn(DESKTOP_CHAT_INPUT_FLOOR_WIDTH, DESKTOP_CHAT_INPUT_MIN_WIDTH)
    }
    val chatWidthRatio = DESKTOP_CHAT_INPUT_MIN_WIDTH.value / DESKTOP_TASKBAR_WIDE_BREAKPOINT.value
    val baseChatMaxWidth = (effectiveTaskbarWidth * chatWidthRatio)
        .coerceIn(DESKTOP_TASKBAR_DOCK_FLOOR_WIDTH, DESKTOP_CHAT_INPUT_MAX_WIDTH)
    val floaterPillsReserve = when {
        effectiveTaskbarWidth >= DESKTOP_TASKBAR_PILLS_WIDE_BREAKPOINT -> DESKTOP_FLOATER_PILLS_WIDE_RESERVE

        effectiveTaskbarWidth <= DESKTOP_TASKBAR_WIDE_BREAKPOINT -> DESKTOP_FLOATER_PILLS_MIN_WIDTH

        else -> {
            val fraction = (
                (effectiveTaskbarWidth - DESKTOP_TASKBAR_WIDE_BREAKPOINT).value /
                    (DESKTOP_TASKBAR_PILLS_WIDE_BREAKPOINT - DESKTOP_TASKBAR_WIDE_BREAKPOINT).value
                ).coerceIn(0f, 1f)
            DESKTOP_FLOATER_PILLS_MIN_WIDTH +
                (DESKTOP_FLOATER_PILLS_WIDE_RESERVE - DESKTOP_FLOATER_PILLS_MIN_WIDTH) * fraction
        }
    }
    val camHudReserve = DESKTOP_TASKBAR_CAM_HUD_RESERVE +
        ((fontScale - 1f).coerceAtLeast(0f) * 60f).dp
    val rawDockBudget = effectiveTaskbarWidth -
        totalControlReserve -
        baseChatMaxWidth -
        floaterPillsReserve -
        camHudReserve -
        DESKTOP_TASKBAR_HORIZONTAL_OVERHEAD
    val dockShortfall = if (totalControlReserve > 0.dp) {
        (DESKTOP_TASKBAR_DOCK_FLOOR_WIDTH - rawDockBudget).coerceAtLeast(0.dp)
    } else {
        0.dp
    }
    val chatMaxWidth = (baseChatMaxWidth - dockShortfall).coerceAtLeast(DESKTOP_CHAT_INPUT_FLOOR_WIDTH)
    val chatMinWidth = baseChatMinWidth.coerceAtMost(chatMaxWidth)
    val chatReduction = (baseChatMaxWidth - chatMaxWidth).coerceAtLeast(0.dp)
    val remainingShortfall = (dockShortfall - chatReduction).coerceAtLeast(0.dp)
    val dockMaxWidth = if (remainingShortfall > 0.dp) {
        (DESKTOP_TASKBAR_DOCK_FLOOR_WIDTH - remainingShortfall)
            .coerceAtLeast(DESKTOP_TASKBAR_DOCK_COMPACT_FLOOR_WIDTH)
    } else {
        rawDockBudget.coerceAtLeast(DESKTOP_TASKBAR_DOCK_FLOOR_WIDTH)
    }
    return DesktopTaskbarWidthCaps(
        chatMinWidth = chatMinWidth,
        chatMaxWidth = chatMaxWidth,
        dockMaxWidth = dockMaxWidth,
    )
}
