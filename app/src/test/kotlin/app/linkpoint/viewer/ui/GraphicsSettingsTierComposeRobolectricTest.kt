package app.linkpoint.viewer.ui

import android.app.Application
import android.content.Context
import android.os.PowerManager
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceHardwareProfile
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.batterySaverEnabled
import app.linkpoint.viewer.data.dynamicResolutionEnabled
import app.linkpoint.viewer.data.predictiveTexturePreloading
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.PaletteFamily
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.world.AntiAliasingMode
import app.linkpoint.viewer.world.DevicePowerDisplayMonitor
import app.linkpoint.viewer.world.GraphicsPreset
import app.linkpoint.viewer.world.RenderBackendStatus
import app.linkpoint.viewer.world.RenderEngineBackend
import app.linkpoint.viewer.world.RenderSettingBounds
import app.linkpoint.viewer.world.SnapshotFormat
import app.linkpoint.viewer.world.SsaoQuality
import app.linkpoint.viewer.world.VulkanCapabilityInfo
import app.linkpoint.viewer.world.WorldRenderOptimization
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows

@RunWith(RobolectricTestRunner::class)
class GraphicsSettingsTierComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val createdHosts = mutableListOf<ViewerHost>()

    @After
    fun tearDown() {
        for (host in createdHosts) {
            host.close()
        }
        createdHosts.clear()
    }

    private fun createHostForTier(
        prefsName: String,
        tier: DeviceTier,
        isLowRamDevice: Boolean = false,
    ): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val host = ViewerHost(app, Prefs(sp, DeviceTierDefaults.forTier(tier)))
        val _ = createdHosts.add(host)
        runBlocking<Unit> {
            host.renderBackendProbeJob?.join()
        }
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

    @Test
    fun freshStandardInstallMatchesMidPresetAndSelectsMidChip() {
        val host = createHostForTier("graphics_standard_mid_preset", DeviceTier.STANDARD)
        assertEquals(GraphicsPreset.MID, WorldRenderOptimization.matchingPreset(host.currentGraphicsSnapshot()))

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    GraphicsSettingsPanel(host = host, presetGroup = PaletteFamily.ALL)
                }
            }
        }

        val _ = composeRule.onNodeWithText("Mid ·", substring = true).assertExists()
        composeRule.onNodeWithText("Custom (~Mid)", substring = true).assertDoesNotExist()
        val midChip = composeRule.onNodeWithTag("settings_graphics_preset_mid")
        val _ = midChip.performScrollTo()
        val _ = midChip.assertIsSelected()
    }

    @Test
    fun constrainedDeviceGatesDynamicResolutionAndPostFxInGraphicsSettingsPanel() {
        val host = createHostForTier("graphics_constrained_gating", DeviceTier.CONSTRAINED)
        host.renderBackendStatus.value = RenderBackendStatus(
            requestedBackend = RenderEngineBackend.FILAMENT,
            activeBackend = RenderEngineBackend.FILAMENT,
            detectedGlesMajor = 3,
            detectedGlesMinor = 2,
        )
        // Store user-enabled values to verify UI gating does not mutate stored preferences.
        host.setDynamicResolutionEnabled(false)
        host.setDynamicSkyIbl(true)
        host.setGlowOn(true)
        host.setAntiAliasingMode(AntiAliasingMode.TAA)
        host.setSsaoQuality(SsaoQuality.HIGH)
        host.setSsrEnabled(true)
        host.setAuroraGodRaysEnabled(true)
        host.auroraWeather.setAuroraSkyEnabled(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    GraphicsSettingsPanel(host = host, presetGroup = PaletteFamily.ALL)
                }
            }
        }

        val dynRes = composeRule.onNodeWithTag("settings_dynamic_res_toggle")
        val _ = dynRes.performScrollTo()
        val _ = dynRes.assertIsOn()
        val _ = dynRes.assertIsNotEnabled()
        val _ = dynRes.assertTextContains("Constrained tier", substring = true)
        val _ = dynRes.assertTextContains("55%–80%", substring = true)

        val _ = composeRule.onNodeWithText("Custom Graphics Settings").performScrollTo()
        val lightingTab = composeRule.onNodeWithTag("settings_graphics_tab_lighting")
        val _ = lightingTab.performScrollTo()
        val _ = lightingTab.performClick()
        composeRule.waitForIdle()

        val glowToggle = composeRule.onNodeWithTag("settings_glow_toggle")
        val _ = glowToggle.performScrollTo()
        val _ = glowToggle.assertIsOff()
        val _ = glowToggle.assertIsNotEnabled()
        val _ = glowToggle.assertTextContains("Constrained tier", substring = true)

        val _ = composeRule.onNodeWithText("Ambient Occlusion (SSAO)").performScrollTo()
        val aaNone = composeRule.onNodeWithTag("settings_aa_none")
        val _ = aaNone.performScrollTo()
        val _ = aaNone.assertIsEnabled()
        val _ = aaNone.assertIsSelected()

        val aaFxaa = composeRule.onNodeWithTag("settings_aa_fxaa")
        val _ = aaFxaa.performScrollTo()
        val _ = aaFxaa.assertIsEnabled()
        val _ = aaFxaa.performClick()
        composeRule.waitForIdle()
        assertEquals(AntiAliasingMode.FXAA, host.antiAliasingMode.value)
        val _ = aaFxaa.assertIsSelected()

        val aaTaa = composeRule.onNodeWithTag("settings_aa_taa")
        val _ = aaTaa.performScrollTo()
        val _ = aaTaa.assertIsNotEnabled()

        val aaMsaa = composeRule.onNodeWithTag("settings_aa_msaa_4x")
        val _ = aaMsaa.performScrollTo()
        val _ = aaMsaa.assertIsNotEnabled()

        val ssaoOff = composeRule.onNodeWithTag("settings_ssao_off")
        val _ = ssaoOff.performScrollTo()
        val _ = ssaoOff.assertIsNotEnabled()
        val _ = ssaoOff.assertIsSelected()

        val ssaoHigh = composeRule.onNodeWithTag("settings_ssao_high")
        val _ = ssaoHigh.performScrollTo()
        val _ = ssaoHigh.assertIsNotEnabled()

        val ssrToggle = composeRule.onNodeWithTag("settings_ssr_toggle")
        val _ = ssrToggle.performScrollTo()
        val _ = ssrToggle.assertIsOff()
        val _ = ssrToggle.assertIsNotEnabled()

        val godRaysToggle = composeRule.onNodeWithTag("settings_god_rays_toggle")
        val _ = godRaysToggle.performScrollTo()
        val _ = godRaysToggle.assertIsOff()
        val _ = godRaysToggle.assertIsNotEnabled()
        composeRule.onNodeWithTag("settings_god_rays_intensity").assertDoesNotExist()

        val skyAuroraToggle = composeRule.onNodeWithTag("settings_sky_aurora_toggle")
        val _ = skyAuroraToggle.performScrollTo()
        val _ = skyAuroraToggle.assertIsOff()
        val _ = skyAuroraToggle.assertIsNotEnabled()
        composeRule.onNodeWithTag("settings_sky_aurora_intensity").assertDoesNotExist()

        val bloomSlider = composeRule.onNodeWithTag("settings_bloom_strength_slider")
        val _ = bloomSlider.performScrollTo()
        val _ = bloomSlider.assertIsNotEnabled()

        // Verify stored preferences were preserved without mutation.
        assertFalse(host.dynamicResolutionEnabled.value)
        assertTrue(host.glowOn.value)
        assertEquals(SsaoQuality.HIGH, host.ssaoQuality.value)
        assertTrue(host.ssrEnabled.value)
        assertTrue(host.auroraSettings.value.godRaysEnabled)
        assertTrue(host.auroraSettings.value.skyAuroraEnabled)
    }

    @Test
    fun constrainedDeviceGatesPostFxAndQualityOverridesInPhototoolsDrawer() {
        val host = createHostForTier("phototools_constrained_gating", DeviceTier.CONSTRAINED)
        host.renderBackendStatus.value = RenderBackendStatus(
            requestedBackend = RenderEngineBackend.FILAMENT,
            activeBackend = RenderEngineBackend.FILAMENT,
            detectedGlesMajor = 3,
            detectedGlesMinor = 2,
        )
        host.setDynamicSkyIbl(true)
        host.setGlowOn(true)
        host.setAntiAliasingMode(AntiAliasingMode.MSAA_4X)
        host.setSsaoQuality(SsaoQuality.MEDIUM)
        host.setSsrEnabled(true)
        host.setAuroraGodRaysEnabled(true)
        host.auroraWeather.setAuroraSkyEnabled(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                PhototoolsDrawer(
                    host = host,
                    cameraRig = null,
                )
            }
        }

        val _ = composeRule.onNodeWithTag("phototools_tab_environment").performClick()
        composeRule.waitForIdle()

        val postFxNotice = composeRule.onNodeWithTag("phototools_postfx_cap_notice")
        val _ = postFxNotice.performScrollTo()
        val _ = postFxNotice.assertTextContains("Constrained device tier", substring = true)

        val previewChip = composeRule.onNodeWithTag("phototools_aurora_preview")
        val _ = previewChip.performScrollTo()
        val _ = previewChip.assertIsNotEnabled()

        val godRaysSlider = composeRule.onNodeWithTag("phototools_god_rays_slider")
        val _ = godRaysSlider.performScrollTo()
        val _ = godRaysSlider.assertIsNotEnabled()

        val skyAuroraSlider = composeRule.onNodeWithTag("phototools_aurora_intensity")
        val _ = skyAuroraSlider.performScrollTo()
        val _ = skyAuroraSlider.assertIsNotEnabled()

        val bloomSlider = composeRule.onNodeWithTag("phototools_bloom_strength")
        val _ = bloomSlider.performScrollTo()
        val _ = bloomSlider.assertIsNotEnabled()

        val _ = composeRule.onNodeWithTag("phototools_tab_look").performClick()
        composeRule.waitForIdle()

        val qualityNote = composeRule.onNodeWithTag("phototools_quality_overrides_note")
        val _ = qualityNote.performScrollTo()
        val _ = qualityNote.assertTextContains("Constrained device tier", substring = true)

        val aaNone = composeRule.onNodeWithTag("phototools_aa_none")
        val _ = aaNone.performScrollTo()
        val _ = aaNone.assertIsEnabled()
        val _ = aaNone.assertIsSelected()

        val aaFxaa = composeRule.onNodeWithTag("phototools_aa_fxaa")
        val _ = aaFxaa.performScrollTo()
        val _ = aaFxaa.assertIsEnabled()

        val aaTaa = composeRule.onNodeWithTag("phototools_aa_taa")
        val _ = aaTaa.performScrollTo()
        val _ = aaTaa.assertIsNotEnabled()

        val aaMsaa = composeRule.onNodeWithTag("phototools_aa_msaa_4x")
        val _ = aaMsaa.performScrollTo()
        val _ = aaMsaa.assertIsNotEnabled()

        val ssaoMedium = composeRule.onNodeWithTag("phototools_ssao_medium")
        val _ = ssaoMedium.performScrollTo()
        val _ = ssaoMedium.assertIsNotEnabled()

        val ssrSwitch = composeRule.onNodeWithTag("phototools_ssr_switch")
        val _ = ssrSwitch.performScrollTo()
        val _ = ssrSwitch.assertIsOff()
        val _ = ssrSwitch.assertIsNotEnabled()

        // Stored preferences remain untouched.
        assertTrue(host.glowOn.value)
        assertEquals(AntiAliasingMode.MSAA_4X, host.antiAliasingMode.value)
        assertEquals(SsaoQuality.MEDIUM, host.ssaoQuality.value)
        assertTrue(host.ssrEnabled.value)
    }

    @Test
    fun pbrMaterialsToggleUpdatesPreferenceOnVulkan12AndAutoDisablesOnVulkanBelow12() {
        val host = createHostForTier("graphics_pbr_toggle_vulkan_policy", DeviceTier.STANDARD)
        host.renderBackendStatus.value = RenderBackendStatus(
            requestedBackend = RenderEngineBackend.FILAMENT,
            activeBackend = RenderEngineBackend.FILAMENT,
            detectedGlesMajor = 3,
            detectedGlesMinor = 2,
            vulkanCapability = VulkanCapabilityInfo(
                supported = true,
                major = 1,
                minor = 2,
                patch = 0,
                hardwareLevel = 1,
                sdkInt = 33,
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    GraphicsSettingsPanel(host = host, presetGroup = PaletteFamily.ALL)
                }
            }
        }

        val pbrSwitch = composeRule.onNodeWithTag("settings_pbr_materials_toggle")
        val _ = pbrSwitch.performScrollTo()
        val _ = pbrSwitch.assertIsEnabled()
        val _ = pbrSwitch.assertIsOn()

        // User toggles PBR off on Vulkan 1.2+ -> persists to host and Prefs.
        val _ = pbrSwitch.performClick()
        composeRule.waitForIdle()
        assertFalse(host.pbrMaterialsEnabled.value)
        val _ = pbrSwitch.assertIsOff()

        // User toggles PBR back on.
        val _ = pbrSwitch.performClick()
        composeRule.waitForIdle()
        assertTrue(host.pbrMaterialsEnabled.value)
        val _ = pbrSwitch.assertIsOn()

        // Simulate Samsung A53B Vulkan 1.1.2 capability on active Filament Vulkan -> auto-disabled with badge and version label,
        // without mutating stored user preference.
        composeRule.runOnUiThread {
            host.renderBackendStatus.value = host.renderBackendStatus.value.copy(
                activeFilamentApi = app.linkpoint.viewer.world.FilamentBackendApi.VULKAN,
                vulkanCapability = VulkanCapabilityInfo(
                    supported = true,
                    major = 1,
                    minor = 1,
                    patch = 2,
                    hardwareLevel = 1,
                    sdkInt = 33,
                ),
            )
        }
        composeRule.waitForIdle()

        val _ = pbrSwitch.assertIsNotEnabled()
        val _ = pbrSwitch.assertIsOff()
        val _ = pbrSwitch.assertTextContains("Vulkan < 1.2", substring = true)
        val _ = pbrSwitch.assertTextContains("Vulkan 1.1.2", substring = true)
        assertTrue("Auto-disable on Vulkan < 1.2 must not mutate stored user preference", host.pbrMaterialsEnabled.value)

        // Switching the same Vulkan 1.1.2 device to Filament OpenGL ES re-enables the PBR toggle.
        composeRule.runOnUiThread {
            host.renderBackendStatus.value = host.renderBackendStatus.value.copy(
                activeFilamentApi = app.linkpoint.viewer.world.FilamentBackendApi.OPENGL_ES,
            )
        }
        composeRule.waitForIdle()

        val _ = pbrSwitch.assertIsEnabled()
        val _ = pbrSwitch.assertIsOn()
    }

    @Test
    fun predictivePreloadAndShadowDetailGatesFollowBackendTierAndBatterySaverWithoutMutatingPrefs() {
        val host = createHostForTier("graphics_preload_shadow_gating", DeviceTier.CONSTRAINED)
        host.renderBackendStatus.value = RenderBackendStatus(
            requestedBackend = RenderEngineBackend.FILAMENT,
            activeBackend = RenderEngineBackend.FILAMENT,
            detectedGlesMajor = 3,
            detectedGlesMinor = 2,
        )
        host.setPredictiveTexturePreloading(true)
        host.setShadowDetail(2)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    GraphicsSettingsPanel(host = host, presetGroup = PaletteFamily.ALL)
                }
            }
        }

        // Filament CONSTRAINED: Predictive Texture Preloading is gated off with Constrained tier badge.
        val preloadToggle = composeRule.onNodeWithTag("settings_predictive_preload_toggle")
        val _ = preloadToggle.performScrollTo()
        val _ = preloadToggle.assertIsOff()
        val _ = preloadToggle.assertIsNotEnabled()
        val _ = preloadToggle.assertTextContains("Constrained tier", substring = true)

        // Switch to Lighting tab: Filament CONSTRAINED keeps Sun / Moon enabled and selected (clamped from 2 -> 1),
        // disables Sun / Moon + Projectors with Constrained tier badge, and keeps Shadow Scale slider visible.
        val lightingTab = composeRule.onNodeWithTag("settings_graphics_tab_lighting")
        val _ = lightingTab.performScrollTo()
        val _ = lightingTab.performClick()
        composeRule.waitForIdle()

        val shadowNone = composeRule.onNodeWithTag("settings_shadow_detail_0")
        val shadowSunMoon = composeRule.onNodeWithTag("settings_shadow_detail_1")
        val shadowProjectors = composeRule.onNodeWithTag("settings_shadow_detail_2")

        val _ = shadowSunMoon.performScrollTo()
        val _ = shadowSunMoon.assertIsEnabled()
        val _ = shadowSunMoon.assertIsSelected()
        val _ = shadowProjectors.performScrollTo()
        val _ = shadowProjectors.assertIsNotEnabled()
        val _ = shadowProjectors.assertTextContains("Constrained tier", substring = true)
        val _ = composeRule.onNodeWithTag("settings_shadow_scale_slider").performScrollTo().assertExists()

        // Enable Battery Saver on Filament CONSTRAINED: Battery Saver takes precedence over Constrained tier on Projectors,
        // while Sun / Moon stays enabled and Shadow Scale slider remains visible.
        composeRule.runOnUiThread {
            host.setBatterySaverEnabled(true)
        }
        composeRule.waitForIdle()

        val _ = shadowSunMoon.performScrollTo()
        val _ = shadowSunMoon.assertIsEnabled()
        val _ = shadowSunMoon.assertIsSelected()
        val _ = shadowProjectors.performScrollTo()
        val _ = shadowProjectors.assertIsNotEnabled()
        val _ = shadowProjectors.assertTextContains("Battery Saver", substring = true)
        val _ = composeRule.onNodeWithTag("settings_shadow_scale_slider").performScrollTo().assertExists()

        // Switch to OpenGL ES 3.0 under Battery Saver + CONSTRAINED:
        // Sun / Moon is disabled with Battery Saver badge, Projectors shows Filament only, None is selected, slider hidden.
        composeRule.runOnUiThread {
            host.renderBackendStatus.value = RenderBackendStatus(
                requestedBackend = RenderEngineBackend.OPENGL_ES,
                activeBackend = RenderEngineBackend.OPENGL_ES,
                detectedGlesMajor = 3,
                detectedGlesMinor = 2,
            )
        }
        composeRule.waitForIdle()

        val _ = shadowNone.performScrollTo()
        val _ = shadowNone.assertIsSelected()
        val _ = shadowSunMoon.performScrollTo()
        val _ = shadowSunMoon.assertIsNotEnabled()
        val _ = shadowSunMoon.assertTextContains("Battery Saver", substring = true)
        val _ = shadowProjectors.performScrollTo()
        val _ = shadowProjectors.assertIsNotEnabled()
        val _ = shadowProjectors.assertTextContains("Filament only", substring = true)
        composeRule.onNodeWithTag("settings_shadow_scale_slider").assertDoesNotExist()

        // Switch to OpenGL ES 2.0 under Battery Saver + CONSTRAINED: ES 3.0+ takes precedence over Battery Saver on Sun / Moon.
        composeRule.runOnUiThread {
            host.renderBackendStatus.value = RenderBackendStatus(
                requestedBackend = RenderEngineBackend.OPENGL_ES,
                activeBackend = RenderEngineBackend.OPENGL_ES,
                detectedGlesMajor = 2,
                detectedGlesMinor = 0,
            )
        }
        composeRule.waitForIdle()

        val _ = shadowSunMoon.performScrollTo()
        val _ = shadowSunMoon.assertIsNotEnabled()
        val _ = shadowSunMoon.assertTextContains("ES 3.0+", substring = true)
        val _ = shadowProjectors.performScrollTo()
        val _ = shadowProjectors.assertIsNotEnabled()
        val _ = shadowProjectors.assertTextContains("Filament only", substring = true)
        composeRule.onNodeWithTag("settings_shadow_scale_slider").assertDoesNotExist()

        // Stored preferences remain unmutated throughout all gating transitions.
        assertTrue(host.predictiveTexturePreloading.value)
        assertEquals(2, host.shadowDetail.value)
    }

    @Test
    fun batterySaverRestoresPredictivePreloadAndShadowDetailCleanlyOnStandardFilament() {
        val host = createHostForTier("graphics_battery_saver_restore", DeviceTier.STANDARD)
        host.renderBackendStatus.value = RenderBackendStatus(
            requestedBackend = RenderEngineBackend.FILAMENT,
            activeBackend = RenderEngineBackend.FILAMENT,
            detectedGlesMajor = 3,
            detectedGlesMinor = 2,
        )
        host.setPredictiveTexturePreloading(true)
        host.setShadowDetail(2)
        host.setBatterySaverEnabled(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    GraphicsSettingsPanel(host = host, presetGroup = PaletteFamily.ALL)
                }
            }
        }

        val preloadToggle = composeRule.onNodeWithTag("settings_predictive_preload_toggle")
        val _ = preloadToggle.performScrollTo()
        val _ = preloadToggle.assertIsOff()
        val _ = preloadToggle.assertIsNotEnabled()
        val _ = preloadToggle.assertTextContains("Battery Saver", substring = true)

        // Turning Battery Saver off restores Predictive Texture Preloading and Sun / Moon + Projectors cleanly.
        composeRule.runOnUiThread {
            host.setBatterySaverEnabled(false)
        }
        composeRule.waitForIdle()

        val _ = preloadToggle.performScrollTo()
        val _ = preloadToggle.assertIsEnabled()
        val _ = preloadToggle.assertIsOn()

        val lightingTab = composeRule.onNodeWithTag("settings_graphics_tab_lighting")
        val _ = lightingTab.performScrollTo()
        val _ = lightingTab.performClick()
        composeRule.waitForIdle()

        val shadowProjectors = composeRule.onNodeWithTag("settings_shadow_detail_2")
        val _ = shadowProjectors.performScrollTo()
        val _ = shadowProjectors.assertIsEnabled()
        val _ = shadowProjectors.assertIsSelected()
        val _ = composeRule.onNodeWithTag("settings_shadow_scale_slider").performScrollTo().assertExists()

        assertTrue(host.predictiveTexturePreloading.value)
        assertEquals(2, host.shadowDetail.value)
    }

    @Test
    fun osBatterySaverGatesGraphicsSettingsPanelWithoutEnablingInAppToggle() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val powerManager = app.getSystemService(PowerManager::class.java)!!
        Shadows.shadowOf(powerManager).setIsPowerSaveMode(true)
        try {
            val host = createHostForTier("graphics_os_battery_saver_gating", DeviceTier.STANDARD)
            host.renderBackendStatus.value = RenderBackendStatus(
                requestedBackend = RenderEngineBackend.FILAMENT,
                activeBackend = RenderEngineBackend.FILAMENT,
                detectedGlesMajor = 3,
                detectedGlesMinor = 2,
            )
            host.setBatterySaverEnabled(false)
            host.setDynamicResolutionEnabled(false)
            host.setPredictiveTexturePreloading(true)
            host.setGlowOn(true)
            host.setShadowDetail(2)
            host.displayPowerMonitor.refresh()

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.byKey("ink")) {
                    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                        GraphicsSettingsPanel(host = host, presetGroup = PaletteFamily.ALL)
                    }
                }
            }

            // Panel subtitle reflects effective Battery Saver, while in-app Battery Saver switch stays off.
            val _ = composeRule.onNodeWithText("· Battery Saver (30 FPS)", substring = true).assertExists()
            val inAppToggle = composeRule.onNodeWithTag("settings_battery_saver_toggle")
            val _ = inAppToggle.performScrollTo()
            val _ = inAppToggle.assertIsOff()

            val dynRes = composeRule.onNodeWithTag("settings_dynamic_res_toggle")
            val _ = dynRes.performScrollTo()
            val _ = dynRes.assertIsOn()
            val _ = dynRes.assertIsNotEnabled()
            val _ = dynRes.assertTextContains("Battery Saver", substring = true)

            val preloadToggle = composeRule.onNodeWithTag("settings_predictive_preload_toggle")
            val _ = preloadToggle.performScrollTo()
            val _ = preloadToggle.assertIsOff()
            val _ = preloadToggle.assertIsNotEnabled()
            val _ = preloadToggle.assertTextContains("Battery Saver", substring = true)

            val lightingTab = composeRule.onNodeWithTag("settings_graphics_tab_lighting")
            val _ = lightingTab.performScrollTo()
            val _ = lightingTab.performClick()
            composeRule.waitForIdle()

            val shadowProjectors = composeRule.onNodeWithTag("settings_shadow_detail_2")
            val _ = shadowProjectors.performScrollTo()
            val _ = shadowProjectors.assertIsNotEnabled()
            val _ = shadowProjectors.assertTextContains("Battery Saver", substring = true)

            val glowToggle = composeRule.onNodeWithTag("settings_glow_toggle")
            val _ = glowToggle.performScrollTo()
            val _ = glowToggle.assertIsOff()
            val _ = glowToggle.assertIsNotEnabled()
            val _ = glowToggle.assertTextContains("Battery Saver", substring = true)

            // Stored user preferences remain intact.
            assertFalse(host.batterySaverEnabled.value)
            assertFalse(host.dynamicResolutionEnabled.value)
            assertTrue(host.predictiveTexturePreloading.value)
            assertTrue(host.glowOn.value)
            assertEquals(2, host.shadowDetail.value)
        } finally {
            Shadows.shadowOf(powerManager).setIsPowerSaveMode(false)
        }
    }

    @Test
    fun thermalProtectionGatesGraphicsSettingsPanelAndRestoresCleanlyWhenCooled() {
        val host = createHostForTier("graphics_thermal_gating", DeviceTier.STANDARD)
        host.renderBackendStatus.value = RenderBackendStatus(
            requestedBackend = RenderEngineBackend.FILAMENT,
            activeBackend = RenderEngineBackend.FILAMENT,
            detectedGlesMajor = 3,
            detectedGlesMinor = 2,
        )
        host.setDynamicResolutionEnabled(false)
        host.setPredictiveTexturePreloading(true)
        host.setDynamicSkyIbl(true)
        host.setGlowOn(true)
        host.setAntiAliasingMode(AntiAliasingMode.TAA)
        host.setSsaoQuality(SsaoQuality.HIGH)
        host.setSsrEnabled(true)
        host.setShadowDetail(2)
        host.displayPowerMonitor.setThermalOverrideForTesting(
            DevicePowerDisplayMonitor.ThermalSensorOverride(thermalThrottling = true),
        )
        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.byKey("ink")) {
                    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                        GraphicsSettingsPanel(host = host, presetGroup = PaletteFamily.ALL)
                    }
                }
            }

            val dynRes = composeRule.onNodeWithTag("settings_dynamic_res_toggle")
            val _ = dynRes.performScrollTo()
            val _ = dynRes.assertIsOn()
            val _ = dynRes.assertIsNotEnabled()
            val _ = dynRes.assertTextContains("Thermal limit", substring = true)

            val preloadToggle = composeRule.onNodeWithTag("settings_predictive_preload_toggle")
            val _ = preloadToggle.performScrollTo()
            val _ = preloadToggle.assertIsOff()
            val _ = preloadToggle.assertIsNotEnabled()
            val _ = preloadToggle.assertTextContains("Thermal limit", substring = true)

            val lightingTab = composeRule.onNodeWithTag("settings_graphics_tab_lighting")
            val _ = lightingTab.performScrollTo()
            val _ = lightingTab.performClick()
            composeRule.waitForIdle()

            val shadowProjectors = composeRule.onNodeWithTag("settings_shadow_detail_2")
            val _ = shadowProjectors.performScrollTo()
            val _ = shadowProjectors.assertIsNotEnabled()
            val _ = shadowProjectors.assertTextContains("Thermal limit", substring = true)

            val glowToggle = composeRule.onNodeWithTag("settings_glow_toggle")
            val _ = glowToggle.performScrollTo()
            val _ = glowToggle.assertIsOff()
            val _ = glowToggle.assertIsNotEnabled()
            val _ = glowToggle.assertTextContains("Thermal limit", substring = true)

            val aaTaa = composeRule.onNodeWithTag("settings_aa_taa")
            val _ = aaTaa.performScrollTo()
            val _ = aaTaa.assertIsNotEnabled()

            val ssaoHigh = composeRule.onNodeWithTag("settings_ssao_high")
            val _ = ssaoHigh.performScrollTo()
            val _ = ssaoHigh.assertIsNotEnabled()

            val ssrToggle = composeRule.onNodeWithTag("settings_ssr_toggle")
            val _ = ssrToggle.performScrollTo()
            val _ = ssrToggle.assertIsOff()
            val _ = ssrToggle.assertIsNotEnabled()
            val _ = ssrToggle.assertTextContains("Thermal limit", substring = true)

            // Cooling down restores all controls and stored preferences automatically.
            composeRule.runOnUiThread {
                host.displayPowerMonitor.setThermalOverrideForTesting(null)
            }
            composeRule.waitForIdle()

            val _ = ssrToggle.performScrollTo()
            val _ = ssrToggle.assertIsEnabled()
            val _ = ssrToggle.assertIsOn()
            val _ = shadowProjectors.performScrollTo()
            val _ = shadowProjectors.assertIsEnabled()
            val _ = shadowProjectors.assertIsSelected()

            assertFalse(host.dynamicResolutionEnabled.value)
            assertTrue(host.predictiveTexturePreloading.value)
            assertTrue(host.glowOn.value)
            assertEquals(AntiAliasingMode.TAA, host.antiAliasingMode.value)
            assertEquals(SsaoQuality.HIGH, host.ssaoQuality.value)
            assertTrue(host.ssrEnabled.value)
            assertEquals(2, host.shadowDetail.value)
        } finally {
            host.displayPowerMonitor.setThermalOverrideForTesting(null)
        }
    }

    @Test
    fun graphicsSettingsPanelMatchesLowPresetAndSavedPresetWithPbrDisabled() {
        val host = createHostForTier("graphics_pbr_preset_matching", DeviceTier.CONSTRAINED)
        host.applyGraphicsPreset(GraphicsPreset.LOW)
        assertFalse(host.pbrMaterialsEnabled.value)
        assertEquals(GraphicsPreset.LOW, WorldRenderOptimization.matchingPreset(host.currentGraphicsSnapshot()))

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    GraphicsSettingsPanel(host = host, presetGroup = PaletteFamily.ALL)
                }
            }
        }

        val _ = composeRule.onNodeWithText("Low ·", substring = true).assertExists()
        composeRule.onNodeWithText("Custom (~Low)", substring = true).assertDoesNotExist()
        val lowChip = composeRule.onNodeWithTag("settings_graphics_preset_low")
        val _ = lowChip.performScrollTo()
        val _ = lowChip.assertIsSelected()

        // Saving a custom profile with pbrMaterialsEnabled = false matches the saved preset label.
        composeRule.runOnUiThread {
            host.setDrawDistanceMeters(80f)
            host.setPbrMaterialsEnabled(false)
            val _ = host.saveGraphicsPreset("Constrained No-PBR")
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithText("Preset: Constrained No-PBR ·", substring = true).assertExists()

        // Flipping pbrMaterialsEnabled away from the saved preset drops the saved-preset match.
        composeRule.runOnUiThread {
            host.setPbrMaterialsEnabled(true)
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Preset: Constrained No-PBR ·", substring = true).assertDoesNotExist()
    }

    @Test
    fun phototoolsDrawerGatesUltraHdrAndPostFxUnderOsBatterySaverAndThermalProtection() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val powerManager = app.getSystemService(PowerManager::class.java)!!
        val host = createHostForTier("phototools_power_thermal_gating", DeviceTier.STANDARD)
        host.renderBackendStatus.value = RenderBackendStatus(
            requestedBackend = RenderEngineBackend.FILAMENT,
            activeBackend = RenderEngineBackend.FILAMENT,
            detectedGlesMajor = 3,
            detectedGlesMinor = 2,
        )
        host.setBatterySaverEnabled(false)
        host.setDynamicSkyIbl(true)
        host.setGlowOn(true)
        host.setAntiAliasingMode(AntiAliasingMode.TAA)
        host.setSsaoQuality(SsaoQuality.HIGH)
        host.setSsrEnabled(true)

        Shadows.shadowOf(powerManager).setIsPowerSaveMode(true)
        host.displayPowerMonitor.refresh()
        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.byKey("ink")) {
                    PhototoolsDrawer(
                        host = host,
                        cameraRig = null,
                        selectedFormat = SnapshotFormat.ULTRA_HDR,
                    )
                }
            }
            composeRule.waitForIdle()

            // Under OS Battery Saver: Ultra HDR is hidden/clamped to JPEG and chip shows Battery Saver.
            composeRule.onNodeWithTag("phototools_fmt_ultra_hdr").assertDoesNotExist()
            val jpegChip = composeRule.onNodeWithTag("phototools_fmt_jpeg")
            val _ = jpegChip.performScrollTo()
            val _ = jpegChip.assertIsSelected()
            val capChip = composeRule.onNodeWithTag("phototools_backend_capability_chip")
            val _ = capChip.performScrollTo()
            val _ = composeRule.onNodeWithText("Battery Saver", substring = true).assertExists()

            val _ = composeRule.onNodeWithTag("phototools_tab_environment").performClick()
            composeRule.waitForIdle()
            val postFxNotice = composeRule.onNodeWithTag("phototools_postfx_cap_notice")
            val _ = postFxNotice.performScrollTo()
            val _ = postFxNotice.assertTextContains("Battery Saver", substring = true)

            val _ = composeRule.onNodeWithTag("phototools_tab_look").performClick()
            composeRule.waitForIdle()
            val offscreenNote = composeRule.onNodeWithTag("phototools_offscreen_disabled_note")
            val _ = offscreenNote.performScrollTo()
            val _ = offscreenNote.assertTextContains("Battery Saver", substring = true)
            val qualityNote = composeRule.onNodeWithTag("phototools_quality_overrides_note")
            val _ = qualityNote.performScrollTo()
            val _ = qualityNote.assertTextContains("Battery Saver", substring = true)

            // Transition to thermal protection (with OS Battery Saver off): Ultra HDR stays clamped,
            // notices and capability chip explain thermal protection.
            composeRule.runOnUiThread {
                Shadows.shadowOf(powerManager).setIsPowerSaveMode(false)
                host.displayPowerMonitor.setThermalOverrideForTesting(
                    DevicePowerDisplayMonitor.ThermalSensorOverride(thermalThrottling = true),
                )
            }
            composeRule.waitForIdle()

            val _ = offscreenNote.performScrollTo()
            val _ = offscreenNote.assertTextContains("thermal protection", substring = true)
            val _ = qualityNote.performScrollTo()
            val _ = qualityNote.assertTextContains("thermal protection", substring = true)

            val _ = composeRule.onNodeWithTag("phototools_tab_capture").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("phototools_fmt_ultra_hdr").assertDoesNotExist()
            val _ = capChip.performScrollTo()
            val _ = composeRule.onNodeWithText("Thermal Limit", substring = true).assertExists()
        } finally {
            Shadows.shadowOf(powerManager).setIsPowerSaveMode(false)
            host.displayPowerMonitor.setThermalOverrideForTesting(null)
        }
    }

    @Test
    fun graphicsSettingsPanelPreservesAvatarOverridesByDefaultAndSupportsFullApplyAndReset() {
        val host = createHostForTier("graphics_scoped_preset_switch", DeviceTier.STANDARD)
        host.applyGraphicsPreset(GraphicsPreset.MID)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    GraphicsSettingsPanel(host = host, presetGroup = PaletteFamily.ALL)
                }
            }
        }
        composeRule.waitForIdle()

        // Exact MID initially; preserve-avatar toggle is ON by default and override notice is hidden.
        val _ = composeRule.onNodeWithText("Mid ·", substring = true).assertExists()
        val preserveToggle = composeRule.onNodeWithTag("settings_graphics_preserve_avatar_toggle")
        val _ = preserveToggle.performScrollTo()
        val _ = preserveToggle.assertIsOn()
        composeRule.onNodeWithTag("settings_graphics_avatar_override_notice").assertDoesNotExist()

        // Editing maxNonImpostorAvatars immediately switches status to Custom (~Mid) and shows override notice.
        composeRule.runOnUiThread {
            host.setGpuSkinningEnabled(false)
            host.setMaxAvatarComplexity(90_000)
            host.setMaxNonImpostorAvatars(10)
            host.setAvatarPhysicsDetail(0.8f)
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithText("Custom (~Mid) ·", substring = true).assertExists()
        val overrideNotice = composeRule.onNodeWithTag("settings_graphics_avatar_override_notice")
        val _ = overrideNotice.performScrollTo()
        val _ = overrideNotice.assertTextContains("Mid", substring = true)

        // Switching to HIGH chip with preserve-avatar ON updates world settings while keeping all 4 avatar fields.
        val highChip = composeRule.onNodeWithTag("settings_graphics_preset_high")
        val _ = highChip.performScrollTo()
        val _ = highChip.performClick()
        composeRule.waitForIdle()

        assertEquals(GraphicsPreset.HIGH.drawDistanceMeters, host.drawDistanceMeters.value, 0.01f)
        assertEquals(GraphicsPreset.HIGH.maxDrawnObjects, host.maxDrawnObjects.value)
        assertFalse(host.gpuSkinningEnabled.value)
        assertEquals(90_000, host.maxAvatarComplexity.value)
        assertEquals(10, host.maxNonImpostorAvatars.value)
        assertEquals(0.8f, host.avatarPhysicsDetail.value, 0.001f)
        val _ = composeRule.onNodeWithText("Custom (~High) ·", substring = true).assertExists()

        // Toggling preserve-avatar OFF and clicking LOW applies all 24 fields including avatar defaults.
        val _ = preserveToggle.performScrollTo()
        val _ = preserveToggle.performClick()
        composeRule.waitForIdle()
        val _ = preserveToggle.assertIsOff()

        val lowChip = composeRule.onNodeWithTag("settings_graphics_preset_low")
        val _ = lowChip.performScrollTo()
        val _ = lowChip.performClick()
        composeRule.waitForIdle()

        assertEquals(GraphicsPreset.LOW.drawDistanceMeters, host.drawDistanceMeters.value, 0.01f)
        assertEquals(GraphicsPreset.LOW.gpuSkinningEnabled, host.gpuSkinningEnabled.value)
        assertEquals(GraphicsPreset.LOW.maxAvatarComplexity, host.maxAvatarComplexity.value)
        assertEquals(RenderSettingBounds.MAX_NON_IMPOSTOR_AVATARS_AUTO, host.maxNonImpostorAvatars.value)
        assertEquals(GraphicsPreset.LOW.avatarPhysicsDetail, host.avatarPhysicsDetail.value, 0.001f)
        val _ = composeRule.onNodeWithText("Low ·", substring = true).assertExists()
        composeRule.onNodeWithTag("settings_graphics_avatar_override_notice").assertDoesNotExist()

        // Re-enable preserve-avatar, customize avatar again, and verify Reset restores all 24 fields to recommended.
        val _ = preserveToggle.performScrollTo()
        val _ = preserveToggle.performClick()
        composeRule.waitForIdle()
        composeRule.runOnUiThread {
            host.setMaxNonImpostorAvatars(6)
        }
        composeRule.waitForIdle()

        val resetBtn = composeRule.onNodeWithTag("settings_graphics_reset")
        val _ = resetBtn.performScrollTo()
        val _ = resetBtn.performClick()
        composeRule.waitForIdle()

        assertEquals(GraphicsPreset.MID, WorldRenderOptimization.matchingPreset(host.graphicsQualitySnapshot.value))
        assertEquals(RenderSettingBounds.MAX_NON_IMPOSTOR_AVATARS_AUTO, host.maxNonImpostorAvatars.value)
    }

    @Test
    fun canonicalHostSnapshotReflectsMaxNonImpostorAvatarsAndAllPreviouslyOmittedWorldFlags() {
        val host = createHostForTier("graphics_canonical_snapshot_flow", DeviceTier.STANDARD)
        host.applyGraphicsPreset(GraphicsPreset.MID)
        assertEquals(GraphicsPreset.MID, WorldRenderOptimization.matchingPreset(host.graphicsQualitySnapshot.value))

        host.setMaxNonImpostorAvatars(12)
        assertEquals(12, host.graphicsQualitySnapshot.value.maxNonImpostorAvatars)
        assertEquals(null, WorldRenderOptimization.matchingPreset(host.graphicsQualitySnapshot.value))

        host.applyGraphicsPreset(GraphicsPreset.MID)
        host.setKeepWorldSceneInBackground(false)
        assertFalse(host.graphicsQualitySnapshot.value.keepWorldSceneInBackground)
        assertEquals(null, WorldRenderOptimization.matchingPreset(host.graphicsQualitySnapshot.value))

        host.applyGraphicsPreset(GraphicsPreset.MID)
        host.setPredictiveTexturePreloading(false)
        assertFalse(host.graphicsQualitySnapshot.value.predictiveTexturePreloading)
        assertEquals(null, WorldRenderOptimization.matchingPreset(host.graphicsQualitySnapshot.value))

        host.applyGraphicsPreset(GraphicsPreset.MID)
        host.setAuroraGodRaysEnabled(false)
        assertFalse(host.graphicsQualitySnapshot.value.auroraGodRaysEnabled)
        assertEquals(null, WorldRenderOptimization.matchingPreset(host.graphicsQualitySnapshot.value))

        host.applyGraphicsPreset(GraphicsPreset.MID)
        host.auroraWeather.setAuroraSkyEnabled(false)
        assertFalse(host.graphicsQualitySnapshot.value.auroraSkyEnabled)
        assertEquals(null, WorldRenderOptimization.matchingPreset(host.graphicsQualitySnapshot.value))

        host.applyGraphicsPreset(GraphicsPreset.MID)
        host.setPbrMaterialsEnabled(false)
        assertFalse(host.graphicsQualitySnapshot.value.pbrMaterialsEnabled)
        assertEquals(null, WorldRenderOptimization.matchingPreset(host.graphicsQualitySnapshot.value))
    }
}
