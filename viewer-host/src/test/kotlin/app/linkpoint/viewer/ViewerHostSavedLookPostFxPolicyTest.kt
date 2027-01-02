package app.linkpoint.viewer

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.CinematicLookSettings
import app.linkpoint.core.scene.PhotoLookFilter
import app.linkpoint.core.scene.SavedLookPreset
import app.linkpoint.core.scene.ToneMapperCurve
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.world.DevicePowerDisplayMonitor
import app.linkpoint.viewer.world.RenderBackendStatus
import app.linkpoint.viewer.world.RenderEngineBackend
import app.linkpoint.viewer.world.WorldStats
import app.linkpoint.viewer.world.shared.BudgetTier
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

/**
 * Verifies that [ViewerHostAuroraWeatherController.applySavedLookPreset] enforces the shared
 * post-FX block policy across battery saver, thermal protection, thermal pre-throttle,
 * [DeviceTier.CONSTRAINED], and OpenGL ES 2.0 so blocked presets never mutate [ViewerHost.cinematicLook]
 * or persisted preferences.
 */
@RunWith(RobolectricTestRunner::class)
class ViewerHostSavedLookPostFxPolicyTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val createdHosts = mutableListOf<ViewerHost>()

    @After
    fun tearDownHosts() {
        for (host in createdHosts) {
            host.displayPowerMonitor.setThermalOverrideForTesting(null)
            host.close()
        }
        createdHosts.clear()
    }

    private fun createHost(): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("saved_look_policy_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        return ViewerHost(app, Prefs(sp, DeviceTierDefaults.STANDARD)).also { createdHosts += it }
    }

    @Test
    fun applySavedLookPresetRejectsBlockedPostFxStatesAndAppliesWhenUnblocked() {
        val host = createHost()
        val baseline = CinematicLookSettings.DEFAULT
        val targetPreset = SavedLookPreset(
            id = "preset-golden",
            name = "Golden Bokeh",
            settings = CinematicLookSettings.DEFAULT.copy(
                lookFilter = PhotoLookFilter.GOLDEN_FILM,
                toneMapper = ToneMapperCurve.ACES,
                exposureEv = 0.6f,
                dofEnabled = true,
                vignetteEnabled = true,
            ),
        )
        val filamentStatus = RenderBackendStatus(
            requestedBackend = RenderEngineBackend.FILAMENT,
            activeBackend = RenderEngineBackend.FILAMENT,
            detectedGlesMajor = 3,
            detectedGlesMinor = 2,
        )
        val gles2Status = RenderBackendStatus(
            requestedBackend = RenderEngineBackend.OPENGL_ES,
            activeBackend = RenderEngineBackend.OPENGL_ES,
            detectedGlesMajor = 2,
            detectedGlesMinor = 0,
        )

        host.renderBackendStatus.value = filamentStatus
        host.applyRuntimeDeviceTierReclassification(DeviceTier.STANDARD)
        host.setBatterySaverEnabled(false)
        host.displayPowerMonitor.setThermalOverrideForTesting(null)
        host.auroraWeather.updateCinematicLook(baseline)

        // 1. Battery saver blocks Saved Look preset application.
        host.setBatterySaverEnabled(true)
        host.auroraWeather.applySavedLookPreset(targetPreset)
        assertEquals(baseline, host.cinematicLook.value)
        assertEquals(baseline, host.prefs.loadCinematicLook())

        // 2. Thermal protection blocks Saved Look preset application.
        host.setBatterySaverEnabled(false)
        host.displayPowerMonitor.setThermalOverrideForTesting(
            DevicePowerDisplayMonitor.ThermalSensorOverride(
                thermalThrottling = true,
                thermalHeadroom = 0.95f,
            ),
        )
        host.auroraWeather.applySavedLookPreset(targetPreset)
        assertEquals(baseline, host.cinematicLook.value)
        assertEquals(baseline, host.prefs.loadCinematicLook())

        // 3. Thermal pre-throttle blocks Saved Look preset application.
        host.displayPowerMonitor.setThermalOverrideForTesting(
            DevicePowerDisplayMonitor.ThermalSensorOverride(
                thermalThrottling = false,
                thermalHeadroom = 0.80f,
            ),
        )
        host.auroraWeather.applySavedLookPreset(targetPreset)
        assertEquals(baseline, host.cinematicLook.value)
        assertEquals(baseline, host.prefs.loadCinematicLook())

        // 4. DeviceTier.CONSTRAINED blocks Saved Look preset application even on Filament.
        host.displayPowerMonitor.setThermalOverrideForTesting(null)
        host.applyRuntimeDeviceTierReclassification(DeviceTier.CONSTRAINED)
        host.auroraWeather.applySavedLookPreset(targetPreset)
        assertEquals(baseline, host.cinematicLook.value)
        assertEquals(baseline, host.prefs.loadCinematicLook())

        // 5. OpenGL ES 2.0 blocks Saved Look preset application on STANDARD tier.
        host.applyRuntimeDeviceTierReclassification(DeviceTier.STANDARD)
        host.renderBackendStatus.value = gles2Status
        host.auroraWeather.applySavedLookPreset(targetPreset)
        assertEquals(baseline, host.cinematicLook.value)
        assertEquals(baseline, host.prefs.loadCinematicLook())

        // 6. AdaptiveFrameGovernor CONSERVE blocks Saved Look preset application on Filament/STANDARD.
        host.renderBackendStatus.value = filamentStatus
        host.latestWorldStats.value = WorldStats(budgetTier = BudgetTier.CONSERVE.name)
        host.auroraWeather.applySavedLookPreset(targetPreset)
        assertEquals(baseline, host.cinematicLook.value)
        assertEquals(baseline, host.prefs.loadCinematicLook())

        // 7. Normal Filament on STANDARD tier with normal thermal headroom & BALANCED governor applies and persists cleanly.
        host.latestWorldStats.value = WorldStats(budgetTier = BudgetTier.BALANCED.name)
        host.auroraWeather.applySavedLookPreset(targetPreset)
        assertEquals(targetPreset.settings.sanitized(), host.cinematicLook.value)
        assertEquals(targetPreset.settings.sanitized(), host.prefs.loadCinematicLook())
    }
}
