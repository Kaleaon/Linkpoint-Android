package app.linkpoint.viewer.ui

import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.env.WeatherPreset
import app.linkpoint.core.scene.CameraBookmark
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.CinematicLookSettings
import app.linkpoint.core.scene.PhotoLookFilter
import app.linkpoint.core.scene.ToneMapperCurve
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.UnifiedPresetClampReason
import app.linkpoint.viewer.UnifiedPresetDomain
import app.linkpoint.viewer.UnifiedPresetSkipReason
import app.linkpoint.viewer.UnifiedQualitySnapshot
import app.linkpoint.viewer.UnifiedVisualPreset
import app.linkpoint.viewer.data.PrefValueType
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.PrefsKeyRegistry
import app.linkpoint.viewer.data.SettingsCategory
import app.linkpoint.viewer.data.exportSettingsBackup
import app.linkpoint.viewer.data.importSettingsBackup
import app.linkpoint.viewer.data.lodFactor
import app.linkpoint.viewer.data.shadowResolutionScale
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.world.AntiAliasingMode
import app.linkpoint.viewer.world.DevicePowerDisplayMonitor
import app.linkpoint.viewer.world.RenderBackendStatus
import app.linkpoint.viewer.world.RenderEngineBackend
import app.linkpoint.viewer.world.SsaoQuality
import app.linkpoint.viewer.world.WorldStats
import app.linkpoint.viewer.world.shared.BudgetTier
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@RunWith(RobolectricTestRunner::class)
class UnifiedVisualPresetHostAndUiComposeTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun unifiedPresetsAndSkyStateRegisteredInPrefsKeyRegistryAndSurviveSettingsBackupRestore() {
        val presetsSpec = PrefsKeyRegistry.resolve(Prefs.KEY_UNIFIED_VISUAL_PRESETS)
        assertNotNull(presetsSpec)
        assertEquals(SettingsCategory.GRAPHICS_PHOTOTOOLS, presetsSpec!!.category)
        assertEquals(PrefValueType.STRING, presetsSpec.valueType)

        val skySpec = PrefsKeyRegistry.resolve(Prefs.KEY_PHOTOTOOLS_SKY_STATE)
        assertNotNull(skySpec)
        assertEquals(SettingsCategory.GRAPHICS_PHOTOTOOLS, skySpec!!.category)
        assertEquals(PrefValueType.STRING, skySpec.valueType)

        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.auroraWeather.setPhototoolsSkyPreset("Golden Hour", azimuthDeg = 245f, elevationDeg = 18f)
        host.auroraWeather.setWeatherPreset(WeatherPreset.LIGHT_RAIN)
        host.auroraWeather.updateCinematicLook(
            CinematicLookSettings(lookFilter = PhotoLookFilter.GOLDEN_FILM, toneMapper = ToneMapperCurve.AGX_GOLDEN),
        )
        val rig = CameraRig().apply {
            fovDegrees = 38f
            rollDegrees = 4f
        }
        val saved = requireNotNull(
            host.saveUnifiedVisualPreset(
                name = "Backup Portrait",
                includeDomains = setOf(
                    UnifiedPresetDomain.SKY,
                    UnifiedPresetDomain.LOOK,
                    UnifiedPresetDomain.QUALITY,
                    UnifiedPresetDomain.CAMERA,
                ),
                cameraRig = rig,
            ),
        )

        val backup = host.prefs.exportSettingsBackup(
            appVersion = "1.0.0",
            categories = setOf(SettingsCategory.GRAPHICS_PHOTOTOOLS),
        )

        // Mutate state to prove restore brings both sky state and unified presets back.
        host.deleteUnifiedVisualPreset(saved.id)
        host.auroraWeather.setPhototoolsSkyPreset("Region", azimuthDeg = 45f, elevationDeg = 55f)
        assertTrue(host.unifiedVisualPresets.value.isEmpty())

        val _ = host.prefs.importSettingsBackup(backup, setOf(SettingsCategory.GRAPHICS_PHOTOTOOLS))
        host.reloadPreferencesFromStore()

        assertEquals(1, host.unifiedVisualPresets.value.size)
        assertEquals("Backup Portrait", host.unifiedVisualPresets.value.single().name)
        assertEquals("Golden Hour", host.phototoolsSkyState.value.activePreset)
        assertEquals(245f, host.phototoolsSkyState.value.sunAzimuthDeg, 0.01f)
    }

    @Test
    fun deletingStandalonePresetsDoesNotAffectUnifiedVisualPreset() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val rig = CameraRig().apply { fovDegrees = 40f }

        host.auroraWeather.updateCinematicLook(CinematicLookSettings(lookFilter = PhotoLookFilter.CYBER_NEON))
        host.auroraWeather.saveCurrentLookPreset("Standalone Look")
        val _ = host.saveGraphicsPreset("Standalone Graphics")
        host.addCameraBookmark(
            CameraBookmark(id = "cb-1", name = "Standalone Cam", yaw = 0.2f, pitch = 0.1f, distance = 4f, fovDegrees = 40f),
        )

        val unified = requireNotNull(
            host.saveUnifiedVisualPreset(
                name = "Independent Scene",
                includeDomains = setOf(
                    UnifiedPresetDomain.SKY,
                    UnifiedPresetDomain.LOOK,
                    UnifiedPresetDomain.QUALITY,
                    UnifiedPresetDomain.CAMERA,
                ),
                cameraRig = rig,
            ),
        )

        // Delete all standalone presets.
        host.savedLookPresets.value.forEach { host.auroraWeather.deleteSavedLookPreset(it.id) }
        host.deleteSavedGraphicsPreset("Standalone Graphics")
        host.removeCameraBookmark("Standalone Cam")

        val remaining = host.unifiedVisualPresets.value.firstOrNull { it.id == unified.id }
        assertNotNull("Unified preset must remain intact", remaining)
        assertEquals(PhotoLookFilter.CYBER_NEON, remaining!!.look?.lookFilter)
        assertEquals(40f, remaining.camera?.fovDegrees ?: 0f, 0.01f)
    }

    @Test
    fun selectiveApplyAndRlvaBatteryCapabilityGuardsSkipOnlyBlockedDomains() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val rig = CameraRig().apply {
            fovDegrees = 35f
            rollDegrees = 5f
        }

        host.setBatterySaverEnabled(false)
        host.setRlvaEnabled(false)
        host.auroraWeather.setPhototoolsSkyPreset("Golden Hour", azimuthDeg = 245f, elevationDeg = 18f)
        host.auroraWeather.setWeatherPreset(WeatherPreset.GENTLE_SNOW)
        host.auroraWeather.updateCinematicLook(
            CinematicLookSettings(lookFilter = PhotoLookFilter.GOLDEN_FILM, toneMapper = ToneMapperCurve.AGX),
        )
        host.setShadowDetail(2)
        host.setSsaoQuality(SsaoQuality.HIGH)
        host.setAntiAliasingMode(AntiAliasingMode.MSAA_4X)
        host.setSsrEnabled(true)

        val preset = requireNotNull(
            host.saveUnifiedVisualPreset(
                name = "Golden Full",
                includeDomains = setOf(
                    UnifiedPresetDomain.SKY,
                    UnifiedPresetDomain.LOOK,
                    UnifiedPresetDomain.QUALITY,
                    UnifiedPresetDomain.CAMERA,
                ),
                cameraRig = rig,
            ),
        )

        // Reset live state to baseline.
        host.auroraWeather.setPhototoolsSkyPreset("Region", azimuthDeg = 45f, elevationDeg = 55f)
        host.auroraWeather.setWeatherPreset(WeatherPreset.CLEAR)
        host.auroraWeather.resetCinematicLook()
        host.setShadowDetail(0)
        host.setSsaoQuality(SsaoQuality.OFF)
        host.setSsrEnabled(false)
        rig.fovDegrees = 60f

        // 1. Selective apply: QUALITY + CAMERA only (Sky and Look must remain untouched).
        val selectiveResult = host.applyUnifiedVisualPreset(
            preset = preset,
            domains = setOf(UnifiedPresetDomain.QUALITY, UnifiedPresetDomain.CAMERA),
            cameraRig = rig,
        )
        assertEquals(setOf(UnifiedPresetDomain.QUALITY, UnifiedPresetDomain.CAMERA), selectiveResult.appliedDomains)
        assertTrue(selectiveResult.skippedDomains.isEmpty())
        assertEquals("Region", host.phototoolsSkyState.value.activePreset)
        assertEquals(PhotoLookFilter.NEUTRAL, host.cinematicLook.value.lookFilter)
        assertEquals(2, host.shadowDetail.value)
        assertEquals(SsaoQuality.HIGH, host.ssaoQuality.value)
        assertEquals(35f, rig.fovDegrees, 0.01f)

        // 2. RLVa environment lock skips SKY and LOOK, while applying QUALITY, and null cameraRig skips CAMERA without error.
        host.setRlvaEnabled(true)
        val _ = host.session.rlva.processCommand(
            objectId = java.util.UUID.randomUUID(),
            objectName = "TestRelay",
            rawMessage = "@setenv=n",
        )
        val rlvaResult = host.applyUnifiedVisualPreset(
            preset = preset,
            domains = preset.includedDomains,
            cameraRig = null,
        )
        assertEquals(UnifiedPresetSkipReason.RLVA_ENVIRONMENT_LOCKED, rlvaResult.skippedDomains[UnifiedPresetDomain.SKY])
        assertEquals(UnifiedPresetSkipReason.RLVA_ENVIRONMENT_LOCKED, rlvaResult.skippedDomains[UnifiedPresetDomain.LOOK])
        assertEquals(UnifiedPresetSkipReason.CAMERA_RIG_UNAVAILABLE, rlvaResult.skippedDomains[UnifiedPresetDomain.CAMERA])
        assertFalse(UnifiedPresetDomain.LOOK in rlvaResult.appliedDomains)
        assertTrue(UnifiedPresetDomain.QUALITY in rlvaResult.appliedDomains)
        assertEquals("Region", host.phototoolsSkyState.value.activePreset)
        assertEquals(PhotoLookFilter.NEUTRAL, host.cinematicLook.value.lookFilter)

        // 3. Battery saver skips LOOK only.
        host.setRlvaEnabled(false)
        host.auroraWeather.resetCinematicLook()
        host.setBatterySaverEnabled(true)
        val batteryResult = host.applyUnifiedVisualPreset(
            preset = preset,
            domains = setOf(UnifiedPresetDomain.SKY, UnifiedPresetDomain.LOOK),
            cameraRig = rig,
        )
        assertEquals(UnifiedPresetSkipReason.POSTFX_BATTERY_SAVER, batteryResult.skippedDomains[UnifiedPresetDomain.LOOK])
        assertTrue(UnifiedPresetDomain.SKY in batteryResult.appliedDomains)
        assertEquals("Golden Hour", host.phototoolsSkyState.value.activePreset)
        assertEquals(PhotoLookFilter.NEUTRAL, host.cinematicLook.value.lookFilter)
    }

    @Test
    fun pinnedStripComposerHoverHeightAndForceRebakeWorkInPhototoolsDrawer() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.setBatterySaverEnabled(false)
        host.setRlvaEnabled(false)
        host.setLocalHoverHeight(0f, syncImmediately = false)
        val rig = CameraRig().apply { fovDegrees = 48f }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                PhototoolsDrawer(
                    host = host,
                    cameraRig = rig,
                )
            }
        }

        // Pinned strip is visible on CAPTURE tab and remains visible when switching to ENVIRONMENT, LOOK, and CAMERA.
        val _ = composeRule.onNodeWithTag("phototools_scene_presets_strip").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("phototools_tab_environment").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("phototools_scene_presets_strip").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("phototools_tab_look").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("phototools_scene_presets_strip").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("phototools_tab_camera").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("phototools_scene_presets_strip").assertIsDisplayed()

        // Open inline Save composer, enter a name, and save.
        val _ = composeRule.onNodeWithTag("phototools_scene_preset_save_toggle").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("phototools_scene_preset_composer").assertIsDisplayed()
        composeRule.onNodeWithTag("phototools_scene_preset_name_input").performTextInput("Studio Portrait")
        val _ = composeRule.onNodeWithTag("phototools_scene_preset_save_confirm").performClick()
        composeRule.waitForIdle()

        val savedPreset = requireNotNull(host.unifiedVisualPresets.value.firstOrNull { it.name == "Studio Portrait" })
        val _ = composeRule.onNodeWithTag("phototools_scene_preset_chip_${savedPreset.id}")
            .assertIsDisplayed()
            .assertIsSelected()
        val _ = composeRule.onNodeWithText("Active: Studio Portrait").assertIsDisplayed()

        // Switch back to CAPTURE tab and verify Avatar Hover Height slider and Force Rebake button.
        val _ = composeRule.onNodeWithTag("phototools_tab_capture").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("phototools_hover_height_slider")
            .performScrollTo()
            .performSemanticsAction(SemanticsActions.SetProgress) { val _ = it(0.25f) }
        composeRule.waitForIdle()
        assertEquals(0.25f, host.localHoverHeight.value, 0.02f)

        val _ = composeRule.onNodeWithTag("phototools_force_rebake")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("phototools_rebake_status")
            .performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    fun qualityClampingAndLookGatingRespectTierBatteryAndThermalStates() = runTest {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val prevTier = host.deviceTierState.value
        val prevBackend = host.renderBackendStatus.value
        val prevBattery = host.batterySaverEnabled.value
        val highPreset = UnifiedVisualPreset(
            id = "ultra-scene",
            name = "Ultra Studio",
            look = CinematicLookSettings(
                lookFilter = PhotoLookFilter.GOLDEN_FILM,
                toneMapper = ToneMapperCurve.AGX_GOLDEN,
            ),
            quality = UnifiedQualitySnapshot(
                shadowDetail = 2,
                shadowResolutionScale = 1.5f,
                lodFactor = 2.0f,
                antiAliasingMode = AntiAliasingMode.MSAA_4X,
                ssaoQuality = SsaoQuality.HIGH,
                ssrEnabled = true,
                glowOn = true,
                dynamicSkyIbl = true,
            ),
        )
        val filamentStatus = RenderBackendStatus(
            requestedBackend = RenderEngineBackend.FILAMENT,
            activeBackend = RenderEngineBackend.FILAMENT,
            detectedGlesMajor = 3,
            detectedGlesMinor = 2,
        )

        fun resetBaseline() {
            host.auroraWeather.resetCinematicLook()
            host.setShadowDetail(0)
            host.setShadowResolutionScale(0.5f)
            host.setLodFactor(0.5f)
            host.setAntiAliasingMode(AntiAliasingMode.NONE)
            host.setSsaoQuality(SsaoQuality.OFF)
            host.setSsrEnabled(false)
            host.setGlowOn(false)
            host.setDynamicSkyIbl(false)
            host.clearUnifiedPresetNotice()
        }

        try {
            host.renderBackendStatus.value = filamentStatus

            // 1. Unconstrained STANDARD applies all eight quality fields and LOOK without clamping or skipping.
            host.applyRuntimeDeviceTierReclassification(DeviceTier.STANDARD)
            host.setBatterySaverEnabled(false)
            host.displayPowerMonitor.setThermalOverrideForTesting(null)
            resetBaseline()

            val standardResult = host.applyUnifiedVisualPreset(
                preset = highPreset,
                domains = setOf(UnifiedPresetDomain.QUALITY, UnifiedPresetDomain.LOOK),
            )
            assertEquals(setOf(UnifiedPresetDomain.QUALITY, UnifiedPresetDomain.LOOK), standardResult.appliedDomains)
            assertTrue(standardResult.skippedDomains.isEmpty())
            assertTrue(standardResult.clampedDomains.isEmpty())
            assertFalse(standardResult.hasNotices)
            assertEquals(PhotoLookFilter.GOLDEN_FILM, host.cinematicLook.value.lookFilter)
            assertEquals(2, host.shadowDetail.value)
            assertEquals(2, host.prefs.shadowDetail)
            assertEquals(1.5f, host.shadowResolutionScale.value, 0.001f)
            assertEquals(1.5f, host.prefs.shadowResolutionScale, 0.001f)
            assertEquals(2.0f, host.lodFactor.value, 0.001f)
            assertEquals(2.0f, host.prefs.lodFactor, 0.001f)
            assertEquals(AntiAliasingMode.MSAA_4X, host.antiAliasingMode.value)
            assertEquals(AntiAliasingMode.MSAA_4X, host.prefs.antiAliasingMode)
            assertEquals(SsaoQuality.HIGH, host.ssaoQuality.value)
            assertEquals(SsaoQuality.HIGH, host.prefs.ssaoQuality)
            assertTrue(host.ssrEnabled.value)
            assertTrue(host.prefs.ssrEnabled)
            assertTrue(host.glowOn.value)
            assertTrue(host.prefs.glowOn)
            assertTrue(host.dynamicSkyIbl.value)
            assertTrue(host.prefs.dynamicSkyIbl)

            // 2. DeviceTier.CONSTRAINED clamps QUALITY in flows & prefs and skips LOOK with POSTFX_CONSTRAINED_TIER.
            host.applyRuntimeDeviceTierReclassification(DeviceTier.CONSTRAINED)
            host.setBatterySaverEnabled(false)
            host.displayPowerMonitor.setThermalOverrideForTesting(null)
            resetBaseline()

            val constrainedResult = host.applyUnifiedVisualPreset(
                preset = highPreset,
                domains = setOf(UnifiedPresetDomain.QUALITY, UnifiedPresetDomain.LOOK),
            )
            assertEquals(setOf(UnifiedPresetDomain.QUALITY), constrainedResult.appliedDomains)
            assertEquals(UnifiedPresetClampReason.CONSTRAINED_TIER, constrainedResult.clampedDomains[UnifiedPresetDomain.QUALITY])
            assertEquals(UnifiedPresetSkipReason.POSTFX_CONSTRAINED_TIER, constrainedResult.skippedDomains[UnifiedPresetDomain.LOOK])
            assertEquals(PhotoLookFilter.NEUTRAL, host.cinematicLook.value.lookFilter)
            assertEquals(1, host.shadowDetail.value)
            assertEquals(1, host.prefs.shadowDetail)
            assertEquals(DeviceTierDefaults.CONSTRAINED.shadowResolutionScale, host.shadowResolutionScale.value, 0.001f)
            assertEquals(DeviceTierDefaults.CONSTRAINED.shadowResolutionScale, host.prefs.shadowResolutionScale, 0.001f)
            assertEquals(DeviceTierDefaults.CONSTRAINED.lodFactor, host.lodFactor.value, 0.001f)
            assertEquals(DeviceTierDefaults.CONSTRAINED.lodFactor, host.prefs.lodFactor, 0.001f)
            assertEquals(AntiAliasingMode.NONE, host.antiAliasingMode.value)
            assertEquals(AntiAliasingMode.NONE, host.prefs.antiAliasingMode)
            assertEquals(SsaoQuality.OFF, host.ssaoQuality.value)
            assertEquals(SsaoQuality.OFF, host.prefs.ssaoQuality)
            assertFalse(host.ssrEnabled.value)
            assertFalse(host.prefs.ssrEnabled)
            assertFalse(host.glowOn.value)
            assertFalse(host.prefs.glowOn)
            assertFalse(host.dynamicSkyIbl.value)
            assertFalse(host.prefs.dynamicSkyIbl)

            // 3. Battery Saver clamps QUALITY (shadowDetail=0) in flows & prefs and skips LOOK with POSTFX_BATTERY_SAVER.
            host.applyRuntimeDeviceTierReclassification(DeviceTier.STANDARD)
            host.setBatterySaverEnabled(true)
            host.displayPowerMonitor.setThermalOverrideForTesting(null)
            resetBaseline()

            val batteryResult = host.applyUnifiedVisualPreset(
                preset = highPreset,
                domains = setOf(UnifiedPresetDomain.QUALITY, UnifiedPresetDomain.LOOK),
            )
            assertEquals(setOf(UnifiedPresetDomain.QUALITY), batteryResult.appliedDomains)
            assertEquals(UnifiedPresetClampReason.BATTERY_SAVER, batteryResult.clampedDomains[UnifiedPresetDomain.QUALITY])
            assertEquals(UnifiedPresetSkipReason.POSTFX_BATTERY_SAVER, batteryResult.skippedDomains[UnifiedPresetDomain.LOOK])
            assertEquals(PhotoLookFilter.NEUTRAL, host.cinematicLook.value.lookFilter)
            assertEquals(0, host.shadowDetail.value)
            assertEquals(0, host.prefs.shadowDetail)
            assertEquals(DeviceTierDefaults.CONSTRAINED.shadowResolutionScale, host.prefs.shadowResolutionScale, 0.001f)
            assertEquals(DeviceTierDefaults.CONSTRAINED.lodFactor, host.prefs.lodFactor, 0.001f)
            assertEquals(AntiAliasingMode.NONE, host.prefs.antiAliasingMode)
            assertEquals(SsaoQuality.OFF, host.prefs.ssaoQuality)
            assertFalse(host.prefs.ssrEnabled)
            assertFalse(host.prefs.glowOn)
            assertFalse(host.prefs.dynamicSkyIbl)

            // 4. Thermal PRE_THROTTLE clamps QUALITY and skips LOOK with POSTFX_THERMAL_PRE_THROTTLE.
            host.setBatterySaverEnabled(false)
            host.displayPowerMonitor.setThermalOverrideForTesting(
                DevicePowerDisplayMonitor.ThermalSensorOverride(
                    thermalThrottling = false,
                    thermalHeadroom = 0.80f,
                ),
            )
            resetBaseline()

            val preThrottleResult = host.applyUnifiedVisualPreset(
                preset = highPreset,
                domains = setOf(UnifiedPresetDomain.QUALITY, UnifiedPresetDomain.LOOK),
            )
            assertEquals(setOf(UnifiedPresetDomain.QUALITY), preThrottleResult.appliedDomains)
            assertEquals(UnifiedPresetClampReason.THERMAL_PRE_THROTTLE, preThrottleResult.clampedDomains[UnifiedPresetDomain.QUALITY])
            assertEquals(UnifiedPresetSkipReason.POSTFX_THERMAL_PRE_THROTTLE, preThrottleResult.skippedDomains[UnifiedPresetDomain.LOOK])
            assertEquals(PhotoLookFilter.NEUTRAL, host.cinematicLook.value.lookFilter)
            assertEquals(0, host.shadowDetail.value)
            assertEquals(0, host.prefs.shadowDetail)
            assertEquals(DeviceTierDefaults.CONSTRAINED.shadowResolutionScale, host.prefs.shadowResolutionScale, 0.001f)
            assertEquals(DeviceTierDefaults.CONSTRAINED.lodFactor, host.prefs.lodFactor, 0.001f)
            assertEquals(AntiAliasingMode.NONE, host.prefs.antiAliasingMode)
            assertEquals(SsaoQuality.OFF, host.prefs.ssaoQuality)
            assertFalse(host.prefs.ssrEnabled)
            assertFalse(host.prefs.glowOn)
            assertFalse(host.prefs.dynamicSkyIbl)

            // 5. Thermal THROTTLED clamps QUALITY and skips LOOK with POSTFX_THERMAL_THROTTLING.
            host.displayPowerMonitor.setThermalOverrideForTesting(
                DevicePowerDisplayMonitor.ThermalSensorOverride(
                    thermalThrottling = true,
                    thermalHeadroom = 0.95f,
                ),
            )
            resetBaseline()

            val throttledResult = host.applyUnifiedVisualPreset(
                preset = highPreset,
                domains = setOf(UnifiedPresetDomain.QUALITY, UnifiedPresetDomain.LOOK),
            )
            assertEquals(setOf(UnifiedPresetDomain.QUALITY), throttledResult.appliedDomains)
            assertEquals(UnifiedPresetClampReason.THERMAL_THROTTLING, throttledResult.clampedDomains[UnifiedPresetDomain.QUALITY])
            assertEquals(UnifiedPresetSkipReason.POSTFX_THERMAL_THROTTLING, throttledResult.skippedDomains[UnifiedPresetDomain.LOOK])
            assertEquals(PhotoLookFilter.NEUTRAL, host.cinematicLook.value.lookFilter)
            assertEquals(0, host.shadowDetail.value)
            assertEquals(0, host.prefs.shadowDetail)
            assertEquals(DeviceTierDefaults.CONSTRAINED.shadowResolutionScale, host.prefs.shadowResolutionScale, 0.001f)
            assertEquals(DeviceTierDefaults.CONSTRAINED.lodFactor, host.prefs.lodFactor, 0.001f)
            assertEquals(AntiAliasingMode.NONE, host.prefs.antiAliasingMode)
            assertEquals(SsaoQuality.OFF, host.prefs.ssaoQuality)
            assertFalse(host.prefs.ssrEnabled)
            assertFalse(host.prefs.glowOn)
            assertFalse(host.prefs.dynamicSkyIbl)
        } finally {
            host.displayPowerMonitor.setThermalOverrideForTesting(null)
            host.setBatterySaverEnabled(prevBattery)
            host.applyRuntimeDeviceTierReclassification(prevTier)
            host.renderBackendStatus.value = prevBackend
            host.clearUnifiedPresetNotice()
        }
    }

    @Test
    fun presetStripDisplaysDismissiblePoliteNoticeForConstrainedAndPreThrottleClamps() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val prevTier = host.deviceTierState.value
        val prevBackend = host.renderBackendStatus.value
        val prevBattery = host.batterySaverEnabled.value
        val filamentStatus = RenderBackendStatus(
            requestedBackend = RenderEngineBackend.FILAMENT,
            activeBackend = RenderEngineBackend.FILAMENT,
            detectedGlesMajor = 3,
            detectedGlesMinor = 2,
        )

        try {
            host.renderBackendStatus.value = filamentStatus
            host.applyRuntimeDeviceTierReclassification(DeviceTier.STANDARD)
            host.setBatterySaverEnabled(false)
            host.displayPowerMonitor.setThermalOverrideForTesting(null)
            host.clearUnifiedPresetNotice()

            host.auroraWeather.updateCinematicLook(
                CinematicLookSettings(lookFilter = PhotoLookFilter.GOLDEN_FILM),
            )
            host.setShadowDetail(2)
            host.setShadowResolutionScale(1.5f)
            host.setLodFactor(2.0f)
            host.setAntiAliasingMode(AntiAliasingMode.MSAA_4X)
            host.setSsaoQuality(SsaoQuality.HIGH)
            host.setSsrEnabled(true)
            host.setGlowOn(true)
            host.setDynamicSkyIbl(true)

            val saved = requireNotNull(
                host.saveUnifiedVisualPreset(
                    name = "Cinema Ultra",
                    includeDomains = setOf(UnifiedPresetDomain.QUALITY, UnifiedPresetDomain.LOOK),
                    cameraRig = null,
                ),
            )

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    PhototoolsDrawer(
                        host = host,
                        cameraRig = null,
                    )
                }
            }
            composeRule.waitForIdle()

            // Unconstrained STANDARD: applying produces no cap/skip notice.
            val _ = composeRule.onNodeWithTag("phototools_scene_preset_chip_${saved.id}").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("phototools_scene_preset_notice").assertDoesNotExist()

            // Constrained tier: displays dismissible polite inline notice with both clamp and skip reasons.
            host.applyRuntimeDeviceTierReclassification(DeviceTier.CONSTRAINED)
            val _ = composeRule.onNodeWithTag("phototools_scene_preset_chip_${saved.id}").performClick()
            composeRule.waitForIdle()
            val constrainedLabel = app.getString(R.string.phototools_scene_preset_skip_constrained_tier)
            val _ = composeRule.onNodeWithTag("phototools_scene_preset_notice")
                .assertIsDisplayed()
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
                .assertTextContains(constrainedLabel, substring = true)

            // Dismissing clears the inline notice.
            val _ = composeRule.onNodeWithTag("phototools_scene_preset_notice_dismiss").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("phototools_scene_preset_notice").assertDoesNotExist()

            // Thermal PRE_THROTTLE: displays inline notice with thermal pre-throttle reason.
            host.applyRuntimeDeviceTierReclassification(DeviceTier.STANDARD)
            host.displayPowerMonitor.setThermalOverrideForTesting(
                DevicePowerDisplayMonitor.ThermalSensorOverride(
                    thermalThrottling = false,
                    thermalHeadroom = 0.80f,
                ),
            )
            val _ = composeRule.onNodeWithTag("phototools_scene_preset_chip_${saved.id}").performClick()
            composeRule.waitForIdle()
            val preThrottleLabel = app.getString(R.string.phototools_scene_preset_skip_thermal_pre_throttle)
            val _ = composeRule.onNodeWithTag("phototools_scene_preset_notice")
                .assertIsDisplayed()
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
                .assertTextContains(preThrottleLabel, substring = true)
        } finally {
            host.displayPowerMonitor.setThermalOverrideForTesting(null)
            host.setBatterySaverEnabled(prevBattery)
            host.applyRuntimeDeviceTierReclassification(prevTier)
            host.renderBackendStatus.value = prevBackend
            host.clearUnifiedPresetNotice()
        }
    }

    @Test
    fun governorConserveSkipsLookDomainAndDisplaysNoticeInPresetStrip() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val prevTier = host.deviceTierState.value
        val prevBackend = host.renderBackendStatus.value
        val prevBattery = host.batterySaverEnabled.value
        val prevStats = host.latestWorldStats.value
        val filamentStatus = RenderBackendStatus(
            requestedBackend = RenderEngineBackend.FILAMENT,
            activeBackend = RenderEngineBackend.FILAMENT,
            detectedGlesMajor = 3,
            detectedGlesMinor = 2,
        )

        try {
            host.renderBackendStatus.value = filamentStatus
            host.applyRuntimeDeviceTierReclassification(DeviceTier.STANDARD)
            host.setBatterySaverEnabled(false)
            host.displayPowerMonitor.setThermalOverrideForTesting(null)
            host.latestWorldStats.value = WorldStats(budgetTier = BudgetTier.FULL.name)
            host.clearUnifiedPresetNotice()

            host.auroraWeather.updateCinematicLook(
                CinematicLookSettings(lookFilter = PhotoLookFilter.GOLDEN_FILM),
            )
            val saved = requireNotNull(
                host.saveUnifiedVisualPreset(
                    name = "Conserve Scene",
                    includeDomains = setOf(UnifiedPresetDomain.LOOK),
                    cameraRig = null,
                ),
            )
            host.auroraWeather.updateCinematicLook(CinematicLookSettings.DEFAULT)

            // Enter governor Conserve mode via live WorldStats.
            host.latestWorldStats.value = WorldStats(budgetTier = BudgetTier.CONSERVE.name)
            val conserveResult = runBlocking {
                host.applyUnifiedVisualPreset(
                    preset = saved,
                    domains = setOf(UnifiedPresetDomain.LOOK),
                )
            }
            assertEquals(
                UnifiedPresetSkipReason.POSTFX_GOVERNOR_CONSERVE,
                conserveResult.skippedDomains[UnifiedPresetDomain.LOOK],
            )
            assertEquals(PhotoLookFilter.NEUTRAL, host.cinematicLook.value.lookFilter)

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    PhototoolsDrawer(
                        host = host,
                        cameraRig = null,
                    )
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("phototools_scene_preset_chip_${saved.id}").performClick()
            composeRule.waitForIdle()
            val conserveLabel = app.getString(FeatureWorldToolsR.string.phototools_scene_preset_skip_governor_conserve)
            val _ = composeRule.onNodeWithTag("phototools_scene_preset_notice")
                .assertIsDisplayed()
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
                .assertTextContains(conserveLabel, substring = true)
        } finally {
            host.latestWorldStats.value = prevStats
            host.displayPowerMonitor.setThermalOverrideForTesting(null)
            host.setBatterySaverEnabled(prevBattery)
            host.applyRuntimeDeviceTierReclassification(prevTier)
            host.renderBackendStatus.value = prevBackend
            host.clearUnifiedPresetNotice()
        }
    }
}
