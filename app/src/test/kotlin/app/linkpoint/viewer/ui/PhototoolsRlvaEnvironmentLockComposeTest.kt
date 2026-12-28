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
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.env.WeatherPreset
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.world.RenderBackendStatus
import app.linkpoint.viewer.world.RenderEngineBackend
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

/**
 * Verifies that [PhototoolsEnvironmentTabContent] disables Force Sky Aurora Preview, God Rays,
 * Sky Aurora, Fog Density, and Dynamic Weather controls when `envLockedByRlva` is `true`, and
 * re-enables them when `envLockedByRlva` clears.
 */
@RunWith(RobolectricTestRunner::class)
class PhototoolsRlvaEnvironmentLockComposeTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val createdHosts = mutableListOf<ViewerHost>()

    @After
    fun tearDownHosts() {
        for (host in createdHosts) {
            host.close()
        }
        createdHosts.clear()
    }

    private fun createHost(): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("phototools_rlva_env_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        return ViewerHost(app, Prefs(sp, DeviceTierDefaults.STANDARD)).also { createdHosts += it }
    }

    @Test
    fun envLockedByRlvaDisablesAtmosphereAuroraFogAndWeatherControls() {
        val host = createHost()
        host.auroraWeather.setWeatherPreset(WeatherPreset.THUNDERSTORM)
        var envLocked by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val labels = rememberRenderBackendLabels()
                val controlCap = resolveGraphicsControlCapabilities(
                    status = RenderBackendStatus(
                        requestedBackend = RenderEngineBackend.FILAMENT,
                        activeBackend = RenderEngineBackend.FILAMENT,
                    ),
                    deviceTier = DeviceTier.STANDARD,
                    batterySaverEnabled = false,
                    labels = labels,
                    thermalProtectionActive = false,
                )
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    PhototoolsEnvironmentTabContent(
                        host = host,
                        controlCap = controlCap,
                        envLockedByRlva = envLocked,
                        showMyEnvironments = false,
                        onShowMyEnvironmentsChange = {},
                        onOpenEepEditor = {},
                        expandedAccordions = setOf("env_atmosphere", "env_weather"),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val gatedTags = listOf(
            "phototools_aurora_preview",
            "phototools_god_rays_slider",
            "phototools_aurora_intensity",
            "phototools_fog_density",
            "phototools_weather_clear",
            "phototools_weather_thunderstorm",
            "phototools_weather_intensity",
            "phototools_weather_wind",
            "phototools_weather_lightning",
            "phototools_weather_shelter",
        )
        for (tag in gatedTags) {
            val _ = composeRule.onNodeWithTag(tag).performScrollTo().assertIsNotEnabled()
        }

        // Clearing envLockedByRlva re-enables the atmosphere and weather controls.
        composeRule.runOnIdle {
            envLocked = false
        }
        composeRule.waitForIdle()

        for (tag in gatedTags) {
            val _ = composeRule.onNodeWithTag(tag).performScrollTo().assertIsEnabled()
        }
    }
}
