package app.linkpoint.viewer

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.annotation.StringRes
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import androidx.core.content.ContextCompat
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.GroupChatEntry
import app.linkpoint.core.model.GroupNotice
import app.linkpoint.core.model.NotificationKind
import app.linkpoint.core.model.NotificationRecord
import app.linkpoint.core.model.NotificationStatus
import app.linkpoint.core.model.PendingOffer
import app.linkpoint.core.model.ScriptDialog
import app.linkpoint.core.model.ScriptPermissionPrompt
import app.linkpoint.viewer.notifications.ChatDirectReply
import app.linkpoint.viewer.notifications.DirectReplyRequest
import app.linkpoint.viewer.notifications.DirectReplyTarget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * Dedicated Android notification channels for background Linkpoint events.
 *
 * Intentionally separate from [ViewerService]'s ongoing `"connection"` channel (ID `1`,
 * `IMPORTANCE_LOW`) so residents can tune private IMs, group chat, local chat, and world alerts
 * independently in Android system notification settings.
 */
enum class BackgroundNotificationChannel(
    val channelId: String,
    val displayName: String,
    val description: String,
    @param:StringRes val displayNameRes: Int,
    @param:StringRes val descriptionRes: Int,
    val importance: Int,
    val showBadge: Boolean = true,
) {
    PRIVATE_IM(
        channelId = "private_im",
        displayName = "Private IMs",
        description = "Direct instant messages and scripted object IMs while Linkpoint is in the background",
        displayNameRes = R.string.notif_channel_private_im_name,
        descriptionRes = R.string.notif_channel_private_im_desc,
        importance = NotificationManager.IMPORTANCE_HIGH,
    ),
    GROUP_CHAT(
        channelId = "group_chat",
        displayName = "Group Chat",
        description = "Incoming group chat messages and group notices while Linkpoint is in the background",
        displayNameRes = R.string.notif_channel_group_chat_name,
        descriptionRes = R.string.notif_channel_group_chat_desc,
        importance = NotificationManager.IMPORTANCE_DEFAULT,
    ),
    LOCAL_CHAT(
        channelId = "local_chat",
        displayName = "Local Chat",
        description = "Nearby local chat messages while Linkpoint is in the background",
        displayNameRes = R.string.notif_channel_local_chat_name,
        descriptionRes = R.string.notif_channel_local_chat_desc,
        importance = NotificationManager.IMPORTANCE_DEFAULT,
    ),
    WORLD_ALERTS(
        channelId = "world_alerts",
        displayName = "World Alerts",
        description = "Teleport lures, friend requests, inventory offers, group invites, script dialogs, and simulator alerts",
        displayNameRes = R.string.notif_channel_world_alerts_name,
        descriptionRes = R.string.notif_channel_world_alerts_desc,
        importance = NotificationManager.IMPORTANCE_HIGH,
    ),
}

/**
 * Localized string templates for [BackgroundNotificationManager] so pure JVM formatters remain
 * deterministic while Android resolves all fallback names and templates via [LocalizedContextProvider].
 */
data class BackgroundNotificationStrings(
    val fallbackResident: String = "Resident",
    val fallbackScriptedObject: String = "Scripted Object",
    val fallbackNearby: String = "Nearby",
    val localChatTitle: String = "Local Chat",
    val fallbackGroup: String = "Group",
    val fallbackMember: String = "Member",
    val worldAlertsTitle: String = "World Alerts",
    val groupNoticeSubject: (subject: String) -> String = { subject -> "[Notice] $subject" },
    val groupNoticeEmpty: String = "[Group Notice]",
    val offerLureFallback: String = "Offered a teleport",
    val offerLure: (fromName: String, text: String) -> String = { from, text -> "Teleport lure from $from: $text" },
    val offerTeleportRequestFallback: String = "Requested a teleport",
    val offerTeleportRequest: (fromName: String, text: String) -> String = { from, text -> "Teleport request from $from: $text" },
    val offerFriend: (fromName: String) -> String = { from -> "Friend request from $from" },
    val offerInventoryItemFallback: String = "Item",
    val offerInventory: (assetType: String, fromName: String, text: String) -> String = { type, from, text -> "$type from $from: $text" },
    val offerGroupInvite: (groupName: String, fromName: String) -> String = { group, from -> "Group invite to $group from $from" },
    val dialogMessageFallback: String = "Script menu awaiting response",
    val permissionFallback: String = "Script permission",
    val permissionDebit: (objectName: String, perms: String) -> String = { obj, perms -> "L\$ Debit warning ($obj): $perms" },
    val permissionRequest: (objectName: String, perms: String) -> String = { obj, perms -> "Permission request ($obj): $perms" },
    val worldAlertFallback: String = "World alert",
) {
    companion object {
        fun fromContext(context: Context): BackgroundNotificationStrings {
            val localized = LocalizedContextProvider.wrap(context)
            return BackgroundNotificationStrings(
                fallbackResident = localized.getString(R.string.notif_fallback_resident),
                fallbackScriptedObject = localized.getString(R.string.notif_fallback_scripted_object),
                fallbackNearby = localized.getString(R.string.notif_fallback_nearby),
                localChatTitle = localized.getString(R.string.notif_channel_local_chat_name),
                fallbackGroup = localized.getString(R.string.notif_fallback_group),
                fallbackMember = localized.getString(R.string.notif_fallback_member),
                worldAlertsTitle = localized.getString(R.string.notif_channel_world_alerts_name),
                groupNoticeSubject = { subject ->
                    localized.getString(R.string.notif_group_notice_subject, subject)
                },
                groupNoticeEmpty = localized.getString(R.string.notif_group_notice_empty),
                offerLureFallback = localized.getString(R.string.notif_offer_lure_fallback),
                offerLure = { from, text ->
                    localized.getString(R.string.notif_offer_lure, from, text)
                },
                offerTeleportRequestFallback = localized.getString(R.string.notif_offer_teleport_request_fallback),
                offerTeleportRequest = { from, text ->
                    localized.getString(R.string.notif_offer_teleport_request, from, text)
                },
                offerFriend = { from ->
                    localized.getString(R.string.notif_offer_friend, from)
                },
                offerInventoryItemFallback = localized.getString(R.string.notif_offer_inventory_item_fallback),
                offerInventory = { type, from, text ->
                    localized.getString(R.string.notif_offer_inventory, type, from, text)
                },
                offerGroupInvite = { group, from ->
                    localized.getString(R.string.notif_offer_group_invite, group, from)
                },
                dialogMessageFallback = localized.getString(R.string.notif_dialog_message_fallback),
                permissionFallback = localized.getString(R.string.notif_permission_fallback),
                permissionDebit = { obj, perms ->
                    localized.getString(R.string.notif_permission_debit, obj, perms)
                },
                permissionRequest = { obj, perms ->
                    localized.getString(R.string.notif_permission_request, obj, perms)
                },
                worldAlertFallback = localized.getString(R.string.notif_world_alert_fallback),
            )
        }
    }
}

/** Deep-link target destinations encoded into background notification [PendingIntent]s. */
enum class NotificationDestination(val wireValue: String) {
    PRIVATE_IM("private_im"),
    GROUP_CHAT("group_chat"),
    LOCAL_CHAT("local_chat"),
    WORLD_ALERTS("world_alerts"),
    ;

    companion object {
        fun fromWireValue(raw: String?): NotificationDestination? = entries.firstOrNull { it.wireValue.equals(raw?.trim(), ignoreCase = true) }
    }
}

/**
 * Structured deep-link payload attached to every background notification [PendingIntent]
 * and parsed by [MainActivity] on launch or `onNewIntent`.
 */
data class NotificationDeepLink(
    val destination: NotificationDestination,
    val targetId: UUID? = null,
    val displayName: String? = null,
    val showNotices: Boolean = false,
    val reconnect: Boolean = false,
) {
    fun toExtrasMap(): Map<String, String> = buildMap {
        put(EXTRA_DESTINATION, destination.wireValue)
        targetId?.let { put(EXTRA_TARGET_ID, it.toString()) }
        displayName?.takeIf { it.isNotBlank() }?.let { put(EXTRA_DISPLAY_NAME, it) }
        if (showNotices) put(EXTRA_SHOW_NOTICES, "true")
        if (reconnect) put(EXTRA_RECONNECT, "true")
    }

    fun applyToIntent(intent: Intent): Intent = intent.apply {
        for ((k, v) in toExtrasMap()) {
            putExtra(k, v)
        }
    }

    companion object {
        const val EXTRA_DESTINATION = "app.linkpoint.extra.NOTIFICATION_DESTINATION"
        const val EXTRA_TARGET_ID = "app.linkpoint.extra.NOTIFICATION_TARGET_ID"
        const val EXTRA_DISPLAY_NAME = "app.linkpoint.extra.NOTIFICATION_DISPLAY_NAME"
        const val EXTRA_SHOW_NOTICES = "app.linkpoint.extra.NOTIFICATION_SHOW_NOTICES"
        const val EXTRA_RECONNECT = "app.linkpoint.extra.NOTIFICATION_RECONNECT"

        fun parseFromExtras(
            destination: String?,
            targetId: String?,
            displayName: String?,
            showNotices: String? = null,
            reconnect: String? = null,
        ): NotificationDeepLink? {
            val dest = NotificationDestination.fromWireValue(destination) ?: return null
            val parsedUuid = targetId?.trim()?.takeIf { it.isNotEmpty() }?.let { raw ->
                runCatching { UUID.fromString(raw) }.getOrNull()
            }
            val cleanName = displayName?.trim()?.takeIf { it.isNotEmpty() }
            val parsedShowNotices = showNotices.equals("true", ignoreCase = true)
            return NotificationDeepLink(
                destination = dest,
                targetId = parsedUuid,
                displayName = cleanName,
                showNotices = parsedShowNotices,
                reconnect = reconnect.equals("true", ignoreCase = true),
            )
        }

        fun parseFromIntent(intent: Intent?): NotificationDeepLink? {
            if (intent == null) return null
            val rawShowNotices = intent.getStringExtra(EXTRA_SHOW_NOTICES)
                ?: if (intent.getBooleanExtra(EXTRA_SHOW_NOTICES, false)) "true" else null
            return parseFromExtras(
                destination = intent.getStringExtra(EXTRA_DESTINATION),
                targetId = intent.getStringExtra(EXTRA_TARGET_ID),
                displayName = intent.getStringExtra(EXTRA_DISPLAY_NAME),
                showNotices = rawShowNotices,
                reconnect = intent.getStringExtra(EXTRA_RECONNECT),
            )
        }

        fun clearFromIntent(intent: Intent?) {
            if (intent == null) return
            intent.removeExtra(EXTRA_DESTINATION)
            intent.removeExtra(EXTRA_TARGET_ID)
            intent.removeExtra(EXTRA_DISPLAY_NAME)
            intent.removeExtra(EXTRA_SHOW_NOTICES)
            intent.removeExtra(EXTRA_RECONNECT)
        }
    }
}

/**
 * Deterministic, collision-free notification ID allocator.
 *
 * Reserves fixed IDs for the group summary, local chat, and world alerts well above
 * [ViewerService]'s ongoing foreground notification ID (`1`), and assigns monotonically
 * increasing slot IDs per stable conversation key for private IMs and group chats.
 */
internal class NotificationIdAllocator {
    private val dynamicIds = LinkedHashMap<String, Int>()
    private var nextDynamicId = DYNAMIC_START_ID

    @Synchronized
    fun idFor(conversationKey: String): Int = when (conversationKey) {
        KEY_SUMMARY -> SUMMARY_NOTIFICATION_ID
        KEY_LOCAL_CHAT -> LOCAL_CHAT_NOTIFICATION_ID
        KEY_WORLD_ALERTS -> WORLD_ALERTS_NOTIFICATION_ID
        else -> dynamicIds.getOrPut(conversationKey) { nextDynamicId++ }
    }

    @Synchronized
    fun allAssignedIds(): Set<Int> = buildSet {
        add(SUMMARY_NOTIFICATION_ID)
        add(LOCAL_CHAT_NOTIFICATION_ID)
        add(WORLD_ALERTS_NOTIFICATION_ID)
        addAll(dynamicIds.values)
    }

    companion object {
        /** Ongoing [ViewerService] notification ID; never allocated or cancelled here. */
        const val FOREGROUND_SERVICE_NOTIFICATION_ID = 1
        const val SUMMARY_NOTIFICATION_ID = 2000
        const val LOCAL_CHAT_NOTIFICATION_ID = 2001
        const val WORLD_ALERTS_NOTIFICATION_ID = 2002
        const val DYNAMIC_START_ID = 2100

        const val KEY_SUMMARY = "__summary__"
        const val KEY_LOCAL_CHAT = "local_chat"
        const val KEY_WORLD_ALERTS = "world_alerts"
    }
}

/** Single unread entry retained in an [UnreadConversationSnapshot]. */
internal data class UnreadLine(
    val text: String,
    val timestampMs: Long,
    val entryKey: String? = null,
    val senderName: String? = null,
    val outgoing: Boolean = false,
)

/** Immutable snapshot of a conversation's unread state ready for `InboxStyle` or `MessagingStyle` rendering. */
internal data class UnreadConversationSnapshot(
    val conversationKey: String,
    val notificationId: Int,
    val channel: BackgroundNotificationChannel,
    val title: String,
    val deepLink: NotificationDeepLink,
    val totalUnreadCount: Int,
    val inboxLines: List<String>,
    val latestLine: String,
    val latestTimestampMs: Long,
    val messages: List<UnreadLine> = emptyList(),
)

/** Immutable snapshot of the grouped summary card across all active background conversations. */
internal data class UnreadSummarySnapshot(
    val notificationId: Int,
    val channel: BackgroundNotificationChannel,
    val totalUnreadCount: Int,
    val conversationCount: Int,
    val inboxLines: List<String>,
    val deepLink: NotificationDeepLink,
)

/**
 * Pure-Kotlin in-memory unread aggregator modeled on Lumiya's `UnreadNotificationManager`.
 *
 * Appends incoming messages without overwriting earlier unread lines, retains up to
 * [MAX_INBOX_LINES] recent lines per card while tracking the exact [UnreadConversationSnapshot.totalUnreadCount],
 * and supports per-conversation clearing as well as individual world-alert resolution.
 */
internal class UnreadNotificationStore(
    private val allocator: NotificationIdAllocator = NotificationIdAllocator(),
) {
    private data class MutableConversation(
        val conversationKey: String,
        val notificationId: Int,
        val channel: BackgroundNotificationChannel,
        var title: String,
        var deepLink: NotificationDeepLink,
        var totalUnreadCount: Int = 0,
        val lines: ArrayDeque<UnreadLine> = ArrayDeque(),
    )

    private val conversations = LinkedHashMap<String, MutableConversation>()

    @Synchronized
    fun appendMessage(
        conversationKey: String,
        channel: BackgroundNotificationChannel,
        title: String,
        lineText: String,
        timestampMs: Long,
        deepLink: NotificationDeepLink,
        entryKey: String? = null,
        senderName: String? = null,
    ): UnreadConversationSnapshot? {
        val cleanLine = lineText.trim().take(MAX_LINE_LENGTH)
        if (cleanLine.isEmpty()) return null
        val cleanTitle = title.trim().ifEmpty { "Linkpoint" }

        val convo = conversations.getOrPut(conversationKey) {
            MutableConversation(
                conversationKey = conversationKey,
                notificationId = allocator.idFor(conversationKey),
                channel = channel,
                title = cleanTitle,
                deepLink = deepLink,
            )
        }

        if (entryKey != null && convo.lines.any { it.entryKey == entryKey }) {
            return null
        }

        convo.title = cleanTitle
        convo.deepLink = deepLink
        convo.totalUnreadCount += 1
        convo.lines.addLast(
            UnreadLine(
                text = cleanLine,
                timestampMs = timestampMs,
                entryKey = entryKey,
                senderName = senderName?.trim()?.takeIf { it.isNotEmpty() },
                outgoing = false,
            ),
        )
        while (convo.lines.size > MAX_INBOX_LINES) {
            convo.lines.removeFirst()
        }
        return convo.toSnapshot()
    }

    /**
     * Appends an outgoing direct reply sent from the notification shade to an active conversation
     * without incrementing [MutableConversation.totalUnreadCount], returning the updated snapshot
     * so the notification can be re-posted immediately to clear Android's inline reply spinner.
     */
    @Synchronized
    fun recordOutgoingReply(
        conversationKey: String,
        senderName: String,
        text: String,
        timestampMs: Long,
    ): UnreadConversationSnapshot? {
        val convo = conversations[conversationKey] ?: return null
        val cleanText = text.trim().take(MAX_LINE_LENGTH)
        if (cleanText.isEmpty()) return null
        val cleanSender = senderName.trim().ifEmpty { "You" }
        convo.lines.addLast(
            UnreadLine(
                text = cleanText,
                timestampMs = timestampMs,
                senderName = cleanSender,
                outgoing = true,
            ),
        )
        while (convo.lines.size > MAX_INBOX_LINES) {
            convo.lines.removeFirst()
        }
        return convo.toSnapshot()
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
    fun clearConversation(conversationKey: String): Int? = conversations.remove(conversationKey)?.notificationId

    @Synchronized
    fun clearAll(): Set<Int> {
        val ids = LinkedHashSet<Int>()
        ids.addAll(allocator.allAssignedIds())
        conversations.values.forEach { ids.add(it.notificationId) }
        conversations.clear()
        ids.remove(NotificationIdAllocator.FOREGROUND_SERVICE_NOTIFICATION_ID)
        return ids
    }

    @Synchronized
    fun activeConversations(): List<UnreadConversationSnapshot> = conversations.values.map { it.toSnapshot() }

    @Synchronized
    fun summarySnapshot(): UnreadSummarySnapshot? {
        if (conversations.isEmpty()) return null
        val snapshots = conversations.values.map { it.toSnapshot() }
            .sortedByDescending { it.latestTimestampMs }
        val totalCount = snapshots.sumOf { it.totalUnreadCount }
        val highestChannel = snapshots
            .map { it.channel }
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
        } else if (snapshots.any { it.channel == BackgroundNotificationChannel.WORLD_ALERTS } &&
            snapshots.all { it.channel == BackgroundNotificationChannel.WORLD_ALERTS }
        ) {
            NotificationDeepLink(NotificationDestination.WORLD_ALERTS)
        } else {
            NotificationDeepLink(NotificationDestination.LOCAL_CHAT)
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
            if (line.outgoing) {
                val sender = line.senderName?.takeIf { it.isNotBlank() } ?: "You"
                "$sender: ${line.text}"
            } else {
                line.text
            }
        }
        val last = messageList.last()
        return UnreadConversationSnapshot(
            conversationKey = conversationKey,
            notificationId = notificationId,
            channel = channel,
            title = title,
            deepLink = deepLink,
            totalUnreadCount = totalUnreadCount,
            inboxLines = inbox,
            latestLine = inbox.last(),
            latestTimestampMs = last.timestampMs,
            messages = messageList,
        )
    }

    private fun channelPriority(channel: BackgroundNotificationChannel): Int = when (channel) {
        BackgroundNotificationChannel.WORLD_ALERTS -> 4
        BackgroundNotificationChannel.PRIVATE_IM -> 3
        BackgroundNotificationChannel.GROUP_CHAT -> 2
        BackgroundNotificationChannel.LOCAL_CHAT -> 1
    }

    companion object {
        const val MAX_INBOX_LINES = 6
        const val MAX_LINE_LENGTH = 240
    }
}

/** Platform abstraction for registering channels and posting/cancelling notifications (testable on JVM). */
internal interface BackgroundNotificationPoster {
    fun ensureChannelsRegistered()
    fun postConversation(snapshot: UnreadConversationSnapshot)
    fun postSummary(snapshot: UnreadSummarySnapshot)
    fun cancel(notificationId: Int)
    fun postDirectReplySent(request: DirectReplyRequest, senderName: String, timestampMs: Long) = Unit
    fun postDirectReplyDisconnected(request: DirectReplyRequest) = Unit
}

/** Android implementation using [NotificationManager], `MessagingStyle` for replyable chats, and `InboxStyle`. */
internal class AndroidBackgroundNotificationPoster(
    private val context: Context,
    private val localeTagProvider: () -> String = { LocalizedContextProvider.activeLocaleTag(context) },
    private val deleteChannelOverride: ((String) -> Unit)? = null,
    private val createChannelOverride: ((BackgroundNotificationChannel) -> Unit)? = null,
) : BackgroundNotificationPoster {

    @Volatile
    internal var registeredLocaleTag: String? = null
        private set

    override fun ensureChannelsRegistered() {
        val currentLocaleTag = localeTagProvider()
        if (registeredLocaleTag == currentLocaleTag) return
        if (deleteChannelOverride != null && createChannelOverride != null) {
            registerChannelsAndDeleteLegacy(
                deleteChannel = deleteChannelOverride,
                createChannel = createChannelOverride,
            )
            registeredLocaleTag = currentLocaleTag
            return
        }
        val localized = LocalizedContextProvider.wrap(context)
        val nm = localized.getSystemService(NotificationManager::class.java) ?: return
        registerChannelsAndDeleteLegacy(
            deleteChannel = { legacyId -> nm.deleteNotificationChannel(legacyId) },
            createChannel = { ch ->
                val channel = NotificationChannel(
                    ch.channelId,
                    localized.getString(ch.displayNameRes),
                    ch.importance,
                ).apply {
                    description = localized.getString(ch.descriptionRes)
                    setShowBadge(ch.showBadge)
                }
                nm.createNotificationChannel(channel)
            },
        )
        registeredLocaleTag = currentLocaleTag
    }

    override fun postConversation(snapshot: UnreadConversationSnapshot) {
        if (!canPostNotifications()) return
        ensureChannelsRegistered()
        val localized = LocalizedContextProvider.wrap(context)
        val nm = localized.getSystemService(NotificationManager::class.java) ?: return

        val pendingIntent = buildContentIntent(snapshot.notificationId, snapshot.deepLink)
        val replyTarget = when {
            snapshot.channel == BackgroundNotificationChannel.PRIVATE_IM &&
                snapshot.deepLink.destination == NotificationDestination.PRIVATE_IM &&
                snapshot.deepLink.targetId != null -> DirectReplyTarget.PrivateIm(
                peerId = snapshot.deepLink.targetId,
                sessionId = null,
                peerName = snapshot.title,
            )

            snapshot.channel == BackgroundNotificationChannel.GROUP_CHAT &&
                snapshot.deepLink.targetId != null -> DirectReplyTarget.GroupChat(
                groupId = snapshot.deepLink.targetId,
                groupName = snapshot.title,
            )

            else -> null
        }

        val style: NotificationCompat.Style = if (replyTarget != null) {
            buildMessagingStyle(localized, snapshot, isGroup = replyTarget is DirectReplyTarget.GroupChat)
        } else {
            val inboxStyle = NotificationCompat.InboxStyle()
                .setBigContentTitle(
                    if (snapshot.totalUnreadCount > 1) {
                        "${snapshot.title} (${snapshot.totalUnreadCount})"
                    } else {
                        snapshot.title
                    },
                )
                .setSummaryText(summaryFooterFor(localized, snapshot.channel, snapshot.totalUnreadCount))
            for (line in snapshot.inboxLines) {
                inboxStyle.addLine(line)
            }
            inboxStyle
        }

        val icon = when (snapshot.channel) {
            BackgroundNotificationChannel.WORLD_ALERTS -> android.R.drawable.ic_dialog_info
            else -> android.R.drawable.stat_notify_chat
        }
        val category = when (snapshot.channel) {
            BackgroundNotificationChannel.WORLD_ALERTS -> NotificationCompat.CATEGORY_EVENT
            else -> NotificationCompat.CATEGORY_MESSAGE
        }

        val builder = NotificationCompat.Builder(localized, snapshot.channel.channelId)
            .setSmallIcon(icon)
            .setContentTitle(snapshot.title)
            .setContentText(snapshot.latestLine)
            .setStyle(style)
            .setNumber(snapshot.totalUnreadCount)
            .setWhen(snapshot.latestTimestampMs)
            .setShowWhen(true)
            .setCategory(category)
            .setGroup(BackgroundNotificationManager.GROUP_KEY_MESSAGES)
            .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)

        if (replyTarget != null) {
            ChatDirectReply.buildReplyAction(
                context = localized,
                target = replyTarget,
                notificationId = snapshot.notificationId,
                channelId = snapshot.channel.channelId,
                groupKey = BackgroundNotificationManager.GROUP_KEY_MESSAGES,
            )?.let { builder.addAction(it) }
        }

        safeNotify(nm, snapshot.notificationId, builder.build())
    }

    override fun postDirectReplySent(request: DirectReplyRequest, senderName: String, timestampMs: Long) {
        if (!canPostNotifications()) return
        ensureChannelsRegistered()
        val localized = LocalizedContextProvider.wrap(context)
        val nm = localized.getSystemService(NotificationManager::class.java) ?: return

        val pendingIntent = buildContentIntent(request.notificationId, request.target.toDeepLink())
        val selfPerson = Person.Builder()
            .setName(senderName.ifBlank { resolveSelfReplyLabel(localized) })
            .build()
        val isGroup = request.target is DirectReplyTarget.GroupChat
        val conversationTitle = request.target.resolveConversationTitle(localized)
        val style = NotificationCompat.MessagingStyle(selfPerson)
            .setConversationTitle(conversationTitle)
            .setGroupConversation(isGroup)
            .addMessage(request.replyText, timestampMs, selfPerson)

        val builder = NotificationCompat.Builder(localized, request.channelId)
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle(conversationTitle)
            .setContentText(request.replyText)
            .setStyle(style)
            .setWhen(timestampMs)
            .setShowWhen(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setGroup(request.groupKey)
            .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)

        ChatDirectReply.buildReplyAction(
            context = localized,
            target = request.target,
            notificationId = request.notificationId,
            channelId = request.channelId,
            groupKey = request.groupKey,
        )?.let { builder.addAction(it) }

        safeNotify(nm, request.notificationId, builder.build())
    }

    override fun postDirectReplyDisconnected(request: DirectReplyRequest) {
        if (!canPostNotifications()) return
        ensureChannelsRegistered()
        val localized = LocalizedContextProvider.wrap(context)
        val nm = localized.getSystemService(NotificationManager::class.java) ?: return

        val reconnectIntent = buildContentIntent(
            requestCode = request.notificationId + 1,
            deepLink = request.target.toDeepLink(reconnect = true),
        )
        val failureText = localized.getString(R.string.notif_direct_reply_disconnected_text)
        val reconnectLabel = localized.getString(R.string.notif_direct_reply_disconnected_action)

        val notification = NotificationCompat.Builder(localized, request.channelId)
            .setSmallIcon(android.R.drawable.stat_notify_error)
            .setContentTitle(request.target.resolveConversationTitle(localized))
            .setContentText(failureText)
            .setStyle(NotificationCompat.BigTextStyle().bigText(failureText))
            .setWhen(System.currentTimeMillis())
            .setShowWhen(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_ERROR)
            .setGroup(request.groupKey)
            .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
            .setContentIntent(reconnectIntent)
            .setAutoCancel(true)
            .addAction(
                android.R.drawable.ic_popup_sync,
                reconnectLabel,
                reconnectIntent,
            )
            .build()

        safeNotify(nm, request.notificationId, notification)
    }

    private fun buildMessagingStyle(
        localized: Context,
        snapshot: UnreadConversationSnapshot,
        isGroup: Boolean,
    ): NotificationCompat.MessagingStyle {
        val selfPerson = Person.Builder()
            .setName(resolveSelfReplyLabel(localized))
            .build()
        val style = NotificationCompat.MessagingStyle(selfPerson)
            .setConversationTitle(snapshot.title)
            .setGroupConversation(isGroup)
        if (snapshot.messages.isNotEmpty()) {
            for (msg in snapshot.messages) {
                val person = if (msg.outgoing) {
                    selfPerson
                } else {
                    Person.Builder()
                        .setName(msg.senderName?.takeIf { it.isNotBlank() } ?: snapshot.title)
                        .build()
                }
                style.addMessage(msg.text, msg.timestampMs, person)
            }
        } else {
            val sender = Person.Builder().setName(snapshot.title).build()
            style.addMessage(snapshot.latestLine, snapshot.latestTimestampMs, sender)
        }
        return style
    }

    private fun resolveSelfReplyLabel(localized: Context): String = localized.getString(R.string.notif_direct_reply_you)

    override fun postSummary(snapshot: UnreadSummarySnapshot) {
        if (!canPostNotifications()) return
        ensureChannelsRegistered()
        val localized = LocalizedContextProvider.wrap(context)
        val nm = localized.getSystemService(NotificationManager::class.java) ?: return

        val pendingIntent = buildContentIntent(snapshot.notificationId, snapshot.deepLink)
        val summaryTitle = localized.resources.getQuantityString(
            R.plurals.notif_unread_notifications_count,
            snapshot.totalUnreadCount,
            snapshot.totalUnreadCount,
        )
        val conversationSummary = localized.resources.getQuantityString(
            R.plurals.notif_conversations_count,
            snapshot.conversationCount,
            snapshot.conversationCount,
        )
        val style = NotificationCompat.InboxStyle()
            .setBigContentTitle(summaryTitle)
            .setSummaryText(conversationSummary)
        for (line in snapshot.inboxLines) {
            style.addLine(line)
        }

        val notification = NotificationCompat.Builder(localized, snapshot.channel.channelId)
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle(summaryTitle)
            .setContentText(snapshot.inboxLines.firstOrNull() ?: summaryTitle)
            .setStyle(style)
            .setNumber(snapshot.totalUnreadCount)
            .setGroup(BackgroundNotificationManager.GROUP_KEY_MESSAGES)
            .setGroupSummary(true)
            .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .build()

        safeNotify(nm, snapshot.notificationId, notification)
    }

    override fun cancel(notificationId: Int) {
        if (notificationId == NotificationIdAllocator.FOREGROUND_SERVICE_NOTIFICATION_ID) return
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        try {
            nm.cancel(notificationId)
        } catch (_: Exception) {
            // Ignore notification cancellation failures on restricted OEM ROMs.
        }
    }

    private fun buildContentIntent(requestCode: Int, deepLink: NotificationDeepLink): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        deepLink.applyToIntent(intent)
        return PendingIntent.getActivity(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    private fun canPostNotifications(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return false
        }
        return true
    }

    private fun safeNotify(nm: NotificationManager, id: Int, notification: android.app.Notification) {
        if (id == NotificationIdAllocator.FOREGROUND_SERVICE_NOTIFICATION_ID) return
        try {
            nm.notify(id, notification)
        } catch (_: SecurityException) {
            // Permission was revoked between check and notify; ignore cleanly.
        }
    }

    private fun summaryFooterFor(
        localized: Context,
        channel: BackgroundNotificationChannel,
        count: Int,
    ): String = when (channel) {
        BackgroundNotificationChannel.WORLD_ALERTS ->
            localized.resources.getQuantityString(R.plurals.notif_pending_alerts_count, count, count)

        else ->
            localized.resources.getQuantityString(R.plurals.notif_unread_messages_count, count, count)
    }
}

/**
 * Coordinates Lumiya-style channel-separated background notifications, `InboxStyle` unread
 * aggregation, group summaries, deep-link intents, and automatic cancellation.
 */
class BackgroundNotificationManager internal constructor(
    private val session: ViewerSession,
    private val scope: CoroutineScope,
    private val appInForeground: StateFlow<Boolean>,
    private val notifyPrivateIm: StateFlow<Boolean>,
    private val notifyGroupChat: StateFlow<Boolean>,
    private val notifyLocalChat: StateFlow<Boolean>,
    private val notifyWorldAlerts: StateFlow<Boolean>,
    private val poster: BackgroundNotificationPoster,
    internal val store: UnreadNotificationStore = UnreadNotificationStore(),
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val groupChatFlow: StateFlow<Map<UUID, List<GroupChatEntry>>> = session.groupChat,
    private val groupNoticesFlow: StateFlow<List<GroupNotice>> = session.groupNotices,
    private val stringsProvider: () -> BackgroundNotificationStrings = { BackgroundNotificationStrings() },
) {
    constructor(
        context: Context,
        session: ViewerSession,
        scope: CoroutineScope,
        appInForeground: StateFlow<Boolean>,
        notifyPrivateIm: StateFlow<Boolean>,
        notifyGroupChat: StateFlow<Boolean>,
        notifyLocalChat: StateFlow<Boolean>,
        notifyWorldAlerts: StateFlow<Boolean>,
    ) : this(
        session = session,
        scope = scope,
        appInForeground = appInForeground,
        notifyPrivateIm = notifyPrivateIm,
        notifyGroupChat = notifyGroupChat,
        notifyLocalChat = notifyLocalChat,
        notifyWorldAlerts = notifyWorldAlerts,
        poster = AndroidBackgroundNotificationPoster(context.applicationContext),
        stringsProvider = { BackgroundNotificationStrings.fromContext(context.applicationContext) },
    )

    private val seenWorldAlertKeys = LinkedHashSet<String>()

    @Volatile
    private var started = false

    fun ensureChannelsRegistered() {
        poster.ensureChannelsRegistered()
    }

    fun start() {
        if (started) return
        started = true
        poster.ensureChannelsRegistered()
        observeChat()
        observeGroupChat()
        observeGroupNotices()
        observeOffers()
        observeDialogs()
        observeScriptPermissions()
        observeNotifications()
    }

    /** Called when [MainActivity.onStart] brings Linkpoint back to the foreground. */
    fun onAppForegrounded() {
        cancelAllBackgroundNotifications()
    }

    /** Called on logout, disconnect, or account switch. Never cancels [ViewerService] ID `1`. */
    fun cancelAllBackgroundNotifications() {
        val ids = store.clearAll()
        for (id in ids) {
            if (id != NotificationIdAllocator.FOREGROUND_SERVICE_NOTIFICATION_ID) {
                poster.cancel(id)
            }
        }
        synchronized(seenWorldAlertKeys) {
            seenWorldAlertKeys.clear()
        }
    }

    fun clearPrivateIm(targetId: UUID) {
        clearConversation(privateImKey(targetId))
    }

    fun clearGroupChat(groupId: UUID) {
        clearConversation(groupChatKey(groupId))
    }

    fun clearLocalChat() {
        clearConversation(NotificationIdAllocator.KEY_LOCAL_CHAT)
    }

    fun clearWorldAlerts() {
        clearConversation(NotificationIdAllocator.KEY_WORLD_ALERTS)
    }

    internal fun clearConversation(conversationKey: String) {
        val removedId = store.clearConversation(conversationKey) ?: return
        poster.cancel(removedId)
        syncSummary()
    }

    /**
     * Records an outgoing inline direct reply in the tracked conversation (without inflating unread
     * counts) and re-posts the notification immediately to clear Android's inline reply spinner.
     * Returns `true` if a tracked conversation was updated, `false` otherwise.
     */
    fun onDirectReplySent(
        request: DirectReplyRequest,
        senderName: String,
        timestampMs: Long = clock(),
    ): Boolean {
        val key = request.target.toConversationKey() ?: return false
        val updated = store.recordOutgoingReply(
            conversationKey = key,
            senderName = senderName,
            text = request.replyText,
            timestampMs = timestampMs,
        ) ?: return false
        poster.postConversation(updated)
        return true
    }

    /** Posts a concise failure notification with a tap-to-reconnect deep link when a reply cannot be sent. */
    fun onDirectReplyDisconnected(request: DirectReplyRequest) {
        poster.postDirectReplyDisconnected(request)
    }

    internal fun onIncomingChatEntry(entry: ChatEntry) {
        if (appInForeground.value || session.doNotDisturb.value || entry.outgoing) return
        val strings = stringsProvider()
        when (entry.kind) {
            ChatKind.IM -> {
                if (!notifyPrivateIm.value) return
                val targetId = entry.fromId ?: entry.sessionId
                val senderName = entry.fromName.ifBlank {
                    targetId?.let { session.knownName(it) } ?: strings.fallbackResident
                }
                val convoKey = targetId?.let { privateImKey(it) } ?: "im:name:${senderName.lowercase()}"
                val snapshot = store.appendMessage(
                    conversationKey = convoKey,
                    channel = BackgroundNotificationChannel.PRIVATE_IM,
                    title = senderName,
                    lineText = entry.text,
                    timestampMs = entry.timestampMs.takeIf { it > 0L } ?: clock(),
                    deepLink = NotificationDeepLink(
                        destination = NotificationDestination.PRIVATE_IM,
                        targetId = targetId,
                        displayName = senderName,
                    ),
                    senderName = senderName,
                ) ?: return
                poster.postConversation(snapshot)
                syncSummary()
            }

            ChatKind.OBJECT_IM -> {
                if (!notifyPrivateIm.value) return
                val objectName = entry.fromName.ifBlank { strings.fallbackScriptedObject }
                val targetId = entry.fromId ?: entry.sessionId
                val convoKey = targetId?.let { "obj_im:$it" } ?: "obj_im:name:${objectName.lowercase()}"
                val snapshot = store.appendMessage(
                    conversationKey = convoKey,
                    channel = BackgroundNotificationChannel.PRIVATE_IM,
                    title = objectName,
                    lineText = entry.text,
                    timestampMs = entry.timestampMs.takeIf { it > 0L } ?: clock(),
                    deepLink = NotificationDeepLink(
                        destination = NotificationDestination.LOCAL_CHAT,
                        targetId = targetId,
                        displayName = objectName,
                    ),
                ) ?: return
                poster.postConversation(snapshot)
                syncSummary()
            }

            ChatKind.LOCAL -> {
                if (!notifyLocalChat.value) return
                val senderName = entry.fromName.ifBlank { strings.fallbackNearby }
                val snapshot = store.appendMessage(
                    conversationKey = NotificationIdAllocator.KEY_LOCAL_CHAT,
                    channel = BackgroundNotificationChannel.LOCAL_CHAT,
                    title = strings.localChatTitle,
                    lineText = "$senderName: ${entry.text}",
                    timestampMs = entry.timestampMs.takeIf { it > 0L } ?: clock(),
                    deepLink = NotificationDeepLink(
                        destination = NotificationDestination.LOCAL_CHAT,
                        displayName = strings.localChatTitle,
                    ),
                ) ?: return
                poster.postConversation(snapshot)
                syncSummary()
            }

            ChatKind.SYSTEM -> Unit
        }
    }

    internal fun onIncomingGroupMessage(groupId: UUID, groupName: String, entry: GroupChatEntry) {
        if (appInForeground.value || session.doNotDisturb.value || entry.outgoing || !notifyGroupChat.value) return
        val strings = stringsProvider()
        val cleanGroup = groupName.ifBlank { strings.fallbackGroup }
        val sender = entry.fromName.ifBlank { strings.fallbackMember }
        val snapshot = store.appendMessage(
            conversationKey = groupChatKey(groupId),
            channel = BackgroundNotificationChannel.GROUP_CHAT,
            title = cleanGroup,
            lineText = "$sender: ${entry.text}",
            timestampMs = entry.timestampMs.takeIf { it > 0L } ?: clock(),
            deepLink = NotificationDeepLink(
                destination = NotificationDestination.GROUP_CHAT,
                targetId = groupId,
                displayName = cleanGroup,
            ),
            senderName = sender,
        ) ?: return
        poster.postConversation(snapshot)
        syncSummary()
    }

    fun onIncomingGroupNotice(notice: GroupNotice) {
        if (appInForeground.value || session.doNotDisturb.value || !notifyGroupChat.value) return
        val strings = stringsProvider()
        val cleanGroup = notice.groupName.trim().takeIf { it.isNotEmpty() && it != "—" }
            ?: session.groups.value.firstOrNull { it.id == notice.groupId }?.name?.trim()?.takeIf { it.isNotEmpty() }
            ?: strings.fallbackGroup
        val sender = notice.senderName.trim().ifBlank { cleanGroup }
        val noticeBody = formatGroupNoticeLine(notice, strings)
        val snapshot = store.appendMessage(
            conversationKey = groupChatKey(notice.groupId),
            channel = BackgroundNotificationChannel.GROUP_CHAT,
            title = cleanGroup,
            lineText = "$sender: $noticeBody",
            timestampMs = notice.timestampMs.takeIf { it > 0L } ?: clock(),
            deepLink = NotificationDeepLink(
                destination = NotificationDestination.GROUP_CHAT,
                targetId = notice.groupId,
                displayName = cleanGroup,
                showNotices = true,
            ),
            entryKey = groupNoticeKey(notice),
        ) ?: return
        poster.postConversation(snapshot)
        syncSummary()
    }

    internal fun onNewWorldAlert(alertKey: String, summaryLine: String, timestampMs: Long = clock()) {
        val newlySeen = synchronized(seenWorldAlertKeys) { seenWorldAlertKeys.add(alertKey) }
        if (!newlySeen) return
        if (appInForeground.value || session.doNotDisturb.value || !notifyWorldAlerts.value) return
        val strings = stringsProvider()
        val snapshot = store.appendMessage(
            conversationKey = NotificationIdAllocator.KEY_WORLD_ALERTS,
            channel = BackgroundNotificationChannel.WORLD_ALERTS,
            title = strings.worldAlertsTitle,
            lineText = summaryLine,
            timestampMs = timestampMs.takeIf { it > 0L } ?: clock(),
            deepLink = NotificationDeepLink(
                destination = NotificationDestination.WORLD_ALERTS,
                displayName = strings.worldAlertsTitle,
            ),
            entryKey = alertKey,
        ) ?: return
        poster.postConversation(snapshot)
        syncSummary()
    }

    internal fun onWorldAlertResolved(alertKey: String) {
        synchronized(seenWorldAlertKeys) {
            seenWorldAlertKeys.remove(alertKey)
        }
        val (cancelledId, updatedSnapshot) = store.removeEntry(
            conversationKey = NotificationIdAllocator.KEY_WORLD_ALERTS,
            entryKey = alertKey,
        )
        if (cancelledId != null) {
            poster.cancel(cancelledId)
            syncSummary()
        } else if (updatedSnapshot != null) {
            poster.postConversation(updatedSnapshot)
            syncSummary()
        }
    }

    private fun syncSummary() {
        val summary = store.summarySnapshot()
        if (summary == null) {
            poster.cancel(NotificationIdAllocator.SUMMARY_NOTIFICATION_ID)
        } else {
            poster.postSummary(summary)
        }
    }

    private fun observeChat() {
        scope.launch {
            var lastChatId = -1L
            var firstEmission = true
            session.chat.collect { entries ->
                if (firstEmission) {
                    firstEmission = false
                    if (entries.isNotEmpty()) lastChatId = entries.maxOf { it.id }
                    return@collect
                }
                if (entries.isEmpty()) {
                    lastChatId = -1L
                    return@collect
                }
                val fresh = entries.filter { it.id > lastChatId }
                lastChatId = maxOf(lastChatId, entries.maxOf { it.id })
                for (entry in fresh) {
                    onIncomingChatEntry(entry)
                }
            }
        }
    }

    private fun observeGroupChat() {
        scope.launch {
            val lastIdsByGroup = HashMap<UUID, Long>()
            var firstEmission = true
            groupChatFlow.collect { byGroup ->
                if (firstEmission) {
                    firstEmission = false
                    for ((gid, list) in byGroup) {
                        if (list.isNotEmpty()) {
                            lastIdsByGroup[gid] = list.maxOf { it.id }
                        }
                    }
                    return@collect
                }
                if (byGroup.isEmpty()) {
                    lastIdsByGroup.clear()
                    return@collect
                }
                lastIdsByGroup.keys.retainAll(byGroup.keys)
                for ((gid, list) in byGroup) {
                    if (list.isEmpty()) {
                        lastIdsByGroup.remove(gid)
                        continue
                    }
                    val lastId = lastIdsByGroup[gid] ?: -1L
                    val fresh = list.filter { it.id > lastId }
                    lastIdsByGroup[gid] = maxOf(lastId, list.maxOf { it.id })
                    if (fresh.isEmpty()) continue
                    val groupName = session.groups.value.firstOrNull { it.id == gid }?.name ?: stringsProvider().fallbackGroup
                    for (entry in fresh) {
                        onIncomingGroupMessage(gid, groupName, entry)
                    }
                }
            }
        }
    }

    private fun observeGroupNotices() {
        scope.launch {
            val seenNoticeIds = HashSet<UUID>()
            var firstEmission = true
            groupNoticesFlow.collect { notices ->
                if (notices.isEmpty()) {
                    seenNoticeIds.clear()
                    firstEmission = false
                    return@collect
                }
                if (firstEmission) {
                    firstEmission = false
                    for (notice in notices) seenNoticeIds.add(notice.id)
                    return@collect
                }
                for (notice in notices) {
                    if (!seenNoticeIds.add(notice.id)) continue
                    onIncomingGroupNotice(notice)
                }
            }
        }
    }

    private fun observeOffers() {
        scope.launch {
            var activeKeys = emptySet<String>()
            var firstEmission = true
            session.offers.collect { offers ->
                val currentByKey = offers.associateBy { offerAlertKey(it) }
                if (firstEmission) {
                    firstEmission = false
                    activeKeys = currentByKey.keys
                    synchronized(seenWorldAlertKeys) { seenWorldAlertKeys.addAll(activeKeys) }
                    return@collect
                }
                val removed = activeKeys - currentByKey.keys
                for (key in removed) onWorldAlertResolved(key)
                val added = currentByKey.keys - activeKeys
                val strings = stringsProvider()
                for (key in added) {
                    val offer = currentByKey[key] ?: continue
                    onNewWorldAlert(key, formatOfferLine(offer, strings))
                }
                activeKeys = currentByKey.keys
            }
        }
    }

    private fun observeDialogs() {
        scope.launch {
            var activeKeys = emptySet<String>()
            var firstEmission = true
            session.dialogs.collect { dialogs ->
                val currentByKey = dialogs.associateBy { dialogAlertKey(it) }
                if (firstEmission) {
                    firstEmission = false
                    activeKeys = currentByKey.keys
                    synchronized(seenWorldAlertKeys) { seenWorldAlertKeys.addAll(activeKeys) }
                    return@collect
                }
                val removed = activeKeys - currentByKey.keys
                for (key in removed) onWorldAlertResolved(key)
                val added = currentByKey.keys - activeKeys
                val strings = stringsProvider()
                for (key in added) {
                    val dialog = currentByKey[key] ?: continue
                    onNewWorldAlert(key, formatDialogLine(dialog, strings), dialog.receivedAt)
                }
                activeKeys = currentByKey.keys
            }
        }
    }

    private fun observeScriptPermissions() {
        scope.launch {
            var activeKeys = emptySet<String>()
            var firstEmission = true
            session.scriptPermissions.collect { prompts ->
                val currentByKey = prompts.associateBy { permissionAlertKey(it) }
                if (firstEmission) {
                    firstEmission = false
                    activeKeys = currentByKey.keys
                    synchronized(seenWorldAlertKeys) { seenWorldAlertKeys.addAll(activeKeys) }
                    return@collect
                }
                val removed = activeKeys - currentByKey.keys
                for (key in removed) onWorldAlertResolved(key)
                val added = currentByKey.keys - activeKeys
                val strings = stringsProvider()
                for (key in added) {
                    val prompt = currentByKey[key] ?: continue
                    onNewWorldAlert(key, formatPermissionLine(prompt, strings), prompt.receivedAt)
                }
                activeKeys = currentByKey.keys
            }
        }
    }

    private fun observeNotifications() {
        scope.launch {
            var activeUnreadKeys = emptySet<String>()
            var firstEmission = true
            session.notifications.collect { records ->
                val unreadByKey = records
                    .filter { it.status == NotificationStatus.UNREAD }
                    .associateBy { recordAlertKey(it) }
                if (firstEmission) {
                    firstEmission = false
                    activeUnreadKeys = unreadByKey.keys
                    synchronized(seenWorldAlertKeys) { seenWorldAlertKeys.addAll(activeUnreadKeys) }
                    return@collect
                }
                val resolved = activeUnreadKeys - unreadByKey.keys
                for (key in resolved) onWorldAlertResolved(key)
                val added = unreadByKey.keys - activeUnreadKeys
                val strings = stringsProvider()
                for (key in added) {
                    val record = unreadByKey[key] ?: continue
                    onNewWorldAlert(key, formatNotificationRecordLine(record, strings), record.timestampMs)
                }
                activeUnreadKeys = unreadByKey.keys
            }
        }
    }

    companion object {
        const val GROUP_KEY_MESSAGES = "linkpoint_messages"
        val LEGACY_CHANNEL_IDS: List<String> = listOf("localChat", "groupChat", "privateIM")

        /** Legacy channel IDs from the retired parallel chat notification manager, deleted on registration. */
        val RETIRED_LEGACY_CHANNEL_IDS: List<String> = listOf(
            "localChat",
            "groupChat",
            "privateIM",
        )

        fun privateImKey(targetId: UUID): String = "im:$targetId"
        fun groupChatKey(groupId: UUID): String = "group:$groupId"
        internal fun groupNoticeKey(notice: GroupNotice): String = "notice:${notice.id}"

        internal fun formatGroupNoticeLine(
            notice: GroupNotice,
            strings: BackgroundNotificationStrings = BackgroundNotificationStrings(),
        ): String = buildString {
            val subject = notice.subject.trim()
            val body = notice.body.trim().replace('\n', ' ')
            if (subject.isNotEmpty()) append(strings.groupNoticeSubject(subject))
            if (body.isNotEmpty()) {
                if (isNotEmpty()) append(" — ")
                append(body)
            }
            if (isEmpty()) append(strings.groupNoticeEmpty)
        }

        internal fun offerAlertKey(offer: PendingOffer): String = "offer:${offer.id}"

        internal fun dialogAlertKey(dialog: ScriptDialog): String = "dlg:${dialog.objectId}:${dialog.channel}:${dialog.receivedAt}"

        internal fun permissionAlertKey(prompt: ScriptPermissionPrompt): String = "perm:${prompt.taskId}:${prompt.itemId}:${prompt.questions}"

        internal fun recordAlertKey(record: NotificationRecord): String = when (record.kind) {
            NotificationKind.OFFER -> "offer:${record.referenceId ?: record.id}"

            NotificationKind.SCRIPT_DIALOG -> record.referenceId ?: "notif:${record.id}"

            NotificationKind.SCRIPT_PERMISSION -> record.referenceId ?: "notif:${record.id}"

            NotificationKind.SIMULATOR_ALERT,
            NotificationKind.WEB_LINK,
            -> "notif:${record.id}"
        }

        internal fun formatOfferLine(
            offer: PendingOffer,
            strings: BackgroundNotificationStrings = BackgroundNotificationStrings(),
        ): String = when (offer) {
            is PendingOffer.Lure ->
                strings.offerLure(
                    offer.fromName.ifBlank { strings.fallbackResident },
                    offer.text.ifBlank { strings.offerLureFallback },
                )

            is PendingOffer.TeleportRequest ->
                strings.offerTeleportRequest(
                    offer.fromName.ifBlank { strings.fallbackResident },
                    offer.text.ifBlank { strings.offerTeleportRequestFallback },
                )

            is PendingOffer.Friend ->
                strings.offerFriend(offer.fromName.ifBlank { strings.fallbackResident })

            is PendingOffer.InventoryOffer ->
                strings.offerInventory(
                    offer.assetTypeLabel,
                    offer.fromName.ifBlank { strings.fallbackResident },
                    offer.text.ifBlank { strings.offerInventoryItemFallback },
                )

            is PendingOffer.GroupInvitation ->
                strings.offerGroupInvite(
                    offer.groupName.ifBlank { strings.fallbackGroup },
                    offer.fromName.ifBlank { strings.fallbackResident },
                )
        }

        internal fun formatDialogLine(
            dialog: ScriptDialog,
            strings: BackgroundNotificationStrings = BackgroundNotificationStrings(),
        ): String {
            val obj = dialog.objectName.ifBlank { strings.fallbackScriptedObject }
            val msg = dialog.message.trim().replace('\n', ' ').ifBlank { strings.dialogMessageFallback }
            return "$obj: $msg"
        }

        internal fun formatPermissionLine(
            prompt: ScriptPermissionPrompt,
            strings: BackgroundNotificationStrings = BackgroundNotificationStrings(),
        ): String {
            val obj = prompt.objectName.ifBlank { strings.fallbackScriptedObject }
            val perms = prompt.permissionLabels.joinToString(", ").ifBlank { strings.permissionFallback }
            return if (prompt.isDebitRequest) {
                strings.permissionDebit(obj, perms)
            } else {
                strings.permissionRequest(obj, perms)
            }
        }

        internal fun formatNotificationRecordLine(
            record: NotificationRecord,
            strings: BackgroundNotificationStrings = BackgroundNotificationStrings(),
        ): String {
            val title = record.title.trim()
            val body = record.body.trim().replace('\n', ' ')
            return when {
                title.isNotEmpty() && body.isNotEmpty() -> "$title: $body"
                title.isNotEmpty() -> title
                body.isNotEmpty() -> body
                else -> strings.worldAlertFallback
            }
        }

        /** Builds an Android intent that opens system notification settings for [channel]. */
        fun buildChannelSettingsIntent(packageName: String, channel: BackgroundNotificationChannel): Intent = Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).apply {
            putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
            putExtra(Settings.EXTRA_CHANNEL_ID, channel.channelId)
        }
    }
}

/**
 * Registers the four canonical [BackgroundNotificationChannel] entries and deletes retired
 * legacy channel IDs (`localChat`, `groupChat`, `privateIM`) so Android system settings show
 * only the consolidated channels.
 */
internal fun registerBackgroundChannels(
    createChannel: (BackgroundNotificationChannel) -> Unit,
    deleteLegacyChannel: (String) -> Unit,
) {
    for (ch in BackgroundNotificationChannel.entries) {
        createChannel(ch)
    }
    for (legacyId in BackgroundNotificationManager.RETIRED_LEGACY_CHANNEL_IDS) {
        deleteLegacyChannel(legacyId)
    }
}

internal fun registerChannelsAndDeleteLegacy(
    deleteChannel: (String) -> Unit,
    createChannel: (BackgroundNotificationChannel) -> Unit,
) {
    for (legacyId in BackgroundNotificationManager.LEGACY_CHANNEL_IDS) {
        try {
            deleteChannel(legacyId)
        } catch (_: Exception) {
            // Ignore OEM NotificationManager failures when cleaning up orphaned legacy channels.
        }
    }
    for (ch in BackgroundNotificationChannel.entries) {
        createChannel(ch)
    }
}
