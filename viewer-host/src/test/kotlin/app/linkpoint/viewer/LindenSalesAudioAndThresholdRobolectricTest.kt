package app.linkpoint.viewer

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.audio.UiSoundCooldownBucket
import app.linkpoint.viewer.audio.UiSoundEffect
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.lindenSalesMinThreshold
import app.linkpoint.viewer.data.uiSoundMoneyThreshold
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.LooperMode
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@LooperMode(LooperMode.Mode.INSTRUMENTATION_TEST)
class LindenSalesAudioAndThresholdRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val createdHosts = mutableListOf<ViewerHost>()

    @After
    fun tearDownHosts() {
        for (host in createdHosts) {
            host.close()
        }
        createdHosts.clear()
    }

    private fun createHost(
        name: String,
        seedPrefs: (SharedPreferences) -> Unit = {},
    ): Triple<ViewerHost, Prefs, SharedPreferences> {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("linden_sales_${name}_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        seedPrefs(sp)
        val prefs = Prefs(sp, DeviceTierDefaults.STANDARD)
        val host = ViewerHost(app, prefs).also { createdHosts += it }
        return Triple(host, prefs, sp)
    }

    @Test
    fun dispatchUiSoundHonorsLindenSalesSilentToneForMoneyIncreaseWithoutAffectingMoneyDecrease() {
        val (host, _, _) = createHost("dispatch_silent")
        host.setAudio { it.copy(uiSoundsOn = true, inventoryAndCommerceSoundsOn = true, mutedUiSoundEffects = emptySet()) }
        host.notificationToneUris.value = host.notificationToneUris.value + (
            BackgroundNotificationChannel.LINDEN_SALES to Prefs.NOTIFICATION_TONE_SILENT
            )

        val dispatched = mutableListOf<Pair<UiSoundEffect, BackgroundNotificationChannel?>>()

        // Explicit LINDEN_SALES channel is suppressed when Silent.
        host.dispatchUiSound(
            effect = UiSoundEffect.MONEY_INCREASE,
            channel = BackgroundNotificationChannel.LINDEN_SALES,
            cooldownBucket = UiSoundCooldownBucket.INVENTORY_AND_COMMERCE,
            allowWhenBubbleOnly = true,
            play = { effect, ch, _, _ ->
                dispatched += effect to ch
                true
            },
        )

        // Null channel resolves effectiveChannel = LINDEN_SALES via LocalUiSounds.notificationChannelFor and is suppressed.
        host.dispatchUiSound(
            effect = UiSoundEffect.MONEY_INCREASE,
            channel = null,
            cooldownBucket = UiSoundCooldownBucket.INVENTORY_AND_COMMERCE,
            allowWhenBubbleOnly = true,
            play = { effect, ch, _, _ ->
                dispatched += effect to ch
                true
            },
        )
        assertTrue(dispatched.isEmpty())

        // Outgoing MONEY_DECREASE is not suppressed by LINDEN_SALES Silent.
        host.dispatchUiSound(
            effect = UiSoundEffect.MONEY_DECREASE,
            channel = null,
            cooldownBucket = UiSoundCooldownBucket.INVENTORY_AND_COMMERCE,
            allowWhenBubbleOnly = true,
            play = { effect, ch, _, _ ->
                dispatched += effect to ch
                true
            },
        )
        assertEquals(listOf(UiSoundEffect.MONEY_DECREASE to null), dispatched)

        // Switching LINDEN_SALES to a custom Android tone allows MONEY_INCREASE to dispatch.
        val (customHost, _, _) = createHost("dispatch_custom")
        customHost.setAudio { it.copy(uiSoundsOn = true, inventoryAndCommerceSoundsOn = true, mutedUiSoundEffects = emptySet()) }
        customHost.notificationToneUris.value = customHost.notificationToneUris.value + (
            BackgroundNotificationChannel.LINDEN_SALES to "content://media/internal/audio/media/77"
            )
        customHost.dispatchUiSound(
            effect = UiSoundEffect.MONEY_INCREASE,
            channel = BackgroundNotificationChannel.LINDEN_SALES,
            cooldownBucket = UiSoundCooldownBucket.INVENTORY_AND_COMMERCE,
            allowWhenBubbleOnly = true,
            play = { effect, ch, _, _ ->
                dispatched += effect to ch
                true
            },
        )
        assertEquals(
            listOf(
                UiSoundEffect.MONEY_DECREASE to null,
                UiSoundEffect.MONEY_INCREASE to BackgroundNotificationChannel.LINDEN_SALES,
            ),
            dispatched,
        )
    }

    @Test
    fun thresholdUpdatesSynchronizeAcrossAudioSettingsLindenSalesAndPrefs() {
        val (host, prefs, _) = createHost("threshold_sync")

        host.setLindenSalesMinThreshold(100)
        assertEquals(100, host.lindenSalesMinThreshold.value)
        assertEquals(100, host.audioSettings.value.moneyChangeSoundThreshold)
        assertEquals(100, prefs.lindenSalesMinThreshold)
        assertEquals(100, prefs.uiSoundMoneyThreshold)

        host.setAudio { it.withMoneyChangeSoundThreshold(25) }
        assertEquals(25, host.audioSettings.value.moneyChangeSoundThreshold)
        assertEquals(25, host.lindenSalesMinThreshold.value)
        assertEquals(25, prefs.lindenSalesMinThreshold)
        assertEquals(25, prefs.uiSoundMoneyThreshold)
    }

    @Test
    fun startupAndBackupReloadMigrateDivergentLegacyThresholds() {
        val (host, _, sp) = createHost("legacy_migration") { seeded ->
            val _ = seeded.edit()
                .putInt("ui_sound_money_threshold", 10)
                .putInt("linden_sales_min_threshold", 50)
                .commit()
        }

        assertEquals(50, host.lindenSalesMinThreshold.value)
        assertEquals(50, host.audioSettings.value.moneyChangeSoundThreshold)
        assertEquals(50, sp.getInt("ui_sound_money_threshold", -1))
        assertEquals(50, sp.getInt("linden_sales_min_threshold", -1))

        // Simulate restoring a legacy backup JSON containing only ui_sound_money_threshold = 75.
        val _ = sp.edit()
            .remove("linden_sales_min_threshold")
            .putInt("ui_sound_money_threshold", 75)
            .commit()
        host.settingsBackupController.reloadPreferencesFromStore(syncNotificationTones = false)
        assertEquals(75, host.audioSettings.value.moneyChangeSoundThreshold)
        assertEquals(75, host.lindenSalesMinThreshold.value)
        assertEquals(75, sp.getInt("linden_sales_min_threshold", -1))
    }
}
