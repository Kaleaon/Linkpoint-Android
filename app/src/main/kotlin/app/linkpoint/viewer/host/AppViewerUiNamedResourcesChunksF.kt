package app.linkpoint.viewer.host

import androidx.annotation.StringRes
import app.linkpoint.viewer.R
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR
import app.linkpoint.viewer.uicomponents.R as ViewerUiComponentsR

/**
 * Named-resource lookup chunk 38: resources referenced from extracted feature
 * modules via `ViewerResourceBridge.stringResByName(...)`. Registering them
 * here keeps the compile-time `R.*` reference lint (`UnusedResources`) and
 * the runtime named lookup in agreement.
 */
@StringRes
internal fun resolveStringResChunk38(name: String): Int = when (name) {
    "group_scheduled_notice_error_attachment_unavailable" -> R.string.group_scheduled_notice_error_attachment_unavailable
    "group_scheduled_notice_error_invalid_attachment" -> R.string.group_scheduled_notice_error_invalid_attachment
    "group_scheduled_notice_error_invalid_group" -> R.string.group_scheduled_notice_error_invalid_group
    "group_scheduled_notice_error_send_failed" -> R.string.group_scheduled_notice_error_send_failed
    "land_watchdog_action_calendar_cd" -> R.string.land_watchdog_action_calendar_cd
    "land_watchdog_action_delete_cd" -> R.string.land_watchdog_action_delete_cd
    "land_watchdog_action_edit_cd" -> R.string.land_watchdog_action_edit_cd
    "land_watchdog_action_teleport_cd" -> R.string.land_watchdog_action_teleport_cd
    "land_watchdog_urgent_badge" -> R.string.land_watchdog_urgent_badge
    "outfits_tag_editor_facet_label" -> R.string.outfits_tag_editor_facet_label
    "outfits_tag_filter_group_cd" -> R.string.outfits_tag_filter_group_cd
    "phototools_scene_preset_notice_applied_with_clamps" -> R.string.phototools_scene_preset_notice_applied_with_clamps
    "phototools_scene_preset_notice_applied_with_clamps_and_skips" -> R.string.phototools_scene_preset_notice_applied_with_clamps_and_skips
    "phototools_scene_preset_skip_constrained_tier" -> R.string.phototools_scene_preset_skip_constrained_tier
    "phototools_scene_preset_skip_gles" -> R.string.phototools_scene_preset_skip_gles
    "phototools_scene_preset_skip_thermal_pre_throttle" -> R.string.phototools_scene_preset_skip_thermal_pre_throttle
    "settings_parcel_admin_hide_owner_cd" -> R.string.settings_parcel_admin_hide_owner_cd
    "settings_parcel_admin_highlight_selected" -> R.string.settings_parcel_admin_highlight_selected
    "settings_parcel_admin_show_group" -> R.string.settings_parcel_admin_show_group
    "settings_parcel_admin_show_others" -> R.string.settings_parcel_admin_show_others
    "settings_parcel_admin_show_owner" -> FeatureWorldToolsR.string.settings_parcel_admin_show_owner
    "settings_parcel_admin_show_owner_cd" -> R.string.settings_parcel_admin_show_owner_cd
    "shell_stargate_sector_armory" -> ViewerUiComponentsR.string.shell_stargate_sector_armory
    "shell_stargate_sector_comms" -> ViewerUiComponentsR.string.shell_stargate_sector_comms
    "shell_stargate_sector_contacts" -> ViewerUiComponentsR.string.shell_stargate_sector_contacts
    "shell_stargate_sector_gate_room" -> ViewerUiComponentsR.string.shell_stargate_sector_gate_room
    "world_cam_reset_pill_flycam" -> R.string.world_cam_reset_pill_flycam
    "world_cam_state_flycam" -> R.string.world_cam_state_flycam
    "world_chat_error_rez_platform_failed" -> R.string.world_chat_error_rez_platform_failed
    "world_chat_error_usage_rezplat" -> R.string.world_chat_error_usage_rezplat
    "world_chat_status_rez_platform" -> R.string.world_chat_status_rez_platform
    "world_inline_gfx_battery_disabled_cd" -> R.string.world_inline_gfx_battery_disabled_cd
    "world_inline_gfx_disabled_cd" -> R.string.world_inline_gfx_disabled_cd
    "world_inline_gfx_policy_capped_cd" -> R.string.world_inline_gfx_policy_capped_cd
    "world_inline_gfx_shadows_disabled_cd" -> R.string.world_inline_gfx_shadows_disabled_cd
    "world_parcel_highlight_banner_clear" -> R.string.world_parcel_highlight_banner_clear
    "world_parcel_highlight_banner_clear_cd" -> R.string.world_parcel_highlight_banner_clear_cd
    "world_parcel_highlight_banner_label_only" -> R.string.world_parcel_highlight_banner_label_only
    "world_script_debug_copy_entry_cd" -> R.string.world_script_debug_copy_entry_cd
    "world_script_debug_copy_entry_unnamed_cd" -> R.string.world_script_debug_copy_entry_unnamed_cd
    "world_script_debug_copy_outbound_cd" -> R.string.world_script_debug_copy_outbound_cd
    "world_script_debug_tag_runtime_error" -> R.string.world_script_debug_tag_runtime_error
    else -> 0
}
