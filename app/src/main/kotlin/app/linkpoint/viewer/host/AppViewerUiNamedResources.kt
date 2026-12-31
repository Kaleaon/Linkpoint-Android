package app.linkpoint.viewer.host

import androidx.annotation.DrawableRes
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import app.linkpoint.viewer.R
import app.linkpoint.feature.buildstudio.R as BuildStudioR
import app.linkpoint.feature.settings.R as SettingsR
import app.linkpoint.feature.social.R as SocialR
import app.linkpoint.feature.worldtools.R as WorldToolsR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

/**
 * Chunked compile-time `R.*` lookup table for extracted Compose UI library modules
 * (`:viewer-ui-components`, `:feature-build-studio`, `:feature-settings`).
 * Avoids `Resources.getIdentifier()` (forbidden by Android Lint `DiscouragedApi`) and keeps
 * each `when` helper well under JVM method bytecode limits.
 */
internal object AppViewerUiNamedResources {
    @StringRes
    fun resolveStringRes(name: String): Int {
        val c0 = resolveStringResChunk0(name)
        if (c0 != 0) return c0
        val c1 = resolveStringResChunk1(name)
        if (c1 != 0) return c1
        val c2 = resolveStringResChunk2(name)
        if (c2 != 0) return c2
        val c3 = resolveStringResChunk3(name)
        if (c3 != 0) return c3
        val c4 = resolveStringResChunk4(name)
        if (c4 != 0) return c4
        val c5 = resolveStringResChunk5(name)
        if (c5 != 0) return c5
        val c6 = resolveStringResChunk6(name)
        if (c6 != 0) return c6
        val c7 = resolveStringResChunk7(name)
        if (c7 != 0) return c7
        val c8 = resolveStringResChunk8(name)
        if (c8 != 0) return c8
        val c9 = resolveStringResChunk9(name)
        if (c9 != 0) return c9
        val c10 = resolveStringResChunk10(name)
        if (c10 != 0) return c10
        val c11 = resolveStringResChunk11(name)
        if (c11 != 0) return c11
        val c12 = resolveStringResChunk12(name)
        if (c12 != 0) return c12
        val c13 = resolveStringResChunk13(name)
        if (c13 != 0) return c13
        val c14 = resolveStringResChunk14(name)
        if (c14 != 0) return c14
        val c15 = resolveStringResChunk15(name)
        if (c15 != 0) return c15
        val c16 = resolveStringResChunk16(name)
        if (c16 != 0) return c16
        val c17 = resolveStringResChunk17(name)
        if (c17 != 0) return c17
        val c18 = resolveStringResChunk18(name)
        if (c18 != 0) return c18
        val c19 = resolveStringResChunk19(name)
        if (c19 != 0) return c19
        val c20 = resolveStringResChunk20(name)
        if (c20 != 0) return c20
        val c21 = resolveStringResChunk21(name)
        if (c21 != 0) return c21
        val c22 = resolveStringResChunk22(name)
        if (c22 != 0) return c22
        val c23 = resolveStringResChunk23(name)
        if (c23 != 0) return c23
        val c24 = resolveStringResChunk24(name)
        if (c24 != 0) return c24
        val c25 = resolveStringResChunk25(name)
        if (c25 != 0) return c25
        val c26 = resolveStringResChunk26(name)
        if (c26 != 0) return c26
        val c27 = resolveStringResChunk27(name)
        if (c27 != 0) return c27
        return 0
    }

    @PluralsRes
    fun resolvePluralRes(name: String): Int = when (name) {
        "automation_banner_trigger_crowd_count_high" -> UiComponentsR.plurals.automation_banner_trigger_crowd_count_high
        "automation_banner_trigger_crowd_count_low" -> UiComponentsR.plurals.automation_banner_trigger_crowd_count_low
        "avatar_render_settings_clear_all_message" -> R.plurals.avatar_render_settings_clear_all_message
        "avatar_render_settings_footer_count" -> R.plurals.avatar_render_settings_footer_count
        "avatar_render_settings_updated_days_ago" -> SettingsR.plurals.avatar_render_settings_updated_days_ago
        "chat_inline_search_match_announcement" -> R.plurals.chat_inline_search_match_announcement
        "chat_jump_to_bottom_new_messages" -> R.plurals.chat_jump_to_bottom_new_messages
        "chat_jump_to_bottom_unread_cd" -> R.plurals.chat_jump_to_bottom_unread_cd
        "commerce_inventory_shopping_too_bytes_utf_8" -> SocialR.plurals.commerce_inventory_shopping_too_bytes_utf_8
        "core_avatar_health_refreshed_attachments" -> UiComponentsR.plurals.core_avatar_health_refreshed_attachments
        "core_avatar_health_revoked_objects_clause" -> UiComponentsR.plurals.core_avatar_health_revoked_objects_clause
        "core_avatar_health_stopped_active_animations" -> UiComponentsR.plurals.core_avatar_health_stopped_active_animations
        "core_avatar_health_stopped_animations_clause" -> UiComponentsR.plurals.core_avatar_health_stopped_animations_clause
        "core_notice_broken_outfit_links_skipped" -> UiComponentsR.plurals.core_notice_broken_outfit_links_skipped
        "core_notice_copy_skipped_items" -> UiComponentsR.plurals.core_notice_copy_skipped_items
        "core_notice_insufficient_balance" -> UiComponentsR.plurals.core_notice_insufficient_balance
        "core_notice_library_outfit_items_skipped" -> UiComponentsR.plurals.core_notice_library_outfit_items_skipped
        "core_notice_rlva_all_attachments_restricted" -> UiComponentsR.plurals.core_notice_rlva_all_attachments_restricted
        "core_notice_rlva_all_clothing_restricted" -> UiComponentsR.plurals.core_notice_rlva_all_clothing_restricted
        "core_notice_rlva_all_outfit_items_restricted" -> UiComponentsR.plurals.core_notice_rlva_all_outfit_items_restricted
        "core_notice_save_outfit_all_links_failed" -> UiComponentsR.plurals.core_notice_save_outfit_all_links_failed
        "core_notice_save_outfit_partial" -> UiComponentsR.plurals.core_notice_save_outfit_partial
        "core_notice_update_outfit_partial" -> UiComponentsR.plurals.core_notice_update_outfit_partial
        "debug_settings_filtered_count" -> R.plurals.debug_settings_filtered_count
        "debug_settings_key_count" -> R.plurals.debug_settings_key_count
        "dest_grid_console_copied_notice" -> R.plurals.dest_grid_console_copied_notice
        "dest_grid_console_resume_buffered" -> R.plurals.dest_grid_console_resume_buffered
        "dest_grid_console_subtitle" -> R.plurals.dest_grid_console_subtitle
        "inbound_share_login_ready_image_batch" -> R.plurals.inbound_share_login_ready_image_batch
        "offline_build_collada_exported_dae" -> BuildStudioR.plurals.offline_build_collada_exported_dae
        "offline_build_collada_exported_lod_zip" -> BuildStudioR.plurals.offline_build_collada_exported_lod_zip
        "offline_build_collada_warnings_suffix" -> BuildStudioR.plurals.offline_build_collada_warnings_suffix
        "offline_build_delete_blocked_locked" -> BuildStudioR.plurals.offline_build_delete_blocked_locked
        "offline_build_delete_partial_locked" -> BuildStudioR.plurals.offline_build_delete_partial_locked
        "offline_build_delete_snackbar_message" -> BuildStudioR.plurals.offline_build_delete_snackbar_message
        "offline_build_history_redo_applied" -> BuildStudioR.plurals.offline_build_history_redo_applied
        "offline_build_history_undo_applied" -> BuildStudioR.plurals.offline_build_history_undo_applied
        "offline_build_studio_prim_count" -> R.plurals.offline_build_studio_prim_count
        "offline_outbox_queue_full" -> R.plurals.offline_outbox_queue_full
        "outfits_tags_overflow_cd" -> R.plurals.outfits_tags_overflow_cd
        "quick_reply_new_messages" -> R.plurals.quick_reply_new_messages
        "settings_advanced_subtitle_rlva_active" -> R.plurals.settings_advanced_subtitle_rlva_active
        "settings_auto_replace_entry_count" -> R.plurals.settings_auto_replace_entry_count
        "settings_auto_replace_import_success" -> SettingsR.plurals.settings_auto_replace_import_success
        "settings_backup_entry_count" -> R.plurals.settings_backup_entry_count
        "settings_backup_reset_success_undo" -> SettingsR.plurals.settings_backup_reset_success_undo
        "settings_backup_restore_success_undo" -> SettingsR.plurals.settings_backup_restore_success_undo
        "settings_cache_bg_panel_subtitle_active" -> R.plurals.settings_cache_bg_panel_subtitle_active
        "settings_cache_bg_queued" -> R.plurals.settings_cache_bg_queued
        "settings_cache_bucket_hits_misses" -> R.plurals.settings_cache_bucket_hits_misses
        "settings_cache_bucket_items" -> R.plurals.settings_cache_bucket_items
        "settings_cache_cached_grids_subtitle" -> R.plurals.settings_cache_cached_grids_subtitle
        "settings_cache_encrypted_passwords_stored" -> R.plurals.settings_cache_encrypted_passwords_stored
        "settings_cache_settings_auto_purged_older_asset_s" -> R.plurals.settings_cache_settings_auto_purged_older_asset_s
        "settings_cache_storage_panel_subtitle_multigrid" -> R.plurals.settings_cache_storage_panel_subtitle_multigrid
        "settings_chat_translation_subtitle" -> R.plurals.settings_chat_translation_subtitle
        "settings_clear_history_confirm_categories" -> R.plurals.settings_clear_history_confirm_categories
        "settings_clear_history_count_accounts" -> R.plurals.settings_clear_history_count_accounts
        "settings_clear_history_count_entries" -> R.plurals.settings_clear_history_count_entries
        "settings_clear_history_count_items" -> R.plurals.settings_clear_history_count_items
        "settings_clear_history_count_locations" -> R.plurals.settings_clear_history_count_locations
        "settings_clear_history_count_messages" -> R.plurals.settings_clear_history_count_messages
        "settings_diagnostics_subtitle_auto_capture_off" -> SettingsR.plurals.settings_diagnostics_subtitle_auto_capture_off
        "settings_diagnostics_subtitle_auto_capture_on" -> SettingsR.plurals.settings_diagnostics_subtitle_auto_capture_on
        "settings_estate_admin_terrain_status_invalid_raw_size" -> BuildStudioR.plurals.settings_estate_admin_terrain_status_invalid_raw_size
        "settings_estate_admin_terrain_status_raw_too_large" -> BuildStudioR.plurals.settings_estate_admin_terrain_status_raw_too_large
        "settings_estate_admin_terrain_xfer_download_size_exceeded_bytes" -> UiComponentsR.plurals.settings_estate_admin_terrain_xfer_download_size_exceeded_bytes
        "settings_estate_admin_terrain_xfer_invalid_file_size" -> UiComponentsR.plurals.settings_estate_admin_terrain_xfer_invalid_file_size
        "settings_graphics_max_attachments_per_avatar_count" -> R.plurals.settings_graphics_max_attachments_per_avatar_count
        "settings_graphics_max_non_impostor_avatars_count" -> R.plurals.settings_graphics_max_non_impostor_avatars_count
        "settings_graphics_panel_subtitle" -> R.plurals.settings_graphics_panel_subtitle
        "settings_graphics_predictive_preload_stats_suffix" -> R.plurals.settings_graphics_predictive_preload_stats_suffix
        "settings_lovense_found_toys" -> SettingsR.plurals.settings_lovense_found_toys
        "settings_lovense_subtitle_toys" -> R.plurals.settings_lovense_subtitle_toys
        "settings_nav_layout_announce_compact_slots" -> SettingsR.plurals.settings_nav_layout_announce_compact_slots
        "settings_nav_layout_compact_slots_option" -> R.plurals.settings_nav_layout_compact_slots_option
        "settings_nav_layout_panel_subtitle" -> R.plurals.settings_nav_layout_panel_subtitle
        "settings_notifications_panel_subtitle" -> R.plurals.settings_notifications_panel_subtitle
        "settings_overhead_chat_bubbles_fade_seconds" -> R.plurals.settings_overhead_chat_bubbles_fade_seconds
        "settings_rlva_enabled_summary" -> R.plurals.settings_rlva_enabled_summary
        "settings_rlva_open_safety_hub" -> R.plurals.settings_rlva_open_safety_hub
        "settings_settings_theme_style_preset_count_badge" -> R.plurals.settings_settings_theme_style_preset_count_badge
        "shell_badge_unread_cd" -> UiComponentsR.plurals.shell_badge_unread_cd
        "shell_bug_report_auto_reporting_subtitle" -> R.plurals.shell_bug_report_auto_reporting_subtitle
        "shell_bug_report_cleared_filamat_cache" -> SettingsR.plurals.shell_bug_report_cleared_filamat_cache
        "shell_bug_report_cleared_undo" -> SettingsR.plurals.shell_bug_report_cleared_undo
        "shell_bug_report_env_profile_matches" -> R.plurals.shell_bug_report_env_profile_matches
        "shell_bug_report_manual_scene_title" -> SettingsR.plurals.shell_bug_report_manual_scene_title
        "shell_bug_report_saved_full_diagnostics" -> SettingsR.plurals.shell_bug_report_saved_full_diagnostics
        "shell_bug_report_scene_snapshot_title" -> SettingsR.plurals.shell_bug_report_scene_snapshot_title
        "shell_bug_report_sending_pending" -> SettingsR.plurals.shell_bug_report_sending_pending
        "shell_dev_file_log_export_subtitle" -> R.plurals.shell_dev_file_log_export_subtitle
        "shell_login_confirm_delete_grid_message_with_accounts" -> R.plurals.shell_login_confirm_delete_grid_message_with_accounts
        "shell_login_send_bug_report_saved" -> R.plurals.shell_login_send_bug_report_saved
        "shell_tab_unread_count" -> R.plurals.shell_tab_unread_count
        "social_chat_announce_new_conference_messages_latest" -> UiComponentsR.plurals.social_chat_announce_new_conference_messages_latest
        "social_chat_announce_new_conference_messages_latest_in" -> UiComponentsR.plurals.social_chat_announce_new_conference_messages_latest_in
        "social_chat_announce_new_group_messages_latest" -> UiComponentsR.plurals.social_chat_announce_new_group_messages_latest
        "social_chat_announce_new_group_messages_latest_in" -> UiComponentsR.plurals.social_chat_announce_new_group_messages_latest_in
        "social_chat_announce_new_messages_latest" -> UiComponentsR.plurals.social_chat_announce_new_messages_latest
        "social_inventory_saved_outfit" -> UiComponentsR.plurals.social_inventory_saved_outfit
        "social_inventory_saved_outfit_partial" -> UiComponentsR.plurals.social_inventory_saved_outfit_partial
        "social_inventory_saved_outfit_partial_detail" -> UiComponentsR.plurals.social_inventory_saved_outfit_partial_detail
        "world_accordion_item_count_cd" -> R.plurals.world_accordion_item_count_cd
        "world_build_align_result_distribute" -> BuildStudioR.plurals.world_build_align_result_distribute
        "world_build_align_result_distribute_skipped" -> BuildStudioR.plurals.world_build_align_result_distribute_skipped
        "world_build_align_result_flush" -> BuildStudioR.plurals.world_build_align_result_flush
        "world_build_align_result_flush_skipped" -> BuildStudioR.plurals.world_build_align_result_flush_skipped
        "world_build_align_result_stack" -> BuildStudioR.plurals.world_build_align_result_stack
        "world_build_align_result_stack_skipped" -> BuildStudioR.plurals.world_build_align_result_stack_skipped
        "world_build_array_blocker_parcel_capacity" -> R.plurals.world_build_array_blocker_parcel_capacity
        "world_build_array_blocker_too_many_prims" -> R.plurals.world_build_array_blocker_too_many_prims
        "world_build_array_cleanup_partial_action" -> R.plurals.world_build_array_cleanup_partial_action
        "world_build_array_generate_action" -> R.plurals.world_build_array_generate_action
        "world_build_array_parcel_capacity" -> R.plurals.world_build_array_parcel_capacity
        "world_build_array_partial_cleanup_message" -> R.plurals.world_build_array_partial_cleanup_message
        "world_build_array_preflight_summary" -> R.plurals.world_build_array_preflight_summary
        "world_build_array_status_cleaned_partial" -> BuildStudioR.plurals.world_build_array_status_cleaned_partial
        "world_build_array_status_generated" -> BuildStudioR.plurals.world_build_array_status_generated
        "world_build_array_status_generated_linked" -> BuildStudioR.plurals.world_build_array_status_generated_linked
        "world_build_array_status_undone" -> BuildStudioR.plurals.world_build_array_status_undone
        "world_build_rez_studio_plan_blocker_in_place_update_approval" -> R.plurals.world_build_rez_studio_plan_blocker_in_place_update_approval
        "world_build_rez_studio_plan_blocker_upload_fee_quote" -> R.plurals.world_build_rez_studio_plan_blocker_upload_fee_quote
        "world_build_rez_studio_plan_cancelled_resumable_summary" -> R.plurals.world_build_rez_studio_plan_cancelled_resumable_summary
        "world_build_rez_studio_plan_cancelled_summary" -> R.plurals.world_build_rez_studio_plan_cancelled_summary
        "world_build_rez_studio_plan_compat_hover_text" -> UiComponentsR.plurals.world_build_rez_studio_plan_compat_hover_text
        "world_build_rez_studio_plan_compat_missing_legacy_mat_cap" -> UiComponentsR.plurals.world_build_rez_studio_plan_compat_missing_legacy_mat_cap
        "world_build_rez_studio_plan_compat_missing_media_cap" -> UiComponentsR.plurals.world_build_rez_studio_plan_compat_missing_media_cap
        "world_build_rez_studio_plan_compat_missing_pbr_cap" -> UiComponentsR.plurals.world_build_rez_studio_plan_compat_missing_pbr_cap
        "world_build_rez_studio_plan_compat_particles" -> UiComponentsR.plurals.world_build_rez_studio_plan_compat_particles
        "world_build_rez_studio_plan_compat_sculpt" -> UiComponentsR.plurals.world_build_rez_studio_plan_compat_sculpt
        "world_build_rez_studio_plan_compat_staged_contents" -> UiComponentsR.plurals.world_build_rez_studio_plan_compat_staged_contents
        "world_build_rez_studio_plan_compat_texture_anim" -> UiComponentsR.plurals.world_build_rez_studio_plan_compat_texture_anim
        "world_build_rez_studio_plan_completed_deleted" -> BuildStudioR.plurals.world_build_rez_studio_plan_completed_deleted
        "world_build_rez_studio_plan_completed_linked" -> BuildStudioR.plurals.world_build_rez_studio_plan_completed_linked
        "world_build_rez_studio_plan_completed_textures" -> R.plurals.world_build_rez_studio_plan_completed_textures
        "world_build_rez_studio_plan_completed_unlinked" -> BuildStudioR.plurals.world_build_rez_studio_plan_completed_unlinked
        "world_build_rez_studio_plan_completed_untracked" -> BuildStudioR.plurals.world_build_rez_studio_plan_completed_untracked
        "world_build_rez_studio_plan_conflict_summary" -> R.plurals.world_build_rez_studio_plan_conflict_summary
        "world_build_rez_studio_plan_failed_missing_asset_payload" -> UiComponentsR.plurals.world_build_rez_studio_plan_failed_missing_asset_payload
        "world_build_rez_studio_plan_failed_resumable_summary" -> R.plurals.world_build_rez_studio_plan_failed_resumable_summary
        "world_build_rez_studio_plan_failed_summary" -> R.plurals.world_build_rez_studio_plan_failed_summary
        "world_build_rez_studio_plan_interrupted_after_prims" -> UiComponentsR.plurals.world_build_rez_studio_plan_interrupted_after_prims
        "world_build_rez_studio_plan_interrupted_before_linking" -> UiComponentsR.plurals.world_build_rez_studio_plan_interrupted_before_linking
        "world_build_rez_studio_plan_interrupted_resumable_summary" -> R.plurals.world_build_rez_studio_plan_interrupted_resumable_summary
        "world_build_rez_studio_plan_interrupted_summary" -> R.plurals.world_build_rez_studio_plan_interrupted_summary
        "world_build_rez_studio_plan_local_texture_count" -> R.plurals.world_build_rez_studio_plan_local_texture_count
        "world_build_rez_studio_plan_parse_prim_limit_exceeded" -> UiComponentsR.plurals.world_build_rez_studio_plan_parse_prim_limit_exceeded
        "world_build_rez_studio_plan_parse_root_index_out_of_range" -> UiComponentsR.plurals.world_build_rez_studio_plan_parse_root_index_out_of_range
        "world_build_rez_studio_plan_pbr_material_count" -> R.plurals.world_build_rez_studio_plan_pbr_material_count
        "world_build_rez_studio_plan_prim_count" -> R.plurals.world_build_rez_studio_plan_prim_count
        "world_build_rez_studio_plan_reconciled_summary" -> BuildStudioR.plurals.world_build_rez_studio_plan_reconciled_summary
        "world_build_rez_studio_plan_removed_prims_count" -> R.plurals.world_build_rez_studio_plan_removed_prims_count
        "world_build_rez_studio_plan_update_in_place_count" -> R.plurals.world_build_rez_studio_plan_update_in_place_count
        "world_build_rez_studio_plan_warning_failed_materials" -> BuildStudioR.plurals.world_build_rez_studio_plan_warning_failed_materials
        "world_build_rez_studio_plan_warning_failed_media" -> BuildStudioR.plurals.world_build_rez_studio_plan_warning_failed_media
        "world_build_rez_studio_plan_warning_skipped_flag_finalizations" -> R.plurals.world_build_rez_studio_plan_warning_skipped_flag_finalizations
        "world_build_rez_studio_plan_warning_skipped_linksets" -> R.plurals.world_build_rez_studio_plan_warning_skipped_linksets
        "world_build_rez_studio_plan_warning_unconfirmed_delinks" -> R.plurals.world_build_rez_studio_plan_warning_unconfirmed_delinks
        "world_build_rez_studio_plan_warning_unconfirmed_linksets" -> R.plurals.world_build_rez_studio_plan_warning_unconfirmed_linksets
        "world_build_studio_align_planar_applied_status" -> BuildStudioR.plurals.world_build_studio_align_planar_applied_status
        "world_build_studio_bulk_content_perms_modifiable_prims" -> R.plurals.world_build_studio_bulk_content_perms_modifiable_prims
        "world_build_studio_bulk_content_perms_progress" -> R.plurals.world_build_studio_bulk_content_perms_progress
        "world_build_studio_copying_items" -> BuildStudioR.plurals.world_build_studio_copying_items
        "world_build_studio_copying_wearing_items" -> BuildStudioR.plurals.world_build_studio_copying_wearing_items
        "world_build_studio_linked_prims" -> BuildStudioR.plurals.world_build_studio_linked_prims
        "world_build_studio_moving_items" -> BuildStudioR.plurals.world_build_studio_moving_items
        "world_build_studio_moving_wearing_items" -> BuildStudioR.plurals.world_build_studio_moving_wearing_items
        "world_build_studio_outliner_scene_summary" -> R.plurals.world_build_studio_outliner_scene_summary
        "world_build_studio_outliner_search_placeholder" -> R.plurals.world_build_studio_outliner_search_placeholder
        "world_build_studio_preflight_fix_all_confirm_message" -> R.plurals.world_build_studio_preflight_fix_all_confirm_message
        "world_build_studio_preflight_fix_all_status" -> R.plurals.world_build_studio_preflight_fix_all_status
        "world_build_studio_preflight_leak_alert" -> R.plurals.world_build_studio_preflight_leak_alert
        "world_build_studio_scripts_recompile_cancelled_summary" -> BuildStudioR.plurals.world_build_studio_scripts_recompile_cancelled_summary
        "world_build_studio_scripts_recompile_progress" -> R.plurals.world_build_studio_scripts_recompile_progress
        "world_build_studio_scripts_recompile_subtitle" -> R.plurals.world_build_studio_scripts_recompile_subtitle
        "world_build_studio_scripts_reset_all_confirm_message" -> R.plurals.world_build_studio_scripts_reset_all_confirm_message
        "world_build_studio_scripts_reset_all_status" -> R.plurals.world_build_studio_scripts_reset_all_status
        "world_build_studio_scripts_run_all_status" -> R.plurals.world_build_studio_scripts_run_all_status
        "world_build_studio_scripts_stop_all_confirm_message" -> R.plurals.world_build_studio_scripts_stop_all_confirm_message
        "world_parcel_highlight_banner_label_prims" -> R.plurals.world_parcel_highlight_banner_label_prims
        "world_build_studio_scripts_stop_all_status" -> R.plurals.world_build_studio_scripts_stop_all_status
        "world_build_studio_selection_summary" -> R.plurals.world_build_studio_selection_summary
        "world_build_studio_swatch_clear_confirm_message" -> R.plurals.world_build_studio_swatch_clear_confirm_message
        "world_build_studio_swatch_count_format" -> R.plurals.world_build_studio_swatch_count_format
        "world_lsl_preproc_diag_macro_arg_count_mismatch" -> UiComponentsR.plurals.world_lsl_preproc_diag_macro_arg_count_mismatch
        "world_lsl_preproc_diag_output_size_limit_exceeded" -> UiComponentsR.plurals.world_lsl_preproc_diag_output_size_limit_exceeded
        "world_lsl_script_editor_lint_wrong_arg_count" -> UiComponentsR.plurals.world_lsl_script_editor_lint_wrong_arg_count
        "world_oxp_backup_failed_downloads_assets" -> R.plurals.world_oxp_backup_failed_downloads_assets
        "world_oxp_backup_failed_downloads_contents" -> R.plurals.world_oxp_backup_failed_downloads_contents
        "world_oxp_count_materials" -> R.plurals.world_oxp_count_materials
        "world_oxp_count_notecards" -> R.plurals.world_oxp_count_notecards
        "world_oxp_count_prims" -> R.plurals.world_oxp_count_prims
        "world_oxp_count_scripts" -> R.plurals.world_oxp_count_scripts
        "world_oxp_count_sounds" -> R.plurals.world_oxp_count_sounds
        "world_oxp_count_textures" -> R.plurals.world_oxp_count_textures
        "world_oxp_import_failed_summary" -> R.plurals.world_oxp_import_failed_summary
        "world_script_debug_line_count" -> WorldToolsR.plurals.world_script_debug_line_count
        "world_teleport_history_open_cd" -> R.plurals.world_teleport_history_open_cd
        "world_teleport_history_recent_summary" -> R.plurals.world_teleport_history_recent_summary
        else -> 0
    }

    @DrawableRes
    fun resolveDrawableRes(name: String): Int = 0

    @DrawableRes
    fun resolveMipmapRes(name: String): Int = 0
}
