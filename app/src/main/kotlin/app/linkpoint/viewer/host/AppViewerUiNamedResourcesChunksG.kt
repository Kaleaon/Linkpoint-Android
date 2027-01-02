package app.linkpoint.viewer.host

import androidx.annotation.StringRes
import app.linkpoint.viewer.R
import app.linkpoint.feature.buildstudio.R as FeatureBuildStudioR
import app.linkpoint.feature.inventory.R as FeatureInventoryR
import app.linkpoint.feature.settings.R as FeatureSettingsR
import app.linkpoint.feature.social.R as FeatureSocialR
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR
import app.linkpoint.viewer.host.R as ViewerHostR
import app.linkpoint.viewer.uicomponents.R as ViewerUiComponentsR

/**
 * Named-resource lookup chunks 39-41: every remaining static
 * `ViewerResourceBridge.stringResByName(...)` / `viewerStringResource(...)` name in the
 * tree that was absent from chunks 0-38 (plus chunk 41 for floorplan and local-lights
 * names that previously resolved to 0). Decentralization moved these strings out of
 * `:app` into feature/viewer module `res/` catalogs, and with
 * `android.nonTransitiveRClass=true` the app `R` class no longer carries them, so each
 * name resolves against the `R` class of the module that defines it (alias imports,
 * mirroring `AppViewerHostResources`). An absent entry returns 0, which crashes
 * `stringResource(0)` at runtime; never substitute a synthetic fallback ID here.
 */
@StringRes
internal fun resolveStringResChunk39(name: String): Int = when (name) {
    "enum_graphics_settings_tab_lighting" -> FeatureSettingsR.string.enum_graphics_settings_tab_lighting
    "enum_graphics_settings_tab_mesh_avatars" -> FeatureSettingsR.string.enum_graphics_settings_tab_mesh_avatars
    "filament_api_section_title" -> FeatureSettingsR.string.filament_api_section_title
    "frame_rate_cap_summary" -> FeatureSettingsR.string.frame_rate_cap_summary
    "group_notice_attachment_blocked_current_outfit_item" -> R.string.group_notice_attachment_blocked_current_outfit_item
    "group_notice_attachment_blocked_library_item" -> R.string.group_notice_attachment_blocked_library_item
    "group_notice_attachment_blocked_link_item" -> R.string.group_notice_attachment_blocked_link_item
    "group_notice_attachment_blocked_trash_item" -> R.string.group_notice_attachment_blocked_trash_item
    "inventory_share_blocked_rlva" -> ViewerHostR.string.inventory_share_blocked_rlva
    "lsl_bridge_section_title" -> FeatureSettingsR.string.lsl_bridge_section_title
    "offline_dressing_room_zoom_in_cd" -> R.string.offline_dressing_room_zoom_in_cd
    "offline_dressing_room_zoom_out_cd" -> R.string.offline_dressing_room_zoom_out_cd
    "pocket_mode_resume_action" -> FeatureSocialR.string.pocket_mode_resume_action
    "privacy_shield_topbar_recording_locked_snackbar" -> R.string.privacy_shield_topbar_recording_locked_snackbar
    "settings_advanced_rlva_panel_title" -> FeatureSettingsR.string.settings_advanced_rlva_panel_title
    "settings_compact_density_summary_off" -> FeatureSettingsR.string.settings_compact_density_summary_off
    "settings_compact_density_summary_on" -> FeatureSettingsR.string.settings_compact_density_summary_on
    "settings_compact_density_title" -> FeatureSettingsR.string.settings_compact_density_title
    "settings_controls_panel_title" -> FeatureSettingsR.string.settings_controls_panel_title
    "settings_controls_subtitle_gamepad" -> FeatureSettingsR.string.settings_controls_subtitle_gamepad
    "settings_controls_subtitle_haptics_active" -> FeatureSettingsR.string.settings_controls_subtitle_haptics_active
    "settings_controls_subtitle_haptics_off" -> FeatureSettingsR.string.settings_controls_subtitle_haptics_off
    "settings_desktop_floaters_summary_off" -> FeatureSettingsR.string.settings_desktop_floaters_summary_off
    "settings_desktop_floaters_summary_on" -> FeatureSettingsR.string.settings_desktop_floaters_summary_on
    "settings_desktop_floaters_title" -> FeatureSettingsR.string.settings_desktop_floaters_title
    "settings_display_accessibility_panel_title" -> FeatureSettingsR.string.settings_display_accessibility_panel_title
    "settings_enable_rlva_title" -> FeatureSettingsR.string.settings_enable_rlva_title
    "settings_graphics_adaptive_exposure_title" -> FeatureSettingsR.string.settings_graphics_adaptive_exposure_title
    "settings_graphics_atmospheric_sky" -> FeatureSettingsR.string.settings_graphics_atmospheric_sky
    "settings_graphics_avatar_differs_from_tier" -> FeatureSettingsR.string.settings_graphics_avatar_differs_from_tier
    "settings_graphics_avatar_physics_label" -> FeatureSettingsR.string.settings_graphics_avatar_physics_label
    "settings_graphics_avatar_physics_summary" -> FeatureSettingsR.string.settings_graphics_avatar_physics_summary
    "settings_graphics_avatar_physics_summary_off" -> FeatureSettingsR.string.settings_graphics_avatar_physics_summary_off
    "settings_graphics_avatar_physics_summary_scaled" -> FeatureSettingsR.string.settings_graphics_avatar_physics_summary_scaled
    "settings_graphics_avatar_silhouette_fresnel_summary" -> FeatureSettingsR.string.settings_graphics_avatar_silhouette_fresnel_summary
    "settings_graphics_avatar_silhouette_fresnel_title" -> FeatureSettingsR.string.settings_graphics_avatar_silhouette_fresnel_title
    "settings_graphics_avatar_silhouette_off_summary" -> FeatureSettingsR.string.settings_graphics_avatar_silhouette_off_summary
    "settings_graphics_avatar_silhouette_off_title" -> FeatureSettingsR.string.settings_graphics_avatar_silhouette_off_title
    "settings_graphics_avatar_silhouette_simple_summary" -> FeatureSettingsR.string.settings_graphics_avatar_silhouette_simple_summary
    "settings_graphics_avatar_silhouette_simple_title" -> FeatureSettingsR.string.settings_graphics_avatar_silhouette_simple_title
    "settings_graphics_avatar_silhouette_title" -> FeatureSettingsR.string.settings_graphics_avatar_silhouette_title
    "settings_graphics_battery_saver_summary_active" -> FeatureSettingsR.string.settings_graphics_battery_saver_summary_active
    "settings_graphics_battery_saver_summary_off" -> FeatureSettingsR.string.settings_graphics_battery_saver_summary_off
    "settings_graphics_bloom_strength_label" -> FeatureSettingsR.string.settings_graphics_bloom_strength_label
    "settings_graphics_delete_preset_cd" -> FeatureSettingsR.string.settings_graphics_delete_preset_cd
    "settings_graphics_draw_distance_summary" -> FeatureSettingsR.string.settings_graphics_draw_distance_summary
    "settings_graphics_dynamic_res_scaling" -> FeatureSettingsR.string.settings_graphics_dynamic_res_scaling
    "settings_graphics_fog_density_label" -> FeatureSettingsR.string.settings_graphics_fog_density_label
    "settings_graphics_fog_density_summary" -> FeatureSettingsR.string.settings_graphics_fog_density_summary
    "settings_graphics_game_mode_custom" -> FeatureSettingsR.string.settings_graphics_game_mode_custom
    "settings_graphics_game_mode_performance" -> FeatureSettingsR.string.settings_graphics_game_mode_performance
    "settings_graphics_god_rays" -> FeatureSettingsR.string.settings_graphics_god_rays
    "settings_graphics_god_rays_intensity_label" -> FeatureSettingsR.string.settings_graphics_god_rays_intensity_label
    "settings_graphics_hw_bone_skinning" -> FeatureSettingsR.string.settings_graphics_hw_bone_skinning
    "settings_graphics_hw_bone_skinning_summary_active" -> FeatureSettingsR.string.settings_graphics_hw_bone_skinning_summary_active
    "settings_graphics_hw_bone_skinning_summary_off" -> FeatureSettingsR.string.settings_graphics_hw_bone_skinning_summary_off
    "settings_graphics_imu_head_tracking" -> FeatureSettingsR.string.settings_graphics_imu_head_tracking
    "settings_graphics_imu_head_tracking_summary_available" -> FeatureSettingsR.string.settings_graphics_imu_head_tracking_summary_available
    "settings_graphics_imu_head_tracking_summary_unavailable" -> FeatureSettingsR.string.settings_graphics_imu_head_tracking_summary_unavailable
    "settings_graphics_ipd_label" -> FeatureSettingsR.string.settings_graphics_ipd_label
    "settings_graphics_keep_world_bg" -> FeatureSettingsR.string.settings_graphics_keep_world_bg
    "settings_graphics_keep_world_bg_summary_active" -> FeatureSettingsR.string.settings_graphics_keep_world_bg_summary_active
    "settings_graphics_keep_world_bg_summary_off" -> FeatureSettingsR.string.settings_graphics_keep_world_bg_summary_off
    "settings_graphics_lod_factor_label" -> FeatureSettingsR.string.settings_graphics_lod_factor_label
    "settings_graphics_lod_factor_summary" -> FeatureSettingsR.string.settings_graphics_lod_factor_summary
    "settings_graphics_max_arc_label" -> FeatureSettingsR.string.settings_graphics_max_arc_label
    "settings_graphics_max_arc_summary" -> FeatureSettingsR.string.settings_graphics_max_arc_summary
    "settings_graphics_max_objects_label" -> FeatureSettingsR.string.settings_graphics_max_objects_label
    "settings_graphics_max_objects_summary" -> FeatureSettingsR.string.settings_graphics_max_objects_summary
    "settings_graphics_max_texture_res_title" -> FeatureSettingsR.string.settings_graphics_max_texture_res_title
    "settings_graphics_openxr_stereo" -> FeatureSettingsR.string.settings_graphics_openxr_stereo
    "settings_graphics_openxr_stereo_summary_active" -> FeatureSettingsR.string.settings_graphics_openxr_stereo_summary_active
    "settings_graphics_openxr_stereo_summary_battery_saver" -> FeatureSettingsR.string.settings_graphics_openxr_stereo_summary_battery_saver
    "settings_graphics_openxr_stereo_summary_constrained" -> FeatureSettingsR.string.settings_graphics_openxr_stereo_summary_constrained
    "settings_graphics_openxr_stereo_summary_governor_conserve" -> FeatureSettingsR.string.settings_graphics_openxr_stereo_summary_governor_conserve
    "settings_graphics_openxr_stereo_summary_off" -> FeatureSettingsR.string.settings_graphics_openxr_stereo_summary_off
    "settings_graphics_openxr_stereo_summary_thermal" -> FeatureSettingsR.string.settings_graphics_openxr_stereo_summary_thermal
    "settings_graphics_pbr_materials_title" -> FeatureSettingsR.string.settings_graphics_pbr_materials_title
    "settings_graphics_predictive_preload" -> FeatureSettingsR.string.settings_graphics_predictive_preload
    "settings_graphics_predictive_preload_summary_active" -> FeatureSettingsR.string.settings_graphics_predictive_preload_summary_active
    "settings_graphics_predictive_preload_summary_battery_saver" -> FeatureSettingsR.string.settings_graphics_predictive_preload_summary_battery_saver
    "settings_graphics_predictive_preload_summary_constrained" -> FeatureSettingsR.string.settings_graphics_predictive_preload_summary_constrained
    "settings_graphics_predictive_preload_summary_governor_conserve" -> FeatureSettingsR.string.settings_graphics_predictive_preload_summary_governor_conserve
    "settings_graphics_predictive_preload_summary_off" -> FeatureSettingsR.string.settings_graphics_predictive_preload_summary_off
    "settings_graphics_predictive_preload_summary_thermal" -> FeatureSettingsR.string.settings_graphics_predictive_preload_summary_thermal
    "settings_graphics_preserve_avatar_summary_off" -> FeatureSettingsR.string.settings_graphics_preserve_avatar_summary_off
    "settings_graphics_preserve_avatar_summary_on" -> FeatureSettingsR.string.settings_graphics_preserve_avatar_summary_on
    "settings_graphics_preserve_avatar_title" -> FeatureSettingsR.string.settings_graphics_preserve_avatar_title
    "settings_graphics_progressive_avatar_summary" -> FeatureSettingsR.string.settings_graphics_progressive_avatar_summary
    "settings_graphics_progressive_avatar_title" -> FeatureSettingsR.string.settings_graphics_progressive_avatar_title
    "settings_graphics_progressive_draw_distance_interval_label" -> FeatureSettingsR.string.settings_graphics_progressive_draw_distance_interval_label
    "settings_graphics_progressive_draw_distance_interval_summary" -> FeatureSettingsR.string.settings_graphics_progressive_draw_distance_interval_summary
    "settings_graphics_progressive_draw_distance_interval_value" -> FeatureSettingsR.string.settings_graphics_progressive_draw_distance_interval_value
    "settings_graphics_progressive_draw_distance_summary" -> FeatureSettingsR.string.settings_graphics_progressive_draw_distance_summary
    "settings_graphics_progressive_draw_distance_title" -> FeatureSettingsR.string.settings_graphics_progressive_draw_distance_title
    "settings_graphics_section_aurora_shaders" -> FeatureSettingsR.string.settings_graphics_section_aurora_shaders
    "settings_graphics_section_quality_speed" -> FeatureSettingsR.string.settings_graphics_section_quality_speed
    else -> 0
}

@StringRes
internal fun resolveStringResChunk40(name: String): Int = when (name) {
    "settings_graphics_section_render_engine" -> FeatureSettingsR.string.settings_graphics_section_render_engine
    "settings_graphics_section_saved_presets" -> FeatureSettingsR.string.settings_graphics_section_saved_presets
    "settings_graphics_section_vsync" -> FeatureSettingsR.string.settings_graphics_section_vsync
    "settings_graphics_settings_detected_tier" -> FeatureSettingsR.string.settings_graphics_settings_detected_tier
    "settings_graphics_settings_live_target" -> FeatureSettingsR.string.settings_graphics_settings_live_target
    "settings_graphics_settings_preset_name_e_g_clubbing" -> FeatureSettingsR.string.settings_graphics_settings_preset_name_e_g_clubbing
    "settings_graphics_settings_save" -> FeatureSettingsR.string.settings_graphics_settings_save
    "settings_graphics_settings_save_custom_graphics_profiles_e" -> FeatureSettingsR.string.settings_graphics_settings_save_custom_graphics_profiles_e
    "settings_graphics_settings_save_graphics_preset" -> FeatureSettingsR.string.settings_graphics_settings_save_graphics_preset
    "settings_graphics_settings_store_your_current_draw_distance" -> FeatureSettingsR.string.settings_graphics_settings_store_your_current_draw_distance
    "settings_graphics_settings_switch_between_filament_pbr_and" -> FeatureSettingsR.string.settings_graphics_settings_switch_between_filament_pbr_and
    "settings_graphics_sky_aurora" -> FeatureSettingsR.string.settings_graphics_sky_aurora
    "settings_graphics_sky_aurora_intensity_label" -> FeatureSettingsR.string.settings_graphics_sky_aurora_intensity_label
    "settings_graphics_ssao_title" -> FeatureSettingsR.string.settings_graphics_ssao_title
    "settings_graphics_ssr_title" -> FeatureSettingsR.string.settings_graphics_ssr_title
    "settings_graphics_vram_budget_label" -> FeatureSettingsR.string.settings_graphics_vram_budget_label
    "settings_graphics_vram_budget_summary" -> FeatureSettingsR.string.settings_graphics_vram_budget_summary
    "settings_language_change_action" -> FeatureSettingsR.string.settings_language_change_action
    "settings_language_share_with_objects_summary" -> FeatureSettingsR.string.settings_language_share_with_objects_summary
    "settings_language_share_with_objects_title" -> FeatureSettingsR.string.settings_language_share_with_objects_title
    "settings_language_system_default_summary" -> FeatureSettingsR.string.settings_language_system_default_summary
    "settings_language_title" -> FeatureSettingsR.string.settings_language_title
    "settings_large_type_summary_off" -> FeatureSettingsR.string.settings_large_type_summary_off
    "settings_large_type_summary_on" -> FeatureSettingsR.string.settings_large_type_summary_on
    "settings_large_type_title" -> FeatureSettingsR.string.settings_large_type_title
    "settings_lovense_connected_no_toys" -> FeatureSettingsR.string.settings_lovense_connected_no_toys
    "settings_lovense_discover_toys" -> FeatureSettingsR.string.settings_lovense_discover_toys
    "settings_lovense_discovered_toys_header" -> FeatureSettingsR.string.settings_lovense_discovered_toys_header
    "settings_lovense_discovering" -> FeatureSettingsR.string.settings_lovense_discovering
    "settings_lovense_discovery_error" -> FeatureSettingsR.string.settings_lovense_discovery_error
    "settings_lovense_discovery_failed" -> FeatureSettingsR.string.settings_lovense_discovery_failed
    "settings_lovense_enable_summary_off" -> FeatureSettingsR.string.settings_lovense_enable_summary_off
    "settings_lovense_enable_summary_on" -> FeatureSettingsR.string.settings_lovense_enable_summary_on
    "settings_lovense_enable_title" -> FeatureSettingsR.string.settings_lovense_enable_title
    "settings_lovense_endpoint_host_invalid" -> FeatureSettingsR.string.settings_lovense_endpoint_host_invalid
    "settings_lovense_endpoint_saved" -> FeatureSettingsR.string.settings_lovense_endpoint_saved
    "settings_lovense_hide_control_sheet" -> FeatureSettingsR.string.settings_lovense_hide_control_sheet
    "settings_lovense_host_label" -> FeatureSettingsR.string.settings_lovense_host_label
    "settings_lovense_http_port_label" -> FeatureSettingsR.string.settings_lovense_http_port_label
    "settings_lovense_https_port_label" -> FeatureSettingsR.string.settings_lovense_https_port_label
    "settings_lovense_https_summary" -> FeatureSettingsR.string.settings_lovense_https_summary
    "settings_lovense_https_title" -> FeatureSettingsR.string.settings_lovense_https_title
    "settings_lovense_intensity_cap_label" -> FeatureSettingsR.string.settings_lovense_intensity_cap_label
    "settings_lovense_intensity_cap_summary" -> FeatureSettingsR.string.settings_lovense_intensity_cap_summary
    "settings_lovense_open_control_sheet" -> FeatureSettingsR.string.settings_lovense_open_control_sheet
    "settings_lovense_panel_title" -> FeatureSettingsR.string.settings_lovense_panel_title
    "settings_lovense_pulse_error" -> FeatureSettingsR.string.settings_lovense_pulse_error
    "settings_lovense_save_endpoint" -> FeatureSettingsR.string.settings_lovense_save_endpoint
    "settings_lovense_sending_pulse" -> FeatureSettingsR.string.settings_lovense_sending_pulse
    "settings_lovense_test_pulse" -> FeatureSettingsR.string.settings_lovense_test_pulse
    "settings_lovense_test_pulse_failed" -> FeatureSettingsR.string.settings_lovense_test_pulse_failed
    "settings_lovense_test_pulse_sent" -> FeatureSettingsR.string.settings_lovense_test_pulse_sent
    "settings_lovense_toy_item" -> FeatureSettingsR.string.settings_lovense_toy_item
    "settings_lovense_trusted_owners_header" -> FeatureSettingsR.string.settings_lovense_trusted_owners_header
    "settings_lovense_unreachable" -> FeatureSettingsR.string.settings_lovense_unreachable
    "settings_parcel_admin_show_owner" -> FeatureWorldToolsR.string.settings_parcel_admin_show_owner
    "settings_reduce_motion_disabled_summary" -> FeatureSettingsR.string.settings_reduce_motion_disabled_summary
    "settings_reduce_motion_enabled_summary" -> FeatureSettingsR.string.settings_reduce_motion_enabled_summary
    "settings_rlva_disabled_summary" -> FeatureSettingsR.string.settings_rlva_disabled_summary
    "settings_rlva_hide_safety_hub" -> FeatureSettingsR.string.settings_rlva_hide_safety_hub
    "settings_rlva_mode_allow_all_desc" -> FeatureSettingsR.string.settings_rlva_mode_allow_all_desc
    "settings_rlva_mode_owner_only_desc" -> FeatureSettingsR.string.settings_rlva_mode_owner_only_desc
    "settings_rlva_mode_trusted_owners_desc" -> FeatureSettingsR.string.settings_rlva_mode_trusted_owners_desc
    "settings_rlva_owner_verification_title" -> FeatureSettingsR.string.settings_rlva_owner_verification_title
    "settings_rlva_remove_trusted_owner_cd" -> FeatureSettingsR.string.settings_rlva_remove_trusted_owner_cd
    "settings_rlva_trusted_owner_empty" -> FeatureSettingsR.string.settings_rlva_trusted_owner_empty
    "settings_rlva_trusted_owner_invalid" -> FeatureSettingsR.string.settings_rlva_trusted_owner_invalid
    "settings_rlva_trusted_owner_uuid_label" -> FeatureSettingsR.string.settings_rlva_trusted_owner_uuid_label
    "settings_rlva_trusted_owners_header" -> FeatureSettingsR.string.settings_rlva_trusted_owners_header
    "settings_tactile_haptic_feedback" -> FeatureSettingsR.string.settings_tactile_haptic_feedback
    "settings_tactile_haptics_disabled_summary" -> FeatureSettingsR.string.settings_tactile_haptics_disabled_summary
    "settings_tactile_haptics_enabled_summary" -> FeatureSettingsR.string.settings_tactile_haptics_enabled_summary
    "settings_world_haptics_summary_off" -> FeatureSettingsR.string.settings_world_haptics_summary_off
    "settings_world_haptics_summary_on" -> FeatureSettingsR.string.settings_world_haptics_summary_on
    "settings_world_haptics_title" -> FeatureSettingsR.string.settings_world_haptics_title
    "shell_more_controller_l_stick_move_r" -> FeatureSettingsR.string.shell_more_controller_l_stick_move_r
    "shell_more_visual_game_controller_key_mapping" -> FeatureSettingsR.string.shell_more_visual_game_controller_key_mapping
    "shell_root_account_menu" -> R.string.shell_root_account_menu
    "shell_stargate_sector_armory" -> ViewerUiComponentsR.string.shell_stargate_sector_armory
    "shell_stargate_sector_comms" -> ViewerUiComponentsR.string.shell_stargate_sector_comms
    "shell_stargate_sector_contacts" -> ViewerUiComponentsR.string.shell_stargate_sector_contacts
    "shell_stargate_sector_gate_room" -> ViewerUiComponentsR.string.shell_stargate_sector_gate_room
    "social_display_name_format_display_and_username" -> FeatureSettingsR.string.social_display_name_format_display_and_username
    "social_display_name_format_display_only" -> FeatureSettingsR.string.social_display_name_format_display_only
    "social_display_name_format_legacy_only" -> FeatureSettingsR.string.social_display_name_format_legacy_only
    "social_display_name_format_title" -> FeatureSettingsR.string.social_display_name_format_title
    "social_recent_time_days_ago" -> ViewerUiComponentsR.string.social_recent_time_days_ago
    "social_recent_time_hours_ago" -> ViewerUiComponentsR.string.social_recent_time_hours_ago
    "social_recent_time_just_now" -> ViewerUiComponentsR.string.social_recent_time_just_now
    "social_recent_time_minutes_ago" -> ViewerUiComponentsR.string.social_recent_time_minutes_ago
    "try_on_notice_crowd_diet_active" -> FeatureInventoryR.string.try_on_notice_crowd_diet_active
    "world_build_rez_studio_plan_warning_retry_reconcile" -> FeatureBuildStudioR.string.world_build_rez_studio_plan_warning_retry_reconcile
    "world_build_studio_notecard_load_failed" -> FeatureBuildStudioR.string.world_build_studio_notecard_load_failed
    "world_build_studio_notecard_object_id_unavailable" -> FeatureBuildStudioR.string.world_build_studio_notecard_object_id_unavailable
    else -> 0
}

@StringRes
internal fun resolveStringResChunk41(name: String): Int = when (name) {
    "offline_build_outbox_conflict_overwrite" -> FeatureBuildStudioR.string.offline_build_outbox_conflict_overwrite
    "offline_build_outbox_conflict_pause" -> FeatureBuildStudioR.string.offline_build_outbox_conflict_pause
    "offline_build_outbox_conflict_skip" -> FeatureBuildStudioR.string.offline_build_outbox_conflict_skip
    "settings_graphics_local_attached_lights_synced" -> R.string.settings_graphics_local_attached_lights_synced
    "settings_graphics_local_attached_lights_title" -> R.string.settings_graphics_local_attached_lights_title
    "settings_graphics_max_local_lights_auto" -> FeatureWorldToolsR.string.settings_graphics_max_local_lights_auto
    "settings_graphics_max_local_lights_label" -> FeatureWorldToolsR.string.settings_graphics_max_local_lights_label
    "settings_graphics_max_local_lights_off" -> FeatureWorldToolsR.string.settings_graphics_max_local_lights_off
    "settings_graphics_max_local_lights_summary" -> FeatureWorldToolsR.string.settings_graphics_max_local_lights_summary
    "settings_graphics_render_attached_lights_summary" -> FeatureWorldToolsR.string.settings_graphics_render_attached_lights_summary
    "settings_graphics_render_attached_lights_title" -> FeatureWorldToolsR.string.settings_graphics_render_attached_lights_title
    "social_voice_status_connected" -> FeatureSettingsR.string.social_voice_status_connected
    "social_voice_status_connecting" -> R.string.social_voice_status_connecting
    "social_voice_status_idle" -> FeatureSettingsR.string.social_voice_status_idle
    "social_voice_title" -> R.string.social_voice_title
    "system_dialog_offer_accept" -> R.string.system_dialog_offer_accept
    "world_build_floorplan_auto_partition" -> FeatureBuildStudioR.string.world_build_floorplan_auto_partition
    "world_build_floorplan_budget_summary" -> FeatureBuildStudioR.string.world_build_floorplan_budget_summary
    "world_build_floorplan_canvas_cd" -> FeatureBuildStudioR.string.world_build_floorplan_canvas_cd
    "world_build_floorplan_ceiling_slab" -> FeatureBuildStudioR.string.world_build_floorplan_ceiling_slab
    "world_build_floorplan_clear" -> FeatureBuildStudioR.string.world_build_floorplan_clear
    "world_build_floorplan_dimensions_summary" -> FeatureBuildStudioR.string.world_build_floorplan_dimensions_summary
    "world_build_floorplan_editor_chip" -> FeatureBuildStudioR.string.world_build_floorplan_editor_chip
    "world_build_floorplan_export_failed" -> FeatureBuildStudioR.string.world_build_floorplan_export_failed
    "world_build_floorplan_export_pfs" -> FeatureBuildStudioR.string.world_build_floorplan_export_pfs
    "world_build_floorplan_floor_slab" -> FeatureBuildStudioR.string.world_build_floorplan_floor_slab
    "world_build_floorplan_grid_badge" -> FeatureBuildStudioR.string.world_build_floorplan_grid_badge
    "world_build_floorplan_insert_scene" -> FeatureBuildStudioR.string.world_build_floorplan_insert_scene
    "world_build_floorplan_new_chain" -> FeatureBuildStudioR.string.world_build_floorplan_new_chain
    "world_build_floorplan_preflight_anchor_unavailable" -> FeatureBuildStudioR.string.world_build_floorplan_preflight_anchor_unavailable
    "world_build_floorplan_preflight_empty" -> FeatureBuildStudioR.string.world_build_floorplan_preflight_empty
    "world_build_floorplan_preflight_linkset_span_exceeded" -> FeatureBuildStudioR.string.world_build_floorplan_preflight_linkset_span_exceeded
    "world_build_floorplan_preflight_not_connected" -> FeatureBuildStudioR.string.world_build_floorplan_preflight_not_connected
    "world_build_floorplan_preflight_over_budget" -> FeatureBuildStudioR.string.world_build_floorplan_preflight_over_budget
    "world_build_floorplan_preflight_parcel_create_denied" -> FeatureBuildStudioR.string.world_build_floorplan_preflight_parcel_create_denied
    "world_build_floorplan_preflight_parcel_unavailable" -> FeatureBuildStudioR.string.world_build_floorplan_preflight_parcel_unavailable
    "world_build_floorplan_preflight_ready" -> FeatureBuildStudioR.string.world_build_floorplan_preflight_ready
    "world_build_floorplan_preflight_rlva_rez_restricted" -> FeatureBuildStudioR.string.world_build_floorplan_preflight_rlva_rez_restricted
    "world_build_floorplan_preset_room" -> FeatureBuildStudioR.string.world_build_floorplan_preset_room
    "world_build_floorplan_queue_outbox" -> FeatureBuildStudioR.string.world_build_floorplan_queue_outbox
    "world_build_floorplan_redo" -> FeatureBuildStudioR.string.world_build_floorplan_redo
    "world_build_floorplan_reset_view" -> FeatureBuildStudioR.string.world_build_floorplan_reset_view
    "world_build_floorplan_rez_plan" -> FeatureBuildStudioR.string.world_build_floorplan_rez_plan
    "world_build_floorplan_rlva_blocked" -> FeatureBuildStudioR.string.world_build_floorplan_rlva_blocked
    "world_build_floorplan_subtitle" -> FeatureBuildStudioR.string.world_build_floorplan_subtitle
    "world_build_floorplan_title" -> FeatureBuildStudioR.string.world_build_floorplan_title
    "world_build_floorplan_tool_door" -> FeatureBuildStudioR.string.world_build_floorplan_tool_door
    "world_build_floorplan_tool_erase" -> FeatureBuildStudioR.string.world_build_floorplan_tool_erase
    "world_build_floorplan_tool_pan" -> FeatureBuildStudioR.string.world_build_floorplan_tool_pan
    "world_build_floorplan_tool_wall" -> FeatureBuildStudioR.string.world_build_floorplan_tool_wall
    "world_build_floorplan_tool_window" -> FeatureBuildStudioR.string.world_build_floorplan_tool_window
    "world_build_floorplan_undo" -> FeatureBuildStudioR.string.world_build_floorplan_undo
    "world_build_floorplan_wall_height" -> FeatureBuildStudioR.string.world_build_floorplan_wall_height
    "world_build_floorplan_wall_thickness" -> FeatureBuildStudioR.string.world_build_floorplan_wall_thickness
    else -> 0
}

@StringRes
internal fun resolveStringResChunk42(name: String): Int = when (name) {
    "guest_handoff_privacy_shield_locked_snackbar" -> R.string.guest_handoff_privacy_shield_locked_snackbar
    "guest_handoff_topbar_pill_cd" -> R.string.guest_handoff_topbar_pill_cd
    "guest_handoff_topbar_pill_label" -> R.string.guest_handoff_topbar_pill_label
    "guest_handoff_topbar_state_locked" -> R.string.guest_handoff_topbar_state_locked
    "guest_handoff_topbar_unlock_action" -> R.string.guest_handoff_topbar_unlock_action
    "guest_handoff_unavailable_notice" -> R.string.guest_handoff_unavailable_notice
    "guest_handoff_unlock_cancelled" -> R.string.guest_handoff_unlock_cancelled
    "guest_handoff_unlock_failed" -> R.string.guest_handoff_unlock_failed
    "guest_handoff_unlock_prompt_subtitle" -> R.string.guest_handoff_unlock_prompt_subtitle
    "guest_handoff_unlock_prompt_title" -> R.string.guest_handoff_unlock_prompt_title
    "notif_payload_body_experience_perm_default" -> R.string.notif_payload_body_experience_perm_default
    "notif_payload_body_missed_group_voice_call" -> R.string.notif_payload_body_missed_group_voice_call
    "notif_payload_body_missed_voice_call_from" -> R.string.notif_payload_body_missed_voice_call_from
    "notif_payload_body_offer_calling_card_default" -> R.string.notif_payload_body_offer_calling_card_default
    "notif_payload_body_offer_friend_default" -> R.string.notif_payload_body_offer_friend_default
    "notif_payload_body_offer_invited_by" -> R.string.notif_payload_body_offer_invited_by
    "notif_payload_body_offer_invited_by_fee" -> R.string.notif_payload_body_offer_invited_by_fee
    "notif_payload_body_offer_invited_by_message" -> R.string.notif_payload_body_offer_invited_by_message
    "notif_payload_body_offer_lure_default" -> R.string.notif_payload_body_offer_lure_default
    "notif_payload_body_offer_teleport_request_default" -> R.string.notif_payload_body_offer_teleport_request_default
    "notif_payload_body_region_restart_countdown" -> R.string.notif_payload_body_region_restart_countdown
    "notif_payload_body_region_restart_generic" -> R.string.notif_payload_body_region_restart_generic
    "notif_payload_body_region_restart_named" -> R.string.notif_payload_body_region_restart_named
    "notif_payload_body_region_restart_named_countdown" -> R.string.notif_payload_body_region_restart_named_countdown
    "notif_payload_body_script_dialog_default" -> R.string.notif_payload_body_script_dialog_default
    "notif_payload_body_script_perm_debit" -> R.string.notif_payload_body_script_perm_debit
    "notif_payload_body_script_perm_elevated" -> R.string.notif_payload_body_script_perm_elevated
    "notif_payload_body_script_perm_requests" -> R.string.notif_payload_body_script_perm_requests
    "notif_payload_fallback_conference" -> R.string.notif_payload_fallback_conference
    "notif_payload_fallback_scripted_object" -> R.string.notif_payload_fallback_scripted_object
    "notif_payload_fallback_unknown" -> R.string.notif_payload_fallback_unknown
    "notif_payload_subtitle_group_notice_from" -> R.string.notif_payload_subtitle_group_notice_from
    "notif_payload_subtitle_group_notice_group_from" -> R.string.notif_payload_subtitle_group_notice_group_from
    "notif_payload_subtitle_missed_group_voice_call" -> R.string.notif_payload_subtitle_missed_group_voice_call
    "notif_payload_subtitle_missed_group_voice_call_caller" -> R.string.notif_payload_subtitle_missed_group_voice_call_caller
    "notif_payload_subtitle_missed_voice_call" -> R.string.notif_payload_subtitle_missed_voice_call
    "notif_payload_subtitle_object_by_owner" -> R.string.notif_payload_subtitle_object_by_owner
    "notif_payload_subtitle_object_owner" -> R.string.notif_payload_subtitle_object_owner
    "notif_payload_subtitle_owner" -> R.string.notif_payload_subtitle_owner
    "notif_payload_subtitle_owner_object" -> R.string.notif_payload_subtitle_owner_object
    "notif_payload_title_group_notice" -> R.string.notif_payload_title_group_notice
    "notif_payload_title_object_alert" -> R.string.notif_payload_title_object_alert
    "notif_payload_title_offer_calling_card" -> R.string.notif_payload_title_offer_calling_card
    "notif_payload_title_offer_conference_invitation" -> R.string.notif_payload_title_offer_conference_invitation
    "notif_payload_title_offer_friend" -> R.string.notif_payload_title_offer_friend
    "notif_payload_title_offer_group_invitation" -> R.string.notif_payload_title_offer_group_invitation
    "notif_payload_title_offer_inventory" -> R.string.notif_payload_title_offer_inventory
    "notif_payload_title_offer_lure" -> R.string.notif_payload_title_offer_lure
    "notif_payload_title_offer_object_inventory" -> R.string.notif_payload_title_offer_object_inventory
    "notif_payload_title_offer_teleport_request" -> R.string.notif_payload_title_offer_teleport_request
    "notif_payload_title_script_dialog" -> R.string.notif_payload_title_script_dialog
    "notif_payload_title_script_perm_debit" -> R.string.notif_payload_title_script_perm_debit
    "notif_payload_title_script_perm_elevated" -> R.string.notif_payload_title_script_perm_elevated
    "notif_payload_title_script_perm_standard" -> R.string.notif_payload_title_script_perm_standard
    "notif_payload_title_simulator_alert" -> R.string.notif_payload_title_simulator_alert
    "notif_payload_title_voice_call" -> R.string.notif_payload_title_voice_call
    "notif_payload_title_web_link" -> R.string.notif_payload_title_web_link
    "notif_resolution_accepted" -> R.string.notif_resolution_accepted
    "notif_resolution_allowed" -> R.string.notif_resolution_allowed
    "notif_resolution_blocked" -> R.string.notif_resolution_blocked
    "notif_resolution_closed" -> R.string.notif_resolution_closed
    "notif_resolution_declined" -> R.string.notif_resolution_declined
    "notif_resolution_denied" -> R.string.notif_resolution_denied
    "notif_resolution_dialog_replied" -> R.string.notif_resolution_dialog_replied
    "notif_resolution_dialog_selected" -> R.string.notif_resolution_dialog_selected
    "notif_resolution_dismissed" -> R.string.notif_resolution_dismissed
    "notif_resolution_expired_left_region" -> R.string.notif_resolution_expired_left_region
    "notif_resolution_expired_logged_out" -> R.string.notif_resolution_expired_logged_out
    "notif_resolution_expired_previous_session" -> R.string.notif_resolution_expired_previous_session
    "notif_resolution_expired_superseded_dialog" -> R.string.notif_resolution_expired_superseded_dialog
    "notif_resolution_forgot" -> R.string.notif_resolution_forgot
    "notif_resolution_granted" -> R.string.notif_resolution_granted
    "notif_resolution_ignored" -> R.string.notif_resolution_ignored
    "notif_resolution_joined" -> R.string.notif_resolution_joined
    "notif_resolution_left_restarting_region" -> R.string.notif_resolution_left_restarting_region
    "notif_resolution_opened" -> R.string.notif_resolution_opened
    "notif_resolution_restart_cancelled" -> R.string.notif_resolution_restart_cancelled
    "notif_resolution_restart_superseded" -> R.string.notif_resolution_restart_superseded
    "notif_resolution_saved_to_inventory" -> R.string.notif_resolution_saved_to_inventory
    "notif_resolution_session_disconnected" -> R.string.notif_resolution_session_disconnected
    "pocket_mode_quick_prefs_title" -> R.string.pocket_mode_quick_prefs_title
    "pocket_mode_resume_3d_world" -> FeatureSocialR.string.pocket_mode_resume_3d_world
    "pocket_mode_topbar_pill_cd" -> FeatureSocialR.string.pocket_mode_topbar_pill_cd
    "pocket_mode_topbar_pill_label" -> FeatureSocialR.string.pocket_mode_topbar_pill_label
    "pocket_mode_topbar_state_active" -> FeatureSocialR.string.pocket_mode_topbar_state_active
    "privacy_shield_topbar_pill_cd" -> FeatureWorldToolsR.string.privacy_shield_topbar_pill_cd
    "privacy_shield_topbar_recording_action" -> FeatureWorldToolsR.string.privacy_shield_topbar_recording_action
    "privacy_shield_topbar_turn_off_action" -> FeatureWorldToolsR.string.privacy_shield_topbar_turn_off_action
    "radar_alert_young_avatar_custom_days" -> FeatureSocialR.string.radar_alert_young_avatar_custom_days
    "radar_alert_young_avatar_days_short" -> FeatureSocialR.string.radar_alert_young_avatar_days_short
    "radar_alert_young_avatar_decrease_cd" -> FeatureSocialR.string.radar_alert_young_avatar_decrease_cd
    "radar_alert_young_avatar_desc" -> FeatureSocialR.string.radar_alert_young_avatar_desc
    "radar_alert_young_avatar_increase_cd" -> FeatureSocialR.string.radar_alert_young_avatar_increase_cd
    "radar_alert_young_avatar_threshold_label" -> FeatureSocialR.string.radar_alert_young_avatar_threshold_label
    "radar_alert_young_avatar_title" -> FeatureSocialR.string.radar_alert_young_avatar_title
    "service_action_mute_audio" -> R.string.service_action_mute_audio
    "service_action_unmute_audio" -> R.string.service_action_unmute_audio
    else -> 0
}
