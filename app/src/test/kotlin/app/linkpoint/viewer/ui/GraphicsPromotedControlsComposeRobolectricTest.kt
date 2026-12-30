package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.PaletteFamily
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.world.FilamentGraphicsApi
import app.linkpoint.viewer.world.RenderBackendProbe
import app.linkpoint.viewer.world.RenderEngineBackend
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class GraphicsPromotedControlsComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun appWithSettledRenderProbe(): TestLinkpointApp {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        runBlocking<Unit> {
            withTimeout(10_000L) { requireNotNull(app.host.renderBackendProbeJob).join() }
        }
        return app
    }

    @Test
    fun glesBadgesAndDisablesFilamentOnlyPromotedControlsWhileFilamentEnablesThem() {
        val app = appWithSettledRenderProbe()
        val prevTier = app.host.deviceTierState.value
        app.host.applyRuntimeDeviceTierReclassification(DeviceTier.HIGH_END)
        try {
            app.host.setShadowDetail(2)
            app.host.renderEngineBackend.value = RenderEngineBackend.OPENGL_ES
            app.host.renderBackendStatus.value = RenderBackendProbe.evaluatePreFlight(
                requested = RenderEngineBackend.OPENGL_ES,
                glesMajor = 3,
                glesMinor = 2,
                filamentApiPreference = FilamentGraphicsApi.AUTO,
            )

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.byKey("ink")) {
                    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                        GraphicsSettingsPanel(host = app.host, presetGroup = PaletteFamily.DAYLIGHT)
                    }
                }
            }
            composeRule.waitForIdle()

            // GENERAL tab shows effects budget and terrain triplanar controls.
            composeRule.onNodeWithTag("settings_effects_budget_high").performScrollTo().assertIsDisplayed()
            composeRule.onNodeWithTag("settings_terrain_triplanar_toggle").performScrollTo().assertIsDisplayed()

            // Switch to LIGHTING tab: PCSS and volumetric clouds should be disabled with Filament-only badge on GLES.
            composeRule.onNodeWithText("Custom Graphics Settings").performScrollTo()
            composeRule.onNodeWithTag("settings_graphics_tab_lighting").performScrollTo().performClick()
            composeRule.waitForIdle()
            val pcssNode = composeRule.onNodeWithTag("settings_soft_shadow_pcss_toggle").performScrollTo()
            pcssNode.assertIsDisplayed()
            pcssNode.assertIsNotEnabled()
            pcssNode.assertTextContains("Filament", substring = true)

            val cloudsNode = composeRule.onNodeWithTag("settings_volumetric_clouds_toggle").performScrollTo()
            cloudsNode.assertIsDisplayed()
            cloudsNode.assertIsNotEnabled()
            cloudsNode.assertTextContains("Filament", substring = true)

            // Switch to HARDWARE tab: anisotropy selector is visible.
            composeRule.onNodeWithText("Custom Graphics Settings").performScrollTo()
            composeRule.onNodeWithTag("settings_graphics_tab_hardware").performScrollTo().performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("settings_anisotropy_4x").performScrollTo().assertIsDisplayed()

            // Switch backend status to Filament and verify LIGHTING controls become enabled.
            app.host.renderEngineBackend.value = RenderEngineBackend.FILAMENT
            app.host.renderBackendStatus.value = RenderBackendProbe.evaluatePreFlight(
                requested = RenderEngineBackend.FILAMENT,
                glesMajor = 3,
                glesMinor = 2,
                filamentApiPreference = FilamentGraphicsApi.OPENGL_ES,
            )
            composeRule.waitForIdle()

            composeRule.onNodeWithText("Custom Graphics Settings").performScrollTo()
            composeRule.onNodeWithTag("settings_graphics_tab_lighting").performScrollTo().performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("settings_soft_shadow_pcss_toggle").performScrollTo().assertIsEnabled()
            composeRule.onNodeWithTag("settings_volumetric_clouds_toggle").performScrollTo().assertIsEnabled()
        } finally {
            app.host.applyRuntimeDeviceTierReclassification(prevTier)
        }
    }

    @Test
    fun softShadowPcssShowsHighEndTierBadgeOnStandardDeviceRunningFilament() {
        val app = appWithSettledRenderProbe()
        val prevTier = app.host.deviceTierState.value
        val prevBattery = app.host.batterySaverEnabled.value
        app.host.applyRuntimeDeviceTierReclassification(DeviceTier.STANDARD)
        app.host.setBatterySaverEnabled(false)
        try {
            app.host.setShadowDetail(2)
            app.host.renderEngineBackend.value = RenderEngineBackend.FILAMENT
            app.host.renderBackendStatus.value = RenderBackendProbe.evaluatePreFlight(
                requested = RenderEngineBackend.FILAMENT,
                glesMajor = 3,
                glesMinor = 2,
                filamentApiPreference = FilamentGraphicsApi.OPENGL_ES,
            )

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.byKey("ink")) {
                    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                        GraphicsSettingsPanel(host = app.host, presetGroup = PaletteFamily.DAYLIGHT)
                    }
                }
            }
            composeRule.waitForIdle()

            composeRule.onNodeWithText("Custom Graphics Settings").performScrollTo()
            composeRule.onNodeWithTag("settings_graphics_tab_lighting").performScrollTo().performClick()
            composeRule.waitForIdle()

            val pcssNode = composeRule.onNodeWithTag("settings_soft_shadow_pcss_toggle").performScrollTo()
            pcssNode.assertIsDisplayed()
            pcssNode.assertIsNotEnabled()
            pcssNode.assertTextContains("High-End tier", substring = true)
        } finally {
            app.host.setBatterySaverEnabled(prevBattery)
            app.host.applyRuntimeDeviceTierReclassification(prevTier)
        }
    }
}
