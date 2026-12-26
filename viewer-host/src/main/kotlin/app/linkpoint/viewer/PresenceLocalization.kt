package app.linkpoint.viewer

import android.content.Context
import androidx.annotation.StringRes
import app.linkpoint.core.tools.PresenceAutoReplyDecision
import app.linkpoint.core.tools.PresenceAutoReplyMode
import app.linkpoint.core.tools.PresenceNoticeFormatter
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.core.tools.PresenceTransitionReason
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostStringKey

@StringRes
fun PresenceStatus.labelRes(): Int = when (this) {
    PresenceStatus.ONLINE -> ViewerHostBridge.stringRes(ViewerHostStringKey.PRESENCE_STATUS_ONLINE)
    PresenceStatus.AWAY -> ViewerHostBridge.stringRes(ViewerHostStringKey.PRESENCE_STATUS_AWAY)
    PresenceStatus.BUSY -> ViewerHostBridge.stringRes(ViewerHostStringKey.SOCIAL_PRESENCE_STATUS_BUSY_DND)
}

@StringRes
fun PresenceStatus.shortLabelRes(): Int = when (this) {
    PresenceStatus.ONLINE -> ViewerHostBridge.stringRes(ViewerHostStringKey.PRESENCE_STATUS_ONLINE)
    PresenceStatus.AWAY -> ViewerHostBridge.stringRes(ViewerHostStringKey.PRESENCE_STATUS_AWAY)
    PresenceStatus.BUSY -> ViewerHostBridge.stringRes(ViewerHostStringKey.PRESENCE_STATUS_BUSY)
}

@StringRes
fun PresenceAutoReplyMode.labelRes(): Int = when (this) {
    PresenceAutoReplyMode.MUTED -> ViewerHostBridge.stringRes(ViewerHostStringKey.SOCIAL_PRESENCE_AUTO_REPLY_MODE_MUTED)
    PresenceAutoReplyMode.BUSY -> ViewerHostBridge.stringRes(ViewerHostStringKey.PRESENCE_STATUS_BUSY)
    PresenceAutoReplyMode.AWAY -> ViewerHostBridge.stringRes(ViewerHostStringKey.PRESENCE_STATUS_AWAY)
    PresenceAutoReplyMode.AUTO_RESPONSE -> ViewerHostBridge.stringRes(ViewerHostStringKey.SOCIAL_PRESENCE_AUTO_REPLY_MODE_AUTO_RESPONSE)
    PresenceAutoReplyMode.NON_FRIEND -> ViewerHostBridge.stringRes(ViewerHostStringKey.SOCIAL_PRESENCE_AUTO_REPLY_MODE_NON_FRIEND)
}

fun PresenceStatus.localizedLabel(context: Context): String = context.getString(labelRes())

fun PresenceStatus.localizedShortLabel(context: Context): String = context.getString(shortLabelRes())

fun PresenceAutoReplyMode.localizedLabel(context: Context): String = context.getString(labelRes())

/**
 * Android-backed [PresenceNoticeFormatter] that resolves status transition notices, local
 * IM auto-reply echo formatting, and fallback self-sender labels via [LocalizedContextProvider].
 */
class AndroidPresenceNoticeFormatter(
    private val context: Context,
) : PresenceNoticeFormatter {
    private fun localizedContext(): Context = LocalizedContextProvider.wrap(context)

    override fun formatStatusTransition(
        status: PresenceStatus,
        reason: PresenceTransitionReason,
    ): String = runCatching {
        val localized = localizedContext()
        when (reason) {
            PresenceTransitionReason.MANUAL -> localized.getString(
                ViewerHostBridge.stringRes(ViewerHostStringKey.SOCIAL_PRESENCE_NOTICE_STATUS_SET),
                status.localizedLabel(localized),
            )

            PresenceTransitionReason.AUTO_AWAY_INACTIVITY -> localized.getString(
                ViewerHostBridge.stringRes(ViewerHostStringKey.SOCIAL_PRESENCE_NOTICE_AUTO_AWAY_INACTIVITY),
            )

            PresenceTransitionReason.AUTO_AWAY_BACKGROUND -> localized.getString(
                ViewerHostBridge.stringRes(ViewerHostStringKey.SOCIAL_PRESENCE_NOTICE_AUTO_AWAY_BACKGROUND),
            )

            PresenceTransitionReason.AUTO_RESTORE_ONLINE -> localized.getString(
                ViewerHostBridge.stringRes(ViewerHostStringKey.SOCIAL_PRESENCE_NOTICE_AUTO_RESTORE_ONLINE),
            )

            PresenceTransitionReason.AUTO_BUSY_OS_DND -> localized.getString(
                ViewerHostBridge.stringRes(ViewerHostStringKey.SOCIAL_PRESENCE_NOTICE_AUTO_BUSY_OS_DND),
            )
        }
    }.getOrElse { PresenceNoticeFormatter.Default.formatStatusTransition(status, reason) }

    override fun formatAutoReplyEcho(decision: PresenceAutoReplyDecision): String = runCatching {
        val localized = localizedContext()
        localized.getString(
            ViewerHostBridge.stringRes(ViewerHostStringKey.SOCIAL_PRESENCE_AUTO_REPLY_ECHO_FORMAT),
            decision.mode.localizedLabel(localized),
            decision.message,
        )
    }.getOrElse { PresenceNoticeFormatter.Default.formatAutoReplyEcho(decision) }

    override fun fallbackSelfSenderName(): String = runCatching {
        localizedContext().getString(ViewerHostBridge.stringRes(ViewerHostStringKey.SOCIAL_CHAT_GROUP_ROSTER_STATUS_YOU))
    }.getOrElse { PresenceNoticeFormatter.Default.fallbackSelfSenderName() }
}
