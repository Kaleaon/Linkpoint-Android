package app.linkpoint.viewer.ui

import android.app.Application
import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.friendPresenceLocalChat
import app.linkpoint.viewer.data.friendPresenceSound
import app.linkpoint.viewer.data.friendPresenceToast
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
    }
}
