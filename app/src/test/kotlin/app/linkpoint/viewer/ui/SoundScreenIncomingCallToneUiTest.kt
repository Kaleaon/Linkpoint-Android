package app.linkpoint.viewer.ui

import android.app.Application
import android.content.Context
import android.media.RingtoneManager
import android.provider.Settings
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.ResponsiveLazyColumn
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
class SoundScreenIncomingCallToneUiTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun createHost(prefsName: String): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        return ViewerHost(app, Prefs(sp))
    }

    @Test
    fun incomingVoiceCallRowLaunchesRingtonePickerUpdatesToneLabelAndTargetsActiveChannelSettings() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = createHost("sound_incoming_call_tone_ui_test")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    NotificationAlertsAndTonesPanel(host = host)
                }
            }
        }

        val chooseToneNode = composeRule.onNodeWithTag("sound_notif_voice_incoming_call_choose_tone")
        val previewNode = composeRule.onNodeWithTag("sound_notif_voice_incoming_call_preview")
        val osSettingsNode = composeRule.onNodeWithTag("sound_notif_voice_incoming_call_os_settings")
        val switchNode = composeRule.onNodeWithTag("sound_notif_voice_incoming_call_switch")

        val _ = switchNode.performScrollTo()
        val _ = switchNode.assertIsDisplayed()
        val _ = switchNode.assertTextContains("System Default", substring = true)
        val _ = chooseToneNode.performScrollTo()
        val _ = chooseToneNode.assertIsDisplayed()
        val _ = previewNode.assertIsEnabled()

        // Clicking Choose Tone launches ACTION_RINGTONE_PICKER configured for TYPE_RINGTONE.
        val _ = chooseToneNode.performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            Shadows.shadowOf(app).peekNextStartedActivity() != null
        }
        val pickerIntent = Shadows.shadowOf(app).nextStartedActivity
        assertNotNull("Expected ringtone picker intent", pickerIntent)
        assertEquals(RingtoneManager.ACTION_RINGTONE_PICKER, pickerIntent.action)
        assertEquals(
            RingtoneManager.TYPE_RINGTONE,
            pickerIntent.getIntExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, -1),
        )

        // Switching the incoming call ringtone to Silent updates the label and disables preview.
        composeRule.runOnUiThread {
            host.setIncomingVoiceCallRingtone(Prefs.NOTIFICATION_TONE_SILENT)
        }
        runBlocking { host.awaitPendingToneRotations() }
        composeRule.waitForIdle()
        val _ = switchNode.assertTextContains("Silent", substring = true)
        val _ = previewNode.assertIsNotEnabled()

        // Clicking OS Channel Settings targets the rotated active channel revision (v3).
        val _ = osSettingsNode.performScrollTo()
        val _ = osSettingsNode.performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            Shadows.shadowOf(app).peekNextStartedActivity() != null
        }
        val channelSettingsIntent = Shadows.shadowOf(app).nextStartedActivity
        assertNotNull("Expected OS channel settings intent", channelSettingsIntent)
        assertEquals(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS, channelSettingsIntent.action)
        assertEquals("voice_incoming_call_v3", channelSettingsIntent.getStringExtra(Settings.EXTRA_CHANNEL_ID))
    }

    @Test
    fun missedVoiceCallRowLaunchesNotificationPickerUpdatesToneLabelAndTargetsActiveChannelSettings() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = createHost("sound_missed_call_tone_ui_test")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    NotificationAlertsAndTonesPanel(host = host)
                }
            }
        }

        val chooseToneNode = composeRule.onNodeWithTag("sound_notif_voice_missed_call_choose_tone")
        val previewNode = composeRule.onNodeWithTag("sound_notif_voice_missed_call_preview")
        val osSettingsNode = composeRule.onNodeWithTag("sound_notif_voice_missed_call_os_settings")
        val switchNode = composeRule.onNodeWithTag("sound_notif_voice_missed_call_switch")

        val _ = switchNode.performScrollTo()
        val _ = switchNode.assertIsDisplayed()
        val _ = switchNode.assertTextContains("System Default", substring = true)
        val _ = chooseToneNode.performScrollTo()
        val _ = chooseToneNode.assertIsDisplayed()
        val _ = previewNode.assertIsEnabled()

        // Clicking Choose Tone launches ACTION_RINGTONE_PICKER configured for TYPE_NOTIFICATION.
        val _ = chooseToneNode.performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            Shadows.shadowOf(app).peekNextStartedActivity() != null
        }
        val pickerIntent = Shadows.shadowOf(app).nextStartedActivity
        assertNotNull("Expected notification tone picker intent", pickerIntent)
        assertEquals(RingtoneManager.ACTION_RINGTONE_PICKER, pickerIntent.action)
        assertEquals(
            RingtoneManager.TYPE_NOTIFICATION,
            pickerIntent.getIntExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, -1),
        )

        // Switching the missed call tone to Silent updates the label and disables preview.
        composeRule.runOnUiThread {
            host.setMissedVoiceCallTone(Prefs.NOTIFICATION_TONE_SILENT)
        }
        runBlocking { host.awaitPendingToneRotations() }
        composeRule.waitForIdle()
        val _ = switchNode.assertTextContains("Silent", substring = true)
        val _ = previewNode.assertIsNotEnabled()

        // Clicking OS Channel Settings targets the rotated active channel revision (v2).
        val _ = osSettingsNode.performScrollTo()
        val _ = osSettingsNode.performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            Shadows.shadowOf(app).peekNextStartedActivity() != null
        }
        val channelSettingsIntent = Shadows.shadowOf(app).nextStartedActivity
        assertNotNull("Expected OS channel settings intent", channelSettingsIntent)
        assertEquals(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS, channelSettingsIntent.action)
        assertEquals("voice_missed_call_v2", channelSettingsIntent.getStringExtra(Settings.EXTRA_CHANNEL_ID))
    }

    @Test
    fun appUpdatesRowLaunchesNotificationPickerUpdatesToneLabelAndTargetsActiveChannelSettings() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = createHost("sound_app_updates_tone_ui_test")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    NotificationAlertsAndTonesPanel(host = host)
                }
            }
        }

        val chooseToneNode = composeRule.onNodeWithTag("sound_notif_app_updates_choose_tone")
        val previewNode = composeRule.onNodeWithTag("sound_notif_app_updates_preview")
        val osSettingsNode = composeRule.onNodeWithTag("sound_notif_app_updates_os_settings")
        val switchNode = composeRule.onNodeWithTag("sound_notif_app_updates_switch")

        val _ = switchNode.performScrollTo()
        val _ = switchNode.assertIsDisplayed()
        val _ = switchNode.assertTextContains("System Default", substring = true)
        val _ = chooseToneNode.performScrollTo()
        val _ = chooseToneNode.assertIsDisplayed()
        val _ = previewNode.assertIsEnabled()

        // Clicking Choose Tone launches ACTION_RINGTONE_PICKER configured for TYPE_NOTIFICATION.
        val _ = chooseToneNode.performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            Shadows.shadowOf(app).peekNextStartedActivity() != null
        }
        val pickerIntent = Shadows.shadowOf(app).nextStartedActivity
        assertNotNull("Expected notification tone picker intent", pickerIntent)
        assertEquals(RingtoneManager.ACTION_RINGTONE_PICKER, pickerIntent.action)
        assertEquals(
            RingtoneManager.TYPE_NOTIFICATION,
            pickerIntent.getIntExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, -1),
        )

        // Switching the app updates tone to Silent updates the label and disables preview.
        composeRule.runOnUiThread {
            host.setAppUpdatesTone(Prefs.NOTIFICATION_TONE_SILENT)
        }
        runBlocking { host.awaitPendingToneRotations() }
        composeRule.waitForIdle()
        val _ = switchNode.assertTextContains("Silent", substring = true)
        val _ = previewNode.assertIsNotEnabled()

        // Clicking OS Channel Settings targets the rotated active channel revision (v2).
        val _ = osSettingsNode.performScrollTo()
        val _ = osSettingsNode.performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            Shadows.shadowOf(app).peekNextStartedActivity() != null
        }
        val channelSettingsIntent = Shadows.shadowOf(app).nextStartedActivity
        assertNotNull("Expected OS channel settings intent", channelSettingsIntent)
        assertEquals(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS, channelSettingsIntent.action)
        assertEquals("app_updates_v2", channelSettingsIntent.getStringExtra(Settings.EXTRA_CHANNEL_ID))
    }

    private fun assertActionRowsFitInPanel(
        prefsName: String,
        maxPanelWidthDp: Float,
        requireWrap: Boolean,
    ) {
        val host = createHost(prefsName)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                ResponsiveLazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    maxWidth = 760.dp,
                    contentPadding = PaddingValues(16.dp),
                ) {
                    item(key = SOUND_NOTIFICATIONS_PANEL_KEY) {
                        NotificationAlertsAndTonesPanel(host = host)
                    }
                }
            }
        }

        val panelBounds = composeRule.onNodeWithTag(SOUND_NOTIFICATIONS_PANEL_KEY).getUnclippedBoundsInRoot()
        assertTrue(
            "Expected panel width <= $maxPanelWidthDp.dp with 16dp horizontal padding, was ${panelBounds.width}",
            panelBounds.width <= maxPanelWidthDp.dp + 0.5.dp,
        )

        val sampledChannels = listOf(
            "private_im",
            Prefs.INCOMING_VOICE_CALL_TONE_CHANNEL_ID,
        )
        for (channelId in sampledChannels) {
            val chooseToneNode = composeRule.onNodeWithTag("sound_notif_${channelId}_choose_tone")
            val previewNode = composeRule.onNodeWithTag("sound_notif_${channelId}_preview")
            val osSettingsNode = composeRule.onNodeWithTag("sound_notif_${channelId}_os_settings")

            val _ = chooseToneNode.performScrollTo()
            val _ = chooseToneNode.assertIsDisplayed().assertIsEnabled().assertHasClickAction()
            val _ = previewNode.performScrollTo()
            val _ = previewNode.assertIsDisplayed().assertIsEnabled().assertHasClickAction()
            val _ = osSettingsNode.performScrollTo()
            val _ = osSettingsNode.assertIsDisplayed().assertIsEnabled().assertHasClickAction()

            val chooseBounds = chooseToneNode.getUnclippedBoundsInRoot()
            val previewBounds = previewNode.getUnclippedBoundsInRoot()
            val osSettingsBounds = osSettingsNode.getUnclippedBoundsInRoot()

            for ((label, bounds) in listOf(
                "choose_tone" to chooseBounds,
                "preview" to previewBounds,
                "os_settings" to osSettingsBounds,
            )) {
                assertTrue(
                    "$channelId $label left (${bounds.left}) clipped outside panel left (${panelBounds.left})",
                    bounds.left >= panelBounds.left - 0.5.dp,
                )
                assertTrue(
                    "$channelId $label right (${bounds.right}) clipped past panel right (${panelBounds.right})",
                    bounds.right <= panelBounds.right + 0.5.dp,
                )
                assertTrue(
                    "$channelId $label height (${bounds.height}) must meet 48dp minimum touch target",
                    bounds.height >= 48.dp,
                )
            }

            if (requireWrap) {
                assertTrue(
                    "$channelId os_settings (top=${osSettingsBounds.top}, bounds=$osSettingsBounds) should wrap below choose_tone (bottom=${chooseBounds.bottom}, bounds=$chooseBounds, preview=$previewBounds, panel=$panelBounds)",
                    osSettingsBounds.top >= chooseBounds.bottom - 0.5.dp,
                )
            } else if (osSettingsBounds.top < chooseBounds.bottom - 0.5.dp) {
                // When all three buttons fit on one line, ThemedFlowActionRow spaces them by 8.dp
                // without a weighted Spacer pushing OS Settings to the far right edge.
                assertTrue(
                    "$channelId os_settings (left=${osSettingsBounds.left}) should follow preview (right=${previewBounds.right}) with flow spacing instead of Spacer(weight(1f))",
                    osSettingsBounds.left <= previewBounds.right + 16.dp,
                )
            }
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compact360dpNotificationChannelActionButtonsFitInsidePanelBoundsWithoutClipping() {
        assertActionRowsFitInPanel(
            prefsName = "sound_notif_compact_360dp_ui_test",
            maxPanelWidthDp = 328f,
            requireWrap = false,
        )
    }

    @Test
    fun narrowNotificationChannelActionButtonsWrapOntoSecondLineInsidePanelBounds() {
        RuntimeEnvironment.setQualifiers("w220dp-h800dp")
        assertActionRowsFitInPanel(
            prefsName = "sound_notif_narrow_wrap_ui_test",
            maxPanelWidthDp = 188f,
            requireWrap = true,
        )
    }

    @Test
    fun scopedSoundScreenAudioEffectsStopsUiSoundsOnPauseAndDispose() {
        val host = createHost("sound_screen_ui_sounds_lifecycle_test")
        lateinit var registry: LifecycleRegistry
        val owner = object : LifecycleOwner {
            override val lifecycle: Lifecycle
                get() = registry
        }
        registry = LifecycleRegistry(owner)
        composeRule.runOnUiThread {
            registry.currentState = Lifecycle.State.RESUMED
        }

        var showEffects by mutableStateOf(true)
        composeRule.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                if (showEffects) {
                    ScopedSoundScreenAudioEffects(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        // Active UI chime lease is cleared when SoundScreen receives ON_PAUSE.
        val pauseLease = host.audioFocusCoordinator.acquireUiChimeLease()
        assertNotNull("Expected active UI chime lease before ON_PAUSE", pauseLease)
        assertTrue(host.audioFocusCoordinator.isUiChimeFocusHeld)

        composeRule.runOnUiThread {
            registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
        }
        composeRule.waitForIdle()
        // Compose idleness does not drain the serialized audio IPC worker.
        runBlocking { withTimeout(5_000L) { host.uiSounds.awaitQueuedAudioWork() } }
        assertFalse(host.audioFocusCoordinator.isUiChimeFocusHeld)
        assertEquals(0, host.audioFocusCoordinator.activeUiChimeLeases)
        host.audioFocusCoordinator.releaseUiChimeLease(pauseLease!!)

        // Active UI chime lease is cleared when SoundScreen leaves composition (onDispose).
        composeRule.runOnUiThread {
            registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }
        val disposeLease = host.audioFocusCoordinator.acquireUiChimeLease()
        assertNotNull("Expected active UI chime lease before onDispose", disposeLease)
        assertTrue(host.audioFocusCoordinator.isUiChimeFocusHeld)

        composeRule.runOnUiThread {
            showEffects = false
        }
        composeRule.waitForIdle()
        // Compose idleness does not drain the serialized audio IPC worker.
        runBlocking { withTimeout(5_000L) { host.uiSounds.awaitQueuedAudioWork() } }
        assertFalse(host.audioFocusCoordinator.isUiChimeFocusHeld)
        assertEquals(0, host.audioFocusCoordinator.activeUiChimeLeases)
        host.audioFocusCoordinator.releaseUiChimeLease(disposeLease!!)
    }
}
