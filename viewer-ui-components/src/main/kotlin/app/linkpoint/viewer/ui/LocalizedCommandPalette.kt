package app.linkpoint.viewer.ui

import android.content.Context
import androidx.annotation.StringRes
import app.linkpoint.core.mcp.BuiltInRoutines
import app.linkpoint.core.mcp.CommandEntryKind
import app.linkpoint.core.mcp.CommandPaletteEntry
import app.linkpoint.core.mcp.CommandPaletteRegistry
import app.linkpoint.core.mcp.CommandSlotAliasTable
import app.linkpoint.core.mcp.CommandSlotOption
import app.linkpoint.core.mcp.CommandSlotSpec
import app.linkpoint.core.mcp.QuickRoutine
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.uicomponents.R as UiComponentsR
/**
 * Localized Command Palette catalog snapshot containing localized [CommandPaletteEntry] items
 * and the locale-specific [CommandSlotAliasTable] used by `CommandPaletteMatcher` and
 * `CommandSlotExtractor`.
 */
data class LocalizedCommandPaletteCatalog(
    val entries: List<CommandPaletteEntry>,
    val slotAliases: CommandSlotAliasTable,
)

/**
 * Typed `@StringRes` localization mapper for every built-in `McpToolDefinition`,
 * `QuickRoutine` (reusing [LocalizedQuickRoutines] for names and summaries),
 * `CommandShortcutDescriptor`, `CommandSlotSpec`, and `CommandSlotOption`, plus localized
 * search synonyms and slot-extraction aliases.
 *
 * Static tool, shortcut, and alias tables are cached per active locale tag so keystroke
 * filtering stays instant while runtime per-app language switches immediately invalidate
 * and refresh the catalog.
 */
object LocalizedCommandPalette {

    private data class StaticLocalizedBundle(
        val nonRoutineEntries: List<CommandPaletteEntry>,
        val slotAliases: CommandSlotAliasTable,
        val routineGenericSynonyms: List<String>,
    )

    private val cacheLock = Any()
    private val staticCache = LinkedHashMap<String, StaticLocalizedBundle>(4, 0.75f, true)
    private const val MAX_CACHED_LOCALES = 8

    @StringRes
    fun toolTitleResOrNull(toolName: String): Int? = when (toolName) {
        "get_avatar_status" -> UiComponentsR.string.cmd_palette_tool_get_avatar_status_title
        "get_nearby_avatars" -> UiComponentsR.string.cmd_palette_tool_get_nearby_avatars_title
        "get_recent_chat" -> UiComponentsR.string.cmd_palette_tool_get_recent_chat_title
        "get_inventory_summary" -> UiComponentsR.string.cmd_palette_tool_get_inventory_summary_title
        "get_camera_and_weather" -> UiComponentsR.string.cmd_palette_tool_get_camera_and_weather_title
        "get_mcp_status" -> UiComponentsR.string.cmd_palette_tool_get_mcp_status_title
        "search_scene_objects" -> UiComponentsR.string.cmd_palette_tool_search_scene_objects_title
        "get_social_summary" -> UiComponentsR.string.cmd_palette_tool_get_social_summary_title
        "get_app_state" -> UiComponentsR.string.cmd_palette_tool_get_app_state_title
        "get_app_diagnostics" -> UiComponentsR.string.cmd_palette_tool_get_app_diagnostics_title
        "list_saved_accounts" -> UiComponentsR.string.cmd_palette_tool_list_saved_accounts_title
        "capture_viewport_and_scene" -> UiComponentsR.string.cmd_palette_tool_capture_viewport_and_scene_title
        "get_ui_tree" -> UiComponentsR.string.cmd_palette_tool_get_ui_tree_title
        "capture_ui" -> UiComponentsR.string.cmd_palette_tool_capture_ui_title
        "get_diagnostics_bundle" -> UiComponentsR.string.cmd_palette_tool_get_diagnostics_bundle_title
        "assert_app_state" -> UiComponentsR.string.cmd_palette_tool_assert_app_state_title
        "walk_to_position" -> UiComponentsR.string.cmd_palette_tool_walk_to_position_title
        "control_movement" -> UiComponentsR.string.cmd_palette_tool_control_movement_title
        "stop_movement" -> UiComponentsR.string.cmd_palette_tool_stop_movement_title
        "sit_or_stand" -> UiComponentsR.string.cmd_palette_tool_sit_or_stand_title
        "teleport_to_slurl" -> UiComponentsR.string.cmd_palette_tool_teleport_to_slurl_title
        "teleport_history_action" -> UiComponentsR.string.cmd_palette_tool_teleport_history_action_title
        "send_local_chat" -> UiComponentsR.string.cmd_palette_tool_send_local_chat_title
        "send_social_message" -> UiComponentsR.string.cmd_palette_tool_send_social_message_title
        "wear_or_detach_inventory" -> UiComponentsR.string.cmd_palette_tool_wear_or_detach_inventory_title
        "select_ao_set" -> UiComponentsR.string.cmd_palette_tool_select_ao_set_title
        "trigger_hud_macro" -> UiComponentsR.string.cmd_palette_tool_trigger_hud_macro_title
        "set_camera_preset" -> UiComponentsR.string.cmd_palette_tool_set_camera_preset_title
        "set_weather" -> UiComponentsR.string.cmd_palette_tool_set_weather_title
        "set_cinematic_look" -> UiComponentsR.string.cmd_palette_tool_set_cinematic_look_title
        "set_eep_environment" -> UiComponentsR.string.cmd_palette_tool_set_eep_environment_title
        "apply_avatar_pose" -> UiComponentsR.string.cmd_palette_tool_apply_avatar_pose_title
        "voice_media_control" -> UiComponentsR.string.cmd_palette_tool_voice_media_control_title
        "configure_viewer_settings" -> UiComponentsR.string.cmd_palette_tool_configure_viewer_settings_title
        "navigate_app" -> UiComponentsR.string.cmd_palette_tool_navigate_app_title
        "manage_session" -> UiComponentsR.string.cmd_palette_tool_manage_session_title
        "trigger_bug_report" -> UiComponentsR.string.cmd_palette_tool_trigger_bug_report_title
        "run_app_test_suite" -> UiComponentsR.string.cmd_palette_tool_run_app_test_suite_title
        "ui_interact" -> UiComponentsR.string.cmd_palette_tool_ui_interact_title
        "rez_prim" -> UiComponentsR.string.cmd_palette_tool_rez_prim_title
        "rename_object" -> UiComponentsR.string.cmd_palette_tool_rename_object_title
        "edit_object" -> UiComponentsR.string.cmd_palette_tool_edit_object_title
        else -> null
    }

    @StringRes
    fun toolDescriptionResOrNull(toolName: String): Int? = when (toolName) {
        "get_avatar_status" -> UiComponentsR.string.cmd_palette_tool_get_avatar_status_desc
        "get_nearby_avatars" -> UiComponentsR.string.cmd_palette_tool_get_nearby_avatars_desc
        "get_recent_chat" -> UiComponentsR.string.cmd_palette_tool_get_recent_chat_desc
        "get_inventory_summary" -> UiComponentsR.string.cmd_palette_tool_get_inventory_summary_desc
        "get_camera_and_weather" -> UiComponentsR.string.cmd_palette_tool_get_camera_and_weather_desc
        "get_mcp_status" -> UiComponentsR.string.cmd_palette_tool_get_mcp_status_desc
        "search_scene_objects" -> UiComponentsR.string.cmd_palette_tool_search_scene_objects_desc
        "get_social_summary" -> UiComponentsR.string.cmd_palette_tool_get_social_summary_desc
        "get_app_state" -> UiComponentsR.string.cmd_palette_tool_get_app_state_desc
        "get_app_diagnostics" -> UiComponentsR.string.cmd_palette_tool_get_app_diagnostics_desc
        "list_saved_accounts" -> UiComponentsR.string.cmd_palette_tool_list_saved_accounts_desc
        "capture_viewport_and_scene" -> UiComponentsR.string.cmd_palette_tool_capture_viewport_and_scene_desc
        "get_ui_tree" -> UiComponentsR.string.cmd_palette_tool_get_ui_tree_desc
        "capture_ui" -> UiComponentsR.string.cmd_palette_tool_capture_ui_desc
        "get_diagnostics_bundle" -> UiComponentsR.string.cmd_palette_tool_get_diagnostics_bundle_desc
        "assert_app_state" -> UiComponentsR.string.cmd_palette_tool_assert_app_state_desc
        "walk_to_position" -> UiComponentsR.string.cmd_palette_tool_walk_to_position_desc
        "control_movement" -> UiComponentsR.string.cmd_palette_tool_control_movement_desc
        "stop_movement" -> UiComponentsR.string.cmd_palette_tool_stop_movement_desc
        "sit_or_stand" -> UiComponentsR.string.cmd_palette_tool_sit_or_stand_desc
        "teleport_to_slurl" -> UiComponentsR.string.cmd_palette_tool_teleport_to_slurl_desc
        "teleport_history_action" -> UiComponentsR.string.cmd_palette_tool_teleport_history_action_desc
        "send_local_chat" -> UiComponentsR.string.cmd_palette_tool_send_local_chat_desc
        "send_social_message" -> UiComponentsR.string.cmd_palette_tool_send_social_message_desc
        "wear_or_detach_inventory" -> UiComponentsR.string.cmd_palette_tool_wear_or_detach_inventory_desc
        "select_ao_set" -> UiComponentsR.string.cmd_palette_tool_select_ao_set_desc
        "trigger_hud_macro" -> UiComponentsR.string.cmd_palette_tool_trigger_hud_macro_desc
        "set_camera_preset" -> UiComponentsR.string.cmd_palette_tool_set_camera_preset_desc
        "set_weather" -> UiComponentsR.string.cmd_palette_tool_set_weather_desc
        "set_cinematic_look" -> UiComponentsR.string.cmd_palette_tool_set_cinematic_look_desc
        "set_eep_environment" -> UiComponentsR.string.cmd_palette_tool_set_eep_environment_desc
        "apply_avatar_pose" -> UiComponentsR.string.cmd_palette_tool_apply_avatar_pose_desc
        "voice_media_control" -> UiComponentsR.string.cmd_palette_tool_voice_media_control_desc
        "configure_viewer_settings" -> UiComponentsR.string.cmd_palette_tool_configure_viewer_settings_desc
        "navigate_app" -> UiComponentsR.string.cmd_palette_tool_navigate_app_desc
        "manage_session" -> UiComponentsR.string.cmd_palette_tool_manage_session_desc
        "trigger_bug_report" -> UiComponentsR.string.cmd_palette_tool_trigger_bug_report_desc
        "run_app_test_suite" -> UiComponentsR.string.cmd_palette_tool_run_app_test_suite_desc
        "ui_interact" -> UiComponentsR.string.cmd_palette_tool_ui_interact_desc
        "rez_prim" -> UiComponentsR.string.cmd_palette_tool_rez_prim_desc
        "rename_object" -> UiComponentsR.string.cmd_palette_tool_rename_object_desc
        "edit_object" -> UiComponentsR.string.cmd_palette_tool_edit_object_desc
        else -> null
    }

    @StringRes
    fun toolSynonymsResOrNull(toolName: String): Int? = when (toolName) {
        "get_avatar_status" -> UiComponentsR.string.cmd_palette_tool_get_avatar_status_synonyms
        "get_nearby_avatars" -> UiComponentsR.string.cmd_palette_tool_get_nearby_avatars_synonyms
        "get_recent_chat" -> UiComponentsR.string.cmd_palette_tool_get_recent_chat_synonyms
        "get_inventory_summary" -> UiComponentsR.string.cmd_palette_tool_get_inventory_summary_synonyms
        "get_camera_and_weather" -> UiComponentsR.string.cmd_palette_tool_get_camera_and_weather_synonyms
        "get_mcp_status" -> UiComponentsR.string.cmd_palette_tool_get_mcp_status_synonyms
        "search_scene_objects" -> UiComponentsR.string.cmd_palette_tool_search_scene_objects_synonyms
        "get_social_summary" -> UiComponentsR.string.cmd_palette_tool_get_social_summary_synonyms
        "get_app_state" -> UiComponentsR.string.cmd_palette_tool_get_app_state_synonyms
        "get_app_diagnostics" -> UiComponentsR.string.cmd_palette_tool_get_app_diagnostics_synonyms
        "list_saved_accounts" -> UiComponentsR.string.cmd_palette_tool_list_saved_accounts_synonyms
        "capture_viewport_and_scene" -> UiComponentsR.string.cmd_palette_tool_capture_viewport_and_scene_synonyms
        "get_ui_tree" -> UiComponentsR.string.cmd_palette_tool_get_ui_tree_synonyms
        "capture_ui" -> UiComponentsR.string.cmd_palette_tool_capture_ui_synonyms
        "get_diagnostics_bundle" -> UiComponentsR.string.cmd_palette_tool_get_diagnostics_bundle_synonyms
        "assert_app_state" -> UiComponentsR.string.cmd_palette_tool_assert_app_state_synonyms
        "walk_to_position" -> UiComponentsR.string.cmd_palette_tool_walk_to_position_synonyms
        "control_movement" -> UiComponentsR.string.cmd_palette_tool_control_movement_synonyms
        "stop_movement" -> UiComponentsR.string.cmd_palette_tool_stop_movement_synonyms
        "sit_or_stand" -> UiComponentsR.string.cmd_palette_tool_sit_or_stand_synonyms
        "teleport_to_slurl" -> UiComponentsR.string.cmd_palette_tool_teleport_to_slurl_synonyms
        "teleport_history_action" -> UiComponentsR.string.cmd_palette_tool_teleport_history_action_synonyms
        "send_local_chat" -> UiComponentsR.string.cmd_palette_tool_send_local_chat_synonyms
        "send_social_message" -> UiComponentsR.string.cmd_palette_tool_send_social_message_synonyms
        "wear_or_detach_inventory" -> UiComponentsR.string.cmd_palette_tool_wear_or_detach_inventory_synonyms
        "select_ao_set" -> UiComponentsR.string.cmd_palette_tool_select_ao_set_synonyms
        "trigger_hud_macro" -> UiComponentsR.string.cmd_palette_tool_trigger_hud_macro_synonyms
        "set_camera_preset" -> UiComponentsR.string.cmd_palette_tool_set_camera_preset_synonyms
        "set_weather" -> UiComponentsR.string.cmd_palette_tool_set_weather_synonyms
        "set_cinematic_look" -> UiComponentsR.string.cmd_palette_tool_set_cinematic_look_synonyms
        "set_eep_environment" -> UiComponentsR.string.cmd_palette_tool_set_eep_environment_synonyms
        "apply_avatar_pose" -> UiComponentsR.string.cmd_palette_tool_apply_avatar_pose_synonyms
        "voice_media_control" -> UiComponentsR.string.cmd_palette_tool_voice_media_control_synonyms
        "configure_viewer_settings" -> UiComponentsR.string.cmd_palette_tool_configure_viewer_settings_synonyms
        "navigate_app" -> UiComponentsR.string.cmd_palette_tool_navigate_app_synonyms
        "manage_session" -> UiComponentsR.string.cmd_palette_tool_manage_session_synonyms
        "trigger_bug_report" -> UiComponentsR.string.cmd_palette_tool_trigger_bug_report_synonyms
        "run_app_test_suite" -> UiComponentsR.string.cmd_palette_tool_run_app_test_suite_synonyms
        "ui_interact" -> UiComponentsR.string.cmd_palette_tool_ui_interact_synonyms
        "rez_prim" -> UiComponentsR.string.cmd_palette_tool_rez_prim_synonyms
        "rename_object" -> UiComponentsR.string.cmd_palette_tool_rename_object_synonyms
        "edit_object" -> UiComponentsR.string.cmd_palette_tool_edit_object_synonyms
        else -> null
    }

    @StringRes
    fun routineSynonymsResOrNull(routineId: String): Int? = when (routineId) {
        BuiltInRoutines.PHOTO_STUDIO.id -> UiComponentsR.string.cmd_palette_routine_photo_studio_synonyms
        BuiltInRoutines.CLUB_ARRIVAL.id -> UiComponentsR.string.cmd_palette_routine_club_arrival_synonyms
        BuiltInRoutines.BATTERY_SAVER.id -> UiComponentsR.string.cmd_palette_routine_battery_saver_synonyms
        BuiltInRoutines.LOW_BATTERY_ENDURANCE.id -> UiComponentsR.string.cmd_palette_routine_low_battery_endurance_synonyms
        BuiltInRoutines.CRITICAL_3D_PAUSE.id -> UiComponentsR.string.cmd_palette_routine_critical_3d_pause_synonyms
        BuiltInRoutines.CHARGER_RESTORE.id -> UiComponentsR.string.cmd_palette_routine_charger_restore_synonyms
        BuiltInRoutines.STEALTH_AWAY.id -> UiComponentsR.string.cmd_palette_routine_stealth_away_synonyms
        BuiltInRoutines.SAFETY_CHECK.id -> UiComponentsR.string.cmd_palette_routine_safety_check_synonyms
        BuiltInRoutines.PRIVACY_SHIELD.id -> UiComponentsR.string.cmd_palette_routine_privacy_shield_synonyms
        BuiltInRoutines.COMMUTE_MODE.id -> UiComponentsR.string.cmd_palette_routine_commute_mode_synonyms
        else -> null
    }

    @StringRes
    fun shortcutTitleResOrNull(actionId: String): Int? = when (actionId) {
        "take_snapshot" -> UiComponentsR.string.cmd_palette_shortcut_take_snapshot_title
        "open_preferences" -> UiComponentsR.string.cmd_palette_shortcut_open_preferences_title
        "open_appearance" -> UiComponentsR.string.cmd_palette_shortcut_open_appearance_title
        "teleport_home" -> UiComponentsR.string.cmd_palette_shortcut_teleport_home_title
        "toggle_world_map" -> UiComponentsR.string.cmd_palette_shortcut_toggle_world_map_title
        "toggle_mini_map" -> UiComponentsR.string.cmd_palette_shortcut_toggle_mini_map_title
        "open_places" -> UiComponentsR.string.cmd_palette_shortcut_open_places_title
        "open_inventory" -> UiComponentsR.string.cmd_palette_shortcut_open_inventory_title
        "open_outfits" -> UiComponentsR.string.cmd_palette_shortcut_open_outfits_title
        "open_friends" -> UiComponentsR.string.cmd_palette_shortcut_open_friends_title
        "open_groups" -> ViewerResourceBridge.stringResByName("cmd_palette_shortcut_open_groups_title", "Groups")
        "open_radar" -> UiComponentsR.string.cmd_palette_shortcut_open_radar_title
        "open_gestures" -> UiComponentsR.string.cmd_palette_shortcut_open_gestures_title
        "toggle_build_tools" -> UiComponentsR.string.cmd_palette_shortcut_toggle_build_tools_title
        else -> null
    }

    @StringRes
    fun shortcutDescriptionResOrNull(actionId: String): Int? = when (actionId) {
        "take_snapshot" -> UiComponentsR.string.cmd_palette_shortcut_take_snapshot_desc
        "open_preferences" -> UiComponentsR.string.cmd_palette_shortcut_open_preferences_desc
        "open_appearance" -> UiComponentsR.string.cmd_palette_shortcut_open_appearance_desc
        "teleport_home" -> UiComponentsR.string.cmd_palette_shortcut_teleport_home_desc
        "toggle_world_map" -> UiComponentsR.string.cmd_palette_shortcut_toggle_world_map_desc
        "toggle_mini_map" -> UiComponentsR.string.cmd_palette_shortcut_toggle_mini_map_desc
        "open_places" -> UiComponentsR.string.cmd_palette_shortcut_open_places_desc
        "open_inventory" -> UiComponentsR.string.cmd_palette_shortcut_open_inventory_desc
        "open_outfits" -> UiComponentsR.string.cmd_palette_shortcut_open_outfits_desc
        "open_friends" -> UiComponentsR.string.cmd_palette_shortcut_open_friends_desc
        "open_groups" -> UiComponentsR.string.cmd_palette_shortcut_open_groups_desc
        "open_radar" -> UiComponentsR.string.cmd_palette_shortcut_open_radar_desc
        "open_gestures" -> UiComponentsR.string.cmd_palette_shortcut_open_gestures_desc
        "toggle_build_tools" -> UiComponentsR.string.cmd_palette_shortcut_toggle_build_tools_desc
        else -> null
    }

    @StringRes
    fun shortcutSynonymsResOrNull(actionId: String): Int? = when (actionId) {
        "take_snapshot" -> UiComponentsR.string.cmd_palette_shortcut_take_snapshot_synonyms
        "open_preferences" -> UiComponentsR.string.cmd_palette_shortcut_open_preferences_synonyms
        "open_appearance" -> UiComponentsR.string.cmd_palette_shortcut_open_appearance_synonyms
        "teleport_home" -> UiComponentsR.string.cmd_palette_shortcut_teleport_home_synonyms
        "toggle_world_map" -> UiComponentsR.string.cmd_palette_shortcut_toggle_world_map_synonyms
        "toggle_mini_map" -> UiComponentsR.string.cmd_palette_shortcut_toggle_mini_map_synonyms
        "open_places" -> UiComponentsR.string.cmd_palette_shortcut_open_places_synonyms
        "open_inventory" -> UiComponentsR.string.cmd_palette_shortcut_open_inventory_synonyms
        "open_outfits" -> UiComponentsR.string.cmd_palette_shortcut_open_outfits_synonyms
        "open_friends" -> UiComponentsR.string.cmd_palette_shortcut_open_friends_synonyms
        "open_groups" -> UiComponentsR.string.cmd_palette_shortcut_open_groups_synonyms
        "open_radar" -> UiComponentsR.string.cmd_palette_shortcut_open_radar_synonyms
        "open_gestures" -> UiComponentsR.string.cmd_palette_shortcut_open_gestures_synonyms
        "toggle_build_tools" -> UiComponentsR.string.cmd_palette_shortcut_toggle_build_tools_synonyms
        else -> null
    }

    @StringRes
    fun slotLabelResOrNull(toolName: String, slotKey: String): Int? = when (toolName to slotKey) {
        "set_weather" to "preset" -> UiComponentsR.string.cmd_palette_slot_set_weather_preset_label

        "set_eep_environment" to "preset" -> UiComponentsR.string.cmd_palette_slot_set_eep_environment_preset_label

        "set_camera_preset" to "preset" -> UiComponentsR.string.cmd_palette_slot_set_camera_preset_preset_label

        "apply_avatar_pose" to "preset" -> ViewerResourceBridge.stringResByName("cmd_palette_slot_apply_avatar_pose_preset_label", "Pose")

        "sit_or_stand" to "action" -> ViewerResourceBridge.stringResByName("cmd_palette_slot_sit_or_stand_action_label", "Action")

        "control_movement" to "action" -> ViewerResourceBridge.stringResByName("cmd_palette_slot_control_movement_action_label", "Action")

        "teleport_to_slurl" to "destination" -> ViewerResourceBridge.stringResByName("cmd_palette_slot_teleport_to_slurl_destination_label", "Destination")

        "teleport_history_action" to "action" -> ViewerResourceBridge.stringResByName("cmd_palette_slot_teleport_history_action_action_label", "Action")

        "send_local_chat" to "message" -> ViewerResourceBridge.stringResByName("cmd_palette_slot_send_local_chat_message_label", "Message")

        "voice_media_control" to "action" -> ViewerResourceBridge.stringResByName("cmd_palette_slot_voice_media_control_action_label", "Action")

        "configure_viewer_settings" to "privacyShieldEnabled" ->
            UiComponentsR.string.cmd_palette_slot_configure_viewer_settings_privacy_shield_enabled_label

        "configure_viewer_settings" to "graphicsPreset" ->
            UiComponentsR.string.cmd_palette_slot_configure_viewer_settings_graphics_preset_label

        "wear_or_detach_inventory" to "action" -> ViewerResourceBridge.stringResByName("cmd_palette_slot_wear_or_detach_inventory_action_label", "Action")

        "wear_or_detach_inventory" to "query" -> ViewerResourceBridge.stringResByName("cmd_palette_slot_wear_or_detach_inventory_query_label", "Item")

        "get_inventory_summary" to "query" -> UiComponentsR.string.cmd_palette_slot_get_inventory_summary_query_label

        "search_scene_objects" to "query" -> UiComponentsR.string.cmd_palette_slot_search_scene_objects_query_label

        "rez_prim" to "shape" -> UiComponentsR.string.cmd_palette_slot_rez_prim_shape_label

        else -> null
    }

    @StringRes
    fun slotPlaceholderResOrNull(toolName: String, slotKey: String): Int? = when (toolName to slotKey) {
        "teleport_to_slurl" to "destination" -> UiComponentsR.string.cmd_palette_slot_teleport_to_slurl_destination_placeholder
        "send_local_chat" to "message" -> UiComponentsR.string.cmd_palette_slot_send_local_chat_message_placeholder
        "wear_or_detach_inventory" to "query" -> UiComponentsR.string.cmd_palette_slot_wear_or_detach_inventory_query_placeholder
        "get_inventory_summary" to "query" -> UiComponentsR.string.cmd_palette_slot_get_inventory_summary_query_placeholder
        "search_scene_objects" to "query" -> UiComponentsR.string.cmd_palette_slot_search_scene_objects_query_placeholder
        else -> null
    }

    @StringRes
    fun slotOptionLabelResOrNull(toolName: String, slotKey: String, optionValue: String): Int? = when (toolName to slotKey) {
        "set_weather" to "preset" -> when (optionValue) {
            "clear" -> UiComponentsR.string.cmd_palette_slot_set_weather_preset_opt_clear
            "light_rain" -> UiComponentsR.string.cmd_palette_slot_set_weather_preset_opt_light_rain
            "thunderstorm" -> UiComponentsR.string.cmd_palette_slot_set_weather_preset_opt_thunderstorm
            "gentle_snow" -> UiComponentsR.string.cmd_palette_slot_set_weather_preset_opt_gentle_snow
            "blizzard" -> UiComponentsR.string.cmd_palette_slot_set_weather_preset_opt_blizzard
            "misty_fog" -> UiComponentsR.string.cmd_palette_slot_set_weather_preset_opt_misty_fog
            "northern_lights" -> UiComponentsR.string.cmd_palette_slot_set_weather_preset_opt_northern_lights
            else -> null
        }

        "set_eep_environment" to "preset" -> when (optionValue) {
            "sunrise" -> UiComponentsR.string.cmd_palette_slot_set_eep_environment_preset_opt_sunrise
            "midday" -> UiComponentsR.string.cmd_palette_slot_set_eep_environment_preset_opt_midday
            "sunset" -> UiComponentsR.string.cmd_palette_slot_set_eep_environment_preset_opt_sunset
            "midnight" -> UiComponentsR.string.cmd_palette_slot_set_eep_environment_preset_opt_midnight
            "shared" -> UiComponentsR.string.cmd_palette_slot_set_eep_environment_preset_opt_shared
            else -> null
        }

        "set_camera_preset" to "preset" -> when (optionValue) {
            "behind" -> UiComponentsR.string.cmd_palette_slot_set_camera_preset_preset_opt_behind
            "shoulder" -> UiComponentsR.string.cmd_palette_slot_set_camera_preset_preset_opt_shoulder
            "front" -> UiComponentsR.string.cmd_palette_slot_set_camera_preset_preset_opt_front
            "left" -> UiComponentsR.string.cmd_palette_slot_set_camera_preset_preset_opt_left
            "right" -> UiComponentsR.string.cmd_palette_slot_set_camera_preset_preset_opt_right
            "overhead" -> UiComponentsR.string.cmd_palette_slot_set_camera_preset_preset_opt_overhead
            "reset" -> UiComponentsR.string.cmd_palette_slot_set_camera_preset_preset_opt_reset
            else -> null
        }

        "apply_avatar_pose" to "preset" -> when (optionValue) {
            "relaxed" -> UiComponentsR.string.cmd_palette_slot_apply_avatar_pose_preset_opt_relaxed
            "wave" -> UiComponentsR.string.cmd_palette_slot_apply_avatar_pose_preset_opt_wave
            "heroic" -> UiComponentsR.string.cmd_palette_slot_apply_avatar_pose_preset_opt_heroic
            "editorial" -> UiComponentsR.string.cmd_palette_slot_apply_avatar_pose_preset_opt_editorial
            "reset" -> UiComponentsR.string.cmd_palette_slot_apply_avatar_pose_preset_opt_reset
            else -> null
        }

        "sit_or_stand" to "action" -> when (optionValue) {
            "sit" -> UiComponentsR.string.cmd_palette_slot_sit_or_stand_action_opt_sit
            "stand" -> UiComponentsR.string.cmd_palette_slot_sit_or_stand_action_opt_stand
            else -> null
        }

        "control_movement" to "action" -> when (optionValue) {
            "fly_on" -> UiComponentsR.string.cmd_palette_slot_control_movement_action_opt_fly_on
            "fly_off" -> UiComponentsR.string.cmd_palette_slot_control_movement_action_opt_fly_off
            "stop" -> UiComponentsR.string.cmd_palette_slot_control_movement_action_opt_stop
            "forward" -> UiComponentsR.string.cmd_palette_slot_control_movement_action_opt_forward
            "back" -> UiComponentsR.string.cmd_palette_slot_control_movement_action_opt_back
            else -> null
        }

        "teleport_history_action" to "action" -> when (optionValue) {
            "home" -> UiComponentsR.string.cmd_palette_slot_teleport_history_action_action_opt_home
            "back" -> UiComponentsR.string.cmd_palette_slot_teleport_history_action_action_opt_back
            "forward" -> UiComponentsR.string.cmd_palette_slot_teleport_history_action_action_opt_forward
            "list" -> UiComponentsR.string.cmd_palette_slot_teleport_history_action_action_opt_list
            else -> null
        }

        "voice_media_control" to "action" -> when (optionValue) {
            "toggle_mute" -> UiComponentsR.string.cmd_palette_slot_voice_media_control_action_opt_toggle_mute
            "toggle_speaker" -> UiComponentsR.string.cmd_palette_slot_voice_media_control_action_opt_toggle_speaker
            "toggle_master_mute" -> UiComponentsR.string.cmd_palette_slot_voice_media_control_action_opt_toggle_master_mute
            "hang_up" -> UiComponentsR.string.cmd_palette_slot_voice_media_control_action_opt_hang_up
            else -> null
        }

        "configure_viewer_settings" to "privacyShieldEnabled" -> when (optionValue) {
            "true" -> UiComponentsR.string.cmd_palette_slot_configure_viewer_settings_privacy_shield_enabled_opt_true
            "false" -> UiComponentsR.string.cmd_palette_slot_configure_viewer_settings_privacy_shield_enabled_opt_false
            else -> null
        }

        "configure_viewer_settings" to "graphicsPreset" -> when (optionValue) {
            "low" -> UiComponentsR.string.cmd_palette_slot_configure_viewer_settings_graphics_preset_opt_low
            "medium" -> UiComponentsR.string.cmd_palette_slot_configure_viewer_settings_graphics_preset_opt_medium
            "high" -> UiComponentsR.string.cmd_palette_slot_configure_viewer_settings_graphics_preset_opt_high
            "ultra" -> UiComponentsR.string.cmd_palette_slot_configure_viewer_settings_graphics_preset_opt_ultra
            else -> null
        }

        "wear_or_detach_inventory" to "action" -> when (optionValue) {
            "wear_outfit" -> UiComponentsR.string.cmd_palette_slot_wear_or_detach_inventory_action_opt_wear_outfit
            "wear_item" -> UiComponentsR.string.cmd_palette_slot_wear_or_detach_inventory_action_opt_wear_item
            "detach_item" -> UiComponentsR.string.cmd_palette_slot_wear_or_detach_inventory_action_opt_detach_item
            else -> null
        }

        "rez_prim" to "shape" -> when (optionValue) {
            "box" -> UiComponentsR.string.cmd_palette_slot_rez_prim_shape_opt_box
            "sphere" -> UiComponentsR.string.cmd_palette_slot_rez_prim_shape_opt_sphere
            "cylinder" -> UiComponentsR.string.cmd_palette_slot_rez_prim_shape_opt_cylinder
            "prism" -> UiComponentsR.string.cmd_palette_slot_rez_prim_shape_opt_prism
            "torus" -> UiComponentsR.string.cmd_palette_slot_rez_prim_shape_opt_torus
            else -> null
        }

        else -> null
    }

    /**
     * Resolves the localized display title for an MCP tool, falling back to [fallbackTitle].
     */
    fun localizedToolTitle(
        context: Context,
        toolName: String,
        fallbackTitle: String,
    ): String {
        val res = toolTitleResOrNull(toolName)
        return if (res != null) context.getString(res) else fallbackTitle
    }

    /**
     * Resolves the localized description for an MCP tool, falling back to [fallbackDescription].
     */
    fun localizedToolDescription(
        context: Context,
        toolName: String,
        fallbackDescription: String,
    ): String {
        val res = toolDescriptionResOrNull(toolName)
        return if (res != null) context.getString(res) else fallbackDescription
    }

    /**
     * Builds (or retrieves from the per-locale cache) the localized Command Palette catalog
     * and slot-extraction alias table for [context] and [routines].
     */
    fun buildLocalizedCatalog(
        context: Context,
        routines: List<QuickRoutine> = BuiltInRoutines.ALL,
    ): LocalizedCommandPaletteCatalog {
        val localeKey = context.resources.configuration.locales.toLanguageTags()
        val staticBundle = synchronized(cacheLock) {
            staticCache[localeKey] ?: buildStaticBundle(context).also { created ->
                staticCache[localeKey] = created
                if (staticCache.size > MAX_CACHED_LOCALES) {
                    val oldestKey = staticCache.entries.firstOrNull()?.key
                    if (oldestKey != null) {
                        staticCache.remove(oldestKey)
                    }
                }
            }
        }

        val routineEntries = buildLocalizedRoutineEntries(
            context = context,
            routines = routines,
            genericSynonyms = staticBundle.routineGenericSynonyms,
        )
        return LocalizedCommandPaletteCatalog(
            entries = routineEntries + staticBundle.nonRoutineEntries,
            slotAliases = staticBundle.slotAliases,
        )
    }

    fun clearCacheForTest() {
        synchronized(cacheLock) {
            staticCache.clear()
        }
    }

    private fun buildStaticBundle(context: Context): StaticLocalizedBundle {
        val baseStatic = CommandPaletteRegistry.buildEntries(routines = emptyList())
        val localizedStatic = baseStatic.map { entry ->
            when (val kind = entry.kind) {
                is CommandEntryKind.McpTool -> localizeToolEntry(context, entry, kind)
                is CommandEntryKind.Shortcut -> localizeShortcutEntry(context, entry, kind)
                is CommandEntryKind.Routine -> entry
            }
        }
        return StaticLocalizedBundle(
            nonRoutineEntries = localizedStatic,
            slotAliases = buildSlotAliasTable(context),
            routineGenericSynonyms = parseCsvSynonyms(
                context.getString(UiComponentsR.string.cmd_palette_routine_generic_synonyms),
            ),
        )
    }

    private fun buildLocalizedRoutineEntries(
        context: Context,
        routines: List<QuickRoutine>,
        genericSynonyms: List<String>,
    ): List<CommandPaletteEntry> {
        val baseRoutineEntries = CommandPaletteRegistry.buildEntries(
            routines = routines,
            tools = emptyList(),
            shortcuts = emptyList(),
        )
        return baseRoutineEntries.map { entry ->
            val kind = entry.kind as? CommandEntryKind.Routine ?: return@map entry
            val routine = kind.routine
            val localizedTitle = LocalizedQuickRoutines.localizedName(context, routine)
            val localizedDesc = LocalizedQuickRoutines.localizedSummary(context, routine)
            val localizedSynonyms = if (routine.isBuiltIn) {
                routineSynonymsResOrNull(routine.id)
                    ?.let { parseCsvSynonyms(context.getString(it)) }
                    .orEmpty()
            } else {
                emptyList()
            }
            val mergedKeywords = mergeKeywords(
                localized = localizedSynonyms + genericSynonyms + listOf(localizedTitle, localizedDesc),
                englishFallback = entry.keywords + listOf(entry.title, entry.description),
            )
            entry.copy(
                title = localizedTitle,
                description = localizedDesc,
                keywords = mergedKeywords,
            )
        }
    }

    private fun localizeToolEntry(
        context: Context,
        entry: CommandPaletteEntry,
        kind: CommandEntryKind.McpTool,
    ): CommandPaletteEntry {
        val toolName = kind.tool.name
        val localizedTitle = toolTitleResOrNull(toolName)?.let(context::getString) ?: entry.title
        val localizedDesc = toolDescriptionResOrNull(toolName)?.let(context::getString) ?: entry.description
        val localizedSynonyms = toolSynonymsResOrNull(toolName)
            ?.let { parseCsvSynonyms(context.getString(it)) }
            .orEmpty()
        val localizedSlots = entry.slots.map { slot ->
            localizeSlot(context, toolName, slot)
        }
        val localizedOptionLabels = localizedSlots.flatMap { slot -> slot.options.map { it.label } }
        val mergedKeywords = mergeKeywords(
            localized = localizedSynonyms + localizedOptionLabels + listOf(localizedTitle),
            englishFallback = entry.keywords + listOf(entry.title, toolName),
        )
        return entry.copy(
            title = localizedTitle,
            description = localizedDesc,
            keywords = mergedKeywords,
            slots = localizedSlots,
        )
    }

    private fun localizeShortcutEntry(
        context: Context,
        entry: CommandPaletteEntry,
        kind: CommandEntryKind.Shortcut,
    ): CommandPaletteEntry {
        val actionId = kind.actionId
        val localizedTitle = shortcutTitleResOrNull(actionId)?.let(context::getString) ?: entry.title
        val localizedDesc = shortcutDescriptionResOrNull(actionId)?.let(context::getString) ?: entry.description
        val localizedSynonyms = shortcutSynonymsResOrNull(actionId)
            ?.let { parseCsvSynonyms(context.getString(it)) }
            .orEmpty()
        val mergedKeywords = mergeKeywords(
            localized = localizedSynonyms + listOf(localizedTitle),
            englishFallback = entry.keywords + listOf(entry.title, actionId),
        )
        return entry.copy(
            title = localizedTitle,
            description = localizedDesc,
            keywords = mergedKeywords,
        )
    }

    private fun localizeSlot(
        context: Context,
        toolName: String,
        slot: CommandSlotSpec,
    ): CommandSlotSpec {
        val localizedLabel = slotLabelResOrNull(toolName, slot.key)
            ?.let(context::getString)
            ?: slot.label
        val localizedPlaceholder = slotPlaceholderResOrNull(toolName, slot.key)
            ?.let(context::getString)
            ?: slot.placeholder
        val localizedOptions = slot.options.map { option ->
            val localizedOptionLabel = slotOptionLabelResOrNull(toolName, slot.key, option.value)
                ?.let(context::getString)
                ?: option.label
            CommandSlotOption(
                value = option.value,
                label = localizedOptionLabel,
            )
        }
        return slot.copy(
            label = localizedLabel,
            placeholder = localizedPlaceholder,
            options = localizedOptions,
        )
    }

    private fun buildSlotAliasTable(context: Context): CommandSlotAliasTable {
        fun pairs(
            @StringRes resId: Int,
            canonicalValue: String,
        ): List<Pair<String, String>> = parseCsvSynonyms(context.getString(resId)).map { phrase -> phrase to canonicalValue }

        val choiceAliases: Map<String, Map<String, List<Pair<String, String>>>> = mapOf(
            "set_weather" to mapOf(
                "preset" to (
                    pairs(UiComponentsR.string.cmd_palette_extract_aliases_weather_clear, "clear") +
                        pairs(UiComponentsR.string.cmd_palette_extract_aliases_weather_rain, "light_rain") +
                        pairs(UiComponentsR.string.cmd_palette_extract_aliases_weather_storm, "thunderstorm")
                    ),
            ),
            "sit_or_stand" to mapOf(
                "action" to (
                    pairs(UiComponentsR.string.cmd_palette_extract_aliases_sit, "sit") +
                        pairs(UiComponentsR.string.cmd_palette_extract_aliases_stand, "stand")
                    ),
            ),
            "control_movement" to mapOf(
                "action" to pairs(UiComponentsR.string.cmd_palette_extract_aliases_fly_off, "fly_off"),
            ),
            "configure_viewer_settings" to mapOf(
                "privacyShieldEnabled" to pairs(UiComponentsR.string.cmd_palette_extract_aliases_privacy_off, "false"),
            ),
        )

        val tailPrefixes: Map<String, List<String>> = mapOf(
            "teleport_to_slurl" to
                parseCsvSynonyms(context.getString(UiComponentsR.string.cmd_palette_extract_prefixes_teleport_to_slurl)),
            "wear_or_detach_inventory" to
                parseCsvSynonyms(context.getString(UiComponentsR.string.cmd_palette_extract_prefixes_wear_or_detach_inventory)),
            "get_inventory_summary" to
                parseCsvSynonyms(context.getString(UiComponentsR.string.cmd_palette_extract_prefixes_get_inventory_summary)),
            "search_scene_objects" to
                parseCsvSynonyms(context.getString(UiComponentsR.string.cmd_palette_extract_prefixes_search_scene_objects)),
            "send_local_chat" to
                parseCsvSynonyms(context.getString(UiComponentsR.string.cmd_palette_extract_prefixes_send_local_chat)),
        )

        return CommandSlotAliasTable(
            choiceAliases = choiceAliases,
            tailPrefixes = tailPrefixes,
        )
    }

    private fun parseCsvSynonyms(raw: String): List<String> = raw.split(',', '،', '、')
        .map { it.trim() }
        .filter { it.isNotEmpty() }

    private fun mergeKeywords(
        localized: List<String>,
        englishFallback: List<String>,
    ): List<String> {
        val merged = LinkedHashSet<String>(localized.size + englishFallback.size)
        for (kw in localized) {
            val trimmed = kw.trim()
            if (trimmed.isNotEmpty()) merged.add(trimmed)
        }
        for (kw in englishFallback) {
            val trimmed = kw.trim()
            if (trimmed.isNotEmpty()) merged.add(trimmed)
        }
        return merged.toList()
    }
}
