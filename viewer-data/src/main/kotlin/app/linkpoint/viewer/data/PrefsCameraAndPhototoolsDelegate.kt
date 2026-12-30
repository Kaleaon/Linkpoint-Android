package app.linkpoint.viewer.data

import app.linkpoint.core.diagnostics.MouselookSelfVisibility

/** Camera snap presets, mouselook, movement pad, pose stand, Phototools, and visual preset preferences. */
interface CameraAndPhototoolsPrefs {
    /** Serialized custom camera snap angle (`yawOffset|pitch|distance|decouples`), or empty if unset. */
    var customCameraSnapRaw: String

    /** Controls self avatar and attachment visibility when camera is in Mouselook mode. */
    var mouselookSelfVisibility: MouselookSelfVisibility

    /** Legacy boolean accessor kept for backward compatibility; prefer [mouselookSelfVisibility]. */
    var hideSelfInMouselook: Boolean

    /** Controls whether worn HUD attachments remain visible and interactive while in Mouselook. */
    var showHudsInMouselook: Boolean

    /** On-screen World movement pad mode (`DPAD` or `JOYSTICK`). */
    var movementControlStyle: MovementControlStyle

    /** Horizontal drag mapping for the on-screen touch joystick (`TURN` or `STRAFE`). */
    var joystickHorizontalMode: JoystickHorizontalMode

    /** Bottom-corner placement for the movement pad (`LEFT`, `RIGHT`, or `AUTO_HIDE`). */
    var thumbstickPlacement: ThumbstickPlacement

    /** 3D viewport double-tap land action (`NONE`, `AUTO_PILOT_WALK`, or `LOCAL_TELEPORT`). */
    var doubleTapLandAction: DoubleTapLandAction

    var weatherPresetKey: String
    var savedPosePresetsJson: String
    var savedGroupPosePresetsJson: String
    var poseStandAutoStand: Boolean
    var poseStandSelectedStance: String
    var cinematicLookJson: String
    var savedLookPresetsJson: String
    var showHudInSnapshot: Boolean
    var showUiInSnapshot: Boolean

    fun loadCinematicLook(): app.linkpoint.core.scene.CinematicLookSettings

    fun saveCinematicLook(settings: app.linkpoint.core.scene.CinematicLookSettings)

    fun loadSavedLookPresets(): List<app.linkpoint.core.scene.SavedLookPreset>

    fun saveSavedLookPresets(presets: List<app.linkpoint.core.scene.SavedLookPreset>)

    var unifiedVisualPresetsJson: String
    var phototoolsSkyStateJson: String

    fun loadUnifiedVisualPresets(): List<app.linkpoint.viewer.UnifiedVisualPreset>

    fun saveUnifiedVisualPresets(presets: List<app.linkpoint.viewer.UnifiedVisualPreset>)

    fun stripUnifiedPresetSkyAssetsForGridScopes(scopes: Set<String>): Boolean

    fun loadPhototoolsSkyState(): app.linkpoint.viewer.PhototoolsSkyState

    fun savePhototoolsSkyState(state: app.linkpoint.viewer.PhototoolsSkyState)
}

internal class PrefsCameraAndPhototoolsDelegate(
    private val storage: PrefsStorageHost,
) : CameraAndPhototoolsPrefs {
    override var customCameraSnapRaw: String
        get() = storage.sp.getString("custom_camera_snap", "").orEmpty()
        set(v) = storage.editPrefs { putString("custom_camera_snap", v) }

    override var mouselookSelfVisibility: MouselookSelfVisibility
        get() {
            val raw = storage.sp.getString("mouselook_self_visibility", null)
            if (raw != null) return MouselookSelfVisibility.fromKey(raw)
            if (storage.sp.contains("hide_self_in_mouselook")) {
                return if (storage.sp.getBoolean("hide_self_in_mouselook", true)) {
                    MouselookSelfVisibility.HIDE_ALL
                } else {
                    MouselookSelfVisibility.SHOW_ALL
                }
            }
            return MouselookSelfVisibility.HIDE_ALL
        }
        set(v) = storage.editPrefs {
            putString("mouselook_self_visibility", v.storageKey)
            putBoolean("hide_self_in_mouselook", v != MouselookSelfVisibility.SHOW_ALL)
        }

    override var hideSelfInMouselook: Boolean
        get() = mouselookSelfVisibility != MouselookSelfVisibility.SHOW_ALL
        set(v) {
            mouselookSelfVisibility = if (v) MouselookSelfVisibility.HIDE_ALL else MouselookSelfVisibility.SHOW_ALL
        }

    override var showHudsInMouselook: Boolean
        get() = storage.sp.getBoolean("show_huds_in_mouselook", false)
        set(v) = storage.editPrefs { putBoolean("show_huds_in_mouselook", v) }

    override var movementControlStyle: MovementControlStyle
        get() = MovementControlStyle.fromKey(storage.sp.getString("movement_control_style", null))
        set(v) = storage.editPrefs { putString("movement_control_style", v.name) }

    override var joystickHorizontalMode: JoystickHorizontalMode
        get() = JoystickHorizontalMode.fromKey(storage.sp.getString("joystick_horizontal_mode", null))
        set(v) = storage.editPrefs { putString("joystick_horizontal_mode", v.name) }

    override var thumbstickPlacement: ThumbstickPlacement
        get() = ThumbstickPlacement.fromKey(storage.sp.getString("thumbstick_placement", null))
        set(v) = storage.editPrefs { putString("thumbstick_placement", v.name) }

    override var doubleTapLandAction: DoubleTapLandAction
        get() = DoubleTapLandAction.fromKey(storage.sp.getString("double_tap_land_action", null))
        set(v) = storage.editPrefs { putString("double_tap_land_action", v.name) }

    override var weatherPresetKey: String
        get() = storage.sp.getString("weather_preset_key", app.linkpoint.core.env.WeatherPreset.CLEAR.name)
            ?: app.linkpoint.core.env.WeatherPreset.CLEAR.name
        set(v) = storage.editPrefs { putString("weather_preset_key", v) }

    override var savedPosePresetsJson: String
        get() = storage.sp.getString("avatar_pose_presets_json", "[]") ?: "[]"
        set(v) = storage.editPrefs { putString("avatar_pose_presets_json", v) }

    override var savedGroupPosePresetsJson: String
        get() = storage.sp.getString("avatar_group_pose_presets_json", "[]") ?: "[]"
        set(v) = storage.editPrefs { putString("avatar_group_pose_presets_json", v) }

    override var poseStandAutoStand: Boolean
        get() = storage.sp.getBoolean(Prefs.KEY_POSE_STAND_AUTO_STAND, false)
        set(v) = storage.editPrefs { putBoolean(Prefs.KEY_POSE_STAND_AUTO_STAND, v) }

    override var poseStandSelectedStance: String
        get() = storage.sp.getString(Prefs.KEY_POSE_STAND_SELECTED_STANCE, "t_pose") ?: "t_pose"
        set(v) = storage.editPrefs { putString(Prefs.KEY_POSE_STAND_SELECTED_STANCE, v) }

    override var cinematicLookJson: String
        get() = storage.sp.getString("phototools_cinematic_look_json", "") ?: ""
        set(v) = storage.editPrefs { putString("phototools_cinematic_look_json", v) }

    override var savedLookPresetsJson: String
        get() = storage.sp.getString("phototools_saved_look_presets_json", "[]") ?: "[]"
        set(v) = storage.editPrefs { putString("phototools_saved_look_presets_json", v) }

    override var showHudInSnapshot: Boolean
        get() = storage.sp.getBoolean("snapshot_show_hud", false)
        set(v) = storage.editPrefs { putBoolean("snapshot_show_hud", v) }

    override var showUiInSnapshot: Boolean
        get() = storage.sp.getBoolean("snapshot_show_ui", false)
        set(v) = storage.editPrefs { putBoolean("snapshot_show_ui", v) }

    override fun loadCinematicLook(): app.linkpoint.core.scene.CinematicLookSettings = app.linkpoint.core.scene.CinematicLookCodec.decodeSettings(cinematicLookJson)

    override fun saveCinematicLook(settings: app.linkpoint.core.scene.CinematicLookSettings) {
        cinematicLookJson = app.linkpoint.core.scene.CinematicLookCodec.encodeSettings(settings)
    }

    override fun loadSavedLookPresets(): List<app.linkpoint.core.scene.SavedLookPreset> = app.linkpoint.core.scene.CinematicLookCodec.decodePresets(savedLookPresetsJson)

    override fun saveSavedLookPresets(presets: List<app.linkpoint.core.scene.SavedLookPreset>) {
        savedLookPresetsJson = app.linkpoint.core.scene.CinematicLookCodec.encodePresets(presets)
    }

    override var unifiedVisualPresetsJson: String
        get() = storage.sp.getString(Prefs.KEY_UNIFIED_VISUAL_PRESETS, "") ?: ""
        set(v) = storage.editPrefs { putString(Prefs.KEY_UNIFIED_VISUAL_PRESETS, v) }

    override var phototoolsSkyStateJson: String
        get() = storage.sp.getString(Prefs.KEY_PHOTOTOOLS_SKY_STATE, "") ?: ""
        set(v) = storage.editPrefs { putString(Prefs.KEY_PHOTOTOOLS_SKY_STATE, v) }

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
