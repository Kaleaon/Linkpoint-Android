package app.linkpoint.viewer.ui

import android.content.Context
import androidx.annotation.StringRes
import app.linkpoint.core.RlvaTouchBlockReason
import app.linkpoint.core.ViewerSession
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.uistate.R as UiStateR

/**
 * Localized RLVa reach-block notice: a known finite limit is shown, while an
 * unknown, non-finite, or negative limit uses the distance-free notice
 * instead of a fabricated "max 0 m" (same contract as
 * [SharedMediaRecovery.touchBlockedNotice]).
 */
data class RlvaReachBlockedNotice(
    @StringRes val resId: Int,
    val maxDistanceMeters: Float?,
)

fun rlvaTouchBlockedNotice(reach: ViewerSession.RlvaTouchReach): RlvaReachBlockedNotice = when (reach.blockReason) {
    RlvaTouchBlockReason.DISTANCE_EXCEEDED -> rlvaTouchBlockedNotice(reach.maxDistanceMeters)

    RlvaTouchBlockReason.MISSING_POSITION -> RlvaReachBlockedNotice(
        UiStateR.string.world_shared_media_error_touch_rlva_unknown_distance,
        null,
    )

    RlvaTouchBlockReason.TOUCH_RESTRICTED,
    RlvaTouchBlockReason.NONE,
    -> RlvaReachBlockedNotice(
        UiStateR.string.core_notice_rlva_touch_restricted,
        null,
    )
}

fun rlvaTouchBlockedNotice(maxDistanceMeters: Float?): RlvaReachBlockedNotice = if (maxDistanceMeters != null && maxDistanceMeters.isFinite() && maxDistanceMeters >= 0f) {
    RlvaReachBlockedNotice(UiStateR.string.world_action_sheet_touch_blocked_rlva_max, maxDistanceMeters)
} else {
    RlvaReachBlockedNotice(UiStateR.string.world_shared_media_error_touch_rlva_unknown_distance, null)
}

fun rlvaSitBlockedNotice(maxDistanceMeters: Float?): RlvaReachBlockedNotice = if (maxDistanceMeters != null && maxDistanceMeters.isFinite() && maxDistanceMeters >= 0f) {
    RlvaReachBlockedNotice(UiStateR.string.world_action_sheet_sit_blocked_rlva_max, maxDistanceMeters)
} else {
    RlvaReachBlockedNotice(UiStateR.string.world_action_sit_blocked_rlva, null)
}

fun Context.rlvaReachBlockedMessage(notice: RlvaReachBlockedNotice): String = notice.maxDistanceMeters?.let { limit ->
    getString(notice.resId, LocaleFormatters.formatMeters(limit))
} ?: getString(notice.resId)
