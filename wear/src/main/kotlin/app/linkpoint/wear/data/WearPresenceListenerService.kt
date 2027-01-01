package app.linkpoint.wear.data

import app.linkpoint.core.wear.WearCameraStatusSnapshot
import app.linkpoint.core.wear.WearDataLayerPaths
import app.linkpoint.core.wear.WearGesturesSnapshot
import app.linkpoint.core.wear.WearImUnreadSnapshot
import app.linkpoint.core.wear.WearLocalChatSnapshot
import app.linkpoint.core.wear.WearOffersSnapshot
import app.linkpoint.core.wear.WearOutfitsSnapshot
import app.linkpoint.core.wear.WearPresenceSnapshot
import app.linkpoint.core.wear.WearRadarSnapshot
import app.linkpoint.core.wear.WearRoutinesSnapshot
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.WearableListenerService

/**
 * Watch-side [WearableListenerService] receiving `/linkpoint/` DataItem updates from the phone
 * and refreshing [WearPresenceStore], Tiles, Complications, and interactive companion screens.
 */
class WearPresenceListenerService : WearableListenerService() {
    override fun onDataChanged(dataEvents: DataEventBuffer) {
        super.onDataChanged(dataEvents)
        try {
            for (event in dataEvents) {
                val path = event.dataItem.uri.path ?: continue
                when (event.type) {
                    DataEvent.TYPE_CHANGED -> {
                        val dataMap = DataMapItem.fromDataItem(event.dataItem).dataMap
                        when (path) {
                            WearDataLayerPaths.PRESENCE_DATA_PATH -> {
                                WearPresenceStore.update(this, WearPresenceDataMapCodec.fromDataMap(dataMap))
                            }

                            WearDataLayerPaths.IM_UNREAD_DATA_PATH -> {
                                WearPresenceStore.updateUnreadIms(this, WearPresenceDataMapCodec.unreadImsFromDataMap(dataMap))
                            }

                            WearDataLayerPaths.RADAR_NEARBY_DATA_PATH -> {
                                WearPresenceStore.updateNearbyRadar(this, WearPresenceDataMapCodec.radarFromDataMap(dataMap))
                            }

                            WearDataLayerPaths.ROUTINES_STATE_DATA_PATH -> {
                                WearPresenceStore.updateRoutines(this, WearPresenceDataMapCodec.routinesFromDataMap(dataMap))
                            }

                            WearDataLayerPaths.CAMERA_STATUS_DATA_PATH -> {
                                WearPresenceStore.updateCameraStatus(this, WearPresenceDataMapCodec.cameraStatusFromDataMap(dataMap))
                            }

                            WearDataLayerPaths.OFFERS_PENDING_DATA_PATH -> {
                                WearPresenceStore.updatePendingOffers(this, WearPresenceDataMapCodec.offersFromDataMap(dataMap))
                            }

                            WearDataLayerPaths.OUTFITS_SAVED_DATA_PATH -> {
                                WearPresenceStore.updateSavedOutfits(this, WearPresenceDataMapCodec.outfitsFromDataMap(dataMap))
                            }

                            WearDataLayerPaths.LOCAL_CHAT_DATA_PATH -> {
                                WearPresenceStore.updateLocalChat(this, WearPresenceDataMapCodec.localChatFromDataMap(dataMap))
                            }

                            WearDataLayerPaths.GESTURES_ACTIVE_DATA_PATH -> {
                                WearPresenceStore.updateActiveGestures(this, WearPresenceDataMapCodec.gesturesFromDataMap(dataMap))
                            }
                        }
                    }

                    DataEvent.TYPE_DELETED -> {
                        when (path) {
                            WearDataLayerPaths.PRESENCE_DATA_PATH -> {
                                WearPresenceStore.update(this, WearPresenceSnapshot.OFFLINE)
                            }

                            WearDataLayerPaths.IM_UNREAD_DATA_PATH -> {
                                WearPresenceStore.updateUnreadIms(this, WearImUnreadSnapshot.EMPTY)
                            }

                            WearDataLayerPaths.RADAR_NEARBY_DATA_PATH -> {
                                WearPresenceStore.updateNearbyRadar(this, WearRadarSnapshot.EMPTY)
                            }

                            WearDataLayerPaths.ROUTINES_STATE_DATA_PATH -> {
                                WearPresenceStore.updateRoutines(this, WearRoutinesSnapshot.EMPTY)
                            }

                            WearDataLayerPaths.CAMERA_STATUS_DATA_PATH -> {
                                WearPresenceStore.updateCameraStatus(this, WearCameraStatusSnapshot.IDLE)
                            }

                            WearDataLayerPaths.OFFERS_PENDING_DATA_PATH -> {
                                WearPresenceStore.updatePendingOffers(this, WearOffersSnapshot.EMPTY)
                            }

                            WearDataLayerPaths.OUTFITS_SAVED_DATA_PATH -> {
                                WearPresenceStore.updateSavedOutfits(this, WearOutfitsSnapshot.EMPTY)
                            }

                            WearDataLayerPaths.LOCAL_CHAT_DATA_PATH -> {
                                WearPresenceStore.updateLocalChat(this, WearLocalChatSnapshot.EMPTY)
                            }

                            WearDataLayerPaths.GESTURES_ACTIVE_DATA_PATH -> {
                                WearPresenceStore.updateActiveGestures(this, WearGesturesSnapshot.EMPTY)
                            }
                        }
                    }
                }
            }
        } finally {
            dataEvents.release()
        }
    }
}
