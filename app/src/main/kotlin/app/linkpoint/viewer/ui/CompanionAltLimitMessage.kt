package app.linkpoint.viewer.ui

import android.content.Context
import app.linkpoint.viewer.CompanionSessionManager
import app.linkpoint.viewer.R

internal fun companionAltLimitMessage(
    context: Context,
    limit: Int = CompanionSessionManager.MAX_COMPANION_SESSIONS,
): String = context.resources.getQuantityString(R.plurals.social_alt_monitor_limit_reached, limit, limit)
