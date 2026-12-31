package app.linkpoint.viewer.data

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.viewer.theme.DeviceHardwareTier
import app.linkpoint.viewer.theme.defaultUiEffectsEnabled

/**
 * Shared read-only grid-scope contract inherited by domain interfaces whose methods default
 * `gridScope` to [activeGridCacheKey].
 */
interface PrefsGridScope {
    val activeGridCacheKey: String
}

/**
 * Internal storage host contract exposing SharedPreferences, encrypted secrets, file-backed blob
 * storage, layout migration state, and reactive device-tier defaults to [Prefs] domain delegates.
 */
internal interface PrefsStorageHost {
    val sp: SharedPreferences
    val localeSp: SharedPreferences
    val secrets: SecretStore
    val blobStore: PrefsBlobStore
    val defaultContext: Context?
    val migrationState: LayoutPackPrefsMigration.State
    val blobMigrationLock: Any
    val deviceTierDefaults: DeviceTierDefaults
    val hardwareTier: DeviceHardwareTier
    val defaultUiEffectsEnabled: Boolean
    val effectiveDefaultKeepWorldSceneInBackground: Boolean
    val prefs: Prefs

    fun editPrefs(
        commit: Boolean = false,
        block: SharedPreferences.Editor.() -> Unit,
    )
}

internal class DefaultPrefsStorageHost(
    override val sp: SharedPreferences,
    deviceTierDefaults: DeviceTierDefaults,
    hardwareTier: DeviceHardwareTier,
    private val baseKeepWorldSceneInBackground: Boolean,
    override val secrets: SecretStore,
    override val localeSp: SharedPreferences,
    override val defaultContext: Context?,
    override val blobStore: PrefsBlobStore,
) : PrefsStorageHost {
    @Volatile
    override var deviceTierDefaults: DeviceTierDefaults = deviceTierDefaults
        private set

    @Volatile
    override var hardwareTier: DeviceHardwareTier = hardwareTier
        private set

    override val migrationState: LayoutPackPrefsMigration.State = LayoutPackPrefsMigration.State(sp)
    override val blobMigrationLock: Any = Any()

    private lateinit var boundPrefs: Prefs

    override val prefs: Prefs
        get() = boundPrefs

    fun bind(prefs: Prefs) {
        boundPrefs = prefs
    }

    override val defaultUiEffectsEnabled: Boolean
        get() = defaultUiEffectsEnabled(hardwareTier)

    override val effectiveDefaultKeepWorldSceneInBackground: Boolean
        get() = deviceTierDefaults.keepWorldSceneInBackground && baseKeepWorldSceneInBackground

    fun updateDeviceTierDefaults(next: DeviceTierDefaults) {
        deviceTierDefaults = next
        if (next.tier == DeviceTier.CONSTRAINED) {
            hardwareTier = DeviceHardwareTier.CONSTRAINED
        }
    }

    override fun editPrefs(
        commit: Boolean,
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
}
