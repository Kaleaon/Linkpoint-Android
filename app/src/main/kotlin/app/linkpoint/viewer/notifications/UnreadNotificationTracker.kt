package app.linkpoint.viewer.notifications

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

/** Identifies a distinct chat conversation or channel for unread tracking and notification IDs. */
sealed class ConversationKey(
    val channel: ChatNotificationChannel,
    val stableKey: String,
) {
    val notificationId: Int
        get() = CONVERSATION_NOTIFICATION_ID_BASE + ((stableKey.hashCode() and 0x7FFFFFFF) % CONVERSATION_NOTIFICATION_ID_SPAN)

    data object LocalChat : ConversationKey(
        channel = ChatNotificationChannel.LOCAL_CHAT,
        stableKey = "local",
    )

    data class PrivateIm(
        val peerId: UUID?,
        val sessionId: UUID,
    ) : ConversationKey(
        channel = ChatNotificationChannel.PRIVATE_IM,
        stableKey = "im:$sessionId",
    )

    data class GroupChat(
        val groupId: UUID,
    ) : ConversationKey(
        channel = ChatNotificationChannel.GROUP_CHAT,
        stableKey = "group:$groupId",
    )

    companion object {
        const val CONVERSATION_NOTIFICATION_ID_BASE = 4000
        const val CONVERSATION_NOTIFICATION_ID_SPAN = 50_000
    }
}

/** Represents whichever chat view is currently visible inside the foreground Activity. */
sealed interface ActiveChatView {
    data object None : ActiveChatView
    data object LocalChat : ActiveChatView
    data class PrivateIm(val peerId: UUID?, val sessionId: UUID?) : ActiveChatView
    data class GroupChat(val groupId: UUID) : ActiveChatView

    fun matches(key: ConversationKey): Boolean = when (this) {
        None -> false

        LocalChat -> key is ConversationKey.LocalChat

        is PrivateIm -> key is ConversationKey.PrivateIm && (
            (sessionId != null && sessionId == key.sessionId) ||
                (peerId != null && peerId == key.peerId)
            )

        is GroupChat -> key is ConversationKey.GroupChat && groupId == key.groupId
    }
}

/** One unread message line retained for notification preview styling. */
data class UnreadMessageItem(
    val senderName: String,
    val text: String,
    val timestampMs: Long,
    val isGroupNotice: Boolean = false,
    val outgoing: Boolean = false,
) {
    fun formattedLine(includeSender: Boolean): String {
        val cleanText = text.trim()
        if (!includeSender && !outgoing) return cleanText
        val sender = senderName.trim()
        return if (sender.isEmpty()) cleanText else "$sender: $cleanText"
    }
}

/** Immutable snapshot of unread state for a single conversation. */
data class ConversationUnreadState(
    val key: ConversationKey,
    val title: String,
    val totalUnreadCount: Int,
    val recentMessages: List<UnreadMessageItem>,
    val lastTimestampMs: Long,
    val hasGroupNotice: Boolean,
)

/** Render-ready specification for one per-conversation Android notification. */
data class ConversationNotificationSpec(
    val key: ConversationKey,
    val channel: ChatNotificationChannel,
    val notificationId: Int,
    val title: String,
    val previewText: String,
    val inboxLines: List<String>,
    val unreadCount: Int,
    val timestampMs: Long,
    val deepLinkTarget: ChatDeepLinkTarget,
    val requestCode: Int,
    val messages: List<UnreadMessageItem> = emptyList(),
)

/** Render-ready specification for the channel's grouped summary notification. */
data class SummaryNotificationSpec(
    val channel: ChatNotificationChannel,
    val notificationId: Int,
    val title: String,
    val previewText: String,
    val inboxLines: List<String>,
    val conversationCount: Int,
    val totalUnreadCount: Int,
    val lastTimestampMs: Long,
    val deepLinkTarget: ChatDeepLinkTarget,
    val requestCode: Int,
)

/** Complete grouped notification update plan for a single [ChatNotificationChannel]. */
data class ChannelNotificationPlan(
    val channel: ChatNotificationChannel,
    val conversations: List<ConversationNotificationSpec>,
    val summary: SummaryNotificationSpec?,
    val cancelledNotificationIds: Set<Int>,
)

/**
 * Pure Kotlin unread aggregator and grouped-notification planner modeled after Lumiya's
 * `UnreadNotificationManager.java`.
 *
 * - Tracks unread messages per conversation whenever that conversation is not actively visible.
 * - Clears unread state automatically when the resident opens the conversation in the foreground.
 * - Builds per-conversation + summary notification specs per channel so Android groups them
 *   cleanly under `NotificationCompat` group keys.
 */
class UnreadNotificationTracker(
    private val maxRecentMessagesPerConversation: Int = DEFAULT_MAX_RECENT_MESSAGES,
    private val maxSummaryLines: Int = DEFAULT_MAX_SUMMARY_LINES,
) {
    private val lock = Any()
    private var appInForeground: Boolean = true
    private var activeChatView: ActiveChatView = ActiveChatView.None
    private val conversations = LinkedHashMap<ConversationKey, ConversationUnreadState>()

    private val _unreadCounts = MutableStateFlow<Map<ConversationKey, Int>>(emptyMap())
    val unreadCounts: StateFlow<Map<ConversationKey, Int>> = _unreadCounts.asStateFlow()

    private val _totalUnreadCount = MutableStateFlow(0)
    val totalUnreadCount: StateFlow<Int> = _totalUnreadCount.asStateFlow()

    fun isAppInForeground(): Boolean = synchronized(lock) { appInForeground }

    fun currentActiveChatView(): ActiveChatView = synchronized(lock) { activeChatView }

    fun isConversationVisible(key: ConversationKey): Boolean = synchronized(lock) {
        appInForeground && activeChatView.matches(key)
    }

    /**
     * Updates foreground state. Returning to foreground while already viewing a conversation
     * clears that conversation's unread state and returns any affected channel plan(s).
     */
    fun setAppInForeground(inForeground: Boolean): List<ChannelNotificationPlan> = synchronized(lock) {
        appInForeground = inForeground
        if (inForeground && activeChatView != ActiveChatView.None) {
            clearMatchingLocked(activeChatView)
        } else {
            emptyList()
        }
    }

    /**
     * Updates which chat view is currently active on screen. When the app is in the foreground,
     * any unread messages for the newly opened conversation are cleared immediately.
     */
    fun setActiveChatView(view: ActiveChatView): List<ChannelNotificationPlan> = synchronized(lock) {
        activeChatView = view
        if (appInForeground && view != ActiveChatView.None) {
            clearMatchingLocked(view)
        } else {
            emptyList()
        }
    }

    /**
     * Records an incoming message if its conversation is not currently visible to the resident.
     * Returns `true` if unread state was updated, or `false` if suppressed because the
     * conversation is actively visible.
     */
    fun recordIncomingMessage(
        key: ConversationKey,
        conversationTitle: String,
        senderName: String,
        text: String,
        timestampMs: Long,
        isGroupNotice: Boolean = false,
    ): Boolean = synchronized(lock) {
        if (appInForeground && activeChatView.matches(key)) {
            return false
        }
        val cleanText = text.trim()
        if (cleanText.isEmpty()) return false

        val cleanTitle = conversationTitle.trim().ifEmpty { defaultTitleFor(key) }
        val cleanSender = senderName.trim()
        val item = UnreadMessageItem(
            senderName = cleanSender,
            text = cleanText,
            timestampMs = timestampMs,
            isGroupNotice = isGroupNotice,
        )
        val existing = conversations[key]
        val updatedMessages = ((existing?.recentMessages.orEmpty()) + item)
            .takeLast(maxRecentMessagesPerConversation)
        val updatedState = ConversationUnreadState(
            key = key,
            title = cleanTitle,
            totalUnreadCount = (existing?.totalUnreadCount ?: 0) + 1,
            recentMessages = updatedMessages,
            lastTimestampMs = maxOf(existing?.lastTimestampMs ?: 0L, timestampMs),
            hasGroupNotice = (existing?.hasGroupNotice == true) || isGroupNotice,
        )
        conversations[key] = updatedState
        publishCountsLocked()
        true
    }

    /**
     * Appends an outgoing inline direct-reply to [key]'s recent message list without incrementing
     * unread counts, returning a render-ready [ConversationNotificationSpec] to update the
     * notification in place and clear Android's inline reply progress spinner.
     */
    fun recordOutgoingReply(
        key: ConversationKey,
        conversationTitle: String,
        senderName: String,
        text: String,
        timestampMs: Long,
    ): ConversationNotificationSpec = synchronized(lock) {
        val cleanText = text.trim()
        val existing = conversations[key]
        val cleanTitle = existing?.title?.takeIf { it.isNotBlank() }
            ?: conversationTitle.trim().ifEmpty { defaultTitleFor(key) }
        val cleanSender = senderName.trim().ifEmpty { "You" }
        val item = UnreadMessageItem(
            senderName = cleanSender,
            text = cleanText,
            timestampMs = timestampMs,
            isGroupNotice = false,
            outgoing = true,
        )
        val updatedMessages = ((existing?.recentMessages.orEmpty()) + item)
            .takeLast(maxRecentMessagesPerConversation)
        val updatedState = ConversationUnreadState(
            key = key,
            title = cleanTitle,
            totalUnreadCount = existing?.totalUnreadCount ?: 0,
            recentMessages = updatedMessages,
            lastTimestampMs = maxOf(existing?.lastTimestampMs ?: 0L, timestampMs),
            hasGroupNotice = existing?.hasGroupNotice == true,
        )
        conversations[key] = updatedState
        buildConversationSpecLocked(updatedState)
    }

    /** Clears unread state for a single [key] and returns the updated plan for its channel. */
    fun markConversationRead(key: ConversationKey): ChannelNotificationPlan? = synchronized(lock) {
        val removed = conversations.remove(key) ?: return null
        publishCountsLocked()
        val cancelled = linkedSetOf(removed.key.notificationId)
        val remaining = buildChannelPlanLocked(key.channel, extraCancelled = cancelled)
        remaining
    }

    /** Clears all unread state across all channels and returns every notification ID to cancel. */
    fun clearAll(): Set<Int> = synchronized(lock) {
        val cancelled = linkedSetOf<Int>()
        for (state in conversations.values) {
            cancelled += state.key.notificationId
        }
        for (channel in ChatNotificationChannel.entries) {
            cancelled += channel.summaryNotificationId
        }
        conversations.clear()
        publishCountsLocked()
        cancelled
    }

    /** Returns the unread count for [key], or 0 if none. */
    fun unreadCountFor(key: ConversationKey): Int = synchronized(lock) {
        conversations[key]?.totalUnreadCount ?: 0
    }

    /** Returns the total unread count across all conversations in [channel]. */
    fun unreadCountForChannel(channel: ChatNotificationChannel): Int = synchronized(lock) {
        conversations.values
            .filter { it.key.channel == channel }
            .sumOf { it.totalUnreadCount }
    }

    /** Builds the current grouped notification plan for [channel]. */
    fun buildChannelPlan(channel: ChatNotificationChannel): ChannelNotificationPlan = synchronized(lock) {
        buildChannelPlanLocked(channel, extraCancelled = emptySet())
    }

    private fun clearMatchingLocked(view: ActiveChatView): List<ChannelNotificationPlan> {
        val toRemove = conversations.keys.filter { view.matches(it) }
        if (toRemove.isEmpty()) return emptyList()

        val cancelledByChannel = LinkedHashMap<ChatNotificationChannel, MutableSet<Int>>()
        for (key in toRemove) {
            conversations.remove(key)
            cancelledByChannel.getOrPut(key.channel) { linkedSetOf() }.add(key.notificationId)
        }
        publishCountsLocked()
        return cancelledByChannel.map { (channel, cancelledIds) ->
            buildChannelPlanLocked(channel, extraCancelled = cancelledIds)
        }
    }

    private fun buildChannelPlanLocked(
        channel: ChatNotificationChannel,
        extraCancelled: Set<Int>,
    ): ChannelNotificationPlan {
        val states = conversations.values
            .filter { it.key.channel == channel }
            .sortedByDescending { it.lastTimestampMs }

        if (states.isEmpty()) {
            val cancelled = linkedSetOf<Int>()
            cancelled.addAll(extraCancelled)
            cancelled.add(channel.summaryNotificationId)
            return ChannelNotificationPlan(
                channel = channel,
                conversations = emptyList(),
                summary = null,
                cancelledNotificationIds = cancelled,
            )
        }

        val conversationSpecs = states.map { state -> buildConversationSpecLocked(state) }

        val totalUnread = states.sumOf { it.totalUnreadCount }
        val summaryTarget = summaryDeepLinkFor(channel, conversationSpecs)
        val summaryLines = conversationSpecs.take(maxSummaryLines).map { spec ->
            if (channel == ChatNotificationChannel.LOCAL_CHAT) {
                spec.previewText
            } else {
                "${spec.title}: ${spec.previewText}"
            }
        }
        val summaryTitle = summaryTitleFor(channel, totalUnread)
        val summaryPreview = if (conversationSpecs.size == 1) {
            conversationSpecs.first().let { "${it.title}: ${it.previewText}" }
        } else {
            "$totalUnread unread across ${conversationSpecs.size} conversations"
        }

        val summary = SummaryNotificationSpec(
            channel = channel,
            notificationId = channel.summaryNotificationId,
            title = summaryTitle,
            previewText = summaryPreview.take(MAX_PREVIEW_CHARS),
            inboxLines = summaryLines.map { it.take(MAX_LINE_CHARS) },
            conversationCount = conversationSpecs.size,
            totalUnreadCount = totalUnread,
            lastTimestampMs = states.maxOf { it.lastTimestampMs },
            deepLinkTarget = summaryTarget,
            requestCode = ChatNotificationDeepLink.requestCodeFor(summaryTarget),
        )

        return ChannelNotificationPlan(
            channel = channel,
            conversations = conversationSpecs,
            summary = summary,
            cancelledNotificationIds = extraCancelled,
        )
    }

    private fun buildConversationSpecLocked(state: ConversationUnreadState): ConversationNotificationSpec {
        val includeSender = state.key !is ConversationKey.PrivateIm
        val lines = state.recentMessages.map { it.formattedLine(includeSender = includeSender) }
        val latestPreview = lines.lastOrNull().orEmpty()
        val deepLink = deepLinkFor(state)
        return ConversationNotificationSpec(
            key = state.key,
            channel = state.key.channel,
            notificationId = state.key.notificationId,
            title = state.title,
            previewText = latestPreview.take(MAX_PREVIEW_CHARS),
            inboxLines = lines.map { it.take(MAX_LINE_CHARS) },
            unreadCount = state.totalUnreadCount,
            timestampMs = state.lastTimestampMs,
            deepLinkTarget = deepLink,
            requestCode = ChatNotificationDeepLink.requestCodeFor(deepLink),
            messages = state.recentMessages,
        )
    }

    private fun deepLinkFor(state: ConversationUnreadState): ChatDeepLinkTarget = when (val key = state.key) {
        ConversationKey.LocalChat -> ChatDeepLinkTarget.LocalChat

        is ConversationKey.PrivateIm -> ChatDeepLinkTarget.PrivateIm(
            peerId = key.peerId,
            sessionId = key.sessionId,
            peerName = state.title,
        )

        is ConversationKey.GroupChat -> ChatDeepLinkTarget.GroupChat(
            groupId = key.groupId,
            groupName = state.title,
            showNotices = state.hasGroupNotice,
        )
    }

    private fun summaryDeepLinkFor(
        channel: ChatNotificationChannel,
        specs: List<ConversationNotificationSpec>,
    ): ChatDeepLinkTarget {
        if (specs.size == 1) return specs.first().deepLinkTarget
        return when (channel) {
            ChatNotificationChannel.LOCAL_CHAT -> ChatDeepLinkTarget.LocalChat
            ChatNotificationChannel.PRIVATE_IM -> ChatDeepLinkTarget.MessagesList
            ChatNotificationChannel.GROUP_CHAT -> ChatDeepLinkTarget.GroupsList
        }
    }

    private fun summaryTitleFor(channel: ChatNotificationChannel, totalUnread: Int): String = when (channel) {
        ChatNotificationChannel.LOCAL_CHAT ->
            if (totalUnread == 1) "1 new local chat message" else "$totalUnread new local chat messages"

        ChatNotificationChannel.GROUP_CHAT ->
            if (totalUnread == 1) "1 new group message" else "$totalUnread new group messages"

        ChatNotificationChannel.PRIVATE_IM ->
            if (totalUnread == 1) "1 new instant message" else "$totalUnread new instant messages"
    }

    private fun defaultTitleFor(key: ConversationKey): String = when (key) {
        ConversationKey.LocalChat -> "Local Chat"
        is ConversationKey.PrivateIm -> "Instant Message"
        is ConversationKey.GroupChat -> "Group Chat"
    }

    private fun publishCountsLocked() {
        val snapshot = LinkedHashMap<ConversationKey, Int>(conversations.size)
        var total = 0
        for ((key, state) in conversations) {
            snapshot[key] = state.totalUnreadCount
            total += state.totalUnreadCount
        }
        _unreadCounts.value = snapshot
        _totalUnreadCount.value = total
    }

    companion object {
        const val DEFAULT_MAX_RECENT_MESSAGES = 8
        const val DEFAULT_MAX_SUMMARY_LINES = 6
        private const val MAX_PREVIEW_CHARS = 240
        private const val MAX_LINE_CHARS = 280
    }
}
