package app.linkpoint.viewer

import android.app.Notification
import android.content.Context
import android.content.Intent
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.viewer.audio.ParcelAudioAutoCommandRouter
import app.linkpoint.viewer.audio.ParcelAudioBridgePlayer
import app.linkpoint.viewer.audio.ParcelMediaDisplayMetadata
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ViewerServiceSleepTimerNotificationTest {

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
    }

    @OptIn(UnstableApi::class)
    @Test
    fun createMediaNotificationShowsSleepTimerSubtextAndExtend15mActionWhenActive() {
        val context = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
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
        val bridgePlayer = ParcelAudioBridgePlayer(Looper.getMainLooper(), router)
        val mediaSession = MediaSession.Builder(context, bridgePlayer)
            .setId("test_sleep_timer_notification")
            .build()
        val metadata = ParcelMediaDisplayMetadata(
            title = "Ambient Stream",
            artist = "Linkpoint Radio",
            subtitle = null,
        )

        try {
            val activeNotification = ViewerService.createMediaNotification(
                context = context,
                mediaSession = mediaSession,
                metadata = metadata,
                isPlaying = true,
                sleepTimerRemainingText = "28:14",
            )

            val subText = activeNotification.extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString().orEmpty()
            assertTrue("Expected countdown '28:14' in notification subText '$subText'", subText.contains("28:14"))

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
            assertFalse("Inactive notification should not include countdown subText '$inactiveSubText'", inactiveSubText.contains("28:14"))
            val inactiveActions = inactiveNotification.actions.orEmpty()
            assertEquals(2, inactiveActions.size)
            assertTrue(inactiveActions.none { it.title?.toString()?.contains("+15m") == true })
        } finally {
            mediaSession.release()
        }
    }

    @Test
    fun handleStartCommandDispatchesActionMediaSleepTimerExtend() {
        val context = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val service = RecordingViewerService(context)
        ViewerService.isRunning = true
        ViewerService.activeInstance = service

        val intent = Intent(ViewerService.ACTION_MEDIA_SLEEP_TIMER_EXTEND)
        val result = service.onStartCommand(intent, flags = 0, startId = 42)

        assertEquals(android.app.Service.START_NOT_STICKY, result)
        assertEquals(1, service.mediaSleepTimerExtendCount)
        assertEquals(0, service.mediaPlayPauseCount)
        assertEquals(0, service.mediaStopCount)
    }
}
