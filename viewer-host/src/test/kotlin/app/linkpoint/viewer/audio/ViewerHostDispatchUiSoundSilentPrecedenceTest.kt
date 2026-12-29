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
class ViewerHostDispatchUiSoundSilentPrecedenceTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun dispatchUiSoundSuppressesSilentChannelWithoutCustomUuidAndPlaysWithValidCustomUuid() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("dispatch_silent_prec_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val prefs = Prefs(sp, DeviceTierDefaults.STANDARD)
        val host = ViewerHost(app, prefs)
        try {
            host.onActivityStarted()
            host.setNotificationTone(BackgroundNotificationChannel.PRIVATE_IM, Prefs.NOTIFICATION_TONE_SILENT)
            host.setAudio {
                it.copy(
                    uiSoundsOn = true,
                    imAndGroupSoundsOn = true,
                    mutedUiSoundEffects = emptySet(),
                    customUiSoundUuids = emptyMap(),
                )
            }

            val recorded = mutableListOf<UiSoundEffect>()
            host.uiSoundPolicy.resetCooldowns()
            host.dispatchUiSound(
                effect = UiSoundEffect.IM_RECEIVED,
                play = { playedEffect, _, _, _ ->
                    recorded += playedEffect
                    true
                },
            )
            assertEquals(emptyList<UiSoundEffect>(), recorded)

            val customUuid = UUID.fromString("12345678-1234-4123-8123-123456789abc")
            host.setAudio { it.withCustomSoundUuid(UiSoundEffect.IM_RECEIVED, customUuid) }
            host.uiSoundPolicy.resetCooldowns()
            host.dispatchUiSound(
                effect = UiSoundEffect.IM_RECEIVED,
                play = { playedEffect, _, _, _ ->
                    recorded += playedEffect
                    true
                },
            )
            assertEquals(listOf(UiSoundEffect.IM_RECEIVED), recorded)
        } finally {
            host.close()
        }
    }
}
