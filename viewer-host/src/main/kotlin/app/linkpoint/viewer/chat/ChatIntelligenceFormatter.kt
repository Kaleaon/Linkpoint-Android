package app.linkpoint.viewer.chat

import android.content.Context
import androidx.annotation.StringRes
import app.linkpoint.core.chat.ChatDigestBullet
import app.linkpoint.core.chat.ChatDigestMention
import app.linkpoint.core.chat.NotificationCatchUpSummary
import app.linkpoint.core.chat.SmartReplyKey
import app.linkpoint.core.chat.SmartReplySuggestion
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostPluralKey
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.ui.components.LocaleFormatters
import java.util.Locale

/**
 * Renders locale-neutral `:core` Chat Intelligence semantic models using Android string and plural
 * resources and Unicode bidi isolation so RTL locales (such as Arabic) render cleanly.
 */
object ChatIntelligenceFormatter {
    private const val MAX_COMPACT_LINE_CHARS = 140

    @StringRes
    fun smartReplyResId(key: SmartReplyKey): Int = when (key) {
        SmartReplyKey.ON_MY_WAY_EXCL -> ViewerHostBridge.stringRes(ViewerHostStringKey.CHAT_AI_SMART_REPLY_ON_MY_WAY_EXCL)
        SmartReplyKey.SEND_TP_PLEASE -> ViewerHostBridge.stringRes(ViewerHostStringKey.CHAT_AI_SMART_REPLY_SEND_TP_PLEASE)
        SmartReplyKey.BE_THERE_IN_A_MIN -> ViewerHostBridge.stringRes(ViewerHostStringKey.CHAT_AI_SMART_REPLY_BE_THERE_IN_A_MIN)
        SmartReplyKey.SENDING_TP_NOW -> ViewerHostBridge.stringRes(ViewerHostStringKey.CHAT_AI_SMART_REPLY_SENDING_TP_NOW)
        SmartReplyKey.JUST_LANDED -> ViewerHostBridge.stringRes(ViewerHostStringKey.CHAT_AI_SMART_REPLY_JUST_LANDED)
        SmartReplyKey.HEY_HOWS_IT_GOING -> ViewerHostBridge.stringRes(ViewerHostStringKey.CHAT_AI_SMART_REPLY_HEY_HOWS_IT_GOING)
        SmartReplyKey.HI_THERE -> ViewerHostBridge.stringRes(ViewerHostStringKey.CHAT_AI_SMART_REPLY_HI_THERE)
        SmartReplyKey.HEY_GOOD_TO_SEE_YOU -> ViewerHostBridge.stringRes(ViewerHostStringKey.CHAT_AI_SMART_REPLY_HEY_GOOD_TO_SEE_YOU)
        SmartReplyKey.YOURE_WELCOME -> ViewerHostBridge.stringRes(ViewerHostStringKey.CHAT_AI_SMART_REPLY_YOURE_WELCOME)
        SmartReplyKey.ANYTIME -> ViewerHostBridge.stringRes(ViewerHostStringKey.CHAT_AI_SMART_REPLY_ANYTIME)
        SmartReplyKey.HAPPY_TO_HELP -> ViewerHostBridge.stringRes(ViewerHostStringKey.CHAT_AI_SMART_REPLY_HAPPY_TO_HELP)
        SmartReplyKey.NO_RUSH -> ViewerHostBridge.stringRes(ViewerHostStringKey.CHAT_AI_SMART_REPLY_NO_RUSH)
        SmartReplyKey.SOUNDS_GOOD_SEE_YOU_SOON -> ViewerHostBridge.stringRes(ViewerHostStringKey.CHAT_AI_SMART_REPLY_SOUNDS_GOOD_SEE_YOU_SOON)
        SmartReplyKey.OKAY_TAKE_YOUR_TIME -> ViewerHostBridge.stringRes(ViewerHostStringKey.CHAT_AI_SMART_REPLY_OKAY_TAKE_YOUR_TIME)
        SmartReplyKey.READY -> ViewerHostBridge.stringRes(ViewerHostStringKey.CHAT_AI_SMART_REPLY_READY)
        SmartReplyKey.SEE_YOU_SOON -> ViewerHostBridge.stringRes(ViewerHostStringKey.CHAT_AI_SMART_REPLY_SEE_YOU_SOON)
        SmartReplyKey.SOUNDS_GOOD -> ViewerHostBridge.stringRes(ViewerHostStringKey.CHAT_AI_SMART_REPLY_SOUNDS_GOOD)
        SmartReplyKey.YES_IM_HERE -> ViewerHostBridge.stringRes(ViewerHostStringKey.CHAT_AI_SMART_REPLY_YES_IM_HERE)
        SmartReplyKey.ONE_SEC_CHECKING -> ViewerHostBridge.stringRes(ViewerHostStringKey.CHAT_AI_SMART_REPLY_ONE_SEC_CHECKING)
        SmartReplyKey.SOUNDS_GOOD_EXCL -> ViewerHostBridge.stringRes(ViewerHostStringKey.CHAT_AI_SMART_REPLY_SOUNDS_GOOD_EXCL)
        SmartReplyKey.LET_ME_CHECK -> ViewerHostBridge.stringRes(ViewerHostStringKey.CHAT_AI_SMART_REPLY_LET_ME_CHECK)
        SmartReplyKey.NOT_RIGHT_NOW_SORRY -> ViewerHostBridge.stringRes(ViewerHostStringKey.CHAT_AI_SMART_REPLY_NOT_RIGHT_NOW_SORRY)
        SmartReplyKey.GOT_IT_THANKS -> ViewerHostBridge.stringRes(ViewerHostStringKey.CHAT_AI_SMART_REPLY_GOT_IT_THANKS)
        SmartReplyKey.ON_MY_WAY -> ViewerHostBridge.stringRes(ViewerHostStringKey.CHAT_AI_SMART_REPLY_ON_MY_WAY)
    }

    fun resolveLocale(context: Context): Locale {
        val locales = context.resources?.configuration?.locales
        if (locales != null && !locales.isEmpty) {
            return locales[0] ?: Locale.getDefault()
        }
        return Locale.getDefault()
    }

    fun formatBullet(context: Context, bullet: ChatDigestBullet): String {
        val locale = resolveLocale(context)
        fun isolatedSender(name: String?): String = name
            ?.takeIf { it.isNotBlank() }
            ?.let { LocaleFormatters.isolateBidi(it, locale) }
            ?: context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.CHAT_AI_RESIDENT_FALLBACK))

        return when (bullet) {
            is ChatDigestBullet.Mention -> context.getString(
                ViewerHostBridge.stringRes(ViewerHostStringKey.CHAT_AI_DIGEST_BULLET_MENTION),
                isolatedSender(bullet.senderName),
                LocaleFormatters.isolateBidi(bullet.snippet, locale),
            )

            is ChatDigestBullet.TeleportWithRegion -> context.getString(
                ViewerHostBridge.stringRes(ViewerHostStringKey.CHAT_AI_DIGEST_BULLET_TELEPORT_REGION),
                isolatedSender(bullet.senderName),
                LocaleFormatters.isolateBidi(bullet.regionHint, locale),
                LocaleFormatters.isolateBidi(bullet.snippet, locale),
            )

            is ChatDigestBullet.Teleport -> context.getString(
                ViewerHostBridge.stringRes(ViewerHostStringKey.CHAT_AI_DIGEST_BULLET_TELEPORT),
                isolatedSender(bullet.senderName),
                LocaleFormatters.isolateBidi(bullet.snippet, locale),
            )

            is ChatDigestBullet.Question -> context.getString(
                ViewerHostBridge.stringRes(ViewerHostStringKey.CHAT_AI_DIGEST_BULLET_QUESTION),
                isolatedSender(bullet.senderName),
                LocaleFormatters.isolateBidi(bullet.snippet, locale),
            )

            is ChatDigestBullet.SpeakerTurn -> context.getString(
                ViewerHostBridge.stringRes(ViewerHostStringKey.CHAT_AI_DIGEST_BULLET_SPEAKER_TURN),
                isolatedSender(bullet.senderName),
                LocaleFormatters.isolateBidi(bullet.snippet, locale),
            )

            is ChatDigestBullet.RawText -> bullet.text
        }
    }

    fun formatMention(context: Context, mention: ChatDigestMention): String {
        val locale = resolveLocale(context)
        val sender = mention.senderName
            ?.takeIf { it.isNotBlank() }
            ?.let { LocaleFormatters.isolateBidi(it, locale) }
            ?: context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.CHAT_AI_RESIDENT_FALLBACK))
        return context.getString(
            ViewerHostBridge.stringRes(ViewerHostStringKey.CHAT_AI_DIGEST_BULLET_SPEAKER_TURN),
            sender,
            LocaleFormatters.isolateBidi(mention.snippet, locale),
        )
    }

    fun formatNotificationCatchUp(context: Context, summary: NotificationCatchUpSummary): String {
        val locale = resolveLocale(context)
        val res = context.resources
        val speakerLabel = if (summary.speakerCount <= 1) {
            summary.singleSpeakerName
                ?.takeIf { it.isNotBlank() }
                ?.let { LocaleFormatters.isolateBidi(it, locale) }
                ?: context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.CHAT_AI_RESIDENT_FALLBACK))
        } else {
            res.getQuantityString(
                ViewerHostBridge.pluralRes(ViewerHostPluralKey.CHAT_AI_CATCHUP_SPEAKERS),
                summary.speakerCount,
                summary.speakerCount,
            )
        }

        val parts = ArrayList<String>(4)
        val _ = parts.add(
            res.getQuantityString(
                ViewerHostBridge.pluralRes(ViewerHostPluralKey.CHAT_AI_CATCHUP_UNREAD),
                summary.unreadCount,
                summary.unreadCount,
                speakerLabel,
            ),
        )
        if (summary.mentionCount > 0) {
            val _ = parts.add(
                res.getQuantityString(
                    ViewerHostBridge.pluralRes(ViewerHostPluralKey.CHAT_AI_DIGEST_MENTIONS_BADGE),
                    summary.mentionCount,
                    summary.mentionCount,
                ),
            )
        }
        if (summary.slurlCount > 0) {
            val _ = parts.add(
                res.getQuantityString(
                    ViewerHostBridge.pluralRes(ViewerHostPluralKey.CHAT_AI_DIGEST_SLURLS_BADGE),
                    summary.slurlCount,
                    summary.slurlCount,
                ),
            )
        }
        if (summary.questionCount > 0) {
            val _ = parts.add(
                res.getQuantityString(
                    ViewerHostBridge.pluralRes(ViewerHostPluralKey.CHAT_AI_CATCHUP_QUESTIONS),
                    summary.questionCount,
                    summary.questionCount,
                ),
            )
        }

        val header = parts.joinToString(" · ")
        val isolatedHighlight = LocaleFormatters.isolateBidi(summary.highlightSnippet, locale)
        val combined = context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.CHAT_AI_CATCHUP_LINE), header, isolatedHighlight)
        return abbreviate(combined, MAX_COMPACT_LINE_CHARS)
    }

    fun formatSmartReply(context: Context, suggestion: SmartReplySuggestion): String = when (suggestion) {
        is SmartReplySuggestion.Contextual -> context.getString(smartReplyResId(suggestion.key))
        is SmartReplySuggestion.FreeText -> suggestion.text
    }

    fun formatSmartReplies(
        context: Context,
        suggestions: List<SmartReplySuggestion>,
    ): List<String> {
        val locale = resolveLocale(context)
        val seen = HashSet<String>(suggestions.size)
        val result = ArrayList<String>(suggestions.size)
        for (suggestion in suggestions) {
            val rendered = formatSmartReply(context, suggestion).trim()
            if (rendered.isNotEmpty() && seen.add(rendered.lowercase(locale))) {
                val _ = result.add(rendered)
            }
        }
        return result
    }

    private fun abbreviate(text: String, maxChars: Int): String {
        val collapsed = text.trim().replace(Regex("""\s+"""), " ")
        if (collapsed.length <= maxChars) return collapsed
        return collapsed.take(maxChars - 1).trimEnd() + "…"
    }
}
