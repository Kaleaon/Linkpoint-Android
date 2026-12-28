package app.linkpoint.viewer.ui

import android.content.Context
import app.linkpoint.viewer.CompanionSessionManager
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostPluralKey

fun companionAltLimitMessage(
    context: Context,
    limit: Int = CompanionSessionManager.MAX_COMPANION_SESSIONS,
): String = context.resources.getQuantityString(ViewerHostBridge.pluralRes(ViewerHostPluralKey.SOCIAL_ALT_MONITOR_LIMIT_REACHED), limit, limit)
