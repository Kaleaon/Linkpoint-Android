package app.linkpoint.viewer.ui

import androidx.compose.runtime.saveable.Saver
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
        val restoredFromSavedState: Boolean = false,
    ) : NotecardEditMode {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is Edit) return false
            if (item != other.item) return false
            if (initialText != other.initialText) return false
            if (embeddedItemCount != other.embeddedItemCount) return false
            if (embeddedItems != other.embeddedItems) return false
            if (restoredFromSavedState != other.restoredFromSavedState) return false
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
            result = 31 * result + restoredFromSavedState.hashCode()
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

enum class NotecardEditorDismissAction {
    BLOCK,
    CONFIRM_DISCARD,
    DISMISS,
}

fun notecardEditSessionCacheKey(itemId: UUID): String = "edit:$itemId"

fun notecardSessionCacheKey(mode: NotecardEditMode): String = when (mode) {
    is NotecardEditMode.Create -> "create:${mode.folderId}"
    is NotecardEditMode.Edit -> notecardEditSessionCacheKey(mode.item.id)
    is NotecardEditMode.EditTask -> "edit_task:${mode.taskId}:${mode.item.itemId}"
}

/**
 * [Saver] for [NotecardEditMode] that persists only compact Bundle-safe identifiers (mode kind,
 * folder or item UUID, embedded item count, and session cache token) — never serializing
 * `initialText` or `embeddedItems` into the saved-instance `Bundle` — and resolves the
 * [InventoryItem] via [findItem] on restore, returning `null` cleanly if the item was deleted.
 */
fun notecardEditModeSaver(
    sessionCache: NotecardEditorSessionStore? = null,
    findItem: (UUID) -> InventoryItem?,
): Saver<NotecardEditMode?, Any> = Saver(
    save = { mode ->
        when (mode) {
            null -> emptyList<Any?>()

            is NotecardEditMode.Create -> listOf(
                "create",
                mode.folderId.toString(),
                notecardSessionCacheKey(mode),
            )

            is NotecardEditMode.Edit -> listOf(
                "edit",
                mode.item.id.toString(),
                maxOf(mode.embeddedItemCount, mode.embeddedItems.size),
                notecardSessionCacheKey(mode),
            )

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
                val embeddedItemCount = (list.getOrNull(2) as? Number)?.toInt()?.coerceAtLeast(0) ?: 0
                val cacheToken = (list.getOrNull(3) as? String)?.takeIf { it.isNotBlank() }
                    ?: notecardEditSessionCacheKey(itemId)
                val cached = sessionCache?.get(cacheToken)
                if (cached != null) {
                    NotecardEditMode.Edit(
                        item = item,
                        initialText = cached.initialText,
                        embeddedItemsBlock = cached.embeddedItemsBlock,
                        embeddedItemCount = maxOf(
                            embeddedItemCount,
                            cached.embeddedItemCount,
                            cached.initialAttachments.size,
                        ),
                        embeddedItems = cached.initialAttachments,
                        restoredFromSavedState = true,
                    )
                } else {
                    NotecardEditMode.Edit(
                        item = item,
                        initialText = "",
                        embeddedItemsBlock = null,
                        embeddedItemCount = embeddedItemCount,
                        embeddedItems = emptyList(),
                        restoredFromSavedState = true,
                    )
                }
            }

            else -> null
        }
    },
)
