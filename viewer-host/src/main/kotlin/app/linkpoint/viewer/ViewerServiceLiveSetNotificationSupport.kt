package app.linkpoint.viewer

import android.content.Context
import android.content.Intent
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostPluralKey
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.ui.components.LocaleFormatters

internal const val EXTRA_LIVE_SET_ACTIVE = "live_set_active"
internal const val EXTRA_LIVE_SET_TIP_TOTAL = "live_set_tip_total"
internal const val EXTRA_LIVE_SET_TIP_COUNT = "live_set_tip_count"
internal const val EXTRA_LIVE_SET_TRACK_TITLE = "live_set_track_title"

internal fun Intent.putLiveSetNotificationExtras(state: LiveSetNotificationState?) {
    val _ = putExtra(EXTRA_LIVE_SET_ACTIVE, state?.active == true)
    if (state != null && state.active) {
        val _ = putExtra(EXTRA_LIVE_SET_TIP_TOTAL, state.totalTipsLinden)
        val _ = putExtra(EXTRA_LIVE_SET_TIP_COUNT, state.tipCount)
        state.trackTitle?.let { track ->
            val _ = putExtra(EXTRA_LIVE_SET_TRACK_TITLE, track)
        }
    }
}

internal fun Intent.readLiveSetNotificationExtrasOr(fallback: () -> LiveSetNotificationState?): LiveSetNotificationState? {
    if (!hasExtra(EXTRA_LIVE_SET_ACTIVE)) return fallback()
    if (!getBooleanExtra(EXTRA_LIVE_SET_ACTIVE, false)) return null
    return LiveSetNotificationState(
        active = true,
        totalTipsLinden = getIntExtra(EXTRA_LIVE_SET_TIP_TOTAL, 0).coerceAtLeast(0),
        tipCount = getIntExtra(EXTRA_LIVE_SET_TIP_COUNT, 0).coerceAtLeast(0),
        trackTitle = getStringExtra(EXTRA_LIVE_SET_TRACK_TITLE)?.takeIf { it.isNotBlank() },
    )
}

internal fun formatLiveSetNotificationStatus(
    localized: Context,
    state: LiveSetNotificationState?,
): String? {
    if (state == null || !state.active) return null
    val locale = localized.resources.configuration.locales.get(0) ?: LocaleFormatters.defaultLocale()
    val safeTips = state.totalTipsLinden.coerceAtLeast(0)
    val safeTipCount = state.tipCount.coerceAtLeast(0)
    val cleanTrack = state.trackTitle?.trim()?.takeIf { it.isNotEmpty() }
    return when {
        safeTipCount > 0 -> {
            val formattedLinden = LocaleFormatters.formatLinden(safeTips, locale = locale)
            val formattedCount = ViewerHostBridge.getQuantityString(
                localized,
                ViewerHostPluralKey.PERFORMANCE_DECK_TIP_COUNT,
                safeTipCount,
                safeTipCount,
            )
            ViewerHostBridge.getString(
                localized,
                ViewerHostStringKey.PERFORMANCE_DECK_NOTIF_TIPS,
                formattedLinden,
                formattedCount,
            )
        }

        cleanTrack != null -> ViewerHostBridge.getString(
            localized,
            ViewerHostStringKey.PERFORMANCE_DECK_NOTIF_TRACK,
            LocaleFormatters.isolateBidi(cleanTrack, locale = locale),
        )

        else -> ViewerHostBridge.getString(
            localized,
            ViewerHostStringKey.PERFORMANCE_DECK_NOTIF_ACTIVE,
        )
    }
}
