package app.linkpoint.viewer.data

import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.cache.CacheBucket
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.login.AccountKey
import app.linkpoint.core.login.Grid
import java.util.Locale
import java.util.UUID

/** Grid identity, account scope, maturity rating, hover height, notifications cache, disk cache, and connection preferences. */
interface GridAndSessionPrefs {
    var gridKey: String

    /**
     * Active grid cache namespace key used to isolate per-grid and per-agent cached preferences
     * (mute lists, notification center history, avatar overrides, hover heights) across grids even
     * when two grids share the same agent UUID.
     */
    var activeGridCacheKey: String

    /**
     * Resolves a grid key (preset key, legacy `"mock"`, custom grid key, [GridCacheKey.DEFAULT],
     * or an already-derived custom [GridCacheKey]) into its canonical [GridCacheKey] namespace,
     * preferring loaded custom grid definitions when available.
     */
    fun canonicalGridCacheKey(
        gridKey: String,
        customGrids: List<Grid> = loadCustomGridsDefault(),
    ): String

    /**
     * Resolves either a raw `Grid.key` (e.g. a custom grid key) or an already-derived
     * [GridCacheKey] into a canonical, safe grid namespace key.
     */
    fun resolveGridScope(
        gridScope: String,
        customGrids: List<Grid> = loadCustomGridsDefault(),
    ): String

    /**
     * Builds a collision-free canonical account scope formatted as `<gridCacheKey>_<accountHash>`
     * using [canonicalGridCacheKey] and [AccountKey.of].
     */
    fun canonicalAccountScope(
        gridKey: String,
        residentName: String,
        customGrids: List<Grid> = loadCustomGridsDefault(),
    ): String

    fun loadCustomGridsDefault(): List<Grid>

    var rememberedName: String
    var remember: Boolean
    var startLocation: String
    var localGridEnabled: Boolean
    var localGridShareable: Boolean

    /** Last server-synced account maturity rating wire code (`PG`, `M`, `A`), or empty when unknown, scoped per grid. */
    var lastSyncedMaturityRating: String

    fun loadLastSyncedMaturityRating(gridScope: String = activeGridCacheKey): String

    fun saveLastSyncedMaturityRating(
        rating: String,
        gridScope: String = activeGridCacheKey,
    )

    val localGridAccessCode: String

    /** A random id for this install, hashed into the login's id0/mac fields. */
    val deviceId: String

    /** Load persisted per-agent Notification Center items and Do Not Disturb state for [gridScope]. */
    fun loadNotifications(
        agentId: UUID,
        gridScope: String = activeGridCacheKey,
    ): app.linkpoint.core.model.PersistedNotifications?

    /** Persist per-agent Notification Center items (capped at 200) and Do Not Disturb state for [gridScope]. */
    fun saveNotifications(
        agentId: UUID,
        state: app.linkpoint.core.model.PersistedNotifications,
        gridScope: String = activeGridCacheKey,
    )

    /** [app.linkpoint.core.model.NotificationStore] backed by SharedPreferences. */
    val notificationStore: app.linkpoint.core.model.NotificationStore

    /**
     * Purges ephemeral session caches (`mute_raw_*`, `mute_crc_*`, `last_mute_crc`,
     * `notifications_*`, `cached_favorites_*`, `outfit_metadata_v1_*`, `recent_people_v1_*`,
     * `recent_teleports_*`) across ALL grids while preserving shared app preferences, credentials,
     * ToS flags, and user-authored settings.
     */
    fun clearAllGridSessionCaches()

    /** Total disk cache cap across sounds, streaming, textures, meshes/assets, & downloads (256 MB .. 100 GB). */
    var cacheTotalLimitMb: Int

    /** Whether caches are stored in app-private external cache dir (`context.externalCacheDir`) instead of internal cache. */
    var cacheLocationExternal: Boolean

    fun isCacheBucketEnabled(bucket: CacheBucket): Boolean

    fun setCacheBucketEnabled(bucket: CacheBucket, enabled: Boolean)

    /** Automatic background purging of older cached assets when disk thresholds are reached. */
    var cacheAutoPurgeEnabled: Boolean

    /** Minimum free disk space headroom (in MiB) preserved before auto-purging older cached assets. */
    var cacheMinFreeDiskMb: Int

    /** Lumiya-style recovery: silently re-login at last location after an unexpected disconnect. */
    var autoReconnect: Boolean

    /** Foreground simulator UDP bandwidth cap in kbps (`500..10000`, default `1500`). */
    var maxBandwidthKbps: Int

    /** Adaptive cellular data saver mode key (`off`, `auto_on_metered`, `always_on`). */
    var cellularDataSaverModeKey: String

    /** Adaptive cellular data saver preset key (`balanced` = 512px, `strict` = 256px). */
    var cellularDataSaverPresetKey: String

    /** Optional per-session metered data warning threshold in MB (`0` disables budget warnings). */
    var cellularDataBudgetMb: Int

    /** Hold a WiFi lock while connected (Lumiya's keep_wifi_on, default on). */
    var keepWifiOn: Boolean

    /** Android 17 Handoff (Continue On) support for transferring session navigation to nearby devices. */
    var androidHandoffEnabled: Boolean

    /**
     * Opt-in local-network session release over NsdManager/mDNS during Android 17 Handoff.
     * Defaults to false until the user explicitly opts in.
     */
    var localHandoffReleaseEnabled: Boolean

    /** Saved quick hover-height offset in meters (`-2.00..+2.00`) per avatar UUID, scoped per grid. */
    fun avatarHoverHeight(avatarId: UUID, gridScope: String = activeGridCacheKey): Float

    fun setAvatarHoverHeight(avatarId: UUID, zMeters: Float, gridScope: String = activeGridCacheKey)
}

internal class PrefsGridAndSessionDelegate(
    private val storage: PrefsStorageHost,
) : GridAndSessionPrefs {
    override fun loadCustomGridsDefault(): List<Grid> = storage.loadCustomGridsFromStorage()

    override var gridKey: String
        get() {
            val stored = storage.sp.getString("grid", "agni") ?: "agni"
            if (stored != Grid.LEGACY_MOCK_KEY) return stored
            storage.editPrefs { putString("grid", Grid.LOCAL.key) }
            return Grid.LOCAL.key
        }
        set(v) = storage.editPrefs { putString("grid", v) }

    @Volatile
    override var activeGridCacheKey: String = canonicalGridCacheKey(gridKey)
        set(value) {
            val resolved = resolveGridScope(value)
            if (field != resolved) {
                field = resolved
                storage.blobStore.evictMemoryCache()
            }
        }

    override fun canonicalGridCacheKey(
        gridKey: String,
        customGrids: List<Grid>,
    ): String {
        val clean = gridKey.trim().lowercase(Locale.US)
        if (clean.isEmpty() || clean == GridCacheKey.DEFAULT) return GridCacheKey.DEFAULT
        val custom = customGrids.firstOrNull { it.key.trim().lowercase(Locale.US) == clean }
        if (custom != null) return GridCacheKey.fromGrid(custom)
        if (customGrids.any { GridCacheKey.fromGrid(it) == clean }) return clean
        return GridCacheKey.fromIdentity(clean)
    }

    override fun resolveGridScope(
        gridScope: String,
        customGrids: List<Grid>,
    ): String {
        val clean = gridScope.trim().lowercase(Locale.US)
        if (clean.isEmpty()) return GridCacheKey.DEFAULT
        val customByKey = customGrids.firstOrNull { it.key.trim().lowercase(Locale.US) == clean }
        if (customByKey != null) return GridCacheKey.fromGrid(customByKey)
        return GridCacheKey.sanitize(clean)
    }

    override fun canonicalAccountScope(
        gridKey: String,
        residentName: String,
        customGrids: List<Grid>,
    ): String {
        val gridCacheKey = canonicalGridCacheKey(gridKey, customGrids)
        val cleanName = residentName.trim().ifBlank { "resident" }
        val accountHash = AccountKey.of(gridCacheKey, cleanName)
        return "${gridCacheKey}_$accountHash"
    }

    override var rememberedName: String
        get() = storage.sp.getString("name", "") ?: ""
        set(v) = storage.editPrefs { putString("name", v) }

    override var remember: Boolean
        get() = storage.sp.getBoolean("remember", true)
        set(v) = storage.editPrefs { putBoolean("remember", v) }

    override var startLocation: String
        get() = storage.sp.getString("start", "last") ?: "last"
        set(v) = storage.editPrefs { putString("start", v) }

    override var localGridEnabled: Boolean
        get() = storage.sp.getBoolean("local_grid_enabled", false)
        set(v) = storage.editPrefs { putBoolean("local_grid_enabled", v) }

    override var localGridShareable: Boolean
        get() = storage.sp.getBoolean("local_grid_shareable", false)
        set(v) = storage.editPrefs { putBoolean("local_grid_shareable", v) }

    override var lastSyncedMaturityRating: String
        get() = loadLastSyncedMaturityRating()
        set(v) = saveLastSyncedMaturityRating(v)

    override fun loadLastSyncedMaturityRating(gridScope: String): String {
        val scope = resolveGridScope(gridScope)
        val canonicalKey = "${Prefs.KEY_ACCOUNT_MATURITY_RATING_V2_PREFIX}$scope"
        if (storage.sp.contains(canonicalKey)) {
            return storage.sp.getString(canonicalKey, "") ?: ""
        }
        if (storage.sp.contains(Prefs.KEY_ACCOUNT_MATURITY_RATING)) {
            val legacyValue = storage.sp.getString(Prefs.KEY_ACCOUNT_MATURITY_RATING, "") ?: ""
            storage.editPrefs {
                if (legacyValue.isNotBlank()) {
                    putString(canonicalKey, legacyValue)
                }
                remove(Prefs.KEY_ACCOUNT_MATURITY_RATING)
            }
            return legacyValue
        }
        return ""
    }

    override fun saveLastSyncedMaturityRating(
        rating: String,
        gridScope: String,
    ) {
        val scope = resolveGridScope(gridScope)
        val canonicalKey = "${Prefs.KEY_ACCOUNT_MATURITY_RATING_V2_PREFIX}$scope"
        storage.editPrefs {
            putString(canonicalKey, rating)
            if (storage.sp.contains(Prefs.KEY_ACCOUNT_MATURITY_RATING)) {
                remove(Prefs.KEY_ACCOUNT_MATURITY_RATING)
            }
        }
    }

    override val localGridAccessCode: String
        get() {
            storage.secrets.get(Prefs.LOCAL_GRID_ACCESS_CODE).takeIf { it.isNotBlank() }?.let { return it }
            val generated = java.security.SecureRandom().nextInt(100_000_000).toString().padStart(8, '0')
            storage.secrets.put(Prefs.LOCAL_GRID_ACCESS_CODE, generated)
            return storage.secrets.get(Prefs.LOCAL_GRID_ACCESS_CODE).takeIf { it.isNotBlank() }
                ?: throw IllegalStateException("Secure storage is unavailable for the local region invite code")
        }

    override val deviceId: String
        get() = storage.sp.getString("device", null)
            ?: UUID.randomUUID().toString().also { storage.editPrefs { putString("device", it) } }

    override fun loadNotifications(
        agentId: UUID,
        gridScope: String,
    ): app.linkpoint.core.model.PersistedNotifications? {
        val scope = resolveGridScope(gridScope)
        val raw = storage.sp.getString("notifications_${scope}_$agentId", null) ?: return null
        return app.linkpoint.core.model.NotificationCodec.decode(raw)
    }

    override fun saveNotifications(
        agentId: UUID,
        state: app.linkpoint.core.model.PersistedNotifications,
        gridScope: String,
    ) {
        val scope = resolveGridScope(gridScope)
        val encoded = app.linkpoint.core.model.NotificationCodec.encode(state)
        storage.editPrefs { putString("notifications_${scope}_$agentId", encoded) }
    }

    override val notificationStore: app.linkpoint.core.model.NotificationStore =
        object : app.linkpoint.core.model.NotificationStore {
            override fun load(agentId: UUID) = loadNotifications(agentId)
            override fun save(agentId: UUID, state: app.linkpoint.core.model.PersistedNotifications) = saveNotifications(agentId, state)
        }

    override fun clearAllGridSessionCaches() {
        synchronized(storage.blobMigrationLock) {
            if (storage.blobStore.isFileBacked) {
                val _ = storage.blobStore.deleteAll(setOf(PrefsBlobNamespace.MUTE_LIST))
            }
            val keysToRemove = storage.sp.all.keys.filter { storedKey ->
                storedKey == "last_mute_crc" ||
                    storedKey == Prefs.KEY_ACCOUNT_MATURITY_RATING ||
                    storedKey.startsWith(Prefs.KEY_ACCOUNT_MATURITY_RATING_V2_PREFIX) ||
                    storedKey.startsWith("mute_raw_") ||
                    storedKey.startsWith("mute_crc_") ||
                    storedKey.startsWith("notifications_") ||
                    storedKey.startsWith("cached_favorites_") ||
                    storedKey.startsWith(Prefs.KEY_OUTFIT_METADATA_PREFIX) ||
                    storedKey.startsWith(Prefs.KEY_RECENT_PEOPLE_V1_PREFIX) ||
                    storedKey.startsWith("recent_teleports_")
            }
            if (keysToRemove.isEmpty()) return
            storage.editPrefs {
                for (k in keysToRemove) {
                    remove(k)
                }
            }
        }
    }

    override var cacheTotalLimitMb: Int
        get() = storage.sp.getInt("cache_total_limit_mb", storage.deviceTierDefaults.cacheTotalLimitMb)
            .coerceIn(AssetCacheManager.MIN_TOTAL_CACHE_MB, AssetCacheManager.MAX_TOTAL_CACHE_MB)
        set(v) = storage.editPrefs {
            putInt(
                "cache_total_limit_mb",
                v.coerceIn(AssetCacheManager.MIN_TOTAL_CACHE_MB, AssetCacheManager.MAX_TOTAL_CACHE_MB),
            )
        }

    override var cacheLocationExternal: Boolean
        get() = storage.sp.getBoolean("cache_location_external", false)
        set(v) = storage.editPrefs { putBoolean("cache_location_external", v) }

    override fun isCacheBucketEnabled(bucket: CacheBucket): Boolean = storage.sp.getBoolean("cache_bucket_${bucket.dirName}", true)

    override fun setCacheBucketEnabled(bucket: CacheBucket, enabled: Boolean) {
        storage.editPrefs { putBoolean("cache_bucket_${bucket.dirName}", enabled) }
    }

    override var cacheAutoPurgeEnabled: Boolean
        get() = storage.sp.getBoolean("cache_auto_purge_enabled", true)
        set(v) = storage.editPrefs { putBoolean("cache_auto_purge_enabled", v) }

    override var cacheMinFreeDiskMb: Int
        get() = storage.sp.getInt("cache_min_free_disk_mb", app.linkpoint.core.cache.DiskSpacePolicy.DEFAULT_MIN_FREE_DISK_MB)
            .coerceIn(
                app.linkpoint.core.cache.DiskSpacePolicy.MIN_FREE_DISK_MB,
                app.linkpoint.core.cache.DiskSpacePolicy.MAX_FREE_DISK_MB,
            )
        set(v) = storage.editPrefs {
            putInt(
                "cache_min_free_disk_mb",
                v.coerceIn(
                    app.linkpoint.core.cache.DiskSpacePolicy.MIN_FREE_DISK_MB,
                    app.linkpoint.core.cache.DiskSpacePolicy.MAX_FREE_DISK_MB,
                ),
            )
        }

    override var autoReconnect: Boolean
        get() = storage.sp.getBoolean("auto_reconnect", true)
        set(v) = storage.editPrefs { putBoolean("auto_reconnect", v) }

    override var maxBandwidthKbps: Int
        get() = storage.sp.getInt(Prefs.KEY_MAX_BANDWIDTH_KBPS, app.linkpoint.core.net.Messages.DEFAULT_MAX_BANDWIDTH_KBPS)
            .coerceIn(
                app.linkpoint.core.net.Messages.MIN_MAX_BANDWIDTH_KBPS,
                app.linkpoint.core.net.Messages.MAX_MAX_BANDWIDTH_KBPS,
            )
        set(v) = storage.editPrefs {
            putInt(
                Prefs.KEY_MAX_BANDWIDTH_KBPS,
                v.coerceIn(
                    app.linkpoint.core.net.Messages.MIN_MAX_BANDWIDTH_KBPS,
                    app.linkpoint.core.net.Messages.MAX_MAX_BANDWIDTH_KBPS,
                ),
            )
        }

    override var cellularDataSaverModeKey: String
        get() = storage.sp.getString(Prefs.KEY_CELLULAR_DATA_SAVER_MODE, app.linkpoint.viewer.net.CellularDataSaverMode.DEFAULT.key)
            ?: app.linkpoint.viewer.net.CellularDataSaverMode.DEFAULT.key
        set(v) = storage.editPrefs {
            putString(Prefs.KEY_CELLULAR_DATA_SAVER_MODE, app.linkpoint.viewer.net.CellularDataSaverMode.byKey(v).key)
        }

    override var cellularDataSaverPresetKey: String
        get() = storage.sp.getString(Prefs.KEY_CELLULAR_DATA_SAVER_PRESET, app.linkpoint.viewer.net.CellularDataSaverPreset.DEFAULT.key)
            ?: app.linkpoint.viewer.net.CellularDataSaverPreset.DEFAULT.key
        set(v) = storage.editPrefs {
            putString(Prefs.KEY_CELLULAR_DATA_SAVER_PRESET, app.linkpoint.viewer.net.CellularDataSaverPreset.byKey(v).key)
        }

    override var cellularDataBudgetMb: Int
        get() = app.linkpoint.viewer.net.CellularDataSaverPolicy.clampBudgetMb(
            storage.sp.getInt(Prefs.KEY_CELLULAR_DATA_BUDGET_MB, 0),
        )
        set(v) = storage.editPrefs {
            putInt(
                Prefs.KEY_CELLULAR_DATA_BUDGET_MB,
                app.linkpoint.viewer.net.CellularDataSaverPolicy.clampBudgetMb(v),
            )
        }

    override var keepWifiOn: Boolean
        get() = storage.sp.getBoolean(Prefs.KEY_KEEP_WIFI_ON, true)
        set(v) = storage.editPrefs { putBoolean(Prefs.KEY_KEEP_WIFI_ON, v) }

    override var androidHandoffEnabled: Boolean
        get() = storage.sp.getBoolean(Prefs.KEY_ANDROID_HANDOFF_ENABLED, true)
        set(v) = storage.editPrefs { putBoolean(Prefs.KEY_ANDROID_HANDOFF_ENABLED, v) }

    override var localHandoffReleaseEnabled: Boolean
        get() = storage.sp.getBoolean(Prefs.KEY_LOCAL_HANDOFF_RELEASE_ENABLED, false)
        set(v) = storage.editPrefs { putBoolean(Prefs.KEY_LOCAL_HANDOFF_RELEASE_ENABLED, v) }

    override fun avatarHoverHeight(avatarId: UUID, gridScope: String): Float {
        val scope = resolveGridScope(gridScope)
        val canonicalKey = "avatar_hover_z_${scope}_$avatarId"
        if (storage.sp.contains(canonicalKey)) {
            return storage.sp.getFloat(canonicalKey, 0f).coerceIn(-2.0f, 2.0f)
        }
        val legacyKey = "avatar_hover_z_$avatarId"
        if (storage.sp.contains(legacyKey)) {
            val migrated = storage.sp.getFloat(legacyKey, 0f).coerceIn(-2.0f, 2.0f)
            storage.editPrefs {
                putFloat(canonicalKey, migrated)
                remove(legacyKey)
            }
            return migrated
        }
        return 0f
    }

    override fun setAvatarHoverHeight(avatarId: UUID, zMeters: Float, gridScope: String) {
        val scope = resolveGridScope(gridScope)
        val canonicalKey = "avatar_hover_z_${scope}_$avatarId"
        val legacyKey = "avatar_hover_z_$avatarId"
        val clamped = if (zMeters.isFinite()) zMeters.coerceIn(-2.0f, 2.0f) else 0f
        storage.editPrefs {
            putFloat(canonicalKey, clamped)
            if (storage.sp.contains(legacyKey)) {
                remove(legacyKey)
            }
        }
    }
}
