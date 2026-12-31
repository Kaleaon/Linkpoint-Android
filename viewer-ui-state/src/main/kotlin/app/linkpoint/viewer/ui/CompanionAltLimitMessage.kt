package app.linkpoint.viewer.ui

import android.content.Context
import app.linkpoint.viewer.CompanionSessionContracts
import app.linkpoint.viewer.uistate.R as UiStateR

fun companionAltLimitMessage(
    context: Context,
    limit: Int = CompanionSessionContracts.MAX_COMPANION_SESSIONS,
): String = context.resources.getQuantityString(UiStateR.plurals.social_alt_monitor_limit_reached, limit, limit)
