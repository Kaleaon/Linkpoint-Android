package app.linkpoint.viewer.ui

import androidx.annotation.StringRes
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.world.GraphicsPreset

enum class SettingsPanelCategory(@StringRes val titleRes: Int) {
    APPEARANCE(ViewerResourceBridge.stringResByName("settings_panel_category_appearance", "Appearance")),
    ACCOUNT_SAFETY(ViewerResourceBridge.stringResByName("settings_panel_category_account_safety", "Account & Safety")),
    CHAT_ALERTS(ViewerResourceBridge.stringResByName("settings_panel_category_chat_alerts", "Chat & Alerts")),
    AUDIO_AND_VOICE(ViewerResourceBridge.stringResByName("settings_panel_category_audio_voice", "Audio & Voice")),
    GRAPHICS_CONTROLS(ViewerResourceBridge.stringResByName("settings_panel_category_graphics_controls", "Graphics & Controls")),
    CONNECTIONS_INTEGRATIONS(ViewerResourceBridge.stringResByName("settings_panel_category_connections_integrations", "Connections & Integrations")),
    SYSTEM_DATA(ViewerResourceBridge.stringResByName("settings_panel_category_system_data", "System & Data")),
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
        keywordsRes = ViewerResourceBridge.stringResByName("settings_search_keywords_brand_header", "linkpoint overview version channel palette layout app info"),
        keywords = listOf("linkpoint", "overview", "version"),
        category = SettingsPanelCategory.SYSTEM_DATA,
        defaultExpanded = true,
        collapsible = false,
    ),
    SettingsPanelDescriptor(
        key = SETTINGS_APPEARANCE_PANEL_KEY,
        titleRes = ViewerResourceBridge.stringResByName("settings_appearance_panel_title", "Theme & Layout Studio"),
        keywordsRes = ViewerResourceBridge.stringResByName("settings_search_keywords_appearance", "appearance theme layout palette color colour crt dark light style"),
        keywords = listOf("appearance", "theme", "palette", "crt"),
        category = SettingsPanelCategory.APPEARANCE,
        defaultExpanded = true,
    ),
    SettingsPanelDescriptor(
        key = SETTINGS_DISPLAY_ACCESSIBILITY_PANEL_KEY,
        titleRes = ViewerResourceBridge.stringResByName("settings_display_accessibility_panel_title", "Display & Accessibility"),
        keywordsRes = ViewerResourceBridge.stringResByName("settings_search_keywords_display_accessibility", "display accessibility density compact large type floaters desktop reduce motion font size"),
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
        titleRes = ViewerResourceBridge.stringResByName("settings_nav_layout_panel_title", "Navigation Layout"),
        keywordsRes = ViewerResourceBridge.stringResByName("settings_search_keywords_navigation_layout", "navigation nav tabs bar reorder swap hide layout preset compact rail"),
        keywords = listOf("navigation", "nav", "tabs", "bar", "reorder", "hide", "layout", "preset"),
        category = SettingsPanelCategory.APPEARANCE,
        defaultExpanded = false,
    ),
    SettingsPanelDescriptor(
        key = SETTINGS_LANGUAGE_PANEL_KEY,
        titleRes = ViewerResourceBridge.stringResByName("settings_language_title", "Language"),
        keywordsRes = ViewerResourceBridge.stringResByName("settings_search_keywords_language", "language locale translation region rtl english"),
        keywords = listOf("language", "locale", "rtl", "english"),
        category = SettingsPanelCategory.APPEARANCE,
        defaultExpanded = false,
    ),
    SettingsPanelDescriptor(
        key = SETTINGS_DISPLAY_NAME_PANEL_KEY,
        titleRes = ViewerResourceBridge.stringResByName("social_display_name_format_title", "Display Name Format"),
        keywordsRes = ViewerResourceBridge.stringResByName("settings_search_keywords_display_name", "display name username legacy avatar format identity"),
        keywords = listOf("display", "name", "username", "legacy", "avatar"),
        category = SettingsPanelCategory.ACCOUNT_SAFETY,
        defaultExpanded = false,
    ),
    settingsAvatarNameplatesPanelDescriptor(),
    SettingsPanelDescriptor(
        key = SETTINGS_CHAT_BEHAVIOR_PANEL_KEY,
        titleRes = ViewerResourceBridge.stringResByName("settings_chat_behavior_panel_title", "Chat Behavior & Input"),
        keywordsRes = ViewerResourceBridge.stringResByName("settings_search_keywords_chat_behavior", "chat behavior input dictation typing animation indicator bubbles overhead auto-replace command pose ooc"),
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
        titleRes = ViewerResourceBridge.stringResByName("settings_keyword_alerts_title", "Keyword Alerts"),
        keywordsRes = ViewerResourceBridge.stringResByName("settings_search_keywords_keyword_alerts", "keyword alerts chat highlight mention tone watch trigger"),
        keywords = listOf("keyword", "alerts", "chat", "mention"),
        category = SettingsPanelCategory.CHAT_ALERTS,
        defaultExpanded = false,
    ),
    SettingsPanelDescriptor(
        key = SETTINGS_NOTIFICATIONS_PANEL_KEY,
        titleRes = ViewerResourceBridge.stringResByName("settings_notifications_panel_title", "Notification Alerts"),
        keywordsRes = ViewerResourceBridge.stringResByName("settings_search_keywords_notifications", "notifications alerts im group voice bubbles sound radar channels"),
        keywords = listOf("notifications", "alerts", "im", "radar"),
        category = SettingsPanelCategory.CHAT_ALERTS,
        defaultExpanded = false,
    ),
    SettingsPanelDescriptor(
        key = SETTINGS_CONNECTION_PANEL_KEY,
        titleRes = ViewerResourceBridge.stringResByName("settings_connection_panel_title", "Connection & Background"),
        keywordsRes = ViewerResourceBridge.stringResByName("settings_search_keywords_connection", "connection reconnect wifi battery background network connectivity"),
        keywords = listOf("connection", "connectivity", "reconnect", "wifi", "network", "bandwidth", "throttle", "cache", "alarm", "alarms", "exact", "reminders"),
        category = SettingsPanelCategory.CONNECTIONS_INTEGRATIONS,
        defaultExpanded = false,
    ),
    SettingsPanelDescriptor(
        key = SETTINGS_MATURITY_PANEL_KEY,
        titleRes = ViewerResourceBridge.stringResByName("settings_maturity_title", "Account maturity"),
        keywordsRes = ViewerResourceBridge.stringResByName("settings_search_keywords_maturity", "maturity rating general moderate adult account teleport age"),
        keywords = listOf("maturity", "rating", "general", "moderate", "adult"),
        category = SettingsPanelCategory.ACCOUNT_SAFETY,
        defaultExpanded = false,
    ),
    SettingsPanelDescriptor(
        key = SETTINGS_AUDIO_VOICE_PANEL_KEY,
        titleRes = ViewerResourceBridge.stringResByName("settings_audio_voice_panel_title", "Audio & Voice"),
        keywordsRes = ViewerResourceBridge.stringResByName("settings_search_keywords_audio_voice", "audio volume mute voice spatial vivox sound music parcel media moap autoplay"),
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
        titleRes = ViewerResourceBridge.stringResByName("settings_voice_shortcuts_panel_title", "Voice Shortcuts"),
        keywordsRes = ViewerResourceBridge.stringResByName("settings_search_keywords_voice_shortcuts", "voice shortcuts assistant gemini google hands-free app actions routine landmark mute"),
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
        keywordsRes = ViewerResourceBridge.stringResByName("settings_search_keywords_graphics", "graphics quality fps draw distance shadows lod filament battery saver vram arc xr anti-aliasing"),
        keywords = listOf("graphics", "fps", "shadows", "lod", "filament", "vram", "arc", "xr", "aa"),
        category = SettingsPanelCategory.GRAPHICS_CONTROLS,
        defaultExpanded = false,
    ),
    SettingsPanelDescriptor(
        key = SETTINGS_CONTROLS_PANEL_KEY,
        titleRes = ViewerResourceBridge.stringResByName("settings_controls_panel_title", "Controls & Input"),
        keywordsRes = ViewerResourceBridge.stringResByName("settings_search_keywords_controls", "controls input gamepad controller keyboard haptics vibration rumble"),
        keywords = listOf("controls", "gamepad", "controller", "haptics", "rumble"),
        category = SettingsPanelCategory.GRAPHICS_CONTROLS,
        defaultExpanded = false,
    ),
    SettingsPanelDescriptor(
        key = SETTINGS_HUD_OVERLAY_LAYOUT_PANEL_KEY,
        titleRes = ViewerResourceBridge.stringResByName("hud_layout_section_title", "HUD Overlays & Padding"),
        keywordsRes = ViewerResourceBridge.stringResByName("settings_search_keywords_hud_overlay_layout", "hud overlay layout scale padding safe area margin"),
        keywords = listOf("hud", "overlay", "layout", "scale"),
        category = SettingsPanelCategory.GRAPHICS_CONTROLS,
        defaultExpanded = false,
    ),
    SettingsPanelDescriptor(
        key = SETTINGS_CHAT_TRANSLATION_PANEL_KEY,
        titleRes = ViewerResourceBridge.stringResByName("settings_chat_translation_title", "On-Device Chat Translation"),
        keywordsRes = ViewerResourceBridge.stringResByName("settings_search_keywords_chat_translation", "chat translation translate ml offline language pack"),
        keywords = listOf("chat", "translation", "translate", "ml", "offline"),
        category = SettingsPanelCategory.CHAT_ALERTS,
        defaultExpanded = false,
    ),
    SettingsPanelDescriptor(
        key = SETTINGS_CHAT_INTELLIGENCE_PANEL_KEY,
        titleRes = ViewerResourceBridge.stringResByName("settings_chat_ai_title", "On-Device Chat AI"),
        keywordsRes = ViewerResourceBridge.stringResByName("settings_search_keywords_chat_ai", "chat ai digest summary smart reply aicore on-device"),
        keywords = listOf("chat", "ai", "digest", "summary", "smart", "reply", "aicore"),
        category = SettingsPanelCategory.CHAT_ALERTS,
        defaultExpanded = false,
    ),
    SettingsPanelDescriptor(
        key = SETTINGS_LOVENSE_PANEL_KEY,
        titleRes = ViewerResourceBridge.stringResByName("settings_lovense_panel_title", "Lovense Haptics (Standard API)"),
        keywordsRes = ViewerResourceBridge.stringResByName("settings_search_keywords_lovense", "lovense haptic toy bluetooth intensity pulse lan remote"),
        keywords = listOf("lovense", "haptic", "bluetooth", "lan"),
        category = SettingsPanelCategory.CONNECTIONS_INTEGRATIONS,
        defaultExpanded = false,
    ),
    SettingsPanelDescriptor(
        key = SETTINGS_ADVANCED_PANEL_KEY,
        titleRes = ViewerResourceBridge.stringResByName("settings_advanced_rlva_panel_title", "Advanced & RLVa"),
        keywordsRes = ViewerResourceBridge.stringResByName("settings_search_keywords_advanced", "advanced rlva rlv restrained love restrictions owners commands"),
        keywords = listOf("advanced", "rlva", "rlv", "restrained"),
        category = SettingsPanelCategory.CONNECTIONS_INTEGRATIONS,
        defaultExpanded = false,
    ),
    SettingsPanelDescriptor(
        key = SETTINGS_BUILD_LSL_PREPROCESSOR_PANEL_KEY,
        titleRes = ViewerResourceBridge.stringResByName("settings_lsl_preproc_panel_title", "Build & LSL preprocessor"),
        keywordsRes = ViewerResourceBridge.stringResByName("settings_search_keywords_lsl_preprocessor", "build lsl script preprocessor include switch lazy lists optimizer firestorm"),
        keywords = listOf("build", "lsl", "script", "preprocessor", "include", "switch", "lazy", "optimizer"),
        category = SettingsPanelCategory.SYSTEM_DATA,
        defaultExpanded = false,
    ),
    SettingsPanelDescriptor(
        key = SETTINGS_LOCAL_REGION_PANEL_KEY,
        titleRes = ViewerResourceBridge.stringResByName("settings_local_region_panel_title", "Your Local Region"),
        keywordsRes = ViewerResourceBridge.stringResByName("settings_search_keywords_local_region", "local region sandbox opensim simulator host lan grid"),
        keywords = listOf("local", "region", "sandbox", "opensim", "lan", "grid"),
        category = SettingsPanelCategory.CONNECTIONS_INTEGRATIONS,
        defaultExpanded = false,
    ),
    SettingsPanelDescriptor(
        key = SETTINGS_SECURITY_PANEL_KEY,
        titleRes = ViewerResourceBridge.stringResByName("settings_security_panel_title", "Security & Biometrics"),
        keywordsRes = ViewerResourceBridge.stringResByName("settings_search_keywords_security", "security biometric fingerprint payment linden unlock account privacy clear history cookies transcripts"),
        keywords = listOf("security", "biometric", "linden", "payment", "privacy", "clear history", "cookies", "transcripts"),
        category = SettingsPanelCategory.ACCOUNT_SAFETY,
        defaultExpanded = false,
    ),
    SettingsPanelDescriptor(
        key = SETTINGS_FIREBASE_ACCOUNT_PANEL_KEY,
        titleRes = ViewerResourceBridge.stringResByName("firebase_account_title", "Linkpoint account"),
        keywordsRes = ViewerResourceBridge.stringResByName("settings_search_keywords_firebase_account", "firebase account email google sign in cloud profile firestore"),
        keywords = listOf("firebase", "account", "google", "email", "cloud"),
        category = SettingsPanelCategory.ACCOUNT_SAFETY,
        defaultExpanded = false,
    ),
    SettingsPanelDescriptor(
        key = SETTINGS_BACKUP_RESTORE_RESET_PANEL_KEY,
        titleRes = ViewerResourceBridge.stringResByName("settings_backup_panel_title", "Backup, Restore & Reset"),
        keywordsRes = ViewerResourceBridge.stringResByName("settings_search_keywords_backup_restore_reset", "backup restore reset export import json defaults storage"),
        keywords = listOf("backup", "restore", "reset", "json", "storage"),
        category = SettingsPanelCategory.SYSTEM_DATA,
        defaultExpanded = false,
    ),
    SettingsPanelDescriptor(
        key = SETTINGS_DIAGNOSTICS_PANEL_KEY,
        titleRes = ViewerResourceBridge.stringResByName("settings_diagnostics_panel_title", "Developer Settings, Diagnostics & Bug Reporting"),
        keywordsRes = ViewerResourceBridge.stringResByName("settings_search_keywords_diagnostics", "developer diagnostics bug report logs crash performance monitor"),
        keywords = listOf("developer", "diagnostics", "bug", "logs", "crash"),
        category = SettingsPanelCategory.SYSTEM_DATA,
        defaultExpanded = false,
    ),
)

@StringRes
fun graphicsPresetLabelResId(preset: GraphicsPreset): Int = when (preset) {
    GraphicsPreset.LOW -> ViewerResourceBridge.stringResByName("settings_graphics_preset_low", "Low")
    GraphicsPreset.LOW_MID -> ViewerResourceBridge.stringResByName("settings_graphics_preset_low_mid", "Low-Mid")
    GraphicsPreset.MID -> ViewerResourceBridge.stringResByName("settings_graphics_preset_mid", "Mid")
    GraphicsPreset.MID_HIGH -> ViewerResourceBridge.stringResByName("settings_graphics_preset_mid_high", "Mid-High")
    GraphicsPreset.HIGH -> ViewerResourceBridge.stringResByName("settings_graphics_preset_high", "High")
    GraphicsPreset.HIGH_ULTRA -> ViewerResourceBridge.stringResByName("settings_graphics_preset_high_ultra", "High-Ultra")
    GraphicsPreset.ULTRA -> ViewerResourceBridge.stringResByName("settings_graphics_preset_ultra", "Ultra")
}

@StringRes
fun maturityRatingLabelResId(rating: app.linkpoint.core.model.MaturityRating): Int = when (rating) {
    app.linkpoint.core.model.MaturityRating.GENERAL -> ViewerResourceBridge.stringResByName("settings_maturity_option_general", "General")
    app.linkpoint.core.model.MaturityRating.MODERATE -> ViewerResourceBridge.stringResByName("settings_maturity_option_moderate", "Moderate")
    app.linkpoint.core.model.MaturityRating.ADULT -> ViewerResourceBridge.stringResByName("settings_maturity_option_adult", "Adult")
}
