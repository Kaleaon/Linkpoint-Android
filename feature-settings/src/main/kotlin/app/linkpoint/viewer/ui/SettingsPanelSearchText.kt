package app.linkpoint.viewer.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.linkpoint.viewer.ui.components.viewerPluralStringResource
import app.linkpoint.viewer.ui.components.viewerStringResource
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
fun settingsPanelSearchText(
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
            viewerStringResource("settings_appearance_mode_light", "Light"),
            viewerStringResource("settings_appearance_mode_dark", "Dark"),
            viewerStringResource("settings_appearance_crt_on", "CRT On"),
            viewerStringResource("settings_appearance_crt_off", "CRT Off"),
        ).joinToString(" "),
        SETTINGS_DISPLAY_ACCESSIBILITY_PANEL_KEY to listOf(
            viewerStringResource("settings_display_accessibility_subtitle_default", "Standard density · Default text"),
            viewerStringResource("settings_color_vision_section_title", "Color-Vision Mode"),
            viewerStringResource("settings_color_vision_mode_protanopia", "Protanopia"),
            viewerStringResource("settings_color_vision_mode_deuteranopia", "Deuteranopia"),
            viewerStringResource("settings_color_vision_mode_tritanopia", "Tritanopia"),
            viewerStringResource("settings_dyslexia_reading_mode_title", "Dyslexia Reading Mode"),
            viewerStringResource("settings_compact_density_title", "Compact density mode"),
            viewerStringResource("settings_large_type_title", "Large type"),
            viewerStringResource("settings_desktop_floaters_title", "Desktop floaters"),
            viewerStringResource("settings_reduce_motion", "Reduce motion"),
        ).joinToString(" "),
        SETTINGS_LANGUAGE_PANEL_KEY to
            viewerStringResource("settings_language_system_default_summary", "System default (%1\$s)", ""),
        SETTINGS_DISPLAY_NAME_PANEL_KEY to listOf(
            viewerStringResource("social_display_name_format_display_and_username", "Display Name (username)"),
            viewerStringResource("social_display_name_format_display_only", "Display Name only"),
            viewerStringResource("social_display_name_format_legacy_only", "Legacy username only"),
        ).joinToString(" "),
        SETTINGS_AVATAR_NAMEPLATES_PANEL_KEY to settingsAvatarNameplatesSearchText(),
        SETTINGS_CHAT_BEHAVIOR_PANEL_KEY to listOf(
            viewerStringResource("settings_chat_behavior_subtitle_default", "Typing & bubbles off"),
            viewerStringResource("settings_chat_behavior_subtitle_typing", "Typing indicators"),
            viewerStringResource("settings_chat_behavior_subtitle_bubbles", "Overhead bubbles"),
            viewerStringResource("settings_chat_behavior_subtitle_auto_replace", "Auto-replace"),
            viewerStringResource("settings_chat_behavior_subtitle_dictation", "Auto-send dictation"),
            viewerStringResource("settings_chat_display_section_title", "Chat Display"),
            viewerStringResource("settings_chat_font_size_label", "Chat font size"),
            viewerStringResource("settings_chat_dyslexia_shortcut_title", "Dyslexia Reading Mode"),
            viewerStringResource("settings_show_chat_timestamps_title", "Show chat timestamps"),
            viewerStringResource("settings_show_chat_timestamp_seconds_title", "Show seconds in timestamps"),
            viewerStringResource("settings_anti_spam_section_title", "Anti-Spam Protection"),
            viewerStringResource("settings_anti_spam_enabled_title", "Enable anti-spam protection"),
            viewerStringResource("settings_anti_spam_unblock_all_button", "Unblock All Spam"),
        ).joinToString(" "),
        SETTINGS_KEYWORD_ALERTS_PANEL_KEY to
            viewerStringResource("settings_keyword_alerts_subtitle", "Highlight mentions and bypass muted channels"),
        SETTINGS_NOTIFICATIONS_PANEL_KEY to listOf(
            viewerPluralStringResource("settings_notifications_panel_subtitle", "%1\$d of %2\$d channel active", "%1\$d of %2\$d channels active", 2, 0, 2),
            viewerStringResource("settings_notifications_panel_subtitle_blocked", "Blocked in Android settings"),
        ).joinToString(" "),
        SETTINGS_CONNECTION_PANEL_KEY to listOf(
            viewerStringResource("settings_connection_subtitle_reconnect_on", "Auto-reconnect on"),
            viewerStringResource("settings_connection_subtitle_reconnect_off", "Auto-reconnect off"),
            viewerStringResource("settings_connection_subtitle_battery_unrestricted", "Battery Unrestricted"),
            viewerStringResource("settings_connection_subtitle_battery_optimized", "Battery Optimized"),
            viewerStringResource("settings_connection_subtitle_battery_restricted", "Battery Restricted"),
            viewerStringResource("settings_connection_subtitle_exact_alarm_allowed", "Alarms allowed"),
            viewerStringResource("settings_connection_subtitle_exact_alarm_restricted", "Alarms restricted"),
        ).joinToString(" "),
        SETTINGS_MATURITY_PANEL_KEY to listOf(
            viewerStringResource("settings_maturity_subtitle_current_max", "%1\$s · Eligible up to %2\$s", "", ""),
            viewerStringResource("settings_maturity_subtitle_current_only", "Active: %1\$s", ""),
            viewerStringResource("settings_maturity_subtitle_unavailable", "Unavailable on this grid"),
        ).joinToString(" "),
        SETTINGS_AUDIO_VOICE_PANEL_KEY to listOf(
            viewerStringResource("settings_audio_voice_subtitle_active", "Master %1\$d%% · Spatial audio on", 0),
            viewerStringResource("settings_audio_voice_subtitle_spatial_off", "Master %1\$d%% · Spatial audio off", 0),
            viewerStringResource("settings_audio_voice_subtitle_muted", "Master 0% · Muted"),
        ).joinToString(" "),
        SETTINGS_VOICE_SHORTCUTS_PANEL_KEY to listOf(
            viewerStringResource("settings_voice_shortcuts_subtitle_synced", "Google Assistant · %1\$d dynamic synced", 0),
            viewerStringResource("settings_voice_shortcuts_subtitle_ready", "Google Assistant · Ready to sync"),
            viewerStringResource("settings_voice_shortcuts_subtitle_paused", "Google Assistant · Dynamic sync paused"),
            viewerStringResource("settings_voice_shortcuts_sync_dynamic_title", "Sync dynamic shortcuts"),
            viewerStringResource("settings_voice_shortcuts_confirm_routines_title", "Confirm before running routines"),
        ).joinToString(" "),
        SETTINGS_GRAPHICS_PANEL_KEY to graphicsLabel,
        SETTINGS_CONTROLS_PANEL_KEY to listOf(
            viewerStringResource("settings_controls_subtitle_gamepad", "%1\$s · %2\$s Gamepad", "", ""),
            viewerStringResource("settings_controls_subtitle_haptics_active", "Tactile haptics active · %1\$s SL Controls", ""),
            viewerStringResource("settings_controls_subtitle_haptics_off", "Tactile haptics off · %1\$s SL Controls", ""),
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
            viewerStringResource("settings_lsl_preproc_subtitle_enabled", "Enabled"),
            viewerStringResource("settings_lsl_preproc_subtitle_disabled", "Disabled"),
        ).joinToString(" "),
        SETTINGS_LOCAL_REGION_PANEL_KEY to listOf(
            viewerStringResource("settings_local_region_status_idle", "Host the fixed Linkpoint single-region sandbox"),
            viewerStringResource("settings_local_region_status_starting", "Starting the single-region simulator"),
            viewerStringResource("settings_local_region_status_hosting_lan", "Running · visitors on this Wi-Fi/LAN can join"),
            viewerStringResource("settings_local_region_status_hosting_device", "Running · this device only"),
            viewerStringResource("settings_local_region_status_failed", "Could not start · %1\$s", ""),
        ).joinToString(" "),
        SETTINGS_SECURITY_PANEL_KEY to listOf(
            viewerStringResource("settings_security_subtitle_unavailable", "No biometric or screen lock enrolled"),
            viewerStringResource("settings_security_subtitle_payments_all", "Payments (all L\$)"),
            viewerStringResource("settings_security_subtitle_payments_threshold", "Payments (≥ L\$ %1\$d)", 0),
            viewerStringResource("settings_security_subtitle_saved_accounts", "Saved accounts"),
            viewerStringResource("settings_security_subtitle_off", "Biometric confirmation off"),
            viewerStringResource("settings_clear_history_title", "Clear History"),
        ).joinToString(" "),
        SETTINGS_FIREBASE_ACCOUNT_PANEL_KEY to
            viewerStringResource("firebase_account_subtitle", "Email, Google, and cloud profile"),
        SETTINGS_BACKUP_RESTORE_RESET_PANEL_KEY to
            viewerStringResource("settings_backup_panel_subtitle", "Export, selectively restore, or reset viewer settings without touching saved passwords or device keys"),
        SETTINGS_DIAGNOSTICS_PANEL_KEY to diagnosticsSubtitle,
    )
    val categories = SETTINGS_PANEL_DESCRIPTORS.associate { descriptor ->
        descriptor.key to stringResource(descriptor.category.titleRes)
    }
    return subtitles to categories
}
