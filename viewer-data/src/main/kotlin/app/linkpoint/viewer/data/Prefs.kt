package app.linkpoint.viewer.data

import android.app.ActivityManager
import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.cache.CacheBucket
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.diagnostics.MouselookSelfVisibility
import app.linkpoint.core.login.AccountKey
import app.linkpoint.core.login.Grid
import app.linkpoint.core.parcel.BanLineMode
import app.linkpoint.viewer.theme.DeviceHardwareTier
import app.linkpoint.viewer.theme.defaultUiEffectsEnabled
import app.linkpoint.viewer.theme.detectDeviceHardwareTier
import app.linkpoint.viewer.world.AntiAliasingMode
import app.linkpoint.viewer.world.RenderBackendPrefs
import app.linkpoint.viewer.world.SsaoQuality
import java.io.File
import java.util.Locale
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

/** Small on-device settings store. Saved passwords & MFA device hashes are encrypted via Android Keystore AES-GCM. */
class Prefs(
    val sp: SharedPreferences,
    deviceTierDefaults: DeviceTierDefaults = DeviceTierDefaults.STANDARD,
    hardwareTier: DeviceHardwareTier = if (deviceTierDefaults.tier == DeviceTier.CONSTRAINED) {
        DeviceHardwareTier.CONSTRAINED
    } else {
        DeviceHardwareTier.STANDARD
    },
    defaultKeepWorldSceneInBackground: Boolean = deviceTierDefaults.keepWorldSceneInBackground,
    val secrets: SecretStore = SecretStore(sp),
    val localeSp: SharedPreferences = sp,
    internal val defaultContext: Context? = null,
    val blobStore: PrefsBlobStore = defaultContext?.let { FileBackedPrefsBlobStore(defaultBlobStorageRoot(it)) }
        ?: SharedPreferencesPrefsBlobStore(sp),
) : RenderBackendPrefs {
    @Volatile
    var deviceTierDefaults: DeviceTierDefaults = deviceTierDefaults
        private set

    @Volatile
    var hardwareTier: DeviceHardwareTier = hardwareTier
        private set

    private val baseKeepWorldSceneInBackground: Boolean = defaultKeepWorldSceneInBackground
    internal val migrationState = LayoutPackPrefsMigration.State(sp)
    internal val blobMigrationLock = Any()

    internal inline fun editPrefs(
        commit: Boolean = false,
        block: SharedPreferences.Editor.() -> Unit,
    ) {
        var persistedMarkers = false
        sp.edit(commit = commit) {
            persistedMarkers = migrationState.putFreshInstallMarkersIfNeeded(this)
            block()
        }
        if (persistedMarkers) {
            migrationState.markFreshInstallMarkersPersisted()
        }
    }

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

    private val defaultUiEffectsEnabled: Boolean
        get() = defaultUiEffectsEnabled(hardwareTier)

    private val effectiveDefaultKeepWorldSceneInBackground: Boolean
        get() = deviceTierDefaults.keepWorldSceneInBackground && baseKeepWorldSceneInBackground

    fun updateDeviceTierDefaults(next: DeviceTierDefaults) {
        deviceTierDefaults = next
        if (next.tier == DeviceTier.CONSTRAINED) {
            hardwareTier = DeviceHardwareTier.CONSTRAINED
        }
    }

    fun hasPersistedKey(key: String): Boolean = sp.contains(key)

    /**
     * Evicts all cached account- and grid-scoped blobs from the in-memory [blobStore] cache.
     * Call on logout, account switch, grid switch, and `onTrimMemory` / `onLowMemory`.
     */
    fun evictBlobMemoryCache() {
        blobStore.evictMemoryCache()
    }

    internal fun cachedBlobEntryCountForTesting(): Int = blobStore.cachedEntryCount()

    var paletteKey: String
        get() = migrationState.readPaletteKey()
        set(v) = editPrefs { LayoutPackPrefsMigration.putPaletteKey(this, v) }
    var layoutKey: String
        get() = migrationState.readLayoutKey()
        set(v) = editPrefs { LayoutPackPrefsMigration.putLayoutKey(this, v) }

    var inventoryRecentsStripCollapsed: Boolean
        get() = sp.getBoolean(KEY_INVENTORY_RECENTS_STRIP_COLLAPSED, false)
        set(v) = editPrefs { putBoolean(KEY_INVENTORY_RECENTS_STRIP_COLLAPSED, v) }

    var inventorySortSystemFoldersToTop: Boolean
        get() = sp.getBoolean(KEY_INVENTORY_SORT_SYSTEM_FOLDERS_TO_TOP, true)
        set(v) = editPrefs { putBoolean(KEY_INVENTORY_SORT_SYSTEM_FOLDERS_TO_TOP, v) }

    var inventoryAlwaysSortFoldersByName: Boolean
        get() = sp.getBoolean(KEY_INVENTORY_ALWAYS_SORT_FOLDERS_BY_NAME, true)
        set(v) = editPrefs { putBoolean(KEY_INVENTORY_ALWAYS_SORT_FOLDERS_BY_NAME, v) }

    var inventoryEmptyFolderVisibility: String
        get() = sp.getString(KEY_INVENTORY_EMPTY_FOLDER_VISIBILITY, DEFAULT_INVENTORY_EMPTY_FOLDER_VISIBILITY)
            ?: DEFAULT_INVENTORY_EMPTY_FOLDER_VISIBILITY
        set(v) = editPrefs { putString(KEY_INVENTORY_EMPTY_FOLDER_VISIBILITY, v) }

    /** Persisted version 1 custom theme JSON, or empty string when using a built-in palette directly. */
    var customThemeJson: String
        get() = sp.getString(KEY_CUSTOM_THEME_JSON, "") ?: ""
        set(v) = editPrefs {
            if (v.isBlank()) remove(KEY_CUSTOM_THEME_JSON) else putString(KEY_CUSTOM_THEME_JSON, v)
        }

    /**
     * Persisted BCP-47 language tag, or empty string for System default.
     * Stored in the dedicated non-sensitive [LOCALE_PREFS_NAME] SharedPreferences file so
     * Android Auto Backup and Device Transfer can restore language choice without backing up
     * [PREFS_NAME].
     */
    var appLanguageTag: String
        get() = readAndMigrateLocaleTag(localeSp, sp)
        set(v) {
            localeSp.edit { putString(KEY_APP_LANGUAGE_TAG, v) }
            editPrefs {
                if (localeSp !== sp) {
                    remove(KEY_APP_LANGUAGE_TAG)
                }
                remove(KEY_APP_LOCALE_TAGS)
            }
        }

    /**
     * Whether in-world scripted objects (via `llGetAgentLanguage()`) may read the viewer's active
     * language. Matches Second Life's `LanguageIsPublic` setting (default `true`).
     */
    var shareLanguageWithObjects: Boolean
        get() = sp.getBoolean(KEY_SHARE_LANGUAGE_WITH_OBJECTS, true)
        set(v) = editPrefs { putBoolean(KEY_SHARE_LANGUAGE_WITH_OBJECTS, v) }

    /** Read-only legacy BCP-47 language tags key kept only for one-time migration and backup fallback. */
    val appLocaleTags: String
        get() = sp.getString(KEY_APP_LOCALE_TAGS, "") ?: ""

    /**
     * One-time sentinel recording whether any legacy stored language tag has already been
     * reconciled with platform [android.app.LocaleManager] on Android 13+ (API 33+).
     */
    var appLocaleMigratedToPlatform: Boolean
        get() = sp.getBoolean(KEY_APP_LOCALE_MIGRATED_TO_PLATFORM, false)
        set(v) = editPrefs { putBoolean(KEY_APP_LOCALE_MIGRATED_TO_PLATFORM, v) }

    /** Optional CRT scanline & subtle phosphor vignette overlay when Pip-Boy layout is active. */
    var crtEffectsEnabled: Boolean
        get() = sp.getBoolean("crt_effects_enabled", deviceTierDefaults.crtEffectsEnabled && defaultUiEffectsEnabled)
        set(v) = editPrefs { putBoolean("crt_effects_enabled", v) }

    /** Optional Liquid Glass AGSL refractive shader, frosted blur, and wave atmosphere effects. */
    var glassEffectsEnabled: Boolean
        get() = sp.getBoolean("glass_effects_enabled", deviceTierDefaults.glassEffectsEnabled && defaultUiEffectsEnabled)
        set(v) = editPrefs { putBoolean("glass_effects_enabled", v) }

    /** Semantic Large Type typography scale (18sp body / 14sp small labels across all layout packs). */
    var largeTypeEnabled: Boolean
        get() = sp.getBoolean("large_type_enabled", false)
        set(v) = editPrefs { putBoolean("large_type_enabled", v) }

    /** Compact Density Mode override applying tighter margins and list spacing across all layout packs while keeping 48dp touch targets. */
    var compactDensityEnabled: Boolean
        get() = sp.getBoolean(KEY_COMPACT_DENSITY_ENABLED, false)
        set(v) = editPrefs { putBoolean(KEY_COMPACT_DENSITY_ENABLED, v) }

    /**
     * Multi-window Desktop Floaters workspace on flat `>= 1440dp` displays. Defaults to enabled on
     * ChromeOS and desktop freeform environments, and opt-in on standard Android tablets.
     */
    var desktopFloatersEnabled: Boolean
        get() = sp.getBoolean(
            KEY_DESKTOP_FLOATERS_ENABLED,
            defaultContext?.let { ViewerDataHostBridge.isDesktopFreeformEnvironment(it) } ?: false,
        )
        set(v) = editPrefs { putBoolean(KEY_DESKTOP_FLOATERS_ENABLED, v) }

    /** Master gestures toggle; when disabled, chat triggers and explicit playback are muted while active gestures remain preserved. */
    var gesturesEnabled: Boolean
        get() = sp.getBoolean(KEY_GESTURES_ENABLED, true)
        set(v) = editPrefs { putBoolean(KEY_GESTURES_ENABLED, v) }
    var gridKey: String
        get() {
            val stored = sp.getString("grid", "agni") ?: "agni"
            if (stored != Grid.LEGACY_MOCK_KEY) return stored
            editPrefs { putString("grid", Grid.LOCAL.key) }
            return Grid.LOCAL.key
        }
        set(v) = editPrefs { putString("grid", v) }

    /**
     * Active grid cache namespace key used to isolate per-grid and per-agent cached preferences
     * (mute lists, notification center history, avatar overrides, hover heights) across grids even
     * when two grids share the same agent UUID.
     */
    @Volatile
    var activeGridCacheKey: String = canonicalGridCacheKey(gridKey)
        set(value) {
            val resolved = resolveGridScope(value)
            if (field != resolved) {
                field = resolved
                blobStore.evictMemoryCache()
            }
        }

    /**
     * Resolves a grid key (preset key, legacy `"mock"`, custom grid key, [GridCacheKey.DEFAULT],
     * or an already-derived custom [GridCacheKey]) into its canonical [GridCacheKey] namespace,
     * preferring loaded custom grid definitions when available.
     */
    fun canonicalGridCacheKey(
        gridKey: String,
        customGrids: List<Grid> = loadCustomGrids(),
    ): String {
        val clean = gridKey.trim().lowercase(Locale.US)
        if (clean.isEmpty() || clean == GridCacheKey.DEFAULT) return GridCacheKey.DEFAULT
        val custom = customGrids.firstOrNull { it.key.trim().lowercase(Locale.US) == clean }
        if (custom != null) return GridCacheKey.fromGrid(custom)
        if (customGrids.any { GridCacheKey.fromGrid(it) == clean }) return clean
        return GridCacheKey.fromIdentity(clean)
    }

    /**
     * Resolves either a raw `Grid.key` (e.g. a custom grid key) or an already-derived
     * [GridCacheKey] into a canonical, safe grid namespace key.
     */
    fun resolveGridScope(
        gridScope: String,
        customGrids: List<Grid> = loadCustomGrids(),
    ): String {
        val clean = gridScope.trim().lowercase(Locale.US)
        if (clean.isEmpty()) return GridCacheKey.DEFAULT
        val customByKey = customGrids.firstOrNull { it.key.trim().lowercase(Locale.US) == clean }
        if (customByKey != null) return GridCacheKey.fromGrid(customByKey)
        return GridCacheKey.sanitize(clean)
    }

    /**
     * Builds a collision-free canonical account scope formatted as `<gridCacheKey>_<accountHash>`
     * using [canonicalGridCacheKey] and [AccountKey.of].
     */
    fun canonicalAccountScope(
        gridKey: String,
        residentName: String,
        customGrids: List<Grid> = loadCustomGrids(),
    ): String {
        val gridCacheKey = canonicalGridCacheKey(gridKey, customGrids)
        val cleanName = residentName.trim().ifBlank { "resident" }
        val accountHash = AccountKey.of(gridCacheKey, cleanName)
        return "${gridCacheKey}_$accountHash"
    }
    var rememberedName: String
        get() = sp.getString("name", "") ?: ""
        set(v) = editPrefs { putString("name", v) }
    var remember: Boolean
        get() = sp.getBoolean("remember", true)
        set(v) = editPrefs { putBoolean("remember", v) }
    var startLocation: String
        get() = sp.getString("start", "last") ?: "last"
        set(v) = editPrefs { putString("start", v) }
    var localGridEnabled: Boolean
        get() = sp.getBoolean("local_grid_enabled", false)
        set(v) = editPrefs { putBoolean("local_grid_enabled", v) }
    var localGridShareable: Boolean
        get() = sp.getBoolean("local_grid_shareable", false)
        set(v) = editPrefs { putBoolean("local_grid_shareable", v) }

    /** Last server-synced account maturity rating wire code (`PG`, `M`, `A`), or empty when unknown, scoped per grid. */
    var lastSyncedMaturityRating: String
        get() = loadLastSyncedMaturityRating()
        set(v) = saveLastSyncedMaturityRating(v)

    fun loadLastSyncedMaturityRating(gridScope: String = activeGridCacheKey): String {
        val scope = resolveGridScope(gridScope)
        val canonicalKey = "${KEY_ACCOUNT_MATURITY_RATING_V2_PREFIX}$scope"
        if (sp.contains(canonicalKey)) {
            return sp.getString(canonicalKey, "") ?: ""
        }
        if (sp.contains(KEY_ACCOUNT_MATURITY_RATING)) {
            val legacyValue = sp.getString(KEY_ACCOUNT_MATURITY_RATING, "") ?: ""
            editPrefs {
                if (legacyValue.isNotBlank()) {
                    putString(canonicalKey, legacyValue)
                }
                remove(KEY_ACCOUNT_MATURITY_RATING)
            }
            return legacyValue
        }
        return ""
    }

    fun saveLastSyncedMaturityRating(
        rating: String,
        gridScope: String = activeGridCacheKey,
    ) {
        val scope = resolveGridScope(gridScope)
        val canonicalKey = "${KEY_ACCOUNT_MATURITY_RATING_V2_PREFIX}$scope"
        editPrefs {
            putString(canonicalKey, rating)
            if (sp.contains(KEY_ACCOUNT_MATURITY_RATING)) {
                remove(KEY_ACCOUNT_MATURITY_RATING)
            }
        }
    }
    val localGridAccessCode: String
        get() {
            secrets.get(LOCAL_GRID_ACCESS_CODE).takeIf { it.isNotBlank() }?.let { return it }
            val generated = java.security.SecureRandom().nextInt(100_000_000).toString().padStart(8, '0')
            secrets.put(LOCAL_GRID_ACCESS_CODE, generated)
            return secrets.get(LOCAL_GRID_ACCESS_CODE).takeIf { it.isNotBlank() }
                ?: throw IllegalStateException("Secure storage is unavailable for the local region invite code")
        }

    // Dynamic-sky IBL (Lumiya P3 s31 splice, design §6): the scene's IndirectLight +
    // reflections cubemap + skybox follow the resolved region sky. Default on; off
    // restores the flat-colour skybox and the legacy ambient/directional lighting.
    var dynamicSkyIbl: Boolean
        get() = sp.getBoolean("dynamic_sky_ibl", deviceTierDefaults.dynamicSkyIbl)
        set(v) = editPrefs { putBoolean("dynamic_sky_ibl", v) }

    // Shadow detail (design §6, E-3 spot shadows): the viewer's
    // RenderShadowDetail — 0 None, 1 Sun/Moon, 2 Sun/Moon + Projectors.
    // Default 2 (viewer default); spot shadows run iff >= 2. Level 1 is
    // currently a no-op in the trunk (sun shadows are a later gap).
    var shadowDetail: Int
        get() = sp.getInt("shadow_detail", deviceTierDefaults.shadowDetail)
        set(v) = editPrefs { putInt("shadow_detail", v.coerceIn(0, 2)) }

    // Glow / bloom (design §6, E-5): the viewer's RenderGlow — the bloom
    // post-processing effect. Default on (viewer default); off restores
    // the post-processing-off view (materials already output display-ready
    // colour, so nothing else changes).
    var glowOn: Boolean
        get() = sp.getBoolean("glow_on", deviceTierDefaults.glowOn)
        set(v) = editPrefs { putBoolean("glow_on", v) }

    /** Show projected in-world `llSetText` object hover text labels over the 3D viewport. */
    var showHoverText: Boolean
        get() = sp.getBoolean("show_hover_text", true)
        set(v) = editPrefs { putBoolean("show_hover_text", v) }

    /** Show projected nearby avatar nameplates over the 3D viewport (still gated by RLVa `shownames`). */
    var showAvatarNameplates: Boolean
        get() = avatarNameplateMode.isEnabled
        set(v) = setLegacyShowAvatarNameplates(v)

    /** Show fading in-world overhead chat bubbles above speaking avatars (separate from Android OS IM notification bubbles). */
    var showChatBubbles: Boolean
        get() = sp.getBoolean(KEY_SHOW_CHAT_BUBBLES, true)
        set(v) = editPrefs { putBoolean(KEY_SHOW_CHAT_BUBBLES, v) }

    /** Opacity (`0.40f..1.00f`) of translucent in-world overhead chat bubbles. */
    var chatBubbleOpacity: Float
        get() = sp.getFloat(KEY_CHAT_BUBBLE_OPACITY, DEFAULT_CHAT_BUBBLE_OPACITY)
            .coerceIn(MIN_CHAT_BUBBLE_OPACITY, MAX_CHAT_BUBBLE_OPACITY)
        set(v) = editPrefs {
            putFloat(KEY_CHAT_BUBBLE_OPACITY, v.coerceIn(MIN_CHAT_BUBBLE_OPACITY, MAX_CHAT_BUBBLE_OPACITY))
        }

    /** Display duration in seconds (`5`, `12`, or `20`) before an in-world overhead chat bubble fades out. */
    var chatBubbleFadeSeconds: Int
        get() = sanitizeChatBubbleFadeSeconds(
            sp.getInt(KEY_CHAT_BUBBLE_FADE_SECONDS, DEFAULT_CHAT_BUBBLE_FADE_SECONDS),
        )
        set(v) = editPrefs {
            putInt(KEY_CHAT_BUBBLE_FADE_SECONDS, sanitizeChatBubbleFadeSeconds(v))
        }

    /** Also show in-world overhead chat bubbles above speaking scripted objects when overhead chat bubbles are enabled. */
    var showObjectChatBubbles: Boolean
        get() = sp.getBoolean(KEY_SHOW_OBJECT_CHAT_BUBBLES, false)
        set(v) = editPrefs { putBoolean(KEY_SHOW_OBJECT_CHAT_BUBBLES, v) }

    /** Render 3D and minimap parcel property boundary lines (`ParcelOverlay` west/south flags). */
    var showPropertyLines: Boolean
        get() = sp.getBoolean("show_property_lines", false)
        set(v) = editPrefs { putBoolean("show_property_lines", v) }

    /** Tint 3D terrain and minimap parcels by land ownership category. */
    var showLandOwners: Boolean
        get() = sp.getBoolean("show_land_owners", false)
        set(v) = editPrefs { putBoolean("show_land_owners", v) }

    /** Visibility mode for 40m 3D parcel ban-line fences (`hide`, `collision`, `proximity`). */
    var banLineMode: BanLineMode
        get() = BanLineMode.byKey(sp.getString("ban_line_mode", BanLineMode.HIDE.key))
        set(v) = editPrefs { putString("ban_line_mode", v.key) }

    /** Persisted manual toggle for the unified Privacy Shield (recording auto-activation is never persisted). */
    var privacyShieldManualEnabled: Boolean
        get() = sp.getBoolean(KEY_PRIVACY_SHIELD_MANUAL_ENABLED, false)
        set(v) = editPrefs { putBoolean(KEY_PRIVACY_SHIELD_MANUAL_ENABLED, v) }

    /** Persisted toggle for Pocket 3D-Off mode (unmounts 3D viewport and pauses scene downloads). */
    var pocketModeEnabled: Boolean
        get() = sp.getBoolean(KEY_POCKET_MODE_ENABLED, false)
        set(v) = editPrefs { putBoolean(KEY_POCKET_MODE_ENABLED, v) }

    /** Broadcast a neutral forward `(2.5, 0.0, 0.0)` LookAt target instead of live camera focus. */
    var hideLookAtFromOthers: Boolean
        get() = sp.getBoolean(KEY_LOOKAT_HIDE_FROM_OTHERS, false)
        set(v) = editPrefs { putBoolean(KEY_LOOKAT_HIDE_FROM_OTHERS, v) }

    /** Suppress all outgoing `ViewerEffect` `EffectLookAt` packets. */
    var dontSendAnyLookAt: Boolean
        get() = sp.getBoolean(KEY_LOOKAT_DONT_SEND_ANY, false)
        set(v) = editPrefs { putBoolean(KEY_LOOKAT_DONT_SEND_ANY, v) }

    /** Project nearby avatar LookAt targets as color-coded 2D crosshairs over the 3D viewport. */
    var showLookAtCrosshairs: Boolean
        get() = sp.getBoolean(KEY_LOOKAT_SHOW_CROSSHAIRS, false)
        set(v) = editPrefs { putBoolean(KEY_LOOKAT_SHOW_CROSSHAIRS, v) }

    /** Show resident names under projected LookAt crosshairs (gated by Privacy Shield and RLVa). */
    var showLookAtNames: Boolean
        get() = sp.getBoolean(KEY_LOOKAT_SHOW_NAMES, true)
        set(v) = editPrefs { putBoolean(KEY_LOOKAT_SHOW_NAMES, v) }

    /** Hide the resident's own LookAt crosshair reticle. */
    var hideOwnLookAtCrosshair: Boolean
        get() = sp.getBoolean(KEY_LOOKAT_HIDE_OWN, true)
        set(v) = editPrefs { putBoolean(KEY_LOOKAT_HIDE_OWN, v) }

    /** Draw faint dashed sightlines from source avatars to their projected LookAt crosshairs. */
    var showLookAtLines: Boolean
        get() = sp.getBoolean(KEY_LOOKAT_SHOW_LINES, false)
        set(v) = editPrefs { putBoolean(KEY_LOOKAT_SHOW_LINES, v) }

    /** Privacy toggle controlling Android AppSearch indexing of landmarks, friends, and outfits. */
    var systemSearchIndexingEnabled: Boolean
        get() = sp.getBoolean(KEY_SYSTEM_SEARCH_INDEXING_ENABLED, deviceTierDefaults.systemSearchIndexingEnabled)
        set(v) = editPrefs { putBoolean(KEY_SYSTEM_SEARCH_INDEXING_ENABLED, v) }

    /**
     * Privacy toggle controlling whether allowlisted non-secret viewer settings are staged for
     * Android Auto Backup and Device-to-Device Transfer. Manual SAF export/restore is unaffected.
     */
    var autoBackupSettingsEnabled: Boolean
        get() = sp.getBoolean(KEY_AUTO_BACKUP_SETTINGS_ENABLED, true)
        set(v) = editPrefs { putBoolean(KEY_AUTO_BACKUP_SETTINGS_ENABLED, v) }

    var antiAliasingMode: AntiAliasingMode
        get() = AntiAliasingMode.byKey(sp.getString("anti_aliasing_mode", deviceTierDefaults.antiAliasingModeKey))
        set(v) = editPrefs { putString("anti_aliasing_mode", v.key) }

    var ssaoQuality: SsaoQuality
        get() = SsaoQuality.byKey(sp.getString("ssao_quality", deviceTierDefaults.ssaoQualityKey))
        set(v) = editPrefs { putString("ssao_quality", v.key) }

    var ssrEnabled: Boolean
        get() = sp.getBoolean("ssr_enabled", false)
        set(v) = editPrefs { putBoolean("ssr_enabled", v) }

    // Interior bounce light + adaptive exposure (Afterlight study,
    // core/scene/InteriorLight.kt): preset-driven, off at Mid and below.
    var bounceLightLevel: Int
        get() = sp.getInt("bounce_light_level", app.linkpoint.core.scene.BOUNCE_LIGHT_DEFAULT)
        set(v) = editPrefs { putInt("bounce_light_level", v.coerceIn(0, 2)) }

    var adaptiveExposure: Boolean
        get() = sp.getBoolean("adaptive_exposure", app.linkpoint.core.scene.ADAPTIVE_EXPOSURE_DEFAULT)
        set(v) = editPrefs { putBoolean("adaptive_exposure", v) }

    // Object-media auto-play (design §6, Phase 5 playback): the viewer's
    // ParcelMediaAutoPlayEnable (S32, default 1 — 0 no autoplay, 1 autoplay,
    // 2 ask; the trunk reads it as a boolean, on for 1 and 2) and
    // MediaTentativeAutoPlay (default 1). Playback starts only when the
    // entry's auto_play AND both of these are on (isAutoPlayable).
    var mediaAutoPlayEnable: Boolean
        get() = sp.getBoolean("media_auto_play_enable", true)
        set(v) = editPrefs { putBoolean("media_auto_play_enable", v) }
    var mediaTentativeAutoPlay: Boolean
        get() = sp.getBoolean("media_tentative_auto_play", true)
        set(v) = editPrefs { putBoolean("media_tentative_auto_play", v) }

    /** A random id for this install, hashed into the login's id0/mac fields. */
    val deviceId: String
        get() = sp.getString("device", null) ?: UUID.randomUUID().toString().also { editPrefs { putString("device", it) } }

    /** Serialized custom camera snap angle (`yawOffset|pitch|distance|decouples`), or empty if unset. */
    var customCameraSnapRaw: String
        get() = sp.getString("custom_camera_snap", "").orEmpty()
        set(v) = editPrefs { putString("custom_camera_snap", v) }

    companion object {
        private const val LOCAL_GRID_ACCESS_CODE = "local_grid_access_code"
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
        const val PREFS_NAME = "linkpoint"
        const val LOCALE_PREFS_NAME = "locale_prefs"
        const val BLOB_STORE_DIR_NAME = "prefs_blobs"

        /**
         * Maximum UTF-8 byte length accepted for a cached mute list payload (512 KiB).
         * Payloads exceeding this cap are rejected so raw mute text cannot grow unbounded
         * on disk or in JVM heap, and any stale entry for that agent is removed so the next
         * login fetches a fresh copy from the simulator without an LLCRC mismatch.
         */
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
        const val KEY_SYSTEM_SEARCH_INDEXING_ENABLED = "system_search_indexing_enabled"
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

        /** Tri-state notification tone sentinel representing an explicitly silent channel. */
        const val NOTIFICATION_TONE_SILENT = "silent"

        /** Total RAM threshold (4 GiB) below which background 3D world retention defaults to off. */
        const val KEEP_WORLD_IN_BACKGROUND_MIN_RAM_BYTES: Long = 4L * 1024L * 1024L * 1024L

        /**
         * Pure-Kotlin memory-tier resolver for [keepWorldSceneInBackground].
         * Returns `false` on low-RAM devices or devices with under 4 GiB total RAM, otherwise `true`.
         */
        fun resolveDefaultKeepWorldSceneInBackground(
            isLowRamDevice: Boolean,
            totalMemBytes: Long,
        ): Boolean = !isLowRamDevice && (totalMemBytes <= 0L || totalMemBytes >= KEEP_WORLD_IN_BACKGROUND_MIN_RAM_BYTES)

        fun resolveDefaultKeepWorldSceneInBackground(context: Context): Boolean {
            val am = context.getSystemService(ActivityManager::class.java) ?: return true
            val memInfo = ActivityManager.MemoryInfo()
            am.getMemoryInfo(memInfo)
            return resolveDefaultKeepWorldSceneInBackground(
                isLowRamDevice = am.isLowRamDevice,
                totalMemBytes = memInfo.totalMem,
            )
        }

        /** Returns `true` when [uri] represents the explicit silent notification tone sentinel. */
        fun isSilentNotificationTone(uri: String?): Boolean = uri?.trim().equals(NOTIFICATION_TONE_SILENT, ignoreCase = true)

        /**
         * Normalizes a notification tone selection into its tri-state representation:
         * `null` for Default (absent/blank), [NOTIFICATION_TONE_SILENT] for Silent, or a trimmed custom URI.
         */
        fun normalizeNotificationToneUri(uri: String?): String? {
            val clean = uri?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            return if (clean.equals(NOTIFICATION_TONE_SILENT, ignoreCase = true)) {
                NOTIFICATION_TONE_SILENT
            } else {
                clean
            }
        }

        internal fun readAndMigrateLocaleTag(
            localeSp: SharedPreferences,
            legacySp: SharedPreferences,
        ): String {
            if (localeSp.contains(KEY_APP_LANGUAGE_TAG)) {
                return localeSp.getString(KEY_APP_LANGUAGE_TAG, "") ?: ""
            }
            if (localeSp === legacySp) {
                return ""
            }
            val legacyCanonical = legacySp.getString(KEY_APP_LANGUAGE_TAG, "").orEmpty()
            val legacyRaw = legacyCanonical.ifBlank {
                legacySp.getString(KEY_APP_LOCALE_TAGS, "").orEmpty()
            }
            if (legacyRaw.isNotBlank()) {
                val migrated = ViewerDataHostBridge.normalizeStoredLanguageTag(legacyRaw)
                localeSp.edit { putString(KEY_APP_LANGUAGE_TAG, migrated) }
                legacySp.edit {
                    remove(KEY_APP_LANGUAGE_TAG)
                    remove(KEY_APP_LOCALE_TAGS)
                }
                return migrated
            }
            return ""
        }

        fun readAppLanguageTag(context: Context): String {
            val localeSp = context.getSharedPreferences(LOCALE_PREFS_NAME, Context.MODE_PRIVATE)
            val legacySp = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val tag = readAndMigrateLocaleTag(localeSp, legacySp)
            return ViewerDataHostBridge.normalizeStoredLanguageTag(tag)
        }

        fun countAffectedSavedAccountsForCustomGrid(
            grid: Grid,
            customGrids: List<Grid>,
            savedAccounts: List<SavedAccountProfile>,
        ): Int {
            val cleanKey = grid.key.trim().lowercase(Locale.ROOT)
            if (cleanKey.isEmpty()) return 0
            val gridScope = GridCacheKey.fromGrid(grid)
            val remainingCustomGrids = customGrids.filterNot { it.key.trim().lowercase(Locale.ROOT) == cleanKey }
            val gridScopeInUse = remainingCustomGrids.any { GridCacheKey.fromGrid(it) == gridScope } ||
                Grid.ALL.any { GridCacheKey.fromGrid(it) == gridScope }
            return savedAccounts.count { profile ->
                val profileGrid = profile.gridKey.trim().lowercase(Locale.ROOT)
                if (gridScopeInUse) {
                    profileGrid == cleanKey && cleanKey != gridScope
                } else {
                    val profileCanonical = when {
                        profileGrid.isEmpty() || profileGrid == GridCacheKey.DEFAULT -> GridCacheKey.DEFAULT

                        else -> customGrids.firstOrNull { it.key.trim().lowercase(Locale.ROOT) == profileGrid }
                            ?.let { GridCacheKey.fromGrid(it) }
                            ?: if (customGrids.any { GridCacheKey.fromGrid(it) == profileGrid }) {
                                profileGrid
                            } else {
                                GridCacheKey.fromIdentity(profileGrid)
                            }
                    }
                    profileGrid == cleanKey || profileCanonical == gridScope
                }
            }
        }
    }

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

    /** Enable Firestorm/Linkpoint LSL Client Bridge auto-connect (default true). */
    var lslBridgeEnabled: Boolean
        get() = sp.getBoolean("lsl_bridge_enabled", true)
        set(v) = editPrefs { putBoolean("lsl_bridge_enabled", v) }

    /** Enable high-altitude Flight Assist boost above 200m up to 4096m (default false). */
    var lslBridgeFlightAssistEnabled: Boolean
        get() = sp.getBoolean("lsl_bridge_flight_assist_enabled", false)
        set(v) = editPrefs { putBoolean("lsl_bridge_flight_assist_enabled", v) }

    /** Enable anti-push MoveLock anchoring over the LSL bridge (default false). */
    var lslBridgeMoveLockEnabled: Boolean
        get() = sp.getBoolean("lsl_bridge_movelock_enabled", false)
        set(v) = editPrefs { putBoolean("lsl_bridge_movelock_enabled", v) }

    /** Temporarily release MoveLock while intentional directional movement occurs (default true). */
    var lslBridgeMoveLockAutoRelease: Boolean
        get() = sp.getBoolean("lsl_bridge_movelock_auto_release", true)
        set(v) = editPrefs { putBoolean("lsl_bridge_movelock_auto_release", v) }

    fun loadLslBridgeConfig(): app.linkpoint.core.tools.LslBridgeConfig = app.linkpoint.core.tools.LslBridgeConfig(
        enabled = lslBridgeEnabled,
        flightAssistEnabled = lslBridgeFlightAssistEnabled,
        moveLockEnabled = lslBridgeMoveLockEnabled,
        moveLockAutoRelease = lslBridgeMoveLockAutoRelease,
    ).normalized()

    /** Unified in-world Lag Meter pill and expandable Statistics HUD toggled from World Tools. */
    var showLagMeter: Boolean
        get() = sp.getBoolean("show_lag_meter", false)
        set(v) = editPrefs { putBoolean("show_lag_meter", v) }

    /** Controls whether World 3D HUD overlays render plain-language labels or raw technical telemetry. */
    var telemetryVerbosity: TelemetryVerbosity
        get() = TelemetryVerbosity.fromKey(sp.getString(KEY_TELEMETRY_VERBOSITY, TelemetryVerbosity.SIMPLE.storageKey))
        set(v) = editPrefs { putString(KEY_TELEMETRY_VERBOSITY, v.storageKey) }

    /** Controls self avatar and attachment visibility when camera is in Mouselook mode. */
    var mouselookSelfVisibility: MouselookSelfVisibility
        get() {
            val raw = sp.getString("mouselook_self_visibility", null)
            if (raw != null) return MouselookSelfVisibility.fromKey(raw)
            if (sp.contains("hide_self_in_mouselook")) {
                return if (sp.getBoolean("hide_self_in_mouselook", true)) {
                    MouselookSelfVisibility.HIDE_ALL
                } else {
                    MouselookSelfVisibility.SHOW_ALL
                }
            }
            return MouselookSelfVisibility.HIDE_ALL
        }
        set(v) = editPrefs {
            putString("mouselook_self_visibility", v.storageKey)
            putBoolean("hide_self_in_mouselook", v != MouselookSelfVisibility.SHOW_ALL)
        }

    /** Legacy boolean accessor kept for backward compatibility; prefer [mouselookSelfVisibility]. */
    var hideSelfInMouselook: Boolean
        get() = mouselookSelfVisibility != MouselookSelfVisibility.SHOW_ALL
        set(v) {
            mouselookSelfVisibility = if (v) MouselookSelfVisibility.HIDE_ALL else MouselookSelfVisibility.SHOW_ALL
        }

    /** Controls whether worn HUD attachments remain visible and interactive while in Mouselook. */
    var showHudsInMouselook: Boolean
        get() = sp.getBoolean("show_huds_in_mouselook", false)
        set(v) = editPrefs { putBoolean("show_huds_in_mouselook", v) }

    /**
     * ID of the latest unacknowledged fatal/native crash report awaiting user review on LoginScreen.
     * Written via [setUnacknowledgedCrashIdSync] (`commit = true`) inside `UncaughtExceptionHandler` so
     * it is guaranteed to flush before the OS terminates the crashing process.
     */
    val unacknowledgedCrashId: String?
        get() = sp.getString("bug_unacknowledged_crash_id", null)?.takeIf { it.isNotBlank() }

    /**
     * Async update using `apply()` for normal UI and background-worker paths.
     * Reserve [setUnacknowledgedCrashIdSync] (`commit = true`) strictly for the dying
     * `UncaughtExceptionHandler` path so the UI thread never blocks on disk flushes.
     */
    fun setUnacknowledgedCrashId(reportId: String?) {
        val normalized = reportId?.takeIf { it.isNotBlank() }
        if (normalized == unacknowledgedCrashId) return
        editPrefs {
            if (normalized == null) {
                remove("bug_unacknowledged_crash_id")
            } else {
                putString("bug_unacknowledged_crash_id", normalized)
            }
        }
    }

    @android.annotation.SuppressLint("ApplySharedPref")
    fun setUnacknowledgedCrashIdSync(reportId: String?) {
        editPrefs(commit = true) {
            if (reportId.isNullOrBlank()) {
                remove("bug_unacknowledged_crash_id")
            } else {
                putString("bug_unacknowledged_crash_id", reportId)
            }
        }
    }

    /** Load the cached pipe-delimited mute list and CRC for [agentId] on [gridScope], or null when uncached. */
    fun loadCachedMuteList(agentId: UUID, gridScope: String = activeGridCacheKey): app.linkpoint.core.model.CachedMuteList? {
        val scope = resolveGridScope(gridScope)
        val rawKey = "mute_raw_${scope}_$agentId"
        val crcKey = "mute_crc_${scope}_$agentId"
        if (blobStore.isFileBacked) {
            val blobScope = "${scope}_$agentId"
            val stored = blobStore.read(PrefsBlobNamespace.MUTE_LIST, blobScope)
            if (stored != null) {
                if (sp.contains(rawKey) || sp.contains(crcKey)) {
                    editPrefs {
                        remove(rawKey)
                        remove(crcKey)
                        if (sp.contains("last_mute_crc")) {
                            remove("last_mute_crc")
                        }
                    }
                }
                val decoded = CachedMuteListPayload.decode(stored) ?: return null
                if (decoded.raw.toByteArray(Charsets.UTF_8).size > MAX_CACHED_MUTE_LIST_BYTES) {
                    val _ = blobStore.delete(PrefsBlobNamespace.MUTE_LIST, blobScope)
                    return null
                }
                return app.linkpoint.core.model.CachedMuteList(decoded.raw, decoded.crc and 0xFFFFFFFFL)
            }
            if (!sp.contains(rawKey) && !sp.contains(crcKey)) return null
            val raw = sp.getString(rawKey, "") ?: ""
            val crc = sp.getLong(crcKey, app.linkpoint.core.model.MuteListCodec.crc32(raw)) and 0xFFFFFFFFL
            if (raw.toByteArray(Charsets.UTF_8).size > MAX_CACHED_MUTE_LIST_BYTES) {
                editPrefs {
                    remove(rawKey)
                    remove(crcKey)
                    if (sp.contains("last_mute_crc")) {
                        remove("last_mute_crc")
                    }
                }
                return null
            }
            val encoded = CachedMuteListPayload.encode(raw, crc)
            if (blobStore.write(PrefsBlobNamespace.MUTE_LIST, blobScope, encoded)) {
                editPrefs {
                    remove(rawKey)
                    remove(crcKey)
                    if (sp.contains("last_mute_crc")) {
                        remove("last_mute_crc")
                    }
                }
            }
            return app.linkpoint.core.model.CachedMuteList(raw, crc)
        }
        if (!sp.contains(rawKey) && !sp.contains(crcKey)) return null
        val raw = sp.getString(rawKey, "") ?: ""
        if (raw.toByteArray(Charsets.UTF_8).size > MAX_CACHED_MUTE_LIST_BYTES) {
            editPrefs {
                remove(rawKey)
                remove(crcKey)
            }
            return null
        }
        val crc = sp.getLong(crcKey, app.linkpoint.core.model.MuteListCodec.crc32(raw)) and 0xFFFFFFFFL
        return app.linkpoint.core.model.CachedMuteList(raw, crc)
    }

    /**
     * Persist the pipe-delimited mute list text and its `LLCRC` for [agentId] on [gridScope].
     * Payloads exceeding [MAX_CACHED_MUTE_LIST_BYTES] UTF-8 bytes are rejected and any previously
     * cached mute list for `(gridScope, agentId)` is removed to avoid unbounded storage or CRC drift.
     */
    fun saveCachedMuteList(agentId: UUID, rawText: String, crc: Long, gridScope: String = activeGridCacheKey) {
        val scope = resolveGridScope(gridScope)
        val rawKey = "mute_raw_${scope}_$agentId"
        val crcKey = "mute_crc_${scope}_$agentId"
        val u32 = crc and 0xFFFFFFFFL
        val oversized = rawText.toByteArray(Charsets.UTF_8).size > MAX_CACHED_MUTE_LIST_BYTES
        if (blobStore.isFileBacked) {
            val blobScope = "${scope}_$agentId"
            if (oversized) {
                val _ = blobStore.delete(PrefsBlobNamespace.MUTE_LIST, blobScope)
                if (sp.contains(rawKey) || sp.contains(crcKey) || sp.contains("last_mute_crc")) {
                    editPrefs {
                        remove(rawKey)
                        remove(crcKey)
                        if (sp.contains("last_mute_crc")) {
                            remove("last_mute_crc")
                        }
                    }
                }
                return
            }
            val encoded = CachedMuteListPayload.encode(rawText, u32)
            if (blobStore.write(PrefsBlobNamespace.MUTE_LIST, blobScope, encoded)) {
                if (sp.contains(rawKey) || sp.contains(crcKey) || sp.contains("last_mute_crc")) {
                    editPrefs {
                        remove(rawKey)
                        remove(crcKey)
                        if (sp.contains("last_mute_crc")) {
                            remove("last_mute_crc")
                        }
                    }
                }
            }
            return
        }
        if (oversized) {
            if (sp.contains(rawKey) || sp.contains(crcKey) || sp.contains("last_mute_crc")) {
                editPrefs {
                    remove(rawKey)
                    remove(crcKey)
                    if (sp.contains("last_mute_crc")) {
                        remove("last_mute_crc")
                    }
                }
            }
            return
        }
        editPrefs {
            putString(rawKey, rawText)
            putLong(crcKey, u32)
            if (sp.contains("last_mute_crc")) {
                remove("last_mute_crc")
            }
        }
    }

    /** [app.linkpoint.core.model.MuteCacheStore] backed by SharedPreferences, isolated per active grid. */
    val muteCacheStore: app.linkpoint.core.model.MuteCacheStore = object : app.linkpoint.core.model.MuteCacheStore {
        override fun load(agentId: UUID) = loadCachedMuteList(agentId)
        override fun save(agentId: UUID, rawText: String, crc: Long) = saveCachedMuteList(agentId, rawText, crc)
    }

    /** Load persisted per-agent Notification Center items and Do Not Disturb state for [gridScope]. */
    fun loadNotifications(agentId: UUID, gridScope: String = activeGridCacheKey): app.linkpoint.core.model.PersistedNotifications? {
        val scope = resolveGridScope(gridScope)
        val raw = sp.getString("notifications_${scope}_$agentId", null) ?: return null
        return app.linkpoint.core.model.NotificationCodec.decode(raw)
    }

    /** Persist per-agent Notification Center items (capped at 200) and Do Not Disturb state for [gridScope]. */
    fun saveNotifications(agentId: UUID, state: app.linkpoint.core.model.PersistedNotifications, gridScope: String = activeGridCacheKey) {
        val scope = resolveGridScope(gridScope)
        val encoded = app.linkpoint.core.model.NotificationCodec.encode(state)
        editPrefs { putString("notifications_${scope}_$agentId", encoded) }
    }

    /** [app.linkpoint.core.model.NotificationStore] backed by SharedPreferences. */
    val notificationStore: app.linkpoint.core.model.NotificationStore = object : app.linkpoint.core.model.NotificationStore {
        override fun load(agentId: UUID) = loadNotifications(agentId)
        override fun save(agentId: UUID, state: app.linkpoint.core.model.PersistedNotifications) = saveNotifications(agentId, state)
    }

    /**
     * Purges ephemeral per-grid session caches (`mute_raw_*`, `mute_crc_*`, `last_mute_crc`,
     * `notifications_*`, `cached_favorites_*`, `outfit_metadata_v1_*`, `recent_people_v1_*`,
     * `recent_teleports_*`) for [gridCacheKey] only (covering both canonical and legacy key
     * variants) while preserving shared app preferences, credentials, ToS flags, and user-authored
     * settings.
     */
    fun clearGridSessionCaches(gridCacheKey: String) {
        synchronized(blobMigrationLock) {
            val customGrids = loadCustomGrids()
            val canonicalScope = resolveGridScope(gridCacheKey, customGrids)
            val rawLower = gridCacheKey.trim().lowercase(Locale.US)
            val scopes = buildSet {
                add(canonicalScope)
                if (rawLower.isNotEmpty()) {
                    add(ChatLogStore.sanitizeKey(rawLower))
                }
                if (canonicalScope == Grid.LOCAL.key) {
                    add(Grid.LEGACY_MOCK_KEY)
                }
                for (g in customGrids) {
                    val gKey = g.key.trim().lowercase(Locale.US)
                    if (GridCacheKey.fromGrid(g) == canonicalScope || gKey == rawLower) {
                        add(ChatLogStore.sanitizeKey(gKey))
                        add(GridCacheKey.fromIdentity(gKey))
                    }
                }
            }
            if (blobStore.isFileBacked) {
                val _ = blobStore.deleteByGridScopes(scopes, setOf(PrefsBlobNamespace.MUTE_LIST))
            }
            val keysToRemove = sp.all.keys.filter { storedKey ->
                storedKey == "last_mute_crc" ||
                    matchesFixedSuffixScopedKey(storedKey, "mute_raw_", scopes) ||
                    matchesFixedSuffixScopedKey(storedKey, "mute_crc_", scopes) ||
                    matchesFixedSuffixScopedKey(storedKey, "notifications_", scopes) ||
                    matchesFixedSuffixScopedKey(storedKey, "cached_favorites_", scopes) ||
                    matchesAccountScopedKey(storedKey, KEY_OUTFIT_METADATA_PREFIX, scopes) ||
                    matchesAccountScopedKey(storedKey, KEY_RECENT_PEOPLE_V1_PREFIX, scopes) ||
                    scopes.any { scope ->
                        storedKey == "recent_teleports_$scope" ||
                            storedKey == "${KEY_ACCOUNT_MATURITY_RATING_V2_PREFIX}$scope"
                    }
            }
            if (keysToRemove.isEmpty()) return
            editPrefs {
                for (k in keysToRemove) {
                    remove(k)
                }
            }
        }
    }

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

    /**
     * Purges ephemeral session caches (`mute_raw_*`, `mute_crc_*`, `last_mute_crc`,
     * `notifications_*`, `cached_favorites_*`, `outfit_metadata_v1_*`, `recent_people_v1_*`,
     * `recent_teleports_*`) across ALL grids while preserving shared app preferences, credentials,
     * ToS flags, and user-authored settings.
     */
    fun clearAllGridSessionCaches() {
        synchronized(blobMigrationLock) {
            if (blobStore.isFileBacked) {
                val _ = blobStore.deleteAll(setOf(PrefsBlobNamespace.MUTE_LIST))
            }
            val keysToRemove = sp.all.keys.filter { storedKey ->
                storedKey == "last_mute_crc" ||
                    storedKey == KEY_ACCOUNT_MATURITY_RATING ||
                    storedKey.startsWith(KEY_ACCOUNT_MATURITY_RATING_V2_PREFIX) ||
                    storedKey.startsWith("mute_raw_") ||
                    storedKey.startsWith("mute_crc_") ||
                    storedKey.startsWith("notifications_") ||
                    storedKey.startsWith("cached_favorites_") ||
                    storedKey.startsWith(KEY_OUTFIT_METADATA_PREFIX) ||
                    storedKey.startsWith(KEY_RECENT_PEOPLE_V1_PREFIX) ||
                    storedKey.startsWith("recent_teleports_")
            }
            if (keysToRemove.isEmpty()) return
            editPrefs {
                for (k in keysToRemove) {
                    remove(k)
                }
            }
        }
    }

    /**
     * Background compaction pass that migrates any remaining legacy heavy blob keys
     * (`mute_raw_*`, `mute_crc_*`, `asset_blacklist_v1_*`, `contact_sets_v1_*`, `contacts_v2_*`,
     * `parcel_venue_profiles_v1_*`) out of `linkpoint` [SharedPreferences] into atomic scoped
     * files under [blobStore] without populating the in-memory cache.
     *
     * Legacy keys are deleted from [sp] only after their corresponding atomic file write succeeds.
     * Safe to invoke from a background dispatcher during startup.
     */
    fun migrateLegacyBlobsToFiles(): Int {
        if (!blobStore.isFileBacked) return 0
        return synchronized(blobMigrationLock) {
            val snapshot = sp.all
            if (snapshot.isEmpty()) return 0

            val keysToRemove = LinkedHashSet<String>()
            var migratedCount = 0

            // 1. Pair up mute_raw_* and mute_crc_* keys by "<scope>_<agentId>".
            val muteSuffixes = LinkedHashSet<String>()
            for (key in snapshot.keys) {
                when {
                    key.startsWith("mute_raw_") && key.length > "mute_raw_".length ->
                        muteSuffixes += key.substring("mute_raw_".length)

                    key.startsWith("mute_crc_") && key.length > "mute_crc_".length ->
                        muteSuffixes += key.substring("mute_crc_".length)
                }
            }
            var anyMuteWriteFailed = false
            for (suffix in muteSuffixes) {
                val rawKey = "mute_raw_$suffix"
                val crcKey = "mute_crc_$suffix"
                val hasRaw = sp.contains(rawKey)
                val hasCrc = sp.contains(crcKey)
                if (!hasRaw && !hasCrc) continue
                val raw = if (hasRaw) sp.getString(rawKey, null) ?: "" else ""
                val crcVal = if (hasCrc && snapshot[crcKey] is Long) {
                    runCatching { sp.getLong(crcKey, 0L) }.getOrNull()
                } else {
                    null
                }
                val crc = (crcVal ?: app.linkpoint.core.model.MuteListCodec.crc32(raw)) and 0xFFFFFFFFL
                if (raw.toByteArray(Charsets.UTF_8).size > MAX_CACHED_MUTE_LIST_BYTES) {
                    if (hasRaw) keysToRemove += rawKey
                    if (hasCrc) keysToRemove += crcKey
                    continue
                }
                if (blobStore.hasEntry(PrefsBlobNamespace.MUTE_LIST, suffix)) {
                    if (hasRaw) keysToRemove += rawKey
                    if (hasCrc) keysToRemove += crcKey
                    continue
                }
                val encoded = CachedMuteListPayload.encode(raw, crc)
                if (blobStore.write(PrefsBlobNamespace.MUTE_LIST, suffix, encoded, populateCache = false)) {
                    if (hasRaw) keysToRemove += rawKey
                    if (hasCrc) keysToRemove += crcKey
                    migratedCount++
                } else {
                    anyMuteWriteFailed = true
                }
            }
            if (!anyMuteWriteFailed && sp.contains("last_mute_crc") && muteSuffixes.isNotEmpty()) {
                keysToRemove += "last_mute_crc"
            }

            // 2. Migrate allowlisted JSON blob families.
            for ((key, value) in snapshot) {
                if (value !is String) continue
                val match = PrefsBlobNamespace.fromBackupKey(key) ?: continue
                if (!sp.contains(key)) continue
                val liveValue = sp.getString(key, null) ?: continue
                val (namespace, scopeKey) = match
                if (blobStore.hasEntry(namespace, scopeKey)) {
                    keysToRemove += key
                    continue
                }
                if (blobStore.write(namespace, scopeKey, liveValue, populateCache = false)) {
                    keysToRemove += key
                    migratedCount++
                }
            }

            if (keysToRemove.isNotEmpty()) {
                editPrefs {
                    for (key in keysToRemove) {
                        remove(key)
                    }
                }
            }
            migratedCount
        }
    }

    /** Total disk cache cap across sounds, streaming, textures, meshes/assets, & downloads (256 MB .. 100 GB). */
    var cacheTotalLimitMb: Int
        get() = sp.getInt("cache_total_limit_mb", deviceTierDefaults.cacheTotalLimitMb)
            .coerceIn(AssetCacheManager.MIN_TOTAL_CACHE_MB, AssetCacheManager.MAX_TOTAL_CACHE_MB)
        set(v) = editPrefs {
            putInt(
                "cache_total_limit_mb",
                v.coerceIn(AssetCacheManager.MIN_TOTAL_CACHE_MB, AssetCacheManager.MAX_TOTAL_CACHE_MB),
            )
        }

    /** Whether caches are stored in app-private external cache dir (`context.externalCacheDir`) instead of internal cache. */
    var cacheLocationExternal: Boolean
        get() = sp.getBoolean("cache_location_external", false)
        set(v) = editPrefs { putBoolean("cache_location_external", v) }

    fun isCacheBucketEnabled(bucket: CacheBucket): Boolean = sp.getBoolean("cache_bucket_${bucket.dirName}", true)

    fun setCacheBucketEnabled(bucket: CacheBucket, enabled: Boolean) {
        editPrefs { putBoolean("cache_bucket_${bucket.dirName}", enabled) }
    }

    /** Automatic background purging of older cached assets when disk thresholds are reached. */
    var cacheAutoPurgeEnabled: Boolean
        get() = sp.getBoolean("cache_auto_purge_enabled", true)
        set(v) = editPrefs { putBoolean("cache_auto_purge_enabled", v) }

    /** Minimum free disk space headroom (in MiB) preserved before auto-purging older cached assets. */
    var cacheMinFreeDiskMb: Int
        get() = sp.getInt("cache_min_free_disk_mb", app.linkpoint.core.cache.DiskSpacePolicy.DEFAULT_MIN_FREE_DISK_MB)
            .coerceIn(
                app.linkpoint.core.cache.DiskSpacePolicy.MIN_FREE_DISK_MB,
                app.linkpoint.core.cache.DiskSpacePolicy.MAX_FREE_DISK_MB,
            )
        set(v) = editPrefs {
            putInt(
                "cache_min_free_disk_mb",
                v.coerceIn(
                    app.linkpoint.core.cache.DiskSpacePolicy.MIN_FREE_DISK_MB,
                    app.linkpoint.core.cache.DiskSpacePolicy.MAX_FREE_DISK_MB,
                ),
            )
        }

    /** Lumiya-style recovery: silently re-login at last location after an unexpected disconnect. */
    var autoReconnect: Boolean
        get() = sp.getBoolean("auto_reconnect", true)
        set(v) = editPrefs { putBoolean("auto_reconnect", v) }

    /** Foreground simulator UDP bandwidth cap in kbps (`500..10000`, default `1500`). */
    var maxBandwidthKbps: Int
        get() = sp.getInt(KEY_MAX_BANDWIDTH_KBPS, app.linkpoint.core.net.Messages.DEFAULT_MAX_BANDWIDTH_KBPS)
            .coerceIn(
                app.linkpoint.core.net.Messages.MIN_MAX_BANDWIDTH_KBPS,
                app.linkpoint.core.net.Messages.MAX_MAX_BANDWIDTH_KBPS,
            )
        set(v) = editPrefs {
            putInt(
                KEY_MAX_BANDWIDTH_KBPS,
                v.coerceIn(
                    app.linkpoint.core.net.Messages.MIN_MAX_BANDWIDTH_KBPS,
                    app.linkpoint.core.net.Messages.MAX_MAX_BANDWIDTH_KBPS,
                ),
            )
        }

    /** Adaptive cellular data saver mode key (`off`, `auto_on_metered`, `always_on`). */
    var cellularDataSaverModeKey: String
        get() = sp.getString(KEY_CELLULAR_DATA_SAVER_MODE, app.linkpoint.viewer.net.CellularDataSaverMode.DEFAULT.key)
            ?: app.linkpoint.viewer.net.CellularDataSaverMode.DEFAULT.key
        set(v) = editPrefs { putString(KEY_CELLULAR_DATA_SAVER_MODE, app.linkpoint.viewer.net.CellularDataSaverMode.byKey(v).key) }

    /** Adaptive cellular data saver preset key (`balanced` = 512px, `strict` = 256px). */
    var cellularDataSaverPresetKey: String
        get() = sp.getString(KEY_CELLULAR_DATA_SAVER_PRESET, app.linkpoint.viewer.net.CellularDataSaverPreset.DEFAULT.key)
            ?: app.linkpoint.viewer.net.CellularDataSaverPreset.DEFAULT.key
        set(v) = editPrefs { putString(KEY_CELLULAR_DATA_SAVER_PRESET, app.linkpoint.viewer.net.CellularDataSaverPreset.byKey(v).key) }

    /** Optional per-session metered data warning threshold in MB (`0` disables budget warnings). */
    var cellularDataBudgetMb: Int
        get() = app.linkpoint.viewer.net.CellularDataSaverPolicy.clampBudgetMb(
            sp.getInt(KEY_CELLULAR_DATA_BUDGET_MB, 0),
        )
        set(v) = editPrefs {
            putInt(
                KEY_CELLULAR_DATA_BUDGET_MB,
                app.linkpoint.viewer.net.CellularDataSaverPolicy.clampBudgetMb(v),
            )
        }

    /** Hold a WiFi lock while connected (Lumiya's keep_wifi_on, default on). */
    var keepWifiOn: Boolean
        get() = sp.getBoolean(KEY_KEEP_WIFI_ON, true)
        set(v) = editPrefs { putBoolean(KEY_KEEP_WIFI_ON, v) }

    /** Android 17 Handoff (Continue On) support for transferring session navigation to nearby devices. */
    var androidHandoffEnabled: Boolean
        get() = sp.getBoolean(KEY_ANDROID_HANDOFF_ENABLED, true)
        set(v) = editPrefs { putBoolean(KEY_ANDROID_HANDOFF_ENABLED, v) }

    /**
     * Opt-in local-network session release over NsdManager/mDNS during Android 17 Handoff.
     * Defaults to false until the user explicitly opts in.
     */
    var localHandoffReleaseEnabled: Boolean
        get() = sp.getBoolean(KEY_LOCAL_HANDOFF_RELEASE_ENABLED, false)
        set(v) = editPrefs { putBoolean(KEY_LOCAL_HANDOFF_RELEASE_ENABLED, v) }

    /** World Map overlay: show people dots (nearby avatars & remote AGENT_LOCATIONS, default on). */
    var worldMapShowPeople: Boolean
        get() = sp.getBoolean(KEY_WORLD_MAP_SHOW_PEOPLE, true)
        set(v) = editPrefs { putBoolean(KEY_WORLD_MAP_SHOW_PEOPLE, v) }

    /** World Map overlay: show Infohubs and Telehubs (default on). */
    var worldMapShowInfohubs: Boolean
        get() = sp.getBoolean(KEY_WORLD_MAP_SHOW_INFOHUBS, true)
        set(v) = editPrefs { putBoolean(KEY_WORLD_MAP_SHOW_INFOHUBS, v) }

    /** World Map overlay: show Land for Sale parcels (default on). */
    var worldMapShowLandForSale: Boolean
        get() = sp.getBoolean(KEY_WORLD_MAP_SHOW_LAND_FOR_SALE, true)
        set(v) = editPrefs { putBoolean(KEY_WORLD_MAP_SHOW_LAND_FOR_SALE, v) }

    /** World Map overlay: show General (PG) Events (default on). */
    var worldMapShowGeneralEvents: Boolean
        get() = sp.getBoolean(KEY_WORLD_MAP_SHOW_GENERAL_EVENTS, true)
        set(v) = editPrefs { putBoolean(KEY_WORLD_MAP_SHOW_GENERAL_EVENTS, v) }

    /** World Map overlay: show Moderate Events (default on). */
    var worldMapShowModerateEvents: Boolean
        get() = sp.getBoolean(KEY_WORLD_MAP_SHOW_MODERATE_EVENTS, true)
        set(v) = editPrefs { putBoolean(KEY_WORLD_MAP_SHOW_MODERATE_EVENTS, v) }

    /** World Map overlay: show Adult Events (default off until resident opts in). */
    var worldMapShowAdultEvents: Boolean
        get() = sp.getBoolean(KEY_WORLD_MAP_SHOW_ADULT_EVENTS, false)
        set(v) = editPrefs { putBoolean(KEY_WORLD_MAP_SHOW_ADULT_EVENTS, v) }

    /** World Map overlay: show Photo Memories pins from the local snapshot journal (default on). */
    var worldMapShowPhotoMemories: Boolean
        get() = sp.getBoolean(KEY_WORLD_MAP_SHOW_PHOTO_MEMORIES, true)
        set(v) = editPrefs { putBoolean(KEY_WORLD_MAP_SHOW_PHOTO_MEMORIES, v) }

    /** Keep the 3D Filament scene parked in memory when switching to Chat, Map, or other tabs. */
    var keepWorldSceneInBackground: Boolean
        get() = sp.getBoolean("keep_world_scene_in_background", effectiveDefaultKeepWorldSceneInBackground)
        set(v) = editPrefs { putBoolean("keep_world_scene_in_background", v) }

    /** Opt-in Android Picture-in-Picture mode when leaving the live 3D World viewport (default off). */
    var pictureInPictureEnabled: Boolean
        get() = sp.getBoolean("picture_in_picture_enabled", false)
        set(v) = editPrefs { putBoolean("picture_in_picture_enabled", v) }

    /** Show the collapsible Favorites bar below the top header across main viewer tabs. */
    var showFavoritesBar: Boolean
        get() = sp.getBoolean("show_favorites_bar", true)
        set(v) = editPrefs { putBoolean("show_favorites_bar", v) }

    /** Explicit opt-in to also show the Favorites bar on the Chat destination (default off). */
    var showFavoritesBarOnChat: Boolean
        get() = sp.getBoolean("show_favorites_bar_on_chat", false)
        set(v) = editPrefs { putBoolean("show_favorites_bar_on_chat", v) }

    /** Selected 3D rendering backend (`filament` or `opengl_es`; default `filament`). */
    var renderEngineBackendKey: String
        get() = sp.getString("render_engine_backend", app.linkpoint.viewer.world.RenderEngineBackend.DEFAULT.key)
            ?: app.linkpoint.viewer.world.RenderEngineBackend.DEFAULT.key

        // Synchronous commit so explicit renderer selections survive an immediate device reboot.
        @android.annotation.SuppressLint("ApplySharedPref")
        set(v) = editPrefs(commit = true) {
            putString("render_engine_backend", app.linkpoint.viewer.world.RenderEngineBackend.byKey(v).key)
        }

    /** Selected Filament graphics API preference (`auto`, `vulkan`, or `opengl_es`; default `auto`). */
    var filamentGraphicsApiKey: String
        get() = sp.getString("filament_graphics_api", app.linkpoint.viewer.world.FilamentGraphicsApi.DEFAULT.key)
            ?: app.linkpoint.viewer.world.FilamentGraphicsApi.DEFAULT.key

        // Synchronous commit so explicit graphics API selections (e.g. Vulkan) survive an immediate device reboot.
        @android.annotation.SuppressLint("ApplySharedPref")
        set(v) = editPrefs(commit = true) {
            putString("filament_graphics_api", app.linkpoint.viewer.world.FilamentGraphicsApi.byKey(v).key)
        }

    /** Enable glTF 2.0 PBR materials and PBR terrain layers (tier default: off on CONSTRAINED, on otherwise; auto-disabled on Filament Vulkan < 1.2). */
    var pbrMaterialsEnabled: Boolean
        get() = sp.getBoolean("pbr_materials_enabled", deviceTierDefaults.pbrMaterialsEnabled)
        set(v) = editPrefs { putBoolean("pbr_materials_enabled", v) }

    /**
     * Crash-recovery marker for an in-flight Filament engine attempt, encoded by
     * `RenderBackendProbe.encodeRenderAttemptMarker`. Written synchronously (commit)
     * before native engine creation and cleared once an engine is ready; if it is
     * still present at next process start, the previous attempt never completed
     * (native crash / process death) and the backend auto-reverts to Lumiya GLES
     * instead of crash-looping on the persisted Filament preference.
     */
    var renderAttemptMarker: String
        get() = sp.getString(KEY_RENDER_ATTEMPT_MARKER, "") ?: ""

        // Synchronous commit is the point: the marker must survive a native crash.
        @android.annotation.SuppressLint("ApplySharedPref")
        set(v) = editPrefs(commit = true) {
            if (v.isEmpty()) remove(KEY_RENDER_ATTEMPT_MARKER) else putString(KEY_RENDER_ATTEMPT_MARKER, v)
        }

    /**
     * Persisted notice recording that crash-recovery auto-reverted a Filament attempt to
     * OpenGL ES (encoded via `RenderBackendProbe.encodeCrashRecoveryNotice`). Survives
     * subsequent app restarts and device reboots until the user explicitly dismisses the
     * notice, selects a renderer/API, or retries Filament/Vulkan in Graphics Settings.
     */
    var renderCrashRecoveryNotice: String
        get() = sp.getString(KEY_RENDER_CRASH_RECOVERY_NOTICE, "") ?: ""

        // Synchronous commit so the crash-recovery explanation survives immediate restarts/reboots.
        @android.annotation.SuppressLint("ApplySharedPref")
        set(v) = editPrefs(commit = true) {
            if (v.isEmpty()) {
                remove(KEY_RENDER_CRASH_RECOVERY_NOTICE)
            } else {
                putString(KEY_RENDER_CRASH_RECOVERY_NOTICE, v)
            }
        }

    /** Cached EGL `GL_RENDERER` string probed on this device, invalidated when `Build.FINGERPRINT` changes. */
    override var cachedGpuRenderer: String
        get() = sp.getString(KEY_CACHED_GPU_RENDERER, "") ?: ""
        set(v) = editPrefs { putString(KEY_CACHED_GPU_RENDERER, v) }

    /** `Build.FINGERPRINT` associated with [cachedGpuRenderer]. */
    override var cachedGpuRendererFingerprint: String
        get() = sp.getString(KEY_CACHED_GPU_RENDERER_FINGERPRINT, "") ?: ""
        set(v) = editPrefs { putString(KEY_CACHED_GPU_RENDERER_FINGERPRINT, v) }

    /**
     * `Build.FINGERPRINT` recorded when a previous process exited with a native Filament Vulkan
     * crash (for example, Filament 1.82.0's `CommandBufferAgeCounter` panic after a Vulkan queue
     * submit failure). While this matches the current `Build.FINGERPRINT`, `FilamentGraphicsApi.AUTO`
     * falls back to Filament OpenGL ES instead of crash-looping; an Android OS/driver update
     * automatically clears the latch.
     */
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

    /** Sun/moon radial god rays shader pass toggle. */
    var auroraGodRaysEnabled: Boolean
        get() = sp.getBoolean("aurora_god_rays_enabled", deviceTierDefaults.auroraGodRaysEnabled)
        set(v) = editPrefs { putBoolean("aurora_god_rays_enabled", v) }

    /** Crepuscular god-ray intensity multiplier in [0f, 1f]. */
    var auroraGodRaysIntensity: Float
        get() = sp.getFloat("aurora_god_rays_intensity", 0.65f).coerceIn(0f, 1f)
        set(v) = editPrefs { putFloat("aurora_god_rays_intensity", v.coerceIn(0f, 1f)) }

    /** Twilight/night northern lights sky dome aurora toggle. */
    var auroraSkyEnabled: Boolean
        get() = sp.getBoolean("aurora_sky_enabled", deviceTierDefaults.auroraSkyEnabled)
        set(v) = editPrefs { putBoolean("aurora_sky_enabled", v) }

    /** Northern lights sky curtain intensity multiplier in [0f, 1f]. */
    var auroraSkyIntensity: Float
        get() = sp.getFloat("aurora_sky_intensity", 0.55f).coerceIn(0f, 1f)
        set(v) = editPrefs { putFloat("aurora_sky_intensity", v.coerceIn(0f, 1f)) }

    /** Atmospheric height/inscatter fog density multiplier in [0f, 2f]. */
    var auroraFogDensityMultiplier: Float
        get() = sp.getFloat("aurora_fog_density_multiplier", 1.0f).coerceIn(0f, 2f)
        set(v) = editPrefs { putFloat("aurora_fog_density_multiplier", v.coerceIn(0f, 2f)) }

    /** Bloom glow strength multiplier in [0f, 1.5f]. */
    var auroraBloomStrength: Float
        get() = sp.getFloat("aurora_bloom_strength", 0.55f).coerceIn(0f, 1.5f)
        set(v) = editPrefs { putFloat("aurora_bloom_strength", v.coerceIn(0f, 1.5f)) }

    /** Progressive avatar/attachment streaming priority toggle. */
    var auroraProgressiveAvatarStreaming: Boolean
        get() = sp.getBoolean("aurora_progressive_avatar_streaming", true)
        set(v) = editPrefs { putBoolean("aurora_progressive_avatar_streaming", v) }

    /** Stylized loading silhouette & feet-up reveal presentation mode for streaming avatars. */
    var auroraAvatarLoadingSilhouetteMode: app.linkpoint.core.env.AvatarLoadingSilhouetteMode
        get() = app.linkpoint.core.env.AvatarLoadingSilhouetteMode.fromPrefKey(
            sp.getString("aurora_avatar_loading_silhouette_mode", null),
        )
        set(v) = editPrefs { putString("aurora_avatar_loading_silhouette_mode", v.prefKey) }

    /** Saved quick hover-height offset in meters (`-2.00..+2.00`) per avatar UUID, scoped per grid. */
    fun avatarHoverHeight(avatarId: UUID, gridScope: String = activeGridCacheKey): Float {
        val scope = resolveGridScope(gridScope)
        val canonicalKey = "avatar_hover_z_${scope}_$avatarId"
        if (sp.contains(canonicalKey)) {
            return sp.getFloat(canonicalKey, 0f).coerceIn(-2.0f, 2.0f)
        }
        val legacyKey = "avatar_hover_z_$avatarId"
        if (sp.contains(legacyKey)) {
            val migrated = sp.getFloat(legacyKey, 0f).coerceIn(-2.0f, 2.0f)
            editPrefs {
                putFloat(canonicalKey, migrated)
                remove(legacyKey)
            }
            return migrated
        }
        return 0f
    }

    fun setAvatarHoverHeight(avatarId: UUID, zMeters: Float, gridScope: String = activeGridCacheKey) {
        val scope = resolveGridScope(gridScope)
        val canonicalKey = "avatar_hover_z_${scope}_$avatarId"
        val legacyKey = "avatar_hover_z_$avatarId"
        val clamped = if (zMeters.isFinite()) zMeters.coerceIn(-2.0f, 2.0f) else 0f
        editPrefs {
            putFloat(canonicalKey, clamped)
            if (sp.contains(legacyKey)) {
                remove(legacyKey)
            }
        }
    }

    /** On-screen World movement pad mode (`DPAD` or `JOYSTICK`). */
    var movementControlStyle: MovementControlStyle
        get() = MovementControlStyle.fromKey(sp.getString("movement_control_style", null))
        set(v) = editPrefs { putString("movement_control_style", v.name) }

    /** Horizontal drag mapping for the on-screen touch joystick (`TURN` or `STRAFE`). */
    var joystickHorizontalMode: JoystickHorizontalMode
        get() = JoystickHorizontalMode.fromKey(sp.getString("joystick_horizontal_mode", null))
        set(v) = editPrefs { putString("joystick_horizontal_mode", v.name) }

    /** Bottom-corner placement for the movement pad (`LEFT`, `RIGHT`, or `AUTO_HIDE`). */
    var thumbstickPlacement: ThumbstickPlacement
        get() = ThumbstickPlacement.fromKey(sp.getString("thumbstick_placement", null))
        set(v) = editPrefs { putString("thumbstick_placement", v.name) }

    /** 3D viewport double-tap land action (`NONE`, `AUTO_PILOT_WALK`, or `LOCAL_TELEPORT`). */
    var doubleTapLandAction: DoubleTapLandAction
        get() = DoubleTapLandAction.fromKey(sp.getString("double_tap_land_action", null))
        set(v) = editPrefs { putString("double_tap_land_action", v.name) }

    /** Global 3D HUD scale (0.50..1.75), viewport edge padding (0.00..0.30), per-cluster 2D HUD scale (0.75..1.40), and custom 2D cluster grid coordinates. */
    var hudOverlayLayoutSettings: HudOverlayLayoutSettings
        get() = HudOverlayLayoutSettings(
            globalScale = sp.getFloat("hud_global_scale", HudOverlayLayoutSettings.DEFAULT_GLOBAL_SCALE),
            horizontalPadding = sp.getFloat("hud_padding_horizontal", HudOverlayLayoutSettings.DEFAULT_PADDING),
            topPadding = sp.getFloat("hud_padding_top", HudOverlayLayoutSettings.DEFAULT_PADDING),
            bottomPadding = sp.getFloat("hud_padding_bottom", HudOverlayLayoutSettings.DEFAULT_PADDING),
            clusterPositions = HudOverlayLayoutSettings.decodeClusterPositions(
                sp.getString(KEY_HUD_2D_CLUSTER_POSITIONS, null),
            ),
            landscapeClusterPositions = HudOverlayLayoutSettings.decodeClusterPositions(
                sp.getString(KEY_HUD_2D_CLUSTER_POSITIONS_LANDSCAPE, null),
            ),
            topEssentialsScale = sp.getFloat("hud_scale_top_essentials", HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE),
            movementPadScale = sp.getFloat("hud_scale_movement_pad", HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE),
            actionClusterScale = sp.getFloat("hud_scale_action_cluster", HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE),
            chatBarScale = sp.getFloat("hud_scale_chat_bar", HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE),
            minimapScale = sp.getFloat("hud_scale_minimap", HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE),
            perfOverlayScale = sp.getFloat("hud_scale_perf_overlay", HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE),
            desktopCameraHudScale = sp.getFloat("hud_scale_desktop_camera_hud", HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE),
            macroStripScale = sp.getFloat("hud_scale_macro_strip", HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE),
            voiceCaptionsScale = sp.getFloat("hud_scale_voice_captions", HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE),
            hopItineraryScale = sp.getFloat("hud_scale_hop_itinerary", HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE),
            soundRadarScale = sp.getFloat("hud_scale_sound_radar", HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE),
            oneHandedMode = OneHandedHudMode.fromKey(sp.getString(KEY_HUD_ONE_HANDED_MODE, null)),
        ).normalized()
        set(v) {
            val normalized = v.normalized()
            val encodedPositions = HudOverlayLayoutSettings.encodeClusterPositions(normalized.clusterPositions)
            val encodedLandscapePositions = HudOverlayLayoutSettings.encodeClusterPositions(normalized.landscapeClusterPositions)
            editPrefs {
                putFloat("hud_global_scale", normalized.globalScale)
                putFloat("hud_padding_horizontal", normalized.horizontalPadding)
                putFloat("hud_padding_top", normalized.topPadding)
                putFloat("hud_padding_bottom", normalized.bottomPadding)
                if (encodedPositions.isEmpty()) {
                    remove(KEY_HUD_2D_CLUSTER_POSITIONS)
                } else {
                    putString(KEY_HUD_2D_CLUSTER_POSITIONS, encodedPositions)
                }
                if (encodedLandscapePositions.isEmpty()) {
                    remove(KEY_HUD_2D_CLUSTER_POSITIONS_LANDSCAPE)
                } else {
                    putString(KEY_HUD_2D_CLUSTER_POSITIONS_LANDSCAPE, encodedLandscapePositions)
                }
                putFloat("hud_scale_top_essentials", normalized.topEssentialsScale)
                putFloat("hud_scale_movement_pad", normalized.movementPadScale)
                putFloat("hud_scale_action_cluster", normalized.actionClusterScale)
                putFloat("hud_scale_chat_bar", normalized.chatBarScale)
                putFloat("hud_scale_minimap", normalized.minimapScale)
                putFloat("hud_scale_perf_overlay", normalized.perfOverlayScale)
                putFloat("hud_scale_desktop_camera_hud", normalized.desktopCameraHudScale)
                putFloat("hud_scale_macro_strip", normalized.macroStripScale)
                putFloat("hud_scale_voice_captions", normalized.voiceCaptionsScale)
                putFloat("hud_scale_hop_itinerary", normalized.hopItineraryScale)
                putFloat("hud_scale_sound_radar", normalized.soundRadarScale)
                putString(KEY_HUD_ONE_HANDED_MODE, normalized.oneHandedMode.key)
            }
        }

    /** Per-cluster persisted visibility for the Top Essentials Bar on WorldScreen (defaults to visible). */
    var hudShowTopEssentialsBar: Boolean
        get() = sp.getBoolean(KEY_HUD_SHOW_TOP_ESSENTIALS_BAR, HudClusterVisibilitySettings.DEFAULT_SHOW_TOP_ESSENTIALS_BAR)
        set(v) = editPrefs { putBoolean(KEY_HUD_SHOW_TOP_ESSENTIALS_BAR, v) }

    /** Per-cluster persisted visibility for the Movement Pad on WorldScreen (defaults to visible). */
    var hudShowMovementPad: Boolean
        get() = sp.getBoolean(KEY_HUD_SHOW_MOVEMENT_PAD, HudClusterVisibilitySettings.DEFAULT_SHOW_MOVEMENT_PAD)
        set(v) = editPrefs { putBoolean(KEY_HUD_SHOW_MOVEMENT_PAD, v) }

    /** Per-cluster persisted visibility for the Action Cluster (Fly/Cam/HUD) on WorldScreen (defaults to visible). */
    var hudShowActionCluster: Boolean
        get() = sp.getBoolean(KEY_HUD_SHOW_ACTION_CLUSTER, HudClusterVisibilitySettings.DEFAULT_SHOW_ACTION_CLUSTER)
        set(v) = editPrefs { putBoolean(KEY_HUD_SHOW_ACTION_CLUSTER, v) }

    /** Per-cluster persisted visibility for the Bottom Chat Bar on WorldScreen (defaults to visible). */
    var hudShowBottomChatBar: Boolean
        get() = sp.getBoolean(KEY_HUD_SHOW_BOTTOM_CHAT_BAR, HudClusterVisibilitySettings.DEFAULT_SHOW_BOTTOM_CHAT_BAR)
        set(v) = editPrefs { putBoolean(KEY_HUD_SHOW_BOTTOM_CHAT_BAR, v) }

    /** Persisted visibility for the floating desktop Camera Controls HUD on WorldScreen (defaults to visible). */
    var hudShowDesktopCameraHud: Boolean
        get() = sp.getBoolean(KEY_HUD_SHOW_DESKTOP_CAMERA_HUD, HudClusterVisibilitySettings.DEFAULT_SHOW_DESKTOP_CAMERA_HUD)
        set(v) = editPrefs { putBoolean(KEY_HUD_SHOW_DESKTOP_CAMERA_HUD, v) }

    /** Persisted visibility for the Hop Itinerary HUD Pill on WorldScreen (defaults to visible when a tour is active). */
    var hudShowHopItinerary: Boolean
        get() = sp.getBoolean(KEY_HUD_SHOW_HOP_ITINERARY, HudClusterVisibilitySettings.DEFAULT_SHOW_HOP_ITINERARY)
        set(v) = editPrefs { putBoolean(KEY_HUD_SHOW_HOP_ITINERARY, v) }

    /** Persisted opt-in visibility for the inline CAM/GFX overlay strip on WorldScreen (defaults to hidden). */
    var hudShowInlineCamGfxOverlay: Boolean
        get() = sp.getBoolean(
            KEY_HUD_SHOW_INLINE_CAM_GFX_OVERLAY,
            HudClusterVisibilitySettings.DEFAULT_SHOW_INLINE_CAM_GFX_OVERLAY,
        )
        set(v) = editPrefs { putBoolean(KEY_HUD_SHOW_INLINE_CAM_GFX_OVERLAY, v) }

    /** Unified persisted visibility snapshot across all 2D World HUD clusters and secondary overlays. */
    var hudClusterVisibilitySettings: HudClusterVisibilitySettings
        get() = HudClusterVisibilitySettings(
            showTopEssentialsBar = hudShowTopEssentialsBar,
            showMovementPad = hudShowMovementPad,
            showActionCluster = hudShowActionCluster,
            showBottomChatBar = hudShowBottomChatBar,
            showMiniMap = miniMapVisible,
            performanceMonitorEnabled = performanceMonitorEnabled,
            showRenderStats = showRenderStats,
            showLagMeter = showLagMeter,
            showInlineCamGfxOverlay = hudShowInlineCamGfxOverlay,
            showDesktopCameraHud = hudShowDesktopCameraHud,
            showMacroStrip = hudMacroStripVisible,
            showVoiceCaptions = voiceLiveCaptionsEnabled,
            showHopItinerary = hudShowHopItinerary,
            soundRadarMode = soundRadarMode,
        )
        set(v) {
            editPrefs {
                putBoolean(KEY_HUD_SHOW_TOP_ESSENTIALS_BAR, v.showTopEssentialsBar)
                putBoolean(KEY_HUD_SHOW_MOVEMENT_PAD, v.showMovementPad)
                putBoolean(KEY_HUD_SHOW_ACTION_CLUSTER, v.showActionCluster)
                putBoolean(KEY_HUD_SHOW_BOTTOM_CHAT_BAR, v.showBottomChatBar)
                putBoolean("minimap_visible", v.showMiniMap)
                putBoolean("performance_monitor_enabled", v.performanceMonitorEnabled)
                putBoolean("show_render_stats", v.showRenderStats)
                putBoolean("show_lag_meter", v.showLagMeter)
                putBoolean(KEY_HUD_SHOW_INLINE_CAM_GFX_OVERLAY, v.showInlineCamGfxOverlay)
                putBoolean(KEY_HUD_SHOW_DESKTOP_CAMERA_HUD, v.showDesktopCameraHud)
                putBoolean("hud_macro_strip_visible", v.showMacroStrip)
                putBoolean("voice_live_captions_enabled", v.showVoiceCaptions)
                putBoolean(KEY_HUD_SHOW_HOP_ITINERARY, v.showHopItinerary)
                putString("sound_radar_mode", v.soundRadarMode.key)
            }
        }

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

    /**
     * Dedicated registration/session token sent in the outbound `wss://` relay WebSocket handshake.
     * Kept strictly separate from [mcpBearerToken] so the relay server never receives the local MCP
     * client authorization secret.
     */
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

    var weatherPresetKey: String
        get() = sp.getString("weather_preset_key", app.linkpoint.core.env.WeatherPreset.CLEAR.name)
            ?: app.linkpoint.core.env.WeatherPreset.CLEAR.name
        set(v) = editPrefs { putString("weather_preset_key", v) }

    var miniMapVisible: Boolean
        get() = sp.getBoolean("minimap_visible", false)
        set(v) = editPrefs { putBoolean("minimap_visible", v) }

    var miniMapAutoCenter: Boolean
        get() = sp.getBoolean("minimap_auto_center", true)
        set(v) = editPrefs { putBoolean("minimap_auto_center", v) }

    var miniMapShowChatRings: Boolean
        get() = sp.getBoolean("minimap_show_chat_rings", true)
        set(v) = editPrefs { putBoolean("minimap_show_chat_rings", v) }

    var miniMapShowWhisperRing: Boolean
        get() = sp.getBoolean("minimap_show_whisper_ring", true)
        set(v) = editPrefs { putBoolean("minimap_show_whisper_ring", v) }

    var miniMapShowChatRing: Boolean
        get() = sp.getBoolean("minimap_show_chat_ring", true)
        set(v) = editPrefs { putBoolean("minimap_show_chat_ring", v) }

    var miniMapShowShoutRing: Boolean
        get() = sp.getBoolean("minimap_show_shout_ring", true)
        set(v) = editPrefs { putBoolean("minimap_show_shout_ring", v) }

    var miniMapShowObjects: Boolean
        get() = sp.getBoolean("minimap_show_objects", false)
        set(v) = editPrefs { putBoolean("minimap_show_objects", v) }

    var miniMapShowPropertyLines: Boolean
        get() = sp.getBoolean("minimap_show_property_lines", true)
        set(v) = editPrefs { putBoolean("minimap_show_property_lines", v) }

    var miniMapShowParcelsForSale: Boolean
        get() = sp.getBoolean("minimap_show_parcels_for_sale", false)
        set(v) = editPrefs { putBoolean("minimap_show_parcels_for_sale", v) }

    var savedPosePresetsJson: String
        get() = sp.getString("avatar_pose_presets_json", "[]") ?: "[]"
        set(v) = editPrefs { putString("avatar_pose_presets_json", v) }

    var savedGroupPosePresetsJson: String
        get() = sp.getString("avatar_group_pose_presets_json", "[]") ?: "[]"
        set(v) = editPrefs { putString("avatar_group_pose_presets_json", v) }

    var poseStandAutoStand: Boolean
        get() = sp.getBoolean(KEY_POSE_STAND_AUTO_STAND, false)
        set(v) = editPrefs { putBoolean(KEY_POSE_STAND_AUTO_STAND, v) }

    var poseStandSelectedStance: String
        get() = sp.getString(KEY_POSE_STAND_SELECTED_STANCE, "t_pose") ?: "t_pose"
        set(v) = editPrefs { putString(KEY_POSE_STAND_SELECTED_STANCE, v) }

    var cinematicLookJson: String
        get() = sp.getString("phototools_cinematic_look_json", "") ?: ""
        set(v) = editPrefs { putString("phototools_cinematic_look_json", v) }

    var savedLookPresetsJson: String
        get() = sp.getString("phototools_saved_look_presets_json", "[]") ?: "[]"
        set(v) = editPrefs { putString("phototools_saved_look_presets_json", v) }

    var showHudInSnapshot: Boolean
        get() = sp.getBoolean("snapshot_show_hud", false)
        set(v) = editPrefs { putBoolean("snapshot_show_hud", v) }

    var showUiInSnapshot: Boolean
        get() = sp.getBoolean("snapshot_show_ui", false)
        set(v) = editPrefs { putBoolean("snapshot_show_ui", v) }

    fun loadCinematicLook(): app.linkpoint.core.scene.CinematicLookSettings = app.linkpoint.core.scene.CinematicLookCodec.decodeSettings(cinematicLookJson)

    fun saveCinematicLook(settings: app.linkpoint.core.scene.CinematicLookSettings) {
        cinematicLookJson = app.linkpoint.core.scene.CinematicLookCodec.encodeSettings(settings)
    }

    fun loadSavedLookPresets(): List<app.linkpoint.core.scene.SavedLookPreset> = app.linkpoint.core.scene.CinematicLookCodec.decodePresets(savedLookPresetsJson)

    fun saveSavedLookPresets(presets: List<app.linkpoint.core.scene.SavedLookPreset>) {
        savedLookPresetsJson = app.linkpoint.core.scene.CinematicLookCodec.encodePresets(presets)
    }

    var unifiedVisualPresetsJson: String
        get() = sp.getString(KEY_UNIFIED_VISUAL_PRESETS, "") ?: ""
        set(v) = editPrefs { putString(KEY_UNIFIED_VISUAL_PRESETS, v) }

    var phototoolsSkyStateJson: String
        get() = sp.getString(KEY_PHOTOTOOLS_SKY_STATE, "") ?: ""
        set(v) = editPrefs { putString(KEY_PHOTOTOOLS_SKY_STATE, v) }

    fun loadUnifiedVisualPresets(): List<app.linkpoint.viewer.UnifiedVisualPreset> = app.linkpoint.viewer.UnifiedVisualPresetCodec.decode(unifiedVisualPresetsJson)

    fun saveUnifiedVisualPresets(presets: List<app.linkpoint.viewer.UnifiedVisualPreset>) {
        unifiedVisualPresetsJson = app.linkpoint.viewer.UnifiedVisualPresetCodec.encode(presets)
    }

    fun loadPhototoolsSkyState(): app.linkpoint.viewer.PhototoolsSkyState = app.linkpoint.viewer.PhototoolsSkyStateCodec.decode(phototoolsSkyStateJson)

    fun savePhototoolsSkyState(state: app.linkpoint.viewer.PhototoolsSkyState) {
        phototoolsSkyStateJson = app.linkpoint.viewer.PhototoolsSkyStateCodec.encode(state)
    }

    /** Per-grid persisted recent teleport history for the searchable dropdown picker. */
    fun loadRecentTeleportLocations(gridKey: String): List<app.linkpoint.core.model.TeleportHistoryEntry> {
        val canonicalKey = "recent_teleports_${canonicalGridCacheKey(gridKey)}"
        if (sp.contains(canonicalKey)) {
            return RecentTeleportCodec.decode(sp.getString(canonicalKey, null))
        }
        val legacyKey = "recent_teleports_${ChatLogStore.sanitizeKey(gridKey.ifBlank { "default" })}"
        if (legacyKey != canonicalKey && sp.contains(legacyKey)) {
            val raw = sp.getString(legacyKey, null)
            editPrefs {
                if (raw != null) putString(canonicalKey, raw)
                remove(legacyKey)
            }
            return RecentTeleportCodec.decode(raw)
        }
        return emptyList()
    }

    fun saveRecentTeleportLocations(
        gridKey: String,
        entries: List<app.linkpoint.core.model.TeleportHistoryEntry>,
    ) {
        val canonicalKey = "recent_teleports_${canonicalGridCacheKey(gridKey)}"
        val legacyKey = "recent_teleports_${ChatLogStore.sanitizeKey(gridKey.ifBlank { "default" })}"
        val normalized = app.linkpoint.core.model.TeleportHistoryFilter.mergeRecent(entries, emptyList())
        editPrefs {
            putString(canonicalKey, RecentTeleportCodec.encode(normalized))
            if (legacyKey != canonicalKey && sp.contains(legacyKey)) {
                remove(legacyKey)
            }
        }
    }

    fun clearRecentTeleportLocations(gridKey: String) {
        val canonicalKey = "recent_teleports_${canonicalGridCacheKey(gridKey)}"
        val legacyKey = "recent_teleports_${ChatLogStore.sanitizeKey(gridKey.ifBlank { "default" })}"
        editPrefs {
            remove(canonicalKey)
            if (legacyKey != canonicalKey) {
                remove(legacyKey)
            }
        }
    }

    /** Total persisted recent teleport locations across all grids. */
    fun countAllRecentTeleportLocations(): Int {
        var total = 0
        for ((key, value) in sp.all) {
            if (key.startsWith("recent_teleports_") && value is String) {
                total += RecentTeleportCodec.decode(value).size
            }
        }
        return total
    }

    /** Clears persisted recent teleport history across all grids without altering other preferences. */
    fun clearAllRecentTeleportLocations() {
        val keysToRemove = sp.all.keys.filter { it.startsWith("recent_teleports_") }
        if (keysToRemove.isEmpty()) return
        editPrefs {
            for (key in keysToRemove) {
                remove(key)
            }
        }
    }

    fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) = sp.registerOnSharedPreferenceChangeListener(listener)

    fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) = sp.unregisterOnSharedPreferenceChangeListener(listener)
}
