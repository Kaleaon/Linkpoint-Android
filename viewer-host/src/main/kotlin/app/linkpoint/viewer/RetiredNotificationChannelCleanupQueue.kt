package app.linkpoint.viewer

import android.app.NotificationManager
import android.content.Context
import android.service.notification.StatusBarNotification
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.retiredNotificationChannelGroupIds
import app.linkpoint.viewer.data.retiredNotificationChannelIds
import app.linkpoint.viewer.data.setRetiredNotificationChannelGroupIds
import app.linkpoint.viewer.data.setRetiredNotificationChannelIds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong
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

    /**
     * Enqueues a retired Android `NotificationChannelGroup` [groupId] for deferred deletion and
     * immediately runs a best-effort cleanup pass while protecting [protectedGroupIds].
     */
    fun retireChannelGroup(
        context: Context,
        groupId: String,
        protectedGroupIds: Set<String> = emptySet(),
        prefs: Prefs? = null,
    ) {
        val trimmed = groupId.trim()
        val cleanedProtected = protectedGroupIds.asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toSet()
        if (trimmed.isEmpty() || trimmed in cleanedProtected) return
        val resolvedPrefs = prefs ?: runCatching { Prefs(context) }.getOrNull()
        synchronized(queueLock) {
            if (resolvedPrefs != null) {
                val updated = LinkedHashSet(resolvedPrefs.retiredNotificationChannelGroupIds())
                for (protectedId in cleanedProtected) {
                    val _ = updated.remove(protectedId)
                }
                val _ = updated.add(trimmed)
                resolvedPrefs.setRetiredNotificationChannelGroupIds(updated)
            }
        }
        val _ = drainGroups(
            context = context,
            protectedGroupIds = cleanedProtected,
            prefs = resolvedPrefs,
            extraCandidateGroupIds = if (resolvedPrefs == null) setOf(trimmed) else emptySet(),
        )
    }

    /**
     * Attempts to delete all queued retired `NotificationChannelGroup` IDs that have no active
     * notifications referencing any channel in that group. Returns the set of group IDs deleted
     * during this pass.
     */
    fun drainGroups(
        context: Context,
        protectedGroupIds: Set<String> = emptySet(),
        prefs: Prefs? = null,
        extraCandidateGroupIds: Set<String> = emptySet(),
        activeNotificationsProvider: (NotificationManager) -> Array<StatusBarNotification>? = { nm ->
            nm.activeNotifications
        },
    ): Set<String> = synchronized(queueLock) {
        val resolvedPrefs = prefs ?: runCatching { Prefs(context) }.getOrNull()
        val queued = LinkedHashSet<String>()
        if (resolvedPrefs != null) {
            val _ = queued.addAll(resolvedPrefs.retiredNotificationChannelGroupIds())
        }
        val _ = queued.addAll(extraCandidateGroupIds.map { it.trim() }.filter { it.isNotEmpty() })
        if (queued.isEmpty()) return@synchronized emptySet()

        val cleanedProtected = protectedGroupIds.asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toSet()

        val nm = runCatching { context.getSystemService(NotificationManager::class.java) }.getOrNull()
            ?: return@synchronized emptySet()
        val activeNotifications = runCatching { activeNotificationsProvider(nm) }.getOrNull()
            ?: return@synchronized emptySet()

        val activeGroupIds = activeNotifications.asSequence()
            .mapNotNull { sbn -> sbn.notification?.channelId?.trim()?.takeIf { it.isNotEmpty() } }
            .mapNotNull { channelId ->
                runCatching { nm.getNotificationChannel(channelId)?.group?.trim() }.getOrNull()
            }
            .filter { it.isNotEmpty() }
            .toSet()

        val remaining = LinkedHashSet<String>()
        val deleted = LinkedHashSet<String>()
        for (retiredGroupId in queued) {
            when {
                retiredGroupId in cleanedProtected -> {
                    // Never delete an actively protected group ID; drop stale queue entry.
                }

                retiredGroupId in activeGroupIds -> {
                    val _ = remaining.add(retiredGroupId)
                }

                else -> {
                    val deleteResult = runCatching { nm.deleteNotificationChannelGroup(retiredGroupId) }
                    if (deleteResult.isSuccess) {
                        val _ = deleted.add(retiredGroupId)
                    } else {
                        val _ = remaining.add(retiredGroupId)
                    }
                }
            }
        }
        resolvedPrefs?.setRetiredNotificationChannelGroupIds(remaining)
        deleted
    }

    /** Returns the currently queued retired channel group IDs (for diagnostics and tests). */
    fun pendingChannelGroupIds(context: Context, prefs: Prefs? = null): Set<String> = synchronized(queueLock) {
        val resolvedPrefs = prefs ?: runCatching { Prefs(context) }.getOrNull()
        resolvedPrefs?.retiredNotificationChannelGroupIds().orEmpty()
    }
}

/**
 * Single-consumer FIFO worker executing notification IPC tasks (`poster.cancel()`, `syncSummary()`,
 * and foreground cleanup passes) off the main thread on [ioDispatcher].
 *
 * Launches an on-demand drainer coroutine only while work is queued so callers using
 * `Dispatchers.Unconfined` in unit tests drain synchronously without leaking background coroutines,
 * while production callers on `Dispatchers.IO` execute strictly serialized in FIFO order.
 */
class SerializedNotificationIpcQueue(
    private val scope: CoroutineScope,
    private val ioDispatcher: CoroutineDispatcher,
    private val ioDispatcherProvider: (() -> CoroutineDispatcher)? = null,
) {
    private val lock = Any()
    private val pending = ArrayDeque<suspend () -> Unit>()
    private var activeJob: Job? = null

    fun enqueue(task: suspend () -> Unit) {
        val jobToStart = synchronized(lock) {
            pending.addLast(task)
            if (activeJob != null) {
                null
            } else {
                launchDrainerLocked()
            }
        }
        if (jobToStart != null) {
            val _ = jobToStart.start()
        }
    }

    private fun launchDrainerLocked(): Job {
        lateinit var job: Job
        job = scope.launch(ioDispatcherProvider?.invoke() ?: ioDispatcher, CoroutineStart.LAZY) {
            try {
                while (true) {
                    val next = synchronized(lock) {
                        if (pending.isEmpty()) {
                            if (activeJob === job) {
                                activeJob = null
                            }
                            null
                        } else {
                            pending.removeFirst()
                        }
                    } ?: return@launch
                    try {
                        next()
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Throwable) {
                        // Contain per-task failures so subsequent queued IPC tasks still drain in FIFO order.
                    }
                }
            } finally {
                synchronized(lock) {
                    if (activeJob === job) {
                        activeJob = null
                    }
                }
            }
        }
        activeJob = job
        val _ = job.invokeOnCompletion {
            synchronized(lock) {
                if (activeJob === job) {
                    activeJob = null
                }
            }
        }
        return job
    }

    suspend fun awaitIdle() {
        while (true) {
            val current = synchronized(lock) {
                activeJob ?: if (pending.isNotEmpty() && scope.isActive) {
                    launchDrainerLocked()
                } else {
                    null
                }
            } ?: return
            val _ = current.start()
            current.join()
        }
    }
}

/**
 * Serializes and conflates off-main-thread foreground notification cleanup passes on the shared
 * [SerializedNotificationIpcQueue] so rapid foreground transitions supersede prior in-flight work
 * before mutating unread state while preserving strict FIFO ordering against conversation clears,
 * bubble registration, and logout.
 */
internal class ForegroundNotificationCleanupCoordinator(
    private val ipcQueue: SerializedNotificationIpcQueue,
    private val poster: BackgroundNotificationPoster,
    private val store: UnreadNotificationStore,
    private val openBubbleConversationKeys: () -> Set<String>,
    private val seenWorldAlertKeys: MutableSet<String>,
    private val lastAlertTimeByConversation: MutableMap<String, Long>,
    private val syncSummary: () -> Unit,
) {
    private val generation = AtomicLong(0L)

    fun schedule() {
        val scheduledGeneration = generation.incrementAndGet()
        ipcQueue.enqueue {
            if (generation.get() != scheduledGeneration) return@enqueue
            coroutineContext.ensureActive()
            val activeBubbleIds = poster.activeBubbleNotificationIds()
            if (generation.get() != scheduledGeneration) return@enqueue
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
            if (generation.get() != scheduledGeneration) return@enqueue
            coroutineContext.ensureActive()
            syncSummary()
        }
    }

    fun cancel() {
        val _ = generation.incrementAndGet()
    }

    suspend fun await() = ipcQueue.awaitIdle()
}
