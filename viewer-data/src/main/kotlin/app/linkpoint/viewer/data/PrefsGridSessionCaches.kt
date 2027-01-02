package app.linkpoint.viewer.data

import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.cache.CacheBucket
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.login.AccountKey
import app.linkpoint.core.login.Grid
import java.util.Locale
import java.util.UUID

/** Shared active grid cache scope accessor for domain interfaces with grid-scoped defaults. */
interface PrefsGridScope {
    /**
     * Active grid cache namespace key used to isolate per-grid and per-agent cached preferences
     * (mute lists, notification center history, avatar overrides, hover heights) across grids even
     * when two grids share the same agent UUID.
     */
    var activeGridCacheKey: String
}

/** Grid identity, login session, disk cache, network/handoff, and session-cache preference facade. */
interface PrefsGridSessionCaches : PrefsGridScope {
    var gridKey: String
    var rememberedName: String
    var remember: Boolean
    var startLocation: String
    var localGridEnabled: Boolean
    var localGridShareable: Boolean
    val localGridAccessCode: String

    /** A random id for this install, hashed into the login's id0/mac fields. */
    val deviceId: String

    /**
     * ID of the latest unacknowledged fatal/native crash report awaiting user review on LoginScreen.
     * Written via [setUnacknowledgedCrashIdSync] (`commit = true`) inside `UncaughtExceptionHandler` so
     * it is guaranteed to flush before the OS terminates the crashing process.
     */
    val unacknowledgedCrashId: String?

    /**
     * Async update using `apply()` for normal UI and background-worker paths.
     * Reserve [setUnacknowledgedCrashIdSync] (`commit = true`) strictly for the dying
     * `UncaughtExceptionHandler` path so the UI thread never blocks on disk flushes.
     */
    fun setUnacknowledgedCrashId(reportId: String?)

    fun setUnacknowledgedCrashIdSync(reportId: String?)

    /** Load the cached pipe-delimited mute list and CRC for [agentId] on [gridScope], or null when uncached. */
    fun loadCachedMuteList(agentId: UUID, gridScope: String = activeGridCacheKey): app.linkpoint.core.model.CachedMuteList?

    /**
     * Persist the pipe-delimited mute list text and its `LLCRC` for [agentId] on [gridScope].
     * Payloads exceeding [Prefs.MAX_CACHED_MUTE_LIST_BYTES] UTF-8 bytes are rejected and any previously
     * cached mute list for `(gridScope, agentId)` is removed to avoid unbounded storage or CRC drift.
     */
    fun saveCachedMuteList(agentId: UUID, rawText: String, crc: Long, gridScope: String = activeGridCacheKey)

    /** [app.linkpoint.core.model.MuteCacheStore] backed by SharedPreferences, isolated per active grid. */
    val muteCacheStore: app.linkpoint.core.model.MuteCacheStore

    /** Load persisted per-agent Notification Center items and Do Not Disturb state for [gridScope]. */
    fun loadNotifications(agentId: UUID, gridScope: String = activeGridCacheKey): app.linkpoint.core.model.PersistedNotifications?

    /** Persist per-agent Notification Center items (capped at 200) and Do Not Disturb state for [gridScope]. */
    fun saveNotifications(agentId: UUID, state: app.linkpoint.core.model.PersistedNotifications, gridScope: String = activeGridCacheKey)

    /** [app.linkpoint.core.model.NotificationStore] backed by SharedPreferences. */
    val notificationStore: app.linkpoint.core.model.NotificationStore

    /**
     * Purges ephemeral per-grid session caches (`mute_raw_*`, `mute_crc_*`, `last_mute_crc`,
     * `notifications_*`, `cached_favorites_*`, `outfit_metadata_v1_*`, `recent_people_v1_*`,
     * `recent_teleports_*`) for [gridCacheKey] only (covering both canonical and legacy key
     * variants) while preserving shared app preferences, credentials, ToS flags, and user-authored
     * settings.
     */
    fun clearGridSessionCaches(gridCacheKey: String)

    /**
     * Purges ephemeral session caches (`mute_raw_*`, `mute_crc_*`, `last_mute_crc`,
     * `notifications_*`, `cached_favorites_*`, `outfit_metadata_v1_*`, `recent_people_v1_*`,
     * `recent_teleports_*`) across ALL grids while preserving shared app preferences, credentials,
     * ToS flags, and user-authored settings.
     */
    fun clearAllGridSessionCaches()

    /**
     * Background compaction pass that migrates any remaining legacy heavy blob keys
     * (`mute_raw_*`, `mute_crc_*`, `asset_blacklist_v1_*`, `contact_sets_v1_*`, `contacts_v2_*`,
     * `parcel_venue_profiles_v1_*`) out of `linkpoint` [android.content.SharedPreferences] into atomic scoped
     * files under [Prefs.blobStore] without populating the in-memory cache.
     *
     * Legacy keys are deleted from [Prefs.sp] only after their corresponding atomic file write succeeds.
     * Safe to invoke from a background dispatcher during startup.
     */
    fun migrateLegacyBlobsToFiles(): Int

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

    /** Optional hourly metered burn-rate target in MB/hr (`0` disables hourly target warnings). */
    var cellularHourlyDataBudgetMb: Int

    /** Opt-in thermal-linked preset step-down under sustained thermal pressure or GPU overload. */
    var cellularThermalCoordinationEnabled: Boolean

    /** Hold a WiFi lock while connected (Lumiya's keep_wifi_on, default on). */
    var keepWifiOn: Boolean

    /** Preferred web browser behavior for user-triggered http(s) links. */
    var preferredBrowserBehavior: PreferredBrowserBehavior

    /** Android 17 Handoff (Continue On) support for transferring session navigation to nearby devices. */
    var androidHandoffEnabled: Boolean

    /**
     * Opt-in local-network session release over NsdManager/mDNS during Android 17 Handoff.
     * Defaults to false until the user explicitly opts in.
     */
    var localHandoffReleaseEnabled: Boolean

    /** Per-grid persisted recent teleport history for the searchable dropdown picker. */
    fun loadRecentTeleportLocations(gridKey: String): List<app.linkpoint.core.model.TeleportHistoryEntry>

    fun saveRecentTeleportLocations(
        gridKey: String,
        entries: List<app.linkpoint.core.model.TeleportHistoryEntry>,
    )

    fun clearRecentTeleportLocations(gridKey: String)

    /** Total persisted recent teleport locations across all grids. */
    fun countAllRecentTeleportLocations(): Int

    /** Clears persisted recent teleport history across all grids without altering other preferences. */
    fun clearAllRecentTeleportLocations()
}

internal class PrefsGridSessionCachesDelegate(
    private val host: PrefsStorageHost,
) : PrefsGridSessionCaches {
    @Volatile
    private var activeGridCacheKeyValue: String = GridCacheKey.DEFAULT

    fun initializeActiveGridCacheKey() {
        activeGridCacheKeyValue = host.owner.canonicalGridCacheKey(gridKey)
    }

    override var gridKey: String
        get() {
            val stored = host.sp.getString("grid", "agni") ?: "agni"
            if (stored != Grid.LEGACY_MOCK_KEY) return stored
            host.editPrefs { putString("grid", Grid.LOCAL.key) }
            return Grid.LOCAL.key
        }
        set(v) = host.editPrefs { putString("grid", v) }

    override var activeGridCacheKey: String
        get() = activeGridCacheKeyValue
        set(value) {
            val resolved = host.owner.resolveGridScope(value)
            if (activeGridCacheKeyValue != resolved) {
                activeGridCacheKeyValue = resolved
                host.blobStore.evictMemoryCache()
            }
        }

    fun canonicalGridCacheKeyImpl(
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

    fun resolveGridScopeImpl(
        gridScope: String,
        customGrids: List<Grid>,
    ): String {
        val clean = gridScope.trim().lowercase(Locale.US)
        if (clean.isEmpty()) return GridCacheKey.DEFAULT
        val customByKey = customGrids.firstOrNull { it.key.trim().lowercase(Locale.US) == clean }
        if (customByKey != null) return GridCacheKey.fromGrid(customByKey)
        return GridCacheKey.sanitize(clean)
    }

    fun canonicalAccountScopeImpl(
        gridKey: String,
        residentName: String,
        customGrids: List<Grid>,
    ): String {
        val gridCacheKey = canonicalGridCacheKeyImpl(gridKey, customGrids)
        val cleanName = residentName.trim().ifBlank { "resident" }
        val accountHash = AccountKey.of(gridCacheKey, cleanName)
        return "${gridCacheKey}_$accountHash"
    }

    override var rememberedName: String
        get() = host.sp.getString("name", "") ?: ""
        set(v) = host.editPrefs { putString("name", v) }

    override var remember: Boolean
        get() = host.sp.getBoolean("remember", true)
        set(v) = host.editPrefs { putBoolean("remember", v) }

    override var startLocation: String
        get() = host.sp.getString("start", "last") ?: "last"
        set(v) = host.editPrefs { putString("start", v) }

    override var localGridEnabled: Boolean
        get() = host.sp.getBoolean("local_grid_enabled", false)
        set(v) = host.editPrefs { putBoolean("local_grid_enabled", v) }

    override var localGridShareable: Boolean
        get() = host.sp.getBoolean("local_grid_shareable", false)
        set(v) = host.editPrefs { putBoolean("local_grid_shareable", v) }

    override val localGridAccessCode: String
        get() {
            host.secrets.get(Prefs.LOCAL_GRID_ACCESS_CODE).takeIf { it.isNotBlank() }?.let { return it }
            val generated = java.security.SecureRandom().nextInt(100_000_000).toString().padStart(8, '0')
            host.secrets.put(Prefs.LOCAL_GRID_ACCESS_CODE, generated)
            return host.secrets.get(Prefs.LOCAL_GRID_ACCESS_CODE).takeIf { it.isNotBlank() }
                ?: throw IllegalStateException("Secure storage is unavailable for the local region invite code")
        }

    override val deviceId: String
        get() = host.sp.getString("device", null) ?: UUID.randomUUID().toString().also {
            host.editPrefs { putString("device", it) }
        }

    override val unacknowledgedCrashId: String?
        get() = host.sp.getString("bug_unacknowledged_crash_id", null)?.takeIf { it.isNotBlank() }

    override fun setUnacknowledgedCrashId(reportId: String?) {
        val normalized = reportId?.takeIf { it.isNotBlank() }
        if (normalized == unacknowledgedCrashId) return
        host.editPrefs {
            if (normalized == null) {
                remove("bug_unacknowledged_crash_id")
            } else {
                putString("bug_unacknowledged_crash_id", normalized)
            }
        }
    }

    @android.annotation.SuppressLint("ApplySharedPref")
    override fun setUnacknowledgedCrashIdSync(reportId: String?) {
        host.editPrefs(commit = true) {
            if (reportId.isNullOrBlank()) {
                remove("bug_unacknowledged_crash_id")
            } else {
                putString("bug_unacknowledged_crash_id", reportId)
            }
        }
    }

    override fun loadCachedMuteList(agentId: UUID, gridScope: String): app.linkpoint.core.model.CachedMuteList? = host.owner.loadCachedMuteListImpl(agentId, gridScope)

    override fun saveCachedMuteList(agentId: UUID, rawText: String, crc: Long, gridScope: String) = host.owner.saveCachedMuteListImpl(agentId, rawText, crc, gridScope)

    override val muteCacheStore: app.linkpoint.core.model.MuteCacheStore = object : app.linkpoint.core.model.MuteCacheStore {
        override fun load(agentId: UUID) = loadCachedMuteList(agentId)
        override fun save(agentId: UUID, rawText: String, crc: Long) = saveCachedMuteList(agentId, rawText, crc)
    }

    override fun loadNotifications(agentId: UUID, gridScope: String): app.linkpoint.core.model.PersistedNotifications? {
        val scope = host.owner.resolveGridScope(gridScope)
        val raw = host.sp.getString("notifications_${scope}_$agentId", null) ?: return null
        return app.linkpoint.core.model.NotificationCodec.decode(raw)
    }

    override fun saveNotifications(agentId: UUID, state: app.linkpoint.core.model.PersistedNotifications, gridScope: String) {
        val scope = host.owner.resolveGridScope(gridScope)
        val encoded = app.linkpoint.core.model.NotificationCodec.encode(state)
        host.editPrefs { putString("notifications_${scope}_$agentId", encoded) }
    }

    override val notificationStore: app.linkpoint.core.model.NotificationStore = object : app.linkpoint.core.model.NotificationStore {
        override fun load(agentId: UUID) = loadNotifications(agentId)
        override fun save(agentId: UUID, state: app.linkpoint.core.model.PersistedNotifications) = saveNotifications(agentId, state)
    }

    override fun clearGridSessionCaches(gridCacheKey: String) = host.owner.clearGridSessionCachesImpl(gridCacheKey)

    override fun clearAllGridSessionCaches() {
        synchronized(host.blobMigrationLock) {
            if (host.blobStore.isFileBacked) {
                val _ = host.blobStore.deleteAll(setOf(PrefsBlobNamespace.MUTE_LIST))
            }
            val keysToRemove = host.sp.all.keys.filter { storedKey ->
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
            host.editPrefs {
                for (k in keysToRemove) {
                    remove(k)
                }
            }
        }
    }

    override fun migrateLegacyBlobsToFiles(): Int = host.owner.migrateLegacyBlobsToFilesImpl()

    override var cacheTotalLimitMb: Int
        get() = host.sp.getInt("cache_total_limit_mb", host.deviceTierDefaults.cacheTotalLimitMb)
            .coerceIn(AssetCacheManager.MIN_TOTAL_CACHE_MB, AssetCacheManager.MAX_TOTAL_CACHE_MB)
        set(v) = host.editPrefs {
            putInt(
                "cache_total_limit_mb",
                v.coerceIn(AssetCacheManager.MIN_TOTAL_CACHE_MB, AssetCacheManager.MAX_TOTAL_CACHE_MB),
            )
        }

    override var cacheLocationExternal: Boolean
        get() = host.sp.getBoolean("cache_location_external", false)
        set(v) = host.editPrefs { putBoolean("cache_location_external", v) }

    override fun isCacheBucketEnabled(bucket: CacheBucket): Boolean = host.sp.getBoolean("cache_bucket_${bucket.dirName}", true)

    override fun setCacheBucketEnabled(bucket: CacheBucket, enabled: Boolean) {
        host.editPrefs { putBoolean("cache_bucket_${bucket.dirName}", enabled) }
    }

    override var cacheAutoPurgeEnabled: Boolean
        get() = host.sp.getBoolean("cache_auto_purge_enabled", true)
        set(v) = host.editPrefs { putBoolean("cache_auto_purge_enabled", v) }

    override var cacheMinFreeDiskMb: Int
        get() = host.sp.getInt("cache_min_free_disk_mb", app.linkpoint.core.cache.DiskSpacePolicy.DEFAULT_MIN_FREE_DISK_MB)
            .coerceIn(
                app.linkpoint.core.cache.DiskSpacePolicy.MIN_FREE_DISK_MB,
                app.linkpoint.core.cache.DiskSpacePolicy.MAX_FREE_DISK_MB,
            )
        set(v) = host.editPrefs {
            putInt(
                "cache_min_free_disk_mb",
                v.coerceIn(
                    app.linkpoint.core.cache.DiskSpacePolicy.MIN_FREE_DISK_MB,
                    app.linkpoint.core.cache.DiskSpacePolicy.MAX_FREE_DISK_MB,
                ),
            )
        }

    override var autoReconnect: Boolean
        get() = host.sp.getBoolean("auto_reconnect", true)
        set(v) = host.editPrefs { putBoolean("auto_reconnect", v) }

    override var maxBandwidthKbps: Int
        get() = host.sp.getInt(Prefs.KEY_MAX_BANDWIDTH_KBPS, app.linkpoint.core.net.Messages.DEFAULT_MAX_BANDWIDTH_KBPS)
            .coerceIn(
                app.linkpoint.core.net.Messages.MIN_MAX_BANDWIDTH_KBPS,
                app.linkpoint.core.net.Messages.MAX_MAX_BANDWIDTH_KBPS,
            )
        set(v) = host.editPrefs {
            putInt(
                Prefs.KEY_MAX_BANDWIDTH_KBPS,
                v.coerceIn(
                    app.linkpoint.core.net.Messages.MIN_MAX_BANDWIDTH_KBPS,
                    app.linkpoint.core.net.Messages.MAX_MAX_BANDWIDTH_KBPS,
                ),
            )
        }

    override var cellularDataSaverModeKey: String
        get() = host.sp.getString(Prefs.KEY_CELLULAR_DATA_SAVER_MODE, app.linkpoint.viewer.net.CellularDataSaverMode.DEFAULT.key)
            ?: app.linkpoint.viewer.net.CellularDataSaverMode.DEFAULT.key
        set(v) = host.editPrefs {
            putString(Prefs.KEY_CELLULAR_DATA_SAVER_MODE, app.linkpoint.viewer.net.CellularDataSaverMode.byKey(v).key)
        }

    override var cellularDataSaverPresetKey: String
        get() = host.sp.getString(Prefs.KEY_CELLULAR_DATA_SAVER_PRESET, app.linkpoint.viewer.net.CellularDataSaverPreset.DEFAULT.key)
            ?: app.linkpoint.viewer.net.CellularDataSaverPreset.DEFAULT.key
        set(v) = host.editPrefs {
            putString(Prefs.KEY_CELLULAR_DATA_SAVER_PRESET, app.linkpoint.viewer.net.CellularDataSaverPreset.byKey(v).key)
        }

    override var cellularDataBudgetMb: Int
        get() = app.linkpoint.viewer.net.CellularDataSaverPolicy.clampBudgetMb(
            host.sp.getInt(Prefs.KEY_CELLULAR_DATA_BUDGET_MB, 0),
        )
        set(v) = host.editPrefs {
            putInt(
                Prefs.KEY_CELLULAR_DATA_BUDGET_MB,
                app.linkpoint.viewer.net.CellularDataSaverPolicy.clampBudgetMb(v),
            )
        }

    override var cellularHourlyDataBudgetMb: Int
        get() = app.linkpoint.viewer.net.CellularDataSaverPolicy.clampHourlyBudgetMb(
            host.sp.getInt(Prefs.KEY_CELLULAR_HOURLY_DATA_BUDGET_MB, 0),
        )
        set(v) = host.editPrefs {
            putInt(
                Prefs.KEY_CELLULAR_HOURLY_DATA_BUDGET_MB,
                app.linkpoint.viewer.net.CellularDataSaverPolicy.clampHourlyBudgetMb(v),
            )
        }

    override var cellularThermalCoordinationEnabled: Boolean
        get() = host.sp.getBoolean(Prefs.KEY_CELLULAR_THERMAL_COORDINATION_ENABLED, false)
        set(v) = host.editPrefs { putBoolean(Prefs.KEY_CELLULAR_THERMAL_COORDINATION_ENABLED, v) }

    override var keepWifiOn: Boolean
        get() = host.sp.getBoolean(Prefs.KEY_KEEP_WIFI_ON, true)
        set(v) = host.editPrefs { putBoolean(Prefs.KEY_KEEP_WIFI_ON, v) }

    override var preferredBrowserBehavior: PreferredBrowserBehavior
        get() = PreferredBrowserBehavior.fromKey(
            host.sp.getString(
                Prefs.KEY_PREFERRED_BROWSER_BEHAVIOR,
                PreferredBrowserBehavior.DEFAULT.storageKey,
            ),
        )
        set(v) = host.editPrefs {
            putString(Prefs.KEY_PREFERRED_BROWSER_BEHAVIOR, v.storageKey)
        }

    override var androidHandoffEnabled: Boolean
        get() = host.sp.getBoolean(Prefs.KEY_ANDROID_HANDOFF_ENABLED, true)
        set(v) = host.editPrefs { putBoolean(Prefs.KEY_ANDROID_HANDOFF_ENABLED, v) }

    override var localHandoffReleaseEnabled: Boolean
        get() = host.sp.getBoolean(Prefs.KEY_LOCAL_HANDOFF_RELEASE_ENABLED, false)
        set(v) = host.editPrefs { putBoolean(Prefs.KEY_LOCAL_HANDOFF_RELEASE_ENABLED, v) }

    override fun loadRecentTeleportLocations(gridKey: String): List<app.linkpoint.core.model.TeleportHistoryEntry> = host.owner.loadRecentTeleportLocationsImpl(gridKey)

    override fun saveRecentTeleportLocations(
        gridKey: String,
        entries: List<app.linkpoint.core.model.TeleportHistoryEntry>,
    ) = host.owner.saveRecentTeleportLocationsImpl(gridKey, entries)

    override fun clearRecentTeleportLocations(gridKey: String) = host.owner.clearRecentTeleportLocationsImpl(gridKey)

    override fun countAllRecentTeleportLocations(): Int = host.owner.countAllRecentTeleportLocationsImpl()

    override fun clearAllRecentTeleportLocations() = host.owner.clearAllRecentTeleportLocationsImpl()
}

internal fun Prefs.matchesFixedSuffixScopedKey(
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

internal fun Prefs.matchesAccountScopedKey(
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
