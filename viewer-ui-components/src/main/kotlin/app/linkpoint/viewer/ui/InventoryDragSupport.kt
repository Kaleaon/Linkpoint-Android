package app.linkpoint.viewer.ui

import android.content.ClipData
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTransferData
import androidx.compose.ui.draganddrop.mimeTypes
import androidx.compose.ui.draganddrop.toAndroidDragEvent

/**
 * Indicates whether the current UI hierarchy is rendered inside the adaptive split cockpit
 * alongside the live 3D viewport, enabling cross-pane inventory drag-and-drop sources.
 */
val LocalCockpitDragEnabled = compositionLocalOf { false }

/** Build a Compose [DragAndDropTransferData] carrying both [ClipData] and `localState` for live hover previews. */
fun InventoryDragPayload.toTransferData(): DragAndDropTransferData = DragAndDropTransferData(
    clipData = toClipData(),
    localState = this,
    flags = 0,
)

fun InventoryDragPayload.Companion.hasInventoryMimeType(event: DragAndDropEvent): Boolean = InventoryDragPayload.MIME_TYPE_INVENTORY_ITEM in event.mimeTypes()

fun InventoryDragPayload.Companion.fromDragEvent(event: DragAndDropEvent): InventoryDragPayload? {
    val androidEvent = event.toAndroidDragEvent()
    val fromClip = fromClipData(androidEvent.clipData)
    if (fromClip != null) return fromClip
    return androidEvent.localState as? InventoryDragPayload
}
