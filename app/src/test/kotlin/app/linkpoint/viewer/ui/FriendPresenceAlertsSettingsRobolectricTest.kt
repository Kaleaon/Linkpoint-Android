package app.linkpoint.viewer.ui

import android.app.Application
import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.BackgroundNotificationChannel
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.audio.UiSoundEffect
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.friendPresenceLocalChat
import app.linkpoint.viewer.data.friendPresenceSound
import app.linkpoint.viewer.data.friendPresenceToast
import app.linkpoint.viewer.data.radarAlertSound
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.PaletteFamily
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class FriendPresenceAlertsSettingsRobolectricTest {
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
    fun notificationsSettingsPanelExposesAndTogglesFriendPresenceAlerts() {
        val host = createHost("friend_presence_settings_panel_test")
        assertTrue(host.friendPresenceToast.value)
        assertFalse(host.friendPresenceLocalChat.value)
        assertTrue(host.friendPresenceSound.value)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    NotificationsSettingsPanel(
                        host = host,
                        presetGroup = PaletteFamily.entries.first(),
                    )
                }
            }
        }

        val heading = composeRule.onNodeWithTag("settings_friend_presence_heading")
        val toastToggle = composeRule.onNodeWithTag("settings_friend_presence_toast_toggle")
        val localChatToggle = composeRule.onNodeWithTag("settings_friend_presence_local_chat_toggle")
        val soundToggle = composeRule.onNodeWithTag("settings_friend_presence_sound_toggle")
        val preview = composeRule.onNodeWithTag("settings_friend_presence_local_chat_preview")

        val _ = heading.performScrollTo().assertIsDisplayed()
        val _ = toastToggle.performScrollTo().assertIsDisplayed().performClick()
        val _ = localChatToggle.performScrollTo().assertIsDisplayed().performClick()
        val _ = soundToggle.performScrollTo().assertIsDisplayed().performClick()
        val _ = preview.performScrollTo().assertIsDisplayed()
        composeRule.waitForIdle()

        assertFalse(host.friendPresenceToast.value)
        assertFalse(host.prefs.friendPresenceToast)
        assertTrue(host.friendPresenceLocalChat.value)
        assertTrue(host.prefs.friendPresenceLocalChat)
        assertFalse(host.friendPresenceSound.value)
        assertFalse(host.prefs.friendPresenceSound)
    }

    @Test
    fun notificationAlertsAndTonesPanelExposesAndTogglesFriendPresenceAlerts() {
        val host = createHost("friend_presence_sound_panel_test")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    NotificationAlertsAndTonesPanel(host = host)
                }
            }
        }

        val heading = composeRule.onNodeWithTag("sound_notif_friend_presence_heading")
        val toastToggle = composeRule.onNodeWithTag("sound_notif_friend_presence_toast_toggle")
        val localChatToggle = composeRule.onNodeWithTag("sound_notif_friend_presence_local_chat_toggle")
        val soundToggle = composeRule.onNodeWithTag("sound_notif_friend_presence_sound_toggle")
        val preview = composeRule.onNodeWithTag("sound_notif_friend_presence_local_chat_preview")

        val _ = heading.performScrollTo().assertIsDisplayed()
        val _ = toastToggle.performScrollTo().assertIsDisplayed().performClick()
        val _ = localChatToggle.performScrollTo().assertIsDisplayed().performClick()
        val _ = soundToggle.performScrollTo().assertIsDisplayed().performClick()
        val _ = preview.performScrollTo().assertIsDisplayed()
        composeRule.waitForIdle()

        assertFalse(host.friendPresenceToast.value)
        assertTrue(host.friendPresenceLocalChat.value)
        assertFalse(host.friendPresenceSound.value)
        assertTrue(UiSoundEffect.FRIEND_ONLINE in host.audioSettings.value.mutedUiSoundEffects)
        assertTrue(UiSoundEffect.FRIEND_OFFLINE in host.audioSettings.value.mutedUiSoundEffects)
    }

    @Test
    fun radarAndFriendChimesStaySynchronizedWithUiSoundsAndShowSuppressionHints() {
        val host = createHost("unified_chimes_sync_test")
        var mode by mutableStateOf("notifications")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                when (mode) {
                    "notifications" -> Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                        NotificationsSettingsPanel(
                            host = host,
                            presetGroup = PaletteFamily.entries.first(),
                        )
                    }

                    "ui_sounds" -> SoundScreen(host = host)

                    "radar_sheet" -> {
                        val audioSettings by host.audioSettings.collectAsStateWithLifecycle()
                        val toneUris by host.notificationToneUris.collectAsStateWithLifecycle()
                        val radarState = app.linkpoint.viewer.audio.UiSoundRowEffectiveState.resolve(
                            effect = UiSoundEffect.RADAR_ALERT,
                            settings = audioSettings,
                            notificationToneUris = toneUris,
                        )
                        RadarPresenceAlertsBottomSheet(
                            chatRangeEnabled = host.radarAlertChatRange.collectAsStateWithLifecycle().value,
                            onChatRangeChange = host::setRadarAlertChatRange,
                            drawDistanceEnabled = host.radarAlertDrawDistance.collectAsStateWithLifecycle().value,
                            onDrawDistanceChange = host::setRadarAlertDrawDistance,
                            regionEnabled = host.radarAlertRegion.collectAsStateWithLifecycle().value,
                            onRegionChange = host::setRadarAlertRegion,
                            localChatEnabled = host.radarAlertLocalChat.collectAsStateWithLifecycle().value,
                            onLocalChatChange = host::setRadarAlertLocalChat,
                            toastEnabled = host.radarAlertToast.collectAsStateWithLifecycle().value,
                            onToastChange = host::setRadarAlertToast,
                            soundEnabled = radarState.perEventEnabled,
                            onSoundChange = host::setRadarAlertSound,
                            backgroundEnabled = host.notifyRadarAlerts.collectAsStateWithLifecycle().value,
                            onBackgroundChange = host::setNotifyRadarAlerts,
                            onDismiss = {},
                            soundSummary = when (radarState.source) {
                                app.linkpoint.viewer.audio.UiSoundEffectiveSource.PARENT_MUTED -> "Muted by category"
                                app.linkpoint.viewer.audio.UiSoundEffectiveSource.SILENT_NOTIFICATION_TONE -> "Silent notification tone"
                                else -> null
                            },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Toggle radar Foreground chime OFF in NotificationsSettingsPanel -> mutes RADAR_ALERT, keeps ALERT on.
        val _ = composeRule.onNodeWithTag("settings_radar_alert_sound_toggle")
            .performScrollTo()
            .assertIsOn()
            .performClick()
        composeRule.waitForIdle()

        assertTrue(UiSoundEffect.RADAR_ALERT in host.audioSettings.value.mutedUiSoundEffects)
        assertFalse(UiSoundEffect.ALERT in host.audioSettings.value.mutedUiSoundEffects)
        assertFalse(host.radarAlertSound.value)
        assertFalse(host.prefs.radarAlertSound)

        // Switch to UI Sounds tab -> RADAR_ALERT is off and preview disabled, ALERT remains on and previewable.
        mode = "ui_sounds"
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("sound_screen_tab_ui_sounds").performClick()
        composeRule.waitForIdle()
        val list = composeRule.onNodeWithTag("sound_ui_sounds_list")
        val _ = list.performScrollToNode(hasTestTag("sound_ui_event_card_radar_alert"))
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("sound_ui_event_switch_radar_alert").assertIsOff()
        val _ = composeRule.onNodeWithTag("sound_ui_event_preview_radar_alert").assertIsNotEnabled()
        val _ = list.performScrollToNode(hasTestTag("sound_ui_event_card_alert"))
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("sound_ui_event_switch_alert").assertIsOn()
        val _ = composeRule.onNodeWithTag("sound_ui_event_preview_alert").assertIsEnabled()

        // Re-enable RADAR_ALERT in UI Sounds, mute both FRIEND_ONLINE and FRIEND_OFFLINE in UI Sounds.
        val _ = list.performScrollToNode(hasTestTag("sound_ui_event_card_radar_alert"))
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("sound_ui_event_switch_radar_alert").performClick()
        val _ = list.performScrollToNode(hasTestTag("sound_ui_event_card_friend_online"))
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("sound_ui_event_switch_friend_online").performClick()
        val _ = list.performScrollToNode(hasTestTag("sound_ui_event_card_friend_offline"))
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("sound_ui_event_switch_friend_offline").performClick()
        composeRule.waitForIdle()

        assertTrue(host.audioSettings.value.radarAlertSoundOn)
        assertFalse(host.audioSettings.value.friendPresenceSoundOn)

        // Back in NotificationsSettingsPanel: radar chime is ON, friend presence chime is OFF.
        mode = "notifications"
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("settings_radar_alert_sound_toggle").performScrollTo().assertIsOn()
        val _ = composeRule.onNodeWithTag("settings_friend_presence_sound_toggle").performScrollTo().assertIsOff()

        // Setting RADAR_ALERTS notification tone to Silent shows suppression hint on radar chime.
        host.setNotificationTone(BackgroundNotificationChannel.RADAR_ALERTS, Prefs.NOTIFICATION_TONE_SILENT)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithText("Silent notification tone").performScrollTo().assertIsDisplayed()

        // RadarPresenceAlertsBottomSheet also reflects the same suppression hint and switch state.
        mode = "radar_sheet"
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("radar_alert_sound_switch").performScrollTo().assertIsOn()
        val _ = composeRule.onNodeWithText("Silent notification tone").performScrollTo().assertIsDisplayed()

        // Disabling worldEventSoundsOn shows parent-muted suppression hint.
        host.setAudio { it.copy(worldEventSoundsOn = false) }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithText("Muted by category").performScrollTo().assertIsDisplayed()

        mode = "notifications"
        composeRule.waitForIdle()
        val _ = composeRule.onAllNodes(hasText("Muted by category"))[0].performScrollTo().assertIsDisplayed()
    }
}
