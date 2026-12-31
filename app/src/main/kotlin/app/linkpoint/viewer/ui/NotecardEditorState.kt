package app.linkpoint.viewer.ui

import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import app.linkpoint.core.inventory.NotecardEmbeddedItem
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.TaskInventoryItem
import java.util.UUID

/** Mode for [NotecardEditorDialog]: creating a brand-new notecard or editing an existing one. */
sealed interface NotecardEditMode {
    data class Create(val folderId: UUID) : NotecardEditMode
    data class Edit(
        val item: InventoryItem,
        val initialText: String,
        val embeddedItemsBlock: ByteArray? = null,
        val embeddedItemCount: Int = 0,
        val embeddedItems: List<NotecardEmbeddedItem> = emptyList(),
    ) : NotecardEditMode {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is Edit) return false
            if (item != other.item) return false
            if (initialText != other.initialText) return false
            if (embeddedItemCount != other.embeddedItemCount) return false
            if (embeddedItems != other.embeddedItems) return false
            if (embeddedItemsBlock != null) {
                if (other.embeddedItemsBlock == null) return false
                if (!embeddedItemsBlock.contentEquals(other.embeddedItemsBlock)) return false
            } else if (other.embeddedItemsBlock != null) {
                return false
            }
            return true
        }

        override fun hashCode(): Int {
            var result = item.hashCode()
            result = 31 * result + initialText.hashCode()
            result = 31 * result + (embeddedItemsBlock?.contentHashCode() ?: 0)
            result = 31 * result + embeddedItemCount
            result = 31 * result + embeddedItems.hashCode()
            return result
        }
    }

    data class EditTask(
        val taskId: UUID,
        val item: TaskInventoryItem,
        val initialText: String,
        val embeddedItemsBlock: ByteArray? = null,
        val embeddedItemCount: Int = 0,
        val embeddedItems: List<NotecardEmbeddedItem> = emptyList(),
    ) : NotecardEditMode {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is EditTask) return false
            if (taskId != other.taskId) return false
            if (item != other.item) return false
            if (initialText != other.initialText) return false
            if (embeddedItemCount != other.embeddedItemCount) return false
            if (embeddedItems != other.embeddedItems) return false
            if (embeddedItemsBlock != null) {
                if (other.embeddedItemsBlock == null) return false
                if (!embeddedItemsBlock.contentEquals(other.embeddedItemsBlock)) return false
            } else if (other.embeddedItemsBlock != null) {
                return false
            }
            return true
        }

        override fun hashCode(): Int {
            var result = taskId.hashCode()
            result = 31 * result + item.hashCode()
            result = 31 * result + initialText.hashCode()
            result = 31 * result + (embeddedItemsBlock?.contentHashCode() ?: 0)
            result = 31 * result + embeddedItemCount
            result = 31 * result + embeddedItems.hashCode()
            return result
        }
    }
}

internal enum class NotecardEditorDismissAction {
    BLOCK,
    CONFIRM_DISCARD,
    DISMISS,
}

private const val MAX_SAVEABLE_NOTECARD_TEXT_CHARS = 131_072
private const val MAX_SAVEABLE_RAW_ITEM_BLOCK_CHARS = 4_096
private const val EMBEDDED_ITEM_SAVER_STRIDE = 8

private fun encodeEmbeddedItemsForBundle(items: List<NotecardEmbeddedItem>): List<Any?> {
    if (items.isEmpty()) return emptyList()
    val flat = ArrayList<Any?>(items.size * EMBEDDED_ITEM_SAVER_STRIDE)
    for (item in items) {
        flat.add(item.extCharIndex)
        flat.add(item.itemId.toString())
        flat.add(item.name)
        flat.add(item.description)
        flat.add(item.assetType)
        flat.add(item.invType)
        flat.add(item.assetId?.toString())
        flat.add(item.rawInvItemBlock?.takeIf { it.length <= MAX_SAVEABLE_RAW_ITEM_BLOCK_CHARS })
    }
    return flat
}

private fun decodeEmbeddedItemsFromBundle(raw: List<Any?>): List<NotecardEmbeddedItem> {
    if (raw.size < EMBEDDED_ITEM_SAVER_STRIDE || raw.size % EMBEDDED_ITEM_SAVER_STRIDE != 0) {
        return emptyList()
    }
    val out = ArrayList<NotecardEmbeddedItem>(raw.size / EMBEDDED_ITEM_SAVER_STRIDE)
    var i = 0
    while (i + EMBEDDED_ITEM_SAVER_STRIDE <= raw.size) {
        val extCharIndex = (raw[i] as? Number)?.toInt() ?: return emptyList()
        val itemIdStr = raw[i + 1] as? String ?: return emptyList()
        val itemId = runCatching { UUID.fromString(itemIdStr) }.getOrNull() ?: return emptyList()
        val name = raw[i + 2] as? String ?: return emptyList()
        val description = raw[i + 3] as? String ?: ""
        val assetType = (raw[i + 4] as? Number)?.toInt() ?: -1
        val invType = (raw[i + 5] as? Number)?.toInt() ?: -1
        val assetId = (raw[i + 6] as? String)?.let { runCatching { UUID.fromString(it) }.getOrNull() }
        val rawInvItemBlock = raw[i + 7] as? String
        out.add(
            NotecardEmbeddedItem(
                extCharIndex = extCharIndex,
                itemId = itemId,
                name = name,
                description = description,
                assetType = assetType,
                invType = invType,
                assetId = assetId,
                rawInvItemBlock = rawInvItemBlock,
            ),
        )
        i += EMBEDDED_ITEM_SAVER_STRIDE
    }
    return out
}

internal val NotecardEmbeddedItemListSaver: Saver<List<NotecardEmbeddedItem>, Any> = listSaver(
    save = { items -> encodeEmbeddedItemsForBundle(items) },
    restore = { saved -> decodeEmbeddedItemsFromBundle(saved) },
)

/**
 * [Saver] for [NotecardEditMode] that persists only compact Bundle-safe identifiers and text
 * (omitting raw `embeddedItemsBlock` bytes to prevent `TransactionTooLargeException`) and resolves
 * the [InventoryItem] via [findItem] on restore, returning `null` cleanly if the item was deleted.
 */
internal fun notecardEditModeSaver(
    findItem: (UUID) -> InventoryItem?,
): Saver<NotecardEditMode?, Any> = Saver(
    save = { mode ->
        when (mode) {
            null -> emptyList<Any?>()

            is NotecardEditMode.Create -> listOf("create", mode.folderId.toString())

            is NotecardEditMode.Edit -> {
                val safeInitialText = mode.initialText.take(MAX_SAVEABLE_NOTECARD_TEXT_CHARS)
                val encodedItems = encodeEmbeddedItemsForBundle(mode.embeddedItems)
                val payload = ArrayList<Any?>(4 + encodedItems.size)
                payload.add("edit")
                payload.add(mode.item.id.toString())
                payload.add(safeInitialText)
                payload.add(mode.embeddedItemCount)
                payload.addAll(encodedItems)
                payload
            }

            is NotecardEditMode.EditTask -> emptyList<Any?>()
        }
    },
    restore = { saved ->
        val list = saved as? List<*> ?: return@Saver null
        val kind = list.firstOrNull() as? String ?: return@Saver null
        when (kind) {
            "create" -> {
                val folderIdStr = list.getOrNull(1) as? String ?: return@Saver null
                val folderId = runCatching { UUID.fromString(folderIdStr) }.getOrNull() ?: return@Saver null
                NotecardEditMode.Create(folderId)
            }

            "edit" -> {
                val itemIdStr = list.getOrNull(1) as? String ?: return@Saver null
                val itemId = runCatching { UUID.fromString(itemIdStr) }.getOrNull() ?: return@Saver null
                val item = findItem(itemId) ?: return@Saver null
                val initialText = list.getOrNull(2) as? String ?: ""
                val embeddedItemCount = (list.getOrNull(3) as? Number)?.toInt() ?: 0
                val embeddedItems = if (list.size > 4) {
                    decodeEmbeddedItemsFromBundle(list.subList(4, list.size))
                } else {
                    emptyList()
                }
                NotecardEditMode.Edit(
                    item = item,
                    initialText = initialText,
                    embeddedItemsBlock = null,
                    embeddedItemCount = maxOf(embeddedItemCount, embeddedItems.size),
                    embeddedItems = embeddedItems,
                )
            }

            else -> null
        }
    },
)
