package app.linkpoint.viewer.data

import app.linkpoint.feature.worldtools.R as WorldToolsR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR
import app.linkpoint.feature.buildstudio.R as BuildStudioR
import android.content.Context
import app.linkpoint.viewer.AppVersion
import app.linkpoint.viewer.BuildConfig
import app.linkpoint.viewer.LinkpointApp
import app.linkpoint.viewer.LocalizedContextProvider
import app.linkpoint.viewer.NotificationChannelSoundReconciler
import app.linkpoint.viewer.R
import app.linkpoint.viewer.diagnostics.AutoBugReporter
import app.linkpoint.viewer.locale.AppLanguages
import app.linkpoint.viewer.locale.AppLocaleController
import app.linkpoint.viewer.ui.isDesktopFreeformEnvironment

/**
 * `:app`-side implementation of [ViewerDataHostBridge], binding `:viewer-data` callbacks and
 * [ViewerDataStringKey] lookups to `:app`'s localized `R.string.*` catalog, `LinkpointApp`,
 * `AppVersion`, `NotificationChannelSoundReconciler`, and `AutoBugReporter`.
 */
object AppViewerDataHostBridge {
    @Volatile
    private var installed: Boolean = false

    @JvmStatic
    fun installIfNeeded() {
        if (installed) return
        synchronized(this) {
            if (installed) return
            ViewerDataHostBridge.install(
                stringProvider = ViewerDataStringResourceProvider(::resolveStringRes),
                wrapLocalizedContext = LocalizedContextProvider::wrap,
                deviceTierDefaultsProvider = { context: Context ->
                    ((context as? LinkpointApp) ?: (context.applicationContext as? LinkpointApp))?.deviceTierDefaults
                },
                appVersionNameProvider = { context: Context ->
                    AppVersion.read(context).versionName
                },
                reconcileNotificationChannelSounds = { context: Context, prefs: Prefs ->
                    val _ =
                        NotificationChannelSoundReconciler.reconcileAll(
                            context = context,
                            prefs = prefs,
                        )
                },
                bugReportEndpointValidator = { rawEndpoint, policy ->
                    AutoBugReporter.isValidEndpoint(rawEndpoint, policy)
                },
                defaultBugReportEndpointProvider = { BuildConfig.BUG_REPORT_ENDPOINT },
                isDesktopFreeformEnvironment = ::isDesktopFreeformEnvironment,
                normalizeStoredLanguageTag = AppLocaleController::normalizeStoredTag,
                resolveEffectiveLocale = AppLocaleController::resolveEffectiveLocale,
                readStoredLanguageTag = AppLocaleController::readStoredTag,
                languageTagToLocale = AppLanguages::toLocale,
            )
            installed = true
        }
    }

    private fun resolveStringRes(key: ViewerDataStringKey): Int = when (key) {
        ViewerDataStringKey.ENUM_DOUBLE_TAP_LAND_ACTION_AUTO_PILOT_WALK -> R.string.enum_double_tap_land_action_auto_pilot_walk
        ViewerDataStringKey.ENUM_DOUBLE_TAP_LAND_ACTION_AUTO_PILOT_WALK_SHORT_LABEL -> R.string.enum_double_tap_land_action_auto_pilot_walk_short_label
        ViewerDataStringKey.ENUM_DOUBLE_TAP_LAND_ACTION_LOCAL_TELEPORT -> R.string.enum_double_tap_land_action_local_teleport
        ViewerDataStringKey.ENUM_DOUBLE_TAP_LAND_ACTION_LOCAL_TELEPORT_SHORT_LABEL -> R.string.enum_double_tap_land_action_local_teleport_short_label
        ViewerDataStringKey.ENUM_DOUBLE_TAP_LAND_ACTION_NONE -> R.string.enum_double_tap_land_action_none
        ViewerDataStringKey.ENUM_DOUBLE_TAP_LAND_ACTION_NONE_SHORT_LABEL -> R.string.enum_double_tap_land_action_none_short_label
        ViewerDataStringKey.ENUM_JOYSTICK_HORIZONTAL_MODE_STRAFE -> R.string.enum_joystick_horizontal_mode_strafe
        ViewerDataStringKey.ENUM_JOYSTICK_HORIZONTAL_MODE_TURN -> R.string.enum_joystick_horizontal_mode_turn
        ViewerDataStringKey.ENUM_MOVEMENT_CONTROL_STYLE_DPAD -> UiComponentsR.string.enum_movement_control_style_dpad
        ViewerDataStringKey.ENUM_MOVEMENT_CONTROL_STYLE_DPAD_SHORT_LABEL -> R.string.enum_movement_control_style_dpad_short_label
        ViewerDataStringKey.ENUM_MOVEMENT_CONTROL_STYLE_JOYSTICK -> R.string.enum_movement_control_style_joystick
        ViewerDataStringKey.ENUM_MOVEMENT_CONTROL_STYLE_JOYSTICK_SHORT_LABEL -> R.string.enum_movement_control_style_joystick_short_label
        ViewerDataStringKey.ENUM_THUMBSTICK_PLACEMENT_AUTO_HIDE -> R.string.enum_thumbstick_placement_auto_hide
        ViewerDataStringKey.ENUM_THUMBSTICK_PLACEMENT_AUTO_HIDE_SHORT_LABEL -> R.string.enum_thumbstick_placement_auto_hide_short_label
        ViewerDataStringKey.ENUM_THUMBSTICK_PLACEMENT_LEFT -> R.string.enum_thumbstick_placement_left
        ViewerDataStringKey.ENUM_THUMBSTICK_PLACEMENT_LEFT_SHORT_LABEL -> R.string.enum_thumbstick_placement_left_short_label
        ViewerDataStringKey.ENUM_THUMBSTICK_PLACEMENT_RIGHT -> R.string.enum_thumbstick_placement_right
        ViewerDataStringKey.ENUM_THUMBSTICK_PLACEMENT_RIGHT_SHORT_LABEL -> R.string.enum_thumbstick_placement_right_short_label
        ViewerDataStringKey.PICKER_FILE_ERROR_COULD_NOT_BE_READ -> R.string.picker_file_error_could_not_be_read
        ViewerDataStringKey.PICKER_FILE_ERROR_INVALID_URI -> R.string.picker_file_error_invalid_uri
        ViewerDataStringKey.PICKER_FILE_ERROR_NOT_FOUND_OFFLINE -> R.string.picker_file_error_not_found_offline
        ViewerDataStringKey.PICKER_FILE_ERROR_PERMISSION_DENIED -> R.string.picker_file_error_permission_denied
        ViewerDataStringKey.PICKER_FILE_ERROR_READ_FAILED -> R.string.picker_file_error_read_failed
        ViewerDataStringKey.PICKER_FILE_ERROR_UNABLE_TO_OPEN -> R.string.picker_file_error_unable_to_open
        ViewerDataStringKey.SETTINGS_BACKUP_CAT_ADVANCED_STORAGE -> R.string.settings_backup_cat_advanced_storage
        ViewerDataStringKey.SETTINGS_BACKUP_CAT_ADVANCED_STORAGE_SUMMARY -> R.string.settings_backup_cat_advanced_storage_summary
        ViewerDataStringKey.SETTINGS_BACKUP_CAT_APPEARANCE_UI -> R.string.settings_backup_cat_appearance_ui
        ViewerDataStringKey.SETTINGS_BACKUP_CAT_APPEARANCE_UI_SUMMARY -> R.string.settings_backup_cat_appearance_ui_summary
        ViewerDataStringKey.SETTINGS_BACKUP_CAT_CONTROLS_AUDIO -> R.string.settings_backup_cat_controls_audio
        ViewerDataStringKey.SETTINGS_BACKUP_CAT_CONTROLS_AUDIO_SUMMARY -> R.string.settings_backup_cat_controls_audio_summary
        ViewerDataStringKey.SETTINGS_BACKUP_CAT_GRAPHICS_PHOTOTOOLS -> R.string.settings_backup_cat_graphics_phototools
        ViewerDataStringKey.SETTINGS_BACKUP_CAT_GRAPHICS_PHOTOTOOLS_SUMMARY -> R.string.settings_backup_cat_graphics_phototools_summary
        ViewerDataStringKey.SETTINGS_BACKUP_CAT_GRIDS_NAVIGATION -> R.string.settings_backup_cat_grids_navigation
        ViewerDataStringKey.SETTINGS_BACKUP_CAT_GRIDS_NAVIGATION_SUMMARY -> R.string.settings_backup_cat_grids_navigation_summary
        ViewerDataStringKey.SETTINGS_BACKUP_CAT_SOCIAL_AO -> R.string.settings_backup_cat_social_ao
        ViewerDataStringKey.SETTINGS_BACKUP_CAT_SOCIAL_AO_SUMMARY -> R.string.settings_backup_cat_social_ao_summary
        ViewerDataStringKey.SHELL_SAF_OPEN_DESTINATION_FAILED -> BuildStudioR.string.shell_saf_open_destination_failed
        ViewerDataStringKey.SOCIAL_PRESENCE_DEFAULT_AUTO_RESPONSE_MESSAGE -> R.string.social_presence_default_auto_response_message
        ViewerDataStringKey.SOCIAL_PRESENCE_DEFAULT_AUTO_RESPONSE_MUTED_MESSAGE -> R.string.social_presence_default_auto_response_muted_message
        ViewerDataStringKey.SOCIAL_PRESENCE_DEFAULT_AUTO_RESPONSE_NON_FRIENDS_MESSAGE -> R.string.social_presence_default_auto_response_non_friends_message
        ViewerDataStringKey.SOCIAL_PRESENCE_DEFAULT_AWAY_MESSAGE -> WorldToolsR.string.social_presence_default_away_message
        ViewerDataStringKey.SOCIAL_PRESENCE_DEFAULT_BUSY_MESSAGE -> WorldToolsR.string.social_presence_default_busy_message
    }
}
