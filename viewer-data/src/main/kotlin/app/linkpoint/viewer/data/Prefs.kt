package app.linkpoint.viewer.data

import android.content.Context
import android.content.SharedPreferences
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.login.Grid
import app.linkpoint.viewer.theme.DeviceHardwareTier
import app.linkpoint.viewer.theme.detectDeviceHardwareTier
import app.linkpoint.viewer.world.RenderBackendPrefs
import java.io.File
import java.util.UUID

/**
 * Controls whether World 3D HUD overlays display plain-language labels ([SIMPLE]) or raw
 * technical telemetry counters and abbreviations ([ADVANCED]).
 */
enum class TelemetryVerbosity(val storageKey: String) {
    SIMPLE("simple"),
    ADVANCED("advanced"),
    ;

    companion object {
        fun fromKey(raw: String?): TelemetryVerbosity = when (raw?.trim()?.lowercase()) {
            ADVANCED.storageKey -> ADVANCED
            SIMPLE.storageKey -> SIMPLE
            else -> SIMPLE
        }
    }
}

/**
 * Small on-device settings store composed from domain-scoped interfaces via Kotlin `by` delegation.
 * Saved passwords & MFA device hashes are encrypted via Android Keystore AES-GCM.
 */
class Prefs private constructor(
    private val storage: PrefsStorageHost,
) : RenderBackendPrefs,
    AccessibilityAndUiPrefs by PrefsAccessibilityAndUiDelegate(storage),
    CameraAndPhototoolsPrefs by PrefsCameraAndPhototoolsDelegate(storage),
    HudOverlayPrefs by PrefsHudOverlayDelegate(storage),
    PrivacyAndSafetyPrefs by PrefsPrivacyAndSafetyDelegate(storage),
    DeviceRenderingPrefs by PrefsRenderingDelegate(storage),
    GridAndSessionPrefs by PrefsGridAndSessionDelegate(storage) {

    val sp: SharedPreferences get() = storage.sp
    val secrets: SecretStore get() = storage.secrets
    val localeSp: SharedPreferences get() = storage.localeSp
    internal val defaultContext: Context? get() = storage.defaultContext
    val blobStore: PrefsBlobStore get() = storage.blobStore

    val deviceTierDefaults: DeviceTierDefaults get() = storage.deviceTierDefaults
    val hardwareTier: DeviceHardwareTier get() = storage.hardwareTier

    internal val migrationState: LayoutPackPrefsMigration.State get() = storage.migrationState
    internal val blobMigrationLock: Any get() = storage.blobMigrationLock

    internal inline fun editPrefs(
        commit: Boolean = false,
        block: SharedPreferences.Editor.() -> Unit,
    ) = storage.editPrefs(commit = commit, block = block)

    constructor(
        sp: SharedPreferences,
        deviceTierDefaults: DeviceTierDefaults = DeviceTierDefaults.STANDARD,
        hardwareTier: DeviceHardwareTier = if (deviceTierDefaults.tier == DeviceTier.CONSTRAINED) {
            DeviceHardwareTier.CONSTRAINED
        } else {
            DeviceHardwareTier.STANDARD
        },
        defaultKeepWorldSceneInBackground: Boolean = deviceTierDefaults.keepWorldSceneInBackground,
        secrets: SecretStore = SecretStore(sp),
        localeSp: SharedPreferences = sp,
        defaultContext: Context? = null,
        blobStore: PrefsBlobStore = defaultContext?.let { FileBackedPrefsBlobStore(defaultBlobStorageRoot(it)) }
            ?: SharedPreferencesPrefsBlobStore(sp),
    ) : this(
        PrefsStorageHost(
            sp = sp,
            deviceTierDefaults = deviceTierDefaults,
            hardwareTier = hardwareTier,
            baseKeepWorldSceneInBackground = defaultKeepWorldSceneInBackground,
            secrets = secrets,
            localeSp = localeSp,
            defaultContext = defaultContext,
            blobStore = blobStore,
        ),
    )

    constructor(
        sp: SharedPreferences,
        hardwareTier: DeviceHardwareTier,
    ) : this(
        sp = sp,
        deviceTierDefaults = if (hardwareTier == DeviceHardwareTier.CONSTRAINED) {
            DeviceTierDefaults.CONSTRAINED
        } else {
            DeviceTierDefaults.STANDARD
        },
        hardwareTier = hardwareTier,
    )

    constructor(
        context: Context,
        deviceTierDefaults: DeviceTierDefaults =
            ViewerDataHostBridge.resolveDeviceTierDefaults(context)
                ?: DeviceTierDefaults.STANDARD,
        hardwareTier: DeviceHardwareTier = if (deviceTierDefaults.tier == DeviceTier.CONSTRAINED) {
            DeviceHardwareTier.CONSTRAINED
        } else {
            detectDeviceHardwareTier(context)
        },
        defaultKeepWorldSceneInBackground: Boolean =
            deviceTierDefaults.keepWorldSceneInBackground && resolveDefaultKeepWorldSceneInBackground(context),
        secrets: SecretStore = SecretStore(context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)),
    ) : this(
        sp = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE),
        deviceTierDefaults = deviceTierDefaults,
        hardwareTier = hardwareTier,
        defaultKeepWorldSceneInBackground = defaultKeepWorldSceneInBackground,
        secrets = secrets,
        localeSp = context.getSharedPreferences(LOCALE_PREFS_NAME, Context.MODE_PRIVATE),
        defaultContext = context.applicationContext ?: context,
    )

    fun updateDeviceTierDefaults(next: DeviceTierDefaults) = storage.updateDeviceTierDefaults(next)

    fun hasPersistedKey(key: String): Boolean = sp.contains(key)

    /**
     * Evicts all cached account- and grid-scoped blobs from the in-memory [blobStore] cache.
     * Call on logout, account switch, grid switch, and `onTrimMemory` / `onLowMemory`.
     */
    fun evictBlobMemoryCache() {
        blobStore.evictMemoryCache()
    }

    internal fun cachedBlobEntryCountForTesting(): Int = blobStore.cachedEntryCount()

    /** Show projected nearby avatar nameplates over the 3D viewport (still gated by RLVa `shownames`). */
    var showAvatarNameplates: Boolean
        get() = avatarNameplateMode.isEnabled
        set(v) = setLegacyShowAvatarNameplates(v)

    // ---- RenderBackendPrefs overrides ----
    override var cachedGpuRenderer: String
        get() = sp.getString(KEY_CACHED_GPU_RENDERER, "") ?: ""
        set(v) = editPrefs { putString(KEY_CACHED_GPU_RENDERER, v) }

    override var cachedGpuRendererFingerprint: String
        get() = sp.getString(KEY_CACHED_GPU_RENDERER_FINGERPRINT, "") ?: ""
        set(v) = editPrefs { putString(KEY_CACHED_GPU_RENDERER_FINGERPRINT, v) }

    override var vulkanAutoFallbackFingerprint: String
        get() = sp.getString(KEY_VULKAN_AUTO_FALLBACK_FINGERPRINT, "") ?: ""

        // Synchronous commit so the fallback latch survives immediate restarts.
        @android.annotation.SuppressLint("ApplySharedPref")
        set(v) = editPrefs(commit = true) {
            if (v.isEmpty()) {
                remove(KEY_VULKAN_AUTO_FALLBACK_FINGERPRINT)
            } else {
                putString(KEY_VULKAN_AUTO_FALLBACK_FINGERPRINT, v)
            }
        }

    override var vulkanAutoFallbackAppVersion: String
        get() = readVulkanAutoFallbackAppVersion()
        set(v) = writeVulkanAutoFallbackAppVersion(v)

    override var vulkanAutoFallbackReason: String
        get() = readVulkanAutoFallbackReason()
        set(v) = writeVulkanAutoFallbackReason(v)

    override var vulkanAutoFallbackDetail: String
        get() = readVulkanAutoFallbackDetail()
        set(v) = writeVulkanAutoFallbackDetail(v)

    override fun setVulkanAutoFallbackLatch(
        fingerprint: String,
        appVersion: String,
        reason: String,
        detail: String,
    ) = persistVulkanAutoFallbackLatch(fingerprint, appVersion, reason, detail)

    override fun clearVulkanAutoFallbackLatch() = eraseVulkanAutoFallbackLatch()

    // ---- Lovense Standard API local bridge (delegated to PrefsLovense.kt) ----
    var lovenseEnabled: Boolean
        get() = readLovenseEnabled()
        set(v) = writeLovenseEnabled(v)

    var lovenseHost: String
        get() = readLovenseHost()
        set(v) = writeLovenseHost(v)

    var lovenseHttpPort: Int
        get() = readLovenseHttpPort()
        set(v) = writeLovenseHttpPort(v)

    var lovenseHttpsPort: Int
        get() = readLovenseHttpsPort()
        set(v) = writeLovenseHttpsPort(v)

    var lovenseUseHttps: Boolean
        get() = readLovenseUseHttps()
        set(v) = writeLovenseUseHttps(v)

    var lovenseIntensityCap: Int
        get() = readLovenseIntensityCap()
        set(v) = writeLovenseIntensityCap(v)

    fun loadLovenseTrustedOwners(gridScope: String = activeGridCacheKey): Set<UUID> = readLovenseTrustedOwners(gridScope)

    fun saveLovenseTrustedOwners(
        owners: Set<UUID>,
        gridScope: String = activeGridCacheKey,
    ) = writeLovenseTrustedOwners(owners, gridScope)

    fun loadLovenseConfig(gridScope: String = activeGridCacheKey): app.linkpoint.core.tools.LovenseConfig = readLovenseConfig(gridScope)

    // ---- Ephemeral Session Caches & Blob Compaction (delegated to PrefsSessionCaches.kt / PrefsAccountAndGridBlobs.kt) ----
    fun loadCachedMuteList(agentId: UUID, gridScope: String = activeGridCacheKey): app.linkpoint.core.model.CachedMuteList? = loadCachedMuteListImpl(agentId, gridScope)

    fun saveCachedMuteList(agentId: UUID, rawText: String, crc: Long, gridScope: String = activeGridCacheKey) = saveCachedMuteListImpl(agentId, rawText, crc, gridScope)

    val muteCacheStore: app.linkpoint.core.model.MuteCacheStore = object : app.linkpoint.core.model.MuteCacheStore {
        override fun load(agentId: UUID) = loadCachedMuteList(agentId)
        override fun save(agentId: UUID, rawText: String, crc: Long) = saveCachedMuteList(agentId, rawText, crc)
    }

    fun clearGridSessionCaches(gridCacheKey: String) = clearGridSessionCachesImpl(gridCacheKey)

    internal fun matchesFixedSuffixScopedKey(
        storedKey: String,
        prefix: String,
        scopes: Set<String>,
    ): Boolean {
        if (!storedKey.startsWith(prefix)) return false
        val remainder = storedKey.substring(prefix.length)
        val sepIdx = remainder.lastIndexOf('_')
        if (sepIdx <= 0) return false
        val keyScope = remainder.substring(0, sepIdx)
        return keyScope in scopes
    }

    internal fun matchesAccountScopedKey(
        storedKey: String,
        prefix: String,
        scopes: Set<String>,
    ): Boolean {
        if (!storedKey.startsWith(prefix)) return false
        val remainder = storedKey.substring(prefix.length)
        val canonical = ChatLogStore.parseCanonicalAccountScope(remainder)
        if (canonical != null) {
            return canonical.first in scopes
        }
        return scopes.any { scope -> remainder.startsWith("${scope}_") }
    }

    fun migrateLegacyBlobsToFiles(): Int = migrateLegacyBlobsToFilesImpl()

    fun loadRecentTeleportLocations(gridKey: String): List<app.linkpoint.core.model.TeleportHistoryEntry> = loadRecentTeleportLocationsImpl(gridKey)

    fun saveRecentTeleportLocations(
        gridKey: String,
        entries: List<app.linkpoint.core.model.TeleportHistoryEntry>,
    ) = saveRecentTeleportLocationsImpl(gridKey, entries)

    fun clearRecentTeleportLocations(gridKey: String) = clearRecentTeleportLocationsImpl(gridKey)

    fun countAllRecentTeleportLocations(): Int = countAllRecentTeleportLocationsImpl()

    fun clearAllRecentTeleportLocations() = clearAllRecentTeleportLocationsImpl()

    // ---- Local MCP Server & Phase 1 Studio Preferences (delegated to PrefsMcpStudio.kt) ----
    var mcpEnabled: Boolean
        get() = readMcpEnabled()
        set(v) = writeMcpEnabled(v)

    var mcpAppFunctionsEnabled: Boolean
        get() = readMcpAppFunctionsEnabled()
        set(v) = writeMcpAppFunctionsEnabled(v)

    var externalRoutineIntentEnabled: Boolean
        get() = readExternalRoutineIntentEnabled()
        set(v) = writeExternalRoutineIntentEnabled(v)

    val externalRoutineTriggerToken: String
        get() = readOrGenerateExternalRoutineTriggerToken()

    fun rotateExternalRoutineTriggerToken(): String = rotateExternalRoutineTriggerTokenInternal()

    var mcpLanEnabled: Boolean
        get() = readMcpLanEnabled()
        set(v) = writeMcpLanEnabled(v)

    var mcpAccessScope: app.linkpoint.core.mcp.McpAccessScope
        get() = readMcpAccessScope()
        set(v) = writeMcpAccessScope(v)

    var mcpPublicEndpointUrl: String
        get() = readMcpPublicEndpointUrl()
        set(v) = writeMcpPublicEndpointUrl(v)

    var mcpRelayUrl: String
        get() = readMcpRelayUrl()
        set(v) = writeMcpRelayUrl(v)

    var mcpPort: Int
        get() = readMcpPort()
        set(v) = writeMcpPort(v)

    var mcpApprovalTimeoutMs: Long
        get() = readMcpApprovalTimeoutMs()
        set(v) = writeMcpApprovalTimeoutMs(v)

    val mcpBearerToken: String
        get() = readOrGenerateMcpBearerToken()

    fun rotateMcpBearerToken(): String = rotateMcpBearerTokenInternal()

    val mcpRelayToken: String
        get() = readOrGenerateMcpRelayToken()

    fun rotateMcpRelayToken(): String = rotateMcpRelayTokenInternal()

    fun loadMcpToolPermissions(): Map<String, String> = readMcpToolPermissions()

    fun saveMcpToolPermissions(perms: Map<String, String>) = writeMcpToolPermissions(perms)

    fun loadCustomRoutines(gridScope: String = activeGridCacheKey): List<app.linkpoint.core.mcp.QuickRoutine> = app.linkpoint.core.mcp.AutomationStorageCodec.decodeCustomRoutines(readAutomationCustomRoutinesJson(gridScope))

    fun saveCustomRoutines(
        routines: List<app.linkpoint.core.mcp.QuickRoutine>,
        gridScope: String = activeGridCacheKey,
    ) = writeAutomationCustomRoutinesJson(
        encoded = app.linkpoint.core.mcp.AutomationStorageCodec.encodeCustomRoutines(routines),
        gridScope = gridScope,
    )

    fun loadAutomationRules(gridScope: String = activeGridCacheKey): List<app.linkpoint.core.mcp.AutomationRule>? {
        val scope = resolveGridScope(gridScope)
        val decoded = app.linkpoint.core.mcp.AutomationStorageCodec.decodeRules(readAutomationRulesJson(scope)) ?: return null
        return decoded.map { rule ->
            if (rule.gridScope.isBlank()) rule.copy(gridScope = scope) else rule
        }
    }

    fun saveAutomationRules(
        rules: List<app.linkpoint.core.mcp.AutomationRule>,
        gridScope: String = activeGridCacheKey,
    ) {
        val scope = resolveGridScope(gridScope)
        val scopedRules = rules.map { rule ->
            if (rule.gridScope.isBlank()) rule.copy(gridScope = scope) else rule
        }
        writeAutomationRulesJson(
            encoded = app.linkpoint.core.mcp.AutomationStorageCodec.encodeRules(scopedRules),
            gridScope = scope,
        )
    }

    fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) = sp.registerOnSharedPreferenceChangeListener(listener)

    fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) = sp.unregisterOnSharedPreferenceChangeListener(listener)

    companion object {
        internal const val LOCAL_GRID_ACCESS_CODE = "local_grid_access_code"
        internal const val MCP_BEARER_TOKEN = "mcp_bearer_token"
        internal const val MCP_RELAY_TOKEN = "mcp_relay_token"
        internal const val EXTERNAL_ROUTINE_TRIGGER_TOKEN = "external_routine_trigger_token"
        const val KEY_KEEP_WIFI_ON = "keep_wifi_on"
        const val KEY_ANDROID_HANDOFF_ENABLED = "android_handoff_enabled"
        const val KEY_LOCAL_HANDOFF_RELEASE_ENABLED = "local_handoff_release_enabled"
        const val KEY_CELLULAR_DATA_SAVER_MODE = "cellular_data_saver_mode"
        const val KEY_CELLULAR_DATA_SAVER_PRESET = "cellular_data_saver_preset"
        const val KEY_CELLULAR_DATA_BUDGET_MB = "cellular_data_budget_mb"
        const val KEY_VOICE_HANDHELD_SPEAKER_DEFAULT = "voice_handheld_speaker_default"
        const val KEY_VOICE_HARDWARE_PTT_BINDING = "voice_hardware_ptt_binding"
        const val KEY_PLAY_TYPING_ANIMATION = "play_typing_animation"
        const val KEY_SEND_LOCAL_TYPING_INDICATORS = "send_local_typing_indicators"
        const val KEY_SEND_IM_TYPING_INDICATORS = "send_im_typing_indicators"
        const val KEY_CHAT_ALLOW_MU_POSE = "chat_allow_mu_pose"
        const val KEY_CHAT_AUTO_CLOSE_OOC = "chat_auto_close_ooc"
        const val KEY_CHAT_AUTO_SPLIT_LONG_MESSAGES = "chat_auto_split_long_messages"
        const val KEY_CHAT_AUTO_REPLACE_ENABLED = "chat_auto_replace_enabled"
        const val KEY_CHAT_AUTO_REPLACE_LISTS_XML = "chat_auto_replace_lists_xml"
        const val KEY_CHAT_RECENT_EMOJIS = "chat_recent_emojis"
        const val MAX_RECENT_EMOJIS = 24
        const val KEY_GRAPHICS_AUTO_TIER_APPLIED = "graphics_auto_tier_applied_v1"
        const val KEY_ACCOUNT_MATURITY_RATING = "account_maturity_rating"
        const val KEY_ACCOUNT_MATURITY_RATING_V2_PREFIX = "account_maturity_rating_v2_"
        const val KEY_WORLD_MAP_SHOW_PEOPLE = "world_map_show_people"
        const val KEY_WORLD_MAP_SHOW_INFOHUBS = "world_map_show_infohubs"
        const val KEY_WORLD_MAP_SHOW_LAND_FOR_SALE = "world_map_show_land_for_sale"
        const val KEY_WORLD_MAP_SHOW_GENERAL_EVENTS = "world_map_show_general_events"
        const val KEY_WORLD_MAP_SHOW_MODERATE_EVENTS = "world_map_show_moderate_events"
        const val KEY_WORLD_MAP_SHOW_ADULT_EVENTS = "world_map_show_adult_events"
        const val KEY_WORLD_MAP_SHOW_PHOTO_MEMORIES = "world_map_show_photo_memories"
        internal const val KEY_CONTACTS_LEGACY = "contacts"
        const val KEY_CONTACTS_V2_PREFIX = "contacts_v2_"
        internal const val KEY_RLVA_TRUSTED_OWNERS_LEGACY = "rlva_trusted_owners"
        const val KEY_RLVA_TRUSTED_OWNERS_V2_PREFIX = "rlva_trusted_owners_v2_"
        const val KEY_RLVA_TRUST_POLICY_V1_PREFIX = "rlva_trust_policy_v1_"
        internal const val KEY_LOVENSE_TRUSTED_OWNERS_LEGACY = "lovense_trusted_owners"
        const val KEY_LOVENSE_TRUSTED_OWNERS_V2_PREFIX = "lovense_trusted_owners_v2_"
        internal const val KEY_CHAT_TRANSLATION_TARGET_LANG = "chat_translation_target_lang"
        internal const val KEY_CHAT_TRANSLATION_AUTO_THREADS_LEGACY = "chat_translation_auto_threads"
        const val KEY_CHAT_TRANSLATION_AUTO_THREADS_V2_PREFIX = "chat_translation_auto_threads_v2_"
        const val KEY_CHAT_AI_DIGEST_ENABLED = "chat_ai_digest_enabled"
        const val KEY_POSE_STAND_AUTO_STAND = "pose_stand_auto_stand"
        const val KEY_POSE_STAND_SELECTED_STANCE = "pose_stand_selected_stance"
        const val KEY_UNIFIED_VISUAL_PRESETS = app.linkpoint.viewer.UnifiedVisualPreset.PREFS_KEY
        const val KEY_PHOTOTOOLS_SKY_STATE = app.linkpoint.viewer.UnifiedVisualPreset.ACTIVE_SKY_STATE_PREFS_KEY
        const val KEY_CHAT_AI_SMART_REPLY_ENABLED = "chat_ai_smart_reply_enabled"
        const val KEY_CHAT_AI_SMART_REPLY_AUTO_SEND = "chat_ai_smart_reply_auto_send"
        const val KEY_CHAT_AI_DIGEST_UNREAD_THRESHOLD = "chat_ai_digest_unread_threshold"
        const val KEY_CHAT_AI_WIFI_ONLY = "chat_ai_wifi_only"
        const val KEY_CHAT_AI_OPTOUT_THREADS_V1_PREFIX = "chat_ai_optout_threads_v1_"
        const val KEY_MULTI_HUD_STATE_PREFIX = "multi_hud_state_"
        const val KEY_HUD_TAP_MACROS_PREFIX = "hud_tap_macros_"
        const val KEY_ROLEPLAY_PERSONAS_PREFIX = "roleplay_personas_"
        const val KEY_GROUP_CHAT_MUTE_RULES_PREFIX = "group_chat_mute_rules_v1_"
        const val KEY_GROUP_NOTIFICATION_RULES_V2_PREFIX = "group_notification_rules_v2_"
        const val PREFS_NAME = "linkpoint"
        const val LOCALE_PREFS_NAME = "locale_prefs"
        const val BLOB_STORE_DIR_NAME = "prefs_blobs"
        const val MAX_CACHED_MUTE_LIST_BYTES = 512 * 1024

        fun defaultBlobStorageRoot(context: Context): File = File((context.applicationContext ?: context).filesDir, BLOB_STORE_DIR_NAME)

        const val DEFAULT_LAYOUT_KEY = LayoutPackPrefsMigration.DEFAULT_LAYOUT_KEY
        const val DEFAULT_PALETTE_KEY = LayoutPackPrefsMigration.DEFAULT_PALETTE_KEY
        const val KEY_APP_LANGUAGE_TAG = "app_language_tag"
        const val KEY_SHARE_LANGUAGE_WITH_OBJECTS = "share_language_with_objects"
        const val KEY_CUSTOM_THEME_JSON = "custom_theme_v1"
        const val KEY_INVENTORY_LAYOUT_MODE = "inventory_layout_mode"
        const val KEY_PLACES_LAYOUT_MODE = "places_layout_mode"
        const val KEY_INVENTORY_RECENTS_STRIP_COLLAPSED = "inventory_recents_strip_collapsed"
        const val KEY_INVENTORY_SORT_SYSTEM_FOLDERS_TO_TOP = "inventory_sort_system_folders_to_top"
        const val KEY_INVENTORY_ALWAYS_SORT_FOLDERS_BY_NAME = "inventory_always_sort_folders_by_name"
        const val KEY_INVENTORY_EMPTY_FOLDER_VISIBILITY = "inventory_empty_folder_visibility"
        const val DEFAULT_INVENTORY_EMPTY_FOLDER_VISIBILITY = "always_show"
        const val KEY_APP_LOCALE_TAGS = "app_locale_tags"
        const val KEY_APP_LOCALE_MIGRATED_TO_PLATFORM = "app_locale_migrated_to_platform"
        const val KEY_BIOMETRIC_PAYMENT_CONFIRM = "biometric_payment_confirm_enabled"
        const val KEY_BIOMETRIC_PAYMENT_THRESHOLD = "biometric_payment_threshold_linden"
        internal const val DEFAULT_BIOMETRIC_PAYMENT_THRESHOLD_LINDEN = 100
        internal const val MIN_BIOMETRIC_PAYMENT_THRESHOLD_LINDEN = 0
        internal const val MAX_BIOMETRIC_PAYMENT_THRESHOLD_LINDEN = 100_000
        const val KEY_PRIVACY_SHIELD_MANUAL_ENABLED = "privacy_shield_manual_enabled"
        const val KEY_POCKET_MODE_ENABLED = "pocket_mode_enabled"
        const val KEY_LOOKAT_HIDE_FROM_OTHERS = "lookat_hide_from_others"
        const val KEY_LOOKAT_DONT_SEND_ANY = "lookat_dont_send_any"
        const val KEY_LOOKAT_SHOW_CROSSHAIRS = "lookat_show_crosshairs"
        const val KEY_LOOKAT_SHOW_NAMES = "lookat_show_names"
        const val KEY_LOOKAT_HIDE_OWN = "lookat_hide_own"
        const val KEY_LOOKAT_SHOW_LINES = "lookat_show_lines"
        const val KEY_POINTAT_PRIVATE_TARGET = "pointat_private_target"
        const val KEY_SHOW_SELECTION_BEAM = "show_selection_beam"
        const val KEY_SYSTEM_SEARCH_INDEXING_ENABLED = "system_search_indexing_enabled"
        const val KEY_VOICE_SHORTCUTS_SYNC_ENABLED = "voice_shortcuts_sync_enabled"
        const val KEY_VOICE_SHORTCUTS_CONFIRM_ROUTINES = "voice_shortcuts_confirm_routines"
        const val KEY_AUTO_BACKUP_SETTINGS_ENABLED = "auto_backup_settings_enabled"
        const val KEY_DESKTOP_FLOATERS_ENABLED = "desktop_floaters_enabled"
        const val KEY_COMPACT_DENSITY_ENABLED = "compact_density_enabled"
        const val KEY_MAX_BANDWIDTH_KBPS = "max_bandwidth_kbps"
        const val KEY_GESTURES_ENABLED = "gestures_enabled"
        const val KEY_BIOMETRIC_SAVED_ACCOUNT_UNLOCK = "biometric_saved_account_unlock_enabled"
        const val KEY_LINDEN_SPEND_GUARDRAILS_V1_PREFIX = "linden_spend_guardrails_v1_"
        internal const val KEY_AUTOMATION_CUSTOM_ROUTINES_LEGACY = "automation_custom_routines_v1"
        const val KEY_AUTOMATION_CUSTOM_ROUTINES = KEY_AUTOMATION_CUSTOM_ROUTINES_LEGACY
        const val KEY_AUTOMATION_CUSTOM_ROUTINES_V2_PREFIX = "automation_custom_routines_v2_"
        internal const val KEY_AUTOMATION_RULES_LEGACY = "automation_rules_v1"
        const val KEY_AUTOMATION_RULES = KEY_AUTOMATION_RULES_LEGACY
        const val KEY_AUTOMATION_RULES_V2_PREFIX = "automation_rules_v2_"
        const val KEY_PARCEL_VENUE_PROFILES_V1_PREFIX = "parcel_venue_profiles_v1_"
        const val KEY_NOTIFY_IM_GROUP_LEGACY = "notify_im_group"
        const val KEY_NOTIFY_IM_GROUP_MIGRATED = "notify_im_group_migrated"
        const val KEY_UI_SOUND_IM_SPLIT_MIGRATED = "ui_sound_im_split_migrated"
        internal const val KEY_NOTIFY_RADAR_IMPORTANCE_MIGRATED = "notify_radar_importance_migrated"
        internal const val KEY_SERVER_DM_HISTORY_SYNC_ENABLED = "server_dm_history_sync_enabled"
        const val KEY_NOTIFY_PRIVATE_IM = "notify_private_im"
        const val KEY_NOTIFY_GROUP_CHAT = "notify_group_chat"
        internal const val KEY_NOTIFY_LOCAL_CHAT = "notify_local_chat"
        internal const val KEY_SCRIPT_DEBUG_MIRROR_LOCAL_CHAT = "script_debug_mirror_local_chat"
        internal const val KEY_SCRIPT_DEBUG_MIRROR_OBJECT_CHAT = "script_debug_mirror_object_chat"
        internal const val KEY_SCRIPT_DEBUG_CLEAR_ON_CLOSE = "script_debug_clear_on_close"
        internal const val KEY_SCRIPT_DEBUG_LSL_MACROS = "script_debug_lsl_macros"
        internal const val KEY_NOTIFY_INVENTORY_OFFERS = "notify_inventory_offers"
        internal const val KEY_NOTIFY_LINDEN_SALES = "notify_linden_sales"
        internal const val KEY_LINDEN_SALES_MIN_THRESHOLD = "linden_sales_min_threshold"
        internal const val KEY_UI_SOUND_MONEY_THRESHOLD = "ui_sound_money_threshold"
        internal const val DEFAULT_UI_SOUND_MONEY_THRESHOLD = 10
        internal const val LEGACY_DEFAULT_LINDEN_SALES_MIN_THRESHOLD = 0
        internal const val KEY_ANTI_SPAM_ENABLED = "anti_spam_enabled"
        internal const val KEY_ANTI_SPAM_EVENT_THRESHOLD = "anti_spam_event_threshold"
        internal const val KEY_ANTI_SPAM_WINDOW_SECONDS = "anti_spam_window_seconds"
        internal const val KEY_ANTI_SPAM_NEWLINE_CAP = "anti_spam_newline_cap"
        internal const val KEY_ANTI_SPAM_INCLUDE_OWN_OBJECTS = "anti_spam_include_own_objects"
        const val DEFAULT_ANTI_SPAM_EVENT_THRESHOLD = 10
        const val MIN_ANTI_SPAM_EVENT_THRESHOLD = 3
        const val MAX_ANTI_SPAM_EVENT_THRESHOLD = 50
        const val DEFAULT_ANTI_SPAM_WINDOW_SECONDS = 2
        const val MIN_ANTI_SPAM_WINDOW_SECONDS = 1
        const val MAX_ANTI_SPAM_WINDOW_SECONDS = 10
        const val DEFAULT_ANTI_SPAM_NEWLINE_CAP = 70
        const val MIN_ANTI_SPAM_NEWLINE_CAP = 10
        const val MAX_ANTI_SPAM_NEWLINE_CAP = 200
        internal const val KEY_NOTIFY_WORLD_ALERTS = "notify_world_alerts"
        const val KEY_NOTIFY_RADAR_ALERTS = "notify_radar_alerts"
        internal const val KEY_NOTIFY_MCP_APPROVALS = "notify_mcp_approvals"
        internal const val KEY_NOTIFY_EVENT_REMINDERS = "notify_event_reminders"
        internal const val KEY_NOTIFY_INCOMING_VOICE_CALLS = "notify_incoming_voice_calls"
        internal const val KEY_NOTIFY_MISSED_VOICE_CALLS = "notify_missed_voice_calls"
        internal const val KEY_NOTIFY_APP_UPDATES = "notify_app_updates"
        const val KEY_RADAR_ALERT_CHAT_RANGE = "radar_alert_chat_range"
        const val KEY_RADAR_ALERT_DRAW_DISTANCE = "radar_alert_draw_distance"
        const val KEY_RADAR_ALERT_REGION = "radar_alert_region"
        const val KEY_RADAR_ALERT_LOCAL_CHAT = "radar_alert_local_chat"
        const val KEY_RADAR_ALERT_TOAST = "radar_alert_toast"
        const val KEY_RADAR_ALERT_SOUND = "radar_alert_sound"
        const val KEY_FRIEND_PRESENCE_TOAST = "friend_presence_toast"
        const val KEY_FRIEND_PRESENCE_LOCAL_CHAT = "friend_presence_local_chat"
        const val KEY_FRIEND_PRESENCE_SOUND = "friend_presence_sound"
        const val KEY_NOTIFY_TONE_PREFIX = "notify_tone_"
        const val KEY_NOTIFY_REVISION_PREFIX = "notify_channel_rev_"
        const val KEY_RETIRED_NOTIFICATION_CHANNELS = "retired_notification_channels"
        const val KEY_PENDING_NOTIFY_CHANNEL_RESTORE_RECONCILE = "pending_notify_channel_restore_reconcile"
        const val KEY_DND_OVERRIDE_LOST_CHANNELS = "notify_dnd_override_lost_channels"
        const val INCOMING_VOICE_CALL_TONE_CHANNEL_ID = "voice_incoming_call"
        const val VIP_INCOMING_VOICE_CALL_TONE_CHANNEL_ID = "voice_vip_incoming_call"
        const val DEFAULT_INCOMING_VOICE_CALL_CHANNEL_REVISION = 2
        const val MISSED_VOICE_CALL_TONE_CHANNEL_ID = "voice_missed_call"
        const val VIP_MISSED_VOICE_CALL_TONE_CHANNEL_ID = "voice_vip_missed_call"
        const val DEFAULT_MISSED_VOICE_CALL_CHANNEL_REVISION = 1
        const val APP_UPDATES_TONE_CHANNEL_ID = "app_updates"
        const val DEFAULT_APP_UPDATES_CHANNEL_REVISION = 1
        internal const val KEY_NOTIFY_CHAT_BUBBLES = "notify_chat_bubbles"
        const val KEY_SHOW_CHAT_BUBBLES = "show_chat_bubbles"
        internal const val KEY_CHAT_BUBBLE_OPACITY = "chat_bubble_opacity"
        internal const val KEY_CHAT_BUBBLE_FADE_SECONDS = "chat_bubble_fade_seconds"
        internal const val KEY_SHOW_OBJECT_CHAT_BUBBLES = "show_object_chat_bubbles"
        internal const val KEY_TELEMETRY_VERBOSITY = "telemetry_verbosity"
        const val MIN_CHAT_BUBBLE_OPACITY: Float = 0.40f
        const val MAX_CHAT_BUBBLE_OPACITY: Float = 1.00f
        const val DEFAULT_CHAT_BUBBLE_OPACITY: Float = 0.80f
        const val DEFAULT_CHAT_BUBBLE_FADE_SECONDS: Int = 12
        val CHAT_BUBBLE_FADE_DURATION_OPTIONS_SECONDS: List<Int> = listOf(5, 12, 20)

        fun sanitizeChatBubbleFadeSeconds(seconds: Int): Int = if (seconds in CHAT_BUBBLE_FADE_DURATION_OPTIONS_SECONDS) seconds else DEFAULT_CHAT_BUBBLE_FADE_SECONDS

        internal const val KEY_KEYWORD_ALERTS_ENABLED = "keyword_alerts_enabled"
        internal const val KEY_KEYWORD_ALERTS_LIST = "keyword_alerts_list"
        internal const val KEY_KEYWORD_ALERTS_NEGATIVE_LIST = "keyword_alerts_negative_list"
        internal const val KEY_KEYWORD_ALERTS_INCLUDE_AVATAR_NAME = "keyword_alerts_include_avatar_name"
        internal const val KEY_KEYWORD_ALERTS_WHOLE_WORDS = "keyword_alerts_whole_words"
        internal const val KEY_KEYWORD_ALERTS_WATCH_LOCAL = "keyword_alerts_watch_local"
        internal const val KEY_KEYWORD_ALERTS_WATCH_PRIVATE_IM = "keyword_alerts_watch_private_im"
        internal const val KEY_KEYWORD_ALERTS_WATCH_GROUP = "keyword_alerts_watch_group"
        internal const val KEY_KEYWORD_ALERTS_HIGHLIGHT_STYLE = "keyword_alerts_highlight_style"
        const val KEY_CACHED_GPU_RENDERER = "cached_gpu_renderer"
        const val KEY_CACHED_GPU_RENDERER_FINGERPRINT = "cached_gpu_renderer_fingerprint"
        const val KEY_VULKAN_AUTO_FALLBACK_FINGERPRINT = "vulkan_auto_fallback_fingerprint"
        const val KEY_RENDER_ATTEMPT_MARKER = "render_attempt_in_progress"
        const val KEY_RENDER_CRASH_RECOVERY_NOTICE = "render_crash_recovery_notice"
        internal const val KEY_OUTFIT_PINNED_PREFIX = "outfit_pinned_v1_"
        internal const val KEY_PROTECTED_FOLDERS_V1_PREFIX = "protected_folders_v1_"
        internal const val KEY_VIP_FRIENDS_V1_PREFIX = "vip_friends_v1_"
        internal const val KEY_LAST_LOGOFF_EPOCH_SEC_V1_PREFIX = "last_logoff_epoch_sec_v1_"
        const val KEY_CONTACT_SETS_V1_PREFIX = "contact_sets_v1_"
        const val KEY_RECENT_PEOPLE_V1_PREFIX = "recent_people_v1_"
        internal const val KEY_OUTFIT_METADATA_PREFIX = "outfit_metadata_v1_"
        const val KEY_FAVORITES_ORDER_V1_PREFIX = "favorites_order_v1_"
        const val KEY_MEDIA_FILTER_V1_PREFIX = "media_filter_v1_"
        const val KEY_BUG_UPLOAD_ENDPOINT = "bug_upload_endpoint"
        const val KEY_BUILD_GRID_FRAME = "build_grid_frame"
        const val KEY_BUILD_GRID_SNAP_ENABLED = "build_grid_snap_enabled"
        const val KEY_BUILD_GRID_UNIT_METERS = "build_grid_unit_meters"
        const val KEY_BUILD_GRID_SNAP_SUB_UNITS = "build_grid_snap_sub_units"
        const val KEY_BUILD_GRID_ROTATION_STEP_DEG = "build_grid_rotation_step_deg"
        const val KEY_BUILD_GRID_DECIMAL_PRECISION = "build_grid_decimal_precision"
        const val KEY_BUILD_STRETCH_BOTH_SIDES = "build_stretch_both_sides"
        const val KEY_BUILD_STRETCH_TEXTURES = "build_stretch_textures"
        const val KEY_BUILD_SELECT_OWNED_ONLY = "build_select_owned_only"
        const val KEY_BUILD_SELECT_MOVABLE_ONLY = "build_select_movable_only"
        const val KEY_BUILD_LIMIT_SELECT_DISTANCE = "build_limit_select_distance"
        const val KEY_BUILD_MAX_SELECT_DISTANCE_METERS = "build_max_select_distance_meters"
        const val KEY_DEFAULT_CREATION_PERMS_OBJECTS = "default_creation_perms_objects"
        const val KEY_DEFAULT_CREATION_PERMS_UPLOADS = "default_creation_perms_uploads"
        const val KEY_DEFAULT_CREATION_PERMS_SCRIPTS = "default_creation_perms_scripts"
        const val KEY_DEFAULT_CREATION_PERMS_NOTECARDS = "default_creation_perms_notecards"
        const val KEY_DEFAULT_CREATION_PERMS_GESTURES = "default_creation_perms_gestures"
        const val KEY_DEFAULT_CREATION_PERMS_WEARABLES = "default_creation_perms_wearables"
        const val KEY_LSL_PREPROCESSOR_ENABLED = "lsl_preprocessor_enabled"
        const val KEY_LSL_PREPROC_OPTIMIZER = "lsl_preproc_optimizer"
        const val KEY_LSL_PREPROC_SWITCH = "lsl_preproc_switch"
        const val KEY_LSL_PREPROC_LAZY_LISTS = "lsl_preproc_lazy_lists"
        const val KEY_LSL_PREPROC_LOCAL_INCLUDE_URI = "lsl_preproc_local_include_uri"
        const val KEY_HUD_SHOW_TOP_ESSENTIALS_BAR = "hud_show_top_essentials_bar"
        const val KEY_HUD_SHOW_MOVEMENT_PAD = "hud_show_movement_pad"
        const val KEY_HUD_SHOW_ACTION_CLUSTER = "hud_show_action_cluster"
        const val KEY_HUD_SHOW_BOTTOM_CHAT_BAR = "hud_show_bottom_chat_bar"
        const val KEY_HUD_SHOW_DESKTOP_CAMERA_HUD = "hud_show_desktop_camera_hud"
        const val KEY_HUD_SHOW_INLINE_CAM_GFX_OVERLAY = "hud_show_inline_cam_gfx_overlay"
        const val KEY_HUD_SHOW_HOP_ITINERARY = "hud_show_hop_itinerary"
        const val KEY_HUD_2D_CLUSTER_POSITIONS = "hud_2d_cluster_positions"
        const val KEY_HUD_2D_CLUSTER_POSITIONS_LANDSCAPE = "hud_2d_cluster_positions_landscape"
        const val KEY_HUD_ONE_HANDED_MODE = "hud_one_handed_mode"
        const val NOTIFICATION_TONE_SILENT = "silent"
        const val KEEP_WORLD_IN_BACKGROUND_MIN_RAM_BYTES: Long = 4L * 1024L * 1024L * 1024L

        fun resolveDefaultKeepWorldSceneInBackground(
            isLowRamDevice: Boolean,
            totalMemBytes: Long,
        ): Boolean = resolveDefaultKeepWorldSceneInBackgroundInternal(isLowRamDevice, totalMemBytes)

        fun resolveDefaultKeepWorldSceneInBackground(context: Context): Boolean = resolveDefaultKeepWorldSceneInBackgroundInternal(context)

        fun isSilentNotificationTone(uri: String?): Boolean = uri?.trim().equals(NOTIFICATION_TONE_SILENT, ignoreCase = true)

        fun normalizeNotificationToneUri(uri: String?): String? = normalizeNotificationToneUriInternal(uri)

        internal fun readAndMigrateLocaleTag(
            localeSp: SharedPreferences,
            legacySp: SharedPreferences,
        ): String = readAndMigrateLocaleTagInternal(localeSp, legacySp)

        fun readAppLanguageTag(context: Context): String = readAppLanguageTagInternal(context)

        fun countAffectedSavedAccountsForCustomGrid(
            grid: Grid,
            customGrids: List<Grid>,
            savedAccounts: List<SavedAccountProfile>,
        ): Int = countAffectedSavedAccountsForCustomGridInternal(grid, customGrids, savedAccounts)
    }
}
