package app.linkpoint.wear.data

import app.linkpoint.core.wear.WearDataLayerPaths
import app.linkpoint.core.wear.WearPresenceSnapshot
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.WearableListenerService

/**
 * Watch-side [WearableListenerService] receiving `/linkpoint/presence/snapshot` DataItem
 * updates from the phone and refreshing [WearPresenceStore], Tiles, and Complications.
 */
class WearPresenceListenerService : WearableListenerService() {
    override fun onDataChanged(dataEvents: DataEventBuffer) {
        super.onDataChanged(dataEvents)
        try {
            for (event in dataEvents) {
                if (event.dataItem.uri.path != WearDataLayerPaths.PRESENCE_DATA_PATH) continue
                when (event.type) {
                    DataEvent.TYPE_CHANGED -> {
                        val dataMap = DataMapItem.fromDataItem(event.dataItem).dataMap
                        val snapshot = WearPresenceDataMapCodec.fromDataMap(dataMap)
                        WearPresenceStore.update(this, snapshot)
                    }

                    DataEvent.TYPE_DELETED -> {
                        WearPresenceStore.update(this, WearPresenceSnapshot.OFFLINE)
                    }
                }
            }
        } finally {
            dataEvents.release()
        }
    }
}
