package app.linkpoint.viewer.voice

import android.app.Notification
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestLinkpointApp::class)
class VoiceTelecomNotificationRobolectricTest {

    @Test
    fun `active voice call notification uses CallStyle forOngoingCall`() {
        val context = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val notification = ViewerService.createSessionNotification(
            context = context,
            statusText = null,
            voiceActive = true,
            mediaActive = false,
            nowPlaying = null,
            voiceConnecting = false,
            voiceMuted = false,
            voiceSpeakerOn = false,
            voiceCallLabel = "Alice Resident",
            hasRecordAudioPermission = true,
            sdkInt = Build.VERSION_CODES.VANILLA_ICE_CREAM,
            canPostPromoted = false,
        )

        assertEquals(NotificationCompat.CATEGORY_CALL, notification.category)
        val template = notification.extras.getString(Notification.EXTRA_TEMPLATE)
        assertNotNull("Expected CallStyle template on ongoing call notification", template)
        assertTrue(
            "Expected CallStyle template, got $template",
            template.orEmpty().contains("CallStyle"),
        )
        val actions = notification.actions.orEmpty()
        assertTrue("Expected mute, speaker, and hang-up actions", actions.size >= 2)
    }
}
