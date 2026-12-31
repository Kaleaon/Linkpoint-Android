package app.linkpoint.viewer.ui

import androidx.annotation.StringRes
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.world.GraphicsPreset
import app.linkpoint.feature.settings.R as FeatureSettingsR

enum class SettingsPanelCategory(@StringRes val titleRes: Int) {
    APPEARANCE(ViewerResourceBridge.stringResByName("settings_panel_category_appearance", "Appearance")),
    ACCOUNT_SAFETY(FeatureSettingsR.string.settings_panel_category_account_safety),
    CHAT_ALERTS(FeatureSettingsR.string.settings_panel_category_chat_alerts),
    AUDIO_AND_VOICE(FeatureSettingsR.string.settings_panel_category_audio_voice),
    GRAPHICS_CONTROLS(FeatureSettingsR.string.settings_panel_category_graphics_controls),
    CONNECTIONS_INTEGRATIONS(FeatureSettingsR.string.settings_panel_category_connections_integrations),
    SYSTEM_DATA(FeatureSettingsR.string.settings_panel_category_system_data),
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
        titleRes = ViewerResourceBridge.stringResByName("settings_brand_header_title", "Linkpoint Settings"),
        keywordsRes = FeatureSettingsR.string.settings_search_keywords_brand_header,
        keywords = listOf("linkpoint", "overview", "version"),
        category = SettingsPanelCategory.SYSTEM_DATA,
        defaultExpanded = true,
        collapsible = false,
    ),
    SettingsPanelDescriptor(
        key = SETTINGS_APPEARANCE_PANEL_KEY,
        titleRes = FeatureSettingsR.string.settings_appearance_panel_title,
        keywordsRes = FeatureSettingsR.string.settings_search_keywords_appearance,
        keywords = listOf("appearance", "theme", "palette", "crt"),
        category = SettingsPanelCategory.APPEARANCE,
        defaultExpanded = true,
    ),
    SettingsPanelDescriptor(
        key = SETTINGS_DISPLAY_ACCESSIBILITY_PANEL_KEY,
        titleRes = FeatureSettingsR.string.settings_display_accessibility_panel_title,
        keywordsRes = FeatureSettingsR.string.settings_search_keywords_display_accessibility,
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
        titleRes = FeatureSettingsR.string.settings_nav_layout_panel_title,
        keywordsRes = FeatureSettingsR.string.settings_search_keywords_navigation_layout,
        keywords = listOf("navigation", "nav", "tabs", "bar", "reorder", "hide", "layout", "preset"),
        category = SettingsPanelCategory.APPEARANCE,
        defaultExpanded = false,
    ),
    SettingsPanelDescriptor(
        key = SETTINGS_LANGUAGE_PANEL_KEY,
        titleRes = FeatureSettingsR.string.settings_language_title,
        keywordsRes = FeatureSettingsR.string.settings_search_keywords_language,
        keywords = listOf("language", "locale", "rtl", "english"),
        category = SettingsPanelCategory.APPEARANCE,
        defaultExpanded = false,
    ),
    SettingsPanelDescriptor(
        key = SETTINGS_DISPLAY_NAME_PANEL_KEY,
        titleRes = FeatureSettingsR.string.social_display_name_format_title,
        keywordsRes = FeatureSettingsR.string.settings_search_keywords_display_name,
        keywords = listOf("display", "name", "username", "legacy", "avatar"),
        category = SettingsPanelCategory.ACCOUNT_SAFETY,
        defaultExpanded = false,
    ),
    settingsAvatarNameplatesPanelDescriptor(),
    SettingsPanelDescriptor(
        key = SETTINGS_CHAT_BEHAVIOR_PANEL_KEY,
        titleRes = FeatureSettingsR.string.settings_chat_behavior_panel_title,
        keywordsRes = FeatureSettingsR.string.settings_search_keywords_chat_behavior,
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
        titleRes = FeatureSettingsR.string.settings_keyword_alerts_title,
        keywordsRes = FeatureSettingsR.string.settings_search_keywords_keyword_alerts,
        keywords = listOf("keyword", "alerts", "chat", "mention"),
        category = SettingsPanelCategory.CHAT_ALERTS,
        defaultExpanded = false,
    ),
    SettingsPanelDescriptor(
        key = SETTINGS_NOTIFICATIONS_PANEL_KEY,
        titleRes = FeatureSettingsR.string.settings_notifications_panel_title,
        keywordsRes = FeatureSettingsR.string.settings_search_keywords_notifications,
        keywords = listOf("notifications", "alerts", "im", "radar"),
        category = SettingsPanelCategory.CHAT_ALERTS,
        defaultExpanded = false,
    ),
    SettingsPanelDescriptor(
        key = SETTINGS_CONNECTION_PANEL_KEY,
        titleRes = ViewerResourceBridge.stringResByName("settings_connection_panel_title", "Connection & Background"),
        keywordsRes = FeatureSettingsR.string.settings_search_keywords_connection,
        keywords = listOf("connection", "connectivity", "reconnect", "wifi", "network", "bandwidth", "throttle", "cache", "alarm", "alarms", "exact", "reminders"),
        category = SettingsPanelCategory.CONNECTIONS_INTEGRATIONS,
        defaultExpanded = false,
    ),
    SettingsPanelDescriptor(
        key = SETTINGS_MATURITY_PANEL_KEY,
        titleRes = FeatureSettingsR.string.settings_maturity_title,
        keywordsRes = FeatureSettingsR.string.settings_search_keywords_maturity,
        keywords = listOf("maturity", "rating", "general", "moderate", "adult"),
        category = SettingsPanelCategory.ACCOUNT_SAFETY,
        defaultExpanded = false,
    ),
    SettingsPanelDescriptor(
        key = SETTINGS_AUDIO_VOICE_PANEL_KEY,
        titleRes = FeatureSettingsR.string.settings_audio_voice_panel_title,
        keywordsRes = FeatureSettingsR.string.settings_search_keywords_audio_voice,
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
        titleRes = FeatureSettingsR.string.settings_voice_shortcuts_panel_title,
        keywordsRes = FeatureSettingsR.string.settings_search_keywords_voice_shortcuts,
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
        titleRes = ViewerResourceBridge.stringResByName("settings_graphics_panel_title", "Graphics & Quality"),
        keywordsRes = FeatureSettingsR.string.settings_search_keywords_graphics,
        keywords = listOf("graphics", "fps", "shadows", "lod", "filament", "vram", "arc", "xr", "aa"),
        category = SettingsPanelCategory.GRAPHICS_CONTROLS,
        defaultExpanded = false,
    ),
    SettingsPanelDescriptor(
        key = SETTINGS_CONTROLS_PANEL_KEY,
        titleRes = FeatureSettingsR.string.settings_controls_panel_title,
        keywordsRes = FeatureSettingsR.string.settings_search_keywords_controls,
        keywords = listOf("controls", "gamepad", "controller", "haptics", "rumble"),
        category = SettingsPanelCategory.GRAPHICS_CONTROLS,
        defaultExpanded = false,
    ),
    SettingsPanelDescriptor(
        key = SETTINGS_HUD_OVERLAY_LAYOUT_PANEL_KEY,
        titleRes = ViewerResourceBridge.stringResByName("hud_layout_section_title", "HUD Overlays & Padding"),
        keywordsRes = FeatureSettingsR.string.settings_search_keywords_hud_overlay_layout,
        keywords = listOf("hud", "overlay", "layout", "scale"),
        category = SettingsPanelCategory.GRAPHICS_CONTROLS,
        defaultExpanded = false,
    ),
    SettingsPanelDescriptor(
        key = SETTINGS_CHAT_TRANSLATION_PANEL_KEY,
        titleRes = FeatureSettingsR.string.settings_chat_translation_title,
        keywordsRes = FeatureSettingsR.string.settings_search_keywords_chat_translation,
        keywords = listOf("chat", "translation", "translate", "ml", "offline"),
        category = SettingsPanelCategory.CHAT_ALERTS,
        defaultExpanded = false,
    ),
    SettingsPanelDescriptor(
        key = SETTINGS_CHAT_INTELLIGENCE_PANEL_KEY,
        titleRes = ViewerResourceBridge.stringResByName("settings_chat_ai_title", "On-Device Chat AI"),
        keywordsRes = FeatureSettingsR.string.settings_search_keywords_chat_ai,
        keywords = listOf("chat", "ai", "digest", "summary", "smart", "reply", "aicore"),
        category = SettingsPanelCategory.CHAT_ALERTS,
        defaultExpanded = false,
    ),
    SettingsPanelDescriptor(
        key = SETTINGS_LOVENSE_PANEL_KEY,
        titleRes = FeatureSettingsR.string.settings_lovense_panel_title,
        keywordsRes = FeatureSettingsR.string.settings_search_keywords_lovense,
        keywords = listOf("lovense", "haptic", "bluetooth", "lan"),
        category = SettingsPanelCategory.CONNECTIONS_INTEGRATIONS,
        defaultExpanded = false,
    ),
    SettingsPanelDescriptor(
        key = SETTINGS_ADVANCED_PANEL_KEY,
        titleRes = FeatureSettingsR.string.settings_advanced_rlva_panel_title,
        keywordsRes = FeatureSettingsR.string.settings_search_keywords_advanced,
        keywords = listOf("advanced", "rlva", "rlv", "restrained"),
        category = SettingsPanelCategory.CONNECTIONS_INTEGRATIONS,
        defaultExpanded = false,
    ),
    SettingsPanelDescriptor(
        key = SETTINGS_BUILD_LSL_PREPROCESSOR_PANEL_KEY,
        titleRes = FeatureSettingsR.string.settings_lsl_preproc_panel_title,
        keywordsRes = FeatureSettingsR.string.settings_search_keywords_lsl_preprocessor,
        keywords = listOf("build", "lsl", "script", "preprocessor", "include", "switch", "lazy", "optimizer"),
        category = SettingsPanelCategory.SYSTEM_DATA,
        defaultExpanded = false,
    ),
    SettingsPanelDescriptor(
        key = SETTINGS_LOCAL_REGION_PANEL_KEY,
        titleRes = FeatureSettingsR.string.settings_local_region_panel_title,
        keywordsRes = FeatureSettingsR.string.settings_search_keywords_local_region,
        keywords = listOf("local", "region", "sandbox", "opensim", "lan", "grid"),
        category = SettingsPanelCategory.CONNECTIONS_INTEGRATIONS,
        defaultExpanded = false,
    ),
    SettingsPanelDescriptor(
        key = SETTINGS_ACCOUNT_PRIVACY_PANEL_KEY,
        titleRes = FeatureSettingsR.string.settings_account_privacy_title,
        keywordsRes = FeatureSettingsR.string.settings_search_keywords_account_privacy,
        keywords = listOf("privacy", "online", "status", "friends", "groups", "offline", "im", "email", "forwarding", "visibility"),
        category = SettingsPanelCategory.ACCOUNT_SAFETY,
        defaultExpanded = false,
    ),
    SettingsPanelDescriptor(
        key = SETTINGS_SECURITY_PANEL_KEY,
        titleRes = FeatureSettingsR.string.settings_security_panel_title,
        keywordsRes = FeatureSettingsR.string.settings_search_keywords_security,
        keywords = listOf("security", "biometric", "linden", "payment", "privacy", "clear history", "cookies", "transcripts"),
        category = SettingsPanelCategory.ACCOUNT_SAFETY,
        defaultExpanded = false,
    ),
    SettingsPanelDescriptor(
        key = SETTINGS_FIREBASE_ACCOUNT_PANEL_KEY,
        titleRes = ViewerResourceBridge.stringResByName("firebase_account_title", "Linkpoint account"),
        keywordsRes = FeatureSettingsR.string.settings_search_keywords_firebase_account,
        keywords = listOf("firebase", "account", "google", "email", "cloud"),
        category = SettingsPanelCategory.ACCOUNT_SAFETY,
        defaultExpanded = false,
    ),
    SettingsPanelDescriptor(
        key = SETTINGS_BACKUP_RESTORE_RESET_PANEL_KEY,
        titleRes = FeatureSettingsR.string.settings_backup_panel_title,
        keywordsRes = FeatureSettingsR.string.settings_search_keywords_backup_restore_reset,
        keywords = listOf("backup", "restore", "reset", "json", "storage"),
        category = SettingsPanelCategory.SYSTEM_DATA,
        defaultExpanded = false,
    ),
    SettingsPanelDescriptor(
        key = SETTINGS_DIAGNOSTICS_PANEL_KEY,
        titleRes = FeatureSettingsR.string.settings_diagnostics_panel_title,
        keywordsRes = FeatureSettingsR.string.settings_search_keywords_diagnostics,
        keywords = listOf("developer", "diagnostics", "bug", "logs", "crash"),
        category = SettingsPanelCategory.SYSTEM_DATA,
        defaultExpanded = false,
    ),
)

@StringRes
fun graphicsPresetLabelResId(preset: GraphicsPreset): Int = when (preset) {
    GraphicsPreset.LOW -> ViewerResourceBridge.stringResByName("settings_graphics_preset_low", "Low")
    GraphicsPreset.LOW_MID -> FeatureSettingsR.string.settings_graphics_preset_low_mid
    GraphicsPreset.MID -> ViewerResourceBridge.stringResByName("settings_graphics_preset_mid", "Mid")
    GraphicsPreset.MID_HIGH -> FeatureSettingsR.string.settings_graphics_preset_mid_high
    GraphicsPreset.HIGH -> ViewerResourceBridge.stringResByName("settings_graphics_preset_high", "High")
    GraphicsPreset.HIGH_ULTRA -> FeatureSettingsR.string.settings_graphics_preset_high_ultra
    GraphicsPreset.ULTRA -> FeatureSettingsR.string.settings_graphics_preset_ultra
}

@StringRes
fun maturityRatingLabelResId(rating: app.linkpoint.core.model.MaturityRating): Int = when (rating) {
    app.linkpoint.core.model.MaturityRating.GENERAL -> ViewerResourceBridge.stringResByName("settings_maturity_option_general", "General")
    app.linkpoint.core.model.MaturityRating.MODERATE -> ViewerResourceBridge.stringResByName("settings_maturity_option_moderate", "Moderate")
    app.linkpoint.core.model.MaturityRating.ADULT -> ViewerResourceBridge.stringResByName("settings_maturity_option_adult", "Adult")
}
