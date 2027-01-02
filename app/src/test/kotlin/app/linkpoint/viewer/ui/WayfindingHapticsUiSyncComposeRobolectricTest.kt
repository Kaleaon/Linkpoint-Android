package app.linkpoint.viewer.ui

import androidx.compose.runtime.remember
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WorldBeacon
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.world.FakeWorldRenderEngine
import app.linkpoint.viewer.world.RenderBackendStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WayfindingHapticsUiSyncComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun compassGuidanceChipTogglesWayfindingWithoutClearingActiveBeacon() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val beacon = WorldBeacon(label = "Maya Chen", position = Vec3(146f, 128f, 25f))
        host.haptics.setHapticFeedbackEnabled(true)
        host.haptics.setWorldHapticsQuietMode(false)
        host.haptics.setWayfindingHapticsEnabled(false)
        host.haptics.setWayfindingHapticsIntensity(0.8f)
        host.setActiveBeacon(beacon)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val selection = remember { FakeWorldRenderEngine() to RenderBackendStatus() }
                WorldScreenHudTestHost(
                    host = host,
                    selection = selection,
                )
            }
        }
        composeRule.waitForIdle()

        val compassChip = composeRule.onNodeWithTag("world_compass_guidance_chip")
        val _ = compassChip
            .assertIsDisplayed()
            .assertHeightIsAtLeast(HUD_MIN_TOUCH_TARGET)
            .assertWidthIsAtLeast(HUD_MIN_TOUCH_TARGET)
            .assertContentDescriptionEquals(app.getString(FeatureWorldToolsR.string.world_compass_guidance_chip_cd_off))
            .performClick()
        composeRule.waitForIdle()

        assertTrue(host.wayfindingHapticsEnabled.value)
        assertNotNull("Toggling compass guidance must not clear activeBeacon", host.activeBeacon.value)
        val _ = composeRule.onNodeWithTag("world_clear_beacon_chip").assertIsDisplayed()

        val _ = compassChip.performClick()
        composeRule.waitForIdle()

        assertFalse(host.wayfindingHapticsEnabled.value)
        assertNotNull("Pausing compass guidance must keep activeBeacon visible", host.activeBeacon.value)
        host.setActiveBeacon(null)
    }

    @Test
    fun settingsScreenSynchronizesWayfindingToggleAndIntensityWithHost() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.haptics.setHapticFeedbackEnabled(true)
        host.haptics.setWorldHapticsQuietMode(false)
        host.haptics.setWayfindingHapticsEnabled(false)
        host.haptics.setWayfindingHapticsIntensity(0.8f)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                SettingsScreen(host = host)
            }
        }

        val _ = composeRule.onNodeWithTag("settings_prefs_section")
            .performScrollToNode(hasTestTag("settings_controls_panel"))
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("settings_controls_panel_header")
            .performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("settings_prefs_section")
            .performScrollToNode(hasTestTag("settings_wayfinding_haptics_toggle"))
        composeRule.waitForIdle()

        val toggle = composeRule.onNodeWithTag("settings_wayfinding_haptics_toggle")
        val _ = toggle
            .performScrollTo()
            .assertIsDisplayed()
            .assertIsOff()
            .performClick()
        composeRule.waitForIdle()

        assertTrue(host.wayfindingHapticsEnabled.value)
        val _ = toggle.assertIsOn()

        val _ = composeRule.onNodeWithTag("settings_prefs_section")
            .performScrollToNode(hasTestTag("settings_wayfinding_haptics_intensity_slider"))
        val _ = composeRule.onNodeWithTag("settings_wayfinding_haptics_intensity_slider")
            .performScrollTo()
            .assertIsDisplayed()

        composeRule.runOnUiThread {
            host.haptics.setWayfindingHapticsIntensity(0.6f)
        }
        composeRule.waitForIdle()
        assertEquals(0.6f, host.wayfindingHapticsIntensity.value, 0.001f)
    }
}
