package app.linkpoint.viewer

import android.app.Application

import android.app.Notification
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ConnectionState
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "+fr")
class ViewerServiceLiveSetNotificationRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun `createSessionNotification formats structured live set tips and track in French locale without leaking location`() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val tipsNotification = ViewerService.createSessionNotification(
            context = context,
            statusText = null,
            voiceActive = false,
            mediaActive = false,
            nowPlaying = null,
            connectionState = ConnectionState.CONNECTED,
            regionName = "Secret Club Region",
            liveSetNotificationState = LiveSetNotificationState(
                active = true,
                totalTipsLinden = 1_250,
                tipCount = 3,
                trackTitle = "Midnight Groove",
            ),
            privacyPolicy = NotificationPrivacyPolicy(hideNames = false, hideLocation = true),
        )
        val tipsText = tipsNotification.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        assertTrue("Expected French live-set prefix in '$tipsText'", tipsText.contains("Set en direct"))
        assertFalse("Must not contain English 'Live Set' in '$tipsText'", tipsText.contains("Live Set"))
        assertFalse("Privacy Shield must hide region name in '$tipsText'", tipsText.contains("Secret Club Region"))
        assertTrue("Expected French plural tips label in '$tipsText'", tipsText.contains("3 pourboires"))

        val activeOnlyNotification = ViewerService.createSessionNotification(
            context = context,
            statusText = null,
            voiceActive = false,
            mediaActive = false,
            nowPlaying = null,
            connectionState = ConnectionState.CONNECTED,
            liveSetNotificationState = LiveSetNotificationState(active = true),
        )
        val activeOnlyText = activeOnlyNotification.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        assertTrue("Expected localized active set text in '$activeOnlyText'", activeOnlyText.contains("Set en direct actif"))
    }

    @Test
    fun `LocaleRefreshCoordinator refresh re-localizes cached live set notification state`() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val postedTexts = mutableListOf<String>()
        val service = object : ViewerService() {
            init {
                attachBaseContext(context)
            }

            override fun buildNotification(
                context: Context,
                statusText: String,
                voiceActive: Boolean,
                mediaActive: Boolean,
                nowPlaying: String?,
            ): Notification = createSessionNotification(
                context = context,
                statusText = statusText,
                voiceActive = voiceActive,
                mediaActive = mediaActive,
                nowPlaying = nowPlaying,
                connectionState = lastConnectionState,
                gridName = lastGridName,
                regionName = lastRegionName,
                companionCount = lastCompanionCount,
                liveSetNotificationState = lastLiveSetNotificationState,
                privacyPolicy = lastPrivacyPolicy,
            )

            override fun postNotificationInPlace(notification: Notification) {
                postedTexts += notification.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
            }

            override fun syncWifiLock() = Unit
        }
        ViewerService.isRunning = true
        ViewerService.activeInstance = service
        try {
            service.lastConnectionState = ConnectionState.CONNECTED
            service.lastLiveSetNotificationState = LiveSetNotificationState(
                active = true,
                totalTipsLinden = 2_500,
                tipCount = 2,
            )
            // Simulate LocaleRefreshCoordinator.refresh calling ViewerService.refreshActiveNotification
            ViewerService.refreshActiveNotification(context)

            assertTrue("Expected refreshed notification text", postedTexts.isNotEmpty())
            val refreshed = postedTexts.last()
            assertTrue("Expected French live-set status after refresh in '$refreshed'", refreshed.contains("Set en direct"))
            assertTrue("Expected French plural tip count after refresh in '$refreshed'", refreshed.contains("2 pourboires"))
            assertFalse("Must not contain English 'Live Set' after refresh in '$refreshed'", refreshed.contains("Live Set"))
        } finally {
            ViewerService.activeInstance = null
            ViewerService.isRunning = false
        }
    }
}
