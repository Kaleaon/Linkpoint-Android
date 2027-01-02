package app.linkpoint.wear.data

import android.content.ComponentName
import android.content.Context
import androidx.core.content.edit
import androidx.wear.tiles.TileService
import androidx.wear.watchface.complications.datasource.ComplicationDataSourceUpdateRequester
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.core.wear.WearCameraStatusSnapshot
import app.linkpoint.core.wear.WearColorVisionMode
import app.linkpoint.core.wear.WearCompanionKeys
import app.linkpoint.core.wear.WearDataLayerPaths
import app.linkpoint.core.wear.WearGesturesSnapshot
import app.linkpoint.core.wear.WearImUnreadSnapshot
import app.linkpoint.core.wear.WearLocalChatSnapshot
import app.linkpoint.core.wear.WearOffersSnapshot
import app.linkpoint.core.wear.WearOutfitsSnapshot
import app.linkpoint.core.wear.WearPresenceKeys
import app.linkpoint.core.wear.WearPresenceSnapshot
import app.linkpoint.core.wear.WearRadarSnapshot
import app.linkpoint.core.wear.WearRoutinesSnapshot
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
 * Pure DataMap -> Wear snapshot decoders for the `:wear` companion module.
 */
object WearPresenceDataMapCodec {
    fun fromDataMap(dataMap: DataMap): WearPresenceSnapshot {
        val connected = dataMap.getBoolean(WearPresenceKeys.CONNECTED, false)
        val updatedAtMs = dataMap.getLong(WearPresenceKeys.UPDATED_AT_MS, 0L)
        val appLanguageTag = dataMap.getString(WearPresenceKeys.KEY_APP_LANGUAGE_TAG).orEmpty().trim()
        val uiSoundsEnabled = dataMap.getBoolean(WearPresenceKeys.KEY_UI_SOUNDS_ENABLED, true)
        val hapticFeedbackEnabled = dataMap.getBoolean(WearPresenceKeys.KEY_HAPTIC_FEEDBACK_ENABLED, true)
        val paletteKey = dataMap.getString(WearPresenceKeys.KEY_PALETTE_KEY).orEmpty().trim()
        val layoutPackKey = dataMap.getString(WearPresenceKeys.KEY_LAYOUT_PACK_KEY).orEmpty().trim()
        val highContrast = dataMap.getBoolean(WearPresenceKeys.KEY_HIGH_CONTRAST, false)
        val colorVisionMode = WearColorVisionMode.fromKey(dataMap.getString(WearPresenceKeys.KEY_COLOR_VISION_MODE))
        if (!connected) {
            return WearPresenceSnapshot.OFFLINE.copy(
                updatedAtMs = updatedAtMs.coerceAtLeast(0L),
                appLanguageTag = appLanguageTag,
                uiSoundsEnabled = uiSoundsEnabled,
                hapticFeedbackEnabled = hapticFeedbackEnabled,
                paletteKey = paletteKey,
                layoutPackKey = layoutPackKey,
                highContrast = highContrast,
                colorVisionMode = colorVisionMode,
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
            uiSoundsEnabled = uiSoundsEnabled,
            hapticFeedbackEnabled = hapticFeedbackEnabled,
            paletteKey = paletteKey,
            layoutPackKey = layoutPackKey,
            highContrast = highContrast,
            colorVisionMode = colorVisionMode,
        ).normalized()
    }

    fun unreadImsFromDataMap(dataMap: DataMap): WearImUnreadSnapshot = WearImUnreadSnapshot.fromJsonString(dataMap.getString(WearCompanionKeys.PAYLOAD_JSON))

    fun radarFromDataMap(dataMap: DataMap): WearRadarSnapshot = WearRadarSnapshot.fromJsonString(dataMap.getString(WearCompanionKeys.PAYLOAD_JSON))

    fun routinesFromDataMap(dataMap: DataMap): WearRoutinesSnapshot = WearRoutinesSnapshot.fromJsonString(dataMap.getString(WearCompanionKeys.PAYLOAD_JSON))

    fun cameraStatusFromDataMap(dataMap: DataMap): WearCameraStatusSnapshot = WearCameraStatusSnapshot.fromJsonString(dataMap.getString(WearCompanionKeys.PAYLOAD_JSON))

    fun offersFromDataMap(dataMap: DataMap): WearOffersSnapshot = WearOffersSnapshot.fromJsonString(dataMap.getString(WearCompanionKeys.PAYLOAD_JSON))

    fun outfitsFromDataMap(dataMap: DataMap): WearOutfitsSnapshot = WearOutfitsSnapshot.fromJsonString(dataMap.getString(WearCompanionKeys.PAYLOAD_JSON))

    fun localChatFromDataMap(dataMap: DataMap): WearLocalChatSnapshot = WearLocalChatSnapshot.fromJsonString(dataMap.getString(WearCompanionKeys.PAYLOAD_JSON))

    fun gesturesFromDataMap(dataMap: DataMap): WearGesturesSnapshot = WearGesturesSnapshot.fromJsonString(dataMap.getString(WearCompanionKeys.PAYLOAD_JSON))
}

/**
 * Watch-local cache of the latest presence and interactive companion snapshots received from the
 * phone over the Wearable Data Layer. Persists to [android.content.SharedPreferences] so Tiles,
 * Complications, and Wear Compose immediately render the latest known state across process restarts.
 */
object WearPresenceStore {
    private const val PREFS_NAME = "linkpoint_wear_presence"
    private const val KEY_IM_UNREAD_JSON = "im_unread_json"
    private const val KEY_RADAR_JSON = "radar_nearby_json"
    private const val KEY_ROUTINES_JSON = "routines_state_json"
    private const val KEY_CAMERA_STATUS_JSON = "camera_status_json"
    private const val KEY_OFFERS_JSON = "offers_pending_json"
    private const val KEY_OUTFITS_JSON = "outfits_saved_json"
    private const val KEY_LOCAL_CHAT_JSON = "local_chat_json"
    private const val KEY_GESTURES_JSON = "gestures_active_json"
    private const val KEY_LOCAL_UI_AUDIO_MUTED = "local_ui_audio_muted"
    private const val KEY_OFF_WRIST_AWAY_ENABLED = "off_wrist_away_enabled"
    private const val KEY_OFF_WRIST_AUTO_AWAY_ACTIVE = "off_wrist_auto_away_active"

    private val lock = Any()
    private val _snapshot = MutableStateFlow(WearPresenceSnapshot.OFFLINE)
    private val _unreadIms = MutableStateFlow(WearImUnreadSnapshot.EMPTY)
    private val _nearbyRadar = MutableStateFlow(WearRadarSnapshot.EMPTY)
    private val _routines = MutableStateFlow(WearRoutinesSnapshot.EMPTY)
    private val _cameraStatus = MutableStateFlow(WearCameraStatusSnapshot.IDLE)
    private val _pendingOffers = MutableStateFlow(WearOffersSnapshot.EMPTY)
    private val _savedOutfits = MutableStateFlow(WearOutfitsSnapshot.EMPTY)
    private val _localChat = MutableStateFlow(WearLocalChatSnapshot.EMPTY)
    private val _activeGestures = MutableStateFlow(WearGesturesSnapshot.EMPTY)
    private val _localUiAudioMuted = MutableStateFlow(false)
    private val _offWristAwayEnabled = MutableStateFlow(false)
    private val _offWristAutoAwayActive = MutableStateFlow(false)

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

    internal var offWristCoordinatorReconciler: (Context) -> Unit = { context ->
        val _ = WearOffWristAwayCoordinator.reconcile(context)
    }

    val snapshot: StateFlow<WearPresenceSnapshot> = _snapshot.asStateFlow()
    val unreadIms: StateFlow<WearImUnreadSnapshot> = _unreadIms.asStateFlow()
    val nearbyRadar: StateFlow<WearRadarSnapshot> = _nearbyRadar.asStateFlow()
    val routines: StateFlow<WearRoutinesSnapshot> = _routines.asStateFlow()
    val cameraStatus: StateFlow<WearCameraStatusSnapshot> = _cameraStatus.asStateFlow()
    val pendingOffers: StateFlow<WearOffersSnapshot> = _pendingOffers.asStateFlow()
    val savedOutfits: StateFlow<WearOutfitsSnapshot> = _savedOutfits.asStateFlow()
    val localChat: StateFlow<WearLocalChatSnapshot> = _localChat.asStateFlow()
    val activeGestures: StateFlow<WearGesturesSnapshot> = _activeGestures.asStateFlow()
    val localUiAudioMuted: StateFlow<Boolean> = _localUiAudioMuted.asStateFlow()
    val offWristAwayEnabled: StateFlow<Boolean> = _offWristAwayEnabled.asStateFlow()
    val offWristAutoAwayActive: StateFlow<Boolean> = _offWristAutoAwayActive.asStateFlow()

    fun read(context: Context): WearPresenceSnapshot {
        ensureHydrated(context)
        return _snapshot.value
    }

    fun setLocalUiAudioMuted(context: Context, muted: Boolean) {
        ensureHydrated(context)
        synchronized(lock) {
            _localUiAudioMuted.value = muted
        }
        saveBooleanPreference(context, KEY_LOCAL_UI_AUDIO_MUTED, muted)
    }

    fun setOffWristAwayEnabled(context: Context, enabled: Boolean) {
        ensureHydrated(context)
        synchronized(lock) {
            _offWristAwayEnabled.value = enabled
            if (!enabled) {
                _offWristAutoAwayActive.value = false
            }
        }
        saveBooleanPreference(context, KEY_OFF_WRIST_AWAY_ENABLED, enabled)
        if (!enabled) {
            saveBooleanPreference(context, KEY_OFF_WRIST_AUTO_AWAY_ACTIVE, false)
        }
        val _ = runCatching { offWristCoordinatorReconciler(context) }
    }

    fun readOffWristAutoAwayActive(context: Context): Boolean {
        ensureHydrated(context)
        return _offWristAutoAwayActive.value
    }

    fun setOffWristAutoAwayActive(context: Context, active: Boolean) {
        ensureHydrated(context)
        synchronized(lock) {
            _offWristAutoAwayActive.value = active
        }
        saveBooleanPreference(context, KEY_OFF_WRIST_AUTO_AWAY_ACTIVE, active)
    }

    fun readPendingOffers(context: Context): WearOffersSnapshot {
        ensureHydrated(context)
        return _pendingOffers.value
    }

    fun update(context: Context, candidate: WearPresenceSnapshot) {
        val normalized = candidate.normalized()
        val loadedBeforeUpdate = if (!hydrated) loadAllFromPreferences(context) else null
        val changed = synchronized(lock) {
            val prev = if (!hydrated) {
                applyLoadedLocked(loadedBeforeUpdate ?: loadAllFromPreferences(context))
                _snapshot.value
            } else {
                _snapshot.value
            }
            _snapshot.value = normalized
            if (!normalized.connected) {
                _unreadIms.value = WearImUnreadSnapshot.EMPTY
                _nearbyRadar.value = WearRadarSnapshot.EMPTY
                _pendingOffers.value = WearOffersSnapshot.EMPTY
                _routines.value = WearRoutinesSnapshot.EMPTY
                _savedOutfits.value = WearOutfitsSnapshot.EMPTY
                _localChat.value = WearLocalChatSnapshot.EMPTY
                _activeGestures.value = WearGesturesSnapshot.EMPTY
                _offWristAutoAwayActive.value = false
            }
            prev != normalized
        }
        saveToPreferences(context, normalized)
        if (!normalized.connected) {
            clearCompanionCachesInPreferences(context)
            saveBooleanPreference(context, KEY_OFF_WRIST_AUTO_AWAY_ACTIVE, false)
        }
        val _ = runCatching { localeApplier(context, normalized.appLanguageTag) }
        val _ = runCatching { offWristCoordinatorReconciler(context) }
        if (changed) {
            val _ = runCatching { tileUpdateDispatcher(context) }
            val _ = runCatching { complicationUpdateDispatcher(context) }
        }
    }

    fun updateUnreadIms(context: Context, candidate: WearImUnreadSnapshot) {
        val normalized = candidate.normalized()
        ensureHydrated(context)
        synchronized(lock) {
            _unreadIms.value = normalized
        }
        saveJsonPreference(context, KEY_IM_UNREAD_JSON, normalized.toJsonString())
    }

    fun updateNearbyRadar(context: Context, candidate: WearRadarSnapshot) {
        val normalized = candidate.normalized()
        ensureHydrated(context)
        synchronized(lock) {
            _nearbyRadar.value = normalized
        }
        saveJsonPreference(context, KEY_RADAR_JSON, normalized.toJsonString())
    }

    fun updateRoutines(context: Context, candidate: WearRoutinesSnapshot) {
        val normalized = candidate.normalized()
        ensureHydrated(context)
        synchronized(lock) {
            _routines.value = normalized
        }
        saveJsonPreference(context, KEY_ROUTINES_JSON, normalized.toJsonString())
    }

    fun updateCameraStatus(context: Context, candidate: WearCameraStatusSnapshot) {
        val normalized = candidate.normalized()
        ensureHydrated(context)
        synchronized(lock) {
            _cameraStatus.value = normalized
        }
        saveJsonPreference(context, KEY_CAMERA_STATUS_JSON, normalized.toJsonString())
    }

    fun updatePendingOffers(context: Context, candidate: WearOffersSnapshot) {
        val normalized = candidate.normalized()
        ensureHydrated(context)
        val tileCountChanged = synchronized(lock) {
            val prevCount = _pendingOffers.value.totalCount
            _pendingOffers.value = normalized
            prevCount != normalized.totalCount
        }
        saveJsonPreference(context, KEY_OFFERS_JSON, normalized.toJsonString())
        if (tileCountChanged) {
            val _ = runCatching { tileUpdateDispatcher(context) }
        }
    }

    fun updateSavedOutfits(context: Context, candidate: WearOutfitsSnapshot) {
        val normalized = candidate.normalized()
        ensureHydrated(context)
        synchronized(lock) {
            _savedOutfits.value = normalized
        }
        saveJsonPreference(context, KEY_OUTFITS_JSON, normalized.toJsonString())
    }

    fun updateLocalChat(context: Context, candidate: WearLocalChatSnapshot) {
        val normalized = candidate.normalized()
        ensureHydrated(context)
        synchronized(lock) {
            _localChat.value = normalized
        }
        saveJsonPreference(context, KEY_LOCAL_CHAT_JSON, normalized.toJsonString())
    }

    fun updateActiveGestures(context: Context, candidate: WearGesturesSnapshot) {
        val normalized = candidate.normalized()
        ensureHydrated(context)
        synchronized(lock) {
            _activeGestures.value = normalized
        }
        saveJsonPreference(context, KEY_GESTURES_JSON, normalized.toJsonString())
    }

    /**
     * Pulls all cached `/linkpoint/` DataItems from the local Wearable DataClient so
     * cold-launched watch UI immediately reflects the phone's last published state.
     */
    fun hydrateFromDataClient(context: Context) {
        val appContext = context.applicationContext ?: context
        val _ = runCatching {
            val _ = Wearable.getDataClient(appContext)
                .dataItems
                .addOnSuccessListener { buffer ->
                    try {
                        for (item in buffer) {
                            val dataMap = DataMapItem.fromDataItem(item).dataMap
                            when (item.uri.path) {
                                WearDataLayerPaths.PRESENCE_DATA_PATH -> {
                                    update(appContext, WearPresenceDataMapCodec.fromDataMap(dataMap))
                                }

                                WearDataLayerPaths.IM_UNREAD_DATA_PATH -> {
                                    updateUnreadIms(appContext, WearPresenceDataMapCodec.unreadImsFromDataMap(dataMap))
                                }

                                WearDataLayerPaths.RADAR_NEARBY_DATA_PATH -> {
                                    updateNearbyRadar(appContext, WearPresenceDataMapCodec.radarFromDataMap(dataMap))
                                }

                                WearDataLayerPaths.ROUTINES_STATE_DATA_PATH -> {
                                    updateRoutines(appContext, WearPresenceDataMapCodec.routinesFromDataMap(dataMap))
                                }

                                WearDataLayerPaths.CAMERA_STATUS_DATA_PATH -> {
                                    updateCameraStatus(appContext, WearPresenceDataMapCodec.cameraStatusFromDataMap(dataMap))
                                }

                                WearDataLayerPaths.OFFERS_PENDING_DATA_PATH -> {
                                    updatePendingOffers(appContext, WearPresenceDataMapCodec.offersFromDataMap(dataMap))
                                }

                                WearDataLayerPaths.OUTFITS_SAVED_DATA_PATH -> {
                                    updateSavedOutfits(appContext, WearPresenceDataMapCodec.outfitsFromDataMap(dataMap))
                                }

                                WearDataLayerPaths.LOCAL_CHAT_DATA_PATH -> {
                                    updateLocalChat(appContext, WearPresenceDataMapCodec.localChatFromDataMap(dataMap))
                                }

                                WearDataLayerPaths.GESTURES_ACTIVE_DATA_PATH -> {
                                    updateActiveGestures(appContext, WearPresenceDataMapCodec.gesturesFromDataMap(dataMap))
                                }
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
            _unreadIms.value = WearImUnreadSnapshot.EMPTY
            _nearbyRadar.value = WearRadarSnapshot.EMPTY
            _routines.value = WearRoutinesSnapshot.EMPTY
            _cameraStatus.value = WearCameraStatusSnapshot.IDLE
            _pendingOffers.value = WearOffersSnapshot.EMPTY
            _savedOutfits.value = WearOutfitsSnapshot.EMPTY
            _localChat.value = WearLocalChatSnapshot.EMPTY
            _activeGestures.value = WearGesturesSnapshot.EMPTY
            _localUiAudioMuted.value = false
            _offWristAwayEnabled.value = false
            _offWristAutoAwayActive.value = false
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
        offWristCoordinatorReconciler = { context ->
            val _ = WearOffWristAwayCoordinator.reconcile(context)
        }
    }

    private data class PersistedState(
        val presence: WearPresenceSnapshot,
        val unreadIms: WearImUnreadSnapshot,
        val radar: WearRadarSnapshot,
        val routines: WearRoutinesSnapshot,
        val cameraStatus: WearCameraStatusSnapshot,
        val pendingOffers: WearOffersSnapshot,
        val savedOutfits: WearOutfitsSnapshot,
        val localChat: WearLocalChatSnapshot,
        val activeGestures: WearGesturesSnapshot,
        val localUiAudioMuted: Boolean,
        val offWristAwayEnabled: Boolean,
        val offWristAutoAwayActive: Boolean,
    )

    private fun ensureHydrated(context: Context) {
        if (hydrated) return
        val loaded = loadAllFromPreferences(context)
        synchronized(lock) {
            if (!hydrated) {
                applyLoadedLocked(loaded)
            }
        }
    }

    private fun applyLoadedLocked(loaded: PersistedState) {
        _snapshot.value = loaded.presence
        _unreadIms.value = loaded.unreadIms
        _nearbyRadar.value = loaded.radar
        _routines.value = loaded.routines
        _cameraStatus.value = loaded.cameraStatus
        _pendingOffers.value = loaded.pendingOffers
        _savedOutfits.value = loaded.savedOutfits
        _localChat.value = loaded.localChat
        _activeGestures.value = loaded.activeGestures
        _localUiAudioMuted.value = loaded.localUiAudioMuted
        _offWristAwayEnabled.value = loaded.offWristAwayEnabled
        _offWristAutoAwayActive.value = loaded.offWristAutoAwayActive
        hydrated = true
    }

    private fun loadAllFromPreferences(context: Context): PersistedState {
        val prefs = runCatching {
            (context.applicationContext ?: context).getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        }.getOrNull() ?: return PersistedState(
            presence = WearPresenceSnapshot.OFFLINE,
            unreadIms = WearImUnreadSnapshot.EMPTY,
            radar = WearRadarSnapshot.EMPTY,
            routines = WearRoutinesSnapshot.EMPTY,
            cameraStatus = WearCameraStatusSnapshot.IDLE,
            pendingOffers = WearOffersSnapshot.EMPTY,
            savedOutfits = WearOutfitsSnapshot.EMPTY,
            localChat = WearLocalChatSnapshot.EMPTY,
            activeGestures = WearGesturesSnapshot.EMPTY,
            localUiAudioMuted = false,
            offWristAwayEnabled = false,
            offWristAutoAwayActive = false,
        )

        val connected = prefs.getBoolean(WearPresenceKeys.CONNECTED, false)
        val updatedAtMs = prefs.getLong(WearPresenceKeys.UPDATED_AT_MS, 0L)
        val appLanguageTag = prefs.getString(WearPresenceKeys.KEY_APP_LANGUAGE_TAG, "").orEmpty().trim()
        val uiSoundsEnabled = prefs.getBoolean(WearPresenceKeys.KEY_UI_SOUNDS_ENABLED, true)
        val hapticFeedbackEnabled = prefs.getBoolean(WearPresenceKeys.KEY_HAPTIC_FEEDBACK_ENABLED, true)
        val paletteKey = prefs.getString(WearPresenceKeys.KEY_PALETTE_KEY, "").orEmpty().trim()
        val layoutPackKey = prefs.getString(WearPresenceKeys.KEY_LAYOUT_PACK_KEY, "").orEmpty().trim()
        val highContrast = prefs.getBoolean(WearPresenceKeys.KEY_HIGH_CONTRAST, false)
        val colorVisionMode = WearColorVisionMode.fromKey(prefs.getString(WearPresenceKeys.KEY_COLOR_VISION_MODE, null))
        val presence = if (!connected) {
            WearPresenceSnapshot.OFFLINE.copy(
                updatedAtMs = updatedAtMs.coerceAtLeast(0L),
                appLanguageTag = appLanguageTag,
                uiSoundsEnabled = uiSoundsEnabled,
                hapticFeedbackEnabled = hapticFeedbackEnabled,
                paletteKey = paletteKey,
                layoutPackKey = layoutPackKey,
                highContrast = highContrast,
                colorVisionMode = colorVisionMode,
            )
        } else {
            WearPresenceSnapshot(
                connected = true,
                regionName = prefs.getString(WearPresenceKeys.REGION_NAME, null),
                onlineFriendsCount = prefs.getInt(WearPresenceKeys.ONLINE_FRIENDS_COUNT, 0),
                unreadImCount = prefs.getInt(WearPresenceKeys.UNREAD_IM_COUNT, 0),
                voiceActive = prefs.getBoolean(WearPresenceKeys.VOICE_ACTIVE, false),
                voiceMuted = prefs.getBoolean(WearPresenceKeys.VOICE_MUTED, false),
                presenceStatus = PresenceStatus.fromKey(prefs.getString(WearPresenceKeys.PRESENCE_STATUS, null)),
                updatedAtMs = updatedAtMs,
                appLanguageTag = appLanguageTag,
                uiSoundsEnabled = uiSoundsEnabled,
                hapticFeedbackEnabled = hapticFeedbackEnabled,
                paletteKey = paletteKey,
                layoutPackKey = layoutPackKey,
                highContrast = highContrast,
                colorVisionMode = colorVisionMode,
            ).normalized()
        }

        return PersistedState(
            presence = presence,
            unreadIms = WearImUnreadSnapshot.fromJsonString(prefs.getString(KEY_IM_UNREAD_JSON, null)),
            radar = WearRadarSnapshot.fromJsonString(prefs.getString(KEY_RADAR_JSON, null)),
            routines = WearRoutinesSnapshot.fromJsonString(prefs.getString(KEY_ROUTINES_JSON, null)),
            cameraStatus = WearCameraStatusSnapshot.fromJsonString(prefs.getString(KEY_CAMERA_STATUS_JSON, null)),
            pendingOffers = WearOffersSnapshot.fromJsonString(prefs.getString(KEY_OFFERS_JSON, null)),
            savedOutfits = WearOutfitsSnapshot.fromJsonString(prefs.getString(KEY_OUTFITS_JSON, null)),
            localChat = if (presence.connected) {
                WearLocalChatSnapshot.fromJsonString(prefs.getString(KEY_LOCAL_CHAT_JSON, null))
            } else {
                WearLocalChatSnapshot.EMPTY
            },
            activeGestures = if (presence.connected) {
                WearGesturesSnapshot.fromJsonString(prefs.getString(KEY_GESTURES_JSON, null))
            } else {
                WearGesturesSnapshot.EMPTY
            },
            localUiAudioMuted = prefs.getBoolean(KEY_LOCAL_UI_AUDIO_MUTED, false),
            offWristAwayEnabled = prefs.getBoolean(KEY_OFF_WRIST_AWAY_ENABLED, false),
            offWristAutoAwayActive =
            presence.connected &&
                prefs.getBoolean(KEY_OFF_WRIST_AWAY_ENABLED, false) &&
                prefs.getBoolean(KEY_OFF_WRIST_AUTO_AWAY_ACTIVE, false),
        )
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
                putBoolean(WearPresenceKeys.KEY_UI_SOUNDS_ENABLED, snapshot.uiSoundsEnabled)
                putBoolean(WearPresenceKeys.KEY_HAPTIC_FEEDBACK_ENABLED, snapshot.hapticFeedbackEnabled)
                putString(WearPresenceKeys.KEY_PALETTE_KEY, snapshot.paletteKey)
                putString(WearPresenceKeys.KEY_LAYOUT_PACK_KEY, snapshot.layoutPackKey)
                putBoolean(WearPresenceKeys.KEY_HIGH_CONTRAST, snapshot.highContrast)
                putString(WearPresenceKeys.KEY_COLOR_VISION_MODE, snapshot.colorVisionMode.storageKey)
            }
        }
    }

    private fun saveBooleanPreference(context: Context, key: String, value: Boolean) {
        val prefs = runCatching {
            (context.applicationContext ?: context).getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        }.getOrNull() ?: return

        val _ = runCatching {
            prefs.edit {
                putBoolean(key, value)
            }
        }
    }

    private fun clearCompanionCachesInPreferences(context: Context) {
        val prefs = runCatching {
            (context.applicationContext ?: context).getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        }.getOrNull() ?: return

        val _ = runCatching {
            prefs.edit {
                putString(KEY_IM_UNREAD_JSON, WearImUnreadSnapshot.EMPTY.toJsonString())
                putString(KEY_RADAR_JSON, WearRadarSnapshot.EMPTY.toJsonString())
                putString(KEY_OFFERS_JSON, WearOffersSnapshot.EMPTY.toJsonString())
                putString(KEY_ROUTINES_JSON, WearRoutinesSnapshot.EMPTY.toJsonString())
                putString(KEY_OUTFITS_JSON, WearOutfitsSnapshot.EMPTY.toJsonString())
                putString(KEY_LOCAL_CHAT_JSON, WearLocalChatSnapshot.EMPTY.toJsonString())
                putString(KEY_GESTURES_JSON, WearGesturesSnapshot.EMPTY.toJsonString())
            }
        }
    }

    private fun saveJsonPreference(context: Context, key: String, value: String) {
        val prefs = runCatching {
            (context.applicationContext ?: context).getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        }.getOrNull() ?: return

        val _ = runCatching {
            prefs.edit {
                putString(key, value)
            }
        }
    }
}
