package app.linkpoint.viewer.ui

import android.content.ClipData
import android.content.ClipDescription
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import java.util.UUID

/**
 * Typed drag-and-drop payload carried across `AdaptiveSplitCockpit` panes between
 * `InventoryScreen`, `WorldScreen`, and `ChatScreen`.
 */
data class InventoryDragPayload(
    val itemId: UUID,
    val assetType: Int,
    val name: String,
) {
    /** Serialize into a versioned wire token suitable for [ClipData]. */
    fun encode(): String = "$PAYLOAD_PREFIX|$itemId|$assetType|$name"

    /** Build an Android [ClipData] using Linkpoint's typed inventory MIME type. */
    fun toClipData(): ClipData {
        val description = ClipDescription(name, arrayOf(MIME_TYPE_INVENTORY_ITEM))
        return ClipData(description, ClipData.Item(encode()))
    }

    companion object {
        const val MIME_TYPE_INVENTORY_ITEM: String = "application/vnd.linkpoint.inventory-item"
        private const val PAYLOAD_PREFIX: String = "linkpoint-inv-v1"

        fun fromItem(item: InventoryItem, inv: InventoryState): InventoryDragPayload = InventoryDragPayload(
            itemId = item.id,
            assetType = inv.effectiveAssetType(item),
            name = item.name,
        )

        fun decode(raw: String?): InventoryDragPayload? {
            if (raw.isNullOrBlank()) return null
            val parts = raw.split('|', limit = 4)
            if (parts.size != 4 || parts[0] != PAYLOAD_PREFIX) return null
            val id = runCatching { UUID.fromString(parts[1]) }.getOrNull() ?: return null
            val assetType = parts[2].toIntOrNull() ?: return null
            val name = parts[3]
            return InventoryDragPayload(itemId = id, assetType = assetType, name = name)
        }

        fun fromClipData(clipData: ClipData?): InventoryDragPayload? {
            if (clipData == null || clipData.itemCount <= 0) return null
            val text = clipData.getItemAt(0)?.text?.toString()
            return decode(text)
        }
    }
}
