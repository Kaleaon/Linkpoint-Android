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
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.env.PhototoolsWaterPresets
import app.linkpoint.core.env.WeatherPreset
import app.linkpoint.core.scene.CinematicLookSettings
import app.linkpoint.core.scene.LiveSplitWipeAvailability
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.world.CameraPassthroughState
import app.linkpoint.viewer.world.RenderBackendStatus
import app.linkpoint.viewer.world.RenderEngineBackend
import app.linkpoint.viewer.world.WorldStats
import app.linkpoint.viewer.world.shared.BudgetTier
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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
        host.setGlowOn(true)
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
            "phototools_water_prev",
            "phototools_water_next",
            "phototools_water_region",
            "phototools_water_default",
            "phototools_water_clear_tropical",
            "phototools_water_glass_calm",
            "phototools_water_deep_ocean",
            "phototools_water_murky",
            "phototools_pause_clouds",
            "phototools_aurora_preview",
            "phototools_god_rays_slider",
            "phototools_aurora_intensity",
            "phototools_fog_density",
            "phototools_bloom_strength",
            "phototools_bloom_lens_flare",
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

    @Test
    fun waterPresetControlsPreserveWaterAcrossSkyChangesAndPauseCloudsToggles() {
        val host = createHost()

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
                        envLockedByRlva = false,
                        showMyEnvironments = false,
                        onShowMyEnvironmentsChange = {},
                        onOpenEepEditor = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Selecting a water preset updates state, label, and fixed environment water.
        val _ = composeRule.onNodeWithTag("phototools_water_clear_tropical").performScrollTo().performClick()
        composeRule.waitForIdle()

        assertEquals(PhototoolsWaterPresets.CLEAR_TROPICAL, host.phototoolsSkyState.value.activeWaterPreset)
        val _ = composeRule.onNodeWithTag("phototools_water_active_label").assertTextEquals("Clear Tropical")
        val clearTropical = PhototoolsWaterPresets.clearTropicalWater()
        assertTrue(host.session.environment.value.isFixed)
        val sampleAfterWater = host.session.environment.value.sample(0.0)
        assertEquals(clearTropical.fogDensity, sampleAfterWater.water.fogDensity, 1e-6)

        // Next/previous steppers step cyclically through the water presets.
        val _ = composeRule.onNodeWithTag("phototools_water_next").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(PhototoolsWaterPresets.GLASS_CALM, host.phototoolsSkyState.value.activeWaterPreset)
        val _ = composeRule.onNodeWithTag("phototools_water_active_label").assertTextEquals("Glass Calm")

        val _ = composeRule.onNodeWithTag("phototools_water_prev").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(PhototoolsWaterPresets.CLEAR_TROPICAL, host.phototoolsSkyState.value.activeWaterPreset)

        // Switching sky preset preserves the active Clear Tropical water instead of resetting to Env.DEFAULT_WATER.
        val _ = composeRule.onNodeWithTag("phototools_eep_golden_hour").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals("Golden Hour", host.phototoolsSkyState.value.activePreset)
        assertEquals(PhototoolsWaterPresets.CLEAR_TROPICAL, host.phototoolsSkyState.value.activeWaterPreset)
        assertTrue(host.session.environment.value.isFixed)
        val sampleAfterSky = host.session.environment.value.sample(0.0)
        assertEquals(clearTropical.fogDensity, sampleAfterSky.water.fogDensity, 1e-6)
        assertEquals(clearTropical.fogColor[1], sampleAfterSky.water.fogColor[1], 1e-6)

        // Returning sky to Region while water is still Clear Tropical keeps the water override active.
        val _ = composeRule.onNodeWithTag("phototools_eep_region").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals("Region", host.phototoolsSkyState.value.activePreset)
        assertTrue(host.session.environment.value.isFixed)
        assertEquals(clearTropical.fogDensity, host.session.environment.value.sample(0.0).water.fogDensity, 1e-6)

        // Returning water to Region when sky is also Region clears the fixed environment so day cycles resume.
        val _ = composeRule.onNodeWithTag("phototools_water_region").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(PhototoolsWaterPresets.REGION, host.phototoolsSkyState.value.activeWaterPreset)
        assertFalse(host.session.environment.value.isFixed)

        // Pause Clouds switch toggles auroraSettings.cloudsPaused.
        assertFalse(host.auroraSettings.value.cloudsPaused)
        val _ = composeRule.onNodeWithTag("phototools_pause_clouds").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertTrue(host.auroraSettings.value.cloudsPaused)

        val _ = composeRule.onNodeWithTag("phototools_pause_clouds").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertFalse(host.auroraSettings.value.cloudsPaused)
    }

    @Test
    fun envLockedByRlvaDisablesLookTabControlsAndShowsBannerWhilePreservingPresetSaveAndDelete() {
        val host = createHost()
        host.auroraWeather.saveCurrentLookPreset("Saved Portrait")
        val savedPresetId = host.savedLookPresets.value.single().id
        var envLocked by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val labels = rememberRenderBackendLabels()
                val status = RenderBackendStatus(
                    requestedBackend = RenderEngineBackend.FILAMENT,
                    activeBackend = RenderEngineBackend.FILAMENT,
                )
                val controlCap = resolveGraphicsControlCapabilities(
                    status = status,
                    deviceTier = DeviceTier.STANDARD,
                    batterySaverEnabled = false,
                    labels = labels,
                    thermalProtectionActive = false,
                )
                val backendCapability = resolvePhototoolsBackendCapability(
                    status = status,
                    batterySaverEnabled = false,
                    thermalProtectionActive = false,
                )
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    PhototoolsLookTabContent(
                        host = host,
                        controlCap = controlCap,
                        backendCapability = backendCapability,
                        offscreenPostEnabled = true,
                        envLockedByRlva = envLocked,
                        liveSplitAvailability = LiveSplitWipeAvailability(available = false),
                        lookPresetName = "New Look",
                        onLookPresetNameChange = {},
                        studioLightThermalCapActive = false,
                        liveDofFocusDistanceMeters = null,
                        liveDofFocusDistanceMetersFlow = null,
                        cameraPassthroughState = CameraPassthroughState(),
                        cameraPassthroughNotice = null,
                        onSelectStudioBackdrop = null,
                        onToggleCameraPassthroughLens = {},
                        onRecenterCameraPassthrough = {},
                        onToggleLiveLightMatch = {},
                        onResetArCoreAnchor = {},
                        expandedAccordions = setOf("look_grading", "look_dof", "look_vignette", "look_studio"),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val gatedLookTags = listOf(
            "phototools_look_golden_film",
            "phototools_tone_aces",
            "phototools_exposure",
            "phototools_saved_look_$savedPresetId",
            "phototools_dof_switch",
            "phototools_vignette_switch",
            "phototools_isolate_self",
            "phototools_backdrop_studio_white",
            "phototools_studio_light",
        )

        val _ = composeRule.onNodeWithTag("phototools_look_rlva_env_locked").assertExists()
        for (tag in gatedLookTags) {
            val _ = composeRule.onNodeWithTag(tag).performScrollTo().assertIsNotEnabled()
        }
        val _ = composeRule.onNodeWithTag("phototools_save_look_button").performScrollTo().assertIsEnabled()
        val _ = composeRule.onNodeWithTag("phototools_delete_look_$savedPresetId").performScrollTo().assertIsEnabled()

        composeRule.runOnIdle {
            envLocked = false
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("phototools_look_rlva_env_locked").assertDoesNotExist()
        for (tag in gatedLookTags) {
            val _ = composeRule.onNodeWithTag(tag).performScrollTo().assertIsEnabled()
        }
    }

    @Test
    fun postFxBlockDisablesLookControlsAndSavedLookChipsWhilePreservingStudioControlsAndDeletion() {
        val host = createHost()
        host.auroraWeather.saveCurrentLookPreset("Saved Portrait")
        val savedPresetId = host.savedLookPresets.value.single().id
        var deviceTier by mutableStateOf(DeviceTier.CONSTRAINED)
        var thermalPreThrottle by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val labels = rememberRenderBackendLabels()
                val status = RenderBackendStatus(
                    requestedBackend = RenderEngineBackend.FILAMENT,
                    activeBackend = RenderEngineBackend.FILAMENT,
                    detectedGlesMajor = 3,
                    detectedGlesMinor = 2,
                )
                val controlCap = resolveGraphicsControlCapabilities(
                    status = status,
                    deviceTier = deviceTier,
                    batterySaverEnabled = false,
                    labels = labels,
                    thermalProtectionActive = false,
                )
                val backendCapability = resolvePhototoolsBackendCapability(
                    status = status,
                    batterySaverEnabled = false,
                    thermalProtectionActive = false,
                    deviceTier = deviceTier,
                    thermalPreThrottle = thermalPreThrottle,
                )
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    PhototoolsLookTabContent(
                        host = host,
                        controlCap = controlCap,
                        backendCapability = backendCapability,
                        offscreenPostEnabled = backendCapability.gradingAndDofEnabled,
                        envLockedByRlva = false,
                        liveSplitAvailability = LiveSplitWipeAvailability(available = false),
                        lookPresetName = "New Look",
                        onLookPresetNameChange = {},
                        studioLightThermalCapActive = false,
                        liveDofFocusDistanceMeters = null,
                        liveDofFocusDistanceMetersFlow = null,
                        cameraPassthroughState = CameraPassthroughState(),
                        cameraPassthroughNotice = null,
                        onSelectStudioBackdrop = null,
                        onToggleCameraPassthroughLens = {},
                        onRecenterCameraPassthrough = {},
                        onToggleLiveLightMatch = {},
                        onResetArCoreAnchor = {},
                        expandedAccordions = setOf("look_grading", "look_dof", "look_vignette", "look_studio"),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val postFxTags = listOf(
            "phototools_look_golden_film",
            "phototools_tone_aces",
            "phototools_exposure",
            "phototools_saved_look_$savedPresetId",
            "phototools_dof_switch",
            "phototools_vignette_switch",
        )
        val studioTags = listOf(
            "phototools_isolate_self",
            "phototools_backdrop_studio_white",
            "phototools_studio_light",
            "phototools_delete_look_$savedPresetId",
        )

        // Constrained device tier pauses post-FX and Saved Look chips while keeping Studio controls & delete active.
        val _ = composeRule.onNodeWithTag("phototools_offscreen_disabled_note")
            .performScrollTo()
            .assertTextContains("constrained devices", substring = true)
        for (tag in postFxTags) {
            val _ = composeRule.onNodeWithTag(tag).performScrollTo().assertIsNotEnabled()
        }
        for (tag in studioTags) {
            val _ = composeRule.onNodeWithTag(tag).performScrollTo().assertIsEnabled()
        }

        // Thermal pre-throttle on STANDARD tier pauses post-FX with the matching note.
        composeRule.runOnIdle {
            deviceTier = DeviceTier.STANDARD
            thermalPreThrottle = true
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("phototools_offscreen_disabled_note")
            .performScrollTo()
            .assertTextContains("thermal pre-throttle", substring = true)
        for (tag in postFxTags) {
            val _ = composeRule.onNodeWithTag(tag).performScrollTo().assertIsNotEnabled()
        }
        for (tag in studioTags) {
            val _ = composeRule.onNodeWithTag(tag).performScrollTo().assertIsEnabled()
        }

        // Returning to normal thermal headroom on STANDARD tier re-enables all Look controls & Saved Look chips.
        composeRule.runOnIdle {
            thermalPreThrottle = false
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("phototools_offscreen_disabled_note").assertDoesNotExist()
        for (tag in postFxTags + studioTags) {
            val _ = composeRule.onNodeWithTag(tag).performScrollTo().assertIsEnabled()
        }
    }

    @Test
    fun governorConserveGatesLookControlsPerBackendAndRestoresSavedSettingsOnRecovery() {
        val host = createHost()
        val savedLook = CinematicLookSettings(
            exposureEv = 0.75f,
            dofEnabled = true,
            vignetteEnabled = true,
        )
        host.auroraWeather.updateCinematicLook(savedLook)
        host.auroraWeather.saveCurrentLookPreset("Conserve Test Look")
        val savedPresetId = host.savedLookPresets.value.single().id

        var activeBackend by mutableStateOf(RenderEngineBackend.FILAMENT)
        var governorTier by mutableStateOf<BudgetTier?>(BudgetTier.CONSERVE)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val labels = rememberRenderBackendLabels()
                val status = RenderBackendStatus(
                    requestedBackend = activeBackend,
                    activeBackend = activeBackend,
                    detectedGlesMajor = 3,
                    detectedGlesMinor = if (activeBackend == RenderEngineBackend.FILAMENT) 2 else 0,
                )
                val controlCap = resolveGraphicsControlCapabilities(
                    status = status,
                    deviceTier = DeviceTier.STANDARD,
                    batterySaverEnabled = false,
                    labels = labels,
                    thermalProtectionActive = false,
                    governorBudgetTier = governorTier,
                )
                val backendCapability = resolvePhototoolsBackendCapability(
                    status = status,
                    batterySaverEnabled = false,
                    thermalProtectionActive = false,
                    deviceTier = DeviceTier.STANDARD,
                    governorBudgetTier = governorTier,
                )
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    PhototoolsLookTabContent(
                        host = host,
                        controlCap = controlCap,
                        backendCapability = backendCapability,
                        offscreenPostEnabled = backendCapability.gradingAndDofEnabled,
                        envLockedByRlva = false,
                        liveSplitAvailability = LiveSplitWipeAvailability(available = false),
                        lookPresetName = "New Look",
                        onLookPresetNameChange = {},
                        studioLightThermalCapActive = false,
                        liveDofFocusDistanceMeters = null,
                        liveDofFocusDistanceMetersFlow = null,
                        cameraPassthroughState = CameraPassthroughState(),
                        cameraPassthroughNotice = null,
                        onSelectStudioBackdrop = null,
                        onToggleCameraPassthroughLens = {},
                        onRecenterCameraPassthrough = {},
                        onToggleLiveLightMatch = {},
                        onResetArCoreAnchor = {},
                        expandedAccordions = setOf("look_grading", "look_dof", "look_vignette", "look_studio"),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val colorGradingTags = listOf(
            "phototools_look_golden_film",
            "phototools_tone_aces",
            "phototools_exposure",
        )
        val optionalPostFxTags = listOf(
            "phototools_saved_look_$savedPresetId",
            "phototools_dof_switch",
            "phototools_vignette_switch",
        )
        val studioTags = listOf(
            "phototools_isolate_self",
            "phototools_backdrop_studio_white",
            "phototools_studio_light",
        )

        // Filament in CONSERVE: Color Grading & Look filters stay enabled; DoF/Vignette pause with badges & notice.
        val _ = composeRule.onNodeWithTag("phototools_look_status_badge").performScrollTo().assertExists()
        val _ = composeRule.onNodeWithTag("phototools_offscreen_disabled_note")
            .performScrollTo()
            .assertTextContains("Conserve mode", substring = true)
            .assertTextContains("Color grading", substring = true)
        composeRule.onNodeWithTag("phototools_grading_conserve_badge", useUnmergedTree = true).assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("phototools_dof_conserve_badge", useUnmergedTree = true).assertExists()
        val _ = composeRule.onNodeWithTag("phototools_vignette_conserve_badge", useUnmergedTree = true).assertExists()
        for (tag in colorGradingTags + studioTags) {
            val _ = composeRule.onNodeWithTag(tag).performScrollTo().assertIsEnabled()
        }
        for (tag in optionalPostFxTags) {
            val _ = composeRule.onNodeWithTag(tag).performScrollTo().assertIsNotEnabled()
        }

        // OpenGL ES 3.0 in CONSERVE: all offscreen Look controls pause while Studio controls remain active.
        composeRule.runOnIdle {
            activeBackend = RenderEngineBackend.OPENGL_ES
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("phototools_look_status_badge").performScrollTo().assertExists()
        val _ = composeRule.onNodeWithTag("phototools_offscreen_disabled_note")
            .performScrollTo()
            .assertTextContains("Color grading, depth of field, and vignette are paused", substring = true)
        val _ = composeRule.onNodeWithTag("phototools_grading_conserve_badge", useUnmergedTree = true).assertExists()
        val _ = composeRule.onNodeWithTag("phototools_dof_conserve_badge", useUnmergedTree = true).assertExists()
        val _ = composeRule.onNodeWithTag("phototools_vignette_conserve_badge", useUnmergedTree = true).assertExists()
        for (tag in colorGradingTags + optionalPostFxTags) {
            val _ = composeRule.onNodeWithTag(tag).performScrollTo().assertIsNotEnabled()
        }
        for (tag in studioTags) {
            val _ = composeRule.onNodeWithTag(tag).performScrollTo().assertIsEnabled()
        }

        // Exiting CONSERVE to BALANCED unlocks all Look controls without losing saved CinematicLookSettings.
        composeRule.runOnIdle {
            governorTier = BudgetTier.BALANCED
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("phototools_offscreen_disabled_note").assertDoesNotExist()
        composeRule.onNodeWithTag("phototools_grading_conserve_badge", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("phototools_dof_conserve_badge", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("phototools_vignette_conserve_badge", useUnmergedTree = true).assertDoesNotExist()
        for (tag in colorGradingTags + optionalPostFxTags + studioTags) {
            val _ = composeRule.onNodeWithTag(tag).performScrollTo().assertIsEnabled()
        }
        assertEquals(0.75f, host.cinematicLook.value.exposureEv, 0.001f)
        assertTrue(host.cinematicLook.value.dofEnabled)
        assertTrue(host.cinematicLook.value.vignetteEnabled)
    }

    @Test
    fun phototoolsDrawerDisplaysConserveCapabilityBadgeInCaptureTabFromLiveWorldStats() {
        val host = createHost()
        host.renderBackendStatus.value = RenderBackendStatus(
            requestedBackend = RenderEngineBackend.FILAMENT,
            activeBackend = RenderEngineBackend.FILAMENT,
            detectedGlesMajor = 3,
            detectedGlesMinor = 2,
        )
        host.latestWorldStats.value = WorldStats(budgetTier = BudgetTier.CONSERVE.name)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                PhototoolsDrawer(
                    host = host,
                    cameraRig = null,
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("phototools_backend_capability_chip").performScrollTo().assertExists()
        val _ = composeRule.onNodeWithText("Conserve Mode", substring = true).assertExists()

        // Transitioning to FULL updates the Capture tab badge to Full Parity.
        composeRule.runOnIdle {
            host.latestWorldStats.value = WorldStats(budgetTier = BudgetTier.FULL.name)
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("phototools_backend_capability_chip").performScrollTo().assertExists()
        val _ = composeRule.onNodeWithText("Full Parity", substring = true).assertExists()
    }
}
