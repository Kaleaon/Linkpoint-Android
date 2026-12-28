package app.linkpoint.viewer

import app.linkpoint.core.env.AuroraRenderSettings
import app.linkpoint.core.env.EnvironmentSerializer
import app.linkpoint.core.env.ParsedEnvironmentSettings
import app.linkpoint.core.env.WeatherPreset
import app.linkpoint.core.env.WeatherSettings
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.scene.CinematicLookSettings
import app.linkpoint.core.scene.SavedLookPreset
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import java.util.UUID

/**
 * Cohesive feature controller for Aurora dynamic weather, EEP editor handoff,
 * phototools sky presets, and cinematic look presets, delegated from [ViewerHost].
 */
class ViewerHostAuroraWeatherController(
    private val host: ViewerHost,
) : AuroraWeatherFacade {
    override val auroraSettings: StateFlow<AuroraRenderSettings>
        get() = host.auroraSettings

    override val weatherSettings: StateFlow<WeatherSettings>
        get() = host.weatherSettings

    override val phototoolsSkyState: StateFlow<PhototoolsSkyState>
        get() = host.phototoolsSkyState

    override val cinematicLook: StateFlow<CinematicLookSettings>
        get() = host.cinematicLook

    override val savedLookPresets: StateFlow<List<SavedLookPreset>>
        get() = host.savedLookPresets

    override val pendingEepEditorSettingsItem: StateFlow<InventoryItem?>
        get() = host.pendingEepEditorSettingsItem

    override val pendingOpenEepEditor: StateFlow<Boolean>
        get() = host.pendingOpenEepEditor

    override fun setAuroraSkyEnabled(enabled: Boolean) {
        if (host.rlvaEnabled.value && !host.session.rlva.canSetEnvironment()) return
        host.prefs.auroraSkyEnabled = enabled
        host.auroraSettings.update { it.copy(skyAuroraEnabled = enabled).normalized() }
    }

    override fun setAuroraSkyIntensity(intensity: Float) {
        if (host.rlvaEnabled.value && !host.session.rlva.canSetEnvironment()) return
        val clamped = intensity.coerceIn(0f, 1f)
        host.prefs.auroraSkyIntensity = clamped
        host.auroraSettings.update { it.copy(skyAuroraIntensity = clamped).normalized() }
    }

    override fun setWeatherPreset(preset: WeatherPreset) {
        if (host.rlvaEnabled.value && !host.session.rlva.canSetEnvironment()) return
        host.prefs.weatherPresetKey = preset.name
        host.weatherSettings.value = preset.toSettings(
            shelterCullingEnabled = host.weatherSettings.value.shelterCullingEnabled,
        )
    }

    override fun updateWeatherSettings(next: WeatherSettings) {
        if (host.rlvaEnabled.value && !host.session.rlva.canSetEnvironment()) return
        host.prefs.weatherPresetKey = next.preset.name
        host.weatherSettings.value = next
    }

    override fun openEepEditorWithSettingsItem(item: InventoryItem) {
        if (!host.session.rlva.canSetEnvironment()) return
        host.pendingEepEditorSettingsItem.value = item
        host.pendingOpenEepEditor.value = true
    }

    override fun consumePendingEepEditorSettingsItem(): InventoryItem? {
        val current = host.pendingEepEditorSettingsItem.value
        if (current != null) {
            host.pendingEepEditorSettingsItem.value = null
        }
        return current
    }

    override fun consumePendingOpenEepEditor(): Boolean {
        val current = host.pendingOpenEepEditor.value
        if (current) {
            host.pendingOpenEepEditor.value = false
        }
        return current
    }

    override fun setPhototoolsSkyPreset(
        preset: String,
        azimuthDeg: Float?,
        elevationDeg: Float?,
        activeAssetId: UUID?,
    ) {
        if (host.rlvaEnabled.value && !host.session.rlva.canSetEnvironment()) return
        host.phototoolsSkyState.update { current ->
            current.copy(
                activePreset = preset,
                sunAzimuthDeg = azimuthDeg ?: current.sunAzimuthDeg,
                sunElevationDeg = elevationDeg ?: current.sunElevationDeg,
                activeAssetId = activeAssetId,
            )
        }
    }

    override suspend fun applyInventorySettingsLocally(item: InventoryItem): ParsedEnvironmentSettings? {
        val resolved = host.session.inventory.value.resolveItem(item)
        val assetId = resolved.assetId?.takeUnless { it.mostSignificantBits == 0L && it.leastSignificantBits == 0L }
            ?: throw IllegalArgumentException("This Settings item has no valid asset UUID.")
        val parsed = host.session.applySettingsAssetLocally(assetId) ?: return null
        val activeSample = host.session.environment.value.sample(System.currentTimeMillis() / 1000.0)
        val (azDeg, elDeg) = EnvironmentSerializer.quatToAzimuthAltitudeDeg(activeSample.sky.sunRotation)
        setPhototoolsSkyPreset(
            preset = item.name.ifBlank { parsed.name },
            azimuthDeg = azDeg,
            elevationDeg = elDeg,
            activeAssetId = assetId,
        )
        return parsed
    }

    override fun useSharedEnvironment() {
        host.session.clearFixedEnvironment()
        if (host.session.rlva.canSetEnvironment()) {
            setPhototoolsSkyPreset(preset = "Region", activeAssetId = null)
        }
    }

    override fun updateCinematicLook(next: CinematicLookSettings) {
        val sanitized = next.sanitized()
        host.cinematicLook.value = sanitized
        host.prefs.saveCinematicLook(sanitized)
    }

    override fun resetCinematicLook() {
        host.cinematicLook.value = CinematicLookSettings.DEFAULT
        host.prefs.saveCinematicLook(CinematicLookSettings.DEFAULT)
    }

    override fun saveCurrentLookPreset(name: String) {
        val updated = upsertSavedLookPreset(
            existing = host.savedLookPresets.value,
            name = name,
            settings = host.cinematicLook.value,
        ) ?: return
        host.savedLookPresets.value = updated
        host.prefs.saveSavedLookPresets(updated)
    }

    override fun applySavedLookPreset(preset: SavedLookPreset) {
        updateCinematicLook(preset.settings.sanitized())
    }

    override fun deleteSavedLookPreset(id: String) {
        val updated = removeSavedLookPreset(host.savedLookPresets.value, id)
        if (updated == host.savedLookPresets.value) return
        host.savedLookPresets.value = updated
        host.prefs.saveSavedLookPresets(updated)
    }
}
