package app.linkpoint.viewer.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.ui.components.viewerPluralStringResource
import app.linkpoint.viewer.ui.components.viewerStringResource
import app.linkpoint.feature.settings.R as FeatureSettingsR
data class SettingsPanelSearchText(
    val subtitles: Map<String, String>,
    val sectionTitles: Map<String, String>,
    val categories: Map<String, String>,
)

/**
 * Searchable header and child-section text for every settings panel: the displayed
 * subtitle vocabulary (all state variants, so a word visible in any
 * state finds its panel), declarative child section titles from
 * [SettingsPanelDescriptor.sectionTitleResIds], plus the localized category name beside the
 * English enum name [filterSettingsPanels] already appends. Dynamic
 * subtitles computed in [SettingsScreen] are passed in; the rest are
 * resolved here from the same string resources the panels display,
 * with blank format arguments where only the template words matter.
 * Kept outside [SettingsScreen] so its composable-size ceiling holds.
 */
@Composable
fun settingsPanelSearchText(
    brandSubtitle: String,
    graphicsLabel: String,
    lovenseSubtitle: String,
    advancedSubtitle: String,
    diagnosticsSubtitle: String,
): SettingsPanelSearchText {
    val subtitles = mapOf(
        SETTINGS_BRAND_HEADER_KEY to brandSubtitle,
        SETTINGS_APPEARANCE_PANEL_KEY to listOf(
            brandSubtitle,
            stringResource(FeatureSettingsR.string.settings_appearance_mode_light),
            stringResource(FeatureSettingsR.string.settings_appearance_mode_dark),
            viewerStringResource("settings_appearance_crt_on", "CRT On"),
            viewerStringResource("settings_appearance_crt_off", "CRT Off"),
        ).joinToString(" "),
        SETTINGS_DISPLAY_ACCESSIBILITY_PANEL_KEY to listOf(
            stringResource(FeatureSettingsR.string.settings_display_accessibility_subtitle_default),
            stringResource(FeatureSettingsR.string.settings_color_vision_section_title),
            stringResource(FeatureSettingsR.string.settings_color_vision_mode_protanopia),
            viewerStringResource("settings_color_vision_mode_deuteranopia", "Deuteranopia"),
            stringResource(FeatureSettingsR.string.settings_color_vision_mode_tritanopia),
            stringResource(FeatureSettingsR.string.settings_dyslexia_reading_mode_title),
            stringResource(FeatureSettingsR.string.settings_compact_density_title),
            stringResource(FeatureSettingsR.string.settings_large_type_title),
            stringResource(FeatureSettingsR.string.settings_desktop_floaters_title),
            viewerStringResource("settings_reduce_motion", "Reduce motion"),
            stringResource(FeatureSettingsR.string.settings_pause_live_telemetry_title),
            viewerStringResource("world_visual_comfort_title", "Visual Comfort Shield"),
        ).joinToString(" "),
        SETTINGS_LANGUAGE_PANEL_KEY to
            stringResource(FeatureSettingsR.string.settings_language_system_default_summary, ""),
        SETTINGS_DISPLAY_NAME_PANEL_KEY to listOf(
            stringResource(FeatureSettingsR.string.social_display_name_format_display_and_username),
            stringResource(FeatureSettingsR.string.social_display_name_format_display_only),
            stringResource(FeatureSettingsR.string.social_display_name_format_legacy_only),
        ).joinToString(" "),
        SETTINGS_AVATAR_NAMEPLATES_PANEL_KEY to settingsAvatarNameplatesSearchText(),
        SETTINGS_CHAT_BEHAVIOR_PANEL_KEY to listOf(
            stringResource(FeatureSettingsR.string.settings_chat_behavior_subtitle_default),
            stringResource(FeatureSettingsR.string.settings_chat_behavior_subtitle_typing),
            stringResource(FeatureSettingsR.string.settings_chat_typing_sound_title),
            stringResource(FeatureSettingsR.string.settings_chat_behavior_subtitle_bubbles),
            stringResource(FeatureSettingsR.string.settings_chat_behavior_subtitle_auto_replace),
            stringResource(FeatureSettingsR.string.settings_chat_behavior_subtitle_dictation),
            stringResource(FeatureSettingsR.string.settings_chat_display_section_title),
            stringResource(FeatureSettingsR.string.settings_chat_font_size_label),
            stringResource(FeatureSettingsR.string.settings_chat_dyslexia_shortcut_title),
            stringResource(FeatureSettingsR.string.settings_show_chat_timestamps_title),
            stringResource(FeatureSettingsR.string.settings_show_chat_timestamp_seconds_title),
            stringResource(FeatureSettingsR.string.settings_anti_spam_section_title),
            stringResource(FeatureSettingsR.string.settings_anti_spam_enabled_title),
            viewerStringResource("settings_anti_spam_unblock_all_button", "Unblock All Spam"),
        ).joinToString(" "),
        SETTINGS_KEYWORD_ALERTS_PANEL_KEY to
            stringResource(FeatureSettingsR.string.settings_keyword_alerts_subtitle),
        SETTINGS_NOTIFICATIONS_PANEL_KEY to listOf(
            viewerPluralStringResource("settings_notifications_panel_subtitle", "%1\$d of %2\$d channel active", "%1\$d of %2\$d channels active", 2, 0, 2),
            viewerStringResource("settings_notifications_panel_subtitle_blocked", "Blocked in Android settings"),
        ).joinToString(" "),
        SETTINGS_CONNECTION_PANEL_KEY to listOf(
            stringResource(FeatureSettingsR.string.settings_connection_subtitle_reconnect_on),
            stringResource(FeatureSettingsR.string.settings_connection_subtitle_reconnect_off),
            viewerStringResource("settings_connection_subtitle_battery_unrestricted", "Battery Unrestricted"),
            viewerStringResource("settings_connection_subtitle_battery_optimized", "Battery Optimized"),
            viewerStringResource("settings_connection_subtitle_battery_restricted", "Battery Restricted"),
            viewerStringResource("settings_connection_subtitle_exact_alarm_allowed", "Alarms allowed"),
            viewerStringResource("settings_connection_subtitle_exact_alarm_restricted", "Alarms restricted"),
        ).joinToString(" "),
        SETTINGS_CELLULAR_DATA_SAVER_PANEL_KEY to listOf(
            viewerStringResource("settings_cellular_data_saver_mode_off", "Off"),
            stringResource(FeatureSettingsR.string.settings_cellular_data_saver_mode_auto),
            stringResource(FeatureSettingsR.string.settings_cellular_data_saver_mode_always),
            stringResource(FeatureSettingsR.string.settings_cellular_data_saver_badge_active),
            stringResource(FeatureSettingsR.string.settings_cellular_data_saver_badge_standby),
            stringResource(FeatureSettingsR.string.settings_cellular_data_saver_preset_balanced),
            viewerStringResource("settings_cellular_data_saver_preset_strict", "Strict (256 px)"),
            stringResource(FeatureSettingsR.string.settings_cellular_data_saver_preset_ultra),
            stringResource(FeatureSettingsR.string.settings_cellular_data_saver_forecast_label, ""),
        ).joinToString(" "),
        SETTINGS_PROXY_HANDOFF_PANEL_KEY to listOf(
            viewerStringResource("settings_proxy_status_badge_direct", "Direct"),
            stringResource(FeatureSettingsR.string.settings_proxy_status_badge_active),
            stringResource(FeatureSettingsR.string.settings_proxy_status_direct),
            stringResource(FeatureSettingsR.string.settings_proxy_subtitle),
            stringResource(FeatureSettingsR.string.settings_proxy_handoff_subtitle_handoff_on),
            stringResource(FeatureSettingsR.string.settings_proxy_handoff_subtitle_handoff_off),
        ).joinToString(" "),
        SETTINGS_MATURITY_PANEL_KEY to listOf(
            stringResource(FeatureSettingsR.string.settings_maturity_subtitle_current_max, "", ""),
            viewerStringResource("settings_maturity_subtitle_current_only", "Active: %1\$s", ""),
            stringResource(FeatureSettingsR.string.settings_maturity_subtitle_unavailable),
        ).joinToString(" "),
        SETTINGS_AUDIO_VOICE_PANEL_KEY to listOf(
            stringResource(FeatureSettingsR.string.settings_audio_voice_subtitle_active, 0),
            stringResource(FeatureSettingsR.string.settings_audio_voice_subtitle_spatial_off, 0),
            stringResource(FeatureSettingsR.string.settings_audio_voice_subtitle_muted),
        ).joinToString(" "),
        SETTINGS_VOICE_SHORTCUTS_PANEL_KEY to listOf(
            stringResource(FeatureSettingsR.string.settings_voice_shortcuts_subtitle_synced, 0),
            stringResource(FeatureSettingsR.string.settings_voice_shortcuts_subtitle_ready),
            stringResource(FeatureSettingsR.string.settings_voice_shortcuts_subtitle_paused),
            stringResource(FeatureSettingsR.string.settings_voice_shortcuts_sync_dynamic_title),
            stringResource(FeatureSettingsR.string.settings_voice_shortcuts_confirm_routines_title),
        ).joinToString(" "),
        SETTINGS_GRAPHICS_PANEL_KEY to graphicsLabel,
        SETTINGS_CONTROLS_PANEL_KEY to listOf(
            stringResource(FeatureSettingsR.string.settings_controls_subtitle_gamepad, "", ""),
            stringResource(FeatureSettingsR.string.settings_controls_subtitle_haptics_active, ""),
            stringResource(FeatureSettingsR.string.settings_controls_subtitle_haptics_off, ""),
        ).joinToString(" "),
        SETTINGS_HUD_OVERLAY_LAYOUT_PANEL_KEY to
            viewerStringResource("hud_layout_panel_subtitle", "Scale %1\$d%% · Padding H %2\$d%% · T %3\$d%% · B %4\$d%%", 0, 0, 0, 0),
        SETTINGS_NAVIGATION_LAYOUT_PANEL_KEY to
            viewerPluralStringResource(
                "settings_nav_layout_panel_subtitle",
                "%1\$d of %2\$d visible · %3\$s",
                "%1\$d of %2\$d visible · %3\$s",
                12,
                12,
                12,
                viewerStringResource("settings_nav_layout_preset_default", "Default"),
            ),
        SETTINGS_CHAT_TRANSLATION_PANEL_KEY to
            viewerPluralStringResource("settings_chat_translation_subtitle", "Target: %1\$s · %2\$d offline pack installed", "Target: %1\$s · %2\$d offline packs installed", 2, "", 2),
        SETTINGS_CHAT_INTELLIGENCE_PANEL_KEY to listOf(
            viewerStringResource("settings_chat_ai_capability_aicore", "On-device AI (AICore) ready"),
            viewerStringResource("settings_chat_ai_capability_downloadable", "On-device AI model available (using highlights)"),
            viewerStringResource("settings_chat_ai_capability_downloading", "Preparing on-device AI model (using highlights)"),
            viewerStringResource("settings_chat_ai_capability_extractive", "Universal on-device highlights active"),
        ).joinToString(" "),
        SETTINGS_LOVENSE_PANEL_KEY to lovenseSubtitle,
        SETTINGS_ADVANCED_PANEL_KEY to advancedSubtitle,
        SETTINGS_BUILD_LSL_PREPROCESSOR_PANEL_KEY to listOf(
            stringResource(FeatureSettingsR.string.settings_lsl_preproc_subtitle_enabled),
            stringResource(FeatureSettingsR.string.settings_lsl_preproc_subtitle_disabled),
        ).joinToString(" "),
        SETTINGS_LOCAL_REGION_PANEL_KEY to listOf(
            stringResource(FeatureSettingsR.string.settings_local_region_status_idle),
            stringResource(FeatureSettingsR.string.settings_local_region_status_starting),
            stringResource(FeatureSettingsR.string.settings_local_region_status_hosting_lan),
            stringResource(FeatureSettingsR.string.settings_local_region_status_hosting_device),
            viewerStringResource("settings_local_region_status_failed", "Could not start · %1\$s", ""),
        ).joinToString(" "),
        SETTINGS_ACCOUNT_PRIVACY_PANEL_KEY to listOf(
            stringResource(FeatureSettingsR.string.settings_account_privacy_subtitle_disconnected),
            stringResource(FeatureSettingsR.string.settings_account_privacy_subtitle_loading),
            stringResource(FeatureSettingsR.string.settings_account_privacy_subtitle_friends_only),
            stringResource(FeatureSettingsR.string.settings_account_privacy_subtitle_everyone),
            stringResource(FeatureSettingsR.string.settings_account_privacy_subtitle_im_email_on),
            stringResource(FeatureSettingsR.string.settings_account_privacy_subtitle_im_email_off),
            stringResource(FeatureSettingsR.string.settings_account_privacy_online_visibility_title),
            stringResource(FeatureSettingsR.string.settings_account_privacy_im_via_email_title),
        ).joinToString(" "),
        SETTINGS_SECURITY_PANEL_KEY to listOf(
            stringResource(FeatureSettingsR.string.settings_security_subtitle_unavailable),
            stringResource(FeatureSettingsR.string.settings_guest_handoff_subtitle_active),
            stringResource(FeatureSettingsR.string.settings_security_subtitle_payments_all),
            stringResource(FeatureSettingsR.string.settings_security_subtitle_payments_threshold, 0),
            stringResource(FeatureSettingsR.string.settings_security_subtitle_saved_accounts),
            stringResource(FeatureSettingsR.string.settings_security_subtitle_off),
            stringResource(FeatureSettingsR.string.settings_guest_handoff_title),
            stringResource(FeatureSettingsR.string.settings_guest_handoff_screen_pinning_title),
            stringResource(FeatureSettingsR.string.settings_clear_history_title),
        ).joinToString(" "),
        SETTINGS_BACKUP_RESTORE_RESET_PANEL_KEY to
            viewerStringResource("settings_backup_panel_subtitle", "Export, selectively restore, or reset viewer settings without touching saved passwords or device keys"),
        SETTINGS_DIAGNOSTICS_PANEL_KEY to diagnosticsSubtitle,
    )
    val context = LocalContext.current
    val sectionTitles = SETTINGS_PANEL_DESCRIPTORS.associate { descriptor ->
        descriptor.key to descriptor.sectionTitleResIds.map { resId ->
            if (ViewerResourceBridge.isSyntheticFallbackId(resId)) {
                ViewerResourceBridge.resolveStringById(context, resId)
            } else {
                stringResource(resId)
            }
        }.joinToString(" ")
    }
    val categories = SETTINGS_PANEL_DESCRIPTORS.associate { descriptor ->
        descriptor.key to stringResource(descriptor.category.titleRes)
    }
    return SettingsPanelSearchText(
        subtitles = subtitles,
        sectionTitles = sectionTitles,
        categories = categories,
    )
}
