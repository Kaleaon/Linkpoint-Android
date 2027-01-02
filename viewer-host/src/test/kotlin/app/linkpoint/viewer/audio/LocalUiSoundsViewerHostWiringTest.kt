package app.linkpoint.viewer.audio

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.BackgroundNotificationChannel
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class LocalUiSoundsViewerHostWiringTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Suppress("UNCHECKED_CAST")
    private fun readNotificationToneProvider(sounds: LocalUiSounds): (BackgroundNotificationChannel) -> String? {
        val field = sounds.javaClass.getDeclaredField("notificationToneProvider").apply { isAccessible = true }
        return checkNotNull(field.get(sounds)) as (BackgroundNotificationChannel) -> String?
    }

    @Test
    fun `ViewerHost wires notificationToneProvider into LocalUiSounds and reads live per-channel URIs`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("local_ui_sounds_wiring_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val host = ViewerHost(app, Prefs(sp, DeviceTierDefaults.STANDARD))
        try {
            val provider = readNotificationToneProvider(host.uiSounds)
            val customUri = "content://settings/system/notification_sound/custom_im"
            host.setNotificationTone(BackgroundNotificationChannel.PRIVATE_IM, customUri)
            assertEquals(
                "LocalUiSounds notificationToneProvider must read live URI from ViewerHost.notificationToneUris",
                customUri,
                provider(BackgroundNotificationChannel.PRIVATE_IM),
            )

            host.setNotificationTone(BackgroundNotificationChannel.GROUP_CHAT, Prefs.NOTIFICATION_TONE_SILENT)
            assertEquals(
                "LocalUiSounds notificationToneProvider must reflect silent channel overrides",
                Prefs.NOTIFICATION_TONE_SILENT,
                provider(BackgroundNotificationChannel.GROUP_CHAT),
            )
        } finally {
            host.close()
        }
    }
}
