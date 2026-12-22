package app.linkpoint.viewer

import android.app.NotificationManager
import android.content.Context
import android.service.notification.StatusBarNotification
import app.linkpoint.viewer.data.Prefs
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlin.coroutines.coroutineContext

/**
 * Device-local deferred cleanup queue for superseded Android `NotificationChannel` IDs.
 *
 * When a channel is rotated to a new revision, the prior channel ID is enqueued here instead of
 * being deleted immediately. During cleanup ([drain]), each retired channel ID is deleted only
 * when `NotificationManager.getActiveNotifications()` succeeds and confirms that no active
 * notification or Chat Bubble currently references that channel ID.
 *
 * All `NotificationManager.getActiveNotifications()` and `deleteNotificationChannel()` calls are
 * guarded with [runCatching] so restricted OEM ROMs fall back safely without throwing or deleting
 * channels that may still back active alerts.
 */
object RetiredNotificationChannelCleanupQueue {
    private val queueLock = Any()

    /**
     * Enqueues [channelId] for deferred deletion and immediately runs a best-effort cleanup pass
     * while protecting [protectedChannelId] from deletion.
     */
    fun retireChannel(
        context: Context,
        channelId: String,
        protectedChannelId: String? = null,
        prefs: Prefs? = null,
    ) {
        val trimmed = channelId.trim()
        val protectedTrimmed = protectedChannelId?.trim()?.takeIf { it.isNotEmpty() }
        if (trimmed.isEmpty() || trimmed == protectedTrimmed) return
        val resolvedPrefs = prefs ?: runCatching { Prefs(context) }.getOrNull()
        synchronized(queueLock) {
            if (resolvedPrefs != null) {
                val updated = LinkedHashSet(resolvedPrefs.retiredNotificationChannelIds())
                if (protectedTrimmed != null) {
                    val _ = updated.remove(protectedTrimmed)
                }
                val _ = updated.add(trimmed)
                resolvedPrefs.setRetiredNotificationChannelIds(updated)
            }
        }
        val _ = drain(
            context = context,
            protectedChannelIds = setOfNotNull(protectedTrimmed),
            prefs = resolvedPrefs,
            extraCandidateIds = if (resolvedPrefs == null) setOf(trimmed) else emptySet(),
        )
    }

    /**
     * Attempts to delete all queued retired channel IDs that have no active notifications or
     * Chat Bubbles referencing them. Returns the set of channel IDs deleted during this pass.
     */
    fun drain(
        context: Context,
        protectedChannelIds: Set<String> = emptySet(),
        prefs: Prefs? = null,
        extraCandidateIds: Set<String> = emptySet(),
        activeNotificationsProvider: (NotificationManager) -> Array<StatusBarNotification>? = { nm ->
            nm.activeNotifications
        },
    ): Set<String> = synchronized(queueLock) {
        val resolvedPrefs = prefs ?: runCatching { Prefs(context) }.getOrNull()
        val queued = LinkedHashSet<String>()
        if (resolvedPrefs != null) {
            val _ = queued.addAll(resolvedPrefs.retiredNotificationChannelIds())
        }
        val _ = queued.addAll(extraCandidateIds.map { it.trim() }.filter { it.isNotEmpty() })
        if (queued.isEmpty()) return@synchronized emptySet()

        val cleanedProtected = protectedChannelIds.asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toSet()

        val nm = runCatching { context.getSystemService(NotificationManager::class.java) }.getOrNull()
            ?: return@synchronized emptySet()
        val activeNotifications = runCatching { activeNotificationsProvider(nm) }.getOrNull()
            ?: return@synchronized emptySet()

        val activeChannelIds = activeNotifications.asSequence()
            .mapNotNull { sbn -> sbn.notification?.channelId?.trim()?.takeIf { it.isNotEmpty() } }
            .toSet()

        val remaining = LinkedHashSet<String>()
        val deleted = LinkedHashSet<String>()
        for (retiredId in queued) {
            when {
                retiredId in cleanedProtected -> {
                    // Never delete an actively protected channel ID; drop stale queue entry.
                }

                retiredId in activeChannelIds -> {
                    val _ = remaining.add(retiredId)
                }

                else -> {
                    val deleteResult = runCatching { nm.deleteNotificationChannel(retiredId) }
                    if (deleteResult.isSuccess) {
                        val _ = deleted.add(retiredId)
                    } else {
                        val _ = remaining.add(retiredId)
                    }
                }
            }
        }
        resolvedPrefs?.setRetiredNotificationChannelIds(remaining)
        deleted
    }

    /** Returns the currently queued retired channel IDs (for diagnostics and tests). */
    fun pendingChannelIds(context: Context, prefs: Prefs? = null): Set<String> = synchronized(queueLock) {
        val resolvedPrefs = prefs ?: runCatching { Prefs(context) }.getOrNull()
        resolvedPrefs?.retiredNotificationChannelIds().orEmpty()
    }
}

/**
 * Serializes and conflates off-main-thread foreground notification cleanup passes so rapid
 * foreground transitions cancel prior in-flight work before querying `NotificationManager`,
 * cancelling non-bubble notifications, or refreshing the summary notification.
 */
internal class ForegroundNotificationCleanupCoordinator(
    private val scope: CoroutineScope,
    private val ioDispatcher: CoroutineDispatcher,
    private val poster: BackgroundNotificationPoster,
    private val store: UnreadNotificationStore,
    private val openBubbleConversationKeys: () -> Set<String>,
    private val seenWorldAlertKeys: MutableSet<String>,
    private val lastAlertTimeByConversation: MutableMap<String, Long>,
    private val syncSummary: () -> Unit,
) {
    private val lock = Any()
    private var activeJob: Job? = null

    fun schedule() {
        val job = synchronized(lock) {
            val previous = activeJob
            previous?.cancel()
            val next = scope.launch(ioDispatcher, CoroutineStart.LAZY) {
                previous?.join()
                coroutineContext.ensureActive()
                val activeBubbleIds = poster.activeBubbleNotificationIds()
                coroutineContext.ensureActive()
                val openBubbleKeys = openBubbleConversationKeys()
                val cancelledIds = store.clearAllExcept(
                    preservedNotificationIds = activeBubbleIds,
                    preservedConversationKeys = openBubbleKeys,
                )
                for (id in cancelledIds) {
                    if (id != NotificationIdAllocator.FOREGROUND_SERVICE_NOTIFICATION_ID) {
                        poster.cancel(id)
                    }
                }
                synchronized(seenWorldAlertKeys) {
                    seenWorldAlertKeys.clear()
                }
                val remainingKeys = store.activeConversations().mapTo(HashSet()) { it.conversationKey }
                synchronized(lastAlertTimeByConversation) {
                    val _ = lastAlertTimeByConversation.keys.retainAll(remainingKeys)
                }
                coroutineContext.ensureActive()
                syncSummary()
            }
            activeJob = next
            next
        }
        val _ = job.start()
    }

    fun cancel() {
        synchronized(lock) {
            activeJob?.cancel()
            activeJob = null
        }
    }

    suspend fun await() {
        while (true) {
            val current = synchronized(lock) { activeJob } ?: return
            current.join()
            val latest = synchronized(lock) { activeJob }
            if (latest == null || latest === current) return
        }
    }
}
