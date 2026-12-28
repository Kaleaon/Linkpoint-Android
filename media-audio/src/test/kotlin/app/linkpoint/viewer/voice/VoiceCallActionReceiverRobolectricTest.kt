package app.linkpoint.viewer.voice

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.mediaaudio.MediaAudioHostBridge
import app.linkpoint.viewer.mediaaudio.MediaAudioPluralsKey
import app.linkpoint.viewer.mediaaudio.MediaAudioResourceProvider
import app.linkpoint.viewer.mediaaudio.MediaAudioStringKey
import app.linkpoint.viewer.mediaaudio.VoiceCallActionHostCallbacks
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.CoroutineContext

@RunWith(RobolectricTestRunner::class)
class VoiceCallActionReceiverRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val stubResources = object : MediaAudioResourceProvider {
        override fun stringResId(key: MediaAudioStringKey): Int = 0
        override fun pluralsResId(key: MediaAudioPluralsKey): Int = 0
    }

    @After
    fun tearDown() {
        MediaAudioHostBridge.install(resourceProvider = stubResources)
    }

    @Test
    fun acceptActionUsesGoAsyncAndRunsDismissalAndChannelCleanupOffMain() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val mainThread = Thread.currentThread()
        val ioExecutor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "test-voice-action-io")
        }
        val ioDispatcher = ioExecutor.asCoroutineDispatcher()
        val releaseIo = CountDownLatch(1)
        val ioEntered = CountDownLatch(1)
        val gatedDispatcher = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) {
                ioDispatcher.dispatch(context) {
                    ioEntered.countDown()
                    val _ = releaseIo.await(5, TimeUnit.SECONDS)
                    block.run()
                }
            }
        }

        val nm = context.getSystemService(NotificationManager::class.java)!!
        nm.createNotificationChannel(
            NotificationChannel(
                VoiceCallNotifications.CHANNEL_INCOMING_CALL,
                "Incoming calls",
                NotificationManager.IMPORTANCE_HIGH,
            ),
        )
        nm.notify(
            VoiceCallNotifications.NOTIFICATION_ID_INCOMING_CALL,
            Notification.Builder(context, VoiceCallNotifications.CHANNEL_INCOMING_CALL)
                .setSmallIcon(android.R.drawable.sym_action_call)
                .setContentTitle("Incoming call")
                .build(),
        )

        val acceptThreads = CopyOnWriteArrayList<Thread>()
        val drainThreads = CopyOnWriteArrayList<Thread>()
        val dismissServiceThreads = CopyOnWriteArrayList<Thread>()
        val acceptedCallIds = CopyOnWriteArrayList<String>()
        val goAsyncCalls = AtomicInteger(0)
        val finishCalls = AtomicInteger(0)

        MediaAudioHostBridge.install(
            resourceProvider = stubResources,
            dismissIncomingCallInViewerService = {
                val _ = dismissServiceThreads.add(Thread.currentThread())
                true
            },
            drainRetiredNotificationChannels = { _, _ ->
                val _ = drainThreads.add(Thread.currentThread())
            },
            getVoiceCallActionCallbacks = {
                object : VoiceCallActionHostCallbacks {
                    override fun acceptIncomingVoiceCall(callId: String) {
                        val _ = acceptThreads.add(Thread.currentThread())
                        val _ = acceptedCallIds.add(callId)
                    }

                    override fun rejectIncomingVoiceCall(callId: String?) = Unit
                    override fun toggleVoiceMute() = Unit
                    override fun hangUpVoiceCall() = Unit
                    override fun toggleVoiceSpeakerphone() = Unit
                }
            },
        )

        val receiver = VoiceCallActionReceiver(
            ioDispatcher = gatedDispatcher,
            timeoutMs = VoiceCallActionReceiver.DEFAULT_TIMEOUT_MS,
            beginAsync = {
                val _ = goAsyncCalls.incrementAndGet()
                return@VoiceCallActionReceiver {
                    val _ = finishCalls.incrementAndGet()
                }
            },
            workHandler = VoiceCallActionReceiver::handleVoiceCallActionWork,
        )

        try {
            receiver.onReceive(
                context,
                Intent(VoiceCallNotifications.ACTION_ACCEPT_INCOMING_CALL).apply {
                    putExtra(VoiceCallNotifications.EXTRA_CALL_ID, "call-42")
                },
            )

            assertEquals("Expected goAsync() to be invoked once", 1, goAsyncCalls.get())
            assertTrue("Expected IO worker to be dispatched", ioEntered.await(5, TimeUnit.SECONDS))
            assertTrue("Accept callback must not run synchronously on Main", acceptedCallIds.isEmpty())
            assertTrue("Retired channel drain must not run synchronously on Main", drainThreads.isEmpty())
            assertEquals("PendingResult must not finish before IO work completes", 0, finishCalls.get())

            releaseIo.countDown()
            runBlocking { VoiceCallActionReceiver.awaitPendingWorkForTesting() }

            assertEquals(listOf("call-42"), acceptedCallIds)
            assertEquals(1, finishCalls.get())
            assertTrue("Expected dismissIncomingCallInViewerService off Main", dismissServiceThreads.isNotEmpty())
            assertTrue("Expected drainRetiredNotificationChannels off Main", drainThreads.isNotEmpty())
            assertTrue("Expected acceptIncomingVoiceCall off Main", acceptThreads.isNotEmpty())
            for (thread in dismissServiceThreads + drainThreads + acceptThreads) {
                assertNotEquals("Voice action IPC must not run on Main", mainThread, thread)
                assertTrue(
                    "Expected test IO thread prefix, got ${thread.name}",
                    thread.name.startsWith("test-voice-action-io"),
                )
            }
            val remainingIds = nm.activeNotifications.map { it.id }.toSet()
            assertFalse(
                "Incoming call notification should be cancelled off Main",
                VoiceCallNotifications.NOTIFICATION_ID_INCOMING_CALL in remainingIds,
            )
        } finally {
            releaseIo.countDown()
            ioDispatcher.close()
            ioExecutor.shutdownNow()
        }
    }

    @Test
    fun rejectMuteSpeakerAndHangUpDispatchOffMainAndFinishPendingResultOnce() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val mainThread = Thread.currentThread()
        val ioExecutor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "test-voice-actions-io")
        }
        val ioDispatcher = ioExecutor.asCoroutineDispatcher()
        val observed = CopyOnWriteArrayList<String>()
        val observedThreads = CopyOnWriteArrayList<Thread>()
        val finishCalls = AtomicInteger(0)

        MediaAudioHostBridge.install(
            resourceProvider = stubResources,
            drainRetiredNotificationChannels = { _, _ ->
                val _ = observedThreads.add(Thread.currentThread())
            },
            getVoiceCallActionCallbacks = {
                object : VoiceCallActionHostCallbacks {
                    override fun acceptIncomingVoiceCall(callId: String) = Unit

                    override fun rejectIncomingVoiceCall(callId: String?) {
                        val _ = observedThreads.add(Thread.currentThread())
                        val _ = observed.add("reject:$callId")
                    }

                    override fun toggleVoiceMute() {
                        val _ = observedThreads.add(Thread.currentThread())
                        val _ = observed.add("mute")
                    }

                    override fun hangUpVoiceCall() {
                        val _ = observedThreads.add(Thread.currentThread())
                        val _ = observed.add("hangup")
                    }

                    override fun toggleVoiceSpeakerphone() {
                        val _ = observedThreads.add(Thread.currentThread())
                        val _ = observed.add("speaker")
                    }
                }
            },
        )

        val receiver = VoiceCallActionReceiver(
            ioDispatcher = ioDispatcher,
            timeoutMs = VoiceCallActionReceiver.DEFAULT_TIMEOUT_MS,
            beginAsync = { { val _ = finishCalls.incrementAndGet() } },
            workHandler = VoiceCallActionReceiver::handleVoiceCallActionWork,
        )

        try {
            receiver.onReceive(
                context,
                Intent(VoiceCallNotifications.ACTION_REJECT_INCOMING_CALL).apply {
                    putExtra(VoiceCallNotifications.EXTRA_CALL_ID, "call-99")
                },
            )
            receiver.onReceive(context, Intent(VoiceCallNotifications.ACTION_TOGGLE_MUTE))
            receiver.onReceive(context, Intent(VoiceCallNotifications.ACTION_TOGGLE_SPEAKER))
            receiver.onReceive(context, Intent(VoiceCallNotifications.ACTION_HANG_UP))
            runBlocking { VoiceCallActionReceiver.awaitPendingWorkForTesting() }

            assertEquals(listOf("reject:call-99", "mute", "speaker", "hangup"), observed)
            assertEquals(4, finishCalls.get())
            assertTrue(observedThreads.isNotEmpty())
            assertTrue(observedThreads.all { it != mainThread && it.name.startsWith("test-voice-actions-io") })
        } finally {
            ioDispatcher.close()
            ioExecutor.shutdownNow()
        }
    }

    @Test
    fun invalidOrIncompleteIntentsReturnSynchronouslyWithoutGoAsync() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val ioExecutor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "test-voice-invalid-io")
        }
        val ioDispatcher = ioExecutor.asCoroutineDispatcher()
        val goAsyncCalls = AtomicInteger(0)
        val workCalls = AtomicInteger(0)

        val receiver = VoiceCallActionReceiver(
            ioDispatcher = ioDispatcher,
            timeoutMs = VoiceCallActionReceiver.DEFAULT_TIMEOUT_MS,
            beginAsync = {
                val _ = goAsyncCalls.incrementAndGet()
                return@VoiceCallActionReceiver {}
            },
            workHandler = { _, _, _ ->
                val _ = workCalls.incrementAndGet()
            },
        )

        try {
            receiver.onReceive(context, null)
            receiver.onReceive(context, Intent("app.linkpoint.viewer.action.UNKNOWN"))
            receiver.onReceive(context, Intent(VoiceCallNotifications.ACTION_ACCEPT_INCOMING_CALL))
            receiver.onReceive(
                context,
                Intent(VoiceCallNotifications.ACTION_ACCEPT_INCOMING_CALL).apply {
                    putExtra(VoiceCallNotifications.EXTRA_CALL_ID, "   ")
                },
            )
            runBlocking { VoiceCallActionReceiver.awaitPendingWorkForTesting() }

            assertEquals("Invalid intents must not call goAsync()", 0, goAsyncCalls.get())
            assertEquals("Invalid intents must not schedule IO work", 0, workCalls.get())
        } finally {
            ioDispatcher.close()
            ioExecutor.shutdownNow()
        }
    }

    @Test
    fun pendingResultFinishesExactlyOnceOnExceptionTimeoutAndDispatcherRejection() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val ioExecutor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "test-voice-failure-io")
        }
        val ioDispatcher = ioExecutor.asCoroutineDispatcher()

        try {
            // 1. Exception in work handler
            val exceptionFinishes = AtomicInteger(0)
            val exceptionReceiver = VoiceCallActionReceiver(
                ioDispatcher = ioDispatcher,
                timeoutMs = VoiceCallActionReceiver.DEFAULT_TIMEOUT_MS,
                beginAsync = { { val _ = exceptionFinishes.incrementAndGet() } },
                workHandler = { _, _, _ -> error("boom") },
            )
            exceptionReceiver.onReceive(context, Intent(VoiceCallNotifications.ACTION_HANG_UP))
            runBlocking { VoiceCallActionReceiver.awaitPendingWorkForTesting() }
            assertEquals("PendingResult must finish once on exception", 1, exceptionFinishes.get())

            // 2. Timeout in work handler
            val timeoutFinishes = AtomicInteger(0)
            val completedAfterDelay = AtomicBoolean(false)
            val timeoutReceiver = VoiceCallActionReceiver(
                ioDispatcher = ioDispatcher,
                timeoutMs = 50L,
                beginAsync = { { val _ = timeoutFinishes.incrementAndGet() } },
                workHandler = { _, _, _ ->
                    delay(5_000L)
                    completedAfterDelay.set(true)
                },
            )
            timeoutReceiver.onReceive(context, Intent(VoiceCallNotifications.ACTION_HANG_UP))
            runBlocking { VoiceCallActionReceiver.awaitPendingWorkForTesting() }
            assertEquals("PendingResult must finish once on timeout", 1, timeoutFinishes.get())
            assertFalse("Timed-out work must be cancelled", completedAfterDelay.get())

            // 3. Synchronous dispatcher rejection
            val rejectionFinishes = AtomicInteger(0)
            val rejectingDispatcher = object : CoroutineDispatcher() {
                override fun dispatch(context: CoroutineContext, block: Runnable): Unit = throw RejectedExecutionException("executor saturated")
            }
            val rejectingReceiver = VoiceCallActionReceiver(
                ioDispatcher = rejectingDispatcher,
                timeoutMs = VoiceCallActionReceiver.DEFAULT_TIMEOUT_MS,
                beginAsync = { { val _ = rejectionFinishes.incrementAndGet() } },
                workHandler = { _, _, _ -> },
            )
            rejectingReceiver.onReceive(context, Intent(VoiceCallNotifications.ACTION_HANG_UP))
            runBlocking { VoiceCallActionReceiver.awaitPendingWorkForTesting() }
            assertEquals("PendingResult must finish once on dispatcher rejection", 1, rejectionFinishes.get())
        } finally {
            ioDispatcher.close()
            ioExecutor.shutdownNow()
        }
    }
}
