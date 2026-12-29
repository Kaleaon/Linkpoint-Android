package app.linkpoint.viewer.ui

import android.content.Context
import app.linkpoint.viewer.CompanionSessionContracts
import app.linkpoint.viewer.host.ViewerHostPluralKey
import app.linkpoint.viewer.host.ViewerResourceBridge

fun companionAltLimitMessage(
    context: Context,
    limit: Int = CompanionSessionContracts.MAX_COMPANION_SESSIONS,
): String = context.resources.getQuantityString(ViewerResourceBridge.pluralRes(ViewerHostPluralKey.SOCIAL_ALT_MONITOR_LIMIT_REACHED), limit, limit)
