package app.linkpoint.viewer.ui

import android.content.Context
import androidx.annotation.StringRes
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.ui.components.LocaleFormatters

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

fun rlvaTouchBlockedNotice(maxDistanceMeters: Float?): RlvaReachBlockedNotice = if (maxDistanceMeters != null && maxDistanceMeters.isFinite() && maxDistanceMeters >= 0f) {
    RlvaReachBlockedNotice(ViewerHostBridge.stringRes(ViewerHostStringKey.WORLD_ACTION_SHEET_TOUCH_BLOCKED_RLVA_MAX), maxDistanceMeters)
} else {
    RlvaReachBlockedNotice(ViewerHostBridge.stringRes(ViewerHostStringKey.WORLD_SHARED_MEDIA_ERROR_TOUCH_RLVA_UNKNOWN_DISTANCE), null)
}

fun rlvaSitBlockedNotice(maxDistanceMeters: Float?): RlvaReachBlockedNotice = if (maxDistanceMeters != null && maxDistanceMeters.isFinite() && maxDistanceMeters >= 0f) {
    RlvaReachBlockedNotice(ViewerHostBridge.stringRes(ViewerHostStringKey.WORLD_ACTION_SHEET_SIT_BLOCKED_RLVA_MAX), maxDistanceMeters)
} else {
    RlvaReachBlockedNotice(ViewerHostBridge.stringRes(ViewerHostStringKey.WORLD_ACTION_SIT_BLOCKED_RLVA), null)
}

fun Context.rlvaReachBlockedMessage(notice: RlvaReachBlockedNotice): String = notice.maxDistanceMeters?.let { limit ->
    getString(notice.resId, LocaleFormatters.formatMeters(limit))
} ?: getString(notice.resId)
