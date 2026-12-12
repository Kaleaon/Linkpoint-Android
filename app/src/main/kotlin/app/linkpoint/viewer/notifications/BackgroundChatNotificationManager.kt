package app.linkpoint.viewer.notifications

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import androidx.core.content.ContextCompat
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.GroupChatEntry
import app.linkpoint.core.model.GroupNotice
import app.linkpoint.core.net.Messages
import app.linkpoint.viewer.R
import kotlinx.coroutines.flow.StateFlow
import java.util.UUID

/** Abstraction for posting/cancelling grouped Android chat notifications, enabling deterministic unit tests. */
interface NotificationPoster {
    fun canPostNotifications(): Boolean
    fun ensureChannels()
    fun postConversation(spec: ConversationNotificationSpec)
    fun postSummary(spec: SummaryNotificationSpec)
    fun cancel(notificationId: Int)
    fun postDirectReplySent(request: DirectReplyRequest, senderName: String, timestampMs: Long) {}
    fun postDirectReplyDisconnected(request: DirectReplyRequest) {}
}

/**
 * Production [NotificationPoster] backed by Android's [NotificationManager] and `NotificationCompat`.
 * Respects Android 13+ `POST_NOTIFICATIONS` runtime permission and system notification toggles
 * without crashing if denied or revoked.
 */
class AndroidNotificationPoster(
    private val context: Context,
) : NotificationPoster {
    private val notificationManager: NotificationManager?
        get() = context.getSystemService(NotificationManager::class.java)

    override fun canPostNotifications(): Boolean {
        val nm = notificationManager ?: return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return false
        }
        return runCatching { nm.areNotificationsEnabled() }.getOrDefault(true)
    }

    override fun ensureChannels() {
        ChatNotificationChannelManager.ensureChannels(context, notificationManager)
    }

    override fun postConversation(spec: ConversationNotificationSpec) {
        if (!canPostNotifications()) return
        val nm = notificationManager ?: return
        val _ = runCatching { nm.notify(spec.notificationId, buildConversationNotification(spec)) }
    }

    override fun postSummary(spec: SummaryNotificationSpec) {
        if (!canPostNotifications()) return
        val nm = notificationManager ?: return
        val _ = runCatching { nm.notify(spec.notificationId, buildSummaryNotification(spec)) }
    }

    override fun cancel(notificationId: Int) {
        val nm = notificationManager ?: return
        val _ = runCatching { nm.cancel(notificationId) }
    }

    override fun postDirectReplySent(
        request: DirectReplyRequest,
        senderName: String,
        timestampMs: Long,
    ) {
        if (!canPostNotifications()) return
        val nm = notificationManager ?: return
        val _ = runCatching {
            nm.notify(
                request.notificationId,
                buildDirectReplySentNotification(request, senderName, timestampMs),
            )
        }
    }

    override fun postDirectReplyDisconnected(request: DirectReplyRequest) {
        if (!canPostNotifications()) return
        val nm = notificationManager ?: return
        val _ = runCatching {
            nm.notify(
                request.notificationId,
                buildDirectReplyDisconnectedNotification(request),
            )
        }
    }

    private fun buildConversationNotification(spec: ConversationNotificationSpec): Notification {
        val contentIntent = ChatNotificationDeepLink.createPendingIntent(
            context = context,
            target = spec.deepLinkTarget,
            requestCode = spec.requestCode,
        )
        val builder = NotificationCompat.Builder(context, spec.channel.channelId)
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle(spec.title)
            .setContentText(spec.previewText)
            .setWhen(spec.timestampMs)
            .setShowWhen(true)
            .setNumber(spec.unreadCount)
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setGroup(spec.channel.groupKey)
        if (contentIntent != null) {
            builder.setContentIntent(contentIntent)
        }

        val replyTarget = directReplyTargetFor(spec)
        if (replyTarget != null) {
            builder.setStyle(buildMessagingStyle(spec))
            ChatDirectReply.buildReplyAction(
                context = context,
                target = replyTarget,
                notificationId = spec.notificationId,
                channelId = spec.channel.channelId,
                groupKey = spec.channel.groupKey,
            )?.let { builder.addAction(it) }
        } else if (spec.inboxLines.size <= 1) {
            val fullText = spec.inboxLines.firstOrNull() ?: spec.previewText
            builder.setStyle(NotificationCompat.BigTextStyle().bigText(fullText.take(1000)))
        } else {
            val inbox = NotificationCompat.InboxStyle()
                .setBigContentTitle(spec.title)
                .setSummaryText(formatUnreadMessagesLabel(spec.unreadCount))
            for (line in spec.inboxLines) {
                inbox.addLine(line)
            }
            builder.setStyle(inbox)
        }
        return builder.build()
    }

    private fun buildDirectReplySentNotification(
        request: DirectReplyRequest,
        senderName: String,
        timestampMs: Long,
    ): Notification {
        val deepLink = request.target.toDeepLinkTarget()
        val contentIntent = ChatNotificationDeepLink.createPendingIntent(
            context = context,
            target = deepLink,
            requestCode = ChatNotificationDeepLink.requestCodeFor(deepLink),
        )
        val selfPerson = Person.Builder()
            .setName(senderName.ifBlank { resolveSelfReplyLabel() })
            .build()
        val isGroup = request.target is DirectReplyTarget.GroupChat
        val style = NotificationCompat.MessagingStyle(selfPerson)
            .setConversationTitle(request.target.conversationTitle)
            .setGroupConversation(isGroup)
            .addMessage(request.replyText, timestampMs, selfPerson)

        val builder = NotificationCompat.Builder(context, request.channelId)
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle(request.target.conversationTitle)
            .setContentText(request.replyText)
            .setStyle(style)
            .setWhen(timestampMs)
            .setShowWhen(true)
            .setOnlyAlertOnce(true)
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setGroup(request.groupKey)
        if (contentIntent != null) {
            builder.setContentIntent(contentIntent)
        }
        ChatDirectReply.buildReplyAction(
            context = context,
            target = request.target,
            notificationId = request.notificationId,
            channelId = request.channelId,
            groupKey = request.groupKey,
        )?.let { builder.addAction(it) }
        return builder.build()
    }

    private fun buildDirectReplyDisconnectedNotification(request: DirectReplyRequest): Notification {
        val deepLink = request.target.toDeepLinkTarget()
        val reconnectIntent = ChatNotificationDeepLink.createPendingIntent(
            context = context,
            target = deepLink,
            requestCode = ChatNotificationDeepLink.requestCodeFor(deepLink) + 1,
            reconnect = true,
        )
        val failureText = runCatching { context.getString(R.string.notif_direct_reply_disconnected_text) }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?: "Reply not sent — disconnected. Tap to reconnect."
        val reconnectLabel = runCatching { context.getString(R.string.notif_direct_reply_disconnected_action) }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?: "Reconnect"
        val builder = NotificationCompat.Builder(context, request.channelId)
            .setSmallIcon(android.R.drawable.stat_notify_error)
            .setContentTitle(request.target.conversationTitle)
            .setContentText(failureText)
            .setStyle(NotificationCompat.BigTextStyle().bigText(failureText))
            .setWhen(System.currentTimeMillis())
            .setShowWhen(true)
            .setOnlyAlertOnce(true)
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_ERROR)
            .setGroup(request.groupKey)
        if (reconnectIntent != null) {
            builder.setContentIntent(reconnectIntent)
            builder.addAction(
                android.R.drawable.ic_popup_sync,
                reconnectLabel,
                reconnectIntent,
            )
        }
        return builder.build()
    }

    private fun directReplyTargetFor(spec: ConversationNotificationSpec): DirectReplyTarget? = when (val key = spec.key) {
        ConversationKey.LocalChat -> null

        is ConversationKey.PrivateIm -> DirectReplyTarget.PrivateIm(
            peerId = key.peerId,
            sessionId = key.sessionId,
            peerName = spec.title,
        )

        is ConversationKey.GroupChat -> DirectReplyTarget.GroupChat(
            groupId = key.groupId,
            groupName = spec.title,
        )
    }

    private fun buildMessagingStyle(spec: ConversationNotificationSpec): NotificationCompat.MessagingStyle {
        val selfPerson = Person.Builder()
            .setName(resolveSelfReplyLabel())
            .build()
        val isGroup = spec.key is ConversationKey.GroupChat
        val style = NotificationCompat.MessagingStyle(selfPerson)
            .setConversationTitle(spec.title)
            .setGroupConversation(isGroup)

        if (spec.messages.isNotEmpty()) {
            for (msg in spec.messages) {
                val sender = if (msg.outgoing) {
                    selfPerson
                } else {
                    Person.Builder()
                        .setName(msg.senderName.ifBlank { spec.title })
                        .build()
                }
                style.addMessage(msg.text, msg.timestampMs, sender)
            }
        } else {
            val fallbackSender = Person.Builder().setName(spec.title).build()
            val lines = spec.inboxLines.ifEmpty { listOf(spec.previewText) }
            for (line in lines) {
                style.addMessage(line, spec.timestampMs, fallbackSender)
            }
        }
        return style
    }

    private fun resolveSelfReplyLabel(): String = runCatching { context.getString(R.string.notif_direct_reply_you) }
        .getOrNull()
        ?.takeIf { it.isNotBlank() }
        ?: "You"

    private fun buildSummaryNotification(summary: SummaryNotificationSpec): Notification {
        val contentIntent = ChatNotificationDeepLink.createPendingIntent(
            context = context,
            target = summary.deepLinkTarget,
            requestCode = summary.requestCode,
        )
        val title = formatSummaryTitle(summary.channel, summary.totalUnreadCount)
        val inbox = NotificationCompat.InboxStyle()
            .setBigContentTitle(title)
            .setSummaryText(formatConversationCountLabel(summary.conversationCount))
        for (line in summary.inboxLines) {
            inbox.addLine(line)
        }
        val builder = NotificationCompat.Builder(context, summary.channel.channelId)
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle(title)
            .setContentText(summary.previewText)
            .setStyle(inbox)
            .setWhen(summary.lastTimestampMs)
            .setShowWhen(true)
            .setNumber(summary.totalUnreadCount)
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setGroup(summary.channel.groupKey)
            .setGroupSummary(true)
            .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
        if (contentIntent != null) {
            builder.setContentIntent(contentIntent)
        }
        return builder.build()
    }

    private fun formatSummaryTitle(channel: ChatNotificationChannel, count: Int): String {
        val pluralRes = when (channel) {
            ChatNotificationChannel.LOCAL_CHAT -> R.plurals.notif_summary_local_chat
            ChatNotificationChannel.GROUP_CHAT -> R.plurals.notif_summary_group_chat
            ChatNotificationChannel.PRIVATE_IM -> R.plurals.notif_summary_private_im
        }
        return runCatching { context.resources.getQuantityString(pluralRes, count, count) }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?: "$count unread messages"
    }

    private fun formatUnreadMessagesLabel(count: Int): String = runCatching { context.resources.getQuantityString(R.plurals.notif_unread_messages, count, count) }
        .getOrNull()
        ?.takeIf { it.isNotBlank() }
        ?: if (count == 1) "1 unread message" else "$count unread messages"

    private fun formatConversationCountLabel(count: Int): String = runCatching { context.resources.getQuantityString(R.plurals.notif_conversation_count, count, count) }
        .getOrNull()
        ?.takeIf { it.isNotBlank() }
        ?: if (count == 1) "1 conversation" else "$count conversations"
}

/**
 * Coordinates Lumiya-style background chat notification delivery across `localChat`, `groupChat`,
 * and `privateIM` channels:
 * - Tracks unread messages per conversation whenever the conversation is not actively visible.
 * - Posts grouped Android notifications (per-conversation + summary) when backgrounded.
 * - Attaches immutable deep-link `PendingIntent`s to open the exact conversation when tapped.
 * - Clears notifications automatically when the resident opens the conversation or logs out.
 */
class BackgroundChatNotificationManager(
    private val context: Context,
    val tracker: UnreadNotificationTracker = UnreadNotificationTracker(),
    private val poster: NotificationPoster = AndroidNotificationPoster(context),
) {
    val unreadCounts: StateFlow<Map<ConversationKey, Int>> get() = tracker.unreadCounts
    val totalUnreadCount: StateFlow<Int> get() = tracker.totalUnreadCount

    fun ensureChannels() {
        poster.ensureChannels()
    }

    fun setAppInForeground(inForeground: Boolean) {
        val affectedPlans = tracker.setAppInForeground(inForeground)
        for (plan in affectedPlans) {
            applyPlan(plan, allowPost = !inForeground)
        }
    }

    fun setActiveChatView(view: ActiveChatView) {
        val affectedPlans = tracker.setActiveChatView(view)
        for (plan in affectedPlans) {
            applyPlan(plan, allowPost = !tracker.isAppInForeground())
        }
    }

    fun onIncomingChatEntry(
        entry: ChatEntry,
        selfId: UUID?,
        notifyImGroup: Boolean,
        notifyLocalChat: Boolean,
    ) {
        if (entry.outgoing) return
        when (entry.kind) {
            ChatKind.IM -> {
                val peerId = entry.fromId
                val sessionId = entry.sessionId
                    ?: if (selfId != null && peerId != null) {
                        Messages.imSessionId(selfId, peerId)
                    } else {
                        peerId
                            ?: return
                    }
                val key = ConversationKey.PrivateIm(peerId = peerId, sessionId = sessionId)
                val title = entry.fromName.ifBlank { "Resident" }
                val updated = tracker.recordIncomingMessage(
                    key = key,
                    conversationTitle = title,
                    senderName = title,
                    text = entry.text,
                    timestampMs = entry.timestampMs,
                )
                if (updated && !tracker.isAppInForeground() && notifyImGroup) {
                    applyPlan(tracker.buildChannelPlan(ChatNotificationChannel.PRIVATE_IM), allowPost = true)
                }
            }

            ChatKind.OBJECT_IM -> {
                val updated = tracker.recordIncomingMessage(
                    key = ConversationKey.LocalChat,
                    conversationTitle = localChatTitle(),
                    senderName = entry.fromName.ifBlank { "Object" },
                    text = entry.text,
                    timestampMs = entry.timestampMs,
                )
                if (updated && !tracker.isAppInForeground() && (notifyImGroup || notifyLocalChat)) {
                    applyPlan(tracker.buildChannelPlan(ChatNotificationChannel.LOCAL_CHAT), allowPost = true)
                }
            }

            ChatKind.LOCAL -> {
                val updated = tracker.recordIncomingMessage(
                    key = ConversationKey.LocalChat,
                    conversationTitle = localChatTitle(),
                    senderName = entry.fromName.ifBlank { "Resident" },
                    text = entry.text,
                    timestampMs = entry.timestampMs,
                )
                if (updated && !tracker.isAppInForeground() && notifyLocalChat) {
                    applyPlan(tracker.buildChannelPlan(ChatNotificationChannel.LOCAL_CHAT), allowPost = true)
                }
            }

            ChatKind.SYSTEM -> Unit
        }
    }

    fun onIncomingGroupChat(
        entry: GroupChatEntry,
        groupName: String,
        notifyImGroup: Boolean,
    ) {
        if (entry.outgoing) return
        val key = ConversationKey.GroupChat(entry.groupId)
        val title = groupName.trim().ifEmpty { "Group" }
        val updated = tracker.recordIncomingMessage(
            key = key,
            conversationTitle = title,
            senderName = entry.fromName.ifBlank { "Resident" },
            text = entry.text,
            timestampMs = entry.timestampMs,
            isGroupNotice = false,
        )
        if (updated && !tracker.isAppInForeground() && notifyImGroup) {
            applyPlan(tracker.buildChannelPlan(ChatNotificationChannel.GROUP_CHAT), allowPost = true)
        }
    }

    fun onIncomingGroupNotice(
        notice: GroupNotice,
        notifyImGroup: Boolean,
    ) {
        val key = ConversationKey.GroupChat(notice.groupId)
        val title = notice.groupName.trim().takeIf { it.isNotEmpty() && it != "—" } ?: "Group"
        val noticeText = buildString {
            val subject = notice.subject.trim()
            val body = notice.body.trim()
            if (subject.isNotEmpty()) append("[Notice] ").append(subject)
            if (body.isNotEmpty()) {
                if (isNotEmpty()) append(" — ")
                append(body)
            }
            if (isEmpty()) append("[Group Notice]")
        }
        val updated = tracker.recordIncomingMessage(
            key = key,
            conversationTitle = title,
            senderName = notice.senderName.ifBlank { title },
            text = noticeText,
            timestampMs = notice.timestampMs,
            isGroupNotice = true,
        )
        if (updated && !tracker.isAppInForeground() && notifyImGroup) {
            applyPlan(tracker.buildChannelPlan(ChatNotificationChannel.GROUP_CHAT), allowPost = true)
        }
    }

    fun markConversationRead(key: ConversationKey) {
        val plan = tracker.markConversationRead(key) ?: return
        applyPlan(plan, allowPost = !tracker.isAppInForeground())
    }

    /**
     * Records a sent inline direct-reply and immediately updates the conversation notification
     * so Android clears the inline reply progress indicator. Returns `true` if updated via the
     * tracker's matching notification ID, or `false` if the notification originated elsewhere.
     */
    fun onDirectReplySent(
        request: DirectReplyRequest,
        senderName: String,
        timestampMs: Long = System.currentTimeMillis(),
    ): Boolean {
        val key = request.target.toConversationKey() ?: return false
        val hasTrackedConversation = tracker.unreadCountFor(key) > 0 || key.notificationId == request.notificationId
        if (!hasTrackedConversation) return false
        val updatedSpec = tracker.recordOutgoingReply(
            key = key,
            conversationTitle = request.target.conversationTitle,
            senderName = senderName,
            text = request.replyText,
            timestampMs = timestampMs,
        )
        if (!poster.canPostNotifications()) return true
        poster.ensureChannels()
        if (updatedSpec.notificationId == request.notificationId) {
            poster.postConversation(updatedSpec)
        } else {
            poster.postDirectReplySent(request, senderName, timestampMs)
        }
        return true
    }

    /** Updates the notification with a concise disconnected failure state and tap-to-reconnect deep link. */
    fun onDirectReplyDisconnected(request: DirectReplyRequest) {
        if (!poster.canPostNotifications()) return
        poster.ensureChannels()
        poster.postDirectReplyDisconnected(request)
    }

    fun clearAll() {
        val cancelledIds = tracker.clearAll()
        for (id in cancelledIds) {
            poster.cancel(id)
        }
    }

    private fun applyPlan(plan: ChannelNotificationPlan, allowPost: Boolean) {
        for (id in plan.cancelledNotificationIds) {
            poster.cancel(id)
        }
        if (!allowPost || plan.conversations.isEmpty()) return
        if (!poster.canPostNotifications()) return

        poster.ensureChannels()
        for (spec in plan.conversations) {
            poster.postConversation(spec)
        }
        plan.summary?.let { summary ->
            poster.postSummary(summary)
        }
    }

    private fun localChatTitle(): String = runCatching { context.getString(R.string.notif_channel_local_chat_name) }
        .getOrNull()
        ?.takeIf { it.isNotBlank() }
        ?: ChatNotificationChannel.LOCAL_CHAT.fallbackName
}
