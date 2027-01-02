package app.linkpoint.viewer.notifications

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.viewer.AndroidBackgroundNotificationPoster
import app.linkpoint.viewer.BackgroundNotificationChannel
import app.linkpoint.viewer.BackgroundNotificationChannelConfig
import app.linkpoint.viewer.BackgroundNotificationManager
import app.linkpoint.viewer.BackgroundNotificationPoster
import app.linkpoint.viewer.NotificationDeepLink
import app.linkpoint.viewer.NotificationDestination
import app.linkpoint.viewer.NotificationIdAllocator
import app.linkpoint.viewer.RetiredNotificationChannelCleanupQueue
import app.linkpoint.viewer.UnreadConversationSnapshot
import app.linkpoint.viewer.UnreadSummarySnapshot
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.setRetiredNotificationChannelIds
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.CoroutineContext

@RunWith(RobolectricTestRunner::class)
class NotificationIpcSerializationRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun allClearBubbleLogoutAndMarkReadMethodsUpdateStateSynchronouslyAndRunIpcOffMain() {
        val mainThread = Thread.currentThread()
        val ioExecutor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "test-notif-ipc-io")
        }
        val ioDispatcher = ioExecutor.asCoroutineDispatcher()
        val releaseIo = CountDownLatch(1)
        val gatedDispatcher = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) {
                ioDispatcher.dispatch(context) {
                    val _ = releaseIo.await(5, TimeUnit.SECONDS)
                    block.run()
                }
            }
        }

        val cancelThreads = CopyOnWriteArrayList<Thread>()
        val summaryThreads = CopyOnWriteArrayList<Thread>()
        val cancelledIds = CopyOnWriteArrayList<Int>()
        val latestSummary = AtomicReference<UnreadSummarySnapshot?>(null)
        val postedConversations = ConcurrentHashMap<Int, UnreadConversationSnapshot>()

        val poster = object : BackgroundNotificationPoster {
            override fun ensureChannelsRegistered() = Unit

            override fun postConversation(
                snapshot: UnreadConversationSnapshot,
                onlyAlertOnce: Boolean,
                silent: Boolean,
            ) {
                val _ = postedConversations.put(snapshot.notificationId, snapshot)
            }

            override fun postSummary(snapshot: UnreadSummarySnapshot) {
                val _ = summaryThreads.add(Thread.currentThread())
                latestSummary.set(snapshot)
            }

            override fun cancel(notificationId: Int) {
                val _ = cancelThreads.add(Thread.currentThread())
                val _ = cancelledIds.add(notificationId)
                if (notificationId == NotificationIdAllocator.SUMMARY_NOTIFICATION_ID) {
                    latestSummary.set(null)
                } else {
                    val _ = postedConversations.remove(notificationId)
                }
            }
        }

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val session = ViewerSession(UrlConnectionHttp(), scope)
            val manager = BackgroundNotificationManager(
                session = session,
                scope = scope,
                appInForeground = MutableStateFlow(false),
                notifyPrivateIm = MutableStateFlow(true),
                notifyGroupChat = MutableStateFlow(true),
                notifyLocalChat = MutableStateFlow(true),
                notifyWorldAlerts = MutableStateFlow(true),
                notifyInventoryOffers = MutableStateFlow(true),
                notifyRadarAlerts = MutableStateFlow(true),
                poster = poster,
                ioDispatcher = gatedDispatcher,
            )

            val imPeer = UUID.randomUUID()
            val bubblePeer = UUID.randomUUID()
            val confSession = UUID.randomUUID()
            val groupId = UUID.randomUUID()
            val markReadPeer = UUID.randomUUID()
            val logoutPeer = UUID.randomUUID()

            fun seed(
                key: String,
                channel: BackgroundNotificationChannel,
                title: String,
                destination: NotificationDestination,
                targetId: UUID? = null,
            ): Int = manager.store.appendMessage(
                conversationKey = key,
                baseChannel = channel,
                title = title,
                lineText = "Unread line for $title",
                timestampMs = 1_000L,
                deepLink = NotificationDeepLink(
                    destination = destination,
                    targetId = targetId,
                    displayName = title,
                ),
            )!!.notificationId

            val imId = seed(
                key = BackgroundNotificationManager.privateImKey(imPeer),
                channel = BackgroundNotificationChannel.PRIVATE_IM,
                title = "Alice",
                destination = NotificationDestination.PRIVATE_IM,
                targetId = imPeer,
            )
            val bubbleKey = BackgroundNotificationManager.privateImKey(bubblePeer)
            val _ = seed(
                key = bubbleKey,
                channel = BackgroundNotificationChannel.PRIVATE_IM,
                title = "Bubble",
                destination = NotificationDestination.PRIVATE_IM,
                targetId = bubblePeer,
            )
            val confId = seed(
                key = BackgroundNotificationManager.conferenceChatKey(confSession),
                channel = BackgroundNotificationChannel.PRIVATE_IM,
                title = "Conf Room",
                destination = NotificationDestination.CONFERENCE_CHAT,
                targetId = confSession,
            )
            val groupIdNotif = seed(
                key = BackgroundNotificationManager.groupChatKey(groupId),
                channel = BackgroundNotificationChannel.GROUP_CHAT,
                title = "Builders",
                destination = NotificationDestination.GROUP_CHAT,
                targetId = groupId,
            )
            val localId = seed(
                key = NotificationIdAllocator.KEY_LOCAL_CHAT,
                channel = BackgroundNotificationChannel.LOCAL_CHAT,
                title = "Local Chat",
                destination = NotificationDestination.LOCAL_CHAT,
            )
            val worldId = seed(
                key = NotificationIdAllocator.KEY_WORLD_ALERTS,
                channel = BackgroundNotificationChannel.WORLD_ALERTS,
                title = "World Alerts",
                destination = NotificationDestination.WORLD_ALERTS,
            )
            val offerId = seed(
                key = NotificationIdAllocator.KEY_INVENTORY_OFFERS,
                channel = BackgroundNotificationChannel.INVENTORY_OFFERS,
                title = "Offers",
                destination = NotificationDestination.WORLD_ALERTS,
            )
            val radarId = seed(
                key = NotificationIdAllocator.KEY_RADAR_ALERTS,
                channel = BackgroundNotificationChannel.RADAR_ALERTS,
                title = "Radar",
                destination = NotificationDestination.WORLD_ALERTS,
            )
            val markReadId = seed(
                key = BackgroundNotificationManager.privateImKey(markReadPeer),
                channel = BackgroundNotificationChannel.PRIVATE_IM,
                title = "Grace",
                destination = NotificationDestination.PRIVATE_IM,
                targetId = markReadPeer,
            )
            val logoutId = seed(
                key = BackgroundNotificationManager.privateImKey(logoutPeer),
                channel = BackgroundNotificationChannel.PRIVATE_IM,
                title = "Heidi",
                destination = NotificationDestination.PRIVATE_IM,
                targetId = logoutPeer,
            )

            // Invoke every clear / bubble / mark-read / logout entry point on Main while IO is gated.
            val bubbleToken = Any()
            manager.registerOpenBubbleConversation(bubbleToken, bubbleKey)
            assertTrue("Open bubble token must be visible immediately on caller thread", manager.isConversationOpenInBubble(bubbleKey))
            assertEquals("Bubble conversation unread count must update synchronously", 0, manager.store.snapshotFor(bubbleKey)?.totalUnreadCount)

            manager.clearPrivateIm(imPeer)
            assertNull("Private IM must be cleared synchronously from store", manager.store.snapshotFor(BackgroundNotificationManager.privateImKey(imPeer)))

            manager.clearConferenceChat(confSession)
            assertNull("Conference chat must be cleared synchronously from store", manager.store.snapshotFor(BackgroundNotificationManager.conferenceChatKey(confSession)))

            manager.clearGroupChat(groupId)
            assertNull("Group chat must be cleared synchronously from store", manager.store.snapshotFor(BackgroundNotificationManager.groupChatKey(groupId)))

            manager.clearLocalChat()
            assertNull("Local chat must be cleared synchronously from store", manager.store.snapshotFor(NotificationIdAllocator.KEY_LOCAL_CHAT))

            manager.clearWorldAlerts()
            assertNull("World alerts must be cleared synchronously from store", manager.store.snapshotFor(NotificationIdAllocator.KEY_WORLD_ALERTS))

            manager.clearInventoryOffers()
            assertNull("Inventory offers must be cleared synchronously from store", manager.store.snapshotFor(NotificationIdAllocator.KEY_INVENTORY_OFFERS))

            manager.clearRadarAlerts()
            assertNull("Radar alerts must be cleared synchronously from store", manager.store.snapshotFor(NotificationIdAllocator.KEY_RADAR_ALERTS))

            manager.onDirectReplyMarkedRead(
                MarkAsReadRequest(
                    target = DirectReplyTarget.PrivateIm(peerId = markReadPeer, sessionId = markReadPeer, peerName = "Grace"),
                    notificationId = markReadId,
                    channelId = BackgroundNotificationChannel.PRIVATE_IM.channelId,
                    groupKey = BackgroundNotificationManager.GROUP_KEY_MESSAGES,
                ),
            )
            assertNull("Mark-as-read conversation must be cleared synchronously from store", manager.store.snapshotFor(BackgroundNotificationManager.privateImKey(markReadPeer)))

            manager.cancelAllBackgroundNotifications()
            assertTrue("Logout must clear store synchronously", manager.store.activeConversations().isEmpty())

            // Zero poster IPC should have executed on Main while gatedDispatcher is held.
            assertTrue("poster.cancel() must not run on Main", cancelThreads.isEmpty())
            assertTrue("poster.postSummary() must not run on Main", summaryThreads.isEmpty())

            releaseIo.countDown()
            runBlocking { manager.awaitPendingIpc() }

            assertTrue("Expected poster.cancel() calls on IO", cancelThreads.isNotEmpty())
            assertTrue("All poster.cancel() calls must run off Main", cancelThreads.all { it != mainThread && it.name.startsWith("test-notif-ipc-io") })
            assertTrue("All poster.postSummary() calls must run off Main", summaryThreads.all { it != mainThread && it.name.startsWith("test-notif-ipc-io") })
            assertTrue(
                "All cleared notification IDs must be cancelled",
                listOf(imId, confId, groupIdNotif, localId, worldId, offerId, radarId, markReadId, logoutId).all { it in cancelledIds },
            )
            assertFalse(
                "Foreground service notification ID 1 must never be cancelled",
                NotificationIdAllocator.FOREGROUND_SERVICE_NOTIFICATION_ID in cancelledIds,
            )
            assertNull("Summary must not be revived after logout", latestSummary.get())
        } finally {
            releaseIo.countDown()
            scope.cancel()
            ioDispatcher.close()
            ioExecutor.shutdownNow()
        }
    }

    @Test
    fun rapidInterleavedClearBubbleForegroundAndLogoutRunFifoWithoutRevivingSummary() {
        val mainThread = Thread.currentThread()
        val ioExecutor = Executors.newFixedThreadPool(4) { runnable ->
            Thread(runnable, "test-notif-fifo-pool")
        }
        val ioDispatcher = ioExecutor.asCoroutineDispatcher()
        val releaseFirstCancel = CountDownLatch(1)
        val firstCancelStarted = CountDownLatch(1)
        val events = CopyOnWriteArrayList<String>()
        val latestSummary = AtomicReference<UnreadSummarySnapshot?>(null)
        val ipcThreads = CopyOnWriteArrayList<Thread>()

        val poster = object : BackgroundNotificationPoster {
            override fun ensureChannelsRegistered() = Unit

            override fun postConversation(
                snapshot: UnreadConversationSnapshot,
                onlyAlertOnce: Boolean,
                silent: Boolean,
            ) = Unit

            override fun postSummary(snapshot: UnreadSummarySnapshot) {
                val _ = ipcThreads.add(Thread.currentThread())
                val _ = events.add("postSummary:${snapshot.totalUnreadCount}")
                latestSummary.set(snapshot)
            }

            override fun cancel(notificationId: Int) {
                val _ = ipcThreads.add(Thread.currentThread())
                val _ = events.add("cancel:$notificationId")
                if (events.size == 1) {
                    firstCancelStarted.countDown()
                    val _ = releaseFirstCancel.await(5, TimeUnit.SECONDS)
                }
                if (notificationId == NotificationIdAllocator.SUMMARY_NOTIFICATION_ID) {
                    latestSummary.set(null)
                }
            }

            override fun activeBubbleNotificationIds(): Set<Int> {
                val _ = ipcThreads.add(Thread.currentThread())
                val _ = events.add("activeBubbles")
                return emptySet()
            }
        }

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val session = ViewerSession(UrlConnectionHttp(), scope)
            val manager = BackgroundNotificationManager(
                session = session,
                scope = scope,
                appInForeground = MutableStateFlow(false),
                notifyPrivateIm = MutableStateFlow(true),
                notifyGroupChat = MutableStateFlow(true),
                notifyLocalChat = MutableStateFlow(false),
                notifyWorldAlerts = MutableStateFlow(true),
                poster = poster,
                ioDispatcher = ioDispatcher,
            )

            val peerA = UUID.randomUUID()
            val peerB = UUID.randomUUID()
            val peerC = UUID.randomUUID()
            manager.onIncomingChatEntry(
                ChatEntry(1L, ChatKind.IM, peerA, "Alice", "Msg A", sessionId = peerA, timestampMs = 1_000L),
            )
            manager.onIncomingChatEntry(
                ChatEntry(2L, ChatKind.IM, peerB, "Bob", "Msg B", sessionId = peerB, timestampMs = 2_000L),
            )
            manager.onIncomingChatEntry(
                ChatEntry(3L, ChatKind.IM, peerC, "Carol", "Msg C", sessionId = peerC, timestampMs = 3_000L),
            )
            val idA = manager.store.snapshotFor(BackgroundNotificationManager.privateImKey(peerA))!!.notificationId
            val idB = manager.store.snapshotFor(BackgroundNotificationManager.privateImKey(peerB))!!.notificationId
            val idC = manager.store.snapshotFor(BackgroundNotificationManager.privateImKey(peerC))!!.notificationId
            runBlocking { manager.awaitPendingIpc() }
            events.clear()
            ipcThreads.clear()

            // Enqueue rapid sequence while first cancel blocks on multi-threaded pool.
            manager.clearPrivateIm(peerA)
            assertTrue("Expected first cancel to enter IO worker", firstCancelStarted.await(5, TimeUnit.SECONDS))

            manager.registerOpenBubbleConversation(Any(), BackgroundNotificationManager.privateImKey(peerB))
            manager.onAppForegrounded()
            manager.cancelAllBackgroundNotifications()

            releaseFirstCancel.countDown()
            runBlocking { manager.awaitPendingIpc() }

            assertEquals("First event must be peerA cancel in FIFO order", "cancel:$idA", events.first())
            assertTrue("Peer B must be cancelled by logout", "cancel:$idB" in events)
            assertTrue("Peer C must be cancelled by logout", "cancel:$idC" in events)
            assertFalse(
                "Cancelled foreground cleanup must not query activeBubbles after logout",
                "activeBubbles" in events,
            )
            assertFalse(
                "Older clear or bubble registration must not revive summary after logout",
                events.any { it.startsWith("postSummary:") },
            )
            assertNull("Summary must remain cancelled after logout", latestSummary.get())
            assertTrue("All IPC must run off Main", ipcThreads.isNotEmpty() && ipcThreads.all { it != mainThread })
        } finally {
            releaseFirstCancel.countDown()
            scope.cancel()
            ioDispatcher.close()
            ioExecutor.shutdownNow()
        }
    }

    @Test
    fun androidPosterCancelDrainsRetiredChannelsOffMain() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val nm = context.getSystemService(NotificationManager::class.java)!!
        val retiredChannelId = "private_im_v1_retired_test"
        nm.createNotificationChannel(
            NotificationChannel(retiredChannelId, "Retired", NotificationManager.IMPORTANCE_DEFAULT),
        )
        val prefs = Prefs(context)
        prefs.setRetiredNotificationChannelIds(setOf(retiredChannelId))

        val ioExecutor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "test-retired-drain-io")
        }
        val ioDispatcher = ioExecutor.asCoroutineDispatcher()
        val releaseIo = CountDownLatch(1)
        val gatedDispatcher = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) {
                ioDispatcher.dispatch(context) {
                    val _ = releaseIo.await(5, TimeUnit.SECONDS)
                    block.run()
                }
            }
        }

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val session = ViewerSession(UrlConnectionHttp(), scope)
            val poster = AndroidBackgroundNotificationPoster(
                context = context,
                channelConfigProvider = { BackgroundNotificationChannelConfig() },
            )
            val manager = BackgroundNotificationManager(
                session = session,
                scope = scope,
                appInForeground = MutableStateFlow(false),
                notifyPrivateIm = MutableStateFlow(true),
                notifyGroupChat = MutableStateFlow(true),
                notifyLocalChat = MutableStateFlow(false),
                notifyWorldAlerts = MutableStateFlow(true),
                poster = poster,
                ioDispatcher = gatedDispatcher,
            )
            val peer = UUID.randomUUID()
            val key = BackgroundNotificationManager.privateImKey(peer)
            val snapshot = manager.store.appendMessage(
                conversationKey = key,
                baseChannel = BackgroundNotificationChannel.PRIVATE_IM,
                title = "Alice",
                lineText = "Hello",
                timestampMs = 1_000L,
                deepLink = NotificationDeepLink(
                    destination = NotificationDestination.PRIVATE_IM,
                    targetId = peer,
                    displayName = "Alice",
                ),
            )!!
            nm.notify(
                snapshot.notificationId,
                Notification.Builder(context, retiredChannelId)
                    .setSmallIcon(android.R.drawable.stat_notify_chat)
                    .setContentTitle("Alice")
                    .build(),
            )

            // Clear on Main while IO is gated: retired channel must NOT be drained synchronously on Main.
            manager.clearPrivateIm(peer)
            assertNull("Store must clear synchronously on Main", manager.store.snapshotFor(key))
            assertTrue(
                "Retired channel must not be drained synchronously on Main",
                retiredChannelId in RetiredNotificationChannelCleanupQueue.pendingChannelIds(context, prefs),
            )

            releaseIo.countDown()
            runBlocking { manager.awaitPendingIpc() }

            assertFalse(
                "Retired channel must be drained on IO worker after cancel",
                retiredChannelId in RetiredNotificationChannelCleanupQueue.pendingChannelIds(context, prefs),
            )
            assertNull(
                "Retired notification channel should be deleted by IO worker",
                nm.getNotificationChannel(retiredChannelId),
            )
        } finally {
            releaseIo.countDown()
            scope.cancel()
            ioDispatcher.close()
            ioExecutor.shutdownNow()
        }
    }

    @Test
    fun failTrackedDirectRepliesAfterCancelsBeforePostingDisconnectAlertOnSameId() {
        val mainThread = Thread.currentThread()
        val ioExecutor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "test-notif-disconnect-io")
        }
        val ioDispatcher = ioExecutor.asCoroutineDispatcher()
        val gate = AtomicReference(CountDownLatch(0))
        val gatedDispatcher = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) {
                ioDispatcher.dispatch(context) {
                    val _ = gate.get().await(5, TimeUnit.SECONDS)
                    block.run()
                }
            }
        }

        val events = CopyOnWriteArrayList<String>()
        val ipcThreads = CopyOnWriteArrayList<Thread>()
        val activeNotifications = ConcurrentHashMap<Int, String>()

        val poster = object : BackgroundNotificationPoster {
            override fun ensureChannelsRegistered() = Unit

            override fun postConversation(
                snapshot: UnreadConversationSnapshot,
                onlyAlertOnce: Boolean,
                silent: Boolean,
            ) {
                val _ = ipcThreads.add(Thread.currentThread())
                val _ = events.add("postConversation:${snapshot.notificationId}")
                val _ = activeNotifications.put(snapshot.notificationId, "conversation:${snapshot.latestLine}")
            }

            override fun postSummary(snapshot: UnreadSummarySnapshot) {
                val _ = ipcThreads.add(Thread.currentThread())
                val _ = events.add("postSummary:${snapshot.totalUnreadCount}")
            }

            override fun cancel(notificationId: Int) {
                val _ = ipcThreads.add(Thread.currentThread())
                val _ = events.add("cancel:$notificationId")
                val _ = activeNotifications.remove(notificationId)
            }

            override fun postDirectReplyQueued(
                request: DirectReplyRequest,
                senderName: String,
                timestampMs: Long,
                snapshot: UnreadConversationSnapshot?,
            ) {
                val _ = ipcThreads.add(Thread.currentThread())
                val _ = events.add("postQueued:${request.notificationId}")
                val _ = activeNotifications.put(request.notificationId, "queued:${request.replyText}")
            }

            override fun postDirectReplyDisconnected(request: DirectReplyRequest) {
                val _ = ipcThreads.add(Thread.currentThread())
                val _ = events.add("postDisconnected:${request.notificationId}")
                val _ = activeNotifications.put(request.notificationId, "disconnected:${request.replyText}")
            }
        }

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val session = ViewerSession(UrlConnectionHttp(), scope)
            val manager = BackgroundNotificationManager(
                session = session,
                scope = scope,
                appInForeground = MutableStateFlow(false),
                notifyPrivateIm = MutableStateFlow(true),
                notifyGroupChat = MutableStateFlow(true),
                notifyLocalChat = MutableStateFlow(false),
                notifyWorldAlerts = MutableStateFlow(true),
                poster = poster,
                ioDispatcher = gatedDispatcher,
            )

            val peer = UUID.randomUUID()
            manager.onIncomingChatEntry(
                ChatEntry(1L, ChatKind.IM, peer, "Alice", "Still there?", sessionId = peer, timestampMs = 1_000L),
            )
            val notifId = manager.store.snapshotFor(BackgroundNotificationManager.privateImKey(peer))!!.notificationId
            val replyRequest = DirectReplyRequest(
                target = DirectReplyTarget.PrivateIm(peerId = peer, sessionId = peer, peerName = "Alice"),
                replyText = "On my way!",
                notificationId = notifId,
                channelId = BackgroundNotificationChannel.PRIVATE_IM.channelId,
                groupKey = BackgroundNotificationManager.GROUP_KEY_MESSAGES,
            )
            manager.onDirectReplyQueued(replyRequest, senderName = "You", timestampMs = 2_000L, clientId = "drain-1")
            runBlocking { manager.awaitPendingIpc() }

            events.clear()
            ipcThreads.clear()

            // Gate IO so cancelAllBackgroundNotifications() cannot finish before failTrackedDirectRepliesAfter returns.
            val releaseGate = CountDownLatch(1)
            gate.set(releaseGate)

            manager.failTrackedDirectRepliesAfter(listOf("drain-1")) {
                manager.cancelAllBackgroundNotifications()
            }

            // Store and tracked reply state must update synchronously on Main with zero Main-thread poster IPC.
            assertEquals(0, manager.trackedQueuedReplyCount())
            assertTrue(manager.store.activeConversations().isEmpty())
            assertTrue("No poster IPC should run on Main while IO is gated", events.isEmpty())

            releaseGate.countDown()
            runBlocking { manager.awaitPendingIpc() }

            val cancelIndex = events.indexOf("cancel:$notifId")
            val disconnectIndex = events.indexOf("postDisconnected:$notifId")
            assertTrue("Expected cancel:$notifId in events=$events", cancelIndex >= 0)
            assertTrue("Expected postDisconnected:$notifId in events=$events", disconnectIndex >= 0)
            assertTrue(
                "cancel must execute strictly before postDisconnected (events=$events)",
                cancelIndex < disconnectIndex,
            )
            assertEquals(
                "Disconnect alert must remain active and not be erased by delayed cancel",
                "disconnected:On my way!",
                activeNotifications[notifId],
            )
            assertTrue(
                "All IPC calls must run off Main on IO worker",
                ipcThreads.isNotEmpty() && ipcThreads.all { it != mainThread && it.name.startsWith("test-notif-disconnect-io") },
            )
        } finally {
            gate.get().countDown()
            scope.cancel()
            ioDispatcher.close()
            ioExecutor.shutdownNow()
        }
    }

    @Test
    fun clearConversationCancelsBeforeRepostingSameDeterministicIdAndSyncsSummary() {
        val mainThread = Thread.currentThread()
        val ioExecutor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "test-notif-repost-io")
        }
        val ioDispatcher = ioExecutor.asCoroutineDispatcher()
        val gate = AtomicReference(CountDownLatch(0))
        val gatedDispatcher = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) {
                ioDispatcher.dispatch(context) {
                    val _ = gate.get().await(5, TimeUnit.SECONDS)
                    block.run()
                }
            }
        }

        val events = CopyOnWriteArrayList<String>()
        val ipcThreads = CopyOnWriteArrayList<Thread>()
        val activeNotifications = ConcurrentHashMap<Int, UnreadConversationSnapshot>()
        val latestSummary = AtomicReference<UnreadSummarySnapshot?>(null)

        val poster = object : BackgroundNotificationPoster {
            override fun ensureChannelsRegistered() = Unit

            override fun postConversation(
                snapshot: UnreadConversationSnapshot,
                onlyAlertOnce: Boolean,
                silent: Boolean,
            ) {
                val _ = ipcThreads.add(Thread.currentThread())
                val _ = events.add("postConversation:${snapshot.notificationId}:${snapshot.latestLine}")
                val _ = activeNotifications.put(snapshot.notificationId, snapshot)
            }

            override fun postSummary(snapshot: UnreadSummarySnapshot) {
                val _ = ipcThreads.add(Thread.currentThread())
                val _ = events.add("postSummary:${snapshot.totalUnreadCount}")
                latestSummary.set(snapshot)
            }

            override fun cancel(notificationId: Int) {
                val _ = ipcThreads.add(Thread.currentThread())
                val _ = events.add("cancel:$notificationId")
                if (notificationId == NotificationIdAllocator.SUMMARY_NOTIFICATION_ID) {
                    latestSummary.set(null)
                } else {
                    val _ = activeNotifications.remove(notificationId)
                }
            }
        }

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val session = ViewerSession(UrlConnectionHttp(), scope)
            val manager = BackgroundNotificationManager(
                session = session,
                scope = scope,
                appInForeground = MutableStateFlow(false),
                notifyPrivateIm = MutableStateFlow(true),
                notifyGroupChat = MutableStateFlow(true),
                notifyLocalChat = MutableStateFlow(false),
                notifyWorldAlerts = MutableStateFlow(true),
                poster = poster,
                ioDispatcher = gatedDispatcher,
            )

            val peer = UUID.randomUUID()
            manager.onIncomingChatEntry(
                ChatEntry(1L, ChatKind.IM, peer, "Alice", "Old message", sessionId = peer, timestampMs = 1_000L),
            )
            val notifId = manager.store.snapshotFor(BackgroundNotificationManager.privateImKey(peer))!!.notificationId
            runBlocking { manager.awaitPendingIpc() }

            events.clear()
            ipcThreads.clear()

            val releaseGate = CountDownLatch(1)
            gate.set(releaseGate)

            // Clear then immediately receive a new message for the same peer (same deterministic ID).
            manager.clearPrivateIm(peer)
            manager.onIncomingChatEntry(
                ChatEntry(2L, ChatKind.IM, peer, "Alice", "Fresh message", sessionId = peer, timestampMs = 2_000L),
            )

            val storeSnapshot = manager.store.snapshotFor(BackgroundNotificationManager.privateImKey(peer))
            assertEquals("Fresh message", storeSnapshot?.latestLine)
            assertEquals(notifId, storeSnapshot?.notificationId)
            assertTrue("No poster IPC should run on Main while IO is gated", events.isEmpty())

            releaseGate.countDown()
            runBlocking { manager.awaitPendingIpc() }

            val cancelIndex = events.indexOf("cancel:$notifId")
            val postIndex = events.indexOf("postConversation:$notifId:Fresh message")
            assertTrue("Expected cancel:$notifId in events=$events", cancelIndex >= 0)
            assertTrue("Expected fresh postConversation in events=$events", postIndex >= 0)
            assertTrue(
                "cancel must execute strictly before fresh postConversation (events=$events)",
                cancelIndex < postIndex,
            )
            assertEquals("Fresh message", activeNotifications[notifId]?.latestLine)
            assertEquals(1, latestSummary.get()?.totalUnreadCount)
            assertTrue(
                "All IPC calls must run off Main on IO worker",
                ipcThreads.isNotEmpty() && ipcThreads.all { it != mainThread && it.name.startsWith("test-notif-repost-io") },
            )
        } finally {
            gate.get().countDown()
            scope.cancel()
            ioDispatcher.close()
            ioExecutor.shutdownNow()
        }
    }

    @Test
    fun onDirectReplySentUpdatesStoreSynchronouslyAndEnqueuesPostAndSummaryOffMain() {
        val mainThread = Thread.currentThread()
        val ioExecutor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "test-notif-reply-sent-io")
        }
        val ioDispatcher = ioExecutor.asCoroutineDispatcher()
        val gate = AtomicReference(CountDownLatch(0))
        val gatedDispatcher = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) {
                ioDispatcher.dispatch(context) {
                    val _ = gate.get().await(5, TimeUnit.SECONDS)
                    block.run()
                }
            }
        }

        val events = CopyOnWriteArrayList<String>()
        val ipcThreads = CopyOnWriteArrayList<Thread>()
        val latestPosted = AtomicReference<UnreadConversationSnapshot?>(null)

        val poster = object : BackgroundNotificationPoster {
            override fun ensureChannelsRegistered() = Unit

            override fun postConversation(
                snapshot: UnreadConversationSnapshot,
                onlyAlertOnce: Boolean,
                silent: Boolean,
            ) {
                val _ = ipcThreads.add(Thread.currentThread())
                val _ = events.add("postConversation:${snapshot.notificationId}:$onlyAlertOnce")
                latestPosted.set(snapshot)
            }

            override fun postSummary(snapshot: UnreadSummarySnapshot) {
                val _ = ipcThreads.add(Thread.currentThread())
                val _ = events.add("postSummary:${snapshot.totalUnreadCount}")
            }

            override fun cancel(notificationId: Int) {
                val _ = ipcThreads.add(Thread.currentThread())
                val _ = events.add("cancel:$notificationId")
            }
        }

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val session = ViewerSession(UrlConnectionHttp(), scope)
            val manager = BackgroundNotificationManager(
                session = session,
                scope = scope,
                appInForeground = MutableStateFlow(false),
                notifyPrivateIm = MutableStateFlow(true),
                notifyGroupChat = MutableStateFlow(true),
                notifyLocalChat = MutableStateFlow(false),
                notifyWorldAlerts = MutableStateFlow(true),
                poster = poster,
                ioDispatcher = gatedDispatcher,
            )

            val peer = UUID.randomUUID()
            manager.onIncomingChatEntry(
                ChatEntry(1L, ChatKind.IM, peer, "Alice", "Ping", sessionId = peer, timestampMs = 1_000L),
            )
            val notifId = manager.store.snapshotFor(BackgroundNotificationManager.privateImKey(peer))!!.notificationId
            runBlocking { manager.awaitPendingIpc() }

            events.clear()
            ipcThreads.clear()

            val releaseGate = CountDownLatch(1)
            gate.set(releaseGate)

            val handled = manager.onDirectReplySent(
                request = DirectReplyRequest(
                    target = DirectReplyTarget.PrivateIm(peerId = peer, sessionId = peer, peerName = "Alice"),
                    replyText = "Pong",
                    notificationId = notifId,
                    channelId = BackgroundNotificationChannel.PRIVATE_IM.channelId,
                    groupKey = BackgroundNotificationManager.GROUP_KEY_MESSAGES,
                ),
                senderName = "You",
                timestampMs = 2_000L,
            )

            assertTrue("onDirectReplySent must return true synchronously for tracked conversation", handled)
            assertEquals(0, manager.store.snapshotFor(BackgroundNotificationManager.privateImKey(peer))?.totalUnreadCount)
            assertTrue("No poster IPC should run on Main while IO is gated", events.isEmpty())

            releaseGate.countDown()
            runBlocking { manager.awaitPendingIpc() }

            assertEquals("You: Pong", latestPosted.get()?.latestLine)
            assertEquals(
                listOf(
                    "postConversation:$notifId:true",
                    "cancel:${NotificationIdAllocator.SUMMARY_NOTIFICATION_ID}",
                ),
                events.toList(),
            )
            assertTrue(
                "All IPC calls must run off Main on IO worker",
                ipcThreads.isNotEmpty() && ipcThreads.all { it != mainThread && it.name.startsWith("test-notif-reply-sent-io") },
            )
        } finally {
            gate.get().countDown()
            scope.cancel()
            ioDispatcher.close()
            ioExecutor.shutdownNow()
        }
    }
}
