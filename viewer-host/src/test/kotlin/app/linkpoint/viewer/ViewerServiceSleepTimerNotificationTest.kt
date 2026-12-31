package app.linkpoint.viewer

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.audio.ParcelAudioAutoCommandRouter
import app.linkpoint.viewer.audio.ParcelAudioBridgePlayer
import app.linkpoint.viewer.audio.ParcelMediaDisplayMetadata
import app.linkpoint.viewer.voice.VoiceCallNotifications
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class ViewerServiceSleepTimerNotificationTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private class RecordingViewerService(
        base: Context,
    ) : ViewerService() {
        var mediaSleepTimerExtendCount = 0
        var mediaPlayPauseCount = 0
        var mediaStopCount = 0

        init {
            attachBaseContext(base)
        }

        override fun invokeMediaSleepTimerExtend() {
            mediaSleepTimerExtendCount++
        }

        override fun invokeMediaPlayPause() {
            mediaPlayPauseCount++
        }

        override fun invokeMediaStop() {
            mediaStopCount++
        }

        override fun syncWifiLock() = Unit
    }

    @After
    fun tearDown() {
        ViewerService.isRunning = false
        ViewerService.activeInstance = null
        ViewerService.invalidateNotificationChannelCache()
    }

    @OptIn(UnstableApi::class)
    @Test
    fun createMediaNotificationShowsSleepTimerSubtextAndExtend15mActionWhenActive() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val router = ParcelAudioAutoCommandRouter(
            isMasterMuted = { false },
            isMeteredBlocked = { false },
            onPlayDefault = {},
            onPlayParcelMusic = { true },
            onPlayParcelMedia = { true },
            onPlayCustomStream = { true },
            onPause = {},
            onStop = {},
        )
        val mediaSession = MediaSession.Builder(
            context,
            ParcelAudioBridgePlayer(Looper.getMainLooper(), router),
        ).setId("test_viewer_service_sleep_timer").build()
        val metadata = ParcelMediaDisplayMetadata(title = "Ambient")
        try {
            val activeNotification = ViewerService.createMediaNotification(
                context = context,
                mediaSession = mediaSession,
                metadata = metadata,
                isPlaying = true,
                sleepTimerRemainingText = "28m",
            )

            val subText = activeNotification.extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString().orEmpty()
            assertTrue("Expected countdown '28m' in notification subText '$subText'", subText.contains("28m"))

            val actions = activeNotification.actions.orEmpty()
            val extendAction = actions.firstOrNull { it.title?.toString()?.contains("+15m") == true }
            assertNotNull("Expected '+15m' lock-screen action on active sleep timer notification", extendAction)
            assertEquals(3, actions.size)

            val inactiveNotification = ViewerService.createMediaNotification(
                context = context,
                mediaSession = mediaSession,
                metadata = metadata,
                isPlaying = true,
                sleepTimerRemainingText = null,
            )
            val inactiveSubText = inactiveNotification.extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString().orEmpty()
            assertFalse(
                "Inactive notification should not include countdown subText '$inactiveSubText'",
                inactiveSubText.contains("28m"),
            )
            val inactiveActions = inactiveNotification.actions.orEmpty()
            assertEquals(2, inactiveActions.size)
            assertTrue(inactiveActions.none { it.title?.toString()?.contains("+15m") == true })
        } finally {
            mediaSession.release()
        }
    }

    @Test
    fun handleStartCommandDispatchesActionMediaSleepTimerExtend() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val service = RecordingViewerService(context)
        ViewerService.isRunning = true
        ViewerService.activeInstance = service

        val intent = Intent(ViewerService.ACTION_MEDIA_SLEEP_TIMER_EXTEND)
        val result = service.onStartCommand(intent, 0, 42)

        assertEquals(android.app.Service.START_NOT_STICKY, result)
        assertEquals(1, service.mediaSleepTimerExtendCount)
        assertEquals(0, service.mediaPlayPauseCount)
        assertEquals(0, service.mediaStopCount)
    }

    @OptIn(UnstableApi::class)
    @Test
    fun syncMediaNotificationDeduplicatesIdenticalRequestsAndDecouplesVoiceChannels() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val nm = context.getSystemService(NotificationManager::class.java)
        val shadowNm = shadowOf(nm)
        val router = ParcelAudioAutoCommandRouter(
            isMasterMuted = { false },
            isMeteredBlocked = { false },
            onPlayDefault = {},
            onPlayParcelMusic = { true },
            onPlayParcelMedia = { true },
            onPlayCustomStream = { true },
            onPause = {},
            onStop = {},
        )
        val mediaSession = MediaSession.Builder(
            context,
            ParcelAudioBridgePlayer(Looper.getMainLooper(), router),
        ).setId("test_viewer_service_sleep_timer_dedup").build()
        val metadata = ParcelMediaDisplayMetadata(title = "Ambient")
        try {
            ViewerService.syncMediaNotification(
                context = context,
                mediaSession = mediaSession,
                metadata = metadata,
                isPlaying = true,
                masterMuted = false,
                sleepTimerRemainingText = "28m",
            )
            val firstPosted = shadowNm.getNotification(ViewerService.MEDIA_NOTIFICATION_ID)
            assertNotNull("Expected initial media notification to be posted", firstPosted)
            assertNotNull(
                "Expected MEDIA_CHANNEL to be registered",
                nm.getNotificationChannel(ViewerService.MEDIA_CHANNEL),
            )
            assertNull(
                "Media notification sync must not register voice call channels",
                nm.getNotificationChannel(VoiceCallNotifications.CHANNEL_ACTIVE_CALL),
            )

            // Identical sync request must be deduplicated without calling nm.notify() again.
            ViewerService.syncMediaNotification(
                context = context,
                mediaSession = mediaSession,
                metadata = metadata,
                isPlaying = true,
                masterMuted = false,
                sleepTimerRemainingText = "28m",
            )
            val duplicatePosted = shadowNm.getNotification(ViewerService.MEDIA_NOTIFICATION_ID)
            assertSame(
                "Identical media notification sync must not re-post notification",
                firstPosted,
                duplicatePosted,
            )

            // Extending (+15m) updates the subtext immediately.
            ViewerService.syncMediaNotification(
                context = context,
                mediaSession = mediaSession,
                metadata = metadata,
                isPlaying = true,
                masterMuted = false,
                sleepTimerRemainingText = "43m",
            )
            val extendedPosted = shadowNm.getNotification(ViewerService.MEDIA_NOTIFICATION_ID)
            assertNotSame("Extending sleep timer must post an updated notification", firstPosted, extendedPosted)
            val extendedSubText = extendedPosted.extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString().orEmpty()
            assertTrue("Expected extended countdown '43m' in '$extendedSubText'", extendedSubText.contains("43m"))

            // Cancelling clears subtext and +15m action immediately.
            ViewerService.syncMediaNotification(
                context = context,
                mediaSession = mediaSession,
                metadata = metadata,
                isPlaying = true,
                masterMuted = false,
                sleepTimerRemainingText = null,
            )
            val clearedPosted = shadowNm.getNotification(ViewerService.MEDIA_NOTIFICATION_ID)
            assertNotSame("Cancelling sleep timer must post an updated notification", extendedPosted, clearedPosted)
            assertEquals(2, clearedPosted.actions.orEmpty().size)

            // Locale invalidation clears the dedup cache so the next sync re-renders.
            ViewerService.invalidateNotificationChannelCache()
            ViewerService.syncMediaNotification(
                context = context,
                mediaSession = mediaSession,
                metadata = metadata,
                isPlaying = true,
                masterMuted = false,
                sleepTimerRemainingText = null,
            )
            val refreshedPosted = shadowNm.getNotification(ViewerService.MEDIA_NOTIFICATION_ID)
            assertNotSame(
                "Cache invalidation must allow media notification re-render",
                clearedPosted,
                refreshedPosted,
            )

            // Background mute without an active override must cancel the MediaStyle notification.
            ViewerService.syncMediaNotification(
                context = context,
                mediaSession = mediaSession,
                metadata = metadata,
                isPlaying = true,
                masterMuted = false,
                backgroundMuted = true,
                sleepTimerRemainingText = null,
            )
            assertNull(
                "Expected MediaStyle notification to be cancelled when backgroundMuted is true",
                shadowNm.getNotification(ViewerService.MEDIA_NOTIFICATION_ID),
            )

            // Clearing backgroundMuted (e.g. Sleep Timer or Android Auto Play override) re-posts notification.
            ViewerService.syncMediaNotification(
                context = context,
                mediaSession = mediaSession,
                metadata = metadata,
                isPlaying = true,
                masterMuted = false,
                backgroundMuted = false,
                sleepTimerRemainingText = "15m",
            )
            assertNotNull(
                "Expected MediaStyle notification to re-post once backgroundMuted clears",
                shadowNm.getNotification(ViewerService.MEDIA_NOTIFICATION_ID),
            )
        } finally {
            mediaSession.release()
        }
    }

    @Test
    fun resolveForegroundServiceMediaActiveDropsWhenBackgroundMutedWithoutOverride() {
        assertFalse(
            "Background-muted audio with no active stream or continuity must drop media FGS type",
            resolveForegroundServiceMediaActive(
                mediaActive = false,
                mediaContinuityActive = false,
            ),
        )
        assertTrue(
            "Active media continuity under Sleep Timer or media-control override must retain media FGS type",
            resolveForegroundServiceMediaActive(
                mediaActive = false,
                mediaContinuityActive = true,
            ),
        )
    }
}
