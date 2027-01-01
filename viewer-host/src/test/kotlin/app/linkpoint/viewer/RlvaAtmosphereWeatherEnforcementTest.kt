package app.linkpoint.viewer

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.env.WeatherPreset
import app.linkpoint.core.scene.CinematicLookSettings
import app.linkpoint.core.scene.PhotoLookFilter
import app.linkpoint.core.scene.SavedLookPreset
import app.linkpoint.core.scene.StudioBackdropMode
import app.linkpoint.core.scene.StudioLightState
import app.linkpoint.viewer.data.Prefs
import kotlinx.coroutines.test.runTest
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
 * Verifies that RLVa `@setenv=n` blocks atmosphere, aurora, god rays, fog density, and dynamic
 * weather mutations in [ViewerHost] and [ViewerHostAuroraWeatherController] when RLVa is enabled,
 * while allowing mutations when RLVa is disabled even if stale restrictions exist.
 */
@RunWith(RobolectricTestRunner::class)
class RlvaAtmosphereWeatherEnforcementTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val createdHosts = mutableListOf<ViewerHost>()

    @After
    fun tearDownHosts() {
        for (host in createdHosts) {
            host.close()
        }
        createdHosts.clear()
    }

    private fun createHost(name: String): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("rlva_env_${name}_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        return ViewerHost(app, Prefs(sp, DeviceTierDefaults.STANDARD)).also { createdHosts += it }
    }

    @Test
    fun setenvLockBlocksAuroraGodRaysFogAndWeatherMutationsWhenRlvaEnabled() {
        val host = createHost("blocked")
        host.setRlvaEnabled(true)
        val collarId = UUID.fromString("eeee0000-0000-4000-8000-000000000001")
        val _ = host.session.rlva.processCommand(collarId, "Collar", "@setenv=n")
        assertFalse(host.session.rlva.canSetEnvironment())

        val initialAurora = host.auroraSettings.value
        val initialWeather = host.weatherSettings.value
        val initialSkyState = host.phototoolsSkyState.value

        host.auroraWeather.setAuroraSkyEnabled(!initialAurora.skyAuroraEnabled)
        host.auroraWeather.setAuroraSkyIntensity(0.95f)
        host.auroraWeather.setPhototoolsWaterPreset("Clear Tropical")
        host.auroraWeather.setWeatherPreset(WeatherPreset.THUNDERSTORM)
        host.auroraWeather.updateWeatherSettings(
            WeatherPreset.LIGHT_RAIN.toSettings(shelterCullingEnabled = !initialWeather.shelterCullingEnabled)
                .copy(intensity = 0.9f, windSpeed = 0.8f, lightningFrequency = 0.7f),
        )
        host.setAuroraGodRaysEnabled(!initialAurora.godRaysEnabled)
        host.setAuroraGodRaysIntensity(0.88f)
        host.setAuroraSkyForcePreview(!initialAurora.skyAuroraForcePreview)
        host.setAuroraCloudsPaused(!initialAurora.cloudsPaused)
        host.setAuroraFogDensityMultiplier(1.75f)

        assertEquals(initialAurora, host.auroraSettings.value)
        assertEquals(initialWeather, host.weatherSettings.value)
        assertEquals(initialSkyState, host.phototoolsSkyState.value)
    }

    @Test
    fun disabledRlvaAllowsAtmosphereAndWeatherMutationsEvenWithStoredSetenvLock() {
        val host = createHost("disabled_bypass")
        host.setRlvaEnabled(true)
        val collarId = UUID.fromString("eeee0000-0000-4000-8000-000000000002")
        val _ = host.session.rlva.processCommand(collarId, "Collar", "@setenv=n")
        assertFalse(host.session.rlva.canSetEnvironment())

        host.setRlvaEnabled(false)
        assertTrue(host.session.rlva.canSetEnvironment())

        val targetSkyEnabled = !host.auroraSettings.value.skyAuroraEnabled
        val targetGodRaysEnabled = !host.auroraSettings.value.godRaysEnabled
        val targetForcePreview = !host.auroraSettings.value.skyAuroraForcePreview
        val targetCloudsPaused = !host.auroraSettings.value.cloudsPaused
        val targetShelter = !host.weatherSettings.value.shelterCullingEnabled

        host.auroraWeather.setAuroraSkyEnabled(targetSkyEnabled)
        host.auroraWeather.setAuroraSkyIntensity(0.85f)
        host.auroraWeather.setPhototoolsWaterPreset("Deep Ocean")
        host.setAuroraGodRaysEnabled(targetGodRaysEnabled)
        host.setAuroraGodRaysIntensity(0.65f)
        host.setAuroraSkyForcePreview(targetForcePreview)
        host.setAuroraCloudsPaused(targetCloudsPaused)
        host.setAuroraFogDensityMultiplier(1.6f)
        host.auroraWeather.setWeatherPreset(WeatherPreset.THUNDERSTORM)
        host.auroraWeather.updateWeatherSettings(
            WeatherPreset.LIGHT_RAIN.toSettings(shelterCullingEnabled = targetShelter)
                .copy(intensity = 0.75f, windSpeed = 0.55f, lightningFrequency = 0.35f),
        )

        val aurora = host.auroraSettings.value
        assertEquals(targetSkyEnabled, aurora.skyAuroraEnabled)
        assertEquals(0.85f, aurora.skyAuroraIntensity, 1e-4f)
        assertEquals(targetGodRaysEnabled, aurora.godRaysEnabled)
        assertEquals(0.65f, aurora.godRaysIntensity, 1e-4f)
        assertEquals(targetForcePreview, aurora.skyAuroraForcePreview)
        assertEquals(targetCloudsPaused, aurora.cloudsPaused)
        assertEquals(1.6f, aurora.fogDensityMultiplier, 1e-4f)
        assertEquals("Deep Ocean", host.phototoolsSkyState.value.activeWaterPreset)

        val weather = host.weatherSettings.value
        assertEquals(WeatherPreset.LIGHT_RAIN, weather.preset)
        assertEquals(0.75f, weather.intensity, 1e-4f)
        assertEquals(0.55f, weather.windSpeed, 1e-4f)
        assertEquals(0.35f, weather.lightningFrequency, 1e-4f)
        assertEquals(targetShelter, weather.shelterCullingEnabled)
    }

    @Test
    fun setenvLockBlocksCinematicLookBloomAndUnifiedPresetLookWhileAllowingPresetSaveDelete() = runTest {
        val host = createHost("look_bloom_blocked")
        val initialLook = CinematicLookSettings.DEFAULT.copy(
            lookFilter = PhotoLookFilter.GOLDEN_FILM,
            exposureEv = 0.5f,
        )
        host.auroraWeather.updateCinematicLook(initialLook)
        host.setAuroraBloomStrength(0.6f)
        host.auroraWeather.saveCurrentLookPreset("Baseline")
        val savedPreset = SavedLookPreset(
            id = "preset-noir",
            name = "Noir",
            settings = CinematicLookSettings.DEFAULT.copy(
                lookFilter = PhotoLookFilter.NOIR,
                studioBackdrop = StudioBackdropMode.STUDIO_BLACK,
                studioLight = StudioLightState(enabled = true),
            ),
        )
        val unifiedPreset = UnifiedVisualPreset(
            id = "scene-1",
            name = "Scene 1",
            sky = UnifiedSkySnapshot(activePreset = "Sunset", sunAzimuthDeg = 265f, sunElevationDeg = 6f),
            look = savedPreset.settings,
            quality = UnifiedQualitySnapshot(shadowDetail = 2),
        )

        host.setRlvaEnabled(true)
        val collarId = UUID.fromString("eeee0000-0000-4000-8000-000000000003")
        val _ = host.session.rlva.processCommand(collarId, "Collar", "@setenv=n")
        assertFalse(host.session.rlva.canSetEnvironment())

        val lockedBloom = host.auroraSettings.value.bloomStrength
        val lockedPrefBloom = host.prefs.auroraBloomStrength

        host.auroraWeather.updateCinematicLook(savedPreset.settings)
        host.auroraWeather.resetCinematicLook()
        host.auroraWeather.applySavedLookPreset(savedPreset)
        host.setAuroraBloomStrength(1.35f)

        assertEquals(initialLook, host.cinematicLook.value)
        assertEquals(initialLook, host.prefs.loadCinematicLook())
        assertEquals(lockedBloom, host.auroraSettings.value.bloomStrength, 1e-4f)
        assertEquals(lockedPrefBloom, host.prefs.auroraBloomStrength, 1e-4f)

        val applyResult = host.applyUnifiedVisualPreset(
            preset = unifiedPreset,
            domains = setOf(UnifiedPresetDomain.SKY, UnifiedPresetDomain.LOOK, UnifiedPresetDomain.QUALITY),
            cameraRig = null,
        )
        assertEquals(UnifiedPresetSkipReason.RLVA_ENVIRONMENT_LOCKED, applyResult.skippedDomains[UnifiedPresetDomain.SKY])
        assertEquals(UnifiedPresetSkipReason.RLVA_ENVIRONMENT_LOCKED, applyResult.skippedDomains[UnifiedPresetDomain.LOOK])
        assertFalse(UnifiedPresetDomain.LOOK in applyResult.appliedDomains)
        assertTrue(UnifiedPresetDomain.QUALITY in applyResult.appliedDomains)
        assertEquals(initialLook, host.cinematicLook.value)

        // Saving and deleting saved look presets remains allowed without mutating active cinematicLook.
        host.auroraWeather.saveCurrentLookPreset("Saved While Locked")
        val savedWhileLocked = host.savedLookPresets.value.firstOrNull { it.name == "Saved While Locked" }
        assertTrue(savedWhileLocked != null)
        host.auroraWeather.deleteSavedLookPreset(savedWhileLocked!!.id)
        assertFalse(host.savedLookPresets.value.any { it.id == savedWhileLocked.id })
        assertEquals(initialLook, host.cinematicLook.value)

        // Disabling RLVa restores mutators even if stale restrictions existed.
        host.setRlvaEnabled(false)
        host.auroraWeather.applySavedLookPreset(savedPreset)
        host.setAuroraBloomStrength(1.25f)
        assertEquals(savedPreset.settings.sanitized(), host.cinematicLook.value)
        assertEquals(1.25f, host.auroraSettings.value.bloomStrength, 1e-4f)
        assertEquals(1.25f, host.prefs.auroraBloomStrength, 1e-4f)

        host.auroraWeather.resetCinematicLook()
        assertEquals(CinematicLookSettings.DEFAULT, host.cinematicLook.value)
    }
}
