package app.linkpoint.viewer.ui

import android.app.Application
import android.content.Context
import android.os.PowerManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.LayoutInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertRangeInfoEquals
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceHardwareProfile
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.diagnostics.ThermalGovernorTelemetry
import app.linkpoint.core.scene.GovernorDegradationPriority
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.batterySaverEnabled
import app.linkpoint.viewer.data.dynamicResolutionEnabled
import app.linkpoint.viewer.data.governorDegradationPriorityKey
import app.linkpoint.viewer.data.maxTextureDimension
import app.linkpoint.viewer.data.predictiveTexturePreloading
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.PaletteFamily
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.world.AndroidGameMode
import app.linkpoint.viewer.world.AntiAliasingMode
import app.linkpoint.viewer.world.AvatarPbrMaterialsMode
import app.linkpoint.viewer.world.DevicePowerDisplayMonitor
import app.linkpoint.viewer.world.GraphicsPreset
import app.linkpoint.viewer.world.RenderBackendStatus
import app.linkpoint.viewer.world.RenderEngineBackend
import app.linkpoint.viewer.world.SnapshotFormat
import app.linkpoint.viewer.world.SsaoQuality
import app.linkpoint.viewer.world.VulkanCapabilityInfo
import app.linkpoint.viewer.world.WorldRenderOptimization
import app.linkpoint.viewer.world.WorldStats
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.GraphicsMode
import kotlin.math.sqrt

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GraphicsSettingsTierComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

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
    fun constrainedDeviceKeepsMidPresetSelectedAndShowsTextureCapNotice() {
        val host = createHostForTier("graphics_constrained_mid_preset_cap", DeviceTier.CONSTRAINED)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    GraphicsSettingsPanel(host = host, presetGroup = PaletteFamily.ALL)
                }
            }
        }

        val midChip = composeRule.onNodeWithTag("settings_graphics_preset_mid")
        val _ = midChip.performScrollTo()
        val _ = midChip.performClick()
        composeRule.waitForIdle()

        assertEquals(256, host.maxTextureDimension.value)
        val _ = midChip.assertIsSelected()
        val capNotice = composeRule.onNodeWithTag("settings_graphics_texture_cap_notice")
        val _ = capNotice.performScrollTo()
        val _ = capNotice.assertIsDisplayed()
        val _ = capNotice.assertTextContains("256px", substring = true)

        val scopeAllChip = composeRule.onNodeWithTag("settings_graphics_preset_scope_all")
        val _ = scopeAllChip.performScrollTo()
        val _ = scopeAllChip.performClick()
        composeRule.waitForIdle()

        val _ = midChip.performScrollTo()
        val _ = midChip.performClick()
        composeRule.waitForIdle()

        assertEquals(256, host.maxTextureDimension.value)
        val _ = midChip.assertIsSelected()
        val _ = composeRule.onNodeWithText("Mid ·", substring = true).assertExists()
        composeRule.onNodeWithText("Custom (~Mid)", substring = true).assertDoesNotExist()
        val _ = capNotice.performScrollTo()
        val _ = capNotice.assertIsDisplayed()
        val _ = capNotice.assertTextContains("256px", substring = true)

        val lowChip = composeRule.onNodeWithTag("settings_graphics_preset_low")
        val _ = lowChip.performScrollTo()
        val _ = lowChip.performClick()
        composeRule.waitForIdle()

        val _ = lowChip.assertIsSelected()
        composeRule.onNodeWithTag("settings_graphics_texture_cap_notice").assertDoesNotExist()

        val _ = midChip.performScrollTo()
        val _ = midChip.performClick()
        composeRule.waitForIdle()
        val _ = midChip.assertIsSelected()

        composeRule.runOnUiThread {
            host.setMaxTextureDimension(128)
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithText("Custom (~Mid) ·", substring = true).assertExists()
        composeRule.onNodeWithTag("settings_graphics_texture_cap_notice").assertDoesNotExist()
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
        val _ = composeRule.onNodeWithText("Custom Graphics Settings").performScrollTo()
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
        val _ = shadowSunMoon.assertTextContains("Constrained tier", substring = true)
        val _ = shadowProjectors.performScrollTo()
        val _ = shadowProjectors.assertIsNotEnabled()
        val _ = shadowProjectors.assertTextContains("Constrained tier", substring = true)
        val _ = composeRule.onNodeWithTag("settings_shadow_scale_slider").performScrollTo().assertExists()

        // Enable Battery Saver on Filament CONSTRAINED: Battery Saver takes precedence over Constrained tier on both Sun / Moon and Projectors,
        // selecting None and hiding the Shadow Scale slider.
        composeRule.runOnUiThread {
            host.setBatterySaverEnabled(true)
        }
        composeRule.waitForIdle()

        val _ = shadowNone.performScrollTo()
        val _ = shadowNone.assertIsSelected()
        val _ = shadowSunMoon.performScrollTo()
        val _ = shadowSunMoon.assertIsNotEnabled()
        val _ = shadowSunMoon.assertTextContains("Battery Saver", substring = true)
        val _ = shadowProjectors.performScrollTo()
        val _ = shadowProjectors.assertIsNotEnabled()
        val _ = shadowProjectors.assertTextContains("Battery Saver", substring = true)
        composeRule.onNodeWithTag("settings_shadow_scale_slider").assertDoesNotExist()

        // Switch to OpenGL ES 3.0 under Battery Saver + CONSTRAINED:
        // Both Sun / Moon and Projectors are disabled with Battery Saver badge, None is selected, slider hidden.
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
        val _ = shadowProjectors.assertTextContains("Battery Saver", substring = true)
        composeRule.onNodeWithTag("settings_shadow_scale_slider").assertDoesNotExist()

        // Switch to OpenGL ES 2.0 under Battery Saver + CONSTRAINED: ES 3.0+ takes precedence over Battery Saver on both Sun / Moon and Projectors.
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
        val _ = shadowProjectors.assertTextContains("ES 3.0+", substring = true)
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

        val _ = composeRule.onNodeWithText("Custom Graphics Settings").performScrollTo()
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

            // Panel subtitle and Battery Saver switch reflect OS Power Saver (checked, disabled, badge + system summary),
            // while stored in-app Battery Saver preference stays false.
            val _ = composeRule.onNodeWithText("· Battery Saver (30 FPS)", substring = true).assertExists()
            val inAppToggle = composeRule.onNodeWithTag("settings_battery_saver_toggle")
            val _ = inAppToggle.performScrollTo()
            val _ = inAppToggle.assertIsOn()
            val _ = inAppToggle.assertIsNotEnabled()
            val _ = inAppToggle.assertTextContains("OS Power Saver", substring = true)
            val _ = inAppToggle.assertTextContains("Managed by system power saver", substring = true)

            val frameRateCapBadge = composeRule.onNodeWithTag("settings_frame_rate_cap_badge")
            val _ = frameRateCapBadge.performScrollTo()
            val _ = frameRateCapBadge.assertTextContains("OS Power Saver", substring = true)
            val frameRateCapLiveSummary = composeRule.onNodeWithTag("settings_frame_rate_cap_live_summary")
            val _ = frameRateCapLiveSummary.performScrollTo()
            val _ = frameRateCapLiveSummary.assertTextContains("Live target:", substring = true)
            val _ = frameRateCapLiveSummary.assertTextContains("OS Power Saver", substring = true)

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

            val _ = composeRule.onNodeWithText("Custom Graphics Settings").performScrollTo()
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

            // Switching from OS Power Saver to Android Game Mode Battery updates badge + summary without mutating pref.
            Shadows.shadowOf(powerManager).setIsPowerSaveMode(false)
            try {
                composeRule.runOnUiThread {
                    host.displayPowerMonitor.setGameModeOverrideForTesting(AndroidGameMode.BATTERY)
                    host.displayPowerMonitor.refresh()
                }
                composeRule.waitForIdle()

                val _ = inAppToggle.performScrollTo()
                val _ = inAppToggle.assertIsOn()
                val _ = inAppToggle.assertIsNotEnabled()
                val _ = inAppToggle.assertTextContains("Game Mode: Battery", substring = true)
                val _ = inAppToggle.assertTextContains("Managed by Android Game Mode (Battery)", substring = true)
                val _ = frameRateCapBadge.performScrollTo()
                val _ = frameRateCapBadge.assertTextContains("Game Mode: Battery", substring = true)
                assertFalse(host.batterySaverEnabled.value)
            } finally {
                host.displayPowerMonitor.setGameModeOverrideForTesting(null)
            }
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

            val _ = composeRule.onNodeWithText("Custom Graphics Settings").performScrollTo()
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
        val host = createHostForTier("graphics_scoped_preset_apply", DeviceTier.STANDARD)
        host.applyGraphicsPreset(GraphicsPreset.MID)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    GraphicsSettingsPanel(host = host, presetGroup = PaletteFamily.ALL)
                }
            }
        }

        // Exact MID match initially; avatar-differs notice is absent and preserve toggle defaults ON.
        val sliderRange = 0f..GraphicsPreset.entries.lastIndex.toFloat()
        val sliderSteps = GraphicsPreset.entries.size - 2
        val qualitySlider = composeRule.onNodeWithTag("settings_graphics_quality_slider")
        val _ = composeRule.onNodeWithText("Mid ·", substring = true).assertExists()
        val _ = qualitySlider.performScrollTo()
        val _ = qualitySlider.assert(hasStateDescription("Mid"))
        val _ = qualitySlider.assertRangeInfoEquals(
            ProgressBarRangeInfo(GraphicsPreset.MID.level.toFloat(), sliderRange, sliderSteps),
        )
        composeRule.onNodeWithTag("settings_graphics_avatar_differs_notice").assertDoesNotExist()
        val scopeAll = composeRule.onNodeWithTag("settings_graphics_preset_scope_all")
        val scopeWorldOnly = composeRule.onNodeWithTag("settings_graphics_preset_scope_world_only")
        val scopeAvatarOnly = composeRule.onNodeWithTag("settings_graphics_preset_scope_avatar_only")
        val _ = scopeWorldOnly.performScrollTo().assertIsSelected()
        val _ = scopeAll.performScrollTo().assertIsNotSelected()
        val _ = scopeAvatarOnly.performScrollTo().assertIsNotSelected()

        // Customizing avatar settings immediately flips panel subtitle status to Custom and displays the avatar-differs notice,
        // while the master slider stays aligned to the WORLD_ONLY preset (Mid) while WORLD_ONLY scope is active.
        composeRule.runOnUiThread {
            host.setGpuSkinningEnabled(false)
            host.setMaxAvatarComplexity(240_000)
            host.setMaxNonImpostorAvatars(9)
            host.setAvatarPhysicsDetail(0.9f)
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithText("Custom (~Mid)", substring = true).assertExists()
        val _ = qualitySlider.performScrollTo()
        val _ = qualitySlider.assert(hasStateDescription("Mid"))
        val _ = qualitySlider.assertRangeInfoEquals(
            ProgressBarRangeInfo(GraphicsPreset.MID.level.toFloat(), sliderRange, sliderSteps),
        )
        val differsNotice = composeRule.onNodeWithTag("settings_graphics_avatar_differs_notice")
        val _ = differsNotice.performScrollTo()
        val _ = differsNotice.assertTextContains("Mid", substring = true)

        // Selecting HIGH chip with WORLD_ONLY scope updates world fields while preserving all 4 avatar overrides,
        // and aligns the master slider to High under WORLD_ONLY scope.
        val highChip = composeRule.onNodeWithTag("settings_graphics_preset_high")
        val _ = highChip.performScrollTo()
        val _ = highChip.performClick()
        composeRule.waitForIdle()

        assertEquals(GraphicsPreset.HIGH.drawDistanceMeters, host.drawDistanceMeters.value, 0.01f)
        assertEquals(GraphicsPreset.HIGH.shadowDetail, host.shadowDetail.value)
        assertFalse(host.gpuSkinningEnabled.value)
        assertEquals(240_000, host.maxAvatarComplexity.value)
        assertEquals(9, host.maxNonImpostorAvatars.value)
        assertEquals(0.9f, host.avatarPhysicsDetail.value, 0.001f)
        val _ = qualitySlider.performScrollTo()
        val _ = qualitySlider.assert(hasStateDescription("High"))
        val _ = qualitySlider.assertRangeInfoEquals(
            ProgressBarRangeInfo(GraphicsPreset.HIGH.level.toFloat(), sliderRange, sliderSteps),
        )
        val _ = differsNotice.performScrollTo()
        val _ = differsNotice.assertTextContains("High", substring = true)

        // Switching to AVATAR_ONLY and selecting LOW updates only avatar fields while leaving HIGH world fields
        // and custom governor priority untouched, aligning the slider/chip to Low and showing world-differs notice.
        composeRule.runOnUiThread {
            host.setGovernorDegradationPriority(GovernorDegradationPriority.PROTECT_WORLD)
        }
        composeRule.waitForIdle()
        val _ = scopeAvatarOnly.performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = scopeAvatarOnly.assertIsSelected()

        val lowChip = composeRule.onNodeWithTag("settings_graphics_preset_low")
        val _ = lowChip.performScrollTo()
        val _ = lowChip.performClick()
        composeRule.waitForIdle()

        assertEquals(GraphicsPreset.HIGH.drawDistanceMeters, host.drawDistanceMeters.value, 0.01f)
        assertEquals(GovernorDegradationPriority.PROTECT_WORLD, host.governorDegradationPriority.value)
        assertEquals(GraphicsPreset.LOW.gpuSkinningEnabled, host.gpuSkinningEnabled.value)
        assertEquals(GraphicsPreset.LOW.maxAvatarComplexity, host.maxAvatarComplexity.value)
        assertEquals(GraphicsPreset.LOW.maxNonImpostorAvatars, host.maxNonImpostorAvatars.value)
        assertEquals(GraphicsPreset.LOW.avatarPhysicsDetail, host.avatarPhysicsDetail.value, 0.001f)
        val _ = lowChip.performScrollTo().assertIsSelected()
        val _ = qualitySlider.performScrollTo()
        val _ = qualitySlider.assert(hasStateDescription("Low"))
        val worldDiffersNotice = composeRule.onNodeWithTag("settings_graphics_world_differs_notice")
        val _ = worldDiffersNotice.performScrollTo()
        val _ = worldDiffersNotice.assertTextContains("Low", substring = true)

        // Switching to ALL switches slider to ALL scope (Custom) and selecting LOW chip applies all 35 fields.
        val _ = scopeAll.performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = scopeAll.assertIsSelected()
        val _ = qualitySlider.performScrollTo()
        val _ = qualitySlider.assert(hasStateDescription("Custom (~High)"))

        val _ = lowChip.performScrollTo()
        val _ = lowChip.performClick()
        composeRule.waitForIdle()

        assertEquals(GraphicsPreset.LOW.drawDistanceMeters, host.drawDistanceMeters.value, 0.01f)
        assertEquals(GovernorDegradationPriority.DEFAULT, host.governorDegradationPriority.value)
        assertEquals(GraphicsPreset.LOW.gpuSkinningEnabled, host.gpuSkinningEnabled.value)
        assertEquals(GraphicsPreset.LOW.maxAvatarComplexity, host.maxAvatarComplexity.value)
        assertEquals(GraphicsPreset.LOW.maxNonImpostorAvatars, host.maxNonImpostorAvatars.value)
        assertEquals(GraphicsPreset.LOW.avatarPhysicsDetail, host.avatarPhysicsDetail.value, 0.001f)
        val _ = qualitySlider.performScrollTo()
        val _ = qualitySlider.assert(hasStateDescription("Low"))
        val _ = qualitySlider.assertRangeInfoEquals(
            ProgressBarRangeInfo(GraphicsPreset.LOW.level.toFloat(), sliderRange, sliderSteps),
        )
        composeRule.onNodeWithTag("settings_graphics_avatar_differs_notice").assertDoesNotExist()
        composeRule.onNodeWithTag("settings_graphics_world_differs_notice").assertDoesNotExist()

        // Switching back to WORLD_ONLY and clicking Reset to Recommended still restores all fields (ALL scope).
        val _ = scopeWorldOnly.performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.runOnUiThread {
            host.setMaxNonImpostorAvatars(14)
        }
        composeRule.waitForIdle()
        val resetButton = composeRule.onNodeWithTag("settings_graphics_reset")
        val _ = resetButton.performScrollTo()
        val _ = resetButton.performClick()
        composeRule.waitForIdle()

        assertEquals(GraphicsPreset.MID, WorldRenderOptimization.matchingPreset(host.graphicsQualitySnapshot.value))
        assertEquals(GraphicsPreset.MID.maxNonImpostorAvatars, host.maxNonImpostorAvatars.value)
    }

    @Test
    fun savedPresetsRespectKeepCustomAvatarSettingsScopeAndActiveChipSelection() {
        val host = createHostForTier("graphics_saved_presets_scope", DeviceTier.STANDARD)

        // Save "Clubbing" profile (lower draw distance + crowd-friendly avatar caps).
        host.applyGraphicsPreset(GraphicsPreset.LOW)
        host.setDrawDistanceMeters(96f)
        host.setGpuSkinningEnabled(true)
        host.setMaxAvatarComplexity(90_000)
        host.setMaxNonImpostorAvatars(10)
        host.setAvatarLodFactor(1.0f)
        host.setAvatarPbrMaterialsMode(AvatarPbrMaterialsMode.OFF)
        host.setAvatarDrawDistanceMeters(48f)
        host.setMaxAttachmentsPerAvatar(14)
        host.setAvatarPhysicsDetail(0.25f)
        assertTrue(host.saveGraphicsPreset("Clubbing"))

        // Save "Photography" profile (long draw distance + high avatar settings).
        host.applyGraphicsPreset(GraphicsPreset.HIGH)
        host.setDrawDistanceMeters(256f)
        host.setGpuSkinningEnabled(true)
        host.setMaxAvatarComplexity(260_000)
        host.setMaxNonImpostorAvatars(24)
        host.setAvatarLodFactor(2.5f)
        host.setAvatarPbrMaterialsMode(AvatarPbrMaterialsMode.FULL)
        host.setAvatarDrawDistanceMeters(160f)
        host.setMaxAttachmentsPerAvatar(32)
        host.setAvatarPhysicsDetail(0.95f)
        assertTrue(host.saveGraphicsPreset("Photography"))

        // Customize all 8 avatar settings away from both saved presets while staying on Clubbing world settings.
        host.applyGraphicsPreset(GraphicsPreset.LOW)
        host.setDrawDistanceMeters(96f)
        host.setGpuSkinningEnabled(false)
        host.setMaxAvatarComplexity(120_000)
        host.setMaxNonImpostorAvatars(8)
        host.setAvatarLodFactor(1.5f)
        host.setAvatarPbrMaterialsMode(AvatarPbrMaterialsMode.BASE_COLOR_ONLY)
        host.setAvatarDrawDistanceMeters(72f)
        host.setMaxAttachmentsPerAvatar(16)
        host.setAvatarPhysicsDetail(0.55f)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    GraphicsSettingsPanel(host = host, presetGroup = PaletteFamily.ALL)
                }
            }
        }
        composeRule.waitForIdle()

        val scopeAll = composeRule.onNodeWithTag("settings_graphics_preset_scope_all")
        val scopeWorldOnly = composeRule.onNodeWithTag("settings_graphics_preset_scope_world_only")
        val scopeAvatarOnly = composeRule.onNodeWithTag("settings_graphics_preset_scope_avatar_only")
        val savedPresetsAccordion = composeRule.onNodeWithTag("settings_graphics_accordion_saved_presets")
        val _ = savedPresetsAccordion.performScrollTo().performClick()
        composeRule.waitForIdle()

        val clubbingChip = composeRule.onNodeWithTag("settings_saved_preset_clubbing")
        val photographyChip = composeRule.onNodeWithTag("settings_saved_preset_photography")
        val savedAvatarDiffersNotice = composeRule.onNodeWithTag("settings_graphics_saved_preset_avatar_differs_notice")
        val savedWorldDiffersNotice = composeRule.onNodeWithTag("settings_graphics_saved_preset_world_differs_notice")

        // Scope defaults to WORLD_ONLY: Clubbing matches on world fields and displays the avatar-differs notice.
        val _ = scopeWorldOnly.performScrollTo().assertIsSelected()
        val _ = clubbingChip.performScrollTo()
        val _ = clubbingChip.assertIsSelected()
        val _ = photographyChip.performScrollTo()
        val _ = photographyChip.assertIsNotSelected()
        val _ = savedAvatarDiffersNotice.performScrollTo()
        val _ = savedAvatarDiffersNotice.assertTextContains("Clubbing", substring = true)

        // Tapping Photography under WORLD_ONLY applies Photography world settings, leaves all 8 avatar settings
        // untouched, highlights Photography, and updates the avatar-differs notice to Photography.
        val _ = photographyChip.performScrollTo()
        val _ = photographyChip.performClick()
        composeRule.waitForIdle()

        assertEquals(256f, host.drawDistanceMeters.value, 0.01f)
        assertFalse(host.gpuSkinningEnabled.value)
        assertEquals(120_000, host.maxAvatarComplexity.value)
        assertEquals(8, host.maxNonImpostorAvatars.value)
        assertEquals(1.5f, host.avatarLodFactor.value, 0.01f)
        assertEquals(AvatarPbrMaterialsMode.BASE_COLOR_ONLY, host.avatarPbrMaterialsMode.value)
        assertEquals(72f, host.avatarDrawDistanceMeters.value, 0.01f)
        assertEquals(16, host.maxAttachmentsPerAvatar.value)
        assertEquals(0.55f, host.avatarPhysicsDetail.value, 0.01f)
        val _ = photographyChip.performScrollTo()
        val _ = photographyChip.assertIsSelected()
        val _ = clubbingChip.performScrollTo()
        val _ = clubbingChip.assertIsNotSelected()
        val _ = savedAvatarDiffersNotice.performScrollTo()
        val _ = savedAvatarDiffersNotice.assertTextContains("Photography", substring = true)

        // Switching to AVATAR_ONLY and tapping Clubbing applies Clubbing avatar settings while keeping
        // Photography world settings untouched, selects Clubbing, and shows the world-differs notice.
        val _ = scopeAvatarOnly.performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = clubbingChip.performScrollTo().performClick()
        composeRule.waitForIdle()

        assertEquals(256f, host.drawDistanceMeters.value, 0.01f)
        assertTrue(host.gpuSkinningEnabled.value)
        assertEquals(90_000, host.maxAvatarComplexity.value)
        assertEquals(10, host.maxNonImpostorAvatars.value)
        val _ = clubbingChip.performScrollTo().assertIsSelected()
        val _ = savedWorldDiffersNotice.performScrollTo()
        val _ = savedWorldDiffersNotice.assertTextContains("Clubbing", substring = true)
        savedAvatarDiffersNotice.assertDoesNotExist()

        // Switching to ALL immediately updates active matching to ALL scope, deselecting Clubbing
        // and hiding the partial-match notice.
        val _ = scopeAll.performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = scopeAll.assertIsSelected()
        val _ = clubbingChip.performScrollTo().assertIsNotSelected()
        val _ = photographyChip.performScrollTo()
        val _ = photographyChip.assertIsNotSelected()
        savedAvatarDiffersNotice.assertDoesNotExist()
        savedWorldDiffersNotice.assertDoesNotExist()

        // Tapping Photography under ALL applies both world and all 8 avatar settings,
        // selects Photography on an exact ALL match, and keeps both diff notices absent.
        val _ = photographyChip.performScrollTo()
        val _ = photographyChip.performClick()
        composeRule.waitForIdle()

        assertEquals(256f, host.drawDistanceMeters.value, 0.01f)
        assertTrue(host.gpuSkinningEnabled.value)
        assertEquals(260_000, host.maxAvatarComplexity.value)
        assertEquals(24, host.maxNonImpostorAvatars.value)
        assertEquals(2.5f, host.avatarLodFactor.value, 0.01f)
        assertEquals(AvatarPbrMaterialsMode.FULL, host.avatarPbrMaterialsMode.value)
        assertEquals(160f, host.avatarDrawDistanceMeters.value, 0.01f)
        assertEquals(32, host.maxAttachmentsPerAvatar.value)
        assertEquals(0.95f, host.avatarPhysicsDetail.value, 0.01f)
        val _ = photographyChip.performScrollTo()
        val _ = photographyChip.assertIsSelected()
        savedAvatarDiffersNotice.assertDoesNotExist()
        savedWorldDiffersNotice.assertDoesNotExist()
    }

    @Test
    fun settingsScreenReflectsCanonicalHostSnapshotEditsImmediately() {
        val host = createHostForTier("settings_screen_canonical_snapshot", DeviceTier.STANDARD)
        host.applyGraphicsPreset(GraphicsPreset.MID)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                SettingsScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        // Changing a previously omitted world flag (pbrMaterialsEnabled) flips SettingsScreen to Custom immediately.
        composeRule.runOnUiThread {
            host.setPbrMaterialsEnabled(false)
        }
        composeRule.waitForIdle()
        assertFalse(host.graphicsQualitySnapshot.value.pbrMaterialsEnabled)
        val _ = composeRule.onNodeWithText("Custom (~Mid)", substring = true).assertExists()

        // Restoring PBR and changing maxNonImpostorAvatars also flips SettingsScreen to Custom immediately.
        composeRule.runOnUiThread {
            host.setPbrMaterialsEnabled(true)
            host.setMaxNonImpostorAvatars(7)
        }
        composeRule.waitForIdle()
        assertEquals(7, host.graphicsQualitySnapshot.value.maxNonImpostorAvatars)
        val _ = composeRule.onNodeWithText("Custom (~Mid)", substring = true).assertExists()
    }

    @Test
    fun lightingTabExposesBounceLightSelectorAndCapabilityGatedAdaptiveExposure() {
        val host = createHostForTier("graphics_lighting_bounce_exposure", DeviceTier.STANDARD)
        host.renderBackendStatus.value = RenderBackendStatus(
            requestedBackend = RenderEngineBackend.FILAMENT,
            activeBackend = RenderEngineBackend.FILAMENT,
            detectedGlesMajor = 3,
            detectedGlesMinor = 2,
        )
        host.setBatterySaverEnabled(false)
        host.setBounceLightLevel(0)
        host.setAdaptiveExposure(false)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    GraphicsSettingsPanel(host = host, presetGroup = PaletteFamily.ALL)
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithText("Custom Graphics Settings").performScrollTo()
        val _ = composeRule.onNodeWithTag("settings_graphics_tab_lighting").performScrollTo().performClick()
        composeRule.waitForIdle()

        // Bounce light segmented selector (0..2) updates host state.
        val bounceOff = composeRule.onNodeWithTag("settings_bounce_light_0")
        val bounceTint = composeRule.onNodeWithTag("settings_bounce_light_1")
        val bounceStrong = composeRule.onNodeWithTag("settings_bounce_light_2")

        val _ = bounceOff.performScrollTo().assertIsSelected()
        val _ = bounceTint.performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(1, host.bounceLightLevel.value)
        val _ = bounceTint.assertIsSelected()

        val _ = bounceStrong.performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(2, host.bounceLightLevel.value)
        val _ = bounceStrong.assertIsSelected()

        val _ = bounceOff.performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(0, host.bounceLightLevel.value)
        val _ = bounceOff.assertIsSelected()

        // Adaptive exposure switch updates host state when enabled.
        val adaptiveSwitch = composeRule.onNodeWithTag("settings_adaptive_exposure_toggle")
        val _ = adaptiveSwitch.performScrollTo().assertIsEnabled().assertIsOff().performClick()
        composeRule.waitForIdle()
        assertTrue(host.adaptiveExposure.value)
        val _ = adaptiveSwitch.assertIsOn()

        // Under Battery Saver: adaptive exposure locks off with badge without mutating stored preference.
        composeRule.runOnUiThread {
            host.setBatterySaverEnabled(true)
        }
        composeRule.waitForIdle()
        val _ = adaptiveSwitch
            .performScrollTo()
            .assertIsNotEnabled()
            .assertIsOff()
            .assertTextContains("Battery Saver", substring = true)
        assertTrue("Battery Saver lockout must not mutate adaptiveExposure preference", host.adaptiveExposure.value)

        // Under OpenGL ES 2.0: adaptive exposure locks off with ES 3.0+ badge without mutating stored preference.
        composeRule.runOnUiThread {
            host.setBatterySaverEnabled(false)
            host.renderBackendStatus.value = RenderBackendStatus(
                requestedBackend = RenderEngineBackend.OPENGL_ES,
                activeBackend = RenderEngineBackend.OPENGL_ES,
                detectedGlesMajor = 2,
                detectedGlesMinor = 0,
            )
        }
        composeRule.waitForIdle()
        val _ = adaptiveSwitch
            .performScrollTo()
            .assertIsNotEnabled()
            .assertIsOff()
            .assertTextContains("ES 3.0+", substring = true)
        assertTrue("ES 2.0 lockout must not mutate adaptiveExposure preference", host.adaptiveExposure.value)

        // Restoring Filament ES 3.2 re-enables adaptive exposure and shows stored preference.
        composeRule.runOnUiThread {
            host.renderBackendStatus.value = RenderBackendStatus(
                requestedBackend = RenderEngineBackend.FILAMENT,
                activeBackend = RenderEngineBackend.FILAMENT,
                detectedGlesMajor = 3,
                detectedGlesMinor = 2,
            )
        }
        composeRule.waitForIdle()
        val _ = adaptiveSwitch.performScrollTo().assertIsEnabled().assertIsOn()
    }

    @Test
    fun governorPriorityModePersistsAndLiveGovernorBadgesUpdateAndClearWithoutMutatingPrefs() {
        val host = createHostForTier("graphics_governor_priority_badges", DeviceTier.STANDARD)
        host.renderBackendStatus.value = RenderBackendStatus(
            requestedBackend = RenderEngineBackend.FILAMENT,
            activeBackend = RenderEngineBackend.FILAMENT,
            detectedGlesMajor = 3,
            detectedGlesMinor = 2,
        )
        fun statsWithTier(tier: String) = WorldStats(
            thermalGovernor = ThermalGovernorTelemetry(
                budgetTier = tier,
                emaFrameTimeMs = 16.0f,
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

        host.setDrawDistanceMeters(128f)
        host.setMaxDrawnObjects(600)
        host.setLodFactor(1.5f)
        host.setMaxAvatarComplexity(200_000)
        host.setMaxNonImpostorAvatars(25)
        host.latestWorldStats.value = statsWithTier("FULL")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    GraphicsSettingsPanel(host = host, presetGroup = PaletteFamily.ALL)
                }
            }
        }

        // Priority selector defaults to Balanced and has no governor badges in FULL tier.
        val balancedBtn = composeRule.onNodeWithTag("settings_governor_priority_balanced")
        val protectAvatarsBtn = composeRule.onNodeWithTag("settings_governor_priority_protect_avatars")
        val protectWorldBtn = composeRule.onNodeWithTag("settings_governor_priority_protect_world")
        val _ = balancedBtn.performScrollTo()
        val _ = balancedBtn.assertIsSelected()
        composeRule.onNodeWithTag("settings_draw_distance_governor_badge").assertDoesNotExist()
        composeRule.onNodeWithTag("settings_max_objects_governor_badge").assertDoesNotExist()

        // Selecting Protect Avatars persists to host state and Prefs.
        val _ = protectAvatarsBtn.performClick()
        composeRule.waitForIdle()
        assertEquals(GovernorDegradationPriority.PROTECT_AVATARS, host.governorDegradationPriority.value)
        assertEquals(
            GovernorDegradationPriority.PROTECT_AVATARS.key,
            host.prefs.governorDegradationPriorityKey,
        )
        val _ = protectAvatarsBtn.assertIsSelected()

        // Stepping into BALANCED with PROTECT_AVATARS scales world sliders with Auto-Balanced badge,
        // while keeping Max Avatar Complexity and Max Non-Impostor Avatars unbadged.
        composeRule.runOnUiThread {
            host.latestWorldStats.value = statsWithTier("BALANCED")
        }
        composeRule.waitForIdle()

        val drawDistBadge = composeRule.onNodeWithTag("settings_draw_distance_governor_badge")
        val _ = drawDistBadge.performScrollTo()
        val _ = drawDistBadge.assertTextContains("Auto-Balanced", substring = true)
        val _ = composeRule.onNodeWithText("128 m (now 83 m)", substring = true).assertExists()

        val maxObjBadge = composeRule.onNodeWithTag("settings_max_objects_governor_badge")
        val _ = maxObjBadge.performScrollTo()
        val _ = maxObjBadge.assertTextContains("Auto-Balanced", substring = true)
        val _ = composeRule.onNodeWithText("600 (now 360)", substring = true).assertExists()

        val meshTab = composeRule.onNodeWithTag("settings_graphics_tab_mesh_avatars")
        val _ = meshTab.performScrollTo()
        val _ = meshTab.performClick()
        composeRule.waitForIdle()

        val lodBadge = composeRule.onNodeWithTag("settings_lod_factor_governor_badge")
        val _ = lodBadge.performScrollTo()
        val _ = lodBadge.assertTextContains("Auto-Balanced", substring = true)
        val _ = composeRule.onNodeWithText("1.50x (now 1.08x)", substring = true).assertExists()
        composeRule.onNodeWithTag("settings_arc_governor_badge").assertDoesNotExist()
        composeRule.onNodeWithTag("settings_max_non_impostor_avatars_governor_badge").assertDoesNotExist()

        // Switching to Protect World in BALANCED scales Max Avatar Complexity more aggressively and relaxes LOD.
        val _ = protectWorldBtn.performScrollTo()
        val _ = protectWorldBtn.performClick()
        composeRule.waitForIdle()
        assertEquals(GovernorDegradationPriority.PROTECT_WORLD, host.governorDegradationPriority.value)

        val _ = lodBadge.performScrollTo()
        val _ = composeRule.onNodeWithText("1.50x (now 1.38x)", substring = true).assertExists()
        val arcBadge = composeRule.onNodeWithTag("settings_arc_governor_badge")
        val _ = arcBadge.performScrollTo()
        val _ = arcBadge.assertTextContains("Auto-Balanced", substring = true)
        val _ = composeRule.onNodeWithText("200000 ARC (now 120000 ARC)", substring = true).assertExists()

        // Stepping into CONSERVE shows Auto-Conserve on avatar cap and complexity.
        composeRule.runOnUiThread {
            host.latestWorldStats.value = statsWithTier("CONSERVE")
        }
        composeRule.waitForIdle()

        val _ = arcBadge.performScrollTo()
        val _ = arcBadge.assertTextContains("Auto-Conserve", substring = true)
        val nonImpostorBadge = composeRule.onNodeWithTag("settings_max_non_impostor_avatars_governor_badge")
        val _ = nonImpostorBadge.performScrollTo()
        val _ = nonImpostorBadge.assertTextContains("Auto-Conserve", substring = true)
        val _ = composeRule.onNodeWithText("(now 10)", substring = true).assertExists()

        // Returning to FULL clears all governor badges automatically.
        composeRule.runOnUiThread {
            host.latestWorldStats.value = statsWithTier("FULL")
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("settings_lod_factor_governor_badge").assertDoesNotExist()
        composeRule.onNodeWithTag("settings_arc_governor_badge").assertDoesNotExist()
        composeRule.onNodeWithTag("settings_max_non_impostor_avatars_governor_badge").assertDoesNotExist()

        // Stored user preferences were never mutated by governor scaling.
        assertEquals(128f, host.drawDistanceMeters.value, 1e-3f)
        assertEquals(600, host.maxDrawnObjects.value)
        assertEquals(1.5f, host.lodFactor.value, 1e-3f)
        assertEquals(200_000, host.maxAvatarComplexity.value)
        assertEquals(25, host.maxNonImpostorAvatars.value)
    }

    @Test
    fun constrainedDeviceDisablesHighTextureChipsAndShowsConstrainedArcBadgeWithoutMutatingPrefs() {
        val host = createHostForTier("graphics_constrained_tex_arc", DeviceTier.CONSTRAINED)
        host.setMaxAvatarComplexity(120_000)
        host.setMaxTextureDimension(1024)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    GraphicsSettingsPanel(host = host, presetGroup = PaletteFamily.ALL)
                }
            }
        }
        composeRule.waitForIdle()

        // Mesh & Avatars tab: constrained tier caps ARC at 35,000 with Constrained tier badge even at governor FULL.
        val meshTab = composeRule.onNodeWithTag("settings_graphics_tab_mesh_avatars")
        val _ = meshTab.performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        val _ = meshTab.assertIsSelected()

        val arcBadge = composeRule.onNodeWithTag("settings_arc_governor_badge")
        val _ = arcBadge.performScrollTo()
        val _ = arcBadge.assert(hasAnyDescendant(hasText("Constrained tier", substring = true)))
        val _ = composeRule.onNodeWithText("120000 ARC", substring = true).assertExists()
        val _ = composeRule.onNodeWithText("35000 ARC", substring = true).assertExists()
        assertEquals(120_000, host.maxAvatarComplexity.value)

        // Hardware tab: 128px and 256px enabled; 512px and 1024px disabled with tier badge and 256px cap notice.
        val hardwareTab = composeRule.onNodeWithTag("settings_graphics_tab_hardware")
        val _ = hardwareTab.performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        val _ = hardwareTab.assertIsSelected()

        val texBadge = composeRule.onNodeWithTag("settings_max_texture_res_badge")
        val _ = texBadge.performScrollTo()
        val _ = texBadge.assert(hasAnyDescendant(hasText("Constrained tier", substring = true)))
        val _ = composeRule.onNodeWithTag("settings_max_texture_dim_128").performScrollTo().assertIsEnabled()
        val _ = composeRule.onNodeWithTag("settings_max_texture_dim_256").performScrollTo().assertIsEnabled().assertIsSelected()
        val _ = composeRule.onNodeWithTag("settings_max_texture_dim_512").performScrollTo().assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("settings_max_texture_dim_1024").performScrollTo().assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("settings_max_texture_res_summary")
            .performScrollTo()
            .assertTextContains("256px", substring = true)
        assertEquals(1024, host.prefs.maxTextureDimension)
    }

    @Test
    fun graphicsControlCapabilitiesWorldSliderHelpersMatchWorldRenderOptimization() {
        val status = RenderBackendStatus(
            requestedBackend = RenderEngineBackend.FILAMENT,
            activeBackend = RenderEngineBackend.FILAMENT,
            detectedGlesMajor = 3,
            detectedGlesMinor = 2,
        )
        val drawDistances = listOf(16f, 32f, 48f, 64f, 96f, 128f, 256f, 512f, 1024f)
        val objectCounts = listOf(50, 300, 350, 500, 1000, 2500, 9999)
        val lodFactors = listOf(0.25f, 0.5f, 0.75f, 1.25f, 1.5f, 4.0f, 8.0f)
        val scales = listOf(0.10f, 0.50f, 0.75f, 0.999f, 1.0f, 1.5f)

        for (tier in DeviceTier.entries) {
            val cap = resolveGraphicsControlCapabilities(
                status = status,
                deviceTier = tier,
            )
            for (scale in scales) {
                for (distance in drawDistances) {
                    assertEquals(
                        "Draw distance mismatch tier=$tier distance=$distance scale=$scale",
                        WorldRenderOptimization.resolveEffectiveDrawDistanceMeters(distance, scale, tier),
                        cap.effectiveDrawDistanceMeters(distance, scale),
                        0.001f,
                    )
                }
                for (count in objectCounts) {
                    assertEquals(
                        "Max objects mismatch tier=$tier count=$count scale=$scale",
                        WorldRenderOptimization.resolveEffectiveMaxDrawnObjects(count, scale, tier),
                        cap.effectiveMaxDrawnObjects(count, scale),
                    )
                }
                for (lod in lodFactors) {
                    assertEquals(
                        "LOD mismatch tier=$tier lod=$lod scale=$scale",
                        WorldRenderOptimization.resolveEffectiveLodFactor(lod, scale, tier),
                        cap.effectiveLodFactor(lod, scale),
                        0.001f,
                    )
                }
            }
        }
    }

    @Test
    fun constrainedDeviceShowsConstrainedCapsAndBadgesOnWorldSlidersWithoutMutatingPrefs() {
        val host = createHostForTier("graphics_constrained_world_sliders", DeviceTier.CONSTRAINED)
        host.setDrawDistanceMeters(128f)
        host.setMaxDrawnObjects(500)
        host.setLodFactor(1.5f)
        host.latestWorldStats.value = WorldStats(
            thermalGovernor = ThermalGovernorTelemetry(
                budgetTier = "FULL",
                emaFrameTimeMs = 16.0f,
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

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    GraphicsSettingsPanel(host = host, presetGroup = PaletteFamily.ALL)
                }
            }
        }
        composeRule.waitForIdle()

        // Scene & Quality tab: Draw Distance (128m -> 64m) and Max Rendered Objects (500 -> 350).
        val drawDistBadge = composeRule.onNodeWithTag("settings_draw_distance_governor_badge")
        val _ = drawDistBadge.performScrollTo()
        val _ = drawDistBadge.assert(hasAnyDescendant(hasText("Constrained tier", substring = true)))
        val _ = composeRule.onNodeWithText("128.0 m (active 64.0 m)", substring = true).assertExists()

        val maxObjBadge = composeRule.onNodeWithTag("settings_max_objects_governor_badge")
        val _ = maxObjBadge.performScrollTo()
        val _ = maxObjBadge.assert(hasAnyDescendant(hasText("Constrained tier", substring = true)))
        val _ = composeRule.onNodeWithText("500 (active 350)", substring = true).assertExists()

        // Mesh & Avatars tab: LOD Factor (1.50x -> 0.75x).
        val meshTab = composeRule.onNodeWithTag("settings_graphics_tab_mesh_avatars")
        val _ = meshTab.performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        val _ = meshTab.assertIsSelected()

        val lodBadge = composeRule.onNodeWithTag("settings_lod_factor_governor_badge")
        val _ = lodBadge.performScrollTo()
        val _ = lodBadge.assert(hasAnyDescendant(hasText("Constrained tier", substring = true)))
        val _ = composeRule.onNodeWithText("1.50x (active 0.75x)", substring = true).assertExists()

        // Stored user preferences remain intact.
        assertEquals(128f, host.drawDistanceMeters.value, 1e-3f)
        assertEquals(500, host.maxDrawnObjects.value)
        assertEquals(1.5f, host.lodFactor.value, 1e-3f)
    }

    @Test
    fun proactiveThermalHeadroomShowsThermalLimitInVsyncLiveSummary() {
        val host = createHostForTier("graphics_proactive_thermal_vsync", DeviceTier.STANDARD)
        host.displayPowerMonitor.setThermalOverrideForTesting(
            DevicePowerDisplayMonitor.ThermalSensorOverride(
                thermalThrottling = false,
                thermalHeadroom = 0.92f,
            ),
        )
        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.byKey("ink")) {
                    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                        GraphicsSettingsPanel(host = host, presetGroup = PaletteFamily.ALL)
                    }
                }
            }
            composeRule.waitForIdle()

            val vsyncSummary = composeRule.onNodeWithTag("settings_vsync_live_summary")
            val _ = vsyncSummary.performScrollTo()
            val _ = vsyncSummary.assertTextContains("Thermal limit", substring = true)
        } finally {
            host.displayPowerMonitor.setThermalOverrideForTesting(null)
        }
    }

    @Test
    fun telemetryPreviewTileUsesBoundedTileShapeAtLargeFontScalesInM3Expressive() {
        var fontScale by mutableFloatStateOf(1.5f)
        var expectedTileShape: Shape? = null
        var pillBadgeShape: Shape? = null
        var densityPx = 1f

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            densityPx = baseDensity.density
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = fontScale),
            ) {
                LinkpointTheme(
                    palette = Palettes.byKey("ink"),
                    layout = LayoutPacks.M3_EXPRESSIVE,
                ) {
                    expectedTileShape = LocalLinkpointLook.current.tileShape
                    pillBadgeShape = LocalLinkpointLook.current.badgeShape
                    Row(
                        modifier = Modifier.width(360.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        TelemetryPreviewTile(
                            label = "VIEW DISTANCE",
                            value = "128 m",
                            modifier = Modifier
                                .weight(1f)
                                .testTag("telemetry_preview_tile_distance"),
                        )
                        TelemetryPreviewTile(
                            label = "GRAPHICS",
                            value = "Mid",
                            modifier = Modifier
                                .weight(1f)
                                .testTag("telemetry_preview_tile_quality"),
                        )
                        TelemetryPreviewTile(
                            label = "FRAME RATE",
                            value = "60 FPS",
                            modifier = Modifier
                                .weight(1f)
                                .testTag("telemetry_preview_tile_fps"),
                        )
                    }
                }
            }
        }

        val tileTags = listOf(
            "telemetry_preview_tile_distance",
            "telemetry_preview_tile_quality",
            "telemetry_preview_tile_fps",
        )
        for (scale in listOf(1.5f, 2.0f)) {
            composeRule.runOnUiThread {
                fontScale = scale
            }
            composeRule.waitForIdle()

            val tileShape = requireNotNull(expectedTileShape) as RoundedCornerShape
            val badgeShape = requireNotNull(pillBadgeShape)
            assertNotEquals(badgeShape, tileShape)

            for (tag in tileTags) {
                val _ = composeRule.onNodeWithTag(tag, useUnmergedTree = true).assertIsDisplayed()
                val tileNode = composeRule
                    .onNodeWithTag(tag, useUnmergedTree = true)
                    .fetchSemanticsNode()
                val appliedShapes = collectNodeShapes(tileNode.layoutInfo)
                assertTrue(
                    "$tag (m3_expressive @ ${scale}x) must apply look.tileShape ($tileShape), found $appliedShapes",
                    appliedShapes.contains(tileShape),
                )
                assertFalse(
                    "$tag (m3_expressive @ ${scale}x) must not apply pill badgeShape ($badgeShape), found $appliedShapes",
                    appliedShapes.contains(badgeShape),
                )

                val textNodes = collectTextDescendantNodes(tileNode)
                assertEquals("$tag @ ${scale}x must render 2 stacked text lines", 2, textNodes.size)

                val tileBounds = tileNode.boundsInRoot
                val tileLeftDp = tileBounds.left / densityPx
                val tileRightDp = tileBounds.right / densityPx
                val tileTopDp = tileBounds.top / densityPx
                val tileBottomDp = tileBounds.bottom / densityPx
                val radius = LayoutPacks.M3_EXPRESSIVE.cornerMedium.value

                for ((index, textNode) in textNodes.withIndex()) {
                    val childBounds = textNode.boundsInRoot
                    val childLeftDp = childBounds.left / densityPx
                    val childRightDp = childBounds.right / densityPx
                    val childTopDp = childBounds.top / densityPx
                    val childBottomDp = childBounds.bottom / densityPx

                    assertTrue(
                        "$tag line $index must stay inside left/right bounds @ ${scale}x",
                        childLeftDp >= tileLeftDp && childRightDp <= tileRightDp,
                    )
                    assertTrue(
                        "$tag line $index must stay inside top/bottom bounds @ ${scale}x",
                        childTopDp >= tileTopDp && childBottomDp <= tileBottomDp,
                    )
                    val topVerticalInset = (childTopDp - tileTopDp).coerceAtLeast(0f)
                    val bottomVerticalInset = (tileBottomDp - childBottomDp).coerceAtLeast(0f)
                    val minVerticalInset = minOf(topVerticalInset, bottomVerticalInset)
                    val requiredHorizontalInset = if (minVerticalInset < radius) {
                        (radius - sqrt((minVerticalInset * (2f * radius - minVerticalInset)).toDouble())).toFloat()
                    } else {
                        0f
                    }
                    val leftInset = childLeftDp - tileLeftDp
                    val rightInset = tileRightDp - childRightDp
                    assertTrue(
                        "$tag line $index left inset (${leftInset}dp) must clear ${radius}dp corner (${requiredHorizontalInset}dp) @ ${scale}x",
                        leftInset >= requiredHorizontalInset,
                    )
                    assertTrue(
                        "$tag line $index right inset (${rightInset}dp) must clear ${radius}dp corner (${requiredHorizontalInset}dp) @ ${scale}x",
                        rightInset >= requiredHorizontalInset,
                    )
                }
            }
        }
    }

    @Test
    fun openGlEs3AndEs2UnlockSupportedAntiAliasingModesInPhototoolsLookTab() {
        val host = createHostForTier("phototools_gles_aa_gating", DeviceTier.STANDARD)
        host.renderBackendStatus.value = RenderBackendStatus(
            requestedBackend = RenderEngineBackend.OPENGL_ES,
            activeBackend = RenderEngineBackend.OPENGL_ES,
            detectedGlesMajor = 3,
            detectedGlesMinor = 2,
        )
        host.setAntiAliasingMode(AntiAliasingMode.TAA)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                PhototoolsDrawer(
                    host = host,
                    cameraRig = null,
                )
            }
        }

        val _ = composeRule.onNodeWithTag("phototools_tab_look").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("phototools_accordion_look_quality").performScrollTo().performClick()
        composeRule.waitForIdle()

        // On ES 3.0+, stored TAA maps to FXAA without overwriting stored preference; NONE, FXAA, MSAA 4x are enabled.
        val aaNone = composeRule.onNodeWithTag("phototools_aa_none")
        val aaFxaa = composeRule.onNodeWithTag("phototools_aa_fxaa")
        val aaTaa = composeRule.onNodeWithTag("phototools_aa_taa")
        val aaMsaa = composeRule.onNodeWithTag("phototools_aa_msaa_4x")
        val _ = aaNone.performScrollTo().assertIsEnabled()
        val _ = aaFxaa.performScrollTo().assertIsEnabled().assertIsSelected()
        val _ = aaTaa.performScrollTo().assertIsNotEnabled()
        val _ = aaMsaa.performScrollTo().assertIsEnabled()
        assertEquals(AntiAliasingMode.TAA, host.antiAliasingMode.value)

        // Switching to MSAA 4x persists MSAA_4X and remains enabled on ES 2.0 while FXAA/TAA disable.
        val _ = aaMsaa.performClick()
        composeRule.waitForIdle()
        assertEquals(AntiAliasingMode.MSAA_4X, host.antiAliasingMode.value)

        host.renderBackendStatus.value = RenderBackendStatus(
            requestedBackend = RenderEngineBackend.OPENGL_ES,
            activeBackend = RenderEngineBackend.OPENGL_ES,
            detectedGlesMajor = 2,
            detectedGlesMinor = 0,
        )
        composeRule.waitForIdle()

        val _ = aaNone.performScrollTo().assertIsEnabled()
        val _ = aaFxaa.performScrollTo().assertIsNotEnabled()
        val _ = aaTaa.performScrollTo().assertIsNotEnabled()
        val _ = aaMsaa.performScrollTo().assertIsEnabled().assertIsSelected()

        // Users on ES 2.0 can switch AA to Off.
        val _ = aaNone.performClick()
        composeRule.waitForIdle()
        assertEquals(AntiAliasingMode.NONE, host.antiAliasingMode.value)
        val _ = aaNone.assertIsSelected()
    }

    @Test
    fun openGlEs3AndEs2UnlockSupportedAntiAliasingModesInGraphicsSettingsPanel() {
        val host = createHostForTier("graphics_settings_gles_aa_gating", DeviceTier.STANDARD)
        host.renderBackendStatus.value = RenderBackendStatus(
            requestedBackend = RenderEngineBackend.OPENGL_ES,
            activeBackend = RenderEngineBackend.OPENGL_ES,
            detectedGlesMajor = 3,
            detectedGlesMinor = 2,
        )
        host.setAntiAliasingMode(AntiAliasingMode.TAA)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    GraphicsSettingsPanel(host = host, presetGroup = PaletteFamily.ALL)
                }
            }
        }

        val _ = composeRule.onNodeWithText("Custom Graphics Settings").performScrollTo()
        val lightingTab = composeRule.onNodeWithTag("settings_graphics_tab_lighting")
        val _ = lightingTab.performScrollTo()
        val _ = lightingTab.performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithText("Ambient Occlusion (SSAO)").performScrollTo()
        val aaNone = composeRule.onNodeWithTag("settings_aa_none")
        val aaFxaa = composeRule.onNodeWithTag("settings_aa_fxaa")
        val aaTaa = composeRule.onNodeWithTag("settings_aa_taa")
        val aaMsaa = composeRule.onNodeWithTag("settings_aa_msaa_4x")

        // On ES 3.0+, stored TAA displays as FXAA without overwriting stored preference.
        val _ = aaNone.performScrollTo().assertIsEnabled()
        val _ = aaFxaa.performScrollTo().assertIsEnabled().assertIsSelected()
        val _ = aaTaa.performScrollTo().assertIsNotEnabled()
        val _ = aaMsaa.performScrollTo().assertIsEnabled()
        assertEquals(AntiAliasingMode.TAA, host.antiAliasingMode.value)

        // Selecting MSAA 4x persists MSAA_4X and stays enabled on ES 2.0.
        val _ = aaMsaa.performClick()
        composeRule.waitForIdle()
        assertEquals(AntiAliasingMode.MSAA_4X, host.antiAliasingMode.value)

        host.renderBackendStatus.value = RenderBackendStatus(
            requestedBackend = RenderEngineBackend.OPENGL_ES,
            activeBackend = RenderEngineBackend.OPENGL_ES,
            detectedGlesMajor = 2,
            detectedGlesMinor = 0,
        )
        composeRule.waitForIdle()

        val _ = aaNone.performScrollTo().assertIsEnabled()
        val _ = aaFxaa.performScrollTo().assertIsNotEnabled()
        val _ = aaTaa.performScrollTo().assertIsNotEnabled()
        val _ = aaMsaa.performScrollTo().assertIsEnabled().assertIsSelected()

        // Selecting Off on ES 2.0 persists NONE.
        val _ = aaNone.performClick()
        composeRule.waitForIdle()
        assertEquals(AntiAliasingMode.NONE, host.antiAliasingMode.value)
        val _ = aaNone.assertIsSelected()
    }

    private fun collectTextDescendantNodes(node: SemanticsNode): List<SemanticsNode> = buildList {
        fun visit(current: SemanticsNode) {
            if (SemanticsProperties.Text in current.config) {
                add(current)
            }
            current.children.forEach(::visit)
        }
        node.children.forEach(::visit)
    }

    private fun collectNodeShapes(layoutInfo: LayoutInfo): List<Shape> = buildList {
        layoutInfo.getModifierInfo().forEach { info ->
            val mod = info.modifier
            var clazz: Class<*>? = mod.javaClass
            while (clazz != null && clazz != Any::class.java) {
                clazz.declaredFields
                    .filter { field -> field.name == "shape" && Shape::class.java.isAssignableFrom(field.type) }
                    .forEach { field ->
                        field.isAccessible = true
                        (field.get(mod) as? Shape)?.let(::add)
                    }
                clazz = clazz.superclass
            }
        }
    }
}
