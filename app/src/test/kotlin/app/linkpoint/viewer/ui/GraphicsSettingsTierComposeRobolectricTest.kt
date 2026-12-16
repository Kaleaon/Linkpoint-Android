package app.linkpoint.viewer.ui

import android.app.Application
import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceHardwareProfile
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.PaletteFamily
import app.linkpoint.viewer.theme.Palettes
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestLinkpointApp::class)
class GraphicsSettingsTierComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun createHostForTier(
        prefsName: String,
        tier: DeviceTier,
        isLowRamDevice: Boolean = false,
    ): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val host = ViewerHost(app, Prefs(sp, DeviceTierDefaults.forTier(tier)))
        host._deviceHardwareProfile.value = DeviceHardwareProfile(isLowRamDevice = isLowRamDevice)
        return host
    }

    @Test
    fun graphicsSettingsDetectedTierUpdatesLiveWhenAsyncProbeReclassifiesToConstrained() {
        val host = createHostForTier("graphics_tier_live_reclassify", DeviceTier.STANDARD)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    GraphicsSettingsPanel(host = host, presetGroup = PaletteFamily.ALL)
                }
            }
        }

        val tierNode = composeRule.onNodeWithTag("settings_graphics_detected_tier")
        val _ = tierNode.performScrollTo()
        val _ = tierNode.assertTextContains("Mid-Range", substring = true)
        val _ = tierNode.assertTextContains("Mid", substring = true)

        composeRule.runOnUiThread {
            host.applyRuntimeDeviceTierReclassification(
                DeviceTier.CONSTRAINED,
                DeviceHardwareProfile(gpuRenderer = "PowerVR Rogue GE8320"),
            )
        }
        composeRule.waitForIdle()

        val _ = tierNode.assertTextContains("Budget", substring = true)
        val _ = tierNode.assertTextContains("Low", substring = true)
    }

    @Test
    fun graphicsSettingsDetectedTierMatchesLowRamAndHighEndProfiles() {
        val lowRamHost = createHostForTier(
            prefsName = "graphics_tier_low_ram",
            tier = DeviceTier.CONSTRAINED,
            isLowRamDevice = true,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    GraphicsSettingsPanel(host = lowRamHost, presetGroup = PaletteFamily.ALL)
                }
            }
        }

        val tierNode = composeRule.onNodeWithTag("settings_graphics_detected_tier")
        val _ = tierNode.performScrollTo()
        val _ = tierNode.assertTextContains("Low-RAM", substring = true)
        val _ = tierNode.assertTextContains("Low", substring = true)

        composeRule.runOnUiThread {
            lowRamHost.applyRuntimeDeviceTierReclassification(
                DeviceTier.HIGH_END,
                DeviceHardwareProfile(isLowRamDevice = false),
            )
        }
        composeRule.waitForIdle()

        val _ = tierNode.assertTextContains("High-End", substring = true)
        val _ = tierNode.assertTextContains("High", substring = true)
    }
}
