package app.linkpoint.core.sim

import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.net.Messages
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.Vec3
import java.util.Locale
import java.util.UUID

internal data class LocalGridRezResult(
    val prim: LocalScenePrim,
    val removedInventoryItemId: UUID? = null,
)

internal data class LocalGridDeRezResult(
    val success: Boolean,
    val createdItems: List<InventoryItem> = emptyList(),
)

internal data class LocalGridTaskInventoryReply(
    val taskId: UUID,
    val serial: Int,
    val filename: String,
)

internal data class LocalGridSavedPrimSnapshot(
    val x: Float,
    val y: Float,
    val z: Float,
    val sx: Float,
    val sy: Float,
    val sz: Float,
    val rotation: Quat,
    val taskInventory: List<TaskInventoryItem>,
    val inspectInfo: ObjectInspectInfo?,
)

/**
 * Synchronized scene and task-inventory operations exposed by [LocalGridServer] to
 * [LocalGridUdpDispatcher].
 */
internal interface LocalGridSceneBridge {
    fun rezInventoryObject(
        peer: LocalGridPeer,
        item: InventoryItem,
        position: Vec3?,
        restoreSavedTransform: Boolean,
        removeItemFromInventory: Boolean,
    ): LocalGridRezResult

    fun deRezObjects(
        peer: LocalGridPeer,
        localIds: List<Long>,
        destination: Int,
        destFolderId: UUID,
        transactionId: UUID,
    ): LocalGridDeRezResult

    fun requestTaskInventory(localId: Long): LocalGridTaskInventoryReply?

    fun takeTaskXferPayload(filename: String, deleteOnCompletion: Boolean): ByteArray?

    fun updateTaskInventory(
        peer: LocalGridPeer,
        localId: Long,
        item: TaskInventoryItem,
    ): Boolean

    fun moveTaskInventory(
        peer: LocalGridPeer,
        localId: Long,
        itemId: UUID,
        folderId: UUID,
    ): InventoryItem?

    fun removeTaskInventory(
        localId: Long,
        itemId: UUID,
    ): Boolean
}

/**
 * Serializes [TaskInventoryItem] entries into Second Life's ASCII `taskinventory` Xfer format
 * parsed by [app.linkpoint.core.model.TaskInventoryParser].
 */
internal object LocalGridTaskInventoryCodec {
    fun serialize(items: List<TaskInventoryItem>): ByteArray {
        if (items.isEmpty()) return ByteArray(0)
        val sb = StringBuilder(items.size * 256)
        for (item in items) {
            val creator = item.creatorId ?: Messages.NULL_UUID
            val owner = item.ownerId ?: Messages.NULL_UUID
            val lastOwner = item.lastOwnerId ?: Messages.NULL_UUID
            val group = item.groupId ?: Messages.NULL_UUID
            val asset = item.assetId ?: Messages.NULL_UUID
            sb.append("inv_item\t0\n{\n")
            sb.append("\titem_id\t").append(item.itemId).append('\n')
            sb.append("\tparent_id\t").append(item.parentId).append('\n')
            sb.append("\tpermissions 0\n\t{\n")
            sb.append("\t\tbase_mask\t").append(formatHexMask(item.baseMask)).append('\n')
            sb.append("\t\towner_mask\t").append(formatHexMask(item.ownerMask)).append('\n')
            sb.append("\t\tgroup_mask\t").append(formatHexMask(item.groupMask)).append('\n')
            sb.append("\t\teveryone_mask\t").append(formatHexMask(item.everyoneMask)).append('\n')
            sb.append("\t\tnext_owner_mask\t").append(formatHexMask(item.nextOwnerMask)).append('\n')
            sb.append("\t\tcreator_id\t").append(creator).append('\n')
            sb.append("\t\towner_id\t").append(owner).append('\n')
            sb.append("\t\tlast_owner_id\t").append(lastOwner).append('\n')
            sb.append("\t\tgroup_id\t").append(group).append('\n')
            sb.append("\t\tis_owner_group\t").append(if (item.groupOwned) "1" else "0").append('\n')
            sb.append("\t}\n")
            sb.append("\tasset_id\t").append(asset).append('\n')
            sb.append("\ttype\t").append(item.assetType).append('\n')
            sb.append("\tinv_type\t").append(item.invType).append('\n')
            sb.append("\tflags\t").append(formatHexMask(item.flags)).append('\n')
            sb.append("\tsale_info\t0\n\t{\n")
            sb.append("\t\tsale_type\t").append(item.saleType).append('\n')
            sb.append("\t\tsale_price\t").append(item.salePrice).append('\n')
            sb.append("\t}\n")
            sb.append("\tname\t").append(sanitizeField(item.name)).append("|\n")
            sb.append("\tdesc\t").append(sanitizeField(item.description)).append("|\n")
            sb.append("\tcreation_date\t").append(item.creationDate).append('\n')
            sb.append("}\n")
        }
        return sb.toString().toByteArray(Charsets.UTF_8)
    }

    private fun formatHexMask(value: Long): String = String.format(Locale.ROOT, "%08x", value and 0xFFFFFFFFL)

    private fun sanitizeField(value: String): String = value
        .replace('\r', ' ')
        .replace('\n', ' ')
        .replace('|', ' ')
}

/**
 * Bounded thread-safe cache of serialized task-inventory Xfer files awaiting `RequestXfer`.
 */
internal class LocalGridTaskXferStore(
    private val maxEntries: Int = 256,
) {
    private val lock = Any()
    private val entries = object : LinkedHashMap<String, ByteArray>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ByteArray>?): Boolean = size > maxEntries
    }

    fun put(filename: String, payload: ByteArray) {
        synchronized(lock) {
            entries[filename] = payload
        }
    }

    fun take(filename: String, deleteOnCompletion: Boolean): ByteArray? = synchronized(lock) {
        if (deleteOnCompletion) {
            entries.remove(filename)
        } else {
            entries[filename]?.copyOf()
        }
    }

    fun clear() {
        synchronized(lock) {
            entries.clear()
        }
    }
}
