package app.linkpoint.viewer.data

import android.content.ContentResolver
import androidx.annotation.StringRes
import androidx.core.content.edit
import androidx.core.net.toUri
import app.linkpoint.core.cache.CacheBucket
import app.linkpoint.core.login.AccountKey
import app.linkpoint.core.lsl.LslPreprocessorConfig
import app.linkpoint.core.model.CategoryDefaultPermissions
import app.linkpoint.core.model.DefaultCreationPermissions
import app.linkpoint.core.scene.BuildCoordinateFrame
import app.linkpoint.core.scene.BuildGridSettings
import app.linkpoint.viewer.voice.VoiceCaptionDisplayMode
import app.linkpoint.viewer.voice.VoiceCaptionLayoutMode

/**
 * Six user-facing categories for Linkpoint settings backup, selective restore, and scoped reset.
 */
enum class SettingsCategory(
    val wireKey: String,
    private val titleKey: ViewerDataStringKey,
    private val summaryKey: ViewerDataStringKey,
) {
    APPEARANCE_UI(
        wireKey = "appearance_ui",
        titleKey = ViewerDataStringKey.SETTINGS_BACKUP_CAT_APPEARANCE_UI,
        summaryKey = ViewerDataStringKey.SETTINGS_BACKUP_CAT_APPEARANCE_UI_SUMMARY,
    ),
    GRAPHICS_PHOTOTOOLS(
        wireKey = "graphics_phototools",
        titleKey = ViewerDataStringKey.SETTINGS_BACKUP_CAT_GRAPHICS_PHOTOTOOLS,
        summaryKey = ViewerDataStringKey.SETTINGS_BACKUP_CAT_GRAPHICS_PHOTOTOOLS_SUMMARY,
    ),
    CONTROLS_AUDIO(
        wireKey = "controls_audio",
        titleKey = ViewerDataStringKey.SETTINGS_BACKUP_CAT_CONTROLS_AUDIO,
        summaryKey = ViewerDataStringKey.SETTINGS_BACKUP_CAT_CONTROLS_AUDIO_SUMMARY,
    ),
    GRIDS_NAVIGATION(
        wireKey = "grids_navigation",
        titleKey = ViewerDataStringKey.SETTINGS_BACKUP_CAT_GRIDS_NAVIGATION,
        summaryKey = ViewerDataStringKey.SETTINGS_BACKUP_CAT_GRIDS_NAVIGATION_SUMMARY,
    ),
    SOCIAL_AO(
        wireKey = "social_ao",
        titleKey = ViewerDataStringKey.SETTINGS_BACKUP_CAT_SOCIAL_AO,
        summaryKey = ViewerDataStringKey.SETTINGS_BACKUP_CAT_SOCIAL_AO_SUMMARY,
    ),
    ADVANCED_STORAGE(
        wireKey = "advanced_storage",
        titleKey = ViewerDataStringKey.SETTINGS_BACKUP_CAT_ADVANCED_STORAGE,
        summaryKey = ViewerDataStringKey.SETTINGS_BACKUP_CAT_ADVANCED_STORAGE_SUMMARY,
    ),
    ;

    @get:StringRes
    val titleRes: Int get() = ViewerDataHostBridge.stringRes(titleKey)

    @get:StringRes
    val summaryRes: Int get() = ViewerDataHostBridge.stringRes(summaryKey)

    companion object {
        private val byWireKeyMap = entries.associateBy { it.wireKey }

        fun fromWireKey(wireKey: String?): SettingsCategory? = wireKey?.let { byWireKeyMap[it] }
    }
}

/** SharedPreferences primitive value type enforced during backup encoding and fail-closed decoding. */
enum class PrefValueType(val wireName: String) {
    STRING("string"),
    BOOLEAN("boolean"),
    INT("int"),
    LONG("long"),
    FLOAT("float"),
    ;

    companion object {
        private val byWireNameMap = entries.associateBy { it.wireName }

        fun fromWireName(name: String?): PrefValueType? = name?.let { byWireNameMap[it] }
    }
}

/** Scoping dimension for dynamic SharedPreferences key prefixes. */
enum class PrefKeyScope {
    /** Keyed by `<prefix><gridScope>` (exact grid cache scope). */
    GRID,

    /** Keyed by `<prefix><gridScope>_<fixedSuffix>` (e.g. agent or avatar UUID). */
    GRID_FIXED_SUFFIX,

    /** Keyed by `<prefix><accountScope>` (canonical `<gridScope>_<accountHash>` or legacy `<grid>_<name>`). */
    ACCOUNT,

    /** Not scoped to a grid or account (e.g. notification channel IDs or credential keys handled separately). */
    UNSCOPED,
}

/** Registry entry for a single fixed SharedPreferences key. */
data class ExactPrefKeySpec(
    val key: String,
    val category: SettingsCategory,
    val valueType: PrefValueType,
)

/** Registry entry for a dynamic per-account, per-grid, or per-avatar key prefix. */
data class PrefixPrefKeySpec(
    val prefix: String,
    val category: SettingsCategory,
    val valueType: PrefValueType,
    val scope: PrefKeyScope,
)

/** Registry entry for an excluded dynamic key prefix and its cleanup scope. */
data class ExcludedPrefixSpec(
    val prefix: String,
    val scope: PrefKeyScope,
)

/** Resolved allowlist match for a concrete SharedPreferences key. */
data class ResolvedPrefKey(
    val key: String,
    val category: SettingsCategory,
    val valueType: PrefValueType,
)

/**
 * Explicit allowlist mapping every non-secret preference key in [Prefs] to one of six
 * [SettingsCategory] buckets.
 *
 * Security & compliance invariant: Keystore-encrypted secrets (`pwd:*`, `mfa:*`,
 * `local_grid_access_code`, `mcp_bearer_token`, `mcp_relay_token`), device-bound identifiers
 * (`device`), TPV ToS acceptance flags (`tos_accepted_*`), security-critical trust/auth/remote
 * controls (RLVa, Lovense, biometric payment/unlock, Linden spend guardrails, MCP/AppFunctions,
 * and bug auto-upload/endpoints), crash/update bookkeeping (`bug_unacknowledged_crash_id`,
 * `bug_last_exit_ts`, `update_last_check_ms`, `update_skipped_tag`), and ephemeral server caches
 * (`mute_raw_*`, `mute_crc_*`, `last_mute_crc`, `notifications_*`) are strictly excluded and never
 * exported, overwritten, or reset.
 */
object PrefsKeyRegistry {
    /** Exact keys that must NEVER be exported, overwritten, or reset. */
    val EXCLUDED_EXACT_KEYS: Set<String> = setOf(
        // Keystore-encrypted secrets
        "local_grid_access_code",
        "mcp_bearer_token",
        "mcp_relay_token",
        "external_routine_trigger_token",
        ProxyPrefs.KEY_PROXY_SOCKS5_PASSWORD,
        FlickrAccountStore.KEY_ACCESS_TOKEN,
        FlickrAccountStore.KEY_ACCESS_TOKEN_SECRET,
        FlickrAccountStore.KEY_PENDING_REQUEST_TOKEN,
        FlickrAccountStore.KEY_PENDING_REQUEST_TOKEN_SECRET,
        FlickrAccountStore.KEY_PENDING_REQUEST_TOKEN_TS,
        FlickrAccountStore.KEY_CONSUMER_KEY,
        FlickrAccountStore.KEY_CONSUMER_SECRET,
        FlickrAccountStore.KEY_USERNAME,
        FlickrAccountStore.KEY_USER_NSID,
        // Security-critical trust, authentication, remote-control, and diagnostic-upload controls
        "rlva_enabled",
        "rlva_owner_verification_mode",
        "rlva_trusted_owners",
        "lovense_enabled",
        "lovense_host",
        "lovense_http_port",
        "lovense_https_port",
        "lovense_use_https",
        "lovense_intensity_cap",
        "lovense_trusted_owners",
        Prefs.KEY_BIOMETRIC_PAYMENT_CONFIRM,
        Prefs.KEY_BIOMETRIC_PAYMENT_THRESHOLD,
        Prefs.KEY_BIOMETRIC_SAVED_ACCOUNT_UNLOCK,
        Prefs.KEY_GUEST_HANDOFF_SCREEN_PINNING,
        "mcp_enabled",
        "mcp_app_functions_enabled",
        "external_routine_intent_enabled",
        "outbound_event_bridge_enabled",
        "outbound_event_bridge_packages_json",
        "outbound_event_bridge_webhooks_json",
        Prefs.KEY_VOICE_SHORTCUTS_SYNC_ENABLED,
        Prefs.KEY_VOICE_SHORTCUTS_CONFIRM_ROUTINES,
        "mcp_lan_enabled",
        "mcp_access_scope",
        "mcp_public_endpoint_url",
        "mcp_relay_url",
        "mcp_port",
        "mcp_tool_permissions",
        "mcp_approval_timeout_ms",
        "bug_auto_upload",
        "bug_upload_endpoint",
        // Device & compliance / crash / update bookkeeping
        "device",
        Prefs.KEY_CACHED_GPU_RENDERER,
        Prefs.KEY_CACHED_GPU_RENDERER_FINGERPRINT,
        Prefs.KEY_CACHED_GPU_MAX_TEXTURE_SIZE,
        Prefs.KEY_VULKAN_AUTO_FALLBACK_FINGERPRINT,
        KEY_VULKAN_AUTO_FALLBACK_APP_VERSION,
        KEY_VULKAN_AUTO_FALLBACK_REASON,
        KEY_VULKAN_AUTO_FALLBACK_DETAIL,
        Prefs.KEY_RENDER_ATTEMPT_MARKER,
        Prefs.KEY_RENDER_CRASH_RECOVERY_NOTICE,
        "bug_unacknowledged_crash_id",
        "bug_last_exit_ts",
        "update_last_check_ms",
        "update_skipped_tag",
        "update_deferred_install",
        "notification_permission_requested",
        "microphone_permission_requested",
        "camera_permission_requested",
        // Ephemeral server-side cache / legacy migration flags
        "last_mute_crc",
        Prefs.KEY_NOTIFY_IM_GROUP_LEGACY,
        Prefs.KEY_NOTIFY_IM_GROUP_MIGRATED,
        Prefs.KEY_UI_SOUND_IM_SPLIT_MIGRATED,
        Prefs.KEY_NOTIFY_RADAR_IMPORTANCE_MIGRATED,
        Prefs.KEY_RETIRED_NOTIFICATION_CHANNELS,
        Prefs.KEY_RETIRED_NOTIFICATION_CHANNEL_GROUPS,
        Prefs.KEY_PENDING_NOTIFY_CHANNEL_RESTORE_RECONCILE,
        Prefs.KEY_DND_OVERRIDE_LOST_CHANNELS,
        Prefs.KEY_APP_LOCALE_MIGRATED_TO_PLATFORM,
        KEY_PENDING_GRID_STORAGE_PURGES,
    )

    /** Excluded dynamic key prefixes with their cleanup scope metadata. */
    val EXCLUDED_PREFIX_SPECS: List<ExcludedPrefixSpec> = listOf(
        ExcludedPrefixSpec(AccountKey.PASSWORD_KEY_PREFIX, PrefKeyScope.UNSCOPED),
        ExcludedPrefixSpec("mfa:", PrefKeyScope.UNSCOPED),
        ExcludedPrefixSpec("tos_accepted_", PrefKeyScope.UNSCOPED),
        ExcludedPrefixSpec("mute_raw_", PrefKeyScope.GRID_FIXED_SUFFIX),
        ExcludedPrefixSpec("mute_crc_", PrefKeyScope.GRID_FIXED_SUFFIX),
        ExcludedPrefixSpec("notifications_", PrefKeyScope.GRID_FIXED_SUFFIX),
        ExcludedPrefixSpec("cached_favorites_", PrefKeyScope.ACCOUNT),
        ExcludedPrefixSpec(Prefs.KEY_OUTFIT_METADATA_PREFIX, PrefKeyScope.ACCOUNT),
        ExcludedPrefixSpec(Prefs.KEY_NOTIFY_REVISION_PREFIX, PrefKeyScope.UNSCOPED),
        ExcludedPrefixSpec(Prefs.KEY_ACCOUNT_NOTIFY_REVISION_PREFIX, PrefKeyScope.ACCOUNT),
        ExcludedPrefixSpec(Prefs.KEY_LAST_LOGOFF_EPOCH_SEC_V1_PREFIX, PrefKeyScope.ACCOUNT),
        ExcludedPrefixSpec(Prefs.KEY_RLVA_TRUSTED_OWNERS_V2_PREFIX, PrefKeyScope.GRID),
        ExcludedPrefixSpec(Prefs.KEY_RLVA_ENABLED_V1_PREFIX, PrefKeyScope.ACCOUNT),
        ExcludedPrefixSpec(Prefs.KEY_RLVA_OWNER_VERIFICATION_MODE_V1_PREFIX, PrefKeyScope.ACCOUNT),
        ExcludedPrefixSpec(Prefs.KEY_RLVA_TRUSTED_OWNERS_V3_PREFIX, PrefKeyScope.ACCOUNT),
        ExcludedPrefixSpec(Prefs.KEY_RLVA_TRUST_POLICY_V1_PREFIX, PrefKeyScope.GRID),
        ExcludedPrefixSpec(Prefs.KEY_LOVENSE_TRUSTED_OWNERS_V2_PREFIX, PrefKeyScope.GRID),
        ExcludedPrefixSpec(Prefs.KEY_LINDEN_SPEND_GUARDRAILS_V1_PREFIX, PrefKeyScope.ACCOUNT),
    )

    /** Key prefixes that must NEVER be exported, overwritten, or reset. */
    val EXCLUDED_PREFIXES: Set<String> = EXCLUDED_PREFIX_SPECS.mapTo(LinkedHashSet()) { it.prefix }

    /** Exhaustive allowlist of fixed non-secret keys in [Prefs]. */
    val EXACT_KEYS: List<ExactPrefKeySpec> = buildList {
        // ---- Appearance & UI ----
        add(ExactPrefKeySpec("palette", SettingsCategory.APPEARANCE_UI, PrefValueType.STRING))
        add(ExactPrefKeySpec(Prefs.KEY_CUSTOM_THEME_JSON, SettingsCategory.APPEARANCE_UI, PrefValueType.STRING))
        add(ExactPrefKeySpec("layout", SettingsCategory.APPEARANCE_UI, PrefValueType.STRING))
        add(ExactPrefKeySpec(Prefs.KEY_INVENTORY_LAYOUT_MODE, SettingsCategory.APPEARANCE_UI, PrefValueType.STRING))
        add(ExactPrefKeySpec(Prefs.KEY_PLACES_LAYOUT_MODE, SettingsCategory.APPEARANCE_UI, PrefValueType.STRING))
        add(ExactPrefKeySpec(Prefs.KEY_INVENTORY_RECENTS_STRIP_COLLAPSED, SettingsCategory.APPEARANCE_UI, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_INVENTORY_SORT_SYSTEM_FOLDERS_TO_TOP, SettingsCategory.APPEARANCE_UI, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_INVENTORY_ALWAYS_SORT_FOLDERS_BY_NAME, SettingsCategory.APPEARANCE_UI, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_INVENTORY_EMPTY_FOLDER_VISIBILITY, SettingsCategory.APPEARANCE_UI, PrefValueType.STRING))
        add(ExactPrefKeySpec("layout_pack_overrides_v1", SettingsCategory.APPEARANCE_UI, PrefValueType.STRING))
        add(ExactPrefKeySpec(KEY_NAV_LAYOUT_ORDER, SettingsCategory.APPEARANCE_UI, PrefValueType.STRING))
        add(ExactPrefKeySpec(KEY_NAV_LAYOUT_HIDDEN, SettingsCategory.APPEARANCE_UI, PrefValueType.STRING))
        add(ExactPrefKeySpec(KEY_NAV_LAYOUT_COMPACT_SLOTS, SettingsCategory.APPEARANCE_UI, PrefValueType.INT))
        add(ExactPrefKeySpec(KEY_QUICK_PREFS_LAYOUT, SettingsCategory.APPEARANCE_UI, PrefValueType.STRING))
        add(ExactPrefKeySpec(KEY_HUD_TOOLBAR_LAYOUT, SettingsCategory.APPEARANCE_UI, PrefValueType.STRING))
        add(ExactPrefKeySpec("crt_effects_enabled", SettingsCategory.APPEARANCE_UI, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("glass_effects_enabled", SettingsCategory.APPEARANCE_UI, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("large_type_enabled", SettingsCategory.APPEARANCE_UI, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("color_vision_mode", SettingsCategory.APPEARANCE_UI, PrefValueType.STRING))
        add(ExactPrefKeySpec("dyslexia_reading_mode_enabled", SettingsCategory.APPEARANCE_UI, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(ChatDisplayPrefs.KEY_CHAT_FONT_SIZE, SettingsCategory.APPEARANCE_UI, PrefValueType.STRING))
        add(ExactPrefKeySpec(ChatDisplayPrefs.KEY_SHOW_CHAT_TIMESTAMPS, SettingsCategory.APPEARANCE_UI, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(ChatDisplayPrefs.KEY_SHOW_CHAT_TIMESTAMP_SECONDS, SettingsCategory.APPEARANCE_UI, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(ChatDisplayPrefs.KEY_CLOCK_DISPLAY_MODE, SettingsCategory.APPEARANCE_UI, PrefValueType.STRING))
        add(ExactPrefKeySpec(ChatDisplayPrefs.KEY_SHOW_IMS_IN_LOCAL_CHAT, SettingsCategory.APPEARANCE_UI, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(ChatDisplayPrefs.KEY_SHOW_GROUP_CHAT_IN_LOCAL_CHAT, SettingsCategory.APPEARANCE_UI, PrefValueType.BOOLEAN))
        for (source in ChatColorSource.entries) {
            add(ExactPrefKeySpec(source.prefKey, SettingsCategory.APPEARANCE_UI, PrefValueType.LONG))
        }
        add(ExactPrefKeySpec(Prefs.KEY_COMPACT_DENSITY_ENABLED, SettingsCategory.APPEARANCE_UI, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(KEY_COMPACT_GROUPS_SLOT, SettingsCategory.APPEARANCE_UI, PrefValueType.STRING))
        add(ExactPrefKeySpec(Prefs.KEY_DESKTOP_FLOATERS_ENABLED, SettingsCategory.APPEARANCE_UI, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_GESTURES_ENABLED, SettingsCategory.SOCIAL_AO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("reduce_motion_enabled", SettingsCategory.APPEARANCE_UI, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(KEY_TELEMETRY_PAUSED_OVERRIDE, SettingsCategory.APPEARANCE_UI, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("visual_comfort_mode", SettingsCategory.APPEARANCE_UI, PrefValueType.STRING))
        add(ExactPrefKeySpec("visual_comfort_strobe_cap", SettingsCategory.APPEARANCE_UI, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("visual_comfort_glare_ceiling", SettingsCategory.APPEARANCE_UI, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("visual_comfort_smooth_sky", SettingsCategory.APPEARANCE_UI, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("visual_comfort_auto_quarantine", SettingsCategory.APPEARANCE_UI, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("show_favorites_bar", SettingsCategory.APPEARANCE_UI, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("show_favorites_bar_on_chat", SettingsCategory.APPEARANCE_UI, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("minimap_visible", SettingsCategory.APPEARANCE_UI, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("minimap_span_meters", SettingsCategory.APPEARANCE_UI, PrefValueType.FLOAT))
        add(ExactPrefKeySpec("minimap_rotate_with_camera", SettingsCategory.APPEARANCE_UI, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("minimap_auto_center", SettingsCategory.APPEARANCE_UI, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("minimap_show_chat_rings", SettingsCategory.APPEARANCE_UI, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("minimap_show_whisper_ring", SettingsCategory.APPEARANCE_UI, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("minimap_show_chat_ring", SettingsCategory.APPEARANCE_UI, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("minimap_show_shout_ring", SettingsCategory.APPEARANCE_UI, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("minimap_show_objects", SettingsCategory.APPEARANCE_UI, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("minimap_show_property_lines", SettingsCategory.APPEARANCE_UI, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("minimap_show_parcels_for_sale", SettingsCategory.APPEARANCE_UI, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("display_name_format", SettingsCategory.APPEARANCE_UI, PrefValueType.STRING))
        add(ExactPrefKeySpec(Prefs.KEY_APP_LANGUAGE_TAG, SettingsCategory.APPEARANCE_UI, PrefValueType.STRING))
        add(ExactPrefKeySpec(Prefs.KEY_SHARE_LANGUAGE_WITH_OBJECTS, SettingsCategory.APPEARANCE_UI, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_APP_LOCALE_TAGS, SettingsCategory.APPEARANCE_UI, PrefValueType.STRING))
        add(ExactPrefKeySpec(Prefs.KEY_PRIVACY_SHIELD_MANUAL_ENABLED, SettingsCategory.APPEARANCE_UI, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_LOOKAT_HIDE_FROM_OTHERS, SettingsCategory.APPEARANCE_UI, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_LOOKAT_DONT_SEND_ANY, SettingsCategory.APPEARANCE_UI, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_LOOKAT_SHOW_CROSSHAIRS, SettingsCategory.APPEARANCE_UI, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_LOOKAT_SHOW_NAMES, SettingsCategory.APPEARANCE_UI, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_LOOKAT_HIDE_OWN, SettingsCategory.APPEARANCE_UI, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_LOOKAT_SHOW_LINES, SettingsCategory.APPEARANCE_UI, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_POINTAT_PRIVATE_TARGET, SettingsCategory.APPEARANCE_UI, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_SHOW_SELECTION_BEAM, SettingsCategory.APPEARANCE_UI, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_SYSTEM_SEARCH_INDEXING_ENABLED, SettingsCategory.ADVANCED_STORAGE, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_AUTO_BACKUP_SETTINGS_ENABLED, SettingsCategory.ADVANCED_STORAGE, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_AUTO_BACKUP_RESIDENT_STORES_ENABLED, SettingsCategory.ADVANCED_STORAGE, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("hud_global_scale", SettingsCategory.CONTROLS_AUDIO, PrefValueType.FLOAT))
        add(ExactPrefKeySpec("hud_padding_horizontal", SettingsCategory.CONTROLS_AUDIO, PrefValueType.FLOAT))
        add(ExactPrefKeySpec("hud_padding_top", SettingsCategory.CONTROLS_AUDIO, PrefValueType.FLOAT))
        add(ExactPrefKeySpec("hud_padding_bottom", SettingsCategory.CONTROLS_AUDIO, PrefValueType.FLOAT))
        add(ExactPrefKeySpec(Prefs.KEY_HUD_2D_CLUSTER_POSITIONS, SettingsCategory.CONTROLS_AUDIO, PrefValueType.STRING))
        add(ExactPrefKeySpec(Prefs.KEY_HUD_2D_CLUSTER_POSITIONS_LANDSCAPE, SettingsCategory.CONTROLS_AUDIO, PrefValueType.STRING))
        add(ExactPrefKeySpec(Prefs.KEY_HUD_2D_GRID_DENSITY, SettingsCategory.CONTROLS_AUDIO, PrefValueType.STRING))
        add(ExactPrefKeySpec(Prefs.KEY_HUD_2D_SNAP_TO_GRID, SettingsCategory.CONTROLS_AUDIO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("hud_scale_top_essentials", SettingsCategory.CONTROLS_AUDIO, PrefValueType.FLOAT))
        add(ExactPrefKeySpec("hud_scale_movement_pad", SettingsCategory.CONTROLS_AUDIO, PrefValueType.FLOAT))
        add(ExactPrefKeySpec("hud_scale_action_cluster", SettingsCategory.CONTROLS_AUDIO, PrefValueType.FLOAT))
        add(ExactPrefKeySpec("hud_scale_chat_bar", SettingsCategory.CONTROLS_AUDIO, PrefValueType.FLOAT))
        add(ExactPrefKeySpec("hud_scale_minimap", SettingsCategory.CONTROLS_AUDIO, PrefValueType.FLOAT))
        add(ExactPrefKeySpec("hud_scale_perf_overlay", SettingsCategory.CONTROLS_AUDIO, PrefValueType.FLOAT))
        add(ExactPrefKeySpec("hud_scale_desktop_camera_hud", SettingsCategory.CONTROLS_AUDIO, PrefValueType.FLOAT))
        add(ExactPrefKeySpec("hud_scale_macro_strip", SettingsCategory.CONTROLS_AUDIO, PrefValueType.FLOAT))
        add(ExactPrefKeySpec("hud_scale_voice_captions", SettingsCategory.CONTROLS_AUDIO, PrefValueType.FLOAT))
        add(ExactPrefKeySpec("hud_scale_hop_itinerary", SettingsCategory.CONTROLS_AUDIO, PrefValueType.FLOAT))
        add(ExactPrefKeySpec("hud_scale_sound_radar", SettingsCategory.CONTROLS_AUDIO, PrefValueType.FLOAT))
        add(ExactPrefKeySpec("hud_scale_side_toolbar", SettingsCategory.CONTROLS_AUDIO, PrefValueType.FLOAT))
        add(ExactPrefKeySpec(Prefs.KEY_HUD_ONE_HANDED_MODE, SettingsCategory.CONTROLS_AUDIO, PrefValueType.STRING))
        add(ExactPrefKeySpec(Prefs.KEY_HUD_SHOW_TOP_ESSENTIALS_BAR, SettingsCategory.CONTROLS_AUDIO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_HUD_SHOW_MOVEMENT_PAD, SettingsCategory.CONTROLS_AUDIO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_HUD_SHOW_ACTION_CLUSTER, SettingsCategory.CONTROLS_AUDIO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_HUD_SHOW_BOTTOM_CHAT_BAR, SettingsCategory.CONTROLS_AUDIO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_HUD_SHOW_DESKTOP_CAMERA_HUD, SettingsCategory.CONTROLS_AUDIO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_HUD_SHOW_HOP_ITINERARY, SettingsCategory.CONTROLS_AUDIO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_HUD_SHOW_INLINE_CAM_GFX_OVERLAY, SettingsCategory.CONTROLS_AUDIO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_HUD_SHOW_PERFORMANCE_OVERLAYS, SettingsCategory.CONTROLS_AUDIO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("hud_macro_strip_visible", SettingsCategory.CONTROLS_AUDIO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("lsl_bridge_enabled", SettingsCategory.CONTROLS_AUDIO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("lsl_bridge_flight_assist_enabled", SettingsCategory.CONTROLS_AUDIO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("lsl_bridge_movelock_enabled", SettingsCategory.CONTROLS_AUDIO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("lsl_bridge_movelock_auto_release", SettingsCategory.CONTROLS_AUDIO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_BUILD_GRID_FRAME, SettingsCategory.APPEARANCE_UI, PrefValueType.STRING))
        add(ExactPrefKeySpec(Prefs.KEY_BUILD_GRID_SNAP_ENABLED, SettingsCategory.APPEARANCE_UI, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_BUILD_GRID_UNIT_METERS, SettingsCategory.APPEARANCE_UI, PrefValueType.FLOAT))
        add(ExactPrefKeySpec(Prefs.KEY_BUILD_GRID_SNAP_SUB_UNITS, SettingsCategory.APPEARANCE_UI, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_BUILD_GRID_ROTATION_STEP_DEG, SettingsCategory.APPEARANCE_UI, PrefValueType.FLOAT))
        add(ExactPrefKeySpec(Prefs.KEY_BUILD_GRID_DECIMAL_PRECISION, SettingsCategory.APPEARANCE_UI, PrefValueType.INT))
        add(ExactPrefKeySpec(Prefs.KEY_BUILD_STRETCH_BOTH_SIDES, SettingsCategory.APPEARANCE_UI, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_BUILD_STRETCH_TEXTURES, SettingsCategory.APPEARANCE_UI, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_BUILD_SELECT_OWNED_ONLY, SettingsCategory.APPEARANCE_UI, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_BUILD_SELECT_MOVABLE_ONLY, SettingsCategory.APPEARANCE_UI, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_BUILD_SELECT_BY_SURROUNDING, SettingsCategory.APPEARANCE_UI, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_BUILD_LIMIT_SELECT_DISTANCE, SettingsCategory.APPEARANCE_UI, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_BUILD_MAX_SELECT_DISTANCE_METERS, SettingsCategory.APPEARANCE_UI, PrefValueType.FLOAT))
        add(ExactPrefKeySpec(Prefs.KEY_BUILD_SHOW_LIGHT_RADIUS, SettingsCategory.APPEARANCE_UI, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_BUILD_SHOW_SOUND_RADIUS, SettingsCategory.APPEARANCE_UI, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_BUILD_SHOW_HIDDEN_SELECTION, SettingsCategory.APPEARANCE_UI, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_BUILD_EDIT_AXIS_AT_ROOT, SettingsCategory.APPEARANCE_UI, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_DEFAULT_CREATION_PERMS_OBJECTS, SettingsCategory.APPEARANCE_UI, PrefValueType.STRING))
        add(ExactPrefKeySpec(Prefs.KEY_DEFAULT_CREATION_PERMS_UPLOADS, SettingsCategory.APPEARANCE_UI, PrefValueType.STRING))
        add(ExactPrefKeySpec(Prefs.KEY_DEFAULT_CREATION_PERMS_SCRIPTS, SettingsCategory.APPEARANCE_UI, PrefValueType.STRING))
        add(ExactPrefKeySpec(Prefs.KEY_DEFAULT_CREATION_PERMS_NOTECARDS, SettingsCategory.APPEARANCE_UI, PrefValueType.STRING))
        add(ExactPrefKeySpec(Prefs.KEY_DEFAULT_CREATION_PERMS_GESTURES, SettingsCategory.APPEARANCE_UI, PrefValueType.STRING))
        add(ExactPrefKeySpec(Prefs.KEY_DEFAULT_CREATION_PERMS_WEARABLES, SettingsCategory.APPEARANCE_UI, PrefValueType.STRING))
        add(ExactPrefKeySpec(Prefs.KEY_LSL_PREPROCESSOR_ENABLED, SettingsCategory.APPEARANCE_UI, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_LSL_PREPROC_OPTIMIZER, SettingsCategory.APPEARANCE_UI, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_LSL_PREPROC_SWITCH, SettingsCategory.APPEARANCE_UI, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_LSL_PREPROC_LAZY_LISTS, SettingsCategory.APPEARANCE_UI, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_LSL_PREPROC_LOCAL_INCLUDE_URI, SettingsCategory.APPEARANCE_UI, PrefValueType.STRING))
        add(ExactPrefKeySpec(Prefs.KEY_SCRIPT_EDITOR_FONT_SIZE_SP, SettingsCategory.APPEARANCE_UI, PrefValueType.INT))

        // ---- Graphics & Phototools ----
        add(ExactPrefKeySpec(FlickrAccountStore.KEY_DEFAULT_SAFETY_LEVEL, SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.STRING))
        add(ExactPrefKeySpec(FlickrAccountStore.KEY_DEFAULT_INCLUDE_LOCATION, SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("render_engine_backend", SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.STRING))
        add(ExactPrefKeySpec("filament_graphics_api", SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.STRING))
        add(ExactPrefKeySpec("pbr_materials_enabled", SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("dynamic_sky_ibl", SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("shadow_detail", SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.INT))
        add(ExactPrefKeySpec("shadow_resolution_scale", SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.FLOAT))
        add(ExactPrefKeySpec("glow_on", SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("show_hover_text", SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("show_avatar_nameplates", SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(AvatarNameplatePrefKeys.AVATAR_NAMEPLATE_MODE, SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.STRING))
        add(ExactPrefKeySpec(AvatarNameplatePrefKeys.AVATAR_NAMEPLATE_BRIEF_SECONDS, SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.INT))
        add(ExactPrefKeySpec(AvatarNameplatePrefKeys.AVATAR_GROUP_TITLE_MODE, SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.STRING))
        add(ExactPrefKeySpec(AvatarNameplatePrefKeys.SHOW_OWN_NAMEPLATE, SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(AvatarNameplatePrefKeys.HIGHLIGHT_FRIENDS_NAMEPLATES, SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(AvatarNameplatePrefKeys.COLORIZE_CONTACT_SET_NAMEPLATES, SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_SHOW_CHAT_BUBBLES, SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_CHAT_BUBBLE_OPACITY, SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.FLOAT))
        add(ExactPrefKeySpec(Prefs.KEY_CHAT_BUBBLE_FADE_SECONDS, SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.INT))
        add(ExactPrefKeySpec(Prefs.KEY_SHOW_OBJECT_CHAT_BUBBLES, SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("show_property_lines", SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("show_land_owners", SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("ban_line_mode", SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.STRING))
        add(ExactPrefKeySpec("anti_aliasing_mode", SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.STRING))
        add(ExactPrefKeySpec("ssao_quality", SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.STRING))
        add(ExactPrefKeySpec("ssr_enabled", SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("graphics_base_preset_level", SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.INT))
        add(ExactPrefKeySpec("anisotropy_level", SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.FLOAT))
        add(ExactPrefKeySpec("terrain_triplanar_enabled", SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("volumetric_clouds_enabled", SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("soft_shadow_pcss_enabled", SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("effects_budget_tier", SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.STRING))
        add(ExactPrefKeySpec("bounce_light_level", SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.INT))
        add(ExactPrefKeySpec("adaptive_exposure", SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("render_attached_lights", SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("max_local_lights", SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.INT))
        add(ExactPrefKeySpec("vram_budget_mb", SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.INT))
        add(ExactPrefKeySpec("max_texture_dimension", SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.INT))
        add(ExactPrefKeySpec("max_avatar_complexity", SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.INT))
        add(ExactPrefKeySpec("max_non_impostor_avatars", SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.INT))
        add(ExactPrefKeySpec("avatar_lod_factor", SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.FLOAT))
        add(ExactPrefKeySpec("avatar_pbr_materials_mode", SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.STRING))
        add(ExactPrefKeySpec("avatar_draw_distance_meters", SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.FLOAT))
        add(ExactPrefKeySpec("max_attachments_per_avatar", SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.INT))
        add(ExactPrefKeySpec("avatar_physics_detail", SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.FLOAT))
        add(ExactPrefKeySpec("always_show_friends", SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("render_friends_only", SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("avatar_overrides_v1", SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.STRING))
        add(ExactPrefKeySpec("stereo_preview_enabled", SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("gpu_skinning_enabled", SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("draw_distance_meters", SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.FLOAT))
        add(ExactPrefKeySpec("progressive_draw_distance_enabled", SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("progressive_draw_distance_interval_seconds", SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.INT))
        add(ExactPrefKeySpec("max_drawn_objects", SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.INT))
        add(ExactPrefKeySpec("mesh_lod_factor", SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.FLOAT))
        add(ExactPrefKeySpec("ignore_fov_zoom_for_lods", SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("dynamic_resolution_enabled", SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("battery_saver_enabled", SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("vsync_mode", SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.STRING))
        add(ExactPrefKeySpec("frame_rate_cap", SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.STRING))
        add(ExactPrefKeySpec("governor_degradation_priority", SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.STRING))
        add(ExactPrefKeySpec("predictive_texture_preloading", SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("keep_world_scene_in_background", SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("picture_in_picture_enabled", SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("show_render_stats", SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("show_lag_meter", SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_TELEMETRY_VERBOSITY, SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.STRING))
        add(ExactPrefKeySpec("xr_ipd_mm", SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.FLOAT))
        add(ExactPrefKeySpec("xr_head_tracking_enabled", SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("aurora_god_rays_enabled", SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("aurora_god_rays_intensity", SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.FLOAT))
        add(ExactPrefKeySpec("aurora_sky_enabled", SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("aurora_sky_intensity", SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.FLOAT))
        add(ExactPrefKeySpec("aurora_fog_density_multiplier", SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.FLOAT))
        add(ExactPrefKeySpec("aurora_bloom_strength", SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.FLOAT))
        add(ExactPrefKeySpec("aurora_progressive_avatar_streaming", SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("aurora_avatar_loading_silhouette_mode", SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.STRING))
        add(ExactPrefKeySpec("weather_preset_key", SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.STRING))
        add(ExactPrefKeySpec("saved_graphics_presets_v1", SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.STRING))
        add(ExactPrefKeySpec("graphics_auto_tier_applied_v1", SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("camera_bookmarks_v1", SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.STRING))
        add(ExactPrefKeySpec("camera_rails_v1", SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.STRING))
        add(ExactPrefKeySpec("phototools_camera_bookmarks_json", SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.STRING))
        add(ExactPrefKeySpec("phototools_cinematic_look_json", SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.STRING))
        add(ExactPrefKeySpec("phototools_saved_look_presets_json", SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.STRING))
        add(ExactPrefKeySpec(Prefs.KEY_UNIFIED_VISUAL_PRESETS, SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.STRING))
        add(ExactPrefKeySpec(Prefs.KEY_PHOTOTOOLS_SKY_STATE, SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.STRING))
        add(ExactPrefKeySpec("snapshot_show_hud", SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("snapshot_show_ui", SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("avatar_pose_presets_json", SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.STRING))
        add(ExactPrefKeySpec("avatar_group_pose_presets_json", SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.STRING))
        add(ExactPrefKeySpec("custom_camera_snap", SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.STRING))

        // ---- Controls & Audio ----
        add(ExactPrefKeySpec("input_config_v1", SettingsCategory.CONTROLS_AUDIO, PrefValueType.STRING))
        add(ExactPrefKeySpec("movement_control_style", SettingsCategory.CONTROLS_AUDIO, PrefValueType.STRING))
        add(ExactPrefKeySpec("joystick_horizontal_mode", SettingsCategory.CONTROLS_AUDIO, PrefValueType.STRING))
        add(ExactPrefKeySpec("thumbstick_placement", SettingsCategory.CONTROLS_AUDIO, PrefValueType.STRING))
        add(ExactPrefKeySpec("double_tap_land_action", SettingsCategory.CONTROLS_AUDIO, PrefValueType.STRING))
        add(ExactPrefKeySpec("always_fly_after_teleport", SettingsCategory.CONTROLS_AUDIO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("world_map_double_tap_teleport", SettingsCategory.CONTROLS_AUDIO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("quick_touch_enabled", SettingsCategory.CONTROLS_AUDIO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("radial_pie_menu_enabled", SettingsCategory.CONTROLS_AUDIO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("haptic_feedback_enabled", SettingsCategory.CONTROLS_AUDIO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("world_haptics_enabled", SettingsCategory.CONTROLS_AUDIO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("gamepad_rumble_enabled", SettingsCategory.CONTROLS_AUDIO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("world_haptics_intensity", SettingsCategory.CONTROLS_AUDIO, PrefValueType.FLOAT))
        add(ExactPrefKeySpec("world_haptics_quiet_mode", SettingsCategory.CONTROLS_AUDIO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("music_beat_haptics_enabled", SettingsCategory.CONTROLS_AUDIO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("music_beat_haptics_intensity", SettingsCategory.CONTROLS_AUDIO, PrefValueType.FLOAT))
        add(ExactPrefKeySpec("wayfinding_haptics_enabled", SettingsCategory.CONTROLS_AUDIO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("wayfinding_haptics_intensity", SettingsCategory.CONTROLS_AUDIO, PrefValueType.FLOAT))
        add(ExactPrefKeySpec("auto_send_dictated_chat", SettingsCategory.CONTROLS_AUDIO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_PLAY_TYPING_ANIMATION, SettingsCategory.CONTROLS_AUDIO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_SEND_LOCAL_TYPING_INDICATORS, SettingsCategory.CONTROLS_AUDIO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_SEND_IM_TYPING_INDICATORS, SettingsCategory.CONTROLS_AUDIO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_CHAT_TYPING_SOUND_ON, SettingsCategory.CONTROLS_AUDIO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("chat_bar_command_line_enabled", SettingsCategory.CONTROLS_AUDIO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_REZ_PLATFORM_SIZE_METERS, SettingsCategory.CONTROLS_AUDIO, PrefValueType.FLOAT))
        add(ExactPrefKeySpec(Prefs.KEY_CHAT_ALLOW_MU_POSE, SettingsCategory.CONTROLS_AUDIO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_CHAT_AUTO_CLOSE_OOC, SettingsCategory.CONTROLS_AUDIO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_CHAT_AUTO_SPLIT_LONG_MESSAGES, SettingsCategory.CONTROLS_AUDIO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_CHAT_AUTO_REPLACE_ENABLED, SettingsCategory.CONTROLS_AUDIO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_CHAT_AUTO_REPLACE_LISTS_XML, SettingsCategory.CONTROLS_AUDIO, PrefValueType.STRING))
        add(ExactPrefKeySpec(Prefs.KEY_CHAT_RECENT_EMOJIS, SettingsCategory.CONTROLS_AUDIO, PrefValueType.STRING))
        add(ExactPrefKeySpec("hide_self_in_mouselook", SettingsCategory.CONTROLS_AUDIO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("mouselook_self_visibility", SettingsCategory.CONTROLS_AUDIO, PrefValueType.STRING))
        add(ExactPrefKeySpec("show_huds_in_mouselook", SettingsCategory.CONTROLS_AUDIO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("handheld_gyro_enabled", SettingsCategory.CONTROLS_AUDIO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("disable_camera_constraints", SettingsCategory.CONTROLS_AUDIO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("flycam_enabled", SettingsCategory.CONTROLS_AUDIO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("flycam_speed_mps", SettingsCategory.CONTROLS_AUDIO, PrefValueType.FLOAT))
        add(ExactPrefKeySpec("flycam_feathering", SettingsCategory.CONTROLS_AUDIO, PrefValueType.FLOAT))
        add(ExactPrefKeySpec("flycam_auto_leveling", SettingsCategory.CONTROLS_AUDIO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("master_muted", SettingsCategory.CONTROLS_AUDIO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("master_volume", SettingsCategory.CONTROLS_AUDIO, PrefValueType.FLOAT))
        add(ExactPrefKeySpec("mute_when_minimized", SettingsCategory.CONTROLS_AUDIO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("sound_on", SettingsCategory.CONTROLS_AUDIO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("sound_volume", SettingsCategory.CONTROLS_AUDIO, PrefValueType.FLOAT))
        add(ExactPrefKeySpec("music_on", SettingsCategory.CONTROLS_AUDIO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("music_volume", SettingsCategory.CONTROLS_AUDIO, PrefValueType.FLOAT))
        add(ExactPrefKeySpec("media_on", SettingsCategory.CONTROLS_AUDIO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("media_volume", SettingsCategory.CONTROLS_AUDIO, PrefValueType.FLOAT))
        add(ExactPrefKeySpec("media_filter_enabled", SettingsCategory.CONTROLS_AUDIO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("ui_sounds_on", SettingsCategory.CONTROLS_AUDIO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("ui_sounds_volume", SettingsCategory.CONTROLS_AUDIO, PrefValueType.FLOAT))
        add(ExactPrefKeySpec("ui_interaction_sounds_on", SettingsCategory.CONTROLS_AUDIO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("ui_pack_audio_theme_enabled", SettingsCategory.CONTROLS_AUDIO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("ui_sounds_chat_on", SettingsCategory.CONTROLS_AUDIO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("ui_sounds_im_groups_on", SettingsCategory.CONTROLS_AUDIO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("ui_sounds_inventory_commerce_on", SettingsCategory.CONTROLS_AUDIO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("ui_sounds_world_events_on", SettingsCategory.CONTROLS_AUDIO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("damage_alert_sound_on", SettingsCategory.CONTROLS_AUDIO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("health_reduction_threshold", SettingsCategory.CONTROLS_AUDIO, PrefValueType.FLOAT))
        add(ExactPrefKeySpec("ui_sounds_camera_ui_on", SettingsCategory.CONTROLS_AUDIO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("ui_sound_muted_events", SettingsCategory.CONTROLS_AUDIO, PrefValueType.STRING))
        add(ExactPrefKeySpec("ui_sound_custom_uuids", SettingsCategory.CONTROLS_AUDIO, PrefValueType.STRING))
        add(ExactPrefKeySpec("ui_sound_money_threshold", SettingsCategory.CONTROLS_AUDIO, PrefValueType.INT))
        add(ExactPrefKeySpec("ears_at_camera", SettingsCategory.CONTROLS_AUDIO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("head_tracked_spatial_audio", SettingsCategory.CONTROLS_AUDIO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("environment_acoustics_enabled", SettingsCategory.CONTROLS_AUDIO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("audio_rolloff_factor", SettingsCategory.CONTROLS_AUDIO, PrefValueType.FLOAT))
        add(ExactPrefKeySpec("audio_underwater_rolloff_factor", SettingsCategory.CONTROLS_AUDIO, PrefValueType.FLOAT))
        add(ExactPrefKeySpec("audio_doppler_factor", SettingsCategory.CONTROLS_AUDIO, PrefValueType.FLOAT))
        add(ExactPrefKeySpec("sound_radar_mode", SettingsCategory.CONTROLS_AUDIO, PrefValueType.STRING))
        add(ExactPrefKeySpec("voice_ptt_enabled", SettingsCategory.CONTROLS_AUDIO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("voice_ptt_toggle_mode", SettingsCategory.CONTROLS_AUDIO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_VOICE_HARDWARE_PTT_BINDING, SettingsCategory.CONTROLS_AUDIO, PrefValueType.STRING))
        add(ExactPrefKeySpec("voice_live_captions_enabled", SettingsCategory.CONTROLS_AUDIO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("voice_live_captions_translation_enabled", SettingsCategory.CONTROLS_AUDIO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("voice_live_captions_spoken_language_tag", SettingsCategory.CONTROLS_AUDIO, PrefValueType.STRING))
        add(ExactPrefKeySpec("voice_live_captions_display_mode", SettingsCategory.CONTROLS_AUDIO, PrefValueType.STRING))
        add(ExactPrefKeySpec("voice_live_captions_layout_mode", SettingsCategory.CONTROLS_AUDIO, PrefValueType.STRING))
        add(ExactPrefKeySpec("voice_live_captions_vertical_offset", SettingsCategory.CONTROLS_AUDIO, PrefValueType.FLOAT))
        add(ExactPrefKeySpec("spoken_readout_enabled", SettingsCategory.CONTROLS_AUDIO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("spoken_readout_volume", SettingsCategory.CONTROLS_AUDIO, PrefValueType.FLOAT))
        add(ExactPrefKeySpec("spoken_readout_rate", SettingsCategory.CONTROLS_AUDIO, PrefValueType.FLOAT))
        add(ExactPrefKeySpec("spoken_readout_headset_only", SettingsCategory.CONTROLS_AUDIO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("spoken_readout_local_chat", SettingsCategory.CONTROLS_AUDIO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("spoken_readout_private_im", SettingsCategory.CONTROLS_AUDIO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("spoken_readout_group_chat", SettingsCategory.CONTROLS_AUDIO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("spoken_readout_radar_alerts", SettingsCategory.CONTROLS_AUDIO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("spoken_readout_script_dialogs", SettingsCategory.CONTROLS_AUDIO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_VOICE_HANDHELD_SPEAKER_DEFAULT, SettingsCategory.CONTROLS_AUDIO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("custom_music_url", SettingsCategory.CONTROLS_AUDIO, PrefValueType.STRING))
        add(ExactPrefKeySpec("voice_echo_cancellation", SettingsCategory.CONTROLS_AUDIO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("voice_automatic_gain_control", SettingsCategory.CONTROLS_AUDIO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("voice_noise_suppression_level", SettingsCategory.CONTROLS_AUDIO, PrefValueType.INT))
        add(ExactPrefKeySpec("voice_mic_gain", SettingsCategory.CONTROLS_AUDIO, PrefValueType.FLOAT))
        add(ExactPrefKeySpec("media_auto_play_enable", SettingsCategory.CONTROLS_AUDIO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("media_tentative_auto_play", SettingsCategory.CONTROLS_AUDIO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("sleep_timer_default_minutes", SettingsCategory.CONTROLS_AUDIO, PrefValueType.INT))
        add(ExactPrefKeySpec("sleep_timer_fade_seconds", SettingsCategory.CONTROLS_AUDIO, PrefValueType.INT))
        add(ExactPrefKeySpec("sleep_timer_post_fade_action", SettingsCategory.CONTROLS_AUDIO, PrefValueType.STRING))

        // ---- Grids & Navigation ----
        add(ExactPrefKeySpec("grid", SettingsCategory.GRIDS_NAVIGATION, PrefValueType.STRING))
        add(ExactPrefKeySpec("name", SettingsCategory.GRIDS_NAVIGATION, PrefValueType.STRING))
        add(ExactPrefKeySpec("remember", SettingsCategory.GRIDS_NAVIGATION, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("save_password", SettingsCategory.GRIDS_NAVIGATION, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("start", SettingsCategory.GRIDS_NAVIGATION, PrefValueType.STRING))
        add(ExactPrefKeySpec("custom_grids", SettingsCategory.GRIDS_NAVIGATION, PrefValueType.STRING))
        add(ExactPrefKeySpec("saved_account_profiles", SettingsCategory.GRIDS_NAVIGATION, PrefValueType.STRING))
        add(ExactPrefKeySpec("auto_reconnect", SettingsCategory.GRIDS_NAVIGATION, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_MAX_BANDWIDTH_KBPS, SettingsCategory.GRIDS_NAVIGATION, PrefValueType.INT))
        add(ExactPrefKeySpec(Prefs.KEY_KEEP_WIFI_ON, SettingsCategory.GRIDS_NAVIGATION, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_PREFERRED_BROWSER_BEHAVIOR, SettingsCategory.GRIDS_NAVIGATION, PrefValueType.STRING))
        add(ExactPrefKeySpec(Prefs.KEY_ANDROID_HANDOFF_ENABLED, SettingsCategory.GRIDS_NAVIGATION, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_LOCAL_HANDOFF_RELEASE_ENABLED, SettingsCategory.GRIDS_NAVIGATION, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_CELLULAR_DATA_SAVER_MODE, SettingsCategory.GRIDS_NAVIGATION, PrefValueType.STRING))
        add(ExactPrefKeySpec(Prefs.KEY_CELLULAR_DATA_SAVER_PRESET, SettingsCategory.GRIDS_NAVIGATION, PrefValueType.STRING))
        add(ExactPrefKeySpec(Prefs.KEY_CELLULAR_DATA_BUDGET_MB, SettingsCategory.GRIDS_NAVIGATION, PrefValueType.INT))
        add(ExactPrefKeySpec(Prefs.KEY_CELLULAR_HOURLY_DATA_BUDGET_MB, SettingsCategory.GRIDS_NAVIGATION, PrefValueType.INT))
        add(ExactPrefKeySpec(Prefs.KEY_CELLULAR_THERMAL_COORDINATION_ENABLED, SettingsCategory.GRIDS_NAVIGATION, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(ProxyPrefs.KEY_PROXY_HTTP_ENABLED, SettingsCategory.GRIDS_NAVIGATION, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(ProxyPrefs.KEY_PROXY_HTTP_HOST, SettingsCategory.GRIDS_NAVIGATION, PrefValueType.STRING))
        add(ExactPrefKeySpec(ProxyPrefs.KEY_PROXY_HTTP_PORT, SettingsCategory.GRIDS_NAVIGATION, PrefValueType.INT))
        add(ExactPrefKeySpec(ProxyPrefs.KEY_PROXY_SOCKS5_ENABLED, SettingsCategory.GRIDS_NAVIGATION, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(ProxyPrefs.KEY_PROXY_SOCKS5_HOST, SettingsCategory.GRIDS_NAVIGATION, PrefValueType.STRING))
        add(ExactPrefKeySpec(ProxyPrefs.KEY_PROXY_SOCKS5_PORT, SettingsCategory.GRIDS_NAVIGATION, PrefValueType.INT))
        add(ExactPrefKeySpec(ProxyPrefs.KEY_PROXY_SOCKS5_AUTH_MODE, SettingsCategory.GRIDS_NAVIGATION, PrefValueType.STRING))
        add(ExactPrefKeySpec(ProxyPrefs.KEY_PROXY_SOCKS5_USERNAME, SettingsCategory.GRIDS_NAVIGATION, PrefValueType.STRING))
        add(ExactPrefKeySpec(ProxyPrefs.KEY_PROXY_OTHER_HTTP_MODE, SettingsCategory.GRIDS_NAVIGATION, PrefValueType.STRING))
        add(ExactPrefKeySpec("local_grid_enabled", SettingsCategory.GRIDS_NAVIGATION, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("local_grid_shareable", SettingsCategory.GRIDS_NAVIGATION, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_ACCOUNT_MATURITY_RATING, SettingsCategory.GRIDS_NAVIGATION, PrefValueType.STRING))
        add(ExactPrefKeySpec(Prefs.KEY_WORLD_MAP_SHOW_PEOPLE, SettingsCategory.GRIDS_NAVIGATION, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_WORLD_MAP_SHOW_INFOHUBS, SettingsCategory.GRIDS_NAVIGATION, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_WORLD_MAP_SHOW_LAND_FOR_SALE, SettingsCategory.GRIDS_NAVIGATION, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_WORLD_MAP_SHOW_GENERAL_EVENTS, SettingsCategory.GRIDS_NAVIGATION, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_WORLD_MAP_SHOW_MODERATE_EVENTS, SettingsCategory.GRIDS_NAVIGATION, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_WORLD_MAP_SHOW_ADULT_EVENTS, SettingsCategory.GRIDS_NAVIGATION, PrefValueType.BOOLEAN))

        // ---- Social & AO ----
        add(ExactPrefKeySpec("contacts", SettingsCategory.SOCIAL_AO, PrefValueType.STRING))
        add(ExactPrefKeySpec("chat_logs_enabled", SettingsCategory.SOCIAL_AO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_SERVER_DM_HISTORY_SYNC_ENABLED, SettingsCategory.SOCIAL_AO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("chat_translation_target_lang", SettingsCategory.SOCIAL_AO, PrefValueType.STRING))
        add(ExactPrefKeySpec("chat_translation_local_auto", SettingsCategory.SOCIAL_AO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("chat_translation_auto_threads", SettingsCategory.SOCIAL_AO, PrefValueType.STRING))
        add(ExactPrefKeySpec("chat_translation_wifi_only", SettingsCategory.SOCIAL_AO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_CHAT_AI_DIGEST_ENABLED, SettingsCategory.SOCIAL_AO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_CHAT_AI_SMART_REPLY_ENABLED, SettingsCategory.SOCIAL_AO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_CHAT_AI_SMART_REPLY_AUTO_SEND, SettingsCategory.SOCIAL_AO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_CHAT_AI_DIGEST_UNREAD_THRESHOLD, SettingsCategory.SOCIAL_AO, PrefValueType.INT))
        add(ExactPrefKeySpec(Prefs.KEY_CHAT_AI_WIFI_ONLY, SettingsCategory.SOCIAL_AO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_NOTIFY_PRIVATE_IM, SettingsCategory.SOCIAL_AO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("notify_vip_friend_im", SettingsCategory.SOCIAL_AO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_NOTIFY_GROUP_CHAT, SettingsCategory.SOCIAL_AO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_NOTIFY_LOCAL_CHAT, SettingsCategory.SOCIAL_AO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_SCRIPT_DEBUG_MIRROR_LOCAL_CHAT, SettingsCategory.SOCIAL_AO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_SCRIPT_DEBUG_MIRROR_OBJECT_CHAT, SettingsCategory.SOCIAL_AO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_SCRIPT_DEBUG_CLEAR_ON_CLOSE, SettingsCategory.SOCIAL_AO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_SCRIPT_DEBUG_LSL_MACROS, SettingsCategory.SOCIAL_AO, PrefValueType.STRING))
        add(ExactPrefKeySpec(Prefs.KEY_NOTIFY_INVENTORY_OFFERS, SettingsCategory.SOCIAL_AO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_NOTIFY_LINDEN_SALES, SettingsCategory.SOCIAL_AO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_LINDEN_SALES_MIN_THRESHOLD, SettingsCategory.SOCIAL_AO, PrefValueType.INT))
        add(ExactPrefKeySpec(Prefs.KEY_ANTI_SPAM_ENABLED, SettingsCategory.SOCIAL_AO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_ANTI_SPAM_EVENT_THRESHOLD, SettingsCategory.SOCIAL_AO, PrefValueType.INT))
        add(ExactPrefKeySpec(Prefs.KEY_ANTI_SPAM_WINDOW_SECONDS, SettingsCategory.SOCIAL_AO, PrefValueType.INT))
        add(ExactPrefKeySpec(Prefs.KEY_ANTI_SPAM_NEWLINE_CAP, SettingsCategory.SOCIAL_AO, PrefValueType.INT))
        add(ExactPrefKeySpec(Prefs.KEY_ANTI_SPAM_INCLUDE_OWN_OBJECTS, SettingsCategory.SOCIAL_AO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_NOTIFY_WORLD_ALERTS, SettingsCategory.SOCIAL_AO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_NOTIFY_RADAR_ALERTS, SettingsCategory.SOCIAL_AO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_NOTIFY_MCP_APPROVALS, SettingsCategory.SOCIAL_AO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_NOTIFY_EVENT_REMINDERS, SettingsCategory.SOCIAL_AO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_NOTIFY_SCHEDULED_GROUP_NOTICES, SettingsCategory.SOCIAL_AO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_NOTIFY_INCOMING_VOICE_CALLS, SettingsCategory.SOCIAL_AO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_NOTIFY_MISSED_VOICE_CALLS, SettingsCategory.SOCIAL_AO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_NOTIFY_APP_UPDATES, SettingsCategory.SOCIAL_AO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_RADAR_ALERT_CHAT_RANGE, SettingsCategory.SOCIAL_AO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_RADAR_ALERT_DRAW_DISTANCE, SettingsCategory.SOCIAL_AO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_RADAR_ALERT_REGION, SettingsCategory.SOCIAL_AO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_RADAR_ALERT_LOCAL_CHAT, SettingsCategory.SOCIAL_AO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_RADAR_ALERT_TOAST, SettingsCategory.SOCIAL_AO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_RADAR_ALERT_SOUND, SettingsCategory.SOCIAL_AO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_RADAR_ALERT_YOUNG_AVATAR_ENABLED, SettingsCategory.SOCIAL_AO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_RADAR_ALERT_YOUNG_AVATAR_MAX_DAYS, SettingsCategory.SOCIAL_AO, PrefValueType.INT))
        add(ExactPrefKeySpec(Prefs.KEY_FRIEND_PRESENCE_TOAST, SettingsCategory.SOCIAL_AO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_FRIEND_PRESENCE_LOCAL_CHAT, SettingsCategory.SOCIAL_AO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_FRIEND_PRESENCE_SOUND, SettingsCategory.SOCIAL_AO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_FRIEND_PRESENCE_HISTORY_ENABLED, SettingsCategory.SOCIAL_AO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_IGNORED_SIMULATOR_ALERTS, SettingsCategory.SOCIAL_AO, PrefValueType.STRING))
        add(ExactPrefKeySpec(Prefs.KEY_KEYWORD_ALERTS_ENABLED, SettingsCategory.SOCIAL_AO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_KEYWORD_ALERTS_LIST, SettingsCategory.SOCIAL_AO, PrefValueType.STRING))
        add(ExactPrefKeySpec(Prefs.KEY_KEYWORD_ALERTS_NEGATIVE_LIST, SettingsCategory.SOCIAL_AO, PrefValueType.STRING))
        add(ExactPrefKeySpec(Prefs.KEY_KEYWORD_ALERTS_INCLUDE_AVATAR_NAME, SettingsCategory.SOCIAL_AO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_KEYWORD_ALERTS_WHOLE_WORDS, SettingsCategory.SOCIAL_AO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_KEYWORD_ALERTS_WATCH_LOCAL, SettingsCategory.SOCIAL_AO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_KEYWORD_ALERTS_WATCH_PRIVATE_IM, SettingsCategory.SOCIAL_AO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_KEYWORD_ALERTS_WATCH_GROUP, SettingsCategory.SOCIAL_AO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_KEYWORD_ALERTS_HIGHLIGHT_STYLE, SettingsCategory.SOCIAL_AO, PrefValueType.STRING))
        add(ExactPrefKeySpec("presence_away_message", SettingsCategory.SOCIAL_AO, PrefValueType.STRING))
        add(ExactPrefKeySpec("presence_busy_message", SettingsCategory.SOCIAL_AO, PrefValueType.STRING))
        add(ExactPrefKeySpec(Prefs.KEY_POSE_STAND_AUTO_STAND, SettingsCategory.SOCIAL_AO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec(Prefs.KEY_POSE_STAND_SELECTED_STANCE, SettingsCategory.SOCIAL_AO, PrefValueType.STRING))
        add(ExactPrefKeySpec("presence_busy_auto_decline_tp", SettingsCategory.SOCIAL_AO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("presence_auto_accept_friend_tp", SettingsCategory.SOCIAL_AO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("presence_busy_exempt_friends_tp_decline", SettingsCategory.SOCIAL_AO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("presence_busy_auto_decline_inventory", SettingsCategory.SOCIAL_AO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("presence_auto_away_timeout_seconds", SettingsCategory.SOCIAL_AO, PrefValueType.INT))
        add(ExactPrefKeySpec("presence_auto_away_on_background", SettingsCategory.SOCIAL_AO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("presence_sync_android_dnd_to_busy", SettingsCategory.SOCIAL_AO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("presence_vip_friends_skip_auto_reply", SettingsCategory.SOCIAL_AO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("presence_auto_response_enabled", SettingsCategory.SOCIAL_AO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("presence_auto_response_message", SettingsCategory.SOCIAL_AO, PrefValueType.STRING))
        add(ExactPrefKeySpec("presence_auto_response_non_friends_enabled", SettingsCategory.SOCIAL_AO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("presence_auto_response_non_friends_message", SettingsCategory.SOCIAL_AO, PrefValueType.STRING))
        add(ExactPrefKeySpec("presence_auto_response_muted_enabled", SettingsCategory.SOCIAL_AO, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("presence_auto_response_muted_message", SettingsCategory.SOCIAL_AO, PrefValueType.STRING))
        add(ExactPrefKeySpec(Prefs.KEY_AUTOMATION_CUSTOM_ROUTINES, SettingsCategory.SOCIAL_AO, PrefValueType.STRING))
        add(ExactPrefKeySpec(Prefs.KEY_AUTOMATION_RULES, SettingsCategory.SOCIAL_AO, PrefValueType.STRING))

        // ---- Advanced & Storage ----
        add(ExactPrefKeySpec("cache_total_limit_mb", SettingsCategory.ADVANCED_STORAGE, PrefValueType.INT))
        add(ExactPrefKeySpec("cache_location_external", SettingsCategory.ADVANCED_STORAGE, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("cache_auto_purge_enabled", SettingsCategory.ADVANCED_STORAGE, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("cache_min_free_disk_mb", SettingsCategory.ADVANCED_STORAGE, PrefValueType.INT))
        for (bucket in CacheBucket.entries) {
            add(ExactPrefKeySpec("cache_bucket_${bucket.dirName}", SettingsCategory.ADVANCED_STORAGE, PrefValueType.BOOLEAN))
        }
        add(ExactPrefKeySpec("developer_mode_enabled", SettingsCategory.ADVANCED_STORAGE, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("keypad_mode_override", SettingsCategory.ADVANCED_STORAGE, PrefValueType.STRING))
        add(ExactPrefKeySpec("keypad_mode_override_enabled", SettingsCategory.ADVANCED_STORAGE, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("performance_monitor_enabled", SettingsCategory.ADVANCED_STORAGE, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("bug_auto_capture", SettingsCategory.ADVANCED_STORAGE, PrefValueType.BOOLEAN))
        add(ExactPrefKeySpec("bug_auto_save_downloads", SettingsCategory.ADVANCED_STORAGE, PrefValueType.BOOLEAN))
    }

    /** Allowlisted dynamic prefixes for per-grid, per-account, or per-avatar preference keys. */
    val PREFIX_KEYS: List<PrefixPrefKeySpec> = listOf(
        PrefixPrefKeySpec("avatar_overrides_v2_", SettingsCategory.GRAPHICS_PHOTOTOOLS, PrefValueType.STRING, PrefKeyScope.GRID),
        PrefixPrefKeySpec(Prefs.KEY_MULTI_HUD_STATE_PREFIX, SettingsCategory.CONTROLS_AUDIO, PrefValueType.STRING, PrefKeyScope.GRID_FIXED_SUFFIX),
        PrefixPrefKeySpec(Prefs.KEY_HUD_TAP_MACROS_PREFIX, SettingsCategory.CONTROLS_AUDIO, PrefValueType.STRING, PrefKeyScope.GRID_FIXED_SUFFIX),
        PrefixPrefKeySpec(Prefs.KEY_MEDIA_FILTER_V1_PREFIX, SettingsCategory.CONTROLS_AUDIO, PrefValueType.STRING, PrefKeyScope.ACCOUNT),
        PrefixPrefKeySpec(Prefs.KEY_UI_SOUND_CUSTOM_UUIDS_V2_PREFIX, SettingsCategory.CONTROLS_AUDIO, PrefValueType.STRING, PrefKeyScope.GRID),
        PrefixPrefKeySpec(Prefs.KEY_CHAT_AUTO_REPLACE_ENABLED_V1_PREFIX, SettingsCategory.CONTROLS_AUDIO, PrefValueType.BOOLEAN, PrefKeyScope.ACCOUNT),
        PrefixPrefKeySpec(Prefs.KEY_CHAT_AUTO_REPLACE_LISTS_XML_V1_PREFIX, SettingsCategory.CONTROLS_AUDIO, PrefValueType.STRING, PrefKeyScope.ACCOUNT),
        PrefixPrefKeySpec("recent_teleports_", SettingsCategory.GRIDS_NAVIGATION, PrefValueType.STRING, PrefKeyScope.GRID),
        PrefixPrefKeySpec(Prefs.KEY_FAVORITES_ORDER_V1_PREFIX, SettingsCategory.GRIDS_NAVIGATION, PrefValueType.STRING, PrefKeyScope.ACCOUNT),
        PrefixPrefKeySpec(Prefs.KEY_ACCOUNT_MATURITY_RATING_V2_PREFIX, SettingsCategory.GRIDS_NAVIGATION, PrefValueType.STRING, PrefKeyScope.GRID),
        PrefixPrefKeySpec(Prefs.KEY_PARCEL_VENUE_PROFILES_V1_PREFIX, SettingsCategory.GRIDS_NAVIGATION, PrefValueType.STRING, PrefKeyScope.GRID),
        PrefixPrefKeySpec(Prefs.KEY_CONTACTS_V2_PREFIX, SettingsCategory.SOCIAL_AO, PrefValueType.STRING, PrefKeyScope.GRID),
        PrefixPrefKeySpec(Prefs.KEY_CHAT_TRANSLATION_AUTO_THREADS_V2_PREFIX, SettingsCategory.SOCIAL_AO, PrefValueType.STRING, PrefKeyScope.GRID),
        PrefixPrefKeySpec(Prefs.KEY_CHAT_AI_OPTOUT_THREADS_V1_PREFIX, SettingsCategory.SOCIAL_AO, PrefValueType.STRING, PrefKeyScope.GRID),
        PrefixPrefKeySpec(Prefs.KEY_GROUP_CHAT_MUTE_RULES_PREFIX, SettingsCategory.SOCIAL_AO, PrefValueType.STRING, PrefKeyScope.GRID),
        PrefixPrefKeySpec(Prefs.KEY_GROUP_NOTIFICATION_RULES_V2_PREFIX, SettingsCategory.SOCIAL_AO, PrefValueType.STRING, PrefKeyScope.GRID),
        PrefixPrefKeySpec(Prefs.KEY_AUTOMATION_CUSTOM_ROUTINES_V2_PREFIX, SettingsCategory.SOCIAL_AO, PrefValueType.STRING, PrefKeyScope.GRID),
        PrefixPrefKeySpec(Prefs.KEY_AUTOMATION_RULES_V2_PREFIX, SettingsCategory.SOCIAL_AO, PrefValueType.STRING, PrefKeyScope.GRID),
        PrefixPrefKeySpec("ao_profile_", SettingsCategory.SOCIAL_AO, PrefValueType.STRING, PrefKeyScope.ACCOUNT),
        PrefixPrefKeySpec("asset_blacklist_v1_", SettingsCategory.SOCIAL_AO, PrefValueType.STRING, PrefKeyScope.ACCOUNT),
        PrefixPrefKeySpec(Prefs.KEY_OUTFIT_PINNED_PREFIX, SettingsCategory.SOCIAL_AO, PrefValueType.STRING, PrefKeyScope.ACCOUNT),
        PrefixPrefKeySpec(Prefs.KEY_PROTECTED_FOLDERS_V1_PREFIX, SettingsCategory.SOCIAL_AO, PrefValueType.STRING, PrefKeyScope.ACCOUNT),
        PrefixPrefKeySpec(Prefs.KEY_CONTACT_SETS_V1_PREFIX, SettingsCategory.SOCIAL_AO, PrefValueType.STRING, PrefKeyScope.ACCOUNT),
        PrefixPrefKeySpec(Prefs.KEY_VIP_FRIENDS_V1_PREFIX, SettingsCategory.SOCIAL_AO, PrefValueType.STRING, PrefKeyScope.ACCOUNT),
        PrefixPrefKeySpec(Prefs.KEY_RECENT_PEOPLE_V1_PREFIX, SettingsCategory.SOCIAL_AO, PrefValueType.STRING, PrefKeyScope.ACCOUNT),
        PrefixPrefKeySpec(Prefs.KEY_ROLEPLAY_PERSONAS_PREFIX, SettingsCategory.SOCIAL_AO, PrefValueType.STRING, PrefKeyScope.GRID_FIXED_SUFFIX),
        PrefixPrefKeySpec(Prefs.KEY_KEYWORD_ALERTS_ENABLED_V1_PREFIX, SettingsCategory.SOCIAL_AO, PrefValueType.BOOLEAN, PrefKeyScope.ACCOUNT),
        PrefixPrefKeySpec(Prefs.KEY_KEYWORD_ALERTS_LIST_V1_PREFIX, SettingsCategory.SOCIAL_AO, PrefValueType.STRING, PrefKeyScope.ACCOUNT),
        PrefixPrefKeySpec(Prefs.KEY_KEYWORD_ALERTS_NEGATIVE_LIST_V1_PREFIX, SettingsCategory.SOCIAL_AO, PrefValueType.STRING, PrefKeyScope.ACCOUNT),
        PrefixPrefKeySpec(Prefs.KEY_KEYWORD_ALERTS_INCLUDE_AVATAR_NAME_V1_PREFIX, SettingsCategory.SOCIAL_AO, PrefValueType.BOOLEAN, PrefKeyScope.ACCOUNT),
        PrefixPrefKeySpec(Prefs.KEY_KEYWORD_ALERTS_WHOLE_WORDS_V1_PREFIX, SettingsCategory.SOCIAL_AO, PrefValueType.BOOLEAN, PrefKeyScope.ACCOUNT),
        PrefixPrefKeySpec(Prefs.KEY_KEYWORD_ALERTS_WATCH_LOCAL_V1_PREFIX, SettingsCategory.SOCIAL_AO, PrefValueType.BOOLEAN, PrefKeyScope.ACCOUNT),
        PrefixPrefKeySpec(Prefs.KEY_KEYWORD_ALERTS_WATCH_PRIVATE_IM_V1_PREFIX, SettingsCategory.SOCIAL_AO, PrefValueType.BOOLEAN, PrefKeyScope.ACCOUNT),
        PrefixPrefKeySpec(Prefs.KEY_KEYWORD_ALERTS_WATCH_GROUP_V1_PREFIX, SettingsCategory.SOCIAL_AO, PrefValueType.BOOLEAN, PrefKeyScope.ACCOUNT),
        PrefixPrefKeySpec(Prefs.KEY_KEYWORD_ALERTS_HIGHLIGHT_STYLE_V1_PREFIX, SettingsCategory.SOCIAL_AO, PrefValueType.STRING, PrefKeyScope.ACCOUNT),
        PrefixPrefKeySpec(Prefs.KEY_PRESENCE_AWAY_MESSAGE_V1_PREFIX, SettingsCategory.SOCIAL_AO, PrefValueType.STRING, PrefKeyScope.ACCOUNT),
        PrefixPrefKeySpec(Prefs.KEY_PRESENCE_BUSY_MESSAGE_V1_PREFIX, SettingsCategory.SOCIAL_AO, PrefValueType.STRING, PrefKeyScope.ACCOUNT),
        PrefixPrefKeySpec(Prefs.KEY_PRESENCE_BUSY_AUTO_DECLINE_TP_V1_PREFIX, SettingsCategory.SOCIAL_AO, PrefValueType.BOOLEAN, PrefKeyScope.ACCOUNT),
        PrefixPrefKeySpec(Prefs.KEY_PRESENCE_AUTO_ACCEPT_FRIEND_TP_V1_PREFIX, SettingsCategory.SOCIAL_AO, PrefValueType.BOOLEAN, PrefKeyScope.ACCOUNT),
        PrefixPrefKeySpec(Prefs.KEY_PRESENCE_BUSY_EXEMPT_FRIENDS_TP_DECLINE_V1_PREFIX, SettingsCategory.SOCIAL_AO, PrefValueType.BOOLEAN, PrefKeyScope.ACCOUNT),
        PrefixPrefKeySpec(Prefs.KEY_PRESENCE_BUSY_AUTO_DECLINE_INVENTORY_V1_PREFIX, SettingsCategory.SOCIAL_AO, PrefValueType.BOOLEAN, PrefKeyScope.ACCOUNT),
        PrefixPrefKeySpec(Prefs.KEY_PRESENCE_AUTO_AWAY_TIMEOUT_SECONDS_V1_PREFIX, SettingsCategory.SOCIAL_AO, PrefValueType.INT, PrefKeyScope.ACCOUNT),
        PrefixPrefKeySpec(Prefs.KEY_PRESENCE_AUTO_AWAY_ON_BACKGROUND_V1_PREFIX, SettingsCategory.SOCIAL_AO, PrefValueType.BOOLEAN, PrefKeyScope.ACCOUNT),
        PrefixPrefKeySpec(Prefs.KEY_PRESENCE_SYNC_ANDROID_DND_TO_BUSY_V1_PREFIX, SettingsCategory.SOCIAL_AO, PrefValueType.BOOLEAN, PrefKeyScope.ACCOUNT),
        PrefixPrefKeySpec(Prefs.KEY_PRESENCE_VIP_FRIENDS_SKIP_AUTO_REPLY_V1_PREFIX, SettingsCategory.SOCIAL_AO, PrefValueType.BOOLEAN, PrefKeyScope.ACCOUNT),
        PrefixPrefKeySpec(Prefs.KEY_PRESENCE_AUTO_RESPONSE_ENABLED_V1_PREFIX, SettingsCategory.SOCIAL_AO, PrefValueType.BOOLEAN, PrefKeyScope.ACCOUNT),
        PrefixPrefKeySpec(Prefs.KEY_PRESENCE_AUTO_RESPONSE_MESSAGE_V1_PREFIX, SettingsCategory.SOCIAL_AO, PrefValueType.STRING, PrefKeyScope.ACCOUNT),
        PrefixPrefKeySpec(Prefs.KEY_PRESENCE_AUTO_RESPONSE_NON_FRIENDS_ENABLED_V1_PREFIX, SettingsCategory.SOCIAL_AO, PrefValueType.BOOLEAN, PrefKeyScope.ACCOUNT),
        PrefixPrefKeySpec(Prefs.KEY_PRESENCE_AUTO_RESPONSE_NON_FRIENDS_MESSAGE_V1_PREFIX, SettingsCategory.SOCIAL_AO, PrefValueType.STRING, PrefKeyScope.ACCOUNT),
        PrefixPrefKeySpec(Prefs.KEY_PRESENCE_AUTO_RESPONSE_MUTED_ENABLED_V1_PREFIX, SettingsCategory.SOCIAL_AO, PrefValueType.BOOLEAN, PrefKeyScope.ACCOUNT),
        PrefixPrefKeySpec(Prefs.KEY_PRESENCE_AUTO_RESPONSE_MUTED_MESSAGE_V1_PREFIX, SettingsCategory.SOCIAL_AO, PrefValueType.STRING, PrefKeyScope.ACCOUNT),
        PrefixPrefKeySpec("avatar_hover_z_", SettingsCategory.SOCIAL_AO, PrefValueType.FLOAT, PrefKeyScope.GRID_FIXED_SUFFIX),
        PrefixPrefKeySpec(Prefs.KEY_NOTIFY_TONE_PREFIX, SettingsCategory.SOCIAL_AO, PrefValueType.STRING, PrefKeyScope.UNSCOPED),
    )

    /** All registered dynamic prefixes (allowlisted + excluded) grouped by [PrefKeyScope]. */
    val SCOPED_PREFIXES_BY_SCOPE: Map<PrefKeyScope, Set<String>> by lazy {
        val byScope = LinkedHashMap<PrefKeyScope, LinkedHashSet<String>>()
        for (scope in PrefKeyScope.entries) {
            byScope[scope] = LinkedHashSet()
        }
        for (spec in PREFIX_KEYS) {
            val _ = byScope.getValue(spec.scope).add(spec.prefix)
        }
        for (spec in EXCLUDED_PREFIX_SPECS) {
            val _ = byScope.getValue(spec.scope).add(spec.prefix)
        }
        byScope
    }

    /** Dynamic prefixes keyed by `<prefix><gridScope>`. */
    val GRID_SCOPED_PREFIXES: Set<String>
        get() = SCOPED_PREFIXES_BY_SCOPE.getValue(PrefKeyScope.GRID)

    /** Dynamic prefixes keyed by `<prefix><gridScope>_<fixedSuffix>`. */
    val GRID_FIXED_SUFFIX_PREFIXES: Set<String>
        get() = SCOPED_PREFIXES_BY_SCOPE.getValue(PrefKeyScope.GRID_FIXED_SUFFIX)

    /** Dynamic prefixes keyed by `<prefix><accountScope>`. */
    val ACCOUNT_SCOPED_PREFIXES: Set<String>
        get() = SCOPED_PREFIXES_BY_SCOPE.getValue(PrefKeyScope.ACCOUNT)

    private val exactByKey: Map<String, ExactPrefKeySpec> = EXACT_KEYS.associateBy { it.key }

    /** Returns true if [key] is explicitly forbidden from export, import, or reset. */
    fun isExcludedKey(key: String): Boolean {
        if (key.isBlank()) return true
        if (key in EXCLUDED_EXACT_KEYS) return true
        return EXCLUDED_PREFIXES.any { prefix -> key.startsWith(prefix) }
    }

    /**
     * Resolves [key] against the explicit allowlist. Returns `null` if [key] is excluded or
     * unknown, enforcing fail-closed secret and device isolation.
     */
    fun resolve(key: String): ResolvedPrefKey? {
        if (isExcludedKey(key)) return null
        exactByKey[key]?.let { spec ->
            return ResolvedPrefKey(key = key, category = spec.category, valueType = spec.valueType)
        }
        for (spec in PREFIX_KEYS) {
            if (key.startsWith(spec.prefix) && key.length > spec.prefix.length) {
                return ResolvedPrefKey(key = key, category = spec.category, valueType = spec.valueType)
            }
        }
        return null
    }

    /** All fixed keys belonging to [category]. */
    fun exactKeysFor(category: SettingsCategory): Set<String> = EXACT_KEYS.filter { it.category == category }.mapTo(LinkedHashSet()) { it.key }
}

var Prefs.voiceLiveCaptionsTranslationEnabled: Boolean
    get() = sp.getBoolean("voice_live_captions_translation_enabled", false)
    set(v) = sp.edit { putBoolean("voice_live_captions_translation_enabled", v) }

var Prefs.voiceLiveCaptionsSpokenLanguageTag: String?
    get() = sp.getString("voice_live_captions_spoken_language_tag", null)?.trim()?.takeIf { it.isNotEmpty() }
    set(v) = sp.edit {
        val normalized = v?.trim()?.takeIf { it.isNotEmpty() }
        if (normalized == null) {
            remove("voice_live_captions_spoken_language_tag")
        } else {
            putString("voice_live_captions_spoken_language_tag", normalized)
        }
    }

var Prefs.voiceLiveCaptionsDisplayMode: VoiceCaptionDisplayMode
    get() {
        val raw = sp.getString("voice_live_captions_display_mode", null)
        return VoiceCaptionDisplayMode.entries.firstOrNull { it.name == raw }
            ?: VoiceCaptionDisplayMode.BILINGUAL
    }
    set(v) = sp.edit { putString("voice_live_captions_display_mode", v.name) }

var Prefs.voiceLiveCaptionsLayoutMode: VoiceCaptionLayoutMode
    get() {
        val raw = sp.getString("voice_live_captions_layout_mode", null)
        return VoiceCaptionLayoutMode.entries.firstOrNull { it.name == raw }
            ?: VoiceCaptionLayoutMode.BOTH
    }
    set(v) = sp.edit { putString("voice_live_captions_layout_mode", v.name) }

var Prefs.voiceLiveCaptionsVerticalOffset: Float
    get() {
        val raw = try {
            sp.getFloat("voice_live_captions_vertical_offset", 0f)
        } catch (_: ClassCastException) {
            0f
        }
        return if (raw.isFinite() && raw in -1f..1f) raw else 0f
    }
    set(v) = sp.edit {
        val sanitized = if (v.isFinite() && v in -1f..1f) v else 0f
        putFloat("voice_live_captions_vertical_offset", sanitized)
    }

fun Prefs.loadBuildGridSettings(): BuildGridSettings = BuildGridSettings(
    frame = BuildCoordinateFrame.fromKey(sp.getString(Prefs.KEY_BUILD_GRID_FRAME, BuildCoordinateFrame.WORLD.name)),
    snapEnabled = sp.getBoolean(Prefs.KEY_BUILD_GRID_SNAP_ENABLED, false),
    gridUnitMeters = sp.getFloat(Prefs.KEY_BUILD_GRID_UNIT_METERS, BuildGridSettings.DEFAULT_GRID_UNIT_METERS),
    snapToSubUnits = sp.getBoolean(Prefs.KEY_BUILD_GRID_SNAP_SUB_UNITS, false),
    rotationStepDegrees = sp.getFloat(Prefs.KEY_BUILD_GRID_ROTATION_STEP_DEG, BuildGridSettings.DEFAULT_ROTATION_STEP_DEGREES),
    decimalPrecision = sp.getInt(Prefs.KEY_BUILD_GRID_DECIMAL_PRECISION, BuildGridSettings.DEFAULT_DECIMAL_PRECISION),
    stretchBothSides = sp.getBoolean(Prefs.KEY_BUILD_STRETCH_BOTH_SIDES, true),
    stretchTextures = sp.getBoolean(Prefs.KEY_BUILD_STRETCH_TEXTURES, false),
    selectOwnedOnly = sp.getBoolean(Prefs.KEY_BUILD_SELECT_OWNED_ONLY, false),
    selectMovableOnly = sp.getBoolean(Prefs.KEY_BUILD_SELECT_MOVABLE_ONLY, false),
    selectBySurrounding = sp.getBoolean(Prefs.KEY_BUILD_SELECT_BY_SURROUNDING, false),
    limitSelectDistance = sp.getBoolean(Prefs.KEY_BUILD_LIMIT_SELECT_DISTANCE, true),
    maxSelectDistanceMeters = sp.getFloat(
        Prefs.KEY_BUILD_MAX_SELECT_DISTANCE_METERS,
        BuildGridSettings.DEFAULT_MAX_SELECT_DISTANCE_METERS,
    ),
    showLightRadius = sp.getBoolean(Prefs.KEY_BUILD_SHOW_LIGHT_RADIUS, false),
    showSoundRadius = sp.getBoolean(Prefs.KEY_BUILD_SHOW_SOUND_RADIUS, false),
    showHiddenSelection = sp.getBoolean(Prefs.KEY_BUILD_SHOW_HIDDEN_SELECTION, false),
    editAxisAtRoot = sp.getBoolean(Prefs.KEY_BUILD_EDIT_AXIS_AT_ROOT, false),
).sanitized()

fun Prefs.saveBuildGridSettings(settings: BuildGridSettings) {
    val clean = settings.sanitized()
    sp.edit {
        putString(Prefs.KEY_BUILD_GRID_FRAME, clean.frame.name)
        putBoolean(Prefs.KEY_BUILD_GRID_SNAP_ENABLED, clean.snapEnabled)
        putFloat(Prefs.KEY_BUILD_GRID_UNIT_METERS, clean.gridUnitMeters)
        putBoolean(Prefs.KEY_BUILD_GRID_SNAP_SUB_UNITS, clean.snapToSubUnits)
        putFloat(Prefs.KEY_BUILD_GRID_ROTATION_STEP_DEG, clean.rotationStepDegrees)
        putInt(Prefs.KEY_BUILD_GRID_DECIMAL_PRECISION, clean.decimalPrecision)
        putBoolean(Prefs.KEY_BUILD_STRETCH_BOTH_SIDES, clean.stretchBothSides)
        putBoolean(Prefs.KEY_BUILD_STRETCH_TEXTURES, clean.stretchTextures)
        putBoolean(Prefs.KEY_BUILD_SELECT_OWNED_ONLY, clean.selectOwnedOnly)
        putBoolean(Prefs.KEY_BUILD_SELECT_MOVABLE_ONLY, clean.selectMovableOnly)
        putBoolean(Prefs.KEY_BUILD_SELECT_BY_SURROUNDING, clean.selectBySurrounding)
        putBoolean(Prefs.KEY_BUILD_LIMIT_SELECT_DISTANCE, clean.limitSelectDistance)
        putFloat(Prefs.KEY_BUILD_MAX_SELECT_DISTANCE_METERS, clean.maxSelectDistanceMeters)
        putBoolean(Prefs.KEY_BUILD_SHOW_LIGHT_RADIUS, clean.showLightRadius)
        putBoolean(Prefs.KEY_BUILD_SHOW_SOUND_RADIUS, clean.showSoundRadius)
        putBoolean(Prefs.KEY_BUILD_SHOW_HIDDEN_SELECTION, clean.showHiddenSelection)
        putBoolean(Prefs.KEY_BUILD_EDIT_AXIS_AT_ROOT, clean.editAxisAtRoot)
    }
}

fun Prefs.loadDefaultCreationPermissions(): DefaultCreationPermissions = DefaultCreationPermissions(
    objects = CategoryDefaultPermissions.decode(sp.getString(Prefs.KEY_DEFAULT_CREATION_PERMS_OBJECTS, null)),
    uploads = CategoryDefaultPermissions.decode(sp.getString(Prefs.KEY_DEFAULT_CREATION_PERMS_UPLOADS, null)),
    scripts = CategoryDefaultPermissions.decode(sp.getString(Prefs.KEY_DEFAULT_CREATION_PERMS_SCRIPTS, null)),
    notecards = CategoryDefaultPermissions.decode(sp.getString(Prefs.KEY_DEFAULT_CREATION_PERMS_NOTECARDS, null)),
    gestures = CategoryDefaultPermissions.decode(sp.getString(Prefs.KEY_DEFAULT_CREATION_PERMS_GESTURES, null)),
    wearables = CategoryDefaultPermissions.decode(sp.getString(Prefs.KEY_DEFAULT_CREATION_PERMS_WEARABLES, null)),
).sanitized()

fun Prefs.saveDefaultCreationPermissions(permissions: DefaultCreationPermissions) {
    val clean = permissions.sanitized()
    sp.edit {
        putString(Prefs.KEY_DEFAULT_CREATION_PERMS_OBJECTS, clean.objects.encode())
        putString(Prefs.KEY_DEFAULT_CREATION_PERMS_UPLOADS, clean.uploads.encode())
        putString(Prefs.KEY_DEFAULT_CREATION_PERMS_SCRIPTS, clean.scripts.encode())
        putString(Prefs.KEY_DEFAULT_CREATION_PERMS_NOTECARDS, clean.notecards.encode())
        putString(Prefs.KEY_DEFAULT_CREATION_PERMS_GESTURES, clean.gestures.encode())
        putString(Prefs.KEY_DEFAULT_CREATION_PERMS_WEARABLES, clean.wearables.encode())
    }
}

fun Prefs.loadLslPreprocessorConfig(): LslPreprocessorConfig = LslPreprocessorConfig(
    enabled = sp.getBoolean(Prefs.KEY_LSL_PREPROCESSOR_ENABLED, false),
    optimizerEnabled = sp.getBoolean(Prefs.KEY_LSL_PREPROC_OPTIMIZER, false),
    switchStatementEnabled = sp.getBoolean(Prefs.KEY_LSL_PREPROC_SWITCH, false),
    lazyListsEnabled = sp.getBoolean(Prefs.KEY_LSL_PREPROC_LAZY_LISTS, false),
    localIncludeFolderUri = sp.getString(Prefs.KEY_LSL_PREPROC_LOCAL_INCLUDE_URI, null),
).sanitized()

enum class LslFolderCommit { SAVED, RESTORED, UNCERTAIN }

class LslFolderPersistenceUncertainException : IllegalStateException("Could not confirm local include folder setting on disk")

/**
 * Local folder selection must be durable before an old app-wide URI grant can be released.
 * A failed commit also updates SharedPreferences' in-memory map, so restore the prior entry.
 */
@android.annotation.SuppressLint("UseKtx") // explicit Editor: commit() Boolean is the result; KTX edit() discards it
fun Prefs.commitLslLocalIncludeFolderUri(uri: String?): LslFolderCommit {
    val key = Prefs.KEY_LSL_PREPROC_LOCAL_INCLUDE_URI
    val previous = sp.getString(key, null)
    val committed = runCatching {
        // Explicit Editor, not the KTX edit extension: commit()'s Boolean
        // decides SAVED vs restoring the prior entry, and KTX discards it.
        val editor = sp.edit()
        val _ = editor.putString(key, uri.orEmpty())
        editor.commit()
    }.getOrDefault(false)
    if (committed) return LslFolderCommit.SAVED
    val restored = runCatching {
        val editor = sp.edit()
        if (previous == null) {
            val _ = editor.remove(key)
        } else {
            val _ = editor.putString(key, previous)
        }
        editor.commit()
    }.getOrDefault(false)
    return if (restored) LslFolderCommit.RESTORED else LslFolderCommit.UNCERTAIN
}

/** Other persisted consumers may reference the same content URI (including restored settings and saved accounts). */
fun Prefs.hasNotificationToneReference(uri: String): Boolean = sp.all.any { (key, value) ->
    key.startsWith(Prefs.KEY_NOTIFY_TONE_PREFIX) && value is String && Prefs.normalizeNotificationToneUri(value) == uri
} || loadSavedAccounts().any { profile ->
    Prefs.normalizeNotificationToneUri(profile.notificationToneUri) == uri
}

private fun extractNotificationToneContentUri(raw: String?): String? {
    val clean = Prefs.normalizeNotificationToneUri(raw) ?: return null
    if (Prefs.isSilentNotificationTone(clean)) return null
    val uri = runCatching { clean.toUri() }.getOrNull() ?: return null
    return clean.takeIf { uri.scheme.equals(ContentResolver.SCHEME_CONTENT, ignoreCase = true) }
}

private fun extractSavedAccountToneContentUris(raw: String?): Sequence<String> {
    if (raw.isNullOrBlank()) return emptySequence()
    return SavedAccountCodec.decode(raw)
        .asSequence()
        .mapNotNull { extractNotificationToneContentUri(it.notificationToneUri) }
}

/** Returns all normalized `content://` notification tone URIs held by this rollback snapshot. */
fun SettingsRollbackSnapshot.notificationToneContentUris(): Set<String> = previousValues.values
    .asSequence()
    .flatMap { it.entries.asSequence() }
    .flatMap { (key, value) ->
        val raw = (value as? TypedPrefValue.StringVal)?.value
        when {
            key.startsWith(Prefs.KEY_NOTIFY_TONE_PREFIX) -> {
                extractNotificationToneContentUri(raw)?.let(::sequenceOf) ?: emptySequence()
            }

            key == "saved_account_profiles" -> extractSavedAccountToneContentUris(raw)

            else -> emptySequence()
        }
    }
    .toSet()

/** Returns the normalized `content://` notification tone URIs held by this debug setting rollback, if any. */
fun DebugSettingRollback.notificationToneContentUris(): Set<String> {
    val raw = (previousValue as? TypedPrefValue.StringVal)?.value ?: return emptySet()
    return when {
        key.startsWith(Prefs.KEY_NOTIFY_TONE_PREFIX) -> {
            val uri = extractNotificationToneContentUri(raw) ?: return emptySet()
            setOf(uri)
        }

        key == "saved_account_profiles" -> extractSavedAccountToneContentUris(raw).toSet()

        else -> emptySet()
    }
}

fun Prefs.saveLslPreprocessorConfig(config: LslPreprocessorConfig) {
    val clean = config.sanitized()
    sp.edit {
        putBoolean(Prefs.KEY_LSL_PREPROCESSOR_ENABLED, clean.enabled)
        putBoolean(Prefs.KEY_LSL_PREPROC_OPTIMIZER, clean.optimizerEnabled)
        putBoolean(Prefs.KEY_LSL_PREPROC_SWITCH, clean.switchStatementEnabled)
        putBoolean(Prefs.KEY_LSL_PREPROC_LAZY_LISTS, clean.lazyListsEnabled)
        putString(Prefs.KEY_LSL_PREPROC_LOCAL_INCLUDE_URI, clean.localIncludeFolderUri.orEmpty())
    }
}

fun Prefs.loadScriptEditorFontSizeSp(): Int = app.linkpoint.core.script.ScriptEditorTypography.clampFontSizeSp(
    sp.getInt(
        Prefs.KEY_SCRIPT_EDITOR_FONT_SIZE_SP,
        app.linkpoint.core.script.ScriptEditorTypography.DEFAULT_FONT_SIZE_SP,
    ),
)

fun Prefs.saveScriptEditorFontSizeSp(sizeSp: Int) {
    val clamped = app.linkpoint.core.script.ScriptEditorTypography.clampFontSizeSp(sizeSp)
    sp.edit {
        putInt(Prefs.KEY_SCRIPT_EDITOR_FONT_SIZE_SP, clamped)
    }
}
