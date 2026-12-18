package app.linkpoint.viewer

import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.ConferenceChatEntry
import app.linkpoint.core.model.GroupChatEntry
import java.util.UUID

/**
 * Localized fallback titles the host supplies from string resources, so
 * the mapper never hardcodes display language. These mirror the
 * background notification fallbacks for the same arrivals.
 */
data class QuickReplyToastFallbacks(
    val resident: String,
    val group: String,
    val conference: String,
    val member: String,
)

/**
 * One live arrival mapped for [QuickReplyToastController.offer]:
 * the policy [candidate], the toast [title] and [text], and the
 * [replyTargetId] a quick reply is sent to (the peer for a private IM,
 * the group for group chat, the session for a conference).
 * [sourceEntryId] lets the host dedupe re-emitted entry lists.
 */
data class QuickReplyToastArrival(
    val candidate: QuickReplyToastCandidate,
    val title: String,
    val text: String,
    val replyTargetId: UUID?,
    val sourceEntryId: Long,
)

/**
 * Maps live chat entries to quick-reply toast arrivals, mirroring the
 * identity and title rules [BackgroundNotificationManager] already
 * uses for the same messages (`im:<uuid>`, `group:<uuid>`,
 * `conference:<uuid>` conversation keys), so the foreground toast and
 * the background notification agree on which conversation a message
 * belongs to and the host's open/muted/bubble key sets apply to both.
 *
 * Only arrivals a resident can actually answer become toasts: private
 * IMs, group chat, and conference chat. Local chat, system lines, and
 * object IMs (no resident to reply to) map to null, as do outgoing,
 * historical (history replay), and blank-text entries. Suppression
 * beyond that (Do Not Disturb, muted, already open, stale) stays with
 * [QuickReplyToastPolicy]; this mapper only shapes the arrival.
 */
object QuickReplyToastArrivalMapper {

    fun fromChatEntry(
        entry: ChatEntry,
        fallbacks: QuickReplyToastFallbacks,
        selfId: UUID?,
        nowMs: Long,
    ): QuickReplyToastArrival? {
        if (entry.kind != ChatKind.IM) return null
        if (entry.outgoing || entry.isHistorical) return null
        val text = entry.text.trim()
        if (text.isEmpty()) return null
        val title = entry.fromName.trim()
            .ifBlank { entry.peerName?.trim().orEmpty() }
            .ifBlank { fallbacks.resident }
        val targetId = entry.fromId ?: entry.sessionId
        val conversationKey = targetId?.let { "im:$it" }
            ?: "im:name:${title.lowercase()}"
        return QuickReplyToastArrival(
            candidate = QuickReplyToastCandidate(
                kind = QuickReplyToastKind.PRIVATE_IM,
                conversationKey = conversationKey,
                senderId = entry.fromId?.toString(),
                messageTimestampMs = entry.timestampMs.takeIf { it > 0L } ?: nowMs,
                fromSelf = selfId != null && entry.fromId == selfId,
            ),
            title = title,
            text = text,
            replyTargetId = entry.fromId,
            sourceEntryId = entry.id,
        )
    }

    fun fromGroupChatEntry(
        entry: GroupChatEntry,
        groupName: String,
        fallbacks: QuickReplyToastFallbacks,
        selfId: UUID?,
        nowMs: Long,
    ): QuickReplyToastArrival? {
        if (entry.outgoing || entry.isHistorical) return null
        val text = entry.text.trim()
        if (text.isEmpty()) return null
        val sender = entry.fromName.trim().ifBlank { fallbacks.member }
        return QuickReplyToastArrival(
            candidate = QuickReplyToastCandidate(
                kind = QuickReplyToastKind.GROUP_IM,
                conversationKey = "group:${entry.groupId}",
                senderId = entry.fromId?.toString(),
                messageTimestampMs = entry.timestampMs.takeIf { it > 0L } ?: nowMs,
                fromSelf = selfId != null && entry.fromId == selfId,
            ),
            title = groupName.trim().ifBlank { fallbacks.group },
            text = "$sender: $text",
            replyTargetId = entry.groupId,
            sourceEntryId = entry.id,
        )
    }

    fun fromConferenceChatEntry(
        entry: ConferenceChatEntry,
        conferenceTitle: String,
        fallbacks: QuickReplyToastFallbacks,
        selfId: UUID?,
        nowMs: Long,
    ): QuickReplyToastArrival? {
        if (entry.outgoing) return null
        val text = entry.text.trim()
        if (text.isEmpty()) return null
        val sender = entry.fromName.trim().ifBlank { fallbacks.resident }
        return QuickReplyToastArrival(
            candidate = QuickReplyToastCandidate(
                kind = QuickReplyToastKind.CONFERENCE_IM,
                conversationKey = "conference:${entry.sessionId}",
                senderId = entry.fromId?.toString(),
                messageTimestampMs = entry.timestampMs.takeIf { it > 0L } ?: nowMs,
                fromSelf = selfId != null && entry.fromId == selfId,
            ),
            title = conferenceTitle.trim().ifBlank { fallbacks.conference },
            text = "$sender: $text",
            replyTargetId = entry.sessionId,
            sourceEntryId = entry.id,
        )
    }
}
