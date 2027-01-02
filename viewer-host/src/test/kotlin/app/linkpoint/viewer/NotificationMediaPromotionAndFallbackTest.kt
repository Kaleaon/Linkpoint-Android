package app.linkpoint.viewer

import android.app.Application
import android.app.ForegroundServiceStartNotAllowedException
import android.app.Notification
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.notifications.MediaControlActionReceiver
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.LooperMode
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Behavioral unit and Robolectric tests for Android 14/15 notification-triggered background media
 * promotion and deterministic media-only disconnect teardown fallbacks across [ViewerService],
 * [MediaControlActionReceiver], and [ViewerHost].
 */
@RunWith(RobolectricTestRunner::class)
class NotificationMediaPromotionAndFallbackTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private class RecordingViewerService(
        var fakeSdkInt: Int = Build.VERSION_CODES.VANILLA_ICE_CREAM,
        var fakeHasMicPerm: Boolean = true,
        var fakeLiveHost: Boolean = true,
        var fakeActiveMediaStream: Boolean = true,
    ) : ViewerService() {
        val foregroundCalls = CopyOnWriteArrayList<Pair<Int, Int>>()
        val inPlacePosts = CopyOnWriteArrayList<String>()
        val loggedWarnings = CopyOnWriteArrayList<String>()
        var startForegroundThrower: ((Int, Int) -> Throwable?)? = null
        var invokeMediaStopCount = 0
        var cancelSessionNotificationCount = 0
        var cancelMediaNotificationCount = 0
        var releaseMediaSessionCount = 0
        var publishOfflinePresenceCount = 0
        var releaseLocksCount = 0
        var cancelDisconnectFallbackCount = 0
        var stopForegroundRemoveCount = 0
        var stopSelfNoArgCount = 0
        val stopSelfStartIds = CopyOnWriteArrayList<Int>()
        var invokeHostLogoutCount = 0
        var scheduledDisconnectAction: Runnable? = null

        override fun currentSdkInt(): Int = fakeSdkInt

        override fun hasRecordAudioPermission(): Boolean = fakeHasMicPerm

        override fun hasLiveHost(): Boolean = fakeLiveHost

        override fun hasActiveMediaStream(): Boolean = fakeActiveMediaStream

        override fun buildNotification(
            context: Context,
            statusText: String,
            voiceActive: Boolean,
            mediaActive: Boolean,
            nowPlaying: String?,
        ): Notification = Notification()

        override fun buildMediaOnlyNotification(
            context: Context,
            nowPlaying: String?,
        ): Notification = Notification()

        override fun startForegroundCompat(
            notificationId: Int,
            notification: Notification,
            fgsType: Int,
        ) {
            val err = startForegroundThrower?.invoke(notificationId, fgsType)
            if (err != null) throw err
            foregroundCalls += notificationId to fgsType
        }

        override fun stopForegroundCompat(flags: Int) {
            stopForegroundRemoveCount++
        }

        override fun postNotificationInPlace(notification: Notification) {
            inPlacePosts += lastStatusText
        }

        override fun cancelIncomingCallNotification() = Unit

        override fun cancelSessionNotification() {
            cancelSessionNotificationCount++
        }

        override fun cancelMediaNotification() {
            cancelMediaNotificationCount++
        }

        override fun releaseMediaSession() {
            releaseMediaSessionCount++
        }

        override fun invokeMediaStop() {
            invokeMediaStopCount++
            fakeActiveMediaStream = false
        }

        override fun invokeHostLogout() {
            invokeHostLogoutCount++
        }

        override fun publishOfflinePresence() {
            publishOfflinePresenceCount++
        }

        override fun publishCurrentPresenceSnapshot(forceImmediate: Boolean) = Unit

        override fun releaseLocks() {
            releaseLocksCount++
        }

        override fun syncWifiLock() = Unit

        override fun scheduleDisconnectFallback(delayMs: Long, action: Runnable) {
            scheduledDisconnectAction = action
        }

        override fun cancelDisconnectFallback() {
            cancelDisconnectFallbackCount++
            scheduledDisconnectAction = null
        }

        override fun requestStopSelf() {
            stopSelfNoArgCount++
        }

        override fun requestStopSelf(startId: Int) {
            stopSelfStartIds += startId
        }

        override fun logWarning(message: String, error: Throwable?) {
            loggedWarnings += message
        }
    }

    @Before
    fun setUp() {
        ViewerService.isRunning = false
        ViewerService.activeInstance = null
        ViewerService.clearStopPending()
    }

    @After
    fun tearDown() {
        ViewerService.isRunning = false
        ViewerService.activeInstance = null
        ViewerService.clearStopPending()
    }

    private fun startRunningService(
        sdkInt: Int = Build.VERSION_CODES.VANILLA_ICE_CREAM,
        initialFgsType: Int = ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING,
        fakeActiveMediaStream: Boolean = true,
    ): RecordingViewerService = RecordingViewerService(
        fakeSdkInt = sdkInt,
        fakeActiveMediaStream = fakeActiveMediaStream,
    ).apply {
        currentFgsType = initialFgsType
        lastConnectionState = ConnectionState.CONNECTED
        ViewerService.clearStopPending()
        ViewerService.isRunning = true
        ViewerService.activeInstance = this
    }

    @Test
    fun `computeBackgroundNotificationMediaPromotionType promotes mediaPlayback only and never adds microphone`() {
        val base = ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING
        val desiredWithMediaAndMic = base or
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK or
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE

        val mediaOnly = ViewerService.computeBackgroundNotificationMediaPromotionType(
            sdkInt = Build.VERSION_CODES.VANILLA_ICE_CREAM,
            currentFgsType = base,
            desiredFgsType = desiredWithMediaAndMic,
            baseFgsType = base,
        )
        assertEquals(base or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK, mediaOnly)
        assertEquals(0, (mediaOnly ?: 0) and ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)

        val keepingExistingMic = ViewerService.computeBackgroundNotificationMediaPromotionType(
            sdkInt = Build.VERSION_CODES.VANILLA_ICE_CREAM,
            currentFgsType = base or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
            desiredFgsType = desiredWithMediaAndMic,
            baseFgsType = base,
        )
        assertEquals(desiredWithMediaAndMic, keepingExistingMic)

        val alreadyHeld = ViewerService.computeBackgroundNotificationMediaPromotionType(
            sdkInt = Build.VERSION_CODES.VANILLA_ICE_CREAM,
            currentFgsType = base or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
            desiredFgsType = base or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
            baseFgsType = base,
        )
        assertNull(alreadyHeld)

        val demoted = ViewerService.computeBackgroundNotificationMediaPromotionType(
            sdkInt = Build.VERSION_CODES.VANILLA_ICE_CREAM,
            currentFgsType = base or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
            desiredFgsType = base,
            baseFgsType = base,
        )
        assertEquals(base, demoted)
    }

    private fun createIsolatedHost(name: String): Pair<Application, ViewerHost> {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("notif_media_promo_${name}_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val prefs = Prefs(sp, DeviceTierDefaults.STANDARD)
        return app to ViewerHost(app, prefs)
    }

    private fun flushMainThread() {
        val done = CompletableDeferred<Unit>()
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            done.complete(Unit)
        }
        runBlocking { withTimeout(5_000L) { done.await() } }
    }

    @Test
    @LooperMode(LooperMode.Mode.INSTRUMENTATION_TEST)
    fun `notification play pause grants bounded promotion window and promotes mediaPlayback while backgrounded`(): Unit = runBlocking {
        val (app, host) = createIsolatedHost("play_pause_promote")
        val service = startRunningService()
        val sessionStateField = ViewerSession::class.java.getDeclaredField("_state").apply {
            isAccessible = true
        }

        @Suppress("UNCHECKED_CAST")
        val sessionState = sessionStateField.get(host.session) as MutableStateFlow<ConnectionState>
        var fakeClockMs = 1_000L
        val promotionState = host.backgroundMediaPromotionState()
        val previousClock = promotionState.clockMs
        promotionState.clockMs = { fakeClockMs }
        val _ = ViewerHostBridge.hostOrNull(app)
        val hostProviderField = ViewerHostBridge::class.java.getDeclaredField("hostOrNullProviderImpl").apply {
            isAccessible = true
        }
        val previousProvider = hostProviderField.get(ViewerHostBridge)
        hostProviderField.set(ViewerHostBridge, { _: Context -> host })
        try {
            host.setAudio { it.copy(muteWhenMinimized = false) }
            sessionState.value = ConnectionState.CONNECTED
            host.parcelAudio.setCustomMusicUrl("https://radio.example/notification-resume.mp3")
            withTimeout(5_000L) {
                val _ = host.parcelAudio.state.first { it.isAnyStreamActive }
            }
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                host.parcelAudio.pauseFromMediaControls()
            }
            withTimeout(5_000L) {
                val _ = host.parcelAudio.state.first { !it.isAnyStreamActive }
            }
            service.foregroundCalls.clear()
            service.currentFgsType = ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING
            assertFalse("Host should be backgrounded", host.appInForeground.value)

            val receiver = MediaControlActionReceiver()
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                receiver.onReceive(
                    app,
                    Intent(app, MediaControlActionReceiver::class.java).setAction(ViewerService.ACTION_MEDIA_PLAY_PAUSE),
                )
            }

            withTimeout(5_000L) {
                val _ = host.parcelAudio.state.first { it.isAnyStreamActive }
            }
            val expectedType = ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING or
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            withTimeout(5_000L) {
                while (service.currentFgsType != expectedType || promotionState.pending) {
                    kotlinx.coroutines.delay(25L)
                }
            }

            assertEquals(
                "ViewerService should promote currentFgsType to include MEDIA_PLAYBACK",
                expectedType,
                service.currentFgsType,
            )
            assertFalse(
                "Pending background media promotion flag must clear after promotion succeeds",
                promotionState.pending,
            )

            // Now disconnecting while MEDIA_PLAYBACK is already in currentFgsType transitions cleanly to media-only.
            service.scheduledDisconnectAction = Runnable {}
            val updated = ViewerService.updateNotification(
                context = app,
                connectionState = ConnectionState.DISCONNECTED,
                mediaActive = true,
                nowPlaying = "Test Station",
                foregroundEligible = false,
            )
            assertTrue(updated)
            assertTrue("Service must enter mediaOnlyMode", service.mediaOnlyMode)
            assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK, service.currentFgsType)
            assertTrue("Session notification must be cancelled", service.cancelSessionNotificationCount > 0)
            assertTrue("Disconnect fallback must be cancelled", service.cancelDisconnectFallbackCount > 0)
            assertEquals("Active media must NOT be stopped on successful media-only transition", 0, service.invokeMediaStopCount)
            assertTrue("Service must remain running in media-only mode", ViewerService.isRunning)

            // Verify bounded window expiration when clock advances past deadline.
            host.grantBackgroundMediaPromotionWindow(windowMs = 5_000L)
            assertTrue(host.isBackgroundMediaPromotionActive())
            fakeClockMs += 5_001L
            assertFalse(host.isBackgroundMediaPromotionActive())
        } finally {
            hostProviderField.set(ViewerHostBridge, previousProvider)
            promotionState.clockMs = previousClock
            host.clearBackgroundMediaPromotion()
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                host.parcelAudio.stopFromMediaControls()
            }
            sessionState.value = ConnectionState.DISCONNECTED
            host.close()
            flushMainThread()
        }
    }

    @Test
    fun `background media promotion respects mediaPlayback timeout and OS SecurityException without crashing`() {
        val app = ApplicationProvider.getApplicationContext<BaseTestViewerHostApp>()
        val service = startRunningService()
        service.timedOutFgsTypes = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK

        service.updateVoiceAndMediaInInstance(
            statusText = "Connected",
            voiceActive = false,
            mediaActive = true,
            nowPlaying = "Radio",
            foregroundEligible = false,
            allowBackgroundMediaPromotion = true,
        )
        assertEquals(
            "Timed-out mediaPlayback must never be re-promoted even with notification window",
            ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING,
            service.currentFgsType,
        )
        assertTrue("No startForeground promotion call should occur when timed out", service.foregroundCalls.isEmpty())

        // Clear timeout and verify SecurityException / ForegroundServiceStartNotAllowedException degrades cleanly.
        service.timedOutFgsTypes = 0
        service.startForegroundThrower = { _, fgsType ->
            if ((fgsType and ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK) != 0) {
                SecurityException("Simulated OEM restriction")
            } else {
                null
            }
        }
        service.updateVoiceAndMediaInInstance(
            statusText = "Connected",
            voiceActive = false,
            mediaActive = true,
            nowPlaying = "Radio",
            foregroundEligible = false,
            allowBackgroundMediaPromotion = true,
        )
        assertEquals(
            "Failed OS promotion must keep REMOTE_MESSAGING without crashing",
            ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING,
            service.currentFgsType,
        )
        assertNotNull(ViewerService.activeInstance)
        assertTrue(ViewerService.isRunning)

        // Verify ForegroundServiceStartNotAllowedException also degrades cleanly on API 31+.
        service.startForegroundThrower = { _, fgsType ->
            if ((fgsType and ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK) != 0) {
                ForegroundServiceStartNotAllowedException("Simulated Android 14/15 background block")
            } else {
                null
            }
        }
        val _ = ViewerService.syncMediaAndVoice(
            context = app,
            statusText = "Connected",
            voiceActive = false,
            mediaActive = true,
            nowPlaying = "Radio",
            foregroundEligible = false,
            allowBackgroundMediaPromotion = true,
        )
        assertEquals(
            ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING,
            service.currentFgsType,
        )
    }

    @Test
    fun `unexpected disconnect with failed media-only promotion tears down service and media immediately`() {
        val app = ApplicationProvider.getApplicationContext<BaseTestViewerHostApp>()
        val service = startRunningService()
        service.scheduledDisconnectAction = Runnable {}
        service.startForegroundThrower = { notificationId, _ ->
            if (notificationId == ViewerService.MEDIA_NOTIFICATION_ID) {
                ForegroundServiceStartNotAllowedException("Background mediaPlayback promotion blocked")
            } else {
                null
            }
        }

        val updated = ViewerService.updateNotification(
            context = app,
            connectionState = ConnectionState.DISCONNECTED,
            mediaActive = true,
            nowPlaying = "Ambient Radio",
            foregroundEligible = false,
        )

        assertTrue(updated)
        assertFalse("Service must stop immediately when media-only promotion fails", ViewerService.isRunning)
        assertNull("activeInstance must be cleared", ViewerService.activeInstance)
        assertFalse("mediaOnlyMode must be false", service.mediaOnlyMode)
        assertFalse("lastMediaActive must be cleared", service.lastMediaActive)
        assertNull("lastNowPlaying must be cleared", service.lastNowPlaying)
        assertTrue("Pending disconnect fallback must be cancelled", service.cancelDisconnectFallbackCount > 0)
        assertEquals("Active media playback must be stopped", 1, service.invokeMediaStopCount)
        assertTrue("Session notification must be removed", service.cancelSessionNotificationCount > 0)
        assertTrue("Media notification must be removed", service.cancelMediaNotificationCount > 0)
        assertTrue("MediaSession must be released", service.releaseMediaSessionCount > 0)
        assertTrue("Offline presence must be published", service.publishOfflinePresenceCount > 0)
        assertTrue("Locks must be released", service.releaseLocksCount > 0)
        assertTrue("stopForeground(STOP_FOREGROUND_REMOVE) must be called", service.stopForegroundRemoveCount > 0)
        assertEquals("stopSelf() must be called cleanly", 1, service.stopSelfNoArgCount)
    }

    @Test
    fun `ACTION_DISCONNECT with failed media-only promotion stops media on fallback timer and immediate update`() {
        val app = ApplicationProvider.getApplicationContext<BaseTestViewerHostApp>()
        val service = startRunningService(fakeActiveMediaStream = true)
        service.startForegroundThrower = { notificationId, _ ->
            if (notificationId == ViewerService.MEDIA_NOTIFICATION_ID) {
                SecurityException("Media-only promotion blocked")
            } else {
                null
            }
        }

        // Trigger ACTION_DISCONNECT: schedules fallback timer and invokes host logout.
        service.onStartCommand(Intent(ViewerService.ACTION_DISCONNECT), 0, 42)
        assertEquals(1, service.invokeHostLogoutCount)
        assertNotNull("Disconnect fallback timer should be scheduled", service.scheduledDisconnectAction)

        // Case 1: Disconnect completes via updateNotification before timer fires -> immediate teardown.
        val updated = ViewerService.updateNotification(
            context = app,
            connectionState = ConnectionState.DISCONNECTED,
            mediaActive = true,
            nowPlaying = "Station",
            foregroundEligible = false,
        )
        assertTrue(updated)
        assertFalse(ViewerService.isRunning)
        assertNull("Scheduled disconnect fallback must be cancelled", service.scheduledDisconnectAction)
        assertEquals(1, service.invokeMediaStopCount)
        assertEquals(1, service.stopSelfNoArgCount)

        // Case 2: Fallback timer fires directly when logout hangs -> stops media before stopColdOrRunningService.
        val timerService = startRunningService(fakeActiveMediaStream = true)
        timerService.startForegroundThrower = { notificationId, _ ->
            if (notificationId == ViewerService.MEDIA_NOTIFICATION_ID) {
                SecurityException("Media-only promotion blocked")
            } else {
                null
            }
        }
        timerService.onStartCommand(Intent(ViewerService.ACTION_DISCONNECT), 0, 77)
        val fallbackAction = timerService.scheduledDisconnectAction
        assertNotNull(fallbackAction)
        fallbackAction!!.run()

        assertFalse("Timer fallback must stop ViewerService", ViewerService.isRunning)
        assertEquals("Timer fallback must stop active media before stopping service", 1, timerService.invokeMediaStopCount)
        assertTrue("Timer fallback must remove session notification", timerService.cancelSessionNotificationCount > 0)
        assertTrue("Timer fallback must remove media notification", timerService.cancelMediaNotificationCount > 0)
        assertTrue("Timer fallback must publish offline presence", timerService.publishOfflinePresenceCount > 0)
        assertTrue("Timer fallback must release locks", timerService.releaseLocksCount > 0)
        assertEquals(listOf(77), timerService.stopSelfStartIds)
    }

    @Test
    fun `isMediaOnlyStart failure stops active media playback before stopping service`() {
        val service = RecordingViewerService(fakeActiveMediaStream = true).apply {
            startForegroundThrower = { notificationId, _ ->
                if (notificationId == ViewerService.MEDIA_NOTIFICATION_ID) {
                    ForegroundServiceStartNotAllowedException("Cold media-only start blocked")
                } else {
                    null
                }
            }
        }
        val mediaOnlyIntent = Intent().apply {
            putExtra(ViewerService.EXTRA_MEDIA_ONLY, true)
            putExtra(ViewerService.EXTRA_MEDIA_ACTIVE, true)
            putExtra(ViewerService.EXTRA_STATE, ConnectionState.DISCONNECTED.name)
            putExtra(ViewerService.EXTRA_NOW_PLAYING, "Cold Radio")
            putExtra(ViewerService.EXTRA_FOREGROUND_ELIGIBLE, false)
        }

        service.onStartCommand(mediaOnlyIntent, 0, 99)

        assertFalse(ViewerService.isRunning)
        assertFalse(service.mediaOnlyMode)
        assertEquals("isMediaOnlyStart failure must stop active media playback", 1, service.invokeMediaStopCount)
        assertTrue("isMediaOnlyStart failure must cancel media notification", service.cancelMediaNotificationCount > 0)
        assertTrue("isMediaOnlyStart failure must publish offline presence", service.publishOfflinePresenceCount > 0)
        assertTrue("isMediaOnlyStart failure must release locks", service.releaseLocksCount > 0)
        assertEquals(listOf(99), service.stopSelfStartIds)
    }

    @Test
    @LooperMode(LooperMode.Mode.INSTRUMENTATION_TEST)
    fun `stopSessionForegroundService stops unpromotable background media and retains promoted media`(): Unit = runBlocking {
        val (app, host) = createIsolatedHost("stop_retention")
        val service = startRunningService(
            initialFgsType = ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING,
        )
        val shadowApp = shadowOf(app)
        try {
            host.setAudio { it.copy(muteWhenMinimized = false) }
            host.parcelAudio.setCustomMusicUrl("https://radio.example/stop-retention.mp3")
            withTimeout(5_000L) {
                val _ = host.parcelAudio.state.first { it.isAnyStreamActive }
            }
            while (shadowApp.nextStoppedService != null) {
                // drain
            }

            assertFalse("Backgrounded service in REMOTE_MESSAGING cannot retain disconnected media", host.canRetainDisconnectedMediaForegroundService())
            host.stopSessionForegroundService(
                primaryConnectionState = ConnectionState.DISCONNECTED,
                primaryLoginInProgress = false,
                primaryAutoReconnectActive = false,
                hasActiveCompanionSessions = false,
                hasCompanionAutoReconnect = false,
                mediaActive = true,
            )
            assertTrue("Unpromotable disconnected media must mark stopPending", ViewerService.stopPending)
            val stopped = shadowApp.nextStoppedService
            assertNotNull("Unpromotable disconnected media must stop ViewerService", stopped)
            assertEquals(ViewerService::class.java.name, stopped.component?.className)

            // Re-start active media and verify MEDIA_PLAYBACK already held retains ViewerService.
            host.parcelAudio.setCustomMusicUrl("https://radio.example/stop-retention-promoted.mp3")
            withTimeout(5_000L) {
                val _ = host.parcelAudio.state.first { it.isAnyStreamActive }
            }
            while (shadowApp.nextStoppedService != null) {
                // drain
            }
            ViewerService.clearStopPending()
            ViewerService.isRunning = true
            ViewerService.activeInstance = service
            service.currentFgsType = ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING or
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            assertTrue("Service already holding MEDIA_PLAYBACK may retain disconnected media", host.canRetainDisconnectedMediaForegroundService())
            host.stopSessionForegroundService(
                primaryConnectionState = ConnectionState.DISCONNECTED,
                primaryLoginInProgress = false,
                primaryAutoReconnectActive = false,
                hasActiveCompanionSessions = false,
                hasCompanionAutoReconnect = false,
                mediaActive = true,
            )
            assertFalse("Promoted media must retain ViewerService", ViewerService.stopPending)
            assertNull("Promoted media must not stop ViewerService", shadowApp.nextStoppedService)
        } finally {
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                host.parcelAudio.stopFromMediaControls()
            }
            host.close()
            flushMainThread()
        }
    }
}
