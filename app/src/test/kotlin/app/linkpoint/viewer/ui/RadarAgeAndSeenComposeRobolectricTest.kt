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
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.radarAlertYoungAvatarEnabled
import app.linkpoint.viewer.data.radarAlertYoungAvatarMaxDays
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.PaletteFamily
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class RadarAgeAndSeenComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun notificationsSettingsPanelControlsYoungAvatarAlertsAndCustomThreshold() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("radar_young_avatar_settings_panel_test", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val host = ViewerHost(app, Prefs(sp))

        assertFalse(host.radarAlertYoungAvatarEnabled.value)
        assertEquals(Prefs.DEFAULT_RADAR_ALERT_YOUNG_AVATAR_MAX_DAYS, host.radarAlertYoungAvatarMaxDays.value)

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
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("settings_radar_alert_age_toggle")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()
        assertTrue(host.radarAlertYoungAvatarEnabled.value)
        assertTrue(host.prefs.radarAlertYoungAvatarEnabled)

        val _ = composeRule.onNodeWithTag("settings_radar_alert_age_threshold_30")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()
        assertEquals(30, host.radarAlertYoungAvatarMaxDays.value)
        assertEquals(30, host.prefs.radarAlertYoungAvatarMaxDays)

        val _ = composeRule.onNodeWithTag("settings_radar_alert_age_threshold_custom")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_radar_alert_age_threshold_custom_input")
            .performScrollTo()
            .performTextClearance()
        composeRule.onNodeWithTag("settings_radar_alert_age_threshold_custom_input")
            .performTextInput("45")
        val _ = composeRule.onNodeWithTag("settings_radar_alert_age_threshold_custom_apply")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        assertEquals(45, host.radarAlertYoungAvatarMaxDays.value)
        assertEquals(45, host.prefs.radarAlertYoungAvatarMaxDays)
    }
}
