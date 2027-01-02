package app.linkpoint.viewer.ui

import app.linkpoint.viewer.ChatDraftKey
import app.linkpoint.viewer.ChatDraftStore

const val QUOTE_REPLY_MAX_EXCERPT_CHARS: Int = 140

private val COLLAPSE_WHITESPACE_REGEX = Regex("""\s+""")
private val MENTION_FOLLOWING_PUNCTUATION = setOf(',', '.', ':', ';', '!', '?', ')', ']', '}', '>')

/**
 * Formats a Markdown-style quote block for [bodyText] and prepends it to [existingDraft].
 *
 * Collapses newlines and consecutive whitespace, trims surrounding whitespace, truncates long
 * excerpts to [maxExcerptChars], omits [senderName] whenever [namesHidden] is true or the name
 * is blank, and preserves any text already typed in [existingDraft].
 */
fun formatQuoteReplyDraft(
    existingDraft: String,
    senderName: String,
    bodyText: String,
    namesHidden: Boolean = false,
    maxExcerptChars: Int = QUOTE_REPLY_MAX_EXCERPT_CHARS,
): String {
    val normalizedBody = bodyText.replace(COLLAPSE_WHITESPACE_REGEX, " ").trim()
    if (normalizedBody.isEmpty()) return existingDraft

    val limit = maxExcerptChars.coerceAtLeast(1)
    val excerpt = when {
        normalizedBody.length <= limit -> normalizedBody
        limit == 1 -> normalizedBody.take(1)
        else -> normalizedBody.take(limit - 1).trimEnd() + "…"
    }

    val cleanSender = if (namesHidden) {
        ""
    } else {
        senderName.replace(COLLAPSE_WHITESPACE_REGEX, " ").trim()
    }
    val quoteLine = if (cleanSender.isNotEmpty()) {
        "> $cleanSender: $excerpt"
    } else {
        "> $excerpt"
    }

    return if (existingDraft.isBlank()) {
        "$quoteLine\n"
    } else {
        "$quoteLine\n${existingDraft.trimStart('\r', '\n')}"
    }
}

/**
 * Appends an `@<senderName> ` mention token to [existingDraft], matching
 * [app.linkpoint.core.chat.ChatMentionMatcher.applyMention].
 *
 * Returns [existingDraft] unchanged when [namesHidden] is true, [senderName] is blank, or the
 * draft already contains a mention of [senderName].
 */
fun insertMentionIntoDraft(
    existingDraft: String,
    senderName: String,
    namesHidden: Boolean = false,
): String {
    if (namesHidden) return existingDraft
    val cleanName = senderName.replace(COLLAPSE_WHITESPACE_REGEX, " ").trim()
    if (cleanName.isEmpty()) return existingDraft

    val mentionToken = "@$cleanName"
    if (containsMentionToken(existingDraft, mentionToken)) {
        return existingDraft
    }

    return when {
        existingDraft.isBlank() -> "$mentionToken "
        existingDraft.last().isWhitespace() -> "$existingDraft$mentionToken "
        else -> "$existingDraft $mentionToken "
    }
}

fun appendQuoteReplyToDraft(
    drafts: ChatDraftStore,
    key: ChatDraftKey,
    target: ChatMessageActionTarget,
) {
    drafts.setDraft(
        key = key,
        text = formatQuoteReplyDraft(
            existingDraft = drafts.draftFor(key),
            senderName = target.senderName,
            bodyText = target.bodyText,
            namesHidden = target.namesHidden,
        ),
    )
}

fun appendMentionSenderToDraft(
    drafts: ChatDraftStore,
    key: ChatDraftKey,
    target: ChatMessageActionTarget,
) {
    drafts.setDraft(
        key = key,
        text = insertMentionIntoDraft(
            existingDraft = drafts.draftFor(key),
            senderName = target.senderName,
            namesHidden = target.namesHidden,
        ),
    )
}

private fun containsMentionToken(draft: String, mentionToken: String): Boolean {
    if (draft.isEmpty()) return false
    var searchStart = 0
    while (searchStart <= draft.length - mentionToken.length) {
        val index = draft.indexOf(mentionToken, startIndex = searchStart, ignoreCase = true)
        if (index < 0) return false
        val beforeOk = index == 0 || draft[index - 1].isWhitespace()
        val endIndex = index + mentionToken.length
        val afterOk = endIndex == draft.length ||
            draft[endIndex].isWhitespace() ||
            draft[endIndex] in MENTION_FOLLOWING_PUNCTUATION
        if (beforeOk && afterOk) return true
        searchStart = index + 1
    }
    return false
}
