package app.linkpoint.viewer.ui.components

import androidx.annotation.StringRes
import androidx.compose.ui.graphics.Color
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.host.ViewerResourceBridge

/**
 * Contrast-verified foreground, icon, and border colors for a teleport milestone card.
 */
data class MilestoneAccessibleColors(
    val effectiveBackground: Color,
    val itemBackground: Color,
    val borderColor: Color,
    val iconTint: Color,
    val textTint: Color,
)

/**
 * TalkBack state of one teleport milestone stage, localized at the call site via [labelRes]
 * so screen-reader users hear the state in their own language instead of hardcoded English.
 */
enum class TeleportMilestoneState(@StringRes val labelRes: Int) {
    COMPLETED(ViewerResourceBridge.stringRes(ViewerHostStringKey.TELEPORT_MILESTONE_STATE_COMPLETED)),
    FAILED(ViewerResourceBridge.stringRes(ViewerHostStringKey.TELEPORT_MILESTONE_STATE_FAILED)),
    IN_PROGRESS(ViewerResourceBridge.stringRes(ViewerHostStringKey.TELEPORT_MILESTONE_STATE_IN_PROGRESS)),
    PENDING(ViewerResourceBridge.stringRes(ViewerHostStringKey.TELEPORT_MILESTONE_STATE_PENDING)),
}

/**
 * Semantic tone for non-color status badges ([ThemedStatusBadge]).
 */
enum class StatusBadgeTone {
    NEUTRAL,
    PRIMARY,
    POSITIVE,
    WARNING,
    ERROR,
}

/**
 * Contrast-verified colors (`>= 4.5:1` text, `>= 3.0:1` icon and border) for [ThemedStatusBadge].
 */
data class StatusBadgeColors(
    val effectiveBackground: Color,
    val containerColor: Color,
    val borderColor: Color,
    val iconTint: Color,
    val textTint: Color,
)

/**
 * Contrast-verified multi-role colors (`>= 4.5:1` primary, title accent, and secondary metadata
 * text; `>= 3.0:1` icon and border against both parent surface and composited fill) for
 * [ThemedStatusCard].
 */
data class StatusCardColors(
    val effectiveBackground: Color,
    val containerColor: Color,
    val borderColor: Color,
    val iconTint: Color,
    val primaryTextColor: Color,
    val titleAccentColor: Color,
    val secondaryTextColor: Color,
)
