package app.linkpoint.viewer

import android.content.Context
import androidx.annotation.StringRes
import app.linkpoint.core.tools.PresenceAutoReplyMode
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.host.ViewerResourceBridge

@StringRes
fun PresenceStatus.labelRes(): Int = when (this) {
    PresenceStatus.ONLINE -> ViewerResourceBridge.stringRes(ViewerHostStringKey.PRESENCE_STATUS_ONLINE)
    PresenceStatus.AWAY -> ViewerResourceBridge.stringRes(ViewerHostStringKey.PRESENCE_STATUS_AWAY)
    PresenceStatus.BUSY -> ViewerResourceBridge.stringRes(ViewerHostStringKey.SOCIAL_PRESENCE_STATUS_BUSY_DND)
}

@StringRes
fun PresenceStatus.shortLabelRes(): Int = when (this) {
    PresenceStatus.ONLINE -> ViewerResourceBridge.stringRes(ViewerHostStringKey.PRESENCE_STATUS_ONLINE)
    PresenceStatus.AWAY -> ViewerResourceBridge.stringRes(ViewerHostStringKey.PRESENCE_STATUS_AWAY)
    PresenceStatus.BUSY -> ViewerResourceBridge.stringRes(ViewerHostStringKey.PRESENCE_STATUS_BUSY)
}

@StringRes
fun PresenceAutoReplyMode.labelRes(): Int = when (this) {
    PresenceAutoReplyMode.MUTED -> ViewerResourceBridge.stringRes(ViewerHostStringKey.SOCIAL_PRESENCE_AUTO_REPLY_MODE_MUTED)
    PresenceAutoReplyMode.BUSY -> ViewerResourceBridge.stringRes(ViewerHostStringKey.PRESENCE_STATUS_BUSY)
    PresenceAutoReplyMode.AWAY -> ViewerResourceBridge.stringRes(ViewerHostStringKey.PRESENCE_STATUS_AWAY)
    PresenceAutoReplyMode.AUTO_RESPONSE -> ViewerResourceBridge.stringRes(ViewerHostStringKey.SOCIAL_PRESENCE_AUTO_REPLY_MODE_AUTO_RESPONSE)
    PresenceAutoReplyMode.NON_FRIEND -> ViewerResourceBridge.stringRes(ViewerHostStringKey.SOCIAL_PRESENCE_AUTO_REPLY_MODE_NON_FRIEND)
}

fun PresenceStatus.localizedLabel(context: Context): String = context.getString(labelRes())

fun PresenceStatus.localizedShortLabel(context: Context): String = context.getString(shortLabelRes())

fun PresenceAutoReplyMode.localizedLabel(context: Context): String = context.getString(labelRes())
