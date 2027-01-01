package app.linkpoint.viewer.ui

import android.app.Application
import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.radarAlertYoungAvatarEnabled
import app.linkpoint.viewer.data.radarAlertYoungAvatarMaxDays
import app.linkpoint.viewer.host.ViewerResourceBridge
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
class YoungAvatarAlertSettingsRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun createHost(prefsName: String): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<Application>()
        ViewerResourceBridge.installNamedProviders(
            stringProvider = { name -> app.resources.getIdentifier(name, "string", app.packageName) },
            pluralProvider = { name -> app.resources.getIdentifier(name, "plurals", app.packageName) },
            drawableProvider = { 0 },
            mipmapProvider = { 0 },
        )
        val sp = app.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        return ViewerHost(app, Prefs(sp))
    }

    @Test
    fun notificationsSettingsPanelTogglesYoungAvatarAlertAndPersistsThreshold() {
        val host = createHost("young_avatar_settings_panel_test")
        assertFalse(host.radarAlertYoungAvatarEnabled.value)
        assertFalse(host.prefs.radarAlertYoungAvatarEnabled)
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

        val toggle = composeRule.onNodeWithTag("settings_radar_alert_young_avatar_toggle")
        val _ = toggle.performScrollTo().assertIsDisplayed().assertIsOff()

        // Threshold controls are hidden while young avatar alert is off.
        assertEquals(
            0,
            composeRule.onAllNodesWithTag("settings_radar_alert_young_avatar_threshold_section")
                .fetchSemanticsNodes().size,
        )
        assertEquals(
            0,
            composeRule.onAllNodesWithTag("settings_radar_alert_young_avatar_days_value")
                .fetchSemanticsNodes().size,
        )

        // Enable young avatar alert -> threshold controls appear with default 7d.
        val _ = toggle.performClick()
        composeRule.waitForIdle()

        assertTrue(host.radarAlertYoungAvatarEnabled.value)
        assertTrue(host.prefs.radarAlertYoungAvatarEnabled)
        val _ = toggle.assertIsOn()
        val _ = composeRule.onNodeWithTag("settings_radar_alert_young_avatar_threshold_section")
            .performScrollTo()
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("settings_radar_alert_young_avatar_days_value")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextEquals("7d")

        // Select preset chip 14d.
        val _ = composeRule.onNodeWithTag("settings_radar_alert_young_avatar_preset_14")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()

        assertEquals(14, host.radarAlertYoungAvatarMaxDays.value)
        assertEquals(14, host.prefs.radarAlertYoungAvatarMaxDays)
        val _ = composeRule.onNodeWithTag("settings_radar_alert_young_avatar_days_value")
            .assertTextEquals("14d")

        // Step up to 15d.
        val _ = composeRule.onNodeWithTag("settings_radar_alert_young_avatar_increment")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()

        assertEquals(15, host.radarAlertYoungAvatarMaxDays.value)
        assertEquals(15, host.prefs.radarAlertYoungAvatarMaxDays)
        val _ = composeRule.onNodeWithTag("settings_radar_alert_young_avatar_days_value")
            .assertTextEquals("15d")

        // Step down back to 14d.
        val _ = composeRule.onNodeWithTag("settings_radar_alert_young_avatar_decrement")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()

        assertEquals(14, host.radarAlertYoungAvatarMaxDays.value)
        assertEquals(14, host.prefs.radarAlertYoungAvatarMaxDays)
        val _ = composeRule.onNodeWithTag("settings_radar_alert_young_avatar_days_value")
            .assertTextEquals("14d")

        // Toggle off -> threshold controls hide again and preference persists.
        val _ = toggle.performScrollTo().performClick()
        composeRule.waitForIdle()

        assertFalse(host.radarAlertYoungAvatarEnabled.value)
        assertFalse(host.prefs.radarAlertYoungAvatarEnabled)
        assertEquals(
            0,
            composeRule.onAllNodesWithTag("settings_radar_alert_young_avatar_threshold_section")
                .fetchSemanticsNodes().size,
        )
    }

    @Test
    fun youngAvatarThresholdStepperRespectsMinAndMaxBounds() {
        val host = createHost("young_avatar_settings_bounds_test")
        host.setRadarAlertYoungAvatarEnabled(true)
        host.setRadarAlertYoungAvatarMaxDays(Prefs.MIN_RADAR_ALERT_YOUNG_AVATAR_MAX_DAYS)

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

        val decrement = composeRule.onNodeWithTag("settings_radar_alert_young_avatar_decrement")
        val increment = composeRule.onNodeWithTag("settings_radar_alert_young_avatar_increment")
        val valueNode = composeRule.onNodeWithTag("settings_radar_alert_young_avatar_days_value")

        val _ = decrement.performScrollTo().assertIsDisplayed().assertIsNotEnabled()
        val _ = increment.performScrollTo().assertIsDisplayed().assertIsEnabled()
        val _ = valueNode.assertTextEquals("${Prefs.MIN_RADAR_ALERT_YOUNG_AVATAR_MAX_DAYS}d")

        host.setRadarAlertYoungAvatarMaxDays(Prefs.MAX_RADAR_ALERT_YOUNG_AVATAR_MAX_DAYS)
        composeRule.waitForIdle()

        val _ = decrement.performScrollTo().assertIsEnabled()
        val _ = increment.performScrollTo().assertIsNotEnabled()
        val _ = valueNode.assertTextEquals("${Prefs.MAX_RADAR_ALERT_YOUNG_AVATAR_MAX_DAYS}d")
    }
}
