package app.linkpoint.viewer.ui

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.DisplayNameFormat
import app.linkpoint.core.tools.LovenseConfig
import app.linkpoint.core.tools.LovenseError
import app.linkpoint.core.tools.LovenseLocalTlsPolicy
import app.linkpoint.core.tools.RlvaOwnerVerificationMode
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.*
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.input.KeyChord
import app.linkpoint.viewer.input.WorldAction
import app.linkpoint.viewer.locale.AppLanguages
import app.linkpoint.viewer.locale.AppLocaleController
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.family
import app.linkpoint.viewer.theme.localizedName
import app.linkpoint.viewer.ui.components.AdaptiveActionButtonGroup
import app.linkpoint.viewer.ui.components.LinkpointHaptics
import app.linkpoint.viewer.ui.components.MovableFoldableHeaderList
import app.linkpoint.viewer.ui.components.ResponsiveScreenContainer
import app.linkpoint.viewer.ui.components.SliderValueUnit
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedRadioRow
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.viewerPluralStringResource
import app.linkpoint.viewer.ui.components.viewerStringResource
import app.linkpoint.viewer.world.GraphicsPreset
import app.linkpoint.viewer.world.RenderEngineBackend
import app.linkpoint.viewer.world.WorldRenderOptimization
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.UUID
import kotlin.math.roundToInt

const val SETTINGS_BRAND_HEADER_KEY = "settings_brand_header"
const val SETTINGS_APPEARANCE_PANEL_KEY = "settings_appearance_panel"
const val SETTINGS_DISPLAY_ACCESSIBILITY_PANEL_KEY = "settings_display_accessibility_panel"
const val SETTINGS_NAVIGATION_LAYOUT_PANEL_KEY = "settings_navigation_layout_panel"
const val SETTINGS_LANGUAGE_PANEL_KEY = "settings_language_panel"
const val SETTINGS_DISPLAY_NAME_PANEL_KEY = "settings_display_name_panel"
const val SETTINGS_CHAT_BEHAVIOR_PANEL_KEY = "settings_chat_behavior_panel"
const val SETTINGS_MATURITY_PANEL_KEY = "settings_account_maturity_panel"
const val SETTINGS_GRAPHICS_PANEL_KEY = "settings_graphics_panel"
const val SETTINGS_CONTROLS_PANEL_KEY = "settings_controls_panel"
const val SETTINGS_HUD_OVERLAY_LAYOUT_PANEL_KEY = "settings_hud_overlay_layout_panel"
const val SETTINGS_CHAT_TRANSLATION_PANEL_KEY = "settings_chat_translation_panel"
const val SETTINGS_CHAT_INTELLIGENCE_PANEL_KEY = "settings_chat_intelligence_panel"
const val SETTINGS_LOVENSE_PANEL_KEY = "settings_lovense_panel"
const val SETTINGS_ADVANCED_PANEL_KEY = "settings_advanced_panel"
const val SETTINGS_LOCAL_REGION_PANEL_KEY = "settings_local_region_panel"
const val SETTINGS_SECURITY_PANEL_KEY = "settings_security_panel"
const val SETTINGS_FIREBASE_ACCOUNT_PANEL_KEY = "settings_firebase_account_panel"
const val SETTINGS_BACKUP_RESTORE_RESET_PANEL_KEY = "settings_backup_restore_reset_panel"
const val SETTINGS_DIAGNOSTICS_PANEL_KEY = "settings_diagnostics_panel"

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

@Composable
fun SettingsScreen(
    host: ViewerHost,
    onOpenControls: () -> Unit = {},
    onOpenBugReports: () -> Unit = {},
    onOpenDeveloperSettings: () -> Unit = {},
    onOpenSoundNotifications: () -> Unit = {},
    onOpenSoundMixer: () -> Unit = {},
    onOpenAvatarRenderSettings: () -> Unit = {},
    onEdit2dHudLayout: (() -> Unit)? = host::requestHud2dEditLayoutMode,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val activeLayout = LocalLinkpointLayout.current
    val currentPalette by host.palette.collectAsStateWithLifecycle()
    val activePalette = Palettes.byKey(currentPalette)
    val activeGroup = activePalette.family()

    val graphicsSnapshot by host.graphicsQualitySnapshot.collectAsStateWithLifecycle()
    val batterySaver by host.batterySaverEnabled.collectAsStateWithLifecycle()
    val renderBackendStatus by host.renderBackendStatus.collectAsStateWithLifecycle()
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaOwnerVerificationMode by host.rlvaOwnerVerificationMode.collectAsStateWithLifecycle()
    val rlvaTrustedOwners by host.rlvaTrustedOwners.collectAsStateWithLifecycle()
    val rlvaTrustPolicy by host.rlvaTrustPolicy.collectAsStateWithLifecycle()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
    val lovenseConfig by host.lovenseConfig.collectAsStateWithLifecycle()
    val lovenseStatus by host.lovenseStatus.collectAsStateWithLifecycle()
    val lslBridgeConfig by host.lslBridgeConfig.collectAsStateWithLifecycle()
    val lslBridgeStatus by host.lslBridgeStatus.collectAsStateWithLifecycle()
    val lovenseScope = rememberCoroutineScope()
    val ctx = LocalContext.current
    var lovenseHostText by rememberSaveable(lovenseConfig.host) { mutableStateOf(lovenseConfig.host) }
    var lovenseHttpPortText by rememberSaveable(lovenseConfig.httpPort) { mutableStateOf(lovenseConfig.httpPort.toString()) }
    var lovenseHttpsPortText by rememberSaveable(lovenseConfig.httpsPort) { mutableStateOf(lovenseConfig.httpsPort.toString()) }
    var lovenseFeedback by remember { mutableStateOf<String?>(null) }
    var lovenseBusy by remember { mutableStateOf(false) }
    var showLovenseControl by remember { mutableStateOf(false) }
    val hapticsEnabled by host.hapticFeedbackEnabled.collectAsStateWithLifecycle()
    val worldHapticsEnabled by host.worldHapticsEnabled.collectAsStateWithLifecycle()
    val gamepadRumbleEnabled by host.gamepadRumbleEnabled.collectAsStateWithLifecycle()
    val worldHapticsIntensity by host.worldHapticsIntensity.collectAsStateWithLifecycle()
    val worldHapticsQuietMode by host.worldHapticsQuietMode.collectAsStateWithLifecycle()
    val reduceMotionEnabled by host.reduceMotionEnabled.collectAsStateWithLifecycle()
    val largeTypeEnabled by host.largeTypeEnabled.collectAsStateWithLifecycle()
    val compactDensityEnabled by host.compactDensityEnabled.collectAsStateWithLifecycle()
    val desktopFloatersEnabled by host.desktopFloatersEnabled.collectAsStateWithLifecycle()
    val colorVisionModeKey by host.colorVisionModeKey.collectAsStateWithLifecycle()
    val dyslexiaReadingModeEnabled by host.dyslexiaReadingModeEnabled.collectAsStateWithLifecycle()
    val colorVisionMode = app.linkpoint.viewer.theme.ColorVisionMode.fromStorageKey(colorVisionModeKey)
    val autoSendDictatedChat by host.autoSendDictatedChat.collectAsStateWithLifecycle()
    val autoCapture by host.bugReporter.autoCaptureEnabled.collectAsStateWithLifecycle()
    val autoSaveDownloads by host.bugReporter.autoSaveToDownloadsEnabled.collectAsStateWithLifecycle()
    val developerMode by host.developerModeEnabled.collectAsStateWithLifecycle()
    val performanceMonitor by host.performanceMonitorEnabled.collectAsStateWithLifecycle()
    val reportCount by host.bugReporter.reports.collectAsStateWithLifecycle()
    LaunchedEffect(host.bugReporter) {
        host.bugReporter.ensureReportsHydratedAsync()
    }
    val settingsView = LocalView.current
    var showRlvaAudit by remember { mutableStateOf(false) }
    var rlvaTrustedOwnerInput by rememberSaveable { mutableStateOf("") }
    var rlvaTrustedOwnerInvalid by remember { mutableStateOf(false) }

    val excludeAntiAliasingForDisplay = renderBackendStatus.activeBackend == RenderEngineBackend.OPENGL_ES
    val matchingGraphicsPreset = remember(graphicsSnapshot, excludeAntiAliasingForDisplay) {
        WorldRenderOptimization.matchingPreset(
            graphicsSnapshot,
            excludeAntiAliasing = excludeAntiAliasingForDisplay,
        )
    }
    val nearestGraphicsPreset = remember(graphicsSnapshot, excludeAntiAliasingForDisplay) {
        GraphicsPreset.byLevel(
            WorldRenderOptimization.nearestPresetLevel(
                graphicsSnapshot,
                excludeAntiAliasing = excludeAntiAliasingForDisplay,
            ),
        )
    }
    val graphicsBaseLabel = if (matchingGraphicsPreset != null) {
        stringResource(graphicsPresetLabelResId(matchingGraphicsPreset))
    } else {
        viewerStringResource(
            "settings_graphics_subtitle_custom",
            "Custom (~%1\$s)",
            stringResource(graphicsPresetLabelResId(nearestGraphicsPreset)),
        )
    }
    val graphicsLabel = if (batterySaver) {
        viewerStringResource("settings_graphics_subtitle_eco", "%1\$s · 30 FPS Eco", graphicsBaseLabel)
    } else {
        graphicsBaseLabel
    }

    val densityTokens = LocalLinkpointLook.current.densityTokens
    val buttonShape = SettingsThemeStyle.buttonShape(activeLayout)
    val subViewSelections by host.subViews.activeSubViews.collectAsStateWithLifecycle()
    val activeSubView = subViewSelections[ScreenSubViewRegistry.SCREEN_SETTINGS] ?: "prefs"
    val settingsListState = rememberLazyListState()
    val settingsScrollScope = rememberCoroutineScope()
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var selectedCategoryName by rememberSaveable { mutableStateOf<String?>(null) }
    val selectedCategory = remember(selectedCategoryName) {
        selectedCategoryName?.let { name ->
            SettingsPanelCategory.entries.firstOrNull { it.name == name }
        }
    }
    var manualExpandedOverrides by rememberSaveable(
        stateSaver = listSaver(
            save = { map -> map.entries.map { (k, v) -> "$k=${if (v) "1" else "0"}" } },
            restore = { saved ->
                buildMap {
                    for (entry in saved) {
                        val idx = entry.lastIndexOf('=')
                        if (idx > 0) {
                            this[entry.substring(0, idx)] = entry.substring(idx + 1) == "1"
                        }
                    }
                }
            },
        ),
    ) {
        mutableStateOf(emptyMap<String, Boolean>())
    }
    fun isPanelExpanded(descriptor: SettingsPanelDescriptor): Boolean = isSettingsPanelExpanded(
        descriptor = descriptor,
        selectedCategory = selectedCategory,
        searchQuery = searchQuery,
        manualOverrides = manualExpandedOverrides,
    )
    fun togglePanelExpanded(descriptor: SettingsPanelDescriptor) {
        if (!descriptor.collapsible) return
        val currentlyExpanded = isPanelExpanded(descriptor)
        manualExpandedOverrides = manualExpandedOverrides + (descriptor.key to !currentlyExpanded)
    }

    val activeConfiguration = LocalConfiguration.current
    val activeLocale = remember(activeConfiguration) {
        activeConfiguration.locales.takeIf { !it.isEmpty }?.get(0) ?: Locale.getDefault()
    }
    val panelTitles = SETTINGS_PANEL_DESCRIPTORS.associate { descriptor ->
        descriptor.key to stringResource(descriptor.titleRes)
    }
    val panelKeywords = SETTINGS_PANEL_DESCRIPTORS.associate { descriptor ->
        descriptor.key to if (descriptor.keywordsRes != 0) stringResource(descriptor.keywordsRes) else ""
    }
    val lovenseSubtitle = when {
        !lovenseConfig.enabled -> viewerStringResource("settings_lovense_subtitle_disabled", "Disabled (opt-in)")

        lovenseStatus.panicStopped -> viewerStringResource("settings_lovense_subtitle_paused", "Paused · Panic stop active")

        lovenseStatus.toys.isNotEmpty() -> viewerPluralStringResource(
            "settings_lovense_subtitle_toys",
            "%1\$d toy · Cap %2\$d/20",
            "%1\$d toys · Cap %2\$d/20",
            lovenseStatus.toys.size,
            lovenseStatus.toys.size,
            lovenseConfig.intensityCap,
        )

        else -> viewerStringResource(
            "settings_lovense_subtitle_enabled",
            "Enabled · %1\$s · Cap %2\$d/20",
            lovenseConfig.host,
            lovenseConfig.intensityCap,
        )
    }
    val advancedSubtitle = settingsAdvancedSubtitle(rlvaEnabled, rlvaRestrictions.size)
    val diagnosticsSubtitle = settingsDiagnosticsSubtitle(autoCapture, reportCount.size)
    val (panelSubtitles, panelCategories) = settingsPanelSearchText(
        brandSubtitle = "${activeLayout.localizedName()} · ${activePalette.localizedName()} · ${stringResource(activeGroup.labelRes)}",
        graphicsLabel = graphicsLabel,
        lovenseSubtitle = lovenseSubtitle,
        advancedSubtitle = advancedSubtitle,
        diagnosticsSubtitle = diagnosticsSubtitle,
    )
    val categoryDescriptors = remember(selectedCategory) {
        filterSettingsPanelsByCategory(SETTINGS_PANEL_DESCRIPTORS, selectedCategory)
    }
    val visibleDescriptors = remember(
        categoryDescriptors,
        searchQuery,
        panelTitles,
        panelSubtitles,
        panelCategories,
        panelKeywords,
        activeLocale,
    ) {
        filterSettingsPanels(
            descriptors = categoryDescriptors,
            query = searchQuery,
            titleProvider = { descriptor -> panelTitles[descriptor.key].orEmpty() },
            subtitleProvider = { descriptor -> panelSubtitles[descriptor.key].orEmpty() },
            keywordsProvider = { descriptor -> panelKeywords[descriptor.key].orEmpty() },
            categoryProvider = { descriptor -> panelCategories[descriptor.key].orEmpty() },
            locale = activeLocale,
        )
    }
    val pendingScrollTargetKey by host.openSettingsTargetKey.collectAsStateWithLifecycle()
    val rootBackground = if (activeLayout.navChrome == NavChrome.PSP_XMB) Color.Transparent else cs.background
    ResponsiveScreenContainer(
        modifier =
        Modifier
            .fillMaxSize()
            .background(rootBackground)
            .testTag("settings_screen_root"),
        maxWidth = 760.dp,
        contentPadding = PaddingValues(0.dp), // guardrail-allow-zero-padding: inner settings header and LazyColumn own scroll insets
        contentModifier = Modifier.testTag("settings_screen_content"),
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val effectiveFontScale = currentEffectiveFontScale()
            val foldSearchHeaderIntoList = shouldFoldSearchFilterHeaderIntoList(maxHeight, effectiveFontScale)
            val headerOffset = if (foldSearchHeaderIntoList) 1 else 0

            LaunchedEffect(pendingScrollTargetKey, foldSearchHeaderIntoList) {
                val targetKey = pendingScrollTargetKey ?: return@LaunchedEffect
                val needsRecompose = activeSubView != "prefs" || searchQuery.isNotBlank() || selectedCategoryName != null
                if (activeSubView != "prefs") {
                    host.subViews.select(ScreenSubViewRegistry.SCREEN_SETTINGS, "prefs")
                }
                searchQuery = ""
                selectedCategoryName = null
                manualExpandedOverrides = mapOf(targetKey to true)
                val expectedTotal = SETTINGS_PANEL_DESCRIPTORS.size + headerOffset
                if (needsRecompose) {
                    snapshotFlow {
                        val currentSubView = host.subViews.activeSubViews.value[ScreenSubViewRegistry.SCREEN_SETTINGS] ?: "prefs"
                        currentSubView == "prefs" &&
                            searchQuery.isEmpty() &&
                            selectedCategoryName == null &&
                            settingsListState.layoutInfo.totalItemsCount >= expectedTotal
                    }.first { it }
                    withFrameNanos { }
                }
                val targetIndex = resolveSettingsLazyListIndex(SETTINGS_PANEL_DESCRIPTORS, targetKey, foldSearchHeaderIntoList)
                if (targetIndex >= 0) {
                    settingsListState.animateScrollToItem(targetIndex)
                    if (settingsListState.layoutInfo.visibleItemsInfo.none { it.index == targetIndex }) {
                        settingsListState.scrollToItem(targetIndex)
                    }
                }
                host.openSettingsTargetKey.value = null
            }

            val searchHeader: @Composable (Boolean) -> Unit = { folded ->
                SettingsSearchAndCategoryHeader(
                    searchQuery = searchQuery,
                    onSearchQueryChange = { nextQuery ->
                        if (nextQuery != searchQuery) {
                            searchQuery = nextQuery
                            manualExpandedOverrides = emptyMap()
                            settingsScrollScope.launch { settingsListState.scrollToItem(0) }
                        }
                    },
                    onClearSearch = {
                        searchQuery = ""
                        manualExpandedOverrides = emptyMap()
                        val expectedCount = categoryDescriptors.size + headerOffset
                        settingsScrollScope.launch {
                            snapshotFlow { settingsListState.layoutInfo.totalItemsCount }.first { it >= expectedCount }
                            settingsListState.scrollToItem(0)
                        }
                    },
                    selectedCategory = selectedCategory,
                    onSelectCategory = { nextCategory ->
                        selectedCategoryName = nextCategory?.name
                        manualExpandedOverrides = emptyMap()
                        settingsScrollScope.launch {
                            withFrameNanos { }
                            settingsListState.scrollToItem(0)
                        }
                    },
                    foldedInList = folded,
                )
            }

            MovableFoldableHeaderList(
                foldHeaderIntoList = foldSearchHeaderIntoList,
                headerContent = searchHeader,
                modifier = Modifier.fillMaxSize(),
                showHeader = activeSubView != "cache",
                headerKey = "settings_search_and_category_header",
                listState = settingsListState,
                listModifier = {
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .testTag(if (activeSubView == "cache") "settings_cache_section" else "settings_prefs_section")
                },
                contentPadding = densityTokens.screenContentPadding.withShellOverlayBottom(),
                verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
            ) {
                if (activeSubView == "cache") {
                    storageAndCacheSettingsItems(host)
                } else {
                    if (visibleDescriptors.isEmpty()) {
                        item(key = "settings_search_empty_state") {
                            SettingsSearchEmptyState(
                                searchQuery = searchQuery,
                                onReset = {
                                    searchQuery = ""
                                    selectedCategoryName = null
                                    manualExpandedOverrides = emptyMap()
                                    val expectedCount = SETTINGS_PANEL_DESCRIPTORS.size + headerOffset
                                    settingsScrollScope.launch {
                                        snapshotFlow { settingsListState.layoutInfo.totalItemsCount }.first { it >= expectedCount }
                                        settingsListState.scrollToItem(0)
                                    }
                                },
                            )
                        }
                    } else {
                        for (descriptor in visibleDescriptors) {
                            val panelExpanded = isPanelExpanded(descriptor)
                            val togglePanel = { togglePanelExpanded(descriptor) }
                            val headerTag = "${descriptor.key}_header"
                            when (descriptor.key) {
                                SETTINGS_BRAND_HEADER_KEY -> item(key = "settings_brand_header") {
                                    SettingsHeroBanner(
                                        host = host,
                                        palette = activePalette,
                                        layout = activeLayout,
                                        activeGraphicsLabel = graphicsLabel,
                                    )
                                }

                                SETTINGS_APPEARANCE_PANEL_KEY -> item(key = "settings_appearance_panel") {
                                    val uiEffects by host.uiEffectsState.collectAsStateWithLifecycle()
                                    var showAppearanceStudio by rememberSaveable { mutableStateOf(false) }
                                    AppearanceStudioLauncherCard(
                                        currentPaletteKey = currentPalette,
                                        crtEffectsEnabled = uiEffects.crtEffectsEnabled,
                                        crtPausedByPowerPolicy = uiEffects.crtPausedByPowerPolicy,
                                        onOpenStudio = { showAppearanceStudio = true },
                                        collapsible = descriptor.collapsible,
                                        expanded = panelExpanded,
                                        onToggleExpanded = togglePanel,
                                        collapseToggleTestTag = headerTag,
                                    )
                                    if (showAppearanceStudio) {
                                        AppearanceBottomSheet(host = host, onDismiss = { showAppearanceStudio = false })
                                    }
                                }

                                SETTINGS_DISPLAY_ACCESSIBILITY_PANEL_KEY -> item(key = SETTINGS_DISPLAY_ACCESSIBILITY_PANEL_KEY) {
                                    ThemedToolPanel(
                                        title = viewerStringResource("settings_display_accessibility_panel_title", "Display & Accessibility"),
                                        subtitle = settingsDisplayAccessibilitySubtitle(
                                            compactDensityEnabled = compactDensityEnabled,
                                            largeTypeEnabled = largeTypeEnabled,
                                            desktopFloatersEnabled = desktopFloatersEnabled,
                                            reduceMotionEnabled = reduceMotionEnabled,
                                            colorVisionMode = colorVisionMode,
                                            dyslexiaReadingModeEnabled = dyslexiaReadingModeEnabled,
                                        ),
                                        accentColor = SettingsThemeStyle.sectionAccent(SettingsSectionRole.APPEARANCE, activeGroup, cs, lp),
                                        collapsible = descriptor.collapsible,
                                        expanded = panelExpanded,
                                        onToggleExpanded = togglePanel,
                                        collapseToggleTestTag = headerTag,
                                        modifier = Modifier.testTag(SETTINGS_DISPLAY_ACCESSIBILITY_PANEL_KEY),
                                    ) {
                                        ThemedSwitchRow(
                                            title = viewerStringResource("settings_compact_density_title", "Compact density mode"),
                                            summary =
                                            stringResource(
                                                if (compactDensityEnabled) {
                                                    ViewerResourceBridge.stringResByName("settings_compact_density_summary_on", "Enabled — tighter margins and list spacing across all layouts while keeping 48dp touch targets")
                                                } else {
                                                    ViewerResourceBridge.stringResByName("settings_compact_density_summary_off", "Layout default spacing — turn on for tighter margins and list spacing across all layouts")
                                                },
                                            ),
                                            checked = compactDensityEnabled,
                                            onCheckedChange = { enabled -> host.setCompactDensityEnabled(enabled) },
                                            modifier = Modifier.testTag("settings_compact_density_toggle"),
                                        )
                                        ThemedSwitchRow(
                                            title = viewerStringResource("settings_large_type_title", "Large type"),
                                            summary =
                                            stringResource(
                                                if (largeTypeEnabled) {
                                                    ViewerResourceBridge.stringResByName("settings_large_type_summary_on", "Enabled — scales body text to 18sp and raises small labels to 14sp across all layout packs")
                                                } else {
                                                    ViewerResourceBridge.stringResByName("settings_large_type_summary_off", "Default type scale — turn on for larger 18sp body text and 14sp small labels across all layout packs")
                                                },
                                            ),
                                            checked = largeTypeEnabled,
                                            onCheckedChange = { enabled -> host.setLargeTypeEnabled(enabled) },
                                            modifier = Modifier.testTag("settings_large_type_toggle"),
                                        )
                                        ThemedSwitchRow(
                                            title = viewerStringResource("settings_desktop_floaters_title", "Desktop floaters"),
                                            summary =
                                            stringResource(
                                                if (desktopFloatersEnabled) {
                                                    ViewerResourceBridge.stringResByName("settings_desktop_floaters_summary_on", "Show overlapping floating tool windows over the 3D world on 1440dp and wider screens")
                                                } else {
                                                    ViewerResourceBridge.stringResByName("settings_desktop_floaters_summary_off", "Use the two-pane split cockpit on 1440dp and wider screens")
                                                },
                                            ),
                                            checked = desktopFloatersEnabled,
                                            onCheckedChange = { enabled -> host.setDesktopFloatersEnabled(enabled) },
                                            modifier = Modifier.testTag("settings_desktop_floaters_toggle"),
                                        )
                                        ThemedSwitchRow(
                                            title = viewerStringResource("settings_reduce_motion", "Reduce motion"),
                                            summary =
                                            stringResource(
                                                if (reduceMotionEnabled) {
                                                    ViewerResourceBridge.stringResByName("settings_reduce_motion_enabled_summary", "Enabled — decorative branding and recovery animations snap to static frames immediately")
                                                } else {
                                                    ViewerResourceBridge.stringResByName("settings_reduce_motion_disabled_summary", "Follows Android Remove Animations setting; turn on to disable non-essential motion in Linkpoint")
                                                },
                                            ),
                                            checked = reduceMotionEnabled,
                                            onCheckedChange = { enabled -> host.setReduceMotionEnabled(enabled) },
                                            modifier = Modifier.testTag("settings_reduce_motion_toggle"),
                                        )
                                        DisplayAccessibilityColorVisionSection(
                                            colorVisionMode = colorVisionMode,
                                            onSelectMode = { mode -> host.setColorVisionModeKey(mode.storageKey) },
                                        )
                                        DisplayAccessibilityDyslexiaSection(
                                            dyslexiaReadingModeEnabled = dyslexiaReadingModeEnabled,
                                            onToggle = { enabled -> host.setDyslexiaReadingModeEnabled(enabled) },
                                        )
                                        FeatureSettingsHostBridge.host.VisualComfortSettingsSection(host = host)
                                    }
                                }

                                SETTINGS_LANGUAGE_PANEL_KEY -> item(key = "settings_language_panel") {
                                    val appLanguageTag by host.appLanguageTag.collectAsStateWithLifecycle()
                                    val shareLanguageWithObjects by host.shareLanguageWithObjects.collectAsStateWithLifecycle()
                                    var showLanguagePicker by rememberSaveable { mutableStateOf(false) }
                                    val context = LocalContext.current
                                    val configuration = LocalConfiguration.current
                                    val systemLocale = remember(context, configuration) {
                                        AppLocaleController.resolveSystemLocale(context)
                                    }
                                    val activeLanguageSummary = if (appLanguageTag.isBlank()) {
                                        viewerStringResource(
                                            "settings_language_system_default_summary",
                                            "System default (%1\$s)",
                                            AppLanguages.systemDefaultNativeName(systemLocale),
                                        )
                                    } else {
                                        AppLanguages.resolveActive(appLanguageTag, systemLocale).nativeName
                                    }
                                    ThemedToolPanel(
                                        title = viewerStringResource("settings_language_title", "Language"),
                                        subtitle = activeLanguageSummary,
                                        accentColor = SettingsThemeStyle.sectionAccent(SettingsSectionRole.APPEARANCE, activeGroup, cs, lp),
                                        collapsible = descriptor.collapsible,
                                        expanded = panelExpanded,
                                        onToggleExpanded = togglePanel,
                                        collapseToggleTestTag = headerTag,
                                        modifier = Modifier.testTag("settings_language_panel"),
                                    ) {
                                        ThemedButton(
                                            onClick = { showLanguagePicker = true },
                                            variant = ThemedButtonVariant.TONAL,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                                .testTag("settings_language_picker_button"),
                                        ) {
                                            Icon(
                                                imageVector = LinkpointIcons.System.Language,
                                                contentDescription = null,
                                                modifier = Modifier.size(18.dp),
                                            )
                                            Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                                            Text(viewerStringResource("settings_language_change_action", "Change language"))
                                        }
                                        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                                        ThemedSwitchRow(
                                            title = viewerStringResource("settings_language_share_with_objects_title", "Share language with scripted objects"),
                                            summary = viewerStringResource("settings_language_share_with_objects_summary", "In-world HUDs and scripted objects can read your active language."),
                                            checked = shareLanguageWithObjects,
                                            onCheckedChange = { host.setShareLanguageWithObjects(it) },
                                            modifier = Modifier.testTag("settings_language_share_with_objects_toggle"),
                                        )
                                    }
                                    if (showLanguagePicker) {
                                        LanguagePickerSheet(host = host, onDismiss = { showLanguagePicker = false })
                                    }
                                }

                                SETTINGS_DISPLAY_NAME_PANEL_KEY -> item(key = "settings_display_name_panel") {
                                    val displayNameFormat by host.session.displayNameFormat.collectAsStateWithLifecycle()
                                    val currentFormatLabel =
                                        stringResource(
                                            when (displayNameFormat) {
                                                DisplayNameFormat.DISPLAY_NAME_ONLY -> {
                                                    ViewerResourceBridge.stringResByName("social_display_name_format_display_only", "Display Name only")
                                                }

                                                DisplayNameFormat.DISPLAY_NAME_WITH_USERNAME -> {
                                                    ViewerResourceBridge.stringResByName("social_display_name_format_display_and_username", "Display Name (username)")
                                                }

                                                DisplayNameFormat.LEGACY_ONLY -> {
                                                    ViewerResourceBridge.stringResByName("social_display_name_format_legacy_only", "Legacy username only")
                                                }
                                            },
                                        )
                                    ThemedToolPanel(
                                        title = viewerStringResource("social_display_name_format_title", "Display Name Format"),
                                        subtitle = currentFormatLabel,
                                        accentColor = SettingsThemeStyle.sectionAccent(SettingsSectionRole.APPEARANCE, activeGroup, cs, lp),
                                        collapsible = descriptor.collapsible,
                                        expanded = panelExpanded,
                                        onToggleExpanded = togglePanel,
                                        collapseToggleTestTag = headerTag,
                                        modifier = Modifier.testTag("settings_display_name_panel"),
                                    ) {
                                        val options =
                                            listOf(
                                                DisplayNameFormat.DISPLAY_NAME_WITH_USERNAME to
                                                    ViewerResourceBridge.stringResByName("social_display_name_format_display_and_username", "Display Name (username)"),
                                                DisplayNameFormat.DISPLAY_NAME_ONLY to ViewerResourceBridge.stringResByName("social_display_name_format_display_only", "Display Name only"),
                                                DisplayNameFormat.LEGACY_ONLY to ViewerResourceBridge.stringResByName("social_display_name_format_legacy_only", "Legacy username only"),
                                            )
                                        for ((fmt, labelRes) in options) {
                                            ThemedRadioRow(
                                                title = stringResource(labelRes),
                                                selected = displayNameFormat == fmt,
                                                onClick = { host.setDisplayNameFormat(fmt) },
                                                modifier = Modifier.testTag("settings_display_name_format_${fmt.name.lowercase()}"),
                                            )
                                        }
                                    }
                                }

                                SETTINGS_AVATAR_NAMEPLATES_PANEL_KEY -> item(key = SETTINGS_AVATAR_NAMEPLATES_PANEL_KEY) {
                                    SettingsAvatarNameplatesPanel(
                                        host = host,
                                        accentColor = SettingsThemeStyle.sectionAccent(SettingsSectionRole.APPEARANCE, activeGroup, cs, lp),
                                        collapsible = descriptor.collapsible,
                                        expanded = panelExpanded,
                                        onToggleExpanded = togglePanel,
                                        collapseToggleTestTag = headerTag,
                                    )
                                }

                                SETTINGS_CHAT_BEHAVIOR_PANEL_KEY -> item(key = SETTINGS_CHAT_BEHAVIOR_PANEL_KEY) {
                                    SettingsChatBehaviorPanel(
                                        host = host,
                                        autoSendDictatedChat = autoSendDictatedChat,
                                        accentColor = SettingsThemeStyle.sectionAccent(SettingsSectionRole.NOTIFICATIONS, activeGroup, cs, lp),
                                        collapsible = descriptor.collapsible,
                                        expanded = panelExpanded,
                                        onToggleExpanded = togglePanel,
                                        collapseToggleTestTag = headerTag,
                                        buttonShape = buttonShape,
                                    )
                                }

                                SETTINGS_KEYWORD_ALERTS_PANEL_KEY -> item(key = SETTINGS_KEYWORD_ALERTS_PANEL_KEY) {
                                    KeywordAlertsSettingsPanel(
                                        host = host,
                                        presetGroup = activeGroup,
                                        collapsible = descriptor.collapsible,
                                        expanded = panelExpanded,
                                        onToggleExpanded = togglePanel,
                                        collapseToggleTestTag = headerTag,
                                    )
                                }

                                SETTINGS_NOTIFICATIONS_PANEL_KEY -> item(key = SETTINGS_NOTIFICATIONS_PANEL_KEY) {
                                    NotificationsSettingsPanel(
                                        host = host,
                                        presetGroup = activeGroup,
                                        onOpenSoundNotifications = onOpenSoundNotifications,
                                        collapsible = descriptor.collapsible,
                                        expanded = panelExpanded,
                                        onToggleExpanded = togglePanel,
                                        collapseToggleTestTag = headerTag,
                                    )
                                }

                                SETTINGS_CONNECTION_PANEL_KEY -> item(key = SETTINGS_CONNECTION_PANEL_KEY) {
                                    ConnectionSettingsPanel(
                                        host = host,
                                        presetGroup = activeGroup,
                                        onOpenCacheManager = {
                                            host.subViews.select(ScreenSubViewRegistry.SCREEN_SETTINGS, "cache")
                                        },
                                        collapsible = descriptor.collapsible,
                                        expanded = panelExpanded,
                                        onToggleExpanded = togglePanel,
                                        collapseToggleTestTag = headerTag,
                                    )
                                }

                                SETTINGS_MATURITY_PANEL_KEY -> item(key = SETTINGS_MATURITY_PANEL_KEY) {
                                    AccountMaturitySettingsPanel(
                                        host = host,
                                        presetGroup = activeGroup,
                                        collapsible = descriptor.collapsible,
                                        expanded = panelExpanded,
                                        onToggleExpanded = togglePanel,
                                        collapseToggleTestTag = headerTag,
                                    )
                                }

                                SETTINGS_AUDIO_VOICE_PANEL_KEY -> item(key = SETTINGS_AUDIO_VOICE_PANEL_KEY) {
                                    AudioAndVoiceSettingsPanel(
                                        host = host,
                                        presetGroup = activeGroup,
                                        onOpenSoundMixer = onOpenSoundMixer,
                                        collapsible = descriptor.collapsible,
                                        expanded = panelExpanded,
                                        onToggleExpanded = togglePanel,
                                        collapseToggleTestTag = headerTag,
                                    )
                                }

                                SETTINGS_VOICE_SHORTCUTS_PANEL_KEY -> item(key = SETTINGS_VOICE_SHORTCUTS_PANEL_KEY) {
                                    VoiceShortcutsSettingsPanel(
                                        host = host,
                                        presetGroup = activeGroup,
                                        collapsible = descriptor.collapsible,
                                        expanded = panelExpanded,
                                        onToggleExpanded = togglePanel,
                                        collapseToggleTestTag = headerTag,
                                    )
                                }

                                SETTINGS_GRAPHICS_PANEL_KEY -> item(key = "settings_graphics_panel") {
                                    GraphicsSettingsPanel(
                                        host = host,
                                        presetGroup = activeGroup,
                                        onOpenAvatarRenderSettings = onOpenAvatarRenderSettings,
                                        collapsible = descriptor.collapsible,
                                        expanded = panelExpanded,
                                        onToggleExpanded = togglePanel,
                                        collapseToggleTestTag = headerTag,
                                    )
                                }

                                SETTINGS_CONTROLS_PANEL_KEY -> item(key = "settings_controls_panel") {
                                    val inputCfg by host.worldInput.config.collectAsStateWithLifecycle()
                                    val connectedPads by host.worldInput.connectedGamepads.collectAsStateWithLifecycle()
                                    val presetName = stringResource(remember(inputCfg) { inputCfg.matchingGamepadPreset()?.labelRes } ?: ViewerResourceBridge.stringResByName("settings_graphics_game_mode_custom", "Custom"))
                                    val jumpPad = KeyChord.gamepadButtonLabel(inputCfg.gamepadBindings[WorldAction.JUMP_FLY_UP] ?: 0)
                                    val flyPad = KeyChord.gamepadButtonLabel(inputCfg.gamepadBindings[WorldAction.TOGGLE_FLY] ?: 0)

                                    ThemedToolPanel(
                                        title = viewerStringResource("settings_controls_panel_title", "Controls & Input"),
                                        subtitle =
                                        if (connectedPads.isNotEmpty()) {
                                            viewerStringResource("settings_controls_subtitle_gamepad", "%1\$s · %2\$s Gamepad", connectedPads.first(), presetName)
                                        } else if (hapticsEnabled) {
                                            viewerStringResource("settings_controls_subtitle_haptics_active", "Tactile haptics active · %1\$s SL Controls", presetName)
                                        } else {
                                            viewerStringResource("settings_controls_subtitle_haptics_off", "Tactile haptics off · %1\$s SL Controls", presetName)
                                        },
                                        accentColor =
                                        SettingsThemeStyle.sectionAccent(
                                            SettingsSectionRole.CONTROLS,
                                            activeGroup,
                                            cs,
                                            lp,
                                        ),
                                        collapsible = descriptor.collapsible,
                                        expanded = panelExpanded,
                                        onToggleExpanded = togglePanel,
                                        collapseToggleTestTag = headerTag,
                                        modifier = Modifier.testTag("settings_controls_panel"),
                                    ) {
                                        ThemedSwitchRow(
                                            title = viewerStringResource("settings_tactile_haptic_feedback", "Tactile Haptic Feedback"),
                                            summary = stringResource(
                                                if (hapticsEnabled) {
                                                    ViewerResourceBridge.stringResByName("settings_tactile_haptics_enabled_summary", "Enabled — crisp touch feedback for 3D object picks, HUD taps, movement controls, and settings toggles (follows system haptic settings)")
                                                } else {
                                                    ViewerResourceBridge.stringResByName("settings_tactile_haptics_disabled_summary", "Disabled — no vibration feedback for 3D viewport or settings controls")
                                                },
                                            ),
                                            checked = hapticsEnabled,
                                            onCheckedChange = { enabled ->
                                                host.haptics.setHapticFeedbackEnabled(enabled)
                                                if (enabled) {
                                                    // Immediate confirmation pulse when re-enabling haptics
                                                    LinkpointHaptics.performToggle(settingsView, checked = true, enabled = true)
                                                }
                                            },
                                            modifier = Modifier.testTag("settings_haptics_toggle"),
                                        )
                                        ThemedSwitchRow(
                                            title = viewerStringResource("settings_world_haptics_title", "World Event Haptics"),
                                            summary =
                                            stringResource(
                                                if (worldHapticsEnabled) {
                                                    ViewerResourceBridge.stringResByName("settings_world_haptics_summary_on", "Enabled — textured vibrations for collisions, teleports, L\$ payments, sitting, and landings")
                                                } else {
                                                    ViewerResourceBridge.stringResByName("settings_world_haptics_summary_off", "Disabled — in-world events will not trigger phone or controller vibrations")
                                                },
                                            ),
                                            checked = worldHapticsEnabled,
                                            onCheckedChange = { enabled -> host.haptics.setWorldHapticsEnabled(enabled) },
                                            enabled = hapticsEnabled,
                                            modifier = Modifier.testTag("settings_world_haptics_toggle"),
                                        )
                                        WorldAndBeatHapticsSettingsControls(
                                            haptics = host.haptics,
                                            hapticsEnabled = hapticsEnabled,
                                            worldHapticsEnabled = worldHapticsEnabled,
                                            gamepadRumbleEnabled = gamepadRumbleEnabled,
                                            worldHapticsIntensity = worldHapticsIntensity,
                                            worldHapticsQuietMode = worldHapticsQuietMode,
                                        )
                                        ThemedCard(
                                            modifier = Modifier.fillMaxWidth(),
                                        ) {
                                            val contentCs = MaterialTheme.colorScheme
                                            Text(
                                                text = viewerStringResource("shell_more_controller_l_stick_move_r", "Controller: L-Stick Move · R-Stick Camera · Jump %1\$s · Fly %2\$s", jumpPad, flyPad),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = contentCs.onSurfaceVariant,
                                            )
                                        }
                                        ThemedButton(
                                            onClick = onOpenControls,
                                            shape = buttonShape,
                                            modifier =
                                            Modifier
                                                .fillMaxWidth()
                                                .defaultMinSize(minHeight = 48.dp)
                                                .testTag("settings_open_controls"),
                                            variant = ThemedButtonVariant.TONAL,
                                        ) {
                                            Icon(LinkpointIcons.System.Gamepad, contentDescription = null, modifier = Modifier.size(18.dp))
                                            Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                                            Text(viewerStringResource("shell_more_visual_game_controller_key_mapping", "Visual Game Controller & Key Mapping (SL Defaults)"))
                                        }
                                    }
                                }

                                SETTINGS_HUD_OVERLAY_LAYOUT_PANEL_KEY -> item(key = "settings_hud_overlay_layout_panel") {
                                    SettingsHudOverlayLayoutPanel(
                                        host = host,
                                        accentColor = SettingsThemeStyle.sectionAccent(
                                            SettingsSectionRole.CONTROLS,
                                            activeGroup,
                                            cs,
                                            lp,
                                        ),
                                        collapsible = descriptor.collapsible,
                                        expanded = panelExpanded,
                                        onToggleExpanded = togglePanel,
                                        collapseToggleTestTag = headerTag,
                                        onEdit2dHudLayout = onEdit2dHudLayout,
                                    )
                                }

                                SETTINGS_NAVIGATION_LAYOUT_PANEL_KEY -> item(key = SETTINGS_NAVIGATION_LAYOUT_PANEL_KEY) {
                                    SettingsNavigationLayoutPanel(
                                        host = host,
                                        accentColor = SettingsThemeStyle.sectionAccent(
                                            SettingsSectionRole.APPEARANCE,
                                            activeGroup,
                                            cs,
                                            lp,
                                        ),
                                        collapsible = descriptor.collapsible,
                                        expanded = panelExpanded,
                                        onToggleExpanded = togglePanel,
                                        collapseToggleTestTag = headerTag,
                                        chromeMode = LocalRenderedNavChromeMode.current,
                                    )
                                }

                                SETTINGS_CHAT_TRANSLATION_PANEL_KEY -> item(key = "settings_chat_translation_panel") {
                                    ChatTranslationSettingsPanel(
                                        host = host,
                                        presetGroup = activeGroup,
                                        collapsible = descriptor.collapsible,
                                        expanded = panelExpanded,
                                        onToggleExpanded = togglePanel,
                                        collapseToggleTestTag = headerTag,
                                    )
                                }

                                SETTINGS_CHAT_INTELLIGENCE_PANEL_KEY -> item(key = "settings_chat_intelligence_panel") {
                                    FeatureSettingsHostBridge.host.ChatIntelligenceSettingsPanel(
                                        host = host,
                                        presetGroup = activeGroup,
                                        collapsible = descriptor.collapsible,
                                        expanded = panelExpanded,
                                        onToggleExpanded = togglePanel,
                                        collapseToggleTestTag = headerTag,
                                    )
                                }

                                SETTINGS_LOVENSE_PANEL_KEY -> item(key = "settings_lovense_panel") {
                                    ThemedToolPanel(
                                        title = viewerStringResource("settings_lovense_panel_title", "Lovense Haptics (Standard API)"),
                                        subtitle = lovenseSubtitle,
                                        accentColor = SettingsThemeStyle.sectionAccent(SettingsSectionRole.ADVANCED, activeGroup, cs, lp),
                                        collapsible = descriptor.collapsible,
                                        expanded = panelExpanded,
                                        onToggleExpanded = togglePanel,
                                        collapseToggleTestTag = headerTag,
                                        modifier = Modifier.testTag("settings_lovense_panel"),
                                    ) {
                                        ThemedSwitchRow(
                                            title = viewerStringResource("settings_lovense_enable_title", "Enable Lovense Standard API"),
                                            summary =
                                            if (lovenseConfig.enabled) {
                                                viewerStringResource("settings_lovense_enable_summary_on", "Relays consented OwnerSay haptic commands to Lovense Remote / Connect on your phone or LAN")
                                            } else {
                                                viewerStringResource("settings_lovense_enable_summary_off", "Off by default — no local network traffic and no Bluetooth permissions required")
                                            },
                                            checked = lovenseConfig.enabled,
                                            onCheckedChange = { host.setLovenseEnabled(it) },
                                            modifier = Modifier.testTag("settings_lovense_toggle"),
                                        )
                                        if (lovenseConfig.enabled) {
                                            ThemedTextField(
                                                value = lovenseHostText,
                                                onValueChange = { lovenseHostText = it },
                                                label = { Text(viewerStringResource("settings_lovense_host_label", "Companion Host (127.0.0.1 or LAN IP)")) },
                                                singleLine = true,
                                                modifier =
                                                Modifier
                                                    .fillMaxWidth()
                                                    .testTag("settings_lovense_host_field"),
                                            )
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                                            ) {
                                                ThemedTextField(
                                                    value = lovenseHttpPortText,
                                                    onValueChange = { lovenseHttpPortText = it.filter { ch -> ch.isDigit() }.take(5) },
                                                    label = { Text(viewerStringResource("settings_lovense_http_port_label", "HTTP Port")) },
                                                    singleLine = true,
                                                    modifier =
                                                    Modifier
                                                        .weight(1f)
                                                        .testTag("settings_lovense_http_port_field"),
                                                )
                                                ThemedTextField(
                                                    value = lovenseHttpsPortText,
                                                    onValueChange = { lovenseHttpsPortText = it.filter { ch -> ch.isDigit() }.take(5) },
                                                    label = { Text(viewerStringResource("settings_lovense_https_port_label", "HTTPS Port")) },
                                                    singleLine = true,
                                                    modifier =
                                                    Modifier
                                                        .weight(1f)
                                                        .testTag("settings_lovense_https_port_field"),
                                                )
                                            }
                                            ThemedSwitchRow(
                                                title = viewerStringResource("settings_lovense_https_title", "Use local .lovense.club HTTPS"),
                                                summary = viewerStringResource("settings_lovense_https_summary", "Uses scoped TLS only for loopback and private LAN *.lovense.club endpoints"),
                                                checked = lovenseConfig.useHttps,
                                                onCheckedChange = { useHttps ->
                                                    host.updateLovenseEndpoint(
                                                        host = lovenseHostText,
                                                        httpPort = lovenseHttpPortText.toIntOrNull() ?: lovenseConfig.httpPort,
                                                        httpsPort = lovenseHttpsPortText.toIntOrNull() ?: lovenseConfig.httpsPort,
                                                        useHttps = useHttps,
                                                    )
                                                },
                                                modifier = Modifier.testTag("settings_lovense_https_toggle"),
                                            )
                                            ThemedButton(
                                                onClick = {
                                                    val candidateHost = lovenseHostText.trim().ifBlank { LovenseConfig.DEFAULT_HOST }
                                                    if (!LovenseLocalTlsPolicy.isAllowedLocalEndpointHost(candidateHost)) {
                                                        lovenseFeedback =
                                                            ctx.getString(ViewerResourceBridge.stringResByName("settings_lovense_endpoint_host_invalid", "Host must be 127.0.0.1, localhost, or a private LAN IP / .lovense.club host."))
                                                    } else {
                                                        host.updateLovenseEndpoint(
                                                            host = candidateHost,
                                                            httpPort = lovenseHttpPortText.toIntOrNull() ?: lovenseConfig.httpPort,
                                                            httpsPort = lovenseHttpsPortText.toIntOrNull() ?: lovenseConfig.httpsPort,
                                                            useHttps = lovenseConfig.useHttps,
                                                        )
                                                        lovenseFeedback =
                                                            ctx.getString(
                                                                ViewerResourceBridge.stringResByName("settings_lovense_endpoint_saved", "Saved endpoint: %1\$s"),
                                                                LovenseLocalTlsPolicy.buildCommandUrl(
                                                                    host.lovenseConfig.value,
                                                                ),
                                                            )
                                                    }
                                                },
                                                shape = buttonShape,
                                                variant = ThemedButtonVariant.OUTLINED,
                                                modifier =
                                                Modifier
                                                    .fillMaxWidth()
                                                    .defaultMinSize(minHeight = 48.dp)
                                                    .testTag("settings_lovense_save_endpoint_button"),
                                            ) {
                                                Text(viewerStringResource("settings_lovense_save_endpoint", "Save Endpoint"))
                                            }
                                            ThemedLabeledSlider(
                                                label = viewerStringResource("settings_lovense_intensity_cap_label", "Intensity Cap"),
                                                value = lovenseConfig.intensityCap.toFloat(),
                                                onValueChange = { host.setLovenseIntensityCap(it.roundToInt()) },
                                                sliderModifier = Modifier.testTag("settings_lovense_intensity_slider"),
                                                valueRange =
                                                LovenseConfig.MIN_INTENSITY_CAP.toFloat()..LovenseConfig.MAX_INTENSITY_CAP.toFloat(),
                                                steps = LovenseConfig.MAX_INTENSITY_CAP - LovenseConfig.MIN_INTENSITY_CAP - 1,
                                                unit = SliderValueUnit.INTEGER,
                                                valueFormatter = { v -> "${v.roundToInt()} / 20 (${v.roundToInt() * 5}%)" },
                                                summary = viewerStringResource("settings_lovense_intensity_cap_summary", "Clamps all scripted Function and Pattern motor levels to this ceiling"),
                                            )
                                            AdaptiveActionButtonGroup(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                                            ) { itemModifier ->
                                                ThemedButton(
                                                    enabled = !lovenseBusy,
                                                    onClick = {
                                                        lovenseBusy = true
                                                        lovenseFeedback = ctx.getString(ViewerResourceBridge.stringResByName("settings_lovense_discovering", "Discovering toys…"))
                                                        lovenseScope.launch {
                                                            try {
                                                                val res = host.discoverLovenseToys()
                                                                lovenseFeedback = if (res.ok) {
                                                                    if (res.toys.isEmpty()) {
                                                                        ctx.getString(ViewerResourceBridge.stringResByName("settings_lovense_connected_no_toys", "Connected — no paired toys reported"))
                                                                    } else {
                                                                        ctx.resources.getQuantityString(
                                                                            ViewerResourceBridge.pluralResByName("settings_lovense_found_toys", "Found %1\$d toy: %2\$s", "Found %1\$d toys: %2\$s"),
                                                                            res.toys.size,
                                                                            res.toys.size,
                                                                            res.toys.joinToString { it.displayName },
                                                                        )
                                                                    }
                                                                } else {
                                                                    val reason = (res.error ?: LovenseError.CompanionUnreachable())
                                                                        .formatLocalized(ctx)
                                                                    ctx.getString(ViewerResourceBridge.stringResByName("settings_lovense_discovery_failed", "Discovery failed: %1\$s"), reason)
                                                                }
                                                            } catch (e: CancellationException) {
                                                                throw e
                                                            } catch (e: Exception) {
                                                                lovenseFeedback = formatLovenseError(ctx, ViewerResourceBridge.stringResByName("settings_lovense_discovery_error", "Discovery error: %1\$s"), e)
                                                            } finally {
                                                                lovenseBusy = false
                                                            }
                                                        }
                                                    },
                                                    shape = buttonShape,
                                                    variant = ThemedButtonVariant.TONAL,
                                                    modifier =
                                                    itemModifier
                                                        .defaultMinSize(minHeight = 48.dp)
                                                        .testTag("settings_lovense_discover_button"),
                                                ) {
                                                    Text(viewerStringResource("settings_lovense_discover_toys", "Discover Toys"))
                                                }
                                                ThemedButton(
                                                    enabled = !lovenseBusy,
                                                    onClick = {
                                                        lovenseBusy = true
                                                        lovenseFeedback = ctx.getString(ViewerResourceBridge.stringResByName("settings_lovense_sending_pulse", "Sending test pulse…"))
                                                        lovenseScope.launch {
                                                            try {
                                                                val res = host.sendLovenseTestPulse()
                                                                lovenseFeedback = formatLovensePulseFeedback(ctx, res.ok, res.error)
                                                            } catch (e: CancellationException) {
                                                                throw e
                                                            } catch (e: Exception) {
                                                                lovenseFeedback = formatLovenseError(ctx, ViewerResourceBridge.stringResByName("settings_lovense_pulse_error", "Test pulse error: %1\$s"), e)
                                                            } finally {
                                                                lovenseBusy = false
                                                            }
                                                        }
                                                    },
                                                    shape = buttonShape,
                                                    variant = ThemedButtonVariant.OUTLINED,
                                                    modifier =
                                                    itemModifier
                                                        .defaultMinSize(minHeight = 48.dp)
                                                        .testTag("settings_lovense_test_pulse_button"),
                                                ) {
                                                    Text(viewerStringResource("settings_lovense_test_pulse", "Test Pulse"))
                                                }
                                            }
                                            val statusLine = lovenseFeedback ?: lovenseStatus.lastErrorReason?.let { err ->
                                                viewerStringResource("settings_lovense_error_status", "Error: %1\$s", err.formatLocalized())
                                            }
                                            if (!statusLine.isNullOrBlank()) {
                                                Text(
                                                    text = statusLine,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = if (lovenseStatus.lastErrorReason != null) cs.error else cs.onSurfaceVariant,
                                                    modifier = Modifier.linkpointPoliteStatus(),
                                                )
                                            }
                                            if (lovenseStatus.toys.isNotEmpty()) {
                                                ThemedSectionTitle(
                                                    viewerStringResource(
                                                        "settings_lovense_discovered_toys_header",
                                                        "Discovered Toys (%1\$d)",
                                                        lovenseStatus.toys.size,
                                                    ),
                                                )
                                                for (toy in lovenseStatus.toys) {
                                                    val bat = if (toy.battery >= 0) "${toy.battery}%" else "—"
                                                    val stateLabel =
                                                        if (toy.connected) {
                                                            viewerStringResource("settings_lovense_status_online", "Online")
                                                        } else {
                                                            viewerStringResource("settings_lovense_status_offline", "Offline")
                                                        }
                                                    Text(
                                                        text =
                                                        viewerStringResource(
                                                            "settings_lovense_toy_item",
                                                            "• %1\$s (%2\$s, Battery: %3\$s)",
                                                            toy.displayName,
                                                            stateLabel,
                                                            bat,
                                                        ),
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = cs.onSurface,
                                                    )
                                                }
                                            }
                                            if (lovenseConfig.trustedOwners.isNotEmpty()) {
                                                ThemedSectionTitle(
                                                    viewerStringResource(
                                                        "settings_lovense_trusted_owners_header",
                                                        "Trusted Owners (%1\$d)",
                                                        lovenseConfig.trustedOwners.size,
                                                    ),
                                                )
                                                for (ownerId in lovenseConfig.trustedOwners) {
                                                    val label = host.session.knownName(ownerId) ?: ownerId.toString().take(13)
                                                    Row(
                                                        modifier = Modifier.fillMaxWidth(),
                                                        horizontalArrangement = Arrangement.SpaceBetween,
                                                        verticalAlignment = Alignment.CenterVertically,
                                                    ) {
                                                        Text(
                                                            text = label,
                                                            style = MaterialTheme.typography.bodySmall,
                                                            modifier = Modifier.weight(1f),
                                                        )
                                                        ThemedButton(
                                                            onClick = { host.revokeLovenseOwner(ownerId) },
                                                            variant = ThemedButtonVariant.TEXT,
                                                            modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                                                        ) {
                                                            Text(viewerStringResource("settings_lovense_revoke", "Revoke"))
                                                        }
                                                    }
                                                }
                                            }
                                            ThemedButton(
                                                onClick = { showLovenseControl = !showLovenseControl },
                                                shape = buttonShape,
                                                variant = ThemedButtonVariant.OUTLINED,
                                                modifier =
                                                Modifier
                                                    .fillMaxWidth()
                                                    .defaultMinSize(minHeight = 48.dp)
                                                    .testTag("settings_lovense_control_button"),
                                            ) {
                                                Text(
                                                    if (showLovenseControl) {
                                                        viewerStringResource("settings_lovense_hide_control_sheet", "Hide Control & Panic Stop")
                                                    } else {
                                                        viewerStringResource("settings_lovense_open_control_sheet", "Open Control & Panic Stop Sheet")
                                                    },
                                                )
                                            }
                                            if (showLovenseControl) {
                                                FeatureSettingsHostBridge.host.LovenseControlSheet(host = host, onClose = { showLovenseControl = false })
                                            }
                                        }
                                    }
                                }

                                SETTINGS_ADVANCED_PANEL_KEY -> item(key = "settings_advanced_panel") {
                                    ThemedToolPanel(
                                        title = viewerStringResource("settings_advanced_rlva_panel_title", "Advanced & RLVa"),
                                        subtitle = advancedSubtitle,
                                        accentColor = SettingsThemeStyle.sectionAccent(SettingsSectionRole.ADVANCED, activeGroup, cs, lp),
                                        collapsible = descriptor.collapsible,
                                        expanded = panelExpanded,
                                        onToggleExpanded = togglePanel,
                                        collapseToggleTestTag = headerTag,
                                        modifier = Modifier.testTag("settings_advanced_panel"),
                                    ) {
                                        ThemedSwitchRow(
                                            title = viewerStringResource("settings_enable_rlva_title", "Enable RLVa (RestrainedLove API)"),
                                            summary = if (rlvaEnabled) {
                                                viewerPluralStringResource("settings_rlva_enabled_summary", "Active (%1\$d restriction) — objects you wear can issue @commands", "Active (%1\$d restrictions) — objects you wear can issue @commands", rlvaRestrictions.size, rlvaRestrictions.size)
                                            } else {
                                                viewerStringResource("settings_rlva_disabled_summary", "Off by default — all scripted viewer restrictions are ignored")
                                            },
                                            checked = rlvaEnabled,
                                            onCheckedChange = { host.setRlvaEnabled(it) },
                                            modifier = Modifier.testTag("settings_rlva_toggle"),
                                        )
                                        if (rlvaEnabled) {
                                            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                                            ThemedSectionTitle(viewerStringResource("settings_rlva_owner_verification_title", "Command Owner Verification"))
                                            FlowRow(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                                                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                                            ) {
                                                ThemedChip(
                                                    selected = rlvaOwnerVerificationMode == RlvaOwnerVerificationMode.OWNER_ONLY,
                                                    onClick = { host.setRlvaOwnerVerificationMode(RlvaOwnerVerificationMode.OWNER_ONLY) },
                                                    label = { Text(viewerStringResource("settings_rlva_mode_owner_only", "Owner Only")) },
                                                    modifier =
                                                    Modifier
                                                        .defaultMinSize(minHeight = 48.dp)
                                                        .testTag("settings_rlva_mode_owner_only"),
                                                )
                                                ThemedChip(
                                                    selected = rlvaOwnerVerificationMode == RlvaOwnerVerificationMode.TRUSTED_OWNERS,
                                                    onClick = {
                                                        host.setRlvaOwnerVerificationMode(
                                                            RlvaOwnerVerificationMode.TRUSTED_OWNERS,
                                                        )
                                                    },
                                                    label = { Text(viewerStringResource("settings_rlva_mode_trusted_owners", "Trusted Owners")) },
                                                    modifier =
                                                    Modifier
                                                        .defaultMinSize(minHeight = 48.dp)
                                                        .testTag("settings_rlva_mode_trusted_owners"),
                                                )
                                                ThemedChip(
                                                    selected = rlvaOwnerVerificationMode == RlvaOwnerVerificationMode.ALLOW_ALL,
                                                    onClick = { host.setRlvaOwnerVerificationMode(RlvaOwnerVerificationMode.ALLOW_ALL) },
                                                    label = { Text(viewerStringResource("settings_rlva_mode_allow_all", "Allow All")) },
                                                    modifier =
                                                    Modifier
                                                        .defaultMinSize(minHeight = 48.dp)
                                                        .testTag("settings_rlva_mode_allow_all"),
                                                )
                                            }
                                            Text(
                                                text = when (rlvaOwnerVerificationMode) {
                                                    RlvaOwnerVerificationMode.OWNER_ONLY ->
                                                        viewerStringResource("settings_rlva_mode_owner_only_desc", "Only objects owned by your avatar can execute RLVa @commands.")

                                                    RlvaOwnerVerificationMode.TRUSTED_OWNERS ->
                                                        viewerStringResource("settings_rlva_mode_trusted_owners_desc", "Allows RLVa @commands from your own objects and from trusted owner UUIDs listed below.")

                                                    RlvaOwnerVerificationMode.ALLOW_ALL ->
                                                        viewerStringResource("settings_rlva_mode_allow_all_desc", "Warning: owner check disabled — any object in range can issue RLVa @commands.")
                                                },
                                                style = MaterialTheme.typography.bodySmall,
                                                color =
                                                if (rlvaOwnerVerificationMode == RlvaOwnerVerificationMode.ALLOW_ALL) {
                                                    cs.error
                                                } else {
                                                    cs.onSurfaceVariant
                                                },
                                            )
                                            if (rlvaOwnerVerificationMode == RlvaOwnerVerificationMode.TRUSTED_OWNERS) {
                                                Text(
                                                    text =
                                                    viewerStringResource(
                                                        "settings_rlva_trusted_owners_header",
                                                        "Trusted Owner UUIDs (%1\$d)",
                                                        rlvaTrustedOwners.size,
                                                    ),
                                                    style = MaterialTheme.typography.labelMedium,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = cs.onSurface,
                                                )
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                ) {
                                                    ThemedTextField(
                                                        value = rlvaTrustedOwnerInput,
                                                        onValueChange = {
                                                            rlvaTrustedOwnerInput = it
                                                            rlvaTrustedOwnerInvalid = false
                                                        },
                                                        label = { Text(viewerStringResource("settings_rlva_trusted_owner_uuid_label", "Trusted Owner UUID")) },
                                                        singleLine = true,
                                                        isError = rlvaTrustedOwnerInvalid,
                                                        errorMessage =
                                                        if (rlvaTrustedOwnerInvalid) {
                                                            viewerStringResource("settings_rlva_trusted_owner_invalid", "Enter a valid non-zero UUID (e.g. a1b2c3d4-e5f6-a7b8-c9d0-e1f2a3b4c5d6).")
                                                        } else {
                                                            null
                                                        },
                                                        modifier =
                                                        Modifier
                                                            .weight(1f)
                                                            .testTag("settings_rlva_trusted_owner_input"),
                                                    )
                                                    ThemedButton(
                                                        onClick = {
                                                            val parsed =
                                                                runCatching {
                                                                    UUID.fromString(
                                                                        rlvaTrustedOwnerInput.trim(),
                                                                    )
                                                                }.getOrNull()
                                                            if (parsed != null && host.addRlvaTrustedOwner(parsed)) {
                                                                rlvaTrustedOwnerInput = ""
                                                                rlvaTrustedOwnerInvalid = false
                                                            } else {
                                                                rlvaTrustedOwnerInvalid = true
                                                            }
                                                        },
                                                        shape = buttonShape,
                                                        modifier =
                                                        Modifier
                                                            .defaultMinSize(minHeight = 48.dp)
                                                            .testTag("settings_rlva_trusted_owner_add"),
                                                    ) {
                                                        Text(viewerStringResource("settings_rlva_trusted_owner_add", "Add"))
                                                    }
                                                }
                                                if (rlvaTrustedOwners.isEmpty()) {
                                                    Text(
                                                        text = viewerStringResource("settings_rlva_trusted_owner_empty", "No trusted owners added yet. Paste an avatar UUID above to allow their objects."),
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = cs.onSurfaceVariant,
                                                    )
                                                } else {
                                                    val sortedOwners =
                                                        remember(rlvaTrustedOwners) {
                                                            rlvaTrustedOwners.sortedBy { it.toString() }
                                                        }
                                                    Column(
                                                        modifier = Modifier.fillMaxWidth(),
                                                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                                                    ) {
                                                        for (ownerId in sortedOwners) {
                                                            Row(
                                                                modifier = Modifier.fillMaxWidth(),
                                                                verticalAlignment = Alignment.CenterVertically,
                                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                            ) {
                                                                Text(
                                                                    text = ownerId.toString(),
                                                                    style = MaterialTheme.typography.bodySmall,
                                                                    color = cs.onSurface,
                                                                    maxLines = 1,
                                                                    overflow = TextOverflow.Ellipsis,
                                                                    modifier = Modifier.weight(1f),
                                                                )
                                                                ThemedIconButton(
                                                                    onClick = { host.removeRlvaTrustedOwner(ownerId) },
                                                                    modifier =
                                                                    Modifier
                                                                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                                                        .testTag("settings_rlva_trusted_owner_remove_$ownerId"),
                                                                ) {
                                                                    Icon(
                                                                        imageVector = LinkpointIcons.Action.Trash,
                                                                        contentDescription =
                                                                        viewerStringResource(
                                                                            "settings_rlva_remove_trusted_owner_cd",
                                                                            "Remove trusted owner %1\$s",
                                                                            ownerId.toString(),
                                                                        ),
                                                                    )
                                                                }
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                            Text(
                                                text = viewerStringResource(
                                                    "settings_rlva_trust_policy_summary",
                                                    "Trust policy: %1\$s",
                                                    rlvaPresetDisplayName(rlvaTrustPolicy.preset),
                                                ),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = cs.onSurfaceVariant,
                                                modifier = Modifier.testTag("settings_rlva_trust_policy_summary"),
                                            )
                                            ThemedButton(
                                                onClick = { showRlvaAudit = !showRlvaAudit },
                                                shape = buttonShape,
                                                modifier =
                                                Modifier
                                                    .fillMaxWidth()
                                                    .defaultMinSize(minHeight = 48.dp)
                                                    .testTag("settings_rlva_audit_button"),
                                                variant = ThemedButtonVariant.OUTLINED,
                                            ) {
                                                Text(
                                                    if (showRlvaAudit) {
                                                        viewerStringResource("settings_rlva_hide_safety_hub", "Hide RLVa Safety Hub")
                                                    } else {
                                                        viewerPluralStringResource(
                                                            "settings_rlva_open_safety_hub",
                                                            "Open RLVa Safety Hub (%1\$d active)",
                                                            "Open RLVa Safety Hub (%1\$d active)",
                                                            rlvaRestrictions.size,
                                                            rlvaRestrictions.size,
                                                        )
                                                    },
                                                )
                                            }
                                        }
                                        if (showRlvaAudit) {
                                            FeatureSettingsHostBridge.host.RlvaAuditSheet(host = host, onClose = { showRlvaAudit = false })
                                        }
                                        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                                        ThemedSectionTitle(viewerStringResource("lsl_bridge_section_title", "LSL Client Bridge (Firestorm-Compatible)"))
                                        FeatureSettingsHostBridge.host.LslBridgeControlsContent(
                                            config = lslBridgeConfig,
                                            status = lslBridgeStatus,
                                            rlvaCanFly = !rlvaEnabled || (rlvaRestrictions.isEmpty() || host.session.rlva.canFly()),
                                            showEnableToggle = true,
                                            onSetEnabled = host::setLslBridgeEnabled,
                                            onSetFlightAssist = host::setLslBridgeFlightAssist,
                                            onSetMoveLock = host::setLslBridgeMoveLock,
                                            onSetMoveLockAutoRelease = host::setLslBridgeMoveLockAutoRelease,
                                            onReconnect = {
                                                val _ = host.reconnectLslBridge()
                                            },
                                            modifier = Modifier.testTag("settings_lsl_bridge_section"),
                                        )
                                    }
                                }

                                SETTINGS_LOCAL_REGION_PANEL_KEY -> item(key = "settings_local_region_panel") {
                                    LocalRegionSettingsPanel(
                                        accentColor = SettingsThemeStyle.sectionAccent(SettingsSectionRole.ADVANCED, activeGroup, cs, lp),
                                        collapsible = descriptor.collapsible,
                                        expanded = panelExpanded,
                                        onToggleExpanded = togglePanel,
                                        collapseToggleTestTag = headerTag,
                                    )
                                }

                                SETTINGS_BUILD_LSL_PREPROCESSOR_PANEL_KEY -> item(key = SETTINGS_BUILD_LSL_PREPROCESSOR_PANEL_KEY) {
                                    LslPreprocessorSettingsPanel(
                                        host = host,
                                        accentColor = SettingsThemeStyle.sectionAccent(SettingsSectionRole.ADVANCED, activeGroup, cs, lp),
                                        collapsible = descriptor.collapsible,
                                        expanded = panelExpanded,
                                        onToggleExpanded = togglePanel,
                                        collapseToggleTestTag = headerTag,
                                    )
                                }

                                SETTINGS_SECURITY_PANEL_KEY -> item(key = "settings_security_panel") {
                                    SecurityBiometricSettingsPanel(
                                        host = host,
                                        accentColor = SettingsThemeStyle.sectionAccent(SettingsSectionRole.ADVANCED, activeGroup, cs, lp),
                                        buttonShape = buttonShape,
                                        collapsible = descriptor.collapsible,
                                        expanded = panelExpanded,
                                        onToggleExpanded = togglePanel,
                                        collapseToggleTestTag = headerTag,
                                    )
                                }

                                SETTINGS_FIREBASE_ACCOUNT_PANEL_KEY -> item(key = SETTINGS_FIREBASE_ACCOUNT_PANEL_KEY) {
                                    FeatureSettingsHostBridge.host.FirebaseAccountSettingsPanel(
                                        accentColor = SettingsThemeStyle.sectionAccent(SettingsSectionRole.ADVANCED, activeGroup, cs, lp),
                                        collapsible = descriptor.collapsible,
                                        expanded = panelExpanded,
                                        onToggleExpanded = togglePanel,
                                        collapseToggleTestTag = headerTag,
                                    )
                                }

                                SETTINGS_BACKUP_RESTORE_RESET_PANEL_KEY -> item(key = "settings_backup_restore_reset_panel") {
                                    BackupRestoreResetSection(
                                        host = host,
                                        accentColor = SettingsThemeStyle.sectionAccent(SettingsSectionRole.STORAGE, activeGroup, cs, lp),
                                        collapsible = descriptor.collapsible,
                                        expanded = panelExpanded,
                                        onToggleExpanded = togglePanel,
                                        collapseToggleTestTag = headerTag,
                                    )
                                }

                                SETTINGS_DIAGNOSTICS_PANEL_KEY -> item(key = "settings_diagnostics_panel") {
                                    SettingsDiagnosticsPanel(
                                        subtitle = diagnosticsSubtitle,
                                        accentColor =
                                        SettingsThemeStyle.sectionAccent(
                                            SettingsSectionRole.DIAGNOSTICS,
                                            activeGroup,
                                            cs,
                                            lp,
                                        ),
                                        collapsible = descriptor.collapsible,
                                        expanded = panelExpanded,
                                        onToggleExpanded = togglePanel,
                                        collapseToggleTestTag = headerTag,
                                        buttonShape = buttonShape,
                                        developerMode = developerMode,
                                        autoSaveDownloads = autoSaveDownloads,
                                        performanceMonitor = performanceMonitor,
                                        onOpenDeveloperSettings = onOpenDeveloperSettings,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun formatLovenseError(
    ctx: android.content.Context,
    @androidx.annotation.StringRes errorRes: Int,
    err: Exception,
): String = ctx.getString(errorRes, err.message ?: ctx.getString(ViewerResourceBridge.stringResByName("settings_lovense_unreachable", "unreachable")))

private fun formatLovensePulseFeedback(
    ctx: android.content.Context,
    ok: Boolean,
    error: LovenseError?,
): String = if (ok) {
    ctx.getString(ViewerResourceBridge.stringResByName("settings_lovense_test_pulse_sent", "Test pulse sent!"))
} else {
    val reason = (error ?: LovenseError.TestPulseFailed()).formatLocalized(ctx)
    ctx.getString(ViewerResourceBridge.stringResByName("settings_lovense_test_pulse_failed", "Test pulse failed: %1\$s"), reason)
}
