package app.linkpoint.viewer.data

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.viewer.theme.DeviceHardwareTier
import app.linkpoint.viewer.theme.defaultUiEffectsEnabled

/**
 * Internal storage host contract exposing persisted preference stores, device-tier defaults,
 * migration state, and atomic editor helpers to [Prefs] domain delegates.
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
    val owner: Prefs

    fun editPrefs(
        commit: Boolean = false,
        block: SharedPreferences.Editor.() -> Unit,
    )

    fun updateDeviceTierDefaults(next: DeviceTierDefaults)
}

internal class DefaultPrefsStorageHost(
    override val sp: SharedPreferences,
    override val localeSp: SharedPreferences,
    override val secrets: SecretStore,
    override val blobStore: PrefsBlobStore,
    override val defaultContext: Context?,
    deviceTierDefaults: DeviceTierDefaults,
    hardwareTier: DeviceHardwareTier,
    private val baseKeepWorldSceneInBackground: Boolean,
) : PrefsStorageHost {
    @Volatile
    override var deviceTierDefaults: DeviceTierDefaults = deviceTierDefaults
        private set

    @Volatile
    override var hardwareTier: DeviceHardwareTier = hardwareTier
        private set

    override val migrationState: LayoutPackPrefsMigration.State = LayoutPackPrefsMigration.State(sp)
    override val blobMigrationLock: Any = Any()

    private lateinit var boundOwner: Prefs

    override val owner: Prefs
        get() = boundOwner

    fun bindOwner(prefs: Prefs) {
        boundOwner = prefs
    }

    override val defaultUiEffectsEnabled: Boolean
        get() = defaultUiEffectsEnabled(hardwareTier)

    override val effectiveDefaultKeepWorldSceneInBackground: Boolean
        get() = deviceTierDefaults.keepWorldSceneInBackground && baseKeepWorldSceneInBackground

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

    override fun updateDeviceTierDefaults(next: DeviceTierDefaults) {
        deviceTierDefaults = next
        if (next.tier == DeviceTier.CONSTRAINED) {
            hardwareTier = DeviceHardwareTier.CONSTRAINED
        }
    }
}
