package app.linkpoint.viewer.host

import androidx.annotation.DrawableRes
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import app.linkpoint.viewer.R
import app.linkpoint.feature.buildstudio.R as FeatureBuildStudioR
import app.linkpoint.feature.inventory.R as FeatureInventoryR
import app.linkpoint.feature.social.R as FeatureSocialR
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

/**
 * Chunked compile-time `R.*` lookup table for extracted Compose UI library modules
 * (`:viewer-ui-components`, `:feature-build-studio`, `:feature-settings`).
 * Avoids `Resources.getIdentifier()` (forbidden by Android Lint `DiscouragedApi`) and keeps
 * each `when` helper well under JVM method bytecode limits.
 */
internal object AppViewerUiNamedResources {
    @StringRes
    fun resolveStringRes(name: String): Int {
        val direct = when (name) {
            "social_voice_title" -> R.string.social_voice_title
            "social_voice_mic_input_title" -> FeatureSocialR.string.social_voice_mic_input_title
            "world_visual_comfort_title" -> R.string.world_visual_comfort_title
            "settings_chat_ai_wifi_only_title" -> FeatureSocialR.string.settings_chat_ai_wifi_only_title
            "settings_chat_ai_smart_reply_autosend_title" -> FeatureSocialR.string.settings_chat_ai_smart_reply_autosend_title
            "settings_chat_ai_smart_reply_title" -> FeatureSocialR.string.settings_chat_ai_smart_reply_title
            "settings_chat_ai_digest_title" -> FeatureSocialR.string.settings_chat_ai_digest_title
            "lsl_bridge_movelock_autorelease_title" -> FeatureWorldToolsR.string.lsl_bridge_movelock_autorelease_title
            "lsl_bridge_movelock_title" -> FeatureWorldToolsR.string.lsl_bridge_movelock_title
            "lsl_bridge_flight_assist_title" -> FeatureWorldToolsR.string.lsl_bridge_flight_assist_title
            "lsl_bridge_enable_title" -> FeatureWorldToolsR.string.lsl_bridge_enable_title
            else -> 0
        }
        if (direct != 0) return direct
        val c0 = resolveStringResChunk0(name)
        if (c0 != 0) return c0
        val c7 = resolveStringResChunk7(name)
        if (c7 != 0) return c7
        val c14 = resolveStringResChunk14(name)
        if (c14 != 0) return c14
        val c21 = resolveStringResChunk21(name)
        if (c21 != 0) return c21
        val c28 = resolveStringResChunk28(name)
        if (c28 != 0) return c28
        val c29 = resolveStringResChunk29(name)
        if (c29 != 0) return c29
        val c30 = resolveStringResChunk30(name)
        if (c30 != 0) return c30
        val c31 = resolveStringResChunk31(name)
        if (c31 != 0) return c31
        val c32 = resolveStringResChunk32(name)
        if (c32 != 0) return c32
        val c33 = resolveStringResChunk33(name)
        if (c33 != 0) return c33
        val c34 = resolveStringResChunk34(name)
        if (c34 != 0) return c34
        val c35 = resolveStringResChunk35(name)
        if (c35 != 0) return c35
        val c36 = resolveStringResChunk36(name)
        if (c36 != 0) return c36
        val c37 = resolveStringResChunk37(name)
        if (c37 != 0) return c37
        val c38 = resolveStringResChunk38(name)
        if (c38 != 0) return c38
        val c39 = resolveStringResChunk39(name)
        if (c39 != 0) return c39
        val c40 = resolveStringResChunk40(name)
        if (c40 != 0) return c40
        val c41 = resolveStringResChunk41(name)
        if (c41 != 0) return c41
        val c42 = resolveStringResChunk42(name)
        if (c42 != 0) return c42
        return 0
    }

    @PluralsRes
    fun resolvePluralRes(name: String): Int = when (name) {
        "automation_banner_trigger_crowd_count_high" -> R.plurals.automation_banner_trigger_crowd_count_high
        "automation_banner_trigger_crowd_count_low" -> R.plurals.automation_banner_trigger_crowd_count_low
        "avatar_render_settings_clear_all_message" -> R.plurals.avatar_render_settings_clear_all_message
        "avatar_render_settings_footer_count" -> R.plurals.avatar_render_settings_footer_count
        "avatar_render_settings_updated_days_ago" -> R.plurals.avatar_render_settings_updated_days_ago
        "commerce_inventory_shopping_too_bytes_utf_8" -> R.plurals.commerce_inventory_shopping_too_bytes_utf_8
        "core_avatar_health_refreshed_attachments" -> R.plurals.core_avatar_health_refreshed_attachments
        "core_avatar_health_revoked_objects_clause" -> R.plurals.core_avatar_health_revoked_objects_clause
        "core_avatar_health_stopped_active_animations" -> R.plurals.core_avatar_health_stopped_active_animations
        "core_avatar_health_stopped_animations_clause" -> R.plurals.core_avatar_health_stopped_animations_clause
        "core_notice_broken_outfit_links_skipped" -> R.plurals.core_notice_broken_outfit_links_skipped
        "core_notice_library_outfit_items_skipped" -> R.plurals.core_notice_library_outfit_items_skipped
        "core_notice_save_outfit_all_links_failed" -> R.plurals.core_notice_save_outfit_all_links_failed
        "debug_settings_filtered_count" -> R.plurals.debug_settings_filtered_count
        "debug_settings_key_count" -> R.plurals.debug_settings_key_count
        "dest_grid_console_copied_notice" -> R.plurals.dest_grid_console_copied_notice
        "dest_grid_console_resume_buffered" -> R.plurals.dest_grid_console_resume_buffered
        "dest_grid_console_subtitle" -> R.plurals.dest_grid_console_subtitle
        "offline_build_collada_exported_dae" -> R.plurals.offline_build_collada_exported_dae
        "offline_build_collada_exported_lod_zip" -> R.plurals.offline_build_collada_exported_lod_zip
        "offline_build_collada_warnings_suffix" -> R.plurals.offline_build_collada_warnings_suffix
        "offline_build_delete_blocked_locked" -> R.plurals.offline_build_delete_blocked_locked
        "offline_build_delete_partial_locked" -> R.plurals.offline_build_delete_partial_locked
        "offline_build_delete_snackbar_message" -> R.plurals.offline_build_delete_snackbar_message
        "offline_build_history_redo_applied" -> R.plurals.offline_build_history_redo_applied
        "offline_build_history_undo_applied" -> R.plurals.offline_build_history_undo_applied
        "offline_build_studio_prim_count" -> R.plurals.offline_build_studio_prim_count
        "offline_outbox_queue_full" -> R.plurals.offline_outbox_queue_full
        "settings_advanced_subtitle_rlva_active" -> R.plurals.settings_advanced_subtitle_rlva_active
        "settings_auto_replace_entry_count" -> R.plurals.settings_auto_replace_entry_count
        "settings_auto_replace_import_success" -> R.plurals.settings_auto_replace_import_success
        "settings_backup_entry_count" -> R.plurals.settings_backup_entry_count
        "settings_backup_reset_success_undo" -> R.plurals.settings_backup_reset_success_undo
        "settings_backup_restore_success_undo" -> R.plurals.settings_backup_restore_success_undo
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
        "settings_diagnostics_subtitle_auto_capture_off" -> R.plurals.settings_diagnostics_subtitle_auto_capture_off
        "settings_diagnostics_subtitle_auto_capture_on" -> R.plurals.settings_diagnostics_subtitle_auto_capture_on
        "settings_estate_admin_terrain_status_invalid_raw_size" -> R.plurals.settings_estate_admin_terrain_status_invalid_raw_size
        "settings_estate_admin_terrain_status_raw_too_large" -> R.plurals.settings_estate_admin_terrain_status_raw_too_large
        "settings_estate_admin_terrain_xfer_download_size_exceeded_bytes" -> R.plurals.settings_estate_admin_terrain_xfer_download_size_exceeded_bytes
        "settings_estate_admin_terrain_xfer_invalid_file_size" -> R.plurals.settings_estate_admin_terrain_xfer_invalid_file_size
        "settings_graphics_panel_subtitle" -> R.plurals.settings_graphics_panel_subtitle
        "settings_graphics_predictive_preload_stats_suffix" -> R.plurals.settings_graphics_predictive_preload_stats_suffix
        "settings_lovense_found_toys" -> R.plurals.settings_lovense_found_toys
        "settings_lovense_subtitle_toys" -> R.plurals.settings_lovense_subtitle_toys
        "settings_nav_layout_announce_compact_slots" -> R.plurals.settings_nav_layout_announce_compact_slots
        "settings_nav_layout_compact_slots_option" -> R.plurals.settings_nav_layout_compact_slots_option
        "settings_nav_layout_panel_subtitle" -> R.plurals.settings_nav_layout_panel_subtitle
        "settings_notifications_panel_subtitle" -> R.plurals.settings_notifications_panel_subtitle
        "settings_overhead_chat_bubbles_fade_seconds" -> R.plurals.settings_overhead_chat_bubbles_fade_seconds
        "settings_rlva_enabled_summary" -> R.plurals.settings_rlva_enabled_summary
        "settings_rlva_open_safety_hub" -> R.plurals.settings_rlva_open_safety_hub
        "settings_settings_theme_style_preset_count_badge" -> R.plurals.settings_settings_theme_style_preset_count_badge
        "shell_bug_report_auto_reporting_subtitle" -> R.plurals.shell_bug_report_auto_reporting_subtitle
        "shell_bug_report_cleared_filamat_cache" -> R.plurals.shell_bug_report_cleared_filamat_cache
        "shell_bug_report_cleared_undo" -> R.plurals.shell_bug_report_cleared_undo
        "shell_bug_report_env_profile_matches" -> R.plurals.shell_bug_report_env_profile_matches
        "shell_bug_report_manual_scene_title" -> R.plurals.shell_bug_report_manual_scene_title
        "shell_bug_report_saved_full_diagnostics" -> R.plurals.shell_bug_report_saved_full_diagnostics
        "shell_bug_report_scene_snapshot_title" -> R.plurals.shell_bug_report_scene_snapshot_title
        "shell_bug_report_sending_pending" -> R.plurals.shell_bug_report_sending_pending
        "shell_dev_file_log_export_subtitle" -> R.plurals.shell_dev_file_log_export_subtitle
        "shell_login_confirm_delete_grid_message_with_accounts" -> R.plurals.shell_login_confirm_delete_grid_message_with_accounts
        "shell_login_send_bug_report_saved" -> R.plurals.shell_login_send_bug_report_saved
        "shell_tab_unread_count" -> R.plurals.shell_tab_unread_count
        "social_inventory_saved_outfit" -> R.plurals.social_inventory_saved_outfit
        "social_inventory_saved_outfit_partial_detail" -> R.plurals.social_inventory_saved_outfit_partial_detail
        "world_build_align_result_distribute" -> R.plurals.world_build_align_result_distribute
        "world_build_align_result_distribute_skipped" -> R.plurals.world_build_align_result_distribute_skipped
        "world_build_align_result_flush" -> R.plurals.world_build_align_result_flush
        "world_build_align_result_flush_skipped" -> R.plurals.world_build_align_result_flush_skipped
        "world_build_align_result_stack" -> R.plurals.world_build_align_result_stack
        "world_build_align_result_stack_skipped" -> R.plurals.world_build_align_result_stack_skipped
        "world_build_array_blocker_parcel_capacity" -> R.plurals.world_build_array_blocker_parcel_capacity
        "world_build_array_blocker_too_many_prims" -> R.plurals.world_build_array_blocker_too_many_prims
        "world_build_array_cleanup_partial_action" -> R.plurals.world_build_array_cleanup_partial_action
        "world_build_array_generate_action" -> R.plurals.world_build_array_generate_action
        "world_build_array_parcel_capacity" -> R.plurals.world_build_array_parcel_capacity
        "world_build_array_partial_cleanup_message" -> R.plurals.world_build_array_partial_cleanup_message
        "world_build_array_preflight_summary" -> R.plurals.world_build_array_preflight_summary
        "world_build_array_status_cleaned_partial" -> R.plurals.world_build_array_status_cleaned_partial
        "world_build_array_status_generated" -> R.plurals.world_build_array_status_generated
        "world_build_array_status_generated_linked" -> R.plurals.world_build_array_status_generated_linked
        "world_build_array_status_undone" -> R.plurals.world_build_array_status_undone
        "world_build_rez_studio_plan_blocker_in_place_update_approval" -> R.plurals.world_build_rez_studio_plan_blocker_in_place_update_approval
        "world_build_rez_studio_plan_blocker_upload_fee_quote" -> R.plurals.world_build_rez_studio_plan_blocker_upload_fee_quote
        "world_build_rez_studio_plan_cancelled_resumable_summary" -> R.plurals.world_build_rez_studio_plan_cancelled_resumable_summary
        "world_build_rez_studio_plan_cancelled_summary" -> R.plurals.world_build_rez_studio_plan_cancelled_summary
        "world_build_rez_studio_plan_completed_deleted" -> R.plurals.world_build_rez_studio_plan_completed_deleted
        "world_build_rez_studio_plan_completed_linked" -> R.plurals.world_build_rez_studio_plan_completed_linked
        "world_build_rez_studio_plan_completed_textures" -> R.plurals.world_build_rez_studio_plan_completed_textures
        "world_build_rez_studio_plan_completed_unlinked" -> R.plurals.world_build_rez_studio_plan_completed_unlinked
        "world_build_rez_studio_plan_completed_untracked" -> R.plurals.world_build_rez_studio_plan_completed_untracked
        "world_build_rez_studio_plan_conflict_summary" -> R.plurals.world_build_rez_studio_plan_conflict_summary
        "world_build_rez_studio_plan_failed_missing_asset_payload" -> R.plurals.world_build_rez_studio_plan_failed_missing_asset_payload
        "world_build_rez_studio_plan_failed_resumable_summary" -> R.plurals.world_build_rez_studio_plan_failed_resumable_summary
        "world_build_rez_studio_plan_failed_summary" -> R.plurals.world_build_rez_studio_plan_failed_summary
        "world_build_rez_studio_plan_interrupted_after_prims" -> R.plurals.world_build_rez_studio_plan_interrupted_after_prims
        "world_build_rez_studio_plan_interrupted_before_linking" -> R.plurals.world_build_rez_studio_plan_interrupted_before_linking
        "world_build_rez_studio_plan_interrupted_resumable_summary" -> R.plurals.world_build_rez_studio_plan_interrupted_resumable_summary
        "world_build_rez_studio_plan_interrupted_summary" -> R.plurals.world_build_rez_studio_plan_interrupted_summary
        "world_build_rez_studio_plan_local_texture_count" -> R.plurals.world_build_rez_studio_plan_local_texture_count
        "world_build_rez_studio_plan_parse_root_index_out_of_range" -> R.plurals.world_build_rez_studio_plan_parse_root_index_out_of_range
        "world_build_rez_studio_plan_pbr_material_count" -> R.plurals.world_build_rez_studio_plan_pbr_material_count
        "world_build_rez_studio_plan_prim_count" -> R.plurals.world_build_rez_studio_plan_prim_count
        "world_build_rez_studio_plan_reconciled_summary" -> R.plurals.world_build_rez_studio_plan_reconciled_summary
        "world_build_rez_studio_plan_removed_prims_count" -> R.plurals.world_build_rez_studio_plan_removed_prims_count
        "world_build_rez_studio_plan_update_in_place_count" -> R.plurals.world_build_rez_studio_plan_update_in_place_count
        "world_build_rez_studio_plan_warning_failed_materials" -> R.plurals.world_build_rez_studio_plan_warning_failed_materials
        "world_build_rez_studio_plan_warning_failed_media" -> R.plurals.world_build_rez_studio_plan_warning_failed_media
        "world_build_rez_studio_plan_warning_skipped_flag_finalizations" -> R.plurals.world_build_rez_studio_plan_warning_skipped_flag_finalizations
        "world_build_rez_studio_plan_warning_skipped_linksets" -> R.plurals.world_build_rez_studio_plan_warning_skipped_linksets
        "world_build_rez_studio_plan_warning_unconfirmed_delinks" -> R.plurals.world_build_rez_studio_plan_warning_unconfirmed_delinks
        "world_build_rez_studio_plan_warning_unconfirmed_linksets" -> R.plurals.world_build_rez_studio_plan_warning_unconfirmed_linksets
        "world_build_studio_align_planar_applied_status" -> R.plurals.world_build_studio_align_planar_applied_status
        "world_build_studio_bulk_content_perms_modifiable_prims" -> R.plurals.world_build_studio_bulk_content_perms_modifiable_prims
        "world_build_studio_bulk_content_perms_progress" -> R.plurals.world_build_studio_bulk_content_perms_progress
        "world_build_studio_copying_items" -> R.plurals.world_build_studio_copying_items
        "world_build_studio_copying_wearing_items" -> R.plurals.world_build_studio_copying_wearing_items
        "world_build_studio_linked_prims" -> R.plurals.world_build_studio_linked_prims
        "world_build_studio_moving_items" -> R.plurals.world_build_studio_moving_items
        "world_build_studio_moving_wearing_items" -> R.plurals.world_build_studio_moving_wearing_items
        "world_build_studio_outliner_scene_summary" -> R.plurals.world_build_studio_outliner_scene_summary
        "world_build_studio_outliner_search_placeholder" -> R.plurals.world_build_studio_outliner_search_placeholder
        "world_build_studio_preflight_fix_all_confirm_message" -> R.plurals.world_build_studio_preflight_fix_all_confirm_message
        "world_build_studio_preflight_fix_all_status" -> R.plurals.world_build_studio_preflight_fix_all_status
        "world_build_studio_preflight_leak_alert" -> R.plurals.world_build_studio_preflight_leak_alert
        "world_build_studio_scripts_recompile_cancelled_summary" -> R.plurals.world_build_studio_scripts_recompile_cancelled_summary
        "world_build_studio_scripts_recompile_progress" -> R.plurals.world_build_studio_scripts_recompile_progress
        "world_build_studio_scripts_recompile_subtitle" -> R.plurals.world_build_studio_scripts_recompile_subtitle
        "world_build_studio_scripts_reset_all_confirm_message" -> R.plurals.world_build_studio_scripts_reset_all_confirm_message
        "world_build_studio_scripts_reset_all_status" -> R.plurals.world_build_studio_scripts_reset_all_status
        "world_build_studio_scripts_run_all_status" -> R.plurals.world_build_studio_scripts_run_all_status
        "world_build_studio_scripts_stop_all_confirm_message" -> R.plurals.world_build_studio_scripts_stop_all_confirm_message
        "world_build_studio_scripts_stop_all_status" -> R.plurals.world_build_studio_scripts_stop_all_status
        "world_build_studio_selection_summary" -> R.plurals.world_build_studio_selection_summary
        "world_build_studio_swatch_clear_confirm_message" -> R.plurals.world_build_studio_swatch_clear_confirm_message
        "world_build_studio_swatch_count_format" -> R.plurals.world_build_studio_swatch_count_format
        "world_lsl_preproc_diag_output_size_limit_exceeded" -> R.plurals.world_lsl_preproc_diag_output_size_limit_exceeded
        "world_oxp_backup_cancelled_summary" -> R.plurals.world_oxp_backup_cancelled_summary
        "world_oxp_backup_failed_downloads_assets" -> R.plurals.world_oxp_backup_failed_downloads_assets
        "world_oxp_backup_failed_downloads_contents" -> R.plurals.world_oxp_backup_failed_downloads_contents
        "world_oxp_backup_failed_summary" -> R.plurals.world_oxp_backup_failed_summary
        "world_oxp_backup_interrupted_summary" -> R.plurals.world_oxp_backup_interrupted_summary
        "world_oxp_backup_limit_exceeded_summary" -> R.plurals.world_oxp_backup_limit_exceeded_summary
        "world_oxp_count_materials" -> R.plurals.world_oxp_count_materials
        "world_oxp_count_notecards" -> R.plurals.world_oxp_count_notecards
        "world_oxp_count_prims" -> R.plurals.world_oxp_count_prims
        "world_oxp_count_scripts" -> R.plurals.world_oxp_count_scripts
        "world_oxp_count_sounds" -> R.plurals.world_oxp_count_sounds
        "world_oxp_count_textures" -> R.plurals.world_oxp_count_textures
        "world_oxp_fragment_assets" -> R.plurals.world_oxp_fragment_assets
        "world_oxp_fragment_assets_ratio" -> R.plurals.world_oxp_fragment_assets_ratio
        "world_oxp_fragment_bundled_assets" -> R.plurals.world_oxp_fragment_bundled_assets
        "world_oxp_fragment_contents" -> R.plurals.world_oxp_fragment_contents
        "world_oxp_fragment_contents_ratio" -> R.plurals.world_oxp_fragment_contents_ratio
        "world_oxp_fragment_items" -> R.plurals.world_oxp_fragment_items
        "world_oxp_fragment_linked_prims" -> R.plurals.world_oxp_fragment_linked_prims
        "world_oxp_fragment_prims" -> R.plurals.world_oxp_fragment_prims
        "world_oxp_fragment_prims_ratio" -> R.plurals.world_oxp_fragment_prims_ratio
        "world_oxp_fragment_restricted_assets" -> R.plurals.world_oxp_fragment_restricted_assets
        "world_oxp_fragment_restricted_contents" -> R.plurals.world_oxp_fragment_restricted_contents
        "world_oxp_fragment_uploads" -> R.plurals.world_oxp_fragment_uploads
        "world_oxp_import_failed_summary" -> R.plurals.world_oxp_import_failed_summary
        "world_parcel_highlight_banner_default" -> R.plurals.world_parcel_highlight_banner_default
        "world_parcel_highlight_banner_label_objects" -> R.plurals.world_parcel_highlight_banner_label_objects
        "world_poser_modified_badge_legend" -> R.plurals.world_poser_modified_badge_legend
        "world_script_debug_line_count" -> R.plurals.world_script_debug_line_count
        "blacklist_summary_permanent_count" -> R.plurals.blacklist_summary_permanent_count
        "bom_layer_clear_slot_confirm_message" -> R.plurals.bom_layer_clear_slot_confirm_message
        "chat_ai_digest_mentions_badge" -> R.plurals.chat_ai_digest_mentions_badge
        "chat_ai_digest_slurls_badge" -> R.plurals.chat_ai_digest_slurls_badge
        "commerce_grid_search_members_count" -> R.plurals.commerce_grid_search_members_count
        "commerce_upload_faces_count" -> R.plurals.commerce_upload_faces_count
        "commerce_upload_materials_count" -> R.plurals.commerce_upload_materials_count
        "commerce_upload_notice_packaged_mesh" -> R.plurals.commerce_upload_notice_packaged_mesh
        "commerce_wishlist_trash_complete" -> R.plurals.commerce_wishlist_trash_complete
        "group_bulk_protected_skipped_warning" -> FeatureSocialR.plurals.group_bulk_protected_skipped_warning
        "group_member_count" -> FeatureSocialR.plurals.group_member_count
        "group_role_abilities_count" -> R.plurals.group_role_abilities_count
        "group_role_abilities_overflow_chip" -> R.plurals.group_role_abilities_overflow_chip
        "group_role_abilities_search_placeholder" -> R.plurals.group_role_abilities_search_placeholder
        "group_role_count_badge" -> FeatureSocialR.plurals.group_role_count_badge
        "inventory_clipboard_copied_link_only_many" -> R.plurals.inventory_clipboard_copied_link_only_many
        "inventory_clipboard_copied_many" -> R.plurals.inventory_clipboard_copied_many
        "inventory_clipboard_count" -> R.plurals.inventory_clipboard_count
        "inventory_clipboard_pasted_link_many" -> R.plurals.inventory_clipboard_pasted_link_many
        "inventory_clipboard_pasted_link_partial" -> R.plurals.inventory_clipboard_pasted_link_partial
        "inventory_clipboard_pasted_many" -> R.plurals.inventory_clipboard_pasted_many
        "inventory_demo_trash_dialog_body" -> FeatureInventoryR.plurals.inventory_demo_trash_dialog_body
        "inventory_demo_trash_dialog_skipped_worn" -> FeatureInventoryR.plurals.inventory_demo_trash_dialog_skipped_worn
        "inventory_filters_active_cd" -> FeatureInventoryR.plurals.inventory_filters_active_cd
        "inventory_folder_item_count" -> FeatureInventoryR.plurals.inventory_folder_item_count
        "inventory_indexed_count" -> FeatureInventoryR.plurals.inventory_indexed_count
        "link_manager_picker_cap_notice" -> R.plurals.link_manager_picker_cap_notice
        "notif_unread_messages_count" -> FeatureSocialR.plurals.notif_unread_messages_count
        "offline_hub_field_notes_pin_count_format" -> R.plurals.offline_hub_field_notes_pin_count_format
        "offline_hub_journal_photo_count" -> R.plurals.offline_hub_journal_photo_count
        "offline_outbox_banner_subtitle" -> R.plurals.offline_outbox_banner_subtitle
        "outfits_attachment_budget_count" -> R.plurals.outfits_attachment_budget_count
        "performance_deck_tip_count" -> R.plurals.performance_deck_tip_count
        "qr_nfc_error_too_small" -> R.plurals.qr_nfc_error_too_small
        "quick_routines_step_count" -> R.plurals.quick_routines_step_count
        "quick_routines_step_count_running" -> R.plurals.quick_routines_step_count_running
        "settings_outfit_bom_dialogs_wearables_count" -> R.plurals.settings_outfit_bom_dialogs_wearables_count
        "settings_outfits_appearance_shape_search_placeholder" -> R.plurals.settings_outfits_appearance_shape_search_placeholder
        "settings_outfits_hero_hud_count" -> R.plurals.settings_outfits_hero_hud_count
        "settings_outfits_hero_worn_count" -> R.plurals.settings_outfits_hero_worn_count
        "shell_bug_report_lod_face_s_v_t" -> R.plurals.shell_bug_report_lod_face_s_v_t
        "shell_dest_oar_imported" -> R.plurals.shell_dest_oar_imported
        "shell_dest_oar_imported_with_skipped" -> R.plurals.shell_dest_oar_imported_with_skipped
        "social_profile_group_members" -> R.plurals.social_profile_group_members
        "spatial_pin_import_title_pack" -> R.plurals.spatial_pin_import_title_pack
        "texture_console_truncated_notice" -> R.plurals.texture_console_truncated_notice
        "world_action_arc_label" -> R.plurals.world_action_arc_label
        "world_action_arc_label_jellydoll" -> R.plurals.world_action_arc_label_jellydoll
        "world_hud_stats_particles" -> R.plurals.world_hud_stats_particles
        "world_inspector_status_scripts_reset" -> R.plurals.world_inspector_status_scripts_reset
        "world_lsl_script_editor_local_lint_banner_title" -> R.plurals.world_lsl_script_editor_local_lint_banner_title
        "world_minimap_blocked_count" -> R.plurals.world_minimap_blocked_count
        "world_minimap_friend_count" -> R.plurals.world_minimap_friend_count
        "world_minimap_nearby_avatars" -> FeatureWorldToolsR.plurals.world_minimap_nearby_avatars
        "world_outfit_lookbook_item_count" -> R.plurals.world_outfit_lookbook_item_count
        "world_world_ao_animation_count" -> R.plurals.world_world_ao_animation_count
        "world_world_ao_slot_count" -> R.plurals.world_world_ao_slot_count
        "outfits_tags_overflow_cd" -> R.plurals.outfits_tags_overflow_cd
        "world_parcel_highlight_banner_label_prims" -> R.plurals.world_parcel_highlight_banner_label_prims
        "world_build_floorplan_canvas_state" -> FeatureBuildStudioR.plurals.world_build_floorplan_canvas_state
        "world_build_floorplan_export_success" -> FeatureBuildStudioR.plurals.world_build_floorplan_export_success
        "world_build_floorplan_preflight_linkset_limit_exceeded" -> FeatureBuildStudioR.plurals.world_build_floorplan_preflight_linkset_limit_exceeded
        "world_build_floorplan_preflight_parcel_capacity_exceeded" -> FeatureBuildStudioR.plurals.world_build_floorplan_preflight_parcel_capacity_exceeded
        else -> 0
    }

    @DrawableRes
    fun resolveDrawableRes(name: String): Int = 0

    @DrawableRes
    fun resolveMipmapRes(name: String): Int = 0
}
