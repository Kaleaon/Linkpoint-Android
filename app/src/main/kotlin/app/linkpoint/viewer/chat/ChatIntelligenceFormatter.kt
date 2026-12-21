package app.linkpoint.viewer.chat

import android.content.Context
import androidx.annotation.StringRes
import app.linkpoint.core.chat.ChatDigestBullet
import app.linkpoint.core.chat.ChatDigestMention
import app.linkpoint.core.chat.NotificationCatchUpSummary
import app.linkpoint.core.chat.SmartReplyKey
import app.linkpoint.core.chat.SmartReplySuggestion
import app.linkpoint.viewer.R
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
        SmartReplyKey.ON_MY_WAY_EXCL -> R.string.chat_ai_smart_reply_on_my_way_excl
        SmartReplyKey.SEND_TP_PLEASE -> R.string.chat_ai_smart_reply_send_tp_please
        SmartReplyKey.BE_THERE_IN_A_MIN -> R.string.chat_ai_smart_reply_be_there_in_a_min
        SmartReplyKey.SENDING_TP_NOW -> R.string.chat_ai_smart_reply_sending_tp_now
        SmartReplyKey.JUST_LANDED -> R.string.chat_ai_smart_reply_just_landed
        SmartReplyKey.HEY_HOWS_IT_GOING -> R.string.chat_ai_smart_reply_hey_hows_it_going
        SmartReplyKey.HI_THERE -> R.string.chat_ai_smart_reply_hi_there
        SmartReplyKey.HEY_GOOD_TO_SEE_YOU -> R.string.chat_ai_smart_reply_hey_good_to_see_you
        SmartReplyKey.YOURE_WELCOME -> R.string.chat_ai_smart_reply_youre_welcome
        SmartReplyKey.ANYTIME -> R.string.chat_ai_smart_reply_anytime
        SmartReplyKey.HAPPY_TO_HELP -> R.string.chat_ai_smart_reply_happy_to_help
        SmartReplyKey.NO_RUSH -> R.string.chat_ai_smart_reply_no_rush
        SmartReplyKey.SOUNDS_GOOD_SEE_YOU_SOON -> R.string.chat_ai_smart_reply_sounds_good_see_you_soon
        SmartReplyKey.OKAY_TAKE_YOUR_TIME -> R.string.chat_ai_smart_reply_okay_take_your_time
        SmartReplyKey.READY -> R.string.chat_ai_smart_reply_ready
        SmartReplyKey.SEE_YOU_SOON -> R.string.chat_ai_smart_reply_see_you_soon
        SmartReplyKey.SOUNDS_GOOD -> R.string.chat_ai_smart_reply_sounds_good
        SmartReplyKey.YES_IM_HERE -> R.string.chat_ai_smart_reply_yes_im_here
        SmartReplyKey.ONE_SEC_CHECKING -> R.string.chat_ai_smart_reply_one_sec_checking
        SmartReplyKey.SOUNDS_GOOD_EXCL -> R.string.chat_ai_smart_reply_sounds_good_excl
        SmartReplyKey.LET_ME_CHECK -> R.string.chat_ai_smart_reply_let_me_check
        SmartReplyKey.NOT_RIGHT_NOW_SORRY -> R.string.chat_ai_smart_reply_not_right_now_sorry
        SmartReplyKey.GOT_IT_THANKS -> R.string.chat_ai_smart_reply_got_it_thanks
        SmartReplyKey.ON_MY_WAY -> R.string.chat_ai_smart_reply_on_my_way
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
            ?: context.getString(R.string.chat_ai_resident_fallback)

        return when (bullet) {
            is ChatDigestBullet.Mention -> context.getString(
                R.string.chat_ai_digest_bullet_mention,
                isolatedSender(bullet.senderName),
                LocaleFormatters.isolateBidi(bullet.snippet, locale),
            )

            is ChatDigestBullet.TeleportWithRegion -> context.getString(
                R.string.chat_ai_digest_bullet_teleport_region,
                isolatedSender(bullet.senderName),
                LocaleFormatters.isolateBidi(bullet.regionHint, locale),
                LocaleFormatters.isolateBidi(bullet.snippet, locale),
            )

            is ChatDigestBullet.Teleport -> context.getString(
                R.string.chat_ai_digest_bullet_teleport,
                isolatedSender(bullet.senderName),
                LocaleFormatters.isolateBidi(bullet.snippet, locale),
            )

            is ChatDigestBullet.Question -> context.getString(
                R.string.chat_ai_digest_bullet_question,
                isolatedSender(bullet.senderName),
                LocaleFormatters.isolateBidi(bullet.snippet, locale),
            )

            is ChatDigestBullet.SpeakerTurn -> context.getString(
                R.string.chat_ai_digest_bullet_speaker_turn,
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
            ?: context.getString(R.string.chat_ai_resident_fallback)
        return context.getString(
            R.string.chat_ai_digest_bullet_speaker_turn,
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
                ?: context.getString(R.string.chat_ai_resident_fallback)
        } else {
            res.getQuantityString(
                R.plurals.chat_ai_catchup_speakers,
                summary.speakerCount,
                summary.speakerCount,
            )
        }

        val parts = ArrayList<String>(4)
        val _ = parts.add(
            res.getQuantityString(
                R.plurals.chat_ai_catchup_unread,
                summary.unreadCount,
                summary.unreadCount,
                speakerLabel,
            ),
        )
        if (summary.mentionCount > 0) {
            val _ = parts.add(
                res.getQuantityString(
                    R.plurals.chat_ai_digest_mentions_badge,
                    summary.mentionCount,
                    summary.mentionCount,
                ),
            )
        }
        if (summary.slurlCount > 0) {
            val _ = parts.add(
                res.getQuantityString(
                    R.plurals.chat_ai_digest_slurls_badge,
                    summary.slurlCount,
                    summary.slurlCount,
                ),
            )
        }
        if (summary.questionCount > 0) {
            val _ = parts.add(
                res.getQuantityString(
                    R.plurals.chat_ai_catchup_questions,
                    summary.questionCount,
                    summary.questionCount,
                ),
            )
        }

        val header = parts.joinToString(" · ")
        val isolatedHighlight = LocaleFormatters.isolateBidi(summary.highlightSnippet, locale)
        val combined = context.getString(R.string.chat_ai_catchup_line, header, isolatedHighlight)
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
