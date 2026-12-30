package app.linkpoint.viewer.notifications

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.media.AudioAttributes
import android.os.Bundle
import android.os.LocaleList
import android.os.Looper
import android.provider.Settings
import androidx.core.app.RemoteInput
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.viewer.BackgroundNotificationChannel
import app.linkpoint.viewer.BackgroundNotificationManager
import app.linkpoint.viewer.BackgroundNotificationPoster
import app.linkpoint.viewer.LocaleRefreshCoordinator
import app.linkpoint.viewer.MainActivity
import app.linkpoint.viewer.NotificationIdAllocator
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.UnreadConversationSnapshot
import app.linkpoint.viewer.UnreadSummarySnapshot
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.calendar.EventReminderStore
import app.linkpoint.viewer.calendar.ScheduledEventReminder
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.appUpdatesToneUri
import app.linkpoint.viewer.data.pendingNotificationChannelRestoreReconcile
import app.linkpoint.viewer.diagnostics.AutoBugReporter
import app.linkpoint.viewer.locale.LocalePackageReplacedReceiver
import app.linkpoint.viewer.update.UpdateNotifications
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.CoroutineContext

@RunWith(RobolectricTestRunner::class)
class NotificationAndReceiverIpcOffloadExtendedRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private lateinit var app: TestLinkpointApp
    private lateinit var originalLocaleRefreshDispatcher: CoroutineDispatcher
    private lateinit var originalBootReconcileDispatcher: CoroutineDispatcher

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        originalLocaleRefreshDispatcher = app.localeRefreshDispatcher
        originalBootReconcileDispatcher = EventReminderStore.bootReceiverReconcileDispatcher
        LocaleRefreshCoordinator.refreshObserverForTest = null
        EventReminderStore.clearAllForTesting(app)
    }

    @After
    fun tearDown() {
        app.localeRefreshDispatcher = originalLocaleRefreshDispatcher
        EventReminderStore.bootReceiverReconcileDispatcher = originalBootReconcileDispatcher
        LocaleRefreshCoordinator.refreshObserverForTest = null
        EventReminderStore.clearAllForTesting(app)
    }

    private fun newGatedDispatcher(
        threadNamePrefix: String,
        gate: CountDownLatch,
        onDispatchedThread: (Thread) -> Unit = {},
    ): Pair<ExecutorService, CoroutineDispatcher> {
        val executor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, threadNamePrefix)
        }
        val delegate = executor.asCoroutineDispatcher()
        val gated = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) {
                delegate.dispatch(context) {
                    val _ = gate.await(5, TimeUnit.SECONDS)
                    onDispatchedThread(Thread.currentThread())
                    block.run()
                }
            }
        }
        return executor to gated
    }

    @Test
    fun viewerHostInitOffloadsRestoreChannelReconciliationOntoIoWithoutBlockingMain() {
        val nm = app.getSystemService(NotificationManager::class.java)!!
        val sp = app.getSharedPreferences("viewer_host_restore_io_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val prefs = Prefs(sp, DeviceTierDefaults.STANDARD)
        val notifAttrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()

        nm.createNotificationChannel(
            NotificationChannel(
                UpdateNotifications.channelId(1),
                "App Updates",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply { setSound(Settings.System.DEFAULT_NOTIFICATION_URI, notifAttrs) },
        )
        prefs.appUpdatesToneUri = Prefs.NOTIFICATION_TONE_SILENT
        prefs.pendingNotificationChannelRestoreReconcile = true

        val gate = CountDownLatch(1)
        val ioThread = AtomicReference<Thread?>(null)
        val (executor, gatedDispatcher) = newGatedDispatcher("test-viewer-host-reconcile-io", gate) {
            ioThread.set(it)
        }

        val host = ViewerHost(
            app = app,
            prefs = prefs,
            bugReporter = AutoBugReporter(app, prefs),
            notificationIoDispatcher = gatedDispatcher,
        )
        try {
            // ViewerHost.<init> must return immediately on Main while IO is blocked.
            assertTrue(
                "Restore reconciliation must not run synchronously on Main",
                prefs.pendingNotificationChannelRestoreReconcile,
            )
            assertNull(
                "Rotated app_updates_v2 must not exist before IO dispatcher runs",
                nm.getNotificationChannel("app_updates_v2"),
            )

            gate.countDown()
            runBlocking { host.backgroundNotifications.awaitInitialChannelRegistration() }

            assertFalse(
                "Restore reconciliation flag must clear after IO completion",
                prefs.pendingNotificationChannelRestoreReconcile,
            )
            assertNotNull("Rotated app_updates_v2 must exist after IO completion", nm.getNotificationChannel("app_updates_v2"))
            assertNull("Rotated app_updates_v2 must adopt silent sound", nm.getNotificationChannel("app_updates_v2")?.sound)
            assertNotEquals(Looper.getMainLooper().thread, ioThread.get())
            assertTrue(
                "Expected IO thread name prefix, got ${ioThread.get()?.name}",
                ioThread.get()?.name?.startsWith("test-viewer-host-reconcile-io") == true,
            )
        } finally {
            gate.countDown()
            host.close()
            executor.shutdownNow()
        }
    }

    @Test
    fun mainActivityOnCreateOffloadsBootReceiverReconcileOntoIoAndPreservesOnceGuard() {
        val bootComponent = ComponentName(app, EventReminderBootReceiver::class.java)
        app.packageManager.setComponentEnabledSetting(
            bootComponent,
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            PackageManager.DONT_KILL_APP,
        )
        val nowMs = System.currentTimeMillis()
        val future = ScheduledEventReminder(
            id = "io_reconcile_1",
            title = "Harbor Festival",
            regionName = "Harbor Bay",
            localX = 128,
            localY = 128,
            localZ = 25,
            slurl = "secondlife://Harbor%20Bay/128/128/25",
            startTimeUtcMs = nowMs + 2L * 60L * 60_000L,
            endTimeUtcMs = nowMs + 3L * 60L * 60_000L,
            leadTimeMinutes = 15,
            triggerAtUtcMs = nowMs + 60L * 60_000L,
        )
        val _ = EventReminderStore.upsert(app, future)

        val gate = CountDownLatch(1)
        val ioThread = AtomicReference<Thread?>(null)
        val (executor, gatedDispatcher) = newGatedDispatcher("test-boot-reconcile-io", gate) {
            ioThread.set(it)
        }
        EventReminderStore.bootReceiverReconcileDispatcher = gatedDispatcher

        val controller = Robolectric.buildActivity(MainActivity::class.java).create()
        try {
            // MainActivity.onCreate must return immediately while boot receiver reconcile is blocked on IO.
            assertEquals(
                "Boot receiver must not be reconciled synchronously on Main",
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                app.packageManager.getComponentEnabledSetting(bootComponent),
            )

            gate.countDown()
            runBlocking { EventReminderStore.awaitPendingBootReceiverReconcileForTesting() }

            assertEquals(
                "Boot receiver must be enabled after IO reconciliation completes",
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                app.packageManager.getComponentEnabledSetting(bootComponent),
            )
            assertNotEquals(Looper.getMainLooper().thread, ioThread.get())
            assertTrue(
                "Expected IO thread name prefix, got ${ioThread.get()?.name}",
                ioThread.get()?.name?.startsWith("test-boot-reconcile-io") == true,
            )

            // Once-per-process guard prevents redundant dispatch.
            assertNull(
                "Second reconcileBootReceiverOnceAsync call must short-circuit via once guard",
                EventReminderStore.reconcileBootReceiverOnceAsync(app),
            )
        } finally {
            gate.countDown()
            val _ = controller.destroy()
            executor.shutdownNow()
        }
    }

    @Test
    fun backgroundNotificationManagerOnAppForegroundedOffloadsAndConflatesRapidToggles() {
        val mainThread = Thread.currentThread()
        val ioExecutor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "test-fg-cleanup-io")
        }
        val ioDispatcher = ioExecutor.asCoroutineDispatcher()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

        val firstBubbleCallEntered = CountDownLatch(1)
        val releaseFirstBubbleCall = CountDownLatch(1)
        val bubbleCallCount = AtomicInteger(0)
        val currentActiveBubbles = AtomicReference<Set<Int>>(emptySet())
        val callerThreads = CopyOnWriteArrayList<Thread>()
        val cancelledIds = CopyOnWriteArrayList<Int>()
        val latestSummary = AtomicReference<UnreadSummarySnapshot?>(null)

        val poster = object : BackgroundNotificationPoster {
            override fun ensureChannelsRegistered() = Unit

            override fun postConversation(
                snapshot: UnreadConversationSnapshot,
                onlyAlertOnce: Boolean,
                silent: Boolean,
            ) = Unit

            override fun postSummary(snapshot: UnreadSummarySnapshot) {
                val _ = callerThreads.add(Thread.currentThread())
                latestSummary.set(snapshot)
            }

            override fun cancel(notificationId: Int) {
                val _ = callerThreads.add(Thread.currentThread())
                val _ = cancelledIds.add(notificationId)
                if (notificationId == NotificationIdAllocator.SUMMARY_NOTIFICATION_ID) {
                    latestSummary.set(null)
                }
            }

            override fun activeBubbleNotificationIds(): Set<Int> {
                val _ = callerThreads.add(Thread.currentThread())
                if (bubbleCallCount.incrementAndGet() == 1) {
                    firstBubbleCallEntered.countDown()
                    val _ = releaseFirstBubbleCall.await(5, TimeUnit.SECONDS)
                }
                return currentActiveBubbles.get()
            }
        }

        try {
            val foreground = MutableStateFlow(false)
            val session = ViewerSession(UrlConnectionHttp(), scope)
            val manager = BackgroundNotificationManager(
                session = session,
                scope = scope,
                appInForeground = foreground,
                notifyPrivateIm = MutableStateFlow(true),
                notifyGroupChat = MutableStateFlow(true),
                notifyLocalChat = MutableStateFlow(false),
                notifyWorldAlerts = MutableStateFlow(true),
                poster = poster,
                ioDispatcher = ioDispatcher,
            )

            val bubblePeer = UUID.randomUUID()
            val normalPeer = UUID.randomUUID()
            manager.onIncomingChatEntry(
                ChatEntry(1L, ChatKind.IM, bubblePeer, "Alice", "Bubble msg", sessionId = bubblePeer, timestampMs = 1_000L),
            )
            manager.onIncomingChatEntry(
                ChatEntry(2L, ChatKind.IM, normalPeer, "Bob", "Shade msg", sessionId = normalPeer, timestampMs = 2_000L),
            )
            val bubbleId = manager.store.snapshotFor(BackgroundNotificationManager.privateImKey(bubblePeer))!!.notificationId
            val normalId = manager.store.snapshotFor(BackgroundNotificationManager.privateImKey(normalPeer))!!.notificationId
            runBlocking { manager.awaitPendingIpc() }

            // Clear threads recorded during background posting.
            callerThreads.clear()
            cancelledIds.clear()

            currentActiveBubbles.set(setOf(bubbleId))
            foreground.value = true

            // First foreground call blocks in activeBubbleNotificationIds() on IO; must return immediately on Main.
            manager.onAppForegrounded()
            assertTrue("Expected IO foreground cleanup to start", firstBubbleCallEntered.await(5, TimeUnit.SECONDS))
            assertTrue("No cancellations should have run on Main while IO is blocked", cancelledIds.isEmpty())

            // Rapid second foreground call after bubble is dismissed supersedes the first call.
            currentActiveBubbles.set(emptySet())
            manager.onAppForegrounded()

            releaseFirstBubbleCall.countDown()
            runBlocking { manager.awaitPendingForegroundCleanup() }

            assertTrue("Expected non-bubble ID to be cancelled", normalId in cancelledIds)
            assertTrue("Expected dismissed bubble ID to be cancelled by latest cleanup", bubbleId in cancelledIds)
            assertFalse(
                "Foreground service notification ID 1 must never be cancelled",
                NotificationIdAllocator.FOREGROUND_SERVICE_NOTIFICATION_ID in cancelledIds,
            )
            assertNull("Stale summary must not remain after latest cleanup completes", latestSummary.get())
            assertTrue("All foreground cleanup poster calls must run off Main", callerThreads.isNotEmpty())
            for (thread in callerThreads) {
                assertNotEquals("Poster IPC must not run on Main", mainThread, thread)
                assertTrue(
                    "Expected IO thread name prefix, got ${thread.name}",
                    thread.name.startsWith("test-fg-cleanup-io"),
                )
            }
        } finally {
            releaseFirstBubbleCall.countDown()
            scope.cancel()
            ioDispatcher.close()
            ioExecutor.shutdownNow()
        }
    }

    @Test
    fun linkpointAppOnConfigurationChangedOffloadsAndCoalescesRapidLocaleChangesWithoutInitializingHost() {
        val gate = CountDownLatch(1)
        val (executor, gatedDispatcher) = newGatedDispatcher("test-locale-config-io", gate)
        app.localeRefreshDispatcher = gatedDispatcher

        val observedLocales = CopyOnWriteArrayList<String>()
        val observedThreads = CopyOnWriteArrayList<Thread>()
        LocaleRefreshCoordinator.refreshObserverForTest = { ctx ->
            val _ = observedLocales.add(ctx.resources.configuration.locales.toLanguageTags())
            val _ = observedThreads.add(Thread.currentThread())
        }

        try {
            assertNull(app.hostOrNull)

            val frConfig = Configuration(app.resources.configuration).apply {
                setLocales(LocaleList.forLanguageTags("fr"))
            }
            val deConfig = Configuration(app.resources.configuration).apply {
                setLocales(LocaleList.forLanguageTags("de"))
            }
            val jaConfig = Configuration(app.resources.configuration).apply {
                setLocales(LocaleList.forLanguageTags("ja"))
            }

            // Three rapid locale changes while IO is blocked must return immediately without running refresh on Main.
            app.onConfigurationChanged(frConfig)
            app.onConfigurationChanged(deConfig)
            app.onConfigurationChanged(jaConfig)

            assertTrue("LocaleRefreshCoordinator.refresh must not run synchronously on Main", observedLocales.isEmpty())
            assertNull("onConfigurationChanged must not initialize ViewerHost", app.hostOrNull)

            gate.countDown()
            runBlocking { app.awaitPendingLocaleRefreshForTesting() }

            assertEquals("Rapid locale changes must coalesce onto latest context", 1, observedLocales.size)
            assertTrue(
                "Expected latest locale 'ja', got ${observedLocales.single()}",
                observedLocales.single().startsWith("ja"),
            )
            assertNotEquals(Looper.getMainLooper().thread, observedThreads.single())
            assertTrue(
                "Expected IO thread name prefix, got ${observedThreads.single().name}",
                observedThreads.single().name.startsWith("test-locale-config-io"),
            )
            assertNull("Async locale refresh must not initialize ViewerHost", app.hostOrNull)
        } finally {
            gate.countDown()
            executor.shutdownNow()
        }
    }

    @Test
    fun localePackageReplacedReceiverUsesGoAsyncOffloadsToIoAndAlwaysCallsFinish() {
        val workerThread = AtomicReference<Thread?>(null)
        val workerStarted = CountDownLatch(1)
        val allowWorkerFinish = CountDownLatch(1)
        val goAsyncCalled = AtomicBoolean(false)
        val finished = AtomicBoolean(false)
        val ioExecutor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "test-locale-pkg-io")
        }
        val ioDispatcher = ioExecutor.asCoroutineDispatcher()

        val observedTags = CopyOnWriteArrayList<String>()
        LocaleRefreshCoordinator.refreshObserverForTest = { ctx ->
            val _ = observedTags.add(ctx.resources.configuration.locales.toLanguageTags())
        }

        try {
            val receiver = LocalePackageReplacedReceiver(
                ioDispatcher = ioDispatcher,
                timeoutMs = LocalePackageReplacedReceiver.DEFAULT_TIMEOUT_MS,
                beginAsync = { r ->
                    goAsyncCalled.set(true)
                    val pending = r.goAsync()
                    val finish: () -> Unit = {
                        pending?.finish()
                        finished.set(true)
                    }
                    finish
                },
                workHandler = { ctx ->
                    workerThread.set(Thread.currentThread())
                    workerStarted.countDown()
                    val _ = allowWorkerFinish.await(5, TimeUnit.SECONDS)
                    LocalePackageReplacedReceiver.handlePackageReplacedWork(ctx)
                },
            )

            // Ignored and null actions must not call goAsync() or launch IO work.
            receiver.onReceive(app, null)
            receiver.onReceive(app, Intent(Intent.ACTION_BOOT_COMPLETED))
            assertFalse("Ignored actions must not call goAsync()", goAsyncCalled.get())
            assertTrue(observedTags.isEmpty())

            // Valid MY_PACKAGE_REPLACED must return immediately on Main while IO is blocked.
            receiver.onReceive(app, Intent(Intent.ACTION_MY_PACKAGE_REPLACED))
            assertTrue("LocalePackageReplacedReceiver must call goAsync()", goAsyncCalled.get())
            assertTrue("IO coroutine should have started", workerStarted.await(5, TimeUnit.SECONDS))
            assertNotEquals(Looper.getMainLooper().thread, workerThread.get())
            assertTrue(
                "Expected IO thread name prefix, got ${workerThread.get()?.name}",
                workerThread.get()?.name?.startsWith("test-locale-pkg-io") == true,
            )
            assertFalse("pendingResult.finish() must not run before IO completes", finished.get())

            allowWorkerFinish.countDown()
            runBlocking { LocalePackageReplacedReceiver.awaitPendingWorkForTesting() }

            assertTrue("pendingResult.finish() must be called after IO completes", finished.get())
            assertEquals(1, observedTags.size)
            assertNull("LocalePackageReplacedReceiver must not initialize ViewerHost", app.hostOrNull)

            // Exception case
            val errorFinished = AtomicBoolean(false)
            val throwingReceiver = LocalePackageReplacedReceiver(
                ioDispatcher = ioDispatcher,
                timeoutMs = LocalePackageReplacedReceiver.DEFAULT_TIMEOUT_MS,
                beginAsync = { r ->
                    val pending = r.goAsync()
                    val finish: () -> Unit = {
                        pending?.finish()
                        errorFinished.set(true)
                    }
                    finish
                },
                workHandler = { _ -> throw IllegalStateException("Simulated locale refresh failure") },
            )
            throwingReceiver.onReceive(app, Intent(Intent.ACTION_MY_PACKAGE_REPLACED))
            runBlocking { LocalePackageReplacedReceiver.awaitPendingWorkForTesting() }
            assertTrue("pendingResult.finish() must be called on exception", errorFinished.get())

            // Timeout case
            val timeoutFinished = AtomicBoolean(false)
            val slowReceiver = LocalePackageReplacedReceiver(
                ioDispatcher = ioDispatcher,
                timeoutMs = 50L,
                beginAsync = { r ->
                    val pending = r.goAsync()
                    val finish: () -> Unit = {
                        pending?.finish()
                        timeoutFinished.set(true)
                    }
                    finish
                },
                workHandler = { _ -> delay(5_000L) },
            )
            slowReceiver.onReceive(app, Intent(Intent.ACTION_MY_PACKAGE_REPLACED))
            runBlocking { LocalePackageReplacedReceiver.awaitPendingWorkForTesting() }
            assertTrue("pendingResult.finish() must be called on timeout", timeoutFinished.get())
        } finally {
            allowWorkerFinish.countDown()
            ioDispatcher.close()
            ioExecutor.shutdownNow()
        }
    }

    @Test
    fun chatDirectReplyReceiverParsesSynchronouslyUsesGoAsyncAndAlwaysCallsFinish() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val nm = app.getSystemService(NotificationManager::class.java)!!
        val shadowNm = shadowOf(nm)

        val workerThread = AtomicReference<Thread?>(null)
        val workerStarted = CountDownLatch(1)
        val allowWorkerFinish = CountDownLatch(1)
        val goAsyncCalled = AtomicBoolean(false)
        val replyFinished = AtomicBoolean(false)
        val ioExecutor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "test-direct-reply-io")
        }
        val ioDispatcher = ioExecutor.asCoroutineDispatcher()

        try {
            val receiver = ChatDirectReplyReceiver(
                ioDispatcher = ioDispatcher,
                timeoutMs = ChatDirectReplyReceiver.DEFAULT_TIMEOUT_MS,
                beginAsync = { r ->
                    goAsyncCalled.set(true)
                    val pending = r.goAsync()
                    val finish: () -> Unit = {
                        pending?.finish()
                        replyFinished.set(true)
                    }
                    finish
                },
                workHandler = { ctx, markAsRead, reply ->
                    workerThread.set(Thread.currentThread())
                    workerStarted.countDown()
                    val _ = allowWorkerFinish.await(5, TimeUnit.SECONDS)
                    ChatDirectReplyReceiver.handleDirectReplyWork(ctx, markAsRead, reply)
                },
            )

            // Null, unknown, and invalid-extras intents must return without calling goAsync().
            receiver.onReceive(app, null)
            receiver.onReceive(app, Intent(Intent.ACTION_AIRPLANE_MODE_CHANGED))
            receiver.onReceive(app, Intent(ChatDirectReply.ACTION_DIRECT_REPLY))
            receiver.onReceive(app, Intent(ChatDirectReply.ACTION_MARK_AS_READ))
            assertFalse("Invalid intents must not call goAsync()", goAsyncCalled.get())

            // Valid direct reply intent parses synchronously, then runs on IO via goAsync().
            val peerId = UUID.randomUUID()
            val replyNotificationId = 3101
            val replyIntent = ChatDirectReply.createReplyIntent(
                context = app,
                target = DirectReplyTarget.PrivateIm(peerId = peerId, sessionId = peerId, peerName = "Alice"),
                notificationId = replyNotificationId,
                channelId = BackgroundNotificationChannel.PRIVATE_IM.channelId,
                groupKey = BackgroundNotificationManager.GROUP_KEY_MESSAGES,
            )
            val remoteInput = RemoteInput.Builder(ChatDirectReply.KEY_TEXT_REPLY).build()
            val results = Bundle().apply {
                putCharSequence(ChatDirectReply.KEY_TEXT_REPLY, "Hello from shade")
            }
            RemoteInput.addResultsToIntent(arrayOf(remoteInput), replyIntent, results)

            receiver.onReceive(app, replyIntent)
            assertTrue("ChatDirectReplyReceiver must call goAsync()", goAsyncCalled.get())
            assertTrue("IO coroutine should have started", workerStarted.await(5, TimeUnit.SECONDS))
            assertNotEquals(Looper.getMainLooper().thread, workerThread.get())
            assertTrue(
                "Expected IO thread name prefix, got ${workerThread.get()?.name}",
                workerThread.get()?.name?.startsWith("test-direct-reply-io") == true,
            )
            assertFalse("pendingResult.finish() must not run before IO completes", replyFinished.get())
            assertNull("Notification must not be posted on Main while IO is blocked", shadowNm.getNotification(replyNotificationId))

            allowWorkerFinish.countDown()
            runBlocking { ChatDirectReplyReceiver.awaitPendingWorkForTesting() }

            assertTrue("pendingResult.finish() must be called after IO completes", replyFinished.get())
            assertNotNull(
                "Disconnected fallback notification should be posted after IO completes",
                shadowNm.getNotification(replyNotificationId),
            )
            assertNull("ChatDirectReplyReceiver must not initialize ViewerHost", app.hostOrNull)

            // Valid mark-as-read intent cancels notification on IO without initializing ViewerHost.
            val markReadThread = AtomicReference<Thread?>(null)
            val markReadFinished = AtomicBoolean(false)
            val markReadReceiver = ChatDirectReplyReceiver(
                ioDispatcher = ioDispatcher,
                timeoutMs = ChatDirectReplyReceiver.DEFAULT_TIMEOUT_MS,
                beginAsync = { r ->
                    val pending = r.goAsync()
                    val finish: () -> Unit = {
                        pending?.finish()
                        markReadFinished.set(true)
                    }
                    finish
                },
                workHandler = { ctx, markAsRead, reply ->
                    markReadThread.set(Thread.currentThread())
                    ChatDirectReplyReceiver.handleDirectReplyWork(ctx, markAsRead, reply)
                },
            )
            val markReadIntent = ChatDirectReply.createMarkAsReadIntent(
                context = app,
                target = DirectReplyTarget.PrivateIm(peerId = peerId, sessionId = peerId, peerName = "Alice"),
                notificationId = replyNotificationId,
                channelId = BackgroundNotificationChannel.PRIVATE_IM.channelId,
                groupKey = BackgroundNotificationManager.GROUP_KEY_MESSAGES,
            )
            markReadReceiver.onReceive(app, markReadIntent)
            runBlocking { ChatDirectReplyReceiver.awaitPendingWorkForTesting() }

            assertTrue("pendingResult.finish() must be called after mark-as-read", markReadFinished.get())
            assertNotEquals(Looper.getMainLooper().thread, markReadThread.get())
            assertTrue(
                "Expected IO thread name prefix, got ${markReadThread.get()?.name}",
                markReadThread.get()?.name?.startsWith("test-direct-reply-io") == true,
            )
            assertNull("Mark-as-read must not initialize ViewerHost", app.hostOrNull)

            // Exception case
            val errorFinished = AtomicBoolean(false)
            val throwingReceiver = ChatDirectReplyReceiver(
                ioDispatcher = ioDispatcher,
                timeoutMs = ChatDirectReplyReceiver.DEFAULT_TIMEOUT_MS,
                beginAsync = { r ->
                    val pending = r.goAsync()
                    val finish: () -> Unit = {
                        pending?.finish()
                        errorFinished.set(true)
                    }
                    finish
                },
                workHandler = { _, _, _ -> throw IllegalStateException("Simulated direct reply failure") },
            )
            throwingReceiver.onReceive(app, markReadIntent)
            runBlocking { ChatDirectReplyReceiver.awaitPendingWorkForTesting() }
            assertTrue("pendingResult.finish() must be called on exception", errorFinished.get())

            // Timeout case
            val timeoutFinished = AtomicBoolean(false)
            val slowReceiver = ChatDirectReplyReceiver(
                ioDispatcher = ioDispatcher,
                timeoutMs = 50L,
                beginAsync = { r ->
                    val pending = r.goAsync()
                    val finish: () -> Unit = {
                        pending?.finish()
                        timeoutFinished.set(true)
                    }
                    finish
                },
                workHandler = { _, _, _ -> delay(5_000L) },
            )
            slowReceiver.onReceive(app, markReadIntent)
            runBlocking { ChatDirectReplyReceiver.awaitPendingWorkForTesting() }
            assertTrue("pendingResult.finish() must be called on timeout", timeoutFinished.get())
        } finally {
            allowWorkerFinish.countDown()
            ioDispatcher.close()
            ioExecutor.shutdownNow()
        }
    }
}
