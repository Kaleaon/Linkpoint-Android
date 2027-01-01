package app.linkpoint.viewer.ui

import android.app.Application
import android.content.Context
import android.os.PowerManager
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onChild
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.diagnostics.ThermalGovernorTelemetry
import app.linkpoint.core.env.WeatherPreset
import app.linkpoint.core.env.WeatherSettings
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.world.DevicePowerDisplayMonitor
import app.linkpoint.viewer.world.RenderBackendStatus
import app.linkpoint.viewer.world.RenderEngineBackend
import app.linkpoint.viewer.world.WorldStats
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import java.util.UUID

/**
 * Behavioral Compose Robolectric tests verifying that [PhototoolsDrawer] adopts
 * [rememberGraphicsRuntimePolicyState] for weather gating, constrained-tier drop-cap notices,
 * RLVa independence, and Adaptive Frame Governor / OS Power Save badge parity.
 */
@RunWith(RobolectricTestRunner::class)
class PhototoolsWeatherRuntimePolicyComposeTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val createdHosts = mutableListOf<ViewerHost>()

    @After
    fun tearDownHosts() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val powerManager = app.getSystemService(PowerManager::class.java)
        if (powerManager != null) {
            Shadows.shadowOf(powerManager).setIsPowerSaveMode(false)
        }
        for (host in createdHosts) {
            host.displayPowerMonitor.setThermalOverrideForTesting(null)
            host.close()
        }
        createdHosts.clear()
    }

    private fun createHost(tier: DeviceTier = DeviceTier.STANDARD): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("phototools_weather_policy_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        return ViewerHost(app, Prefs(sp, DeviceTierDefaults.forTier(tier))).also { host ->
            host._deviceTier.value = tier
            host.renderBackendStatus.value = RenderBackendStatus(
                requestedBackend = RenderEngineBackend.FILAMENT,
                activeBackend = RenderEngineBackend.FILAMENT,
                detectedGlesMajor = 3,
                detectedGlesMinor = 2,
            )
            createdHosts += host
        }
    }

    private fun statsWithGovernorTier(budgetTier: String): WorldStats = WorldStats(
        thermalGovernor = ThermalGovernorTelemetry(
            budgetTier = budgetTier,
            emaFrameTimeMs = 20.0f,
            targetFrameTimeMs = 16.67f,
            thermalPressure = "NONE",
            thermalHeadroom = null,
            thermalHeadroomTier = "NORMAL",
            effectiveBatterySaver = false,
            androidGameMode = "STANDARD",
            preferPowerEfficiency = false,
            gpuOverloaded = false,
        ),
    )

    @Test
    fun batterySaverAndThermalThrottlingGateWeatherControlsAndRestoreSavedPreset() {
        val host = createHost(DeviceTier.STANDARD)
        val savedWeather = WeatherSettings(
            preset = WeatherPreset.THUNDERSTORM,
            intensity = 0.8f,
            windSpeed = 0.6f,
            lightningFrequency = 0.7f,
            shelterCullingEnabled = true,
        )
        host.auroraWeather.updateWeatherSettings(savedWeather)
        host.setBatterySaverEnabled(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                PhototoolsDrawer(
                    host = host,
                    cameraRig = null,
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("phototools_tab_environment").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("phototools_accordion_env_weather").performScrollTo().performClick()
        composeRule.waitForIdle()

        // Battery Saver shows policy badge + notice and disables all weather controls without mutating saved settings.
        val _ = composeRule.onNodeWithTag("phototools_weather_capability_badge", useUnmergedTree = true)
            .assertIsDisplayed()
            .onChild()
            .assertTextContains("Battery Saver", substring = true)
        val _ = composeRule.onNodeWithTag("phototools_weather_cap_notice")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("Battery Saver", substring = true)

        val weatherControlTags = listOf(
            "phototools_weather_clear",
            "phototools_weather_thunderstorm",
            "phototools_weather_intensity",
            "phototools_weather_wind",
            "phototools_weather_lightning",
            "phototools_weather_shelter",
        )
        for (tag in weatherControlTags) {
            val _ = composeRule.onNodeWithTag(tag).performScrollTo().assertIsNotEnabled()
        }
        assertEquals(savedWeather, host.weatherSettings.value)

        // Switching from Battery Saver to thermal throttling keeps weather disabled with the Thermal badge & notice.
        composeRule.runOnIdle {
            host.setBatterySaverEnabled(false)
            host.displayPowerMonitor.setThermalOverrideForTesting(
                DevicePowerDisplayMonitor.ThermalSensorOverride(thermalThrottling = true),
            )
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("phototools_accordion_env_weather").performScrollTo()
        val _ = composeRule.onNodeWithTag("phototools_weather_capability_badge", useUnmergedTree = true)
            .onChild()
            .assertTextContains("Thermal", substring = true)
        val _ = composeRule.onNodeWithTag("phototools_weather_cap_notice")
            .performScrollTo()
            .assertTextContains("Thermal protection", substring = true)
        for (tag in weatherControlTags) {
            val _ = composeRule.onNodeWithTag(tag).performScrollTo().assertIsNotEnabled()
        }
        assertEquals(savedWeather, host.weatherSettings.value)

        // Clearing thermal throttling restores interactivity and preserves the user's saved preset.
        composeRule.runOnIdle {
            host.displayPowerMonitor.setThermalOverrideForTesting(null)
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("phototools_weather_capability_badge", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("phototools_weather_cap_notice").assertDoesNotExist()
        for (tag in weatherControlTags) {
            val _ = composeRule.onNodeWithTag(tag).performScrollTo().assertIsEnabled()
        }
        assertEquals(savedWeather, host.weatherSettings.value)
    }

    @Test
    fun osPowerSaveModeGatesPhototoolsWeatherWithOsPowerSaverBadge() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val powerManager = app.getSystemService(PowerManager::class.java)!!
        Shadows.shadowOf(powerManager).setIsPowerSaveMode(true)
        val host = createHost(DeviceTier.STANDARD)
        host.setBatterySaverEnabled(false)
        host.auroraWeather.setWeatherPreset(WeatherPreset.LIGHT_RAIN)
        host.displayPowerMonitor.refresh()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                PhototoolsDrawer(
                    host = host,
                    cameraRig = null,
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("phototools_tab_environment").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("phototools_accordion_env_weather").performScrollTo().performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("phototools_weather_capability_badge", useUnmergedTree = true)
            .onChild()
            .assertTextContains("OS Power Saver", substring = true)
        val _ = composeRule.onNodeWithTag("phototools_weather_cap_notice")
            .performScrollTo()
            .assertTextContains("OS Power Saver", substring = true)
        val _ = composeRule.onNodeWithTag("phototools_weather_light_rain").performScrollTo().assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("phototools_weather_intensity").performScrollTo().assertIsNotEnabled()
        assertEquals(WeatherPreset.LIGHT_RAIN, host.weatherSettings.value.preset)
    }

    @Test
    fun constrainedTierShowsDropCapNoticeWhileKeepingWeatherControlsInteractive() {
        val host = createHost(DeviceTier.CONSTRAINED)
        host.auroraWeather.setWeatherPreset(WeatherPreset.GENTLE_SNOW)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                PhototoolsDrawer(
                    host = host,
                    cameraRig = null,
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("phototools_tab_environment").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("phototools_accordion_env_weather").performScrollTo().performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("phototools_weather_capability_badge", useUnmergedTree = true)
            .onChild()
            .assertTextContains("Constrained", substring = true)
        val _ = composeRule.onNodeWithTag("phototools_weather_cap_notice")
            .performScrollTo()
            .assertTextContains("256", substring = true)

        val _ = composeRule.onNodeWithTag("phototools_weather_gentle_snow").performScrollTo().assertIsEnabled()
        val _ = composeRule.onNodeWithTag("phototools_weather_intensity").performScrollTo().assertIsEnabled()
        val _ = composeRule.onNodeWithTag("phototools_weather_wind").performScrollTo().assertIsEnabled()
        val _ = composeRule.onNodeWithTag("phototools_weather_lightning").performScrollTo().assertIsEnabled()
        val _ = composeRule.onNodeWithTag("phototools_weather_shelter").performScrollTo().assertIsEnabled()

        // Selecting a new preset works interactively on CONSTRAINED tier.
        val _ = composeRule.onNodeWithTag("phototools_weather_light_rain").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(WeatherPreset.LIGHT_RAIN, host.weatherSettings.value.preset)
    }

    @Test
    fun phototoolsDrawerReceivesLiveAdaptiveFrameGovernorBadgesInLookQualityOverrides() {
        val host = createHost(DeviceTier.STANDARD)
        host.setDrawDistanceMeters(256f)
        host.setLodFactor(2.0f)
        host.latestWorldStats.value = statsWithGovernorTier("CONSERVE")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                PhototoolsDrawer(
                    host = host,
                    cameraRig = null,
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("phototools_tab_look").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("phototools_accordion_look_quality").performScrollTo().performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("phototools_quality_capability_badge", useUnmergedTree = true)
            .assertIsDisplayed()
            .onChild()
            .assertTextContains("Conserve", substring = true)
        val _ = composeRule.onNodeWithTag("phototools_draw_distance_governor_badge")
            .performScrollTo()
            .assertIsDisplayed()
            .onChild()
            .assertTextContains("Conserve", substring = true)
        val _ = composeRule.onNodeWithTag("phototools_lod_factor_governor_badge")
            .performScrollTo()
            .assertIsDisplayed()
            .onChild()
            .assertTextContains("Conserve", substring = true)

        // Returning to FULL governor budget clears the governor badges.
        composeRule.runOnIdle {
            host.latestWorldStats.value = statsWithGovernorTier("FULL")
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("phototools_quality_capability_badge", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("phototools_draw_distance_governor_badge").assertDoesNotExist()
        composeRule.onNodeWithTag("phototools_lod_factor_governor_badge").assertDoesNotExist()
    }
}
