package app.linkpoint.viewer.notifications

import android.Manifest
import android.app.LocaleManager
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
import app.linkpoint.viewer.NotificationIdAllocator
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.UnreadConversationSnapshot
import app.linkpoint.viewer.UnreadSummarySnapshot
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.calendar.EventReminderStore
import app.linkpoint.viewer.calendar.ScheduledEventReminder
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.appUpdatesChannelRevision
import app.linkpoint.viewer.data.appUpdatesToneUri
import app.linkpoint.viewer.data.pendingNotificationChannelRestoreReconcile
import app.linkpoint.viewer.diagnostics.AutoBugReporter
import app.linkpoint.viewer.locale.AppLocaleController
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
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.CoroutineContext

@RunWith(RobolectricTestRunner::class)
class NotificationAndReceiverIpcOffloadRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private lateinit var app: TestLinkpointApp
    private lateinit var originalLocaleRefreshDispatcher: CoroutineDispatcher
    private lateinit var originalBootReconcileDispatcher: CoroutineDispatcher

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        originalLocaleRefreshDispatcher = app.localeRefreshDispatcher
        originalBootReconcileDispatcher = EventReminderStore.bootReconcileDispatcher
        EventReminderStore.clearAllForTesting(app)
        LocaleRefreshCoordinator.refreshObserverForTest = null
        AppLocaleController.clearPendingConfigRefreshForTest()
    }

    @After
    fun tearDown() {
        app.localeRefreshDispatcher = originalLocaleRefreshDispatcher
        EventReminderStore.bootReconcileDispatcher = originalBootReconcileDispatcher
        LocaleRefreshCoordinator.refreshObserverForTest = null
        AppLocaleController.clearPendingConfigRefreshForTest()
        EventReminderStore.clearAllForTesting(app)
    }

    @Test
    fun viewerHostStartupRestoreReconciliationRunsOffMainThreadWithoutBlockingInit() {
        val nm = app.getSystemService(NotificationManager::class.java)!!
        val sp = app.getSharedPreferences("offload_reconcile_${UUID.randomUUID()}", Context.MODE_PRIVATE)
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

        val dispatchStarted = CountDownLatch(1)
        val releaseIo = CountDownLatch(1)
        val workerThread = AtomicReference<Thread?>(null)
        val ioExecutor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "test-viewerhost-reconcile-io")
        }
        val gatedDispatcher = object : CoroutineDispatcher() {
            private val delegate = ioExecutor.asCoroutineDispatcher()
            override fun dispatch(context: CoroutineContext, block: Runnable) {
                delegate.dispatch(context) {
                    dispatchStarted.countDown()
                    val _ = releaseIo.await(5, TimeUnit.SECONDS)
                    workerThread.set(Thread.currentThread())
                    block.run()
                }
            }
        }

        val host = ViewerHost(
            app = app,
            prefs = prefs,
            bugReporter = AutoBugReporter(app, prefs),
            notificationIoDispatcher = gatedDispatcher,
        )
        try {
            // ViewerHost.<init> must return immediately on Main while IO reconciliation is gated.
            assertTrue("Expected startup IO job to be scheduled", dispatchStarted.await(5, TimeUnit.SECONDS))
            assertTrue(
                "Restore reconciliation must not run synchronously on Main during ViewerHost.<init>",
                prefs.pendingNotificationChannelRestoreReconcile,
            )
            assertEquals(1, prefs.appUpdatesChannelRevision)

            releaseIo.countDown()
            runBlocking { host.backgroundNotifications.awaitInitialChannelRegistration() }

            assertFalse(
                "Restore reconciliation flag must be cleared after IO job completes",
                prefs.pendingNotificationChannelRestoreReconcile,
            )
            assertEquals(2, prefs.appUpdatesChannelRevision)
            assertEquals(2, host.appUpdatesChannelRevision.value)
            assertNotEquals(Looper.getMainLooper().thread, workerThread.get())
            assertTrue(
                "Expected IO thread name prefix, got ${workerThread.get()?.name}",
                workerThread.get()?.name?.startsWith("test-viewerhost-reconcile-io") == true,
            )
        } finally {
            releaseIo.countDown()
            host.close()
            ioExecutor.shutdownNow()
        }
    }

    @Test
    fun eventReminderStoreBootReconcileAsyncRunsOffMainThreadOncePerProcess() {
        val nowMs = System.currentTimeMillis()
        val futureReminder = ScheduledEventReminder(
            id = "boot_reconcile_async_1",
            title = "Harbor Gala",
            regionName = "Harbor Bay",
            localX = 128,
            localY = 128,
            localZ = 25,
            slurl = "secondlife://Harbor%20Bay/128/128/25",
            startTimeUtcMs = nowMs + 60L * 60_000L,
            endTimeUtcMs = nowMs + 120L * 60_000L,
            leadTimeMinutes = 15,
            triggerAtUtcMs = nowMs + 45L * 60_000L,
        )
        val _ = EventReminderStore.upsert(app, futureReminder)
        val bootComponent = ComponentName(app, EventReminderBootReceiver::class.java)
        app.packageManager.setComponentEnabledSetting(
            bootComponent,
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            PackageManager.DONT_KILL_APP,
        )

        val dispatchStarted = CountDownLatch(1)
        val releaseIo = CountDownLatch(1)
        val workerThread = AtomicReference<Thread?>(null)
        val dispatchCount = AtomicInteger(0)
        val ioExecutor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "test-boot-reconcile-io")
        }
        val gatedDispatcher = object : CoroutineDispatcher() {
            private val delegate = ioExecutor.asCoroutineDispatcher()
            override fun dispatch(context: CoroutineContext, block: Runnable) {
                val _ = dispatchCount.incrementAndGet()
                delegate.dispatch(context) {
                    dispatchStarted.countDown()
                    val _ = releaseIo.await(5, TimeUnit.SECONDS)
                    workerThread.set(Thread.currentThread())
                    block.run()
                }
            }
        }
        EventReminderStore.bootReconcileDispatcher = gatedDispatcher
        try {
            val firstJob = EventReminderStore.reconcileBootReceiverOnceAsync(app, nowMs = nowMs)
            assertNotNull("First reconcileBootReceiverOnceAsync must launch IO work", firstJob)
            assertTrue("Expected IO reconcile job to start", dispatchStarted.await(5, TimeUnit.SECONDS))
            assertEquals(
                "PackageManager state must not be updated synchronously on Main",
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                app.packageManager.getComponentEnabledSetting(bootComponent),
            )

            releaseIo.countDown()
            runBlocking { EventReminderStore.awaitPendingBootReconcileForTesting() }

            assertNotEquals(Looper.getMainLooper().thread, workerThread.get())
            assertTrue(
                "Expected IO thread name prefix, got ${workerThread.get()?.name}",
                workerThread.get()?.name?.startsWith("test-boot-reconcile-io") == true,
            )
            assertEquals(
                "Boot receiver must be enabled after IO reconciliation",
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                app.packageManager.getComponentEnabledSetting(bootComponent),
            )

            // Subsequent calls in the same process are no-ops guarded by compareAndSet.
            val secondJob = EventReminderStore.reconcileBootReceiverOnceAsync(app, nowMs = nowMs)
            assertNull("Second reconcileBootReceiverOnceAsync must be skipped once reconciled", secondJob)
            assertEquals(1, dispatchCount.get())
        } finally {
            releaseIo.countDown()
            ioExecutor.shutdownNow()
        }
    }

    @Test
    fun backgroundNotificationManagerOnAppForegroundedRunsOffMainAndConflatesRapidToggles() {
        val mainThread = Thread.currentThread()
        val ioExecutor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "test-foreground-cleanup-io")
        }
        val ioDispatcher = ioExecutor.asCoroutineDispatcher()
        val firstLookupStarted = CountDownLatch(1)
        val releaseFirstLookup = CountDownLatch(1)
        val activeBubbleLookupCount = AtomicInteger(0)
        val activeBubbleThreads = CopyOnWriteArrayList<Thread>()
        val cancelThreads = CopyOnWriteArrayList<Thread>()
        val summaryThreads = CopyOnWriteArrayList<Thread>()
        val cancelledIds = CopyOnWriteArrayList<Int>()
        val postedConversations = ConcurrentHashMap<Int, UnreadConversationSnapshot>()
        val latestSummary = AtomicReference<UnreadSummarySnapshot?>(null)
        val activeBubbles = AtomicReference<Set<Int>>(emptySet())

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

            override fun activeBubbleNotificationIds(): Set<Int> {
                val _ = activeBubbleThreads.add(Thread.currentThread())
                val callNum = activeBubbleLookupCount.incrementAndGet()
                if (callNum == 1) {
                    firstLookupStarted.countDown()
                    val _ = releaseFirstLookup.await(5, TimeUnit.SECONDS)
                }
                return activeBubbles.get()
            }
        }

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val session = ViewerSession(UrlConnectionHttp(), scope)
            val foreground = MutableStateFlow(false)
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

            val peerA = UUID.randomUUID()
            val peerB = UUID.randomUUID()
            manager.onIncomingChatEntry(
                ChatEntry(1L, ChatKind.IM, peerA, "Alice", "Bubble msg", sessionId = peerA, timestampMs = 1_000L),
            )
            manager.onIncomingChatEntry(
                ChatEntry(2L, ChatKind.IM, peerB, "Bob", "Shade msg", sessionId = peerB, timestampMs = 2_000L),
            )
            val bubbleId = manager.store.snapshotFor(BackgroundNotificationManager.privateImKey(peerA))!!.notificationId
            val shadeId = manager.store.snapshotFor(BackgroundNotificationManager.privateImKey(peerB))!!.notificationId
            runBlocking { manager.awaitPendingIpc() }
            activeBubbles.set(setOf(bubbleId))
            summaryThreads.clear()
            cancelThreads.clear()

            // First foreground call must return immediately on Main while IO is blocked.
            foreground.value = true
            manager.onAppForegrounded()
            assertTrue("Expected IO foreground cleanup to start", firstLookupStarted.await(5, TimeUnit.SECONDS))
            assertTrue("Non-bubble notification must not be cancelled synchronously on Main", postedConversations.containsKey(shadeId))

            // Rapid second foreground call cancels the first in-flight cleanup before it mutates state,
            // and runs with the updated bubble set so no stale summary remains.
            activeBubbles.set(emptySet())
            manager.onAppForegrounded()

            releaseFirstLookup.countDown()
            runBlocking { manager.awaitForegroundCleanup() }

            assertTrue("Expected activeBubbleNotificationIds to run off Main", activeBubbleThreads.all { it != mainThread })
            assertTrue(
                "Expected IO thread prefix for activeBubbleNotificationIds",
                activeBubbleThreads.all { it.name.startsWith("test-foreground-cleanup-io") },
            )
            assertTrue("Expected cancel calls to run off Main", cancelThreads.isNotEmpty() && cancelThreads.all { it != mainThread })
            assertTrue("Expected both notifications cancelled after second toggle", shadeId in cancelledIds && bubbleId in cancelledIds)
            assertFalse(
                "Foreground service notification ID 1 must never be cancelled",
                NotificationIdAllocator.FOREGROUND_SERVICE_NOTIFICATION_ID in cancelledIds,
            )
            assertNull("Summary must be cleared with no stale summary remaining", latestSummary.get())
            assertTrue(manager.store.activeConversations().isEmpty())
            assertTrue(summaryThreads.all { it != mainThread })
        } finally {
            releaseFirstLookup.countDown()
            scope.cancel()
            ioDispatcher.close()
            ioExecutor.shutdownNow()
        }
    }

    @Test
    fun linkpointAppOnConfigurationChangedOffloadsAndCoalescesLocaleRefreshesWithoutInitializingHost() {
        val observedTags = CopyOnWriteArrayList<String>()
        val observedThreads = CopyOnWriteArrayList<Thread>()
        val dispatchStarted = CountDownLatch(1)
        val releaseIo = CountDownLatch(1)
        val ioExecutor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "test-locale-config-io")
        }
        val gatedDispatcher = object : CoroutineDispatcher() {
            private val delegate = ioExecutor.asCoroutineDispatcher()
            override fun dispatch(context: CoroutineContext, block: Runnable) {
                delegate.dispatch(context) {
                    dispatchStarted.countDown()
                    val _ = releaseIo.await(5, TimeUnit.SECONDS)
                    block.run()
                }
            }
        }
        app.localeRefreshDispatcher = gatedDispatcher
        LocaleRefreshCoordinator.refreshObserverForTest = { ctx ->
            val _ = observedThreads.add(Thread.currentThread())
            val _ = observedTags.add(ctx.resources.configuration.locales[0].language)
        }

        try {
            val localeManager = app.getSystemService(LocaleManager::class.java)
            localeManager.applicationLocales = LocaleList.forLanguageTags("fr")
            val frConfig = Configuration(app.resources.configuration).apply {
                setLocales(LocaleList(Locale.FRENCH))
            }
            val deConfig = Configuration(app.resources.configuration).apply {
                setLocales(LocaleList(Locale.GERMAN))
            }
            val jaConfig = Configuration(app.resources.configuration).apply {
                setLocales(LocaleList(Locale.JAPANESE))
            }

            // First config change must return immediately on Main without calling refresh synchronously.
            app.onConfigurationChanged(frConfig)
            assertTrue("Expected IO locale refresh job to start", dispatchStarted.await(5, TimeUnit.SECONDS))
            assertTrue("LocaleRefreshCoordinator.refresh must not run synchronously on Main", observedTags.isEmpty())

            // Rapid subsequent locale changes must coalesce onto the latest configuration context ("ja").
            localeManager.applicationLocales = LocaleList.forLanguageTags("de")
            app.onConfigurationChanged(deConfig)
            localeManager.applicationLocales = LocaleList.forLanguageTags("ja")
            app.onConfigurationChanged(jaConfig)

            releaseIo.countDown()
            runBlocking { app.awaitPendingLocaleRefreshForTesting() }

            assertEquals(
                "Rapid locale changes should coalesce to the latest configuration context",
                listOf("ja"),
                observedTags,
            )
            assertTrue(
                "Locale refresh must run off Main thread",
                observedThreads.all { it != Looper.getMainLooper().thread && it.name.startsWith("test-locale-config-io") },
            )
            assertNull(
                "onConfigurationChanged must not force ViewerHost initialization",
                app.hostOrNull,
            )
        } finally {
            releaseIo.countDown()
            ioExecutor.shutdownNow()
        }
    }

    @Test
    fun localePackageReplacedReceiverUsesGoAsyncRunsOffMainAndAlwaysFinishes() {
        val localeManager = app.getSystemService(LocaleManager::class.java)
        localeManager.applicationLocales = LocaleList.forLanguageTags("ja")

        val workerThread = AtomicReference<Thread?>(null)
        val workerStarted = CountDownLatch(1)
        val allowWorkerFinish = CountDownLatch(1)
        val goAsyncCalled = AtomicBoolean(false)
        val finished = AtomicBoolean(false)
        val observedTags = CopyOnWriteArrayList<String>()
        LocaleRefreshCoordinator.refreshObserverForTest = { ctx ->
            val _ = observedTags.add(AppLocaleController.activeLocaleTag(ctx))
        }

        val ioExecutor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "test-locale-pkg-replaced-io")
        }
        val ioDispatcher = ioExecutor.asCoroutineDispatcher()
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

            // Null and unrelated actions must return without calling goAsync().
            receiver.onReceive(app, null)
            receiver.onReceive(app, Intent(Intent.ACTION_BOOT_COMPLETED))
            assertFalse("Ignored actions must not call goAsync()", goAsyncCalled.get())
            assertTrue(observedTags.isEmpty())

            // Valid action must call goAsync(), return immediately on Main, and run on IO.
            receiver.onReceive(app, Intent(Intent.ACTION_MY_PACKAGE_REPLACED))
            assertTrue("LocalePackageReplacedReceiver must call goAsync()", goAsyncCalled.get())
            assertTrue("IO coroutine should have started", workerStarted.await(5, TimeUnit.SECONDS))
            assertNotEquals(Looper.getMainLooper().thread, workerThread.get())
            assertTrue(
                "Expected IO thread prefix, got ${workerThread.get()?.name}",
                workerThread.get()?.name?.startsWith("test-locale-pkg-replaced-io") == true,
            )
            assertFalse("PendingResult.finish() must not run before IO completes", finished.get())

            allowWorkerFinish.countDown()
            runBlocking { LocalePackageReplacedReceiver.awaitPendingWorkForTesting() }

            assertTrue("PendingResult.finish() must be called after IO completes", finished.get())
            assertEquals(listOf("ja"), observedTags)
            assertNull("LocalePackageReplacedReceiver must not initialize ViewerHost", app.hostOrNull)

            // Exception case still calls finish().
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
                workHandler = { _ -> error("simulated package-replaced refresh error") },
            )
            throwingReceiver.onReceive(app, Intent(Intent.ACTION_MY_PACKAGE_REPLACED))
            runBlocking { LocalePackageReplacedReceiver.awaitPendingWorkForTesting() }
            assertTrue("PendingResult.finish() must run even when work throws", errorFinished.get())

            // Timeout case still calls finish().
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
            assertTrue("PendingResult.finish() must run when coroutine times out", timeoutFinished.get())
        } finally {
            allowWorkerFinish.countDown()
            ioDispatcher.close()
            ioExecutor.shutdownNow()
        }
    }

    @Test
    fun chatDirectReplyReceiverUsesGoAsyncParsesSyncDispatchesOffMainAndAlwaysFinishes() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val nm = app.getSystemService(NotificationManager::class.java)!!

        val workerThread = AtomicReference<Thread?>(null)
        val workerStarted = CountDownLatch(1)
        val allowWorkerFinish = CountDownLatch(1)
        val goAsyncCalled = AtomicBoolean(false)
        val finished = AtomicBoolean(false)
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
                        finished.set(true)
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

            // Invalid actions and unparseable intents must return synchronously without calling goAsync().
            receiver.onReceive(app, null)
            receiver.onReceive(app, Intent(Intent.ACTION_BOOT_COMPLETED))
            receiver.onReceive(app, Intent(ChatDirectReply.ACTION_DIRECT_REPLY))
            receiver.onReceive(app, Intent(ChatDirectReply.ACTION_MARK_AS_READ))
            assertFalse("Invalid or unparseable intents must not call goAsync()", goAsyncCalled.get())

            // Valid direct reply parses Intent extras synchronously, calls goAsync(), and runs off Main.
            val peerId = UUID.randomUUID()
            val replyIntent = ChatDirectReply.createReplyIntent(
                context = app,
                target = DirectReplyTarget.PrivateIm(peerId = peerId, sessionId = peerId, peerName = "Alice"),
                notificationId = 7101,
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
                "Expected IO thread prefix, got ${workerThread.get()?.name}",
                workerThread.get()?.name?.startsWith("test-direct-reply-io") == true,
            )
            assertFalse("PendingResult.finish() must not run before IO completes", finished.get())
            assertNull("Notification must not be posted synchronously on Main", shadowOf(nm).getNotification(7101))

            allowWorkerFinish.countDown()
            runBlocking { ChatDirectReplyReceiver.awaitPendingWorkForTesting() }

            assertTrue("PendingResult.finish() must run after IO completes", finished.get())
            assertNotNull("Disconnected fallback notification should be posted on IO", shadowOf(nm).getNotification(7101))
            assertNull("ChatDirectReplyReceiver must not initialize ViewerHost", app.hostOrNull)

            // Mark-as-read action also runs off Main and cancels the notification.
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
                notificationId = 7101,
                channelId = BackgroundNotificationChannel.PRIVATE_IM.channelId,
                groupKey = BackgroundNotificationManager.GROUP_KEY_MESSAGES,
            )
            markReadReceiver.onReceive(app, markReadIntent)
            runBlocking { ChatDirectReplyReceiver.awaitPendingWorkForTesting() }

            assertTrue("Mark-as-read must run off Main", markReadThread.get() != Looper.getMainLooper().thread)
            assertTrue("PendingResult.finish() must run for mark-as-read", markReadFinished.get())
            assertNull("Mark-as-read must not initialize ViewerHost", app.hostOrNull)

            // Exception case still calls finish().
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
                workHandler = { _, _, _ -> error("simulated direct-reply error") },
            )
            throwingReceiver.onReceive(app, markReadIntent)
            runBlocking { ChatDirectReplyReceiver.awaitPendingWorkForTesting() }
            assertTrue("PendingResult.finish() must run even when work throws", errorFinished.get())

            // Timeout case still calls finish().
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
            assertTrue("PendingResult.finish() must run when coroutine times out", timeoutFinished.get())
        } finally {
            allowWorkerFinish.countDown()
            ioDispatcher.close()
            ioExecutor.shutdownNow()
        }
    }
}
