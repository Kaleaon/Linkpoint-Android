package app.linkpoint.viewer.data

interface PrefsCameraAndPhototoolsDomain {
    /** Serialized custom camera snap angle (`yawOffset|pitch|distance|decouples`), or empty if unset. */
    var customCameraSnapRaw: String

    var weatherPresetKey: String
    var savedPosePresetsJson: String
    var savedGroupPosePresetsJson: String
    var poseStandAutoStand: Boolean
    var poseStandSelectedStance: String
    var cinematicLookJson: String
    var savedLookPresetsJson: String
    var showHudInSnapshot: Boolean
    var showUiInSnapshot: Boolean
    var unifiedVisualPresetsJson: String
    var phototoolsSkyStateJson: String

    fun loadCinematicLook(): app.linkpoint.core.scene.CinematicLookSettings
    fun saveCinematicLook(settings: app.linkpoint.core.scene.CinematicLookSettings)
    fun loadSavedLookPresets(): List<app.linkpoint.core.scene.SavedLookPreset>
    fun saveSavedLookPresets(presets: List<app.linkpoint.core.scene.SavedLookPreset>)
    fun loadUnifiedVisualPresets(): List<app.linkpoint.viewer.UnifiedVisualPreset>
    fun saveUnifiedVisualPresets(presets: List<app.linkpoint.viewer.UnifiedVisualPreset>)
    fun stripUnifiedPresetSkyAssetsForGridScopes(scopes: Set<String>): Boolean
    fun loadPhototoolsSkyState(): app.linkpoint.viewer.PhototoolsSkyState
    fun savePhototoolsSkyState(state: app.linkpoint.viewer.PhototoolsSkyState)
}

internal class PrefsCameraAndPhototoolsDelegate(
    private val host: PrefsStorageHost,
) : PrefsCameraAndPhototoolsDomain {
    override var customCameraSnapRaw: String
        get() = host.sp.getString("custom_camera_snap", "").orEmpty()
        set(v) = host.editPrefs { putString("custom_camera_snap", v) }

    override var weatherPresetKey: String
        get() = host.sp.getString("weather_preset_key", app.linkpoint.core.env.WeatherPreset.CLEAR.name)
            ?: app.linkpoint.core.env.WeatherPreset.CLEAR.name
        set(v) = host.editPrefs { putString("weather_preset_key", v) }

    override var savedPosePresetsJson: String
        get() = host.sp.getString("avatar_pose_presets_json", "[]") ?: "[]"
        set(v) = host.editPrefs { putString("avatar_pose_presets_json", v) }

    override var savedGroupPosePresetsJson: String
        get() = host.sp.getString("avatar_group_pose_presets_json", "[]") ?: "[]"
        set(v) = host.editPrefs { putString("avatar_group_pose_presets_json", v) }

    override var poseStandAutoStand: Boolean
        get() = host.sp.getBoolean(Prefs.KEY_POSE_STAND_AUTO_STAND, false)
        set(v) = host.editPrefs { putBoolean(Prefs.KEY_POSE_STAND_AUTO_STAND, v) }

    override var poseStandSelectedStance: String
        get() = host.sp.getString(Prefs.KEY_POSE_STAND_SELECTED_STANCE, "t_pose") ?: "t_pose"
        set(v) = host.editPrefs { putString(Prefs.KEY_POSE_STAND_SELECTED_STANCE, v) }

    override var cinematicLookJson: String
        get() = host.sp.getString("phototools_cinematic_look_json", "") ?: ""
        set(v) = host.editPrefs { putString("phototools_cinematic_look_json", v) }

    override var savedLookPresetsJson: String
        get() = host.sp.getString("phototools_saved_look_presets_json", "[]") ?: "[]"
        set(v) = host.editPrefs { putString("phototools_saved_look_presets_json", v) }

    override var showHudInSnapshot: Boolean
        get() = host.sp.getBoolean("snapshot_show_hud", false)
        set(v) = host.editPrefs { putBoolean("snapshot_show_hud", v) }

    override var showUiInSnapshot: Boolean
        get() = host.sp.getBoolean("snapshot_show_ui", false)
        set(v) = host.editPrefs { putBoolean("snapshot_show_ui", v) }

    override fun loadCinematicLook(): app.linkpoint.core.scene.CinematicLookSettings = app.linkpoint.core.scene.CinematicLookCodec.decodeSettings(cinematicLookJson)

    override fun saveCinematicLook(settings: app.linkpoint.core.scene.CinematicLookSettings) {
        cinematicLookJson = app.linkpoint.core.scene.CinematicLookCodec.encodeSettings(settings)
    }

    override fun loadSavedLookPresets(): List<app.linkpoint.core.scene.SavedLookPreset> = app.linkpoint.core.scene.CinematicLookCodec.decodePresets(savedLookPresetsJson)

    override fun saveSavedLookPresets(presets: List<app.linkpoint.core.scene.SavedLookPreset>) {
        savedLookPresetsJson = app.linkpoint.core.scene.CinematicLookCodec.encodePresets(presets)
    }

    override var unifiedVisualPresetsJson: String
        get() = host.sp.getString(Prefs.KEY_UNIFIED_VISUAL_PRESETS, "") ?: ""
        set(v) = host.editPrefs { putString(Prefs.KEY_UNIFIED_VISUAL_PRESETS, v) }

    override var phototoolsSkyStateJson: String
        get() = host.sp.getString(Prefs.KEY_PHOTOTOOLS_SKY_STATE, "") ?: ""
        set(v) = host.editPrefs { putString(Prefs.KEY_PHOTOTOOLS_SKY_STATE, v) }

    override fun loadUnifiedVisualPresets(): List<app.linkpoint.viewer.UnifiedVisualPreset> = app.linkpoint.viewer.UnifiedVisualPresetCodec.decode(unifiedVisualPresetsJson)

    override fun saveUnifiedVisualPresets(presets: List<app.linkpoint.viewer.UnifiedVisualPreset>) {
        unifiedVisualPresetsJson = app.linkpoint.viewer.UnifiedVisualPresetCodec.encode(presets)
    }

    override fun stripUnifiedPresetSkyAssetsForGridScopes(scopes: Set<String>): Boolean {
        if (scopes.isEmpty()) return false
        val currentPresets = loadUnifiedVisualPresets()
        if (currentPresets.isEmpty()) return false
        var changed = false
        val cleanedPresets = currentPresets.map { preset ->
            val sky = preset.sky
            if (sky != null && sky.activeAssetId != null && sky.activeAssetGridKey != null && sky.activeAssetGridKey in scopes) {
                changed = true
                preset.copy(
                    sky = sky.copy(
                        activePreset = "Region",
                        activeAssetId = null,
                        activeAssetGridKey = null,
                    ),
                )
            } else {
                preset
            }
        }
        if (changed) {
            saveUnifiedVisualPresets(cleanedPresets)
        }
        return changed
    }

    override fun loadPhototoolsSkyState(): app.linkpoint.viewer.PhototoolsSkyState {
        val decoded = app.linkpoint.viewer.PhototoolsSkyStateCodec.decode(phototoolsSkyStateJson)
        return if (decoded.activeAssetId != null) {
            decoded.copy(
                activePreset = "Region",
                activeAssetId = null,
            )
        } else {
            decoded
        }
    }

    override fun savePhototoolsSkyState(state: app.linkpoint.viewer.PhototoolsSkyState) {
        val persisted = if (state.activeAssetId != null) {
            state.copy(activeAssetId = null)
        } else {
            state
        }
        phototoolsSkyStateJson = app.linkpoint.viewer.PhototoolsSkyStateCodec.encode(persisted)
    }
}
