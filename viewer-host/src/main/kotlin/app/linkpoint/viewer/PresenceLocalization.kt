package app.linkpoint.viewer

import app.linkpoint.viewer.host.R as ViewerHostR
import android.content.Context
import androidx.annotation.StringRes
import app.linkpoint.core.tools.PresenceAutoReplyDecision
import app.linkpoint.core.tools.PresenceAutoReplyMode
import app.linkpoint.core.tools.PresenceNoticeFormatter
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.core.tools.PresenceTransitionReason
import app.linkpoint.viewer.host.ViewerHostBridge

@StringRes
fun PresenceStatus.labelRes(): Int = when (this) {
    PresenceStatus.ONLINE -> ViewerHostR.string.presence_status_online
    PresenceStatus.AWAY -> ViewerHostR.string.presence_status_away
    PresenceStatus.BUSY -> ViewerHostR.string.social_presence_status_busy_dnd
}

@StringRes
fun PresenceStatus.shortLabelRes(): Int = when (this) {
    PresenceStatus.ONLINE -> ViewerHostR.string.presence_status_online
    PresenceStatus.AWAY -> ViewerHostR.string.presence_status_away
    PresenceStatus.BUSY -> ViewerHostR.string.presence_status_busy
}

@StringRes
fun PresenceAutoReplyMode.labelRes(): Int = when (this) {
    PresenceAutoReplyMode.MUTED -> ViewerHostR.string.social_presence_auto_reply_mode_muted
    PresenceAutoReplyMode.BUSY -> ViewerHostR.string.presence_status_busy
    PresenceAutoReplyMode.AWAY -> ViewerHostR.string.presence_status_away
    PresenceAutoReplyMode.AUTO_RESPONSE -> ViewerHostR.string.social_presence_auto_reply_mode_auto_response
    PresenceAutoReplyMode.NON_FRIEND -> ViewerHostR.string.social_presence_auto_reply_mode_non_friend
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
                ViewerHostR.string.social_presence_notice_status_set,
                status.localizedLabel(localized),
            )

            PresenceTransitionReason.AUTO_AWAY_INACTIVITY -> localized.getString(
                ViewerHostR.string.social_presence_notice_auto_away_inactivity,
            )

            PresenceTransitionReason.AUTO_AWAY_BACKGROUND -> localized.getString(
                ViewerHostR.string.social_presence_notice_auto_away_background,
            )

            PresenceTransitionReason.AUTO_RESTORE_ONLINE -> localized.getString(
                ViewerHostR.string.social_presence_notice_auto_restore_online,
            )

            PresenceTransitionReason.AUTO_BUSY_OS_DND -> localized.getString(
                ViewerHostR.string.social_presence_notice_auto_busy_os_dnd,
            )
        }
    }.getOrElse { PresenceNoticeFormatter.Default.formatStatusTransition(status, reason) }

    override fun formatAutoReplyEcho(decision: PresenceAutoReplyDecision): String = runCatching {
        val localized = localizedContext()
        localized.getString(
            ViewerHostR.string.social_presence_auto_reply_echo_format,
            decision.mode.localizedLabel(localized),
            decision.message,
        )
    }.getOrElse { PresenceNoticeFormatter.Default.formatAutoReplyEcho(decision) }

    override fun fallbackSelfSenderName(): String = runCatching {
        localizedContext().getString(ViewerHostR.string.social_chat_group_roster_status_you)
    }.getOrElse { PresenceNoticeFormatter.Default.fallbackSelfSenderName() }
}
