package app.linkpoint.core

import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.net.Messages
import java.util.UUID

/** Bounded, identifier-free cache diagnostics for the live wearable setup failure. */
object WearableCreationDiagnostic {
    fun describe(
        before: InventoryState,
        after: InventoryState,
        ownerId: UUID,
        wearableType: WearableType,
        expectedName: String,
        capsSettled: Boolean,
        fetchCapPresent: Boolean,
    ): String {
        val folderType = if (wearableType.isBodyPart) 13 else 5
        val assetType = if (wearableType.isBodyPart) 13 else 5
        fun destination(state: InventoryState): UUID? =
            state.personalSystemFolderId(folderType) ?: state.rootId
        val folder = destination(before)
        val oldItems = folder?.let { before.items[it] }.orEmpty()
        val newItems = folder?.let { after.items[it] }.orEmpty()
        val oldIds = oldItems.mapTo(HashSet()) { it.id }
        val added = newItems.filter { it.id !in oldIds && it.id != Messages.NULL_UUID }
        val nameMatches = added.filter { it.name.equals(expectedName.trim().take(63), ignoreCase = true) }
        val exact = nameMatches.count {
            it.assetType == assetType && it.invType == 18 && (it.flags and 0xFF) == wearableType.code &&
                it.ownerId == ownerId && it.parentId == folder
        }
        return "slot=${wearableType.name}, destinationKnown=${folder != null}, " +
            "destinationChanged=${folder != destination(after)}, " +
            "loadedBefore=${folder != null && folder in before.loaded}, loadedAfter=${folder != null && folder in after.loaded}, " +
            "itemsBefore=${oldItems.size}, itemsAfter=${newItems.size}, " +
            "newItems=${added.size}, nameMatches=${nameMatches.size}, exactMatches=$exact, " +
            "capsSettled=$capsSettled, fetchCapPresent=$fetchCapPresent"
    }
}
