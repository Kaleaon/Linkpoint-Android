package app.linkpoint.viewer

import java.util.UUID

/**
 * Pure-Kotlin in-memory unread aggregator modeled on Lumiya's `UnreadNotificationManager`.
 *
 * Appends incoming messages without overwriting earlier unread lines, retains up to
 * [MAX_INBOX_LINES] recent lines per card while tracking the exact [UnreadConversationSnapshot.totalUnreadCount],
 * and supports per-conversation clearing as well as individual world-alert resolution.
 */
class UnreadNotificationStore(
    private val allocator: NotificationIdAllocator = NotificationIdAllocator(),
) {
    private data class MutableConversation(
        val conversationKey: String,
        val notificationId: Int,
        var baseChannel: BackgroundNotificationChannel,
        var deliveryChannel: BackgroundNotificationChannel,
        var title: String,
        var deepLink: NotificationDeepLink,
        var totalUnreadCount: Int = 0,
        val lines: ArrayDeque<UnreadLine> = ArrayDeque(),
        val burstLines: ArrayDeque<UnreadLine> = ArrayDeque(),
        var replyPeerId: UUID? = null,
        var replySessionId: UUID? = null,
        var accountScope: String? = null,
    )

    private val conversations = LinkedHashMap<String, MutableConversation>()

    @Synchronized
    fun appendMessage(
        conversationKey: String,
        baseChannel: BackgroundNotificationChannel,
        deliveryChannel: BackgroundNotificationChannel = baseChannel,
        title: String,
        lineText: String,
        timestampMs: Long,
        deepLink: NotificationDeepLink,
        entryKey: String? = null,
        senderName: String? = null,
        replyPeerId: UUID? = null,
        replySessionId: UUID? = null,
        countAsUnread: Boolean = true,
        overwriteReplyTarget: Boolean = false,
        accountScope: String? = null,
    ): UnreadConversationSnapshot? {
        val cleanLine = lineText.trim().take(MAX_LINE_LENGTH)
        if (cleanLine.isEmpty()) return null
        val cleanTitle = title.trim().ifEmpty { "Linkpoint" }
        val cleanAccountScope = accountScope?.trim()?.takeIf { it.isNotEmpty() }

        val convo = conversations.getOrPut(conversationKey) {
            MutableConversation(
                conversationKey = conversationKey,
                notificationId = allocator.idFor(conversationKey),
                baseChannel = baseChannel,
                deliveryChannel = deliveryChannel,
                title = cleanTitle,
                deepLink = deepLink,
                replyPeerId = replyPeerId,
                replySessionId = replySessionId,
                accountScope = cleanAccountScope,
            )
        }

        if (entryKey != null && convo.lines.any { it.entryKey == entryKey }) {
            return null
        }

        convo.title = cleanTitle
        convo.deepLink = deepLink
        convo.baseChannel = baseChannel
        convo.deliveryChannel = deliveryChannel
        if (cleanAccountScope != null) {
            convo.accountScope = cleanAccountScope
        }
        if (overwriteReplyTarget) {
            convo.replyPeerId = replyPeerId
            convo.replySessionId = replySessionId
        } else {
            if (replyPeerId != null) convo.replyPeerId = replyPeerId
            if (replySessionId != null) convo.replySessionId = replySessionId
        }
        if (countAsUnread) {
            convo.totalUnreadCount += 1
        } else {
            convo.totalUnreadCount = 0
        }
        val appendedLine = UnreadLine(
            text = cleanLine,
            timestampMs = timestampMs,
            entryKey = entryKey,
            senderName = senderName?.trim()?.takeIf { it.isNotEmpty() },
            outgoing = false,
        )
        convo.lines.addLast(appendedLine)
        while (convo.lines.size > MAX_INBOX_LINES) {
            convo.lines.removeFirst()
        }
        if (countAsUnread) {
            convo.burstLines.addLast(appendedLine)
            while (convo.burstLines.size > MAX_BURST_BUFFER_LINES) {
                convo.burstLines.removeFirst()
            }
        } else {
            convo.burstLines.clear()
        }
        return convo.toSnapshot()
    }

    /**
     * Appends an outgoing direct reply sent from the notification shade to an active conversation
     * and resets [MutableConversation.totalUnreadCount] to `0`, returning the updated snapshot so
     * the notification can be re-posted silently to clear Android's inline reply spinner.
     */
    @Synchronized
    fun recordOutgoingReply(
        conversationKey: String,
        senderName: String,
        text: String,
        timestampMs: Long,
        queued: Boolean = false,
        queuedClientId: String? = null,
    ): UnreadConversationSnapshot? {
        val convo = conversations[conversationKey] ?: return null
        val cleanText = text.trim().take(MAX_LINE_LENGTH)
        if (cleanText.isEmpty()) return null
        val cleanSender = senderName.trim().ifEmpty { "You" }
        if (convo.deliveryChannel != BackgroundNotificationChannel.VIP_FRIEND_IM) {
            convo.deliveryChannel = convo.baseChannel
        }
        convo.totalUnreadCount = 0
        convo.burstLines.clear()
        convo.lines.addLast(
            UnreadLine(
                text = cleanText,
                timestampMs = timestampMs,
                senderName = cleanSender,
                outgoing = true,
                queued = queued,
                queuedClientId = if (queued) queuedClientId else null,
            ),
        )
        while (convo.lines.size > MAX_INBOX_LINES) {
            convo.lines.removeFirst()
        }
        return convo.toSnapshot()
    }

    /**
     * Marks a previously queued outgoing reply matching [clientId] as sent in place, preserving
     * surrounding conversation history. Returns the updated snapshot if the entry was found.
     */
    @Synchronized
    fun markQueuedOutgoingReplySent(
        conversationKey: String,
        clientId: String,
        timestampMs: Long,
    ): UnreadConversationSnapshot? {
        val convo = conversations[conversationKey] ?: return null
        val idx = convo.lines.indexOfFirst { it.queued && it.queuedClientId == clientId }
        if (idx < 0) return null
        val existing = convo.lines[idx]
        convo.lines[idx] = existing.copy(
            timestampMs = timestampMs,
            queued = false,
            queuedClientId = null,
        )
        return convo.toSnapshot()
    }

    /**
     * Removes a queued outgoing reply matching [clientId] from [conversationKey]. Returns
     * `notificationId to null` if the conversation became empty, `null to snapshot` if lines
     * remain, or `null to null` if no matching line was found.
     */
    @Synchronized
    fun removeQueuedOutgoingReply(
        conversationKey: String,
        clientId: String,
    ): Pair<Int?, UnreadConversationSnapshot?> {
        val convo = conversations[conversationKey] ?: return null to null
        val removed = convo.lines.removeAll { it.queued && it.queuedClientId == clientId }
        if (!removed) return null to null
        if (convo.lines.isEmpty()) {
            conversations.remove(conversationKey)
            return convo.notificationId to null
        }
        return null to convo.toSnapshot()
    }

    /**
     * Removes a single resolved entry (e.g. an accepted/declined offer or dismissed dialog) from
     * [conversationKey]. Returns the updated snapshot if unread entries remain, or `null` paired
     * with the notification ID to cancel when the conversation is now empty.
     */
    @Synchronized
    fun removeEntry(conversationKey: String, entryKey: String): Pair<Int?, UnreadConversationSnapshot?> {
        val convo = conversations[conversationKey] ?: return null to null
        val removed = convo.lines.removeAll { it.entryKey == entryKey }
        if (!removed) return null to null
        convo.totalUnreadCount = (convo.totalUnreadCount - 1).coerceAtLeast(convo.lines.size)
        if (convo.lines.isEmpty()) {
            conversations.remove(conversationKey)
            return convo.notificationId to null
        }
        return null to convo.toSnapshot()
    }

    @Synchronized
    fun markConversationRead(conversationKey: String): Boolean {
        val convo = conversations[conversationKey] ?: return false
        if (convo.totalUnreadCount == 0) return false
        convo.totalUnreadCount = 0
        return true
    }

    @Synchronized
    fun clearConversation(conversationKey: String): Int? = conversations.remove(conversationKey)?.notificationId

    @Synchronized
    fun clearConversationsWithPrefix(prefix: String): Set<Int> {
        val ids = LinkedHashSet<Int>()
        val iter = conversations.entries.iterator()
        while (iter.hasNext()) {
            val (key, convo) = iter.next()
            if (key.startsWith(prefix)) {
                val _ = ids.add(convo.notificationId)
                iter.remove()
            }
        }
        val _ = ids.remove(NotificationIdAllocator.FOREGROUND_SERVICE_NOTIFICATION_ID)
        return ids
    }

    @Synchronized
    fun clearConversationsExcludingPrefix(excludedPrefix: String): Set<Int> {
        val ids = LinkedHashSet<Int>()
        val _ = ids.addAll(allocator.allAssignedIdsExcludingPrefix(excludedPrefix))
        val iter = conversations.entries.iterator()
        while (iter.hasNext()) {
            val (key, convo) = iter.next()
            if (!key.startsWith(excludedPrefix)) {
                val _ = ids.add(convo.notificationId)
                iter.remove()
            }
        }
        conversations.values.forEach {
            val _ = ids.remove(it.notificationId)
        }
        val _ = ids.remove(NotificationIdAllocator.FOREGROUND_SERVICE_NOTIFICATION_ID)
        val _ = ids.remove(NotificationIdAllocator.SUMMARY_NOTIFICATION_ID)
        return ids
    }

    @Synchronized
    fun clearAll(): Set<Int> {
        val ids = LinkedHashSet<Int>()
        val _ = ids.addAll(allocator.allAssignedIds())
        conversations.values.forEach {
            val _ = ids.add(it.notificationId)
        }
        conversations.clear()
        val _ = ids.remove(NotificationIdAllocator.FOREGROUND_SERVICE_NOTIFICATION_ID)
        return ids
    }

    @Synchronized
    fun clearAllExcept(
        preservedNotificationIds: Set<Int>,
        preservedConversationKeys: Set<String> = emptySet(),
    ): Set<Int> {
        val effectivePreservedIds = LinkedHashSet<Int>(preservedNotificationIds)
        for (key in preservedConversationKeys) {
            conversations[key]?.notificationId?.let {
                val _ = effectivePreservedIds.add(it)
            }
            allocator.assignedIdFor(key)?.let {
                val _ = effectivePreservedIds.add(it)
            }
        }
        val _ = effectivePreservedIds.remove(NotificationIdAllocator.FOREGROUND_SERVICE_NOTIFICATION_ID)
        val _ = effectivePreservedIds.remove(NotificationIdAllocator.SUMMARY_NOTIFICATION_ID)

        val cancelledIds = LinkedHashSet<Int>()
        val _ = cancelledIds.addAll(allocator.allAssignedIds())
        conversations.values.forEach {
            val _ = cancelledIds.add(it.notificationId)
        }

        val iterator = conversations.entries.iterator()
        while (iterator.hasNext()) {
            val (key, convo) = iterator.next()
            val keep = convo.notificationId in effectivePreservedIds || key in preservedConversationKeys
            if (!keep) {
                iterator.remove()
            }
        }

        val _ = cancelledIds.remove(NotificationIdAllocator.FOREGROUND_SERVICE_NOTIFICATION_ID)
        val _ = cancelledIds.remove(NotificationIdAllocator.SUMMARY_NOTIFICATION_ID)
        val _ = cancelledIds.removeAll(effectivePreservedIds)
        return cancelledIds
    }

    @Synchronized
    fun snapshotFor(conversationKey: String): UnreadConversationSnapshot? = conversations[conversationKey]?.toSnapshot()

    @Synchronized
    fun activeConversations(): List<UnreadConversationSnapshot> = conversations.values.map { it.toSnapshot() }

    @Synchronized
    fun summarySnapshot(): UnreadSummarySnapshot? {
        if (conversations.isEmpty()) return null
        val snapshots = conversations.values.map { it.toSnapshot() }
            .filter { it.totalUnreadCount > 0 }
            .sortedByDescending { it.latestTimestampMs }
        if (snapshots.isEmpty()) return null
        val totalCount = snapshots.sumOf { it.totalUnreadCount }
        val highestChannel = snapshots
            .map { it.deliveryChannel }
            .maxByOrNull { channelPriority(it) }
            ?: BackgroundNotificationChannel.PRIVATE_IM
        val summaryLines = snapshots.take(MAX_INBOX_LINES).map { convo ->
            if (convo.totalUnreadCount > 1) {
                "${convo.title} (${convo.totalUnreadCount}): ${convo.latestLine}"
            } else {
                "${convo.title}: ${convo.latestLine}"
            }
        }
        val primaryDeepLink = if (snapshots.size == 1) {
            snapshots.first().deepLink
        } else {
            val destination = when (highestChannel) {
                BackgroundNotificationChannel.KEYWORD_ALERTS ->
                    snapshots.firstOrNull { it.deliveryChannel == BackgroundNotificationChannel.KEYWORD_ALERTS }
                        ?.deepLink?.destination ?: NotificationDestination.LOCAL_CHAT

                BackgroundNotificationChannel.WORLD_ALERTS,
                BackgroundNotificationChannel.INVENTORY_OFFERS,
                BackgroundNotificationChannel.EVENT_REMINDERS,
                -> NotificationDestination.WORLD_ALERTS

                BackgroundNotificationChannel.LINDEN_SALES -> NotificationDestination.TRANSACTIONS

                BackgroundNotificationChannel.PRIVATE_IM,
                BackgroundNotificationChannel.VIP_FRIEND_IM,
                -> NotificationDestination.PRIVATE_IM

                BackgroundNotificationChannel.GROUP_CHAT,
                BackgroundNotificationChannel.SCHEDULED_GROUP_NOTICES,
                -> NotificationDestination.GROUP_CHAT

                BackgroundNotificationChannel.LOCAL_CHAT,
                BackgroundNotificationChannel.RADAR_ALERTS,
                -> NotificationDestination.LOCAL_CHAT

                BackgroundNotificationChannel.MCP_APPROVALS -> NotificationDestination.MCP_CONTROL_CENTER
            }
            NotificationDeepLink(destination = destination, targetId = null)
        }
        return UnreadSummarySnapshot(
            notificationId = NotificationIdAllocator.SUMMARY_NOTIFICATION_ID,
            channel = highestChannel,
            totalUnreadCount = totalCount,
            conversationCount = snapshots.size,
            inboxLines = summaryLines,
            deepLink = primaryDeepLink,
        )
    }

    private fun MutableConversation.toSnapshot(): UnreadConversationSnapshot {
        val messageList = lines.toList()
        val inbox = messageList.map { line ->
            when {
                line.outgoing -> {
                    val sender = line.senderName?.takeIf { it.isNotBlank() } ?: "You"
                    "$sender: ${line.text}"
                }

                (
                    baseChannel == BackgroundNotificationChannel.GROUP_CHAT ||
                        deepLink.destination == NotificationDestination.CONFERENCE_CHAT
                    ) &&
                    !line.senderName.isNullOrBlank() -> {
                    "${line.senderName}: ${line.text}"
                }

                else -> line.text
            }
        }
        val last = messageList.last()
        val burstCount = burstLines.size.coerceAtLeast(messageList.size)
        val catchUpSummary = if (totalUnreadCount > MAX_INBOX_LINES && burstLines.size > MAX_INBOX_LINES) {
            val digestMessages = burstLines.mapIndexed { idx, line ->
                app.linkpoint.core.chat.ChatDigestMessage(
                    id = idx.toLong(),
                    senderName = line.senderName?.takeIf { it.isNotBlank() } ?: title,
                    text = line.text,
                    timestampMs = line.timestampMs,
                    isOutgoing = line.outgoing,
                    isSystem = false,
                )
            }
            app.linkpoint.core.chat.ExtractiveChatDigestEngine.summarizeNotificationCatchUp(
                messages = digestMessages,
                totalUnreadCount = totalUnreadCount,
            )
        } else {
            null
        }
        return UnreadConversationSnapshot(
            conversationKey = conversationKey,
            notificationId = notificationId,
            baseChannel = baseChannel,
            deliveryChannel = deliveryChannel,
            title = title,
            deepLink = deepLink,
            totalUnreadCount = totalUnreadCount,
            inboxLines = inbox,
            latestLine = inbox.last(),
            latestTimestampMs = last.timestampMs,
            messages = messageList,
            replyPeerId = replyPeerId,
            replySessionId = replySessionId,
            catchUpSummary = catchUpSummary,
            burstMessageCount = burstCount,
            accountScope = accountScope,
        )
    }

    private fun channelPriority(channel: BackgroundNotificationChannel): Int = when (channel) {
        BackgroundNotificationChannel.MCP_APPROVALS -> 9
        BackgroundNotificationChannel.EVENT_REMINDERS -> 8
        BackgroundNotificationChannel.SCHEDULED_GROUP_NOTICES -> 8
        BackgroundNotificationChannel.KEYWORD_ALERTS -> 7
        BackgroundNotificationChannel.VIP_FRIEND_IM -> 6
        BackgroundNotificationChannel.WORLD_ALERTS -> 5
        BackgroundNotificationChannel.LINDEN_SALES -> 5
        BackgroundNotificationChannel.INVENTORY_OFFERS -> 4
        BackgroundNotificationChannel.PRIVATE_IM -> 3
        BackgroundNotificationChannel.GROUP_CHAT -> 2
        BackgroundNotificationChannel.LOCAL_CHAT -> 1
        BackgroundNotificationChannel.RADAR_ALERTS -> 0
    }

    companion object {
        const val MAX_INBOX_LINES = 6
        const val MAX_BURST_BUFFER_LINES = 40
        const val MAX_LINE_LENGTH = 240
    }
}
