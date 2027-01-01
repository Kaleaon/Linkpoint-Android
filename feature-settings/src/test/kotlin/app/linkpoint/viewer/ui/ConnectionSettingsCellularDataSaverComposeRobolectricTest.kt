package app.linkpoint.viewer.ui

import android.app.Application
import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.maxTextureDimension
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.net.CellularDataSaverPreset
import app.linkpoint.viewer.net.MeteredTrafficSubsystem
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
import java.util.Locale
import app.linkpoint.feature.settings.R as FeatureSettingsR

@RunWith(RobolectricTestRunner::class)
class ConnectionSettingsCellularDataSaverComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun connectionSettingsPanelExposesUltraPresetBreakdownForecastHourlyTargetAndThermalToggle() {
        val previousLocale = Locale.getDefault()
        val app = ApplicationProvider.getApplicationContext<Application>()
        ViewerResourceBridge.installNamedProviders(
            stringProvider = { name ->
                val id = app.resources.getIdentifier(name, "string", app.packageName)
                if (id != 0) id else FeatureSettingsR.string.settings_cellular_data_saver_title
            },
            pluralProvider = { 0 },
            drawableProvider = { 0 },
            mipmapProvider = { 0 },
        )
        val sp = app.getSharedPreferences("cellular_data_saver_ui_test", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val host = ViewerHost(app, Prefs(sp, DeviceTierDefaults.STANDARD))
        try {
            Locale.setDefault(Locale.US)
            val savedWifiTextureCap = 1024
            host.setMaxTextureDimension(savedWifiTextureCap)
            host.setCellularDataSaverPreset(CellularDataSaverPreset.BALANCED)
            host.setCellularHourlyDataBudgetMb(0)
            host.setCellularThermalCoordinationEnabled(false)

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                        CellularDataSaverSettingsPanel(
                            host = host,
                            presetGroup = PaletteFamily.entries.first(),
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            // Selecting ULTRA updates cellular preset without overwriting saved Wi-Fi texture dimension.
            val _ = composeRule.onNodeWithTag("settings_cellular_preset_ultra")
                .performScrollTo()
                .performClick()
            composeRule.waitForIdle()
            assertEquals(CellularDataSaverPreset.ULTRA, host.cellularDataSaverPreset.value)
            assertEquals(savedWifiTextureCap, host.prefs.maxTextureDimension)

            // Unmeasured hourly forecast shows honest "—" placeholder.
            val _ = composeRule.onNodeWithTag("settings_cellular_hourly_forecast")
                .performScrollTo()
                .assertIsDisplayed()
                .assertTextContains("—", substring = true)

            // All 8 per-subsystem breakdown items are rendered.
            for (subsystem in MeteredTrafficSubsystem.entries) {
                val _ = composeRule.onNodeWithTag("settings_cellular_breakdown_${subsystem.key}")
                    .performScrollTo()
                    .assertIsDisplayed()
            }

            // Hourly MB target chip updates host state.
            val _ = composeRule.onNodeWithTag("settings_cellular_hourly_budget_100")
                .performScrollTo()
                .performClick()
            composeRule.waitForIdle()
            assertEquals(100, host.cellularHourlyDataBudgetMb.value)

            // Thermal-linked preset step-down toggle is opt-in and updates host state.
            assertFalse(host.cellularThermalCoordinationEnabled.value)
            val _ = composeRule.onNodeWithTag("settings_cellular_thermal_coordination_toggle")
                .performScrollTo()
                .performClick()
            composeRule.waitForIdle()
            assertTrue(host.cellularThermalCoordinationEnabled.value)
        } finally {
            Locale.setDefault(previousLocale)
        }
    }
}
