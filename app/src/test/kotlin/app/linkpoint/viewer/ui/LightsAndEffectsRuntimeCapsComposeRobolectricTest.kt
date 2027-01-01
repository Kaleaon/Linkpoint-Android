package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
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
import app.linkpoint.viewer.data.QuickPrefsPinnedControl
import app.linkpoint.viewer.data.batterySaverEnabled
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.PaletteFamily
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.world.EffectsBudgetTier
import app.linkpoint.viewer.world.FilamentGraphicsApi
import app.linkpoint.viewer.world.RenderBackendProbe
import app.linkpoint.viewer.world.RenderEngineBackend
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class LightsAndEffectsRuntimeCapsComposeRobolectricTest {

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
    fun settingsLocalLightsShowsCapBadgeAndEffectiveCountWhilePreservingRawTarget() {
        val app = appWithSettledRenderProbe()
        val prevTier = app.host.deviceTierState.value
        val prevBattery = app.host.batterySaverEnabled.value
        val prevEffectsTier = app.host.effectsBudgetTier.value
        val prevMaxLights = app.host.maxLocalLights.value
        try {
            app.host.applyRuntimeDeviceTierReclassification(DeviceTier.STANDARD)
            app.host.renderEngineBackend.value = RenderEngineBackend.FILAMENT
            app.host.renderBackendStatus.value = RenderBackendProbe.evaluatePreFlight(
                requested = RenderEngineBackend.FILAMENT,
                glesMajor = 3,
                glesMinor = 2,
                filamentApiPreference = FilamentGraphicsApi.OPENGL_ES,
            )
            app.host.setEffectsBudgetTier(EffectsBudgetTier.ULTRA)
            app.host.setMaxLocalLights(24)
            app.host.setBatterySaverEnabled(true)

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

            composeRule.onNodeWithTag("settings_max_local_lights_cap_badge")
                .performScrollTo()
                .assertIsDisplayed()
                .assertTextContains("Battery Saver", substring = true)
            composeRule.onNodeWithText("24 (active 6)", substring = true)
                .performScrollTo()
                .assertIsDisplayed()
            composeRule.onNodeWithTag("settings_max_local_lights_auto_chip")
                .performScrollTo()
                .assertIsDisplayed()
                .assertIsEnabled()
            assertEquals(24, app.host.maxLocalLights.value)

            app.host.setBatterySaverEnabled(false)
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("settings_max_local_lights_cap_badge").assertDoesNotExist()
            assertEquals(24, app.host.maxLocalLights.value)
        } finally {
            app.host.setBatterySaverEnabled(prevBattery)
            app.host.setEffectsBudgetTier(prevEffectsTier)
            app.host.setMaxLocalLights(prevMaxLights)
            app.host.applyRuntimeDeviceTierReclassification(prevTier)
        }
    }

    @Test
    fun settingsEffectsBudgetShowsEffectiveTierDisablesCappedTiersAndDynamicSummary() {
        val app = appWithSettledRenderProbe()
        val prevTier = app.host.deviceTierState.value
        val prevBattery = app.host.batterySaverEnabled.value
        val prevEffectsTier = app.host.effectsBudgetTier.value
        try {
            app.host.setBatterySaverEnabled(false)
            app.host.renderEngineBackend.value = RenderEngineBackend.FILAMENT
            app.host.renderBackendStatus.value = RenderBackendProbe.evaluatePreFlight(
                requested = RenderEngineBackend.FILAMENT,
                glesMajor = 3,
                glesMinor = 2,
                filamentApiPreference = FilamentGraphicsApi.OPENGL_ES,
            )
            app.host.setEffectsBudgetTier(EffectsBudgetTier.ULTRA)
            app.host.applyRuntimeDeviceTierReclassification(DeviceTier.CONSTRAINED)

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.byKey("ink")) {
                    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                        GraphicsSettingsPanel(host = app.host, presetGroup = PaletteFamily.DAYLIGHT)
                    }
                }
            }
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("settings_effects_budget_badge")
                .performScrollTo()
                .assertIsDisplayed()
                .assertTextContains("Constrained tier", substring = true)
            composeRule.onNodeWithTag("settings_effects_budget_low")
                .performScrollTo()
                .assertIsEnabled()
                .assertIsSelected()
            composeRule.onNodeWithTag("settings_effects_budget_medium").performScrollTo().assertIsNotEnabled()
            composeRule.onNodeWithTag("settings_effects_budget_high").performScrollTo().assertIsNotEnabled()
            composeRule.onNodeWithTag("settings_effects_budget_ultra").performScrollTo().assertIsNotEnabled()
            composeRule.onNodeWithTag("settings_effects_budget_summary")
                .performScrollTo()
                .assertTextContains("Low", substring = true)
                .assertTextContains("6 local lights", substring = true)
            assertEquals(EffectsBudgetTier.ULTRA, app.host.effectsBudgetTier.value)
        } finally {
            app.host.setBatterySaverEnabled(prevBattery)
            app.host.setEffectsBudgetTier(prevEffectsTier)
            app.host.applyRuntimeDeviceTierReclassification(prevTier)
        }
    }

    @Test
    fun quickPrefsShowsLightsCapBadgeEffectiveValueAndEffectsBudgetDynamicSummary() {
        val app = appWithSettledRenderProbe()
        val prevTier = app.host.deviceTierState.value
        val prevBattery = app.host.batterySaverEnabled.value
        val prevEffectsTier = app.host.effectsBudgetTier.value
        val prevMaxLights = app.host.maxLocalLights.value
        try {
            app.host.applyRuntimeDeviceTierReclassification(DeviceTier.STANDARD)
            app.host.setBatterySaverEnabled(false)
            app.host.renderEngineBackend.value = RenderEngineBackend.OPENGL_ES
            app.host.renderBackendStatus.value = RenderBackendProbe.evaluatePreFlight(
                requested = RenderEngineBackend.OPENGL_ES,
                glesMajor = 3,
                glesMinor = 2,
                filamentApiPreference = FilamentGraphicsApi.AUTO,
            )
            app.host.setEffectsBudgetTier(EffectsBudgetTier.MEDIUM)
            app.host.setMaxLocalLights(24)

            val pinned = listOf(
                QuickPrefsPinnedControl(id = "pin_max_local_lights", prefKey = "max_local_lights"),
                QuickPrefsPinnedControl(id = "pin_effects_budget_tier", prefKey = "effects_budget_tier"),
            )

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.byKey("ink")) {
                    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                        PinnedQuickPrefsSection(host = app.host, pinnedControls = pinned)
                    }
                }
            }
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("quick_prefs_pinned_max_local_lights_governor_badge")
                .performScrollTo()
                .assertIsDisplayed()
                .assertTextContains("Hardware limit", substring = true)
            composeRule.onNodeWithText("24 (active 12)", substring = true)
                .performScrollTo()
                .assertIsDisplayed()
            composeRule.onNodeWithText("OpenGL ES limits Med effects to 12 local lights", substring = true)
                .performScrollTo()
                .assertIsDisplayed()

            app.host.setBatterySaverEnabled(true)
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("quick_prefs_pinned_max_local_lights_governor_badge")
                .performScrollTo()
                .assertTextContains("Battery Saver", substring = true)
            composeRule.onNodeWithText("24 (active 3)", substring = true)
                .performScrollTo()
                .assertIsDisplayed()
            composeRule.onNodeWithTag("quick_prefs_pinned_effects_budget_tier_governor_badge")
                .performScrollTo()
                .assertTextContains("Battery Saver", substring = true)
            composeRule.onNodeWithTag("quick_prefs_pinned_effects_budget_tier_low")
                .performScrollTo()
                .assertIsEnabled()
            composeRule.onNodeWithTag("quick_prefs_pinned_effects_budget_tier_medium")
                .performScrollTo()
                .assertIsNotEnabled()
            composeRule.onNodeWithText("Capped at Low (3 local lights) while Battery Saver is active", substring = true)
                .performScrollTo()
                .assertIsDisplayed()
            assertEquals(EffectsBudgetTier.MEDIUM, app.host.effectsBudgetTier.value)
            assertEquals(24, app.host.maxLocalLights.value)
        } finally {
            app.host.setBatterySaverEnabled(prevBattery)
            app.host.setEffectsBudgetTier(prevEffectsTier)
            app.host.setMaxLocalLights(prevMaxLights)
            app.host.applyRuntimeDeviceTierReclassification(prevTier)
        }
    }
}
