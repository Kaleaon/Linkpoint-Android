package app.linkpoint.viewer.ui

import android.content.Context
import android.os.PowerManager
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.diagnostics.ThermalGovernorTelemetry
import app.linkpoint.core.env.WeatherPreset
import app.linkpoint.core.env.WeatherSettings
import app.linkpoint.feature.worldtools.TestFeatureWorldToolsApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.world.AndroidGameMode
import app.linkpoint.viewer.world.DevicePowerDisplayMonitor
import app.linkpoint.viewer.world.EffectsBudgetTier
import app.linkpoint.viewer.world.RenderSettingBounds
import app.linkpoint.viewer.world.WorldStats
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import kotlin.math.roundToInt

/**
 * Verifies that [PhototoolsDrawer] adopts [rememberGraphicsRuntimePolicyState] so weather gating,
 * constrained-tier weather notices, RLVa independence, and Adaptive Frame Governor / OS Power Save
 * / Game Mode badges stay in sync with Graphics Settings and Quick Prefs.
 */
@RunWith(RobolectricTestRunner::class)
class PhototoolsWeatherRuntimePolicyComposeTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun statsWithGovernorTier(budgetTier: String): WorldStats = WorldStats(
        thermalGovernor = ThermalGovernorTelemetry(
            budgetTier = budgetTier,
            emaFrameTimeMs = 24.0f,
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

    private val weatherControlTags = listOf(
        "phototools_weather_clear",
        "phototools_weather_light_rain",
        "phototools_weather_thunderstorm",
        "phototools_weather_intensity",
        "phototools_weather_wind",
        "phototools_weather_lightning",
        "phototools_weather_shelter",
    )

    @Test
    fun batterySaverOsPowerSaveGameModeAndThermalDisableWeatherWithoutMutatingPreset() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        val host = app.host
        val powerManager = app.getSystemService(Context.POWER_SERVICE) as PowerManager
        val previousTier = host._deviceTier.value
        val previousBatterySaver = host.batterySaverEnabled.value
        val previousWeather = host.weatherSettings.value
        val savedStorm = WeatherSettings(
            preset = WeatherPreset.THUNDERSTORM,
            intensity = 0.85f,
            windSpeed = 0.65f,
            lightningFrequency = 0.75f,
            shelterCullingEnabled = false,
        )
        host._deviceTier.value = DeviceTier.STANDARD
        host.setBatterySaverEnabled(false)
        host.displayPowerMonitor.setGameModeOverrideForTesting(null)
        host.displayPowerMonitor.setThermalOverrideForTesting(null)
        Shadows.shadowOf(powerManager).setIsPowerSaveMode(false)
        host.displayPowerMonitor.refresh()
        host.auroraWeather.updateWeatherSettings(savedStorm)

        try {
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

            // Normal state: controls enabled, no badge or cap notice.
            composeRule.onNodeWithTag("phototools_weather_capability_badge").assertDoesNotExist()
            composeRule.onNodeWithTag("phototools_weather_cap_notice").assertDoesNotExist()
            for (tag in weatherControlTags) {
                val _ = composeRule.onNodeWithTag(tag).performScrollTo().assertIsEnabled()
            }

            // App Battery Saver disables all weather controls and shows Battery Saver badge + notice.
            composeRule.runOnUiThread { host.setBatterySaverEnabled(true) }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("phototools_weather_capability_badge", useUnmergedTree = true)
                .performScrollTo()
                .assert(hasAnyDescendant(hasText("Battery Saver", substring = true)))
            val _ = composeRule.onNodeWithTag("phototools_weather_cap_notice")
                .performScrollTo()
                .assertIsDisplayed()
                .assertTextContains("Battery Saver", substring = true)
            for (tag in weatherControlTags) {
                val _ = composeRule.onNodeWithTag(tag).performScrollTo().assertIsNotEnabled()
            }
            assertEquals(savedStorm, host.weatherSettings.value)

            // Clearing Battery Saver restores interactive controls without mutating saved WeatherSettings.
            composeRule.runOnUiThread { host.setBatterySaverEnabled(false) }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("phototools_weather_capability_badge").assertDoesNotExist()
            composeRule.onNodeWithTag("phototools_weather_cap_notice").assertDoesNotExist()
            for (tag in weatherControlTags) {
                val _ = composeRule.onNodeWithTag(tag).performScrollTo().assertIsEnabled()
            }
            assertEquals(savedStorm, host.weatherSettings.value)

            // OS Power Save disables weather controls with OS Power Saver badge.
            composeRule.runOnUiThread {
                Shadows.shadowOf(powerManager).setIsPowerSaveMode(true)
                host.displayPowerMonitor.refresh()
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("phototools_weather_capability_badge", useUnmergedTree = true)
                .performScrollTo()
                .assert(hasAnyDescendant(hasText("OS Power Saver", substring = true)))
            val _ = composeRule.onNodeWithTag("phototools_weather_cap_notice")
                .performScrollTo()
                .assertTextContains("OS Power Saver", substring = true)
            val _ = composeRule.onNodeWithTag("phototools_weather_light_rain").performScrollTo().assertIsNotEnabled()
            assertEquals(savedStorm, host.weatherSettings.value)

            composeRule.runOnUiThread {
                Shadows.shadowOf(powerManager).setIsPowerSaveMode(false)
                host.displayPowerMonitor.refresh()
            }
            composeRule.waitForIdle()

            // Game Mode Battery disables weather controls with Game Mode: Battery badge.
            composeRule.runOnUiThread {
                host.displayPowerMonitor.setGameModeOverrideForTesting(AndroidGameMode.BATTERY)
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("phototools_weather_capability_badge", useUnmergedTree = true)
                .performScrollTo()
                .assert(hasAnyDescendant(hasText("Game Mode: Battery", substring = true)))
            val _ = composeRule.onNodeWithTag("phototools_weather_cap_notice")
                .performScrollTo()
                .assertTextContains("Game Mode", substring = true)
            val _ = composeRule.onNodeWithTag("phototools_weather_intensity").performScrollTo().assertIsNotEnabled()
            assertEquals(savedStorm, host.weatherSettings.value)

            composeRule.runOnUiThread {
                host.displayPowerMonitor.setGameModeOverrideForTesting(AndroidGameMode.STANDARD)
            }
            composeRule.waitForIdle()

            // Thermal throttling disables weather controls with Thermal limit badge.
            composeRule.runOnUiThread {
                host.displayPowerMonitor.setThermalOverrideForTesting(
                    DevicePowerDisplayMonitor.ThermalSensorOverride(thermalThrottling = true),
                )
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("phototools_weather_capability_badge", useUnmergedTree = true)
                .performScrollTo()
                .assert(hasAnyDescendant(hasText("Thermal limit", substring = true)))
            val _ = composeRule.onNodeWithTag("phototools_weather_cap_notice")
                .performScrollTo()
                .assertTextContains("Thermal protection", substring = true)
            for (tag in weatherControlTags) {
                val _ = composeRule.onNodeWithTag(tag).performScrollTo().assertIsNotEnabled()
            }
            assertEquals(savedStorm, host.weatherSettings.value)
        } finally {
            host._deviceTier.value = previousTier
            host.setBatterySaverEnabled(previousBatterySaver)
            host.displayPowerMonitor.setGameModeOverrideForTesting(null)
            host.displayPowerMonitor.setThermalOverrideForTesting(null)
            Shadows.shadowOf(powerManager).setIsPowerSaveMode(false)
            host.displayPowerMonitor.refresh()
            host.auroraWeather.updateWeatherSettings(previousWeather)
        }
    }

    @Test
    fun constrainedTierShowsWeatherDropCapNoticeWhileKeepingControlsInteractiveAndGovernorBadgesInLookTab() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        val host = app.host
        val previousTier = host._deviceTier.value
        val previousBatterySaver = host.batterySaverEnabled.value
        val previousWeather = host.weatherSettings.value
        val previousStats = host.latestWorldStats.value
        val previousDrawDistance = host.drawDistanceMeters.value
        val previousLodFactor = host.lodFactor.value

        host._deviceTier.value = DeviceTier.CONSTRAINED
        host.setBatterySaverEnabled(false)
        host.displayPowerMonitor.setGameModeOverrideForTesting(null)
        host.displayPowerMonitor.setThermalOverrideForTesting(null)
        host.displayPowerMonitor.refresh()
        host.auroraWeather.setWeatherPreset(WeatherPreset.LIGHT_RAIN)
        host.setDrawDistanceMeters(256f)
        host.setLodFactor(2.0f)
        host.latestWorldStats.value = statsWithGovernorTier("BALANCED")

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    PhototoolsDrawer(
                        host = host,
                        cameraRig = null,
                    )
                }
            }
            composeRule.waitForIdle()

            // Environment tab: constrained-tier badge + 256 drop cap notice, controls remain interactive.
            val _ = composeRule.onNodeWithTag("phototools_tab_environment").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("phototools_accordion_env_weather").performScrollTo().performClick()
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("phototools_weather_capability_badge", useUnmergedTree = true)
                .performScrollTo()
                .assert(hasAnyDescendant(hasText("Constrained tier", substring = true)))
            val _ = composeRule.onNodeWithTag("phototools_weather_cap_notice")
                .performScrollTo()
                .assertIsDisplayed()
                .assertTextContains("256", substring = true)
            for (tag in weatherControlTags) {
                val _ = composeRule.onNodeWithTag(tag).performScrollTo().assertIsEnabled()
            }

            // Look tab: Draw Distance and Mesh LOD Factor sliders show live Adaptive Frame Governor badges.
            val _ = composeRule.onNodeWithTag("phototools_tab_look").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("phototools_accordion_look_quality").performScrollTo().performClick()
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("phototools_draw_distance_governor_badge")
                .performScrollTo()
                .assertIsDisplayed()
                .assertTextContains("Governor: Balanced", substring = true)
            val _ = composeRule.onNodeWithTag("phototools_lod_factor_governor_badge")
                .performScrollTo()
                .assertIsDisplayed()
                .assertTextContains("Governor: Balanced", substring = true)
        } finally {
            host._deviceTier.value = previousTier
            host.setBatterySaverEnabled(previousBatterySaver)
            host.latestWorldStats.value = previousStats
            host.setDrawDistanceMeters(previousDrawDistance)
            host.setLodFactor(previousLodFactor)
            host.auroraWeather.updateWeatherSettings(previousWeather)
        }
    }

    @Test
    fun constrainedTierUnderFullGovernorShowsCapBadgesAndActiveEffectiveValuesOnLookSliders() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        val host = app.host
        val previousTier = host._deviceTier.value
        val previousBatterySaver = host.batterySaverEnabled.value
        val previousStats = host.latestWorldStats.value
        val previousDrawDistance = host.drawDistanceMeters.value
        val previousLodFactor = host.lodFactor.value
        val previousEffectsBudgetTier = host.effectsBudgetTier.value
        val previousMaxLocalLights = host.maxLocalLights.value

        host._deviceTier.value = DeviceTier.CONSTRAINED
        host.setBatterySaverEnabled(false)
        host.displayPowerMonitor.setGameModeOverrideForTesting(null)
        host.displayPowerMonitor.setThermalOverrideForTesting(null)
        host.displayPowerMonitor.refresh()
        host.latestWorldStats.value = statsWithGovernorTier("FULL")
        host.setDrawDistanceMeters(256f)
        host.setLodFactor(2.0f)
        host.setEffectsBudgetTier(EffectsBudgetTier.HIGH)
        host.setMaxLocalLights(12)

        try {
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

            // Quality Overrides accordion: Draw Distance and Mesh LOD Factor show Constrained tier
            // badges and active effective values while keeping sliders interactive and targets intact.
            val _ = composeRule.onNodeWithTag("phototools_accordion_look_quality").performScrollTo().performClick()
            composeRule.waitForIdle()

            val expectedDrawDistanceText =
                "256 m (active ${LocaleFormatters.formatInteger(DeviceTierDefaults.CONSTRAINED.drawDistanceMeters.roundToInt())} m)"
            val expectedLodText =
                "${LocaleFormatters.formatMultiplier(2.0f)} (active ${LocaleFormatters.formatMultiplier(DeviceTierDefaults.CONSTRAINED.lodFactor)})"

            val _ = composeRule.onNodeWithTag("phototools_draw_distance_governor_badge")
                .performScrollTo()
                .assertIsDisplayed()
                .assertTextContains("Constrained tier", substring = true)
            val _ = composeRule.onNodeWithText(expectedDrawDistanceText)
                .performScrollTo()
                .assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("phototools_draw_distance_slider")
                .performScrollTo()
                .assertIsEnabled()

            val _ = composeRule.onNodeWithTag("phototools_lod_factor_governor_badge")
                .performScrollTo()
                .assertIsDisplayed()
                .assertTextContains("Constrained tier", substring = true)
            val _ = composeRule.onNodeWithText(expectedLodText)
                .performScrollTo()
                .assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("phototools_lod_factor_slider")
                .performScrollTo()
                .assertIsEnabled()

            // Studio accordion: Max Local Lights shows Constrained tier badge and active count.
            val _ = composeRule.onNodeWithTag("phototools_accordion_look_studio").performScrollTo().performClick()
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("phototools_max_local_lights_cap_badge")
                .performScrollTo()
                .assertIsDisplayed()
                .assertTextContains("Constrained tier", substring = true)
            val _ = composeRule.onNodeWithText("12 (active ", substring = true)
                .performScrollTo()
                .assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("phototools_max_local_lights_slider")
                .performScrollTo()
                .assertIsEnabled()

            assertEquals(256f, host.drawDistanceMeters.value)
            assertEquals(2.0f, host.lodFactor.value)
            assertEquals(12, host.maxLocalLights.value)
        } finally {
            host._deviceTier.value = previousTier
            host.setBatterySaverEnabled(previousBatterySaver)
            host.displayPowerMonitor.setGameModeOverrideForTesting(null)
            host.displayPowerMonitor.setThermalOverrideForTesting(null)
            host.displayPowerMonitor.refresh()
            host.latestWorldStats.value = previousStats
            host.setDrawDistanceMeters(previousDrawDistance)
            host.setLodFactor(previousLodFactor)
            host.setEffectsBudgetTier(previousEffectsBudgetTier)
            host.setMaxLocalLights(previousMaxLocalLights)
        }
    }

    @Test
    fun maxLocalLightsShowsPolicyCapBadgesForAutoAndBatterySaverThermalAndHidesForOff() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        val host = app.host
        val powerManager = app.getSystemService(Context.POWER_SERVICE) as PowerManager
        val previousTier = host._deviceTier.value
        val previousBatterySaver = host.batterySaverEnabled.value
        val previousStats = host.latestWorldStats.value
        val previousEffectsBudgetTier = host.effectsBudgetTier.value
        val previousMaxLocalLights = host.maxLocalLights.value

        host._deviceTier.value = DeviceTier.STANDARD
        host.setBatterySaverEnabled(false)
        host.displayPowerMonitor.setGameModeOverrideForTesting(null)
        host.displayPowerMonitor.setThermalOverrideForTesting(null)
        Shadows.shadowOf(powerManager).setIsPowerSaveMode(false)
        host.displayPowerMonitor.refresh()
        host.latestWorldStats.value = statsWithGovernorTier("FULL")
        host.setEffectsBudgetTier(EffectsBudgetTier.HIGH)
        host.setMaxLocalLights(RenderSettingBounds.MAX_LOCAL_LIGHTS_AUTO)

        try {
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
            val _ = composeRule.onNodeWithTag("phototools_accordion_look_studio").performScrollTo().performClick()
            composeRule.waitForIdle()

            // Battery Saver caps Auto and displays Battery Saver badge + "Auto (active N)".
            composeRule.runOnUiThread { host.setBatterySaverEnabled(true) }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("phototools_max_local_lights_cap_badge")
                .performScrollTo()
                .assertIsDisplayed()
                .assertTextContains("Battery Saver", substring = true)
            val _ = composeRule.onNodeWithText("Auto (active ", substring = true)
                .performScrollTo()
                .assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("phototools_max_local_lights_slider")
                .performScrollTo()
                .assertIsEnabled()
            assertEquals(RenderSettingBounds.MAX_LOCAL_LIGHTS_AUTO, host.maxLocalLights.value)

            // Setting Max Local Lights to Off (0) hides the cap badge and active suffix even under Battery Saver.
            composeRule.runOnUiThread { host.setMaxLocalLights(RenderSettingBounds.MAX_LOCAL_LIGHTS_OFF) }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("phototools_max_local_lights_cap_badge").assertDoesNotExist()
            val _ = composeRule.onNodeWithText("Off (0)")
                .performScrollTo()
                .assertIsDisplayed()
            composeRule.onNodeWithText("Off (0) (active ", substring = true).assertDoesNotExist()
            assertEquals(RenderSettingBounds.MAX_LOCAL_LIGHTS_OFF, host.maxLocalLights.value)

            // Thermal throttling caps Auto with Thermal limit badge and active effective light count.
            composeRule.runOnUiThread {
                host.setBatterySaverEnabled(false)
                host.setMaxLocalLights(RenderSettingBounds.MAX_LOCAL_LIGHTS_AUTO)
                host.displayPowerMonitor.setThermalOverrideForTesting(
                    DevicePowerDisplayMonitor.ThermalSensorOverride(thermalThrottling = true),
                )
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("phototools_max_local_lights_cap_badge")
                .performScrollTo()
                .assertIsDisplayed()
                .assertTextContains("Thermal limit", substring = true)
            val _ = composeRule.onNodeWithText("Auto (active ", substring = true)
                .performScrollTo()
                .assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("phototools_max_local_lights_slider")
                .performScrollTo()
                .assertIsEnabled()
            assertEquals(RenderSettingBounds.MAX_LOCAL_LIGHTS_AUTO, host.maxLocalLights.value)
        } finally {
            host._deviceTier.value = previousTier
            host.setBatterySaverEnabled(previousBatterySaver)
            host.displayPowerMonitor.setGameModeOverrideForTesting(null)
            host.displayPowerMonitor.setThermalOverrideForTesting(null)
            Shadows.shadowOf(powerManager).setIsPowerSaveMode(false)
            host.displayPowerMonitor.refresh()
            host.latestWorldStats.value = previousStats
            host.setEffectsBudgetTier(previousEffectsBudgetTier)
            host.setMaxLocalLights(previousMaxLocalLights)
        }
    }
}
