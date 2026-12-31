package app.linkpoint.viewer.ui

import app.linkpoint.viewer.uicomponents.R as UiComponentsR
import app.linkpoint.feature.settings.R as SettingsR
import androidx.annotation.StringRes
import app.linkpoint.viewer.world.GraphicsPreset

enum class SettingsPanelCategory(@StringRes val titleRes: Int) {
    APPEARANCE(SettingsR.string.settings_panel_category_appearance),
    ACCOUNT_SAFETY(SettingsR.string.settings_panel_category_account_safety),
    CHAT_ALERTS(SettingsR.string.settings_panel_category_chat_alerts),
    AUDIO_AND_VOICE(SettingsR.string.settings_panel_category_audio_voice),
    GRAPHICS_CONTROLS(SettingsR.string.settings_panel_category_graphics_controls),
    CONNECTIONS_INTEGRATIONS(SettingsR.string.settings_panel_category_connections_integrations),
    SYSTEM_DATA(SettingsR.string.settings_panel_category_system_data),
}

data class SettingsPanelDescriptor(
    val key: String,
    @StringRes val titleRes: Int,
    @StringRes val keywordsRes: Int = 0,
    val keywords: List<String> = emptyList(),
    val category: SettingsPanelCategory,
    val defaultExpanded: Boolean = true,
    val collapsible: Boolean = true,
)

// Declutter slice 12 (#2444): only the brand header (non-collapsible) and Appearance
// start expanded; every other panel starts collapsed so Settings opens as a scannable
// list of headers. Search, category pills, deep links (openSettingsTargetKey expands
// its target), and header taps still reach every panel body.
val SETTINGS_PANEL_DESCRIPTORS: List<SettingsPanelDescriptor> = listOf(
    SettingsPanelDescriptor(
        key = SETTINGS_BRAND_HEADER_KEY,
        titleRes = SettingsR.string.settings_brand_header_title,
        keywordsRes = SettingsR.string.settings_search_keywords_brand_header,
        keywords = listOf("linkpoint", "overview", "version"),
        category = SettingsPanelCategory.SYSTEM_DATA,
        defaultExpanded = true,
        collapsible = false,
    ),
    SettingsPanelDescriptor(
        key = SETTINGS_APPEARANCE_PANEL_KEY,
        titleRes = SettingsR.string.settings_appearance_panel_title,
        keywordsRes = SettingsR.string.settings_search_keywords_appearance,
        keywords = listOf("appearance", "theme", "palette", "crt"),
        category = SettingsPanelCategory.APPEARANCE,
        defaultExpanded = true,
    ),
    SettingsPanelDescriptor(
        key = SETTINGS_DISPLAY_ACCESSIBILITY_PANEL_KEY,
        titleRes = SettingsR.string.settings_display_accessibility_panel_title,
        keywordsRes = SettingsR.string.settings_search_keywords_display_accessibility,
        keywords = listOf(
            "display",
            "accessibility",
            "density",
            "compact",
            "large",
            "type",
            "floaters",
            "desktop",
            "reduce",
            "motion",
        ),
        category = SettingsPanelCategory.APPEARANCE,
        defaultExpanded = false,
    ),
    SettingsPanelDescriptor(
        key = SETTINGS_NAVIGATION_LAYOUT_PANEL_KEY,
        titleRes = SettingsR.string.settings_nav_layout_panel_title,
        keywordsRes = SettingsR.string.settings_search_keywords_navigation_layout,
        keywords = listOf("navigation", "nav", "tabs", "bar", "reorder", "hide", "layout", "preset"),
        category = SettingsPanelCategory.APPEARANCE,
        defaultExpanded = false,
    ),
    SettingsPanelDescriptor(
        key = SETTINGS_LANGUAGE_PANEL_KEY,
        titleRes = SettingsR.string.settings_language_title,
        keywordsRes = SettingsR.string.settings_search_keywords_language,
        keywords = listOf("language", "locale", "rtl", "english"),
        category = SettingsPanelCategory.APPEARANCE,
        defaultExpanded = false,
    ),
    SettingsPanelDescriptor(
        key = SETTINGS_DISPLAY_NAME_PANEL_KEY,
        titleRes = SettingsR.string.social_display_name_format_title,
        keywordsRes = SettingsR.string.settings_search_keywords_display_name,
        keywords = listOf("display", "name", "username", "legacy", "avatar"),
        category = SettingsPanelCategory.ACCOUNT_SAFETY,
        defaultExpanded = false,
    ),
    settingsAvatarNameplatesPanelDescriptor(),
    SettingsPanelDescriptor(
        key = SETTINGS_CHAT_BEHAVIOR_PANEL_KEY,
        titleRes = SettingsR.string.settings_chat_behavior_panel_title,
        keywordsRes = SettingsR.string.settings_search_keywords_chat_behavior,
        keywords = listOf(
            "chat",
            "dictation",
            "typing",
            "animation",
            "indicator",
            "bubbles",
            "overhead",
            "auto-replace",
            "command",
        ),
        category = SettingsPanelCategory.CHAT_ALERTS,
        defaultExpanded = false,
    ),
    SettingsPanelDescriptor(
        key = SETTINGS_KEYWORD_ALERTS_PANEL_KEY,
        titleRes = SettingsR.string.settings_keyword_alerts_title,
        keywordsRes = SettingsR.string.settings_search_keywords_keyword_alerts,
        keywords = listOf("keyword", "alerts", "chat", "mention"),
        category = SettingsPanelCategory.CHAT_ALERTS,
        defaultExpanded = false,
    ),
    SettingsPanelDescriptor(
        key = SETTINGS_NOTIFICATIONS_PANEL_KEY,
        titleRes = SettingsR.string.settings_notifications_panel_title,
        keywordsRes = SettingsR.string.settings_search_keywords_notifications,
        keywords = listOf("notifications", "alerts", "im", "radar"),
        category = SettingsPanelCategory.CHAT_ALERTS,
        defaultExpanded = false,
    ),
    SettingsPanelDescriptor(
        key = SETTINGS_CONNECTION_PANEL_KEY,
        titleRes = SettingsR.string.settings_connection_panel_title,
        keywordsRes = SettingsR.string.settings_search_keywords_connection,
        keywords = listOf("connection", "connectivity", "reconnect", "wifi", "network", "bandwidth", "throttle", "cache", "alarm", "alarms", "exact", "reminders"),
        category = SettingsPanelCategory.CONNECTIONS_INTEGRATIONS,
        defaultExpanded = false,
    ),
    SettingsPanelDescriptor(
        key = SETTINGS_MATURITY_PANEL_KEY,
        titleRes = SettingsR.string.settings_maturity_title,
        keywordsRes = SettingsR.string.settings_search_keywords_maturity,
        keywords = listOf("maturity", "rating", "general", "moderate", "adult"),
        category = SettingsPanelCategory.ACCOUNT_SAFETY,
        defaultExpanded = false,
    ),
    SettingsPanelDescriptor(
        key = SETTINGS_AUDIO_VOICE_PANEL_KEY,
        titleRes = SettingsR.string.settings_audio_voice_panel_title,
        keywordsRes = SettingsR.string.settings_search_keywords_audio_voice,
        keywords = listOf(
            "audio",
            "volume",
            "mute",
            "voice",
            "spatial",
            "vivox",
            "sound",
            "music",
            "parcel",
            "media",
            "moap",
            "autoplay",
        ),
        category = SettingsPanelCategory.AUDIO_AND_VOICE,
        defaultExpanded = false,
    ),
    SettingsPanelDescriptor(
        key = SETTINGS_VOICE_SHORTCUTS_PANEL_KEY,
        titleRes = SettingsR.string.settings_voice_shortcuts_panel_title,
        keywordsRes = SettingsR.string.settings_search_keywords_voice_shortcuts,
        keywords = listOf(
            "voice",
            "shortcuts",
            "assistant",
            "google",
            "gemini",
            "app actions",
            "hands-free",
            "routine",
            "landmark",
            "mute",
        ),
        category = SettingsPanelCategory.AUDIO_AND_VOICE,
        defaultExpanded = false,
    ),
    SettingsPanelDescriptor(
        key = SETTINGS_GRAPHICS_PANEL_KEY,
        titleRes = SettingsR.string.settings_graphics_panel_title,
        keywordsRes = SettingsR.string.settings_search_keywords_graphics,
        keywords = listOf("graphics", "fps", "shadows", "lod", "filament", "vram", "arc", "xr", "aa"),
        category = SettingsPanelCategory.GRAPHICS_CONTROLS,
        defaultExpanded = false,
    ),
    SettingsPanelDescriptor(
        key = SETTINGS_CONTROLS_PANEL_KEY,
        titleRes = SettingsR.string.settings_controls_panel_title,
        keywordsRes = SettingsR.string.settings_search_keywords_controls,
        keywords = listOf("controls", "gamepad", "controller", "haptics", "rumble"),
        category = SettingsPanelCategory.GRAPHICS_CONTROLS,
        defaultExpanded = false,
    ),
    SettingsPanelDescriptor(
        key = SETTINGS_HUD_OVERLAY_LAYOUT_PANEL_KEY,
        titleRes = SettingsR.string.hud_layout_section_title,
        keywordsRes = SettingsR.string.settings_search_keywords_hud_overlay_layout,
        keywords = listOf("hud", "overlay", "layout", "scale"),
        category = SettingsPanelCategory.GRAPHICS_CONTROLS,
        defaultExpanded = false,
    ),
    SettingsPanelDescriptor(
        key = SETTINGS_CHAT_TRANSLATION_PANEL_KEY,
        titleRes = SettingsR.string.settings_chat_translation_title,
        keywordsRes = SettingsR.string.settings_search_keywords_chat_translation,
        keywords = listOf("chat", "translation", "translate", "ml", "offline"),
        category = SettingsPanelCategory.CHAT_ALERTS,
        defaultExpanded = false,
    ),
    SettingsPanelDescriptor(
        key = SETTINGS_CHAT_INTELLIGENCE_PANEL_KEY,
        titleRes = SettingsR.string.settings_chat_ai_title,
        keywordsRes = SettingsR.string.settings_search_keywords_chat_ai,
        keywords = listOf("chat", "ai", "digest", "summary", "smart", "reply", "aicore"),
        category = SettingsPanelCategory.CHAT_ALERTS,
        defaultExpanded = false,
    ),
    SettingsPanelDescriptor(
        key = SETTINGS_LOVENSE_PANEL_KEY,
        titleRes = SettingsR.string.settings_lovense_panel_title,
        keywordsRes = SettingsR.string.settings_search_keywords_lovense,
        keywords = listOf("lovense", "haptic", "bluetooth", "lan"),
        category = SettingsPanelCategory.CONNECTIONS_INTEGRATIONS,
        defaultExpanded = false,
    ),
    SettingsPanelDescriptor(
        key = SETTINGS_ADVANCED_PANEL_KEY,
        titleRes = SettingsR.string.settings_advanced_rlva_panel_title,
        keywordsRes = SettingsR.string.settings_search_keywords_advanced,
        keywords = listOf("advanced", "rlva", "rlv", "restrained"),
        category = SettingsPanelCategory.CONNECTIONS_INTEGRATIONS,
        defaultExpanded = false,
    ),
    SettingsPanelDescriptor(
        key = SETTINGS_BUILD_LSL_PREPROCESSOR_PANEL_KEY,
        titleRes = SettingsR.string.settings_lsl_preproc_panel_title,
        keywordsRes = SettingsR.string.settings_search_keywords_lsl_preprocessor,
        keywords = listOf("build", "lsl", "script", "preprocessor", "include", "switch", "lazy", "optimizer"),
        category = SettingsPanelCategory.SYSTEM_DATA,
        defaultExpanded = false,
    ),
    SettingsPanelDescriptor(
        key = SETTINGS_LOCAL_REGION_PANEL_KEY,
        titleRes = SettingsR.string.settings_local_region_panel_title,
        keywordsRes = SettingsR.string.settings_search_keywords_local_region,
        keywords = listOf("local", "region", "sandbox", "opensim", "lan", "grid"),
        category = SettingsPanelCategory.CONNECTIONS_INTEGRATIONS,
        defaultExpanded = false,
    ),
    SettingsPanelDescriptor(
        key = SETTINGS_SECURITY_PANEL_KEY,
        titleRes = SettingsR.string.settings_security_panel_title,
        keywordsRes = SettingsR.string.settings_search_keywords_security,
        keywords = listOf("security", "biometric", "linden", "payment", "privacy", "clear history", "cookies", "transcripts"),
        category = SettingsPanelCategory.ACCOUNT_SAFETY,
        defaultExpanded = false,
    ),
    SettingsPanelDescriptor(
        key = SETTINGS_FIREBASE_ACCOUNT_PANEL_KEY,
        titleRes = SettingsR.string.firebase_account_title,
        keywordsRes = SettingsR.string.settings_search_keywords_firebase_account,
        keywords = listOf("firebase", "account", "google", "email", "cloud"),
        category = SettingsPanelCategory.ACCOUNT_SAFETY,
        defaultExpanded = false,
    ),
    SettingsPanelDescriptor(
        key = SETTINGS_BACKUP_RESTORE_RESET_PANEL_KEY,
        titleRes = SettingsR.string.settings_backup_panel_title,
        keywordsRes = SettingsR.string.settings_search_keywords_backup_restore_reset,
        keywords = listOf("backup", "restore", "reset", "json", "storage"),
        category = SettingsPanelCategory.SYSTEM_DATA,
        defaultExpanded = false,
    ),
    SettingsPanelDescriptor(
        key = SETTINGS_DIAGNOSTICS_PANEL_KEY,
        titleRes = SettingsR.string.settings_diagnostics_panel_title,
        keywordsRes = SettingsR.string.settings_search_keywords_diagnostics,
        keywords = listOf("developer", "diagnostics", "bug", "logs", "crash"),
        category = SettingsPanelCategory.SYSTEM_DATA,
        defaultExpanded = false,
    ),
)

@StringRes
fun graphicsPresetLabelResId(preset: GraphicsPreset): Int = when (preset) {
    GraphicsPreset.LOW -> SettingsR.string.settings_graphics_preset_low
    GraphicsPreset.LOW_MID -> SettingsR.string.settings_graphics_preset_low_mid
    GraphicsPreset.MID -> SettingsR.string.settings_graphics_preset_mid
    GraphicsPreset.MID_HIGH -> SettingsR.string.settings_graphics_preset_mid_high
    GraphicsPreset.HIGH -> SettingsR.string.settings_graphics_preset_high
    GraphicsPreset.HIGH_ULTRA -> SettingsR.string.settings_graphics_preset_high_ultra
    GraphicsPreset.ULTRA -> SettingsR.string.settings_graphics_preset_ultra
}

@StringRes
fun maturityRatingLabelResId(rating: app.linkpoint.core.model.MaturityRating): Int = when (rating) {
    app.linkpoint.core.model.MaturityRating.GENERAL -> UiComponentsR.string.settings_maturity_option_general
    app.linkpoint.core.model.MaturityRating.MODERATE -> UiComponentsR.string.settings_maturity_option_moderate
    app.linkpoint.core.model.MaturityRating.ADULT -> UiComponentsR.string.settings_maturity_option_adult
}
