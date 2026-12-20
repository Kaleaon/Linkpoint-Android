package app.linkpoint.wear.data

import android.content.ComponentName
import android.content.Context
import androidx.core.content.edit
import androidx.wear.tiles.TileService
import androidx.wear.watchface.complications.datasource.ComplicationDataSourceUpdateRequester
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.core.wear.WearDataLayerPaths
import app.linkpoint.core.wear.WearPresenceKeys
import app.linkpoint.core.wear.WearPresenceSnapshot
import app.linkpoint.wear.complication.LinkpointComplicationService
import app.linkpoint.wear.locale.WearLocaleHelper
import app.linkpoint.wear.tile.LinkpointTileService
import com.google.android.gms.wearable.DataMap
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Pure DataMap <-> [WearPresenceSnapshot] codec for the `:wear` companion module.
 */
object WearPresenceDataMapCodec {
    fun fromDataMap(dataMap: DataMap): WearPresenceSnapshot {
        val connected = dataMap.getBoolean(WearPresenceKeys.CONNECTED, false)
        val updatedAtMs = dataMap.getLong(WearPresenceKeys.UPDATED_AT_MS, 0L)
        val appLanguageTag = dataMap.getString(WearPresenceKeys.KEY_APP_LANGUAGE_TAG).orEmpty().trim()
        if (!connected) {
            return WearPresenceSnapshot.OFFLINE.copy(
                updatedAtMs = updatedAtMs.coerceAtLeast(0L),
                appLanguageTag = appLanguageTag,
            )
        }
        return WearPresenceSnapshot(
            connected = true,
            regionName = dataMap.getString(WearPresenceKeys.REGION_NAME),
            onlineFriendsCount = dataMap.getInt(WearPresenceKeys.ONLINE_FRIENDS_COUNT, 0),
            unreadImCount = dataMap.getInt(WearPresenceKeys.UNREAD_IM_COUNT, 0),
            voiceActive = dataMap.getBoolean(WearPresenceKeys.VOICE_ACTIVE, false),
            voiceMuted = dataMap.getBoolean(WearPresenceKeys.VOICE_MUTED, false),
            presenceStatus = PresenceStatus.fromKey(dataMap.getString(WearPresenceKeys.PRESENCE_STATUS)),
            updatedAtMs = updatedAtMs,
            appLanguageTag = appLanguageTag,
        ).normalized()
    }

    fun toDataMap(snapshot: WearPresenceSnapshot): DataMap {
        val norm = snapshot.normalized()
        return DataMap().apply {
            putBoolean(WearPresenceKeys.CONNECTED, norm.connected)
            norm.regionName?.let { region ->
                putString(WearPresenceKeys.REGION_NAME, region)
            }
            putInt(WearPresenceKeys.ONLINE_FRIENDS_COUNT, norm.onlineFriendsCount)
            putInt(WearPresenceKeys.UNREAD_IM_COUNT, norm.unreadImCount)
            putBoolean(WearPresenceKeys.VOICE_ACTIVE, norm.voiceActive)
            putBoolean(WearPresenceKeys.VOICE_MUTED, norm.voiceMuted)
            putString(WearPresenceKeys.PRESENCE_STATUS, norm.presenceStatus.name)
            putLong(WearPresenceKeys.UPDATED_AT_MS, norm.updatedAtMs)
            putString(WearPresenceKeys.KEY_APP_LANGUAGE_TAG, norm.appLanguageTag)
        }
    }
}

/**
 * Watch-local cache of the latest [WearPresenceSnapshot] received from the phone over the
 * Wearable Data Layer. Persists to [android.content.SharedPreferences] so Tiles, Complications,
 * and Wear Compose immediately render the latest known state across process restarts.
 */
object WearPresenceStore {
    private const val PREFS_NAME = "linkpoint_wear_presence"

    private val lock = Any()
    private val _snapshot = MutableStateFlow(WearPresenceSnapshot.OFFLINE)

    @Volatile
    private var hydrated = false

    internal var tileUpdateDispatcher: (Context) -> Unit = { context ->
        val appContext = context.applicationContext ?: context
        val _ = runCatching {
            TileService.getUpdater(appContext).requestUpdate(LinkpointTileService::class.java)
        }
    }

    internal var complicationUpdateDispatcher: (Context) -> Unit = { context ->
        val appContext = context.applicationContext ?: context
        val _ = runCatching {
            ComplicationDataSourceUpdateRequester
                .create(
                    appContext,
                    ComponentName(appContext, LinkpointComplicationService::class.java),
                ).requestUpdateAll()
        }
    }

    internal var localeApplier: (Context, String) -> Unit = { context, languageTag ->
        WearLocaleHelper.applySyncedLocale(context, languageTag)
    }

    val snapshot: StateFlow<WearPresenceSnapshot> = _snapshot.asStateFlow()

    fun read(context: Context): WearPresenceSnapshot {
        if (hydrated) return _snapshot.value
        val loaded = loadFromPreferences(context)
        synchronized(lock) {
            if (!hydrated) {
                _snapshot.value = loaded
                hydrated = true
            }
            return _snapshot.value
        }
    }

    fun update(context: Context, candidate: WearPresenceSnapshot) {
        val normalized = candidate.normalized()
        val loadedBeforeUpdate = if (!hydrated) loadFromPreferences(context) else null
        val changed = synchronized(lock) {
            val prev = if (!hydrated) {
                hydrated = true
                loadedBeforeUpdate ?: loadFromPreferences(context)
            } else {
                _snapshot.value
            }
            _snapshot.value = normalized
            prev != normalized
        }
        saveToPreferences(context, normalized)
        val _ = runCatching { localeApplier(context, normalized.appLanguageTag) }
        if (changed) {
            val _ = runCatching { tileUpdateDispatcher(context) }
            val _ = runCatching { complicationUpdateDispatcher(context) }
        }
    }

    /**
     * Pulls any cached `/linkpoint/presence/snapshot` DataItem from the local Wearable DataClient
     * so cold-launched watch UI immediately reflects the phone's last published state.
     */
    fun hydrateFromDataClient(context: Context) {
        val appContext = context.applicationContext ?: context
        val _ = runCatching {
            val _ = Wearable.getDataClient(appContext)
                .dataItems
                .addOnSuccessListener { buffer ->
                    try {
                        for (item in buffer) {
                            if (item.uri.path == WearDataLayerPaths.PRESENCE_DATA_PATH) {
                                val dataMap = DataMapItem.fromDataItem(item).dataMap
                                update(appContext, WearPresenceDataMapCodec.fromDataMap(dataMap))
                            }
                        }
                    } finally {
                        buffer.release()
                    }
                }
        }
    }

    internal fun resetForTesting() {
        synchronized(lock) {
            hydrated = false
            _snapshot.value = WearPresenceSnapshot.OFFLINE
        }
        tileUpdateDispatcher = { context ->
            val appContext = context.applicationContext ?: context
            val _ = runCatching {
                TileService.getUpdater(appContext).requestUpdate(LinkpointTileService::class.java)
            }
        }
        complicationUpdateDispatcher = { context ->
            val appContext = context.applicationContext ?: context
            val _ = runCatching {
                ComplicationDataSourceUpdateRequester
                    .create(
                        appContext,
                        ComponentName(appContext, LinkpointComplicationService::class.java),
                    ).requestUpdateAll()
            }
        }
        localeApplier = { context, languageTag ->
            WearLocaleHelper.applySyncedLocale(context, languageTag)
        }
    }

    private fun loadFromPreferences(context: Context): WearPresenceSnapshot {
        val prefs = runCatching {
            (context.applicationContext ?: context).getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        }.getOrNull() ?: return WearPresenceSnapshot.OFFLINE

        val connected = prefs.getBoolean(WearPresenceKeys.CONNECTED, false)
        val updatedAtMs = prefs.getLong(WearPresenceKeys.UPDATED_AT_MS, 0L)
        val appLanguageTag = prefs.getString(WearPresenceKeys.KEY_APP_LANGUAGE_TAG, "").orEmpty().trim()
        if (!connected) {
            return WearPresenceSnapshot.OFFLINE.copy(
                updatedAtMs = updatedAtMs.coerceAtLeast(0L),
                appLanguageTag = appLanguageTag,
            )
        }

        return WearPresenceSnapshot(
            connected = true,
            regionName = prefs.getString(WearPresenceKeys.REGION_NAME, null),
            onlineFriendsCount = prefs.getInt(WearPresenceKeys.ONLINE_FRIENDS_COUNT, 0),
            unreadImCount = prefs.getInt(WearPresenceKeys.UNREAD_IM_COUNT, 0),
            voiceActive = prefs.getBoolean(WearPresenceKeys.VOICE_ACTIVE, false),
            voiceMuted = prefs.getBoolean(WearPresenceKeys.VOICE_MUTED, false),
            presenceStatus = PresenceStatus.fromKey(prefs.getString(WearPresenceKeys.PRESENCE_STATUS, null)),
            updatedAtMs = updatedAtMs,
            appLanguageTag = appLanguageTag,
        ).normalized()
    }

    private fun saveToPreferences(context: Context, snapshot: WearPresenceSnapshot) {
        val prefs = runCatching {
            (context.applicationContext ?: context).getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        }.getOrNull() ?: return

        val _ = runCatching {
            prefs.edit {
                putBoolean(WearPresenceKeys.CONNECTED, snapshot.connected)
                putString(WearPresenceKeys.REGION_NAME, snapshot.regionName)
                putInt(WearPresenceKeys.ONLINE_FRIENDS_COUNT, snapshot.onlineFriendsCount)
                putInt(WearPresenceKeys.UNREAD_IM_COUNT, snapshot.unreadImCount)
                putBoolean(WearPresenceKeys.VOICE_ACTIVE, snapshot.voiceActive)
                putBoolean(WearPresenceKeys.VOICE_MUTED, snapshot.voiceMuted)
                putString(WearPresenceKeys.PRESENCE_STATUS, snapshot.presenceStatus.name)
                putLong(WearPresenceKeys.UPDATED_AT_MS, snapshot.updatedAtMs)
                putString(WearPresenceKeys.KEY_APP_LANGUAGE_TAG, snapshot.appLanguageTag)
            }
        }
    }
}
