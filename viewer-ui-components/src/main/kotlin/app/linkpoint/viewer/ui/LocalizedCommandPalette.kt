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
        "get_avatar_status" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_get_avatar_status_title", "Avatar & Session Status")
        "get_nearby_avatars" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_get_nearby_avatars_title", "Nearby Avatars Radar")
        "get_recent_chat" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_get_recent_chat_title", "Recent Local & IM Chat")
        "get_inventory_summary" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_get_inventory_summary_title", "Inventory Summary")
        "get_camera_and_weather" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_get_camera_and_weather_title", "Weather, Look & Poser State")
        "get_mcp_status" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_get_mcp_status_title", "MCP Server & Policy Status")
        "search_scene_objects" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_search_scene_objects_title", "Search Scene Objects")
        "get_social_summary" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_get_social_summary_title", "Social Summary")
        "get_app_state" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_get_app_state_title", "Full App & UI State")
        "get_app_diagnostics" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_get_app_diagnostics_title", "App Diagnostics & Shader Health")
        "list_saved_accounts" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_list_saved_accounts_title", "Saved Accounts & Grids")
        "capture_viewport_and_scene" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_capture_viewport_and_scene_title", "Capture Viewport & 3D Scene Report")
        "get_ui_tree" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_get_ui_tree_title", "UI Accessibility & Semantics Tree")
        "capture_ui" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_capture_ui_title", "Capture Full App UI Screenshot")
        "get_diagnostics_bundle" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_get_diagnostics_bundle_title", "Diagnostics Bundle")
        "assert_app_state" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_assert_app_state_title", "Assert App State Invariants")
        "walk_to_position" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_walk_to_position_title", "Walk / Autopilot To Position")
        "control_movement" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_control_movement_title", "Manual Avatar Locomotion")
        "stop_movement" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_stop_movement_title", "Stop Movement")
        "sit_or_stand" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_sit_or_stand_title", "Sit Or Stand")
        "teleport_to_slurl" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_teleport_to_slurl_title", "Teleport To SLURL / Region")
        "teleport_history_action" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_teleport_history_action_title", "Teleport History Navigation")
        "send_local_chat" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_send_local_chat_title", "Send Local Chat")
        "send_social_message" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_send_social_message_title", "Send IM, Group Chat, or Presence")
        "wear_or_detach_inventory" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_wear_or_detach_inventory_title", "Wear or Detach Inventory / Outfits")
        "select_ao_set" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_select_ao_set_title", "Select AO Set")
        "trigger_hud_macro" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_trigger_hud_macro_title", "Trigger HUD Tap Macro")
        "set_camera_preset" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_set_camera_preset_title", "Snap Camera Preset")
        "set_weather" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_set_weather_title", "Set Dynamic Weather")
        "set_cinematic_look" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_set_cinematic_look_title", "Set Cinematic Look & Studio")
        "set_eep_environment" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_set_eep_environment_title", "Set EEP Environment")
        "apply_avatar_pose" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_apply_avatar_pose_title", "Apply Avatar Pose Preset")
        "voice_media_control" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_voice_media_control_title", "Voice & Media Control")
        "configure_viewer_settings" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_configure_viewer_settings_title", "Configure Viewer & Render Settings")
        "navigate_app" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_navigate_app_title", "Navigate App Screens & Tabs")
        "manage_session" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_manage_session_title", "Session Login, Logout & Local Grid")
        "trigger_bug_report" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_trigger_bug_report_title", "Trigger Bug Report")
        "run_app_test_suite" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_run_app_test_suite_title", "Run In-App End-to-End Test Suite")
        "ui_interact" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_ui_interact_title", "Interact With App UI")
        "rez_prim" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_rez_prim_title", "Rez Basic Prim")
        "rename_object" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_rename_object_title", "Rename Scene Object")
        "edit_object" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_edit_object_title", "Edit Scene Object Transform")
        else -> null
    }

    @StringRes
    fun toolDescriptionResOrNull(toolName: String): Int? = when (toolName) {
        "get_avatar_status" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_get_avatar_status_desc", "Read connection state, current region, avatar coordinates, active autopilot, poser, and RLVa summary.")
        "get_nearby_avatars" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_get_nearby_avatars_desc", "List nearby avatars with name, distance in meters, coordinates, and altitude delta.")
        "get_recent_chat" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_get_recent_chat_desc", "Read the latest chat entries from the live viewer scrollback.")
        "get_inventory_summary" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_get_inventory_summary_desc", "Inspect top-level inventory folders or search loaded items by name.")
        "get_camera_and_weather" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_get_camera_and_weather_desc", "Read active Aurora dynamic weather preset, cinematic look filter, studio backdrop, DoF, and poser state.")
        "get_mcp_status" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_get_mcp_status_desc", "Read MCP server status, transport scope, active permission profile, Kill Switch state, and pending approvals.")
        "search_scene_objects" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_search_scene_objects_desc", "Search loaded region root objects by name and optional distance radius.")
        "get_social_summary" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_get_social_summary_desc", "Read a summary of friends, groups, presence, unread counts, and pending offers.")
        "get_app_state" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_get_app_state_desc", "Read viewer UI route, active render backend, live FPS stats, MCP access mode, and recent teleport count.")
        "get_app_diagnostics" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_get_app_diagnostics_desc", "Inspect shader compilation results, error recovery telemetry, breadcrumbs, cache quotas, and network state.")
        "list_saved_accounts" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_list_saved_accounts_desc", "List saved account profiles, configured grids, and built-in local region server status.")
        "capture_viewport_and_scene" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_capture_viewport_and_scene_desc", "Capture live 3D scene diagnostics, mesh and avatar counts, and an optional viewport image.")
        "get_ui_tree" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_get_ui_tree_desc", "Read the accessibility tree of the current UI with node bounds, text, and layout diagnostics.")
        "capture_ui" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_capture_ui_desc", "Capture a screenshot of the full app UI, including sheets and overlays, with sensitive fields masked.")
        "get_diagnostics_bundle" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_get_diagnostics_bundle_desc", "Collect app state, shader health, breadcrumbs, render stats, and optional UI/viewport captures in one bundle.")
        "assert_app_state" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_assert_app_state_desc", "Evaluate deterministic test assertions against live viewer state, shaders, and UI elements.")
        "walk_to_position" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_walk_to_position_desc", "Start autopilot walking or flying to a local region coordinate (x, y, optional z).")
        "control_movement" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_control_movement_desc", "Trigger directional movement, toggle flying on or off, stop, or adjust hover height.")
        "stop_movement" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_stop_movement_desc", "Immediately stop avatar autopilot and locomotion.")
        "sit_or_stand" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_sit_or_stand_desc", "Sit on a target object or stand up (respects active RLVa sit/unsit locks).")
        "teleport_to_slurl" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_teleport_to_slurl_desc", "Request a teleport to a region name or secondlife:// / hop:// SLURL (respects active RLVa locks).")
        "teleport_history_action" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_teleport_history_action_desc", "List recent teleport history or navigate back, forward, or home.")
        "send_local_chat" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_send_local_chat_desc", "Say, whisper, or shout a message in local chat (respects RLVa chat restrictions).")
        "send_social_message" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_send_social_message_desc", "Send a 1-on-1 instant message, post to a group chat, or update online/away/busy presence.")
        "wear_or_detach_inventory" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_wear_or_detach_inventory_desc", "Wear or detach loaded inventory items or switch outfit folders by name.")
        "select_ao_set" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_select_ao_set_desc", "Switch the active client-side Animation Overrider (AO) set and optionally toggle it on or off.")
        "trigger_hud_macro" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_trigger_hud_macro_desc", "Replay a saved worn 3D HUD tap macro while enforcing active RLVa restrictions.")
        "set_camera_preset" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_set_camera_preset_desc", "Snap the 3D camera rig to behind, shoulder, front, left, right, overhead, or reset.")
        "set_weather" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_set_weather_desc", "Switch Aurora dynamic weather preset (clear, rain, storm, snow, blizzard, fog, aurora) and intensity.")
        "set_cinematic_look" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_set_cinematic_look_desc", "Adjust Filament look filter, studio portrait backdrop, and Depth of Field focus distance.")
        "set_eep_environment" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_set_eep_environment_desc", "Apply a local EEP sky preset, revert to shared parcel/region environment, or apply an inventory setting.")
        "apply_avatar_pose" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_apply_avatar_pose_desc", "Apply a local pose preset (relaxed, wave, heroic, editorial) or reset.")
        "voice_media_control" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_voice_media_control_desc", "Mute or unmute microphone, toggle speaker or master mute, hang up voice, or control push-to-talk.")
        "configure_viewer_settings" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_configure_viewer_settings_desc", "Update graphics preset, draw distance, theme, RLVa, minimap, AO, privacy shield, or spoken readout.")
        "navigate_app" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_navigate_app_desc", "Switch main tabs, open More subscreens, toggle World tools or Zen mode, or open login overlays.")
        "manage_session" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_manage_session_desc", "Control session lifecycle: saved login, switch alt, logout, or start and stop the local grid.")
        "trigger_bug_report" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_trigger_bug_report_desc", "File a bug report through the in-app pipeline with current diagnostics attached.")
        "run_app_test_suite" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_run_app_test_suite_desc", "Execute automated live verification checks inside Linkpoint and return structured pass/fail telemetry.")
        "ui_interact" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_ui_interact_desc", "Drive the app UI directly with tap, long press, swipe, scroll, text input, back, or focus actions.")
        "rez_prim" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_rez_prim_desc", "Rez a box, sphere, cylinder, prism, or torus 2 m in front of your avatar (requires confirmation).")
        "rename_object" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_rename_object_desc", "Rename an owned in-world object by local ID (requires confirmation).")
        "edit_object" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_edit_object_desc", "Move, rotate, scale, delete, take, or return an owned in-world object (requires confirmation).")
        else -> null
    }

    @StringRes
    fun toolSynonymsResOrNull(toolName: String): Int? = when (toolName) {
        "get_avatar_status" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_get_avatar_status_synonyms", "status, avatar, position, region, rlva, session")
        "get_nearby_avatars" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_get_nearby_avatars_synonyms", "radar, nearby, avatars, people, who is here")
        "get_recent_chat" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_get_recent_chat_synonyms", "chat history, recent chat, transcript, scrollback")
        "get_inventory_summary" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_get_inventory_summary_synonyms", "inventory, inv, search inventory, find item, items, folders")
        "get_camera_and_weather" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_get_camera_and_weather_synonyms", "camera, weather, look, poser, status")
        "get_mcp_status" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_get_mcp_status_synonyms", "mcp status, policy, permissions, kill switch, approvals")
        "search_scene_objects" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_search_scene_objects_synonyms", "objects, search objects, find object, scene, prims, nearby objects")
        "get_social_summary" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_get_social_summary_synonyms", "friends, groups, social, unread, offers")
        "get_app_state" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_get_app_state_synonyms", "app state, ui state, fps, backend, render stats")
        "get_app_diagnostics" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_get_app_diagnostics_synonyms", "diagnostics, shader health, errors, cache, network")
        "list_saved_accounts" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_list_saved_accounts_synonyms", "accounts, saved accounts, grids, profiles, local grid")
        "capture_viewport_and_scene" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_capture_viewport_and_scene_synonyms", "capture, snapshot, viewport, scene report")
        "get_ui_tree" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_get_ui_tree_synonyms", "ui tree, accessibility, semantics, layout diagnostics")
        "capture_ui" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_capture_ui_synonyms", "screenshot, capture ui, ui screenshot, screen capture")
        "get_diagnostics_bundle" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_get_diagnostics_bundle_synonyms", "diagnostics bundle, support bundle, logs, telemetry")
        "assert_app_state" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_assert_app_state_synonyms", "assert, invariants, check state, verify")
        "walk_to_position" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_walk_to_position_synonyms", "walk, autopilot, go to, coordinates, position")
        "control_movement" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_control_movement_synonyms", "move, fly, flying, hover, forward, back, up, down, locomotion")
        "stop_movement" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_stop_movement_synonyms", "stop, halt, freeze, cancel autopilot")
        "sit_or_stand" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_sit_or_stand_synonyms", "sit, stand, unsit, chair, ground sit, seat")
        "teleport_to_slurl" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_teleport_to_slurl_synonyms", "tp, teleport, slurl, hop, region, go to, travel")
        "teleport_history_action" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_teleport_history_action_synonyms", "home, tp home, teleport home, back, forward, history, recent")
        "send_local_chat" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_send_local_chat_synonyms", "chat, say, whisper, shout, talk, local")
        "send_social_message" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_send_social_message_synonyms", "im, message, group chat, presence, away, busy, online, afk")
        "wear_or_detach_inventory" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_wear_or_detach_inventory_synonyms", "wear, detach, remove, take off, outfit, clothes, attach, attachment")
        "select_ao_set" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_select_ao_set_synonyms", "ao, animation overrider, animations, walk cycle")
        "trigger_hud_macro" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_trigger_hud_macro_synonyms", "hud, macro, tap, worn hud")
        "set_camera_preset" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_set_camera_preset_synonyms", "cam, camera, preset, behind, shoulder, front, left, right, overhead, reset camera, view")
        "set_weather" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_set_weather_synonyms", "weather, rain, light rain, drizzle, storm, thunderstorm, snow, blizzard, fog, mist, aurora, northern lights, clear, sunny")
        "set_cinematic_look" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_set_cinematic_look_synonyms", "cinematic, look, filter, dof, depth of field, bokeh, backdrop, studio, photo, portrait")
        "set_eep_environment" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_set_eep_environment_synonyms", "sky, eep, windlight, sunset, sunrise, dawn, dusk, noon, midday, midnight, water, environment, shared, region sky")
        "apply_avatar_pose" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_apply_avatar_pose_synonyms", "pose, poser, relaxed, wave, heroic, editorial, reset pose")
        "voice_media_control" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_voice_media_control_synonyms", "voice, mic, mute, unmute, speaker, ptt, hang up, audio")
        "configure_viewer_settings" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_configure_viewer_settings_synonyms", "settings, privacy, shield, graphics, draw distance, rlva, minimap, spoken readout, theme")
        "navigate_app" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_navigate_app_synonyms", "navigate, open, tab, screen, zen, zen mode, diagnostics, mcp")
        "manage_session" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_manage_session_synonyms", "login, logout, switch alt, local grid, session")
        "trigger_bug_report" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_trigger_bug_report_synonyms", "bug, report, issue, feedback")
        "run_app_test_suite" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_run_app_test_suite_synonyms", "test, qa, suite, diagnostics, verify")
        "ui_interact" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_ui_interact_synonyms", "ui interact, tap, swipe, scroll, click, automation")
        "rez_prim" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_rez_prim_synonyms", "rez, prim, box, cube, sphere, ball, cylinder, prism, torus, build, create")
        "rename_object" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_rename_object_synonyms", "rename, object name, build, edit")
        "edit_object" -> ViewerResourceBridge.stringResByName("cmd_palette_tool_edit_object_synonyms", "edit, transform, move object, rotate, scale, delete object, take, return, build")
        else -> null
    }

    @StringRes
    fun routineSynonymsResOrNull(routineId: String): Int? = when (routineId) {
        BuiltInRoutines.PHOTO_STUDIO.id -> ViewerResourceBridge.stringResByName("cmd_palette_routine_photo_studio_synonyms", "photo, studio, sunset, portrait, camera, cinematic, sky")
        BuiltInRoutines.CLUB_ARRIVAL.id -> ViewerResourceBridge.stringResByName("cmd_palette_routine_club_arrival_synonyms", "club, party, dance, night, ao, music, neon")
        BuiltInRoutines.BATTERY_SAVER.id -> ViewerResourceBridge.stringResByName("cmd_palette_routine_battery_saver_synonyms", "battery, power, low graphics, eco, save")
        BuiltInRoutines.STEALTH_AWAY.id -> ViewerResourceBridge.stringResByName("cmd_palette_routine_stealth_away_synonyms", "stealth, away, afk, brb, busy, hide")
        BuiltInRoutines.SAFETY_CHECK.id -> ViewerResourceBridge.stringResByName("cmd_palette_routine_safety_check_synonyms", "safety, rlva, rlv, scan, radar, stop, audit")
        BuiltInRoutines.PRIVACY_SHIELD.id -> ViewerResourceBridge.stringResByName("cmd_palette_routine_privacy_shield_synonyms", "privacy, priv, shield, stream, hide, mask, balance")
        BuiltInRoutines.COMMUTE_MODE.id -> ViewerResourceBridge.stringResByName("cmd_palette_routine_commute_mode_synonyms", "commute, drive, driving, spoken, readout, audio")
        else -> null
    }

    @StringRes
    fun shortcutTitleResOrNull(actionId: String): Int? = when (actionId) {
        "take_snapshot" -> ViewerResourceBridge.stringResByName("cmd_palette_shortcut_take_snapshot_title", "Take Snapshot")
        "open_preferences" -> ViewerResourceBridge.stringResByName("cmd_palette_shortcut_open_preferences_title", "Open Preferences")
        "open_appearance" -> ViewerResourceBridge.stringResByName("cmd_palette_shortcut_open_appearance_title", "Theme Studio")
        "teleport_home" -> ViewerResourceBridge.stringResByName("cmd_palette_shortcut_teleport_home_title", "Teleport Home")
        "toggle_world_map" -> ViewerResourceBridge.stringResByName("cmd_palette_shortcut_toggle_world_map_title", "World Map")
        "toggle_mini_map" -> ViewerResourceBridge.stringResByName("cmd_palette_shortcut_toggle_mini_map_title", "Toggle Mini-Map")
        "open_places" -> ViewerResourceBridge.stringResByName("cmd_palette_shortcut_open_places_title", "Places & Landmarks")
        "open_inventory" -> ViewerResourceBridge.stringResByName("cmd_palette_shortcut_open_inventory_title", "Inventory")
        "open_outfits" -> ViewerResourceBridge.stringResByName("cmd_palette_shortcut_open_outfits_title", "Outfits & Appearance")
        "open_friends" -> ViewerResourceBridge.stringResByName("cmd_palette_shortcut_open_friends_title", "Friends")
        "open_groups" -> ViewerResourceBridge.stringResByName("cmd_palette_shortcut_open_groups_title", "Groups")
        "open_radar" -> ViewerResourceBridge.stringResByName("cmd_palette_shortcut_open_radar_title", "Nearby Radar")
        "open_gestures" -> ViewerResourceBridge.stringResByName("cmd_palette_shortcut_open_gestures_title", "Gestures")
        "toggle_build_tools" -> ViewerResourceBridge.stringResByName("cmd_palette_shortcut_toggle_build_tools_title", "Build Tools")
        else -> null
    }

    @StringRes
    fun shortcutDescriptionResOrNull(actionId: String): Int? = when (actionId) {
        "take_snapshot" -> ViewerResourceBridge.stringResByName("cmd_palette_shortcut_take_snapshot_desc", "Open Phototools to capture a 3D viewport snapshot.")
        "open_preferences" -> ViewerResourceBridge.stringResByName("cmd_palette_shortcut_open_preferences_desc", "Open viewer settings and preferences.")
        "open_appearance" -> ViewerResourceBridge.stringResByName("cmd_palette_shortcut_open_appearance_desc", "Customize Linkpoint visual theme and layout pack.")
        "teleport_home" -> ViewerResourceBridge.stringResByName("cmd_palette_shortcut_teleport_home_desc", "Teleport directly to your saved Home location.")
        "toggle_world_map" -> ViewerResourceBridge.stringResByName("cmd_palette_shortcut_toggle_world_map_desc", "Open the grid-wide World Map.")
        "toggle_mini_map" -> ViewerResourceBridge.stringResByName("cmd_palette_shortcut_toggle_mini_map_desc", "Show or hide the 3D viewport radar mini-map.")
        "open_places" -> ViewerResourceBridge.stringResByName("cmd_palette_shortcut_open_places_desc", "Open saved landmarks, favorites, and teleport history.")
        "open_inventory" -> ViewerResourceBridge.stringResByName("cmd_palette_shortcut_open_inventory_desc", "Open your Second Life inventory folders and items.")
        "open_outfits" -> ViewerResourceBridge.stringResByName("cmd_palette_shortcut_open_outfits_desc", "Switch saved avatar outfits and attachments.")
        "open_friends" -> ViewerResourceBridge.stringResByName("cmd_palette_shortcut_open_friends_desc", "View online friends and send instant messages.")
        "open_groups" -> ViewerResourceBridge.stringResByName("cmd_palette_shortcut_open_groups_desc", "Open your Second Life groups and group chat.")
        "open_radar" -> ViewerResourceBridge.stringResByName("cmd_palette_shortcut_open_radar_desc", "Inspect nearby residents and distances.")
        "open_gestures" -> ViewerResourceBridge.stringResByName("cmd_palette_shortcut_open_gestures_desc", "Trigger avatar gestures and chat animations.")
        "toggle_build_tools" -> ViewerResourceBridge.stringResByName("cmd_palette_shortcut_toggle_build_tools_desc", "Open Build Studio to create or edit objects.")
        else -> null
    }

    @StringRes
    fun shortcutSynonymsResOrNull(actionId: String): Int? = when (actionId) {
        "take_snapshot" -> ViewerResourceBridge.stringResByName("cmd_palette_shortcut_take_snapshot_synonyms", "photo, screenshot, picture, camera, capture")
        "open_preferences" -> ViewerResourceBridge.stringResByName("cmd_palette_shortcut_open_preferences_synonyms", "settings, config, options, prefs, preferences")
        "open_appearance" -> ViewerResourceBridge.stringResByName("cmd_palette_shortcut_open_appearance_synonyms", "theme, palette, skin, layout, appearance")
        "teleport_home" -> ViewerResourceBridge.stringResByName("cmd_palette_shortcut_teleport_home_synonyms", "home, tp, teleport, return")
        "toggle_world_map" -> ViewerResourceBridge.stringResByName("cmd_palette_shortcut_toggle_world_map_synonyms", "map, world, region, teleport, search")
        "toggle_mini_map" -> ViewerResourceBridge.stringResByName("cmd_palette_shortcut_toggle_mini_map_synonyms", "minimap, radar, map, hud")
        "open_places" -> ViewerResourceBridge.stringResByName("cmd_palette_shortcut_open_places_synonyms", "landmarks, places, favorites, history, tp")
        "open_inventory" -> ViewerResourceBridge.stringResByName("cmd_palette_shortcut_open_inventory_synonyms", "inventory, inv, items, objects, folders")
        "open_outfits" -> ViewerResourceBridge.stringResByName("cmd_palette_shortcut_open_outfits_synonyms", "outfits, clothes, wear, appearance, avatar")
        "open_friends" -> ViewerResourceBridge.stringResByName("cmd_palette_shortcut_open_friends_synonyms", "friends, contacts, people, im, online")
        "open_groups" -> ViewerResourceBridge.stringResByName("cmd_palette_shortcut_open_groups_synonyms", "groups, group chat, notices, tags")
        "open_radar" -> ViewerResourceBridge.stringResByName("cmd_palette_shortcut_open_radar_synonyms", "radar, nearby, avatars, people")
        "open_gestures" -> ViewerResourceBridge.stringResByName("cmd_palette_shortcut_open_gestures_synonyms", "gestures, emotes, animations, chat")
        "toggle_build_tools" -> ViewerResourceBridge.stringResByName("cmd_palette_shortcut_toggle_build_tools_synonyms", "build, prim, edit, studio, create")
        else -> null
    }

    @StringRes
    fun slotLabelResOrNull(toolName: String, slotKey: String): Int? = when (toolName to slotKey) {
        "set_weather" to "preset" -> ViewerResourceBridge.stringResByName("cmd_palette_slot_set_weather_preset_label", "Preset")

        "set_eep_environment" to "preset" -> ViewerResourceBridge.stringResByName("cmd_palette_slot_set_eep_environment_preset_label", "Sky")

        "set_camera_preset" to "preset" -> ViewerResourceBridge.stringResByName("cmd_palette_slot_set_camera_preset_preset_label", "Camera")

        "apply_avatar_pose" to "preset" -> ViewerResourceBridge.stringResByName("cmd_palette_slot_apply_avatar_pose_preset_label", "Pose")

        "sit_or_stand" to "action" -> ViewerResourceBridge.stringResByName("cmd_palette_slot_sit_or_stand_action_label", "Action")

        "control_movement" to "action" -> ViewerResourceBridge.stringResByName("cmd_palette_slot_control_movement_action_label", "Action")

        "teleport_to_slurl" to "destination" -> ViewerResourceBridge.stringResByName("cmd_palette_slot_teleport_to_slurl_destination_label", "Destination")

        "teleport_history_action" to "action" -> ViewerResourceBridge.stringResByName("cmd_palette_slot_teleport_history_action_action_label", "Action")

        "send_local_chat" to "message" -> ViewerResourceBridge.stringResByName("cmd_palette_slot_send_local_chat_message_label", "Message")

        "voice_media_control" to "action" -> ViewerResourceBridge.stringResByName("cmd_palette_slot_voice_media_control_action_label", "Action")

        "configure_viewer_settings" to "privacyShieldEnabled" ->
            ViewerResourceBridge.stringResByName("cmd_palette_slot_configure_viewer_settings_privacy_shield_enabled_label", "Privacy Shield")

        "configure_viewer_settings" to "graphicsPreset" ->
            ViewerResourceBridge.stringResByName("cmd_palette_slot_configure_viewer_settings_graphics_preset_label", "Graphics")

        "wear_or_detach_inventory" to "action" -> ViewerResourceBridge.stringResByName("cmd_palette_slot_wear_or_detach_inventory_action_label", "Action")

        "wear_or_detach_inventory" to "query" -> ViewerResourceBridge.stringResByName("cmd_palette_slot_wear_or_detach_inventory_query_label", "Item")

        "get_inventory_summary" to "query" -> ViewerResourceBridge.stringResByName("cmd_palette_slot_get_inventory_summary_query_label", "Search")

        "search_scene_objects" to "query" -> ViewerResourceBridge.stringResByName("cmd_palette_slot_search_scene_objects_query_label", "Query")

        "rez_prim" to "shape" -> ViewerResourceBridge.stringResByName("cmd_palette_slot_rez_prim_shape_label", "Shape")

        else -> null
    }

    @StringRes
    fun slotPlaceholderResOrNull(toolName: String, slotKey: String): Int? = when (toolName to slotKey) {
        "teleport_to_slurl" to "destination" -> ViewerResourceBridge.stringResByName("cmd_palette_slot_teleport_to_slurl_destination_placeholder", "Region or secondlife://…")
        "send_local_chat" to "message" -> ViewerResourceBridge.stringResByName("cmd_palette_slot_send_local_chat_message_placeholder", "Message to say…")
        "wear_or_detach_inventory" to "query" -> ViewerResourceBridge.stringResByName("cmd_palette_slot_wear_or_detach_inventory_query_placeholder", "Item or outfit name…")
        "get_inventory_summary" to "query" -> ViewerResourceBridge.stringResByName("cmd_palette_slot_get_inventory_summary_query_placeholder", "Item or folder…")
        "search_scene_objects" to "query" -> ViewerResourceBridge.stringResByName("cmd_palette_slot_search_scene_objects_query_placeholder", "Object name…")
        else -> null
    }

    @StringRes
    fun slotOptionLabelResOrNull(toolName: String, slotKey: String, optionValue: String): Int? = when (toolName to slotKey) {
        "set_weather" to "preset" -> when (optionValue) {
            "clear" -> ViewerResourceBridge.stringResByName("cmd_palette_slot_set_weather_preset_opt_clear", "Clear")
            "light_rain" -> ViewerResourceBridge.stringResByName("cmd_palette_slot_set_weather_preset_opt_light_rain", "Rain")
            "thunderstorm" -> ViewerResourceBridge.stringResByName("cmd_palette_slot_set_weather_preset_opt_thunderstorm", "Storm")
            "gentle_snow" -> ViewerResourceBridge.stringResByName("cmd_palette_slot_set_weather_preset_opt_gentle_snow", "Snow")
            "blizzard" -> ViewerResourceBridge.stringResByName("cmd_palette_slot_set_weather_preset_opt_blizzard", "Blizzard")
            "misty_fog" -> ViewerResourceBridge.stringResByName("cmd_palette_slot_set_weather_preset_opt_misty_fog", "Fog")
            "northern_lights" -> ViewerResourceBridge.stringResByName("cmd_palette_slot_set_weather_preset_opt_northern_lights", "Aurora")
            else -> null
        }

        "set_eep_environment" to "preset" -> when (optionValue) {
            "sunrise" -> ViewerResourceBridge.stringResByName("cmd_palette_slot_set_eep_environment_preset_opt_sunrise", "Sunrise")
            "midday" -> ViewerResourceBridge.stringResByName("cmd_palette_slot_set_eep_environment_preset_opt_midday", "Midday")
            "sunset" -> ViewerResourceBridge.stringResByName("cmd_palette_slot_set_eep_environment_preset_opt_sunset", "Sunset")
            "midnight" -> ViewerResourceBridge.stringResByName("cmd_palette_slot_set_eep_environment_preset_opt_midnight", "Midnight")
            "shared" -> ViewerResourceBridge.stringResByName("cmd_palette_slot_set_eep_environment_preset_opt_shared", "Shared Region")
            else -> null
        }

        "set_camera_preset" to "preset" -> when (optionValue) {
            "behind" -> ViewerResourceBridge.stringResByName("cmd_palette_slot_set_camera_preset_preset_opt_behind", "Behind")
            "shoulder" -> ViewerResourceBridge.stringResByName("cmd_palette_slot_set_camera_preset_preset_opt_shoulder", "Shoulder")
            "front" -> ViewerResourceBridge.stringResByName("cmd_palette_slot_set_camera_preset_preset_opt_front", "Front")
            "left" -> ViewerResourceBridge.stringResByName("cmd_palette_slot_set_camera_preset_preset_opt_left", "Left")
            "right" -> ViewerResourceBridge.stringResByName("cmd_palette_slot_set_camera_preset_preset_opt_right", "Right")
            "overhead" -> ViewerResourceBridge.stringResByName("cmd_palette_slot_set_camera_preset_preset_opt_overhead", "Overhead")
            "reset" -> ViewerResourceBridge.stringResByName("cmd_palette_slot_set_camera_preset_preset_opt_reset", "Reset")
            else -> null
        }

        "apply_avatar_pose" to "preset" -> when (optionValue) {
            "relaxed" -> ViewerResourceBridge.stringResByName("cmd_palette_slot_apply_avatar_pose_preset_opt_relaxed", "Relaxed")
            "wave" -> ViewerResourceBridge.stringResByName("cmd_palette_slot_apply_avatar_pose_preset_opt_wave", "Wave")
            "heroic" -> ViewerResourceBridge.stringResByName("cmd_palette_slot_apply_avatar_pose_preset_opt_heroic", "Heroic")
            "editorial" -> ViewerResourceBridge.stringResByName("cmd_palette_slot_apply_avatar_pose_preset_opt_editorial", "Editorial")
            "reset" -> ViewerResourceBridge.stringResByName("cmd_palette_slot_apply_avatar_pose_preset_opt_reset", "Reset")
            else -> null
        }

        "sit_or_stand" to "action" -> when (optionValue) {
            "sit" -> ViewerResourceBridge.stringResByName("cmd_palette_slot_sit_or_stand_action_opt_sit", "Sit")
            "stand" -> ViewerResourceBridge.stringResByName("cmd_palette_slot_sit_or_stand_action_opt_stand", "Stand")
            else -> null
        }

        "control_movement" to "action" -> when (optionValue) {
            "fly_on" -> ViewerResourceBridge.stringResByName("cmd_palette_slot_control_movement_action_opt_fly_on", "Fly On")
            "fly_off" -> ViewerResourceBridge.stringResByName("cmd_palette_slot_control_movement_action_opt_fly_off", "Fly Off")
            "stop" -> ViewerResourceBridge.stringResByName("cmd_palette_slot_control_movement_action_opt_stop", "Stop")
            "forward" -> ViewerResourceBridge.stringResByName("cmd_palette_slot_control_movement_action_opt_forward", "Forward")
            "back" -> ViewerResourceBridge.stringResByName("cmd_palette_slot_control_movement_action_opt_back", "Back")
            else -> null
        }

        "teleport_history_action" to "action" -> when (optionValue) {
            "home" -> ViewerResourceBridge.stringResByName("cmd_palette_slot_teleport_history_action_action_opt_home", "Home")
            "back" -> ViewerResourceBridge.stringResByName("cmd_palette_slot_teleport_history_action_action_opt_back", "Back")
            "forward" -> ViewerResourceBridge.stringResByName("cmd_palette_slot_teleport_history_action_action_opt_forward", "Forward")
            "list" -> ViewerResourceBridge.stringResByName("cmd_palette_slot_teleport_history_action_action_opt_list", "List")
            else -> null
        }

        "voice_media_control" to "action" -> when (optionValue) {
            "toggle_mute" -> ViewerResourceBridge.stringResByName("cmd_palette_slot_voice_media_control_action_opt_toggle_mute", "Toggle Mute")
            "toggle_speaker" -> ViewerResourceBridge.stringResByName("cmd_palette_slot_voice_media_control_action_opt_toggle_speaker", "Speaker")
            "toggle_master_mute" -> ViewerResourceBridge.stringResByName("cmd_palette_slot_voice_media_control_action_opt_toggle_master_mute", "Master Mute")
            "hang_up" -> ViewerResourceBridge.stringResByName("cmd_palette_slot_voice_media_control_action_opt_hang_up", "Hang Up")
            else -> null
        }

        "configure_viewer_settings" to "privacyShieldEnabled" -> when (optionValue) {
            "true" -> ViewerResourceBridge.stringResByName("cmd_palette_slot_configure_viewer_settings_privacy_shield_enabled_opt_true", "Privacy On")
            "false" -> ViewerResourceBridge.stringResByName("cmd_palette_slot_configure_viewer_settings_privacy_shield_enabled_opt_false", "Privacy Off")
            else -> null
        }

        "configure_viewer_settings" to "graphicsPreset" -> when (optionValue) {
            "low" -> ViewerResourceBridge.stringResByName("cmd_palette_slot_configure_viewer_settings_graphics_preset_opt_low", "Low")
            "medium" -> ViewerResourceBridge.stringResByName("cmd_palette_slot_configure_viewer_settings_graphics_preset_opt_medium", "Medium")
            "high" -> ViewerResourceBridge.stringResByName("cmd_palette_slot_configure_viewer_settings_graphics_preset_opt_high", "High")
            "ultra" -> ViewerResourceBridge.stringResByName("cmd_palette_slot_configure_viewer_settings_graphics_preset_opt_ultra", "Ultra")
            else -> null
        }

        "wear_or_detach_inventory" to "action" -> when (optionValue) {
            "wear_outfit" -> ViewerResourceBridge.stringResByName("cmd_palette_slot_wear_or_detach_inventory_action_opt_wear_outfit", "Wear Outfit")
            "wear_item" -> ViewerResourceBridge.stringResByName("cmd_palette_slot_wear_or_detach_inventory_action_opt_wear_item", "Wear Item")
            "detach_item" -> ViewerResourceBridge.stringResByName("cmd_palette_slot_wear_or_detach_inventory_action_opt_detach_item", "Detach Item")
            else -> null
        }

        "rez_prim" to "shape" -> when (optionValue) {
            "box" -> ViewerResourceBridge.stringResByName("cmd_palette_slot_rez_prim_shape_opt_box", "Box")
            "sphere" -> ViewerResourceBridge.stringResByName("cmd_palette_slot_rez_prim_shape_opt_sphere", "Sphere")
            "cylinder" -> ViewerResourceBridge.stringResByName("cmd_palette_slot_rez_prim_shape_opt_cylinder", "Cylinder")
            "prism" -> ViewerResourceBridge.stringResByName("cmd_palette_slot_rez_prim_shape_opt_prism", "Prism")
            "torus" -> ViewerResourceBridge.stringResByName("cmd_palette_slot_rez_prim_shape_opt_torus", "Torus")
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

    internal fun clearCacheForTest() {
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
                context.getString(ViewerResourceBridge.stringResByName("cmd_palette_routine_generic_synonyms", "routine, quick routine, automation")),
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
                    pairs(ViewerResourceBridge.stringResByName("cmd_palette_extract_aliases_weather_clear", "sunny, fair"), "clear") +
                        pairs(ViewerResourceBridge.stringResByName("cmd_palette_extract_aliases_weather_rain", "drizzle, light rain"), "light_rain") +
                        pairs(ViewerResourceBridge.stringResByName("cmd_palette_extract_aliases_weather_storm", "thunder, thunderstorm"), "thunderstorm")
                    ),
            ),
            "sit_or_stand" to mapOf(
                "action" to (
                    pairs(ViewerResourceBridge.stringResByName("cmd_palette_extract_aliases_sit", "seat, chair"), "sit") +
                        pairs(ViewerResourceBridge.stringResByName("cmd_palette_extract_aliases_stand", "unsit, get up"), "stand")
                    ),
            ),
            "control_movement" to mapOf(
                "action" to pairs(ViewerResourceBridge.stringResByName("cmd_palette_extract_aliases_fly_off", "stop flying, land"), "fly_off"),
            ),
            "configure_viewer_settings" to mapOf(
                "privacyShieldEnabled" to pairs(ViewerResourceBridge.stringResByName("cmd_palette_extract_aliases_privacy_off", "disable privacy, hide shield off"), "false"),
            ),
        )

        val tailPrefixes: Map<String, List<String>> = mapOf(
            "teleport_to_slurl" to
                parseCsvSynonyms(context.getString(ViewerResourceBridge.stringResByName("cmd_palette_extract_prefixes_teleport_to_slurl", "teleport to, tp to, go to, teleport, tp"))),
            "wear_or_detach_inventory" to
                parseCsvSynonyms(context.getString(ViewerResourceBridge.stringResByName("cmd_palette_extract_prefixes_wear_or_detach_inventory", "detach item, wear outfit, wear item, take off, detach, remove, wear, outfit"))),
            "get_inventory_summary" to
                parseCsvSynonyms(context.getString(ViewerResourceBridge.stringResByName("cmd_palette_extract_prefixes_get_inventory_summary", "search inventory, find inventory, inventory, find, search"))),
            "search_scene_objects" to
                parseCsvSynonyms(context.getString(ViewerResourceBridge.stringResByName("cmd_palette_extract_prefixes_search_scene_objects", "search objects, find objects, find object, objects, find, search"))),
            "send_local_chat" to
                parseCsvSynonyms(context.getString(ViewerResourceBridge.stringResByName("cmd_palette_extract_prefixes_send_local_chat", "send local chat, local chat, whisper, shout, say, chat"))),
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
