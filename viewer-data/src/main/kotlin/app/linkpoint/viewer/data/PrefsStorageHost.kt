package app.linkpoint.viewer.data

import android.app.ActivityManager
import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.login.Grid
import app.linkpoint.viewer.theme.DeviceHardwareTier
import app.linkpoint.viewer.theme.defaultUiEffectsEnabled
import java.util.Locale

/**
 * Internal storage host contract shared by [Prefs] and its Kotlin `by`-delegated domain facades.
 */
internal class PrefsStorageHost(
    val sp: SharedPreferences,
    deviceTierDefaults: DeviceTierDefaults,
    hardwareTier: DeviceHardwareTier,
    private val baseKeepWorldSceneInBackground: Boolean,
    val secrets: SecretStore,
    val localeSp: SharedPreferences,
    val defaultContext: Context?,
    val blobStore: PrefsBlobStore,
) {
    @Volatile
    var deviceTierDefaults: DeviceTierDefaults = deviceTierDefaults
        private set

    @Volatile
    var hardwareTier: DeviceHardwareTier = hardwareTier
        private set

    val migrationState = LayoutPackPrefsMigration.State(sp)
    val blobMigrationLock = Any()

    val defaultUiEffectsEnabled: Boolean
        get() = defaultUiEffectsEnabled(hardwareTier)

    val effectiveDefaultKeepWorldSceneInBackground: Boolean
        get() = deviceTierDefaults.keepWorldSceneInBackground && baseKeepWorldSceneInBackground

    fun updateDeviceTierDefaults(next: DeviceTierDefaults) {
        deviceTierDefaults = next
        if (next.tier == DeviceTier.CONSTRAINED) {
            hardwareTier = DeviceHardwareTier.CONSTRAINED
        }
    }

    inline fun editPrefs(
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

    fun loadCustomGridsFromStorage(): List<Grid> = Grid.decodeCustomList(sp.getString("custom_grids", null))
}

internal fun resolveDefaultKeepWorldSceneInBackgroundInternal(
    isLowRamDevice: Boolean,
    totalMemBytes: Long,
): Boolean = !isLowRamDevice && (totalMemBytes <= 0L || totalMemBytes >= Prefs.KEEP_WORLD_IN_BACKGROUND_MIN_RAM_BYTES)

internal fun resolveDefaultKeepWorldSceneInBackgroundInternal(context: Context): Boolean {
    val am = context.getSystemService(ActivityManager::class.java) ?: return true
    val memInfo = ActivityManager.MemoryInfo()
    am.getMemoryInfo(memInfo)
    return resolveDefaultKeepWorldSceneInBackgroundInternal(
        isLowRamDevice = am.isLowRamDevice,
        totalMemBytes = memInfo.totalMem,
    )
}

internal fun normalizeNotificationToneUriInternal(uri: String?): String? {
    val clean = uri?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    return if (clean.equals(Prefs.NOTIFICATION_TONE_SILENT, ignoreCase = true)) {
        Prefs.NOTIFICATION_TONE_SILENT
    } else {
        clean
    }
}

internal fun readAndMigrateLocaleTagInternal(
    localeSp: SharedPreferences,
    legacySp: SharedPreferences,
): String {
    if (localeSp.contains(Prefs.KEY_APP_LANGUAGE_TAG)) {
        return localeSp.getString(Prefs.KEY_APP_LANGUAGE_TAG, "") ?: ""
    }
    if (localeSp === legacySp) {
        return ""
    }
    val legacyCanonical = legacySp.getString(Prefs.KEY_APP_LANGUAGE_TAG, "").orEmpty()
    val legacyRaw = legacyCanonical.ifBlank {
        legacySp.getString(Prefs.KEY_APP_LOCALE_TAGS, "").orEmpty()
    }
    if (legacyRaw.isNotBlank()) {
        val migrated = ViewerDataHostBridge.normalizeStoredLanguageTag(legacyRaw)
        localeSp.edit { putString(Prefs.KEY_APP_LANGUAGE_TAG, migrated) }
        legacySp.edit {
            remove(Prefs.KEY_APP_LANGUAGE_TAG)
            remove(Prefs.KEY_APP_LOCALE_TAGS)
        }
        return migrated
    }
    return ""
}

internal fun readAppLanguageTagInternal(context: Context): String {
    val localeSp = context.getSharedPreferences(Prefs.LOCALE_PREFS_NAME, Context.MODE_PRIVATE)
    val legacySp = context.getSharedPreferences(Prefs.PREFS_NAME, Context.MODE_PRIVATE)
    val tag = readAndMigrateLocaleTagInternal(localeSp, legacySp)
    return ViewerDataHostBridge.normalizeStoredLanguageTag(tag)
}

internal fun countAffectedSavedAccountsForCustomGridInternal(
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
