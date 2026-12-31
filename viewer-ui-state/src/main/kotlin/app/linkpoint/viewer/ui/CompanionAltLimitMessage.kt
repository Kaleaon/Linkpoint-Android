package app.linkpoint.viewer.ui

import app.linkpoint.viewer.uistate.R as UiStateR
import android.content.Context
import app.linkpoint.viewer.CompanionSessionContracts

fun companionAltLimitMessage(
    context: Context,
    limit: Int = CompanionSessionContracts.MAX_COMPANION_SESSIONS,
): String = context.resources.getQuantityString(UiStateR.plurals.social_alt_monitor_limit_reached, limit, limit)
