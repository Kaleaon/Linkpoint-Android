package app.linkpoint.viewer.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import app.linkpoint.viewer.R

/**
 * Searchable header text for every settings panel: the displayed
 * subtitle vocabulary (all state variants, so a word visible in any
 * state finds its panel) plus the localized category name beside the
 * English enum name [filterSettingsPanels] already appends. Dynamic
 * subtitles computed in [SettingsScreen] are passed in; the rest are
 * resolved here from the same string resources the panels display,
 * with blank format arguments where only the template words matter.
 * Kept outside [SettingsScreen] so its composable-size ceiling holds.
 */
@Composable
internal fun settingsPanelSearchText(
    brandSubtitle: String,
    graphicsLabel: String,
    lovenseSubtitle: String,
    advancedSubtitle: String,
    diagnosticsSubtitle: String,
): Pair<Map<String, String>, Map<String, String>> {
    val subtitles = mapOf(
        SETTINGS_BRAND_HEADER_KEY to brandSubtitle,
        SETTINGS_APPEARANCE_PANEL_KEY to listOf(
            brandSubtitle,
            stringResource(R.string.settings_appearance_mode_light),
            stringResource(R.string.settings_appearance_mode_dark),
            stringResource(R.string.settings_appearance_crt_on),
            stringResource(R.string.settings_appearance_crt_off),
        ).joinToString(" "),
        SETTINGS_DISPLAY_ACCESSIBILITY_PANEL_KEY to listOf(
            stringResource(R.string.settings_display_accessibility_subtitle_default),
            stringResource(R.string.settings_color_vision_section_title),
            stringResource(R.string.settings_color_vision_mode_protanopia),
            stringResource(R.string.settings_color_vision_mode_deuteranopia),
            stringResource(R.string.settings_color_vision_mode_tritanopia),
            stringResource(R.string.settings_dyslexia_reading_mode_title),
            stringResource(R.string.settings_compact_density_title),
            stringResource(R.string.settings_large_type_title),
            stringResource(R.string.settings_desktop_floaters_title),
            stringResource(R.string.settings_reduce_motion),
        ).joinToString(" "),
        SETTINGS_LANGUAGE_PANEL_KEY to
            stringResource(R.string.settings_language_system_default_summary, ""),
        SETTINGS_DISPLAY_NAME_PANEL_KEY to listOf(
            stringResource(R.string.social_display_name_format_display_and_username),
            stringResource(R.string.social_display_name_format_display_only),
            stringResource(R.string.social_display_name_format_legacy_only),
        ).joinToString(" "),
        SETTINGS_AVATAR_NAMEPLATES_PANEL_KEY to settingsAvatarNameplatesSearchText(),
        SETTINGS_CHAT_BEHAVIOR_PANEL_KEY to listOf(
            stringResource(R.string.settings_chat_behavior_subtitle_default),
            stringResource(R.string.settings_chat_behavior_subtitle_typing),
            stringResource(R.string.settings_chat_behavior_subtitle_bubbles),
            stringResource(R.string.settings_chat_behavior_subtitle_auto_replace),
            stringResource(R.string.settings_chat_behavior_subtitle_dictation),
            stringResource(R.string.settings_chat_display_section_title),
            stringResource(R.string.settings_chat_font_size_label),
            stringResource(R.string.settings_chat_dyslexia_shortcut_title),
            stringResource(R.string.settings_show_chat_timestamps_title),
            stringResource(R.string.settings_show_chat_timestamp_seconds_title),
            stringResource(R.string.settings_anti_spam_section_title),
            stringResource(R.string.settings_anti_spam_enabled_title),
            stringResource(R.string.settings_anti_spam_unblock_all_button),
        ).joinToString(" "),
        SETTINGS_KEYWORD_ALERTS_PANEL_KEY to
            stringResource(R.string.settings_keyword_alerts_subtitle),
        SETTINGS_NOTIFICATIONS_PANEL_KEY to listOf(
            pluralStringResource(R.plurals.settings_notifications_panel_subtitle, 2, 0, 2),
            stringResource(R.string.settings_notifications_panel_subtitle_blocked),
        ).joinToString(" "),
        SETTINGS_CONNECTION_PANEL_KEY to listOf(
            stringResource(R.string.settings_connection_subtitle_reconnect_on),
            stringResource(R.string.settings_connection_subtitle_reconnect_off),
            stringResource(R.string.settings_connection_subtitle_battery_unrestricted),
            stringResource(R.string.settings_connection_subtitle_battery_optimized),
            stringResource(R.string.settings_connection_subtitle_battery_restricted),
            stringResource(R.string.settings_connection_subtitle_exact_alarm_allowed),
            stringResource(R.string.settings_connection_subtitle_exact_alarm_restricted),
        ).joinToString(" "),
        SETTINGS_MATURITY_PANEL_KEY to listOf(
            stringResource(R.string.settings_maturity_subtitle_current_max, "", ""),
            stringResource(R.string.settings_maturity_subtitle_current_only, ""),
            stringResource(R.string.settings_maturity_subtitle_unavailable),
        ).joinToString(" "),
        SETTINGS_AUDIO_VOICE_PANEL_KEY to listOf(
            stringResource(R.string.settings_audio_voice_subtitle_active, 0),
            stringResource(R.string.settings_audio_voice_subtitle_spatial_off, 0),
            stringResource(R.string.settings_audio_voice_subtitle_muted),
        ).joinToString(" "),
        SETTINGS_VOICE_SHORTCUTS_PANEL_KEY to listOf(
            stringResource(R.string.settings_voice_shortcuts_subtitle_synced, 0),
            stringResource(R.string.settings_voice_shortcuts_subtitle_ready),
            stringResource(R.string.settings_voice_shortcuts_subtitle_paused),
            stringResource(R.string.settings_voice_shortcuts_sync_dynamic_title),
            stringResource(R.string.settings_voice_shortcuts_confirm_routines_title),
        ).joinToString(" "),
        SETTINGS_GRAPHICS_PANEL_KEY to graphicsLabel,
        SETTINGS_CONTROLS_PANEL_KEY to listOf(
            stringResource(R.string.settings_controls_subtitle_gamepad, "", ""),
            stringResource(R.string.settings_controls_subtitle_haptics_active, ""),
            stringResource(R.string.settings_controls_subtitle_haptics_off, ""),
        ).joinToString(" "),
        SETTINGS_HUD_OVERLAY_LAYOUT_PANEL_KEY to
            stringResource(R.string.hud_layout_panel_subtitle, 0, 0, 0, 0),
        SETTINGS_NAVIGATION_LAYOUT_PANEL_KEY to
            pluralStringResource(
                R.plurals.settings_nav_layout_panel_subtitle,
                12,
                12,
                12,
                stringResource(R.string.settings_nav_layout_preset_default),
            ),
        SETTINGS_CHAT_TRANSLATION_PANEL_KEY to
            pluralStringResource(R.plurals.settings_chat_translation_subtitle, 2, "", 2),
        SETTINGS_CHAT_INTELLIGENCE_PANEL_KEY to listOf(
            stringResource(R.string.settings_chat_ai_capability_aicore),
            stringResource(R.string.settings_chat_ai_capability_downloadable),
            stringResource(R.string.settings_chat_ai_capability_downloading),
            stringResource(R.string.settings_chat_ai_capability_extractive),
        ).joinToString(" "),
        SETTINGS_LOVENSE_PANEL_KEY to lovenseSubtitle,
        SETTINGS_ADVANCED_PANEL_KEY to advancedSubtitle,
        SETTINGS_BUILD_LSL_PREPROCESSOR_PANEL_KEY to listOf(
            stringResource(R.string.settings_lsl_preproc_subtitle_enabled),
            stringResource(R.string.settings_lsl_preproc_subtitle_disabled),
        ).joinToString(" "),
        SETTINGS_LOCAL_REGION_PANEL_KEY to listOf(
            stringResource(R.string.settings_local_region_status_idle),
            stringResource(R.string.settings_local_region_status_starting),
            stringResource(R.string.settings_local_region_status_hosting_lan),
            stringResource(R.string.settings_local_region_status_hosting_device),
            stringResource(R.string.settings_local_region_status_failed, ""),
        ).joinToString(" "),
        SETTINGS_SECURITY_PANEL_KEY to listOf(
            stringResource(R.string.settings_security_subtitle_unavailable),
            stringResource(R.string.settings_security_subtitle_payments_all),
            stringResource(R.string.settings_security_subtitle_payments_threshold, 0),
            stringResource(R.string.settings_security_subtitle_saved_accounts),
            stringResource(R.string.settings_security_subtitle_off),
            stringResource(R.string.settings_clear_history_title),
        ).joinToString(" "),
        SETTINGS_FIREBASE_ACCOUNT_PANEL_KEY to
            stringResource(R.string.firebase_account_subtitle),
        SETTINGS_BACKUP_RESTORE_RESET_PANEL_KEY to
            stringResource(R.string.settings_backup_panel_subtitle),
        SETTINGS_DIAGNOSTICS_PANEL_KEY to diagnosticsSubtitle,
    )
    val categories = SETTINGS_PANEL_DESCRIPTORS.associate { descriptor ->
        descriptor.key to stringResource(descriptor.category.titleRes)
    }
    return subtitles to categories
}
