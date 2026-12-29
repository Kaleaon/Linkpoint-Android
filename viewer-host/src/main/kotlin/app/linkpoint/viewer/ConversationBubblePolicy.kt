package app.linkpoint.viewer

import android.app.PendingIntent
import android.os.Build
import app.linkpoint.viewer.notifications.DirectReplyTarget

/**
 * Pure policy for Android Conversation Shortcut IDs and `BubbleMetadata` eligibility (API 30+),
 * separated for deterministic JVM unit testing of shortcut stability and API < 30 fallback.
 */
object ConversationBubblePolicy {
    const val MIN_BUBBLE_SDK_INT = Build.VERSION_CODES.R
    const val DEFAULT_DESIRED_HEIGHT_DP = 520
    const val CATEGORY_CONVERSATION = "android.shortcut.conversation"
    const val CONVERSATION_SHORTCUT_ID_PREFIX = "conv_"
    const val CONVERSATION_SHORTCUT_RANK = 100

    private const val BUBBLE_REQUEST_CODE_OFFSET = 300_000
    private const val BUBBLE_REQUEST_CODE_SPAN = 100_000

    fun shortcutIdFor(
        channel: BackgroundNotificationChannel,
        deepLink: NotificationDeepLink,
    ): String? {
        val targetId = deepLink.targetId ?: return null
        return when {
            (
                channel == BackgroundNotificationChannel.PRIVATE_IM ||
                    channel == BackgroundNotificationChannel.VIP_FRIEND_IM ||
                    channel == BackgroundNotificationChannel.KEYWORD_ALERTS
                ) &&
                deepLink.destination == NotificationDestination.PRIVATE_IM -> "conv_im_$targetId"

            (
                channel == BackgroundNotificationChannel.GROUP_CHAT ||
                    channel == BackgroundNotificationChannel.KEYWORD_ALERTS
                ) &&
                deepLink.destination == NotificationDestination.GROUP_CHAT -> "conv_group_$targetId"

            (
                channel == BackgroundNotificationChannel.PRIVATE_IM ||
                    channel == BackgroundNotificationChannel.KEYWORD_ALERTS
                ) &&
                deepLink.destination == NotificationDestination.CONFERENCE_CHAT -> "conv_conf_$targetId"

            else -> null
        }
    }

    fun resolve(
        snapshot: UnreadConversationSnapshot,
        bubblesEnabled: Boolean,
        sdkInt: Int = Build.VERSION.SDK_INT,
    ): ConversationBubbleSpec? {
        if (sdkInt < MIN_BUBBLE_SDK_INT || !bubblesEnabled) return null
        val shortcutId = shortcutIdFor(snapshot.baseChannel, snapshot.deepLink) ?: return null
        return ConversationBubbleSpec(
            shortcutId = shortcutId,
            displayTitle = snapshot.title.trim().ifEmpty { "Linkpoint" },
            isGroup = snapshot.deepLink.destination == NotificationDestination.GROUP_CHAT ||
                snapshot.deepLink.destination == NotificationDestination.CONFERENCE_CHAT,
            deepLink = snapshot.deepLink,
            desiredHeightDp = DEFAULT_DESIRED_HEIGHT_DP,
        )
    }

    fun resolveForDirectReply(
        target: DirectReplyTarget,
        bubblesEnabled: Boolean,
        sdkInt: Int = Build.VERSION.SDK_INT,
    ): ConversationBubbleSpec? {
        if (sdkInt < MIN_BUBBLE_SDK_INT || !bubblesEnabled) return null
        val deepLink = target.toDeepLink()
        val channel = when (target) {
            is DirectReplyTarget.PrivateIm,
            is DirectReplyTarget.ConferenceChat,
            -> BackgroundNotificationChannel.PRIVATE_IM

            is DirectReplyTarget.GroupChat -> BackgroundNotificationChannel.GROUP_CHAT
        }
        val shortcutId = shortcutIdFor(channel, deepLink) ?: return null
        return ConversationBubbleSpec(
            shortcutId = shortcutId,
            displayTitle = target.conversationTitle.trim().ifEmpty { "Linkpoint" },
            isGroup = target is DirectReplyTarget.GroupChat || target is DirectReplyTarget.ConferenceChat,
            deepLink = deepLink,
            desiredHeightDp = DEFAULT_DESIRED_HEIGHT_DP,
        )
    }

    /**
     * Android 12+ (API 31+) requires `FLAG_MUTABLE` on `BubbleMetadata` `PendingIntent`s so
     * SystemUI can launch and update the floating bubble window.
     */
    fun bubblePendingIntentFlags(sdkInt: Int = Build.VERSION.SDK_INT): Int = if (sdkInt >= Build.VERSION_CODES.S) {
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
    } else {
        PendingIntent.FLAG_UPDATE_CURRENT
    }

    fun bubbleRequestCodeFor(shortcutId: String): Int = BUBBLE_REQUEST_CODE_OFFSET + ((shortcutId.hashCode() and 0x7FFFFFFF) % BUBBLE_REQUEST_CODE_SPAN)

    fun initialsFor(title: String): String {
        val words = title.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return "L"
        val first = words.first().firstOrNull { it.isLetterOrDigit() }
        val second = if (words.size > 1) words[1].firstOrNull { it.isLetterOrDigit() } else null
        return buildString {
            if (first != null) append(first.uppercaseChar())
            if (second != null) append(second.uppercaseChar())
        }.ifEmpty { "L" }
    }

    fun isConversationShortcutId(shortcutId: String): Boolean = shortcutId.startsWith(CONVERSATION_SHORTCUT_ID_PREFIX)

    fun conversationDynamicSlotBudget(
        maxTotalShortcuts: Int,
        staticShortcutCount: Int,
        managedShortcutCount: Int,
    ): Int = (maxTotalShortcuts - staticShortcutCount - managedShortcutCount).coerceAtLeast(0)

    fun selectExcessConversationShortcutIds(
        conversationShortcutIds: List<String>,
        preferredKeepId: String,
        budget: Int,
    ): List<String> {
        val effectiveBudget = budget.coerceAtLeast(0)
        val distinctIds = conversationShortcutIds.distinct()
        if (distinctIds.size <= effectiveBudget) return emptyList()
        if (effectiveBudget == 0) return distinctIds

        val kept = LinkedHashSet<String>(effectiveBudget)
        if (preferredKeepId in distinctIds) {
            kept += preferredKeepId
        }
        for (id in distinctIds.asReversed()) {
            if (kept.size >= effectiveBudget) break
            kept += id
        }
        return distinctIds.filter { it !in kept }
    }

    /**
     * Pushes a `longLived` conversation shortcut so Android caches it for Bubbles and direct-reply
     * notifications, then enforces the remaining dynamic-slot budget by demoting excess `conv_*`
     * IDs via [removeDynamicShortcuts] (never `removeLongLivedShortcuts`) and restoring any
     * managed launcher shortcut displaced on tight launchers.
     */
    fun <T> pushConversationShortcutWithSlotLimit(
        shortcutId: String,
        shortcut: T,
        maxTotalShortcuts: Int,
        staticShortcutCount: Int,
        managedShortcutIds: Set<String>,
        getDynamicShortcuts: () -> List<T>,
        shortcutIdOf: (T) -> String,
        shortcutRankOf: (T) -> Int,
        pushDynamicShortcut: (T) -> Unit,
        removeDynamicShortcuts: (List<String>) -> Unit,
        prepareManagedShortcutForRestore: (T) -> T = { it },
    ) {
        val effectiveCap = if (maxTotalShortcuts > 0) maxTotalShortcuts else LauncherShortcutPlanner.MAX_TOTAL_SHORTCUTS
        val existingBeforePush = getDynamicShortcuts()
        val managedBeforePush = existingBeforePush
            .filter { shortcutIdOf(it) in managedShortcutIds }
            .sortedBy(shortcutRankOf)

        val conversationBudget = conversationDynamicSlotBudget(
            maxTotalShortcuts = effectiveCap,
            staticShortcutCount = staticShortcutCount,
            managedShortcutCount = managedBeforePush.size,
        )

        pushDynamicShortcut(shortcut)

        val dynamicAfterPush = getDynamicShortcuts()
        val convIdsAfterPush = dynamicAfterPush
            .map(shortcutIdOf)
            .filter(::isConversationShortcutId)
        val excessConvIds = selectExcessConversationShortcutIds(
            conversationShortcutIds = convIdsAfterPush,
            preferredKeepId = shortcutId,
            budget = conversationBudget,
        )
        if (excessConvIds.isNotEmpty()) {
            removeDynamicShortcuts(excessConvIds)
        }

        if (managedBeforePush.isNotEmpty()) {
            val presentIdsAfterDemotion = getDynamicShortcuts().mapTo(HashSet(), shortcutIdOf)
            for (managed in managedBeforePush) {
                if (shortcutIdOf(managed) !in presentIdsAfterDemotion) {
                    pushDynamicShortcut(prepareManagedShortcutForRestore(managed))
                }
            }
        }
    }
}
